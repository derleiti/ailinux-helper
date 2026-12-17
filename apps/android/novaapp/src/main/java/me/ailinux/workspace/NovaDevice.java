package me.ailinux.workspace;

final class NovaDevice {
    static boolean headset(boolean tracking, String manufacturer, String model) {
        return tracking || (("Oculus".equalsIgnoreCase(manufacturer)
                || "Meta".equalsIgnoreCase(manufacturer)) && model.startsWith("Quest"));
    }

    static boolean permit(boolean network, boolean remoteInput) {
        return !network && !remoteInput;
    }
}
