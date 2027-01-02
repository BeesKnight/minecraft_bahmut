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
    public static void caption(net.minecraft.server.MinecraftServer server,java.util.UUID id) {
        server.execute(()->{
            var player=server.getPlayerList().getPlayer(id);
            if(player!=null && player.serverLevel().dimension().equals(MatchServer.FRONT))
                Skirmish.notice(player,ru.lastbahmut.api.FieldCue.BLOCK);
        });
    }

    public static void wound(net.minecraft.server.MinecraftServer server,java.util.UUID id) {
        server.execute(()->{
            var level=server.getLevel(MatchServer.FRONT);
            var match=Match.of(level);
            var player=server.getPlayerList().getPlayer(id);
            if(match.active() && player!=null && player.level()==level && match.s.team.containsKey(id.toString()))
                Medics.wound(level,player,match,match.s.team.get(id.toString()));
        });
    }

    /** Set up the state after identification. The actual send still goes through the client key mapping. */
    public static void observation(net.minecraft.server.MinecraftServer server,java.util.UUID scout) {
        server.execute(()->{
            var match=Match.of(server.getLevel(MatchServer.FRONT));
            if(match.active() && match.s.team.containsKey(scout.toString()))
                match.s.intel.record(scout.toString(),"exercise","Батарея",230,166,match.time());
        });
    }

    @SubscribeEvent
    public static void verify(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("lastbahmut.serverCheck") || event.getServer().getTickCount()!=10) return;
        var server=event.getServer();
        var level=server.getLevel(MatchServer.FRONT);
        if (level==null) throw new IllegalStateException("Missing lastbahmut:front");
        var m=Match.of(level);
        if(Boolean.getBoolean("lastbahmut.winterCheck")) {
            winter(level,m);
            server.halt(false);
            return;
        }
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

    /** Exercise the real chunk serializer, including a change outside the mod's block ledger. */
    private static void winter(net.minecraft.server.level.ServerLevel level,Match m) {
        String id="00000000-0000-0000-0000-000000000001";
        var wall=new net.minecraft.core.BlockPos(538,70,4912);
        var sample=net.minecraft.world.level.block.Blocks.DIAMOND_BLOCK;
        if(m.s.phase==Match.Phase.EMPTY) {
            m.map=BattleMap.load("long");
            m.s.profile="long";
            m.s.mapVersion=m.map.version();
            m.s.buildVersion=ru.lastbahmut.platform.map.MapBuilder.version(m.map);
            m.s.team.put(id,new Match.Member("WinterScout"));
            m.s.leader=m.s.founder=id;
            ru.lastbahmut.platform.map.CampaignChunks.bind(level,m.map);
            m.start();
            var players=List.of(new ru.lastbahmut.campaign.Campaign.Player(id,500,100,true));
            for(int i=0;i<6600;i++)m.campaign.tick(players,List.of());
            if(!level.getBlockState(wall).isSolidRender(level,wall) || level.getBlockState(wall).is(sample)
                    || !level.getBiome(wall).is(net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS))
                throw new IllegalStateException("First visit to the winter wall failed");
            if(!level.setBlock(wall,sample.defaultBlockState(),2))
                throw new IllegalStateException("Failed to place the persistence marker");
            m.checkpoint();
            System.out.println("LB-WINTER-SERVER CHECKPOINT "+m.time());
        } else {
            if(m.time()!=6600 || !m.s.profile.equals("long") || m.campaign==null || m.campaign.solo()==null
                    || m.campaign.sightRange(32)!=12 || !level.getBlockState(wall).is(sample)
                    || !level.getBiome(wall).is(net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS)
                    || !level.getBlockState(new net.minecraft.core.BlockPos(508,64,100))
                            .is(net.minecraft.world.level.block.Blocks.CARTOGRAPHY_TABLE))
                throw new IllegalStateException("Lost terrain, solo escort or blizzard on restart");
            System.out.println("LB-WINTER-SERVER RESTORED "+m.time()+" terrain + distant wall + solo + weather");
        }
    }
}
