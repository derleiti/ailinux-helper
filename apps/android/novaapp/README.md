# Nova A1 Android standalone test

Android 11+ arm64-v8a APK for smartphones and tablets only: `Nova-A1-Android-arm64.apk`, package `me.ailinux.nova.a1`, separate from both Helpers and from the Quest APK. No Internet permission, overlay service, installer, remote executor, server, or provider. Only microphone and network-state permissions. Use a disconnected device with no remote input or capture. A separate package cannot inspect Helper grants. The panel refuses visible networks and accessibility services capable of gestures or reading windows. It cannot authenticate OS-level input or rule out privileged capture.

[Android app bubbles](https://developer.android.com/develop/adaptive-apps/guides/support-bubbles) checked 2026-12-17. Use the launcher's long-press bubble option where available; otherwise open Nova A1 normally. The activity is resizable for phone bubbles, split screen and tablet layouts. Vosk is the only transcription engine.

Use Sprechen and permit microphone access locally. Activate again and press Sprechen. Wait for Aufnahme, then speak. Beenden finalizes, Verwerfen removes the draft and NOT-STOPP locks the panel. Collapsing the bubble or losing focus clears the draft. No send action exists.

From apps/android use the verified model from [NOVA-A1.md](../questapp/NOVA-A1.md). Build both standalone APKs or only this one:

```sh
./gradlew --no-daemon -PnovaStandalone=true -PnovaModel=/absolute/path/vosk-model-small-de-0.15.zip :novaapp:testDebugUnitTest :novaapp:lintDebug :novaapp:assembleDebug
bash novaapp/verify.sh
```

Debug test only. The PR build uses the runner's debug certificate. Compare its SHA-256 with the installed package before attempting any subsequent update. Stop on a conflict. Avoid uninstalling or changing certificates. Hardware acceptance (phone bubble, tablet layout, accuracy, latency, audio privacy) remains pending.
