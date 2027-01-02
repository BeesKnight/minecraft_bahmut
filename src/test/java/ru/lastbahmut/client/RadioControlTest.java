package ru.lastbahmut.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.RadioControl.Action.*;
import static ru.lastbahmut.client.RadioControl.Reply.*;

class RadioControlTest {
    private final RadioControl state=new RadioControl(600);
    private RadioControl.Action field(boolean click,boolean held,long now) {
        return state.tick(true,true,click,held,"match","west",1,now);
    }

    @Test void onlyAnActiveFieldCanRouteEvenBeforeTheBScreenArrives() {
        assertTrue(RadioControl.inField(true,false,false,false,false));
        assertFalse(RadioControl.inField(false,false,false,false,false));
        assertFalse(RadioControl.inField(true,true,false,false,false));
        assertFalse(RadioControl.inField(true,false,true,false,false));
        assertFalse(RadioControl.inField(true,false,false,true,false));
        boolean duringRequest=RadioControl.inField(true,false,false,false,true);
        assertFalse(duringRequest);
        assertEquals(PRESS,field(true,true,0));
        long pulse=state.pulse();
        assertEquals(INTERRUPT,state.tick(duringRequest,true,false,true,"match","west",1,1));
        assertEquals(STALE,state.acknowledge(pulse,"west",1,2));
        assertEquals(NONE,field(true,true,3));
    }

    @Test void reconnectBetweenRequestAndAnswerCannotOpenTheNewVoiceSession() {
        assertEquals(PRESS,field(true,true,0));
        long pulse=state.pulse();
        assertEquals(INTERRUPTED,state.acknowledge(pulse,"west",2,3));
        assertFalse(state.ready(4));
        assertEquals(STALE,state.acknowledge(pulse,"west",1,5));
        assertFalse(state.pressed());
        assertTrue(state.releaseRequired());
    }

    @Test void withoutVoiceOnlyAnExplicitClickOpensSignals() {
        assertEquals(SIGNALS,state.tick(true,false,true,false,"match","west",1,0));
        assertEquals(NONE,state.tick(false,false,true,true,"match","west",1,1));
        assertEquals(NONE,state.tick(true,false,false,true,"match","west",1,2));
        assertFalse(state.pressed());
        assertEquals(0,state.pulse());
    }

    @Test void focusMapAndWheelRequireANewPressAfterInterruption() {
        assertEquals(PRESS,field(true,true,0));
        assertEquals(READY,state.acknowledge(state.pulse(),"west",1,5));
        assertTrue(state.ready(6));
        assertEquals(INTERRUPT,state.tick(false,true,false,true,"match","west",1,7));
        assertFalse(state.ready(7));
        assertEquals(NONE,field(false,true,8));
        assertEquals(NONE,field(false,false,9));
        assertEquals(PRESS,field(true,true,10));
        assertFalse(state.ready(11));
    }

    @Test void openingTheMapBeforeTheFirstHeartbeatOrHoldingRDuringAltTabRequiresReleaseInTheField() {
        for(boolean transmitting:new boolean[]{false,true}) {
            if(transmitting)assertEquals(PRESS,field(true,true,0));
            assertEquals(transmitting?INTERRUPT:NONE,state.tick(false,true,true,true,"match","west",1,1));
            assertTrue(state.releaseRequired());
            assertEquals(NONE,state.tick(false,true,false,false,"match","west",1,2));
            assertEquals(NONE,field(true,true,3));
            assertEquals(NONE,field(false,true,400));
            assertTrue(state.releaseRequired());
            assertEquals(NONE,field(false,false,401));
            assertFalse(state.releaseRequired());
            assertEquals(PRESS,field(true,true,402));
            assertEquals(RELEASE,field(false,false,403));
        }
    }

    @Test void losingTheWholeServerLeaseOrReceivingADenialEndsTheHold() {
        assertEquals(PRESS,field(true,true,0));
        assertEquals(READY,state.acknowledge(state.pulse(),"west",1,10));
        assertEquals(INTERRUPT,field(false,true,600));
        assertEquals(NONE,field(true,true,601));
        field(false,false,602);
        assertEquals(PRESS,field(true,true,603));
        assertEquals(INTERRUPTED,state.acknowledge(state.pulse(),"",1,604));
        assertFalse(state.pressed());
        assertEquals(NONE,field(true,true,605));
    }

