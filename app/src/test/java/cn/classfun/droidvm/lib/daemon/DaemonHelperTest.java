// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.daemon;

import org.junit.Test;
import static org.junit.Assert.*;

public class DaemonHelperTest {
    @Test
    public void nativeDaemonMatchesByArgvZero() {
        assertTrue(DaemonHelper.isDaemonCmdline("droidvmd\0--data-dir\0/data/data/x\0"));
        assertTrue(DaemonHelper.isDaemonCmdline("/data/data/cn.classfun.droidvm/bin/droidvmd\0--force\0"));
    }

    @Test
    public void javaDaemonOfOlderReleasesIsRecognised() {
        // How releases before droidvmd launched their daemon; it survives an in-place update.
        assertTrue(DaemonHelper.isDaemonCmdline("/system/bin/app_process64\0/\0cn.classfun.droidvm.daemon.Daemon\0"));
        assertTrue(DaemonHelper.isDaemonCmdline("app_process32\0/\0cn.classfun.droidvm.daemon.Daemon\0"));
    }

    @Test
    public void unrelatedProcessesAreNot() {
        assertFalse(DaemonHelper.isDaemonCmdline(""));
        assertFalse(DaemonHelper.isDaemonCmdline("/system/bin/app_process64\0/\0com.example.Main\0"));
        assertFalse(DaemonHelper.isDaemonCmdline("droidvmd-helper\0"));
        // The class name alone, outside app_process, is not the Java daemon.
        assertFalse(DaemonHelper.isDaemonCmdline("/system/bin/sh\0-c\0cn.classfun.droidvm.daemon.Daemon\0"));
        // Only an exact argument counts, not a substring of a longer one.
        assertFalse(DaemonHelper.isDaemonCmdline("/system/bin/app_process64\0/\0cn.classfun.droidvm.daemon.DaemonX\0"));
    }

    @Test
    public void onlyDroidvmdIsTheNativeDaemon() {
        assertTrue(DaemonHelper.isNativeDaemonCmdline("/data/data/cn.classfun.droidvm/bin/droidvmd\0--data-dir\0"));
        assertTrue(DaemonHelper.isNativeDaemonCmdline("droidvmd"));
        // A launch never succeeds by finding the Java daemon of an older release.
        assertFalse(DaemonHelper.isNativeDaemonCmdline("/system/bin/app_process64\0/\0cn.classfun.droidvm.daemon.Daemon\0"));
        assertFalse(DaemonHelper.isNativeDaemonCmdline(""));
        assertFalse(DaemonHelper.isNativeDaemonCmdline("/data/data/cn.classfun.droidvm/bin/daemon\0droidvmd\0"));
    }

    private static final DaemonHelper.Discovery NOTHING = new DaemonHelper.Discovery(-1, "", -1, false);

    private static DaemonHelper.Discovery serving(int pid, String token) {
        return new DaemonHelper.Discovery(pid, token, 40000, true);
    }

    @Test
    public void launchIsReadyWhenANewDroidvmdPublishedItsPort() {
        assertFalse(DaemonHelper.isLaunchReady(NOTHING, NOTHING, false));
        assertTrue(DaemonHelper.isLaunchReady(NOTHING, serving(200, "new"), false));
        assertTrue(DaemonHelper.isLaunchReady(NOTHING, serving(200, "new"), true));
        // Started, but its port is not published yet.
        assertFalse(DaemonHelper.isLaunchReady(NOTHING, new DaemonHelper.Discovery(200, "new", -1, true), false));
    }

    @Test
    public void filesLeftByADeadDaemonAreNotALaunch() {
        // A SIGKILLed daemon leaves its discovery files; its pid no longer names a droidvmd.
        var dead = new DaemonHelper.Discovery(100, "old", 40000, false);
        assertFalse(DaemonHelper.isLaunchReady(dead, dead, false));
        // A new droidvmd that reuses the dead pid is new once it published its own token.
        assertFalse(DaemonHelper.isLaunchReady(dead, serving(100, "old"), true));
        assertTrue(DaemonHelper.isLaunchReady(dead, serving(100, "new"), true));
    }

    @Test
    public void aServingDaemonSatisfiesOnlyALaunchWithoutForce() {
        var running = serving(100, "token");
        // The lock makes a normal launch a no-op beside it.
        assertTrue(DaemonHelper.isLaunchReady(running, running, false));
        // With force a new daemon must replace it.
        assertFalse(DaemonHelper.isLaunchReady(running, running, true));
        assertTrue(DaemonHelper.isLaunchReady(running, serving(300, "other"), true));
        // The Java daemon of an older release holds the lock but never serves droidvmd.
        var legacy = new DaemonHelper.Discovery(100, "token", 40000, false);
        assertFalse(DaemonHelper.isLaunchReady(legacy, legacy, false));
    }
}
