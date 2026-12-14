package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ReachMathTest {
    /** A 0.6 x 1.8 entity standing at the origin. */
    private static final Aabb TARGET = new Aabb(-0.3, 0, -0.3, 0.3, 1.8, 0.3);

    @Test
    void distanceToBoxIsZeroInsideAndMeasuresToTheNearestFace() {
        assertEquals(0, ReachMath.distanceToBox(0, 1, 0, TARGET), 1e-9);
        assertEquals(2.7, ReachMath.distanceToBox(0, 1, 3.0, TARGET), 1e-9);
        // diagonal: nearest point is the corner (0.3, 1.8, 0.3)
        assertEquals(Math.sqrt(0.7 * 0.7 * 3), ReachMath.distanceToBox(1.0, 2.5, 1.0, TARGET), 1e-9);
    }

    @Test
    void reachUsesRangePlusTolerance() {
        assertFalse(ReachMath.outOfReach(3.3, 3.0, 0.35));
        assertTrue(ReachMath.outOfReach(3.4, 3.0, 0.35));
    }

    @Test
    void directionMatchesMinecraftConventions() {
        double[] south = ReachMath.direction(0, 0);   // yaw 0 faces +Z
        assertEquals(0, south[0], 1e-9);
        assertEquals(1, south[2], 1e-9);
        double[] west = ReachMath.direction(90, 0);   // yaw 90 faces -X
        assertEquals(-1, west[0], 1e-9);
        double[] down = ReachMath.direction(0, 90);   // pitch 90 looks straight down
        assertEquals(-1, down[1], 1e-9);
    }

    @Test
    void aimingStraightAtTheTargetHits() {
        // eye 3 blocks north (-Z) of the target, looking south
        assertTrue(ReachMath.aimsAt(0, 1.62, -3, 0, 0, TARGET, 0));
    }

    @Test
    void aimingAwayMissesEvenWithLagAllowance() {
        assertFalse(ReachMath.aimsAt(0, 1.62, -3, 90, 0, TARGET, 0.4));
        assertFalse(ReachMath.aimsAt(0, 1.62, -3, 180, 0, TARGET, 0.4));
    }

    @Test
    void expansionForgivesSmallAimErrors() {
        // ~7 degrees off the center line at 3 blocks: 0.37 blocks sideways
        float yaw = (float) Math.toDegrees(Math.atan2(0.37, 3.0)) * -1f;
        assertFalse(ReachMath.aimsAt(0, 1.0, -3, yaw, 0, TARGET, 0));
        assertTrue(ReachMath.aimsAt(0, 1.0, -3, yaw, 0, TARGET, 0.4));
    }

    @Test
    void eyeInsideTheBoxAlwaysCountsAsAiming() {
        assertTrue(ReachMath.aimsAt(0, 1, 0, 123, 45, TARGET, 0));
    }

    @Test
    void rayStopsAtMaxDistance() {
        assertFalse(ReachMath.rayHitsBox(0, 1, -10, 0, 0, 1, TARGET, ReachMath.MAX_RAY));
        assertTrue(ReachMath.rayHitsBox(0, 1, -7, 0, 0, 1, TARGET, ReachMath.MAX_RAY));
    }

    @Test
    void angleToPointMeasuresDeviationFromTheLookVector() {
        double[] look = ReachMath.direction(0, 0);
        assertEquals(0, ReachMath.angleToPoint(look, 0, 0, 0, 0, 0, 5), 1e-6);
        assertEquals(90, ReachMath.angleToPoint(look, 0, 0, 0, 5, 0, 0), 1e-6);
        assertEquals(180, ReachMath.angleToPoint(look, 0, 0, 0, 0, 0, -5), 1e-6);
    }
}
