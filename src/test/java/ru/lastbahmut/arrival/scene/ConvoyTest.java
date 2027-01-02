package ru.lastbahmut.arrival.scene;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.scene.Convoy.*;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;

import static org.junit.jupiter.api.Assertions.*;

final class ConvoyTest {
    private static final UUID FIRST = new UUID(2,1), SECOND = new UUID(2,2);
    private static final Manifest RESERVE = new Manifest(List.of(new Crew(71,Role.BUILDER),
            new Crew(74,Role.SOLDIER), new Crew(76,Role.MEDIC), new Crew(79,Role.WOUNDED),
            new Crew(80,Role.DRIVER)),List.of(6L, 7L));

    private static class Front implements World {
        boolean gateReady = true, loaded = true, canLand = true, commit = true;
        int gate, attempts;
        final List<Cue> cues = new ArrayList<>();
        final List<Set<UUID>> heard = new ArrayList<>();
        final List<Delivery> deliveries = new ArrayList<>();
        @Override public boolean openGate(long departure) { gate++; return gateReady; }
        @Override public boolean move(int tick) { return loaded; }
        @Override public List<Point> yard() {
            return IntStream.range(0,32).mapToObj(i -> new Point(2.5+i,91,8.5)).toList();
        }
        @Override public boolean safe(Point point) { return canLand && point.x()>4; }
        @Override public boolean accept(Delivery delivery) {
            attempts++;
            if (commit) deliveries.add(delivery);
            return commit;
        }
        @Override public void cue(Cue cue, Set<UUID> present) {
            cues.add(cue);
            if (cue == Cue.RADIO) heard.add(Set.copyOf(present));
        }
    }

    private static Convoy reload(Convoy c) {
        var gson = new Gson();
        return Convoy.restore(gson.fromJson(gson.toJson(c.save()), Save.class));
    }

    private static void run(Convoy c, int ticks, Set<UUID> online, World front) {
        for (int i=0; i<ticks; i++) c.advance(online,front);
    }

    @Test void theSameSeatsAndReserveSurviveEveryCutAndEveryPartySize() {
        for (int count : List.of(1,2,6,12)) {
            var people = IntStream.rangeClosed(1,count).mapToObj(i -> new UUID(2,i)).toList();
            var online = Set.copyOf(people);
            var front = new Front();
            var c = Convoy.start(37,people,true,RESERVE);
            var seats = c.seats();
            assertEquals(count,new HashSet<>(seats.values()).size());
            seats.forEach((id,seat) -> assertTrue(seat.slot() >= 0 && seat.slot() < 4));
            assertEquals(Kind.PEOPLE,c.wagons().getFirst().kind());
            assertEquals(71,c.wagons().getFirst().riders().getFirst().id());
            assertEquals(RESERVE.crates(),c.wagons().getLast().cargo());
            Map<Integer,Stage> cuts = Map.of(100,Stage.BOARDING,400,Stage.FOREST,760,Stage.APPROACH,
                    1040,Stage.RADIO,1400,Stage.GATES,1450,Stage.YARD,1500,Stage.COMPLETE);
            for (int tick=1; tick<=1500; tick++) {
                c.advance(online,front);
                if (cuts.containsKey(tick)) {
                    c = reload(c);
                    assertEquals(cuts.get(tick),c.stage());
                    assertEquals(tick,c.tick());
                    assertEquals(seats,c.seats());
                }
            }
            run(c,200,online,front);
            assertEquals(List.of(Cue.CANNON,Cue.CANNON,Cue.CANNON,Cue.BURST,Cue.THUNDER,Cue.RADIO),front.cues);
            assertEquals(List.of(online),front.heard);
            assertEquals(1,front.gate);
            assertEquals(online,c.viewed());
            assertEquals(1,front.attempts);
            assertEquals(RESERVE,c.delivery().manifest());
            assertEquals(c.delivery(),front.deliveries.getFirst());
            var spots = new HashSet<>(c.delivery().players().values());
            spots.addAll(c.delivery().crew().values());
            assertEquals(online.size()+RESERVE.crew().size(),spots.size());
        }
    }

