#import <UIKit/UIKit.h>
/*
 * Google Play on iOS, as the W10M shell has it (its ui/GooglePlay, shell/AppPackage's serviceApk) and BlackBerry 10's
 * library after it: Megler brings Google Play services, the Google Services Framework, Google Play Store and microG
 * (Megler.app/bundled, put there by tools/build-ios.sh --bitgapps; or <data>/bundled, where a test puts them over USB).
 * At the library's first start the user is asked whether to install Google Play. Yes: Google Play services and then
 * Google Play Store are taken into the library -- apps of their own on the home screen, as every APK of it -- and apps
 * run with microG until Google Play services is there (nothing waits for it: the owner's word on W10M, 2026-11-04).
 * No: apps run with microG, which takes far less memory; Google Play can be installed from the library later.
 *
 * Settings (MGSettings.h):
 *   megler.googlePlay      "yes" or "no", the answer; not set: not asked yet
 *   megler.googleServices  "microg": apps (or one app, its own) run with microG though Google's own is installed
 */
/* A file Megler brings (PrebuiltGmsCore.apk, Phonesky.apk, GoogleServicesFramework.apk, MicroGGmsCore.apk), nil if none. */
NSString *MGBundledApk(NSString *name);
/* Whether Megler brings Google Play services or Google Play Store, so that the question is asked at all. */
BOOL MGGooglePlayBundled(void);
/* The library's Google Play services that are Google's own (not microG), nil while it has none. */
NSString *MGGoogleServicesInstalled(void);
/*
 * At the library's start and as it appears: the question while it was never answered; once Google Play is wanted, Google
 * Play services and then Google Play Store taken into the library where it has none. `library` reloads its list when one
 * has come in. `pending` is told whether Google Play is wanted and not all of it is in the library yet (its text).
 */
void MGGoogleTick(UIViewController *library, void (^reload)(void), void (^pending)(NSString *text));
/* The answer, as the question takes it (also the flag google-play: "yes" or "no", for an unattended run). */
void MGGoogleAnswer(BOOL wanted, void (^reload)(void), void (^pending)(NSString *text));
/* The library's list read: whether its Google Play services is microG's (the APK's report), for the players. */
void MGGooglePublish(NSDictionary *reports);
/*
 * The Google Play services an app of `package` runs with (megler_run_config.gms_apk_path), nil for none: Google Play Store
 * always Google's own where it is installed (with microG its front page had no Android ID on W10M); any other app Google's
 * own unless it or Megler is set to microG, microG while Google's own is not installed. *microg says which it is. Not the
 * services for Google Play services itself.
 */
NSString *MGServicesApk(NSString *package, BOOL *microg);
/* The Google Services Framework apps share: the library's, else Megler's own; nil for none. */
NSString *MGGsfApk(NSString *package);
