package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;
import dalvik.system.InMemoryDexClassLoader;
import dalvik.system.PathClassLoader;
import io.github.lightjunction.androidmcp.core.control.ControlLink;
import java.nio.ByteBuffer;
import java.io.FileInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.ToLongFunction;
import org.json.JSONArray;
import org.json.JSONObject;

/** Load an exact version approved by the phone or the startup operator. */
final class Plugins {
    record Spec(String pkg, String digest, String group) {
        static Spec parse(String value) {
            String[] fields = value.split(":", -1);
            if (fields.length != 3 || !fields[0].matches("[a-zA-Z][a-zA-Z0-9_]*([.][a-zA-Z][a-zA-Z0-9_]*)+")
                    || !fields[1].matches("[0-9a-f]{64}") || !fields[2].matches("[a-z][a-z0-9]{0,31}"))
                throw new IllegalArgumentException("Expected package:sha256:group");
            return new Spec(fields[0], fields[1], fields[2]);
        }
    }

    static String digest(String path) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(path)) {
            byte[] block = new byte[65536];
            for (int n; (n = input.read(block)) != -1;) hash.update(block, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : hash.digest()) hex.append(String.format(java.util.Locale.ROOT,"%02x", b & 255));
        return hex.toString();
    }

    static Instance open(Context shell, Context system, Spec spec) throws Exception {
        ApplicationInfo info = shell.getPackageManager().getApplicationInfo(spec.pkg, 0);
        if (!info.enabled || info.splitSourceDirs != null && info.splitSourceDirs.length != 0
                || !spec.digest.equals(digest(info.sourceDir)))
            throw new SecurityException("Disabled, split or untrusted plugin");
        return load(shell, system, spec, new PathClassLoader(info.sourceDir, Plugins.class.getClassLoader()), new JSONObject());
    }

    static Instance openZip(Context shell, Context system, Spec spec, JSONObject approved) throws Exception {
        PluginArchive archive;
        try (var in = new ParcelFileDescriptor.AutoCloseInputStream(ControlLink.openPlugin(spec.digest))) {
            archive = PluginArchive.read(in);
        }
        JSONObject actual = archive.record();
        if (!spec.digest.equals(actual.getString("sha256")) || !spec.pkg.equals(actual.getString("package"))
                || !spec.group.equals(actual.getString("group"))
                || !approved.optString("targetPackage").equals(actual.optString("targetPackage"))
                || approved.getLong("versionCode") != actual.getLong("versionCode")
                || !approved.getString("versionName").equals(actual.getString("versionName"))
                || approved.getInt("apiVersion") != actual.getInt("apiVersion")
                || (approved.has("dexSha256") && !approved.getString("dexSha256").equals(actual.getString("dexSha256"))))
            throw new SecurityException("Plugin ZIP does not match the approved version");
        // Apply phone preferences against the authenticated ZIP's schema, never a client-supplied schema.
        if (approved.has("settings"))
            actual.put("settings", PluginConfig.settings(actual, approved.getJSONObject("settings")));
        if (actual.has("targetPackage")) actual.put("scopeId",approved.getString("scopeId"));
        return load(shell, system, spec, new InMemoryDexClassLoader(
                ByteBuffer.wrap(archive.dex()), Plugins.class.getClassLoader()), actual);
    }

    private static Instance load(Context shell, Context system, Spec spec, ClassLoader loader, JSONObject item) throws Exception {
        Router router = new Router();
        Class<?> type = loader.loadClass(spec.pkg + ".McpPlugin");
        if (type.getClassLoader() != loader) throw new SecurityException("Invalid plugin origin");
        ActionBudget budget = ActionBudget.device();
        PluginScope scope=PluginScope.from(item);
        return PluginScope.run(scope,()->{
            Object adapter = type.getConstructor(Context.class, Context.class, String.class)
                    .newInstance(shell, system, spec.group);
            Instance instance=register(router,spec.group,adapter,spec.pkg,budget,item,scope);
            instance.origin=spec;
            return instance;
        });
    }

    private static final Executor CLEANUP = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "plugin-close");
        thread.setDaemon(true);
        return thread;
    });

    /** Reject stale routes immediately, then release the adapter after any running call. */
    static final class Instance implements AutoCloseable {
        final Router router;
        final JSONArray availableTools = new JSONArray();
        private Object adapter;
        private Method method;
        private final Set<String> inFlight = new HashSet<>();
        private boolean byPackage, retired;
        private Spec origin;
        private void report(PluginJournal.Event event) {
            if (origin!=null) PluginJournal.report(origin.group,origin.digest,event);
        }

        private final PluginScope scope;

        private Instance(Router router, Object adapter,PluginScope scope) {
            this.scope = scope;
            this.router = router;
            this.adapter = adapter;
        }

        private JSONObject invoke(String name, JSONObject args) throws Exception {
            // Only explicitly concurrent adapters may run calls for different apps.
            // An unscoped call is exclusive, including while scoped calls are draining.
            String key = byPackage && args.opt("package") instanceof String pkg ? pkg : "";
            synchronized (this) {
                if (retired) throw new IllegalStateException("Plugin changed");
                if (inFlight.contains("") || (key.isEmpty() && !inFlight.isEmpty()) || !inFlight.add(key))
                    throw new NavigationFailure(NavigationFailure.Code.CONTROL_BUSY);
            }
            try {
                if (scope!=null) scope.checkPackage(args);
                JSONObject result=PluginScope.run(scope,()->(JSONObject) method.invoke(adapter,name,args));
                report(PluginJournal.outcome(name,result));
                return result;
            } catch (InvocationTargetException failure) {
                report(PluginJournal.Event.CALL_FAILED);
                NavigationFailure navigation = NavigationFailure.fromAdapter(failure.getCause());
                if (navigation != null) throw navigation;
                if (failure.getCause() instanceof IllegalStateException stopped) throw stopped;
                throw failure;
            } finally {
                synchronized (this) {
                    inFlight.remove(key);
                    if (retired && inFlight.isEmpty()) release();
                }
            }
        }

        @Override public synchronized void close() {
            if (retired) return;
            retired = true;
            if (inFlight.isEmpty()) release();
        }

        private void release() {
            Object old = adapter;
            adapter = null;
            method = null;
            if (old instanceof AutoCloseable disposable) CLEANUP.execute(() -> {
                try { PluginScope.run(scope,()->{ disposable.close(); return null; }); }
                catch (Exception | LinkageError failure) {
                    System.err.println("Plugin close failed: " + failure.getClass().getSimpleName());
                }
            });
        }
    }

    static Instance register(Router router, String group, Object adapter, String pkg, ActionBudget budget) throws Exception {
        return register(router, group, adapter, pkg, budget, new JSONObject());
    }

    static Instance register(Router router, String group, Object adapter, String pkg, ActionBudget budget,
                             JSONObject item) throws Exception {
        PluginScope scope=PluginScope.from(item);
        return PluginScope.run(scope,()->register(router,group,adapter,pkg,budget,item,scope));
    }

    private static Instance register(Router router,String group,Object adapter,String pkg,ActionBudget budget,
                                    JSONObject item,PluginScope scope) throws Exception {
        Instance instance = new Instance(router,adapter,scope);
        boolean registered = false;
        try {
            bind(instance, group, pkg, budget, item);
            registered = true;
            return instance;
        } finally {
            if (!registered) instance.close();
        }
    }

    private static void configure(Object adapter, JSONObject item) throws Exception {
        JSONObject values = PluginConfig.values(item);
        Method method;
        try {
            method = adapter.getClass().getMethod("configure", JSONObject.class);
        } catch (NoSuchMethodException missing) {
            if (item.has("configSchema")) throw new IllegalArgumentException("Plugin lacks configure(JSONObject)");
            return;
        }
        if (method.getReturnType() != Void.TYPE || Modifier.isStatic(method.getModifiers()))
            throw new IllegalArgumentException("Expected public void configure(JSONObject)");
        method.invoke(adapter, values);
    }

    private static void bind(Instance instance, String group, String pkg, ActionBudget budget,
                             JSONObject item) throws Exception {
        Object adapter = instance.adapter;
        if (!group.matches("[a-z][a-z0-9]{0,31}")) throw new IllegalArgumentException("Invalid group");
        Class<?> type = adapter.getClass();
        if (!Integer.valueOf(1).equals(type.getMethod("apiVersion").invoke(adapter)))
            throw new IllegalArgumentException("Unsupported plugin API");
        instance.method = type.getMethod("call", String.class, JSONObject.class);
        Set<String> disabled = item.has("settings") ? PluginConfig.disabled(item.getJSONObject("settings")) : Set.of();
        configure(adapter, item);
        JSONArray tools = (JSONArray) type.getMethod("tools").invoke(adapter);
        JSONArray visible = new JSONArray();
        Set<String> names = new HashSet<>();
        Set<String> pageTools = new HashSet<>();
        if (tools.length() == 0 || tools.length() > 256) throw new IllegalArgumentException("Invalid catalog");
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.getJSONObject(i);
            String name = tool.getString("name");
            if (!name.matches("[a-z][a-z0-9_]{0,63}") || !names.add(name)
                    || !"object".equals(tool.getJSONObject("inputSchema").getString("type")))
                throw new IllegalArgumentException("Invalid tool");
            instance.availableTools.put(name);
            if (disabled.contains(name)) continue;
            visible.put(tool);
            JSONObject fields = tool.getJSONObject("inputSchema").optJSONObject("properties");
            if (fields != null && fields.has("revision")
                    || name.matches("click|tap|back|input|scroll|swipe|open_.*|next|previous|search"))
                pageTools.add(name);
        }
        Router.Call dispatch = instance::invoke;
        try {
            // Trusted adapters know their actual targets and any intermediate actions.
            Method bind = type.getMethod("bindActionBudget", ToLongFunction.class);
            bind.invoke(adapter, (ToLongFunction<Map<String,Object>>)budget::reserveStep);
            try {
                Method optIn = type.getMethod("parallelByPackage");
                if (optIn.getReturnType() != Boolean.TYPE || Modifier.isStatic(optIn.getModifiers()))
                    throw new IllegalArgumentException("Expected public boolean parallelByPackage()");
                instance.byPackage = Boolean.TRUE.equals(optIn.invoke(adapter));
            } catch (NoSuchMethodException serial) {
                // API v1 defaults to a single active invocation.
            }
        } catch (NoSuchMethodException legacy) {
            dispatch = new ScreenGuard(budget, dispatch, pkg, pageTools);
        }
        // Disabled tools have no route, even for callers using a cached name or the alias namespace.
        instance.router.add("ext_" + group, visible, dispatch);
    }
}
