package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VerticalPhysicsTest {

    @Test
    void predictsVanillaGravityStep() {
        // a normal jump: 0.42 -> 0.3332 -> 0.2481 ...
        assertEquals(0.3332, VerticalPhysics.predictNextDeltaY(0.42), 1e-4);
        assertEquals(0.2481, VerticalPhysics.predictNextDeltaY(0.3332), 1e-4);
    }

    @Test
    void terminalVelocityIsApproached() {
        double dy = 0;
        for (int i = 0; i < 2000; i++) dy = VerticalPhysics.predictNextDeltaY(dy);
        // fixed point of v = (v - 0.08) * 0.98 is -3.92
        assertEquals(-3.92, dy, 1e-6);
    }

    @Test
    void legitimateJumpIsNeverFlagged() {
        double dy = VerticalPhysics.JUMP_VELOCITY;
        double last = 0;
        for (int airTicks = 1; airTicks <= 40; airTicks++) {
            assertTrue(VerticalPhysics.flyViolation(dy, last, airTicks, 0).isEmpty(),
                    "tick " + airTicks + " dy=" + dy);
            last = dy;
            dy = VerticalPhysics.predictNextDeltaY(dy);
        }
    }

    @Test
    void constantUpwardMotionIsFly() {
        // keeps rising at 0.1 per tick: gravity is ignored well before the 8-tick limit
        assertTrue(VerticalPhysics.flyViolation(0.1, 0.1, 4, 0).isPresent());
        assertTrue(VerticalPhysics.flyViolation(0.1, 0.1, 9, 0).isPresent());
    }

    @Test
    void hoveringDoesNotLookLikeGravity() {
        // after a jump the player freezes (dy = 0) although gravity should pull them down
        double expected = VerticalPhysics.predictNextDeltaY(-0.1);
        assertTrue(0 - expected > 0.05);
        assertTrue(VerticalPhysics.flyViolation(0, -0.1, 5, 0).isPresent());
    }

    @Test
    void oversizedJumpIsFlaggedButJumpBoostRaisesTheLimit() {
        assertTrue(VerticalPhysics.flyViolation(0.6, 0, 1, 0).isPresent());
        assertFalse(VerticalPhysics.flyViolation(0.6, 0, 1, 2).isPresent());
    }

    @Test
    void risingTooLongInTheAirIsFlagged() {
        // lastDy 0.0898 predicts 0.0096, so gravity is "obeyed" and only the ascent length is at issue
        assertTrue(VerticalPhysics.flyViolation(0.01, 0.0898, 9, 0).isPresent());
        // jump boost allows a longer ascent
        assertFalse(VerticalPhysics.flyViolation(0.01, 0.0898, 9, 1).isPresent());
    }
}
