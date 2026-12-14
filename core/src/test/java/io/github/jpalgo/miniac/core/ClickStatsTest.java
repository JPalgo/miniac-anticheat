package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ClickStatsTest {

    private static ClickStats.Summary feed(ClickStats stats, long start, long... gaps) {
        stats.click(start); // opens the window
        long t = start;
        for (long gap : gaps) {
            t += gap;
            assertNull(stats.click(t));
        }
        return stats.click(start + 1000); // first click after one second closes the window
    }

    @Test
    void countsClicksPerWindow() {
        ClickStats stats = new ClickStats();
        long[] gaps = new long[19];
        java.util.Arrays.fill(gaps, 50); // 20 clicks in 950 ms
        ClickStats.Summary s = feed(stats, 2_000, gaps);
        assertNotNull(s);
        assertEquals(20, s.clicks());
        assertTrue(s.tooFast(18));
        assertFalse(s.tooFast(20));
    }

    @Test
    void normalClickingIsNotTooFast() {
        ClickStats.Summary s = feed(new ClickStats(), 2_000, 120, 95, 140, 110, 160, 90, 130);
        assertNotNull(s);
        assertEquals(8, s.clicks());
        assertFalse(s.tooFast(18));
    }

    @Test
    void perfectlyEvenRhythmHasZeroDeviation() {
        long[] gaps = new long[11];
        java.util.Arrays.fill(gaps, 80);
        ClickStats.Summary s = feed(new ClickStats(), 2_000, gaps);
        assertEquals(0, s.stdDevMs(), 1e-9);
        assertEquals(80, s.meanIntervalMs(), 1e-9);
        assertTrue(s.tooConsistent(5, 10));
    }

    @Test
    void humanJitterIsNotConsistentEnough() {
        ClickStats.Summary s = feed(new ClickStats(), 2_000, 40, 90, 55, 110, 45, 85, 70, 100, 50, 80, 60);
        assertTrue(s.stdDevMs() > 20, "stddev " + s.stdDevMs());
        assertFalse(s.tooConsistent(5, 10));
    }

    @Test
    void consistencyRuleIsDisabledByZeroThresholdAndNeedsEnoughClicks() {
        ClickStats.Summary even = new ClickStats.Summary(12, 80, 0);
        assertFalse(even.tooConsistent(0, 10));
        ClickStats.Summary few = new ClickStats.Summary(4, 80, 0);
        assertFalse(few.tooConsistent(5, 10));
    }

    @Test
    void resetForgetsTheCurrentWindow() {
        ClickStats stats = new ClickStats();
        stats.click(1_000);
        stats.click(1_050);
        stats.reset(1_100);
        stats.click(1_150);
        ClickStats.Summary s = stats.click(2_200);
        assertNotNull(s);
        assertEquals(1, s.clicks());
    }
}
