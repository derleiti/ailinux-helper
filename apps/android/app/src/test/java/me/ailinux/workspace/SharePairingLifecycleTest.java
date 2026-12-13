package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;
import static me.ailinux.workspace.SharePairingLifecycle.Update.*;

public class SharePairingLifecycleTest {
    @Test public void generatedIdIsNotCopyableUntilServerAcknowledgesRegistration() {
        assertEquals("",SharePairingLifecycle.visibleCode("pending-id",""));
        assertEquals("pending-id",SharePairingLifecycle.visibleCode("pending-id","resume"));
        assertEquals("",SharePairingLifecycle.visibleCode("","resume"));
        assertEquals("",SharePairingLifecycle.visibleCode(null,null));
    }

    @Test public void initialStartAndSettingsCannotMintAnId() {
        SharePairingLifecycle p = new SharePairingLifecycle();
        assertFalse(p.mayCreate(p.beginAttempt()));
        assertFalse(p.mayCreate(p.beginAttempt()));
    }

    @Test public void explicitGenerationAllowsOneAcceptedTicket() {
        SharePairingLifecycle p = new SharePairingLifecycle();
        p.requestNewId();
        long attempt = p.beginAttempt();
        assertTrue(p.mayCreate(attempt));
        assertTrue(p.acceptNewId(attempt));
        assertFalse(p.acceptNewId(attempt));
        assertFalse(p.mayCreate(p.beginAttempt()));
    }

    @Test public void lateResponseCannotReplaceNewerTicket() {
        SharePairingLifecycle p = new SharePairingLifecycle();
        p.requestNewId();
        long old = p.beginAttempt();
        p.stop();
        p.requestNewId();
        long next = p.beginAttempt();
        assertFalse(p.isCurrent(old));
        assertFalse(p.acceptNewId(old));
        assertTrue(p.acceptNewId(next));
    }

    @Test public void retryKeepsExplicitRequestButRejectsOldCallback() {
        SharePairingLifecycle p = new SharePairingLifecycle();
        p.requestNewId();
        long old = p.beginAttempt();
        p.invalidateAttempt();
        long retry = p.beginAttempt();
        assertFalse(p.mayCreate(old));
        assertTrue(p.mayCreate(retry));
    }

    @Test public void disconnectCancelsInFlightGeneration() {
        SharePairingLifecycle p = new SharePairingLifecycle();
        p.requestNewId();
        long old = p.beginAttempt();
        p.stop();
        assertFalse(p.acceptNewId(old));
        assertFalse(p.mayCreate(p.beginAttempt()));
    }

    @Test public void settingsUpdateOnEstablishedLeaseUsesSameSocket() {
        assertEquals(REFRESH_EXISTING, SharePairingLifecycle.update(true,true,true,true));
        assertEquals(DEFER, SharePairingLifecycle.update(false,true,true,true));
        assertEquals(DEFER, SharePairingLifecycle.update(true,false,true,true));
    }

    @Test public void initialClaimAutomaticallyResumesWithoutNewId() {
        assertTrue(SharePairingLifecycle.shouldResumeAfterAck(false,false,false,true));
        assertFalse(SharePairingLifecycle.shouldResumeAfterAck(true,false,false,true));
        assertFalse(SharePairingLifecycle.shouldResumeAfterAck(false,true,false,true));
        assertTrue(SharePairingLifecycle.shouldResumeAfterAck(false,true,true,true));
        assertFalse(SharePairingLifecycle.shouldResumeAfterAck(false,false,true,false));
        assertEquals(RESUME_EXISTING, SharePairingLifecycle.update(true,true,false,true));
        assertEquals(DEFER, SharePairingLifecycle.update(true,true,false,false));
    }

    @Test public void rejectedPreHandshakeTicketRetriesOnlyExistingCredential() {
        for(int i=0;i<4;i++)assertTrue(SharePairingLifecycle.retryTransportTicket(true,i));
        assertFalse(SharePairingLifecycle.retryTransportTicket(true,4));
        assertFalse(SharePairingLifecycle.retryTransportTicket(false,0));
    }

    @Test public void initialRegistrationRequiresDurableCredential() {
        assertFalse(SharePairingLifecycle.canAcknowledge(true,true,"pending","",""));
        assertFalse(SharePairingLifecycle.canAcknowledge(true,true,"","resume",""));
        assertFalse(SharePairingLifecycle.canAcknowledge(false,true,"pending","resume",""));
        assertTrue(SharePairingLifecycle.canAcknowledge(true,true,"pending","resume",""));
    }

    @Test public void pendingResumeRetainsIdWithoutRequiringNewTicket() {
        assertTrue(SharePairingLifecycle.canAcknowledge(true,true,"pending","","resume"));
        assertEquals("pending",SharePairingLifecycle.visibleCode("pending","resume"));
        assertFalse(SharePairingLifecycle.canAcknowledge(true,true,"pending","  ",""));
    }

    @Test public void claimedLeaseDoesNotNeedConsumedJoinId() {
        assertTrue(SharePairingLifecycle.canAcknowledge(true,false,"","resume",""));
        assertTrue(SharePairingLifecycle.canAcknowledge(true,false,"","","resume"));
        assertFalse(SharePairingLifecycle.canAcknowledge(true,false,"","",""));
    }
}
