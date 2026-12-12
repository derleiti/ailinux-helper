package me.ailinux.workspace;

/** Package-level edition selection; no hardware permissions are inferred. */
final class HelperEdition {
    private HelperEdition() { }

    static boolean isQuest(String packageName) {
        return "me.ailinux.workspace.quest".equals(packageName);
    }

    static boolean allowsAutoUpdate(String packageName) {
        // The sideloaded Quest preview has no production update catalog yet.
        return !isQuest(packageName);
    }

    static String label(String packageName) {
        return isQuest(packageName) ? "AILinux Helper Quest" : "AILinux Helper";
    }
}
