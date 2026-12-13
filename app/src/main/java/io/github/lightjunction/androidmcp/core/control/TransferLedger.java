package io.github.lightjunction.androidmcp.core.control;

/** Ephemeral, single-use consent. Callers serialize on the same lock as local takeover. */
final class TransferLedger {
    static final long WAIT_MS = 120_000L, APPLY_MS = 45_000L;
    record Key(String id, String owner, long epoch, String pkg, int taskId, int userId) {
        Key {
            if (id == null || !id.matches("[a-f0-9]{32}") || owner == null || owner.isBlank()
                    || owner.length() > 128 || epoch < 0 || taskId <= 0 || userId != 0 || pkg == null
                    || pkg.length() > 255 || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))
                throw new IllegalArgumentException("无效的夺舍请求");
        }
    }
    record Result(String state, long expiresInMs) {
        Result(String state) { this(state,0); }
    }

    private Key key;
    private String state = "unknown";
    private String grant;
    private long deadline;
    private long nextPrompt;

    Key key() { return key; }
    boolean live() { return state.equals("pending") || state.equals("approved"); }

    private Result end(String terminal) {
        state = terminal;
        grant = null;
        deadline = 0;
        return new Result(terminal);
    }

    void invalidate() {
        if (live()) end("expired");
    }

    void refresh(long now, boolean valid, String currentGrant) {
        if (live() && (!valid || now >= deadline || !grant.equals(currentGrant))) invalidate();
    }

    Result request(Key target, String currentGrant, boolean auto, boolean denied, long now) {
        if (target.equals(key)) return handle("status",target,now);
        if (denied || currentGrant == null || currentGrant.isEmpty()) return new Result("denied");
        if (live() || (!auto && now < nextPrompt)) return new Result("busy");
        key = target;
        grant = currentGrant;
        state = auto ? "approved" : "pending";
        deadline = now + (auto ? APPLY_MS : WAIT_MS);
        if (!auto) nextPrompt = now + 5_000L;
        return handle("status",target,now);
    }

    boolean decide(Key expected, boolean approved, long now) {
        if (expected == null || key != expected || !state.equals("pending")) return false;
        if (now >= deadline) { invalidate(); return false; }
        if (approved) {
            state = "approved";
            deadline = now + APPLY_MS;
        } else end("denied");
        return true;
    }

    Result handle(String action, Key target, long now) {
        if (!target.equals(key)) return new Result("unknown");
        if (live() && now >= deadline) invalidate();
        if (action.equals("cancel") && live()) return end("cancelled");
        if (action.equals("consume") && state.equals("approved")) {
            // Never return the same success on a second delivery, even after a lost response.
            end("unknown");
            return new Result("consumed");
        }
        if (!action.equals("consume") && !action.equals("status") && !action.equals("cancel"))
            throw new IllegalArgumentException("未知操作");
        return new Result(state, live() ? deadline-now : 0);
    }
}
