package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class HelperEditionTest {
    @Test public void questHasItsOwnIdentityAndNoAutomaticPhoneUpdate() {
        assertTrue(HelperEdition.isQuest("me.ailinux.workspace.quest"));
        assertFalse(HelperEdition.allowsAutoUpdate("me.ailinux.workspace.quest"));
        assertEquals("AILinux Helper Quest", HelperEdition.label("me.ailinux.workspace.quest"));
    }
    @Test public void packageMappingIsExactAndUnknownEditionsDoNotUpdate() {
        assertEquals("android", HelperEdition.edition("me.ailinux.workspace").artifactKey);
        assertEquals("android-tv", HelperEdition.edition("me.ailinux.workspace.tv").artifactKey);
        assertEquals("android-quest", HelperEdition.edition("me.ailinux.workspace.quest").artifactKey);
        assertNull(HelperEdition.edition("other.vendor.tv"));
        assertFalse(HelperEdition.allowsAutoUpdate("me.ailinux.workspace.debug"));
        assertFalse(HelperEdition.allowsAutoUpdate(null));
    }
    @Test public void existingEditionsRetainTheirUpdateBehavior() {
        for (String id : new String[]{"me.ailinux.workspace", "me.ailinux.workspace.tv"}) {
            assertFalse(HelperEdition.isQuest(id));
            assertTrue(HelperEdition.allowsAutoUpdate(id));
            assertEquals("AILinux Helper", HelperEdition.label(id));
        }
    }
}
