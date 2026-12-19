#import "MGGoogle.h"

#import "MGCore.h"
#import "MGPhoneApps.h"
#import "MGSettings.h"
#import "MGStrings.h"

static NSString *const k_gms = @"com.google.android.gms", *const k_play = @"com.android.vending", *const k_gsf = @"com.google.android.gsf";

NSString *MGBundledApk(NSString *name)
{
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *in_app = [[[NSBundle mainBundle] bundlePath] stringByAppendingPathComponent:[@"bundled" stringByAppendingPathComponent:name]];
    NSString *in_data = [MGDataFolder() stringByAppendingPathComponent:[@"bundled" stringByAppendingPathComponent:name]];
    if ([fm fileExistsAtPath:in_app]) return in_app;
    if ([fm fileExistsAtPath:in_data]) return in_data;
    return nil;
}

BOOL MGGooglePlayBundled(void) { return MGBundledApk(@"PrebuiltGmsCore.apk") || MGBundledApk(@"Phonesky.apk"); }

/* What the library said of its Google Play services when it last read its list: "<path>\t<google|microg>". */
static NSString *kind_file(void) { return [MGDataFolder() stringByAppendingPathComponent:@"services/library-gms.txt"]; }

/* The library's Google Play services and Play Store as it last read them: package -> @[ path, versionCode, microG ]. */
static NSDictionary *g_library;

void MGGooglePublish(NSDictionary *reports)
{
    NSString *line = nil;
    NSMutableDictionary *library = [NSMutableDictionary dictionary];
    for (NSString *path in reports) {
        NSDictionary *r = reports[path];
        if ([r[@"package"] isEqual:k_gms] || [r[@"package"] isEqual:k_play])
            library[r[@"package"]] = @[ path, @([r[@"versionCode"] longLongValue]), @([r[@"microg"] boolValue]) ];
    }
    g_library = library;
    for (NSString *path in reports) {
        NSDictionary *r = reports[path];
        if (![r[@"package"] isEqual:k_gms]) continue;
        line = [NSString stringWithFormat:@"%@\t%@\n", path, [r[@"microg"] boolValue] ? @"microg" : @"google"];
        break;
    }
    [[NSFileManager defaultManager] createDirectoryAtPath:[kind_file() stringByDeletingLastPathComponent] withIntermediateDirectories:YES
                                               attributes:nil error:NULL];
    if (line) [line writeToFile:kind_file() atomically:YES encoding:NSUTF8StringEncoding error:NULL];
    else [[NSFileManager defaultManager] removeItemAtPath:kind_file() error:NULL];
}

/*
 * The library's Google Play services and whether it is microG's: as the library last said it (written as it reads its
 * list, at once), else as the list for launchers has it (MGPhoneApps.h: written a moment later, on a queue of its own).
 */
static NSString *library_gms(BOOL *microg)
{
    NSArray *f = [[[NSString stringWithContentsOfFile:kind_file() encoding:NSUTF8StringEncoding error:NULL]
        stringByTrimmingCharactersInSet:[NSCharacterSet newlineCharacterSet]] componentsSeparatedByString:@"\t"];
    NSString *path;
    if (f.count == 2 && [[NSFileManager defaultManager] fileExistsAtPath:f[0]]) {
        if (microg) *microg = [f[1] isEqualToString:@"microg"];
        return f[0];
    }
    path = MGLibraryApk(k_gms);
    if (microg) *microg = NO;
    return path;
}

/* Whether the library has the package: by its list, or by the file the question's answer puts there (its list not read yet). */
static BOOL library_has(NSString *package, NSString *label)
{
    return MGLibraryApk(package) != nil ||
           [[NSFileManager defaultManager] fileExistsAtPath:[MGApkFolder() stringByAppendingPathComponent:[label stringByAppendingPathExtension:@"apk"]]];
}

NSString *MGGoogleServicesInstalled(void)
{
    BOOL microg = NO;
    NSString *path = library_gms(&microg);
    return path && !microg ? path : nil;
}

