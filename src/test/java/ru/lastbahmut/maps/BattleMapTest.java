package ru.lastbahmut.maps;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class BattleMapTest {
    @ParameterizedTest
    @ValueSource(strings = {"mill","blitz","normal","long"})
    void sameSeedAndVersionReplaySameChunkLocalProgram(String name) {
        BattleMap map=BattleMap.load(name);
        var plan=new MapPlan(map);
        assertEquals(plan.fills(),new MapPlan(BattleMap.load(name)).fills());
        assertEquals(plan.total(),plan.fills().stream().mapToInt(MapPlan.Fill::volume).sum());
        for(var f:plan.fills()) {
            assertEquals(f.x()/16,(f.x()+f.dx()-1)/16);
            assertEquals(f.z()/16,(f.z()+f.dz()-1)/16);
            assertTrue(f.volume()>0 && f.x()>=0 && f.x()+f.dx()<=map.width());
            assertTrue(f.z()>=0 && f.z()+f.dz()<=map.length());
        }
        assertEquals(map.sectors()*3,map.flags().size());
        for(boolean humans : List.of(true,false)) assertEquals(name.equals("mill")?0:3,map.magnets(humans).size());
    }

    @Test void millReferenceAndReversibleBreak() {
        var m=BattleMap.load("mill");
        assertEquals(4107,m.seed());
        assertEquals(360,m.distance("main"));
        assertEquals(720,m.distance("detour"));
        assertEquals(new BattleMap.Point(224,64,228),m.point("bridge"));
        assertEquals(new BattleMap.Point(44,64,408),m.route("detour").get(2));
        var gap=MapPlan.bridge(m,false);
        assertTrue(gap.stream().allMatch(f -> f.tile()==AIR && f.z()>=224 && f.z()+f.dz()<=233));
        assertEquals(81,gap.stream().filter(f->f.y()==63).mapToInt(MapPlan.Fill::volume).sum());
        assertEquals(81,MapPlan.bridge(m,true).stream().filter(f->f.tile()==SPRUCE_PLANKS).mapToInt(MapPlan.Fill::volume).sum());
    }

    private static BattleMap missingOrDuplicate(String mutate,String replace) {
        return BattleMap.parse("mill",file -> {
            try(var in=BattleMapTest.class.getResourceAsStream("/data/lastbahmut/maps/mill/"+file)) {
                String text=new String(in.readAllBytes(),StandardCharsets.UTF_8);
                return new StringReader(file.equals("sites.json")?text.replace(mutate,replace):text);
            } catch (IOException e) {throw new UncheckedIOException(e);}
        });
    }

    @Test void missingPointStopsBeforeWorldWrites() {
        var e = assertThrows(IllegalArgumentException.class,()->missingOrDuplicate("westB","other"));
        assertTrue(e.getMessage().contains("detour") && e.getMessage().contains("westB"));
        assertThrows(IllegalArgumentException.class,()->missingOrDuplicate("westB","westA"));
        assertThrows(IllegalArgumentException.class,()->missingOrDuplicate("[44,0,408]","[-4,0,408]"));
        assertThrows(IllegalArgumentException.class,()->new MapPlan(missingOrDuplicate("[160,0,68]","[160,0,48]")));
        assertThrows(IllegalArgumentException.class,()->BattleMap.load("../maps"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mill","blitz","normal","long"})
    void everyFlagMagnetBedAndBunkerHasAPhysicalPathFromBothSpawns(String name) {
        var m=BattleMap.load(name);
        int width=m.width(),n=width*m.length();
        byte[] blocked=new byte[n];
        boolean[] beds=new boolean[n];
        for(var f:new MapPlan(m).fills()) {
            for(int y=Math.max(63,f.y());y<Math.min(66,f.y()+f.dy());y++) {
                int bit=1<<(y-63);
                for(int z=f.z();z<f.z()+f.dz();z++) for(int x=f.x();x<f.x()+f.dx();x++) {
                    int i=z*width+x;
                    boolean open=f.tile()==AIR || f.tile()==WHITE_BANNER;
                    if ((y==63)==open) blocked[i]|=bit; else blocked[i]&=~bit;
                    if (y==64) beds[i]=f.tile()==BED_FOOT_EAST || f.tile()==BED_FOOT_WEST;
                }
            }
        }
        var start=m.spawn(true);
        var queue=new ArrayDeque<Integer>();
        queue.add(start.x()+width*start.z());
        var seen=new boolean[n];
        int[] offsets={1,-1,width,-width};
        while(!queue.isEmpty()) {
            int i=queue.removeFirst();
            if (seen[i] || blocked[i]!=0) continue;
            seen[i]=true;
            for(int d:offsets) if (i+d>=0 && i+d<n && !seen[i+d]) queue.add(i+d);
        }
        long bedsFound=0;
        for(int i=0;i<n;i++) if (beds[i]) {
            assertTrue(seen[i+1] || seen[i-1] || seen[i+width] || seen[i-width]);
            bedsFound++;
        }
        assertEquals(6L*m.sites().stream().filter(s->s.kind().equals("hospital")).count(),bedsFound);
        for(var site:m.sites()) {
            int i=site.at().z()*width+site.at().x();
            switch (site.kind()) {
                case "flag","spawn","hospital","bunker","loading","unloading" -> assertTrue(seen[i],site::id);
                case "human","mob" -> assertTrue(seen[i+1] || seen[i-1] || seen[i+width] || seen[i-width],site::id);
            }
        }
    }
}
