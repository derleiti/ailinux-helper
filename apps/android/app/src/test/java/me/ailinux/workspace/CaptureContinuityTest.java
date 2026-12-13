package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class CaptureContinuityTest {
    @Test public void idleNeverExpiresAuthorization() {
        CaptureContinuity capture = new CaptureContinuity();
        capture.start(1000);
        capture.frameReceived(2000);
        long dayLater = 24 * 60 * 60 * 1000L;
        assertTrue(capture.running());
        assertFalse(capture.paused());
        assertEquals(dayLater - 1000, capture.elapsedMs(dayLater));
        assertEquals(dayLater - 2000, capture.deliveryAgeMs(dayLater));
        assertEquals("authorized", capture.state());
    }

    @Test public void systemPauseResumesSameAuthorizedLifetime() {
        CaptureContinuity capture = new CaptureContinuity();
        capture.start(1000);
        capture.frameReceived(2000);
        assertTrue(capture.pause());
        assertFalse(capture.pause());
        assertEquals("system_paused", capture.state());
        capture.frameReceived(5000);
        assertEquals(4000, capture.deliveryAgeMs(6000));
        assertTrue(capture.resume());
        assertFalse(capture.resume());
        assertEquals(5000, capture.elapsedMs(6000));
        capture.frameReceived(6000);
        assertEquals(0, capture.deliveryAgeMs(6000));
    }

    @Test public void stoppedProjectionCannotResumeWithoutNewStart() {
        CaptureContinuity capture = new CaptureContinuity();
        capture.start(1000);
        capture.pause();
        capture.stop("system_projection_stop");
        assertFalse(capture.running());
        assertFalse(capture.resume());
        assertEquals(-1, capture.deliveryAgeMs(5000));
        assertEquals("system_projection_stop", capture.endReason());
        capture.start(6000);
        assertEquals("authorized", capture.state());
        assertEquals("", capture.endReason());
    }
}
