package ru.lastbahmut.client.orders;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.ui.Texts;

/** Recipient-local projection of a single authoritative board. The client never infers progress from distance. */
public final class OrderProgress {
    public enum Progress { ACCEPTED, ADVANCING, BLOCKED, COMPLETE }

    public record Status(long squad,long revision,Progress progress,String reasonKey,
                         double x,double y,double z,int arrived,int total) {
        public String summary() {
            return Texts.get("orders.progress."+progress.name().toLowerCase(Locale.ROOT),arrived,total);
        }

        public String location() {
            return Texts.get(progress==Progress.BLOCKED?"orders.obstacle":"orders.location",(int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z));
        }

        public String reason() {
            if(!reasonKey.startsWith("lastbahmut.") || !net.minecraft.locale.Language.getInstance().has(reasonKey))return "";
            return net.minecraft.network.chat.Component.translatable(reasonKey).getString();
        }
    }

    private Board frame;
    private Map<Long,Status> statuses=Map.of();

    public void clear() {
        frame=null;
        statuses=Map.of();
    }

    /** Called with the statuses belonging to this snapshot, on the client thread. */
    public void bind(Board incoming,Map<Long,Long> squadRevisions,List<Status> snapshot) {
        clear();
        if(incoming==null || !incoming.member() || !incoming.phase().equals("ACTIVE"))return;
        statuses=select(Set.copyOf(incoming.squads()),squadRevisions,snapshot);
        frame=incoming;
    }

    public Status at(Board current,long squad) {
        return current==frame?statuses.get(squad):null;
    }

    static Map<Long,Status> select(Set<Long> owned,Map<Long,Long> squadRevisions,List<Status> snapshot) {
        var result=new HashMap<Long,Status>();
        var ambiguous=new java.util.HashSet<Long>();
        for(var status:snapshot) {
            if(status.squad<=0 || !owned.contains(status.squad)
                    || !Long.valueOf(status.revision).equals(squadRevisions.get(status.squad))
                    || status.progress==null || status.reasonKey==null || status.total<0
                    || status.arrived<0 || status.arrived>status.total
                    || !Double.isFinite(status.x) || !Double.isFinite(status.y) || !Double.isFinite(status.z))continue;
            if(result.putIfAbsent(status.squad,status)!=null)ambiguous.add(status.squad);
        }
        ambiguous.forEach(result::remove);
        return Map.copyOf(result);
    }
}
