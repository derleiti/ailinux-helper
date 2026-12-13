package me.ailinux.workspace;

/** Identity fence for scheduled callbacks; caller holds ProtocolClient monitor. */
final class RetryGeneration {
    private long generation;
    long replace() { return ++generation; }
    void invalidate() { generation++; }
    boolean isCurrent(long expected) { return expected == generation; }
}
