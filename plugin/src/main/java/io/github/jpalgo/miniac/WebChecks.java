package io.github.jpalgo.miniac;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

/**
 * AntiWeb - movement inside cobwebs. The limits themselves are in
 * {@link io.github.jpalgo.miniac.core.WebMovementRules}; this class feeds them one movement packet
 * at a time (Bukkit's move event skips small movements) and applies the setback.
 */
public class WebChecks {
    private final MiniAC plugin;

    public WebChecks(MiniAC plugin) {
        this.plugin = plugin;
    }

    /** Called every tick on the main thread - processes the positions collected from packets. */
    public void process(Player p, PlayerData d, PacketGuard g) {
        boolean active = plugin.enabled("antiweb") && !g.skipChecks;
        MoveSample s;
        while ((s = g.samples.poll()) != null) {
            if (active) {
                check(p, d, g, s);
            } else {
                d.webPrev = s;
                d.web.reset();
            }
        }
    }

    private void check(Player p, PlayerData d, PacketGuard g, MoveSample s) {
        MoveSample prev = d.webPrev;
        d.webPrev = s;
        if (prev == null || s.afterTeleport()) {
            d.web.reset();
            return;
        }
        World w = p.getWorld();
        BoundingBox fromBox = Collisions.boxAt(p, prev.x(), prev.y(), prev.z());
        // a movement is slowed down if the player ended the previous tick inside a web
        if (!Collisions.touches(w, fromBox.clone().expand(-0.001), Material.COBWEB)) {
            d.web.reset();
            return;
        }
        if (d.web.enterTick() == 1) {
            // first tick: the multiplier applies to all the speed built up before - not judged
            d.webEntry = new Location(w, prev.x(), prev.y(), prev.z());
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (MovementChecks.isExempt(p, d, nowMs) || nowMs - d.lastVelocity < 1500
                || System.nanoTime() - g.lastVelocityOut < 1500 * 1_000_000L
                || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || Collisions.touchesSpecial(w, fromBox, false)) {
            return;
        }

        double dx = s.x() - prev.x(), dy = s.y() - prev.y(), dz = s.z() - prev.z();
        boolean groundFrom = Collisions.onGround(p, fromBox, 0.05);
        boolean groundTo = Collisions.onGround(p, Collisions.boxAt(p, s.x(), s.y(), s.z()), 0.05);
        AttributeInstance attr = p.getAttribute(Attribute.MOVEMENT_SPEED);
        double speed = attr == null ? 0.1 : attr.getValue();
        int jump = MovementChecks.amplifier(p, PotionEffectType.JUMP_BOOST);

        String reason = d.web.evaluate(dx, dy, dz, groundFrom, groundTo, speed, jump, s.time());
        if (reason == null) return;

        plugin.flag(p, "antiweb", reason);
        if (plugin.getConfig().getBoolean("setback", true) && d.webEntry != null && d.webEntry.getWorld() == w) {
            Location back = d.webEntry.clone();
            back.setYaw(p.getLocation().getYaw());
            back.setPitch(p.getLocation().getPitch());
            p.teleport(back);
        }
        d.web.reset();
    }
}
