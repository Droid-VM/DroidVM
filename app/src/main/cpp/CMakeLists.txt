cmake_minimum_required(VERSION 3.22.1)
project(droidvm LANGUAGES C CXX ASM)

option(DROIDVM_BUILD_PLATFORM_PROBE "Build isolated native migration platform checks" OFF)
set(DROIDVM_JSONCPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/jsoncpp")
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../../../daemon"
    "${CMAKE_CURRENT_BINARY_DIR}/native-daemon")

set(SHARED_INCLUDE_DIRS
    ${CMAKE_CURRENT_SOURCE_DIR}/jsoncpp/include
)

set(JSONCPP_SOURCES
    jsoncpp/src/lib_json/json_reader.cpp
    jsoncpp/src/lib_json/json_value.cpp
    jsoncpp/src/lib_json/json_writer.cpp
)

set(CONSOLE_SOURCES
    console/main.cpp
    console/command.cpp
    console/ipc_proto.cpp
    console/commands/ping.cpp
    console/commands/list.cpp
    console/commands/start.cpp
    console/commands/up.cpp
    console/commands/stop.cpp
    console/commands/stop_all.cpp
    console/commands/status.cpp
    console/commands/console_history.cpp
    console/commands/console.cpp
    console/commands/suspend.cpp
    console/commands/resume.cpp
    console/commands/powerbtn.cpp
    console/commands/sleepbtn.cpp
    console/commands/usb.cpp
    console/commands/version.cpp
    console/commands/help.cpp
)

add_executable(droidvm
    ${CONSOLE_SOURCES}
)

target_include_directories(droidvm PRIVATE
    ${SHARED_INCLUDE_DIRS}
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../daemon"
    ${CMAKE_CURRENT_SOURCE_DIR}/src/console
)

target_link_libraries(droidvm PRIVATE log droidvm_wire)

option(DROIDVM_BUILD_CONTRACT_TESTS "Build isolated C++ IPC client contracts" OFF)
if(DROIDVM_BUILD_CONTRACT_TESTS)
    add_executable(ipc_client_contract
        "${CMAKE_CURRENT_SOURCE_DIR}/../../androidTest/cpp/ipc_client_contract.cpp"
        console/ipc_proto.cpp)
    target_include_directories(ipc_client_contract PRIVATE ${SHARED_INCLUDE_DIRS}
        "${CMAKE_CURRENT_SOURCE_DIR}/console" "${CMAKE_CURRENT_SOURCE_DIR}/../../../../daemon")
    target_compile_features(ipc_client_contract PRIVATE cxx_std_20)
    target_link_libraries(ipc_client_contract PRIVATE droidvm_wire)
endif()

if(NOT DEFINED DROIDVM_VERSION)
    error("DROIDVM_VERSION is not defined.")
endif()
target_compile_definitions(droidvm PRIVATE DROIDVM_VERSION="${DROIDVM_VERSION}")

target_compile_options(droidvm PRIVATE -Wall -Wextra)

add_library(simpledump SHARED
    simpledump/audit_arch.c
    simpledump/disasm.c
    simpledump/main.c
    simpledump/map.c
    simpledump/registers.c
    simpledump/signals.c
)

target_compile_options(simpledump PRIVATE -Wall -Wextra -O0 -Wno-format-security -Wno-format)

