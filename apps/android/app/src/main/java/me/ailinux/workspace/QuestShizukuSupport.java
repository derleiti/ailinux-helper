package me.ailinux.workspace;

import android.app.Activity;
import android.widget.LinearLayout;
import org.json.JSONObject;

/** Optional Quest-only integration; other APKs do not depend on Shizuku. */
final class QuestShizukuSupport {
    interface Adapter {
        JSONObject status() throws Exception;
        void addControls(Activity activity, LinearLayout layout);
    }

    private static volatile Adapter adapter;

    private QuestShizukuSupport() { }

    static void install(Adapter value) { adapter = value; }

    static JSONObject status() throws Exception {
        Adapter current = adapter;
        return current == null ? new JSONObject().put("available", false)
                .put("hid_input_ready", false) : current.status();
    }

    static void addControls(Activity activity, LinearLayout layout) {
        Adapter current = adapter;
        if (current != null) current.addControls(activity, layout);
    }
}
