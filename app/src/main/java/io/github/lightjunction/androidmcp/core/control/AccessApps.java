package io.github.lightjunction.androidmcp.core.control;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;

/** Both the phone and RPC use this catalog and the same atomic grant update. */
final class AccessApps {
    private static final String ALLOWED = "allowed", REMOTE = "remoteManagement", VERSION = "version";
    private AccessApps() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("accessibility",Context.MODE_PRIVATE);
    }

    static Set<String> enabled(Context c) {
        return prefs(c).getStringSet(ALLOWED, Collections.emptySet());
    }

    static boolean remote(Context c) { return prefs(c).getBoolean(REMOTE,false); }
    static long version(Context c) { return prefs(c).getLong(VERSION,0); }

    // Only the local settings activity may change the management grant.
    static synchronized void remote(Context c, boolean value) {
        if (!prefs(c).edit().putBoolean(REMOTE,value).putLong(VERSION,version(c)+1).commit())
            throw new IllegalStateException("无法保存管理设置，请检查存储空间");
    }

    static boolean eligible(Context c, ApplicationInfo app) {
        return app != null && app.enabled && android.os.Process.isApplicationUid(app.uid)
                && app.uid != android.os.Process.myUid() && !c.getPackageName().equals(app.packageName)
                && (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
    }

    static Map<String,String> catalog(Context c) {
        return catalog(c,true);
    }

    static Map<String,String> catalog(Context c,boolean labels) {
        PackageManager pm = c.getPackageManager();
        Map<String,String> names = new TreeMap<>();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo match : pm.queryIntentActivities(intent,0)) {
            if (match.activityInfo == null || !match.activityInfo.exported) continue;
            ApplicationInfo app = match.activityInfo.applicationInfo;
            if (!eligible(c,app) || names.containsKey(app.packageName)) continue;
            if (!labels) { names.put(app.packageName,app.packageName); continue; }
            String label = app.loadLabel(pm).toString().replaceAll("[\\p{Cntrl}\\p{Cf}]"," ").trim();
            if (label.length() > 128) label = label.substring(0,label.offsetByCodePoints(0,Math.min(100,label.codePointCount(0,label.length()))));
            names.put(app.packageName,label.isEmpty() ? app.packageName : label);
        }
        return names;
    }

    private static void write(Context c, Set<String> next) {
        if (!prefs(c).edit().putStringSet(ALLOWED,next).putLong(VERSION,version(c)+1).commit())
            throw new IllegalStateException("保存未确认，请刷新应用列表");
    }

    record Change(long version, Set<String> before, int count) {}

    static synchronized Change local(Context c, Set<String> eligible, Set<String> targets, boolean enable) {
        Set<String> before = enabled(c);
        Set<String> next = AccessScope.change(before,eligible,targets,enable ? "enable" : "disable");
        if (!next.equals(before)) write(c,next);
        int changed = 0;
        for (String pkg : targets) if (before.contains(pkg) != next.contains(pkg)) changed++;
        return new Change(version(c),before,changed);
    }

    static synchronized void undo(Context c, Change change) {
        if (version(c) != change.version()) throw new IllegalStateException("应用范围已变化，请核对当前列表");
        write(c,change.before());
    }

    private static void requireRemote(Context c) {
        if (!remote(c)) throw new IllegalStateException("请在手机的无障碍模式中开启「允许 MCP 管理」");
    }

    static JSONObject manage(Context c, String name, JSONObject args, Runnable guard) throws JSONException {
        guard.run();
        requireRemote(c);
        long started = version(c);
        Map<String,String> names = catalog(c);
        Set<String> eligible = names.keySet();
        // Do the package manager work outside either lock. Serialize with local takeover
        // and with revocation of the phone's independent management grant.
        synchronized (ControlStore.class) {
            synchronized (AccessApps.class) {
                guard.run();
                requireRemote(c);
                Set<String> before = enabled(c);
                String rev = AccessScope.revision(eligible,before,version(c));
                if (version(c) != started || args.has("revision") && !rev.equals(args.getString("revision")))
                    throw new IllegalStateException("应用范围已变化，请重新调用 accessibility_apps");
                JSONObject result;
                if ("apps".equals(name)) {
                    result = AccessScope.page(names,before,args);
                } else {
                    Set<String> targets = AccessScope.targets(args,eligible);
                    Set<String> next = AccessScope.change(before,eligible,targets,args.getString("action"));
                    int changed = 0;
                    for (String pkg : targets) if (before.contains(pkg) != next.contains(pkg)) changed++;
                    if (!next.equals(before)) write(c,next);
                    rev = AccessScope.revision(eligible,next,version(c));
                    result = new JSONObject().put("action",args.getString("action"))
                            .put("targetCount",targets.size()).put("changed",changed);
                }
                return result.put("revision",rev).put("total",eligible.size()).put("allowedCount",enabled(c).size());
            }
        }
    }
}
