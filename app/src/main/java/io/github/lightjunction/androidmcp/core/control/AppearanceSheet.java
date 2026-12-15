package io.github.lightjunction.androidmcp.core.control;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;

/** Changes are previewed locally. Only Done saves app preferences. */
final class AppearanceSheet extends Dialog {
    private static final String[] THEMES = {"system","light","dark"};
    private static final String[] LOCALES = {"system","zh-Hans","zh-Hant","en"};
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final ControlActivity owner;
    private final Ui initial;
    private Ui draft;
    private LinearLayout page, segment;
    private TextView version, title, done, themeHeading, languageHeading;
    private Switch standby;
    private TextView explanation, timeout, lock;
    private final TextView[] languages = new TextView[LOCALES.length];
    private final TextView[] modes = new TextView[THEMES.length];
    private final Glyph[] icons = new Glyph[THEMES.length];

    AppearanceSheet(ControlActivity owner, Ui initial) {
        super(owner, initial.dark ? android.R.style.Theme_Material_Dialog_NoActionBar
                : android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        this.owner = owner;
        this.initial = draft = initial;
    }

    static View trigger(Context c, Ui ui) {
        return trigger(c,3,ui.ink,ui,ui.t("语言与外观","語言與外觀","Language and appearance"));
    }

    static View standbyTrigger(Context c, Ui ui) {
        return trigger(c,2,ui.accent,ui,ui.t("立即熄屏，不锁定","立即熄屏，不鎖定","Dim now without locking"));
    }

    private static View trigger(Context c,int glyph,int color,Ui ui,String name) {
        ImageButton button = new ImageButton(c);
        button.setImageDrawable(new Glyph(c,glyph,color));
        button.setContentDescription(name);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setFilterTouchesWhenObscured(true);
        button.setPadding(0,0,0,0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,
                round(ui.ink,dp(c,24))));
        return button;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setDimAmount(.45f);
        setCanceledOnTouchOutside(true);
        ScrollView scroll = new ScrollView(owner);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(dp(8),dp(8),dp(8),dp(10));
        page = new LinearLayout(owner);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20),dp(12),dp(20),dp(16));
        scroll.addView(page,-1,-2);
        LinearLayout nav = row(page);
        title = text(nav,21,true);
        title.setTypeface(MEDIUM);
        title.setAccessibilityHeading(true);
        done = text(nav,16,false);
        done.setMinWidth(dp(56));
        done.setMinHeight(dp(48));
        done.setGravity(Gravity.CENTER);
        done.setTypeface(MEDIUM);
        done.setOnClickListener(v -> {
            boolean changed = !draft.localeChoice.equals(initial.localeChoice)
                    || !draft.themeChoice.equals(initial.themeChoice);
            Ui.prefs(owner).edit().putBoolean(ScreenStandby.KEY,standby.isChecked()).apply();
            if (changed) draft.save(owner);
            dismiss();
            if (changed && !owner.isFinishing() && !owner.isDestroyed()) owner.recreate();
        });
        themeHeading = heading();
        segment = row(page);
        segment.setPadding(dp(4),dp(4),dp(4),dp(4));
        for (int i=0;i<modes.length;i++) {
            int index = i;
            TextView option = modes[i] = text(segment,14,true);
            option.setGravity(Gravity.CENTER);
            option.setMinHeight(dp(72));
            option.setPadding(dp(2),dp(9),dp(2),dp(9));
            icons[i] = new Glyph(owner,i,draft.ink);
            option.setCompoundDrawablesWithIntrinsicBounds(null,icons[i],null,null);
            option.setCompoundDrawablePadding(dp(6));
            option.setOnClickListener(v -> choose(draft.localeChoice,THEMES[index],v));
        }
        languageHeading = heading();
        for (int i=0;i<languages.length;i++) {
            int index = i;
            TextView option = languages[i] = text(page,16,false);
            option.setMinHeight(dp(50));
            option.setPadding(dp(10),dp(6),dp(12),dp(6));
            option.setOnClickListener(v -> choose(LOCALES[index],draft.themeChoice,v));
        }
        standby = new Switch(owner);
        standby.setTextSize(16);
        standby.setTypeface(MEDIUM);
        standby.setSwitchPadding(dp(8));
        standby.setMinHeight(dp(52));
        standby.setPadding(dp(10),dp(4),dp(8),dp(4));
        standby.setFilterTouchesWhenObscured(true);
        standby.setChecked(Ui.prefs(owner).getBoolean(ScreenStandby.KEY,false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin = dp(12);
        page.addView(standby,lp);
        explanation = text(page,13,false);
        explanation.setFocusable(false);
        explanation.setLineSpacing(0,1.12f);
        explanation.setPadding(dp(10),0,dp(10),dp(6));
        timeout = systemLink("android.settings.SCREEN_TIMEOUT_SETTINGS",Settings.ACTION_DISPLAY_SETTINGS);
        lock = systemLink("oplus.intent.action.settings.SCREEN_LOCK",Settings.ACTION_SECURITY_SETTINGS);
        version = text(page,12,false);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0,dp(14),0,dp(8));
        try {
            version.setText("Android MCP  " + owner.getPackageManager().getPackageInfo(owner.getPackageName(),0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            version.setVisibility(View.GONE);
        }
        repaint();
        setContentView(scroll);
        window.setLayout(Math.min(dp(500),owner.getResources().getDisplayMetrics().widthPixels),-2);
    }

    private TextView systemLink(String specific,String fallback) {
        TextView link = text(page,15,false);
        link.setMinHeight(dp(48));
        link.setPadding(dp(10),dp(6),dp(10),dp(6));
        link.setOnClickListener(v -> {
            if (!v.hasWindowFocus()) return;
            // Restrict device-specific actions to Settings. OEMs can omit either subpage.
            for (Intent i : new Intent[]{new Intent(specific).setPackage("com.android.settings"),
                    new Intent(fallback),new Intent(Settings.ACTION_SETTINGS)}) {
                try {
                    owner.startActivity(i);
                    return;
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    // Try the parent page.
                }
            }
            Toast.makeText(owner,draft.t("无法打开系统设置","無法開啟系統設定","Settings unavailable"),
                    Toast.LENGTH_SHORT).show();
        });
        return link;
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && timeout != null) showTimeout();
    }

    private void showTimeout() {
        long millis = ScreenStandby.timeout(owner);
        String value = millis <= 0 || millis == Integer.MAX_VALUE ? draft.t("系统","系統","System")
                : millis % 60_000 == 0 ? draft.t("%d 分钟","%d 分鐘","%d min",millis / 60_000)
                : draft.t("%d 秒","%d 秒","%d sec",Math.max(1,millis / 1000));
        timeout.setText(draft.t("自动熄屏时间","自動熄屏時間","Screen timeout") + "  ·  " + value + "  ›");
    }

    private void choose(String lang,String mode,View v) {
        draft = Ui.preview(owner,Ui.encode(lang,mode));
        repaint();
        if (ValueAnimator.areAnimatorsEnabled()) {
            v.animate().cancel();
            v.setAlpha(.72f);
            v.animate().alpha(1).setDuration(160).start();
        }
    }

    private void repaint() {
        Ui u = draft;
        page.setBackground(round(u.paper,dp(28)));
        title.setText(u.t("语言与外观","語言與外觀","Language & theme"));
        title.setTextColor(u.ink);
        version.setTextColor(u.muted);
        done.setText(u.t("完成","完成","Done"));
        done.setTextColor(u.accent);
        done.setBackground(ripple(0));
        themeHeading.setText(u.t("外观","外觀","Appearance"));
        languageHeading.setText(u.t("语言","語言","Language"));
        themeHeading.setTextColor(u.muted);
        languageHeading.setTextColor(u.muted);
        segment.setBackground(round(u.field,dp(20)));
        String[] themes = {u.t("跟随系统","跟隨系統","System"),u.t("亮色","淺色","Light"),u.t("暗色","深色","Dark")};
        for (int i=0;i<modes.length;i++) {
            boolean selected = THEMES[i].equals(u.themeChoice);
            option(modes[i],themes[i],selected,selected ? u.paper : Color.TRANSPARENT);
            icons[i].color(selected ? u.accent : u.muted);
        }
        String[] names = {u.t("跟随系统","跟隨系統","Use system language"),"简体中文","繁體中文","English"};
        for (int i=0;i<languages.length;i++) {
            boolean selected = LOCALES[i].equals(u.localeChoice);
            option(languages[i],names[i],selected,Color.TRANSPARENT);
            languages[i].setCompoundDrawablesWithIntrinsicBounds(null,null,
                    selected ? new Glyph(owner,4,u.accent) : null,null);
        }
        standby.setText(u.t("仅熄屏，不锁定","僅熄屏，不鎖定","Dim without locking"));
        standby.setTextColor(u.ink);
        standby.setBackground(ripple(0));
        int[][] states = {{android.R.attr.state_checked},{}};
        standby.setThumbTintList(new ColorStateList(states,new int[]{u.accent,u.muted}));
        standby.setTrackTintList(new ColorStateList(states,new int[]{u.matched,u.track}));
        explanation.setTextColor(u.muted);
        explanation.setText(u.t("控制页闲置或点月亮时，屏幕会变为低亮纯黑。手机仍解锁，轻触或按音量键恢复。",
                "控制頁閒置或點選月亮時，螢幕會變為低亮度全黑。手機仍未鎖定，輕觸或按音量鍵喚醒。",
                "On the control screen, tap the moon or wait for timeout to dim to black. The phone stays unlocked. Tap or press a volume key to wake."));
        for (TextView link : new TextView[]{timeout,lock}) {
            link.setTextColor(u.accent);
            link.setBackground(ripple(0));
        }
        showTimeout();
        lock.setText(u.t("自动锁定  ·  系统安全设置","自動鎖定  ·  系統安全設定","Auto-lock  ·  Security settings") + "  ›");
    }

    private void option(TextView v,String text,boolean selected,int background) {
        v.setText(text);
        v.setSelected(selected);
        v.setTextColor(selected ? draft.accent : draft.ink);
        v.setTypeface(selected ? MEDIUM : Typeface.DEFAULT);
        v.setBackground(ripple(background));
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view,AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName(RadioButton.class.getName());
                info.setCheckable(true);
                info.setChecked(view.isSelected());
            }
        });
    }

    private TextView heading() {
        TextView v = text(page,14,false);
        v.setTypeface(MEDIUM);
        v.setAccessibilityHeading(true);
        v.setPadding(dp(2),dp(18),0,dp(10));
        return v;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row,-1,-2);
        return row;
    }

    private TextView text(LinearLayout parent,int size,boolean flex) {
        TextView v = new TextView(owner);
        v.setTextSize(size);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setFilterTouchesWhenObscured(true);
        v.setFocusable(true);
        int width = parent.getOrientation() == LinearLayout.VERTICAL ? -1 : -2;
        parent.addView(v,new LinearLayout.LayoutParams(flex ? 0 : width,-2,flex ? 1 : 0));
        return v;
    }

    private static GradientDrawable round(int color,int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private Drawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(draft.ripple),round(color,dp(16)),round(draft.ink,dp(16)));
    }

    private static int dp(Context c,int n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
    private int dp(int n) { return dp(owner,n); }

    /** Original 24 dp line icons, shared by the top bar and the selector. */
    private static final class Glyph extends Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size, type;
        private final Path moon = new Path();
        Glyph(Context c,int type,int color) {
            this.type = type;
            size = dp(c,24);
            pen.setColor(color);
            pen.setStrokeWidth(1.8f);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            moon.moveTo(20.5f,14);
            moon.cubicTo(15,16,8,10,10,3.5f);
            moon.cubicTo(1,5.5f,1.5f,19,10.5f,20.5f);
            moon.quadTo(18,21.5f,20.5f,14);
            moon.close();
        }
        void color(int value) { pen.setColor(value); invalidateSelf(); }
        @Override public void draw(Canvas c) {
            Rect box = getBounds();
            c.save();
            c.translate(box.left,box.top);
            c.scale(box.width()/24f,box.height()/24f);
            pen.setStyle(Paint.Style.STROKE);
            switch (type) {
                case 0 -> {
                    c.drawCircle(12,12,8.2f,pen);
                    pen.setStyle(Paint.Style.FILL);
                    c.drawArc(4,4,20,20,90,180,true,pen);
                }
                case 1 -> {
                    c.drawCircle(12,12,4.6f,pen);
                    for (int i=0;i<8;i++) {
                        c.drawLine(12,2.4f,12,4.2f,pen);
                        c.rotate(45,12,12);
                    }
                }
                case 2 -> c.drawPath(moon,pen);
                case 3 -> {
                    for (int i=0;i<2;i++) {
                        c.drawLine(3,7,6,7,pen);
                        c.drawCircle(9,7,2.7f,pen);
                        c.drawLine(12,7,21,7,pen);
                        c.rotate(180,12,12);
                    }
                }
                default -> {
                    c.drawLine(5,12,10,17,pen);
                    c.drawLine(10,17,20,6,pen);
                }
            }
            c.restore();
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
    }
}
