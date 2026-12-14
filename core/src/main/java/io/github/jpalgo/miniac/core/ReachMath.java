package io.github.jpalgo.miniac.core;

/** Geometry for the reach and hitbox checks. */
public final class ReachMath {
    /** Longest ray the hitbox check traces. */
    public static final double MAX_RAY = 8.0;

    private ReachMath() {
    }

    /** Distance from a point to the nearest point of a box (0 when inside). */
    public static double distanceToBox(double px, double py, double pz, Aabb b) {
        double dx = px - clamp(px, b.minX(), b.maxX());
        double dy = py - clamp(py, b.minY(), b.maxY());
        double dz = pz - clamp(pz, b.minZ(), b.maxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Unit look vector for Minecraft yaw / pitch in degrees. */
    public static double[] direction(float yaw, float pitch) {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        return new double[]{-Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr)};
    }

    /** Angle in degrees between a look direction and the vector from the eye to a point. */
    public static double angleToPoint(double[] look, double ex, double ey, double ez, double tx, double ty, double tz) {
        double vx = tx - ex, vy = ty - ey, vz = tz - ez;
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        double lookLen = Math.sqrt(look[0] * look[0] + look[1] * look[1] + look[2] * look[2]);
        if (len < 1e-9 || lookLen < 1e-9) return 0;
        double cos = (look[0] * vx + look[1] * vy + look[2] * vz) / (len * lookLen);
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))));
    }

    /** Slab test: does a ray from the origin along {@code dir} hit the box within {@code maxDist}? */
    public static boolean rayHitsBox(double ox, double oy, double oz, double dx, double dy, double dz,
                                     Aabb box, double maxDist) {
        double tMin = 0, tMax = maxDist;
        double[] o = {ox, oy, oz}, d = {dx, dy, dz};
        double[] mn = {box.minX(), box.minY(), box.minZ()}, mx = {box.maxX(), box.maxY(), box.maxZ()};
        for (int a = 0; a < 3; a++) {
            if (Math.abs(d[a]) < 1e-9) {
                if (o[a] < mn[a] || o[a] > mx[a]) return false;
                continue;
            }
            double t1 = (mn[a] - o[a]) / d[a], t2 = (mx[a] - o[a]) / d[a];
            if (t1 > t2) {
                double t = t1;
                t1 = t2;
                t2 = t;
            }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) return false;
        }
        return true;
    }

    /** Reach: is the target farther away than the allowed range plus lag tolerance? */
    public static boolean outOfReach(double distance, double interactionRange, double tolerance) {
        return distance > interactionRange + tolerance;
    }

    /**
     * Hitbox: does the player's line of sight pass through the target box enlarged by {@code expand}
     * (lag allowance)? A player whose eye is inside the box always counts as aiming at it.
     */
    public static boolean aimsAt(double ex, double ey, double ez, float yaw, float pitch, Aabb target, double expand) {
        if (target.contains(ex, ey, ez)) return true;
        double[] dir = direction(yaw, pitch);
        return rayHitsBox(ex, ey, ez, dir[0], dir[1], dir[2], target.expand(expand), MAX_RAY);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
