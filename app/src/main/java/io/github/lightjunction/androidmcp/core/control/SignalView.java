package io.github.lightjunction.androidmcp.core.control;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.PathInterpolator;
import io.github.lightjunction.androidmcp.core.Ui;

/** Two streams exchange one point. Render only while the panel is visible. */
final class SignalView extends View {
    private final Ui ui;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path corner = new Path();
    private final ValueAnimator transition = ValueAnimator.ofFloat(0,1);
    private final ValueAnimator drift = ValueAnimator.ofFloat(0,1);
    private final float[][] field = new float[24][];
    private final float[] phase = new float[24];
    // Four small alpha masks share the same geometry on both sides and across
    // themes. Keep a little differential rotation without redrawing 5,184 dots.
    private final Bitmap[] arcs = new Bitmap[4];
    private final RectF bounds = new RectF(-32,-92,96,92);
    private final RadialGradient halo;
    private float progress = 1, time;
    private boolean manual, urgent;

    SignalView(Context context) {
        super(context);
        ui = Ui.of(context);
        int glow = ui.accent & 0x00ffffff;
        halo = new RadialGradient(0,0,90, new int[]{
                glow | (ui.dark ? 0x29000000 : 0x1a000000),
                glow | (ui.dark ? 0x13000000 : 0x0b000000), glow}, null, Shader.TileMode.CLAMP);
        corner.moveTo(38,64); corner.lineTo(37,64); corner.quadTo(29,64,29,56);
        corner.lineTo(29,40); corner.quadTo(29,29,40,29); corner.lineTo(56,29);
        corner.quadTo(64,29,64,37); corner.lineTo(64,38);
        pen.setStrokeCap(Paint.Cap.ROUND);
        // Sample the same open curves in opposite directions. Keeping these buffers
        // avoids building paths or allocating particles on the render thread.
        for (int lane=0;lane<field.length;lane++) {
            float u = lane / (field.length-1f);
            phase[lane] = (float)Math.sin(u*Math.PI);
            float[] xy = field[lane] = new float[108*2];
            for (int j=0;j<xy.length;j+=2) {
                double a = -1.62 + j*.0128 + u*.76;
                double radius = 60 + 19*u + 6*Math.sin(a*2.1+u*2.4);
                xy[j] = (float)(radius*Math.cos(a));
                xy[j+1] = (float)((radius-10)*Math.sin(a)+8*Math.sin(u*3.2+a*2.5));
            }
        }
        transition.setDuration(780);
        transition.setInterpolator(new PathInterpolator(.2f,.76f,.19f,1));
        transition.addUpdateListener(v -> { progress = (Float)v.getAnimatedValue(); invalidate(); });
        drift.setDuration(12000);
        drift.setRepeatCount(ValueAnimator.INFINITE);
        drift.setRepeatMode(ValueAnimator.REVERSE);
        drift.addUpdateListener(v -> { time = (Float)v.getAnimatedValue(); invalidate(); });
    }

    void state(boolean manual,boolean urgent) {
        if (this.manual == manual && this.urgent == urgent) return;
        this.manual = manual;
        this.urgent = urgent;
        transition.cancel();
        if (ValueAnimator.areAnimatorsEnabled() && isShown()) transition.start();
        else { progress = 1; invalidate(); }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible && ValueAnimator.areAnimatorsEnabled()) {
            if (!drift.isStarted()) drift.start();
            transition.start();
        } else {
            drift.cancel();
            transition.cancel();
            progress = 1;
        }
    }

    private void cacheArcs() {
        if (arcs[0]!=null) return;
        int scale=4;
        Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setStrokeCap(Paint.Cap.ROUND);
        for (int band=0;band<arcs.length;band++) {
            Bitmap mask=Bitmap.createBitmap((int)bounds.width()*scale,
                    (int)bounds.height()*scale,Bitmap.Config.ALPHA_8);
            Canvas canvas=new Canvas(mask);
            canvas.scale(scale,scale);
            canvas.translate(-bounds.left,-bounds.top);
            for(int lane=band*6;lane<band*6+6;lane++) {
                dot.setStrokeWidth(.52f+phase[lane]*.26f);
                for(int part=0;part<9;part++) {
                    int distance=Math.abs(part-4);
                    dot.setAlpha((int)((.24f+.76f*phase[lane])*(140-29*distance)));
                    canvas.drawPoints(field[lane],part*24,24,dot);
                }
            }
            arcs[band]=mask;
        }
        pen.setFilterBitmap(true);
    }

    @Override protected void onDraw(Canvas c) {
        cacheArcs();
        float scale = Math.min(getWidth(),getHeight()) / 168f;
        c.translate(getWidth()/2f,getHeight()/2f);
        c.scale(scale,scale);
        int accent = urgent ? (ui.dark ? 0xffffbc73 : 0xff9d4a00) : ui.accent;
        float handed = manual ? -1 : 1;
        pen.setStyle(Paint.Style.FILL);
        pen.setShader(halo);
        pen.setAlpha(255);
        c.drawCircle(0,0,90,pen);
        pen.setShader(null);
        for (int side=0;side<2;side++) {
            c.save();
            c.rotate(side*180 + 34 + 10*time + handed*24*(progress-1));
            pen.setColor((side==0)==manual ? ui.ink : accent);
            pen.setAlpha((int)(255*progress));
            for (int band=0;band<arcs.length;band++) {
                c.save();
                c.rotate((time-.5f)*(band*6+2.5f)*.9f);
                c.drawBitmap(arcs[band],null,bounds,pen);
                c.restore();
            }
            c.restore();
        }
        c.save();
        c.scale(.88f,.88f);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(6.3f);
        for (int i=0;i<2;i++) {
            c.save();
            c.rotate(i*180);
            c.translate(-54-(1-progress)*9,-54-(1-progress)*9);
            pen.setColor((i==0)==manual ? accent : ui.ink);
            c.drawPath(corner,pen);
            c.restore();
        }
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(accent);
        float offset = (progress-1)*handed*10;
        c.drawCircle(offset,offset,7.5f,pen);
        c.restore();
    }
}
