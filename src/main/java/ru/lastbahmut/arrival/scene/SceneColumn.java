package ru.lastbahmut.arrival.scene;

import java.util.List;
import ru.lastbahmut.arrival.scene.Convoy.Wagon;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Pose;

/**
 * Decorations and dismounts are functions of the saved clock and the actual
 * approach. Rebuilding a frame never consumes a reserve or advances a timer.
 */
public final class SceneColumn {
    public static final int PASS = 410, CLIMB_DOWN = Convoy.STOP + 2;
    public static final int LIFT = Convoy.STOP + 58, SET_DOWN = Convoy.STOP + 70;

    private SceneColumn() {}

    /** Distance along the incoming line. The front of the ambulance faces the opposite way. */
    public static double ambulance(ConvoyRoute route, int wagons, int tick) {
        double centre = route.gateDistance(wagons) - 121;
        if (centre < 40) centre = route.lead(PASS, wagons);
        return centre + (PASS - tick) * .095;
    }

    public static Pose returning(ConvoyRoute route, double distance) {
        Pose centre = route.pose(distance);
        return new Pose(centre.offset(5,0), centre.yaw()+180);
    }

    public static int reaction(int tick, int index, int firstBench) {
        int separation = Math.abs(index - firstBench);
        return tick - (Convoy.BLAST + 1 + separation);
    }

    /** The nearest guard can only reach the crates from the immediately preceding cart. */
    public static boolean carries(List<Wagon> wagons, int index) {
        var cart = wagons.get(index);
        return index+1 < wagons.size() && cart.kind() == Convoy.Kind.PEOPLE && !cart.riders().isEmpty()
                && !wagons.get(index+1).cargo().isEmpty();
    }

    public static int dismounts(List<Wagon> wagons, int index, int tick) {
        if (tick < CLIMB_DOWN) return 0;
        if (carries(wagons,index)) return 1;
        var cart = wagons.get(index);
        if (index != 0 || cart.kind() != Convoy.Kind.PEOPLE) return 0;
        return Math.min(cart.riders().size(), tick < CLIMB_DOWN+10 ? 1 : 2);
    }

    /** Remove the last visible package (one or two lots), never split a pair of IDs. */
    public static List<Long> packageIds(Wagon freight) {
        int size = freight.cargo().size();
        return size == 0 ? List.of() : freight.cargo().subList((size-1)/2*2, size);
    }

    /** A view of the remaining load. The immutable departure bill still owns everything. */
    public static Wagon aboard(Wagon original, int off, boolean lifting) {
        int removed = lifting ? packageIds(original).size() : 0;
        if (removed == 0 && off == 0) return original;
        return new Wagon(original.kind(), original.riders().subList(0, original.riders().size()-off),
                original.cargo().subList(0,original.cargo().size()-removed),original.driver());
    }

    public static double ease(double t) {
        t = Math.clamp(t,0,1);
        return t*t*(3-2*t);
    }
}
