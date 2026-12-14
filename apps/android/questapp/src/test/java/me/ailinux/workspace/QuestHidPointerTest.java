package me.ailinux.workspace;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;
public class QuestHidPointerTest {
    @Test public void dragPreservesButtonAcrossAllChunksAndReleases()throws Exception{
        QuestHidPointer p=new QuestHidPointer();List<int[]> r=new ArrayList<>();
        p.down(1,100,r::add);p.move(300,-128,200,r::add);p.up(1,r::add);
        assertEquals(5,r.size());
        assertArrayEquals(new int[]{1,0,0,0},r.get(0));
        assertArrayEquals(new int[]{1,127,129,0},r.get(1));
        assertArrayEquals(new int[]{1,127,255,0},r.get(2));
        assertArrayEquals(new int[]{1,46,0,0},r.get(3));
        assertArrayEquals(new int[4],r.get(4));assertEquals(0,p.held());
    }
    @Test public void idleAndAbsoluteTimeoutBoundHold()throws Exception{
        QuestHidPointer p=new QuestHidPointer();List<int[]> r=new ArrayList<>();
        p.down(1,100,r::add);
        assertFalse(p.expired(10099));assertTrue(p.expired(10100));
        try{p.move(1,0,10100,r::add);fail();}catch(IllegalStateException expected){}
        assertEquals(0,p.held());assertArrayEquals(new int[4],r.get(r.size()-1));
        p.down(1,20000,r::add);
        p.move(1,0,29000,r::add);p.move(1,0,38000,r::add);p.move(1,0,47000,r::add);
        assertFalse(p.expired(49999));assertTrue(p.expired(50000));
        p.release(r::add);assertEquals(0,p.held());
    }
    @Test public void abortAlwaysNeutralizesAndIsIdempotent()throws Exception{
        QuestHidPointer p=new QuestHidPointer();List<int[]> r=new ArrayList<>();
        p.down(4,100,r::add);p.release(r::add);p.release(r::add);
        p.up(4,r::add);assertEquals(0,p.held());
        assertArrayEquals(new int[4],r.get(r.size()-1));
        p.move(-1,1,200,r::add);
        assertArrayEquals(new int[]{0,255,1,0},r.get(r.size()-1));
    }
    @Test public void duplicateDownAndWrongUpCannotChangeHeldButton()throws Exception{
        QuestHidPointer p=new QuestHidPointer();List<int[]> r=new ArrayList<>();
        p.down(1,0,r::add);
        try{p.down(2,1,r::add);fail();}catch(IllegalStateException expected){}
        try{p.up(2,r::add);fail();}catch(IllegalArgumentException expected){}
        try{p.requireReleased();fail();}catch(IllegalStateException expected){}
        assertEquals(1,p.held());assertEquals(1,r.size());
        p.up(1,r::add);p.requireReleased();assertEquals(0,p.held());
    }
    @Test public void failedReleaseStillClearsLogicalState()throws Exception{
        QuestHidPointer p=new QuestHidPointer();p.down(1,0,data->{});
        try{p.release(data->{throw new java.io.IOException("fixture");});fail();}
        catch(java.io.IOException expected){}
        assertEquals(0,p.held());
    }
}
