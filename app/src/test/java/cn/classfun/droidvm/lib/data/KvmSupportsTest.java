// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Map;

public final class KvmSupportsTest {
    private static KvmSupports sampleTable() {
        return new KvmSupports(Map.of(
            "kvm", List.of(
                Map.of(
                    "name", "Xiaomi XRING O1",
                    "socs", List.of("O1"),
                    "capabilities", Map.of("kvm", true, "requires_module", true)
                ),
                Map.of(
                    "name", "Blocked KVM SoC",
                    "socs", List.of("BROKEN_SOC"),
                    "capabilities", Map.of("kvm", false),
                    "flags", Map.of("broken_stage2", true)
                )
            )
        ));
    }

    @Test
    public void genericKvmSupportedWhenDevicePresent() {
        var supports = sampleTable();
        assertNull(supports.getKvmOverride("Tensor"));
        assertTrue(supports.isKvmSupported("Tensor", true));
        assertFalse(supports.isKvmSupported("Tensor", false));
    }

    @Test
    public void explicitTrueOverrideAllowsSocBeforeModuleCreatesDevice() {
        var supports = sampleTable();
        assertEquals(Boolean.TRUE, supports.getKvmOverride("o1"));
        assertTrue(supports.isKvmSupported("o1", false));
        assertTrue(supports.hasFlag("O1", "requires_module"));
    }

    @Test
    public void explicitFalseOverrideBlocksSocEvenWhenDevicePresent() {
        var supports = sampleTable();
        assertEquals(Boolean.FALSE, supports.getKvmOverride("broken_soc"));
        assertFalse(supports.isKvmSupported("BROKEN_SOC", true));
        assertTrue(supports.hasFlag("broken_soc", "broken_stage2"));
    }

    @Test
    public void nullOrEmptyTableFallsBackToDevicePresence() {
        var supports = new KvmSupports((Map<String, Object>) null);
        assertTrue(supports.isKvmSupported("GS101", true));
        assertFalse(supports.isKvmSupported("GS101", false));
        assertTrue(supports.isKvmSupported(null, true));
        assertFalse(supports.isKvmSupported(null, false));
    }
}