    @Test void returningToASeatDoesNotReplayTheReportOrMarkAnAbsentPassenger() {
        var front = new Front();
        var c = Convoy.start(48,List.of(FIRST,SECOND),true,RESERVE);
        var stranger = UUID.randomUUID();
        run(c,899,Set.of(FIRST,SECOND),front);
        run(c,2400,Set.of(stranger),front);
        assertEquals(899,c.tick());
        front.loaded = false;
        run(c,80,Set.of(FIRST),front);
        assertTrue(front.heard.isEmpty());
        assertFalse(c.moving());
        c = reload(c);
        front.loaded = true;
        c.advance(Set.of(FIRST,stranger),front);
        assertEquals(900,c.tick());
        c = reload(c);
        run(c,599,Set.of(FIRST,SECOND),front);
        assertTrue(c.viewed().isEmpty());
        c.advance(Set.of(SECOND,stranger),front);
        assertEquals(List.of(Set.of(FIRST)),front.heard);
        assertEquals(Set.of(SECOND),c.viewed());
        assertEquals(Set.of(FIRST,SECOND),c.delivery().players().keySet());
    }

    @Test void stalledGateAndPendingHandoverRequireAnExplicitRetryAndKeepTheirIds() {
        var c = Convoy.start(1,List.of(FIRST),true,RESERVE);
        var front = new Front();
        var online = Set.of(FIRST);
        run(c,1199,online,front);
        front.loaded = false;
        run(c,300,online,front);
        assertEquals(1,front.gate);
        assertEquals(1199,c.tick());
        assertTrue(c.blocked());
        c = reload(c);
        front.loaded = true;
        run(c,50,online,front);
        assertEquals(1199,c.tick());
        assertTrue(c.retry());
        assertFalse(c.retry());
        front.canLand = false;
        run(c,302,online,front);
        assertEquals(1,front.gate);
        assertNull(c.delivery());
        assertEquals(0,front.attempts);
        front.canLand = true;
        front.commit = false;
        c.advance(online,front);
        var reservation = c.save().pending();
        assertNotNull(reservation);
        c = reload(c);
        front.canLand = false;
        front.commit = true;
        c.advance(online,front);
        assertFalse(c.done());
        front.canLand = true;
        c.advance(online,front);
        assertEquals(List.of(reservation),front.deliveries);
        assertTrue(c.done());
        assertEquals(1,front.cues.stream().filter(it -> it==Cue.BLOCKED).count());
    }

    @Test void shortDepartureKeepsTheSameCostsAndSpotsWithoutPlayingWinterCues() {
        var longTrip = Convoy.start(2,List.of(FIRST),true,RESERVE);
        var shortTrip = Convoy.start(2,List.of(FIRST),false,RESERVE);
        var front = new Front();
        run(shortTrip,39,Set.of(FIRST),front);
        assertFalse(shortTrip.done());
        shortTrip = reload(shortTrip);
        shortTrip.advance(Set.of(FIRST),front);
        assertTrue(shortTrip.done());
        assertTrue(shortTrip.viewed().isEmpty());
        assertTrue(front.cues.isEmpty());
        assertEquals(0,front.gate);
        run(longTrip,1500,Set.of(FIRST),new Front());
        assertEquals(longTrip.delivery(),shortTrip.delivery());
    }

    @Test void duplicateIdentityAndCoincidentLandingPointsCannotProduceAnotherActor() {
        assertThrows(IllegalArgumentException.class,() -> Convoy.start(5,List.of(FIRST,FIRST),true,RESERVE));
        assertThrows(IllegalArgumentException.class,() -> new Manifest(List.of(),List.of(8L,8L)));
        assertThrows(IllegalArgumentException.class,() -> new Manifest(
                List.of(new Crew(7,Role.BUILDER),new Crew(7,Role.DRIVER)), List.of()));
        var c = Convoy.start(5,List.of(FIRST),false,RESERVE);
        var front = new Front() {
            @Override public List<Point> yard() {
                return java.util.Collections.nCopies(32,new Point(5.5,91,1.5));
            }
        };
        run(c,250,Set.of(FIRST),front);
        assertTrue(c.blocked());
        assertNull(c.delivery());
        assertTrue(front.deliveries.isEmpty());
    }

    @Test void disjointReservedIdsAndSeatsCoverTheWholeManifest() {
        var staff = new ArrayList<Crew>();
        for (long i = 0; i < 16; i++) staff.add(new Crew(i, Role.SOLDIER));
        for (long i = 16; i < 24; i++) staff.add(new Crew(i, Role.BUILDER));
        staff.add(new Crew(24, Role.DRIVER));
        staff.add(new Crew(25, Role.WOUNDED));
        var cargo = IntStream.range(100,130).mapToObj(i -> (long)i).toList();
        var c = reload(Convoy.start(6,List.of(FIRST, SECOND),true,new Manifest(staff,cargo)));
        var seen = new HashSet<Crew>();
        var loaded = new ArrayList<Long>();
        for (var cart : c.wagons()) {
            cart.riders().forEach(person -> assertTrue(seen.add(person)));
            if (cart.driver() != null) assertTrue(seen.add(cart.driver()));
            loaded.addAll(cart.cargo());
            assertTrue(cart.cargo().size() <= 12);
            assertTrue(cart.riders().size() <= (cart.kind() == Kind.AMBULANCE ? 3 : 6));
        }
        assertEquals(Set.copyOf(staff),seen);
        assertEquals(cargo,loaded);
        c.seats().forEach((id,seat) -> assertTrue(seat.slot() < 6-c.wagons().get(seat.wagon()).riders().size()));
    }

