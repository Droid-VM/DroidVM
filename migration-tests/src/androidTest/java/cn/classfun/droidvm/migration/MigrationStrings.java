// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.migration;

import java.util.Formatter;
import java.util.Locale;

/** The app's StringUtils.fmt(); this self-contained test module cannot depend on the app. */
final class MigrationStrings {
    private MigrationStrings() {
    }

    static String fmt(String format, Object... args) {
        return new Formatter(Locale.ROOT).format(format, args).toString();
    }
}
