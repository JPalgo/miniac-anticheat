package io.github.jpalgo.miniac.core;

import java.util.OptionalDouble;

/**
 * Horizontal speed averaged over one-second windows. Averaging over a full second absorbs the
 * short bursts of lag compensation that make per-tick speed checks noisy.
 */
public final class SpeedMonitor {
    public static final long WINDOW_MS = 1000;

    private long windowStart;
    private double distance;

    /**
     * Adds one movement. Returns the average blocks per second once the window is complete and
     * starts the next window.
     */
    public OptionalDouble add(double dx, double dz, long nowMs) {
        if (windowStart == 0) reset(nowMs);
        distance += Math.hypot(dx, dz);
        long elapsed = nowMs - windowStart;
        if (elapsed < WINDOW_MS) return OptionalDouble.empty();
        double bps = distance * 1000.0 / elapsed;
        reset(nowMs);
        return OptionalDouble.of(bps);
    }

    public void reset(long nowMs) {
        windowStart = nowMs;
        distance = 0;
    }

    /** Effective limit in blocks per second for the current situation. */
    public static double limit(double maxBps, double attributeMultiplier,
                               boolean recentIce, boolean recentHeadHit, boolean recentVelocity) {
        double limit = maxBps * attributeMultiplier;
        if (recentIce) limit *= 2.6;
        if (recentHeadHit) limit *= 1.4;
        if (recentVelocity) limit *= 2.0;
        return limit;
    }

    /**
     * Multiplier for speed effects and attribute modifiers. The base limit already includes
     * sprinting, so the sprint bonus (x1.3) is divided out of the attribute value first.
     */
    public static double attributeMultiplier(double movementSpeedAttribute, boolean sprinting) {
        double v = sprinting ? movementSpeedAttribute / 1.3 : movementSpeedAttribute;
        return Math.max(1.0, v / 0.1);
    }
}
