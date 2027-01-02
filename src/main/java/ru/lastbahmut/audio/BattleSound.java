package ru.lastbahmut.audio;

/** Perspective of a listener. Send a direction sector and a loudness band, never a hidden gun position. */
public record BattleSound(int azimuth, int distance, int shock, boolean impact) {
    private static final double STEP = 2 * Math.PI / 16;
    public static final int RANGE = 320;
    public static final int NEAR = 48;

    public BattleSound {
        if (azimuth < 0 || azimuth >= 16 || distance < 0 || distance >= RANGE || shock < 0 || shock > 100)
            throw new IllegalArgumentException("Invalid battlefield sound");
    }

    /** Radius zero denotes gunfire. Smoke impacts use the separate smoke effect. */
    public static BattleSound at(double dx, double dy, double dz, int blastRadius) {
        double metres = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!Double.isFinite(metres) || metres >= RANGE) return null;
        int direction = Math.floorMod((int) Math.round(Math.atan2(dz, dx) / STEP), 16);
        int pressure = blastRadius <= 0 ? 0
                : (int) Math.round(100 * Math.clamp(1 - metres / (blastRadius * 2.5), 0, 1));
        return new BattleSound(direction, (int) metres / 8 * 8, pressure, blastRadius > 0);
    }

    public boolean nearby() { return distance < NEAR; }
    public double x() { return Math.cos(azimuth * STEP); }
    public double z() { return Math.sin(azimuth * STEP); }
    public int delayTicks() { return Math.round(distance * 20f / 343); }
    public float gain() { return .9f * (1f - (float) distance / RANGE); }
}
