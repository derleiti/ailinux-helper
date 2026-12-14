package me.ailinux.workspace;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.View;
import android.view.Window;
import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Standard Android launcher intents, not a system-wide XR input injector. */
final class QuestAppRuntime {
    private static final String VR_CATEGORY = "com.oculus.intent.category.VR";
    private static final QuestLaunchGrant grant = new QuestLaunchGrant();
    private static volatile WeakReference<Activity> foreground = new WeakReference<>(null);
    private static volatile WeakReference<Activity> topResumed = new WeakReference<>(null);
    private static volatile WeakReference<Activity> windowFocused = new WeakReference<>(null);

    private static volatile PendingLaunch pending;
    private static volatile WeakReference<TextView> pendingLabel = new WeakReference<>(null);
    private static volatile WeakReference<Button> pendingButton = new WeakReference<>(null);
    private static final long PENDING_MS = 30000L;

    private static final class PendingLaunch {
        final Launcher launcher;
        final long generation, deadline;
        final java.util.function.BooleanSupplier sessionActive;
        PendingLaunch(Launcher launcher, long generation, java.util.function.BooleanSupplier sessionActive) {
            this.launcher = launcher; this.generation = generation; this.sessionActive = sessionActive;
            this.deadline = SystemClock.elapsedRealtime() + PENDING_MS;
        }
        boolean valid() {
            return SystemClock.elapsedRealtime() < deadline && grant.matches(generation) && sessionActive.getAsBoolean();
        }
    }

    private QuestAppRuntime() { }

    private static void clearPending() {
        pending = null;
        new Handler(Looper.getMainLooper()).post(QuestAppRuntime::refreshPendingUi);
    }

    private static void refreshPendingUi() {
        PendingLaunch request = pending;
        if (request != null && !request.valid()) { pending = null; request = null; }
        TextView label = pendingLabel.get();
        Button button = pendingButton.get();
        if (label != null) label.setText(request == null ? "No pending app launch"
                : "AI requested: " + request.launcher.label + " [" + request.launcher.packageName + "] (local confirmation required)");
        if (button != null) button.setEnabled(request != null);
    }

    static void addLaunchConfirmation(Activity activity, LinearLayout layout) {
        TextView label = new TextView(activity);
        label.setTextColor(0xffb8c1cc);
        Button button = new Button(activity);
        button.setText("Confirm requested app launch");
        pendingLabel = new WeakReference<>(label);
        pendingButton = new WeakReference<>(button);
        layout.addView(label); layout.addView(button);
        button.setOnClickListener(v -> {
            PendingLaunch request = pending;
            pending = null;
            refreshPendingUi();
            if (request == null || !request.valid()) { label.setText("Launch request expired or was revoked."); return; }
            try {
                synchronized (grant) {
                    if (!request.valid() || !isInteractive(activity) || !isUnlocked(activity) || !activePanel(activity))
                        throw new IllegalStateException("Focus the unlocked Helper and request the app again.");
                    activity.startActivity(launcherIntent(request.launcher));
                }
                label.setText("App launch submitted. Verify the headset display.");
            } catch (RuntimeException error) { label.setText("App launch blocked: " + error.getClass().getSimpleName()); }
        });
        refreshPendingUi();
    }

