#import "MGPermissions.h"

#import "MGCore.h"
#import "MGSettings.h"
#import "MGStrings.h"

/* Android's dangerous permission groups and their permissions (without "android.permission."), as BlackBerry 10's library
   and the W10M shell list them. */
static NSArray *groups_table(void)
{
    static NSArray *t;
    if (!t)
        t = @[
            @[ @"location", @"ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION" ],
            @[ @"camera", @"CAMERA" ],
            @[ @"microphone", @"RECORD_AUDIO" ],
            @[ @"storage", @"READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE" ],
            @[ @"read_media_visual", @"READ_MEDIA_IMAGES READ_MEDIA_VIDEO READ_MEDIA_VISUAL_USER_SELECTED ACCESS_MEDIA_LOCATION" ],
            @[ @"read_media_aural", @"READ_MEDIA_AUDIO" ],
            @[ @"sms", @"SEND_SMS RECEIVE_SMS READ_SMS RECEIVE_WAP_PUSH RECEIVE_MMS READ_CELL_BROADCASTS" ],
            @[ @"phone", @"READ_PHONE_STATE READ_PHONE_NUMBERS CALL_PHONE ANSWER_PHONE_CALLS ADD_VOICEMAIL USE_SIP ACCEPT_HANDOVER" ],
            @[ @"call_log", @"READ_CALL_LOG WRITE_CALL_LOG PROCESS_OUTGOING_CALLS" ],
            @[ @"contacts", @"READ_CONTACTS WRITE_CONTACTS GET_ACCOUNTS" ],
            @[ @"calendar", @"READ_CALENDAR WRITE_CALENDAR" ],
            @[ @"sensors", @"BODY_SENSORS BODY_SENSORS_BACKGROUND" ],
            @[ @"nearby_devices", @"BLUETOOTH_SCAN BLUETOOTH_CONNECT BLUETOOTH_ADVERTISE NEARBY_WIFI_DEVICES UWB_RANGING" ],
            @[ @"notifications", @"POST_NOTIFICATIONS" ],
            @[ @"activity_recognition", @"ACTIVITY_RECOGNITION" ],
        ];
    return t;
}

NSArray *MGPermissionGroups(void)
{
    NSMutableArray *out = [NSMutableArray array];
    for (NSArray *g in groups_table()) [out addObject:g[0]];
    return out;
}

NSArray *MGPermissionGroupsOf(NSDictionary *report)
{
    NSMutableSet *asked = [NSMutableSet set];
    NSMutableArray *out = [NSMutableArray array];
    for (id p in [report[@"permissions"] isKindOfClass:[NSArray class]] ? report[@"permissions"] : @[])
        if ([p isKindOfClass:[NSString class]]) [asked addObject:[[p componentsSeparatedByString:@"."] lastObject]];
    for (NSArray *g in groups_table())
        for (NSString *perm in [g[1] componentsSeparatedByString:@" "])
            if ([asked containsObject:perm]) {
                [out addObject:g[0]];
                break;
            }
    return out;
}

static NSString *key_of(NSString *group) { return [@"megler.permission." stringByAppendingString:group]; }

NSString *MGPermissionChoice(NSString *package, NSString *group) { return package ? MGSettingOwn(key_of(group), package) : nil; }

void MGPermissionSetChoice(NSString *package, NSString *group, NSString *choice)
{
    if (!package) return;
    MGSettingSet(key_of(group), package, choice);
    MGLog(@"permissions: %@ of %@ %@", group, package, choice ?: @"as by default");
}

NSString *MGPermissionDecider(NSString *group)
{
    if ([group isEqualToString:@"location"]) return @"ios";
    if ([@[ @"camera", @"microphone", @"storage", @"read_media_visual", @"read_media_aural", @"sms", @"phone", @"call_log" ] containsObject:group])
        return @"megler";
    return @"none";
}

/* ------------------------------------------------------------------------------------------------------------- screen */

@interface MGPermissionsViewController () <UIActionSheetDelegate> {
    NSString *_package, *_label;
    NSArray *_groups;
    NSString *_editing;
}
@end

@implementation MGPermissionsViewController

