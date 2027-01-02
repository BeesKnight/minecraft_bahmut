package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutcomeTest {
    @Test void onlyTheCurrentCommanderCanCloseAnActiveCampaignAndTheReportSurvivesReload() {
        var c = Campaign.reserveWinter(81,List.of("leader","deputy"),0,4107,true);
        c.commanders("leader","deputy");
        var log = new Chronicle();
        var service = new Chronicle.Contribution();
        log.bind(id -> id.equals("deputy") ? service : null);
        c.chronicle(log);
        assertFalse(c.end("leader"));
        assertTrue(c.land(81));
        var players = List.of(new Campaign.Player("leader",496,113,true));
        c.tick(players,List.of());
        log.dressed("deputy");
        c.roster(List.of("leader"));
        c.pause(true);
        var paused = c.save();
        c.tick(players,List.of());
        assertEquals(paused,c.save());
        assertFalse(c.end("deputy"));
        assertTrue(c.end("leader"));
        assertTrue(c.finished());
        assertEquals("none",c.winner());
        assertTrue(c.status().startsWith("Партия закрыта"));
        var result = c.outcome();
        assertEquals(c.ticks(),result.tick());
        assertEquals("lastbahmut.04.outcome.stopped",result.reasonKey());
        assertEquals(1,result.contributions().get("deputy").service().bandages());
        assertEquals(result,log.replay().outcome());
        assertThrows(UnsupportedOperationException.class, () -> result.contributions().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.stores().getFirst().goods().clear());
        assertEquals(c.reserve(),result.reserve());
        assertEquals(c.logistics().stores(),result.stores());
        assertEquals(c.units().stream().filter(Campaign.Unit::human).count(),result.people());
        var restored = Campaign.load(c.save());
        assertEquals(result,restored.outcome());
        restored.commanders("leader","deputy");
        var events = log.replay().changes().size();
        restored.chronicle(log);
        assertEquals(events,log.replay().changes().size());
        var before = restored.save();
        assertFalse(restored.end("leader"));
        restored.pause(false);
        restored.tick(players,List.of());
        assertFalse(restored.spendRations(1));
        assertEquals(before,restored.save());
    }

    @Test void changingFinalHeadcountInvalidatesTheSnapshot() {
        var c = Campaign.start("blitz",0,1,4107);
        c.commanders("leader","");
        c.tick(List.of(new Campaign.Player("leader",250,50,true)),List.of());
        assertTrue(c.end("leader"));
        var data = JsonParser.parseString(c.save()).getAsJsonObject();
        data.getAsJsonObject("outcome").addProperty("humanLosses",999);
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(data.toString()));
    }
}
