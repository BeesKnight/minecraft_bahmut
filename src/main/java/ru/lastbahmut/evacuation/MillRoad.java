package ru.lastbahmut.evacuation;

import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;

/** Road progress is measured in ticks to avoid rounding errors at junctions. */
final class MillRoad {
    private static final BattleMap MAP = BattleMap.load("mill");
    static final int EAST = MAP.point("yard").x();
    private static final int WEST = MAP.point("westA").x();
    static final int YARD = MAP.point("yard").z();
    private static final int WARD = MAP.point("ward").z();
    private static final int BRIDGE_START = MAP.point("bridge").z() - MAP.bridgeRadius();
    private static final int BRIDGE_END = MAP.point("bridge").z() + MAP.bridgeRadius() + 1;
    static final int DIRECT = travel(WARD - YARD);
    private static final int TURN = travel(EAST - WEST);
    static final int DETOUR = DIRECT + TURN * 2;

    private int progress;
    private boolean detour;
    private boolean returning;
    private boolean stranded;

    private static int travel(int blocks) {
        return Transport.WAGON.ticksFor(blocks, Transport.Surface.DIRT, 20);
    }

    MillRoad(boolean detour) { this.detour = detour; }

    /** Loss of the physical span also affects vehicles which already passed entry control. */
    void breakBridge() {
        if (detour || returning || progress >= travel(BRIDGE_END - YARD)) return;
        if (progress >= travel(BRIDGE_START - YARD)) stranded = true;
        else if (progress == 0) detour = true;
        else returning = true;
    }

    void repairBridge() { stranded = false; }

    boolean advance() {
        if (stranded) return false;
        if (returning) {
            if (--progress == 0) {
                returning = false;
                detour = true;
            }
            return false;
        }
        return ++progress == (detour ? DETOUR : DIRECT);
    }

    int remaining() {
        if (stranded) return -1;
        if (returning) return progress + DETOUR;
        return (detour ? DETOUR : DIRECT) - progress;
    }

    boolean detour() { return detour || returning; }
    boolean stranded() { return stranded; }
    boolean returning() { return returning; }

    double x() {
        if (!detour) return EAST;
        if (progress < TURN) return EAST - offset(progress);
        return WEST + offset(Math.max(0, progress - TURN - DIRECT));
    }

    double z() {
        int south = detour ? Math.clamp(progress - TURN, 0, DIRECT) : progress;
        return YARD + offset(south);
    }

    private static double offset(int steps) { return (double) steps * (WARD - YARD) / DIRECT; }
}
