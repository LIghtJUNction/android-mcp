package io.github.lightjunction.androidmcp.core.control;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Small monochrome line icons for the panel. */
final class PanelIcon extends Drawable {
    static final int WINDOWS=11, EXPAND=12, FOLD=13, CHAT=14, PIN=15, MARK=16,
            DONE=17, RETURN=18, SEND=19, LIVE=20;
    private final Path path=new Path();
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int shape;
    PanelIcon(int color,int shape){
        this.shape=shape;pen.setColor(color);pen.setStrokeWidth(1.7f);
        pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeJoin(Paint.Join.ROUND);pen.setStyle(Paint.Style.STROKE);
    }
    @Override public void draw(Canvas c){
        Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
        Path p=path; p.rewind();
        switch(shape){
            case 0 -> {
                pen.setStrokeWidth(2.4f);
                p.moveTo(3,11);p.lineTo(3,7);p.quadTo(3,3,7,3);p.lineTo(11,3);
                p.moveTo(21,13);p.lineTo(21,17);p.quadTo(21,21,17,21);p.lineTo(13,21);
                c.drawCircle(12,12,1.65f,pen);
            }
            case 1 -> {
                for(int x:new int[]{3,14})for(int y:new int[]{3,14})
                    if(x*y==196)c.drawCircle(17.5f,17.5f,3.5f,pen);else c.drawRoundRect(x,y,x+7,y+7,2,2,pen);
            }
            case 2 -> {
                p.moveTo(5,14);p.lineTo(5,10);p.cubicTo(5,1,19,1,19,10);p.lineTo(19,14);
                p.lineTo(21,17);p.lineTo(3,17);p.close();p.moveTo(10,20);p.quadTo(12,22,14,20);
            }
            case 3 -> {
                c.drawRoundRect(2.5f,4,21.5f,9,1.5f,1.5f,pen);
                p.moveTo(4.5f,9);p.lineTo(4.5f,18);p.quadTo(4.5f,20,6.5f,20);p.lineTo(17.5f,20);
                p.quadTo(19.5f,20,19.5f,18);p.lineTo(19.5f,9);p.moveTo(10,13);p.lineTo(14,13);
            }
            case 4 -> {
                c.drawRoundRect(3,4,21,20,3,3,pen);
                p.moveTo(7,9);p.lineTo(10,12);p.lineTo(7,15);p.moveTo(13,15);p.lineTo(17,15);
            }
            case 5 -> {
                p.moveTo(4,8);p.lineTo(20,8);p.lineTo(16,4);
                p.moveTo(20,16);p.lineTo(4,16);p.lineTo(8,20);
            }
            case 7 -> {
                c.drawRoundRect(4,3,20,21,4,4,pen);
                p.moveTo(10,17.5f);p.lineTo(14,17.5f);
            }
            case 8 -> {
                pen.setStyle(Paint.Style.FILL);
                for(int x:new int[]{5,12,19})c.drawCircle(x,12,1.7f,pen);
                pen.setStyle(Paint.Style.STROKE);
            }
            case 9 -> {
                pen.setStrokeWidth(3.3f);
                p.moveTo(8,5);p.lineTo(8,19);p.moveTo(16,5);p.lineTo(16,19);
            }
            case 10 -> {
                p.moveTo(7,4);p.lineTo(19,12);p.lineTo(7,20);p.close();
                pen.setStyle(Paint.Style.FILL_AND_STROKE);
            }
            case WINDOWS -> {
                c.drawRoundRect(3,4,21,19,3,3,pen);
                c.drawRoundRect(11,10,18,16,1.4f,1.4f,pen);
            }
            case EXPAND -> {
                p.moveTo(4,10);p.lineTo(4,4);p.lineTo(10,4);
                p.moveTo(14,4);p.lineTo(20,4);p.lineTo(20,10);
                p.moveTo(20,14);p.lineTo(20,20);p.lineTo(14,20);
                p.moveTo(10,20);p.lineTo(4,20);p.lineTo(4,14);
            }
            case FOLD -> {p.moveTo(5,15);p.lineTo(12,8);p.lineTo(19,15);}
            case CHAT -> {
                p.moveTo(8,18);p.lineTo(4,21);p.lineTo(4,16);
                p.quadTo(2.5f,14,2.5f,10);p.cubicTo(2.5f,0,21.5f,0,21.5f,10);
                p.quadTo(21.5f,20,8,18);p.close();
                p.moveTo(8,9);p.lineTo(16,9);p.moveTo(8,13);p.lineTo(13,13);
            }
            case PIN -> {
                c.rotate(35,12,12);
                p.moveTo(7,4);p.lineTo(17,4);p.lineTo(16,6);p.lineTo(16,10);
                p.lineTo(19,14);p.lineTo(5,14);p.lineTo(8,10);p.lineTo(8,6);p.close();
                p.moveTo(12,14);p.lineTo(12,21);
            }
            case MARK -> {
                c.drawCircle(12,12,7.5f,pen);c.drawCircle(12,12,2,pen);
                for(int i=0;i<4;i++){c.drawLine(12,2,12,5,pen);c.rotate(90,12,12);}
            }
            case DONE -> {p.moveTo(4,12);p.lineTo(10,18);p.lineTo(20,6);}
            case RETURN -> {
                p.moveTo(4,12);p.lineTo(12,4);p.lineTo(20,12);
                p.moveTo(12,4);p.lineTo(12,21);
            }
            case SEND -> {
                p.moveTo(5,11);p.lineTo(12,4);p.lineTo(19,11);
                p.moveTo(12,4);p.lineTo(12,20);
            }
            case LIVE -> {
                pen.setStyle(Paint.Style.FILL);
                c.drawCircle(12,12,7,pen);
                pen.setStyle(Paint.Style.STROKE);
            }
            default -> {p.moveTo(9,6);p.lineTo(15,12);p.lineTo(9,18);}
        }
        c.drawPath(p,pen);c.restore();
    }
    @Override public void setAlpha(int a){pen.setAlpha(a);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter f){pen.setColorFilter(f);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
