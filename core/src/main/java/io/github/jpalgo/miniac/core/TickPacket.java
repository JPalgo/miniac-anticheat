package io.github.jpalgo.miniac.core;

/**
 * One buffered client packet plus the player state at the moment it arrived. This is the input of
 * {@link PacketSequenceAnalyzer}; the plugin fills it from the real network packets.
 */
public final class TickPacket {
    public final PacketKind kind;
    /** arrival time in nanoseconds ({@code System.nanoTime()}) */
    public final long time;

    // player state when the packet arrived
    public double x, y, z;
    public float yaw, pitch;
    public boolean posKnown, rotKnown;

    // movement
    public boolean hasRot, sustained;
    public float moveYaw, movePitch;

    // actions
    public int slot = -1, entityId = -1, sequence = -1;
    public int bx, by, bz, face = -1;
    public double cx, cy, cz;

    // inventory clicks
    public int containerId = -1, slotNum = -1, button = -1;
    public ClickKind clickType = ClickKind.OTHER;
    public boolean prevMoveSustained;
    public long prevMoveAge = Long.MAX_VALUE;

    public TickPacket(PacketKind kind, long time) {
        this.kind = kind;
        this.time = time;
    }

    /** Snapshot of the player's state when this packet arrived. */
    public TickPacket state(double x, double y, double z, float yaw, float pitch, boolean posKnown, boolean rotKnown) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.posKnown = posKnown;
        this.rotKnown = rotKnown;
        return this;
    }

    /** Packets that do something to the world: attack, interact, place a block, use an item. */
    public boolean isTrigger() {
        return kind == PacketKind.ATTACK || kind == PacketKind.INTERACT
                || kind == PacketKind.USE_ON || kind == PacketKind.USE;
    }

    /** Inventory click that touches the offhand slot (the way a totem is moved into the offhand). */
    public boolean offhandClick() {
        return kind == PacketKind.CLICK && ((containerId == 0 && slotNum == 45)
                || (clickType == ClickKind.SWAP && button == 40));
    }
}
