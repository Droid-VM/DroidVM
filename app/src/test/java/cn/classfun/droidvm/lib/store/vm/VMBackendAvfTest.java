// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class VMBackendAvfTest {
    @Test
    public void avfBackendEnumAndHypervisorSupport() {
        assertEquals(VMBackend.AVF, VMBackend.valueOf("AVF"));
        assertTrue(VMHypervisor.isBackendSupported(VMBackend.AVF, VMHypervisor.KVM));
        assertTrue(VMHypervisor.isBackendSupported(VMBackend.AVF, VMHypervisor.AUTO));
    }
}
