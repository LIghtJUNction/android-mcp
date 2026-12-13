package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.accessibility.AccessibilityManager;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.McpServer;
import io.github.lightjunction.androidmcp.core.Ui;
import io.github.lightjunction.androidmcp.core.access.AccessService;
import java.text.Collator;
import java.util.*;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** The phone owns the management grant. Checked rows are a draft, separate from enabled apps. */
public final class AccessSettings extends Activity {
    private Ui ui;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final Set<String> marked = new HashSet<>();
    private final Apps apps = new Apps();
    private TextView service, summary, clear, select, invert, enable, disable, empty, feedback, undo;
    private LinearLayout actions, receipt;
    private Switch remote;
    private EditText search;
    private int load;
    private boolean ready;
    private AccessApps.Change last;
    private final Runnable reset = () -> {
        last = null;
        receipt.setVisibility(View.GONE);
        actions.setVisibility(View.VISIBLE);
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (prefs,key) -> {
        if ("version".equals(key)) refresh();
    };

    static String summary(Context c) {
        return AccessService.connected()
                ? Ui.of(c).t("无障碍模式 · 已启用 %d 个应用","無障礙模式 · 已啟用 %d 個應用",
                        "Accessibility · %d enabled", AccessApps.enabled(c).size())
                : Ui.of(c).t("无障碍模式 · 未连接","無障礙模式 · 未連線","Accessibility · Offline");
    }

    @Override protected void onCreate(Bundle state) {
        ui = Ui.of(this);
        ui.apply(this);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        LinearLayout page = column();
        page.setBackgroundColor(ui.paper);
        page.setOnApplyWindowInsetsListener((v,insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            int width = getResources().getDisplayMetrics().widthPixels;
            int side = Math.max(dp(width < dp(340) ? 14 : 20),(v.getWidth() - dp(510))/2);
            v.setPadding(bars.left+side,bars.top+dp(4),bars.right+side,bars.bottom+dp(6));
            return WindowInsets.CONSUMED;
        });
        LinearLayout nav = row(page);
        TextView title = label(nav,ui.t("无障碍","無障礙","Accessibility"),26,ui.ink,true);
        title.setTypeface(MEDIUM);
        title.setAccessibilityHeading(true);
        button(nav,ui.t("完成","完成","Done"),ui.accent,v -> finish());

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setItemsCanFocus(true);
        list.setVerticalScrollBarEnabled(false);
        page.addView(list,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout header = column();
        list.addHeaderView(header,null,false);
        service = label(header,"",14,ui.muted,false);
        service.setOnClickListener(v -> {
            if (!local()) return;
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (ActivityNotFoundException e) { toast(ui.t("请在系统设置中搜索「无障碍」","請在系統設定中搜尋「無障礙」","Search for Accessibility in system settings.")); }
        });
        TextView scope = label(header,ui.t("每个启用的应用都有独立的前台 MCP 地址。通过系统无障碍操作，无需 LSPosed。",
                "每個啟用的應用都有獨立的前景 MCP 位址。透過系統無障礙操作，無需 LSPosed。",
                "Each enabled app gets a foreground MCP URL. Uses Android accessibility without LSPosed."),13,ui.muted,false);
        scope.setPadding(0,0,0,dp(14));
        LinearLayout grant = row(header);
        grant.setPadding(dp(16),dp(14),dp(10),dp(14));
        grant.setBackground(shape(ui.field,20));
        LinearLayout intro = column();
        grant.addView(intro,weight());
        label(intro,ui.t("允许 MCP 管理","允許 MCP 管理","Allow MCP management"),16,ui.ink,false).setTypeface(MEDIUM);
        TextView note = label(intro,ui.t("助手可更改下方应用的开关","助手可變更下方應用的開關","The assistant can turn access on or off for apps below."),13,ui.muted,false);
        note.setPadding(0,dp(4),0,0);
        remote = toggle(grant);
        remote.setContentDescription(ui.t("允许 MCP 管理全部可选应用","允許 MCP 管理所有可選應用","Allow MCP to manage all listed apps"));
        remote.setOnClickListener(v -> requestManagement(remote.isChecked()));
        grant.setOnClickListener(v -> remote.performClick());

        LinearLayout section = row(header);
        section.setPadding(0,dp(18),0,dp(8));
        TextView heading = label(section,ui.t("应用范围","應用範圍","Apps"),18,ui.ink,true);
        heading.setAccessibilityHeading(true);
        heading.setTypeface(MEDIUM);
        summary = label(section,"",13,ui.muted,false);
        LinearLayout field = row(header);
        field.setBackground(shape(ui.field,16));
        field.setPadding(dp(14),0,0,0);
        field.addView(new Lens(),dp(20),dp(20));
        search = new EditText(this);
        search.setHint(ui.t("搜索应用名或包名","搜尋應用名稱或套件名稱","App or package name"));
        search.setBackground(null);
        search.setHighlightColor(ui.ripple);
        search.setTextColor(ui.ink);
        search.setHintTextColor(ui.muted);
        search.setTextSize(15);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.setPadding(dp(10),dp(8),dp(6),dp(8));
        search.setMinHeight(dp(48));
        field.addView(search,weight());
        TextView erase = button(field,"×",ui.muted,v -> search.setText(""));
        erase.setContentDescription(ui.t("清除搜索","清除搜尋","Clear search"));
        erase.setTextSize(22);
        erase.setVisibility(View.GONE);
        LinearLayout commands = row(header);
        select = button(commands,ui.t("全选","全選","Select all"),ui.ink,v -> mark(false));
        invert = button(commands,ui.t("反选","反選","Invert"),ui.ink,v -> mark(true));
        clear = label(commands,"",14,ui.accent,true);
        clear.setMinHeight(dp(48));
        clear.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        clear.setOnClickListener(v -> { marked.clear(); refresh(); });
        empty = label(header,ui.t("正在读取应用…","正在讀取應用…","Loading apps…"),14,ui.muted,false);
        empty.setMinHeight(dp(90));
        empty.setGravity(Gravity.CENTER);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int length,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int length) {}
            public void afterTextChanged(Editable s) {
                erase.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                apps.filter();
            }
        });
        list.setAdapter(apps);
        actions = row(page);
        disable = pill(actions,ui.field,ui.ink,v -> batch(false));
        actions.addView(new Space(this),dp(10),1);
        enable = pill(actions,ui.ink,ui.paper,v -> batch(true));
        receipt = row(page);
        receipt.setVisibility(View.GONE);
        feedback = label(receipt,"",15,ui.ink,true);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        undo = button(receipt,ui.t("撤销","復原","Undo"),ui.accent,v -> {
            if (!local() || last == null) return;
            try { AccessApps.undo(this,last); }
            catch (IllegalStateException e) { failure(e); }
            reset.run();
            refresh();
        });
        button(receipt,ui.t("完成","完成","Done"),ui.muted,v -> reset.run());
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        setContentView(page);
    }

    private void requestManagement(boolean on) {
        remote.setChecked(AccessApps.remote(this));
        if (!local()) return;
        if (!on) { persistRemote(false); return; }
        AlertDialog dialog = new AlertDialog.Builder(this,ui.dialogTheme())
                .setTitle(ui.t("允许助手管理应用范围？","允許助手管理應用範圍？","Let the assistant manage access?"))
                .setMessage(ui.t("获授权的 MCP 客户端可以查看可选应用，单独或批量启用前台读取、点击和输入。系统应用除外。\n\n关闭管理后，已启用的应用会保留。可用「全部关闭」撤销。",
                        "已授權的 MCP 用戶端可以查看可選應用，單獨或批次啟用前景讀取、點按和輸入。系統應用除外。\n\n關閉管理後，已啟用的應用會保留。可用「全部關閉」撤銷。",
                        "Authorized MCP clients can list eligible apps and enable reading, tapping and typing in foreground apps, individually or in bulk. System apps are excluded.\n\nTurning management off keeps existing access. Choose Disable all to revoke it."))
                .setNegativeButton(ui.t("取消","取消","Cancel"),null).setPositiveButton(ui.t("允许管理","允許管理","Allow"),null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        TextView yes = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setTextColor(ui.accent);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(ui.muted);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if (v.hasWindowFocus() && onPhone(v)) persistRemote(true);
            dialog.dismiss();
        });
    }

    private void persistRemote(boolean on) {
        try { AccessApps.remote(this,on); }
        catch (IllegalStateException e) { failure(e); }
        refresh();
    }

    private boolean onPhone(View v) {
        Display display = v.getDisplay();
        return display != null && display.getDisplayId() == Display.DEFAULT_DISPLAY
                && !isInPictureInPictureMode() && DeviceState.interactive(this);
    }

    private boolean local() { return hasWindowFocus() && onPhone(search); }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if ((event.getFlags() & (MotionEvent.FLAG_WINDOW_IS_OBSCURED
                | MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0) {
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onResume() {
        super.onResume();
        AccessApps.prefs(this).registerOnSharedPreferenceChangeListener(changed);
        int generation = ++load;
        ready = false;
        refresh();
        Set<String> current = AccessApps.enabled(this);
        new Thread(() -> {
            Map<String,String> names = AccessApps.catalog(this);
            List<String> order = new ArrayList<>(names.keySet());
            Collator byName = Collator.getInstance();
            order.sort(Comparator.comparing((String pkg) -> !current.contains(pkg))
                    .thenComparing(names::get, byName).thenComparing(Comparator.naturalOrder()));
            runOnUiThread(() -> {
                if (generation != load || isFinishing() || isDestroyed()) return;
                apps.names = names;
                apps.order = order;
                marked.retainAll(names.keySet());
                ready = true;
                apps.filter();
            });
        }, "mcp-launcher-list").start();
    }

    @Override protected void onPause() {
        ++load;
        AccessApps.prefs(this).unregisterOnSharedPreferenceChangeListener(changed);
        reset.run();
        super.onPause();
    }

    private void mark(boolean flip) {
        AccessScope.mark(marked,apps.results,flip);
        refresh();
    }

    private void batch(boolean on) {
        if (!local() || !ready) return;
        Set<String> targets = marked.isEmpty() ? new HashSet<>(apps.results) : new HashSet<>(marked);
        if (targets.isEmpty()) return;
        try {
            last = AccessApps.local(this,apps.names.keySet(),targets,on);
            marked.clear();
            refresh();
            int n = last.count();
            feedback.setText(n == 0 ? ui.t("无需更改","無需變更","No changes") :
                    on ? ui.t("已启用 %d 个应用","已啟用 %d 個應用","Enabled %d",n)
                       : ui.t("已关闭 %d 个应用","已關閉 %d 個應用","Disabled %d",n));
            undo.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
            actions.setVisibility(View.GONE);
            receipt.setVisibility(View.VISIBLE);
            receipt.removeCallbacks(reset);
            int timeout = getSystemService(AccessibilityManager.class).getRecommendedTimeoutMillis(5000,
                    AccessibilityManager.FLAG_CONTENT_CONTROLS | AccessibilityManager.FLAG_CONTENT_TEXT);
            receipt.postDelayed(reset,timeout);
        } catch (IllegalStateException e) { failure(e); }
    }

    private void refresh() {
        boolean connected = AccessService.connected();
        service.setText(connected ? ui.t("前台控制已连接    ›","前景控制已連線    ›","Connected · Open settings  ›") : ui.t("在系统设置中开启前台控制    ›","在系統設定中開啟前景控制    ›","Enable in accessibility settings  ›"));
        service.setContentDescription(connected
                ? ui.t("服务已连接，打开系统无障碍设置","服務已連線，開啟系統無障礙設定","Service connected. Open accessibility settings")
                : ui.t("服务未连接，打开系统无障碍设置","服務未連線，開啟系統無障礙設定","Service disconnected. Open accessibility settings"));
        service.setTextColor(connected ? ui.muted : ui.accent);
        service.setMinHeight(dp(48));
        remote.setChecked(AccessApps.remote(this));
        Set<String> active = AccessApps.enabled(this);
        long count = active.stream().filter(apps.names::containsKey).count();
        summary.setText(ready ? ui.t("已启用 %d / %d","已啟用 %d / %d","%d / %d enabled",count,apps.names.size()) : "");
        empty.setVisibility(apps.results.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(!ready ? ui.t("正在读取应用…","正在讀取應用…","Loading apps…") : apps.order.isEmpty() ? ui.t("暂无可选的第三方应用","暫無可選的第三方應用","No eligible apps") : ui.t("没有匹配的应用","沒有符合的應用","No matching apps"));
        boolean filtered = !search.getText().toString().trim().isEmpty();
        clear.setText(marked.isEmpty() ? "" : ui.t("清空已选 %d","清空已選 %d","Clear %d",marked.size()));
        clear.setVisibility(marked.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        boolean rows = ready && !apps.results.isEmpty();
        available(select,rows);
        available(invert,rows);
        boolean any = ready && (!marked.isEmpty() || rows);
        available(enable,any);
        available(disable,any);
        if (!marked.isEmpty()) {
            enable.setText(ui.t("启用所选","啟用所選","Enable selected"));
            disable.setText(ui.t("关闭所选","關閉所選","Disable selected"));
        } else if (filtered) {
            enable.setText(ui.t("启用搜索结果","啟用搜尋結果","Enable matches"));
            disable.setText(ui.t("关闭搜索结果","關閉搜尋結果","Disable matches"));
        } else {
            enable.setText(ui.t("全部启用","全部啟用","Enable all"));
            disable.setText(ui.t("全部关闭","全部關閉","Disable all"));
        }
        if (last != null && last.version() != AccessApps.version(this)) reset.run();
        apps.notifyDataSetChanged();
    }

    private void available(View v, boolean active) {
        v.setEnabled(active);
        v.setAlpha(active ? 1 : .38f);
    }

    private final class Apps extends BaseAdapter {
        Map<String,String> names = Collections.emptyMap();
        List<String> order = Collections.emptyList();
        final List<String> results = new ArrayList<>();
        void filter() {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            results.clear();
            for (String pkg : order)
                if (AccessScope.matches(pkg,names.get(pkg),query)) results.add(pkg);
            refresh();
        }
        @Override public int getCount() { return results.size(); }
        @Override public String getItem(int position) { return results.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View reused, ViewGroup parent) {
            AppRow row = reused instanceof AppRow old ? old : new AppRow();
            String pkg = getItem(position);
            row.bind(pkg,names.get(pkg));
            return row;
        }
    }

    private final class AppRow extends LinearLayout {
        private final CheckBox box;
        private final TextView name, id, copy;
        private final Switch active;
        private String pkg;
        AppRow() {
            super(AccessSettings.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(70));
            box = new Mark();
            addView(box,dp(48),dp(52));
            LinearLayout text = column();
            text.setPadding(0,dp(8),dp(8),dp(8));
            addView(text,weight());
            name = label(text,"",16,ui.ink,false);
            name.setTypeface(MEDIUM);
            id = label(text,"",12,ui.muted,false);
            id.setPadding(0,dp(3),0,0);
            for (TextView t : new TextView[]{name,id}) {
                t.setSingleLine();
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            copy = button(this,ui.t("复制地址","複製位址","Copy URL"),ui.accent,v -> {
                if (!local() || !ready || !AccessApps.enabled(AccessSettings.this).contains(pkg)) return;
                String url = "http://127.0.0.1:" + McpServer.PORT + AccessTools.APP_PATH + pkg;
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Android MCP",url));
                toast(ui.t("已复制地址，需启动本机 HTTP 服务并使用原令牌",
                        "已複製位址，需啟動本機 HTTP 服務並使用原權杖",
                        "URL copied. Start the local HTTP server and use its existing token."));
            });
            copy.setFilterTouchesWhenObscured(true);
            active = toggle(this);
            setOnClickListener(v -> box.performClick());
            box.setOnClickListener(v -> {
                if (box.isChecked()) marked.add(pkg); else marked.remove(pkg);
                refresh();
            });
            active.setOnClickListener(v -> {
                if (local() && ready) {
                    try { AccessApps.local(AccessSettings.this,apps.names.keySet(),Set.of(pkg),active.isChecked()); }
                    catch (IllegalStateException e) { failure(e); }
                }
                refresh();
            });
        }
        void bind(String pkg, String title) {
            this.pkg = pkg;
            boolean checked = marked.contains(pkg);
            name.setText(title);
            name.setTextColor(checked ? ui.accent : ui.ink);
            id.setText(pkg);
            box.setContentDescription(ui.t("选择 %s，%s","選擇 %s，%s","Select %s, %s",title,pkg));
            active.setContentDescription(ui.t("%s 前台控制","%s 前景控制","%s foreground control",title));
            box.setChecked(checked);
            active.setChecked(AccessApps.enabled(AccessSettings.this).contains(pkg));
            copy.setVisibility(active.isChecked() ? View.VISIBLE : View.GONE);
            copy.setContentDescription(ui.t("复制 %s 的 MCP 地址","複製 %s 的 MCP 位址","Copy MCP URL for %s",title));
            box.jumpDrawablesToCurrentState();
            active.jumpDrawablesToCurrentState();
        }
    }

    /** Keep the native checkable semantics and draw the same ring on all Android skins. */
    private final class Mark extends CheckBox {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        Mark() {
            super(AccessSettings.this);
            setButtonDrawable(null);
            setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,shape(ui.ink,24)));
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(dp(2));
        }
        @Override protected void onDraw(Canvas c) {
            float x = dp(13), y = getHeight()/2f;
            pen.setStyle(isChecked() ? Paint.Style.FILL : Paint.Style.STROKE);
            pen.setColor(isChecked() ? ui.accent : ui.dim);
            c.drawCircle(x,y,dp(10),pen);
            if (!isChecked()) return;
            pen.setColor(ui.paper);
            c.drawLine(x-dp(4),y,x-dp(1),y+dp(3),pen);
            c.drawLine(x-dp(1),y+dp(3),x+dp(5),y-dp(3),pen);
        }
    }

    private final class Lens extends View {
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        Lens() {
            super(AccessSettings.this);
            pen.setStyle(Paint.Style.STROKE);
            pen.setColor(ui.muted);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(dp(2));
        }
        @Override protected void onDraw(Canvas c) {
            c.drawCircle(dp(8),dp(8),dp(6),pen);
            c.drawLine(dp(13),dp(13),dp(18),dp(18),pen);
        }
    }

    private void failure(IllegalStateException error) {
        String message = switch (String.valueOf(error.getMessage())) {
            case "无法保存管理设置，请检查存储空间" -> ui.t("无法保存管理设置，请检查存储空间",
                    "無法儲存管理設定，請檢查儲存空間","Could not save settings. Check device storage.");
            case "应用范围已变化，请核对当前列表" -> ui.t("应用范围已变化，请核对当前列表",
                    "應用範圍已變更，請核對目前清單","App access has changed. Review the list.");
            default -> ui.t("保存未确认，请刷新应用列表","尚未確認儲存，請重新整理應用清單",
                    "Could not confirm the change. Refresh the app list.");
        };
        toast(message);
    }

    private void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show(); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1); }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    private LinearLayout row(LinearLayout parent) {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(view,MATCH_PARENT,WRAP_CONTENT);
        return view;
    }
    private ColorStateList colors(int on, int off) {
        return new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{on,off});
    }
    private Switch toggle(LinearLayout parent) {
        Switch view = new Switch(this);
        GradientDrawable thumb = shape(ui.ink,10);
        thumb.setSize(dp(18),dp(18));
        view.setThumbDrawable(new InsetDrawable(thumb,dp(3)));
        view.setThumbTintList(colors(ui.paper,ui.ink));
        GradientDrawable track = shape(ui.field,12);
        track.setSize(dp(44),dp(24));
        view.setTrackDrawable(track);
        view.setTrackTintList(colors(ui.accent,ui.track));
        view.setSwitchMinWidth(dp(44));
        view.setSplitTrack(false);
        view.setMinHeight(dp(48));
        view.setMinWidth(dp(48));
        view.setFilterTouchesWhenObscured(true);
        parent.addView(view,WRAP_CONTENT,WRAP_CONTENT);
        return view;
    }
    private GradientDrawable shape(int color,int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private TextView label(LinearLayout parent,String text,int size,int color,boolean fill) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        if (fill) parent.addView(v,weight());
        else parent.addView(v,parent.getOrientation()==LinearLayout.VERTICAL ? MATCH_PARENT : WRAP_CONTENT,WRAP_CONTENT);
        return v;
    }
    private TextView button(LinearLayout parent,String text,int color,View.OnClickListener click) {
        TextView v = label(parent,text,15,color,false);
        v.setPadding(dp(5),0,dp(5),0);
        v.setMinWidth(dp(48));
        v.setMinHeight(dp(48));
        v.setGravity(Gravity.CENTER);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,shape(ui.ink,16)));
        v.setOnClickListener(click);
        return v;
    }
    private TextView pill(LinearLayout parent,int background,int color,View.OnClickListener click) {
        TextView v = label(parent,"",16,color,true);
        v.setTypeface(MEDIUM);
        v.setPadding(dp(6),dp(7),dp(6),dp(7));
        v.setMinHeight(dp(52));
        v.setGravity(Gravity.CENTER);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),shape(background,28),null));
        v.setOnClickListener(click);
        return v;
    }
}
