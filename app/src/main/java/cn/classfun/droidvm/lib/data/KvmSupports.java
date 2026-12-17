// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.data;

import static cn.classfun.droidvm.lib.utils.AssetUtils.loadYAMLFromAssets;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import cn.classfun.droidvm.lib.store.vm.VMHypervisor;

/**
 * KVM support resolution backed by {@code data/kvm.json}.
 *
 * <p>Unlike vendor-specific hypervisors (Gunyah, GenieZone), KVM ({@code /dev/kvm}) is a generic
 * interface: any SoC with a working {@code /dev/kvm} node is treated as supported by default.
 * {@code data/kvm.json} records only per-SoC exceptions and extra capability flags:
 * <ul>
 *   <li>{@code capabilities.kvm = true} -- explicitly allow the SoC even before {@code /dev/kvm}
 *       exists (e.g. XRING O1, where {@code Xhee2KVM.ko} creates {@code /dev/kvm} later in setup).</li>
 *   <li>{@code capabilities.kvm = false} -- explicitly mark a broken/unsupported SoC even if
 *       {@code /dev/kvm} is present.</li>
 *   <li>Additional keys under {@code capabilities} or {@code flags} -- per-SoC KVM quirks.</li>
 * </ul>
 */
public final class KvmSupports {
    private static final String TAG = "KvmSupports";
    private static final String KVM_ASSET = "data/kvm.json";
    private final Map<String, Boolean> kvmOverrides = new HashMap<>();
    private final Map<String, Map<String, Object>> socFlags = new HashMap<>();

    public KvmSupports(Context ctx) {
        try {
            load(loadYAMLFromAssets(ctx, KVM_ASSET));
        } catch (Exception e) {
            Log.e(TAG, fmt("Failed to load %s", KVM_ASSET), e);
        }
    }

    KvmSupports(@Nullable Map<String, Object> root) {
        load(root);
    }

    @SuppressWarnings("unchecked")
    private void load(@Nullable Map<String, Object> root) {
        if (root == null) return;
        var entries = (List<Map<String, Object>>) root.get("kvm");
        if (entries == null) return;
        for (var entry : entries) {
            var list = (List<String>) entry.get("socs");
            if (list == null) continue;
            var caps = (Map<String, Object>) entry.get("capabilities");
            var flags = (Map<String, Object>) entry.get("flags");
            Boolean kvmOverride = caps != null ? parseNullableBoolean(caps.get("kvm")) : null;
            var mergedFlags = new HashMap<String, Object>();
            if (caps != null) mergedFlags.putAll(caps);
            if (flags != null) mergedFlags.putAll(flags);
            var immutableFlags = Collections.unmodifiableMap(mergedFlags);
            for (var soc : list) {
                if (soc == null) continue;
                var key = normalize(soc);
                if (key.isEmpty()) continue;
                if (kvmOverride != null) kvmOverrides.put(key, kvmOverride);
                if (!immutableFlags.isEmpty()) socFlags.put(key, immutableFlags);
            }
        }
    }

    @Nullable
    private static Boolean parseNullableBoolean(@Nullable Object val) {
        if (val == null) return null;
        if (val instanceof Boolean) return (Boolean) val;
        var text = String.valueOf(val).trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("yes")) return Boolean.TRUE;
        if (text.equalsIgnoreCase("false") || text.equalsIgnoreCase("no")) return Boolean.FALSE;
        return null;
    }

    @NonNull
    private static String normalize(@NonNull String soc) {
        return soc.trim().toUpperCase(Locale.ROOT);
    }

    @Nullable
    public Boolean getKvmOverride(@Nullable String soc) {
        if (soc == null) return null;
        return kvmOverrides.get(normalize(soc));
    }

    @NonNull
    public Map<String, Object> getFlags(@Nullable String soc) {
        if (soc == null) return Collections.emptyMap();
        var flags = socFlags.get(normalize(soc));
        return flags != null ? flags : Collections.emptyMap();
    }

    public boolean hasFlag(@Nullable String soc, @NonNull String flag) {
        return Boolean.TRUE.equals(parseNullableBoolean(getFlags(soc).get(flag)));
    }

    public boolean isKvmSupported(@Nullable String soc, boolean kvmDevicePresent) {
        Boolean override = getKvmOverride(soc);
        if (override != null) return override;
        return kvmDevicePresent;
    }

    public boolean isKvmSupported(@Nullable String soc) {
        return isKvmSupported(soc, VMHypervisor.KVM.isSupported());
    }
}
