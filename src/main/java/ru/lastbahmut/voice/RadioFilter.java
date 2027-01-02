package ru.lastbahmut.voice;

/** Simple Voice Chat's mono 48 kHz PCM before Opus encoding. State belongs to one utterance. */
final class RadioFilter {
    private static final double PEAK = 28_000;
    private final Section bassCut = new Section(300, true);
    private final Section trebleCut = new Section(3300, false);

    void reset() {
        bassCut.reset();
        trebleCut.reset();
    }

    short[] apply(short[] input) {
        short[] output = new short[input.length];
        for (int i = 0; i < input.length; i++) {
            double sample = trebleCut.apply(bassCut.apply(input[i]));
            // Soft knee keeps low-level speech linear and bounds overshoot before conversion.
            double ratio = sample / PEAK;
            output[i] = (short) Math.round(sample / Math.sqrt(1 + ratio * ratio));
        }
        return output;
    }

    /** Second-order Butterworth, transposed direct form II. No frame or microphone reference. */
    private static final class Section {
        private final double b0, b1, a1, a2;
        private double z1, z2;

        Section(double cutoff, boolean highPass) {
            double omega = 2 * Math.PI * cutoff / 48_000;
            double cosine = Math.cos(omega);
            double alpha = Math.sin(omega) / Math.sqrt(2);
            double scale = 1 / (1 + alpha);
            b0 = (highPass ? 1 + cosine : 1 - cosine) * scale / 2;
            b1 = (highPass ? -2 : 2) * b0;
            a1 = -2 * cosine * scale;
            a2 = (1 - alpha) * scale;
        }

        double apply(double input) {
            double output = b0 * input + z1;
            z1 = b1 * input - a1 * output + z2;
            z2 = b0 * input - a2 * output;
            return output;
        }

        void reset() { z1 = z2 = 0; }
    }
}
