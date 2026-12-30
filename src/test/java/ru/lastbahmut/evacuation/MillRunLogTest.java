package ru.lastbahmut.evacuation;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MillRunLogTest {
    private static void run(MillSession session, MillRunLog log, int count, long start, long spacing) {
        for (int i = 0; i < count; i++) {
            session.tick();
            log.observe(session, start + spacing * i);
        }
    }

    @Test
    void delayedServerMeasuresRealElapsedTimeWithoutChangingTheScenario() {
        var log = new MillRunLog();
        var session = MillSession.create("normal", false);
        run(session, log, 2480, 0, 60_000_000L);
        assertEquals(2480, session.view().lastArrivalTick());
        assertEquals(2479L * 60_000_000L, log.elapsedNanos());
        var report = log.report(session);
        assertEquals(4, report.size());
        assertTrue(report.getFirst().contains("124.00 с"));
        assertTrue(report.getFirst().contains("148.74 с"));
        assertTrue(report.get(1).contains("в пути 72.00 с"));
        assertTrue(report.getLast().contains("такт 2480"));
        assertEquals(20, log.entries().stream().filter(line -> line.contains("ящиков на борту")).count());
        assertEquals(6, log.entries().stream().filter(line -> line.contains("На койке")).count());
        assertEquals(1, log.entries().stream().filter(line -> line.contains("Орудие погружено")).count());
    }

    @Test
    void pauseAndRestoreExcludeOfflineTimeAndDoNotDuplicateTransfers() {
        var log = new MillRunLog();
        var session = MillSession.create("break-bridge", true);
        run(session, log, 800, 0, 50_000_000L);
        log.pause();
        run(session, log, 100, 90_000_000_000L, 50_000_000L);
        var gson = new Gson();
        var resumed = gson.fromJson(gson.toJson(log), MillRunLog.class);
        session = MillSession.load(session.save());
        run(session, resumed, 2700, 500_000_000_000L, 50_000_000L);
        assertEquals(3597 * 50_000_000L, resumed.elapsedNanos());
        assertEquals(1, resumed.entries().stream().filter(s -> s.contains("Разворот к развилке")).count());
        assertEquals(1, resumed.entries().stream().filter(s -> s.contains("Пролёт моста разрушен")).count());
        assertEquals(17, resumed.entries().stream().filter(line -> line.contains("ящиков на борту")).count());
        assertEquals(2, resumed.entries().stream().filter(line -> line.contains("Выезд")).count());
        assertEquals(2, resumed.entries().stream().filter(line -> line.contains("У госпиталя")).count());
        assertTrue(resumed.report(session).getLast().contains("3600"));
        var before = resumed.entries();
        resumed.observe(session, 700_000_000_000L);
        assertEquals(before, resumed.entries());
    }

    @Test
    void oldSessionsHaveNoFabricatedMeasurements() {
        var session = MillSession.create("normal", true);
        session.advance(2000);
        var log = new MillRunLog();
        log.observe(session, 123456);
        assertTrue(log.report(session).getFirst().contains("с такта 2000"));
        assertTrue(log.report(session).get(2).contains("— → —"));
        assertTrue(log.entries().getFirst().contains(" / —"));
    }

    @Test
    void manualOrdersKeepRealManifestAndTheLogIsBounded() {
        var session = MillSession.create("normal", false);
        var log = new MillRunLog();
        run(session, log, 400, 0, 50_000_000L);
        assertTrue(session.setPriority("stone"));
        run(session, log, 40, 20_000_000_000L, 50_000_000L);
        assertTrue(log.entries().stream().anyMatch(line -> line.contains("Камень №1")));
        for (int i = 0; i < 80; i++) {
            assertTrue(session.cancel());
            assertTrue(session.resume());
        }
        assertTrue(session.urgentExit());
        run(session, log, 1, 23_000_000_000L, 50_000_000L);
        assertEquals(96, log.entries().size());
        assertTrue(log.entries().getLast().contains("ящиков 2"));
        assertThrows(UnsupportedOperationException.class, () -> log.entries().clear());
    }
}
