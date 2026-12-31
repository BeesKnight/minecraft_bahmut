package ru.lastbahmut.medical;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TriageTest {
    private static final Triage.Target NPC=new Triage.Target("n6","№6",80,9,false,true,false,false,false);
    private static final Triage.Target PLAYER=new Triage.Target("p1","Илья",600,1,false,false,false,true,false);

    @Test void urgencyBeatsDistanceButLookingAtThePatientExplicitlyOffersThePaidRevive() {
        var plain=Triage.suggest(List.of(PLAYER,NPC),true,true,true);
        assertEquals("aid bandage n6",plain.aidCommand());
        assertEquals("carry lift p1",plain.carryCommand());
        var look=new Triage.Target("p1","Илья",600,1,true,false,false,true,false);
        var aimed=Triage.suggest(List.of(look,NPC),true,true,true);
        assertEquals("aid revive p1",aimed.aidCommand());
        assertTrue(aimed.aidHint().contains("1 мёд"));
        assertTrue(Triage.aimed(0,0,2,0,0,1));
        assertFalse(Triage.aimed(1,0,2,0,0,1));
        assertFalse(Triage.aimed(0,0,-2,0,0,1));
        assertTrue(Triage.suggest(List.of(look),true,true,false).aidCommand().isEmpty());
    }

    @Test void sameKeyCannotSubstituteTheNextWoundOrSpendTwice() {
        var original=Triage.suggest(List.of(NPC,PLAYER),true,true,true);
        var busy=new Triage.Target("n6","№6",78,9,true,true,true,false,false);
        var occupied=Triage.suggest(List.of(busy,PLAYER),true,true,true);
        assertTrue(occupied.aidCommand().isEmpty());
        var fallback=Triage.suggest(List.of(PLAYER),true,true,true);
        assertFalse(Triage.matches(original.aidCommand().split(" "),fallback.aidCommand()));
        assertFalse(Triage.matches(new String[]{"aid","bandage","p1"},fallback.aidCommand()));
        assertFalse(Triage.matches(new String[]{"aid","revive","p1","extra"},fallback.aidCommand()));
        assertTrue(Triage.matches(new String[]{"aid","revive","p1"},fallback.aidCommand()));
    }

    @Test void assignedStretcherOffersASecondPlaceOnly() {
        var carrying=new Triage.Target("p1","Илья",600,1,false,false,false,true,true);
        var next=Triage.suggest(List.of(carrying),true,true,true);
        assertEquals("carry join p1",next.carryCommand());
        assertTrue(next.aidCommand().isEmpty());
        assertFalse(Triage.matches(new String[]{"carry","lift","p1"},next.carryCommand()));
    }
}
