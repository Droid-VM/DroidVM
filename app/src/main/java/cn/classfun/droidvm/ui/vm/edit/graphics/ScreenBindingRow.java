// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.vm.edit.graphics;

import static android.content.DialogInterface.BUTTON_POSITIVE;
import static android.view.View.GONE;
import static android.view.View.VISIBLE;
import static java.lang.Integer.parseInt;
import static cn.classfun.droidvm.lib.utils.StringUtils.generateRandomPassword;
import static cn.classfun.droidvm.lib.utils.StringUtils.getEditText;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.AutoCompleteTextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.classfun.droidvm.R;
import cn.classfun.droidvm.lib.ui.IconItemAdapter;
import cn.classfun.droidvm.lib.store.base.DataItem;
import cn.classfun.droidvm.lib.store.vm.DisplayExporter;
import cn.classfun.droidvm.lib.store.vm.DisplayTransportCap;
import cn.classfun.droidvm.lib.store.vm.VMScreenConfig;
import cn.classfun.droidvm.ui.widgets.row.ChooseRowWidget;
import cn.classfun.droidvm.ui.widgets.row.SwitchRowWidget;

/**
 * One screen's rows in the graphics tab: the switch that says the VM has the device, how big that
 * screen is and how often it produces a picture, and who exports it over what.
 *
 * <p>The two screens have the same shape, so the wiring is written once here and the layout
 * carries one block of ids per screen. The differences are both in "display settings" and both
 * follow from what the device is: a virtio-gpu mode has a refresh rate and a DPI the guest is told
 * about, and a framebuffer nobody announces frames for has a poll rate instead. Neither has the
 * other's, so exactly one of the two is shown.</p>
 *
 * <p>The enable switch is passed in rather than found inside the block, because the renderer
 * section sits between it and everything else on the virtio-gpu side, and an {@code <include>} has
 * nowhere to put a section in the middle of itself.</p>
 */
final class ScreenBindingRow {
    private static final int VNC_PASSWORD_LENGTH = 8;
    private static final int WEBRTC_TOKEN_LENGTH = 16;
    /** The size bounds the editor saves within; the menu and its dialog both honour them. */
    private static final int MIN_EDGE = ScreenResolutionOptions.MIN_EDGE;
    private static final int MAX_EDGE = 8192;
    /** A mode's rate is bounded by what a panel could show; the poll rate by what crosvm takes. */
    private static final int MAX_REFRESH_RATE = 400;
    /** The rates offered before "custom". Both screens take all three. */
    private static final int[] RATE_OPTIONS = {30, 60, 120};

    /** Screen id, as stored and as handed to crosvm's {@code screen=}. */
    final String screenId;
    /** True for {@code gpu-0}: it has a mode, so it has a refresh rate and a DPI. */
    private final boolean gpuScreen;
    private final boolean defaultEnabled;
    private final DisplayExporter defaultExporter;

    private final SwitchRowWidget swEnabled;
    private final View options;
    private final TextInputLayout tilResolution;
    private final AutoCompleteTextView ddResolution;
    private final TextInputLayout tilRate;
    private final AutoCompleteTextView ddRate;
    private final View dpiOptions;
    private final TextInputEditText etDpiH;
    private final TextInputEditText etDpiV;
    /** The local output (native display / phone panel) and the network output (VNC / WebRTC). */
    private final ChooseRowWidget chooseLocal;
    private final ChooseRowWidget chooseNetwork;
    /** Each output is its own edge with its own ladder, so each has its own ceiling. */
    private final ChooseRowWidget chooseTransport;
    private final ChooseRowWidget chooseNetTransport;
    private final SwitchRowWidget swInputEnabled;
    private final View vncOptions;
    private final TextInputLayout tilHost;
    private final AutoCompleteTextView ddHost;
    private final TextInputEditText etPort;
    private final SwitchRowWidget swPasswordAuth;
    private final View passwordOptions;
    private final TextInputEditText etPassword;
    private final View webrtcOptions;
    private final SwitchRowWidget swTokenAuth;
    private final View tokenOptions;
    private final TextInputLayout tilToken;
    private final TextInputEditText etToken;
    private final SwitchRowWidget swH265;
    private final TextInputLayout tilBitrate;
    private final TextInputEditText etBitrate;
    private final SwitchRowWidget swAdapt;
    /**
     * VNC and WebRTC share the host menu and the port field, but keep separate values. This is
     * which exporter's values the two widgets show; the other one's wait in the stash below.
     */
    @NonNull
    private DisplayExporter listenerShown = DisplayExporter.VNC;
    @NonNull
    private String stashedHost = "";
    @NonNull
    private String stashedPort = "";

