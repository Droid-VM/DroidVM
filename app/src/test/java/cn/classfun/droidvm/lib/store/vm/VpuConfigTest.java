// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;

import cn.classfun.droidvm.lib.hugepage.PoolPreflight;
import cn.classfun.droidvm.lib.store.base.DataItem;

/**
 * The video-acceleration settings the App owns: the pools the VPU switch pays for, the codec and
 * camera keys, and which peripheral rows ride the virtio-media transport.
 *
 * <p>Collected from the wip/hackintosh tests whose other halves exercised the Java daemon's
 * command line, which the native daemon now builds; what is left is what the App itself decides
 * -- the stored keys and their defaults, and the huge-page reserve the start preflight asks for.</p>
 */
public final class VpuConfigTest {
    private static DataItem vm(String protectedVm, boolean vpu) {
        var item = VMConfig.createWithCustomizeDefaults(null).item;
        item.set("memory_mb", 4096L);
        item.set("protected_vm", protectedVm);
        VpuConfig.setEnabled(item, vpu);
        VpuConfig.setHostPoolMb(item, VpuConfig.DEFAULT_HOST_POOL_MB);
        VpuConfig.setGuestPoolMb(item, VpuConfig.DEFAULT_GUEST_POOL_MB);
        return item;
    }

    private static VMPeripheralConfig camera(String hostDevice, String label) {
        var peripheral = new VMPeripheralConfig(DataItem.newObject());
        peripheral.setType(PeripheralType.VIRTIO_CAMERA);
        peripheral.setHostDevice(hostDevice, label);
        return peripheral;
    }

    // --- the pools ---------------------------------------------------------------------------

    @Test
    public void preflightBudgetsTheGuestPoolOnly() {
        var on = vm("protected_without_firmware", true);
        var off = vm("protected_without_firmware", false);
        assertEquals(192, VpuConfig.bootMediaGuestMb(on));
        assertEquals(4096 + PoolPreflight.BOOT_SHARED_HEADROOM_MB + 192,
            PoolPreflight.neededPages(on) * PoolPreflight.PAGE_MB);
        // In the unit the reserve is actually kept in: the guest pool is 96 of the 2 MiB pages
        // on top of the VM's 2048 plus 32 pages of boot shared headroom.
        assertEquals(2048 + (PoolPreflight.BOOT_SHARED_HEADROOM_MB / PoolPreflight.PAGE_MB) + 96, PoolPreflight.neededPages(on));
        assertEquals(4096 + PoolPreflight.BOOT_SHARED_HEADROOM_MB, PoolPreflight.neededPages(off) * PoolPreflight.PAGE_MB);
        assertEquals(4096 + PoolPreflight.BOOT_SHARED_HEADROOM_MB, PoolPreflight.neededPages(vm("pseudo_unprotected", true))
            * PoolPreflight.PAGE_MB);
    }

    /**
     * The default pool sizes are the capacities B12 measured, not round numbers.
     *
     * <p>D67: a 4K encoder's driver-owned OUTPUT set is 11 buffers of 12,441,600 B = 130.5 MiB,
     * which is why the guest pool is no longer 128. D68: ffmpeg's 4K v4l2 capture asks for 22 of
     * the same buffer = 261 MiB, which is why the host pool is no longer 256. Both are whole 2
     * MiB huge pages, because the guest one is served out of the reserve a page at a time.</p>
     */
    @Test
    public void theDefaultPoolsHoldWhatB12MeasuredAndAreWholeHugePages() {
        long buffer4k = 12_441_600L;
        long hostBytes = (long) VpuConfig.DEFAULT_HOST_POOL_MB * 1024 * 1024;
        long guestBytes = (long) VpuConfig.DEFAULT_GUEST_POOL_MB * 1024 * 1024;
        assertTrue("D68: 22 x 12,441,600 B must fit the host pool",
            hostBytes >= 22 * buffer4k);
        assertTrue("D67: 11 x 12,441,600 B must fit the guest pool",
            guestBytes >= 11 * buffer4k);
        assertEquals(0, VpuConfig.DEFAULT_HOST_POOL_MB % PoolPreflight.PAGE_MB);
        assertEquals(0, VpuConfig.DEFAULT_GUEST_POOL_MB % PoolPreflight.PAGE_MB);
    }

    // --- the codec devices -------------------------------------------------------------------

