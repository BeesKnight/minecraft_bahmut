package ru.lastbahmut.platform;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.voice.RadioSwitch;

/** Station audibility is calculated on the server thread. Audio threads only read immutable sets. */
final class Stations {
    static final class Receiver {
        String channel;
        String operator="";
        Receiver(String channel) { this.channel=channel; }
    }
    private static volatile Map<UUID,Set<String>> speakers=Map.of();
    static void clear() { speakers=Map.of(); }
    private static PostOffice.Loft local(Match m,ServerPlayer p) {
        if(m.campaign==null || !m.active() || p.isSpectator() || m.s.transport.aboard(p))return null;
        return Recon.office(m).lofts().stream().filter(site->site.active()
                && p.distanceToSqr(site.at().x(),site.at().y(),site.at().z())<=100).findFirst().orElse(null);
    }
    static boolean broadcasting(Match m,ServerPlayer p) {
        var site=local(m,p);
        var receiver=site==null?null:m.s.receivers.get(site.id());
        return receiver!=null && m.s.team.containsKey(receiver.operator)
                && RadioSwitch.transmitting(UUID.fromString(receiver.operator));
    }
    static String status(Match m,ServerPlayer p) {
        var site=local(m,p);
        if(site==null)return "Станция доступна в 10 блоках от действующего штаба.";
        Receiver r=m.s.receivers.get(site.id());
        String title="Штаб №"+site.id()+" · ";
        if(r==null)return title+"выкл.";
        var who=m.s.team.get(r.operator);
        return title+r.channel+(who==null?" · динамик":" · "+who.name+
                (RadioSwitch.transmitting(UUID.fromString(r.operator))?" · ● В ЭФИРЕ":" · передача по кнопке"));
    }
    static String set(Match m,ServerPlayer p,String mode) {
        var site=local(m,p);
        if(site==null)return status(m,p);
        var key=Match.id(p);
        if(!Set.of("off","talk","listen").contains(mode))return "station listen|talk|off";
        if(mode.equals("off"))m.s.receivers.remove(site.id());
        else {
            var receiver=new Receiver(m.s.team.get(key).channel);
            if(mode.equals("talk"))receiver.operator=key;
            m.s.receivers.put(site.id(),receiver);
        }
        m.note(p.getGameProfile().getName()+" · "+status(m,p));
        return status(m,p);
    }

    static void update(ServerLevel level,Match m) {
        if(m.s.receivers.isEmpty() || m.campaign==null || !m.active()) { clear(); return; }
        var result=new HashMap<UUID,Set<String>>();
        m.s.receivers.entrySet().removeIf(entry->{
            var loft=Recon.office(m).get(entry.getKey());
            if(loft==null || !loft.active())return true;
            Receiver radio=entry.getValue();
            boolean present=false;
            for(var p:level.players()) {
                var member=m.s.team.get(Match.id(p));
                if(member==null || p.isSpectator() || member.respawn>0 || m.s.transport.aboard(p) || p.hasDisconnected()
                        || p.distanceToSqr(loft.at().x(),loft.at().y(),loft.at().z())>100)continue;
                if(Match.id(p).equals(radio.operator) && radio.channel.equals(member.channel))present=true;
                result.computeIfAbsent(p.getUUID(),x->new HashSet<>()).add(radio.channel);
            }
            if(!present)radio.operator="";
            return false;
        });
        result.replaceAll((id,set)->Set.copyOf(set));
        speakers=Map.copyOf(result);
    }
    static boolean hears(UUID id,String frequency) {
        return speakers.getOrDefault(id,Set.of()).contains(frequency);
    }
}
