import java.util.List;
import java.util.function.BiPredicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.PassengerTrip.Vehicle;

/** B3. Run against an already built game JAR, outside the regular test suite. */
public final class BankExit {
    private static final double X = 500.5;
    private static final double Z = 701.5;
    private static final Stop FAR = new Stop(X, 705.5);
    private static final int GROUND = 7 | (7 << 6);
    private static final int WALL = GROUND | (3 << 3);

    private static List<Stop> exit(BattleMap map, Navigation nav, BiPredicate<Double, Double> open) {
        var wagon = new Vehicle(19, "Обоз", "", X, Z, X, 820.5, 0, 20, .6);
        var ride = PassengerTrip.board(wagon, List.of(), -54);
        ride.leave();
        if (ride.advance(map, nav, true, wagon) != PassengerTrip.Result.EXIT)
            throw new IllegalStateException("Нет запроса на высадку");
        return ride.exits(map, nav, open);
    }

    public static void main(String[] args) {
        var map = BattleMap.load("long");
        var nav = new Navigation(map);
        System.out.printf("map=%s seed=%d%n", map.id(), map.seed());
        BiPredicate<Double, Double> open = (x, z) -> x == FAR.x() && z == FAR.z();
        if (!nav.clear(X, Z, FAR.x(), FAR.z()) || !exit(map, nav, open).equals(List.of(FAR)))
            throw new IllegalStateException("Контроль без стены: исходная площадка недоступна");

        // A two-block wall spans the entire search radius. Sample the live columns
        // before asking for exits, just as a local movement probe would.
        nav.probe((x, z) -> z == 704 ? WALL : -1);
        nav.nearestFree(X, Z);
        if (!nav.free(X, Z) || !nav.free(FAR.x(), FAR.z()) || nav.clear(X, Z, FAR.x(), FAR.z()))
            throw new IllegalStateException("Условия проверки стены не выполнены");
        if (!exit(map, nav, (x, z) -> false).isEmpty())
            throw new AssertionError("Высадка без свободной площадки");
        var near = new Stop(X, 702.5);
        if (!exit(map, nav, (x, z) -> x == near.x() && z == near.z()).equals(List.of(near)))
            throw new AssertionError("Пропущено место перед стеной");

        var stops = exit(map, nav, open);
        System.out.println("wall z=704, start=" + new Stop(X, Z) + ", exits=" + stops);
        if (!stops.isEmpty())
            throw new AssertionError("Высадка за стеной при закрытом проходе");
        System.out.println("PASS: ожидание безопасной высадки");
    }
}
