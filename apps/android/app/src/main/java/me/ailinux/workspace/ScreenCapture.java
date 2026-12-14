package me.ailinux.workspace;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

/**
 * User-consented Android display capture for AILinux Live Vision.
 *
 * MediaProjection stays active after authorization and feeds a small adaptive
 * latest-frame cache. AI observation therefore reads an already encoded frame
 * instead of starting a full-resolution PNG capture for every tool call.
 */
final class ScreenCapture {
    private static final int DEFAULT_MAX_EDGE = 960;
    private static final int DEFAULT_JPEG_QUALITY = 48;
    private static final double DEFAULT_IDLE_FPS = 2.0;
    private static final double DEFAULT_ACTIVE_FPS = 10.0;
    private static final long ACTIVE_BURST_MS = 1600L;

    private final Context context;
    private final Runnable onProjectionStopped;
    private final Runnable onProjectionChanged;
    private final CaptureContinuity continuity = new CaptureContinuity();
    private final HandlerThread thread;
    private final Handler handler;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader reader;
    private ImageReader inFlightReader;
    private int width;
    private int height;
    private int densityDpi;

    private boolean liveVision = true;
    private final LiveVisionFrameState frames = new LiveVisionFrameState();
    private int maxEdge = DEFAULT_MAX_EDGE;
    private int jpegQuality = DEFAULT_JPEG_QUALITY;
    private double idleFps = DEFAULT_IDLE_FPS;
    private double activeFps = DEFAULT_ACTIVE_FPS;
    private long boostUntilMs = 0L;

    private long latestTimestampMs = 0L;
    private long latestHash = Long.MIN_VALUE;
    private int latestWidth = 0;
    private int latestHeight = 0;
    private byte[] latestJpeg;
    private String captureEpoch = "";
    private long latestEncodeMs;

    ScreenCapture(Context context, Runnable onProjectionStopped, Runnable onProjectionChanged) {
        this.context = context.getApplicationContext();
        this.onProjectionStopped = onProjectionStopped;
        this.onProjectionChanged = onProjectionChanged;
        thread = new HandlerThread("ailinux-live-vision");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    synchronized boolean isReady() {
        return projection != null && virtualDisplay != null && reader != null;
    }

    synchronized boolean isVisionActive() {
        return isReady() && liveVision && !continuity.paused();
    }

    synchronized String captureLabel() {
        if (!isReady()) return "Display not authorized";
        if (continuity.paused()) return "Display authorized · system paused; waiting for resume";
        return liveVision ? "Vision authorized and active" : "Display authorized · Live Vision paused";
    }

    synchronized void start(int resultCode, Intent data) throws Exception {
        stopLocked("replacement");
        MediaProjectionManager manager = (MediaProjectionManager) context.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) throw new IllegalStateException("MediaProjection service unavailable");
        MediaProjection next = manager.getMediaProjection(resultCode, data);
        if (next == null) throw new IllegalStateException("screen capture permission was not granted");
        projection = next;
        captureEpoch = java.util.UUID.randomUUID().toString();
        continuity.start(SystemClock.elapsedRealtime());

        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) throw new IllegalStateException("WindowManager unavailable");
        windowManager.getDefaultDisplay().getRealMetrics(metrics);
        width = Math.max(1, metrics.widthPixels);
        height = Math.max(1, metrics.heightPixels);
        densityDpi = Math.max(1, metrics.densityDpi);

        final MediaProjection ownedProjection = next;
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onCapturedContentResize(int newWidth, int newHeight) {
                synchronized (ScreenCapture.this) {
                    if (projection != ownedProjection || !isReady()) return;
                    resizeDisplayLocked(newWidth, newHeight);
                }
            }

