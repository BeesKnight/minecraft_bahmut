package ru.lastbahmut.campaign;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.campaign.settlement.Incidents;
import static ru.lastbahmut.campaign.FieldRequests.Kind.*;

/** A request points to an existing object. It never grants goods, reserves a seat or starts a wave. */
public final class FieldRequests {
    public enum Kind { SERGEANT, CART, BREACH, LOFT, ARROWS, CONVOY, PATROL,
        MISSING, ISOLATED, BANDAGES, CARGO, WORKSHOP, BLIZZARD, REST }
    public record Text(String title, String action, String ignored, List<String> arguments) {
        public Text { arguments = List.copyOf(arguments); }
    }
    public record View(long id,Kind kind,long source,int x,int z,String title,String action,String ignored,
                       Text text) {
        public View(long id,Kind kind,long source,int x,int z,String title,String action,String ignored) {
            this(id,kind,source,x,z,title,action,ignored,null);
        }
    }
    record Origin(Kind kind,long source) {}
    record Need(Kind kind,long source,int x,int z,String title,String action,String ignored,Text text,long expires) {
        Need(Kind kind,long source,int x,int z,String title,String action,String ignored) {
            this(kind,source,x,z,title,action,ignored,null,Long.MAX_VALUE);
        }
        Origin origin(){return new Origin(kind,source);}
        View show(long id){return new View(id,kind,source,x,z,title,action,ignored,text);}
    }
    private static final long SHOW=90L*Profile.SECOND;
    private record Handoff(Origin origin,long id,long until) {}
    private static final class Slot {
        Kind last;
        View current;
        long until;
        void clear() {current=null;until=0;}
        Handoff leave(List<Need> nearby,long now) {
            if(current==null)return null;
            if(until<=now){clear();return null;}
            var origin=new Origin(current.kind,current.source);
            if(nearby.stream().anyMatch(n->n.origin().equals(origin)))return null;
            var out=new Handoff(origin,current.id,until);
            clear();
            return out;
        }
        void update(List<Need> nearby,Set<Origin> used,FieldRequests ledger,long now,Handoff incoming) {
            // A nearby casualty can interrupt a quiet-period suggestion.
            var offer=nearby.stream().filter(n->(n.kind()!=last || n.text()!=null) && n.expires()>now
                            && (!used.contains(n.origin())
                            || incoming!=null && incoming.origin.equals(n.origin())))
                    .min(java.util.Comparator.comparing(Need::kind)).orElse(null);
            if(current!=null) {
                var live=nearby.stream().filter(n->n.kind==current.kind && n.source==current.source)
                        .findFirst().orElse(null);
                if(offer!=null && offer.kind.ordinal()<last.ordinal())clear();
                else {
                    current=live.show(current.id);
                    return;
                }
            }
            if(offer==null)return;
            used.add(offer.origin());
            last=offer.kind;
            boolean transfer=incoming!=null && incoming.origin.equals(offer.origin());
            current=offer.show(transfer?incoming.id:++ledger.sequence);
            until=Math.min(offer.expires(),transfer?incoming.until:now+SHOW);
        }
    }
    private final Slot first=new Slot(),second=new Slot();
    private final Set<Origin> used=new LinkedHashSet<>();
    private long sequence;

    void updateWithIncidents(long time, List<Need> first, List<Need> second, List<Campaign.Player> online,
                             OperationPlan plan, Campaign campaign) {
        update(time, offers(first, online, plan, 1, campaign),
                plan.split() ? offers(second, online, plan, 2, campaign) : List.of());
    }

    private static List<Need> offers(List<Need> original, List<Campaign.Player> online, OperationPlan plan,
                                     int number, Campaign campaign) {
        var offers = new java.util.ArrayList<>(original);
        var stores = campaign.logistics();
        boolean command = online.stream().anyMatch(p -> p.active() && plan.number(p.id()) == number
                && campaign.signalHeadquarters(p.id()));
        for (var event : campaign.settlement().incidents().active()) {
            var cause = event.cause();
            if (online.stream().noneMatch(p -> p.active() && plan.connected(p.id()) && plan.number(p.id()) == number
                    && Math.hypot(p.x() - cause.x(), p.z() - cause.z()) <= 128)) continue;
            Need choice = switch (cause.kind()) {
                case PATROL -> prompt(event, MISSING, "Дозор №" + cause.source() + " не вернулся",
                        "Проверьте последнее место дозора или отправьте туда другой отряд.",
                        "Через 90 с поиск по старому донесению прекратится.");
                case ISOLATED -> command && online.stream().anyMatch(p -> p.active() && plan.number(p.id()) == number
                        && campaign.squads(p.id()).contains(cause.source()))
                        ? prompt(event, ISOLATED, "Отрезан отряд №" + cause.source(),
                        "Прикажите отойти или верните знамя на пути к тылу.",
                        "Подвоз к отряду остаётся прерванным.") : null;
                case BANDAGES -> prompt(event, BANDAGES, "Госпиталь ждёт перевязочные материалы",
                        "Подвезите бинты к госпиталю или пополните запас стройматериалов в крепости.",
                        "Новые пациенты ждут свободного комплекта.");
                case CARGO -> campaign.friendlyAt(cause.x(),cause.z()) && campaign.roadSafe(cause.x(),cause.z())
                        && stores.stores().stream().anyMatch(s -> stores.supplied(s.id()))
                        ? prompt(event, CARGO,
                        "Разбит обоз №" + cause.source(),
                        "Отправьте возницу за грузом или прикройте место до прибытия помощи.",
                        "Пока груз у дороги, склад его не получит.") : null;
                case WORKSHOP -> command ? prompt(event, WORKSHOP, "Цех остановлен при отходе",
                        "Верните базу в строй или переведите производство на доступное предприятие.",
                        "Смена останется без работы, заказ не будет выпущен.") : null;
                case BLIZZARD -> prompt(event, BLIZZARD, "Метель",
                        "Держитесь у знамени или прикройте обоз на дороге.",
                        "Видимость ограничена до смены погоды.");
                case LINK, CART -> null; // Existing offers check the repairers, authority and relief routes.
            };
            if (choice != null) offers.add(choice);
        }
        return offers;
    }

