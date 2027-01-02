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

    private static Blueprint survey(Blueprint.Kind kind,int width,int first,int second) {
        var heights=new java.util.ArrayList<>(java.util.Collections.nCopies(width,first));
        heights.addAll(java.util.Collections.nCopies(width,second));
        var grade=new Blueprint.Grade(40-width/2,kind==WALL?79:80,width,heights,Math.max(first,second));
        return new Blueprint(kind,40,80,0,1,kind==WALL?0:4,grade);
    }

    private Blueprint.Material tile(Blueprint b,int hp,int x,int y,int z) {
        return b.cells(hp).stream().filter(c->c.x()==x && c.y()==y && c.z()==z)
                .findFirst().orElseThrow().tile();
    }

    @Test void guardSlitsFollowTheDefenderOnBothFacesOfASlope() {
        var high=survey(WALL,7,65,64);
        assertEquals(BAG,tile(high,200,42,64,80));
        assertEquals(BAG,tile(high,200,42,65,80));
        assertEquals(EMPTY,tile(high,200,42,66,80));
        assertEquals(BAGS_LOW,tile(high,200,40,66,80));
        var low=survey(WALL,7,63,64);
        assertEquals(BAGS_LOW,tile(low,200,42,64,80));
        assertEquals(EMPTY,tile(low,200,42,65,80));
        assertEquals(BAG,tile(low,200,40,64,80));
        assertEquals(BAGS_LOW,tile(low,100,40,64,80));
        assertEquals(high.cells(200).size(),high.cells(0).size());
    }

    @Test void uphillLipIsCutIntoTheBankAndRoofSpansTheTwoRanks() {
        var cut=survey(DITCH,4,64,65);
        assertEquals(FIRE_STEP,tile(cut,240,40,62,80));
        assertEquals(BAGS_LOW,tile(cut,240,40,64,81));
        assertEquals(EMPTY,tile(cut,240,40,65,81));
        assertEquals(DIRT,tile(cut,0,40,64,81));
        var sequence=BuildSequence.forPlan(cut);
        assertEquals(16,sequence.earth());
        assertTrue(sequence.steps().subList(0,sequence.earth()).stream()
                .anyMatch(c->c.x()==40 && c.z()==81 && c.y()==64 && c.tile()==EMPTY));
        var down=survey(DITCH,4,65,64);
        assertEquals(BAG,tile(down,240,40,64,81));
        for(var roof:List.of(survey(ROOF,4,64,65),survey(ROOF,4,65,64))) {
            assertEquals(TOP,tile(roof,180,40,66,80));
            assertEquals(TOP,tile(roof,180,40,66,81));
            assertEquals(BAGS_LOW,tile(roof,180,40,67,81));
        }
    }

    @Test void ruinedBatteryShedsItsRaisedFoundationsAndRebuildsTheSamePlatform() {
        var heights=new java.util.ArrayList<Integer>();
        for(int z=0;z<5;z++)heights.addAll(List.of(63,64,65,65,65));
        var gun=new Blueprint(GUN,40,80,0,1,0,new Blueprint.Grade(38,78,5,heights,65));
        assertTrue(gun.cells(0).stream().allMatch(c->c.tile()==EMPTY));
        var full=gun.cells(GUN.maxHealth);
        assertEquals(15,full.stream().filter(c->c.tile()==BRICK).count());
        assertEquals(full.size(),gun.cells(0).size());
        var steps=BuildSequence.forPlan(gun).steps();
        assertTrue(steps.subList(0,15).stream().allMatch(c->c.tile()==BRICK));
        assertEquals(full,new Gson().fromJson(new Gson().toJson(gun),Blueprint.class).cells(GUN.maxHealth));
    }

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
