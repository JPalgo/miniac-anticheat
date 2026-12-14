package io.github.jpalgo.miniac.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Judges the packets of one client tick as a whole.
 * <p>
 * A vanilla client sends the packets of a tick in a fixed order, so some combinations cannot be
 * produced by an unmodified client no matter how fast the player is:
 * <ul>
 *   <li>a hotbar slot change is sent BEFORE an attack or item use, never after it,</li>
 *   <li>an attack is always followed by a main-hand swing,</li>
 *   <li>the tick in which a shield or bow is released cannot contain an attack,</li>
 *   <li>all block placements of one tick target the same block face,</li>
 *   <li>with an inventory screen open the client can neither attack, use items nor walk.</li>
 * </ul>
 * The analyzer returns which packets to drop (so the server never executes them) and the violations
 * found. It has no dependency on Netty or Bukkit; the plugin converts real packets to {@link TickPacket}.
 */
public final class PacketSequenceAnalyzer {
    /** Packets of one client tick arrive practically at once; separate ticks are ~50 ms apart. */
    public static final long BURST_NS = 5_000_000L;
    /** Inventory clicks that belong to one scripted action arrive within this gap. */
    public static final long CLICK_BURST_NS = 3_000_000L;
    /** Previous move must be this recent for the tick-before check on Via clients. */
    public static final long VIA_PREV_TICK_NS = 60_000_000L;

    /**
     * Server-side state needed to judge a tick.
     *
     * @param nativeTicks the client sends a tick-end packet (1.21.2+), so a list is exactly one tick
     * @param serverSlot  hotbar slot the server currently believes is selected
     * @param eyeHeight   current eye height of the player
     * @param inVehicle   riding players are not checked for placement geometry
     * @param active      which checks are enabled
     */
    public record Context(boolean nativeTicks, int serverSlot, double eyeHeight, boolean inVehicle,
                          Predicate<String> active) {
    }

    /** {@code drop[i]} = packet i must not reach the server. */
    public record Result(boolean[] drop, List<Violation> found) {
    }

    private final List<TickPacket> l;
    private final Context ctx;
    private final boolean[] drop;
    private final List<Violation> found = new ArrayList<>();
    private final int n;

    private PacketSequenceAnalyzer(List<TickPacket> packets, Context ctx) {
        this.l = packets;
        this.ctx = ctx;
        this.n = packets.size();
        this.drop = new boolean[n];
    }

    public static Result analyze(List<TickPacket> packets, Context ctx) {
        PacketSequenceAnalyzer a = new PacketSequenceAnalyzer(packets, ctx);
        a.run();
        return new Result(a.drop, a.found);
    }

    private boolean active(String check) {
        return ctx.active().test(check);
    }

    /** Are packets i and j part of the same client tick? */
    private boolean sameTick(int i, int j) {
        if (i > j) {
            int t = i;
            i = j;
            j = t;
        }
        if (ctx.nativeTicks()) return true; // the list is exactly one tick (it ends with the tick-end packet)
        for (int k = i + 1; k <= j; k++) {
            if (l.get(k).time - l.get(k - 1).time > BURST_NS) return false;
            PacketKind kk = l.get(k).kind;
            if (k < j && (kk == PacketKind.MOVE || kk == PacketKind.TICK_END)) return false;
        }
        return true;
    }

    private void run() {
        if (n == 0) return;
        if (ctx.nativeTicks() && l.get(n - 1).kind != PacketKind.TICK_END) return;

        silentSlotSwitch();
        actionAndInventoryClick();
        multipleTargets();
        attackWithoutSwing();
        attackWithShieldRelease();
        multipleBlocksPerTick();
        placementGeometry();
        totemBurst();
        clickBetweenWalkingTicks();
        keepServerSlotConsistent();
    }

    // ---- 1. Silent switch: slot -> attack / place -> slot back (auto weapon, silent block switch)
    private void silentSlotSwitch() {
        if (!(active("killaura") || active("shieldbreaker") || active("scaffold")
                || active("autotrap") || active("silentswitch"))) {
            return;
        }
        for (int j = 0; j < n; j++) {
            if (l.get(j).kind != PacketKind.SLOT || drop[j]) continue;
            int t = -1;
            for (int k = j - 1; k >= 0; k--) {
                if (l.get(k).isTrigger() && sameTick(k, j)) {
                    t = k;
                    break;
                }
            }
            if (t < 0) continue;
            int s = t;
            for (int k = t - 1; k >= 0 && sameTick(k, t); k--) {
                if (l.get(k).kind == PacketKind.SLOT) s = k;
            }
            Violation v = new Violation(Violation.Kind.SILENT_SWITCH, "silentswitch",
                    "slot change after an action in the same tick (silent item swap)");
            v.switchSlot = l.get(s).kind == PacketKind.SLOT ? l.get(s).slot : -1;
            for (int k = s; k <= j; k++) {
                TickPacket x = l.get(k);
                if (x.kind == PacketKind.SLOT || x.isTrigger()
                        || x.kind == PacketKind.SWING_MAIN || x.kind == PacketKind.SWING_OFF) {
                    if (!drop[k] && x.isTrigger()) addReverts(v, x);
                    drop[k] = true;
                }
            }
            found.add(v);
        }
    }

