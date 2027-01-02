package ru.lastbahmut.platform;

import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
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
    private record Context(Campaign.Player actor, Point origin, boolean radio, List<TeamSignals.Target> targets) {}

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

    /** A radio call needs another live receiver on the same frequency and in the same wing. */
    private static boolean radio(Match m,ServerPlayer player) {
        var sender = m.s.team.get(Match.id(player));
        if (sender==null || sender.channel.isBlank() || player.hasDisconnected()) return false;
        int wing = m.campaign.operationWing(Match.id(player));
        if (wing==0) return false;
        for (var receiver : player.serverLevel().players()) {
            if (receiver==player || receiver.hasDisconnected() || !receiver.isAlive()) continue;
            var peer=m.s.team.get(Match.id(receiver));
            if (peer==null || peer.needsRestore || peer.respawn>0 || m.campaign.operationWing(Match.id(receiver))!=wing)
                continue;
            if (sender.channel.equals(peer.channel) || sender.channel.equals("sos")
                    || Stations.hears(receiver.getUUID(),sender.channel)) return true;
        }
        return false;
    }

    static List<TeamSignals.View> visible(Match m, ServerPlayer player) {
        String id = Match.id(player);
        if (m.campaign==null || !m.s.team.containsKey(id)) return List.of();
        return m.campaign.teamSignals().view(m.campaign,id,radio(m,player)).stream().map(s ->
                new TeamSignals.View(s.id(),s.tick(),s.expires(),s.receivingGroup(),s.channel(),s.kind(),
                        s.targetId(),s.point(),name(m,s.sender()),name(m,s.helper()),s.status(),
                        s.replyTo(),s.nextSignalTick())).toList();
    }

    private static String name(Match m, String id) {
        if (id.isEmpty()) return "";
        var member = m.s.team.get(id);
        return member==null || m.campaign.operationWing(id)==0 ? "—" : member.name;
    }

    private static Context context(Match m, ServerPlayer p) {
        var actor = actor(m,p);
        if (actor==null || m.campaign.operationWing(actor.id())==0) return null;
        int y = actor.active()?p.getBlockY():(int)Math.floor(m.s.team.get(actor.id()).injury.y);
        var origin = new Point((int)Math.floor(actor.x()),y,(int)Math.floor(actor.z()));
        var targets = new ArrayList<TeamSignals.Target>();
        if (actor.active()) {
            targets.addAll(m.campaign.signalTargets(actor,origin));
            targets.addAll(m.s.works.signalTargets());
            targets.addAll(Recon.contacts(m,p));
            targets.removeIf(target -> !available(m,p,target));
        }
        return new Context(actor,origin,radio(m,p),List.copyOf(targets));
    }

    private static boolean available(Match m, ServerPlayer player, TeamSignals.Target target) {
        var at = target.point();
        var c = m.campaign;
        if (player.distanceToSqr(at.x()+.5,at.y(),at.z()+.5)>144
                || !player.serverLevel().hasChunk(at.x() >> 4,at.z() >> 4)) return false;
        if (target.kind()==Kind.HELP)
            return target.equals(Medics.localHelp(player.serverLevel(),player,m,target.id()));
        if (target.kind()!=Kind.CONTACT && (!c.friendlyAt(at.x(),at.z()) || c.withdrawal().closed(at.x(),at.z())))
            return false;
        return c.visible(player.getX(),player.getEyeY(),player.getZ(),at.x()+.5,at.y()+.5,at.z()+.5);
    }

    static TeamSignals.Options options(Match m, ServerPlayer player) {
        var ctx = context(m,player);
        if (ctx==null) return null;
        var options = m.campaign.teamSignals().options(m.campaign,ctx.actor(),ctx.origin(),ctx.radio(),ctx.targets());
        if (!options.kinds().contains(Kind.HELP) || Medics.personalHelp(player.serverLevel(),player,m)!=null)
            return options;
        var kinds = options.kinds().stream().filter(k -> k!=Kind.HELP).toList();
        return new TeamSignals.Options(options.replies(),kinds,options.channels(),
                options.nextSignalTick(),options.targets());
    }

    static Receipt issue(Match m, ServerPlayer player, String line, String[] words) {
        var ctx = context(m,player);
        if (ctx==null || words.length<2) return refused();
        var campaign = m.campaign;
        var signals = campaign.teamSignals();
        if (words[1].equals("done") && ctx.actor().active()) {
            var plan = campaign.operation(ctx.actor().id());
            if (plan!=null && plan.duty()>0 && line.equals(Board.done(plan.target().index(),plan.duty(),plan.duties()))
                    && signals.report(campaign,ctx.actor(),Channel.FIELD,ctx.origin(),plan.target().index(),plan.duty())>0)
                return sent(Kind.DONE.key());
            return refused();
        }
        try {
            if (words.length==4 && words[1].equals("reply")) {
                long id = Long.parseLong(words[2]);
                var reply = Status.valueOf(words[3].toUpperCase(Locale.ROOT));
                if (id>0 && signals.reply(campaign,ctx.actor(),id,reply,ctx.radio())) return sent(reply.key());
                return refused();
            }
            if (words.length!=2 && words.length!=4) return refused();
            var kind = Kind.valueOf(words[1].toUpperCase(Locale.ROOT));
            var channel = words.length==2 ? Channel.FIELD : Channel.valueOf(words[2].toUpperCase(Locale.ROOT));
            long id = words.length==2 ? 0 : Long.parseLong(words[3]);
            if (id<0 || kind==Kind.DONE || channel==Channel.RADIO && !ctx.radio()) return refused();
            if (kind==Kind.HELP && id==0 && Medics.personalHelp(player.serverLevel(),player,m)==null) return refused();
            var point = ctx.origin();
            if (id>0) {
                var target = ctx.targets().stream().filter(t -> t.kind()==kind && t.id()==id).findFirst();
                if (target.isEmpty()) return refused();
                point = target.get().point();
            }
            if (signals.send(campaign,ctx.actor(),ctx.origin(),ctx.radio(),ctx.targets(),kind,channel,point,id)>0)
                return sent(kind.key());
        } catch (IllegalArgumentException invalid) {
            return refused();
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
