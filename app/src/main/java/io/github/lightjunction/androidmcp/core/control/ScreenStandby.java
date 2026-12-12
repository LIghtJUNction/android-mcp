package io.github.lightjunction.androidmcp.core.control;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import io.github.lightjunction.androidmcp.core.Ui;

/** Only the local control window stays awake. The system still owns power and the keyguard. */
final class ScreenStandby {
    static final String KEY = "screen_standby";
    private final ControlActivity owner;
    private final View root, content;
    private final StandbyTimer timer = new StandbyTimer();
    private BlackWindow black;
    private boolean enabled;

    ScreenStandby(ControlActivity owner, View root, View content) {
        this.owner = owner;
        this.root = root;
        this.content = content;
    }

    static long timeout(Context c) {
        try {
            return Settings.System.getLong(c.getContentResolver(),Settings.System.SCREEN_OFF_TIMEOUT,-1);
        } catch (SecurityException denied) {
            return -1;
        }
    }

    void reload() {
        enabled = Ui.prefs(owner).getBoolean(KEY,false);
        timer.configure(enabled,enabled ? timeout(owner) : 0);
    }

    void interact() { timer.interact(SystemClock.uptimeMillis()); }

    // ControlActivity already checks for changes of handoff state every 600 ms.
    boolean update(boolean allowed, boolean now) {
        if (!enabled || !allowed) {
            stop();
            return false;
        }
        // A dialog has its own focus. Never let a control tick dismiss it just for taking focus.
        if (black != null) return true;
        boolean focused = owner.hasWindowFocus();
        root.setKeepScreenOn(focused && timer.enabled());
        if (timer.due(focused,SystemClock.uptimeMillis()) || (now && focused)) {
            root.setKeepScreenOn(false);
            timer.due(false,0);
            owner.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
            BlackWindow window = new BlackWindow(owner);
            black = window;
            window.setOnDismissListener(d -> restore(window));
            try {
                window.show();
                content.setVisibility(View.INVISIBLE);
            } catch (WindowManager.BadTokenException gone) {
                restore(window);
            }
        }
        return true;
    }

    void stop() {
        root.setKeepScreenOn(false);
        timer.due(false,0);
        BlackWindow current = black;
        if (current != null) {
            restore(current);
            current.dismiss();
        }
    }

    private void restore(BlackWindow window) {
        if (window != black) return;
        black = null;
        content.setVisibility(owner.isInPictureInPictureMode() ? View.GONE : View.VISIBLE);
    }

    /** Brightness and immersive mode disappear with this dialog, even on a forced lifecycle exit. */
    private static final class BlackWindow extends Dialog {
        BlackWindow(ControlActivity activity) {
            super(activity,android.R.style.Theme_Material_NoActionBar_Fullscreen);
            Window window = getWindow();
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.screenBrightness = lp.buttonBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF;
            lp.windowAnimations = 0;
            window.setAttributes(lp);
            View screen = new View(getContext());
            screen.setBackgroundColor(Color.BLACK);
            screen.setContentDescription(Ui.of(activity).t("点按亮屏","點按喚醒","Tap to wake"));
            screen.setOnClickListener(v -> dismiss());
            setContentView(screen);
        }

        @Override protected void onStart() {
            super.onStart();
            Window window = getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                WindowInsetsController bars = window.getInsetsController();
                if (bars != null) {
                    bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    bars.hide(WindowInsets.Type.systemBars());
                }
            } else {
                window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
            }
        }

        @Override public void onWindowFocusChanged(boolean focus) {
            super.onWindowFocusChanged(focus);
            if (!focus && isShowing()) dismiss();
        }

        // Finish on release. Neither the first tap nor a held volume key reaches other controls.
        @Override public boolean dispatchKeyEvent(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_POWER) return super.dispatchKeyEvent(event);
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dismiss();
            return true;
        }
    }
}
