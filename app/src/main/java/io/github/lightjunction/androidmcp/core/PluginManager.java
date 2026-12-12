package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.pm.PackageInfo;
import io.github.lightjunction.androidmcp.core.control.ControlLink;
import org.json.*;
import java.util.*;
import static io.github.lightjunction.androidmcp.core.Schema.tool;

/** Reconcile phone approvals before discovery and dispatch, including scoped HTTP calls. */
final class PluginManager implements Rpc.Handler {
    private final Context shell, system;
    private record Loaded(Plugins.Spec spec, String path, Router router) {}
    private final Map<String,Loaded> loaded = new HashMap<>();
    private final Map<String,JSONObject> startup = new LinkedHashMap<>();

    PluginManager(Context shell, Context system, String[] args) throws Exception {
        this.shell = shell;
        this.system = system;
        for (String arg : args) {
            if (!arg.startsWith("--plugin=")) continue;
            Plugins.Spec spec = Plugins.Spec.parse(arg.substring(9));
            JSONObject item = PluginStore.installed(shell,spec.pkg(),spec.group());
            if (!spec.digest().equals(item.getString("sha256"))) throw new SecurityException("APK digest mismatch");
            if (startup.put(spec.group(),item) != null) throw new IllegalArgumentException("Duplicate plugin");
        }
        if (!startup.isEmpty()) refresh(true);
    }

    public JSONArray tools() throws JSONException {
        return new JSONArray()
            .put(tool("list","List approved plugins, installed versions, active states and management permission.",""))
            .put(tool("install","Open the phone APK picker for installation or upgrade. Local approval required.","!group"))
            .put(tool("enable","Enable an approved plugin at its pinned version.","!group !versionCode:integer"))
            .put(tool("disable","Stop routing new calls to a plugin.","!group !versionCode:integer"))
            .put(tool("uninstall","Request removal on the phone. Android confirmation required.","!group !versionCode:integer"));
    }

    private JSONObject request(JSONObject data) throws Exception {
        JSONObject state = ControlLink.call("plugins",data.toString());
        if (state.has("error")) throw new IllegalStateException(state.getString("error"));
        return state;
    }

    synchronized Map<String,Router> active() {
        Map<String,Router> result = new TreeMap<>();
        try {
            refresh(false);
            loaded.forEach((name,item) -> result.put("ext_"+name,item.router));
        } catch (Exception unavailable) { loaded.clear(); }
        return result;
    }

    private JSONObject refresh(boolean strict) throws Exception {
        JSONObject state = request(new JSONObject().put("action","snapshot"));
        JSONArray list = state.getJSONArray("plugins");
        Map<String,JSONObject> items = new LinkedHashMap<>();
        for (int i=0; i<list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            items.put(item.getString("group"), item);
        }
        for (var entry : startup.entrySet()) {
            JSONObject previous = items.putIfAbsent(entry.getKey(), entry.getValue());
            if (previous == null) list.put(entry.getValue());
            else if (strict && !previous.getString("sha256").equals(entry.getValue().getString("sha256")))
                throw new IllegalStateException("Conflicting startup group");
        }
        loaded.keySet().retainAll(items.keySet());
        for (var entry : items.entrySet()) {
            String group = entry.getKey();
            JSONObject item = entry.getValue();
            item.put("active",false);
            item.remove("error");
            if (!item.getBoolean("enabled")) loaded.remove(group);
            try {
                String pkg = item.getString("package");
                PackageInfo p = shell.getPackageManager().getPackageInfo(pkg,0);
                String path = p.applicationInfo.sourceDir;
                item.put("installedVersionCode",p.getLongVersionCode()).put("installedVersionName",p.versionName);
                if (p.getLongVersionCode()!=item.getLong("versionCode") || !p.applicationInfo.enabled)
                    throw new IllegalStateException("Version changed or package disabled");
                if (!item.getBoolean("enabled")) continue;
                Plugins.Spec spec = new Plugins.Spec(pkg,item.getString("sha256"),group);
                Loaded current = loaded.get(group);
                if (current == null || !current.spec.equals(spec) || !path.equals(current.path))
                    loaded.put(group,new Loaded(spec,path,Plugins.open(shell,system,spec)));
                item.put("active",true);
            } catch (Exception | LinkageError failure) {
                loaded.remove(group);
                if (strict && startup.containsKey(group)) throw failure;
                item.put("error",failure.getClass().getSimpleName());
            }
        }
        return state;
    }

    public synchronized JSONObject call(String name,JSONObject args) throws Exception {
        JSONObject state = refresh(false);
        if ("list".equals(name)) return state.getBoolean("remote") ? state : new JSONObject().put("remote",false);
        if (!state.getBoolean("remote")) throw new IllegalStateException("Plugin management disabled on phone");
        String group = args.getString("group");
        if (!group.matches(PluginStore.GROUP)) throw new IllegalArgumentException("Invalid group");
        if ("install".equals(name)) return prompt(name,group,-1);
        Object value = args.opt("versionCode");
        if (!(value instanceof Integer || value instanceof Long)) throw new IllegalArgumentException("Expected versionCode");
        long version = args.getLong("versionCode");
        JSONArray list = state.getJSONArray("plugins");
        for (int i=0; i<list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            if (!group.equals(item.getString("group"))) continue;
            if (version != item.getLong("versionCode")) throw new IllegalStateException("Version changed");
            if ("uninstall".equals(name)) return prompt(name,group,version);
            if (!"enable".equals(name) && !"disable".equals(name)) throw new IllegalArgumentException();
            if ("enable".equals(name) && item.has("error")) throw new IllegalStateException("Verify the installed plugin version");
            if (startup.get(group)==item) item.put("enabled","enable".equals(name));
            else request(new JSONObject().put("action",name).put("group",group).put("versionCode",version));
            refresh(false);
            if ("enable".equals(name) && !loaded.containsKey(group)) {
                if (startup.get(group)==item) item.put("enabled",false);
                else request(new JSONObject().put("action","disable").put("group",group).put("versionCode",version));
                throw new IllegalStateException("Plugin failed to load");
            }
            return new JSONObject().put("group",group).put("versionCode",version).put("active",loaded.containsKey(group));
        }
        throw new IllegalArgumentException("Unknown plugin");
    }

    private JSONObject prompt(String action,String group,long version) throws Exception {
        String pkg = "io.github.lightjunction.androidmcp.core";
        Process p = new ProcessBuilder("/system/bin/am","start","-f","0x20000000","--user","0","-n",pkg+"/.PluginActivity",
                "--es","action",action,"--es","group",group,"--el","version",Long.toString(version)).redirectErrorStream(true).start();
        String result = new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        if (p.waitFor()!=0 || result.contains("Error:")) throw new IllegalStateException("Cannot open plugin manager");
        return new JSONObject().put("group",group).put("pendingApproval",true);
    }
}
