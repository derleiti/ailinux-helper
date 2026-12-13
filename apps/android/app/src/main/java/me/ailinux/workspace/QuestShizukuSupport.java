package me.ailinux.workspace;

import android.app.Activity;
import android.widget.LinearLayout;
import org.json.JSONObject;
import java.util.function.BooleanSupplier;

/** Optional Quest-only integration; other APKs do not depend on Shizuku. */
final class QuestShizukuSupport {
    interface Adapter {
        JSONObject status() throws Exception;
        void addControls(Activity activity, LinearLayout layout);
        boolean hidReady();
        long captureHidGrant();
        void setHidTransportReady(boolean ready);
        void stopHid();
        void noteTransportInbound();
        JSONObject executeHid(JSONObject args, long grant, BooleanSupplier active) throws Exception;
    }

    private static volatile Adapter adapter;

    private QuestShizukuSupport() { }

    static void install(Adapter value) { adapter = value; }

    static JSONObject status() throws Exception {
        Adapter current = adapter;
        return current == null ? new JSONObject().put("available", false)
                .put("hid_input_ready", false) : current.status();
    }

    static boolean hidReady() {
        Adapter current = adapter;
        return current != null && current.hidReady();
    }

    static long captureHidGrant() {
        Adapter current = adapter;
        return current == null ? -1 : current.captureHidGrant();
    }

    static void setHidTransportReady(boolean ready) {
        Adapter current = adapter;
        if (current != null) current.setHidTransportReady(ready);
    }

    static void noteTransportInbound() {
        Adapter current = adapter;
        if (current != null) current.noteTransportInbound();
    }

    static void stopHid() {
        Adapter current = adapter;
        if (current != null) current.stopHid();
    }

    static JSONObject executeHid(JSONObject args, long grant, BooleanSupplier active) throws Exception {
        Adapter current = adapter;
        if (current == null) throw new IllegalStateException("Quest HID adapter unavailable");
        return current.executeHid(args, grant, active);
    }

    static void addControls(Activity activity, LinearLayout layout) {
        Adapter current = adapter;
        if (current != null) current.addControls(activity, layout);
    }
}
