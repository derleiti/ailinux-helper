# AILinux Workspace for Android

> Release target: **2.91.2** (all editions; early stable, Quest/TV hardware limitations apply). This Android executor is part of **AILinux Helper**; new branding/protocol references should use `ailinux-helper://` while legacy `ailinux-workspace://` compatibility remains supported. Production release signing is performed with the AILinux signing identity outside Git.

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

## GitHub release selection foundation

The shared offline candidate policy keeps official stable numeric tags (e.g. `v2.91.3`)
separate from an explicitly selected `-test.N` snapshot (e.g. `v2.91.4-test.1`).
It requires a known GitHub-sideload channel, exact application ID / APK asset,
and a verified strictly newer per-edition `versionCode` supplied by the caller.
It does not authorize an install; artifact bytes and Android package/signing
identity require separate verification.

This change does **not** make a GitHub request or enable snapshot/Quest updates on
the device. The existing phone and TV catalogue calls remain unchanged; Quest
continues to require manual updates. The current public assets are offline test
fixtures, not hardcoded download targets.

## Live Vision frame semantics

`frame_id` identifies successful captures; `scene_id` advances when the encoded
image changes. With `after_frame_id`, `changed` indicates whether a scene
change occurred after that capture. Without it, `changed` describes the latest
capture relative to its predecessor. `stale` indicates a frame older than one
second; screenshot `fallback` is true only when returning a stale cached frame.
`vision_status` includes `encode_errors` and a sanitized `last_error` type.
An explicit vision_stop pauses encoding, preserves the authorized projection and
still allows explicitly requested screenshots. System virtual-display pauses are
different: capture_ready stays true, system_paused becomes true, observations
are rejected until Android resumes the same display, and HID requires new consent.
No idle or stale-frame timeout stops or reauthorizes the projection.
The foreground-service notification offers STOP DISPLAY independently of pairing.
Android can permanently revoke projection (including on lock, competing capture
or process death); only a new local OS permission dialog can restore it. The
sanitized diagnostics distinguish capture_ended, capture_os_revoked, service
destruction, explicit vision_stop and virtual-display pause/resume. Frame age
and frame-delivery age are separate; an unchanged scene may deliver no new buffers.
Android 14+ captured-content resize callbacks resize the virtual display and
replace its reader; encoding uses the actual image dimensions on all versions.

## Meta Quest 3 / 3S developer preview

`questapp` shares the existing Android Java sources and resources with the
phone and TV modules. Its distinct application ID is `me.ailinux.workspace.quest`.
It opens as a resizable 2D Horizon OS panel, not an immersive VR activity.
The preview is for developer sideloading, not Meta Horizon Store distribution.

Build and check without touching existing installs:

```sh
./gradlew :questapp:testDebugUnitTest :questapp:assembleDebug :questapp:lintDebug
```

Pair manually from the app. No automatic APK update or shared phone deep-link
handler is enabled for the preview. Screen sharing uses the same MediaProjection
implementation and requires a real OS consent token. Remote input is never
advertised without the existing user opt-in and ready Accessibility service;
Horizon OS may not expose that service through its settings. Unsupported folder
or capture pickers are reported instead of crashing. Do not modify secure
system settings to bypass consent. Termux remains device-local and SSH is an
independently authorized development connection.

### Quest app launch and runtime diagnostics

The Quest edition can share a separate, process-local app-list/launch grant.
Enable **Allow remote Quest app listing and launch** in the Helper after
pairing. The grant is revoked on explicit disconnect or process restart.
Generating a new Share ID retains the locally selected checkbox but invalidates
all old Quest launcher requests before the old connection closes.
The existing Android Accessibility grant is still required for semantic UI
observation, gestures, text and navigation. The app-only grant must never
advertise computer_input or computer_observe or enable display control.

With the separate grant, app_ops list returns visible launcher packages,
including VR launcher intents where available. Launch/focus accepts an exact
package from that list and requires an awake, interactive headset and a
resumed, visible, unlocked Helper Activity. In a Quest multi-window panel,
Android's top-resumed activity callback may identify the selected activity
without conventional window focus. Visibility or ordinary onResume alone
never authorizes launch. The top-resumed signal is not proof of the absence
of system overlays. A submitted intent does not prove that the target reached foreground;
verify on the headset. Force-stop, arbitrary URLs and automatic updates are
not part of this restricted adapter. Consent generation is captured before
queuing each request and checked again at dispatch; stale sessions and old
requests cannot reuse a renewed grant.
No shell, hidden API, secure-setting modification or global XR input injection
is used. The existing server device-control grant covers app_ops only when
that capability is advertised; display control remains separate.

