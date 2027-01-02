package ru.lastbahmut.client.cartography;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.client.cartography.MapSurvey.*;
import static org.junit.jupiter.api.Assertions.*;

class MapSurveyTest {
    private final MapSurvey map=new MapSurvey("a","long",1000,5000);
    private Tile tile(int col,int floor,long version,Cell... cells) {
        return new Tile(col,0,floor,version,List.of(cells));
    }

    @Test void lowFordAndHighBridgeShareAColumnWithoutSharingAPassabilityClaim() {
        assertTrue(map.replace(tile(0,0,52,new Cell(13,-6,9,Feature.FORD))));
        assertTrue(map.replace(tile(0,1,71,new Cell(13,140,9,Feature.BRIDGE))));
        assertEquals(List.of(0,1),map.floors(13,9));
        assertEquals(-6,map.at(13,9,0).y());
        assertEquals(140,map.at(13,9,1).y());
        assertNull(map.at(13,10,1));
        assertNull(map.at(-1,9,1));
        assertNull(map.at(1000,9,1));
        assertFalse(map.replace(tile(0,0,52)));
        assertTrue(map.replace(tile(0,0,53)));
        assertFalse(map.replace(tile(0,0,52,new Cell(13,-6,9,Feature.ROAD))));
        assertEquals(List.of(1),map.floors(13,9));
    }

    @Test void replacingOneTileRefreshesItsContourSeamWithoutRepaintingRemoteTiles() {
        assertTrue(map.replace(tile(1,0,1,new Cell(16,87,0,Feature.GROUND))));
        assertTrue(map.replace(tile(8,0,1,new Cell(128,87,0,Feature.WORK))));
        var remote=map.runs(8,0,0);
        assertTrue(map.runs(1,0,0).isEmpty());
        assertTrue(map.replace(tile(0,0,1,new Cell(15,77,0,Feature.GROUND))));
        assertEquals(1,map.runs(1,0,0).size());
        assertSame(remote,map.runs(8,0,0));
        assertTrue(map.replace(tile(0,0,2)));
        assertTrue(map.runs(1,0,0).isEmpty());
    }

    @Test void invalidPatchIsRejectedAtomicallyAndRoadDiffersFromConstruction() {
        var road=new Cell(11,95,0,Feature.ROAD);
        var work=new Cell(12,95,0,Feature.WORK);
        assertTrue(map.replace(tile(0,0,1,road,work)));
        var runs=map.runs(0,0,0);
        assertNotEquals(runs.getFirst().argb(),runs.getLast().argb());
        assertFalse(map.replace(tile(0,0,2,work,work)));
        assertFalse(map.replace(tile(0,0,2,new Cell(16,90,0,Feature.BLOCKED))));
        assertSame(runs,map.runs(0,0,0));
    }

    @Test void routePreviewExpiresOnDifferentTermsDestinationTerrainRevisionOrCampaign() {
        try {
            MapSurvey.bind("a","long",1000,5000,8);
            var active=MapSurvey.forMap("a","long");
            var trip=new Trip("trip 2",240,330,List.of(new Point(14,49,9),new Point(15,50,10)));
            assertFalse(active.forecast(7,trip));
            assertTrue(active.forecast(8,trip));
            assertNull(active.trip("trip 3",14,9,15,10));
            assertNull(active.trip("trip 2",14,9,15,11));
            assertEquals(240,active.trip("trip 2",14,9,15,10).ticks());
            active.replace(tile(0,0,1,new Cell(14,49,9,Feature.BLOCKED)));
            assertNull(active.trip("trip 2",14,9,15,10));
            assertTrue(active.forecast(8,trip));
            MapSurvey.bind("a","long",1000,5000,9);
            assertNull(active.trip("trip 2",14,9,15,10));
            MapSurvey.bind("b","long",1000,5000,9);
            assertNull(MapSurvey.forMap("a","long"));
            assertTrue(MapSurvey.forMap("b","long").empty());
        } finally { MapSurvey.reset(); }
    }
}
