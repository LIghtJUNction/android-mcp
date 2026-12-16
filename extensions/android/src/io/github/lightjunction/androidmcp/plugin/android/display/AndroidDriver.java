// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;
import io.github.lightjunction.androidmcp.core.PluginEnvironment;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.UserManager;
import io.github.lightjunction.androidmcp.plugin.android.AppLauncher;
import io.github.lightjunction.androidmcp.plugin.android.AppPace;
import android.graphics.Rect;
import android.os.Build;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;


/** Only the secondary display owned by this process can be an input target. */
final class AndroidDriver implements Driver.Background {
    private String targetPackage;
    private static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1);
    static {
        TIMER.setRemoveOnCancelPolicy(true);
        TIMER.setKeepAliveTime(15, TimeUnit.SECONDS);
        TIMER.allowCoreThreadTimeOut(true);
    }
    private final Context context;
    private final boolean independent;
    private final DisplayIdle idle = new DisplayIdle();
    private Platform display;
    private TaskTransfer transfer;
    private ScheduledFuture<?> expiry;
    private int registered = -1;
    private Frame latest;
    private final ArrayList<AccessibilityNodeInfo> handles = new ArrayList<>();
    private final ArrayList<AccessibilityNodeInfo> actions = new ArrayList<>();
    private int visited, visible, protectedNodes, differentOwner;
    static final class NoControls extends IllegalStateException {
        NoControls(String reason) { super(reason); }
    }

    AndroidDriver(Context context, boolean independent) {
        this.targetPackage = "";
        this.independent = independent;
        this.context = context;
    }

    private synchronized void expire() {
        if (display == null) return;
        long now = SystemClock.elapsedRealtime();
        try {
            if (idle.expired(now) || !display.valid() || !AppLauncher.interactive(context)
                    || (transfer != null && !transfer.attached())) stop();
            else if (idle.detach(now) && display.connected()) detach();
        } catch (RuntimeException unavailable) {
            // A failed system call must not leave a live display with a cancelled timer.
            if (display != null) stop();
        }
    }

    @Override public synchronized String runningPackage() {
        return display == null ? "" : targetPackage;
    }

    // A display can stay allocated after the user has moved its task away.
    private Boolean taskVisible() {
        if(display==null)return null;
        try {
            int id=display.id();
            for(ActivityManager.RunningTaskInfo task:context.getSystemService(ActivityManager.class)
                    .getRunningTasks(64+PluginEnvironment.scope().size())) {
                if(!task.isVisible() || task.getClass().getField("displayId").getInt(task)!=id)continue;
                return task.topActivity!=null && targetPackage.equals(task.topActivity.getPackageName());
            }
        } catch (ReflectiveOperationException | RuntimeException unavailable) { return false; }
        return false;
    }

    @Override public synchronized JSONObject status() throws Exception {
        if (display != null && (!display.valid() || (transfer != null && !transfer.attached()))) stop();
        long now = SystemClock.elapsedRealtime();
        int state = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getState();
        return new JSONObject().put("package", targetPackage)
                .put("transferredTaskId", transfer == null ? null : Integer.valueOf(transfer.taskId()))
                .put("primaryDisplay", state == Display.STATE_ON ? "ON" : state == Display.STATE_OFF ? "OFF"
                        : state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND ? "DOZE" : "OTHER")
                .put("independent", independent).put("connected", display != null && display.connected())
                .put("taskVisible",taskVisible())
                .put("requestedFps", display == null ? 0 : display.requestedFps)
                .put("width", display == null ? 0 : display.layout.width())
                .put("height", display == null ? 0 : display.layout.height())
                .put("densityDpi", display == null ? 0 : display.layout.densityDpi())
                .put("running", display != null).put("displayId", display == null ? -1 : display.id())
                .put("interactive", context.getSystemService(PowerManager.class).isInteractive())
                .put("locked", context.getSystemService(KeyguardManager.class).isDeviceLocked())
                .put("idleTimeoutSeconds", idle.timeoutMs() / 1000)
                .put("idleSeconds", display == null ? 0 : idle.idleMs(now) / 1000)
                .put("remainingSeconds", display == null ? 0 : idle.remainingSeconds(now));
    }

    @Override public synchronized void startPackage(String pkg, boolean scheduled) throws Exception {
        checkLock();
        if (display != null) {
            if (scheduled || !pkg.equals(targetPackage))
                throw new BackgroundTools.Unavailable("skipped_busy", "副屏已占用");
            roots();
            idle.start(SystemClock.elapsedRealtime(), false);
            return;
        }
        checkApplication(pkg);
        targetPackage = pkg;
        idle.start(SystemClock.elapsedRealtime(), scheduled);
        launch();
    }

    private void checkApplication(String pkg) throws Exception {
        if (Build.VERSION.SDK_INT < 35) throw new IllegalStateException("副屏需要 Android 15 或更高版本");
        if (!PluginEnvironment.scope().contains(pkg)) throw new IllegalStateException("目标应用未获授权");
        ApplicationInfo info = context.getPackageManager().getApplicationInfo(pkg, 0);
        if (!info.enabled || info.uid < 10000 || (info.flags & (ApplicationInfo.FLAG_SYSTEM
                | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 || pkg.equals("io.github.lightjunction.androidmcp.core"))
            throw new IllegalArgumentException("副屏仅支持已启用的第三方应用");
    }

    @Override public synchronized Foreground foregroundTask(String pkg) throws Exception {
        if (display != null)
            throw new BackgroundTools.Unavailable("skipped_busy","夺舍必须使用新的通用副屏");
        DisplayTools.checkActive();
        Takeover.check();
        checkLock();
        checkApplication(pkg);
        return TaskTransfer.primary(context.getSystemService(ActivityManager.class),pkg,64+PluginEnvironment.scope().size());
    }

    // Called only after consuming the exact task's local authorization. No launcher or fallback.
    @Override public synchronized void moveForeground(String pkg, Foreground expected) throws Exception {
        if (expected == null || !expected.equals(foregroundTask(pkg)))
            throw new IllegalStateException("原任务已变化，无法夺舍");
        checkMemory(context.getSystemService(ActivityManager.class));
        AppPace.device().take(pkg,AppPace.Kind.LAUNCH);
        targetPackage = pkg;
        idle.start(SystemClock.elapsedRealtime(),false);
        try {
            allocate(true);
            transfer = new TaskTransfer(context, 64+PluginEnvironment.scope().size(),pkg,expected,display.id());
            DisplayTools.checkActive();
            Takeover.check();
            checkLock();
            transfer.moveOnce();
            // Rotation and configuration changes may briefly leave the display empty.
            long deadline = SystemClock.uptimeMillis() + 5000;
            while (true) {
                DisplayTools.checkActive();
                try { roots(); break; }
                catch (BackgroundTools.Unavailable | Takeover.Paused stopped) { throw stopped; }
                catch (IllegalStateException pending) {
                    if (SystemClock.uptimeMillis() >= deadline) throw pending;
                    Thread.sleep(130);
                }
            }
            Takeover.check();
            checkLock();
            transfer.requireVisible();
        } catch (Exception | Error failure) {
            stop();
            throw failure;
        }
    }

    synchronized void detach() {
        if (display != null) display.detach();
        handles.clear();
        actions.clear();
        latest = null;
    }

    @Override public synchronized void stop() {
        if (expiry != null) expiry.cancel(false);
        expiry = null;
        latest = null;
        handles.clear();
        actions.clear();
        // The lightweight driver can be reused after a peak in concurrent displays.
        handles.trimToSize();
        actions.trimToSize();
        Platform old = display;
        TaskTransfer returning = transfer;
        transfer = null;
        display = null;
        try {
            if (returning != null) returning.restore();
        } finally {
            try { if (old != null) old.close(); }
            finally { Takeover.closed(registered); registered = -1; }
        }
    }

    private static void checkMemory(ActivityManager am) {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(memory);
        if (memory.lowMemory)
            throw new BackgroundTools.Unavailable("skipped_memory", "系统可用内存不足，未创建新副屏");
    }

    private void allocate(boolean preserveTask) throws Exception {
        display = new Platform(context, independent, targetPackage, preserveTask);
        expiry = TIMER.scheduleWithFixedDelay(this::expire,3,3,TimeUnit.SECONDS);
        registered = display.id();
        // Older API v1 hosts support the live viewer without frame notifications.
        java.lang.reflect.Method open;
        try {
            open = Takeover.class.getMethod("opened",int.class,String.class,long.class,
                    java.util.function.Consumer.class,java.util.function.BooleanSupplier.class);
        } catch (NoSuchMethodException legacy) {
            Takeover.opened(registered,targetPackage,idle.timeoutMs(),display::preview);
            return;
        }
        open.invoke(null,registered,targetPackage,idle.timeoutMs(),
                (java.util.function.Consumer<android.view.Surface>)display::preview,
                (java.util.function.BooleanSupplier)display::consumeFrame);
    }

    private void launch() throws Exception {
        LaunchWait wait = new LaunchWait(SystemClock.uptimeMillis());
        checkLock();
        String launcher = AppLauncher.resolve(targetPackage, "0");
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (display == null) checkMemory(am);
        for (ActivityManager.RunningTaskInfo task : am.getRunningTasks(64+PluginEnvironment.scope().size())) {
            if (task.isVisible() && ((task.topActivity != null && targetPackage.equals(task.topActivity.getPackageName()))
                    || (task.baseActivity != null && targetPackage.equals(task.baseActivity.getPackageName())))
                    && (display == null || task.getClass().getField("displayId").getInt(task) != display.id()))
                throw new BackgroundTools.Unavailable("skipped_visible", "目标应用正在其他屏幕使用，请先退到后台");
        }
        AppPace.device().take(targetPackage, AppPace.Kind.LAUNCH);
        boolean created = display == null;
        try {
            if (created) allocate(false);
            idle.touch(SystemClock.elapsedRealtime());
            List<String> args = new ArrayList<>(List.of("/system/bin/cmd", "activity", "start", "--user", "0",
                    "--display", Integer.toString(display.id()), "-f", "0x18800000"));
            args.addAll(List.of("-a", "android.intent.action.MAIN", "-c",
                    "android.intent.category.LAUNCHER", "-n", launcher));
            checkLock();
            Takeover.check();
            PluginEnvironment.checkScope();
            if (!PluginEnvironment.scope().contains(targetPackage))
                throw new IllegalStateException("目标应用授权已变更");
            Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
            try {
                if (!p.waitFor(6, TimeUnit.SECONDS)) throw new IllegalStateException("目标应用启动超时");
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                try (InputStream outputStream = p.getInputStream()) {
                    byte[] bytes = new byte[512];
                    int n;
                    while ((n = outputStream.read(bytes)) > 0) result.write(bytes, 0, n);
                }
                String output = result.toString("UTF-8");
                if (p.exitValue() != 0 || output.contains("Error:")) {
                    throw new IllegalStateException("目标应用启动失败 (" + p.exitValue() + ")，请检查版本与副屏状态");
                }
            } finally {
                if (p.isAlive()) p.destroyForcibly();
            }
            // Concurrent cold starts can take longer than 16 s. Back off while no
            // window exists, then check transitions more often as the UI appears.
            while (true) {
                try { roots(); break; }
                catch (BackgroundTools.Unavailable | Takeover.Paused stopped) { throw stopped; }
                catch (IllegalStateException pending) {
                    long pause = wait.next(SystemClock.uptimeMillis(), pending instanceof WaitingForWindows);
                    if (pause == 0) throw pending;
                    Thread.sleep(pause);
                }
            }
        } catch (Exception | Error failure) {
            if (created) stop();
            throw failure;
        }
    }

    private void checkLock() {
        if (!context.getSystemService(UserManager.class).isUserForeground())
            throw new BackgroundTools.Unavailable("skipped_user", "仅在系统主用户使用手机时操作");
        if (!AppLauncher.interactive(context))
            throw new BackgroundTools.Unavailable("skipped_locked_or_screen_off", "手机息屏或已锁定");
        if (!independent && context.getSystemService(KeyguardManager.class).isDeviceLocked())
            throw new IllegalStateException("主屏已锁定，当前未启用独立显示组");
    }

    // A non-focusable, same-package popup may sit above the focused application.
    static final class WaitingForWindows extends IllegalStateException {
        WaitingForWindows() { super("副屏没有可读窗口"); }
    }

    private interface Read<T> { T run() throws Exception; }

    // Re-select the original profile and recheck control after each wait. Never
    // keep the process-wide accessibility lock across a cold reconnect sleep.
    private <T> T read(Read<T> operation) throws Exception {
        int retries = display != null && !display.connected() && !Thread.holdsLock(Platform.AUTOMATION) ? 8 : 0;
        while (true) {
            try {
                synchronized (Platform.AUTOMATION) { return operation.run(); }
            } catch (WaitingForWindows pending) {
                if (retries-- <= 0) throw pending;
                Thread.sleep(80);
            }
        }
    }

    private List<AccessibilityNodeInfo> roots() throws Exception {
        return read(this::readRoots);
    }

    private List<AccessibilityNodeInfo> readRoots() {
        Takeover.check();
        checkLock();
        if (display == null) throw new IllegalStateException("请先调用 start");
        if (!PluginEnvironment.scope().contains(targetPackage))
            throw new IllegalStateException("目标应用授权已变更");
        if (transfer != null) transfer.requireVisible();
        int id = display.id();
        var ui = display.ui();
        ui.clearCache();
        List<AccessibilityWindowInfo> windows = ui.getWindowsOnAllDisplays().get(id);
        if (windows == null || windows.isEmpty()) throw new WaitingForWindows();
        AccessibilityWindowInfo focus = null;
        for (AccessibilityWindowInfo w : windows) {
            if (w.getDisplayId() != id || (w.isFocused() && focus != null))
                throw new IllegalStateException("副屏窗口归属不明确");
            if (w.isFocused()) focus = w;
        }
        if (focus == null || focus.getType() != AccessibilityWindowInfo.TYPE_APPLICATION)
            throw new IllegalStateException("副屏应用没有焦点或被系统遮挡");
        List<AccessibilityNodeInfo> result = new ArrayList<>();
        result.add(ownedRoot(focus));
        for (AccessibilityWindowInfo w : windows) {
            if (w.getLayer() <= focus.getLayer()) continue;
            AccessibilityWindowInfo parent = w.getParent();
            if (w.getDisplayId() != id || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                    || parent == null || parent.getDisplayId() != id || parent.getId() != focus.getId())
                throw new IllegalStateException("副屏存在其他窗口");
            result.add(ownedRoot(w));
        }
        display.sustain();
        idle.touch(SystemClock.elapsedRealtime());
        return result;
    }

    private AccessibilityNodeInfo ownedRoot(AccessibilityWindowInfo window) {
        AccessibilityNodeInfo root=window.getRoot();
        requireOwnedWindow(targetPackage,window.getId(),root!=null,
                root==null ? "" : text(root.getPackageName()),root==null ? -1 : root.getWindowId());
        return root;
    }

    // Activity transitions can publish the window before its first root. Only
    // absence is transient. Never conflate a foreign/unknown owner with absence.
    static void requireOwnedWindow(String expected,int window,boolean present,String owner,int actual) {
        if (!present) throw new WaitingForWindows();
        if (window<0 || !expected.equals(owner) || window!=actual)
            throw new IllegalStateException("副屏没有可操作的目标应用窗口");
    }

    private static String text(CharSequence s) { return s == null ? "" : s.toString(); }

    synchronized void navigationTap(int id,int window,int x,int y) throws Exception {
        if(display==null || !display.layout.contains(x,y,1,1) || y<display.layout.height()*7/10)throw new IllegalArgumentException("无效标签位置");
        navigationDisplay(id,window);
        List<AccessibilityNodeInfo> current=roots();
        if(current.size()!=1||current.get(0).getWindowId()!=window)throw new IllegalStateException("副屏窗口已变化");
        latest=new Frame(id,window,display.layout.width(),display.layout.height(),List.of(),source(current));
        try { gesture(latest,x,y,x,y,48); }
        finally { latest=null; }
    }

    synchronized Platform navigationDisplay(int id,int window) throws Exception {
        if(!AppLauncher.interactive(context)||visualWindow(id)!=window)
            throw new IllegalStateException("副屏窗口已变化，请重新识别");
        return display;
    }

    synchronized int visualWindow(int expected) throws Exception {
        if(expected<=0 || display==null || display.id()!=expected || !independent || transfer!=null ||
                !Boolean.TRUE.equals(taskVisible())) throw new IllegalStateException("副屏任务已变化");
        List<AccessibilityNodeInfo> windows=roots();
        if(windows.size()!=1 || windows.get(0).isPassword() ||
                (Build.VERSION.SDK_INT>=34 && windows.get(0).isAccessibilityDataSensitive()))
            throw new IllegalStateException("不可核对该窗口");
        return windows.get(0).getWindowId();
    }

    private String source(List<AccessibilityNodeInfo> windows) {
        StringBuilder key = new StringBuilder(display.session);
        for (var window : windows) key.append('/').append(window.getWindowId());
        return key.toString();
    }

    private void collect(AccessibilityNodeInfo n, int depth, AccessibilityNodeInfo parentAction,
                         List<Frame.Node> out, int windowId) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (n == null || depth > 55 || ++visited > 1600) return;
        if (n.getWindowId() != windowId || !targetPackage.equals(text(n.getPackageName()))) {
            differentOwner++;
            return;
        }
        if (n.isPassword() || n.isAccessibilityDataSensitive()) {
            protectedNodes++;
            return;
        }
        boolean shown=n.isVisibleToUser();
        if (shown) visible++;
        boolean edit = n.isEnabled() && n.isEditable();
        AccessibilityNodeInfo action = n.isEnabled() && n.isClickable() ? n : parentAction;
        String label = text(n.getText()), desc = text(n.getContentDescription());
        if (shown && (edit || !label.isEmpty() || !desc.isEmpty() || n.isClickable())) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.intersect(0, 0, display.layout.width(), display.layout.height())) {
                out.add(new Frame.Node(out.size(), label, desc, action != null && n.isEnabled(), edit,
                        n.isFocused(), b.left, b.top, b.right, b.bottom, n.isSelected(), !n.isEnabled()));
                handles.add(n);
                actions.add(action);
            }
        }
        for (int i = 0; i < n.getChildCount() && visited < 1600; i++)
            collect(n.getChild(i), depth + 1, action, out, windowId);
    }

    @Override public synchronized Frame frame() throws Exception {
        // A new window can precede its UI tree. Retry only this read, outside the global lock.
        for (int attempt=0;;attempt++) {
            try { return read(this::readFrame); }
            catch (NoControls pending) {
                if (attempt >= 2 || Thread.holdsLock(Platform.AUTOMATION)) throw pending;
                Thread.sleep(150L << attempt);
            }
        }
    }

    private Frame readFrame() throws Exception {
        latest = null;
        handles.clear();
        actions.clear();
        visited = visible = protectedNodes = differentOwner = 0;
        List<AccessibilityNodeInfo> roots = readRoots();
        ArrayList<Frame.Node> nodes = new ArrayList<>();
        for (AccessibilityNodeInfo root : roots) {
            int windowId=root.getWindowId();
            collect(root,0,null,nodes,windowId);
        }
        if (visited >= 1600) throw new IllegalStateException("页面控件过多，无法安全定位");
        if (nodes.isEmpty()) {
            // No node contents, view IDs or third-party package names in diagnostics.
            String counts="（检查 "+visited+"，可见 "+visible+"，受保护 "+protectedNodes+"，归属不符 "+differentOwner+"）";
            if (protectedNodes > 0) throw new IllegalStateException("页面含受保护区域，没有可操作的公开控件"+counts);
            if (differentOwner > 0) throw new IllegalStateException("页面控件归属不符"+counts);
            String why=visited<=roots.size() ? "页面未提供子控件" :
                    visible==0 ? "页面控件暂不可见" : "副屏范围内没有可操作控件";
            throw new NoControls(why+counts);
        }
        idle.touch(SystemClock.elapsedRealtime());
        latest = new Frame(display.id(), roots.get(0).getWindowId(), display.layout.width(), display.layout.height(), nodes, source(roots));
        return latest;
    }

    private void check(Frame f) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (f == null || f != latest || display == null || f.displayId != display.id()
                || !f.source.equals(source(roots())))
            throw new IllegalStateException("副屏窗口已变化，请重新读取 screen");
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private AccessibilityNodeInfo checked(Frame f, Frame.Node node, boolean edit) throws Exception {
        check(f);
        if (node == null || node.index < 0 || node.index >= f.nodes.size() || f.nodes.get(node.index) != node)
            throw new IllegalStateException("控件不属于当前副屏页面");
        AccessibilityNodeInfo n = handles.get(node.index);
        Rect b = new Rect();
        if (!n.refresh() || n.isPassword() || n.isAccessibilityDataSensitive() || !n.isVisibleToUser()
                || !targetPackage.equals(text(n.getPackageName())) || !n.isEnabled()
                || node.selected != n.isSelected()
                || !node.text.equals(text(n.getText())) || !node.desc.equals(text(n.getContentDescription())))
            throw new IllegalStateException("控件已变化，请重新读取 screen");
        n.getBoundsInScreen(b);
        if (!b.intersect(0, 0, display.layout.width(), display.layout.height()) || !b.equals(new Rect(node.left, node.top, node.right, node.bottom)))
            throw new IllegalStateException("控件位置已变化，请重新读取 screen");
        if (edit && n.isEditable()) return n;
        AccessibilityNodeInfo a = actions.get(node.index);
        if (!edit && a != null && a.refresh() && a.isVisibleToUser() && a.isClickable() && a.isEnabled()
                && a.getWindowId() == n.getWindowId() && targetPackage.equals(text(a.getPackageName()))) return a;
        throw new IllegalStateException("当前控件不支持此操作");
    }

    @Override public synchronized void click(Frame f, Frame.Node node) throws Exception {
        synchronized (Platform.AUTOMATION) {
            if (!checked(f, node, false).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                throw new IllegalStateException("点击未确认，请先读取 screen");
        }
    }

    // Some native forms acknowledge ACTION_CLICK without handling it. Use one
    // checked gesture for known controls, never retry a possible submission.
    @Override public synchronized void tap(Frame f, Frame.Node node) throws Exception {
        synchronized (Platform.AUTOMATION) { checked(f, node, false); }
        int x = (node.left + node.right) / 2, y = (node.top + node.bottom) / 2;
        gesture(f, x, y, x, y, 48);
    }

    @Override public synchronized void input(Frame f, Frame.Node node, String text) throws Exception {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        synchronized (Platform.AUTOMATION) {
            if (!checked(f, node, true).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                throw new IllegalStateException("输入未确认，请先读取 screen");
        }
    }

    private void touch(Frame frame, int action, long down, float x, float y) throws Exception {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try {
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            display.inject(event, frame.displayId);
        } finally { event.recycle(); }
    }

    @Override public synchronized void swipe(Frame f, int x, int y, int x2, int y2, int ms) throws Exception {
        gesture(f, x, y, x2, y2, ms);
    }

    private void gesture(Frame f, int x, int y, int x2, int y2, int ms) throws Exception {
        check(f);
        long down = SystemClock.uptimeMillis();
        touch(f, MotionEvent.ACTION_DOWN, down, x, y);
        try {
            boolean tap = x == x2 && y == y2;
            long checkedAt = down;
            boolean moved = false;
            while (true) {
                Thread.sleep(16);
                long now = SystemClock.uptimeMillis();
                float t = (float) (now - down) / ms;
                if (t >= 1) break;
                if (tap) continue;
                // Avoid blocking the first MOVE on cross-process notification queries.
                // An overloaded device must never turn a swipe into a tap.
                if (now - checkedAt >= 90) {
                    Takeover.check();
                    checkedAt = SystemClock.uptimeMillis();
                }
                touch(f, MotionEvent.ACTION_MOVE, down, x + t * (x2 - x), y + t * (y2 - y));
                moved = true;
            }
            if (!tap && !moved) throw new IllegalStateException("滑动超时，已取消手势");
            Takeover.check();
            touch(f, MotionEvent.ACTION_UP, down, x2, y2);
        } catch (Exception failure) {
            try { touch(f, MotionEvent.ACTION_CANCEL, down, x, y); } catch (Exception ignored) { }
            throw failure;
        }
    }

    @Override public synchronized void back(Frame f) throws Exception {
        synchronized (Platform.AUTOMATION) {
            check(f);
            long down = SystemClock.uptimeMillis();
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                KeyEvent event = new KeyEvent(down, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_BACK,
                        0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
                display.inject(event, f.displayId);
            }
        }
    }
}
