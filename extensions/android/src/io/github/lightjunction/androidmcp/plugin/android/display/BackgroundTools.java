// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import android.content.Context;
import io.github.lightjunction.androidmcp.core.control.Takeover;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.function.Supplier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONArray;
import org.json.JSONObject;

/** Allocate on demand, reusing idle drivers. Each authorized package owns at most one screen. */
public final class BackgroundTools implements AutoCloseable {
    private final Set<String> scope;
    private final Supplier<Driver.Background> factory;
    private final Slot first;
    private final ArrayList<Slot> slots = new ArrayList<>();
    private final ReentrantLock pool = new ReentrantLock(true);
    private final Map<String,ReentrantLock> queues = new HashMap<>();

    public interface SessionCheck { void require(String pkg) throws Exception; }
    private final TransferRequests transfers;
    private final SessionCheck session;

    public static BackgroundTools create(Context shell, boolean independent, Set<String> scope, SessionCheck session) {
        return new BackgroundTools(scope, () -> new AndroidDriver(shell, independent), session, Takeover::transfer);
    }

    BackgroundTools(Set<String> scope, Supplier<Driver.Background> factory, SessionCheck session, TransferRequests.Phone phone) {
        this.session = session;
        this.transfers = new TransferRequests(phone);
        this.scope = Set.copyOf(scope);
        this.factory = factory;
        first = new Slot(factory.get()); // schema and idle status only; no display or timer yet
        slots.add(first);
        for (String pkg : scope) queues.put(pkg,new ReentrantLock(true));
    }

    public boolean supports(String pkg) { return scope.contains(pkg); }
    public JSONArray tools() { return first.tools(); }

    public static final class Unavailable extends IllegalStateException {
        final String reason;
        Unavailable(String reason, String message) { super(message); this.reason = reason; }
    }

    /** Package routes the call. An explicit display ID is always a guard, never an allocation request. */
    public JSONObject call(String name, JSONObject args) throws Exception {
        first.validate(name, args);
        String pkg = args.optString("package");
        if (name.startsWith("transfer_")) return transfer(name,args);
        if ("status".equals(name)) {
            // Driver status can wait for a launch. Never hold the allocator while waiting.
            ArrayList<Slot> current;
            pool.lockInterruptibly();
            try { current = new ArrayList<>(slots); }
            finally { pool.unlock(); }
            return status(current, pkg, args.optInt("displayId",-1));
        }
        return routed(pkg,name,args,slot -> slot.dispatch(name,args));
    }

    // Re-enter the normal package queue on apply. Never hold a slot or create a
    // display while a person is considering a request on their phone.
    private JSONObject transfer(String name, JSONObject args) throws Exception {
        synchronized (transfers) {
            DisplayTools.checkActive();
            Takeover.check();
            if ("transfer_request".equals(name)) {
                String pkg = args.getString("package");
                if (!supports(pkg)) throw new IllegalArgumentException("未授权目标应用副屏");
                JSONObject existing = transfers.existing(pkg);
                if (existing != null) return existing;
                return routed(pkg,"start",args,slot -> {
                    session.require(pkg);
                    slot.requireFree();
                    return transfers.request(pkg,slot.driver.foregroundTask(pkg));
                });
            }
            String id = args.getString("id");
            if ("transfer_cancel".equals(name)) return transfers.cancel(id);
            JSONObject state = transfers.status(id);
            if (!"transfer_apply".equals(name) || !"approved".equals(state.optString("state"))) return state;
            TransferRequests.Request request = transfers.require(id);
            String pkg = request.pkg();
            return routed(pkg,"start",args,slot -> {
                session.require(pkg);
                slot.requireFree();
                if (!request.task().equals(slot.driver.foregroundTask(pkg))) {
                    transfers.cancel(id);
                    throw new IllegalStateException("主屏任务已变化，夺舍未执行");
                }
                DisplayTools.checkActive();
                Takeover.check();
                JSONObject consent = transfers.consume(id);
                if (!"consumed".equals(consent.optString("state"))) return consent;
                DisplayTools.checkActive();
                Takeover.check();
                return transfers.moved(request,slot.move(request));
            });
        }
    }

    /** Plugin retirement has already drained all in-flight calls. */
    @Override public void close() {
        synchronized (transfers) {
            transfers.retire();
            for (Slot slot : slots) {
                synchronized (slot.driver) {
                    try {
                        if (!slot.driver.runningPackage().isEmpty()) slot.driver.stop();
                    } catch (Exception ignored) { /* driver retains its timeout */ }
                }
            }
        }
    }

    private interface SlotCall { JSONObject run(Slot slot) throws Exception; }
    interface Observation { JSONObject read(AndroidDriver driver,int displayId) throws Exception; }
    JSONObject observe(JSONObject args,Observation read) throws Exception {
        String pkg=args.getString("package");
        int id=args.getInt("displayId");
        return routed(pkg,"screen",args,slot->{
            if (!(slot.driver instanceof AndroidDriver driver) || !pkg.equals(driver.runningPackage()) ||
                    id<=0 || driver.status().optInt("displayId",-1)!=id) throw wrongDisplay();
            return read.read(driver,id);
        });
    }

    private JSONObject routed(String pkg, String name, JSONObject args, SlotCall operation) throws Exception {
        ReentrantLock queue = queues.get(pkg);
        if (queue == null) throw new IllegalArgumentException("应用未在后台作用域内，请在插件管理中授权副屏应用");
        queue.lockInterruptibly();
        try { return runOnSlot(pkg,name,args.has("displayId"),operation); }
        finally { queue.unlock(); }
    }

