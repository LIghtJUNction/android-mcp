package io.github.lightjunction.androidmcp.core.control;

import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

/** Caller holds the SecondaryApps monitor. Only track packages with a live scoped adapter. */
final class SecondaryGrants {
    private final HashMap<String,String> active=new HashMap<>();

    String forTarget(String pkg,boolean allowed) {
        if (!allowed) {
            invalidate(pkg);
            return "";
        }
        return active.computeIfAbsent(pkg,key -> UUID.randomUUID().toString());
    }

    void invalidate(String pkg) { active.remove(pkg); }

    void restrict(Set<String> chosen) {
        if (chosen!=null) active.keySet().retainAll(chosen);
    }
}
