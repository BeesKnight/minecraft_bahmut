package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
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
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.platform.map.MapBuilder;

/** Vanilla GameTestServer bakes a flat preset with an empty dimension registry.
 * Parse the same level stem against its real registries and build in its disposable world. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class WorldTests {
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
        test.onEachTick(()->{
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
            test.succeed();
        });
    }
}
