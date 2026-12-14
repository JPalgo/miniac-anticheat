package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PacketSequenceAnalyzerTest {
    private static final Set<String> ALL = Set.of("killaura", "shieldbreaker", "scaffold", "autotrap",
            "silentswitch", "inventorymove", "autototem");

    /** Builds the packets of one native (1.21.2+) tick: everything arrives within the same millisecond. */
    private static final class Tick {
        final List<TickPacket> packets = new ArrayList<>();
        long t = 1_000_000_000L;

        Tick add(PacketKind kind) {
            return add(new TickPacket(kind, t += 20_000));
        }

        Tick add(TickPacket p) {
            packets.add(p);
            return this;
        }

        Tick slot(int slot) {
            TickPacket p = new TickPacket(PacketKind.SLOT, t += 20_000);
            p.slot = slot;
            return add(p);
        }

        Tick attack(int entity) {
            TickPacket p = new TickPacket(PacketKind.ATTACK, t += 20_000);
            p.entityId = entity;
            return add(p);
        }

        Tick place(int x, int y, int z, int face) {
            TickPacket p = new TickPacket(PacketKind.USE_ON, t += 20_000);
            p.bx = x;
            p.by = y;
            p.bz = z;
            p.face = face;
            p.sequence = 7;
            return add(p);
        }

        Tick click(int container, int slot, ClickKind type, int button) {
            TickPacket p = new TickPacket(PacketKind.CLICK, t += 20_000);
            p.containerId = container;
            p.slotNum = slot;
            p.clickType = type;
            p.button = button;
            return add(p);
        }

        Tick end() {
            return add(PacketKind.TICK_END);
        }
    }

    private static PacketSequenceAnalyzer.Result run(Tick tick, int serverSlot) {
        return PacketSequenceAnalyzer.analyze(tick.packets,
                new PacketSequenceAnalyzer.Context(true, serverSlot, 1.62, false, ALL::contains));
    }

    private static List<String> checks(PacketSequenceAnalyzer.Result r) {
        return r.found().stream().map(v -> v.check).toList();
    }

    @Test
    void ordinaryAttackWithSwingIsLeftAlone() {
        Tick t = new Tick().attack(5).add(PacketKind.SWING_MAIN).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertTrue(r.found().isEmpty());
        assertArrayEquals(new boolean[3], r.drop());
    }

    @Test
    void slotChangeBeforeTheAttackIsLegitimate() {
        Tick t = new Tick().slot(2).attack(5).add(PacketKind.SWING_MAIN).end();
        assertTrue(run(t, 0).found().isEmpty());
    }

    @Test
    void silentSwitchIsDroppedAndItsAttackReverted() {
        // attack with another item and switch back inside one tick
        Tick t = new Tick().slot(3).attack(5).add(PacketKind.SWING_MAIN).slot(0).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(1, r.found().size());
        Violation v = r.found().get(0);
        assertEquals(Violation.Kind.SILENT_SWITCH, v.kind);
        assertEquals(3, v.switchSlot);
        assertEquals(List.of(5), v.attackIds);
        assertTrue(r.drop()[0] && r.drop()[1] && r.drop()[2] && r.drop()[3]);
        assertFalse(r.drop()[4], "the tick-end packet must still pass");
    }

    @Test
    void attackingTwoDifferentTargetsInOneTickDropsTheSecond() {
        Tick t = new Tick().attack(1).add(PacketKind.SWING_MAIN).attack(2).add(PacketKind.SWING_MAIN).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(List.of("killaura"), checks(r));
        assertFalse(r.drop()[0]);
        assertTrue(r.drop()[2]);
    }

    @Test
    void hittingTheSameTargetTwiceIsFine() {
        Tick t = new Tick().attack(1).add(PacketKind.SWING_MAIN).attack(1).add(PacketKind.SWING_MAIN).end();
        assertTrue(run(t, 0).found().isEmpty());
    }

    @Test
    void attackWithoutAnySwingIsDropped() {
        Tick t = new Tick().attack(9).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(List.of("killaura"), checks(r));
        assertEquals("attack without a swing", r.found().get(0).detail);
        assertTrue(r.drop()[0]);
    }

    @Test
    void attackFollowedByAnOffHandSwingDropsBothPackets() {
        Tick t = new Tick().attack(9).add(PacketKind.SWING_OFF).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertTrue(r.drop()[0] && r.drop()[1]);
        assertEquals("attack with an off-hand swing", r.found().get(0).detail);
    }

    @Test
    void attackInTheTickTheShieldIsReleasedIsDropped() {
        Tick t = new Tick().add(PacketKind.RELEASE).attack(4).add(PacketKind.SWING_MAIN).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(List.of("killaura"), checks(r));
        assertTrue(r.drop()[1]);
    }

    @Test
    void severalDifferentBlocksInOneTickDropsTheExtraPlacement() {
        Tick t = new Tick().place(0, 63, 0, 1).place(1, 63, 0, 1).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(List.of("scaffold"), checks(r));
        assertTrue(r.drop()[1]);
        Violation v = r.found().get(0);
        assertEquals(1, v.blocks.size());
        assertArrayEquals(new int[]{1, 63, 0, 1}, v.blocks.get(0));
        assertEquals(List.of(7), v.acks);
    }

    @Test
    void repeatedPlacementOnTheSameFaceIsLegitimate() {
        Tick t = new Tick().place(0, 63, 0, 1).place(0, 63, 0, 1).end();
        assertTrue(run(t, 0).found().isEmpty());
    }

    @Test
    void inventoryClickTogetherWithAnAttackIsRejected() {
        Tick t = new Tick().attack(3).add(PacketKind.SWING_MAIN).click(0, 20, ClickKind.PICKUP, 0).end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(1, r.found().size());
        assertEquals(Violation.Kind.ACTION_AND_CLICK, r.found().get(0).kind);
        assertTrue(r.found().get(0).resyncInventory);
        assertTrue(r.drop()[0] && r.drop()[2]);
    }

    @Test
    void offhandClickInACombatTickIsMarkedForAutoTotem() {
        Tick t = new Tick().attack(3).add(PacketKind.SWING_MAIN).click(0, 45, ClickKind.PICKUP, 0).end();
        assertTrue(run(t, 0).found().get(0).offhandClick);
    }

    @Test
    void axeSwappedInFromTheInventoryIsReportedWithItsMenuSlot() {
        Tick t = new Tick().attack(3).add(PacketKind.SWING_MAIN).click(0, 38, ClickKind.SWAP, 1).end();
        assertEquals(38, run(t, 0).found().get(0).swapMenuSlot);
    }

    @Test
    void totemMovedWithAnInstantClickBurstIsDropped() {
        Tick t = new Tick()
                .click(0, 20, ClickKind.PICKUP, 0)
                .click(0, 45, ClickKind.PICKUP, 0)
                .click(0, 20, ClickKind.PICKUP, 0)
                .end();
        PacketSequenceAnalyzer.Result r = run(t, 0);
        assertEquals(List.of("autototem"), checks(r));
        assertTrue(r.drop()[0] && r.drop()[1] && r.drop()[2]);
    }

    @Test
    void humanTotemSwapWithSlowClicksPasses() {
        Tick t = new Tick();
        t.click(0, 20, ClickKind.PICKUP, 0);
        t.t += 120_000_000L; // 120 ms between clicks
        t.click(0, 45, ClickKind.PICKUP, 0);
        t.end();
        assertTrue(run(t, 0).found().isEmpty());
    }

    @Test
    void ignoredWhenTheCheckIsDisabled() {
        Tick t = new Tick().attack(9).end();
        PacketSequenceAnalyzer.Result r = PacketSequenceAnalyzer.analyze(t.packets,
                new PacketSequenceAnalyzer.Context(true, 0, 1.62, false, check -> false));
        assertTrue(r.found().isEmpty());
        assertFalse(r.drop()[0]);
    }

    @Test
    void incompleteTicksAreNotJudged() {
        Tick t = new Tick().attack(9); // no tick-end packet yet
        assertTrue(run(t, 0).found().isEmpty());
    }

    @Test
    void droppedSlotChangeIsRestoredWhenItWouldDesyncTheServer() {
        // slot 3 -> attack -> slot 0 is dropped as a silent switch, but the client ends on slot 0
        // while the server believes slot 4: the final slot packet must be let through
        Tick t = new Tick().slot(3).attack(5).add(PacketKind.SWING_MAIN).slot(0).end();
        PacketSequenceAnalyzer.Result r = run(t, 4);
        assertFalse(r.drop()[3], "last slot packet kept so the server follows the client");
        assertTrue(r.drop()[0]);
    }

    @Test
    void viaClientsGroupPacketsByTimingInsteadOfTickEndPackets() {
        // two ticks 50 ms apart, no tick-end packets: the slot change belongs to the second tick
        List<TickPacket> l = new ArrayList<>();
        TickPacket attack = new TickPacket(PacketKind.ATTACK, 0);
        attack.entityId = 8;
        l.add(attack);
        l.add(new TickPacket(PacketKind.SWING_MAIN, 20_000));
        TickPacket slot = new TickPacket(PacketKind.SLOT, 50_000_000L);
        slot.slot = 2;
        l.add(slot);
        PacketSequenceAnalyzer.Result r = PacketSequenceAnalyzer.analyze(l,
                new PacketSequenceAnalyzer.Context(false, 0, 1.62, false, ALL::contains));
        assertTrue(r.found().isEmpty(), "different ticks are not a silent switch");

        // the same packets squeezed into one burst are
        slot = new TickPacket(PacketKind.SLOT, 60_000);
        slot.slot = 2;
        l.set(2, slot);
        r = PacketSequenceAnalyzer.analyze(l, new PacketSequenceAnalyzer.Context(false, 0, 1.62, false, ALL::contains));
        assertEquals(1, r.found().size());
    }
}
