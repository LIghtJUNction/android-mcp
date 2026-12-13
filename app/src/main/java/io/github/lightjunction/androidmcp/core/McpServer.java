package io.github.lightjunction.androidmcp.core;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One loopback listener for the full catalog and its app-specific views. */
public final class McpServer implements Closeable {
    public static final int PORT = 17843;
    private static final int HEADER_LIMIT = 8192;
    private static final int AUTH_BODY_LIMIT = 8192;
    private final Map<String, Rpc> endpoints = new HashMap<>();
    private final Set<String> appPaths = new HashSet<>();
    private final LocalOAuth oauth;
    private final AppEndpoints apps;
    private final String name, version;
    private final int port;
    private final byte[] auth;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            0, 4, 15, TimeUnit.SECONDS, new SynchronousQueue<>(),
            r -> new Thread(r, "android-mcp-http"));
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(
            1, r -> new Thread(r, "android-mcp-timeout"));
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private ServerSocket listener;
    private volatile boolean closed;

    public McpServer(int port, String token, Rpc.Handler handler, String name, String version) {
        this(port, token, handler, name, version, null);
    }

    public McpServer(int port, String token, Rpc.Handler handler, String name, String version,
                     LocalOAuth.Consent consent) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("端口无效");
        if (token == null || !token.matches("[!-~]{24,256}"))
            throw new IllegalArgumentException("令牌需要 24 到 256 个可见 ASCII 字符");
        this.port = port;
        this.name = name;
        this.version = version;
        apps = handler instanceof Router root ? root.apps : null;
        this.auth = ("Bearer " + token).getBytes(US_ASCII);
        endpoints.put("/mcp", new Rpc(handler, name, version, () -> closed));
        if (handler instanceof Router router) {
            router.scopedHandlers().forEach((group, scope) -> {
                String path = "/mcp/" + group;
                endpoints.put(path, new Rpc(scope, name, version, () -> closed));
                if (group.startsWith("ext_")) appPaths.add(path);
            });
        }
        oauth = consent == null || appPaths.isEmpty() ? null : new LocalOAuth(port, appPaths, consent);
        timer.setRemoveOnCancelPolicy(true);
    }

    public synchronized void start() throws IOException {
        if (closed || listener != null) throw new IllegalStateException("请新建服务实例");
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8);
            listener = socket;
            new Thread(this::accept, "android-mcp-listen").start();
        } catch (IOException | RuntimeException e) {
            release(socket);
            throw e;
        }
    }

    private void accept() {
        long window = System.nanoTime();
        int requests = 0;
        try {
            while (!closed) {
                Socket socket = listener.accept();
                long now = System.nanoTime();
                if (now - window >= TimeUnit.SECONDS.toNanos(1)) {
                    window = now;
                    requests = 0;
                }
                if (++requests > 48 || closed) {
                    reject(socket);
                    continue;
                }
                dispatch(socket);
            }
        } catch (IOException stopped) {
            close();
        }
    }

    private void dispatch(Socket socket) {
        clients.add(socket);
        try {
            workers.execute(() -> serve(socket));
        } catch (RejectedExecutionException busy) {
            clients.remove(socket);
            reject(socket);
        }
    }

    private static void reject(Socket socket) {
        try {
            respond(socket, "429 Too Many Requests", null);
        } catch (IOException ignored) {
        } finally {
            release(socket);
        }
    }

    private static void release(Closeable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException ignored) { }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        release(listener);
        workers.shutdownNow();
        for (Socket client : clients) release(client);
        timer.shutdownNow();
    }

    private void serve(Socket socket) {
        ScheduledFuture<?> deadline = null;
        try {
            socket.setSoTimeout(3500);
            deadline = timer.schedule(() -> release(socket), 6, TimeUnit.SECONDS);
            Request request = readRequest(socket);
            deadline.cancel(false);
            if (closed || socket.isClosed()) return;

            // Limit slow readers too. A timed-out action must never be retried here.
            Thread current = Thread.currentThread();
            deadline = timer.schedule(() -> {
                // Never interrupt a pooled worker after it has taken another request.
                synchronized (socket) {
                    if (clients.contains(socket)) {
                        current.interrupt();
                        release(socket);
                    }
                }
            }, 30, TimeUnit.SECONDS);
            if (request.rpc != null) {
                JSONObject reply = request.rpc.dispatch(ByteBuffer.wrap(request.body));
                respond(socket, reply == null ? "202 Accepted" : "200 OK", reply);
            } else {
                LocalOAuth.Response reply = oauth.handle(request.method, request.path, request.headers, request.body);
                if (reply == null) throw new InvalidRequest("404 Not Found");
                respond(socket, reply.status(), reply.headers(), reply.body());
            }
        } catch (InvalidRequest e) {
            try {
                respond(socket, e.getMessage(), e.headers, new byte[0]);
            } catch (IOException ignored) { }
        } catch (IOException | RejectedExecutionException ignored) {
            // Client disconnected or server stopped. Never log headers, arguments or messages.
        } catch (Exception unexpected) {
            try {
                respond(socket, "500 Internal Server Error", null);
            } catch (IOException ignored) { }
        } finally {
            if (deadline != null) deadline.cancel(false);
            synchronized (socket) {
                clients.remove(socket);
            }
            release(socket);
        }
    }

    private static final class InvalidRequest extends IOException {
        final Map<String, String> headers;
        InvalidRequest(String status) { this(status, Collections.emptyMap()); }
        InvalidRequest(String status, Map<String, String> headers) {
            super(status);
            this.headers = headers;
        }
    }

    private record Request(String method, String path, Map<String,String> headers, byte[] body, Rpc rpc) {}

    private Request readRequest(Socket socket) throws IOException {
        InputStream in = new BufferedInputStream(socket.getInputStream());
        byte[] headers = new byte[HEADER_LIMIT];
        int n = 0;
        do {
            if (n == HEADER_LIMIT) throw new InvalidRequest("431 Request Header Fields Too Large");
            int c = in.read();
            if (c < 0) throw new EOFException();
            if ((c < 32 && c != '\r' && c != '\n' && c != '\t') || c > 126)
                throw new InvalidRequest("400 Bad Request");
            headers[n++] = (byte)c;
        } while (n < 4 || headers[n-4] != '\r' || headers[n-3] != '\n'
                || headers[n-2] != '\r' || headers[n-1] != '\n');
        String[] lines = new String(headers, 0, n-4, US_ASCII).split("\r\n");
        String[] request = lines[0].split(" ", -1);
        if (request.length != 3 || !"HTTP/1.1".equals(request[2])
                || !request[0].matches("[A-Z]+") || !request[1].matches("[!-~]+"))
            throw new InvalidRequest("400 Bad Request");
        String method = request[0], path = request[1];
        Rpc rpc = endpoints.get(path);
        if (rpc == null && apps != null) {
            Rpc.Handler scope = apps.path(path);
            if (scope != null) rpc = new Rpc(scope, name, version, () -> closed);
        }
        if (rpc == null && (oauth == null || !oauth.handles(path))) throw new InvalidRequest("404 Not Found");
        Map<String,String> fields = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0 || lines[i].indexOf('\r') >= 0 || lines[i].indexOf('\n') >= 0)
                throw new InvalidRequest("400 Bad Request");
            String key = lines[i].substring(0, colon).toLowerCase(Locale.ROOT);
            if (!key.matches("[a-z0-9_-]+") || fields.put(key, lines[i].substring(colon+1).trim()) != null)
                throw new InvalidRequest("400 Bad Request");
        }
        String host = fields.get("host");
        boolean loopback = ("127.0.0.1:" + port).equals(host);
        if (rpc != null) {
            if (fields.containsKey("origin") || (!loopback && !("localhost:" + port).equalsIgnoreCase(host)))
                throw new InvalidRequest("403 Forbidden");
            boolean app = oauth != null && appPaths.contains(path) && loopback;
            String supplied = fields.getOrDefault("authorization", "");
            if (!MessageDigest.isEqual(auth, supplied.getBytes(US_ASCII)) && !(app && oauth.accepts(path, supplied)))
                throw new InvalidRequest("401 Unauthorized",
                        Collections.singletonMap("WWW-Authenticate", app ? oauth.challenge(path) : "Bearer"));
            if (!"POST".equals(method))
                throw new InvalidRequest("405 Method Not Allowed", Collections.singletonMap("Allow", "POST"));
            if (!Rpc.supported(fields.getOrDefault("mcp-protocol-version", Rpc.LATEST)))
                throw new InvalidRequest("400 Bad Request");
        } else {
            if (!loopback) throw new InvalidRequest("403 Forbidden");
            if (!"GET".equals(method) && !"POST".equals(method)) throw new InvalidRequest("405 Method Not Allowed");
        }
        if (fields.containsKey("transfer-encoding") || fields.containsKey("content-encoding"))
            throw new InvalidRequest("400 Bad Request");
        String mime = fields.getOrDefault("content-type", "").split(";", 2)[0].trim();
        String expected = rpc == null ? "application/x-www-form-urlencoded" : "application/json";
        if ("POST".equals(method) && !expected.equalsIgnoreCase(mime))
            throw new InvalidRequest("415 Unsupported Media Type");
        String length = fields.getOrDefault("content-length", "GET".equals(method) ? "0" : null);
        if (length == null) throw new InvalidRequest("411 Length Required");
        if (!length.matches("[0-9]{1,9}")) throw new InvalidRequest("400 Bad Request");
        int size = Integer.parseInt(length);
        if ("GET".equals(method) && size != 0) throw new InvalidRequest("400 Bad Request");
        if (size > (rpc == null ? AUTH_BODY_LIMIT : Rpc.BODY_LIMIT)) throw new InvalidRequest("413 Payload Too Large");
        byte[] body = new byte[size];
        for (int offset = 0; offset < size;) {
            int count = in.read(body, offset, size-offset);
            if (count < 0) throw new EOFException();
            offset += count;
        }
        return new Request(method, path, fields, body, rpc);
    }

    private static void respond(Socket socket, String status, JSONObject reply) throws IOException {
        byte[] bytes = reply == null ? new byte[0] : reply.toString().getBytes(UTF_8);
        respond(socket, status, reply == null ? Collections.emptyMap()
                : Collections.singletonMap("Content-Type", "application/json; charset=utf-8"), bytes);
    }

    private static void respond(Socket socket, String status, Map<String,String> fields, byte[] bytes) throws IOException {
        if (!status.matches("[1-5][0-9][0-9] [ -~]+")) throw new IOException("无效响应状态");
        StringBuilder headers = new StringBuilder("HTTP/1.1 ").append(status)
                .append("\r\nConnection: close\r\nCache-Control: no-store\r\n");
        for (Map.Entry<String,String> field : fields.entrySet()) {
            String key = field.getKey();
            if (!key.matches("[A-Za-z0-9-]+") || !field.getValue().matches("[ -~]*")
                    || key.matches("(?i)content-length|connection|transfer-encoding|cache-control"))
                throw new IOException("无效响应头");
            headers.append(key).append(": ").append(field.getValue()).append("\r\n");
        }
        headers.append("Content-Length: ").append(bytes.length).append("\r\n\r\n");
        OutputStream out = socket.getOutputStream();
        out.write(headers.toString().getBytes(US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
