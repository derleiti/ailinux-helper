package me.ailinux.workspace;

/** Frame scheduling and publication state; guarded by the owning ScreenCapture lock. */
final class LiveVisionFrameState {
    private long generation;
    private long frameId;
    private long sceneId;
    private long lastSceneChangeFrameId;
    private long lastEncodedMs;
    private long errorCount;
    private String lastError;
    private boolean forceNextFrame = true;

    long generation() { return generation; }
    boolean isCurrent(long candidate) { return generation == candidate; }
    long frameId() { return frameId; }
    long sceneId() { return sceneId; }
    long errorCount() { return errorCount; }
    String lastError() { return lastError; }

    void requestFrame() { forceNextFrame = true; }

    boolean begin(boolean active, long now, long interval) {
        if (!active && !forceNextFrame) return false;
        if (!forceNextFrame && lastEncodedMs > 0 && now - lastEncodedMs < interval) return false;
        // Consume only this request. A concurrent new request survives publication.
        forceNextFrame = false;
        return true;
    }

    boolean publish(long candidate, long now, boolean changed) {
        if (!isCurrent(candidate)) return false;
        lastEncodedMs = now;
        frameId++;
        if (changed) {
            sceneId++;
            lastSceneChangeFrameId = frameId;
        }
        return true;
    }

    boolean changedSince(long afterFrameId) {
        return frameId > 0 && (afterFrameId < 0
                ? lastSceneChangeFrameId == frameId
                : lastSceneChangeFrameId > afterFrameId);
    }

    void recordError(Exception error) {
        errorCount++;
        // Do not expose exception messages that could include private device data.
        lastError = error.getClass().getSimpleName();
        requestFrame();
    }

    void invalidate(boolean requestFrame) {
        generation++;
        forceNextFrame = requestFrame;
    }

    void reset() {
        invalidate(true);
        frameId = sceneId = lastSceneChangeFrameId = lastEncodedMs = errorCount = 0L;
        lastError = null;
    }

    static boolean isStale(long timestampMs, long nowMs) {
        return timestampMs == 0L || nowMs - timestampMs > 1000L;
    }
}
