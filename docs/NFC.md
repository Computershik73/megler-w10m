# NFC

An Android app's `android.nfc` on the phone's NFC controller: the adapter's
state, tags and cards read by an activity (reader mode, foreground dispatch:
their NDEF message, ISO-DEP's APDUs, NFC-A's frames), and host card emulation,
an app's `HostApduService` answering a payment terminal's APDUs. The HP Elite x3
has an NFC controller that emulates cards for apps (Windows 10 Mobile's host card
emulation, from 10586); Mir Pay (`ru.nspk.mirpay`) is the app this was made for.

Three layers, as Bluetooth LE's (docs/ARCHITECTURE.md, "Bluetooth LE"):

| layer | where | what |
|---|---|---|
| the framework | `core/framework-overlay/android/nfc/**`, `megler/Nfc.java` | Android's objects: `NfcAdapter`, `NfcManager`, `Tag`, `NdefMessage`, `NdefRecord`, `IsoDep`, `NfcA`, `Ndef`, `HostApduService`, `CardEmulation`; the thread for NFC's events ("NfcEventThread"); the routing of a reader's APDUs to the app's service |
| the core | `core/src/run/mg_nfc.c`, `core/src/drivers/mg_java_nfc.c` | the controller's state, the tags held to the phone now, a transceive waited for by the thread that asked, the AID groups' activation, one queue of events |
| the shell | `megler.h`'s `megler_nfc_host` (and `megler_nfc_push`) | Windows' controller: `Windows.Networking.Proximity.ProximityDevice`, `Windows.Devices.SmartCards` (`SmartCardReader` of the kind `Nfc`, `SmartCardEmulator`) |

The tests have a stand-in for the shell (`core/tests/mg_nfc_standin.c`) and an
app (`core/tests/app/nfc`, `run_nfc` in `core/tests/mg_java_tests.c`).

## What Windows 10 Mobile gives an app

- **`ProximityDevice`** (`Windows.Networking.Proximity`, the device capability
  `proximity`): `GetDefault()` (null where there is no NFC),
  `SubscribeForMessage("NDEF", ...)` -- the NDEF message of each tag held to the
  phone, its raw bytes, as Windows read it when the tag came --,
  `SubscribeForMessage("WriteableTag", ...)` (the most a writable tag holds),
  `PublishBinaryMessage("NDEF:WriteTag", ...)` (a message written to the next tag),
  `DeviceArrived` and `DeviceDeparted`. No UID and no technology: those are the
  smart card reader's.
- **`SmartCardReader` of the kind `Nfc`** (`SmartCardReader.GetDeviceSelector
  (SmartCardReaderKind.Nfc)`, `FromIdAsync`): the NFC class extension's PC/SC
  reader. `CardAdded` and `CardRemoved` for each card or tag; a card's
  `GetAnswerToResetAsync` (for a contactless card PC/SC part 3's ATR: an ISO
  14443-4 card's historical bytes, or a storage card's standard and name -- MIFARE
  Ultralight, Classic, FeliCa...) and `ConnectAsync`, whose `TransmitAsync` sends
  an APDU: a card's own (ISO 7816-4), or PC/SC's pseudo-APDUs to a storage tag
  (`FF CA 00 00 00` its UID, `FF B0` and `FF D6` its pages). Windows' NFC sample
  (Windows-universal-samples, Samples/Nfc, `PcscSdk`) declares
  `sharedUserCertificates` beside `proximity` for it.
