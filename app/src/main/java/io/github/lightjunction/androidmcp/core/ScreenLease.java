package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.os.PowerManager;

/** Extend an active foreground session without waking or unlocking the phone. */
final class ScreenLease {
    private static final long TIMEOUT_MS = 120_000L;
    private final Context shell;
    private PowerManager.WakeLock lock;

    ScreenLease(Context shell) { this.shell = shell; }

    static boolean foreground(String name) {
        if (name == null) return false;
        return switch (name) {
            case "accessibility_screen", "accessibility_click", "accessibility_input",
                 "accessibility_scroll", "accessibility_back" -> true;
            default -> false;
        };
    }

    @SuppressWarnings("deprecation")
    synchronized void touch(String name) {
        if (!foreground(name)) return;
        try {
            PowerManager power = shell.getSystemService(PowerManager.class);
            if (!DeviceState.interactive(shell)) return;
            if (lock == null) {
                PowerManager.WakeLock next = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                        "android-mcp:foreground");
                next.setReferenceCounted(false);
                lock = next;
            }
            // Non-reference-counted acquisition replaces the previous timeout.
            lock.acquire(TIMEOUT_MS);
        } catch (RuntimeException unavailable) {
            // Power management is optional and must never block a tool invocation.
        }
    }
}
