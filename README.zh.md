# DroidVM

![DroidVM Logo](app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp)

[简体中文](README.zh.md) | [English](README.md)

支持多种 Hypervisor 的 Android 虚拟机管理器，包括高通 Gunyah、联发科 GenieZone 和 Linux KVM。

支持的虚拟化方案：

- 高通 Gunyah（`/dev/gunyah`）
- 联发科 GenieZone（`/dev/gzvm`）
- Linux KVM（`/dev/kvm`）

在安卓设备上直接创建和管理轻量级虚拟机，享受接近原生的性能。

## 资源

- [仓库](https://github.com/Droid-VM/DroidVM)
- [Wiki](https://github.com/Droid-VM/DroidVM/wiki)
- [发布](https://github.com/Droid-VM/DroidVM/releases)

## 功能

- **多虚拟机后端支持**：[crosvm](https://crosvm.dev/) 和 [QEMU](https://www.qemu.org/)
- **UEFI 启动** Linux 或 Windows
- **GPU 加速**：VirGL、GfxStream 和 2D 软件渲染
- 内置 **VNC 客户端**，提供图形化显示访问
- **外接屏幕投屏**：通过 Android Presentation API 将虚拟机画面投射到外接屏幕（USB Type-C、Miracast 等），手机端作为触控板控制器
- **终端控制台**：完整的 ANSI/xterm 终端模拟（基于 [Termux 终端库](https://github.com/termux/termux-app)）
- 创建和编辑多种格式的磁盘镜像：**raw**、**qcow2** 等
- 磁盘操作：**调整大小**、**转换格式**、**克隆**、**优化** 和 **删除**
- **磁盘/光盘镜像下载** 和 **LXC 镜像导入** 支持
- **虚拟桥接网络**，支持 NAT、DHCP、STP 以及 IPv4/IPv6
- 通过 VirtFS (9p) 实现宿主机与虚拟机之间的 **共享目录**
- **Windows 支持**，搭配修改版 VirtIO 驱动
- **Linux Agent 操作**：修改密码等

## 环境要求

- **Android 13**（API 33）或更高版本
- **Root 权限**（Magisk、KernelSU、APatch 或类似工具）
- 固件和内核已启用硬件虚拟化的 ARM64 设备：
  - 高通：**骁龙 8 Gen 3**（SM8650）或更新 SoC，推荐 **骁龙 8 Elite**（SM8750），需启用 Gunyah
  - 联发科：**天玑 9000** 或更新 SoC，需启用 GenieZone
  - 其他 ARM64 设备：以 EL2 启动，并启用 Linux KVM
- 可用的虚拟化设备节点：`/dev/gunyah`、`/dev/gzvm` 或 `/dev/kvm`

## 构建

### 前置条件

- [Android Studio](https://developer.android.com/studio)（或 Android SDK 命令行工具），并安装：
  - SDK Platform 37
  - SDK Build-Tools 34.0.0：droidvmd 的 Binder 与音频服务由其中的 `aidl` 生成，其他版本无法替代。Android Gradle 插件只会自动安装它自己的默认 Build-Tools，因此请通过 SDK Manager 安装此版本（`sdkmanager "build-tools;34.0.0"`）
  - NDK 和 CMake 3.22.1（Android Gradle 插件可按需自动安装）
- JDK 17 或更高版本（CI 使用 JDK 21）
- [Node.js](https://nodejs.org/) 24 及 npm 10 或更高版本，用于构建 APK 内嵌的 WebUI。构建会执行 `npm ci --engine-strict`，其他 Node 主版本都会被拒绝；所需版本见 `webui/.node-version`
- Python 3.9 或更高版本，用于下载并校验固定版本的 libwebsockets 源码

Gradle 从 `PATH` 中调用 `node`、`npm` 和 `python3`（Windows 上为 `npm.cmd` 和 `python`）。如需使用其他路径，可设置 Gradle 属性 `webuiNode`、`webuiNpm` 和 `webuiPython`，例如 `-PwebuiNode=/opt/node-24/bin/node`。首次构建需要联网，以获取 npm 依赖和 libwebsockets 源码。

JVM 单元测试不需要任何原生或 WebUI 工具：

```bash
./gradlew :app:testDebugUnitTest
```

### 构建步骤

```bash
git clone https://github.com/Droid-VM/DroidVM.git
cd DroidVM
git submodule update --init --recursive
./gradlew assembleRelease
```

构建产物位于 `app/build/outputs/apk/release/`。

## 许可证

本项目基于 **GNU 通用公共许可证 v3.0** 发布。详见 [LICENSE.txt](LICENSE.txt)。
