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

    static boolean needsAccessibility(String action, boolean semanticTarget) {
        return "home".equals(action) || "back".equals(action) || "recents".equals(action)
                || "notifications".equals(action) || "invoke".equals(action)
                || "type".equals(action) || "tap".equals(action) || "swipe".equals(action)
                || "long_press".equals(action) || (semanticTarget && "click".equals(action));
    }

    static boolean activePanel(boolean visible, boolean windowFocused,
                               boolean multiWindow, boolean topResumed) {
        // Horizon panels may be top-resumed without a conventional window focus.
        // Never substitute ordinary onResume or visibility alone for activity selection.
        return visible && (windowFocused || (multiWindow && topResumed));
    }

    static boolean canLaunch(boolean grant, boolean foreground, boolean activePanel,
                             boolean interactive, boolean unlocked) {
        return grant && foreground && activePanel && interactive && unlocked;
    }
}
