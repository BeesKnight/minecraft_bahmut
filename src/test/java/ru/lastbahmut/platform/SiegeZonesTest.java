package ru.lastbahmut.platform;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.engineering.Shell.Position;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

final class SiegeZonesTest {
    private static Position at(BattleMap.Point p,double dy) {
        return new Position(p.x()+.5,p.y()+dy,p.z()+.5);
    }

    @Test void onlyTheSpanAndItsRailsBelongToTheDestructibleBridge() {
        for(var id:List.of("mill","blitz","normal","long")) {
            var map=BattleMap.load(id);
            var p=map.point("bridge");
            assertTrue(SiegeZones.bridge(map,at(p,0)));
            assertTrue(SiegeZones.bridge(map,at(p.offset(map.bridgeRadius(),0,0),2)));
            assertFalse(SiegeZones.bridge(map,at(p,-1.01)));
            assertFalse(SiegeZones.bridge(map,at(p,2)));
            assertFalse(SiegeZones.bridge(map,at(p.offset(0,0,-map.bridgeRadius()-1),0)));
        }
    }

    @Test void aShotBelowTheFloorOrAboveTheArchCannotOpenAGateOrDestroyABunker() {
        var map=BattleMap.load("long");
        for(boolean human:new boolean[]{true,false}) {
            var gate=map.spawn(human).offset(7,0,human?34:-34);
            assertNotNull(SiegeZones.gate(map,at(gate,1)));
            assertNull(SiegeZones.gate(map,at(gate,-1)));
            assertNull(SiegeZones.gate(map,at(gate,7)));
            assertFalse(SiegeZones.road(map,gate.x(),gate.z()));
            var fort=map.point(human?"bunker":"enemyBunker");
            assertEquals(human?"bunker":"enemyBunker",SiegeZones.bunker(map,at(fort,5)));
            assertNull(SiegeZones.bunker(map,at(fort,-2)));
            assertNull(SiegeZones.bunker(map,at(fort,7)));
            assertNull(SiegeZones.bunker(map,at(fort,Double.NaN)));
        }
    }

    @Test void obstaclesAboveGroundDoNotMaskAShellCrossingAnExcavatedColumn() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        var p=map.point("eastLookout");
        var path=new Shell(p.x(),p.z()-40,p.x(),p.z(),0,20,p.y()+2.5,p.y());
        assertNotNull(path.terrainHit(20,(x,z)->SiegeZones.surface(map,nav,x,z)));
        nav.changes("craters",List.of(
                new MapPlan.Change(p.x(),p.y()-1,p.z(),MapPlan.Tile.AIR),
                new MapPlan.Change(p.x(),p.y()-2,p.z(),MapPlan.Tile.AIR),
                new MapPlan.Change(p.x(),p.y()+4,p.z(),MapPlan.Tile.STONE_BRICKS)));
        assertEquals(p.y()-2,SiegeZones.surface(map,nav,p.x(),p.z()));
        assertNull(path.terrainHit(20,(x,z)->SiegeZones.surface(map,nav,x,z)));
        nav.changes("craters",List.of());
        assertEquals(p.y(),SiegeZones.surface(map,nav,p.x(),p.z()));

        var bridge=map.point("bridge");
        assertEquals(bridge.y(),SiegeZones.surface(map,nav,bridge.x(),bridge.z()));
        nav.bridge(false);
        assertEquals(bridge.y()-1,SiegeZones.surface(map,nav,bridge.x(),bridge.z()));
        nav.bridge(true);
        assertEquals(bridge.y(),SiegeZones.surface(map,nav,bridge.x(),bridge.z()));
    }
}
