package io.github.lightjunction.androidmcp.core;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInfo;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import java.util.ArrayList;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;

public final class PluginActivity extends Activity {
    private Ui ui;
    private LinearLayout body;
    private String group="";
    private boolean picking, busy;
    private AlertDialog review;
    private static final int PICK=1;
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
            group=state.getString("group","");
            picking=state.getBoolean("picking");
        } else handleRequest(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleRequest(intent);
    }
    private void handleRequest(Intent intent) {
        if (!busy && !picking && PluginStore.remote(this)) {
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
        b.putString("group",group);
        b.putBoolean("picking",picking);
    }
    @Override protected void onDestroy() {
        if (review!=null) review.dismiss();
        super.onDestroy();
    }
    private final Runnable redraw = this::render;
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (prefs,key) -> {
        body.removeCallbacks(redraw);
        body.post(redraw);
    };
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
        Toast.makeText(this,t("请检查 ZIP 格式、工具组和版本","請檢查 ZIP 格式、工具組和版本","Check the ZIP, group and version")
                +" · "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();
    }
    private void text(String value,int size,int color) {
        TextView v=new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(0,dp(size>=18?20:6),0,dp(6));
        body.addView(v,-1,-2);
    }
    private Button button(String label, Runnable action) {
        Button b=new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextColor(ui.accent);
        b.setFilterTouchesWhenObscured(true);
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(26)); bg.setColor(ui.field); b.setBackground(bg);
        b.setOnClickListener(v -> action.run());
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(6),dp(5),dp(6),dp(5)); b.setMinHeight(dp(48));
        return b;
    }
    private void actions(Button... buttons) {
        LinearLayout row=new LinearLayout(this);
        row.setPadding(0,dp(6),0,dp(6));
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i=0;i<buttons.length;i++) {
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            if(i>0) lp.setMarginStart(dp(7));
            row.addView(buttons[i],lp);
        }
        body.addView(row,-1,-2);
    }
    private void source(String label) {
        TextView line=new TextView(this);
        line.setText(label); line.setTextColor(ui.muted); line.setTextSize(13);
        line.setSingleLine(); line.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        body.addView(line,-1,-2);
    }
    private void toggle(String label, boolean value, Runnable action) {
        Switch s=new Switch(this);
        s.setText(label); s.setTextColor(ui.ink); s.setTextSize(16); s.setMinHeight(dp(56));
        s.setChecked(value); s.setFilterTouchesWhenObscured(true);
        s.setOnClickListener(v -> action.run());
        body.addView(s,-1,-2);
    }

    private boolean primary() {
        return getDisplay()!=null && getDisplay().getDisplayId()==Display.DEFAULT_DISPLAY;
    }

    private boolean connecting;
    private void changeKernel() {
        if (!primary() || connecting || isFinishing() || isDestroyed()) return;
        boolean enable = !KernelRoot.enabled(this);
        Runnable apply = () -> {
            if (!primary() || connecting || isFinishing() || isDestroyed()) return;
            connecting = true;
            render();
            new Thread(() -> {
                boolean ok = false;
                try {
                    KernelRoot.local(getApplicationContext(), enable);
                    ok = true;
                } catch (Exception unavailable) { /* Leave the previous setting intact. */ }
                boolean saved = ok;
                runOnUiThread(() -> {
                    connecting = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (!saved) Toast.makeText(this, t("连接失败，请检查模块状态与 Root 授权",
                            "連線失敗，請檢查模組狀態與 Root 授權","Check module status and Root access."),Toast.LENGTH_LONG).show();
                    render();
                });
            }, "amcp-connect").start();
        };
        if (!enable) { apply.run(); return; }
        AlertDialog confirm = new AlertDialog.Builder(this,ui.dialogTheme())
                .setTitle(t("连接内核模块","連接核心模組","Connect to kernel modules"))
                .setMessage(t("需先加载 Android MCP Kernel。Root 仅用于连接内核设备。插件仍以 Android shell 身份运行。",
                        "請先載入 Android MCP Kernel。Root 僅用於連接核心裝置，外掛仍以 Android shell 身分執行。",
                        "Load Android MCP Kernel first. Root connects to the device. Plugins run as Android shell."))
                .setPositiveButton(t("连接","連接","Connect"),(d,w) -> apply.run())
                .setNegativeButton(android.R.string.cancel,null).show();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    private void render() {
        if (isDestroyed() || isFinishing()) return;
        body.removeAllViews();
        text(t("插件管理","外掛管理","Plugins"),30,ui.ink);
        try {
            String device = KernelRoot.device();
            String label = connecting ? t("连接中…","連線中…","Connecting…") : KernelRoot.enabled(this)
                    ? t("停用内核控制","停用核心控制","Disable kernel control")
                    : t("连接内核模块","連接核心模組","Connect kernel modules");
            source(device);
            Button connection = button(label,this::changeKernel);
            connection.setEnabled(primary() && !connecting);
            actions(connection, button(t("副屏应用","副螢幕應用","Secondary apps"),
                    () -> io.github.lightjunction.androidmcp.core.control.SecondaryApps.edit(this)));
        } catch (IllegalStateException unsupported) {
            source(t("此设备没有可识别的 ARM64 GKI","此裝置沒有可識別的 ARM64 GKI","No supported ARM64 GKI detected"));
            if (KernelRoot.bundled(this)) actions(button(t("副屏应用","副螢幕應用","Secondary apps"),
                    () -> io.github.lightjunction.androidmcp.core.control.SecondaryApps.edit(this)));
        }
        if (!PluginStore.localOnly(this)) toggle(t("允许 MCP 管理插件","允許 MCP 管理外掛","Allow MCP management"),PluginStore.remote(this),
                () -> PluginStore.remote(this,!PluginStore.remote(this)));
        if (busy) text(t("正在处理插件…","正在處理外掛…","Processing plugins…"),16,ui.accent);
        else actions(
                button(t("导入 ZIP","匯入 ZIP","Import ZIP"),() -> { group=""; pick(); }),
                button(t("从 Git 安装","從 Git 安裝","Install from Git"),() -> repository(null)));
        try {
            JSONArray list=PluginStore.snapshot(this).getJSONArray("plugins");
            if (list.length()==0) text(t("暂无插件","尚無外掛","No plugins yet"),17,ui.muted);
            for(int i=0;i<list.length();i++) {
                JSONObject item=list.getJSONObject(i);
                String key=item.getString("group"), name=item.getString("package");
                long version=item.getLong("versionCode");
                boolean enabled=item.getBoolean("enabled");
                String title=key+"   "+item.optString("versionName")+"  ("+version+")";
                boolean zip="zip".equals(item.optString("format"));
                String url=item.optString("source");
                boolean present=false;
                if (zip) present=PluginStore.present(this,item);
                else try {
                    PackageInfo info=getPackageManager().getPackageInfo(name,0);
                    present=info.getLongVersionCode()==version && info.applicationInfo.enabled;
                } catch(Exception ignored) {}
                if (present) toggle(title,enabled,() -> {
                    try { PluginStore.change(this,enabled?"disable":"enable",key,version); }
                    catch(Exception e) { error(e); }
                    render();
                });
                else {
                    text(title,18,ui.ink);
                    text(t("文件缺失或版本变化，已暂停","檔案缺失或版本變更，已暫停",
                            "Missing or changed version · paused"),14,ui.error);
                }
                if (item.has("targetPackage"))
                    source(t("副屏作用域","副螢幕作用域","Secondary target")+"  ·  "+item.getString("targetPackage"));
                else source(url.isEmpty() ? (zip ? "ZIP" : "APK")+"  ·  "+name : url);
                if (busy) continue;
                Button check=url.isEmpty()
                        ? button(t("从 Git 更新","從 Git 更新","Git update"),() -> repository(item))
                        : button(t("检查更新","檢查更新","Check update"),() -> fetch(url,key));
                Button more=button(t("更多","更多","More"),() -> more(item));
                if (zip) actions(button(t("配置","設定","Settings"),
                        () -> PluginSettings.show(this,item,this::render)),check,more);
                else actions(check,more);
            }
        } catch(Exception e) { error(e); }
    }

    private void more(JSONObject item) {
        String key=item.optString("group");
        CharSequence[] options={t("插件详情","外掛詳情","Details"),t("从 ZIP 更新","從 ZIP 更新","Update from ZIP"),
                t("设置 Git 更新源","設定 Git 更新來源","Set Git source"),t("移除插件","移除外掛","Remove plugin")};
        new AlertDialog.Builder(this,ui.dialogTheme()).setTitle(key)
                .setItems(options,(dialog,which) -> {
                    switch(which) {
                        case 0 -> new AlertDialog.Builder(this,ui.dialogTheme()).setTitle(options[0])
                                .setMessage(reviewDetails(null,item,item.optString("source")))
                                .setPositiveButton(android.R.string.ok,null).show();
                        case 1 -> { group=key; pick(); }
                        case 2 -> repository(item);
                        case 3 -> remove(item);
                    }
                }).show();
    }

    private String reviewDetails(JSONObject old,JSONObject item,String url) {
        String before=old==null ? "" : old.optString("versionName")+" → ";
        String id=item.optString("group")+" · "+before+item.optString("versionName")
                +" ("+item.optLong("versionCode")+")";
        String details=id+"\n"+item.optString("package")+"\n"+url+"\nSHA-256\n"+item.optString("sha256")+"\n\n";
        if (item.has("targetPackage"))
            details=t("副屏作用域","副螢幕作用域","Secondary target")+"  ·  "+item.optString("targetPackage")+"\n"+details;
        if (old==null) return details;
        if (old.has("settings") && !old.optString("configSchema","[]").equals(item.optString("configSchema","[]")))
            details=t("配置项已变更，将恢复参数默认值并保留工具开关。",
                    "設定選項已變更，將恢復參數預設值並保留工具開關。",
                    "Settings have changed. Values will reset to defaults. Tool switches will be kept.")+"\n"+details;
        return details;
    }

    private void repository(JSONObject item) {
        if (busy || picking) return;
        String key=item==null ? "" : item.optString("group");
        EditText field=new EditText(this);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI
                |InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setHint("https://github.com/owner/repo");
        field.setText(item==null ? "" : item.optString("source"));
        field.setSelection(field.length());
        field.setFilterTouchesWhenObscured(true);
        FrameLayout box=new FrameLayout(this);
        box.setPadding(dp(22),dp(8),dp(22),0);
        box.addView(field,-1,-2);
        AlertDialog dialog=new AlertDialog.Builder(this,ui.dialogTheme())
                .setTitle(key.isEmpty() ? t("从 Git 安装","從 Git 安裝","Install from Git") : "Git · "+key)
                .setMessage(t("输入 GitHub、GitLab 或 Codeberg 公开仓库地址，也可填写 android-mcp.json 的 HTTPS 地址。",
                        "輸入 GitHub、GitLab 或 Codeberg 公開儲存庫網址，或 android-mcp.json 的 HTTPS 網址。",
                        "Enter a public GitHub, GitLab or Codeberg repository, or an HTTPS link to android-mcp.json."))
                .setView(box).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("检查版本","檢查版本","Check version"),
                        (d,w) -> fetch(field.getText().toString().trim(),key)).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    private void fetch(String url,String requested) {
        if (busy || picking) return;
        if (url.isEmpty()) {
            Toast.makeText(this,t("请输入仓库地址","請輸入儲存庫網址","Enter a repository URL"),Toast.LENGTH_SHORT).show();
            return;
        }
        busy=true;
        render();
        new Thread(() -> {
            PluginStore.Batch batch=new PluginStore.Batch(getApplicationContext());
            try {
                GitPlugins.Result result=GitPlugins.fetch(url,requested);
                JSONObject item=result.archive().record();
                String key=item.getString("group");
                if (!requested.isEmpty() && !requested.equals(key)) throw new IllegalArgumentException("Wrong group");
                String raw=PluginStore.prefs(this).getString(key,null);
                JSONObject old=raw==null ? null : new JSONObject(raw);
                PluginStore.validate(old,item);
                if (old!=null && item.getString("sha256").equals(old.getString("sha256"))
                        && result.source().equals(old.optString("source")) && PluginStore.present(this,old)) {
                    batch.close();
                    runOnUiThread(() -> {
                        finishImport(null);
                        if (!isDestroyed() && !isFinishing())
                            Toast.makeText(this,t("已是最新版本","已是最新版本","Up to date")+" · "+result.release(),
                                    Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                batch.add(result.archive(),result.source());
                String summary=reviewDetails(old,item,result.source());
                runOnUiThread(() -> confirm(batch,summary));
            } catch(Exception failure) {
                batch.close();
                runOnUiThread(() -> {
                    finishImport(null);
                    if (isDestroyed() || isFinishing()) return;
                    Toast.makeText(this,t("无法更新，请检查仓库地址、网络、插件版本和摘要。",
                            "無法更新，請檢查儲存庫網址、網路、外掛版本和摘要。",
                            "Check the repository, network, plugin version and digest."),Toast.LENGTH_LONG).show();
                });
            }
        },"plugin-git").start();
    }

    private void remove(JSONObject item) {
        String key=item.optString("group");
        long version=item.optLong("versionCode");
        String message="zip".equals(item.optString("format"))
                ? t("将停用插件并删除本机保存的副本，原始 ZIP 不受影响。",
                    "將停用外掛並刪除本機儲存的副本，原始 ZIP 不受影響。",
                    "This stops new calls and removes the private copy. Your original ZIP stays intact.")
                : t("将移除授权，已安装的应用不受影响。","將移除授權，已安裝的應用程式不受影響。",
                    "This removes the approval. The installed app stays on your phone.");
        AlertDialog dialog=new AlertDialog.Builder(this,ui.dialogTheme())
                .setTitle(t("移除插件","移除外掛","Remove plugin")+" · "+key)
                .setMessage(message).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("移除","移除","Remove"),(d,w)-> {
                    try { PluginStore.change(this,"forget",key,version); render(); }
                    catch(Exception e) { error(e); }
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }

    private void pick() {
        if (busy || picking) return;
        try {
            picking=true;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{
                        "application/zip","application/x-zip-compressed","application/octet-stream"})
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,group.isEmpty()),PICK);
        } catch(Exception e) { picking=false; error(e); }
    }

    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if (code!=PICK) return;
        picking=false;
        if (result!=RESULT_OK || data==null || busy) return;
        String requested=group;
        ArrayList<Uri> files=new ArrayList<>();
        ClipData clip=data.getClipData();
        if (clip!=null) {
            if (clip.getItemCount()>64) { error(new IllegalArgumentException()); return; }
            for(int i=0; i<clip.getItemCount(); i++) files.add(clip.getItemAt(i).getUri());
        } else if(data.getData()!=null) files.add(data.getData());
        if(files.isEmpty()) return;
        if(!requested.isEmpty() && files.size()!=1) { error(new IllegalArgumentException()); return; }
        busy=true;
        render();
        new Thread(() -> {
            PluginStore.Batch batch=new PluginStore.Batch(getApplicationContext());
            try {
                StringBuilder details=new StringBuilder();
                for (Uri uri : files) {
                    if (uri==null || !"content".equals(uri.getScheme())) throw new IOException("Invalid document");
                    try (InputStream in=getContentResolver().openInputStream(uri)) {
                        if (in==null) throw new FileNotFoundException();
                        PluginArchive archive=PluginArchive.read(in);
                        JSONObject item=archive.record();
                        if (!requested.isEmpty() && !requested.equals(item.getString("group")))
                            throw new IllegalArgumentException("Wrong group");
                        batch.add(archive);
                        String raw=PluginStore.prefs(this).getString(item.getString("group"),null);
                        details.append(reviewDetails(raw==null ? null : new JSONObject(raw),item,
                                t("本地 ZIP","本機 ZIP","Local ZIP")));
                    }
                }
                runOnUiThread(() -> confirm(batch,details.toString()));
            } catch (Exception e) {
                batch.close();
                runOnUiThread(() -> finishImport(e));
            }
        },"plugin-review").start();
    }

    private void finishImport(Exception failure) {
        busy=false;
        if (isDestroyed() || isFinishing()) return;
        if (failure!=null) error(failure);
        render();
    }

    private void confirm(PluginStore.Batch batch,String details) {
        if (isDestroyed() || isFinishing()) { batch.close(); return; }
        String notice=t("插件以 Android shell 权限运行。新插件会启用，更新时保留原开关。请核对来源和摘要。",
                "外掛以 Android shell 權限執行。新外掛會啟用，更新時保留原開關。請核對來源和摘要。",
                "Plugins run with Android shell privileges. New plugins start enabled. Updates retain the current switch. Verify the source and digest.");
        review=new AlertDialog.Builder(this,ui.dialogTheme())
                .setTitle(t("确认插件来源","確認外掛來源","Review plugins"))
                .setMessage(notice+"\n\n"+details)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("信任并导入","信任並匯入","Trust and import"),(d,w) -> {
                    review=null;
                    new Thread(() -> {
                        try (batch) {
                            batch.commit();
                            runOnUiThread(() -> finishImport(null));
                        } catch(Exception e) { runOnUiThread(() -> finishImport(e)); }
                    },"plugin-install").start();
                }).show();
        review.setOnDismissListener(d -> {
            if (review==d) {
                review=null;
                batch.close();
                finishImport(null);
            }
        });
        review.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
}
