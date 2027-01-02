package ru.lastbahmut.maps;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

class FarmTrailTest {
    @Test void gateAndHamletAreWalkableBeforeSignalAndTheFarmIsBeyondTheLine() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        var plan=MapPlan.forMap(map);
        assertTrue(nav.free(496.5,128.5),"The greeter stands clear of the arch");
        assertTrue(nav.clear(500.5,100.5,500.5,419.5));
        assertTrue(nav.clear(500.5,419.5,450.5,419.5));
        double length=0;
        var path=FarmTrail.WALK;
        for(int i=1;i<path.size();i++) {
            var a=path.get(i-1);
            var b=path.get(i);
            length+=Math.hypot(a.x()-b.x(),a.z()-b.z());
            assertTrue(nav.clear(a.x()+.5,a.z()+.5,b.x()+.5,b.z()+.5),a+" to "+b);
            assertEquals(MapPlan.Tile.AIR,plan.tileAt(b.x(),64,b.z()));
        }
        long beacons=path.stream().filter(p->plan.tileAt(p.x()+12,66,p.z())==MapPlan.Tile.BLUE_WOOL
                && plan.tileAt(p.x()+12,68,p.z())==MapPlan.Tile.LANTERN).count();
        assertTrue(beacons>=2,"The route promises blue lantern posts along the trail, found "+beacons);
        assertTrue(length<300,"Shortcut is longer than walking back to the main road");
        assertEquals(419,path.getFirst().z());
        assertTrue(path.get(2).z()<Grid.depth(map.length()));
        assertTrue(path.get(3).z()>Grid.depth(map.length()));
        var farm=map.point("farm");
        assertEquals(farm.x()+10,path.getLast().x());
        assertEquals(farm.z(),path.getLast().z());
        // The post at 310/606 guards the side of the opening. First clear the threshold.
        assertTrue(nav.clear(310.5,603.5,309.5,603.5));
        assertTrue(nav.clear(309.5,603.5,309.5,606.5));
    }
}
