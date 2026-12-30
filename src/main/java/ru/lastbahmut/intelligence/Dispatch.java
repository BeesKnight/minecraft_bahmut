package ru.lastbahmut.intelligence;

import java.util.*;

/** Server clock only. Observations, letters in flight, the HQ inbox and published copies are distinct. */
public final class Dispatch {
    private static final long FADE = 1200;
    private static final int CAPACITY = 64;
    public record Spot(String author, String label, int x, int z, long seen, long expires, long arrival,
                       long id, String target, String note) {
        public Spot {
            if (target == null) target = "";
            if (note == null) note = "";
        }
        public Spot(String author, String label, int x, int z, long seen, long expires, long arrival) {
            this(author,label,x,z,seen,expires,arrival,0,"","");
        }
        private Spot copy(long number, long when, String text) {
            return new Spot(author,label,x,z,seen,expires,when,number,target,text);
        }
        private boolean faded(long now) { return now >= expires && now - expires >= FADE; }
    }

    private record Flight(String author, List<Spot> copies, long arrival, long duration, long home) {}
    private final List<Spot> mail = new ArrayList<>();
    private final List<Spot> shared = new ArrayList<>();
    private final List<Spot> journal = new ArrayList<>();
    private final List<Flight> flights = new ArrayList<>();
    private long next = 1;
    public final transient Observation focus = new Observation();

    public static long lifetime(String label) {
        return switch (label) {
            case "Со слов" -> 0;
            case "Командир" -> 180 * 20L;
            case "Генерал", "Обоз" -> 300 * 20L;
            case "Батарея" -> 600 * 20L;
            case "Лагерь", "Штаб" -> 1200 * 20L;
            case "Бункер" -> Long.MAX_VALUE;
            default -> 120 * 20L;
        };
    }

    private Spot create(String author, String target, String label, int x, int z, long now, long arrival) {
        long ttl = lifetime(label);
        return new Spot(author,label,x,z,now,ttl == Long.MAX_VALUE ? ttl : now + ttl,arrival,next++,target,"");
    }

    public Spot record(String author, String target, String label, int x, int z, long tick) {
        Spot s = create(author,target,label,x,z,tick,-1);
        journal.removeIf(old -> old.author.equals(author) && same(old,s));
        if (journal.stream().filter(old -> old.author.equals(author)).count() >= 24)
            journal.remove(journal.stream().filter(old -> old.author.equals(author)).findFirst().orElseThrow());
        journal.add(s);
        return s;
    }

    private static long journey(double distance, boolean storm) {
        if (!Double.isFinite(distance) || distance < 0) throw new IllegalArgumentException("Invalid distance");
        return Math.max(1, (long)Math.ceil(20 * distance / (storm ? 8 : 12)));
    }

    /** Legacy direct-send API. Saves made before flights also contain timed copies in mail. */
    public boolean send(String author, String label, int x, int z, long tick, double distance, boolean storm) {
        if (available(author,tick) <= 0 || reserved() >= CAPACITY) return false;
        mail.add(create(author,"",label,x,z,tick,tick + journey(distance,storm)));
        return true;
    }

    private int reserved() {
        return mail.size() + flights.stream().mapToInt(f -> f.copies.size()).sum();
    }

    public int available(String author, long now) {
        long away = flights.stream().filter(f -> f.author.equals(author) && (f.home == 0 || f.home > now)).count();
        long legacy = mail.stream().filter(s -> s.author.equals(author) && s.arrival > now).count();
        return Math.max(0,4 - (int)(away + legacy));
    }

    public List<Spot> personal(String author, long now) {
        return journal.stream().filter(s -> s.author.equals(author) && !s.faded(now)).toList();
    }

