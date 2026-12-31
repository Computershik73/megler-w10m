#import "MGCore.h"

#import "MGEGL.h"
#import "MGSeparateApps.h"
#import "MGSettings.h"

#include <errno.h>
#include <mach/mach.h>
#include <mach/mach_time.h>
#include <pthread.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/sysctl.h>
#include <time.h>

static BOOL g_ready;
static FILE *g_log;
static pthread_mutex_t g_log_lock = PTHREAD_MUTEX_INITIALIZER;

NSString *MGApkFolder(void) { return @"/var/mobile/Media/Megler"; }
NSString *MGMeglerFolder(void)
{
    static NSString *folder;
    if (!folder) folder = [[[[NSBundle mainBundle] executablePath] stringByResolvingSymlinksInPath] stringByDeletingLastPathComponent];
    return folder ?: [[NSBundle mainBundle] bundlePath];
}

NSString *MGDataFolder(void) { return @"/var/mobile/Library/Megler"; }
/* Megler's log, or an app's of its own (MGSeparateApps.h), which may run beside Megler: logs/<package>.log. */
NSString *MGLogPath(void)
{
    NSString *package = MGSeparatePackage();
    if (package) return [[MGDataFolder() stringByAppendingPathComponent:@"logs"] stringByAppendingPathComponent:[package stringByAppendingPathExtension:@"log"]];
    return [MGDataFolder() stringByAppendingPathComponent:@"megler.log"];
}

/*
 * (With a line of the clock's before the first line of each second: how long a step took is asked of a log more than anything
 * else -- Google's page gave up on an account that came "some fifty seconds" later, which only the lines between them told.)
 */
static void write_line(const char *line)
{
    static time_t said;
    const time_t now = time(NULL);
    pthread_mutex_lock(&g_log_lock);
    if (g_log && now != said) {
        struct tm t;
        said = now;
        localtime_r(&now, &t);
        fprintf(g_log, "time: %02d:%02d:%02d\n", t.tm_hour, t.tm_min, t.tm_sec);
    }
    if (g_log) {
        fputs(line, g_log);
        fputc('\n', g_log);
        fflush(g_log);
    }
    pthread_mutex_unlock(&g_log_lock);
}

void MGLog(NSString *format, ...)
{
    /* (From any thread: the core's have no autorelease pool.) */
    @autoreleasepool {
        va_list ap;
        NSString *s;
        va_start(ap, format);
        s = [[NSString alloc] initWithFormat:format arguments:ap];
        va_end(ap);
        write_line([[@"shell: " stringByAppendingString:s] UTF8String]);
        NSLog(@"%@", s);
    }
}

/* The core's lines, from any of its threads. */
static void core_log(int level, const char *line, void *user)
{
    (void)level;
    (void)user;
    write_line(line);
}

static uint64_t memory_usage(void);
uint64_t mg_sys_available(void);           /* core/src/host/darwin/mg_darwin_sys.h: by the kernel's own count */

/*
 * What iOS lets a process use: it ends those it can as the memory it has left to give nears its end (jetsam), with no word to
 * them, and has no number for one in front. So what the process uses and what can still be had but for an eighth of the
 * memory; half of it where the kernel does not say. (Half of it always, until 0.1.0.120: Play Store with Google Play services
 * uses 254 MB of an iPad 2's 251, was told onLowMemory while its list scrolled, and its main thread collected for 0.7 s.)
 */
static uint64_t memory_limit(void)
{
    uint64_t mem = 0;
    const uint64_t left = mg_sys_available();
    size_t len = sizeof(mem);
    int mib[2] = { CTL_HW, HW_MEMSIZE };
    if (sysctl(mib, 2, &mem, &len, NULL, 0) != 0) return 0;
    if (!left) return mem / 2;
    return memory_usage() + (left > mem / 8 ? left - mem / 8 : 0);
}

/*
 * The memory the process keeps, as iOS would have to find it elsewhere: the resident pages of its own memory, without those
 * of the files it has mapped, which iOS takes back whenever it needs one and reads from the file again. By Mach's word for
 * each region's object (VM_REGION_TOP_INFO: how many pages it has, said at once), which is one short question a region. An
 * object that several regions side by side have parts of, their access set apart, is counted once.
 */
