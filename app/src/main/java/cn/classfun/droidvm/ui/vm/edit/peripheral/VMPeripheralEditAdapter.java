// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.edit.peripheral;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Vibrator;
import android.view.Menu;
import android.view.View;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.data.HostAudioDevices;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.data.HostCameraDevices;
import cn.classfun.droidvm.lib.store.enums.EnumPicker.EnumPickerChanged;
import cn.classfun.droidvm.lib.store.vm.Gnss;
import cn.classfun.droidvm.lib.store.vm.GnssSource;
import cn.classfun.droidvm.lib.store.vm.PeripheralType;
import cn.classfun.droidvm.lib.store.vm.SoundBuffer;
import cn.classfun.droidvm.lib.store.vm.SoundMode;
import cn.classfun.droidvm.lib.store.vm.SoundPurpose;
import cn.classfun.droidvm.lib.store.vm.SoundUnderrun;
import cn.classfun.droidvm.lib.store.vm.VMBackend;
import cn.classfun.droidvm.lib.store.vm.VMPeripheralConfig;
import cn.classfun.droidvm.lib.store.vm.VMXhciConfig;
import cn.classfun.droidvm.lib.ui.MenuDialogBuilder;
import cn.classfun.droidvm.ui.usb.UsbHostDeviceInfo;
import cn.classfun.droidvm.ui.usb.UsbRuleLayer;
import cn.classfun.droidvm.ui.usb.UsbClasses;
import cn.classfun.droidvm.ui.usb.UsbRuleEditDialog;
import cn.classfun.droidvm.ui.usb.UsbRuleZoneDialog;
import cn.classfun.droidvm.ui.vm.edit.peripheral.XhciBindingDiff.Row;
import cn.classfun.droidvm.ui.widgets.container.CardItemAdapter;

/**
 * The peripheral list's rows. The + button asks which device first, because the device decides
 * what the rest of the row means -- a virtio-snd card carries a list of endpoints grouped by
 * direction, an Intel HDA codec carries exactly one of each -- so the row shows one field group
 * or the other rather than a lowest common denominator.
 *
 * <p>Host endpoints come from what the phone reports right now ({@link HostAudioDevices}); the
 * row stores the stable descriptor, not the live id, and says so when the stored device is not
 * currently connected.</p>
 */
public final class VMPeripheralEditAdapter extends CardItemAdapter<VMPeripheralEditViewHolder> {
    /**
     * Endpoints one card may carry in one direction. The guest driver registers this many
     * subdevices per direction and ignores the rest, so offering more would offer endpoints that
     * never appear in the guest.
     */
    private static final int MAX_PER_DIRECTION = 4;

    /**
     * What an xHCI card needs and its row cannot hold: the bindings, which are not VM config at
     * all but a view of the app-global attach rules; the host devices they are described
     * against; the backend, which decides whether the crosvm limits apply; and the minting of a
     * controller id, which needs the VM-wide counter the tab carries.
     */
    interface XhciHost {
        @NonNull
        XhciBindingStore bindings();

        @NonNull
        List<UsbHostDeviceInfo> hostDevices();

        @NonNull
        VMBackend backend();

        /**
         * Whether the app-wide master switch is on. Off means the rows below are saved and then
         * ignored at boot, which is worth saying on the card that shows them.
         */
        boolean usbPassthroughEnabled();

        /** A new controller entry, id minted and counter bumped. */
        @NonNull
        DataItem createController();
    }

    /** Asks for RECORD_AUDIO before a capture-capable device is added; set by the tab. */
    private Consumer<Runnable> micPermissionGate;
    /** Asks for CAMERA before a camera device is added, and drops the add if refused. */
    private Consumer<Runnable> cameraPermissionGate;
    /** Asks for location before a GNSS receiver is added, and drops the add if refused. */
    private Consumer<Runnable> locationPermissionGate;
    /** Told after a row that only works with the VPU on is added; set by the tab. */
    private Runnable onVpuPeripheralAdded;
    // What the phone reported last time we looked, so binding a row is not a binder call each
    // time it scrolls past. Dropped by refreshHostDevices().
    private List<HostAudioDevices.Entry> outputCache;
    private List<HostAudioDevices.Entry> inputCache;
    private XhciHost xhciHost;
    // True while onBindViewHolder is programmatically setting view values. A port picker fires
    // its value-changed listener from inside configure(), and on a recycled row that is still
    // the PREVIOUS bind's listener -- which would write this row's port count into whatever the
    // last one was. Same idiom as VMSerialEditAdapter.
    private boolean updatingViews = false;

    public VMPeripheralEditAdapter(@NonNull Context context) {
        super(context);
    }

    public void setMicPermissionGate(@Nullable Consumer<Runnable> gate) {
        this.micPermissionGate = gate;
    }

    public void setCameraPermissionGate(@Nullable Consumer<Runnable> gate) {
        this.cameraPermissionGate = gate;
    }

    public void setLocationPermissionGate(@Nullable Consumer<Runnable> gate) {
        this.locationPermissionGate = gate;
    }

    /**
     * Called once a {@link PeripheralType#needsVpu()} row has been added, so the tab can make
     * sure the VM it is being added to actually attaches it -- the graphics tab's VPU switch.
     * The adapter owns rows, not the rest of the config, so it says what happened rather than
     * reaching across.
     */
    public void setOnVpuPeripheralAdded(@Nullable Runnable listener) {
        this.onVpuPeripheralAdded = listener;
    }

    void setXhciHost(@Nullable XhciHost host) {
        this.xhciHost = host;
    }

    @NonNull
    @Override
    protected VMPeripheralEditViewHolder createViewHolderInstance(@NonNull View view) {
        return new VMPeripheralEditViewHolder(view);
    }

