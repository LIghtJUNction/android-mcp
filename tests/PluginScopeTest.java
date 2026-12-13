package io.github.lightjunction.androidmcp.core;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

public class PluginScopeTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }

    public static final class Example extends PluginsTest.Echo {
        @Override public JSONArray tools() throws Exception {
            check(PluginEnvironment.scope().equals(Set.of("app.one")));
            return super.tools();
        }
        @Override public JSONObject call(String name,JSONObject args) {
            return new JSONObject().put("channel",PluginScope.channel("demo"))
                    .put("apps",new JSONArray(PluginEnvironment.scope()));
        }
        public void bindActionBudget(java.util.function.ToLongFunction<Map<String,Object>> budget) {}
    }

    public static void main(String[] args) throws Exception {
        PluginEnvironment.configure(new String[]{"--background=app.one,app.two"},false);
        JSONObject item=new JSONObject().put("targetPackage","app.one").put("group","demo")
                .put("activation","first").put("sha256","a".repeat(64)).put("settingsRevision",0);
        String id=PluginScope.id(item,"grant","root");
        check(id.equals(PluginScope.id(item,"grant","root")));
        check(!id.equals(PluginScope.id(item,"new","root")));
        check(!id.equals(PluginScope.id(item,"grant","reconnected")));
        for(String key:List.of("group","activation","targetPackage","sha256","settingsRevision")){
            var changed=new JSONObject(item.toString()).put(key,key.equals("settingsRevision") ? 1 : "different");
            check(!id.equals(PluginScope.id(changed,"grant","root")));
        }
        item.put("scopeId",id);
        Router router=new Router();
        try(Plugins.Instance instance=Plugins.register(router,"demo",new Example(),"demo.adapter",new ActionBudget(()->1000L,java.nio.file.Path.of(".")),item)){
            JSONObject result=router.call("ext_demo_echo",new JSONObject().put("text","ok"));
            String first=result.getString("channel");
            check(first.startsWith("demo/") && result.getJSONArray("apps").length()==1);
            PluginsTest.reject(()->router.call("ext_demo_echo",new JSONObject().put("package","app.two")));
            check(PluginEnvironment.scope().size()==2);
            PluginEnvironment.replaceScope(new JSONArray().put("app.one").put("app.three"));
            check(router.call("ext_demo_echo",new JSONObject()).getString("channel").equals(first));
            check(!first.equals(PluginScope.run(PluginScope.from(item),()->PluginScope.channel("demo"))));
        }
        PluginsTest.busy(()->router.call("ext_demo_echo",new JSONObject()));
        AtomicBoolean current=new AtomicBoolean(true);
        PluginScope grant=new PluginScope("demo","app.one",current::get);
        PluginScope.run(grant,()->{
            PluginEnvironment.checkScope();
            PluginsTest.busy(()->PluginScope.channel("other"));
            current.set(false);
            PluginsTest.busy(PluginEnvironment::checkScope);
            current.set(true);
            PluginEnvironment.replaceScope(new JSONArray().put("app.two"));
            check(PluginEnvironment.scope().isEmpty());
            PluginsTest.busy(PluginEnvironment::checkScope);
            return null;
        });
        check(PluginEnvironment.scope().equals(Set.of("app.two")));
        PluginsTest.busy(()->PluginScope.from(item));
        check(PluginScope.channel("demo").equals("demo"));
        System.out.println("Scoped plugin routing and activation checks passed");
    }
}
