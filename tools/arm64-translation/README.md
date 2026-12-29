# ARM64 translation probe on Windows x64

This standalone executable exercises Dynarmic's A64 frontend on Windows x64. It calls a small ARM64 function with an AAPCS64 integer argument and a return address, checks a guest memory round trip, and takes the result back through a synthetic SVC. The SVC is a probe callback and does not dispatch a system call. The probe also checks that fetches from data memory and out-of-bounds stores are rejected.

## Reusing Megler's Windows host on x64

The translator already runs the original Android ARM64 ELF. The optional host
entry point lets it call the same Windows implementations that serve Megler's
x64 ELF. This applies to Desktop x64 and Xbox. Enabling it requires both the
updated Megler.exe and the updated runtime DLL. CMP 1027 requires ABI 24 for the codec changes. The optional host resolver
preserves the v24 launch structure and megler_arm64_execute_v24 entry point.
A v22 DLL must be rebuilt before packaging.

| Executable | Translator DLL | Behavior |
| --- | --- | --- |
| Updated | Updated | Calls megler_arm64_execute_host_v24 with a per-launch resolver |
| Updated | Earlier v24 | Calls the original v24 entry point |
| Earlier v24 | Updated | Uses the standalone adapters through the original entry point |

The shell still requires the matching baseline ABI export. The companion
entry point follows the same ABI number. A standalone probe needs no Megler
process. An unavailable service retains its existing adapter.

### Dispatch and ownership

The shell passes mg_core_host_symbol from the x64 ELF loader. It searches
mg_core_host_imports only. The translator chooses literal service names from
[native_host.cpp](native_host.cpp) and checks that the ARM64 ELF requested each
one. It never forwards an arbitrary guest-supplied symbol to the resolver.
Addresses stay in native code. The original thunks and guest addresses remain
stable. The log reports the number installed for the launch.

- Scalar adapters derive the native function pointer type from mg_host.h.
  Templates accept integral arguments in x0 through x7. Pointer and floating
  signatures require explicit handling. Raw ticks and their conversion are
  replaced together so a partial host cannot mix clock units.
- Memory telemetry describes the Windows process. Guest allocation limits,
  mapped pages, thread state, locks, affinity and scheduling stay virtual.
- File operations first validate the mount, read-only policy and path components.
  Native directory callbacks copy names and metadata into guest memory. Callback
  failures propagate after Windows closes the enumeration. Read-only mounts keep
  their previous enumerator because the native one can clean up old rename files.
  Open file handles remain local to the translator. Its exclusive file-copy
  operation must not use the native helper that truncates an existing target.
- Native window targets can query D3D11 options, feature level, removal reason
  and GPU budget through validated device tokens. Mesa and off-screen paths keep
  their own device policy. EGL and GLES still require guest pointer conversion.
- The [math list](../../core/src/host/win32/mg_crt_math.inc) feeds both the C
  CRT wrappers and the ARM64 floating-register adapters. Calling x64 ELF CRT
  wrappers from Windows C++ directly would use the wrong calling convention.
  The two bridges share the operation list and keep their ABI-specific calls.

### Verification scope

Static inspection of the available Xbox artifacts found all 35 selected
services in both the x64 host import table and ARM64 ELF imports. Five D3D11
bindings require a native window target. The shared math list describes 88
float and double names, of which the inspected ARM64 ELF requested 77.
The import audit recognized 461 of 461 names, including explicit unsupported
responses. These are coverage checks on existing artifacts.

The probe's runNativeHostCases uses a partial resolver to check 64-bit values,
clock fallback, guest outputs, path rejection, directory callbacks and a
three-argument floating-point call. The standalone x64 runtime DLL built
successfully with both ABI 24 exports. The translated socket backend reports
the original send error when page repair is unavailable. The bridge checks
guest buffers before calling Winsock. The probe, paired Megler build and
Desktop and Xbox launches remain pending. On a paired build, check the
original Megler host bindings log, compare a translated app with the legacy
entry point and exercise both a native window and an off-screen renderer.

## Rebuild only the runtime DLL

From the repository root on Windows x64, use Python 3.9 or newer and Visual Studio
2022 with MSVC x64 and the Windows SDK. A normal PowerShell window works.

```powershell
python tools/build-arm64-runtime.py --check
python tools/build-arm64-runtime.py
```

