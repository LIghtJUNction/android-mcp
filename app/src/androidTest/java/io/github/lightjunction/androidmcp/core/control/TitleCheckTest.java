package io.github.lightjunction.androidmcp.core.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.TextView;
import io.github.lightjunction.androidmcp.core.Ui;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone Android test runner. Only uses a self-drawn texture inside the test activity. */
public final class TitleCheckTest extends Instrumentation {
    private static final String TITLE = "林晓阳";
    private final CountDownLatch resumed = new CountDownLatch(1);
    private ControlActivity activity;
    @Override public void callActivityOnResume(Activity target) {
        super.callActivityOnResume(target);
        if (target instanceof ControlActivity panel) {
            activity = panel;
            resumed.countDown();
        }
    }
    private PreviewSurface preview;
    private Surface producer;
    private int checks;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int code = Activity.RESULT_CANCELED;
        try {
            getTargetContext().startActivity(new Intent(getTargetContext(),ControlActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if (!resumed.await(12,TimeUnit.SECONDS)) throw new AssertionError("panel did not open");
            runOnMainSync(() -> {
                preview = new PreviewSurface(activity,91,3,"panel");
                activity.addContentView(preview,new FrameLayout.LayoutParams(340,680,Gravity.CENTER));
            });
            for (int i=0; i<40 && (!preview.isAvailable() || !activity.hasWindowFocus()); i++)
                SystemClock.sleep(100);
            runOnMainSync(() -> {
                if (preview.isAvailable()) producer = new Surface(preview.getSurfaceTexture());
            });
            if (producer == null || !activity.hasWindowFocus()) throw new AssertionError("no preview");
            for (String invalid : new String[]{"","林","林晓阳1","林晓阳（群聊）","一二三四五六七八九"}) {
                if (TitleShape.supports(invalid)) throw new AssertionError("accepted invalid name");
                checks++;
            }
            for (int size : new int[]{34,42,54,62}) {
                test(TITLE,size,false,0,true);
                test(TITLE,size,true,0,true);
                test("林晓杨",size,false,0,false);
                test("林小阳",size,true,0,false);
                test("林晓阳（群聊）",size,false,0,false);
                test("林晓",size,true,0,false);
            }
            test(TITLE,46,false,1,false);
            test(TITLE,46,true,2,false);
            test(TITLE,46,false,2,false);
            test(TITLE,46,false,3,false);
            test(TITLE,46,true,4,false);
            test("",46,true,0,false);
            test(TITLE,48,true,0,true);
            test("天空",44,false,0,true,"天空");
            test("春夏秋冬山河湖海",38,true,0,true,"春夏秋冬山河湖海");
            test(TITLE,48,true,0,true);
            checkDialog(false);
            checkDialog(true);
            runOnMainSync(() -> preview.setVisibility(View.INVISIBLE));
            if (copy() != null) throw new AssertionError("unavailable preview");
            checks++;
            result.putString("stream","Preview title tests passed: " + checks + "\n");
            code = Activity.RESULT_OK;
        } catch (Throwable failure) {
            result.putString("stream",android.util.Log.getStackTraceString(failure));
        } finally {
            if (producer != null) producer.release();
            if (activity != null) runOnMainSync(activity::finish);
            finish(code,result);
        }
    }

    private static EditText field(View v) {
        if (v instanceof EditText input) return input;
        if (v instanceof ViewGroup group) for (int i=0; i<group.getChildCount(); i++) {
            EditText input = field(group.getChildAt(i));
            if (input != null) return input;
        }
        return null;
    }

    private void checkDialog(boolean invalidate) throws Exception {
        AtomicReference<AlertDialog> dialog = new AtomicReference<>();
        AtomicReference<PreviewTitle> review = new AtomicReference<>();
        AtomicReference<TextView> result = new AtomicReference<>();
        runOnMainSync(() -> {
            result.set(new TextView(activity));
            review.set(new PreviewTitle(activity,Ui.of(activity),result.get()));
            dialog.set(review.get().ask(preview,activity::hasWindowFocus));
        });
        AlertDialog prompt = dialog.get();
        if (prompt == null) throw new AssertionError("missing review dialog");
        for (int i=0; i<40 && !prompt.getWindow().getDecorView().hasWindowFocus(); i++) SystemClock.sleep(80);
        runOnMainSync(() -> {
            field(prompt.getWindow().getDecorView()).setText(TITLE);
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            if (invalidate) review.get().clear();
        });
        SystemClock.sleep(1950);
        AtomicReference<String> output = new AtomicReference<>();
        runOnMainSync(() -> {
            output.set(result.get().getText().toString());
            review.get().clear();
        });
        if (invalidate ? !output.get().isEmpty() :
                !(output.get().contains("相似") || output.get().contains("similar")))
            throw new AssertionError("dialog result "+output.get());
        checks++;
    }

    private int[] copy() throws Exception {
        AtomicReference<int[]> answer = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(1);
        runOnMainSync(() -> preview.copyTitle(pixels -> {
            answer.set(pixels);
            ready.countDown();
        }));
        if (!ready.await(3,TimeUnit.SECONDS)) throw new AssertionError("copy timeout");
        return answer.get();
    }

    private void test(String shown,int size,boolean dark,int variant,boolean expected) throws Exception {
        test(shown,size,dark,variant,expected,TITLE);
    }

    private void test(String shown,int size,boolean dark,int variant,boolean expected,String name) throws Exception {
        Canvas canvas = producer.lockHardwareCanvas();
        try {
            if (canvas.getWidth() != 720 || canvas.getHeight() != 1440)
                throw new AssertionError("source size "+canvas.getWidth()+"x"+canvas.getHeight());
            canvas.drawColor(dark ? 0xff171717 : 0xfff2f2f2);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size);
            paint.setColor(variant == 2 ? (dark ? 0xff353535 : 0xffd4d4d4) : dark ? 0xffe2e2e2 : 0xff1b1b1b);
            canvas.drawText(shown,variant == 1 ? 263 : 360,variant == 4 ? 262 : 89,paint);
            if (variant == 3) canvas.drawText(shown,360,38,paint);
            canvas.drawText("‹",65,90,paint);
            canvas.drawText("…",655,90,paint);
        } finally { producer.unlockCanvasAndPost(canvas); }
        SystemClock.sleep(140);
        int[] data = copy();
        if (data == null) throw new AssertionError("copy failed at "+checks);
        var found = PreviewTitle.compare(data,name);
        if ((found == TitleShape.Result.SIMILAR) != expected)
            throw new AssertionError("fixture "+checks+" size="+size+" dark="+dark+" got="+found);
        checks++;
    }
}
