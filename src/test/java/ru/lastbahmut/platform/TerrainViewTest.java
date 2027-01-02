package ru.lastbahmut.platform;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

class TerrainViewTest {
    @Test void visibleColumnsOnlyAndNoUnboundedRequest() {
        var map = BattleMap.load("long");
        var nav = new Navigation(map);
        var roads = new RoadNetwork();
        var clearance = new Clearance();
        clearance.restore("survey",map);
        var log = map.point("hollowLog");
        var view = TerrainView.sample(nav,roads,clearance,log.x()-1,log.z()-1,12,3,
                (x,z) -> x == log.x() && z == log.z());
        assertEquals(1,view.columns().size());
        var column = view.columns().getFirst();
        assertEquals(Debris.Kind.LOG,column.debrisKind());
        assertEquals(61,column.ground());
        assertEquals(nav.revision(),view.revision());
        assertThrows(IllegalArgumentException.class, () -> TerrainView.sample(nav,roads,clearance,
                Integer.MAX_VALUE,0,1,1,(x,z) -> true));
        assertThrows(IllegalArgumentException.class, () -> TerrainView.sample(nav,roads,clearance,
                0,0,33,1,(x,z) -> true));
        var west = map.point("hollowWest");
        var road = TerrainView.sample(nav,roads,clearance,west.x(),west.z(),1,1,(x,z) -> true);
        assertEquals(TerrainView.Road.ORIGINAL,road.columns().getFirst().road());
        nav.changes("craters",List.of(new MapPlan.Change(log.x()-4,60,log.z(),MapPlan.Tile.AIR)));
        var changed = TerrainView.sample(nav,roads,clearance,log.x()-4,log.z(),1,1,(x,z) -> true);
        assertNotEquals(view.revision(),changed.revision());
        assertEquals(60,changed.columns().getFirst().feet());
    }
}
