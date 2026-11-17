// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

public class VmHostAccessTest {
    private static JSONObject vm(String json) throws Exception {
        return new JSONObject(json);
    }

    private static String describe(List<VmHostAccess.Finding> findings) {
        var out = new StringBuilder();
        for (var f : findings)
            out.append(f.kind).append(' ').append(f.option).append('=').append(f.value)
                .append(f.rootAccess ? " root" : "").append('\n');
        return out.toString();
    }

    @Test
    public void reportsEveryKindOfHostAccess() throws Exception {
        var config = vm("{\"backend\":\"crosvm\","
            + "\"shared_dirs\":[{\"path\":\"/\",\"tag\":\"host\",\"root_access\":true},"
            + "{\"path\":\"/sdcard\",\"tag\":\"\"},{\"path\":\"/data/media\",\"tag\":\"media\"}],"
            + "\"environment_variables\":[\"LD_PRELOAD=/data/local/tmp/x.so\",\"NOT_AN_ASSIGNMENT\"],"
            + "\"extra_options\":[\"--gdb\",3],"
            + "\"serial_ports\":[{\"backend\":\"app_console\"},{\"backend\":\"file\",\"path\":\"/data/x\"},"
            + "{\"backend\":\"unix_stream\",\"path\":\"\"},{\"backend\":\"pty\",\"path\":\"/dev/pts/9\"}],"
            + "\"boot\":{\"uefi\":{\"vars\":\"/data/evil.fd\",\"firmware\":\"/trusted.fd\"},"
            + "\"linux\":{\"kernel\":\"\"}}}");
        assertEquals(
            "shared_dir shared_dirs[0]=/ (tag host) root\n"
                + "shared_dir shared_dirs[2]=/data/media (tag media)\n"
                + "environment_variable environment_variables[0]=LD_PRELOAD=/data/local/tmp/x.so\n"
                + "extra_option extra_options[0]=--gdb\n"
                + "extra_option extra_options[1]=(not a string)\n"
                + "serial_port serial_ports[1]=FILE /data/x\n"
                + "serial_port serial_ports[3]=PTY /dev/pts/9\n"
                + "boot_file boot.uefi.vars=/data/evil.fd\n",
            describe(VmHostAccess.findings(config, "/trusted.fd"::equals)));
    }

    @Test
    public void qemuSharesEveryDirectoryAsRootAndObjectListsAreVisitedByName() throws Exception {
        var config = vm("{\"backend\":\"QEMU\",\"shared_dirs\":{\"b\":{\"path\":\"/b\",\"tag\":\"b\"},"
            + "\"a\":{\"path\":\"/a\",\"tag\":\"a\"}},\"extra_options\":\"-S\"}");
        assertEquals(
            "shared_dir shared_dirs.a=/a (tag a) root\n"
                + "shared_dir shared_dirs.b=/b (tag b) root\n"
                + "extra_option extra_options=(invalid)\n",
            describe(VmHostAccess.findings(config, null)));
    }

    @Test
    public void bootFilesAreCheckedOnlyWithATrustTest() throws Exception {
        var config = vm("{\"boot\":{\"linux\":{\"kernel\":\"/data/local/tmp/kernel\"}}}");
        assertTrue(VmHostAccess.findings(config, null).isEmpty());
        assertEquals(1, VmHostAccess.findings(config, path -> false).size());
    }

    @Test
    public void stripRemovesExactlyWhatWasReported() throws Exception {
        var config = vm("{\"name\":\"keep\",\"shared_dirs\":[{\"path\":\"/\",\"tag\":\"host\"}],"
            + "\"environment_variables\":[\"A=1\"],\"extra_options\":[\"--x\"],"
            + "\"serial_ports\":[{\"backend\":\"file\",\"path\":\"/data/x\"},{\"backend\":\"pty\",\"path\":\"/dev/pts/1\"},"
            + "{\"backend\":\"app_console\"}],"
            + "\"boot\":{\"uefi\":{\"vars\":\"/data/evil.fd\",\"firmware\":\"/trusted.fd\"}}}");
        VmHostAccess.strip(config, "/trusted.fd"::equals);
        assertTrue(VmHostAccess.findings(config, "/trusted.fd"::equals).isEmpty());
        assertEquals("keep", config.getString("name"));
        assertFalse(config.has("shared_dirs") || config.has("environment_variables") || config.has("extra_options"));
        JSONArray ports = config.getJSONArray("serial_ports");
        assertEquals("sink", ports.getJSONObject(0).getString("backend"));
        assertFalse(ports.getJSONObject(0).has("path"));
        assertEquals("pty", ports.getJSONObject(1).getString("backend"));
        assertFalse(ports.getJSONObject(1).has("path"));
        assertEquals("app_console", ports.getJSONObject(2).getString("backend"));
        var uefi = config.getJSONObject("boot").getJSONObject("uefi");
        assertFalse(uefi.has("vars"));
        assertEquals("/trusted.fd", uefi.getString("firmware"));
    }

    @Test
    public void aConfigurationWithoutFindingsIsLeftUntouched() throws Exception {
        String json = "{\"shared_dirs\":[{\"path\":\"/sdcard\",\"tag\":\"\"}],"
            + "\"environment_variables\":[\"NOT_AN_ASSIGNMENT\"],\"extra_options\":[],"
            + "\"serial_ports\":[{\"backend\":\"sink\"}]}";
        var config = vm(json);
        assertTrue(VmHostAccess.findings(config, path -> false).isEmpty());
        VmHostAccess.strip(config, path -> false);
        assertEquals(new JSONObject(json).toString(), config.toString());
    }

    @Test
    public void displayTextIsBoundedAndHasNoControlCharacters() {
        assertEquals("a?b", VmHostAccess.display("a\nb"));
        var shown = VmHostAccess.display("x".repeat(600));
        assertEquals(515, shown.length());
        assertTrue(shown.endsWith("..."));
    }
}
