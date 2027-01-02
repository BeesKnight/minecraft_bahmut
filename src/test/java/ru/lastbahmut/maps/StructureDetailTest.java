package ru.lastbahmut.maps;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.siege.FixedFort;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class StructureDetailTest {
    @ParameterizedTest
    @ValueSource(strings = {"blitz","normal","long"})
    void bothTowerStairwaysConnectTheLodestoneRoomToTheGallery(String id) {
        var map=BattleMap.load(id);
        var plan=MapPlan.forMap(map);
        for(boolean human:new boolean[]{true,false}) {
            int front=human?1:-1;
            var tower=map.magnets(human).get(2);
            int x=tower.x(),z=tower.z();
            assertEquals(LODESTONE,plan.tileAt(x,64,z));
            for(int y=64;y<=65;y++) {
                assertEquals(AIR,plan.tileAt(x,y,z+4*front));
                for(int i=0;i<=3;i++)assertEquals(AIR,plan.tileAt(x+i,y,z+3*front));
            }
            int stair=x+MagnetRoom.STAIR_X;
            for(int i=0;i<6;i++) {
                int row=z+(2-i)*front;
                assertEquals(human?SLATE_STAIRS_NORTH:SLATE_STAIRS_SOUTH,plan.tileAt(stair,64+i,row));
                for(int h=1;h<=3;h++)assertEquals(AIR,plan.tileAt(stair,64+i+h,row));
                assertFalse(MagnetRoom.TOWER.contains(stair+.5-x,row+.5-z));
            }
            int gap=Math.abs(map.point(human?"fort":"citadel").z()-31*front-z);
            for(int i=0;i<=2;i++)assertEquals(POLISHED_DEEPSLATE,plan.tileAt(x+i,69,z-3*front));
            for(int i=3;i<=gap+1;i++)for(int col=0;col<2;col++) {
                int row=z-i*front,h=i<=4?69:70;
                assertNotEquals(AIR,plan.tileAt(x+col,h,row));
                assertEquals(AIR,plan.tileAt(x+col,h+1,row));
                assertEquals(AIR,plan.tileAt(x+col,h+2,row));
                if(i==5)assertEquals(human?WOOD_STAIRS_NORTH:WOOD_STAIRS_SOUTH,plan.tileAt(x+col,h,row));
                if(i>4 && i<gap)for(int y=64;y<=66;y++)assertEquals(AIR,plan.tileAt(x+col,y,row));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"blitz","normal","long"})
    void twoStandardsRiseAboveTheCaptureZoneWithoutBlockingTheCentre(String id) {
        var map=BattleMap.load(id);
        var plan=new MapPlan(map);
        for(var flag:map.flags()) {
            assertEquals(WHITE_BANNER,plan.tileAt(flag.x(),flag.y(),flag.z()));
            assertEquals(AIR,plan.tileAt(flag.x(),flag.y()+1,flag.z()));
            for(int dx:new int[]{-3,3}) {
                assertEquals(SPRUCE_FENCE,plan.tileAt(flag.x()+dx,flag.y()+3,flag.z()+3));
                assertEquals(WHITE_BANNER,plan.tileAt(flag.x()+dx,flag.y()+4,flag.z()+3));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mill","blitz","normal","long"})
    void laddersAndLightsAreSupportedAndBothBridgeStatesCoverTheSameCells(String id) {
        var map = BattleMap.load(id);
        var plan = new MapPlan(map);
        int ladders = 0;
        for (var f : plan.fills()) {
            int dx=0, dy=-1, dz=0;
            switch(f.tile()) {
                case LADDER_EAST -> { dx=-1; dy=0; }
                case LADDER_WEST -> { dx=1; dy=0; }
                case LADDER_NORTH -> { dz=1; dy=0; }
                case LADDER_SOUTH -> { dz=-1; dy=0; }
                case HANGING_LIGHT, HANGING_SOUL -> dy=1;
                case LANTERN, SOUL_LANTERN, FLOWERS, LIT_CANDLES -> {}
                default -> { continue; }
            }
            for (int x=f.x();x<f.x()+f.dx();x++) for (int z=f.z();z<f.z()+f.dz();z++)
                for(int y=f.y();y<f.y()+f.dy();y++) {
                    if (plan.tileAt(x,y,z)!=f.tile()) continue;
                    Tile support = plan.tileAt(x+dx,y+dy,z+dz);
                    assertNotEquals(AIR,support,f::toString);
                    if (dy==0) ladders++;
                }
        }
        assertTrue(ladders>40);
        var intact = span(map,true);
        var destroyed = span(map,false);
        assertEquals(intact.keySet(),destroyed.keySet());
        assertTrue(destroyed.values().stream().allMatch(tile -> tile==AIR));
        intact.forEach((point,tile) -> assertEquals(tile,plan.tileAt(point.x(),point.y(),point.z())));
        var bridge = map.point("bridge");
        for (int dx=-3;dx<=3;dx++) for(int dz=-11;dz<=11;dz++) for(int y=64;y<=67;y++)
            assertEquals(AIR,plan.tileAt(bridge.x()+dx,y,bridge.z()+dz));
    }

    private static Map<Point,Tile> span(BattleMap map, boolean intact) {
        var cells = new HashMap<Point,Tile>();
        for (var f : MapPlan.bridge(map,intact))
            for(int x=f.x();x<f.x()+f.dx();x++) for(int y=f.y();y<f.y()+f.dy();y++)
                for(int z=f.z();z<f.z()+f.dz();z++) cells.put(new Point(x,y,z),f.tile());
        return cells;
    }

    @Test void restoringAllSixBunkersReturnsEveryDetailToItsOriginalBlock() {
        var map = BattleMap.load("long");
        var plan = new MapPlan(map);
        for (String id : FixedFort.IDS) {
            var damaged = new HashMap<Point,Tile>();
            var centre = map.point(id);
            int before = 1000;
            for (int hp : new int[]{750,500,250,0,1000}) {
                for (var c : MapPlan.bunkerChanges(map,id,before,hp)) {
                    var p = new Point(c.x(),c.y(),c.z());
                    if (c.y() < 67) assertTrue(Math.abs(centre.x()-c.x())>=2);
                    damaged.put(p,c.tile());
                }
                if (hp==0) damaged.forEach((p,t) -> { if (p.y()>64) assertEquals(AIR,t); });
                before=hp;
            }
            assertTrue(damaged.size()>400);
            damaged.forEach((p,tile) -> assertEquals(plan.tileAt(p.x(),p.y(),p.z()),tile,p::toString));
            for(int side : new int[]{-6,6}) for(int z=-2; z<=2; z++)
                assertEquals(AIR,plan.tileAt(centre.x()+side,65,centre.z()+z));
        }
    }

    @Test void convoyArchIsOpenWhileEachGateTowerHasAnOuterWall() {
        var map = BattleMap.load("blitz");
        var plan = new MapPlan(map);
        for (boolean human : new boolean[]{true,false}) for (int sign : new int[]{-1,1}) {
            var base = map.spawn(human);
            int z = base.z()+34*sign;
            for (int x=-4; x<=4; x++) for(int y=64;y<=67;y++) for (int f=-2;f<=2;f++)
                assertEquals(AIR,plan.tileAt(base.x()+x,y,z+f));
            for(int side : new int[]{-9,9}) {
                assertNotEquals(AIR,plan.tileAt(base.x()+side,64,z+3*sign));
                assertEquals(AIR,plan.tileAt(base.x()+side,64,z-3*sign));
            }
        }
    }

    @Test void evacuationWardAndWesternGuardPositionsStayClear() {
        var map = BattleMap.load("mill");
        var plan = new MapPlan(map);
        var hospital = map.point("hospital");
        var bunker = map.point("bunker");
        for (int y=64;y<=65;y++) {
            for (int z=-9;z<=4;z++) for (int x=-1;x<=1;x++)
                assertEquals(AIR,plan.tileAt(hospital.x()+x,y,hospital.z()+z));
            for (int z : new int[]{-4,0,4}) for(int x=-4;x<=4;x++)
                assertEquals(AIR,plan.tileAt(hospital.x()+x,y,hospital.z()+z));
            for (int z=-2;z<=2;z++)
                assertEquals(AIR,plan.tileAt(bunker.x()-5,y,bunker.z()+z));
        }
    }
}
