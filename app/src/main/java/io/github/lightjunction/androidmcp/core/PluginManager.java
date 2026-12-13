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
    private record Identity(Plugins.Spec spec, String source, long version, String name, String dexDigest, long settingsRevision,
                            String target, String scopeId) {}
    private record Loaded(Identity identity, Plugins.Instance instance) {}
    private final Map<String,Loaded> loaded = new HashMap<>();
    private final Map<String,JSONObject> startup = new LinkedHashMap<>();
    // Once a group is managed by the phone, forgetting it must not silently restore a CLI plugin.
    private final Set<String> managed = new HashSet<>();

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
            .put(tool("install","Open the phone ZIP picker for import or upgrade. Local approval required.","!group"))
            .put(tool("enable","Enable an approved plugin at its pinned version.","!group !versionCode:integer"))
            .put(tool("disable","Stop routing new calls to a plugin.","!group !versionCode:integer"))
            .put(tool("uninstall","Request removal on the phone. Local confirmation required.","!group !versionCode:integer"));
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
            loaded.forEach((name,item) -> result.put("ext_"+name,item.instance.router));
        } catch (Exception unavailable) { return Collections.emptyMap(); }
        return result;
    }

    private void retire(String group) {
        Loaded old = loaded.remove(group);
        if (old != null) old.instance.close();
    }

    private JSONObject refresh(boolean strict) throws Exception {
        try {
            return reconcile(strict);
        } catch (Exception | LinkageError failure) {
            // Never keep adapters alive after a failed snapshot or partial startup.
            loaded.values().forEach(old -> old.instance.close());
            loaded.clear();
            throw failure;
        }
    }

    private JSONObject reconcile(boolean strict) throws Exception {
        JSONObject state = request(new JSONObject().put("action","snapshot"));
        if (state.has("secondaryApps") && PluginEnvironment.replaceScope(state.getJSONArray("secondaryApps")))
            for (String group : new ArrayList<>(loaded.keySet())) {
                // Legacy adapters cache the whole selection. Single-target adapters only depend on their grant.
                if (loaded.get(group).identity.target.isEmpty()) retire(group);
            }
        JSONArray list = state.getJSONArray("plugins");
        Map<String,JSONObject> items = new LinkedHashMap<>();
        for (int i=0; i<list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            if (items.put(item.getString("group"), item) != null)
                throw new IllegalStateException("Duplicate approved group");
        }
        for (var entry : startup.entrySet()) {
            String group = entry.getKey();
            JSONObject previous = items.get(group);
            if (previous != null) {
                if (strict && !previous.getString("sha256").equals(entry.getValue().getString("sha256")))
                    throw new IllegalStateException("Conflicting startup group");
                managed.add(group);
            } else if (!managed.contains(group)) {
                items.put(group, entry.getValue());
                list.put(entry.getValue());
            }
        }
        for (String old : new ArrayList<>(loaded.keySet()))
            if (!items.containsKey(old)) retire(old);
        for (var entry : items.entrySet()) {
            String group = entry.getKey();
            JSONObject item = entry.getValue();
            item.put("active",false);
            item.remove("error");
            if (!item.getBoolean("enabled")) retire(group);
            try {
                String pkg = item.getString("package");
                String format = item.has("format") ? item.getString("format") : "apk";
                long version = item.getLong("versionCode");
                String name = item.getString("versionName"), source;
                boolean zip = "zip".equals(format);
                if (zip) {
                    if (item.getInt("apiVersion") != 1) throw new IllegalStateException("Unsupported plugin API");
                    source = "zip";
                    item.put("installedVersionCode",version).put("installedVersionName",name);
                } else if ("apk".equals(format)) {
                    PackageInfo p = shell.getPackageManager().getPackageInfo(pkg,0);
                    source = p.applicationInfo.sourceDir;
                    item.put("installedVersionCode",p.getLongVersionCode()).put("installedVersionName",p.versionName);
                    if (p.getLongVersionCode()!=version || !p.applicationInfo.enabled)
                        throw new IllegalStateException("Version changed or package disabled");
                } else throw new IllegalArgumentException("Unknown plugin format");
                if (!item.getBoolean("enabled")) continue;
                Plugins.Spec spec = Plugins.Spec.parse(pkg + ":" + item.getString("sha256") + ":" + group);
                long revision = item.has("settingsRevision") ? item.getLong("settingsRevision") : 0;
                if (revision < 0) throw new IllegalArgumentException("Invalid settings revision");
                String target=item.optString("targetPackage"), scopeId=item.optString("scopeId");
                if (item.has("targetPackage") && (!zip || target.isEmpty() || scopeId.isEmpty()
                        || !PluginEnvironment.scope().contains(target))) {
                    retire(group);
                    item.put("error","TargetNotGranted");
                    continue;
                }
                Identity identity = new Identity(spec,source,version,name,item.optString("dexSha256",""),
                        revision,target,scopeId);
                Loaded current = loaded.get(group);
                if (current == null || !current.identity.equals(identity)) {
                    retire(group);
                    Plugins.Instance instance = zip ? Plugins.openZip(shell,system,spec,item) : Plugins.open(shell,system,spec);
                    loaded.put(group,new Loaded(identity,instance));
                    PluginJournal.report(group,spec.digest(),PluginJournal.Event.LOADED);
                    if (zip) {
                        try { ControlLink.catalog(group,spec.digest(),instance.availableTools); }
                        catch (Exception | LinkageError ignored) { /* Optional phone catalog cache. */ }
                    }
                }
                item.put("active",true);
            } catch (Exception | LinkageError failure) {
                retire(group);
                if (strict && startup.containsKey(group)) throw failure;
                item.put("error",failure.getClass().getSimpleName());
                PluginJournal.report(group,item.optString("sha256"),PluginJournal.Event.LOAD_FAILED);
            }
        }
        return state;
    }

    public synchronized JSONObject call(String name,JSONObject args) throws Exception {
        JSONObject state = refresh(false);
        if ("list".equals(name)) {
            if (!state.getBoolean("remote")) return new JSONObject().put("remote",false);
            JSONArray result = new JSONArray(), entries = state.getJSONArray("plugins");
            for (int i = 0; i < entries.length(); i++) {
                JSONObject visible = PluginConfig.publicView(entries.getJSONObject(i));
                Loaded current = loaded.get(visible.getString("group"));
                if (current != null) visible.put("availableTools", current.instance.availableTools);
                result.put(visible);
            }
            return new JSONObject().put("remote",true).put("plugins",result);
        }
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
        ActionBudget.device().take(pkg, ActionBudget.Kind.LAUNCH, -1);
        Process p = new ProcessBuilder("/system/bin/am","start","-f","0x20000000","--user","0","-n",pkg+"/.PluginActivity",
                "--es","action",action,"--es","group",group,"--el","version",Long.toString(version)).redirectErrorStream(true).start();
        String result = new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        if (p.waitFor()!=0 || result.contains("Error:")) throw new IllegalStateException("Cannot open plugin manager");
        return new JSONObject().put("group",group).put("pendingApproval",true);
    }
}
