// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class WindowsRegistryPathTest {

    @Test
    public void normalizeDisplayPathHandlesRootsAndAliases() {
        assertEquals("", WindowsRegistryEditorController.normalizeDisplayPath(""));
        assertEquals("", WindowsRegistryEditorController.normalizeDisplayPath("\u8ba1\u7b97\u673a"));
        assertEquals("", WindowsRegistryEditorController.normalizeDisplayPath("Computer\\"));
        assertEquals(
            "HKEY_LOCAL_MACHINE",
            WindowsRegistryEditorController.normalizeDisplayPath("HKLM")
        );
        assertEquals(
            "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft",
            WindowsRegistryEditorController.normalizeDisplayPath("\u8ba1\u7b97\u673a\\hklm/software/Microsoft\\")
        );
        assertEquals(
            "HKEY_USERS\\DefaultUser\\Environment",
            WindowsRegistryEditorController.normalizeDisplayPath("hku\\defaultuser\\Environment")
        );
        assertEquals(
            "HKEY_CLASSES_ROOT\\.txt",
            WindowsRegistryEditorController.normalizeDisplayPath("HKCR\\.txt")
        );
        assertEquals(
            "HKEY_CURRENT_CONFIG\\System",
            WindowsRegistryEditorController.normalizeDisplayPath("HKCC\\System")
        );
    }

    @Test
    public void toWintoolPathMapsVirtualAndRealKeys() {
        assertNull(WindowsRegistryEditorController.toWintoolPath(""));
        assertNull(WindowsRegistryEditorController.toWintoolPath("HKEY_LOCAL_MACHINE"));
        assertNull(WindowsRegistryEditorController.toWintoolPath("HKEY_USERS"));
        assertEquals(
            "HKLM\\SOFTWARE\\Classes",
            WindowsRegistryEditorController.toWintoolPath("HKEY_CLASSES_ROOT")
        );
        assertEquals(
            "HKLM\\SOFTWARE\\Classes\\.txt",
            WindowsRegistryEditorController.toWintoolPath("HKEY_CLASSES_ROOT\\.txt")
        );
        assertEquals(
            "HKLM\\SYSTEM\\CurrentControlSet\\Hardware Profiles\\Current",
            WindowsRegistryEditorController.toWintoolPath("HKEY_CURRENT_CONFIG")
        );
        assertEquals(
            "HKLM\\SYSTEM\\CurrentControlSet\\Services",
            WindowsRegistryEditorController.toWintoolPath("HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Services")
        );
        assertEquals(
            "HKU\\.DEFAULT",
            WindowsRegistryEditorController.toWintoolPath("HKEY_USERS\\.DEFAULT")
        );
    }

    @Test
    public void virtualAndHiveRootDetection() {
        assertTrue(WindowsRegistryEditorController.isVirtualContainer(""));
        assertTrue(WindowsRegistryEditorController.isVirtualContainer("HKEY_LOCAL_MACHINE"));
        assertTrue(WindowsRegistryEditorController.isVirtualContainer("HKEY_USERS"));
        assertFalse(WindowsRegistryEditorController.isVirtualContainer("HKEY_CLASSES_ROOT"));
        assertFalse(WindowsRegistryEditorController.isVirtualContainer("HKEY_LOCAL_MACHINE\\SOFTWARE"));

        assertTrue(WindowsRegistryEditorController.isHiveRoot("HKEY_LOCAL_MACHINE\\SOFTWARE"));
        assertFalse(WindowsRegistryEditorController.isHiveRoot("HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft"));
        assertFalse(WindowsRegistryEditorController.isHiveRoot("HKEY_CLASSES_ROOT"));
    }
}
