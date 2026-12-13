package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class QuestLaunchGrantTest {
    @Test(expected = IllegalStateException.class)
    public void defaultDenies() { new QuestLaunchGrant().snapshot(); }

    @Test public void revokeThenRegrantInvalidatesAcceptedWork() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        grant.set(true);
        long old = grant.snapshot();
        assertTrue(grant.matches(old));
        grant.revoke();
        assertFalse(grant.matches(old));
        grant.set(true);
        assertFalse(grant.matches(old));
        assertTrue(grant.matches(grant.snapshot()));
    }

    @Test public void checkboxRevocationInvalidatesQueuedWork() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        grant.set(true);
        long old = grant.snapshot();
        grant.set(true);
        assertTrue(grant.matches(old));
        grant.set(false);
        grant.set(true);
        assertFalse(grant.matches(old));
    }
    @Test public void requestReceivedBeforeConsentStaysDenied() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        long queued = grant.snapshotIfGranted();
        assertEquals(-1L, queued);
        grant.set(true);
        assertFalse(grant.matches(queued));
        long accepted = grant.snapshotIfGranted();
        assertTrue(grant.matches(accepted));
        grant.revoke();
        grant.set(true);
        assertFalse(grant.matches(accepted));
    }
    @Test public void generatingShareKeepsSelectionButInvalidatesOldRequests() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        grant.set(true);
        long old = grant.snapshot();
        grant.rotatePairing(() -> {
            assertFalse(grant.isGranted());
            assertFalse(grant.matches(old));
            grant.revoke(); // same teardown as a normal disconnect
        });
        assertTrue(grant.isGranted());
        assertFalse(grant.matches(old));
        assertTrue(grant.matches(grant.snapshot()));
    }

    @Test public void generatingShareNeverEnablesAnUncheckedGrant() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        grant.rotatePairing(grant::revoke);
        assertFalse(grant.isGranted());
    }

    @Test public void failedPairingTeardownStaysDenied() {
        QuestLaunchGrant grant = new QuestLaunchGrant();
        grant.set(true);
        try {
            grant.rotatePairing(() -> { throw new IllegalStateException("teardown failed"); });
            fail("expected teardown failure");
        } catch (IllegalStateException expected) {
            assertFalse(grant.isGranted());
        }
    }
}
