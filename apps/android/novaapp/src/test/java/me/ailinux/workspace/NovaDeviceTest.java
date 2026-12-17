package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class NovaDeviceTest {
    @Test public void panelOrPhone() {
        assertTrue(NovaDevice.headset(true, "Generic", "XR"));
        assertTrue(NovaDevice.headset(false, "Oculus", "Quest 3S"));
        assertTrue(NovaDevice.headset(false, "Meta", "Quest 3"));
        assertFalse(NovaDevice.headset(false, "Google", "Pixel 10 Pro"));
        assertFalse(NovaDevice.headset(false, "Other", "Quest Phone"));
    }

    @Test public void refuseNetworkAndRemoteAccessibility() {
        assertTrue(NovaDevice.permit(false, false));
        assertFalse(NovaDevice.permit(true, false));
        assertFalse(NovaDevice.permit(false, true));
        assertFalse(NovaDevice.permit(true, true));
    }
}
