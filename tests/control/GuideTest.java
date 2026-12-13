package io.github.lightjunction.androidmcp.core.control;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

public final class GuideTest {
    private static int checks;
    private static void check(boolean value) {
        if (!value) throw new AssertionError("check "+checks);
        checks++;
    }
    private interface Task { void run() throws Exception; }
    private static void reject(Task task) throws Exception {
        try { task.run(); throw new AssertionError("accepted at "+checks); }
        catch (IllegalStateException | IllegalArgumentException expected) { checks++; }
    }
    private static JSONObject point(double x, double y) throws Exception {
        return new JSONObject().put("x",x).put("y",y);
    }

    private static void contract() throws Exception {
        JSONArray tools = GuideTools.catalog();
        Set<String> names = new HashSet<>();
        for (int i=0;i<tools.length();i++) {
            JSONObject entry = tools.getJSONObject(i);
            String name = entry.getString("name");
            JSONObject schema = entry.getJSONObject("inputSchema");
            check(names.add(name) && !schema.getBoolean("additionalProperties"));
            reject(() -> GuideTools.validate(name,new JSONObject().put("owner","someone")));
            if (schema.getJSONArray("required").length() > 0)
                reject(() -> GuideTools.validate(name,new JSONObject()));
        }
        check(names.equals(Set.of("status","draw","arrow","spotlight","notify","ask","choose",
                "result","clear","cancel")));
        for (String name : new String[]{"status","clear"}) GuideTools.validate(name,new JSONObject());
        GuideTools.validate("spotlight",point(0,1).put("durationMs",1000));
        reject(() -> GuideTools.validate("zoom",point(0,1)));
        GuideTools.validate("spotlight",point(.25,.8).put("color","#abcDF0").put("radius",.48));
        GuideTools.validate("arrow",point(0,0).put("toX",1).put("toY",0));
        reject(() -> GuideTools.validate("zoom",point(.1,.5).put("scale",8)));
        reject(() -> GuideTools.validate("spotlight",point(-.01,.5)));
        reject(() -> GuideTools.validate("spotlight",point(0,1.1)));
        reject(() -> GuideTools.validate("spotlight",point(.5,.5).put("x","0")));
        reject(() -> GuideTools.validate("spotlight",point(.5,.5).put("radius",.5)));
        reject(() -> GuideTools.validate("arrow",point(0,0).put("toX",0).put("toY",0)));
        reject(() -> GuideTools.validate("arrow",point(0,0).put("toX",1)));
        reject(() -> GuideTools.validate("spotlight",point(0,0).put("color","#00000000")));
        for (Object bad : new Object[]{0,-1,30001,1000.5,"3000",JSONObject.NULL})
            reject(() -> GuideTools.validate("spotlight",point(0,1).put("durationMs",bad)));
        JSONArray trail = new JSONArray().put(point(.1,.2)).put(point(.5,.7));
        JSONObject path = new JSONObject().put("points",trail);
        for (String shape : new String[]{"ellipse","rect","path"}) GuideTools.validate("draw",path.put("shape",shape));
        reject(() -> GuideTools.validate("draw",path.put("shape","image")));
        trail.put(point(.7,.8));
        reject(() -> GuideTools.validate("draw",path.put("shape","rect")));
        while (trail.length()<128) trail.put(point(.9,.1));
        GuideTools.validate("draw",path.put("shape","path"));
        reject(() -> GuideTools.validate("draw",path.put("points",trail.put(point(.5,.6)))));
        reject(() -> GuideTools.validate("draw",path.put("points",new JSONArray().put(point(0,1)).put(point(0,1)))));
        reject(() -> GuideTools.validate("draw",path.put("points",new JSONArray().put(point(0,1)).put(point(0,0).put("z",1)))));
        GuideTools.validate("notify",new JSONObject().put("message","完成"));
        reject(() -> GuideTools.validate("answer",new JSONObject()));
        reject(() -> GuideTools.validate("result",new JSONObject().put("id","x")));
        for (Object bad : new Object[]{"","  ","a\nb","a\u202eb","a".repeat(241),true,JSONObject.NULL})
            reject(() -> GuideTools.validate("ask",new JSONObject().put("question",bad)));
        JSONObject q = new JSONObject().put("question","选哪项？");
        for (JSONArray bad : new JSONArray[]{new JSONArray(),new JSONArray().put("A"),
                new JSONArray().put("A").put(" A "),new JSONArray().put("A").put(1),
                new JSONArray().put("A").put(""),new JSONArray().put("A").put("B".repeat(61))})
            reject(() -> GuideTools.validate("choose",q.put("options",bad)));
        q.put("options",new JSONArray().put("A").put("B"));
        reject(() -> GuideTools.validate("choose",q.put("multiple","true")));
        reject(() -> GuideTools.validate("choose",q.put("multiple",false).put("timeoutMs",180001)));
        reject(() -> GuideTools.validate("choose",q.put("timeoutMs",10000).put("selected",1)));
    }

