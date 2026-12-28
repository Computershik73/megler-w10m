#import <UIKit/UIKit.h>
/*
 * Megler's own updates over the air, from its releases on GitHub (Computershik73/megler-w10m), as the W10M shell has them
 * (its ui/Ota.h) and BlackBerry 10's library after it: a release's asset named Megler_<version>_iOS.deb is Megler for iOS
 * (docs/RELEASES.md: no other platform's Megler takes that name, and this one takes no other). The newest release newer
 * than this Megler (its CFBundleShortVersionString, which tools/build-ios.sh --version sets) is offered, with its size
 * and what its notes say is new; taken, it is downloaded into <data>/ota, its size and SHA-256 checked against what
 * GitHub says of the asset, and installed over this Megler with dpkg by app/ios-helper/megler-helper (update), which
 * takes nothing but Megler's own package from that folder. Megler then closes, to be opened again.
 *
 * GitHub is asked when the library starts and while it is open, at most once an hour (Settings > Updates: At Start, or
 * Only When Asked, megler.ota = "asked"), and always by Check Now. A Megler built for development (Info.plist
 * MeglerDevBuild, tools/build-ios.sh without --version) asks only when asked: its version says nothing of the releases.
 *
 * iOS 6's own TLS may not agree with GitHub's: where NSURLConnection fails, curl is used where the device has it (Cydia's
 * cURL, /usr/bin/curl).
 */
/* At the library's start and as it appears (`asked` NO), or Check Now (YES). `status` hears what it comes to, as Settings
   shows it (the W10M shell's ota.summary.* words). */
void MGOtaCheck(BOOL asked, void (^status)(NSString *summary));
/* Whether an update is being asked for, downloaded or installed. */
BOOL MGOtaBusy(void);
/* What the last check came to, nil before one. */
NSString *MGOtaSummary(void);
/* This Megler's version, as releases name versions. */
NSString *MGOtaVersion(void);
/* An unattended check of the way a package comes: the asset `name` of the newest release that has it downloaded and checked
   as an update is, then removed; what it came to said to `status` (autocheck ota-asset:<name>). */
void MGOtaFetchAsset(NSString *name, void (^status)(NSString *summary));
