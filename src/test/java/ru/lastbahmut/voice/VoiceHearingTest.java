package ru.lastbahmut.voice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoiceHearingTest {
    private final VoiceHearing hearing = new VoiceHearing();

    @Test void playsOneAttenuatedCopyWithoutChangingOrStackingFrames() {
        short[] input = {-32768, -1200, 0, 1200, 32767};
        assertSame(input, hearing.attenuate(input, 0));
        hearing.sample(.5f, 1);
        short[] output = hearing.attenuate(input, 2);
        assertArrayEquals(new short[]{-16384, -600, 0, 600, 16384}, output);
        assertArrayEquals(new short[]{-32768, -1200, 0, 1200, 32767}, input);
        assertArrayEquals(output, hearing.attenuate(input, 3));
        hearing.sample(.75f, 4);
        assertEquals(900, hearing.attenuate(input, 5)[3]);
        hearing.sample(1f, 6);
        assertSame(input, hearing.attenuate(input, 7));
    }

    @Test void lostFrameUpdatesExpireEvenAcrossMonotonicClockWrap() {
        short[] input = {1000};
        long start = Long.MAX_VALUE - 10;
        hearing.sample(.2f, start);
        assertEquals(200, hearing.attenuate(input, start + 50_000_000L)[0]);
        assertSame(input, hearing.attenuate(input, start + 300_000_000L));
    }

    @Test void neverAmplifiesOrReplacesSilence() {
        short[] input = {1000}, empty = {};
        hearing.sample(.2f, 0);
        assertSame(empty, hearing.attenuate(empty, 1));
        assertNull(hearing.attenuate(null, 1));
        for (float invalid : new float[]{0f, -1f, Float.NaN, 2f, Float.POSITIVE_INFINITY}) {
            hearing.sample(invalid, 2);
            assertSame(input, hearing.attenuate(input, 3));
        }
    }
}
