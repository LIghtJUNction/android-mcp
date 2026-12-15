package io.github.lightjunction.androidmcp.core.control;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;

/** A single moving selection behind fixed, independently accessible touch targets. */
final class DisplayStrip extends LinearLayout {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float inset;
    private View current, target;
    private float left, right;
    private ValueAnimator slide;

    DisplayStrip(Context context, int color) {
        super(context);
        setWillNotDraw(false);
        fill.setColor(color);
        inset = 6 * getResources().getDisplayMetrics().density;
    }

    void select(View chip) {
        target = chip;
        requestLayout();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed,l,t,r,b);
        View old = current;
        current = target;
        if (current == null) {
            if (slide != null) slide.cancel();
            left = right = 0;
            invalidate();
            return;
        }
        int start = current.getLeft(), end = current.getRight();
        if (old == current && !changed && slide != null && slide.isRunning()) return;
        if (slide != null) slide.cancel();
        if (old != null && old != current && old.getParent() == this && isShown()
                && ValueAnimator.areAnimatorsEnabled()) {
            float a = left, z = right;
            slide = ValueAnimator.ofFloat(0,1);
            slide.setDuration(240);
            slide.setInterpolator(PreviewMotion.SETTLE);
            slide.addUpdateListener(anim -> {
                float u = anim.getAnimatedFraction();
                left = a + (start-a)*u;
                right = z + (end-z)*u;
                invalidate();
            });
            slide.start();
        } else {
            left = start;
            right = end;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (current == null) return;
        float r = getHeight() / 2f - inset;
        canvas.drawRoundRect(left,inset,right,getHeight()-inset,r,r,fill);
    }

    @Override protected void onDetachedFromWindow() {
        if (slide != null) slide.cancel();
        super.onDetachedFromWindow();
    }
}
