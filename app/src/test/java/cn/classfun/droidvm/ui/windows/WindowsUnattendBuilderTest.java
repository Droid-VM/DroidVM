// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class WindowsUnattendBuilderTest {
    @Test
    public void generatesValidEscapedUnattendXml() {
        WindowsUnattendBuilder.Options opts = new WindowsUnattendBuilder.Options();
        opts.arch = "arm64";
        opts.computerName = "WIN11-VM";
        opts.username = "Admin<1>";
        opts.password = "P&ss\"123";
        opts.autoLogon = true;
        opts.timeZone = "China Standard Time";
        opts.bypassNro = true;
        opts.skipOobe = true;
        opts.bypassHardwareChecks = true;

        String xml = WindowsUnattendBuilder.build(opts);
        assertTrue(xml.contains("processorArchitecture=\"arm64\""));
        assertTrue(xml.contains("<ComputerName>WIN11-VM</ComputerName>"));
        assertTrue(xml.contains("<TimeZone>China Standard Time</TimeZone>"));
        assertTrue(xml.contains("<Name>Admin&lt;1&gt;</Name>"));
        assertTrue(xml.contains("<Value>P&amp;ss&quot;123</Value>"));
        assertTrue(xml.contains("<AutoLogon>"));
        assertTrue(xml.contains("BypassNRO"));
        assertTrue(xml.contains("BypassTPMCheck"));
        assertTrue(xml.contains("<HideEULAPage>true</HideEULAPage>"));
    }

    @Test
    public void omitsAutoLogonWhenDisabled() {
        WindowsUnattendBuilder.Options opts = new WindowsUnattendBuilder.Options();
        opts.arch = "amd64";
        opts.username = "user";
        opts.autoLogon = false;
        opts.bypassHardwareChecks = false;

        String xml = WindowsUnattendBuilder.build(opts);
        assertTrue(xml.contains("processorArchitecture=\"amd64\""));
        assertFalse(xml.contains("<AutoLogon>"));
        assertFalse(xml.contains("BypassTPMCheck"));
    }
}
