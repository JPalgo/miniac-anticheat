package io.github.jpalgo.miniac.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A violation found on the network thread. It is a plain data holder: the alert and the undoing of
 * its side effects (block resync, inventory resync, setback) happen later on the main server thread.
 */
public final class Violation {
    /**
     * Some checks can only be named once the world state is known on the main thread
     * (shield-break vs. killaura, scaffold vs. autotrap).
     */
    public enum Kind { FIXED, SILENT_SWITCH, ACTION_AND_CLICK, PLACE }

    public final Kind kind;
    public String check;
    public String detail;

    // what has to be undone on the client
    public boolean resyncInventory;
    public boolean closeInventory;
    public double[] setback;
    /** {x, y, z, face ordinal} of clicked blocks the client must be told about again */
    public final List<int[]> blocks = new ArrayList<>();
    /** block action sequence numbers that must still be acknowledged to the client */
    public final List<Integer> acks = new ArrayList<>();

    // data used to resolve the final check name
    public final List<Integer> attackIds = new ArrayList<>();
    /** hotbar slot (0-8) the player switched to silently */
    public int switchSlot = -1;
    /** inventory menu slot swapped into the hand (SWAP click) */
    public int swapMenuSlot = -1;
    public boolean offhandClick;

    public Violation(Kind kind, String check, String detail) {
        this.kind = kind;
        this.check = check;
        this.detail = detail;
    }
}
