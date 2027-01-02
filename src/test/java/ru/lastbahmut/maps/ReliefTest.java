package ru.lastbahmut.maps;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import ru.lastbahmut.maps.relief.Relief;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class ReliefTest {
    @Test void worldLimitsMatchTheDimensionType() throws IOException {
        try(var stream=getClass().getResourceAsStream("/data/lastbahmut/dimension_type/front.json")) {
            assertNotNull(stream);
            var type=JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(Relief.MIN_Y,type.get("min_y").getAsInt());
            assertEquals(Relief.MAX_Y_EXCLUSIVE,Relief.MIN_Y+type.get("height").getAsInt());
        }
    }

    @ParameterizedTest
    @ValueSource(longs={4110,4111,4112})
    void reverseStreamingYieldsTheSameBlocksRoadsHeightsAndObjects(long seed) {
        var map=BattleMap.load("long",seed);
        var a=new MapPlan(map);
        var b=new MapPlan(BattleMap.load("long",seed));
        assertEquals(a.debris(),b.debris());
        int count=0;
        // Exact per-chunk write programs, including all clears. No other chunk may
        // write these coordinates, so reversing the order preserves every block.
        for(int cz=(map.length()-1)>>4;cz>=0;cz--)for(int cx=(map.width()-1)>>4;cx>=0;cx--) {
            var chunk=b.chunk(cx,cz);
            assertEquals(a.chunk(cx,cz),chunk);
            for(var f:chunk) {
                if((f.x()>>4)!=cx || (f.z()>>4)!=cz || ((f.x()+f.dx()-1)>>4)!=cx ||
                        ((f.z()+f.dz()-1)>>4)!=cz || f.y()<54 || f.y()+f.dy()>97)fail("Bad bounds "+f);
                count+=f.volume();
            }
            for(int z=cz*16;z<Math.min(cz*16+16,map.length());z++)
                for(int x=cx*16;x<Math.min(cx*16+16,map.width());x++) {
                    if(a.feet(x,z)!=b.feet(x,z) || a.road(x,z)!=b.road(x,z))
                        fail("Mismatch at "+x+","+z);
                }
        }
        assertEquals(a.total(),count);
        for(var e:map.points().entrySet())if(map.landmark(e.getKey())) {
            var p=e.getValue();
            assertEquals(p.y(),a.feet(p.x(),p.z()));
            assertNotEquals(AIR,a.tileAt(p.x(),p.y()-1,p.z()),e::getKey);
            if(e.getKey().equals("hollowLog") || e.getKey().equals("hollowFence")) {
                assertTrue(a.debris().stream().anyMatch(d->d.at().equals(p)));
                assertNotEquals(AIR,a.tileAt(p.x(),p.y(),p.z()));
                continue;
            }
            assertEquals(AIR,a.tileAt(p.x(),p.y(),p.z()),e::getKey);
            assertEquals(AIR,a.tileAt(p.x(),p.y()+1,p.z()),e::getKey);
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"blitz","normal"})
    void theBatteryFiringLaneRemainsLevel(String profile) {
        var map=BattleMap.load(profile);
        for(int x=106;x<=112;x++)for(int z=150;z<=219;z++)assertEquals(64,map.feet(x,z));
        assertTrue(map.point("westLookout").y()>64);
        assertTrue(map.point("ravine").y()<64);
    }

    @Test void theBundledLayoutDoesNotAliasAnAlternateSeed() {
        var map=BattleMap.load("long");
        var other=BattleMap.load("long",4111);
        assertSame(map,BattleMap.load("long"));
        assertNotSame(other,BattleMap.load("long",4111));
        assertNotSame(MapPlan.forMap(map),MapPlan.forMap(other));
        assertNotEquals(map.seed(),other.seed());
        int differences=0;
        for(int z=20;z<map.length();z+=20)if(map.feet(23,z)!=other.feet(23,z))differences++;
        assertTrue(differences>100);
    }

    @Test void winterFourHasDryFoldsQuarryBenchesAndFrozenBackwaters() {
        var map=BattleMap.load("long");
        assertEquals(4,map.version());
        var plan=MapPlan.forMap(map);
        for(String name:List.of("millRace","cityCut","citadelFold")) {
            var p=map.point(name);
            assertTrue(p.y()<=60,name);
            assertEquals(SNOW_BLOCK,plan.tileAt(p.x(),p.y()-1,p.z()),name);
        }
        for(String name:List.of("coalSteps","ironSpur","siegeRise")) {
            var p=map.point(name);
            assertTrue(p.y()>=71,name);
            assertEquals(SNOW_BLOCK,plan.tileAt(p.x(),p.y()-1,p.z()),name);
            assertEquals(ANDESITE,plan.tileAt(p.x(),p.y()-2,p.z()),name);
        }
        var tip=map.point("coalSteps");
        int a=map.feet(tip.x()-1,tip.z()),b=map.feet(tip.x()+1,tip.z());
        assertEquals(tip.y()-2,Math.min(a,b),"Two-block working face");
        assertEquals(tip.y()-1,Math.max(a,b),"Walkable side of the tip");
        for(String name:List.of("westOxbow","eastOxbow")) {
            var p=map.point(name);
            assertEquals(61,p.y());
            assertEquals(PACKED_ICE,plan.tileAt(p.x(),p.y()-1,p.z()));
            assertFalse(plan.road(p.x(),p.z()));
            assertTrue(Math.abs(p.z()-map.point("bridge").z())>map.riverRadius());
        }
    }

    @Test void allThreeArterialRoadsAndCrossingsRetainTheirFloors() {
        var map=BattleMap.load("long");
        int centre=map.spawn(true).x(),west=map.point("westA").x();
        for(int x:new int[]{west,centre,map.width()-west})
            for(int z=map.spawn(true).z();z<=map.spawn(false).z();z++) {
                if(x>centre && Math.abs(z-map.point("bridge").z())<=map.riverRadius())continue;
                for(int side=-2;side<=2;side++)assertEquals(64,map.feet(x+side,z));
            }
    }

    @Test void firstLinkIsCutIntoTheTerrainWithAUsableRoadAroundIt() {
        var map=BattleMap.load("long");
        var plan=MapPlan.forMap(map);
        assertEquals(120,map.distance("hollowBypass"));
        var start=map.point("hollowWest");
        var end=map.point("hollowEast");
        assertEquals(80,start.distance(end));
        int changes=0,last=start.y(),lastChange=start.x();
        for(int x=start.x();x<=end.x();x++) {
            int y=map.feet(x,start.z());
            if(y!=last) {
                assertEquals(1,Math.abs(y-last));
                assertTrue(x-lastChange>=5);
                lastChange=x;
                changes++;
            }
            last=y;
            for(int dz=-2;dz<=2;dz++)assertEquals(y,map.feet(x,start.z()+dz));
            if(x>start.x()+3 && x<end.x()-3) {
                assertFalse(plan.road(x,start.z()));
                assertEquals(SNOW_BLOCK,plan.tileAt(x,y-1,start.z()));
            }
        }
        assertEquals(6,changes);
        assertEquals(61,map.point("hollowBed").y());
        for(String route:List.of("hollowBypass","timberLink","switchbacks")) {
            var path=map.route(route);
            for(int i=1;i<path.size();i++) {
                var a=path.get(i-1);
                var b=path.get(i);
                int dx=Integer.signum(b.x()-a.x()),dz=Integer.signum(b.z()-a.z());
                int previous=a.y();
                for(int j=0;j<=Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()));j++) {
                    int x=a.x()+j*dx,z=a.z()+j*dz;
                    assertTrue(plan.road(x,z));
                    assertTrue(Math.abs(map.feet(x,z)-previous)<=1);
                    previous=map.feet(x,z);
                }
            }
        }
    }

    @Test void observationPostsAndFloodplainAreAnchoredOnBothSidesOfTheDatum() {
        var map=BattleMap.load("long");
        assertTrue(map.point("westLookout").y()>map.spawn(true).y());
        assertTrue(map.point("eastLookout").y()>map.point("westLookout").y());
        assertTrue(map.point("ravine").y()<map.spawn(true).y());
        assertTrue(map.point("westFloodplain").y()<map.point("bridge").y());
        assertTrue(map.point("passSaddle").y()>map.point("passBend").y());
        var bridge=map.point("bridge");
        var plan=MapPlan.forMap(map);
        var saddle=map.point("passSaddle");
        for(int side:new int[]{-1,1})
            assertEquals(COBBLED_DEEPSLATE,plan.tileAt(saddle.x()+side,saddle.y()+1,saddle.z()));
        int previous=map.point("passKnee").y();
        for(int z=map.point("passKnee").z();z<=map.point("passBend").z();z++) {
            int y=map.feet(saddle.x(),z);
            assertTrue(Math.abs(y-previous)<=1);
            assertEquals(AIR,plan.tileAt(saddle.x(),y,z));
            assertEquals(AIR,plan.tileAt(saddle.x(),y+1,z));
            previous=y;
        }
        assertEquals(PACKED_ICE,plan.tileAt(bridge.x()+20,map.feet(bridge.x()+20,bridge.z())-1,bridge.z()));
        assertEquals(SPRUCE_PLANKS,plan.tileAt(bridge.x(),map.feet(bridge.x(),bridge.z())-1,bridge.z()));
        assertThrows(IndexOutOfBoundsException.class,()->map.feet(map.width(),0));
    }
}
