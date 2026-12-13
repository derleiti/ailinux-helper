package me.ailinux.workspace;

import android.content.Context;
import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Non-daemon Shizuku UserService. Only the owning app can send typed input. */
public final class QuestHidInputService extends IQuestHidInput.Stub {
    static final long SESSION_MS = 10 * 60_000L;
    static final String MOUSE_PREFIX = "AILinux HID Mouse ";
    static final String KEYBOARD_PREFIX = "AILinux HID Keyboard ";
    private static final long HEARTBEAT_MS = 5000L;
    private static final int MOUSE = 1, KEYBOARD = 2;

    private static final int[] MOUSE_DESCRIPTOR = {
        0x05,0x01,0x09,0x02,0xa1,0x01,0x09,0x01,0xa1,0x00,0x05,0x09,
        0x19,0x01,0x29,0x03,0x15,0x00,0x25,0x01,0x95,0x03,0x75,0x01,
        0x81,0x02,0x95,0x01,0x75,0x05,0x81,0x03,0x05,0x01,0x09,0x30,
        0x09,0x31,0x09,0x38,0x15,0x81,0x25,0x7f,0x75,0x08,0x95,0x03,
        0x81,0x06,0xc0,0xc0
    };
    private static final int[] KEYBOARD_DESCRIPTOR = {
        0x05,0x01,0x09,0x06,0xa1,0x01,0x05,0x07,0x19,0xe0,0x29,0xe7,
        0x15,0x00,0x25,0x01,0x75,0x01,0x95,0x08,0x81,0x02,0x95,0x01,
        0x75,0x08,0x81,0x03,0x95,0x06,0x75,0x08,0x15,0x00,0x25,0x65,
        0x05,0x07,0x19,0x00,0x29,0x65,0x81,0x00,0xc0
    };

    private final int ownerUid;
    private volatile java.lang.Process child;
    private volatile long expiresAt, lastHeartbeat;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final long createdAt = SystemClock.elapsedRealtime();
    private long lastAction;
    private OutputStream pipe;

    // Pre-v13 fallback cannot determine the owner: fail closed.
    public QuestHidInputService() { ownerUid = -1; startWatchdog(); }
    public QuestHidInputService(Context context) {
        ownerUid = context != null ? context.getApplicationInfo().uid : -1;
        startWatchdog();
    }

    private void startWatchdog() {
        Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(() -> {
            java.lang.Process p = child;
            if (p == null) {
                if (SystemClock.elapsedRealtime() - createdAt > 10_000) terminate();
            } else if (!live()) terminate();
        }, 1, 1, TimeUnit.SECONDS);
    }

    private void requireOwner() {
        if (Process.myUid() != 2000 || ownerUid < 10000 || Binder.getCallingUid() != ownerUid)
            throw new SecurityException("HID service caller not authorized");
    }

    @Override public synchronized void start(String nonce) {
        requireOwner();
        if (closed.get() || child != null || nonce == null || !nonce.matches("[0-9a-f]{16}"))
            throw new IllegalStateException("Invalid or already started HID session");
        if (QuestHidProbe.probe("/dev/uhid") != QuestHidProbe.Access.OPENABLE)
            throw new IllegalStateException("UHID unavailable to the authorized Shizuku service");
        try {
            // Fixed platform executable and argv only. No shell eval or user command.
            java.lang.Process p = new ProcessBuilder("/system/bin/hid", "-")
                    .redirectErrorStream(true).start();
            pipe = p.getOutputStream();
            long now = SystemClock.elapsedRealtime();
            expiresAt = now + SESSION_MS;
            lastHeartbeat = now;
            child = p;
            Thread drain = new Thread(() -> {
                byte[] buffer = new byte[1024];
                try (java.io.InputStream in = p.getInputStream()) {
                    while (in.read(buffer) != -1) { /* bounded, discarded diagnostics */ }
                } catch (Exception ignored) { }
            }, "quest-hid-drain");
            drain.setDaemon(true);
            drain.start();
            register(MOUSE, MOUSE_PREFIX + nonce, MOUSE_DESCRIPTOR);
            register(KEYBOARD, KEYBOARD_PREFIX + nonce, KEYBOARD_DESCRIPTOR);
        } catch (Exception e) {
            terminate();
            throw new IllegalStateException("Failed to start fixed UHID devices", e);
        }
    }

