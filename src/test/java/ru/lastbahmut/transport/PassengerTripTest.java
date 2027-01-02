package ru.lastbahmut.transport;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip.*;
import static org.junit.jupiter.api.Assertions.*;

class PassengerTripTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final Gson JSON=new Gson();

    @Test void physicalObstacleAtTheFrontBenchStopsTheRideBeforeItsCentreTouchesTheWall() {
        var nav=new Navigation(MAP);
        var trip=PassengerTrip.board(new Vehicle(19,"Обоз","",500.5,64,701,500,820,0,20,.6),List.of(),-54);
        var next=new Vehicle(19,"Обоз","",500.5,64,701.6,500,820,0,20,.6);
        assertTrue(trip.bench().z()<702.5);
        assertEquals(Result.BLOCKED,trip.advance(MAP,nav,true,next,(x,z)->z<702.5));
        assertEquals(701,trip.z());
        assertTrue(trip.bench().z()<702.5);
    }

    @Test void aDelayedSectionOfRoadDoesNotEjectThePartyOrSkipAnObstacle() {
        var nav=new Navigation(MAP);
        var r=PassengerTrip.express(MAP,nav,500.5,585.5,new Stop(500.5,695.5),"Рейс",List.of(),-45);
        assertNotNull(r);
        double start=r.z();
        for(int i=0;i<30;i++)assertEquals(Result.MOVING,r.advance(MAP,nav,true,null,(x,z)->false));
        assertEquals(start,r.z());
        assertEquals(Result.MOVING,r.advance(MAP,nav,true,null,(x,z)->true));
        assertTrue(r.z()>start);
        for(int i=0;i<60;i++)assertEquals(Result.MOVING,r.advance(MAP,nav,true,null,(x,z)->false));
        assertEquals(Result.BLOCKED,r.advance(MAP,nav,true,null,(x,z)->false));
    }

    private Stop run(Stop from,Stop dest,boolean bridge) {
        var nav=new Navigation(MAP);
        nav.bridge(bridge);
        var r=PassengerTrip.express(MAP,nav,from.x(),from.z(),dest,"Рейс",List.of(1L,2L,3L),-445L);
        assertNotNull(r,"Отказ посадки "+from+" — "+dest);
        for(int tick=0;tick<8200;tick++) {
            nav.advance();
            if(tick==150) {
                r=JSON.fromJson(JSON.toJson(r),PassengerTrip.class);
                r.validate(MAP);
            }
            double x=r.x(),z=r.z();
            var step=r.advance(MAP,nav,bridge,null);
            assertTrue(Math.hypot(x-r.x(),z-r.z())<1.01,"Рывок");
            if(step==Result.ARRIVED) {
                assertTrue(Math.hypot(r.x()-dest.x(),r.z()-dest.z())<8);
                var exits=r.exits(MAP,nav,(a,b)->true);
                assertEquals(4,exits.size());
                return exits.getFirst();
            }
            if(step!=Result.MOVING)fail(step+" на "+r.x()+"/"+r.z()+" к "+dest);
        }
        throw new AssertionError("Таймаут "+r.x()+"/"+r.z()+" к "+dest);
    }

    @Test void allFirstOrdersAndVillageReturnToTheFort() {
        var home=PassengerTrip.destination(MAP,0,0,false,true);
        var v=MAP.point("village");
        var village=PassengerTrip.destination(MAP,v.x(),v.z(),false,false);
        var spawn=new Stop(500.5,100.5);
        var villageStop=run(spawn,village,true);
        run(villageStop,home,true);
        for(int flag:new int[]{160,508,840}) {
            var target=PassengerTrip.destination(MAP,flag,750,true,false);
            var arrival=run(spawn,target,true);
            run(arrival,home,true);
            run(villageStop,target,true);
        }
    }

    @Test void entireFrontCrossingBothWays() {
        var home=PassengerTrip.destination(MAP,0,0,false,true);
        var south=PassengerTrip.destination(MAP,160,4750,true,false);
        for(boolean intact:new boolean[]{false,true}) {
            var stop=run(home,south,intact);
            run(stop,home,intact);
        }
    }

    @Test void escortCannotCaptureOrFightFromTheCart() {
        var c=ru.lastbahmut.campaign.Campaign.start("long",1,1,4107);
        String id="commander";
        c.solo(id);
        var guards=c.passengerEscort(id);
        assertEquals(6,guards.size());
        assertTrue(c.passengerEscort("stranger").isEmpty());
        assertTrue(c.openFront(id,1));
        var roster=new java.util.HashSet<>(guards);
        c.passengerRoster(roster);
        var online=List.of(new ru.lastbahmut.campaign.Campaign.Player(id,508,750,false));
        for(int tick=0;tick<200;tick++) {
            c.tick(online,guards.stream().map(g->c.seated(g,508,750,-1)).toList());
        }
        assertEquals(0,c.captureNear(508,750).progress());
        var copy=ru.lastbahmut.campaign.Campaign.load(c.save());
        assertEquals(guards,copy.passengerEscort(id));
        for(long g:guards)assertEquals(20,copy.seated(g,500,700,-1).health());
    }

    @Test void liveCargoCanContinueWhenPassengerLeavesAndCannotTakeThemThroughABlock() {
        var nav=new Navigation(MAP);
        var v=new Vehicle(234,"Обоз","",500.5,64,701,500,820,0,20,.3);
        var r=PassengerTrip.board(v,List.of(1L,2L,3L),-54);
        var next=new Vehicle(234,"Обоз","",500.5,64,701.3,500,820,0,20,.3);
        assertEquals(Result.MOVING,r.advance(MAP,nav,true,next));
        assertEquals(701.3,r.z());
        var blocked=new Vehicle(234,"Обоз","",500.5,64,701.6,500,820,0,20,.3);
        assertEquals(Result.BLOCKED,r.advance(MAP,nav,true,blocked,(x,z)->z<701.5));
        assertEquals(701.3,r.z());
        assertTrue(r.exits(MAP,nav,(x,z)->false).isEmpty());
        var wide=r.exits(MAP,nav,(x,z)->z>=710);
        assertEquals(4,wide.size());
        assertTrue(wide.stream().allMatch(stop->stop.z()>=710));
        r.leave();
        assertEquals(Result.EXIT,r.advance(MAP,nav,true,blocked));
        assertEquals(20,blocked.boxes());
    }

    @Test void freightSeatKeepsTheDeckHeightAcrossReloadAndRejectsADifferentLevel() {
        var nav = new Navigation(MAP);
        var origin = new Vehicle(234,"Обоз","",500.5,65,701,500,820,0,20,.3);
        var ride = PassengerTrip.board(origin,List.of(),-54);
        var rider = java.util.UUID.randomUUID();
        assertTrue(ride.seats().reserve(rider,null,0));
        var gson = new com.google.gson.Gson();
        var copy = gson.fromJson(gson.toJson(ride),PassengerTrip.class);
        copy.validate(MAP);
        assertEquals(65,copy.y());
        assertEquals(65,copy.safeY());
        var next = new Vehicle(234,"Обоз","",500.5,64,701.3,500,820,0,20,.3);
        assertEquals(Result.MOVING,copy.advance(MAP,nav,true,next));
        assertEquals(64,copy.y());
        assertEquals(64,copy.safeY());
        var otherDeck = new Vehicle(234,"Обоз","",500.5,70,701.6,500,820,0,20,.3);
        assertEquals(Result.MISSING,copy.advance(MAP,nav,true,otherDeck));
        assertEquals(701.3,copy.z());
        assertEquals(64,copy.y());
    }

    @Test void noUnauthorisedJumpToANewWagon() {
        var nav=new Navigation(MAP);
        var v=new Vehicle(-8,"Строители","",500.5,64,701,500,820,0,12,.49);
        var r=PassengerTrip.board(v,List.of(),-54);
        var next=new Vehicle(-9,"Строители","",500.5,64,701,500,820,0,12,.49);
        assertEquals(Result.MISSING,r.advance(MAP,nav,true,next));
        r.leave();
        assertEquals(Result.EXIT,r.advance(MAP,nav,true,v));
        assertEquals(12,v.boxes());
    }

    @Test void bridgeLossReturnsToSafeLand() {
        var nav=new Navigation(MAP);
        var r=PassengerTrip.express(MAP,nav,500.5,2500.5,new Stop(500.5,2700.5),"Рейс",List.of(1L),-21);
        assertNotNull(r);
        for(int i=0;i<100 && !PassengerTrip.crossing(MAP,r.x(),r.z());i++) {
            nav.advance();
            assertEquals(Result.MOVING,r.advance(MAP,nav,true,null));
        }
        assertTrue(PassengerTrip.crossing(MAP,r.x(),r.z()));
        r.leave();
        assertEquals(Result.BRIDGE,r.advance(MAP,nav,false,null));
        var exits=r.exits(MAP,nav,(x,z)->x<500);
        assertEquals(2,exits.size());
        for(var e:exits)assertFalse(PassengerTrip.crossing(MAP,e.x(),e.z()));
    }
}
