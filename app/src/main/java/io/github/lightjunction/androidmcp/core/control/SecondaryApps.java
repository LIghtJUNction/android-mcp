package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Display;
import io.github.lightjunction.androidmcp.core.Ui;
import java.util.*;
import org.json.JSONArray;

/** Local secondary-display grants are independent of accessibility and remote management. */
public final class SecondaryApps {
    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("secondary-apps",Context.MODE_PRIVATE);
    }
    private static Set<String> saved(Context c) {
        return new TreeSet<>(settings(c).getStringSet("packages",Collections.emptySet()));
    }
    public static JSONArray allowed(Context c) {
        return new JSONArray(saved(c));
    }
    public static void edit(Activity activity) {
        if (activity.getDisplay()==null || activity.getDisplay().getDisplayId()!=Display.DEFAULT_DISPLAY) return;
        Ui ui=Ui.of(activity);
        Map<String,String> names=AccessApps.catalog(activity);
        List<String> packages=new ArrayList<>(names.keySet());
        Set<String> chosen=saved(activity);
        chosen.retainAll(packages);
        packages.sort(Comparator.comparing((String p)->!chosen.contains(p)).thenComparing(names::get));
        boolean[] flags=new boolean[packages.size()];
        String[] labels=new String[flags.length];
        for(int i=0;i<flags.length;i++) {
            String p=packages.get(i);
            flags[i]=chosen.contains(p);
            labels[i]=names.get(p)+"\n"+p;
        }
        AlertDialog dialog=new AlertDialog.Builder(activity,ui.dialogTheme())
                .setTitle(ui.t("允许在副屏操作的应用","允許在副螢幕操作的應用","Apps allowed on secondary displays"))
                .setMultiChoiceItems(labels,flags,(d,i,on)->{
                    if(on) chosen.add(packages.get(i)); else chosen.remove(packages.get(i));
                }).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(ui.t("保存","儲存","Save"),(d,w)->{
                    if(activity.getDisplay()!=null && activity.getDisplay().getDisplayId()==Display.DEFAULT_DISPLAY) {
                        settings(activity).edit().putStringSet("packages",new TreeSet<>(chosen)).apply();
                        activity.getSharedPreferences("plugins-v1",Context.MODE_PRIVATE).edit()
                                .putBoolean("_secondary_local",true).apply();
                    }
                }).show();
        dialog.getListView().setFilterTouchesWhenObscured(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
    private SecondaryApps() {}
}
