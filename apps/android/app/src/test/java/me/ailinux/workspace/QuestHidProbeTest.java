package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;
import static me.ailinux.workspace.QuestHidProbe.Access.*;

public class QuestHidProbeTest {
    @Test public void existingHidCommandDoesNotGrantDriverAccess() {
        QuestHidProbe.Snapshot s = new QuestHidProbe.Snapshot(DENIED, DENIED, true);
        assertFalse(s.directDriverOpenable());
        assertEquals("app_permission_denied", s.status());
    }

    @Test public void openableDeviceIsOnlyAPrerequisite() {
        QuestHidProbe.Snapshot s = new QuestHidProbe.Snapshot(OPENABLE, DENIED, true);
        assertTrue(s.directDriverOpenable());
        assertEquals("driver_openable_backend_not_implemented", s.status());
    }

    @Test public void missingAndUnknownDevicesAreNotAdvertisedAsReady() {
        assertEquals("driver_missing", new QuestHidProbe.Snapshot(MISSING, MISSING, false).status());
        assertEquals("driver_unavailable", new QuestHidProbe.Snapshot(MISSING, UNAVAILABLE, false).status());
        assertEquals("not_tested", new QuestHidProbe.Snapshot(UNTESTED, UNTESTED, false).status());
    }
}
