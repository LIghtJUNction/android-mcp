package io.github.lightjunction.androidmcp.core.control;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Main-thread state only. No question or reply is serialized into the persistent control state. */
final class GuideSession {
    private static final int KEEP_MS = 120000;
    private final LongSupplier clock;
    private final ArrayDeque<Long> shown = new ArrayDeque<>();
    private final LinkedHashMap<String,Result> recent = new LinkedHashMap<>();
    private record Result(long until, JSONObject data) {}
    private record Question(String id, long until, JSONArray options, boolean multiple) {}
    private Question pending;
    private String owner;
    private long epoch;

    GuideSession(LongSupplier clock) { this.clock = clock; }

    String owner() { return owner; }
    long epoch() { return epoch; }

    boolean belongs(String caller, long grant) {
        return caller.equals(owner) && epoch == grant;
    }

    void bind(String caller, long grant) {
        if (caller.isBlank() || grant < 0) throw new IllegalArgumentException("无效的控制端");
        if (owner != null && !belongs(caller,grant))
            throw new IllegalStateException("其他控制端正在引导");
        owner = caller;
        epoch = grant;
    }

    void reset() {
        pending = null;
        recent.clear();
        owner = null;
        // Rate limits survive handoffs.
    }

    void reserve() {
        long now = clock.getAsLong();
        while (!shown.isEmpty() && now - shown.getFirst() >= 60000) shown.removeFirst();
        long ready = shown.isEmpty() ? now : shown.getLast() + 3000;
        if (shown.size() >= 15) ready = Math.max(ready,shown.getFirst()+60000);
        if (now < ready) throw new IllegalStateException("请稍后再显示引导 (retryAfterMs="+(ready-now)+")");
        shown.addLast(now);
    }

    boolean waiting() { return pending != null; }
    boolean retained() { return waiting() || !recent.isEmpty(); }

    long deadline() {
        long next = waiting() ? pending.until : Long.MAX_VALUE;
        for (Result value : recent.values()) next = Math.min(next,value.until);
        return next;
    }

    void expire() throws JSONException {
        long now = clock.getAsLong();
        recent.values().removeIf(r -> r.until <= now);
        if (pending != null && pending.until <= now) finish("expired",new JSONObject());
    }

    JSONObject start(JSONObject args) throws JSONException {
        expire();
        if (waiting()) throw new IllegalStateException("已有待答问题，请先等待用户或撤回");
        int timeout = args.optInt("timeoutMs",GuideTools.QUESTION_MS);
        String id = UUID.randomUUID().toString().replace("-","");
        pending = new Question(id,clock.getAsLong()+timeout,args.optJSONArray("options"),args.optBoolean("multiple"));
        return status(id,false);
    }

    JSONObject status(String id, boolean cancel) throws JSONException {
        expire();
        if (pending != null && pending.id.equals(id)) {
            if (cancel) finish("cancelled",new JSONObject());
            else return new JSONObject().put("id",id).put("status","pending")
                    .put("remainingMs",Math.max(0,pending.until-clock.getAsLong()));
        }
        Result result = recent.get(id);
        if (result == null) throw new IllegalArgumentException("该问题不存在或答复已清除");
        return new JSONObject(result.data.toString());
    }

    // There is deliberately no remote answer operation. Only the local dialog calls this.
    void answer(String id, String text, boolean[] checked) throws JSONException {
        expire();
        if (pending == null || !pending.id.equals(id)) return;
        JSONObject data = new JSONObject();
        if (pending.options == null) {
            if (text == null || text.isBlank() || text.length() > GuideTools.MAX_ANSWER)
                throw new IllegalArgumentException("答复长度无效");
            data.put("text",text.trim());
        } else {
            if (checked == null || checked.length != pending.options.length()) throw new IllegalArgumentException();
            JSONArray indices = new JSONArray(), values = new JSONArray();
            for (int i=0;i<checked.length;i++) if (checked[i]) {
                indices.put(i);
                values.put(pending.options.getString(i).trim());
            }
            if (indices.length() == 0 || !pending.multiple && indices.length() != 1)
                throw new IllegalArgumentException("请选择答案");
            data.put("indices",indices).put("choices",values);
        }
        finish("answered",data);
    }

    private void finish(String state, JSONObject data) throws JSONException {
        if (recent.size() == 8) recent.remove(recent.keySet().iterator().next());
        recent.put(pending.id,new Result(clock.getAsLong()+KEEP_MS,
                data.put("id",pending.id).put("status",state)));
        pending = null;
    }
}
