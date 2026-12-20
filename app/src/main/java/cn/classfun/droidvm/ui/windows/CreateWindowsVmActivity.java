// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.ui.windows;

/** Windows-VM entry point backed by the shared Windows image creation wizard. */
public final class CreateWindowsVmActivity extends WindowsImageCreateActivity {
    @Override
    protected boolean isWindowsVmMode() {
        return true;
    }
}
