package me.ailinux.workspace;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.*;

/** Records up to 15 s into RAM, then transcribes locally with Whisper. */
final class NovaAudio {
    interface Events {
        void live(long start);
        void limit();
        void done(String text, long lastVoice);
        void error(String hint);
    }

    static final int LIMIT = 15000;
    private static final String PROMPT =
            "AILinux, TriForce, ProjectSheets, Nova, Brumo, Markus.";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();
    private volatile boolean ended;
    private volatile boolean cancelled;
    private AudioRecord active;

    synchronized void stop(boolean discard) {
        cancelled |= discard;
        ended = true;
        if (active != null) {
            try { active.stop(); } catch (IllegalStateException ignored) { }
            active = null;
        }
    }

    void launch(Context app, Events events) {
        worker.execute(() -> {
            String hint = "Whisper-Modell prüfen · 230 MB freien Speicher und A1-Build prüfen.";
            float[] pcm = new float[16000 * LIMIT / 1000];
            try {
                if (ended) return;
                File model = NovaModel.prepare(app.getNoBackupFilesDir(), app.getAssets()::open);
                if (ended) return;
                if (!NovaWhisper.init(model.getAbsolutePath()))
                    throw new IllegalStateException("whisper init");
                hint = "Mikrofon und Freigabe prüfen · 16 kHz Mono erforderlich.";
                int count = capture(app, pcm, events);
                if (cancelled || count <= 0) return;
                long began = SystemClock.elapsedRealtime();
                String text = NovaWhisper.transcribe(Arrays.copyOf(pcm, count), PROMPT);
                if (cancelled) return;
                if (text == null) throw new IllegalStateException("whisper");
                events.done(text.trim(), began);
            } catch (Exception | LinkageError failure) {
                if (!cancelled) events.error(hint);
            } finally {
                Arrays.fill(pcm, 0f);
                stop(false);
            }
        });
    }

    private int capture(Context app, float[] pcm, Events events) throws Exception {
        int mono = AudioFormat.CHANNEL_IN_MONO;
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int size = AudioRecord.getMinBufferSize(16000, mono, format);
        if (size <= 0 || app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) throw new SecurityException();
        short[] frame = new short[640];
        int count = 0;
        ScheduledFuture<?> timer = null;
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, format,
                Math.max(size, 16000));
        try {
            synchronized (this) {
                if (ended) return 0;
                if (mic.getState() != AudioRecord.STATE_INITIALIZED || mic.getSampleRate() != 16000
                        || mic.getChannelCount() != 1 || mic.getAudioFormat() != format
                        || mic.getAudioSource() != MediaRecorder.AudioSource.MIC)
                    throw new IllegalStateException();
                active = mic;
                mic.startRecording();
                if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new IllegalStateException();
                events.live(SystemClock.elapsedRealtime());
                timer = clock.schedule(() -> { stop(false); events.limit(); },
                        LIMIT, TimeUnit.MILLISECONDS);
            }
            while (!ended && count < pcm.length) {
                int want = Math.min(frame.length, pcm.length - count);
                int n = mic.read(frame, 0, want, AudioRecord.READ_BLOCKING);
                if (ended) break;
                if (n <= 0) throw new IllegalStateException();
                for (int i = 0; i < n; i++) pcm[count + i] = frame[i] / 32768f;
                count += n;
                Arrays.fill(frame, (short) 0);
            }
        } finally {
            if (timer != null) timer.cancel(false);
            stop(false);
            mic.release();
            Arrays.fill(frame, (short) 0);
        }
        return count;
    }
}