static uint64_t kept_bytes(void)
{
    vm_address_t at = 0x1000;
    uint64_t pages = 0;
    uint32_t object = 0, span = 0, has = 0;       /* the object being added up: its regions' pages, and its own that are resident */
    for (;;) {
        vm_size_t size = 0;
        natural_t depth = 0;
        vm_region_submap_short_info_data_64_t brief;
        mach_msg_type_number_t count = VM_REGION_SUBMAP_SHORT_INFO_COUNT_64;
        if (vm_region_recurse_64(mach_task_self(), &at, &size, &depth, (vm_region_recurse_info_t)&brief, &count) != KERN_SUCCESS) break;
        if (!brief.is_submap && brief.share_mode != SM_EMPTY) {
            vm_address_t same = at;
            vm_size_t whole = 0;
            vm_region_top_info_data_t top;
            mach_port_t name = MACH_PORT_NULL;
            count = VM_REGION_TOP_INFO_COUNT;
            if (vm_region(mach_task_self(), &same, &whole, VM_REGION_TOP_INFO, (vm_region_info_t)&top, &count, &name) == KERN_SUCCESS && same == at) {
                /* (Of a file's region what was written into it alone: the copies are the process's own.) */
                const uint32_t in = (uint32_t)(size / vm_page_size);
                uint32_t own = top.private_pages_resident;
                if (!brief.external_pager) own += top.shared_pages_resident;
                else if (top.share_mode != SM_COW) own = 0;
                if (top.obj_id != object) {
                    pages += has < span ? has : span;
                    object = top.obj_id;
                    span = has = 0;
                }
                span += in;
                /* (Said no larger than the region: a region it fills says nothing of the rest of the object.) */
                if (own < in) has = own > has ? own : has;
                else has += in;
            }
        }
        if (at + size <= at) break;
        at += size;
    }
    pages += has < span ? has : span;
    return pages * vm_page_size;
}

static void count_descriptors(void);

/*
 * What the process uses. Its whole resident size had every app "running short" from its start: Android Settings with Google
 * Play services has 107 MB of DEX files viewed in their APKs, and at 240 MB of 251 it was told onLowMemory, its free memory
 * said 0 MB (AIDA64) and the collector pressed (dvm/mg_dvm_gc.c), half of it pages iOS may take. Counted anew after two
 * seconds, and a hundred times what the counting took, at the least: the first way of it asked for every page of the files
 * (vm_region_recurse_64's long facts), 0.8 s of it every two seconds in Google's sign-in on the iPad 2 -- two fifths of a
 * core, while Google's page gave up waiting for the account.
 */
static uint64_t memory_usage(void)
{
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static uint64_t kept, resident_then, counted_at, took, descriptors_at;
    struct task_basic_info info;
    mach_msg_type_number_t count = TASK_BASIC_INFO_COUNT;
    uint64_t use;
    if (task_info(mach_task_self(), TASK_BASIC_INFO, (task_info_t)&info, &count) != KERN_SUCCESS) return 0;
    if (pthread_mutex_trylock(&lock) == 0) {
        static mach_timebase_info_data_t base;
        uint64_t now;
        if (!base.denom) mach_timebase_info(&base);
        now = mach_absolute_time() * base.numer / base.denom;
        if (!counted_at || (now - counted_at > 2000000000ull && now - counted_at > took * 100)) {
            kept = kept_bytes();
            resident_then = info.resident_size;
            counted_at = mach_absolute_time() * base.numer / base.denom;
            took = counted_at - now;
            if (counted_at - descriptors_at > 10000000000ull) {
                descriptors_at = counted_at;
                count_descriptors();
            }
        }
        pthread_mutex_unlock(&lock);
    }
    /* (Since then: what came and went, as its own.) */
    use = kept + info.resident_size > resident_then ? kept + info.resident_size - resident_then : kept;
    return use < info.resident_size ? use : info.resident_size;
}

/*
 * How many files, sockets and pipes the process may have open. iOS starts an app with 256, where Android's has 1024 and more:
 * Play Store with Google Play services in it had them all after eight minutes, and from then on every database, file and
 * connection it asked for was refused (EMFILE, "I/O error"), its services failing and starting anew without end.
 */
static void more_descriptors(void)
{
    static const rlim_t want[] = { 4096, 2048, 1024, 512 };
    struct rlimit had, now;
    unsigned i;
    if (getrlimit(RLIMIT_NOFILE, &had) != 0) return;
    for (i = 0; i < sizeof(want) / sizeof(want[0]); i++) {
        now = had;
        now.rlim_cur = want[i];
        if (had.rlim_cur >= want[i] || (had.rlim_max != RLIM_INFINITY && want[i] > had.rlim_max)) continue;
        if (setrlimit(RLIMIT_NOFILE, &now) == 0) break;
    }
    getrlimit(RLIMIT_NOFILE, &now);
    MGLog(@"descriptors: %llu may be open at once (%llu as iOS started the app)", (unsigned long long)now.rlim_cur, (unsigned long long)had.rlim_cur);
}

