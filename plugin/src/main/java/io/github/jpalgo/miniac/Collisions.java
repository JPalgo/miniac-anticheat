package io.github.jpalgo.miniac;

import io.github.jpalgo.miniac.core.Aabb;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** World collision queries computed on the server (the client cannot forge them). */
public final class Collisions {
    private Collisions() {
    }

    public static Aabb aabb(BoundingBox b) {
        return new Aabb(b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ());
    }

    public static BoundingBox boxAt(Player p, double x, double y, double z) {
        double half = p.getWidth() / 2.0;
        return new BoundingBox(x - half, y, z - half, x + half, y + p.getHeight(), z + half);
    }

    public static BoundingBox boxAt(Player p, Location l) {
        return boxAt(p, l.getX(), l.getY(), l.getZ());
    }

    /** Is there anything solid below the feet (up to {@code depth} blocks down)? */
    public static boolean onGround(Player p, BoundingBox box, double depth) {
        BoundingBox feet = new BoundingBox(box.getMinX() - 0.001, box.getMinY() - depth, box.getMinZ() - 0.001,
                box.getMaxX() + 0.001, box.getMinY() + 0.001, box.getMaxZ() + 0.001);
        if (collides(p.getWorld(), feet)) return true;
        // standing on a boat / shulker / happy ghast
        for (Entity en : p.getNearbyEntities(1.5, 2.0, 1.5)) {
            String t = en.getType().name();
            if ((t.contains("BOAT") || t.contains("RAFT") || t.contains("SHULKER") || t.contains("HAPPY_GHAST"))
                    && en.getBoundingBox().expand(0.05, depth, 0.05).overlaps(feet)) {
                return true;
            }
        }
        return false;
    }

    public static boolean collides(World w, BoundingBox area) {
        int minX = floor(area.getMinX()), maxX = floor(area.getMaxX());
        int minY = floor(area.getMinY()) - 1, maxY = floor(area.getMaxY()); // -1: fences are 1.5 blocks tall
        int minZ = floor(area.getMinZ()), maxZ = floor(area.getMaxZ());
        for (int x = minX; x <= maxX; x++)
            for (int y = minY; y <= maxY; y++)
                for (int z = minZ; z <= maxZ; z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType().isAir()) continue;
                    for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) {
                        if (bb.shift(x, y, z).overlaps(area)) return true;
                    }
                }
        return false;
    }

    /** Does the box overlap a block of the given type (treated as a full cube)? */
    public static boolean touches(World w, BoundingBox area, Material type) {
        for (int x = floor(area.getMinX()); x <= floor(area.getMaxX()); x++)
            for (int y = floor(area.getMinY()); y <= floor(area.getMaxY()); y++)
                for (int z = floor(area.getMinZ()); z <= floor(area.getMaxZ()); z++) {
                    if (w.getBlockAt(x, y, z).getType() != type) continue;
                    if (new BoundingBox(x, y, z, x + 1, y + 1, z + 1).overlaps(area)) return true;
                }
        return false;
    }

    /** Water, lava, ladders, berry bushes, powder snow, ... - blocks that change movement physics. */
    public static boolean touchesSpecial(World w, BoundingBox area, boolean includeWeb) {
        for (int x = floor(area.getMinX()); x <= floor(area.getMaxX()); x++)
            for (int y = floor(area.getMinY()); y <= floor(area.getMaxY()); y++)
                for (int z = floor(area.getMinZ()); z <= floor(area.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (m.isAir()) continue;
                    if (b.isLiquid() || Tag.CLIMBABLE.isTagged(m) || isSpecial(m) || (includeWeb && m == Material.COBWEB)
                            || (b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged())) {
                        return true;
                    }
                }
        return false;
    }

    public static boolean isSpecial(Material m) {
        return switch (m) {
            case POWDER_SNOW, SCAFFOLDING, SWEET_BERRY_BUSH, HONEY_BLOCK, BUBBLE_COLUMN,
                 KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS -> true;
            default -> false;
        };
    }

    public static int floor(double v) {
        return (int) Math.floor(v);
    }
}
