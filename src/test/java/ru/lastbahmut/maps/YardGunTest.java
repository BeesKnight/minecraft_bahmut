package ru.lastbahmut.maps;

import com.google.gson.Gson;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.MapPlan.GunChange;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.maps.MapPlan.YardProjection;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class YardGunTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final Gson JSON=new Gson();
    private static final Point BREECH=new Point(397,66,4200);
    private static final Point HUB=new Point(400,65,4200);

    private static Point at(GunChange c) {return new Point(c.x(),c.y(),c.z());}
    private static Tile original(Point p) {return MapPlan.forMap(MAP).tileAt(p.x(),p.y(),p.z());}
    private static YardProjection restore(YardProjection progress) {
        var copy=JSON.fromJson(JSON.toJson(progress),YardProjection.class);
        copy.validate(MAP,true);
        return copy;
    }

    @Test void onlyTheCarriageAndGunLeaveTheRotatedWestPlatform() {
        var next=new HashMap<Point,Tile>();
        var footprint=MapPlan.yardGunChanges(MAP);
        for(var c:footprint) {
            assertNull(next.put(at(c),c.after()),c::toString);
            assertNotEquals(c.before(),c.after());
            assertEquals(original(at(c)),c.before(),c::toString);
            assertTrue(c.x()>=394 && c.x()<=400 && c.y()>=64 && c.y()<=67 && c.z()>=4194 && c.z()<=4204,c::toString);
        }
        assertEquals(IRON_BLOCK,original(BREECH));
        assertEquals(AIR,next.get(BREECH));
        assertEquals(SHUTTER_EAST,original(HUB));
        assertEquals(AIR,next.get(HUB));
        for(int z=4194;z<=4202;z++)assertEquals(AIR,next.get(new Point(397,66,z)),"barrel "+z);
        for(int x:new int[]{395,399})for(int z=4200;z<=4204;z++)
            assertEquals(BROWN_CARPET,next.get(new Point(x,64,z)));
        assertEquals(DARK_OAK_SLAB,next.get(new Point(396,64,4203)));
        assertEquals(DARK_OAK_SLAB,next.get(new Point(398,64,4203)));
        assertEquals(CHAIN_X,next.get(new Point(397,64,4203)));
        var remains=Map.of(new Point(397,63,4200),SPRUCE_PLANKS,new Point(401,64,4200),PACKED_MUD,
                new Point(401,64,4205),CARTOGRAPHY_TABLE,new Point(401,66,4204),LANTERN,
                new Point(401,64,4204),BARREL_Z,new Point(612,66,4200),IRON_BLOCK);
        remains.forEach((p,tile)->{
            assertEquals(tile,original(p),p::toString);
            assertFalse(next.containsKey(p));
        });
        for(String profile:new String[]{"mill","blitz","normal"})
            assertTrue(MapPlan.yardGunChanges(BattleMap.load(profile)).isEmpty());
    }

    @Test void eitherHalfMayLoadFirstAndBothSurviveReloadWithoutRepeatedWrites() {
        for(int first:new int[]{24,25}) {
            var progress=new YardProjection();
            var written=new HashSet<Point>();
            assertFalse(progress.project(MAP,(x,z)->false,c->fail("forced unloaded chunk")));
            progress=restore(progress);
            assertFalse(progress.project(MAP,(x,z)->x==first && z==262,c->{
                assertEquals(first,c.x()>>4);
                return written.add(at(c));
            }));
            assertEquals(first==24,written.contains(BREECH));
            assertEquals(first==25,written.contains(HUB));
            var partly=restore(progress);
            assertThrows(IllegalArgumentException.class,()->partly.validate(MAP,false));
            assertTrue(partly.project(MAP,(x,z)->true,c->{
                assertNotEquals(first,c.x()>>4);
                return written.add(at(c));
            }));
            assertEquals(MapPlan.yardGunChanges(MAP).size(),written.size());
            assertTrue(restore(partly).project(MAP,(x,z)->fail("checked chunk again"),c->fail("duplicate write")));
        }
    }

    @Test void aFailedLedgerWriteLeavesOnlyThatChunkPending() {
        var progress=new YardProjection();
        assertFalse(progress.project(MAP,(x,z)->true,c->!at(c).equals(HUB)));
        var retried=new HashSet<Point>();
        assertTrue(restore(progress).project(MAP,(x,z)->true,c->retried.add(at(c))));
        assertEquals(java.util.Set.of(HUB),retried);
    }

    @Test void infantryCanCrossTheClearedDeckAndTheCartCanMeetOnItsEastSide() {
        var navigation=new Navigation(MAP);
        assertFalse(navigation.free(397.5,4200.5));
        assertTrue(navigation.cartFits(405.5,4200.5));
        navigation.yardGunRemoved(true);
        assertTrue(navigation.clear(394.5,4200.5,400.5,4200.5));
        assertTrue(navigation.cartFits(397.5,4200.5));
        assertFalse(navigation.free(401.5,4200.5),"sandbags");
        assertFalse(navigation.free(612.5,4200.5),"eastern gun");
        navigation.cityGate(true);
        navigation.yardGunRemoved(true);
        assertTrue(navigation.free(397.5,4200.5));
        assertFalse(new Navigation(MAP).free(397.5,4200.5),"leaked into the common template");
        navigation.yardGunRemoved(false);
        assertFalse(navigation.free(397.5,4200.5));
    }
}
