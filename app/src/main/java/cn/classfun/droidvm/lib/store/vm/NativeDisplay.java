// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import static cn.classfun.droidvm.lib.Constants.getDataDir;
import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.util.DisplayMetrics;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;

/**
 * Shared naming for the native (crosvm android-display) backend. The daemon (launching crosvm and
 * hosting the native-display binder) and the UI (looking up the display binder / sending input)
 * both derive the service names and socket paths from here, so they agree and different VMs never
 * collide.
 *
 * The names the outside world sees hang off one per-VM root, {@link #channelKeyFromId}: a screen's
 * display service is that root plus the screen's id. The root is a pure function of the VM's UUID,
 * which is why a crosvm that died and restarted re-registers under exactly the name the app is
 * still waiting on.
 *
 * A display service is per screen, not per VM: two screens exporting natively at once would
 * otherwise want one servicemanager name for two Surfaces, and a service holds two slots (main +
 * cursor), not N.
 *
 * The input sockets split the same way, but not all of them: the relative pointer alone stays on
 * the VM root, because it has no output binding at all -- the guest compositor routes it by focus
 * and it walks from one output to the next. The multi-touch and absolute-pointer devices are per
 * screen because an absolute coordinate only means anything under one output's geometry; the
 * keyboard is per screen for a different reason, which is that input belongs to the scanout. A
 * screen's input switch has to be able to turn typing off on that screen, and a VM-wide keyboard
 * could not be turned off by any one screen -- so a keyboard the console types into is the
 * console's screen's keyboard, and a screen with input off has none at all.
 *
 * The socket <em>filenames</em> are the one set of names here that is not identity-bearing, and
 * they are deliberately terse. A unix socket address holds 107 bytes of path plus a NUL, and this
 * app's run directory already spends 35 of them ({@code /data/data/cn.classfun.droidvm/run/}); the
 * old {@code droidvm_disp_<uuid>_input_multitouch.sock} came to 106 -- one byte of headroom -- so
 * the moment the screen id joined it the per-screen names hit 115 and 111 and crosvm refused the
 * whole command line with "path must be shorter than SUN_LEN". Nothing outside this process pair
 * ever reads these names: the daemon binds the inode and crosvm is handed the path on the command
 * line it is started with, so unlike the service name and the evdev names, which the guest and the
 * user's saved mappings key on across reboots, a socket filename can be abbreviated freely.
 * {@link #inputSocketPath} therefore builds {@code dvmin_<uuid>[_<screen>]_<channel>.sock} out of
 * two-to-three-letter tags, worst case 90 bytes, and {@link #requireBindablePath} makes the
 * remaining margin a wall rather than a hope -- see its note on what bind(2) does otherwise.
 */
public final class NativeDisplay {
    /**
     * Input channels. Each maps to one crosvm {@code --input <kind>} virtio-input device and one
     * unix socket, and the UI routes to whichever the current {@code InputMode} selects
     * (multi-touch, relative mouse, or absolute single-touch tablet). Ordinals are the wire
     * channel ids shared with the daemon's InputHandler; append new channels, never renumber.
     *
     * <p>A channel is not by itself a device any more: {@link #isPerScreen} says whether the VM
     * has one of them or one per screen, so the daemon binds a socket per (screen, channel) pair
     * that exists rather than {@link #CHANNEL_COUNT} of them.</p>
     */
    public static final int MULTITOUCH = 0;
    public static final int KEYBOARD = 1;
    public static final int MOUSE = 2;
    public static final int TABLET = 3;
    /**
     * The VM's motion sensors (crosvm {@code --input motion}). Not an input mode the console
     * switches to: what a console writes here overrides the phone's own sensors, which crosvm reads
     * itself whenever nobody does (see {@link MotionSensors}). VM-wide, and bound only when the VM
     * has the device.
     */
    public static final int SENSOR = 4;
    /**
     * A screen's pen (crosvm {@code --input stylus}): the phone's stylus as a pen digitizer, with
     * its pressure, hover distance, tilt and barrel buttons. Not an input mode either: a stylus on
     * the console always goes here, whatever the fingers drive. Per screen, as the tablet: its
     * coordinates belong to one output.
     */
    public static final int PEN = 5;
    /**
     * The VM's trackpad (crosvm {@code --input trackpad[contacts=...]}): the console's fingers as a
     * multi-finger trackpad, for {@code InputMode.TRACKPAD}. The VM's rather than a screen's, as the
     * relative mouse is: a trackpad's positions are on its own surface, not on any output.
     */
    public static final int TRACKPAD = 6;
    /**
     * The VM's vibrator (crosvm {@code --input vibrator}): nothing is written to it; what the guest
     * sends back on it, the rumble it wants, is the daemon's to play on the phone's motor
     * ({@code daemon/input/host_vibrator}). The VM's, one per VM, bound only when the VM has the
     * device.
     */
    public static final int VIBRATOR = 7;
    public static final int CHANNEL_COUNT = 8;

