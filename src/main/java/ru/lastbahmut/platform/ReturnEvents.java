package ru.lastbahmut.platform;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.core.Playtest;
import ru.lastbahmut.core.ReturnWatch;
import ru.lastbahmut.core.ReturnWatch.Action;
import ru.lastbahmut.core.ReturnWatch.Site;
import ru.lastbahmut.maps.BattleMap.Point;

/** Server observations only. An accepted menu change or a spawn is not a return to action. */
final class ReturnEvents {
    private final Consumer<String> output;

    ReturnEvents(Consumer<String> output){this.output=output;}

    private static Playtest.Participant actor(Match m,Match.Member member) {
        return new Playtest.Participant(member.number,member.role(),m.s.profile);
    }
    void wounded(Match m,Match.Member member) {
        if(output==null || m.campaign==null)return;
        if(member.returnWatch!=null && member.returnWatch.observing())
            output.accept(member.returnWatch.stop(actor(m,member),m.time(),null));
        member.returnWatch=new ReturnWatch(m.time());
    }
    void arrived(Match m,Match.Member member,Point at) {
        if(output==null || member.returnWatch==null || m.campaign==null)return;
        var site=!at.equals(m.campaign.reinforcementPoint())?Site.POST:
                member.injury.returnHome?Site.HOME:Site.REAR;
        // Medics.tick runs just before the campaign advances.
        String row=member.returnWatch.arrived(actor(m,member),member.falls,site,m.time()+1,member.service.directCare());
        if(!row.isEmpty())output.accept(row);
    }
    void action(Match m,Match.Member member,Action action) {
        if(output==null || member==null || member.returnWatch==null || !member.returnWatch.observing()
                || member.down>0 || member.respawn>0 || !m.active() || m.s.paused)return;
        String row=member.returnWatch.stop(actor(m,member),m.time(),action);
        if(!row.isEmpty())output.accept(row);
    }
    void tick(Match m,List<ServerPlayer> players) {
        if(output==null || m.campaign==null)return;
        for(var player:players) {
            var member=m.s.team.get(Match.id(player));
            if(member==null || member.returnWatch==null || !member.returnWatch.observing() ||
                    !player.isAlive() || player.isSpectator() || m.s.transport.aboard(player))continue;
            if(member.returnWatch.helped(member.service.directCare()))action(m,member,Action.CARE);
            else if(m.campaign.securing(player.getX(),player.getZ()))action(m,member,Action.CAPTURE);
        }
    }
}
