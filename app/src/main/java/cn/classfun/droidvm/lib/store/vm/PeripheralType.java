// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import android.content.pm.ServiceInfo;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.enums.StringEnum;

/**
 * Kind of virtual peripheral attached to a VM -- one entry here is one device the guest sees.
 *
 * <p>The list deliberately names hardware rather than roles. An earlier version offered
 * "Speaker" and "Microphone", which reads well but does not survive contact with the devices:
 * a virtio-snd card is one direction with one host endpoint, while an Intel HDA codec is a
 * single card carrying both. Anything that maps roles onto devices has to guess, and the guess
 * is wrong for one of the two. Naming the device and putting the role inside it keeps the UI
 * and the command line the same shape.</p>
 */
public enum PeripheralType implements StringEnum {
    /**
     * virtio-snd, one PCM direction per device. Served by an unprivileged vhost-user helper.
     *
     * <p>Carries {@code mediaPlayback}: the snd backend is re-exec'd under the app's uid, and
     * Android 17 mutes playback from an app-uid process that does not hold the platform's
     * foreground-audio capability once the app is in the background.</p>
     */
    VIRTIO_SOUND(R.string.edit_vm_peripheral_type_virtio_sound, R.drawable.ic_speaker, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK),
    /**
     * Intel HD Audio codec: one card, playback and capture together. Present so the model is
     * honest about what a guest could have -- Windows has an in-box driver for it, which
     * virtio-snd does not -- but crosvm emulates no HDA controller, so nothing can serve it yet.
     */
    INTEL_HDA(R.string.edit_vm_peripheral_type_intel_hda, R.drawable.ic_microphone, false, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE),
    /**
     * virtio-media capture device: one host camera, seen by the guest as one {@code /dev/videoX}.
     *
     * <p>One entry is one camera, unlike the sound card above. That is the driver's shape rather
     * than a UI choice: a virtio-media device registers exactly one {@code video_device} whose
     * capabilities come from a single config word, so a second camera is a second device. A VM
     * that wants front and back carries two of these.</p>
     *
     * <p>Available: the daemon builds a {@code --virtio-media kind=camera} device with the app's
     * uid on it, and a VM carrying one raises the camera foreground service for as long as it is
     * not stopped. A crosvm without the device leaves the row out and says so.</p>
     *
     * <p>Needs the VPU: it is a virtio-media device, so it exists only on a VM whose video
     * acceleration switch is on. See {@link #needsVpu()}. The emulated USB camera, which needs
     * no VPU, is {@link #USB_CAMERA}.</p>
     */
    VIRTIO_CAMERA(R.string.edit_vm_peripheral_type_virtio_camera, R.drawable.ic_camera, true, true, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA),
    /**
     * xHCI USB controller: the root the guest's USB devices hang off.
     *
     * <p>What is attached to it is not stored here. Host devices arrive through the app-global
     * automatic attach rules, which name this controller as their target -- which VM gets a
     * device when two of them want it is a property of the rules, and a per-VM list has nowhere
     * to say it.</p>
     *
     * <p>Appended last on purpose: the ordinal is used as a transient menu item id when a
     * peripheral is added, and storage is by {@code name()}, so appending is the only position
     * that leaves every stored config reading as what it says.</p>
     */
    XHCI_USB(R.string.edit_vm_peripheral_type_xhci, R.drawable.ic_usb, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE),
    /**
     * crosvm's virtio-input motion device: an accelerometer and a gyroscope fed from the phone's
     * own sensors. One per VM -- crosvm has one such device -- with a switch for whether a console
     * turns the readings into the frame of the picture it shows ({@link MotionSensors}).
     *
     * <p>Emitted by the backend's motion-sensor step rather than the peripheral loop, because on
     * a virtio-mmio VM its place among the input devices fixes the guest addresses. Appended last,
     * for the ordinal reason {@link #XHCI_USB} gives.</p>
     */
    VIRTIO_GYROSCOPE(R.string.edit_vm_peripheral_type_virtio_gyroscope, R.drawable.ic_screen_rotation, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE),
    /**
     * A GNSS receiver: a named virtio-console port streaming NMEA ({@link Gnss}), fed with the
     * phone's GNSS receiver or its location ({@link GnssSource}). One per VM.
     *
     * <p>Typed {@code location}: the phone's location reaches the app's uid only while it holds
     * location as a foreground capability, which the running VM's foreground service supplies.
     * Appended last, for the ordinal reason {@link #XHCI_USB} gives.</p>
     */
    VIRTIO_GNSS(R.string.edit_vm_peripheral_type_virtio_gnss, R.drawable.ic_location, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION),
    /**
     * A vibrator: crosvm's {@code --input vibrator}, a virtio-input device declaring force feedback
     * (FF_RUMBLE) whose rumble the daemon plays on the phone's motor ({@code daemon/input/host_vibrator},
     * through the vibrator HAL as root). One per VM, and only with a screen exported: its socket
     * rides the console's input bridge. Needs no foreground service. Appended last, for the ordinal
     * reason {@link #XHCI_USB} gives.
     */
    VIRTIO_VIBRATOR(R.string.edit_vm_peripheral_type_virtio_vibrator, R.drawable.ic_vibration, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE),
    /**
     * USB camera: one host camera, seen by the guest as one USB video device.
     *
     * <p>One entry is one camera, unlike the sound card above. That is the device's shape rather
     * than a UI choice: an emulated camera is a USB device with one video function, so a second
     * camera is a second device. A VM that wants front and back carries two of these.</p>
     *
     * <p>The guest sees an emulated USB camera (UVC 1.1, MJPEG): the one class Windows, Linux
     * and macOS all carry a driver for, so nothing has to be installed in the guest. crosvm
     * attaches it to its xHCI controller ({@code --uvc-camera}) and streams the host camera named
     * by the row's {@code host_device} -- the platform camera id, or empty for "the one at this
     * row's position". Two of these are two USB devices. Only a crosvm built with the UVC backend
     * has the flag; the daemon leaves the row out, and says so, on one that does not.</p>
     *
     * <p>Typed {@code camera} for the reason {@link #VIRTIO_CAMERA} is. Appended last, for the
     * ordinal reason {@link #XHCI_USB} gives.</p>
     */
    USB_CAMERA(R.string.edit_vm_peripheral_type_usb_camera, R.drawable.ic_camera, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA),
    /**
     * A battery: crosvm's goldfish battery ({@code --battery type=goldfish}), which mirrors the
     * phone's own (charge level, charging, health) to the guest. One per VM. Linux has a driver
     * for it in the kernel (goldfish_battery); the UniXNU guests' DroidVMBattery publishes it as
     * the system's power source. A device of its own rather than part of the screen or the
     * sensors, so a guest that has no use for it (Windows has no driver) simply goes without.
     * Appended last, for the ordinal reason {@link #XHCI_USB} gives.
     */
    GOLDFISH_BATTERY(R.string.edit_vm_peripheral_type_goldfish_battery, R.drawable.ic_battery, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE),
    SCREEN_ROTATION(R.string.edit_vm_peripheral_type_screen_rotation, R.drawable.ic_rotate, true, false, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE);

