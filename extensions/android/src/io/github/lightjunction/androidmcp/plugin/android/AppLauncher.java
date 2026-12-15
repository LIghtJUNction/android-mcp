// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Resolve launcher aliases explicitly so start cannot open an intent chooser. */
public final class AppLauncher {
    private static final String MAIN = "android.intent.action.MAIN";
    private static final String LAUNCHER = "android.intent.category.LAUNCHER";

    private AppLauncher() {}

    public static boolean interactive(Context shell) {
        PowerManager power = shell.getSystemService(PowerManager.class);
        KeyguardManager keyguard = shell.getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked() && !keyguard.isDeviceLocked();
    }

    public static String resolve(String pkg, String user) throws Exception {
        return component(pkg, run("/system/bin/cmd", "package", "resolve-activity", "--brief",
                "--user", user, "-a", MAIN, "-c", LAUNCHER, "-p", pkg));
    }

    static String component(String pkg, String output) {
        for (String line : output.split("\n")) {
            String activity = line.trim();
            if (activity.startsWith(pkg + "/") &&
                    activity.substring(pkg.length() + 1).matches("[.A-Za-z_$][.A-Za-z0-9_$]*"))
                return activity;
        }
        throw new IllegalStateException("未找到应用启动入口");
    }

    private static String run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            if (!process.waitFor(10, TimeUnit.SECONDS))
                throw new IllegalStateException("启动超时，请先核对前台应用");
            if (process.exitValue() != 0) throw new IllegalStateException("系统无法打开应用");
            StringBuilder output = new StringBuilder();
            for (String line; (line = reader.readLine()) != null; ) output.append(line.trim()).append('\n');
            return output.toString();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
