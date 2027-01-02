package ru.lastbahmut.platform.map;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Fill;
import ru.lastbahmut.maps.MapPlan.Tile;

import static org.junit.jupiter.api.Assertions.*;

final class ChunkRasterTest {
    @Test void sparseRemoteEditsWinAfterCutsBuildingsAndRestarts() {
        var fills=List.of(new Fill(Tile.SNOW_BLOCK,16,63,0,16,1,16),new Fill(Tile.AIR,16,57,0,3,7,3),
                new Fill(Tile.DIRT,16,56,0,3,1,3),new Fill(Tile.BARREL,16,57,0,1,1,1));
        var edits=List.of(new ChunkRaster.Edit<>(16,57,0,Tile.AIR),
                new ChunkRaster.Edit<>(16,56,0,Tile.POLISHED_ANDESITE),
                new ChunkRaster.Edit<>(31,106,15,Tile.LANTERN));
        var result=ChunkRaster.compose(1,0,-64,320,fills,edits,Fill::tile,Tile[]::new);
        assertEquals(56,result.low());
        assertEquals(Tile.POLISHED_ANDESITE,result.states()[0]);
        assertEquals(Tile.AIR,result.states()[256]);
        assertEquals(Tile.AIR,result.states()[7*256]);
        assertEquals(Tile.SNOW_BLOCK,result.states()[7*256+3]);
        assertEquals(Tile.LANTERN,result.states()[result.states().length-1]);
        assertNull(result.states()[1+8*256]);
        var delta=ChunkRaster.compose(1,0,-64,320,List.of(),edits,Fill::tile,Tile[]::new);
        assertEquals(Tile.AIR,delta.states()[256]);
        assertNull(delta.states()[7*256+3]);
    }

    @Test void refuseCrossChunkOrOutOfDimensionWritesBeforeAssigningMaterial() {
        for(var bad:List.of(new Fill(Tile.AIR,15,63,0,2,1,1),
                new Fill(Tile.AIR,1,319,1,1,2,1),new Fill(Tile.AIR,0,-65,0,1,1,1)))
            assertThrows(IllegalArgumentException.class,()->ChunkRaster.compose(0,0,-64,320,
                    List.of(bad),List.of(),f->fail(),Tile[]::new));
        assertThrows(IllegalArgumentException.class,()->ChunkRaster.compose(0,0,-64,320,
                List.of(),List.of(new ChunkRaster.Edit<>(0,319,16,Tile.AIR)),Fill::tile,Tile[]::new));
    }

    @Test void everyChunkOnAllProfilesHasTheSameRasterInReverseLoadOrder() {
        for(String profile:List.of("blitz","normal","long","mill")) {
            var map=BattleMap.load(profile);
            var plan=MapPlan.forMap(map);
            int width=Math.ceilDiv(map.width(),16),height=Math.ceilDiv(map.length(),16);
            int[] digests=new int[width*height];
            for(int i=0;i<digests.length;i++)digests[i]=digest(plan,i%width,i/width);
            for(int i=digests.length-1;i>=0;i--)
                assertEquals(digests[i],digest(plan,i%width,i/width));
        }
    }

    private static int digest(MapPlan plan,int cx,int cz) {
        var raster=ChunkRaster.compose(cx,cz,-64,320,plan.chunk(cx,cz),List.of(),Fill::tile,Tile[]::new);
        return 31*raster.low()+Arrays.hashCode(raster.states());
    }
}
