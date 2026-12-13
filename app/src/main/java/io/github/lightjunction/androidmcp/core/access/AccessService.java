package io.github.lightjunction.androidmcp.core.access;

import android.accessibilityservice.AccessibilityService;
import io.github.lightjunction.androidmcp.core.control.GuideController;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import io.github.lightjunction.androidmcp.core.DeviceState;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

/** On-demand foreground controls. No event collection, gesture injection, or asynchronous action queue. */
public final class AccessService extends AccessibilityService {
    private static volatile AccessService instance;
    private static final AtomicBoolean busy = new AtomicBoolean();
    private final AccessPage.Ticket ticket = new AccessPage.Ticket();
    private final AccessPage.History history = new AccessPage.History();
    private volatile long interrupted;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (Build.VERSION.SDK_INT >= 31) {
            interrupted++;
            ticket.clear();
            instance = this;
            GuideController.attach(this);
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent ignored) {}
    @Override public void onInterrupt() {
        interrupted++;
        ticket.clear();
        GuideController.interrupt(this);
    }
    private void disconnect() {
        GuideController.disconnect(this);
        if (instance == this) instance = null;
        onInterrupt();
    }

    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    public static boolean connected() { return instance != null; }

    /** The provider has checked the caller and argument schema. Recheck the local grant before dispatch. */
    public static JSONObject execute(String name, JSONObject args, Runnable check) throws Exception {
        AccessService service = instance;
        if (service == null) throw new IllegalStateException("请在手机上启用 Android MCP 无障碍服务");
        if (!busy.compareAndSet(false, true)) throw new IllegalStateException("无障碍服务忙，请稍后重新读取页面");
        try (Request r = service.new Request(args.getString("package"), check)) {
            return r.run(name, args);
        } finally {
            busy.set(false);
        }
    }

    private static String string(CharSequence text) {
        if (text == null) return "";
        if (text.length() > 32 * 1024) throw new IllegalStateException("控件内容过长");
        return text.toString();
    }

    private static IllegalStateException changed() {
        return new IllegalStateException("前台窗口或控件已变化，请重新读取无障碍页面");
    }

    private final class Request implements AutoCloseable {
        private final long deadline = SystemClock.elapsedRealtime() + 3500;
        private final long generation = interrupted;
        private final String pkg;
        private final Runnable check;
        private final ArrayList<AccessibilityNodeInfo> handles = new ArrayList<>();
        private final ArrayList<AccessibilityNodeInfo> acquired = new ArrayList<>();
        private final Rect bounds = new Rect();
        private int windowId = -1;
        private AccessPage page;

        Request(String pkg, Runnable check) {
            this.pkg = pkg;
            this.check = check;
        }

        private void live() {
            if (instance != AccessService.this || generation != interrupted || Thread.currentThread().isInterrupted()
                    || SystemClock.elapsedRealtime() >= deadline)
                throw new IllegalStateException("无障碍请求已中断或超时，请重新读取页面");
        }

        private void guard() {
            live();
            check.run();
            if (!DeviceState.interactive(AccessService.this))
                throw new IllegalStateException("请先亮屏并解锁手机");
            live();
        }

