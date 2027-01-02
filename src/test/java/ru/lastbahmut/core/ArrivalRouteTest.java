package ru.lastbahmut.core;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

final class ArrivalRouteTest {
    @Test void gateOpensAheadOfTheTeamForEveryConvoySize() {
        var nav=new Navigation(BattleMap.load("long"));
        var route=ArrivalRoute.winter(nav).orElseThrow();
        assertEquals(240,route.length(),.001);
        assertTrue(route.capacity()>=76);
        for(int count:new int[]{1,3,5,8,12}) {
            assertTrue(route.fits(count));
            assertEquals(134.5,route.point(route.gateDistance(count)).z(),.001);
            int tick=0;
            while(!route.gateDue(tick,count))tick++;
            assertTrue(tick<=1200);
            assertTrue(route.lead(tick,count)+4.3<route.gateDistance(count));
        }
    }
}