    // ---- 2. Action and inventory click in one tick (auto totem during combat, shield break from the inventory)
    private void actionAndInventoryClick() {
        if (!(active("inventorymove") || active("autototem") || active("shieldbreaker"))) return;
        for (int j = 0; j < n; j++) {
            if (l.get(j).kind != PacketKind.CLICK) continue;
            for (int t = j - 1; t >= 0; t--) {
                if (!l.get(t).isTrigger() || !sameTick(t, j)) continue;
                Violation v = new Violation(Violation.Kind.ACTION_AND_CLICK, "inventorymove",
                        "attack/use and inventory click in the same tick");
                for (int k = 0; k < n; k++) {
                    TickPacket x = l.get(k);
                    if (x.kind == PacketKind.CLICK && sameTick(Math.min(k, t), Math.max(k, t))) {
                        drop[k] = true;
                        if (x.offhandClick()) v.offhandClick = true;
                        if (x.clickType == ClickKind.SWAP && x.containerId == 0) v.swapMenuSlot = x.slotNum;
                    } else if (x.isTrigger() && k <= j && sameTick(k, j)) {
                        if (!drop[k]) addReverts(v, x);
                        drop[k] = true;
                    }
                }
                v.resyncInventory = true;
                found.add(v);
                return;
            }
        }
    }

    // ---- 3. Attacking several different entities in one tick (multi-target aura)
    private void multipleTargets() {
        if (!active("killaura")) return;
        for (int i = 0; i < n; i++) {
            if (l.get(i).kind != PacketKind.ATTACK || drop[i]) continue;
            for (int j = i + 1; j < n; j++) {
                TickPacket x = l.get(j);
                if (x.kind == PacketKind.ATTACK && !drop[j] && x.entityId != l.get(i).entityId && sameTick(i, j)) {
                    drop[j] = true;
                    found.add(new Violation(Violation.Kind.FIXED, "killaura", "attack on several targets in one tick"));
                }
            }
        }
    }

    // ---- 4. Attack that is not followed by a main-hand swing
    private void attackWithoutSwing() {
        if (!active("killaura")) return;
        for (int i = 0; i < n; i++) {
            if (l.get(i).kind != PacketKind.ATTACK || drop[i]) continue;
            PacketKind next = null;
            int nk = -1;
            for (int k = i + 1; k < n; k++) {
                PacketKind kk = l.get(k).kind;
                if (kk == PacketKind.SWING_MAIN || kk == PacketKind.SWING_OFF || kk == PacketKind.ATTACK
                        || kk == PacketKind.INTERACT || kk == PacketKind.USE_ON || kk == PacketKind.USE
                        || kk == PacketKind.SLOT || kk == PacketKind.CLICK || kk == PacketKind.MOVE
                        || (ctx.nativeTicks() && kk == PacketKind.TICK_END)) {
                    next = kk;
                    nk = k;
                    break;
                }
            }
            if (next == null || next == PacketKind.SWING_MAIN) continue; // no data, or correct
            drop[i] = true;
            if (next == PacketKind.SWING_OFF) drop[nk] = true;
            found.add(new Violation(Violation.Kind.FIXED, "killaura",
                    next == PacketKind.SWING_OFF ? "attack with an off-hand swing" : "attack without a swing"));
        }
    }

    // ---- 5. Attack in the same tick in which a shield / bow was released
    private void attackWithShieldRelease() {
        if (!active("killaura")) return;
        for (int r = 0; r < n; r++) {
            if (l.get(r).kind != PacketKind.RELEASE) continue;
            for (int a = r + 1; a < n; a++) {
                if (l.get(a).kind == PacketKind.ATTACK && !drop[a] && sameTick(r, a)) {
                    drop[a] = true;
                    found.add(new Violation(Violation.Kind.FIXED, "killaura",
                            "attack in the same tick the shield was lowered"));
                }
            }
        }
    }

    // ---- 6. Several different blocks placed in one tick
    private void multipleBlocksPerTick() {
        if (!(active("scaffold") || active("autotrap"))) return;
        for (int i = 0; i < n; i++) {
            TickPacket a = l.get(i);
            if (a.kind != PacketKind.USE_ON) continue;
            for (int j = i + 1; j < n; j++) {
                TickPacket b = l.get(j);
                if (b.kind != PacketKind.USE_ON || drop[j] || !sameTick(i, j)) continue;
                if (a.bx != b.bx || a.by != b.by || a.bz != b.bz || a.face != b.face) {
                    Violation v = new Violation(Violation.Kind.PLACE, "scaffold", "several different blocks in one tick");
                    addReverts(v, b);
                    drop[j] = true;
                    found.add(v);
                }
            }
        }
    }

