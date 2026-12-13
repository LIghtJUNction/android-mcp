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
            PluginScope.verify();
            checked.remove("package");
            return action.run(checked);
        }, KernelRoot::exchange, PluginScope.channel(group) + "/" + display);
        return gate.invoke(op,args);
    }
    public static void requireSession(String pkg) throws Exception {
        Takeover.check();
        if (!PluginEnvironment.scope().contains(pkg) || !KernelRoot.selected())
            throw new IllegalStateException("请先在手机连接内核并授权目标副屏");
        PluginScope.verify();
        byte[] frame = java.nio.ByteBuffer.allocate(KernelControl.SIZE)
                .order(java.nio.ByteOrder.nativeOrder()).putInt(KernelControl.ABI).array();
        KernelRoot.exchange(frame);
        if (java.nio.ByteBuffer.wrap(frame).order(java.nio.ByteOrder.nativeOrder()).getInt(4) != 0)
            throw new IllegalStateException("内核握手无效");
    }

    private KernelPages() {}
}
