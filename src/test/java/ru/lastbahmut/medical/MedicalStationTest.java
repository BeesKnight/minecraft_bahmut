package ru.lastbahmut.medical;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MedicalStationTest {
    private static void ticks(MedicalStation station, int n) {
        for (int i = 0; i < n; i++) station.tick(List.of());
    }

    @Test
    void aCompetingMedicCannotConsumeASecondBandage() {
        var station = new MedicalStation(1, 2, 2);
        assertTrue(station.down("a"));
        assertTrue(station.stabilize("a","medic", true));
        ticks(station,59);
        assertTrue(station.interrupt("medic"));
        assertEquals(2, station.bandages());
        ticks(station,481);
        assertTrue(station.stabilize("a","medic", true));
        assertFalse(station.stabilize("a","other", true));
        ticks(station,60);
        assertEquals(1, station.bandages());
        assertEquals(MedicalStation.State.STABLE, station.get("a").state());
        assertEquals(10200, station.get("a").deadline());
        assertFalse(station.stabilize("a","medic", true));
        assertTrue(station.revive("a","medic"));
        ticks(station,160);
        assertEquals(40, station.get("a").healthPercent());
        assertTrue(station.down("a"));
        assertTrue(station.stabilize("a","friend", false));
        ticks(station,100);
        assertFalse(station.revive("a","medic"));
    }

    @Test
    void arrivalOnDeadlineWinsAndTransportDoesNotExtendIt() {
        var station = new MedicalStation(1, 1, 0);
        station.admitToRoster("a", 160);
        assertFalse(station.carry("a",1));
        assertTrue(station.carry("a",2));
        assertTrue(station.board("a","wagon"));
        ticks(station,100);
        station.wreck("wagon");
        assertTrue(station.board("a","replacement"));
        assertEquals(160, station.get("a").deadline());
        ticks(station,59);
        station.tick(List.of("a"));
        assertEquals(MedicalStation.State.TREATMENT, station.get("a").state());
        ticks(station,1200);
        assertEquals(MedicalStation.State.ACTIVE, station.get("a").state());
        assertEquals(1, station.freeBeds());
    }

    @Test
    void lastBedGoesToMostUrgentPatientRegardlessOfOrder() {
        var station = new MedicalStation(1, 2, 0);
        station.admitToRoster("first", 1201);
        station.admitToRoster("second", 1);
        station.tick(List.of("first", "second", "first"));
        assertEquals(MedicalStation.State.TREATMENT, station.get("second").state());
        assertEquals(MedicalStation.State.QUEUED, station.get("first").state());
        ticks(station,1200);
        assertEquals(MedicalStation.State.TREATMENT, station.get("first").state());
        assertEquals(0, station.kits());
    }
}