/* What is open, by kind, each time it is half as much again as when last said: a leak is seen before it ends anything. */
static void count_descriptors(void)
{
    static unsigned said = 100;
    unsigned files = 0, sockets = 0, pipes = 0, others = 0, all;
    const int end = getdtablesize();
    int fd;
    for (fd = 0; fd < end; fd++) {
        struct stat st;
        if (fstat(fd, &st) != 0) {
            /* (A kqueue has no stat on iOS 6.) */
            if (errno != EBADF) others++;
        } else if (S_ISREG(st.st_mode) || S_ISDIR(st.st_mode)) files++;
        else if (S_ISSOCK(st.st_mode)) sockets++;
        else if (S_ISFIFO(st.st_mode)) pipes++;
        else others++;
    }
    all = files + sockets + pipes + others;
    if (all < said + said / 2) return;
    said = all;
    MGLog(@"descriptors: %u open: %u files, %u sockets, %u pipes, %u others", all, files, sockets, pipes, others);
}

BOOL MGCoreInit(void)
{
    static megler_config config;
    static char data[512], package[512];
    NSFileManager *fm = [NSFileManager defaultManager];
    if (g_ready) return YES;
    {
        /*
         * OpenGL ES keeps a cache of compiled shaders in <Caches>/<bundle id>/com.apple.opengl/shaders.maps, and holds a lock
         * on it while a context lives. For an app in /Applications that folder is the user's shared Caches, not a
         * container of the app's, and iOS ends an app that is suspended holding a lock on a file there (0xdead10cc,
         * "suspended with locked system files", every time Megler went to the background on an iPad 2 with a game on
         * screen). A plain file that cannot be written stands where the folder would be: OpenGL then keeps no cache.
         */
        NSString *caches = [NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, YES) firstObject];
        NSString *gl = [[caches stringByAppendingPathComponent:[NSBundle mainBundle].bundleIdentifier] stringByAppendingPathComponent:@"com.apple.opengl"];
        BOOL dir = NO;
        if (caches && (![fm fileExistsAtPath:gl isDirectory:&dir] || dir)) {
            [fm removeItemAtPath:gl error:NULL];
            [fm createDirectoryAtPath:[gl stringByDeletingLastPathComponent] withIntermediateDirectories:YES attributes:nil error:NULL];
            [fm createFileAtPath:gl contents:[NSData data] attributes:@{ NSFilePosixPermissions: @0444 }];
        }
    }
    [fm createDirectoryAtPath:MGDataFolder() withIntermediateDirectories:YES attributes:nil error:NULL];
    [fm createDirectoryAtPath:MGApkFolder() withIntermediateDirectories:YES attributes:nil error:NULL];
    /* The log of the run before is kept beside, as megler.prev.log: the one that matters is often the one that ended. */
    [fm createDirectoryAtPath:[MGLogPath() stringByDeletingLastPathComponent] withIntermediateDirectories:YES attributes:nil error:NULL];
    [fm removeItemAtPath:[[MGLogPath() stringByDeletingPathExtension] stringByAppendingPathExtension:@"prev.log"] error:NULL];
    [fm moveItemAtPath:MGLogPath() toPath:[[MGLogPath() stringByDeletingPathExtension] stringByAppendingPathExtension:@"prev.log"] error:NULL];
    g_log = fopen([MGLogPath() fileSystemRepresentation], "w");
    MGLog(@"Megler for iOS, %@ %@, %@", [UIDevice currentDevice].systemName, [UIDevice currentDevice].systemVersion, MGEGLDescribe());
    more_descriptors();
    strlcpy(data, [MGDataFolder() fileSystemRepresentation], sizeof(data));
    strlcpy(package, [[[NSBundle mainBundle] bundlePath] fileSystemRepresentation], sizeof(package));
    config.data_dir = data;
    config.package_dir = package;
    config.log = core_log;
    config.memory_limit = memory_limit;
    config.memory_usage = memory_usage;
    MGCALL1(megler_set_gl_provider, MGEGLResolve);
    /* (An app run in Megler itself: on Megler's own VM, artvm/mg_artvm.c, art_where_it_is.) */
    if (!MGSeparateApk()) setenv("MEGLER_RUNTIME", "dvm", 1);
    g_ready = (BOOL)(MGCALL1(megler_init, &config) & 1);
    {
        /* The device's time zone (tzdata's names: iOS's are the same); the language and region and the look as Settings has
           them, which the player sets again for the app it runs. */
        NSString *zone = [NSTimeZone localTimeZone].name;
        if (zone) MGCALL1(megler_set_timezone, [zone UTF8String]);
        MGCALL1(megler_set_locale, [MGLocaleTag(nil) UTF8String]);
        MGCALL2(megler_set_theme, MGThemeAccent(nil), MGThemeNight(nil));
    }
    MGLog(@"the core %@", g_ready ? @"is ready" : @"could not start: no executable memory (is the device jailbroken?)");
    return g_ready;
}

