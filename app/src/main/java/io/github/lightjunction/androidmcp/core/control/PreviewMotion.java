package io.github.lightjunction.androidmcp.core.control;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.Interpolator;

/** Move the live frame and its annotation layer as one, without resizing the buffer per frame. */
final class PreviewMotion {
    private PreviewMotion() {}

    // Sampled with motion-skills motionTrack at 0%, 35%, 70%, 100% → 0, .62, .95, 1.
    private static final float[] EASE = {0f,.0701f,.2367f,.4343f,.5973f,.7023f,.7999f,
            .8819f,.9375f,.9634f,.9823f,.9952f,1f};
    static final Interpolator SETTLE = t -> {
        float p = Math.max(0, Math.min(1, t)) * (EASE.length - 1);
        int i = Math.min((int)p, EASE.length - 2);
        return EASE[i] + (EASE[i+1] - EASE[i]) * (p-i);
    };

    static void reset(View v) {
        v.animate().cancel();
        v.setTranslationY(0);
        v.setScaleX(1);
        v.setScaleY(1);
        v.setAlpha(1);
    }

    static void reveal(View v) {
        reset(v);
        if (!ValueAnimator.areAnimatorsEnabled() || !v.isShown()) return;
        v.setTranslationY(6 * v.getResources().getDisplayMetrics().density);
        v.setAlpha(.35f);
        v.animate().translationY(0).alpha(1).setInterpolator(SETTLE).setDuration(160).start();
    }

    // Capture the displayed position, including any interrupted animation. Android performs
    // the final layout once. Invert that change on the parent until the next draw.
    static void reframe(View frame, PreviewSurface source) {
        if (source == null || !frame.isShown() || frame.getHeight() == 0
                || !ValueAnimator.areAnimatorsEnabled()) return;
        int[] pos = new int[2];
        frame.getLocationInWindow(pos);
        float height = frame.getHeight() * frame.getScaleY();
        float center = pos[1] + height * .5f;
        reset(frame);
        frame.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                frame.getViewTreeObserver().removeOnPreDrawListener(this);
                if (source.getParent() != frame || !frame.isShown() || frame.getHeight() == 0
                        || !ValueAnimator.areAnimatorsEnabled()) return true;
                frame.getLocationInWindow(pos);
                float scale = height / frame.getHeight();
                float dy = center - pos[1] - frame.getHeight() * .5f;
                if (Math.abs(dy) < 1 && Math.abs(scale-1) < .001f) return true;
                frame.setScaleX(scale);
                frame.setScaleY(scale);
                frame.setTranslationY(dy);
                frame.animate().scaleX(1).scaleY(1).translationY(0)
                        .setDuration(240).setInterpolator(SETTLE).start();
                return true;
            }
        });
    }
}