    private static Intent launcherIntent(Launcher app) {
        return new Intent(Intent.ACTION_MAIN).addCategory(app.category)
                .setClassName(app.packageName, app.activityName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }


    static boolean isGranted(Context context) {
        return QuestControlPolicy.appGrant(HelperEdition.isQuest(context.getPackageName()), grant.isGranted());
    }

    static void setGranted(Context context, boolean value) {
        grant.set(QuestControlPolicy.appGrant(HelperEdition.isQuest(context.getPackageName()), value));
        if (!value) clearPending();
    }

    static void revoke() { grant.revoke(); clearPending(); }

    static void rotatePairing(Runnable closeOldPairing) { clearPending(); grant.rotatePairing(closeOldPairing); }

    static long captureGrant(Context context) {
        return HelperEdition.isQuest(context.getPackageName()) ? grant.snapshotIfGranted() : -1L;
    }

    static void resumed(Activity activity) {
        if (HelperEdition.isQuest(activity.getPackageName())) {
            foreground = new WeakReference<>(activity);
            windowFocusChanged(activity, activity.hasWindowFocus());
            refreshPendingUi();
        }
    }

    static void paused(Activity activity) {
        if (foreground.get() == activity) foreground = new WeakReference<>(null);
        topResumedChanged(activity, false);
        windowFocusChanged(activity, false);
    }

    static void topResumedChanged(Activity activity, boolean active) {
        if (!HelperEdition.isQuest(activity.getPackageName())) return;
        if (active && foreground.get() == activity) topResumed = new WeakReference<>(activity);
        else if (topResumed.get() == activity) topResumed = new WeakReference<>(null);
    }

    static void windowFocusChanged(Activity activity, boolean focused) {
        if (!HelperEdition.isQuest(activity.getPackageName())) return;
        if (focused && foreground.get() == activity) windowFocused = new WeakReference<>(activity);
        else if (windowFocused.get() == activity) windowFocused = new WeakReference<>(null);
    }

    private static boolean isUnlocked(Context context) {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard != null && !keyguard.isKeyguardLocked() && !keyguard.isDeviceLocked();
    }

    // All window/view inspection happens on the main thread.
    private static boolean activePanel(Activity activity) {
        if (activity == null || foreground.get() != activity
                || activity.isFinishing() || activity.isDestroyed()) return false;
        Window window = activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        boolean visible = decor != null && decor.isAttachedToWindow()
                && decor.isShown() && decor.getWindowVisibility() == View.VISIBLE;
        return QuestControlPolicy.activePanel(visible, activity.hasWindowFocus(),
                activity.isInMultiWindowMode(), topResumed.get() == activity);
    }

    private static boolean isInteractive(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isInteractive();
    }

    static JSONObject runtimeInfo(Context context, boolean inputReady, boolean accessibilityControl, boolean remoteCompute) throws Exception {
        PackageManager pm = context.getPackageManager();
        Activity activeActivity=foreground.get();
        return new JSONObject()
                .put("android_api", Build.VERSION.SDK_INT)
                .put("controller_feature", pm.hasSystemFeature("metavr.hardware.controllers"))
                .put("hand_tracking_feature", pm.hasSystemFeature("metavr.hardware.hands")
                        || pm.hasSystemFeature("oculus.software.handtracking"))
                .put("spatial_feature", pm.hasSystemFeature("oculus.software.spatial"))
                .put("accessibility_ready", DeviceControlService.isReady())
                .put("input_control_ready", inputReady)
                .put("input_backend", QuestShizukuSupport.hidReady() ? "quest_shizuku_hid" : inputReady ? "android_accessibility" : "none")
                .put("native_hid", QuestHidProbe.inspect(context, false).toJson())
                .put("shizuku", QuestShizukuSupport.status())
                .put("app_launch_granted", isGranted(context))
                .put("app_launch_requires_focused_helper", true)
                .put("app_launch_local_confirmation_supported", true)
                .put("system_home_available", accessibilityControl && DeviceControlService.supportsGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME))
                .put("system_home_backend", "android_accessibility_only")
                .put("helper_resumed", activeActivity != null)
                .put("helper_top_resumed", activeActivity != null && topResumed.get() == activeActivity)
                .put("helper_window_focused", activeActivity != null && windowFocused.get() == activeActivity)
                .put("app_launch_panel_policy", "visible_window_focus_or_multiwindow_top_resumed")
                .put("device_unlocked", isUnlocked(context))
                .put("screen_interactive", isInteractive(context))
                .put("app_launch_backend", "android_launcher_intent")
                .put("compute_runtime", remoteCompute ? "triforce_docker" : "not_shared")
                .put("local_compute", false);
    }

