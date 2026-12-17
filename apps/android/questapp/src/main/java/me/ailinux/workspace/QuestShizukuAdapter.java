package me.ailinux.workspace;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;

/**
 * Official Shizuku API, local permission dialog and separately consented HID session.
 * No remote MCP operation can grant permission or start a privileged service.
 */
final class QuestShizukuAdapter implements QuestShizukuSupport.Adapter {
    private static final int REQUEST = 2417;
    private static final long TIMEOUT_MS = 8000;
    private final Context context;
    private final QuestHidSession input;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String lastProbe = "";
    private ProbeSession pending;

    QuestShizukuAdapter(Context context) {
        this.context = context.getApplicationContext();
        input = new QuestHidSession(this.context);
    }

    @Override public boolean hidReady() { return input.ready(); }
    @Override public long captureHidGrant() { return input.capture(); }
    @Override public void setHidTransportReady(boolean ready) { input.setTransportReady(ready); }
    @Override public void stopHid() { input.stopByUser(); }
    @Override public void noteTransportInbound() { input.noteTransportInbound(); }
    @Override public JSONObject executeHid(JSONObject args, long grant, java.util.function.BooleanSupplier active) throws Exception {
        return input.execute(args, grant, active);
    }

    private boolean installed() {
        try {
            context.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private boolean authorizedShell() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    && Shizuku.getUid() == 2000;
        } catch (RuntimeException e) { return false; }
    }

    @Override public JSONObject status() throws Exception {
        boolean connected = false, allowed = false;
        int uid = -1;
        try {
            connected = Shizuku.pingBinder();
            if (connected && !Shizuku.isPreV11()) {
                allowed = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
                if (allowed) uid = Shizuku.getUid();
            }
        } catch (RuntimeException e) {
            connected = false;
            allowed = false;
            uid = -1;
        }
        JSONObject out = new JSONObject().put("available", installed())
                .put("binder_connected", connected).put("permission_granted", allowed)
                .put("service_uid", uid).put("shell_authorized", connected && allowed && uid == 2000)
                .put("hid_input_ready", input.ready()).put("hid_session", input.status());
        String probeSnapshot=lastProbe;
        if (connected && allowed && uid == 2000 && !probeSnapshot.isEmpty())
            out.put("last_local_probe", new JSONObject(probeSnapshot));
        return out;
    }

    private String summary() {
        try {
            JSONObject info = status();
            if (!info.optBoolean("available")) return "Shizuku is not installed.";
            if (!info.optBoolean("binder_connected")) return "Start Shizuku with its official setup.";
            if (!info.optBoolean("permission_granted")) return "Authorize the Helper in Shizuku first.";
            if (!info.optBoolean("shell_authorized")) return "Only ADB shell identity is supported.";
            JSONObject probe = info.optJSONObject("last_local_probe");
            if(probe!=null){
                String status=probe.optString("status","");
                if("unsupported_service_identity".equals(status))return "HID diagnostic: unsupported service identity.";
                if("diagnostic_failed".equals(status))return "HID diagnostic failed; retry the local diagnostic.";
            }
            return probe == null ? "Shizuku authorized. Run the local HID diagnostic."
                    : "Shizuku authorized. UHID: " + probe.optString("uhid_access", "unknown")
                    + " / uinput: " + probe.optString("uinput_access", "unknown")
                    + ". Virtual HID input requires a separate local session.";
        } catch (Exception e) { return "Shizuku status unavailable."; }
    }