- **`SmartCardEmulator`** (`GetDefaultAsync`, `IsHostCardEmulationSupported`,
  `EnablementPolicy`: never, always, screen on, unlocked) and its AID groups:
  `SmartCardAppletIdGroup(displayName, appletIds, category, type)` -- category
  `Payment` or `Other`, type `Host`; up to 9 AIDs of 5 to 16 bytes each, or one
  of none (every APDU, only while the app is in front); up to 10 groups an app --
  registered with `RegisterAppletIdGroupAsync`, which Windows keeps across runs
  (`GetAppletIdGroupRegistrationsAsync`). A registration is `Disabled` at first;
  `RequestActivationPolicyChangeAsync(Enabled)` turns it on: for a payment group
  that makes it the phone's default card for tap to pay, and Windows asks the
  user (unless the app is the default payment app already); for a group of the
  category other Windows asks only when another app's group has its AIDs.
  `ForegroundOverride` routes a group's AIDs to the app while it is in front, and
  asks nobody. The user picks the default card in Settings > NFC (and
  `ms-settings-nfctransactions:` opens it, as Microsoft's HCE guide has it).
- **The APDUs reach the app in a background task**: `BackgroundTaskBuilder` with
  `SmartCardTrigger(SmartCardTriggerType.EmulatorHostApplicationActivated)`,
  registered by the app while in front; Windows starts the task when a reader
  selects one of the app's enabled AIDs, even with the phone locked or its screen
  off (as the enablement policy allows). The task's `SmartCardTriggerDetails`
  has the `Emulator`, whose `ApduReceived` gives each command APDU and
  `TryRespondAsync` answers it; `ConnectionDeactivated` says the reader has gone
  (`ConnectionLost`) or selected another app's AID (`ConnectionRedirected`). A
  second trigger, `EmulatorAppletIdGroupRegistrationChanged`, tells the app its
  group was turned on or off in Settings. Only ISO 14443-4 type A is emulated.
  Microsoft's sample declares the task in the manifest as
  `<Extension Category="windows.backgroundTasks" EntryPoint="...">` with
  `<Task Type="systemEvent" />`, and the capabilities above.

## Android over it

| Android | Windows |
|---|---|
| `NfcAdapter.getDefaultAdapter`, `PackageManager.FEATURE_NFC` | `ProximityDevice.GetDefault()` or a reader of the kind `Nfc`: there or not (null, as on a phone without NFC) |
| `isEnabled`, `ACTION_ADAPTER_STATE_CHANGED` | the reader's status and `ProximityDevice`'s presence (Windows 10 Mobile has no radio object for NFC in `Windows.Devices.Radios`) |
| `FEATURE_NFC_HOST_CARD_EMULATION` | `SmartCardEmulator.GetDefaultAsync()` not null and `IsHostCardEmulationSupported()` |
| reader mode, foreground dispatch | the reader's `CardAdded` -> TAG (UID by `FF CA`, technologies from the ATR), `ProximityDevice`'s NDEF message for the same tap -> NDEF; `CardRemoved` -> TAG_LOST |
| `IsoDep.transceive` | `SmartCardConnection.TransmitAsync` |
| `NfcA.transceive` | a type 2 tag's READ (`30`) and WRITE (`A2`) as PC/SC's `FF B0`/`FF D6`; other frames refused (IOException) |
| `Ndef.getCachedNdefMessage`, `getNdefMessage` | the message `ProximityDevice` read when the tag came |
| `Ndef.writeNdefMessage` | `PublishBinaryMessage("NDEF:WriteTag")` while the tag is held |
| `HostApduService`, its `host_apdu_service` XML | one `SmartCardAppletIdGroup` (type `Host`) for each `<aid-group>`, its category, its description as the display name |
| the category other's services, on as installed | `RequestActivationPolicyChangeAsync(Enabled)` right after registering (a question only on a conflict) |
| `CardEmulation.ACTION_CHANGE_DEFAULT` (payment) | `RequestActivationPolicyChangeAsync(Enabled)`: Windows asks the user; RESULT_OK when the group is enabled |
| `isDefaultServiceForCategory(payment)` | the payment group's `ActivationPolicy` is `Enabled` |
| `setPreferredService`, `unsetPreferredService` | `ForegroundOverride`, then the policy before |
| `processCommandApdu`, `sendResponseApdu` | `ApduReceived`, `TryRespondAsync` |
| `onDeactivated(DEACTIVATION_LINK_LOSS / DESELECTED)` | `ConnectionDeactivated` (`ConnectionLost` / `ConnectionRedirected`), or a SELECT of an AID no service of the app's has |
| `Settings.ACTION_NFC_SETTINGS`, `ACTION_NFC_PAYMENT_SETTINGS` | `ms-settings:nfctransactions` (`ms-settings-nfctransactions:` in Microsoft's guide) |

What stays Android's own (`megler/Nfc.java`): the routing of a reader's APDUs
among the app's services, as Android's `HostEmulationManager` routes them -- a
SELECT by AID (`00 A4 04 00`) chooses the service whose enabled group has that
AID (a group in front first), every command until the next SELECT or the
reader's going is that service's, an AID no service has is answered `6A 82` and
a command before any SELECT `6F 00` --; `processCommandApdu` on the main thread,
its response or a later `sendResponseApdu`; NDEF's records (`NdefRecord`,
`NdefMessage`: Android's, whole); the tag's technologies and extras (`Tag`); the
intents of foreground dispatch.

## Which process answers a reader

Windows routes a reader to the **package** that registered the group, and starts
that package's background task. Each Android app has a package of its own
(docs/PER-APP-PACKAGES.md: `MeglerApp.<package>`), and its groups are registered
from it, so the reader reaches the app's own package -- Megler's package hosting
several apps could not say which app a group was.

- **The app is running** (in front, or behind with Megler's extended execution,
  Settings > In the Background: Keeps Running): the task is the app's own
  process's -- Windows 10 1607's single-process model: the manifest's background
  task extension with no `EntryPoint`, `Application::OnBackgroundActivated` in the
  shell -- and the shell hands each APDU to the running core (`megler_nfc_push`,
  APDU) and answers with what the app's service said (`respond`). An APDU takes
  the time of a Java call on the main thread: milliseconds.
- **The app is not running**: the same activation starts the package's process
  without a window. Starting Android's runtime and the app takes seconds (Mir
  Pay's start under 759: 2.3 s to its protection library on the HP), longer than
  a terminal waits for its first answer (ISO 14443-4's frame waiting time is
  extended by the controller, but terminals give up after one to two seconds).
  The shell can answer with `6F 00` and start the app, so that the user's second
  tap is answered: **a payment works while the app runs**; a cold tap does not.
  On Android the same holds for an app whose process is gone, where the platform
  restarts it in time because zygote's fork is fast.

So the shell's part is:

1. **Manifest**: the device capability `proximity` in Megler's
   `Package.appxmanifest`, and in an app's own package for an APK that asks for
   `android.permission.NFC` (or Android 11's `NFC_PREFERRED_PAYMENT_INFO`;
   `core/src/appx/mg_appx_manifest.c`, `MEGLER_APPX_CAP_NFC`). Windows gives
   the `ProximityDevice` (NDEF) only to a package with it; on the HP Elite x3
   the NFC smart card reader and the `SmartCardEmulator` came to a package
   without it (0.1.0.764). With it (0.1.0.766: Megler and all 62 app packages
   installed and updated by Update All) Mir Pay's package has all three: "a
   proximity device (NDEF); a smart card reader of the kind Nfc, NXP PN547 NFC
   I2C Transport Driver\SmardCardReader; card emulation for apps (host card
   emulation)". The background task needs nothing in the manifest:
   a task run in the app's own process is not declared there (Microsoft, "Create
   and register an in-process background task"); the shell asks
   `BackgroundExecutionManager.RequestAccessAsync` (after `RemoveAccess`, which
   Windows wants after each update of the app) before registering it.
2. **`player/NfcHost.cpp`** (C++/WinRT, on a worker thread in the
   multithreaded apartment, as `BluetoothHost.cpp`): the host's calls; on the
   first `register_group`, `GetAppletIdGroupRegistrationsAsync`, a group
   registered only where none of the package's has the same display name and AIDs
   (an older one with other AIDs unregistered first), the background task
   registered once (`BackgroundTaskRegistration.AllTasks` by its name), GROUP
   events with each registration's `ActivationPolicy`.
3. **`App::OnBackgroundActivated`**: a `SmartCardTriggerDetails` of
   `EmulatorHostApplicationActivated` -- a deferral taken, `Emulator.ApduReceived`
   and `ConnectionDeactivated` subscribed, `Start()`; each APDU pushed with a
   connection number (new for each activation) and the event args kept until
   `respond` (`TryRespondAsync`) or the deactivation; the deferral completed on
   `ConnectionDeactivated` or the task's `Canceled`. With no session running, the
   shell answers `6F 00` and starts the app's session. `EmulatorAppletIdGroup
   RegistrationChanged` pushes GROUP for each registration.

## What needs the user, in Windows

- **NFC on** (Settings > NFC), and for payments **Tap to pay** on there: the
  emulator's `EnablementPolicy` is `Never` until the user turns it on (Microsoft:
  "by default, the tap to pay toggle is disabled"). An app's
  `ACTION_NFC_PAYMENT_SETTINGS` opens that page.
- **The default payment card**: the app's request (`ACTION_CHANGE_DEFAULT`) makes
  Windows ask; the user can also choose it in Settings > NFC, where the payment
  groups are listed by their display names. Before Windows 10 the default was
  "SIM card", which routes ISO-DEP to the SIM; the first enabled HCE group moves
  that route to the host.
- **The phone locked**: Windows starts the task above the lock where the
  enablement policy allows; an app that needs the user (Mir Pay asks for the
  phone's unlock for larger sums) would need `TryLaunchCurrentAppAsync` with
  `SmartCardLaunchBehavior.AboveLock` -- not done.

## Mir Pay

Mir Pay declares (its manifest, version 407): `android.permission.NFC`,
`android.hardware.nfc` and `android.hardware.nfc.hce` as features, and one
`HostApduService` (`.mElxqzEFDfFhA`, `BIND_NFC_SERVICE`) whose XML has one
payment group of eight AIDs (string resources) -- within Windows' nine.

Its start crashed in its protection library, `libgp.so`, before any of this: the
library imports nothing and finds the process's libraries itself, through
`/proc/self/stat`'s startstack, the auxiliary vector's `AT_PHDR`, the
executable's `DT_DEBUG` and r_debug's `link_map` list (`ld/mg_ld_debug.c`;
docs/ARCHITECTURE.md, "The executable and the linker's list"). With those answered as on
Android it unpacks its code (420 KB, its strings encrypted too), links it
against the list and runs it. That code's `JNI_OnLoad` (the protection's: the
Application is `ProtectedMirApplication`, the component factory
`ProtectedAppComponentFactory`) first takes, through JNI,
`ActivityThread.currentActivityThread().mBoundApplication.info.mClassLoader`
and asks it for a class of its own, then the `LoadedApk`'s string fields
(`mPackageName` and the directories). Megler's `ActivityThread` had no
`mBoundApplication` and its `LoadedApk` was an empty stand-in: `GetFieldID`
threw, the code stopped, and the routine that would report its error found no
class to report through and answered 1206 -- "Bad JNI version returned from
JNI_OnLoad", under qemu and on the HP Elite x3 (packages 764 and 766). Now the
process is bound as Android's `handleBindApplication` binds it
(`ActivityThread.meglerBind`, from `megler.AppRunner` before the Application is
made): `mBoundApplication` (`AppBindData`: the package's `LoadedApk`, the
process name, the `ApplicationInfo`, the providers), `mPackages`,
`peekPackageInfo`, `getPackageInfoNoCheck`, and a `LoadedApk`
(`android/app/LoadedApk.java`, overlaid) with Android's fields and getters:
the directories, the class loader before and after the component factory, the
Resources, the Application once made; `Application.mLoadedApk` as `attach`
sets it. Under qemu `JNI_OnLoad` then succeeds and the app goes on to its
Application's `onCreate`. The runtime now says in the log the exception a
failing `JNI_OnLoad` left pending (`mg_dvm_jvm.c`, `JVM_NativeLoad`), which
trace-exceptions does not see.

In its `attachBaseContext` the protection also asks, through JNI, for
`ActivityThread.installContentProviders(Context, List)`, Android's private
method, by which such protections install the app's providers themselves once
their classes are loaded, having taken them out of `mBoundApplication.providers`
(it threw NoSuchMethodError, and Megler went on to make the providers, whose
classes were not there yet). Now `mBoundApplication.providers` holds the app's
providers, `megler.AppRunner` installs what that list holds once the
Application is made, as `handleBindApplication` does (none, when the app took
them out), and `installContentProviders` installs the ones given. Mir Pay does
take them out: under qemu no provider of its is made before its `onCreate`
(before, Megler tried to make each, and none of their classes was there yet).

Next, under qemu, its `onCreate` (native `kH`) reads a list that `JNI_OnLoad`
should have built from the executable: its own code reads
`readlinkat("/proc/self/exe")`, opens that file and parses its ELF headers --
by `svc`, in the code it unpacked at run time, which the loader never saw
(docs/STATUS.md, "Direct system calls outside the recognised loader
patterns"). Under qemu those calls go to Linux, which names `mg_tests`; the
list stays empty and `kH` reads through a null pointer. On the phone an `svc`
of code made at run time is not answered by Megler either (what Windows does
with it is not seen yet). Megler answers `/proc/self/exe` as Android
(`/system/bin/app_process32`) only to calls through its libc; such calls need
the system call path for code made at run time, without changing a byte of
the app's code (as TikTok Lite's `libmetasec_ov.so` has hardware breakpoints
instead of patches).

After the start a card is added only with the bank's and NSPK's servers'
consent, which checks the device (Google Play Integrity, root and emulator
checks). Megler answers those as they are and forges nothing: if the servers
refuse a device that is not certified Android, no card is added, and no payment
is possible however NFC is done.

## What is done, and what is not

Done, and tested with the stand-in (the test app `nfc`): the core's controller
and queue, the natives, the framework's adapter, tags, NDEF, ISO-DEP, NFC-A,
Ndef, card emulation's registration, routing, default and preferred service, the
settings' intents, `PackageManager`'s features.

Written, not tested: `MifareUltralight` (its pages read and written as NFC-A's
READ and WRITE). Written, not run on a phone (no phone in that round): the shell's
`player/NfcHost.cpp` (every call above, the background activation) and its
wiring (`player/Session.cpp`, `App::OnBackgroundActivated` in `App.cpp`).

Not done:
- **On the phone**: whether a group registers, whether `RequestAccessAsync`
  answers from the shell's worker thread (it may want the UI thread), and
  whether a reader's APDUs come in through the in-process task, are not seen
  yet: they need a payment terminal, or a phone with an NFC reader app held to
  the HP.
- A cold tap (no session running) is answered `6F 00` and the app is not
  started for it.
- `RequestActivationPolicyChangeAsync` may want the UI thread for its question
  (the shell calls it on its worker): to be seen on the phone.
- NfcB, NfcF, NfcV, MIFARE Classic, `NdefFormatable` (their generated
  stand-ins say the tag has none); tag intents to an activity of the app's
  manifest that is not in front (Android starts it; here a tag reaches only an
  activity reading tags); Android Beam (gone in Android 10).
