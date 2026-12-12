package io.github.lightjunction.androidmcp.core.control;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.MagnificationConfig;
import android.graphics.Rect;
import android.os.Build;
import org.json.JSONObject;

/** Ask the system to magnify. Never copy display pixels or reset somebody else's magnifier. */
@SuppressWarnings("deprecation")
final class GuideZoom {
    private final AccessibilityService.MagnificationController controller;
    private long until;
    private float scale, centerX, centerY;

    GuideZoom(AccessibilityService service) {
        controller = service.getMagnificationController();
    }

    boolean active() { return until != 0; }
    long deadline() { return until; }

    private boolean occupied() {
        if (Build.VERSION.SDK_INT >= 33) {
            MagnificationConfig config = controller.getMagnificationConfig();
            if (config == null) throw new IllegalStateException("无法读取系统放大状态");
            if (Build.VERSION.SDK_INT >= 34) return config.isActivated();
            return config.getScale() > 1f;
        }
        return controller.getScale() > 1f;
    }

    void start(Rect bounds, JSONObject args, long deadline) {
        if (active() || occupied()) throw new IllegalStateException("主屏已在放大，请先结束当前放大");
        float factor = (float)args.optDouble("scale",2);
        float x = bounds.width()*(float)args.optDouble("x"), y = bounds.height()*(float)args.optDouble("y");
        boolean changed;
        if (Build.VERSION.SDK_INT >= 33) {
            MagnificationConfig.Builder config = new MagnificationConfig.Builder()
                    .setMode(MagnificationConfig.MAGNIFICATION_MODE_FULLSCREEN)
                    .setCenterX(x).setCenterY(y).setScale(factor);
            if (Build.VERSION.SDK_INT >= 34) config.setActivated(true);
            changed = controller.setMagnificationConfig(config.build(),false);
        } else {
            changed = controller.setScale(factor,false);
            if (changed) controller.setCenter(x,y,false);
        }
        if (!changed) throw new IllegalStateException("系统未启用放大，请检查无障碍服务权限");
        // The OS clamps a focal point near the edge. Remember the actual viewport.
        scale = controller.getScale();
        centerX = controller.getCenterX();
        centerY = controller.getCenterY();
        until = deadline;
    }

    void prune(long now) { if (active() && until <= now) stop(); }

    void stop() {
        if (!active()) return;
        until = 0;
        if (Math.abs(controller.getScale()-scale) > .01f || Math.abs(controller.getCenterX()-centerX) > 1f
                || Math.abs(controller.getCenterY()-centerY) > 1f) return;
        if (Build.VERSION.SDK_INT >= 33) controller.resetCurrentMagnification(false);
        else controller.reset(false);
    }
}
