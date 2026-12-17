package me.ailinux.workspace;

final class NovaDevice {
    static boolean permit(boolean network, boolean remoteInput) {
        return !network && !remoteInput;
    }
}
