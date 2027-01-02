package ru.lastbahmut.client.orders;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.military.CommandPlan.Progress;
import ru.lastbahmut.military.CommandPlan.Status;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.ui.Texts;

/** Recipient-local projection of a single authoritative board. The client never infers progress from distance. */
public final class OrderProgress {
    public static String summary(Status status) {
        String key="lastbahmut.04.order."+status.progress().name().toLowerCase(Locale.ROOT);
        return Texts.get("orders.progress",Component.translatable(key).getString(),status.arrived(),status.total());
    }

    public static String location(Status status) {
        String key=status.progress()==Progress.BLOCKED?"orders.obstacle":"orders.location";
        return Texts.get(key,(int)Math.floor(status.x()),(int)Math.floor(status.y()),(int)Math.floor(status.z()));
    }

    public static String reason(Status status) {
        String key=status.reasonKey();
        if(!key.startsWith("lastbahmut.") || !Language.getInstance().has(key))return "";
        return Component.translatable(key).getString();
    }

    private Board frame;
    private Map<Long,Status> statuses=Map.of();

    public void clear() {
        frame=null;
        statuses=Map.of();
    }

    /** Called with the statuses belonging to this snapshot, on the client thread. */
    public void bind(Board incoming) {
        clear();
        if(incoming==null || !incoming.member() || !incoming.phase().equals("ACTIVE"))return;
        var snapshot=incoming.squadOrders().values().stream().map(Board.SquadOrder::status).toList();
        statuses=select(Set.copyOf(incoming.squads()),incoming.squadRevisions(),snapshot);
        frame=incoming;
    }

    public Status at(Board current,long squad) {
        return current==frame?statuses.get(squad):null;
    }

    static Map<Long,Status> select(Set<Long> owned,Map<Long,Long> squadRevisions,List<Status> snapshot) {
        var result=new HashMap<Long,Status>();
        var ambiguous=new java.util.HashSet<Long>();
        for(var status:snapshot) {
            Long revision=squadRevisions.get(status.squad());
            if(status.squad()<=0 || !owned.contains(status.squad())
                    || revision==null || status.revision()!=revision
                    || status.progress()==null || status.reasonKey()==null || status.total()<0
                    || status.arrived()<0 || status.arrived()>status.total()
                    || !Double.isFinite(status.x()) || !Double.isFinite(status.y()) || !Double.isFinite(status.z()))continue;
            if(result.putIfAbsent(status.squad(),status)!=null)ambiguous.add(status.squad());
        }
        ambiguous.forEach(result::remove);
        return Map.copyOf(result);
    }
}
