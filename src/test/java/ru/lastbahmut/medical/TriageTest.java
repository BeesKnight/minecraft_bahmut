package ru.lastbahmut.medical;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TriageTest {
    @Test void refusalQuoteAndCountdownSurviveTheBoardRoundTrip() {
        var refusal=new Triage.Refusal(15,true,true,FieldCare.Phase.STABLE);
        var prompt=new Triage.Prompt("aid request","","carry home","","giveup",refusal.price(),refusal,515,0);
        var gson=new com.google.gson.Gson();
        var restored=gson.fromJson(gson.toJson(prompt),Triage.Prompt.class);
        assertEquals(refusal,restored.refusal());
        assertEquals(515,restored.downTicks());
        assertEquals(0,restored.respawnTicks());
        assertNull(Triage.Prompt.NONE.refusal());
        assertEquals(0,Triage.Prompt.NONE.downTicks());
        assertEquals(0,Triage.Prompt.NONE.respawnTicks());
    }

    @Test void headlineKeepsNamesAndRemainingWorkSeparateFromTheCasualtyClock() {
        var args=new java.util.ArrayList<>(List.of("Medic 1","2"));
        var prompt=new Triage.Prompt("","","","","","",null,310,0,
                "lastbahmut.04.care.headline.dressing",args,false);
        args.clear();
        var json=new com.google.gson.Gson();
        var copy=json.fromJson(json.toJson(prompt),Triage.Prompt.class);
        assertEquals(prompt,copy);
        assertEquals(List.of("Medic 1","2"),copy.headlineArgs());
        assertEquals(310,copy.downTicks());
        assertFalse(copy.reserveEmpty());
        var waiting=new Triage.Prompt("aid request","","","","","",null,0,20,
                "lastbahmut.04.care.headline.reserve_empty",List.of(),true);
        assertTrue(json.fromJson(json.toJson(waiting),Triage.Prompt.class).reserveEmpty());
        assertTrue(Triage.Prompt.NONE.headlineKey().isEmpty());
        assertTrue(Triage.Prompt.NONE.headlineArgs().isEmpty());
    }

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

    @Test void anIneligibleReviveCannotHideAReachableBleedingSoldier() {
        var aimed=new Triage.Target("p1","Илья",600,1,true,false,false,true,false);
        var pair=List.of(aimed,NPC);
        assertEquals("aid bandage n6",Triage.suggest(pair,false,true,true).aidCommand());
        assertEquals("aid bandage n6",Triage.suggest(pair,true,true,false).aidCommand());
        var repeat=new Triage.Target("p1","Илья",600,1,true,false,false,false,false);
        var prompt=Triage.suggest(List.of(repeat,NPC),true,true,true);
        assertEquals("aid bandage n6",prompt.aidCommand());
        assertEquals("carry lift p1",prompt.carryCommand());
        assertFalse(Triage.matches(aimed.aid().split(" "),prompt.aidCommand()));
        assertEquals("aid revive p1",Triage.suggest(List.of(PLAYER,NPC),true,false,true).aidCommand());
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

    @Test void aSecondPatientUnderTheCrosshairCannotStealAnOccupiedTarget() {
        var occupied=new Triage.Target("p1","Илья",300,1,true,false,true,true,true);
        var far=new Triage.Target("n6","№6",80,9,true,true,false,false,false);
        var stable=new Triage.Target("p2","Пётр",99,4,true,false,false,true,false);
        for(var group:List.of(List.of(occupied,stable,far),List.of(far,stable,occupied))) {
            var offer=Triage.suggest(group,true,true,true);
            assertEquals("",offer.aidCommand());
            assertEquals("",offer.carryCommand());
            assertTrue(offer.aidHint().contains("Илья"));
            assertTrue(offer.carryHint().contains("Илья"));
        }
        assertEquals("aid revive p2",Triage.suggest(List.of(far,stable),true,true,true).aidCommand());
    }

    @Test void explicitConfirmationCannotBeInferredFromAnUntargetedCommand() {
        assertFalse(Triage.matches(new String[]{"giveup"},"giveup confirm"));
        assertTrue(Triage.matches(new String[]{"aid"},"aid bandage n6"));
        assertTrue(Triage.matches(new String[]{"carry"},"carry lift p1"));
    }

    @Test void assignedStretcherOffersASecondPlaceOnly() {
        var carrying=new Triage.Target("p1","Илья",600,1,false,false,false,true,true);
        var next=Triage.suggest(List.of(carrying),true,true,true);
        assertEquals("carry join p1",next.carryCommand());
        assertTrue(next.aidCommand().isEmpty());
        assertFalse(Triage.matches(new String[]{"carry","lift","p1"},next.carryCommand()));
    }
}
