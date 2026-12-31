package ru.lastbahmut.simulation;

/** A single executor per unit. A non-ticking chunk cannot retain a live actor, even during hysteresis. */
public final class Projection {
    public enum Band { MODEL, LOCAL, FULL }
    public static final int CLOSE=96, FAR=192, GRACE=200;
    private long fullUntil=-1,localUntil=-1,busyUntil=-1;
    private Band band=Band.MODEL;

    public Band band() { return band; }

    public Band sample(double distanceSquared,boolean ticking,long now) {
        if (!ticking) {
            fullUntil=localUntil=busyUntil=-1;
            return band=Band.MODEL;
        }
        if (distanceSquared<=CLOSE*CLOSE) fullUntil=now+GRACE;
        if (distanceSquared<=FAR*FAR) localUntil=now+GRACE;
        return band=now<fullUntil?Band.FULL:now<localUntil?Band.LOCAL:Band.MODEL;
    }

    /** At medium range, idle searches run every second. Fighting uses normal attack and draw timing. */
    public boolean think(long id,long now) {
        return band==Band.FULL || band==Band.LOCAL && (now<busyUntil || ((now/10+id)&1)==0);
    }
    public void fighting(long now) {busyUntil=now+40;}
}
