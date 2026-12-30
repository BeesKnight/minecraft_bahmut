package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrophyTest {
    private static final List<Campaign.Player> CREW = List.of(new Campaign.Player("engineer",258,300,true));
    private static void run(Campaign c,int ticks) {
        for (int i=0;i<ticks;i++) c.tick(CREW,List.of());
    }

    private static Campaign capture() {
        var c = Campaign.start("long",1,6,0);
        c.skipPreparation();
        run(c,1300);
        assertEquals("human",c.objectives().get(4).owner());
        return c;
    }

    private static Campaign inspect() {
        Campaign c = capture();
        c.inspect("engineer",258,300);
        run(c,300);
        return c;
    }

    @Test void inspectionNeedsAnActiveEngineerForFifteenSecondsAndRestoresMidway() {
        var c = capture();
        assertTrue(c.trophies(258,300).contains("inspect"));
        assertTrue(c.trophies(200,300).isEmpty());
        c.inspect("engineer",258,300);
        run(c,280);
        c.tick(List.of(new Campaign.Player("engineer",258,300,false)),List.of());
        assertTrue(c.trophies(258,300).contains("inspect"));
        c.inspect("engineer",258,300);
        run(c,299);
        assertFalse(c.trophies(258,300).contains("salvage"));
        c = Campaign.load(c.save());
        run(c,1);
        assertTrue(c.trophies(258,300).contains("salvage"));
    }

    @Test void onePhysicalTripAndOneCreditAcrossReload() {
        var c = inspect();
        int reserve=c.reserve(), materials=c.materials();
        c.salvage("engineer",258,300);
        c.salvage("officer",258,300);
        assertEquals(reserve-1,c.reserve());
        run(c,800);
        c = Campaign.load(c.save());
        run(c,120);
        assertEquals(materials,c.materials());
        assertEquals(1,c.convoys().stream().filter(Campaign.Convoy::human).findFirst().orElseThrow().boxes());
        c = Campaign.load(c.save());
        run(c,980);
        assertEquals(materials+50,c.materials());
        assertEquals(reserve,c.reserve());
        assertEquals("Площадка пуста",c.salvage("engineer",258,300));
        assertEquals(materials+50,Campaign.load(c.save()).materials());
    }

    @Test void interceptionBeforeAndAfterLoadingIsDifferent() {
        var c = inspect();
        int materials=c.materials(), reserve=c.reserve();
        c.salvage("engineer",258,300);
        run(c,850);
        long id = c.convoys().stream().filter(Campaign.Convoy::human).findFirst().orElseThrow().id();
        c.destroyConvoy(id);
        c.destroyConvoy(id);
        c = Campaign.load(c.save());
        assertTrue(c.trophies(258,300).contains("salvage"));
        c.salvage("engineer",258,300);
        run(c,910);
        id = c.convoys().stream().filter(Campaign.Convoy::human).findFirst().orElseThrow().id();
        c.destroyConvoy(id);
        c = Campaign.load(c.save());
        assertEquals("Площадка пуста",c.trophies(258,300));
        assertEquals(materials,c.materials());
        assertEquals(reserve-2,c.reserve());
    }

    @Test void oldSnapshotGetsCachesButCurrentSnapshotsCannotLoseTheirInventories() {
        var c = Campaign.start("blitz",1,4,0);
        var json = JsonParser.parseString(c.save()).getAsJsonObject();
        json.getAsJsonObject("traffic").remove("trophies");
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(json.toString()));
        json.addProperty("schema",1);
        var upgraded=Campaign.load(json.toString());
        assertEquals(c.reserve(),upgraded.reserve());
        assertEquals(c.save(),upgraded.save());
    }

    @Test void wreckTakesPrecedenceOverEmptyFlagUntilLoadedAndSurvivesReloadBothWays() {
        var c=inspect();
        int materials=c.materials();
        c.salvage("engineer",258,300);
        run(c,910);
        long id=c.convoys().stream().filter(Campaign.Convoy::human).findFirst().orElseThrow().id();
        c.destroyConvoy(id);
        c=Campaign.load(c.save());
        var w=c.wrecks().getFirst();
        assertEquals(id,w.id());
        assertTrue(c.salvage("engineer",w.x(),w.z()).contains("едет обоз"));
        run(c,600);
        c=Campaign.load(c.save());
        assertEquals(1,c.wrecks().size());
        run(c,470);
        c=Campaign.load(c.save());
        assertTrue(c.wrecks().isEmpty());
        assertEquals(materials,c.materials());
        run(c,920);
        assertEquals(materials+25,c.materials());
        assertEquals("Площадка пуста",c.salvage("engineer",258,300));
    }
}
