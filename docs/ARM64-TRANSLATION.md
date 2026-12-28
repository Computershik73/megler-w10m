# ARM64 Translation in Megler on x64

Current implementation and local test status as of December 4, 2026.

## What Megler runs

Megler itself is an x64 executable on Windows Desktop and Xbox. When an APK offers compatible Android x86_64 libraries, Megler prefers native execution. When a compatible APK requires ARM64 libraries, Megler can launch an AArch64 Android core under Dynarmic inside the x64 process. This supports NativeActivity apps and Java apps that load native libraries through JNI, provided the Megler package includes the required ARM64 Android runtime.

Dynarmic translates the AArch64 machine code in Android ELF files. The ARM64 Megler core, the Android environment, and the APK's native libraries share the same guest ABI. Java classes still execute in Megler's Java/Dalvik runtime. A Java app can load an ARM64 shared library with `System.loadLibrary`, execute `JNI_OnLoad`, invoke a native method, and receive its return value or a callback into Java. The current implementation uses Dynarmic and a separate ARM64 core. Houdini and libndk_translation are alternative Android Native Bridge providers outside this implementation.

## ABI selection, Play Store, and APPX conversion

When the translator is included, the x64 Android environment advertises `x86_64,arm64-v8a` for APK selection. The installer prefers x86_64 libraries and can fall back to ARM64 in a standalone APK or a bundle with splits. Package analysis and split handling remain part of the normal installation process. Compatible apps can also be converted to individual APPX packages through Megler's normal workflow. The APPX uses an x64 Windows host, and translation takes place when the APK launches.

Advertising ARM64 is one part of Play Store selection. Catalog visibility, availability by device and account, and installation directly through Google Play still need validation in the target environment. The OpenTTD test explicitly forced ARM64 execution with a F-Droid APK that also includes other ABIs.

## Components

| Component | Responsibility |
| --- | --- |
| `app/Megler/shell/Arm64Runtime.cpp` | Checks whether the translation components are available, determines whether an app can launch, and connects the translator to the player's window, controls, audio, and keyboard. |
| `core/include/megler_arm64_runtime.h` | Defines the contract between the x64 player and the translator DLL. The current launch ABI is 24. Rebuild the DLL with the core when the layout of megler_run_config changes. |
| `tools/arm64-translation/runtime_api.cpp` and `core_runtime.cpp` | Receive the player configuration, load the ARM64 core, and forward session events. |
| `guest_elf.cpp`, `guest_cpu.h`, and `guest_scheduler.h` | Map ELF images, resolve relocations, run A64 code through Dynarmic, and schedule guest threads. |
| `core_bridge.cpp` | Bridges host services, arguments, and buffers between the Android guest and Windows. |
| `graphics_bridge.cpp` and `java_graphics_bridge.cpp` | Connect EGL and OpenGL ES to the x64 graphics driver and Java drawing to the Windows renderer. |
| `core/framework-overlay/megler/Abis.java` | Exposes the supported ABIs to the Android environment. |

The guest uses its own virtual addresses and import thunks to call host functions. The translator checks buffer bounds and permissions before forwarding calls. Worker stacks occupy a separate address range from the guest heap. The current configuration limits charged guest memory to 640 MiB, individual heap blocks to 128 MiB, and guest worker contexts to 192. Worker stacks count toward the same memory limit. The scheduler shares execution time between guest threads and exposes suspended thread registers to Java's garbage collector.

Page reservations of at least 16 MiB use Windows virtual memory with a separate 16 GiB address reservation limit per guest. Only committed pages in those ranges count toward the 640 MiB budget. Private snapshots copy committed runs and preserve the gaps. Smaller reservations retain their full charge.

Bounty of One 1.0.244 uses 256 MiB Unity arenas. Its ARM64 code stores this size at offset 0x178 and passes it to the reservation callback before initializing the arena. The previous 128 MiB range limit rejected such requests. The Xbox log recorded a null write at libunity.so+0x175388, without recording the callback result. Confirmation on the console is pending.

The graphics bridge forwards supported EGL and OpenGL ES operations to x64 ANGLE and delivers pixels to the player. Java drawing uses the Windows renderer, with Direct2D and DirectWrite exercised by the text tests. Tests also exercised touch, focus, pause, resize, text entry, Backspace, and `System.exit`. The graphics bridge covers a subset of OpenGL ES operations. The translated network bridge uses Megler’s Winsock backend for sockets, DNS and interface queries. DNS lookups run off the guest scheduler. The Windows player supplies its network profile at launch. Translated apps verified name resolution, TCP transfer and shutdown, and an HTTPS GET using the Android TLS stack on the Windows desktop.

## Building and packaging

For a DLL-only rebuild with a prepared SDK, run `python tools/build-arm64-runtime.py`
from the repository root. Use `--check` to verify paths without compiling.
See the [runtime guide](../tools/arm64-translation/README.md) for cache setup
and overrides. The remaining steps cover the full toolchain and packaging.

