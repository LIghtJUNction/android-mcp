package io.github.lightjunction.androidmcp.core.control;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.UserManager;
import io.github.lightjunction.androidmcp.core.DeviceState;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Runs in the APK process. Commit a change before acknowledging or notifying. */
final class ControlStore {
    private static final Rooms rooms = new Rooms(SystemClock::elapsedRealtime);

    /** No messages, marks, session IDs or unread counters are written to SharedPreferences. */
    static final class Rooms {
        private final LongSupplier clock;
        private final Map<Integer,Room> open = new HashMap<>();

        Rooms(LongSupplier clock) { this.clock = clock; }

        private static final class Room {
            final String pkg, owner;
            final long epoch;
            final LiveConversation live;
            long lastUserMessage;

            Room(ControlState state, int id, LongSupplier clock) {
                pkg = state.screen(id).pkg();
                owner = state.owner;
                epoch = state.epoch;
                live = new LiveConversation(clock);
            }

            boolean matches(ControlState state, int id) {
                return epoch == state.epoch && owner.equals(state.owner)
                        && state.screen(id) != null && pkg.equals(state.screen(id).pkg());
            }
        }

        void sync(ControlState state) {
            open.entrySet().removeIf(entry -> {
                Room room = entry.getValue();
                if (state.until > 0 && ControlState.AUTO.equals(state.mode)
                        && room.matches(state, entry.getKey())) return false;
                room.live.clear();
                return true;
            });
        }

        private Room room(ControlState state, int id) {
            sync(state);
            if (state.screen(id) == null || state.until <= 0 || !ControlState.AUTO.equals(state.mode))
                throw new IllegalStateException("实况对话已结束或暂停");
            return open.computeIfAbsent(id, key -> new Room(state,key,clock));
        }

        JSONObject read(ControlState state, int id, long after) throws JSONException {
            Room room = room(state,id);
            JSONObject result = room.live.read(id,state.owner,state.epoch,after);
            if (result.getLong("next") == 0) room.lastUserMessage = 0;
            return result;
        }

        JSONObject post(ControlState state, int id, String session, String role, String text, JSONArray marks)
                throws JSONException {
            Room room = room(state,id);
            JSONObject result = room.live.post(id,state.owner,state.epoch,session,role,text,marks);
            if ("user".equals(role)) room.lastUserMessage = result.getLong("next");
            return result;
        }

        long last(int id) {
            Room room = open.get(id);
            return room == null ? 0 : room.lastUserMessage;
        }
    }

    private static boolean exists(Context c, int id) {
        if (id <= 0 || android.os.Build.VERSION.SDK_INT < 35) return false;
        DisplayManager manager = c.getSystemService(DisplayManager.class);
        UserManager user = c.getSystemService(UserManager.class);
        KeyguardManager lock = c.getSystemService(KeyguardManager.class);
        return manager != null && manager.getDisplay(id) != null && user != null && user.isUserForeground()
                && lock != null && !lock.isDeviceLocked();
    }

    private static boolean available(Context c, ControlState state, int displayId) {
        return state.screen(displayId) != null && state.until > 0 && !state.owner.isEmpty()
                && DeviceState.interactive(c) && ControlNotice.available(c,false) && exists(c,displayId);
    }

    private static ControlState active(Context c, int displayId, boolean local) {
        ControlState state = load(c);
        if (!ControlState.AUTO.equals(state.mode) || (local && state.display != displayId)
                || !available(c,state,displayId))
            throw new IllegalStateException("实况对话已结束或暂停");
        return state;
    }

    static synchronized JSONObject conversation(Context c, int displayId) throws JSONException {
        return rooms.read(active(c,displayId,true),displayId,0);
    }

    static synchronized JSONObject speak(Context c, int displayId, String session, String text, JSONArray markers)
            throws JSONException {
        return rooms.post(active(c,displayId,true),displayId,session,"user",text,markers);
    }

    private static JSONObject chat(Context c, String method, JSONObject data) throws JSONException {
        int display = data.getInt("displayId");
        ControlState state = active(c,display,false);
        if (!state.owner.equals(data.getString("owner")) || state.epoch != data.optLong("epoch",state.epoch))
            throw new IllegalStateException("实况会话已变更");
        if (method.equals("messages")) return rooms.read(state,display,data.optLong("after",0));
        return rooms.post(state,display,data.getString("session"),"assistant",
                data.optString("text",""),data.optJSONArray("markers"));
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("control",Context.MODE_PRIVATE);
    }

    private static ControlState load(Context c) {
        try {
            ControlState state = new ControlState(new JSONObject(prefs(c).getString("state","{}")),SystemClock.elapsedRealtime());
            rooms.sync(state);
            return state;
        } catch (JSONException e) { throw new IllegalStateException("控制状态不可用",e); }
    }

    static synchronized Bundle read(Context c) {
        ControlState state = load(c);
        Bundle out = new Bundle();
        out.putString("mode",state.mode);
        out.putString("label",state.label);
        out.putString("message",state.message);
        out.putString("detail",state.detail);
        out.putLong("epoch",state.epoch);
        out.putBoolean("active",state.until > 0);
        out.putBoolean("transferring",state.movingUntil > 0);
        out.putLong("ttl",Math.max(1,state.until - SystemClock.elapsedRealtime()));
        out.putInt("displayId",state.display);
        out.putInt("operationDisplayId",state.operationDisplay);
        out.putLong("previewGeneration",state.previewGeneration);
        out.putBoolean("pinned",state.pinned);
        ControlState.Screen[] list = state.screens();
        int[] ids = new int[list.length];
        String[] labels = new String[list.length];
        for (int i=0; i<list.length; i++) {
            ids[i] = list[i].id();
            labels[i] = list[i].label();
        }
        out.putIntArray("displayIds",ids);
        out.putStringArray("displayLabels",labels);
        return out;
    }

