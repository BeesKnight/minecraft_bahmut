package ru.lastbahmut.intelligence;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class DispatchTest {
    private static Dispatch reload(Dispatch source) {
        Gson gson = new Gson();
        return gson.fromJson(gson.toJson(source),Dispatch.class);
    }

    @Test void uninterruptedSightOfSameTargetIsRequiredAndDoesNotTrackAfterwards() {
        var eye = new Observation();
        var a = new Observation.Target("unit:1","Пехота",52,98);
        var b = new Observation.Target("unit:2","Пехота",52,98);
        for (int i = 1; i < 40; i++) assertFalse(eye.watch("p",a,i).complete());
        eye.watch("p",null,40);
        assertEquals(1,eye.watch("p",a,41).held());
        assertEquals(1,eye.watch("p",b,42).held());
        for (int i = 43; i < 81; i++) assertFalse(eye.watch("p",b,i).complete());
        assertTrue(eye.watch("p",b,81).complete());
        assertFalse(eye.watch("p",b,82).complete());
        assertEquals(1,eye.watch("p",b,84).held());
        assertEquals(160,Observation.required("Генерал"));
        assertEquals(100,Observation.required("Командир"));
    }

    @Test void deliveryNeedsARecipientAndTheReturnTripConsumesAPigeon() {
        Dispatch d = new Dispatch();
        var a = d.record("p","unit:1","Пехота",87,89,20);
        var b = d.record("p","unit:2","Командир",89,89,30);
        assertEquals(2,d.visible("p",31).size());
        assertTrue(d.visible("q",31).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> d.dispatch("q",Set.of(a.id()),"",40,10,false));
        assertEquals(2,d.dispatch("p",Set.of(a.id(),b.id()),"Север",40,80,true));
        assertEquals(3,d.available("p",41));
        assertThrows(IllegalArgumentException.class, () -> d.dispatch("p",Set.of(b.id()),"",42,80,true));
        Dispatch resumed = reload(d);
        assertEquals(0,resumed.tick(239,true));
        assertEquals(0,resumed.tick(240,false));
        assertEquals(0,resumed.received(260));
        assertEquals(2,resumed.tick(300,true));
        assertEquals(2,resumed.received(300));
        assertTrue(resumed.visible("q",300).isEmpty());
        assertEquals("Север",resumed.inbox(300).getFirst().note());
        assertEquals(1,resumed.publish(300,Set.of(a.id())).size());
        assertEquals(1,resumed.received(300));
        assertEquals(20,resumed.visible("q",300).getFirst().seen());
        assertEquals(3,resumed.available("p",499));
        assertEquals(4,reload(resumed).available("p",500));
    }

    @Test void delayedCopyCannotOverwriteANewerPositionOfTheSameGeneral() {
        Dispatch d = new Dispatch();
        d.record("p","boss","Генерал",7,11,0);
        d.dispatch("p",Set.of(),"",0,120,false);
        d.record("q","boss","Генерал",8,15,20);
        d.dispatch("q",Set.of(),"",20,12,false);
        d.tick(40,true);
        assertEquals(1,d.publish(40));
        d.tick(200,true);
        assertEquals(0,d.publish(200));
        assertEquals(8,d.visible("r",200).getFirst().x());
        assertEquals(1,d.visible("r",6020).size());
        assertTrue(d.visible("r",7220).isEmpty());
    }

    @Test void permanentBunkerAndHearsayNeverBecomePreciseByWaiting() {
        Dispatch d = new Dispatch();
        d.record("p","b","Бункер",7,11,300);
        var word = d.record("p","w","Со слов",10,10,300);
        assertThrows(IllegalArgumentException.class, () -> d.dispatch("p",Set.of(word.id()),"",301,0,false));
        d.prune(100000);
        assertEquals("Бункер",d.visible("p",100000).getFirst().label());
        assertEquals(1,d.visible("p",100000).size());
    }

    @Test void lettersFromOldSavesRetainTheirOriginalTimetable() {
        Dispatch d = new Gson().fromJson("""
            {"mail":[{"author":"p","label":"Пехота","x":17,"z":27,"seen":3,"expires":2403,"arrival":8}],"shared":[]}
            """,Dispatch.class);
        assertTrue(d.inbox(7).isEmpty());
        assertTrue(d.inbox(8).getFirst().id() > 0);
        assertEquals(1,d.publish(8));
        assertEquals(3,d.visible("q",9).getFirst().seen());
        assertNotNull(d.focus);
    }
}
