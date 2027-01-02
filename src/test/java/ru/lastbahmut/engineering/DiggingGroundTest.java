package ru.lastbahmut.engineering;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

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

        // Replay the last writer at the three sampled heights of every column. The
        // flat generator supplies stone/dirt up to base, and air above the datum.
        var map=BattleMap.load(profile);
        int cells=map.width()*map.length();
        var soil=new byte[3][cells];
        for(int i=0;i<cells;i++){
            int y=map.feet(i%map.width(),i/map.width());
            for(int d=1;d<=3;d++)if(y-d>=base)soil[d-1][i]=1;
        }
        for(var fill:MapPlan.forMap(map).fills()) {
            for(int z=fill.z();z<fill.z()+fill.dz();z++)for(int x=fill.x();x<fill.x()+fill.dx();x++) {
                int index=z*map.width()+x, y=map.feet(x,z);
                int from=Math.max(1,y-fill.y()-fill.dy()+1),to=Math.min(3,y-fill.y());
                for(int d=from;d<=to;d++) {
                    boolean valid=switch(fill.tile()) {
                        case DIRT,SNOW_BLOCK -> true;
                        case COARSE_DIRT,PODZOL -> d==1;
                        case ANDESITE -> d>1;
                        default -> false;
                    };
                    soil[d-1][index]=(byte)(valid?0:1);
                }
            }
        }
        int supported=0;
        for(int i=0;i<cells;i++)if(soil[0][i]==0 && soil[1][i]==0) {
            if(soil[2][i]!=0)fail("Missing support at "+(i%map.width())+" / "+(i/map.width()));
            supported++;
        }
        assertTrue(supported>cells/2);
    }
}
