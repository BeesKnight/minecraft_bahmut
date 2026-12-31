package ru.lastbahmut.solo;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import static org.junit.jupiter.api.Assertions.*;

class RelayTest {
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
