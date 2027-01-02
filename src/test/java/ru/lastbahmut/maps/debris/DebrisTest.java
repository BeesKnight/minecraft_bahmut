package ru.lastbahmut.maps.debris;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MapPlan;
import static org.junit.jupiter.api.Assertions.*;

final class DebrisTest {
    @Test void catalogOwnsExactlyTheBlocksPaintedAboveGround() {
        for(String profile:List.of("mill","blitz","normal","long")) {
            var map=BattleMap.load(profile);
            var plan=MapPlan.forMap(map);
            var ids=new HashSet<String>();
            var owned=new HashSet<BattleMap.Point>();
            assertEquals(map.sectors()==0,plan.debris().isEmpty());
            for(var d:plan.debris()) {
                assertTrue(ids.add(d.id()));
                assertTrue(d.intact(plan::tileAt),d::id);
                assertEquals(map.id()+"/"+map.version()+"/"+map.seed()+"/"+d.kind().name()+"/"
                        +d.at().x()+"/"+d.at().z(),d.id());
                assertTrue(d.id().length()<=96);
                assertEquals(Grid.sector(d.at().z(),map.length()),d.sector());
                int previous=Integer.MAX_VALUE;
                for(var c:d.blocks()) {
                    assertTrue(c.y()<=previous);
                    previous=c.y();
                    assertTrue(owned.add(new BattleMap.Point(c.x(),c.y(),c.z())));
                    assertEquals(c.tile(),plan.tileAt(c.x(),c.y(),c.z()),d::id);
                    assertNotEquals(MapPlan.Tile.AIR,plan.tileAt(c.x(),c.y()-1,c.z()),d::id);
                    assertTrue(c.y()>=map.feet(c.x(),c.z()));
                    assertFalse(Set.of(MapPlan.Tile.BARREL,MapPlan.Tile.LODESTONE,MapPlan.Tile.CRAFTING_TABLE,
                            MapPlan.Tile.AIR,MapPlan.Tile.FURNACE,MapPlan.Tile.SPRUCE_LEAVES,
                            MapPlan.Tile.WEATHERED_COPPER,MapPlan.Tile.COPPER_GRATE).contains(c.tile()));
                }
                for(var c:d.scars()) {
                    assertEquals(map.feet(c.x(),c.z())-1,c.y());
                    assertEquals(c.tile(),plan.tileAt(c.x(),c.y(),c.z()));
                }
            }
        }
    }

    @Test void evenReservedLandmarksCannotOverwriteForeignBlocksOrSpanAir() {
        var map=BattleMap.load("long");
        var at=map.point("hollowLog");
        for(var conflict:List.of(MapPlan.Tile.BARREL,MapPlan.Tile.AIR)) {
            int y=conflict==MapPlan.Tile.AIR?at.y()-1:at.y();
            assertThrows(IllegalArgumentException.class,()->Debris.generate(map,(x,z,r)->false,(x,h,z)->{
                if(x==at.x() && z==at.z() && h==y)return conflict;
                return h<map.feet(x,z)?MapPlan.Tile.SNOW_BLOCK:MapPlan.Tile.AIR;
            }));
        }
    }

    @Test void freshPlansHaveStableOwnershipIncludingCrossChunkWrecks() {
        var map=BattleMap.load("long");
        var first=MapPlan.forMap(map).debris();
        assertEquals(first,new MapPlan(map).debris());
        assertTrue(first.stream().anyMatch(d->d.blocks().stream()
                .map(c->(c.x()>>4)+(c.z()>>4)*1024).distinct().count()>1));
        assertEquals(Set.of(Debris.Kind.values()),first.stream().map(Debris::kind).collect(java.util.stream.Collectors.toSet()));
        for(int i=0;i<2;i++) {
            var d=first.get(i);
            assertEquals(new BattleMap.Point(540+8*i,61,460),d.at());
            assertEquals(i==0?Debris.Kind.LOG:Debris.Kind.FENCE,d.kind());
        }
    }
}