The first command checks paths and audits imports without compiling. The second
builds the translator with MSVC and replaces
`build/arm64-probe/Release/megler-arm64-runtime.dll` only after checking both ABI
exports. It does not invoke the Megler solution, build the Android core, run the
probe, package or deploy anything. A staged Xbox core triggers an import audit
using llvm-nm from PATH or the standard LLVM installation. Use `--core PATH`
to select another ELF.

The script locates MSVC through vswhere. It reads the cached headers and five
Release static libraries from `%LOCALAPPDATA%\Megler\arm64-sdk\x64-release`.
Use `--sdk PATH` or `MEGLER_ARM64_SDK` to select a different cache. Keep this
directory outside temporary folders and build outputs. It is local to the user
and survives cleaning the repository. Both build paths read `core-sources.txt`.

## Prepare the cache on a new machine

Use the patched Dynarmic checkout described below. Configure the CMake project
using the first two commands in the next section. Then run the following in
PowerShell. Adjust the checkout path to match the configuration.

```powershell
$source = 'C:\src\dynarmic'
$sdk = Join-Path $env:LOCALAPPDATA 'Megler\arm64-sdk\x64-release'
cmake --build build/arm64-probe --config Release --target dynarmic
if ($LASTEXITCODE) { throw 'Dynarmic build failed' }
New-Item -ItemType Directory -Force -Path "$sdk\include", "$sdk\lib" | Out-Null
Copy-Item "$source\src\dynarmic" "$sdk\include" -Recurse -Force
Get-ChildItem build/arm64-probe/dynarmic -Recurse -Filter *.lib |
    Where-Object { $_.Directory.Name -eq 'Release' -and $_.BaseName -in 'dynarmic','fmt','mcl','Zydis','Zycore' } |
    Copy-Item -Destination "$sdk\lib" -Force
python tools/build-arm64-runtime.py --check
```

Refresh headers and libraries together when changing Dynarmic or its patch.
The cache uses x64 Release libraries built with the static MSVC runtime.

## Full standalone probe build

