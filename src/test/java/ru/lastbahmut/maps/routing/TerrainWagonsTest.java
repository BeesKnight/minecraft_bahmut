package ru.lastbahmut.maps.routing;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.simulation.March;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.WagonRoute;
import static org.junit.jupiter.api.Assertions.*;

class TerrainWagonsTest {
    private final BattleMap map = BattleMap.load("long");
    private final Navigation nav = new Navigation(map);
    private final TerrainWagons roads = TerrainWagons.provider(nav);

    @Test void fixedWeatherAppliesToSightAndWagonSpeedAndInvalidatesOnlyOnChange() {
        var march=new March(map);
        var provider=TerrainWagons.provider(march.navigation());
        var start=new Stop(500.5,3640.5);
        var profile=WagonRoute.COACH;
        march.weather(0,Winter.Mode.CLEAR);
        long clear=provider.revision();
        double pace=provider.speed(start,0,0,profile);
        assertTrue(pace>0);
        assertEquals(96,march.sight(96));
        march.weather(0,Winter.Mode.BLIZZARD);
        long storm=provider.revision();
        assertNotEquals(clear,storm);
        assertEquals(12,march.sight(96));
        assertEquals(pace/2,provider.speed(start,0,0,profile),1e-8);
        march.weather(1,Winter.Mode.BLIZZARD);
        assertEquals(storm,provider.revision());
        march.weather(0);
        assertEquals(pace,provider.speed(start,0,0,profile),1e-8);
        var other=new March(BattleMap.load("blitz"));
        other.weather(0,Winter.Mode.BLIZZARD);
        assertEquals(96,other.sight(96));
    }

    @Test void hospitalApproach() {
        var start = new Stop(500.5,100.5);
        var road = new Stop(500.5,182.5);
        var end = new Stop(462.5,182.5);
        WagonRoute.Plan plan = null;
        for (int i=0;i<64 && plan==null;i++) {
            nav.advance();
            plan = roads.plan(start,List.of(road,end),0,(a,b)->true);
        }
        assertNotNull(plan, "Medical approach failed with "+roads.status());
        assertEquals(end,plan.path().getLast());
    }

    private WagonRoute.Plan poll(Stop from,Stop... via) {
        for (int i=0;i<64;i++) {
            nav.advance();
            var plan=roads.plan(from,List.of(via),0,(a,b)->true);
            if (!roads.calculating()) return plan;
        }
        throw new AssertionError("Search still pending");
    }

    @Test void coachCannotSwingItsNoseThroughABlockAtAMandatoryCorner() {
        var start=new Stop(500.5,170.5);
        var pivot=new Stop(500.5,182.5);
        var end=new Stop(488.5,182.5);
        assertNotNull(poll(start,pivot,end));
        // South to west. Both straight legs miss the block. The nose at 45 degrees does not.
        nav.changes("corner",List.of(new MapPlan.Change(496,64,186,MapPlan.Tile.STONE_BRICKS)));
        assertNotNull(poll(start,pivot));
        assertNotNull(poll(pivot,end));
        assertNull(poll(start,pivot,end));
        assertEquals(Routing.Status.NO_PATH,roads.status());
        nav.changes("corner",List.of());
        assertNotNull(poll(start,pivot,end));
    }

    @Test void cachedClearanceDependsOnFrontAndRearEvenWhenLengthMatches() {
        var standard=WagonRoute.COACH;
        var reversed=new WagonRoute.Profile(standard.width(),standard.rear(),standard.front(),
                standard.height(),standard.maxGrade(),standard.speed());
        var start=new Stop(500.5,220.5);
        var end=new Stop(500.5,230.5);
        nav.changes("post",List.of(new MapPlan.Change(500,64,235,MapPlan.Tile.STONE_BRICKS)));
        for (int i=0;i<64;i++) {
            nav.advance();
            if (!roads.fastest(start,end,0,reversed).isEmpty()) break;
        }
        assertEquals(Routing.Status.READY,roads.status());
        assertTrue(roads.fastest(start,end,0,standard).isEmpty());
        assertEquals(Routing.Status.NO_PATH,roads.status());
    }

    @Test void opposingStraightCoachSweepsFitSideBySideAtTheGate() {
        var gate=SiteAccess.entrances(map,"fort").getFirst();
        double centre=gate.x()+.5,offset=1.5;
        var profile=WagonRoute.COACH;
        assertTrue(2*offset>profile.width());
        for (int i=-6;i<=6;i++) {
            var south=new Stop(centre-offset,gate.z()+.5+i);
            var north=new Stop(centre+offset,gate.z()+.5-i);
            assertTrue(roads.speed(south,0,0,profile)>0,south.toString());
            assertTrue(roads.speed(north,180,0,profile)>0,north.toString());
        }
    }

    @Test void batteryDepartureRequiresRoomForTheRearOfTheCoach() {
        var gun = new Blueprint(Blueprint.Kind.GUN,406,282,0,1).at(map);
        nav.works(List.of(gun));
        var blocked = new Stop(410.5,282.5);
        var start = new Stop(412.5,282.5);
        var road = new Stop(500.5,start.z());
        var profile = WagonRoute.COACH;
        assertEquals(0,roads.speed(blocked,-90,0,profile));
        assertTrue(roads.fastest(blocked,road,0,profile).isEmpty());
        assertEquals(Routing.Status.NO_PATH,roads.status());
        assertTrue(roads.speed(start,-90,0,profile)>0);
        // The northern bay also leaves a passenger on the right bench within six blocks of the gun.
        for (var bay : List.of(start,new Stop(409.5,276.5))) {
            var junction = new Stop(500.5,bay.z());
            for (var end : List.of(new Stop(500.5,410.5),new Stop(500.5,109.5))) {
                WagonRoute.Plan plan = null;
                for (int i=0;i<64 && plan==null;i++) {
                    nav.advance();
                    plan = roads.plan(bay,List.of(junction,end),0,(a,b)->true);
                }
                assertNotNull(plan, "Departure from "+bay+" to "+end+" failed with "+roads.status());
                assertEquals(end,plan.path().getLast());
            }
        }
    }