With device resource sharing enabled, device_info reports Quest feature flags
and input/app-grant readiness. These are runtime feature checks, not proof of
Meta SDK binding or access to other apps. Remote compute remains the isolated
TriForce Docker sandbox, never a Quest host shell. Meta Spatial/Interaction SDK
inputs are scoped to an application's own experience; they do not supply a
system-wide remote control API.

References: https://developers.meta.com/vr/documentation/android-apps/features-overview/ ;
https://developers.meta.com/vr/documentation/android-apps/spatial-sdk/spatial-sdk-inputs-controllers/ ;
https://developer.android.com/about/versions/14/behavior-changes-14

Hardware acceptance: after granting app launch, verify app_ops list, launch a
known harmless app while the Helper panel is active, confirm foreground visually,
verify refusal for a non-active, hidden, sleeping or locked panel, revoke the grant, and ensure the old
capability is rejected. Test pairing, projection and reconnect regression.

### Native HID diagnostics (Quest)

The Quest Helper checks whether its **own application UID** can open
`/dev/uhid` or `/dev/uinput`, without registering devices or sending reports.
The result is shown by the local "Check native HID mouse / keyboard support"
button and reported under `quest_runtime.native_hid` when device metadata
is shared. An openable descriptor is not a functioning input backend.
Neither a present `/system/bin/hid` nor successful ADB shell registration
authorizes app-side input. The probe does not add permissions, use ADB, root,
change SELinux, or advertise `computer_input`. That capability still
requires the existing explicit Accessibility grant and ready service.

For stock devices that deny direct access, a separately authorized HID
peripheral (Bluetooth or USB) is a possible future backend. It must have
its own explicit setup and consent; no hidden privilege escalation or
automatic developer-shell fallback.

### Optional Shizuku diagnostic

Install and start official Shizuku using its documented ADB setup. The Quest
APK alone includes the pinned Shizuku API/provider 13.1.5 (MIT).
The protected provider uses Android INTERACT_ACROSS_USERS_FULL.
Use the local Authorize Shizuku button and approve the manager dialog.
Then use Test HID access via Shizuku. A short-lived, non-daemon UserService
accepts only a fixed read-only descriptor probe under shell UID 2000.
The UI and device_info report results; the service is removed after completion
or timeout. This does not register a device, send reports, expose a privileged
shell, or grant computer_input. Sui/root is not supported. Restart Shizuku
after device reboot. Revoke authorization in the Shizuku manager when done.

The next release requires `android-quest` as part of the complete platform matrix. Before publishing that release, verify
on an actual headset: panel launch/resizing, one-time Share ID and resume,
background/sleep behavior, MediaProjection scope and revocation, available input
capabilities, and signing/upgrade compatibility. Store distribution, if pursued,
requires a separate review of Meta's permissions and screen-sharing policies.

The Horizon OS compositor can behave differently from Android when resizing or
letterboxing a MediaProjection virtual display. Stop competing headset recording
before testing; concurrent capture is not supported. The preview does not attempt
to capture protected content or bypass operating-system restrictions. Validate
Meta's screen-sharing policies before any public distribution of the feature.

The Android CI job uploads `ailinux-helper-quest-preview` as a debug workflow
artifact. Tagged signed releases build `AILinux-Helper-<version>-android-quest.apk` with the production signer; the debug APK must never replace it. The initial Quest release uses manual installation rather than auto-update.

References:
- https://developers.meta.com/vr/documentation/android-apps/port-an-existing-app/
- https://developers.meta.com/vr/documentation/android-apps/features-overview/
- https://developers.meta.com/vr/documentation/native/native-media-projection/


### Quest virtual HID input (experimental)

The Quest edition integrates the MIT-licensed Shizuku API and Android's existing
`hid` command, in a non-daemon, ADB-shell-only UserService. No second HID app
or arbitrary shell-command interface is installed. Shizuku must be installed,
running, and explicitly authorized through its own local permission dialog.

1. Pair the Helper to the intended AI; resume the paired lease and enable Live
   Vision through the Android capture dialog.
2. In the Quest Helper, choose "Authorize Shizuku (local permission)" and
   "Allow HID control while connected", then accept the explicit local prompt.
3. The app waits for both named devices in Android InputDevice before sharing
   `computer_input`. It must not advertise Accessibility observation merely
   because HID is ready. Allow up to one heartbeat interval (5 seconds) for
   the existing durable lease's capabilities to refresh.
4. Supported actions: relative `move` with integer delta_x/delta_y up to 508
   per axis, click/double_click at current pointer, vertical scroll (detents,
   positive down, max 12), and one key with optional Ctrl/Shift/Alt. Absolute
   coordinates, semantic targets, arbitrary text, long holds, and system
   navigation actions are not supported. An active Quest HID session takes
   precedence over Accessibility for input; unsupported commands fail rather
   than falling back to another authorization path. Keyboard layout remains OS-defined.
   Use Live Vision to verify each input; successful submission does not prove
   that the intended VR surface reacted.
