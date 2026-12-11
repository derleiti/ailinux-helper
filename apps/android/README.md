# AILinux Workspace for Android

> Current Helper release: **2.90.30**. This Android executor is part of **AILinux Helper**; new branding/protocol references should use `ailinux-helper://` while legacy `ailinux-workspace://` compatibility remains supported. Production release signing is performed with the AILinux signing identity outside Git.

Native Android companion for `https://api.ailinux.me/v1/mcp`.

- SAF `ACTION_OPEN_DOCUMENT_TREE` workspace selection with persisted URI permission.
- User-visible `specialUse` foreground service owns the MCP WebSocket.
- Same TriForce workspace lease/resume/handoff protocol as browser/Desktop helpers.
- Browser handoff uses only a 90-second one-shot ticket; durable resume credentials never enter URLs.
- Read-only or read/write capability advertisement.
- Automatic exponential reconnect while the user has explicitly enabled the executor.

## Build

Requires JDK 17 and Android SDK 35:

```bash
cd apps/android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Release automation publishes `AILinux-Workspace-latest.apk` into `releases/android/` for the backend download route.

## Live Vision frame semantics

`frame_id` identifies successful captures; `scene_id` advances when the encoded
image changes. With `after_frame_id`, `changed` indicates whether a scene
change occurred after that capture. Without it, `changed` describes the latest
capture relative to its predecessor. `stale` indicates a frame older than one
second; screenshot `fallback` is true only when returning a stale cached frame.
`vision_status` includes `encode_errors` and a sanitized `last_error` type.
Pausing preserves the cache and still allows explicitly requested screenshots.
Android 14+ captured-content resize callbacks resize the virtual display and
replace its reader; encoding uses the actual image dimensions on all versions.
