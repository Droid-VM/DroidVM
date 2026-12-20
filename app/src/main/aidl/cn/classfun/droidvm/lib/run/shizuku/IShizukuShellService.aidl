// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright DroidVM contributors
// Additional permissions apply; see ADDITIONAL-PERMISSIONS in the repository root.
package cn.classfun.droidvm.lib.run.shizuku;

import android.os.Bundle;

interface IShizukuShellService {
    void destroy() = 16777114;

    Bundle exec(String command) = 1;
    boolean writeFile(String path, in byte[] data, int mode) = 2;
    byte[] readFile(String path) = 3;
    String[] listFiles(String dirPath) = 4;
    boolean fileExists(String path) = 5;
    long fileLength(String path) = 6;
    byte[] readFileRange(String path, long offset, int maxLen) = 7;

    String extractBinariesFromApk(String apkPath, String destRoot, String abi, in String[] names) = 10;
    String extractLibrariesFromDir(String nativeLibDir, String destRoot) = 11;
    boolean needsExtractPrebuiltFromApk(String apkPath, String destRoot, in String[] supportedAbis) = 12;
    String extractPrebuiltFromApk(String apkPath, String destRoot, in String[] supportedAbis) = 13;

    Bundle openTerminalBridge(String command) = 30;
    int getTerminalBridgeExitCode(String token) = 31;
}
