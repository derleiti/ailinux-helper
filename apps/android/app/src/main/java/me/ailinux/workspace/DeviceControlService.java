package me.ailinux.workspace;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.app.KeyguardManager;
import android.media.AudioManager;
import android.content.Context;
import android.view.View;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class DeviceControlService extends AccessibilityService {
    private static volatile DeviceControlService active;
    private static volatile long accessibilityEventId = 0L;
    // Use a process-specific starting revision so IDs cannot survive a helper restart.
    private static final ActiveSceneRevision sceneRevision = new ActiveSceneRevision(new java.security.SecureRandom().nextLong() & ((1L << 48) - 1));
    private AccessibilityNodeInfo navigationAccessibilityTarget;


    static boolean supportsGlobalAction(int action) {
        DeviceControlService service = active;
        if (service == null) return false;
        if (Build.VERSION.SDK_INT < 30) return true; // Android will verify dispatch.
        for (android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction item : service.getSystemActions())
            if (item.getId() == action) return true;
        return false;
    }

    static boolean isReady() { return active != null; }

    static JSONObject execute(JSONObject args) throws Exception {
        DeviceControlService service = active;
        if (service == null) throw new IllegalStateException("Android accessibility control service is not enabled");
        String action = args.optString("action", "").trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "tap": case "click":
                // A supplied semantic target is authoritative. Never fall back to
                // stale coordinates if invoking it fails.
                String targetId = SceneTargetIdentity.checkedTarget(args.optString("target_id", ""));
                if (!targetId.isEmpty()) return service.invokeTarget(targetId);
                service.gesture(args, false);
                return new JSONObject().put("ok", true).put("action", "tap").put("input_dispatched", true).put("outcome_verified", false);
            case "long_press":
                service.longPress(args);
                return new JSONObject().put("ok", true).put("action", action);
            case "swipe":
                service.swipe(args);
                return new JSONObject().put("ok", true).put("action", action);
            case "wake":
            case "wake_screen":
                return service.wakeScreen();
            case "type":
                return service.typeText(args.optString("text", ""), args.optString("target_id", ""));
            case "invoke":
                return service.invokeTarget(args.optString("target_id", ""));
            case "key":
                return service.key(args.optJSONArray("keys"));
            case "back":
                return service.global(GLOBAL_ACTION_BACK, action);
            case "home":
                return service.global(GLOBAL_ACTION_HOME, action);
            case "recents":
                return service.global(GLOBAL_ACTION_RECENTS, action);
            case "notifications":
                return service.global(GLOBAL_ACTION_NOTIFICATIONS, action);
            default:
                throw new IllegalArgumentException("unsupported Android input action: " + action);
        }
    }

    private JSONObject global(int action, String label) throws Exception {
        if (!performGlobalAction(action)) throw new IllegalStateException("Android rejected global action: " + label);
        return new JSONObject().put("ok", true).put("action", label).put("input_dispatched", true).put("outcome_verified", false);
    }

    private JSONObject key(JSONArray keys) throws Exception {
        if (keys == null || keys.length() == 0) throw new IllegalArgumentException("keys is required for Android key input");
        JSONObject last = null;
        for (int i = 0; i < keys.length(); i++) {
            String raw = keys.optString(i, "").trim();
            if (raw.isEmpty()) continue;
            last = keyOne(raw);
        }
        if (last == null) throw new IllegalArgumentException("keys contains no supported key names");
        return last.put("keys", keys);
    }

    private JSONObject keyOne(String raw) throws Exception {
        String key = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (key.startsWith("KEYCODE_")) key = key.substring("KEYCODE_".length());
        switch (key) {
            case "DPAD_UP": case "UP": case "ARROWUP":
                return moveFocus(View.FOCUS_UP, key);
            case "DPAD_DOWN": case "DOWN": case "ARROWDOWN":
                return moveFocus(View.FOCUS_DOWN, key);
            case "DPAD_LEFT": case "LEFT": case "ARROWLEFT":
                return moveFocus(View.FOCUS_LEFT, key);
            case "DPAD_RIGHT": case "RIGHT": case "ARROWRIGHT":
                return moveFocus(View.FOCUS_RIGHT, key);
            case "DPAD_CENTER": case "CENTER":
                return activateFocused(key);
            case "ENTER": case "RETURN": case "OK":
                return activateFocusedOrIme(key);
            case "BACK": case "ESC": case "ESCAPE":
                return global(GLOBAL_ACTION_BACK, "back").put("key", key);
            case "HOME":
                return global(GLOBAL_ACTION_HOME, "home").put("key", key);
            case "RECENTS": case "APP_SWITCH":
                return global(GLOBAL_ACTION_RECENTS, "recents").put("key", key);
            case "NOTIFICATIONS":
                return global(GLOBAL_ACTION_NOTIFICATIONS, "notifications").put("key", key);
            case "EXIT":
                return exitTv(key);
            case "TV": case "LIVE_TV":
                return openTvApp(key);
            case "MENU": case "OPTIONS":
                return semanticRemoteAction(key, new String[]{"Menü", "Menu", "Weitere Optionen", "Options"});
            case "GUIDE": case "TV_GUIDE":
                return semanticRemoteAction(key, new String[]{"TV-Guide", "Guide", "Programm"});
            case "SEARCH":
                return semanticRemoteAction(key, new String[]{"Suche", "Suchen", "Search"});
            case "VOLUME_UP": case "VOL_UP":
                return adjustVolume(AudioManager.ADJUST_RAISE, key);
            case "VOLUME_DOWN": case "VOL_DOWN":
                return adjustVolume(AudioManager.ADJUST_LOWER, key);
            case "VOLUME_MUTE": case "MUTE":
                return adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE, key);
            case "CHANNEL_UP": case "CH_UP":
                return semanticRemoteAction(key, new String[]{"Kanal +", "CH+", "Channel up", "Nächster Sender"});
            case "CHANNEL_DOWN": case "CH_DOWN":
                return semanticRemoteAction(key, new String[]{"Kanal -", "CH-", "Channel down", "Vorheriger Sender"});
            case "MEDIA_PLAY_PAUSE": case "PLAY_PAUSE":
                return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, key);
            case "MEDIA_REWIND": case "REWIND":
                return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_REWIND, key);
            case "MEDIA_FAST_FORWARD": case "FAST_FORWARD":
                return dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, key);
            case "RECORD":
                return semanticRemoteAction(key, new String[]{"Aufnehmen", "Aufnahme", "Record"});
            case "PROG_RED": case "RED":
                return semanticRemoteAction(key, new String[]{"Rot", "Red"});
            case "PROG_GREEN": case "GREEN":
                return semanticRemoteAction(key, new String[]{"Grün", "Green"});
            case "PROG_YELLOW": case "YELLOW":
                return semanticRemoteAction(key, new String[]{"Gelb", "Yellow"});
            case "PROG_BLUE": case "BLUE":
                return semanticRemoteAction(key, new String[]{"Blau", "Blue"});
            case "TAB":
                return moveFocus(View.FOCUS_FORWARD, key);
            default:
                if (key.length() == 1 && Character.isDigit(key.charAt(0))) return digitKey(key);
                throw new IllegalArgumentException("unsupported Android key: " + raw);
        }
    }

    private JSONObject moveFocus(int direction, String key) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo current = null;
        AccessibilityNodeInfo next = null;
        try {
            current = navigationFocus(root);
            if (current == null) {
                current = findFirstFocusable(root);
                if (current == null) throw new IllegalStateException("no focusable Android TV element is available");
                String recovered = requestNodeFocus(current);
                if (recovered != null) return focusResult(key, "focus_recovery", recovered);
            }
            next = current.focusSearch(direction);
            String method = requestNodeFocus(next);
            if (method != null) return focusResult(key, "focus_search", method);
            // Custom-rendered TV applications often return a node from
            // focusSearch that rejects focus. Try a distinct spatial candidate
            // before failing, without synthesizing a click or raw system key.
            AccessibilityNodeInfo fallback = spatialFocusCandidate(root, current, direction, next);
            try {
                method = requestNodeFocus(fallback);
                if (method != null) return focusResult(key, "spatial_fallback", method);
            } finally { if (fallback != null) fallback.recycle(); }
            throw new IllegalStateException("Android rejected focus move: " + key + "; no usable accessible target in requested direction");
        } finally {
            if (next != null) next.recycle();
            if (current != null) current.recycle();
            root.recycle();
        }
    }

    private void clearNavigationTarget() {
        if (navigationAccessibilityTarget != null) navigationAccessibilityTarget.recycle();
        navigationAccessibilityTarget = null;
    }

    private AccessibilityNodeInfo navigationFocus(AccessibilityNodeInfo root) {
        if (navigationAccessibilityTarget != null) {
            AccessibilityNodeInfo selected = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (selected == null || !selected.equals(navigationAccessibilityTarget) || !selected.isVisibleToUser() || !selected.isEnabled()) {
                if (selected != null) selected.recycle();
                clearNavigationTarget();
                throw new IllegalStateException("TV navigation focus changed; observe current scene and select an explicit target");
            }
            return selected;
        }
        AccessibilityNodeInfo selected = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return selected != null ? selected : findFocusedNode(root);
    }

    private String requestNodeFocus(AccessibilityNodeInfo node) {
        if (node == null || !node.isEnabled() || !node.isVisibleToUser()) return null;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) return null;
        if (node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) {
            clearNavigationTarget();
            return "input_focus";
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
            clearNavigationTarget();
            navigationAccessibilityTarget = AccessibilityNodeInfo.obtain(node);
            return "accessibility_focus";
        }
        return null;
    }

    private static JSONObject focusResult(String key, String strategy, String method) throws Exception {
        return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                .put("focus_moved", "input_focus".equals(method))
                .put("accessibility_focus_moved", "accessibility_focus".equals(method))
                .put("focus_strategy", strategy).put("focus_method", method)
                .put("outcome_verified", false);
    }

    private JSONObject activateFocusedOrIme(String key) throws Exception {
        if (navigationAccessibilityTarget != null) return activateFocused(key);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo editable = null;
        try {
            editable = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (editable == null || !editable.isEditable()) {
                if (editable != null) { editable.recycle(); editable = null; }
                editable = findFocusedEditable(root);
            }
            if (editable != null && Build.VERSION.SDK_INT >= 30) {
                if (!editable.isFocused()) editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                int actionId = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId();
                if (editable.performAction(actionId)) {
                    return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                            .put("invoked", true).put("invoke_strategy", "ime_enter");
                }
            }
        } finally {
            if (editable != null) editable.recycle();
            root.recycle();
        }
        return activateFocused(key);
    }

    private JSONObject activateFocused(String key) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo current = null;
        try {
            current = navigationFocus(root);
            if (current == null) throw new IllegalStateException("no focused Android TV element is available");
            String strategy = activateNode(current);
            clearNavigationTarget();
            if (strategy == null) throw new IllegalStateException("focused Android TV element is not invokable");
            return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                    .put("invoked", true).put("invoke_strategy", strategy);
        } finally {
            if (current != null) current.recycle();
            root.recycle();
        }
    }

    private static AccessibilityNodeInfo findFocusedNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if ((node.isFocused() || node.isAccessibilityFocused()) && node.isVisibleToUser() && node.isEnabled()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findFocusedNode(child);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo findFirstFocusable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEnabled() && node.isVisibleToUser() && node.isFocusable()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findFirstFocusable(child);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo spatialFocusCandidate(AccessibilityNodeInfo root, AccessibilityNodeInfo current, int direction, AccessibilityNodeInfo excluded) {
        Rect origin = new Rect();
        current.getBoundsInScreen(origin);
        if (origin.isEmpty()) return null;
        ArrayList<AccessibilityNodeInfo> candidates = new ArrayList<>();
        collectFocusCandidates(root, candidates, 0);
        AccessibilityNodeInfo best = null;
        long bestScore = Long.MAX_VALUE;
        int ox = origin.centerX(), oy = origin.centerY();
        for (AccessibilityNodeInfo candidate : candidates) {
            if (candidate.equals(current) || (excluded != null && candidate.equals(excluded))) { candidate.recycle(); continue; }
            Rect b = new Rect(); candidate.getBoundsInScreen(b);
            if (b.isEmpty()) { candidate.recycle(); continue; }
            int dx = b.centerX() - ox, dy = b.centerY() - oy;
            int primary, secondary;
            switch (direction) {
                case View.FOCUS_UP: primary = -dy; secondary = Math.abs(dx); break;
                case View.FOCUS_DOWN: primary = dy; secondary = Math.abs(dx); break;
                case View.FOCUS_LEFT: primary = -dx; secondary = Math.abs(dy); break;
                case View.FOCUS_RIGHT: primary = dx; secondary = Math.abs(dy); break;
                default: primary = 1; secondary = Math.abs(dx) + Math.abs(dy); break;
            }
            if (primary <= 0) { candidate.recycle(); continue; }
            long score = (candidate.isFocusable() ? 0L : 1000000000L) + (long) primary * 10000L + (long) secondary * 25L + Math.abs((long) dx) + Math.abs((long) dy);
            if (score < bestScore) {
                if (best != null) best.recycle();
                best = candidate; bestScore = score;
            } else candidate.recycle();
        }
        return best;
    }

    private static void collectFocusCandidates(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 18 || out.size() >= 220) return;
        Rect b = new Rect(); node.getBoundsInScreen(b);
        boolean candidate = node.isEnabled() && node.isVisibleToUser() && !b.isEmpty() &&
                (node.isFocusable() || node.isClickable() || node.isEditable() ||
                 (node.getText() != null && node.getText().length() > 0) ||
                 (node.getContentDescription() != null && node.getContentDescription().length() > 0));
        if (candidate) out.add(AccessibilityNodeInfo.obtain(node));
        for (int i = 0; i < node.getChildCount() && out.size() < 220; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { collectFocusCandidates(child, out, depth + 1); } finally { child.recycle(); }
        }
    }

    private JSONObject openTvApp(String key) throws Exception {
        String packageName = "com.vodafone.vtv.avsb";
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null) return global(GLOBAL_ACTION_HOME, "home").put("key", key).put("remote_strategy", "home_fallback");
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(launch);
        return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                .put("remote_strategy", "launch_live_tv").put("package", packageName);
    }

    private JSONObject exitTv(String key) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = "";
        if (root != null) {
            try {
                CharSequence p = root.getPackageName();
                if (p != null) pkg = p.toString();
            } finally { root.recycle(); }
        }
        if (!"com.vodafone.vtv.avsb".equals(pkg)) return openTvApp(key).put("remote_strategy", "exit_to_live_tv");
        long before = accessibilityEventId;
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) throw new IllegalStateException("Android rejected EXIT back action");
        Thread.sleep(140L);
        if (accessibilityEventId == before) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            Thread.sleep(140L);
        }
        return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                .put("remote_strategy", "exit_back_chain");
    }

    private JSONObject adjustVolume(int direction, String key) throws Exception {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) throw new IllegalStateException("Android audio service unavailable");
        final int stream = AudioManager.STREAM_MUSIC;
        int previous = audio.getStreamVolume(stream);
        boolean wasMuted = audio.isStreamMute(stream);
        audio.adjustStreamVolume(stream, direction, AudioManager.FLAG_SHOW_UI);
        int current = audio.getStreamVolume(stream);
        boolean muted = audio.isStreamMute(stream);
        return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                .put("remote_strategy", "audio_manager").put("input_dispatched", true)
                .put("volume_before", previous).put("volume_after", current)
                .put("volume_max", audio.getStreamMaxVolume(stream))
                .put("muted_before", wasMuted).put("muted_after", muted)
                .put("audio_state_changed", previous != current || wasMuted != muted);
    }

    private JSONObject dispatchMediaKey(int keyCode, String key) throws Exception {
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) throw new IllegalStateException("Android audio service unavailable");
        long now = android.os.SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        return new JSONObject().put("ok", true).put("action", "key").put("key", key)
                .put("remote_strategy", "media_key_dispatch").put("input_dispatched", true).put("outcome_verified", false);
    }

    private JSONObject semanticRemoteAction(String key, String[] labels) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo target = null;
        try {
            for (String label : labels) {
                target = findNodeByTextOrDescription(root, label);
                if (target == null) continue;
                String strategy = activateNode(target);
                if (strategy != null) return new JSONObject().put("ok", true).put("action", "key")
                        .put("key", key).put("remote_strategy", "semantic_" + strategy).put("matched", label);
                target.recycle(); target = null;
            }
        } finally {
            if (target != null) target.recycle();
            root.recycle();
        }
        throw new IllegalStateException("remote action is not exposed by the current Android TV screen: " + key);
    }

    private JSONObject digitKey(String digit) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo focus = null;
        try {
            focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focus != null && focus.isEditable()) {
                CharSequence current = focus.getText();
                Bundle bundle = new Bundle();
                bundle.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        (current == null ? "" : current.toString()) + digit);
                if (focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle))
                    return new JSONObject().put("ok", true).put("action", "key").put("key", digit)
                            .put("remote_strategy", "editable_digit");
            }
            AccessibilityNodeInfo target = findNodeByTextOrDescription(root, digit);
            if (target != null) {
                try {
                    String strategy = activateNode(target);
                    if (strategy != null) return new JSONObject().put("ok", true).put("action", "key")
                            .put("key", digit).put("remote_strategy", "semantic_" + strategy);
                } finally { target.recycle(); }
            }
        } finally {
            if (focus != null) focus.recycle();
            root.recycle();
        }
        throw new IllegalStateException("digit key is not exposed by the current Android TV screen: " + digit);
    }

    private static AccessibilityNodeInfo findNodeByTextOrDescription(AccessibilityNodeInfo node, String label) {
        if (node == null || label == null) return null;
        String wanted = label.trim();
        CharSequence text = node.isPassword() ? null : node.getText();
        CharSequence desc = node.getContentDescription();
        if ((text != null && wanted.equalsIgnoreCase(text.toString().trim())) ||
                (desc != null && desc.toString().toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT))))
            return AccessibilityNodeInfo.obtain(node);
        List<AccessibilityNodeInfo> hits = node.findAccessibilityNodeInfosByText(label);
        if (hits != null && !hits.isEmpty()) return AccessibilityNodeInfo.obtain(hits.get(0));
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findNodeByTextOrDescription(child, label);
                if (found != null) return found;
            } finally { child.recycle(); }
        }
        return null;
    }

    private JSONObject wakeScreen() throws Exception {
        JSONObject before = screenState(this);
        if (!before.optBoolean("interactive", true)) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) throw new IllegalStateException("Android power service unavailable");
            @SuppressWarnings("deprecation")
            PowerManager.WakeLock lock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE,
                    "ailinux-helper:remote-wake");
            lock.acquire(2000L);
            try { Thread.sleep(180L); } finally { if (lock.isHeld()) lock.release(); }
        }
        JSONObject after = screenState(this);
        return new JSONObject().put("ok", true).put("action", "wake")
                .put("was_interactive", before.optBoolean("interactive", true))
                .put("interactive", after.optBoolean("interactive", true))
                .put("keyguard_locked", after.optBoolean("keyguard_locked", false));
    }

    static JSONObject ensureScreenInteractive() throws Exception {
        DeviceControlService service = active;
        if (service == null) throw new IllegalStateException("Android accessibility control service is not enabled");
        return service.wakeScreen();
    }

    private static JSONObject screenState(Context context) throws Exception {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        boolean interactive = pm == null || pm.isInteractive();
        boolean locked = km != null && km.isKeyguardLocked();
        return new JSONObject().put("interactive", interactive).put("keyguard_locked", locked);
    }

    private void gesture(JSONObject args, boolean ignored) throws Exception {
        float x = coordinate(args, "x", getResources().getDisplayMetrics().widthPixels);
        float y = coordinate(args, "y", getResources().getDisplayMetrics().heightPixels);
        dispatchLine(x, y, x, y, boundedDuration(args.optLong("duration_ms", 80), 40, 1000));
    }

    private void longPress(JSONObject args) throws Exception {
        float x = coordinate(args, "x", getResources().getDisplayMetrics().widthPixels);
        float y = coordinate(args, "y", getResources().getDisplayMetrics().heightPixels);
        dispatchLine(x, y, x, y, boundedDuration(args.optLong("duration_ms", 650), 400, 2000));
    }

    private void swipe(JSONObject args) throws Exception {
        float x1 = coordinateAlias(args, "x", "x1", getResources().getDisplayMetrics().widthPixels);
        float y1 = coordinateAlias(args, "y", "y1", getResources().getDisplayMetrics().heightPixels);
        float x2 = coordinate(args, "x2", getResources().getDisplayMetrics().widthPixels);
        float y2 = coordinate(args, "y2", getResources().getDisplayMetrics().heightPixels);
        dispatchLine(x1, y1, x2, y2, boundedDuration(args.optLong("duration_ms", 350), 100, 3000));
    }

    private float coordinateAlias(JSONObject args, String primary, String alias, int maxExclusive) {
        if (args.has(primary)) return coordinate(args, primary, maxExclusive);
        if (args.has(alias)) return coordinate(args, alias, maxExclusive);
        throw new IllegalArgumentException(primary + " (or " + alias + ") is required");
    }

    private float coordinate(JSONObject args, String name, int maxExclusive) {
        if (!args.has(name)) throw new IllegalArgumentException(name + " is required");
        double value = args.optDouble(name, Double.NaN);
        if (!Double.isFinite(value) || value < 0 || value >= Math.max(1, maxExclusive)) throw new IllegalArgumentException("coordinate outside current display: " + name);
        return (float) value;
    }

    private long boundedDuration(long value, long min, long max) { return Math.max(min, Math.min(max, value)); }

    private void dispatchLine(float x1, float y1, float x2, float y2, long duration) throws Exception {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        CountDownLatch done = new CountDownLatch(1);
        final boolean[] completed = {false};
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { completed[0] = true; done.countDown(); }
            @Override public void onCancelled(GestureDescription g) { done.countDown(); }
        }, null);
        if (!accepted) throw new IllegalStateException("Android rejected accessibility gesture");
        if (!done.await(Math.min(5, Math.max(2, duration / 1000 + 2)), TimeUnit.SECONDS) || !completed[0])
            throw new IllegalStateException("Android accessibility gesture did not complete");
    }

    private JSONObject typeText(String raw, String targetId) throws Exception {
        String text = raw == null ? "" : raw;
        if (text.length() > 65536) text = text.substring(0, 65536);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo focus = null;
        String focusStrategy = "findFocus";
        try {
            if (targetId != null && !targetId.isEmpty()) {
                focus = resolveVerifiedTarget(root, targetId);
                if (!focus.isEditable() || !focus.isFocused())
                    throw new IllegalStateException("target is not the focused editable field; observe and focus it first");
                focusStrategy = "verified_target";
            } else {
                focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            }
            if (focus == null || !focus.isEditable()) {
                if (focus != null) { focus.recycle(); focus = null; }
                focus = findFocusedEditable(root);
                focusStrategy = "tree_focused_editable";
            }
            if (focus == null) throw new IllegalStateException("no editable input field is focused");
            Bundle bundle = new Bundle();
            bundle.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            if (!focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)) {
                focus.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                if (!focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle))
                    throw new IllegalStateException("focused field rejected text input");
                focusStrategy += "+action_focus";
            }
            boolean verified = !focus.isPassword() && focus.refresh() && text.contentEquals(focus.getText() == null ? "" : focus.getText());
            return new JSONObject().put("ok", true).put("action", "type")
                    .put("characters", text.length()).put("focus_strategy", focusStrategy)
                    .put("input_dispatched", true).put("outcome_verified", verified);
        } finally {
            if (focus != null && focus != root) focus.recycle();
            root.recycle();
        }
    }

    private static AccessibilityNodeInfo findFocusedEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isFocused()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findFocusedEditable(child);
                if (found != null) return found;
            } finally {
                child.recycle();
            }
        }
        return null;
    }

    static long currentEventId() { return accessibilityEventId; }

    static long currentSceneRevision() {
        DeviceControlService service = active;
        if (service != null) {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root != null) {
                try { return sceneRevision.observe(root.getWindowId(), String.valueOf(root.getPackageName())); }
                finally { root.recycle(); }
            }
        }
        // Losing the active window invalidates old target IDs.
        sceneRevision.observe(-1, "");
        return sceneRevision.current();
    }

    static JSONObject sceneAfterInteraction(long previousRevision, long maxWaitMs) throws Exception {
        long wait = Math.max(0L, Math.min(500L, maxWaitMs));
        long started = SystemClock.elapsedRealtime();
        long deadline = started + wait;
        long lastSeen = sceneRevision.current();
        long stableSince = started;
        boolean quietAfterChange = false;
        while (SystemClock.elapsedRealtime() < deadline) {
            long now = SystemClock.elapsedRealtime();
            long current = sceneRevision.current();
            if (current != lastSeen) {
                lastSeen = current;
                stableSince = now;
            }
            if (current != previousRevision && now - stableSince >= 65L) {
                quietAfterChange = true;
                break;
            }
            Thread.sleep(Math.min(15L, Math.max(1L, deadline - now)));
        }
        JSONObject observed = scene();
        long revision = observed.optLong("scene_revision", -1L);
        boolean changed = revision >= 0 && revision != previousRevision;
        boolean coherent = observed.optBoolean("active_window", false) && !observed.optBoolean("scene_changed", true);
        String status = !coherent ? "unavailable_or_changing"
                : !changed ? "no_relevant_change_observed"
                : quietAfterChange && revision == lastSeen ? "change_observed_quiet"
                : "change_observed_pending";
        return observed.put("before_scene_revision", previousRevision)
                .put("observation_wait_ms", SystemClock.elapsedRealtime() - started)
                .put("observation_status", status)
                .put("outcome_verified", false);
    }

    static JSONObject scene() throws Exception {
        DeviceControlService service = active;
        long sampled = SystemClock.elapsedRealtime();
        JSONObject out = new JSONObject().put("available", service != null).put("event_id", accessibilityEventId)
                .put("sampled_at_ms", System.currentTimeMillis());
        if (service == null) return out;
        JSONObject display = screenState(service);
        out.put("interactive", display.optBoolean("interactive", true));
        out.put("keyguard_locked", display.optBoolean("keyguard_locked", false));
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) { sceneRevision.observe(-1, ""); return out.put("active_window", false); }
        try {
            CharSequence pkg = root.getPackageName();
            out.put("active_window", true).put("package", pkg == null ? "" : pkg.toString());
            long revision = sceneRevision.observe(root.getWindowId(), String.valueOf(root.getPackageName()));
            JSONArray elements = new JSONArray();
            collectScene(root, "0", null, elements, 0, 220, revision);
            return out.put("elements", elements).put("count", elements.length())
                    .put("scene_revision", revision).put("scene_changed", revision != sceneRevision.current())
                    .put("collection_ms", SystemClock.elapsedRealtime() - sampled);
        } finally {
            root.recycle();
        }
    }

    private static void collectScene(AccessibilityNodeInfo node, String path, String parentId, JSONArray out, int depth, int limit, long revision) throws Exception {
        if (node == null || out.length() >= limit || depth > 18) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        CharSequence text = node.isPassword() ? null : node.getText();
        CharSequence desc = node.getContentDescription();
        CharSequence cls = node.getClassName();
        String viewId = null;
        try { viewId = node.getViewIdResourceName(); } catch (Exception ignored) { }
        boolean meaningful = node.isClickable() || node.isEditable() || node.isScrollable() || node.isFocusable() ||
                (text != null && text.length() > 0) || (desc != null && desc.length() > 0);
        String identity = nodeIdentity(node, path, revision, parentId);
        if (meaningful && node.isVisibleToUser() && !bounds.isEmpty()) {
            JSONObject item = new JSONObject()
                    .put("target_id", identity)
                    .put("parent_target_id", parentId == null ? JSONObject.NULL : parentId)
                    .put("node_path", path)
                    .put("text", text == null ? "" : clip(text.toString(), 500))
                    .put("description", desc == null ? "" : clip(desc.toString(), 500))
                    .put("class", cls == null ? "" : cls.toString())
                    .put("view_id", viewId == null ? "" : viewId)
                    .put("bounds", new JSONArray().put(bounds.left).put(bounds.top).put(bounds.right).put(bounds.bottom))
                    .put("clickable", node.isClickable())
                    .put("editable", node.isEditable())
                    .put("scrollable", node.isScrollable())
                    .put("checkable", node.isCheckable())
                    .put("checked", node.isChecked())
                    .put("selected", node.isSelected())
                    .put("focused", node.isFocused())
                    .put("enabled", node.isEnabled());
            out.put(item);
        }
        for (int i = 0; i < node.getChildCount() && out.length() < limit; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { collectScene(child, path + "." + i, identity, out, depth + 1, limit, revision); }
            finally { child.recycle(); }
        }
    }

    private static String nodeIdentity(AccessibilityNodeInfo node, String path, long revision, String parentId) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return SceneTargetIdentity.create(path, revision, String.valueOf(node.getWindowId()),
                String.valueOf(node.getPackageName()), String.valueOf(node.getViewIdResourceName()),
                String.valueOf(node.getClassName()), node.isPassword() ? "" : String.valueOf(node.getText()),
                String.valueOf(node.getContentDescription()), bounds.flattenToString(),
                String.valueOf(parentId), String.valueOf(node.isEnabled()), String.valueOf(node.isVisibleToUser()),
                String.valueOf(node.isChecked()), String.valueOf(node.isSelected()), String.valueOf(node.getChildCount()));
    }

    private static AccessibilityNodeInfo resolveVerifiedTarget(AccessibilityNodeInfo root, String targetId) {
        long revision = sceneRevision.observe(root.getWindowId(), String.valueOf(root.getPackageName()));
        String path = SceneTargetIdentity.pathForRevision(targetId, revision);
        String[] parts = path.split("\\.");
        AccessibilityNodeInfo current = root;
        boolean accepted = false;
        try {
            String prefix = "0";
            String identity = nodeIdentity(root, prefix, revision, null);
            for (int i = 1; i < parts.length; i++) {
                int index = Integer.parseInt(parts[i]);
                if (index >= current.getChildCount())
                    throw new IllegalStateException("target path changed; observe current scene");
                AccessibilityNodeInfo child = current.getChild(index);
                if (child == null) throw new IllegalStateException("target path changed; observe current scene");
                if (current != root) current.recycle();
                current = child;
                prefix += "." + index;
                identity = nodeIdentity(current, prefix, revision, identity);
            }
            Rect bounds = new Rect();
            current.getBoundsInScreen(bounds);
            if (!current.isEnabled() || !current.isVisibleToUser() || bounds.isEmpty()
                    || !targetId.equals(identity) || sceneRevision.current() != revision)
                throw new IllegalStateException("target identity changed or is not visible; observe the current scene again");
            accepted = true;
            return current;
        } finally {
            if (!accepted && current != root) current.recycle();
        }
    }

    private JSONObject invokeTarget(String targetId) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("no active accessibility window");
        AccessibilityNodeInfo target = null;
        try {
            target = resolveVerifiedTarget(root, targetId);
            // Never replace a failed exact semantic click with an ancestor or
            // coordinate click: a different UI control could receive the input.
            String strategy;
            if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) strategy = "action_click";
            else if (target.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SELECT) && target.performAction(AccessibilityNodeInfo.ACTION_SELECT)) strategy = "action_select";
            else throw new IllegalStateException("exact target is not invokable; observe and choose its clickable parent explicitly");
            return new JSONObject().put("ok", true).put("action", "invoke").put("target_id", targetId)
                    .put("invoke_strategy", strategy).put("input_dispatched", true).put("outcome_verified", false);
        } finally {
            if (target != null && target != root) target.recycle();
            root.recycle();
        }
    }

    private static AccessibilityNodeInfo resolvePath(AccessibilityNodeInfo root, String path) {
        if ("0".equals(path)) return root;
        String[] parts = path.split("\\.");
        if (parts.length == 0 || !"0".equals(parts[0])) return null;
        AccessibilityNodeInfo current = root;
        for (int i = 1; i < parts.length; i++) {
            final int childIndex;
            try { childIndex = Integer.parseInt(parts[i]); }
            catch (NumberFormatException e) { if (current != root) current.recycle(); return null; }
            if (childIndex < 0 || childIndex >= current.getChildCount()) { if (current != root) current.recycle(); return null; }
            AccessibilityNodeInfo next = current.getChild(childIndex);
            if (next == null) { if (current != root) current.recycle(); return null; }
            if (current != root) current.recycle();
            current = next;
        }
        return current;
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    static boolean isForegroundPackage(String packageName) {
        DeviceControlService service = active;
        if (service == null || packageName == null || packageName.isEmpty()) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        try {
            CharSequence current = root.getPackageName();
            return current != null && packageName.contentEquals(current);
        } finally {
            root.recycle();
        }
    }

    static JSONObject launchViaAllApps(String label, String expectedPackage) throws Exception {
        DeviceControlService service = active;
        if (service == null) throw new IllegalStateException("Android accessibility control service is not enabled");
        if (Build.VERSION.SDK_INT < 31) throw new IllegalStateException("Android all-apps accessibility action requires API 31+");
        if (isForegroundPackage(expectedPackage)) {
            return new JSONObject().put("ok", true).put("foreground", true).put("method", "already_foreground");
        }
        android.content.pm.ResolveInfo home = service.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (home == null || home.activityInfo == null || home.activityInfo.packageName == null
                || "android".equals(home.activityInfo.packageName))
            throw new IllegalStateException("no unambiguous default HOME launcher available");
        String launcherPackage = home.activityInfo.packageName;
        if (!service.performGlobalAction(GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS))
            throw new IllegalStateException("Android launcher rejected the all-apps accessibility action");
        Thread.sleep(450);

        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("launcher app drawer has no accessibility window");
        try {
            requireLauncherPackage(root, launcherPackage);
            AccessibilityNodeInfo target = findClickableText(root, label);
            if (target == null) {
                AccessibilityNodeInfo search = findEditable(root);
                if (search == null) throw new IllegalStateException("launcher app drawer exposes no searchable accessibility field");
                try {
                    requireLauncherPackage(search, launcherPackage);
                    if (!isForegroundPackage(launcherPackage))
                        throw new IllegalStateException("launcher foreground changed before search");
                    Bundle text = new Bundle();
                    text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, label);
                    if (!search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text))
                        throw new IllegalStateException("launcher search field rejected app name");
                } finally { if (search != root) search.recycle(); }
                Thread.sleep(450);
                AccessibilityNodeInfo filtered = service.getRootInActiveWindow();
                if (filtered == null) throw new IllegalStateException("launcher search results are unavailable");
                try {
                    requireLauncherPackage(filtered, launcherPackage);
                    target = findClickableText(filtered, label);
                } finally { filtered.recycle(); }
            }
            if (target == null) throw new IllegalStateException("launcher has no unique exact app label: " + label);
            try {
                requireLauncherPackage(target, launcherPackage);
                if (!isForegroundPackage(launcherPackage))
                    throw new IllegalStateException("launcher foreground changed before selection");
                if (!clickNodeOrParent(target)) throw new IllegalStateException("launcher could not click app: " + label);
            } finally { target.recycle(); }
        } finally {
            root.recycle();
        }

        long deadline = System.currentTimeMillis() + 3000;
        do {
            Thread.sleep(120);
            if (isForegroundPackage(expectedPackage)) {
                Thread.sleep(500);
                if (isForegroundPackage(expectedPackage))
                    return new JSONObject().put("ok", true).put("foreground", true).put("method", "accessibility_all_apps");
            }
        } while (System.currentTimeMillis() < deadline);
        throw new IllegalStateException("launcher opened app but foreground verification failed: " + expectedPackage);
    }

    private static void requireLauncherPackage(AccessibilityNodeInfo node, String expected) {
        if (node == null || node.getPackageName() == null || !expected.contentEquals(node.getPackageName()))
            throw new IllegalStateException("all-apps fallback did not reach the resolved HOME launcher; local navigation required");
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isEnabled() && node.isVisibleToUser() && !node.isPassword()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findEditable(child);
            if (found != child) child.recycle();
            if (found != null) return found;
        }
        return null;
    }

    private static AccessibilityNodeInfo findClickableText(AccessibilityNodeInfo root, String label) {
        List<AccessibilityNodeInfo> hits = root.findAccessibilityNodeInfosByText(label);
        if (hits == null || hits.isEmpty()) return null;
        String wanted = label == null ? "" : label.trim();
        AccessibilityNodeInfo exact = null;
        boolean ambiguous = false;
        for (AccessibilityNodeInfo hit : hits) {
            CharSequence text = hit.getText();
            CharSequence desc = hit.getContentDescription();
            if (hit.isVisibleToUser() && hit.isEnabled() && SceneTargetIdentity.exactLabel(wanted, text, desc)) {
                if (exact == null) { exact = hit; continue; }
                if (!exact.equals(hit)) ambiguous = true;
            }
            hit.recycle();
        }
        if (ambiguous) {
            if (exact != null) exact.recycle();
            return null;
        }
        return exact;
    }

    private static boolean clickNodeOrParent(AccessibilityNodeInfo node) {
        return clickNodeOrParentStrategy(node) != null;
    }

    private static String clickNodeOrParentStrategy(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; current != null && depth < 8; depth++) {
            // Some Leanback/Compose virtual nodes report clickable=false even though
            // ACTION_CLICK is implemented. Trust the action result, not the metadata bit.
            boolean clicked = current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            AccessibilityNodeInfo parent = clicked ? null : current.getParent();
            if (current != node) current.recycle();
            if (clicked) return depth == 0 ? "action_click" : "parent_action_click";
            current = parent;
        }
        if (current != null && current != node) current.recycle();
        return null;
    }

    private String activateNode(AccessibilityNodeInfo node) throws Exception {
        String clicked = clickNodeOrParentStrategy(node);
        if (clicked != null) return clicked;
        if (node.performAction(AccessibilityNodeInfo.ACTION_SELECT)) return "action_select";
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (!bounds.isEmpty()) {
            try {
                dispatchLine(bounds.exactCenterX(), bounds.exactCenterY(), bounds.exactCenterX(), bounds.exactCenterY(), 80L);
                return "center_gesture";
            } catch (IllegalStateException ignored) {
                // Preserve fail-closed behavior: only claim success when Android confirms the gesture.
            }
        }
        return null;
    }

    private void rebindWorkspaceShare() {
        if (!WorkspaceService.isActive()) return;
        Intent intent = new Intent(this, WorkspaceService.class).setAction(WorkspaceService.ACTION_REFRESH_SHARE);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        } catch (Exception ignored) { }
    }

    @Override protected void onServiceConnected() { sceneRevision.reset(); active = this; rebindWorkspaceShare(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        accessibilityEventId++;
        switch (event.getEventType()) {
            case AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED:
            case AccessibilityEvent.TYPE_WINDOWS_CHANGED:
                // Observe actual active window, not the package that merely sent
                // a notification/window event. A real foreground transition
                // still invalidates IDs even if no remote observation occurs.
                currentSceneRevision();
                sceneRevision.mutation(event.getWindowId(), event.getPackageName() == null ? null : event.getPackageName().toString());
                break;
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED:
            case AccessibilityEvent.TYPE_VIEW_SCROLLED:
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
                sceneRevision.mutation(event.getWindowId(), event.getPackageName() == null ? null : event.getPackageName().toString());
                break;
            default: break;
        }
    }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { clearNavigationTarget(); if (active == this) { sceneRevision.reset(); active = null; } rebindWorkspaceShare(); super.onDestroy(); }
}
