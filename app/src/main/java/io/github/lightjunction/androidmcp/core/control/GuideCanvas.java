package io.github.lightjunction.androidmcp.core.control;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pass-through marks in physical display coordinates. One transparent window for all strokes. */
final class GuideCanvas extends View {
    private record Mark(String kind, JSONObject args, long until) {}
    private final ArrayList<Mark> marks = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float dp;

    GuideCanvas(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void add(String kind, JSONObject args, long until) {
        if (kind.equals("spotlight")) marks.removeIf(m -> m.kind.equals("spotlight"));
        if (marks.size() == 8) marks.remove(0);
        marks.add(new Mark(kind,args,until));
        invalidate();
    }

    long deadline() {
        long next = Long.MAX_VALUE;
        for (Mark mark : marks) next = Math.min(next,mark.until);
        return next;
    }

    boolean prune(long now) {
        if (marks.removeIf(m -> m.until <= now)) invalidate();
        return marks.isEmpty();
    }

    private float x(JSONObject a) { return (float)a.optDouble("x") * getWidth(); }
    private float y(JSONObject a) { return (float)a.optDouble("y") * getHeight(); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = SystemClock.elapsedRealtime();
        for (Mark m : marks) if (m.until > now && m.kind.equals("spotlight")) drawMark(canvas,m);
        for (Mark m : marks) if (m.until > now && !m.kind.equals("spotlight")) drawMark(canvas,m);
    }

    private void drawMark(Canvas c, Mark m) {
        JSONObject a = m.args;
        int color = Color.parseColor(a.optString("color","#FF814A"));
        path.reset();
        switch (m.kind) {
            case "spotlight" -> {
                float r = Math.min(getWidth(),getHeight()) * (float)a.optDouble("radius",0.15);
                path.addCircle(x(a),y(a),r,Path.Direction.CW);
                path.setFillType(Path.FillType.INVERSE_EVEN_ODD);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x98080c15);
                c.drawPath(path,paint);
                path.setFillType(Path.FillType.WINDING);
            }
            case "arrow" -> {
                float x = x(a), y = y(a);
                float tx = (float)a.optDouble("toX")*getWidth(), ty = (float)a.optDouble("toY")*getHeight();
                float length = (float)Math.hypot(tx-x,ty-y);
                if (length < 1) return;
                float head = Math.min(length * .45f,22*dp);
                float u = (tx-x) * head / length, v = (ty-y) * head / length;
                path.moveTo(x,y);
                path.lineTo(tx,ty);
                path.moveTo(tx-u-v*.52f,ty-v+u*.52f);
                path.lineTo(tx,ty);
                path.lineTo(tx-u+v*.52f,ty-v-u*.52f);
            }
            case "draw" -> {
                JSONArray points = a.optJSONArray("points");
                JSONObject first = points.optJSONObject(0);
                String shape = a.optString("shape","path");
                if ("path".equals(shape)) {
                    path.moveTo(x(first),y(first));
                    for (int i=1;i<points.length();i++) {
                        JSONObject p = points.optJSONObject(i);
                        path.lineTo(x(p),y(p));
                    }
                } else {
                    JSONObject last = points.optJSONObject(1);
                    RectF box = new RectF(x(first),y(first),x(last),y(last));
                    box.sort();
                    if ("ellipse".equals(shape)) path.addOval(box,Path.Direction.CW);
                    else path.addRoundRect(box,8*dp,8*dp,Path.Direction.CW);
                }
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0x88000000);
        paint.setStrokeWidth(5.5f*dp);
        c.drawPath(path,paint);
        paint.setColor(color);
        paint.setStrokeWidth(3.5f*dp);
        c.drawPath(path,paint);
    }
}
