package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class NovaDeviceTest {
    @Test public void refuseNetworkAndRemoteAccessibility() {
        assertTrue(NovaDevice.permit(false, false));
        assertFalse(NovaDevice.permit(true, false));
        assertFalse(NovaDevice.permit(false, true));
        assertFalse(NovaDevice.permit(true, true));
    }
}
