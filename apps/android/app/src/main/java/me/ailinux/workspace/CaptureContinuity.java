package me.ailinux.workspace;

/** Projection lifetime is independent of frame age and transport traffic. */
final class CaptureContinuity {
    private long started = -1;
    private long lastDelivery = -1;
    private boolean paused;
    private String endReason = "";

    void start(long now) {
        started = now;
        lastDelivery = -1;
        paused = false;
        endReason = "";
    }
    boolean running() { return started >= 0; }
    boolean paused() { return running() && paused; }
    boolean pause() {
        if (!running() || paused) return false;
        paused = true;
        return true;
    }
    boolean resume() {
        if (!running() || !paused) return false;
        paused = false;
        return true;
    }
    void frameReceived(long now) {
        if (running() && !paused) lastDelivery = now;
    }
    void stop(String reason) {
        started = -1;
        lastDelivery = -1;
        paused = false;
        endReason = reason;
    }
    String state() { return !running() ? "stopped" : paused ? "system_paused" : "authorized"; }
    String endReason() { return endReason; }
    long elapsedMs(long now) { return !running() ? 0 : Math.max(0, now - started); }
    long deliveryAgeMs(long now) { return lastDelivery < 0 ? -1 : Math.max(0, now - lastDelivery); }
}
