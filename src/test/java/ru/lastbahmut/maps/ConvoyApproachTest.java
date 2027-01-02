package ru.lastbahmut.maps;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

class ConvoyApproachTest {
    @Test void approachAndDismountsHaveSupportAcrossAllThreeWinterSeeds() {
        for (long seed : new long[]{4110,4111,4112}) {
            var map = BattleMap.load("long",seed);
            var nav = new Navigation(map);
            var approach = ConvoyApproach.winter(nav);
            var gate = SiteAccess.entrances(map,"fort").getFirst();
            assertEquals(241,approach.road().size());
            assertEquals(gate.z()-23+.5,approach.road().getLast().z());
            assertTrue(approach.yard().size()>=76);
            assertEquals(approach.yard().size(),approach.yard().stream().distinct().count());
            for (var point : approach.yard()) {
                assertTrue(Math.abs(point.x()-gate.x()-.5)>=4);
                assertTrue(nav.fits(point.x(),point.y(),point.z(),.35,2));
            }
            for (var point : approach.road()) {
                assertEquals(64,point.y());
                assertTrue(nav.fits(point.x(),point.y(),point.z(),1.2,4));
            }
        }
    }

    @Test void anObstructionAtTheGateStopsTheSceneBeforeBoarding() {
        var map = BattleMap.load("long");
        var nav = new Navigation(map);
        var gate = SiteAccess.entrances(map,"fort").getFirst();
        nav.changes("barrier",java.util.List.of(new MapPlan.Change(gate.x(),gate.y(),gate.z(),MapPlan.Tile.STONE_BRICKS)));
        assertThrows(IllegalStateException.class,()->ConvoyApproach.winter(nav));
    }
}
