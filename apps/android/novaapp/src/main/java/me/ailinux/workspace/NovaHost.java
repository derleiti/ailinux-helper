package me.ailinux.workspace;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityManager;

final class NovaHost {
    private final AccessibilityManager accessibility;
    final boolean headset;

    NovaHost(Context context) {
        accessibility = context.getSystemService(AccessibilityManager.class);
        headset = NovaDevice.headset(context.getPackageManager()
                .hasSystemFeature("android.hardware.vr.headtracking"), Build.MANUFACTURER, Build.MODEL);
    }

    boolean isolated(boolean online) {
        if (accessibility == null) return false;
        int sensitive = AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES
                | AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT;
        for (AccessibilityServiceInfo service : accessibility.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if ((service.getCapabilities() & sensitive) != 0) return false;
        }
        return NovaDevice.permit(online, false);
    }

    String blocked() { return "Offline gehen und aktive Bedienungshilfen mit Fernzugriff prüfen."; }
    void enter(Runnable stop) { /* No Helper executor in this package. */ }
    void leave(Runnable stop) { }
}
