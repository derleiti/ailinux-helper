package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class HelperEditionTest {
    @Test public void questHasItsOwnIdentityAndNoAutomaticPhoneUpdate() {
        assertTrue(HelperEdition.isQuest("me.ailinux.workspace.quest"));
        assertFalse(HelperEdition.allowsAutoUpdate("me.ailinux.workspace.quest"));
        assertEquals("AILinux Helper Quest", HelperEdition.label("me.ailinux.workspace.quest"));
    }
    @Test public void existingEditionsRetainTheirUpdateBehavior() {
        for (String id : new String[]{"me.ailinux.workspace", "me.ailinux.workspace.tv"}) {
            assertFalse(HelperEdition.isQuest(id));
            assertTrue(HelperEdition.allowsAutoUpdate(id));
            assertEquals("AILinux Helper", HelperEdition.label(id));
        }
    }
}
