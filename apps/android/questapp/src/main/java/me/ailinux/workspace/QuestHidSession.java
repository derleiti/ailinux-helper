package me.ailinux.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Local, temporary opt-in for a separately authorized virtual HID peripheral. */
final class QuestHidSession {
    private final Context context;
    private final StateStore state;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Session current;
    private final QuestHidLifetime.Connection connection = new QuestHidLifetime.Connection(SystemClock::elapsedRealtime);
    private volatile String detail = "Virtual HID disabled.";
    private volatile RegistrationSnapshot lastRegistration = new RegistrationSnapshot();
    private long generation;

    QuestHidSession(Context context) {
        this.context = context.getApplicationContext();
        state = new StateStore(context);
        Shizuku.addBinderDeadListener(() -> revoke("Shizuku disconnected."));
    }

    private boolean authorizedShell() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.getVersion() >= 13
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    && Shizuku.getUid() == 2000;
        } catch (RuntimeException e) { return false; }
    }

    private String blocker() {
        PowerManager power=context.getSystemService(PowerManager.class);
        KeyguardManager keyguard=context.getSystemService(KeyguardManager.class);
        return QuestHidReadiness.blocker(connection.ready(),WorkspaceService.isActive(),
                state.screenObserve()&&WorkspaceService.isVisionActive(),authorizedShell(),
                power!=null&&power.isInteractive(),
                keyguard!=null&&!keyguard.isKeyguardLocked()&&!keyguard.isDeviceLocked());
    }
    private boolean eligible(){return blocker().isEmpty();}

    private void changed(String reason) {
        BugReporter.log("quest_hid_state",reason);
        WorkspaceService.refreshQuestCapabilities();
    }

    synchronized void setTransportReady(boolean value) {
        connection.setReady(value);
        if (!value) revoke("AI connection stopped; virtual HID disabled.");
    }

    void noteTransportInbound() { connection.noteInbound(); }

    void stopByUser() { revoke("Virtual HID stopped by user."); }

    private boolean valid(Session s) {
        return s != null && current == s && connection.matches(s.connectionEpoch)
                && eligible();
    }

    boolean ready() {
        Session s = current;
        return s != null && s.active && valid(s) && s.binder != null && s.binder.isBinderAlive();
    }

    long capture() {
        Session s = current;
        return s != null && ready() && current == s ? s.generation : -1;
    }

    private synchronized Session allocate(long consentEpoch) {
        if (current != null || !connection.matches(consentEpoch) || !eligible()) return null;
        Session s = new Session(++generation, consentEpoch);
        lastRegistration = new RegistrationSnapshot();
        current = s;
        detail = "Registering temporary virtual mouse and keyboard…";
        BugReporter.log("quest_hid_state","local consent accepted; registering devices");
        return s;
    }

    synchronized void revoke(String reason) {
        connection.invalidateConsent();
        Session s = current;
        if (s == null) return;
        current = null;
        s.active = false;
        detail = reason;
        main.post(s::cleanup);
        changed("revoked: "+reason);
    }

    private synchronized void revoke(Session expected, String reason) {
        if (current == expected) revoke(reason);
    }

    JSONObject status() throws Exception {
        Session s = current;
        boolean active = ready();
        return new JSONObject().put("hid_input_ready", active)
                .put("session_active", active)
                .put("transport_ready", connection.ready())
                .put("requires_live_vision", true)
                .put("local_opt_in_required", true)
                .put("readiness_blocker",blocker())
                .put("local_status",active?"active":s==null?"inactive":"registering")
                .put("device_registration", (s == null ? lastRegistration : s.registration).json(s != null))
                .put("visible_mouse_effect_verified", false)
                .put("visible_keyboard_effect_verified", false)
                .put("status_detail",detail)
                .put("session_lifetime", "while_connected")
                .put("session_remaining_ms", active ? JSONObject.NULL : 0)
                .put("session_elapsed_ms", active && s != null
                        ? Math.max(0, SystemClock.elapsedRealtime() - s.startedAt) : 0)
                .put("pointer_mode", "relative")
                .put("supported_actions", new JSONArray().put("move").put("click")
                        .put("double_click").put("scroll").put("key").put("mouse_down").put("mouse_up"))
                .put("drag_idle_timeout_ms",QuestHidPointer.IDLE_MS)
                .put("drag_max_hold_ms",QuestHidPointer.MAX_HOLD_MS)
                .put("held_mouse_buttons",active&&s!=null?s.heldButtons:0)
                .put("max_relative_move", QuestHidCommand.MAX_MOVE)
                .put("scroll_unit", "detents_positive_down");
    }

    void addControls(Activity activity, LinearLayout layout) {
        TextView installedVersion = new TextView(activity);
        try {
            android.content.pm.PackageInfo info=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
            installedVersion.setText("Installed Quest Helper: "+info.versionName+" (versionCode "+info.getLongVersionCode()+")");
        } catch (PackageManager.NameNotFoundException e) {
            installedVersion.setText("Installed Quest Helper version unavailable");
        }
        layout.addView(installedVersion);
        TextView label = new TextView(activity);
        label.setText(detail);
        Button start = new Button(activity);
        start.setText("Allow HID control while connected");
        Button stop = new Button(activity);
        stop.setText("STOP Virtual HID Control");
        Runnable update = new Runnable() {
            @Override public void run() {
                if (!label.isAttachedToWindow()) return;
                Session s = current;
                String blocked=blocker();
                String local=s!=null&&ready()?"Virtual HID active · "+Math.max(0,(SystemClock.elapsedRealtime()-s.startedAt)/1000L)
                        +" s · valid while this AI connection remains authorized. STOP HID to end."
                        +"\nMouse registered: "+s.registration.mouseReady+" · Keyboard registered: "+s.registration.keyboardReady
                        +"\nMouse held: "+(s.heldButtons!=0?"yes (automatic release on timeout)":"no")
                        : detail+"\n"+(!blocked.isEmpty()?blocked:s==null?"Tap Allow HID control while connected.":"Waiting for virtual mouse and keyboard registration.");
                label.setText(local+"\n"+WorkspaceService.questCapabilitySummary()
                        +"\nApp launch is a separate local checkbox. Accessibility observation is not provided by HID.");
                start.setEnabled(s == null && eligible());
                stop.setEnabled(s != null);
                main.postDelayed(this, 1000);
            }
        };
        label.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { main.post(update); }
            @Override public void onViewDetachedFromWindow(View v) { main.removeCallbacks(update); }
        });
        start.setOnClickListener(v -> {
            if (!eligible() || current != null) return;
            final long consentEpoch = connection.snapshot();
            new AlertDialog.Builder(activity)
                    .setTitle("Allow the connected AI to use virtual input?")
                    .setMessage("The currently paired AI can move a system mouse pointer, click, scroll and press keys while this connection remains active, without a fixed countdown. Live Vision must remain authorized. Locking the headset, losing the connection, revoking Shizuku or stopping HID ends this permission. Stop here or in the Helper notification. A new connection requires new local approval.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Allow while connected", (d, w) -> {
                        Session s = allocate(consentEpoch);
                        if (s != null) s.bind();
                        else if (current == null) detail = "Connection or local permission changed; authorize again.";
                    }).show();
        });
        stop.setOnClickListener(v -> stopByUser());
        layout.addView(label);
        layout.addView(start);
        layout.addView(stop);
        Button refresh=new Button(activity);
        refresh.setText("Refresh capabilities (same lease)");
        refresh.setOnClickListener(v->WorkspaceService.refreshQuestCapabilities());
        layout.addView(refresh);
    }

    private final class Session implements ServiceConnection {
        final long generation;
        final String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        final long connectionEpoch;
        final long startedAt = SystemClock.elapsedRealtime();
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), QuestHidInputService.class.getName()))
                .daemon(false).tag("quest-hid-" + nonce).version(3)
                .processNameSuffix("quest_hid_input");
        volatile IQuestHidInput remote;
        volatile IBinder binder;
        volatile boolean active;
        volatile int heldButtons;
        volatile RegistrationSnapshot registration = new RegistrationSnapshot();
        boolean heartbeatPending;
        final Runnable timeout = () -> revoke(this, "HID registration timed out.");
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!valid(Session.this)) {
                    revoke(Session.this, "HID grant, vision, connection or device state changed.");
                    return;
                }
                if (active && !heartbeatPending) {
                    heartbeatPending = true;
                    worker.execute(() -> {
                        boolean ok = false;
                        try {
                            ok = valid(Session.this) && devicesPresent(Session.this)
                                    && remote != null && remote.heartbeat();
                            if(ok) {
                                int previous=heldButtons;
                                heldButtons=remote.heldButtons();
                                if(previous!=0&&heldButtons==0)
                                    BugReporter.log("quest_hid_drag","hold released; service state observed");
                            }
                        } catch (Exception ignored) { }
                        final boolean healthy = ok;
                        main.post(() -> {
                            heartbeatPending = false;
                            if (!healthy) revoke(Session.this, "HID devices or service unavailable.");
                        });
                    });
                }
                main.postDelayed(this, 1000);
            }
        };

        Session(long generation, long connectionEpoch) {
            this.generation = generation;
            this.connectionEpoch = connectionEpoch;
        }

        void bind() {
            main.postDelayed(timeout, 10_000);
            main.post(tick);
            try { Shizuku.bindUserService(args, this); }
            catch (RuntimeException e) { revoke(this, "Unable to bind authorized HID service."); }
        }

        @Override public void onServiceConnected(ComponentName name, IBinder connected) {
            if (!valid(this)) { cleanup(); return; }
            binder = connected;
            remote = IQuestHidInput.Stub.asInterface(connected);
            try { connected.linkToDeath(() -> revoke(this, "HID service disconnected."), 0); }
            catch (Exception e) { revoke(this, "HID binder unavailable."); return; }
            worker.execute(() -> {
                boolean registered = false;
                try {
                    if (valid(this)) {
                        remote.start(nonce);
                        long end = SystemClock.elapsedRealtime() + 4000;
                        while (valid(this) && SystemClock.elapsedRealtime() < end) {
                            if (!remote.heartbeat()) break;
                            if (devicesPresent(this)) { registered = true; break; }
                            SystemClock.sleep(200);
                        }
                    }
                } catch (Exception ignored) { }
                final boolean verified = registered;
                main.post(() -> {
                    if (!verified || !valid(this)) {
                        revoke(this, "Virtual mouse/keyboard registration not verified.");
                        return;
                    }
                    main.removeCallbacks(timeout);
                    active = true;
                    detail = "Virtual HID active; updating shared capabilities.";
                    changed("active; both virtual input devices verified");
                });
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            revoke(this, "HID service disconnected.");
        }

        void cleanup() {
            main.removeCallbacks(timeout);
            main.removeCallbacks(tick);
            // Explicit destroy submits neutral reports and removes the devices.
            // Do not block the UI; the independent service heartbeat is fallback.
            IQuestHidInput target=remote;
            if(target!=null)worker.execute(()->{
                try {target.destroy();} catch(Exception ignored){}
            });
            try { Shizuku.unbindUserService(args, this, true); } catch (RuntimeException ignored) { }
            try { Shizuku.unbindUserService(args, this, false); } catch (RuntimeException ignored) { }
        }
    }

    /** Sanitized inventory of this session's own two devices only.
     * Android registration is not evidence that Horizon routed a report. */
    private static final class RegistrationSnapshot {
        final long sampledAt, elapsedMs;
        final boolean mousePresent, keyboardPresent, mouseReady, keyboardReady, relativeAxes, wheelAxis, inventoryError;
        final int mouseSources, keyboardSources;

        RegistrationSnapshot() {
            this(0, 0, false, false, false, false, false, false, false, 0, 0);
        }

        RegistrationSnapshot(long sampledAt, long elapsedMs, boolean mousePresent, boolean keyboardPresent,
                             boolean mouseReady, boolean keyboardReady, boolean relativeAxes, boolean wheelAxis,
                             boolean inventoryError, int mouseSources, int keyboardSources) {
            this.sampledAt = sampledAt; this.elapsedMs = elapsedMs;
            this.mousePresent = mousePresent; this.keyboardPresent = keyboardPresent;
            this.mouseReady = mouseReady; this.keyboardReady = keyboardReady;
            this.relativeAxes = relativeAxes; this.wheelAxis = wheelAxis;
            this.inventoryError = inventoryError;
            this.mouseSources = mouseSources; this.keyboardSources = keyboardSources;
        }

        JSONObject json(boolean currentSession) throws Exception {
            return new JSONObject().put("current_session", currentSession)
                    .put("sampled", sampledAt != 0)
                    .put("sample_age_ms", sampledAt == 0 ? JSONObject.NULL : Math.max(0, SystemClock.elapsedRealtime() - sampledAt))
                    .put("registration_observed_elapsed_ms", sampledAt == 0 ? JSONObject.NULL : elapsedMs)
                    .put("inventory_error", inventoryError)
                    .put("mouse", new JSONObject().put("present", mousePresent).put("source_mouse", mouseReady)
                            .put("sources", mouseSources).put("relative_axes", relativeAxes).put("vertical_wheel_axis", wheelAxis))
                    .put("keyboard", new JSONObject().put("present", keyboardPresent).put("source_keyboard", keyboardReady)
                            .put("sources", keyboardSources));
        }
    }

    private boolean devicesPresent(Session s) {
        boolean mousePresent = false, keyboardPresent = false, mouse = false, keyboard = false;
        boolean relative = false, wheel = false, failed = false;
        int mouseSources = 0, keyboardSources = 0;
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device == null) continue;
                if ((QuestHidInputService.MOUSE_PREFIX + s.nonce).equals(device.getName())) {
                    mousePresent = true;
                    mouse = device.supportsSource(InputDevice.SOURCE_MOUSE);
                    mouseSources = device.getSources();
                    relative = device.getMotionRange(MotionEvent.AXIS_RELATIVE_X) != null
                            && device.getMotionRange(MotionEvent.AXIS_RELATIVE_Y) != null;
                    wheel = device.getMotionRange(MotionEvent.AXIS_VSCROLL) != null;
                }
                if ((QuestHidInputService.KEYBOARD_PREFIX + s.nonce).equals(device.getName())) {
                    keyboardPresent = true;
                    keyboard = device.supportsSource(InputDevice.SOURCE_KEYBOARD);
                    keyboardSources = device.getSources();
                }
            }
        } catch (RuntimeException error) { failed = true; }
        long now = SystemClock.elapsedRealtime();
        RegistrationSnapshot sampled = new RegistrationSnapshot(now, Math.max(0, now - s.startedAt),
                mousePresent, keyboardPresent, mouse, keyboard, relative, wheel, failed, mouseSources, keyboardSources);
        s.registration = sampled;
        synchronized (this) { if (current == s) lastRegistration = sampled; }
        return !failed && mouse && keyboard;
    }

    private static boolean supplied(JSONObject args, String key) {
        return args.has(key) && !args.isNull(key);
    }

    private static int integer(JSONObject args, String key) throws Exception {
        if (!supplied(args, key)) return 0;
        Object value = args.get(key);
        if (!(value instanceof Number)) throw new IllegalArgumentException("Expected numeric " + key);
        double n = ((Number) value).doubleValue();
        if (!Double.isFinite(n) || n != Math.rint(n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Expected integer " + key);
        return (int)n;
    }

    private void requireDispatch(Session s, BooleanSupplier active) {
        if (!valid(s) || !s.active || !active.getAsBoolean())
            throw new IllegalStateException("Virtual HID grant changed");
    }

    JSONObject execute(JSONObject args, long grant, BooleanSupplier sessionActive) throws Exception {
        Session s = current;
        if (s == null || grant < 0 || s.generation != grant || !ready() || current != s
                || !sessionActive.getAsBoolean())
            throw new IllegalStateException("Virtual HID grant or connection changed");
        for (String key : new String[]{"x","y","x1","y1","x2","y2","target_id"}) {
            if (supplied(args,key) && !"".equals(args.optString(key)))
                throw new IllegalArgumentException("Quest HID uses relative delta_x/delta_y and clicks at the current pointer; absolute coordinates unsupported");
        }
        String action = args.optString("action", "");
        // Recheck immediately before entering the privileged, independently bounded service.
        IQuestHidInput remote = s.remote;
        if (remote == null || !valid(s) || !sessionActive.getAsBoolean())
            throw new IllegalStateException("Virtual HID grant changed");
        long dispatchStarted = SystemClock.elapsedRealtime();
        boolean reportSubmitted = true;
        switch (action) {
            case "move":
                if (!supplied(args,"delta_x") && !supplied(args,"delta_y"))
                    throw new IllegalArgumentException("Supply relative delta_x/delta_y");
                int dx = integer(args,"delta_x"), dy = integer(args,"delta_y");
                QuestHidCommand.validateMove(dx,dy);
                if(dx==0&&dy==0)throw new IllegalArgumentException("HID move requires a nonzero delta");
                requireDispatch(s, sessionActive);
                remote.move(dx,dy);
                break;
            case "mouse_down": case "mouse_up":
                int heldButton=QuestHidCommand.button(args.optString("button","left"));
                requireDispatch(s,sessionActive);
                if("mouse_down".equals(action))remote.mouseDown(heldButton);
                else reportSubmitted = remote.mouseUp(heldButton);
                break;
            case "click": case "double_click":
                int button = QuestHidCommand.button(args.optString("button","left"));
                requireDispatch(s, sessionActive);
                remote.click(button, "double_click".equals(action) ? 2 : 1);
                break;
            case "scroll":
                if (integer(args,"delta_x") != 0)
                    throw new IllegalArgumentException("Horizontal HID scrolling unsupported");
                int steps = integer(args,"delta_y");
                QuestHidCommand.validateScroll(steps);
                requireDispatch(s, sessionActive);
                remote.scroll(-steps);
                break;
            case "key":
                JSONArray list = args.optJSONArray("keys");
                if (list == null || list.length() < 1 || list.length() > 4)
                    throw new IllegalArgumentException("Supply one key and optional modifiers");
                String[] keys = new String[list.length()];
                for (int i = 0; i < keys.length; i++) keys[i] = list.getString(i);
                int[] chord = QuestHidCommand.chord(keys);
                requireDispatch(s, sessionActive);
                remote.key(chord[0], chord[1]);
                break;
            default:
                throw new IllegalArgumentException("Unsupported Quest HID action: use move, click, double_click, scroll, key, mouse_down or mouse_up");
        }
        long dispatchMs = SystemClock.elapsedRealtime() - dispatchStarted;
        s.heldButtons=remote.heldButtons();
        BugReporter.log("quest_hid_input","action="+action+" submitted="+reportSubmitted+" held_buttons="+s.heldButtons+" foreground_verified=false");
        return new JSONObject().put("ok",true).put("input_submitted",reportSubmitted)
                .put("backend","quest_shizuku_hid").put("action",action)
                .put("hid_dispatch_ms",dispatchMs).put("report_submitted",reportSubmitted)
                .put("visible_effect_verified",false)
                .put("held_mouse_buttons",s.heldButtons)
                .put("foreground_verified",false).put("next_observation","vision_observe");
    }
}
