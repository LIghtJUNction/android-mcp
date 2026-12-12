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
    private int display = -1, boundDisplay = -1;
    private Draft pending;
    private String session = "";
    private long latest = -1;
    private boolean marking;
    private JSONArray points = new JSONArray(), received = new JSONArray();

    LivePanel(Context context, BooleanSupplier local) {
        super(context);
        this.local = local;
        ui = Ui.of(context);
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

        LinearLayout tools = row();
        mark = button(tools, ui.t("标记", "標記", "Mark"), () -> {
            if (!ready()) return;
            marking = !marking;
            controls();
        });
        tools.addView(new Space(context), new LayoutParams(0, 1, 1));
        undo = button(tools, ui.t("撤销", "復原", "Undo"), () -> {
            if (ready() && points.length() > 0) points.remove(points.length() - 1);
            controls();
        });
        clear = button(tools, ui.t("清空", "清除", "Clear"), () -> {
            if (ready()) points = new JSONArray();
            controls();
        });
        LinearLayout compose = row();
        draft = new EditText(context);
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
        Button send = button(compose, ui.t("发送", "傳送", "Send"), this::send);
        send.setTextColor(ui.paper);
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
        received = null;
        draft.setText("");
        messages.removeAllViews();
        reset();
    }

    void update(int displayId, boolean enabled) {
        if (!enabled || displayId <= 0) { hide(); return; }
        try {
            render(displayId, ControlStore.conversation(getContext(), displayId));
        } catch (JSONException | IllegalStateException e) { hide(); }
    }

    private void hide() {
        display = -1;
        setVisibility(GONE);
        overlay.setVisibility(GONE);
        draft.clearFocus();
    }

    private boolean ready() {
        return display > 0 && !session.isEmpty() && isShown() && local.getAsBoolean();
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
        overlay.setVisibility(VISIBLE);
        JSONObject last = items.optJSONObject(items.length() - 1);
        long cursor = last == null ? 0 : last.getLong("id");
        if (!changed && latest == cursor) return;
        latest = cursor;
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
            params.setMargins(mine ? dp(28) : 0, dp(6), mine ? 0 : dp(28), 0);
            messages.addView(bubble, params);
        }
        if (follow) history.post(() -> history.scrollTo(0, messages.getHeight()));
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

    private void controls() {
        boolean any = points.length() > 0;
        String title = marking ? ui.t("完成标记", "完成標記", "Done") : ui.t("标记画面", "標記畫面", "Mark");
        mark.setText(title + (any ? "  " + points.length() + "/8" : ""));
        mark.setTextColor(marking ? ui.accent : ui.ink);
        mark.setSelected(marking);
        undo.setVisibility(any ? VISIBLE : GONE);
        clear.setVisibility(any ? VISIBLE : GONE);
        overlay.invalidate();
    }

    private final class Marks extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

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
                paint.setColor(ui.paper);
                canvas.drawCircle(x, y, r + dp(1), paint);
                paint.setColor(marks == points ? ui.accent : ui.ink);
                canvas.drawCircle(x, y, r, paint);
                paint.setColor(ui.paper);
                canvas.drawText(Integer.toString(i + 1), x, y - (paint.ascent() + paint.descent()) / 2, paint);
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
