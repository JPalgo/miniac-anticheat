package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ViolationLevelsTest {

    @Test
    void addAccumulatesPerCheck() {
        ViolationLevels vl = new ViolationLevels();
        assertEquals(1, vl.add("fly"));
        assertEquals(2, vl.add("fly"));
        assertEquals(1, vl.add("speed"));
        assertEquals(2, vl.get("fly"));
        assertEquals(0, vl.get("reach"));
    }

    @Test
    void decayLowersEveryBucketAndDropsEmptyOnes() {
        ViolationLevels vl = new ViolationLevels();
        vl.add("fly");
        vl.add("fly");
        vl.add("speed");
        vl.decay();
        assertEquals(1, vl.get("fly"));
        assertFalse(vl.snapshot().containsKey("speed"));
        vl.decay();
        assertTrue(vl.isEmpty());
    }

    @Test
    void thresholdZeroNeverKicks() {
        assertFalse(ViolationLevels.reachesThreshold(1000, 0));
        assertFalse(ViolationLevels.reachesThreshold(24, 25));
        assertTrue(ViolationLevels.reachesThreshold(25, 25));
    }

    @Test
    void snapshotIsSortedByCheckName() {
        ViolationLevels vl = new ViolationLevels();
        vl.add("speed");
        vl.add("fly");
        vl.add("reach");
        assertEquals(java.util.List.of("fly", "reach", "speed"), java.util.List.copyOf(vl.snapshot().keySet()));
    }

    @Test
    void clearRemovesEverything() {
        ViolationLevels vl = new ViolationLevels();
        vl.add("hitbox");
        vl.clear();
        assertTrue(vl.isEmpty());
    }
}
