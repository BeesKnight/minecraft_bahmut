package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.maps.MapLens;
import static org.junit.jupiter.api.Assertions.*;

class FieldInterfaceTest {
    private static Option option(String action,int z,boolean available) {
        return new Option(action,action,"",available,500,130,500,z,"");
    }

    @Test void allCampaignPagesRemainReachableFromFourSections() {
        for(boolean winter:List.of(true,false)) {
            var pages=new ArrayList<Integer>();
            for(var group:DeskSection.values())for(int page:group.pages(winter)){
                assertSame(group,DeskSection.of(page));
                pages.add(page);
            }
            assertEquals(4,DeskSection.values().length);
            assertSame(DeskSection.SUMMARY,DeskSection.of(DeskSection.JOURNAL));
            assertEquals(winter?List.of(0,1,2,3,4,5,6,7,8,9):List.of(0,1,2,3,4,5,6,9),
                    pages.stream().sorted().toList());
        }
    }

    @Test void reopeningAtAChangedResolutionKeepsTheViewportAndTargetOnlyInTheSameCampaign() {
        var old=new MapLens(1000,5000);
        old.resize(450,380);
        old.near(567,1200,384);
        var saved=MapPosition.capture("alpha","long",old,562,1222);
        var map=new MapLens(1000,5000);
        map.resize(650,509);
        assertFalse(saved.restore("alpha","normal",map,650,509));
        assertFalse(saved.restore("bravo","long",map,650,509));
        assertTrue(saved.restore("alpha","long",map,650,509));
        assertEquals(old.x(),map.x(),1e-6);
        assertEquals(old.z(),map.z(),1e-6);
        assertEquals(old.scale(),map.scale(),1e-6);
        assertEquals(562,saved.tx());
        assertEquals(1222,saved.tz());
        old.all();
        MapPosition.capture("alpha","long",old,-1,-1).restore("alpha","long",map,650,509);
        assertTrue(map.overview());
    }

    @Test void chosenSquadAndReturnTakePrecedenceOverOtherTripsWithoutAutomaticBoarding() {
        var menu=new RideChoices();
        var squad=option("ride squad 2 17",2100,true);
        var front=option("ride front 4",695,true);
        var home=option("ride return 2",100,true);
        menu.update(List.of(option("ride squad 1 11",1100,true),front,option("ride home",100,true),
                option("ride return 20",100,true),squad,home),2,17);
        assertEquals(List.of(squad,front,home),menu.shown());
        assertEquals("",menu.confirm());
        menu.cycle(-1);
        assertTrue(menu.selected(home));
        menu.cycle(1);
        assertTrue(menu.selected(squad));
        assertEquals(17,menu.revision());
        assertEquals("ride squad 2 17",menu.confirm());
        assertEquals("",menu.confirm());
    }

    @Test void sameStopButNewRiskOrDetourRequiresASeparateChoice() {
        var menu=new RideChoices();
        String action="ride aid hospital patient";
        var safe=new Option(action,"Госпиталь","2:00",true,500,130,462,186,"road/120/ok");
        var ticking=new Option(action,"Госпиталь","1:59",true,500,130,462,186,"road/120/ok");
        var late=new Option(action,"Госпиталь","срок под угрозой",true,500,130,462,186,"ford/166/late");
        menu.update(List.of(safe),2,7);
        menu.choose(0);
        menu.update(List.of(ticking),2,7);
        assertTrue(menu.ready());
        menu.update(List.of(late),2,7);
        assertEquals("",menu.confirm());
        menu.choose(0);
        assertEquals(action+" @ford/166/late",menu.confirm());
    }

    @Test void unavailableOrChangedStopsCannotRedirectThePlayer() {
        var menu=new RideChoices();
        var a=option("ride aid 8 patient",231,true);
        var b=option("ride aid 9 patient",689,false);
        menu.update(List.of(a,b),2,7);
        menu.choose(1);
        assertEquals("",menu.confirm());
        menu.choose(0);
        menu.update(List.of(b,a),2,7);
        assertTrue(menu.selected(a));
        menu.update(List.of(option(a.action(),163,true)),2,7);
        assertEquals("",menu.confirm());
        menu.choose(0);
        menu.update(List.of(option(a.action(),163,true)),2,8);
        assertEquals("",menu.confirm());
        menu.choose(0);
        menu.update(List.of(option(a.action(),163,false)),2,8);
        assertEquals("",menu.confirm());
    }

    @Test void urgentAlertsTakePriorityAndRepeatedReceiptsAreGroupedWithinTenSeconds() {
        var alerts=new FieldAlerts();
        alerts.post(FieldAlerts.Priority.ORDER,"Выдвигаемся",0);
        alerts.post(FieldAlerts.Priority.DELIVERY,"Груз",1);
        alerts.post(FieldAlerts.Priority.NEWS,"Известие",2);
        assertEquals("Угроза",alerts.hint("Угроза","Помощь","Помеха",5));
        assertEquals("Помощь",alerts.hint(null,"Помощь","Помеха",5));
        assertEquals("Помеха",alerts.hint(null,null,"Помеха",5));
        assertEquals("Выдвигаемся",alerts.hint(null,null,null,5));
        assertEquals("Груз",alerts.hint(null,null,null,2000));
        assertNull(alerts.hint(null,null,null,2002));
        alerts.post(FieldAlerts.Priority.ORDER,"Выдвигаемся",9999);
        assertEquals("Выдвигаемся ×2",alerts.hint(null,null,null,10000));
        alerts.post(FieldAlerts.Priority.ORDER,"Выдвигаемся",10001);
        assertEquals("Выдвигаемся",alerts.hint(null,null,null,10001));
        alerts.clear();
        assertNull(alerts.hint(null,null,null,10001));
    }
}
