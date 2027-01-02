package ru.lastbahmut.client.audio;

/** One bounded envelope for the listener, sampled in monotonic milliseconds. */
final class HearingEnvelope {
    // Let the first transient of the shell through, then duck and gradually recover.
    private static final int ATTACK = 80, HOLD = 200, RECOVERY = 1600;
    private static final float MAX_REDUCTION = .8f;
    private long start;
    private float from, peak;

    boolean active() { return peak > 0; }

    void clear() {
        peak = from = 0;
    }

    void hit(long now, float strength) {
        if (!Float.isFinite(strength) || strength <= 0) return;
        float next = Math.min(1f, strength);
        // Bursts of equal or weaker hits must not keep restarting the attack.
        if (active() && now - start < ATTACK && next <= peak) return;
        float current = intensity(now);
        if (next <= current) return;
        from = current;
        peak = next;
        start = now;
    }

    float gain(long now) {
        return 1f - MAX_REDUCTION * intensity(now);
    }

    private float intensity(long now) {
        if (!active()) return 0;
        long age = Math.max(0, now - start);
        if (age < ATTACK) return from + (peak - from) * smooth(age / (float) ATTACK);
        long decay = age - ATTACK - HOLD;
        if (decay <= 0) return peak;
        if (decay < RECOVERY) return peak * (1f - smooth(decay / (float) RECOVERY));
        clear();
        return 0;
    }

    private static float smooth(float t) { return t * t * (3f - 2f * t); }
}
