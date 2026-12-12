package io.github.lightjunction.androidmcp.core.control;

import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Shared by every client. Only the APK's private controls can return a paused grant. */
final class ControlState {
    static final String AUTO = "auto", WAITING = "waiting", MANUAL = "manual";
    String mode = AUTO, label = "", message = "", detail = "", owner = "";
    long epoch, until, movingUntil, previewGeneration;
    int display = -1, operationDisplay = -1;
    boolean pinned;
    record Screen(int id, String pkg, String label) {}
    private final Map<Integer,Screen> displays = new TreeMap<>();
    private long operationUntil;

    ControlState(JSONObject stored, long now) {
        mode = stored.optString("mode", AUTO);
        epoch = stored.optLong("epoch");
        label = stored.optString("label");
        message = stored.optString("message");
        detail = stored.optString("detail");
        owner = stored.optString("owner");
        display = stored.optInt("displayId",-1);
        operationDisplay = stored.optInt("operationDisplayId",display);
        previewGeneration = stored.optLong("previewGeneration");
        pinned = stored.optBoolean("pinned");
        until = stored.optLong("until");
        operationUntil = stored.optLong("operationUntil",until);
        movingUntil = stored.optLong("movingUntil");
        if (movingUntil != 0 && (movingUntil <= now || movingUntil > now + 9000)) {
            movingUntil = 0;
            detail = "自动操作已暂停。未能确认页面转移，请手动打开应用。";
        }
        if (until <= now || until > now + 330_000 || owner.isEmpty()) {
            expire();
        } else {
            try {
                displays.putAll(inventory(stored, display, label));
                if (!displays.containsKey(display)) { display = -1; pinned = false; }
                if (operationUntil <= now) clearOperation();
            } catch (IllegalArgumentException invalid) {
                expire();
            }
        }
    }

    Screen screen(int id) { return displays.get(id); }
    Screen[] screens() { return displays.values().toArray(new Screen[0]); }

