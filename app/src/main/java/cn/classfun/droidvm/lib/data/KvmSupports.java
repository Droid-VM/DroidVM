// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.data;

import static cn.classfun.droidvm.lib.utils.AssetUtils.loadYAMLFromAssets;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.util.Log;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SoCs whose VMs run on KVM rather than Gunyah, from {@code data/kvm.json} (laid out like
 * {@code data/gunyah.json}). The SoC step accepts a SoC listed in either table. On the XRING O1
 * the hypervisor is Xiaomi's XHEE and {@code /dev/kvm} comes from the Xhee2KVM kernel module.
 */
public final class KvmSupports {
    private static final String TAG = "KvmSupports";
    private static final String KVM_ASSET = "data/kvm.json";
    private final Set<String> socs = new HashSet<>();

    @SuppressWarnings("unchecked")
    public KvmSupports(Context ctx) {
        try {
            Map<String, Object> root = loadYAMLFromAssets(ctx, KVM_ASSET);
            if (root == null) return;
            var entries = (List<Map<String, Object>>) root.get("kvm");
            if (entries == null) return;
            for (var entry : entries) {
                var list = (List<String>) entry.get("socs");
                var caps = (Map<String, Object>) entry.get("capabilities");
                if (list == null || caps == null) continue;
                var val = caps.get("kvm");
                boolean enabled = val instanceof Boolean ? (Boolean) val
                    : val != null && (String.valueOf(val).trim().equalsIgnoreCase("true")
                        || String.valueOf(val).trim().equalsIgnoreCase("yes"));
                if (!enabled) continue;
                for (var soc : list)
                    socs.add(soc.trim().toUpperCase());
            }
        } catch (Exception e) {
            Log.e(TAG, fmt("Failed to load %s", KVM_ASSET), e);
        }
    }

    public boolean isKvmSupported(String soc) {
        return soc != null && socs.contains(soc.trim().toUpperCase());
    }
}
