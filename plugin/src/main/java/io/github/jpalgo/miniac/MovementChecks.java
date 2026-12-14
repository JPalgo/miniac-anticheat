package io.github.jpalgo.miniac;

import static io.github.jpalgo.miniac.Collisions.floor;

import io.github.jpalgo.miniac.core.SpeedMonitor;
import io.github.jpalgo.miniac.core.VerticalPhysics;
import java.util.Optional;
import java.util.OptionalDouble;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

/**
 * Movement checks: fly, hover, speed and ground-spoof (no-fall).
 * "On ground" is computed on the server from block collisions, so the client cannot fake it.
 * Walking ON a cobweb (a solid-web bypass) is reported here as "antiweb".
 * <p>
 * The decisions themselves live in the Bukkit-free {@code core} module; this class gathers the
 * world state (blocks, effects, exemptions) and applies the setback.
 */
public class MovementChecks implements Listener {
    private final MiniAC plugin;

    public MovementChecks(MiniAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Location from = e.getFrom(), to = e.getTo();
        if (from.getWorld() != to.getWorld()) return;

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        if (dx == 0 && dy == 0 && dz == 0) return; // head rotation only

        PlayerData d = plugin.data(p);
        long now = System.currentTimeMillis();
        BoundingBox box = Collisions.boxAt(p, to);
        BoundingBox fromBox = Collisions.boxAt(p, from);
        updateEnvironment(p, d, box, now);

        if (isExempt(p, d, now)) {
            reset(d, to, now);
            d.lastDeltaY = dy;
            return;
        }

        boolean ground = Collisions.onGround(p, box, 0.1) || Collisions.onGround(p, fromBox, 0.1);
        d.airTicks = ground ? 0 : d.airTicks + 1;

        boolean recentSpecial = now - d.lastSpecialBlock < 1000;
        boolean recentVelocity = now - d.lastVelocity < 1500;
        int jump = amplifier(p, PotionEffectType.JUMP_BOOST);
        boolean flagged = false;

        // ---------- FLY ----------
        if (!ground && !recentSpecial && !recentVelocity
                && now - d.lastBounce > 2500
                && !p.hasPotionEffect(PotionEffectType.LEVITATION)
                && !p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            Optional<String> reason = VerticalPhysics.flyViolation(dy, d.lastDeltaY, d.airTicks, jump);
            if (reason.isPresent()) flagged = flagMove(p, box, "fly", reason.get());
        }
        d.lastDeltaY = dy;

        // ---------- SPEED ----------
        if (plugin.enabled("speed")) {
            OptionalDouble bps = d.speed.add(dx, dz, now);
            if (bps.isPresent()) {
                double limit = SpeedMonitor.limit(
                        plugin.getConfig().getDouble("checks.speed.max-bps", 7.8), speedMultiplier(p),
                        now - d.lastIce < 2000, now - d.lastHeadHit < 1500, recentVelocity);
                if (bps.getAsDouble() > limit) {
                    plugin.flag(p, "speed", String.format("%.2f b/s > %.2f", bps.getAsDouble(), limit));
                    flagged = true;
                }
            }
        }

        // ---------- GROUND SPOOF / NOFALL ----------
        // the client says "I am on the ground" but there is no block below (e.g. standing on a cobweb)
        if (p.isOnGround() && !recentSpecial
                && !Collisions.onGround(p, box, 0.5) && !Collisions.onGround(p, fromBox, 0.5)) {
            if (d.groundSpoof.hit(3)) {
                d.groundSpoof.reset();
                flagged |= flagMove(p, box, "groundspoof", "onGround=true in mid-air");
            }
        } else {
            d.groundSpoof.ok();
        }

        if (flagged && plugin.getConfig().getBoolean("setback", true) && d.lastGood != null
                && d.lastGood.getWorld() == to.getWorld()) {
            Location back = d.lastGood.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
            d.lastDeltaY = 0;
            d.speed.reset(now);
        } else if (!flagged && ground) {
            d.lastGood = to.clone();
        }
    }

    /**
     * Flags a movement check. A player standing or walking on a cobweb is bypassing the web
     * physics, so that violation is filed under "antiweb" instead.
     */
    private boolean flagMove(Player p, BoundingBox box, String check, String reason) {
        BoundingBox below = box.clone().shift(0, -0.2, 0);
        if (Collisions.touches(p.getWorld(), below, Material.COBWEB) && plugin.enabled("antiweb")) {
            plugin.flag(p, "antiweb", "walking on a cobweb (" + reason + ")");
            return true;
        }
        if (!plugin.enabled(check)) return false;
        plugin.flag(p, check, reason);
        return true;
    }

