package ru.lastbahmut.client.ui;

/** One gesture per tick. A held key cannot become a fresh press after a change of focus. */
public final class FieldInput {
    public enum Key { DESK, MAP, RIDE, AID, CARRY }

    private int held;
    private boolean waitForUseRelease;
    private boolean handled;

    public void begin(boolean useDown) {
        handled = false;
        if (!useDown) waitForUseRelease = false;
    }

    public boolean press(Key key, boolean clicked, boolean down) {
        int mask = 1 << key.ordinal();
        boolean fresh = clicked && (held & mask) == 0;
        held = down ? held | mask : held & ~mask;
        if (handled || !fresh) return false;
        handled = true;
        return true;
    }

    public void cancel(boolean useDown) {
        held = -1;
        handled = true;
        waitForUseRelease |= useDown;
    }

    public boolean useBlocked() {
        return waitForUseRelease;
    }
}