    /**
     * Round-tripped through a fresh {@code DataItem} over a copy of the stored map rather than
     * through {@code JSONObject}: a JVM unit test has the android.jar stub for {@code org.json}.
     */
    @Test
    public void theCodecKeyRoundTripsThroughTheStoreAndDefaultsOn() {
        assertEquals("vpu_codec_enabled", VpuConfig.KEY_CODEC_ENABLED);
        // A config that has never heard of the key -- every VM saved before this build.
        var fresh = VMConfig.createWithCustomizeDefaults(null).item;
        assertTrue(VpuConfig.isCodecEnabled(fresh));
        for (boolean stored : new boolean[]{false, true}) {
            var item = vm("protected_without_firmware", true);
            VpuConfig.setCodecEnabled(item, stored);
            var reloaded = DataItem.newObject(new HashMap<>(item.asObject()));
            assertEquals(stored, reloaded.optBoolean(VpuConfig.KEY_CODEC_ENABLED, !stored));
            assertEquals(stored, VpuConfig.isCodecEnabled(reloaded));
            assertEquals(stored, VpuConfig.codecDevicesAttached(reloaded));
        }
    }

    /**
     * The card name is derived from the kind, so the encoder got one by joining the table -- and
     * the names it produces are the ones crosvm's own helper falls back to.
     */
    @Test
    public void everyKindHasACardNameWithoutBeingGivenOne() {
        assertEquals("droidvm decoder", VpuConfig.codecCard("decoder"));
        assertEquals("droidvm encoder", VpuConfig.codecCard("encoder"));
        for (var kind : VpuConfig.CODEC_KINDS)
            assertEquals(fmt("droidvm %s", kind), VpuConfig.codecCard(kind));
    }

    // --- the camera --------------------------------------------------------------------------

    @Test
    public void aCameraIsOnlyADeviceWhileTheVpuSwitchIsOn() {
        assertTrue(PeripheralType.VIRTIO_CAMERA.needsVpu());
        assertFalse(PeripheralType.VIRTIO_SOUND.needsVpu());
        var item = VMConfig.createWithCustomizeDefaults(null).item;
        var peripherals = DataItem.newArray();
        peripherals.append(camera("0", "Back camera (0)").item);
        item.set("peripherals", peripherals);
        // The predicate itself, both halves and in the order the arm reads them.
        assertFalse(VpuConfig.mediaDevicesAttached(item));
        assertFalse(PeripheralType.VIRTIO_CAMERA.isAttachedTo(item));
        VpuConfig.setEnabled(item, true);
        assertTrue(VpuConfig.mediaDevicesAttached(item));
        assertTrue(PeripheralType.VIRTIO_CAMERA.isAttachedTo(item));
        // A row this build cannot serve is not attached whatever the switch says, and a row that
        // does not ride the transport is not touched by it in either direction.
        assertFalse(PeripheralType.INTEL_HDA.isAttachedTo(item));
        assertTrue(PeripheralType.VIRTIO_SOUND.isAttachedTo(item));
        VpuConfig.setEnabled(item, false);
        assertFalse(PeripheralType.INTEL_HDA.isAttachedTo(item));
        assertTrue(PeripheralType.VIRTIO_SOUND.isAttachedTo(item));
    }

    /**
     * The {@code camera_keep_screen_on} key, its default, and that it survives the store. Default
     * on is the decision (2026-09-13): D76 costs a user a dead capture, while the switch costs a
     * display that stays on for as long as their own VM is using the camera.
     */
    @Test
    public void theKeepScreenOnKeyRoundTripsThroughTheStoreAndDefaultsOn() {
        assertEquals("camera_keep_screen_on", VpuConfig.KEY_CAMERA_KEEP_SCREEN_ON);
        // Every VM saved before this build, and every VM the creation defaults produce: on.
        var fresh = VMConfig.createWithCustomizeDefaults(null).item;
        assertTrue(VpuConfig.isCameraKeepScreenOn(fresh));
        for (boolean stored : new boolean[]{false, true}) {
            var item = VMConfig.createWithCustomizeDefaults(null).item;
            VpuConfig.setCameraKeepScreenOn(item, stored);
            var reloaded = DataItem.newObject(new HashMap<>(item.asObject()));
            assertEquals(stored,
                reloaded.optBoolean(VpuConfig.KEY_CAMERA_KEEP_SCREEN_ON, !stored));
            assertEquals(stored, VpuConfig.isCameraKeepScreenOn(reloaded));
        }
        // It is not the VPU switch and does not touch it: a VM can keep the screen for its camera
        // with the codec devices off, and turning it off takes nothing else away.
        var item = VMConfig.createWithCustomizeDefaults(null).item;
        VpuConfig.setEnabled(item, true);
        VpuConfig.setCameraKeepScreenOn(item, false);
        assertTrue(VpuConfig.mediaDevicesAttached(item));
        assertTrue(VpuConfig.codecDevicesAttached(item));
        assertEquals(VpuConfig.DEFAULT_HOST_POOL_MB, (int) VpuConfig.hostPoolMbFor(item));
    }
}
