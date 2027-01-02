package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.DeskFocus.Key.*;

class DeskFocusTest {
    private final DeskFocus focus=new DeskFocus();
    private final List<String> pressed=new ArrayList<>();
    private int scroll;

    private boolean key(DeskFocus.Key code,boolean shift) { return focus.key(code,shift,true,n->scroll=n); }
    private void tab(boolean shift) { assertTrue(key(TAB,shift)); }
    private void press(DeskFocus.Key code) { assertTrue(key(code,false));focus.release(code); }
    private void button(String id,int y) {focus.add(id,5,y,30,10,()->pressed.add(id));}
    private void list(int size,int visible) {
        focus.invalidate();
        button("header",0);
        for(int i=0;i<size;i++) {
            String name="item-"+i;
            focus.row(name,i,scroll,visible,5,20+(i-scroll)*10,30,10,()->pressed.add(name));
        }
        button("submit",200);
    }

    @Test void shiftTabStartsAtTheLastEnabledButtonAndWrapsBothWays() {
        button("first",0);
        focus.add("disabled",5,15,30,10,null);
        button("last",30);
        tab(true);
        assertEquals(30,focus.current().y());
        tab(false);
        assertEquals(0,focus.current().y());
        tab(false);
        assertEquals(30,focus.current().y());
        press(KP_ENTER);
        assertEquals(List.of("last"),pressed);
    }

    @Test void localKeysStayConsumedEvenWithoutFocusOrEnabledButtons() {
        tab(false);
        press(ENTER);
        press(KP_ENTER);
        press(SPACE);
        assertFalse(key(OTHER,false));
        assertTrue(pressed.isEmpty());
    }

    @Test void tabScrollsLongProductionAndFacilityListsWithoutRunningHiddenActions() {
        for(int visible:List.of(8,9)) {
            focus.reset();
            scroll=0;
            list(18,visible);
            tab(false);
            for(int i=0;i<18;i++) {
                tab(false);
                assertEquals(Math.max(0,i-visible+1),scroll);
                list(18,visible);
                assertEquals("row/item-"+i,focus.current().id());
                assertTrue(focus.current().visible());
            }
            for(int i=16;i>=0;i--) {
                tab(true);
                list(18,visible);
                assertEquals("row/item-"+i,focus.current().id());
            }
            assertEquals(0,scroll);
            assertTrue(pressed.isEmpty());
        }
    }

    @Test void aClippedRowCannotFireBeforeItWasPainted() {
        list(3,2);
        tab(false);tab(false);tab(false);tab(false);
        assertEquals(1,scroll);
        press(ENTER);
        assertTrue(pressed.isEmpty());
        list(3,2);
        press(SPACE);
        assertEquals(List.of("item-2"),pressed);
    }

    @Test void enterAManuallyScrolledListAtTheVisibleEdge() {
        scroll=4;
        list(20,8);
        tab(false);tab(false);
        assertEquals("row/item-4",focus.current().id());
        focus.reset();
        list(20,8);
        tab(true);tab(true);
        assertEquals("row/item-11",focus.current().id());
        assertEquals(4,scroll);
        assertFalse(focus.click(10,110));
        assertTrue(focus.click(10,20));
        assertEquals(List.of("item-4"),pressed);
    }

    @Test void changedPermissionOrAnotherOrderInTheSameSlotDropsTheOldAction() {
        button("cancel/45",100);
        tab(false);
        focus.invalidate();
        button("cancel/46",100);
        assertNull(focus.current());
        press(ENTER);
        tab(false);
        focus.invalidate();
        focus.add("cancel/46",5,100,30,10,null);
        press(SPACE);
        assertFalse(focus.click(10,105));
        assertTrue(pressed.isEmpty());
    }

    @Test void aHeldKeyCannotResendAnOrderAfterARefresh() {
        button("order",100);
        tab(false);
        assertTrue(key(ENTER,false));
        button("order",100);
        assertTrue(key(ENTER,false));
        assertEquals(List.of("order"),pressed);
        focus.release(ENTER);
        press(ENTER);
        assertEquals(List.of("order","order"),pressed);
    }

    @Test void inactiveScreensDiscardFocusAndDoNotPassKeysToBindings() {
        button("order",120);
        tab(false);
        assertTrue(focus.key(ENTER,false,false,n->fail()));
        assertTrue(focus.key(OTHER,false,false,n->fail()));
        button("order",120);
        press(SPACE);
        assertTrue(pressed.isEmpty());
    }
}