    /** Either every requested personal mark goes on one bird or none is consumed. */
    public int dispatch(String author, Set<Long> selected, String note, long now, double distance, boolean storm) {
        if (note.length() > 80 || note.indexOf('§') >= 0 || note.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Комментарий до 80 символов без кодов цвета.");
        if (available(author,now) <= 0) throw new IllegalArgumentException("Все четыре голубя в пути.");
        List<Spot> copies = new ArrayList<>();
        long duration = journey(distance,storm);
        for (Spot s : journal.reversed()) {
            if (!s.author.equals(author) || s.arrival >= 0 || s.expires <= now) continue;
            if (selected.isEmpty() || selected.contains(s.id)) copies.add(s.copy(s.id,now + duration,note));
            if (selected.isEmpty()) break;
        }
        if (copies.isEmpty() || !selected.isEmpty() && copies.size() != selected.size())
            throw new IllegalArgumentException("Нужны свежие личные метки, ещё не отправленные в штаб.");
        if (copies.size() + reserved() > CAPACITY) throw new IllegalArgumentException("Почта штаба переполнена.");
        for (Spot s : copies) journal.set(indexOf(s.id),s);
        flights.add(new Flight(author,copies,now + duration,duration,0));
        return copies.size();
    }

    private int indexOf(long id) {
        for (int i = 0; i < journal.size(); i++) if (journal.get(i).id == id) return i;
        throw new IllegalStateException("Missing personal observation");
    }

    /** An unstaffed loft holds the bird and its letter. The return flight starts on receipt. */
    public int tick(long now, boolean staffed) {
        int delivered = 0;
        for (var it = flights.listIterator(); it.hasNext();) {
            var f = it.next();
            if (f.home > 0) {
                if (f.home <= now) it.remove();
            } else if (f.arrival <= now && staffed) {
                for (Spot s : f.copies) if (!s.faded(now)) {
                    mail.add(s.copy(s.id,now,s.note));
                    delivered++;
                }
                it.set(new Flight(f.author,List.of(),f.arrival,f.duration,now + f.duration));
            }
        }
        if (now % 20 == 0) prune(now);
        return delivered;
    }

    public String status(Spot s, long now) {
        if (now >= s.expires) return s.label.equals("Со слов") ? "Со слов" : "Устарело";
        if (s.arrival < 0) return "Личная";
        for (Flight f : flights) for (Spot pending : f.copies) if (s.id == pending.id)
            return now < f.arrival ? "В пути " + ((f.arrival - now + 19) / 20) + " с" : "Ждёт штаб";
        return shared.stream().anyMatch(p -> same(s,p) && p.seen >= s.seen) ? "На карте" : "Доставлено";
    }

    public List<Spot> inbox(long now) {
        // Old serialized letters had no number. Give them one once, retaining seen/arrival.
        mail.replaceAll(s -> s.id == 0 ? s.copy(next++,s.arrival,s.note) : s);
        return mail.stream().filter(s -> s.arrival <= now && !s.faded(now)).toList();
    }

    public int received(long now) {
        return (int)mail.stream().filter(s -> s.arrival <= now && s.expires > now).count();
    }

    public int publish(long now) { return publish(now,Set.of()).size(); }

    public List<Spot> publish(long now, Set<Long> selected) {
        prune(now);
        List<Spot> ready = inbox(now).stream().filter(s -> s.expires > now &&
                (selected.isEmpty() || selected.contains(s.id))).toList();
        if (!selected.isEmpty() && ready.size() != selected.size())
            throw new IllegalArgumentException("Номер отсутствует среди свежих доставленных меток.");
        List<Spot> changed = new ArrayList<>();
        for (Spot s : ready) {
            mail.remove(s);
            if (shared.stream().anyMatch(old -> same(old,s) && old.seen >= s.seen)) continue;
            shared.removeIf(old -> same(old,s));
            changed.removeIf(old -> same(old,s));
            if (shared.size() >= CAPACITY) shared.removeFirst();
            shared.add(s);
            changed.add(s);
        }
        return List.copyOf(changed);
    }

    private static boolean same(Spot a, Spot b) {
        if (!a.target.isEmpty() && !b.target.isEmpty()) return a.target.equals(b.target);
        return a.label.equals(b.label) && a.x == b.x && a.z == b.z;
    }

    public void prune(long now) {
        mail.removeIf(s -> s.faded(now));
        shared.removeIf(s -> s.faded(now));
        journal.removeIf(s -> s.faded(now));
    }

    public List<Spot> visible(String who, long now) {
        List<Spot> out = new ArrayList<>();
        for (Spot s : shared) if (!s.faded(now)) out.add(s);
        for (Spot s : mail) if (s.author.equals(who) && !s.faded(now)) merge(out,s);
        for (Spot s : personal(who,now)) merge(out,s);
        return List.copyOf(out);
    }

    private static void merge(List<Spot> out, Spot s) {
        if (out.stream().anyMatch(old -> same(old,s) && old.seen >= s.seen)) return;
        out.removeIf(old -> same(old,s));
        out.add(s);
    }
}
