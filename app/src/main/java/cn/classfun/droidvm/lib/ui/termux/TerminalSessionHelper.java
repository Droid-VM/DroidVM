// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.ui.termux;

import static cn.classfun.droidvm.lib.utils.FileUtils.findExecute;
import static cn.classfun.droidvm.lib.utils.RunUtils.escapedString;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import cn.classfun.droidvm.lib.Constants;
import cn.classfun.droidvm.lib.run.ExecutionMode;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuShellService;

/**
 * Builds {@link TerminalSession} instances for both Root mode ({@code su -c})
 * and ADB/Shizuku mode (authenticated loopback bridge hosted by
 * {@link ShizukuShellService}).
 */
public final class TerminalSessionHelper {
    private static final String TAG = "TerminalSessionHelper";

    public static final class SessionHandle {
        @NonNull
        public final TerminalSession session;
        @Nullable
        public final String bridgeToken;

        public SessionHandle(@NonNull TerminalSession session, @Nullable String bridgeToken) {
            this.session = session;
            this.bridgeToken = bridgeToken;
        }

        public int resolveExitCode() {
            if (bridgeToken != null) {
                var service = ShizukuManager.ensureService();
                if (service != null) {
                    try {
                        int remote = service.getTerminalBridgeExitCode(bridgeToken);
                        if (remote >= 0) return remote;
                    } catch (Throwable ignored) {
                    }
                }
            }
            return session.getExitStatus();
        }
    }

    private TerminalSessionHelper() {
    }

    @NonNull
    public static SessionHandle createSession(
        @NonNull Context context,
        @NonNull String command,
        boolean rawTty,
        @NonNull TerminalSessionClient client
    ) {
        var cwd = context.getFilesDir().getAbsolutePath();
        var env = new String[]{
            "TERM=xterm-256color",
            "PATH=/system/bin",
            fmt("HOME=%s", cwd),
            fmt("DROIDVM_DATA_DIR=%s", Constants.getDataDir()),
        };

        if (!ExecutionMode.isAdbMode()) {
            var shell = findExecute("su", "/system/bin/su");
            var args = new String[]{"su", "-c", command};
            return new SessionHandle(new TerminalSession(shell, cwd, args, env, null, client), null);
        }

        var service = ShizukuManager.ensureService();
        if (service != null) {
            try {
                var bundle = service.openTerminalBridge(command);
                int port = bundle != null ? bundle.getInt(ShizukuShellService.KEY_BRIDGE_PORT, -1) : -1;
                var token = bundle != null ? bundle.getString(ShizukuShellService.KEY_BRIDGE_TOKEN, "") : "";
                if (port > 0 && !token.isEmpty()) {
                    var prefix = rawTty ? "stty -icanon -echo -isig 2>/dev/null; " : "";
                    var bridgeCmd = fmt(
                        "%s{ printf '%%s\\n' %s; cat; } | /system/bin/nc -4 127.0.0.1 %d",
                        prefix,
                        escapedString(token),
                        port
                    );
                    var args = new String[]{"sh", "-c", bridgeCmd};
                    return new SessionHandle(
                        new TerminalSession("/system/bin/sh", cwd, args, env, null, client),
                        token
                    );
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to open Shizuku terminal bridge", t);
            }
        }

        var fallback = new String[]{
            "sh", "-c", "printf 'Shizuku service is not connected.\\r\\n'; sleep 2; exit 1"
        };
        return new SessionHandle(new TerminalSession("/system/bin/sh", cwd, fallback, env, null, client), null);
    }
}