    private static Need prompt(Incidents.Event e, Kind kind, String title, String action, String ignored) {
        var text = text(kind, e.cause().source(), e.cause().x(), e.cause().z());
        return new Need(kind, e.id(), e.cause().x(), e.cause().z(), title, action, ignored, text, e.until());
    }

    private static Text text(Kind kind, long source, int x, int z) {
        String key = "lastbahmut.04.request." + kind.name().toLowerCase(java.util.Locale.ROOT);
        return new Text(key + ".title", key + ".action", key + ".ignored",
                List.of(Long.toString(source), Integer.toString(x), Integer.toString(z)));
    }

    private static boolean validText(View view) {
        boolean incident = switch (view.kind()) {
            case MISSING, ISOLATED, BANDAGES, CARGO, WORKSHOP, BLIZZARD -> true;
            default -> false;
        };
        if (!incident) return view.text() == null;
        if (view.text() == null || view.text().arguments().size() != 3) return false;
        try {
            long source = Long.parseLong(view.text().arguments().getFirst());
            return source > 0 && text(view.kind(), source, view.x(), view.z()).equals(view.text());
        } catch (NumberFormatException ignored) {
            return false;
        }
    }
    void update(long now,List<Need> a,List<Need> b) {
        // Do not constantly reissue a persistent problem just because another one interrupted it.
        var live=new HashSet<Origin>();
        for(var n:a)live.add(n.origin());
        for(var n:b)live.add(n.origin());
        used.retainAll(live);
        var left=first.leave(a,now);
        var right=second.leave(b,now);
        first.update(a,used,this,now,right);
        second.update(b,used,this,now,left);
    }
    void merge() {
        if(second.current!=null && first.last!=second.last
                && (first.current==null || first.last.ordinal()>second.last.ordinal())) {
            first.current=second.current;
            first.last=second.last;
            first.until=second.until;
        }
        second.clear();
    }
    static long reportedWagon(Dispatch.Spot spot,long now) {
        if(!"Обоз".equals(spot.label()) || spot.seen()<0 || spot.arrival()<spot.seen()
                || spot.arrival()>now || spot.expires()<=now || !spot.target().startsWith("wagon:"))return 0;
        try {
            long number=Long.parseLong(spot.target().substring(6));
            return number>0 && spot.target().equals("wagon:"+number)?number:0;
        } catch(NumberFormatException ignored) {
            return 0;
        }
    }
    View view(int number,String id,long now,Dispatch mail) {
        var slot=number==1?first:second;
        var current=slot.current;
        if(current==null || slot.until<=now)return null;
        // A report must still be public on this recipient's own HQ map, even after re-binding.
        if(current.kind()==Kind.CONVOY && (mail==null ||
                mail.published(mail.office().address(id),now).stream().noneMatch(s->
                    reportedWagon(s,now)==current.source
                            && s.x()==current.x && s.z()==current.z)))return null;
        return current;
    }
    void validate(BattleMap map,long now,boolean split) {
        if(sequence<0 || sequence==Long.MAX_VALUE || first==null || second==null
                || !split && second.current!=null || used==null || used.size()>512 ||
                used.stream().anyMatch(k->k==null || k.kind()==null || k.source()<=0))
            throw new IllegalArgumentException("Повреждён журнал местных просьб");
        var ids=new HashSet<Long>();
        var objects=new HashSet<Origin>();
        for(var slot:List.of(first,second)) {
            var v=slot.current;
            if(v==null && slot.until==0)continue;
            if(v==null || v.kind()==null || v.kind()!=slot.last || v.id()<1 || v.id()>sequence || !ids.add(v.id())
                    || !used.contains(new Origin(v.kind(),v.source())) || !objects.add(new Origin(v.kind(),v.source()))
                    || v.x()<0 || v.z()<0 || v.x()>=map.width() || v.z()>=map.length()
                    || slot.until<now || slot.until>now+SHOW || !validText(v)
                    || List.of(v.title(),v.action(),v.ignored()).stream().anyMatch(s->s.isBlank() || s.length()>160))
                throw new IllegalArgumentException("Неверная местная просьба");
        }
    }
}
