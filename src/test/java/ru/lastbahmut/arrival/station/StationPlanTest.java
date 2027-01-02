package ru.lastbahmut.arrival.station;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.arrival.station.StationYard.Tile.*;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.station.StationPlan.Cell;
import ru.lastbahmut.arrival.station.StationPlan.Kind;
import ru.lastbahmut.arrival.station.StationYard.Tile;

class StationPlanTest {
    private static final Map<Cell,Tile> yard = StationYard.build();

    @Test void separateRailheadGeneratorSupportsTheActualPlatforms() throws IOException {
        try (var stream=getClass().getResourceAsStream("/data/lastbahmut/dimension/station.json")) {
            assertNotNull(stream);
            var definition=JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("lastbahmut:station",definition.get("type").getAsString());
            var settings=definition.getAsJsonObject("generator").getAsJsonObject("settings");
            assertEquals("minecraft:snowy_plains",settings.get("biome").getAsString());
            try (var type=getClass().getResourceAsStream("/data/lastbahmut/dimension_type/station.json")) {
                assertNotNull(type);
                int surface=JsonParser.parseReader(new InputStreamReader(type,StandardCharsets.UTF_8))
                        .getAsJsonObject().get("min_y").getAsInt();
                for (var layer : settings.getAsJsonArray("layers"))
                    surface+=layer.getAsJsonObject().get("height").getAsInt();
                assertEquals(StationPlan.spawn(0).y(),surface);
            }
        }
    }

    @Test void intactAndRestoredYardsHaveTheSameClickableFootprints() {
        assertEquals(yard,StationYard.build());
        assertEquals(Board.KITS,StationPlan.POINTS.stream().filter(p->p.kind()==Kind.KIT)
                .map(StationPlan.Point::id).toList());
        assertEquals(2,StationPlan.POINTS.stream().filter(p->p.kind()==Kind.BOARD).count());
        for (var point : StationPlan.POINTS) {
            assertEquals(point,StationPlan.at(point.cell()).orElseThrow());
            for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) for (int dy=-1;dy<=2;dy++) {
                var cell=new Cell(point.x()+dx,point.y()+dy,point.z()+dz);
                if (!point.contains(cell)) continue;
                assertTrue(yard.containsKey(cell),cell::toString);
                assertEquals(1,StationPlan.POINTS.stream().filter(p->p.contains(cell)).count());
            }
        }
        assertTrue(StationPlan.at(StationPlan.spawn(0)).isEmpty());
        assertThrows(IllegalArgumentException.class,()->StationPlan.drill("other"));
    }

    private static boolean clear(Cell p) {
        Tile floor=yard.get(p);
        return (floor==null || floor==RED_CARPET) && !yard.containsKey(new Cell(p.x(),p.y()+1,p.z()));
    }

    @Test void twelvePeopleCanWalkFromThePlatformToEachActivityWithoutJumping() {
        var open=new ArrayDeque<Cell>();
        var visited=new HashSet<Cell>();
        open.add(StationPlan.spawn(0));
        while (!open.isEmpty()) {
            var p=open.remove();
            if (Math.abs(p.x())>72 || Math.abs(p.z())>42 || !clear(p) || !visited.add(p)) continue;
            for (int step : new int[]{-1,1}) {
                open.add(new Cell(p.x()+step,64,p.z()));
                open.add(new Cell(p.x(),64,p.z()+step));
            }
        }
        var unique=new HashSet<Cell>();
        for (int i=0;i<12;i++) {
            Cell pad=StationPlan.spawn(i);
            assertTrue(unique.add(pad));
            assertTrue(visited.contains(pad));
        }
        for (var point : StationPlan.POINTS)
            assertTrue(visited.stream().anyMatch(p -> Math.abs(p.x()-point.x())+Math.abs(p.z()-point.z())<=2),
                    point::toString);
        for (int z=-39;z<=34;z++) for (int x=-4;x<=4;x++) for (int y=64;y<70;y++) {
            var cell=new Cell(x,y,z);
            assertFalse(yard.containsKey(cell),cell::toString);
        }
    }

    @Test void sevenLanesHaveABackstopAndNoSharedTarget() {
        assertEquals(7,StationPlan.DRILLS.size());
        for (String id : StationPlan.DRILLS) {
            var point=StationPlan.drill(id);
            int z=point.z();
            assertEquals(FLETCHING_TABLE,yard.get(point.cell()));
            for (int sign : new int[]{-1,1}) for (int x=-67;x<=-45;x++)
                assertNotNull(yard.get(new Cell(x,65,z+5*sign)));
            assertNotNull(yard.get(new Cell(-68,65,z)));
            if (id.equals("bow") || id.equals("cannon"))
                assertEquals(TARGET,yard.get(new Cell(id.equals("bow") ? -60 : -65,65,z)));
            else for (int x=-46;x>=-54;x--)
                for (int d=-2;d<=2;d++) assertTrue(clear(new Cell(x,64,z+d)));
        }
    }

    @Test void engineAndLitFacadesAreVisibleFromEachSpawn() {
        for (int i=0; i<12; i++) {
            Cell pad=StationPlan.spawn(i);
            assertTrue(sees(pad,19,68,8) || sees(pad,19,73,6), "engine from "+pad);
            assertTrue(sees(pad,-17,68,8) || sees(pad,-18,68,8), "uniform from "+pad);
            assertTrue(sees(pad,11,68,8) || sees(pad,10,67,8), "quill from "+pad);
            assertTrue(sees(pad,-6,66,9) || sees(pad,-5,66,9), "board from "+pad);
        }
    }

    private static boolean sees(Cell pad,int x,int y,int z) {
        Cell target=new Cell(x,y,z);
        assertTrue(yard.containsKey(target));
        for (int step=0;step<256;step++) {
            double t=step/256.0;
            Cell ray=new Cell((int)Math.floor(pad.x()+.5+(x-pad.x())*t),
                    (int)Math.floor(65.62+(y+.5-65.62)*t),
                    (int)Math.floor(pad.z()+.5+(z-pad.z())*t));
            if (target.equals(ray)) return true;
            if (yard.containsKey(ray) && yard.get(ray)!=SPRUCE_FENCE) return false;
        }
        return false;
    }
}
