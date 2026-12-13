package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONObject;

/** Fetches a data-only release description and an untrusted ZIP, never source code or a class. */
final class GitPlugins {
    record Result(PluginArchive archive, String source, String release) {}
    record Download(URI location, byte[] bytes) {}
    interface Reader { Download get(URI url, int limit) throws Exception; }

    private static final int META = 16 << 10, ZIP = 8 << 20;
    private static final String REPO = "[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}";
    private static final String PAIR = REPO + "/" + REPO;
    private static final String FILE = "/android-mcp.json";

    static Result fetch(String repoOrManifest, String expectedGroup) throws Exception {
        long end = System.nanoTime() + 45_000_000_000L;
        try {
            return fetch(repoOrManifest, expectedGroup, (uri, limit) -> download(uri, limit, end));
        } catch (SocketTimeoutException e) {
            throw new IOException("下载超时，请稍后重试");
        } catch (IOException e) {
            throw new IOException("无法下载，请检查网络、公开清单和 ZIP 文件");
        } catch (org.json.JSONException e) {
            throw new IllegalArgumentException("清单或仓库信息有误");
        }
    }

    static Result fetch(String input, String expectedGroup, Reader reader) throws Exception {
        URI source = source(input);
        URI manifest = resolve(source, reader);
        Download data = reader.get(manifest, META);
        JSONObject m = parse(data.bytes);
        String group = m.getString("group");
        if (!expectedGroup.isEmpty() && !expectedGroup.equals(group))
            throw new IllegalArgumentException("清单工具组不匹配");
        URI target = link(data.location, m.getString("url"), false);
        byte[] bytes = reader.get(target, ZIP).bytes;
        PluginArchive archive = PluginArchive.read(new ByteArrayInputStream(bytes));
        JSONObject actual = archive.record();
        if (!m.getString("sha256").equals(actual.getString("sha256")))
            throw new IllegalArgumentException("插件 ZIP 的 SHA-256 与清单不符");
        if (!group.equals(actual.getString("group")) || m.getLong("versionCode") != actual.getLong("versionCode")
                || !m.getString("versionName").equals(actual.getString("versionName")))
            throw new IllegalArgumentException("插件工具组或版本与清单不符");
        return new Result(archive, source.toASCIIString(), m.getString("versionName"));
    }

    static URI source(String input) {
        String raw = input.trim();
        if (raw.matches(PAIR + "/?")) raw = "https://github.com/" + raw;
        URI uri = link(null, raw, false);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getRawPath();
        if (!path.endsWith(".json")) {
            path = path.replaceFirst("/$", "").replaceFirst("[.]git$", "");
            if (!(host.equals("gitlab.com") && path.matches("/" + PAIR + "(/" + REPO + "){0,12}")
                    || (host.equals("github.com") || host.equals("codeberg.org")) && path.matches("/" + PAIR)))
                throw new IllegalArgumentException("请输入公开仓库地址或 HTTPS 清单地址（.json）");
        }
        return URI.create("https://" + host + path);
    }

    private static URI resolve(URI source, Reader reader) throws Exception {
        String host = source.getHost(), path = source.getRawPath();
        if (path.endsWith(".json")) return source;
        if (host.equals("github.com"))
            return URI.create("https://raw.githubusercontent.com" + path + "/HEAD" + FILE);
        boolean gitlab = host.equals("gitlab.com");
        URI meta = URI.create(gitlab ? "https://gitlab.com/api/v4/projects/" + path.substring(1).replace("/", "%2F")
                : "https://codeberg.org/api/v1/repos" + path);
        String branch = new JSONObject(new String(reader.get(meta, 65536).bytes, StandardCharsets.UTF_8))
                .getString("default_branch");
        if (!branch.matches(REPO + "(/" + REPO + "){0,8}"))
            throw new IllegalArgumentException("无法识别仓库默认分支");
        return URI.create(source + (gitlab ? "/-/raw/" : "/raw/branch/") + branch + FILE);
    }

