package io.github.lightjunction.androidmcp.core;

import java.nio.file.Files;
import org.json.*;

public class PluginsTest {
    public static class Echo {
        public int apiVersion() { return 1; }
        public JSONArray tools() throws Exception {
            return new JSONArray().put(Schema.tool("echo", "Echo", "!text"));
        }
        public JSONObject call(String name, JSONObject args) throws Exception {
            if (!"echo".equals(name)) throw new AssertionError();
            return args;
        }
    }
    interface Attempt { void run() throws Exception; }
    static void reject(Attempt attempt) throws Exception {
        try { attempt.run(); throw new AssertionError(); }
        catch (IllegalArgumentException expected) {}
    }
    public static void main(String[] args) throws Exception {
        var path = Files.createTempFile("digest", ".test");
        try {
            String hash = Plugins.digest(path.toString());
            if (!hash.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))
                throw new AssertionError();
            Plugins.Spec.parse("example.module:" + hash + ":demo");
            reject(() -> Plugins.Spec.parse("example.module:" + hash + ":a_b"));
            reject(() -> Plugins.Spec.parse("example.module:bad:demo"));
        } finally { Files.delete(path); }
        Router router = new Router();
        Plugins.register(router,"demo",new Echo());
        Plugins.register(router,"second",new Echo());
        reject(() -> Plugins.register(router,"demo",new Echo()));
        reject(() -> Plugins.register(router,"bad",new Echo(){ public int apiVersion(){ return 2; }}));
        var view = router.scopedHandlers().get("ext_demo");
        if (view.tools().length()!=1 || router.tools().length()!=2) throw new AssertionError();
        reject(() -> view.call("ext_second_echo",new JSONObject()));
        if (!"ok".equals(view.call("ext_demo_echo",new JSONObject().put("text","ok")).getString("text")))
            throw new AssertionError();
        System.out.println("Plugin API OK");
    }
}
