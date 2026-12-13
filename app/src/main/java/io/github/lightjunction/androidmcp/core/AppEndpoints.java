package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.AccessTools;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A package-bound view of the existing foreground controller. No per-app listener or plugin. */
final class AppEndpoints {
    interface Grant { boolean enabled(String pkg) throws Exception; }

    private static final Set<String> TOOLS = Set.of("accessibility_screen", "accessibility_click",
            "accessibility_input", "accessibility_scroll", "accessibility_back");
    private final Rpc.Handler controller;
    private final Grant grant;
    private final JSONArray catalog = new JSONArray();

    AppEndpoints(Rpc.Handler controller, Grant grant) throws JSONException {
        this.controller = controller;
        this.grant = grant;
        JSONArray tools = AccessTools.catalog();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.getJSONObject(i);
            String name = "accessibility_" + tool.getString("name");
            if (!TOOLS.contains(name)) continue;
            JSONObject schema = tool.getJSONObject("inputSchema");
            schema.getJSONObject("properties").remove("package");
            JSONArray old = schema.getJSONArray("required"), required = new JSONArray();
            for (int j = 0; j < old.length(); j++)
                if (!"package".equals(old.getString(j))) required.put(old.getString(j));
            schema.put("required", required);
            catalog.put(tool.put("name", name));
        }
    }

    static String selected(String[] args) {
        String pkg = null;
        for (String arg : args) {
            if (!arg.startsWith("--app")) continue;
            if (!arg.startsWith("--app=") || pkg != null)
                throw new IllegalArgumentException("请用 --app=包名 指定一个应用");
            pkg = AccessTools.packageName(arg.substring("--app=".length()));
        }
        return pkg;
    }

    Rpc.Handler path(String path) {
        if (!path.startsWith(AccessTools.APP_PATH)) return null;
        try { return bind(path.substring(AccessTools.APP_PATH.length())); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    Rpc.Handler bind(String target) {
        String pkg = AccessTools.packageName(target);
        return new Rpc.Handler() {
            public JSONArray tools() {
                // Losing the phone provider must not kill stdio or reuse a stale grant.
                try { return grant.enabled(pkg) ? catalog : new JSONArray(); }
                catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return new JSONArray();
                } catch (Exception offline) { return new JSONArray(); }
            }

            public JSONObject call(String name, JSONObject args) throws Exception {
                if (!TOOLS.contains(name) || args.has("package"))
                    throw new IllegalArgumentException("单应用接口已绑定包名，仅支持前台操作");
                // AccessGate checks the live grant again at the point of use.
                if (!grant.enabled(pkg)) throw new IllegalStateException("请在手机上启用此应用的前台控制");
                return controller.call(name, new JSONObject(args.toString()).put("package", pkg));
            }
        };
    }
}
