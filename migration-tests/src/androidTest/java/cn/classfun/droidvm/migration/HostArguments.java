// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.migration;

import static cn.classfun.droidvm.migration.MigrationStrings.fmt;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;

/**
 * Instrumentation arguments that only the scripts/migration host runners pass.
 *
 * <p>A plain connectedAndroidTest run or an IDE run passes none of them; a test that needs one
 * is then skipped instead of failing on a null argument.</p>
 */
final class HostArguments {
    private HostArguments() {
    }

    /** The named argument; skips the calling test when the host runner did not pass it. */
    static String require(String name) {
        var value = InstrumentationRegistry.getArguments().getString(name);
        Assume.assumeTrue(fmt("Requires the %s argument from a scripts/migration host runner", name),
            value != null);
        return value;
    }
}
