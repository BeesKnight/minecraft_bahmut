package ru.lastbahmut.client.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.ui.FieldInput.Key.*;

class FieldInputTest {
    private final FieldInput input=new FieldInput();

    @Test void anOpenDeskGestureConsumesCompetingFieldActions() {
        input.begin(false);
        assertTrue(input.press(DESK,true,true));
        assertFalse(input.press(RIDE,true,false));
        assertFalse(input.press(AID,true,true));
        input.begin(false);
        assertFalse(input.press(AID,true,true));
        assertFalse(input.press(AID,false,false));
        input.begin(false);
        assertTrue(input.press(AID,true,false));
    }

    @Test void aLostFocusOrWheelRequiresReleasingHeldKeysAndLabor() {
        input.cancel(true);
        assertFalse(input.press(CARRY,true,true));
        assertFalse(input.press(DESK,false,false));
        input.begin(true);
        assertTrue(input.useBlocked());
        assertFalse(input.press(CARRY,true,true));
        assertTrue(input.press(DESK,true,false));
        input.cancel(false);
        input.begin(true);
        assertTrue(input.useBlocked());
        input.begin(false);
        assertFalse(input.useBlocked());
        assertFalse(input.press(CARRY,false,false));
        assertTrue(input.press(CARRY,true,true));
    }

    @Test void anIdleUseButtonDoesNotSwallowTheFirstClickAfterAMenu() {
        input.cancel(false);
        assertFalse(input.useBlocked());
        input.begin(false);
        assertFalse(input.press(MAP,false,false));
        assertTrue(input.press(MAP,true,false));
        assertFalse(input.press(MAP,true,false));
    }
}