    @Override
    protected int getLayoutRes() {
        return R.layout.item_vm_peripheral_edit;
    }

    @Override
    public void onAddRequested(@NonNull View anchor) {
        // Built from the enum rather than a menu resource, so a new device kind shows up here
        // the moment it is added to PeripheralType.
        var menu = new PopupMenu(context, null).getMenu();
        for (var type : PeripheralType.values()) {
            if (type == PeripheralType.SCREEN_ROTATION && (hasType(type)
                || (xhciHost != null && xhciHost.backend() == VMBackend.QEMU))) continue;
            var item = menu.add(Menu.NONE, type.ordinal(), type.ordinal(),
                type.getDisplayString(context));
            item.setIcon(type.getIconId());
        }
        new MenuDialogBuilder(context)
            .setTitle(R.string.edit_vm_peripheral_add_title)
            .setMenu(menu)
            .setListener(item -> {
                addPeripheral(PeripheralType.values()[item.getItemId()]);
                return true;
            })
            .show();
    }

    private void addPeripheral(@NonNull PeripheralType type) {
        Runnable add = () -> {
            if (type == PeripheralType.VIRTIO_SOUND) {
                // Keep manually added cards identical to the one a new VM starts with.
                appendItem(VMPeripheralConfig.createDefaultVirtioSound().item);
                return;
            }
            if (type == PeripheralType.VIRTIO_GYROSCOPE) {
                // crosvm has one motion device; a second row would be a device that never exists.
                if (hasGyroscope()) {
                    Toast.makeText(context, R.string.edit_vm_peripheral_gyroscope_once,
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                appendItem(VMPeripheralConfig.createDefaultGyroscope().item);
                return;
            }
            if (type == PeripheralType.SCREEN_ROTATION) {
                if (hasType(type)) return;
                var config = new VMPeripheralConfig(DataItem.newObject());
                config.setType(type);
                appendItem(config.item);
                return;
            }
            if (type == PeripheralType.GOLDFISH_BATTERY) {
                // One per VM: crosvm has one battery device, and the phone one battery to mirror.
                if (hasType(PeripheralType.GOLDFISH_BATTERY)) {
                    Toast.makeText(context, R.string.edit_vm_peripheral_battery_once,
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                var config = new VMPeripheralConfig(DataItem.newObject());
                config.setType(type);
                appendItem(config.item);
                return;
            }
            if (type == PeripheralType.VIRTIO_VIBRATOR) {
                // One per VM: the phone has one motor, and the guest one device to drive it.
                if (hasType(PeripheralType.VIRTIO_VIBRATOR)) {
                    Toast.makeText(context, R.string.edit_vm_peripheral_vibrator_once,
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                var config = new VMPeripheralConfig(DataItem.newObject());
                config.setType(type);
                appendItem(config.item);
                return;
            }
            if (type == PeripheralType.VIRTIO_GNSS) {
                // One receiver per VM: the guest has one port of that name.
                if (hasType(PeripheralType.VIRTIO_GNSS)) {
                    Toast.makeText(context, R.string.edit_vm_peripheral_gnss_once,
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                appendItem(VMPeripheralConfig.createDefaultGnss().item);
                return;
            }
            if (type == PeripheralType.XHCI_USB) {
                // Through the tab, because minting the id is also what moves the VM's counter
                // past it: a controller that handed itself one could hand out the same id twice.
                if (xhciHost == null) return;
                var entry = xhciHost.createController();
                xhciHost.bindings().addController(
                    new VMPeripheralConfig(entry).getControllerId());
                appendItem(entry);
                return;
            }
            var config = new VMPeripheralConfig(DataItem.newObject());
            config.setType(type);
            appendItem(config.item);
            // A virtio-media camera is attached only while the VM's VPU switch is on, and adding
            // one while it is off would write a row that is skipped at boot. The tab turns the
            // switch on and says so.
            if (type.needsVpu() && onVpuPeripheralAdded != null) onVpuPeripheralAdded.run();
        };
        // A camera is gated on consent rather than merely asking for it: without the grant the
        // device could be listed but never opened, so adding one anyway would write a config that
        // is guaranteed to disappoint.
        if (type == PeripheralType.VIRTIO_CAMERA || type == PeripheralType.USB_CAMERA) {
            if (cameraPermissionGate != null) cameraPermissionGate.accept(add);
            else add.run();
            return;
        }
        // The same for a GNSS receiver, on location: without it the receiver never has a fix.
        if (type == PeripheralType.VIRTIO_GNSS) {
            if (locationPermissionGate != null) locationPermissionGate.accept(add);
            else add.run();
            return;
        }
        // Anything that can capture needs the host mic permission asked for, and the two sound
        // kinds both start with a microphone on them. A USB controller captures nothing itself
        // -- what hangs off it is the host's device, already the host's to grant -- and the motion
        // sensors read the phone's sensors and the vibrator only plays on its motor, neither of
        // which needs a permission.
        if (type != PeripheralType.SCREEN_ROTATION && type != PeripheralType.XHCI_USB && type != PeripheralType.VIRTIO_GYROSCOPE
            && type != PeripheralType.VIRTIO_VIBRATOR && type != PeripheralType.GOLDFISH_BATTERY
            && micPermissionGate != null) {
            micPermissionGate.accept(add);
            return;
        }
        add.run();
    }

    @Override
    public void onBindViewHolder(@NonNull VMPeripheralEditViewHolder holder, int position) {
        var peripheral = new VMPeripheralConfig(items.get(position));
        var type = peripheral.getType();
        holder.ivIcon.setImageResource(type.getIconId());
        holder.tvType.setText(type.getDisplayString(context));
        holder.tvUnavailable.setVisibility(type.isAvailable() ? GONE : VISIBLE);

        holder.groupVirtioSound.setVisibility(type == PeripheralType.VIRTIO_SOUND ? VISIBLE : GONE);
        holder.groupIntelHda.setVisibility(type == PeripheralType.INTEL_HDA ? VISIBLE : GONE);
        holder.groupVirtioCamera.setVisibility(
            type == PeripheralType.VIRTIO_CAMERA || type == PeripheralType.USB_CAMERA ? VISIBLE : GONE);
        holder.groupXhci.setVisibility(type == PeripheralType.XHCI_USB ? VISIBLE : GONE);
        holder.groupVirtioGyroscope.setVisibility(
            type == PeripheralType.VIRTIO_GYROSCOPE ? VISIBLE : GONE);
        holder.groupVirtioGnss.setVisibility(type == PeripheralType.VIRTIO_GNSS ? VISIBLE : GONE);
        // The one-line note under a device with no settings: the vibrator's, and the battery's.
        holder.tvVibratorNote.setVisibility(type == PeripheralType.VIRTIO_VIBRATOR
            || type == PeripheralType.GOLDFISH_BATTERY ? VISIBLE : GONE);

        switch (type) {
            case VIRTIO_SOUND:
                bindVirtioSound(holder, peripheral);
                break;
            case INTEL_HDA:
                bindIntelHda(holder, peripheral);
                break;
            case VIRTIO_CAMERA:
            case USB_CAMERA:
                bindVirtioCamera(holder, peripheral);
                break;
            case XHCI_USB:
                bindXhci(holder, peripheral, position);
                break;
            case VIRTIO_GYROSCOPE:
                bindGyroscope(holder, peripheral);
                break;
            case VIRTIO_GNSS:
                bindGnss(holder, peripheral);
                break;
            case VIRTIO_VIBRATOR:
                holder.tvWarning.setVisibility(GONE);
                var motor = context.getSystemService(Vibrator.class);
                holder.tvVibratorNote.setText(motor != null && motor.hasVibrator()
                    ? R.string.edit_vm_vibrator_note : R.string.edit_vm_vibrator_note_none);
                break;
            case SCREEN_ROTATION:
                holder.tvWarning.setVisibility(GONE);
                break;
            case GOLDFISH_BATTERY:
                holder.tvWarning.setVisibility(GONE);
                holder.tvVibratorNote.setText(R.string.edit_vm_battery_note);
                break;
        }

        holder.btnDelete.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            // A controller's bindings go with it: they name a controller that will not exist
            // after this save, and nothing else can reach them once the card is gone.
            var gone = new VMPeripheralConfig(items.get(pos));
            if (gone.getType() == PeripheralType.XHCI_USB && xhciHost != null)
                xhciHost.bindings().removeController(gone.getControllerId());
            removeItem(pos);
        });
    }

    private void bindVirtioSound(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral
    ) {
        // Shared by every endpoint on the card: they describe the device's queues rather than any
        // one endpoint, so there is one of each per card and not one per endpoint.
        holder.btnBuffer.configure(SoundBuffer.class, peripheral.getBuffer());
        holder.btnBuffer.setOnValueChangedListener((oldVal, newVal) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION)
                new VMPeripheralConfig(items.get(pos)).setBuffer((SoundBuffer) newVal);
        });

        // Underruns are a playback failure: the guest was late with a period and the endpoint has
        // nothing to play, so something has to be played instead. Capture fails the other way
        // round -- the host recorded audio and the guest left nowhere to put it -- and there is no
        // equivalent choice to offer, because audio the microphone did not hear cannot be
        // invented. A card with no playback endpoint has nothing to decide.
        boolean anyOutput = false;
        for (var endpoint : peripheral.getEndpoints()) {
            if (!endpoint.getMode().isInput()) anyOutput = true;
        }
        holder.btnUnderrun.setVisibility(anyOutput ? VISIBLE : GONE);
        holder.btnUnderrun.configure(SoundUnderrun.class, peripheral.getUnderrun());
        holder.btnUnderrun.setOnValueChangedListener((oldVal, newVal) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION)
                new VMPeripheralConfig(items.get(pos)).setUnderrun((SoundUnderrun) newVal);
        });

        // Playback above the rule, capture below. A card with neither is legal and starts a card
        // with no streams, which is why both groups go down to nothing.
        bindEndpointGroup(holder, peripheral, SoundMode.SPEAKER, holder.soundOutEndpoints);
        bindEndpointGroup(holder, peripheral, SoundMode.MICROPHONE, holder.soundInEndpoints);

        // One button for both directions, which then asks which one. A row's direction cannot be
        // changed afterwards, so this is the only place the question is asked.
        boolean anyRoom = false;
        for (var mode : SoundMode.values())
            if (countOf(peripheral, mode) < MAX_PER_DIRECTION) anyRoom = true;
        holder.btnAddEndpoint.setEnabled(anyRoom);
        holder.btnAddEndpoint.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            askDirectionAndAdd(new VMPeripheralConfig(items.get(pos)), pos);
        });
    }

