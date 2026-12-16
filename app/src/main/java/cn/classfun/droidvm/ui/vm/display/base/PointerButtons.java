// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.base;

import java.util.HashMap;
import java.util.Map;

/** A guest button remains held until every host device holding it releases it. */
public final class PointerButtons {
    // Android MotionEvent.BUTTON_PRIMARY..BUTTON_TERTIARY (bits 0..2) map 1:1 to Linux
    // BTN_LEFT..BTN_MIDDLE (0x110..0x112), the 3 buttons crosvm advertises.
    static final int BTN_LEFT = 0x110;
    static final int BUTTON_COUNT = 3;
    static final int BUTTON_MASK = (1 << BUTTON_COUNT) - 1;

    private final Map<Integer, Integer> devices = new HashMap<>();
    private final PointerEventQueue.Output output;
    private int combined;

    public PointerButtons(PointerEventQueue.Output output) {
        this.output = output;
    }

    public void set(int deviceId, int buttons) {
        int masked = buttons & BUTTON_MASK;
        if (masked == 0) devices.remove(deviceId);
        else devices.put(deviceId, masked);
        int next = 0;
        for (int value : devices.values()) next |= value;
        int changed = combined ^ next;
        combined = next;
        for (int bit = 0; bit < BUTTON_COUNT; bit++) {
            int flag = 1 << bit;
            if ((changed & flag) != 0) output.button(BTN_LEFT + bit, (next & flag) != 0);
        }
    }

    public void reset() {
        devices.clear();
        int held = combined;
        combined = 0;
        for (int bit = 0; bit < BUTTON_COUNT; bit++) {
            if ((held & (1 << bit)) != 0) output.button(BTN_LEFT + bit, false);
        }
    }
}
