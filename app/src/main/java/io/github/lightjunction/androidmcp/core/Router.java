package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import io.github.lightjunction.androidmcp.core.Rpc.Handler;
import org.json.*;
import java.util.*;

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

    PluginManager plugins;

    public JSONArray tools() throws Exception {
        if (plugins == null) return catalog;
        JSONArray all = new JSONArray();
        for (int i=0; i<catalog.length(); i++) all.put(catalog.get(i));
        for (Router child : plugins.active().values())
            for (int i=0; i<child.catalog.length(); i++) all.put(child.catalog.get(i));
        return all;
    }

    // Group membership comes from registration. For example, android_background is
    // a separate group even though its tool names also start with "android_".
    Map<String, Handler> scopedHandlers() {
        Map<String, Handler> result = new LinkedHashMap<>();
        groups.forEach((group, tools) -> result.put(group, new Handler() {
            public JSONArray tools() { return tools; }
            public JSONObject call(String name, JSONObject args) throws Exception {
                return Router.this.call(group, name, args);
            }
        }));
        if (plugins != null) {
            plugins.active().forEach((key, child) -> result.put(key, new Handler() {
                public JSONArray tools() {
                    return plugins.active().get(key) == child ? child.catalog : new JSONArray();
                }
                public JSONObject call(String name, JSONObject args) throws Exception {
                    return extension(key, child, name, args);
                }
            }));
        }
        return result;
    }

    public JSONObject call(String name, JSONObject args) throws Exception {
        if (plugins != null && name.startsWith("ext_")) {
            int end = name.indexOf('_',4);
            if (end > 4) {
                String key = name.substring(0,end);
                return extension(key, plugins.active().get(key), name, args);
            }
        }
        return call(null, name, args);
    }

    private JSONObject extension(String key, Router child, String name, JSONObject args) throws Exception {
        if (child == null || !child.routes.containsKey(name)) throw new IllegalArgumentException("Unknown plugin tool");
        try {
            observer.accept(name,args);
            if (plugins.active().get(key) != child) throw new IllegalStateException("Plugin changed");
            return child.routes.get(name).target.invoke(name,args);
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
