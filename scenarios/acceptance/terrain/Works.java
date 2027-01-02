import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.clearance.Clearance.Status;
import ru.lastbahmut.engineering.roads.RoadMap;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.simulation.Navigation;

// Model fixture. The site grants access and has a test treasury, without crew travel or game ticks.
class Works implements Clearance.Site {
    private final BattleMap map = BattleMap.load("long", 4110);
    private final Navigation nav = new Navigation(map);
    private final RoadMap ground = new RoadMap(map, nav::tileAt);
    private final Clearance clearance = new Clearance();
    private final RoadNetwork roads = new RoadNetwork();
    private final List<RoadNetwork.Node> line = List.of(
            new RoadNetwork.Node(500, 460), new RoadNetwork.Node(580, 460));
    private final Set<String> payments = new HashSet<>();
    private int timber, stock = 100;
    private boolean accepting;

    public boolean authorized(String actor) { return actor.equals("builder"); }
    public Status check(Debris debris) { return Status.READY; }
    public Status work(int id, String actor, Debris debris, MapPlan.Change target) { return check(debris); }
    public boolean remove(Debris slice) {
        var cell = slice.blocks().getFirst();
        return nav.tileAt(cell.x(), cell.y(), cell.z()) == cell.tile();
    }
    public boolean credit(String token, Debris.Yield goods) {
        if (!accepting) return false;
        require(payments.add(token), "duplicate payment");
        timber += goods.timber();
        return true;
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }

    private boolean reserve(int cost) {
        if (stock < cost) return false;
        stock -= cost;
        return true;
    }

    private double route(String phase, Routing.Profile profile) {
        var a = map.point("hollowWest");
        var b = map.point("hollowEast");
        double ticks = 0;
        for (boolean reverse : List.of(false, true)) {
            var path = nav.routing().route(reverse ? b : a, reverse ? a : b, profile);
            require(path.status() == Routing.Status.READY, phase + " " + path.status());
            double time = path.segments().stream().mapToDouble(s ->
                    s.length() / profile.speed(s.surface()) + s.delay()).sum();
            require(Math.abs(time - path.ticks()) < 1e-6, "segment total " + phase);
            if (reverse) require(Math.abs(ticks - time) < 1e-6, "asymmetry " + phase);
            ticks = time;
            System.out.printf(Locale.ROOT, "%s reverse=%s length=%.3f ticks=%.3f maxZ=%.1f%n",
                    phase, reverse, path.length(), ticks,
                    path.segments().stream().mapToDouble(s -> s.to().z()).max().orElseThrow());
        }
        return ticks;
    }

    private void clear() {
        clearance.restore("winter", map);
        var area = Clearance.Area.strip(500, 460, 580, 460, 2);
        var quote = clearance.preview(area, this);
        require(quote.entries().size() == 2 && quote.ticks() == 180
                && quote.materials().timber() == 10, "clearance quote " + quote);
        require(roads.quote(line, ground).issue() == RoadNetwork.Issue.BLOCKED, "uncleared road");
        var order = clearance.order("builder", true, quote.revision(), "first", area, 1, this);
        require(order.status() == Status.ACCEPTED, "clearance refused");
        var duplicate = clearance.order("builder", true, quote.revision(), "first", area, 1, this);
        require(duplicate.status() == Status.REPEATED && duplicate.order() == order.order(), "replay");
        for (int tick = 0; tick < quote.ticks(); tick++) {
            clearance.tick(this);
            nav.changes("debris", clearance.changes());
        }
        require(clearance.pending() == 2 && timber == 0, "delayed payment");
        accepting = true;
        clearance.tick(this);
        clearance.tick(this);
        require(clearance.orders().isEmpty() && payments.size() == 2 && timber == 10, "salvage");
        System.out.printf("clearance objects=2 ticks=%d timber=%d%n", quote.ticks(), timber);
    }

    private void section(int id) {
        var part = roads.current(id);
        for (int half = 0; half < 2; half++) {
            var issue = roads.advance(id, part.ticks() / 2, ground, (section, stage) -> true);
            require(issue == RoadNetwork.Issue.NONE, "section " + issue);
            nav.changes("roads", roads.changes());
        }
    }

    private void run() {
        var cart = Routing.Profile.wagon(.4, .2);
        var foot = Routing.Profile.foot(.2);
        double detour = route("detour", cart);
        clear();
        double cleared = route("cleared", cart);
        double walk = route("foot-snow", foot);
        var quote = roads.quote(line, ground);
        var cells = new HashSet<RoadNetwork.Node>();
        int units = 0;
        for (var section : quote.sections()) {
            units += (section.cells().size() + 5) / 6;
            for (var cell : section.cells()) {
                require(cells.add(new RoadNetwork.Node(cell.x(), cell.z())), "double charge");
            }
        }
        require(quote.allowed() && quote.sections().size() == 19 && cells.size() == 219
                && quote.ticks() == cells.size() * 12 && quote.cost() == units && units == 37, "road quote");
        System.out.printf("road sections=%d cells=%d ticks=%d materials=%d%n",
                quote.sections().size(), cells.size(), quote.ticks(), units);
        var denied = roads.order(quote.revision(), line, ground, cost -> false);
        require(denied.quote().issue() == RoadNetwork.Issue.FUNDS && roads.active().isEmpty(), "funds");
        var order = roads.order(quote.revision(), line, ground, this::reserve);
        require(order.id() > 0 && stock == 63, "reservation");
        var repeat = roads.order(quote.revision(), line, ground, this::reserve);
        require(repeat.quote().issue() == RoadNetwork.Issue.STALE && stock == 63, "stale reservation");
        for (int i = 0; i < 9; i++) section(order.id());
        route("half", cart);
        while (roads.current(order.id()) != null) section(order.id());
        double paved = route("paved", cart);
        require(paved < detour && paved < cleared, "road gain");
        require(Math.abs(route("foot-road", foot) - walk) < 1e-6, "foot speed");
        require(roads.damage(540, 460, 3, (part, stage) -> true) > 0, "damage");
        nav.changes("roads", roads.changes());
        require(Math.abs(route("damage", cart) - detour) < 1e-6, "blocked road");
        var repair = roads.repair(roads.revision(), line, ground, this::reserve);
        require(repair.id() > 0, "repair refused");
        while (roads.current(repair.id()) != null) section(repair.id());
        require(Math.abs(route("repaired", cart) - paved) < 1e-6, "restored road");
        require(stock == 63 - repair.quote().cost() && timber == 10, "final ledger");
    }

    public static void main(String[] args) {
        new Works().run();
    }
}
