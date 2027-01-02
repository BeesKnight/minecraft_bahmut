package ru.lastbahmut.engineering;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import static org.junit.jupiter.api.Assertions.*;

final class DiggingGroundTest {
    private static JsonObject data(String path) throws IOException {
        try(var stream=DiggingGroundTest.class.getResourceAsStream("/data/lastbahmut/"+path+"/front.json")) {
            assertNotNull(stream);
            return JsonParser.parseString(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"long","blitz","normal"})
    void theShippedArenaHasSupportUnderEveryDiggableSurface(String profile) throws IOException {
        int base=data("dimension_type").get("min_y").getAsInt();
        var layers=data("dimension").getAsJsonObject("generator").getAsJsonObject("settings").getAsJsonArray("layers");
        for(var layer:layers) {
            var value=layer.getAsJsonObject();
            String block=value.get("block").getAsString();
            int top=base+value.get("height").getAsInt();
            for(int y=base;y<top;y++) {
                if(y==61 || y==62)assertEquals("minecraft:dirt",block);
                if(y==63)assertEquals("minecraft:grass_block",block);
            }
            base=top;
        }
        assertEquals(64,base);

        // Start on the flat generator. Replay every overwrite of Y61..63, including winter snow.
        var map=BattleMap.load(profile);
        int cells=map.width()*map.length();
        var soil=new byte[3][cells];
        for(var fill:MapPlan.forMap(map).fills()) {
            for(int y=Math.max(61,fill.y());y<Math.min(64,fill.y()+fill.dy());y++) {
                boolean valid=y<63?fill.tile()==MapPlan.Tile.DIRT:switch(fill.tile()) {
                    case COARSE_DIRT, DIRT, SNOW_BLOCK, PODZOL -> true;
                    default -> false;
                };
                for(int z=fill.z();z<fill.z()+fill.dz();z++) {
                    int start=z*map.width()+fill.x();
                    Arrays.fill(soil[y-61],start,start+fill.dx(),(byte)(valid?0:1));
                }
            }
        }
        int supported=0;
        for(int i=0;i<cells;i++)if(soil[2][i]==0 && soil[1][i]==0) {
            if(soil[0][i]!=0)fail("Missing support at "+(i%map.width())+" / "+(i/map.width()));
            supported++;
        }
        assertTrue(supported>cells/2);
    }
}
