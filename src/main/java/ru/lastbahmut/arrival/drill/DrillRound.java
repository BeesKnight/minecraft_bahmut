package ru.lastbahmut.arrival.drill;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One practice lane. Distances are relative to its stand: forward, above the floor, lateral. */
public final class DrillRound {
    public enum Lane {
        BOW, MELEE, GRENADE, CANNON, HOLD, BANDAGE, TRENCH;
        public String id() { return name().toLowerCase(Locale.ROOT); }
        public static Lane byId(String id) {
            for (Lane lane : values()) if (lane.id().equals(id)) return lane;
            throw new IllegalArgumentException("Unknown drill");
        }
    }

    public record Point(double forward, double height, double side) {
        public boolean inside() {
            return forward >= -4.5 && forward <= 22 && Math.abs(side) <= 4.45
                    && height >= 0 && height <= 8;
        }
    }

    public enum Result { ACTIVE, HIT, MISS, CANCELLED }

    private static final int TIMEOUT = 20 * 45;
    private final Lane lane;
    private Result result = Result.ACTIVE;
    private int age;
    private int counterUntil;
    private int trench;
    private List<Point> path = List.of();
    private int cursor;
    private boolean accurate;

    public DrillRound(Lane lane) { this.lane = java.util.Objects.requireNonNull(lane); }
    public Lane lane() { return lane; }
    public Result result() { return result; }
    public int age() { return age; }
    public boolean counter() { return counterUntil > age; }
    public double formation() { return 3 + age * .085; }
    public boolean dug(int side) { return side >= -1 && side <= 1 && (trench & (1 << (side + 1))) != 0; }

    /** Test one step of an incoming strike, then move the harmless projectile by one time slice. */
    public Point tick(boolean shielding) {
        if (result != Result.ACTIVE) return null;
        age++;
        if (age >= TIMEOUT) result = Result.CANCELLED;
        if (lane == Lane.MELEE) {
            if (counterUntil != 0 && !counter()) result = Result.MISS;
            if (counterUntil == 0 && age % 40 == 0 && shielding) counterUntil = age + 40;
        }
        if (lane == Lane.HOLD && formation() > 12) result = Result.MISS;
        if (cursor >= path.size()) return null;
        Point next = path.get(cursor++);
        if (cursor == path.size()) finish(accurate);
        return next;
    }

    public void strike() {
        if (lane == Lane.MELEE) finish(counter());
    }

    public void hold() {
        if (lane == Lane.HOLD) finish(formation() >= 8 && formation() <= 11);
    }

    public void bandage() {
        if (lane == Lane.BANDAGE) finish(true);
    }

    public boolean dig(int side) {
        if (result != Result.ACTIVE || lane != Lane.TRENCH || side < -1 || side > 1 || dug(side)) return false;
        trench |= 1 << (side + 1);
        if (trench == 7) finish(true);
        return true;
    }

    private void finish(boolean success) {
        if (result == Result.ACTIVE) result = success ? Result.HIT : Result.MISS;
    }

    /** The trajectory is clipped to this lane, including misses. It never spawns a combat entity. */
    public boolean shoot(Point origin, Point direction, int drawTicks) {
        if (result != Result.ACTIVE || !path.isEmpty() || !origin.inside() || origin.forward() > 3) return false;
        double norm = Math.hypot(direction.forward(), Math.hypot(direction.height(), direction.side()));
        if (!Double.isFinite(norm) || Math.abs(norm - 1) > .001) return false;
        double speed;
        double gravity;
        switch (lane) {
            case BOW -> {
                double draw = Math.clamp(drawTicks, 0, 20) / 20.0;
                speed = draw * (draw + 2);
                gravity = .05;
            }
            case GRENADE -> { speed = .91; gravity = .045; }
            case CANNON -> {
                if (Math.abs(origin.side()) > 2.5) return false;
                origin = new Point(5.5, 1.45, 0);
                speed = 3.8;
                gravity = .018;
            }
            default -> { return false; }
        }
        double target = lane == Lane.BOW ? 15 : 20;
        List<Point> flight = new ArrayList<>();
        Point position = origin;
        for (int tick = 0; tick < 60 && speed > 0 && direction.forward() > 0; tick++) {
            double dx = speed * direction.forward();
            double dy = speed * direction.height() - gravity * (tick + .5);
            double dz = speed * direction.side();
            double fraction = 1;
            if (dy < 0) fraction = Math.min(fraction, -position.height() / dy);
            if (lane != Lane.GRENADE) fraction = Math.min(fraction, (target - position.forward()) / dx);
            Point next = new Point(position.forward() + dx * fraction,
                    Math.max(0, position.height() + dy * fraction), position.side() + dz * fraction);
            if (!next.inside()) break;
            flight.add(next);
            if (next.height() < .001) {
                accurate = lane == Lane.GRENADE && Math.hypot(next.forward() - 11, next.side()) <= 2;
                break;
            }
            if (lane != Lane.GRENADE && next.forward() >= target - .001) {
                accurate = Math.hypot(next.height() - 1.5, next.side()) <= .85;
                break;
            }
            position = next;
        }
        path = List.copyOf(flight);
        if (path.isEmpty()) finish(false);
        return true;
    }
}
