import java.util.List;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;

// Sample the independent control points from 01. This reads the plan, not generated chunks.
class Relief {
    public static void main(String[] args) {
        for (long seed : List.of(4110L, 4111L, 4112L)) {
            var map = BattleMap.load("long", seed);
            var plan = MapPlan.forMap(map);
            var nav = new Navigation(map);
            System.out.printf("seed=%d version=%d%n", map.seed(), map.version());
            for (int[] p : new int[][]{{500,134},{500,460},{532,460},{540,460},{548,460},
                                       {580,460},{539,168},{567,163}}) {
                int x = p[0], z = p[1], feet = plan.feet(x,z);
                System.out.printf("x=%d z=%d plan=%d floor=%.0f support=%s body=%s road=%s%n",
                    x, z, feet, nav.floor(x+.5,z+.5), plan.tileAt(x,feet-1,z),
                    plan.tileAt(x,feet,z), plan.road(x,z));
            }
            var strip = plan.debris().stream().filter(d -> d.blocks().stream().anyMatch(b ->
                    b.x() >= 500 && b.x() <= 580 && Math.abs(460 - b.z()) <= 2)).toList();
            for (var d : strip) {
                System.out.printf("debris=%s %s pos=%s ticks=%d timber=%d%n",
                    d.id(), d.kind(), d.at(), d.kind().ticks, d.kind().materials.timber());
            }
        }
    }
}