BOOL MGCoreReady(void) { return g_ready; }

/* iOS 6 has no accent colour and no night mode of its own: Megler's green, and day, unless Settings says otherwise. */
uint32_t MGThemeAccent(NSString *package)
{
    NSString *v = MGSettingGet(MGSettingAccent, package);
    unsigned argb = 0;
    return v && [[NSScanner scannerWithString:v] scanHexInt:&argb] ? (uint32_t)argb : 0xFF3DDC84u;
}

BOOL MGThemeNight(NSString *package) { return [MGSettingGet(MGSettingTheme, package) isEqualToString:@"dark"]; }

NSString *MGDeviceLocaleTag(void)
{
    NSString *lang = [[NSLocale preferredLanguages] firstObject] ?: @"en";
    NSString *region = [[NSLocale currentLocale] objectForKey:NSLocaleCountryCode];
    return [lang rangeOfString:@"-"].location == NSNotFound && region ? [NSString stringWithFormat:@"%@-%@", lang, region] : lang;
}

static CGFloat g_surface_scale;

CGFloat MGSurfaceScale(void) { return g_surface_scale > 0 ? g_surface_scale : [UIScreen mainScreen].scale; }
void MGSetSurfaceScale(CGFloat scale) { g_surface_scale = scale; }

NSString *MGSplitsFolder(NSString *apk)
{
    NSString *dir = [apk stringByAppendingPathExtension:@"splits"];
    BOOL isDir = NO;
    return [[NSFileManager defaultManager] fileExistsAtPath:dir isDirectory:&isDir] && isDir ? dir : nil;
}

BOOL MGIsBundle(NSString *path)
{
    NSString *ext = path.pathExtension.lowercaseString;
    return [ext isEqualToString:@"apks"] || [ext isEqualToString:@"xapk"] || [ext isEqualToString:@"apkm"];
}

/* The core's JSON, parsed, and given back to it. */
static NSDictionary *json_taken(char *json)
{
    NSDictionary *d;
    if (!json) return nil;
    d = [NSJSONSerialization JSONObjectWithData:[NSData dataWithBytes:json length:strlen(json)] options:0 error:NULL];
    MGCALL1(megler_free, json);
    return [d isKindOfClass:[NSDictionary class]] ? d : nil;
}

/*
 * megler_bundle_unpack's progress, called by the core in Android's calling convention: its two 64-bit counts are in r2:r3
 * (r1 left unused, to start a pair on an even register) and in the next two words on the stack -- where this function,
 * in iOS's convention, finds them as the words after one it does not use (docs/IOS-ABI.md).
 */
static void unpack_progress(void *user, uint32_t unused, uint32_t done_lo, uint32_t done_hi, uint32_t total_lo, uint32_t total_hi)
{
    void (^progress)(double) = (__bridge void (^)(double))user;
    uint64_t done = ((uint64_t)done_hi << 32) | done_lo, total = ((uint64_t)total_hi << 32) | total_lo;
    (void)unused;
    if (progress && total) progress((double)done / (double)total);
}

NSDictionary *MGBundleUnpack(NSString *bundle, NSString *apk, void (^progress)(double part))
{
    /* The languages whose strings are kept: the user's, by their codes, and English, which an app's defaults often are. */
    NSMutableArray *langs = [NSMutableArray array];
    static int dpi;
    for (NSString *l in [NSLocale preferredLanguages]) {
        NSString *code = [[l componentsSeparatedByString:@"-"] firstObject].lowercaseString;
        if (code.length && ![langs containsObject:code]) [langs addObject:code];
        if (langs.count >= 3) break;
    }
    if (![langs containsObject:@"en"]) [langs addObject:@"en"];
    /* The density the player will tell the app (MGPlayerViewController.m), whose pictures are the ones to keep. */
    if (!dpi) dpi = (int)lround(160 * [UIScreen mainScreen].scale);
    MGLog(@"library: unpacking %@ for %d dpi, languages %@", bundle.lastPathComponent, dpi, [langs componentsJoinedByString:@","]);
    return json_taken((char *)(uintptr_t)MGCALL7(megler_bundle_unpack, [bundle fileSystemRepresentation], [apk fileSystemRepresentation],
                                                 [[apk stringByAppendingPathExtension:@"splits"] fileSystemRepresentation], dpi,
                                                 [[langs componentsJoinedByString:@","] UTF8String], unpack_progress, (__bridge void *)progress));
}

