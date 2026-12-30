# Status

What has been seen working, and where. "Device" means an iOS device; nothing
is claimed for one until it has run there.

## 2026-10-28: the first day

**Built, not yet run on a device.** The test device (an iPad 2 with iOS 6.1,
jailbroken) was not connected.

- The core builds for armv7 / iOS 6 with Android's calling convention
  (docs/IOS-ABI.md): the command-line tests (`tools/ios-run-tests.sh`, 2.6 MB) and
  the app (`tools/build-ios.sh`, a 1.3 MB .deb).
- `tools/ios-check-abi.sh`: 232 functions of iOS called from the core, none
  whose arguments the two conventions place differently.
- `tools/ios-check-imports.py`: the program imports 411 symbols, none of those
  known to have come after iOS 6.
- The shared core still passes where it came from: megler-ios's tools/linux-tests.inner.sh
  (gcc, qemu-arm; now `tools/build-tests.sh arm`): 2332 checks, 1 failed -- `add_fixtures` of the Dalvik
  runtime's tests, whose DEX fixtures Megler's tools/build-dvm-fixtures.sh
  makes and this repository does not have yet; nothing this port changed.
- ETC textures where the GPU has none (iOS's OpenGL ES 2, PowerVR SGX): decoded
  in the core and given as RGB 565 or RGBA8, and the app told
  GL_OES_compressed_ETC1_RGB8_texture (ndk/mg_gltex.c, iOS only). On OpenGL ES
  3 an ETC1 level goes as ETC2 RGB8. Not yet seen on a device.
- A guest test of r9 across calls into the host (`t_r9_kept`, in
  core/tests/guest/t_basic.c): on Linux it passes by itself; on iOS it is
  what the entry stubs are for.

## 2026-10-28: the first runs on a device

iPad 2 (iPad2,2), iOS 6.1.3, PowerVR SGX 543, jailbroken; over USB.

- The core's tests (`tools/ios-run-tests.sh`): **2332 checks, 1 failed**, the
  same one as under qemu (the Dalvik tests' DEX fixtures). Executable memory,
  guest libraries in Thumb and ARM mode, the guest thread pointer (pthread key
  through TPIDRURO), r9 across calls into the host, threads, signals, sockets,
  files. The first run's 37 other failures were Darwin's differences, fixed
  (fdopendir, EISDIR, POLLHUP, ping sockets, executable shared memory).
- The app (`tools/ios-play.sh`): Megler opens, the demo (NativeActivity,
  OpenGL ES 2, OpenSL ES) runs at **60 frames a second** at 768x1024 and its
  frames are right (build/play/shots: upright, colours in order), sound
  buffers go to RemoteIO at the rate they are played. Seen by me through
  frames written by the flag `shots`; not yet looked at or listened to by a
  person.
- Leaving with Home and coming back: the app's drawing is held while Megler is
  not in front, and goes on at 60 frames a second after; no crash.

What it took (each in app/ios, said where it is done):

- `[CATransaction flush]` after each frame: the app draws on a thread with no
  run loop, where the present's transaction was never committed; three
  frames, then one a second.
- r9 kept on the layer's own threads: a thread is given its guest block before
  it first runs guest code (`mg_code_entry`); the demo's sound callback
  faulted writing through r9.
- The window's focus given to the core (`megler_set_focused`).
- No OpenGL shader cache: an app in /Applications has it in the shared
  Caches, and iOS kills an app suspended while holding its lock (0xdead10cc).

## 2026-10-28: an app written in Java (AIDA64 2.22, armeabi-v7a)

Runs on the iPad 2: the Dalvik runtime on Android 9's libcore and its
natives (libjavacore, libopenjdk, ICU, conscrypt), Megler's framework built
here (tools/build-framework.sh), the app's own native libraries. Its window
is drawn by app/ios/MGGfx.m -- Android's Canvas on CoreGraphics, its text
with CoreText in Android's Roboto, image files through ImageIO -- and shown
from the pictures the core composes (present_pixels), its GLSurfaceView's
frames composed under the views. Two panes, the dark theme, Russian text
(the device's language and time zone are given to the core). The Android
root is put on the device by tools/ios-android-root.sh (66 MB, no WebView).

Slow: the first layout takes about 6 seconds (the interpreter runs at ~14 M
instructions a second on an A5), later screens about 2; the process holds
~105 MB. Not yet tried by a person.

Not yet tried: touch by a person, sound by ear, a real game (Unity).

## 2026-10-28: what the Windows 10 Mobile shell gives a Java app

Ported from the W10M shell (app/Megler), each on iOS's own
frameworks, and checked on the iPad 2 with the Java test apps
(tools/build-test-app.sh, put in /var/mobile/Media/Megler/.tests) driven by
the unattended-run flags px-S-X-Y, key-S-C and text-S-WORD
(tools/ios-play.sh takes them as steps):

- Keyboard (MGKeyboard.m): demos.apk's Typing screen got text, a number with
  a decimal point, Done and Next; the field's kind picks iOS's keyboard type
  and Return key, its height goes to the core.
- Status bar and insets, links, sharing, installing and launching an APK,
  now-playing and the remote-control keys, location, battery (MGSystem.m).
  Location asks with requestWhenInUseAuthorization on iOS 8 and later;
  not yet seen answering an app, since the test app does not ask.
- MediaCodec (MGCodec.m): H.264 by VideoToolbox, which iOS 6.1 already has
  as a public framework; AAC and MP3 by AudioConverter; no H.265 on 32-bit
  ARM. data.apk's codec steps pass but codec-mp3, which counts one block
  more than frames: Apple's MP3 decoder holds back its 529-frame delay and
  will not be told not to ('prop'); the sound and its times are right.
- Films and sounds in files (MGMedia.m, AVAssetReader): MediaPlayer with
  M4A and OGG played to the end.
- Cameras (MGCamera.m, AVFoundation): both found, the back one streams
  1280x720 NV12 to the preview. The camera test app's steps that expect the
  test shell's 320x240 stand-in fail here, as they should.
- Name servers: dnsinfo.h's DNS_PTR unions laid out as iOS's ABI has them
  (every resolver read as having none before).

data.apk: 111 steps ok; the six that fail expect the test shell's own
answers (its accent colour, no cameras, a set location, a list of the
phone's apps) or are codec-mp3.

## 2026-10-29: the rest of the W10M shell

Each checked on the iPad 2 (the commits say how):

- Apps in several APKs (.apks, .xapk, .apkm) unpacked in the library into
  X.apk and X.apk.splits; the splits test app ran from both bundles.
- The device's folders in the apps' storage (MGStorage.m): DCIM to read;
  Download, Documents, Music, Movies, Pictures in /var/mobile/Media/Megler.
  The checks' page: storage 123 checks and net 16, none failed.
- Settings, Megler's and each app's own: surface size (renderCap), language
  and region, location (or a place set by hand), light or dark, accent.
- The app page: Add to Home Screen, Settings, Clear data, Remove.
- The device's apps for launchers (phone-apps, apps_dir); microG and the
  services framework given to apps when the library has them (not tried:
  no microG APK on the device yet).
- Every APK an app of its own, as on W10M (MGSeparateApps.m): Megler is the
  library, and /Applications/Megler-<package>.app (Megler's executable through
  a link, the app's name, icon, bundle id and URL scheme) runs the APK at once
  in a process of its own, beside Megler and the other apps. Same data folder,
  so the same app data and one shared storage for all. Made and taken away by
  app/ios-helper/megler-helper.c (setuid root) and uicache: the icons come
  without a respring. Seen on the iPad 2: six apps made from the library,
  AIDA64 and Cool Reader run from their own; Megler's library ran beside.
  (The web clips of the day before are gone: iOS 6.1 showed them only after
  a respring.)
- A Java app whose media session plays is heard in the background
  (UIBackgroundModes audio, Playback): Megler was seen running 30 s in the
  background. Not yet seen: the lock screen's controls reaching the app in
  the background (Activator's play/pause went elsewhere).

Not ported: the W10M shell's AppX making (megler_appx_*: Windows only), its
Device Portal installer, and the three-tap menu (Back held gives it here).

## 2026-12-18: the codex core (4a49aed6)

The core is codex/microg-classloaders at 4a49aed6, the day's commits included (then megler-ios's core/UPSTREAM), with the
iOS changes merged three ways. Seen on the iPad 2:

- The core's tests: **6286 checks, 2 failed** -- the Dalvik tests' DEX fixtures (as before) and once a select of a
  loopback socket and a pipe that returned with the pipe alone (it passed in the four runs before). What it took, each
  in a commit of its own:
  - iOS starts threads with FPSCR's FZ and DN set: cleared at the core's entries, the caller's put back.
  - iOS 6's sigreturn puts back neither the VFP registers nor FPSCR: the signal handlers keep all of them
    (mg_call_signal). A guest's loop holding a value in s0 across an interruption had ended early.
  - iOS 6 ignores SA_ONSTACK (SIGILL and SIGBUS ran on the thread's own stack): memory given back with madvise stays
    readable and writable, zero, as Linux's MADV_DONTNEED, so that no fault is due on a page the kernel cannot write.
  - Entries that keep r9 for EGL's turn thunks (code made at run time) and libart.so's OpenCommon; mg_host_caller
    for the shims that ask who called them.
  - The svc way out of Go's ARM code reads the thread pointer with TPIDRURO's low bits cleared (the A5's second core).
  - A file handle's locks bind the other handles of this process (SQLite's connections), as Linux's OFD locks.
  - Sockets: a refused connection is writable; datagram ports shared by SO_REUSEADDR (Darwin's SO_REUSEPORT).
  - A foreign folder listed with its stats in one call (F_GETPATH).
  - (Then) no libraries' code shared between scopes: Mach's copy of a section is a snapshot, and the codex core fills a
    text after its views are made. Done the next day, below.
- The app (package 0.1.0-52) with the codex framework (tools/ios-android-root.sh): the demo at 60 frames a second,
  AIDA64, Cool Reader, MAX (its phone number page), V4K (its news page, "access token has expired"), MobiOffice (its
  home page), each in a process of its own (MGSeparateApps.h), no crash report.
- The device's sensors (MGSensors.m, CoreMotion): AIDA64 lists five, and reads them.
- Sent to the background, an app writes its files out and lets its databases go (megler_settle_*).

## 2026-12-19: libraries' code shared, the microphone, the screen, the system's questions

Seen on the iPad 2:

- Libraries' code shared between an app's processes (ld/mg_ld_text.c's texts): a view of a section is the section
  itself, and a part given write access is made the process's own in place first (vm_map's copy over it,
  VM_FLAGS_OVERWRITE). The core's tests: **6362 checks, 1 failed** (the DEX fixtures), the shared-text tests among them
  ("540 KB of text shared with scope 60's copy").
- The microphone (MGAudio.m, an AudioQueue): AudioRecord at 16 kHz mono heard the room (app/ios-tests/hosts).
- The screen (MGPlayerViewController.m, megler_display_host): the app's orientation turns the iPad, and every turn
  gives the app its new surface and rotation as a configuration change (the screen test app's onConfigurationChanged at
  1024x768, rotation 1; AIDA64 relaunched upright and on its side); brightness and staying on while the app is in front.
- Permissions, the picker and the camera, an app uninstalled, adb's question (MGAsk.m, MGPicker.m): with a person
  answering, the permissions granted, a file picked from /sdcard's browser copied for the app, megler.test.hello
  uninstalled and gone from the phone's apps and the home screen. Then by the script (tools/ios-play.sh's pick- and
  answer- steps): the file picked read by the app; the camera's photo given as a picture; /sdcard/Download given as a
  document tree with its entries; an uninstall declined; adb's question asked of a computer's adb (connected over USB
  through usbmuxd) and allowed once, then adb shell ran.
- Another app started out of sight for an app's request (MGBackground.m, megler_system_host.background_app): with the
  core's lvlclient and its stand-in Play Store (com.android.vending), the client stayed in front, the Play Store was
  launched suspended by SpringBoard, took the visit in 4.4 s, answered five licence checks as the app's calls, and ended
  when the visit was let go.
- iOS 6 traps: the device locks while an app no longer keeps it on, and an app opened then starts in the background
  (tools: Activator's libactivator.lockscreen.dismiss unlocks it).

## 2026-12-19: one repository, one core

Megler for iOS is built from this repository now, from the core every other platform has (codex c7c3af7f with the iOS
changes on it, each a commit of its own), and no longer from a copy that fell behind (megler-ios). Seen on the iPad 2
with it:

- The core's tests: **11743 checks, 0 failed** -- the first run with the Dalvik tests' DEX fixtures, which megler-ios
  never had, and which found two things:
  - Java's remainder of doubles was wrong: iOS 6's fmod(x, x) is not 0 for an x near DBL_MAX. fmod is the core's own on
    iOS (core/src/host/mg_ios_libm.c), for the interpreter, the JIT and Android code alike.
  - The JIT cache's checks of a file changed under the run expect code run from the file's view, which iOS has none of
    (mg_file_map_code): left out there.
- The stubs' blob (core/src/arm/mg_stubs_blob.h) had been left as the core had it before the iOS port: the 64-bit
  division stubs kept no r9, and guest code that held a value in r9 across a division lost it (the AAudio test faulted
  with r9 = 0). Assembled again from mg_stubs.S (tools/gen-stubs.sh).
- The app, package 0.1.0-60, built by tools/build-ios.sh from this tree, with this tree's framework
  (tools/build-framework.sh, then tools/ios-android-root.sh): AIDA64 shows its System page, the demo draws at 60 frames
  a second, Cool Reader opens its reader and turns the iPad upright; no fault, no crash report.
- The same tree on the other systems: tools/build-tests.sh win and arm pass; the touched core files compile for Linux
  (gcc), Android (clang, API 19) and QNX (qcc).

## 2026-12-19, evening: the library as the other platforms have it

Seen on the iPad 2 (package 0.1.0.0-68, a development build):

- Google Play (MGGoogle.h): asked at the library's first start, in Russian; answered yes, Google Play services
  (26.41.31, armeabi-v7a) and Google Play Store (53.7.23) were taken into the library and made apps of their own. Play
  Store ran with Google's own Google Play services hosted and showed its front page; Sign In started the account's flow:
  the check-in succeeded (an Android ID) and AccountIntroActivity came up. There the iPad ran out of memory -- the process
  had 208 MB, with Play Store's second process (quick_launch) in it -- before the sign-in page (Chromium's WebView,
  tools/ios-android-root.sh --webview); iOS hung for minutes and usbmuxd went away. Signing in with Google needs more
  memory than an iPad 2 has, or a lighter way there; untried on a device with 1 GB.
- The library itself was ended by iOS (150 MB) as it read its APKs' reports with Google's apps in it: the reports are
  kept on disk now (MGCore.m), and a second start read none.
- Update All: a new build of Megler made all eight apps of their own again (their stamp has its build); the library's
  Google apps are the same files as Megler's, so nothing of theirs was read.
- Android Settings (MGPlatformApps.h): put in the library once, made an app of its own; it opened its main page in
  Russian, with the device's battery (85 %) and storage (46.87 GB free).
- Updates (MGOta.h): Check Now reached api.github.com with iOS 6's own TLS (302 KB of releases) and said GitHub has no
  Megler for iOS yet; a release asset (Megler.cer) came through GitHub's redirect to its storage, its size and SHA-256
  GitHub's; the helper's update mode installed this package over itself as mobile, and refused a file outside
  <data>/ota, another name and a path with "..". Not tried: an offer and its install from a real iOS release (none yet).
  The device has no curl: the fallback was not needed.
- App Permissions (MGPermissions.h): MAX's page lists its groups and who decides each; the hosts test app's request
  asked the microphone and the camera in Russian with the app's name (Allow kept, the camera's second no for good), and
  the page then said so. A question in an app of its own had come up as its keys until Megler's files were looked for in
  Megler.app itself (MGMeglerFolder).

## 2026-12-27: Google's sign-in, Play Store, the core after 0.1.0.1014

Seen on the iPad 2 (iOS 6.1.3, 512 MB), packages 0.1.0.0-111 to 120, the owner signing in:

- The owner's Google account was added in Google Play services' own app, and Android Settings lists it. After "Accept"
  Google's page said that something went wrong, though the account was there: it came some fifty seconds after the page had
  asked for it. The memory's count, which took two fifths of a core meanwhile, is mended; the sign-in was not made again
  since, nor from Settings and back.
- Play Store (53.7) opens on its front page and scrolls. What kept it from there, by its log of that morning:
  - threads had no priorities, and its main thread shared two cores evenly with a hundred of Google Play services';
  - every collection stopped the app while it marked (no write watch): 14 s of the first three minutes, now 3;
  - 256 descriptors, all taken after eight minutes: 4096 now (156 open after three minutes);
  - iOS's fair mutex: 25,000 switches of threads a second at the Java heap's lock, now 200 to 1,900.

  Its front page was whole between 120 and 150 s after the start with the first three mended, and before 60 s with the
  fourth -- its texts may have been kept from the run before, so that part of this is the cache's. The main thread is idle
  for four fifths of the time from then on. While the list is thrown and new rows are made it draws 1.5 to 10 frames a
  second, one frame of 1.1 s among them.
- 130 MB of addresses and some 250 MB of memory in use after three minutes: a longer use was not tried with these.
- On the core of join4-1227 (2348530a4): the ARM suite passes whole (22,700 and 22,220 checks); on the iPad the runtime and
  its collector (6,997), the write watch, the locks and the packed malloc pass. The whole of the core's tests was not run
  there on this core.

## 2026-12-28: scrolling and memory, packages 121 to 127

Seen on the iPad 2 (iOS 6.1.3, 512 MB): Google Play's front page scrolled by the same eight strokes from 150 s after the
start, each package's first start.

| Package | Frames a second | Main thread, ms a frame | Drawing + showing, ms | Memory to be had (kern.memorystatus_level) |
|---|---|---|---|---|
| 120 | 3.4 | 154 | 60.6 + 28.8 | not read |
| 125 | 6.5 | 72 | 12.0 + 1.0 | 19% |
| 127 | 7.5 | 51 | 16.8 + 1.6 | 34 to 29% |

- The window of a Java app is drawn on the graphics processor (MGCanvasGL.m); the flag gfx-soft has CoreGraphics draw it, as
  before. Strokes, and little else, are still CoreGraphics', kept as textures.
- With package 122 iOS ended Google Play while Reddit was being downloaded: 331 MB in the process, 35 MB left in the
  machine, 20 MB of addresses. No crash report is written then; the log ends in the middle of a line.
- iOS has no swap. The runtime's tables lie behind a file of the process's own (mg_mem_alloc_paged; the flag
  tables-in-memory: not), and the framework's DEX files and the JIT's caches are read from theirs. The kernel counts such
  pages with those it can give, and wrote them out under pressure in a program made for that.
- Still in memory alone in Google Play after two and a half minutes: the Java heap 101 MB, malloc 89 (78 in the default
  zone's blocks), threads' stacks 42 of addresses, the graphics processor's buffers 26.
- A download and its installation (Reddit, 41.6 MB to fetch, 115 MB) came to Megler's library with package 127. Whether the app
  itself runs was not looked at.
- Not tried: a longer use, other apps than Google Play on the graphics processor, the whole of the core's tests on the iPad.

## 2026-12-28: ART on iOS, packages 129 to 137

With the flag `art` an app runs on Android 9's own runtime, as on Windows 10 Mobile and BlackBerry 10; without it on
Megler's own, which stays the default here. `tools/ios-art-image.sh` makes the boot image and the framework's code
(build/ios-art; its lib-art and root-art are to be of this core: `MEGLER_ART_FROM`), which go into the Android root on the
device as framework/arm and framework/oat/arm. Seen on the iPad 2 (iOS 6.1.3):

- AIDA64 (`art art-noaot`, package 132): up and drawn 14 s after its start, no code of its own compiled ahead of time.
- Reddit (125 MB of DEX, Google Play services beside it in its process): its page with the search field, the account's
  picture and the count of messages came up once (134), no feed. 58% of the memory was free then where Megler's own runtime had
  left 18, and a collection's pauses were 7 to 65 ms, one of 507 before the fix of madvise.
- It stood still in most starts without compiled code: the main thread waits for a monitor, at the end of a chain of three
  holders, of a thread that waits in Google Play services' provider for a binding that comes on the main thread.

What iOS needed of the core: the image at 0x28000000 and code for a Cortex-A9; a heap of 80 MB at most and 256 KB more for a
thread's stack; every function given to ART through mg_host_entry (r9); views of files over a reservation, run on iOS 6 alone;
madvise that marks nothing; and a futex that wakes only who waits on the word.

With `art-noaot` nothing of the app's own code is compiled ahead of time; the section below has what that changes.

## 2026-12-28, the night: ART with compiled code, packages 138 to 146

Reddit on the iPad 2, a frame's work on the main thread on average (the same swipes), and the memory left at the least
(kern.memorystatus_level):

| Reddit's code | Google Play services | a frame | the feed after | memory left |
|---|---|---|---|---|
| by the JIT alone (137, 138) | in its process | 5 to 10 s | about 60 s | 26% |
| compiled (140) | in its process | 15 ms | about 25 s | 21%, then ended by iOS as a second video began |
| compiled (142) | in their own | 33 ms, 12 to 20 once started | about 20 s | 14%, both alive after 125 s |

- **Compiled on the device** (`app/ios/MGAot.m`): an app's first start with the flag `art` shows a page with the percentage and a
  button that opens the app at once; the app opens by itself after it. AIDA64 55 s and 128 MB at most, then its first frame
  5.2 s after its start (14 before); Reddit 101 s and 194 MB. Two threads, the compile's heap 160 MB at most.
- **Google Play services in a process of their own** (`gms-process`) needed three things of iOS: channels between processes (byte
  locks made of flock, one empty file a byte, `mg_xfile_*` in mg_host_darwin.c), a start out of sight that returns at once
  (0x8badf00d otherwise), and no OpenGL there (iOS ends the process with no report). They come some 40 s after the app's start,
  as iOS gives them only what the app in front leaves of the processor; the calls that wait for them do not hold the main thread.
- **The core's start**: 5 s of every app's start, on either runtime, were dladdr, asked for each of 2600 functions; 0.25 s now for
  a program that took 9.
- **The boot image's addresses** are held by libmgmalloc's constructor: a region of iOS's malloc stood in them at one start, and
  ART, without its image, deleted the app's compiled code.

- **The Play Store** (144, compiled in 103 s): its front page whole in 15 s, no fault in 100 s with Google Play services apart;
  with them in its process it ended after some 35 s for want of addresses. Its code is there twice, for its two processes in one.
- **Longer** (146): Reddit scrolled without a pause for four minutes and still drew 53 frames a second at the end, with 6 MB of
  addresses and 18% of the memory left. Before that it had ended twice for want of addresses, as 75 to 142 MB of a device's memory
  came within two seconds; what they were is not proven (not the canvas on the graphics processor: they came with gfx-soft too).
  Not seen since pictures are unpacked one at a time.
- After an update that changes the framework an app is compiled again at its next start, before it runs.

Open: addresses (what an app loads of Google's own modules, 46 MB in Reddit; ICU's data);
the memory of Google Play services' process, 42 MB at its start and 96 after two minutes; games; sound; ART as the default.

## 2026-12-28, the day: addresses and memory, not on the iPad yet

Found in the night's logs, tried on the PC only (the whole ARM suite, 36 jobs, with the page and with 64 KB):

- **A mapping takes its pages and no more** (`MG_RESERVE_GRANULE`, mg_host.h: a page on iOS, 64 KB elsewhere as before). ART maps
  each large object by itself; an array of 64 KB is 68 with its header and took 128 KB of addresses. In Reddit's log of 146
  that was 1.6 MB as it started, 9.2 after four minutes, when 6 MB were free. To test it on the PC:
  `MEGLER_TESTS_DEFS=-DMG_RESERVE_GRANULE=4096 tools/build-tests.sh arm`.
- **An app's own big resource table is viewed in its file** from its second start on, as another package's was, not read into
  the Java heap: Google Play services' is 9.4 MB, of the 22 MB of Java objects their own process began with.
- To do, with ART built again: its allocation stack and live stack are 8 MB of addresses each, for a heap of 80 MB at most.

## 2026-12-30: an iPhone 4 with iOS 7.1.2, packages 147 to 153, and the W10M core of the day

The first run on iOS 7, on an A4 (one Cortex-A8, 512 MB, PowerVR SGX 535, 640x960). AIDA64, Android Settings, Cool Reader and
Device Info open and work. The core is after-1046's as of 3393e2e7a; ART's libraries are those of the W10M package of the day
(two builds of them were compared: the code is the same, the padding between mterp's handlers and the build id are not).

What iOS 7 has otherwise than iOS 6, each found by the core's tests or by an app there:

- **mmap follows no address** it is given as a hint, so mg_mem_reserve_at never had a place: vm_map with VM_FLAGS_FIXED now,
  on both. Without it no boot image of ART's could be placed.
- **Code runs from a file's view** there too (7.1.2, Pangu's jailbreak). It is tried once in a copy of the process, 7 to 25 ms,
  and no longer told by the version.
- **Cydia's uiopen opens nothing**: Megler opens itself again after a compile by `megler-helper open URL`. In scripts:
  `activator send <bundle id>`.
- A private view of a file keeps the bytes it had (Darwin, iOS 6 as well): one is given again only while the file is unchanged.
- The functions a stream has (`FILE`) are given to an app's own copy of bionic through mg_host_entry: a host function may
  change r9, in which guest code keeps its values.

AIDA64 on it, seconds (Megler's runtime: Dalvik's work-alike, core/src/dvm):

| | 147, Megler's runtime | 149, Megler's runtime | 151, ART with compiled code |
|---|---|---|---|
| the first frame | 7.3 | 5.8 | 3.4 to 4.0 (10.2 at the first start after an update) |
| the page CPU | 9.9 | 5.1 | 3.1 |
| the page Display | 10.2 | 4.9 | 2.0 |

- Between 147 and 149: Theme.obtainStyledAttributes (values by number, themes that share them, found values and the last XML
  files kept), and on one processor the certificates read after the first frame.
- **ART is what apps run on since package 154** (the owner's word), where the root has `lib-art/libart.so` and `framework/arm/boot.art`:
  each app's code is compiled at its first start, Google Play services run in a process of their own, and the flag `dvm` puts it all
  back. An app opened in Megler itself, before it has an icon of its own, stays on Megler's runtime. On the iPhone 4, no flag set: Cool
  Reader compiled in 89 s and opened by itself; at a second start AIDA64's first frame after 4.0 s, Device Info's after 2.5. On the
  iPad 2 this default is still to be tried.
- **The core's tests run to their end there**: 28,088 checks, 4 failed on package 153, none of them the apps' concern but one, a
  library put into a range an app reserved while another thread maps memory; the place is kept now (mg_mem_hold_places).
- Known: on ARMv7 iOS has the smallest fractions taken for zero (FPSCR), Android not; eight answers of libm's differ by it.
- The compile of AIDA64 took 225 s there (55 on the iPad 2), one thread, 43% of the memory left at the least seen.
- A device with little room: `tools/ios-android-root.sh --no-art`, 97 MB instead of 182. Android Settings' APK is in the
  library by a hard link, 45 MB less. iOS says "storage almost full" on its own, over the app, which goes to the background.
