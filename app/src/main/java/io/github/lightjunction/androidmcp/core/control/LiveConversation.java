package io.github.lightjunction.androidmcp.core.control;

import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Local annotations on a live preview. No screen buffers or interaction commands are stored. */
final class LiveConversation {
    private static final long IDLE_MS = TimeUnit.MINUTES.toMillis(20);
    private final LongSupplier clock;
    private final ArrayDeque<JSONObject> messages = new ArrayDeque<>();
    private int displayId;
    private long epoch, lastActivity, next;
    private String owner, session;

    LiveConversation() {
        this(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    LiveConversation(LongSupplier clock) { this.clock = clock; }

    synchronized void clear() {
        messages.clear();
        session = owner = null;
        next = 0;
        displayId = -1;
    }

    private boolean current(int display, String caller, long grant, long now) {
        if (display <= 0 || caller == null || caller.isBlank() || grant < 0)
            throw new IllegalArgumentException("需要活动副屏和有效控制权");
        if (session != null && (now < lastActivity || now - lastActivity >= IDLE_MS)) clear();
        return session != null && display == displayId && caller.equals(owner) && grant == epoch;
    }

    synchronized JSONObject read(int displayId, String owner, long epoch, long after) throws JSONException {
        if (after < 0) throw new IllegalArgumentException("消息序号不能为负数");
        long now = clock.getAsLong();
        if (!current(displayId, owner, epoch, now)) {
            clear();
            this.displayId = displayId;
            this.owner = owner;
            this.epoch = epoch;
            session = UUID.randomUUID().toString();
            lastActivity = now;
        }
        // Polling an idle preview must not retain its conversation indefinitely.
        JSONArray result = new JSONArray();
        for (JSONObject message : messages) {
            if (message.getLong("id") > after) result.put(new JSONObject(message.toString()));
        }
        return new JSONObject().put("displayId", displayId).put("session", session)
                .put("next", next).put("messages", result);
    }

    synchronized JSONObject post(int displayId, String owner, long epoch, String session,
                                 String role, String text, JSONArray marks) throws JSONException {
        long now = clock.getAsLong();
        if (!current(displayId, owner, epoch, now) || !this.session.equals(session))
            throw new IllegalStateException("实况会话已变更，请重新读取");
        if (!"user".equals(role) && !"assistant".equals(role))
            throw new IllegalArgumentException("消息角色无效");
        if (text == null) text = "";
        if (text.codePointCount(0, text.length()) > 500)
            throw new IllegalArgumentException("消息最多 500 字");
        JSONArray points = new JSONArray();
        if (marks != null) {
            if (marks.length() > 8) throw new IllegalArgumentException("最多标记 8 个位置");
            for (int i = 0; i < marks.length(); i++) {
                Object value = marks.opt(i);
                if (!(value instanceof JSONObject point) || point.length() != 2)
                    throw new IllegalArgumentException("标记只接受 x 和 y");
                points.put(new JSONObject().put("x", coordinate(point.opt("x")))
                        .put("y", coordinate(point.opt("y"))));
            }
        }
        if (text.isBlank() && points.length() == 0)
            throw new IllegalArgumentException("请填写消息或标记位置");

        JSONObject message = new JSONObject().put("id", next + 1).put("role", role)
                .put("text", text).put("markers", points);
        if (messages.size() == 24) messages.removeFirst();
        messages.addLast(message);
        next++;
        lastActivity = now;
        return read(displayId, owner, epoch, 0);
    }

    private static double coordinate(Object value) {
        if (value instanceof Number number) {
            double position = number.doubleValue();
            if (position >= 0 && position <= 1) return position;
        }
        throw new IllegalArgumentException("坐标应为 0 到 1 之间的数字");
    }
}
