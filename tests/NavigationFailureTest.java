package io.github.lightjunction.androidmcp.core;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exercise the wire envelope, reflected plugin calls and the page guard without a device. */
public final class NavigationFailureTest {
    private static JSONObject call(Rpc rpc, String name, JSONObject args) throws Exception {
        var params = new JSONObject().put("name", name).put("arguments", args);
        var request = new JSONObject().put("jsonrpc", "2.0").put("id", 1)
                .put("method", "tools/call").put("params", params);
        return rpc.dispatch(ByteBuffer.wrap(request.toString().getBytes(UTF_8))).getJSONObject("result");
    }

    private static void failure(JSONObject result, String code) throws Exception {
        JSONObject data = result.getJSONObject("structuredContent");
        String text = result.getJSONArray("content").getJSONObject(0).getString("text");
        if (!result.getBoolean("isError") || data.length() != 1 || !code.equals(data.getString("error_code"))
                || !text.startsWith("[" + code + "] ") || result.toString().contains("private"))
            throw new AssertionError(result);
    }

    public static final class Adapter {
        String marker;
        int calls;
        public int apiVersion() { return 1; }
        public void bindActionBudget(ToLongFunction<Map<String,Object>> reserve) {}
        public JSONArray tools() throws Exception {
            return new JSONArray().put(Schema.tool("background_back", "Back", "profile"));
        }
        public JSONObject call(String name, JSONObject args) throws Exception {
            calls++;
            if (marker != null) throw new IllegalArgumentException(marker);
            return new JSONObject().put("attempted", false).put("next", "resume_when_background");
        }
    }

    private static void adapterErrors(ActionBudget budget) throws Exception {
        Adapter adapter = new Adapter();
        Router root = new Router(), plugin = new Router();
        root.plugins = () -> Map.of("ext_android", plugin);
        root.enableAliases(Set.of("android"));
        try (var instance = Plugins.register(plugin, "android", adapter, "demo.adapter", budget)) {
            Rpc rpc = new Rpc(root.scopedHandlers().get("android_background"), "test", "1", () -> false);
            var args = new JSONObject().put("profile", "private");
            for (String code : new String[]{"STALE_REVISION", "UNSUPPORTED_PROFILE", "FOREGROUND_BUSY"}) {
                adapter.marker = "AMCP:" + code;
                failure(call(rpc, "android_background_back", args), code);
            }
            for (String unknown : new String[]{"INVALID_ARGUMENT", "AMCP:FOREGROUND_BUSY private", "AMCP:private"}) {
                adapter.marker = unknown;
                JSONObject result = call(rpc, "android_background_back", args);
                if (!result.getBoolean("isError") || result.has("structuredContent") || result.toString().contains(unknown))
                    throw new AssertionError(result);
            }
            adapter.marker = null;
            var denied = call(rpc, "android_background_back", args).getJSONObject("structuredContent");
            if (denied.getBoolean("attempted") || !"resume_when_background".equals(denied.getString("next"))
                    || adapter.calls != 7) throw new AssertionError(denied);
        }
    }

    private static void pageErrors(ActionBudget budget, long[] now) throws Exception {
        Router router = new Router();
        Rpc rpc = new Rpc(router, "test", "1", () -> false);
        var guard = new ScreenGuard(budget, (name, args) -> {
            if (!"screen".equals(name)) throw new AssertionError("invalid action reached delegate");
            failure(call(rpc, "test_back", args), "CONTROL_BUSY");
            return new JSONObject().put("revision", "private");
        }, null, Set.of());
        router.add("test", new JSONArray().put(Schema.tool("screen","Read","package"))
                .put(Schema.tool("back","Back","package revision")), guard);
        var args = new JSONObject().put("package", "demo.app");
        failure(call(rpc, "test_back", args), "SCREEN_REQUIRED");
        JSONObject page = call(rpc, "test_screen", args).getJSONObject("structuredContent");
        args.put("revision", page.getString("revision"));
        now[0] += 45_000;
        failure(call(rpc, "test_back", args), "STALE_REVISION");

        JSONObject observed = new JSONObject();
        ScreenGuard pending = new ScreenGuard(budget, (name, request) -> {
            if (!name.equals("screen")) throw new AssertionError("unexpected action");
            return new JSONObject(observed.toString()).put("revision", "stale");
        }, null, Set.of());
        for (String state : new String[]{"waiting_for_window","waiting_for_results","unstable","ambiguous","no_controls"}) {
            now[0] += 3000;
            observed.remove("pageState");
            String old = pending.invoke("screen", args).getString("revision");
            now[0] += 3000;
            observed.put("pageState",state);
            JSONObject negative = pending.invoke("screen", args);
            if (negative.has("revision") || !"NEED_READ".equals(negative.getString("navigationState")))
                throw new AssertionError(negative);
            try {
                pending.invoke("back", args.put("revision", old));
                throw new AssertionError("previous ticket reused");
            } catch (NavigationFailure expected) {}
        }
        if (!ScreenGuard.unavailable(new JSONObject().put("ready",false))) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("amcp-navigation");
        try {
            long[] now = {1000};
            var budget = new ActionBudget(() -> now[0], dir);
            adapterErrors(budget);
            pageErrors(budget, now);
        } finally {
            Files.deleteIfExists(dir.resolve("pace.json"));
            Files.deleteIfExists(dir.resolve("pace.lock"));
            Files.delete(dir);
        }
        System.out.println("NavigationFailureTest OK");
    }
}
