// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Shared by all active displays for this plugin. */
public final class DisplayHub {
    private DisplayHub() {}
    public static final Object AUTOMATION = new Object();
    private static final Map<String,Object> owners = new HashMap<>();
    private static final Set<Object> clients = new HashSet<>();
    private static UiAutomation connection;
    private static Object selected;
    private static boolean expanded;

    // Rate is fixed for a virtual display's lifetime. Never resize an existing editor.
    public static synchronized int reserve(String pkg, Object owner) {
        if (owners.putIfAbsent(pkg, owner) != null) return 0;
        return switch (owners.size()) { case 1 -> 24; case 2 -> 15; default -> 12; };
    }

    public static synchronized void release(String pkg, Object owner) { owners.remove(pkg, owner); }

    public static UiAutomation select(Context shell, Object owner, String pkg, boolean full) {
        if (!Thread.holdsLock(AUTOMATION)) throw new IllegalStateException("副屏操作未同步");
        if (selected == owner && expanded == full) return connection;
        try {
            if (connection == null) {
                Object link = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
                connection = UiAutomation.class.getConstructor(Context.class,
                        Class.forName("android.app.IUiAutomationConnection")).newInstance(shell, link);
                UiAutomation.class.getMethod("connect", int.class).invoke(connection,
                        UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            }
            selected = null;
            AccessibilityServiceInfo info = connection.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            if (full) info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            else info.flags &= ~AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            info.flags &= ~AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            info.packageNames = new String[]{pkg};
            connection.setServiceInfo(info);
            clients.add(owner);
            expanded = full;
            selected = owner;
            return connection;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            detach(owner);
            throw new IllegalStateException("无法连接系统自动化服务。若其他工具正在使用，请结束对应会话后再试", failure);
        }
    }

    public static void detach(Object owner) {
        synchronized (AUTOMATION) {
            clients.remove(owner);
            if (selected == owner) selected = null;
            if (clients.isEmpty() && connection != null) {
                try { UiAutomation.class.getMethod("disconnect").invoke(connection); }
                catch (ReflectiveOperationException | RuntimeException ignored) { }
                connection = null;
            }
        }
    }
}