    /**
     * Broadcast the daemon (running as root) sends to hand its INativeDisplayRootService binder to
     * the UI. A live IBinder can't cross the daemon's TCP/JSON-RPC channel, so it travels through
     * system_server as a broadcast extra instead (the same path libsu/Shizuku use), sidestepping the
     * servicemanager-find restriction an untrusted_app hits. The binder + nonce are nested in a
     * Bundle under {@link #EXTRA_BUNDLE} so AMS doesn't strip the binder from the top-level extras.
     */
    public static final String BINDER_BROADCAST_ACTION =
        "cn.classfun.droidvm.action.NATIVE_DISPLAY_BINDER";
    public static final String EXTRA_BUNDLE = "extra.bundle";
    public static final String EXTRA_BINDER = "binder";
    /** Per-attach random token; the UI only accepts a broadcast carrying the nonce it requested. */
    public static final String EXTRA_NONCE = "nonce";

    // Socket filename tags per channel (index == channel constant). "ms"/"tab" are our tags; the
    // crosvm device kinds they pair with are "mouse" (relative) and "absolute-mouse". Short
    // because the whole path has to fit sun_path (see the class note); still self-describing,
    // because the next person reading `ls run/` deserves to know which inode is the touchscreen.
    private static final String[] CHANNEL_TAGS = {"mt", "kbd", "ms", "tab", "sen", "pen", "tp", "vib"};

    /**
     * Socket filename tag per screen, positionally paired with {@link VMScreenConfig#IDS}. A
     * screen id is a word ("simplefb"); a socket name has a couple of bytes to spend on it. The
     * static check below is the wall a third screen walks into: adding an id without adding its
     * tag fails at class load rather than minting a name that overflows or collides.
     */
    private static final String[] SCREEN_TAGS = {"g0", "sfb"};

    static {
        if (SCREEN_TAGS.length != VMScreenConfig.IDS.length)
            throw new IllegalStateException("every screen id needs an input-socket tag");
    }

    @NonNull
    private static String runPath() {
        return pathJoin(getDataDir(), "run");
    }

    /** Prefix every name built here starts with; {@link #vmIdFromServiceName} reads it back. */
    private static final String NAME_PREFIX = "droidvm_disp_";

    /** Prefix of the input socket filenames; short, and not a name anything looks up by. */
    private static final String SOCKET_PREFIX = "dvmin_";

    /**
     * Bytes of {@code sockaddr_un.sun_path} on Linux -- 108, of which the last must be the NUL,
     * so 107 is the longest bindable path. Not a tunable: it is the kernel's array size.
     */
    public static final int SUN_PATH_SIZE = 108;

    /** The longest path {@link #requireBindablePath} will pass: {@link #SUN_PATH_SIZE} less NUL. */
    public static final int MAX_UNIX_PATH = SUN_PATH_SIZE - 1;

    private NativeDisplay() {
    }

    /**
     * The VM's display-channel root: the stem every per-screen service name is built on, and the
     * name a pre-screens build registered on its own. Stable across boots because the VM's UUID
     * is. Taken as a raw id rather than a config because half its callers only have the id, out
     * of an Intent extra or a service name being read back.
     */
    @NonNull
    public static String channelKeyFromId(@NonNull String vmId) {
        return fmt("%s%s", NAME_PREFIX, sanitize(vmId));
    }