    private final @StringRes int titleId;
    private final @DrawableRes int iconId;
    private final boolean available;
    private final boolean needsVpu;
    private final int foregroundServiceType;

    PeripheralType(@StringRes int titleId, @DrawableRes int iconId, boolean available,
                   boolean needsVpu, int foregroundServiceType) {
        this.titleId = titleId;
        this.iconId = iconId;
        this.available = available;
        this.needsVpu = needsVpu;
        this.foregroundServiceType = foregroundServiceType;
    }

    @Override
    public int getStringId() {
        return titleId;
    }

    @DrawableRes
    public int getIconId() {
        return iconId;
    }

    /** False when nothing on the host can serve this device yet; the UI says so and the
     *  backends skip it rather than starting a VM that lies about its hardware. */
    public boolean isAvailable() {
        return available;
    }

    /**
     * Whether this device is carried by the VM's virtio-media transport, and so exists only
     * while that VM's video-acceleration switch is on.
     *
     * <p>A virtio-media camera is not a device beside the VPU, it is a device <em>of</em> it: the
     * same {@code --virtio-media} transport, out of the same {@code media_host} pool, which crosvm
     * only creates when the pool is there. One switch decides both, so on Gunyah there is no
     * configuration in which a row is attached and the memory it needs is not.</p>
     *
     * <p>The same rule on every hypervisor, and that is a choice rather than an oversight. Only
     * Gunyah refuses the device without the pool; on KVM and GenieZone no pools are passed at
     * all and crosvm would fall back to a PCI shm BAR, so the switch is not technically required
     * there. It still decides, because one rule someone can hold in their head is worth more
     * than a per-hypervisor one whose edges are invisible from the editor -- and the daemon
     * attaches the device on Gunyah only, since the BAR fallback is a path nothing has run.</p>
     *
     * <p>Three readers, one rule: the daemon skips such a row on a VM with the switch off, its
     * foreground-service rule does not count it, and the editor turns the switch on when one is
     * added.</p>
     */
    public boolean needsVpu() {
        return needsVpu;
    }

