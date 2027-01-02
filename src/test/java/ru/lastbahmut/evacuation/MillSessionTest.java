package ru.lastbahmut.evacuation;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.logistics.CargoLedger.Kind;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

class MillSessionTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void replayFixturesOnBothSides(boolean mobs) throws IOException {
        var fixture = JsonParser.parseString(Files.readString(Path.of("scenarios/mill-v1.json"))).getAsJsonObject();
        var map = BattleMap.load("mill");
        assertEquals(map.version(), fixture.get("mapVersion").getAsInt());
        assertEquals(map.seed(), fixture.get("seed").getAsLong());
        for (var object : fixture.getAsJsonArray("runs")) {
            var row = object.getAsJsonObject();
            String scenario = row.get("scenario").getAsString();
            var session = MillSession.create(scenario, mobs);
            assertEquals(2480, session.view().estimatedLastTick());
            session.advance(517);
            var replay = MillSession.load(session.save());
            session.advance(283);
            replay.advance(283);
            assertEquals(session.view(), replay.view());
            assertEquals(11, replay.view().wagons().getFirst().boxes());
            replay = MillSession.load(replay.save());
            replay.advance(5000);
            session.advance(5000);
            var view = replay.view();
            assertEquals(view, session.view());
            assertEquals(mobs, view.mobs());
            assertTrue(view.finished());
            var outcome = replay.outcome();
            assertEquals(view.saved(), outcome.admitted().size());
            assertEquals(view.died(), outcome.fatalities().size());
            assertEquals(view.gunDelivered(), outcome.gunDelivered());
            assertEquals(view.gunDelivered() ? 1 : 0, outcome.gunsDelivered());
            assertEquals(28, outcome.delivered().size() + outcome.left().size());
            assertEquals(outcome, MillSession.load(replay.save()).outcome());
            assertEquals(row.get("saved").getAsInt(), view.saved());
            assertEquals(0, view.died());
            assertEquals(row.get("boxes").getAsInt(), view.boxesDelivered());
            assertEquals(row.get("left").getAsInt(), view.boxesLeft());
            assertEquals(row.get("gun").getAsBoolean(), view.gunDelivered());
            assertEquals(row.get("lastAdmission").getAsInt(), view.lastArrivalTick());
            for (var wagon : view.wagons()) {
                assertEquals(row.get("depart" + wagon.id()).getAsInt(), wagon.departureTick());
                assertEquals(row.get("ward" + wagon.id()).getAsInt(), wagon.arrivalTick());
                assertEquals(0, wagon.boxes() + wagon.patients());
                assertEquals(408, wagon.z());
                assertEquals(224, wagon.x());
            }
            assertEquals(view.tick(), view.lastArrivalTick());
            assertEquals(view, MillSession.load(replay.save()).view());
        }
    }

    @Test
    void closingEntryDoesNotBreakTheBridgeBehindIt() {
        var session = MillSession.create("close-entry", false);
        session.advance(800);
        assertTrue(session.view().entryClosed());
        assertFalse(session.view().bridgeBroken());
        var b = session.view().wagons().getLast();
        assertFalse(b.detour());
        assertEquals(60, b.z());
        session.tick();
        assertEquals(60.3, session.view().wagons().getLast().z(), 0.0001);
        assertFalse(session.closeEntry());
        assertTrue(session.breakBridge());
        session.tick();
        assertEquals(60, session.view().wagons().getLast().z());
        assertTrue(session.repairBridge());
        assertTrue(session.view().entryClosed());
    }

    @Test
    void physicalBreakSendsDepartedWagonBackToTheJunction() {
        var session = MillSession.create("break-bridge", false);
        session.advance(800);
        assertTrue(session.view().bridgeBroken());
        assertEquals("RETURNING", session.view().wagons().getLast().state());
        session.advance(40);
        assertEquals(48, session.view().wagons().getLast().z());
        session.advance(600);
        assertEquals(44, session.view().wagons().getLast().x());
        assertEquals(48, session.view().wagons().getLast().z());
        session.advance(1200);
        assertEquals(408, session.view().wagons().getLast().z());
    }

    @Test
    void collapseOnSpanWaitsForRepairWhileCrossedWagonKeepsItsRoute() {
        var session = MillSession.create("normal", true);
        session.advance(68 * 20);
        assertTrue(session.breakBridge());
        assertEquals("WAITING", session.view().wagons().getLast().state());
        assertEquals(-1, session.view().wagons().getLast().etaTick());
        session.advance(2 * 20);
        assertEquals(228, session.view().wagons().getLast().z());
        assertTrue(session.repairBridge());
        session.advance(2 * 20);
        assertTrue(session.breakBridge());
        assertFalse(session.view().wagons().getLast().detour());
        assertEquals(2000, session.view().wagons().getLast().etaTick());
    }

    @Test
    void losingRadioDoesNotCancelConfirmedOrders() {
        var session = MillSession.create("close-entry", false);
        assertTrue(session.setRadio(false));
        assertFalse(session.setCover(false));
        assertFalse(session.urgentExit());
        session.advance(5000);
        assertEquals(6, session.view().saved());
        assertEquals(17, session.view().boxesDelivered());
        assertFalse(session.view().cover());
    }

    @Test
    void cancelledOrderReleasesOnlyUnloadedCargo() {
        var session = MillSession.create("normal", false);
        session.advance(39 * 20);
        assertTrue(session.cancel());
        assertTrue(session.contents("yard").stream().allMatch(c -> c.booking() == null));
        int left = session.view().boxesLeft();
        session.advance(50);
        assertEquals(left, session.view().boxesLeft());
        assertEquals("WAITING", session.view().wagons().getFirst().state());
        assertTrue(session.view().wagons().getLast().z() > 60);
        assertTrue(session.resume());
        session.advance(5000);
        assertEquals(20, session.view().boxesDelivered());
        assertEquals(6, session.view().saved());
    }

    @Test
    void noLoadingAfterUrgentDeparture() {
        var session = MillSession.create("normal", true);
        session.advance(6 * 20);
        assertTrue(session.urgentExit());
        assertFalse(session.urgentExit());
        session.advance(5000);
        assertEquals(2, session.view().saved());
        assertEquals(4, session.view().died());
        assertEquals(27, session.view().boxesLeft());
        assertFalse(session.view().gunDelivered());
    }

    @Test
    void stretcherTeamFollowsOnePatientAcrossLoadAndUnload() {
        var session = MillSession.create("normal", false);
        session.advance(60);
        assertEquals(new MillSession.Handling("A0", false, .5), session.handling("A"));
        assertTrue(session.cancel());
        assertNull(session.handling("A"));
        session.advance(30);
        assertTrue(session.resume());
        session.advance(120);
        assertEquals("A1", session.handling("A").patient());
        session.advance(240);
        assertNull(session.handling("A"));
        assertEquals(3, session.view().wagons().getFirst().patients());
        int arrival = session.view().wagons().getFirst().etaTick();
        session.advance(Math.toIntExact(arrival - session.view().tick()) + 60);
        assertEquals(new MillSession.Handling("A0", true, .5), session.handling("A"));
        var copy = MillSession.load(session.save());
        copy.advance(60);
        assertEquals("A1", copy.handling("A").patient());
        assertEquals(arrival + 120, copy.patients().getFirst().admittedAt());
    }

    @Test
    void emptyDepartureDoesNotPredictAnyAdmissions() {
        var session = MillSession.create("normal", false);
        assertTrue(session.urgentExit());
        assertEquals(-1, session.view().estimatedLastTick());
        session.advance(5000);
        assertEquals(6, session.view().died());
        assertEquals(-1, session.view().lastArrivalTick());
    }

    @Test
    void planUsesActualFreeSlotsAndRejectsStaleConfirmation() {
        var session = MillSession.create("normal", false);
        var plan = session.propose(12, "STONE");
        assertNotNull(plan);
        assertNull(session.propose(21, "STONE"));
        assertTrue(session.contents("yard").stream().noneMatch(c -> c.kind() == Kind.STONE && c.booking() != null));
        assertTrue(session.commit(plan));
        assertFalse(session.commit(plan));
        assertFalse(session.setBoxLimit(21));
        session.advance(32 * 20);
        assertFalse(session.setBoxLimit(0));
        session.advance(5000);
        assertEquals(12, session.view().boxesDelivered());
        assertEquals(7, session.contents("ward").stream().filter(c -> c.kind() == Kind.STONE).count());
    }

    @Test
    void malformedAndInconsistentSavesAreRefused() {
        var session = MillSession.create("normal", false);
        assertTrue(session.setBoxLimit(13));
        session.advance(80);
        String data = session.save();
        assertThrows(IllegalArgumentException.class, () -> MillSession.load("[]"));
        assertThrows(IllegalArgumentException.class, () -> MillSession.load(data.replace("\"schema\":1", "\"schema\":2")));
        assertThrows(IllegalArgumentException.class, () -> MillSession.load(data.replace("\"boxLimit\":13", "\"boxLimit\":8")));
        assertThrows(IllegalArgumentException.class, () -> MillSession.load(data.replace("\"at\":0", "\"at\":90000")));
    }

    @Test
    void variedManualInterventionsDoNotDuplicateBatchesOrPatients() {
        var random = new Random(4107);
        for (int run = 0; run < 40; run++) {
            var session = MillSession.create("normal", run % 2 == 0);
            for (int step = 0; step < 30; step++) {
                session.advance(random.nextInt(90));
                switch (random.nextInt(10)) {
                    case 0 -> session.setBoxLimit(random.nextInt(21));
                    case 1 -> session.depart("B");
                    case 2 -> session.closeEntry();
                    case 3 -> session.breakBridge();
                    case 4 -> session.resume();
                    case 5 -> session.repairBridge();
                    case 6 -> session.cancel();
                    case 7 -> session.setRadio(random.nextBoolean());
                    case 8 -> session.setPriority("SHELLS");
                    default -> session.setCover(false);
                }
            }
            var replay = MillSession.load(session.save());
            session.advance(8000);
            replay.advance(8000);
            assertEquals(session.view(), replay.view());
            assertEquals(6, session.view().saved() + session.view().died());
            assertTrue(session.view().finished());
            assertEquals(28, Stream.of("A", "B", "ward", "yard").flatMap(h -> session.contents(h).stream())
                    .map(c -> c.id()).distinct().count());
            assertEquals(6, session.patients().size());
        }
    }
}