NSString *MGServicesApk(NSString *package, BOOL *microg)
{
    BOOL library_microg = NO;
    NSString *own = library_gms(&library_microg), *setting = MGSettingGet(@"megler.googleServices", package);
    NSString *bundled_microg = MGBundledApk(@"MicroGGmsCore.apk");
    if ([package isEqualToString:k_gms]) return nil;
    if (own && !library_microg && ([package isEqualToString:k_play] || ![setting isEqualToString:@"microg"])) {
        if (microg) *microg = NO;
        return own;
    }
    /* microG: the library's (one put there by hand), else Megler's own. */
    if (microg) *microg = YES;
    if (own && library_microg) return own;
    return bundled_microg;
}

NSString *MGGsfApk(NSString *package)
{
    if ([package isEqualToString:k_gsf]) return nil;
    return MGLibraryApk(k_gsf) ?: MGBundledApk(@"GoogleServicesFramework.apk");
}

/* ------------------------------------------------------------------------------------------------- the question */

static BOOL g_asking, g_copying;
static UIAlertView *g_alert;

@interface MGGoogleAsk : NSObject <UIAlertViewDelegate>
@property (nonatomic, copy) void (^reload)(void);
@property (nonatomic, copy) void (^pending)(NSString *text);
@end

@implementation MGGoogleAsk
- (void)alertView:(UIAlertView *)alert clickedButtonAtIndex:(NSInteger)index
{
    g_asking = NO;
    g_alert = nil;
    MGGoogleAnswer(index == alert.cancelButtonIndex ? NO : YES, self.reload, self.pending);
}
@end

static MGGoogleAsk *g_ask;

/* Google's APK `name` copied into the library as `to` (a new file, or the older one it replaces), off the main thread; NO
   where it could not be. */
static BOOL take_in_to(NSString *name, NSString *to)
{
    NSString *from = MGBundledApk(name), *part = [to stringByAppendingString:@".part"];
    NSFileManager *fm = [NSFileManager defaultManager];
    NSError *error = nil;
    if (!from) return NO;
    [fm removeItemAtPath:part error:NULL];
    /* (Copied under another name first: the library reads every .apk it finds, and a half-copied one would be read too.) */
    if (![fm copyItemAtPath:from toPath:part error:&error]) {
        MGLog(@"google: %@ could not be copied into the library: %@", name, error.localizedDescription);
        return NO;
    }
    [fm removeItemAtPath:to error:NULL];
    if (![fm moveItemAtPath:part toPath:to error:&error]) {
        MGLog(@"google: %@ could not be put in the library: %@", name, error.localizedDescription);
        return NO;
    }
    MGLog(@"google: %@ taken into the library as %@", name, to.lastPathComponent);
    return YES;
}

static BOOL take_in(NSString *name, NSString *label)
{
    return take_in_to(name, [MGApkFolder() stringByAppendingPathComponent:[label stringByAppendingPathExtension:@"apk"]]);
}

static NSString *pending_text(void)
{
    if (![MGSettingGet(@"megler.googlePlay", nil) isEqualToString:@"yes"] || !MGGooglePlayBundled()) return nil;
    if (MGGoogleServicesInstalled() && (library_has(k_play, @"Google Play Store") || !MGBundledApk(@"Phonesky.apk"))) return nil;
    return MGT(@"googlePlay.pending");
}

/* A bundled APK's version (its report's versionCode), read once in a run: 0 where it has none. */
static long long bundled_version(NSString *name)
{
    static NSMutableDictionary *known;
    NSString *path = MGBundledApk(name);
    NSDictionary *r;
    if (!path) return 0;
    if (!known) known = [NSMutableDictionary dictionary];
    if (known[name]) return [known[name] longLongValue];
    r = MGApkReport(path);
    known[name] = @([r[@"versionCode"] longLongValue]);
    return [known[name] longLongValue];
}

/*
 * Update All's part that is Google's (the W10M shell's bundledApks::replacementFor): the library's Google Play services
 * (Google's own) and Google Play Store made the ones this Megler brings where those are later versions -- after an update
 * of Megler, or where the user had put an older one in. microG put in by hand stays. The library's other apps need nothing:
 * each is made again as an app of its own by the Megler that runs now (MGSeparateApps.h).
 */
