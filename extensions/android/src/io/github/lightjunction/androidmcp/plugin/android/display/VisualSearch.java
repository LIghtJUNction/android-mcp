// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import android.graphics.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.SystemClock;
import org.json.JSONObject;
import java.nio.ByteBuffer;

/** An explicit, local, non-actionable comparison on the plugin's own non-secure display. */
final class VisualSearch {
    record Band(int left,int top,int width,int height) {}
    record Gray(byte[] data,int w,int h) {}
    record Template(int size,byte[] pixels) {}
    static Template[] templates(String text,DisplayLayout layout)throws Exception{
        int[] sizes=layout.labelSizes();
        Template[] result=new Template[sizes.length];
        for(int i=0;i<sizes.length;i++) result[i]=glyph(text,sizes[i]);
        return result;
    }
    static Template glyph(String text,int size)throws Exception{
        JSONObject response=io.github.lightjunction.androidmcp.core.control.ControlLink.call("zuse-glyph",
                new JSONObject().put("text",text).put("font",size).toString());
        int w=response.getInt("width"),h=response.getInt("height");
        byte[] data=android.util.Base64.decode(response.getString("data"),android.util.Base64.NO_WRAP);
        if(w<12||h<12||w>440||h>100||data.length!=w*h)throw new IllegalStateException("template_shape");
        Gray gray=new Gray(data,w,h);
        var labels=regions(gray,size,text.length(),true);
        if(labels==null || labels.size()!=1)throw new IllegalStateException("invalid_glyph");
        return new Template(size,resize(gray,labels.get(0),text.length()));
    }

    static Gray sample(Image frame,Band b,DisplayLayout layout){
        if(frame.getWidth()!=layout.width() || frame.getHeight()!=layout.height() ||
                !layout.contains(b.left(),b.top(),b.width(),b.height()) ||
                frame.getFormat()!=PixelFormat.RGBA_8888 || frame.getPlanes().length!=1)
            throw new IllegalStateException("frame_format");
        Image.Plane plane=frame.getPlanes()[0];
        int w=b.width(),h=b.height(),stride=plane.getRowStride();
        if(plane.getPixelStride()!=4 || stride<4*layout.width())throw new IllegalStateException("frame_stride");
        ByteBuffer buf=plane.getBuffer();
        byte[] result=new byte[w*h], line=new byte[w*4];
        for(int y=0;y<h;y++){
            buf.position((b.top()+y)*stride+4*b.left());
            buf.get(line);
            for(int x=0;x<w;x++){
                int i=4*x;
                result[y*w+x]=(byte)(((line[i]&255)*77+(line[i+1]&255)*150+(line[i+2]&255)*29)>>8);
            }
        }
        return new Gray(result,w,h);
    }

    record Box(int left,int top,int width,int height) {}
    // Separate rows and labels before matching. Adjacent labels must not be combined.
    static java.util.List<Box> regions(Gray image,int font,int length,boolean reference) {
        int w=image.w,h=image.h;
        int[] hist=new int[256],rows=new int[h],cols=new int[w];
        byte[] data=image.data;
        int peak=0;
        for(int y=0;y<h;y++) {
            java.util.Arrays.fill(hist,0);
            int bg=0;
            for(int x=0;x<w;x++){
                int v=data[y*w+x]&255;
                if(++hist[v]>hist[bg])bg=v;
            }
            if(reference)bg=0;
            for(int x=0;x<w;x++){
                int v=Math.abs((data[y*w+x]&255)-bg);
                peak=Math.max(peak,v);
                data[y*w+x]=(byte)v;
            }
        }
        if(peak<36)return null;
        int cutoff=Math.max(16,(peak+3)/6);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((data[y*w+x]&255)>=cutoff)rows[y]++;
        java.util.List<Box> result=new java.util.ArrayList<>();
        int gap=reference ? image.w+image.h : Math.max(6,font/3);
        // An icon can finish just 10 px above a label. Character spacing is a separate constraint.
        int rowGap=reference ? h+1 : Math.max(4,font/6);
        for(int y=0;y<h;) {
            if(rows[y]<2){y++;continue;}
            int top=y,last=y++;
            while(y<h && y-last<=rowGap) {if(rows[y]>=2)last=y;y++;}
            if(last-top+1>font*1.40 || last-top+1<font*.60)continue;
            java.util.Arrays.fill(cols,0);
            for(int j=top;j<=last;j++) for(int x=0;x<w;x++) if((data[j*w+x]&255)>=cutoff)cols[x]++;
            for(int x=0;x<w;) {
                if(cols[x]==0){x++;continue;}
                int left=x,right=x++;
                while(x<w && x-right<=gap){if(cols[x]>0)right=x;x++;}
                int width=right-left+1;
                if(width<font*(length-.25)*.82 || width>font*(length+.05)*1.19)continue;
                int t=last,bt=top;
                for(int j=top;j<=last;j++)for(int k=left;k<=right;k++)if((data[j*w+k]&255)>=cutoff){
                    t=Math.min(t,j);bt=Math.max(bt,j);
                }
                if(bt-t+1<font*.62)continue;
                if(result.size()>=24)return null;
                result.add(new Box(left,t,width,bt-t+1));
            }
        }
        return result;
    }

