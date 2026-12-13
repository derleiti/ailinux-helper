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
    @Test public void launchRequiresGrantAndFocusedLiveActivity() {
        assertTrue(QuestControlPolicy.canLaunch(true, true, true, true));
        assertFalse(QuestControlPolicy.canLaunch(false, true, true, true));
        assertFalse(QuestControlPolicy.canLaunch(true, false, true, true));
        assertFalse(QuestControlPolicy.canLaunch(true, true, false, true));
        assertFalse(QuestControlPolicy.canLaunch(true, true, true, false));
    }
}
