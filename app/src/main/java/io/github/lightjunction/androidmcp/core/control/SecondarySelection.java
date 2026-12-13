package io.github.lightjunction.androidmcp.core.control;

import java.util.*;

/** No saved selection means the current and future eligible apps. An empty set means none. */
final class SecondarySelection {
    enum Bulk { ALL, INVERT, NONE }
    final Set<String> chosen;
    private final Set<String> eligible;
    private boolean automatic;

    SecondarySelection(Collection<String> available, Set<String> saved) {
        eligible = Set.copyOf(available);
        automatic = saved == null;
        chosen = new TreeSet<>(automatic ? eligible : saved);
        chosen.retainAll(eligible);
    }

    void toggle(String pkg) {
        if (!eligible.contains(pkg)) throw new IllegalArgumentException();
        if (!chosen.remove(pkg)) chosen.add(pkg);
        automatic = false;
    }

    void change(Collection<String> visible, Bulk action, boolean filtered) {
        Set<String> targets = Set.copyOf(visible);
        if (!eligible.containsAll(targets)) throw new IllegalArgumentException();
        if (targets.isEmpty()) return;
        if (action == Bulk.NONE) chosen.removeAll(targets);
        else if (action == Bulk.ALL) chosen.addAll(targets);
        else for (String pkg : targets) toggle(pkg);
        automatic = action == Bulk.ALL && !filtered && targets.equals(eligible);
    }

    static boolean matches(String pkg, String label, String needle) {
        return pkg.toLowerCase(Locale.ROOT).contains(needle) || label.toLowerCase(Locale.ROOT).contains(needle);
    }

    boolean automatic() { return automatic; }
    Set<String> snapshot() { return automatic ? null : new TreeSet<>(chosen); }
}
