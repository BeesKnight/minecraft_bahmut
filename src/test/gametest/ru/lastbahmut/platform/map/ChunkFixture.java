package ru.lastbahmut.platform.map;

import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import ru.lastbahmut.maps.BattleMap;

/** GameTest's disposable dimension lacks the front's chunk-load hook. Run the same paint pass explicitly. */
public final class ChunkFixture {
    private ChunkFixture() {}
    public static void paint(ServerLevel level,BattleMap map,int cx,int cz) {
        if(!(level.getServer() instanceof GameTestServer))throw new IllegalStateException("GameTest only");
        new CampaignChunks(map).paint(level,level.getChunk(cx,cz));
    }
}
