package io.github.jpalgo.miniac.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Click statistics for the autoclicker check: clicks per second over one-second windows, plus the
 * spread of the intervals between clicks (humans are irregular, simple macros are not).
 */
public final class ClickStats {
    public static final long WINDOW_MS = 1000;

    /** Statistics of one completed window. */
    public record Summary(int clicks, double meanIntervalMs, double stdDevMs) {
        /** More clicks per second than a human can sustain. */
        public boolean tooFast(int maxCps) {
            return clicks > maxCps;
        }

        /**
         * Suspiciously even rhythm: enough clicks to judge, and an interval deviation below the
         * threshold. A threshold of 0 (or less) disables the rule.
         */
        public boolean tooConsistent(double minStdDevMs, int minClicks) {
            return minStdDevMs > 0 && clicks >= minClicks && stdDevMs < minStdDevMs;
        }
    }

    private final List<Long> times = new ArrayList<>();
    private long windowStart;

    /** Registers a click; returns the summary of the previous window when this click starts a new one. */
    public Summary click(long nowMs) {
        Summary done = null;
        if (nowMs - windowStart >= WINDOW_MS) {
            done = summarize();
            times.clear();
            windowStart = nowMs;
        }
        times.add(nowMs);
        return done;
    }

    /** Forgets the current window (used while digging, when the client swings every tick). */
    public void reset(long nowMs) {
        times.clear();
        windowStart = nowMs;
    }

    private Summary summarize() {
        int n = times.size();
        if (n < 2) return new Summary(n, 0, 0);
        double mean = (double) (times.get(n - 1) - times.get(0)) / (n - 1);
        double var = 0;
        for (int i = 1; i < n; i++) {
            double d = (times.get(i) - times.get(i - 1)) - mean;
            var += d * d;
        }
        return new Summary(n, mean, Math.sqrt(var / (n - 1)));
    }
}
