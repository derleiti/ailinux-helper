'use strict';
const assert = require('node:assert/strict');
const test = require('node:test');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../../web/app.js'), 'utf8');
const html = fs.readFileSync(path.join(__dirname, '../../web/index.html'), 'utf8');
function context(userAgent, platform, maxTouchPoints) {
  const hidden = {};
  const ctx = vm.createContext({navigator: {userAgent, platform, maxTouchPoints}, ios: false,
    $: id => ({classList: {toggle: (_, hide) => {hidden[id] = hide;}}})});
  for (const prefix of ['const HELPER_DOWNLOAD_IDS=', 'let helperCatalog=', 'function isLikelyAndroidTv(', 'function detectedHelperOs(', 'function showHelperDownloads(', 'function recommendedIds(']) {
    const line = source.split('\n').find(line => line.startsWith(prefix));
    assert.ok(line, prefix);
    vm.runInContext(line, ctx);
  }
  return {ctx, hidden};
}
test('Quest browser precedes Android TV and desktop Linux detection', () => {
  for (const ua of ['Mozilla/5.0 (X11; Linux x86_64; Quest 3) OculusBrowser/157.0 VR Safari/537.36', 'Mozilla/5.0 (Linux; Android 14; Quest 3S) OculusBrowser/157.0']) {
    const {ctx} = context(ua, 'Linux x86_64', 0);
    assert.equal(vm.runInContext('detectedHelperOs()', ctx), 'android-quest');
    assert.equal(vm.runInContext('recommendedIds(detectedHelperOs()).join()', ctx), 'androidQuestDownload');
  }
  assert.equal(vm.runInContext('detectedHelperOs()', context('Android 14; Pixel 10 Pro', 'Linux', 5).ctx), 'android');
  assert.equal(vm.runInContext('detectedHelperOs()', context('Android TV', 'Linux', 0).ctx), 'android-tv');
  assert.equal(vm.runInContext('detectedHelperOs()', context('Linux x86_64', 'Linux x86_64', 0).ctx), 'linux');
});
test('Quest download is exposed only when its own catalog entry is available', () => {
  const {ctx, hidden} = context('OculusBrowser', 'Linux', 0);
  vm.runInContext('showHelperDownloads(HELPER_DOWNLOAD_IDS)', ctx);
  assert.equal(hidden.androidQuestDownload, true);
  vm.runInContext('helperCatalog = {"android-quest": {available: true}}; showHelperDownloads(HELPER_DOWNLOAD_IDS)', ctx);
  assert.equal(hidden.androidQuestDownload, false);
  assert.match(html, /id="androidQuestDownload"[^>]*href="\/v1\/mcp\/helper\/android-quest"/);
});

test('screen-only Android grants cannot include accessibility scene data', () => {
  const protocol = fs.readFileSync(path.join(__dirname, '../../android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java'), 'utf8');
  const sceneHelper = protocol.slice(protocol.indexOf('private JSONObject withGrantedScene('), protocol.indexOf('private JSONObject execute(', protocol.indexOf('private JSONObject withGrantedScene(')));
  assert.match(sceneHelper, /if\(state\.computerControl\(\)&&DeviceControlService\.isReady\(\)\)\s*\{\s*JSONObject scene=DeviceControlService\.scene\(\);\s*frame\.put\("scene",scene\);/);
  assert.match(sceneHelper, /frame\.put\("scene_frame_synchronized",false\)/);
  assert.equal((sceneHelper.match(/DeviceControlService\.scene\(\)/g)||[]).length,1);
  for (const expression of ['screenCapture.screenshot()', 'screenCapture.visionStatus()', 'screenCapture.observe(args)']) {
    assert.ok(protocol.includes('return withGrantedScene('+expression+');'), expression);
    assert.ok(!protocol.includes(expression+'.put("scene"'), expression);
  }
  assert.match(protocol, /JSONObject startedVision=screenCapture\.visionStart\(args\);refreshShare\(\);return withGrantedScene\(startedVision\)/);
  assert.doesNotMatch(protocol, /screenCapture\.visionStart\(args\)\.put\("scene"/);
});
