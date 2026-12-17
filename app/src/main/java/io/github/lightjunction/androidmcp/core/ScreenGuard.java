package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import static io.github.lightjunction.androidmcp.core.ActionBudget.Kind.*;

/** One current page per foreground controller or legacy plugin. Never queue a stale action. */
final class ScreenGuard implements Router.Call {
    private record Page(String app, String target, int display, long epoch, long at, String nativeId, String ticket) {}
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ActionBudget budget;
    private final Router.Call delegate;
    private final String plugin;
    private final Set<String> pageTools;
    private Page page;

    ScreenGuard(ActionBudget budget, Router.Call delegate, String plugin, Set<String> pageTools) {
        this.budget = budget;
        this.delegate = delegate;
        this.plugin = plugin;
        this.pageTools = pageTools;
    }

    @Override public JSONObject invoke(String name, JSONObject args) throws Exception {
        if (name.equals("status") || plugin == null && (name.equals("apps") || name.equals("set")))
            return delegate.invoke(name, args);
        if (!busy.compareAndSet(false, true))
            throw new NavigationFailure(NavigationFailure.Code.CONTROL_BUSY);
        try {
            return run(name, args);
        } finally { busy.set(false); }
    }

    // A stale adapter revision must not override a negative observation.
    static boolean unavailable(JSONObject page) {
        if (page.has("ready") && !Boolean.TRUE.equals(page.opt("ready"))) return true;
        return switch (page.optString("pageState")) {
            case "no_controls", "waiting_for_window", "waiting_for_results", "unstable", "ambiguous" -> true;
            default -> false;
        };
    }

    private JSONObject run(String name, JSONObject args) throws Exception {
        String target = args.optString("package", "");
        // Legacy APKs have no trusted per-operation target declaration. Use their installed
        // package for accounting so changing arguments or group aliases can't reset the limit.
        String app = plugin == null ? target : plugin;
        long epoch = Takeover.epoch();
        if ("screen".equals(name)) {
            page = null;
            long at = budget.take(app, READ, -1);
            JSONObject result = delegate.invoke(name, args);
            if (unavailable(result) || !(result.opt("revision") instanceof String id) || id.isBlank()) {
                result.remove("revision");
                return result.put("navigationState", "NEED_READ");
            }
            String ticket = UUID.randomUUID().toString().replace("-", "");
            page = new Page(app, target, result.optInt("displayId", 0), epoch, at, id, ticket);
            return new JSONObject(result.toString()).put("revision", ticket).put("navigationState", "READY");
        }
        if (plugin != null && !pageTools.contains(name)) {
            page = null;
            if (!name.equals("stop") && !name.equals("cancel"))
                budget.take(app, name.equals("start") ? LAUNCH : STEP, -1);
            return delegate.invoke(name, args);
        }
        Page saved = page;
        if (saved == null || !app.equals(saved.app) || !target.equals(saved.target) || epoch != saved.epoch
                || !saved.ticket.equals(args.opt("revision")) || budget.now() - saved.at >= 45_000
                || args.has("displayId") && saved.display != args.optInt("displayId", -1))
            throw new NavigationFailure(args.isNull("revision")
                    ? NavigationFailure.Code.SCREEN_REQUIRED : NavigationFailure.Code.STALE_REVISION);
        page = null; // Timeouts and failures can have side effects, so don't allow retries.
        budget.take(app, STEP, saved.at);
        JSONObject original = new JSONObject(args.toString()).put("revision", saved.nativeId);
        JSONObject result = delegate.invoke(name, original);
        result.remove("revision");
        return result.put("navigationState", "VERIFY");
    }
}
