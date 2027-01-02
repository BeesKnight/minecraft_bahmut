package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.MapPlan;
import static org.junit.jupiter.api.Assertions.*;

class TerrainSupplyTest {
    private final Campaign campaign=Campaign.start("long",1,1,4107);
    private final TerrainSupply supply=new TerrainSupply();
    private final java.util.List<Campaign.Player> players=List.of(new Campaign.Player("a",500,100,true));

    private boolean open(int first,int second) {
        return campaign.supplyLinks().stream().filter(l->l.first()==first && l.second()==second)
                .findFirst().orElseThrow().open();
    }

    private boolean poll() {
        campaign.navigation().advance();
        return supply.tick(campaign);
    }

    private List<MapPlan.Change> wall(int radius) {
        var map=campaign.navigation().map();
        var cells=new ArrayList<MapPlan.Change>();
        for(int x=160-radius;x<=160+radius;x++) {
            int y=map.feet(x,400);
            for(int h=0;h<3;h++)cells.add(new MapPlan.Change(x,y+h,400,MapPlan.Tile.STONE_BRICKS));
        }
        return cells;
    }

    @Test void onlyAPhysicalCutIsPublishedAndRemovalReopensTheSavedLink() {
        campaign.tick(players,List.of());
        var nav=campaign.navigation();
        assertTrue(open(0,3));
        assertFalse(poll());
        assertEquals(0,nav.routing().stats().searches());
        nav.changes("barrier",wall(32));
        assertFalse(poll());
        assertTrue(open(0,3));
        for(int i=0;i<1000 && open(0,3);i++)poll();
        assertFalse(open(0,3));
        assertTrue(open(1,4));
        var restored=Campaign.load(campaign.save());
        assertTrue(restored.supplyLinks().stream().anyMatch(l->l.first()==0 && l.second()==3 && !l.open()));
        nav.changes("barrier",List.of());
        for(int i=0;i<1000 && !open(0,3);i++)poll();
        assertTrue(open(0,3));
        assertEquals(2,nav.routing().stats().searches());
    }

    @Test void aChangeDuringTheSearchCannotPublishAnObsoleteCut() {
        campaign.tick(players,List.of());
        var nav=campaign.navigation();
        nav.changes("barrier",wall(32));
        assertFalse(poll());
        nav.changes("barrier",wall(2));
        for(int i=0;i<1000;i++)assertFalse(poll());
        assertTrue(open(0,3));
        assertEquals(2,nav.routing().stats().searches());
        campaign.bridge(false);
        for(int i=0;i<5;i++)poll();
        assertTrue(campaign.supplyLinks().stream().filter(l->l.bridge()).noneMatch(l->l.open()));
    }
}
