#import <UIKit/UIKit.h>
/*
 * The user's say over what an Android app's dangerous permissions guard, as the W10M shell has it (its
 * player/PermissionHost.h): one answer for each group and app, kept from run to run in the app's own settings
 * (megler.permission.<group>: granted, denied, denied-fixed, ask), and three ways of deciding by default --
 *
 *   location                       iOS's: CoreLocation's answer for Megler, its own question the first time (MGAsk.m).
 *   camera, microphone, storage, read_media_visual, read_media_aural, sms, phone, call_log
 *                                  Megler's: its own question, Allow or Don't allow, at the app's first request; a second
 *                                  no is for good, as on Android 11 and later. (iOS 6 asks nothing of the camera or the
 *                                  microphone, so Megler does.)
 *   contacts, calendar, sensors, notifications, activity_recognition, nearby_devices
 *                                  granted, no one asked: Megler gives an app none of the device's contacts, calendar,
 *                                  body sensors, notifications or activity, and Bluetooth asks nothing on iOS.
 *
 * And over every group, the app's App Permissions (MGPermissionsViewController): Allow (granted; for the location, iOS's
 * answer as above), Ask every time (Megler's question at the app's first request in each run), Don't allow (denied-fixed:
 * the app is told no and not asked). The flag allow-permissions grants every group with no one asked, for a run no one
 * watches.
 */
/* The groups, in the order App Permissions lists them. */
NSArray *MGPermissionGroups(void);
/* The groups an app's manifest asks for (its report's "permissions"), in that order. */
NSArray *MGPermissionGroupsOf(NSDictionary *report);
/* The user's choice for the app: "granted", "denied", "denied-fixed", "ask", or nil (by default). */
NSString *MGPermissionChoice(NSString *package, NSString *group);
void MGPermissionSetChoice(NSString *package, NSString *group, NSString *choice);
/* Who decides the group by default: "ios", "megler" or "none" (granted, no one asked). */
NSString *MGPermissionDecider(NSString *group);

/* An app's permissions, from its page. */
@interface MGPermissionsViewController : UITableViewController
- (instancetype)initWithPackage:(NSString *)package label:(NSString *)label report:(NSDictionary *)report;
@end
