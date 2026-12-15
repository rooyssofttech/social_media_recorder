package com.example.screenrecorder.recorder;

/**
 * Generates a warm, copyright-free ambient studio background music loop in 16-bit PCM.
 * Used as the default background audio for cropped videos (when no external audio is selected)
 * and as subtle background ambience in Text-to-Video exports.
 */
public final class DefaultAudioGenerator {

    // Soft ambient chord progression (Cmaj7 -> Am7 -> Fmaj7 -> G6)
    private static final double[][] CHORDS = {
            {261.63, 329.63, 392.00}, // C major
            {220.00, 261.63, 329.63}, // A minor
            {174.61, 220.00, 261.63}, // F major
            {196.00, 246.94, 293.66}  // G major
    };

    private DefaultAudioGenerator() {
    }

    /**
     * Generates stereo/mono 16-bit PCM samples for the requested frame count.
     */
    public static short[] generateAmbientLoop(int totalFrames, int sampleRate, int channels, float volume) {
        short[] out = new short[totalFrames * channels];
        if (totalFrames <= 0 || sampleRate <= 0 || channels <= 0 || volume <= 0f) {
            return out;
        }
        double chordDurationSec = 2.5;
        double loopDurationSec = chordDurationSec * CHORDS.length;
        int fadeFrames = Math.min(totalFrames / 4, (sampleRate * 40) / 1000);

        for (int f = 0; f < totalFrames; f++) {
            double sec = ((double) f / sampleRate) % loopDurationSec;
            int chordIdx = Math.min(CHORDS.length - 1, (int) (sec / chordDurationSec));
            double chordLocalSec = sec - (chordIdx * chordDurationSec);

            // Smooth crossfade envelope per chord
            double chordEnv = 1.0;
            if (chordLocalSec < 0.25) {
                chordEnv = chordLocalSec / 0.25;
            } else if (chordLocalSec > chordDurationSec - 0.25) {
                chordEnv = (chordDurationSec - chordLocalSec) / 0.25;
            }

            double[] notes = CHORDS[chordIdx];
            double sampleVal = 0.0;
            for (int n = 0; n < notes.length; n++) {
                double freq = notes[n];
                // Warm fundamental + gentle octave-down bass on root note
                sampleVal += Math.sin(2.0 * Math.PI * freq * sec) * (n == 0 ? 0.42 : 0.24);
                if (n == 0) {
                    sampleVal += Math.sin(2.0 * Math.PI * (freq * 0.5) * sec) * 0.35;
                }
            }

            // Gentle rhythmic pulse (~80 BPM)
            double pulse = 0.78 + 0.22 * Math.sin(2.0 * Math.PI * (sec / 0.75));
            double masterEnv = 1.0;
            if (fadeFrames > 0) {
                if (f < fadeFrames) {
                    masterEnv = (double) f / fadeFrames;
                } else if (f >= totalFrames - fadeFrames) {
                    masterEnv = (double) (totalFrames - 1 - f) / fadeFrames;
                }
            }

            int pcm = (int) Math.round(sampleVal * chordEnv * pulse * masterEnv * 4200.0 * volume);
            short clamped = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, pcm));
            for (int c = 0; c < channels; c++) {
                out[f * channels + c] = clamped;
            }
        }
        return out;
    }
}
