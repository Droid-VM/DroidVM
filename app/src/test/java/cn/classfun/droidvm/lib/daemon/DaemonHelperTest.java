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
}
