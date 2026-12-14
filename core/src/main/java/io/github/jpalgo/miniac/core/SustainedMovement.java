package io.github.jpalgo.miniac.core;

/**
 * Decides from packet timing whether the player is actively steering.
 * <p>
 * Without pressed keys the horizontal speed can only shrink (friction: ground x0.55, air and ice x0.91).
 * Keeping or increasing the speed therefore means movement keys are held. The inventory-move and
 * auto-totem checks use this to tell "clicking while standing still" from "clicking while walking".
 */
public final class SustainedMovement {
    /** Via-translated clients have no tick-end packet: a previous move older than this is not "last tick". */
    public static final long VIA_MOVE_GAP_NS = 75_000_000L;

    private SustainedMovement() {
    }

    /**
     * Speed of the previous tick, or -1 when it is unknown.
     *
     * @param nativeTicks       client sends a tick-end packet (1.21.2+)
     * @param tickEndsSinceMove tick-end packets since the last move packet
     * @param lastSpeed         horizontal speed of the last move packet
     * @param sinceLastMoveNs   nanoseconds since the last move packet
     */
    public static double previousSpeed(boolean nativeTicks, int tickEndsSinceMove, double lastSpeed, long sinceLastMoveNs) {
        if (nativeTicks) {
            // one tick end since the last move = previous tick; two or more = the player stood still
            return tickEndsSinceMove == 1 ? lastSpeed : (tickEndsSinceMove >= 2 ? 0 : -1);
        }
        return sinceLastMoveNs <= VIA_MOVE_GAP_NS ? lastSpeed : -1;
    }

    /** True when {@code speed} cannot be explained by friction alone. */
    public static boolean isSustained(double speed, double previousSpeed) {
        return previousSpeed >= 0 && speed > 0.1 && speed > previousSpeed * 0.92 + 0.01;
    }
}