    static JSONObject execute(Context context, JSONObject args, long acceptedGrant, java.util.function.BooleanSupplier sessionActive) throws Exception {
        if (!HelperEdition.isQuest(context.getPackageName())) throw new IllegalStateException("Quest adapter unavailable");
        if (!sessionActive.getAsBoolean() || !grant.matches(acceptedGrant))
            throw new IllegalStateException("Quest app launch is not shared or grant changed");
        String action = args.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        if (!QuestControlPolicy.allowsQuestAction(action))
            throw new IllegalArgumentException("Quest supports list, launch and focus only; no force-stop or input injection");
        Map<String, Launcher> apps = visibleLaunchers(context.getPackageManager());
        if ("list".equals(action)) {
            JSONArray out = new JSONArray();
            String filter = args.optString("app", "").trim().toLowerCase(Locale.ROOT);
            List<Launcher> sorted = new ArrayList<>(apps.values());
            sorted.sort(Comparator.comparing(a -> a.label.toLowerCase(Locale.ROOT)));
            for (Launcher a : sorted) {
                if (!filter.isEmpty() && !a.label.toLowerCase(Locale.ROOT).contains(filter)
                        && !a.packageName.toLowerCase(Locale.ROOT).contains(filter)) continue;
                out.put(new JSONObject().put("app", a.label).put("package", a.packageName));
                if (out.length() >= 200) break;
            }
            if (!sessionActive.getAsBoolean() || !grant.matches(acceptedGrant)) throw new IllegalStateException("Quest app grant or session changed");
            return new JSONObject().put("ok", true).put("apps", out).put("count", out.length())
                    .put("scope", "visible_launchers").put("launch_requires_focused_helper", true)
                    .put("local_confirmation_supported", true);
        }
        // Use the exact package from list. Never guess which app a partial label means.
        Launcher app = apps.get(args.optString("app", "").trim());
        if (app == null) throw new IllegalArgumentException("Use an exact visible package from app_ops list");
        FutureTask<JSONObject> launch = new FutureTask<>(() -> {
            Activity activity = foreground.get();
            if (!sessionActive.getAsBoolean() || !grant.matches(acceptedGrant))
                throw new IllegalStateException("Quest app launch is not shared or grant changed");
            if (!isInteractive(context) || !isUnlocked(context))
                throw new IllegalStateException("Wake and unlock the headset before requesting app launch");
            if (!QuestControlPolicy.canLaunch(true,
                    activity != null && !activity.isFinishing() && !activity.isDestroyed(),
                    activePanel(activity), true, true)) {
                PendingLaunch request = new PendingLaunch(app, acceptedGrant, sessionActive);
                pending = request;
                refreshPendingUi();
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (pending == request) { pending = null; refreshPendingUi(); }
                }, PENDING_MS);
                return new JSONObject().put("ok", false).put("code", "QUEST_LAUNCH_LOCAL_CONFIRMATION_REQUIRED")
                        .put("app", app.label).put("package", app.packageName)
                        .put("request_submitted", false).put("foreground_verified", false)
                        .put("pending_local_confirmation", true).put("expires_in_ms", PENDING_MS)
                        .put("user_action", "Focus the Helper and press Confirm requested app launch. Do not retry automatically.");
            }
            pending = null;
            refreshPendingUi();
            Intent intent = launcherIntent(app);
            synchronized (grant) {
                if (!sessionActive.getAsBoolean() || !grant.matches(acceptedGrant)) throw new IllegalStateException("Quest app grant or session changed");
                if (!isInteractive(context) || !isUnlocked(context) || !activePanel(activity))
                    throw new IllegalStateException("Quest Helper is no longer interactive and focused");
                activity.startActivity(intent);
            }
            // Horizon OS may still decline a launch. Returning from startActivity
            // is not evidence that the target is foreground.
            return new JSONObject().put("ok", true).put("action", action)
                    .put("app", app.label).put("package", app.packageName)
                    .put("request_submitted", true).put("foreground_verified", false)
                    .put("method", "android_launcher_intent");
        });
        if (Looper.myLooper() == Looper.getMainLooper()) launch.run();
        else if (!new Handler(Looper.getMainLooper()).post(launch))
            throw new IllegalStateException("Quest Helper main thread unavailable");
        try {
            return launch.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            launch.cancel(false);
            throw new IllegalStateException("Quest launch outcome uncertain; inspect the headset before retrying", e);
        } catch (InterruptedException e) {
            launch.cancel(false);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Quest launch interrupted; inspect the headset before retrying", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception) throw (Exception)e.getCause();
            throw e;
        }
    }

    private static Map<String, Launcher> visibleLaunchers(PackageManager pm) {
        Map<String, Launcher> result = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LAUNCHER, VR_CATEGORY}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
            for (ResolveInfo info : resolved) {
                ActivityInfo a = info.activityInfo;
                if (a == null || !a.exported || !a.enabled || a.packageName == null || a.name == null) continue;
                CharSequence label = info.loadLabel(pm);
                result.putIfAbsent(a.packageName, new Launcher(a.packageName, a.name, category,
                        label == null ? a.packageName : label.toString()));
            }
        }
        return result;
    }

    private static final class Launcher {
        final String packageName, activityName, category, label;
        Launcher(String packageName, String activityName, String category, String label) {
            this.packageName = packageName;
            this.activityName = activityName;
            this.category = category;
            this.label = label;
        }
    }
}
