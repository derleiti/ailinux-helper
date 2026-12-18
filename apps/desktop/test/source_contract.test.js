'use strict';

const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const assert = require('node:assert/strict');

const source = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');

test('renderer is isolated from Node and keeps background timers active', () => {
  assert.match(source, /nodeIntegration:\s*false/);
  assert.match(source, /contextIsolation:\s*true/);
  assert.match(source, /sandbox:\s*true/);
  assert.match(source, /backgroundThrottling:\s*false/);
});

test('workspace browser uses a persistent profile and app suspension blocker', () => {
  assert.match(source, /persist:ailinux-workspace/);
  assert.match(source, /prevent-app-suspension/);
});

test('filesystem permission is restricted to the trusted origin', () => {
  assert.match(source, /'fileSystem'/);
  assert.match(source, /https:\/\/api\.ailinux\.me\/v1\/mcp/);
  assert.match(source, /isTrustedDocument/);
});

test('external navigation and popups are denied', () => {
  assert.match(source, /setWindowOpenHandler\(\(\) => \(\{ action: 'deny' \}\)\)/);
  assert.match(source, /will-navigate/);
  assert.match(source, /will-redirect/);
});

test('closing the window hides it instead of stopping the executor', () => {
  assert.match(source, /event\.preventDefault\(\)/);
  assert.match(source, /window\.hide\(\)/);
  assert.match(source, /Quit AILinux Helper/);
});


test('desktop helper identifies platform and keeps a clean tray lifecycle', () => {
  assert.match(source, /PLATFORM_LABEL/);
  assert.match(source, /Open AILinux Helper/);
  assert.match(source, /Reconnect workspace/);
  assert.match(source, /Quit AILinux Helper/);
});


test('trusted MCP origin can write clipboard and request wake lock', () => {
  assert.match(source, /clipboard-sanitized-write/);
  assert.match(source, /screen-wake-lock/);
  assert.match(source, /trustedPermissions\.has\(permission\) && isTrustedDocument/);
});


test('desktop tray exposes connection status and notifications', () => {
  assert.match(source, /Status: \${connectionState}/);
  assert.match(source, /pollConnectionState/);
  assert.match(source, /new Notification/);
  assert.match(source, /setInterval\(pollConnectionState, 4000\)/);
});

test('desktop helper ships and loads the branded tray icon', () => {
  assert.match(source, /nativeImage\.createFromPath/);
  assert.match(source, /assets\/desktop\/icon\.png/);
});


test('desktop helper exposes device MCP capabilities through an isolated preload bridge', () => {
  assert.match(source, /preload:\s*path\.join\(__dirname, 'preload\.js'\)/);
  assert.match(source, /ailinux-helper:get-capabilities/);
  assert.match(source, /Share clipboard read/);
  assert.match(source, /Share clipboard write/);
  assert.match(source, /Share screen observation/);
  assert.match(source, /computer_click:\s*false/);
  assert.match(source, /computer_type:\s*false/);
});

test('native helper IPC rejects untrusted renderer origins', () => {
  assert.match(source, /assertTrustedIpc/);
  assert.match(source, /isTrustedDocument\(senderUrl\)/);
});

test('android helper keeps rejected Share ID visible and never silently rotates it', () => {
  const protocol = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'ProtocolClient.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'StateStore.java'), 'utf8');
  assert.match(protocol, /pairingCredentialRejected\(int code\).*code==4003\|\|code==4403/s);
  assert.match(protocol, /Share ID invalid or expired · tap Generate new Share ID/);
  const closing = protocol.match(/onClosing\(WebSocket socket,int code,String reason\)[\s\S]*?@Override public void onClosed/)?.[0] || '';
  assert.doesNotMatch(closing, /clearPairCode/);
  assert.doesNotMatch(closing, /createPairTicket/);
  assert.match(stateStore, /void clearPairCode\(\).*remove\("pair_code"\)/s);
  assert.doesNotMatch(stateStore.match(/void clearPairCode\(\).*?\}/s)?.[0] || '', /resume_token/);
});


test('desktop helper provides native context-menu copy paste and select-all actions', () => {
  assert.match(source, /webContents\.on\('context-menu'/);
  assert.match(source, /role:\s*'copy'/);
  assert.match(source, /role:\s*'paste'/);
  assert.match(source, /role:\s*'selectAll'/);
});

test('desktop pair-code copy uses trusted local UI clipboard bridge without enabling MCP clipboard sharing', () => {
  const preload = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  assert.match(source, /ailinux-helper:ui-clipboard-write/);
  assert.match(preload, /uiClipboardWrite/);
  assert.match(source, /ailinuxNativeCopy/);
  const handler = source.match(/ipcMain\.handle\('ailinux-helper:ui-clipboard-write'[\s\S]*?\n  \}\);/)?.[0] || '';
  assert.match(handler, /assertTrustedIpc/);
  assert.doesNotMatch(handler, /deviceShare\.clipboardWrite/);
});

test('android pairing UI is helper-first and has no manual inbound code action', () => {
  const activity = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'MainActivity.java'), 'utf8');
  assert.match(activity, /Choose your settings first, then Generate new Share ID once/);
  assert.match(activity, /Copy Share ID/);
  assert.doesNotMatch(activity, /Button paste=button/);
  assert.match(activity, /pair\.setFocusable\(false\)/);
});


test('android folder changes rebind the live share while fresh pairing stays explicit', () => {
  const activity = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'MainActivity.java'), 'utf8');
  const service = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'WorkspaceService.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'StateStore.java'), 'utf8');
  const protocol = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'ProtocolClient.java'), 'utf8');
  assert.match(activity, /Generate new Share ID/);
  assert.match(activity, /beginFreshPairing/);
  assert.match(activity, /showPairCode\("",true\)/);
  assert.match(activity, /state\.setTree\(uri\);refresh\(\);rebindShare\("Workspace selection saved"\)/);
  assert.match(activity, /setAction\(WorkspaceService\.ACTION_REFRESH_SHARE\)/);
  assert.match(activity, /setAction\(WorkspaceService\.ACTION_NEW_PAIR\)/);
  assert.match(activity, /if\(WorkspaceService\.isActive\(\)\)/);
  assert.match(activity, /Stop sharing workspace/);
  assert.match(activity, /ACTION_RECONNECT/);
  assert.match(service, /ACTION_NEW_PAIR/);
  assert.match(service, /ACTION_REFRESH_SHARE\.equals\(action\)\)\{\s*client\.refreshShare\(\)/);
  assert.match(service, /if\(state\.executorWanted\(\)\)client\.startOrRefresh\(\)/);
  assert.match(service, /boolean fresh=ACTION_NEW_PAIR\.equals\(action\)/);
  assert.match(service, /if\(fresh\)\{\s*client\.startNewPairing\(\)/);
  assert.match(protocol, /QuestAppRuntime\.rotatePairing\(\(\)->stop\(true\)\)/);
  const setTree = stateStore.match(/boolean setTree\(Uri uri\)[\s\S]*?return changed;\s*\}/)?.[0] || '';
  assert.match(setTree, /putString\("tree_uri", next\)/);
  assert.doesNotMatch(setTree, /pair_code|resume_token/);
  assert.match(protocol, /if\(revoke\)\{handoffCode="";state\.clearCredentials\(\);listener\.onPairCode\(""\);\}/);
  assert.match(protocol, /listener\.onPairCode\(""\)/);
});

