package io.github.jpalgo.miniac.core;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Per-check violation levels (VL) of one player. Every flag adds 1 to the bucket of its check;
 * a periodic {@link #decay()} removes 1 from every bucket, so only sustained misbehaviour accumulates.
 */
public final class ViolationLevels {
    private final Map<String, Double> levels = new TreeMap<>();

    /** Adds one violation and returns the new level of that check. */
    public double add(String check) {
        return levels.merge(check, 1.0, Double::sum);
    }

    public double get(String check) {
        return levels.getOrDefault(check, 0.0);
    }

    /** Lowers every bucket by one and drops the empty ones. */
    public void decay() {
        levels.replaceAll((check, vl) -> Math.max(0, vl - 1));
        levels.values().removeIf(vl -> vl <= 0);
    }

    public void clear() {
        levels.clear();
    }

    public boolean isEmpty() {
        return levels.isEmpty();
    }

    /** Read-only view for display, sorted by check name. */
    public Map<String, Double> snapshot() {
        return Collections.unmodifiableMap(new TreeMap<>(levels));
    }

    /** A threshold of 0 (or less) means "never kick for this check". */
    public static boolean reachesThreshold(double vl, int kickVl) {
        return kickVl > 0 && vl >= kickVl;
    }
}
