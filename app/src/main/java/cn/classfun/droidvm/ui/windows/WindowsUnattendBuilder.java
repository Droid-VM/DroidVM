// SPDX-License-Identifier: GPL-3.0-or-later
package cn.classfun.droidvm.ui.windows;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Builds a clean Windows unattended answer file (unattend.xml) for first-boot
 * specialize and oobeSystem passes.
 */
public final class WindowsUnattendBuilder {
    public static final class Options {
        public String arch = "arm64";
        public String computerName = "";
        public String username = "";
        public String password = "";
        public boolean autoLogon = false;
        public String timeZone = "";
        public String locale = "";
        public boolean bypassNro = true;
        public boolean skipOobe = true;
        public boolean bypassHardwareChecks = true;
    }

    private WindowsUnattendBuilder() {}

    @NonNull
    public static String build(@NonNull Options opts) {
        String arch = "amd64".equalsIgnoreCase(opts.arch) ? "amd64" : "arm64";
        String computerName = safeTrim(opts.computerName);
        String username = safeTrim(opts.username);
        String password = opts.password == null ? "" : opts.password;
        String timeZone = safeTrim(opts.timeZone);
        String locale = safeTrim(opts.locale);

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<unattend xmlns=\"urn:schemas-microsoft-com:unattend\">\n");

