package ru.lastbahmut.platform;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.TeamSignals;
import ru.lastbahmut.campaign.TeamSignals.Channel;
import ru.lastbahmut.campaign.TeamSignals.Kind;
import ru.lastbahmut.campaign.TeamSignals.Status;
import ru.lastbahmut.core.Requests.Receipt;
import ru.lastbahmut.maps.BattleMap.Point;

final class FieldSignals {
    private static final Set<Kind> POSITION = Set.of(Kind.MARK,Kind.HELP,Kind.GO,Kind.HOLD,Kind.BACK);

    private static Campaign.Player actor(Match m, ServerPlayer player) {
        String id = Match.id(player);
        var member = m.s.team.get(id);
        if (member==null || member.needsRestore || member.respawn>0 || !player.isAlive()
                || m.campaign==null || !m.active() || m.s.paused || m.s.stalled || m.s.transport.aboard(player))
            return null;
        if (member.down>0) return new Campaign.Player(id,member.injury.x,member.injury.z,false);
        if (player.isSpectator()) return null;
        return new Campaign.Player(id,player.getX(),player.getZ(),true);
    }

    static List<TeamSignals.View> visible(Match m, ServerPlayer player) {
        String id = Match.id(player);
        if (m.campaign==null || !m.s.team.containsKey(id)) return List.of();
        return m.campaign.teamSignals().view(m.campaign,id).stream().map(s ->
                new TeamSignals.View(s.id(),s.tick(),s.expires(),s.receivingGroup(),s.channel(),s.kind(),
                        s.targetId(),s.point(),name(m,s.sender()),name(m,s.helper()),s.status(),
                        s.replyTo(),s.nextSignalTick())).toList();
    }

    private static String name(Match m, String id) {
        if (id.isEmpty()) return "";
        var member = m.s.team.get(id);
        return member==null || m.campaign.operationWing(id)==0 ? "—" : member.name;
    }

    static TeamSignals.Options options(Match m, ServerPlayer player) {
        var actor = actor(m,player);
        if (actor==null || m.campaign.operationWing(actor.id())==0) return null;
        var options = m.campaign.teamSignals().options(m.campaign,actor);
        var kinds = options.kinds().stream().filter(POSITION::contains).toList();
        return new TeamSignals.Options(options.replies(),kinds,kinds.isEmpty()?List.of():List.of(Channel.FIELD),
                options.nextSignalTick());
    }

    static Receipt issue(Match m, ServerPlayer player, String line, String[] words) {
        var actor = actor(m,player);
        if (actor==null || words.length<2) return refused();
        var campaign = m.campaign;
        var signals = campaign.teamSignals();
        if (words.length==4 && words[1].equals("reply")) {
            try {
                long id = Long.parseLong(words[2]);
                var reply = Status.valueOf(words[3].toUpperCase(Locale.ROOT));
                if (id>0 && signals.reply(campaign,actor,id,reply)) return sent(reply.key());
            } catch (IllegalArgumentException invalid) {
                return refused();
            }
            return refused();
        }
        var member = m.s.team.get(actor.id());
        int y = actor.active()?player.getBlockY():(int)Math.floor(member.injury.y);
        var point = new Point((int)Math.floor(actor.x()),y,(int)Math.floor(actor.z()));
        if (words[1].equals("done") && actor.active()) {
            var plan = campaign.operation(actor.id());
            if (plan!=null && plan.duty()>0 && line.equals(Board.done(plan.target().index(),plan.duty(),plan.duties()))
                    && signals.report(campaign,actor,Channel.FIELD,point,plan.target().index(),plan.duty())>0)
                return sent(Kind.DONE.key());
            return refused();
        }
        if (words.length!=2) return refused();
        for (var kind : POSITION) {
            if (kind.name().equalsIgnoreCase(words[1]) &&
                    signals.send(campaign,actor,kind,Channel.FIELD,point,0)>0) return sent(kind.key());
        }
        return refused();
    }

    private static Receipt sent(String key) {
        return new Receipt(ru.lastbahmut.core.Requests.Status.REPLY,"Передано","signal.sent",key);
    }

    private static Receipt refused() {
        return Receipt.translated("signal.refused","Сигнал недоступен.");
    }
}
