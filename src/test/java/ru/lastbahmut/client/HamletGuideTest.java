package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.TransportView;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.maps.FarmTrail;
import static org.junit.jupiter.api.Assertions.*;

class HamletGuideTest {
    private final HamletGuide guide=new HamletGuide();
    private final Hamlet.View cart=new Hamlet().view(false);

    @Test void volunteerTakesPriorityAndSoloCanAlwaysChooseManualLoading() {
        var free=List.of("Саша","","Вера");
        assertTrue(HamletGuide.standby(true,true,1,List.of()));
        for(int party=2;party<=12;party++)
            assertEquals(party>=3 && party<=6,HamletGuide.standby(false,true,party,free));
        assertFalse(HamletGuide.standby(false,true,3,List.of("","Саша","")));
        assertFalse(HamletGuide.standby(false,false,3,free));
        assertFalse(HamletGuide.standby(false,true,3,List.of()));
        var loader=new HamletGuide.Loader();
        assertTrue(loader.assisted("a",cart,true));
        loader.choose("a",false);
        assertFalse(loader.assisted("a",cart,true));
        var pending=new Hamlet.View(1,Hamlet.Phase.FARM,0,15,0,0,450,419,true,"",false,"",8);
        assertTrue(loader.assisted("a",pending,false));
        assertTrue(loader.assisted("b",cart,true));
        loader.choose("b",true);
        assertTrue(loader.assisted("b",cart,false));
        assertFalse(loader.assisted("c",cart,false));
    }

    @Test void onlyTheServerOfferedHamletRideIsShownInPreparation() {
        var home=new TransportView.Option("ride home","Домой","",true,0,0,500,100,"");
        var stop=new TransportView.Option("ride front -1","К хутору","",true,500,100,500,410,"");
        var travel=new TransportView(true,false,"","",500,100,0,0,0,0,0,List.of(home,stop));
        assertSame(stop,HamletGuide.carriage(travel));
        assertNull(HamletGuide.carriage(TransportView.NONE));
        var aboard=new TransportView(true,true,"","",500,122,500,410,288,30,0,List.of(stop));
        assertNull(HamletGuide.carriage(aboard));
        var after=new TransportView(true,false,"","",500,100,0,0,0,0,0,List.of(home));
        assertNull(HamletGuide.carriage(after));
    }

    @Test void firstInvitationLeadsThroughTheGateAndContinuesForPlayersAlreadyApproaching() {
        var hint=guide.current("a",cart,true,0,false,500,100);
        assertEquals(new FarmTrail.Point(500,419),hint.next());
        var next=guide.current("a",cart,true,1500,false,500,418);
        assertEquals(new FarmTrail.Point(450,419),next.next());
        assertNull(guide.current("a",new Hamlet().view(true),true,1800,false,453,419));
        assertNull(guide.current("a",cart,true,1900,false,500,418));
    }

    @Test void invitationYieldsToAnAssignmentTheSignalOrAPlayerWhoRemainsAtTheFort() {
        assertNull(guide.current("a",cart,true,2,true,500,100));
        assertNull(guide.current("b",cart,false,5,false,500,100));
        assertNull(guide.current("c",cart,true,900,false,500,100));
        guide.choose("c",HamletGuide.Choice.CART);
        assertNotNull(guide.current("c",cart,false,1000,false,500,100));
        guide.choose("c",HamletGuide.Choice.OFF);
        assertNull(guide.current("c",cart,false,1001,false,500,100));
        assertNotNull(guide.current("d",cart,true,10,false,500,100));
    }

    @Test void shortcutStopsBeforeTruceThenLeadsToTheFarmAndEnds() {
        guide.choose("a",HamletGuide.Choice.TRAIL);
        var path=guide.current("a",cart,true,1000,false,380,495);
        assertTrue(path.path().stream().allMatch(p->p.z()<500));
        assertEquals(new FarmTrail.Point(380,496),path.next());
        var open=guide.current("a",cart,false,1001,false,380,495);
        assertEquals(new FarmTrail.Point(342,554),open.next());
        assertNull(guide.current("a",cart,false,2000,false,310,603));
        assertNull(guide.current("a",cart,false,3000,false,329,603));
    }

    @Test void cartLeavingEndsTheLocalRouteEvenWhenSomeCargoRemains() {
        guide.choose("a",HamletGuide.Choice.CART);
        var left=new Hamlet.View(2,Hamlet.Phase.OUT,1,14,0,0,451,419,false,"",false,"",0);
        assertNull(guide.current("a",left,true,500,false,500,250));
        assertNull(guide.current("a",cart,true,510,false,500,250));
    }
}
