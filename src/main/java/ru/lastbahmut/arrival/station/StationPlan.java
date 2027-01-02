package ru.lastbahmut.arrival.station;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Coordinates are block cells. The railhead has its own flat generator with the snow surface at 64. */
public final class StationPlan {
    public enum Kind { KIT, DRILL, BOARD, TABLE, CONTRACT, HOME }
    public record Cell(int x, int y, int z) {}
    public record Point(Kind kind, String id, int x, int y, int z) {
        public Cell cell() { return new Cell(x, y, z); }

        // A marker mannequin has no hitbox. The plinth and the panel behind the uniform both work.
        public boolean contains(Cell hit) {
            int dx = hit.x - x, dy = hit.y - y, dz = hit.z - z;
            return switch (kind) {
                case KIT -> dz == 0 && (dx == 0 && dy == 0 || dx == -1 && dy >= 1 && dy <= 2);
                case BOARD -> Math.abs(dx) <= 1 && Math.abs(dy) <= 1 && dz == 0;
                case CONTRACT -> Math.abs(dx) <= 1 && dy == 0 && dz == 0;
                case TABLE -> Math.abs(dx) <= 1 && dy == 0 && Math.abs(dz) <= 1;
                default -> cell().equals(hit);
            };
        }
    }

    public static final List<String> DRILLS = List.of("bow","melee","grenade","cannon","hold","bandage","trench");
    private static final List<String> KITS = List.of("viking","knight","sniper","archer","engineer","medic",
            "scout","sapper","officer");
    public static final List<Point> POINTS = points();

    private StationPlan() {}

    public static Cell spawn(int index) {
        int pad = Math.floorMod(index, 12);
        return new Cell(-3 + 2 * (pad % 4), 64, 29 + 2 * (pad / 4));
    }

    public static Point drill(String id) {
        int lane = DRILLS.indexOf(id);
        if (lane < 0) throw new IllegalArgumentException(id);
        return new Point(Kind.DRILL, id, -45, 64, lane * 10 - 30);
    }

    public static Optional<Point> at(Cell hit) {
        return POINTS.stream().filter(p -> p.contains(hit)).findFirst();
    }

    private static List<Point> points() {
        var result = new ArrayList<Point>();
        for (int i = 0; i < KITS.size(); i++)
            result.add(new Point(Kind.KIT, KITS.get(i), -23, 64, 5 - 2*i));
        DRILLS.forEach(id -> result.add(drill(id)));
        result.add(new Point(Kind.BOARD, "", -6, 65, 9));
        result.add(new Point(Kind.BOARD, "", 6, 65, -21));
        result.add(new Point(Kind.TABLE, "", 11, 64, -9));
        result.add(new Point(Kind.CONTRACT, "", 11, 64, 0));
        result.add(new Point(Kind.HOME, "", 6, 64, 28));
        return List.copyOf(result);
    }
}