    /**
     * The geometry as picked, rather than as typed.
     *
     * <p>It lives here because the two fields that show it are menus now: what a menu carries is a
     * label, and the label is written from these numbers rather than parsed back out of. What
     * reaches the config is unchanged -- the same three numbers under the same keys -- so a config
     * written before this row was a menu still loads into it.</p>
     */
    private int width = (int) VMScreenConfig.DEFAULT_WIDTH;
    private int height = (int) VMScreenConfig.DEFAULT_HEIGHT;
    private int rate;
    /** The sizes this device offers, settled once in {@link #init}. */
    @NonNull
    private List<ScreenResolutionOptions.Option> sizes = List.of();
    /**
     * The listen address as picked, rather than as typed -- the host field is a menu now, for the
     * same reason the two above it are.
     *
     * <p>May be "", which is not the same as {@link VncHostOptions#WILDCARD} even though it does
     * the same thing: a config that names no host is one this app has never written, and rewriting
     * it on a save the user made for some other reason is not this row's business. So the empty
     * string survives a load and a save untouched, and only the menu's own label resolves it -- to
     * the wildcard, because that is what both backends do with a host left unset.</p>
     */
    @NonNull
    private String vncHost = VMScreenConfig.NEW_VM_DEFAULT_VNC_HOST;
    /** The phone's own addresses, once the daemon has answered; see {@link #setScannedHosts}. */
    @NonNull
    private List<VncHostOptions.Option> scannedHosts = List.of();
    /** The entries the host menu currently offers, in the order it offers them. */
    @NonNull
    private List<VncHostOptions.Option> hostOptions = List.of();

    /**
     * @param block  the body of this screen's card: its {@code partial_vm_screen_binding} include
     *               plus the input row (and on the GPU screen the renderer) around it, and also
     *               the view whose visibility follows the switch. Every lookup below is scoped to
     *               it, which is what keeps the two cards' identical ids apart -- an
     *               activity-wide findViewById would always find the first.
     * @param switch_ this screen's enable switch, which lives in the parent block.
     * @param input  this screen's input switch. Passed rather than looked up: it sits in the card,
     *               outside the include, so the two cards' copies need ids of their own.
     */
    ScreenBindingRow(@NonNull String screenId, @NonNull View block,
                     @NonNull SwitchRowWidget switch_, @NonNull SwitchRowWidget input,
                     boolean defaultEnabled, @NonNull DisplayExporter defaultExporter) {
        this.screenId = screenId;
        this.gpuScreen = VMScreenConfig.ID_GPU0.equals(screenId);
        this.defaultEnabled = defaultEnabled;
        this.defaultExporter = defaultExporter;
        swEnabled = switch_;
        options = block;
        tilResolution = block.findViewById(R.id.til_screen_resolution);
        ddResolution = block.findViewById(R.id.dd_screen_resolution);
        tilRate = block.findViewById(R.id.til_screen_rate);
        ddRate = block.findViewById(R.id.dd_screen_rate);
        dpiOptions = block.findViewById(R.id.screen_dpi_options);
        etDpiH = block.findViewById(R.id.et_screen_dpi_h);
        etDpiV = block.findViewById(R.id.et_screen_dpi_v);
        chooseLocal = block.findViewById(R.id.choose_screen_local);
        chooseNetwork = block.findViewById(R.id.choose_screen_network);
        chooseTransport = block.findViewById(R.id.choose_screen_transport);
        chooseNetTransport = block.findViewById(R.id.choose_screen_net_transport);
        swInputEnabled = input;
        vncOptions = block.findViewById(R.id.screen_vnc_options);
        tilHost = block.findViewById(R.id.til_screen_vnc_host);
        ddHost = block.findViewById(R.id.dd_screen_vnc_host);
        etPort = block.findViewById(R.id.et_screen_vnc_port);
        swPasswordAuth = block.findViewById(R.id.sw_screen_vnc_password_auth);
        passwordOptions = block.findViewById(R.id.screen_vnc_password_options);
        etPassword = block.findViewById(R.id.et_screen_vnc_password);
        MaterialButton btnClear = block.findViewById(R.id.btn_screen_vnc_password_clear);
        MaterialButton btnGenerate = block.findViewById(R.id.btn_screen_vnc_password_generate);
        btnClear.setOnClickListener(v -> etPassword.setText(""));
        btnGenerate.setOnClickListener(v ->
            etPassword.setText(generateRandomPassword(VNC_PASSWORD_LENGTH)));
        webrtcOptions = block.findViewById(R.id.screen_webrtc_options);
        swTokenAuth = block.findViewById(R.id.sw_screen_webrtc_token_auth);
        tokenOptions = block.findViewById(R.id.screen_webrtc_token_options);
        tilToken = block.findViewById(R.id.til_screen_webrtc_token);
        etToken = block.findViewById(R.id.et_screen_webrtc_token);
        swH265 = block.findViewById(R.id.sw_screen_webrtc_h265);
        tilBitrate = block.findViewById(R.id.til_screen_webrtc_bitrate);
        etBitrate = block.findViewById(R.id.et_screen_webrtc_bitrate);
        swAdapt = block.findViewById(R.id.sw_screen_webrtc_adapt);
        MaterialButton btnTokenClear = block.findViewById(R.id.btn_screen_webrtc_token_clear);
        MaterialButton btnTokenGenerate = block.findViewById(R.id.btn_screen_webrtc_token_generate);
        btnTokenClear.setOnClickListener(v -> etToken.setText(""));
        btnTokenGenerate.setOnClickListener(v ->
            etToken.setText(generateRandomPassword(WEBRTC_TOKEN_LENGTH)));
        // Which rate this screen has -- and whether it has a DPI at all -- is a property of the
        // device, not of anything the user can change, so both are settled once here rather than
        // in the visibility pass. One rate row either way; only its hint and its bounds differ.
        rate = (int) (gpuScreen
            ? VMScreenConfig.DEFAULT_REFRESH_RATE : VMScreenConfig.NEW_VM_DEFAULT_POLL_HZ);
        tilRate.setHint(block.getContext().getString(rateHint()));
        dpiOptions.setVisibility(gpuScreen ? VISIBLE : GONE);
    }

