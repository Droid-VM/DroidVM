// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.vm.edit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

public class VMEditSessionRebaseTest {
    private static final String ID = "7a0096b4-0c04-4a98-82de-e001ac81e14e";

    private static JSONObject vm(String name, String disk, int memory) throws Exception {
        return new JSONObject().put("id", ID).put("name", name).put("backend", "crosvm").put("memory_mb", memory)
            .put("disks", new JSONArray().put(new JSONObject().put("path", disk).put("readonly", false)));
    }

    private static JSONObject doc(JSONObject... vms) throws Exception {
        var rows = new JSONArray();
        for (var vm : vms) rows.put(vm);
        return new JSONObject().put("vms", rows);
    }

    @Test
    public void aDiskOperationThatOnlyRepointedDisksAllowsTheRebase() throws Exception {
        var before = doc(vm("test", "/data/a.qcow2", 2048));
        var after = doc(vm("test", "/data/a-overlay.qcow2", 2048));
        assertTrue(VMEditSessionRebase.onlyDisksChanged(before, after, ID));
    }

    @Test
    public void anyOtherChangeToTheEditedVmKeepsTheOldSession() throws Exception {
        var before = doc(vm("test", "/data/a.qcow2", 2048));
        assertFalse(VMEditSessionRebase.onlyDisksChanged(before, doc(vm("renamed", "/data/a.qcow2", 2048)), ID));
        assertFalse(VMEditSessionRebase.onlyDisksChanged(before, doc(vm("test", "/data/a.qcow2", 4096)), ID));
    }

    @Test
    public void keyOrderAndNumberSpellingAreNotChanges() throws Exception {
        var before = doc(vm("test", "/data/a.qcow2", 2048));
        var reordered = new JSONObject(fmt("{\"vms\":[{\"disks\":[{\"readonly\":false,\"path\":\"/data/b.qcow2\"}],"
            + "\"memory_mb\":2048.0,\"backend\":\"crosvm\",\"name\":\"test\",\"id\":\"%s\"}]}", ID));
        assertTrue(VMEditSessionRebase.onlyDisksChanged(before, reordered, ID));
    }

    @Test
    public void otherVmsMayChangeFreely() throws Exception {
        var other = new JSONObject().put("id", "00000000-0000-0000-0000-000000000001").put("name", "other");
        var before = doc(vm("test", "/data/a.qcow2", 2048), other);
        var changedOther = new JSONObject(other.toString()).put("name", "other, edited");
        assertTrue(VMEditSessionRebase.onlyDisksChanged(before, doc(vm("test", "/data/a.qcow2", 2048), changedOther), ID));
    }

    @Test
    public void aVmNotSavedYetHasNothingToProtectButAVanishedOneDoes() throws Exception {
        var before = doc(vm("test", "/data/a.qcow2", 2048));
        assertTrue(VMEditSessionRebase.onlyDisksChanged(before, doc(), null));
        assertFalse(VMEditSessionRebase.onlyDisksChanged(before, doc(), ID));
    }
}
