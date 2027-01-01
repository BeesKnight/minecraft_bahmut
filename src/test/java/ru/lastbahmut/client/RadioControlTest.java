package ru.lastbahmut.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.RadioControl.Action.*;

class RadioControlTest {
    private final RadioControl state=new RadioControl(600);
    private RadioControl.Action field(boolean click,boolean held,long now) {
        return state.tick(true,true,click,held,"match","west",1,now);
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
        assertTrue(state.acknowledge(state.pulse(),"west",5));
        assertTrue(state.ready(6));
        assertEquals(INTERRUPT,state.tick(false,true,false,true,"match","west",1,7));
        assertFalse(state.ready(7));
        assertEquals(NONE,field(false,true,8));
        assertEquals(NONE,field(false,false,9));
        assertEquals(PRESS,field(true,true,10));
        assertFalse(state.ready(11));
    }

    @Test void lateReplyCannotReopenAnOldRouteOrConfirmTheNextOne() {
        field(true,true,0);
        long old=state.pulse();
        assertEquals(RELEASE,field(false,false,10));
        assertFalse(state.acknowledge(old,"west",11));
        assertEquals(PRESS,field(true,true,12));
        long current=state.pulse();
        assertFalse(state.acknowledge(old,"west",13));
        assertFalse(state.acknowledge(current+1,"west",14));
        assertFalse(state.ready(15));
        assertTrue(state.acknowledge(current,"west",16));
        assertFalse(state.acknowledge(current,"west",17));
        assertTrue(state.ready(18));
    }

    @Test void channelMustMatchAndDeadlineIsMeasuredFromRequest() {
        field(true,true,0);
        state.acknowledge(state.pulse(),"east",1);
        assertFalse(state.ready(2));
        assertEquals(NONE,field(false,true,199));
        assertEquals(PRESS,field(false,true,200));
        assertTrue(state.acknowledge(state.pulse(),"west",590));
        assertTrue(state.ready(599));
        assertFalse(state.ready(600));
        assertEquals(PRESS,field(false,true,601));
        state.acknowledge(state.pulse(),"west",1001);
        assertFalse(state.ready(1001));
    }

    @Test void renewalsAllowOnePendingRequestAndANewerAcknowledgementSupersedesIt() {
        field(true,true,0);
        var first=state.pulse();
        assertEquals(PRESS,field(false,true,200));
        var second=state.pulse();
        assertTrue(state.acknowledge(first,"west",260));
        assertTrue(state.ready(399));
        assertTrue(state.acknowledge(second,"west",405));
        assertFalse(state.acknowledge(first,"",407));
        assertTrue(state.ready(408));
        assertFalse(state.ready(600));
    }

    @Test void losingVoiceReconnectAndChangingMatchOrChannelAreTerminalForThisHold() {
        for(int i=0;i<4;i++) {
            field(true,true,0);
            state.acknowledge(state.pulse(),"west",5);
            assertEquals(INTERRUPT,state.tick(true,i!=0,false,true,i==1?"new":"match",
                    i==2?"east":"west",i==3?2:1,7));
            assertFalse(state.ready(8));
            assertEquals(NONE,field(false,true,9));
        }
    }
}