    /**
     * The servicemanager name crosvm registers for one screen's native display -- the value of
     * that screen's {@code --android-display-service name=}, and what the UI looks up.
     *
     * The screen id rides in the name rather than in a separate field because the name is the
     * whole identity of a channel on both sides of the binder, and because it has to survive a
     * crosvm restart unchanged: it is derived, never allocated. The charset stays the one
     * {@link #sanitize} allows, so the name is legal both as a binder service name and inside a
     * socket filename.
     */
    @NonNull
    public static String serviceName(@NonNull VMConfig config, @NonNull String screenId) {
        return serviceNameFromId(config.getId().toString(), screenId);
    }

    /** Same as {@link #serviceName(VMConfig, String)} but from a raw VM id. */
    @NonNull
    public static String serviceNameFromId(@NonNull String vmId, @NonNull String screenId) {
        return fmt("%s_%s", channelKeyFromId(vmId), sanitize(screenId));
    }

    /**
     * The VM id a name built here belongs to, or an empty string when the name is not ours.
     *
     * The daemon uses this to decide whether a display binder is worth waiting for, so it has to
     * be the exact inverse of the two builders above -- which is why it lives next to them
     * instead of being a prefix-strip written out again at the call site.
     */
    @NonNull
    public static String vmIdFromServiceName(@NonNull String serviceName) {
        if (!serviceName.startsWith(NAME_PREFIX)) return "";
        var rest = serviceName.substring(NAME_PREFIX.length());
        for (var screenId : VMScreenConfig.IDS) {
            var suffix = fmt("_%s", sanitize(screenId));
            if (rest.endsWith(suffix))
                return rest.substring(0, rest.length() - suffix.length());
        }
        return rest;
    }

    /**
     * Whether [channel]'s device belongs to one screen rather than to the whole VM.
     *
     * <p>The two absolute devices are: their coordinates are read against one output's geometry,
     * so a VM with two screens needs two of each and the guest has to be told by hand which is
     * which. The keyboard is too, on the different ground that input is a property of the scanout:
     * the screen's input switch governs it, so it cannot be one device shared by screens that
     * disagree about whether input is on. Only the relative pointer is left VM-wide -- it has no
     * output binding, and the guest compositor sends it wherever focus is.</p>
     *
     * <p>This one predicate is what makes a channel per screen everywhere at once: it picks the
     * socket filename ({@link #inputSocketPath}), the daemon's slot key, and therefore whether the
     * screen the console names reaches the write at all. The UI already sends its screen id on
     * every channel, so a channel moving across this line needs no change on that side.</p>
     */
    public static boolean isPerScreen(int channel) {
        return channel == MULTITOUCH || channel == TABLET || channel == KEYBOARD || channel == PEN;
    }

    /**
     * The socket filename tag for [screenId], or the sanitized id itself if the screen is one
     * {@link #SCREEN_TAGS} has never heard of -- a long name the length check will catch, which is
     * the failure worth having over a short one that might collide with another screen's tag.
     */
    @NonNull
    private static String screenTag(@NonNull String screenId) {
        for (int i = 0; i < VMScreenConfig.IDS.length; i++)
            if (VMScreenConfig.IDS[i].equals(screenId)) return SCREEN_TAGS[i];
        return sanitize(screenId);
    }

