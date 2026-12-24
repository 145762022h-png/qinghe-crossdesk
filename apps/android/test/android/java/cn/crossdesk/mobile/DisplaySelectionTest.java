package cn.crossdesk.mobile;

import org.junit.Test;
import static org.junit.Assert.*;

public class DisplaySelectionTest {
    @Test public void onlyTwoDisplaysHaveADirectTarget() {
        DisplaySelection state = new DisplaySelection();
        assertEquals(-1, state.quickTarget());
        assertFalse(state.begin(0));
        state.updateCount(1);
        assertEquals(-1, state.quickTarget());
        assertFalse(state.begin(1));
        state.updateCount(2);
        assertEquals(1, state.quickTarget());
        state.updateCount(3);
        assertEquals(-1, state.quickTarget());
        state.updateCount(12);
        assertEquals(8, state.displayCount);
        assertFalse(state.begin(8));
        assertTrue(state.begin(7));
    }

    @Test public void onlyTheRequestedFrameCommitsAndReenablesSwitching() {
        DisplaySelection state = new DisplaySelection();
        state.updateCount(2);
        assertFalse(state.begin(0));
        assertTrue(state.begin(state.quickTarget()));
        assertTrue(state.switching());
        assertEquals(-1, state.quickTarget());
        assertFalse(state.begin(1));
        assertFalse(state.confirm(-1));
        assertFalse(state.confirm(0));
        assertEquals(0, state.selectedDisplay);
        assertTrue(state.confirm(1));
        assertFalse(state.confirm(1));
        assertEquals(1, state.selectedDisplay);
        assertFalse(state.switching());
        assertEquals(0, state.quickTarget());
    }

    @Test public void timeoutAndBackgroundCancellationIgnoreLateFrames() {
        DisplaySelection state = new DisplaySelection();
        state.updateCount(3);
        assertTrue(state.begin(1));
        assertTrue(state.confirm(1));
        assertTrue(state.begin(2));
        state.cancel();
        assertFalse(state.confirm(2));
        assertEquals(1, state.selectedDisplay);
        assertTrue(state.begin(2));
        assertFalse(state.updateCount(3));
        assertTrue(state.updateCount(2));
        assertFalse(state.switching());
        assertEquals(1, state.selectedDisplay);
        assertTrue(state.updateCount(1));
        assertEquals(0, state.selectedDisplay);
    }
}
