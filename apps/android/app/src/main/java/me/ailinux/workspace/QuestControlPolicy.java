package me.ailinux.workspace;

/** Keep Quest app launch separate from Accessibility input and remote compute. */
final class QuestControlPolicy {
    private QuestControlPolicy() { }

    static boolean appGrant(boolean quest, boolean granted) {
        return quest && granted;
    }

    static boolean inputReady(boolean requested, boolean accessibilityReady) {
        return requested && accessibilityReady;
    }

    static boolean appOpsReady(boolean inputReady, boolean questAppGrant) {
        return inputReady || questAppGrant;
    }

    static boolean allowsQuestAction(String action) {
        return "list".equals(action) || "launch".equals(action) || "focus".equals(action);
    }

    static boolean canLaunch(boolean grant, boolean foreground, boolean focused, boolean interactive) {
        return grant && foreground && focused && interactive;
    }
}
