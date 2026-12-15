package io.github.lightjunction.androidmcp.core;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import java.util.Locale;

/** Immutable, local to a view tree. Never overrides the locale or theme of a host app. */
public final class Ui {
    public static final String KEY = "appearance";
    public final String localeChoice, themeChoice, language;
    public final boolean dark;
    public final int paper, ink, muted, accent, field, dim, matched, error, ripple, track;
    private final Locale locale;
    private final android.content.pm.PackageManager packages;
    private final android.util.LruCache<String,String> names;

    private Ui(String lang, String mode, Locale device, boolean night,
               android.content.pm.PackageManager packages) {
        this.packages=packages;
        names=packages==null?null:new android.util.LruCache<>(32);
        localeChoice = switch (lang) {
            case "zh-Hans", "zh-Hant", "en" -> lang;
            default -> "system";
        };
        themeChoice = switch (mode) {
            case "dark", "light" -> mode;
            default -> "system";
        };
        language = localeChoice.equals("system") ? languageOf(device) : localeChoice;
        locale = Locale.forLanguageTag(language);
        dark = themeChoice.equals("system") ? night : themeChoice.equals("dark");
        paper = dark ? 0xff0e1014 : 0xfffafbfd;
        ink = dark ? 0xfff3f5fa : 0xff181c25;
        muted = dark ? 0xffa4adbe : 0xff606776;
        accent = dark ? 0xffa7bdff : 0xff3659bc;
        field = dark ? 0xff1b1f27 : 0xffedf1f8;
        dim = dark ? 0xff8792a7 : 0xff747c8b;
        matched = dark ? 0xff23345b : 0xffdfe8ff;
        error = dark ? 0xffffa58b : 0xff992a17;
        ripple = dark ? 0x38b5caff : 0x24355abe;
        track = dark ? 0xff495369 : 0xffb3bdd0;
    }

    private static String languageOf(Locale device) {
        if (!"zh".equals(device.getLanguage())) return "en";
        return switch (device.getScript()) {
            case "Hant" -> "zh-Hant";
            case "Hans" -> "zh-Hans";
            default -> switch (device.getCountry()) {
                case "TW","MO","HK" -> "zh-Hant";
                default -> "zh-Hans";
            };
        };
    }

    public static Ui resolve(String saved, Locale device, boolean night) {
        return resolve(saved,device,night,null);
    }

    private static Ui resolve(String saved,Locale device,boolean night,android.content.pm.PackageManager packages) {
        int split = saved.indexOf('/');
        if (split <= 0 || split != saved.lastIndexOf('/')) return new Ui("system","system",device,night,packages);
        return new Ui(saved.substring(0,split),saved.substring(split+1),device,night,packages);
    }

