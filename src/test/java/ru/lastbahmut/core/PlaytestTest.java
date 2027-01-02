package ru.lastbahmut.core;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.core.Playtest.Activity.*;

final class PlaytestTest {
    private final Playtest.Participant actor=new Playtest.Participant(2,"medic","long");

    @Test void noFreeTextEvenForMalformedPacketsAndReplies() {
        var unknown=new Playtest.Participant(2,"Private","Alice");
        assertEquals("",Playtest.action(actor,10,"chat Secret","Secret",false,500));
        assertEquals("",Playtest.action(actor,10,"unknown Secret","Secret",false,500));
        var entry=Playtest.action(unknown,200,"dispatch Private Alice Secret","Данные Secret",false,17);
        assertEquals("LB-PLAY tick=200 participant=2 role=unknown mode=unknown event=dispatch target=- answer=reply reason=unclassified ms=17",entry);
        assertFalse(Playtest.action(actor,120,"aid bandage p00000000-0000-0000-0000-000000000001",
                "Перевязка • Alice",false,1).contains("Alice"));
    }
    @Test void hamletManifestDistinguishesSelectionAndConfirmation() {
        var mark=Playtest.action(actor,10,"hamlet 5 mark-GRAIN","Выбрано мест · 4/4",false,1);
        assertTrue(mark.contains("target=5/mark-GRAIN answer=accepted"));
        var help=Playtest.action(actor,11,"hamlet 6 help","Сержант грузит · 4/4",false,1);
        assertTrue(help.contains("target=6/help answer=accepted"));
        assertTrue(Playtest.action(actor,12,"hamlet 6 mark-Alice","Обоз изменился",false,1)
                .contains("target=6 answer=denied reason=stale"));
    }
    @Test void acceptedRejectedAndReplayedAreSeparate() {
        var ok=Playtest.action(actor,5,"command 47 follow","Приказ принят",false,7);
        assertTrue(ok.contains("event=command target=47/follow answer=accepted reason=- ms=7"));
        assertTrue(Playtest.action(actor,20,"command 47 follow","План уже изменён.",false,1).contains("denied reason=stale"));
        assertTrue(Playtest.action(actor,21,"command 47 follow","Приказ принят",true,1).contains("replayed reason=duplicate"));
    }
    @Test void aWorkshopShiftHasAnOutcomeWithoutLeakingTheSessionToken() {
        var c=ru.lastbahmut.campaign.Campaign.start("long",1,6,42);
        var map=ru.lastbahmut.maps.BattleMap.load("long");
        var reply=ru.lastbahmut.economy.FacilityBook.order(c,map,"workshop",true,"SMITH",1,0,1,1);
        var line=Playtest.action(actor,10,"facility Private SMITH 1 0 1 1",reply,false,1);
        assertTrue(line.contains("event=facility target=- answer=accepted"),reply);
        assertFalse(line.contains("Private"));
        assertTrue(Playtest.action(actor,11,"facility Private SMITH 1 0 1 1","Нет доступа к производству",false,1)
                .contains("answer=denied"));
    }

    @Test void dutySignalsOnlyLogThePreset() {
        var line=Playtest.action(actor,10,"signal done 2 3 Private","Передано · Готово · Private",false,1);
        assertTrue(line.contains("event=signal target=done answer=accepted"));
        assertFalse(line.contains("Private"));
    }
    @Test void aLoadedCartIsNotABusyResource() {
        for(String reply:java.util.List.of("У руин · занято 2/4","У руин · занято 4/4","Едем в госпиталь","Едем на склад"))
            assertTrue(Playtest.action(actor,10,"hamlet 1 FIRST",reply,false,1).contains("answer=accepted"),reply);
        assertTrue(Playtest.action(actor,11,"hamlet 1 FIRST","Обоз изменился. Проверьте груз.",false,1).contains("denied reason=stale"));
        assertTrue(Playtest.action(actor,12,"build","Место занято бойцом.",false,1).contains("denied reason=unavailable"));
    }
    @Test void excludesPauseAndCountsEachMillisecondOnce() {
        var events=new ArrayList<String>();
        var timer=new Playtest.Clock(events::add);
        timer.sample(actor,FIELD,1,100);
        timer.sample(actor,FIELD,2,200);
        timer.sample(actor,MENU,3,300);
        timer.sample(actor,PLANNING,4,500);
        timer.sample(actor,RIDE,5,800);
        timer.sample(actor,AID,6,1100);
        timer.sample(actor,INACTIVE,7,1600);
        timer.close(5000);
        timer.close(6000);
        assertEquals(5,events.size());
        assertTrue(events.getFirst().endsWith("ms=200"));
        assertEquals(1500,events.stream().mapToInt(line->Integer.parseInt(line.split(" ms=")[1])).sum());
        assertEquals(INACTIVE,Playtest.activity(false,true,true,true,true));
        assertEquals(AID,Playtest.activity(true,true,true,true,true));
        assertEquals(RIDE,Playtest.activity(true,false,true,true,true));
        assertEquals(PLANNING,Playtest.activity(true,false,false,true,true));
        assertEquals(MENU,Playtest.activity(true,false,false,true,false));
        assertEquals(FIELD,Playtest.activity(true,false,false,false,false));
    }
}
