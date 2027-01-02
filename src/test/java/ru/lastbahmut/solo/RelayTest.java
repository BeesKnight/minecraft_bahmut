package ru.lastbahmut.solo;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;

class RelayTest {
    private static Front road(int gap) {
        var map=BattleMap.load("long");
        var front=new Front(true,map);
        for(var f:map.flags())front.addFlag(f.x(),f.z(),Grid.slot(f.x(),f.z(),map)==gap?Front.MOB:Front.HUMAN);
        front.supply();
        return front;
    }

    @Test void lateralReinforcementNeedsTheCrossStreetAndStopsAtAnAmbushBetweenPostAndCasualty() {
        var rear=new Point(500,64,100);
        var c=road(-1);
        var a=new Army();
        assertEquals(new Point(508,64,1218),Relay.select(c,a,600,508,1450,rear,p->true));
        assertEquals(new Point(160,64,1218),Relay.select(c,a,600,508,1450,rear,0,p->true));
        assertEquals(new Point(840,64,1218),Relay.select(c,a,600,508,1450,rear,2,p->true));
        assertEquals(new Point(160,64,1218),Relay.select(road(7),a,600,160,1450,rear,2,p->true));
        a.form(Army.ENEMY,1,345,1250,true);
        assertEquals(new Point(508,64,1218),Relay.select(c,a,600,508,1450,rear,0,p->true));
        assertEquals(new Point(840,64,1218),Relay.select(c,a,600,508,1450,rear,2,p->true));
        assertEquals(rear,Relay.select(c,a,600,508,260,rear,2,p->true));
    }

    @Test void threeOccupiedSitesStillAllowTheNextSafePost() {
        var rear=new Point(500,64,100);
        assertEquals(new Point(508,64,718),Relay.select(road(-1),new Army(),600,508,1450,rear,p->p.z()<1000));
    }

    @Test void aBlockedCrossStreetCannotBeBypassedByAForwardSpawn() {
        var front=road(-1);
        var army=new Army();
        var rear=new Point(500,64,100);
        assertTrue(front.supplyLink(6,7,false));
        assertEquals(new Point(508,64,1218),Relay.select(front,army,600,508,1450,rear,0,p->true));
        assertTrue(front.supplyLink(6,7,true));
        assertEquals(new Point(160,64,1218),Relay.select(front,army,600,508,1450,rear,0,p->true));
    }

    @Test void aPostUsesTheActualFloorAndSkipsAColumnWithoutClearance() {
        var map=BattleMap.load("long");
        var nav=new ru.lastbahmut.simulation.Navigation(map);
        var front=road(-1);
        var rear=new Point(500,64,100);
        var army=new Army();
        var original=Relay.select(front,army,600,508,1450,rear,1,p->true,nav);
        assertNotEquals(rear,original);
        assertEquals(nav.floor(original.x()+.5,original.y(),original.z()+.5),original.y());
        var blocked=new ru.lastbahmut.maps.MapPlan.Change(original.x(),original.y(),original.z(),
                ru.lastbahmut.maps.MapPlan.Tile.STONE_BRICKS);
        var cover=new ru.lastbahmut.maps.MapPlan.Change(original.x(),original.y()+1,original.z(),
                ru.lastbahmut.maps.MapPlan.Tile.STONE_BRICKS);
        var roof=new ru.lastbahmut.maps.MapPlan.Change(original.x(),original.y()+2,original.z(),
                ru.lastbahmut.maps.MapPlan.Tile.STONE_BRICKS);
        nav.changes("post",List.of(blocked,cover,roof));
        var replacement=Relay.select(front,army,600,508,1450,rear,1,p->true,nav);
        assertNotEquals(original,replacement);
        assertNotEquals(rear,replacement);
        assertTrue(nav.fits(replacement.x()+.5,replacement.y(),replacement.z()+.5,.3,2));
    }

    @Test void theTwoWingsUseTheirOwnOperationAfterSavingWithoutSpendingReserveOnPreview() {
        var c=Campaign.start("long",1,7,4107);
        c.roster(List.of("a","b","c","d","e","f","g"));
        c.commanders("a","");
        assertTrue(c.openFront("a",0));
        assertTrue(c.openFront("e",2));
        assertTrue(c.skipPreparation());
        var players=List.of(new Campaign.Player("a",160,750,true),new Campaign.Player("b",508,750,true),
                new Campaign.Player("e",840,750,true));
        for(int i=0;i<1900;i++) {
            if(i%20==0)for(var u:c.units())if(!u.human() && u.z()<1050)c.killed(u.id());
            c.tick(players,List.of());
        }
        c=Campaign.load(c.save());
        int reserve=c.reserve();
        int west=Grid.lane(c.operation("b").target().x(),1000),east=Grid.lane(c.operation("g").target().x(),1000);
        assertEquals(0,west);
        assertEquals(2,east);
        assertEquals(new Point(160,64,718),c.reinforcementPost(508,980,west,p->true));
        assertEquals(new Point(840,64,718),c.reinforcementPost(508,980,east,p->true));
        assertEquals(508,c.reinforcementPost(508,980,west,p->p.x()>300).x());
        assertEquals(reserve,c.reserve());
    }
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