            @Override public void onStop() {
                synchronized (ScreenCapture.this) {
                    if (projection != ownedProjection) return;
                    projection = null;
                    recordProjectionEndLocked("system_projection_stop");
                    releaseDisplayLocked();
                    clearFrameLocked();
                }
                if (onProjectionStopped != null) onProjectionStopped.run();
            }
        }, handler);

        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(this::onImageAvailable, handler);
        virtualDisplay = projection.createVirtualDisplay(
                "AILinuxLiveVision",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(),
                new VirtualDisplay.Callback() {
                    @Override public void onPaused() {
                        synchronized (ScreenCapture.this) {
                            if (projection != ownedProjection || !isReady() || !continuity.pause()) return;
                            frames.invalidate(false);
                            notifyAll();
                        }
                        // A system pause preserves projection consent, but not blind HID control.
                        QuestShizukuSupport.setHidTransportReady(false);
                        BugReporter.log("capture_system_paused", "awaiting_system_resume");
                        if (onProjectionChanged != null) onProjectionChanged.run();
                    }

                    @Override public void onResumed() {
                        synchronized (ScreenCapture.this) {
                            if (projection != ownedProjection || !isReady() || !continuity.resume()) return;
                            frames.invalidate(liveVision);
                            notifyAll();
                        }
                        BugReporter.log("capture_system_resumed", "same_projection");
                        if (onProjectionChanged != null) onProjectionChanged.run();
                    }

                    @Override public void onStopped() {
                        synchronized (ScreenCapture.this) {
                            if (projection != ownedProjection) return;
                            stopLocked("system_virtual_display_stop");
                        }
                        if (onProjectionStopped != null) onProjectionStopped.run();
                    }
                },
                handler);
        if (virtualDisplay == null) {
            stopLocked("display_create_failed");
            throw new IllegalStateException("could not create screen capture display");
        }
        liveVision = true;
        frames.requestFrame();
        boostUntilMs = System.currentTimeMillis() + ACTIVE_BURST_MS;
        BugReporter.log("capture_started", "user_authorized");
    }

    private void resizeDisplayLocked(int newWidth, int newHeight) {
        if (Build.VERSION.SDK_INT < 34 || newWidth <= 0 || newHeight <= 0
                || (width == newWidth && height == newHeight)) return;
        ImageReader replacement = null;
        boolean resized = false;
        try {
            replacement = ImageReader.newInstance(newWidth, newHeight, PixelFormat.RGBA_8888, 3);
            replacement.setOnImageAvailableListener(this::onImageAvailable, handler);
            virtualDisplay.resize(newWidth, newHeight, densityDpi);
            resized = true;
            virtualDisplay.setSurface(replacement.getSurface());
            ImageReader old = reader;
            reader = replacement;
            replacement = null;
            width = newWidth;
            height = newHeight;
            frames.invalidate(liveVision);
            latestJpeg = null;
            latestTimestampMs = 0L;
            latestWidth = latestHeight = 0;
            latestHash = Long.MIN_VALUE;
            notifyAll();
            releaseReaderLocked(old);
        } catch (Exception error) {
            if (resized) {
                try {
                    virtualDisplay.resize(width, height, densityDpi);
                    virtualDisplay.setSurface(reader.getSurface());
                } catch (Exception rollbackError) {
                    frames.recordError(rollbackError);
                }
            }
            frames.recordError(error);
        } finally {
            closeReader(replacement);
        }
    }

    private void onImageAvailable(ImageReader source) {
        Image image = null;
        long generation = -1L;
        try {
            final long now = System.currentTimeMillis();
            final int edge;
            final int quality;
            synchronized (this) {
                if (source != reader || !isReady()) return;
                generation = frames.generation();
                // Acquire even when throttled so the ImageReader queue can drain.
                image = source.acquireLatestImage();
                if (image == null) return;
                inFlightReader = source;
                if (continuity.paused()) return;
                continuity.frameReceived(SystemClock.elapsedRealtime());
                long interval = frameIntervalMs(now < boostUntilMs ? activeFps : idleFps);
                if (!frames.begin(liveVision, now, interval)) return;
                edge = maxEdge;
                quality = jpegQuality;
            }

            long encodeStarted = SystemClock.elapsedRealtime();
            EncodedFrame encoded = encodeJpeg(image, edge, quality);
            long encodeMs = SystemClock.elapsedRealtime() - encodeStarted;
            CRC32 crc = new CRC32();
            crc.update(encoded.bytes);
            long hash = crc.getValue();

            synchronized (this) {
                if (source != reader || !isReady() || !frames.isCurrent(generation)) return;
                boolean changed = latestJpeg == null || hash != latestHash ||
                        latestWidth != encoded.width || latestHeight != encoded.height;
                if (!frames.publish(generation, now, changed)) return;
                latestHash = hash;
                latestJpeg = encoded.bytes;
                latestWidth = encoded.width;
                latestHeight = encoded.height;
                latestTimestampMs = now;
                latestEncodeMs = encodeMs;
                notifyAll();
            }
        } catch (Exception error) {
            synchronized (this) {
                if (source == reader && isReady() && frames.isCurrent(generation)) {
                    frames.recordError(error);
                }
            }
        } finally {
            if (image != null) {
                synchronized (this) {
                    try { image.close(); } finally {
                        inFlightReader = null;
                        if (source != reader) closeReader(source);
                    }
                }
            }
        }
    }

    private EncodedFrame encodeJpeg(Image image, int edge, int quality) throws Exception {
        final int width = image.getWidth();
        final int height = image.getHeight();
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int rowPadding = Math.max(0, rowStride - pixelStride * width);
        int paddedWidth = width + rowPadding / Math.max(1, pixelStride);
        Bitmap padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
        try {
            padded.copyPixelsFromBuffer(buffer);
            Bitmap cropped = paddedWidth == width ? padded : Bitmap.createBitmap(padded, 0, 0, width, height);
            try {
                double scale = Math.min(1.0, (double) edge / (double) Math.max(width, height));
                int outWidth = Math.max(1, (int) Math.round(width * scale));
                int outHeight = Math.max(1, (int) Math.round(height * scale));
                Bitmap scaled = (outWidth == width && outHeight == height)
                        ? cropped
                        : Bitmap.createScaledBitmap(cropped, outWidth, outHeight, true);
                try {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, quality, output))
                        throw new IllegalStateException("live vision JPEG encoding failed");
                    byte[] jpeg = output.toByteArray();
                    if (jpeg.length == 0 || jpeg.length > 8 * 1024 * 1024)
                        throw new IllegalStateException("live vision frame is empty or too large");
                    return new EncodedFrame(jpeg, outWidth, outHeight);
                } finally {
                    if (scaled != cropped) scaled.recycle();
                }
            } finally {
                if (cropped != padded) cropped.recycle();
            }
        } finally {
            padded.recycle();
        }
    }

    synchronized void noteInteraction() {
        boostUntilMs = System.currentTimeMillis() + ACTIVE_BURST_MS;
        frames.requestFrame();
    }

    synchronized JSONObject visionStart(JSONObject args) throws Exception {
        if (!isReady()) throw new IllegalStateException("display observation is not active");
        if (args != null) {
            if (args.has("max_edge")) maxEdge = clamp(args.optInt("max_edge", maxEdge), 240, 1920);
            if (args.has("quality")) jpegQuality = clamp(args.optInt("quality", jpegQuality), 20, 85);
            if (args.has("idle_fps")) idleFps = clamp(args.optDouble("idle_fps", idleFps), 0.25, 8.0);
            if (args.has("active_fps")) activeFps = clamp(args.optDouble("active_fps", activeFps), 1.0, 20.0);
        }
        liveVision = true;
        frames.invalidate(true);
        notifyAll();
        boostUntilMs = System.currentTimeMillis() + ACTIVE_BURST_MS;
        return visionStatus();
    }

    synchronized JSONObject visionStop() throws Exception {
        liveVision = false;
        BugReporter.log("capture_stream_paused", "explicit_vision_stop");
        frames.invalidate(false);
        notifyAll();
        return visionStatus();
    }

    synchronized JSONObject visionStatus() throws Exception {
        long now = System.currentTimeMillis();
        return new JSONObject()
                .put("ok", true)
                .put("active", isVisionActive())
                .put("capture_ready", isReady())
                .put("frame_ready", isVisionActive() && latestJpeg != null)
                .put("capture_epoch", captureEpoch)
                .put("encode_latency_ms", latestJpeg == null ? JSONObject.NULL : latestEncodeMs)
                .put("jpeg_bytes", latestJpeg == null ? JSONObject.NULL : latestJpeg.length)
                .put("stream_requested", liveVision && isReady())
                .put("system_paused", continuity.paused())
                .put("projection_state", continuity.state())
                .put("projection_elapsed_ms", continuity.elapsedMs(SystemClock.elapsedRealtime()))
                .put("frame_delivery_age_ms", continuity.deliveryAgeMs(SystemClock.elapsedRealtime()) < 0
                        ? JSONObject.NULL : continuity.deliveryAgeMs(SystemClock.elapsedRealtime()))
                .put("last_projection_end_reason", continuity.endReason())
                .put("frame_id", frames.frameId())
                .put("scene_id", frames.sceneId())
                .put("frame_age_ms", latestTimestampMs == 0 ? JSONObject.NULL : Math.max(0, now - latestTimestampMs))
                .put("width", latestWidth)
                .put("height", latestHeight)
                .put("native_width", width)
                .put("native_height", height)
                .put("encoding", "image/jpeg")
                .put("quality", jpegQuality)
                .put("max_edge", maxEdge)
                .put("idle_fps", idleFps)
                .put("active_fps", activeFps)
                .put("encode_errors", frames.errorCount())
                .put("last_error", frames.lastError() == null ? JSONObject.NULL : frames.lastError())
                .put("burst", now < boostUntilMs)
                .put("source", "android-mediaprojection-live-vision");
    }

    JSONObject observe(JSONObject args) throws Exception {
        long after = args == null ? -1L : args.optLong("after_frame_id", -1L);
        int waitMs = args == null ? 0 : clamp(args.optInt("wait_ms", 0), 0, 1500);
        boolean visual = args == null || args.optBoolean("visual", true);

        synchronized (this) {
            if (!isReady()) throw new IllegalStateException("display observation is not active");
            if (continuity.paused()) throw new IllegalStateException("Display remains authorized but is temporarily paused by Android");
            if (!liveVision) throw new IllegalStateException("live vision is stopped; call vision_start first");
            final MediaProjection observedProjection = projection;
            if (latestJpeg == null || (waitMs > 0 && after >= frames.frameId())) frames.requestFrame();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
            while ((latestJpeg == null || (after >= 0 && frames.frameId() <= after)) && waitMs > 0) {
                long remainingNs = deadline - System.nanoTime();
                if (remainingNs <= 0) break;
                long remainingMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNs));
                wait(remainingMs);
                checkObservationLocked(observedProjection);
            }
            if (latestJpeg == null) {
                frames.requestFrame();
                long fallbackDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(800);
                while (latestJpeg == null) {
                    long remainingNs = fallbackDeadline - System.nanoTime();
                    if (remainingNs <= 0) break;
                    wait(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNs)));
                    checkObservationLocked(observedProjection);
                }
            }
            if (latestJpeg == null) throw new IllegalStateException("live vision has not produced a frame yet");
            return frameJson(visual, after);
        }
    }

    private void checkObservationLocked(MediaProjection observedProjection) {
        if (projection != observedProjection || !isVisionActive())
            throw new IllegalStateException("live vision session changed while waiting for a frame");
    }

    JSONObject screenshot() throws Exception {
        synchronized (this) {
            if (!isReady()) throw new IllegalStateException("display observation is not active");
            if (continuity.paused()) throw new IllegalStateException("Display remains authorized but is temporarily paused by Android");
            final MediaProjection observedProjection = projection;
            if (latestJpeg == null || LiveVisionFrameState.isStale(latestTimestampMs, System.currentTimeMillis())) {
                frames.requestFrame();
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1200);
                while (latestJpeg == null || LiveVisionFrameState.isStale(latestTimestampMs, System.currentTimeMillis())) {
                    long remainingNs = deadline - System.nanoTime();
                    if (remainingNs <= 0) break;
                    wait(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNs)));
                    if (projection != observedProjection || !isReady() || continuity.paused())
                        throw new IllegalStateException("screen capture session changed while waiting for a frame");
                    if (latestJpeg == null || LiveVisionFrameState.isStale(latestTimestampMs, System.currentTimeMillis()))
                        frames.requestFrame();
                }
            }
            if (latestJpeg == null) throw new IllegalStateException("screen capture returned no frame");
            JSONObject result = frameJson(true, -1L);
            return result.put("fallback", result.getBoolean("stale"));
        }
    }

    private JSONObject frameJson(boolean visual, long afterFrameId) throws Exception {
        long now = System.currentTimeMillis();
        long age = latestTimestampMs == 0 ? -1 : Math.max(0, now - latestTimestampMs);
        JSONObject out = new JSONObject()
                .put("ok", true)
                .put("capture_epoch", captureEpoch)
                .put("encode_latency_ms", latestEncodeMs)
                .put("jpeg_bytes", latestJpeg.length)
                .put("frame_id", frames.frameId())
                .put("scene_id", frames.sceneId())
                .put("changed", frames.changedSince(afterFrameId))
                .put("stale", LiveVisionFrameState.isStale(latestTimestampMs, now))
                .put("timestamp_ms", latestTimestampMs)
                .put("frame_age_ms", age)
                .put("width", latestWidth)
                .put("height", latestHeight)
                .put("native_width", width)
                .put("native_height", height)
                .put("source", "android-mediaprojection-live-vision");
        if (visual) {
            out.put("mime", "image/jpeg");
            out.put("data", Base64.encodeToString(latestJpeg, Base64.NO_WRAP));
        }
        return out;
    }

    synchronized void stop() {
        stopLocked("explicit_local_stop");
    }

    synchronized void shutdown() {
        stopLocked("service_destroyed");
        thread.quitSafely();
    }

    private void recordProjectionEndLocked(String reason) {
        if (!continuity.running()) return;
        long elapsed = continuity.elapsedMs(SystemClock.elapsedRealtime());
        continuity.stop(reason);
        BugReporter.log("capture_ended", "reason="+reason+" elapsed_ms="+elapsed);
    }

    private void stopLocked(String reason) {
        MediaProjection old = projection;
        projection = null;
        recordProjectionEndLocked(reason);
        releaseDisplayLocked();
        clearFrameLocked();
        if (old != null) {
            try { old.stop(); } catch (Exception ignored) { }
        }
    }

    private void releaseDisplayLocked() {
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Exception ignored) { }
            virtualDisplay = null;
        }
        ImageReader old = reader;
        reader = null;
        releaseReaderLocked(old);
    }

    private void releaseReaderLocked(ImageReader source) {
        // ImageReader.close invalidates acquired Image buffers. Let the encoder
        // release its image first; its finally block closes the retired reader.
        if (source != null && source == inFlightReader) {
            try { source.setOnImageAvailableListener(null, null); } catch (Exception ignored) { }
        } else {
            closeReader(source);
        }
    }

    private static void closeReader(ImageReader source) {
        if (source != null) {
            try { source.setOnImageAvailableListener(null, null); } catch (Exception ignored) { }
            try { source.close(); } catch (Exception ignored) { }
        }
    }

    private void clearFrameLocked() {
        latestJpeg = null;
        latestEncodeMs = 0L;
        latestWidth = 0;
        latestHeight = 0;
        latestTimestampMs = 0L;
        latestHash = Long.MIN_VALUE;
        frames.reset();
        notifyAll();
    }

    private static long frameIntervalMs(double fps) {
        return Math.max(40L, Math.round(1000.0 / Math.max(0.1, fps)));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    private static final class EncodedFrame {
        final byte[] bytes;
        final int width;
        final int height;
        EncodedFrame(byte[] bytes, int width, int height) {
            this.bytes = bytes;
            this.width = width;
            this.height = height;
        }
    }
}