    /**
     * Whether a row of this type on {@code config} is a device the VM gets, as far as the stored
     * config can say: can anything on the host serve this type at all ({@link #isAvailable}),
     * and if it rides the virtio-media transport ({@link #needsVpu}), does this VM have it
     * ({@link VpuConfig#mediaDevicesAttached}). The daemon adds what only the launch knows -- the
     * hypervisor, the app uid and what the installed crosvm takes.
     */
    public boolean isAttachedTo(@NonNull DataItem config) {
        return isAvailable() && (!needsVpu() || VpuConfig.mediaDevicesAttached(config));
    }

    /**
     * Whether a running VM carrying this device needs the app to hold a foreground service.
     *
     * <p>Some host APIs are only open to a uid the platform considers foreground, and the state
     * is a property of the <em>uid</em>, not of the process that calls: crosvm is forked by the
     * root daemon and ActivityManager does not know it exists, so nothing it does can put its uid
     * in that state. Only a process ActivityManager manages -- the app's own -- can, and a
     * foreground service is how it does so without a visible activity.</p>
     *
     * <p>Camera is the first such device: {@code CAMERA} is a foreground-only runtime permission,
     * so AppOps resolves it to MODE_IGNORED unless the uid carries
     * {@code PROCESS_CAPABILITY_FOREGROUND_CAMERA}, which comes from a foreground service typed
     * {@code camera}. Microphone works the same way, through
     * {@code PROCESS_CAPABILITY_FOREGROUND_MICROPHONE}, and will want a type here once anyone
     * checks whether guest capture survives the app going background.</p>
     *
     * <p>A type rather than a yes/no, because a foreground service has to declare which kind it
     * is and the two above need different ones -- a boolean would leave the service guessing.
     * Naming the type here is still the whole switch: nothing else tests for a device kind, and
     * the service unions the types of whatever is running.</p>
     */
    public int getForegroundServiceType() {
        return foregroundServiceType;
    }

    /** Convenience for the common question; the type is the source of truth. */
    public boolean needsForegroundService() {
        return foregroundServiceType != ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE;
    }

    /** The service types {@code types} need together, or 0 when none do. */
    public static int foregroundServiceTypesOf(@NonNull Iterable<PeripheralType> types) {
        int mask = ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE;
        for (var type : types) mask |= type.getForegroundServiceType();
        return mask;
    }
}