    // Normalize tight ink bounds. Integrate pixel coverage instead of nearest-neighbour sampling.
    static byte[] resize(Gray g,Box box,int n) {
        int width=18*n,height=18;
        int[] sums=new int[width*height];
        for(int y=0;y<box.height;y++)for(int x=0;x<box.width;x++){
            int v=g.data[(box.top+y)*g.w+box.left+x]&255;
            if(v==0)continue;
            int x0=x*width,y0=y*height;
            for(int i=y0/box.height;i*box.height<y0+height;i++){
                int sy=Math.min(y0+height,(i+1)*box.height)-Math.max(y0,i*box.height);
                for(int j=x0/box.width;j*box.width<x0+width;j++){
                    int sx=Math.min(x0+width,(j+1)*box.width)-Math.max(x0,j*box.width);
                    sums[i*width+j]+=v*sy*sx;
                }
            }
        }
        byte[] bytes=new byte[sums.length];
        for(int i=0;i<bytes.length;i++)bytes[i]=(byte)(sums[i]/(box.width*box.height));
        return bytes;
    }

    static int[] compare(Gray frame,Template[] patterns,int n) {
        int top=0,next=0,x=0,y=0,w=0,h=0;
        java.util.Map<Box,Integer> candidates=new java.util.HashMap<>();
        for(Template pattern:patterns) {
            Gray source=new Gray(frame.data.clone(),frame.w,frame.h);
            var boxes=regions(source,pattern.size,n,false);
            if(boxes==null)return new int[]{-1,0,0,0,0};
            for(Box box:boxes) {
                int value=alignedScore(source,box,pattern,n);
                if(value>0)candidates.merge(box,value,Math::max);
            }
        }
        for(var entry:candidates.entrySet()){
            Box box=entry.getKey();
            int score=entry.getValue();
            if(score>top){next=top;top=score;x=box.left;y=box.top;w=box.width;h=box.height;}
            else next=Math.max(next,score);
        }
        int status=top<830?0:next>=780||next>=top-80?2:1;
        return new int[]{status,top,next,x,y,w,h};
    }

