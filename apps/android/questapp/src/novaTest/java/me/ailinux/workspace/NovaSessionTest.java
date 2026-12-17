package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;
import static me.ailinux.workspace.NovaSession.Phase.*;

public class NovaSessionTest {
    private final NovaSession s = new NovaSession();

    @Test public void localOnly() {
        assertFalse(s.start(false, true));
        assertFalse(s.start(true, false));
        assertEquals(READY, s.phase);
    }

    @Test public void doubleTapAndFinish() {
        assertTrue(s.start(true, true));
        long id = s.id;
        assertFalse(s.start(true, true));
        assertFalse(s.finish());
        assertTrue(s.listening(id));
        assertFalse(s.start(true, true));
        assertTrue(s.finish());
        assertFalse(s.finish());
        assertTrue(s.result(id));
        assertEquals(PREVIEW, s.phase);
        assertFalse(s.start(true, true));
        s.cancel(false);
        assertEquals(READY, s.phase);
    }

    @Test public void discardRestart() {
        s.start(true, true);
        long old = s.id;
        s.cancel(false);
        s.start(true, true);
        assertTrue(s.id > old);
        assertFalse(s.listening(old));
        assertFalse(s.fail(old));
        assertTrue(s.listening(s.id));
        s.finish();
        assertFalse(s.result(old));
    }

    @Test public void focusLossOrRevocation() {
        s.start(true, true);
        long old = s.id;
        s.listening(old);
        s.finish();
        s.cancel(true);
        assertFalse(s.result(old));
        assertFalse(s.fail(old));
        assertFalse(s.start(true, true));
        assertEquals(STOPPED, s.phase);
        s.reset();
        assertTrue(s.start(true, true));
    }

    @Test public void deniedPermissionOrBrokenModel() {
        s.start(true, true);
        assertTrue(s.fail(s.id));
        assertFalse(s.start(true, true));
        s.reset();
        assertTrue(s.start(true, true));
    }

    @Test public void anyRemotePathBlocksStart() {
        for (int mask = 0; mask < 64; mask++) {
            boolean allowed = NovaSession.isolated((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0,
                    (mask & 8) != 0, (mask & 16) != 0, (mask & 32) != 0);
            assertEquals(mask == 0, s.start(true, allowed));
            s.cancel(false);
        }
    }

    @Test public void corruptedAssetCannotBePublished() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("nova").toFile();
        String path = NovaModel.NAME + "/broken";
        NovaModel.Assets assets = name -> new java.io.ByteArrayInputStream(
                (name.equals("nova.sha256") ? "wrong " + path : "corrupt").getBytes("UTF-8"));
        assertThrows(java.io.IOException.class, () -> NovaModel.prepare(dir, assets));
        assertFalse(new java.io.File(dir, path).exists());
        java.io.File published = new java.io.File(dir, NovaModel.NAME);
        assertFalse(published.isFile());
        java.nio.file.Files.walk(dir.toPath())
                .sorted(java.util.Comparator.reverseOrder())
                .forEach(f -> { try { java.nio.file.Files.delete(f); }
                        catch (java.io.IOException ignored) { } });
    }

    @Test public void speechProxyIgnoresSilenceAndUsesOnlyReadSamples() {
        NovaTiming timing = new NovaTiming();
        short[] frame = {0, 0, 32767};
        timing.sample(frame, 2, 100);
        assertEquals(-1, timing.lastVoice());
        timing.sample(frame, 3, 140);
        timing.sample(frame, 2, 180);
        assertEquals(140, timing.lastVoice());
    }

    @Test public void unavailableLanguageAndServiceErrorsStayDistinct() {
        assertEquals("nicht unterstützt", NovaProbe.reason(12));
        assertEquals("Modell fehlt", NovaProbe.reason(13));
        assertEquals("Prüfung fehlt", NovaProbe.reason(14));
        assertEquals("Dienstfehler 5", NovaProbe.reason(5));
    }
}
