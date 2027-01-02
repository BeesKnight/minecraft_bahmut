package ru.lastbahmut.campaign;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.intelligence.Dispatch;

/** A request points to an existing object. It never grants goods, reserves a seat or starts a wave. */
public final class FieldRequests {
    public enum Kind { SERGEANT, CART, BREACH, LOFT, ARROWS, CONVOY, PATROL, REST }
    public record View(long id,Kind kind,long source,int x,int z,String title,String action,String ignored) {}
    record Origin(Kind kind,long source) {}
    record Need(Kind kind,long source,int x,int z,String title,String action,String ignored) {
        Origin origin(){return new Origin(kind,source);}
        View show(long id){return new View(id,kind,source,x,z,title,action,ignored);}
    }
    private static final long SHOW=90L*Profile.SECOND;
    private static final class Slot {
        Kind last;
        View current;
        long until;
        void clear() {current=null;until=0;}
        void update(List<Need> nearby,Set<Origin> used,FieldRequests ledger,long now) {
            // A nearby casualty can interrupt a quiet-period suggestion.
            var offer=nearby.stream().filter(n->n.kind()!=last && !used.contains(n.origin()))
                    .min(java.util.Comparator.comparing(Need::kind)).orElse(null);
            if(current!=null) {
                var live=nearby.stream().filter(n->n.kind==current.kind && n.source==current.source)
                        .findFirst().orElse(null);
                if(now>=until || live==null || offer!=null && offer.kind.ordinal()<last.ordinal())clear();
                else {
                    current=live.show(current.id);
                    return;
                }
            }
            if(offer==null)return;
            used.add(offer.origin());
            last=offer.kind;
            current=offer.show(++ledger.sequence);
            until=now+SHOW;
        }
    }
    private final Slot first=new Slot(),second=new Slot();
    private final Set<Origin> used=new LinkedHashSet<>();
    private long sequence;
    void update(long now,List<Need> a,List<Need> b) {
        // Do not constantly reissue a persistent problem just because another one interrupted it.
        var live=new HashSet<Origin>();
        for(var n:a)live.add(n.origin());
        for(var n:b)live.add(n.origin());
        used.retainAll(live);
        first.update(a,used,this,now);
        second.update(b,used,this,now);
    }
    void merge() {second.clear();}
    View view(int number,String id,long now,Dispatch mail) {
        var slot=number==1?first:second;
        var current=slot.current;
        if(current==null || slot.until<=now)return null;
        // A report must still be public on this recipient's own HQ map, even after re-binding.
        if(current.kind()==Kind.CONVOY && (mail==null ||
                mail.published(mail.office().address(id),now).stream().noneMatch(s->
                    s.id()==current.source && s.expires()>now && s.target().startsWith("wagon:")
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
                    || slot.until<now || slot.until>now+SHOW
                    || List.of(v.title(),v.action(),v.ignored()).stream().anyMatch(s->s.isBlank() || s.length()>160))
                throw new IllegalArgumentException("Неверная местная просьба");
        }
    }
}