- (instancetype)initWithPackage:(NSString *)package label:(NSString *)label report:(NSDictionary *)report
{
    if ((self = [super initWithStyle:UITableViewStyleGrouped])) {
        _package = [package copy];
        _label = [label copy] ?: package;
        _groups = MGPermissionGroupsOf(report);
        self.title = MGT(@"permissions.title");
    }
    return self;
}

- (NSInteger)tableView:(UITableView *)tv numberOfRowsInSection:(NSInteger)s { return (NSInteger)MAX(_groups.count, 1u); }

- (NSString *)tableView:(UITableView *)tv titleForFooterInSection:(NSInteger)s
{
    return _groups.count ? MGTf(@"permissions.intro", @{ @"app": _label }) : nil;
}

/* What the row says of the group now. */
- (NSString *)stateOf:(NSString *)group
{
    NSString *choice = MGPermissionChoice(_package, group), *decider = MGPermissionDecider(group);
    if ([choice isEqualToString:@"granted"]) return [decider isEqualToString:@"ios"] ? MGT(@"permissions.iosDecides") : MGT(@"permissions.allowed");
    if ([choice isEqualToString:@"denied-fixed"]) return MGT(@"permissions.notAllowed.notAsked");
    if ([choice isEqualToString:@"denied"]) return MGT(@"permissions.notAllowed.mayAsk");
    if ([choice isEqualToString:@"ask"]) return MGT(@"permissions.everyTime");
    if ([decider isEqualToString:@"ios"]) return MGT(@"permissions.iosDecides");
    if ([decider isEqualToString:@"none"]) return MGT(@"permissions.allow.megler");
    return MGT(@"permissions.notAskedYet");
}

- (UITableViewCell *)tableView:(UITableView *)tv cellForRowAtIndexPath:(NSIndexPath *)ip
{
    UITableViewCell *cell = [[UITableViewCell alloc] initWithStyle:UITableViewCellStyleSubtitle reuseIdentifier:nil];
    NSString *group;
    if (!_groups.count) {
        cell.textLabel.text = MGT(@"permissions.none.detail");
        cell.textLabel.numberOfLines = 0;
        cell.selectionStyle = UITableViewCellSelectionStyleNone;
        return cell;
    }
    group = _groups[(NSUInteger)ip.row];
    cell.textLabel.text = MGT([NSString stringWithFormat:@"permission.%@.title", group]);
    cell.detailTextLabel.text = [self stateOf:group];
    cell.detailTextLabel.numberOfLines = 2;
    cell.accessoryType = UITableViewCellAccessoryDisclosureIndicator;
    return cell;
}

- (CGFloat)tableView:(UITableView *)tv heightForRowAtIndexPath:(NSIndexPath *)ip { return 64; }

- (void)tableView:(UITableView *)tv didSelectRowAtIndexPath:(NSIndexPath *)ip
{
    UIActionSheet *sheet;
    [tv deselectRowAtIndexPath:ip animated:YES];
    if (!_groups.count) return;
    _editing = _groups[(NSUInteger)ip.row];
    sheet = [[UIActionSheet alloc] initWithTitle:MGTf(@"permissions.dialog.title", @{ @"group": MGT([NSString stringWithFormat:@"permission.%@.title", _editing]) })
                                        delegate:self cancelButtonTitle:MGT(@"common.cancel") destructiveButtonTitle:nil
                               otherButtonTitles:MGT(@"permissions.allow"), MGT(@"permissions.everyTime"), MGT(@"permissions.deny"), nil];
    [sheet showInView:self.view];
}

- (void)actionSheet:(UIActionSheet *)sheet clickedButtonAtIndex:(NSInteger)index
{
    NSArray *choices = @[ @"granted", @"ask", @"denied-fixed" ];
    if (index == sheet.cancelButtonIndex || index < sheet.firstOtherButtonIndex || index - sheet.firstOtherButtonIndex >= (NSInteger)choices.count)
        return;
    MGPermissionSetChoice(_package, _editing, choices[(NSUInteger)(index - sheet.firstOtherButtonIndex)]);
    [self.tableView reloadData];
}

@end
