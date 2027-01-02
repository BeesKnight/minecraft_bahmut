package ru.lastbahmut.campaign;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap.Point;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.campaign.TeamSignals.Channel.*;
import static ru.lastbahmut.campaign.TeamSignals.Kind.*;
import static ru.lastbahmut.campaign.TeamSignals.Status.*;

class TeamSignalsTest {
    private static final Point GATE = new Point(500,64,100);
    private static final Campaign.Player WOUNDED = new Campaign.Player("a",500,100,false);
    private static final Campaign.Player MEDIC = new Campaign.Player("b",502,100,true);
    private static final Campaign.Player ENGINEER = new Campaign.Player("c",502,100,true);
    private static final Campaign.Player OTHER_WING = new Campaign.Player("g",500,100,true);

    private static Campaign party() {
        var c = Campaign.start("long",1,7,4107);
        c.roster(List.of("a","b","c","d","e","f","g"));
        return c;
    }

    private static void run(Campaign c, int ticks) {
        for (int i=0; i<ticks; i++) c.tick(List.of(WOUNDED,MEDIC,ENGINEER,OTHER_WING),List.of());
    }

    @Test void onlyOneAllyMayRespondAndTheOriginalAssignmentSurvivesLoading() {
        var c = party();
        var signals = c.teamSignals();
        long id = signals.send(c,WOUNDED,HELP,FIELD,GATE,0);
        assertTrue(id>0);
        assertEquals(0,signals.send(c,WOUNDED,HELP,FIELD,GATE,0));
        assertEquals(SENT,signals.view(c,"b").getFirst().status());
        assertTrue(signals.view(c,"g").isEmpty());
        assertTrue(signals.view(c,"stranger").isEmpty());
        assertFalse(signals.reply(c,OTHER_WING,id,ACCEPTED));
        assertFalse(signals.reply(c,MEDIC,id+1,ACCEPTED));
        assertTrue(signals.reply(c,MEDIC,id,ACCEPTED));
        assertFalse(signals.reply(c,ENGINEER,id,ACCEPTED));
        assertFalse(signals.reply(c,MEDIC,id,COMPLETED));
        c = Campaign.load(c.save());
        signals = c.teamSignals();
        var accepted = signals.view(c,"a").getFirst();
        assertEquals("b",accepted.helper());
        assertEquals(id,accepted.replyTo());
        assertEquals(ACCEPTED,accepted.status());
        assertEquals(60,accepted.nextSignalTick());
        run(c,60);
        assertFalse(signals.reply(c,ENGINEER,id,COMPLETED));
        assertTrue(signals.reply(c,MEDIC,id,COMPLETED));
        assertFalse(signals.reply(c,MEDIC,id,COMPLETED));
        assertEquals(COMPLETED,signals.view(c,"a").getFirst().status());
        run(c,340);
        assertTrue(signals.view(c,"a").isEmpty());
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void staleRequestsCannotBeAcceptedAfterPauseDisconnectOrChangingWing() {
        var c = party();
        var signals = c.teamSignals();
        long id = signals.send(c,ENGINEER,REPAIR,RADIO,GATE,8);
        c.pause(true);
        assertFalse(signals.reply(c,MEDIC,id,ACCEPTED));
        c.pause(false);
        assertTrue(signals.reply(c,MEDIC,id,ACCEPTED));
        assertTrue(c.disconnected("b"));
        assertEquals(CANCELLED,signals.view(c,"c").getFirst().status());
        assertTrue(c.reconnected("b"));
        assertFalse(signals.reply(c,MEDIC,id,ACCEPTED));
        run(c,60);
        long replacement = signals.send(c,ENGINEER,REPAIR,RADIO,GATE,8);
        assertTrue(replacement>id);
        assertFalse(signals.reply(c,MEDIC,id,ACCEPTED));
        assertTrue(c.wing("c",2,500,100));
        assertTrue(signals.view(c,"c").isEmpty());
        assertEquals(CANCELLED,signals.view(c,"b").getFirst().status());
    }

    @Test void unavailableActorsAndInvalidTargetsDoNotSpendTheCooldown() {
        var c = party();
        var signals = c.teamSignals();
        assertEquals(0,signals.send(c,WOUNDED,MARK,FIELD,GATE,0));
        assertEquals(0,signals.send(c,MEDIC,CONTACT,FIELD,GATE,0));
        assertEquals(0,signals.send(c,MEDIC,MARK,FIELD,GATE,3));
        assertEquals(0,signals.send(c,MEDIC,MARK,FIELD,new Point(500,64,700),0));
        assertEquals(0,signals.send(c,MEDIC,MARK,FIELD,new Point(500,400,100),0));
        assertEquals(0,signals.nextSignalTick("b"));
        assertTrue(signals.send(c,MEDIC,MARK,FIELD,GATE,0)>0);
    }
}
