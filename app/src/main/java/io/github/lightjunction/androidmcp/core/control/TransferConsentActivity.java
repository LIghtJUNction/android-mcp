package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.Ui;
import io.github.lightjunction.androidmcp.core.control.TransferConsent.Mode;
import io.github.lightjunction.androidmcp.core.control.TransferConsent.Pending;

/** Private phone dialog. An intent can select a request, never approve it or set a policy. */
public final class TransferConsentActivity extends Activity {
    static final String SETTINGS = "io.github.lightjunction.androidmcp.core.TRANSFER_SETTINGS";
    private static final int METHODS = BiometricManager.Authenticators.BIOMETRIC_STRONG
            | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private Ui ui;
    private Pending request;
    private Mode initial;
    private LinearLayout content;
    private CancellationSignal challenge;
    private boolean resumed, closed;
    private long verifiedUntil;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable expiry = this::close;

    static String label(Ui ui, Mode mode) {
        return switch (mode) {
            case ASK -> ui.t("每次验证","每次驗證","Verify every time");
            case ALLOW -> ui.t("自动批准","自動核准","Approve automatically");
            case DENY -> ui.t("一律禁止","一律禁止","Always deny");
        };
    }

    @Override protected void onCreate(Bundle state) {
        ui = Ui.of(this);
        setTheme(ui.dark ? android.R.style.Theme_Material_Dialog_NoActionBar
                : android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setHideOverlayWindows(true);
        if (state != null || !onPhone()) { finish(); return; }
        initial = TransferConsent.mode(this);
        if (!SETTINGS.equals(getIntent().getAction())) {
            Pending candidate = TransferConsent.pending(this);
            if (candidate == null || !candidate.id().equals(getIntent().getStringExtra("id"))) {
                Toast.makeText(this,ui.t("请求已失效","請求已失效","Request is no longer active"),Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            request = candidate;
        }
        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22),dp(22),dp(22),dp(18));
        scroll.addView(content,-1,-2);
        setContentView(scroll);
        getWindow().setBackgroundDrawable(shape(ui.paper));
        int width = getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(dp(420),width - dp(32)),WindowManager.LayoutParams.WRAP_CONTENT);
        setFinishOnTouchOutside(true);
        if (request == null) policy(); else review();
    }