    @Override public void addControls(Activity activity, LinearLayout layout) {
        android.content.Intent local = new android.content.Intent().setClassName(
                activity, "me.ailinux.workspace.NovaActivity");
        if (local.resolveActivityInfo(activity.getPackageManager(), 0) != null) {
            Button nova = new Button(activity);
            nova.setText("Nova · Offline-Sprachtest");
            nova.setOnClickListener(v -> activity.startActivity(local));
            layout.addView(nova, 0);
        }

        TextView status = new TextView(activity);
        status.setText(summary());
        Button authorize = new Button(activity);
        authorize.setText("Authorize Shizuku (local permission)");
        Button test = new Button(activity);
        test.setText("Test HID access via Shizuku");
        Button refresh = new Button(activity);
        refresh.setText("Refresh Shizuku status");
        Runnable update = () -> {
            status.setText(summary());
            test.setEnabled(authorizedShell() && pending == null);
        };
        Shizuku.OnBinderReceivedListener received = () -> main.post(update);
        Shizuku.OnBinderDeadListener dead = () -> main.post(() -> {
            lastProbe = "";
            if (pending != null) pending.finish("Shizuku disconnected.");
            update.run();
        });
        Shizuku.OnRequestPermissionResultListener permission = (code, result) -> {
            if (code == REQUEST) main.post(update);
        };
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                Shizuku.addBinderReceivedListenerSticky(received);
                Shizuku.addBinderDeadListener(dead);
                Shizuku.addRequestPermissionResultListener(permission);
                update.run();
            }

            @Override public void onViewDetachedFromWindow(View view) {
                Shizuku.removeBinderReceivedListener(received);
                Shizuku.removeBinderDeadListener(dead);
                Shizuku.removeRequestPermissionResultListener(permission);
                if (pending != null && pending.view == status) pending.finish("Diagnostic cancelled.");
            }
        });
        authorize.setOnClickListener(v -> {
            try {
                if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                    status.setText("Start a supported Shizuku service first.");
                } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    update.run();
                } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                    status.setText("Permission denied. Review the Helper in Shizuku.");
                } else {
                    Shizuku.requestPermission(REQUEST);
                }
            } catch (RuntimeException e) { status.setText("Shizuku permission request unavailable."); }
        });
        test.setOnClickListener(v -> {
            if (!authorizedShell() || pending != null) { update.run(); return; }
            lastProbe = "";
            pending = new ProbeSession(status, test);
            pending.start();
        });
        refresh.setOnClickListener(v -> update.run());
        layout.addView(status);
        layout.addView(authorize);
        layout.addView(test);
        layout.addView(refresh);
        input.addControls(activity, layout);
        update.run();
    }

    private final class ProbeSession implements ServiceConnection {
        final TextView view;
        final Button button;
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), QuestHidDiagnosticService.class.getName()))
                .daemon(false).tag("quest-hid-diagnostic").version(1)
                .processNameSuffix("quest_hid_diagnostic");
        final Runnable timeout = () -> finish("Diagnostic timed out.");
        boolean finished;

        ProbeSession(TextView view, Button button) { this.view = view; this.button = button; }

        void start() {
            button.setEnabled(false);
            view.setText("Testing fixed HID paths through the authorized Shizuku service…");
            main.postDelayed(timeout, TIMEOUT_MS);
            try { Shizuku.bindUserService(args, this); }
            catch (RuntimeException e) { finish("Unable to bind diagnostic service."); }
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (finished || !authorizedShell()) {
                finish("Permission or connection changed.");
                return;
            }
            new Thread(() -> {
                String result = null;
                try {
                    result = IQuestHidDiagnostic.Stub.asInterface(binder).inspect();
                    new JSONObject(result);
                } catch (Exception ignored) { result = null; }
                final String measured = result;
                main.post(() -> {
                    if (finished) return;
                    if (measured != null && authorizedShell()) {
                        lastProbe = measured;
                        finish(summary());
                    } else finish("Diagnostic failed or permission changed.");
                });
            }, "quest-shizuku-diagnostic").start();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            finish("Diagnostic service disconnected.");
        }

        void finish(String message) {
            if (finished) return;
            finished = true;
            main.removeCallbacks(timeout);
            try { Shizuku.unbindUserService(args, this, true); } catch (RuntimeException ignored) { }
            if (pending == this) pending = null;
            if (view.isAttachedToWindow()) {
                view.setText(message);
                button.setEnabled(authorizedShell());
            }
        }
    }
}
