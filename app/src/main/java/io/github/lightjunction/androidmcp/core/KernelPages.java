package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import org.json.JSONObject;

/** Only the session ticket crosses the kernel boundary. Android still performs the UI operation. */
public final class KernelPages {
    public interface Operation { JSONObject run(JSONObject args) throws Exception; }

    public static JSONObject call(String pkg, String group, String op, JSONObject params,
                                  Operation action) throws Exception {
        if (!group.matches("[a-z][a-z0-9]{0,31}") || !op.matches("screen|click|input|scroll|back")
                || !PluginEnvironment.scope().contains(pkg) || !KernelRoot.selected())
            throw new IllegalStateException("请在手机插件管理中连接内核并授权目标副屏");
        Takeover.check();
        JSONObject args = new JSONObject(params.toString()).put("package",pkg);
        int display = args.getInt("displayId");
        if (display <= 0) throw new IllegalArgumentException("请指定有效的副屏");
        KernelControl gate = new KernelControl(ActionBudget.device(), (name,checked) -> {
            Takeover.check();
            if (!PluginEnvironment.scope().contains(pkg) || !KernelRoot.selected())
                throw new IllegalStateException("授权已变更，请重新读取页面");
            checked.remove("package");
            return action.run(checked);
        }, KernelRoot::exchange, group + "/" + display);
        return gate.invoke(op,args);
    }
    public static void requireSession(String pkg) throws Exception {
        Takeover.check();
        if (!PluginEnvironment.scope().contains(pkg) || !KernelRoot.selected())
            throw new IllegalStateException("请先在手机连接内核并授权目标副屏");
        byte[] frame = java.nio.ByteBuffer.allocate(KernelControl.SIZE)
                .order(java.nio.ByteOrder.nativeOrder()).putInt(KernelControl.ABI).array();
        KernelRoot.exchange(frame);
        if (java.nio.ByteBuffer.wrap(frame).order(java.nio.ByteOrder.nativeOrder()).getInt(4) != 0)
            throw new IllegalStateException("内核握手无效");
    }

    private static volatile Takeover foreground;
    static void attach(Takeover control) { foreground = control; }

    public static JSONObject front(String pkg,String name,JSONObject original) throws Exception {
        if (!name.matches("screen|click|input|scroll|back"))
            throw new IllegalArgumentException("请使用可访问控件的索引操作");
        Takeover control = foreground;
        if (control == null || !KernelRoot.selected())
            throw new IllegalStateException("请先连接内核模块");
        JSONObject args = new JSONObject(original.toString()).put("package",pkg);
        control.begin("accessibility_"+name,args);
        // The calling adapter owns the one-use ticket and rate limits for this wrapped action.
        return control.accessibility(name,args);
    }

    private KernelPages() {}
}
