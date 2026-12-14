'use strict';

const { BrowserWindow, session } = require('electron');
const path = require('node:path');
const { createHash, randomUUID } = require('node:crypto');
const { performance } = require('node:perf_hooks');

const CAPTURE_PARTITION = 'persist:ailinux-live-vision';

function captureErrorMessage(error, stage) {
  const name = typeof error?.name === 'string' ? error.name.slice(0, 80) : '';
  const message = (typeof error?.message === 'string' ? error.message :
    typeof error === 'string' ? error : '').slice(0, 400);
  const detail = message && message !== '[object Object]' ? message : 'renderer returned no usable error detail';
  return stage + ': ' + (name && name !== 'Error' ? name + ': ' : '') + detail;
}

/** Low-bandwidth latest-frame cache shared by Linux, Windows and macOS Electron helpers.
 *
 * A single getDisplayMedia stream is kept alive for the lifetime of the Helper.
 * This is critical on Wayland: desktopCapturer.getSources() maps to the XDG
 * ScreenCast portal there and starting it once per frame re-opens the KDE/GNOME
 * source chooser forever. Frames are pulled from the already-authorized stream.
 */
class DesktopLiveVision {
  constructor({ desktopCapturer, screen, onEvent = null }) {
    this.desktopCapturer = desktopCapturer;
    this.screen = screen;
    this.onEvent = typeof onEvent === 'function' ? onEvent : null;
    this.active = false;
    this.timer = null;
    this.frame = null;
    this.frameId = 0;
    this.sceneId = 0;
    this.lastHash = '';
    this.boostUntil = 0;
    this.captureBusy = false;
    this.capturePromise = null;
    this.captureWindow = null;
    this.captureSessionConfigured = false;
    this.streamReady = false;
    this.lastError = '';
    this.captureErrors = 0;
    this.captureGeneration = 0;
    this.captureEpoch = randomUUID();
    this.captureStage = 'idle';
    this.config = { maxEdge: 960, quality: 48, idleFps: 2, activeFps: 10 };
  }

  _event(type, detail = {}) {
    try { this.onEvent?.(type, detail); } catch {}
  }

  _clamp(v, min, max, fallback) {
    const n = Number(v);
    return Number.isFinite(n) ? Math.max(min, Math.min(max, n)) : fallback;
  }

  configure(args = {}) {
    if (args.max_edge !== undefined) this.config.maxEdge = Math.round(this._clamp(args.max_edge, 240, 1920, this.config.maxEdge));
    if (args.quality !== undefined) this.config.quality = Math.round(this._clamp(args.quality, 20, 85, this.config.quality));
    if (args.idle_fps !== undefined) this.config.idleFps = this._clamp(args.idle_fps, 0.25, 8, this.config.idleFps);
    if (args.active_fps !== undefined) this.config.activeFps = this._clamp(args.active_fps, 1, 20, this.config.activeFps);
  }

  async start(args = {}) {
    const generation = this.captureGeneration;
    this.configure(args);
    this.active = true;
    this.lastError = '';
    this.captureStage = 'starting';
    this.boostUntil = Date.now() + 1600;
    try {
      const frame = await this._capture();
      if (!frame || generation !== this.captureGeneration || !this.active)
        throw new Error('display selection changed or produced no frame');
    } catch (error) {
      if (generation === this.captureGeneration) {
        this.active = false;
        this.lastError = captureErrorMessage(error, this.captureStage);
        this._event('capture_error', { error: this.lastError, epoch: this.captureEpoch });
      }
      throw error;
    }
    if (generation !== this.captureGeneration) throw new Error('display grant revoked during capture start');
    this._schedule(0);
    this._event('vision_started', { backend: 'persistent-display-media' });
    return this.status();
  }

  stop() {
    this.active = false;
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    // Deliberately keep the authorized MediaStream alive. Restarting Live Vision
    // can then reuse the same portal grant instead of opening another picker.
    this._event('vision_stopped', { stream_retained: this.streamReady });
    return this.status();
  }

  revoke() {
    this.captureGeneration++;
    this.captureEpoch = randomUUID();
    this.captureStage = 'revoked';
    this.capturePromise = null;
    this.captureBusy = false;
    this.stop();
    const previous = this.captureWindow;
    this.captureWindow = null;
    this.streamReady = false;
    this.frame = null;
    this.lastHash = '';
    if (previous && !previous.isDestroyed()) {
      try { previous.destroy(); } catch {}
    }
    return this.status();
  }

  noteInteraction() {
    this.boostUntil = Date.now() + 1600;
    if (this.active) this._schedule(0);
  }

