package ru.lastbahmut.transport;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip.Result;
import ru.lastbahmut.transport.PassengerTrip.Stop;

import static org.junit.jupiter.api.Assertions.*;

class PassengerRoadTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final double X=500.5,Z=100.5;

    @Test void splitFrontUsesTheSquadThenThePlanAndNeverReturnsToTheFirstVillageByDefault() {
        var roads=new PassengerRoad(MAP,X,Z,false,false,i->i<6 || i%3==0 && i<=21,i->false);
        var west=new Campaign.Assignment(31,500,110,160,3970,"hold");
        var east=new Campaign.Assignment(29,500,110,840,750,"patrol");
        assertEquals(21,roads.front(west,5));
        assertEquals(5,roads.front(east,21));
        assertEquals(5,roads.front(null,5));
        assertEquals(21,roads.front(null,-1));
        assertTrue(roads.route(roads.stop(21)).ford());
        drive(roads.route(roads.stop(21)),false);
        var secured=new PassengerRoad(MAP,X,Z,true,false,i->true,i->false);
        assertEquals(28,secured.front(null,-1));
        assertEquals(28,secured.front(null,4));
        assertEquals(28,secured.front(new Campaign.Assignment(10,500,4750,500,90,"follow"),4));
    }

    @Test void truceAllowsTheFarmsteadButAnEnemyOrIsolatedSectorStopsTheService() {
        var truce=new PassengerRoad(MAP,X,Z,true,true,i->i<3,i->i<6);
        assertEquals(-1,truce.front(null,4));
        assertNotNull(truce.route(truce.stop(-1)));
        assertEquals(410.5,truce.stop(-1).z());
        assertNull(truce.route(truce.stop(4)));
        var open=new PassengerRoad(MAP,X,Z,true,false,i->i<3 || i>=6,i->i==4);
        assertNotNull(open.route(open.stop(4)));
        drive(open.route(open.stop(4)),true);
        assertNull(open.route(open.stop(5)));
        assertNull(open.route(open.stop(7)));
        assertNull(open.route(new Stop(500.5,750.5)));
        var cutOff=new PassengerRoad(MAP,500.5,3550.5,true,false,i->i<3,i->false);
        assertNull(cutOff.route(new Stop(X,Z)));
    }

    @Test void allThreeInitialApproachesAndTheFarmsteadAreReachableBeforeAndAfterTheSignal() {
        var roads=new PassengerRoad(MAP,X,Z,true,false,i->i<3,i->i<6);
        for(int slot=3;slot<6;slot++)drive(roads.route(roads.stop(slot)),true);
        var truce=new PassengerRoad(MAP,X,Z,true,true,i->i<3,i->false);
        drive(truce.route(truce.stop(-1)),true);
    }

    @Test void oneBearerCanDriveFromTheLastSectorToHospitalWithinTheEvacuationClock() {
        var from=new Stop(X,4695.5);
        var exit=MAP.point("hospital");
        var roads=new PassengerRoad(MAP,from.x(),from.z(),false,false,i->true,i->false);
        var route=roads.route(new Stop(exit.x()+.5,exit.z()-9.5));
        assertTrue(route.ford());
        assertTrue(route.seconds()<480);
        drive(route,false,from);
    }

    @Test void forecastIncludesFordAndBothItinerariesReachTheSameStopAfterReload() {
        var open=new PassengerRoad(MAP,X,Z,true,false,i->true,i->false);
        var closed=new PassengerRoad(MAP,X,Z,false,false,i->true,i->false);
        var end=open.stop(28);
        var direct=open.route(end);
        var detour=closed.route(end);
        assertFalse(direct.ford());
        assertTrue(detour.ford());
        assertTrue(detour.seconds()>direct.seconds()+35);
        drive(direct,true);
        drive(detour,false);
        assertTrue(detour.seconds()<480);
    }

    @Test void routeCutDuringAProtectedTripForcesExitBeforeTheFirstClosedTile() {
        var nav=new Navigation(MAP);
        var open=new PassengerRoad(MAP,X,Z,true,false,i->true,i->false);
        var ride=PassengerTrip.scheduled(MAP,nav,X,Z,open.route(open.stop(28)),"Фронт",List.of(8L),-15);
        assertNotNull(ride);
        Result result=Result.MOVING;
        for(int i=0;i<1000 && result==Result.MOVING;i++) {
            nav.advance();
            result=ride.advance(MAP,nav,true,null,(x,z)->true,(x,z)->z<500);
        }
        assertEquals(Result.THREAT,result);
        assertTrue(ride.z()<500);
        assertTrue(ride.exits(MAP,nav,(x,z)->z<500).stream().allMatch(stop->stop.z()<500));
    }

    private static void drive(PassengerRoad.Route route,boolean intact) {
        drive(route,intact,new Stop(X,Z));
    }
    private static void drive(PassengerRoad.Route route,boolean intact,Stop origin) {
        var nav=new Navigation(MAP);
        nav.bridge(intact);
        var ride=PassengerTrip.scheduled(MAP,nav,origin.x(),origin.z(),route,"До поста",List.of(11L,12L),-142);
        assertNotNull(ride);
        assertEquals(route.seconds(),ride.seconds(),1);
        for(int tick=0;tick<8000;tick++) {
            nav.advance();
            if(tick==800) {
                var json=new Gson();
                ride=json.fromJson(json.toJson(ride),PassengerTrip.class);
                ride.validate(MAP);
                assertEquals(List.of(11L,12L),ride.guards());
            }
            var result=ride.advance(MAP,nav,intact,null);
            if(result==Result.ARRIVED) {
                assertEquals(route.path().getLast().z(),ride.z(),3);
                assertTrue(tick/20<480);
                return;
            }
            assertEquals(Result.MOVING,result,"Недоступная остановка "+ride.x()+" / "+ride.z());
        }
        fail("Рейс не доехал");
    }
}
