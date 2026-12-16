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
            // A status refresh must never move a row underneath an in-flight tap.
            if (!touching) update();
            main.postDelayed(this,600);
        }
    };
    private Ui ui;
    private int ink, paper, muted, ember;
    private AppearanceSheet preferences;
    private ScreenStandby standby;
    private View standbyNow;
    private LinearLayout header, footer, modes, column, body, dock;
    private LinearLayout details, previewBar, actions, nav;
    private Button restorePreview, chat, annotate;
    private ImageButton togglePreview, expandPreview, windows;
    private TextView running, singleScreen;
    private boolean toolsOpen, hasPicker, chatOpen;
    private long readMessage;
    private TextView previewName;
    private int viewportHeight;
    private boolean fullscreen;
    private Runnable removeBackCallback;
    private LinearLayout overview;
    private boolean touching;
    private String obstruction;
    private boolean folded,blockedGesture;
    private boolean partialTouch;
    private long lastWarning;
    private int viewPadding(){return Math.max(dp(16),(getResources().getDisplayMetrics().widthPixels-dp(480))/2);}
    private FrameLayout stage, root;
    private boolean compact;
    private ScrollView scroll;
    private HorizontalScrollView picker;
    private DisplayStrip choices;
    private int[] screenIds;
    private String[] screenNames;
    private int selectedId = -1;
    private boolean pinned;
    private SignalView signal;
    private PreviewSurface live;
    private LivePanel conversation;
    private int displayId = -1;
    private long previewGeneration = -1;
    private final GradientDrawable key = new GradientDrawable();
    private TextView restingTitle;
    private TextView restingDetail;
    private boolean started;

    private Button pip, approval, checkTitle, transfer, transferSettings;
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
        paper = ui.dark ? 0xff07080a : 0xfffdfdfd;
        muted = ui.muted;
        ember = ui.accent;
        super.onCreate(saved);
        folded = saved != null && saved.getBoolean("previewCollapsed") && !isInPictureInPictureMode();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec,heightSpec);
                if (compact && live != null && live.getParent() == this)
                    measurePreview(getMeasuredWidth(),getMeasuredHeight());
            }
        };
        getWindow().setHideOverlayWindows(true);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(paper));
        getWindow().setStatusBarColor(paper);
        getWindow().setNavigationBarColor(paper);
        root.setBackgroundColor(paper);
        body = blockContainer();
        root.addView(body,-1,-1);
        scroll = new ScrollView(this) {
            @Override protected void onMeasure(int w,int h) {
                viewportHeight = MeasureSpec.getSize(h);
                super.onMeasure(w,h);
            }
        };
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(paper);
        body.setOnApplyWindowInsetsListener((view,insets) -> {
            if (isInPictureInPictureMode()) view.setPadding(0,0,0,0);
            else {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            }
            return insets;
        });
        scroll.setVerticalScrollBarEnabled(false);
        column = new LinearLayout(this) {
            @Override protected void onMeasure(int width,int height) {
                // The viewport depends on siblings. A chat reply changes the available
                // space without changing the stage's own width or UNSPECIFIED height spec.
                if (stage != null) stage.forceLayout();
                super.onMeasure(width,height);
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        header = block(body);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        dock=block(body);
        LinearLayout rail = new LinearLayout(this);
        rail.setGravity(Gravity.CENTER_VERTICAL);
        rail.setMinimumHeight(dp(48));
        header.addView(rail,-1,-2);
        LinearLayout identity=block(rail);
        identity.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        TextView brand=line(identity,18,ink,0);
        brand.setText("Android MCP");
        brand.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        brand.setLetterSpacing(-.025f);
        brand.setSingleLine();
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        brand.setAutoSizeTextTypeUniformWithConfiguration(12,18,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        brand.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        running=line(identity,12,muted,0);
        running.setSingleLine();
        running.setEllipsize(android.text.TextUtils.TruncateAt.END);
        running.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        running.setCompoundDrawablesRelative(icon(PanelIcon.LIVE,ui.dark?0xff75dfbe:0xff00775e,11),null,null,null);
        running.setCompoundDrawablePadding(dp(4));
        running.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        running.setVisibility(View.GONE);
        standbyNow = AppearanceSheet.standbyTrigger(this,ui);
        standbyNow.setOnClickListener(v -> { if (local()) update(true); });
        standbyNow.setVisibility(View.GONE);
        rail.addView(standbyNow,dp(48),dp(48));
        View appearance = AppearanceSheet.trigger(this,ui);
        appearance.setOnClickListener(v -> {
            if (!onPhone() || compact || isInPictureInPictureMode()) return;
            if (preferences != null && preferences.isShowing()) return;
            preferences = new AppearanceSheet(this,ui);
            preferences.show();
        });
        rail.addView(appearance,dp(48),dp(48));
        obstruction=ui.t("请收起遮挡的小窗，再确认操作","請收起遮擋的小窗，再確認操作","Close the floating window to confirm.");
        overview=blockContainer();
        overview.setGravity(Gravity.CENTER);
        overview.setPadding(0,0,0,dp(22));
        column.addView(overview,new LinearLayout.LayoutParams(-1,-2,1));
        signal=new SignalView(this);
        overview.addView(signal,new LinearLayout.LayoutParams(-1,dp(258)));
        restingTitle=line(overview,22,ink,12);
        restingTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        restingTitle.setLetterSpacing(.01f);
        restingTitle.setGravity(Gravity.CENTER);
        restingTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        restingDetail=line(overview,14,muted,6);
        restingDetail.setGravity(Gravity.CENTER);
        restingDetail.setText(ui.t("任务开始后，副屏实况会显示在这里","任務開始後，副螢幕實況會顯示在這裡","Live previews appear here when a task starts."));
        details=block(column);
        title = line(details,25,ink,12);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        label = line(details,14,muted,3);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        message = line(details,16,ink,6);
        transfer = button(details,false);
        transfer.setVisibility(View.GONE);
        transfer.setOnClickListener(v -> {
            if (!local() || compact || isInMultiWindowMode() || transferRequest == null
                    || transferRequest != TransferConsent.pending(this)) return;
            startActivityForResult(new Intent(this,TransferConsentActivity.class)
                    .putExtra("id",transferRequest.id()),REVIEW_TRANSFER);
        });
        previewBar = new LinearLayout(this);
        previewBar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        previewBar.setPadding(0,0,0,dp(4));
        details.addView(previewBar,-1,-2);
        picker = new HorizontalScrollView(this);
        picker.setHorizontalScrollBarEnabled(false);
        picker.setVisibility(View.GONE);
        choices = new DisplayStrip(this,ui.matched);
        picker.addView(choices,-2,-2);
        previewBar.addView(picker,new LinearLayout.LayoutParams(0,-2,1));
        singleScreen=line(previewBar,15,ink,0);
        singleScreen.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        singleScreen.setSingleLine();
        singleScreen.setEllipsize(android.text.TextUtils.TruncateAt.END);
        singleScreen.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        singleScreen.setCompoundDrawablesRelative(icon(7,ember,19),null,null,null);
        singleScreen.setCompoundDrawablePadding(dp(7));
        windows=iconButton(previewBar,PanelIcon.WINDOWS,ui.t("副屏工具","副螢幕工具","Preview tools"));
        windows.setOnClickListener(v -> {
            if (!local() || live==null || compact) return;
            if (chatOpen) setChat(false);
            else PreviewMotion.reframe(stage,live);
            toolsOpen=!toolsOpen;
            updateTools();
            if (toolsOpen) PreviewMotion.reveal(modes);
        });
        expandPreview=iconButton(previewBar,PanelIcon.EXPAND,ui.t("放大","放大","Expand"));
        expandPreview.setOnClickListener(v -> {
            if (!local() || live == null || compact) return;
            update();
            if (expandPreview.isShown()) fullscreen(true);
        });
        togglePreview=iconButton(previewBar,PanelIcon.FOLD,"");
        togglePreview.setOnClickListener(v->{
            if(!local()||compact)return;
            folded=!folded;
            update();
            if (folded) PreviewMotion.reveal(overview);
        });
        stage = new FrameLayout(this) {
            @Override protected void onMeasure(int w,int h) {
                int used = details.getVisibility() == GONE ? 0 : details.getMeasuredHeight();
                if (chatOpen && !fullscreen && conversation.getVisibility()==VISIBLE) {
                    conversation.measure(w,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                    used += conversation.getMeasuredHeight();
                }
                int height = (live==null ? PreviewSize.DEFAULT : live.source).stage(MeasureSpec.getSize(w),viewportHeight,
                        used,fullscreen ? 0 : dp(132));
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(height,MeasureSpec.EXACTLY));
                if (!compact && live != null && live.getParent() == this)
                    measurePreview(getMeasuredWidth(),getMeasuredHeight());
            }
        };
        stage.setVisibility(View.GONE);
        column.addView(stage,-1,-2);
        conversation = new LivePanel(this, this::local);
        conversation.dockTools(details, () -> {
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(scroll.getWindowToken(),0);
            setChat(false);
            scrollToPanel(0);
        }, this::syncDock);
        conversation.showChat(false);
        conversation.restoreDraft(getLastNonConfigurationInstance());
        column.addView(conversation,-1,-2);
        footer = block(column);
        modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        modes.setBackground(round(ui.field,18));
        details.addView(modes,-1,-2);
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
        review = new PreviewTitle(this,ui,line(details,14,ink,4));
        hint = line(footer,14,muted,5);
        dock.setGravity(Gravity.CENTER_HORIZONTAL);
        actions=new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        dock.addView(actions,-1,-2);
        previewName=line(actions,14,muted,0);
        previewName.setSingleLine();
        previewName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        previewName.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        restorePreview=previewControl(actions,ui.t("还原","還原","Exit"));
        restorePreview.setOnClickListener(v -> { if (local()) fullscreen(false); });
        nav=new LinearLayout(this);
        nav.setGravity(Gravity.CENTER);
        body.addView(nav,-1,-2);
        Button apps=destination(nav,ui.t("应用范围","應用範圍","Apps"),7);
        apps.setOnClickListener(v->{if(navigate())SecondaryApps.edit(this);});
        plugins=destination(nav,ui.t("插件管理","外掛管理","Plugins"),1);
        plugins.setOnClickListener(v->{if(navigate())startActivity(new Intent(this,io.github.lightjunction.androidmcp.core.PluginActivity.class));});
        transferSettings=destination(nav,ui.t("应用转移","應用轉移","App transfer"),5);
        annotate=sideAction();
        annotate.setOnClickListener(v -> {
            if (!local() || live==null || compact) return;
            conversation.toggleMarking();
            if (!conversation.isMarking() && conversation.hasPoints()) setChat(true);
        });
        action=button(actions,true);
        action.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        action.setMinimumWidth(dp(128));
        action.setMinHeight(dp(48));action.setMinimumHeight(dp(48));
        action.setPadding(dp(26),dp(10),dp(26),dp(10));
        action.setCompoundDrawablePadding(dp(8));
        action.setTextSize(16);
        action.setOnClickListener(v -> {
            if(!local()){
                // A visible pause button may stop automation, never resume it or move a task.
                if(partialTouch && !obscured && hasWindowFocus() && onPhone() && !manual && displayId<=0) {
                    ControlStore.take(this,epoch,-1);
                    update();
                } else warn();
                return;
            }
            act();
        });
        chat=sideAction();
        chat.setOnClickListener(v -> {
            if (!local() || live==null || compact || !conversation.isShown()) return;
            if (conversation.isMarking()) conversation.toggleMarking();
            setChat(!chatOpen);
        });
        cancel = button(dock,false);
        cancel.setMinHeight(dp(48));
        cancel.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        cancel.setPadding(dp(22),0,dp(22),0);
        cancel.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,24)));
        cancel.setText(ui.t("取消","取消","Cancel"));
        cancel.setOnClickListener(v -> { armedAt = 0; update(); });
        permission = button(footer,false);
        permission.setOnClickListener(v -> notifications());
        transferSettings.setOnClickListener(v -> {
            if (navigate() && !isInMultiWindowMode())
                startActivity(new Intent(this,TransferConsentActivity.class)
                        .setAction(TransferConsentActivity.SETTINGS));
        });
        approval = button(header,false);
        approval.setVisibility(View.GONE);
        approval.setOnClickListener(v -> {
            if (local() && !compact && !isInPictureInPictureMode()) PhoneConsent.review(this,pending);
        });

        standby = new ScreenStandby(this,root,body);
        setContentView(root);
        ControlNotice.render(this,ControlStore.read(this));
        layoutMode(isInPictureInPictureMode());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("previewCollapsed",folded);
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

    private PanelIcon icon(int shape,int color,int size) {
        PanelIcon icon=new PanelIcon(color,shape);
        icon.setBounds(0,0,dp(size),dp(size));
        return icon;
    }

    private ImageButton iconButton(LinearLayout parent,int shape,String label) {
        ImageButton b=new ImageButton(this);
        b.setStateListAnimator(null);
        b.setFilterTouchesWhenObscured(true);
        b.setContentDescription(label);
        b.setTooltipText(label);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setImageDrawable(icon(shape,ink,21));
        b.setPadding(dp(13),dp(13),dp(13),dp(13));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,24)));
        parent.addView(b,dp(48),dp(48));
        return b;
    }

    private Button sideAction() {
        Button b=button(actions,false);
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setMinHeight(dp(52));
        b.setMinimumHeight(dp(52));
        b.setCompoundDrawablePadding(dp(3));
        b.setPadding(0,dp(4),0,dp(4));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,22)));
        b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        b.setVisibility(View.GONE);
        return b;
    }

    private void sideState(Button b,String label,int glyph,boolean selected,boolean highlight) {
        int tag=glyph*2+(highlight?1:0);
        if (Integer.valueOf(tag).equals(b.getTag())) return;
        b.setTag(tag);
        b.setSelected(selected);
        show(b,label);
        b.setTextColor(highlight ? ember : muted);
        b.setCompoundDrawablesRelative(null,icon(glyph,highlight ? ember : ink,21),null,null);
    }

    private void scrollToPanel(int y) {
        if (ValueAnimator.areAnimatorsEnabled()) scroll.smoothScrollTo(0,y);
        else scroll.scrollTo(0,y);
    }

    private void setChat(boolean open) {
        if (chatOpen==open) return;
        PreviewMotion.reframe(stage,live);
        if (!open) getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(scroll.getWindowToken(),0);
        chatOpen=open;
        if (open) toolsOpen=false;
        conversation.showChat(open);
        scrollToPanel(0);
        syncDock();
    }

    private void syncChat() {
        if (chat.getVisibility()!=View.VISIBLE) return;
        if (chatOpen) readMessage=conversation.cursor();
        boolean reply=conversation.receivedReply() && conversation.cursor()>readMessage;
        String label=chatOpen ? ui.t("返回","返回","Back") : reply ? ui.t("新回复","新回覆","Reply")
                : ui.t("对话","對話","Chat");
        sideState(chat,label,chatOpen ? PanelIcon.RETURN : PanelIcon.CHAT,chatOpen,chatOpen||reply);
    }

    private void updateTools() {
        boolean show=toolsOpen && windows.getVisibility()==View.VISIBLE && !conversation.isMarking();
        modes.setVisibility(show ? View.VISIBLE : View.GONE);
        if (windows.isSelected()!=show) {
            windows.setSelected(show);
            windows.setImageTintList(ColorStateList.valueOf(show?ember:ink));
        }
    }

    private void syncDock() {
        boolean marking=conversation.isMarking();
        previewBar.setVisibility(hasPicker && !marking ? View.VISIBLE : View.GONE);
        if (marking) toolsOpen=false;
        if (chatOpen && (fullscreen || conversation.getVisibility()!=View.VISIBLE)) {
            chatOpen=false;
            conversation.showChat(false);
        }
        updateTools();
        int visibility=!fullscreen && conversation.getVisibility()==View.VISIBLE ? View.VISIBLE : View.GONE;
        annotate.setVisibility(visibility);
        chat.setVisibility(visibility);
        if (visibility==View.VISIBLE) {
            sideState(annotate,marking ? ui.t("完成","完成","Done") : ui.t("标记","標記","Mark"),
                    marking ? PanelIcon.DONE : PanelIcon.MARK,marking,marking||conversation.hasPoints());
            syncChat();
        }
    }

    private Button previewControl(LinearLayout row,String text) {
        Button b=button(row,false);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(ember);
        b.setMinHeight(dp(48));
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setPadding(dp(8),0,dp(8),0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,24)));
        b.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        return b;
    }

    private Button shortcut(String text,View.OnClickListener click) {
        Button item = button(modes,false);
        item.setText(text);
        item.setTextSize(14);
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,16)));
        item.setOnClickListener(click);
        item.setMinHeight(dp(48));
        item.setPadding(dp(6),dp(8),dp(6),dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,-2,1);
        lp.setMargins(dp(2),0,dp(2),0);
        item.setLayoutParams(lp);
        return item;
    }

    private void picture() {
        if (!local() || live == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return;
        try {
            if (enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(live.source.width(),live.source.height()))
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

    // Pinned preview and current operation may refer to different displays.
    static String operation(Bundle state,Ui ui) {
        String raw=state.getString("label","");
        if (state.getBoolean("active") && ("执行操作".equals(raw) || "Android MCP · 执行操作".equals(raw)))
            return "";
        String text=ui.operation(raw);
        int id=state.getInt("operationDisplayId",-1);
        int split=text.indexOf(" · ");
        if (id<=0 || split<0 || state.getIntArray("displayIds")==null) return text;
        String name=screenName(state,id,ui);
        String detail=text.substring(split+3);
        return name+" · "+(detail.equals(ui.t("执行操作","執行操作","Working"))
                ? ui.t("正在操作","正在操作","In progress") : detail);
    }

    private boolean screens(Bundle state) {
        int[] ids = state.getIntArray("displayIds");
        String[] names = state.getStringArray("displayLabels");
        boolean fixed = state.getBoolean("pinned");
        boolean multiple = ids != null && ids.length > 0 && (ids.length > 1 || live == null || fixed)
                && ControlState.AUTO.equals(state.getString("mode")) && state.getBoolean("active");
        picker.setVisibility(multiple && !compact ? View.VISIBLE : View.GONE);
        if (!multiple || compact) return false;
        int selectedDisplay=folded ? state.getInt("displayId",-1) : displayId;
        boolean rebuild = !Arrays.equals(ids,screenIds) || !Arrays.equals(names,screenNames);
        if (!rebuild && selectedId == selectedDisplay && pinned == fixed) return true;
        if (rebuild) {
            choices.select(null);
            choices.removeAllViews();
            screenIds = ids.clone();
            screenNames = names == null ? null : names.clone();
        }
        View target=null;
        selectedId = selectedDisplay;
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
                chip.setMinWidth(dp(60));
                chip.setMaxWidth(dp(128));
                chip.setSingleLine(true);
                chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                chip.setPadding(dp(12),0,dp(12),0);
                chip.setCompoundDrawablePadding(dp(5));
                chip.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,24)));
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
                if (i > 0) lp.leftMargin = dp(5);
                choices.addView(chip,lp);
            } else chip = (TextView)choices.getChildAt(i);
            chip.setSelected(selected);
            if (selected) target=chip;
            chip.setTextColor(selected ? ember : muted);
            chip.setCompoundDrawablesRelative(selected && pinned ? icon(PanelIcon.PIN,ember,16) : null,null,null,null);
            String raw=names!=null && i<names.length ? names[i] : null;
            String description=raw!=null && !raw.contentEquals(chip.getText()) ? chip.getText()+" · "+raw : chip.getText().toString();
            chip.setContentDescription(description + (selected && pinned
                    ? ui.t("，已固定，点按恢复跟随","，已固定，點按恢復跟隨",", pinned. Tap to follow the assistant.")
                    : ui.t("，点按固定预览与接管目标","，點按固定預覽與接管目標",", tap to pin for preview and takeover.")));
            chip.setTooltipText(chip.getContentDescription());
            if (selected) picker.post(() -> {
                if (id != selectedId || chip.getParent() != choices) return;
                int x = chip.getLeft() - (picker.getWidth() - chip.getWidth()) / 2;
                if (ValueAnimator.areAnimatorsEnabled()) picker.smoothScrollTo(x,0);
                else picker.scrollTo(x,0);
            });
        }
        choices.select(target);
        return true;
    }

    @Override public void onPictureInPictureModeChanged(boolean small,Configuration c) {
        super.onPictureInPictureModeChanged(small,c);
        layoutMode(small);
        if (small && live == null) finish();
    }

    private void measurePreview(int width,int height) {
        PreviewSize size = live.source.inside(width,height);
        int w = View.MeasureSpec.makeMeasureSpec(size.width(), View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(size.height(), View.MeasureSpec.EXACTLY);
        live.measure(w,h);
        if (!compact) conversation.overlay().measure(w,h);
    }

    @Override public void onBackPressed() {
        if (fullscreen) fullscreen(false);
        else super.onBackPressed();
    }

    // Reflow the same TextureView and annotation layer. Never restart the display,
    // change its input coordinates, or create a second reviewer on enlargement.
    private void fullscreen(boolean expanded) {
        if (expanded == fullscreen) return;
        if (started && !compact && !isInPictureInPictureMode()) PreviewMotion.reframe(stage,live);
        fullscreen=expanded;
        syncDock();
        header.setVisibility(expanded ? View.GONE : View.VISIBLE);
        if (expanded) {
            scroll.clearFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(scroll.getWindowToken(),0);
        }
        details.setVisibility(expanded ? View.GONE : View.VISIBLE);
        layoutPadding();
        if (expanded && Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback back=() -> fullscreen(false);
            var dispatcher=getOnBackInvokedDispatcher();
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,back);
            removeBackCallback=() -> dispatcher.unregisterOnBackInvokedCallback(back);
        } else if (removeBackCallback!=null) {
            removeBackCallback.run();
            removeBackCallback=null;
        }
        previewName.setVisibility(expanded ? View.VISIBLE : View.GONE);
        restorePreview.setVisibility(expanded ? View.VISIBLE : View.GONE);
        WindowInsetsController bars=getWindow().getInsetsController();
        if (bars!=null) {
            if (expanded) {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            } else {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_DEFAULT);
                bars.show(WindowInsets.Type.systemBars());
            }
        }
        scroll.scrollTo(0,0);
        body.requestApplyInsets();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (!compact) layoutPadding();
    }

    private void layoutPadding() {
        int side=viewPadding(), edge=fullscreen ? 0 : side, bottom=fullscreen ? dp(12) : side;
        column.setPadding(edge,0,edge,dp(6));
        header.setPadding(side,dp(4),side,dp(2));
        dock.setPadding(bottom,dp(6),bottom,fullscreen ? dp(6) : dp(8));
        int pad=nav.getParent()==body ? side : 0;
        nav.setPadding(pad,nav.getParent()==body ? dp(17) : dp(12),pad,dp(14));
    }

    private void layoutMode(boolean small) {
        if (small) {
            fullscreen(false);
            standby.stop();
        }
        // The system may resize the decor before or after the PiP callback.
        // Never inherit the scroll offset, header padding or source crop in PiP.
        compact = small;
        body.setVisibility(small ? View.GONE : View.VISIBLE);
        if (!small) {
            layoutPadding();
            restorePreview.setVisibility(View.GONE);
            previewName.setVisibility(View.GONE);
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
        PreviewMotion.reset(stage);
        stage.removeView(conversation.overlay());
        live = null;
        displayId = next;
        if (next > 0) {
            live = new PreviewSurface(this,next,previewGeneration,compact ? "pip" : "panel");
            (compact ? root : stage).addView(live,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
            if (!compact) stage.addView(conversation.overlay(),new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        }
        overview.setVisibility(next > 0 ? View.GONE : View.VISIBLE);
        toolsOpen=false;
        pip.setVisibility(getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                ? View.VISIBLE : View.GONE);
    }

    private void preview(int next, long generation) {
        if (next == displayId && generation == previewGeneration) return;
        if (generation != previewGeneration || displayId > 0 && next != displayId) conversation.unbind();
        previewGeneration = generation;
        readMessage=0;
        attach(next);
        if (next>0 && !compact) {
            stage.setVisibility(View.VISIBLE);
            scroll.scrollTo(0,0);
            PreviewMotion.reveal(stage);
        }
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

    private LinearLayout blockContainer(){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private GradientDrawable round(int color,int radius){
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    private boolean navigate(){
        if(!onPhone()||compact||isInPictureInPictureMode())return false;
        // Leaving the panel disarms a pending handback. Browsing never grants control.
        armedAt=0;
        return true;
    }
    private Button destination(LinearLayout parent,String text,int shape) {
        Button b=button(parent,false);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(muted);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(68));b.setMinimumHeight(dp(68));
        b.setPadding(dp(2),dp(10),dp(2),dp(8));
        b.setCompoundDrawablePadding(dp(7));
        PanelIcon icon=new PanelIcon(ink,shape);
        icon.setBounds(0,0,dp(23),dp(23));
        b.setCompoundDrawablesRelative(null,icon,null,null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),null,round(ink,18)));
        b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        return b;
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
        shape.setCornerRadius(dp(primary ? 26 : 16));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),shape,null));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = dp(primary ? 2 : 6);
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

    private boolean local() { return hasWindowFocus() && !partialTouch && onPhone(); }
    private void warn(){
        long now=SystemClock.uptimeMillis();
        if(now-lastWarning>1800){
            lastWarning=now;
            Toast.makeText(this,obstruction,Toast.LENGTH_SHORT).show();
        }
    }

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
                    current.getLong("previewGeneration") == previewGeneration ? current.getInt("displayId",-1) : -1);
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
        boolean enabled = phone && hasWindowFocus() && !moving && !partialTouch;
        long elapsed = SystemClock.elapsedRealtime() - armedAt;
        if (!enabled || !manual || epoch != s.getLong("epoch") || elapsed > 8000) armedAt = 0;
        if (epoch != s.getLong("epoch")) review.clear();
        epoch = s.getLong("epoch");
        int id = s.getInt("displayId",-1);
        if (id <= 0 || getSystemService(android.hardware.display.DisplayManager.class).getDisplay(id) == null) id = -1;
        boolean canView=!manual&&active&&started&&id>0&&!compact;
        if(!active||manual)folded=false;
        boolean collapsed=folded && canView;
        if (collapsed != (column.indexOfChild(details)<column.indexOfChild(overview))) {
            column.removeView(details);
            column.addView(details,collapsed ? 0 : 1);
            scroll.scrollTo(0,0);
        }
        togglePreview.setVisibility(canView?View.VISIBLE:View.GONE);
        if (folded!=togglePreview.isSelected()) {
            togglePreview.setSelected(folded);
            togglePreview.animate().cancel();
            float angle=folded ? 180 : 0;
            if (ValueAnimator.areAnimatorsEnabled())
                togglePreview.animate().rotation(angle).setDuration(160).setInterpolator(PreviewMotion.SETTLE).start();
            else togglePreview.setRotation(angle);
        }
        togglePreview.setContentDescription(folded?ui.t("展开副屏","展開副螢幕","Show preview")
                :ui.t("收起副屏","收起副螢幕","Hide preview"));
        togglePreview.setTooltipText(togglePreview.getContentDescription());
        preview(!manual && active && started && !folded ? id : -1, s.getLong("previewGeneration"));
        boolean multiple = screens(s);
        conversation.update(displayId, !compact && live != null && !waiting && !moving);
        hasPicker=canView || multiple;
        singleScreen.setVisibility(canView && !multiple ? View.VISIBLE : View.GONE);
        if (canView && !multiple) show(singleScreen,screenName(s,id,ui));
        windows.setVisibility(live!=null && !compact ? View.VISIBLE : View.GONE);
        syncDock();
        // The takeover stays anchored. Navigation follows the tools below the live frame.
        LinearLayout navParent=live!=null && !compact ? column : body;
        if (nav.getParent()!=navParent) {
            ((ViewGroup)nav.getParent()).removeView(nav);
            navParent.addView(nav,-1,-2);
            layoutPadding();
            scroll.scrollTo(0,0);
        }
        boolean canCheck = live != null && !compact && !waiting && !moving && !isInMultiWindowMode();
        checkTitle.setVisibility(canCheck ? View.VISIBLE : View.GONE);
        if (!canCheck || !phone) review.clear();
        stage.setVisibility(live==null ? View.GONE : View.VISIBLE);
        overview.setVisibility(live==null&&!compact ? View.VISIBLE : View.GONE);
        signal.state(manual,waiting);
        String heading = manual ? ui.t("你已接管","你已接管","You’re in control")
                : waiting ? ui.t("需要你接管","需要你接管","Your turn")
                : active ? ui.t("正在操作","正在操作","In progress")
                : ui.t("等待任务","等待工作","Ready for a task");
        if (!heading.contentEquals(title.getText()) && ValueAnimator.areAnimatorsEnabled()) {
            title.animate().cancel();
            title.setAlpha(.45f);
            title.setTranslationY(dp(6));
            title.animate().alpha(1f).translationY(0).setDuration(260).start();
        }
        boolean resting = !active && !waiting && !manual;
        restingDetail.setVisibility(resting ? View.VISIBLE : View.GONE);
        if(overview.getVisibility()==View.VISIBLE) {
            int height=getResources().getDisplayMetrics().heightPixels;
            int target=resting?Math.min(dp(275),Math.max(dp(138),height*33/100)):Math.min(dp(164),height/4);
            ViewGroup.LayoutParams size=signal.getLayoutParams();
            if(size.height!=target){size.height=target;signal.setLayoutParams(size);}
        }
        plugins.setEnabled(phone&&!compact);
        transferRequest = TransferConsent.pending(this);
        boolean canTransfer = !compact && !moving && !isInMultiWindowMode() && armedAt == 0;
        transfer.setVisibility(canTransfer && transferRequest != null ? View.VISIBLE : View.GONE);
        if (transferRequest != null) show(transfer,ui.t("查看夺舍请求","查看奪舍請求","Review move request"));
        transferSettings.setVisibility(!compact&&!isInMultiWindowMode() ? View.VISIBLE : View.GONE);
        transferSettings.setContentDescription(ui.t("应用转移 · ","應用轉移 · ","App transfers · ")
                + TransferConsentActivity.label(ui,TransferConsent.mode(this)));
        pending = PhoneConsent.first();
        boolean available = standby.update(phone && started && "auto".equals(mode) && !moving
                && pending == null && transferRequest == null && !compact && !isInMultiWindowMode(),sleepNow);
        standbyNow.setVisibility(available ? View.VISIBLE : View.GONE);
        approval.setVisibility(pending != null && !compact && !moving ? View.VISIBLE : View.GONE);
        if (pending != null) show(approval, ui.t("审核本机授权","審核本機授權","Review access") + "  ·  " + pending.reference());
        show(title,heading);
        show(restingTitle,manual ? ui.t("已暂停","已暫停","Paused")
                : folded && canView && !waiting ? ui.t("副屏已收起","副螢幕已收起","Preview hidden") : heading);
        title.setVisibility(live!=null && waiting ? View.VISIBLE : View.GONE);
        boolean expandable=canView && live!=null && !waiting && !moving
                && pending==null && transferRequest==null;
        if (!expandable) fullscreen(false);
        expandPreview.setVisibility(expandable ? View.VISIBLE : View.GONE);
        if (expandable) show(previewName,screenName(s,displayId,ui));
        hint.setVisibility(resting || live!=null || (folded && canView && !waiting) ? View.GONE : View.VISIBLE);
        hint.setGravity(Gravity.CENTER);
        // Only the idle control belongs to the centre. During a task, keep takeover in reach.
        LinearLayout parent=resting ? overview : actions;
        if(action.getParent()!=parent){
            ((ViewGroup)action.getParent()).removeView(action);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
            lp.topMargin=resting ? dp(24) : 0;
            if (resting) parent.addView(action,lp);
            else parent.addView(action,parent.indexOfChild(chat),lp);
        }
        dock.setVisibility(resting?View.GONE:View.VISIBLE);
        int icon=manual?10:9;
        boolean viewing=live!=null && !compact && !fullscreen && !waiting && !moving;
        int style=resting ? 1 : viewing ? 2 : icon;
        if(!Integer.valueOf(style).equals(action.getTag())){
            int color=resting ? ink : paper;
            key.setColor(resting ? 0x00000000 : viewing ? ember : ink);
            action.setPadding(dp(viewing?18:24),dp(10),dp(viewing?18:24),dp(10));
            key.setStroke(resting?Math.max(1,dp(1)):0,ui.dark?0xff3a3b3f:0xffd8dade);
            action.setTextColor(color);
            action.setTextSize(resting?15:16);
            PanelIcon mark=new PanelIcon(color,icon);
            mark.setBounds(0,0,dp(16),dp(16));
            action.setCompoundDrawablesRelative(mark,null,null,null);
            action.setTag(style);
        }
        String operation = operation(s,ui);
        boolean status=viewing || (folded && canView && !waiting && !moving);
        running.setVisibility(status ? View.VISIBLE : View.GONE);
        if (status) {
            int split=operation.indexOf(" · ");
            String detail=s.getInt("operationDisplayId",-1)==displayId && split>0
                    ? operation.substring(split+3) : operation;
            show(running,detail.isEmpty() ? heading : detail);
            running.setTooltipText(operation);
        }
        show(label,operation);
        label.setVisibility(status || label.length()==0 ? View.GONE : View.VISIBLE);
        show(message,manual ? ui.detail(s.getString("detail","")) : waiting ? s.getString("message","") : "");
        message.setVisibility(message.length()==0 ? View.GONE : View.VISIBLE);
        show(hint,manual ? ui.t("交还后助手可继续操作，发布或发送仍需单独确认。","交還後助理可繼續操作，發佈或傳送仍需另外確認。",
                        "Hand back control to resume. Sending and publishing still need approval.")
                : multiple && displayId <= 0 ? ui.t("选择副屏以查看实况和接管","選擇副螢幕以查看實況和接管","Select a display to preview or take over.")
                : active ? ui.t("接管后助手会暂停，直到你主动交还。","接管後助理會暫停，直到你主動交還。","Take over to pause until you hand back control.")
                    : ui.t("任务开始后，副屏会显示在这里","工作開始後，副螢幕會顯示在這裡","Your next task will appear here."));
        show(action,moving ? ui.t("正在转移应用…","正在轉移應用程式…","Moving app…")
                : resting ? ui.t("暂停","暫停","Pause")
                : !manual ? ui.t("立即接管","立即接管","Take over now")
                : armedAt > 0 ? ui.t("确认交还","確認交還","Confirm handback")
                : ui.t("交还给助手","交還給助理","Hand back control"));
        action.setEnabled(phone && !moving && (armedAt == 0 || elapsed >= 700));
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
        boolean down=event.getActionMasked()==MotionEvent.ACTION_DOWN;
        int flags=event.getFlags();
        if(down){
            touching=true;
            blockedGesture=false;
            partialTouch=false;
            if(obscured || !plugins.isEnabled()){obscured=false;update();}
        }
        if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL)
            touching=false;
        if((flags & MotionEvent.FLAG_WINDOW_IS_OBSCURED)!=0) {
            if(!blockedGesture){
                blockedGesture=true;obscured=true;review.clear();armedAt=0;
                MotionEvent cancel=MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);cancel.recycle();
                warn();update();
            }
            return true;
        }
        if(blockedGesture)return true;
        // Allow scrolling and navigation on visible points. Never commit a privileged
        // gesture if another window covered any part of the panel during this touch.
        if((flags&MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)!=0){
            partialTouch=true;armedAt=0;review.clear();
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (standby == null) return;
        if (!focus) {armedAt = 0;touching=false;}
        if (focus) {
            obscured=false;partialTouch=false;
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
        fullscreen(false);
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
        touching=false;
        review.clear();
        armedAt = 0;
        standby.stop();
        super.onPause();
    }
}
