package me.ailinux.workspace;

/** Package-level edition selection; no hardware permissions are inferred. */
final class HelperEdition {
    private HelperEdition() { }

    enum Edition {
        PHONE("me.ailinux.workspace", "android", true),
        TV("me.ailinux.workspace.tv", "android-tv", true),
        QUEST("me.ailinux.workspace.quest", "android-quest", false);

        final String packageName;
        final String artifactKey;
        final boolean legacyCatalogUpdates;

        Edition(String packageName, String artifactKey, boolean legacyCatalogUpdates) {
            this.packageName = packageName;
            this.artifactKey = artifactKey;
            this.legacyCatalogUpdates = legacyCatalogUpdates;
        }

        String apkName(String version) {
            return "AILinux-Helper-" + version + "-" + artifactKey + ".apk";
        }
    }

    static Edition edition(String packageName) {
        for (Edition known : Edition.values()) {
            if (known.packageName.equals(packageName)) return known;
        }
        return null;
    }

    static boolean isQuest(String packageName) {
        return edition(packageName) == Edition.QUEST;
    }

    static boolean allowsAutoUpdate(String packageName) {
        Edition edition = edition(packageName);
        return edition != null && edition.legacyCatalogUpdates;
    }

    static String label(String packageName) {
        return isQuest(packageName) ? "AILinux Helper Quest" : "AILinux Helper";
    }
}
