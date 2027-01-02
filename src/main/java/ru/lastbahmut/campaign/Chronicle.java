package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import ru.lastbahmut.campaign.settlement.Incidents;

/** Match-owned outcomes. Observes committed transitions and grants no items, experience or score. */
public final class Chronicle {
    public enum Kind { FLAG, SQUAD, FORD, CARE, FREIGHT }
    public record Moment(long tick,String actor,String text) {}
    private final EnumMap<Kind,Moment> first=new EnumMap<>(Kind.class);
    private final Set<Long> depleted=new HashSet<>();

    public enum Change { FRONT, LOSS, RETURN, CARE, DELIVERY, CONSTRUCTION, EVACUATION, INCIDENT, FINISH }
    public record FrontState(String id, String owner, int x, int z, boolean supplied, boolean disabled) {}
    public record Member(long id, long squad, boolean human, String role, int x, int z) {}
    public record Initial(long tick, List<FrontState> front, List<Member> people) {}
    public record Delta(long sequence, long tick, Change kind, long source, long squad, String actor,
                        int quantity, FrontState front) {}
    public record Replay(Initial initial, long firstSequence, List<Delta> changes, Campaign.Outcome outcome) {}
    public record Personal(int bandages, int revivals, int admissions, int discharges,
                           int loads, int boxes, int returned, int marks) {}
    public enum PublicKind { CLAIM, LOST, CASUALTY, RETURN, CARE, DELIVERY, CONSTRUCTION, EVACUATION, FINISH }
    public record PublicPoint(int x, int z) {}
    public record PublicChange(long tick, PublicKind kind, int x, int z, int quantity, boolean personal) {}
    public record PublicTotal(PublicKind kind, long events, long quantity, boolean personal) {}
    public record PublicReplay(long fromTick, long toTick, boolean truncated, List<PublicPoint> initial,
                               List<PublicChange> changes, Personal personal, int captures, List<PublicTotal> earlier) {
        public PublicReplay {
            initial = List.copyOf(initial);
            changes = List.copyOf(changes);
            earlier = List.copyOf(earlier);
        }
    }
    private static final int PUBLIC_POINTS = 64;
    private static final int PUBLIC_CHANGES = 96;
    private static final int CAPACITY = 2048;
    private Initial initial;
    private final Map<String,FrontState> latest = new LinkedHashMap<>();
    private final List<Delta> changes = new ArrayList<>();
    private final Map<PublicKind,PublicTotal> folded = new EnumMap<>(PublicKind.class);
    private final Map<String,Map<PublicKind,PublicTotal>> foldedPersonal = new LinkedHashMap<>();
    private long sequence;
    private Campaign.Outcome outcome;

    private static FrontState state(Campaign.Objective p) {
        return new FrontState(p.id(), p.owner(), p.x(), p.z(), p.supplied(), p.disabled());
    }

    public void snapshot(long time, List<Campaign.Objective> objectives, List<Campaign.Unit> units) {
        if (initial != null) return;
        var front = objectives.stream().map(Chronicle::state).toList();
        var people = units.stream().map(u -> new Member(u.id(), u.squad(), u.human(), u.role(),
                (int)u.x(), (int)u.z())).toList();
        initial = new Initial(time, front, people);
        for (var point : front) latest.put(point.id(), point);
    }

    public void front(long time, List<Campaign.Objective> objectives) {
        if (initial == null) return;
        for (var point : objectives) {
            var next = state(point);
            if (!next.equals(latest.put(point.id(), next))) {
                append(time, Change.FRONT, 0, null, 0, next);
            }
        }
    }

    private void append(long tick, Change kind, long source, String actor, int quantity, FrontState front) {
        append(tick, kind, source, 0, actor, quantity, front);
    }

