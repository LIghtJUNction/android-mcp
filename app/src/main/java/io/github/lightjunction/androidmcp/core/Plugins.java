package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import dalvik.system.PathClassLoader;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Only the shell operator can enable code. MCP requests cannot change this list. */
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

    static void load(Context shell, Context system, String[] args, Router router) throws Exception {
        Set<String> groups = new HashSet<>();
        for (String arg : args) {
            if (!arg.startsWith("--plugin=")) continue;
            Spec spec = Spec.parse(arg.substring("--plugin=".length()));
            if (!groups.add(spec.group)) throw new IllegalArgumentException("Duplicate group");
            ApplicationInfo info = shell.getPackageManager().getApplicationInfo(spec.pkg, 0);
            if (!info.enabled || info.splitSourceDirs != null && info.splitSourceDirs.length != 0
                    || !spec.digest.equals(digest(info.sourceDir)))
                throw new SecurityException("Disabled, split or untrusted plugin");
            ClassLoader loader = new PathClassLoader(info.sourceDir, Plugins.class.getClassLoader());
            Class<?> type = loader.loadClass(spec.pkg + ".McpPlugin");
            if (type.getClassLoader() != loader) throw new SecurityException("Invalid plugin origin");
            Object adapter = type.getConstructor(Context.class, Context.class, String.class)
                    .newInstance(shell, system, spec.group);
            register(router, spec.group, adapter);
        }
    }

    static void register(Router router, String group, Object adapter) throws Exception {
        if (!group.matches("[a-z][a-z0-9]{0,31}")) throw new IllegalArgumentException("Invalid group");
        Class<?> type = adapter.getClass();
        if (!Integer.valueOf(1).equals(type.getMethod("apiVersion").invoke(adapter)))
            throw new IllegalArgumentException("Unsupported plugin API");
        Method call = type.getMethod("call", String.class, JSONObject.class);
        JSONArray tools = (JSONArray) type.getMethod("tools").invoke(adapter);
        Set<String> names = new HashSet<>();
        if (tools.length() == 0 || tools.length() > 256) throw new IllegalArgumentException("Invalid catalog");
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.getJSONObject(i);
            String name = tool.getString("name");
            if (!name.matches("[a-z][a-z0-9_]{0,63}") || !names.add(name)
                    || !"object".equals(tool.getJSONObject("inputSchema").getString("type")))
                throw new IllegalArgumentException("Invalid tool");
        }
        router.add("ext_" + group, tools, (name, args) -> {
            synchronized (adapter) {
                return (JSONObject) call.invoke(adapter, name, args);
            }
        });
    }
}
