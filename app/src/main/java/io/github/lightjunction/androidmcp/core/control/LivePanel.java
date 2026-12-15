package io.github.lightjunction.androidmcp.core.control;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Local conversation for one preview. Annotation touches never reach the remote display. */
final class LivePanel extends LinearLayout {
    private final Ui ui;
    private final BooleanSupplier local;
    private final Marks overlay;
    private final ScrollView history;
    private final LinearLayout messages;
    private final EditText draft;
    private final Button mark, undo, clear;
    private Button send;
    private Runnable onToolsChanged;
    private final LinearLayout tools, compose;
    private String lastRole="";
    private long fetched;

    boolean hasMessages(){return latest>0;}
    boolean pending(){return "user".equals(lastRole)&&latest>fetched;}
    boolean receivedReply(){return "assistant".equals(lastRole);}
    long cursor(){return latest;}
    private int display = -1, boundDisplay = -1;
    private Draft pending;
    private String session = "";
    private long latest = -1;
    private boolean marking;
    private Runnable markStart;
    // Desk mode keeps the inline tools. On the phone the dock owns the toggle,
    // and the edit controls replace the display picker while placing points.
    void dockTools(LinearLayout parent, Runnable start, Runnable changed) {
        markStart = start;
        onToolsChanged = changed;
        removeView(tools);
        parent.addView(tools, -1, -2);
        tools.setVisibility(GONE);
        mark.setOnClickListener(null);
        mark.setClickable(false);
        mark.setFocusable(false);
        tools.setPadding(0,0,0,dp(4));
        mark.setMaxLines(1);
        mark.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mark.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    void showChat(boolean open) {
        int visibility=open ? VISIBLE : GONE;
        if (compose.getVisibility()==visibility) return;
        if (!open) {
            draft.clearFocus();
            requestFocus();
        }
        history.setVisibility(visibility);
        compose.setVisibility(visibility);
        setPadding(0,open ? dp(10) : 0,0,open ? dp(6) : 0);
        if (open) {
            PreviewMotion.reveal(compose);
            history.post(() -> history.scrollTo(0, messages.getHeight()));
        }
    }

    boolean isMarking() { return marking && getVisibility()==VISIBLE; }
    boolean hasPoints() { return points.length()>0; }

    void toggleMarking() {
        if (!ready()) return;
        marking = !marking;
        controls();
        if (marking && markStart!=null) {
            requestFocus();
            markStart.run();
        }
    }
    private JSONArray points = new JSONArray(), received = new JSONArray();

    LivePanel(Context context, BooleanSupplier local) {
        this(context,local,Ui.of(context));
    }

    LivePanel(Context context, BooleanSupplier local, Ui ui) {
        super(context);
        this.local = local;
        this.ui = ui;
        setOrientation(VERTICAL);
        setFocusableInTouchMode(true);
        setFilterTouchesWhenObscured(true);
        overlay = new Marks(context);
        history = new ScrollView(context) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(dp(126), MeasureSpec.AT_MOST));
            }
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && (canScrollVertically(-1) || canScrollVertically(1)))
                    getParent().requestDisallowInterceptTouchEvent(true);
                return super.dispatchTouchEvent(e);
            }
        };
        messages = new LinearLayout(context);
        messages.setOrientation(VERTICAL);
        messages.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        history.addView(messages, -1, -2);
        addView(history, -1, -2);

        tools = row();
        mark = button(tools, ui.t("标记", "標記", "Mark"), this::toggleMarking);
        mark.setLayoutParams(new LayoutParams(0,-2,1));
        mark.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        undo = button(tools, ui.t("撤销", "復原", "Undo"), () -> {
            if (ready() && points.length() > 0) points.remove(points.length() - 1);
            controls();
        });
        clear = button(tools, ui.t("清空", "清除", "Clear"), () -> {
            if (ready()) points = new JSONArray();
            controls();
        });
        compose = row();
        draft = new EditText(context) {
            @Override protected void onTextChanged(CharSequence text,int start,int before,int count) {
                super.onTextChanged(text,start,before,count);
                updateSend();
                // An IME can commit text without delivering any key events to the activity.
                if (hasFocus() && hasWindowFocus() && context instanceof android.app.Activity host)
                    host.onUserInteraction();
            }
        };
        draft.setHint(ui.t("告诉助手你的想法", "告訴助理你的想法", "Message the assistant"));
        draft.setHighlightColor(ui.ripple);
        draft.setTextColor(ui.ink);
        draft.setHintTextColor(ui.muted);
        draft.setTextSize(15);
        draft.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        draft.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        draft.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        draft.setSaveEnabled(false);
        draft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        draft.setMaxLines(3);
        draft.setMinHeight(dp(48));
        draft.setBackground(shape(ui.field));
        draft.setPadding(dp(16), dp(10), dp(16), dp(10));
        compose.addView(draft, new LayoutParams(0, -2, 1));
        String sendLabel = ui.t("发送", "傳送", "Send");
        send = button(compose, "", this::send);
        send.setContentDescription(sendLabel);
        send.setTooltipText(sendLabel);
        send.setLayoutParams(new LayoutParams(dp(48),dp(48)));
        send.setMinimumWidth(0);
        send.setMinWidth(0);
        PanelIcon arrow = new PanelIcon(ui.paper, PanelIcon.SEND);
        arrow.setBounds(0,0,dp(22),dp(22));
        send.setCompoundDrawablesRelative(arrow,null,null,null);
        send.setPadding(dp(13),0,dp(13),0);
        send.setCompoundDrawablePadding(0);
        send.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple), shape(ui.accent), null));
        ((LayoutParams) send.getLayoutParams()).leftMargin = dp(8);
        controls();
        hide();
    }

    View overlay() { return overlay; }

    /** Kept only across activity recreation. No views, activity references or saved-state bundles. */
    private record Draft(String session, int displayId, String text, int start, int end,
                         JSONArray markers, boolean marking) {
        @Override public String toString() { return "LivePanel.Draft"; }
    }

    Object retainDraft() {
        // onStop has already hidden the panel, but the draft still belongs to its last bound display.
        if (boundDisplay <= 0 || session.isEmpty()) return pending;
        if (draft.length() == 0 && points.length() == 0 && !marking) return null;
        JSONArray markers = new JSONArray();
        for (int i = 0; i < points.length(); i++) markers.put(points.opt(i));
        return new Draft(session, boundDisplay, draft.getText().toString(), draft.getSelectionStart(),
                draft.getSelectionEnd(), markers, marking);
    }

    void restoreDraft(Object snapshot) {
        pending = snapshot instanceof Draft value ? value : null;
    }

    /** Discard even hidden draft text before reusing this view for a different screen. */
    void unbind() {
        hide();
        // The new activity initially unbinds before the first real session can be checked.
        if (boundDisplay > 0) pending = null;
        boundDisplay = -1;
        session = "";
        latest = -1;
        lastRole="";
        fetched=0;
        received = null;
        draft.setText("");
        messages.removeAllViews();
        reset();
    }

    void update(int displayId, boolean enabled) {
        if (!enabled || displayId < 0) { hide(); return; }
        try {
            render(displayId, ControlStore.conversation(getContext(), displayId));
        } catch (JSONException | IllegalStateException e) { hide(); }
    }

    private void hide() {
        display = -1;
        setVisibility(GONE);
        overlay.setVisibility(GONE);
        tools.setVisibility(GONE);
        draft.clearFocus();
    }

    private boolean ready() {
        return display >= 0 && !session.isEmpty() && isShown() && local.getAsBoolean();
    }

    private void render(int id, JSONObject thread) throws JSONException {
        Draft saved = pending;
        pending = null;
        String key = thread.getString("session");
        if (key.isEmpty() || id != thread.getInt("displayId")) { hide(); return; }
        JSONArray items = thread.getJSONArray("messages");
        boolean changed = !session.equals(key) || boundDisplay != id;
        if (changed) {
            session = key;
            draft.setText("");
            draft.clearFocus();
            reset();
        }
        display = boundDisplay = id;
        if (saved != null && id == saved.displayId && key.equals(saved.session)) {
            draft.setText(saved.text);
            if (saved.start >= 0 && saved.end >= 0 && Math.max(saved.start, saved.end) <= draft.length())
                draft.setSelection(saved.start, saved.end);
            points = saved.markers;
            marking = saved.marking;
            controls();
        }
        setVisibility(VISIBLE);
        tools.setVisibility(id==0 || (markStart!=null && !marking) ? GONE : VISIBLE);
        overlay.setVisibility(id==0?GONE:VISIBLE);
        if(changed && markStart==null)draft.setHint(id==0?ui.t("给 Agent 留言","給 Agent 留言","Message the agent")
                :ui.t("给这块副屏留言","給這塊副螢幕留言","Message this display"));
        fetched=thread.optLong("fetched",0);
        JSONObject last = items.optJSONObject(items.length() - 1);
        long cursor = last == null ? 0 : last.getLong("id");
        if (!changed && latest == cursor) return;
        boolean arrived = !changed && cursor > latest;
        latest = cursor;
        lastRole=last==null?"":last.optString("role");
        received = last == null ? null : last.optJSONArray("markers");
        overlay.invalidate();
        boolean follow = changed || !history.canScrollVertically(1);
        messages.removeAllViews();
        for (int i = Math.max(0, items.length() - 24); i < items.length(); ++i) {
            JSONObject item = items.getJSONObject(i);
            boolean mine = "user".equals(item.getString("role"));
            JSONArray markers = item.optJSONArray("markers");
            String body = item.optString("text", "");
            if (markers != null && markers.length() > 0)
                body += (body.isEmpty() ? "" : "\n") + ui.t("◎  %d 个标记", "◎  %d 個標記",
                        markers.length() == 1 ? "◎  %d mark" : "◎  %d marks", markers.length());
            TextView bubble = new TextView(getContext());
            bubble.setText(body);
            bubble.setContentDescription(mine ? ui.t("你，%s", "你，%s", "You, %s", body)
                    : ui.t("助手，%s", "助理，%s", "Assistant, %s", body));
            bubble.setTextColor(ui.ink);
            bubble.setTextSize(14);
            bubble.setLineSpacing(0, 1.12f);
            bubble.setPadding(dp(13), dp(9), dp(13), dp(9));
            bubble.setBackground(shape(mine ? ui.matched : ui.field));
            LayoutParams params = new LayoutParams(-2, -2);
            params.gravity = mine ? Gravity.END : Gravity.START;
            params.setMargins(mine ? dp(28) : 0, 0, mine ? 0 : dp(28), dp(7));
            messages.addView(bubble, params);
            if (arrived && i == items.length()-1) PreviewMotion.reveal(bubble);
        }
        if (follow) history.post(() -> history.scrollTo(0, messages.getHeight()));
        if (arrived && onToolsChanged!=null) onToolsChanged.run();
    }

    private void send() {
        if (!ready()) return;
        String text = draft.getText().toString().trim();
        if (text.isEmpty() && points.length() == 0) {
            notifyUser(ui.t("请输入消息或在画面上标记", "請輸入訊息或在畫面上標記", "Enter a message or mark the preview."));
            return;
        }
        try {
            JSONObject result = ControlStore.speak(getContext(), display, session, text, points);
            draft.setText("");
            reset();
            render(display, result);
            history.post(() -> history.scrollTo(0, messages.getHeight()));
        } catch (JSONException | IllegalArgumentException | IllegalStateException e) {
            notifyUser(ui.t("未能发送，请确认实况仍在继续", "未能傳送，請確認實況仍在進行",
                    "Couldn’t send. Check that the preview is still live."));
        }
    }

    private void reset() {
        marking = false;
        points = new JSONArray();
        controls();
    }

    private void updateSend() {
        if (send == null) return;
        boolean enabled = hasPoints() || !draft.getText().toString().trim().isEmpty();
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .42f);
    }

    private void controls() {
        boolean any = points.length() > 0;
        String title = marking ? ui.t("完成标记", "完成標記", "Done") : ui.t("标记画面", "標記畫面", "Mark");
        if (markStart != null) {
            title=ui.t("轻点画面","輕點畫面","Tap preview");
            tools.setVisibility(isMarking() ? VISIBLE : GONE);
            draft.setHint(any ? ui.t("已标记 %d 处","已標記 %d 處","%d marked",points.length())
                    : ui.t("给这块副屏留言","給這塊副螢幕留言","Message this display"));
        }
        mark.setText(title + (any || marking ? "  " + points.length() + "/8" : ""));
        mark.setTextColor(marking ? ui.accent : ui.ink);
        mark.setSelected(marking);
        undo.setVisibility(any ? VISIBLE : GONE);
        clear.setVisibility(any ? VISIBLE : GONE);
        updateSend();
        if (onToolsChanged != null) onToolsChanged.run();
        overlay.invalidate();
    }

    private final class Marks extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private android.animation.ValueAnimator enter;
        private float progress = 1;

        private void place() {
            if (enter != null) enter.cancel();
            progress = 1;
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
            enter = android.animation.ValueAnimator.ofFloat(0,1);
            enter.setDuration(160);
            enter.setInterpolator(PreviewMotion.SETTLE);
            enter.addUpdateListener(a -> { progress = a.getAnimatedFraction(); invalidate(); });
            enter.start();
        }

        Marks(Context context) {
            super(context);
            setFilterTouchesWhenObscured(true);
            setContentDescription(ui.t("只读实况，开启标记后轻点画面", "唯讀實況，開啟標記後輕點畫面",
                    "Read-only preview. Choose Mark, then tap the preview."));
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(12));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (marking && ready() && getWidth() > 0 && getHeight() > 0) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP && e.getX() >= 0 && e.getX() <= getWidth()
                        && e.getY() >= 0 && e.getY() <= getHeight()) {
                    if (points.length() >= 8) {
                        notifyUser(ui.t("一次最多标记 8 处", "一次最多標記 8 處", "Up to 8 marks per message."));
                        return true;
                    }
                    try {
                        points.put(new JSONObject().put("x", e.getX()/getWidth()).put("y", e.getY()/getHeight()));
                        controls();
                        place();
                        performClick();
                    } catch (JSONException ignored) { /* No non-finite coordinates. */ }
                }
            }
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }

        @Override protected void onDraw(Canvas canvas) {
            JSONArray marks = points.length() > 0 || marking ? points : received;
            if (marks == null) return;
            float r = dp(10);
            for (int i = 0; i < Math.min(8, marks.length()); i++) {
                JSONObject point = marks.optJSONObject(i);
                if (point == null) continue;
                float x = (float) point.optDouble("x"), y = (float) point.optDouble("y");
                if (!(x >= 0 && y >= 0 && x <= 1 && y <= 1)) continue;
                x = Math.max(r, Math.min(getWidth() - r, x * getWidth()));
                y = Math.max(r, Math.min(getHeight() - r, y * getHeight()));
                canvas.save();
                if (marks == points && i == points.length()-1 && progress < 1) {
                    float scale=.55f + .45f * progress;
                    canvas.scale(scale,scale,x,y);
                }
                paint.setColor(ui.paper);
                canvas.drawCircle(x, y, r + dp(1), paint);
                paint.setColor(marks == points ? ui.accent : ui.ink);
                canvas.drawCircle(x, y, r, paint);
                paint.setColor(ui.paper);
                canvas.drawText(Integer.toString(i + 1), x, y - (paint.ascent() + paint.descent()) / 2, paint);
                canvas.restore();
            }
        }
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row, -1, -2);
        return row;
    }

    private Button button(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        button.setText(title);
        button.setTextColor(ui.muted);
        button.setTextSize(14);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setFilterTouchesWhenObscured(true);
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple), shape(0), null));
        button.setOnClickListener(v -> action.run());
        parent.addView(button, -2, -2);
        return button;
    }

    private GradientDrawable shape(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(18));
        return bg;
    }

    private void notifyUser(String text) { Toast.makeText(getContext(), text, Toast.LENGTH_SHORT).show(); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