    private void append(long tick, Change kind, long source, long squad, String actor, int quantity, FrontState front) {
        if (initial == null || outcome != null) return;
        if (changes.size() == CAPACITY) {
            // Fold evicted ownership changes into the replay's base so its first frame remains valid.
            var old = changes.removeFirst();
            var held = new HashSet<PublicPoint>();
            if (old.front() != null) {
                for (var point : initial.front()) {
                    if (heldByUs(point)) held.add(new PublicPoint(point.x(), point.z()));
                }
            }
            var visible = project(old, old.actor(), held);
            if (visible != null) {
                var totals = !visible.personal() ? folded : foldedPersonal.computeIfAbsent(old.actor(),
                        id -> new EnumMap<>(PublicKind.class));
                count(totals, visible);
            }
            var points = initial.front();
            if (old.front() != null) points = points.stream()
                    .map(p -> p.id().equals(old.front().id()) ? old.front() : p).toList();
            var members = initial.people();
            if (old.kind() == Change.LOSS) members = members.stream()
                    .filter(p -> p.id() != old.source()).toList();
            initial = new Initial(old.tick(), points, members);
        }
        changes.add(new Delta(++sequence, tick, kind, source, squad, actor, quantity, front));
    }

    public void loss(long tick, long id, long squad, boolean human) {
        append(tick, Change.LOSS, id, squad, null, human ? 1 : -1, null);
    }

    public void construction(long tick, long site) {
        append(tick, Change.CONSTRUCTION, site, null, 1, null);
    }

    public void evacuation(long tick, long source, int quantity) {
        append(tick, Change.EVACUATION, source, null, quantity, null);
    }

    public void evacuation(long tick, long departure, int cart, String actor, int boxes) {
        append(tick, Change.EVACUATION, departure, cart, actor, boxes, null);
    }

    public void receipt(long tick, long trip, int destination, int boxes) {
        if (trip > 0 && boxes > 0) append(tick, Change.DELIVERY, trip, destination, null, boxes, null);
    }

    public void incident(long tick, Incidents.Event event) {
        if (event.result() == Incidents.Result.OPEN) return;
        append(tick, Change.INCIDENT, event.id(), event.cause().source(), null,
                event.result() == Incidents.Result.CLEARED ? 1 : -1, null);
    }

    public void finish(Campaign.Outcome result) {
        if (result == null || outcome != null) return;
        append(result.tick(), Change.FINISH, 0, null, 0, null);
        outcome = result;
    }

    public Replay replay() {
        return new Replay(initial, sequence - changes.size() + 1, List.copyOf(changes), outcome);
    }

    /** Project only the recipient's service and changes to friendly territory. No actor, squad,
     * convoy, warehouse or enemy identifiers cross the boundary. Filter before trimming. */
    public PublicReplay publicReplay(String player) {
        if (outcome == null || initial == null || player == null || player.isBlank()) return null;
        var contribution = outcome.contributions().get(player);
        if (contribution == null) return null;
        var held = new java.util.LinkedHashSet<PublicPoint>();
        for (var point : initial.front()) {
            if (heldByUs(point)) held.add(new PublicPoint(point.x(), point.z()));
        }
        var visible = new ArrayList<PublicChange>();
        var current = new HashSet<>(held);
        for (var delta : changes) {
            var change = project(delta, player, current);
            if (change != null) visible.add(change);
        }
        int skip = Math.max(0, visible.size() - PUBLIC_CHANGES);
        var shared = new EnumMap<PublicKind, PublicTotal>(PublicKind.class);
        shared.putAll(folded);
        var own = new EnumMap<PublicKind, PublicTotal>(PublicKind.class);
        own.putAll(foldedPersonal.getOrDefault(player, Map.of()));
        long start = initial.tick();
        for (int i = 0; i < skip; i++) {
            var change = visible.get(i);
            count(change.personal() ? own : shared, change);
            start = change.tick();
            if (change.kind() == PublicKind.CLAIM) held.add(new PublicPoint(change.x(), change.z()));
            if (change.kind() == PublicKind.LOST) held.remove(new PublicPoint(change.x(), change.z()));
        }
        if (held.size() > PUBLIC_POINTS || current.size() > PUBLIC_POINTS) return null;
        var earlier = new ArrayList<>(shared.values());
        earlier.addAll(own.values());
        return new PublicReplay(start, outcome.tick(), !earlier.isEmpty(), List.copyOf(held),
                visible.subList(skip, visible.size()), contribution.service(), contribution.captures(),
                List.copyOf(earlier.values()));
    }

