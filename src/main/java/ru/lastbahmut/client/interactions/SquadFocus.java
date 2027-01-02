package ru.lastbahmut.client.interactions;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.lastbahmut.military.CommandPlan;

/** The entity UUID comes from the same personal snapshot as its squad. Never parse a nameplate. */
public record SquadFocus(Map<UUID,Long> fighters,long received) {
    public SquadFocus {
        fighters=Map.copyOf(fighters);
    }

    public long resolve(UUID entity,List<Long> owned,Map<Long,CommandPlan.View> plans,long now) {
        if(now<received || now-received>2000)return 0;
        var id=fighters.get(entity);
        if(id==null || id<=0 || !owned.contains(id))return 0;
        var plan=plans.get(id);
        return plan==null || plan.demobilizing() || plan.present()<=0?0:id;
    }
}