    private boolean live() {
        java.lang.Process p = child;
        long now = SystemClock.elapsedRealtime();
        return !closed.get() && p != null && p.isAlive() && now < expiresAt
                && now - lastHeartbeat < HEARTBEAT_MS;
    }

    @Override public boolean heartbeat() {
        requireOwner();
        if (!live()) return false;
        lastHeartbeat = SystemClock.elapsedRealtime();
        return true;
    }

    private void register(int id, String name, int[] descriptor) throws Exception {
        send(new JSONObject().put("id", id).put("command", "register")
                .put("name", name).put("vid", 0).put("pid", id)
                .put("bus", "usb").put("descriptor", bytes(descriptor)));
    }

    private static JSONArray bytes(int[] data) {
        JSONArray out = new JSONArray();
        for (int b : data) out.put(b);
        return out;
    }

    private void send(JSONObject command) throws Exception {
        if (!live()) throw new IllegalStateException("HID session expired");
        pipe.write((command.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        pipe.flush();
    }

    private void report(int id, int[] data) throws Exception {
        send(new JSONObject().put("id", id).put("command", "report").put("report", bytes(data)));
    }

    private void beginAction() {
        requireOwner();
        if (!live()) throw new IllegalStateException("HID session inactive");
        long now = SystemClock.elapsedRealtime();
        if (now - lastAction < 20) throw new IllegalStateException("HID rate limit");
        lastAction = now;
    }

    private interface Operation { void run() throws Exception; }
    private void execute(Operation action) {
        try { action.run(); }
        catch (Exception e) {
            terminate();
            throw new IllegalStateException("HID report failed; devices removed", e);
        }
    }

    @Override public synchronized void move(int dx, int dy) {
        QuestHidCommand.validateMove(dx, dy);
        beginAction();
        execute(() -> {
            int x = dx, y = dy;
            while (x != 0 || y != 0) {
                int a = QuestHidCommand.chunk(x), b = QuestHidCommand.chunk(y);
                report(MOUSE, QuestHidCommand.mouseReport(0, a, b, 0));
                x -= a; y -= b;
            }
        });
    }

    @Override public synchronized void click(int button, int count) {
        QuestHidCommand.validateClick(button, count);
        beginAction();
        execute(() -> {
            for (int i = 0; i < count; i++) {
                try {
                    report(MOUSE, QuestHidCommand.mouseReport(button, 0, 0, 0));
                    SystemClock.sleep(35);
                } finally {
                    report(MOUSE, QuestHidCommand.mouseReport(0, 0, 0, 0));
                }
                if (i + 1 < count) SystemClock.sleep(75);
            }
        });
    }

    @Override public synchronized void scroll(int detents) {
        QuestHidCommand.validateScroll(detents);
        beginAction();
        execute(() -> report(MOUSE, QuestHidCommand.mouseReport(0, 0, 0, detents)));
    }

    @Override public synchronized void key(int usage, int modifiers) {
        QuestHidCommand.validateKey(usage, modifiers);
        beginAction();
        execute(() -> {
            try {
                report(KEYBOARD, QuestHidCommand.keyboardReport(usage, modifiers));
                SystemClock.sleep(35);
            } finally {
                report(KEYBOARD, QuestHidCommand.keyboardReport(0, 0));
            }
        });
    }

    private void terminate() {
        if (!closed.compareAndSet(false,true)) return;
        java.lang.Process p = child;
        if (p != null) {
            // Closing stdin / terminating hid unregisters its devices and releases input.
            p.destroy();
            try { p.getOutputStream().close(); } catch (Exception ignored) { }
            if (p.isAlive()) p.destroyForcibly();
        }
        System.exit(0);
    }

    @Override public void destroy() {
        if (Binder.getCallingUid() != ownerUid && Binder.getCallingUid() != 2000)
            throw new SecurityException("HID service caller not authorized");
        terminate();
    }
}
