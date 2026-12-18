package me.ailinux.workspace;

/** Invalidate targets only for the observed active window. Raw event counters
 * remain separate diagnostics; notification/status/other-window updates are
 * not evidence that a control in the active app has changed. */
final class ActiveSceneRevision {
    private long revision;
    private int window = -1;
    private String pkg = "";

    ActiveSceneRevision(long initialRevision) { revision = initialRevision; }

    synchronized long observe(int windowId, String packageName) {
        String name = packageName == null ? "" : packageName;
        if (window != windowId || !pkg.equals(name)) {
            window = windowId;
            pkg = name;
            revision++;
        }
        return revision;
    }

    synchronized void mutation(int windowId, String packageName) {
        if (window < 0 || windowId != window) return;
        // A missing event package does not prove that the event is unrelated.
        if (packageName != null && !packageName.isEmpty() && !pkg.equals(packageName)) return;
        revision++;
    }

    synchronized void reset() {
        window = -1;
        pkg = "";
        revision++;
    }

    synchronized long current() { return revision; }
}
