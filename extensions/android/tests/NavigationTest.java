// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import java.util.concurrent.atomic.AtomicLong;
import org.json.*;

public final class NavigationTest {
    private static final String APP="org.example.demo";
    private static final AtomicLong now=new AtomicLong(1000);
    private static final AppPace pace=new AppPace(now::get,null);
    private static final AppNavigation nav=new AppNavigation(pace);

    private static JSONObject args(){ return new JSONObject().put("package",APP).put("displayId",7); }
    private static JSONObject snapshot() throws Exception {
        return nav.checkedBackground("screen",args(),(name,data)->args().put("revision","internal")
                .put("nodes",new JSONArray().put(new JSONObject().put("text","Label").put("index",0))
                        .put(new JSONObject().put("text","Label").put("index",1))
                        .put(new JSONObject().put("disabled",true).put("index",2))));
    }
    private static JSONObject click(JSONObject data) throws Exception {
        return nav.checkedBackground("click",data,(name,args)->{
            if (!"internal".equals(args.getString("revision"))) throw new AssertionError("translation failed");
            return new JSONObject().put("revision","internal");
        });
    }
    interface Work { void run() throws Exception; }
    private static void reject(Work step) throws Exception {
        try { step.run(); throw new AssertionError("unexpected dispatch"); }
        catch (IllegalStateException | IllegalArgumentException expected) { }
    }
    public static void main(String[] argv) throws Exception {
        var read=snapshot();
        var ticket=read.getString("revision");
        if (ticket.length()!=32 || !read.getString("navigationState").equals("READY")) throw new AssertionError();
        var data=args().put("revision",ticket).put("index",0);
        reject(()->click(args().put("displayId",8).put("revision",ticket).put("index",0)));
        var result=click(data);
        if (!"VERIFY".equals(result.getString("navigationState")) || result.has("revision")) throw new AssertionError();
        reject(()->click(data));
        reject(()->click(args().put("revision",snapshot().get("revision")).put("index",2)));
        reject(()->click(args().put("revision",snapshot().get("revision")).put("index",3)));
        reject(()->click(args().put("revision",snapshot().get("revision")).put("label","Label")));
        var old=args().put("revision",snapshot().get("revision")).put("index",0);
        now.addAndGet(45000);
        reject(()->click(old));
        pace.take(APP,AppPace.Kind.LAUNCH);
        reject(()->pace.take(APP,AppPace.Kind.LAUNCH));
        pace.move(APP,now.get(),20,true);
        pace.move(APP,now.get(),20,true);
        reject(()->pace.move(APP,now.get(),20,true));
        System.out.println("One-use revisions, display binding, observed controls and pacing passed");
    }
}