/*
 * A report as the core made it for the APK as it is now, kept on disk (<data>/reports): the library reads every APK's at
 * each start, and Google Play services' and Play Store's take reading 24 and 59 MB of DEX -- on an iPad 2 the library
 * itself, with them, was ended by iOS for want of memory (150 MB, 2026-12-19). Good while the APK (its size and time), its
 * splits and Megler's build are the same.
 */
static NSString *report_key(NSString *path, NSString *splits)
{
    NSFileManager *fm = [NSFileManager defaultManager];
    NSDictionary *a = [fm attributesOfItemAtPath:path error:NULL], *b = splits ? [fm attributesOfItemAtPath:splits error:NULL] : nil;
    if (!a) return nil;
    return [NSString stringWithFormat:@"%@|%llu|%.0f|%.0f|%@", path, a.fileSize, a.fileModificationDate.timeIntervalSince1970,
                                      b.fileModificationDate.timeIntervalSince1970, [[NSBundle mainBundle] objectForInfoDictionaryKey:@"CFBundleVersion"] ?: @"?"];
}

static NSString *report_file(NSString *path)
{
    return [[MGDataFolder() stringByAppendingPathComponent:@"reports"]
        stringByAppendingPathComponent:[NSString stringWithFormat:@"%08lx.json", (unsigned long)[path hash]]];
}

NSDictionary *MGApkReport(NSString *path)
{
    NSString *splits = MGSplitsFolder(path), *key = report_key(path, splits), *file = report_file(path);
    NSDictionary *kept = [NSJSONSerialization JSONObjectWithData:[NSData dataWithContentsOfFile:file] ?: [NSData data] options:0 error:NULL];
    NSDictionary *report;
    if (key && [kept isKindOfClass:[NSDictionary class]] && [kept[@"key"] isEqual:key] && [kept[@"report"] isKindOfClass:[NSDictionary class]])
        return kept[@"report"];
    if (splits) report = json_taken((char *)(uintptr_t)MGCALL2(megler_apk_report_splits, [path fileSystemRepresentation], [splits fileSystemRepresentation]));
    else report = json_taken((char *)(uintptr_t)MGCALL1(megler_apk_report, [path fileSystemRepresentation]));
    if (key && report) {
        NSData *data = [NSJSONSerialization dataWithJSONObject:@{ @"key": key, @"report": report } options:0 error:NULL];
        [[NSFileManager defaultManager] createDirectoryAtPath:[file stringByDeletingLastPathComponent] withIntermediateDirectories:YES
                                                   attributes:nil error:NULL];
        [data writeToFile:file atomically:YES];
    }
    return report;
}

UIImage *MGApkIcon(NSString *path)
{
    uint8_t *bytes = NULL;
    size_t size = 0;
    UIImage *image = nil;
    NSString *splits = MGSplitsFolder(path);
    bool got = splits ? MGCALL4(megler_apk_icon_splits, [path fileSystemRepresentation], [splits fileSystemRepresentation], &bytes, &size) & 1
                      : MGCALL3(megler_apk_icon, [path fileSystemRepresentation], &bytes, &size) & 1;
    if (!got || !bytes) return nil;
    image = [UIImage imageWithData:[NSData dataWithBytes:bytes length:size]];
    if (!image) {
        /* A WebP, which iOS cannot read: the core decodes it. */
        int w = 0, h = 0;
        if ((MGCALL4(megler_webp_size, bytes, size, &w, &h) & 1) && w > 0 && h > 0 && w <= 1024 && h <= 1024) {
            NSMutableData *pixels = [NSMutableData dataWithLength:(NSUInteger)(w * h * 4)];
            if (MGCALL6(megler_webp_decode, bytes, size, pixels.mutableBytes, w, h, w * 4) & 1) {
                /* B, G, R, A premultiplied: what CoreGraphics calls little-endian premultiplied-first. */
                CGColorSpaceRef rgb = CGColorSpaceCreateDeviceRGB();
                CGContextRef ctx = CGBitmapContextCreate(pixels.mutableBytes, (size_t)w, (size_t)h, 8, (size_t)w * 4, rgb,
                                                         kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
                CGImageRef cg = ctx ? CGBitmapContextCreateImage(ctx) : NULL;
                if (cg) image = [UIImage imageWithCGImage:cg];
                if (cg) CGImageRelease(cg);
                if (ctx) CGContextRelease(ctx);
                CGColorSpaceRelease(rgb);
            }
        }
    }
    MGCALL1(megler_free, bytes);
    return image;
}
