package io.github.jpalgo.miniac.core;

import java.util.Optional;

/**
 * Vanilla vertical movement. Every tick a player in the air keeps the previous vertical velocity,
 * applies gravity and then drag:
 * <pre>v(t + 1) = (v(t) - 0.08) * 0.98</pre>
 * The client reports its position once per tick, so the delta between two position packets is the
 * velocity of that tick and can be compared with this prediction.
 */
public final class VerticalPhysics {
    public static final double GRAVITY = 0.08;
    public static final double DRAG = 0.98;
    /** Initial upward velocity of a normal jump. */
    public static final double JUMP_VELOCITY = 0.42;

    private VerticalPhysics() {
    }

    /** Vertical delta the next tick should have, given the last observed one. */
    public static double predictNextDeltaY(double lastDeltaY) {
        return (lastDeltaY - GRAVITY) * DRAG;
    }

    /**
     * Fly check. Returns a human readable reason when the movement is impossible for a player that
     * is neither on the ground nor affected by an exemption (velocity, liquid, levitation, ...).
     *
     * @param dy        vertical delta of this tick
     * @param lastDy    vertical delta of the previous tick
     * @param airTicks  consecutive ticks without ground contact (including this one)
     * @param jumpBoost jump boost amplifier + 1, or 0 when the effect is absent
     */
    public static Optional<String> flyViolation(double dy, double lastDy, int airTicks, int jumpBoost) {
        double expected = predictNextDeltaY(lastDy);
        if (dy > 0 && airTicks > 8 + jumpBoost * 2) {
            return Optional.of("rising in mid-air, tick " + airTicks);
        }
        if (dy > 0.5 + jumpBoost * 0.1) {
            return Optional.of(String.format("jump too high dy=%.3f", dy));
        }
        if (airTicks > 2 && dy - expected > 0.05) {
            return Optional.of(String.format("ignores gravity dy=%.3f expected=%.3f", dy, expected));
        }
        return Optional.empty();
    }
}
