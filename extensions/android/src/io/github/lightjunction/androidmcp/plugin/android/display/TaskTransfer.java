// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningTaskInfo;
import android.content.Context;
import android.view.Display;
import io.github.lightjunction.androidmcp.plugin.android.display.Driver.Background.Foreground;

import java.lang.reflect.Method;

/** Android shell adapter. Only task metadata is examined on the primary display. */
final class TaskTransfer {
    private static final int FULLSCREEN = 1, STANDARD = 1;
    private static final int MOVE_TO_PRIMARY = 1; // WindowManager.REMOVE_CONTENT_MODE_MOVE_TO_PRIMARY
    private final ActivityManager tasks;
    private final int scanSize;
    private final String pkg;
    private final Foreground expected;
    private final int destination;
    private final Object service;
    private final Method move;

    TaskTransfer(Context context, int scanSize, String pkg, Foreground expected, int destination)
            throws ReflectiveOperationException, InterruptedException {
        this.tasks = context.getSystemService(ActivityManager.class);
        this.scanSize = scanSize;
        this.pkg = pkg;
        this.expected = expected;
        this.destination = destination;
        if (destination <= Display.DEFAULT_DISPLAY) throw changed();
        // Check the effective window-manager policy as well as the requested display flags.
        // This guarantees a non-destructive fallback if our process dies during a transfer.
        Object wm = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null);
        Method removal = Class.forName("android.view.IWindowManager").getMethod("getRemoveContentMode", int.class);
        // DisplayManager may return before WM has registered the new display. Only wait for
        // UNDEFINED, never alter a system policy or proceed without an affirmative check.
        Object mode = removal.invoke(wm,destination);
        for (int i=0; Integer.valueOf(0).equals(mode) && i<12; i++) {
            Thread.sleep(80);
            mode = removal.invoke(wm,destination);
        }
        if (!Integer.valueOf(MOVE_TO_PRIMARY).equals(mode))
            throw new IllegalStateException("系统不能在副屏关闭时保留原任务，未移动");
        service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        move = Class.forName("android.app.IActivityTaskManager")
                .getMethod("moveRootTaskToDisplay", int.class, int.class);
    }

    private static IllegalStateException changed() {
        return new BackgroundTools.Unavailable("transfer_changed", "应用、任务或屏幕已变化，请重新核对");
    }

    private static int display(RunningTaskInfo task) throws ReflectiveOperationException {
        return task.getClass().getField("displayId").getInt(task);
    }

    private static boolean top(RunningTaskInfo task, String pkg) {
        return task.topActivity != null && pkg.equals(task.topActivity.getPackageName());
    }

    private static boolean base(RunningTaskInfo task, String pkg) {
        return task.baseActivity != null && pkg.equals(task.baseActivity.getPackageName());
    }

    private static Foreground identity(RunningTaskInfo task, String pkg) throws ReflectiveOperationException {
        Class<?> type = task.getClass();
        if (task.taskId <= 0 || !task.isRunning || !base(task,pkg) || !top(task,pkg)
                || type.getField("userId").getInt(task) != 0)
            throw changed();
        Object token = type.getField("token").get(task);
        if (token == null) throw changed();
        // WindowContainerToken equality compares the real task's Binder across samples.
        return new Foreground(task.taskId,token);
    }

    // Some ROMs cache other apps as visible fullscreen tasks behind the focused app.
    // A second target task or another focused task is ambiguous. Never ignore either.
    static boolean candidate(boolean match, boolean focused, boolean haveTarget) {
        if (!match && !focused) return false;
        if (!match || !focused || haveTarget) throw changed();
        return true;
    }

    static Foreground primary(ActivityManager tasks, String pkg, int scanSize) {
        if (tasks.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE)
            throw new IllegalStateException("请先退出屏幕固定模式");
        try {
            Foreground found = null;
            for (RunningTaskInfo task : tasks.getRunningTasks(scanSize)) {
                if (!task.isVisible()) continue;
                if (display(task) != Display.DEFAULT_DISPLAY) {
                    if (top(task,pkg) || base(task,pkg)) throw changed();
                    continue;
                }
                Class<?> type = task.getClass();
                if (!candidate(top(task,pkg) || base(task,pkg),type.getField("isFocused").getBoolean(task),
                        found != null)) continue;
                if (type.getField("parentTaskId").getInt(task) != -1
                        || !Integer.valueOf(FULLSCREEN).equals(type.getMethod("getWindowingMode").invoke(task))
                        || !Integer.valueOf(STANDARD).equals(type.getMethod("getActivityType").invoke(task)))
                    throw new IllegalStateException("夺舍仅支持主屏当前聚焦的全屏普通应用");
                found = identity(task,pkg);
            }
            if (found == null) throw changed();
            return found;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("系统无法验证主屏任务，未移动",error);
        }
    }

    int taskId() { return expected.taskId(); }

    void moveOnce() throws ReflectiveOperationException {
        for (RunningTaskInfo item : tasks.getRunningTasks(scanSize))
            if (display(item) == destination) throw changed();
        if (!expected.equals(primary(tasks,pkg,scanSize))) throw changed();
        move.invoke(service, taskId(), destination);
    }

    // The same package can launch an unrelated task. Its controls are not covered by this grant.
    void requireVisible() {
        try {
            boolean verified = false;
            for (RunningTaskInfo task : tasks.getRunningTasks(scanSize)) {
                if (display(task) != destination || !task.isVisible()) continue;
                if (verified || !expected.equals(identity(task,pkg))) throw changed();
                verified = true;
            }
            if (!verified) throw new AndroidDriver.WaitingForWindows();
        } catch (ReflectiveOperationException error) { throw changed(); }
    }

    boolean attached() {
        try {
            for (RunningTaskInfo task : tasks.getRunningTasks(scanSize)) {
                if (task.taskId == taskId() && display(task) == destination)
                    return expected.token().equals(task.getClass().getField("token").get(task));
            }
        } catch (ReflectiveOperationException ignored) { }
        return false;
    }

    /** A local takeover can already have brought this task back. Do not touch it twice. */
    void restore() {
        try {
            for (RunningTaskInfo task : tasks.getRunningTasks(scanSize)) {
                if (task.taskId != taskId() || display(task) != destination) continue;
                if (expected.equals(identity(task,pkg))) move.invoke(service,taskId(),Display.DEFAULT_DISPLAY);
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Platform.close() releases only a verified MOVE_TO_PRIMARY display.
        }
    }
}
