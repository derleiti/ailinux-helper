package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class ActiveSceneRevisionTest {
    @Test public void unrelatedWindowsDoNotInvalidateCurrentTargets() {
        ActiveSceneRevision tracker = new ActiveSceneRevision(10);
        long current = tracker.observe(12, "calculator");
        tracker.mutation(13, "systemui");
        tracker.mutation(14, "helper");
        tracker.mutation(12, "unrelated");
        assertEquals(current, tracker.current());
        assertEquals(current, tracker.observe(12, "calculator"));
    }

    @Test public void sameWindowChangesAndForegroundSwitchesInvalidate() {
        ActiveSceneRevision tracker = new ActiveSceneRevision(10);
        long current = tracker.observe(12, "calculator");
        tracker.mutation(12, "calculator");
        assertNotEquals(current, tracker.current());
        long next = tracker.current();
        tracker.mutation(12, null);
        assertNotEquals(next, tracker.current());
        next = tracker.current();
        assertNotEquals(next, tracker.observe(13, "other"));
        long other = tracker.current();
        assertNotEquals(other, tracker.observe(12, "calculator"));
        long beforeReset = tracker.current();
        tracker.reset();
        assertNotEquals(beforeReset, tracker.current());
    }

    @Test public void targetIncludesAncestorIdentity() {
        String rowA = SceneTargetIdentity.create("0.1", 10, "post A");
        String rowB = SceneTargetIdentity.create("0.1", 10, "post B");
        assertNotEquals(SceneTargetIdentity.create("0.1.2", 10, "Like", rowA),
                SceneTargetIdentity.create("0.1.2", 10, "Like", rowB));
    }
}
