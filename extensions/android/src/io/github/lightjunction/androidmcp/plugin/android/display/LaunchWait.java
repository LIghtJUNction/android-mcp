// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

/** Poll the original launch only. Leave room inside the 30 s RPC timeout for cleanup. */
final class LaunchWait {
    private static final long LIMIT_MS = 24_000;
    private final long started;
    private int delay = 100;

    LaunchWait(long started) { this.started = started; }

    long next(long now, boolean noWindows) {
        long remaining = LIMIT_MS - (now - started);
        if (remaining <= 0) return 0;
        if (!noWindows) delay = 180;
        int wait = delay;
        if (noWindows) delay = Math.min(640, delay * 2);
        return Math.min(wait, remaining);
    }
}