5. The separate process-local HID session is never persisted. RC8 has no
   fixed ten-minute deadline: consent lasts while the same acknowledged
   Helper connection remains active, the device stays unlocked, and display
   and Shizuku authorization remain valid. Calling vision_stop revokes HID;
   vision_start cannot restore consent, only eligibility for a new local grant. Stop it in the Helper or with
   STOP HID in the Quest Helper notification, or disconnect. Screen off/lock,
   grant revocation, transport detach/failure and Shizuku loss end consent.
   A five-second independent service watchdog removes stale HID devices;
   a twenty-second server-message freshness check also fences silent
   connections. After a silence, the client requests a fresh share acknowledgement
   on an attached lease; a new local approval is still required. A correlated,
   ordinary JSON-RPC request error does not revoke a healthy session; transport,
   credential and authorization failures remain fail-closed.
   Old consent dialogs cannot authorize a different connection.
   A reconnection or new Share ID requires fresh local HID consent. No held buttons/keys across commands. Root service
   identity, arbitrary paths, raw report injection and remote authorization
   are rejected.

Hardware compatibility of the Shizuku UserService and XR pointer routing
must be tested before treating this candidate as production-ready. Never
grant Shizuku permission by ADB or enable HID remotely.


### Android / TV / Quest share lifecycle (RC7 and later)

Settings are stored immediately. Folder, write preference, clipboard,
resource advertisement, local accessibility permission and Quest launch
selection do not create or rotate an ID. The user can authorize screen
capture before connecting: a local MediaProjection foreground service
may exist without any paired executor.

- **Generate new Share ID** is the only path that explicitly arms ticket
  creation. The encrypted pending ID is copyable directly after the backend
  acknowledges that its helper is registered, with no manual Reconnect step.
  The UI distinguishes generating, verifying, server-confirmed fresh,
  consumed and expired/invalid IDs. A rejected pre-handshake transport ticket
  triggers at most four re-exchanges of the existing credential, never a new
  Join ID. Copy is disabled for unverified and expired IDs.
- A successful claim automatically migrates the initial one-time socket to
  the durable resume credential, with no second ID and no manual reconnect.
  Changes on an established resumed socket update its capability manifest
  in place. Changes during the initial registration are deferred, or resume
  the same pending lease once the server supplies its durable credential.
- **Reconnect existing share** resumes only existing credentials. No
  automatic ticket generation after a failed resume, app restart, permission
  change, or recovery. Async ticket callbacks from an invalidated attempt
  cannot overwrite a newer pairing.
- MediaProjection belongs to its own foreground-service lifecycle. Pair
  rotation and transport refresh do not stop it or demote the foreground
  service type. If Android itself revokes capture, the app shows that a new
  system authorization is required instead of displaying a false active
  checkbox. A process restart or APK update still requires new system
  MediaProjection consent; the OS does not allow replaying old consent.
- An existing backend read-only lease cannot silently escalate to write.
  The local preference is saved; explicitly generate a fresh share when
  you intentionally want a write-capable lease. Rotating a pairing also
  ends the temporary Shizuku HID control session, so a different AI cannot
  inherit an active input grant. Shizuku authorization remains separate.

Regression tests cover explicit generation, stale callbacks, initial
claim migration, deferred refresh and ID visibility before registration.
Physical Android and Quest capture/rotation tests are still required.

### Android pairing reliability and diagnostics

The pairing status is shown directly beside the Share ID and is refreshed
from the running foreground service when the activity resumes. An initial
registration is not reported as ready until the server supplies a durable
resume credential. Incomplete acknowledgements retry the existing pending
share rather than exposing an unusable code. Pairing credentials are kept
in the encrypted local store, not sent in notifications or state broadcasts.
Credential replacement and removal are committed together under a single
process-wide lock. TV uses the same acknowledged-ID and projection lifecycle.

The GitHub workflow retains Android and TV debug APKs for developer tests.
These are not production update packages and must not be published in the
stable Helper download catalog. A tagged production update must retain the
established production signing certificate and pass the platform manifest
and package checks. System security warnings must be investigated through
Android's supported review and distribution processes.

### Stable release backlog

- P1: Guided local HID hardware wizard with sanitized JSON test report (no credentials or screen images).
- P1: Review each candidate against the regression checklist; owner approves merge and release.
- P2: Maintain separate hardware validation matrix for Pixel/Android, Quest 3, Quest 3S, Android TV and Linux desktop. No platform is promoted solely from another platform's test result.

