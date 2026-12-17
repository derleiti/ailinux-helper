package me.ailinux.workspace;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.view.accessibility.AccessibilityManager;

final class NovaHost {
    private final AccessibilityManager accessibility;
    private final Context app;
    final boolean headset;

    NovaHost(Context context) {
        app = context;
        accessibility = context.getSystemService(AccessibilityManager.class);
        headset = false; // Android smartphone/tablet build; Quest has its own APK.
    }

    private java.util.List<AccessibilityServiceInfo> sensitiveServices() {
        java.util.List<AccessibilityServiceInfo> found = new java.util.ArrayList<>();
        if (accessibility == null) return found;
        int sensitive = AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES
                | AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT;
        for (AccessibilityServiceInfo service : accessibility.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if ((service.getCapabilities() & sensitive) != 0) found.add(service);
        }
        return found;
    }

    boolean isolated(boolean online) {
        return accessibility != null && sensitiveServices().isEmpty()
                && NovaDevice.permit(online, false);
    }

    String blocked(boolean online) {
        StringBuilder why = new StringBuilder("Blockiert:");
        if (online) why.append(" Netzwerk aktiv (WLAN/Mobil/VPN komplett aus, Flugmodus);");
        if (accessibility == null) why.append(" Bedienungshilfen-Status nicht lesbar;");
        for (AccessibilityServiceInfo service : sensitiveServices()) {
            CharSequence label = service.getResolveInfo().serviceInfo
                    .loadLabel(app.getPackageManager());
            why.append(" Bedienungshilfe aktiv: ").append(label).append(";");
        }
        if (why.length() == "Blockiert:".length())
            why.append(" Fenster-Fokus fehlt, Nova erneut öffnen;");
        return why.toString();
    }
    void enter(Runnable stop) { /* No Helper executor in this package. */ }
    void leave(Runnable stop) { }
}
