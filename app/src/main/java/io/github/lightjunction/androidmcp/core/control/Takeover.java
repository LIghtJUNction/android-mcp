package io.github.lightjunction.androidmcp.core.control;

import android.app.ActivityManager;
import android.os.Bundle;
import android.os.Build;
import android.view.Surface;
import java.util.function.Consumer;
import android.content.Context;
import android.os.UserManager;
import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.Rpc;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static io.github.lightjunction.androidmcp.core.Schema.tool;

/** Shell side of the local handoff. The phone owns the grant, including across service restarts. */
public final class Takeover implements Rpc.Handler {
    private static volatile Takeover current;
    private static final ThreadLocal<Long> GRANT = new ThreadLocal<>();
    private final String owner = UUID.randomUUID().toString();
    private final Context shell;
    private final DisplayAudio audio;
    private final Map<Integer,String> displays = new ConcurrentHashMap<>();
    private final Map<Integer,Consumer<Surface>> outputs = new ConcurrentHashMap<>();
    private String previewTicket = "";
    private volatile int previewDisplay = -1;
    private volatile String viewer = "";
    private long attempted = -1;

    public Takeover(Context shell) {
        this.shell = shell;
        audio = new DisplayAudio(shell);
        current = this;
        Executors.newSingleThreadScheduledExecutor(r -> new Thread(r,"android-mcp-handoff"))
                .scheduleWithFixedDelay(this::poll,600,750,TimeUnit.MILLISECONDS);
    }

    @Override public JSONArray tools() throws JSONException {
        JSONArray list = new JSONArray().put(tool("status","查看手机控制权、通知权限和接管进度。手动接管或等待时不要操作，只有手机端能交还。",""))
                .put(tool("request","暂停自动操作并通知手机用户。message 简述需要协助的步骤，不要写入敏感信息。用户交还后重新读取页面，交还不代表同意提交。","!message"));
        if (Build.VERSION.SDK_INT >= 35) {
            list.put(tool("messages","读取当前副屏旁观者的留言与归一化标记。after 可传上次 next。实况期间主动轮询，标记不会执行点击。","!displayId:integer after:integer"));
            JSONObject reply = tool("reply","在所选实况会话回复旁观者。可附最多 8 个相对画面左上角的标记。请勿包含敏感内容。","!displayId:integer !session text markers:array");
            JSONObject scale = new JSONObject().put("type","number").put("minimum",0).put("maximum",1);
            reply.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("markers")
                    .put("maxItems",8).put("items",new JSONObject().put("type","object")
                            .put("properties",new JSONObject().put("x",scale).put("y",scale))
                            .put("required",new JSONArray().put("x").put("y")).put("additionalProperties",false));
            list.put(reply);
        }
        return list;
    }

