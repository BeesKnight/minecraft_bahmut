package ru.lastbahmut.platform;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.TerrainText;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import java.util.List;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.*;

class TerrainRequestTest {
    @Test void roadReservationTracksOnlyUnfinishedSections() {
        var terrain=new TerrainWorks();
        RoadNetwork.Ground flat=(x,z)->new RoadNetwork.Terrain(64,RoadNetwork.Surface.GROUND);
        var line=List.of(new RoadNetwork.Node(100,50),new RoadNetwork.Node(115,50));
        var order=terrain.roads.order(0,line,flat,n->true);
        int id=order.id();
        assertEquals(order.quote().cost(),terrain.roadReserved(id));
        terrain.roads.advance(id,Integer.MAX_VALUE,flat,(section,stage)->true);
        int rest=order.quote().cost()-order.quote().sections().getFirst().cost();
        assertEquals(rest,terrain.roadReserved(id));
        assertEquals(rest,terrain.roads.cancel(id,(section,stage)->true));
        assertEquals(0,terrain.roadReserved(id));
    }

    @Test void inputHasNoClientCostAndIsBoundedByMapAndOrderType() {
        var map=BattleMap.load("long");
        for (String line : List.of("road order 0 1 500 460 580 460","road repair 2 3 530 460",
                "road quote 500 460 555 460 580 460","clearance quote sector 0",
                "clearance order 1 5 box 501 458 580 462","clearance order 1 1 strip 500 460 580 460 3",
                "clearance cancel 2 1","road cancel 8 4"))
            assertNotNull(TerrainRequest.parse(map,line.split(" ")),line);
        for (String line : List.of("road order 1 1 500 460 580 460 0","road order 0 0 500 460 580 460",
                "road quote 500 460 1000 460","road quote 500 -1 580 460","road cancel -1 3",
                "road quote 2147483648 460 580 460","clearance order 0 3 sector 10",
                "clearance order 0 1 strip 500 460 580 460 33","clearance repair 0 1 sector 0",
                "clearance order 0 1 object","clearance order 0 1 sector 0 timber 99"))
            assertThrows(IllegalArgumentException.class,()->TerrainRequest.parse(map,line.split(" ")),line);
    }

    @Test void everyRefusalHasTwoLocalesAndUnknownLanguagesGetEnglish() {
        for (var value:Clearance.Status.values()) translated("clearance",value);
        for (var value:RoadNetwork.Issue.values()) translated("road",value);
    }
    private void translated(String group,Enum<?> value) {
        String key="lastbahmut.01."+group+"."+value.name().toLowerCase(Locale.ROOT);
        String en=TerrainText.format("en_us",key);
        assertEquals(en,TerrainText.format("fr_fr",key));
        assertNotEquals(en,TerrainText.ru(key));
    }
}
