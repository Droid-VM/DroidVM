// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.base;

/**
 * Fallback for Android versions that capture raw contacts instead of system gestures.
 * Positions are millimetres; pointer IDs form a stable mask, independent of index order.
 */
public final class TouchpadGestureRecognizer {
    private static final int LEFT = PointerButtons.BTN_LEFT;
    private static final int RIGHT = LEFT + 1;
    private static final float MOVE_COUNTS_PER_MM = 12f;
    private static final float SCROLL_MM_PER_NOTCH = 3f;
    private static final float TAP_MAX_TRAVEL_MM = 2f;
    private static final long TAP_MAX_DURATION_MS = 250;

    private final PointerEventQueue.Output out;
    private final boolean natural;
    private long fingers;
    private long started;
    private int count;
    private int maxCount;
    private int buttons;
    private int primary;
    private int emittedButtons;
    private float lastX;
    private float lastY;
    private float travel;
    private float moveX;
    private float moveY;
    private float wheelX;
    private float wheelY;
    private boolean clicked;

    public TouchpadGestureRecognizer(PointerEventQueue.Output out, boolean natural) {
        this.out = out;
        this.natural = natural;
    }

    public void frame(long nextFingers, float xMm, float yMm, long time, int nextButtons) {
        int nextCount = Long.bitCount(nextFingers);
        if (count == 0 && nextCount > 0) {
            started = time;
            travel = 0;
            maxCount = 0;
            clicked = buttons != 0;
            clearRemainders();
        }
        maxCount = Math.max(maxCount, nextCount);
        // A primary press with two raw contacts is a secondary click.
        updateButtons(nextButtons, nextCount);
        if (nextCount > 0 && nextFingers == fingers) {
            float dx = xMm - lastX;
            float dy = yMm - lastY;
            travel += (float) Math.hypot(dx, dy);
            if (nextCount == 1 || primary != 0) {
                moveX += dx * MOVE_COUNTS_PER_MM;
                moveY += dy * MOVE_COUNTS_PER_MM;
                int x = (int) moveX;
                int y = (int) moveY;
                moveX -= x;
                moveY -= y;
                if (x != 0 || y != 0) out.move(x, y);
            } else if (nextCount == 2) {
                wheelX += dx / SCROLL_MM_PER_NOTCH;
                wheelY -= dy / SCROLL_MM_PER_NOTCH;
                int h = (int) wheelX;
                int v = (int) wheelY;
                wheelX -= h;
                wheelY -= v;
                if (h != 0 || v != 0) out.scroll(natural ? -v : v, natural ? -h : h);
            }
        }
        if (nextCount == 0 && count > 0 && !clicked && travel < TAP_MAX_TRAVEL_MM
                && time - started <= TAP_MAX_DURATION_MS && maxCount <= 2) {
            int code = maxCount == 2 ? RIGHT : LEFT;
            out.button(code, true);
            out.button(code, false);
        }
        if (nextFingers != fingers) clearRemainders();
        fingers = nextFingers;
        count = nextCount;
        lastX = xMm;
        lastY = yMm;
    }

    public void setButtons(int next) {
        updateButtons(next, count);
    }

    private void updateButtons(int next, int contacts) {
        next &= PointerButtons.BUTTON_MASK;
        if (((buttons ^ next) & 1) != 0) {
            if ((next & 1) != 0) {
                primary = contacts >= 2 ? RIGHT : LEFT;
                clicked = true;
            } else {
                primary = 0;
            }
        }
        if (((buttons | next) & ~1) != 0) cancelTap();
        // Remapped primary and explicit secondary can both own the guest right button.
        // Emit their union so releasing either source cannot release the other source.
        int nextEmitted = (next & ~1) | (primary == 0 ? 0 : 1 << (primary - LEFT));
        int changed = emittedButtons ^ nextEmitted;
        emittedButtons = nextEmitted;
        for (int bit = 0; bit < PointerButtons.BUTTON_COUNT; bit++) {
            int flag = 1 << bit;
            if ((changed & flag) != 0) out.button(LEFT + bit, (nextEmitted & flag) != 0);
        }
        buttons = next;
    }

    private void clearRemainders() {
        moveX = 0;
        moveY = 0;
        wheelX = 0;
        wheelY = 0;
    }

    public void cancelTap() {
        clicked = true;
    }

    public void reset() {
        updateButtons(0, 0);
        fingers = 0;
        count = 0;
        maxCount = 0;
        clicked = false;
        clearRemainders();
    }
}