    private static Map<Integer,Screen> inventory(JSONObject data, int legacy, String label) {
        Map<Integer,Screen> result = new TreeMap<>();
        if (!data.has("displays")) {
            // Allow an older service to report just its single active screen.
            if (legacy > 0) result.put(legacy,new Screen(legacy,"",label));
            return result;
        }
        JSONArray list = data.optJSONArray("displays");
        if (list == null || list.length() > 32) throw new IllegalArgumentException("副屏清单无效");
        for (int i=0; i<list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null || !(entry.opt("displayId") instanceof Integer id) || id <= 0
                    || !(entry.opt("package") instanceof String pkg) || pkg.length() > 255
                    || !(entry.opt("label") instanceof String title) || title.length() > 256
                    || result.put(id,new Screen(id,pkg,title)) != null)
                throw new IllegalArgumentException("副屏清单无效");
        }
        return result;
    }

    private void clearOperation() {
        operationDisplay = -1;
        operationUntil = 0;
        if (AUTO.equals(mode)) label = "";
    }

    private void expire() {
        clearOperation();
        until = 0;
        display = -1;
        pinned = false;
        displays.clear();
    }

    JSONObject json() throws JSONException {
        JSONArray list = new JSONArray();
        for (Screen screen : displays.values())
            list.put(new JSONObject().put("displayId",screen.id).put("package",screen.pkg).put("label",screen.label));
        return new JSONObject().put("mode",mode).put("epoch",epoch).put("label",label)
                .put("message",message).put("detail",detail).put("owner",owner)
                .put("displayId",display).put("displays",list).put("pinned",pinned)
                .put("operationDisplayId",operationDisplay).put("operationUntil",operationUntil)
                .put("previewGeneration",previewGeneration).put("until",until).put("movingUntil",movingUntil)
                .put("transferring",movingUntil > 0).put("active",until > 0);
    }

    void check(long expected) {
        if (!AUTO.equals(mode) || expected != epoch)
            throw new IllegalStateException("控制权已变更，请等待手机端交还后重新读取页面");
    }

    boolean select(int id, long expected, long now) {
        if (!AUTO.equals(mode) || expected != epoch || movingUntil != 0 || owner.isEmpty()
                || until <= now || (id == -1 ? !pinned : !displays.containsKey(id))) return false;
        int next = id == -1 ? operationDisplay : id;
        if (display != next) previewGeneration++;
        display = next;
        pinned = id != -1;
        return true;
    }

    boolean local(boolean take, long expected, long now) {
        return local(take,expected,now,display);
    }

    boolean local(boolean take, long expected, long now, int expectedDisplay) {
        if (expected != epoch || movingUntil != 0) return false;
        if (take) {
            if (MANUAL.equals(mode)) return false;
            mode = MANUAL;
            if (display > 0 && display == expectedDisplay && displays.containsKey(display) && until > now)
                movingUntil = now + 9000;
            else expire();
            detail = movingUntil == 0 ? "自动操作已暂停" : "正在将副屏移到手机";
        } else {
            if (AUTO.equals(mode)) return false;
            mode = AUTO;
            label = message = detail = owner = "";
            expire();
        }
        epoch++;
        previewGeneration++;
        return true;
    }

    private void choose(Map<Integer,Screen> next, int desired, boolean follow) {
        Screen previous = displays.get(display);
        boolean retained = previous != null && next.containsKey(display)
                && previous.pkg.equals(next.get(display).pkg);
        displays.clear();
        displays.putAll(next);
        if (!retained) pinned = false;
        if (!pinned && (follow || !retained)) display = desired;
        if (!displays.containsKey(display)) display = -1;
        if (previous == null ? display > 0 : !retained || previous.id != display) previewGeneration++;
    }

    /** Inventory refresh never takes ownership, extends the lease or authorizes a transfer. */
    private boolean poll(String caller, JSONObject data, long now) {
        if (!owner.equals(caller) || until <= now || !data.has("displays")
                || data.optLong("epoch",epoch) != epoch || MANUAL.equals(mode)) return false;
        Map<Integer,Screen> next = inventory(data,-1,"");
        if (displays.equals(next)) return false;
        boolean ended = operationDisplay > 0 && !next.containsKey(operationDisplay);
        int fallback = -1;
        if (AUTO.equals(mode) && display > 0 && !next.isEmpty())
            fallback = next.containsKey(operationDisplay) ? operationDisplay : next.keySet().iterator().next();
        choose(next,fallback,false);
        if (ended) clearOperation();
        if (displays.isEmpty()) until = operationUntil;
        return true;
    }

    boolean update(String method, JSONObject data, long now) throws JSONException {
        String caller = data.getString("owner");
        if (caller.isBlank()) throw new IllegalArgumentException("控制端无效");
        switch (method) {
            case "status": return false;
            case "poll": return poll(caller,data,now);
            case "activity":
                if (!AUTO.equals(mode) || data.optLong("epoch",epoch) != epoch) return false;
                String action = data.getString("label");
                int target = data.getInt("displayId");
                long ttl = Math.max(0,Math.min(320_000,data.getLong("ttl")));
                Map<Integer,Screen> next = inventory(data,target,action);
                if (target > 0 && !next.containsKey(target)) throw new IllegalArgumentException("操作副屏已关闭");
                if (!owner.equals(caller)) {
                    expire();
                    owner = caller;
                    previewGeneration++;
                }
                if (ttl == 0) {
                    expire();
                    previewGeneration++;
                    return true;
                }
                choose(next,target,true);
                label = action;
                operationDisplay = target;
                operationUntil = now + ttl;
                until = next.isEmpty() ? operationUntil : Math.max(until,operationUntil);
                return true;
            case "request":
                if (!AUTO.equals(mode)) return false;
                message = data.getString("message");
                mode = WAITING;
                epoch++;
                previewGeneration++;
                return true;
            case "moved":
                if (movingUntil == 0 || !owner.equals(caller) || data.getLong("epoch") != epoch) return false;
                movingUntil = 0;
                detail = data.getBoolean("success") ? "页面已移到手机" : "操作已暂停，未能转移页面，请手动打开应用";
                expire();
                previewGeneration++;
                return true;
            default: throw new IllegalArgumentException("未知控制指令");
        }
    }
}
