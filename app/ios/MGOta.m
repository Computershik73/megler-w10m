#import "MGOta.h"

#import <CommonCrypto/CommonDigest.h>
#include <spawn.h>
#include <sys/wait.h>

#import "MGCore.h"
#import "MGSeparateApps.h"
#import "MGSettings.h"
#import "MGStrings.h"

static NSString *const k_releases = @"https://api.github.com/repos/Computershik73/megler-w10m/releases?per_page=15";
static NSString *g_summary;
static BOOL g_busy;

NSString *MGOtaSummary(void) { return g_summary; }

BOOL MGOtaBusy(void) { return g_busy; }

NSString *MGOtaVersion(void) { return [[NSBundle mainBundle] objectForInfoDictionaryKey:@"CFBundleShortVersionString"] ?: @"0"; }

static BOOL dev_build(void) { return [[[NSBundle mainBundle] objectForInfoDictionaryKey:@"MeglerDevBuild"] boolValue]; }

static NSString *ota_folder(void) { return [MGDataFolder() stringByAppendingPathComponent:@"ota"]; }

/* Versions compared part by part as numbers (0.1.0.903 < 0.1.0.1000). */
static NSComparisonResult compare_versions(NSString *a, NSString *b)
{
    NSArray *x = [a componentsSeparatedByString:@"."], *y = [b componentsSeparatedByString:@"."];
    NSUInteger i;
    for (i = 0; i < MAX(x.count, y.count); i++) {
        long long p = i < x.count ? [x[i] longLongValue] : 0, q = i < y.count ? [y[i] longLongValue] : 0;
        if (p != q) return p < q ? NSOrderedAscending : NSOrderedDescending;
    }
    return NSOrderedSame;
}

static void say(NSString *summary, void (^status)(NSString *))
{
    g_summary = summary;
    MGLog(@"updates: %@", summary);
    if (status) dispatch_async(dispatch_get_main_queue(), ^{ status(summary); });
}

/* ------------------------------------------------------------------------------------------------------- fetching */

/* curl, where the device has it, into `dest`: YES when it got the whole file. */
static BOOL curl_fetch(NSString *url, NSString *dest, NSString **why)
{
    static char *env[] = { "PATH=/usr/bin:/bin", NULL };
    const char *argv[] = { "/usr/bin/curl", "-sSfL", "-A", "Megler-iOS", "--retry", "2", "-o", [dest fileSystemRepresentation], [url UTF8String], NULL };
    pid_t pid;
    int status = -1;
    if (![[NSFileManager defaultManager] isExecutableFileAtPath:@"/usr/bin/curl"]) {
        if (why) *why = @"iOS's TLS could not reach GitHub, and the device has no curl (Cydia: cURL)";
        return NO;
    }
    if (posix_spawn(&pid, argv[0], NULL, NULL, (char *const *)argv, env) != 0 || waitpid(pid, &status, 0) < 0 || !WIFEXITED(status) ||
        WEXITSTATUS(status) != 0) {
        if (why) *why = [NSString stringWithFormat:@"curl failed (status %d)", WIFEXITED(status) ? WEXITSTATUS(status) : -1];
        return NO;
    }
    return YES;
}

/* NSURLConnection into a file, with progress; on its thread's run loop (the main one). */
@interface MGOtaFetch : NSObject <NSURLConnectionDataDelegate>
@property (nonatomic, copy) NSString *dest;
@property (nonatomic, copy) void (^progress)(long long got, long long total);
@property (nonatomic, copy) void (^done)(BOOL ok, NSString *why);
@property (nonatomic, strong) NSFileHandle *out;
@property (nonatomic) long long got, total;
@property (nonatomic) NSInteger code;
@end

