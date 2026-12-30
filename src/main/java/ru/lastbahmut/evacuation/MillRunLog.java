package ru.lastbahmut.evacuation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Records the moment the server observed each transfer. Wall time is passed in by the adapter.
 * The deterministic session never reads this data and therefore cannot branch on system lag.
 */
public final class MillRunLog {
    private static final int CAPACITY = 96;
    private static final long UNKNOWN = -1;
    private final List<String> entries = new ArrayList<>();
    private final long[] departure = {UNKNOWN, UNKNOWN};
    private final long[] arrival = {UNKNOWN, UNKNOWN};
    private long admitted = UNKNOWN;
    private long elapsedNanos;
    private long firstTick = UNKNOWN;
    private long previousTick = UNKNOWN;
    private int consumed;

    // Absolute nanoTime has meaning only within the running JVM and must never cross a save boundary.
    private transient long baseline;
    private transient boolean measuring;

    public void pause() { measuring = false; }

    /** Called once per active server tick, after both the simulation and local gate checks. */
    public void observe(MillSession session, long nowNanos) {
        long tick = session.time();
        if (previousTick > tick || consumed > session.transferCount())
            throw new IllegalStateException("Mill log and state do not belong to the same checkpoint");
        if (firstTick == UNKNOWN) firstTick = tick;
        if (measuring && tick > previousTick) elapsedNanos += Math.max(0, nowNanos - baseline);
        if (!measuring || tick > previousTick) baseline = nowNanos;
        measuring = true;
        while (consumed < session.transferCount()) {
            var event = session.transfer(consumed++);
            // Old saves may predate the recorder. Do not invent historical timestamps.
            long time = event.tick() < firstTick || event.tick() < tick - 1 ? UNKNOWN : elapsedNanos;
            switch (event.stage()) {
                case DEPART -> departure[index(event.wagon())] = time;
                case ARRIVE -> arrival[index(event.wagon())] = time;
                case ADMIT -> admitted = time;
                default -> { }
            }
            String label = event.wagon().isEmpty() ? "" : event.wagon() + " · ";
            if (entries.size() == CAPACITY) entries.removeFirst();
            entries.add("Такт " + event.tick() + " / " + seconds(time) + " · " + label + event.detail());
        }
        previousTick = tick;
    }

    private static int index(String wagon) {
        return switch (wagon) {
            case "A" -> 0;
            case "B" -> 1;
            default -> throw new IllegalArgumentException("Unknown wagon: " + wagon);
        };
    }

    private static String seconds(long nanos) {
        return nanos == UNKNOWN ? "—" : String.format(Locale.ROOT, "%.2f с", nanos / 1_000_000_000.0);
    }

    private static String ticks(long ticks) {
        return ticks < 0 ? "—" : seconds(ticks * 50_000_000L);
    }

    /** Times are cumulative except for the trip duration. Missing measurements stay blank. */
    public List<String> report(MillSession session) {
        var view = session.view();
        var rows = new ArrayList<String>(4);
        String scope = firstTick > 1 ? "Замер с такта " + firstTick : "Замер";
        rows.add("По тактам " + ticks(view.tick()) + " · " + scope + " " + seconds(firstTick < 0 ? UNKNOWN : elapsedNanos));
        for (var wagon : view.wagons()) {
            int i = index(wagon.id());
            long duration = departure[i] < 0 || arrival[i] < 0 ? UNKNOWN : arrival[i] - departure[i];
            rows.add(wagon.id() + " · " + seconds(departure[i]) + " → " + seconds(arrival[i])
                    + " · в пути " + seconds(duration));
        }
        rows.add("Последняя койка · такт " + (view.lastArrivalTick() < 0 ? "—" : view.lastArrivalTick())
                + " · замер " + seconds(admitted));
        return List.copyOf(rows);
    }

    public List<String> entries() { return List.copyOf(entries); }
    long elapsedNanos() { return elapsedNanos; }
}
