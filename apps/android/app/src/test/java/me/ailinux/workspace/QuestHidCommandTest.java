package me.ailinux.workspace;

import org.junit.Test;
import static org.junit.Assert.*;

public class QuestHidCommandTest {
    @Test public void signedRelativeReports() {
        assertArrayEquals(new int[]{0,129,127,255}, QuestHidCommand.mouseReport(0,-127,127,-1));
        assertEquals(127, QuestHidCommand.chunk(508));
        assertEquals(-127, QuestHidCommand.chunk(-508));
        QuestHidCommand.validateMove(508,-508);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsExtremeMove() {
        QuestHidCommand.validateMove(Integer.MIN_VALUE,0);
    }
    @Test public void buttonAndWheelPolicy() {
        assertEquals(1,QuestHidCommand.button("left"));
        assertEquals(2,QuestHidCommand.button("right"));
        assertEquals(4,QuestHidCommand.button("middle"));
        QuestHidCommand.validateClick(1,2);
        QuestHidCommand.validateScroll(-12);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsUnboundedWheel() {
        QuestHidCommand.validateScroll(13);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsInvalidButton() {
        QuestHidCommand.validateClick(7,1);
    }
    @Test public void keyboardReportAlwaysSupportsRelease() {
        int[] chord=QuestHidCommand.chord(new String[]{"Ctrl","Shift","a"});
        assertArrayEquals(new int[]{4,3},chord);
        assertArrayEquals(new int[]{3,0,4,0,0,0,0,0},QuestHidCommand.keyboardReport(chord[0],chord[1]));
        assertArrayEquals(new int[8],QuestHidCommand.keyboardReport(0,0));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsMultipleKeys() {
        QuestHidCommand.chord(new String[]{"a","b"});
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsModifierOnly() {
        QuestHidCommand.chord(new String[]{"Alt"});
    }
    @Test(expected=IllegalArgumentException.class) public void serviceRejectsUnmappedUsage() {
        QuestHidCommand.validateKey(0x46,0);
    }
    @Test(expected=IllegalArgumentException.class) public void serviceRejectsUnmappedModifier() {
        QuestHidCommand.validateKey(4,8);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsUnmappedSystemKey() {
        QuestHidCommand.chord(new String[]{"power"});
    }
}