The local health log records frame age, advertised capabilities and acknowledged lease state every five minutes during a connected session. A periodic manifest refresh reconciles the existing lease without creating a Share ID. This is not a server-side readback of the lease. The QR contains only the currently verified one-time Share ID and is generated locally.

#### QR dependency and validation

ZXing Core 3.5.3 is pinned, Apache-2.0, and has no additional runtime dependencies in its Maven POM. License and notices are packaged in all three native APKs. `ShareQr` only accepts in-memory text and produces a bitmap; no network or remote QR service is used. Unit tests round-trip a noncredential fixture. The periodic refresh test models the local decision, not a production server fault injection. Full proof of lease repair requires controlled server readback and hardware testing.

#### Share ID registration progress

The phone, Quest and TV display an indeterminate spinner and actual elapsed monotonic time while registration is pending. Generate and Reconnect are disabled until the current attempt reaches a terminal state. The user can cancel an in-flight registration without stopping MediaProjection or deleting saved credentials; explicit Reconnect retries saved credentials. No fixed timeout or success estimate is shown, and the pairing ticket remains one-time and server-confirmed. The cancellation action ignores an already-ready lease.

### Quest hardware acceptance and capability diagnostics

First verify the installed package version, not just the release filename. The
public download catalog may still reference an older release while an RC is
being evaluated. Pair the intended AI once and wait for the durable connection
ACK, authorize Live Vision and Shizuku, then locally approve virtual HID.
Generating a new Share ID after approving HID invalidates the old connection
and its consent. It must not be used as a capability refresh.

The Quest panel reports the specific missing prerequisite, elapsed authorized
session time, last announcement and local capabilities separately from the
server ACK. The current backend ACK does not include a capability readback;
the AI must check its own lease. A local HID state change schedules immediate
manifest refresh; while an authorized HID session is active, a bounded
15-second refresh reconciles the same paired lease without minting an ID.
A server revocation, expired consent, lost vision or lock cannot be healed by
re-announcing permission. Launcher permission remains separate from HID;
Accessibility observation is never implied by virtual HID.

Acceptance sequence (use a disposable test screen and no sensitive text):
1. Verify installed version and connected lease, with Vision active.
2. Start local HID only after pairing; confirm both virtual devices registered.
3. AI checks computer_input in its actual lease. If absent, compare
   quest_hid_state, quest_share_sent, quest_share_ack and the AI lease; use
   Refresh capabilities (same lease), never a new ID.
4. Relative move, click, vertical detents, individual keys. Each must produce
   the intended visible effect; input_submitted is not foreground verification.
5. Keep the same authorized connection for ten minutes, then use STOP HID.
   Verify the capability disappears and subsequent input is rejected.
6. Reconnect or rotate the share, verify that fresh local HID consent is required.

Logs contain action names and readiness/announcement states only, not text,
key payloads, Share IDs or tokens.

#### Quest drag (HID mouse hold)

The Quest-only `quest_hid_drag` capability marker is advertised with
`computer_input` only during an authorized, verified virtual HID session.
It is not a new authorization or a callable tool. The MCP action schema
must also support `mouse_down` and `mouse_up`; until the matching
TriForce interface is deployed and rediscovered, new actions are not
available to agents using the old schema.

Position the pointer with relative `move`, then use `mouse_down` with
one button, one or more bounded relative `move` calls, and `mouse_up`
with the same button. Do not send absolute coordinates. The mouse button
bit is kept across every report chunk; click, wheel and keyboard are
rejected during a hold. A release bypasses the normal rate limit.
The hold releases after 10 seconds without nonzero movement or 30 seconds
total (watchdog polling at one second); this does not set a duration limit
on the authorized HID session. Stop HID, disconnect, lock or loss of Vision
revokes the HID session. The service attempts fixed neutral mouse/keyboard
reports and removes the UHID devices; independent heartbeat and process
termination are fallbacks. A report submission is not proof of compositor
behavior.

Hardware acceptance: position at an actual panel resize handle, down,
move toward the panel center, up; confirm visible size change and
`held_mouse_buttons=0`. Then repeat with a movable panel handle and
confirm position change. While holding in a disposable panel, test explicit
STOP HID, network interruption, Vision stop and idle timeout individually.
For revoked sessions verify later input is rejected, the mouse is not held
and the virtual devices disappear; for idle timeout verify the mouse is
released while the session stays active. Observe actual results in Vision.
The `quest_hid_input` and `quest_hid_drag` logs expose only action/status
and held mask, never typed text, credentials, or key payloads.
Horizon OS may reject system panel resize or move via a virtual HID pointer;
this is not assumed to work. Current Quest launcher supports list/launch/
focus only, no supported general-purpose window resize API has been
verified. Do not bypass the compositor or invoke hidden privileged APIs.
