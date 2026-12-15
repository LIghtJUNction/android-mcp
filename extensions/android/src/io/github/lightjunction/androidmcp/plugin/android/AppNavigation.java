// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import org.json.JSONObject;

/** One visible slice of one display authorizes one step within the same local grant. */
final class AppNavigation {
    private static final long FRESH_MS = 45_000;
    private final AppPace pace;
    private final HashMap<String,Page> pages = new HashMap<>();
    private final HashSet<String> running = new HashSet<>();

    interface Call { JSONObject invoke(String name, JSONObject args) throws Exception; }

    private record Page(int display, long epoch, long readAt, String revision, String ticket,
                        ObservedControls controls) {
        Integer move(String name, JSONObject args) throws org.json.JSONException {
            Integer index = controls.resolve(name,args);
            return switch (name) {
                case "click","tap","back","swipe" ->
                        Objects.hash(display,revision,name.equals("tap") ? "click" : name,index);
                default -> null;
            };
        }
    }

    AppNavigation(AppPace pace) { this.pace = pace; }

    JSONObject manage(String name, JSONObject args, Call operation) throws Exception {
        if (name.startsWith("transfer_")) {
            JSONObject result = operation.invoke(name,args);
            if ("transfer_apply".equals(name) && "moved".equals(result.optString("state"))) {
                synchronized (this) { pages.remove(result.getString("package")); }
            }
            return result;
        }
        if ("status".equals(name)) return operation.invoke(name,args);
        if (!"start".equals(name) && !"stop".equals(name)) throw new IllegalArgumentException("未知副屏操作");
        String pkg = args.getString("package");
        if ("start".equals(name)) pace.take(pkg,AppPace.Kind.READ);
        synchronized (this) { pages.remove(pkg); }
        return operation.invoke(name,args);
    }

    // KernelPages has verified the device grant and charged the shared action budget.
    JSONObject checkedBackground(String name, JSONObject args, Call operation) throws Exception {
        if (args.getInt("displayId")<=0 || !name.matches("screen|click|tap|input|back|swipe"))
            throw new IllegalArgumentException("请核对操作与副屏编号");
        String pkg=args.getString("package");
        synchronized (this) {
            if (!running.add(pkg)) throw new IllegalStateException("该应用正在执行上一步，请稍后重新读取页面");
        }
        try {
            long epoch = Takeover.epoch();
            if (name.equals("screen")) {
                long at = pace.now();
                synchronized (this) { pages.remove(pkg); }
                JSONObject result = operation.invoke(name,args);
                if (result.getInt("displayId") != args.getInt("displayId") ||
                        !pkg.equals(result.getString("package")) || epoch != Takeover.epoch())
                    throw new IllegalStateException("副屏已变化，请重新读取");
                String revision = result.getString("revision");
                String ticket = UUID.randomUUID().toString().replace("-","");
                Page page = new Page(result.getInt("displayId"),epoch,at,revision,ticket,new ObservedControls(result));
                synchronized (this) {
                    pages.values().removeIf(p -> at-p.readAt>=FRESH_MS);
                    pages.put(pkg,page);
                }
                return new JSONObject(result.toString()).put("revision",ticket).put("navigationState","READY");
            }
            if (pkg.equals("com.tencent.mm"))
                throw new IllegalStateException("该应用需要专用插件的预览和确认流程");
            Page page;
            synchronized (this) {
                page=pages.get(pkg);
                if (page==null || !page.ticket.equals(args.opt("revision")) || page.epoch!=epoch
                        || pace.now()-page.readAt>=FRESH_MS || page.display!=args.getInt("displayId"))
                    throw new IllegalStateException("请先读取同一应用和副屏的最新页面");
                pages.remove(pkg); // Even a timed-out action may already have taken effect.
            }
            JSONObject original = new JSONObject(args.toString()).put("revision",page.revision);
            pace.move(pkg,page.readAt,page.move(name,args),true);
            JSONObject result = operation.invoke(name,original);
            result.remove("revision");
            return result.put("navigationState","VERIFY");
        } finally {
            synchronized (this) { running.remove(pkg); }
        }
    }
}
