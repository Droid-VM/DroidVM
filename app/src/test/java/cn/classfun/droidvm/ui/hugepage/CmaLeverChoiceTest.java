// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.hugepage;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CmaLeverChoiceTest {
    @Test
    public void kernel61PrefersTheFlagAndFallsBackToTheHook() {
        assertEquals(HugePageModel.LEVER_FLAG, HugePageModel.chooseCmaLever(true, true, true));
        assertEquals(HugePageModel.LEVER_FLAG, HugePageModel.chooseCmaLever(true, true, false));
        assertEquals(HugePageModel.LEVER_HOOK, HugePageModel.chooseCmaLever(true, false, true));
    }

    @Test
    public void laterKernelsPreferTheHookAndFallBackToTheFlag() {
        assertEquals(HugePageModel.LEVER_HOOK, HugePageModel.chooseCmaLever(false, true, true));
        assertEquals(HugePageModel.LEVER_HOOK, HugePageModel.chooseCmaLever(false, false, true));
        assertEquals(HugePageModel.LEVER_FLAG, HugePageModel.chooseCmaLever(false, true, false));
    }

    @Test
    public void withNeitherKnobThePreferredLeverIsLeftForTheDaemonToRefuse() {
        assertEquals(HugePageModel.LEVER_FLAG, HugePageModel.chooseCmaLever(true, false, false));
        assertEquals(HugePageModel.LEVER_HOOK, HugePageModel.chooseCmaLever(false, false, false));
    }
}
