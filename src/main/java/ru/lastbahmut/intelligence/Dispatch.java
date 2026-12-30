package ru.lastbahmut.intelligence;

import java.util.*;

/** Local observation, pigeon flight, receipt, then manual publication. Dead reckoning is never refreshed. */
public final class Dispatch {
    public record Spot(String author, String label, int x, int z, long seen, long expires, long arrival) {}
    private final List<Spot> mail = new ArrayList<>();
    private final List<Spot> shared = new ArrayList<>();
    public boolean send(String author, String label, int x, int z, long tick, double distance, boolean storm) {
        if (mail.stream().filter(m -> m.author.equals(author) && m.arrival > tick).count() >= 4) return false;
        int duration = switch (label) { case "Батарея" -> 600; case "Обоз" -> 300; default -> 120; };
        long arrival = tick + Math.max(1, (long)Math.ceil(20 * distance / (storm ? 8 : 12)));
        if (mail.size() >= 64) return false;
        mail.add(new Spot(author, label, x, z, tick, tick + duration * 20L, arrival));
        return true;
    }
    public int received(long now) { return (int)mail.stream().filter(m -> m.arrival <= now && m.expires > now).count(); }
    public int publish(long now) {
        prune(now);
        int n = 0;
        for (Iterator<Spot> it = mail.iterator(); it.hasNext();) {
            Spot m = it.next();
            if (m.arrival > now) continue;
            it.remove();
            if (shared.stream().anyMatch(o -> same(o, m) && o.seen >= m.seen)) continue;
            shared.removeIf(o -> same(o, m));
            if (shared.size() >= 64) shared.removeFirst();
            shared.add(m);
            n++;
        }
        return n;
    }
    private static boolean same(Spot a, Spot b) {
        return a.label.equals(b.label) && a.x == b.x && a.z == b.z;
    }
    public void prune(long now) {
        mail.removeIf(m -> m.expires <= now);
        shared.removeIf(m -> m.expires + 1200 <= now);
    }
    public List<Spot> visible(String who, long now) {
        List<Spot> out = new ArrayList<>(shared);
        mail.stream().filter(m -> m.author.equals(who) && m.expires > now).forEach(out::add);
        return List.copyOf(out);
    }
}
