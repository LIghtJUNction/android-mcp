package io.github.lightjunction.androidmcp.core.control;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;
import org.json.JSONArray;
import org.json.JSONObject;
import static android.view.ViewGroup.LayoutParams.*;
import static android.view.WindowManager.LayoutParams.*;

/** A locally confirmed, clearly attributed question. No WebView, links or remote default answer. */
final class GuidePrompt extends Dialog {
    interface Reply { void submit(String text, boolean[] checked); }

    private final Ui ui;
    private final LinearLayout body;
    private final Button submit;

    private int dp(int size) { return Math.round(size * getContext().getResources().getDisplayMetrics().density); }

    private static GradientDrawable rounded(Context c, int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(radius * c.getResources().getDisplayMetrics().density);
        return background;
    }

    private static TextView label(Context c, String title, int size, int color) {
        TextView view = new TextView(c);
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    static View notice(Context c, String message) {
        Ui ui = Ui.of(c);
        float d = c.getResources().getDisplayMetrics().density;
        TextView view = label(c,"Android MCP  ·  "+message,15,ui.paper);
        view.setBackground(rounded(c,ui.ink,18));
        view.setMaxWidth((int)(360*d));
        int gap = (int)(14*d);
        view.setPadding(gap,gap*2/3,gap,gap*2/3);
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return view;
    }

    private Button action(String title, boolean primary) {
        Button b = new Button(getContext());
        b.setText(title);
        b.setAllCaps(false);
        b.setTextColor(primary ? ui.paper : ui.accent);
        b.setBackground(rounded(getContext(),primary ? ui.accent : ui.paper,24));
        b.setMinHeight(dp(48));
        b.setPadding(dp(18),0,dp(18),0);
        b.setFilterTouchesWhenObscured(true);
        return b;
    }

    private void ready(boolean valid) {
        submit.setEnabled(valid);
        submit.setAlpha(valid ? 1f : .45f);
    }

    GuidePrompt(Context service, JSONObject args, Reply reply, Runnable cancel) {
        super(service,Ui.of(service).dialogTheme());
        Context c = getContext();
        ui = Ui.of(service);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setType(TYPE_ACCESSIBILITY_OVERLAY);
        window.addFlags(FLAG_SECURE | FLAG_DIM_BEHIND);
        window.setDimAmount(.30f);
        window.setTitle("Android MCP");
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setSoftInputMode(SOFT_INPUT_ADJUST_RESIZE | SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        setCanceledOnTouchOutside(false);
        setOnCancelListener(ignored -> cancel.run());

        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22),dp(20),dp(22),dp(16));
        panel.setBackground(rounded(c,ui.paper,26));
        panel.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        panel.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        JSONArray options = args.optJSONArray("options");
        boolean multi = args.optBoolean("multiple",false);
        String kind = options == null ? ui.t("文字回复","文字回覆","Reply")
                : multi ? ui.t("多选","多選","Select one or more") : ui.t("单选","單選","Select one");
        TextView source = label(c,"Android MCP   ·   "+kind,14,ui.accent);
        source.setTypeface(Typeface.DEFAULT_BOLD);
        source.setPadding(0,0,0,dp(12));
        panel.addView(source);

        ScrollView scroll = new ScrollView(c) {
            @Override protected void onMeasure(int w, int h) {
                int max = Math.min(dp(380),getResources().getDisplayMetrics().heightPixels / 2);
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) max = Math.min(max,MeasureSpec.getSize(h));
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST));
            }
        };
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView question = label(c,args.optString("question").trim(),20,ui.ink);
        question.setPadding(0,0,0,dp(12));
        body.addView(question);
        scroll.addView(body,MATCH_PARENT,WRAP_CONTENT);
        panel.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,1f));

        LinearLayout actions = new LinearLayout(c);
        actions.setGravity(Gravity.END);
        actions.setPadding(0,dp(14),0,0);
        Button dismiss = action(ui.t("取消","取消","Cancel"),false);
        dismiss.setOnClickListener(v -> cancel());
        actions.addView(dismiss);
        submit = action(ui.t("提交","提交","Send"),true);
        ready(false);
        actions.addView(submit);
        panel.addView(actions);
        if (options == null) textInput(reply);
        else choices(options,multi,reply);
        setContentView(panel);
        int width = service.getSystemService(WindowManager.class).getCurrentWindowMetrics().getBounds().width();
        window.setLayout(Math.min(dp(420),width-dp(32)),WRAP_CONTENT);
    }

    private void textInput(Reply reply) {
        EditText field = new EditText(getContext());
        field.setBackground(rounded(getContext(),ui.field,14));
        field.setPadding(dp(12),dp(12),dp(12),dp(12));
        field.setTextColor(ui.ink);
        field.setHintTextColor(ui.muted);
        field.setHint(ui.t("输入回复","輸入回覆","Your reply"));
        field.setTextSize(16);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setMaxLines(4);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(GuideTools.MAX_ANSWER)});
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(Editable s) { ready(!s.toString().isBlank()); }
        });
        body.addView(field,MATCH_PARENT,WRAP_CONTENT);
        TextView hint = label(getContext(),ui.t("回复会发给助手。请勿输入密码或验证码。",
                "回覆會傳給助理。請勿輸入密碼或驗證碼。",
                "Your reply goes to the assistant. Never share passwords or codes."),13,ui.muted);
        hint.setPadding(0,dp(10),0,0);
        body.addView(hint);
        submit.setOnClickListener(v -> reply.submit(field.getText().toString(),null));
    }

    private void choices(JSONArray options, boolean multi, Reply reply) {
        LinearLayout list = multi ? new LinearLayout(getContext()) : new RadioGroup(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        boolean[] checked = new boolean[options.length()];
        for (int i=0;i<checked.length;i++) {
            final int index = i;
            CompoundButton option = multi ? new CheckBox(getContext()) : new RadioButton(getContext());
            option.setId(View.generateViewId());
            option.setText(options.optString(i).trim());
            option.setTextSize(16);
            option.setTextColor(ui.ink);
            option.setButtonTintList(ColorStateList.valueOf(ui.accent));
            option.setMinHeight(dp(48));
            option.setPadding(dp(8),dp(6),0,dp(6));
            option.setFilterTouchesWhenObscured(true);
            option.setOnCheckedChangeListener((button,on) -> {
                checked[index] = on;
                int count = 0;
                for (boolean selected : checked) if (selected) count++;
                ready(multi ? count > 0 : count == 1);
            });
            list.addView(option,MATCH_PARENT,WRAP_CONTENT);
        }
        body.addView(list);
        submit.setOnClickListener(v -> reply.submit(null,checked));
    }
}
