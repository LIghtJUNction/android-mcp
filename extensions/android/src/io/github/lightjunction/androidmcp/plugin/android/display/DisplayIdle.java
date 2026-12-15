// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

/** Per-display inactivity measured with elapsedRealtime, including time asleep. */
final class DisplayIdle {
    private static final long MANUAL_MS = 300_000, SCHEDULED_MS = 45_000;
    private long lastUse;
    private long timeout = MANUAL_MS;

    void start(long now, boolean scheduled) {
        timeout = scheduled ? SCHEDULED_MS : MANUAL_MS;
        touch(now);
    }

    void touch(long now) { lastUse = now; }
    long timeoutMs() { return timeout; }
    long idleMs(long now) { return Math.max(0, now - lastUse); }
    long remainingSeconds(long now) { return (Math.max(0, timeout - idleMs(now)) + 999) / 1000; }
    boolean expired(long now) { return idleMs(now) >= timeout; }
    boolean detach(long now) { return idleMs(now) >= 12_000; }
}
