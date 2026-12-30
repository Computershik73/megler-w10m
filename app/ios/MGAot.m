#import "MGAot.h"

#import <QuartzCore/QuartzCore.h>

#import "MGCore.h"
#import "MGSeparateApps.h"
#import "MGStrings.h"
#import "MGSystem.h"

/* How long after a compile the app's start is taken for the one that follows it, and does not compile again. */
enum { FOLLOWS_S = 60 };

static NSString *g_package;
static UIBackgroundTaskIdentifier g_task;

/* (The core's own folder for it: artvm/mg_artvm.c, aot_folder.) */
static NSString *file_of(NSString *package, NSString *ext)
{
    return [[MGDataFolder() stringByAppendingPathComponent:@"aot"] stringByAppendingPathComponent:[package stringByAppendingPathExtension:ext]];
}

static BOOL exists(NSString *path) { return [[NSFileManager defaultManager] fileExistsAtPath:path]; }
static BOOL flag(NSString *name) { return exists([[MGDataFolder() stringByAppendingPathComponent:@"flags"] stringByAppendingPathComponent:name]); }

static void put(NSString *path, NSString *text)
{
    [[NSFileManager defaultManager] createDirectoryAtPath:[path stringByDeletingLastPathComponent] withIntermediateDirectories:YES attributes:nil error:NULL];
    [text writeToFile:path atomically:YES encoding:NSUTF8StringEncoding error:NULL];
}

/* What the framework and ART's boot image are, by content (boot.id: tools/android9-art-image.sh): an app's code is compiled against them. */
static NSString *boot_id(void)
{
    return [NSString stringWithContentsOfFile:[MGDataFolder() stringByAppendingPathComponent:@"android/framework/arm/boot.id"]
                                     encoding:NSUTF8StringEncoding error:NULL] ?: @"";
}

/* Whether apps run on ART here, as the core has it (artvm/mg_artvm.c, mg_artvm_set_root). */
static BOOL MGArtRuns(void)
{
    NSString *root = [MGDataFolder() stringByAppendingPathComponent:@"android"];
    if (flag(@"dvm")) return NO;
    return flag(@"art") || (exists([root stringByAppendingPathComponent:@"lib-art/libart.so"]) && exists([root stringByAppendingPathComponent:@"framework/arm/boot.art"]));
}

BOOL MGAotWanted(NSString *package)
{
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *follows = file_of(package ?: @"", @"follows"), *stamp, *own;
    NSDate *at;
    if (!package.length || !MGSeparateApk() || !MGArtRuns() || flag(@"art-noaot") || flag(@"art-compile-only")) return NO;
    at = [[fm attributesOfItemAtPath:follows error:NULL] fileModificationDate];
    if (at) {
        [fm removeItemAtPath:follows error:NULL];
        if (fabs([at timeIntervalSinceNow]) < FOLLOWS_S) return NO;
    }
    if (exists(file_of(package, @"wanted"))) return YES;
    /* (Another framework since, an update of Megler's: the core, asked, says what of the app's code is good still. Found out at the
       app's start it is too late: Reddit ran with none that time.) */
    if (![boot_id() isEqualToString:[NSString stringWithContentsOfFile:file_of(package, @"boot") encoding:NSUTF8StringEncoding error:NULL] ?: @""]) return YES;
    /* (Beside the app's data; Google Play services' is every app's, services/data.) */
    stamp = [NSString stringWithFormat:@"dalvik-cache/arm/data@app@%@-1@base.apk@classes.dex.megler", package];
    own = [[MGDataFolder() stringByAppendingPathComponent:@"apps"] stringByAppendingPathComponent:package];
    return !exists([own stringByAppendingPathComponent:stamp]) &&
           !exists([[MGDataFolder() stringByAppendingPathComponent:@"services/data"] stringByAppendingPathComponent:stamp]);
}

BOOL MGAotRunning(void) { return g_package != nil; }

void MGAotEnded(NSString *how)
{
    static BOOL over;
    if (over) return;
    over = YES;
    put(file_of(g_package, @"follows"), how);
    put(file_of(g_package, @"boot"), boot_id());
    MGLog(@"aot: %@; %@ starts now in a process of its own", how, g_package);
    MGOpenAfterEnd(MGSeparateUrl(g_package));
    exit(0);
}

static void compiled(void *user, int result, const char *said)
{
    NSString *how = [NSString stringWithFormat:@"the code compiled here (%d): %s", result, said ?: ""];
    (void)user;
    dispatch_async(dispatch_get_main_queue(), ^{ MGAotEnded(how); });
}

@interface MGAotPage : UIView
@end

@implementation MGAotPage
{
    UIProgressView *_bar;
    UILabel *_percent;
    BOOL _shot;
}

