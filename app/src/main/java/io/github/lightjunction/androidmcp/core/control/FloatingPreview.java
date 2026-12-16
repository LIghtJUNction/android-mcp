package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.Service;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;

import static android.view.WindowManager.LayoutParams.*;

/** A local, read-only overlay bound to the display the user explicitly selected. */
public final class FloatingPreview extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private WindowManager.LayoutParams params;
    private LinearLayout panel;
    private PreviewSurface preview;
    private TextView handle, resize, takeover, dismiss;
    private Ui theme;
    private final SharedPreferences.OnSharedPreferenceChangeListener appearance = (prefs, key) -> {
        if (panel != null) applyTheme();
    };
    private int displayId = -1, maxX, maxY;
    private long generation = -1;
    private boolean large;
    private float originX, originY;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) { close(); }
    };

    static boolean open(Activity activity, int id, long generation) {
        Display display = activity.getWindow().getDecorView().getDisplay();
        if (!activity.hasWindowFocus() || display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY
                || !unlocked(activity)) return false;
        try {
            if (!Settings.canDrawOverlays(activity)) {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
                return false;
            }
            if (id <= 0 || id != target(activity,generation)) {
                Toast.makeText(activity, Ui.of(activity).t("副屏已变化，请重新选择", "副螢幕已變更，請重新選擇",
                        "Display changed. Choose it again."), Toast.LENGTH_SHORT).show();
                return false;
            }
            return activity.startService(new Intent(activity, FloatingPreview.class)
                    .putExtra("displayId", id).putExtra("previewGeneration", generation)) != null;
        } catch (RuntimeException denied) {
            Toast.makeText(activity, Ui.of(activity).t("请检查悬浮窗权限", "請檢查懸浮視窗權限",
                    "Check the permission to display over other apps."), Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private static boolean unlocked(Context c) {
        KeyguardManager lock = c.getSystemService(KeyguardManager.class);
        return lock != null && !lock.isKeyguardLocked() && !lock.isDeviceLocked()
                && c.getSystemService(PowerManager.class).isInteractive();
    }

    private static int target(Context c, long generation) {
        Bundle s = ControlStore.read(c);
        return s.getLong("previewGeneration") == generation && s.getBoolean("active")
                && !s.getBoolean("transferring") && !"manual".equals(s.getString("mode"))
                ? s.getInt("displayId", -1) : -1;
    }

    @Override public void onCreate() {
        super.onCreate();
        Ui.prefs(this).registerOnSharedPreferenceChangeListener(appearance);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_BACKGROUND);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenOff, filter);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        int id = intent == null ? -1 : intent.getIntExtra("displayId", -1);
        long requested = intent == null ? -1 : intent.getLongExtra("previewGeneration",-1);
        try {
            if (id <= 0 || id != target(this,requested) || !unlocked(this) || !Settings.canDrawOverlays(this)) close();
            else if (panel == null || id != displayId || generation != requested) {
                detach();
                displayId = id;
                generation = requested;
                Display primary = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                Context ui = createDisplayContext(primary);
                if (Build.VERSION.SDK_INT >= 30) ui = ui.createWindowContext(TYPE_APPLICATION_OVERLAY, null);
                windows = ui.getSystemService(WindowManager.class);
                build(ui);
                if (!layout(true)) { close(); return START_NOT_STICKY; }
                windows.addView(panel, params);
                main.post(this::refresh);
            }
        } catch (RuntimeException denied) {
            close();
            Toast.makeText(this, Ui.of(this).t("无法显示副屏预览", "無法顯示副螢幕預覽",
                    "Couldn’t show the preview."), Toast.LENGTH_SHORT).show();
        }
        return START_NOT_STICKY;
    }

    private boolean current() {
        return panel != null && Settings.canDrawOverlays(this) && unlocked(this) && displayId == target(this,generation);
    }

    private void refresh() {
        try {
            if (!current()) { close(); return; }
            main.postDelayed(this::refresh, 450);
        } catch (RuntimeException unavailable) { close(); }
    }

    private int dp(int size) {
        return Math.round(size * panel.getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void build(Context ui) {
        params = new WindowManager.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, TYPE_APPLICATION_OVERLAY,
                FLAG_SECURE | FLAG_HARDWARE_ACCELERATED | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setTitle("Android MCP");
        panel = new LinearLayout(ui) {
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
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setElevation(dp(6));
        panel.setPadding(dp(6), 0, dp(6), dp(6));

        handle = new TextView(ui);
        handle.setSingleLine(true);
        handle.setEllipsize(TextUtils.TruncateAt.END);
        handle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        handle.setGravity(Gravity.CENTER);
        handle.setTextSize(12);
        handle.setOnTouchListener(this::drag);
        panel.addView(handle, -1, dp(34));
        preview = new PreviewSurface(ui, displayId, generation, "overlay");
        preview.setOnTouchListener(this::drag);
        panel.addView(preview, -1, 0);

        LinearLayout bar = new LinearLayout(ui);
        bar.setPadding(0, dp(6), 0, 0);
        panel.addView(bar, -1, dp(48));
        resize = button(bar, false, v -> { large = !large; if (!layout(false)) close(); });
        takeover = button(bar, true, v -> {
            try {
                synchronized (ControlStore.class) {
                    if (current()) ControlStore.take(this, ControlStore.read(this).getLong("epoch"),displayId);
                }
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, theme.t("请在控制面板确认接管状态", "請在控制面板確認接管狀態",
                        "Check the control panel to confirm who’s in control."), Toast.LENGTH_SHORT).show();
            } finally { close(); }
        });
        dismiss = button(bar, false, v -> close());
        applyTheme();
    }

    /** A palette or language change must not detach the active preview surface. */
    private void applyTheme() {
        theme = Ui.of(this);
        panel.setBackground(rounded(theme.paper, 18));
        String screen = ControlActivity.screenName(ControlStore.read(this), displayId, theme);
        handle.setText(screen);
        handle.setContentDescription(theme.t("%s，拖动可移动窗口", "%s，拖曳可移動視窗",
                "%s, drag to move the window", screen));
        handle.setTextColor(theme.ink);
        preview.setContentDescription(theme.t("副屏实时预览，只读", "副螢幕即時預覽，唯讀",
                "Read-only live preview"));
        resize.setTextColor(theme.ink);
        resizeLabel();
        takeover.setText(theme.t("接管", "接管", "Take over"));
        takeover.setTextColor(theme.paper);
        takeover.setBackground(rounded(theme.accent, 15));
        dismiss.setText(theme.t("关闭", "關閉", "Close"));
        dismiss.setTextColor(theme.ink);
    }

    private void resizeLabel() {
        resize.setText(large ? theme.t("缩小", "縮小", "Smaller") : theme.t("放大", "放大", "Larger"));
    }

    private TextView button(LinearLayout bar, boolean primary, View.OnClickListener listener) {
        TextView view = new TextView(bar.getContext());
        view.setGravity(Gravity.CENTER);
        view.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setFilterTouchesWhenObscured(true);
        view.setOnClickListener(listener);
        bar.addView(view, new LinearLayout.LayoutParams(0, -1, primary ? 1.32f : 1f));
        return view;
    }

    private boolean layout(boolean initial) {
        Rect bounds = new Rect();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            bounds.set(metrics.getBounds());
            bounds.inset(metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()));
        } else windows.getDefaultDisplay().getRectSize(bounds);
        PreviewSize fit = preview.source.inside(Math.min(dp(large ? 236 : 158),bounds.width() - dp(24)),
                bounds.height() - dp(100));
        int width = fit.width();
        if (width < dp(88) || bounds.width() < dp(150)) return false;
        params.width = Math.max(width + dp(12), dp(150));
        params.height = fit.height() + dp(88);
        LinearLayout.LayoutParams image = new LinearLayout.LayoutParams(width, fit.height());
        image.gravity = Gravity.CENTER_HORIZONTAL;
        preview.setLayoutParams(image);
        resizeLabel();
        maxX = Math.max(0, bounds.width() - params.width);
        maxY = Math.max(0, bounds.height() - params.height);
        if (initial) {
            params.x = Math.max(0, maxX - dp(12));
            params.y = maxY / 2;
        } else move(params.x, params.y);
        return true;
    }

    private boolean drag(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                originX = event.getRawX() - params.x;
                originY = event.getRawY() - params.y;
                break;
            case MotionEvent.ACTION_MOVE:
                move(Math.round(event.getRawX() - originX), Math.round(event.getRawY() - originY));
                break;
        }
        return true;
    }

    private void move(int x, int y) {
        params.x = Math.max(0, Math.min(maxX, x));
        params.y = Math.max(0, Math.min(maxY, y));
        try { windows.updateViewLayout(panel, params); }
        catch (RuntimeException lost) { close(); }
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (panel != null) {
            applyTheme();
            if (!layout(false)) close();
        }
    }

    private void detach() {
        main.removeCallbacksAndMessages(null);
        if (panel != null) {
            try { windows.removeViewImmediate(panel); } catch (IllegalArgumentException gone) {}
        }
        panel = null;
        preview = null;
        handle = resize = takeover = dismiss = null;
        displayId = -1;
    }

    private void close() { detach(); stopSelf(); }

    @Override public void onDestroy() {
        detach();
        Ui.prefs(this).unregisterOnSharedPreferenceChangeListener(appearance);
        unregisterReceiver(screenOff);
        super.onDestroy();
    }
}
