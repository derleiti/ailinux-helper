'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const vm = require('node:vm');
const { spawnSync } = require('node:child_process');
const runtime = require('../portable_runtime');

test('nonexistent desktop executable is a failed launch, not ok with a null pid', async () => {
  if (process.platform !== 'linux') return;
  const r = await runtime.appOps({ action: 'launch', app: 'ailinux-nonexistent-launcher-' + process.pid });
  assert.equal(r.ok, false);
  assert.ok(r.error);
});

test('Linux launcher inventory honors user override and never returns Exec arguments', () => {
  if (process.platform !== 'linux') return;
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'helper-launchers-'));
  try {
    const user = path.join(root, 'user'), system = path.join(root, 'system');
    for (const dir of [user, system]) fs.mkdirSync(path.join(dir, 'applications'), { recursive: true });
    const write = (base, id, fields) => fs.writeFileSync(path.join(base, 'applications', id), '[Desktop Entry]\n' + fields + '\n');
    write(system, 'visible.desktop', 'Type=Application\nName=Visible\nExec=example --private=not-shared');
    write(system, 'hidden.desktop', 'Type=Application\nName=Hidden system\nExec=example');
    write(user, 'hidden.desktop', 'Type=Application\nName=Hidden override\nHidden=true');
    write(system, 'other.desktop', 'Type=Application\nName=Other DE\nOnlyShowIn=GNOME;');
    const entries = runtime.linuxLauncherEntries({ XDG_DATA_HOME: user, XDG_DATA_DIRS: system, XDG_CURRENT_DESKTOP: 'KDE' });
    assert.equal(entries.length, 1);
    assert.equal(entries[0].desktop_id, 'visible.desktop');
    assert.equal(entries[0].app, 'Visible');
    assert.doesNotMatch(JSON.stringify(entries), /not-shared|Exec=/);
  } finally { fs.rmSync(root, { recursive: true, force: true }); }
});

test('Vision observe reports age of cached frame rather than its initial zero', async () => {
  const filename = path.join(__dirname, '../live_vision.js');
  const mod = { exports: {} };
  const ctx = { module: mod, exports: mod.exports, require: name => name === 'electron' ? {} : require(name), process, Buffer, Date, setTimeout, clearTimeout };
  vm.runInNewContext(fs.readFileSync(filename, 'utf8'), ctx, { filename });
  const vision = new mod.exports.DesktopLiveVision({ desktopCapturer: {}, screen: { getPrimaryDisplay: () => ({ size: { width: 2560, height: 1440 } }) } });
  vision.active = true; vision.streamReady = true; vision.frameId = 7; vision.sceneId = 3;
  vision.frame = { frame_id: 7, scene_id: 3, timestamp_ms: Date.now() - 1500, frame_age_ms: 0, width: 960, height: 540, native_width: 1920, native_height: 1080, data: 'test', mime: 'image/jpeg' };
  const out = await vision.observe({ visual: false });
  assert.ok(out.frame_age_ms >= 1400);
  assert.equal(out.native_width, 1920);
  assert.equal(out.stale, true);
  assert.equal(out.data, undefined);
});