    private void review() {
        String pkg = request.packageName();
        String name = pkg;
        try {
            var pm = getPackageManager();
            String app = pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString()
                    .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]","").trim();
            if (!app.isEmpty() && app.length() <= 60 && !app.equals(pkg)) name = app + "\n" + pkg;
        } catch (android.content.pm.PackageManager.NameNotFoundException gone) { close(); return; }
        heading(ui.t("夺舍 · 移至副屏","奪舍 · 移至副螢幕","Move to secondary display"));
        details(name);
        details(ui.t("助手将把当前页面移出主屏，在副屏查看并操作它。仅允许这一次。",
                "助理會把目前頁面移出主螢幕，在副螢幕檢視及操作它。僅允許這一次。",
                "The assistant will move this page off your main screen and can view and control it on a secondary display. This approval is for one move."));
        option(ui.t("验证并移至副屏","驗證並移至副螢幕","Verify and move"),true,this::verify);
        option(ui.t("拒绝","拒絕","Deny"),false,this::close);
        timer.postDelayed(expiry, Math.max(0,request.until() - SystemClock.elapsedRealtime()));
    }

    private void policy() {
        heading(ui.t("夺舍权限","奪舍權限","App transfer permissions"));
        details(ui.t("助手可将已授权的第三方应用从主屏移到副屏查看和操作。默认每次都要在手机上验证。自动批准后，移屏前不再询问。",
                "助理可將已授權的第三方應用程式從主螢幕移到副螢幕檢視及操作。預設每次都要在手機上驗證。自動核准後，移動前不再詢問。",
                "The assistant can move authorized third-party apps to a secondary display to view and control them. By default each move requires verification. Automatic approval skips future prompts."));
        for (Mode next : new Mode[]{Mode.ASK,Mode.ALLOW,Mode.DENY}) {
            boolean selected = initial == next;
            Button button = option(label(ui,next),selected,() -> {
                if (next == initial) { finish(); return; }
                if (next == Mode.ALLOW) verify();
                else save(next);
            });
            button.setSelected(selected);
        }
    }

    private void save(Mode mode) {
        try { TransferConsent.setMode(this,mode); }
        catch (IllegalStateException failure) {
            Toast.makeText(this,ui.t("未能保存夺舍权限","無法儲存奪舍權限","Could not save transfer permissions."),
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private boolean onPhone() {
        Display display = getDisplay();
        KeyguardManager lock = getSystemService(KeyguardManager.class);
        return display != null && display.getDisplayId() == Display.DEFAULT_DISPLAY
                && !isInPictureInPictureMode() && !isInMultiWindowMode()
                && DeviceState.interactive(this) && lock != null && !lock.isDeviceLocked();
    }

    private boolean valid() {
        return resumed && !closed && !isFinishing() && !isDestroyed() && hasWindowFocus() && onPhone()
                && initial == TransferConsent.mode(this)
                && (request == null || (request == TransferConsent.pending(this)
                && SystemClock.elapsedRealtime() < request.until()));
    }

    private void verify() {
        BiometricManager manager = getSystemService(BiometricManager.class);
        if (manager == null || manager.canAuthenticate(METHODS) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this,ui.t("请先设置系统锁屏凭据或指纹","請先設定系統鎖定憑證或指紋",
                    "Set up a device screen lock or fingerprint first."),Toast.LENGTH_LONG).show();
            close();
            return;
        }
        CancellationSignal token = new CancellationSignal();
        challenge = token;
        if (request == null) timer.postDelayed(expiry,120_000);
        String title = request == null ? ui.t("开启自动批准","開啟自動核准","Enable automatic approval")
                : ui.t("批准本次夺舍","核准本次奪舍","Approve this move");
        String detail = request == null ? ui.t("今后已授权应用移至副屏前不再询问",
                "日後已授權的應用程式移至副螢幕前不再詢問","Move authorized apps without asking in the future.")
                : request.packageName();
        try {
            new BiometricPrompt.Builder(this).setTitle(title).setDescription(detail)
                    .setAllowedAuthenticators(METHODS).setConfirmationRequired(true).build()
                    .authenticate(token,getMainExecutor(),new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationError(int code, CharSequence message) {
                            if (token == challenge) close();
                        }
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            if (token != challenge || token.isCanceled() || closed) return;
                            // Some credential screens pause the caller. Only commit after the same
                            // window is resumed and focused, within a short return interval.
                            verifiedUntil = SystemClock.elapsedRealtime() + 3_000;
                            timer.postDelayed(expiry,3_000);
                            complete();
                        }
                    });
        } catch (RuntimeException unavailable) { close(); }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) complete();
    }

    private void complete() {
        if (verifiedUntil == 0 || !resumed || !hasWindowFocus()) return;
        if (SystemClock.elapsedRealtime() >= verifiedUntil || !valid()) { close(); return; }
        verifiedUntil = 0;
        challenge = null;
        closed = true;
        timer.removeCallbacks(expiry);
        if (request == null) save(Mode.ALLOW);
        else {
            if (TransferConsent.decide(this,request,true)) setResult(RESULT_OK);
            finish();
        }
    }

    private void close() {
        if (closed) return;
        closed = true;
        verifiedUntil = 0;
        timer.removeCallbacks(expiry);
        if (challenge != null) challenge.cancel();
        challenge = null;
        if (request != null) TransferConsent.decide(this,request,false);
        if (!isFinishing() && !isDestroyed()) finish();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        complete();
    }

    @Override protected void onPause() {
        resumed = false;
        if (challenge == null || isFinishing()) close();
        super.onPause();
    }

    @Override protected void onDestroy() {
        close();
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if ((event.getFlags() & (MotionEvent.FLAG_WINDOW_IS_OBSCURED
                | MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0) {
            close();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(24));
        return shape;
    }

    private void heading(String text) {
        TextView heading = new TextView(this);
        heading.setText(text);
        heading.setTextColor(ui.ink);
        heading.setTextSize(21);
        heading.setAccessibilityHeading(true);
        content.addView(heading,-1,-2);
    }

    private void details(String text) {
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextColor(ui.muted);
        body.setTextSize(15);
        body.setPadding(0,dp(12),0,dp(8));
        content.addView(body,-1,-2);
    }

    private Button option(String label,boolean primary,Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setFilterTouchesWhenObscured(true);
        button.setMinHeight(dp(48));
        button.setTextSize(16);
        button.setTextColor(primary ? ui.paper : ui.ink);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),
                shape(primary ? ui.ink : ui.field),null));
        button.setOnClickListener(v -> {
            if (challenge != null) return;
            if (valid()) action.run();
            else close();
        });
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1,-2);
        row.topMargin = dp(8);
        content.addView(button,row);
        return button;
    }
}
