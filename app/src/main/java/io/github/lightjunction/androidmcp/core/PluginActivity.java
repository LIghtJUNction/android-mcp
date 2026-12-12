package io.github.lightjunction.androidmcp.core;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInfo;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;

public final class PluginActivity extends Activity {
    private Ui ui;
    private LinearLayout body;
    private String group="", pkg="", expected="";
    private static final int PICK=1, INSTALL=2, SOURCE=3;
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private String t(String cn,String tw,String en) { return ui.t(cn,tw,en); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui=Ui.of(this);
        ui.apply(this);
        ScrollView scroll=new ScrollView(this);
        body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24),dp(30),dp(24),dp(36));
        scroll.addView(body);
        setContentView(scroll);
        if (state!=null) {
            group=state.getString("group",""); pkg=state.getString("pkg",""); expected=state.getString("hash","");
        } else handleRequest(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleRequest(intent);
    }
    private void handleRequest(Intent intent) {
        if (PluginStore.remote(this)) {
            String requested=intent.getStringExtra("group");
            if (requested==null || !requested.matches(PluginStore.GROUP)) return;
            group=requested;
            String action=intent.getStringExtra("action");
            if ("install".equals(action)) pick();
            if ("uninstall".equals(action)) {
                try {
                    JSONArray list=PluginStore.snapshot(this).getJSONArray("plugins");
                    for(int i=0;i<list.length();i++) {
                        JSONObject item=list.getJSONObject(i);
                        if(group.equals(item.getString("group")) && item.getLong("versionCode")==intent.getLongExtra("version",-1))
                            remove(item);
                    }
                } catch(Exception e) { error(e); }
            }
        }
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("group",group); b.putString("pkg",pkg); b.putString("hash",expected);
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (prefs,key) -> body.post(this::render);
    @Override protected void onResume() {
        super.onResume();
        PluginStore.prefs(this).registerOnSharedPreferenceChangeListener(changes);
        render();
    }
    @Override protected void onPause() {
        PluginStore.prefs(this).unregisterOnSharedPreferenceChangeListener(changes);
        super.onPause();
    }

    private void error(Exception e) {
        Toast.makeText(this,t("操作失败，请检查安装包和版本","操作失敗，請檢查安裝包和版本","Check the APK, group and version")
                +" · "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();
    }
    private void text(String value,int size,int color) {
        TextView v=new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(0,dp(size>=18?20:6),0,dp(6));
        body.addView(v,-1,-2);
    }
    private void button(String label, Runnable action) {
        Button b=new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextColor(ui.accent);
        b.setFilterTouchesWhenObscured(true);
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(26)); bg.setColor(ui.field); b.setBackground(bg);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(8); body.addView(b,lp);
    }
    private void toggle(String label, boolean value, Runnable action) {
        Switch s=new Switch(this);
        s.setText(label); s.setTextColor(ui.ink); s.setTextSize(16); s.setMinHeight(dp(56));
        s.setChecked(value); s.setFilterTouchesWhenObscured(true);
        s.setOnClickListener(v -> action.run());
        body.addView(s,-1,-2);
    }

    private void render() {
        body.removeAllViews();
        text(t("插件管理","外掛管理","Plugins"),30,ui.ink);
        toggle(t("允许 MCP 管理插件","允許 MCP 管理外掛","Allow MCP management"),PluginStore.remote(this),
                () -> PluginStore.remote(this,!PluginStore.remote(this)));
        text(t("首次启用和升级需在手机确认。","首次啟用和升級需在手機確認。","Approve new plugins and updates on this phone."),14,ui.muted);
        button(t("安装 APK","安裝 APK","Install APK"),() -> { group=""; pick(); });
        button(t("添加已安装插件","加入已安裝外掛","Add installed plugin"),() -> form("",""));
        try {
            JSONArray list=PluginStore.snapshot(this).getJSONArray("plugins");
            if (list.length()==0) text(t("暂无插件","尚無外掛","No plugins yet"),17,ui.muted);
            for(int i=0;i<list.length();i++) {
                JSONObject item=list.getJSONObject(i);
                String key=item.getString("group"), name=item.getString("package");
                long version=item.getLong("versionCode");
                boolean enabled=item.getBoolean("enabled");
                text(key+"   "+item.optString("versionName")+"  ("+version+")",19,ui.ink);
                text(name,13,ui.muted);
                boolean present=false;
                try {
                    PackageInfo info=getPackageManager().getPackageInfo(name,0);
                    present=info.getLongVersionCode()==version && info.applicationInfo.enabled;
                } catch(Exception ignored) {}
                if (!present) text(t("未安装或版本变化，已暂停","未安裝或版本變更，已暫停","Missing or changed version · paused"),14,ui.error);
                if (present) toggle(t("启用","啟用","Enabled"),enabled,() -> {
                    try { PluginStore.change(this,enabled?"disable":"enable",key,version); }
                    catch(Exception e) { error(e); }
                    render();
                });
                button(t("更新","更新","Update"),() -> { group=key; pick(); });
                button(t("移除授权","移除授權","Forget approval"),() -> {
                    try { PluginStore.change(this,"forget",key,version); render(); } catch(Exception e) { error(e); }
                });
                if (present) button(t("卸载","解除安裝","Uninstall"),() -> remove(item));
            }
        } catch(Exception e) { error(e); }
    }

    private void remove(JSONObject item) {
        try {
            String name=item.getString("package");
            if (name.equals(getPackageName())) throw new IllegalArgumentException();
            if (getPackageManager().getPackageInfo(name,0).getLongVersionCode()!=item.getLong("versionCode"))
                throw new IllegalStateException("Version changed");
            startActivity(new Intent(Intent.ACTION_DELETE,Uri.parse("package:"+name)));
        } catch(Exception e) { error(e); }
    }
    private void pick() {
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),SOURCE);
                return;
            }
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/vnd.android.package-archive"),PICK);
        } catch(Exception e) { error(e); }
    }
    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if (code==SOURCE && getPackageManager().canRequestPackageInstalls()) pick();
        if (code==INSTALL && result==RESULT_OK) { form(pkg,group); return; }
        if (code!=PICK || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        new Thread(() -> {
            File file=null;
            try {
                file=File.createTempFile("plugin-", ".apk",getCacheDir());
                try (InputStream in=getContentResolver().openInputStream(uri); OutputStream out=new FileOutputStream(file)) {
                    byte[] buf=new byte[65536];
                    long size=0;
                    for(int n;(n=in.read(buf))!=-1;) {
                        if ((size+=n)>256L*1024*1024) throw new IOException();
                        out.write(buf,0,n);
                    }
                }
                PackageInfo info=getPackageManager().getPackageArchiveInfo(file.getPath(),android.content.pm.PackageManager.GET_META_DATA);
                if (info==null || info.packageName.equals(getPackageName())) throw new IllegalArgumentException();
                String hash=Plugins.digest(file.getPath());
                String suggested=info.applicationInfo.metaData==null?"":info.applicationInfo.metaData.getString("android.mcp.group","");
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    pkg=info.packageName; expected=hash;
                    if (group.isEmpty()) group=suggested;
                    if (!suggested.isEmpty() && !group.equals(suggested)) {
                        error(new IllegalArgumentException("Wrong group"));
                        return;
                    }
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true),INSTALL);
                    } catch(Exception e) { error(e); }
                });
            } catch(Exception e) { runOnUiThread(() -> error(e)); }
            finally { if (file!=null) file.delete(); }
        },"plugin-read").start();
    }

    private void form(String name,String key) {
        LinearLayout fields=new LinearLayout(this); fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(22),dp(6),dp(22),0);
        EditText app=new EditText(this), id=new EditText(this);
        app.setHint(t("插件包名","外掛套件名稱","Package name")); app.setText(name); app.setSingleLine();
        id.setHint(t("工具组","工具組","Tool group")); id.setText(key); id.setSingleLine();
        fields.addView(app); fields.addView(id);
        String pin=name.isEmpty()?"":expected;
        new AlertDialog.Builder(this,ui.dialogTheme()).setTitle(t("检查插件","檢查外掛","Review plugin")).setView(fields)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(d,w) -> {
                String target=app.getText().toString().trim(), slug=id.getText().toString().trim();
                new Thread(() -> {
                    try {
                        if (target.equals(getPackageName())) throw new IllegalArgumentException();
                        JSONObject record=PluginStore.installed(this,target,slug);
                        if (!pin.isEmpty() && !pin.equals(record.getString("sha256"))) throw new SecurityException();
                        runOnUiThread(() -> confirm(record));
                    } catch(Exception e) { runOnUiThread(() -> error(e)); }
                },"plugin-review").start();
            }).show();
    }
    private void confirm(JSONObject record) {
        if (isDestroyed() || isFinishing()) return;
        String message=record.optString("package")+" · "+record.optString("group")+"\n"+record.optString("versionName")
                +" ("+record.optLong("versionCode")+")\nSHA-256\n"+record.optString("sha256")+"\n\n"
                +t("该插件将以 Android shell 权限运行。请核对来源和摘要。","此外掛將以 Android shell 權限執行。請核對來源和摘要。",
                "This plugin will run with Android shell privileges. Verify the publisher and digest.");
        AlertDialog dialog=new AlertDialog.Builder(this,ui.dialogTheme()).setTitle(t("信任并启用？","信任並啟用？","Trust and enable?"))
            .setMessage(message).setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(d,w) -> {
                try { PluginStore.approve(this,record); render(); } catch(Exception e) { error(e); }
            }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
}
