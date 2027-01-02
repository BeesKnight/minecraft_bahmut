package ru.lastbahmut.transport;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip.Result;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.WagonRoute.Point;
import ru.lastbahmut.transport.WagonRoute.Segment;

import static org.junit.jupiter.api.Assertions.*;

final class WagonRouteTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final Stop START=new Stop(500.5,585.5), END=new Stop(500.5,695.5);
    private final Navigation nav=new Navigation(MAP);
    private static class Roads implements WagonRoute {
        long version=1;
        public long revision(){return version;}
        public double speed(Stop at,float yaw,long tick,Profile profile){return version==1?.25:.5;}
        public List<Segment> fastest(Stop from,Stop to,long tick,Profile profile) {
            if(version==0)return List.of();
            var point=new Point(to.x(),64,to.z());
            return List.of(new Segment(point,(int)Math.ceil(Math.hypot(to.x()-from.x(),to.z()-from.z())/speed(from,0,tick,profile))));
        }
    }
    private final Roads roads=new Roads();
    private PassengerTrip ride() {
        var graph=new PassengerRoad(MAP,START.x(),START.z(),true,false,k->true,k->false,20,(a,b)->true,roads);
        var route=graph.route(END);
        assertNotNull(route);
        assertEquals(440,route.ticks());
        return PassengerTrip.scheduled(MAP,nav,START.x(),START.z(),route,"Front",List.of(),-1);
    }
    private Result tick(PassengerTrip ride,int tick,boolean clear) {
        nav.advance();
        return ride.advance(MAP,nav,true,null,(x,z)->clear,(x,z)->true,tick,roads);
    }

    @Test void waitingForARecalculationPreservesSeatsAndPositionPastTheBlockedRoadDeadline() {
        var trip = ride();
        var rider = java.util.UUID.randomUUID();
        assertTrue(trip.seats().reserve(rider, null, 0));
        var pending = new Roads() {
            boolean waiting = true;
            @Override public boolean calculating() { return waiting; }
            @Override public List<Segment> fastest(Stop from, Stop to, long tick, Profile profile) {
                return waiting ? List.of() : super.fastest(from, to, tick, profile);
            }
        };
        pending.version = 2;
        for (int tick = 0; tick < 140; tick++) {
            assertEquals(Result.MOVING, trip.advance(MAP,nav,true,null,(x,z)->true,(x,z)->true,tick,pending));
            assertTrue(trip.calculating());
            assertEquals(-1,trip.seconds(tick));
            assertEquals(START.z(),trip.z());
            assertEquals(0,trip.seats().slot(rider));
        }
        var copy = new Gson().fromJson(new Gson().toJson(trip),PassengerTrip.class);
        pending.waiting = false;
        assertEquals(Result.MOVING,copy.advance(MAP,nav,true,null,(x,z)->true,(x,z)->true,140,pending));
        assertEquals(START.z()+.5,copy.z());
        assertFalse(copy.calculating());
        assertEquals(219,copy.remainingTicks(141));
    }

    @Test void incompletePreviewDoesNotSelectAReplacementDestination() {
        var pending = new Roads() {
            boolean waiting = true;
            @Override public boolean calculating() { return waiting; }
            @Override public List<Segment> fastest(Stop from, Stop to, long tick, Profile profile) {
                return waiting ? List.of() : super.fastest(from,to,tick,profile);
            }
        };
        var first = new PassengerRoad(MAP,500.5,100.5,true,false,k->k<3,k->k>=3,0,(a,b)->true,pending);
        assertEquals(-1,first.front(null,4));
        assertTrue(first.calculating());
        assertNull(first.route(first.stop(4)));
        pending.waiting = false;
        var ready = new PassengerRoad(MAP,500.5,100.5,true,false,k->k<3,k->k>=3,0,(a,b)->true,pending);
        assertEquals(4,ready.front(null,4));
        assertFalse(ready.calculating());
        assertNotNull(ready.route(ready.stop(4)));
    }

    @Test void neighbouringFordDoesNotWaitForSearchesAtUnrelatedPosts() {
        var start = new Stop(140.5,2195.5);
        var end = new Stop(140.5,2695.5);
        var network = new Roads() {
            int calls;
            boolean waiting;
            @Override public boolean calculating() { return waiting; }
            @Override public List<Segment> fastest(Stop from, Stop to, long tick, Profile profile) {
                calls++;
                waiting = !to.equals(end);
                if (waiting) return List.of();
                return List.of(new Segment(new Point(end.x(),64,end.z()),603));
            }
        };
        var road = new PassengerRoad(MAP,start.x(),start.z(),true,false,k->true,k->false,0,(a,b)->true,network);
        assertEquals(0,network.calls);
        assertNull(road.route(road.stop(28)));
        assertTrue(road.pending());
        var route = road.route(end);
        assertNotNull(route);
        assertTrue(route.ford());
        assertEquals(603,route.ticks());
        assertFalse(road.pending());
        assertTrue(road.calculating());
        assertSame(route,road.route(end));
        assertEquals(2,network.calls);
    }

    @Test void coachFacesTheFirstTurnBeforeBoardingAndKeepsThatHeadingOnDeparture() {
        var east = new Stop(START.x()+10, START.z());
        var path = List.of(east, END);
        var plan = roads.plan(START, path, 0, (a,b)->true);
        var route = new PassengerRoad.Route(path,120,false,0,plan);
        var trip = PassengerTrip.scheduled(MAP,nav,START.x(),START.z(),route,"Front",List.of(),-1);
        assertNotNull(trip);
        assertEquals(-90,trip.yaw());
        assertEquals(START.x()+1.24,trip.bench().x(),1e-6);
        assertEquals(Result.MOVING,tick(trip,0,true));
        assertEquals(-90,trip.yaw());
    }

    @Test void forecastMatchesActualTicksEvenWhenReloadingPartWay() {
        var ride=ride();
        for(int n=0;n<440;n++) {
            if(n==225) {
                var gson=new Gson();
                ride=gson.fromJson(gson.toJson(ride),PassengerTrip.class);
                ride.validate(MAP);
            }
            assertEquals(440-n,ride.remainingTicks(n));
            assertEquals(n==439?Result.ARRIVED:Result.MOVING,tick(ride,n,true));
        }
        assertEquals(END.z(),ride.z(),1e-6);
    }

    @Test void roadWorkChangesRemainingTimeOnlyFromTheCurrentPositionAndWaitingIsNotProgress() {
        var ride=ride();
        for(int i=0;i<100;i++)assertEquals(Result.MOVING,tick(ride,i,true));
        assertEquals(340,ride.remainingTicks(100));
        double held=ride.z();
        roads.version=0;
        for(int i=100;i<110;i++)assertEquals(Result.MOVING,tick(ride,i,true));
        assertEquals(held,ride.z());
        roads.version=2;
        for(int i=110;i<115;i++)assertEquals(Result.MOVING,tick(ride,i,false));
        assertEquals(170,ride.remainingTicks(115));
        assertEquals(held,ride.z());
        for(int i=115;i<285;i++)assertEquals(i==284?Result.ARRIVED:Result.MOVING,tick(ride,i,true));
    }

    @Test void blockedTailOrHarnessCannotMoveTheCoachOrConsumeJourneyTime() {
        var trip = ride();
        for (int tick = 0; tick < 10; tick++) {
            double before = trip.z();
            double obstruction = before + .25 + (tick % 2 == 0 ? -1.9 : 4.3);
            assertEquals(Result.MOVING, trip.advance(MAP,nav,true,null,
                    (x,z) -> Math.abs(z-obstruction) > .01, (x,z) -> true,tick,roads));
            assertEquals(before,trip.z());
            assertEquals(440,trip.remainingTicks(tick));
        }
    }

    @Test void alternateRoadCannotCrossHostileLineOrAcceleratePastVehicleLimit() {
        assertNull(roads.plan(START,List.of(END),200,(a,b)->false));
        var ride=ride();
        var invalid=new WagonRoute.Plan(3,List.of(new Segment(new Point(END.x(),64,END.z()),1)),1,110);
        assertFalse(ride.reroute(invalid));
        assertEquals(START.z(),ride.z());
    }

    @Test void longerFastLaneWinsUntilTheSnowyCentralRoadIsPaved() {
        var network=new Roads() {
            @Override public List<Segment> fastest(Stop from,Stop to,long tick,Profile profile) {
                double speed=version==1 && from.x()==500.5 && to.x()==500.5?.2:profile.speed();
                double length=Math.hypot(to.x()-from.x(),to.z()-from.z());
                return List.of(new Segment(new Point(to.x(),64,to.z()),(int)Math.ceil(length/speed)));
            }
        };
        var goal=new Stop(500.5,1195.5);
        var snow=new PassengerRoad(MAP,500.5,250.5,true,false,k->true,k->false,20,(a,b)->true,network).route(goal);
        assertTrue(snow.path().stream().anyMatch(stop->stop.x()!=500.5));
        assertTrue(snow.ticks()<945/.2);
        network.version=2;
        var paved=new PassengerRoad(MAP,500.5,250.5,true,false,k->true,k->false,20,(a,b)->true,network).route(goal);
        assertEquals(945,paved.metres());
        assertTrue(paved.ticks()<snow.ticks());
        assertTrue(paved.path().stream().allMatch(stop->stop.x()==500.5));
    }

    @Test void driverUsesTheSameSpeedLimitAndTheOnlyRemainingTravellerKeepsTheirSeat() {
        var ride=ride();
        var rider=java.util.UUID.randomUUID();
        var seats=ride.seats();
        seats.reserve(rider,null,0);
        assertTrue(seats.control(rider,1,PassengerSeats.Control.TAKE,1,true,true));
        assertTrue(seats.control(rider,2,PassengerSeats.Control.TROT,2,true,true));
        assertEquals(Result.MOVING,tick(ride,3,true));
        assertEquals(START.z()+.25,ride.z(),1e-6);
        seats.absent(rider);
        assertFalse(seats.manual());
        assertTrue(seats.contains(rider));
        assertEquals(Result.MOVING,tick(ride,4,true));
        assertEquals(START.z()+.50,ride.z(),1e-6);
    }
}
