package ru.lastbahmut.client.planning;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlanInputTest {
    private final PlanInput input=new PlanInput();
    private int orders;

    private void draw(long revision) {
        input.begin(revision);
        input.add(0,0,20,20,()->orders++);
        input.add(20,0,20,20,null);
        input.add(40,0,20,20,()->orders+=10);
    }

    @Test void refusesHiddenAndOldActionsAndConsumesOnlyOneActivationPerFrame() {
        draw(4);
        assertFalse(input.click(19,1,5));
        assertFalse(input.click(20,1,4));
        assertTrue(input.click(19,1,4));
        assertFalse(input.click(19,1,4));
        assertEquals(1,orders);
        draw(5);
        input.reset();
        assertFalse(input.click(0,0,5));
        assertEquals(1,orders);
    }

    @Test void tabSkipsDisabledButtonsAndHoldingEnterCannotExecuteAnotherOrder() {
        draw(1);
        input.step(true);
        assertTrue(input.focused(40,0));
        assertTrue(input.enter(1));
        draw(1);
        input.step(false);
        assertTrue(input.focused(0,0));
        input.enter(1);
        assertEquals(10,orders);
        input.release();
        assertTrue(input.enter(1));
        assertEquals(11,orders);
    }

    @Test void changingToModalDoesNotActivateAnUnderlyingButton() {
        draw(2);
        input.step(false);
        input.reset();
        input.begin(2);
        input.add(25,60,30,20,()->orders+=7);
        assertFalse(input.enter(2));
        input.release();
        assertFalse(input.click(10,10,2));
        assertTrue(input.click(30,65,2));
        assertEquals(7,orders);
    }

    @Test void focusTracksIdentityEvenWhenTheVisibleListReorders() {
        input.begin(1);
        input.add("store/7",0,10,90,20,()->orders++);
        input.step(false);
        input.begin(2);
        input.add("store/6",0,10,90,20,()->orders+=10);
        input.add("store/7",0,30,90,20,()->orders++);
        assertTrue(input.focused(0,30));
        assertTrue(input.enter(2));
        assertEquals(1,orders);
        input.release();
        input.begin(3);
        input.add("store/6",0,30,90,20,()->orders+=10);
        assertFalse(input.enter(3));
        assertEquals(1,orders);
    }

    @Test void sendingBlocksFastDoubleClicksAcrossSnapshotRefreshes() {
        assertTrue(input.send(1000));
        draw(2);
        assertFalse(input.send(1050));
        assertTrue(input.send(1500));
    }
}