  displayMapping() {
    const frame = this.frame;
    if (!frame || typeof this.screen.getAllDisplays !== 'function') return { verified: false, reason: 'no captured display geometry' };
    const matches = this.screen.getAllDisplays().filter(d =>
      Math.abs(Math.round(d.size.width * d.scaleFactor) - frame.native_width) <= 1 &&
      Math.abs(Math.round(d.size.height * d.scaleFactor) - frame.native_height) <= 1);
    if (matches.length !== 1 || frame.capture_surface === 'window') return { verified: false, reason: 'captured display cannot be uniquely identified' };
    const display = matches[0], primary = this.screen.getPrimaryDisplay();
    return { verified: false, candidate_display_id: String(display.id), primary_candidate: display.id === primary.id,
      logical_bounds: display.bounds, scale_factor: display.scaleFactor,
      reason: 'geometry match only; pointer mapping requires hardware verification' };
  }

  portalMapping() {
    const frame = this.frame;
    if (!this.active || !this.streamReady || !frame || frame.capture_surface !== 'monitor' ||
        Date.now() - frame.timestamp_ms > 1500) return null;
    const candidate = this.displayMapping();
    const bounds = candidate.logical_bounds;
    if (!candidate.candidate_display_id || !bounds ||
        ![bounds.x,bounds.y,bounds.width,bounds.height,frame.native_width,frame.native_height].every(Number.isInteger) ||
        bounds.width <= 0 || bounds.height <= 0) return null;
    return { position: [bounds.x,bounds.y], logical_size: [bounds.width,bounds.height],
      native_size: [frame.native_width,frame.native_height] };
  }

  status() {
    const now = Date.now();
    const primary = this.screen.getPrimaryDisplay();
    return {
      ok: true,
      active: this.active,
      capture_ready: Boolean(this.active && this.streamReady && this.frame),
      capture_epoch: this.captureEpoch,
      capture_stage: this.captureStage,
      capture_latency_ms: this.frame?.capture_latency_ms ?? null,
      jpeg_bytes: this.frame?.jpeg_bytes ?? null,
      frame_id: this.frameId,
      scene_id: this.sceneId,
      frame_age_ms: this.frame ? Math.max(0, now - this.frame.timestamp_ms) : null,
      width: this.frame?.width || 0,
      height: this.frame?.height || 0,
      native_width: this.frame?.native_width || primary?.size?.width || 0,
      native_height: this.frame?.native_height || primary?.size?.height || 0,
      encoding: 'image/jpeg',
      quality: this.config.quality,
      max_edge: this.config.maxEdge,
      idle_fps: this.config.idleFps,
      active_fps: this.config.activeFps,
      burst: now < this.boostUntil,
      source: `electron-persistent-display-media-${process.platform}`,
      capture_backend: 'persistent-display-media',
      stream_ready: this.streamReady,
      last_error: this.lastError || '',
      capture_errors: this.captureErrors,
      display_mapping: this.displayMapping(),
      portal_mapping_candidate: Boolean(this.portalMapping()),
      scene: { available: false, adapter: process.platform, reason: process.platform === 'linux' ? 'request computer_observe for an optional AT-SPI scene' : 'native accessibility adapter unavailable' },
    };
  }

  async observe(args = {}) {
    if (!this.active) throw new Error('live vision is stopped; call vision_start first');
    const generation = this.captureGeneration;
    const after = Number.isFinite(Number(args.after_frame_id)) ? Number(args.after_frame_id) : -1;
    const waitMs = Math.round(this._clamp(args.wait_ms, 0, 1500, 0));
    if (!this.frame || (after >= 0 && this.frameId <= after)) {
      await this._capture();
      if (after >= 0 && this.frameId <= after && waitMs > 0) await new Promise(resolve => setTimeout(resolve, waitMs));
      if (after >= 0 && this.frameId <= after) await this._capture();
    }
    if (generation !== this.captureGeneration || !this.active) throw new Error('display observation revoked');
    if (!this.frame) throw new Error('live vision has not produced a frame yet');
    const visual = args.visual !== false;
    const status = this.status();
    const staleAfter = Math.max(1000, Math.ceil(2000 / (status.burst ? this.config.activeFps : this.config.idleFps)));
    const out = { ...this.frame, ...status, changed: after < 0 || this.frameId > after, stale: status.frame_age_ms > staleAfter };
    if (!visual) { delete out.data; delete out.mime; }
    return out;
  }

