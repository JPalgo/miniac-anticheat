package io.github.jpalgo.miniac;

import io.github.jpalgo.miniac.core.Aabb;
import io.github.jpalgo.miniac.core.ClickStats;
import io.github.jpalgo.miniac.core.ReachMath;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Combat checks: reach, hitbox (hitting outside the crosshair), autoclicker and two killaura rules
 * (hitting through walls, hitting while a shield is raised). The remaining killaura rules (several
 * targets per tick, missing swing, silent weapon switch) are in {@link PacketGuard}.
 */
public class CombatChecks implements Listener {
    private final MiniAC plugin;

    public CombatChecks(MiniAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (p.getGameMode() == GameMode.CREATIVE || p.isInsideVehicle()) return;

        Entity target = e.getEntity();
        PlayerData d = plugin.data(p);
        Location eyeLoc = p.getEyeLocation();
        Vector eye = eyeLoc.toVector();
        BoundingBox box = target.getBoundingBox();
        Aabb targetBox = Collisions.aabb(box);
        boolean cancel = false;

        // ---------- REACH ----------
        if (plugin.enabled("reach")) {
            double dist = ReachMath.distanceToBox(eye.getX(), eye.getY(), eye.getZ(), targetBox);
            double range = interactionRange(p);
            double tolerance = plugin.getConfig().getDouble("checks.reach.tolerance", 0.35);
            if (ReachMath.outOfReach(dist, range, tolerance)) {
                plugin.flag(p, "reach", String.format("%.2f > %.2f", dist, range + tolerance));
                cancel = true;
            }
        }

        // ---------- HITBOX ----------
        // does the line of sight pass through the (enlarged) hitbox of the target at all?
        if (plugin.enabled("hitbox") && !box.contains(eye)) {
            double expand = plugin.getConfig().getDouble("checks.hitbox.expand", 0.4);
            boolean aims = ReachMath.aimsAt(eye.getX(), eye.getY(), eye.getZ(),
                    eyeLoc.getYaw(), eyeLoc.getPitch(), targetBox, expand);
            if (!aims) {
                int need = plugin.getConfig().getInt("checks.hitbox.buffer", 3);
                if (d.hitbox.hit(need)) {
                    double[] look = ReachMath.direction(eyeLoc.getYaw(), eyeLoc.getPitch());
                    double angle = ReachMath.angleToPoint(look, eye.getX(), eye.getY(), eye.getZ(),
                            targetBox.centerX(), targetBox.centerY(), targetBox.centerZ());
                    plugin.flag(p, "hitbox", String.format("hit outside the crosshair, angle %.0f deg", angle));
                    d.hitbox.set(need - 1); // the next miss flags immediately
                    cancel = true;
                }
            } else {
                d.hitbox.ok();
            }
        }

        // ---------- KILLAURA: attacking while a shield is raised / a bow is drawn ----------
        // a vanilla client drops attack clicks while an item is in use, so this is impossible
        if (plugin.enabled("killaura") && p.isHandRaised() && p.getHandRaisedTime() >= 2
                && isReleaseItem(p.getActiveItem())) {
            plugin.flag(p, "killaura", "attack while using " + p.getActiveItem().getType().name().toLowerCase());
            cancel = true;
        }

        // ---------- KILLAURA: attack through a wall ----------
        if (plugin.enabled("killaura")) {
            if (!canSee(p, target)) {
                if (d.wall.hit(2)) {
                    plugin.flag(p, "killaura", "attack through a wall");
                    cancel = true;
                }
            } else {
                d.wall.ok();
            }
        }

        if (cancel && plugin.getConfig().getBoolean("cancel-hits", true)) e.setCancelled(true);
    }

    private boolean isReleaseItem(ItemStack item) {
        if (item == null) return false;
        return switch (item.getType()) {
            case SHIELD, BOW, CROSSBOW, TRIDENT, SPYGLASS -> true;
            default -> false;
        };
    }

    /**
     * Can any of 27 sample points of the (slightly enlarged) target hitbox be seen from the eye?
     * Only blocks with collision count (you can hit through grass or flowers).
     */
    private boolean canSee(Player p, Entity target) {
        Location eye = p.getEyeLocation();
        World w = p.getWorld();
        if (!eye.getBlock().isPassable()) return true; // eyes inside a block (e.g. crawling): not judged
        BoundingBox b = target.getBoundingBox().clone().expand(0.3, 0.1, 0.3);
        double[] xs = {b.getMinX(), b.getCenterX(), b.getMaxX()};
        double[] ys = {b.getMinY(), b.getCenterY(), b.getMaxY()};
        double[] zs = {b.getMinZ(), b.getCenterZ(), b.getMaxZ()};
        Vector from = eye.toVector();
        for (double x : xs)
            for (double y : ys)
                for (double z : zs) {
                    Vector dir = new Vector(x, y, z).subtract(from);
                    double len = dir.length();
                    if (len < 0.01) return true;
                    RayTraceResult r = w.rayTraceBlocks(eye, dir.multiply(1 / len), len, FluidCollisionMode.NEVER, true);
                    if (r == null) return true;
                }
        return false;
    }

    // ---------- AUTOCLICKER ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING || !plugin.enabled("autoclicker")) return;
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p);
        long now = System.currentTimeMillis();

        // while digging the client swings every tick - those swings are not counted
        if (now - d.lastDig < 400) {
            d.clicks.reset(now);
            return;
        }
        ClickStats.Summary window = d.clicks.click(now);
        if (window == null) return;

        int maxCps = plugin.getConfig().getInt("checks.autoclicker.max-cps", 18);
        double minStdDev = plugin.getConfig().getDouble("checks.autoclicker.min-interval-stddev-ms", 0);
        int minClicks = plugin.getConfig().getInt("checks.autoclicker.consistency-min-clicks", 10);
        if (window.tooFast(maxCps)) {
            plugin.flag(p, "autoclicker", window.clicks() + " CPS > " + maxCps);
        } else if (window.tooConsistent(minStdDev, minClicks)) {
            plugin.flag(p, "autoclicker", String.format("robotic rhythm: %d clicks, interval deviation %.1f ms",
                    window.clicks(), window.stdDevMs()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDig(BlockDamageEvent e) {
        plugin.data(e.getPlayer()).lastDig = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent e) {
        plugin.data(e.getPlayer()).lastDig = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------

    private double interactionRange(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        return a == null ? 3.0 : a.getValue();
    }
}