test('Wayland text and drag bridge preserves newline/tab and releases the button after failure', (t) => {
  if (process.platform !== 'linux') return;
  const bridge = path.join(__dirname, '../linux_portal_input.py');
  const code = [
    'import importlib.util, sys, types',
    'spec=importlib.util.spec_from_file_location("portal", sys.argv[1])',
    'm=importlib.util.module_from_spec(spec); spec.loader.exec_module(m)',
    'assert m.text_keysyms("A\\r\\nB\\t\\u00e4\\u20ac") == [65, 0xff0d, 66, 0xff09, 0xe4, 0x010020ac]',
    'try: m.text_keysyms("ok\\x00")',
    'except ValueError: pass',
    'else: raise AssertionError("NUL accepted")',
    'events=[]',
    'm.dbus=types.SimpleNamespace(Dictionary=lambda *a, **k: {}, Int32=int, UInt32=int, Double=float)',
    'm.ensure_session=lambda: "session"',
    'm.requested_mapping={"native_size":[1920,1080]}',
    'def pointer(x,y):',
    '    if events: raise RuntimeError("simulated motion failure")',
    '    events.append(("move",x,y))',
    'm.pointer_to=pointer',
    'm.time.sleep=lambda _: None',
    'def button(h,o,b,s): events.append(("button",b,s))',
    'def motion(*a): raise RuntimeError("simulated motion failure")',
    'm.portal=types.SimpleNamespace(NotifyPointerButton=button,NotifyPointerMotion=motion)',
    'try: m.drag_pointer(dict(x=10,y=20,x2=30,y2=40,duration_ms=40))',
    'except RuntimeError: pass',
    'else: raise AssertionError("motion failure lost")',
    'assert events == [("move",10,20),("button",0x110,1),("button",0x110,0)], events',
    'events.clear()',
    'try: m.drag_pointer(dict(x=10,y=20,x2=-1,y2=40,duration_ms=40))',
    'except ValueError: pass',
    'else: raise AssertionError("invalid coordinate accepted")',
    'assert not events'
  ].join('\n');
  const r = spawnSync('python3', ['-c', code, bridge], { encoding: 'utf8' });
  if (r.error?.code === 'ENOENT') return t.skip('python3 not available');
  assert.equal(r.status, 0, r.stderr || String(r.error || ''));
});

test('display revocation clears cached frames and destroys authorized capture', async () => {
  const filename = path.join(__dirname, '../live_vision.js');
  const mod = { exports: {} };
  vm.runInNewContext(fs.readFileSync(filename, 'utf8'), { module: mod, exports: mod.exports, require: name => name === 'electron' ? {} : require(name), process, Buffer, Date, setTimeout, clearTimeout }, { filename });
  const vision = new mod.exports.DesktopLiveVision({ desktopCapturer: {}, screen: { getPrimaryDisplay: () => ({ size: { width: 2560, height: 1440 } }) } });
  let destroyed = false;
  vision.active = true; vision.streamReady = true; vision.frame = { data: 'old', timestamp_ms: Date.now() };
  vision.captureWindow = { isDestroyed: () => destroyed, destroy: () => { destroyed = true; } };
  const state = vision.revoke();
  assert.equal(destroyed, true);
  assert.equal(state.active, false);
  assert.equal(state.capture_ready, false);
  assert.equal(vision.frame, null);
  await assert.rejects(vision.observe({ visual: true }), /stopped/);
});

test('queued WebMCP work cannot execute on a closed or replaced transport', async () => {
  const source = fs.readFileSync(path.join(__dirname, '../../web/app.js'), 'utf8');
  const start = source.indexOf('async function runQueuedToolCall(');
  const end = source.indexOf('function queueToolCall(', start);
  const old = { readyState: 1, send() {} }, next = { readyState: 1, send() {} };
  let executed = 0;
  const ctx = { ws: next, manualDisconnect: false, workspaceAttached: true, WebSocket: { OPEN: 1 }, execute: async () => { executed++; return {}; }, result: data => data };
  vm.runInNewContext(source.slice(start, end), ctx);
  const msg = { id: 1, params: { name: 'client_workspace_tool', arguments: { tool: 'computer_input' } } };
  await ctx.runQueuedToolCall(msg, old);
  assert.equal(executed, 0);
  ctx.workspaceAttached = false;
  await ctx.runQueuedToolCall(msg, next);
  assert.equal(executed, 0);
  ctx.workspaceAttached = true;
  await ctx.runQueuedToolCall(msg, next);
  assert.equal(executed, 1);
});

test('AT-SPI adapter returns unavailable without a desktop session bus', t => {
  if (process.platform !== 'linux') return;
  const env = { ...process.env }; delete env.DBUS_SESSION_BUS_ADDRESS;
  const r = spawnSync('python3', [path.join(__dirname, '../atspi_scene.py')], { encoding: 'utf8', env, timeout: 5000 });
  if (r.error?.code === 'ENOENT') return t.skip('python3 not available');
  assert.equal(r.status, 0, r.stderr);
  assert.equal(JSON.parse(r.stdout).available, false);
});

