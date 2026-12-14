package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WebMovementRulesTest {
    private static final long TICK_NS = 50_000_000L;

    @Test
    void groundStepScalesWithSpeedAndSprintIsTheFloor() {
        assertEquals(0.13 * 0.3317, WebMovementRules.maxGroundStep(0.1), 1e-9);
        assertEquals(0.13 * 0.3317, WebMovementRules.maxGroundStep(0.13), 1e-9);
        assertTrue(WebMovementRules.maxGroundStep(0.2) > WebMovementRules.maxGroundStep(0.13));
    }

    @Test
    void slowWalkingOnTheGroundIsLegal() {
        WebMovementRules r = new WebMovementRules();
        for (int i = 0; i < 40; i++) {
            assertNull(r.evaluate(0.02, 0, 0, true, true, 0.1, 0, i * TICK_NS), "tick " + i);
        }
    }

    @Test
    void walkingAtNormalSpeedThroughAWebIsFlagged() {
        WebMovementRules r = new WebMovementRules();
        String reason = r.evaluate(0.22, 0, 0, true, true, 0.1, 0, 0);
        assertNotNull(reason);
        assertTrue(reason.startsWith("movement in web"));
    }

    @Test
    void airMovementLimitIsMuchTighterThanGroundMovement() {
        WebMovementRules r = new WebMovementRules();
        assertNull(r.evaluate(0.04, 0, 0, true, true, 0.1, 0, 0));
        assertNotNull(r.evaluate(0.08, 0, 0, false, false, 0.1, 0, TICK_NS));
    }

    @Test
    void oneJumpImpulseIsAllowedButRepeatedRisingIsFlying() {
        WebMovementRules r = new WebMovementRules();
        assertNull(r.evaluate(0, 0.021, 0, false, false, 0.1, 0, 0));
        assertNotNull(r.evaluate(0, 0.02, 0, false, false, 0.1, 0, TICK_NS)); // second rising tick in a row
    }

    @Test
    void steppingUpASlabIsNotRising() {
        WebMovementRules r = new WebMovementRules();
        assertNull(r.evaluate(0.02, 0.5, 0, true, true, 0.1, 0, 0));
    }

    @Test
    void fallingFasterThanTheWebAllowsIsFlagged() {
        WebMovementRules r = new WebMovementRules();
        assertNull(r.evaluate(0, -0.05, 0, false, false, 0.1, 0, 0));
        assertNull(r.evaluate(0, -0.05, 0, false, false, 0.1, 0, TICK_NS));
        assertNotNull(r.evaluate(0, -0.05, 0, false, false, 0.1, 0, 2 * TICK_NS));
    }

    @Test
    void timerCatchesTooManyLegalLookingTicksPerSecond() {
        WebMovementRules r = new WebMovementRules();
        String reason = null;
        // 40 movements within one second, each individually under the per-tick limit
        for (int i = 0; i < 40 && reason == null; i++) {
            reason = r.evaluate(0.07, 0, 0, true, true, 0.1, 0, i * 25_000_000L);
        }
        assertNotNull(reason);
        assertTrue(reason.contains("timer"), reason);
    }

    @Test
    void resetClearsTheTickCounterAndWindow() {
        WebMovementRules r = new WebMovementRules();
        assertEquals(1, r.enterTick());
        assertEquals(2, r.enterTick());
        r.reset();
        assertEquals(1, r.enterTick());
    }
}
