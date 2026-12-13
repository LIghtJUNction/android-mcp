package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;
import java.text.Collator;
import java.util.*;
import org.json.JSONArray;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Only the local phone UI edits secondary display grants. */
public final class SecondaryApps {
    private static final String PACKAGES = "packages";
    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("secondary-apps",Context.MODE_PRIVATE);
    }

    private static Set<String> saved(Context c) {
        return settings(c).getStringSet(PACKAGES,null);
    }

    // Discovery and dispatch request snapshots frequently. Do not load app labels on that path.
    private static Set<String> available;
    private static long refreshAt;
    private static boolean listening;

    private static synchronized Set<String> catalog(Context c) {
        Context app=c.getApplicationContext();
        if (!listening) {
            IntentFilter changes=new IntentFilter();
            changes.addAction(Intent.ACTION_PACKAGE_ADDED);
            changes.addAction(Intent.ACTION_PACKAGE_REMOVED);
            changes.addAction(Intent.ACTION_PACKAGE_CHANGED);
            changes.addDataScheme("package");
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context,Intent event) {
                    synchronized (SecondaryApps.class) {
                        available=null;
                        if (event.getData()!=null) grants.invalidate(event.getData().getSchemeSpecificPart());
                    }
                }
            },changes);
            listening=true;
        }
        long now=SystemClock.elapsedRealtime();
        if (available==null || now>=refreshAt) {
            available=Set.copyOf(SecondaryCatalog.catalog(app,false).keySet());
            refreshAt=now+60_000;
        }
        return available;
    }

    // These IDs live in the phone provider. A process restart invalidates every old ID.
    private static final SecondaryGrants grants=new SecondaryGrants();

    public static synchronized String grant(Context c,String target) {
        Set<String> chosen=saved(c);
        boolean allowed=catalog(c).contains(target) && (chosen==null || chosen.contains(target));
        return grants.forTarget(target,allowed);
    }

    private static synchronized void save(Activity activity,Set<String> chosen) {
        SharedPreferences.Editor edit=settings(activity).edit();
        if (chosen==null) edit.remove(PACKAGES);
        else edit.putStringSet(PACKAGES,chosen);
        edit.apply();
        grants.restrict(chosen);
        activity.getSharedPreferences("plugins-v1",Context.MODE_PRIVATE).edit()
                .putBoolean("_secondary_local",true).apply();
    }

    public static synchronized JSONArray allowed(Context c) {
        return new JSONArray(new SecondarySelection(catalog(c),saved(c)).chosen);
    }

    private static boolean primary(Activity a) {
        return !a.isFinishing() && !a.isDestroyed() && a.getDisplay()!=null
                && a.getDisplay().getDisplayId()==Display.DEFAULT_DISPLAY;
    }

    public static void edit(Activity activity) { edit(activity,()->{}); }

    public static void edit(Activity activity,Runnable afterSave) {
        if (!primary(activity)) return;
        new Thread(() -> {
            try {
                var names=SecondaryCatalog.catalog(activity.getApplicationContext());
                activity.runOnUiThread(() -> {
                    if (primary(activity)) new Picker(activity,names).show(afterSave);
                });
            } catch (RuntimeException failure) {
                activity.runOnUiThread(() -> {
                    if (primary(activity)) Toast.makeText(activity,Ui.of(activity).t(
                            "无法读取应用列表","無法讀取應用程式清單","Could not load apps"),Toast.LENGTH_LONG).show();
                });
            }
        },"secondary-catalog").start();
    }

    private static final class Picker extends BaseAdapter {
        final Activity activity;
        final Ui ui;
        final Map<String,String> names;
        final SecondarySelection selection;
        final List<String> order, visible=new ArrayList<>();
        final TextView summary;
        final EditText query;
        final Button[] actions=new Button[3];

        Picker(Activity a,Map<String,String> apps) {
            activity=a;
            ui=Ui.of(a);
            names=apps;
            selection=new SecondarySelection(apps.keySet(),saved(a));
            order=new ArrayList<>(apps.keySet());
            Collator collator=Collator.getInstance();
            order.sort((one,two)->collator.compare(apps.get(one),apps.get(two)));
            summary=new TextView(a);
            query=new EditText(a);
        }

        int dp(int value) { return Math.round(value*activity.getResources().getDisplayMetrics().density); }
        String needle() { return query.getText().toString().trim().toLowerCase(Locale.ROOT); }

        void filter() {
            String search=needle();
            visible.clear();
            for (String pkg:order) if (SecondarySelection.matches(pkg,names.get(pkg),search)) visible.add(pkg);
            update();
        }

        void update() {
            String count=ui.t("已选 %d / %d","已選 %d / %d","%d of %d selected",selection.chosen.size(),order.size());
            if (!needle().isEmpty()) count+=ui.t(" · 匹配 %d 项"," · 符合 %d 項"," · %d matches",visible.size());
            else if (selection.automatic()) count+=ui.t(" · 含新安装应用"," · 含新安裝應用程式"," · Includes new apps");
            summary.setText(count);
            for(Button b:actions) b.setEnabled(!visible.isEmpty());
            notifyDataSetChanged();
        }

        void show(Runnable afterSave) {
            LinearLayout header=new LinearLayout(activity);
            header.setOrientation(LinearLayout.VERTICAL);
            header.setPadding(dp(20),dp(18),dp(20),dp(4));
            TextView title=new TextView(activity);
            title.setText(ui.t("副屏应用","副螢幕應用","Secondary apps"));
            title.setTextSize(22);
            title.setTextColor(ui.ink);
            title.setAccessibilityHeading(true);
            header.addView(title,MATCH_PARENT,WRAP_CONTENT);
            summary.setTextSize(13);
            summary.setTextColor(ui.muted);
            summary.setPadding(0,dp(4),0,dp(8));
            header.addView(summary,MATCH_PARENT,WRAP_CONTENT);
            query.setSingleLine();
            query.setTextSize(16);
            query.setTextColor(ui.ink);
            query.setHintTextColor(ui.muted);
            query.setHint(ui.t("搜索名称或包名","搜尋名稱或套件名稱","Search app or package"));
            query.setMinHeight(dp(46));
            query.setFilterTouchesWhenObscured(true);
            header.addView(query,MATCH_PARENT,WRAP_CONTENT);
            LinearLayout bar=new LinearLayout(activity);
            String[] labels={ui.t("全选","全選","All"),ui.t("反选","反選","Invert"),ui.t("清空","清空","Clear")};
            for (int i=0;i<actions.length;i++) {
                Button b=new Button(activity,null,android.R.attr.borderlessButtonStyle);
                actions[i]=b;
                b.setText(labels[i]);
                b.setAllCaps(false);
                b.setTextColor(ui.accent);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setMinHeight(dp(48));
                b.setPadding(0,0,0,0);
                b.setFilterTouchesWhenObscured(true);
                SecondarySelection.Bulk which=SecondarySelection.Bulk.values()[i];
                b.setOnClickListener(v -> {
                    if (!primary(activity)) return;
                    selection.change(visible,which,!needle().isEmpty());
                    update();
                });
                bar.addView(b,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
            }
            header.addView(bar,MATCH_PARENT,WRAP_CONTENT);
            filter();
            AlertDialog dialog=new AlertDialog.Builder(activity,ui.dialogTheme())
                    .setCustomTitle(header).setAdapter(this,null)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(ui.t("保存","儲存","Save"),(d,w)->{
                        if (!primary(activity)) return;
                        save(activity,selection.snapshot());
                        afterSave.run();
                    }).create();
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
            ListView list=dialog.getListView();
            list.setFilterTouchesWhenObscured(true);
            list.setOnItemClickListener((parent,row,index,id)->{
                if (primary(activity)) { selection.toggle(getItem(index)); update(); }
            });
            query.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                public void onTextChanged(CharSequence s,int start,int before,int count) {}
                public void afterTextChanged(Editable s) { filter(); list.setSelection(0); }
            });
        }

        @Override public int getCount() { return visible.size(); }
        @Override public String getItem(int index) { return visible.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int index,View old,ViewGroup parent) {
            CheckedTextView row=old instanceof CheckedTextView check ? check :
                    (CheckedTextView)LayoutInflater.from(parent.getContext()).inflate(
                            android.R.layout.simple_list_item_multiple_choice,parent,false);
            String pkg=getItem(index);
            row.setText(names.get(pkg)+"\n"+pkg);
            row.setSingleLine(false);
            row.setMaxLines(2);
            row.setTextSize(15);
            row.setTextColor(ui.ink);
            row.setMinHeight(dp(62));
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setChecked(selection.chosen.contains(pkg));
            return row;
        }
    }

    private SecondaryApps() {}
}