    /**
     * Wires the listeners. {@code onChanged} runs after every change that another row can depend
     * on -- the tab re-runs its whole visibility pass there rather than each row guessing what
     * else moved.
     */
    void init(@NonNull Runnable onChanged) {
        // Off is a real choice: a screen the VM has but nobody is watching is a state crosvm
        // accepts, not a half-configured one. The default is what a brand-new VM comes up with,
        // since only edit mode ever calls load().
        selectOutputs(defaultExporter, DisplayExporter.NONE);
        applyTransportOptions(chooseTransport, getLocal(), null);
        applyTransportOptions(chooseNetTransport, getNetwork(), null);
        showListenerOf(getNetwork());
        swEnabled.setChecked(defaultEnabled);
        // The absolute devices are what a screen has unless the user says otherwise, so a new VM
        // and a config written before the key both come up with them on.
        swInputEnabled.setChecked(true);
        swEnabled.setOnCheckedChangeListener(onChanged);
        // The width decides whether the GPU copy can take this screen's frames at all, so picking
        // a size is one of the changes another row depends on -- the only geometry one that is.
        // Through the tab's whole pass like every other change, rather than poking the one row it
        // moves.
        bindSizeMenu(onChanged);
        bindRateMenu(onChanged);
        bindHostMenu();
        // The ladder belongs to the edge, so changing who is on the far end of it changes which
        // rungs exist -- not just which are reachable. And each output's choice decides which of
        // the other's are possible, so both refusal sets are recomputed on either change.
        chooseLocal.setOnValueChangedListener(() -> {
            applyTransportOptions(chooseTransport, getLocal(), null);
            refreshRefusals();
            onChanged.run();
        });
        chooseNetwork.setOnValueChangedListener(() -> {
            applyTransportOptions(chooseNetTransport, getNetwork(), null);
            showListenerOf(getNetwork());
            refreshRefusals();
            onChanged.run();
        });
        swPasswordAuth.setOnCheckedChangeListener(onChanged);
        swTokenAuth.setOnCheckedChangeListener(onChanged);
    }

