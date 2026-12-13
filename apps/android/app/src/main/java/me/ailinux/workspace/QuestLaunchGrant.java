package me.ailinux.workspace;

/** Process-local grant generation: old work cannot survive a revoke/regrant. */
final class QuestLaunchGrant {
    private long generation;
    private boolean granted;

    synchronized void set(boolean value) {
        if (granted != value) {
            generation++;
            granted = value;
        }
    }

    synchronized void revoke() {
        generation++;
        granted = false;
    }

    /**
     * A local Generate Share ID action deliberately carries the selected grant
     * to a new pairing. The old generation is invalidated before the old
     * transport is closed; the selection is restored only after successful
     * synchronous teardown. Explicit disconnect still uses revoke().
     */
    synchronized void rotatePairing(Runnable closeOldPairing) {
        boolean selected = granted;
        revoke();
        closeOldPairing.run();
        set(selected);
    }

    synchronized boolean isGranted() { return granted; }

    synchronized long snapshot() {
        if (!granted) throw new IllegalStateException("Quest app launch is not shared");
        return generation;
    }

    synchronized long snapshotIfGranted() { return granted ? generation : -1L; }

    synchronized boolean matches(long expected) {
        return granted && generation == expected;
    }
}
