package ru.lastbahmut.campaign.settlement;

import com.google.gson.Gson;
import java.util.List;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IncidentsTest {
    @Test void simultaneousCausesRetainIdentityThroughMovementReloadAndExpiry() {
        var causes = Arrays.stream(Incidents.Kind.values())
                .map(kind -> new Incidents.Cause(kind, 1, 25, 30)).toList();
        var events = new Incidents();
        events.observe(20, causes);
        assertEquals(8, events.active().size());
        var first = events.active().getFirst();
        events.observe(40, causes.stream().map(c -> new Incidents.Cause(c.kind(), 1, 35, 40)).toList());
        assertEquals(first.id(), events.active().getFirst().id());
        assertEquals(first.until(), events.active().getFirst().until());
        assertEquals(35, events.active().getFirst().cause().x());
        var codec = new Gson();
        events = codec.fromJson(codec.toJson(events), Incidents.class);
        events.validate(40);
        events.observe(60, List.of(causes.getFirst()));
        assertEquals(7, events.history().size());
        assertTrue(events.history().stream().allMatch(e -> e.result() == Incidents.Result.CLEARED));
        events.observe(first.until(), List.of(causes.getFirst()));
        assertTrue(events.active().isEmpty());
        assertEquals(Incidents.Result.EXPIRED, events.history().getLast().result());
        events.observe(first.until() + 20, List.of(causes.getFirst()));
        assertTrue(events.active().isEmpty());
        events.observe(first.until() + 40, List.of());
        events.observe(first.until() + 60, List.of(causes.getFirst()));
        assertEquals(9, events.active().getFirst().id());
        events.validate(first.until() + 60);
    }
}
