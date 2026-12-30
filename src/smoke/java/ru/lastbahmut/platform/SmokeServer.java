package ru.lastbahmut.platform;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import ru.lastbahmut.maps.BattleMap;
import java.util.List;

/** Only the dedicated test profile can open this disposable save. Launch twice to test restart. */
@EventBusSubscriber(modid="lastbahmut",value=Dist.DEDICATED_SERVER)
public final class SmokeServer {
    @SubscribeEvent
    public static void verify(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("lastbahmut.serverCheck") || event.getServer().getTickCount()!=10) return;
        var server=event.getServer();
        var level=server.getLevel(MatchServer.FRONT);
        if (level==null) throw new IllegalStateException("Missing lastbahmut:front");
        var m=Match.of(level);
        if (m.s.phase==Match.Phase.EMPTY) {
            m.map=BattleMap.load("blitz");
            m.s.profile="blitz";
            m.s.mapVersion=m.map.version();
            m.s.team.put("00000000-0000-0000-0000-000000000001",new Match.Member("Tester"));
            m.start();
            var players=List.of(new ru.lastbahmut.campaign.Campaign.Player("00000000-0000-0000-0000-000000000001",250,50,true));
            for (int i=0;i<195;i++) m.campaign.tick(players,List.of());
            m.checkpoint();
            System.out.println("LB-SERVER CHECKPOINT "+m.time());
        } else {
            if (m.time()!=195 || m.campaign==null || !m.s.profile.equals("blitz") || m.s.team.size()!=1)
                throw new IllegalStateException("Failed to restore dedicated campaign");
            System.out.println("LB-SERVER RESTORED "+m.time());
        }
        server.halt(false);
    }
}
