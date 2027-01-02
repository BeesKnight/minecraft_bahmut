package ru.lastbahmut.client;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;

class QuickOrdersTest {
    private final QuickOrders.Memory memory=new QuickOrders.Memory();
    private final Army army=new Army();
    private final Army.Squad a=army.form("hero",4,200,120,true);
    private final Army.Squad b=army.form("hero",4,203,120,true);
    private final List<Long> ids=List.of(a.id,b.id);
    private final QuickOrders.Target ground=new QuickOrders.Target(445,119,163);

    private Map<Long,CommandPlan.View> views() { return CommandPlan.views(army,"hero",0); }
    private QuickOrders open() { return new QuickOrders(memory,"winter",7,ids,views(),ground,100); }

    @Test void idSurvivesReopeningReorderingAndTwentySwitches() {
        assertEquals(QuickOrders.NONE,open().chosen());
        for(int i=0;i<20;i++) {
            long next=ids.get(i%2);
            open().choose(1+i%2);
            assertEquals(next,open().chosen());
            assertEquals(next,memory.current("winter",ids.reversed()));
            assertEquals("command "+next+" hold 445 163",open().click("hold"));
        }
        assertEquals(QuickOrders.NONE,memory.current("winter",List.of(a.id)));
        assertEquals(QuickOrders.NONE,memory.current("winter",List.of(a.id)));
        assertEquals(QuickOrders.NONE,memory.current("new",ids));
        assertEquals(a.id,memory.current("new",List.of(a.id)));
    }

    @Test void aMissingPointNeverBecomesACoordinateButFollowWorksWithoutOne() {
        var q=new QuickOrders(memory,"winter",7,ids,views(),null,100);
        q.choose(2);
        for(var action:List.of("assault","patrol","hold","retreat")) {
            assertEquals("",q.click(action));
            assertEquals(QuickOrders.Denial.GROUND,q.blocked(action));
        }
        assertEquals("command "+b.id+" follow",q.click("follow"));
        assertEquals("",q.click("follow"));
    }

    @Test void mobileUsesTheDisplayedIdsForOneOrderOnly() {
        b.issue("follow",100,110,army.lead(b));
        var q=open();
        q.choose(1);
        q.choose(0);
        assertEquals(1,q.size());
        assertEquals(List.of(b.id),q.selected());
        assertEquals("command mobile:"+b.id+" retreat 445 163",q.click("retreat"));
        assertEquals(a.id,open().chosen());
        var stale=open();
        stale.choose(0);
        b.issue("hold",200,110,army.lead(b));
        assertFalse(stale.valid("winter",7,ids,views()));
        assertEquals("",open().click(""));
    }

    @Test void releaseInTheCentreAndCancellationNeverEmitAnOrderEvenWithThreeStages() {
        var map=BattleMap.load("blitz");
        for(int i=0;i<3;i++)CommandPlan.apply(army,"hero",""+a.id,"add_SIGNAL_assault",200,170+i,map,
                0,false,s->true);
        var q=open();
        q.choose(1);
        assertEquals(3,q.queued());
        assertEquals("",q.release(290,""));
        assertTrue(q.closed());
        assertEquals("",q.click("hold"));
        var cancelled=open();
        assertEquals("",cancelled.release(310,"hold"));
        assertEquals("hold",cancelled.pending());
        cancelled.cancel();
        assertEquals("",cancelled.confirm());
        assertEquals("",cancelled.click("hold"));
        assertEquals(3,views().get(a.id).queue().size());
        var confirmed=open();
        assertEquals("",confirmed.click("hold"));
        assertEquals("",confirmed.click("hold"));
        assertEquals("command "+a.id+" hold 445 163",confirmed.confirm());
        assertEquals("",confirmed.confirm());
    }

