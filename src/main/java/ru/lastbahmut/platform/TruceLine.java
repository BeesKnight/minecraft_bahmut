package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.maps.Grid;

/** The last legal footing is transient. A restored player outside the line returns to the fort. */
final class TruceLine {
    private TruceLine() {}

    static boolean closed(Match match) {
        return match.map!=null && match.map.sectors()>0 && (match.s.phase==Match.Phase.LOBBY
                || match.active() && match.campaign!=null && match.campaign.openingBattle()==null
                    && match.campaign.preparationLeft()>0);
    }

    static void check(ServerLevel level, Match m, ServerPlayer player) {
        if(!closed(m))return;
        var member=m.s.team.get(Match.id(player));
        if(member==null)return;
        int line=Grid.depth(m.map.length());
        if(player.getZ()<line) {
            if(player.onGround() && !player.isPassenger() && !player.isSpectator()
                    && player.getZ()<line-1 && player.getZ()>=0 && player.getX()>=0 && player.getX()<m.map.width())
                member.trucePosition=player.position();
            if(player.getZ()>=line-12 && player.tickCount%40==0)
                player.displayClientMessage(Component.translatable("lastbahmut.04.truce.boundary",line),true);
            return;
        }
        // Walking back across the line is not a logout. Keep a carried casualty with its bearer.
        if(m.s.transport.aboard(player))m.s.transport.disconnect(level,player,m);
        player.stopRiding();
        Vec3 at=member.trucePosition;
        if(at==null || at.z >= line || at.z < 0 || at.x < 0 || at.x >= m.map.width()
                || !level.noCollision(player,player.getBoundingBox().move(at.subtract(player.position())))
                || !level.getBlockState(net.minecraft.core.BlockPos.containing(at.x,at.y-.1,at.z)).blocksMotion()) {
            var spawn=m.map.spawn(true);
            at=new Vec3(spawn.x()+.5,spawn.y(),spawn.z()+.5);
        }
        player.teleportTo(at.x,at.y,at.z);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance=0;
        Medics.anchorStretcher(m,player);
        var wound=member.injury;
        if(wound!=null && wound.z>=line)wound.anchor(player);
        player.displayClientMessage(Component.translatable("lastbahmut.04.truce.return",line),true);
    }
}