    @Override public JSONObject call(String name, JSONObject args) throws Exception {
        if (name.equals("messages") || name.equals("reply")) {
            boolean send = name.equals("reply");
            Set<String> keys = send ? Set.of("displayId","session","text","markers") : Set.of("displayId","after");
            for (Iterator<String> it = args.keys(); it.hasNext();)
                if (!keys.contains(it.next())) throw new IllegalArgumentException("不支持该实况参数");
            if (!(args.opt("displayId") instanceof Integer id) || !displays.containsKey(id))
                throw new IllegalStateException("请通过 takeover_status 确认当前副屏");
            if ((args.has("after") && !(args.opt("after") instanceof Integer))
                    || (send && !(args.opt("session") instanceof String))
                    || (args.has("text") && !(args.opt("text") instanceof String))
                    || (args.has("markers") && !(args.opt("markers") instanceof JSONArray)))
                throw new IllegalArgumentException("请检查实况参数");
            check();
            JSONObject chat = rpc(name,new JSONObject(args.toString()).put("epoch",epoch()));
            check();
            return chat;
        }
        JSONObject state;
        if (name.equals("status") && args.length() == 0) state = status();
        else if (name.equals("request") && args.length() == 1 && args.opt("message") instanceof String text) {
            if (text.isBlank() || text.length() > 160 || text.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("请提供 1 至 160 字的单行提示");
            state = rpc("request",new JSONObject().put("message",text.trim()));
            if (!state.getBoolean("requests")) throw new IllegalStateException("请在手机上开启 Android MCP 接管请求通知");
        } else throw new IllegalArgumentException("请检查接管指令与参数");
        if (!state.has("displays")) state.put("displays",inventory());
        state.put("previewAttached",previewDisplay > 0 && previewDisplay == state.optInt("displayId",-1) && displays.containsKey(previewDisplay));
        if (state.getBoolean("previewAttached")) state.put("viewer",viewer);
        state.remove("owner");
        state.remove("until");
        state.remove("operationUntil");
        state.remove("movingUntil");
        return state;
    }

    private JSONObject rpc(String method, JSONObject args) {
        try {
            return ControlLink.call(method,args.put("owner",owner).toString());
        } catch (Exception e) {
            throw new IllegalStateException("无法读取手机控制权，已停止操作 ("+e.getClass().getSimpleName()+")",e);
        }
    }

    private JSONObject status() { return rpc("status",new JSONObject()); }

    private static void validate(JSONObject state) {
        if (!state.optBoolean("notifications"))
            throw new IllegalStateException("请先打开 Android MCP，允许操作状态通知");
        long epoch = state.optLong("epoch",-1);
        Long expected = GRANT.get();
        if (!ControlState.AUTO.equals(state.optString("mode")) || epoch < 0 || expected != null && expected != epoch)
            throw new Paused();
        GRANT.set(epoch);
    }

    public static final class Paused extends IllegalStateException {
        Paused() { super("控制权已变更。请等待手机端交还，再重新读取页面"); }
    }

    public static void check() {
        if (current != null) validate(current.status());
    }

    public static long epoch() { return GRANT.get() == null ? -1 : GRANT.get(); }
    public static void clear() { GRANT.remove(); }
    public static Runnable guarded(Runnable task) {
        Long captured = GRANT.get();
        return () -> {
            GRANT.set(captured);
            try { task.run(); } finally { clear(); }
        };
    }

    public void begin(String name, JSONObject params) throws Exception {
        clear();
        if (name.startsWith("location_") || name.startsWith("virtual_camera_")) {
            if (name.endsWith("_status") || name.endsWith("_stop") || name.equals("virtual_camera_frame")) return;
            String label = switch (name) {
                case "location_get" -> "读取手机定位";
                case "location_set_enabled" -> "切换手机定位";
                case "location_mock" -> "模拟 GPS 定位";
                case "virtual_camera_set_source" -> "切换虚拟摄像头输入";
                default -> "使用虚拟摄像头";
            };
            int ttl = Math.max(5,Math.min(300,params.optInt("durationSec",60)));
            announce("Android MCP · " + label,-1,ttl*1000L);
            return;
        }
        if (name.startsWith("guide_") || name.startsWith("takeover_") || name.equals("accessibility_status") || name.equals("plugin_list")) return;
        if (name.startsWith("accessibility_")) {
            String command = name.substring("accessibility_".length());
            AccessTools.validate(command, params);
            announce(accessLabel(command, params.optString("package","")), -1, 45_000);
            return;
        }
        String target = name.startsWith("ext_") ? name.split("_",3)[1] : "Android MCP";
        int id = -1;
        String action = switch (name.substring(name.lastIndexOf('_')+1)) {
            case "screen", "review" -> "查看页面";
            case "input", "draft" -> "编辑内容";
            case "swipe" -> "滚动页面";
            case "click", "tap" -> "点击控件";
            case "start" -> "打开应用";
            case "back" -> "返回";
            case "publish" -> "提交任务";
            default -> "执行操作";
        };
        announce(target + " · " + action,id,id > 0 ? 300_000 : 45_000);
    }

    static String accessLabel(String command, String pkg) {
        if (command.equals("apps")) return "无障碍 · 查看应用范围";
        if (command.equals("set")) return "无障碍 · 管理应用范围";
        String action = switch (command) {
            case "screen" -> "查看页面";
            case "click" -> "点击控件";
            case "input" -> "编辑内容";
            case "scroll" -> "滚动页面";
            case "back" -> "返回";
            default -> throw new IllegalArgumentException("未知无障碍操作");
        };
        return app(pkg) + " · 无障碍" + action;
    }

    public long sensorGrant() {
        Long previous=GRANT.get();
        try { validate(status()); return epoch(); }
        finally { if (previous==null) clear(); else GRANT.set(previous); }
    }

    public JSONObject location(String name, JSONObject args) throws Exception {
        JSONObject result=rpc("location",new JSONObject().put("name",name).put("args",args).put("epoch",epoch()));
        if (result.has("locationError")) throw new IllegalStateException(result.getString("locationError"));
        return result;
    }

    public JSONObject guide(String name, JSONObject args) throws Exception {
        GuideTools.validate(name,args);
        JSONObject state = status();
        if (!name.equals("status")) validate(state);
        JSONObject result = rpc("guide",new JSONObject().put("name",name).put("args",args)
                .put("epoch",state.getLong("epoch")));
        if (result.has("guideError")) throw new IllegalStateException(result.getString("guideError"));
        if (!name.equals("status")) check();
        return result;
    }

    public JSONObject accessibility(String name, JSONObject args) throws Exception {
        if (Build.VERSION.SDK_INT < 31) throw new IllegalStateException("无障碍控制需要 Android 12 或更高版本");
        AccessTools.validate(name, args);
        boolean status = "status".equals(name);
        if (!status) {
            if (epoch() < 0) throw new Paused();
            if (!AccessTools.management(name)) FocusedWindow.requireOrdinary(args.getString("package"));
        }
        JSONObject result;
        try {
            result = ControlLink.call("access", new JSONObject().put("name",name).put("args",args)
                    .put("owner",owner).put("epoch",epoch()).toString());
        } catch (Exception failure) {
            throw new IllegalStateException("无法确认无障碍操作结果，请先核对手机页面",failure);
        }
        if (result.has("accessError")) throw new IllegalStateException(result.getString("accessError"));
        if ("screen".equals(name)) {
            FocusedWindow.requireOrdinary(args.getString("package"));
            check();
        }
        return result;
    }

    private static String app(String pkg) {
        return switch (pkg) {
            case "" -> "Android MCP";
            default -> pkg;
        };
    }

    private JSONArray inventory() throws JSONException {
        JSONArray items = new JSONArray();
        for (var entry : new TreeMap<>(displays).entrySet()) {
            items.put(new JSONObject().put("displayId",entry.getKey())
                    .put("package",entry.getValue()).put("label",app(entry.getValue())));
        }
        return items;
    }

    private void announce(String label, int id, long ttl) throws JSONException {
        JSONObject data = new JSONObject().put("label",label).put("displayId",id).put("ttl",ttl)
                .put("displays",inventory());
        if (GRANT.get()!=null) data.put("epoch",epoch());
        validate(rpc("activity",data));
    }

    public static void opened(int id,String pkg,long ttl,Consumer<Surface> output) throws Exception {
        if (current == null) return;
        current.outputs.put(id,output);
        current.displays.put(id,pkg);
        current.audio.opened(id,pkg);
        current.announce(app(pkg) + " · 后台操作",id,ttl);
    }

    public static void closed(int id) {
        if (current == null || current.displays.remove(id) == null) return;
        current.outputs.remove(id);
        current.audio.closed(id);
        Long previous = GRANT.get();
        try {
            JSONObject state = current.status();
            if (current.owner.equals(state.optString("owner"))
                    && id == state.optInt("operationDisplayId",state.optInt("displayId",-1))) {
                var next = new TreeMap<>(current.displays).entrySet().stream().findFirst();
                if (next.isPresent()) current.announce(app(next.get().getValue()) + " · 副屏", next.get().getKey(),300_000);
                else current.announce("",-1,0);
            }
        } catch (Exception ignored) { /* expiration cannot release a manual grant */ }
        finally { GRANT.set(previous); current.inventoryDirty = true; }
    }

    private void bind(int id,String ticket,Surface surface) {
        try {
            if (previewDisplay == id && previewTicket.equals(ticket)) return;
            Consumer<Surface> previous = outputs.get(previewDisplay);
            if (previous != null) previous.accept(null);
            previewTicket = "";
            previewDisplay = -1;
            Consumer<Surface> next = outputs.get(id);
            if (next != null && !ticket.isEmpty() && surface != null && surface.isValid()) {
                next.accept(surface);
                previewTicket = ticket;
                previewDisplay = id;
            }
        } finally { if (surface != null) surface.release(); }
    }

    private volatile boolean inventoryDirty;

    private void poll() {
        if (displays.isEmpty() && !inventoryDirty) return;
        inventoryDirty = false;
        audio.poll();
        try {
            Bundle response = ControlLink.exchange("poll",new JSONObject().put("owner",owner)
                    .put("displays",inventory())
                    .put("ticket",previewTicket).toString());
            JSONObject state = new JSONObject(response.getString("state"));
            bind(state.optInt("displayId",-1),response.getString("ticket",""),response.getParcelable("surface"));
            viewer = response.getString("viewer","") + " " + response.getInt("width") + "x"
                    + response.getInt("height") + (response.getBoolean("drawn") ? " drawn" : " waiting");
            if (!state.optBoolean("transferring") || !owner.equals(state.optString("owner"))) return;
            int id = state.getInt("displayId");
            long epoch = state.getLong("epoch");
            if (epoch == attempted) return;
            attempted = epoch;
            boolean moved = false;
            try {
                moved = move(id,epoch);
                if (moved) audio.closed(id);
            }
            finally { rpc("moved",new JSONObject().put("epoch",epoch).put("success",moved)); }
        } catch (Exception ignored) {
            inventoryDirty = true;
            try { bind(-1,"",null); } catch (RuntimeException closed) { /* display released */ }
        }
    }

    private int task(int id, String pkg) throws Exception {
        int found = -1;
        for (ActivityManager.RunningTaskInfo t : shell.getSystemService(ActivityManager.class).getRunningTasks(64)) {
            if (!t.isVisible() || t.getClass().getField("displayId").getInt(t) != id
                    || t.getClass().getField("userId").getInt(t) != 0 || t.topActivity == null
                    || !pkg.equals(t.topActivity.getPackageName()) || t.baseActivity == null
                    || !pkg.equals(t.baseActivity.getPackageName())) continue;
            if (found != -1) return -1;
            found = t.taskId;
        }
        return found;
    }

    // Only the local user's authenticated button can produce a transfer ticket.
    private boolean move(int id, long epoch) throws Exception {
        String pkg = displays.get(id);
        if (id <= 0 || pkg == null) return false;
        int task = task(id,pkg);
        if (task < 0 || task(0,pkg) >= 0) return false;
        JSONObject now = status();
        if (!now.getBoolean("transferring") || now.getLong("epoch") != epoch || !owner.equals(now.getString("owner"))
                || !DeviceState.interactive(shell) || !shell.getSystemService(UserManager.class).isUserForeground()
                || !pkg.equals(displays.get(id)) || task != task(id,pkg)) return false;
        Process p = new ProcessBuilder("/system/bin/cmd","activity","display","move-stack",
                Integer.toString(task),"0").redirectErrorStream(true).start();
        try {
            if (!p.waitFor(3,TimeUnit.SECONDS) || p.exitValue()!=0) return false;
        } finally { if (p.isAlive()) p.destroyForcibly(); }
        for (int i=0;i<8;i++) {
            if (task(0,pkg)==task) return true;
            Thread.sleep(150);
        }
        return false;
    }
}