    @Test void corruptProgressCannotSkipTheGateOrReserveSomebodyElsesPlace() {
        assertThrows(IllegalArgumentException.class, () -> Convoy.restore(new Save(
                6, List.of(FIRST), true, RESERVE, 1250, 0, false, null, Set.of())));
        assertThrows(IllegalArgumentException.class, () -> Convoy.restore(new Save(
                6, List.of(FIRST), true, RESERVE, 900, 0, false, null, Set.of(FIRST))));
        var p = new Point(1,2,3);
        assertThrows(IllegalArgumentException.class, () -> new Delivery(6, RESERVE,
                Map.of(FIRST,p,SECOND,p),Map.of()));
        var unsigned = new Delivery(6, RESERVE, Map.of(SECOND,p), Map.of());
        assertThrows(IllegalArgumentException.class, () -> Convoy.restore(new Save(
                6,List.of(FIRST),true,RESERVE,1499,0,true,unsigned,Set.of())));
    }

    @Test void gateOpensBeforeTheHorseReachesItForEveryColumnLength() {
        var gate = new Point(500.5, 64, 124.5);
        var road = new ConvoyRoute(List.of(new Point(500.5,64,341.5), new Point(500.5,64,101.5)),
                List.of(new Point(504.5,64,105.5)), gate);
        for (int count : List.of(1, 3, 5, 8, 12)) {
            assertEquals(gate, road.point(road.gateDistance(count)));
            int tick = Convoy.ORDER;
            while (!road.gateDue(tick, count)) tick++;
            assertTrue(tick <= Convoy.GATE);
            assertTrue(road.lead(tick, count) + 4.3 < road.gateDistance(count));
        }
        assertThrows(IllegalArgumentException.class, () -> new ConvoyRoute(
                List.of(new Point(500.5,64,341.5), new Point(500.5,64,101.5)), road.yard(),
                new Point(500.5,68,124.5)));
    }

    @Test void earlyGateSurvivesReloadEvenWhenTheNextChunkIsLate() {
        var front = new Front() {
            @Override public boolean gateDue(int tick, int wagons) { return tick >= 1170; }
        };
        var trip = Convoy.start(37, List.of(FIRST), true, RESERVE);
        run(trip, 1169, Set.of(FIRST), front);
        front.loaded = false;
        trip.advance(Set.of(FIRST), front);
        assertEquals(1, front.gate);
        assertEquals(1169, trip.tick());
        trip = reload(trip);
        front.loaded = true;
        run(trip, 350, Set.of(FIRST), front);
        assertTrue(trip.done());
        assertEquals(1, front.gate);
    }

    @Test void foldedRoadsAndOverlappingLandingPointsFailBeforeDeparture() {
        Point first = new Point(0, 64, 0), second = new Point(0, 64, 50);
        var yard = List.of(first, new Point(.5, 65, 0), new Point(2, 64, 0));
        var approach = new ConvoyRoute(List.of(first, second), yard);
        assertEquals(2, approach.capacity());
        assertTrue(approach.fits(3));
        assertFalse(approach.fits(4));
        var folded = new ConvoyRoute(List.of(first,second,new Point(1,64,0)),yard);
        assertFalse(folded.fits(2));
        assertFalse(new ConvoyRoute(List.of(),yard).fits(1));
    }

    @Test void allAxlesTravelContinuouslyAndStopOnTheSuppliedDeck() {
        var end = new Point(-30,84,200);
        var road = new ConvoyRoute(List.of(new Point(-30,72,0), new Point(-30,84,70),end),List.of(end));
        double last = road.lead(0,5);
        assertEquals(36,last);
        for (int tick=1; tick<=1500; tick++) {
            double progress = road.lead(tick,5);
            assertTrue(progress >= last && progress-last < .2);
            if (tick >= Convoy.STOP) assertEquals(end,road.pose(progress).at());
            last = progress;
        }
        assertEquals(78, road.point(Math.hypot(70,12)/2).y(),.00001);
        assertThrows(IllegalArgumentException.class,() -> new ConvoyRoute(
                List.of(new Point(-30,80,200),end),List.of(end)));
        assertThrows(IllegalArgumentException.class,() -> new Point(0,Double.NaN,0));
    }
}
