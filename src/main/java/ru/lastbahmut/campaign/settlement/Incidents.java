package ru.lastbahmut.campaign.settlement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import ru.lastbahmut.campaign.Profile;

/** One opening per observed episode. A persistent deficit cannot renew its own deadline. */
public final class Incidents {
    public enum Kind {
        PATROL, LINK, CART, ISOLATED, BANDAGES, CARGO, BLIZZARD, WORKSHOP
    }
    public enum Result { OPEN, CLEARED, EXPIRED }
    public record Cause(Kind kind, long source, int x, int z) {
        private Origin origin() { return new Origin(kind, source); }
    }
    private record Origin(Kind kind, long source) {}
    public record Event(long id, Cause cause, long start, long until, Result result) {}
    private static final long DURATION = 90L * Profile.SECOND;
    private static final int CAPACITY = 128;
    private final Map<Long,Event> current = new LinkedHashMap<>();
    private final List<Event> history = new ArrayList<>();
    private long sequence;

    public List<Event> active() {
        return current.values().stream().filter(e -> e.result == Result.OPEN).toList();
    }

    public List<Event> history() { return List.copyOf(history); }

    /** Observations must be a complete snapshot, including problems nobody has taken. */
    public List<Event> observe(long time, List<Cause> observations) {
        var seen = new LinkedHashMap<Origin, Cause>();
        var closedEvents = new ArrayList<Event>();
        for (var cause : observations) seen.put(cause.origin(), cause);
        for (var e : List.copyOf(current.values())) {
            var cause = seen.remove(e.cause.origin());
            boolean live = cause != null;
            if (e.result == Result.OPEN && (!live || time >= e.until)) {
                var closed = new Event(e.id, live ? cause : e.cause, e.start, e.until,
                        time >= e.until ? Result.EXPIRED : Result.CLEARED);
                if (history.size() == CAPACITY) history.removeFirst();
                history.add(closed);
                closedEvents.add(closed);
                current.put(e.id, closed);
            } else if (live && e.result == Result.OPEN && !cause.equals(e.cause)) {
                current.put(e.id, new Event(e.id, cause, e.start, e.until, e.result));
            }
            if (!live) current.remove(e.id);
        }
        for (var cause : seen.values()) {
            var event = new Event(++sequence, cause, time, time + DURATION, Result.OPEN);
            current.put(event.id, event);
        }
        return List.copyOf(closedEvents);
    }

    void validate(long time) {
        if (sequence < 0 || sequence == Long.MAX_VALUE || history.size() > CAPACITY)
            throw new IllegalArgumentException("Invalid incident ledger");
        var origins = new HashSet<Origin>();
        var ids = new HashSet<Long>();
        for (var item : current.entrySet()) {
            var event = item.getValue();
            validate(event, time);
            if (item.getKey() != event.id || event.result == Result.CLEARED || !origins.add(event.cause.origin())
                    || event.result == Result.OPEN && event.until < time
                    || event.result == Result.EXPIRED && event.until > time) invalid();
        }
        for (var event : history) {
            validate(event, time);
            if (event.result == Result.OPEN || !ids.add(event.id)
                    || event.result == Result.EXPIRED && event.until > time
                    || event.result == Result.CLEARED && current.containsKey(event.id)) invalid();
            if (event.result == Result.EXPIRED && current.containsKey(event.id)
                    && !event.equals(current.get(event.id))) invalid();
        }
    }

    private void validate(Event e, long time) {
        if (e == null || e.id <= 0 || e.id > sequence || e.cause == null || e.cause.kind == null
                || e.cause.source <= 0 || e.cause.x < 0 || e.cause.z < 0 || e.start < 0
                || e.start > time || e.until != e.start + DURATION || e.result == null) invalid();
    }

    private static void invalid() { throw new IllegalArgumentException("Invalid settlement incident"); }
}
