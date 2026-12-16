// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import java.util.*;
import org.json.*;

public final class PoolTest {
    static final class Fixture implements Driver.Background {
        private final int id;
        private String target="";
        private int clicks;
        Fixture(int id){this.id=id;}
        public String runningPackage(){return target;}
        public void startPackage(String pkg,boolean scheduled){target=pkg;}
        public void stop(){target="";}
        public JSONObject status(){return new JSONObject().put("displayId",target.isEmpty()?-1:id)
                .put("package",target).put("running",!target.isEmpty());}
        public Frame frame(){return new Frame(id,5,id==1?960:720,id==1?2146:1610,
                List.of(new Frame.Node(0,"Label","",true,false,false,0,0,100,100)));}
        public void click(Frame f,Frame.Node n){clicks++;}
        public void input(Frame f,Frame.Node n,String text){throw new AssertionError();}
        public void tap(Frame f,Frame.Node n){throw new AssertionError();}
        public void back(Frame f){throw new AssertionError();}
        public void swipe(Frame f,int x1,int y1,int x2,int y2,int duration){throw new AssertionError();}
    }
    interface Work { void run() throws Exception; }
    static void reject(Work step) throws Exception {
        try { step.run(); throw new AssertionError("unexpected dispatch"); }
        catch (IllegalStateException | IllegalArgumentException expected) { }
    }
    static JSONObject arg(String app){return new JSONObject().put("package","org.example."+app);}
    private static void checkLayouts() {
        var first=DisplayLayout.portrait(1240,2772,false);
        var second=DisplayLayout.portrait(2772,1240,true);
        if(!first.equals(new DisplayLayout(960,2146,427)) ||
                !second.equals(new DisplayLayout(720,1610,320)) ||
                !DisplayLayout.portrait(0,0,false).equals(new DisplayLayout(720,1440,320)))
            throw new AssertionError("display geometry");
        if(!Arrays.equals(first.labelSizes(),new int[]{29,32,37,48,22,36}) ||
                !Arrays.equals(second.labelSizes(),new int[]{22,24,28,36}))
            throw new AssertionError("density-specific labels");
        for(int x:new int[]{640,720,801,961,1080,1240,2048})
            for(int y:new int[]{640,1280,1440,2146,2772,4096})
                for(boolean shared:new boolean[]{false,true}) {
                    var grid=DisplayLayout.portrait(x,y,shared);
                    int w=grid.width(), h=grid.height();
                    if(!grid.equals(DisplayLayout.portrait(y,x,shared)) ||
                            w<720 || w>960 || shared && w!=720 || w%8!=0 || h%2!=0 ||
                            h>w*2.30+1 || h<w*16.0/9-1 || Math.abs(w*160.0/grid.densityDpi()-360)>1 ||
                            !grid.contains(0,0,w,h) || !grid.contains(w-1,h-1,1,1) ||
                            grid.contains(1,0,w,h) || grid.contains(0,h,1,1) ||
                            grid.contains(0,0,Integer.MAX_VALUE,1) || grid.contains(0,-1,1,1))
                        throw new AssertionError(grid);
                }
        System.out.println("84 portrait and landscape layout pairs, bounds and tab densities passed");
    }

    public static void main(String[] argv) throws Exception {
        checkLayouts();
        ArrayList<Fixture> displays=new ArrayList<>();
        try (BackgroundTools pool=new BackgroundTools(Set.of("org.example.first","org.example.second"),
                ()->{var d=new Fixture(displays.size()+1);displays.add(d);return d;},
                pkg->{throw new AssertionError("unexpected transfer");},
                data->{throw new AssertionError("unexpected consent request");})) {
            reject(()->pool.call("start",arg("other")));
            reject(()->pool.call("start",arg("first").put("displayId",0)));
            reject(()->pool.call("start",arg("first").put("unexpected",1)));
            pool.call("start",arg("first"));
            pool.call("start",arg("second"));
            pool.call("start",arg("first"));
            if (pool.call("status",new JSONObject()).getInt("activeCount")!=2 || displays.size()!=2)
                throw new AssertionError("allocation or reuse");
            reject(()->pool.call("screen",arg("second").put("displayId",1)));
            var screen=pool.call("screen",arg("first"));
            var parallel=pool.call("screen",arg("second"));
            if(screen.getInt("width")!=960 || screen.getInt("height")!=2146 ||
                    parallel.getInt("width")!=720 || parallel.getInt("height")!=1610)
                throw new AssertionError("mixed display frames");
            var click=arg("first").put("revision",screen.getString("revision")).put("index",0);
            pool.call("click",click);
            if(displays.get(0).clicks!=1 || displays.get(1).clicks!=0)throw new AssertionError("wrong display");
            pool.call("stop",arg("first"));
            pool.call("start",arg("first"));
            reject(()->pool.call("click",click));
            reject(()->pool.call("screen",arg("first").put("limit",101)));
            if (DisplayTools.swipeDuration(720,1440,0,1440,320)!=500)throw new AssertionError();
        }
        for (Fixture d:displays) if (!d.runningPackage().isEmpty())throw new AssertionError("leaked display");
        // A pending transfer has no effect, and changing the local grant expires it.
        class Consent implements TransferRequests.Phone {
            long epoch=1;
            boolean approve;
            int consumed;
            public long epoch() {return epoch;}
            public JSONObject call(JSONObject data) {
                String action=data.getString("action");
                if (action.equals("consume")) {
                    if (!approve) throw new AssertionError("unapproved task");
                    consumed++;
                }
                return new JSONObject().put("id",data.getString("id"))
                        .put("state",action.equals("consume")?"consumed":approve?"approved":"pending");
            }
        }
        var phone=new Consent();
        var ledger=new TransferRequests(phone);
        var task=new Driver.Background.Foreground(61,"fixture");
        String id=ledger.request("org.example.first",task).getString("id");
        if (!"pending".equals(ledger.status(id).getString("state"))) throw new AssertionError();
        phone.epoch++;
        if (!"expired".equals(ledger.status(id).getString("state"))) throw new AssertionError();
        reject(()->ledger.consume(id));
        phone.approve=true;
        String next=ledger.request("org.example.first",task).getString("id");
        ledger.consume(next);
        reject(()->ledger.consume(next));
        if (phone.consumed!=1) throw new AssertionError();
        var idle=new DisplayIdle();
        idle.start(10,false);
        if(idle.expired(300009) || !idle.expired(300010))throw new AssertionError("idle");
        var a=new int[]{1,918,0,50,20,16,16};
        var b=new int[]{1,910,0,55,20,16,16};
        if(!VisualSearch.agreement(a,b).getString("match").equals("unstable"))throw new AssertionError("unstable");
        if(!VisualSearch.agreement(a,a).getString("match").equals("candidate"))throw new AssertionError("candidate");
        System.out.println("Scope, pool, transfer consent, lifecycle, schema, gesture and dual-frame checks passed");
    }
}