    // Only use edge pixels from this label. A highlighted label can have half the contrast
    // of nearby icons. A one-pixel error in its ink bounds shifts an entire 18x18 glyph.
    private static int alignedScore(Gray src,Box box,Template pattern,int n) {
        int best=score(resize(src,box,n),pattern.pixels,n);
        if(best>=940 || box.height>36)return best;
        int x0=Math.max(0,box.left-1),x1=Math.min(src.w,box.left+box.width+1);
        int y0=Math.max(0,box.top-1),y1=Math.min(src.h,box.top+box.height+1);
        int peak=0;
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++)peak=Math.max(peak,src.data[y*src.w+x]&255);
        if(peak<36)return 0;
        Box previous=box;
        for(int fraction:new int[]{10,17,25,33}) {
            int edge=Math.max(8,(peak*fraction+50)/100);
            int left=x1,right=-1,top=y1,bt=-1;
            for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++)if((src.data[y*src.w+x]&255)>=edge){
                left=Math.min(x,left);right=Math.max(x,right);top=Math.min(top,y);bt=Math.max(bt,y);
            }
            if(left>box.left+1 || top>box.top+1 || right<box.left+box.width-2 || bt<box.top+box.height-2)continue;
            Box refined=new Box(left,top,right-left+1,bt-top+1);
            if(refined.equals(box) || refined.equals(previous))continue;
            previous=refined;
            best=Math.max(best,score(resize(src,refined,n),pattern.pixels,n));
            if(best>=940)break;
        }
        return best;
    }

    // The host owns the optional native matcher and glyph renderer. An older
    // host keeps the standard tools and cannot advertise unsupported tab calls.
    private static java.lang.reflect.Method matcher() {
        try {
            return Class.forName("io.github.lightjunction.androidmcp.core.ZuseNative",false,
                    VisualSearch.class.getClassLoader()).getMethod("match",byte[].class,int.class,int.class,
                            byte[].class,int.class,int.class);
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError unavailable) { return null; }
    }
    private static final java.lang.reflect.Method MATCH=matcher();
    static boolean available(){return MATCH!=null;}

    private static int match(byte[] pixels,byte[] glyph,int width) {
        if (!available()) throw new IllegalStateException("需要兼容的 Core 图像识别组件");
        try {
            return ((int[])MATCH.invoke(null,pixels,width,18,glyph,width,18))[1];
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalStateException("图像比较不可用",unavailable);
        }
    }

    private static int score(byte[] actual,byte[] expected,int n) {
            int score=match(actual,expected,n*18);
            if(score<715)return 0;
            for(int k=0;k<n;k++) {
                byte[] a=new byte[324],b=new byte[324];
                for(int j=0;j<18;j++) {
                    System.arraycopy(actual,(j*n+k)*18,a,j*18,18);
                    System.arraycopy(expected,(j*n+k)*18,b,j*18,18);
                }
                int local=match(a,b,18);
                if(local<820)return Math.min(score,local);
            }
            return score;
    }
    static Gray read(Platform p,int display,Band b)throws Exception {
        synchronized(p) {
            if(!p.valid() || p.id()!=display)throw new IllegalStateException("view_changed");
            try(ImageReader reader=ImageReader.newInstance(p.layout.width(),p.layout.height(),PixelFormat.RGBA_8888,2)){
                p.surface(reader.getSurface());
                try {
                    long end=SystemClock.elapsedRealtime()+1250;
                    while(SystemClock.elapsedRealtime()<end) {
                        try(Image frame=reader.acquireLatestImage()){
                            if(frame!=null)return sample(frame,b,p.layout);
                        }
                        Thread.sleep(32);
                    }
                    return null;
                } finally {p.restorePreview();}
            }
        }
    }

    static JSONObject agreement(int[] first,int[] second)throws Exception {
        JSONObject row=new JSONObject().put("match","unavailable").put("score",0);
        if(first==null || second==null || first[0]<0 || second[0]<0)return row;
        if(second[0]!=first[0] || (second[0]==1 &&
                (Math.abs(second[3]-first[3])>2 || Math.abs(second[4]-first[4])>2 ||
                 Math.abs(second[3]+second[5]-first[3]-first[5])>2 ||
                 Math.abs(second[4]+second[6]-first[4]-first[6])>2)))
            return row.put("match","unstable");
        return row.put("match",second[0]==1?"candidate":second[0]==2?"ambiguous":"not_found")
                .put("score",Math.min(first[1],second[1]));
    }

    static JSONObject located(int[] first,int[] second,Band b)throws Exception {
        JSONObject row=agreement(first,second);
        if(row.getString("match").equals("candidate"))
            row.put("box",new org.json.JSONArray().put(b.left+second[3]).put(b.top+second[4]).put(second[5]).put(second[6]));
        return row;
    }
}
