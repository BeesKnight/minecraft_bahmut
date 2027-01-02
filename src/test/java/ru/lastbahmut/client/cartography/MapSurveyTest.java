package ru.lastbahmut.client.cartography;

import java.util.List;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.Column;
import ru.lastbahmut.api.TerrainWindow.Versions;
import ru.lastbahmut.api.TerrainWindow.Road;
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
        assertTrue(map.replace(tile(1,0,1,new Cell(32,87,0,Feature.GROUND))));
        assertTrue(map.replace(tile(8,0,1,new Cell(256,87,0,Feature.WORK))));
        var remote=map.runs(8,0,0);
        assertTrue(map.runs(1,0,0).isEmpty());
        assertTrue(map.replace(tile(0,0,1,new Cell(31,77,0,Feature.GROUND))));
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
        assertFalse(map.replace(tile(0,0,2,new Cell(32,90,0,Feature.BLOCKED))));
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

    private Column column(int x,int z,Road road) {
        return new Column(x,z,64,78,TerrainWindow.Feature.GROUND,road,"");
    }

    @Test void windowAcrossTileSeamsReplacesOnlyItsVisibleFootprint() {
        var versions=new Versions(1,2,3);
        var cells=new java.util.ArrayList<Column>();
        for(int z=16;z<48;z++)for(int x=16;x<48;x++)cells.add(column(x,z,Road.ORIGINAL));
        assertTrue(map.replace(new TerrainWindow("a",1,16,16,32,32,versions,cells)));
        assertEquals(78,map.at(32,32,0).y());
        assertEquals(Feature.ROAD,map.at(16,16,0).feature());
        assertTrue(map.replace(new TerrainWindow("a",2,31,31,2,2,versions,List.of(column(31,32,Road.RESERVED)))));
        assertNull(map.at(32,32,0));
        assertEquals(Feature.WORK,map.at(31,32,0).feature());
        assertNull(map.at(16,16,0));
        assertFalse(map.replace(new TerrainWindow("a",1,31,31,2,2,versions,List.of())));
        assertTrue(map.replace(new TerrainWindow("a",3,31,31,2,2,versions,List.of())));
        assertNull(map.column(31,32));
    }

    @Test void revisionsAreIndependentAndMalformedWindowsCannotPartiallyEraseCells() {
        var versions=new Versions(9,7,8);
        var c=column(999,4999,Road.DAMAGED);
        assertTrue(map.replace(new TerrainWindow("a",1,992,4992,8,8,versions,List.of(c))));
        assertThrows(IllegalArgumentException.class,()->new TerrainWindow("a",2,992,4992,8,8,versions,List.of(c,c)));
        assertFalse(map.replace(new TerrainWindow("b",2,992,4992,8,8,versions,List.of())));
        assertFalse(map.replace(new TerrainWindow("a",2,992,4992,9,8,versions,List.of())));
        assertFalse(map.replace(new TerrainWindow("a",2,992,4992,8,8,new Versions(10,6,9),List.of())));
        assertEquals(Feature.DAMAGED,map.at(999,4999,0).feature());
        var debris=new Column(999,4999,77,0,TerrainWindow.Feature.GROUND,Road.NONE,"log");
        assertTrue(map.replace(new TerrainWindow("a",2,992,4992,8,8,new Versions(9,7,9),List.of(debris))));
        assertEquals(0,map.column(999,4999).feet());
        assertEquals(77,map.at(999,4999,0).y());
        assertEquals(Feature.BLOCKED,map.at(999,4999,0).feature());
    }

    @Test void arrivalIsDistinctFromSearchingAndNoPath() {
        assertTrue(map.forecast(0,new Trip("ride",0,-1,List.of())));
        assertEquals(Status.ARRIVED,map.trip("ride",2,3,2,3).status());
        assertTrue(map.forecast(0,new Trip("ride",-1,-1,List.of())));
        assertEquals(Status.CALCULATING,map.trip("ride",2,3,4,5).status());
        assertTrue(map.forecast(0,new Trip("ride",-2,-1,List.of(),Status.NO_PATH)));
        assertEquals(Status.NO_PATH,map.trip("ride",2,3,4,5).status());
        assertFalse(map.forecast(0,new Trip("ride",0,-1,List.of(),Status.NO_PATH)));
    }

    @Test void hidingTheLastColumnRemovesTheOverlayAndInvalidatesTheRoute() {
        var versions=new Versions(1,2,3);
        var window=new TerrainWindow("a",1,7,8,2,2,versions,List.of(column(7,8,Road.ORIGINAL)));
        assertTrue(map.replace(window));
        assertTrue(map.forecast(0,new Trip("trip",520,0,List.of(new Point(7,78,8),new Point(8,78,8)))));
        assertTrue(map.replace(new TerrainWindow("a",2,7,8,2,2,versions,window.columns())));
        assertNotNull(map.trip("trip",7,8,8,8));
        assertTrue(map.replace(new TerrainWindow("a",3,7,8,2,2,versions,List.of())));
        assertTrue(map.empty());
        assertNull(map.trip("trip",7,8,8,8));
        assertFalse(map.replace(new TerrainWindow("a",2,7,8,2,2,versions,window.columns())));
        assertNull(map.column(7,8));
    }
}