@implementation MGOtaFetch
- (void)connection:(NSURLConnection *)c didReceiveResponse:(NSURLResponse *)r
{
    self.code = [r respondsToSelector:@selector(statusCode)] ? [(NSHTTPURLResponse *)r statusCode] : 200;
    self.total = r.expectedContentLength;
    self.got = 0;
    [[NSFileManager defaultManager] createFileAtPath:self.dest contents:nil attributes:nil];
    self.out = [NSFileHandle fileHandleForWritingAtPath:self.dest];
}
- (void)connection:(NSURLConnection *)c didReceiveData:(NSData *)data
{
    [self.out writeData:data];
    self.got += (long long)data.length;
    if (self.progress) self.progress(self.got, self.total);
}
- (void)connectionDidFinishLoading:(NSURLConnection *)c
{
    [self.out closeFile];
    self.done(self.code == 200, self.code == 200 ? nil : [NSString stringWithFormat:@"GitHub answered %ld", (long)self.code]);
}
- (void)connection:(NSURLConnection *)c didFailWithError:(NSError *)error
{
    [self.out closeFile];
    self.done(NO, error.localizedDescription ?: @"the connection failed");
}
@end

static NSMutableSet *g_fetches;

/* `url` into `dest`: iOS's own first, curl where that fails. `done` on the main thread. */
static void fetch(NSString *url, NSString *dest, void (^progress)(long long, long long), void (^done)(BOOL ok, NSString *why))
{
    /* (The URL loading classes by name: iOS 6 has them in Foundation, the SDK's later iOS in CFNetwork, and a reference bound
       to either at link time would not be found on the other.) */
    NSMutableURLRequest *req = [NSClassFromString(@"NSMutableURLRequest") requestWithURL:[NSURL URLWithString:url]
                                                                             cachePolicy:NSURLRequestReloadIgnoringLocalCacheData timeoutInterval:60];
    MGOtaFetch *f = [[MGOtaFetch alloc] init];
    __weak MGOtaFetch *weak = f;
    [req setValue:@"Megler-iOS" forHTTPHeaderField:@"User-Agent"];
    if ([url hasPrefix:@"https://api.github.com/"]) [req setValue:@"application/vnd.github+json" forHTTPHeaderField:@"Accept"];
    if (!g_fetches) g_fetches = [NSMutableSet set];
    [g_fetches addObject:f];
    f.dest = dest;
    f.progress = progress;
    f.done = ^(BOOL ok, NSString *why) {
        MGOtaFetch *me = weak;
        if (me) [g_fetches removeObject:me];
        if (ok) {
            done(YES, nil);
            return;
        }
        MGLog(@"updates: %@: %@ -- trying curl", url, why);
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
            NSString *why2 = nil;
            BOOL ok2 = curl_fetch(url, dest, &why2);
            dispatch_async(dispatch_get_main_queue(), ^{ done(ok2, ok2 ? nil : why2); });
        });
    };
    [NSClassFromString(@"NSURLConnection") connectionWithRequest:req delegate:f];
}

/* A file's SHA-256, in hex; nil where it cannot be read. */
static NSString *sha256_of(NSString *path)
{
    NSFileHandle *h = [NSFileHandle fileHandleForReadingAtPath:path];
    CC_SHA256_CTX ctx;
    unsigned char md[CC_SHA256_DIGEST_LENGTH];
    NSMutableString *hex = [NSMutableString string];
    NSData *chunk;
    int i;
    if (!h) return nil;
    CC_SHA256_Init(&ctx);
    while ((chunk = [h readDataOfLength:1 << 20]).length) CC_SHA256_Update(&ctx, chunk.bytes, (CC_LONG)chunk.length);
    [h closeFile];
    CC_SHA256_Final(md, &ctx);
    for (i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) [hex appendFormat:@"%02x", md[i]];
    return hex;
}

