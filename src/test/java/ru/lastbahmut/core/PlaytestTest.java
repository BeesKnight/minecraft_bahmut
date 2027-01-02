package ru.lastbahmut.core;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.core.Playtest.Activity.*;

final class PlaytestTest {
    private final Playtest.Participant actor=new Playtest.Participant(2,"medic","long");

    @Test void transferQuotesAndEarlyCollectionOnlyExposeTheActionAndCartNumbers() {
        var order=Playtest.action(actor,10,"withdraw transfer 2 3 811 105 FOOD",
                "Попутка №3 заберёт до 2 ящ. у №2",false,4);
        assertTrue(order.contains("target=transfer/2/3 answer=accepted"));
        var pickup=Playtest.action(actor,11,"facility private millcart_1_0_713",
                "Обоз №4 выехал за мукой · прикройте дорогу",false,4);
        assertTrue(pickup.contains("target=millcart answer=accepted"));
        assertFalse(pickup.contains("private") || pickup.contains("713"));
        assertTrue(Playtest.action(actor,12,"facility private millcart_1_0_Alice",
                "Действие больше недоступно",false,1).contains("target=- answer=denied reason=stale"));
    }
    @Test void consequenceReviewNeverRecordsConfirmationNumbersOrReportLines() {
        var preview=Playtest.action(actor,10,"withdraw base 0 2 120 1","Саша · Подтвердите /lb withdraw confirm 123",false,2);
        assertTrue(preview.contains("target=base/0/2 answer=preview"));
        assertFalse(preview.contains("123") || preview.contains("Саша"));
        assertTrue(Playtest.action(actor,10,"withdraw draft 0 1 120 1","План №0 → №1 сохранён.",false,1)
                .contains("target=draft/0/1 answer=accepted"));
        assertTrue(Playtest.action(actor,11,"withdraw confirm 123","Общий отход №0 → №2",false,2)
                .contains("target=confirm answer=accepted"));
        assertTrue(Playtest.action(actor,12,"yard disable","Выбор орудия · 12 с",false,1)
                .contains("target=disable answer=preview"));
        assertTrue(Playtest.action(actor,13,"yard confirm 123","Обезвреживание · оставайтесь у орудия 12 с",false,1)
                .contains("target=confirm answer=accepted"));
        assertTrue(Playtest.action(actor,14,"fire cancel 2","Отменена огневая задача №2.",false,1)
                .contains("target=cancel/2 answer=accepted"));
    }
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
    @Test void aGroupSignalAndADisbandRequestDescribeDifferentActions() {
        assertTrue(Playtest.action(actor,10,"command 0 signal 0 0","Сигнал принят • отрядов 1",false,1)
                .contains("target=0/signal answer=accepted"));
        assertTrue(Playtest.action(actor,11,"command 0 undo 0 0","Гарнизоны остаются на позициях",false,1)
                .contains("target=0/undo answer=denied reason=unavailable"));
        for(var reply:java.util.List.of("Отряд №13 идёт к казарме и распустится по прибытии","В резерв вернулись 3"))
            assertTrue(Playtest.action(actor,12,"disband 13",reply,false,1).contains("target=13 answer=accepted"));
        assertFalse(Playtest.action(actor,13,"disband 13","Отряд №13 занят",false,1).contains("answer=accepted"));
    }
    @Test void theTimelineDistinguishesAddingAStageFromReplacingTheQueue() {
        assertTrue(Playtest.action(actor,10,"recruit 3","Отряд №2 сформирован, бойцов 3",false,1)
                .contains("target=3 answer=accepted"));
        assertTrue(Playtest.action(actor,11,"command 2 add_SIGNAL_hold 12 13","Этап добавлен",false,1)
                .contains("target=2/add_SIGNAL_hold answer=accepted"));
        assertTrue(Playtest.action(actor,12,"command 2 add_SECRET_hold 12 13","Неизвестный этап",false,1)
                .contains("target=2 answer="));
    }

