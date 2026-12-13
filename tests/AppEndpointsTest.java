package io.github.lightjunction.androidmcp.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
        Main.validateOptions(new String[]{"--http","--lkm"});
        for (String arg : new String[]{"--app","--app=","--app="+APP})
            reject(() -> Main.validateOptions(new String[]{arg}));
        var router = new Router();
        router.add("guide",io.github.lightjunction.androidmcp.core.control.GuideTools.catalog(),(name,params)->params);
        var child = new Router();
        child.add("ext_accessibility",new JSONArray().put(new JSONObject().put("name","screen")),(name,params)->params);
        router.plugins = ()->java.util.Map.of("ext_accessibility",child);
        router.enableAliases(java.util.Set.of("accessibility"));
        check(!router.scopedHandlers().containsKey("accessibility"));
        reject(() -> router.call("accessibility_screen",new JSONObject()));
        reject(() -> router.call("guide_zoom",new JSONObject()));
        var out = new ByteArrayOutputStream();
        new Stdio(router).run(new ByteArrayInputStream((LIST+"\n").getBytes(UTF_8)),out);
        var tools = new JSONObject(out.toString(UTF_8)).getJSONObject("result").getJSONArray("tools");
        check(tools.toString().contains("guide_choose"));
        for (int i=0;i<tools.length();i++)
            check(!tools.getJSONObject(i).getString("name").startsWith("accessibility_"));
        try (var temp = new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) { port = temp.getLocalPort(); }
        try (var server = new McpServer(port,TOKEN,router,"test",Rpc.VERSION)) {
            server.start();
            request(PATH,TOKEN,LIST,404);
            request("/mcp/accessibility",TOKEN,LIST,404);
            check(list("/mcp/guide").length()==10);
        }
        System.out.println("AppEndpointsTest OK (removed routes rejected, guide retained)");
    }
}