test('desktop helper exposes a separately released native shell bridge', () => {
  const preload = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  assert.match(source, /require\('\.\/shell_backends'\)/);
  assert.match(source, /ipcMain\.handle\('ailinux:shell-status'/);
  assert.match(source, /ipcMain\.handle\('ailinux:shell-backend'/);
  assert.match(source, /ipcMain\.handle\('ailinux:shell-release'/);
  assert.match(source, /ipcMain\.handle\('ailinux:shell-revoke'/);
  assert.match(source, /ipcMain\.handle\('ailinux:shell-run'/);
  assert.match(source, /dialog\.showMessageBox/);
  assert.match(source, /dialog\.showOpenDialog/);
  assert.match(preload, /exposeInMainWorld\('ailinuxNative'/);
  assert.match(preload, /setShellBackend/);
  assert.match(preload, /releaseShell/);
  assert.match(preload, /revokeShell/);
  assert.match(preload, /runShell/);
});

test('android Termux remains device-local and is never advertised as a public share tool', () => {
  const root = path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main');
  const protocol = fs.readFileSync(path.join(root, 'java', 'me', 'ailinux', 'workspace', 'ProtocolClient.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(root, 'java', 'me', 'ailinux', 'workspace', 'StateStore.java'), 'utf8');
  const activity = fs.readFileSync(path.join(root, 'java', 'me', 'ailinux', 'workspace', 'MainActivity.java'), 'utf8');
  const manifest = fs.readFileSync(path.join(root, 'AndroidManifest.xml'), 'utf8');
  const termux = fs.readFileSync(path.join(root, 'java', 'me', 'ailinux', 'workspace', 'TermuxShell.java'), 'utf8');
  assert.doesNotMatch(protocol, /out\.put\("shell"\)/);
  assert.doesNotMatch(protocol, /case"shell"/);
  assert.match(stateStore, /setShellReleased/);
  assert.match(activity, /not shared to AI/);
  assert.match(manifest, /com\.termux\.permission\.RUN_COMMAND/);
  assert.match(manifest, /<package android:name="com\.termux"/);
  assert.match(termux, /terminal not released by the user/);
  assert.match(termux, /RUN_COMMAND_WORKDIR/);
});

test('android share profile supports native-only resource advertisement and remote compute preference', () => {
  const root = path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace');
  const protocol = fs.readFileSync(path.join(root, 'ProtocolClient.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(root, 'StateStore.java'), 'utf8');
  const activity = fs.readFileSync(path.join(root, 'MainActivity.java'), 'utf8');
  assert.match(protocol, /Uri tree=state\.tree\(\)/);
  assert.match(protocol, /if\(tree!=null\)\{\s*try\{workspace=new SafWorkspace/);
  assert.match(protocol, /if\(workspace!=null\)\{for\(int i=0;i<readCaps\.length\(\);i\+\+\)/);
  for (const cap of ['workspace_info','file_read','file_tree','code_read','code_tree','code_search','code_grep','file_ops']) assert.ok(protocol.includes(`.put("${cap}")`), `missing Android read capability: ${cap}`);
  for (const cap of ['file_edit','directory_create','workspace_clear','code_edit']) assert.ok(protocol.includes(`.put("${cap}")`), `missing Android write capability: ${cap}`);
  assert.match(protocol, /state\.resourceAdvertise\(\)/);
  assert.match(protocol, /resources\.put\("inventory",deviceResources\(\)\)/);
  assert.match(protocol, /remote_requested/);
  assert.match(protocol, /if\(state\.remoteCompute\(\)\)out\.put\("compute_execute"\)/);
  assert.match(protocol, /put\("runtime","triforce_docker"\)/);
  assert.match(protocol, /put\("internet","public_only"\)/);
  assert.match(protocol, /put\("workspace_path","~\/workspace"\)/);
  assert.match(activity, /Request isolated TriForce Docker sandbox/);
  assert.match(protocol, /workspace==null\?"off":selectedWorkspaceMode/);
  assert.match(stateStore, /resource_advertise/);
  assert.match(stateStore, /remote_compute/);
  assert.match(stateStore, /visibility/);
  assert.match(activity, /Advertise device CPU \/ RAM metadata/);
  assert.match(activity, /Request isolated TriForce Docker sandbox/);
});

test('desktop package explicitly ships the shell backend module', () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'package.json'), 'utf8'));
  assert.ok(pkg.build.files.includes('shell_backends.js'));
});

test('android Termux result callback is mutable on Android 12 plus', () => {
  const termux = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'TermuxShell.java'), 'utf8');
  assert.match(termux, /Build\.VERSION\.SDK_INT >= Build\.VERSION_CODES\.S/);
  assert.match(termux, /pendingFlags \|= PendingIntent\.FLAG_MUTABLE/);
  assert.doesNotMatch(termux, /PendingIntent\.FLAG_IMMUTABLE/);
  assert.match(termux, /getBundleExtra\("result"\)/);
});

test('docker control is trusted-IPC gated and locally confirmed', () => {
  // Status is read-only and may be polled; mutating actions must additionally
  // pass a local confirmation dialog, so a page cannot act on its own.
  assert.match(source, /ipcMain\.handle\('ailinux-helper:docker-status'/);
  for (const channel of ['docker-service', 'docker-install']) {
    const handler = source.split(`ipcMain.handle('ailinux-helper:${channel}'`)[1] || '';
    const body = handler.split('});')[0];
    assert.match(body, /assertTrustedIpc\(event\)/, `${channel} must assert trusted IPC`);
    assert.match(body, /confirmPrivilegedAction/, `${channel} must ask for local confirmation`);
  }
});

test('compute is advertised only when docker is released, never by default', () => {
  assert.match(source, /computeAdvertise:\s*false/);
  assert.match(source, /deviceShare\.computeAdvertise && dockerReleased/);
  assert.match(source, /if \(deviceShare\.computeAdvertise && !shellBackends\.backendAvailable\('docker'\)\[0\]\) deviceShare\.computeAdvertise = false;/);
});

test('every device share flag defaults to off', () => {
  const block = source.split('let deviceShare = {')[1].split('};')[0];
  const flags = block.match(/(\w+):\s*(true|false)/g) || [];
  assert.ok(flags.length >= 6, 'expected at least six share flags');
  for (const flag of flags) assert.match(flag, /:\s*false$/, `share flag must default off: ${flag}`);
});


test('typed local service control exposes only allowlisted service operations', () => {
  const runtime = fs.readFileSync(path.join(__dirname, '..', 'service_runtime.js'), 'utf8');
  const main = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const preload = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  for (const unit of ['ailinux-workspace-browser.service', 'triforce.service', 'ollama.service']) assert.match(runtime, new RegExp(unit.replace('.', '\\.')));
  assert.match(runtime, /ACTIONS = Object\.freeze\(\['start', 'stop', 'restart'\]\)/);
  assert.match(main, /ailinux-helper:service-list/);
  assert.match(main, /ailinux-helper:service-action/);
  assert.match(main, /unsupported typed service operation/);
  assert.match(preload, /serviceList:/);
  assert.match(preload, /serviceAction:/);
});

test('android vision and clipboard shares are explicit opt-in capabilities', () => {
  const root = path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main');
  const javaRoot = path.join(root, 'java', 'me', 'ailinux', 'workspace');
  const protocol = fs.readFileSync(path.join(javaRoot, 'ProtocolClient.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(javaRoot, 'StateStore.java'), 'utf8');
  const activity = fs.readFileSync(path.join(javaRoot, 'MainActivity.java'), 'utf8');
  const manifest = fs.readFileSync(path.join(root, 'AndroidManifest.xml'), 'utf8');
  const capture = fs.readFileSync(path.join(javaRoot, 'ScreenCapture.java'), 'utf8');

  for (const cap of ['computer_observe', 'computer_screenshot', 'vision_start', 'vision_status', 'vision_observe', 'vision_stop', 'clipboard_read', 'clipboard_write']) {
    assert.ok(protocol.includes(`out.put("${cap}")`) || protocol.includes(`.put("${cap}")`), `missing Android native capability: ${cap}`);
  }
  assert.match(protocol, /state\.screenObserve\(\).*screenCapture\.isReady\(\)/);
  assert.match(protocol, /state\.clipboardRead\(\)/);
  assert.match(protocol, /state\.clipboardWrite\(\)/);
  assert.match(protocol, /case"computer_observe"/);
  assert.match(protocol, /case"computer_screenshot"/);
  assert.match(protocol, /case"vision_observe"/);
  assert.match(protocol, /screenCapture\.observe\(args\)/);
  assert.match(protocol, /case"clipboard_read"/);
  assert.match(protocol, /case"clipboard_write"/);
  assert.match(protocol, /new JSONObject\(\)\.put\("type","image"\).*put\("mimeType",mime\)/);
  assert.match(protocol, /structured\.remove\("data"\)/);

  assert.match(stateStore, /static volatile boolean screenObserveSession = false/);
  assert.doesNotMatch(stateStore, /putBoolean\("screen_observe"/);
  assert.match(stateStore, /clipboard_read/);
  assert.match(stateStore, /clipboard_write/);
  assert.match(activity, /Share display \/ vision observation/);
  assert.match(activity, /Share clipboard read/);
  assert.match(activity, /Share clipboard write/);
  assert.match(activity, /createScreenCaptureIntent/);
  assert.match(manifest, /FOREGROUND_SERVICE_MEDIA_PROJECTION/);
  assert.match(manifest, /specialUse\|mediaProjection/);
  assert.match(capture, /MediaProjectionManager/);
  assert.match(capture, /ImageReader\.newInstance/);
  assert.match(capture, /Bitmap\.CompressFormat\.JPEG/);
  assert.match(capture, /DEFAULT_IDLE_FPS = 2\.0/);
  assert.match(capture, /DEFAULT_ACTIVE_FPS = 10\.0/);
  assert.match(capture, /frameId/);
  assert.match(capture, /sceneId/);
  assert.match(capture, /Base64\.NO_WRAP/);
});

test('android display projection callbacks cannot revoke a replacement projection', () => {
  const capture = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'ScreenCapture.java'), 'utf8');
  assert.match(capture, /final MediaProjection ownedProjection = next/);
  assert.match(capture, /if \(projection != ownedProjection\) return/);
  assert.match(capture, /thread\.quitSafely\(\)/);
});


test('desktop compute is advertised through explicit compute_execute and never shell', () => {
  const capabilityHandler = (source.split("ipcMain.handle('ailinux-helper:get-capabilities'")[1] || '').split("ipcMain.handle('ailinux-helper:get-share-profile'")[0] || '';
  assert.match(capabilityHandler, /compute_execute:\s*publicShareProfile\(\)\.compute\.advertise/);
  assert.doesNotMatch(capabilityHandler, /\bshell:\s*publicShareProfile\(\)\.compute\.advertise/);
  assert.match(source, /deviceShare\.computeAdvertise && dockerReleased/);
});


test('desktop compute advertises bounded docker capacity without claiming host GPU access', () => {
  assert.match(source, /function computeResourceDescriptor/);
  assert.match(source, /AILINUX_SHELL_DOCKER_CPUS/);
  assert.match(source, /AILINUX_SHELL_DOCKER_MEMORY/);
  assert.match(source, /max_concurrent:\s*1/);
  assert.match(source, /capabilities:\s*\['container'\]/);
  assert.match(source, /gpu:\s*''/);
  assert.match(source, /vram_mb:\s*0/);
});

test('android SAF preserves requested filenames without text/plain suffix rewriting', () => {
  const source = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/SafWorkspace.java'), 'utf8');
  assert.match(source, /static String mimeForName\(String name\)/);
  assert.match(source, /application\/octet-stream/);
  assert.match(source, /createFile\(mimeForName\(parts\[i\]\), parts\[i\]\)/);
  assert.doesNotMatch(source, /createFile\("text\/plain", parts\[i\]\)/);
});


test('android helper reconnects on server initiated websocket close', () => {
  const source = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  assert.match(source, /onClosing\(WebSocket socket,int code,String reason\)/);
  assert.match(source, /scheduleReconnect\(\"Server disconnected \(\"\+code\+\"\)\"\)/);
  assert.match(source, /socket\.close\(code,reason\)/);
});

test('android remote control is accessibility-gated and fail-closed', () => {
  const root = path.join(__dirname, '../../android/app/src/main');
  const manifest = fs.readFileSync(path.join(root, 'AndroidManifest.xml'), 'utf8');
  const protocol = fs.readFileSync(path.join(root, 'java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  const state = fs.readFileSync(path.join(root, 'java/me/ailinux/workspace/StateStore.java'), 'utf8');
  const control = fs.readFileSync(path.join(root, 'java/me/ailinux/workspace/DeviceControlService.java'), 'utf8');
  assert.match(manifest, /\.DeviceControlService/);
  assert.match(manifest, /android\.permission\.BIND_ACCESSIBILITY_SERVICE/);
  assert.match(protocol, /state\.computerControl\(\)&&DeviceControlService\.isReady\(\)/);
  assert.match(protocol, /\.put\("computer_input"\)/);
  assert.match(protocol, /case"computer_input"/);
  assert.match(state, /prefs\.getBoolean\("computer_control", false\)/);
  for (const action of ['tap', 'long_press', 'swipe', 'wake', 'wake_screen', 'type', 'back', 'home', 'recents', 'notifications']) {
    assert.match(control, new RegExp('"' + action + '"'));
  }
  assert.match(control, /coordinateAlias\(args, "x", "x1"/);
  assert.match(control, /coordinateAlias\(args, "y", "y1"/);
  assert.match(control, /put\("interactive", display\.optBoolean\("interactive", true\)\)/);
  assert.match(control, /put\("keyguard_locked", display\.optBoolean\("keyguard_locked", false\)\)/);
  assert.doesNotMatch(control, /Runtime\.getRuntime|ProcessBuilder|Termux|\/bin\/sh/);
});

test('android TV control tolerates Leanback and Compose accessibility metadata gaps', () => {
  const control = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/DeviceControlService.java'), 'utf8');
  assert.match(control, /case "key"/);
  assert.match(control, /case "DPAD_CENTER"/);
  assert.match(control, /performAction\(AccessibilityNodeInfo\.ACTION_CLICK\)/);
  assert.match(control, /performAction\(AccessibilityNodeInfo\.ACTION_SELECT\)/);
  assert.match(control, /spatialFocusCandidate/);
  assert.match(control, /ACTION_ACCESSIBILITY_FOCUS/);
  assert.match(control, /center_gesture/);
  assert.match(control, /invoke_strategy/);
  assert.match(control, /focus_strategy/);
  assert.doesNotMatch(control, /current\.isClickable\(\) && current\.performAction/);
});

test('android TV remote profile covers the physical Vodafone remote safely', () => {
  const control = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/DeviceControlService.java'), 'utf8');
  for (const key of ['EXIT','TV','MENU','GUIDE','SEARCH','VOLUME_UP','VOLUME_DOWN','MUTE','CHANNEL_UP','CHANNEL_DOWN','MEDIA_PLAY_PAUSE','MEDIA_REWIND','MEDIA_FAST_FORWARD','RECORD','PROG_RED','PROG_GREEN','PROG_YELLOW','PROG_BLUE']) {
    assert.match(control, new RegExp('\\"' + key + '\\"'));
  }
  assert.match(control, /adjustStreamVolume/);
  assert.match(control, /dispatchMediaKeyEvent/);
  assert.match(control, /remote_strategy/);
  assert.match(control, /exit_back_chain|exit_to_live_tv/);
  assert.match(control, /com\.vodafone\.vtv\.avsb/);
});

test('android display control grant mirrors actual accessibility readiness', () => {
  const protocol = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  assert.match(protocol, /boolean controlRequested=state\.computerControl\(\)/);
  assert.match(protocol, /boolean accessibilityReady=DeviceControlService\.isReady\(\)/);
  assert.match(protocol, /boolean access=state\.computerControl\(\)&&DeviceControlService\.isReady\(\)/);
  assert.match(protocol, /nativeShareProfile\(access,hid,display\)/);
  assert.match(protocol, /boolean control=accessibilityControl\|\|hidReady/);
  assert.match(protocol, /private boolean hidReady\(\)\{return state\.screenObserve\(\)&&screenCapture!=null&&screenCapture\.isVisionActive\(\)&&QuestShizukuSupport\.hidReady\(\);\}/);
  assert.match(protocol, /put\("accessibility_ready",accessibilityReady\)/);
  assert.match(protocol, /put\("control",control\)/);
});


test('desktop live vision keeps one display-media stream instead of reopening the Wayland portal per frame', () => {
  const pkg = fs.readFileSync(path.join(__dirname, '..', 'package.json'), 'utf8');
  const live = fs.readFileSync(path.join(__dirname, '..', 'live_vision.js'), 'utf8');
  assert.match(pkg, /live_vision\.js/);
  assert.match(live, /class DesktopLiveVision/);
  assert.match(live, /idleFps: 2/);
  assert.match(live, /activeFps: 10/);
  assert.match(live, /getDisplayMedia/);
  assert.match(live, /setDisplayMediaRequestHandler/);
  assert.match(live, /useSystemPicker:\s*process\.platform === 'darwin'/);
  assert.match(live, /XDG[\s\S]*ScreenCast[\s\S]*PipeWire/);
  assert.match(live, /window\.__ailinuxStream/);
  assert.match(live, /toDataURL\('image\/jpeg'/);
  assert.match(live, /this\.active = false;[\s\S]*capture_error/);
  assert.match(live, /frameId/);
});

test('desktop Wayland control ships an XDG RemoteDesktop portal adapter and advertises computer_input when available', () => {
  const pkg = fs.readFileSync(path.join(__dirname, '..', 'package.json'), 'utf8');
  const runtime = fs.readFileSync(path.join(__dirname, '..', 'portable_runtime.js'), 'utf8');
  const portal = fs.readFileSync(path.join(__dirname, '..', 'linux_portal_input.py'), 'utf8');
  assert.match(pkg, /linux_portal_input\.py/);
  assert.match(runtime, /xdg-remote-desktop-portal/);
  assert.match(runtime, /portalComputerInput/);
  assert.match(portal, /org\.freedesktop\.portal\.RemoteDesktop/);
  assert.match(portal, /NotifyPointerMotion/);
  assert.match(portal, /NotifyPointerButton/);
  assert.match(portal, /NotifyKeyboardKeysym/);
});


test('android workspace credentials stay out of websocket URLs and device identity is persistent', () => {
  const root = path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace');
  const protocol = fs.readFileSync(path.join(root, 'ProtocolClient.java'), 'utf8');
  const stateStore = fs.readFileSync(path.join(root, 'StateStore.java'), 'utf8');
  const start = protocol.indexOf('private void openSocket(String key,String code,boolean resumed)');
  const end = protocol.indexOf('@Override public synchronized void onOpen', start);
  assert.ok(start >= 0 && end > start, 'socket implementation missing');
  const socket = start >= 0 && end > start ? protocol.slice(start, end) : '';
  assert.doesNotMatch(socket, /[?&](?:pair_code|handoff_code)=/);
  assert.match(socket, /X-AILinux-Socket-Ticket/);
  assert.match(socket, /X-AILinux-Handoff-Code/);
  assert.doesNotMatch(socket, /X-AILinux-Pair-Code/);
  assert.match(socket, /X-AILinux-Machine-Id/);
  assert.match(socket, /state\.machineId\(\)/);
  assert.match(stateStore, /String machineId\(\)/);
  assert.match(stateStore, /UUID\.randomUUID\(\)/);
  assert.match(stateStore, /putString\("machine_id", value\)/);
});


test('browser and android exchange durable workspace credentials for one-shot socket tickets', () => {
  const web = fs.readFileSync(path.join(__dirname, '..', '..', 'web', 'app.js'), 'utf8');
  const protocol = fs.readFileSync(path.join(__dirname, '..', '..', 'android', 'app', 'src', 'main', 'java', 'me', 'ailinux', 'workspace', 'ProtocolClient.java'), 'utf8');
  assert.match(web, /\/v1\/mcp\/workspace\/socket-ticket/);
  assert.match(web, /\/v1\/mcp\/workspace\/resume-ticket/);
  assert.match(web, /ailinux-ticket\./);
  assert.match(web, /PAIR_EXPIRED/);
  assert.match(web, /scheduleReconnect\(\)/);
  assert.match(protocol, /\/v1\/mcp\/workspace\/socket-ticket/);
  assert.match(protocol, /optString\("socket_ticket",payload\.optString\("pair_code",""\)\)/);
  assert.match(protocol, /X-AILinux-Socket-Ticket/);
  const socket = protocol.match(/private void openSocket[\s\S]*?@Override public synchronized void onOpen/)?.[0];
  assert.ok(socket, 'socket implementation missing');
  assert.doesNotMatch(socket, /X-AILinux-Pair-Code/);
});


test('android executor retries a transport that never completes the protocol handshake', () => {
  const protocol = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  assert.match(protocol, /startHandshakeWatchdog\(socket\)/);
  assert.match(protocol, /listener\.onState\(message\+" · reconnecting"\)/);
  assert.match(protocol, /socket\.cancel\(\)/);
  assert.match(protocol, /scheduleReconnect\("Protocol handshake timeout"\)/);
});


// ---------------------------------------------------------------------------
// P0 guardrails: pairing credentials must never reach a URL or a notification.
// These are source-level guardrails, not semantic tests. main.js cannot be
// required outside Electron (its top level calls app.*), so behaviour is
// asserted on the source contract until an Electron smoke test exists.
// ---------------------------------------------------------------------------

test('deep links never promote a pair code into an HTTPS request target', () => {
  // The old shape was: url.searchParams.set('pair_code', ...) on the navigation
  // target. That leaks the credential into browser history, the Referer header
  // and every reverse-proxy access log on the way to api.ailinux.me.
  assert.doesNotMatch(source, /searchParams\.set\(\s*['"](?:pair_code|code|resume_token|workspace_token|handoff_code)['"]/);
  assert.match(source, /function deepLinkFromArgv\(argv\)/);
  // The navigation target is rebuilt with an emptied query and fragment.
  assert.match(source, /base\.search\s*=\s*''/);
  assert.match(source, /base\.hash\s*=\s*''/);
});

test('a deep-link pair code is handed over once through the preload contract', () => {
  const preload = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  assert.match(source, /ailinux-helper:consume-pair-code/);
  assert.match(preload, /ailinux-helper:consume-pair-code/);
  assert.match(preload, /consumePairCode/);

  // The handler must be sender-validated like every other privileged channel.
  const start = source.indexOf("ipcMain.handle('ailinux-helper:consume-pair-code'");
  assert.ok(start >= 0, 'consume-pair-code handler is missing');
  const handler = source.slice(start, start + 400);
  assert.match(handler, /assertTrustedIpc\(event\)/);

  // One-shot: the slot is cleared on read so the credential cannot be replayed.
  assert.match(source, /function consumePendingPairCode\(\)/);
  assert.match(source, /pendingPairCode\s*=\s*null;\s*\n\s*return code/);
});

test('android never renders the pairing credential into a notification', () => {
  const service = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/WorkspaceService.java'), 'utf8');
  const protocol = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');

  // Notifications are mirrored to the lock screen and Notification History.
  assert.doesNotMatch(service, /notification\("Pair code · "\+code\)/);
  assert.match(service, /Share ID ready · open the app/);
  assert.match(service, /Waiting for AI claim/);

  // onState() feeds the same notification, so it must not carry the code either.
  assert.doesNotMatch(protocol, /onState\("Waiting for AI pairing · "\+code\)/);
  assert.match(protocol, /Share ready · send the one-time Share ID to your AI/);

  // No credential travels through a broadcast or notification.
  assert.doesNotMatch(service, /putExtra\("(?:pair_code|resume_token)",/);
  const main = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/MainActivity.java'), 'utf8');
  assert.match(main, /state\.visiblePairCode\(\)/);
  assert.match(main, /ContextCompat\.RECEIVER_NOT_EXPORTED/);
});


test('android workspace credentials use AndroidKeyStore AES-GCM and migrate without plaintext fallback', () => {
  const store = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/StateStore.java'), 'utf8');
  const secure = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/SecureCredentialStore.java'), 'utf8');
  assert.match(secure, /AndroidKeyStore/);
  assert.match(secure, /AES\/GCM\/NoPadding/);
  assert.match(secure, /setRandomizedEncryptionRequired\(true\)/);
  assert.match(secure, /setKeySize\(256\)/);
  assert.match(store, /migrateLegacyCredentials\(\)/);
  assert.match(store, /credentials\.put\("resume_token"/);
  assert.match(store, /credentials\.replace\("pair_code", next, next\.isEmpty\(\) \? null : "resume_token"\)/);
  assert.match(store, /credentials\.replace\("resume_token", value, "pair_code"\)/);
  assert.match(secure, /private static final Object LOCK = new Object\(\)/);
  assert.match(secure, /SharedPreferences\.Editor editor = prefs\.edit\(\)/);
  assert.match(secure, /if \(removeName != null\) editor\.remove/);
  assert.match(secure, /if \(!editor\.commit\(\)\)/);
  assert.doesNotMatch(store, /String pairCode\(\) \{ return prefs\.getString\("pair_code"/);
  assert.doesNotMatch(store, /String resumeToken\(\) \{ return prefs\.getString\("resume_token"/);
  assert.match(store, /legacy plaintext is never returned as a fallback/);
});

test('WebMCP is externalized, self-hosted, and release-manifest pinned', () => {
  const crypto = require('node:crypto');
  const webRoot = path.join(__dirname, '../../web');
  const html = fs.readFileSync(path.join(webRoot, 'index.html'), 'utf8');
  const app = fs.readFileSync(path.join(webRoot, 'app.js'), 'utf8');
  const worker = fs.readFileSync(path.join(webRoot, 'pyodide-worker.js'), 'utf8');
  const serviceWorker = fs.readFileSync(path.join(webRoot, 'sw.js'), 'utf8');
  const manifest = JSON.parse(fs.readFileSync(path.join(__dirname, '../../../release.json'), 'utf8'));
  assert.doesNotMatch(html, /<style\b/i);
  assert.doesNotMatch(html, /\sstyle=/i);
  assert.match(html, /src="\/v1\/mcp\/web\/app\.js\?v=2\.90\.30"/);
  assert.match(html, /href="\/v1\/mcp\/web\/styles\.css\?v=2\.90\.30"/);
  assert.doesNotMatch(app, /cdn\.jsdelivr\.net/);
  assert.match(app, /pyodide-worker\.js\?v='\+encodeURIComponent\(WEBMCP_BUILD\)/);
  assert.match(app, /ailinux-webmcp-build/);
  assert.doesNotMatch(worker, /cdn\.jsdelivr\.net/);
  assert.doesNotMatch(app, /\.style\./, 'strict CSP forbids dynamic inline style assignments');
  assert.match(worker, /\/v1\/mcp\/pyodide\/v314\.0\.6\//);
  assert.equal(manifest.aliases.linux, 'linux-appimage');
  assert.equal(manifest.webmcp.pyodide.version, 'v314.0.6');
  assert.equal(manifest.webmcp.service_worker, 'sw.js');
  assert.match(serviceWorker, /new URL\(self\.location\.href\)/);
  assert.match(serviceWorker, /caches\.delete/);
  assert.doesNotMatch(serviceWorker, /addEventListener\('fetch'/, 'control HTML must not be returned from stale offline caches');
  assert.doesNotMatch(serviceWorker, /2\.90\.29/);
  assert.equal(manifest.webmcp.threat_model.cloudflare_beacon_allowed, false);
  for (const [name, meta] of Object.entries(manifest.webmcp.pyodide.files)) {
    const content = fs.readFileSync(path.join(webRoot, 'vendor', 'pyodide', 'v314.0.6', name));
    assert.equal(crypto.createHash('sha256').update(content).digest('hex'), meta.sha256, name);
  }
  for (const meta of Object.values(manifest.artifacts)) assert.match(meta.sha256, /^[0-9a-f]{64}$/);
});

test('workspace handoff landing is externalized for strict MCP CSP', () => {
  const webRoot = path.join(__dirname, '../../web');
  const html = fs.readFileSync(path.join(webRoot, 'handoff.html'), 'utf8');
  const js = fs.readFileSync(path.join(webRoot, 'handoff.js'), 'utf8');
  assert.doesNotMatch(html, /<style\b/i);
  assert.doesNotMatch(html, /<script(?![^>]*src=)/i);
  assert.doesNotMatch(html, /\sstyle=/i);
  assert.match(html, /\/v1\/mcp\/web\/handoff\.css/);
  assert.match(html, /\/v1\/mcp\/web\/handoff\.js/);
  assert.match(js, /location\.hash/);
  assert.match(js, /ailinux-helper:\/\/handoff\?code=/);
});

test('android helper self-updates only from verified v1/mcp artifacts', () => {
  const updater = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/AutoUpdater.java'), 'utf8');
  const editions = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/HelperEdition.java'), 'utf8');
  const appManifest = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/AndroidManifest.xml'), 'utf8');
  const tvManifest = fs.readFileSync(path.join(__dirname, '../../android/tvapp/src/main/AndroidManifest.xml'), 'utf8');
  const app = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/MainActivity.java'), 'utf8');
  const tv = fs.readFileSync(path.join(__dirname, '../../android/tvapp/src/main/java/me/ailinux/workspace/TVMainActivity.java'), 'utf8');
  assert.match(updater, /https:\/\/api\.ailinux\.me/);
  assert.match(updater, /CATALOG = BASE \+ "\/v1\/mcp\/helper\/releases"/);
  assert.match(editions, /PHONE\("me\.ailinux\.workspace", "android", true\)/);
  assert.match(editions, /TV\("me\.ailinux\.workspace\.tv", "android-tv", true\)/);
  assert.match(editions, /QUEST\("me\.ailinux\.workspace\.quest", "android-quest", false\)/);
  assert.match(editions, /if \(known\.packageName\.equals\(packageName\)\) return known;/);
  assert.match(updater, /HelperEdition\.Edition edition = HelperEdition\.edition\(activity\.getPackageName\(\)\);\s*if \(edition == null \|\| !edition\.legacyCatalogUpdates\) return;\s*if \(!RUNNING\.compareAndSet/);
  assert.match(updater, /catalog\.optJSONObject\(edition\.artifactKey\)/);
  assert.match(updater, /downloadAndInstall\(activity, edition, latest, BASE \+ path, sha256, prefs\)/);
  assert.match(updater, /new File\(dir, edition\.apkName\(version\)\)/);
  assert.doesNotMatch(updater, /endsWith\("\.tv"\)|\bisTv\(/);
  assert.match(updater, /path\.startsWith\("\/v1\/mcp\/helper\/"\)/);
  assert.match(updater, /expectedSha\.equals\(sha256\(apk\)\)/);
  assert.match(updater, /FileProvider\.getUriForFile/);
  assert.match(appManifest, /android\.permission\.REQUEST_INSTALL_PACKAGES/);
  assert.match(tvManifest, /android\.permission\.REQUEST_INSTALL_PACKAGES/);
  assert.match(appManifest, /androidx\.core\.content\.FileProvider/);
  assert.match(tvManifest, /androidx\.core\.content\.FileProvider/);
  assert.match(app, /AutoUpdater\.check\(this\)/);
  assert.match(tv, /AutoUpdater\.check\(this\)/);
});

test('android ENTER submits focused editable IME before TV click fallback', () => {
  const control = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/DeviceControlService.java'), 'utf8');
  assert.match(control, /case "ENTER": case "RETURN": case "OK":\s*\n\s*return activateFocusedOrIme\(key\)/);
  assert.match(control, /AccessibilityNodeInfo\.AccessibilityAction\.ACTION_IME_ENTER\.getId\(\)/);
  assert.match(control, /invoke_strategy", "ime_enter"/);
  const method = control.match(/private JSONObject activateFocusedOrIme\(String key\)[\s\S]*?private JSONObject activateFocused\(String key\)/)?.[0] || '';
  assert.match(method, /return activateFocused\(key\)/);
  assert.doesNotMatch(method, /ACTION_CLICK/);
});

test('android resume rejection preserves a pending one-time Share ID', () => {
  const store = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/StateStore.java'), 'utf8');
  const protocol = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  assert.match(store, /void clearResumeToken\(\) \{ credentials\.remove\("resume_token"\); \}/);
  const resume403 = protocol.match(/if\(x\.code\(\)==403\)\{[\s\S]*?return;\s*\}/)?.[0] || '';
  assert.match(resume403, /state\.clearResumeToken\(\)/);
  assert.match(resume403, /requestSocketTicket\(attempt,pair\)/);
  assert.doesNotMatch(resume403, /clearCredentials\(\)/);
});


test('Android and TV can pair with no capabilities without granting implicit tools', () => {
  const androidRoot=path.join(__dirname,'..','..','android');
  const main=fs.readFileSync(path.join(androidRoot,'app/src/main/java/me/ailinux/workspace/MainActivity.java'),'utf8');
  const tv=fs.readFileSync(path.join(androidRoot,'tvapp/src/main/java/me/ailinux/workspace/TVMainActivity.java'),'utf8');
  const protocol=fs.readFileSync(path.join(androidRoot,'app/src/main/java/me/ailinux/workspace/ProtocolClient.java'),'utf8');
  assert.match(main,/No folder or device capability is shared until you enable it/);
  assert.match(tv,/does not grant remote-control or vision rights/);
  assert.doesNotMatch(tv.match(/private void generatePair\(\)[\s\S]*?private void startExecutor/)?.[0] || '', /clearCredentials\(/);
  assert.match(tv,/state\.visiblePairCode\(\)/);
  assert.doesNotMatch(tv,/state\.setScreenObserve\(true\)/);
  assert.doesNotMatch(protocol,/Choose a workspace or enable a native share first/);
  assert.match(protocol,/JSONArray out=new JSONArray\(\);if\(workspace!=null\)/);
  assert.match(protocol,/if\(inputReady\|\|hidReady\)out\.put\("computer_input"\)/);
  assert.match(protocol,/if\(state\.clipboardRead\(\)\)out\.put\("clipboard_read"\)/);
  assert.match(protocol,/if\(state\.clipboardWrite\(\)\)out\.put\("clipboard_write"\)/);
  assert.match(protocol,/if\(state\.resourceAdvertise\(\)\)out\.put\("device_info"\)/);
  assert.match(protocol,/if\(state\.remoteCompute\(\)\)out\.put\("compute_execute"\)/);
  assert.match(protocol,/else if\(pairing\.mayCreate\(attempt\)\)\{\s*createPairTicket\(attempt\)/);
});

test('Android pairing acknowledgement and UI are tied to the durable lease', () => {
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const lifecycle=fs.readFileSync(path.join(root,'SharePairingLifecycle.java'),'utf8');
  const main=fs.readFileSync(path.join(root,'MainActivity.java'),'utf8');
  const service=fs.readFileSync(path.join(root,'WorkspaceService.java'),'utf8');
  assert.match(protocol,/SharePairingLifecycle\.canAcknowledge\(/);
  assert.match(protocol,/scheduleReconnect\("Share registration rejected or incomplete/);
  assert.match(lifecycle,/return hasResume && \(!waiting \|\| nonempty\(pendingId\)\)/);
  assert.match(main,/WorkspaceService\.currentStatus\(\)/);
  assert.match(service,/currentStatus=value/);
  const idField=main.indexOf('l.addView(pair);');
  const idStatus=main.indexOf('l.addView(shareIdStatus);');
  const qr=main.indexOf('l.addView(shareQr,');
  const serviceStatus=main.indexOf('l.addView(status);');
  assert.ok(idField>=0&&idField<idStatus&&idStatus<qr&&qr<serviceStatus,
    'Share ID, verification label, QR and service status must remain visible in order');
  assert.doesNotMatch(protocol,/onState\("Server error · "\+error\)/);
});

test('Android recovery retries existing encrypted material without silently minting a new ID', () => {
  const root = path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace');
  const protocol = fs.readFileSync(path.join(root, 'ProtocolClient.java'), 'utf8');
  const recovery = fs.readFileSync(path.join(root, 'RecoveryReceiver.java'), 'utf8');
  const service = fs.readFileSync(path.join(root, 'WorkspaceService.java'), 'utf8');
  assert.match(protocol, /else if\(state\.hasStoredCredentials\(\)\)\{\s*scheduleReconnect\("Saved credential temporarily unavailable"\);\s*\}else if\(pairing\.mayCreate\(attempt\)\)/);
  assert.match(recovery, /if\(state\.hasStoredCredentials\(\)\)WorkspaceService\.scheduleRecoveryAlarm/);
  assert.match(protocol, /if\(stopped\.get\(\)\|\|!retryGeneration\.isCurrent\(scheduled\)\)return;\s*reconnectFuture=null;/);
  assert.match(service, /if\(!state\.screenObserveWanted\(\)\)\{\s*state\.setScreenActivationPending\(false\);/);
  assert.match(service, /state\.setScreenActivationPending\(false\);\s*if\(state\.executorWanted\(\)\)\{\s*onState\("Display ready locally · updating existing share"\);\s*client\.startOrRefresh\(\);/);
});

test('native projection lifetime is independent of idle frames and workspace transport', () => {
  const root = path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace');
  const capture = fs.readFileSync(path.join(root, 'ScreenCapture.java'), 'utf8');
  const service = fs.readFileSync(path.join(root, 'WorkspaceService.java'), 'utf8');
  const protocol = fs.readFileSync(path.join(root, 'ProtocolClient.java'), 'utf8');
  assert.match(capture, /new VirtualDisplay\.Callback\(\)/);
  assert.match(capture, /continuity\.pause\(\)/);
  assert.match(capture, /continuity\.resume\(\)/);
  assert.match(capture, /stopLocked\("system_virtual_display_stop"\)/);
  assert.match(capture, /QuestShizukuSupport\.setHidTransportReady\(false\)/);
  assert.match(service, /if\(foregroundTypes==types\)\{\s*getSystemService\(NotificationManager.class\)\.notify/);
  assert.match(service, /if\(ACTION_DISABLE_SCREEN.equals\(action\)\)\{\s*state\.setScreenObserveWanted\(false\)/);
  assert.match(service, /STOP DISPLAY/);
  const closeTransport = protocol.slice(protocol.indexOf('private void closeTransport('), protocol.indexOf('synchronized void stop(boolean'));
  assert.ok(closeTransport.length > 0);
  assert.doesNotMatch(closeTransport, /screenCapture\.(stop|shutdown)\(/);
});

test('share ID copy is server-acknowledged, expired or consumed IDs are hidden', () => {
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const store=fs.readFileSync(path.join(root,'StateStore.java'),'utf8');
  const main=fs.readFileSync(path.join(root,'MainActivity.java'),'utf8');
  assert.match(protocol,/state\.setPairCode\(code\);\s*state\.recordPairDeadline/);
  assert.match(protocol,/if\(waiting\)state\.markPairReady\(\)/);
  assert.match(protocol,/state\.clearPairCode\(\);\s*state\.markPairConsumed\(\)/);
  assert.match(protocol,/retryTransportTicket\(beforeHandshake,preHandshakeTicketFailures\)/);
  assert.match(store,/return shareId\.visible/);
  assert.match(main,/copyShareId\.setEnabled\(!code\.isEmpty\(\)\)/);
  assert.match(protocol,/boolean display=displayReady\(\);\s*JSONArray caps=capabilities\(access,hid,display\)/);
  assert.match(protocol,/displayReady\(\)!=advertisedDisplayReady/);
});

test('share QR is local, cleared on pause and gated by verified ID',()=>{
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const main=fs.readFileSync(path.join(root,'MainActivity.java'),'utf8');
  const qr=fs.readFileSync(path.join(root,'ShareQr.java'),'utf8');
  assert.match(qr,/new QRCodeWriter\(\)\.encode\(/);
  assert.doesNotMatch(qr,/\b(?:java\.net|okhttp3|android\.webkit|HttpURLConnection|Socket|URL)\b/);
  assert.match(main,/String code=state\.visiblePairCode\(\);showPairCode\(code,true\)/);
  assert.match(main,/updateShareQr\(""\);QuestAppRuntime\.paused/);
  assert.match(main,/if\(code\.isEmpty\(\)\)return;\s*try\{\s*com\.google\.zxing\.common\.BitMatrix matrix=ShareQr\.encode/);
  assert.match(main,/android\.content\.extra\.IS_SENSITIVE/);
});
test('lease repair and heartbeat cannot create an ID or grant disabled capture',()=>{
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const health=protocol.slice(protocol.indexOf('private synchronized void startHealthWatchdog'),protocol.indexOf('private synchronized void scheduleReconnect'));
  assert.ok(health.length>0);
  assert.match(health,/shareHealth\.diagnosticDue\(now\)/);
  assert.match(health,/shareHealth\.reannounceDue\(now,resumedSocket,pairedLeaseAcknowledged,shareAcknowledged,displayReady\(\)\)/);
  assert.match(health,/if\(shareDirty\)applyShareUpdate\(\)/);
  assert.doesNotMatch(health,/createPairTicket|startNewPairing|requestNewId|setScreenObserve\(true\)/);
  assert.match(protocol,/private boolean displayReady\(\)\{return state\.screenObserve\(\)&&screenCapture!=null&&screenCapture\.isReady\(\);\}/);
});

test('share registration shows real progress and can cancel without stopping capture',()=>{
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const main=fs.readFileSync(path.join(root,'MainActivity.java'),'utf8');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const store=fs.readFileSync(path.join(root,'StateStore.java'),'utf8');
  const service=fs.readFileSync(path.join(root,'WorkspaceService.java'),'utf8');
  assert.match(main,/shareIdSpinner\.setIndeterminate\(true\)/);
  assert.match(main,/generateShareId\.setEnabled\(!pending\)/);
  assert.match(main,/reconnectShareId\.setEnabled\(!pending\)/);
  assert.match(main,/shareIdProgress\.setText\(state\.pairProgressHint\(\)\)/);
  assert.match(store,/shareId\.progressHint\(android\.os\.SystemClock\.elapsedRealtime\(\)\)/);
  const cancel=protocol.slice(protocol.indexOf('synchronized boolean cancelPendingPairing'),protocol.indexOf('synchronized void startNewPairing'));
  assert.ok(cancel.length>0);
  assert.match(cancel,/if\(!state\.pairGenerationPending\(\)\)return false/);
  assert.match(cancel,/stop\(false\)/);
  assert.doesNotMatch(cancel,/stop\(true\)|clearCredentials|screenCapture|createPairTicket/);
  assert.match(service,/if\(ACTION_CANCEL_PAIR\.equals\(action\)\)\{\s*if\(client\.cancelPendingPairing\(\)\)/);
});

test('Quest HID uses canonical native grants and never assumes accessibility or launcher permission',()=>{
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const service=fs.readFileSync(path.join(root,'WorkspaceService.java'),'utf8');
  const hid=fs.readFileSync(path.join(__dirname,'../../android/questapp/src/main/java/me/ailinux/workspace/QuestHidSession.java'),'utf8');
  assert.match(protocol,/if\(inputReady\)out\.put\("computer_observe"\);if\(inputReady\|\|hidReady\)out\.put\("computer_input"\)/);
  assert.match(protocol,/if\(QuestControlPolicy\.appOpsReady\(inputReady,QuestAppRuntime\.isGranted\(context\)\)\)out\.put\("app_ops"\)/);
  assert.match(protocol,/resources\.put\("native",nativeProfile\)/);
  assert.doesNotMatch(protocol,/params\.put\("native",nativeProfile\)/);
  assert.match(protocol,/boolean control=accessibilityControl\|\|hidReady;/);
  assert.match(protocol,/questShare\.acknowledged\(resumedSocket&&!waiting,p\.optJSONArray\("capabilities"\)==null/);
  const refresh=protocol.slice(protocol.indexOf('synchronized void refreshQuestCapabilities()'),protocol.indexOf('private static java.util.Set<String> capabilitySet'));
  assert.match(refresh,/!resumedSocket\|\|!protocolConnected\|\|!pairedLeaseAcknowledged/);
  assert.match(refresh,/shareDirty=true/);
  assert.match(refresh,/if\(questShare\.grantsChanged\([^\n]+\)\)shareRevision\+\+/);
  assert.doesNotMatch(refresh,/requestNewId|createPairTicket|startNewPairing|resumeExistingTransport/);
  assert.match(service,/if\(activeQuestClient==target\)target\.refreshQuestCapabilities\(\)/);
  assert.match(hid,/changed\("active; both virtual input devices verified"\)/);
  assert.match(hid,/changed\("revoked: "\+reason\)/);
  assert.match(hid,/foreground_verified=false/);
});

test('Quest drag is local-HID gated and cleanup cannot emit non-neutral input after revocation',()=>{
  const root=path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace');
  const quest=path.join(__dirname,'../../android/questapp/src/main/java/me/ailinux/workspace');
  const protocol=fs.readFileSync(path.join(root,'ProtocolClient.java'),'utf8');
  const service=fs.readFileSync(path.join(quest,'QuestHidInputService.java'),'utf8');
  const session=fs.readFileSync(path.join(quest,'QuestHidSession.java'),'utf8');
  assert.match(protocol,/if\(hidReady&&isQuest\(\)\)out\.put\("quest_hid_drag"\)/);
  assert.match(protocol,/isQuest\(\)&&acceptedHidGrant<0&&\("mouse_down"/);
  assert.match(session,/s\.generation != grant \|\| !ready\(\)/);
  assert.match(session,/case "mouse_down": case "mouse_up":[\s\S]*?requireDispatch\(s,sessionActive\);[\s\S]*?remote\.mouseDown\(heldButton\)/);
  assert.match(service,/private void beginAction\(\) \{\s*requireOwner\(\);\s*if \(!live\(\)\)/);
  assert.match(service,/public boolean mouseUp\(int button\)[\s\S]*?requireOwner\(\);\s*if\(!live\(\)\)/);
  assert.match(service,/pointer\.move\(dx,dy,SystemClock\.elapsedRealtime\(\),data->report\(MOUSE,data\)\)/);
  assert.match(service,/newScheduledThreadPool\(2\)/);
  const terminate=service.slice(service.indexOf('private void terminate()'),service.indexOf('@Override public void destroy()'));
  assert.match(terminate,/heartbeatLease\.stop\(\)/);
  assert.match(terminate,/pointer\.release\(data->neutralReport\(MOUSE,4\)\)/);
  assert.match(terminate,/neutralReport\(KEYBOARD,8\)/);
  assert.match(terminate,/destroyForcibly\(\)/);
  assert.doesNotMatch(terminate,/report\(MOUSE,QuestHidCommand\.mouseReport\(/);
});
