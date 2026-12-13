package io.github.lightjunction.androidmcp.core;

import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToLongFunction;
import java.util.Map;
import org.json.*;

public class PluginsTest {
    public static class Echo {
        public int apiVersion() { return 1; }
        public JSONArray tools() throws Exception {
            return new JSONArray().put(Schema.tool("echo", "Echo", "!text"));
        }
        public JSONObject call(String name, JSONObject args) throws Exception {
            if (!"echo".equals(name)) throw new AssertionError();
            return args;
        }
    }
    interface Attempt { void run() throws Exception; }
    static void reject(Attempt attempt) throws Exception {
        try { attempt.run(); throw new AssertionError(); }
        catch (IllegalArgumentException expected) {}
    }
    public static void main(String[] args) throws Exception {
        var path = Files.createTempFile("digest", ".test");
        try {
            String hash = Plugins.digest(path.toString());
            if (!hash.equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))
                throw new AssertionError();
            Plugins.Spec.parse("example.module:" + hash + ":demo");
            reject(() -> Plugins.Spec.parse("example.module:" + hash + ":a_b"));
            reject(() -> Plugins.Spec.parse("example.module:bad:demo"));
        } finally { Files.delete(path); }
        JSONObject approved = new JSONObject().put("package","demo.adapter").put("versionCode",2)
                .put("group","demo").put("sha256","first");
        PluginStore.validate(null,approved);
        PluginStore.validate(approved,new JSONObject(approved.toString()).put("versionCode",3).put("sha256","second"));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("versionCode",1)));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("sha256","second")));
        reject(() -> PluginStore.validate(approved,new JSONObject(approved.toString()).put("package","demo.other")));
        reject(() -> PluginStore.validate(null,new JSONObject(approved.toString()).put("group","../demo")));
        String pin = "a".repeat(64);
        JSONObject factory = new JSONObject().put("format","zip").put("sha256",pin).put("enabled",false);
        if (!PluginStore.bundled(factory,"b".repeat(64)+","+pin) || PluginStore.bundled(null,pin)
                || PluginStore.bundled(factory,"b".repeat(64))
                || PluginStore.bundled(new JSONObject(factory.toString()).put("format","apk"),pin)
                || PluginStore.bundled(factory.put("source","https://example.org"),pin))
            throw new AssertionError("factory upgrade eligibility");
        var dir = Files.createTempDirectory("plugins-test");
        try {
            ActionBudget budget = new ActionBudget(() -> 1000L, dir);
            routing(budget);
            concurrentCalls(budget, false);
            concurrentCalls(budget, true);
        }
        finally {
            Files.deleteIfExists(dir.resolve("pace.json"));
            Files.deleteIfExists(dir.resolve("pace.lock"));
            Files.delete(dir);
        }
        System.out.println("Plugin API OK");
    }
    public static class Blocking extends Echo implements AutoCloseable {
        final CountDownLatch first = new CountDownLatch(1), second = new CountDownLatch(1);
        final CountDownLatch releaseA = new CountDownLatch(1), releaseB = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        public void bindActionBudget(ToLongFunction<Map<String,Object>> budget) {}
        public JSONObject call(String name, JSONObject args) throws Exception {
            boolean a = "app.one".equals(args.getString("package"));
            (a ? first : second).countDown();
            if (!(a ? releaseA : releaseB).await(4, TimeUnit.SECONDS)) throw new AssertionError();
            return args;
        }
        public void close() { closes.incrementAndGet(); closed.countDown(); }
    }
    public static class Parallel extends Blocking {
        public boolean parallelByPackage() { return true; }
    }
    static void busy(Attempt work) throws Exception {
        try { work.run(); throw new AssertionError("expected busy or retired"); }
        catch (IllegalStateException expected) {}
    }
    static void concurrentCalls(ActionBudget budget, boolean parallel) throws Exception {
        Blocking adapter = parallel ? new Parallel() : new Blocking();
        var router = new Router();
        var instance = Plugins.register(router,"multi",adapter,"test.adapter",budget);
        var a = new JSONObject().put("package","app.one");
        var b = new JSONObject().put("package","app.two");
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> router.call("ext_multi_echo", a));
            if (!adapter.first.await(2, TimeUnit.SECONDS)) throw new AssertionError();
            busy(() -> router.call("ext_multi_echo",a));
            busy(() -> router.call("ext_multi_echo",new JSONObject()));
            Future<JSONObject> second = null;
            if (parallel) {
                second = pool.submit(() -> router.call("ext_multi_echo", b));
                if (!adapter.second.await(2, TimeUnit.SECONDS)) throw new AssertionError("blocked unrelated app");
            } else busy(() -> router.call("ext_multi_echo",b));
            instance.close();
            busy(() -> router.call("ext_multi_echo",new JSONObject().put("package","app.three")));
            adapter.releaseA.countDown();
            first.get(2,TimeUnit.SECONDS);
            if (parallel) {
                if (adapter.closed.await(60,TimeUnit.MILLISECONDS)) throw new AssertionError("closed mid-call");
                adapter.releaseB.countDown();
                second.get(2,TimeUnit.SECONDS);
            }
            instance.close();
            if (!adapter.closed.await(2,TimeUnit.SECONDS) || adapter.closes.get()!=1) throw new AssertionError();
        } finally {
            adapter.releaseA.countDown();
            adapter.releaseB.countDown();
            instance.close();
            pool.shutdownNow();
        }
    }

    static void routing(ActionBudget budget) throws Exception {
        Router router = new Router();
        Plugins.register(router,"demo",new Echo(),"demo.adapter",budget);
        Plugins.register(router,"second",new Echo(),"demo.adapter",budget);
        reject(() -> Plugins.register(router,"demo",new Echo(),"demo.adapter",budget));
        reject(() -> Plugins.register(router,"bad",new Echo(){ public int apiVersion(){ return 2; }},"demo.adapter",budget));
        var view = router.scopedHandlers().get("ext_demo");
        if (view.tools().length()!=1 || router.tools().length()!=2) throw new AssertionError();
        reject(() -> view.call("ext_second_echo",new JSONObject()));
        if (!"ok".equals(view.call("ext_demo_echo",new JSONObject().put("text","ok")).getString("text")))
            throw new AssertionError();
        try {
            router.call("ext_second_echo",new JSONObject().put("package","other.app"));
            throw new AssertionError("aliased groups must not reset the budget");
        } catch (IllegalStateException stopped) {
            if (!stopped.getMessage().contains("retryAfterMs=3000")) throw stopped;
        }
    }
}