1. Use Visual Studio 2022 with the x64 C++ tools, CMake, Boost, and the Android NDK for the guest core. Prepare Dynarmic with its submodules at revision `a46601580d5512d324104f985b5f0209dc980ddc` and apply `tools/arm64-translation/dynarmic-windows-wx.patch`. The patch adapts executable JIT memory to AppContainer APIs and separates writable and executable states.
2. Configure the CMake project in `tools/arm64-translation` for x64 with `DYNARMIC_SOURCE_DIR` and `BOOST_ROOT`. Build the Release target `megler-arm64-runtime` in `build/arm64-probe`.
3. For Java apps, prepare the framework and ARM64 Android libraries using `tools/build-framework.sh`, `tools/android9-natives.sh arm64-v8a`, and `tools/dvm-android-root.sh --abi arm64-v8a`. This requires the NDK, JDK, Android SDK components used by the project tools, and the Android 9 system image.
4. Desktop x64 includes the translator by default in Visual Studio and direct APPX builds. Build the DLL first with `python tools/build-arm64-runtime.py`. The default path is `build/arm64-probe/Release/megler-arm64-runtime.dll`. Override it with `MeglerArm64RuntimeDll` in MSBuild or `MEGLER_ARM64_RUNTIME_DLL` in the environment. Set the value to `0` to omit the translator on Desktop x64. Xbox still discovers the DLL in Visual Studio and requires an explicit path for direct script builds.
5. When the DLL is available, the packaging script builds and stages `megler-core-arm64.so`. When libcore staging is enabled, it also includes the `android-arm64` root with the available dependencies. Translated apps store their data under `LocalState/arm64-translation`.

See [the translation probe README](../tools/arm64-translation/README.md) for the CMake commands and optional test suite parameters. This integration applies to x64 hosts. Megler's native ARM configurations do not use the translation DLL.

## Virtual child processes on x64

The translated ARM64 core and the runtime DLL must be built together. The
scheduler keeps a separate memory snapshot and CPU for each child. During
`execve`, the new image installs its initial stack using
`mg_thread_stack_limits`. The binding saves the old bounds when requested and
updates only the running guest thread. Guest stacks are mapped eagerly, so
`mg_thread_stacks_lazy` reports zero lazy allocations and growth events.

For a virtual child, `PTRACE_TRACEME` registers the parent in the scheduler.
The root and a second request from the same child get `EPERM`. This is limited
to registration. It does not provide a full debugger, trace stops on exec,
or support for inspecting other processes. An abnormal child halt now logs
the virtual PID and the translator's failure description before wait returns
the signal status.

## Verified behavior

- The local ARM64 suite passed all 11 tests, covering CPU execution, memory access and page protection, ELF loading, core initialization, NativeActivity, ANGLE, audio, and player events.
- Java tests confirmed a round trip from Java through ARM64 JNI and back, text rendering, keyboard input, and exit through `System.exit(0)`.
- OpenTTD 14.1.rev128 executed `JNI_OnLoad` and `SDL_main` in ARM64. In the interactive Windows x64 test, the menu opened, touch input activated **New Game**, the game generated a 256×256 map, and the zoom control responded during gameplay. Frame-rate samples after entering the map were about 6–8 FPS at 960×540.
- Caching guest memory region lookups reduced the median from 273 ms to 89 ms in an isolated benchmark of 20 million accesses. OpenTTD startup still took more than a minute in the measured runs.
- A texture upload failure after releasing the current EGL context was reproduced and fixed. The isolated graphics test passed with the fix. Stopping OpenTTD through the probe still exceeded the shutdown deadline.

## Current limitations and diagnostics

The desktop test established that an offline OpenTTD session is playable through the translator. Broader app compatibility, Play Store catalog behavior, clean shutdown in OpenTTD, and deployment and execution on a physical Xbox still need validation or additional work. The local DLL was updated for both x64 Visual Studio configurations. These tests did not generate an APPX.

Use `megler-arm64-probe.exe --java <ARM64 core> <APK> <ARM64 Android root> [log marker]` to isolate Java and JNI startup. To test the graphics path of a real APK, configure `MEGLER_ARM64_TEST_NATIVE_GFX=ON` and use `--android-app <ARM64 core> <APK> <ARM64 Android root> <x64 ANGLE directory> [log marker]`. The probe reports missing imports, memory faults, presented frames, and guest thread state on timeout. After the core has gained host functions, `python tools/arm64-translation/unbound.py <ARM64 core>` names those the translator does not bind yet: it stops at the first call of one. In the Megler player, translator messages carry the `arm64:` prefix.



## Translated CPU exits and memory

The x64 translator runs Android code in Dynarmic. The CPU stops on raw Linux AArch64 `svc #0` and resumes inside the ARM64 core at `mg_arm64_translated_syscall`. The bridge passes x0–x5, the syscall number from x8 and the address of the calling instruction. The core uses its existing Bionic dispatcher, including its Android file paths and negative errno results. A saved guest context follows the scheduled thread through a yield or fork. On return, only x0 carries the result. An older core without this export rejects the call. Host import thunks and the guest return sentinel use separate SVC numbers.

Jadyx's `src/core/arm/dynarmic/arm_dynarmic_64.cpp` illustrates separating supervisor calls from CPU faults and specializing instruction reads. Megler uses its own Android syscall table and memory model. Aligned instruction reads reuse a segment index and check current execute permissions. They never retain a host pointer across an unmap. The translator treats YIELD, WFI and WFE as cooperative scheduling points. SEV and SEVL are hints. This does not model hardware event latches.

Run `megler-arm64-probe.exe` without arguments for CPU, fault, mapping, write-watch and fork checks. Run it with `--init <megler-core-arm64.so>` to verify the actual core. For a split APK, place its selected splits in a sibling directory named after the base file with `.splits` appended, for example `base.apk.splits/`. Both the Java and Android graphics probes discover it automatically.
