package io.github.lightjunction.androidmcp.core.control;

import android.app.AlertDialog;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import io.github.lightjunction.androidmcp.core.Ui;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** Local comparison only. Never produces text, coordinates or an operation ticket for a plugin. */
final class PreviewTitle {
    private final ControlActivity activity;
    private final Ui ui;
    private final TextView result;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int sequence;
    private AlertDialog dialog;

    PreviewTitle(ControlActivity activity, Ui ui, TextView result) {
        this.activity = activity;
        this.ui = ui;
        this.result = result;
        result.setVisibility(View.GONE);
        result.setGravity(Gravity.CENTER);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        result.setSaveEnabled(false);
    }

    void clear() {
        sequence++;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        main.removeCallbacksAndMessages(null);
        if (result.getVisibility() != View.GONE) {
            result.setText("");
            result.setVisibility(View.GONE);
        }
    }

    AlertDialog ask(PreviewSurface view, BooleanSupplier current) {
        if (dialog != null || !current.getAsBoolean()) return null;
        clear();
        int job = sequence;
        EditText name = new EditText(activity);
        name.setHint(ui.t("2 至 8 个汉字","2 至 8 個漢字","2–8 Chinese characters"));
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        name.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        name.setSaveEnabled(false);
        name.setFilterTouchesWhenObscured(true);
        int pad = Math.round(activity.getResources().getDisplayMetrics().density * 22);
        FrameLayout box = new FrameLayout(activity);
        box.setPadding(pad,0,pad,0);
        box.addView(name,-1,-2);
        AlertDialog prompt = new AlertDialog.Builder(activity,ui.dialogTheme())
                .setTitle(ui.t("核对标题","核對標題","Check title"))
                .setMessage(ui.t("只在本机比对副屏顶部居中的汉字。相似的标题不能证明对方身份。",
                        "只在本機比對副螢幕頂部置中的漢字。相似的標題不能證明對方身分。",
                        "Compare a centered Chinese title locally. A visual match cannot verify identity."))
                .setView(box).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(ui.t("核对一次","核對一次","Check once"),null).create();
        dialog = prompt;
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prompt.setOnDismissListener(d -> { if (dialog == prompt) dialog = null; });
        prompt.show();
        Button ok = prompt.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setFilterTouchesWhenObscured(true);
        ok.setOnClickListener(v -> {
            if (job != sequence || !prompt.getWindow().getDecorView().hasWindowFocus()) return;
            String target = name.getText().toString().trim();
            if (!TitleShape.supports(target)) {
                name.setError(name.getHint());
                return;
            }
            name.setText("");
            prompt.dismiss();
            main.postDelayed(() -> begin(job,view,current,target,8),180);
        });
        return prompt;
    }

    private void begin(int job, PreviewSurface view, BooleanSupplier current, String target, int attempts) {
        if (job != sequence) return;
        WindowInsets insets = view.getRootWindowInsets();
        if (!activity.hasWindowFocus() || insets == null || insets.isVisible(WindowInsets.Type.ime())) {
            if (attempts > 0) main.postDelayed(() -> begin(job,view,current,target,attempts-1),120);
            else if (current.getAsBoolean()) show(job,TitleShape.Result.UNCERTAIN);
            return;
        }
        if (!current.getAsBoolean()) return;
        view.copyTitle(first -> {
            if (job != sequence || !current.getAsBoolean()) return;
            if (first == null) { show(job,TitleShape.Result.UNCERTAIN); return; }
            TitleShape.Result verdict = compare(first,target);
            if (verdict != TitleShape.Result.SIMILAR) {
                show(job,verdict);
                return;
            }
            // Confirm the displayed band has not changed during layout or animation.
            main.postDelayed(() -> {
                if (job != sequence || !current.getAsBoolean()) return;
                view.copyTitle(second -> {
                    if (job != sequence || !current.getAsBoolean()) return;
                    show(job,Arrays.equals(first,second) ? verdict : TitleShape.Result.UNCERTAIN);
                });
            },180);
        });
    }

    static TitleShape.Result compare(int[] area, String target) {
        if (!TitleShape.supports(target)) return TitleShape.Result.UNCERTAIN;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setTextSize(56);
        paint.setColor(Color.BLACK);
        for (int i=0; i<target.length(); i++)
            if (!paint.hasGlyph(target.substring(i,i+1))) return TitleShape.Result.UNCERTAIN;
        int w = (int)Math.ceil(paint.measureText(target)) + 24;
        Bitmap sample = Bitmap.createBitmap(w,96,Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(sample);
            canvas.drawColor(Color.WHITE);
            canvas.drawText(target,12,68,paint);
            int[] ref = new int[w * 96];
            sample.getPixels(ref,0,w,0,0,w,96);
            return TitleShape.compare(area,PreviewSurface.BAND_WIDTH,PreviewSurface.BAND_HEIGHT,
                    ref,w,96,target.length());
        } finally { sample.recycle(); }
    }

    private void show(int job, TitleShape.Result match) {
        result.setText(switch (match) {
            case SIMILAR -> ui.t("刚才的标题外观相似，请核对身份","剛才的標題外觀相似，請核對身分",
                    "Title looks similar. Check identity separately.");
            case NO_MATCH -> ui.t("刚才的标题不匹配","剛才的標題不相符","Title did not match.");
            case UNCERTAIN -> ui.t("无法核对，请保持标题完整可见","無法核對，請保持標題完整可見",
                    "Inconclusive. Keep the entire title visible.");
        });
        result.setVisibility(View.VISIBLE);
        main.postDelayed(() -> { if (job == sequence) clear(); },6000);
    }
}
