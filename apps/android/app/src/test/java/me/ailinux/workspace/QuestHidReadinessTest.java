package me.ailinux.workspace;
import org.junit.Test;
import static org.junit.Assert.*;
public class QuestHidReadinessTest {
    @Test public void allPrerequisitesRequired(){
        assertEquals("",QuestHidReadiness.blocker(true,true,true,true,true,true));
        assertTrue(QuestHidReadiness.blocker(false,true,true,true,true,true).contains("Pair"));
        assertTrue(QuestHidReadiness.blocker(true,false,true,true,true,true).contains("Pair"));
        assertTrue(QuestHidReadiness.blocker(true,true,false,true,true,true).contains("Vision"));
        assertTrue(QuestHidReadiness.blocker(true,true,true,false,true,true).contains("Shizuku"));
        assertTrue(QuestHidReadiness.blocker(true,true,true,true,false,true).contains("awake"));
        assertTrue(QuestHidReadiness.blocker(true,true,true,true,true,false).contains("unlocked"));
    }
}
