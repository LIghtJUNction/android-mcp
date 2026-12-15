// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import java.util.UUID;
import org.json.JSONObject;

/** Serialized by BackgroundTools. Only the phone decides policy, authentication and expiry. */
final class TransferRequests {
    interface Phone {
        JSONObject call(JSONObject args) throws Exception;
        default long epoch() { return Takeover.epoch(); }
    }
    record Request(String id, String pkg, Driver.Background.Foreground task, long epoch) {}
    private final Phone phone;
    private Request active;
    private JSONObject receipt;

    TransferRequests(Phone phone) { this.phone = phone; }

    private static JSONObject state(String id, String value) throws Exception {
        return new JSONObject().put("id",id).put("state",value);
    }

    private JSONObject exchange(Request r,String action) throws Exception {
        if (r.epoch() != phone.epoch()) return state(r.id(),"expired");
        JSONObject response = phone.call(new JSONObject().put("action",action).put("id",r.id())
                .put("package",r.pkg()).put("taskId",r.task().taskId()).put("userId",0));
        if (r.epoch() != phone.epoch()) return state(r.id(),"expired");
        if (!r.id().equals(response.opt("id"))) throw new IllegalStateException("夺舍请求不匹配");
        String value = response.getString("state");
        if (!value.matches("pending|approved|denied|expired|cancelled|busy|unknown")
                && !(action.equals("consume") && value.equals("consumed")))
            throw new IllegalStateException("夺舍授权状态无效");
        JSONObject result = state(r.id(),value).put("package",r.pkg()).put("taskId",r.task().taskId());
        if (response.has("expiresInMs")) result.put("expiresInMs",response.getLong("expiresInMs"));
        if (response.has("notified")) result.put("notified",response.getBoolean("notified"));
        return result;
    }

    private JSONObject remember(Request r, JSONObject result) throws Exception {
        if (result.getString("state").matches("pending|approved")) active = r;
        else {
            active = null;
            receipt = new JSONObject(result.toString());
        }
        return result;
    }

    JSONObject existing(String pkg) throws Exception {
        if (active == null) return null;
        boolean same = active.pkg().equals(pkg);
        JSONObject current = status(active.id());
        // Deliver a recent denial or expiry to the same caller instead of immediately re-prompting.
        if (same) return current;
        if (active != null) return new JSONObject().put("state","busy");
        return null;
    }

    JSONObject request(String pkg, Driver.Background.Foreground task) throws Exception {
        if (active != null || task == null || task.taskId() <= 0 || task.token() == null || phone.epoch() < 0)
            throw new IllegalStateException("未能核对主屏任务与控制权");
        Request r = new Request(UUID.randomUUID().toString().replace("-",""),pkg,task,phone.epoch());
        return remember(r,exchange(r,"request"));
    }

    JSONObject status(String id) throws Exception {
        if (active != null && active.id().equals(id)) return remember(active,exchange(active,"status"));
        if (receipt != null && id.equals(receipt.opt("id"))) return new JSONObject(receipt.toString());
        return state(id,"unknown");
    }

    Request require(String id) {
        if (active == null || !active.id().equals(id)) throw new IllegalStateException("夺舍请求已失效");
        return active;
    }

    JSONObject cancel(String id) throws Exception {
        if (active == null || !active.id().equals(id)) return status(id);
        Request r = active;
        active = null;
        return remember(r,exchange(r,"cancel"));
    }

    JSONObject consume(String id) throws Exception {
        Request r = require(id);
        // Losing the Binder reply cannot turn into a second attempt. Do not
        // retain a reusable reference to the original window after consumption.
        active = null;
        JSONObject response = exchange(r,"consume");
        if (!"consumed".equals(response.getString("state"))) return remember(r,response);
        receipt = state(id,"consumed");
        return response;
    }

    JSONObject moved(Request r, JSONObject display) throws Exception {
        display.put("id",r.id()).put("state","moved").put("taskId",r.task().taskId());
        receipt = state(r.id(),"moved").put("package",r.pkg()).put("taskId",r.task().taskId())
                .put("displayId",display.getInt("displayId"));
        return display;
    }

    void retire() {
        try {
            if (active != null) cancel(active.id());
        } catch (Exception ignored) { /* the phone also expires abandoned requests */ }
        finally { active = null; receipt = null; }
    }
}
