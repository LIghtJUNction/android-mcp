package io.github.lightjunction.androidmcp.core;

import io.github.lightjunction.androidmcp.core.control.ControlLink;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.json.*;

/** Per-call host routing for declared secondary targets. No sandbox for arbitrary plugin code. */
final class PluginScope {
    interface Check { boolean current() throws Exception; }
    interface Task<T> { T run() throws Exception; }
    private static final ThreadLocal<PluginScope> CURRENT=new ThreadLocal<>();
    private final String group,target;
    private final Check check;
    // Even a reload of the exact same archive must not inherit another instance's page tickets.
    private final String session=UUID.randomUUID().toString();

    PluginScope(String group,String target,Check check) {
        this.group=group;
        this.target=target;
        this.check=check;
    }

    static String id(JSONObject item,String grant,String connection) throws JSONException {
        String key=new JSONArray().put(item.getString("group")).put(item.getString("targetPackage"))
                .put(item.getString("sha256")).put(item.getLong("settingsRevision"))
                .put(item.getString("activation")).put(grant).put(connection).toString();
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static PluginScope from(JSONObject item) throws JSONException {
        if (!item.has("targetPackage")) return null;
        String target=item.getString("targetPackage"),group=item.getString("group"),id=item.getString("scopeId");
        if (id.isEmpty() || !PluginEnvironment.scope().contains(target))
            throw new IllegalStateException("请先授权插件的目标副屏");
        String request=new JSONObject().put("action","checkScope").put("group",group).put("scopeId",id).toString();
        return new PluginScope(group,target,()->ControlLink.call("plugins",request).getBoolean("current"));
    }

    static Set<String> filter(Set<String> allowed) {
        PluginScope current=CURRENT.get();
        if (current==null) return allowed;
        return allowed.contains(current.target) ? Set.of(current.target) : Set.of();
    }

    static String channel(String group) {
        PluginScope current=CURRENT.get();
        if (current==null) return group;
        if (!current.group.equals(group)) throw new IllegalStateException("插件分组不匹配");
        return group+"/"+current.session;
    }

    static void verify() throws Exception {
        PluginScope current=CURRENT.get();
        if (current!=null && (!PluginEnvironment.scope().contains(current.target) || !current.check.current()))
            throw new IllegalStateException("插件授权已变化，请重新启动副屏并读屏");
    }

    static <T> T run(PluginScope scope, Task<T> work) throws Exception {
        if (scope==null) return work.run();
        PluginScope previous=CURRENT.get();
        if (previous!=null && previous!=scope) throw new IllegalStateException("不可切换插件作用域");
        CURRENT.set(scope);
        try { return work.run(); }
        finally {
            if (previous==null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    void checkPackage(JSONObject args) {
        if (args.has("package") && !target.equals(args.opt("package")))
            throw new IllegalArgumentException("目标应用超出插件作用域");
    }
}
