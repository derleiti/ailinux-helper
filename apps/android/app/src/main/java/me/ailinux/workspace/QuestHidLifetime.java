package me.ailinux.workspace;

import java.util.function.LongSupplier;

/** Connection-scoped consent and monotonic liveness, independent of session age. */
final class QuestHidLifetime {
    static final long HEARTBEAT_MS = 5000L;
    static final long SERVER_SILENCE_MS = 20000L;

    private QuestHidLifetime() { }

    static boolean fresh(long now, long last, long limit) {
        return last >= 0 && now >= last && now - last < limit;
    }

    /** A fresh share acknowledgement may restore eligibility, never old consent. */
    static boolean needsTransportReack(boolean attached, boolean vision, boolean detaching,
                                       long now, long lastInbound) {
        return attached && vision && !detaching && lastInbound > 0
                && !fresh(now, lastInbound, SERVER_SILENCE_MS);
    }

    /** The service cannot renew a heartbeat which has already expired. */
    static final class Heartbeat {
        private final LongSupplier clock;
        private long last = -1;
        private boolean ended;
        Heartbeat(LongSupplier clock) { this.clock = clock; }
        synchronized void start() {
            long now = clock.getAsLong();
            if (ended || last >= 0 || now < 0)
                throw new IllegalStateException("HID heartbeat already started or stopped");
            last = now;
        }
        private boolean check(long now) {
            if (ended || !fresh(now, last, HEARTBEAT_MS)) {
                ended = true;
                return false;
            }
            return true;
        }
        synchronized boolean alive() { return check(clock.getAsLong()); }
        synchronized boolean renew() {
            long now = clock.getAsLong();
            if (!check(now)) return false;
            last = now;
            return true;
        }
        synchronized void stop() { ended = true; }
    }

    /** Local consent is tied to one acknowledged and live AI transport. */
    static final class Connection {
        private final LongSupplier clock;
        private boolean ready;
        private long epoch;
        private long lastInbound = -1;
        Connection(LongSupplier clock) { this.clock = clock; }
        synchronized void setReady(boolean value) {
            ready(); // Expire the previous generation before accepting a new ack.
            if (ready != value) {
                epoch++;
                ready = value;
            }
            lastInbound = value ? clock.getAsLong() : -1;
        }
        synchronized boolean ready() {
            if (ready && !fresh(clock.getAsLong(), lastInbound, SERVER_SILENCE_MS)) {
                epoch++;
                ready = false;
                lastInbound = -1;
            }
            return ready;
        }
        synchronized void noteInbound() {
            // Ordinary heartbeat or tool traffic cannot revive expired consent.
            if (ready()) lastInbound = clock.getAsLong();
        }
        synchronized long snapshot() { return ready() ? epoch : -1; }
        synchronized boolean matches(long expected) {
            return ready() && expected >= 0 && expected == epoch;
        }
        synchronized void invalidateConsent() { epoch++; }
    }

    static boolean eligible(boolean connected, boolean executor, boolean vision,
                            boolean authorized, boolean interactive, boolean unlocked) {
        return connected && executor && vision && authorized && interactive && unlocked;
    }
}
