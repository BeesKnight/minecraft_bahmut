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

    @Test void winterApproachKeepsTheReturnLaneAndTheFootpathClearOfTheWrecks() {
        for(long seed:new long[]{4110,4111,4112}) {
            var map=BattleMap.load("long",seed);
            var plan=MapPlan.forMap(map);
            var nav=new Navigation(map);
            var gate=SiteAccess.entrances(map,"fort").getFirst();
            int x=gate.x(),z=gate.z();
            // The western line of posts separates the two files of soldiers from the carriage.
            for(int row=z+11;row<=z+231;row++) {
                for(int offset:new int[]{-9,-8,-6,-5,-4,0}) {
                    int col=x+offset;
                    assertEquals(64,nav.floor(col+.5,64,row+.5));
                    assertTrue(nav.fits(col+.5,64,row+.5,.4,offset<=-8?2:4),
                            "Approach obstruction at "+col+","+row);
                }
                assertTrue(nav.fits(x-4.5,64,row+.5,1.2,4));
            }
            assertEquals(MapPlan.Tile.IRON_BLOCK,plan.tileAt(x+16,66,z+146));
            assertEquals(MapPlan.Tile.BRICKS,plan.tileAt(x-23,70,z+89));
            assertEquals(MapPlan.Tile.COAL_BLOCK,plan.tileAt(x-20,63,z+87));
            assertTrue(nav.fits(x-19.5,64,z+87.5,.3,2));
            assertTrue(nav.fits(x+15.5,64,z+146.5,.3,2));
            assertTrue(nav.fits(x+14.44,64,z+146.68,.3,2));
            assertTrue(nav.fits(x+3.35,64,z+3.5,.3,2));
            assertTrue(nav.fits(x-2.35,64,z+3.5,.3,2));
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