    // ---- 7. Clicked block outside the crosshair / fabricated click point
    private void placementGeometry() {
        if (!(active("scaffold") || active("autotrap")) || ctx.inVehicle()) return;
        for (int i = 0; i < n; i++) {
            TickPacket h = l.get(i);
            if (h.kind != PacketKind.USE_ON || drop[i] || !h.posKnown || !h.rotKnown) continue;
            float yaw = h.yaw, pitch = h.pitch;
            // the rotation sent in the same tick (the move packet after the placement) is what the client aimed with
            for (int k = i + 1; k < n; k++) {
                if (!sameTick(i, k)) break;
                TickPacket x = l.get(k);
                if (x.kind == PacketKind.MOVE) {
                    if (x.hasRot) {
                        yaw = x.moveYaw;
                        pitch = x.movePitch;
                    }
                    break;
                }
            }
            String reason = PlacementRules.check(h, yaw, pitch, ctx.eyeHeight());
            if (reason == null) continue;
            Violation v = new Violation(Violation.Kind.PLACE, "scaffold", reason);
            addReverts(v, h);
            drop[i] = true;
            found.add(v);
        }
    }

    // ---- 8. Totem moved to the offhand with several clicks inside a fraction of a millisecond
    private void totemBurst() {
        if (!active("autototem")) return;
        for (int i = 0; i < n; i++) {
            if (l.get(i).kind != PacketKind.CLICK) continue;
            List<Integer> group = new ArrayList<>();
            int pickups = 0;
            boolean offhand = false;
            int k = i;
            for (; k < n; k++) {
                TickPacket x = l.get(k);
                if (k > i && x.time - l.get(k - 1).time > CLICK_BURST_NS) break;
                if (x.kind == PacketKind.CLICK) {
                    group.add(k);
                    if (x.clickType == ClickKind.PICKUP) pickups++;
                    if (x.offhandClick()) offhand = true;
                } else if (x.kind != PacketKind.CLOSE) {
                    break;
                }
            }
            if (pickups >= 2 && offhand) {
                Violation v = new Violation(Violation.Kind.FIXED, "autototem",
                        "totem moved with " + group.size() + " clicks in the same millisecond");
                v.resyncInventory = true;
                for (int g : group) drop[g] = true;
                found.add(v);
            }
            i = Math.max(i, k - 1);
        }
    }

    // ---- 9. (Via clients) click -> close -> keeps walking, and the previous tick was walking too
    private void clickBetweenWalkingTicks() {
        if (ctx.nativeTicks() || !(active("autototem") || active("inventorymove"))) return;
        for (int c = 0; c < n; c++) {
            TickPacket click = l.get(c);
            if (click.kind != PacketKind.CLICK || drop[c]) continue;
            if (!click.prevMoveSustained || click.prevMoveAge > VIA_PREV_TICK_NS) continue;
            int m = -1;
            for (int k = c + 1; k < n; k++) {
                if (l.get(k).time - l.get(k - 1).time > BURST_NS) break;
                if (l.get(k).kind == PacketKind.MOVE) {
                    m = k;
                    break;
                }
            }
            if (m < 0 || !l.get(m).sustained) continue;
            Violation v = new Violation(Violation.Kind.FIXED, "inventorymove",
                    "inventory click between two walking ticks");
            for (int k = c; k < m; k++) {
                if (l.get(k).kind == PacketKind.CLICK) {
                    if (l.get(k).offhandClick()) v.check = "autototem";
                    drop[k] = true;
                }
            }
            v.resyncInventory = true;
            found.add(v);
            return;
        }
    }

    // ---- Finally: the slot the server holds must match what the client ends up with
    private void keepServerSlotConsistent() {
        int clientFinal = ctx.serverSlot(), serverAfter = ctx.serverSlot(), lastSlotIdx = -1;
        for (int i = 0; i < n; i++) {
            if (l.get(i).kind != PacketKind.SLOT) continue;
            clientFinal = l.get(i).slot;
            lastSlotIdx = i;
            if (!drop[i]) serverAfter = l.get(i).slot;
        }
        if (lastSlotIdx >= 0 && serverAfter != clientFinal) drop[lastSlotIdx] = false;
    }

    /** Data needed to undo the effect of a dropped packet on the client. */
    public static void addReverts(Violation v, TickPacket h) {
        switch (h.kind) {
            case ATTACK -> v.attackIds.add(h.entityId);
            case USE_ON -> {
                v.blocks.add(new int[]{h.bx, h.by, h.bz, h.face});
                v.acks.add(h.sequence);
            }
            case USE -> {
                v.acks.add(h.sequence);
                v.resyncInventory = true;
            }
            default -> {
            }
        }
    }
}