    @Test void holdingRWithoutVoiceOpensSignalsOnceAndNeverStartsAfterVoiceConnects() {
        assertEquals(SIGNALS,state.tick(true,false,true,true,"match","west",1,0));
        assertEquals(NONE,state.tick(true,false,true,true,"match","west",1,1));
        assertEquals(NONE,field(true,true,2));
        assertEquals(0,state.pulse());
        assertEquals(NONE,field(false,false,3));
        assertEquals(PRESS,field(true,true,4));
    }

    @Test void lateReplyCannotReopenAnOldRouteOrConfirmTheNextOne() {
        field(true,true,0);
        long old=state.pulse();
        assertEquals(RELEASE,field(false,false,10));
        assertEquals(STALE,state.acknowledge(old,"west",1,11));
        assertEquals(PRESS,field(true,true,12));
        long current=state.pulse();
        assertEquals(STALE,state.acknowledge(old,"west",1,13));
        assertEquals(STALE,state.acknowledge(current+1,"west",1,14));
        assertFalse(state.ready(15));
        assertEquals(READY,state.acknowledge(current,"west",1,16));
        assertEquals(STALE,state.acknowledge(current,"west",1,17));
        assertTrue(state.ready(18));
    }

    @Test void channelMustMatchAndDeadlineIsMeasuredFromRequest() {
        field(true,true,0);
        assertEquals(INTERRUPTED,state.acknowledge(state.pulse(),"east",1,1));
        assertFalse(state.ready(2));
        assertFalse(state.pressed());
        assertEquals(NONE,field(true,true,3));
        assertEquals(NONE,field(false,false,4));
        assertEquals(PRESS,field(true,true,5));
        assertEquals(NONE,field(false,true,204));
        assertEquals(PRESS,field(false,true,205));
        assertEquals(READY,state.acknowledge(state.pulse(),"west",1,590));
        assertTrue(state.ready(604));
        assertFalse(state.ready(605));
        assertEquals(PRESS,field(false,true,606));
        assertEquals(INTERRUPTED,state.acknowledge(state.pulse(),"west",1,1006));
        assertFalse(state.ready(1006));
    }

    @Test void unansweredHeartbeatsCannotSilentlyReopenAnExpiredFrequency() {
        assertEquals(PRESS,field(true,true,0));
        assertEquals(READY,state.acknowledge(state.pulse(),"west",1,5));
        assertEquals("west",state.channel());
        assertEquals(PRESS,field(false,true,200));
        assertEquals(PRESS,field(false,true,400));
        assertFalse(state.ready(401));
        assertEquals(INTERRUPTED,state.acknowledge(state.pulse(),"west",1,601));
        assertFalse(state.pressed());
        assertEquals(NONE,field(true,true,602));
    }

    @Test void firstReplyMustStillRespectItsOwnDeadline() {
        field(true,true,0);
        assertEquals(STALE,state.acknowledge(state.pulse(),"west",1,400));
        assertFalse(state.ready(401));
        assertEquals(PRESS,field(false,true,402));
        assertEquals(READY,state.acknowledge(state.pulse(),"west",1,403));
    }

    @Test void renewalsAllowOnePendingRequestAndANewerAcknowledgementSupersedesIt() {
        field(true,true,0);
        var first=state.pulse();
        assertEquals(PRESS,field(false,true,200));
        var second=state.pulse();
        assertEquals(READY,state.acknowledge(first,"west",1,260));
        assertTrue(state.ready(399));
        assertEquals(READY,state.acknowledge(second,"west",1,405));
        assertEquals(STALE,state.acknowledge(first,"",1,407));
        assertTrue(state.ready(408));
        assertFalse(state.ready(600));
    }

    @Test void losingVoiceReconnectAndChangingMatchOrChannelAreTerminalForThisHold() {
        for(int i=0;i<4;i++) {
            field(true,true,0);
            state.acknowledge(state.pulse(),"west",1,5);
            assertEquals(INTERRUPT,state.tick(true,i!=0,false,true,i==1?"new":"match",
                    i==2?"east":"west",i==3?2:1,7));
            assertFalse(state.ready(8));
            assertEquals(NONE,field(false,true,9));
            assertEquals(NONE,field(true,true,10));
            assertEquals(NONE,field(false,false,11));
        }
    }
}
