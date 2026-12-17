package me.ailinux.workspace;

import java.util.concurrent.atomic.AtomicLong;

/** Main thread only. No transcript retained here. */
final class NovaSession {
    enum Phase { READY, LOADING, LISTENING, PROCESSING, PREVIEW, ERROR, STOPPED }
    private static final AtomicLong sequence = new AtomicLong();
    Phase phase = Phase.READY;
    long id;

    boolean start(boolean local, boolean isolated) {
        if (!local || !isolated || phase != Phase.READY) return false;
        id = sequence.incrementAndGet();
        phase = Phase.LOADING;
        return true;
    }

    boolean listening(long token) {
        if (token != id || phase != Phase.LOADING) return false;
        phase = Phase.LISTENING;
        return true;
    }

    boolean finish() {
        if (phase != Phase.LISTENING) return false;
        phase = Phase.PROCESSING;
        return true;
    }

    boolean result(long token) {
        if (token != id || phase != Phase.PROCESSING) return false;
        phase = Phase.PREVIEW;
        return true;
    }

    boolean fail(long token) {
        if (token != id || id == 0 || phase == Phase.PREVIEW) return false;
        id = 0;
        phase = Phase.ERROR;
        return true;
    }

    void reset() {
        if (phase == Phase.STOPPED || phase == Phase.ERROR) cancel(false);
    }

    void cancel(boolean emergency) {
        id = 0;
        phase = emergency ? Phase.STOPPED : Phase.READY;
    }

    static boolean isolated(boolean online, boolean executor, boolean control, boolean hidOrLaunch,
                            boolean vision, boolean clipboard) {
        return !(online || executor || control || hidOrLaunch || vision || clipboard);
    }
}
