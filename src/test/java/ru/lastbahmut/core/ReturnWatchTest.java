package ru.lastbahmut.core;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.core.ReturnWatch.*;

class ReturnWatchTest {
    private final Playtest.Participant actor=new Playtest.Participant(2,"medic","long");

    private ReturnWatch reload(ReturnWatch event) {
        var gson=new Gson();
        return gson.fromJson(gson.toJson(event),ReturnWatch.class);
    }

    @Test void timeStartsAtWoundAndSurvivesBothRestarts() {
        var r=reload(new ReturnWatch(100));
        assertEquals("",r.stop(actor,101,Action.BUILD));
        assertEquals("",r.arrived(actor,1,Site.POST,99,5));
        assertEquals("LB-PLAY tick=1000 participant=2 role=medic mode=long event=return target=1/post answer=arrived reason=- ms=45000",
                r.arrived(actor,1,Site.POST,1000,5));
        r=reload(r);
        assertTrue(r.observing());
        assertFalse(r.helped(5));
        assertTrue(r.helped(6));
        assertEquals("",r.arrived(actor,1,Site.POST,1001,6));
        assertEquals("",r.stop(actor,999,Action.HIT));
        assertTrue(r.stop(actor,1899,Action.CARE).endsWith("answer=active reason=care ms=89950"));
        assertEquals("",reload(r).stop(actor,1900,Action.HIT));
    }

    @Test void newInjuryClosesThePreviousObservationWithoutAnAction() {
        var r=new ReturnWatch(0);
        r.arrived(actor,7,Site.POST,900,0);
        assertTrue(r.stop(actor,1800,null).endsWith("target=7/post answer=interrupted reason=wound ms=90000"));
        assertFalse(r.observing());
        assertEquals("",r.stop(actor,1801,Action.HIT));
    }

    @Test void rearAndVoluntaryReturnNeverCountAsPosts() {
        assertTrue(new ReturnWatch(1).arrived(actor,2,Site.REAR,2,0).contains("target=2/rear "));
        assertTrue(new ReturnWatch(1).arrived(actor,2,Site.HOME,2,0).contains("target=2/home "));
    }

    @Test void aWarningIsNotConfirmationAndAStaleChoiceIsNotAccepted() {
        assertTrue(Playtest.action(actor,10,"giveup","На подтверждение есть 10 с. Без него продолжаем ждать помощь.",false,1)
                .contains("answer=preview reason=confirmation"));
        assertTrue(Playtest.action(actor,11,"giveup confirm","Запросите отказ заново. Цена изменилась",false,1)
                .contains("answer=denied reason=stale"));
        assertTrue(Playtest.action(actor,12,"carry home","Пополнение в крепости.",false,1)
                .contains("target=home answer=accepted"));
        var result=Playtest.action(actor,12,"carry join pAlice","Alice • Взяли носилки вдвоём. Госпиталь",false,1);
        assertTrue(result.contains("target=join answer=accepted"));
        assertFalse(result.contains("Alice"));
    }
}
