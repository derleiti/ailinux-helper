package me.ailinux.workspace;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class QuestHidLifetimeTest {
    @Test public void healthySessionHasNoTenMinuteOrDayLimit() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Heartbeat heartbeat = new QuestHidLifetime.Heartbeat(clock::get);
        QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(clock::get);
        heartbeat.start();
        connection.setReady(true);
        long consent=connection.snapshot();
        for (long now=2000L; now<=24*60*60*1000L; now+=1000L) {
            clock.set(now);
            assertTrue(heartbeat.alive());
            assertTrue(heartbeat.renew());
            connection.noteInbound();
            assertTrue(connection.matches(consent));
        }
    }

    @Test public void missingHeartbeatCannotBeRevived() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Heartbeat heartbeat = new QuestHidLifetime.Heartbeat(clock::get);
        heartbeat.start();
        clock.set(5999L);
        assertTrue(heartbeat.renew());
        clock.set(10999L);
        assertFalse(heartbeat.alive());
        clock.set(11000L);
        assertFalse(heartbeat.renew());
    }

    @Test public void explicitStopCannotBeRevived() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Heartbeat heartbeat = new QuestHidLifetime.Heartbeat(clock::get);
        heartbeat.start();
        heartbeat.stop();
        assertFalse(heartbeat.renew());
    }

    @Test public void backwardOrInvalidClockFailsClosed() {
        assertFalse(QuestHidLifetime.fresh(1L,-1L,5000L));
        assertFalse(QuestHidLifetime.fresh(1000L,1001L,5000L));
        assertFalse(QuestHidLifetime.fresh(6000L,1000L,5000L));
    }

    @Test public void healthyShareRefreshDoesNotInvalidateConsent() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(clock::get);
        connection.setReady(true);
        long consent=connection.snapshot();
        clock.set(2000L);
        connection.setReady(true);
        assertTrue(connection.matches(consent));
    }

    @Test public void reconnectCannotReuseOldConsentDialog() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(clock::get);
        assertEquals(-1L,connection.snapshot());
        connection.setReady(true);
        long consent=connection.snapshot();
        connection.setReady(false);
        assertFalse(connection.matches(consent));
        connection.setReady(true);
        assertFalse(connection.matches(consent));
        assertTrue(connection.matches(connection.snapshot()));
    }

    @Test public void stopInvalidatesConsentWithoutDisconnecting() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(clock::get);
        connection.setReady(true);
        long consent=connection.snapshot();
        connection.invalidateConsent();
        assertTrue(connection.ready());
        assertFalse(connection.matches(consent));
        assertTrue(connection.matches(connection.snapshot()));
    }

    @Test public void everyLocalSafetyGateIsRequired() {
        assertTrue(QuestHidLifetime.eligible(true,true,true,true,true,true));
        for (int i=0;i<6;i++) {
            boolean[] g={true,true,true,true,true,true};
            g[i]=false;
            assertFalse(QuestHidLifetime.eligible(g[0],g[1],g[2],g[3],g[4],g[5]));
        }
    }

    @Test public void lateInboundRequestsNewAckOnlyForAttachedVision() {
        assertFalse(QuestHidLifetime.needsTransportReack(true,true,false,20999L,1000L));
        assertTrue(QuestHidLifetime.needsTransportReack(true,true,false,21000L,1000L));
        assertFalse(QuestHidLifetime.needsTransportReack(false,true,false,21000L,1000L));
        assertFalse(QuestHidLifetime.needsTransportReack(true,false,false,21000L,1000L));
        assertFalse(QuestHidLifetime.needsTransportReack(true,true,true,21000L,1000L));
        assertFalse(QuestHidLifetime.needsTransportReack(true,true,false,21000L,0L));
    }

    @Test public void staleServerConnectionFailsClosed() {
        AtomicLong clock = new AtomicLong(1000L);
        QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(clock::get);
        connection.setReady(true);
        long consent=connection.snapshot();
        clock.set(20999L);
        assertTrue(connection.matches(consent));
        clock.set(21000L);
        connection.noteInbound();
        assertFalse(connection.ready());
        connection.setReady(true);
        assertFalse(connection.matches(consent));
        assertTrue(connection.matches(connection.snapshot()));
    }
}