/* What a release's notes say is new: its "## What's new" section, bold marks taken off, at most about 700 characters. */
static NSString *whats_new(NSString *notes)
{
    NSRange at = [notes rangeOfString:@"## What's new"], end;
    NSString *part;
    if (at.location == NSNotFound) return @"";
    part = [notes substringFromIndex:NSMaxRange(at)];
    end = [part rangeOfString:@"\n## "];
    if (end.location != NSNotFound) part = [part substringToIndex:end.location];
    part = [[part stringByReplacingOccurrencesOfString:@"**" withString:@""] stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    return part.length > 700 ? [[part substringToIndex:700] stringByAppendingString:@"…"] : part;
}

/* ------------------------------------------------------------------------------------------------- offer, install */

@interface MGOtaOffer : NSObject <UIAlertViewDelegate>
@property (nonatomic, copy) NSDictionary *found;
@property (nonatomic, copy) void (^status)(NSString *);
@end

static MGOtaOffer *g_offer;

static NSString *size_text(long long bytes) { return [NSString stringWithFormat:@"%.1f MB", bytes / 1048576.0]; }

static void install(NSDictionary *found, void (^status)(NSString *))
{
    NSString *version = found[@"version"], *name = found[@"name"];
    NSString *dest = [ota_folder() stringByAppendingPathComponent:name], *part = [dest stringByAppendingString:@".part"];
    __block CFAbsoluteTime said = 0;
    g_busy = YES;
    [[NSFileManager defaultManager] createDirectoryAtPath:ota_folder() withIntermediateDirectories:YES attributes:nil error:NULL];
    say(MGTf(@"ota.summary.downloading", @{ @"version": version }), status);
    fetch(found[@"url"], part,
          ^(long long got, long long total) {
              if (CFAbsoluteTimeGetCurrent() - said < 1) return;
              said = CFAbsoluteTimeGetCurrent();
              if (status) status([NSString stringWithFormat:@"%@: %@ / %@", MGTf(@"ota.summary.downloading", @{ @"version": version }), size_text(got),
                                                         size_text(total > 0 ? total : [found[@"size"] longLongValue])]);
          },
          ^(BOOL ok, NSString *why) {
              NSDictionary *a;
              if (!ok) {
                  g_busy = NO;
                  say(MGTf(@"ota.notDownloaded", @{ @"version": version, @"why": why ?: @"?" }), status);
                  return;
              }
              a = [[NSFileManager defaultManager] attributesOfItemAtPath:part error:NULL];
              if ((long long)a.fileSize != [found[@"size"] longLongValue] ||
                  ([found[@"sha256"] length] && ![sha256_of(part) isEqualToString:[found[@"sha256"] lowercaseString]])) {
                  g_busy = NO;
                  [[NSFileManager defaultManager] removeItemAtPath:part error:NULL];
                  say(MGTf(@"ota.notDownloaded", @{ @"version": version, @"why": MGT(@"ota.notGithubs.ios") }), status);
                  return;
              }
              [[NSFileManager defaultManager] removeItemAtPath:dest error:NULL];
              [[NSFileManager defaultManager] moveItemAtPath:part toPath:dest error:NULL];
              say(MGTf(@"ota.summary.installing", @{ @"version": version }), status);
              dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
                  BOOL done = MGHelper(@"update", @[ dest ]);
                  dispatch_async(dispatch_get_main_queue(), ^{
                      g_busy = NO;
                      [[NSFileManager defaultManager] removeItemAtPath:dest error:NULL];
                      if (!done) {
                          say(MGTf(@"ota.summary.notInstalled", @{ @"version": version, @"why": @"dpkg" }), status);
                          return;
                      }
                      say(MGTf(@"ota.summary.installed", @{ @"version": version }), status);
                      g_offer = [[MGOtaOffer alloc] init];
                      g_offer.found = nil;
                      [[[UIAlertView alloc] initWithTitle:MGTf(@"ota.offer.title.ios", @{ @"version": version })
                                                  message:MGTf(@"ota.summary.installed", @{ @"version": version })
                                                 delegate:g_offer cancelButtonTitle:MGT(@"common.ok") otherButtonTitles:nil] show];
                  });
              });
          });
}