static void update_from_megler(void (^reload)(void))
{
    NSDictionary *library = g_library;
    static BOOL looked;
    if (looked || g_copying || !library.count) return;
    looked = YES;
    g_copying = YES;
    dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_LOW, 0), ^{
        BOOL changed = NO;
        NSArray *pairs = @[ @[ k_gms, @"PrebuiltGmsCore.apk" ], @[ k_play, @"Phonesky.apk" ] ];
        for (NSArray *pair in pairs) {
            NSArray *have = library[pair[0]];
            long long mine;
            if (!have || [have[2] boolValue] || !MGBundledApk(pair[1])) continue;
            /* (The same file as Megler's -- as a rule the library's is its copy -- needs no version read: a report of Google
               Play services reads 24 MB of DEX.) */
            if ([[[NSFileManager defaultManager] attributesOfItemAtPath:have[0] error:NULL] fileSize] ==
                [[[NSFileManager defaultManager] attributesOfItemAtPath:MGBundledApk(pair[1]) error:NULL] fileSize])
                continue;
            mine = bundled_version(pair[1]);
            if (mine <= [have[1] longLongValue]) continue;
            MGLog(@"google: Update All: %@ %lld in the library, %lld in this Megler: made this Megler's", pair[0], [have[1] longLongValue], mine);
            changed |= take_in_to(pair[1], have[0]);
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            g_copying = NO;
            if (changed && reload) reload();
        });
    });
}

void MGGoogleTick(UIViewController *library, void (^reload)(void), void (^pending)(NSString *text))
{
    NSString *choice = MGSettingGet(@"megler.googlePlay", nil);
    BOOL need_gms, need_play;
    if (!MGGooglePlayBundled()) {
        if (pending) pending(nil);
        return;
    }
    if (!choice.length) {
        UIAlertView *alert;
        if (g_asking) return;
        g_asking = YES;
        g_ask = [[MGGoogleAsk alloc] init];
        g_ask.reload = reload;
        g_ask.pending = pending;
        alert = [[UIAlertView alloc] initWithTitle:MGT(@"googlePlay.title")
                                           message:[NSString stringWithFormat:@"%@\n\n%@", MGT(@"googlePlay.message"), MGT(@"googlePlay.slow")]
                                          delegate:g_ask cancelButtonTitle:MGT(@"googlePlay.microg") otherButtonTitles:MGT(@"googlePlay.install"), nil];
        g_alert = alert;
        [alert show];
        MGLog(@"google: asked whether to install Google Play");
        return;
    }
    if (pending) pending(pending_text());
    if (g_copying) return;
    if (![choice isEqualToString:@"yes"]) {
        update_from_megler(reload);
        return;
    }
    /* Google Play services first, then Google Play Store: each once the library has read the one before (its list says). */
    need_gms = !library_gms(NULL) && !library_has(k_gms, @"Google Play services") && MGBundledApk(@"PrebuiltGmsCore.apk");
    need_play = !need_gms && MGGoogleServicesInstalled() && !library_has(k_play, @"Google Play Store") && MGBundledApk(@"Phonesky.apk");
    if (!need_gms && !need_play) {
        update_from_megler(reload);
        return;
    }
    g_copying = YES;
    dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
        if (need_gms) take_in(@"PrebuiltGmsCore.apk", @"Google Play services");
        else take_in(@"Phonesky.apk", @"Google Play Store");
        dispatch_async(dispatch_get_main_queue(), ^{
            g_copying = NO;
            if (reload) reload();
        });
    });
}

void MGGoogleAnswer(BOOL wanted, void (^reload)(void), void (^pending)(NSString *text))
{
    MGLog(@"google: %@", wanted ? @"Google Play wanted: Google Play services and Google Play Store go into the library" : @"microG, not Google Play");
    MGSettingSet(@"megler.googlePlay", nil, wanted ? @"yes" : @"no");
    /* (Answered by the flag while the question is up: it goes, as if answered there.) */
    if (g_alert) {
        UIAlertView *alert = g_alert;
        g_alert = nil;
        g_asking = NO;
        [alert dismissWithClickedButtonIndex:alert.cancelButtonIndex animated:NO];
    }
    if (!wanted) MGSettingSet(@"megler.googleServices", nil, @"microg");
    MGGoogleTick(nil, reload, pending);
}
