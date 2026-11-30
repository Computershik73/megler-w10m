# Google Play licensing

An app sold (or protected) through Google Play can ask the Play Store whether
the user is licensed to run it: Google's **License Verification Library**
(LVL) does so, and so does **PairIP**'s licence check (its second version of
the same service). The answer is made and signed by Google's licensing server
and checked by the app against its own key. This document is what the app and
the Play Store say to each other, and how Megler passes the one to the other
so that the answer stays Google's.

The app that showed the need: **South Park: Phone Destroyer**
(`com.ubisoft.dragonfire`, Megler 0.1.0.836 on an HP Elite x3), whose log has
at every start

    V/LicenseChecker: Binding to licensing service.
    E/LicenseChecker: Could not bind to service.

Megler refused the bind (another package's service), and LVL takes a refused
bind for a check that failed (`RETRY`).

## What the app does

LVL's `LicenseChecker.checkAccess`:

1. Binds `com.android.vending.licensing.ILicensingService` (the action) in
   the package `com.android.vending`. The app must hold the service's
   permission, `com.android.vending.CHECK_LICENSE`, or Android's activity
   manager refuses the bind with a `SecurityException`, which LVL tells the
   app as `ERROR_MISSING_PERMISSION`. A bind that fails (`bindService` false)
   is `RETRY`.
2. In `onServiceConnected` it calls `checkLicense(nonce, packageName,
   listener)` -- transaction 1 of the interface
   `com.android.vending.licensing.ILicensingService`, one way: a long, a
   string, the listener's binder -- and from then on waits **ten seconds**
   (`TIMEOUT_MS`) for the answer; a later one is dropped and the check is
   `RETRY`.
3. The listener (`com.android.vending.licensing.ILicenseResultListener`,
   transaction 1, one way) is told `verifyLicense(responseCode, signedData,
   signature)`. LVL checks the signature against the app's public key, and
   that the signed data names its nonce, its package and its version code.

PairIP binds the same service and calls transaction 2, `checkLicenseV2(
packageName, listener, extras)` -- a string, the listener of
`com.android.vending.licensing.ILicenseV2ResultListener`, and a `Bundle` --
answered on the listener's transaction 1 with an int and a `Bundle`:
`LICENSE_DATA`, a token Google signed, when licensed; `PAYWALL_INTENT`, a
`PendingIntent` of the Play Store's, when not.

The codes (LVL's `LicenseValidator`): 0 LICENSED, 1 NOT_LICENSED, 2
LICENSED_OLD_KEY, 3 ERROR_NOT_MARKET_MANAGED, 4 ERROR_SERVER_FAILURE, 5
ERROR_OVER_QUOTA, 0x101 ERROR_CONTACTING_SERVER, 0x102
ERROR_INVALID_PACKAGE_NAME, 0x103 ERROR_NON_MATCHING_UID.

## What the Play Store does

`com.google.android.finsky.services.LicensingService` of the Play Store 53.7.23
(the one Megler installs), read from its decompiled code (obfuscated: `ajux`
is the binder, `ozz` its stub):

| Step | Failing it |
|---|---|
| The package named is one of `getPackagesForUid(Binder.getCallingUid())` (`ckbz.m`, on the calling thread, first) | 0x102 at once |
| `getPackageInfo(package).versionCode` | 0x102 |
| The Play Store's libraries loaded (`sdm.d`: it **blocks** its caller; "blockingLoad should not be called on the main thread, as it can cause a deadlock") | -- |
| The Play Store knows the app (its app state) | 0x102, "Unexpected empty appState" |
| An account of the Play Store's for the app | 1 NOT_LICENSED at once |
| The licensing server asked, for the package, its version code and the nonce, under that account | the server's answer, or an error code |

The second version answers 0 with `LICENSE_DATA`, 2 with `PAYWALL_INTENT`, and
4 on an error, after checks of its own (the installer, Play Pass).

So everything the answer depends on is the Play Store's: its account, its
record of the app, its server. What it asks of the system is the caller's uid
and the packages of that uid -- and a thread it may block.

## Megler: the check passed on

In Megler each Android app is a Windows package and a process of its own, the
Play Store too, and Windows 10 Mobile shows one at a time. What every app
shares is the shared folder. So, as for Play Feature Delivery
([PLAY-FEATURE-DELIVERY.md](PLAY-FEATURE-DELIVERY.md)), the app's process has
a stand-in for the Play Store's service (`megler/PlayLicensing.java`), the Play
Store's process is started and passes what the app asks to its **real**
service as the app's call, and the two talk through files:
`/data/megler-play-splits/<app>/licensing/` (the folder `mg_run_files` mounts
for every app, `<shared folder>\services\play-splits`).

    the app's process                       the Play Store's process
    -----------------                       ------------------------
    bindService(ILicensingService)
      -> <n>.request written
      -> Native.launchApp(Play Store,   ->  AppRunner.startRequested
           "megler.PlayLicensing.<app>")      -> PlayLicensing.requested
    (not connected yet)                     <n>.events: {"taken":true}
                                            its own LicensingService bound
                                            <n>.events: {"bound":true}
    "bound" read: onServiceConnected
    <n>.asks: {"seen":true}
    checkLicense(nonce, pkg, listener)
      -> <n>.asks: {"nonce":..,"package":..,"check":k}
                                            read: passed to the service as
                                            the app's call, off the main
                                            thread; <n>.events {"passed":k}
                                            the listener is a recorder:
                                            <n>.events {"answer":k,"code":..,
                                               "signedData":..,"signature":..}
    the answer read: verifyLicense
    given to the app's listener as it is    every check answered:
                                            <n>.events {"released":true}
                                        <-  Native.launchApp(app)

### Why the bind waits

On Android the app's `onServiceConnected` comes once the Play Store's process
runs and its service is bound, and only then does LVL ask and start its ten
seconds. A Play Store that is not running on a phone takes seconds to start
(three on the HP Elite x3 to its first frame, more on a Lumia), and its first
check needs its libraries loaded and a server's answer. Counted in LVL's ten
seconds, the first check after the Play Store's cold start would mostly be
too late, its answer dropped. So the stand-in connects the app as Android
does: once the Play Store says its service is bound. The check then has the
ten seconds for what it has them for on Android.

### The app behind the Play Store

What the app can do while the Play Store is in front depends on Megler's
setting In the Background:

- **Keeps Running** (Megler's default): the app runs on behind it. It reads
  "bound", writes `{"seen":true}` -- its word that it runs -- is connected,
  and asks; the Play Store passes the check, writes the answer, and lets the
  visit go once every check passed is answered. The app has its answer
  before it is shown again. One visit.
- **Rests**, or Windows suspends it: the app says nothing. The Play Store,
  bound and hearing no `seen` in three seconds, lets the visit go and shows the
  app. The app, shown, reads "bound" and "released", is connected, and asks;
  a check after the visit's end is a new visit, the Play Store started again
  -- up already, so the check's time is the switch there, the Play Store's
  answer and the switch back.

An app that runs but has not asked yet (its main thread busy, a game's start)
is waited for up to twenty seconds after its `seen`. A check written as the
Play Store let the visit go, which it did not read, is asked again in a new
visit.

### The lines

| File | Written by | Lines |
|---|---|---|
| `<n>.request` | the app | `{"app":..,"version":..}`, whole: a visit; `n` counts up |
| `<n>.asks` | the app | `{"seen":true}`; a check `{"nonce":..,"package":..,"check":k}`, or of the second version `{"package":..,"extras":{..},"v2":true,"check":k}` |
| `<n>.events` | the Play Store | `{"taken":true}`, `{"bound":true}`, `{"passed":k}`, an answer `{"answer":k,"code":..,"signedData":..,"signature":..}` (of the second version `{"answer":k,"code":..,"v2":true,"bundle":{..}}`) or `{"answer":k,"lost":why}`, then `{"released":true}`, or `{"lost":why}` for a visit the Play Store could not serve |

A `Bundle` is written as Play Feature Delivery's are (`PlaySplits.json`). A key
absent is a null: NOT_LICENSED comes with no signed data, and the app's
listener gets nulls, not empty texts.

### Nothing made up

- The stand-in never answers a check itself. A check the Play Store does not
  answer gets no answer here either, and LVL's own wait ends it with `RETRY`,
  as it does when the Play Store does not answer on Android.
- Nothing is kept for later: every check is passed to the Play Store with the
  app's own nonce, and its answer is given to that check's listener alone.
  The asks and events of a visit are deleted once the app has read its end.
- Nothing is changed: the code, the signed data and the signature (or the
  second version's Bundle) are given as the service gave them.
- The Play Store's service sees the app as Megler reports every app of the
  phone to it -- package, uid, version, certificates, the same answers it gets
  when it updates the app -- and its account and server are its own. For the
  one call `Binder.getCallingUid()` is the app's uid on the thread that makes
  it (`Binder.meglerCallingUid`), the uid `megler.PhoneApps` gives the app
  everywhere, whose package `getPackagesForUid` names.

### What Android does, done as Android does it

| The phone | The app gets |
|---|---|
| No Play Store among its apps, or one without this service (or with it disabled) | the bind fails (`bindService` false): LVL's `RETRY` |
| The app does not ask for `com.android.vending.CHECK_LICENSE` | `SecurityException` from `bindService`: LVL's `ERROR_MISSING_PERMISSION` |
| A Play Store with no account | the Play Store's own answer: NOT_LICENSED |
| A Play Store that could not be started, or said it has no licensing service | the connection is told, its checks get no answer (LVL's `RETRY`), and the binds after fail in this run of the app, so that a retrying app does not bring the Play Store up again and again |
| A Play Store that did not take the visit up in 40 s, or bind its service in a minute, of the app's running time | the connection is told without it; its checks wait in the visit for a Play Store that may yet come, LVL's ten seconds as on Android; a bind after this asks for the Play Store again |

### Calls passed on, each its own thread's

Megler's `Binder` gave one slot to a call passed on from another app's
process. The Play Store's licensing service must be called off its main thread
(it blocks its caller), while Play Feature Delivery's requests are passed on
the main thread; with one slot, one could be told the other's caller, or the
Play Store's own uid, and the Play Store answers 0x102 to a caller that does
not own the package. So each thread has its own: `Binder.meglerCallingUid`,
`getCallingUid`, `clearCallingIdentity` and `restoreCallingIdentity` keep the
caller by thread.

## The tests

`core/tests/app/lvlclient` (`megler.test.lvlclient`, with
`CHECK_LICENSE`) speaks LVL's and PairIP's interface by hand; the stand-in
Play Store (`core/tests/app/playstore`) has a licensing service that checks
the caller as the Play Store does and answers. Three runs over one data
folder (`tools/build-tests.sh arm`; `mg_java_tests.c`, `run_lvlclient` and
`run_lvlstore`):

| Run | What is checked |
|---|---|
| 1. client, no Play Store among the phone's apps | the bind fails at once; nothing written, nothing asked of the shell; and the step of Megler's Binder: two calls passed on at once, on two threads, each told its own caller, cleared and restored alone |
| 2. client, the stand-in Play Store among the phone's apps (described as the shell describes it) | the bind writes visit 1 and asks the shell for the Play Store with `megler.PlayLicensing.megler.test.lvlclient`; the app is **not** connected before the test, playing the Play Store, writes `bound`; then it is, told the service's name from the Play Store's manifest; `seen` before the first check; each check's line has the app's nonce and package; the answers the test writes -- LICENSED with signed data, NOT_LICENSED with none (nulls), the second version's `LICENSE_DATA` -- reach the listeners exactly; after `released`, two more checks are visit 2, the Play Store asked for again, visit 1's files gone, and nothing answers them in twelve seconds |
| 3. the stand-in Play Store, started as the shell starts it for the client | Megler takes visit 2 up, binds the Play Store's own licensing service, passes both checks as the client's calls -- the package one of the calling uid's, off the main thread -- records each answer as the service gave it, after `passed`, ends with `released`, and asks the shell to show the client |

And the Play Feature Delivery client (`playclient`), which does not ask for
`CHECK_LICENSE`, binds the licensing service in each of its runs: the bind
fails on a phone without the Play Store, and is refused with a
`SecurityException` on one with it.

What the runs do not cover: the two processes alive at once (the test plays
the other side through the files instead); the shell's `launchApp`; Windows
suspending the app; the real Play Store, its account and Google's server.

## What is not known

What the phone has not shown yet, in the order it would show:

1. **The Play Store's own service in Megler's Play Store process.** Its
   `LicensingService` is made by its Dagger component and bound in the
   process, as its split install service is (which works). The log line to
   look for is `MeglerPlayLicensing: visit <n> of <app>: the licensing service
   is bound`.
2. **Its checks of the caller.** By reading they pass as Play Feature
   Delivery's do (the same uid, package and version). The Play Store logs
   "Unexpected empty appState for %s" if it does not know the app, and
   answers 0x102 (258) then; the app's log line is `check <k>: the Play
   Store's licensing service answers 258`.
3. **Google's answer.** For an app installed by that Play Store under its
   account, LICENSED is what Android would get; an app installed from an APK
   file Google may answer NOT_LICENSED, which is its answer to give.
4. **Timing on a phone.** The first visit includes the Play Store's cold
   start, which is not in LVL's ten seconds; the check itself is a server's
   round trip. With In the Background: Rests the check is a second visit,
   two switches of the screen within those ten seconds.

### Known gaps

- **The second version's PAYWALL_INTENT** (NOT_LICENSED, a `PendingIntent`
  of the Play Store's) has no way across, as Play Feature Delivery's
  `user_confirmation_intent` has none: the code and the rest of the Bundle
  are passed on, the `PendingIntent` is left out with a line in the log
  (`MeglerPlaySplits: the android.app.PendingIntent under "PAYWALL_INTENT"
  has no way across`), and the app does what it does with a NOT_LICENSED
  that has no paywall to show.
- **Transaction 3** of the service (a package's name alone; the Play Store
  uses it under a flag) is not passed on.
- **`IBackgroundLicensingService`** (the Play Store's `:background` process)
  is not bound here.
- **The shared folder is every Megler app's.** A visit's asks and answers lie
  there until the app has read the visit's end. An answer is signed for one
  app's package and nonce, and is no use to another.
- **The Play Store is shown** for the bind, as it is for Play Feature
  Delivery: Windows 10 Mobile runs the app in front.
