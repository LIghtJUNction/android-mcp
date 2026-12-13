package io.github.lightjunction.androidmcp.core;

import java.util.Set;
import java.util.TreeSet;

/** A read-only view of startup capabilities, with no credentials or host references. */
public final class PluginEnvironment {
    private static volatile Set<String> scope = Set.of();
    private static volatile boolean independent, persistent;
    private PluginEnvironment() {}
    static void configure(String[] argv, boolean http) {
        TreeSet<String> allowed = new TreeSet<>();
        for (String arg : argv) {
            if (arg.equals("--independent")) independent = true;
            if (arg.startsWith("--background="))
                for (String pkg : arg.substring(13).split(","))
                    if (pkg.matches("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z0-9_]+)+")) allowed.add(pkg);
        }
        scope=Set.copyOf(allowed);
        persistent=http;
    }
    public static Set<String> scope() { return scope; }
    public static boolean independent() { return independent; }
    public static boolean persistent() { return persistent; }
}