@implementation MGOtaOffer
- (void)alertView:(UIAlertView *)a clickedButtonAtIndex:(NSInteger)index
{
    /* The new Megler installed: this one, whose files are gone from under it, closes, to be opened again. */
    if (!self.found) exit(0);
    if (index != a.cancelButtonIndex) install(self.found, self.status);
}
@end

/*
 * For an unattended check of the way a package comes (autocheck ota-asset:<name>): that asset of the newest release that has
 * it downloaded into <data>/ota as an update is -- GitHub's redirect to its storage, the size and the SHA-256 checked -- and
 * removed again; nothing installed.
 */
void MGOtaFetchAsset(NSString *asset, void (^status)(NSString *summary))
{
    NSString *list = [ota_folder() stringByAppendingPathComponent:@"releases.json"];
    [[NSFileManager defaultManager] createDirectoryAtPath:ota_folder() withIntermediateDirectories:YES attributes:nil error:NULL];
    fetch(k_releases, list, nil, ^(BOOL ok, NSString *why) {
        id releases = ok ? [NSJSONSerialization JSONObjectWithData:[NSData dataWithContentsOfFile:list] ?: [NSData data] options:0 error:NULL] : nil;
        NSDictionary *found = nil;
        for (NSDictionary *r in [releases isKindOfClass:[NSArray class]] ? releases : @[]) {
            for (NSDictionary *a in [r isKindOfClass:[NSDictionary class]] && [r[@"assets"] isKindOfClass:[NSArray class]] ? r[@"assets"] : @[])
                if ([a isKindOfClass:[NSDictionary class]] && [a[@"name"] isEqual:asset]) {
                    found = a;
                    break;
                }
            if (found) break;
        }
        if (!found) {
            say([NSString stringWithFormat:@"asset %@: not found (%@)", asset, why ?: @"no release has it"], status);
            return;
        }
        {
            NSString *dest = [ota_folder() stringByAppendingPathComponent:asset];
            NSString *digest = [found[@"digest"] isKindOfClass:[NSString class]] ? found[@"digest"] : @"";
            CFAbsoluteTime t0 = CFAbsoluteTimeGetCurrent();
            fetch(found[@"browser_download_url"], dest, nil, ^(BOOL got, NSString *why2) {
                NSDictionary *a = [[NSFileManager defaultManager] attributesOfItemAtPath:dest error:NULL];
                NSString *sha = got ? sha256_of(dest) : nil;
                BOOL size_ok = (long long)a.fileSize == [found[@"size"] longLongValue];
                BOOL sha_ok = [digest hasPrefix:@"sha256:"] && [[digest substringFromIndex:7] isEqualToString:sha];
                [[NSFileManager defaultManager] removeItemAtPath:dest error:NULL];
                say([NSString stringWithFormat:@"asset %@: %@, %llu bytes in %.1f s (GitHub's %@: %@), SHA-256 %@", asset,
                                               got ? @"downloaded" : [@"not downloaded: " stringByAppendingString:why2 ?: @"?"], a.fileSize,
                                               CFAbsoluteTimeGetCurrent() - t0, found[@"size"], size_ok ? @"the same" : @"ANOTHER",
                                               sha_ok ? @"GitHub's" : @"NOT GitHub's"],
                    status);
            });
        }
    });
}

/* --------------------------------------------------------------------------------------------------------- asking */