    public static String encode(String lang, String theme) { return lang + "/" + theme; }
    public String resolved() { return encode(language,dark ? "dark" : "light"); }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("presentation",Context.MODE_PRIVATE);
    }

    public static Ui of(Context c) {
        return preview(c,prefs(c).getString(KEY,""));
    }

    public static Ui preview(Context c,String saved) {
        Configuration config = c.getResources().getConfiguration();
        Locale device = config.getLocales().isEmpty() ? Locale.getDefault() : config.getLocales().get(0);
        return resolve(saved,device,(config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,c.getPackageManager());
    }

    public void save(Context context) {
        prefs(context).edit().putString(KEY,encode(localeChoice,themeChoice)).apply();
    }

    public int dialogTheme() {
        return dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
    }

    public void apply(Activity activity) {
        int theme = activity.getResources().getIdentifier(dark ? "ControlDarkTheme" : "ControlLightTheme",
                "style",activity.getPackageName());
        if (theme != 0) activity.setTheme(theme);
        apply(activity.getWindow());
    }

    public void apply(Window window) {
        window.setBackgroundDrawable(new ColorDrawable(paper));
        window.setStatusBarColor(paper);
        window.setNavigationBarColor(paper);
        // PhoneWindow.getInsetsController() assumes the decor is already installed.
        View root = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(dark ? 0 : bars,bars);
        } else {
            int bars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            int current = root.getSystemUiVisibility();
            root.setSystemUiVisibility(dark ? current & ~bars : current | bars);
        }
    }

    public String t(String simplified,String traditional,String english,Object... args) {
        String pattern = switch (language) {
            case "zh-Hans" -> simplified;
            case "zh-Hant" -> traditional;
            default -> english;
        };
        return args.length == 0 ? pattern : String.format(locale,pattern,args);
    }

    // These values are persisted by older controllers and are also used by the
    // access grant check. Translate only for display, never mutate the wire data.
    public String app(String name) {
        if (name==null || name.indexOf('.')<=0) return name;
        if (packages==null) return shortName(name);
        String cached=names.get(name);
        if (cached!=null) return cached;
        String label=name;
        try {
            String text=packages.getApplicationLabel(packages.getApplicationInfo(name,0))
                    .toString().replace('\n',' ').replace('\r',' ').trim();
            if (!text.isEmpty()) label=text;
        } catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException ignored) { }
        if (name.equals(label)) label=shortName(name);
        names.put(name,label);
        return label;
    }

    private String shortName(String name) {
        return switch (name) {
            case "com.ss.android.ugc.aweme" -> t("抖音","抖音","Douyin");
            case "tv.danmaku.bili" -> "bilibili";
            case "com.tencent.mm" -> t("微信","微信","WeChat");
            case "com.tencent.mobileqq" -> "QQ";
            case "com.tencent.tim" -> "TIM";
            default -> name;
        };
    }

    public String operation(String label) {
        int split = label.indexOf(" · ");
        if (split < 1) return label;
        String action = label.substring(split+3);
        boolean accessible = action.startsWith("无障碍");
        if (accessible) action = action.substring(3);
        String text = switch (action) {
            case "查看页面" -> t(action,"檢視頁面","Viewing page");
            case "编辑内容" -> t(action,"編輯內容","Editing");
            case "滚动页面" -> t(action,"捲動頁面","Scrolling");
            case "切换标签" -> t(action,"切換分頁","Switching tabs");
            case "识别标签" -> t(action,"辨識分頁","Checking tabs");
            case "点击控件" -> t(action,"點按控制項","Tapping");
            case "打开应用" -> t(action,"開啟應用程式","Opening app");
            case "请求夺舍" -> t(action,"請求奪舍","Requesting display transfer");
            case "移至副屏" -> t(action,"移至副螢幕","Moving to a secondary display");
            case "取消夺舍" -> t(action,"取消奪舍","Cancelling display transfer");
            case "返回" -> t(action,"返回","Going back");
            case "提交任务" -> t(action,"提交工作","Submitting");
            case "读取手机定位" -> t(action,"讀取手機定位","Reading phone location");
            case "切换手机定位" -> t(action,"切換手機定位","Changing location settings");
            case "模拟 GPS 定位" -> t(action,"模擬 GPS 定位","Simulating GPS location");
            case "使用虚拟摄像头" -> t(action,"使用虛擬攝影機","Using virtual camera");
            case "切换虚拟摄像头输入" -> t(action,"切換虛擬攝影機輸入","Switching virtual camera source");
            case "屏幕引导" -> t(action,"螢幕引導","Screen guidance");
            case "执行操作" -> t(action,"執行操作","Working");
            case "后台操作" -> t(action,"背景操作","Working in background");
            case "副屏" -> t(action,"副螢幕","Secondary display");
            case "查看应用范围" -> t(action,"檢視應用範圍","Viewing app access");
            case "管理应用范围" -> t(action,"管理應用範圍","Managing app access");
            default -> null;
        };
        if (text == null) return label;
        return app(label.substring(0,split)) + " · " + (accessible ? t("无障碍","無障礙","Accessibility · ") : "") + text;
    }

    public String detail(String value) {
        if (value == null || value.isEmpty() || "zh-Hans".equals(language)) return value;
        return switch (value) {
            case "自动操作已暂停" -> t(value,"自動操作已暫停","Automation paused");
            case "正在将副屏移到手机" -> t(value,"正在將副螢幕移到手機","Moving the app to your phone");
            case "页面已移到手机" -> t(value,"頁面已移到手機","App moved to your phone");
            case "自动操作已暂停。未能确认页面转移，请手动打开应用。","操作已暂停，未能转移页面，请手动打开应用" ->
                    t(value,"操作已暫停。請手動開啟應用程式。","Automation paused. Open the app manually.");
            default -> value;
        };
    }
}