    private static void save(Context c, ControlState state) {
        try {
            if (!prefs(c).edit().putString("state",state.json().toString()).commit())
                throw new IllegalStateException("无法保存控制状态");
        } catch (JSONException e) { throw new IllegalStateException(e); }
        rooms.sync(state);
        TransferConsent.changed(c,state);
        GuideController.changed(state);
        ControlNotice.render(c,read(c));
    }

    static synchronized boolean select(Context c, int displayId, long expectedEpoch) {
        return select(c,displayId,expectedEpoch,-1);
    }

    static synchronized boolean select(Context c, int displayId, long expectedEpoch, long expectedGeneration) {
        ControlState state = load(c);
        if ((expectedGeneration >= 0 && expectedGeneration != state.previewGeneration)
                || !available(c,state,displayId == -1 ? state.display : displayId)
                || !state.select(displayId,expectedEpoch,SystemClock.elapsedRealtime())) return false;
        save(c,state);
        return true;
    }

    static synchronized void take(Context c, long epoch) { take(c,epoch,-1); }
    static synchronized void take(Context c, long epoch, int expectedDisplay) {
        if (!DeviceState.interactive(c)) return;
        ControlState state = load(c);
        int target = available(c,state,expectedDisplay) ? expectedDisplay : -1;
        if (state.local(true,epoch,SystemClock.elapsedRealtime(),target)) save(c,state);
    }

    static synchronized void resume(Context c, long epoch) {
        if (!DeviceState.interactive(c)) return;
        ControlState state = load(c);
        if (state.local(false,epoch,SystemClock.elapsedRealtime())) save(c,state);
    }

    static synchronized boolean permitsTransfer(Context c, TransferLedger.Key key) {
        ControlState state = load(c);
        return ControlState.AUTO.equals(state.mode) && state.epoch == key.epoch()
                && state.movingUntil == 0 && (state.until <= 0 || key.owner().equals(state.owner));
    }

    private static final String GUIDE = "Android MCP · 屏幕引导";

    static synchronized void checkGuide(Context c, String owner, long epoch, int ttl) {
        ControlState state = load(c);
        state.check(epoch);
        if (owner.isBlank() || (state.until > 0 && !owner.equals(state.owner)))
            throw new IllegalStateException("请在当前控制会话使用引导");
        // Do not replace another operation, unpin a preview or extend a virtual display.
        if (ttl <= 0 || state.screens().length != 0 || state.until > 0 && !GUIDE.equals(state.label)) return;
        long now = SystemClock.elapsedRealtime();
        if (state.until >= now+ttl) return;
        try {
            JSONObject activity = new JSONObject().put("owner",owner).put("epoch",epoch)
                    .put("label",GUIDE).put("displayId",-1).put("ttl",ttl);
            if (state.update("activity",activity,now)) save(c,state);
        } catch (JSONException invalid) { throw new IllegalStateException(invalid); }
    }

    static synchronized void endGuide(Context c, String owner, long epoch) {
        ControlState state = load(c);
        if (state.epoch != epoch || !state.owner.equals(owner) || !GUIDE.equals(state.label)
                || !ControlState.AUTO.equals(state.mode) || state.screens().length != 0) return;
        try {
            JSONObject end = new JSONObject().put("owner",owner).put("epoch",epoch)
                    .put("label","").put("displayId",-1).put("ttl",0);
            if (state.update("activity",end,SystemClock.elapsedRealtime())) save(c,state);
        } catch (JSONException invalid) { throw new IllegalStateException(invalid); }
    }

    static synchronized JSONObject call(Context c, String method, JSONObject data) throws JSONException {
        if (method.equals("messages") || method.equals("reply")) return chat(c,method,data);
        ControlState state = load(c);
        boolean enabled = ControlNotice.available(c,false);
        boolean urgent = ControlNotice.available(c,true);
        if ((!method.equals("activity") || enabled) && (!method.equals("request") || urgent)
                && state.update(method,data,SystemClock.elapsedRealtime())) save(c,state);
        boolean caller = state.owner.equals(data.optString("owner"));
        JSONObject result = state.json().put("notifications",enabled).put("requests",urgent)
                .put("lastUserMessage",caller ? rooms.last(state.display) : 0);
        JSONArray displays = result.getJSONArray("displays");
        if (caller) {
            for (int i=0; i<displays.length(); i++) {
                JSONObject screen = displays.getJSONObject(i);
                screen.put("lastUserMessage",rooms.last(screen.getInt("displayId")));
            }
        } else result.put("displays",new JSONArray());
        return result;
    }

    /** Selection, ownership and the surface ticket are resolved under the same lock. */
    static synchronized JSONObject poll(Context c, JSONObject data, Bundle result) throws JSONException {
        JSONObject state = call(c,"poll",data);
        int id = state.getInt("displayId");
        result.putLong("previewGeneration",state.getLong("previewGeneration"));
        if (state.getString("owner").equals(data.getString("owner"))
                && data.optLong("epoch",state.getLong("epoch")) == state.getLong("epoch")
                && !ControlState.MANUAL.equals(state.getString("mode")) && state.getBoolean("active")
                && state.getBoolean("notifications") && exists(c,id))
            PreviewSurface.supply(c,result,id,data.optString("ticket"));
        return state;
    }
}
