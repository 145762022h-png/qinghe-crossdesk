package cn.crossdesk.mobile;

/** Main-thread display state. The native stream changes before its first rendered frame. */
final class DisplaySelection {
    static final int LIMIT = 8; // rtc_bridge.cpp, nControl(display_id)
    int displayCount, selectedDisplay;
    private int pending = -1;

    boolean switching() { return pending >= 0; }

    // Return true when a removed display requires rerouting the native stream.
    boolean updateCount(int count) {
        displayCount = Math.min(LIMIT, Math.max(0, count));
        boolean lostSelected = selectedDisplay > 0 && selectedDisplay >= displayCount;
        boolean lostPending = switching() && pending >= displayCount;
        if (!lostSelected && !lostPending) return false;
        if (lostSelected) selectedDisplay = 0;
        cancel();
        return true;
    }

    int quickTarget() {
        return displayCount == 2 && !switching() ? 1 - selectedDisplay : -1;
    }

    boolean begin(int index) {
        if (switching() || index < 0 || index >= displayCount || index == selectedDisplay) return false;
        pending = index;
        return true;
    }

    boolean confirm(int frameDisplay) {
        if (!switching() || frameDisplay != pending) return false;
        selectedDisplay = pending;
        pending = -1;
        return true;
    }

    void cancel() { pending = -1; }
}
