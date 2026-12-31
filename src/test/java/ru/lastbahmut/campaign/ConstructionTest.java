package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConstructionTest {
    @Test void fundingIsAtomicAndDoesNotConflateWorkersWithTheArmory() {
        for (Profile profile : Profile.values()) {
            var c = Campaign.start(profile.key,3,1,7);
            assertTrue(c.friendlyAt(250,50));
            assertFalse(c.friendlyAt(-1,30));
            var neutral=c.objectives().get(4);
            assertFalse(c.friendlyAt(neutral.x(),neutral.z()));
            int reserve=c.reserve(),basic=c.materials(),reinforced=c.reinforced();
            assertFalse(c.fundWork(-1,0));
            assertFalse(c.fundWork(basic+1,1));
            assertFalse(c.fundWork(1,reinforced+1));
            assertEquals(basic,c.materials());
            assertEquals(reinforced,c.reinforced());
            assertTrue(c.fundWork(30,8));
            assertTrue(c.fundWork(0,6));
            assertTrue(c.hireWorkers(3));
            assertFalse(c.hireWorkers(reserve));
            var loaded = Campaign.load(c.save());
            assertEquals(reinforced-14,loaded.reinforced());
            assertEquals(3,loaded.workersHired());
            assertEquals(reserve-3,loaded.reserve());
            loaded.refundWork(30,14);
            assertEquals(reinforced,loaded.reinforced());
            assertEquals(basic,loaded.materials());
            loaded.releaseWorkers(3);
            assertThrows(IllegalArgumentException.class, () -> loaded.releaseWorkers(1));
            assertEquals(reserve,Campaign.load(loaded.save()).reserve());
        }
    }

    @Test void buildersDrawRationsAndArePartOfTheSnapshotBalance() {
        var c = Campaign.start("long",1,6,9);
        var control = Campaign.load(c.save());
        assertTrue(c.hireWorkers(30));
        var online = List.of(new Campaign.Player("a",250,50,true));
        for (int i=0;i<600;i++) {
            c.tick(online,List.of());
            control.tick(online,List.of());
        }
        assertEquals(1,control.rations()-c.rations());
        var json = JsonParser.parseString(c.save()).getAsJsonObject();
        json.getAsJsonObject("depot").addProperty("builders",29);
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(json.toString()));
    }
}
