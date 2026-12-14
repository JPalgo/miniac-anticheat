package io.github.jpalgo.miniac.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlacementRulesTest {

    /** Player at (0, 64, 0) clicks the top face of the block at (0, 63, 2) from a standing pose. */
    private static TickPacket placement(double cx, double cy, double cz, int bx, int by, int bz) {
        TickPacket p = new TickPacket(PacketKind.USE_ON, 0).state(0.5, 64, 0.5, 0, 0, true, true);
        p.bx = bx;
        p.by = by;
        p.bz = bz;
        p.face = 1;
        p.cx = cx;
        p.cy = cy;
        p.cz = cz;
        return p;
    }

    @Test
    void placementOnABlockInFrontOfTheCrosshairIsLegal() {
        // looking south and slightly down at the front-top edge of the block in front
        TickPacket p = placement(0.5, 64, 2.2, 0, 63, 2);
        float pitch = (float) Math.toDegrees(Math.atan2(1.62, 1.7));
        assertNull(PlacementRules.check(p, 0, pitch, 1.62));
    }

    @Test
    void clickPointOutsideTheBlockIsRejected() {
        TickPacket p = placement(3.5, 64, 2.2, 0, 63, 2);
        String reason = PlacementRules.check(p, 0, 45, 1.62);
        assertNotNull(reason);
        assertTrue(reason.contains("outside the clicked block"));
    }

    @Test
    void blockBehindThePlayerIsOutsideTheCrosshair() {
        TickPacket p = placement(0.5, 64, 2.2, 0, 63, 2);
        String reason = PlacementRules.check(p, 180, 30, 1.62); // looking north, block is south
        assertNotNull(reason);
        assertTrue(reason.contains("crosshair"), reason);
    }

    @Test
    void blockBeyondReachIsRejectedBeforeTheRayTest() {
        TickPacket p = placement(0.5, 64, 9.5, 0, 63, 9);
        String reason = PlacementRules.check(p, 0, 10, 1.62);
        assertNotNull(reason);
        assertTrue(reason.contains("too far"), reason);
    }

    @Test
    void sneakingAimIsAccepted() {
        TickPacket p = placement(0.5, 64, 2.2, 0, 63, 2);
        float pitch = (float) Math.toDegrees(Math.atan2(1.27, 1.7));
        assertNull(PlacementRules.check(p, 0, pitch, 1.62));
    }
}
