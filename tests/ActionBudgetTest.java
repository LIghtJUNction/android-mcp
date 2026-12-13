package io.github.lightjunction.androidmcp.core;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.ToLongFunction;
import org.json.JSONArray;
import org.json.JSONObject;
import static io.github.lightjunction.androidmcp.core.ActionBudget.Kind.*;

public final class ActionBudgetTest {
    private static final String APP = "demo.app", OTHER = "demo.other";
    private static long now;
    private static int checks;
    private interface Attempt { void run() throws Exception; }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + checks);
        checks++;
    }

    private static void blocked(String reason, Attempt a) throws Exception {
        try { a.run(); throw new AssertionError("expected " + reason); }
        catch (IllegalStateException expected) {
            if (!expected.getMessage().contains(reason)) throw expected;
            checks++;
        }
    }

    private static JSONObject target(String app) throws Exception {
        return new JSONObject().put("package", app);
    }

    private static JSONObject use(JSONObject screen) throws Exception {
        return target(APP).put("revision", screen.getString("revision")).put("index", 1);
    }

    private static void limits(ActionBudget first, ActionBudget second, Path dir) throws Exception {
        now = 1000;
        first.take(APP, LAUNCH, -1);
        blocked("retryAfterMs=750", () -> second.take(OTHER, STEP, -1));
        now += 750;
        second.take(OTHER, STEP, -1);
        blocked("retryAfterMs=4250", () -> first.take("demo.next", LAUNCH, -1));
        now += 2250;
        second.take(APP, STEP, -1);
        blocked("retryAfterMs=27000", () -> first.take(APP, LAUNCH, -1));
        now += 60_000;
        for (int i = 0; i < 15; i++, now += 3000) first.take(APP, STEP, -1);
        blocked("retryAfterMs=15000", () -> second.take(APP, STEP, -1));
        now += 15_000;
        second.take(APP, STEP, -1);
        now += 60_000;
        for (int i = 0; i < 30; i++, now += 1000) first.take("demo.a" + i, STEP, -1);
        blocked("retryAfterMs=30000", () -> second.take(APP, STEP, -1));
        for (int i = 0; i < 180; i++, now += 250) {
            first.take("demo.r" + i / 60, READ, -1);
            if (i == 59) blocked("retryAfterMs=45250", () -> second.take("demo.r0", READ, -1));
        }
        blocked("retryAfterMs=15000", () -> second.take(APP, READ, -1));
        now = 10;
        second.take(APP, READ, -1);
        blocked("retryAfterMs=250", () -> first.take(APP, READ, -1));
        check(!Files.readString(dir.resolve("pace.json")).contains(APP));
        try (var channel = FileChannel.open(dir.resolve("pace.lock"), StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            blocked("retryAfterMs=250", () -> first.take(APP, STEP, -1));
        }
        Files.writeString(dir.resolve("pace.json"), "[9]");
        blocked("未执行", () -> second.take(OTHER, STEP, -1));
        Files.delete(dir.resolve("pace.json"));
    }

    public static final class Adapter {
        private ToLongFunction<Map<String,Object>> budget;
        public int apiVersion() { return 1; }
        public JSONArray tools() throws Exception {
            return new JSONArray().put(Schema.tool("change", "Change", ""));
        }
        public void bindActionBudget(ToLongFunction<Map<String,Object>> budget) { this.budget = budget; }
        public JSONObject call(String name, JSONObject args) throws Exception {
            long at = budget.applyAsLong(Map.of("package", APP, "kind", "STEP", "observed", -1L));
            return new JSONObject().put("at", at);
        }
    }

    private static void screens(ActionBudget first, ActionBudget second) throws Exception {
        now = 1000;
        int[] writes = {0};
        ScreenGuard screen = new ScreenGuard(first, (name, args) -> {
            if (name.equals("screen")) return new JSONObject().put("revision", "native").put("displayId", 0);
            if (name.equals("status")) return new JSONObject();
            check("native".equals(args.getString("revision")));
            writes[0]++;
            return new JSONObject().put("revision", "not-for-reuse");
        }, null, Set.of());
        Router router = new Router();
        Plugins.register(router, "sample", new Adapter(), "sample.adapter", second);
        var scoped = router.scopedHandlers().get("ext_sample");
        JSONObject old = screen.invoke("screen", target(APP));
        check(old.getString("navigationState").equals("READY") && !"native".equals(old.getString("revision")));
        now += 250;
        JSONObject fresh = screen.invoke("screen", target(APP));
        blocked("screen", () -> screen.invoke("click", use(old)));
        blocked("screen", () -> screen.invoke("back", use(fresh).put("package", OTHER)));
        blocked("screen", () -> screen.invoke("back", use(fresh).put("displayId", 7)));
        JSONObject written = screen.invoke("click", use(fresh));
        check(written.getString("navigationState").equals("VERIFY") && !written.has("revision"));
        blocked("screen", () -> screen.invoke("back", use(fresh)));
        blocked("retryAfterMs=3000", () -> scoped.call("ext_sample_change", new JSONObject()));
        now += 500;
        JSONObject before = screen.invoke("screen", target(APP));
        now += 2500;
        check(scoped.call("ext_sample_change", new JSONObject()).getLong("at") == now);
        now += 3000;
        blocked("其他操作", () -> screen.invoke("click", use(before)));
        blocked("screen", () -> screen.invoke("click", use(before)));
        JSONObject expired = screen.invoke("screen", target(APP));
        now += 45_000;
        blocked("screen", () -> screen.invoke("click", use(expired)));
        check(writes[0] == 1);
        check(screen.invoke("status", new JSONObject()).length() == 0);
        // A rate limit crosses reflection and the JSON-RPC envelope without becoming a generic failure.
        first.take(APP, STEP, -1);
        Rpc rpc = new Rpc(router, "test", "1", () -> false);
        String message = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"ext_sample_change\"}}";
        JSONObject error = rpc.dispatch(ByteBuffer.wrap(message.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .getJSONObject("result");
        check(error.getBoolean("isError") && error.toString().contains("retryAfterMs=3000"));
    }

    private static void busy(ActionBudget budget) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ScreenGuard gate = new ScreenGuard(budget, (name, args) -> {
            entered.countDown();
            if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError();
            return new JSONObject().put("revision", "native");
        }, null, Set.of());
        var read = new FutureTask<>(() -> gate.invoke("screen", target(OTHER)));
        new Thread(read).start();
        try {
            check(entered.await(1, TimeUnit.SECONDS));
            blocked("上一步", () -> gate.invoke("screen", target(APP)));
        } finally { release.countDown(); }
        check(read.get().has("revision"));
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("budget-test");
        try {
            ActionBudget first = new ActionBudget(() -> now, dir);
            ActionBudget second = new ActionBudget(() -> now, dir);
            limits(first, second, dir);
            screens(first, second);
            busy(first);
        } finally {
            Files.deleteIfExists(dir.resolve("pace.json"));
            Files.deleteIfExists(dir.resolve("pace.lock"));
            Files.delete(dir);
        }
        System.out.println("ActionBudgetTest OK (" + checks + " checks)");
    }
}
