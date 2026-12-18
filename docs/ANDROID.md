# Megler on Android: apps of a later Android on an older one

Megler stands in for Android around an app: its own linker and C library, its own Java runtime, Android 9's libcore and
a framework that answers as Android 14 (API 34) ([ARCHITECTURE.md](ARCHITECTURE.md), [JAVA.md](JAVA.md)). Nothing of
that needs the system under it to be Windows. On an Android phone it needs nothing of the phone's Android either but its
Linux kernel, its screen, its sound and its keyboard -- so an app made for Android 14 can run on a phone of Android
4.4, with the framework, the C library and the ELF features of Android 14 that the phone's own Android does not have.
(The core is tested on Android's bionic here; the shell has not run on a phone yet: "Proven" below.)

This document says how, and what of it is **proven** (built, tested here) and what is only **expected** until it has run
on a phone.

## Why the phone's own Android cannot run such an app

An app made for a later Android meets three walls on an older one, and each is a part of Megler already:

| What the app needs | What an old Android lacks | What Megler has instead |
|---|---|---|
| `minSdkVersion` 24..34: the installer refuses it | -- | Megler installs nothing into the phone's Android: the APK is Megler's to read (`apk/`) |
| DEX 037..041 (default methods, `invoke-polymorphic`, `invoke-custom`, const-method-handle); Kotlin's and D8's desugared code calling `java.util.function`, `java.time`, `java.util.stream` | Dalvik (4.4) reads DEX 035 alone; ART 5..7 has none of the newer libcore | Megler's own Dalvik runtime, interpreter and JIT (`dvm/`), on Android 9's libcore |
| The framework of Android 8..14: `NotificationChannel`, `JobScheduler`'s later forms, `BiometricPrompt`, `WindowInsetsController`, `ActivityResultRegistry`'s calls into the platform... | Missing classes and methods: `NoSuchMethodError` | Megler's framework, which answers as API 34 (`core/framework`, `framework-overlay`) |
| Native libraries linked for API 24+: `getrandom`, `pthread_getattr_np`'s later kin, `__register_atfork`, ELF TLS (API 29), RELR (API 28), `DT_RUNPATH`, GNU hash only | The old linker refuses the library ("cannot locate symbol", "unsupported flags", "TLS") | Megler's linker (`ld/`): relocations of every kind, packed (APS2, RELR), ELF TLS of its own, and its own bionic (`bionic/`) for every name |

So the compatibility layer is Megler itself, with the phone's Android as its host, as Windows is for the Windows
shell.

## The pieces

```
┌──────────────────────────────────────────────────────────────────────────┐
│ The app (an unchanged APK, or a bundle: .apks .xapk .apkm)                │
├──────────────────────────────────────────────────────────────────────────┤
│ libmegler.so: Megler's core (core/, the same C as everywhere)              │
│   ld/ bionic/   linker and C library for the app's native code            │
│   dvm/          Java runtime: interpreter, JIT, collector, JNI            │
│   framework     Android 14's API, in the Android root (files/root)         │
│   host/         mg_host_posix.c + mg_host_android.c: the phone's bionic   │
│ + app/MeglerDroid/jni: the shell's native half                             │
│   droid_gfx.c     the app's views drawn by the phone's Skia               │
│   droid_window.c  ANativeWindow: the picture on the SurfaceView           │
│   droid_audio.c   OpenSL ES                                               │
│   droid_jni.c     input, keyboard, links, permissions, lifecycle          │
├──────────────────────────────────────────────────────────────────────────┤
│ app/MeglerDroid/java: an ordinary Android app (minSdk 19, target 23)       │
│   LibraryActivity  the apps; Add app; Install Android root; Self-test     │
│   PlayerActivity   one app in one process (:app0..:app3)                  │
│   ProfileActivity  how each app is run (Profile)                          │
│   HostGfx          android.graphics behind megler_gfx_host                │
├──────────────────────────────────────────────────────────────────────────┤
│ The phone's Android 4.4 .. 14: its kernel, Skia, SurfaceFlinger, OpenSL ES │
└──────────────────────────────────────────────────────────────────────────┘
```

### The core on the phone's bionic

`tools/build-android.sh lib <abi>` compiles the core with clang against the NDK's (r21e) headers **of the oldest
Android the ABI has**: API 19 (Android 4.4) for `armeabi-v7a` and `x86`, API 21 (5.0) for `arm64-v8a` and `x86_64`.
A function those headers mark newer is a compile error (`-Werror=implicit-function-declaration`,
`-Werror=unguarded-availability`), and the library is linked with `-z defs` against that API level's stubs of libc,
libm, libdl, liblog, libandroid, libjnigraphics and OpenSL ES: a name a phone of that Android lacks stops the build
here, where it would otherwise stop `System.loadLibrary` there. Both hash tables, no packed relocations, no TLS
segment: what Android 4.4's linker reads.

The host layer is the POSIX one the tests already run on (`host/mg_host_posix.c`, Linux under qemu), with
`MG_HOST_ANDROID` (`host/mg_host_android.[ch]`) for what differs on a phone:

- **What Android 4.4's bionic lacks.** Of the core's 174,000 lines, six calls: `epoll_create1` and `accept4` (5.0),
  `pthread_condattr_setclock` (5.0; before it bionic's own `pthread_cond_timedwait_monotonic_np`), `getifaddrs`
  (7.0; before it `SIOCGIFCONF`, `/proc/net/if_inet6` and `SIOCGIFHWADDR`). Each is the phone's own where it has it
  (`mg_android_later`: dlsym of the name), else done the other way. `-fno-builtin-stpcpy` below API 21: clang made a
  `strcpy` whose end was used into `stpcpy`, which 4.4 lacks.
- **Shared memory.** `memfd_create` is Linux 3.17's; most phones of Android 4.4 to 6 have 3.4 or 3.10. There the
  core's sections are ashmem (`ASharedMemory_create` from 8.0, `/dev/ashmem` before), whose private views are not
  copies of the region: `mg_section_map_private` copies it into anonymous memory instead.
- **The words the patched guest code reads.** The linker rewrites a library's reads of its thread pointer
  (`mrc p15, 0, rX, c13, c0, 3`; `mrs Xt, TPIDR_EL0`; `%fs:`/`%gs:`) into loads from a fixed offset of the host's
  thread pointer ([ARCHITECTURE.md](ARCHITECTURE.md), "The thread pointer"). On Linux the three words there are
  initial-exec thread-locals; a library `System.loadLibrary` loads has no ELF TLS before Android 10 (its
  thread-locals are emulated, each found by a call). So each word is a pthread key whose value bionic keeps in the
  thread's own block at one offset from the thread pointer in every thread -- in its very slots on 4.4, beside them in
  `pthread_internal_t` on 5.0 to 9, in the static TLS block's `bionic_tls` from 10 -- found once by setting the key
  to values no word near the thread pointer holds and looking for the one place that follows them, and checked on a
  second thread (`mg_android_slots_init`). On Android 9's own bionic (arm64, below) they are at +112, +128 and +144.
  From Android 10 the values are before the thread pointer (bionic's static TLS block puts `bionic_tls` first: -11052
  bytes on 32-bit ARM), out of the patched code's reach, an `ldr`'s positive offset. There, on 32-bit ARM, the words are
  a block of each thread's own that **TPIDRURW** points at -- ARM's user read/write thread register, which bionic leaves
  alone and Linux keeps per thread from 3.14 (every Android 10's kernel is later) -- read by the island's `mrc` with
  opc2 2, as it reads Windows' TEB on a phone; it is checked first that nothing holds the register and that each thread
  keeps its own. Elsewhere (ARM64 on Android 10 and later) the core makes the reads traps its fault handler answers:
  right, and slower where a library reads its thread pointer often.
- **File locks on 32-bit ARM and x86.** 32-bit bionic's `struct flock` has 32-bit offsets, `_FILE_OFFSET_BITS` does
  not change it before API 21, and the kernel's OFD locks take a `flock64` alone through `fcntl64`: they were refused,
  and two connections of one process to a database did not see each other's locks. The 64-bit structure is named
  there (`mg_flock`).
- **Stopping a thread on 32-bit bionic.** The collector stops a thread by a real-time signal and lets it go on by
  another (`mg_thread_suspend`); its handler waits with every other signal held back. 32-bit bionic's `sigset_t` is 32
  bits before API 28 and its `SIGRTMIN` is 35: `sigfillset` held back neither, the signal that lets the thread go on
  could come between the handler's look at its flag and `sigsuspend` and be lost, and the thread and the collector
  waited for each other for ever (the core's test of a thread stopped 3000 times in ARM code hung so). There the
  handler waits on the flag itself, a futex a millisecond at a time.
- **The JIT's helpers on softfp.** Android's `armeabi-v7a` passes floats in integer registers (softfp), and the core is
  compiled so on a phone, to call the phone's libc and libm as they are. The Thumb-2 JIT calls six helpers with floats
  in VFP registers (a remainder, conversions to and from long): they say `MG_VFP_CC` (`pcs("aapcs-vfp")`).

Two bionics share the process: the phone's, which the core and the shell call, and Megler's, which the app's code
calls. They never meet: the app's libraries are loaded by Megler's linker, never by `dlopen`, and their names (`libc.so`,
`liblog.so`...) are bound to Megler's functions.

### The shell

`app/MeglerDroid` is an ordinary Android app, built without Gradle by `tools/build-android-apk.sh` (aapt2, javac for
Java 7, d8 for API 19, zipalign, apksigner). Each Megler app runs in a process of its own -- PlayerActivity's four
slots, `:app0` to `:app3`, the one used longest ago, or the oldest killed when all four run -- because the core runs
one app a process (`megler_run`), as each is a Windows app of its own on Windows.

**Drawing** (`droid_gfx.c`, `HostGfx.java`). megler.h's drawing contract is Android's `Canvas` described for a shell
that is not Android; here each call goes back to the `Canvas` call it was made from, on the phone's own Skia: a canvas
of the core's is a host `Bitmap` with a `Canvas` on it, flush and touched copy between it and the core's memory
(swapping B and R: Megler's pixels are BGRA, Android's RGBA), the images the app draws are made host bitmaps once and
kept by id and version (48 MB at most, the least recently drawn let go), typefaces and shaders are Java objects.
Where the contract differs from Android it is kept: a restore leaves the matrix as last set. The window's picture goes
to the SurfaceView straight from its Bitmap (`present`), nothing read back; a picture of the core's own memory
(`present_pixels`) is swizzled into the window's buffer. Not done yet, each optional in the contract: a blurred layer
(drawn sharp), a run's outlines (`text_path`), OpenGL ES frames and TextureViews on the graphics processor.

**The window** (`droid_window.c`): `ANativeWindow` (Android 2.3), RGBX, its buffers the size the app draws at, which
a profile's resolution scale makes smaller than the view's: the phone's compositor stretches them. Only the part that
changed is copied, unless the system says the buffer lost what it had; the last picture is shown again when the
surface is made again.

**Sound** (`droid_audio.c`): the core's mix, 16-bit stereo, played by OpenSL ES (Android 2.3) out of a ring of 200 ms,
`write` waiting while more than 50 ms waits.

**Input and the rest** (`droid_jni.c`, `PlayerActivity.java`): touches (scaled to the app's surface), keys, the
mouse's wheel and hover; the phone's keyboard as the app's (an `InputConnection` over `megler_text_commit` and
`megler_text_key`, what the keyboard composes typed as it goes and taken back as it changes; `inputType` and
`imeOptions` from the field's kind and Enter); Back (`megler_back`, waited for off the UI thread); the orientation the
app asks (MEGLER_ORIENTATION_* are Android's numbers); the bars; the screen kept on; links opened in the phone's
browser, text shared through its chooser; another app started -- one of Megler's in its slot, one of the phone's as
the phone starts it; an APK an app installs added to Megler's library; permissions by the profile.

**OpenGL ES** (`droid_jni.c`, `host_gl`): the phone's own `libEGL.so` and `libGLESv2.so` are the app's, given to the
core through the hook its tests use for their stand-in (`mg_egl_set_provider`). They are of the app's ABI, so the core's
wrappers call them as they are. The core takes an EGL that is not ANGLE's the way it takes Mesa's on a Windows phone
(the flag `egl-default-display`, which the profile writes): the default display, a window surface made of pbuffers taking
turns, and -- no Direct3D texture to share here -- each frame read back and composed with the views, then handed to
`present_pixels`. Slower than a SurfaceView of its own would be (below, "What is left"), and a profile's lower resolution
makes it cheaper. The profile's `gles` "none" leaves it out for a phone whose driver ends the app.

**The Android root** Java apps run on is not in the APK (it is some 100 MB, 180 with Chromium's WebView): it is a
pack, `tools/build-android-root.sh <abi> [--no-webview]`, which Megler installs from the phone's storage
(Install Android root). An app of native code alone (a NativeActivity) needs none.

### Profiles

How each app runs is its profile: the global one (`files/profiles/default.json`) with the app's own on top
(`files/apps/<package>/profile.json`), which keeps only what was set for that app -- the editor has a box for each
setting, "own setting for this app", and a setting without it follows the global one. Settings are `Profile.FIELDS`
(a new one there is in the editor, its words in the strings: `field_<key>`, `hint_<key>`, `choice_<key>_<value>`):

| Setting | What it does | How it reaches the core |
|---|---|---|
| `sdk` | the Android the app is told it runs on: Megler's own (34), or 21..34 | the flag `sdk-<N>`: `Build.VERSION.SDK_INT`, `ro.build.version.sdk`, `android_get_device_api_level` (`drivers/mg_java.c`, `apply_profile`) |
| `device` | the device it is told of: Megler's Pixel, this phone, a mid-range one, or the properties alone | `props.txt` (this phone's `Build` fields), the flag `device-midrange` |
| `props` | any system property, `name=value` a line | `props.txt` in the app's data folder: over the defaults (`bionic/mg_bionic.c`), and `Build`'s fields that name them (`mg_props_each`) |
| `locale` | its language | `persist.sys.locale`, `megler_set_locale` |
| `scale`, `dpi` | the resolution it draws at (100..50%, stretched to the screen), its density | the shell: `megler_run_config.width`, `height`, `density_dpi` |
| `orientation`, `fullscreen` | as the app asks, or held | the shell |
| `gles` | the phone's OpenGL ES, or none | `mg_egl_set_provider`, the flag `egl-default-display` |
| `jit` | compile hot Java code | the flag `no-jit` |
| `memory` | the memory it is told the phone has | the flag `memory-<MB>` |
| `fastCores` | its busy threads on the big cores | the flag `fast-cores` |
| `gms` | microG, where it is one of Megler's apps (`com.google.android.gms`) | `megler_run_config.gms_apk_path` |
| `permissions` | grant every group, ask (remembered per app), deny | `megler_system_host.permission` |
| `flags` | any of the core's flags, one a line | files in the data folder's `flags/` |

The flags the shell writes are listed in `flags/.profile`, so that a later profile takes them away and leaves the ones
put there by hand.

## Building

```bash
bash tools/build-android.sh lib armeabi-v7a        # build/android/armeabi-v7a/libmegler.so, for Android 4.4 and later
bash tools/build-android.sh apk                    # every ABI's library, then build/android/MeglerDroid.apk
bash tools/build-android.sh tests armeabi-v7a      # the core's tests on the same build, under qemu-arm in WSL
MEGLER_ANDROID_SYSTEM=~/android9img/root \
  bash tools/build-android.sh tests arm64-v8a      # the same on a real Android's own linker and bionic (see below)
bash tools/build-android-root.sh armeabi-v7a       # build/android/megler-root-armeabi-v7a.zip
```

A real Android's bionic for the tests is in the SDK's emulator images: in WSL,
`7z x -o<dir> system.img system/bin/linker64 'system/lib64/*'` (an image of Android 9, `arm64-v8a-28_r02.zip`, has
64-bit libraries alone) and `MEGLER_ANDROID_SYSTEM=<dir>`: the tests are then linked as a phone's program and run on
that Android's linker under qemu (`-L`), as `libmegler.so` runs on a phone.

The APK carries the core's tests too: each ABI's guest test libraries and the Dalvik runtime's DEX files in
`assets/selftest`, which Library › Self-test unpacks and runs (`megler_selftest`) in a slot's process -- the tests above,
on the phone itself.

What they need: NDK r21e (`MEGLER_NDK`), LLVM (`MEGLER_LLVM`), an Android SDK with build-tools 29.0.3 and
platforms/android-30 (`MEGLER_ANDROID_SDK`), a JDK 8 (`MEGLER_JDK`), and for the tests WSL with qemu-user. SQLite and
libwebp go in where their sources are, as in the other builds (`MEGLER_SQLITE`, `MEGLER_WEBP`). The APK is signed with
a debug key made in `build/android` unless `MEGLER_ANDROID_KEYSTORE` names another.

On the phone: install `MeglerDroid.apk`, copy the root pack of its ABI to it, Megler › Install Android root, then Add
app.

## Proven

| What | State |
|---|---|
| The core and the shell's native half, built against API 19's headers and linked `-z defs` against its stubs (`armeabi-v7a`, `x86`) and API 21's (`arm64-v8a`, `x86_64`): every name it imports is in that Android | **builds**, all four ABIs: no TLS segment, both hash tables, no text relocations; 289 imports on `armeabi-v7a`, all in 4.4's libraries |
| The core's tests on a real Android's bionic: `arm64-v8a`, built for API 21, linked as a phone's program and run on **Android 9's own linker and libc** (`MEGLER_ANDROID_SYSTEM`, qemu-aarch64) | **11962 of 11963 checks pass**. The one left, `t_svc64_signal`, finds x18 changed across a system call whose signal handler ran inside it: Android 9's libc is older than the Shadow Call Stack and does not keep x18, as it does not for any app on that phone (on the NDK's libc of Android 10 the check passes). An app built with `-fsanitize=shadow-call-stack` wants an Android 10 under it |
| The same tests on `armeabi-v7a` (API 19's headers, the NDK's static libc of Android 10's layout) under qemu-arm | **11916 of 11916 checks pass**, the words in TPIDRURW's block. Getting there found the three 32-bit bionic fixes above: the SQLite lock tests (`flock64`), the thread-pointer words (TPIDRURW, after the keys' values were out of reach), and the thread stopped for ever (`sigset_t`) |
| The APK: aapt2, d8 for API 19, zipalign, apksigner | **builds and verifies** (`apksigner verify --min-sdk-version 19`) |
| The thread-pointer words found through pthread keys, on a real Android's bionic | **proven on Android 9's own** linker and libc (arm64, out of the SDK's emulator image, run under qemu-aarch64 with `-L`): +112, +128, +144 from the thread pointer, the same on a new thread; its `getifaddrs`, `pthread_condattr_setclock` and `memfd_create` taken. On the NDK's static libc (Android 10's layout) the keys are out of reach on 32-bit ARM, and TPIDRURW's block is used |
| Anything on a phone: drawing through Skia, the window, sound, input, the keyboard | **not run yet**: no phone or emulator of an old Android was at hand. The first things to look at: the Self-test (Library › Self-test, which runs the core's own checks in a slot's process), then a small Java app |

## What is left

- **OpenGL ES without reading frames back.** The frames of an app that draws with OpenGL ES are read back now
  (above). A GL view's window surface should be a SurfaceView of the shell's of its own, placed where `gl_place` says,
  and a NativeActivity's the window's own `ANativeWindow`: nothing read back. And whether the core's Mesa path holds
  on a phone's EGL -- its pbuffers, the rows' order of what it reads -- is **not run yet**.
- **Codecs, cameras, sensors, location, the microphone**: each a `megler_*_host` the phone's own Android has an API
  for (MediaCodec from 4.1, Camera, SensorManager, LocationManager, AudioRecord). None is given yet: the app is told the
  phone has none.
- **The file picker** (`megler_system_host.pick`): the phone's `ACTION_GET_CONTENT`, its files copied into the app's
  storage.
- **Installs from inside an app in several APKs** (a session's folder): only a single APK is taken now.
- **A phone of each kind**: 4.4 on 32-bit ARM (the oldest), 5.x and 6.x with ashmem, 7.x..9 on 64-bit.