    private JSONObject runOnSlot(String pkg, String name, boolean bound, SlotCall operation) throws Exception {
        Slot slot;
        pool.lockInterruptibly();
        try {
            DisplayTools.checkActive();
            Takeover.check();
            slot = select(pkg, name, bound);
            slot.pending = pkg;
        } finally { pool.unlock(); }
        try {
            // The driver's own timeout cannot retire the display between selection and action.
            synchronized (slot.driver) {
                DisplayTools.checkActive();
                return operation.run(slot);
            }
        } finally {
            pool.lock();
            try { slot.pending = null; }
            finally { pool.unlock(); }
        }
    }

    private Slot select(String pkg, String name, boolean bound) throws Exception {
        Slot free = null;
        boolean any = false;
        for (Slot slot : slots) {
            if (slot.pending != null) { any = true; continue; }
            String owner = slot.driver.runningPackage();
            if (pkg.equals(owner)) return slot;
            if (!owner.isEmpty()) any = true;
            else if (free == null) free = slot;
        }
        if (bound) throw wrongDisplay();
        if ("start".equals(name)) {
            if (free != null) return free;
            Driver.Background driver = factory.get();
            for (Slot slot : slots) if (slot.driver == driver)
                throw new IllegalStateException("副屏驱动不能重复");
            Slot created = new Slot(driver, first.tools());
            slots.add(created);
            return created;
        }
        if ("stop".equals(name) && !any) return free;
        throw new IllegalStateException("该应用没有活动副屏，请先调用 start");
    }

    private JSONObject status(ArrayList<Slot> current, String pkg, int id) throws Exception {
        JSONArray displays = new JSONArray();
        JSONObject selected = null;
        for (Slot slot : current) {
            if (slot.driver.runningPackage().isEmpty()) continue;
            JSONObject state = slot.driver.status();
            if (!state.getBoolean("running")) continue;
            displays.put(state);
            if (selected == null && (pkg.isEmpty() || pkg.equals(state.getString("package")))
                    && (id < 0 || id == state.getInt("displayId"))) selected = state;
        }
        if (id > 0 && selected == null) throw wrongDisplay();
        JSONObject base = selected != null ? selected : displays.length() == 0 ? first.driver.status() : displays.getJSONObject(0);
        JSONObject result = new JSONObject(base.toString()).put("scopeSize", scope.size())
                .put("capacity", scope.size()).put("activeCount", displays.length()).put("displays", displays);
        if (!pkg.isEmpty()) result.put("inScope", supports(pkg)).put("active", selected != null);
        return result;
    }

    private static IllegalStateException wrongDisplay() {
        return new IllegalStateException("副屏与应用不匹配或已失效，请重新查询 status");
    }

    private static final class Slot extends DisplayTools<Driver.Background> {
        String pending; // Only touched while holding the pool lock.
        private String generation = UUID.randomUUID().toString();

        Slot(Driver.Background driver) { super(driver); }
        Slot(Driver.Background driver, JSONArray catalog) { super(driver, catalog); }

        void requireFree() {
            if (!driver.runningPackage().isEmpty()) throw new IllegalStateException("该应用已有副屏，请先核对 status");
        }

        JSONObject move(TransferRequests.Request request) throws Exception {
            driver.moveForeground(request.pkg(),request.task());
            try {
                JSONObject state = driver.status();
                if (!state.getBoolean("running") || state.getInt("displayId") <= 0
                        || !request.pkg().equals(state.optString("package"))
                        || request.task().taskId() != state.optInt("transferredTaskId",-1)) throw wrongDisplay();
                generation = UUID.randomUUID().toString();
                return state.put("background",true);
            } catch (Exception error) {
                try { driver.stop(); } catch (Exception rollback) { error.addSuppressed(rollback); }
                throw error;
            }
        }

        JSONObject start(String pkg, boolean scheduled, int previousId) throws Exception {
            // startPackage refreshes the idle lease without relaunching an existing task.
            driver.startPackage(pkg, scheduled);
            JSONObject state = driver.status();
            int id = state.optInt("displayId", -1);
            if (!state.getBoolean("running") || id <= 0 || !pkg.equals(state.optString("package"))
                    || (previousId > 0 && id != previousId)) throw wrongDisplay();
            if (previousId < 0) generation = UUID.randomUUID().toString();
            return state.put("requested", true).put("background", true);
        }

        @Override JSONObject dispatch(String name, JSONObject args) throws Exception {
            String pkg = args.getString("package");
            JSONObject state = driver.status();
            boolean running = state.getBoolean("running");
            int id = running ? state.getInt("displayId") : -1;
            if ((running && (id <= 0 || !pkg.equals(state.getString("package"))))
                    || (args.has("displayId") && args.getInt("displayId") != id)) throw wrongDisplay();
            if ("start".equals(name)) return start(pkg, false, id);
            if ("stop".equals(name)) {
                if (running) driver.stop();
                return driver.status();
            }
            if (!running) throw wrongDisplay();
            Frame frame = driver.frame();
            if (frame.displayId != id) throw wrongDisplay();
            // Include the display lifetime even if Android reuses both display and window IDs.
            String revision = UUID.nameUUIDFromBytes((generation + frame.revision).getBytes(StandardCharsets.US_ASCII))
                    .toString().replace("-", "");
            JSONObject result=onScreen(name,args,frame,revision);
            return result.put("package", pkg).put("displayId", id).put("background", true);
        }

        @Override JSONObject specific(Frame frame, String name, JSONObject args) {
            throw new IllegalArgumentException("未知后台工具");
        }
    }
}
