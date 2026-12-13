package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import io.github.lightjunction.androidmcp.core.Rpc.Handler;
import org.json.*;
import java.util.*;
import java.util.function.Supplier;

final class Router implements Handler {
    interface Call {
        JSONObject invoke(String name, JSONObject args) throws Exception;
    }

    private final JSONArray catalog = new JSONArray();
    interface Observer { void accept(String name, JSONObject args) throws Exception; }
    private Observer observer = (name, args) -> {};

    void onToolCall(Observer observer) {
        this.observer = Objects.requireNonNull(observer);
    }
    private record Route(String group, Call target) {}
    private final Map<String, Route> routes = new LinkedHashMap<>();
    private final Map<String, JSONArray> groups = new LinkedHashMap<>();

    void add(String prefix, JSONArray tools, Call target) throws JSONException {
        if (!prefix.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("无效工具组");
        for (int i=0; i<tools.length(); i++) {
            JSONObject tool = new JSONObject(tools.getJSONObject(i).toString());
            String local = tool.getString("name");
            String name = prefix + "_" + local;
            if (routes.containsKey(name)) throw new IllegalArgumentException(name);
            routes.put(name, new Route(prefix, (ignored, args) -> target.invoke(local, args)));
            tool.put("name", name);
            catalog.put(tool);
            groups.computeIfAbsent(prefix, ignored -> new JSONArray()).put(tool);
        }
    }

    Supplier<Map<String, Router>> plugins;
    private Set<String> aliases = Set.of();

    // Only the service operator can opt specific groups into the old client namespace.
    void enableAliases(Set<String> allowed) {
        for (String group : allowed)
            if (!group.matches("[a-z][a-z0-9]{0,31}") || group.equals("ext"))
                throw new IllegalArgumentException("Invalid alias group");
        aliases = Set.copyOf(allowed);
    }

    private String aliasScope(String key, String canonical) {
        String group = key.substring(4);
        if (group.equals("accessibility") || !aliases.contains(group)) return null;
        String alias = canonical.substring(4);
        // Reserve entire built-in namespaces, including multi-part names like virtual_camera.
        for (String reserved : groups.keySet())
            if (alias.startsWith(reserved + "_")) return null;
        return alias.startsWith("android_background_") ? "android_background" : group;
    }

    /** A scoped endpoint stays pinned to the approved instance used when it was created. */
    private final class ExtensionScope implements Handler {
        final String key;
        final Router child;
        final JSONArray entries = new JSONArray();
        final Map<String, String> canonical = new HashMap<>();

        ExtensionScope(String key, Router child) { this.key = key; this.child = child; }

        void expose(JSONObject tool, String name) {
            String original = tool.optString("name");
            if (!name.equals(original)) {
                try { tool = new JSONObject(tool.toString()).put("name", name); }
                catch (JSONException invalid) { throw new IllegalStateException(invalid); }
            }
            entries.put(tool);
            canonical.put(name,original);
        }

        public JSONArray tools() {
            return plugins.get().get(key)==child ? entries : new JSONArray();
        }

        public JSONObject call(String name, JSONObject args) throws Exception {
            String original = canonical.get(name);
            if (original==null || plugins.get().get(key)!=child)
                throw new IllegalArgumentException("Unknown plugin tool");
            return extension(key,child,original,name,args);
        }
    }

    // Build the main and per-group catalogs from exactly the same live registrations.
    private Map<String,ExtensionScope> exports() {
        Map<String,ExtensionScope> result = new LinkedHashMap<>();
        if (plugins!=null) plugins.get().forEach((key,child) -> {
            if (!key.matches("ext_[a-z][a-z0-9]{0,31}") || groups.containsKey(key)) return;
            JSONArray entries = child.groups.get(key);
            if (entries==null) return;
            ExtensionScope original = new ExtensionScope(key,child);
            result.put(key,original);
            for (int i=0; i<entries.length(); i++) {
                JSONObject tool = entries.optJSONObject(i);
                String name = tool.optString("name");
                if (!name.startsWith(key + "_") || routes.containsKey(name)) continue;
                original.expose(tool,name);
                String scope = aliasScope(key,name);
                if (scope!=null)
                    result.computeIfAbsent(scope,k -> new ExtensionScope(key,child)).expose(tool,name.substring(4));
            }
        });
        return result;
    }

    public JSONArray tools() throws JSONException {
        if (plugins == null) return catalog;
        JSONArray all = new JSONArray();
        for (int i=0; i<catalog.length(); i++) all.put(catalog.get(i));
        for (ExtensionScope scope : exports().values())
            for (int i=0; i<scope.entries.length(); i++) all.put(scope.entries.get(i));
        return all;
    }

    Map<String, Handler> scopedHandlers() {
        Map<String, Handler> result = new LinkedHashMap<>();
        groups.forEach((group, tools) -> result.put(group, new Handler() {
            public JSONArray tools() { return tools; }
            public JSONObject call(String name, JSONObject args) throws Exception {
                return Router.this.call(group, name, args);
            }
        }));
        result.putAll(exports());
        return result;
    }

    public JSONObject call(String name, JSONObject args) throws Exception {
        if (routes.containsKey(name)) return call(null,name,args);
        if (plugins!=null) {
            boolean alias = !name.startsWith("ext_");
            String original = alias ? "ext_" + name : name;
            int end = original.indexOf('_',4);
            if (end > 4) {
                String key = original.substring(0,end);
                if (!groups.containsKey(key) && !routes.containsKey(original)
                        && (!alias || aliasScope(key,original)!=null))
                    return extension(key,plugins.get().get(key),original,name,args);
            }
        }
        throw new IllegalArgumentException("未知工具");
    }

    private JSONObject extension(String key, Router child, String original, String name, JSONObject args) throws Exception {
        Route route = child==null ? null : child.routes.get(original);
        if (route==null || !key.equals(route.group)) throw new IllegalArgumentException("Unknown plugin tool");
        try {
            observer.accept(name,args);
            if (plugins.get().get(key) != child) throw new IllegalStateException("Plugin changed");
            return route.target.invoke(original,args);
        } finally { Takeover.clear(); }
    }

    private JSONObject call(String group, String name, JSONObject args) throws Exception {
        Route route = routes.get(name);
        if (route == null || (group != null && !group.equals(route.group))) throw new IllegalArgumentException("未知工具");
        try {
            observer.accept(name, args);
            return route.target.invoke(name, args);
        } finally { Takeover.clear(); }
    }
}
