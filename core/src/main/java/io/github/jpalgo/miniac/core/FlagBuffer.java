package io.github.jpalgo.miniac.core;

/**
 * Small hit counter used to absorb single false positives: a check only flags after it has
 * misfired several times in a row, and every clean observation lowers the counter again.
 */
public final class FlagBuffer {
    private int value;

    /** Registers a suspicious observation; true when the counter reached {@code threshold}. */
    public boolean hit(int threshold) {
        return ++value >= threshold;
    }

    /** Registers a clean observation. */
    public void ok() {
        if (value > 0) value--;
    }

    public void set(int value) {
        this.value = value;
    }

    public void reset() {
        value = 0;
    }

    public int value() {
        return value;
    }
}