    /** Called every tick - catches players hanging motionless in mid-air. */
    public void tickHover() {
        int maxTicks = plugin.getConfig().getInt("checks.hover.ticks", 30);
        long now = System.currentTimeMillis();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            PlayerData d = plugin.data(p);
            Location l = p.getLocation();
            BoundingBox box = Collisions.boxAt(p, l);
            boolean skip = isExempt(p, d, now) || now - d.lastSpecialBlock < 1000 || now - d.lastVelocity < 1500
                    || p.hasPotionEffect(PotionEffectType.LEVITATION)
                    || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                    || Collisions.onGround(p, box, 0.1);
            boolean hovering = d.hover.tick(l.getY(), skip, d.hoverWorld == l.getWorld(), maxTicks);
            d.hoverWorld = l.getWorld();
            if (hovering
                    && flagMove(p, box, "hover", "hanging in mid-air for " + maxTicks + " ticks")
                    && plugin.getConfig().getBoolean("setback", true) && d.lastGood != null
                    && d.lastGood.getWorld() == l.getWorld()) {
                Location back = d.lastGood.clone();
                back.setYaw(l.getYaw());
                back.setPitch(l.getPitch());
                p.teleport(back);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerData d = plugin.data(e.getPlayer());
        long now = System.currentTimeMillis();
        d.lastTeleport = now;
        reset(d, e.getTo(), now);
        d.lastDeltaY = 0;
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        PlayerData d = plugin.data(e.getPlayer());
        long now = System.currentTimeMillis();
        d.lastTeleport = now + 1000;
        reset(d, e.getRespawnLocation(), now);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        plugin.data(e.getPlayer()).lastVelocity = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------

    static boolean isExempt(Player p, PlayerData d, long now) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                || p.getAllowFlight() || p.isFlying()
                || p.isInsideVehicle() || p.isGliding() || p.isRiptiding() || p.isDead()
                || p.hasPermission("miniac.bypass")
                || now - d.lastTeleport < 500;
    }

    private void reset(PlayerData d, Location to, long now) {
        d.airTicks = 0;
        d.groundSpoof.reset();
        d.hover.reset();
        d.lastGood = to.clone();
        d.speed.reset(now);
    }

    /** Remembers when the player was in water, on a ladder, in a web, on ice, slime, etc. */
    private void updateEnvironment(Player p, PlayerData d, BoundingBox box, long now) {
        World w = p.getWorld();
        BoundingBox area = box.clone().expand(0.3, 0.6, 0.3);
        for (int x = floor(area.getMinX()); x <= floor(area.getMaxX()); x++)
            for (int y = floor(area.getMinY()); y <= floor(area.getMaxY()); y++)
                for (int z = floor(area.getMinZ()); z <= floor(area.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (m.isAir()) continue;
                    if (b.isLiquid() || Tag.CLIMBABLE.isTagged(m) || Collisions.isSpecial(m)
                            || (b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged())) {
                        d.lastSpecialBlock = now;
                    }
                    // a cobweb only exempts the player while they are INSIDE it, not while standing on it
                    if (m == Material.COBWEB && new BoundingBox(x, y, z, x + 1, y + 1, z + 1).overlaps(box)) {
                        d.lastSpecialBlock = now;
                    }
                    if (y < box.getMinY()) {
                        if (m == Material.SLIME_BLOCK || Tag.BEDS.isTagged(m)) d.lastBounce = now;
                        if (Tag.ICE.isTagged(m)) d.lastIce = now;
                    }
                }
        BoundingBox head = new BoundingBox(box.getMinX(), box.getMaxY(), box.getMinZ(),
                box.getMaxX(), box.getMaxY() + 0.3, box.getMaxZ());
        if (Collisions.collides(w, head)) d.lastHeadHit = now;
    }

    private double speedMultiplier(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a == null) return 1.0;
        return SpeedMonitor.attributeMultiplier(a.getValue(), p.isSprinting());
    }

    static int amplifier(Player p, PotionEffectType type) {
        PotionEffect eff = p.getPotionEffect(type);
        return eff == null ? 0 : eff.getAmplifier() + 1;
    }
}
