package me.ailinux.workspace;

import android.annotation.TargetApi;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.speech.*;
import java.util.Locale;
import java.util.function.Consumer;

/** Optional metadata only, after local Horizon version confirmation. Never listens. */
final class NovaProbe {
    private SpeechRecognizer service;
    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private int generation;

    void close() {
        generation++;
        main.removeCallbacksAndMessages(null);
        SpeechRecognizer old = service;
        service = null;
        if (old != null) {
            try { old.cancel(); } catch (RuntimeException ignored) { }
            try { old.destroy(); } catch (RuntimeException ignored) { }
        }
    }

    void check(NovaActivity host, Consumer<String> show) {
        close();
        if (Build.VERSION.SDK_INT < 33) {
            show.accept("Sprachprüfung erst ab API 33");
            return;
        }
        try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(host)) {
                show.accept("Kein lokaler Android-Dienst");
                return;
            }
            service = SpeechRecognizer.createOnDeviceSpeechRecognizer(host);
            query(host, "de-DE", "", show);
        } catch (RuntimeException failure) {
            close();
            show.accept("Lokaler Dienst gestört");
        }
    }

    static String reason(int code) {
        if (code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) return "nicht unterstützt";
        if (code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) return "Modell fehlt";
        if (code == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) return "Prüfung fehlt";
        return "Dienstfehler " + code;
    }

    @TargetApi(33)
    private void query(NovaActivity host, String tag, String prefix, Consumer<String> show) {
        int token = ++generation;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag);
        Consumer<String> complete = status -> {
            if (generation != token) return;
            main.removeCallbacksAndMessages(null);
            String line = prefix + tag + " " + status;
            if (tag.equals("de-DE")) query(host, "en-US", line + " · ", show);
            else { close(); show.accept(line); }
        };
        main.postDelayed(() -> complete.accept("Zeitlimit"), 4000);
        try {
            service.checkRecognitionSupport(intent, host.getMainExecutor(), new RecognitionSupportCallback() {
                @Override public void onSupportResult(RecognitionSupport r) {
                    boolean found = r.getInstalledOnDeviceLanguages().stream()
                            .anyMatch(lang -> Locale.forLanguageTag(lang).toLanguageTag().equalsIgnoreCase(tag));
                    complete.accept(found ? "installiert" : "nicht installiert");
                }
                @Override public void onError(int code) {
                    complete.accept(reason(code));
                }
            });
        } catch (RuntimeException failure) { complete.accept("Dienstfehler"); }
    }
}
