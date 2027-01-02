import java.util.List;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.maps.routing.Routing.Position;
import ru.lastbahmut.maps.routing.Routing.Profile;
import ru.lastbahmut.maps.routing.Routing.Surface;

// Two narrow routes. Corners are square, so the lengths are 80 and 80 + twice the height.
class GridCheck implements Routing.Terrain {
    private final int height;
    private final boolean directPaved, blocked;

    GridCheck(int height, boolean directPaved, boolean blocked) {
        this.height = height;
        this.directPaved = directPaved;
        this.blocked = blocked;
    }

    public int width() { return 101; }
    public int length() { return 81; }
    public long revision() { return 1; }

    public int floor(int x, int previousY, int z) {
        if (x < 10 || x > 90 || z < 10 || z > 10 + height) return 0;
        if (blocked && x == 50 && z == 10 + height) return 0;
        return z == 10 || z == 10 + height || x == 10 || x == 90 ? 64 : 0;
    }

    public Surface surface(int x, int feet, int z) {
        // Both vertices occupy snow until the direct route is paved.
        if (z == 10 && !directPaved) return Surface.SNOW;
        return Surface.ROAD;
    }

    public boolean clear(Position a, Position b, Profile profile) {
        return a.x() == b.x() || a.z() == b.z();
    }

    public static void main(String[] args) {
        for (boolean reverse : List.of(false, true)) {
            check(reverse, 20, false, false, false, 302.5);
            check(reverse, 40, false, false, false, 400);
            check(reverse, 40, false, false, false, 402.5);
            check(reverse, 60, false, false, false, 400);
            check(reverse, 20, false, true, false, 400);
            check(reverse, 20, true, false, false, 200);
            check(reverse, 20, false, false, true, 400);
            check(reverse, 20, true, false, true, 400);
        }
    }

    private static void check(boolean reverse, int height, boolean paved, boolean blocked,
                              boolean foot, double expected) {
        var terrain = new GridCheck(height, paved, blocked);
        var routes = new Routing(terrain);
        var profile = foot ? Profile.foot(.2) : Profile.wagon(.4, .2);
        var start = new Position(reverse ? 90.5 : 10.5, 64, 10.5);
        var end = new Position(reverse ? 10.5 : 90.5, 64, 10.5);
        // Two half-snow endpoints add 2.5 ticks to the detour. A stop on the direct
        // route makes the two paths exactly equal in the tie case.
        var rules = new Routing.Conditions() {
            @Override public double delay(int x, int y, int z) {
                return expected == 402.5 && x == 50 && z == 10 ? 2.5 : 0;
            }
        };
        var route = routes.search(start, end, 0, profile, rules).advance(10000, Long.MAX_VALUE);
        if (expected == 402.5) {
            for (int repeat = 0; repeat < 5; repeat++) {
                var next = new Routing(terrain).search(start, end, 0, profile, rules).advance(10000, Long.MAX_VALUE);
                if (!route.segments().equals(next.segments())) throw new AssertionError("Unstable tie");
            }
        }
        if (route.status() != Routing.Status.READY || Math.abs(route.ticks() - expected) > 1e-8
                || !route.at(route.ticks()).equals(end)) throw new AssertionError(route);
        System.out.printf(java.util.Locale.ROOT,
            "reverse=%s detour=%d paved=%s blocked=%s foot=%s expected=%.1f actual=%.1f length=%.0f%n",
            reverse, 80 + 2 * height, paved, blocked, foot, expected, route.ticks(), route.length());
    }
}
