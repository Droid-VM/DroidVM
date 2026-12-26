// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.daemon;

import static android.widget.Toast.LENGTH_LONG;
import static android.widget.Toast.LENGTH_SHORT;
import static java.lang.Integer.parseInt;
import static cn.classfun.droidvm.lib.Constants.DATA_DIR;
import static cn.classfun.droidvm.lib.Constants.getDataDir;
import static cn.classfun.droidvm.lib.utils.AssetUtils.extractBinaries;
import static cn.classfun.droidvm.lib.utils.AssetUtils.extractLibraries;
import static cn.classfun.droidvm.lib.utils.AssetUtils.getAssetBinaryPath;
import static cn.classfun.droidvm.lib.utils.AssetUtils.getBundledBinaryHash;
import static cn.classfun.droidvm.lib.utils.FileUtils.shellReadFile;
import static cn.classfun.droidvm.lib.utils.ProcessUtils.isPidExists;
import static cn.classfun.droidvm.lib.utils.RunUtils.escapedString;
import static cn.classfun.droidvm.lib.utils.RunUtils.run;
import static cn.classfun.droidvm.lib.utils.RunUtils.runListQuiet;
import static cn.classfun.droidvm.lib.utils.RunUtils.runQuiet;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.runOnPool;
import static cn.classfun.droidvm.lib.utils.ThreadUtils.threadSleepOrKill;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.function.Consumer;

import cn.classfun.droidvm.BuildConfig;
import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.run.ExecutionMode;
import cn.classfun.droidvm.lib.run.shizuku.ShizukuManager;
import cn.classfun.droidvm.lib.ui.UIContext;

public final class DaemonHelper {
    private static final String TAG = "DaemonHelper";
    /** Main class of the Java daemon that releases before droidvmd launched through app_process. */
    static final String LEGACY_DAEMON_CLASS = "cn.classfun.droidvm.daemon.Daemon";
    public static final String LOG_PATH = pathJoin(DATA_DIR, "cache", "daemon.log");