- (UILabel *)line:(CGFloat)y height:(CGFloat)height font:(UIFont *)font white:(CGFloat)white
{
    UILabel *l = [[UILabel alloc] initWithFrame:CGRectMake(0, y, 280, height)];
    l.backgroundColor = [UIColor clearColor];
    l.textColor = [UIColor colorWithWhite:white alpha:1];
    l.font = font;
    l.numberOfLines = 0;
    l.textAlignment = NSTextAlignmentCenter;
    return l;
}

- (id)initWithFrame:(CGRect)frame label:(NSString *)label
{
    UIView *box = [[UIView alloc] initWithFrame:CGRectMake(0, 0, 280, 260)];
    UILabel *title, *text;
    UIButton *skip = [UIButton buttonWithType:UIButtonTypeCustom];
    if (!(self = [super initWithFrame:frame])) return nil;
    self.backgroundColor = [UIColor colorWithWhite:0.09 alpha:1];
    self.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    box.center = CGPointMake(CGRectGetMidX(self.bounds), CGRectGetMidY(self.bounds));
    box.autoresizingMask = UIViewAutoresizingFlexibleLeftMargin | UIViewAutoresizingFlexibleRightMargin | UIViewAutoresizingFlexibleTopMargin |
                           UIViewAutoresizingFlexibleBottomMargin;
    title = [self line:0 height:28 font:[UIFont boldSystemFontOfSize:19] white:1];
    title.numberOfLines = 1;
    title.text = MGTf(@"aot.title.ios", @{ @"app": label ?: @"" });
    text = [self line:36 height:92 font:[UIFont systemFontOfSize:14] white:0.7];
    text.text = MGT(@"aot.text.ios");
    _bar = [[UIProgressView alloc] initWithProgressViewStyle:UIProgressViewStyleDefault];
    _bar.frame = CGRectMake(0, 144, 280, 9);
    _percent = [self line:160 height:20 font:[UIFont systemFontOfSize:14] white:0.7];
    skip.frame = CGRectMake(40, 206, 200, 44);
    [skip setTitle:MGT(@"aot.skip.ios") forState:UIControlStateNormal];
    skip.titleLabel.font = [UIFont systemFontOfSize:16];
    [skip setTitleColor:[UIColor colorWithRed:0.24 green:0.86 blue:0.52 alpha:1] forState:UIControlStateNormal];
    [skip addTarget:self action:@selector(skip) forControlEvents:UIControlEventTouchUpInside];
    for (UIView *v in @[ title, text, _bar, _percent, skip ]) [box addSubview:v];
    [self addSubview:box];
    [self tick];
    [NSTimer scheduledTimerWithTimeInterval:0.5 target:self selector:@selector(tick) userInfo:nil repeats:YES];
    return self;
}

- (void)tick
{
    int permille = (int)MGCALL0(megler_compile_progress);
    if (permille < 0) permille = 0;
    _bar.progress = (float)permille / 1000;
    _percent.text = [NSString stringWithFormat:@"%d %%", permille / 10];
    /* (The flag shots: the page too, once it is under way.) */
    if (permille > 200 && !_shot && flag(@"shots")) {
        NSString *dir = [MGDataFolder() stringByAppendingPathComponent:@"shots"];
        _shot = YES;
        UIGraphicsBeginImageContext(self.bounds.size);
        [self.layer renderInContext:UIGraphicsGetCurrentContext()];
        [[NSFileManager defaultManager] createDirectoryAtPath:dir withIntermediateDirectories:YES attributes:nil error:NULL];
        [UIImagePNGRepresentation(UIGraphicsGetImageFromCurrentImageContext()) writeToFile:[dir stringByAppendingPathComponent:@"shot-aot.png"] atomically:YES];
        UIGraphicsEndImageContext();
    }
}

- (void)skip
{
    /* (Said first, so that the core does not count it among the compiles that ended by themselves; asked for again at the next start.) */
    MGCALL0(megler_compile_left);
    put(file_of(g_package, @"suspended"), @"left when the app's user asked for the app");
    put(file_of(g_package, @"wanted"), g_package);
    MGAotEnded([NSString stringWithFormat:@"the compile left at %@ by the app's user", _percent.text]);
}
@end

void MGAotBegin(NSString *package, NSString *label, UIView *view)
{
    g_package = [package copy];
    [[NSFileManager defaultManager] removeItemAtPath:file_of(package, @"wanted") error:NULL];
    MGCALL2(megler_compile_ahead_only, compiled, NULL);
    [view addSubview:[[MGAotPage alloc] initWithFrame:view.bounds label:label.length ? label : package]];
    [UIApplication sharedApplication].idleTimerDisabled = YES;
    /* (Left for another app, it goes on for as long as iOS lets it, and where it stood once it is in front again.) */
    g_task = [[UIApplication sharedApplication] beginBackgroundTaskWithExpirationHandler:^{
        [[UIApplication sharedApplication] endBackgroundTask:g_task];
        g_task = UIBackgroundTaskInvalid;
    }];
    MGLog(@"aot: %@'s code is compiled here before it starts", package);
}
