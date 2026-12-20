// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import cn.classfun.droidvm.lib.Constants;

public final class ExecutionModeTest {
    @After
    public void tearDown() {
        ExecutionMode.setCurrentForTest(ExecutionMode.ROOT);
    }

    @Test
    public void fromKeyDefaultsToRoot() {
        assertEquals(ExecutionMode.ROOT, ExecutionMode.fromKey(null));
        assertEquals(ExecutionMode.ROOT, ExecutionMode.fromKey(""));
        assertEquals(ExecutionMode.ROOT, ExecutionMode.fromKey("unknown"));
        assertEquals(ExecutionMode.ROOT, ExecutionMode.fromKey("root"));
        assertEquals(ExecutionMode.ADB, ExecutionMode.fromKey("adb"));
        assertEquals(ExecutionMode.ADB, ExecutionMode.fromKey("ADB"));
    }

    @Test
    public void dataDirFollowsActiveMode() {
        ExecutionMode.setCurrentForTest(ExecutionMode.ROOT);
        assertFalse(ExecutionMode.isAdbMode());
        assertEquals(Constants.DATA_DIR, Constants.getDataDir());
        assertTrue(Constants.getBuiltinKernelPath().startsWith(Constants.DATA_DIR));

        ExecutionMode.setCurrentForTest(ExecutionMode.ADB);
        assertTrue(ExecutionMode.isAdbMode());
        assertEquals(Constants.ADB_DATA_DIR, Constants.getDataDir());
        assertEquals("/data/local/tmp/droidvm/usr/share/droidvm/vmlinuz", Constants.getBuiltinKernelPath());
        assertEquals("/data/local/tmp/droidvm/files", ExecutionMode.filesDirFor(ExecutionMode.ADB));
    }

    @Test
    public void migratableConfigFilterAcceptsOnlyConfigJson() {
        assertTrue(ModeMigrationHelper.isMigratableConfigFile("vms.json"));
        assertTrue(ModeMigrationHelper.isMigratableConfigFile("networks.json"));
        assertTrue(ModeMigrationHelper.isMigratableConfigFile("disks.json"));
        assertTrue(ModeMigrationHelper.isMigratableConfigFile("host_preferences.json"));

        assertFalse(ModeMigrationHelper.isMigratableConfigFile(""));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile(".hidden.json"));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile("sub/vms.json"));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile("networks.config-owner"));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile("vms.json.bak"));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile("vms.bak.json"));
        assertFalse(ModeMigrationHelper.isMigratableConfigFile("vms.tmp.json"));
    }

    @Test
    public void rewriteBuiltinPathsUpdatesVmsJsonBidirectionally() {
        var rootJson = "{\"vms\":[{\"kernel\":\""
            .concat(Constants.DATA_DIR)
            .concat("/usr/share/droidvm/vmlinuz\",\"initrd\":\"")
            .concat(Constants.DATA_DIR.replace("/", "\\/"))
            .concat("\\/usr\\/share\\/droidvm\\/initramfs.img\",\"disk\":\"/sdcard/vm.qcow2\"}]}");
        var toAdb = new String(
            ModeMigrationHelper.rewriteBuiltinPaths(
                "vms.json", rootJson.getBytes(StandardCharsets.UTF_8), ExecutionMode.ROOT, ExecutionMode.ADB
            ),
            StandardCharsets.UTF_8
        );
        assertTrue(toAdb.contains("/data/local/tmp/droidvm/usr/share/droidvm/vmlinuz"));
        assertTrue(toAdb.contains("\\/data\\/local\\/tmp\\/droidvm\\/usr\\/share\\/droidvm\\/initramfs.img"));
        assertTrue(toAdb.contains("/sdcard/vm.qcow2"));

        var backToRoot = new String(
            ModeMigrationHelper.rewriteBuiltinPaths(
                "vms.json", toAdb.getBytes(StandardCharsets.UTF_8), ExecutionMode.ADB, ExecutionMode.ROOT
            ),
            StandardCharsets.UTF_8
        );
        assertEquals(rootJson, backToRoot);

        var other = "{\"note\":\"/data/local/tmp/droidvm/usr/share/droidvm/vmlinuz\"}";
        var unchanged = new String(
            ModeMigrationHelper.rewriteBuiltinPaths(
                "networks.json", other.getBytes(StandardCharsets.UTF_8), ExecutionMode.ADB, ExecutionMode.ROOT
            ),
            StandardCharsets.UTF_8
        );
        assertEquals(other, unchanged);
    }
}