    private static void conversation() throws Exception {
        AtomicLong time = new AtomicLong();
        GuideSession session = new GuideSession(time::get);
        session.bind("phone",7);
        check(session.belongs("phone",7) && !session.belongs("phone",8));
        reject(() -> session.bind("other",7));
        reject(() -> session.bind("phone",8));
        JSONObject q = new JSONObject().put("question","为什么？").put("timeoutMs",10000);
        String id = session.start(q).getString("id");
        GuideTools.validate("result",new JSONObject().put("id",id));
        reject(() -> session.start(q));
        reject(() -> session.status("other",true));
        reject(() -> session.answer(id," ",null));
        reject(() -> session.answer(id,"a".repeat(501),null));
        check(session.status(id,false).getString("status").equals("pending"));
        session.answer(id," 好 ",null);
        session.answer(id,"覆盖",null);
        check(session.status(id,true).getString("text").equals("好"));
        q.put("options",new JSONArray().put("A").put("B").put("C"));
        String radio = session.start(q).getString("id");
        reject(() -> session.answer(radio,null,new boolean[]{true,true,false}));
        reject(() -> session.answer(radio,null,new boolean[3]));
        session.answer(radio,null,new boolean[]{false,true,false});
        check(session.status(radio,false).getJSONArray("choices").getString(0).equals("B"));
        String multi = session.start(q.put("multiple",true)).getString("id");
        session.answer(multi,null,new boolean[]{true,false,true});
        JSONObject result = session.status(multi,false);
        check(result.getJSONArray("indices").toString().equals("[0,2]"));
        check(result.getJSONArray("choices").toString().equals("[\"A\",\"C\"]"));
        result.getJSONArray("indices").put(0,5);
        check(session.status(multi,false).getJSONArray("indices").getInt(0) == 0);
        String cancel = session.start(q).getString("id");
        check(session.status(cancel,true).getString("status").equals("cancelled"));
        String lost = session.start(q).getString("id");
        time.set(10000);
        session.answer(lost,null,new boolean[]{false,false,true});
        check(session.status(lost,false).getString("status").equals("expired"));
        time.set(120000);
        reject(() -> session.status(id,false));
        for (int i=0;i<9;i++) session.status(session.start(q).getString("id"),true);
        reject(() -> session.status(lost,false));
        session.start(q);
        session.reset();
        check(!session.retained() && !session.belongs("phone",7));
        session.bind("other",8);
        reject(() -> session.status(radio,false));
        session.reserve();
        session.reset();
        time.addAndGet(2999);
        reject(session::reserve);
        time.incrementAndGet();
        for (int i=1;i<15;i++) { session.reserve(); time.addAndGet(3000); }
        reject(session::reserve);
        time.set(180000);
        session.reserve();
    }

    public static void main(String[] args) throws Exception {
        contract();
        conversation();
        System.out.println("GuideTest OK ("+checks+" checks)");
    }
}
