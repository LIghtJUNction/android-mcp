package io.github.lightjunction.androidmcp.core.control;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Grant and parameter checks without enabling a device accessibility service. */
public final class AccessToolsTest {
    private static final String APP = "demo.app";
    private static int checks;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + checks);
        checks++;
    }

    private static void reject(Runnable call) {
        try {
            call.run();
            throw new AssertionError("unexpected acceptance at " + checks);
        } catch (IllegalArgumentException | IllegalStateException expected) { checks++; }
    }

    private static JSONObject screen() throws Exception { return new JSONObject().put("package",APP); }
    private static JSONObject action() throws Exception { return screen().put("revision","rev"); }

    private static void invalid(String name, JSONObject args) {
        reject(() -> AccessTools.validate(name,args));
    }

    private static JSONObject set(String action) throws Exception {
        return new JSONObject().put("action", action);
    }

    private static void scopeParameters() throws Exception {
        AccessTools.validate("apps", new JSONObject());
        AccessTools.validate("apps", new JSONObject().put("query","a").put("offset",0).put("limit",1));
        AccessTools.validate("apps", new JSONObject().put("query","a".repeat(128)).put("offset",100000).put("limit",100));
        invalid("apps", screen());
        for (Object query : new Object[]{"", "a".repeat(129), 12, JSONObject.NULL})
            invalid("apps", new JSONObject().put("query",query));
        for (Object bad : new Object[]{-1,100001,1.2d,"1"})
            invalid("apps", new JSONObject().put("offset",bad));
        for (Object bad : new Object[]{0,101,0.1d,true})
            invalid("apps", new JSONObject().put("limit",bad));

        String rev = "0123456789abcdef".repeat(2);
        JSONArray apps = new JSONArray().put(APP);
        for (String action : new String[]{"enable","disable","invert"}) {
            JSONObject valid = set(action).put("revision",rev);
            AccessTools.validate("set", valid.put("all",true));
            invalid("set", valid.put("package",APP));
            invalid("set", set(action).put("all",true));
            invalid("set", set(action).put("revision",rev));
            AccessTools.validate("set", set(action).put("package",APP).put("revision",rev));
            AccessTools.validate("set", set(action).put("packages",apps).put("revision",rev));
        }
        AccessTools.validate("set", set("enable").put("package",APP));
        AccessTools.validate("set", set("disable").put("packages",apps));
        invalid("set", screen());
        invalid("set", set("toggle").put("package",APP));
        invalid("set", set("invert").put("package",APP));
        invalid("set", set("invert").put("packages",apps));
        invalid("set", set("enable").put("package",APP).put("packages",apps));
        invalid("set", set("enable").put("packages",apps).put("all",true).put("revision",rev));
        invalid("set", set("enable").put("package",APP).put("owner","other"));
        for (Object bad : new Object[]{false,"true",1,JSONObject.NULL})
            invalid("set", set("enable").put("all",bad).put("revision",rev));
        for (Object bad : new Object[]{rev.toUpperCase(),rev.substring(1),rev+"0","g".repeat(32),1,JSONObject.NULL})
            invalid("set", set("enable").put("package",APP).put("revision",bad));
        for (Object bad : new Object[]{"com.android.shell","io.github.lightjunction.androidmcp.core","bad..name",1,JSONObject.NULL}) {
            invalid("set", set("disable").put("package",bad));
            invalid("set", set("enable").put("packages",new JSONArray().put(APP).put(bad)));
        }
        invalid("set", set("enable").put("packages",APP));
        invalid("set", set("enable").put("packages",new JSONArray()));
        invalid("set", set("enable").put("packages",new JSONArray().put(APP).put(APP)));
        JSONArray many = new JSONArray();
        for (int i=0; i<100; i++) many.put("demo.app" + i);
        AccessTools.validate("set", set("enable").put("packages",many));
        invalid("set", set("enable").put("packages",many.put("demo.extra")));
    }

    private static void scopeOperations() throws Exception {
        String b = "second.app", c = "hidden.app", gone = "uninstalled.app";
        Set<String> current = new HashSet<>(Set.of(APP,c,gone));
        Set<String> eligible = new LinkedHashSet<>(List.of(APP,b,c));
        Set<String> visible = Set.of(APP,b);
        check(AccessScope.change(current,eligible,visible,"enable").equals(eligible));
        check(AccessScope.change(current,eligible,visible,"disable").equals(Set.of(c)));
        check(AccessScope.change(current,eligible,visible,"invert").equals(Set.of(b,c)));
        check(AccessScope.change(current,eligible,eligible,"invert").equals(Set.of(b)));
        check(AccessScope.change(current,Set.of(),Set.of(),"disable").isEmpty());
        for (String op : List.of("enable","disable","invert"))
            reject(() -> AccessScope.change(current,eligible,Set.of(b,gone),op));
        check(current.equals(Set.of(APP,c,gone)) && eligible.equals(Set.of(APP,b,c)));
        check(AccessScope.change(eligible,eligible,visible,"enable") != eligible);

        String rev = AccessScope.revision(eligible,visible,10);
        check(rev.matches("[0-9a-f]{32}"));
        check(rev.equals(AccessScope.revision(new LinkedHashSet<>(List.of(c,b,APP)),
                new LinkedHashSet<>(List.of(b,APP)),10)));
        check(!rev.equals(AccessScope.revision(eligible,visible,11)));
        check(!rev.equals(AccessScope.revision(visible,visible,10)));
        check(!rev.equals(AccessScope.revision(eligible,Set.of(APP),10)));

        Set<String> marked = new HashSet<>(Set.of(APP,c));
        AccessScope.mark(marked,List.of(APP,b),true);
        check(marked.equals(Set.of(b,c)));
        AccessScope.mark(marked,List.of(APP,b),false);
        check(marked.equals(eligible));
        AccessScope.mark(marked,visible,true);
        check(marked.equals(Set.of(c)));
        AccessScope.mark(marked,List.of(),false);
        check(marked.equals(Set.of(c)));

        var names = new java.util.TreeMap<>(java.util.Map.of(APP,"Notes",b,"Note pad",c,"Viewer"));
        JSONObject query = new JSONObject().put("query","NOTE").put("limit",1);
        JSONObject first = AccessScope.page(names,visible,query);
        check(first.getInt("matched")==2 && first.getInt("next")==1);
        check(first.getJSONArray("apps").getJSONObject(0).getString("package").equals(APP));
        JSONObject second = AccessScope.page(names,visible,query.put("offset",1));
        check(second.getInt("next")==-1 && second.getJSONArray("apps").getJSONObject(0).getBoolean("enabled"));
        JSONObject byPackage = AccessScope.page(names,visible,new JSONObject().put("query","hidDen."));
        check(byPackage.getInt("matched")==1 && !byPackage.getJSONArray("apps").getJSONObject(0).getBoolean("enabled"));
        check(AccessScope.targets(new JSONObject().put("all",true),eligible).equals(eligible));
        check(AccessScope.targets(new JSONObject().put("package",APP),eligible).equals(Set.of(APP)));
        check(AccessScope.targets(new JSONObject().put("packages",new JSONArray().put(b).put(APP)),eligible).equals(visible));
    }

    public static void main(String[] ignored) throws Exception {
        JSONArray catalog = AccessTools.catalog();
        Set<String> names = new HashSet<>();
        for (int i=0; i<catalog.length(); i++) {
            JSONObject tool = catalog.getJSONObject(i);
            String name = tool.getString("name");
            check(names.add(name));
            JSONObject schema = tool.getJSONObject("inputSchema");
            String required = schema.getJSONArray("required").toString();
            check(!schema.getBoolean("additionalProperties"));
            boolean window = !Set.of("status","apps","set").contains(name);
            check(required.contains("package") == window);
            check(required.contains("revision") == (window && !name.equals("screen")));
            if (name.equals("set")) {
                check(required.equals("[\"action\"]"));
                JSONObject properties = schema.getJSONObject("properties");
                check(properties.has("all") && properties.has("revision") && properties.has("package"));
                check(properties.getJSONObject("packages").getString("type").equals("array"));
            }
            if (name.equals("apps")) {
                check(required.equals("[]"));
                JSONObject properties = schema.getJSONObject("properties");
                check(properties.has("offset") && properties.has("query") && properties.has("limit"));
            }
            if (name.equals("input")) check(required.contains("index") && required.contains("text"));
            if (name.equals("scroll")) check(required.contains("index") && required.contains("direction"));
        }
        check(names.equals(Set.of("status","screen","input","click","scroll","back","apps","set")));
        scopeParameters();
        scopeOperations();
        AccessTools.validate("status",new JSONObject());
        AccessTools.validate("screen",screen().put("limit",100).put("offset",1600).put("query","查找"));
        AccessTools.validate("click",action().put("index",0).put("hold",true));
        AccessTools.validate("click",action().put("label","查找"));
        AccessTools.validate("input",action().put("index",1599).put("text",""));
        AccessTools.validate("input",action().put("index",0).put("text","文".repeat(4096)));
        for (String dir : new String[]{"forward","backward"})
            AccessTools.validate("scroll",action().put("index",0).put("direction",dir));
        AccessTools.validate("back",action());

        invalid("status",screen());
        invalid("resume",new JSONObject());
        invalid("screen",new JSONObject());
        for (String bad : new String[]{"android","a/b.c","demo.","demo..app","com.android.shell",
                                      "io.github.lightjunction.androidmcp.core","a."+"x".repeat(254)})
            invalid("screen",screen().put("package",bad));
        invalid("screen",screen().put("limit",101));
        invalid("screen",screen().put("limit",0));
        invalid("screen",screen().put("query","x".repeat(129)));
        invalid("screen",screen().put("offset",-1));
        invalid("screen",screen().put("owner","other"));
        invalid("click",action());
        invalid("click",action().put("label","").put("index",0));
        invalid("click",action().put("label"," "));
        invalid("click",action().put("label","go").put("hold","true"));
        for (Object bad : new Object[]{"1",true,0.2d,-1,1600,1L << 35,JSONObject.NULL})
            invalid("click",action().put("index",bad));
        invalid("input",screen().put("index",1).put("text","abc"));
        invalid("input",action().put("text","abc"));
        invalid("input",action().put("index",0).put("text","abc\0xyz"));
        invalid("input",action().put("index",0).put("text","x".repeat(4097)));
        invalid("input",action().put("index",0).put("text",123));
        invalid("scroll",action().put("index",0).put("direction","up"));
        invalid("scroll",action().put("direction","forward"));
        invalid("back",screen());
        invalid("back",action().put("epoch",123));
        invalid("back",action().put("revision"," "));

        String controller = "controller-a", version = "abc", label = Takeover.accessLabel("screen",APP);
        String handle = AccessGate.wrap(controller,0,APP,version);
        check(!handle.contains(controller));
        check(AccessGate.unwrap(controller,0,APP,handle).equals(version));
        reject(() -> AccessGate.unwrap(controller,1,APP,handle));
        reject(() -> AccessGate.unwrap("controller-b",0,APP,handle));
        reject(() -> AccessGate.unwrap(controller,0,"other.app",handle));
        reject(() -> AccessGate.unwrap(controller,0,APP,version));

        long now = 10000L;
        ControlState state = new ControlState(new JSONObject(),now);
        JSONObject request = new JSONObject().put("owner",controller).put("label",label)
                .put("displayId",-1).put("ttl",45000);
        check(state.update("activity",request,now));
        AccessGate.checkGrant(state,controller,0,label);
        reject(() -> AccessGate.checkGrant(state,"controller-b",0,label));
        reject(() -> AccessGate.checkGrant(state,controller,0,Takeover.accessLabel("input",APP)));
        ControlState expired = new ControlState(state.json(),now + 45001);
        reject(() -> AccessGate.checkGrant(expired,controller,0,label));
        check(state.update("request",request.put("message","pause"),now));
        reject(() -> AccessGate.checkGrant(state,controller,1,label));
        check(state.local(true,1,now));
        reject(() -> AccessGate.checkGrant(state,controller,2,label));
        check(state.local(false,2,now));
        reject(() -> AccessGate.checkGrant(state,controller,3,label));
        check(state.update("activity",request,now));
        reject(() -> AccessGate.checkGrant(state,controller,0,label));
        AccessGate.checkGrant(state,controller,3,label);
        check(state.update("activity",request.put("displayId",5),now));
        reject(() -> AccessGate.checkGrant(state,controller,3,label));
        System.out.println("AccessToolsTest OK (" + checks + " checks)");
    }
}
