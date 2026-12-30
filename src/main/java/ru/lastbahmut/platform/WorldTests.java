package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import com.mojang.authlib.GameProfile;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.dimension.LevelStem;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.platform.map.MapBuilder;

/** Vanilla GameTestServer bakes a flat preset with an empty dimension registry.
 * Parse the same level stem against its real registries and build in its disposable world. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class WorldTests {
    private static void mail(GameTestHelper test, Match m, FakePlayer scout, FakePlayer medic) {
        var world=test.getLevel();
        var id=Match.id(scout);
        var mark=m.s.intel.record(id,"test-patrol","Пехота",221,314,m.time());
        Predicate<Board.Mark> symbol=p -> p.kind().equals("intel") && p.x()==221 && p.z()==314;
        test.assertTrue(Views.forPlayer(scout,m).marks().stream().anyMatch(symbol)
                && Views.forPlayer(medic,m).marks().stream().noneMatch(symbol),"Private observation leaked");
        Orders.execute(world,scout,m,"dispatch "+mark.id()+" Мост");
        test.assertTrue(m.s.intel.available(id,m.time())==3,"Letter did not leave");
        var online=java.util.List.of(new Campaign.Player(id,scout.getX(),scout.getZ(),true));
        for(int i=0;i<5;i++)m.campaign.tick(online,java.util.List.of());
        Recon.tick(world,m,java.util.List.of(medic,scout));
        test.assertTrue(m.s.intel.received(m.time())==1 && Views.forPlayer(medic,m).marks().stream().noneMatch(symbol),
                "Letter was lost or published automatically");
        Orders.execute(world,medic,m,"publish");
        test.assertTrue(Views.forPlayer(medic,m).marks().stream().filter(symbol).count()==1
                && m.campaign.reports().size()==1,"Published mark missing, duplicated or absent from HQ forecast");
        System.out.println("LB-MAIL PASS private + flight + inbox + publish + forecast");
    }

    private static void care(GameTestHelper test, Match m) {
        var world = test.getLevel();
        var medic = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"Medic"));
        var ally = new FakePlayer(world,new GameProfile(UUID.randomUUID(),"Ally"));
        var players = java.util.List.<net.minecraft.server.level.ServerPlayer>of(ally,medic);
        m.s.leader = Match.id(medic);
        m.s.phase = Match.Phase.LOBBY;
        for (var player:players) {
            var home=m.map.spawn(true);
            player.setPos(home.x()+.5,home.y(),home.z()+.5);
            world.addNewPlayer(player);
            player.getInventory().add(new ItemStack(Items.EMERALD,7));
            Orders.execute(world,player,m,"join");
            test.assertTrue(Participants.enrolled(player),"Failed to enter match");
        }
        Orders.execute(world,medic,m,"kit medic");
        if(m.s.profile.equals("blitz"))Orders.execute(world,ally,m,"kit scout");
        Orders.execute(world,medic,m,"ready");
        Orders.execute(world,medic,m,"start");
        test.assertTrue(!m.active(),"Started with unready teammate");
        Orders.execute(world,ally,m,"ready");
        Orders.execute(world,medic,m,"start");
        test.assertTrue(m.active(),"Failed to start co-op");
        var patient=m.s.team.get(Match.id(ally));
        Orders.execute(world,medic,m,"deputy Ally");
        test.assertTrue(m.s.deputy.equals(Match.id(ally)),"Deputy assignment failed");
        MatchServer.succession(m,java.util.List.of(ally));
        test.assertTrue(m.s.leader.equals(Match.id(ally)),"Command was lost on disconnect");
        var home=m.map.spawn(true);
        medic.setPos(home.x()+.5,home.y(),home.z()+.5);
        ally.setPos(home.x()+.5,home.y(),home.z()+.5);
        if(m.campaign!=null)mail(test,m,ally,medic);
        Medics.wound(world,ally,m,patient);
        MatchServer.succession(m,players);
        test.assertTrue(m.s.leader.equals(Match.id(medic)),"No fallback to HQ on injury");
        test.assertTrue(ally.isSpectator() && patient.down>0,"Wounded player still in combat");
        var paper=medic.getInventory().countItem(Items.PAPER);
        var medicine=medic.getInventory().countItem(Items.HONEY_BOTTLE);
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<60;i++) Medics.tick(world,m,players);
        test.assertTrue(medic.getInventory().countItem(Items.PAPER)==paper-1,"Bandage not consumed once");
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<160;i++) Medics.tick(world,m,players);
        test.assertTrue(!ally.isSpectator() && patient.down==0 && patient.fieldRevived
                && ally.getHealth()==8 && medic.getInventory().countItem(Items.HONEY_BOTTLE)==medicine-1,
                "Field revival failed");
        var ward=m.map.point("hospital");
        medic.setPos(ward.x()+.5,64,ward.z()-9);
        ally.setPos(ward.x()+.5,64,ward.z()-9);
        Medics.wound(world,ally,m,patient);
        Orders.execute(world,medic,m,"aid");
        for(int i=0;i<60;i++) Medics.tick(world,m,players);
        Orders.execute(world,medic,m,"aid");
        test.assertTrue(patient.injury.care.helper()==null,"Repeated field revival accepted");
        Orders.execute(world,medic,m,"carry");
        test.assertTrue(patient.injury.care.lead()!=null,"Stretcher unavailable");
        for (int z=-8;z<=-5 && patient.injury.care.bed()==null;z++) {
            medic.setPos(ward.x()+.5,ward.y(),ward.z()+z+.5);
            Medics.tick(world,m,players);
        }
        if (m.mill!=null) {
            test.assertTrue(patient.injury.waitingForBed && patient.injury.care.bed()==null,
                    "Mill patients lost their reserved beds");
            Orders.execute(world,ally,m,"giveup");
        } else {
            test.assertTrue(patient.injury.care.bed()!=null,"Campaign hospital admission failed");
            for(int i=0;i<1200;i++) Medics.tick(world,m,players);
            test.assertTrue(ally.getHealth()==20 && !patient.fieldRevived && patient.down==0,"Hospital discharge failed");
        }
        for (var player:players) {
            Orders.execute(world,player,m,"leave");
            test.assertTrue(!Participants.enrolled(player) && player.getInventory().countItem(Items.EMERALD)==7,
                    "Original inventory not restored");
            world.removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
        System.out.println("LB-COOP PASS "+m.s.profile+" readiness + bandage + revival + carry + hospital + inventory");
    }

    @GameTest(template = "stand", timeoutTicks = 24000)
    public static void evacuation(GameTestHelper test) {
        var world = test.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) {
            test.fail("Only run this test in runGameTestServer");
            return;
        }
        try (var reader = new InputStreamReader(WorldTests.class.getResourceAsStream(
                "/data/lastbahmut/dimension/front.json"), StandardCharsets.UTF_8)) {
            var ops = world.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var stem = LevelStem.CODEC.parse(ops,JsonParser.parseReader(reader)).getOrThrow();
            test.assertTrue(stem.type().value().minY()==-64,"Unexpected terrain height");
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
        var map = BattleMap.load("mill");
        var builder = new MapBuilder(map,0);
        var bridge = map.point("bridge");
        var at = new BlockPos(bridge.x(),bridge.y()-1,bridge.z());
        var training = new Match();
        test.onEachTick(()->{
            if (training.active()) {
                MatchServer.advance(world,training,java.util.List.of());
                if (training.active()) return;
                var result = training.mill.view();
                test.assertTrue(training.s.phase == Match.Phase.FINISHED && result.tick()==2480
                        && result.saved()==6 && result.boxesDelivered()==20 && result.gunDelivered(),
                        "Unexpected training result: "+training.mill.report());
                System.out.println("LB-MILL RESULT "+result.tick()+" "+training.mill.report());
                test.succeed();
                return;
            }
            if (test.getTick()%2000==0) System.out.println("LB-MAP "+builder.cursor()+"/"+builder.total());
            if (!builder.tick(world,4096)) return;
            test.assertTrue(world.getBlockState(at).isSolid(),"Missing bridge deck");
            MapBuilder.setBridge(world,map,false);
            test.assertTrue(!world.getBlockState(at).isSolid(),"Broken bridge still has a road");
            MapBuilder.setBridge(world,map,true);
            test.assertTrue(world.getBlockState(at).isSolid(),"Cannot restore bridge");
            var m = new Match();
            m.map = map;
            m.s.mapVersion = map.version();
            m.s.profile = "mill";
            m.s.variant = "close-entry";
            m.start();
            m.mill.advance(800);
            var restored = new Match();
            restored.restore(m.bytes());
            restored.mill.advance(3000);
            MillSession.View result = restored.mill.view();
            test.assertTrue(result.saved()==6 && result.boxesDelivered()==17 && result.lastArrivalTick()==3560,
                    "Incorrect result after restoring an evacuation");
            training.map = map;
            training.s.mapVersion = map.version();
            training.s.profile = "mill";
            care(test,training);
            var field = new Match();
            field.map=BattleMap.load("blitz");
            field.s.profile="blitz";
            field.s.mapVersion=field.map.version();
            care(test,field);
        });
    }
}
