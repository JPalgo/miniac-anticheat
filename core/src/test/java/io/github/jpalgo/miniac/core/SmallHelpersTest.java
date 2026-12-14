package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SmallHelpersTest {

    @Test
    void flagBufferNeedsSeveralHitsAndRecoversOnCleanObservations() {
        FlagBuffer b = new FlagBuffer();
        assertFalse(b.hit(3));
        assertFalse(b.hit(3));
        b.ok();
        assertFalse(b.hit(3)); // 2 again
        assertTrue(b.hit(3));
        b.reset();
        assertEquals(0, b.value());
    }

    @Test
    void flagBufferNeverGoesNegative() {
        FlagBuffer b = new FlagBuffer();
        b.ok();
        b.ok();
        assertEquals(0, b.value());
    }

    @Test
    void hoverDetectorFlagsAfterTheConfiguredNumberOfTicks() {
        HoverDetector h = new HoverDetector();
        h.tick(70.0, false, true, 5); // first sample, nothing to compare with
        for (int i = 1; i < 5; i++) assertFalse(h.tick(70.0, false, true, 5), "tick " + i);
        assertTrue(h.tick(70.0, false, true, 5));
        assertEquals(0, h.ticks(), "counter restarts after a flag");
    }

    @Test
    void hoverDetectorIgnoresFallingGroundedAndWorldChanges() {
        HoverDetector falling = new HoverDetector();
        for (int i = 0; i < 40; i++) assertFalse(falling.tick(70.0 - i * 0.5, false, true, 5));

        HoverDetector grounded = new HoverDetector();
        for (int i = 0; i < 40; i++) assertFalse(grounded.tick(70.0, true, true, 5));

        HoverDetector worldHop = new HoverDetector();
        for (int i = 0; i < 40; i++) assertFalse(worldHop.tick(70.0, false, false, 5));
    }
}
