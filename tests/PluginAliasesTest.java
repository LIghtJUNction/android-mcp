package io.github.lightjunction.androidmcp.core;

import org.json.*;
import java.util.*;

public final class PluginAliasesTest {
    private static JSONArray catalog(String... names) throws Exception {
        JSONArray result = new JSONArray();
        for (String name : names) result.put(new JSONObject().put("name",name));
        return result;
    }

    private static Set<String> names(Rpc.Handler h) throws Exception {
        Set<String> result = new HashSet<>();
        JSONArray tools = h.tools();
        for (int i=0; i<tools.length(); i++)
            if (!result.add(tools.getJSONObject(i).getString("name")))
                throw new AssertionError("Duplicate tool");
        return result;
    }

    private static void reject(Rpc.Handler h, String name) throws Exception {
        try { h.call(name,new JSONObject()); throw new AssertionError(name); }
        catch (IllegalArgumentException expected) {}
    }

    public static void main(String[] args) throws Exception {
        var live = new HashMap<String,Router>();
        Router main = new Router(), android = new Router(), other = new Router();
        main.plugins = () -> live;
        var observed = new ArrayList<String>();
        main.onToolCall((name,a) -> observed.add(name));
        Router.Call echo = (name,a) -> a.put("local",name);
        android.add("ext_android",catalog("screen","background_start"),echo);
        other.add("ext_chat",catalog("status"),echo);
        other.add("ext_plugin",catalog("list","hidden"),echo);
        other.add("ext_virtual",catalog("camera_show"),echo);
        live.put("ext_android",android);
        live.put("ext_chat",other);
        live.put("ext_plugin",other);
        live.put("ext_virtual",other);
        main.add("plugin",catalog("list"),(n,a) -> a.put("core",true));
        main.add("virtual_camera",catalog("status"),echo);
        reject(main,"android_screen");
        if (names(main).size()!=8) throw new AssertionError("Names before aliases");
        var allow = new HashSet<>(Set.of("android","plugin","virtual"));
        main.enableAliases(allow);
        allow.add("chat");
        Set<String> all = names(main);
        if (all.size()!=10 || !all.containsAll(Set.of("android_screen","android_background_start",
                "ext_android_screen","ext_android_background_start","ext_chat_status")))
            throw new AssertionError(all);
        if (!main.call("plugin_list",new JSONObject()).getBoolean("core")) throw new AssertionError();
        reject(main,"plugin_hidden");
        reject(main,"virtual_camera_show");
        reject(main,"chat_status");
        reject(main,"ext_android_status");
        var scopes=main.scopedHandlers();
        if (!names(scopes.get("android")).equals(Set.of("android_screen"))
                || !names(scopes.get("android_background")).equals(Set.of("android_background_start")))
            throw new AssertionError();
        reject(scopes.get("android"),"android_background_start");
        reject(scopes.get("android_background"),"android_screen");
        reject(scopes.get("ext_android"),"android_screen");
        reject(scopes.get("android"),"ext_android_screen");
        reject(scopes.get("ext_chat"),"ext_plugin_list");
        observed.clear();
        if (!"screen".equals(main.call("android_screen",new JSONObject()).getString("local"))
                || !"background_start".equals(scopes.get("android_background")
                    .call("android_background_start",new JSONObject()).getString("local")))
            throw new AssertionError();
        main.call("ext_android_screen",new JSONObject());
        if (!observed.equals(List.of("android_screen","android_background_start","ext_android_screen")))
            throw new AssertionError(observed);
        main.onToolCall((name,a) -> live.remove("ext_android"));
        try { main.call("android_screen",new JSONObject()); throw new AssertionError(); }
        catch (IllegalStateException revokedDuringObservation) {}
        if (names(main).contains("android_screen") || !names(scopes.get("android")).isEmpty())
            throw new AssertionError();
        reject(main,"android_screen");
        reject(main,"ext_android_screen");
        reject(scopes.get("android"),"android_screen");
        Router replacement = new Router();
        replacement.add("ext_android",catalog("screen"),echo);
        live.put("ext_android",replacement);
        reject(scopes.get("android"),"android_screen");
        if (!names(main.scopedHandlers().get("android")).equals(Set.of("android_screen")))
            throw new AssertionError();
        System.out.println("Plugin aliases OK");
    }
}
