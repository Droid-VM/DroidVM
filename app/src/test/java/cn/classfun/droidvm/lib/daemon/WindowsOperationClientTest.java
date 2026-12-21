// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.lib.daemon;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class WindowsOperationClientTest {

    @Test
    public void reportsAvailabilityFromCapabilities() throws Exception {
        WindowsOperationClient unavailable = new WindowsOperationClient(req ->
            new JSONObject().put("success", true));
        assertFalse(unavailable.isAvailable());

        WindowsOperationClient available = new WindowsOperationClient(req ->
            new JSONObject().put("success", true).put("windows_operations", WindowsOperationClient.CAPABILITY));
        assertTrue(available.isAvailable());
    }

    @Test
    public void runsInspectSourceAndParsesTypedResult() throws Exception {
        List<String> commands = new ArrayList<>();
        WindowsOperationClient client = new WindowsOperationClient(req -> {
            String cmd = req.getString("command");
            commands.add(cmd);
            if ("windows_operation_start".equals(cmd)) {
                assertEquals("inspect-source", req.getJSONObject("operation").getString("action"));
                return new JSONObject()
                    .put("success", true)
                    .put("epoch", "ep-1")
                    .put("task_id", "t-1");
            }
            if ("task_get".equals(cmd)) {
                JSONObject sourceInfo = new JSONObject()
                    .put("source", "iso")
                    .put("member", "sources/install.wim")
                    .put("compression", "LZX")
                    .put("bytes", "4294967296")
                    .put("images", new JSONArray().put(new JSONObject()
                        .put("index", 1)
                        .put("name", "Windows 11 Pro")
                        .put("edition", "Professional")
                        .put("arch", "arm64")
                        .put("language", "zh-CN")
                        .put("build", "26100")
                        .put("expandedBytes", "12000000000")));
                JSONObject task = new JSONObject()
                    .put("state", "succeeded")
                    .put("phase", "inspect_source")
                    .put("unit", "items")
                    .put("completed", "1")
                    .put("total", "1")
                    .put("result", new JSONObject()
                        .put("action", "inspect-source")
                        .put("sourceInfo", sourceInfo));
                return new JSONObject().put("success", true).put("task", task);
            }
            throw new AssertionError(fmt("Unexpected command: %s", cmd));
        });

        WindowsOperationClient.Task task = client.start(WindowsOperationClient.inspectSourceOp("/sdcard/win11.iso"));
        WindowsOperationClient.Status status = client.await(task, null);
        assertTrue(status.succeeded());
        assertNotNull(status.sourceInfo());
        assertEquals(1, status.sourceInfo().images.size());
        assertEquals("arm64", status.sourceInfo().images.get(0).arch);
        assertEquals(List.of("windows_operation_start", "task_get"), commands);
    }

    @Test
    public void parsesUupCatalogAndDiskInspection() throws Exception {
        JSONObject uupTask = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "uup-updates")
                .put("uupCatalog", new JSONObject()
                    .put("total", 1)
                    .put("items", new JSONArray().put(new JSONObject()
                        .put("id", "uuid-1")
                        .put("revision", 1)
                        .put("architecture", "arm64")
                        .put("build", "26100.9457")
                        .put("title", "2026-09 Cumulative Update")))));
        WindowsOperationClient.Status uupStatus = new WindowsOperationClient.Status(uupTask);
        assertNotNull(uupStatus.uupCatalog());
        assertEquals("26100.9457", uupStatus.uupCatalog().items.get(0).build);

        JSONObject diskTask = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "inspect-disk")
                .put("diskInspection", new JSONObject()
                    .put("version", "10.0.26100.9457")
                    .put("editionId", "Professional")
                    .put("displayVersion", "24H2")
                    .put("productName", "Windows 11 Pro")
                    .put("drivers", new JSONArray().put(new JSONObject()
                        .put("publishedName", "oem0.inf")
                        .put("originalFileName", "netkvm.inf")
                        .put("provider", "Red Hat")
                        .put("version", "100.6.101.58000")
                        .put("inbox", false)))
                    .put("bcdObjects", new JSONArray().put(new JSONObject()
                        .put("id", "{default}")
                        .put("alias", "{default}")
                        .put("type", "osloader")
                        .put("description", "Windows 11")
                        .put("testsigning", true)))));
        WindowsOperationClient.Status diskStatus = new WindowsOperationClient.Status(diskTask);
        assertNotNull(diskStatus.diskInspection());
        assertEquals("10.0.26100.9457", diskStatus.diskInspection().version);
        assertEquals(1, diskStatus.diskInspection().drivers.size());
        assertEquals(Boolean.TRUE, diskStatus.diskInspection().bcdObjects.get(0).testsigning);
    }

    @Test
    public void buildsUupDiskAndIsoOpsAndParsesVariants() throws Exception {
        JSONObject diskOp = WindowsOperationClient.uupBuildOp(
            "arm64", "26100.9457", "zh-cn", "professional", "disk", "/sdcard/DroidVM/win11.qcow2", 40960);
        assertEquals("uup-build", diskOp.getString("action"));
        assertEquals("disk", diskOp.getString("outputKind"));
        assertEquals(40960, diskOp.getInt("sizeMib"));

        JSONObject isoOp = WindowsOperationClient.uupBuildOp(
            "arm64", "26100.9457", "zh-cn", "professional", "iso", "/sdcard/DroidVM/win11.iso", 40960);
        assertEquals("iso", isoOp.getString("outputKind"));
        assertFalse(isoOp.has("sizeMib"));

        JSONObject variantsTask = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "uup-variants")
                .put("uupVariants", new JSONObject()
                    .put("items", new JSONArray().put(new JSONObject()
                        .put("languageId", "zh-cn")
                        .put("languageName", "zh-cn")
                        .put("editions", new JSONArray().put(new JSONObject()
                            .put("id", "professional")
                            .put("name", "Windows 11 Pro")))))));
        WindowsOperationClient.Status status = new WindowsOperationClient.Status(variantsTask);
        assertNotNull(status.uupVariants());
        assertEquals("zh-cn", status.uupVariants().items.get(0).languageId);
        assertEquals("professional", status.uupVariants().items.get(0).editions.get(0).id);
    }

    @Test
    public void buildsExtendedBcdDriverAndCapabilityOps() throws Exception {
        JSONObject inspectAll = WindowsOperationClient.inspectDiskOp("disk-1", true);
        assertTrue(inspectAll.getBoolean("includeInboxDrivers"));

        JSONObject removeDrv = WindowsOperationClient.removeDriverOp("disk-1", List.of("oem0.inf", "oem3.inf"));
        assertEquals("remove-driver", removeDrv.getString("action"));
        assertEquals(2, removeDrv.getJSONArray("publishedNames").length());

        assertEquals("bcd-deletevalue",
            WindowsOperationClient.bcdDeleteValueOp("disk-1", "{default}", "testsigning").getString("action"));
        assertEquals("bcd-default",
            WindowsOperationClient.bcdDefaultOp("disk-1", "{default}").getString("action"));
        assertEquals(15,
            WindowsOperationClient.bcdTimeoutOp("disk-1", 15).getInt("seconds"));
        assertEquals("Copy",
            WindowsOperationClient.bcdCopyOp("disk-1", "{default}", "Copy").getString("description"));
        assertEquals("bcd-delete",
            WindowsOperationClient.bcdDeleteOp("disk-1", "{guid}").getString("action"));
        assertEquals("list-capabilities",
            WindowsOperationClient.listCapabilitiesOp("disk-1").getString("action"));
        assertEquals("OpenSSH.Client~~~~0.0.1.0",
            WindowsOperationClient.removeCapabilityOp("disk-1", "OpenSSH.Client~~~~0.0.1.0")
                .getString("name"));
        JSONObject lsOp = WindowsOperationClient.listDiskFilesOp("disk-1", "windows", "\\Windows\\System32");
        assertEquals("list-disk-files", lsOp.getString("action"));
        assertEquals("windows", lsOp.getString("partition"));
        assertEquals("\\Windows\\System32", lsOp.getString("path"));

        JSONObject richTask = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "inspect-disk")
                .put("diskInspection", new JSONObject()
                    .put("drivers", new JSONArray().put(new JSONObject()
                        .put("driverStoreName", "netkvm.inf_arm64_abc")
                        .put("publishedName", "oem0.inf")
                        .put("originalFileName", "netkvm.inf")
                        .put("provider", "Red Hat")
                        .put("classGuid", "{4d36e972-e325-11ce-bfc1-08002be10318}")
                        .put("version", "100.6.101.58000")
                        .put("dateUnix", 1700000000L)
                        .put("inbox", false)))
                    .put("bcdObjects", new JSONArray()
                        .put(new JSONObject()
                            .put("id", "{59abc580-84e1-11f1-9870-ef6d0fb5b399}")
                            .put("alias", "{default}")
                            .put("type", "osloader")
                            .put("description", "Windows 11")
                            .put("elements", new JSONObject()
                                .put("nx", "OptIn")
                                .put("locale", "zh-CN")))
                        .put(new JSONObject()
                            .put("id", "{7619dcc8-fafe-11d9-b411-000476eba25f}")
                            .put("alias", JSONObject.NULL)
                            .put("type", "device")
                            .put("description", JSONObject.NULL))))
                .put("capabilities", new JSONArray().put(new JSONObject()
                    .put("name", "OpenSSH.Client~~~~0.0.1.0")
                    .put("state", "Installed"))));
        WindowsOperationClient.Status status = new WindowsOperationClient.Status(richTask);
        WindowsOperationClient.DriverInfo drv = status.diskInspection().drivers.get(0);
        assertEquals("{4d36e972-e325-11ce-bfc1-08002be10318}", drv.classGuid);
        assertEquals(1700000000L, drv.dateUnix);
        WindowsOperationClient.BcdObject bcd = status.diskInspection().bcdObjects.get(0);
        assertEquals("OptIn", bcd.element("NX"));
        assertEquals("zh-CN", bcd.element("locale"));
        assertEquals("", status.diskInspection().bcdObjects.get(1).alias);
        assertEquals("", status.diskInspection().bcdObjects.get(1).description);
        assertEquals(1, status.capabilities().size());
        assertTrue(status.capabilities().get(0).installed());

        JSONObject wucSearchOp = WindowsOperationClient.catalogSearchOp("PCI\\VEN_8086", 2);
        assertEquals("catalog-search", wucSearchOp.getString("action"));
        assertEquals("PCI\\VEN_8086", wucSearchOp.getString("query"));
        assertEquals(2, wucSearchOp.getInt("page"));

        JSONObject wucInstallOp = WindowsOperationClient.catalogInstallDriverOp(
            "disk-1", "11111111-2222-3333-4444-555555555555", true);
        assertEquals("catalog-install-driver", wucInstallOp.getString("action"));
        assertTrue(wucInstallOp.getBoolean("stageOnly"));

        JSONObject buildOp = WindowsOperationClient.buildDiskOp(
            "/sdcard/win.iso", 1, "/sdcard/win.qcow2", 40960, "qcow2");
        WindowsOperationClient.attachBuildPersonalization(buildOp, null, "<unattend/>", "/sdcard/drv.zip");
        assertEquals("<unattend/>", buildOp.getString("unattendXml"));
        assertEquals("/sdcard/drv.zip", buildOp.getString("driverPath"));

        JSONObject wucResp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "catalog-search")
                .put("catalogSearch", new JSONObject()
                    .put("query", "KB500")
                    .put("total", 1)
                    .put("page", 1)
                    .put("pages", 1)
                    .put("truncated", false)
                    .put("updates", new JSONArray().put(new JSONObject()
                        .put("updateId", "11111111-2222-3333-4444-555555555555")
                        .put("title", "Qualcomm Adreno Driver")
                        .put("products", "Windows 11")
                        .put("classification", "Drivers")
                        .put("lastUpdated", "2026-09-01")
                        .put("version", "31.0.1.0")
                        .put("sizeText", "12.4 MB")))));
        WindowsOperationClient.CatalogSearch parsed = new WindowsOperationClient.Status(wucResp).catalogSearch();
        assertEquals(1, parsed.updates.size());
        assertEquals("Qualcomm Adreno Driver", parsed.updates.get(0).title);

        JSONObject uupOp = WindowsOperationClient.uupBuildOp(
            "arm64", "26100.9457", "zh-cn", "professional", "disk", "/sdcard/win11.qcow2", 40960);
        WindowsOperationClient.attachUupIntegrateUpdates(uupOp, false);
        WindowsOperationClient.BcdDebugConfig dbg = new WindowsOperationClient.BcdDebugConfig();
        dbg.enabled = true;
        dbg.bootDebug = true;
        dbg.type = "net";
        dbg.hostIp = "192.168.0.80";
        dbg.port = 50000;
        dbg.key = WindowsOperationClient.BcdDebugConfig.generateKdnetKey();
        dbg.dhcp = true;
        WindowsOperationClient.attachBuildOptions(
            uupOp, null, "<unattend/>", List.of("/sdcard/a.cab", "/sdcard/b.zip"), true, true, dbg);
        assertFalse(uupOp.getBoolean("integrateUpdates"));
        assertEquals(2, uupOp.getJSONArray("driverPaths").length());
        assertTrue(uupOp.getBoolean("bcdTestSigning"));
        assertTrue(uupOp.getBoolean("bcdNoIntegrityChecks"));
        assertEquals("192.168.0.80", uupOp.getJSONObject("bcdDebug").getString("hostIp"));
        assertEquals(4, dbg.key.split("\\.").length);

        WindowsOperationClient.BcdTarget fileTarget = WindowsOperationClient.BcdTarget.forFile("/sdcard/DroidVM/BCD");
        JSONObject inspectBcd = WindowsOperationClient.inspectBcdOp(fileTarget);
        assertEquals("inspect-bcd", inspectBcd.getString("action"));
        assertEquals("/sdcard/DroidVM/BCD", inspectBcd.getString("bcdPath"));
        assertFalse(inspectBcd.has("diskId"));
        JSONObject bcdFileSet = WindowsOperationClient.bcdSetOp(fileTarget, "{default}", "debug", "on");
        assertEquals("/sdcard/DroidVM/BCD", bcdFileSet.getString("bcdPath"));

        JSONObject drvInfoOp = WindowsOperationClient.driverInfoOp("disk-1", "acpi.inf");
        assertEquals("driver-info", drvInfoOp.getString("action"));
        assertEquals("acpi.inf", drvInfoOp.getString("driverName"));

        JSONObject drvDetailResp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "driver-info")
                .put("diskId", "disk-1")
                .put("driverDetail", new JSONObject()
                    .put("publishedName", "acpi.inf")
                    .put("driverStorePath", "\\Windows\\INF\\acpi.inf")
                    .put("className", "System")
                    .put("classGuid", "{4D36E97D-E325-11CE-BFC1-08002BE10318}")
                    .put("date", "2006-06-21")
                    .put("version", "10.0.26100.9278")
                    .put("bootCritical", true)
                    .put("count", 1)
                    .put("architectures", new JSONArray().put("arm64"))
                    .put("devices", new JSONArray().put(new JSONObject()
                        .put("architecture", "arm64")
                        .put("description", "Microsoft ACPI-Compliant System")
                        .put("hardwareId", "*pnp0c08")
                        .put("manufacturer", "Microsoft")
                        .put("serviceName", "ACPI")))));
        WindowsOperationClient.DriverDetail detail = new WindowsOperationClient.Status(drvDetailResp).driverDetail();
        assertNotNull(detail);
        assertTrue(detail.bootCritical);
        assertEquals("System", detail.className);
        assertEquals(1, detail.devices.size());
        assertEquals("*pnp0c08", detail.devices.get(0).hardwareId);

        assertEquals("uup-options", WindowsOperationClient.uupOptionsOp().getString("action"));
        JSONObject uupOptsResp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "uup-options")
                .put("uupOptions", new JSONObject()
                    .put("families", new JSONArray().put(new JSONObject()
                        .put("id", "windows11")
                        .put("name", "Windows 11")
                        .put("versions", new JSONArray().put(new JSONObject()
                            .put("id", "24h2")
                            .put("name", "24H2 (26100)")
                            .put("query", "24H2")
                            .put("count", 2)
                            .put("architectures", new JSONArray().put("arm64"))
                            .put("latestBuild", "26100.9457")))))
                    .put("channels", new JSONArray().put(new JSONObject()
                        .put("id", "retail")
                        .put("name", "Public Release")
                        .put("ring", "RETAIL")
                        .put("query", "26100.9457")
                        .put("count", 1)
                        .put("architectures", new JSONArray().put("arm64"))
                        .put("latestBuild", "26100.9457")
                        .put("latestBuilds", new JSONObject().put("arm64", "26100.9457"))))
                    .put("architectures", new JSONArray().put("arm64"))));
        WindowsOperationClient.UupOptions parsedOpts = new WindowsOperationClient.Status(uupOptsResp).uupOptions();
        assertNotNull(parsedOpts);
        assertEquals("windows11", parsedOpts.families.get(0).id);
        assertEquals("24H2", parsedOpts.families.get(0).versions.get(0).query);
        assertEquals("26100.9457", parsedOpts.channels.get(0).queryForArch("arm64"));

        JSONObject addEntryOp = WindowsOperationClient.bcdAddEntryOp(
            WindowsOperationClient.BcdTarget.forDisk("disk-1"),
            new WindowsOperationClient.BcdEntrySpec("vhd", "Windows VHD")
                .sourceObject("{default}")
                .path("\\Windows\\system32\\winload.efi")
                .systemRoot("\\Windows")
                .parentDevice("partition=windows")
                .devicePath("\\Windows.vhdx")
                .winpe(false)
                .detectHal(true));
        assertEquals("bcd-add-entry", addEntryOp.getString("action"));
        assertEquals("vhd", addEntryOp.getString("template"));
        assertEquals("\\Windows.vhdx", addEntryOp.getString("devicePath"));

        JSONObject ptResp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "inspect-disk")
                .put("diskInspection", new JSONObject()
                    .put("version", "10.0.26100")
                    .put("editionId", "Professional")
                    .put("displayVersion", "24H2")
                    .put("productName", "Windows 11 Pro")
                    .put("drivers", new JSONArray())
                    .put("bcdObjects", new JSONArray())
                    .put("partitionTable", new JSONObject()
                        .put("scheme", "gpt")
                        .put("sectorSize", 512)
                        .put("diskSize", "42949672960")
                        .put("partitions", new JSONArray().put(new JSONObject()
                            .put("index", 1)
                            .put("name", "EFI system partition")
                            .put("typeGuid", "{C12A7328-F81F-11D2-BA4B-00A0C93EC93B}")
                            .put("typeName", "EFI System Partition")
                            .put("uniqueGuid", "{11111111-2222-3333-4444-555555555555}")
                            .put("filesystem", "FAT32")
                            .put("startBytes", "1048576")
                            .put("sizeBytes", "104857600")
                            .put("bootable", true))))));
        WindowsOperationClient.PartitionTable pt = new WindowsOperationClient.Status(ptResp).diskInspection().partitionTable;
        assertNotNull(pt);
        assertEquals("gpt", pt.scheme);
        assertEquals(1, pt.partitions.size());
        assertEquals("FAT32", pt.partitions.get(0).filesystem);
        assertTrue(pt.partitions.get(0).bootable);
    }

    @Test
    public void buildsFullWintoolCoverageOpsAndParsesPayload() throws Exception {
        JSONObject planOp = WindowsOperationClient.planDiskOp("/sdcard/win11.iso", 1, 40960, "qcow2", 4096, true);
        assertEquals("plan-disk", planOp.getString("action"));
        assertEquals(4096, planOp.getInt("sectorSize"));
        assertTrue(planOp.getBoolean("dataOnly"));

        JSONObject verifyOp = WindowsOperationClient.verifyDiskOp("disk-1", false);
        assertEquals("verify-disk", verifyOp.getString("action"));
        assertFalse(verifyOp.has("dataOnly"));

        JSONObject uupPlan = WindowsOperationClient.uupServicingPlanOp("disk-1", "arm64", "26100.9457", "en-us", "professional", true);
        assertEquals("uup-servicing-plan", uupPlan.getString("action"));
        assertTrue(uupPlan.getBoolean("offline"));

        JSONObject dispOp = WindowsOperationClient.bcdDisplayOrderOp(
            WindowsOperationClient.BcdTarget.forDisk("disk-1"),
            List.of("{11111111-1111-1111-1111-111111111111}", "{22222222-2222-2222-2222-222222222222}"),
            "set");
        assertEquals("bcd-displayorder", dispOp.getString("action"));
        assertEquals(2, dispOp.getJSONArray("objects").length());

        assertEquals("bcd-export", WindowsOperationClient.bcdExportOp(WindowsOperationClient.BcdTarget.forFile("/tmp/BCD"), "/tmp/BCD.bak").getString("action"));
        assertEquals("bcd-import", WindowsOperationClient.bcdImportOp(WindowsOperationClient.BcdTarget.forDisk("disk-1"), "/tmp/BCD.bak").getString("action"));
        assertEquals("export-driver", WindowsOperationClient.exportDriverOp("disk-1", "/tmp/drv", List.of("oem0.inf")).getString("action"));
        assertEquals("add-root-device", WindowsOperationClient.addRootDeviceOp("disk-1", "ROOT\\VIRTIO").getString("action"));
        assertEquals("list-features", WindowsOperationClient.listFeaturesOp("disk-1").getString("action"));
        assertEquals("enable-feature", WindowsOperationClient.enableFeatureOp("disk-1", "TelnetClient").getString("action"));
        assertEquals("disable-feature", WindowsOperationClient.disableFeatureOp("disk-1", "TFTP").getString("action"));
        assertEquals("list-packages", WindowsOperationClient.listPackagesOp("disk-1").getString("action"));
        assertEquals("add-package", WindowsOperationClient.addPackageOp("disk-1", "/tmp/pkg.cab").getString("action"));
        assertTrue(WindowsOperationClient.removePackageOp("disk-1", "Pkg~1", true).getBoolean("planOnly"));
        assertEquals("capability-info", WindowsOperationClient.capabilityInfoOp("disk-1", "OpenSSH.Server~~~~0.0.1.0", "en-US").getString("action"));
        assertEquals("add-capability", WindowsOperationClient.addCapabilityOp("disk-1", "OpenSSH.Server", "/tmp/fod").getString("action"));
        assertEquals("list-appx", WindowsOperationClient.listAppxOp("disk-1").getString("action"));
        assertTrue(WindowsOperationClient.addAppxOp("disk-1", "/tmp/app.msixbundle", null, true).getBoolean("skipLicense"));
        assertEquals("remove-appx", WindowsOperationClient.removeAppxOp("disk-1", List.of("Microsoft.BingNews_1.0_arm64__8wekyb3d8bbwe")).getString("action"));
        assertEquals("optimize-appx", WindowsOperationClient.optimizeAppxOp("disk-1").getString("action"));
        assertEquals("set-appx-data-file", WindowsOperationClient.setAppxDataFileOp("disk-1", "Pkg", "/tmp/Custom.data").getString("action"));
        assertEquals("set-nonremovable-app", WindowsOperationClient.setNonremovableAppOp("disk-1", "Fam_8wekyb3d8bbwe", true).getString("action"));
        assertEquals("get-system-state", WindowsOperationClient.getSystemStateOp("disk-1").getString("action"));
        assertEquals("set-intl", WindowsOperationClient.setIntlOp("disk-1", "timezone", "China Standard Time").getString("action"));
        assertEquals("set-edition", WindowsOperationClient.setEditionOp("disk-1", "Enterprise", "NPPR9-FWDCX-D2C8J-H872K-2YT43").getString("action"));
        assertEquals("set-reserved-storage", WindowsOperationClient.setReservedStorageOp("disk-1", false).getString("action"));
        assertEquals("component-maintenance", WindowsOperationClient.componentMaintenanceOp("disk-1", "analyze").getString("action"));
        assertEquals("set-registry", WindowsOperationClient.setRegistryOp("disk-1", "HKLM\\SOFTWARE\\Test", "Val", "REG_DWORD", "1").getString("action"));
        assertEquals("apply-unattend", WindowsOperationClient.applyUnattendOp("disk-1", "/tmp/unattend.xml").getString("action"));
        assertEquals("get-default-associations", WindowsOperationClient.getDefaultAssociationsOp("disk-1").getString("action"));
        assertEquals("import-default-associations", WindowsOperationClient.importDefaultAssociationsOp("disk-1", "/tmp/assoc.xml").getString("action"));
        assertEquals("remove-default-associations", WindowsOperationClient.removeDefaultAssociationsOp("disk-1").getString("action"));

        JSONObject resp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "verify-disk")
                .put("payload", new JSONObject().put("gpt", "both copies valid").put("arch", "arm64")));
        WindowsOperationClient.Status st = new WindowsOperationClient.Status(resp);
        assertNotNull(st.payload());
        assertEquals("arm64", st.payload().getString("arch"));

        WindowsOperationClient.UupOptionVersion ver = new WindowsOperationClient.UupOptionVersion(new JSONObject()
            .put("id", "25h2")
            .put("name", "25H2 (26200)")
            .put("query", "26200")
            .put("latestBuild", "26200.10251")
            .put("latestBuilds", new JSONObject()
                .put("arm64", "26200.10251")
                .put("amd64", "26200.10250")));
        assertEquals("26200.10251", ver.latestBuildForArch("arm64"));
        assertEquals("26200.10250", ver.latestBuildForArch("AMD64"));
        assertEquals("26200.10251", ver.latestBuildForArch("unknown"));
    }

    @Test
    public void buildsAndParsesBuiltinDriverOps() throws Exception {
        JSONObject listOp = WindowsOperationClient.listBuiltinDriversOp();
        assertEquals("list-builtin-drivers", listOp.getString("action"));

        JSONObject installOp = WindowsOperationClient.installBuiltinDriversOp(
            "disk-1", List.of("viostor", "virtio-gpu"), true, true, true, true);
        assertEquals("install-builtin-drivers", installOp.getString("action"));
        assertEquals("disk-1", installOp.getString("diskId"));
        assertEquals(2, installOp.getJSONArray("driverIds").length());
        assertTrue(installOp.getBoolean("installCert"));
        assertTrue(installOp.getBoolean("enableTestSigning"));
        assertTrue(installOp.getBoolean("registerRootDevices"));
        assertTrue(installOp.getBoolean("setRtcUniversal"));

        JSONObject buildOp = WindowsOperationClient.buildDiskOp(
            "/sdcard/win11.iso", 1, "/sdcard/win11.qcow2", 40960, "qcow2");
        WindowsOperationClient.attachBuiltinDrivers(buildOp, false, List.of("viostor"));
        assertFalse(buildOp.has("installBuiltinDrivers"));
        WindowsOperationClient.attachBuiltinDrivers(buildOp, true, List.of("viostor", "netkvm"));
        assertTrue(buildOp.getBoolean("installBuiltinDrivers"));
        assertEquals(2, buildOp.getJSONArray("builtinDriverIds").length());

        JSONObject listResp = new JSONObject()
            .put("state", "succeeded")
            .put("result", new JSONObject()
                .put("action", "list-builtin-drivers")
                .put("builtinDrivers", new JSONObject()
                    .put("available", true)
                    .put("dir", "/data/user/0/cn.classfun.droidvm/files/usr/share/droidvm/windows-drivers")
                    .put("arch", "arm64")
                    .put("source", "gunyah-guest-drivers-windows")
                    .put("commit", "a8f5abd")
                    .put("hasCert", true)
                    .put("testSigning", true)
                    .put("realTimeIsUniversal", true)
                    .put("drivers", new JSONArray()
                        .put(new JSONObject()
                            .put("id", "viostor")
                            .put("inf", "viostor.inf")
                            .put("name", "VirtIO SCSI Block (viostor)")
                            .put("essential", true))
                        .put(new JSONObject()
                            .put("id", "virtio-gpu")
                            .put("inf", "virtio_wddm_rs.inf")
                            .put("name", "VirtIO GPU 3D (virtio_wddm_rs)")
                            .put("essential", true))
                        .put(new JSONObject()
                            .put("id", "pvmpower")
                            .put("inf", "pvmpower.inf")
                            .put("name", "DroidVM Power Button")
                            .put("rootDevice", "ROOT\\PVMPOWER")
                            .put("essential", false)))));
        WindowsOperationClient.BuiltinDriversInfo info =
            new WindowsOperationClient.Status(listResp).builtinDrivers();
        assertNotNull(info);
        assertTrue(info.available);
        assertEquals("arm64", info.arch);
        assertTrue(info.hasCert);
        assertTrue(info.supportsArch("arm64"));
        assertTrue(info.supportsArch("aarch64"));
        assertFalse(info.supportsArch("amd64"));
        assertEquals(3, info.drivers.size());
        assertEquals("ROOT\\PVMPOWER", info.drivers.get(2).rootDevice);
        assertFalse(info.drivers.get(2).essential);
    }
}
