// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm;

import android.content.Context;

import androidx.annotation.NonNull;

import java.util.List;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.vm.VmHostAccess;

/** Host access findings as dialog text, one bullet per option. */
public final class HostAccessText {
    /** Enough to see what kind of access it is; the rest is summarised as a count. */
    private static final int SHOWN = 12;

    private HostAccessText() {
    }

    @NonNull
    public static String describe(@NonNull Context context, @NonNull List<VmHostAccess.Finding> findings) {
        var out = new StringBuilder();
        for (int i = 0; i < findings.size() && i < SHOWN; i++) {
            var finding = findings.get(i);
            out.append("\n- ").append(context.getString(kind(finding.kind))).append(": ")
                .append(finding.option);
            if (!finding.value.isEmpty()) out.append(" = ").append(finding.value);
            if (finding.rootAccess) out.append(" (").append(context.getString(R.string.host_access_root)).append(')');
        }
        if (findings.size() > SHOWN)
            out.append("\n- ").append(context.getString(R.string.host_access_more, findings.size() - SHOWN));
        return out.toString();
    }

    private static int kind(@NonNull String kind) {
        switch (kind) {
            case VmHostAccess.SHARED_DIR:
                return R.string.host_access_shared_dir;
            case VmHostAccess.ENVIRONMENT_VARIABLE:
                return R.string.host_access_environment;
            case VmHostAccess.EXTRA_OPTION:
                return R.string.host_access_extra_option;
            case VmHostAccess.SERIAL_PORT:
                return R.string.host_access_serial_port;
            default:
                return R.string.host_access_boot_file;
        }
    }
}
