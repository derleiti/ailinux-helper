package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class SceneTargetIdentityTest {
    @Test public void revisionAndNodeIdentityAreBothBound() {
        String id = SceneTargetIdentity.create("0.3.2", 7, "app", "post A", "button");
        assertEquals("0.3.2", SceneTargetIdentity.pathForRevision(id, 7));
        assertNotEquals(id, SceneTargetIdentity.create("0.3.2", 7, "app", "post B", "button"));
        assertNotEquals(id, SceneTargetIdentity.create("0.3.2", 7, "other-app", "post A", "button"));
        assertNotEquals(id, SceneTargetIdentity.create("0.3.2", 8, "app", "post A", "button"));
        assertThrows(IllegalArgumentException.class, () -> SceneTargetIdentity.pathForRevision(id, 8));
        assertThrows(IllegalArgumentException.class, () -> SceneTargetIdentity.pathForRevision("a11y:0.3.2", 7));
        assertFalse(id.contains("post A"));
    }
    @Test public void invalidTargetCannotBecomeCoordinateClick() {
        assertThrows(IllegalArgumentException.class, () -> SceneTargetIdentity.checkedTarget("  "));
        assertEquals("", SceneTargetIdentity.checkedTarget(""));
        assertEquals("a11y:0", SceneTargetIdentity.checkedTarget("a11y:0"));
        assertTrue(SceneTargetIdentity.exactLabel("Music", " music ", null));
        assertFalse(SceneTargetIdentity.exactLabel("Music", "Music Player", null));
    }
}
