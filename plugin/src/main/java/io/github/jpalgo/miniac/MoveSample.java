package io.github.jpalgo.miniac;

/** Position from one movement packet (= one client tick). */
public record MoveSample(double x, double y, double z, long time, boolean afterTeleport) {
}
