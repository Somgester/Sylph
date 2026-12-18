package dev.somgester.sylph;

/** Detects a short utterance in 16-bit little-endian mono PCM. */
final class StartupSpeechEnd {

    private static final int SAMPLES_PER_WINDOW = LocalSpeechToText.SAMPLE_RATE / 50;

    private static final int MIN_RMS = 300;

    private static final int START_WINDOWS = 4;

    private static final int END_WINDOWS = 60;

    private long energy;

    private int samples;

    private int voicedWindows;

    private int quietWindows;

    private boolean heardSpeech;

    void accept(byte[] pcm, int length) {
        for (int index = 0; index + 1 < length; index += 2) {
            int sample = (short) ((pcm[index] & 0xff) | (pcm[index + 1] << 8));
            energy += (long) sample * sample;
            if (++samples == SAMPLES_PER_WINDOW) {
                finishWindow();
                energy = 0;
                samples = 0;
            }
        }
    }

    private void finishWindow() {
        if (energy >= (long) MIN_RMS * MIN_RMS * SAMPLES_PER_WINDOW) {
            quietWindows = 0;
            heardSpeech |= ++voicedWindows >= START_WINDOWS;
        } else {
            voicedWindows = 0;
            quietWindows++;
        }
    }

    boolean heardSpeech() {
        return heardSpeech;
    }

    boolean finished() {
        return heardSpeech && quietWindows >= END_WINDOWS;
    }
}
