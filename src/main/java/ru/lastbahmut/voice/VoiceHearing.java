package ru.lastbahmut.voice;

import java.util.concurrent.TimeUnit;

/** Bridges the Minecraft listener and the independent voice playback threads. */
public final class VoiceHearing {
    static final VoiceHearing LISTENER = new VoiceHearing();
    private static final long TIMEOUT = TimeUnit.MILLISECONDS.toNanos(300);
    private record Sample(float gain, long time) {}
    private volatile Sample latest;

    VoiceHearing() {}

    public static void publish(float gain) {
        LISTENER.sample(gain, System.nanoTime());
    }

    void sample(float gain, long now) {
        latest = gain > 0 && gain < 1 ? new Sample(gain, now) : null;
    }

    short[] attenuate(short[] input, long now) {
        Sample value = latest;
        // A stalled render loop must never leave the separate voice device suppressed.
        if (value == null || now - value.time >= TIMEOUT || input == null || input.length == 0) return input;
        short[] output = new short[input.length];
        for (int i = 0; i < input.length; i++) output[i] = (short) Math.round(input[i] * value.gain);
        return output;
    }
}