    /**
     * Asks which direction to add, then adds it. A direction that is already full is left out of
     * the list rather than shown and refused.
     */
    private void askDirectionAndAdd(@NonNull VMPeripheralConfig peripheral, int pos) {
        var modes = new ArrayList<SoundMode>();
        var labels = new ArrayList<String>();
        for (var mode : SoundMode.values()) {
            if (countOf(peripheral, mode) >= MAX_PER_DIRECTION) continue;
            modes.add(mode);
            labels.add(context.getString(mode.getStringId()));
        }
        if (modes.isEmpty()) return;
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.edit_vm_sound_endpoint_add)
            .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                var mode = modes.get(which);
                Runnable append = () -> {
                    var endpoint = peripheral.addEndpoint();
                    endpoint.setMode(mode);
                    endpoint.setHostDevice(HostAudioDevices.SYSTEM_DEFAULT_KEY, "");
                    notifyItemChangedSafe(pos);
                };
                if (mode.isInput() && micPermissionGate != null) micPermissionGate.accept(append);
                else append.run();
            })
            .show();
    }

    /**
     * Rebuilds one direction's rows. There are a handful at most, so they are laid out directly.
     *
     * <p>Endpoints are stored as one list for the whole card, so a row's position in its group is
     * not its position in the config; the stored index is what the row's buttons carry.</p>
     */
    private void bindEndpointGroup(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral,
        @NonNull SoundMode mode, @NonNull LinearLayout container
    ) {
        container.removeAllViews();
        var inflater = LayoutInflater.from(container.getContext());
        var endpoints = peripheral.getEndpoints();
        boolean input = mode.isInput();

        for (int i = 0; i < endpoints.size(); i++) {
            var endpoint = endpoints.get(i);
            if (endpoint.getMode() != mode) continue;
            final int index = i;
            var row = inflater.inflate(R.layout.item_sound_endpoint, container, false);
            TextView tvMode = row.findViewById(R.id.tv_endpoint_mode);
            MaterialButton btnHost = row.findViewById(R.id.btn_peripheral_host);
            MaterialButton btnRemove = row.findViewById(R.id.btn_endpoint_remove);

            tvMode.setText(mode.getStringId());
            bindHostButton(holder, btnHost, endpoint.getHostDevice(), endpoint.getHostLabel(),
                input);
            btnHost.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                var cfg = new VMPeripheralConfig(items.get(pos));
                if (index >= cfg.getEndpoints().size()) return;
                var target = cfg.getEndpoints().get(index);
                showHostPicker(input, target.getHostDevice(), target.getHostLabel(),
                    (key, label) -> {
                        target.setHostDevice(key, label);
                        notifyItemChangedSafe(pos);
                    });
            });

            btnRemove.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                new VMPeripheralConfig(items.get(pos)).removeEndpoint(index);
                notifyItemChangedSafe(pos);
            });

            container.addView(row);
        }
    }

    private static int countOf(@NonNull VMPeripheralConfig peripheral, @NonNull SoundMode mode) {
        int n = 0;
        for (var endpoint : peripheral.getEndpoints())
            if (endpoint.getMode() == mode) n++;
        return n;
    }

    private void bindIntelHda(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral
    ) {
        bindHostButton(holder, holder.btnHdaOut, peripheral.getHostOutDevice(),
            peripheral.getHostOutLabel(), false);
        bindHostButton(holder, holder.btnHdaIn, peripheral.getHostInDevice(),
            peripheral.getHostInLabel(), true);
        holder.btnHdaOut.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            var cfg = new VMPeripheralConfig(items.get(pos));
            showHostPicker(false, cfg.getHostOutDevice(), cfg.getHostOutLabel(), (key, label) -> {
                cfg.setHostOutDevice(key, label);
                notifyItemChangedSafe(pos);
            });
        });
        holder.btnHdaIn.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            var cfg = new VMPeripheralConfig(items.get(pos));
            showHostPicker(true, cfg.getHostInDevice(), cfg.getHostInLabel(), (key, label) -> {
                cfg.setHostInDevice(key, label);
                notifyItemChangedSafe(pos);
            });
        });
    }

    private void bindVirtioCamera(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral
    ) {
        var key = peripheral.getHostDevice();
        holder.btnCameraDevice.setText(
            HostCameraDevices.labelOf(context, key, peripheral.getHostLabel()));
        // Same warning as an audio endpoint that is unplugged: a config carried over from another
        // phone can name a camera this one does not have.
        boolean missing = !key.isEmpty() && !hasCamera(key);
        holder.tvWarning.setVisibility(missing ? VISIBLE : GONE);
        if (missing) holder.tvWarning.setText(R.string.edit_vm_peripheral_camera_missing);
        holder.btnCameraDevice.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            var cfg = new VMPeripheralConfig(items.get(pos));
            showCameraPicker(cfg.getHostDevice(), cfg.getHostLabel(), (chosen, label) -> {
                cfg.setHostDevice(chosen, label);
                notifyItemChangedSafe(pos);
            });
        });
    }

    private void bindGyroscope(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral
    ) {
        // The card's shared warning line belongs to the host-endpoint cards.
        holder.tvWarning.setVisibility(GONE);
        // Detached first: a recycled row would otherwise write this row's value into the last one.
        holder.swGyroscopeCorrect.setOnCheckedChangeListener(null);
        holder.swGyroscopeCorrect.setChecked(peripheral.getCorrect());
        holder.swGyroscopeCorrect.setOnCheckedChangeListener((button, checked) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            new VMPeripheralConfig(items.get(pos)).setCorrect(checked);
        });
        holder.swGyroscopeMagnetometer.setOnCheckedChangeListener(null);
        holder.swGyroscopeMagnetometer.setChecked(peripheral.getMagnetometer());
        holder.swGyroscopeMagnetometer.setOnCheckedChangeListener((button, checked) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            new VMPeripheralConfig(items.get(pos)).setMagnetometer(checked);
        });
    }

    private boolean hasGyroscope() {
        return hasType(PeripheralType.VIRTIO_GYROSCOPE);
    }

    private boolean hasType(@NonNull PeripheralType type) {
        for (int i = 0; i < items.size(); i++)
            if (new VMPeripheralConfig(items.get(i)).getType() == type) return true;
        return false;
    }

    /** What [source] comes to on this phone, said on the card. */
    private int gnssNoteFor(@NonNull GnssSource source) {
        boolean receiver = Gnss.hostHasReceiver(context);
        var resolved = source.resolve(receiver);
        return resolved == GnssSource.AUTO ? R.string.edit_vm_gnss_note_auto
            : resolved == GnssSource.RECEIVER ? R.string.edit_vm_gnss_note_receiver
            : receiver ? R.string.edit_vm_gnss_note_location
            : R.string.edit_vm_gnss_note_no_receiver;
    }

    /**
     * The GNSS card: where the receiver's fixes come from, and whether they say they are
     * simulated. The note names what AUTO comes to on this phone, because "automatic" alone does
     * not say whether the guest gets the sky or only a position.
     */
    private void bindGnss(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral
    ) {
        holder.tvWarning.setVisibility(GONE);
        // Detached first: configure() fires the listener, and on a recycled row that is the last
        // bind's -- it would write this row's value into another and touch the list mid-layout.
        holder.btnGnssSource.setOnValueChangedListener((EnumPickerChanged<Enum<?>>) null);
        holder.btnGnssSource.configure(GnssSource.class, peripheral.getGnssSource());
        holder.tvGnssNote.setText(gnssNoteFor(peripheral.getGnssSource()));
        holder.btnGnssSource.setOnValueChangedListener((oldVal, newVal) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            new VMPeripheralConfig(items.get(pos)).setGnssSource((GnssSource) newVal);
            holder.tvGnssNote.setText(gnssNoteFor((GnssSource) newVal));
        });
        holder.swGnssSimulated.setOnCheckedChangeListener(null);
        holder.swGnssSimulated.setChecked(peripheral.getGnssMarkSimulated());
        holder.swGnssSimulated.setOnCheckedChangeListener((button, checked) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            new VMPeripheralConfig(items.get(pos)).setGnssMarkSimulated(checked);
        });
    }

    /**
     * The controller card: which controller it is, what the rules bind to it, and how many root
     * ports it offers.
     *
     * <p>The four zones are not this VM's config. They are the app-global attach rules seen
     * through this controller, loaded once when the editor opened and pushed as a diff when it
     * saves -- so the rows survive the global rules page being open at the same time. Everything
     * here edits the working copy the tab holds; nothing reaches the daemon until save.</p>
     */
    private void bindXhci(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral,
        int position
    ) {
        // The card's shared warning line belongs to the host-endpoint cards, and a recycled row
        // would otherwise arrive here still showing the last one's.
        holder.tvWarning.setVisibility(GONE);
        var controllerId = peripheral.getControllerId();
        // Only worth saying when there is more than one: that is the only case where a rule
        // below could have meant the other card.
        boolean named = !controllerId.isEmpty() && countControllers() > 1;
        holder.tvXhciId.setVisibility(named ? VISIBLE : GONE);
        holder.tvXhciId.setText(controllerId);

        // The first controller's only: it is the one that carries the keyboard and mouse.
        int usbInput = controllerIndexOf(position) == 0 ? VISIBLE : GONE;
        holder.cbXhciUsbInput.setVisibility(usbInput);
        holder.tvXhciUsbInputNote.setVisibility(usbInput);
        holder.cbXhciUsbInput.setOnCheckedChangeListener(null);
        holder.cbXhciUsbInput.setChecked(peripheral.getUsbInput());
        holder.cbXhciUsbInput.setOnCheckedChangeListener((button, checked) -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            new VMPeripheralConfig(items.get(pos)).setUsbInput(checked);
        });

        boolean loaded = xhciHost != null && xhciHost.bindings().isLoaded();
        holder.tvXhciNote.setText(loaded
            ? R.string.edit_vm_xhci_rules_note : R.string.usb_rules_daemon_unavailable);
        // Only once the rules were actually read: a page that never got an answer does not know
        // the switch is off, and saying so would be a warning made up out of a failed request.
        holder.tvXhciPassthroughOff.setVisibility(
            loaded && !xhciHost.usbPassthroughEnabled() ? VISIBLE : GONE);
        // Nothing to pick from and nowhere to save it to: an unreachable daemon leaves the zones
        // empty rather than letting the page write rules it cannot push.
        holder.btnXhciAdd.setEnabled(loaded && !controllerId.isEmpty());

        int exactRows = bindZone(holder, controllerId, UsbRuleLayer.EXACT, holder.xhciZoneExact);
        int portRows = bindZone(holder, controllerId, UsbRuleLayer.PORT, holder.xhciZonePort);
        int deviceRows =
            bindZone(holder, controllerId, UsbRuleLayer.DEVICE, holder.xhciZoneDevice);
        int anyRows = bindZone(holder, controllerId, UsbRuleLayer.ANY, holder.xhciZoneAny);
        // A rule separates two layers that both have rows. Anything else -- a line above the
        // first row, below the last, or between two empty layers -- would divide nothing.
        holder.xhciDividerExact.setVisibility(
            exactRows > 0 && portRows + deviceRows + anyRows > 0 ? VISIBLE : GONE);
        holder.xhciDividerPort.setVisibility(
            portRows > 0 && deviceRows + anyRows > 0 ? VISIBLE : GONE);
        holder.xhciDividerDevice.setVisibility(
            deviceRows > 0 && anyRows > 0 ? VISIBLE : GONE);

        updatingViews = true;
        try {
            holder.btnUsb2Ports.configure(
                XhciPortCount.class, XhciPortCount.of(peripheral.getUsb2Ports()));
            holder.btnUsb3Ports.configure(
                XhciPortCount.class, XhciPortCount.of(peripheral.getUsb3Ports()));
        } finally {
            updatingViews = false;
        }
        holder.btnUsb2Ports.setOnValueChangedListener(
            (oldVal, newVal) -> onPortsPicked(holder, false, (XhciPortCount) newVal));
        holder.btnUsb3Ports.setOnValueChangedListener(
            (oldVal, newVal) -> onPortsPicked(holder, true, (XhciPortCount) newVal));

        holder.btnXhciAdd.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION || xhciHost == null) return;
            var id = new VMPeripheralConfig(items.get(pos)).getControllerId();
            if (id.isEmpty()) return;
            var store = xhciHost.bindings();
            // The zone, then the same edit dialog the rules page opens. No target is asked for
            // afterwards: a rule bound to this card has exactly one place to send a device, and
            // it is the controller the card is.
            UsbRuleZoneDialog.show(context, xhciHost.hostDevices(),
                (layer, deviceId, port, cls) -> {
                    store.add(id, layer, cls != null ? Row.ofClass(cls, null, id)
                        : new Row(deviceId, port, null, id));
                    notifyItemChangedSafe(holder.getBindingAdapterPosition());
                });
        });

        updateXhciWarnings(holder, peripheral, position);
    }

    /**
     * Rebuilds one zone's rows, the way a sound card rebuilds a direction.
     *
     * <p>A row is identified by its place in the zone rather than by what it says: two identical
     * rules in one layer are two rules, and removing one has to remove exactly one.</p>
     *
     * @return how many rows the zone ended up with, which is what decides the rules around it
     */
    private int bindZone(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull String controllerId,
        @NonNull UsbRuleLayer layer, @NonNull LinearLayout container
    ) {
        container.removeAllViews();
        if (xhciHost == null || controllerId.isEmpty()) return 0;
        var store = xhciHost.bindings();
        var rows = store.rows(controllerId, layer);
        var inflater = LayoutInflater.from(container.getContext());
        for (int i = 0; i < rows.size(); i++) {
            final int index = i;
            final var row = rows.get(i);
            var view = inflater.inflate(R.layout.item_xhci_binding, container, false);
            TextView label = view.findViewById(R.id.tv_xhci_binding_layer);
            MaterialButton value = view.findViewById(R.id.btn_xhci_binding);
            MaterialButton remove = view.findViewById(R.id.btn_xhci_binding_remove);
            // Which layer this rule is in, because the list it sits in no longer says so.
            label.setText(layer.titleRes);
            value.setText(rowLabel(layer, row));
            // Every row, the catch-all one included: it matches everything and so has nothing
            // to pick, but the dialog is still where deleting a rule lives.
            if (layer.hasClass) {
                // The class is the whole rule; the row's own button deletes it.
                value.setOnClickListener(v -> UsbClasses.pick(context, row.cls, cls -> {
                    store.replace(controllerId, layer, index, row.withClass(cls));
                    notifyItemChangedSafe(holder.getBindingAdapterPosition());
                }));
            } else value.setOnClickListener(v -> UsbRuleEditDialog.edit(context, layer,
                xhciHost.hostDevices(), row.id, row.port, new UsbRuleEditDialog.Listener() {
                    @Override
                    public void onConfirm(@Nullable String id, @Nullable String port) {
                        // An edit of the rule, not a new one: it keeps the place it had, which
                        // inside a zone is its priority.
                        store.replace(controllerId, layer, index,
                            row.edited(id, port, controllerId));
                        notifyItemChangedSafe(holder.getBindingAdapterPosition());
                    }

                    @Override
                    public void onDelete() {
                        store.remove(controllerId, layer, index);
                        notifyItemChangedSafe(holder.getBindingAdapterPosition());
                    }
                }));
            remove.setOnClickListener(v -> {
                store.remove(controllerId, layer, index);
                notifyItemChangedSafe(holder.getBindingAdapterPosition());
            });
            container.addView(view);
        }
        return rows.size();
    }

    /** What a bound rule is about, with the layer itself left to the label beside it. */
    @NonNull
    private String rowLabel(@NonNull UsbRuleLayer layer, @NonNull Row row) {
        var id = row.id == null ? "" : row.id;
        var port = row.port == null ? "" : row.port;
        switch (layer) {
            case EXACT:
                return context.getString(R.string.usb_rules_row_exact_fmt,
                    port, deviceName(id), id);
            case PORT:
                return context.getString(R.string.usb_rules_row_port_fmt, port);
            case DEVICE:
                return context.getString(R.string.usb_rules_row_device_fmt,
                    deviceName(id), id);
            case CLASS:
                return context.getString(R.string.usb_rules_match_class_fmt,
                    UsbClasses.label(context, row.cls));
            default:
                return context.getString(R.string.usb_rules_any_device);
        }
    }

    /** The name of the device with this id if it is plugged in now, the id itself if not. */
    @NonNull
    private String deviceName(@NonNull String id) {
        if (xhciHost != null)
            for (var device : xhciHost.hostDevices())
                if (device.id.equals(id)) return device.displayName(context);
        return context.getString(R.string.usb_rules_unknown_device, id);
    }

    private void onPortsPicked(
        @NonNull VMPeripheralEditViewHolder holder, boolean usb3, @NonNull XhciPortCount value
    ) {
        if (updatingViews) return;
        int pos = holder.getBindingAdapterPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        var peripheral = new VMPeripheralConfig(items.get(pos));
        // A recycled row's picker can still be carrying the previous bind's listener, and the
        // row under it may not be a controller at all any more.
        if (peripheral.getType() != PeripheralType.XHCI_USB) return;
        if (usb3) peripheral.setUsb3Ports(value.ports());
        else peripheral.setUsb2Ports(value.ports());
        // The warning, not the whole row: rebinding here would re-enter configure() and set the
        // picker from the value it just reported.
        updateXhciWarnings(holder, peripheral, pos);
    }

    /**
     * What this build will make of the card, said in red without refusing anything.
     *
     * <p>Both limits are crosvm's, and the backend is a pull rather than a push -- nothing tells
     * this tab that the picker in the General tab moved. It does not have to: reaching this card
     * means leaving that tab, and {@code onTabShown} rebinds the list on the way in.</p>
     */
    private void updateXhciWarnings(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull VMPeripheralConfig peripheral,
        int position
    ) {
        boolean crosvm = xhciHost != null && xhciHost.backend() == VMBackend.CROSVM;
        // The first controller in array order is the one crosvm emulates; the rest are skipped,
        // which is the same order the backend picks by.
        holder.tvXhciWarnMulti.setVisibility(
            crosvm && controllerIndexOf(position) > 0 ? VISIBLE : GONE);
        boolean odd = peripheral.getUsb2Ports() != VMXhciConfig.DEFAULT_PORTS
            || peripheral.getUsb3Ports() != VMXhciConfig.DEFAULT_PORTS;
        holder.tvXhciWarnPorts.setVisibility(crosvm && odd ? VISIBLE : GONE);
    }

    /** Where this card sits among the controllers alone, ignoring every other kind of row. */
    private int controllerIndexOf(int position) {
        int index = 0;
        for (int i = 0; i < position && i < items.size(); i++)
            if (new VMPeripheralConfig(items.get(i)).getType() == PeripheralType.XHCI_USB) index++;
        return index;
    }

    private int countControllers() {
        int count = 0;
        for (int i = 0; i < items.size(); i++)
            if (new VMPeripheralConfig(items.get(i)).getType() == PeripheralType.XHCI_USB) count++;
        return count;
    }

    private boolean hasCamera(@NonNull String key) {
        for (var entry : HostCameraDevices.list(context)) {
            if (entry.key.equals(key)) return true;
        }
        return false;
    }

    /**
     * One camera out of the host's list, plus "host default".
     *
     * <p>No second question after it, unlike the audio picker: a camera has no equivalent of an
     * audio stream's purpose -- what it is used for does not change which sensor is meant.</p>
     */
    private void showCameraPicker(
        @NonNull String current, @NonNull String storedLabel, @NonNull HostPicked onPicked
    ) {
        var keys = new ArrayList<String>();
        var labels = new ArrayList<String>();
        keys.add(HostCameraDevices.DEFAULT_KEY);
        labels.add(context.getString(R.string.host_camera_default));
        for (var entry : HostCameraDevices.list(context)) {
            keys.add(entry.key);
            labels.add(entry.label);
        }
        if (!current.isEmpty() && !keys.contains(current)) {
            keys.add(current);
            labels.add(context.getString(R.string.edit_vm_peripheral_host_missing_item,
                storedLabel.isEmpty() ? current : storedLabel));
        }
        int checked = Math.max(0, keys.indexOf(current));
        new MaterialAlertDialogBuilder(context)
            .setTitle(R.string.edit_vm_peripheral_host_camera)
            .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                dialog.dismiss();
                onPicked.onPicked(keys.get(which), which == 0 ? "" : labels.get(which));
            })
            .show();
    }

    /**
     * Names the chosen endpoint on the button, and says so when the config points at something
     * that is not plugged in or paired right now -- the VM still starts, on the host's own
     * routing.
     */
    private void bindHostButton(
        @NonNull VMPeripheralEditViewHolder holder, @NonNull MaterialButton button,
        @NonNull String key, @NonNull String storedLabel, boolean input
    ) {
        var device = HostAudioDevices.deviceOf(key);
        if (device.isEmpty() || HostAudioDevices.SYSTEM_DEFAULT_KEY.equals(device)) {
            button.setText(withPurpose(context.getString(R.string.edit_vm_peripheral_host_default),
                key, input));
            holder.tvWarning.setVisibility(GONE);
            return;
        }
        var live = findLive(input, device);
        var label = live != null ? live.label : storedLabel;
        button.setText(withPurpose(label.isEmpty() ? device : label, key, input));
        if (live == null) {
            holder.tvWarning.setText(R.string.edit_vm_peripheral_host_missing);
            holder.tvWarning.setVisibility(VISIBLE);
        }
    }

    /** Called with (stableKey, label) once the user picks. */
    private interface HostPicked {
        void onPicked(@NonNull String key, @NonNull String label);
    }

    /**
     * The endpoint's name with what it is used for after it, as {@code speaker (Media, Music)}.
     *
     * <p>The stored key is a machine-readable thing -- {@code BUILTIN_MIC|bottom#preset=voice_
     * communication} -- and showing it would be both long and in the wrong language. Every
     * attribute is an enumeration, so each value has a name worth reading; anything left at the
     * platform's default contributes nothing rather than the word "default", because a list of
     * defaults is noise.</p>
     */
    @NonNull
    private String withPurpose(@NonNull String name, @NonNull String key, boolean input) {
        var parts = new ArrayList<String>();
        for (var attribute : SoundPurpose.attributesFor(input)) {
            var value = HostAudioDevices.attrOf(key, attribute);
            if (value.isEmpty()) continue;
            var choice = SoundPurpose.find(attribute, value);
            // An unknown value is shown as it was stored: it came from somewhere, and hiding it
            // would make a setting that does nothing look like one that was never made.
            parts.add(choice != null ? context.getString(choice.titleId) : value);
        }
        return parts.isEmpty() ? name : fmt("%s (%s)", name, String.join(", ", parts));
    }

    private void showHostPicker(
        boolean input, @NonNull String current, @NonNull String storedLabel,
        @NonNull HostPicked onPicked
    ) {
        var keys = new ArrayList<String>();
        var labels = new ArrayList<String>();
        // The platform's own routing: what to pick when the VM should follow whatever the phone
        // is doing. Named rather than blank, so what gets stored is a device like any other.
        keys.add(HostAudioDevices.SYSTEM_DEFAULT_KEY);
        labels.add(context.getString(R.string.edit_vm_peripheral_host_default));
        for (var entry : liveDevices(input)) {
            keys.add(entry.key);
            labels.add(entry.label);
        }
        // Matched on the endpoint alone: what the stream is used for does not change which
        // device is meant, and comparing the whole key would make every configured purpose look
        // like a device that had gone missing.
        var currentDevice = HostAudioDevices.deviceOf(current);
        // A configured-but-absent device stays selectable so opening the picker cannot silently
        // drop it.
        if (!currentDevice.isEmpty() && !keys.contains(currentDevice)) {
            keys.add(currentDevice);
            labels.add(context.getString(R.string.edit_vm_peripheral_host_missing_item,
                storedLabel.isEmpty() ? currentDevice : storedLabel));
        }
        int checked = Math.max(0, keys.indexOf(currentDevice));
        DialogInterface.OnClickListener onClick = (dialog, which) -> {
            dialog.dismiss();
            // Then what it is for. Asked separately because it is a separate question: the same
            // microphone recorded for a call and for transcription is the same microphone, with
            // different processing.
            showPurposePicker(input, keys.get(which), which == 0 ? "" : labels.get(which),
                current, onPicked);
        };
        new MaterialAlertDialogBuilder(context)
            .setTitle(input
                ? R.string.edit_vm_peripheral_pick_input
                : R.string.edit_vm_peripheral_pick_output)
            .setSingleChoiceItems(labels.toArray(new String[0]), checked, onClick)
            .show();
    }

    /**
     * Asks what the stream is for, one attribute at a time, and hands back the whole key.
     *
     * <p>Only the values an ordinary application may ask for are offered. The rest exist in the
     * platform, and a stream that names one simply fails to open, so a picker that listed them
     * would be offering choices it knows cannot be honoured.</p>
     */
    private void showPurposePicker(
        boolean input, @NonNull String device, @NonNull String deviceLabel,
        @NonNull String previous, @NonNull HostPicked onPicked
    ) {
        var attributes = SoundPurpose.attributesFor(input);
        var values = new ArrayList<String>();
        for (int i = 0; i < attributes.size(); i++) values.add("");
        askPurpose(new PurposeWalk(device, deviceLabel, previous, attributes, values, onPicked), 0);
    }

    /**
     * One walk through one endpoint's attributes. Everything but the position is settled before
     * the first dialog opens, so the position is the only thing each dialog passes to the next.
     */
    private static final class PurposeWalk {
        /** The device the key is being built for, and the label to hand back with it. */
        final String device;
        final String deviceLabel;
        /** The key configured before this walk, which each question defaults to. */
        final String previous;
        /** The attributes to ask about, in order, and the answers so far -- one slot each. */
        final List<String> attributes;
        final ArrayList<String> values;
        final HostPicked onPicked;

        PurposeWalk(
            @NonNull String device, @NonNull String deviceLabel, @NonNull String previous,
            @NonNull List<String> attributes, @NonNull ArrayList<String> values,
            @NonNull HostPicked onPicked
        ) {
            this.device = device;
            this.deviceLabel = deviceLabel;
            this.previous = previous;
            this.attributes = attributes;
            this.values = values;
            this.onPicked = onPicked;
        }
    }

    private void askPurpose(@NonNull PurposeWalk walk, int at) {
        if (at >= walk.attributes.size()) {
            walk.onPicked.onPicked(
                HostAudioDevices.withAttrs(walk.device, walk.attributes, walk.values),
                walk.deviceLabel);
            return;
        }
        var attribute = walk.attributes.get(at);
        var choices = SoundPurpose.choicesFor(attribute);
        var labels = new ArrayList<String>();
        var stored = new ArrayList<String>();
        // Leaving it to the platform is a real answer, and the first one: most endpoints want
        // exactly that.
        labels.add(context.getString(SoundPurpose.unsetTitleFor(attribute)));
        stored.add("");
        for (var choice : choices) {
            labels.add(context.getString(choice.titleId));
            stored.add(choice.value);
        }
        // Carried over from what was configured before, so re-picking a device does not quietly
        // discard how it was set up.
        int checked = Math.max(0,
            stored.indexOf(HostAudioDevices.attrOf(walk.previous, attribute)));
        new MaterialAlertDialogBuilder(context)
            .setTitle(SoundPurpose.titleFor(attribute))
            .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                dialog.dismiss();
                walk.values.set(at, stored.get(which));
                askPurpose(walk, at + 1);
            })
            .show();
    }

    @Nullable
    private HostAudioDevices.Entry findLive(boolean input, @NonNull String key) {
        for (var entry : liveDevices(input))
            if (entry.key.equals(key)) return entry;
        return null;
    }

    @NonNull
    private List<HostAudioDevices.Entry> liveDevices(boolean input) {
        if (input) {
            if (inputCache == null) inputCache = HostAudioDevices.list(context, true);
            return inputCache;
        }
        if (outputCache == null) outputCache = HostAudioDevices.list(context, false);
        return outputCache;
    }

    private void notifyItemChangedSafe(int position) {
        if (position == RecyclerView.NO_POSITION) return;
        try {
            notifyItemChanged(position);
        } catch (Exception ignored) {
            // RecyclerView refuses changes while it is computing a layout; the next bind picks
            // the value up from the model anyway.
        }
    }

    /** Re-reads the live device list, e.g. after the user plugged something in. */
    @SuppressLint("NotifyDataSetChanged")
    public void refreshHostDevices() {
        outputCache = null;
        inputCache = null;
        notifyDataSetChanged();
    }

    /**
     * Rebinds every card because something the tab holds for them changed: the USB rules landed,
     * or the plugged-in devices the controller rows are described against did.
     */
    @SuppressLint("NotifyDataSetChanged")
    void refreshBindings() {
        notifyDataSetChanged();
    }
}