test('clipboard IPC awaits modern asynchronous Electron methods and preserves text', async () => {
  const source = fs.readFileSync(path.join(__dirname, '../main.js'), 'utf8');
  const start = source.indexOf("  ipcMain.handle('ailinux-helper:clipboard-read'");
  const end = source.indexOf("  ipcMain.handle('ailinux-helper:device-info'", start);
  const handlers = {};
  const deviceShare = { clipboardRead: true, clipboardWrite: true };
  let content = 'A\nB ä';
  const clipboard = { readText: async () => content, writeText: async value => { content = value; } };
  const ctx = { ipcMain: { handle: (name, fn) => { handlers[name] = fn; } }, clipboard, deviceShare, assertTrustedIpc() {}, process, Buffer };
  vm.runInNewContext(source.slice(start, end), ctx);
  assert.equal(await handlers['ailinux-helper:clipboard-read']({}), 'A\nB ä');
  await handlers['ailinux-helper:clipboard-write']({}, 'new\ntext');
  assert.equal(await handlers['ailinux-helper:clipboard-read']({}), 'new\ntext');
  deviceShare.clipboardRead = false;
  await assert.rejects(handlers['ailinux-helper:clipboard-read']({}), /not shared/);
});


test('new display selection waits for a new frame and ignores old capture failure', async () => {
  const filename = path.join(__dirname, '../live_vision.js');
  const mod = { exports: {} };
  vm.runInNewContext(fs.readFileSync(filename, 'utf8'), { module: mod, exports: mod.exports, require: name => name === 'electron' ? {} : require(name), process, Buffer, Date, setTimeout, clearTimeout }, { filename });
  const vision = new mod.exports.DesktopLiveVision({ desktopCapturer: {}, screen: { getPrimaryDisplay: () => ({ size: { width: 1920, height: 1080 } }) } });
  const calls = [];
  vision._schedule = () => {};
  vision._captureFrame = generation => new Promise((resolve, reject) => calls.push({ generation, resolve, reject }));
  const old = vision.start(); const oldFailure = assert.rejects(old, /old capture/);
  vision.revoke();
  const current = vision.start();
  assert.equal(calls.length, 2);
  calls[0].reject(new Error('old capture'));
  await oldFailure;
  assert.equal(vision.active, true);
  assert.equal(vision.captureBusy, true);
  vision.frame = { timestamp_ms: Date.now(), data: 'new frame' };
  vision.streamReady = true;
  calls[1].resolve(vision.frame);
  assert.equal((await current).capture_ready, true);
  assert.equal(vision.captureBusy, false);
  assert.equal(vision.frame.data, 'new frame');
  vision.revoke();
});

test('Vision readiness and epoch distinguish failed capture from a cached frame', () => {
  const filename = path.join(__dirname, '../live_vision.js');
  const mod = { exports: {} };
  vm.runInNewContext(fs.readFileSync(filename, 'utf8'), { module: mod, exports: mod.exports, require: name => name === 'electron' ? {} : require(name), process, Buffer, Date, setTimeout, clearTimeout }, { filename });
  const vision = new mod.exports.DesktopLiveVision({ desktopCapturer: {}, screen: { getPrimaryDisplay: () => ({ size: { width: 1920, height: 1080 } }) } });
  vision.active = true;
  vision.frame = { timestamp_ms: Date.now(), data: 'old', capture_latency_ms: 20, jpeg_bytes: 123 };
  assert.equal(vision.status().capture_ready, false);
  vision.streamReady = true;
  assert.equal(vision.status().capture_ready, true);
  assert.equal(vision.status().jpeg_bytes, 123);
  const epoch = vision.status().capture_epoch;
  vision.revoke();
  assert.notEqual(vision.status().capture_epoch, epoch);
  assert.equal(vision.status().capture_ready, false);
  assert.match(mod.exports.captureErrorMessage({ name: 'NotAllowedError', message: 'denied' }, 'source_picker'), /source_picker: NotAllowedError: denied/);
  assert.doesNotMatch(mod.exports.captureErrorMessage({}, 'frame_capture'), /\[object Object\]/);
});

