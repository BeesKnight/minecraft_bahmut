package ru.lastbahmut.maps;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class WinterTerrainTest {
    @Test void winterSignalsUseRealFriendlyLanternsAndTheLowerLampPointsHome() {
        var map=BattleMap.load("long");
        var plan=new MapPlan(map);
        for(int lane=0;lane<3;lane++) {
            int road=Grid.laneX(lane,map.width()), count=0;
            for(int z=WinterBeacons.FIRST;z<map.spawn(false).z();z+=WinterBeacons.STEP) {
                var lamp=WinterBeacons.nearest(road+.5,z+.5,slot->true,
                        (x,row)->plan.tileAt(x,WinterBeacons.HEIGHT,row)==HANGING_LIGHT);
                if(lamp==null)continue;
                count++;
                assertEquals(z,lamp.z());
                assertEquals(5,Math.abs(road-lamp.x()));
                int post=road+Integer.signum(lamp.x()-road)*WinterBeacons.POST;
                assertEquals(HANGING_LIGHT,plan.tileAt(post,lamp.y()-1,z-1));
                assertEquals(RED_TERRACOTTA,plan.tileAt(post,66,z));
                assertNull(WinterBeacons.nearest(road,z,slot->false,(x,row)->true));
                assertNull(WinterBeacons.nearest(road,z,slot->true,(x,row)->false));
                assertNull(WinterBeacons.nearest(road+25,z,slot->true,(x,row)->true));
            }
            assertTrue(count>=80,"Lane "+lane+" only has "+count+" lit rows");
        }
    }

    @Test void allThreeMapTablesFaceAnOpenAisleAndAChart() {
        var map=BattleMap.load("long");
        var plan=new MapPlan(map);
        for(String fort:List.of("fort","arsenal","citadel")) {
            int side=fort.equals("fort") ? 1:-1;
            var centre=map.point(fort);
            int x=centre.x(),z=centre.z();
            assertEquals(CARTOGRAPHY_TABLE,plan.tileAt(x+8*side,64,z));
            assertEquals(AIR,plan.tileAt(x+8*side,65,z));
            assertEquals(OAK_PLANKS,plan.tileAt(x+10*side,66,z));
            for(int sign : new int[]{-1,1}) {
                assertEquals(LIT_CANDLES,plan.tileAt(x+8*side,65,z+sign));
                assertEquals(WEATHERED_COPPER,plan.tileAt(x+10*side,66,z+sign));
                assertEquals(BOOKSHELF,plan.tileAt(x+10*side,65,z+3*sign));
            }
            for(int i=0;i<8;i++) for(int y=64;y<=66;y++)
                assertEquals(AIR,plan.tileAt(x+i*side,y,z),fort);
        }
    }

    @Test void continuousSnowWithLargeOpenAreasAndLandmarksInEverySector() {
        var map=BattleMap.load("long");
        var plan=new MapPlan(map);
        var ground=new MapPlan.Tile[map.width()*map.length()];
        var occupied=new boolean[ground.length];
        int tallTrees=0,snowCaps=0,signs=0,wires=0,signals=0;
        var heights=new int[map.sectors()];
        for(var f:plan.fills()) {
            if(f.tile()==SPRUCE_LOG && f.dy()>6) tallTrees++;
            if(f.tile()==WHITE_CARPET && f.y()>=68) snowCaps+=f.volume();
            if(f.tile()==CHAIN_Z && f.y()==70 && f.x()==map.spawn(true).x()-8) wires+=f.volume();
            if(f.tile()==WEATHERED_COPPER && f.y()==66) signs++;
            if(f.tile()==SPRUCE_LOG && f.y()==64 && f.dy()==15) signals++;
            int sector=Grid.sector(f.z(),map.length());
            if(f.tile()==SNOW_BLOCK) heights[sector]=Math.max(heights[sector],f.y()+f.dy()-1);
            for (int z=f.z();z<f.z()+f.dz();z++) {
                int i=z*map.width()+f.x();
                if (f.y()<=63 && f.y()+f.dy()>63) Arrays.fill(ground,i,i+f.dx(),f.tile());
                // Conservatively exclude columns even if they were cleared again.
                if (f.y()+f.dy()>64 && f.tile()!=AIR) Arrays.fill(occupied,i,i+f.dx(),true);
            }
        }
        assertTrue(tallTrees>3000);
        assertTrue(snowCaps>42000);
        assertTrue(wires>=100,"The telegraph line should link several pairs of intact poles");
        assertTrue(signs>=10,"Every major junction should have a visible direction board nearby");
        assertTrue(signals>=8,"Distant observers should have bearings on both flanks");
        for(int x:new int[]{0,map.width()-1}) assertEquals(BARRIER,plan.tileAt(x,82,3690));
        int size=map.width()*Grid.depth(map.length());
        for (int n=0;n<map.sectors();n++) {
            int count=0;
            for(int i=n*size;i<(n+1)*size;i++) {
                assertNotNull(ground[i]);
                if (!occupied[i] && ground[i]==SNOW_BLOCK) count++;
            }
            assertTrue(count>size*0.65,"No space for field works in sector "+n);
            assertTrue(heights[n]>=72,"No relief in sector "+n);
        }
        assertTrue(plan.total()<9_000_000,"Avoid redundant volume writes");
        assertTrue(plan.fills().size()<500_000,"Keep rows grouped instead of storing individual blocks");
    }

    @Test void footpathsAndTheOreRailroadHaveContinuousClearance() {
        var map=BattleMap.load("long");
        var plan=new MapPlan(map);
        WinterTrails.walk((x,z)-> {
            int feet=map.feet(x,z);
            for(int y=feet;y<=feet+2;y++) assertEquals(AIR,plan.tileAt(x,y,z),()->"Trail at "+x+","+z);
            assertNotEquals(AIR,plan.tileAt(x,feet-1,z));
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                assertTrue(Math.abs(map.feet(x+dx,z+dz)-feet)<=1,()->"Trail step at "+x+","+z);
        });
        for(int z=1201;z<=2191;z++) for(int x=791;x<=793;x++) {
            assertNotEquals(AIR,plan.tileAt(x,63,z));
            for(int y=64;y<=66;y++) assertEquals(AIR,plan.tileAt(x,y,z));
        }
        assertEquals(SEA_LANTERN,plan.tileAt(800,68,1465));
        assertEquals(LANTERN,plan.tileAt(816,87,1456));
        assertEquals(SOUL_LANTERN,plan.tileAt(742,80,4826));
        assertEquals(4800,map.distance("main"));
        assertEquals(5520,map.distance("detour"));
    }

    @Test void otherProfilesRetainTheirOwnGroundAndGarrison() {
        for (String id:List.of("mill","blitz","normal")) {
            var map=BattleMap.load(id);
            var plan=new MapPlan(map);
            assertFalse(plan.winter());
            assertFalse(plan.fills().stream().anyMatch(f->f.tile()==SNOW_BLOCK && f.y()==63
                    && Math.abs(f.z()-map.point("bridge").z())>map.riverRadius()+4));
            if(map.sectors()>0) {
                var spawn=map.spawn(true);
                assertEquals(AIR,plan.tileAt(spawn.x()+8,64,spawn.z()));
            }
        }
    }
}
