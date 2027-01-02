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

    // A single, replaceable HUD entry per squad. New frames of the same state do not extend it.
    private record Report(long revision,Progress progress,long tick) {}
    private final Map<Long,Report> reports=new HashMap<>();
    private Board frame;
    private Map<Long,Status> statuses=Map.of();

    public void clear() {
        frame=null;
        statuses=Map.of();
        reports.clear();
    }

    /** Called with the statuses belonging to this snapshot, on the client thread. */
    public void bind(Board incoming) {
        if(incoming==null || !incoming.member() || !incoming.phase().equals("ACTIVE")) {
            clear();
            return;
        }
        long tick=incoming.ticks();
        if(frame==null || !incoming.campaignId().equals(frame.campaignId())
                || tick<frame.ticks() || tick-frame.ticks()>100 || incoming.paused()
                || incoming.field().casualty() || frame.paused() || frame.field().casualty())clear();
        var snapshot=incoming.squadOrders().entrySet().stream()
                .filter(e->e.getKey()==e.getValue().status().squad()).map(e->e.getValue().status()).toList();
        var next=select(Set.copyOf(incoming.squads()),incoming.squadRevisions(),snapshot);
        reports.keySet().retainAll(next.keySet());
        for(var status:next.values()) {
            long id=status.squad();
            var before=statuses.get(id);
            if(before==null || before.revision()!=status.revision()) {
                reports.remove(id);
                continue;
            }
            if(before.progress()==status.progress())continue;
            var plan=incoming.field().commands().get(id);
            if(plan==null || plan.demobilizing())continue;
            if(status.progress()==Progress.BLOCKED || status.progress()==Progress.COMPLETE
                    && !plan.action().equals("follow") && !plan.action().equals("patrol"))
                reports.put(id,new Report(status.revision(),status.progress(),tick));
        }
        statuses=next;
        frame=incoming;
    }

    /** Prefer a new obstruction to an arrival. Never overwrite the player's actual selection. */
    public long recent(Board current,long selected) {
        if(current!=frame || reports.isEmpty())return -1;
        long choice=-1;
        int best=-1;
        for(var id:current.squads()) {
            var report=reports.get(id);
            if(report==null || current.ticks()-report.tick>=80)continue;
            var status=statuses.get(id);
            if(status==null || status.revision()!=report.revision || status.progress()!=report.progress)continue;
            int priority=(report.progress==Progress.BLOCKED?2:0)+(id==selected?1:0);
            if(priority>best) {
                best=priority;
                choice=id;
            }
        }
        return choice;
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
