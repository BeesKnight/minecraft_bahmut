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

    @Test void handDeliveryAtDamagedLoftStillNeedsAnExplicitPublicationAndCannotRelay() {
        var mail=new Dispatch();
        mail.office().start(new PostOffice.Point(500,64,100));
        var field=mail.office().build(new PostOffice.Point(500,64,480));
        mail.office().bind("reader",field.at());
        var desk=Dispatch.table(field);
        var writer=new PostOffice.Point(desk.x()+2,64,desk.z());
        var note=mail.record("scout","wagon:5","Обоз",517,560,5);
        assertEquals(2,mail.office().damage(500,480));
        assertEquals(1,mail.hand("scout",Set.of(note.id()),2,writer,6));
        assertEquals(4,mail.available("scout",6));
        assertEquals(1,mail.received(2,6));
        assertTrue(mail.visible("reader",6).isEmpty());
        assertFalse(mail.request("reader",note.id(),6));
        assertEquals("В штабе",mail.status(mail.personal("scout",6).getFirst(),6));
        var copy=reload(mail);
        assertThrows(IllegalArgumentException.class,()->copy.hand("scout",Set.of(note.id()),2,writer,7));
        assertThrows(IllegalArgumentException.class,()->copy.dispatch("scout",Set.of(note.id()),"",7,writer));
        assertThrows(IllegalArgumentException.class,()->copy.publishAt(2,Set.of(2),7,Set.of(note.id())));
        assertThrows(IllegalArgumentException.class,()->copy.publishAt(2,Set.of(1,2),7,Set.of(note.id()),writer));
        assertEquals(1,copy.received(2,7));
        assertEquals(1,copy.publishAt(2,Set.of(2),8,Set.of(note.id()),writer).added().size());
        assertEquals(0,copy.received(2,8));
        assertEquals("Опубликована",copy.status(copy.personal("scout",8).getFirst(),8));
        assertEquals(5,copy.visible("reader",8).getFirst().seen());
        assertTrue(copy.visible("base",8).isEmpty());
        assertTrue(copy.request("reader",note.id(),8));
        assertFalse(copy.request("reader",note.id(),9));
        assertTrue(copy.requests("base",9).isEmpty());
        assertEquals(1,copy.requests("reader",9).size());
        assertTrue(copy.requests("reader",note.expires()).isEmpty());
        assertEquals(4,copy.available("scout",9));
    }

    @Test void handDeliveryCannotMoveSomeoneElsesOrAlreadyDispatchedNotesOrSpoofTheTable() {
        var mail=new Dispatch();
        var home=new PostOffice.Point(500,64,100);
        mail.office().start(home);
        var desk=Dispatch.table(mail.office().get(1));
        var writer=new PostOffice.Point(desk.x()+1,64,desk.z());
        var note=mail.record("scout","wagon:5","Обоз",517,560,5);
        var stranger=mail.record("other","wagon:6","Обоз",508,530,4);
        var word=mail.record("scout","word:5:4","Со слов",510,570,5);
        var selected=Set.of(note.id());
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",selected,1,home,6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",selected,1,new PostOffice.Point(desk.x(),67,desk.z()),6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",selected,2,writer,6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",Set.of(),1,writer,6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",Set.of(note.id(),stranger.id()),1,writer,6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",Set.of(note.id(),word.id()),1,writer,6));
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",selected,1,writer,note.expires()));
        mail.office().active(1,false);
        assertThrows(IllegalArgumentException.class,()->mail.hand("scout",selected,1,writer,6));
        assertEquals(0,mail.received(1,6));
        assertEquals(4,mail.available("scout",6));
        mail.office().active(1,true);
        for(int i=1;i<=4;i++) {
            var flown=mail.record("scout","unit:"+i,"Пехота",510+i,200,7);
            mail.dispatch("scout",Set.of(flown.id()),"",7,writer);
            assertThrows(IllegalArgumentException.class,()->mail.hand("scout",Set.of(flown.id()),1,writer,7));
        }
        assertEquals(0,mail.available("scout",7));
        assertEquals(1,mail.hand("scout",selected,1,writer,8));
        assertEquals(0,mail.available("scout",8));
        assertEquals(1,mail.received(1,8));
    }

    @Test void aRelayLabelCannotTurnHearsayIntoAnArtilleryTarget() {
        var mail=new Dispatch();
        mail.office().start(new PostOffice.Point(500,64,100));
        var spot=mail.record("p","site:gunEast","Со слов разведчика",520,120,0);
        var selected=Set.of(spot.id());
        var desk=Dispatch.table(mail.office().get(1));
        assertThrows(IllegalArgumentException.class,()->mail.hand("p",selected,1,desk,0));
        assertEquals(1,mail.dispatch("p",selected,"",0,0,false));
        assertEquals(1,mail.tick(1,true));
        assertEquals(1,mail.publish(2));
        assertEquals(1,mail.visible("gunner",3).size());
        assertFalse(mail.request("gunner",spot.id(),3));
        assertTrue(mail.requests("gunner",3).isEmpty());
    }

    @Test void aVerbalMarkCannotClaimTheIdentityOfAnObservedUnitOrReplaceIt() {
        var mail = new Dispatch();
        var rumour = mail.record("scout","word:5:4","Генерал",110,90,100);
        assertFalse(rumour.observed());
        assertFalse(rumour.confirmed(100));
        var seen = mail.record("scout","site:gunEast","Батарея",110,90,200);
        var falseReport = mail.record("scout","site:gunEast","Со слов разведчика",110,90,201);
        assertTrue(seen.confirmed(202));
        assertFalse(falseReport.confirmed(202));
        assertTrue(mail.visible("scout",202).contains(seen));
        assertTrue(mail.visible("scout",202).contains(falseReport));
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
