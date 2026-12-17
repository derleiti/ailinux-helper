# Nova A1 • local Quest review • 2026-12-17

Base [0384ef86](https://github.com/derleiti/ailinux-helper/tree/0384ef86776ed0273a38c614e17653c432018d0e) matched local and remote master. No tracked AGENTS.md. README.md, LICENSE and NOTICE.md establish release 2.91.3 and proprietary Helper terms. PR #24 is independent. No release, installation or deployment is included.

## Reproduction on Linux

Run in apps/android with Java 17 and SDK 35. Obtain the [German archive](https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip) explicitly on the build host. The APK never downloads it. The SHA below was measured from the publisher HTTPS download, without independent publisher signature verification. Keep the archive outside Git.

```sh
./gradlew --no-daemon tasks --all
./gradlew --no-daemon -PnovaA1=true -PnovaModel=/absolute/path/vosk-model-small-de-0.15.zip :questapp:clean :questapp:testDebugUnitTest :questapp:lintDebug :questapp:assembleDebug
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug :tvapp:assembleDebug :app:lintDebug :tvapp:lintDebug
apk=questapp/build/outputs/apk/debug/questapp-debug.apk
sha256sum "$apk"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs "$apk"
"$ANDROID_HOME/build-tools/35.0.0/zipalign" -c -P 16 -v 4 "$apk"
```

Standard Quest debug was also built, tested and linted without properties. It omits Nova. CI in .github/workflows/helper-pr-ci.yml runs standard builds only. The build, platform and security workflows were checked for push, PR and tag triggers. Use a separate output copy before switching variants.

## Decision record

All sources checked 2026-12-17. Paths below are under apps/android at the base unless otherwise noted.

* settings.gradle, build.gradle, gradle/wrapper/gradle-wrapper.properties and questapp/build.gradle (blob 9fee60dedaceabfdf3f1a517036a3bc4681d198a) match the reference. AGP 8.7.3, Gradle 8.10.2, Java 17, min 29, compile/target 35. Shared app sources, tests, OkHttp 4.12.0 and Quest Shizuku 13.1.5 remain. No prior ASR or RECORD_AUDIO found in source manifests. The property selects debug sources and restricts the Quest invocation to ARM64. Do not use the test property for release tasks.
* app/src/main/java/me/ailinux/workspace/{MainActivity,HelperEdition,QuestAppRuntime,QuestShizukuSupport,WorkspaceService,StateStore,ProtocolClient,BugReporter}.java and questapp/src/main/java/me/ailinux/workspace/QuestShizukuAdapter.java establish the existing panel, permission handling, remote grants, recovery and diagnostics. An explicit non-exported activity gets its own permission and focus lifecycle. It needs no Shizuku grant. Service startup synchronously stops the panel before executor initialization. No alteration to pairing or recovery policy.
* [Meta](https://developers.meta.com/vr/documentation/android-apps/speech-recognition/) still documents v210+, English only locally, German in cloud and possible English substitution. The default recognizer is excluded. [Android](https://developer.android.com/reference/android/speech/SpeechRecognizer) on-device factory API 31, [installed model query](https://developer.android.com/reference/android/speech/RecognitionSupport) API 33. Optional main-thread capability check requires manual Horizon confirmation and API 33, no listening or listener path. It checks de-DE and en-US sequentially, then destroys the service. Only Vosk transcribes.
* [Runtime microphone](https://developer.android.com/media/platform/mediarecorder), [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord), [window flags](https://developer.android.com/reference/android/view/WindowManager.LayoutParams). Nova requires API 30 for content capture and network guards. MIC, 16 kHz, PCM16 mono client configuration checked at runtime. Actual hardware routing and system service behavior pending. A worker serializes model verification, loading and decoding. Model files only go in no-backup private storage. No audio files. The foreground session closes on pause, focus loss or stop.
* [Vosk demo](https://github.com/alphacep/vosk-android-demo/blob/master/app/build.gradle), [Vosk POM](https://repo.maven.apache.org/maven2/com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.pom) and [JNA POM](https://repo.maven.apache.org/maven2/net/java/dev/jna/jna/5.18.1/jna-5.18.1.pom) agree. Maven lists Vosk 0.3.75, while the [GitHub release feed](https://github.com/alphacep/vosk-api/releases/latest) returned v0.3.50. JNA Maven release 5.19.1 is newer than the demo and POM. Use the matched 5.18.1 AAR, [Apache option](https://github.com/java-native-access/jna/blob/5.18.1/LICENSE), with libffi notice. Vosk supplies ARM64, ARMv7, x86 and x86_64. JNA also includes armeabi and MIPS variants. ARM64 alone packaged. [Android 16 KB guidance](https://developer.android.com/guide/practices/page-sizes) applied to ZIP and ELF LOAD headers (0x4000). Runtime 16 KB device test pending.
* [Model catalog](https://alphacephei.com/vosk/models) lists small-de-0.15 as 45M, Apache 2.0, confirmed by archive COPYING. 46,499,967 bytes compressed, 95,621,761 expanded. Reserve at least 110 MB free after installation for initial extraction. Verify ZIP SHA at build and each of 15 indexed assets on extraction. No inference provider involved.

| SHA-256 | Input or output |
| --- | --- |
| b7e53c90b1f0a38456f4cd62b366ecd58803cd97cd42b06438e2c131713d5e43 | German ZIP |
| ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad | Vosk AAR |
| 7f053e3ec99e14dd71259c82c1c8a02738d64a13c31226b2acc170f3060951e0 | JNA AAR |
| d971e55b5706f2a27dd536af74a62dcd58aa0dc9285b9cf8525ff281fbfcbe38 | Linux debug APK, 67,298,194 bytes |
| 125766c26dd400e39804c7b97c36682d8a2c16caa134c58745a02aca0bd51187 | Debug certificate |
| 3d4b5c3878f1950853afbf20a8dff4907abc9c8df1d268b3f61e16dcf49d7e21 | Published v2.91.3 Quest certificate |

## Results and limits

99 Quest and 85 phone tests passed. TV unit task NO-SOURCE. Seven scripts/tests passed. Lint errors zero, warnings Quest 111, phone 91, TV 106 including hardcoded German labels and storage guidance. Reports under each module build/reports and build/test-results. Verified merged manifests, APK permissions, asset hashes, ARM64 library hashes against AARs, signature and alignment. Phone/TV have neither RECORD_AUDIO nor speech libraries. Invalid archive failed checksum. Linux extraction and deliberate cache corruption repair passed.

The app retains existing INTERNET permission. Nova has no transport, clipboard, system keyboard, content logging or automatic send. FLAG_SECURE, excluded view hierarchy, disabled save, network checks, executor and grant checks are defense in depth. The isolation predicate was tested across 64 combinations. Tests model cancellation and failures, without simulating Android hardware. Android or third-party privileged input cannot be authenticated by these checks. Real HID, capture, network transitions, crash reporting and late callback behavior need device evidence. Do not infer audio privacy from encrypted traffic.

## Hardware gate and rollback

Do not install this debug APK over the published app. Same me.ailinux.workspace.quest 2.91.3 (60), different signing identity. Before any installation verify installed package, certificate, version, Horizon build, Android API, language, microphone, storage and data-preserving rollback. Stop on conflict. No uninstall, revocation or key changes. Source rollback is to stay on master or revert the feature commit. Nothing was installed.

After separate approval for a compatible build, start offline with no active executor, control, launch, clipboard, accessibility service or Vision. Preserve existing leases. If blocked, leave the panel. Open Nova · Offline-Sprachtest. Only confirm Horizon ≥ v210 if verified. Sprechen requests permission, then Aktivieren and Sprechen start capture. Wait for Aufnahme. Beenden finalizes. Edit locally, Verwerfen clears. NOT-STOPP clears and locks. Check denial, repeated taps, focus loss, timeout, cancellation during load and recognition, and attempted remote start. Verify no capture during preview. Compare destinations and synthetic receiver outcomes without retaining content. Test ordinary Helper regression separately with grants.

Record only sentence number, correctness, ASR ms, confirmation and total ms (N/A in A1), error, anonymized evidence and test conditions. First attempts 1–20 pending. Require 16/20 exact after case, punctuation and whitespace normalization. For 1–10 require 8/10 strictly below 3000 ms. Frame-commit proxy uses last PCM block above RMS 500, up to 40 ms block duration plus unknown input buffering, noise, decode backlog and display lag. Validate actual speech end and panel visibility separately. No audio retention. A2, 30-minute lease and answer timing deferred.

## Two-APK split (Markus, 2026-12-17)

The single universal standalone APK from commit 3f89ef8 is superseded. Nova A1 ships as two separate debug test APKs sharing the same Vosk panel sources (`questapp/src/nova/java`), with platform UI, manifests and artifacts kept apart:

| APK | Module | Package | Target |
| --- | --- | --- | --- |
| Nova-A1-Android-arm64.apk | novaapp | me.ailinux.nova.a1 | Android smartphones/tablets, bubble/resizable |
| Nova-A1-Quest-arm64.apk | novaquestapp | me.ailinux.nova.a1.quest | Meta Quest 3/3S 2D panel, controller/laser |

Neither APK has the INTERNET permission; both keep RECORD_AUDIO and ACCESS_NETWORK_STATE only, the 15-second limit, private editing and all isolation gates. CI builds, tests, lints and verifies each APK separately (package, permissions, ARM64 libraries, model hashes, signature, alignment) and retains two artifacts with SHA256SUMS. The integrated opt-in Quest debug panel (`-PnovaA1=true`) is unchanged. No merge, release or installation is authorized; phone/tablet and Quest hardware acceptance remain separate pending gates.

## Whisper standalone test (Markus, 2026-12-17)

Pixel hardware test showed the small German Vosk model recognized Markus's
voice poorly; he has good experience with Whisper. The two standalone APKs
therefore replace Vosk with local whisper.cpp v1.9.6 (pinned commit
96ec4d9823e9d0211944172da35f9f29134af990, cloned in CI, not vendored) and the
bundled multilingual ggml-small-q5_1 model (190,085,487 bytes, SHA-256
ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb, downloaded
in CI from huggingface.co/ggerganov/whisper.cpp at pinned revision
5359861c739e955e79d9a303bcbc70fb988958b1 and hash-verified; no runtime
download, no INTERNET permission). Language is fixed to German with an
initial prompt naming AILinux, TriForce, ProjectSheets, Nova, Brumo and
Markus. Recording keeps the 15-second limit and isolation gates; audio is
held in RAM only, transcribed after recording ends, then wiped. The model is
copied hash-verified into no-backup storage (about 230 MB free required).
The integrated opt-in Quest panel (`-PnovaA1=true`) remains on Vosk.
Hardware gates now: recognition quality for Markus's voice, transcription
latency and battery/thermal behaviour on Pixel and Quest, bubble/panel
behaviour, audio privacy. No merge, release or installation is authorized.
