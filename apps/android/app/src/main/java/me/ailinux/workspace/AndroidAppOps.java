package me.ailinux.workspace;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Explicitly granted launcher-app operations for Android remote control. */
final class AndroidAppOps {
    private AndroidAppOps() { }

    static JSONObject execute(Context context, JSONObject args) throws Exception {
        String action = args.optString("action", "list").trim().toLowerCase(Locale.ROOT);
        String app = args.optString("app", "").trim();
        switch (action) {
            case "list": return list(context, app);
            case "launch":
            case "focus": return launch(context, app, action);
            case "open_url": return openUrl(context, args.optString("url", ""));
            case "update_helper": {
                if (HelperEdition.isQuest(context.getPackageName())) throw new IllegalArgumentException("Install Quest updates manually from the Quest download endpoint");
                boolean tv = context.getPackageName().endsWith(".tv");
                String updateUrl = tv
                        ? "https://api.ailinux.me/v1/mcp/helper/android-tv"
                        : "https://api.ailinux.me/v1/mcp/helper/android";
                return openUrl(context, updateUrl).put("action", "update_helper").put("platform", tv ? "android-tv" : "android");
            }
            case "close": throw new IllegalArgumentException("Android does not allow a normal app to force-stop another app; use computer_input home/back instead");
            default: throw new IllegalArgumentException("unsupported Android app action: " + action);
        }
    }

    private static JSONObject openUrl(Context context, String value) throws Exception {
        Uri uri = Uri.parse(value == null ? "" : value.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!("https".equals(scheme) || "http".equals(scheme))) throw new IllegalArgumentException("only http/https URLs are allowed");
        Intent intent = new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null) throw new IllegalStateException("no browser can open URL");
        context.startActivity(intent);
        return new JSONObject().put("ok", true).put("action", "open_url").put("url", uri.toString());
    }

    private static JSONObject list(Context context, String filter) throws Exception {
        PackageManager pm = context.getPackageManager();
        List<App> apps = launcherApps(pm);
        String needle = filter == null ? "" : filter.trim().toLowerCase(Locale.ROOT);
        JSONArray out = new JSONArray();
        for (App app : apps) {
            if (!needle.isEmpty() && !app.label.toLowerCase(Locale.ROOT).contains(needle)
                    && !app.packageName.toLowerCase(Locale.ROOT).contains(needle)) continue;
            out.put(new JSONObject().put("app", app.label).put("package", app.packageName));
            if (out.length() >= 200) break;
        }
        return new JSONObject().put("ok", true).put("apps", out).put("count", out.length())
                .put("scope", "visible_launchers");
    }

    private static JSONObject launch(Context context, String requested, String action) throws Exception {
        if (requested == null || requested.trim().isEmpty()) throw new IllegalArgumentException("app is required");
        JSONObject wake = DeviceControlService.isReady() ? DeviceControlService.ensureScreenInteractive() : new JSONObject();
        PackageManager pm = context.getPackageManager();
        App match = findApp(pm, requested.trim());
        if (match == null) throw new IllegalArgumentException("launcher app not found: " + requested);
        JSONObject result = null;
        Exception directFailure = null;
        boolean submitted = false;
        try {
            boolean tv = context.getPackageName().endsWith(".tv");
            Intent launch = tv ? pm.getLeanbackLaunchIntentForPackage(match.packageName) : null;
            if (launch == null) launch = pm.getLaunchIntentForPackage(match.packageName);
            if (launch == null) {
                launch = new Intent(Intent.ACTION_MAIN).addCategory(match.category)
                        .setClassName(match.packageName, match.activityName);
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(launch);
            submitted = true;
            if (!DeviceControlService.isReady()) {
                result = new JSONObject().put("ok", true).put("method", "launcher_intent").put("foreground_verified", false);
            } else {
                long deadline = System.currentTimeMillis() + 1800;
                do {
                    Thread.sleep(100);
                    if (DeviceControlService.isForegroundPackage(match.packageName)) {
                        result = new JSONObject().put("ok", true).put("method", "launcher_intent").put("foreground_verified", true);
                        break;
                    }
                } while (System.currentTimeMillis() < deadline);
            }
        } catch (Exception e) {
            directFailure = e;
        }
        if (result == null) {
            // startActivity may have been accepted but not yet made visible (or
            // blocked by Android background-start policy). Do not start a second
            // navigation sequence after an uncertain submission.
            if (submitted) {
                result = new JSONObject().put("ok", false).put("method", "launcher_intent")
                        .put("code", "APP_LAUNCH_UNVERIFIED").put("request_submitted", true)
                        .put("foreground_verified", false)
                        .put("user_action", "Observe the foreground or open the requested app locally; do not retry automatically.");
            } else if (Build.VERSION.SDK_INT >= 31 && DeviceControlService.isReady()
                    && (directFailure instanceof android.content.ActivityNotFoundException || directFailure instanceof SecurityException)) {
                long matches = launcherApps(pm).stream().filter(app -> app.label.equalsIgnoreCase(match.label)).count();
                if (matches != 1) throw new IllegalStateException("launcher fallback label is ambiguous; use the local app launcher");
                result = DeviceControlService.launchViaAllApps(match.label, match.packageName).put("direct_launch_failed", directFailure == null ? "foreground verification failed" : String.valueOf(directFailure.getMessage()));
            } else if (directFailure != null) {
                throw directFailure;
            } else {
                throw new IllegalStateException("app launch did not reach foreground: " + match.packageName);
            }
        }
        if (!result.has("request_submitted")) result.put("request_submitted", result.optBoolean("ok"));
        if (!result.has("foreground_verified")) result.put("foreground_verified", result.optBoolean("foreground"));
        return result.put("action", action).put("app", match.label).put("package", match.packageName)
                .put("screen_interactive", wake.optBoolean("interactive", true))
                .put("keyguard_locked", wake.optBoolean("keyguard_locked", false));
    }

    private static App findApp(PackageManager pm, String requested) {
        String needle = requested.toLowerCase(Locale.ROOT);
        List<App> apps = launcherApps(pm);
        for (App app : apps) if (app.packageName.equalsIgnoreCase(requested)) return app;
        List<App> exact = new ArrayList<>(), partial = new ArrayList<>();
        for (App app : apps) {
            if (app.label.equalsIgnoreCase(requested)) exact.add(app);
            if (app.label.toLowerCase(Locale.ROOT).contains(needle)
                    || app.packageName.toLowerCase(Locale.ROOT).contains(needle)) partial.add(app);
        }
        List<App> candidates = exact.isEmpty() ? partial : exact;
        if (candidates.size() > 1) throw new IllegalArgumentException("ambiguous app; use an exact package from app_ops list");
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private static List<App> launcherApps(PackageManager pm) {
        Map<String, App> found = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                ActivityInfo activity = info.activityInfo;
                if (activity == null || activity.packageName == null || activity.name == null
                        || !activity.enabled || !activity.exported) continue;
                CharSequence label = info.loadLabel(pm);
                found.putIfAbsent(activity.packageName, new App(label == null ? activity.packageName : label.toString(),
                        activity.packageName, activity.name, category));
            }
        }
        List<App> apps = new ArrayList<>(found.values());
        apps.sort(Comparator.comparing(a -> a.label.toLowerCase(Locale.ROOT)));
        return apps;
    }

    private static final class App {
        final String label, packageName, activityName, category;
        App(String label, String packageName, String activityName, String category) {
            this.label = label; this.packageName = packageName; this.activityName = activityName; this.category = category;
        }
    }
}
