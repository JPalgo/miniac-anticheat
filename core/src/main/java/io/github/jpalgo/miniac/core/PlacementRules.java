package io.github.jpalgo.miniac.core;

/** Validates a block placement packet against the player's position and view direction. */
public final class PlacementRules {
    /** Farthest allowed distance from the eye to the click point (vanilla reach is 4.5, plus latency slack). */
    public static final double MAX_CLICK_DISTANCE = 6.5;
    private static final double BLOCK_MARGIN = 0.3;

    private PlacementRules() {
    }

    /**
     * Returns a reason when the packet could not have been produced by a vanilla client, else null.
     * <ol>
     *   <li>the click point must lie on the clicked block,</li>
     *   <li>it must be within reach of the eye,</li>
     *   <li>the view ray (rotation of the same tick) must pass through the clicked block.</li>
     * </ol>
     * The eye height depends on the pose (standing 1.62, sneaking 1.27), and the server learns the
     * pose with a delay, so every plausible height is tried before a packet is rejected.
     */
    public static String check(TickPacket h, float yaw, float pitch, double eyeHeight) {
        if (h.cx < h.bx - 0.01 || h.cx > h.bx + 1.01 || h.cy < h.by - 0.01 || h.cy > h.by + 1.01
                || h.cz < h.bz - 0.01 || h.cz > h.bz + 1.01) {
            return "click point outside the clicked block";
        }
        double[] heights = {eyeHeight, 1.62, 1.27, eyeHeight * 1.27 / 1.62, eyeHeight * 1.62 / 1.27};
        double best = Double.MAX_VALUE;
        for (double eh : heights) {
            best = Math.min(best, Math.sqrt(sq(h.cx - h.x) + sq(h.cy - (h.y + eh)) + sq(h.cz - h.z)));
        }
        if (best > MAX_CLICK_DISTANCE) return String.format("block too far away (%.1f)", best);

        Aabb block = new Aabb(h.bx - BLOCK_MARGIN, h.by - BLOCK_MARGIN, h.bz - BLOCK_MARGIN,
                h.bx + 1 + BLOCK_MARGIN, h.by + 1 + BLOCK_MARGIN, h.bz + 1 + BLOCK_MARGIN);
        double[] dir = ReachMath.direction(yaw, pitch);
        for (double eh : heights) {
            if (ReachMath.rayHitsBox(h.x, h.y + eh, h.z, dir[0], dir[1], dir[2], block, ReachMath.MAX_RAY)) {
                return null;
            }
        }
        return String.format("block outside the crosshair (yaw %.0f, pitch %.0f)", yaw, pitch);
    }

    private static double sq(double v) {
        return v * v;
    }
}