  async screenshot() {
    const generation = this.captureGeneration;
    if (!this.frame || Date.now() - this.frame.timestamp_ms > 1000) await this._capture();
    if (generation !== this.captureGeneration || !this.active) throw new Error('display observation revoked');
    if (!this.frame) throw new Error('no screen capture source available');
    return { ...this.frame, frame_age_ms: Math.max(0, Date.now() - this.frame.timestamp_ms), fallback: true, source: `electron-persistent-display-media-${process.platform}` };
  }

  _schedule(delay = null) {
    if (!this.active) return;
    if (this.timer) clearTimeout(this.timer);
    const fps = Date.now() < this.boostUntil ? this.config.activeFps : this.config.idleFps;
    const ms = delay === null ? Math.max(50, Math.round(1000 / fps)) : delay;
    const generation = this.captureGeneration;
    this.timer = setTimeout(async () => {
      if (generation !== this.captureGeneration || !this.active) return;
      this.timer = null;
      try {
        await this._capture();
      } catch (error) {
        // Never hammer the desktop portal after a revoked/cancelled capture.
        // The old implementation swallowed the error and scheduled another
        // getSources() immediately, creating the observed chooser loop.
        if (generation !== this.captureGeneration) return;
        this.lastError = captureErrorMessage(error, this.captureStage);
        this.active = false;
        this._event('capture_error', { error: this.lastError, stopped: true });
        return;
      }
      if (generation === this.captureGeneration) this._schedule();
    }, ms);
    this.timer.unref?.();
  }

  _configureCaptureSession() {
    if (this.captureSessionConfigured) return;
    const ses = session.fromPartition(CAPTURE_PARTITION);
    ses.setDisplayMediaRequestHandler(async (_request, callback) => {
      try {
        // Fallback for platforms without a native system picker. This runs once
        // when the MediaStream is created, never in the frame loop.
        const sources = await this.desktopCapturer.getSources({
          types: ['screen'], thumbnailSize: { width: 0, height: 0 }, fetchWindowIcons: false,
        });
        callback(sources.length ? { video: sources[0] } : {});
      } catch (error) {
        this._event('capture_source_error', { error: captureErrorMessage(error, 'source_picker'), epoch: this.captureEpoch });
        callback({});
      }
    // Electron documents useSystemPicker as a native macOS picker. On Linux,
    // Chromium's getDisplayMedia/desktopCapturer path is what reaches the XDG
    // ScreenCast portal and PipeWire under Wayland, including its user prompt.
    }, { useSystemPicker: process.platform === 'darwin' });
    this.captureSessionConfigured = true;
  }

  async _ensureCaptureStream(generation) {
    if (this.captureWindow && !this.captureWindow.isDestroyed() && this.streamReady) return;
    this.captureStage = 'source_picker';
    this.captureEpoch = randomUUID();
    this.frame = null;
    this.lastHash = '';
    this._configureCaptureSession();
    if (this.captureWindow && !this.captureWindow.isDestroyed()) {
      try { this.captureWindow.destroy(); } catch {}
    }
    this.captureWindow = new BrowserWindow({
      show: false,
      width: 32,
      height: 32,
      webPreferences: {
        partition: CAPTURE_PARTITION,
        nodeIntegration: false,
        contextIsolation: true,
        sandbox: true,
        backgroundThrottling: false,
        devTools: false,
      },
    });
    const capture = this.captureWindow;
    capture.on('closed', () => {
      if (this.captureWindow !== capture) return;
      this.captureWindow = null;
      this.streamReady = false;
    });
    await capture.loadFile(path.join(__dirname, 'capture.html'));
    if (generation !== this.captureGeneration || capture !== this.captureWindow) throw new Error('display grant revoked');
    const meta = await capture.webContents.executeJavaScript(`(async () => { try {
      if (window.__ailinuxStream && window.__ailinuxStream.getVideoTracks().some(t => t.readyState === 'live')) {
        const v = document.getElementById('v');
        return { width: v.videoWidth || 0, height: v.videoHeight || 0, reused: true };
      }
      const stream = await navigator.mediaDevices.getDisplayMedia({ audio: false, video: true });
      const v = document.getElementById('v');
      window.__ailinuxStream = stream;
      v.srcObject = stream;
      await v.play();
      if (!v.videoWidth || !v.videoHeight) await new Promise(resolve => {
        const done = () => { v.removeEventListener('loadedmetadata', done); resolve(); };
        v.addEventListener('loadedmetadata', done, { once: true });
        setTimeout(done, 1500);
      });
      const track = stream.getVideoTracks()[0];
      track?.addEventListener('ended', () => { window.__ailinuxStreamEnded = true; });
      return { width: v.videoWidth || 0, height: v.videoHeight || 0, reused: false };
    } catch (e) { return { capture_error: { name: String(e?.name || 'Error'), message: String(e?.message || 'capture failed') } }; } })()`, true);
    if (generation !== this.captureGeneration || capture !== this.captureWindow) throw new Error('display grant revoked');
    if (meta?.capture_error) throw new Error(captureErrorMessage(meta.capture_error, 'getDisplayMedia'));
    this.streamReady = true;
    this._event('capture_stream_ready', { width: meta?.width, height: meta?.height, epoch: this.captureEpoch });
  }

