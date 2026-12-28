#import <Foundation/Foundation.h>
/*
 * Android's own apps Megler brings beside Google's (MGGoogle.h): Android's Settings, AOSP 9's com.android.settings
 * (Megler.app/platform-apps/AndroidSettings.apk, put there by tools/build-ios.sh from build/android9/apps; or
 * <data>/platform-apps, where a test puts it), as the W10M shell installs it (its ui/AndroidSettings.h) and BlackBerry 10's
 * library after it: the device's Android Settings, which the user opens from the library or the home screen and apps open
 * for their system screens (an app's details, its permissions, the default apps), with Megler's framework answering what it
 * asks of the system.
 *
 * Put in the library once, as "Android Settings": the library makes it an app of its own as any APK of it. Removed by the
 * user, it is not put there again by itself (<data>/library-offered/<file> says it was).
 */
/* At the library's start, once it has read its list: what was never offered put in. `reload` when one came in. */
void MGPlatformAppsTick(void (^reload)(void));
