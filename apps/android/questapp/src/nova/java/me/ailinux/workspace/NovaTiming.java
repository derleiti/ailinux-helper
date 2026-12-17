package me.ailinux.workspace;

/** Last energetic frame is only a proxy. No waveform or transcript is retained. */
final class NovaTiming {
    private long lastVoice = -1;

    void sample(short[] samples, int length, long readMs) {
        long energy = 0;
        for (int i = 0; i < length; ++i) energy += samples[i] * samples[i];
        if (length > 0 && energy > 500L * 500 * length) lastVoice = readMs;
    }

    long lastVoice() { return lastVoice; }
}
