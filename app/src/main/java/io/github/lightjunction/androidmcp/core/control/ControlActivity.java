package io.github.lightjunction.androidmcp.core.control;

import android.Manifest;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.util.Rational;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.Arrays;
import io.github.lightjunction.androidmcp.core.Ui;

/** Explicit, local handoff. Launch intents carry no authority and are never read. */
public final class ControlActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            update();
            main.postDelayed(this,600);
        }
    };
    private Ui ui;
    private int ink, paper, muted, ember;
    private AppearanceSheet preferences;
    private ScreenStandby standby;
    private View standbyNow;
    private LinearLayout header, footer, modes, column, displayRail;
    private FrameLayout stage, root;
    private boolean compact, previewCollapsed;
    private ScrollView scroll;
    private HorizontalScrollView picker;
    private LinearLayout choices;
    private int[] screenIds;
    private String[] screenNames;
    private int selectedId = -1;
    private boolean pinned;
    private SignalView signal;
    private PreviewSurface live;
    private LivePanel conversation;
    private int displayId = -1;
    private long previewGeneration = -1;
    private final GradientDrawable light = new GradientDrawable();
    private final GradientDrawable key = new GradientDrawable();
    private TextView restingTitle;
    private TextView status;
    private boolean started;

    private Button pip, approval, checkTitle, transfer, transferSettings, previewToggle;
    private static final int REVIEW_TRANSFER = 0x4721;
    private TransferConsent.Pending transferRequest;
    private PreviewTitle review;
    private PhoneConsent.Pending pending;
    private TextView title, label, message, hint;
    private Button action, cancel, permission, plugins;
    private boolean resumed, manual, obscured;
    private long epoch, armedAt;

    @Override protected void onCreate(Bundle saved) {
        ui = Ui.of(this);
        ui.apply(this);
        ink = ui.ink;
        paper = ui.paper;
        muted = ui.muted;
        ember = ui.accent;
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec,heightSpec);
                if (compact && live != null && live.getParent() == this)
                    measurePreview(getMeasuredWidth(),getMeasuredHeight());
            }
        };
        root.setBackgroundColor(paper);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(paper);
        scroll.setOnApplyWindowInsetsListener((view,insets) -> {
            if (isInPictureInPictureMode()) view.setPadding(0,0,0,0);
            else view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        header = block(column);
        LinearLayout rail = new LinearLayout(this);
        rail.setGravity(Gravity.CENTER_VERTICAL);
        rail.setMinimumHeight(dp(48));
        header.addView(rail,-1,-2);
        ImageView mark = new ImageView(this);
        mark.setImageResource(getApplicationInfo().icon);
        rail.addView(mark,dp(30),dp(30));
        TextView brand = line(rail,16,ink,0);
        brand.setPadding(dp(9),0,0,0);
        brand.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        brand.setLetterSpacing(.01f);
        brand.setText("Android MCP");
        brand.setSingleLine();
        brand.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        status = line(rail,13,muted,0);
        light.setShape(GradientDrawable.OVAL);
        light.setBounds(0,0,dp(7),dp(7));
        status.setCompoundDrawables(light,null,null,null);
        status.setCompoundDrawablePadding(dp(8));
        status.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        standbyNow = AppearanceSheet.standbyTrigger(this,ui);
        standbyNow.setOnClickListener(v -> { if (local()) update(true); });
        standbyNow.setVisibility(View.GONE);
        rail.addView(standbyNow,dp(48),dp(48));
        View appearance = AppearanceSheet.trigger(this,ui);
        appearance.setOnClickListener(v -> {
            if (!local() || compact || isInPictureInPictureMode()) return;
            if (preferences != null && preferences.isShowing()) return;
            preferences = new AppearanceSheet(this,ui);
            preferences.show();
        });
        rail.addView(appearance,dp(48),dp(48));
        title = line(header,30,ink,18);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        label = line(header,15,muted,5);
        message = line(header,16,ink,8);
        transfer = button(header,false);
        transfer.setVisibility(View.GONE);
        transfer.setOnClickListener(v -> {
            if (!local() || compact || isInMultiWindowMode() || transferRequest == null
                    || transferRequest != TransferConsent.pending(this)) return;
            startActivityForResult(new Intent(this,TransferConsentActivity.class)
                    .putExtra("id",transferRequest.id()),REVIEW_TRANSFER);
        });
        previewCollapsed = saved != null && saved.getBoolean("previewCollapsed");
        displayRail = new LinearLayout(this);
        displayRail.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams displayRailParams = new LinearLayout.LayoutParams(-1,-2);
        displayRailParams.topMargin = dp(8);
        header.addView(displayRail,displayRailParams);
        picker = new HorizontalScrollView(this);
        picker.setHorizontalScrollBarEnabled(false);
        picker.setVisibility(View.GONE);
        choices = new LinearLayout(this);
        picker.addView(choices,-2,-2);
        displayRail.addView(picker,new LinearLayout.LayoutParams(0,-2,1));
        previewToggle = button(displayRail,false);
        previewToggle.setTextSize(13);
        previewToggle.setMinHeight(dp(48));
        previewToggle.setPadding(dp(10),0,dp(10),0);
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(-2,-2);
        toggleParams.setMarginStart(dp(6));
        previewToggle.setLayoutParams(toggleParams);
        previewToggle.setOnClickListener(v -> {
            if (!local() || compact || live == null) return;
            previewCollapsed = !previewCollapsed;
            update();
        });
        stage = new FrameLayout(this) {
            @Override protected void onMeasure(int w,int h) {
                super.onMeasure(w,h);
                if (!compact && live != null && live.getParent() == this)
                    measurePreview(getMeasuredWidth(),getMeasuredHeight());
            }
        };
        signal = new SignalView(this);
        GradientDrawable previewPanel = new GradientDrawable();
        previewPanel.setColor(ui.field);
        previewPanel.setCornerRadius(dp(20));
        stage.setBackground(previewPanel);
        stage.setClipToOutline(true);
        stage.addView(signal,-1,-1);
        column.addView(stage,new LinearLayout.LayoutParams(-1,dp(244),1));
        conversation = new LivePanel(this, this::local);
        conversation.restoreDraft(getLastNonConfigurationInstance());
        column.addView(conversation,-1,-2);
        footer = block(column);
        modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        pip = shortcut(ui.t("系统小窗","系統小窗","Picture-in-picture"),v -> picture());
        shortcut(ui.t("悬浮窗","浮動視窗","Overlay"),v -> {
            if (!local() || live == null) return;
            if (FloatingPreview.open(this,displayId,previewGeneration)) moveTaskToBack(true);
        });
        checkTitle = shortcut(ui.t("核对标题","核對標題","Check title"),v -> {
            PreviewSurface selected = live;
            long grant = epoch;
            if (selected != null) review.ask(selected,() -> canReview(selected,grant));
        });
        review = new PreviewTitle(this,ui,line(footer,14,ink,10));
        restingTitle = line(footer,28,ink,0);
        restingTitle.setGravity(Gravity.CENTER);
        restingTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        restingTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hint = line(footer,14,muted,8);
        action = button(footer,true);
        action.setOnClickListener(v -> act());
        footer.addView(modes,-1,-2);
        cancel = button(footer,false);
        cancel.setText(ui.t("取消","取消","Cancel"));
        cancel.setOnClickListener(v -> { armedAt = 0; update(); });
        permission = button(footer,false);
        permission.setOnClickListener(v -> notifications());
        if (Build.VERSION.SDK_INT >= 31) {
            plugins = button(footer,false);
            plugins.setText(ui.t("插件管理","外掛管理","Plugins"));
            plugins.setOnClickListener(v -> {
                if (local() && !compact && !isInPictureInPictureMode())
                    startActivity(new Intent(this,io.github.lightjunction.androidmcp.core.PluginActivity.class));
            });
        }
        transferSettings = button(footer,false);
        transferSettings.setOnClickListener(v -> {
            if (local() && !compact && !isInMultiWindowMode())
                startActivity(new Intent(this,TransferConsentActivity.class)
                        .setAction(TransferConsentActivity.SETTINGS));
        });
        approval = button(footer,false);
        approval.setVisibility(View.GONE);
        approval.setOnClickListener(v -> {
            if (local() && !compact && !isInPictureInPictureMode()) PhoneConsent.review(this,pending);
        });
        root.addView(scroll,-1,-1);
        standby = new ScreenStandby(this,root,scroll);
        setContentView(root);
        ControlNotice.render(this,ControlStore.read(this));
        layoutMode(isInPictureInPictureMode());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("previewCollapsed",previewCollapsed);
        super.onSaveInstanceState(state);
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return conversation.retainDraft();
    }

    @Override protected void onDestroy() {
        if (preferences != null) preferences.dismiss();
        super.onDestroy();
    }

    private LinearLayout block(LinearLayout parent) {
        LinearLayout child = new LinearLayout(this);
        child.setOrientation(LinearLayout.VERTICAL);
        parent.addView(child,-1,-2);
        return child;
    }

    private Button shortcut(String text,View.OnClickListener click) {
        Button item = button(modes,false);
        item.setText(text);
        item.setTextSize(15);
        item.setOnClickListener(click);
        item.setMinHeight(dp(48));
        item.setPadding(dp(6),dp(8),dp(6),dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,-2,1);
        lp.setMargins(dp(3),dp(10),dp(3),0);
        item.setLayoutParams(lp);
        return item;
    }

    private void picture() {
        if (!local() || live == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return;
        try {
            if (enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(1,2))
                    .build())) return;
        } catch (RuntimeException unsupported) { /* OEMs can disable PiP per app. */ }
        Toast.makeText(this,ui.t("系统小窗不可用，请检查画中画权限","系統小窗無法使用，請檢查子母畫面權限",
                "Check picture-in-picture permission."),Toast.LENGTH_SHORT).show();
    }

    static String screenName(Bundle state, int id,Ui ui) {
        int[] ids = state.getIntArray("displayIds");
        String[] names = state.getStringArray("displayLabels");
        if (ids != null && names != null) {
            for (int i = 0; i < Math.min(ids.length,names.length); i++)
                if (ids[i] == id && names[i] != null && !names[i].trim().isEmpty()) return ui.app(names[i]);
        }
        return ui.t("副屏 %d","副螢幕 %d","Display %d",id);
    }

    private boolean screens(Bundle state) {
        int[] ids = state.getIntArray("displayIds");
        String[] names = state.getStringArray("displayLabels");
        boolean fixed = state.getBoolean("pinned");
        boolean multiple = ids != null && ids.length > 0 && (ids.length > 1 || live == null || fixed)
                && ControlState.AUTO.equals(state.getString("mode")) && state.getBoolean("active");
        boolean showTabs = (multiple || ids != null && ids.length == 1
                && ControlState.AUTO.equals(state.getString("mode")) && state.getBoolean("active"))
                && !compact;
        picker.setVisibility(showTabs ? View.VISIBLE : View.GONE);
        if (!showTabs) return false;
        boolean rebuild = !Arrays.equals(ids,screenIds) || !Arrays.equals(names,screenNames);
        if (!rebuild && selectedId == displayId && pinned == fixed) return multiple;
        if (rebuild) {
            choices.removeAllViews();
            screenIds = ids.clone();
            screenNames = names == null ? null : names.clone();
        }
        selectedId = displayId;
        pinned = fixed;
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            boolean selected = id == selectedId;
            TextView chip;
            if (rebuild) {
                chip = new TextView(this);
                chip.setText(screenName(state,id,ui));
                chip.setTextSize(14);
                chip.setGravity(Gravity.CENTER);
                chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                chip.setMinWidth(dp(66));
                chip.setMaxWidth(dp(220));
                chip.setSingleLine(true);
                chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                chip.setPadding(dp(12),0,dp(12),0);
                chip.setFocusable(true);
                chip.setFilterTouchesWhenObscured(true);
                chip.setOnClickListener(v -> {
                    if (!local() || compact) return;
                    int next = id == selectedId && pinned ? -1 : id;
                    if (!ControlStore.select(this,next,epoch,previewGeneration))
                        Toast.makeText(this,ui.t("副屏状态已变化，请重新选择","副螢幕狀態已變更，請重新選擇",
                                "Display changed. Select it again."),Toast.LENGTH_SHORT).show();
                    update();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2,dp(48));
                if (i > 0) lp.leftMargin = dp(8);
                choices.addView(chip,lp);
            } else chip = (TextView)choices.getChildAt(i);
            chip.setSelected(selected);
            chip.setTextColor(selected ? paper : ink);
            chip.setContentDescription(chip.getText() + (selected && pinned
                    ? ui.t("，已固定，点按恢复跟随","，已固定，點按恢復跟隨",", pinned. Tap to follow the assistant.")
                    : ui.t("，点按固定预览与接管目标","，點按固定預覽與接管目標",", tap to pin for preview and takeover.")));
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(24));
            pill.setColor(selected ? ember : ui.field);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),pill,null));
            if (selected) picker.post(() -> {
                if (id != selectedId || chip.getParent() != choices) return;
                int x = chip.getLeft() - (picker.getWidth() - chip.getWidth()) / 2;
                if (ValueAnimator.areAnimatorsEnabled()) picker.smoothScrollTo(x,0);
                else picker.scrollTo(x,0);
            });
        }
        return multiple;
    }

    @Override public void onPictureInPictureModeChanged(boolean small,Configuration c) {
        super.onPictureInPictureModeChanged(small,c);
        layoutMode(small);
        if (small && live == null) finish();
    }

    private void measurePreview(int width,int height) {
        PreviewSize size = PreviewSize.fit(width,height);
        int w = View.MeasureSpec.makeMeasureSpec(size.width(), View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(size.height(), View.MeasureSpec.EXACTLY);
        live.measure(w,h);
        if (!compact) conversation.overlay().measure(w,h);
    }

    private void layoutMode(boolean small) {
        if (small) standby.stop();
        // The system may resize the decor before or after the PiP callback.
        // Never inherit the scroll offset, header padding or source crop in PiP.
        compact = small;
        scroll.setVisibility(small ? View.GONE : View.VISIBLE);
        if (!small) {
            int side = Math.max(dp(28),(getResources().getDisplayMetrics().widthPixels - dp(480))/2);
            column.setPadding(side,dp(16),side,dp(30));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,dp(244),1);
            lp.topMargin = dp(16);
            stage.setLayoutParams(lp);
            scroll.scrollTo(0,0);
            scroll.requestApplyInsets();
        }
        if (displayId > 0) attach(displayId);
        root.requestLayout();
    }

    private boolean canReview(PreviewSurface selected,long grant) {
        if (!local() || !started || compact || isInMultiWindowMode() || live != selected || displayId <= 0)
            return false;
        Bundle state = ControlStore.read(this);
        return state.getBoolean("active") && ControlState.AUTO.equals(state.getString("mode"))
                && !state.getBoolean("transferring") && state.getInt("displayId",-1)==displayId
                && state.getLong("epoch")==grant && state.getLong("previewGeneration")==previewGeneration;
    }

    private void attach(int next) {
        review.clear();
        if (live != null && live.getParent() instanceof ViewGroup parent) parent.removeView(live);
        stage.removeView(conversation.overlay());
        live = null;
        displayId = next;
        if (next > 0) {
            live = new PreviewSurface(this,next,previewGeneration,compact ? "pip" : "panel");
            (compact ? root : stage).addView(live,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
            if (!compact) stage.addView(conversation.overlay(),new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        }
        signal.setVisibility(next > 0 ? View.GONE : View.VISIBLE);
        modes.setVisibility(next > 0 ? View.VISIBLE : View.GONE);
        pip.setVisibility(getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                ? View.VISIBLE : View.GONE);
    }

    private void preview(int next, long generation) {
        if (next == displayId && generation == previewGeneration) return;
        if (generation != previewGeneration || displayId > 0 && next != displayId) conversation.unbind();
        previewGeneration = generation;
        attach(next);
        if (started && next <= 0 && compact) finish();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView line(LinearLayout parent, int size, int color, int gap) {
        TextView view = new TextView(this);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0,1.16f);
        view.setPadding(0,dp(gap),0,0);
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, boolean primary) {
        Button button = new Button(this);
        button.setFilterTouchesWhenObscured(true);
        button.setTextColor(primary ? paper : ink);
        button.setTextSize(16);
        button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        button.setAllCaps(false);
        button.setMinHeight(dp(54));
        button.setStateListAnimator(null);
        GradientDrawable shape = primary ? key : new GradientDrawable();
        shape.setColor(primary ? ember : ui.field);
        shape.setCornerRadius(dp(28));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),shape,null));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = dp(primary ? 26 : 6);
        parent.addView(button,layout);
        return button;
    }

    private void notifications() {
        if (!local()) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && (!getPreferences(0).getBoolean("asked",false)
                || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            getPreferences(0).edit().putBoolean("asked",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},1);
        } else {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        }
    }

    private boolean local() { return hasWindowFocus() && onPhone(); }

    private boolean onPhone() {
        KeyguardManager lock = getSystemService(KeyguardManager.class);
        Display display = action.getDisplay();
        return resumed && !obscured && display != null && display.getDisplayId() == Display.DEFAULT_DISPLAY
                && lock != null && !lock.isDeviceLocked() && !lock.isKeyguardLocked()
                && getSystemService(PowerManager.class).isInteractive();
    }

    private void act() {
        Bundle current = ControlStore.read(this);
        long elapsed = SystemClock.elapsedRealtime() - armedAt;
        if (local() && epoch == current.getLong("epoch") && manual == "manual".equals(current.getString("mode"))
                && !current.getBoolean("transferring")) {
            if (!manual) ControlStore.take(this,epoch,
                    current.getLong("previewGeneration") == previewGeneration ? displayId : -1);
            else if (armedAt == 0 || elapsed > 8000) armedAt = SystemClock.elapsedRealtime();
            else if (elapsed >= 700) {
                armedAt = 0;
                ControlStore.resume(this,epoch);
            }
        } else armedAt = 0;
        update();
    }

    private static void show(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void update() { update(false); }

    private void update(boolean sleepNow) {
        Bundle s = ControlStore.read(this);
        String mode = s.getString("mode","auto");
        manual = mode.equals("manual");
        boolean waiting = mode.equals("waiting"), active = s.getBoolean("active"), moving = s.getBoolean("transferring");
        boolean phone = onPhone();
        boolean enabled = phone && hasWindowFocus() && !moving;
        long elapsed = SystemClock.elapsedRealtime() - armedAt;
        if (!enabled || !manual || epoch != s.getLong("epoch") || elapsed > 8000) armedAt = 0;
        if (epoch != s.getLong("epoch")) review.clear();
        epoch = s.getLong("epoch");
        int id = s.getInt("displayId",-1);
        if (id <= 0 || getSystemService(android.hardware.display.DisplayManager.class).getDisplay(id) == null) id = -1;
        preview(!manual && active && started ? id : -1, s.getLong("previewGeneration"));
        boolean multiple = screens(s);
        boolean canTogglePreview = !compact && live != null && !moving;
        boolean previewVisible = live != null && (!previewCollapsed || compact);
        previewToggle.setVisibility(canTogglePreview ? View.VISIBLE : View.GONE);
        show(previewToggle,previewCollapsed ? ui.t("展开副屏","展開副螢幕","Show preview")
                : ui.t("收起副屏","收起副螢幕","Hide preview"));
        displayRail.setVisibility(canTogglePreview || picker.getVisibility() == View.VISIBLE
                ? View.VISIBLE : View.GONE);
        stage.setVisibility(live != null && previewCollapsed && !compact ? View.GONE : View.VISIBLE);
        conversation.update(displayId, !compact && previewVisible && !waiting && !moving);
        modes.setVisibility(previewVisible ? View.VISIBLE : View.GONE);
        boolean canCheck = previewVisible && !compact && !waiting && !moving && !isInMultiWindowMode();
        checkTitle.setVisibility(canCheck ? View.VISIBLE : View.GONE);
        if (!canCheck || !phone) review.clear();
        signal.state(manual,waiting);
        String heading = manual ? ui.t("你已接管","你已接管","You’re in control")
                : waiting ? ui.t("需要你接管","需要你接管","Your turn")
                : active ? ui.t("助手正在操作","助理正在操作","Assistant is working")
                : ui.t("等待任务","等待工作","Ready for a task");
        if (!heading.contentEquals(title.getText()) && ValueAnimator.areAnimatorsEnabled()) {
            title.animate().cancel();
            title.setAlpha(.45f);
            title.setTranslationY(dp(6));
            title.animate().alpha(1f).translationY(0).setDuration(260).start();
        }
        boolean resting = !active && !waiting && !manual;
        if (plugins != null) {
            plugins.setVisibility(!compact && (resting || manual && armedAt == 0 && !moving) ? View.VISIBLE : View.GONE);
        }
        transferRequest = TransferConsent.pending(this);
        boolean canTransfer = !compact && !moving && !isInMultiWindowMode() && armedAt == 0;
        transfer.setVisibility(canTransfer && transferRequest != null ? View.VISIBLE : View.GONE);
        if (transferRequest != null) show(transfer,ui.t("查看夺舍请求","查看奪舍請求","Review move request"));
        transferSettings.setVisibility(canTransfer ? View.VISIBLE : View.GONE);
        show(transferSettings,ui.t("夺舍 · ","奪舍 · ","App transfers · ")
                + TransferConsentActivity.label(ui,TransferConsent.mode(this)));
        pending = PhoneConsent.first();
        boolean available = standby.update(phone && started && "auto".equals(mode) && !moving
                && pending == null && transferRequest == null && !compact && !isInMultiWindowMode(),sleepNow);
        standbyNow.setVisibility(available ? View.VISIBLE : View.GONE);
        status.setVisibility(available ? View.GONE : View.VISIBLE);
        approval.setVisibility(pending != null && !compact && !moving ? View.VISIBLE : View.GONE);
        if (pending != null) show(approval, ui.t("审核本机授权","審核本機授權","Review access") + "  ·  " + pending.reference());
        show(title,heading);
        restingTitle.setVisibility(resting ? View.VISIBLE : View.GONE);
        show(restingTitle,heading);
        title.setVisibility(resting ? View.GONE : View.VISIBLE);
        hint.setGravity(Gravity.CENTER);
        key.setColor(resting || manual && armedAt == 0 ? ink : ember);
        show(status,manual ? ui.t("手动","手動","Manual") : waiting ? ui.t("待处理","待處理","Pending")
                : live != null ? ui.t("副屏","副螢幕","Live") : active ? ui.t("操作中","操作中","Active") : ui.t("就绪","就緒","Ready"));
        int urgent = ui.dark ? 0xffffcb86 : 0xff934209;
        light.setColor(waiting ? urgent : (active || manual) ? ember : ink);
        status.setTextColor(waiting ? urgent : muted);
        String rawOperation = s.getString("label","");
        boolean generic = "Android MCP · 执行操作".equals(rawOperation) || "执行操作".equals(rawOperation);
        String operation = generic && active ? "" : ui.operation(rawOperation);
        if (operation.isEmpty() && live != null && picker.getVisibility() != View.VISIBLE)
            operation = screenName(s,displayId,ui);
        show(label,operation);
        label.setVisibility(operation.isEmpty() ? View.GONE : View.VISIBLE);
        show(message,manual ? ui.detail(s.getString("detail","")) : waiting ? s.getString("message","") : "");
        message.setVisibility(message.length()==0 ? View.GONE : View.VISIBLE);
        show(hint,manual ? ui.t("交还后助手可继续操作，发布或发送仍需单独确认。","交還後助理可繼續操作，發佈或傳送仍需另外確認。",
                        "Hand back control to resume. Sending and publishing still need approval.")
                : multiple && displayId <= 0 ? ui.t("选择副屏以查看实况和接管","選擇副螢幕以查看實況和接管","Select a display to preview or take over.")
                : multiple ? (pinned ? ui.t("已固定 · %s  /  再点恢复跟随","已固定 · %s  /  再點恢復跟隨",
                        "%s pinned · Tap again to follow",screenName(s,displayId,ui))
                    : ui.t("跟随操作 · %s  /  点按固定","跟隨操作 · %s  /  點按固定","Following %s · Tap to pin",screenName(s,displayId,ui)))
                : live != null ? ui.t("标记仅供助手参考，不会点击画面","標記僅供助理參考，不會點按畫面","Markers never tap the app.")
                : active ? ui.t("接管后助手会暂停，直到你主动交还。","接管後助理會暫停，直到你主動交還。","Take over to pause until you hand back control.")
                    : ui.t("助手开始操作时，这里会显示实况","助理開始操作時，這裡會顯示實況","Live activity will appear here."));
        show(action,moving ? ui.t("正在转移应用…","正在轉移應用程式…","Moving app…")
                : resting ? ui.t("暂停自动操作","暫停自動操作","Pause automation")
                : !manual ? ui.t("立即接管","立即接管","Take over now")
                : armedAt > 0 ? ui.t("确认交还","確認交還","Confirm handback")
                : ui.t("交还给助手","交還給助理","Hand back control"));
        action.setEnabled(enabled && (armedAt == 0 || elapsed >= 700));
        action.setAlpha(action.isEnabled() ? 1f : .45f);
        cancel.setVisibility(armedAt > 0 ? View.VISIBLE : View.GONE);
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        standby.interact();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Activity.onUserInteraction does not cover continuous drags or the final release.
        if (event.getActionMasked() != MotionEvent.ACTION_DOWN) standby.interact();
        if ((event.getFlags() & (MotionEvent.FLAG_WINDOW_IS_OBSCURED | MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0) {
            obscured = true;
            review.clear();
            armedAt = 0;
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            update();
            return true;
        }
        if (obscured && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            obscured = false;
            update();
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (standby == null) return;
        if (!focus) armedAt = 0;
        if (focus) {
            standby.reload();
            boolean allowed = ControlNotice.available(this,false) && ControlNotice.available(this,true);
            permission.setText(ui.t("开启操作和接管通知","開啟操作和接管通知","Enable activity and takeover alerts"));
            permission.setVisibility(allowed ? View.GONE : View.VISIBLE);
        }
        update();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        main.removeCallbacks(refresh);
        refresh.run();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code,result,data);
        // The panel itself would otherwise remain in front of the just-approved task.
        // Never bring a named app forward: let Android restore whatever was behind this panel.
        if (code == REVIEW_TRANSFER && result == RESULT_OK && !isFinishing()
                && getDisplay() != null && getDisplay().getDisplayId() == android.view.Display.DEFAULT_DISPLAY
                && !isInMultiWindowMode() && !isInPictureInPictureMode()) {
            if (isTaskRoot()) moveTaskToBack(false);
            else finish();
        }
    }

    @Override protected void onStop() {
        started = false;
        main.removeCallbacks(refresh);
        conversation.update(-1,false);
        if (live != null) attach(-1);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        update();
    }

    @Override protected void onPause() {
        resumed = false;
        review.clear();
        armedAt = 0;
        standby.stop();
        super.onPause();
    }
}
