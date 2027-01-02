package ru.lastbahmut.client.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArrivalGateTest {
    private final ArrivalGate gate = new ArrivalGate();

    @Test void activeBoardDoesNotReleaseAConvoyOrLateJoin() {
        assertTrue(gate.change(true, null));
        assertTrue(gate.accept("winter", "ACTIVE", true));
        assertFalse(gate.change(true, "winter"));
        assertTrue(gate.ownsInput());
        assertTrue(gate.change(false, "winter"));
        assertFalse(gate.ownsInput());
        assertFalse(gate.accept("winter", "LOBBY", true));
        assertFalse(gate.accept("winter", "BUILDING", false));
        assertTrue(gate.accept("winter", "ACTIVE", true));
        assertTrue(gate.accept("winter", "FINISHED", true));
        assertTrue(gate.accept("next", "LOBBY", false));
    }

    @Test void handoffWaitsForMembershipIfTheBoardArrivesLater() {
        gate.change(true, null);
        gate.change(false, null);
        assertTrue(gate.ownsInput());
        gate.accept("winter", "ACTIVE", false);
        assertTrue(gate.ownsInput());
        gate.accept("winter", "LOBBY", true);
        assertTrue(gate.ownsInput());
        gate.accept("winter", "ACTIVE", true);
        assertFalse(gate.ownsInput());
        assertFalse(gate.change(false, "winter"));
        assertFalse(gate.accept("winter", "LOBBY", true));
    }

    @Test void disconnectClearsBothWaitingAndStaleLobbyGuards() {
        assertFalse(gate.ownsInput());
        gate.change(true, null);
        gate.change(false, null);
        gate.reset();
        assertFalse(gate.ownsInput());
        gate.change(true, null);
        gate.change(false, "same");
        assertFalse(gate.accept("same", "LOBBY", true));
        gate.reset();
        assertTrue(gate.accept("same", "LOBBY", true));
    }
}
