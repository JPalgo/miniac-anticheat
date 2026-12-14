package io.github.jpalgo.miniac.core;

import java.util.ArrayDeque;

/**
 * Movement limits inside a cobweb.
 * <p>
 * Vanilla multiplies the movement of a player inside a web by (0.25, 0.05, 0.25) and zeroes the
 * velocity. From the second tick in the web a player can therefore move at most ~0.043 blocks per
 * tick on the ground (sprinting) and ~0.0065 in the air, rise once by 0.021 (jump) and sinks at a
 * constant ~0.004 per tick. State is kept per player; feed it one movement per tick.
 */
public final class WebMovementRules {
    private static final long SECOND_NS = 1_000_000_000L;

    private int ticksInWeb;
    private int rise;
    private int fall;
    private final ArrayDeque<double[]> window = new ArrayDeque<>();

    /** Max horizontal blocks per tick on the ground for a movement-speed attribute value. */
    public static double maxGroundStep(double speedAttribute) {
        // ground acceleration = speed * 0.216 / 0.546^3, times the web factor 0.25; 0.13 = sprint speed
        return Math.max(speedAttribute, 0.13) * 0.3317;
    }

    /** Counts a tick inside the web; returns the number of ticks so far (1 = entry tick). */
    public int enterTick() {
        return ++ticksInWeb;
    }

    /**
     * Evaluates one movement inside the web.
     *
     * @return reason when the movement is impossible, else null
     */
    public String evaluate(double dx, double dy, double dz, boolean groundFrom, boolean groundTo,
                           double speedAttribute, int jumpBoost, long timeNs) {
        double dh = Math.hypot(dx, dz);
        double maxGround = maxGroundStep(speedAttribute);
        double maxH = (groundFrom ? maxGround : 0.0065) + 0.03;
        // stepping up a slab or stair is allowed
        boolean stepUp = groundFrom && groundTo && dy > 0 && dy <= 0.6001;

        if (dy > 0.0005 && !stepUp) rise++;
        else rise = 0;
        if (dy < -0.012) fall++;
        else fall = 0;

        String reason = null;
        if (dh > maxH) {
            reason = String.format("movement in web %.3f > %.3f blocks/tick", dh, maxH);
        } else if (!stepUp && dy > 0.031 + 0.005 * jumpBoost) {
            reason = String.format("rising in web dy=%.3f", dy);
        } else if (rise >= 2) {
            reason = "flying in web (" + rise + " ticks upward)";
        } else if (fall >= 3) {
            reason = String.format("sinking too fast in web dy=%.3f", dy);
        }

        // Timer: single ticks may be legal, but there are too many of them per second
        window.addLast(new double[]{timeNs, Math.sqrt(dx * dx + dy * dy + dz * dz)});
        while (!window.isEmpty() && timeNs - (long) window.peekFirst()[0] > SECOND_NS) {
            window.pollFirst();
        }
        if (reason == null && window.size() > 20) {
            double sum = 0;
            for (double[] e : window) sum += e[1];
            double limit = 20 * maxGround * 2.2 + 0.3;
            if (sum > limit) reason = String.format("too much movement in web: %.2f blocks/s (timer)", sum);
        }
        return reason;
    }

    /** Leaves the web (or restarts tracking after a violation). */
    public void reset() {
        ticksInWeb = 0;
        rise = 0;
        fall = 0;
        window.clear();
    }
}