    @Test void acceptedRejectedAndReplayedAreSeparate() {
        var ok=Playtest.action(actor,5,"command 47 follow","Приказ принят",false,7);
        assertTrue(ok.contains("event=command target=47/follow answer=accepted reason=- ms=7"));
        assertTrue(Playtest.action(actor,20,"command 47 follow","План уже изменён.",false,1).contains("denied reason=stale"));
        assertTrue(Playtest.action(actor,21,"command 47 follow","Приказ принят",true,1).contains("replayed reason=duplicate"));
    }
    @Test void networkRefusalsHaveLocaleIndependentMeasurements() {
        var line=Playtest.action(actor,10,"command 2 signal","Приказ принят",false,4,Playtest.Refusal.STALE);
        assertTrue(line.endsWith("answer=denied reason=stale ms=4"));
        assertEquals(line,Playtest.action(actor,10,"command 2 signal","",false,4,Playtest.Refusal.STALE));
        assertTrue(Playtest.action(actor,10,"command 2 signal","",true,4,Playtest.Refusal.STALE)
                .endsWith("answer=replayed reason=duplicate ms=4"));
        assertEquals("",Playtest.action(actor,10,"chat Private","",false,1,Playtest.Refusal.ARGUMENTS));
    }
    @Test void aWorkshopShiftHasAnOutcomeWithoutLeakingTheSessionToken() {
        var c=ru.lastbahmut.campaign.Campaign.start("long",1,6,42);
        var map=ru.lastbahmut.maps.BattleMap.load("long");
        var reply=ru.lastbahmut.economy.FacilityBook.order(c,map,"workshop",true,"SMITH",1,0,1,1);
        var line=Playtest.action(actor,10,"facility Private SMITH 1 0 1 1",reply,false,1);
        assertTrue(line.contains("event=facility target=SMITH answer=accepted"),reply);
        assertFalse(line.contains("Private"));
        assertTrue(Playtest.action(actor,11,"facility Private SMITH 1 0 1 1","Нет доступа к производству",false,1)
                .contains("answer=denied"));
    }

    @Test void operationTargetsUsePresetsAndLocalNumbersOnly() {
        var cases=java.util.Map.of(
            "plan ditch 406 282 2 4 0 1","DITCH",
            "works crew 2","crew/2",
            "works mark 407 63 282 998771","mark",
            "withdraw move 0 1 120 1 bridge 4 food","move/0/1",
            "store batch WORKSHOP 0","batch/WORKSHOP",
            "kit medic","medic",
            "request add auto 3 arrows 64 128 2 auto auto","add/3",
            "command mobile:13,20 follow","mobile/follow",
            "request policy defend","policy/DEFEND",
            "reportmark 114 2","114/2");
        cases.forEach((cmd,value)->assertTrue(Playtest.action(actor,10,cmd,"",false,10)
                .contains(" target="+value+" answer="),cmd));
        for(var cmd:java.util.List.of("facility 1234567 private","facility 1234567 WORKSHOP",
                "withdraw move 0 1234567name","command mobile:1234567name follow","delegate 5 1234567"))
            assertFalse(Playtest.action(actor,10,cmd,"",false,5).contains("1234567"),cmd);
        assertTrue(Playtest.action(actor,10,"store batch WORKSHOP 0",
                "Мастерская · 4 чел. · стройматериалы × 40 → тыл №0 · 2:00",false,1).contains("answer=accepted"));
    }
    @Test void cancelledWheelAndClientSubmissionAreNotServerOrders() {
        assertTrue(Playtest.wheel(actor,100,14,false,121).endsWith("event=wheel target=14 answer=client reason=cancelled ms=121"));
        assertTrue(Playtest.wheel(actor,200,0,true,840).endsWith("event=wheel target=mobile answer=client reason=submitted ms=840"));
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
