package io.github.lightjunction.androidmcp.core;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.PowerManager;

public final class DeviceState {
    public static boolean interactive(Context shell) {
        PowerManager power = shell.getSystemService(PowerManager.class);
        KeyguardManager keyguard = shell.getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked();
    }

}
