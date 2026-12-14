package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class SpeedMonitorTest {

    @Test
    void reportsAverageOnlyWhenTheWindowCloses() {
        SpeedMonitor m = new SpeedMonitor();
        long t = 10_000;
        OptionalDouble result = OptionalDouble.empty();
        // 21 moves of 0.3 blocks, 50 ms apart -> 1000 ms window
        for (int i = 0; i <= 20; i++) {
            result = m.add(0.3, 0, t + i * 50L);
            if (i < 20) assertTrue(result.isEmpty(), "window still open at move " + i);
        }
        assertTrue(result.isPresent());
        assertEquals(6.3, result.getAsDouble(), 0.01);
    }

    @Test
    void windowRestartsAfterReporting() {
        SpeedMonitor m = new SpeedMonitor();
        m.add(1, 0, 5_000);
        assertTrue(m.add(1, 0, 6_000).isPresent());
        assertTrue(m.add(1, 0, 6_100).isEmpty());
    }

    @Test
    void sprintJumpingStaysUnderTheDefaultLimit() {
        // vanilla sprint-jumping is about 7.1 blocks/s, default limit 7.8
        double limit = SpeedMonitor.limit(7.8, SpeedMonitor.attributeMultiplier(0.13, true), false, false, false);
        assertTrue(7.1 < limit);
    }

    @Test
    void limitIsRelaxedForIceHeadHitAndVelocity() {
        assertEquals(7.8 * 2.6, SpeedMonitor.limit(7.8, 1, true, false, false), 1e-9);
        assertEquals(7.8 * 1.4, SpeedMonitor.limit(7.8, 1, false, true, false), 1e-9);
        assertEquals(7.8 * 2.0, SpeedMonitor.limit(7.8, 1, false, false, true), 1e-9);
    }

    @Test
    void attributeMultiplierScalesWithSpeedEffectsButNeverBelowOne() {
        assertEquals(1.0, SpeedMonitor.attributeMultiplier(0.1, false), 1e-9);
        assertEquals(1.0, SpeedMonitor.attributeMultiplier(0.13, true), 1e-9); // plain sprint
        assertEquals(1.2, SpeedMonitor.attributeMultiplier(0.12, false), 1e-9); // speed effect, walking
        assertEquals(1.0, SpeedMonitor.attributeMultiplier(0.05, false), 1e-9); // slowness never lowers the limit
    }
}
