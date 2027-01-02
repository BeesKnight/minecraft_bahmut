package ru.lastbahmut.platform;

import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.*;
import ru.lastbahmut.network.SurveyLink;

/** Only the server selects the window. No requests for arbitrary distant parts of the map. */
final class SurveyFeed {
    private SurveyFeed() {}
    private static final WeakHashMap<net.minecraft.server.network.ServerGamePacketListenerImpl,TerrainWindow> sent
            =new WeakHashMap<>();
    private static final int SIZE=16;

    static TerrainWindow last(ServerPlayer p) {
        return sent.get(p.connection);
    }

    static void update(Match m,ServerPlayer p) {
        if(p.isFakePlayer() || p.hasDisconnected())return;
        var last=sent.get(p.connection);
        var member=m.s.team.get(Match.id(p));
        long serial=last==null?1:last.serial()+1;
        TerrainWindow next;
        if(!m.active() || m.campaign==null || !"long".equals(m.s.profile) || member==null
                || member.down>0 || member.respawn>0 || member.needsRestore || !p.isAlive()
                || p.isSpectator() || !p.serverLevel().dimension().equals(MatchServer.FRONT)) {
            if(last==null || last.columns().isEmpty())return;
            next=new TerrainWindow(last.campaignId(),serial,last.x(),last.z(),last.width(),last.length(),
                    last.versions(),List.of());
        } else {
            int x=Math.clamp(p.getBlockX()-SIZE/2,0,m.map.width()-SIZE);
            int z=Math.clamp(p.getBlockZ()-SIZE/2,0,m.map.length()-SIZE);
            var view=TerrainView.sample(m,x,z,SIZE,SIZE,(u,v)->{
                if(p.serverLevel().getChunkSource().getChunkNow(u>>4,v>>4)==null)return false;
                var nav=m.campaign.navigation();
                double tx=u+.5,tz=v+.5,ty=nav.floor(tx,tz);
                return ty>0 && Math.abs(ty-p.getY())<=6 && m.campaign.clearAir(p.getX(),p.getZ(),tx,tz)
                        && nav.visible(p.getX(),p.getEyeY(),p.getZ(),tx,ty+.25,tz);
            });
            next=new TerrainWindow(m.s.campaignId,serial,x,z,SIZE,SIZE,
                    new Versions(view.revision(),view.roadRevision(),view.clearanceRevision()),
                    view.columns().stream().map(SurveyFeed::column).toList());
        }
        if(last!=null && last.campaignId().equals(next.campaignId()) && last.x()==next.x() && last.z()==next.z()
                && last.versions().equals(next.versions()) && last.columns().equals(next.columns()))return;
        sent.put(p.connection,next);
        SurveyLink.send(p,next);
    }

    private static Column column(TerrainView.Column c) {
        var road=Road.valueOf(c.road().name());
        var feature=c.feet()==0 || !c.debrisId().isEmpty() || road==Road.DAMAGED?Feature.BLOCKED:
                road==Road.RESERVED?Feature.WORK:road!=Road.NONE?Feature.ROAD:Feature.GROUND;
        return new Column(c.x(),c.z(),c.ground(),c.feet(),feature,road,c.debrisId());
    }
}