    @Test void shortPressLocksUntilAClickAndHeldGestureFiresOnce() {
        var q=open();
        q.cycle(1);
        assertEquals("",q.release(279,"retreat"));
        assertTrue(q.fixed());
        q.cycle(-1);
        assertEquals("command "+b.id+" assault 445 163",q.click("assault"));
        assertEquals("",q.release(350,"follow"));
        var held=open();
        assertEquals("command "+b.id+" follow",held.release(280,"follow"));
        assertEquals("",held.release(330,"follow"));
    }

    @Test void rightsAndRevisionChangesInvalidateFrozenInput() {
        var q=open();
        q.choose(2);
        assertTrue(q.valid("winter",7,ids,views()));
        assertFalse(q.valid("winter",8,ids,views()));
        assertFalse(q.valid("summer",7,ids,views()));
        assertFalse(q.valid("winter",7,List.of(a.id),views()));
        b.delegate="other";
        assertFalse(q.valid("winter",7,ids,views()));
    }

    @Test void toggleAccessibilityNeverIssuesAnOrderOnKeyRelease() {
        var q=open();
        q.lock();
        q.choose(1);
        assertEquals("",q.release(9999,"assault"));
        assertFalse(q.closed());
        assertEquals("command "+a.id+" hold 445 163",q.click("hold"));
    }

    @Test void allSupportedOrdersUseTheFrozenPointAndRejectProtocolFragments() {
        for(String action:Army.ORDERS) {
            var q=open();
            q.choose(1);
            assertEquals(119,q.target.y());
            assertEquals("",q.click("hold 0 0"));
            assertEquals("",q.click("signal"));
            assertEquals("command "+a.id+" "+action+(action.equals("follow")?"":" 445 163"),q.click(action));
            assertEquals("",q.click(action));
        }
    }

    @Test void lastFighterLostOrActionChangedCannotBeConfirmedOnAnOldSnapshot() {
        var q=open();
        q.choose(2);
        b.members.removeLast();
        assertFalse(q.valid("winter",7,ids,views()));
        var next=open();
        b.issue("cover",200,110,army.lead(b));
        assertFalse(next.valid("winter",7,ids,views()));
    }

    @Test void endingDemobilizationNeedsExplicitConfirmationAndCannotPassToAnotherSquad() {
        b.demobilizing=true;
        var q=open();
        q.choose(2);
        assertEquals("",q.release(400,"follow"));
        assertEquals("follow",q.pending());
        q.cycle(1);
        assertEquals("",q.confirm());
        q.choose(2);
        assertEquals("",q.click("cover"));
        assertEquals("command "+b.id+" cover 445 163",q.confirm());
        assertEquals("",q.confirm());
    }

    @Test void noMobileSquadCannotRedirectToAllAndACancelledSessionNeverReopens() {
        var q=open();
        q.choose(0);
        assertEquals(QuickOrders.Denial.NO_MOBILE,q.blocked("patrol"));
        assertEquals("",q.release(400,"patrol"));
        assertEquals("",q.click("patrol"));
        q.cancel();
        q.choose(2);
        assertEquals("",q.click("hold"));
    }

    @Test void switchingActionOrMissingSquadNeverConfirmsTheOldSelection() {
        a.demobilizing=true;
        var q=open();
        q.choose(1);
        assertEquals("",q.click("hold"));
        assertEquals("hold",q.pending());
        q.browse();
        assertEquals("",q.confirm());
        assertEquals("",q.click("follow"));
        q.choose(5);
        assertEquals(QuickOrders.NONE,q.chosen());
        assertEquals("",q.confirm());
        assertEquals("",q.click("follow"));
        assertEquals(QuickOrders.Denial.CHOOSE,q.blocked("follow"));
    }

    @Test void shelterAndGatherFollowTheArmyRulesAndNeverChangeTheTarget() {
        for(var action:List.of("shelter","gather")) {
            var q=open();
            q.choose(1);
            String expected=Army.ORDERS.contains(action)?"command "+a.id+" "+action+" 445 163":"";
            assertEquals(expected,q.click(action));
            assertEquals("",q.click(action));
            var missing=new QuickOrders(memory,"winter",7,ids,views(),null,100);
            assertEquals("",missing.click(action));
        }
    }
}