        // specialize pass
        boolean needSpecialize = !computerName.isEmpty() || !timeZone.isEmpty()
            || opts.skipOobe || opts.bypassNro || opts.bypassHardwareChecks;
        if (needSpecialize) {
            sb.append("  <settings pass=\"specialize\">\n");
            if (!computerName.isEmpty() || !timeZone.isEmpty()) {
                sb.append("    <component name=\"Microsoft-Windows-Shell-Setup\" processorArchitecture=\"")
                    .append(arch)
                    .append("\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">\n");
                if (!computerName.isEmpty()) {
                    sb.append("      <ComputerName>").append(xmlEscape(computerName)).append("</ComputerName>\n");
                }
                if (!timeZone.isEmpty()) {
                    sb.append("      <TimeZone>").append(xmlEscape(timeZone)).append("</TimeZone>\n");
                }
                sb.append("    </component>\n");
            }
            if (opts.skipOobe || opts.bypassNro || opts.bypassHardwareChecks) {
                sb.append("    <component name=\"Microsoft-Windows-Deployment\" processorArchitecture=\"")
                    .append(arch)
                    .append("\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">\n");
                sb.append("      <RunSynchronous>\n");
                int order = 1;
                if (opts.bypassNro) {
                    appendSyncCmd(sb, order++, "BypassNRO",
                        "reg add HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\OOBE /v BypassNRO /t REG_DWORD /d 1 /f");
                }
                if (opts.skipOobe || opts.bypassNro) {
                    appendSyncCmd(sb, order++, "SkipZDP",
                        "reg add HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Setup\\OOBE /v SkipZDP /t REG_DWORD /d 1 /f");
                }
                if (opts.bypassHardwareChecks) {
                    appendSyncCmd(sb, order++, "BypassTPM",
                        "reg add HKLM\\SYSTEM\\Setup\\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f");
                    appendSyncCmd(sb, order++, "BypassSecureBoot",
                        "reg add HKLM\\SYSTEM\\Setup\\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f");
                    appendSyncCmd(sb, order++, "BypassRAM",
                        "reg add HKLM\\SYSTEM\\Setup\\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f");
                }
                sb.append("      </RunSynchronous>\n");
                sb.append("    </component>\n");
            }
            sb.append("  </settings>\n");
        }

        // oobeSystem pass
        boolean needOobe = opts.skipOobe || opts.bypassNro || !username.isEmpty()
            || !timeZone.isEmpty() || !locale.isEmpty();
        if (needOobe) {
            sb.append("  <settings pass=\"oobeSystem\">\n");
            if (!locale.isEmpty()) {
                String escapedLocale = xmlEscape(locale);
                sb.append("    <component name=\"Microsoft-Windows-International-Core\" processorArchitecture=\"")
                    .append(arch)
                    .append("\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">\n");
                sb.append("      <InputLocale>").append(escapedLocale).append("</InputLocale>\n");
                sb.append("      <SystemLocale>").append(escapedLocale).append("</SystemLocale>\n");
                sb.append("      <UILanguage>").append(escapedLocale).append("</UILanguage>\n");
                if (!"en-US".equalsIgnoreCase(locale)) {
                    sb.append("      <UILanguageFallback>en-US</UILanguageFallback>\n");
                }
                sb.append("      <UserLocale>").append(escapedLocale).append("</UserLocale>\n");
                sb.append("    </component>\n");
            }
            sb.append("    <component name=\"Microsoft-Windows-Shell-Setup\" processorArchitecture=\"")
                .append(arch)
                .append("\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">\n");
            if (!timeZone.isEmpty()) {
                sb.append("      <TimeZone>").append(xmlEscape(timeZone)).append("</TimeZone>\n");
            }
            if (opts.skipOobe || opts.bypassNro) {
                sb.append("      <OOBE>\n");
                if (opts.skipOobe) {
                    sb.append("        <HideEULAPage>true</HideEULAPage>\n");
                    if (!username.isEmpty()) {
                        sb.append("        <HideLocalAccountScreen>true</HideLocalAccountScreen>\n");
                    }
                    sb.append("        <HideOEMRegistrationScreen>true</HideOEMRegistrationScreen>\n");
                    sb.append("        <ProtectYourPC>3</ProtectYourPC>\n");
                    sb.append("        <SkipMachineOOBE>true</SkipMachineOOBE>\n");
                    sb.append("        <SkipUserOOBE>true</SkipUserOOBE>\n");
                }
                if (opts.bypassNro) {
                    sb.append("        <HideOnlineAccountScreens>true</HideOnlineAccountScreens>\n");
                    sb.append("        <HideWirelessSetupInOOBE>true</HideWirelessSetupInOOBE>\n");
                }
                sb.append("      </OOBE>\n");
            }
            if (!username.isEmpty()) {
                sb.append("      <UserAccounts>\n");
                sb.append("        <LocalAccounts>\n");
                sb.append("          <LocalAccount wcm:action=\"add\" xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\">\n");
                sb.append("            <Name>").append(xmlEscape(username)).append("</Name>\n");
                sb.append("            <Group>Administrators</Group>\n");
                sb.append("            <Password>\n");
                sb.append("              <Value>").append(xmlEscape(password)).append("</Value>\n");
                sb.append("              <PlainText>true</PlainText>\n");
                sb.append("            </Password>\n");
                sb.append("          </LocalAccount>\n");
                sb.append("        </LocalAccounts>\n");
                sb.append("      </UserAccounts>\n");
                if (opts.autoLogon) {
                    sb.append("      <AutoLogon>\n");
                    sb.append("        <Enabled>true</Enabled>\n");
                    sb.append("        <Username>").append(xmlEscape(username)).append("</Username>\n");
                    sb.append("        <Password>\n");
                    sb.append("          <Value>").append(xmlEscape(password)).append("</Value>\n");
                    sb.append("          <PlainText>true</PlainText>\n");
                    sb.append("        </Password>\n");
                    sb.append("      </AutoLogon>\n");
                }
            }
            sb.append("    </component>\n");
            sb.append("  </settings>\n");
        }

        sb.append("</unattend>\n");
        return sb.toString();
    }

    private static void appendSyncCmd(@NonNull StringBuilder sb, int order, @NonNull String desc, @NonNull String cmd) {
        sb.append("        <RunSynchronousCommand wcm:action=\"add\" xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\">\n");
        sb.append("          <Order>").append(order).append("</Order>\n");
        sb.append("          <Description>").append(xmlEscape(desc)).append("</Description>\n");
        sb.append("          <Path>").append(xmlEscape(cmd)).append("</Path>\n");
        sb.append("        </RunSynchronousCommand>\n");
    }

    @NonNull
    private static String safeTrim(@Nullable String s) {
        return s == null ? "" : s.trim();
    }

    @NonNull
    public static String xmlEscape(@NonNull String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&apos;"); break;
                default: out.append(c); break;
            }
        }
        return out.toString();
    }
}
