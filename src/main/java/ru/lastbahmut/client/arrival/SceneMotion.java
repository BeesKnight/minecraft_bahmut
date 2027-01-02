package ru.lastbahmut.client.arrival;

import ru.lastbahmut.arrival.ArrivalFrame;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;

/** Blend between received samples. A late packet never runs the film ahead of the server. */
final class SceneMotion {
    private ArrivalFrame frame;
    private double from;
    private long received;
    private int duration;

    ArrivalFrame frame() { return frame; }

    void reset() { frame = null; }

    boolean accept(ArrivalFrame next, long now) {
        if (frame != null && next.departure() < frame.departure()) return false;
        if (frame != null && frame.departure() == next.departure()) {
            if (next.version() < frame.version() || next.tick() < frame.tick()
                    || !frame.active() && next.active()) return false;
            if (frame.equals(next)) return false;
            from = tick(now);
            duration = (int)Math.round(50 * (next.tick() - from));
            if (duration > 300 || next.stalled() || frame.stalled()) duration = 0;
        } else {
            duration = 0;
        }
        frame = next;
        received = now;
        return true;
    }

    boolean active() { return frame != null && frame.active(); }
    boolean moving() { return active() && frame.aboard() && !frame.stalled(); }

    double tick(long now) {
        if (duration == 0 || now - received >= duration) return frame.tick();
        return from + (frame.tick() - from) * Math.max(0, now - received) / duration;
    }

    private static double ease(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    static double curtain(double tick) { return ease(tick / 12) * ease((40 - tick) / 17); }

    static double title(double tick) { return ease((tick - 48) / 22) * ease((182 - tick) / 28); }

    /** Only the camera's roll changes. The view direction and crosshair stay untouched. */
    float roll(long now, boolean reduced) {
        if (!moving() || reduced || !frame.winter()) return 0;
        double t = tick(now);
        // Keep the cadence tied to the same acceleration, recoil and braking as the wagon.
        double progress = ConvoyRoute.progress(t);
        double speed = progress - ConvoyRoute.progress(t - 1);
        double axle = .23 * Math.sin(progress * .22) + .09 * Math.sin(progress * .49 + .7);
        double jolt = Math.max(0, t - Convoy.BLAST - 2);
        double shock = 1.65 * Math.exp(-jolt / 10) * Math.sin(jolt * .65);
        // If packets stop, a passenger must not remain tilted at the peak of an impact.
        double settle = 1 - ease((now - received - duration) / 240.);
        return settle == 0 ? 0f : (float)((axle * speed + shock) * settle);
    }
}
