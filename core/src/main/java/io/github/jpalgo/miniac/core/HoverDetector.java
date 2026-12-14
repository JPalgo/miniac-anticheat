package io.github.jpalgo.miniac.core;

/** Detects a player who stays at the same height in mid-air for too many ticks. */
public final class HoverDetector {
    private static final double SAME_HEIGHT_EPSILON = 0.01;

    private boolean hasLast;
    private double lastY;
    private int ticks;

    /**
     * Call once per server tick.
     *
     * @param y         current height
     * @param skip      true when the player is grounded or otherwise exempt (resets the counter)
     * @param sameWorld false when the player changed world since the last call
     * @param maxTicks  ticks at a constant height that count as hovering
     * @return true when the player has hovered for {@code maxTicks} ticks (the counter restarts)
     */
    public boolean tick(double y, boolean skip, boolean sameWorld, int maxTicks) {
        boolean hovering = false;
        if (skip) {
            ticks = 0;
        } else if (hasLast && sameWorld && Math.abs(y - lastY) < SAME_HEIGHT_EPSILON) {
            if (++ticks >= maxTicks) {
                ticks = 0;
                hovering = true;
            }
        } else {
            ticks = 0;
        }
        lastY = y;
        hasLast = true;
        return hovering;
    }

    public void reset() {
        ticks = 0;
    }

    public int ticks() {
        return ticks;
    }
}