test('late socket close and pending ticket cannot replace a newer or revoked transport', async () => {
  const source = fs.readFileSync(path.join(__dirname, '../../web/app.js'), 'utf8');
  const start = source.indexOf('function endNativeDeviceSession()');
  const end = source.indexOf('async function startAppHandoff()', start);
  const guard = source.slice(source.indexOf('function currentTransport('), source.indexOf('async function handleServer('));
  const instances = [];
  class Socket {
    static OPEN = 1;
    constructor() { this.readyState = 1; instances.push(this); }
  }
  let pendingTicket;
  let cleanupCalls = 0;
  let closeCalls = 0;
  const elements = {};
  const ctx = {
    ws: null, manualDisconnect: false, transportEpoch: 0, connectPromise: null,
    deviceSessionCleanup: Promise.resolve(), serverMessageQueue: Promise.resolve(),
    workspaceAttached: false, resumeToken: 'test-resume-credential', pairCode: '',
    location: { protocol: 'https:', host: 'example.invalid' }, WebSocket: Socket,
    EXECUTOR_VERSION: 'test', document: { hidden: false },
    nativeHelper: { uiEndDeviceSession: async () => { cleanupCalls++; } },
    websocketSocketTicket: async () => 'test-ticket', status() {}, startHeartbeat() {},
    stopHeartbeat() { closeCalls++; }, requestWakeLock() {}, scheduleReconnect() {},
    $: id => elements[id] ||= {}, handleServer: async () => {},
  };
  vm.runInNewContext(guard + source.slice(start, end), ctx);
  await ctx.openWorkspaceSocket();
  assert.equal(instances.length, 1);
  const first = ctx.ws;
  first.onclose();
  await ctx.deviceSessionCleanup;
  await ctx.openWorkspaceSocket();
  assert.equal(instances.length, 2);
  const second = ctx.ws;
  first.onclose();
  assert.equal(ctx.ws, second);
  assert.equal(cleanupCalls, 1);
  assert.equal(closeCalls, 1);
  second.onclose();
  await ctx.deviceSessionCleanup;
  ctx.websocketSocketTicket = () => new Promise(resolve => { pendingTicket = resolve; });
  const opening = ctx.openWorkspaceSocket();
  // Wait for cleanup/queue awaits, not a real timer or network.
  for (let i=0; i<10 && !pendingTicket; i++) await Promise.resolve();
  assert.equal(typeof pendingTicket, 'function');
  ctx.manualDisconnect = true;
  ctx.transportEpoch++;
  pendingTicket('late-ticket');
  await opening;
  assert.equal(ctx.ws, null);
  assert.equal(instances.length, 2);
});

test('native Vision cannot silently restart after stopping or losing local capture', async () => {
  const source = fs.readFileSync(path.join(__dirname, '../main.js'), 'utf8');
  const start = source.indexOf("  ipcMain.handle('ailinux-helper:vision-start'");
  const end = source.indexOf("  ipcMain.handle('ailinux:shell-status'", start);
  const handlers = {};
  let starts = 0;
  const vision = {
    active: false, streamReady: false, captureGeneration: 1,
    start: async () => { starts++; return { active: true }; },
    observe: async () => ({}), screenshot: async () => ({}),
  };
  vm.runInNewContext(source.slice(start,end), {
    ipcMain: { handle: (name, fn) => { handlers[name]=fn; } },
    assertTrustedIpc() {}, deviceShare: {screenObserve: true}, liveVision: vision,
  });
  for (const name of ['vision-start','vision-observe','screenshot']) {
    await assert.rejects(handlers['ailinux-helper:'+name]({},{}), /locally/);
  }
  assert.equal(starts,0);
  vision.streamReady = true;
  await handlers['ailinux-helper:vision-start']({},{});
  assert.equal(starts,1);
});

test('native portal unit suite runs as part of the Linux contract gate', t => {
  if (process.platform !== 'linux') return;
  const r = spawnSync('python3', [path.join(__dirname, 'portal_input_test.py')], {encoding:'utf8',timeout:15000});
  if (r.error?.code === 'ENOENT') return t.skip('python3 not available');
  assert.equal(r.status, 0, (r.stderr||'')+(r.stdout||'')+String(r.error||''));
});

