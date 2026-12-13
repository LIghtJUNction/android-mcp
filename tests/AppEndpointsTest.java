package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.AccessTools;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

public class AppEndpointsTest {
    private static final String APP = "demo.notes", PATH = "/mcp/app/" + APP;
    private static final String TOKEN = "test-only".repeat(4);
    private static final String LIST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    private static final HttpClient client = HttpClient.newHttpClient();
    private static int port;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
    interface Action { void run() throws Exception; }
    private static void reject(Action action) throws Exception {
        try { action.run(); throw new AssertionError(); }
        catch (IllegalArgumentException | IllegalStateException expected) { }
    }

    static String request(String path, String token, String body, int status) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .version(HttpClient.Version.HTTP_1_1)
                .header("Content-Type","application/json").header("Authorization","Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var reply = client.send(req, HttpResponse.BodyHandlers.ofString());
        check(reply.statusCode() == status);
        return reply.body();
    }

    static JSONArray list(String path) throws Exception {
        return new JSONObject(request(path,TOKEN,LIST,200)).getJSONObject("result").getJSONArray("tools");
    }

    public static void main(String[] args) throws Exception {
        var allowed = ConcurrentHashMap.<String>newKeySet();
        var calls = new AtomicInteger();
        var router = new Router();
        router.add("accessibility",AccessTools.catalog(),(name, params) -> {
            check(name.equals("screen") && APP.equals(params.getString("package")));
            calls.incrementAndGet();
            return params;
        });
        router.onToolCall((name, params) -> check(name.equals("accessibility_screen")
                && APP.equals(params.getString("package"))));
        router.apps = new AppEndpoints(router,allowed::contains);
        check(AppEndpoints.selected(new String[]{"--http"}) == null);
        check(APP.equals(AppEndpoints.selected(new String[]{"--app=" + APP})));
        reject(() -> AppEndpoints.selected(new String[]{"--app=" + APP, "--app=another.app"}));
        for (String value : new String[]{"", "demo..app", "demo.notes/other", "com.android.shell", "demo%2Enotes"}) {
            check(router.apps.path("/mcp/app/" + value) == null);
            reject(() -> AppEndpoints.selected(new String[]{"--app=" + value}));
        }
        reject(() -> AppEndpoints.selected(new String[]{"--app",APP}));
        var app = router.apps.path(PATH);
        check(app.tools().length() == 0);
        allowed.add(APP);
        Set<String> names = new HashSet<>();
        JSONArray tools = app.tools();
        for (int i=0; i<tools.length(); i++) {
            JSONObject t = tools.getJSONObject(i), schema = t.getJSONObject("inputSchema");
            String name = t.getString("name");
            check(names.add(name));
            check(!schema.getJSONObject("properties").has("package"));
            String required = schema.getJSONArray("required").toString();
            check(!required.contains("package") && required.contains("revision") != name.equals("accessibility_screen"));
        }
        check(names.equals(Set.of("accessibility_screen","accessibility_click","accessibility_input",
                "accessibility_scroll","accessibility_back")));
        for (String name : new String[]{"accessibility_apps","accessibility_set","takeover_status","ext_demo_screen"})
            reject(() -> app.call(name,new JSONObject()));
        reject(() -> app.call("accessibility_screen",new JSONObject().put("package","another.app")));
        var argsIn = new JSONObject().put("query","Hello");
        check(APP.equals(app.call("accessibility_screen",argsIn).getString("package")) && !argsIn.has("package"));
        var out = new ByteArrayOutputStream();
        new Stdio(app).run(new ByteArrayInputStream((LIST+"\n").getBytes(UTF_8)),out);
        check(new JSONObject(out.toString(UTF_8)).getJSONObject("result").getJSONArray("tools").length()==5);
        // A provider restart between two requests should not terminate the transport.
        var probes = new AtomicInteger();
        var reconnect = new AppEndpoints(router, pkg -> {
            if (probes.getAndIncrement() == 0) throw new java.io.IOException("Provider restarting");
            return allowed.contains(pkg);
        }).bind(APP);
        out.reset();
        new Stdio(reconnect).run(new ByteArrayInputStream((LIST+"\n"+LIST+"\n").getBytes(UTF_8)),out);
        String[] replies = out.toString(UTF_8).split("\n");
        check(replies.length == 2);
        check(new JSONObject(replies[0]).getJSONObject("result").getJSONArray("tools").length()==0);
        check(new JSONObject(replies[1]).getJSONObject("result").getJSONArray("tools").length()==5);
        try (var temp = new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) { port = temp.getLocalPort(); }
        try (var server = new McpServer(port,TOKEN,router,"test",Rpc.VERSION)) {
            server.start();
            request(PATH,"wrong",LIST,401);
            request(PATH+"/extra",TOKEN,LIST,404);
            check(list("/mcp/accessibility").length()==8 && list(PATH).length()==5);
            check(list("/mcp/app/another.app").length()==0);
            var params = new JSONObject().put("name","accessibility_screen");
            var payload = new JSONObject(LIST).put("method","tools/call").put("params",params);
            check(new JSONObject(request(PATH,TOKEN,payload.toString(),200)).getJSONObject("result")
                    .getJSONObject("structuredContent").getString("package").equals(APP));
            allowed.clear();
            check(list(PATH).length()==0);
            check(new JSONObject(request(PATH,TOKEN,payload.toString(),200)).has("error"));
            reject(() -> app.call("accessibility_screen",new JSONObject()));
            check(calls.get()==2);
            allowed.add(APP);
            check(list(PATH).length()==5);
        }
        try (var dedicated = new McpServer(port,TOKEN,app,"test",Rpc.VERSION)) {
            dedicated.start();
            check(list("/mcp").length()==5);
            request("/mcp/accessibility",TOKEN,LIST,404);
            request(PATH,TOKEN,LIST,404);
        }
        System.out.println("AppEndpointsTest OK (stdio, HTTP, live scope)");
    }
}