  _capture() {
    if (this.capturePromise) return this.capturePromise;
    const generation = this.captureGeneration;
    this.captureBusy = true;
    const task = this._captureFrame(generation);
    this.capturePromise = task;
    const clear = () => {
      if (this.capturePromise === task) { this.capturePromise = null; this.captureBusy = false; }
    };
    task.then(clear, clear);
    return task;
  }

  async _captureFrame(generation) {
    const started = performance.now();
    try {
      await this._ensureCaptureStream(generation);
      if (generation !== this.captureGeneration) throw new Error('display grant revoked');
      if (!this.captureWindow || this.captureWindow.isDestroyed()) throw new Error('capture renderer unavailable');
      this.captureStage = 'frame_capture';
      const maxEdge = this.config.maxEdge;
      const quality = this.config.quality / 100;
      const raw = await this.captureWindow.webContents.executeJavaScript(`(() => { try {
        const stream = window.__ailinuxStream;
        const v = document.getElementById('v');
        if (!stream || window.__ailinuxStreamEnded || !stream.getVideoTracks().some(t => t.readyState === 'live')) {
          throw new Error('screen capture stream ended');
        }
        const nw = v.videoWidth || 0, nh = v.videoHeight || 0;
        if (!nw || !nh) throw new Error('screen capture frame is not ready');
        const scale = Math.min(1, ${maxEdge} / Math.max(nw, nh));
        const width = Math.max(1, Math.round(nw * scale));
        const height = Math.max(1, Math.round(nh * scale));
        const c = document.getElementById('c');
        c.width = width; c.height = height;
        const ctx = c.getContext('2d', { alpha: false });
        ctx.drawImage(v, 0, 0, width, height);
        return { data: c.toDataURL('image/jpeg', ${quality}), width, height, native_width: nw, native_height: nh,
          capture_surface: stream.getVideoTracks()[0]?.getSettings()?.displaySurface || 'unknown' };
      } catch (e) { return { capture_error: { name: String(e?.name || 'Error'), message: String(e?.message || 'frame capture failed') } }; } })()`, true);
      if (generation !== this.captureGeneration) throw new Error('display grant revoked');
      if (raw?.capture_error) throw new Error(captureErrorMessage(raw.capture_error, 'renderer_frame'));
      const data = String(raw?.data || '').replace(/^data:image\/jpeg;base64,/, '');
      if (!data) throw new Error('screen capture produced no JPEG data');
      const jpeg = Buffer.from(data, 'base64');
      // JPEG headers alone do not identify changed screen content.
      const hash = createHash('sha256').update(jpeg).digest('hex');
      this.frameId += 1;
      if (hash !== this.lastHash) this.sceneId += 1;
      this.lastHash = hash;
      this.lastError = '';
      this.captureStage = 'ready';
      this.frame = {
        ok: true,
        mime: 'image/jpeg',
        data,
        width: Number(raw.width) || 0,
        height: Number(raw.height) || 0,
        native_width: Number(raw.native_width) || 0,
        native_height: Number(raw.native_height) || 0,
        capture_surface: String(raw.capture_surface || 'unknown'),
        capture_epoch: this.captureEpoch,
        capture_latency_ms: Math.round(performance.now() - started),
        jpeg_bytes: jpeg.length,
        frame_id: this.frameId,
        scene_id: this.sceneId,
        timestamp_ms: Date.now(),
        source: `electron-persistent-display-media-${process.platform}`,
        capture_backend: 'persistent-display-media',
        scene: { available: false, adapter: process.platform, reason: process.platform === 'linux' ? 'request computer_observe for an optional AT-SPI scene' : 'native accessibility adapter unavailable' },
      };
      return this.frame;
    } catch (error) {
      if (generation === this.captureGeneration) {
        this.streamReady = false;
        this.captureErrors += 1;
        this.lastError = captureErrorMessage(error, this.captureStage);
        this.active = false;
      }
      throw new Error(captureErrorMessage(error, this.captureStage));
    }
  }

}

module.exports = { DesktopLiveVision, captureErrorMessage };
