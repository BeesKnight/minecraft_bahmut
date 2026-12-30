package ru.lastbahmut.strategy;

/** Two consecutive high observations are required unless the last exit is closing. */
public final class Retreat {
    public enum Decision { HOLD, ASSIST, RETREAT, SHELTER }
    private int high;
    private int last;

    public int score() { return last; }
    public Decision assess(int fit, int initial, double own, double enemy, boolean ammoOrCover,
                           boolean routeThreat, boolean noContact, boolean reinforcement,
                           boolean exitClosing, boolean hasExit) {
        if (initial < 1 || fit < 0 || fit > initial || own < 0 || enemy < 0)
            throw new IllegalArgumentException("Некорректная оценка сил");
        last = (fit * 5 <= initial * 2 ? 30 : 0)
             + (enemy > 0 && enemy >= own * 1.5 ? 25 : 0)
             + (ammoOrCover ? 20 : 0)
             + (routeThreat ? 15 : 0)
             + (noContact ? 10 : 0)
             - (reinforcement ? 20 : 0);
        high = last >= 60 ? Math.min(2, high + 1) : 0;
        if (exitClosing || high == 2) return hasExit ? Decision.RETREAT : Decision.SHELTER;
        return last >= 35 ? Decision.ASSIST : Decision.HOLD;
    }
}