add_library(compat_a13 SHARED compat/a13.cpp compat/a13.S)
add_library(compat_a14 SHARED compat/a14.cpp compat/a14.S)
add_library(compat_a15 SHARED compat/a15.cpp compat/a15.S)
add_library(compat_a16 SHARED compat/a16.cpp compat/a16.S)
add_library(compat_a17 SHARED compat/a17.cpp compat/a17.S)
target_compile_options(compat_a13 PRIVATE -Wall -Wextra -O0 -Wno-nullability-completeness)
target_compile_options(compat_a14 PRIVATE -Wall -Wextra -O0 -Wno-nullability-completeness)
target_compile_options(compat_a15 PRIVATE -Wall -Wextra -O0 -Wno-nullability-completeness)
target_compile_options(compat_a16 PRIVATE -Wall -Wextra -O0 -Wno-nullability-completeness)
target_compile_options(compat_a17 PRIVATE -Wall -Wextra -O0 -Wno-nullability-completeness)
target_link_options(compat_a13 PRIVATE
        "-Wl,--undefined=_ZTVNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--undefined=_ZTTNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--undefined=_ZNSt6__ndk113basic_filebufIcNS_11char_traitsIcEEE4openEPKcj"
        "-Wl,--undefined=_ZNSt6__ndk117bad_function_callD1Ev"
        "-Wl,--undefined=_ZTINSt6__ndk117bad_function_callE"
        "-Wl,--undefined=_ZTVNSt6__ndk117bad_function_callE"
        "-Wl,--defsym,_ZTVNSt3__114basic_ofstreamIcNS_11char_traitsIcEEEE=_ZTVNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--defsym,_ZTTNSt3__114basic_ofstreamIcNS_11char_traitsIcEEEE=_ZTTNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--defsym,_ZTINSt3__117bad_function_callE=_ZTINSt6__ndk117bad_function_callE"
        "-Wl,--defsym,_ZTVNSt3__117bad_function_callE=_ZTVNSt6__ndk117bad_function_callE"
)
target_link_options(compat_a14 PRIVATE
        "-Wl,--undefined=_ZTVNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--undefined=_ZTTNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--undefined=_ZNSt6__ndk113basic_filebufIcNS_11char_traitsIcEEE4openEPKcj"
        "-Wl,--undefined=_ZNSt6__ndk117bad_function_callD1Ev"
        "-Wl,--undefined=_ZTINSt6__ndk117bad_function_callE"
        "-Wl,--undefined=_ZTVNSt6__ndk117bad_function_callE"
        "-Wl,--defsym,_ZTVNSt3__114basic_ofstreamIcNS_11char_traitsIcEEEE=_ZTVNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--defsym,_ZTTNSt3__114basic_ofstreamIcNS_11char_traitsIcEEEE=_ZTTNSt6__ndk114basic_ofstreamIcNS_11char_traitsIcEEEE"
        "-Wl,--defsym,_ZTINSt3__117bad_function_callE=_ZTINSt6__ndk117bad_function_callE"
        "-Wl,--defsym,_ZTVNSt3__117bad_function_callE=_ZTVNSt6__ndk117bad_function_callE"
)
# Some Android 15 OEM ROMs (e.g. ColorOS 15) ship a /system/lib64/libc++.so
# predating LLVM 18's __cxa_init_primary_exception and its paired
# std::exception_ptr::__from_native_exception_pointer helper. Pull the cohesive
# exception runtime, personality routine, and exception_ptr object from NDK
# c++_static/libc++abi.a so crosvm links and unwinds consistently (matching compat_a14).
target_link_options(compat_a15 PRIVATE
        "-Wl,--undefined=__cxa_init_primary_exception"
        "-Wl,--undefined=__gxx_personality_v0"
        "-Wl,--undefined=_ZNSt13exception_ptr31__from_native_exception_pointerEPv"
)

set(LIBVNCSERVER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/libvncserver)
set(LIBVNCSERVER_INSTALL OFF CACHE BOOL "" FORCE)
set(WITH_OPENSSL  ON  CACHE BOOL "" FORCE)
set(WITH_GCRYPT   OFF CACHE BOOL "" FORCE)
set(WITH_GNUTLS   OFF CACHE BOOL "" FORCE)
set(WITH_JPEG     ON  CACHE BOOL "" FORCE)
set(WITH_PNG      ON  CACHE BOOL "" FORCE)
set(WITH_SDL      OFF CACHE BOOL "" FORCE)
set(WITH_THREADS  ON  CACHE BOOL "" FORCE)
set(WITH_ZLIB     ON  CACHE BOOL "" FORCE)
set(WITH_LZO      OFF CACHE BOOL "" FORCE)
set(WITH_SASL     OFF CACHE BOOL "" FORCE)
set(WITH_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WITH_TESTS    OFF CACHE BOOL "" FORCE)
add_subdirectory(${LIBVNCSERVER_DIR} libvncserver)

add_library(vnc_jni SHARED
    vnc/vncclient_jni.c
)

target_include_directories(vnc_jni PRIVATE
    ${LIBVNCSERVER_DIR}/include
    ${CMAKE_CURRENT_BINARY_DIR}/libvncserver/include
)

target_link_libraries(vnc_jni
    vncclient
    log
    jnigraphics
    z
)
target_compile_options(vnc_jni PRIVATE -Wall -Wextra -O2)

# Capability probe for the native-display GPU-blit provider (GpuBlitProvider.SYSTEM). Loads the
# platform Vulkan loader at runtime (dlopen, not linked) and reports which blit extensions the
# stock driver lacks, so the UI can warn before the bridge silently degrades to a CPU copy.
add_library(vkprobe SHARED vkprobe/vkprobe.cpp)
target_link_libraries(vkprobe PRIVATE droidvm_vulkan_probe)
target_compile_options(vkprobe PRIVATE -Wall -Wextra -O2)


add_executable(daemon unixhelper/daemon.c)
target_compile_options(daemon PRIVATE -Wall -Wextra -O2)

# AGP's hashed .cxx output paths change with configuration. Export only the
# intended executables to a stable variant/ABI directory for the asset task.
if(DEFINED DROIDVM_BIN_OUTPUT_ROOT)
    foreach(binary droidvm daemon droidvmd)
        set_target_properties(${binary} PROPERTIES RUNTIME_OUTPUT_DIRECTORY
            "${DROIDVM_BIN_OUTPUT_ROOT}/${DROIDVM_BUILD_TYPE}/${ANDROID_ABI}")
    endforeach()
endif()
