package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveVisionFrameStateTest {
    @Test public void resetInvalidatesOldGeneration() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        long old = state.generation();
        state.publish(state.generation(), 1000, true);
        state.reset();
        assertFalse(state.isCurrent(old));
        assertFalse(state.publish(old, 2000, true));
        assertEquals(0L, state.frameId());
        assertEquals(0L, state.sceneId());
    }

    @Test public void forcedPollBypassesIdleInterval() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        assertTrue(state.begin(true, 1000, 4000));
        state.publish(state.generation(), 1000, true);
        assertFalse(state.begin(true, 1100, 4000));
        state.requestFrame();
        assertTrue(state.begin(true, 1100, 4000));
    }

    @Test public void identicalFramesDoNotChangeScene() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        state.publish(state.generation(), 1000, true);
        state.publish(state.generation(), 2000, false);
        assertEquals(2L, state.frameId());
        assertEquals(1L, state.sceneId());
        assertFalse(state.changedSince(1));
        assertFalse(state.changedSince(-1));
        state.publish(state.generation(), 3000, true);
        state.publish(state.generation(), 4000, false);
        assertTrue(state.changedSince(2));
        assertFalse(state.changedSince(3));
    }

    @Test public void errorAllowsRetryAndReportsType() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        assertTrue(state.begin(true, 1000, 4000));
        state.publish(state.generation(), 1000, true);
        state.requestFrame();
        assertTrue(state.begin(true, 1100, 4000));
        state.recordError(new IllegalStateException("private details"));
        assertEquals(1L, state.errorCount());
        assertEquals("IllegalStateException", state.lastError());
        assertTrue(state.begin(true, 1101, 4000));
        assertEquals(1L, state.frameId());
    }

    @Test public void pausePreservesFrameAndAllowsExplicitScreenshot() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        state.publish(state.generation(), 1000, true);
        long old = state.generation();
        state.invalidate(false);
        assertFalse(state.isCurrent(old));
        assertEquals(1L, state.frameId());
        assertFalse(state.begin(false, 6000, 4000));
        state.requestFrame();
        assertTrue(state.begin(false, 6000, 4000));
    }

    @Test public void staleBoundaryIsExplicit() {
        assertTrue(LiveVisionFrameState.isStale(0, 2000));
        assertFalse(LiveVisionFrameState.isStale(1000, 2000));
        assertTrue(LiveVisionFrameState.isStale(1000, 2001));
    }

    @Test public void newRequestSurvivesPublication() {
        LiveVisionFrameState state = new LiveVisionFrameState();
        assertTrue(state.begin(true, 1000, 4000));
        state.requestFrame();
        state.publish(state.generation(), 1000, true);
        assertTrue(state.begin(true, 1001, 4000));
    }
}
