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
import java.util.concurrent.locks.ReentrantLock;

/** Non-daemon Shizuku UserService. Only the owning app can send typed input. */
public final class QuestHidInputService extends IQuestHidInput.Stub {
    static final String MOUSE_PREFIX = "AILinux HID Mouse ";
    static final String KEYBOARD_PREFIX = "AILinux HID Keyboard ";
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
    private final QuestHidLifetime.Heartbeat heartbeatLease = new QuestHidLifetime.Heartbeat(SystemClock::elapsedRealtime);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final long createdAt = SystemClock.elapsedRealtime();
    private long lastAction;
    private final ReentrantLock reports=new ReentrantLock();
    private final QuestHidPointer pointer=new QuestHidPointer();
    private OutputStream pipe;

    // Pre-v13 fallback cannot determine the owner: fail closed.
    public QuestHidInputService() { ownerUid = -1; startWatchdog(); }
    public QuestHidInputService(Context context) {
        ownerUid = context != null ? context.getApplicationInfo().uid : -1;
        startWatchdog();
    }

    private void startWatchdog() {
        // The lifetime watchdog must not wait behind a potentially blocked report pipe.
        java.util.concurrent.ScheduledExecutorService watchdogs=Executors.newScheduledThreadPool(2);
        watchdogs.scheduleWithFixedDelay(() -> {
            java.lang.Process p = child;
            if (p == null) {
                if (SystemClock.elapsedRealtime() - createdAt > 10_000) terminate();
            } else if (!live()) terminate();
        }, 1, 1, TimeUnit.SECONDS);
        watchdogs.scheduleWithFixedDelay(() -> {
            if(live()&&reports.tryLock()){
                try {releaseExpired();}
                finally {reports.unlock();}
            }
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
        reports.lock();
        try {
            if(closed.get())throw new IllegalStateException("HID service closed");
            // Fixed platform executable and argv only. No shell eval or user command.
            java.lang.Process p = new ProcessBuilder("/system/bin/hid", "-")
                    .redirectErrorStream(true).start();
            pipe = p.getOutputStream();
            heartbeatLease.start();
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
        } finally {reports.unlock();}
    }

    private boolean live() {
        java.lang.Process p = child;
        return !closed.get() && p != null && p.isAlive()
                && heartbeatLease.alive();
    }

    @Override public boolean heartbeat() {
        requireOwner();
        java.lang.Process p = child;
        return !closed.get() && p != null && p.isAlive()
                && heartbeatLease.renew();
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
        if (!live()) throw new IllegalStateException("HID heartbeat or service inactive");
        writeCommand(command);
    }

    private void writeCommand(JSONObject command) throws Exception {
        pipe.write((command.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        pipe.flush();
    }
    // Only fixed zero reports may bypass the expired heartbeat during cleanup.
    private void neutralReport(int id,int size)throws Exception {
        writeCommand(new JSONObject().put("id",id).put("command","report").put("report",bytes(new int[size])));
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

    private boolean releaseExpired(){
        if(!pointer.expired(SystemClock.elapsedRealtime()))return false;
        execute(()->pointer.release(data->report(MOUSE,data)));
        android.util.Log.i("QuestHidInput","mouse hold released: watchdog timeout");
        return true;
    }

    @Override public void move(int dx,int dy) {
        QuestHidCommand.validateMove(dx,dy);
        reports.lock();
        try {
            beginAction();
            // Report emission and hold expiry are serialized with button changes.
            if(releaseExpired())throw new IllegalStateException("Mouse hold expired; start a new drag");
            execute(()->pointer.move(dx,dy,SystemClock.elapsedRealtime(),data->report(MOUSE,data)));
        } finally {reports.unlock();}
    }

    @Override public void mouseDown(int button) {
        QuestHidCommand.validateClick(button,1);
        reports.lock();
        try {
            beginAction();
            releaseExpired();
            pointer.requireReleased();
            execute(()->pointer.down(button,SystemClock.elapsedRealtime(),data->report(MOUSE,data)));
        } finally {reports.unlock();}
    }

    @Override public boolean mouseUp(int button) {
        QuestHidCommand.validateClick(button,1);
        reports.lock();
        try {
            // A release never waits behind the normal input rate limit.
            requireOwner();
            if(!live())throw new IllegalStateException("HID session inactive");
            if(pointer.held()!=0&&pointer.held()!=button)
                throw new IllegalArgumentException("Release the held mouse button");
            boolean reportNeeded = pointer.held()!=0;
            execute(()->pointer.up(button,data->report(MOUSE,data)));
            return reportNeeded;
        } finally {reports.unlock();}
    }

    @Override public int heldButtons() {
        requireOwner();
        reports.lock();
        try {return live()?pointer.held():0;} finally {reports.unlock();}
    }

    @Override public void click(int button, int count) {
        QuestHidCommand.validateClick(button, count);
        reports.lock();
        try {
            beginAction();
            releaseExpired();
            pointer.requireReleased();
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
        } finally {reports.unlock();}
    }

    @Override public void scroll(int detents) {
        QuestHidCommand.validateScroll(detents);
        reports.lock();
        try {
            beginAction();
            releaseExpired();
            pointer.requireReleased();
            execute(() -> report(MOUSE, QuestHidCommand.mouseReport(0, 0, 0, detents)));
        } finally {reports.unlock();}
    }

    @Override public void key(int usage, int modifiers) {
        QuestHidCommand.validateKey(usage, modifiers);
        reports.lock();
        try {
            beginAction();
            releaseExpired();
            pointer.requireReleased();
            execute(() -> {
                try {
                    report(KEYBOARD, QuestHidCommand.keyboardReport(usage, modifiers));
                    SystemClock.sleep(35);
                } finally {
                    report(KEYBOARD, QuestHidCommand.keyboardReport(0, 0));
                }
            });
        } finally {reports.unlock();}
    }

    private void terminate() {
        if (!closed.compareAndSet(false,true)) return;
        heartbeatLease.stop();
        java.lang.Process p = child;
        if (p != null) {
            // A blocked pipe cannot prevent revocation. Independently kill the
            // child if neutral report delivery or pipe close stalls.
            Thread fallback=new Thread(()->{
                SystemClock.sleep(250);
                if(p.isAlive())p.destroyForcibly();
                System.exit(0);
            },"quest-hid-revoke");
            fallback.setDaemon(true);
            fallback.start();
            if(reports.tryLock()){
                try {
                    if(p.isAlive()){
                        pointer.release(data->neutralReport(MOUSE,4));
                        neutralReport(KEYBOARD,8);
                        android.util.Log.i("QuestHidInput","neutral mouse/keyboard reports submitted on termination");
                        SystemClock.sleep(35);
                    }
                }catch(Exception ignored){}
                finally{reports.unlock();}
            }
            // Device removal is the fail-closed fallback even if neutral reports fail.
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
