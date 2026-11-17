// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.edit;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.TreeMap;

import cn.classfun.droidvm.lib.store.vm.VMConfig;

/**
 * Decides whether the VM editor may move its configuration session to a newer revision after a
 * disk operation it started itself. Those operations commit VM and disk changes of their own, and
 * the editor's rows already follow their results; anything else that changed the edited VM came
 * from elsewhere and must keep forcing a reload.
 */
final class VMEditSessionRebase {
    private VMEditSessionRebase() {
    }

    /**
     * True when the VM with this id differs between the two configuration documents only in its
     * disks. A VM not saved yet (null id) has nothing in either document to protect.
     */
    static boolean onlyDisksChanged(@NonNull JSONObject before, @NonNull JSONObject after,
                                    @Nullable String vmId) throws JSONException {
        if (vmId == null) return true;
        var a = findVm(before, vmId);
        var b = findVm(after, vmId);
        if (a == null || b == null) return false;
        // Both through VMConfig, so a writer that re-serialised the row with defaults or migrations
        // applied does not look like a foreign edit.
        var x = new VMConfig(a).toJson();
        var y = new VMConfig(b).toJson();
        x.remove("disks");
        y.remove("disks");
        return canonical(x).equals(canonical(y));
    }

    @Nullable
    private static JSONObject findVm(@NonNull JSONObject document, @NonNull String id) throws JSONException {
        var rows = document.optJSONArray("vms");
        if (rows == null) return null;
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row != null && id.equalsIgnoreCase(row.optString("id"))) return new JSONObject(row.toString());
        }
        return null;
    }

    /** Key order and number spelling (1 vs 1.0) are not differences. */
    private static Object canonical(Object value) throws JSONException {
        if (value instanceof JSONObject) {
            var obj = (JSONObject) value;
            var map = new TreeMap<String, Object>();
            for (var keys = obj.keys(); keys.hasNext(); ) {
                var key = keys.next();
                map.put(key, canonical(obj.get(key)));
            }
            return map;
        }
        if (value instanceof JSONArray) {
            var array = (JSONArray) value;
            var list = new ArrayList<Object>(array.length());
            for (int i = 0; i < array.length(); i++) list.add(canonical(array.get(i)));
            return list;
        }
        if (value instanceof Number) return new BigDecimal(value.toString()).stripTrailingZeros();
        return value;
    }
}
