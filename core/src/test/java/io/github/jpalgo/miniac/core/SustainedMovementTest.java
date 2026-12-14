package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SustainedMovementTest {

    @Test
    void frictionAloneNeverLooksSustained() {
        double speed = 0.28;
        for (int i = 0; i < 10; i++) {
            double next = speed * 0.91; // slowest friction (air / ice)
            assertFalse(SustainedMovement.isSustained(next, speed), "tick " + i);
            speed = next;
        }
    }

    @Test
    void constantOrGrowingSpeedIsSustained() {
        assertTrue(SustainedMovement.isSustained(0.22, 0.22));
        assertTrue(SustainedMovement.isSustained(0.25, 0.20));
    }

    @Test
    void slowMovementIsNeverJudged() {
        assertFalse(SustainedMovement.isSustained(0.05, 0.01));
    }

    @Test
    void unknownPreviousSpeedIsNotSustained() {
        assertFalse(SustainedMovement.isSustained(0.3, -1));
    }

    @Test
    void nativeClientsUseTickEndCounting() {
        assertEquals(0.2, SustainedMovement.previousSpeed(true, 1, 0.2, 0));
        assertEquals(0.0, SustainedMovement.previousSpeed(true, 3, 0.2, 0));
        assertEquals(-1.0, SustainedMovement.previousSpeed(true, 0, 0.2, 0));
    }

    @Test
    void viaClientsUsePacketTiming() {
        assertEquals(0.2, SustainedMovement.previousSpeed(false, 0, 0.2, 50_000_000L));
        assertEquals(-1.0, SustainedMovement.previousSpeed(false, 0, 0.2, 90_000_000L));
    }
}
