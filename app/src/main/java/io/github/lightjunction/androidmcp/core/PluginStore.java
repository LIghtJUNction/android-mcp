package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import org.json.*;
import java.util.*;

/** The phone owns trust records. Remote calls can only toggle approved versions. */
public final class PluginStore {
    static final String GROUP = "[a-z][a-z0-9]{0,31}";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plugins-v1", Context.MODE_PRIVATE);
    }

    static boolean remote(Context c) { return prefs(c).getBoolean("_remote", true); }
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
        long version = next.getLong("versionCode");
        if (version < old.getLong("versionCode") || version == old.getLong("versionCode")
                && !next.getString("sha256").equals(old.getString("sha256")))
            throw new IllegalArgumentException("Increase versionCode before replacing this APK");
    }

    static synchronized void approve(Context c, JSONObject entry) throws JSONException {
        SharedPreferences p = prefs(c);
        String group = entry.getString("group");
        validate(p.contains(group) ? new JSONObject(p.getString(group,"")) : null,entry);
        if (!p.contains(group) && p.getAll().size() >= 65) throw new IllegalStateException("Plugin limit reached");
        save(p.edit().putString(group,entry.toString()));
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
        if ("forget".equals(action)) save(p.edit().remove(group));
        else {
            if (!"enable".equals(action) && !"disable".equals(action)) throw new IllegalArgumentException();
            entry.put("enabled","enable".equals(action));
            save(p.edit().putString(group,entry.toString()));
        }
        return entry;
    }

    public static synchronized JSONObject dispatch(Context c, JSONObject data) throws JSONException {
        String action = data.getString("action");
        if ("snapshot".equals(action)) return snapshot(c);
        if (!remote(c)) return new JSONObject().put("error","Plugin management disabled on phone");
        if ("enable".equals(action) || "disable".equals(action)) {
            try { return change(c,action,data.getString("group"),data.getLong("versionCode")); }
            catch (IllegalArgumentException | IllegalStateException e) { return new JSONObject().put("error",e.getMessage()); }
        }
        throw new IllegalArgumentException("Unsupported operation");
    }
}