Use an x64 Visual Studio 2022 C++ toolchain, CMake, and Boost headers. Provide a [Dynarmic checkout](https://github.com/azahar-emu/dynarmic) with its submodules initialized. The probe targets revision `a46601580d5512d324104f985b5f0209dc980ddc`. Apply the patch below to the pinned checkout before configuring. It installs the Windows exception callback before the JIT pages become executable and makes the W^X path use the AppContainer memory APIs. The probe builds separately from the Megler solution.

```powershell
git -C C:/src/dynarmic apply (Resolve-Path tools/arm64-translation/dynarmic-windows-wx.patch)
cmake -S tools/arm64-translation -B build/arm64-probe -A x64 "-DDYNARMIC_SOURCE_DIR=C:/src/dynarmic" "-DBOOST_ROOT=C:/src/boost"
cmake --build build/arm64-probe --config Release
ctest --test-dir build/arm64-probe -C Release --output-on-failure
```

## Running the ELF tests

Point `MEGLER_ARM64_CLANG` at the Android NDK's `clang.exe` during CMake configuration to build the fixture and enable `megler-arm64-elf`. This test checks the initializer, two calls that share guest state, a relocated call to the host, and rejection of an unresolved import and an ELF for a different processor.

Use `bash tools/build-desktop.sh arm64 core` to generate `build/desktop-arm64/app/megler-core.so`. Set `MEGLER_NDK` as for the existing desktop build. Point `MEGLER_ARM64_CORE` at this ELF during CMake configuration to enable `megler-arm64-core`. The probe relocates the core and calls `megler_version`, `megler_running`, and `megler_last_error` through Dynarmic. Each unresolved import gets a guest thunk that stops the probe if invoked. These entry points run before core initialization.

The same option enables `megler-arm64-core-init`. It calls `megler_init` with a dedicated test data directory, verifies the core's initial state, and calls it again to check repeated initialization. The bridge provides the memory, path, time, entropy and locking operations this test exercises on one guest thread. Imports outside that set fail if the core calls them.

To check APK inspection through the initialized core, build the fixture with `MEGLER_ARM64_CLANG` and package it with the repository's test APK generator.

```powershell
python tools/make-test-apk.py build/arm64-probe/arm64-fixture.apk --package org.megler.test.arm64bridge --label "Megler ARM64 bridge test" --lib-name megler-arm64-fixture --abi arm64-v8a --lib build/arm64-probe/libmegler-arm64-fixture.so
```

Set `MEGLER_ARM64_TEST_APK` to that APK to enable `megler-arm64-core-apk`. The x64 bridge opens the APK read-only, and the translated core returns its package name and `arm64-v8a` ABI. The ZIP sorter calls the ARM64 comparator on a separate guest stack. The inspection test stops after reading the APK report.

The loader handles one little-endian AArch64 shared object, SysV dynamic symbols, common RELA relocations, 4 KiB RELRO protection and ELF initializers. Dynamic dependencies, packed relocations and ELF TLS still need support for general Android libraries. See the [Arm ELF specification](https://github.com/ARM-software/abi-aa/blob/main/aaelf64/aaelf64.rst).

## Launching the NativeActivity fixture

Build the Android shared object with the NDK and wrap it with the existing test APK generator. The commands assume the Android NDK's LLVM toolchain directory is in `$ndk`.

```powershell
$ndk = "C:/src/android-ndk-r21e/toolchains/llvm/prebuilt/windows-x86_64"
& "$ndk/bin/clang.exe" --target=aarch64-linux-android21 "--sysroot=$ndk/sysroot" -fuse-ld=lld -fPIC -nostdlib -shared -O2 `
    "-Wl,--hash-style=sysv,--pack-dyn-relocs=none,-soname,libmegler-arm64-native.so" `
    tools/arm64-translation/native-fixture.c -landroid -llog -o build/arm64-probe/libmegler-arm64-native.so
python tools/make-test-apk.py build/arm64-probe/arm64-native.apk --package org.megler.test.arm64bridge `
    --label "Megler ARM64 NativeActivity" --lib-name megler-arm64-native --abi arm64-v8a --lib build/arm64-probe/libmegler-arm64-native.so
```

Set `MEGLER_ARM64_CORE` and `MEGLER_ARM64_LAUNCH_APK` at CMake configuration to enable `megler-arm64-native`. It follows the core's `megler_run` path through APK loading, JNI setup, the Android library loader and `ANativeActivity_onCreate` on the translated `android-main` thread. It checks the fixture's entry marker, its exit callback and status zero. The fixture has no graphics.

Build the same NativeActivity fixture with `-DMEGLER_TEST_PROCESS_FORK` and set `MEGLER_ARM64_FORK_APK` to its APK. The `megler-arm64-fork` test covers the libc and syscall paths, PID and PPID, private memory, inherited regular files with a shared offset, independent exit status, and blocking and nonblocking waits.

A forked guest resumes with only the calling thread. The scheduler copies the guest's private memory within its memory budget. It inherits regular files and standard streams. Guest-only resources such as pipes and event descriptors keep their descriptor numbers in the child, but data operations on them fail with `EOPNOTSUPP`. Writable shared mappings also make fork fail with `EOPNOTSUPP`. The bridge does not implement exec, vfork, clone flags other than SIGCHLD, process-group waits or wait4 resource accounting.

The experimental scheduler runs guest threads cooperatively in one Windows thread. It covers sleep, mutex and condition operations and keeps a guest stack and TLS per thread. To exercise player events, build a second copy of the NativeActivity fixture with `-DMEGLER_TEST_PLAYER_CONTROLS`. Put `libmegler-arm64-native.so` in its own directory, use that file with the same APK generator command, and set `MEGLER_ARM64_CONTROLS_APK` to the resulting APK. The `megler-arm64-controls` test sends resize, touch, Back, focus, pause and stop through the launcher API and checks the APK's callbacks.

## Rendering through ANGLE

Use the same NDK and APK generator for a NativeActivity that clears its window to two colors and draws two textured triangles with OpenGL ES 3. It tests instanced draws, immutable texture storage, framebuffer blits, GL fences, and EGL sync and image objects. The threaded NativeActivity fixture exercises OpenGL ES 2.

```powershell
& "$ndk/bin/clang.exe" --target=aarch64-linux-android21 "--sysroot=$ndk/sysroot" -fuse-ld=lld -fPIC -nostdlib -shared -O2 `
    "-Wl,--hash-style=sysv,--pack-dyn-relocs=none,-soname,libmegler-arm64-graphics.so" `
    tools/arm64-translation/graphics-fixture.c -landroid -llog -lEGL -lGLESv3 -o build/arm64-probe/libmegler-arm64-graphics.so
python tools/make-test-apk.py build/arm64-probe/arm64-graphics.apk --package org.megler.test.arm64bridge `
    --label "Megler ARM64 Graphics" --lib-name megler-arm64-graphics --abi arm64-v8a --lib build/arm64-probe/libmegler-arm64-graphics.so
```

Set `MEGLER_ARM64_CORE`, `MEGLER_ARM64_GRAPHICS_APK` and `MEGLER_ARM64_ANGLE_DIR` in CMake to enable `megler-arm64-graphics`. Use the directory containing the Megler x64 ANGLE build, such as `build/angle/x64/dist`. The probe loads that ANGLE build and passes its exports to the runtime DLL.

The ARM64 core and APK run through Dynarmic. The bridge forwards supported EGL and GLES calls to ANGLE on x64. It passes float arguments from AArch64 vector registers, reads the texture upload pointer from the guest stack and represents native EGL handles with guest tokens. See the [Arm procedure-call standard](https://github.com/ARM-software/abi-aa/blob/main/aapcs64/aapcs64.rst#parameter-passing-rules).

The bridge acquires the Direct3D keyed mutex for ANGLE's shared pbuffers. The test checks one 320Ã—240 BGRA frame at four sample points covering both background halves and both triangles. It also checks that the activity exits with status zero. Vertex and index arrays use GLES buffer objects. Texture uploads support common uncompressed formats with row alignment.

## Running the NDK app thread

Build the graphics fixture with the NDK's `android_native_app_glue.c` to test a threaded NativeActivity. The glue source from the NDK supplies the lifecycle callbacks, a command pipe and the `android_main` worker. The probe checks that the worker joins 20 short-lived pthreads, draws the textured frame, completes an `ALooper` timeout, receives touch and shuts down when the host asks it to stop.

```powershell
$glue = "C:/src/android-ndk-r21e/sources/android/native_app_glue"
& "$ndk/bin/clang.exe" --target=aarch64-linux-android21 "--sysroot=$ndk/sysroot" -fuse-ld=lld -fPIC -nostdlib -shared -O2 `
    -DNDEBUG -DMEGLER_TEST_NATIVE_GLUE "-I$glue" "-Wl,--hash-style=sysv,--pack-dyn-relocs=none,-soname,libmegler-arm64-glue.so" `
    tools/arm64-translation/graphics-fixture.c "$glue/android_native_app_glue.c" -landroid -llog -lEGL -lGLESv2 -lc `
    -o build/arm64-probe/libmegler-arm64-glue.so
python tools/make-test-apk.py build/arm64-probe/arm64-glue.apk --package org.megler.test.arm64bridge `
    --label "Megler ARM64 Native App Glue" --lib-name megler-arm64-glue --abi arm64-v8a --lib build/arm64-probe/libmegler-arm64-glue.so
```

Set `MEGLER_ARM64_CORE`, `MEGLER_ARM64_GLUE_APK` and `MEGLER_ARM64_ANGLE_DIR` in CMake to enable `megler-arm64-native-glue`.

## Testing an external NativeActivity app

The optional `megler-arm64-native-example` test uses an unmodified revision of [mmozeiko/android-native-example](https://github.com/mmozeiko/android-native-example/tree/df975e3edf054cce4f345da933b3a4292b48ab16). It compiles the original AArch64 source using the NDK and bundles its GLSL assets. The probe checks the triangle and background colors in multiple frames before and after a window resize and focus change. It also checks that the player polls queued events within 100 ms of a frame and that the app exits on stop.

Run `ctest -V -R "^megler-arm64-native-example$"` to see the mean time in `glReadPixels` and from its return to delivery of the frame. The second interval includes EGL state restoration, conversion to opaque top-down BGRA8 and the callback into the player. The translated core performs the conversion on the x64 host.

```powershell
git clone https://github.com/mmozeiko/android-native-example.git C:/src/android-native-example
$example = "C:/src/android-native-example"
git -C $example checkout --detach df975e3edf054cce4f345da933b3a4292b48ab16
& "$ndk/bin/clang.exe" --target=aarch64-linux-android21 "--sysroot=$ndk/sysroot" -fuse-ld=lld -fPIC -nostdlib -shared -O2 -DNDEBUG `
    "-I$glue" "-Wl,--hash-style=sysv,--pack-dyn-relocs=none,-soname,libmegler-arm64-example.so" `
    "$example/jni/main.c" "$glue/android_native_app_glue.c" -landroid -llog -lEGL -lGLESv2 -lc `
    -o build/arm64-probe/libmegler-arm64-example.so
$vertex = [IO.File]::ReadAllText("$example/assets/vertex.glsl")
$fragment = [IO.File]::ReadAllText("$example/assets/fragment.glsl")
python tools/make-test-apk.py build/arm64-probe/arm64-example.apk --package org.megler.test.arm64example `
    --label "Android Native Example" --lib-name megler-arm64-example --abi arm64-v8a `
    --lib build/arm64-probe/libmegler-arm64-example.so --asset "vertex.glsl=$vertex" --asset "fragment.glsl=$fragment"
```

Set `MEGLER_ARM64_CORE`, `MEGLER_ARM64_EXAMPLE_APK` and `MEGLER_ARM64_ANGLE_DIR` in CMake.

## Launching translated apps in Megler

Build the `megler-arm64-runtime` CMake target from the same revision as the Megler core. x64 Desktop and Xbox builds pick up the Release DLL from `build/arm64-probe/Release` and build and stage `megler-core-arm64.so` alongside it. Override the DLL path with `MEGLER_ARM64_RUNTIME_DLL` or the `MeglerArm64RuntimeDll` MSBuild property.

With the runtime included, Megler advertises `x86_64,arm64-v8a` to the Play Store. The normal installer keeps the x64 libraries when available and falls back to ARM64 libraries in a standalone APK or split bundle. Both can be converted to individual APPX packages. Play opens compatible ARM64 APKs through the translator, including those using the Java driver when the package carries the ARM64 Android framework and native libcore. Build the native libraries with `bash tools/android9-natives.sh arm64-v8a` before staging the ARM64 Android root. Guest data is stored under `LocalState/arm64-translation`. Play Store catalog behavior and packaged execution in the Xbox AppContainer still need device validation.

## Diagnosing Java and JNI startup

For a Java APK, the diagnostic runner accepts an ARM64 Android root. Prepare it with `bash tools/dvm-android-root.sh --abi arm64-v8a` after building the framework, and run:

```powershell
& build/arm64-probe/Release/megler-arm64-probe.exe --java build/desktop-arm64/app/megler-core.so example.apk build/android9/root-arm64-v8a
```

The runner boots the Android VM inside the translated core and reports failures in its host bridge. A fixture should load its ARM64 library with `System.loadLibrary`, assert the JNI result and finish its activity. Pass its success marker as the last argument to require it in the log. Use `--java-frame` to require a rendered frame as well. Use `--java-keyboard` with a fixture that requests the keyboard, checks that committing `olÃ¡!` and sending Backspace leaves `olÃ¡`, then hides the keyboard and exits. Configure the probe with `-DMEGLER_ARM64_TEST_NATIVE_GFX=ON` to use the player's Windows renderer in the Java keyboard test. With the same option, `--java-text` requires magenta glyph pixels in a presented frame from a fixture that draws text in `0xffff00ff`.

## Backend choice and integration

- Dynarmic exposes A64 CPU state, memory, exception, and SVC callbacks on Windows x64. The probe has an ELF loader and the host services and guest threads needed by the NativeActivity fixture. Packaged apps still need additional host services and integration with the Windows shell. See the [A64 API](https://github.com/azahar-emu/dynarmic/blob/a46601580d5512d324104f985b5f0209dc980ddc/src/dynarmic/interface/A64/config.h).
- The Android builds of Houdini and libndk_translation are Native Bridge providers. A provider integration would need the Android runtime callbacks, linker and namespace semantics required by the particular binary, and a compatible redistribution arrangement. It is a separate candidate. See the [Android Native Bridge interface](https://android.googlesource.com/platform/art/+/cea2f596f9/libnativebridge/include/nativebridge/native_bridge.h).
- Megler's x64 loader checks the ELF machine against its native build. Translated launches use a separate ARM64 core so the Android loader, Dalvik, and APK libraries run with the same ARM64 ABI.
- The patched allocator uses the AppContainer API partition and passed the probe on Windows x64 with write/execute separation. Megler's package already declares the codeGeneration capability. Execution inside the Xbox AppContainer still needs console validation. See [VirtualAllocFromApp](https://learn.microsoft.com/en-us/windows/win32/api/memoryapi/nf-memoryapi-virtualallocfromapp) and [VirtualProtectFromApp](https://learn.microsoft.com/en-us/windows/win32/api/memoryapi/nf-memoryapi-virtualprotectfromapp).

A candidate for the runtime is to translate an ARM64 build of the existing Android core together with its native libraries. That would keep bionic, ART and app JNI calls on the same guest ABI. The Windows shell would need thunks for the core's imports and exports, and the translated core would need a guest memory and thread model. The NativeActivity fixture starts and exits through this bridge on Windows x64. A run inside the Xbox AppContainer remains to be validated.
