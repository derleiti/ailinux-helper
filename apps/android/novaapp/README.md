# Nova A1 Android standalone test

Android 11+ arm64-v8a APK for smartphones and tablets only: `Nova-A1-Android-arm64.apk`, package `me.ailinux.nova.a1`, separate from both Helpers and from the Quest APK. No Internet permission, overlay service, installer, remote executor, server, or provider. Only microphone and network-state permissions. Use a disconnected device with no remote input or capture. A separate package cannot inspect Helper grants. The panel refuses visible networks and accessibility services capable of gestures or reading windows. It cannot authenticate OS-level input or rule out privileged capture.

[Android app bubbles](https://developer.android.com/develop/adaptive-apps/guides/support-bubbles) checked 2026-12-17. Use the launcher's long-press bubble option where available; otherwise open Nova A1 normally. The activity is resizable for phone bubbles, split screen and tablet layouts. Transcription is local whisper.cpp (pinned v1.9.6, 96ec4d98) with the bundled multilingual ggml-small-q5_1 model (190,085,487 bytes, SHA-256 ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb), language fixed to German, initial prompt with AILinux/TriForce/ProjectSheets/Nova/Brumo/Markus. No runtime model download. Audio stays in RAM and is wiped after transcription; expect a few seconds of processing after speaking and roughly 230 MB free storage for the verified model copy.

Use Sprechen and permit microphone access locally. Activate again and press Sprechen. Wait for Aufnahme, then speak. Beenden finalizes, Verwerfen removes the draft and NOT-STOPP locks the panel. Collapsing the bubble or losing focus clears the draft. No send action exists.

From apps/android use the verified Whisper model and pinned whisper.cpp checkout from [NOVA-A1.md](../questapp/NOVA-A1.md); NDK 26.3.11579264 and CMake 3.22.1 required. Build both standalone APKs or only this one:

```sh
./gradlew --no-daemon -PnovaStandalone=true -PnovaWhisperModel=/absolute/path/ggml-small-q5_1.bin -PnovaWhisperDir=/absolute/path/whisper.cpp :novaapp:testDebugUnitTest :novaapp:lintDebug :novaapp:assembleDebug
bash novaapp/verify.sh
```

Debug test only. The PR build uses the runner's debug certificate. Compare its SHA-256 with the installed package before attempting any subsequent update. Stop on a conflict. Avoid uninstalling or changing certificates. Hardware acceptance (phone bubble, tablet layout, accuracy, latency, audio privacy) remains pending.
