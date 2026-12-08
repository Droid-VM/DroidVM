// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.main.settings;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;

import static cn.classfun.droidvm.lib.Constants.DATA_DIR;
import static cn.classfun.droidvm.lib.utils.StringUtils.pathJoin;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import cn.classfun.droidvm.lib.data.HostKernel;
import cn.classfun.droidvm.lib.data.SocIdentity;

/**
 * Decides which host kernel modules apply to <b>this</b> device.
 *
 * <p>The KMI directory already answers "which kernel", and that is only half the question: every
 * module shipped so far is Gunyah/Qualcomm work that does nothing on a MediaTek or Tensor phone,
 * and a module written for those later would be just as wrong here. So each module carries a match
 * rule, and only modules whose rule passes are listed at all.
 *
 * <h3>Rules</h3>
 * Rules live in {@code usr/lib/modules/match.json}, shipped next to the {@code .ko} files by the
 * repo that builds them, so a new module for a new vendor needs no app change:
 * <pre>
 * { "version": 1,
 *   "modules": {
 *     "gunyah_host_share": { "soc_vendor": ["qualcomm"] },
 *     "mtk_whatever":      { "soc_vendor": ["mediatek"], "soc_model_prefix": ["MT69"] } },
 *   "names": {
 *     "gunyah_host_share": "Gunyah Host Share" } }
 * </pre>
 * The key is a module-name <b>prefix</b> (so {@code udmabuf} covers {@code udmabuf_gki_6.6}) and
 * the longest matching key wins. Within a field the values are alternatives (OR); across fields
 * every field must pass (AND). An empty rule matches everything.
 *
 * <p>{@code names} maps the same prefixes to the human title the module's card shows
 * ({@link #displayName}). It is a top-level section, not a rule field, on purpose: an unknown
 * field <em>inside</em> a rule makes the rule fail (below), so an older app reading a newer
 * file would stop listing every named module -- whereas it never looks at extra top-level keys.
 *
 * <p>Supported fields: {@code soc_vendor} (tokens from {@link SocIdentity}), {@code soc_model}
 * (exact, case-insensitive), {@code soc_model_prefix}, {@code kernel_below} and
 * {@code kernel_at_least} (a {@code major.minor} series, compared numerically -- 6.6 is below
 * 6.18). <b>A field this app does not know makes the rule fail</b>, rather than being skipped: a
 * newer rule file narrowing a module by something we cannot evaluate must not end up listing it
 * anyway -- an insmod on the wrong device is a kernel panic, so the safe default is to say no.
 *
 * <p>A field we know but cannot <em>read</em> is the opposite case and goes the opposite way: if
 * {@code uname} says nothing, a {@code kernel_below} rule still passes. Not knowing which kernel
 * this is must not hide a module the phone may well need -- the cost of listing one it does not
 * is a card nobody presses, and the cost of hiding one is a VM that will not start.
 *
 * <p>The app also ships {@code assets/match.json} in the same format. It carries the rule for
 * GH-Hugepage-Reserve -- which has no {@code .ko} and so no prebuilt to ride on -- and doubles as
 * the answer for prebuilts older than {@code match.json}, which only ever contained Qualcomm
 * modules. The device file wins where both describe a module.
 */
public final class KernelModuleMatch {
    private static final String TAG = "KernelModuleMatch";
    private static final String DEVICE_RULES =
        pathJoin(DATA_DIR, "usr", "lib", "modules", "match.json");
    private static final String BUILTIN_RULES = "match.json";
    /** GH-Hugepage-Reserve's key in the built-in rules; it ships no .ko to name it. */
    static final String HUGEPAGE = "gh_hugepage_reserve";

    @Nullable
    private static volatile JSONObject deviceRules;
    @Nullable
    private static volatile JSONObject builtinRules;
    @Nullable
    private static volatile JSONObject deviceNames;
    @Nullable
    private static volatile JSONObject builtinNames;
    private static volatile boolean loadTried;

    private KernelModuleMatch() {
    }

