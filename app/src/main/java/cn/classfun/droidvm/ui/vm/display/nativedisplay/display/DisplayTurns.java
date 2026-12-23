// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.display.nativedisplay.display;

final class DisplayTurns {
    private DisplayTurns() {}

    static int combined(int guest, int manual) {
        return (guest + manual) & 3;
    }

    static boolean sideways(int turns) {
        return (turns & 1) != 0;
    }

    static float[] toShown(float x, float y, int shownWidth, int shownHeight, int turns) {
        switch (turns & 3) {
            case 1: return new float[]{shownWidth - y, x};
            case 2: return new float[]{shownWidth - x, shownHeight - y};
            case 3: return new float[]{y, shownHeight - x};
            default: return new float[]{x, y};
        }
    }
}