    /**
     * The size menu: every size this device has a reason to offer, smallest first, then "custom".
     *
     * <p>Picking is the whole of the input path now, which is what turns the geometry check into a
     * check on a stored value rather than on something half-typed: every entry above the last is
     * in bounds by construction, and the last one validates before it hands anything back.</p>
     */
    private void bindSizeMenu(@NonNull Runnable onChanged) {
        var ctx = ddResolution.getContext();
        var panel = panelSize(ctx);
        sizes = ScreenResolutionOptions.build(panel[0], panel[1]);
        var labels = new ArrayList<String>(sizes.size() + 1);
        for (var size : sizes) labels.add(sizeLabel(ctx, size.width, size.height));
        labels.add(ctx.getString(R.string.create_vm_display_custom));
        ddResolution.setAdapter(IconItemAdapter.create(ctx, labels, R.drawable.ic_monitor));
        ddResolution.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < sizes.size()) {
                var size = sizes.get(pos);
                width = size.width;
                height = size.height;
                tilResolution.setError(null);
                onChanged.run();
            } else {
                askCustomSize(ctx, onChanged);
            }
            // The menu wrote the entry's own label into the field on its way out. Put the value
            // back: after "custom" it would otherwise sit there reading "Custom..." while the
            // dialog is still open, and after a pick the label is this row's to format.
            applySizeText();
        });
        applySizeText();
    }

    /** The rate menu. Same shape as the size menu, and the same reason for it. */
    private void bindRateMenu(@NonNull Runnable onChanged) {
        var ctx = ddRate.getContext();
        var labels = new ArrayList<String>(RATE_OPTIONS.length + 1);
        for (var hz : RATE_OPTIONS) labels.add(rateLabel(ctx, hz));
        labels.add(ctx.getString(R.string.create_vm_display_custom));
        ddRate.setAdapter(IconItemAdapter.create(ctx, labels, R.drawable.ic_speedometer));
        ddRate.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < RATE_OPTIONS.length) {
                rate = RATE_OPTIONS[pos];
                tilRate.setError(null);
                onChanged.run();
            } else {
                askCustomRate(ctx, onChanged);
            }
            applyRateText();
        });
        applyRateText();
    }

    /**
     * The host menu: the two fixed addresses, the phone's own once they are known, then "custom".
     *
     * <p>Rebuilt rather than filtered when the scan lands, because the scan is what most of the
     * list is. Nothing here calls {@code onChanged}: no other row depends on which address this
     * screen listens on -- unlike the port, which the tab checks pairwise across screens.</p>
     */
    private void bindHostMenu() {
        var ctx = ddHost.getContext();
        hostOptions = VncHostOptions.build(scannedHosts, displayHost());
        var labels = new ArrayList<String>(hostOptions.size() + 1);
        for (var option : hostOptions) labels.add(hostLabel(ctx, option));
        labels.add(ctx.getString(R.string.create_vm_display_custom));
        ddHost.setAdapter(IconItemAdapter.create(ctx, labels, R.drawable.ic_ip_network));
        ddHost.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < hostOptions.size()) {
                vncHost = hostOptions.get(pos).addr;
                tilHost.setError(null);
            } else {
                askCustomHost(ctx);
            }
            // Same as the two menus above: the entry wrote its own label into the field on its way
            // out, and after "custom" that label would sit there reading "Custom..." while the
            // dialog is still open.
            applyHostText();
        });
        applyHostText();
    }

    /**
     * The phone's own addresses, from the daemon. Arrives after the row is built and possibly
     * after a config has been loaded over it, so it rebuilds the menu and leaves the selection
     * alone -- what was picked stays picked, and only gains the interface name beside it if the
     * scan found the same address.
     */
    void setScannedHosts(@NonNull List<VncHostOptions.Option> scanned) {
        scannedHosts = scanned;
        bindHostMenu();
    }

    /**
     * The address the menu shows as selected: the stored one, or the wildcard when nothing is
     * stored, which is what a host left unset already means to both backends.
     */
    @NonNull
    private String displayHost() {
        return vncHost.isEmpty() ? VncHostOptions.WILDCARD : vncHost;
    }

    /** How one entry reads: the address, and the interface it was found on when there is one. */
    @NonNull
    private static String hostLabel(@NonNull Context ctx, @NonNull VncHostOptions.Option option) {
        return option.ifname.isEmpty() ? option.addr
            : ctx.getString(R.string.create_vm_vnc_host_iface_fmt, option.addr, option.ifname);
    }

    private void applyHostText() {
        var host = displayHost();
        var label = host;
        for (var option : hostOptions)
            if (option.addr.equals(host)) {
                label = hostLabel(ddHost.getContext(), option);
                break;
            }
        ddHost.setText(label, false);
    }

    /**
     * The host menu's last entry: one address, checked for what would break the option string it
     * ends up inside rather than for being reachable. Accepting it adds it to the list, so the
     * field shows an entry rather than a value the menu cannot highlight.
     */
    private void askCustomHost(@NonNull Context ctx) {
        var view = LayoutInflater.from(ctx).inflate(R.layout.dialog_vnc_host, null);
        TextInputLayout til = view.findViewById(R.id.til_custom_vnc_host);
        TextInputEditText etCustom = view.findViewById(R.id.et_custom_vnc_host);
        etCustom.setText(displayHost());
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.create_vm_vnc_host_custom_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show();
        // Wired after show() for the same reason the size dialog is: a refused value has to stay
        // on screen with its error, and the listener setPositiveButton takes dismisses regardless.
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> {
            var host = getEditText(etCustom).trim();
            if (!VncHostOptions.isLiteral(host)) {
                til.setError(ctx.getString(R.string.create_vm_error_invalid_host));
                return;
            }
            vncHost = host;
            tilHost.setError(null);
            bindHostMenu();
            dialog.dismiss();
        });
    }

    /** How a size reads, whether the menu offers it, a dialog produced it or a config carried it. */
    @NonNull
    private static String sizeLabel(@NonNull Context ctx, int w, int h) {
        return ctx.getString(R.string.create_vm_display_size_fmt, w, h);
    }

    @NonNull
    private static String rateLabel(@NonNull Context ctx, int hz) {
        return ctx.getString(R.string.create_vm_display_rate_fmt, hz);
    }

    private void applySizeText() {
        ddResolution.setText(sizeLabel(ddResolution.getContext(), width, height), false);
    }

    private void applyRateText() {
        ddRate.setText(rateLabel(ddRate.getContext(), rate), false);
    }

    /** The size menu's last entry: two numbers, checked against the bounds the editor saves in. */
    private void askCustomSize(@NonNull Context ctx, @NonNull Runnable onChanged) {
        var view = LayoutInflater.from(ctx).inflate(R.layout.dialog_screen_resolution, null);
        TextInputEditText etW = view.findViewById(R.id.et_custom_width);
        TextInputEditText etH = view.findViewById(R.id.et_custom_height);
        etW.setText(String.valueOf(width));
        etH.setText(String.valueOf(height));
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.create_vm_display_custom_size_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show();
        // Wired after show() so a refused value can stay on screen with its error: the listener
        // setPositiveButton takes dismisses the dialog whatever it decides.
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> {
            var w = bounded(etW, MIN_EDGE, MAX_EDGE);
            var h = bounded(etH, MIN_EDGE, MAX_EDGE);
            if (w == 0 || h == 0) return;
            width = w;
            height = h;
            tilResolution.setError(null);
            applySizeText();
            onChanged.run();
            dialog.dismiss();
        });
    }

    /** The rate menu's last entry, bounded by whichever rate this screen has. */
    private void askCustomRate(@NonNull Context ctx, @NonNull Runnable onChanged) {
        var view = LayoutInflater.from(ctx).inflate(R.layout.dialog_screen_rate, null);
        TextInputLayout til = view.findViewById(R.id.til_custom_rate);
        TextInputEditText etRate = view.findViewById(R.id.et_custom_rate);
        til.setHint(ctx.getString(rateHint()));
        etRate.setText(String.valueOf(rate));
        var dialog = new MaterialAlertDialogBuilder(ctx)
            .setTitle(rateHint())
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show();
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener(v -> {
            var hz = bounded(etRate, rateMin(), rateMax());
            if (hz == 0) return;
            rate = hz;
            tilRate.setError(null);
            applyRateText();
            onChanged.run();
            dialog.dismiss();
        });
    }

    /**
     * The number typed into a dialog field, or 0 with the reason shown on the field -- the same
     * reading, bounds and message the tab applies to every other number on this screen, since the
     * value is bound for the same config.
     */
    private static int bounded(@NonNull TextInputEditText field, int min, int max) {
        field.setError(null);
        try {
            var value = parseInt(getEditText(field));
            if (value < min || value > max) throw new IllegalArgumentException();
            return value;
        } catch (Exception ignored) {
            field.setError(field.getContext().getString(R.string.create_vm_error_invalid_number));
            return 0;
        }
    }

    @StringRes
    private int rateHint() {
        return gpuScreen
            ? R.string.create_vm_display_refresh_rate : R.string.create_vm_display_poll_hz;
    }

    private int rateMin() {
        return gpuScreen ? 1 : (int) VMScreenConfig.MIN_POLL_HZ;
    }

    private int rateMax() {
        return gpuScreen ? MAX_REFRESH_RATE : (int) VMScreenConfig.MAX_POLL_HZ;
    }

    /** The panel this app is running on, in whatever rotation it is held, or 0x0 if it cannot be
     * asked -- which offers the fixed sizes alone rather than inventing a device. */
    @NonNull
    private static int[] panelSize(@NonNull Context ctx) {
        var wm = ctx.getSystemService(WindowManager.class);
        if (wm == null) return new int[]{0, 0};
        var bounds = wm.getMaximumWindowMetrics().getBounds();
        return new int[]{bounds.width(), bounds.height()};
    }

    /** Points the shared host and port widgets at [exporter]'s listener, stashing the other's. */
    private void showListenerOf(@NonNull DisplayExporter exporter) {
        var target = exporter == DisplayExporter.WEBRTC ? DisplayExporter.WEBRTC : DisplayExporter.VNC;
        if (target == listenerShown) return;
        var host = vncHost;
        var port = getEditText(etPort);
        vncHost = stashedHost;
        etPort.setText(stashedPort);
        stashedHost = host;
        stashedPort = port;
        listenerShown = target;
        tilHost.setError(null);
        etPort.setError(null);
        bindHostMenu();
    }

    /**
     * Whether the WebRTC token and bitrate this row holds are ones crosvm accepts, said on the
     * fields that hold them.
     */
    boolean validateWebrtc() {
        tilToken.setError(null);
        tilBitrate.setError(null);
        var ctx = tilToken.getContext();
        if (swTokenAuth.isChecked() && !VMScreenConfig.isWebrtcTokenValid(getEditText(etToken))) {
            tilToken.setError(ctx.getString(R.string.create_vm_error_webrtc_token));
            return false;
        }
        var bitrate = getEditText(etBitrate);
        if (bitrate.isEmpty()) return true;
        try {
            var kbps = Long.parseLong(bitrate);
            if (kbps == 0 || (kbps >= VMScreenConfig.WEBRTC_MIN_BITRATE
                && kbps <= VMScreenConfig.WEBRTC_MAX_BITRATE)) return true;
        } catch (NumberFormatException ignored) {
        }
        tilBitrate.setError(ctx.getString(R.string.create_vm_error_webrtc_bitrate));
        return false;
    }

    /**
     * Rebuilds the transport menu for [exporter] and settles on a value.
     *
     * <p>Three things decide the menu, and all of them are the edge's rather than this row's: the
     * rungs this (screen, exporter) pair has at all, which of them this build can honour, and what
     * the highest honourable one is. Rungs that exist but are not built yet are listed and refused
     * with a note, so the ladder reads whole; rungs that cannot exist on this pair are absent,
     * because offering a choice nobody will ever be able to make is worse than not naming it.</p>
     *
     * @param want the stored ceiling to restore on load, if this edge still offers it; or null on
     *             a fresh row or an exporter switch, which re-evaluates to the edge's default
     *             instead of carrying the old pick across. Switching exporter is switching which
     *             ladder this is, and each ladder's fastest rung is a different one, so the pick
     *             follows the new edge rather than lingering on a value that was only best for the
     *             old one. A restore that the edge no longer offers also falls back to the default.
     */
    private void applyTransportOptions(@NonNull ChooseRowWidget menu,
                                       @NonNull DisplayExporter exporter,
                                       @Nullable DisplayTransportCap want) {
        // No exporter, no edge, no ladder. The row is hidden in that state; leave the menu as it
        // was rather than emptying it, since the picker refuses an empty item list outright.
        var options = DisplayTransportCap.optionsFor(screenId, exporter);
        if (options.length == 0) return;
        menu.setItems(options);
        transportMenusBuilt.add(menu);
        menu.setDisabledItems(
            menu.getContext().getString(
                R.string.create_vm_option_not_implemented),
            DisplayTransportCap.unimplementedFor(screenId, exporter));
        // Where a refused pick lands: this edge's default, not the bottom of its ladder. The
        // picker falls back to the head of the list on its own, and the head here is the CPU copy
        // -- answering "that rung is not built yet" with the slowest thing this build can do
        // rather than the fastest one it can.
        var fallback = DisplayTransportCap.defaultFor(screenId, exporter);
        menu.setDefaultItem(fallback);
        // want != null is a load: restore the stored ceiling. want == null is a fresh row or an
        // exporter switch, and then the ceiling is re-evaluated to the new edge's default rather
        // than carried over -- the fastest rung differs per exporter (GPU_HW on VNC, plain GPU on
        // native), so carrying the old pick left a screen switched to VNC sitting at plain GPU
        // copy when the hardware-encode rung is what it should default to. A stored ceiling this
        // edge does not offer, or offers and refuses, lands on that same default: the item set
        // above already says which rungs those are, so nothing re-asks it here.
        menu.setSelectedItem(want == null ? fallback : want);
    }

    /** Filled by the first applyTransportOptions of each menu; a picker cannot be read before it. */
    private final Set<ChooseRowWidget> transportMenusBuilt = new HashSet<>();

    /** The transport currently selected on [menu], or null before it was ever built. */
    @Nullable
    private DisplayTransportCap currentTransport(@NonNull ChooseRowWidget menu) {
        // Asking the widget before its first setItems is not an IllegalStateException, it is an
        // NPE from deep inside (ChooseRowWidget.getSelectedItem -> getPicker() on nothing) --
        // which is exactly how the editor crashed on first open while every unit test, none of
        // which inflates the real widget, stayed green. Track the state ourselves instead of
        // classifying the widget's failure modes.
        if (!transportMenusBuilt.contains(menu)) return null;
        return menu.getSelectedItem();
    }

    /**
     * Whether the listen address this row holds is one the VM can be started with, said on the row
     * that holds it.
     *
     * <p>Nothing the menu offers can fail this and the custom dialog checks before it returns, so
     * what it catches is a config that arrived with something else in it -- hand-edited, or written
     * back when the field was free text. Worth catching rather than passing on: crosvm refuses a
     * host it cannot parse, so the VM would fail to start with the reason only in a log.</p>
     */
    boolean validateVncHost() {
        tilHost.setError(null);
        // Empty is the config that names no host, which is legal and means every address; the row
        // shows it as the wildcard and writes it back unchanged.
        if (vncHost.isEmpty() || VncHostOptions.isLiteral(vncHost)) return true;
        tilHost.setError(tilHost.getContext().getString(R.string.create_vm_error_invalid_host));
        return false;
    }

    boolean isScreenEnabled() {
        return swEnabled.isChecked();
    }

    /**
     * Whether this row currently describes a binding the host might blit for -- the same question
     * the daemon asks the stored config before it names a blit driver, asked of the live widgets
     * so the row that names that driver appears while the user is still choosing.
     */
    boolean isGpuBlitBinding() {
        if (!swEnabled.isChecked()) return false;
        var local = currentTransport(chooseTransport);
        var network = currentTransport(chooseNetTransport);
        return (local != null && VMScreenConfig.isGpuBlitBinding(getLocal(), local))
            || (network != null && VMScreenConfig.isGpuBlitBinding(getNetwork(), network));
    }

    /** The local output picked, as the exporter it stores as; NONE when there is none. */
    @NonNull
    DisplayExporter getLocal() {
        ScreenOutput choice = chooseLocal.getSelectedItem();
        return choice.exporter;
    }

    /** The network output picked; NONE when there is none. */
    @NonNull
    DisplayExporter getNetwork() {
        ScreenOutput choice = chooseNetwork.getSelectedItem();
        return choice.exporter;
    }

    /** The screen's primary output -- what {@code exporter} stores: local first, else network. */
    @NonNull
    DisplayExporter getExporter() {
        var local = getLocal();
        return local != DisplayExporter.NONE ? local : getNetwork();
    }

    /**
     * Installs both pickers' item sets and selects [local] and [network] on them. The local set
     * depends on the device: only the virtio-gpu screen can be scanned out on the phone panel.
     */
    private void selectOutputs(@NonNull DisplayExporter local, @NonNull DisplayExporter network) {
        chooseLocal.setItems(gpuScreen ? ScreenOutput.LOCAL_GPU : ScreenOutput.LOCAL_FB);
        chooseNetwork.setItems(ScreenOutput.NETWORK);
        var localChoice = ScreenOutput.of(local);
        var networkChoice = ScreenOutput.of(network);
        // A screen given one exporter is either kind; put it on the picker it belongs to.
        if (localChoice == ScreenOutput.VNC || localChoice == ScreenOutput.WEBRTC) {
            networkChoice = localChoice;
            localChoice = ScreenOutput.NONE;
        }
        chooseLocal.setSelectedItem(localChoice);
        chooseNetwork.setSelectedItem(networkChoice);
        refreshRefusals();
    }

    /**
     * Lists the combinations crosvm cannot do yet as refused, each with its reason, instead of
     * hiding them: the phone-panel takeover replaces crosvm's whole display chain, so it takes no
     * network output beside it; the simplefb bridge does not mirror at all. A current selection
     * is never refused, since each side's refusals follow the other side's current choice.
     */
    private void refreshRefusals() {
        var ctx = chooseLocal.getContext();
        var local = getLocal();
        var network = getNetwork();
        if (gpuScreen) {
            if (network != DisplayExporter.NONE)
                chooseLocal.setDisabledItems(
                    ctx.getString(R.string.create_vm_output_refused_network), ScreenOutput.KMS);
            else
                chooseLocal.setDisabledItems(null, new ScreenOutput[0]);
            if (local == DisplayExporter.KMS)
                chooseNetwork.setDisabledItems(ctx.getString(R.string.create_vm_output_refused_kms),
                    ScreenOutput.VNC, ScreenOutput.WEBRTC);
            else
                chooseNetwork.setDisabledItems(null, new ScreenOutput[0]);
            return;
        }
        var refused = ctx.getString(R.string.create_vm_output_refused_simplefb);
        if (network != DisplayExporter.NONE)
            chooseLocal.setDisabledItems(refused, ScreenOutput.NATIVE);
        else
            chooseLocal.setDisabledItems(null, new ScreenOutput[0]);
        if (local != DisplayExporter.NONE)
            chooseNetwork.setDisabledItems(refused, ScreenOutput.VNC, ScreenOutput.WEBRTC);
        else
            chooseNetwork.setDisabledItems(null, new ScreenOutput[0]);
    }

    /**
     * One line for the screen's section header: off, or geometry, local and network output.
     * Kept short so it fits while the section is collapsed.
     */
    @NonNull
    String summary(@NonNull Context ctx) {
        if (!swEnabled.isChecked()) return ctx.getString(R.string.create_vm_screen_summary_off);
        var geometry = ctx.getString(gpuScreen
            ? R.string.create_vm_screen_summary_gpu_fmt
            : R.string.create_vm_screen_summary_fb_fmt, width, height, rate);
        ScreenOutput local = chooseLocal.getSelectedItem();
        ScreenOutput network = chooseNetwork.getSelectedItem();
        var networkText = ctx.getString(network.getStringId());
        var port = typedVncPort();
        if (network != ScreenOutput.NONE && port > 0)
            networkText = ctx.getString(R.string.create_vm_screen_summary_port_fmt, networkText, port);
        return ctx.getString(R.string.create_vm_screen_summary_fmt,
            geometry, ctx.getString(local.getStringId()), networkText);
    }

    void updateVisibility() {
        var enabled = swEnabled.isChecked();
        var local = getLocal();
        var network = getNetwork();
        options.setVisibility(enabled ? VISIBLE : GONE);
        // No output, no edge for a transport to run along, so the row would be a ceiling on
        // nothing. Its value is kept while hidden, like the VNC block's.
        // The KMS edge has no ladder either: the panel scans the guest's buffer out directly.
        chooseTransport.setVisibility(
            enabled && local == DisplayExporter.NATIVE ? VISIBLE : GONE);
        chooseNetTransport.setVisibility(
            enabled && network != DisplayExporter.NONE ? VISIBLE : GONE);
        var webrtc = network == DisplayExporter.WEBRTC;
        vncOptions.setVisibility(enabled && network != DisplayExporter.NONE ? VISIBLE : GONE);
        swPasswordAuth.setVisibility(webrtc ? GONE : VISIBLE);
        passwordOptions.setVisibility(!webrtc && swPasswordAuth.isChecked() ? VISIBLE : GONE);
        webrtcOptions.setVisibility(webrtc ? VISIBLE : GONE);
        tokenOptions.setVisibility(swTokenAuth.isChecked() ? VISIBLE : GONE);
    }

    /**
     * Whether the geometry this row holds is one the VM can be saved with, said on the row that
     * holds it.
     *
     * <p>Nothing the two menus produce can fail this: every size and rate they offer is in bounds,
     * and their dialogs check before they return. What it catches is a config that arrived out of
     * bounds -- hand-edited, or written where the limits were different -- and it reports on a row
     * that is on screen, because a save refused for a reason the screen does not show is a VM the
     * user cannot fix.</p>
     */
    boolean validateGeometry() {
        tilResolution.setError(null);
        tilRate.setError(null);
        var ctx = tilResolution.getContext();
        if (width < MIN_EDGE || width > MAX_EDGE || height < MIN_EDGE || height > MAX_EDGE) {
            tilResolution.setError(ctx.getString(R.string.create_vm_error_invalid_number));
            return false;
        }
        if (rate < rateMin() || rate > rateMax()) {
            tilRate.setError(ctx.getString(R.string.create_vm_error_invalid_number));
            return false;
        }
        return true;
    }

    void load(@NonNull DataItem config) {
        var screen = VMScreenConfig.find(config, screenId);
        if (screen == null) {
            // No entry at all: the screen has never been configured, so the row answers with
            // what a new one gets rather than with the sentinel for "watched by nobody".
            swEnabled.setChecked(false);
            selectOutputs(defaultExporter, DisplayExporter.NONE);
            applyTransportOptions(chooseTransport, getLocal(), null);
            applyTransportOptions(chooseNetTransport, getNetwork(), null);
            return;
        }
        swEnabled.setChecked(screen.isEnabled());
        // Selecting fires the pickers' listeners, which reset each ceiling to its edge default;
        // the stored ceilings are restored after, as before.
        selectOutputs(screen.getLocalOutput(), screen.getNetworkOutput());
        var localOut = screen.getLocalOutput();
        var networkOut = screen.getNetworkOutput();
        applyTransportOptions(chooseTransport, localOut,
            localOut == DisplayExporter.NONE ? null : screen.getEdgeTransportCap(localOut));
        applyTransportOptions(chooseNetTransport, networkOut,
            networkOut == DisplayExporter.NONE ? null : screen.getEdgeTransportCap(networkOut));
        // Absent in the stored config means on, so an existing VM keeps the devices it had
        // without its file being rewritten to say so.
        swInputEnabled.setChecked(screen.isInputEnabled());
        width = (int) screen.getWidth();
        height = (int) screen.getHeight();
        applySizeText();
        if (gpuScreen) {
            rate = (int) screen.getRefreshRate();
            etDpiH.setText(String.valueOf(screen.getDpiH()));
            etDpiV.setText(String.valueOf(screen.getDpiV()));
        } else {
            rate = (int) screen.getPollHz();
        }
        applyRateText();
        // Straight through, empty included: see the field's own note. The menu is rebuilt because
        // the entry list depends on what is selected -- a stored address the scan did not find is
        // appended so it stays selectable.
        // The shared host/port widgets start on VNC's values with WebRTC's stashed, then follow
        // the stored exporter.
        listenerShown = DisplayExporter.VNC;
        vncHost = screen.getVncHost();
        var port = screen.getVncPort();
        etPort.setText(port > 0 ? String.valueOf(port) : "");
        stashedHost = screen.getWebrtcHost();
        var rtcPort = screen.getWebrtcPort();
        stashedPort = rtcPort > 0 ? String.valueOf(rtcPort) : "";
        showListenerOf(screen.getNetworkOutput());
        bindHostMenu();
        swPasswordAuth.setChecked(screen.isVncPasswordAuth());
        etPassword.setText(screen.getVncPassword());
        swTokenAuth.setChecked(screen.isWebrtcTokenAuth());
        etToken.setText(screen.getWebrtcToken());
        swH265.setChecked(!VMScreenConfig.WEBRTC_CODEC_H264.equals(screen.getWebrtcCodec()));
        var bitrate = screen.getWebrtcBitrate();
        etBitrate.setText(bitrate > 0 ? String.valueOf(bitrate) : "");
        swAdapt.setChecked(screen.isWebrtcAdapt());
    }

    void save(@NonNull DataItem config) {
        var screen = VMScreenConfig.of(config, screenId);
        // The switch stores the switch, and nothing else. It used to also write NONE over the
        // exporter of a screen it was turning off, which read back as a choice the next time the
        // editor opened: turning the device on again showed it bound to nobody, with the pick the
        // user had made gone. Every reader already asks whether a screen is on before asking what
        // it is bound to -- directly (isInputBridgeNeeded, buildScreenExportersCommand) or through
        // a filter that does (boundOf, hasAbsoluteInput) -- so "off" needs no second spelling in
        // the fields underneath, the same way the geometry below has never needed one.
        var network = getNetwork();
        screen.setEnabled(swEnabled.isChecked());
        // exporter + mirror, each output's ceiling under the key its edge lives under.
        screen.setOutputs(getLocal(), network,
            currentTransport(chooseTransport), currentTransport(chooseNetTransport));
        screen.setInputEnabled(swInputEnabled.isChecked());
        // The geometry is written whether or not the screen is on, for the same reason the VNC
        // block below keeps its values: a size typed once and then switched off should still be
        // there when the switch comes back. Only the rows this screen actually has are written --
        // a poll rate on the GPU screen would be a number nothing reads.
        screen.setWidth(width);
        screen.setHeight(height);
        if (gpuScreen) {
            screen.setRefreshRate(rate);
            screen.setDpiH(parseInt(getEditText(etDpiH)));
            screen.setDpiV(parseInt(getEditText(etDpiV)));
        } else {
            screen.setPollHz(rate);
        }
        // The VNC block keeps its values even while hidden, so a screen switched to native and
        // back finds its port and password where it left them. Only the auth switch is written
        // from the live state, since it is what decides whether the password is used at all.
        if (network == DisplayExporter.VNC) {
            screen.setVncHost(vncHost);
            var portStr = getEditText(etPort);
            screen.setVncPort(portStr.isEmpty() ? -1 : parseInt(portStr));
            var auth = swPasswordAuth.isChecked();
            screen.setVncPasswordAuth(auth);
            if (auth) screen.setVncPassword(getEditText(etPassword));
        } else if (network == DisplayExporter.WEBRTC) {
            screen.setWebrtcHost(vncHost);
            var portStr = getEditText(etPort);
            screen.setWebrtcPort(portStr.isEmpty() ? -1 : parseInt(portStr));
            var auth = swTokenAuth.isChecked();
            screen.setWebrtcTokenAuth(auth);
            if (auth) screen.setWebrtcToken(getEditText(etToken));
            screen.setWebrtcCodec(swH265.isChecked()
                ? VMScreenConfig.WEBRTC_CODEC_AUTO : VMScreenConfig.WEBRTC_CODEC_H264);
            var bitrate = getEditText(etBitrate);
            screen.setWebrtcBitrate(bitrate.isEmpty() ? 0 : Long.parseLong(bitrate));
            screen.setWebrtcAdapt(swAdapt.isChecked());
        }
    }

    /** The port typed into this row, or -1 for "let the daemon pick one". */
    int typedVncPort() {
        return typedPort(etPort);
    }

    private static int typedPort(@NonNull TextInputEditText field) {
        try {
            var portStr = getEditText(field);
            return portStr.isEmpty() ? -1 : parseInt(portStr);
        } catch (Exception ignored) {
            return -1;
        }
    }

    @NonNull
    TextInputEditText portField() {
        return etPort;
    }

    @NonNull
    TextInputEditText dpiHField() {
        return etDpiH;
    }

    @NonNull
    TextInputEditText dpiVField() {
        return etDpiV;
    }

    boolean isGpuScreen() {
        return gpuScreen;
    }
}
