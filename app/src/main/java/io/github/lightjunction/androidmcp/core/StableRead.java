package io.github.lightjunction.androidmcp.core;

/**
 * Bounded read-only sampling for a single window. Return null for an incomplete
 * frame, throw on ambiguity, loss of permission or changed window. Never wrap
 * an input or click in a sample. The caller owns pacing and the session check.
 */
public final class StableRead {
    private StableRead() {}

    @FunctionalInterface
    public interface Probe<T> { T read(int attempt) throws Exception; }

    /** Two consecutive equal, non-null immutable values. A conflicting result is terminal. */
    public static <T> T pair(int limit, Probe<T> probe) throws Exception {
        if (limit < 2 || limit > 6) throw new IllegalArgumentException("invalid sample budget");
        T seen = null;
        boolean previous = false;
        for (int i = 0; i < limit; i++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            T value = probe.read(i);
            if (value == null) {
                previous = false;
                continue;
            }
            if (seen != null && !seen.equals(value)) throw new IllegalStateException("observation_changed");
            if (previous) return value;
            seen = value;
            previous = true;
        }
        return null;
    }
}
