package ru.lastbahmut.siege;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.intelligence.Dispatch;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FireSafetyTest {
    private static final Blueprint GUN=new Blueprint(Blueprint.Kind.GUN,250,100,0,1);

    private static Campaign.Unit soldier(long id,boolean human,double x,double z,double health) {
        return new Campaign.Unit(id,human,"infantry",1,x,z,health,300,120);
    }

    @Test void seatAssignmentStopsAnExistingSalvoEvenWithoutVisibleSeatAndOnlyDismountCanResumeIt() {
        var troops=List.of(soldier(1,true,250,100,10),soldier(2,true,253,101,10),
                soldier(3,false,251,102,20),soldier(4,true,251,101,0),soldier(5,true,260,101,20));
        var onBoard=new HashSet<Long>();
        var control=new FireControl();
        var crew=new HashSet<Long>();
        assertTrue(FireSafety.crew(GUN,troops,crew,onBoard::contains));
        assertEquals(Set.of(1L,2L),crew);
        assertFalse(FireSafety.crew(GUN,troops,crew,onBoard::contains));
        var initial=new FireControl.Station(GUN,6,0,true,true);
        var order=control.schedule(initial,"p",250,200,FireControl.Round.HE,2,1,0,true);
        onBoard.add(2L);
        crew.clear();
        var blocked=new FireControl.Station(GUN,6,0,FireSafety.crew(GUN,troops,crew,onBoard::contains),true);
        assertTrue(crew.isEmpty());
        assertFalse(blocked.crew());
        assertThrows(IllegalArgumentException.class,()->new FireControl().schedule(blocked,"p",250,200,
                FireControl.Round.HE,1,0,0,true));
        assertNull(control.step(order.id(),blocked,20));
        assertEquals(FireControl.Status.NO_CREW,control.at(GUN).status());
        assertEquals(2,control.at(GUN).left());
        assertEquals(0,control.airborne());
        var gson=new Gson();
        control=gson.fromJson(gson.toJson(control),FireControl.class);
        control.validate(500,600,20);
        onBoard.add(1L);
        assertFalse(FireSafety.crew(GUN,troops,crew,onBoard::contains));
        assertNull(control.step(order.id(),blocked,100));
        onBoard.clear();
        var resumed=new FireControl.Station(GUN,6,0,FireSafety.crew(GUN,troops,crew,onBoard::contains),true);
        assertNotNull(control.step(order.id(),resumed,101));
        assertEquals(1,control.at(GUN).left());
        assertNull(control.step(order.id(),blocked,101+FireControl.RELOAD));
        assertTrue(control.cancel(order.id(),"p",false));
        assertEquals(1,control.airborne());
        assertEquals(0,control.active());
    }

    @Test void warningsCoverEverySquadMemberAndConvoyButNeverRevealEnemyPositions() {
        var units=new ArrayList<Campaign.Unit>();
        for(int i=1;i<=70;i++)units.add(soldier(i,true,100+i,100,20));
        units.add(soldier(71,true,810.2,4700.2,1));
        units.add(soldier(72,true,810.7,4700.8,20));
        units.add(soldier(73,false,412,4100,20));
        units.add(soldier(74,true,600,4200,0));
        var cells=FireSafety.allies(units,List.of(new Campaign.Convoy(1,true,260,2700,1,""),
                new Campaign.Convoy(2,false,361,2800,1,"")));
        assertEquals(72,cells.size());
        assertTrue(FireSafety.near(cells,800,4700,6));
        assertFalse(FireSafety.near(cells,800,4700,4));
        assertTrue(FireSafety.near(cells,260,2700,4));
        assertFalse(FireSafety.near(cells,412,4100,6));
        assertFalse(FireSafety.near(cells,600,4200,6));
        assertFalse(FireSafety.near(cells,361,2800,6));
        assertFalse(FireSafety.near(cells,300,120,6));
    }

    @Test void enemyCrewNeedsBothAssignedLiveGunners() {
        var units=List.of(soldier(1,true,251,102,30),soldier(2,false,252,103,10),soldier(3,false,253,102,1));
        var taken=new HashSet<Long>();
        assertFalse(FireSafety.gunners(GUN,units,taken,List.of(1L,3L)));
        assertTrue(taken.isEmpty());
        assertTrue(FireSafety.gunners(GUN,units,taken,List.of(2L,3L)));
        assertEquals(Set.of(2L,3L),taken);
        assertFalse(FireSafety.gunners(GUN,units,taken,List.of(2L,3L)));
    }

    @Test void higherDeckCannotStaffTheGunAndAReplacementTargetChecksTheActualAltitude() {
        var ground=new Campaign.Unit(1,true,"infantry",1,250,64,100,20,250,64,100);
        var roof=new Campaign.Unit(2,true,"infantry",1,250,71,100,20,250,71,100);
        assertFalse(FireSafety.crew(GUN,List.of(ground,roof),new HashSet<>(),id->false));
        var order=new FireControl().schedule(new FireControl.Station(GUN,6,0,true,true),"p",250,200,70,
                FireControl.Round.HE,1,0,0,true);
        var below=new Campaign.Unit(2,true,"infantry",1,250,58,200,20,250,58,200);
        var crossing=new Campaign.Unit(2,true,"infantry",1,250,69,200,20,250,69,200);
        assertTrue(FireSafety.clear(order,List.of(below),List.of()));
        assertFalse(FireSafety.clear(order,List.of(crossing),List.of()));
        assertFalse(FireSafety.clear(order,List.of(),List.of(new Campaign.Convoy(1,true,250,200,1,""))));
    }

    @Test void onlyHumanBatteriesCanWaiveTheFriendlyFireInterlock() {
        var station=new FireControl.Station(GUN,6,0,true,true);
        for(boolean human:List.of(true,false)) {
            var fire=new FireControl();
            var owner=human?"p":FireControl.ENEMY;
            var order=fire.schedule(station,owner,250,200,FireControl.Round.HE,1,0,0,true);
            var soldier=new Campaign.Unit(1,human,"infantry",1,250,64,200,20,250,64,200);
            var troops=List.of(soldier);
            assertFalse(FireSafety.clear(order,troops,List.of(),false));
            assertEquals(human,FireSafety.clear(order,troops,List.of(),true));
            assertNull(fire.step(order.id(),station,0,false,FireSafety.clear(order,troops,List.of(),true)));
            assertEquals(FireControl.Status.NO_REPORT,fire.at(GUN).status());
            assertEquals(1,fire.at(GUN).left());
            assertEquals(0,fire.airborne());
        }
    }

    @Test void mapUsesTheSameFreshEvidenceAndAgeAsTheGun() {
        var patrol=new Campaign.Report(250,200,40,90,"Конница",true);
        var spot=new Dispatch.Spot("scout","Пушка",254,205,10,140,12);
        var words=new Dispatch.Spot("other","Со слов",250,200,41,90,42);
        var reports=List.of(patrol,new Campaign.Report(249,202,45,91,"Слух",false));
        var fixes=FireSafety.evidence(List.of(spot,words),reports,47);
        assertEquals(2,fixes.size());
        assertEquals(40,FireSafety.latest(fixes,250,200).seen());
        assertEquals(10,FireSafety.latest(fixes,256,200).seen());
        assertNull(FireSafety.latest(fixes,244,200));
        var expired=FireSafety.evidence(List.of(spot,words),reports,90);
        assertEquals(10,FireSafety.latest(expired,250,200).seen());
    }

    @Test void anUnpublishedSightOrHearsayCannotConfirmSomeoneElsesMission() {
        var mail=new Dispatch();
        var spot=mail.record("scout","wagon:8","Обоз",250,200,0);
        assertTrue(FireSafety.reported(mail.visible("scout",1),List.of(),1,250,200));
        assertFalse(FireSafety.reported(mail.visible("gunner",1),List.of(),1,250,200));
        mail.dispatch("scout",Set.of(spot.id()),"",2,1,false);
        mail.tick(10,true);
        assertFalse(FireSafety.reported(mail.visible("gunner",10),List.of(),10,250,200));
        assertEquals(1,mail.publish(11));
        assertTrue(FireSafety.reported(mail.visible("gunner",11),List.of(),11,255,195));
        assertFalse(FireSafety.reported(mail.visible("gunner",11),List.of(),11,256,200));
        assertFalse(FireSafety.reported(mail.visible("gunner",spot.expires()),List.of(),spot.expires(),250,200));
        var word=new Dispatch.Spot("other","Со слов",250,200,1,100,1);
        assertFalse(FireSafety.reported(List.of(word),List.of(),11,250,200));
        var patrol=new Campaign.Report(250,200,10,18,"Дозор",true);
        assertFalse(FireSafety.reported(List.of(),List.of(patrol),9,250,200));
        assertTrue(FireSafety.reported(List.of(),List.of(patrol),11,250,200));
        assertFalse(FireSafety.reported(List.of(),List.of(patrol),18,250,200));
    }
}
