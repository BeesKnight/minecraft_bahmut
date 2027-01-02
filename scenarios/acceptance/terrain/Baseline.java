import java.util.List;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Stop;

// Public model APIs on 9cb7ce3, winter map v2. No live chunks or weather on this section.
class Baseline {
    private static final BattleMap MAP = BattleMap.load("long");

    public static void main(String[] args) {
        for (boolean bridge : List.of(true, false)) {
            for (boolean reverse : List.of(false, true)) {
                Stop start = new Stop(500.5, reverse ? 2695.5 : 2195.5);
                Stop end = new Stop(500.5, reverse ? 2195.5 : 2695.5);
                for (int repeat = 0; repeat < 3; repeat++) {
                    run(start, end, bridge, false);
                    run(new Stop(140.5, start.z()), new Stop(140.5, end.z()), bridge, false);
                }
            }
        }
        for (int repeat = 0; repeat < 3; repeat++) {
            run(new Stop(500.5, 2195.5), new Stop(500.5, 2695.5), false, true);
        }
    }

    private static void run(Stop start, Stop end, boolean bridge, boolean reopen) {
        var roads = new PassengerRoad(MAP, start.x(), start.z(), bridge, false, i -> true, i -> false);
        var route = roads.route(end);
        var nav = new Navigation(MAP);
        nav.bridge(bridge);
        var trip = PassengerTrip.scheduled(MAP, nav, start.x(), start.z(), route, "QA", List.of(), -1);
        if (trip == null) throw new IllegalStateException("Trip unavailable");
        double length = 0;
        Stop from = start;
        for (Stop stop : route.path()) {
            length += Math.hypot(stop.x() - from.x(), stop.z() - from.z());
            from = stop;
        }
        int expected = (int) Math.ceil(length / .83);
        double actual = 0;
        var result = PassengerTrip.Result.MOVING;
        int ticks = 0;
        double maxX = start.x();
        while (result == PassengerTrip.Result.MOVING && ticks < 3000) {
            double x = trip.x(), z = trip.z();
            if (reopen && ticks == 20) {
                bridge = true;
                nav.bridge(true);
                System.out.printf("Reopened at %s after %d ticks, remaining %d m%n",
                    new Stop(x, z), ticks, trip.remaining());
            }
            nav.advance();
            result = trip.advance(MAP, nav, bridge, null);

            actual += Math.hypot(trip.x() - x, trip.z() - z);
            maxX = Math.max(maxX, trip.x());
            ticks++;
        }
        System.out.printf(java.util.Locale.ROOT,
            "%s -> %s bridge=%s path=%s forecast=%d s (%d ticks) length=%.2f actual=%.2f %d ticks %s%n",
            start, end, bridge, route.path(), route.seconds(), expected, length, actual, ticks, result);
        System.out.printf(java.util.Locale.ROOT, "End %.1f,%.1f maxX=%.1f%n", trip.x(), trip.z(), maxX);
    }
}
