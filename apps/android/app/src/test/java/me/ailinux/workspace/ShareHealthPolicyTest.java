package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShareHealthPolicyTest {
    @Test public void heartbeatIsBoundedToFiveMinutes(){
        ShareHealthPolicy health=new ShareHealthPolicy();
        assertTrue(health.diagnosticDue(0));
        assertFalse(health.diagnosticDue(299999));
        assertTrue(health.diagnosticDue(300000));
        assertFalse(health.diagnosticDue(300001));
        assertTrue(health.diagnosticDue(600000));
    }
    @Test public void attachedLeaseReannouncesPeriodically(){
        ShareHealthPolicy health=new ShareHealthPolicy();
        health.announced(100);
        assertFalse(health.reannounceDue(300099,true,true,true,true));
        assertTrue(health.reannounceDue(300100,true,true,true,true));
        health.announced(300100);
        assertFalse(health.reannounceDue(300101,true,true,true,true));
    }
    @Test public void detachedRevokedOrUnacknowledgedSharesCannotSelfHeal(){
        ShareHealthPolicy health=new ShareHealthPolicy();
        health.announced(100);
        assertFalse(health.reannounceDue(300100,false,true,true,true));
        assertFalse(health.reannounceDue(300100,true,false,true,true));
        assertFalse(health.reannounceDue(300100,true,true,false,true));
        assertFalse(health.reannounceDue(300100,true,true,true,false));
    }
}
