#import "MGPlatformApps.h"

#import "MGCore.h"
#import "MGPhoneApps.h"

/* The platform's apps: the file Megler brings, the name it goes by in the library, its package. */
static NSArray *platform_apps(void) { return @[ @[ @"AndroidSettings.apk", @"Android Settings", @"com.android.settings" ] ]; }

static NSString *brought(NSString *file)
{
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *in_app = [MGMeglerFolder() stringByAppendingPathComponent:[@"platform-apps" stringByAppendingPathComponent:file]];
    NSString *in_data = [MGDataFolder() stringByAppendingPathComponent:[@"platform-apps" stringByAppendingPathComponent:file]];
    if ([fm fileExistsAtPath:in_app]) return in_app;
    if ([fm fileExistsAtPath:in_data]) return in_data;
    return nil;
}

void MGPlatformAppsTick(void (^reload)(void))
{
    static BOOL busy;
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *offered_dir = [MGDataFolder() stringByAppendingPathComponent:@"library-offered"];
    NSMutableArray *todo = [NSMutableArray array];
    if (busy) return;
    for (NSArray *app in platform_apps()) {
        NSString *from = brought(app[0]), *marker = [offered_dir stringByAppendingPathComponent:app[0]];
        NSString *to = [MGApkFolder() stringByAppendingPathComponent:[app[1] stringByAppendingPathExtension:@"apk"]];
        if (!from || [fm fileExistsAtPath:marker]) continue;
        /* (One the library has already -- put there by hand, by another name -- is offered: nothing to copy.) */
        if (MGLibraryApk(app[2]) || [fm fileExistsAtPath:to]) {
            [fm createDirectoryAtPath:offered_dir withIntermediateDirectories:YES attributes:nil error:NULL];
            [[NSData data] writeToFile:marker atomically:YES];
            continue;
        }
        [todo addObject:@[ from, to, marker ]];
    }
    if (!todo.count) return;
    busy = YES;
    dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_LOW, 0), ^{
        BOOL any = NO;
        for (NSArray *t in todo) {
            NSString *part = [t[1] stringByAppendingString:@".part"];
            NSError *error = nil;
            [fm removeItemAtPath:part error:NULL];
            /* (The same file by a second name where that can be: a copy took 45 MB more of an iPhone 4 that had 108 left.) */
            BOOL there = [fm linkItemAtPath:t[0] toPath:part error:NULL] || [fm copyItemAtPath:t[0] toPath:part error:&error];
            if (there && [fm moveItemAtPath:part toPath:t[1] error:&error]) {
                [fm createDirectoryAtPath:offered_dir withIntermediateDirectories:YES attributes:nil error:NULL];
                [[NSData data] writeToFile:t[2] atomically:YES];
                MGLog(@"platform apps: %@ put in the library as %@", [t[0] lastPathComponent], [t[1] lastPathComponent]);
                any = YES;
            } else {
                [fm removeItemAtPath:part error:NULL];
                MGLog(@"platform apps: %@ could not be put in the library: %@", [t[0] lastPathComponent], error.localizedDescription);
            }
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            busy = NO;
            if (any && reload) reload();
        });
    });
}
