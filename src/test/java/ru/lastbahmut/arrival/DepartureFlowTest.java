package ru.lastbahmut.arrival;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.*;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;
import ru.lastbahmut.arrival.station.StationPlan;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class DepartureFlowTest {
    private static final Gson JSON = new Gson();
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final Convoy.Manifest MANIFEST = new Convoy.Manifest(
            List.of(new Convoy.Crew(78, Convoy.Role.BUILDER), new Convoy.Crew(503, Convoy.Role.MEDIC),
                    new Convoy.Crew(91, Convoy.Role.SOLDIER), new Convoy.Crew(12, Convoy.Role.DRIVER)),
            List.of(55L, 67L));
    private static final List<Point> YARD = IntStream.range(0, 16)
            .mapToObj(i -> new Point(40.5 + i * 2, 87.5, 396.5)).toList();

    static class Front implements DepartureFlow.Front, Convoy.World {
        int charges, handovers, gates, radios;
        boolean stale, available = true, loaded = true, unloading = true;
        Convoy.Delivery received;

        public DepartureFlow.Preparation prepare(View party) {
            return new DepartureFlow.Preparation(party.operation(), party.plan() - (stale ? 1 : 0),
                    new Ready(true, true, true, true));
        }
        public Optional<Convoy.Manifest> reserve(Departure departure) {
            assertTrue(departure.members().stream().allMatch(Member::signed));
            if (!available) return Optional.empty();
            charges++;
            return Optional.of(MANIFEST);
        }
        public boolean openGate(long id) { gates++; return true; }
        public boolean move(int tick) { return loaded; }
        public List<Point> yard() { return YARD; }
        public boolean safe(Point point) { return YARD.contains(point); }
        public boolean accept(Convoy.Delivery delivery) {
            if (!unloading) return false;
            handovers++;
            received = delivery;
            return true;
        }
        public void cue(Convoy.Cue cue, Set<UUID> ids) {
            if (cue == Convoy.Cue.RADIO) radios += ids.size();
        }
    }

    private static DepartureFlow reload(DepartureFlow f) {
        return JSON.fromJson(JSON.toJson(f), DepartureFlow.class);
    }

    private static void sign(Contract c, UUID id, int index) {
        assertEquals(Result.JOINED, c.join(id, "soldier" + index));
        String kit = StationPlan.POINTS.stream().filter(p -> p.kind() == StationPlan.Kind.KIT)
                .skip(index % 9).findFirst().orElseThrow().id();
        View view = c.view(id);
        var fit = new Request(UUID.randomUUID(), view.operation(), view.version(), Action.KIT, kit, null);
        assertEquals(Result.KIT_SELECTED, c.apply(id, fit, true).result());
        var sign = new Request(UUID.randomUUID(), view.operation(), c.view(id).version(), Action.SIGN, kit, null);
        assertEquals(Result.SIGNED, c.apply(id, sign, true).result());
        assertTrue(c.apply(id, sign, true).replay());
        if (id.equals(c.view(id).leader())) assertTrue(c.lockProfile(view.plan()));
    }

    private static DepartureFlow countdown(Front front, int size) {
        var f = new DepartureFlow(432, Rules.defaults());
        for (int i = 0; i < size; i++) sign(f.station(), new UUID(0, i+1), i);
        front.stale = true;
        assertEquals(DepartureFlow.Event.NONE, f.tick(front));
        front.stale = false;
        assertEquals(DepartureFlow.Event.BELL, f.tick(front));
        for (int i = 1; i < 200; i++) {
            if (i == 52) f = reload(f);
            assertEquals(DepartureFlow.Event.NONE, f.tick(front));
        }
        assertEquals(1, f.station().view(FIRST).remaining());
        return f;
    }

    @ParameterizedTest @ValueSource(ints = {1, 2, 6, 12})
    void samePeopleAndPropertyAfterReloadAtEveryCut(int size) {
        var front = new Front();
        var f = countdown(front, size);
        assertEquals(DepartureFlow.Event.DEPARTURE, f.tick(front));
        var seats = Map.copyOf(f.convoy().seats());
        Set<UUID> present = new HashSet<>(seats.keySet());
        assertEquals(size, present.size());
        for (int i = 1; i <= 1500; i++) {
            if (i == 1120) present.remove(SECOND);
            if (i == 1499) front.unloading = false;
            f.convoy().advance(present, front);
            f.checkpoint();
            if (Set.of(100, 400, 760, 900, 1040, 1400, 1500).contains(i)) {
                f = reload(f);
                assertEquals(seats, f.convoy().seats());
                assertEquals(Math.min(i, 1499), f.convoy().tick());
                assertFalse(f.station().seen(FIRST));
                assertEquals(DepartureFlow.Event.NONE, f.tick(front));
            }
        }
        front.unloading = true;
        f.convoy().advance(present, front);
        f.checkpoint();
        f = reload(f);
        assertTrue(f.landed());
        assertFalse(f.frame(FIRST, true, present).active());
        assertTrue(f.station().seen(FIRST));
        assertFalse(f.station().seen(SECOND));
        assertEquals(front.received, f.convoy().delivery());
        assertEquals(seats.keySet(), front.received.players().keySet());
        assertEquals(MANIFEST, front.received.manifest());
        assertEquals(4, front.received.crew().size());
        assertEquals(size, front.radios);
        assertEquals(1, front.charges);
        assertEquals(1, front.gates);
        assertEquals(1, front.handovers);
        f.next(433, Rules.defaults());
        sign(f.station(), FIRST, 0);
        assertTrue(f.station().view(FIRST).canSkip());
        sign(f.station(), SECOND, 1);
        assertFalse(f.station().view(FIRST).canSkip());
    }

    @Test void crashImmediatelyAfterBroadcastCannotReplayTheOrder() {
        var front = new Front() {
            DepartureFlow flow;
            String saved;
            @Override public void beforeCue(Convoy.Cue cue) {
                if (cue == Convoy.Cue.RADIO) {
                    flow.checkpoint();
                    saved = JSON.toJson(flow);
                }
            }
        };
        front.flow = countdown(front, 2);
        front.flow.tick(front);
        var online = Set.of(FIRST, SECOND);
        for (int tick = 0; tick < Convoy.ORDER; tick++) front.flow.convoy().advance(online, front);
        assertEquals(2, front.radios);
        var resumed = JSON.fromJson(front.saved, DepartureFlow.class);
        assertEquals(Convoy.ORDER, resumed.convoy().tick());
        for (int tick = Convoy.ORDER; tick < Convoy.LENGTH; tick++) resumed.convoy().advance(online, front);
        resumed.checkpoint();
        assertTrue(resumed.landed());
        assertEquals(2, front.radios);
        assertEquals(1, front.handovers);
    }

    @Test void aFrozenDepartureNeedsAFreshQuoteAfterReload() {
        var front = new Front();
        var flow = countdown(front, 1);
        front.available = false;
        assertEquals(DepartureFlow.Event.BLOCKED, flow.tick(front));
        var departure = flow.station().departure().orElseThrow();
        var online = Set.of(FIRST);
        for (int attempt = 0; attempt < 2; attempt++) {
            flow = reload(flow);
            var frame = flow.frame(FIRST, false, online);
            var retry = new Request(UUID.randomUUID(), frame.departure(), frame.version(), Action.RECOVER, "", null);
            assertEquals(Result.RESUMED, flow.recover(FIRST, retry, online));
            front = new Front() {
                boolean quoted;
                @Override public DepartureFlow.Preparation prepare(View view) {
                    quoted = true;
                    return super.prepare(view);
                }
                @Override public Optional<Convoy.Manifest> reserve(Departure selected) {
                    assertTrue(quoted);
                    assertEquals(departure, selected);
                    return super.reserve(selected);
                }
            };
            front.stale = attempt == 0;
            assertEquals(front.stale ? DepartureFlow.Event.BLOCKED : DepartureFlow.Event.DEPARTURE, flow.tick(front));
            assertEquals(front.stale ? 0 : 1, front.charges);
        }
        assertEquals(DepartureFlow.Event.NONE, flow.tick(front));
        assertEquals(1, front.charges);
    }

    @Test void recoveryCannotAuthorizeTheNextStopOrSpendTwice() {
        var front = new Front();
        var f = countdown(front, 2);
        front.available = false;
        assertEquals(DepartureFlow.Event.BLOCKED, f.tick(front));
        var both = Set.of(FIRST, SECOND);
        var frame = f.frame(SECOND, false, both);
        assertFalse(frame.canRecover());
        var retry = new Request(UUID.randomUUID(), frame.departure(), frame.version(), Action.RECOVER, "", null);
        assertEquals(Result.LEADER_ONLY, f.recover(SECOND, retry, both));
        assertEquals(Result.RESUMED, f.recover(FIRST, retry, both));
        f = reload(f);
        front.available = true;
        assertEquals(DepartureFlow.Event.DEPARTURE, f.tick(front));
        front.loaded = false;
        for (int i = 0; i < 200; i++) f.convoy().advance(both, front);
        f.checkpoint();
        f = reload(f);
        assertEquals(Result.RESUMED, f.recover(FIRST, retry, both));
        assertTrue(f.convoy().blocked());
        assertTrue(f.frame(SECOND, false, Set.of(SECOND)).canRecover());
        assertEquals(1, front.charges);
    }
}
