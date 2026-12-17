# Nova A1 Quest standalone test

Meta Quest arm64-v8a APK only: `Nova-A1-Quest-arm64.apk`, package `me.ailinux.nova.a1.quest`, separate from the Quest Helper and from the Android smartphone/tablet APK, so it cannot displace the installed Helper. No Internet permission, overlay service, installer, remote executor, server, or provider. Only microphone and network-state permissions. Use a disconnected headset with no remote input or capture. A separate package cannot inspect Helper grants. The panel refuses visible networks and accessibility services capable of gestures or reading windows. It cannot authenticate OS-level input or rule out privileged capture.

[Meta panel guidance](https://developers.meta.com/vr/documentation/android-apps/) checked 2026-12-17. Quest uses a resizable 2D panel activity (1024x640dp default) with controller/laser controls; supportedDevices declares quest3|quest3s. The optional Horizon v210 confirmation is only for the local language availability probe. Transcription is local whisper.cpp (pinned v1.9.6, 96ec4d98) with the bundled multilingual ggml-small-q5_1 model (190,085,487 bytes, SHA-256 ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb), language fixed to German, initial prompt with AILinux/TriForce/ProjectSheets/Nova/Brumo/Markus. No runtime model download. Audio stays in RAM and is wiped after transcription; expect a few seconds of processing after speaking and roughly 230 MB free storage for the verified model copy.

Use Sprechen and permit microphone access locally. Activate again and press Sprechen. Wait for Aufnahme, then speak. Beenden finalizes, Verwerfen removes the draft and NOT-STOPP locks the panel. Losing focus clears the draft. No send action exists.

From apps/android use the verified Whisper model and pinned whisper.cpp checkout from [NOVA-A1.md](../questapp/NOVA-A1.md); NDK 26.3.11579264 and CMake 3.22.1 required. Build both standalone APKs or only this one:

```sh
./gradlew --no-daemon -PnovaStandalone=true -PnovaWhisperModel=/absolute/path/ggml-small-q5_1.bin -PnovaWhisperDir=/absolute/path/whisper.cpp :novaquestapp:testDebugUnitTest :novaquestapp:lintDebug :novaquestapp:assembleDebug
bash novaquestapp/verify.sh
```

Debug test only. The PR build uses the runner's debug certificate. Compare its SHA-256 with the installed package before attempting any subsequent update. Stop on a conflict. Avoid uninstalling or changing certificates. Close Nova to return to the original Helper. No change to Helper data is needed. Hardware acceptance (Quest panel, accuracy, latency, audio privacy, Helper regressions) remains pending.
