package me.ailinux.workspace;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import org.json.JSONObject;
import org.vosk.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.io.File;

final class NovaAudio {
    interface Events {
        void live(long start);
        void limit();
        void done(String text, long lastVoice);
        void error(String hint);
    }

    static final int LIMIT = 15000;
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
            String hint = "Modell prüfen · 110 MB freien Speicher und A1-Build prüfen.";
            try {
                if (ended) return;
                File dir = NovaModel.prepare(app.getNoBackupFilesDir(), app.getAssets()::open);
                if (ended) return;
                LibVosk.setLogLevel(LogLevel.WARNINGS);
                try (Model model = new Model(dir.getAbsolutePath());
                     Recognizer recognizer = new Recognizer(model, 16000f)) {
                    hint = "Mikrofon und Freigabe prüfen · 16 kHz Mono erforderlich.";
                    if (!ended) capture(app, recognizer, events);
                }
            } catch (Exception | LinkageError failure) {
                if (!cancelled) events.error(hint);
            } finally {
                stop(false);
            }
        });
    }

    private void capture(Context app, Recognizer engine, Events events) throws Exception {
        int mono = AudioFormat.CHANNEL_IN_MONO;
        int pcm = AudioFormat.ENCODING_PCM_16BIT;
        int size = AudioRecord.getMinBufferSize(16000, mono, pcm);
        if (size <= 0 || app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) throw new SecurityException();
        NovaTiming timing = new NovaTiming();
        short[] frame = new short[640];
        StringBuilder text = new StringBuilder();
        ScheduledFuture<?> timer = null;
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, pcm,
                Math.max(size, 16000));
        try {
            synchronized (this) {
                if (ended) return;
                if (mic.getState() != AudioRecord.STATE_INITIALIZED || mic.getSampleRate() != 16000
                        || mic.getChannelCount() != 1 || mic.getAudioFormat() != pcm
                        || mic.getAudioSource() != MediaRecorder.AudioSource.MIC) throw new IllegalStateException();
                active = mic;
                mic.startRecording();
                if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
                events.live(SystemClock.elapsedRealtime());
                timer = clock.schedule(() -> {
                    stop(false);
                    events.limit();
                }, LIMIT, TimeUnit.MILLISECONDS);
            }
            while (!ended) {
                int n = mic.read(frame, 0, frame.length, AudioRecord.READ_BLOCKING);
                if (ended) break;
                if (n <= 0) throw new IllegalStateException();
                timing.sample(frame, n, SystemClock.elapsedRealtime());
                if (engine.acceptWaveForm(frame, n)) append(text, engine.getResult());
                Arrays.fill(frame, (short) 0);
            }
        } finally {
            if (timer != null) timer.cancel(false);
            stop(false);
            mic.release();
            Arrays.fill(frame, (short) 0);
        }
        if (!cancelled) {
            append(text, engine.getFinalResult());
            if (!cancelled) events.done(text.toString().trim(), timing.lastVoice());
        }
    }

    private static void append(StringBuilder text, String json) throws Exception {
        String segment = new JSONObject(json).getString("text").trim();
        if (!segment.isEmpty()) text.append(segment).append(' ');
    }
}
