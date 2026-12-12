package io.github.lightjunction.androidmcp.core.control;

/** Uptime, not wall time. Refreshes and remote work are not local interactions. */
final class StandbyTimer {
    private long timeout, since = -1;

    void configure(boolean enabled, long timeoutMillis) {
        timeout = enabled && timeoutMillis > 0 ? timeoutMillis : 0;
        since = -1;
    }

    boolean enabled() { return timeout > 0; }

    void interact(long now) {
        if (since >= 0) since = now;
    }

    boolean due(boolean eligible, long now) {
        if (!eligible || !enabled()) {
            since = -1;
            return false;
        }
        if (since < 0 || now < since) since = now;
        return now - since >= timeout;
    }
}
