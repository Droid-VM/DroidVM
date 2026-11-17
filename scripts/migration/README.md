# Device probes

The scripts in this directory check the native daemon (`droidvmd`) and its helpers on a
real Android device: against the Android framework, against the app's Java code, or
against isolated fixtures. They are manual checks. CI does not run them, and each one
needs a device and artifacts that you build first (see below).

Every probe takes `--serial <adb serial>`, works in isolated directories
(`/data/local/tmp/droidvm-*`, or the cache of the test package
`cn.classfun.droidvm.migration.test`), and writes its evidence under
`build/migration/<probe>/<nonce>/` (usually a `result.json` plus logs). Run them from the
repository root with Python 3.9 or newer and `adb` on `PATH`. Most also need:

- an arm64 device with root (`su`); the VM probes also need Gunyah;
- the DroidVM app installed and opened once, because several probes borrow its files
  (`/data/data/cn.classfun.droidvm/usr` for crosvm, kernels and qemu-img, `bin/netbox`,
  or the APK path from `pm path cn.classfun.droidvm`).

A probe that cannot run on the device or without an artifact prints a `SKIP:` line
saying why and exits with status 77, so a wrapper that only checks for success does not
count it as a pass.

## Safety

- **Never run `./gradlew :app:connectedAndroidTest` (or `connectedCheck`) on a device
  with real data.** AGP uninstalls the app under test afterwards, and with it every VM,
  disk image and setting the app holds.
- The probes install only the separate test package (`adb install -r -t`). The
  instrumentation tests in `migration-tests` that need a host runner skip themselves when
  run without one.
- On HyperOS/MIUI, `adb install` of a package the phone has not seen before needs
  on-device confirmation ("Install via USB" in Developer options, then the prompt on the
  screen). The probes give each install 60 seconds, so keep the phone unlocked and accept
  the prompt.

## Building the artifacts

The recipes below were used with NDK 28.2.13676358 and the SDK's CMake 3.22.1 (with
Ninja). Check out the submodules first (`git submodule update --init`) and run the commands
from the repository root: relative `-D` paths are resolved against the current directory.
`$NDK` is the NDK directory and `$SDK` the Android SDK directory.

### Standalone daemon and contract binaries

Most probes default to binaries in `build/migration/standalone-arm64-v8a/`: `droidvmd`,
`droidvm_config_probe`, the `droidvm_*_contract` and `droidvm_*_fixture` executables,
`droidvm_uinput_keyboard`, and `platform/android/probe/droidvm_platform_probe`.

```sh
cmake -S daemon -B build/migration/standalone-arm64-v8a -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS=-std=c++20 \
  -DDROIDVM_JSONCPP_DIR=app/src/main/cpp/jsoncpp \
  -DDROIDVM_BUILD_PLATFORM_PROBE=ON \
  -DDROIDVM_AIDL=$SDK/build-tools/34.0.0/aidl \
  -DDROIDVM_BUILD_SERVICE_TESTS=ON
cmake --build build/migration/standalone-arm64-v8a
```

The contract binaries can also be run on their own: push one to `/data/local/tmp` and run
it in `adb shell`. Most take no arguments and run as the shell user (some steps need
root). These need arguments:

| Binary | Arguments |
| --- | --- |
| `droidvm_network_lifecycle_contract` | `<tmp-dir>` |
| `droidvm_network_backend_contract` | `<netbox> <dir>` |
| `droidvm_control_http_contract` | `<tools-dir> <dir>` |

### Instrumentation APK

```sh
./gradlew :migration-tests:assembleDebugAndroidTest
```

This builds `migration-tests/build/outputs/apk/androidTest/debug/migration-tests-debug-androidTest.apk`.
The probes install it themselves. It runs as `cn.classfun.droidvm.migration.test` and
never replaces DroidVM.

### App APK

`run_config_probe.py` loads the configuration classes from the current debug APK
(`--oracle-apk`, default `app/build/outputs/apk/debug/app-debug.apk`), and
`verify_native_assets.py` inspects `app/build/outputs/apk/<variant>/`. Build them with
`./gradlew :app:assembleDebug` (or `assembleRelease`).

### C++ IPC client contract

`run_daemon_probe.py` also runs `build/migration/app-client-arm64/ipc_client_contract`,
which `app/src/main/cpp/CMakeLists.txt` builds with `DROIDVM_BUILD_CONTRACT_TESTS=ON`.
This recipe has not been verified yet:

```sh
cmake -S app/src/main/cpp -B build/migration/app-client-arm64 -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DDROIDVM_VERSION=dev -DDROIDVM_BUILD_CONTRACT_TESTS=ON
cmake --build build/migration/app-client-arm64 --target ipc_client_contract
```

### Sanitizer builds

`run_sanitizer_probe.py` runs the contracts from `build/migration/standalone-arm64-asan`
(ASan) or `standalone-arm64-asan2` (UBSan without `vptr` and `function`). The exact
configure line was not recorded. The probe expects the standalone build above with
`-DANDROID_STL=c++_shared`, the sanitizer flags, and the RUNPATH
`/data/local/tmp/droidvm-asan-libs`. It pushes the sanitizer runtimes and
`libc++_shared.so` from the NDK given by `--ndk` (default: `$ANDROID_NDK_HOME`, or
`$ANDROID_HOME/ndk/28.2.13676358`).

### Java daemon oracle APK

`run_vm_oracle_probe.py` and `run_pkg_probe.py` compare the native code with the
production Java daemon. `run_config_probe.py` needs that daemon only for its `gvswitch`
cases (`--gvswitch-oracle-apk`). The oracle is `build/migration/oracle/java-daemon-oracle.apk`,
an archived debug APK from before the Java daemon was removed (commit e94ddf05,
"refactor: remove the Java daemon").

**This APK can no longer be built from this tree.** In principle the parent of e94ddf05
still contains the Java daemon, but building an oracle from it has not been verified.
Without the APK, the first two probes skip and `run_config_probe.py` leaves out its
gvswitch cases and lists them under `skipped` in its result.

## Host-side WebUI probes

`scripts/webui/native-probe/*.mjs` drive the native HTTP/WebSocket server on the host,
not on a device:

1. Fetch the pinned libwebsockets: `python scripts/webui/native-probe/fetch_deps.py`.
2. Build the host executables with `python scripts/webui/native-probe/build.py --target
   windows` from an x64 Visual Studio developer shell. Add `--component server` for the
   probes that start the server fixture (`server-fixture.mjs`). The default transport
   component builds the small probe that `verify.mjs` runs. Output goes to
   `build/webui-native/`.
3. Run `npm ci` in `webui/` (the probes load `@playwright/test` and Vite from
   `webui/node_modules`).
4. The browser probes launch Playwright's `msedge` channel, so Microsoft Edge must be
   installed (`npx playwright install msedge` from `webui/` where it is not).
5. Run a probe with `node scripts/webui/native-probe/<probe>.mjs --exe <built executable>`.
