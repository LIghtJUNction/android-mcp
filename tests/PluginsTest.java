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
        JSONObject approved = new JSONObject().put("package","demo.adapter").put("versionCode",2)
                .put("group","demo").put("sha256","first");
        PluginStore.validate(null,approved);
        PluginStore.validate(approved,new JSONObject(approved.toString()).put("versionCode",3).put("sha256","second"));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("versionCode",1)));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("sha256","second")));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("package","demo.other")));
        reject(() -> PluginStore.validate(null,new JSONObject(approved.toString()).put("group","../demo")));
        var dir = Files.createTempDirectory("plugins-test");
        try { routing(new ActionBudget(() -> 1000L, dir)); }
        finally {
            Files.deleteIfExists(dir.resolve("pace.json"));
            Files.deleteIfExists(dir.resolve("pace.lock"));
            Files.delete(dir);
        }
        System.out.println("Plugin API OK");
    }
    static void routing(ActionBudget budget) throws Exception {
        Router router = new Router();
        Plugins.register(router,"demo",new Echo(),"demo.adapter",budget);
        Plugins.register(router,"second",new Echo(),"demo.adapter",budget);
        reject(() -> Plugins.register(router,"demo",new Echo(),"demo.adapter",budget));
        reject(() -> Plugins.register(router,"bad",new Echo(){ public int apiVersion(){ return 2; }},"demo.adapter",budget));
        var view = router.scopedHandlers().get("ext_demo");
        if (view.tools().length()!=1 || router.tools().length()!=2) throw new AssertionError();
        reject(() -> view.call("ext_second_echo",new JSONObject()));
        if (!"ok".equals(view.call("ext_demo_echo",new JSONObject().put("text","ok")).getString("text")))
            throw new AssertionError();
        try {
            router.call("ext_second_echo",new JSONObject().put("package","other.app"));
            throw new AssertionError("aliased groups must not reset the budget");
        } catch (IllegalStateException stopped) {
            if (!stopped.getMessage().contains("retryAfterMs=3000")) throw stopped;
        }
    }
}
