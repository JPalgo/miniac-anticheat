package io.github.jpalgo.miniac.core;

/** Coarse classification of the client packets the guard cares about. */
public enum PacketKind {
    TICK_END, MOVE, SLOT, ATTACK, INTERACT, INTERACT_AT, USE_ON, USE, SWING_MAIN, SWING_OFF,
    CLICK, CLOSE, RELEASE, ACTION, INPUT, OTHER
}
