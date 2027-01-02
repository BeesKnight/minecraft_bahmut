package ru.lastbahmut.maps;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.CityCourtyard.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class CityCourtyardTest {
    private static final BattleMap MAP=BattleMap.load("long");

    @Test void theGateOnlyOpensFromTheMarkedInsidePadOnceTheGrilleIsClear() {
        var gate=new Gate();
        var plan=MapPlan.forMap(MAP);
        var nav=new Navigation(MAP);
        assertEquals(YELLOW_CONCRETE,plan.tileAt(PAD.x(),63,PAD.z()));
        for(int z=GATE.z()-RADIUS;z<=GATE.z()+RADIUS;z++)for(int y=64;y<64+HEIGHT;y++) {
            assertEquals(IRON_GRILLE_Z,plan.tileAt(GATE.x(),y,z));
            assertEquals(PAD.z()>>4,z>>4);
            assertEquals(PAD.x()>>4,GATE.x()>>4);
        }
        assertFalse(nav.free(469.5,3164.5));
        assertFalse(gate.step(470.5,64,3164.5,true,()->fail("outside the hospital")));
        assertFalse(gate.step(466.5,65,3164.5,true,()->fail("off the pad")));
        assertFalse(gate.step(466.5,64,3164.5,false,()->fail("paused or inactive")));
        assertFalse(gate.step(466.5,64,3164.5,true,()->false));
        assertFalse(gate.open());
        assertTrue(gate.step(466.5,64,3164.5,true,()->true));
        nav.cityGate(gate.open());
        assertTrue(nav.cartFits(469.5,3164.5));
        assertTrue(nav.clear(500.5,3164.5,447.5,3164.5));
        var json=new Gson();
        var restored=json.fromJson(json.toJson(gate),Gate.class);
        assertFalse(restored.step(466.5,64,3164.5,true,()->fail("duplicate activation")));
        var next=new Navigation(MAP);
        assertFalse(next.free(469.5,3164.5),"One save opened the common map template");
        next.cityGate(restored.open());
        assertTrue(next.cartFits(469.5,3164.5));
        next.cityGate(false);
        assertFalse(next.free(469.5,3164.5));
    }

    @Test void bothCrossStreetsReachTheHospitalAndLatchOnFootBeforeTheGateOpens() {
        var nav=new Navigation(MAP);
        for(int row:new int[]{NORTH,SOUTH}) {
            assertTrue(nav.clear(500.5,row+.5,WEST+.5,row+.5));
            assertTrue(nav.clear(WEST+.5,row+.5,WEST+.5,GATE.z()+.5));
        }
        assertTrue(nav.clear(WEST+.5,GATE.z()+.5,PAD.x()+.5,PAD.z()+.5));
        assertFalse(nav.clear(500.5,GATE.z()+.5,PAD.x()+.5,PAD.z()+.5));
        var ward=MAP.point("cityHospital");
        assertTrue(nav.clear(ward.x()+.5,GATE.z()+.5,ward.x()+.5,ward.z()+.5));
    }
}
