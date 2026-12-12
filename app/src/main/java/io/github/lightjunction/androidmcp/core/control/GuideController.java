package io.github.lightjunction.androidmcp.core.control;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.*;
import android.view.*;
import io.github.lightjunction.androidmcp.core.DeviceState;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;
import static android.view.WindowManager.LayoutParams.*;

/** All window operations and reply transitions are serialized on the APK main thread. */
public final class GuideController {
    private static volatile GuideController current;
    private final AccessibilityService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager windows;
    private final GuideSession session = new GuideSession(SystemClock::elapsedRealtime);
    private final GuideZoom zoom;
    private GuideCanvas canvas;
    private View banner;
    private long bannerUntil;
    private GuidePrompt prompt;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { reset(); }
    };

    private GuideController(AccessibilityService service) {
        this.service = service;
        windows = service.getSystemService(WindowManager.class);
        zoom = new GuideZoom(service);
        service.registerReceiver(screenOff,new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    public static void attach(AccessibilityService service) {
        if (current != null) disconnect(current.service);
        current = new GuideController(service);
    }

    public static void interrupt(AccessibilityService service) {
        if (current != null && current.service == service) current.reset();
    }

    public static void disconnect(AccessibilityService service) {
        GuideController guide = current;
        if (guide == null || guide.service != service) return;
        current = null;
        guide.reset();
        service.unregisterReceiver(guide.screenOff);
    }

    static void changed(ControlState state) {
        GuideController guide = current;
        if (guide == null) return;
        String owner = state.owner;
        long epoch = state.epoch;
        boolean paused = !ControlState.AUTO.equals(state.mode);
        guide.main.post(() -> {
            if (guide == current && (paused || !guide.session.belongs(owner,epoch))) guide.reset();
        });
    }

    static JSONObject dispatch(JSONObject request) throws JSONException {
        try {
            String name = request.getString("name");
            JSONObject args = request.getJSONObject("args");
            GuideTools.validate(name,args);
            GuideController guide = current;
            if (guide == null) {
                if ("status".equals(name)) return new JSONObject().put("connected",false).put("ready",false);
                throw new IllegalStateException("请先在手机上开启 Android MCP 无障碍服务");
            }
            long deadline = SystemClock.elapsedRealtime()+3000;
            FutureTask<JSONObject> task = new FutureTask<>(() -> {
                if (current != guide || SystemClock.elapsedRealtime() >= deadline)
                    throw new IllegalStateException("引导请求超时或服务已断开");
                try {
                    return guide.run(name,args,request.getString("owner"),request.getLong("epoch"));
                } catch (IllegalArgumentException | IllegalStateException error) {
                    return new JSONObject().put("guideError",error.getMessage() == null ? "引导未完成" : error.getMessage());
                } finally { guide.schedule(); }
            });
            if (Looper.myLooper() == guide.main.getLooper()) task.run();
            else guide.main.post(task);
            try { return task.get(3,TimeUnit.SECONDS); }
            finally { task.cancel(false); }
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new JSONObject().put("guideError",failure.getMessage());
        } catch (Exception failure) {
            return new JSONObject().put("guideError","无法确认引导结果，请核对手机上的显示");
        }
    }

    private void check(String owner, long epoch, int ttl) {
        if (current != this || !DeviceState.interactive(service)
                || !service.getSystemService(UserManager.class).isUserForeground())
            throw new IllegalStateException("请先切换到当前用户并解锁手机");
        if (!ControlNotice.available(service,false)) throw new IllegalStateException("请允许 Android MCP 操作通知");
        ControlStore.checkGuide(service,owner,epoch,ttl);
    }

    private JSONObject run(String name, JSONObject args, String owner, long epoch) throws JSONException {
        Rect bounds = windows.getCurrentWindowMetrics().getBounds();
        if ("status".equals(name)) {
            prune();
            boolean ready = true;
            try { check(owner,epoch,0); } catch (IllegalStateException denied) { ready = false; }
            return new JSONObject().put("connected",true).put("ready",ready)
                    .put("displayId",0).put("width",bounds.width()).put("height",bounds.height())
                    .put("waiting",session.belongs(owner,epoch) && session.waiting())
                    .put("zoomed",zoom.active());
        }
        check(owner,epoch,0);
        prune();
        if (name.equals("result") || name.equals("cancel") || name.equals("clear")) {
            if (name.equals("clear") && session.owner() == null) return cleared();
            if (!session.belongs(owner,epoch)) throw new IllegalStateException("引导会话已结束或控制端不匹配");
            if (name.equals("clear")) return cleared();
            JSONObject result = session.status(args.getString("id"),name.equals("cancel"));
            dismissFinished();
            return result;
        }
        if (session.waiting()) throw new IllegalStateException("已有待答问题，请等待用户回答或先撤回");
        if (zoom.active() && !name.equals("notify"))
            throw new IllegalStateException("请先结束临时放大，再绘图或提问");
        boolean question = GuideTools.question(name);
        int ttl = question ? args.optInt("timeoutMs",GuideTools.QUESTION_MS)
                : args.optInt("durationMs",GuideTools.VISUAL_MS);
        // Finished answers cannot hold the next controller hostage.
        if (!visible() && !session.belongs(owner,epoch)) session.reset();
        session.bind(owner,epoch);
        session.reserve();
        check(owner,epoch,ttl);
        long until = SystemClock.elapsedRealtime()+ttl;
        switch (name) {
            case "ask","choose" -> {
                JSONObject pending = session.start(args);
                String id = pending.getString("id");
                try {
                    prompt = new GuidePrompt(service,args,
                            (text,selected) -> finish(id,text,selected,false),
                            () -> finish(id,null,null,true));
                    prompt.show();
                } catch (RuntimeException failed) {
                    session.status(id,true);
                    dismissFinished();
                    throw new IllegalStateException("无法在主屏显示问题，请检查无障碍服务",failed);
                }
                return pending;
            }
            case "zoom" -> {
                zoom.start(bounds,args,until);
                removeCanvas();
            }
            case "notify" -> {
                removeBanner();
                View next = GuidePrompt.notice(service,args.getString("message").trim());
                WindowManager.LayoutParams params = overlay(WRAP_CONTENT);
                params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                params.setFitInsetsTypes(0);
                int top = windows.getCurrentWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                params.y = top + Math.round(12 * service.getResources().getDisplayMetrics().density);
                params.flags |= FLAG_SECURE;
                windows.addView(next,params);
                banner = next;
                bannerUntil = until;
            }
            case "draw","spotlight","arrow" -> {
                if (canvas == null) {
                    GuideCanvas next = new GuideCanvas(service);
                    WindowManager.LayoutParams params = overlay(MATCH_PARENT);
                    params.flags |= FLAG_LAYOUT_IN_SCREEN;
                    params.setFitInsetsTypes(0);
                    params.layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                    windows.addView(next,params);
                    canvas = next;
                }
                canvas.add(name,args,until);
            }
            default -> throw new IllegalArgumentException("未知引导操作");
        }
        return new JSONObject().put("status","shown").put("displayId",0).put("durationMs",ttl);
    }

    private static WindowManager.LayoutParams overlay(int size) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(size,size,TYPE_ACCESSIBILITY_OVERLAY,
                FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT);
        params.setTitle("Android MCP");
        return params;
    }

    private void finish(String id, String text, boolean[] selected, boolean cancel) {
        try {
            if (session.owner() == null) return;
            check(session.owner(),session.epoch(),0);
            if (cancel) session.status(id,true);
            else session.answer(id,text,selected);
            dismissFinished();
            schedule();
        } catch (Exception revoked) { reset(); }
    }

    private void dismissFinished() {
        if (prompt == null || session.waiting()) return;
        prompt.dismiss();
        prompt = null;
    }

    private void remove(View view) {
        if (view == null) return;
        // The view can still be waiting for its first traversal after addView.
        try { windows.removeViewImmediate(view); }
        catch (IllegalArgumentException detached) { /* already removed by Android */ }
    }

    private void removeCanvas() {
        remove(canvas);
        canvas = null;
    }

    private void removeBanner() {
        remove(banner);
        banner = null;
    }

    private JSONObject cleared() throws JSONException {
        removeCanvas();
        removeBanner();
        zoom.stop();
        return new JSONObject().put("status","cleared");
    }

    private void endNotice() {
        if (session.owner() == null) return;
        try { ControlStore.endGuide(service,session.owner(),session.epoch()); }
        catch (IllegalStateException ignored) { /* an expiring notification must not prevent cleanup */ }
    }

    private void reset() {
        main.removeCallbacks(tick);
        endNotice();
        session.reset();
        dismissFinished();
        removeCanvas();
        removeBanner();
        try { zoom.stop(); } catch (RuntimeException ignored) { /* system service disconnected */ }
    }

    private void prune() throws JSONException {
        long now = SystemClock.elapsedRealtime();
        session.expire();
        dismissFinished();
        if (banner != null && bannerUntil <= now) removeBanner();
        if (canvas != null && canvas.prune(now)) removeCanvas();
        zoom.prune(now);
    }

    private final Runnable tick = () -> {
        try {
            if (session.owner() == null) return;
            check(session.owner(),session.epoch(),0);
            prune();
            schedule();
        } catch (Exception revoked) { reset(); }
    };

    private boolean visible() {
        return canvas != null || banner != null || zoom.active() || session.waiting();
    }

    private void schedule() {
        main.removeCallbacks(tick);
        if (session.owner() == null) return;
        long now = SystemClock.elapsedRealtime();
        long next = session.deadline();
        if (visible()) {
            // Also recheck notification permission while visible. Lock and takeover are event-driven.
            next = Math.min(next,now+2000);
            if (canvas != null) next = Math.min(next,canvas.deadline());
            if (banner != null) next = Math.min(next,bannerUntil);
            if (zoom.active()) next = Math.min(next,zoom.deadline());
        } else {
            endNotice();
            if (!session.retained()) { session.reset(); return; }
        }
        main.postDelayed(tick,Math.max(1,next-now));
    }
}
