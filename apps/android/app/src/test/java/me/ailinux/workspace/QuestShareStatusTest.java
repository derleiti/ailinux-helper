package me.ailinux.workspace;
import org.junit.Test;
import java.util.Set;
import static org.junit.Assert.*;
public class QuestShareStatusTest {
    @Test public void onlyChangedGrantsInvalidateAcceptedWork(){
        for(int old=0;old<16;old++)for(int next=0;next<16;next++){
            assertEquals(old!=next,QuestShareStatus.grantsChanged((next&1)!=0,(next&2)!=0,(next&4)!=0,(next&8)!=0,(old&1)!=0,(old&2)!=0,(old&4)!=0,(old&8)!=0));
        }
    }
    @Test public void activeHidAnnouncesInputButAckIsNotReadback(){
        QuestShareStatus s=new QuestShareStatus();
        s.sent(Set.of("computer_input","vision_observe"),100);
        s.acknowledged(true,null);
        assertTrue(s.inputState(true).contains("readback unavailable"));
        assertTrue(s.summary(true).contains("computer_input"));
        assertFalse(s.refreshDue(15099,true,true,true));
        assertTrue(s.refreshDue(15100,true,true,true));
    }
    @Test public void missingCapabilityIsVisibleAndRefreshesWithoutGrant(){
        QuestShareStatus s=new QuestShareStatus();
        s.sent(Set.of("computer_input"),0);
        s.acknowledged(true,Set.of("vision_observe"));
        assertTrue(s.inputState(true).contains("missing"));
        assertTrue(s.refreshDue(15000,true,true,true));
        assertFalse(s.refreshDue(15000,true,false,true));
        s.sent(Set.of("computer_input"),15000);
        assertFalse(s.refreshDue(30000,true,true,true));
        s.acknowledged(true,Set.of("computer_input"));
        assertTrue(s.inputState(true).contains("confirmed"));
        s.reset();
        assertFalse(s.refreshDue(100000,true,true,true));
        assertTrue(s.inputState(false).contains("not locally"));
    }
    @Test public void detachedOrPendingCannotRefresh(){
        QuestShareStatus s=new QuestShareStatus();
        s.sent(Set.of("vision_observe"),0);
        s.acknowledged(false,null);
        assertFalse(s.refreshDue(15000,true,true,true));
        s.acknowledged(true,null);
        assertFalse(s.refreshDue(15000,false,true,true));
        assertFalse(s.refreshDue(15000,true,true,false));
        assertTrue(s.inputState(true).contains("not announced"));
    }
}