    private static void count(Map<PublicKind,PublicTotal> totals, PublicChange change) {
        var previous = totals.get(change.kind());
        long events = 1, quantity = change.quantity();
        if (previous != null) {
            events += previous.events();
            quantity += previous.quantity();
        }
        totals.put(change.kind(), new PublicTotal(change.kind(), events, quantity, change.personal()));
    }

    private static boolean heldByUs(FrontState point) {
        return "human".equals(point.owner()) && !point.disabled();
    }

    private static PublicChange project(Delta delta, String player, Set<PublicPoint> current) {
        boolean personal = delta.actor() != null && !delta.actor().isBlank() && !delta.actor().startsWith("@");
        if (personal && !delta.actor().equals(player)) return null;
        if (delta.kind() == Change.FRONT) {
            var point = delta.front();
            var at = new PublicPoint(point.x(), point.z());
            boolean ours = heldByUs(point);
            if (!(ours ? current.add(at) : current.remove(at))) return null;
            return new PublicChange(delta.tick(), ours ? PublicKind.CLAIM : PublicKind.LOST, at.x(), at.z(), 1, false);
        }
        var kind = switch (delta.kind()) {
            case LOSS -> delta.quantity() > 0 ? PublicKind.CASUALTY : null;
            case RETURN -> PublicKind.RETURN;
            case CARE -> PublicKind.CARE;
            case DELIVERY -> PublicKind.DELIVERY;
            case CONSTRUCTION -> PublicKind.CONSTRUCTION;
            case EVACUATION -> PublicKind.EVACUATION;
            case FINISH -> PublicKind.FINISH;
            case INCIDENT, FRONT -> null;
        };
        int quantity = kind == PublicKind.EVACUATION && delta.quantity() == 0 ? 1 : delta.quantity();
        return kind == null ? null : new PublicChange(delta.tick(), kind, -1, -1, quantity, personal);
    }

    /** Kept on the participant so leaving and rejoining cannot reset or duplicate service. */
    public static final class Contribution {
        private int bandages,revivals,admissions,discharges,loads,boxes,returned,marks;

        // A discharge may be credited long after the helper left. Count only hands-on care.
        public int directCare() {return bandages+revivals+admissions;}

        public List<String> report() {
            var result=new ArrayList<String>();
            if(bandages+revivals>0)result.add("Перевязок "+bandages+" · подъёмов "+revivals);
            if(discharges>0)result.add("Выписано после ваших перевязок · "+discharges);
            if(admissions>0)result.add("Доставлено на носилках · "+admissions);
            if(loads>0)result.add("Рейсов за возницу "+loads+" · ящиков "+boxes);
            if(returned>0)result.add("Выведено в резерв после потерь · "+returned);
            if(marks>0)result.add("Метки приняты штабом · "+marks);
            return result;
        }
        public void validate() {
            if(bandages<0 || revivals<0 || admissions<0 || discharges<0 || discharges>bandages
                    || loads<0 || boxes<loads || returned<0 || marks<0)
                throw new IllegalStateException("Неверные итоги участника");
        }
    }

    private transient Function<String,Contribution> roster;
    public void bind(Function<String,Contribution> roster){this.roster=roster;}
    private Contribution member(String id) {
        return id==null || id.isBlank() || roster==null?null:roster.apply(id);
    }

    public Personal personal(String id) {
        var m = member(id);
        return m == null ? null : new Personal(m.bandages, m.revivals, m.admissions, m.discharges,
                m.loads, m.boxes, m.returned, m.marks);
    }

    private void note(Kind kind,long tick,String actor,String detail) {
        first.putIfAbsent(kind,new Moment(tick,actor,detail));
    }
    public Moment first(Kind kind){return first.get(kind);}