    /**
     * The socket path for [channel] on [screenId] of [vmId]: {@code dvmin_<uuid>_<sc>_<ch>.sock},
     * with the screen tag left out entirely for the VM-wide channel -- so passing the empty
     * screen id for the relative pointer is exact rather than a placeholder, and no screen a
     * console could name reaches its inode.
     *
     * <p>The daemon binds these and crosvm's {@code --input ...[path=]} connects to them, and the
     * two sides agree because they call this one function rather than each composing the name and
     * the directory themselves.</p>
     *
     * <p>Terse on purpose, and safe to be terse: unlike the service name and the evdev names, this
     * string is born and dies inside one VM start -- see the class note for what the long form
     * cost. Worst case here is 90 bytes of the 107 a unix socket address holds; the margin is
     * asserted in the tests and enforced by {@link #requireBindablePath} at the bind.</p>
     */
    @NonNull
    public static String inputSocketPath(@NonNull String vmId, @NonNull String screenId,
                                         int channel) {
        var screen = isPerScreen(channel) ? fmt("_%s", screenTag(screenId)) : "";
        return pathJoin(runPath(), fmt("%s%s%s_%s.sock",
            SOCKET_PREFIX, sanitize(vmId), screen, CHANNEL_TAGS[channel]));
    }

    /**
     * Returns [path] if a unix socket can actually be bound to it, and throws naming the path and
     * its length if not.
     *
     * <p>This exists because the two ends disagree about what to do with an over-long path, and
     * both answers are bad. crosvm refuses the command line outright ("path must be shorter than
     * SUN_LEN") and the VM never starts. bind(2) as this daemon reaches it does the opposite: the
     * path is copied into a 108-byte {@code sun_path} and <em>silently truncated</em>, so the
     * daemon binds some other inode, logs a successful pre-listen, and waits forever for a crosvm
     * that was told the untruncated name -- run/ on the test phone still held two of those stubs,
     * {@code ..._simplefb_input_multito} and {@code ..._simplefb_input_tablet.}, as the only trace
     * that anything had gone wrong. So the length is checked here, before the syscall, and a name
     * that grows past the limit hits a wall with the number in the message instead of a mystery.</p>
     *
     * <p>Measured in bytes, not chars: the kernel copies bytes, and {@link #sanitize} keeps the
     * two equal only as long as every name it is fed is ASCII.</p>
     */
    @NonNull
    public static String requireBindablePath(@NonNull String path) {
        int len = path.getBytes(StandardCharsets.UTF_8).length;
        if (len > MAX_UNIX_PATH)
            throw new IllegalArgumentException(fmt(
                "unix socket path is %d bytes, over the %d sun_path allows: %s",
                len, MAX_UNIX_PATH, path));
        return path;
    }

    /**
     * The evdev name crosvm gives [screenId]'s multi-touch device -- what the guest sees as the
     * touchscreen's name, and the whole of its identity there.
     *
     * <p>Neither evdev nor HID has a field for "I belong to output N", so every guest OS maps a
     * touchscreen to an output by the device's <em>name</em>: kwin stores it by name,
     * {@code xinput map-to-output} takes it by name, Windows' Tablet PC setup remembers the one
     * it was pointed at. That makes the name the only lever there is, and it has to be a pure
     * function of the screen and never change -- rename it and the user's mapping silently stops
     * matching anything, with no error to notice.</p>
     *
     * <p>Its absolute-pointer sibling is named by {@link #tabletDeviceName} for the same reason
     * and on the same terms.</p>
     */
    @NonNull
    public static String touchDeviceName(@NonNull String screenId) {
        return fmt("DroidVM Touch (%s)", screenId);
    }

    /**
     * The evdev name crosvm gives [screenId]'s absolute-pointer (tablet) device.
     *
     * <p>Everything {@link #touchDeviceName} says applies here unchanged -- an absolute pointer is
     * as much a per-output device as a touchscreen, and the guest maps it to an output by name in
     * exactly the same places. It used to have no name at all, because crosvm's
     * {@code absolute-mouse} option had no {@code name} field and its option enum rejects unknown
     * keys, so the device fell back to crosvm's generated "Crosvm Virtio Absolute Mouse &lt;idx&gt;"
     * -- an index that counts emission order and therefore moves when another screen's input is
     * switched off, which is the one thing a mapping key must never do. crosvm takes the field
     * now, so the tablet is pinnable on the same terms as the touchscreen.</p>
     *
     * <p><b>Cross-repo seam.</b> This string is produced in two places. A natively exported screen's
     * tablet is the {@code --input absolute-mouse} the daemon emits with this name. A VNC-exported
     * screen's tablet is built by crosvm itself, behind that screen's VNC server, and crosvm names
     * it by reproducing this format -- there is no command-line key carrying it, so the format is
     * the contract. Changing the format here means changing crosvm's VNC device setup in the same
     * breath; changing only one silently unpins every guest-side mapping on the other. Which
     * screens get which is {@code CrosvmBackendInstance.nativeInputScreens}. The same seam applies
     * to {@link #keyboardDeviceName}.</p>
     */
    @NonNull
    public static String tabletDeviceName(@NonNull String screenId) {
        return fmt("DroidVM Tablet (%s)", screenId);
    }

