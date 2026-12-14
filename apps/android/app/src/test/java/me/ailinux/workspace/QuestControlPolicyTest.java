package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class QuestControlPolicyTest {
    @Test public void appGrantDoesNotEnableInput() {
        assertTrue(QuestControlPolicy.appGrant(true, true));
        assertFalse(QuestControlPolicy.inputReady(true, false));
        assertTrue(QuestControlPolicy.appOpsReady(false, true));
    }
    @Test public void defaultDenyAndOtherEditionsUnaffected() {
        assertFalse(QuestControlPolicy.appGrant(true, false));
        assertFalse(QuestControlPolicy.appGrant(false, true));
        assertFalse(QuestControlPolicy.appOpsReady(false, false));
        assertTrue(QuestControlPolicy.appOpsReady(true, false));
    }
    @Test public void onlyExplicitLauncherActionsAllowed() {
        for (String action : new String[]{"list", "launch", "focus"})
            assertTrue(QuestControlPolicy.allowsQuestAction(action));
        for (String action : new String[]{"close", "open_url", "update_helper", "tap", "shell", "", null})
            assertFalse(QuestControlPolicy.allowsQuestAction(action));
    }
    @Test public void launchRequiresGrantAndActiveUnlockedLiveActivity() {
        assertTrue(QuestControlPolicy.canLaunch(true, true, true, true, true));
        assertFalse(QuestControlPolicy.canLaunch(false, true, true, true, true));
        assertFalse(QuestControlPolicy.canLaunch(true, false, true, true, true));
        assertFalse(QuestControlPolicy.canLaunch(true, true, false, true, true));
        assertFalse(QuestControlPolicy.canLaunch(true, true, true, false, true));
        assertFalse(QuestControlPolicy.canLaunch(true, true, true, true, false));
    }

    @Test public void questMultiWindowUsesTopResumedWhenWindowFocusIsAbsent() {
        assertTrue(QuestControlPolicy.activePanel(true, false, true, true));
        assertTrue(QuestControlPolicy.activePanel(true, true, false, false));
        assertFalse(QuestControlPolicy.activePanel(false, true, true, true));
        assertFalse(QuestControlPolicy.activePanel(false, false, true, true));
        assertFalse(QuestControlPolicy.activePanel(true, false, true, false));
        assertFalse(QuestControlPolicy.activePanel(true, false, false, true));
    }
    @Test public void systemNavigationIsNotPhysicalHidKeyboardHome() {
        assertTrue(QuestControlPolicy.needsAccessibility("home", false));
        assertTrue(QuestControlPolicy.needsAccessibility("invoke", true));
        assertTrue(QuestControlPolicy.needsAccessibility("click", true));
        assertTrue(QuestControlPolicy.needsAccessibility("type", false));
        assertFalse(QuestControlPolicy.needsAccessibility("key", false));
        assertFalse(QuestControlPolicy.needsAccessibility("click", false));
        assertFalse(QuestControlPolicy.needsAccessibility("mouse_down", false));
    }
}