    /** Read both rule files once. Does file I/O and getprop: call off the main thread. */
    static synchronized void preload(@NonNull Context ctx) {
        if (!loadTried) {
            loadTried = true;
            var builtin = parse(readAsset(ctx));
            builtinRules = builtin == null ? null : builtin.optJSONObject("modules");
            builtinNames = builtin == null ? null : builtin.optJSONObject("names");
            SocIdentity.vendor(); // warm the cache while we are off the main thread anyway
        }
        // The device file is retried until it is actually read, and only then latched. It lives
        // in the extracted payload, so "not there" and "not there YET" are the same failure at
        // this level -- readDeviceFile's own comment says so -- and latching the first attempt
        // makes a temporary state permanent for the life of the process. That is what happened:
        // something asked before the payload finished extracting, the rules stayed null, and
        // every later call fell back to the built-in copy, which silently dropped nproc_guard
        // from the module list because the built-in had no rule for it.
        //
        // The asset above is different and stays a one-shot: it ships inside the APK, so a
        // failure there is real and will not fix itself by being asked again.
        if (deviceRules == null) {
            var device = parse(readDeviceFile());
            if (device != null) {
                deviceRules = device.optJSONObject("modules");
                deviceNames = device.optJSONObject("names");
            }
        }
    }

    /** Does this module (normalized .ko basename) apply to this device? */
    static boolean allows(@NonNull String moduleName) {
        var rule = ruleFor(moduleName);
        if (rule == null) {
            // Every shipped module has a rule (the build refuses otherwise), so this is a .ko we
            // know nothing about. Saying no keeps a stray file out of a list whose buttons insmod.
            Log.w(TAG, fmt("no match rule for %s; not listing it", moduleName));
            return false;
        }
        return eval(rule, moduleName);
    }

    /** GH-Hugepage-Reserve is a Magisk module, not a .ko, but the same rules decide it. */
    static boolean allowsHugepage() {
        var rule = ruleFor(HUGEPAGE);
        return rule != null && eval(rule, HUGEPAGE);
    }

    /**
     * Is there anything here for this device at all? The setup wizard skips its kernel-module page
     * entirely when there is not -- on a phone none of these modules were written for, the page
     * would be a list of nothing with instructions to load it. Settings still opens the list; it
     * just shows the empty state. Does I/O: call off the main thread.
     */
    public static boolean anyApplicable(@NonNull Context ctx) {
        preload(ctx);
        return allowsHugepage() || !KernelModuleManager.list(ctx).isEmpty();
    }

    /**
     * Was this module written for exactly this SoC: does its rule narrow by model, not just by
     * vendor or kernel? Where there is such a module it is the one the device cannot do without
     * (on the XRING O1, Xhee2KVM is what provides {@code /dev/kvm} at all), so the list leads
     * with it. Only meaningful for a module {@link #allows} has let through.
     */
    static boolean namesThisSoc(@NonNull String moduleName) {
        var rule = ruleFor(moduleName);
        return rule != null && (rule.has("soc_model") || rule.has("soc_model_prefix"));
    }

    /**
     * Is a module written for exactly this SoC among the ones present? The setup wizard asks
     * this on the XRING O1, where its kernel-module page is about that one module and has
     * nothing worth a step without its file. Does I/O: call off the main thread.
     */
    public static boolean anyForThisSoc(@NonNull Context ctx) {
        preload(ctx);
        for (var mod : KernelModuleManager.list(ctx))
            if (namesThisSoc(mod.name)) return true;
        return false;
    }

    /**
     * Human title for this module from the files' {@code names} sections, resolved like the
     * rules (longest prefix, device file first), or null when neither file names it -- the
     * caller then falls back to something derived from the module name itself.
     */
    @Nullable
    static String displayName(@NonNull String moduleName) {
        var fromDevice = longestPrefixString(deviceNames, moduleName);
        return fromDevice != null ? fromDevice : longestPrefixString(builtinNames, moduleName);
    }

