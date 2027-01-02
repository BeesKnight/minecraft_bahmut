package ru.lastbahmut.client.ui;

/** An active match can already be visible to a passenger or a late arrival. Only the handoff enables input. */
public final class ArrivalGate {
    private boolean station;
    private boolean waitingForBoard;
    private String landed;

    public boolean ownsInput() {
        return station || waitingForBoard;
    }

    /** Called on a client-side transition from the station or scene owner, never inferred from elapsed time. */
    public boolean change(boolean active, String currentMatch) {
        if (active == station) return false;
        station = active;
        waitingForBoard = !station && currentMatch == null;
        landed = station ? null : currentMatch;
        return true;
    }

    public boolean accept(String campaign, String phase, boolean member) {
        if (station) return true;
        if (waitingForBoard && member && phase.equals("ACTIVE")) {
            landed = campaign;
            waitingForBoard = false;
        }
        if (!campaign.equals(landed)) return true;
        if (phase.equals("LOBBY") || phase.equals("BUILDING") || phase.equals("EMPTY")) return false;
        if (phase.equals("FINISHED")) landed = null;
        return true;
    }

    public void reset() {
        station = waitingForBoard = false;
        landed = null;
    }
}
