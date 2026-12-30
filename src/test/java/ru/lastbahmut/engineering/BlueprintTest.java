package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import ru.lastbahmut.maps.BattleMap;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;
import static ru.lastbahmut.engineering.Blueprint.Material.*;

final class BlueprintTest {
    @ParameterizedTest
    @EnumSource(Blueprint.Kind.class)
    void rotationPreservesEveryCellExactlyOnce(Blueprint.Kind kind) {
        int count=new Blueprint(kind,50,80,0,1).cells(kind.maxHealth).size();
        for(int[] axis:new int[][]{{0,1},{0,-1},{1,0},{-1,0}}) {
            var b=Blueprint.ahead(kind.name(),50,80,axis[0],axis[1]);
            var cells=b.cells(kind.maxHealth);
            assertEquals(count,cells.size());
            assertEquals(count,cells.stream().map(c -> c.x()+"/"+c.y()+"/"+c.z()).distinct().count());
            assertTrue(cells.stream().allMatch(c -> c.x()>=b.minX() && c.x()<=b.maxX() && c.z()>=b.minZ() && c.z()<=b.maxZ()));
            assertTrue(cells.stream().noneMatch(c -> c.x()==50 && c.z()==80));
            assertEquals(count,b.cells(0).size());
        }
    }

    @Test void noDiggingPastTheFloorOrUnderAnExistingSection() {
        var b=Blueprint.ahead("trench",10,10,0,1);
        assertEquals(6,b.cells(100).size());
        assertTrue(b.cells(100).stream().allMatch(c -> c.y()>=62 && c.y()<=63 && c.tile()==EMPTY));
        assertEquals(2,b.cells(100).stream().filter(c->c.y()==62).count());
        assertTrue(b.intersects(Blueprint.ahead("wall",10,10,0,1)));
        assertFalse(b.intersects(Blueprint.ahead("trench",10,12,0,1)));
        assertThrows(IllegalArgumentException.class,()->Blueprint.ahead("gun",10,10,1,1));
        assertThrows(IllegalArgumentException.class,()->Blueprint.ahead("unknown",10,10,1,0));
    }

    @Test void preserveRoadsBoundariesAndObjectives() {
        var map=BattleMap.load("blitz");
        for(var p:map.flags()) assertTrue(new Blueprint(BUNKER,p.x(),p.z(),1,0).protects(map));
        for(var p:map.magnets(false)) assertTrue(new Blueprint(GUN,p.x(),p.z(),1,0).protects(map));
        assertTrue(new Blueprint(TRENCH,250,163,1,0).protects(map));
        assertTrue(new Blueprint(TRENCH,70,330,1,0).protects(map));
        assertTrue(new Blueprint(TRENCH,1,380,0,1).protects(map));
        assertFalse(new Blueprint(GUN,109,153,1,0).protects(map));
    }

    @Test void laborRoleAndDamageStages() {
        assertTrue(TRENCH.canBuild("medic"));
        assertTrue(GUN.canBuild("sapper"));
        assertFalse(BUNKER.canBuild("sapper"));
        assertEquals(0,Blueprint.labor(0,0));
        assertEquals(10,Blueprint.labor(1,0));
        assertEquals(16,Blueprint.labor(2,0));
        assertEquals(19,Blueprint.labor(3,0));
        assertEquals(13,Blueprint.labor(1,1));
        var b=new Blueprint(BUNKER,10,20,0,-1);
        assertTrue(b.cells(450).stream().anyMatch(c->c.tile()==CRACKED));
        assertTrue(b.cells(300).stream().anyMatch(c->c.y()==67 && c.tile()==EMPTY));
        assertTrue(b.cells(150).stream().anyMatch(c->c.y()==64 && c.z()==17 && c.tile()==EMPTY));
        assertTrue(b.cells(0).stream().allMatch(c->c.tile()==(c.y()<64?DIRT:EMPTY)));
    }

    @Test void shotChecksArcAndResumesSameFlightFromSavedState() {
        var gun=new Blueprint(GUN,100,100,0,1);
        assertThrows(IllegalArgumentException.class,()->Shell.fire(gun,100,139,20));
        assertThrows(IllegalArgumentException.class,()->Shell.fire(gun,100,341,20));
        assertThrows(IllegalArgumentException.class,()->Shell.fire(gun,100,10,20));
        assertThrows(IllegalArgumentException.class,()->Shell.fire(gun,Integer.MAX_VALUE,Integer.MIN_VALUE,20));
        assertEquals(20,Shell.fire(gun,100,140,20).duration());
        var shell=Shell.fire(gun,100,340,20);
        assertEquals(140,shell.arrival());
        var json=new Gson();
        Shell restored=json.fromJson(json.toJson(shell),Shell.class);
        assertEquals(shell.at(80),restored.at(80));
        assertTrue(restored.at(80).y()>80);
        assertEquals(new Shell.Position(100.5,64,340.5),restored.at(140));
    }
}
