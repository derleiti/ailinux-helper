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
}