    /**
     * The evdev name [screenId]'s keyboard carries.
     *
     * <p>A keyboard is not an absolute device and the guest binds no output to it, so unlike its
     * two siblings this name is not what a mapping keys on. It is still derived per screen, for
     * two reasons. The guest lists these side by side and a user looking at several identical
     * "DroidVM Keyboard" entries cannot tell which screen's switch turns which one off; and the
     * name is the only thing distinguishing them, since a keyboard advertises nothing else that
     * differs.</p>
     *
     * <p><b>Cross-repo seam</b>, on the same terms as {@link #tabletDeviceName} and in both
     * directions: the daemon emits this string in {@code --input keyboard[...,name=]} for a
     * natively exported screen, and crosvm builds a VNC-exported screen's keyboard itself and
     * names it by reproducing this format. Two producers, one format, and no command-line key
     * carrying it between them.</p>
     */
    @NonNull
    public static String keyboardDeviceName(@NonNull String screenId) {
        return fmt("DroidVM Keyboard (%s)", screenId);
    }

    /**
     * The evdev name [screenId]'s pen carries, for the same reason the tablet's is fixed: a pen's
     * coordinates belong to one output, and the name is how a guest is told which.
     */
    @NonNull
    public static String penDeviceName(@NonNull String screenId) {
        return fmt("DroidVM Pen (%s)", screenId);
    }

    /** The evdev name of the VM's motion sensors; one per VM, so nothing to tell apart. */
    public static final String MOTION_DEVICE_NAME = "DroidVM Motion Sensors";

    /** The evdev name of the VM's vibrator; one per VM. MUST match the daemon's. */
    public static final String VIBRATOR_DEVICE_NAME = "DroidVM Vibrator";

    /** The evdev name of the VM's trackpad; one per VM. */
    public static final String TRACKPAD_DEVICE_NAME = "DroidVM Trackpad";

    /**
     * The trackpad's fingers and units. MUST equal what the daemon passes as {@code contacts=} and
     * {@code res=}: five fingers, as many as evdev counts (BTN_TOOL_QUINTTAP) and a Windows Precision
     * Touchpad reports, and twenty units per millimetre (508 DPI, above the 300 a Precision Touchpad
     * must have).
     */
    public static final int TRACKPAD_CONTACTS = 5;
    public static final int TRACKPAD_UNITS_PER_MM = 20;

    /**
     * The trackpad's side in its units: a square as wide as the phone's screen is long, so the
     * console's surface fits it whichever way the phone is turned. From the screen's real size in
     * pixels and its physical density; the daemon sizes the device with this and the console clamps
     * to it, so both must be handed the same display's real metrics.
     */
    public static int trackpadSideUnits(@NonNull DisplayMetrics real) {
        float xdpi = real.xdpi > 0 ? real.xdpi : 160f;
        float ydpi = real.ydpi > 0 ? real.ydpi : 160f;
        float mm = Math.max(real.widthPixels / xdpi, real.heightPixels / ydpi) * 25.4f;
        return (int) Math.ceil(mm) * TRACKPAD_UNITS_PER_MM;
    }

    /** Keep socket/service names to a filesystem- and binder-safe charset. */
    @NonNull
    public static String sanitize(@NonNull String s) {
        var sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append((Character.isLetterOrDigit(c) || c == '_' || c == '-') ? c : '_');
        }
        return sb.toString();
    }
}
