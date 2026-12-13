package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;
import org.json.*;

public final class PluginConfigTest {
    private static final String CONFIG = """
      [{"key":"quiet","label":"静音","type":"boolean","default":true},
       {"key":"limit","label":"Limit","type":"integer","min":-1,"max":10,"default":2},
       {"key":"title","label":"Title","type":"string","default":"local-default"}]
      """;

    public static final class Configurable extends PluginsTest.Echo implements AutoCloseable {
        JSONObject values;
        final CountDownLatch closed = new CountDownLatch(1);
        public void configure(JSONObject values) { this.values = values; }
        @Override public JSONArray tools() throws Exception {
            if (values == null) throw new AssertionError("Configure before discovery");
            return super.tools().put(Schema.tool("second","Other tool",""));
        }
        @Override public void close() { closed.countDown(); }
    }

    private static JSONArray parse(String text) throws Exception {
        return PluginConfig.parse(text.getBytes(StandardCharsets.UTF_8));
    }
    private static void reject(PluginsTest.Attempt action) throws Exception {
        try { action.run(); throw new AssertionError("Bad configuration accepted"); }
        catch (IllegalArgumentException | JSONException expected) {}
    }

    public static void main(String[] args) throws Exception {
        JSONObject item = new JSONObject().put("configSchema", parse(CONFIG)).put("settingsRevision",7);
        JSONObject values = PluginConfig.values(item);
        if (!values.getBoolean("quiet") || values.getInt("limit") != 2) throw new AssertionError();
        reject(() -> parse(CONFIG.replace("limit","quiet")));
        reject(() -> parse(CONFIG.replace("limit","bad.key")));
        reject(() -> parse(CONFIG.replace("\"min\":-1", "\"min\":3")));
        reject(() -> parse(CONFIG.replace("true","\"true\"")));
        reject(() -> parse(CONFIG.replace("boolean","float")));
        reject(() -> parse(CONFIG + "0"));
        reject(() -> parse("[".repeat(1000)));
        reject(() -> parse(CONFIG + " ".repeat(8192)));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"values\":{\"limit\":11}}")));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"values\":{\"limit\":\"3\"}}")));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"values\":{\"limit\":1.5}}")));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"values\":{\"missing\":1}}")));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"disabledTools\":[\"echo\",\"echo\"]}")));
        reject(() -> PluginConfig.settings(item,new JSONObject("{\"disabledTools\":[\"../demo\"]}")));

        var disabled = new JSONArray().put("second");
        JSONObject settings = new JSONObject().put("disabledTools",disabled)
                .put("values",new JSONObject().put("limit",-1).put("title","local-value"));
        item.put("settings",PluginConfig.settings(item,settings)).put("source","local-source");
        JSONObject view = PluginConfig.publicView(item);
        if (view.toString().contains("local-") || view.has("configSchema") || view.getLong("settingsRevision")!=7
                || view.getJSONObject("settings").has("values")) throw new AssertionError("Settings leaked");

        var dir = Files.createTempDirectory("plugin-config-test");
        try {
            var budget = new ActionBudget(() -> 1000L, dir);
            Configurable adapter = new Configurable();
            Router router = new Router();
            try (var live = Plugins.register(router,"demo",adapter,"demo.plugin",budget,item)) {
                if (live.availableTools.length()!=2 || router.tools().length()!=1
                        || !adapter.values.getBoolean("quiet") || adapter.values.getInt("limit")!=-1)
                    throw new AssertionError("Wrong configuration");
                reject(() -> router.call("ext_demo_second",new JSONObject()));
                router.call("ext_demo_echo",new JSONObject());
                var scope = router.scopedHandlers().get("ext_demo");
                reject(() -> scope.call("ext_demo_second",new JSONObject()));
            }
            if (!adapter.closed.await(2,TimeUnit.SECONDS)) throw new AssertionError("Adapter leaked");
            disabled.put("echo");
            item.put("settings",PluginConfig.settings(item,settings));
            try (var live = Plugins.register(new Router(),"demo",new Configurable(),"demo.plugin",budget,item)) {
                if (live.router.tools().length()!=0 || live.availableTools.length()!=2) throw new AssertionError();
                reject(() -> live.router.call("ext_demo_echo",new JSONObject()));
            }
            reject(() -> Plugins.register(new Router(),"demo",new PluginsTest.Echo(),"demo.plugin",budget,item));
            Configurable rejected = new Configurable();
            reject(() -> Plugins.register(new Router(),"bad!",rejected,"demo.plugin",budget,item));
            if (!rejected.closed.await(2,TimeUnit.SECONDS)) throw new AssertionError("Rejected adapter leaked");
        } finally {
            Files.deleteIfExists(dir.resolve("pace.json"));
            Files.deleteIfExists(dir.resolve("pace.lock"));
            Files.delete(dir);
        }
        System.out.println("Plugin configuration OK");
    }
}
