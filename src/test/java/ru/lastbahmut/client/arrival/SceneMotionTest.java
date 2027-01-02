package ru.lastbahmut.client.arrival;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.ArrivalFrame;

import static org.junit.jupiter.api.Assertions.*;

class SceneMotionTest {
    private static ArrivalFrame frame(int tick, boolean stalled) {
        return new ArrivalFrame(77, tick, true, stalled, tick >= 20 && tick < 1420, tick < 1500, 1, false);
    }

    @Test void noExtrapolationAcrossLagAndNoRewindIntoOldCues() {
        var motion = new SceneMotion();
        motion.accept(frame(754, false), 0);
        motion.accept(frame(758, false), 200);
        assertEquals(756, motion.tick(300));
        assertEquals(758, motion.tick(5000));
        assertFalse(motion.accept(frame(754, false), 5100));
        motion.accept(frame(1040, false), 5150);
        assertEquals(1040, motion.tick(5150));
        motion.accept(frame(1500, false), 5300);
        assertFalse(motion.active());
        assertFalse(motion.accept(frame(1500, false), 6000));
        assertFalse(motion.accept(frame(1440, false), 6100));
        assertFalse(motion.moving());
    }

    @Test void delayedPacketsCannotReopenAnEarlierDepartureOrRecovery() {
        var motion = new SceneMotion();
        motion.accept(frame(120, true), 0);
        motion.accept(new ArrivalFrame(77, 120, true, false, true, true, 2, false), 20);
        assertFalse(motion.accept(frame(120, true), 40));
        assertTrue(motion.moving());
        motion.accept(new ArrivalFrame(78, 4, false, false, false, true, 1, false), 60);
        assertFalse(motion.accept(frame(900, false), 80));
        assertEquals(4, motion.tick(80));
    }

    @Test void quietCameraOnRequestAtStopsAndInTheShortScene() {
        var motion = new SceneMotion();
        motion.accept(frame(754, false), 0);
        assertNotEquals(0f, motion.roll(0, false));
        assertEquals(0f, motion.roll(0, true));
        motion.accept(frame(754, true), 50);
        assertEquals(0f, motion.roll(50, false));
        assertFalse(motion.moving());
        motion.accept(frame(1420, false), 500);
        assertEquals(0f, motion.roll(500, false));
        motion.accept(new ArrivalFrame(78, 35, false, false, false, true, 1, false), 800);
        assertEquals(0f, motion.roll(800, false));
        motion.reset();
        assertFalse(motion.active());
    }

    @Test void curtainCoversBoardingAndTheTitleClearsBeforeTheForest() {
        assertEquals(1, SceneMotion.curtain(20));
        assertEquals(0, SceneMotion.curtain(40));
        assertEquals(1, SceneMotion.title(100));
        for (var tick : new int[]{400, 760, 1040, 1400, 1500}) {
            assertEquals(0, SceneMotion.curtain(tick));
            assertEquals(0, SceneMotion.title(tick));
        }
    }

    @Test void aNetworkPauseDoesNotLeaveTheCameraTiltedOrAdvanceTheConvoy() {
        var motion = new SceneMotion();
        motion.accept(frame(754, false), 0);
        assertNotEquals(0f, motion.roll(0, false));
        assertEquals(0f, motion.roll(300, false));
        assertEquals(754, motion.tick(300));
        assertTrue(motion.active());
    }
}