    @Test void adjacentWestPostsAreReachableWithEverySectorSupplied() {
        var start=new Stop(140.5,2195.5);
        var end=new Stop(140.5,2695.5);
        nav.bridge(true);
        PassengerRoad.Route route=null;
        for(int i=0;i<64 && route==null;i++) {
            nav.advance();
            var board=new PassengerRoad(map,start.x(),start.z(),true,false,
                    slot->true,slot->false,0,(a,b)->true,roads);
            route=board.route(end);
        }
        assertNotNull(route,"A neighbouring stop must not wait for the full front");
        assertEquals(603,route.ticks());
        var trip=PassengerTrip.scheduled(map,nav,start.x(),start.z(),route,"west",List.of(),-1);
        assertNotNull(trip);
        for(int tick=0;tick<route.ticks();tick++) {
            nav.advance();
            assertEquals(tick+1==route.ticks()?PassengerTrip.Result.ARRIVED:PassengerTrip.Result.MOVING,
                    trip.advance(map,nav,true,null,(x,z)->true,(x,z)->true,tick,roads));
            assertEquals(start.x(),trip.x(),1e-8);
        }
        assertEquals(end.z(),trip.z(),1e-8);
    }

    @Test void firstPollOfALongRouteWaitsUntilSearchFinishes() {
        var start = new Stop(500.5,100.5);
        var end = new Stop(500.5,4900.5);
        var profile = new WagonRoute.Profile(1.95,.975,.975,3,1,.4);
        assertTrue(roads.fastest(start,end,0,profile).isEmpty());
        assertTrue(roads.calculating());
        List<WagonRoute.Segment> path = List.of();
        for (int i=0;i<100 && roads.calculating();i++) {
            nav.advance();
            path = roads.fastest(start,end,0,profile);
        }
        assertFalse(roads.calculating());
        assertEquals(Routing.Status.READY,roads.status());
        assertEquals(end,path.getLast().end().stop());
    }

    @Test void driverChecksHorseAndRearAndReactsToAnObstruction() {
        var start = new Stop(500.5,230.5);
        var profile = WagonRoute.COACH;
        assertEquals(profile.speed(),roads.speed(start,0,0,profile),1e-8);
        long version = roads.revision();
        nav.changes("barrier",List.of(new MapPlan.Change(500,64,235,MapPlan.Tile.STONE_BRICKS)));
        assertNotEquals(version,roads.revision());
        assertEquals(0,roads.speed(start,0,0,profile));
        nav.changes("barrier",List.of(new MapPlan.Change(500,64,228,MapPlan.Tile.STONE_BRICKS)));
        assertEquals(0,roads.speed(start,0,0,profile));
        nav.changes("barrier",List.of());
        assertEquals(profile.speed(),roads.speed(start,0,0,profile),1e-8);
    }

    @Test void closedGateAndNewRouteInvalidateTheCachedPreview() {
        var start = new Stop(500.5,160.5);
        var end = new Stop(500.5,134.5);
        var profile = WagonRoute.COACH;
        for (int i=0;i<50 && roads.fastest(start,end,0,profile).isEmpty();i++) nav.advance();
        assertEquals(Routing.Status.READY,roads.status());
        nav.changes("barrier",List.of(new MapPlan.Change(500,64,134,MapPlan.Tile.STONE_BRICKS)));
        assertTrue(roads.fastest(start,end,0,profile).isEmpty());
        assertEquals(Routing.Status.NO_PATH,roads.status());
        nav.changes("barrier",List.of());
        for (int i=0;i<50 && roads.fastest(start,end,0,profile).isEmpty();i++) nav.advance();
        assertEquals(Routing.Status.READY,roads.status());
        assertTrue(roads.fastest(start,start,0,profile).isEmpty());
        assertEquals(Routing.Status.ARRIVED,roads.status());
    }

    @Test void passengerReachesTheGateInTheDisplayedTime() {
        var start = new Stop(500.5,273.5);
        var end = new Stop(500.5,134.5);
        WagonRoute.Plan plan = null;
        for (int i=0;i<100 && plan==null;i++) {
            nav.advance();
            plan = roads.plan(start,List.of(end),0,(a,b)->true);
        }
        assertNotNull(plan);
        assertEquals((int)Math.ceil(139/WagonRoute.COACH.speed()),plan.ticks());
        var route = new PassengerRoad.Route(List.of(end),139,false,0,plan);
        var trip = PassengerTrip.scheduled(map,nav,start.x(),start.z(),route,"test",List.of(),-1);
        for (int tick=0;tick<plan.ticks();tick++) {
            nav.advance();
            assertEquals(plan.ticks()-tick,trip.remainingTicks(tick));
            assertEquals(tick+1==plan.ticks()?PassengerTrip.Result.ARRIVED:PassengerTrip.Result.MOVING,
                    trip.advance(map,nav,true,null,(x,z)->true,(x,z)->true,tick,roads));
        }
        assertEquals(end.z(),trip.z(),1e-8);
    }
}