test('portal mapping is local, fresh and unambiguous', () => {
  const filename=path.join(__dirname,'../live_vision.js'),mod={exports:{}};
  vm.runInNewContext(fs.readFileSync(filename,'utf8'),{module:mod,exports:mod.exports,require:n=>n==='electron'?{}:require(n),process,Buffer,Date,setTimeout,clearTimeout},{filename});
  const display={id:1,size:{width:1280,height:720},scaleFactor:2,bounds:{x:-1280,y:0,width:1280,height:720}};
  let displays=[display];
  const vision=new mod.exports.DesktopLiveVision({desktopCapturer:{},screen:{getPrimaryDisplay:()=>display,getAllDisplays:()=>displays}});
  vision.active=true;vision.streamReady=true;
  vision.frame={timestamp_ms:Date.now(),native_width:2560,native_height:1440,capture_surface:'monitor'};
  const valid=vision.portalMapping();
  assert.deepEqual(JSON.parse(JSON.stringify(valid)),{position:[-1280,0],logical_size:[1280,720],native_size:[2560,1440]});
  displays=[display,{...display,id:2,bounds:{...display.bounds,x:0}}];
  assert.equal(vision.portalMapping(),null);
  displays=[display];vision.frame.capture_surface='window';
  assert.equal(vision.portalMapping(),null);
  vision.frame.capture_surface='monitor';vision.frame.timestamp_ms=Date.now()-2000;
  assert.equal(vision.portalMapping(),null);
});

test('post-input revocation does not erase dispatch or a verified text result', () => {
  const protocol=fs.readFileSync(path.join(__dirname,'../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'),'utf8');
  const section=protocol.slice(protocol.indexOf('boolean observeAfter='),protocol.indexOf('return input;case"app_ops"'));
  assert.match(section,/input\.put\("observation_status","aborted_or_unavailable"\)/);
  assert.match(section,/if\(sessionActive\.getAsBoolean\(\)&&state\.computerControl\(\)\)\s*input\.put\("scene",scene\)/);
  assert.match(section,/if\(!input\.has\("outcome_verified"\)\)input\.put\("outcome_verified",false\)/);
  assert.doesNotMatch(section,/observation_status",scene\.optString\("observation_status"\)\)\.put\("outcome_verified"/);
});

test('native display selection is bound on every desktop platform', () => {
  const source=fs.readFileSync(path.join(__dirname,'../../web/app.js'),'utf8');
  assert.match(source,/const nativeDesktopHelper=Boolean\(nativeHelper&&window\.ailinuxNative\?\.host==='electron'\)/);
  assert.match(source,/if\(nativeDesktopHelper\)\$\('nativeRuntimePanel'\)\?\.classList\.remove\('hidden'\)/);
  assert.match(source,/if\(nativeDesktopHelper&&\$\('nativeVisionSelect'\)\)/);
  assert.match(source,/async function refreshCompactRuntime\(\)\{\s*if\(!nativeDesktopHelper\)return/);
});

test('capture failure emits one state transition and clears stale frame', () => {
  const filename=path.join(__dirname,'../live_vision.js'),mod={exports:{}};
  vm.runInNewContext(fs.readFileSync(filename,'utf8'),{module:mod,exports:mod.exports,require:n=>n==='electron'?{}:require(n),process,Buffer,Date,setTimeout,clearTimeout},{filename});
  const events=[];
  const vision=new mod.exports.DesktopLiveVision({desktopCapturer:{},screen:{getPrimaryDisplay:()=>({size:{width:1920,height:1080}})},onEvent:(name,detail)=>events.push({name,detail})});
  vision.active=true;vision.streamReady=true;vision.frame={timestamp_ms:Date.now()};
  vision._failCapture(vision.captureGeneration,new Error('renderer unavailable'));
  assert.equal(vision.active,false);assert.equal(vision.frame,null);
  assert.equal(vision.status().capture_ready,false);
  assert.equal(events.filter(x=>x.name==='capture_error').length,1);
});
