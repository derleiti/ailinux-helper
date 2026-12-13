package me.ailinux.workspace;

/**
 * Ticket creation is an explicit user action, not an outcome of refreshing
 * settings or reconnecting. Fence asynchronous responses from older attempts.
 */
final class SharePairingLifecycle {
    enum Update { DEFER, REFRESH_EXISTING, RESUME_EXISTING }
    private long epoch;
    private boolean newIdRequested;

    synchronized void requestNewId() {
        epoch++;
        newIdRequested = true;
    }

    synchronized boolean creationRequested() { return newIdRequested; }

    /** Do not offer a Join ID until the server has registered its executor. */
    static String visibleCode(String pair, String resume) {
        return pair != null && !pair.isEmpty() && resume != null && !resume.isEmpty()
                ? pair : "";
    }

    /** A successful reply must make the durable lease usable, not just set ok=true. */
    static boolean canAcknowledge(boolean ok, boolean waiting, String pendingId,
                                  String incomingResume, String savedResume) {
        if (!ok) return false;
        boolean hasResume = nonempty(incomingResume) || nonempty(savedResume);
        return hasResume && (!waiting || nonempty(pendingId));
    }

    private static boolean nonempty(String value) {
        return value != null && !value.trim().isEmpty();
    }

    synchronized long beginAttempt() { return ++epoch; }
    synchronized boolean isCurrent(long attempt) { return attempt == epoch; }
    synchronized void invalidateAttempt() { epoch++; }

    synchronized void stop() {
        epoch++;
        newIdRequested = false;
    }

    synchronized boolean mayCreate(long attempt) {
        return attempt == epoch && newIdRequested;
    }

    synchronized boolean acceptNewId(long attempt) {
        if (!mayCreate(attempt)) return false;
        newIdRequested = false;
        return true;
    }

    static Update update(boolean connected, boolean acknowledged,
                         boolean resumed, boolean hasResumeCredential) {
        if (!connected || !acknowledged) return Update.DEFER;
        if (resumed) return Update.REFRESH_EXISTING;
        return hasResumeCredential ? Update.RESUME_EXISTING : Update.DEFER;
    }

    static boolean retryTransportTicket(boolean beforeHandshake, int failures) {
        return beforeHandshake && failures < 4;
    }

    static boolean shouldResumeAfterAck(boolean resumed, boolean waiting,
                                        boolean dirty, boolean hasResumeCredential) {
        return !resumed && hasResumeCredential && (!waiting || dirty);
    }
}
