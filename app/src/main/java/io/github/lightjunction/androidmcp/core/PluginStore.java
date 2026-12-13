package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.ParcelFileDescriptor;
import java.io.*;
import org.json.*;
import java.util.*;

/** The phone owns trust records. Remote calls can only toggle approved versions. */
public final class PluginStore {
    static final String GROUP = "[a-z][a-z0-9]{0,31}";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plugins-v1", Context.MODE_PRIVATE);
    }

    /** Optional factory ZIPs belong to this signed build only. Never reload a removed plugin. */
    public static synchronized void provision(Context c) {
        SharedPreferences p = prefs(c);
        try {
            long build = c.getPackageManager().getPackageInfo(c.getPackageName(),0).getLongVersionCode();
            if (p.getLong("_factoryBuild",-1)==build) return;
            if (p.getBoolean("_provisioned",false)) {
                updateFactory(c,p);
                save(p.edit().putLong("_factoryBuild",build));
                return;
            }
            String[] names = c.getAssets().list("factory-plugins");
            if (names!=null && names.length>0 && snapshot(c).getJSONArray("plugins").length()==0) {
                try (Batch batch = new Batch(c)) {
                    for (String name : names) {
                        if (!name.matches("[a-z][a-z0-9]{0,31}[.]zip")) throw new IOException("Invalid factory name");
                        try (InputStream in = c.getAssets().open("factory-plugins/"+name)) {
                            PluginArchive archive = PluginArchive.read(in);
                            if (!name.equals(archive.record().getString("group")+".zip"))
                                throw new IOException("Factory group mismatch");
                            batch.add(archive);
                        }
                    }
                    batch.commit();
                }
            }
            save(p.edit().putBoolean("_provisioned",true).putLong("_factoryBuild",build));
        } catch(Exception error) {
            android.util.Log.e("AndroidMCP","Factory ZIP import failed",error);
        }
    }

    // A signed host can upgrade a previously bundled digest. Never adopt an
    // external source, reinstall a removed group or reset local preferences.
    static boolean bundled(JSONObject previous, String pins) {
        return previous != null && !previous.has("source") && "zip".equals(previous.optString("format"))
                && previous.optString("sha256").matches("[0-9a-f]{64}")
                && Arrays.asList(pins.split(",")).contains(previous.optString("sha256"));
    }

    private static void updateFactory(Context c, SharedPreferences prefs) throws Exception {
        Properties pins = new Properties();
        try (InputStream in = c.getAssets().open("factory-pins.properties")) { pins.load(in); }
        catch (FileNotFoundException none) { return; }
        try (Batch batch = new Batch(c)) {
            boolean changed = false;
            for (String group : pins.stringPropertyNames()) {
                if (!group.matches(GROUP) || !prefs.contains(group)) continue;
                JSONObject old = new JSONObject(prefs.getString(group,""));
                if (!bundled(old,pins.getProperty(group))) continue;
                try (InputStream in = c.getAssets().open("factory-plugins/" + group + ".zip")) {
                    PluginArchive next = PluginArchive.read(in);
                    JSONObject record = next.record();
                    if (!group.equals(record.getString("group"))) throw new IOException("Factory group mismatch");
                    if (record.getLong("versionCode") <= old.getLong("versionCode")) continue;
                    if (!old.optString("configSchema","[]").equals(record.optString("configSchema","[]"))
                            && old.has("configSchema")) continue;
                    batch.add(next);
                    changed = true;
                }
            }
            if (changed) batch.commit();
        }
    }

    // The integrated distribution owns all plugin settings on the phone.
    static boolean localOnly(Context c) {
        return KernelRoot.bundled(c) || KernelRoot.enabled(c);
    }

    static boolean remote(Context c) { return !localOnly(c) && prefs(c).getBoolean("_remote", true); }
    static synchronized void remote(Context c, boolean value) {
        save(prefs(c).edit().putBoolean("_remote", value));
    }

    static void save(SharedPreferences.Editor edit) {
        if (!edit.commit()) throw new IllegalStateException("Plugin settings unavailable");
    }

    static JSONObject installed(Context c, String pkg, String group) throws Exception {
        PackageInfo p = c.getPackageManager().getPackageInfo(pkg,0);
        if (!p.applicationInfo.enabled || p.applicationInfo.splitSourceDirs != null && p.applicationInfo.splitSourceDirs.length > 0)
            throw new IllegalArgumentException("Single enabled APK required");
        String hash = Plugins.digest(p.applicationInfo.sourceDir);
        Plugins.Spec.parse(pkg + ":" + hash + ":" + group);
        return new JSONObject().put("package",pkg).put("group",group).put("sha256",hash)
                .put("versionCode",p.getLongVersionCode()).put("versionName",p.versionName == null ? "" : p.versionName)
                .put("enabled",true);
    }

    static void validate(JSONObject old, JSONObject next) throws JSONException {
        String group = next.getString("group");
        if (!group.matches(GROUP)) throw new IllegalArgumentException("Invalid group");
        if (old == null) return;
        if (!old.getString("package").equals(next.getString("package")))
            throw new IllegalArgumentException("Group in use");
        // A pinned target may be narrowed from legacy metadata but never changed in place.
        if (old.has("targetPackage") && !old.getString("targetPackage").equals(next.optString("targetPackage")))
            throw new IllegalArgumentException("Plugin target changed");
        long version = next.getLong("versionCode");
        if (version < old.getLong("versionCode") || version == old.getLong("versionCode")
                && !next.getString("sha256").equals(old.getString("sha256")))
            throw new IllegalArgumentException("Increase versionCode before replacing this plugin");
    }

    /** Only accepts a bounded catalog from the local shell for an already approved digest. */
    public static synchronized void catalog(Context c,JSONObject data) throws JSONException {
        String group=data.getString("group"), digest=data.getString("sha256");
        if(!group.matches(GROUP) || !digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
        JSONObject item=new JSONObject(prefs(c).getString(group,"{}"));
        if(!item.optBoolean("enabled") || !digest.equals(item.optString("sha256"))) throw new SecurityException();
        JSONArray names=data.getJSONArray("names");
        if(names.length()>256)throw new IllegalArgumentException();
        for(int i=0;i<names.length();i++) {
            if(!names.getString(i).matches("[a-z][a-z0-9_]{0,63}")) throw new IllegalArgumentException();
        }
        SharedPreferences cache=c.getSharedPreferences("plugin-catalog",Context.MODE_PRIVATE);
        if(!names.toString().equals(cache.getString(digest,"")))
            cache.edit().putString(digest,names.toString()).apply();
    }

    static JSONArray availableTools(Context c, JSONObject item) {
        try {
            return new JSONArray(c.getSharedPreferences("plugin-catalog",Context.MODE_PRIVATE)
                    .getString(item.optString("sha256"),"[]"));
        } catch (Exception missing) { return new JSONArray(); }
    }

    // The full snapshot crosses Binder as one UTF-16 string. Leave space for other transactions.
    private static void checkSize(SharedPreferences p, Map<String,JSONObject> replacements) {
        int chars = 0;
        for (var entry : p.getAll().entrySet())
            if (entry.getKey().matches(GROUP) && !replacements.containsKey(entry.getKey()))
                chars += entry.getValue().toString().length();
        for (JSONObject item : replacements.values()) chars += item.toString().length();
        if (chars > 256*1024) throw new IllegalStateException("Plugin data too large");
    }

    /** Only the local settings dialog changes configuration. Never dispatched over RPC. */
    static synchronized void configure(Context c, String group, long version, JSONObject settings) throws Exception {
        SharedPreferences p = prefs(c);
        if (!group.matches(GROUP) || !p.contains(group)) throw new IllegalArgumentException("Unknown plugin");
        String old = p.getString(group,"");
        JSONObject item = new JSONObject(old);
        if (!"zip".equals(item.optString("format")) || item.getLong("versionCode")!=version)
            throw new IllegalStateException("Plugin changed");
        item.put("settings",PluginConfig.settings(item,settings));
        item.put("settingsRevision",item.optLong("settingsRevision",0)+1);
        checkSize(p,Collections.singletonMap(group,item));
        if (!p.edit().putString(group,item.toString()).commit()) {
            p.edit().putString(group,old).commit();
            throw new IOException("Cannot save plugin settings");
        }
        PluginJournal.add(c,group,PluginJournal.Event.CONFIGURED);
    }

    // Read the latest phone choices at commit time. The ZIP cannot set its own update URL,
    // re-enable a disabled plugin, or widen the tool selection saved on this device.
    static void carryForward(JSONObject old, JSONObject next) throws JSONException {
        if (old==null) return;
        next.put("enabled",old.optBoolean("enabled",true));
        if (!next.has("source") && old.has("source")) next.put("source",old.getString("source"));
        if (old.has("settings")) {
            JSONObject settings = new JSONObject(old.getJSONObject("settings").toString());
            long revision = old.optLong("settingsRevision",0);
            if (!old.optString("configSchema","[]").equals(next.optString("configSchema","[]"))) {
                settings.remove("values");
                revision++;
            }
            next.put("settings",settings).put("settingsRevision",revision);
        }
    }

    private static File directory(Context c) {
        return new File(c.getFilesDir(),"plugins");
    }

    private static File file(Context c, String digest) {
        if (digest == null || !digest.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid plugin digest");
        return new File(directory(c),digest + ".zip");
    }

    static boolean present(Context c, JSONObject item) {
        return file(c,item.optString("sha256")).isFile();
    }

    /** Called by the shell-only provider. No path supplied by the caller is ever opened. */
    public static synchronized ParcelFileDescriptor open(Context c, String digest) throws Exception {
        File source = file(c,digest);
        JSONArray list = snapshot(c).getJSONArray("plugins");
        for (int i=0; i<list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            if ("zip".equals(item.optString("format")) && item.getBoolean("enabled")
                    && digest.equals(item.getString("sha256"))) {
                if (!digest.equals(Plugins.digest(source.getPath())))
                    throw new SecurityException("Plugin digest changed");
                return ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY);
            }
        }
        throw new SecurityException("Plugin not approved or disabled");
    }

    /** Remove only unreferenced private archives, including leftovers after an interrupted commit. */
    static synchronized void prune(Context c) throws JSONException {
        File[] files = directory(c).listFiles();
        if (files==null) return;
        Set<String> keep = new HashSet<>();
        JSONArray list = snapshot(c).getJSONArray("plugins");
        for (int i=0; i<list.length(); i++)
            keep.add(list.getJSONObject(i).getString("sha256") + ".zip");
        for (File f : files) {
            String name = f.getName();
            if (name.matches("[a-f0-9]{64}[.]zip") && !keep.contains(name)
                    || name.startsWith("import-") && name.endsWith(".part")
                    && f.lastModified() < System.currentTimeMillis()-86_400_000L)
                f.delete();
        }
    }

    static void install(Context c, PluginArchive archive) throws Exception {
        try (Batch batch = new Batch(c)) {
            batch.add(archive);
            batch.commit();
        }
    }

    /** Stage one bounded archive at a time. A single preference commit publishes the whole batch. */
    static final class Batch implements AutoCloseable {
        private final Context context;
        private final Map<String,JSONObject> items = new LinkedHashMap<>();
        private final Map<String,File> staged = new LinkedHashMap<>();
        private boolean closed;

        Batch(Context c) { context = c; }

        void add(PluginArchive archive) throws Exception { add(archive,""); }

        void add(PluginArchive archive, String source) throws Exception {
            JSONObject item = archive.record();
            if (item.has("targetPackage")) item.put("activation",UUID.randomUUID().toString());
            item.remove("source");
            if (!source.isEmpty()) item.put("source",source);
            String group = item.getString("group");
            if (closed || items.size()>=64 || items.containsKey(group))
                throw new IllegalArgumentException("Duplicate or excess plugin");
            if (!"zip".equals(item.getString("format"))) throw new IllegalArgumentException("ZIP required");
            String previous = prefs(context).getString(group,null);
            validate(previous==null ? null : new JSONObject(previous),item);
            File dir = directory(context);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Plugin storage");
            File f = File.createTempFile("import-", ".part", dir);
            staged.put(group,f);
            try (FileOutputStream out = new FileOutputStream(f)) {
                if (!f.setReadOnly()) throw new IOException("Cannot protect plugin");
                out.write(archive.bytes());
                out.getFD().sync();
            }
            items.put(group,item);
        }

        void commit() throws Exception {
            synchronized (PluginStore.class) {
                if (closed || items.isEmpty() || items.size()!=staged.size())
                    throw new IllegalStateException("Incomplete import");
                SharedPreferences p = prefs(context);
                SharedPreferences.Editor edit = p.edit(), undo = p.edit();
                Set<String> installed = new HashSet<>();
                int count = snapshot(context).getJSONArray("plugins").length();
                for (var entry : items.entrySet()) {
                    String key = entry.getKey(), previous = p.getString(key,null);
                    JSONObject old = previous==null ? null : new JSONObject(previous);
                    validate(old,entry.getValue());
                    carryForward(old,entry.getValue());
                    if (previous==null) { count++; installed.add(key); undo.remove(key); }
                    else undo.putString(key,previous);
                    edit.putString(key,entry.getValue().toString());
                }
                if (count>64) throw new IllegalStateException("Plugin limit reached");
                checkSize(p,items);
                try {
                    for (var entry : items.entrySet()) {
                        String digest = entry.getValue().getString("sha256");
                        File source = staged.get(entry.getKey()), target = file(context,digest);
                        if (!digest.equals(Plugins.digest(source.getPath())))
                            throw new SecurityException("Staged plugin changed");
                        if (!source.renameTo(target)) throw new IOException("Cannot store plugin");
                    }
                    // SharedPreferences updates its memory cache even on a failed disk write.
                    if (!edit.commit()) {
                        undo.commit();
                        throw new IOException("Failed saving plugin approvals");
                    }
                    for(String group:items.keySet()) PluginJournal.add(context,group,
                            installed.contains(group) ? PluginJournal.Event.INSTALLED : PluginJournal.Event.UPDATED);
                } finally {
                    close();
                    prune(context);
                }
            }
        }

        @Override public void close() {
            closed = true;
            for (File f : staged.values()) f.delete();
            staged.clear();
        }
    }

    static synchronized JSONObject snapshot(Context c) throws JSONException {
        JSONArray list = new JSONArray();
        for (var item : new TreeMap<>(prefs(c).getAll()).entrySet())
            if (item.getKey().matches(GROUP)) list.put(new JSONObject((String)item.getValue()));
        return new JSONObject().put("plugins",list).put("remote",remote(c));
    }

    static synchronized JSONObject change(Context c,String action,String group,long version) throws JSONException {
        SharedPreferences p = prefs(c);
        if (!group.matches(GROUP) || !p.contains(group)) throw new IllegalArgumentException("Unknown plugin");
        JSONObject entry = new JSONObject(p.getString(group,""));
        if (entry.getLong("versionCode") != version) throw new IllegalStateException("Version changed");
        if ("forget".equals(action)) {
            save(p.edit().remove(group));
            PluginJournal.add(c,group,PluginJournal.Event.REMOVED);
            prune(c);
        }
        else {
            if (!"enable".equals(action) && !"disable".equals(action)) throw new IllegalArgumentException();
            boolean enable = "enable".equals(action);
            if (enable==entry.getBoolean("enabled")) return entry;
            if (entry.has("targetPackage"))
                entry.put("activation",UUID.randomUUID().toString());
            entry.put("enabled",enable);
            save(p.edit().putString(group,entry.toString()));
            PluginJournal.add(c,group,enable ? PluginJournal.Event.ENABLED : PluginJournal.Event.DISABLED);
        }
        return entry;
    }

    // Recompute from phone-owned state. Never accept an app name or revision supplied by a tool.
    private static String scopeId(Context c,JSONObject item) throws JSONException {
        if (!item.has("targetPackage") || !item.getBoolean("enabled") || !KernelRoot.enabled(c)) return "";
        String grant=io.github.lightjunction.androidmcp.core.control.SecondaryApps.grant(c,item.getString("targetPackage"));
        if (grant.isEmpty()) return "";
        return PluginScope.id(item,grant,KernelRoot.connectionId());
    }

    public static synchronized JSONObject dispatch(Context c, JSONObject data) throws JSONException {
        String action = data.getString("action");
        if ("snapshot".equals(action)) {
            JSONObject state = snapshot(c);
            if (KernelRoot.bundled(c) && !KernelRoot.enabled(c))
                state.put("secondaryApps",new JSONArray());
            else if (KernelRoot.enabled(c) || prefs(c).contains("_secondary_local"))
                state.put("secondaryApps",io.github.lightjunction.androidmcp.core.control.SecondaryApps.allowed(c));
            JSONArray items=state.getJSONArray("plugins");
            for (int i=0;i<items.length();i++) {
                JSONObject item=items.getJSONObject(i);
                if (item.has("targetPackage")) item.put("scopeId",scopeId(c,item));
            }
            return state;
        }
        if ("event".equals(action)) {
            String key=data.getString("group");
            if (!key.matches(GROUP)) throw new IllegalArgumentException("Invalid group");
            PluginJournal.Event event=PluginJournal.Event.valueOf(data.getString("event"));
            if (!event.runtime()) throw new IllegalArgumentException("Invalid runtime event");
            JSONObject item=new JSONObject(prefs(c).getString(key,"{}"));
            if (item.optBoolean("enabled") && item.getString("sha256").equals(data.getString("sha256")))
                PluginJournal.add(c,key,event);
            return new JSONObject();
        }
        if ("checkScope".equals(action)) {
            String key=data.getString("group");
            if (!key.matches(GROUP)) throw new IllegalArgumentException("Invalid group");
            String stored=prefs(c).getString(key,null);
            String current=stored==null ? "" : scopeId(c,new JSONObject(stored));
            return new JSONObject().put("current",!current.isEmpty() && current.equals(data.getString("scopeId")));
        }
        if (!remote(c)) return new JSONObject().put("error","Plugin management disabled on phone");
        if ("enable".equals(action) || "disable".equals(action)) {
            try { return change(c,action,data.getString("group"),data.getLong("versionCode")); }
            catch (IllegalArgumentException | IllegalStateException e) { return new JSONObject().put("error",e.getMessage()); }
        }
        throw new IllegalArgumentException("Unsupported operation");
    }
}
