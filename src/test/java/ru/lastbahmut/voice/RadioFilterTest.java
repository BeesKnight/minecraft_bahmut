package ru.lastbahmut.voice;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RadioFilterTest {
    private static final long FRAME = 20_000_000L;
    private static short[] tone(int hz, int amplitude) {
        short[] frame = new short[960];
        for (int i = 0; i < frame.length; i++)
            frame[i] = (short) Math.round(amplitude * Math.sin(2 * Math.PI * hz * i / 48_000));
        return frame;
    }

    private static double energy(short[] values) {
        double power = 0;
        for (short value : values) power += (double)value * value;
        return power;
    }

    private static double gain(int hz) {
        var filter = new RadioFilter();
        short[] input = tone(hz, 2000);
        filter.apply(input); // settle on an integral number of periods
        return Math.sqrt(energy(filter.apply(input)) / energy(input));
    }

    @Test void speechBandSurvivesWhileRumbleAndHissAreRejected() {
        assertTrue(gain(50) < .04);
        assertTrue(gain(12_000) < .06);
        assertEquals(.707, gain(300), .02);
        assertEquals(.707, gain(3300), .02);
        assertEquals(1, gain(1000), .02);
        var filter = new RadioFilter();
        short[] offset = new short[960];
        Arrays.fill(offset, Short.MAX_VALUE);
        filter.apply(offset);
        assertArrayEquals(new short[960], filter.apply(offset));
    }

    @Test void loudInputHasHeadroomAndNeverWrapsEvenOnTransitions() {
        var filter = new RadioFilter();
        short[] input = new short[960];
        for (int i = 0; i < input.length; i++) input[i] = i % 48 < 24 ? Short.MAX_VALUE : Short.MIN_VALUE;
        short[] before = input.clone();
        short[] output = filter.apply(input);
        assertArrayEquals(before, input);
        for (short value : output) assertTrue(Math.abs((int)value) <= 28_000);
        assertTrue(output[12] > 15_000);
        assertTrue(output[36] < -15_000);
    }

    private static RadioFrames confirmed() {
        var gate = new RadioFrames();
        gate.press();
        gate.acknowledge(20 * FRAME);
        return gate;
    }

    private static short[] transmit(RadioFrames gate, short[] frame, long now) {
        return gate.process(frame, now, true, false, false, false);
    }

    @Test void localAudioIsUntouchedAndOnlyConfirmedRadioUsesTheFilter() {
        var gate = new RadioFrames();
        short[] frame = tone(1000, 9000);
        assertSame(frame, transmit(gate, frame, 0));
        assertSame(frame, gate.process(frame, 0, false, false, true, true));
        gate.press();
        assertNull(transmit(gate, frame, 1));
        gate.acknowledge(20 * FRAME);
        assertArrayEquals(new RadioFilter().apply(frame), transmit(gate, frame, FRAME));
        assertArrayEquals(tone(1000, 9000), frame);
        assertNull(gate.process(frame, 2 * FRAME, false, false, false, false));
        assertNull(gate.process(frame, 3 * FRAME, true, true, false, false));
        assertNull(gate.process(frame, 4 * FRAME, true, false, true, false));
        assertNull(gate.process(frame, 5 * FRAME, true, false, false, true));
        assertNull(transmit(gate, frame, 20 * FRAME));
        gate.release(true, 21 * FRAME);
        gate.released();
        assertNull(transmit(gate, frame, 22 * FRAME));
        gate.observeInput(true, false);
        assertSame(frame, transmit(gate, frame, 23 * FRAME));
    }

    @Test void packetsOfOnePhraseAreContinuousEvenAcrossControlHeartbeats() {
        var gate = confirmed();
        short[] frame = tone(700, 5000);
        var reference = new RadioFilter();
        assertArrayEquals(reference.apply(frame), transmit(gate, frame, FRAME));
        gate.press();
        gate.acknowledge(21 * FRAME);
        assertArrayEquals(reference.apply(frame), transmit(gate, frame, 2 * FRAME));
    }

    @Test void losingFocusBlocksTheMicrophoneBeforeTheReleasePacketIsSent() {
        var gate = confirmed();
        short[] frame = tone(1000, 9000);
        gate.observeInput(false, true);
        assertNull(transmit(gate, frame, FRAME));
        gate.release(true, 2 * FRAME);
        gate.released();
        gate.observeInput(false, false);
        assertNull(transmit(gate, frame, 3 * FRAME));
        gate.observeInput(true, false);
        assertSame(frame, transmit(gate, frame, 4 * FRAME));
    }

    @Test void noMemoryAcrossSilenceInterruptionOrReconnect() {
        short[] impulse = new short[960];
        impulse[959] = Short.MAX_VALUE;
        short[] silence = new short[960];
        var gate = confirmed();
        transmit(gate, impulse, FRAME);
        assertTrue(energy(transmit(gate, silence, 2 * FRAME)) > 0);
        transmit(gate, impulse, 3 * FRAME);
        gate.observeInput(true, false);
        assertArrayEquals(silence, transmit(gate, silence, 4 * FRAME));
        transmit(gate, impulse, 5 * FRAME);
        assertArrayEquals(silence, transmit(gate, silence, 12 * FRAME));
        transmit(gate, impulse, 13 * FRAME);
        assertNull(gate.process(impulse, 14 * FRAME, true, false, false, true));
        assertArrayEquals(silence, transmit(gate, silence, 15 * FRAME));
        transmit(gate, impulse, 16 * FRAME);
        gate.reset(false);
        gate.press();
        assertNull(transmit(gate, impulse, 17 * FRAME));
        gate.acknowledge(30 * FRAME);
        assertArrayEquals(silence, transmit(gate, silence, 18 * FRAME));
        transmit(gate, impulse, 19 * FRAME);
        gate.release(false, 20 * FRAME);
        gate.press();
        gate.acknowledge(31 * FRAME);
        assertArrayEquals(silence, transmit(gate, silence, 21 * FRAME));
        assertArrayEquals(new short[0], transmit(gate, new short[0], 22 * FRAME));
    }
}
