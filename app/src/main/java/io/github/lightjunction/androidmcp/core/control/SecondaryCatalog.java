package io.github.lightjunction.androidmcp.core.control;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.util.Map;
import java.util.TreeMap;

/** Only launchable, enabled third-party packages can use a secondary display. */
final class SecondaryCatalog {
    private SecondaryCatalog() {}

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
}