    /** Longest-prefix rule for this module: device file first, then the app's built-in. */
    @Nullable
    private static JSONObject ruleFor(@NonNull String moduleName) {
        var fromDevice = longestPrefix(deviceRules, moduleName);
        return fromDevice != null ? fromDevice : longestPrefix(builtinRules, moduleName);
    }

    @Nullable
    private static String longestPrefixString(@Nullable JSONObject names, @NonNull String name) {
        if (names == null) return null;
        String best = null;
        int bestLen = -1;
        for (var it = names.keys(); it.hasNext(); ) {
            var key = it.next();
            if (key.length() > bestLen && name.startsWith(key)) {
                var value = names.optString(key);
                if (!value.isEmpty()) {
                    best = value;
                    bestLen = key.length();
                }
            }
        }
        return best;
    }

    @Nullable
    private static JSONObject longestPrefix(@Nullable JSONObject rules, @NonNull String name) {
        if (rules == null) return null;
        JSONObject best = null;
        int bestLen = -1;
        for (var it = rules.keys(); it.hasNext(); ) {
            var key = it.next();
            if (key.length() > bestLen && name.startsWith(key)) {
                var rule = rules.optJSONObject(key);
                if (rule != null) {
                    best = rule;
                    bestLen = key.length();
                }
            }
        }
        return best;
    }

    private static boolean eval(@NonNull JSONObject rule, @NonNull String moduleName) {
        for (var it = rule.keys(); it.hasNext(); ) {
            var field = it.next();
            switch (field) {
                case "soc_vendor":
                    if (!anyEquals(rule.optJSONArray(field), SocIdentity.vendor())) return false;
                    break;
                case "soc_model":
                    if (!anyEquals(rule.optJSONArray(field), SocIdentity.model())) return false;
                    break;
                case "soc_model_prefix":
                    if (!anyPrefixOf(rule.optJSONArray(field), SocIdentity.model())) return false;
                    break;
                case "kernel_below":
                    if (!kernelBelow(rule.optString(field), true)) return false;
                    break;
                case "kernel_at_least":
                    if (!kernelBelow(rule.optString(field), false)) return false;
                    break;
                case "comment":
                    break;
                default:
                    Log.w(TAG, fmt("rule for %s uses unknown field '%s'; this app cannot"
                        + " judge it, so not listing the module", moduleName, field));
                    return false;
            }
        }
        return true;
    }

    /**
     * Is the running kernel's series below {@code threshold}, when that is what {@code want}
     * asks for? ({@code kernel_at_least} is the same question with {@code want} false.)
     *
     * <p>A version neither side can be read from passes either way -- both callers are
     * narrowing a module to some kernels, and not knowing which one this is must not be what
     * hides it. See the class note.</p>
     */
    private static boolean kernelBelow(@NonNull String threshold, boolean want) {
        var cmp = HostKernel.compareSeries(HostKernel.majorMinor(), threshold);
        return cmp == null || (cmp < 0) == want;
    }

    private static boolean anyEquals(@Nullable JSONArray values, @NonNull String actual) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++)
            if (actual.equalsIgnoreCase(values.optString(i))) return true;
        return false;
    }

    private static boolean anyPrefixOf(@Nullable JSONArray values, @NonNull String actual) {
        if (values == null) return false;
        var lower = actual.toLowerCase(Locale.ROOT);
        for (int i = 0; i < values.length(); i++) {
            var p = values.optString(i);
            if (!p.isEmpty() && lower.startsWith(p.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    @Nullable
    private static JSONObject parse(@Nullable String json) {
        if (json == null) return null;
        try {
            return new JSONObject(json);
        } catch (Exception e) {
            Log.w(TAG, "unparseable match rules", e);
            return null;
        }
    }

    @Nullable
    private static String readAsset(@NonNull Context ctx) {
        try (var in = ctx.getAssets().open(BUILTIN_RULES)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "no built-in match rules", e);
            return null;
        }
    }

    @Nullable
    private static String readDeviceFile() {
        try (var in = new FileInputStream(DEVICE_RULES)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null; // prebuilt predates match.json, or is not extracted yet
        }
    }
}
