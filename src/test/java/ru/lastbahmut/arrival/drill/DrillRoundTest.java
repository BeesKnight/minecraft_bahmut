package ru.lastbahmut.arrival.drill;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.drill.DrillRound.Advice;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;
import ru.lastbahmut.arrival.drill.DrillRound.Point;
import ru.lastbahmut.arrival.drill.DrillRound.Result;
import ru.lastbahmut.arrival.station.StationPlan;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DrillRoundTest {
    private static final Point STAND = new Point(-1, 1.62, 0);
    private static final Point LEVEL = new Point(1, 0, 0);

    @Test void everyStationHasADistinctTrainingLane() {
        assertEquals(StationPlan.DRILLS, Arrays.stream(Lane.values()).map(Lane::id).toList());
        for (var lane : Lane.values()) {
            var point = StationPlan.drill(lane.id());
            assertEquals(StationPlan.Kind.DRILL, point.kind());
            assertSame(lane, Lane.byId(point.id()));
            for (var other : Lane.values()) if (other != lane)
                assertTrue(Math.abs(StationPlan.drill(other.id()).z() - point.z()) >= 10);
        }
        assertThrows(IllegalArgumentException.class, () -> Lane.byId("campaign"));
    }

    @Test void aLeaseProtectsBothPlayerAndLaneEvenOnImmediateRetry() {
        var yard = new DrillYard();
        var player = UUID.randomUUID();
        var neighbour = UUID.randomUUID();
        var lease = yard.start(player, "engineer", Lane.MELEE);
        assertNotNull(lease);
        assertNull(yard.start(player, "medic", Lane.BANDAGE));
        assertNull(yard.start(neighbour, "scout", Lane.MELEE));
        var parallel = yard.start(neighbour, "scout", Lane.BANDAGE);
        assertTrue(parallel.round().bandage());
        for (int tick = 0; tick < 30; tick++) parallel.round().tick(true);
        assertEquals(Result.HIT, parallel.round().result());
        assertEquals(Result.ACTIVE, lease.round().result());
        assertTrue(yard.release(lease));
        var retry = yard.start(player, "engineer", Lane.MELEE);
        assertNotNull(retry);
        assertFalse(yard.release(lease));
        assertSame(retry, yard.current(player));
        assertSame(parallel, yard.current(neighbour));
        assertTrue(yard.release(parallel));
        assertNull(yard.current(neighbour));
    }

    @Test void previousEquipmentCannotDriveARetryEvenForTheSamePlayerAndLane() {
        var yard = new DrillYard();
        var player = UUID.randomUUID();
        var first = yard.start(player, "officer", Lane.CANNON);
        assertTrue(first.accepts(player, first.ticket()));
        assertFalse(first.accepts(UUID.randomUUID(), first.ticket()));
        assertFalse(first.accepts(player, null));
        assertTrue(first.round().shoot(STAND, LEVEL, 0));
        assertTrue(first.round().inFlight());
        assertTrue(yard.release(first));
        assertFalse(first.round().inFlight());
        assertNull(first.round().tick(false));
        assertEquals(Result.CANCELLED, first.round().result());
        assertFalse(first.accepts(player, first.ticket()));
        var next = yard.start(player, "officer", Lane.CANNON);
        assertFalse(next.accepts(player, first.ticket()));
        assertTrue(next.accepts(player, next.ticket()));
        assertFalse(yard.release(first));
        assertSame(next, yard.current(player));
        assertTrue(next.round().shoot(STAND, LEVEL, 0));
        for (int i = 0; i < 60 && next.round().inFlight(); i++) next.round().tick(false);
        assertEquals(Result.HIT, next.round().result());
        assertFalse(next.accepts(player, next.ticket()));
        assertTrue(yard.release(next));
        assertEquals(Result.HIT, next.round().result());
    }

    @Test void dressingRequiresThirtyUninterruptedTicksAndCannotBeSpedUpByRepeatedUse() {
        var round = new DrillRound(Lane.BANDAGE);
        assertTrue(round.bandage());
        for (int i = 0; i < 10; i++) {
            assertFalse(round.bandage());
            round.tick(true);
        }
        assertEquals(2, round.wraps());
        round.tick(false);
        assertEquals(0, round.wraps());
        for (int i = 0; i < 30; i++) round.tick(true);
        assertEquals(Result.ACTIVE, round.result());
        assertTrue(round.bandage());
        for (int i = 0; i < 29; i++) round.tick(true);
        assertEquals(3, round.wraps());
        assertEquals(Result.ACTIVE, round.result());
        round.tick(true);
        assertEquals(Result.HIT, round.result());
        assertFalse(round.bandage());
        assertNull(round.advice());
    }

    private static Result flight(Lane lane, Point direction, int draw) {
        var round = new DrillRound(lane);
        assertTrue(round.shoot(STAND, direction, draw));
        assertFalse(round.shoot(STAND, LEVEL, 20));
        for (int i = 0; i < 60 && round.result() == Result.ACTIVE; i++) {
            var point = round.tick(false);
            if (point != null) assertTrue(point.inside(), point.toString());
        }
        assertNotEquals(Result.ACTIVE, round.result());
        assertNull(round.tick(false));
        return round.result();
    }

    @Test void drawStrengthAndGravityMatter() {
        assertEquals(Result.HIT, flight(Lane.BOW, LEVEL, 20));
        assertEquals(Result.MISS, flight(Lane.BOW, LEVEL, 5));
        assertEquals(Result.MISS, flight(Lane.BOW, LEVEL, 0));
        assertEquals(Result.HIT, flight(Lane.CANNON, LEVEL, 0));
        assertEquals(Result.MISS, flight(Lane.GRENADE, LEVEL, 0));
        assertEquals(Result.HIT, flight(Lane.GRENADE, new Point(Math.cos(.21), Math.sin(.21), 0), 0));
    }

    @Test void arrowsOutsideTheWoodenFaceAreNotCountedAsHits() {
        for (double offset : new double[]{-.51, -.49, .49, .51}) {
            var round = new DrillRound(Lane.BOW);
            assertTrue(round.shoot(new Point(-1, 1.62, offset), LEVEL, 20));
            Point last = null;
            for (int tick = 0; tick < 10 && round.inFlight(); tick++) last = round.tick(false);
            assertNotNull(last);
            assertEquals(14.5, last.forward(), 1e-8);
            assertEquals(Math.abs(offset) < .5 ? Result.HIT : Result.MISS, round.result());
        }
    }

    @Test void strayShotsNeverReachAnotherLane() {
        for (var lane : new Lane[]{Lane.BOW, Lane.CANNON, Lane.GRENADE}) {
            for (int degrees = -180; degrees <= 180; degrees += 5) {
                double angle = Math.toRadians(degrees);
                var result = flight(lane, new Point(Math.cos(angle), 0, Math.sin(angle)), 20);
                if (Math.abs(degrees) >= 20) assertEquals(Result.MISS, result);
            }
            var invalid = new DrillRound(lane);
            assertFalse(invalid.shoot(new Point(14, 1, 0), LEVEL, 20));
            assertFalse(invalid.shoot(new Point(0, 1, 6), LEVEL, 20));
            assertFalse(invalid.shoot(STAND, new Point(Double.NaN, 0, 0), 20));
            assertFalse(invalid.shoot(STAND, new Point(100, 0, 0), 20));
        }
    }

    @Test void shieldMustCatchTheStrikeBeforeTheRiposte() {
        var early = new DrillRound(Lane.MELEE);
        early.strike();
        assertEquals(Result.MISS, early.result());
        assertEquals(Advice.BLOCK, early.advice());
        for (boolean timely : new boolean[]{true, false}) {
            var drill = new DrillRound(Lane.MELEE);
            for (int i = 0; i < 39; i++) drill.tick(true);
            assertFalse(drill.counter());
            drill.tick(true);
            assertTrue(drill.counter());
            if (!timely) for (int i = 0; i < 40; i++) drill.tick(false);
            drill.strike();
            assertEquals(timely ? Result.HIT : Result.MISS, drill.result());
            assertEquals(timely ? null : Advice.RIPOSTE, drill.advice());
        }
    }

    @Test void onlyAFormationBetweenTheFlagsCanBeHalted() {
        for (int ticks : new int[]{5, 65, 101, 109}) {
            var drill = new DrillRound(Lane.HOLD);
            for (int i = 0; i < ticks; i++) drill.tick(false);
            drill.hold();
            assertEquals(ticks == 65 ? Result.HIT : Result.MISS, drill.result());
            assertEquals(ticks == 65 ? null : ticks == 5 ? Advice.EARLY : Advice.LATE, drill.advice());
        }
    }

    @Test void threeDistinctDigSitesAndAutomaticTimeout() {
        var drill = new DrillRound(Lane.TRENCH);
        assertTrue(drill.dig(1));
        assertFalse(drill.dig(1));
        assertFalse(drill.dig(2));
        assertFalse(drill.dig(-2));
        assertEquals(1, drill.sections());
        assertTrue(drill.dig(-1));
        assertEquals(Result.ACTIVE, drill.result());
        assertTrue(drill.dig(0));
        assertEquals(Result.HIT, drill.result());
        assertFalse(drill.dig(0));
        var idle = new DrillRound(Lane.BANDAGE);
        for (int i = 0; i < 900; i++) idle.tick(false);
        idle.bandage();
        assertEquals(Result.CANCELLED, idle.result());
    }

    @Test void firingAdviceDescribesTheActualMissAndDoesNotChangeAfterReplay() {
        var high = new Point(Math.cos(.2), Math.sin(.2), 0);
        var wide = new Point(Math.cos(.15), 0, Math.sin(.15));
        for (Point aim : new Point[]{LEVEL, high, wide}) {
            var drill = new DrillRound(Lane.BOW);
            assertTrue(drill.shoot(STAND, aim, aim == LEVEL ? 5 : 20));
            for (int i = 0; i < 60 && drill.inFlight(); i++) drill.tick(false);
            assertEquals(Result.MISS, drill.result());
            assertFalse(drill.shoot(STAND, LEVEL, 20));
            assertEquals(aim == LEVEL ? Advice.LOW : aim == high ? Advice.HIGH : Advice.SIDE, drill.advice());
        }
    }
}