        private void app() {
            try {
                ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
                if (app.enabled && pkg.equals(app.packageName) && !getPackageName().equals(pkg)
                        && Process.isApplicationUid(app.uid) && app.uid != Process.myUid()
                        && (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return;
            } catch (PackageManager.NameNotFoundException ignored) {}
            throw new IllegalArgumentException("仅支持手机上已允许的第三方应用");
        }

        private AccessibilityNodeInfo own(AccessibilityNodeInfo node) {
            if (node == null) throw changed();
            acquired.add(node);
            return node;
        }

        /** A focused window and the last window touched can differ, including across displays. */
        private AccessibilityNodeInfo active() {
            guard();
            if (Build.VERSION.SDK_INT >= 33) clearCache();
            AccessibilityNodeInfo root = own(getRootInActiveWindow());
            if (!pkg.contentEquals(string(root.getPackageName()))) throw changed();
            AccessibilityWindowInfo window = root.getWindow();
            if (window == null) throw changed();
            try {
                Rect current = new Rect();
                window.getBoundsInScreen(current);
                int id = window.getId();
                if (id < 0 || id != root.getWindowId() || window.getDisplayId() != Display.DEFAULT_DISPLAY
                        || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                        || !window.isActive() || !window.isFocused() || window.isInPictureInPictureMode()
                        || current.isEmpty() || (windowId >= 0 && (id != windowId || !bounds.equals(current))))
                    throw changed();
                windowId = id;
                bounds.set(current);
                return root;
            } finally { window.recycle(); }
        }

        private AccessPage.Node describe(AccessibilityNodeInfo n) {
            if (n.getWindowId() != windowId || !pkg.equals(string(n.getPackageName()))) throw changed();
            if (n.isPassword() || (Build.VERSION.SDK_INT >= 34 && n.isAccessibilityDataSensitive()))
                throw new IllegalStateException("此页面含有受保护的控件");
            Rect box = new Rect();
            n.getBoundsInScreen(box);
            if (!n.isVisibleToUser() || !box.intersect(bounds)) return null;
            String id = string(n.getViewIdResourceName());
            if (AccessPage.sensitive(n.getInputType(), id, string(n.getHintText())))
                throw new IllegalStateException("此页面含有敏感输入框");
            String description = string(n.getContentDescription());
            if (n.isEditable() && AccessPage.sensitive(0, "", description))
                throw new IllegalStateException("此页面含有敏感输入框");
            return new AccessPage.Node(n.hashCode(), string(n.getText()), description, id, string(n.getClassName()),
                    box.left, box.top, box.right, box.bottom, n.isClickable(), n.isLongClickable(), n.isEditable(),
                    n.isScrollable(), n.isEnabled(), n.isFocused(), n.isSelected(), n.isChecked());
        }

        private void collect(AccessibilityNodeInfo n, int depth) {
            live();
            if (depth > 64 || acquired.size() > 1600) throw new IllegalStateException("页面层级过多，无法确认控件");
            AccessPage.Node node = describe(n);
            if (node != null && (node.clickable() || node.hold() || node.editable() || node.scrollable()
                    || !node.text().isEmpty() || !node.description().isEmpty() || !node.id().isEmpty())) {
                page.add(node);
                handles.add(n);
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                live();
                collect(own(n.getChild(i)), depth + 1);
            }
        }

        JSONObject run(String name, JSONObject args) throws JSONException {
            app();
            AccessibilityNodeInfo root = active();
            if (!root.isVisibleToUser()) throw changed();
            page = new AccessPage(pkg, windowId, bounds.left, bounds.top, bounds.right, bounds.bottom);
            collect(root, 0);
            byte[] hash = page.fingerprint();
            if ("screen".equals(name)) {
                JSONObject result = page.screen(args);
                if (!root.equals(active())) throw changed();
                guard();
                synchronized (ticket) {
                    // An interrupt or a reconnect can clear the ticket after guard() returns.
                    live();
                    return result.put("revision", ticket.issue(hash, SystemClock.elapsedRealtime(), result.getJSONArray("nodes")));
                }
            }
            int index = "back".equals(name) ? -1 : page.index(args);
            ticket.consume(args.getString("revision"), hash, SystemClock.elapsedRealtime(), index);
            boolean submitted;
            if ("back".equals(name)) {
                if (!root.equals(active())) throw changed();
                guard();
                history.record(hash, name, -1, SystemClock.elapsedRealtime());
                submitted = performGlobalAction(GLOBAL_ACTION_BACK);
            } else {
                submitted = act(root, name, args, hash, index);
            }
            if (!submitted) throw new IllegalStateException("应用未确认无障碍操作，请重新读取页面");
            return new JSONObject().put("package", pkg).put("submitted", true);
        }

        private boolean act(AccessibilityNodeInfo root, String name, JSONObject args, byte[] hash, int i) throws JSONException {
            AccessPage.Node expected = page.node(i);
            AccessibilityNodeInfo n = handles.get(i);
            if (!expected.enabled()) throw new IllegalStateException("控件已禁用");
            int action;
            Bundle data = new Bundle();
            switch (name) {
                case "click" -> {
                    boolean hold = args.optBoolean("hold", false);
                    if (hold ? !expected.hold() : !expected.clickable()) throw new IllegalArgumentException("控件不支持此点击");
                    action = hold ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
                }
                case "input" -> {
                    if (!expected.editable()) throw new IllegalArgumentException("请选择输入框");
                    action = AccessibilityNodeInfo.ACTION_SET_TEXT;
                    data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, args.getString("text"));
                }
                case "scroll" -> {
                    if (!expected.scrollable()) throw new IllegalArgumentException("请选择可滚动控件");
                    action = switch (args.getString("direction")) {
                        case "forward" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                        case "backward" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                        default -> throw new IllegalArgumentException("滚动方向应为 forward 或 backward");
                    };
                }
                default -> throw new IllegalArgumentException("未知无障碍操作");
            }
            if (!root.equals(active()) || !n.refresh() || !expected.equals(describe(n))) throw changed();
            guard();
            history.record(hash, Integer.toString(action), i, SystemClock.elapsedRealtime());
            return n.performAction(action, data);
        }

        @Override public void close() {
            for (AccessibilityNodeInfo node : acquired) node.recycle();
            if (Build.VERSION.SDK_INT >= 33 && instance == AccessService.this) clearCache();
        }
    }
}
