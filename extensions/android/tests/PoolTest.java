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
        public Frame frame(){return new Frame(id,5,720,1440,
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
    public static void main(String[] argv) throws Exception {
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
