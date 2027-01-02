package ru.lastbahmut.arrival.scene;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * An ordered line of supports supplied by terrain, from the tail's departure
 * point to the lead axle's stop. No call to a height map that can pick a roof
 * or a different deck of a bridge. Distances along the line are in blocks.
 */
public final class ConvoyRoute {
    public record Point(double x, double y, double z) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Invalid route coordinate");
        }

        Point mix(Point other, double t) {
            return new Point(x + (other.x - x) * t, y + (other.y - y) * t, z + (other.z - z) * t);
        }

        double distance(Point other) {
            return Math.hypot(Math.hypot(x - other.x, z - other.z), y - other.y);
        }
    }

    public record Pose(Point at, float yaw) {
        public Point offset(double lateral, double ahead) {
            double a = Math.toRadians(yaw);
            return new Point(at.x + lateral * Math.cos(a) - ahead * Math.sin(a),
                    at.y, at.z + lateral * Math.sin(a) + ahead * Math.cos(a));
        }
    }

    public static final int SPACING = 9;
    private final List<Point> road;
    private final List<Point> yard;
    private final double[] length;
    private final double gateDistance;

    public ConvoyRoute(List<Point> road, List<Point> yard) {
        this(road, yard, null);
    }

    /** Gate is the centre of the passage at road height. Short trips only require a yard. */
    public ConvoyRoute(List<Point> road, List<Point> yard, Point gate) {
        this.road = List.copyOf(road);
        this.yard = List.copyOf(yard);
        if (yard.isEmpty() || yard.size() > 256 || road.size() > 8192)
            throw new IllegalArgumentException("Invalid approach");
        length = new double[road.size()];
        for (int i = 1; i < road.size(); i++) {
            Point a = road.get(i-1), b = road.get(i);
            double distance = a.distance(b);
            if (distance < .001 || Math.abs(a.y - b.y) > distance * .5)
                throw new IllegalArgumentException("Unusable incline");
            length[i] = length[i-1] + distance;
        }
        gateDistance = gate == null ? Double.NaN : locateGate(gate);
    }

    private double locateGate(Point gate) {
        double nearest = Double.POSITIVE_INFINITY;
        double distance = 0;
        for (int i = 1; i < road.size(); i++) {
            var a = road.get(i-1);
            var b = road.get(i);
            double dx = b.x-a.x, dy = b.y-a.y, dz = b.z-a.z;
            double dot = (gate.x-a.x)*dx + (gate.y-a.y)*dy + (gate.z-a.z)*dz;
            double fraction = Math.clamp(dot/(dx*dx + dy*dy + dz*dz), 0, 1);
            double error = gate.distance(a.mix(b, fraction));
            if (error < nearest) {
                nearest = error;
                distance = length[i-1] + fraction*(length[i]-length[i-1]);
            }
        }
        if (nearest > .5 || distance <= 0 || distance >= length())
            throw new IllegalArgumentException("Gate is outside the approach");
        return distance;
    }

    public double gateDistance(int wagons) {
        return Double.isNaN(gateDistance) ? lead(1250, wagons) : gateDistance;
    }

    /** Allow a full block of clearance ahead of the horse before the cart advances. */
    public boolean gateDue(int tick, int wagons) {
        return tick >= Convoy.GATE || !Double.isNaN(gateDistance) && lead(tick, wagons) + 5.3 >= gateDistance;
    }

    public List<Point> yard() { return yard; }
    public double length() { return length.length == 0 ? 0 : length[length.length-1]; }

    /** Count the same distinct landing positions that the final handover can reserve. */
    public int capacity() {
        var places = new ArrayList<Point>();
        for (var candidate : yard) {
            if (Convoy.separate(places, candidate)) places.add(candidate);
        }
        return places.size();
    }

    /** Test the geometry before charging the reserve. The platform rechecks the live blocks. */
    public boolean fits(int wagons) {
        if (wagons < 1 || length() < SPACING * (wagons - 1) + 32) return false;
        if (Double.isFinite(gateDistance) && gateDistance <= lead(Convoy.ORDER, wagons) + 5.3) return false;
        // A folded road can place two carts on top of one another despite adequate arc length.
        for (double head = SPACING * (wagons-1); head <= length(); head += 1) {
            for (int i = 0; i < wagons; i++) {
                Point a = point(head - i * SPACING);
                for (int j = 0; j < i; j++) {
                    Point b = point(head - j * SPACING);
                    if (Math.hypot(a.x - b.x, a.z - b.z) < 6.6) return false;
                }
            }
        }
        return true;
    }

    public Point point(double distance) {
        if (distance <= 0) return road.getFirst();
        if (distance >= length()) return road.getLast();
        int i = Arrays.binarySearch(length, distance);
        if (i >= 0) return road.get(i);
        i = -i-1;
        return road.get(i-1).mix(road.get(i), (distance - length[i-1]) / (length[i] - length[i-1]));
    }

    public Pose pose(double distance) {
        Point front = point(distance + 1.15), back = point(distance - 1.15);
        return new Pose(point(distance), (float)Math.toDegrees(Math.atan2(back.x - front.x, front.z - back.z)));
    }

    /** Ease into a trot, check the horses at the blast, coast to rest in the yard. */
    public double lead(int tick, int wagons) {
        double start = (wagons-1) * SPACING;
        return start + (length()-start) * progress(tick) / progress(Convoy.STOP);
    }

    /** Integrated pace in equivalent cruise ticks. Used by the client for camera interpolation. */
    public static double progress(double tick) {
        double t = Math.clamp(tick, Convoy.BOARD, Convoy.STOP) - Convoy.BOARD;
        double brake = Math.max(0, t - (Convoy.STOP - Convoy.BOARD - 120));
        double check = Math.clamp((tick - Convoy.BLAST) / 42., 0, 1);
        return (t < 40 ? t*t/80 : t-20) - brake*brake/240
                - 14 * (check - Math.sin(check * Math.PI*2)/(Math.PI*2));
    }
}