    @NonNull
    public static String getLogPath() {
        return pathJoin(getDataDir(), "cache", "daemon.log");
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final UIContext ctx;
    private Consumer<Boolean> onRefreshDaemonStatus = null;

    public DaemonHelper(@NonNull UIContext ctx) {
        this.ctx = ctx;
    }

    @NonNull
    public static String getPidFile() {
        return pathJoin(getDataDir(), "run", "droidvmd.pid");
    }

    @NonNull
    public static String getTokenFile() {
        return pathJoin(getDataDir(), "run", "droidvmd-token.txt");
    }

    @NonNull
    public static String getPortFile() {
        return pathJoin(getDataDir(), "run", "droidvmd-port.txt");
    }

    public static boolean hasPortFile() {
        var path = getPortFile();
        if (ExecutionMode.isAdbMode()) {
            var service = ShizukuManager.ensureService();
            if (service != null) {
                try {
                    return service.fileExists(path);
                } catch (Throwable ignored) {
                }
            }
            return parseIntOrInvalid(readQuietly(path)) > 0;
        }
        return new File(path).exists();
    }

    public static int readPort() {
        var portStr = shellReadFile(getPortFile()).trim();
        if (portStr.isEmpty())
            throw new IllegalStateException("Port file is empty");
        var port = parseInt(portStr);
        if (port <= 0 || port > 65535)
            throw new NumberFormatException("Port file has invalid port");
        return port;
    }

    @NonNull
    public String getDaemonZipPath() {
        return ctx.getContext().getApplicationContext().getPackageCodePath();
    }

    public static int readPid() {
        try {
            var pid = parseInt(shellReadFile(getPidFile()).trim());
            if (isPidExists(pid)) {
                try {
                    var cmdline = shellReadFile(fmt("/proc/%d/cmdline", pid));
                    if (isDaemonCmdline(cmdline)) return pid;
                    Log.i(TAG, fmt("cmdline mismatch: %s", cmdline.replace('\0', ' ').trim()));
                } catch (Exception e) {
                    Log.w(TAG, "Failed to read cmdline", e);
                }
                Log.w(TAG, "pid file maybe stale");
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    /**
     * Whether a NUL-separated /proc/PID/cmdline is a DroidVM daemon: the native droidvmd (see
     * {@link #isNativeDaemonCmdline}); or the Java daemon of releases before droidvmd
     * (app_process running cn.classfun.droidvm.daemon.Daemon), which keeps running as root across
     * an in-place update and must be recognised so that it can be replaced.
     */
    static boolean isDaemonCmdline(@NonNull String cmdline) {
        if (isNativeDaemonCmdline(cmdline)) return true;
        var args = cmdline.split("\0");
        if (args.length == 0) return false;
        var argv0 = args[0].trim();
        var name = argv0.substring(argv0.lastIndexOf('/') + 1);
        if (!name.startsWith("app_process")) return false;
        for (int i = 1; i < args.length; i++)
            if (args[i].equals(LEGACY_DAEMON_CLASS)) return true;
        return false;
    }

    /**
     * Whether a NUL-separated /proc/PID/cmdline is the native droidvmd, matched by argv[0] and
     * not comm because some ROMs rename the main thread (e.g. "Binder:droidvmd") once it joins
     * the Binder thread pool.
     */
    static boolean isNativeDaemonCmdline(@NonNull String cmdline) {
        var end = cmdline.indexOf('\0');
        var argv0 = (end < 0 ? cmdline : cmdline.substring(0, end)).trim();
        return argv0.equals("droidvmd") || argv0.endsWith("/droidvmd");
    }

    /**
     * A daemon that answers is running, also when its process is not visible: Android hides the
     * processes of root from an app that has no root, for example after root access was taken away.
     */
    public static boolean isDaemonRunning() {
        return DaemonConnection.getInstance().isReady() || readPid() != -1;
    }

    /**
     * Whether the running daemon executes another binary than the droidvmd this APK bundles.
     * Its daemon_hash only hashes the APK passed with --apk, so an older bin/droidvmd launched
     * by this app reports this APK's hash. /proc/PID/exe still reads the running image after
     * bin/droidvmd was replaced on disk. False when either hash cannot be computed.
     */
    public static boolean isRunningDaemonBinaryStale(@NonNull Context context) {
        var pid = readPid();
        if (pid <= 0) return false;
        String bundled;
        try {
            bundled = getBundledBinaryHash(context, "droidvmd");
        } catch (Exception e) {
            Log.w(TAG, "Cannot hash the bundled droidvmd", e);
            return false;
        }
        var result = runListQuiet("sha256sum", fmt("/proc/%d/exe", pid));
        var output = result.getOutString();
        if (!result.isSuccess() || output.length() < 64) {
            Log.w(TAG, fmt("Cannot hash the executable of daemon %d", pid));
            return false;
        }
        var running = output.substring(0, 64);
        if (running.equalsIgnoreCase(bundled)) return false;
        Log.w(TAG, fmt("Daemon binary mismatch: running=%s bundled=%s", running, bundled));
        return true;
    }

    @Nullable
    public static String readToken() {
        try {
            var token = shellReadFile(getTokenFile()).trim();
            if (token.length() == 32) return token;
            Log.w(TAG, "Token file has invalid length");
            return null;
        } catch (Exception e) {
            Log.w(TAG, "Failed to read token file", e);
            return null;
        }
    }

    public boolean startDaemon() {
        return startDaemon(false);
    }

    /**
     * Launches droidvmd; it creates run/ itself and the launcher daemonizes it. The daemon takes
     * a single-instance lock, so a normal launch is a no-op when one is already running. With
     * {@code force}, the new daemon terminates the running one and takes over.
     * The daemon always owns VM, network and disk configuration; the app has no other writer.
     *
     * <p>True only once a droidvmd serves: the launcher exits as soon as it has forked, so its
     * status says nothing about droidvmd, which can still exit before it publishes its port
     * (another daemon holds the lock, recovery is incomplete). On failure the records the launch
     * added to daemon.log are logged.
     */
    public boolean startDaemon(boolean force) {
        // Screens and receivers launch it independently: a second launch waits for the first
        // and finds its daemon, instead of logging one that gave up on the instance lock.
        synchronized (LAUNCH_LOCK) {
            return launch(force);
        }
    }

    private static final Object LAUNCH_LOCK = new Object();

    private boolean launch(boolean force) {
        // Clearing app data or reinstalling leaves the old daemon running on a deleted run
        // directory, invisible to the new lock: stop it and kill the helpers and VMs it leaves.
        run(KILL_STALE).printLog("droidvmd-stale");
        // Launch the droidvmd this APK bundles: SplashActivity is not the only way into the app,
        // and an older bin/droidvmd reports the hash of the APK passed with --apk as its own.
        var appCtx = ctx.getContext().getApplicationContext();
        extractBinaries(appCtx);
        extractLibraries(appCtx);
        var before = Discovery.read();
        if (!force && before.serving()) {
            Log.d(TAG, "droidvmd already running");
            DaemonConnection.getInstance().connect();
            return true;
        }
        var logMark = readLogFileSize();
        // The app's shell pipes disappear when zygote stops. The detached daemon
        // writes persistent logs to daemon.log and must not retain those pipes.
        var cmd = fmt(
            "%s %s --data-dir %s --apk %s%s --configuration-owner </dev/null >/dev/null 2>&1",
            escapedString(getAssetBinaryPath("daemon")),
            escapedString(getAssetBinaryPath("droidvmd")),
            escapedString(getDataDir()),
            escapedString(getDaemonZipPath()),
            force ? " --force" : ""
        );
        Log.i(TAG, fmt("Starting daemon: %s", cmd));
        var result = run(cmd);
        if (!result.isSuccess()) {
            Log.e(TAG, "Failed to start daemon");
            result.printLog("droidvmd");
            return false;
        }
        var ready = waitForLaunch(before, force);
        if (!ready) printDaemonLog(logMark);
        // Either way: a daemon that is only slow to start is picked up once it publishes.
        DaemonConnection.getInstance().connect();
        return ready;
    }

    /** A launch fails when no droidvmd process was ever seen within this time. */
    private static final long LAUNCH_READY_MS = 10000;
    /** Upper bound while a droidvmd is still starting: recovery, APK hash, disk-operation replay. */
    private static final long LAUNCH_STARTING_MS = 60000;
    private static final long LAUNCH_POLL_MS = 200;
    private static final int LOG_TAIL_LINES = 40;
    private static final String ANY_NATIVE_DAEMON = "pidof droidvmd >/dev/null";

    /** The discovery files in run/ at one moment, and whether their pid is a live droidvmd. */
    static final class Discovery {
        final int pid;
        @NonNull
        final String token;
        final int port;
        final boolean nativeDaemon;

        Discovery(int pid, @NonNull String token, int port, boolean nativeDaemon) {
            this.pid = pid;
            this.token = token;
            this.port = port;
            this.nativeDaemon = nativeDaemon;
        }

        /** The pid file names a live droidvmd and a port was published. */
        boolean serving() {
            return nativeDaemon && port > 0 && port <= 65535;
        }

        @NonNull
        static Discovery read() {
            var pid = parseIntOrInvalid(readQuietly(getPidFile()));
            var token = readQuietly(getTokenFile());
            var port = parseIntOrInvalid(readQuietly(getPortFile()));
            var nativeDaemon = pid > 0 && isNativeDaemonCmdline(readQuietly(fmt("/proc/%d/cmdline", pid)));
            return new Discovery(pid, token, port, nativeDaemon);
        }
    }

    /**
     * Whether a launch has a droidvmd serving, given the discovery files from before it: they
     * name a live droidvmd with a port, published by a new daemon (each daemon publishes a
     * random token, so a pid reused from the previous daemon still counts as new) or, for a
     * launch without force, by the droidvmd that was already serving and stays in place.
     */
    static boolean isLaunchReady(@NonNull Discovery before, @NonNull Discovery now, boolean force) {
        if (!now.serving()) return false;
        if (!now.token.isEmpty() && !now.token.equals(before.token)) return true;
        return !force && before.serving() && now.pid == before.pid;
    }

    /**
     * Polls until the launched droidvmd publishes its discovery files. Fails at once when the
     * droidvmd seen starting is gone, after LAUNCH_READY_MS when none was ever seen (it exited
     * too fast to be seen, e.g. on the instance lock) and after LAUNCH_STARTING_MS otherwise.
     */
    private static boolean waitForLaunch(@NonNull Discovery before, boolean force) {
        var start = SystemClock.elapsedRealtime();
        var seen = false;
        while (!Thread.currentThread().isInterrupted()) {
            if (isLaunchReady(before, Discovery.read(), force)) return true;
            var alive = runQuiet(ANY_NATIVE_DAEMON).isSuccess();
            var elapsed = SystemClock.elapsedRealtime() - start;
            if (alive) {
                seen = true;
            } else if (seen) {
                Log.e(TAG, "droidvmd exited before it published its port");
                return false;
            }
            if (elapsed >= (alive ? LAUNCH_STARTING_MS : LAUNCH_READY_MS)) {
                Log.e(TAG, fmt("droidvmd did not publish its port within %d ms", elapsed));
                return false;
            }
            threadSleepOrKill(LAUNCH_POLL_MS);
        }
        return false;
    }

    /**
     * Logs the daemon.log records written since {@code mark} (its size before the launch),
     * which include why droidvmd refused to start. A log that shrank was truncated at its size
     * limit; its tail is logged instead.
     */
    private static long readLogFileSize() {
        var path = getLogPath();
        if (!cn.classfun.droidvm.lib.run.ExecutionMode.isAdbMode()) {
            return new File(path).length();
        }
        var res = runQuiet(fmt("stat -c %%s %s 2>/dev/null", escapedString(path)));
        if (!res.isSuccess()) return 0L;
        try {
            return Long.parseLong(res.getOutString().trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static void printDaemonLog(long mark) {
        var logPath = getLogPath();
        var size = readLogFileSize();
        var from = size >= mark ? mark : 0;
        var result = runQuiet(fmt("tail -c +%d %s | tail -n %d",
            from + 1, escapedString(logPath), LOG_TAIL_LINES));
        var any = false;
        for (var line : result.getOut()) {
            if (line.trim().isEmpty()) continue;
            Log.e("droidvmd-log", line);
            any = true;
        }
        if (!any) Log.e(TAG, fmt("%s has no record of this launch", logPath));
    }

    /** A file's trimmed content through the root shell, or "" when it cannot be read. */
    @NonNull
    private static String readQuietly(@NonNull String path) {
        var result = runListQuiet("cat", path);
        return result.isSuccess() ? result.getOutString().trim() : "";
    }

    private static int parseIntOrInvalid(@NonNull String value) {
        try {
            return parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Stops every daemon, not only the one in the pid file: a reinstall leaves the previous
     * daemon running on a deleted data directory, and an update from a release before droidvmd
     * leaves its Java daemon running (see {@link #isDaemonCmdline}). Each gets SIGINT to tear its
     * networks and VMs down, SIGKILL after the grace period. Only network helpers and VMMs that
     * lost their daemon (re-parented to init) are killed; a running daemon's are never touched.
     */
    public boolean stopDaemon() {
        Log.i(TAG, "Stopping all daemons");
        var result = run(STOP_ALL);
        result.printLog("droidvmd-stop");
        return result.isSuccess();
    }

    /**
     * Sets $pids to every droidvmd and every pre-droidvmd Java daemon (app_process + LEGACY_DAEMON_CLASS).
     * One grep over all cmdlines picks the candidates: forking tr for each of the ~1000 /proc
     * entries took about 7 s per stop or start. Neither the regex nor the case pattern matches
     * the text of this script ("[.]", and "[n]" outside the quotes), so the shell running it
     * never qualifies.
     */
    private static final String FIND_DAEMONS =
        "pids=\"$(pidof droidvmd)\"; "
        + "for c in $(grep -l 'cn[.]classfun[.]droidvm[.]daemon[.]Daemon' /proc/[0-9]*/cmdline 2>/dev/null); do "
        + "d=${c%/cmdline}; [ \"${d#/proc/}\" = \"$$\" ] && continue; "
        + "case \"$(tr '\\0' ' ' < $c 2>/dev/null)\" in "
        + "*app_process*' cn.classfun.droidvm.daemon.Daemo'[n]' '*) pids=\"$pids ${d#/proc/}\";; esac; done; "
        + "alive() { for p in $pids; do [ -d /proc/$p ] && return 0; done; return 1; }; ";

    /** Kills network helpers from the app's bin/ whose daemon is gone (parent is init). */
    private static final String KILL_ORPHAN_HELPERS =
        "for p in $(pidof pbridge netbox bridgedhcp gvswitch); do "
        + "[ \"$(awk '/^PPid/{print $2}' /proc/$p/status 2>/dev/null)\" = 1 ] || continue; "
        + "case \"$(readlink /proc/$p/exe 2>/dev/null)\" in *cn.classfun.droidvm*/bin/*|*/droidvm/bin/*) echo \"orphan $p\"; kill -KILL $p;; esac; done; ";

    /** SIGINT every daemon found, wait up to 30 s, then SIGKILL the survivors by pid. */
    private static final String SIGNAL_DAEMONS =
        "[ -n \"$pids\" ] && kill -INT $pids; i=0; "
        + "while [ $i -lt 300 ] && alive; do sleep 0.1; i=$((i+1)); done; "
        + "for p in $pids; do [ -d /proc/$p ] && { echo \"killing $p\"; kill -KILL $p; }; done; "
        + "alive && sleep 0.5; ";

    /** Narrows $pids to the daemons holding the lock of a deleted run directory (reinstall, cleared data). */
    private static final String SELECT_DELETED_LOCK_HOLDERS =
        "stale=; for p in $pids; do "
        + "case \"$(ls -l /proc/$p/fd 2>/dev/null)\" in *'run/droidvmd.lock (deleted)'*) echo \"stale $p\"; stale=\"$stale $p\";; esac; done; "
        + "pids=\"$stale\"; ";

    /** Sets $app to this build's package name, so that only its own binaries match. */
    private static final String SET_APP = fmt("app=%s; ", escapedString(BuildConfig.APPLICATION_ID));

    /**
     * SIGTERM, then SIGKILL after 5 s, the VMMs run from the app's own bin/ or usr/bin/ whose
     * daemon is gone (parent is init). A live daemon's VMMs are its children and never match.
     */
    private static final String KILL_ORPHAN_VMMS =
        "vmms=; for p in $(pidof crosvm qemu-system-aarch64); do "
        + "[ \"$(awk '/^PPid/{print $2}' /proc/$p/status 2>/dev/null)\" = 1 ] || continue; "
        + "case \"$(readlink /proc/$p/exe 2>/dev/null)\" in */\"$app\"/bin/*|*/\"$app\"/usr/bin/*|*/droidvm/bin/*|*/droidvm/usr/bin/*) "
        + "echo \"orphan VMM $p\"; vmms=\"$vmms $p\";; esac; done; "
        + "running() { for p in \"$@\"; do [ -d /proc/$p ] && return 0; done; return 1; }; "
        + "if [ -n \"$vmms\" ]; then kill -TERM $vmms; i=0; "
        + "while [ $i -lt 50 ] && running $vmms; do sleep 0.1; i=$((i+1)); done; "
        + "for p in $vmms; do [ -d /proc/$p ] && { echo \"killing VMM $p\"; kill -KILL $p; }; done; fi; ";

    private static final String NONE_ALIVE = "! alive";
    private static final String ALWAYS_SUCCEED = "true";

    /**
     * A daemon that ignored SIGINT for the whole grace period was SIGKILLed with its VMs still
     * running; nothing can supervise or adopt them now, and a new daemon starting the same VM on
     * top of one would put two writers on its disks, so they go with the helpers. A daemon that
     * stopped normally tore its VMs down itself and leaves no orphan to match.
     */
    private static final String STOP_ALL = FIND_DAEMONS + SIGNAL_DAEMONS + KILL_ORPHAN_HELPERS
        + SET_APP + KILL_ORPHAN_VMMS + NONE_ALIVE;

    /**
     * A stale daemon gets SIGINT first: no new daemon exists yet, so it can still stop its VMs
     * and delete its links, whose journals went with the deleted run directory; no later daemon
     * can recover them. SIGKILL follows after the grace period, then the helpers and VMMs it
     * left behind are killed. Declared after SET_APP, which is not a compile-time constant.
     */
    private static final String KILL_STALE = FIND_DAEMONS + SELECT_DELETED_LOCK_HOLDERS + SIGNAL_DAEMONS
        + KILL_ORPHAN_HELPERS + SET_APP + KILL_ORPHAN_VMMS + ALWAYS_SUCCEED;

    /**
     * Networks running before a restart are started again, not only auto-up ones. Fails without
     * launching when a daemon survived the stop: the new one could not take the lock.
     */
    public boolean restartDaemon() {
        Log.i(TAG, "Restarting daemon");
        var running = runningNetworks();
        if (!stopDaemon()) {
            Log.e(TAG, "A daemon is still running after the stop; not starting another");
            return false;
        }
        if (!startDaemon()) return false;
        restartNetworks(running);
        return true;
    }

    @NonNull
    private static java.util.List<String> runningNetworks() {
        var ids = new java.util.ArrayList<String>();
        try {
            var rows = DaemonConnection.getInstance().request(
                new org.json.JSONObject().put("command", "network_list")).optJSONArray("data");
            for (int i = 0; rows != null && i < rows.length(); i++) {
                var row = rows.getJSONObject(i);
                if (row.optBoolean("desired_running", false) || "running".equals(row.optString("state")))
                    ids.add(row.getString("id"));
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read running networks before restart", e);
        }
        return ids;
    }

    private static void restartNetworks(@NonNull java.util.List<String> ids) {
        if (ids.isEmpty()) return;
        var connection = DaemonConnection.getInstance();
        for (int attempt = 0; attempt < 50; attempt++) {
            try {
                var rows = connection.request(new org.json.JSONObject().put("command", "network_list")).optJSONArray("data");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    var row = rows.getJSONObject(i);
                    if (!ids.contains(row.getString("id")) || row.optBoolean("desired_running", false)) continue;
                    var response = connection.request(new org.json.JSONObject()
                        .put("command", "network_start").put("network_id", row.getString("id")));
                    if (!response.optBoolean("success", false))
                        Log.w(TAG, fmt("Network %s did not restart: %s", row.optString("name"), response.optString("message")));
                }
                return;
            } catch (Exception e) {
                threadSleepOrKill(200); // Connection is still being established.
            }
        }
        Log.w(TAG, "Daemon unreachable; networks were not restarted");
    }


    public void asyncStartDaemon() {
        runOnPool(() -> {
            boolean ok = startDaemon();
            mainHandler.post(() -> {
                if (!ctx.isAlive()) return;
                var ctx = this.ctx.getContext();
                if (!ok) Toast.makeText(ctx, R.string.vm_daemon_error, LENGTH_LONG).show();
                asyncRefreshDaemonStatus();
            });
        });
    }

    public void asyncStopDaemon() {
        runOnPool(() -> {
            boolean ok = stopDaemon();
            mainHandler.post(() -> {
                if (!ctx.isAlive()) return;
                var ctx = this.ctx.getContext();
                if (ok) {
                    Toast.makeText(ctx,
                        R.string.settings_daemon_stopped,
                        LENGTH_SHORT
                    ).show();
                } else {
                    Toast.makeText(ctx,
                        R.string.vm_daemon_error,
                        LENGTH_LONG
                    ).show();
                }
                asyncRefreshDaemonStatus();
            });
        });
    }

    public void asyncRestartDaemon() {
        runOnPool(() -> {
            boolean ok = restartDaemon();
            mainHandler.post(() -> {
                if (!ctx.isAlive()) return;
                var ctx = this.ctx.getContext();
                if (ok) {
                    Toast.makeText(ctx, R.string.settings_daemon_running, LENGTH_SHORT).show();
                } else {
                    Toast.makeText(ctx, R.string.vm_daemon_error, LENGTH_LONG).show();
                }
                asyncRefreshDaemonStatus();
            });
        });
    }


    public void asyncRefreshDaemonStatus() {
        if (onRefreshDaemonStatus == null) return;
        runOnPool(() -> {
            boolean running;
            try {
                running = DaemonHelper.isDaemonRunning();
            } catch (Exception e) {
                running = false;
            }
            boolean finalRunning = running;
            mainHandler.post(() -> {
                if (!ctx.isAlive()) return;
                if (onRefreshDaemonStatus != null)
                    onRefreshDaemonStatus.accept(finalRunning);
            });
        });
    }

    public void setOnRefreshDaemonStatus(Consumer<Boolean> onRefreshDaemonStatus) {
        this.onRefreshDaemonStatus = onRefreshDaemonStatus;
    }
}
