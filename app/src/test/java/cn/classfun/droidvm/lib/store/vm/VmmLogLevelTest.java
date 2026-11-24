// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.store.vm;

import static cn.classfun.droidvm.lib.utils.StringUtils.fmt;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import cn.classfun.droidvm.lib.store.base.DataItem;

/**
 * The {@code log_level} key: its default and the filters its parser accepts or refuses (defect D60).
 *
 * <p>A VM nobody touched carries no key and reads as crosvm's own {@code info}, and only a
 * non-default level has a filter at all, so the native daemon adds no {@code --log-level} for it.
 * A value that is not a filter is refused by the parser rather than passed on -- env_logger never
 * fails a parse, so a typo forwarded to crosvm is a silently ignored directive and a dig that
 * finds nothing. Where the flag lands on the command line is the native daemon's to test
 * ({@code daemon/vm/crosvm_command.cpp}, {@code log_level()}).</p>
 */
public final class VmmLogLevelTest {
    private static DataItem vm() {
        return VMConfig.createWithCustomizeDefaults(null).item;
    }

    // --- the default -----------------------------------------------------------------------

    @Test
    public void aVmThatNeverAskedForALevelHasNoFilter() {
        var item = vm();
        assertNull("a fresh config must not carry the key",
            item.opt(VmmLogLevel.KEY, null));
        assertEquals(VmmLogLevel.DEFAULT, VmmLogLevel.get(item));
        assertNull(VmmLogLevel.filterFor(item));
    }

    @Test
    public void theDefaultSpeltOutIsStillNoFilter() {
        // "unset" and "info" are the same command line, not two spellings of it: crosvm's own
        // default is info (src/crosvm/cmdline.rs), so emitting it would only add a token.
        var item = vm();
        VmmLogLevel.set(item, "info");
        assertEquals("info", VmmLogLevel.get(item));
        assertNull(VmmLogLevel.filterFor(item));

        var upper = vm();
        VmmLogLevel.set(upper, "INFO");
        assertNull(VmmLogLevel.filterFor(upper));
    }

    @Test
    public void aBlankValueIsTheDefault() {
        var item = vm();
        item.set(VmmLogLevel.KEY, "   ");
        assertEquals(VmmLogLevel.DEFAULT, VmmLogLevel.get(item));
        assertNull(VmmLogLevel.filterFor(item));
    }

    // --- refusals ---------------------------------------------------------------------------

    @Test
    public void aValueThatIsNotAFilterIsRefusedByTheParser() {
        // A bare word must BE a level. env_logger would read "verbose" as a module named verbose
        // and log nothing new, which is the failure this catches: the dig would come back empty
        // with no line to say why.
        for (var bad : List.of(
            "verbose",              // not a level name
            "Debgu",                // a typo of one
            "debug,",               // a trailing comma
            "info,,debug",          // a doubled one
            "=debug",               // no target
            "media=verbose",        // a target with a level that is not one
            "media=",               // a target with no level
            "media debug",          // a space, which would be two argv tokens
            "debug /x",             // ditto, on the regex side
            "debug/",               // a '/' with no regex
            "$(id)",                // shell-shaped
            "--foo"                 // flag-shaped
        )) {
            assertFalse(bad, VmmLogLevel.isValid(bad));
            var e = assertThrows(bad, IllegalArgumentException.class, () -> VmmLogLevel.parse(bad));
            assertTrue(fmt("the refusal must name the key and the value: %s", e.getMessage()),
                e.getMessage().contains(VmmLogLevel.KEY) && e.getMessage().contains(bad));
        }
    }

    @Test
    public void anOverlongValueIsRefused() {
        assertFalse(VmmLogLevel.isValid(fmt("debug,%s=off", "a".repeat(300))));
    }

    @Test
    public void theSetterRefusesRatherThanStoringSomethingUnusable() {
        var item = vm();
        assertThrows(IllegalArgumentException.class, () -> VmmLogLevel.set(item, "verbose"));
        assertNull("nothing may be stored by a refused set",
            item.opt(VmmLogLevel.KEY, null));
    }

    @Test
    public void aBadStoredValueIsRefusedByFilterFor() {
        // A hand-written vms.json or an old config can hold anything. filterFor throws so the
        // daemon can say which value it dropped.
        var item = vm();
        item.set(VmmLogLevel.KEY, "verbose");
        assertThrows(IllegalArgumentException.class, () -> VmmLogLevel.filterFor(item));
    }

    // --- the filters a dig actually uses -----------------------------------------------------

    @Test
    public void everyFilterTheRigDocumentsIsAccepted() {
        for (var good : List.of(
            "off", "error", "warn", "info", "debug", "trace", "TRACE",
            "debug,disk=off",
            "info,devices::virtio::media=debug",
            "info,devices::virtio::media::pool=trace,disk=off",
            "warn,crosvm=debug",
            "info,base=debug",
            "debug/media_host"
        )) {
            assertTrue(good, VmmLogLevel.isValid(good));
            assertEquals(good, VmmLogLevel.parse(good));
        }
    }

    @Test
    public void aRequestedLevelIsItsOwnFilter() {
        var item = vm();
        VmmLogLevel.set(item, "debug");
        assertEquals("debug", VmmLogLevel.filterFor(item));
        VmmLogLevel.set(item, "info,devices::virtio::media=debug");
        assertEquals("info,devices::virtio::media=debug", VmmLogLevel.filterFor(item));
    }
}
