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
        public boolean observed() {
            if (target.startsWith("word:") || label == null) return false;
            return switch (label) {
                case "Пехота", "Обоз", "Командир", "Генерал", "Пушка", "Батарея", "Штаб",
                        "Башня перевала", "Лагерь", "Бункер" -> true;
                default -> false;
            };
        }
        public boolean confirmed(long now) {
            return seen<=now && now<expires && observed();
        }
        private boolean faded(long now) { return now >= expires && now - expires >= FADE; }
    }

    private record Flight(String author, List<Spot> copies, long arrival, long duration, long home) {}
    private final List<Spot> mail = new ArrayList<>();
    private final List<Spot> shared = new ArrayList<>();
    private final List<Spot> journal = new ArrayList<>();
    private final List<Flight> flights = new ArrayList<>();
    // Keep the original root lists as the starting HQ so old worlds need no schema migration.
    private final Map<Integer,List<Spot>> fieldMail = new HashMap<>();
    private final Map<Integer,List<Spot>> fieldMaps = new HashMap<>();
    private final PostOffice office = new PostOffice();
    private long next = 1;
    public record Call(long mark,int x,int z,long seen,long until,String label) {}
    private final Map<String,Call> support=new LinkedHashMap<>();

    /** A request cites an already published observation. It is never a firing order. */
    public boolean request(String player,long mark,long now) {
        for(var s:published(office.address(player),now))if(s.id==mark && s.confirmed(now)) {
            if(support.values().stream().anyMatch(c->c.mark==mark && c.until>now))return false;
            support.put(player,new Call(mark,s.x,s.z,s.seen,Math.min(s.expires,now+1200),s.label));
            return true;
        }
        return false;
    }

    public List<Call> requests(String player,long now) {
        var visible=published(office.address(player),now);
        return support.values().stream().filter(c->c.until>now &&
                visible.stream().anyMatch(s->s.id==c.mark && s.confirmed(now))).toList();
    }

    public void tasked(int x,int z) {
        support.values().removeIf(c->c.x==x && c.z==z);
    }
    public final transient Observation focus = new Observation();

    public record Publication(List<Spot> added, int relays) {}
    public record Delivery(int address, String returnTo, List<Spot> items, boolean approved) {}

    public PostOffice office() { return office; }

    private List<Spot> letters(int address) {
        return address == PostOffice.BASE ? mail : fieldMail.computeIfAbsent(address,id -> new ArrayList<>());
    }

    private List<Spot> board(int address) {
        return address == PostOffice.BASE ? shared : fieldMaps.computeIfAbsent(address,id -> new ArrayList<>());
    }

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
        if (target != null && target.startsWith("word:")) label = "Со слов";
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
        return mail.size() + flights.stream().mapToInt(f -> f.copies.size()).sum() + office.reserved()
                + fieldMail.values().stream().mapToInt(List::size).sum();
    }

    public int available(String author, long now) {
        long away = flights.stream().filter(f -> f.author.equals(author) && (f.home == 0 || f.home > now)).count();
        long legacy = mail.stream().filter(s -> s.author.equals(author) && s.arrival > now).count();
        return Math.max(0,4 - (int)(away + legacy) - office.away(author));
    }

    public Spot latest(String author,long now) {
        for(var s:journal.reversed())
            if(s.author.equals(author) && s.arrival<0 && s.expires>now)return s;
        return null;
    }

    /** One clerk handles one fresh delivered observation at a time. No prepayment in flight. */
    public List<Spot> transcribe(long now,java.util.function.BooleanSupplier pay) {
        int base=PostOffice.BASE;
        if(!office.get(base).active())return List.of();
        for(var s:inbox(base,now)) {
            if(s.expires<=now || now-s.arrival<400)continue;
            if(board(base).stream().anyMatch(old->same(old,s) && old.seen>=s.seen)) {
                letters(base).remove(s);
                continue;
            }
            if(!pay.getAsBoolean())return List.of();
            letters(base).remove(s);
            return apply(base,List.of(s));
        }
        return List.of();
    }

    public List<Spot> personal(String author, long now) {
        return journal.stream().filter(s -> s.author.equals(author) && !s.faded(now)).toList();
    }

    /** Compatibility entry point for fixed-duration, single-address flights. */
    public int dispatch(String author, Set<Long> selected, String note, long now, double distance, boolean storm) {
        long duration = journey(distance,storm);
        var copies = pack(author,selected,note,now,now + duration,true);
        flights.add(new Flight(author,copies,now + duration,duration,0));
        return copies.size();
    }

    public int dispatch(String author, Set<Long> selected, String note, long now, PostOffice.Point at) {
        var copies = pack(author,selected,note,now,now,true);
        office.release(author,at,copies,now);
        return copies.size();
    }

    /** Centre of the writing table next to the roost, including when the roost is damaged. */
    public static PostOffice.Point table(PostOffice.Loft loft) {
        var stand=loft.stand();
        return new PostOffice.Point(stand.x()-.812,stand.y()+.95,stand.z()-.961);
    }

    public boolean atTable(int address, PostOffice.Point writer) {
        var loft=office.get(address);
        return (loft.active() || office.damaged(address)) && writer!=null
                && Math.abs(writer.y()-loft.stand().y())<=1 && writer.distance(table(loft))<=4;
    }

    /** Hand delivery still needs fresh, individually selected notes and a separate publication. */
    public int hand(String author, Set<Long> selected, int address, PostOffice.Point writer, long now) {
        if(!atTable(address,writer))throw new IllegalArgumentException("Подойдите к почтовому столу на 4 блока.");
        if(selected.isEmpty() || selected.size()>8)throw new IllegalArgumentException("Отметьте от 1 до 8 донесений.");
        var copies=pack(author,selected,"",now,now,false);
        letters(address).addAll(copies);
        return copies.size();
    }

    /** Either every requested personal mark leaves the journal or none is consumed. */
    private List<Spot> pack(String author, Set<Long> selected, String note, long now, long arrival, boolean pigeon) {
        if (note.length() > 80 || note.indexOf('§') >= 0 || note.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Комментарий до 80 символов без кодов цвета.");
        if (pigeon && available(author,now) <= 0) throw new IllegalArgumentException("Все четыре голубя в пути.");
        List<Spot> copies = new ArrayList<>();
        for (Spot s : journal.reversed()) {
            if (!s.author.equals(author) || s.arrival >= 0 || s.expires<=now || s.seen>now) continue;
            if (!pigeon && !s.confirmed(now)) continue;
            if (selected.isEmpty() || selected.contains(s.id)) copies.add(s.copy(s.id,arrival,note));
            if (selected.isEmpty()) break;
        }
        if (copies.isEmpty() || !selected.isEmpty() && copies.size() != selected.size())
            throw new IllegalArgumentException("Нужны свежие личные метки, ещё не отправленные в штаб.");
        if (copies.size() + reserved() > CAPACITY) throw new IllegalArgumentException("Почта штаба переполнена.");
        for (Spot s : copies) journal.set(indexOf(s.id),s);
        return copies;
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
        String flying = office.status(s.id);
        if (flying != null) return flying;
        for (Flight f : flights) for (Spot pending : f.copies) if (s.id == pending.id)
            return now < f.arrival ? "В пути " + ((f.arrival - now + 19) / 20) + " с" : "Ждёт штаб";
        // A scout can deliver to a different post while remaining attached to their own map.
        // Confirm only that exact personal letter, never a newer observation by another scout.
        boolean copied=shared.stream().anyMatch(p->p.id==s.id)
                || fieldMaps.values().stream().anyMatch(map->map.stream().anyMatch(p->p.id==s.id));
        return copied ? "Опубликована" : "В штабе";
    }

    public List<Spot> inbox(long now) { return inbox(PostOffice.BASE,now); }

    public List<Spot> inbox(int address, long now) {
        // Old serialized letters had no number. Give them one once, retaining seen/arrival.
        var received = letters(address);
        received.replaceAll(s -> s.id == 0 ? s.copy(next++,s.arrival,s.note) : s);
        return received.stream().filter(s -> s.arrival <= now && !s.faded(now)).toList();
    }

    public int received(long now) { return received(PostOffice.BASE,now); }

    public int received(int address, long now) {
        return (int)letters(address).stream().filter(s -> s.arrival <= now && s.expires > now).count();
    }

    public int publish(long now) { return publish(now,Set.of()).size(); }

    public List<Spot> publish(long now, Set<Long> selected) {
        return publishAt(PostOffice.BASE,Set.of(PostOffice.BASE),now,selected).added();
    }

    /** Local publication and approved outbound copies are one atomic decision by the reader. */
    public Publication publishAt(int source, Set<Integer> addresses, long now, Set<Long> selected) {
        return publishAt(source,addresses,now,selected,null);
    }

    public Publication publishAt(int source, Set<Integer> addresses, long now, Set<Long> selected,
                                 PostOffice.Point writer) {
        if (!office.lofts().isEmpty()) {
            boolean manual=!office.get(source).active() && atTable(source,writer);
            if(manual && !addresses.equals(Set.of(source)))
                throw new IllegalArgumentException("Голубятня разрушена. Доступна только карта этого штаба.");
            if (!manual && !office.get(source).active()) throw new IllegalArgumentException("Штаб закрыт.");
            for (int id : addresses) if (!manual && !office.get(id).active())
                throw new IllegalArgumentException("Голубятня №" + id + " закрыта.");
        } else if (source != PostOffice.BASE || !addresses.equals(Set.of(PostOffice.BASE)))
            throw new IllegalArgumentException("Адрес недоступен.");
        if (addresses.isEmpty()) throw new IllegalArgumentException("Укажите штаб назначения.");
        prune(now);
        List<Spot> ready = new ArrayList<>();
        for (Spot s : inbox(source,now)) if (s.expires > now &&
                (selected.isEmpty() || selected.contains(s.id))) ready.add(s);
        // A reader may forward an already-published mark explicitly by its original number.
        boolean forwardPublished = selected.isEmpty() && ready.isEmpty()
                && (addresses.size() > 1 || !addresses.contains(source));
        if (forwardPublished || !selected.isEmpty()) for (Spot s : board(source))
            if (s.expires > now && (forwardPublished || selected.contains(s.id))) ready.add(s);
        if (!selected.isEmpty() && ready.size() != selected.size())
            throw new IllegalArgumentException("Номер отсутствует среди свежих доставленных меток.");

        List<Spot> latest = new ArrayList<>();
        for (Spot s : ready) if (board(source).stream().noneMatch(p -> same(p,s) && p.seen > s.seen))
            merge(latest,s);
        Map<Integer,List<Spot>> routes = new LinkedHashMap<>();
        for (int destination : addresses) if (destination != source) {
            List<Spot> out = latest.stream().filter(s -> !office.pending(destination,s)
                    && board(destination).stream().noneMatch(old -> same(old,s) && old.seen >= s.seen)).toList();
            if (!out.isEmpty()) routes.put(destination,out);
        }
        if (office.relaying(source) + routes.size() > 4)
            throw new IllegalArgumentException("Штабные голуби заняты. Дождитесь доставки и повторите.");
        routes.forEach((destination,copies) -> office.relay(source,destination,copies,now));
        if (!addresses.contains(source)) return new Publication(List.of(),routes.size());
        letters(source).removeAll(ready);
        return new Publication(apply(source,latest),routes.size());
    }

    private List<Spot> apply(int address, List<Spot> ready) {
        var published = board(address);
        List<Spot> changed = new ArrayList<>();
        for (Spot s : ready) {
            if (published.stream().anyMatch(old -> same(old,s) && old.seen >= s.seen)) continue;
            published.removeIf(old -> same(old,s));
            changed.removeIf(old -> same(old,s));
            if (published.size() >= CAPACITY) published.removeFirst();
            published.add(s);
            changed.add(s);
        }
        return List.copyOf(changed);
    }

    public List<Spot> published(int address,long now) {
        return board(address).stream().filter(s -> !s.faded(now)).toList();
    }

    public List<Delivery> advance(long now, Map<String,PostOffice.Point> players, boolean storm) {
        List<Delivery> deliveries = new ArrayList<>();
        if (!flights.isEmpty()) {
            var base = office.get(PostOffice.BASE);
            int n = tick(now,base.active() && players.values().stream().anyMatch(base::near));
            if (n > 0) deliveries.add(new Delivery(base.id(),"",List.copyOf(mail.subList(mail.size()-n,mail.size())),false));
        }
        for (var entry : office.advance(now,players,storm)) {
            if (entry.destination() == 0) {
                // A failed trip releases exactly those notes still present in the personal journal.
                for (var s : entry.copies()) journal.replaceAll(j -> j.id == s.id ? j.copy(s.id,-1,s.note) : j);
                deliveries.add(new Delivery(0,entry.author(),entry.copies(),false));
                continue;
            }
            List<Spot> arrived = entry.copies().stream().filter(s -> !s.faded(now))
                    .map(s -> s.copy(s.id,now,s.note)).toList();
            if (entry.approved()) arrived = apply(entry.destination(),arrived);
            else letters(entry.destination()).addAll(arrived);
            if (!arrived.isEmpty()) deliveries.add(new Delivery(entry.destination(),"",arrived,entry.approved()));
        }
        return deliveries;
    }

    static boolean same(Spot a, Spot b) {
        if (a.observed() != b.observed()) return false;
        if (!a.target.isEmpty() && !b.target.isEmpty()) return a.target.equals(b.target);
        return a.label.equals(b.label) && a.x == b.x && a.z == b.z;
    }

    public void prune(long now) {
        support.values().removeIf(c->c.until<=now);
        mail.removeIf(s -> s.faded(now));
        shared.removeIf(s -> s.faded(now));
        journal.removeIf(s -> s.faded(now));
        fieldMail.values().forEach(box -> box.removeIf(s -> s.faded(now)));
        fieldMaps.values().forEach(map -> map.removeIf(s -> s.faded(now)));
    }

    public List<Spot> visible(String who, long now) {
        List<Spot> out = new ArrayList<>();
        for (Spot s : board(office.address(who))) if (!s.faded(now)) out.add(s);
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
