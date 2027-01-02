package ru.lastbahmut.platform;

import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

final class TerrainCratersTest {
    @Test void steppedCraterCutsTheActualSurfaceAndCannotRemoveStructuresOrCrossings() {
        var map=BattleMap.load("long");
        var at=map.point("hollowBed");
        var plan=MapPlan.forMap(map);
        var cells=TerrainCraters.shape(map,at.x(),at.z(),3,c->plan.tileAt(c.x(),c.y(),c.z())==c.tile());
        assertTrue(at.y()<64);
        assertEquals(2,cells.stream().filter(c->c.x()==at.x() && c.z()==at.z()).count());
        assertTrue(cells.stream().anyMatch(c->c.y()==at.y()-2));
        assertTrue(cells.stream().allMatch(c->c.y()<map.feet(c.x(),c.z())));
        assertTrue(cells.stream().allMatch(c->plan.tileAt(c.x(),c.y(),c.z())==c.tile()));
        for(String name:List.of("bridge","hospital","human0")) {
            var p=map.point(name);
            assertTrue(TerrainCraters.shape(map,p.x(),p.z(),3,c->true).isEmpty());
        }
        var crossing=map.point("bridge");
        assertTrue(TerrainCraters.shape(map,map.point("westA").x(),crossing.z(),3,c->true).isEmpty());
        assertTrue(TerrainCraters.shape(map,at.x(),at.z(),3,c->false).isEmpty());
    }

    @Test void oneEngineerCanResumeAndRestoreOnlyTheirOwnCutOnce() {
        var map=BattleMap.load("long");
        var at=map.point("hollowBed");
        var navigation=new Navigation(map);
        assertEquals(at.y(),navigation.floor(at.x()+.5,at.z()+.5));
        var damage=new BattleDamage();
        var road=map.point("hollowWest");
        assertTrue(damage.mark(road.x(),road.z(),false,List.of(
                new BattleDamage.Cell(road.x(),road.y()-1,road.z(),BattleDamage.Surface.ROAD))));
        var impacts=new TerrainCraters();
        var hole=impacts.excavate(map,at.x(),at.z(),3,c->true);
        assertNotNull(hole);
        impacts.changed(damage);
        assertNull(impacts.excavate(map,at.x()+1,at.z(),3,c->true));
        String engineer=UUID.randomUUID().toString();
        assertTrue(impacts.assign(hole,engineer,5));
        assertFalse(impacts.assign(hole,engineer,6));
        var json=new Gson();
        var copy=json.fromJson(json.toJson(impacts),TerrainCraters.class);
        copy.restore(map,99,damage);
        assertEquals(impacts.overlay(),copy.overlay());
        navigation.changes("craters",copy.overlay());
        assertEquals(at.y()-2,navigation.floor(at.x()+.5,at.z()+.5));
        assertEquals(impacts.revision(),copy.revision());
        var assigned=copy.holes().getFirst();
        assertTrue(copy.busy(engineer));
        assertFalse(copy.finish(assigned,204));
        copy.interrupt(assigned);
        assertFalse(copy.finish(assigned,205));
        assertTrue(copy.assign(copy.holes().getFirst(),engineer,210));
        var other=copy.holes().getFirst();
        assertTrue(copy.finish(other,410));
        assertFalse(copy.finish(other,410));
        copy.changed(damage);
        assertEquals(1,copy.overlay().size());
        assertEquals(road.x(),copy.overlay().getFirst().x());
        assertTrue(copy.revision()>impacts.revision());
        navigation.changes("craters",copy.overlay());
        assertEquals(at.y(),navigation.floor(at.x()+.5,at.z()+.5));
    }

    @Test void highBurstsOnlyReachTheRimWithinTheirThreeDimensionalRadius() {
        var map=BattleMap.load("long");
        var p=map.point("hollowBed");
        var top=TerrainCraters.shape(map,p.x(),p.y()+3.,p.z(),3,c->true);
        assertEquals(1,top.size());
        assertEquals(p.y()-1,top.getFirst().y());
        assertTrue(TerrainCraters.shape(map,p.x(),p.y()+3.01,p.z(),3,c->true).isEmpty());
        assertTrue(TerrainCraters.shape(map,p.x(),Double.NaN,p.z(),3,c->true).isEmpty());
        assertTrue(TerrainCraters.shape(map,p.x(),Double.POSITIVE_INFINITY,p.z(),3,c->true).isEmpty());
        var full=TerrainCraters.shape(map,p.x(),p.z(),3,c->true);
        for(int i=1;i<full.size();i++)assertTrue(full.get(i-1).y()<=full.get(i).y());
    }

    @Test void aBuriedLowerLayerCannotBeForgedOrClaimedByTwoDamageLedgers() {
        var map=BattleMap.load("long");
        var p=map.point("hollowBed");
        var impacts=new TerrainCraters();
        var cut=impacts.excavate(map,p.x(),p.z(),3,c->true);
        var center=cut.removed().stream().filter(c->c.x()==p.x() && c.z()==p.z()).toList();
        assertEquals(2,center.size());
        var json=new Gson();
        var image=json.toJsonTree(impacts).getAsJsonObject();
        image.getAsJsonArray("holes").get(0).getAsJsonObject().add("removed",json.toJsonTree(List.of(center.getFirst())));
        var forged=json.fromJson(image,TerrainCraters.class);
        assertThrows(IllegalArgumentException.class,()->forged.restore(map,0,new BattleDamage()));
        var damage=new BattleDamage();
        damage.mark(p.x(),p.z(),false,List.of(
                new BattleDamage.Cell(p.x(),p.y()-1,p.z(),BattleDamage.Surface.ROAD)));
        assertThrows(IllegalArgumentException.class,()->impacts.restore(map,0,damage));
    }
}