    void captured(long tick,int x,int z) {
        note(Kind.FLAG,tick,null,"Знамя "+x+" / "+z+" перешло к нам");
    }
    void casualty(long squad,boolean survivors) {
        if(survivors)depleted.add(squad);
        else depleted.remove(squad);
    }
    void returned(long tick,String commander,long squad,int survivors,boolean marched) {
        if(!depleted.remove(squad) || !marched || survivors<1)return;
        var m=member(commander);
        if(m!=null)m.returned+=survivors;
        append(tick, Change.RETURN, squad, commander, survivors, null);
        note(Kind.SQUAD,tick,commander,"Отряд №"+squad+" после потерь вышел к казарме · в резерв "+survivors);
    }
    public void delivered(long tick,String driver,int boxes,int warehouse,boolean ford) {
        if(boxes<=0)return;
        var m=member(driver);
        if(m!=null) {
            m.loads++;
            m.boxes+=boxes;
            if(!ford)note(Kind.FREIGHT,tick,driver,"Склад №"+warehouse+" принял "+boxes+" ящ.");
        }
        if(ford)ford(tick,driver,"склад №"+warehouse+" принял "+boxes+" ящ.");
    }
    public void ford(long tick,String player,String result) {
        note(Kind.FORD,tick,player,"Объезд через брод · "+result);
    }
    public void dressed(String player) {
        var m=member(player);
        if(m!=null)m.bandages++;
    }
    public void revived(long tick,String player,String patient) {
        var m=member(player);
        if(m!=null)m.revivals++;
        append(tick, Change.CARE, 0, player, 1, null);
        note(Kind.CARE,tick,player,"Полевой подъём · "+patient+" снова в строю");
    }
    public void admitted(String lead,String partner) {
        var a=member(lead);
        var b=member(partner);
        if(a!=null)a.admissions++;
        if(b!=null && b!=a)b.admissions++;
    }
    public void discharged(long tick,String player,long patient,long squad) {
        var m=member(player);
        if(m!=null)m.discharges++;
        append(tick, Change.CARE, patient, squad, player, 1, null);
        note(Kind.CARE,tick,player,"После лечения №"+patient+" из отряда №"+squad+" вернулся в резерв");
    }
    public void received(String author) {
        var m=member(author);
        if(m!=null)m.marks++;
    }
    public List<String> summary(Function<String,String> name) {
        return first.values().stream().sorted(Comparator.comparingLong(Moment::tick)).map(e->{
            long seconds=e.tick()/20;
            String actor=e.actor()==null || e.actor().isEmpty()?"":name.apply(e.actor())+" · ";
            return seconds/60+":"+(seconds%60<10?"0":"")+seconds%60+"  "+actor+e.text();
        }).toList();
    }
    public void validate(long tick) {
        validateTotals(folded, false);
        for (var entry : foldedPersonal.entrySet()) {
            if (entry.getKey().isBlank() || entry.getKey().length() > 128)
                throw new IllegalStateException("Неверный участник хроники");
            validateTotals(entry.getValue(), true);
        }
        if (changes.size() > CAPACITY || sequence < changes.size()
                || sequence == changes.size() && (!folded.isEmpty() || !foldedPersonal.isEmpty())
                || initial == null && (sequence != 0 || !latest.isEmpty())
                || initial != null && (initial.tick() < 0 || initial.tick() > tick
                    || initial.front() == null || initial.people() == null || initial.front().size() > PUBLIC_POINTS))
            throw new IllegalStateException("Неверная история кампании");
        long previous = initial == null ? 0 : initial.tick();
        long number = sequence - changes.size();
        for (var change : changes) {
            if (change == null || change.sequence() != ++number || change.tick() < previous
                    || change.tick() > tick || change.kind() == null || change.source() < 0 || change.squad() < 0
                    || (change.kind() == Change.FRONT) != (change.front() != null))
                throw new IllegalStateException("Неверная запись хроники");
            previous = change.tick();
        }
        if (outcome != null && (outcome.tick() != tick || initial != null
                && (changes.isEmpty() || changes.getLast().kind() != Change.FINISH || previous != tick)))
            throw new IllegalStateException("Неверный итог хроники");
        if(first.values().stream().anyMatch(e->e==null || e.tick()<0 || e.tick()>tick || e.text()==null
                || e.text().isBlank()) || depleted.stream().anyMatch(id->id==null || id<=0))
            throw new IllegalStateException("Неверная хроника кампании");
    }

    private static void validateTotals(Map<PublicKind,PublicTotal> totals, boolean personal) {
        for (var entry : totals.entrySet()) {
            var value = entry.getValue();
            if (value == null || value.kind() != entry.getKey() || value.events() <= 0 || value.quantity() < 0
                    || value.personal() != personal || value.kind() == PublicKind.FINISH)
                throw new IllegalStateException("Неверные итоги событий хроники");
        }
    }
}
