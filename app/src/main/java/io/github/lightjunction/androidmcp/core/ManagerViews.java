package io.github.lightjunction.androidmcp.core;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/** Small view helpers shared by the manager tabs. */
class ManagerViews {
    final Activity a;
    final Ui ui;
    final int good;
    ManagerViews(Activity activity) {
        a=activity;
        ui=Ui.of(activity);
        good=ui.dark ? 0xff97dbbb : 0xff126443;
    }
    String t(String cn,String tw,String en) { return ui.t(cn,tw,en); }
    int dp(int n) { return Math.round(n*a.getResources().getDisplayMetrics().density); }
    LinearLayout box(boolean vertical) {
        LinearLayout view=new LinearLayout(a);
        view.setOrientation(vertical ? LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        if(!vertical) view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    <T extends View> T add(LinearLayout parent,T v,int w,int h,float weight) {
        parent.addView(v,new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h),weight));
        return v;
    }
    void gap(LinearLayout parent,int space) { add(parent,new View(a),space,space,0); }
    GradientDrawable shape(int color,int radius) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    void click(View v,int color,int radius,Runnable task) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(ui.ripple),shape(color,radius),shape(Color.WHITE,radius)));
        v.setFilterTouchesWhenObscured(true);
        v.setFocusable(true);
        v.setOnClickListener(x->task.run());
    }
    TextView type(String text,int size,int color,boolean medium) {
        TextView v=new TextView(a);
        v.setText(text); v.setTextSize(size); v.setTextColor(color);
        v.setTypeface(Typeface.create(medium?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setIncludeFontPadding(false);
        return v;
    }
    TextView line(LinearLayout parent,String value,int size,int color,boolean medium) {
        TextView label=add(parent,type(value,size,color,medium),-1,-2,0);
        label.setSingleLine(); label.setEllipsize(TextUtils.TruncateAt.END);return label;
    }
    LinearLayout stack(LinearLayout row,String title,String sub) {
        LinearLayout col=add(row,box(true),0,-2,1);
        line(col,title,16,ui.ink,true);
        if(sub!=null && !sub.isEmpty()) {gap(col,5);line(col,sub,13,ui.muted,false);}
        return col;
    }
    enum Icon { BACK, PLUS, HOME, MODULES, LOG, MORE, SEARCH, NEXT, DOWN, CHECK, CLEAR, OPTIONS, ALERT, DEVICE, EXPORT }
    View glyph(Icon icon,int color) {
        return new View(a) {
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path=new Path();
            void stroke(Canvas c,float...points) {
                path.reset();
                path.moveTo(points[0],points[1]);
                for(int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
                c.drawPath(path,p);
            }
            @Override protected void onDraw(Canvas c) {
                super.onDraw(c);
                float scale=Math.min(dp(24),Math.min(getWidth(),getHeight()))/24f;
                c.translate((getWidth()-24*scale)/2,(getHeight()-24*scale)/2);
                c.scale(scale,scale);
                p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.8f);p.setColor(color);
                switch(icon) {
                    case BACK -> {stroke(c,12,4,4,12,12,20);stroke(c,4,12,21,12);}
                    case PLUS -> {stroke(c,4,12,20,12);stroke(c,12,4,12,20);}
                    case HOME -> {stroke(c,3,10,12,3,21,10,21,20,15,20,15,13,9,13,9,20,3,20,3,10);}
                    case MODULES -> {for(int x:new int[]{3,14})for(int y:new int[]{3,14})
                        c.drawRoundRect(x,y,x+7,y+7,1.6f,1.6f,p);}
                    case LOG -> {c.drawRoundRect(4,3,20,21,2,2,p);for(int y=8;y<=16;y+=4)stroke(c,8,y,y==16?13:16,y);}
                    case MORE -> {p.setStyle(Paint.Style.FILL);for(int y=5;y<=19;y+=7)c.drawCircle(12,y,1.8f,p);}
                    case SEARCH -> {c.drawCircle(10,10,6.5f,p);stroke(c,15,15,21,21);}
                    case NEXT -> stroke(c,9,6,15,12,9,18);
                    case DOWN -> stroke(c,6,9,12,15,18,9);
                    case CHECK -> stroke(c,4,12,10,18,20,6);
                    case CLEAR -> {stroke(c,6,6,18,18);stroke(c,6,18,18,6);}
                    case OPTIONS -> {stroke(c,3,7,15,7);stroke(c,19,7,21,7);c.drawCircle(17,7,2,p);
                        stroke(c,3,17,5,17);c.drawCircle(7,17,2,p);stroke(c,9,17,21,17);}
                    case ALERT -> {c.drawCircle(12,12,9,p);stroke(c,12,7,12,13);stroke(c,12,16,12,16.4f);}
                    case DEVICE -> {c.drawRoundRect(6,2,18,22,3,3,p);stroke(c,11,18,13,18);}
                    case EXPORT -> {stroke(c,12,3,12,15);stroke(c,7,10,12,15,17,10);stroke(c,4,15,4,20,20,20,20,15);}
                }
            }
        };
    }
    View icon(LinearLayout parent,Icon image,String label,Runnable task) {
        View v=add(parent,glyph(image,ui.ink),48,48,0);
        v.setContentDescription(label);click(v,0,24,task);return v;
    }
    TextView pill(LinearLayout parent,String text,boolean selected,Runnable task) {
        TextView v=type(text,14,selected?ui.accent:ui.muted,true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(14),dp(8),dp(14),dp(8));
        v.setMinHeight(dp(40));
        v.setSelected(selected);
        click(v,selected?ui.matched:ui.field,22,task);
        return add(parent,v,-2,-2,0);
    }
    LinearLayout rail(LinearLayout parent) {
        HorizontalScrollView scroll=add(parent,new HorizontalScrollView(a),-1,-2,0);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row=box(false);
        scroll.addView(row);return row;
    }
    void option(LinearLayout parent,Icon image,String name,String value,Runnable action) {
        LinearLayout row=add(parent,box(false),-1,-2,0);
        row.setPadding(dp(6),dp(12),dp(4),dp(12));row.setMinimumHeight(dp(58));
        add(row,glyph(image,ui.muted),22,22,0);gap(row,14);
        stack(row,name,value);
        if(action!=null) {
            add(row,glyph(Icon.NEXT,ui.muted),18,18,0);
            click(row,0,14,action);
        }
    }
    void empty(LinearLayout parent,Icon image,String title,String caption) {
        gap(parent,48);
        add(parent,glyph(image,ui.muted),-1,36,0);
        gap(parent,14);
        add(parent,type(title,18,ui.ink,true),-1,-2,0).setGravity(Gravity.CENTER);
        gap(parent,8);
        add(parent,type(caption,14,ui.muted,false),-1,-2,0).setGravity(Gravity.CENTER);
    }
}
