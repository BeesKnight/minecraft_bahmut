package ru.lastbahmut.intelligence;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.intelligence.PostOffice.Point;
import ru.lastbahmut.intelligence.PostOffice.Stage;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class PostOfficeTest {
    @Test void dutyClerkUsesDeliveredFreshMailAfterTwentySecondsAndChargesExactlyOnce() {
        var d=network();
        var spot=d.record("scout","battery","Батарея",41,500,0);
        assertEquals(spot,d.latest("scout",0));
        assertNull(d.latest("rear",0));
        assertEquals(1,d.office().destination(THIRD,java.util.List.of(FIRST)));
        d.dispatch("scout",Set.of(spot.id()),"",0,FIRST);
        assertNull(d.latest("scout",1));
        assertTrue(d.transcribe(1,()->fail("No receipt")).isEmpty());
        d.advance(1,Map.of("@clerk",FIRST),false);
        var saved=reload(d);
        assertTrue(saved.transcribe(400,()->fail("Too early")).isEmpty());
        saved.office().active(1,false);
        assertTrue(saved.transcribe(401,()->fail("No loft")).isEmpty());
        saved.office().active(1,true);
        assertTrue(saved.transcribe(402,()->false).isEmpty());
        assertTrue(saved.visible("ally",402).isEmpty());
        assertEquals(1,saved.transcribe(403,()->true).size());
        assertTrue(saved.transcribe(404,()->fail("Already paid")).isEmpty());
        assertEquals(spot.id(),saved.visible("ally",404).getFirst().id());
        assertEquals("Опубликована",saved.status(saved.personal("scout",404).getFirst(),404));
    }

    @Test void fireRequestRequiresPublicationAndKeepsItsOriginalTarget() {
        var d=network();
        var mark=release(d,FIRST,0);
        assertFalse(d.request("scout",mark.id(),0));
        d.advance(1,Map.of("officer",FIRST),false);
        assertFalse(d.request("scout",mark.id(),1));
        d.publish(2);
        assertTrue(d.request("scout",mark.id(),2));
        assertFalse(d.request("officer",mark.id(),3));
        assertTrue(d.requests("west",3).isEmpty());
        d.record("scout","general","Генерал",196,920,4);
        var saved=reload(d);
        assertEquals(41,saved.requests("officer",5).getFirst().x());
        assertTrue(saved.requests("officer",1202).isEmpty());
        d.tasked(41,500);
        assertTrue(d.requests("scout",8).isEmpty());
    }

    private static Point at(double x) { return new Point(x,64,100); }
    private static final Point FIRST = at(0), SECOND = at(120), THIRD = at(300);
    private static final Gson JSON = new Gson();

    private static Dispatch network() {
        var d = new Dispatch();
        var p = d.office();
        p.start(FIRST);
        p.build(SECOND);
        p.build(THIRD);
        p.bind("west",SECOND);
        p.bind("rear",THIRD);
        return d;
    }

    private static Dispatch reload(Dispatch source) {
        return JSON.fromJson(JSON.toJson(source),Dispatch.class);
    }

    private static Dispatch.Spot release(Dispatch d, Point at, long tick) {
        var s = d.record("scout","general","Генерал",41,500,tick);
        d.dispatch("scout",Set.of(s.id()),"Виден у переправы",tick,at);
        return s;
    }

    @Test void tieBreakThenRerouteFromCurrentCoordinatesWithWeather() {
        var d = network();
        release(d,at(60),0);
        d.advance(30,Map.of("hq",at(16),"west",SECOND),false);
        var bird = d.office().birds().getFirst();
        assertEquals(1,bird.destination());
        assertEquals(42,bird.at().x(),1e-8);
        d = reload(d);
        d.advance(50,Map.of("hq",at(16.1),"west",SECOND),true);
        bird = d.office().birds().getFirst();
        assertEquals(2,bird.destination());
        assertEquals(50,bird.at().x(),1e-8);
        assertTrue(d.advance(166,Map.of("west",SECOND),false).isEmpty());
        assertEquals(1,d.advance(167,Map.of("west",SECOND),false).size());
        assertEquals(0,d.received(1,167));
        assertEquals(1,d.received(2,167));
        assertTrue(d.visible("west",167).isEmpty());
        assertEquals("Виден у переправы",d.inbox(2,167).getFirst().note());
        assertEquals(3,d.available("scout",167));
        d.advance(267,Map.of("scout",at(60)),false);
        assertEquals(4,d.available("scout",267));
    }

    @Test void staffedBeatsNearerEmptyStationAndEmptyLoftDoesNotOpenMail() {
        var d = network();
        release(d,at(10),0);
        d.advance(10,Map.of("west",SECOND),false);
        assertEquals(2,d.office().birds().getFirst().destination());
        d.advance(40,Map.of(),false);
        var parked = d.office().birds().getFirst();
        assertEquals(Stage.PERCHED,parked.stage());
        assertEquals(FIRST,parked.at());
        assertEquals(0,d.received(40));
        var saved = reload(d);
        saved.advance(41,Map.of("west",SECOND),false);
        assertEquals(.6,saved.office().birds().getFirst().at().x(),1e-8);
        assertEquals(0,saved.publish(41));
        saved.advance(240,Map.of("west",SECOND),false);
        assertEquals(1,saved.received(2,240));
    }

    @Test void noLoftReturnsTheOriginalObservationEvenAfterDisconnect() {
        var d = network();
        var s = release(d,at(60),0);
        d.advance(20,Map.of("hq",FIRST),false);
        for (var site : d.office().lofts()) d.office().active(site.id(),false);
        d.advance(40,Map.of(),false);
        assertEquals(Stage.WAIT,d.office().birds().getFirst().stage());
        d = reload(d);
        d.advance(50,Map.of("scout",at(60)),false);
        assertEquals(Stage.RECALL,d.office().birds().getFirst().stage());
        var receipt = d.advance(60,Map.of("scout",at(60)),false).getFirst();
        assertEquals(0,receipt.address());
        assertEquals("scout",receipt.returnTo());
        assertEquals(4,d.available("scout",60));
        assertEquals(-1,d.personal("scout",60).getFirst().arrival());
        d.office().active(2,true);
        d.dispatch("scout",Set.of(s.id()),"Второй вылет",80,at(60));
        d.advance(180,Map.of("west",SECOND),false);
        assertEquals(0,d.inbox(2,180).getFirst().seen());
    }

    @Test void restorationWhileSenderIsAwayReleasesHeldBird() {
        Dispatch d = network();
        release(d,at(60),0);
        for (var site : d.office().lofts()) d.office().active(site.id(),false);
        d.advance(50,Map.of(),false);
        d.office().active(1,true);
        d.advance(149,Map.of("hq",FIRST),false);
        assertEquals(0,d.received(149));
        d.advance(150,Map.of("hq",FIRST),false);
        assertEquals(1,d.received(150));
    }

    @Test void approvedBroadcastTravelsSeparatelyAndReachesAnEmptyTable() {
        var d = network();
        var s = release(d,FIRST,0);
        d.advance(5,Map.of("hq",FIRST),false);
        assertEquals(1,d.received(5));
        assertTrue(d.visible("hq",5).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> d.publishAt(2,Set.of(1),5,Set.of(s.id())));
        var result = d.publishAt(1,Set.of(1,2,3),5,Set.of(s.id()));
        assertEquals(1,result.added().size());
        assertEquals(2,result.relays());
        assertEquals(0,d.publishAt(1,Set.of(1,2,3),6,Set.of(s.id())).relays());
        assertEquals(1,d.visible("hq",6).size());
        assertTrue(d.visible("west",6).isEmpty());
        var restored = reload(d);
        assertEquals(2,restored.office().address("west"));
        assertTrue(restored.advance(204,Map.of(),false).isEmpty());
        assertTrue(restored.advance(205,Map.of(),false).getFirst().approved());
        assertEquals(205,restored.visible("west",205).getFirst().arrival());
        assertTrue(restored.visible("rear",205).isEmpty());
        restored.advance(505,Map.of(),false);
        assertEquals(0,restored.visible("rear",505).getFirst().seen());
        assertEquals(505,restored.published(3,505).getFirst().arrival());
        assertEquals(0,restored.received(3,505));
        assertEquals(1,restored.visible("scout",505).size());
    }

    @Test void addressedLetterCannotDivertToAnotherMapOrLeakOnFailure() {
        var d = network();
        var s = release(d,FIRST,0);
        d.advance(1,Map.of("hq",FIRST),false);
        assertThrows(IllegalArgumentException.class, () -> d.publishAt(1,Set.of(1,9),1,Set.of(s.id())));
        assertEquals(1,d.received(1));
        assertTrue(d.visible("hq",1).isEmpty());
        var result = d.publishAt(1,Set.of(2),1,Set.of(s.id()));
        assertEquals(1,result.relays());
        assertTrue(result.added().isEmpty());
        d.office().active(2,false);
        d.advance(201,Map.of("rear",THIRD),false);
        assertTrue(d.visible("rear",201).isEmpty());
        assertTrue(d.visible("west",201).isEmpty());
        d.office().active(2,true);
        d.advance(202,Map.of(),false);
        assertEquals(1,d.visible("west",202).size());
        assertTrue(d.visible("hq",202).isEmpty());
        assertEquals(1,d.received(1,202));
    }

    @Test void laterArrivalOfOlderGeneralDoesNotEraseLocalIntelligence() {
        var d = network();
        var s = release(d,FIRST,0);
        d.advance(1,Map.of("hq",FIRST),false);
        d.publishAt(1,Set.of(2),1,Set.of(s.id()));
        var newer = d.record("westScout","general","Генерал",80,501,5);
        d.dispatch("westScout",Set.of(),"",5,SECOND);
        d.advance(6,Map.of("west",SECOND),false);
        d.publishAt(2,Set.of(2),6,Set.of(newer.id()));
        assertTrue(d.advance(201,Map.of(),false).isEmpty());
        assertEquals(80,d.visible("west",201).getFirst().x());
        assertEquals(1,d.visible("west",201).size());
        assertEquals(1,d.visible("west",6005).size());
        assertTrue(d.visible("west",7205).isEmpty());
    }

    @Test void weatherChangesMidTripAndTrainingDoesNotProduceIntel() {
        var d = network();
        d.office().train("scout",FIRST,at(24),0);
        d.advance(20,Map.of(),false);
        assertEquals(12,d.office().birds().getFirst().at().x(),1e-8);
        d.advance(50,Map.of(),true);
        assertEquals(Stage.HOME,d.office().birds().getFirst().stage());
        d.advance(90,Map.of("scout",FIRST),false);
        assertTrue(d.office().birds().isEmpty());
        assertTrue(d.inbox(90).isEmpty());
        assertTrue(d.visible("scout",90).isEmpty());
    }

    @Test void bindingAndLossRequirePhysicalPresenceAndUninterruptedOccupation() {
        var p = network().office();
        assertThrows(IllegalArgumentException.class, () -> p.bind("scout",at(22)));
        assertThrows(IllegalArgumentException.class, () -> p.build(at(32)));
        p.bind("scout",at(136));
        assertEquals(2,p.address("scout"));
        p.attack(Set.of(2),20);
        assertTrue(p.underAttack(2));
        p.attack(Set.of(),180);
        p.attack(Set.of(2),200);
        assertTrue(p.attack(Set.of(2),399).isEmpty());
        assertEquals(2,p.attack(Set.of(2),400).getFirst());
        assertFalse(p.get(2).active());
        assertThrows(IllegalArgumentException.class, () -> p.bind("hq",SECOND));
    }

    @Test void artilleryCutsTheRouteEvenWhenThePostIsNotLoaded() {
        var d = network();
        release(d,at(50),0);
        d.advance(20,Map.of("hq",FIRST,"west",SECOND),false);
        assertEquals(1,d.office().birds().getFirst().destination());
        assertEquals(0,d.office().damage(4.01,100));
        assertEquals(1,d.office().damage(4,100));
        assertEquals(0,d.office().damage(4,100));
        var resumed = reload(d);
        assertFalse(resumed.office().get(1).active());
        resumed.advance(21,Map.of("hq",FIRST,"west",SECOND),false);
        var flight = resumed.office().birds().getFirst();
        assertEquals(2,flight.destination());
        assertEquals(38.6,flight.at().x(),1e-8);
        resumed.advance(157,Map.of("hq",FIRST,"west",SECOND),false);
        assertEquals(0,resumed.received(1,157));
        assertEquals(1,resumed.received(2,157));
    }

    @Test void changingTheBoundAddressReplacesTheMapButKeepsPersonalSightings() {
        var d = network();
        var s = release(d,SECOND,1);
        d.advance(2,Map.of("west",SECOND),false);
        d.publishAt(2,Set.of(2),2,Set.of(s.id()));
        d.record("west","local","Батарея",57,322,3);
        assertEquals(2,d.visible("west",3).size());
        d.office().bind("west",FIRST);
        var saved = reload(d);
        assertEquals(1,saved.visible("west",4).size());
        assertEquals("local",saved.visible("west",4).getFirst().target());
        saved.office().bind("west",SECOND);
        assertEquals(2,saved.visible("west",5).size());
    }

    @Test void fourBirdsAndSeveralMarksRemainAtomicAcrossSaveAndRetry() {
        var d = network();
        for (int i = 1; i <= 5; i++) d.record("p","unit:"+i,"Пехота",i,100,0);
        d.dispatch("p",Set.of(1L,2L),"Один конверт",0,at(60));
        d.dispatch("p",Set.of(3L),"",0,at(60));
        d.dispatch("p",Set.of(4L),"",0,at(60));
        d.dispatch("p",Set.of(5L),"",0,at(60));
        d.record("p","unit:6","Пехота",6,100,1);
        var saved = reload(d);
        assertEquals(0,saved.available("p",1));
        assertThrows(IllegalArgumentException.class, () -> saved.dispatch("p",Set.of(6L),"",1,FIRST));
        assertEquals(4,saved.advance(100,Map.of("hq",FIRST),false).size());
        assertTrue(saved.advance(100,Map.of("hq",FIRST),false).isEmpty());
        assertEquals(5,saved.received(100));
        assertEquals(0,saved.available("p",100));
        var home = reload(saved);
        home.advance(200,Map.of("p",at(60)),false);
        assertEquals(4,home.available("p",200));
        assertEquals(1,home.dispatch("p",Set.of(),"",200,at(60)));
        assertThrows(IllegalArgumentException.class, () -> home.publishAt(1,Set.of(1),200,Set.of(1L,6L)));
        assertEquals(5,home.received(200));
    }

    @Test void olderSingleHqFlightSurvivesUpgradeToFieldOffices() {
        var d = JSON.fromJson("""
            {"flights":[{"author":"p","arrival":50,"duration":20,"home":0,"copies":[
               {"author":"p","label":"Пехота","x":17,"z":27,"seen":3,"expires":2403,
                "arrival":50,"id":5,"target":"unit:4","note":"Мост"}]}],"next":6}
            """,Dispatch.class);
        d.office().start(FIRST);
        d.office().build(SECOND);
        assertEquals(3,d.available("p",40));
        assertTrue(d.advance(50,Map.of("west",SECOND),false).isEmpty());
        var receipt = d.advance(60,Map.of("hq",FIRST),false).getFirst();
        assertEquals(1,receipt.address());
        assertEquals("Мост",receipt.items().getFirst().note());
        assertEquals(4,d.available("p",80));
        assertEquals(1,d.publish(81));
        assertEquals(6,d.record("p","next","Командир",1,5,90).id());
    }

    @Test void loadedChunkClippingStopsBeforeTheFirstAbsentSection() {
        assertEquals(1,Observation.loadedFraction(8,8,0,0,(x,z) -> true));
        assertEquals(0,Observation.loadedFraction(16,8,-96,0,(x,z) -> x >= 1));
        assertEquals(.25,Observation.loadedFraction(8,8,96,0,(x,z) -> x < 2),1e-4);
        assertEquals(.25,Observation.loadedFraction(8,8,0,-96,(x,z) -> z >= -1),1e-4);
        assertEquals(.25,Observation.loadedFraction(8,8,32,32,(x,z) -> x != 1 || z != 0),1e-4);
        assertEquals(1,Observation.loadedFraction(8,8,-4,52,(x,z) -> x == 0));
    }

    @Test void baseTableAndLoftAreGroundedAndClearOfSpawnOnEveryMap() {
        for (String id : new String[]{"mill","blitz","normal","long"}) {
            var map = BattleMap.load(id);
            var home = map.spawn(true);
            var office = new PostOffice();
            office.start(new Point(home.x()+.5,home.y(),home.z()+.5));
            var stand = office.get(1).stand();
            assertEquals(5,stand.distance(office.get(1).at()));
            assertEquals(64,stand.y());
            var fills = new MapPlan(map).fills();
            for (int dx = -2; dx <= 2; dx++) for (int dz = -1; dz <= 1; dz++) {
                int x = (int)stand.x() + dx, z = (int)stand.z() + dz;
                for (int y = 63; y <= 68; y++) {
                    var block = y == 63 ? MapPlan.Tile.DIRT : MapPlan.Tile.AIR;
                    for (var f : fills) if (f.x() <= x && f.x()+f.dx() > x && f.z() <= z && f.z()+f.dz() > z
                            && f.y() <= y && f.y()+f.dy() > y) block = f.tile();
                    if (y == 63) assertNotEquals(MapPlan.Tile.AIR,block,id);
                    else assertEquals(MapPlan.Tile.AIR,block,id);
                }
            }
        }
    }
}
