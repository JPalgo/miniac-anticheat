package io.github.jpalgo.miniac;

import io.github.jpalgo.miniac.core.ClickKind;
import io.github.jpalgo.miniac.core.PacketKind;
import io.github.jpalgo.miniac.core.PacketSequenceAnalyzer;
import io.github.jpalgo.miniac.core.SustainedMovement;
import io.github.jpalgo.miniac.core.TickPacket;
import io.github.jpalgo.miniac.core.Violation;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.ScheduledFuture;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Network-level packet analysis (Netty pipeline handler placed in front of the server's packet handler).
 * <p>
 * Packets that can be part of an "impossible" sequence (slot change, attack, block placement,
 * inventory click) are held back until the end of the client tick. Only then is the whole tick judged
 * by the pure {@link PacketSequenceAnalyzer}, and the packets it rejects are DROPPED before the server
 * executes them - the cheat never takes effect, so there is nothing to roll back on the server.
 * <p>
 * Clients 1.21.2+ send a tick-end packet, so a tick is delimited exactly. Older clients connected
 * through ViaVersion do not, so for them "one tick" is a burst of packets arriving less than 5 ms
 * apart with no movement packet in between.
 */
public class PacketGuard extends ChannelDuplexHandler {
    public static final String NAME = "miniac_guard";

    private static final long MS = 1_000_000L;
    private static final long NATIVE_HOLD_NS = 250 * MS;
    private static final long VELOCITY_EXEMPT_NS = 1500 * MS;
    private static final long INVENTORY_EXPIRE_NS = 5000 * MS;
    private static final int MAX_HELD = 256;

    /** A buffered network packet together with its analysis model. */
    private static final class Held {
        final Object msg;
        final TickPacket p;

        Held(Object msg, TickPacket p) {
            this.msg = msg;
            this.p = p;
        }
    }

    private final MiniAC plugin;
    final UUID uuid;
    private final int selfId;
    /** true = the client sends a real tick-end packet (1.21.2+) */
    final boolean nativeTicks;

    // ---- written every tick by the main thread ----
    volatile boolean skipChecks;
    volatile boolean inVehicle;
    volatile double eyeHeight = 1.62;
    volatile long exemptMoveUntil;
    volatile long lastVelocityOut;
    /** positions from movement packets - analysed on the main thread (AntiWeb) */
    final ConcurrentLinkedQueue<MoveSample> samples = new ConcurrentLinkedQueue<>();

    // ---- network thread only ----
    private final List<Held> held = new ArrayList<>();
    private ScheduledFuture<?> timeout;
    private int serverSlot;

    private boolean hasPos, hasRot;
    private double px, py, pz;
    private float yaw, pitch;
    private long lastMoveTime;
    private int tickEndsSinceMove = 99;
    private double lastSpeed = -1;
    private boolean lastSustained;
    private boolean teleportPending;
    private boolean resetBaseline = true;
    private boolean sampleAfterTeleport = true;
    private boolean lastInputMoving;

    private boolean invOpen;
    private long lastInvClick;
    private double clickX, clickY, clickZ;
    private boolean clickPosKnown;
    private int invMoveBuffer;

    public PacketGuard(MiniAC plugin, UUID uuid, int selfId, boolean nativeTicks, int heldSlot) {
        this.plugin = plugin;
        this.uuid = uuid;
        this.selfId = selfId;
        this.nativeTicks = nativeTicks;
        this.serverSlot = heldSlot;
    }

    // =====================================================================
    //  Packets from the client
    // =====================================================================

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        Held h;
        try {
            if (msg instanceof ServerboundConfigurationAcknowledgedPacket) {
                flush(ctx, false);
                ctx.fireChannelRead(msg);
                return;
            }
            if (!isGamePacket(msg)) {
                // keep-alive, pong, ... - irrelevant for gameplay, pass straight through
                ctx.fireChannelRead(msg);
                return;
            }
            h = inspect(msg);
        } catch (Throwable t) {
            plugin.getLogger().warning("Packet analysis failed for " + msg.getClass().getSimpleName() + ": " + t);
            flush(ctx, false);
            ctx.fireChannelRead(msg);
            return;
        }
        if (h == null) return; // packet rejected immediately

        if (held.isEmpty() && !startsHold(h.p.kind)) {
            ctx.fireChannelRead(msg);
            return;
        }
        held.add(h);
        if (h.p.kind == PacketKind.TICK_END) {
            flush(ctx, true);
        } else if (held.size() >= MAX_HELD) {
            flush(ctx, false);
        } else {
            armTimeout(ctx);
        }
    }

    private static boolean isGamePacket(Object msg) {
        return msg instanceof Packet<?> && msg.getClass().getName().startsWith("net.minecraft.network.protocol.game.");
    }

    private static boolean startsHold(PacketKind k) {
        return switch (k) {
            case SLOT, ATTACK, INTERACT, USE_ON, USE, RELEASE, CLICK -> true;
            default -> false;
        };
    }

    private Held held(Object msg, PacketKind kind, long now) {
        return new Held(msg, new TickPacket(kind, now).state(px, py, pz, yaw, pitch, hasPos, hasRot));
    }

    /** Classifies a packet, updates the player state and runs the checks that do not need to wait. */
    private Held inspect(Object msg) {
        long now = System.nanoTime();

        if (msg instanceof ServerboundClientTickEndPacket) {
            tickEndsSinceMove++;
            return held(msg, PacketKind.TICK_END, now);
        }
        if (msg instanceof ServerboundMovePlayerPacket m) {
            Held h = held(msg, PacketKind.MOVE, now);
            onMove(m, h.p, now);
            return h;
        }
        if (msg instanceof ServerboundAcceptTeleportationPacket) {
            teleportPending = false;
            resetBaseline = true;
            sampleAfterTeleport = true;
            return held(msg, PacketKind.OTHER, now);
        }
        if (msg instanceof ServerboundPlayerInputPacket in) {
            Input i = in.input();
            lastInputMoving = i.forward() || i.backward() || i.left() || i.right() || i.jump();
            // movement keys with an inventory open: vanilla releases every key when a screen opens
            if (nativeTicks && lastInputMoving && inventoryOpen(now) && !skipChecks && plugin.isActive("inventorymove")) {
                inventoryMoveViolation("walking with an open inventory (movement keys pressed)");
            }
            return held(msg, PacketKind.INPUT, now);
        }
        if (msg instanceof ServerboundSetCarriedItemPacket s) {
            Held h = held(msg, PacketKind.SLOT, now);
            h.p.slot = s.getSlot();
            return h;
        }
        if (msg instanceof ServerboundInteractPacket ip) {
            PacketKind[] kind = {PacketKind.INTERACT};
            ip.dispatch(new ServerboundInteractPacket.Handler() {
                @Override
                public void onInteraction(InteractionHand hand) {
                    kind[0] = PacketKind.INTERACT;
                }

                @Override
                public void onInteraction(InteractionHand hand, Vec3 location) {
                    kind[0] = PacketKind.INTERACT_AT;
                }

                @Override
                public void onAttack() {
                    kind[0] = PacketKind.ATTACK;
                }
            });
            Held h = held(msg, kind[0], now);
            h.p.entityId = ip.getEntityId();
            return blockedByOpenInventory(h, now) ? null : h;
        }
        if (msg instanceof ServerboundUseItemOnPacket u) {
            Held h = held(msg, PacketKind.USE_ON, now);
            BlockHitResult hit = u.getHitResult();
            BlockPos bp = hit.getBlockPos();
            h.p.bx = bp.getX();
            h.p.by = bp.getY();
            h.p.bz = bp.getZ();
            h.p.face = hit.getDirection().ordinal();
            Vec3 loc = hit.getLocation();
            h.p.cx = loc.x;
            h.p.cy = loc.y;
            h.p.cz = loc.z;
            h.p.sequence = u.getSequence();
            return blockedByOpenInventory(h, now) ? null : h;
        }
        if (msg instanceof ServerboundUseItemPacket u) {
            Held h = held(msg, PacketKind.USE, now);
            h.p.sequence = u.getSequence();
            return blockedByOpenInventory(h, now) ? null : h;
        }
        if (msg instanceof ServerboundSwingPacket s) {
            return held(msg, s.getHand() == InteractionHand.MAIN_HAND ? PacketKind.SWING_MAIN : PacketKind.SWING_OFF, now);
        }
        if (msg instanceof ServerboundPlayerActionPacket a) {
            boolean release = a.getAction() == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM;
            return held(msg, release ? PacketKind.RELEASE : PacketKind.ACTION, now);
        }
        if (msg instanceof ServerboundContainerClickPacket c) {
            Held h = held(msg, PacketKind.CLICK, now);
            h.p.containerId = c.containerId();
            h.p.slotNum = c.slotNum();
            h.p.button = c.buttonNum();
            h.p.clickType = c.clickType() == ClickType.PICKUP ? ClickKind.PICKUP
                    : c.clickType() == ClickType.SWAP ? ClickKind.SWAP : ClickKind.OTHER;
            h.p.prevMoveSustained = lastSustained;
            h.p.prevMoveAge = hasPos ? now - lastMoveTime : Long.MAX_VALUE;
            boolean drop = clickWhileMoving(h.p, now);
            // a click proves the client has a screen open (even if we reject this click)
            if (!inventoryOpen(now) && hasPos) {
                clickX = px;
                clickY = py;
                clickZ = pz;
                clickPosKnown = true;
            }
            invOpen = true;
            lastInvClick = now;
            return drop ? null : h;
        }
        if (msg instanceof ServerboundContainerClosePacket) {
            invOpen = false;
            invMoveBuffer = 0;
            return held(msg, PacketKind.CLOSE, now);
        }
        return held(msg, PacketKind.OTHER, now);
    }

    // ---------------------------------------------------------------------
    //  Movement
    // ---------------------------------------------------------------------

    private void onMove(ServerboundMovePlayerPacket m, TickPacket h, long now) {
        if (m.hasRotation()) {
            yaw = m.getYRot(yaw);
            pitch = m.getXRot(pitch);
            hasRot = true;
            h.hasRot = true;
            h.moveYaw = yaw;
            h.movePitch = pitch;
        }
        if (!m.hasPosition()) return;

        double nx = m.getX(px), ny = m.getY(py), nz = m.getZ(pz);
        boolean sustained = false;
        if (hasPos && !resetBaseline) {
            double speed = Math.hypot(nx - px, nz - pz);
            double prev = SustainedMovement.previousSpeed(nativeTicks, tickEndsSinceMove, lastSpeed, now - lastMoveTime);
            sustained = SustainedMovement.isSustained(speed, prev);
            lastSpeed = speed;
        } else {
            lastSpeed = -1;
        }
        resetBaseline = false;
        px = nx;
        py = ny;
        pz = nz;
        hasPos = true;
        lastMoveTime = now;
        tickEndsSinceMove = 0;
        lastSustained = sustained && !moveExempt(now);
        h.sustained = lastSustained;

        samples.add(new MoveSample(nx, ny, nz, now, sampleAfterTeleport));
        sampleAfterTeleport = false;

        // InventoryMove: walking "with keys" while an inventory is open
        if (inventoryOpen(now) && !skipChecks && plugin.isActive("inventorymove")) {
            if (lastSustained) {
                if (++invMoveBuffer >= 2) inventoryMoveViolation("walking with an open inventory");
            } else {
                invMoveBuffer = 0;
            }
        }
    }

    private boolean moveExempt(long now) {
        return skipChecks || inVehicle || teleportPending || now < exemptMoveUntil
                || now - lastVelocityOut < VELOCITY_EXEMPT_NS;
    }

    // ---------------------------------------------------------------------
    //  Inventory
    // ---------------------------------------------------------------------

    private boolean inventoryOpen(long now) {
        return invOpen && now - lastInvClick < INVENTORY_EXPIRE_NS;
    }

    /** Inventory click while the player is clearly steering (inventory-move / auto-totem). */
    private boolean clickWhileMoving(TickPacket click, long now) {
        String check = click.offhandClick() ? "autototem" : "inventorymove";
        if (skipChecks || !plugin.isActive(check)) return false;
        String reason = null;
        if (nativeTicks && lastInputMoving) {
            reason = "inventory click with movement keys pressed";
        } else if (lastSustained && !moveExempt(now)
                && (nativeTicks ? tickEndsSinceMove <= 1 : now - lastMoveTime <= PacketSequenceAnalyzer.BURST_NS)) {
            reason = "inventory click while walking";
        }
        if (reason == null) return false;
        Violation v = new Violation(Violation.Kind.FIXED, check, reason);
        v.resyncInventory = true;
        emit(v);
        return true;
    }

    /** Attack / item use while the client has an inventory open - vanilla cannot do that. */
    private boolean blockedByOpenInventory(Held h, long now) {
        if (!inventoryOpen(now) || skipChecks || !plugin.isActive("inventorymove")) return false;
        Violation v = new Violation(Violation.Kind.FIXED, "inventorymove",
                (h.p.kind == PacketKind.ATTACK ? "attack" : "item/block use") + " with an open inventory");
        PacketSequenceAnalyzer.addReverts(v, h.p);
        emit(v);
        return true;
    }

    private void inventoryMoveViolation(String reason) {
        Violation v = new Violation(Violation.Kind.FIXED, "inventorymove", reason);
        v.closeInventory = true;
        if (clickPosKnown) v.setback = new double[]{clickX, clickY, clickZ};
        emit(v);
        invOpen = false;
        invMoveBuffer = 0;
    }

    // =====================================================================
    //  Holding packets and judging the whole tick
    // =====================================================================

    private void armTimeout(ChannelHandlerContext ctx) {
        if (timeout != null) return;
        timeout = ctx.executor().schedule(() -> onTimeout(ctx),
                nativeTicks ? NATIVE_HOLD_NS : PacketSequenceAnalyzer.BURST_NS, TimeUnit.NANOSECONDS);
    }

    private void onTimeout(ChannelHandlerContext ctx) {
        timeout = null;
        if (held.isEmpty()) return;
        long now = System.nanoTime();
        if (nativeTicks) {
            // a 1.21.2+ client always ends its tick with a packet - if it is missing we do not judge (safety valve)
            long age = now - held.get(0).p.time;
            if (age >= NATIVE_HOLD_NS) flush(ctx, false);
            else timeout = ctx.executor().schedule(() -> onTimeout(ctx), NATIVE_HOLD_NS - age, TimeUnit.NANOSECONDS);
        } else {
            long idle = now - held.get(held.size() - 1).p.time;
            if (idle >= PacketSequenceAnalyzer.BURST_NS) flush(ctx, true);
            else timeout = ctx.executor().schedule(() -> onTimeout(ctx),
                    PacketSequenceAnalyzer.BURST_NS - idle, TimeUnit.NANOSECONDS);
        }
    }

    private void flush(ChannelHandlerContext ctx, boolean analyze) {
        if (timeout != null) {
            timeout.cancel(false);
            timeout = null;
        }
        if (held.isEmpty()) return;
        List<Held> list = new ArrayList<>(held);
        held.clear();
        if (!ctx.channel().isActive()) return;

        boolean[] drop = new boolean[list.size()];
        List<Violation> found = List.of();
        if (analyze && !skipChecks) {
            try {
                List<TickPacket> packets = list.stream().map(h -> h.p).toList();
                PacketSequenceAnalyzer.Result r = PacketSequenceAnalyzer.analyze(packets,
                        new PacketSequenceAnalyzer.Context(nativeTicks, serverSlot, eyeHeight, inVehicle, plugin::isActive));
                drop = r.drop();
                found = r.found();
            } catch (Throwable t) {
                plugin.getLogger().warning("Tick analysis failed: " + t);
                drop = new boolean[list.size()];
                found = List.of();
            }
        }
        for (int i = 0; i < list.size(); i++) {
            if (drop[i]) continue;
            Held h = list.get(i);
            if (h.p.kind == PacketKind.SLOT) serverSlot = h.p.slot;
            ctx.fireChannelRead(h.msg);
        }
        for (Violation v : found) emit(v);
    }

    private void emit(Violation v) {
        plugin.violation(uuid, v);
    }

    // =====================================================================
    //  Packets from the server - observation only
    // =====================================================================

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        try {
            if (msg instanceof Packet<?> p) onOutbound(p);
        } catch (Throwable ignored) {
            // observation must never break the connection
        }
        super.write(ctx, msg, promise);
    }

    private void onOutbound(Packet<?> p) {
        if (p instanceof BundlePacket<?> bundle) {
            for (Object sub : bundle.subPackets()) {
                if (sub instanceof Packet<?> sp) onOutbound(sp);
            }
            return;
        }
        long now = System.nanoTime();
        if (p instanceof ClientboundSetEntityMotionPacket m) {
            if (m.getId() == selfId) lastVelocityOut = now;
        } else if (p instanceof ClientboundExplodePacket) {
            lastVelocityOut = now;
        } else if (p instanceof ClientboundPlayerPositionPacket) {
            teleportPending = true;
        } else if (p instanceof ClientboundSetHeldSlotPacket s) {
            serverSlot = s.slot();
        } else if (p instanceof ClientboundGameEventPacket ge) {
            if (ge.getEvent() == ClientboundGameEventPacket.CHANGE_GAME_MODE
                    || ge.getEvent() == ClientboundGameEventPacket.WIN_GAME) {
                closeTracking();
            }
        } else if (p instanceof ClientboundContainerClosePacket || p instanceof ClientboundOpenScreenPacket
                || p instanceof ClientboundRespawnPacket || p instanceof ClientboundPlayerCombatKillPacket
                || p instanceof ClientboundOpenBookPacket || p instanceof ClientboundOpenSignEditorPacket
                || p instanceof ClientboundMountScreenOpenPacket || p instanceof ClientboundShowDialogPacket
                || p instanceof ClientboundStartConfigurationPacket) {
            // the client screen changes without a close packet - stop assuming an open inventory
            closeTracking();
        }
    }

    private void closeTracking() {
        invOpen = false;
        invMoveBuffer = 0;
    }

    // =====================================================================

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        flush(ctx, false);
        super.handlerRemoved(ctx);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (timeout != null) timeout.cancel(false);
        held.clear();
        super.channelInactive(ctx);
    }
}
