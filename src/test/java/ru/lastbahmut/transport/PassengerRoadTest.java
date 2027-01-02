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

    @Test void boardingAnEscortAtTheVillageUsesItsOperationInsteadOfTheCurrentStop() {
        var escort=new Campaign.Assignment(31,498,699,500,696,"follow");
        var roads=new PassengerRoad(MAP,X,695.5,false,false,i->i<6 || i%3==0 && i<=21,i->false);
        assertEquals(21,roads.front(escort,21));
        assertEquals(5,roads.front(escort,5));
        assertEquals(21,roads.front(escort,-1));
        var secured=new PassengerRoad(MAP,X,695.5,true,false,i->true,i->false);
        assertEquals(27,secured.front(escort,3));
        assertEquals(29,secured.front(escort,5));
    }

    @Test void aPatrolBetweenSafePostsCutsTheExpressOrMakesItTakeAnotherOwnedLane() {
        var hostile=new Campaign.Unit(8,false,"archer",4,X+47,995,10,X,995);
        var clear=PassengerRoad.avoid(List.of(hostile));
        var roads=new PassengerRoad(MAP,X,Z,true,false,i->i<3 || i%3==1,i->false,0,clear);
        assertEquals(4,roads.front(null,13));
        assertNull(roads.route(roads.stop(7)));
        drive(roads.route(roads.stop(4)),true);
        var bypass=new PassengerRoad(MAP,X,Z,true,false,i->i<15,i->false,0,clear);
        assertEquals(13,bypass.front(null,13));
        var route=bypass.route(bypass.stop(13));
        assertTrue(route.metres()>2600);
        drive(route,true);
        var friendly=new Campaign.Unit(2,true,"archer",4,X,995,10,X,995);
        var direct=new PassengerRoad(MAP,X,Z,true,false,i->i<15,i->false,0,PassengerRoad.avoid(List.of(friendly)));
        assertEquals(2095,direct.route(direct.stop(13)).metres());
    }

    @Test void nearBankUsesTheActualRiverInsteadOfTheEarlierSectorBoundary() {
        var origin=new Stop(X,2510.5);
        var roads=new PassengerRoad(MAP,origin.x(),origin.z(),false,false,i->true,i->false);
        var north=roads.route(roads.stop(13));
        var south=roads.route(roads.stop(16));
        assertFalse(north.ford());
        assertTrue(south.ford());
        assertTrue(south.seconds()>55);
        assertTrue(south.path().contains(new Stop(140.5,2450.5)));
        assertTrue(south.path().contains(new Stop(140.5,2650.5)));
        assertEquals(north.seconds(),drive(north,false,origin),2);
        assertEquals(south.seconds(),drive(south,false,origin),2);
        var blocked=new PassengerRoad(MAP,origin.x(),origin.z(),false,false,i->i!=16,i->false);
        assertNull(blocked.route(blocked.stop(13)));
        var lostFord=new PassengerRoad(MAP,origin.x(),origin.z(),false,false,i->i!=12,i->false);
        assertNull(lostFord.route(lostFord.stop(16)));
    }

    @Test void theWesternLaneDoesNotDoubleBackToTheBrokenBridgeAfterUsingTheFord() {
        var roads=new PassengerRoad(MAP,X,Z,false,false,i->true,i->false);
        var west=roads.route(roads.stop(27));
        assertTrue(west.ford());
        assertEquals(4955,west.metres());
        drive(west,false);
    }

    @Test void aSafeJunctionDoesNotGuaranteeASafePlatformFiftyFiveMetresBeforeIt() {
        var enemy=new Campaign.Unit(2,false,"archer",4,X,680,10,X,680);
        var roads=new PassengerRoad(MAP,X,Z,true,false,i->i<5,i->false,0,PassengerRoad.avoid(List.of(enemy)));
        assertNotNull(roads.route(new Stop(X,750.5)));
        assertNull(roads.route(roads.stop(4)));
        assertEquals(3,roads.front(null,4));
        drive(roads.route(roads.stop(3)),true);
    }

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

    @Test void aLostOperationLaneFallsBackToTheNearestConnectedPostRatherThanTheOtherEndOfTheFront() {
        var roads=new PassengerRoad(MAP,X,Z,false,false,i->i<5 || i%3==0 && i<=21,i->false);
        var east=new Campaign.Assignment(29,500,110,840,750,"patrol");
        assertEquals(4,roads.front(east,5));
        assertEquals(4,roads.front(east,-1));
        assertEquals(4,roads.front(null,5));
        drive(roads.route(roads.stop(4)),false);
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

    @Test void theCityAmbulanceUsesTheCourtyardsUntilSomeoneRaisesTheSideGate() {
        for(double origin:new double[]{3001.5,3499.5}) {
            var roads=new PassengerRoad(MAP,X,origin,true,false,i->true,i->false);
            var closed=roads.hospitalRoute(false);
            var open=roads.hospitalRoute(true);
            assertEquals(34,closed.metres()-open.metres());
            assertTrue(closed.seconds()>open.seconds());
            assertEquals(413.5,closed.path().getLast().x());
            assertEquals(447.5,open.path().getLast().x());
            for(boolean raised:new boolean[]{false,true}) {
                var nav=new Navigation(MAP);
                nav.cityGate(raised);
                var route=roads.hospitalRoute(raised);
                var ride=PassengerTrip.scheduled(MAP,nav,X,origin,route,"Госпиталь",List.of(),-191);
                assertNotNull(ride);
                Result result=Result.MOVING;
                for(int tick=0;tick<800 && result==Result.MOVING;tick++) {
                    nav.advance();
                    result=ride.advance(MAP,nav,true,null);
                    assertTrue(nav.free(ride.x(),ride.z()));
                }
                assertEquals(Result.ARRIVED,result,"Отказ у "+ride.x()+" / "+ride.z());
                assertEquals(route.path().getLast().x(),ride.x(),2);
            }
        }
        var cut=new PassengerRoad(MAP,X,3650,true,false,i->i>=21,i->false);
        assertNull(cut.hospitalRoute(false));
        assertNull(cut.hospitalRoute(true));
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
        assertTrue(ride.bench().z()<500);
        assertTrue(ride.bench().z()+PassengerTrip.SPEED>=500);
        var stops=ride.exits(MAP,nav,(x,z)->true,(x,z)->z<500 && x<=ride.x());
        assertEquals(2,stops.size());
        assertTrue(stops.stream().allMatch(stop->stop.z()<500 && stop.x()<=ride.x()));
    }

    @Test void aSurroundedWagonLosesItsProtectionWithoutSkippingTheCordon() {
        var nav=new Navigation(MAP);
        var ride=PassengerTrip.board(new PassengerTrip.Vehicle(88,"Попутка","",X,64,Z,X,695.5,0,1,.6),List.of(4L),-15);
        var live=new PassengerTrip.Vehicle(88,"Попутка","",X,64,Z+.6,X,695.5,0,1,.6);
        assertEquals(Result.THREAT,ride.advance(MAP,nav,true,live,(x,z)->true,(x,z)->z>Z));
        assertEquals(Result.THREAT,ride.advance(MAP,nav,true,live,(x,z)->true,(x,z)->false));
        var stops=ride.exits(MAP,nav,(x,z)->true,(x,z)->false);
        assertEquals(List.of(new Stop(X,Z)),stops);
    }

    private static void drive(PassengerRoad.Route route,boolean intact) {
        drive(route,intact,new Stop(X,Z));
    }
    private static int drive(PassengerRoad.Route route,boolean intact,Stop origin) {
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
                return Math.ceilDiv(tick+1,20);
            }
            assertEquals(Result.MOVING,result,"Недоступная остановка "+ride.x()+" / "+ride.z());
        }
        return fail("Рейс не доехал");
    }
}
