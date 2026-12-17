# Nova A1 standalone test

One Android 11+ arm64-v8a APK for phone and Quest panel testing. Package `me.ailinux.nova.a1` is separate from both Helpers. No Internet permission, overlay service, installer, remote executor, server, or provider. Only microphone and network-state permissions. Use a disconnected device with no remote input or capture. A separate package cannot inspect Helper grants. The panel refuses visible networks and accessibility services capable of gestures or reading windows. It cannot authenticate OS-level input or rule out privileged capture.

[Android app bubbles](https://developer.android.com/develop/adaptive-apps/guides/support-bubbles) and [Meta panel guidance](https://developers.meta.com/vr/documentation/android-apps/) checked 2026-12-17. Use the launcher’s long-press bubble option where available. Otherwise open Nova A1 normally. Quest uses a resizable 2D activity. Head tracking or a Meta/Oculus Quest model selects headset controls. The optional Horizon v210 confirmation is only for the local language availability probe. Vosk is the only transcription engine.

Use Sprechen and permit microphone access locally. Activate again and press Sprechen. Wait for Aufnahme, then speak. Beenden finalizes, Verwerfen removes the draft and NOT-STOPP locks the panel. Collapsing the bubble or losing focus clears the draft. No send action exists.

From apps/android use the verified model from [NOVA-A1.md](../questapp/NOVA-A1.md).

```sh
./gradlew --no-daemon -PnovaStandalone=true -PnovaModel=/absolute/path/vosk-model-small-de-0.15.zip :novaapp:testDebugUnitTest :novaapp:lintDebug :novaapp:assembleDebug
bash novaapp/verify.sh
```

Debug test only. The PR build uses the runner's debug certificate. Compare its SHA-256 with the installed package before attempting any subsequent update. Stop on a conflict. Avoid uninstalling or changing certificates. Close Nova to return to the original Helper. No change to Helper data is needed. Hardware acceptance remains pending.
