package ru.lastbahmut.campaign;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

class MusterTest {
    @Test void allSixteenReturnAfterReloadAndOnlySurvivorsAreCreditedOnce() {
        for(String profile:List.of("blitz","normal","long")) {
            var c=Campaign.start(profile,1,6,1);
            int before=c.reserve(),kits=c.kits();
            var rear=BattleMap.load(profile).spawn(true);
            var online=List.of(new Campaign.Player("a",rear.x(),rear.z()+100,true));
            c.recruit("a",16);
            long id=c.squads("a").getFirst();
            c.command("a",""+id,"form_COLUMN",0,0);
            for(int i=0;i<800;i++)c.tick(online,List.of());
            assertTrue(c.demobilize("a",id).contains("распустится"));
            assertTrue(c.demobilize("a",id).contains("прибыли"));
            c.order("a",0,"follow",0,0);
            c.command("a","0","hold",rear.x(),rear.z());
            c=Campaign.load(c.save());
            assertTrue(c.commands("a").get(id).demobilizing());
            c.killed(c.units().stream().filter(u->u.squad()==id).findFirst().orElseThrow().id());
            for(int i=0;i<2500 && !c.squads("a").isEmpty();i++)c.tick(online,List.of());
            assertTrue(c.squads("a").isEmpty(),()->profile);
            assertEquals(before-1,c.reserve());
            assertEquals(kits-1,c.kits());
            c.demobilize("a",id);
            assertEquals(before-1,Campaign.load(c.save()).reserve());
        }
    }

    @Test void aSingleStragglerHoldsTheReturnAndADirectOrderCancelsIt() {
        var c=Campaign.start("long",1,1,1);
        c.solo("a");
        long id=c.solo().escort();
        int before=c.reserve();
        assertEquals(id,c.recruitment("a").escort());
        assertEquals("Отряды 1/3",c.recruitment("a").summary());
        var online=List.of(new Campaign.Player("a",476,120,true));
        var stationed=c.units().stream().filter(u->u.squad()==id)
                .map(u->new Campaign.Presence(u.id(),476,u.id()%6==0?123.1:120,20)).toList();
        c.tick(online,stationed);
        c.demobilize("a",id);
        for(int i=0;i<30;i++)c.tick(online,stationed);
        assertTrue(c.demobilize("a",id).contains("5/6"));
        c.order("a",id,"follow",0,0);
        assertFalse(c.commands("a").get(id).demobilizing());
        var arrived=stationed.stream().map(u->new Campaign.Presence(u.id(),476,123,20)).toList();
        for(int i=0;i<30;i++)c.tick(online,arrived);
        assertEquals(before,c.reserve());
        c.demobilize("a",id);
        assertEquals(before+6,c.reserve());
        assertEquals(0,c.recruitment("a").escort());
    }
}
