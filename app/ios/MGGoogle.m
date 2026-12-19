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

void MGGooglePublish(NSDictionary *reports)
{
    NSString *line = nil;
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

/* Google's APK `name` copied into the library as `label`.apk, off the main thread; NO where it could not be. */
static BOOL take_in(NSString *name, NSString *label)
{
    NSString *from = MGBundledApk(name), *to = [MGApkFolder() stringByAppendingPathComponent:[label stringByAppendingPathExtension:@"apk"]];
    NSString *part = [to stringByAppendingString:@".part"];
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

static NSString *pending_text(void)
{
    if (![MGSettingGet(@"megler.googlePlay", nil) isEqualToString:@"yes"] || !MGGooglePlayBundled()) return nil;
    if (MGGoogleServicesInstalled() && (library_has(k_play, @"Google Play Store") || !MGBundledApk(@"Phonesky.apk"))) return nil;
    return MGT(@"googlePlay.pending");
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
    if (![choice isEqualToString:@"yes"] || g_copying) return;
    /* Google Play services first, then Google Play Store: each once the library has read the one before (its list says). */
    need_gms = !library_gms(NULL) && !library_has(k_gms, @"Google Play services") && MGBundledApk(@"PrebuiltGmsCore.apk");
    need_play = !need_gms && MGGoogleServicesInstalled() && !library_has(k_play, @"Google Play Store") && MGBundledApk(@"Phonesky.apk");
    if (!need_gms && !need_play) return;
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
