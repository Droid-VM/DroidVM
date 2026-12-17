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
 * SoCs whose VMs run on MediaTek GenieZone ({@code /dev/gzvm}), from {@code data/geniezone.json}
 * (laid out like {@code data/gunyah.json} and {@code data/kvm.json}).
 */
public final class GeniezoneSupports {
    private static final String TAG = "GeniezoneSupports";
    private static final String GENIEZONE_ASSET = "data/geniezone.json";
    private final Set<String> socs = new HashSet<>();

    @SuppressWarnings("unchecked")
    public GeniezoneSupports(Context ctx) {
        try {
            Map<String, Object> root = loadYAMLFromAssets(ctx, GENIEZONE_ASSET);
            if (root == null) return;
            var entries = (List<Map<String, Object>>) root.get("geniezone");
            if (entries == null) return;
            for (var entry : entries) {
                var list = (List<String>) entry.get("socs");
                var caps = (Map<String, Object>) entry.get("capabilities");
                if (list == null || caps == null) continue;
                var val = caps.get("geniezone");
                boolean enabled = val instanceof Boolean ? (Boolean) val
                    : val != null && (String.valueOf(val).trim().equalsIgnoreCase("true")
                        || String.valueOf(val).trim().equalsIgnoreCase("yes"));
                if (!enabled) continue;
                for (var soc : list)
                    socs.add(soc.trim().toUpperCase());
            }
        } catch (Exception e) {
            Log.e(TAG, fmt("Failed to load %s", GENIEZONE_ASSET), e);
        }
    }

    public boolean isGeniezoneSupported(String soc) {
        return soc != null && socs.contains(soc.trim().toUpperCase());
    }
}
