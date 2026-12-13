package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShareIdPresentationTest {
    @Test public void copyRequiresCurrentAckAndUnexpiredId(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.generating(100L);
        assertEquals("",state.visible("pending",900,100));
        state.checking(100L);
        assertEquals("",state.visible("pending",900,100));
        state.ready();
        assertEquals("pending",state.visible("pending",900,899));
        assertEquals("",state.visible("pending",900,900));
        assertTrue(state.label(true,true,900,900).contains("expired"));
    }
    @Test public void elapsedTimeSurvivesRegistrationAndRetry(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.generating(1000L);
        state.checking(6000L);
        state.checking(11000L);
        assertTrue(state.pending());
        assertEquals(15L,state.elapsedSeconds(16000L));
        assertTrue(state.progressHint(16000L).contains("Still waiting"));
        assertTrue(state.progressHint(16000L).contains("15 s"));
        state.ready();
        assertFalse(state.pending());
        assertEquals("",state.progressHint(17000L));
    }
    @Test public void savedButIdleIdDoesNotBlockGenerate(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.saved(1000L);
        assertFalse(state.pending());
        assertEquals("",state.visible("saved",9000L,2000L));
        state.checking(3000L);
        assertTrue(state.pending());
        state.unconfirmed();
        assertFalse(state.pending());
    }
    @Test public void pendingStatusTakesPriorityOverPriorLease(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.generating(1000L);
        assertTrue(state.label(false,true,0L,2000L).contains("Generating"));
        state.unconfirmed();
        assertFalse(state.pending());
        state.generating(3000L);
        assertEquals(1L,state.elapsedSeconds(4000L));
    }
    @Test public void countdownRoundsUpUntilExpiry(){
        assertEquals(1L,ShareIdPresentation.remainingSeconds(900L,899L));
        assertEquals(0L,ShareIdPresentation.remainingSeconds(900L,900L));
        assertEquals(-1L,ShareIdPresentation.remainingSeconds(0L,900L));
    }
    @Test public void consumedIdCannotBeCopiedAgain(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.ready();state.consumed();
        assertEquals("",state.visible("old",0,100));
        assertTrue(state.label(false,true,0,100).contains("consumed"));
        state.generating(100L);
        assertEquals("",state.visible("old",0,100));
    }
    @Test public void unconfirmedAndRestartedIdsStayHidden(){
        ShareIdPresentation state=new ShareIdPresentation();
        assertEquals("",state.visible("saved",900,100));
        state.ready();state.checking(100L);
        assertEquals("",state.visible("saved",900,100));
        state.unconfirmed();
        assertFalse(state.pending());
        assertTrue(state.label(true,true,900,100).contains("not verified"));
    }
}
