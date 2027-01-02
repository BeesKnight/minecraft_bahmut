package ru.lastbahmut.platform;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import ru.lastbahmut.campaign.Campaign;

/** Input to the personal board. Only project nearby visible members of squads this player controls. */
final class InteractionSquads {
    private InteractionSquads() {}

    static Map<UUID,Long> visible(ServerPlayer player,Match match,List<Campaign.Unit> units) {
        var member=match.s.team.get(Match.id(player));
        if(!match.active() || match.s.paused || match.campaign==null || match.campaign.paused()
                || match.campaign.finished() || member==null || member.down>0 || member.respawn>0
                || member.needsRestore || !player.isAlive() || player.isSpectator()
                || !player.serverLevel().dimension().equals(MatchServer.FRONT)
                || match.s.transport.aboard(player))return Map.of();
        var controlled=match.campaign.squads(Match.id(player));
        if(controlled.isEmpty())return Map.of();
        var nearby=new HashMap<Long,UUID>();
        for(var mob:player.serverLevel().getEntitiesOfClass(Mob.class,player.getBoundingBox().inflate(5))) {
            if(!mob.getTags().contains(Actors.ALLY) || !mob.isAlive() || mob.isInvisibleTo(player)
                    || !mob.getPersistentData().contains("lbUnit") || !player.hasLineOfSight(mob))continue;
            nearby.put(mob.getPersistentData().getLong("lbUnit"),mob.getUUID());
        }
        if(nearby.isEmpty())return Map.of();
        var result=new HashMap<UUID,Long>();
        for(var unit:units) {
            var uuid=nearby.get(unit.id());
            if(uuid!=null && unit.human() && unit.health()>0 && controlled.contains(unit.squad())
                    && !match.campaign.rescue().wounded(unit.id()))result.put(uuid,unit.squad());
        }
        return Map.copyOf(result);
    }
}
