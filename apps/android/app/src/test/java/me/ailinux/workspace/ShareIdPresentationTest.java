package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShareIdPresentationTest {
    @Test public void copyRequiresCurrentAckAndUnexpiredId(){
        ShareIdPresentation state=new ShareIdPresentation();
        state.generating();
        assertEquals("",state.visible("pending",900,100));
        state.checking();
        assertEquals("",state.visible("pending",900,100));
        state.ready();
        assertEquals("pending",state.visible("pending",900,899));
        assertEquals("",state.visible("pending",900,900));
        assertTrue(state.label(true,true,900,900).contains("expired"));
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
        state.generating();
        assertEquals("",state.visible("old",0,100));
    }
    @Test public void unconfirmedAndRestartedIdsStayHidden(){
        ShareIdPresentation state=new ShareIdPresentation();
        assertEquals("",state.visible("saved",900,100));
        state.ready();state.checking();
        assertEquals("",state.visible("saved",900,100));
        state.unconfirmed();
        assertFalse(state.pending());
        assertTrue(state.label(true,true,900,100).contains("not verified"));
    }
}
