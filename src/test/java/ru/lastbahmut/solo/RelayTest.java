package ru.lastbahmut.solo;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;

class RelayTest {
    @Test void aBesiegedPostOrBrokenSupplyLineFallsBackToTheNextConnectedFlag() {
        var front=new Front(true,400);
        for(int i=0;i<9;i++)front.addFlag(80+160*(i%3),100+200*(i/3),i%3==1?Front.HUMAN:Front.NEUTRAL);
        front.supply();
        var army=new Army();
        var rear=new Point(240,64,40);
        var fallback=new Point(240,64,268);
        assertEquals(new Point(240,64,468),Relay.select(front,army,600,240,575,rear,p->true));
        assertEquals(fallback,Relay.select(front,army,600,240,575,rear,p->p.z()<400));
        front.bridge(false);
        assertFalse(front.flag(7).supplied());
        assertEquals(fallback,Relay.select(front,army,600,240,575,rear,p->true));
        front.bridge(true);
        assertTrue(front.flag(7).supplied());
        army.form(Army.ENEMY,1,242,500,true);
        assertEquals(fallback,Relay.select(front,army,600,240,575,rear,p->true));
        army.form(Army.ENEMY,1,242,300,true);
        assertEquals(rear,Relay.select(front,army,600,240,575,rear,p->true));
    }

    @Test void cooperativePostWaitsForDeploymentAndNeedsAFreeSpotAndOnePaidReplacement() {
        var c=Campaign.start("long",1,2,4107);
        c.roster(List.of("a","b"));
        assertNull(c.solo());
        var rear=c.reinforcementPoint();
        assertEquals(rear,c.reinforcementPost(160,970,p->true));
        assertTrue(c.skipPreparation());
        var players=List.of(new Campaign.Player("a",160,750,true),new Campaign.Player("b",160,750,true));
        for(int i=0;i<1900;i++) {
            if(i%20==0)for(var u:c.units())if(!u.human() && Math.hypot(u.x()-160,u.z()-750)<270)c.killed(u.id());
            c.tick(players,List.of());
            if(i==1300)assertTrue(c.reinforcementPost(160,970,p->true).z()<500);
        }
        c=Campaign.load(c.save());
        int reserve=c.reserve();
        assertTrue(c.respawn());
        var forward=c.reinforcementPost(160,970,p->true);
        assertEquals(718,forward.z());
        assertEquals(reserve-1,c.reserve());
        assertEquals(rear,c.reinforcementPost(160,970,p->false));
        assertEquals(rear,c.reinforcementPost(160,150,p->true));
        while(c.reserve()>1)assertTrue(c.respawn());
        assertTrue(c.respawn());
        assertFalse(c.respawn());
        assertEquals(0,c.reserve());
    }
}
