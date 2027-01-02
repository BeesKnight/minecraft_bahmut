package ru.lastbahmut.client.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HearingEnvelopeTest {
    private final HearingEnvelope hearing = new HearingEnvelope();

    @Test void transientPassesThenDuckAndSmoothRecovery() {
        hearing.hit(0, 1);
        assertEquals(1f, hearing.gain(0));
        assertEquals(.6f, hearing.gain(40), 1e-6f);
        assertEquals(.2f, hearing.gain(80), 1e-6f);
        float previous = hearing.gain(280);
        assertEquals(.2f, previous, 1e-6f);
        for (int t = 281; t <= 1880; t++) {
            float sample = hearing.gain(t);
            assertTrue(sample >= previous && sample - previous < .001f);
            previous = sample;
        }
        assertEquals(1f, previous);
        assertFalse(hearing.active());
    }

    @Test void burstNeverMultipliesOrDelaysAnEqualPeak() {
        for (int t = 0; t < 80; t++) hearing.hit(t, 1);
        assertEquals(.2f, hearing.gain(80), 1e-6f);
        for (int t = 80; t <= 4000; t += 20) {
            float before = hearing.gain(t);
            hearing.hit(t, 1);
            assertEquals(before, hearing.gain(t), 1e-6f);
            assertTrue(before >= .19999f);
        }
        assertEquals(1f, hearing.gain(6000));
        assertFalse(hearing.active());
    }

    @Test void ignoresWeakerImpactAndRestartsStrongerOneContinuously() {
        hearing.hit(0, .5f);
        hearing.hit(100, .25f);
        assertEquals(.6f, hearing.gain(200), 1e-6f);
        assertEquals(.8f, hearing.gain(1080), 1e-6f);
        hearing.hit(1080, 1);
        assertEquals(.8f, hearing.gain(1080), 1e-6f);
        assertEquals(.2f, hearing.gain(1160), 1e-6f);
    }

    @Test void invalidPacketsAndWorldChangeLeaveNoResidualGain() {
        for (float value : new float[]{0, -1, Float.NaN, Float.POSITIVE_INFINITY}) {
            hearing.hit(1, value);
            assertFalse(hearing.active());
        }
        hearing.hit(1, 25f);
        assertEquals(.2f, hearing.gain(100), 1e-6f);
        hearing.clear();
        assertFalse(hearing.active());
        assertEquals(1f, hearing.gain(101));
        hearing.hit(102, .5f);
        assertEquals(1f, hearing.gain(102));
        assertEquals(.6f, hearing.gain(182), 1e-6f);
        assertEquals(1f, hearing.gain(Long.MAX_VALUE));
    }
}
