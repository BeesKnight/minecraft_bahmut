package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;
import static ru.lastbahmut.engineering.Blueprint.Material.*;

final class SlopeTest {
    private final BattleMap map=BattleMap.load("long");
    private final Point bed=map.point("hollowBed");

    @Test void cutRoofWallAndGarrisonUseTheLocalSurvey(){
        var cut=new Blueprint(DITCH,bed.x(),bed.z(),0,1,4).at(map);
        assertTrue(cut.feet()<64);
        var sequence=BuildSequence.forPlan(cut);
        assertEquals(16,sequence.earth());
        for(var c:sequence.steps().subList(0,sequence.earth())){
            int depth=cut.feet(c.x(),c.z())-c.y();
            assertTrue(depth==1 || depth==2);
            assertEquals(EMPTY,c.tile());
        }
        var roof=new Blueprint(ROOF,bed.x(),bed.z(),0,1,4).at(map);
        assertTrue(roof.cells(100).stream().allMatch(c->c.y()>roof.feet(c.x(),c.z())));
        var wall=new Blueprint(WALL,bed.x(),bed.z(),0,1).at(map);
        assertTrue(wall.cells(100).stream().allMatch(c->c.y()>=wall.feet(c.x(),c.z())));
        var team=new FortGarrison(List.of(),List.of(
                new FortGarrison.Ally("A",bed.x(),bed.y()-1,bed.z()),
                new FortGarrison.Ally("B",bed.x(),64,bed.z())));
        assertEquals("A",team.describe(cut));
        var gson=new Gson();
        assertEquals(cut,gson.fromJson(gson.toJson(cut),Blueprint.class));
        assertEquals(sequence,BuildSequence.forPlan(gson.fromJson(gson.toJson(cut),Blueprint.class)));
    }

    @Test void wallRearRankUsesItsOwnColumnHeight(){
        var west=map.point("hollowWest");
        var wall=new Blueprint(WALL,west.x()+12,west.z(),-1,0).at(map);
        int x=wall.x()+1,z=wall.z();
        assertNotEquals(wall.feet(),map.feet(x,z));
        var team=new FortGarrison(List.of(),List.of(
                new FortGarrison.Ally("A",x,map.feet(x,z),z),
                new FortGarrison.Ally("B",x,wall.feet(),z)));
        assertEquals("A",team.describe(wall));
    }

    @Test void gunPivotsOnALevelReinforcedPlatform(){
        var west=map.point("hollowWest");
        var gun=new Blueprint(GUN,west.x()+13,west.z(),0,1).at(map);
        assertFalse(gun.steep(map));
        var cells=gun.cells(GUN.maxHealth);
        assertTrue(cells.stream().anyMatch(c->c.tile()==BRICK));
        assertTrue(cells.stream().filter(c->c.tile()==BED || c.tile()==WHEEL).allMatch(c->c.y()==gun.feet()));
        var unique=new HashSet<Point>();
        for(var c:cells)assertTrue(unique.add(new Point(c.x(),c.y(),c.z())));
        for(int x=gun.minX();x<=gun.maxX();x++)for(int z=gun.minZ();z<=gun.maxZ();z++)
            if(gun.feet(x,z)<gun.feet())assertTrue(unique.contains(new Point(x,gun.feet()-1,z)));
    }
}