void MGOtaCheck(BOOL asked, void (^status)(NSString *summary))
{
    NSUserDefaults *d = [NSUserDefaults standardUserDefaults];
    NSString *dest = [ota_folder() stringByAppendingPathComponent:@"releases.json"];
    if (g_busy) return;
    if (!asked) {
        if (dev_build() || [MGSettingGet(@"megler.ota", nil) isEqualToString:@"asked"]) return;
        if ([[NSDate date] timeIntervalSince1970] - [d doubleForKey:@"megler.ota.asked"] < 3600) return;
    }
    [d setDouble:[[NSDate date] timeIntervalSince1970] forKey:@"megler.ota.asked"];
    g_busy = YES;
    [[NSFileManager defaultManager] createDirectoryAtPath:ota_folder() withIntermediateDirectories:YES attributes:nil error:NULL];
    say(MGT(@"ota.summary.asking"), status);
    fetch(k_releases, dest, nil, ^(BOOL ok, NSString *why) {
        NSDateFormatter *hm = [[NSDateFormatter alloc] init];
        NSString *when, *best = nil;
        NSMutableDictionary *found = nil;
        id releases;
        g_busy = NO;
        hm.dateFormat = @"HH:mm";
        when = [hm stringFromDate:[NSDate date]];
        if (!ok) {
            say(MGTf(@"ota.summary.failed", @{ @"why": why ?: @"?", @"time": when }), status);
            return;
        }
        releases = [NSJSONSerialization JSONObjectWithData:[NSData dataWithContentsOfFile:dest] ?: [NSData data] options:0 error:NULL];
        for (NSDictionary *r in [releases isKindOfClass:[NSArray class]] ? releases : @[]) {
            if (![r isKindOfClass:[NSDictionary class]] || [r[@"draft"] boolValue] || [r[@"prerelease"] boolValue]) continue;
            for (NSDictionary *a in [r[@"assets"] isKindOfClass:[NSArray class]] ? r[@"assets"] : @[]) {
                NSString *name = [a isKindOfClass:[NSDictionary class]] ? a[@"name"] : nil, *v, *digest;
                if (![name isKindOfClass:[NSString class]] || ![name hasPrefix:@"Megler_"] || ![name hasSuffix:@"_iOS.deb"]) continue;
                v = [name substringWithRange:NSMakeRange(7, name.length - 7 - 8)];
                if (best && compare_versions(v, best) != NSOrderedDescending) continue;
                best = v;
                digest = [a[@"digest"] isKindOfClass:[NSString class]] ? a[@"digest"] : @"";
                found = [@{
                    @"version": v, @"name": name, @"url": a[@"browser_download_url"] ?: @"", @"size": a[@"size"] ?: @0,
                    @"sha256": [digest hasPrefix:@"sha256:"] ? [digest substringFromIndex:7] : @"",
                    @"notes": [r[@"body"] isKindOfClass:[NSString class]] ? r[@"body"] : @""
                } mutableCopy];
            }
        }
        if (!found) {
            say(MGT(@"ota.summary.none.ios"), status);
            return;
        }
        if (compare_versions(best, MGOtaVersion()) != NSOrderedDescending) {
            say(MGTf(@"ota.summary.newest", @{ @"version": MGOtaVersion(), @"suffix": @"iOS", @"time": when }), status);
            return;
        }
        say(MGTf(@"ota.summary.found", @{ @"version": best, @"suffix": @"iOS", @"size": size_text([found[@"size"] longLongValue]) }), status);
        {
            NSString *news = whats_new(found[@"notes"]);
            NSString *message = MGTf(@"ota.offer.ios", @{ @"version": best, @"current": MGOtaVersion(), @"size": size_text([found[@"size"] longLongValue]) });
            if (news.length) message = [NSString stringWithFormat:@"%@\n\n%@\n%@", message, MGT(@"ota.offer.news"), news];
            g_offer = [[MGOtaOffer alloc] init];
            g_offer.found = found;
            g_offer.status = status;
            [[[UIAlertView alloc] initWithTitle:MGTf(@"ota.offer.title.ios", @{ @"version": best }) message:message delegate:g_offer
                              cancelButtonTitle:MGT(@"ota.later") otherButtonTitles:MGT(@"ota.install.ios"), nil] show];
        }
    });
}
