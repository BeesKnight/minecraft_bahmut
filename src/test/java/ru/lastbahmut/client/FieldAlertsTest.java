package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.FieldAlerts.Key;
import ru.lastbahmut.client.FieldAlerts.Offer;
import ru.lastbahmut.medical.Triage;

import static org.junit.jupiter.api.Assertions.*;

class FieldAlertsTest {
    private final FieldAlerts alerts=new FieldAlerts();
    private static final Triage.Prompt CARE=Triage.suggest(List.of(
            new Triage.Target("p1","Илья",60,2,false,true,false,false,false),
            new Triage.Target("n2","Лев",200,3,false,false,false,true,true)),true,true,true);

    private static Board.Post mark(long id,int address) {
        return new Board.Post("",false,List.of(),List.of(),id,address,
                new Board.Report("lastbahmut.06.report.battery",22,70,3),false,false,List.of(),List.of(),0);
    }

    @Test void visibleAidDoesNotAuthorizePickingUpSomeoneElse() {
        var aid=alerts.prompt(CARE,Board.Post.EMPTY,4,false,0);
        assertEquals("aid bandage p1",aid.command());
        assertTrue(aid.hint().contains("Илья") && aid.hint().contains("1 бинт"));
        alerts.display(aid);
        var carry=Offer.care(Key.CARRY,CARE,4);
        assertFalse(alerts.take(carry,alerts.shown(),1));
        assertEquals(carry,alerts.prompt(CARE,Board.Post.EMPTY,4,false,2));
        assertTrue(carry.hint().contains("Помочь нести Лев"));
        assertEquals("carry join n2",carry.command());
        assertFalse(alerts.take(carry,alerts.shown(),3)); // both clicks before a frame
        alerts.display(carry);
        assertTrue(alerts.take(carry,alerts.shown(),4));
        assertFalse(alerts.take(carry,carry,5));
    }

    @Test void hiddenHoneyCostNeedsANewVisibleFrameEvenIfDangerContinues() {
        var patient=new Triage.Target("n8","Кузнец",200,2,true,false,false,true,false);
        var revive=Triage.suggest(List.of(patient),true,true,true);
        var offer=Offer.care(Key.AID,revive,7);
        assertEquals("aid revive n8",offer.command());
        assertTrue(offer.hint().endsWith("1 мёд"));
        assertNull(alerts.prompt(revive,Board.Post.EMPTY,7,true,0));
        assertFalse(alerts.take(offer,null,1));
        assertEquals(offer,alerts.prompt(revive,Board.Post.EMPTY,7,true,2));
        alerts.display(offer);
        assertFalse(alerts.take(offer,null,3)); // F1 after the visible frame
        assertTrue(alerts.take(offer,alerts.shown(),4));
        assertNull(alerts.prompt(revive,Board.Post.EMPTY,7,true,5));
    }

    @Test void obsoleteIdentityStateRevisionOrCostNeverForwardsTheAction() {
        var aid=Offer.care(Key.AID,CARE,17);
        alerts.display(aid);
        assertFalse(alerts.take(new Offer(Key.AID,17,"aid bandage p2",aid.hint()),aid,1));
        assertFalse(alerts.take(new Offer(Key.AID,17,"aid revive p1",aid.hint()),aid,2));
        assertFalse(alerts.take(Offer.care(Key.AID,CARE,18),aid,3));
        assertFalse(alerts.take(new Offer(Key.AID,17,aid.command(),"Нужен мёд"),aid,4));
        assertFalse(alerts.take(Offer.care(Key.AID,Triage.Prompt.NONE,17),aid,5));
        alerts.cancel();
        assertFalse(alerts.take(aid,aid,6));
    }

    @Test void downedPlayersCanPreviewTheirOwnReturnWithoutCallingForHelp() {
        var down=new Triage.Prompt("aid request","Позвать на помощь","carry home","Вернуться в крепости","","");
        var call=alerts.prompt(down,Board.Post.EMPTY,8,false,0);
        alerts.display(call);
        var home=Offer.care(Key.CARRY,down,8);
        assertFalse(alerts.take(home,call,1));
        assertEquals(home,alerts.prompt(down,Board.Post.EMPTY,8,false,2));
        alerts.display(home);
        assertTrue(alerts.take(home,home,3));
        assertEquals(call,alerts.prompt(down,Board.Post.EMPTY,8,false,4));
    }

    @Test void hiddenReportFirstPreviewsTheExactAddressThenSendsOnce() {
        var post=mark(33,2);
        var report=Offer.report(post,11);
        assertEquals("reportmark 33 2",report.command());
        assertEquals(post.report(),report.report());
        assertEquals(2,report.destination());
        assertTrue(report.present());
        assertFalse(Offer.report(Board.Post.EMPTY,11).present());
        assertFalse(alerts.take(report,null,100));
        assertEquals(report,alerts.prompt(CARE,post,11,true,101));
        alerts.display(report);
        assertTrue(alerts.take(report,alerts.shown(),120));
        var next=Offer.report(mark(32,2),12);
        alerts.display(next);
        assertFalse(alerts.take(next,next,180)); // first receipt already arrived
        assertTrue(alerts.take(next,next,850));
    }

    @Test void neitherAHiddenReleaseNorAReplacedMarkOrAddressCanSend() {
        var report=Offer.report(mark(19,1),16);
        alerts.display(report);
        assertFalse(alerts.take(Offer.report(mark(20,1),16),report,1));
        assertFalse(alerts.take(Offer.report(mark(19,2),16),report,2));
        assertFalse(alerts.take(Offer.report(mark(0,1),16),report,3));
        assertFalse(alerts.take(Offer.report(mark(19,0),16),report,4));
        alerts.display(null);
        assertFalse(alerts.take(report,report,5));
        assertNull(alerts.prompt(Triage.Prompt.NONE,mark(19,1),16,true,3505));
    }

    @Test void theCollectionPreviewSurvivesClosingUntilTheNextTapButNotALogout() {
        var report=Offer.report(mark(20,2),22);
        alerts.display(report);
        alerts.request(Key.REPORT,100);
        assertEquals(report,alerts.prompt(CARE,mark(20,2),22,false,110));
        assertTrue(alerts.take(report,alerts.shown(),120));
        alerts.display(report);
        alerts.clear();
        assertNull(alerts.shown());
        assertFalse(alerts.take(report,report,130));
    }

    @Test void redrawingPendingAidCannotSpendTwiceAndRapidCarryDoesNotDropThePatient() {
        var aid=Offer.care(Key.AID,CARE,10);
        alerts.display(aid);
        assertTrue(alerts.take(aid,aid,10));
        alerts.display(aid);
        assertFalse(alerts.take(aid,aid,600));
        var lift=Offer.care(Key.CARRY,CARE,11);
        alerts.display(lift);
        assertTrue(alerts.take(lift,lift,700));
        var release=new Offer(Key.CARRY,12,"carry drop n2","Отпустить");
        alerts.display(release);
        assertFalse(alerts.take(release,release,720));
        assertTrue(alerts.take(release,release,1200));
        alerts.clear();
        alerts.display(aid);
        assertTrue(alerts.take(aid,aid,1300));
    }
}
