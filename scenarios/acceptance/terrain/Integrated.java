import java.util.List;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.TerrainWagons;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Stop;

// The provider selected in Match on b572b90, including asynchronous route searches.
class Integrated {
    private static final BattleMap MAP = BattleMap.load("long");

    public static void main(String[] args) {
        if (args.length > 0) {
            run(new Stop(140.5, 2195.5), new Stop(140.5, 2695.5), true, true, false);
            return;
        }
        for (boolean bridge : List.of(true, false)) {
            for (boolean reverse : List.of(false, true)) {
                Stop start = new Stop(140.5, reverse ? 2695.5 : 2195.5);
                Stop end = new Stop(140.5, reverse ? 2195.5 : 2695.5);
                for (int repeat = 0; repeat < 3; repeat++) run(start, end, bridge, false, false);
            }
        }
        for (int repeat = 0; repeat < 3; repeat++) {
            run(new Stop(500.5, 2195.5), new Stop(500.5, 2695.5), false, false, true);
        }
    }

    private static void run(Stop start, Stop end, boolean bridge, boolean all, boolean reopen) {
        var nav = new Navigation(MAP);
        nav.bridge(bridge);
        var terrain = TerrainWagons.provider(nav);
        PassengerRoad.Route route = null;
        int polls = 0;
        int limit = all ? 200 : reopen ? 500 : 64;
        for (; polls < limit; polls++) {
            nav.advance();
            var roads = new PassengerRoad(MAP, start.x(), start.z(), bridge, false,
                    i -> all || i == 12 || i == 15 || (reopen && (i == 13 || i == 16)), i -> false, 0, (a, b) -> true, terrain);
            route = roads.route(end);
            if (!roads.calculating()) break;
        }
        System.out.printf("expanded=%d searches=%d cacheHits=%d%n", nav.routing().stats().expanded(),
                nav.routing().stats().searches(), nav.routing().stats().cacheHits());
        System.out.printf("bridge=%s %s -> %s polls=%d status=%s%n",
                bridge, start, end, Math.min(polls + 1, limit), terrain.status());
        if (route == null) return;
        var trip = PassengerTrip.scheduled(MAP, nav, start.x(), start.z(), route, "QA", List.of(), -1);
        if (trip == null) {
            System.out.println("Refused after planning");
            return;
        }
        int ticks = 0, waiting = 0;
        double maxX = start.x();
        var result = PassengerTrip.Result.MOVING;
        while (result == PassengerTrip.Result.MOVING && ticks < 3000) {
            nav.advance();
            if (reopen && ticks == 20) {
                bridge = true;
                nav.bridge(true);
            }
            result = trip.advance(MAP, nav, bridge, null, (x,z) -> true, (x,z) -> true, ticks, terrain);
            if (trip.calculating()) waiting++;
            maxX = Math.max(maxX, trip.x());
            ticks++;
        }
        System.out.printf(java.util.Locale.ROOT, "forecast=%d ticks (%d s), actual=%d ticks, waiting=%d maxX=%.2f end=%s result=%s%n",
                route.plan().ticks(), route.seconds(), ticks, waiting, maxX, new Stop(trip.x(), trip.z()), result);
    }
}