    // A fixed, flat JSON schema avoids duplicate keys and platform-dependent numeric coercion.
    private static final Pattern FIELD = Pattern.compile(
            "\\s*\"(group|versionCode|versionName|url|sha256)\"\\s*:\\s*(?:\"([^\"\\\\\\s]{1,2048})\"|([1-9][0-9]{0,17}))\\s*([,}])");
    static JSONObject parse(byte[] bytes) throws Exception {
        String bad = "android-mcp.json 格式有误";
        if (bytes.length > META) throw new IllegalArgumentException(bad);
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().trim().replace("\\/", "/");
        if (!json.startsWith("{")) throw new IllegalArgumentException(bad);
        Matcher m = FIELD.matcher(json);
        JSONObject result = new JSONObject();
        int p = 1;
        for (int i = 0; i < 5; i++) {
            if (!m.region(p, json.length()).lookingAt() || result.has(m.group(1))
                    || m.group(1).equals("versionCode") != (m.group(3) != null)
                    || !m.group(4).equals(i == 4 ? "}" : ",")) throw new IllegalArgumentException(bad);
            result.put(m.group(1), m.group(3) != null ? Long.valueOf(m.group(3)) : m.group(2));
            p = m.end();
        }
        if (p != json.length() || !result.getString("group").matches("[a-z][a-z0-9]{0,31}")
                || !result.getString("versionName").matches("[a-zA-Z0-9][a-zA-Z0-9._+-]{0,63}")
                || !result.getString("sha256").matches("[a-f0-9]{64}")) throw new IllegalArgumentException(bad);
        return result;
    }

    // Only transient HTTP redirects (e.g. a release CDN) may carry signed query parameters.
    static URI link(URI base, String value, boolean redirect) {
        String bad = "仅允许不含账号信息的公开 HTTPS 地址";
        if (value == null || value.length() > (redirect ? 8192 : 2048) || !value.matches("[!-~]+"))
            throw new IllegalArgumentException(bad);
        URI u;
        try {
            URI relative = new URI(value);
            u = base == null ? relative : base.resolve(relative);
        } catch (URISyntaxException e) { throw new IllegalArgumentException(bad); }
        String host = u.getHost();
        if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || u.getRawUserInfo() != null
                || !host.matches("[a-zA-Z0-9.-]{1,253}") || !host.matches(".*[.][a-zA-Z]{2,63}")
                || (u.getPort() != -1 && u.getPort() != 443) || u.getRawFragment() != null
                || (!redirect && u.getRawQuery() != null))
            throw new IllegalArgumentException(bad);
        return u.normalize();
    }

    static void checkAddress(InetAddress address) {
        byte[] ip = address.getAddress();
        int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()
                || (ip.length == 4 ? a == 0 || a >= 224 || a == 100 && b >= 64 && b < 128
                    || a == 192 && (b == 0 || b == 88 && c == 99)
                    || a == 198 && (b == 18 || b == 19 || b == 51 && c == 100)
                    || a == 203 && b == 0 && c == 113
                    : (a & 224) != 32 || a == 32 && (b == 2 || b == 1 && (c == 0 || c == 13 && (ip[3]&255) == 184))))
            throw new IllegalArgumentException("仅允许公开网络地址");
    }

    // Check both DNS and the actual connected peer before TLS, even after a DNS change.
    private static final class PublicTls extends SSLSocketFactory {
        private final SSLSocketFactory tls = HttpsURLConnection.getDefaultSSLSocketFactory();
        public String[] getDefaultCipherSuites() { return tls.getDefaultCipherSuites(); }
        public String[] getSupportedCipherSuites() { return tls.getSupportedCipherSuites(); }
        public Socket createSocket(Socket s, String h, int p, boolean close) throws IOException {
            checkAddress(s.getInetAddress());
            return tls.createSocket(s, h, p, close);
        }
        public Socket createSocket(String h, int p) throws IOException { throw new IOException(); }
        public Socket createSocket(String h, int p, InetAddress l, int lp) throws IOException { throw new IOException(); }
        public Socket createSocket(InetAddress a, int p) throws IOException { throw new IOException(); }
        public Socket createSocket(InetAddress a, int p, InetAddress l, int lp) throws IOException { throw new IOException(); }
    }

    private static int timeout(long end) throws SocketTimeoutException {
        long ms = (end - System.nanoTime()) / 1_000_000;
        if (ms <= 0 || Thread.currentThread().isInterrupted()) throw new SocketTimeoutException();
        return (int)Math.min(ms, 10000);
    }

    private static Download download(URI uri, int limit, long end) throws Exception {
        for (int i = 0; i <= 4; ++i) {
            timeout(end);
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) checkAddress(address);
            HttpsURLConnection c = (HttpsURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
            c.setSSLSocketFactory(new PublicTls());
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(timeout(end));
            c.setReadTimeout(timeout(end));
            c.setUseCaches(false);
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("User-Agent", "Android-MCP-Plugins/1");
            try {
                int status = c.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    uri = link(uri, c.getHeaderField("Location"), true);
                    continue;
                }
                if (status != 200 || c.getContentLengthLong() > limit) throw new IOException();
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) != -1;) {
                        timeout(end);
                        if (out.size() + n > limit) throw new IOException();
                        out.write(buf, 0, n);
                    }
                    return new Download(uri, out.toByteArray());
                }
            } finally { c.disconnect(); }
        }
        throw new IOException("跳转次数过多");
    }
}
