package ru.lastbahmut.client.interactions;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UseLatchTest {
    private final UseLatch<String> latch=new UseLatch<>();

    @Test void holdingUseFromAFreeLookCannotSweepIntoAPurchase() {
        assertFalse(latch.press(null,1));
        latch.show("arrows",2);
        assertFalse(latch.press("arrows",3));
        latch.release();
        assertTrue(latch.press("arrows",4));
        latch.show("stake",5);
        assertFalse(latch.press("stake",6));
    }

    @Test void secondClickCannotTurnAFirstMarkIntoAnInstantPurchase() {
        latch.show("mark",0);
        assertTrue(latch.press("mark",1));
        latch.release();
        latch.show("dig",50);
        assertFalse(latch.press("dig",60));
        latch.release();
        latch.show("dig",255);
        assertTrue(latch.press("dig",260));
    }

    @Test void aSweepBackOntoTheOriginalTargetDoesNotResurrectCancelledUse() {
        latch.show("patient",0);
        assertTrue(latch.press("patient",1));
        latch.show("crate",2);
        assertNull(latch.check("crate",3,false));
        latch.show("patient",4);
        assertNull(latch.check("patient",5,true));
        latch.show("patient",260);
        assertTrue(latch.press("patient",261));
        assertEquals("patient",latch.check("patient",262,true));
        assertNull(latch.check("patient",263,true));
    }

    @Test void timeoutOrAnotherAlertBeforeReleaseCancelsTheOrder() {
        latch.show("arrows",0);
        assertTrue(latch.press("arrows",1));
        latch.hide();
        assertNull(latch.check("arrows",2,true));
        latch.show("arrows",300);
        assertTrue(latch.press("arrows",301));
        latch.show("arrows",1900);
        assertNull(latch.check("arrows",1901,true));
    }

    @Test void newTargetHiddenHintStaleFrameAndLostFocusRequireAFreshGesture() {
        latch.show("patient",0);
        assertFalse(latch.press("crate",1));
        latch.release();
        latch.show("patient",2);
        latch.hide();
        assertFalse(latch.press("patient",3));
        latch.release();
        latch.show("patient",4);
        assertFalse(latch.press("patient",305));
        latch.cancel();
        latch.show("patient",306);
        assertFalse(latch.press("patient",307));
        latch.release();
        latch.show("patient",308);
        assertTrue(latch.press("patient",309));
    }
}
