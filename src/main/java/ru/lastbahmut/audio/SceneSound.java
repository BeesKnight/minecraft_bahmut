package ru.lastbahmut.audio;

/** A single spatial cue, played once at the source sent by the server. */
public record SceneSound(Beat beat, double x, double y, double z, int radius) {
    public enum Beat { HARNESS, AMBULANCE, HORSE, GATE, BRAKE, CARGO }

    public SceneSound {
        if (beat == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || radius < 1 || radius > 64) throw new IllegalArgumentException("Invalid scene sound");
    }
}
