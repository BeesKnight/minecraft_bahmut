package ru.lastbahmut.platform;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.evacuation.MillSession;

import static org.junit.jupiter.api.Assertions.*;

class MillSceneTest {
    private static void watch(MillScene.State scene, MillSession mill, int ticks,
                              boolean attackers, boolean defenders) {
        for (int i = 0; i < ticks; i += 5) {
            mill.advance(5);
            scene.observeGate(mill, attackers, defenders);
        }
    }

    @Test
    void gateRequiresUncontestedPresenceAndCanBeRecovered() {
        var scene = new MillScene.State();
        var mill = MillSession.create("normal", true);
        watch(scene, mill, 35, true, false);
        assertFalse(mill.view().entryClosed());
        watch(scene, mill, 5, true, true);
        watch(scene, mill, 35, true, false);
        assertFalse(mill.view().entryClosed());

        var gson = new Gson();
        scene = gson.fromJson(gson.toJson(scene), MillScene.State.class);
        mill = MillSession.load(mill.save());
        watch(scene, mill, 5, true, false);
        assertTrue(scene.occupied);
        assertTrue(mill.view().entryClosed());
        watch(scene, mill, 95, false, true);
        assertTrue(mill.view().entryClosed());
        watch(scene, mill, 5, false, true);
        assertFalse(scene.occupied);
        assertFalse(mill.view().entryClosed());
        assertEquals(2, scene.log.size());
        mill.advance(5000);
        assertEquals(2480, mill.view().lastArrivalTick());
    }

    @Test
    void breakthroughReroutesLoadingWagonWithoutMovingTheOneInTransit() {
        var scene = new MillScene.State();
        var mill = MillSession.create("normal", false);
        mill.advance(760);
        watch(scene, mill, 40, true, false);
        assertTrue(mill.view().wagons().getFirst().detour());
        assertFalse(mill.view().wagons().getLast().detour());
        watch(scene, mill, 100, false, true);
        assertTrue(mill.view().wagons().getFirst().detour());
        mill.advance(5000);
        assertEquals(3560, mill.view().lastArrivalTick());
        assertEquals(17, mill.view().boxesDelivered());
    }

    @Test
    void recaptureCannotReopenAnEntryClosedByScript() {
        var scene = new MillScene.State();
        var mill = MillSession.create("close-entry", false);
        mill.advance(800);
        watch(scene, mill, 60, true, false);
        watch(scene, mill, 100, false, true);
        assertFalse(scene.occupied);
        assertTrue(mill.view().entryClosed());
    }
}
