/*
 * The screen an Android app runs on.
 *
 * Its window is a CAEAGLLayer the size of the screen in pixels, in the
 * orientation the app's activity asks for (iOS turns this controller, and
 * the surface size is taken once that is done). The core asks for it as the
 * window host's target and makes the app's EGL window surface of it
 * (MGEGL.m); each finished frame is shown by the window host's present, on
 * the app's render thread.
 *
 * One app runs per process and cannot be unloaded (megler.h): when it ends,
 * Megler says so and quits, and is opened again for the next.
 */
#import "MGPlayerViewController.h"

#import <OpenGLES/ES2/gl.h>
#import <QuartzCore/QuartzCore.h>

#include <pthread.h>
#include <sys/mman.h>

#import "MGAot.h"
#import "MGAudio.h"
#import "MGBackground.h"
#import "MGCamera.h"
#import "MGCodec.h"
#import "MGCanvasGL.h"
#import "MGCore.h"
#import "MGGoogle.h"
#import "MGEGL.h"
#import "MGGfx.h"
#import "MGKeyboard.h"
#import "MGMedia.h"
#import "MGPhoneApps.h"
#import "MGPicker.h"
#import "MGSensors.h"
#import "MGSeparateApps.h"
#import "MGSettings.h"
#import "MGStorage.h"
#import "MGSystem.h"

@interface MGGLView : UIView
@end

@implementation MGGLView
+ (Class)layerClass { return [CAEAGLLayer class]; }
@end

static CAEAGLLayer *g_layer;           /* the window's layer, as the core's threads reach it */
static CALayer *g_picture;             /* a Java app's window: its pictures, as the core composes them */
static CAEAGLLayer *g_under;           /* under it, the pictures kept on the graphics processor (MGGfx.h: the WebView's pages) */
static BOOL g_under_shown;
static int g_layer_w, g_layer_h;       /* the view, in pixels */

/* The layer as a window of `w` x `h` pixels: its drawable that size, stretched over the view when the app asked for another
   size (ANativeWindow_setBuffersGeometry) than the screen's. On the main thread. */
static void shape_layer(int w, int h)
{
    CGFloat scale = [UIScreen mainScreen].scale;
    CALayer *host = g_layer.superlayer;
    CGRect view = host ? host.bounds : g_layer.bounds;
    [CATransaction begin];
    [CATransaction setDisableActions:YES];
    g_layer.contentsScale = scale;
    if (w == g_layer_w && h == g_layer_h) {
        g_layer.transform = CATransform3DIdentity;
        g_layer.frame = view;
    } else {
        g_layer.transform = CATransform3DIdentity;
        g_layer.bounds = CGRectMake(0, 0, w / scale, h / scale);
        g_layer.position = CGPointMake(CGRectGetMidX(view), CGRectGetMidY(view));
        g_layer.transform = CATransform3DMakeScale(view.size.width / (w / scale), view.size.height / (h / scale), 1);
    }
    [CATransaction commit];
}

static bool w_attach(void *user, void *device) { return true; }

static void *w_acquire(void *user, int w, int h)
{
    if ([NSThread isMainThread]) shape_layer(w, h);
    else dispatch_sync(dispatch_get_main_queue(), ^{ shape_layer(w, h); });
    MGLog(@"window: the app's surface is %dx%d (the screen %dx%d)", w, h, g_layer_w, g_layer_h);
    return (__bridge void *)g_layer;
}

/*
 * Flag `shots` (a file of that name in /var/mobile/Library/Megler/flags): the frames shown at about 3, 6, 10, 15, 20, 30,
 * 45 and 60 seconds into the app are written to <data>/shots/shot-<seconds>.png, for runs nobody watches.
 */
static int g_shot_next = -1;
static CFAbsoluteTime g_started;
static NSString *g_started_apk;

NSString *MGPlayerStartedApk(void) { return g_started_apk; }

static NSString *g_pending_activity;
static NSString *g_launcher;           /* the app's launcher activity, for an app that ran with no window and is opened */

void MGPlayerShowLauncher(void)
{
    if (!g_launcher) return;
    MGLog(@"run: the launcher activity %@, the app opened by its user", g_launcher);
    MGCALL1(megler_start_activity, [g_launcher UTF8String]);
    MGCALL1(megler_set_focused, 1);
}

void MGPlayerStartActivity(NSString *activity)
{
    if (g_started_apk) {
        MGLog(@"run: the activity %@ asked for", activity);
        MGCALL1(megler_start_activity, [activity UTF8String]);
    } else {
        g_pending_activity = [activity copy];
    }
}

/* A picture asked for by name (the scripted taps below), taken with the next frame shown. */
static pthread_mutex_t g_ask_lock = PTHREAD_MUTEX_INITIALIZER;
static NSString *g_shot_asked;

static void ask_shot(NSString *name)
{
    pthread_mutex_lock(&g_ask_lock);
    g_shot_asked = name;
    pthread_mutex_unlock(&g_ask_lock);
}

static NSString *take_asked(void)
{
    NSString *name;
    pthread_mutex_lock(&g_ask_lock);
    name = g_shot_asked;
    g_shot_asked = nil;
    pthread_mutex_unlock(&g_ask_lock);
    return name ? [MGDataFolder() stringByAppendingPathComponent:[@"shots" stringByAppendingPathComponent:name]] : nil;
}

static void maybe_shoot(void)
{
    static const int at[] = { 3, 6, 10, 15, 20, 30, 45, 60 };
    double t;
    NSString *asked = take_asked();
    if (asked) MGLog(@"shots: %@ %@", asked.lastPathComponent, MGEGLCapture(g_layer, asked) ? @"written" : @"FAILED");
    if (g_shot_next < 0) {
        g_shot_next = [[NSFileManager defaultManager] fileExistsAtPath:[MGDataFolder() stringByAppendingPathComponent:@"flags/shots"]] ? 0 : 99;
        if (!g_shot_next) [[NSFileManager defaultManager] createDirectoryAtPath:[MGDataFolder() stringByAppendingPathComponent:@"shots"]
                                                    withIntermediateDirectories:YES attributes:nil error:NULL];
    }
    if (g_shot_next >= (int)(sizeof(at) / sizeof(at[0]))) return;
    t = CFAbsoluteTimeGetCurrent() - g_started;
    if (t < at[g_shot_next]) return;
    @autoreleasepool {
        NSString *path = [MGDataFolder() stringByAppendingPathComponent:[NSString stringWithFormat:@"shots/shot-%02d.png", at[g_shot_next]]];
        MGLog(@"shots: %@ %@", path.lastPathComponent, MGEGLCapture(g_layer, path) ? @"written" : @"FAILED");
    }
    g_shot_next++;
}

static pthread_mutex_t g_hold_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_hold_cond = PTHREAD_COND_INITIALIZER;
static BOOL g_hold, g_parked;

void MGPlayerHold(BOOL hold)
{
    MGCanvasHold(hold);
    pthread_mutex_lock(&g_hold_lock);
    g_hold = hold;
    pthread_cond_broadcast(&g_hold_cond);
    if (hold && g_layer) {
        struct timespec ts = { 1, 0 };
        while (!g_parked) {
            if (pthread_cond_timedwait_relative_np(&g_hold_cond, &g_hold_lock, &ts) == ETIMEDOUT) break;
        }
        MGLog(@"window: %@", g_parked ? @"the app's drawing is held while Megler is not in front" : @"the app drew no frame within a second: its drawing is taken to have stopped");
    }
    pthread_mutex_unlock(&g_hold_lock);
}

/* On the render thread, after a frame: there while Megler is in the background, with nothing left for the GPU to do. */
static void park_if_held(void)
{
    if (!g_hold) return;
    glFinish();
    pthread_mutex_lock(&g_hold_lock);
    g_parked = YES;
    pthread_cond_broadcast(&g_hold_cond);
    while (g_hold) pthread_cond_wait(&g_hold_cond, &g_hold_lock);
    g_parked = NO;
    pthread_mutex_unlock(&g_hold_lock);
}

static void w_present(void *user)
{
    static int frames;
    static CFAbsoluteTime last;
    CFAbsoluteTime t0 = CFAbsoluteTimeGetCurrent(), t1;
    maybe_shoot();
    MGEGLPresent(g_layer);
    t1 = CFAbsoluteTimeGetCurrent();
    frames++;
    /* The first frames, and one in 300 after, timed: how long showing takes, and how long since the frame before. */
    if (frames <= 5 || frames % 300 == 0)
        MGLog(@"window: frame %d shown in %.1f ms, %.1f ms after the one before", frames, (t1 - t0) * 1000, last ? (t0 - last) * 1000 : 0.0);
    park_if_held();
    last = CFAbsoluteTimeGetCurrent();
}
static void w_release(void *user) { }

/*
 * A Java app's window: each picture the core finishes (B, G, R, A premultiplied, the top row first) is copied before this
 * returns, as megler.h asks, and shown as the contents of a plain layer on the main thread. A picture that comes while
 * the one before is still waiting to be shown takes its place.
 */
static pthread_mutex_t g_pic_lock = PTHREAD_MUTEX_INITIALIZER;
static CGImageRef g_pic_waiting;
static CGImageRef g_pic_last;          /* the newest picture, for the shots: an app that waits draws none */
static int g_pic_count;

/*
 * A shot of the window as it shows: where pictures kept on the graphics processor show through the views' holes, those
 * (composed again and read back) under the views' picture. The picture itself where there are none. The caller releases it.
 */
static CGImageRef shown_picture(CGImageRef pic)
{
    const int w = (int)CGImageGetWidth(pic), h = (int)CGImageGetHeight(pic);
    CGImageRef under = NULL, out = NULL;
    CGContextRef cg;
    CGColorSpaceRef rgb;
    if (!g_under || !g_under_shown || MGCanvasShown()) return CGImageRetain(pic);
    if (!MGGfxComposeUnder((__bridge void *)g_under, w, h, &under) || !under) return CGImageRetain(pic);
    rgb = CGColorSpaceCreateDeviceRGB();
    cg = CGBitmapContextCreate(NULL, (size_t)w, (size_t)h, 8, 0, rgb, kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
    CGColorSpaceRelease(rgb);
    if (cg) {
        CGContextDrawImage(cg, CGRectMake(0, 0, w, h), under);
        CGContextDrawImage(cg, CGRectMake(0, 0, w, h), pic);
        out = CGBitmapContextCreateImage(cg);
        CGContextRelease(cg);
    }
    CGImageRelease(under);
    return out ? out : CGImageRetain(pic);
}

/* Twice a second on the main thread, for a Java app: its shots are of the newest picture, whether or not one came since. */
static void shoot_picture(void)
{
    static const int at[] = { 3, 6, 10, 15, 20, 30, 45, 60, 90, 120, 150, 180, 240, 300 };
    double t;
    CGImageRef img;
    NSString *asked;
    /* (Drawn on the graphics processor, the window is read back only for a shot that is due.) */
    if (MGCanvasShown()) {
        t = CFAbsoluteTimeGetCurrent() - g_started;
        pthread_mutex_lock(&g_ask_lock);
        asked = g_shot_asked;
        pthread_mutex_unlock(&g_ask_lock);
        if (!asked && g_shot_next >= 0 && (g_shot_next >= (int)(sizeof(at) / sizeof(at[0])) || t < at[g_shot_next])) return;
        img = MGCanvasShot();
    } else {
        pthread_mutex_lock(&g_pic_lock);
        img = g_pic_last ? CGImageRetain(g_pic_last) : NULL;
        pthread_mutex_unlock(&g_pic_lock);
    }
    if (!img) return;
    asked = take_asked();
    if (asked) {
        CGImageRef shown = shown_picture(img);
        BOOL ok = [UIImagePNGRepresentation([UIImage imageWithCGImage:shown]) writeToFile:asked atomically:YES];
        CGImageRelease(shown);
        MGLog(@"shots: %@ %@", asked.lastPathComponent, ok ? @"written" : @"FAILED");
    }
    if (g_shot_next < 0) {
        g_shot_next = [[NSFileManager defaultManager] fileExistsAtPath:[MGDataFolder() stringByAppendingPathComponent:@"flags/shots"]] ? 0 : 99;
        if (!g_shot_next) [[NSFileManager defaultManager] createDirectoryAtPath:[MGDataFolder() stringByAppendingPathComponent:@"shots"]
                                                    withIntermediateDirectories:YES attributes:nil error:NULL];
    }
    t = CFAbsoluteTimeGetCurrent() - g_started;
    if (g_shot_next < (int)(sizeof(at) / sizeof(at[0])) && t >= at[g_shot_next]) {
        @autoreleasepool {
            NSString *path = [MGDataFolder() stringByAppendingPathComponent:[NSString stringWithFormat:@"shots/shot-%02d.png", at[g_shot_next]]];
            CGImageRef shown = shown_picture(img);
            BOOL ok = [UIImagePNGRepresentation([UIImage imageWithCGImage:shown]) writeToFile:path atomically:YES];
            CGImageRelease(shown);
            MGLog(@"shots: %@ %@", path.lastPathComponent, ok ? @"written" : @"FAILED");
        }
        g_shot_next++;
    }
    CGImageRelease(img);
}

/*
 * The pictures' pixels: a few buffers of the window's size, made once and used again, each given to the CGImage that shows
 * a picture and back here when Core Animation lets go of it (the data provider's release). A copy made for each picture
 * (CFDataCreate) was 3 MB of new addresses in one piece some ten times a second; in Google's sign-in on the iPad 2, where
 * the process's 1 GB of addresses was cut into stretches of 2 MB at most, the copy as the keyboard came up found none, and
 * CoreFoundation ends the process where its malloc fails. With every buffer still shown or waiting, a picture is left out
 * (the next one comes), never made in new memory.
 */
#define PIC_BUFFERS 4
static struct {
    void *at;
    size_t size;
    BOOL used;
} g_pic_buf[PIC_BUFFERS];
static pthread_mutex_t g_pic_buf_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_pic_left_out;

static void *pic_buffer_take(size_t size)
{
    void *got = NULL;
    int i;
    pthread_mutex_lock(&g_pic_buf_lock);
    for (i = 0; i < PIC_BUFFERS && !got; i++) {
        if (g_pic_buf[i].used) continue;
        if (g_pic_buf[i].at && g_pic_buf[i].size != size) {
            munmap(g_pic_buf[i].at, g_pic_buf[i].size);
            g_pic_buf[i].at = NULL;
        }
        if (!g_pic_buf[i].at) {
            void *m = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0);
            if (m == MAP_FAILED) continue;
            g_pic_buf[i].at = m;
            g_pic_buf[i].size = size;
        }
        g_pic_buf[i].used = YES;
        got = g_pic_buf[i].at;
    }
    pthread_mutex_unlock(&g_pic_buf_lock);
    return got;
}

static void pic_buffer_give(void *info, const void *data, size_t size)
{
    int i;
    (void)info;
    (void)size;
    pthread_mutex_lock(&g_pic_buf_lock);
    for (i = 0; i < PIC_BUFFERS; i++)
        if (g_pic_buf[i].at == data) g_pic_buf[i].used = NO;
    pthread_mutex_unlock(&g_pic_buf_lock);
}

static void w_present_pixels(void *user, const void *pixels, int width, int height, int stride)
{
    const size_t bytes = (size_t)stride * (size_t)height;
    MGEGLQuad quads[8];
    int nquads;
    void *buf;
    CGDataProviderRef dp;
    CGColorSpaceRef rgb;
    CGImageRef img;
    bool post;
    if (!pixels) return;
    MGCanvasCovered();
    MGGfxWindowPixels(pixels);
    if (!(buf = pic_buffer_take(bytes))) {
        if (++g_pic_left_out <= 3 || g_pic_left_out % 100 == 0)
            MGLog(@"window: a picture left out, every buffer of its pixels still shown or waiting, or none could be made (%d so far)", g_pic_left_out);
        return;
    }
    memcpy(buf, pixels, bytes);
    dp = CGDataProviderCreateWithData(NULL, buf, bytes, pic_buffer_give);
    if (!dp) {
        pic_buffer_give(NULL, buf, bytes);
        return;
    }
    /* The pictures kept on the graphics processor that show through the window's holes: the window's then with its alpha. */
    nquads = MGGfxWindowQuads(quads, (int)(sizeof(quads) / sizeof(quads[0])));
    rgb = CGColorSpaceCreateDeviceRGB();
    img = CGImageCreate((size_t)width, (size_t)height, 8, 32, (size_t)stride, rgb,
                        (nquads ? kCGImageAlphaPremultipliedFirst : kCGImageAlphaNoneSkipFirst) | kCGBitmapByteOrder32Little, dp, NULL, false,
                        kCGRenderingIntentDefault);
    CGColorSpaceRelease(rgb);
    CGDataProviderRelease(dp);
    if (!img) return;
    if (++g_pic_count <= 3 || g_pic_count % 100 == 0) MGLog(@"window: picture %d of the app's views, %dx%d", g_pic_count, width, height);
    pthread_mutex_lock(&g_pic_lock);
    post = g_pic_waiting == NULL;
    if (g_pic_waiting) CGImageRelease(g_pic_waiting);
    g_pic_waiting = img;
    if (g_pic_last) CGImageRelease(g_pic_last);
    g_pic_last = CGImageRetain(img);
    pthread_mutex_unlock(&g_pic_lock);
    if (post)
        dispatch_async(dispatch_get_main_queue(), ^{
            CGImageRef show;
            pthread_mutex_lock(&g_pic_lock);
            show = g_pic_waiting;
            g_pic_waiting = NULL;
            pthread_mutex_unlock(&g_pic_lock);
            if (!show) return;
            [CATransaction begin];
            [CATransaction setDisableActions:YES];
            g_picture.contents = (__bridge id)show;
            /* (The pictures under it, drawn now, shown in the same transaction: the holes and what shows in them together.) */
            if (g_under) {
                const int n = MGGfxComposeUnder((__bridge void *)g_under, (int)CGImageGetWidth(show), (int)CGImageGetHeight(show), NULL);
                if ((n > 0) != g_under_shown) {
                    g_under_shown = n > 0;
                    g_under.hidden = !g_under_shown;
                    g_picture.opaque = !g_under_shown;
                    g_picture.backgroundColor = g_under_shown ? NULL : [UIColor blackColor].CGColor;
                    MGLog(@"window: %d picture(s) kept on the graphics processor shown under the views", n);
                }
            }
            [CATransaction commit];
            CGImageRelease(show);
        });
}

/*
 * The window's pictures are drawn and shown on the graphics processor from now on (MGCanvasGL.m), in a layer of their own over
 * the one present_pixels fills -- whose last picture and buffers, 3 MB each on an iPad 2, are let go of --, or that one is seen again.
 */
static CALayer *g_views;

static void views_shown(BOOL shown)
{
    int i;
    [CATransaction begin];
    [CATransaction setDisableActions:YES];
    g_views.hidden = !shown;
    if (shown) {
        g_picture.contents = nil;
        if (g_under) g_under.hidden = YES;
        g_under_shown = NO;
        g_picture.opaque = YES;
        g_picture.backgroundColor = [UIColor blackColor].CGColor;
    }
    [CATransaction commit];
    MGLog(@"window: the app's views are shown %@", shown ? @"by the graphics processor" : @"from their memory");
    if (!shown) return;
    pthread_mutex_lock(&g_pic_lock);
    if (g_pic_last) CGImageRelease(g_pic_last);
    g_pic_last = NULL;
    pthread_mutex_unlock(&g_pic_lock);
    pthread_mutex_lock(&g_pic_buf_lock);
    for (i = 0; i < PIC_BUFFERS; i++) {
        if (g_pic_buf[i].used || !g_pic_buf[i].at) continue;
        munmap(g_pic_buf[i].at, g_pic_buf[i].size);
        g_pic_buf[i].at = NULL;
    }
    pthread_mutex_unlock(&g_pic_buf_lock);
}

/*
 * Flags for a run nobody touches, the ones Megler for Windows 10 Mobile reads (only their names count):
 *   px-S-X-Y     a finger down at second S at X,Y of the app's surface, in its pixels, and up a moment later
 *   swipe-S-X-Y-TO  a finger down at second S at X,Y, drawn up or down to the height TO in 0.3 s, and up: a list thrown
 *   key-S-C      the key with Android's code C (66 Enter, 4 Back, 82 Menu) pressed at second S, let go a moment later
 *   text-S-WORD  WORD typed at second S, as the keyboard gives a word ("_" for a space)
 *   turn-S-R     the device turned at second S to UIInterfaceOrientation R (1 upright, 2 upside down, 3 and 4 on its side
 *                with the home button on the right and on the left), as a hand would turn it: the app takes it as the
 *                screen turning if it takes that way up (megler_display_host)
 *   answer-S-B   the question up at second S (a UIAlertView: a permission, an uninstall, adb's) answered with its button B;
 *                likewise tried each second for twenty
 *   pick-S-WHAT  the picker up at second S answered (MGPickerScript): "cancel", a file by its path under /sdcard ("+" for
 *                "/"), "folder:<path>", or "shoot" for the camera; tried each second for twenty while none is up
 *   uishot-S     UIKit's windows at second S (the questions, the pickers), as shots/ui-S.png
 *   stacks-S     where every thread of the app is at second S, in the log (megler_say_stacks): for an app that stands still
 * Each is followed two seconds later by the app's next frame, as shots/shot-tap-S.png (shot-key-S, shot-text-S, shot-turn-S;
 * three seconds after a turn).
 */
/* `step` tried now and each second after, `tries` times in all, until it says it is done. */
static void script_retry(int tries, BOOL (^step)(void), NSString *gave_up)
{
    if (step()) return;
    if (tries <= 1) {
        MGLog(@"script: %@", gave_up);
        return;
    }
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC), dispatch_get_main_queue(), ^{ script_retry(tries - 1, step, gave_up); });
}

static void answer_alert(UIView *v, int button, BOOL *done)
{
    if (*done) return;
    if ([v isKindOfClass:[UIAlertView class]]) {
        UIAlertView *a = (UIAlertView *)v;
        MGLog(@"script: the question \"%@\" answered \"%@\"", a.title, button < a.numberOfButtons ? [a buttonTitleAtIndex:button] : @"?");
        [a dismissWithClickedButtonIndex:button animated:YES];
        *done = YES;
        return;
    }
    for (UIView *sub in v.subviews) answer_alert(sub, button, done);
}

static void after(double seconds, dispatch_block_t block)
{
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), block);
}

/* The finger's next place of eighteen, a sixtieth of a second after the one before. (Each was a timer of its own, which may come
   in another order where the processor is busy: a list on an iPhone 4 went the other way at times, and has not since.) */
static void draw_on(int x, int from, int to, int step)
{
    after(1 / 60.0, ^{
        enum { STEPS = 18 };
        const float at = from + (to - from) * (float)step / STEPS;
        MGCALL4(megler_touch, 1, 0, MGFloatBits((float)x), MGFloatBits(at));
        if (step < STEPS) draw_on(x, from, to, step + 1);
        else MGCALL4(megler_touch, 2, 0, MGFloatBits((float)x), MGFloatBits(at));
    });
}

static void schedule_script(void)
{
    NSString *folder = [MGDataFolder() stringByAppendingPathComponent:@"flags"];
    NSArray *names = [[NSFileManager defaultManager] contentsOfDirectoryAtPath:folder error:NULL];
    BOOL any = NO;
    for (NSString *name in names) {
        int s = 0, x = 0, y = 0, code = 0, used = 0, to = 0;
        const char *n = [name UTF8String];
        double wait;
        if (sscanf(n, "px-%d-%d-%d", &s, &x, &y) == 3) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                MGLog(@"script: %d s, a tap at %d,%d", s, x, y);
                MGCALL4(megler_touch, 0, 0, MGFloatBits((float)x), MGFloatBits((float)y));
                after(0.08, ^{ MGCALL4(megler_touch, 2, 0, MGFloatBits((float)x), MGFloatBits((float)y)); });
                after(2, ^{ ask_shot([NSString stringWithFormat:@"shot-tap-%02d.png", s]); });
            });
        } else if (sscanf(n, "swipe-%d-%d-%d-%d", &s, &x, &y, &to) == 4) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                MGLog(@"script: %d s, a finger drawn from %d,%d to %d,%d", s, x, y, x, to);
                MGCALL4(megler_touch, 0, 0, MGFloatBits((float)x), MGFloatBits((float)y));
                draw_on(x, y, to, 1);
                after(2, ^{ ask_shot([NSString stringWithFormat:@"shot-swipe-%02d.png", s]); });
            });
        } else if (sscanf(n, "key-%d-%d", &s, &code) == 2) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                MGLog(@"script: %d s, key %d", s, code);
                MGCALL2(megler_key, code, 1);
                after(0.08, ^{ MGCALL2(megler_key, code, 0); });
                after(2, ^{ ask_shot([NSString stringWithFormat:@"shot-key-%02d.png", s]); });
            });
        } else if (sscanf(n, "turn-%d-%d", &s, &code) == 2) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                MGLog(@"script: %d s, the device turned to %d", s, code);
                [[UIDevice currentDevice] setValue:@(code) forKey:@"orientation"];
                [UIViewController attemptRotationToDeviceOrientation];
                after(3, ^{ ask_shot([NSString stringWithFormat:@"shot-turn-%02d.png", s]); });
            });
        } else if (sscanf(n, "answer-%d-%d", &s, &code) == 2) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{ script_retry(20, ^BOOL {
                BOOL done = NO;
                for (UIWindow *w in [UIApplication sharedApplication].windows) answer_alert(w, code, &done);
                return done;
            }, [NSString stringWithFormat:@"%d s, no question came up to answer", s]); });
        } else if (sscanf(n, "pick-%d-%n", &s, &used) >= 1 && used > 0) {
            NSString *what = [[name substringFromIndex:(NSUInteger)used] stringByReplacingOccurrencesOfString:@"+" withString:@"/"];
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{ script_retry(20, ^BOOL {
                if (!MGPickerScript(what)) return NO;
                MGLog(@"script: %d s, the picker answered %@", s, what);
                return YES;
            }, [NSString stringWithFormat:@"%d s, no picker came up to answer %@", s, what]); });
        } else if (sscanf(n, "stacks-%d", &s) == 1) {
            after(s - (CFAbsoluteTimeGetCurrent() - g_started), ^{
                MGLog(@"script: %d s, every thread's stack asked for", s);
                MGCALL0(megler_say_stacks);
            });
        } else if (sscanf(n, "uishot-%d", &s) == 1) {
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                CGSize size = [UIScreen mainScreen].bounds.size;
                UIImage *shot;
                UIGraphicsBeginImageContextWithOptions(size, YES, 1);
                for (UIWindow *w in [UIApplication sharedApplication].windows) {
                    CGContextRef c = UIGraphicsGetCurrentContext();
                    CGContextSaveGState(c);
                    CGContextConcatCTM(c, w.transform);
                    [w.layer renderInContext:c];
                    CGContextRestoreGState(c);
                }
                shot = UIGraphicsGetImageFromCurrentImageContext();
                UIGraphicsEndImageContext();
                [UIImagePNGRepresentation(shot) writeToFile:[MGDataFolder() stringByAppendingPathComponent:[NSString stringWithFormat:@"shots/ui-%02d.png", s]]
                                                 atomically:YES];
                MGLog(@"script: %d s, UIKit's windows shot", s);
            });
        } else if (sscanf(n, "text-%d-%n", &s, &used) >= 1 && used > 0) {
            NSString *word = [[name substringFromIndex:(NSUInteger)used] stringByReplacingOccurrencesOfString:@"_" withString:@" "];
            wait = s - (CFAbsoluteTimeGetCurrent() - g_started);
            after(wait, ^{
                MGLog(@"script: %d s, typed \"%@\"", s, word);
                MGCALL1(megler_text_commit, [word UTF8String]);
                after(2, ^{ ask_shot([NSString stringWithFormat:@"shot-text-%02d.png", s]); });
            });
        } else {
            continue;
        }
        any = YES;
    }
    if (any) [[NSFileManager defaultManager] createDirectoryAtPath:[MGDataFolder() stringByAppendingPathComponent:@"shots"]
                                       withIntermediateDirectories:YES attributes:nil error:NULL];
}

/* Where an app written in Java finds Android's libcore, the framework and the fonts (tools/ios-android-root.sh puts it there). */
static NSString *android_root(void) { return [MGDataFolder() stringByAppendingPathComponent:@"android"]; }

static void on_exit_app(void *user, int status, const char *reason)
{
    NSString *why = reason ? [NSString stringWithUTF8String:reason] : nil;
    MGLog(@"the app ended: status %d%@%@", status, why ? @", " : @"", why ?: @"");
    /* (The compile alone ended, badly: the app starts all the same.) */
    if (MGAotRunning()) {
        NSString *how = [NSString stringWithFormat:@"the compile ended with status %d%@%@", status, why ? @", " : @"", why ?: @""];
        dispatch_async(dispatch_get_main_queue(), ^{ MGAotEnded(how); });
        return;
    }
    /* An app of its own that ended by itself is gone, as an Android app is: back to the home screen. */
    if (MGSeparateApk() && !why) {
        dispatch_async(dispatch_get_main_queue(), ^{ exit(0); });
        return;
    }
    dispatch_async(dispatch_get_main_queue(), ^{
        UIAlertView *a = [[UIAlertView alloc] initWithTitle:why ? @"The app stopped" : @"The app has ended"
                                                    message:[NSString stringWithFormat:@"%@\n\nMegler closes now; open it again to run another app.",
                                                                                       why ?: [NSString stringWithFormat:@"It exited with status %d.", status]]
                                                   delegate:(id<UIAlertViewDelegate>)[UIApplication sharedApplication].delegate
                                          cancelButtonTitle:@"OK"
                                          otherButtonTitles:nil];
        a.tag = 4242;
        [a show];
    });
}

/*
 * The app's screen (megler_display_host): which way up the activity in front wants it, how bright, and whether it is kept
 * on. The app's wish comes on its threads and is done on the main thread:
 *   orientation  the interface orientations the controller allows (supportedInterfaceOrientations); where the screen is
 *                held another way now, iOS is asked to turn it (UIDevice's orientation, set: iOS 6 has no public way), and
 *                each turn, the user's or this, gives the app a surface of the new shape (megler_set_surface), as Android's
 *                configuration change. An iPad takes every way up for an app that names none; an iPhone upright.
 *   brightness   UIScreen's brightness while the app is in front, the screen's own put back as it leaves the front
 *                (iOS keeps a brightness set for every app after).
 *   keep_awake, window_awake  iOS's idle timer off while either holds (iOS has no screen saver of its own to come over).
 */
static int g_requested = MEGLER_ORIENTATION_UNSPECIFIED;
static float g_bright_app = -1, g_bright_was = -1;
static bool g_keep_awake = true, g_window_awake;

static UIInterfaceOrientationMask mask_of(int requested)
{
    BOOL pad = [UIDevice currentDevice].userInterfaceIdiom == UIUserInterfaceIdiomPad;
    switch (requested) {
    case MEGLER_ORIENTATION_LANDSCAPE:
    case MEGLER_ORIENTATION_SENSOR_LANDSCAPE:
    case MEGLER_ORIENTATION_USER_LANDSCAPE: return UIInterfaceOrientationMaskLandscape;
    case MEGLER_ORIENTATION_REVERSE_LANDSCAPE: return UIInterfaceOrientationMaskLandscapeLeft;
    case MEGLER_ORIENTATION_PORTRAIT: return UIInterfaceOrientationMaskPortrait;
    case MEGLER_ORIENTATION_REVERSE_PORTRAIT: return UIInterfaceOrientationMaskPortraitUpsideDown;
    case MEGLER_ORIENTATION_SENSOR_PORTRAIT:
    case MEGLER_ORIENTATION_USER_PORTRAIT: return UIInterfaceOrientationMaskPortrait | UIInterfaceOrientationMaskPortraitUpsideDown;
    case MEGLER_ORIENTATION_NOSENSOR:
    case MEGLER_ORIENTATION_LOCKED: return 1u << [UIApplication sharedApplication].statusBarOrientation;
    case MEGLER_ORIENTATION_SENSOR:
    case MEGLER_ORIENTATION_FULL_SENSOR:
    case MEGLER_ORIENTATION_FULL_USER: return UIInterfaceOrientationMaskAll;
    default: return pad ? UIInterfaceOrientationMaskAll : UIInterfaceOrientationMaskPortrait;
    }
}

/* Android's Surface.ROTATION_* of an interface orientation: quarter turns anticlockwise from the iPad held upright. */
static int rotation_of(UIInterfaceOrientation o)
{
    switch (o) {
    case UIInterfaceOrientationLandscapeRight: return 1;       /* the home button on the right: turned anticlockwise */
    case UIInterfaceOrientationPortraitUpsideDown: return 2;
    case UIInterfaceOrientationLandscapeLeft: return 3;
    default: return 0;
    }
}

static void d_orientation(void *user, int requested)
{
    dispatch_async(dispatch_get_main_queue(), ^{
        UIInterfaceOrientationMask mask = mask_of(requested);
        UIInterfaceOrientation now = [UIApplication sharedApplication].statusBarOrientation;
        if (requested == g_requested) return;
        g_requested = requested;
        MGLog(@"screen: the app wants Android's orientation %d", requested);
        if (!(mask & (1u << now))) {
            /* Held a way the app does not take: turned to the first way it does. */
            UIInterfaceOrientation to = (mask & UIInterfaceOrientationMaskLandscapeRight) ? UIInterfaceOrientationLandscapeRight
                                        : (mask & UIInterfaceOrientationMaskLandscapeLeft) ? UIInterfaceOrientationLandscapeLeft
                                        : (mask & UIInterfaceOrientationMaskPortrait) ? UIInterfaceOrientationPortrait
                                        : UIInterfaceOrientationPortraitUpsideDown;
            [[UIDevice currentDevice] setValue:@(to) forKey:@"orientation"];
        }
        [UIViewController attemptRotationToDeviceOrientation];
    });
}

static void brightness_apply(void)
{
    UIScreen *screen = [UIScreen mainScreen];
    if (g_bright_app >= 0) {
        if (g_bright_was < 0) g_bright_was = screen.brightness;
        screen.brightness = g_bright_app;
    } else if (g_bright_was >= 0) {
        screen.brightness = g_bright_was;
        g_bright_was = -1;
    }
}

static void d_brightness(void *user, float level)
{
    dispatch_async(dispatch_get_main_queue(), ^{
        g_bright_app = level < 0 ? -1 : level > 1 ? 1 : level;
        MGLog(@"screen: the app wants the brightness %@", g_bright_app < 0 ? @"the phone's" : [NSString stringWithFormat:@"%.2f", g_bright_app]);
        if ([UIApplication sharedApplication].applicationState == UIApplicationStateActive) brightness_apply();
    });
}

static void awake_apply(void) { [UIApplication sharedApplication].idleTimerDisabled = g_keep_awake || g_window_awake; }

static void d_keep_awake(void *user, bool awake)
{
    dispatch_async(dispatch_get_main_queue(), ^{
        g_keep_awake = awake;
        awake_apply();
    });
}

static void d_window_awake(void *user, bool on)
{
    dispatch_async(dispatch_get_main_queue(), ^{
        g_window_awake = on;
        awake_apply();
    });
}

void MGScreenFront(BOOL front)
{
    if (front) {
        brightness_apply();
        awake_apply();
    } else if (g_bright_was >= 0) {
        /* The screen's own brightness back as the app leaves the front; the app's again when it comes back. */
        [UIScreen mainScreen].brightness = g_bright_was;
        g_bright_was = -1;
    }
}

static megler_display_host display_host(void)
{
    megler_display_host h;
    memset(&h, 0, sizeof(h));
    h.orientation = d_orientation;
    h.brightness = d_brightness;
    h.keep_awake = d_keep_awake;
    h.window_awake = d_window_awake;
    return h;
}

@interface MGPlayerViewController () <UIActionSheetDelegate> {
    NSString *_apk;
    MGKeyboard *_keys;
    BOOL _back_was_keyboard;           /* the Back that went down put the keyboard away: its up goes nowhere */
    NSDictionary *_report;
    MGGLView *_gl;
    UIButton *_back;
    UIView *_pic;
    BOOL _started;
    NSMutableArray *_touches;          /* index = pointer id; NSNull where free */
}
@end

@implementation MGPlayerViewController

- (instancetype)initWithApk:(NSString *)path report:(NSDictionary *)report
{
    if ((self = [super initWithNibName:nil bundle:nil])) {
        _apk = [path copy];
        _report = report;
        _touches = [NSMutableArray array];
        self.wantsFullScreenLayout = YES;
    }
    return self;
}

- (void)loadView
{
    UIView *root = [[UIView alloc] initWithFrame:[UIScreen mainScreen].bounds];
    root.backgroundColor = [UIColor blackColor];
    _gl = [[MGGLView alloc] initWithFrame:root.bounds];
    _gl.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    _gl.multipleTouchEnabled = YES;
    _gl.userInteractionEnabled = NO;
    ((CAEAGLLayer *)_gl.layer).opaque = YES;
    ((CAEAGLLayer *)_gl.layer).drawableProperties = @{ kEAGLDrawablePropertyRetainedBacking: @NO,
                                                       kEAGLDrawablePropertyColorFormat: kEAGLColorFormatRGBA8 };
    [root addSubview:_gl];
    /* Under a Java app's window, the pictures it keeps on the graphics processor (MGGfx.h): shown where there are any. */
    {
        MGGLView *under = [[MGGLView alloc] initWithFrame:root.bounds];
        under.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
        under.userInteractionEnabled = NO;
        under.layer.contentsScale = [UIScreen mainScreen].scale;
        ((CAEAGLLayer *)under.layer).opaque = YES;
        ((CAEAGLLayer *)under.layer).drawableProperties = @{ kEAGLDrawablePropertyRetainedBacking: @NO,
                                                             kEAGLDrawablePropertyColorFormat: kEAGLColorFormatRGBA8 };
        under.layer.hidden = YES;
        [root addSubview:under];
        g_under = (CAEAGLLayer *)under.layer;
    }
    /* A Java app's window, over the OpenGL one, shown only for such an app. */
    _pic = [[UIView alloc] initWithFrame:root.bounds];
    _pic.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    _pic.userInteractionEnabled = NO;
    _pic.hidden = YES;
    _pic.backgroundColor = [UIColor blackColor];
    _pic.layer.contentsGravity = kCAGravityResize;
    [root addSubview:_pic];
    /* And over that one, the same window drawn on the graphics processor (MGCanvasGL.h), once it is. */
    {
        MGGLView *views = [[MGGLView alloc] initWithFrame:root.bounds];
        views.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
        views.userInteractionEnabled = NO;
        views.layer.contentsScale = [UIScreen mainScreen].scale;
        ((CAEAGLLayer *)views.layer).opaque = YES;
        ((CAEAGLLayer *)views.layer).drawableProperties = @{ kEAGLDrawablePropertyRetainedBacking: @NO,
                                                             kEAGLDrawablePropertyColorFormat: kEAGLColorFormatRGBA8 };
        views.layer.hidden = YES;
        [root addSubview:views];
        g_views = views.layer;
    }
    root.multipleTouchEnabled = YES;
    /* Android's Back, which iOS has no key for: a small button in the corner. */
    _back = [UIButton buttonWithType:UIButtonTypeCustom];
    _back.frame = CGRectMake(4, 4, 44, 44);
    _back.alpha = 0.35;
    [_back setTitle:@"◀" forState:UIControlStateNormal];
    _back.titleLabel.font = [UIFont boldSystemFontOfSize:22];
    [_back setTitleColor:[UIColor whiteColor] forState:UIControlStateNormal];
    [_back addTarget:self action:@selector(backDown) forControlEvents:UIControlEventTouchDown];
    [_back addTarget:self action:@selector(backUp) forControlEvents:UIControlEventTouchUpInside | UIControlEventTouchUpOutside];
    /* Held, it gives what an Android phone's other keys and the task switcher would: Menu, and ending the app. */
    [_back addGestureRecognizer:[[UILongPressGestureRecognizer alloc] initWithTarget:self action:@selector(backHeld:)]];
    [root addSubview:_back];
    /* The keyboard's keys for a Java app's text fields: a view of no size that becomes the first responder when asked. */
    _keys = [[MGKeyboard alloc] initWithFrame:CGRectZero];
    [root addSubview:_keys];
    self.view = root;
}

- (BOOL)prefersStatusBarHidden { return YES; }

/* The lock screen's and a headset's buttons come to the first responder's chain: this controller is in it, the keyboard's view too. */
- (BOOL)canBecomeFirstResponder { return YES; }
- (void)remoteControlReceivedWithEvent:(UIEvent *)event { MGMediaKey(event); }

- (NSString *)orientation { return [_report[@"orientation"] isKindOfClass:[NSString class]] ? _report[@"orientation"] : @"unspecified"; }

/* (Until the app says, what its manifest says: megler_display_host's orientation from then on.) */
- (UIInterfaceOrientationMask)supportedInterfaceOrientations
{
    if (!_started && [[self orientation] isEqualToString:@"landscape"]) return UIInterfaceOrientationMaskLandscape;
    if (!_started && [[self orientation] isEqualToString:@"portrait"]) return UIInterfaceOrientationMaskPortrait;
    return mask_of(g_requested);
}

- (UIInterfaceOrientation)preferredInterfaceOrientationForPresentation
{
    if ([[self orientation] isEqualToString:@"landscape"]) return UIInterfaceOrientationLandscapeRight;
    return UIInterfaceOrientationPortrait;
}

- (BOOL)shouldAutorotate { return YES; }

/*
 * Turned (by the user, or for the app's wish): the app's surface of the new shape, as Android's configuration change -- its
 * windows laid out again, its activities told or made again, a game's window made again at the new size (megler.h,
 * megler_set_surface).
 */
- (void)didRotateFromInterfaceOrientation:(UIInterfaceOrientation)from
{
    [super didRotateFromInterfaceOrientation:from];
    if (!_started || !(MGCALL0(megler_running) & 1)) return;
    [self surfaceAgain];
}

- (void)surfaceAgain
{
    NSString *package = [_report[@"package"] isKindOfClass:[NSString class]] ? _report[@"package"] : nil;
    CGFloat scale = [UIScreen mainScreen].scale, fit = 1;
    CGSize size = _gl.bounds.size;
    int cap = MGRenderCap(package), longer, w, h, dpi, rotation = rotation_of(self.interfaceOrientation);
    g_layer_w = (int)lround(size.width * scale);
    g_layer_h = (int)lround(size.height * scale);
    longer = MAX(g_layer_w, g_layer_h);
    if (cap > 0 && longer > cap) fit = (CGFloat)cap / longer;
    MGSetSurfaceScale(scale * fit);
    w = (int)lround(g_layer_w * fit);
    h = (int)lround(g_layer_h * fit);
    dpi = (int)lround(160 * scale * fit);
    MGCanvasLayer((CAEAGLLayer *)g_views);
    MGLog(@"screen: turned to Android's rotation %d: the app's surface %dx%d at %d dpi", rotation, w, h, dpi);
    MGCALL4(megler_set_surface, w, h, dpi, rotation);
}

- (void)viewDidAppear:(BOOL)animated
{
    [super viewDidAppear:animated];
    [[UIApplication sharedApplication] setStatusBarHidden:YES withAnimation:UIStatusBarAnimationNone];
    [self becomeFirstResponder];
    if (!_started) {
        _started = YES;
        /* Once the turn to the app's orientation is done, so that the view's size is the one it keeps. */
        dispatch_async(dispatch_get_main_queue(), ^{ [self start]; });
    }
}

- (void)startNow
{
    if (_started) return;
    _started = YES;
    [self start];
}

- (void)start
{
    NSString *background;
    static megler_run_config run;
    static char apk[1024], root_dir[1024], splits[1024], apps[1024], gms[1024], gsf[1024];
    NSString *splits_dir = MGSplitsFolder(_apk);
    BOOL java = [_report[@"engine"] isEqual:@"java"];
    NSString *package = [_report[@"package"] isKindOfClass:[NSString class]] ? _report[@"package"] : nil;
    CGFloat scale = [UIScreen mainScreen].scale, fit = 1;
    CGSize size = _gl.bounds.size;
    int cap = MGRenderCap(package), longer;
    g_layer = (CAEAGLLayer *)_gl.layer;
    g_layer_w = (int)lround(size.width * scale);
    g_layer_h = (int)lround(size.height * scale);
    /* Settings' renderCap: a surface whose longer side is at most that, stretched over the screen (shape_layer), and the
       density with it, so that the app lays out the same in dp. */
    longer = MAX(g_layer_w, g_layer_h);
    if (cap > 0 && longer > cap) fit = (CGFloat)cap / longer;
    MGSetSurfaceScale(scale * fit);
    strlcpy(apk, [_apk fileSystemRepresentation], sizeof(apk));
    memset(&run, 0, sizeof(run));
    run.apk_path = apk;
    if (splits_dir) {
        strlcpy(splits, [splits_dir fileSystemRepresentation], sizeof(splits));
        run.splits_dir = splits;
    }
    run.width = (int)lround(g_layer_w * fit);
    run.height = (int)lround(g_layer_h * fit);
    /* Android's density for the screen: 160 for one point a pixel (an iPad 2's 132 ppi is near enough), twice for a Retina screen. */
    run.density_dpi = (int)lround(160 * scale * fit);
    /* What Settings say for this app: its language and region, its look. */
    MGCALL1(megler_set_locale, [MGLocaleTag(package) UTF8String]);
    MGCALL2(megler_set_theme, MGThemeAccent(package), MGThemeNight(package));
    run.window.attach_device = w_attach;
    run.window.acquire_target = w_acquire;
    run.window.present = w_present;
    run.window.release_target = w_release;
    run.audio = MGAudioHost();
    run.microphone = MGMicrophoneHost();
    run.display = display_host();
    if ([[self orientation] isEqualToString:@"landscape"]) g_requested = MEGLER_ORIENTATION_SENSOR_LANDSCAPE;
    else if ([[self orientation] isEqualToString:@"portrait"]) g_requested = MEGLER_ORIENTATION_PORTRAIT;
    awake_apply();
    /* Films and sounds in files (AMediaExtractor, MediaPlayer), for any app; a Java app's cameras (MGMedia.m, MGCamera.m). */
    run.media = MGMediaHost();
    run.storage = MGStorageHost();
    run.on_exit = on_exit_app;
    if (java) {
        strlcpy(root_dir, [android_root() fileSystemRepresentation], sizeof(root_dir));
        run.android_root = root_dir;
        run.gfx = MGCanvasHost(MGGfxHost([android_root() stringByAppendingPathComponent:@"fonts"]), views_shown);
        MGCanvasLayer((CAEAGLLayer *)g_views);
        run.window.present_pixels = w_present_pixels;
        g_picture = _pic.layer;
        _pic.hidden = NO;
        /* (The compositor of pictures kept on the graphics processor made now, its first draw done while there are addresses.) */
        if (g_under && !MGBackgroundHeadless()) dispatch_async(dispatch_get_main_queue(), ^{ MGEGLWarmCompositor(g_under); });
        /* What a Java app asks of the phone beyond its window (MGKeyboard.m, MGSystem.m). */
        run.keyboard = [_keys host];
        run.bars = MGBarsHost();
        run.system = MGSystemHost(package);
        /* The library's other apps, for a launcher. Google Play services and the services framework for an app that uses
           Google's services (not for themselves): Google's own where the library has it and the app is not set to microG,
           else microG -- the library's, or Megler's own (MGGoogle.h). */
        if (MGPhoneAppsFolder()) {
            strlcpy(apps, [MGPhoneAppsFolder() fileSystemRepresentation], sizeof(apps));
            run.apps_dir = apps;
        }
        {
            BOOL microg = NO;
            NSString *services = MGServicesApk(package, &microg), *framework = MGGsfApk(package);
            if (services) {
                strlcpy(gms, [services fileSystemRepresentation], sizeof(gms));
                run.gms_apk_path = gms;
            }
            if (framework) {
                strlcpy(gsf, [framework fileSystemRepresentation], sizeof(gsf));
                run.gsf_apk_path = gsf;
            }
            if (![package isEqualToString:@"com.google.android.gms"])
                MGLog(@"run: Google Play services: %@%@", !services ? @"none" : microg ? @"microG's, " : @"Google's own, ", services.lastPathComponent ?: @"");
        }
        run.media_session = MGMediaSessionHost();
        run.location = MGLocationHost(package);
        run.camera = MGCameraHost();
        run.codec = MGCodecHost();
        run.sensors = MGSensorHost();
        MGSystemAttach(self);
    }
    MGBatteryWatch();
    MGLog(@"run: %@%@, a surface of %dx%d at %d dpi", [_apk lastPathComponent], splits_dir ? @" and its splits" : @"", run.width, run.height,
          run.density_dpi);
    g_started = CFAbsoluteTimeGetCurrent();
    g_started_apk = [_apk substringFromIndex:MIN(_apk.length, MGApkFolder().length + 1)];
    g_launcher = [_report[@"activity"] isKindOfClass:[NSString class]] ? _report[@"activity"] : nil;
    /* Launched out of sight for another app's request (MGBackground.h): the request the app's first, before it runs, so that
       it starts no activity -- as Android starts a process for a service another app binds. */
    background = MGBackgroundFirstRequest();
    if (background) MGCALL1(megler_start_activity, [[@MEGLER_BACKGROUND_PREFIX stringByAppendingString:background] UTF8String]);
    else if (java && MGAotWanted(package)) MGAotBegin(package, [_report[@"label"] isKindOfClass:[NSString class]] ? _report[@"label"] : nil, self.view);
    if (!(MGCALL1(megler_run, &run) & 1)) {
        const char *why = (const char *)(uintptr_t)MGCALL0(megler_last_error);
        if (background) MGBackgroundFailed(background, why && why[0] ? [NSString stringWithUTF8String:why] : @"it could not be started");
        on_exit_app(NULL, -1, why && why[0] ? why : "it could not be started");
        return;
    }
    if (MGAotRunning()) return;     /* (nothing of the app runs here) */
    if (MGSeparateApk()) MGBackgroundStarted(background);
    if (background) {
        /* (No window anyone sees, no focus, no script: only the requests.) */
        MGLog(@"run: with no window, for %@", background);
        return;
    }
    _gl.userInteractionEnabled = YES;
    schedule_script();
    {
        /* Another app asked for one of this one's activities (MGSystem.m, launch_app): started once the first is up. */
        NSString *flag = [MGDataFolder() stringByAppendingPathComponent:@"flags/autorun-activity"];
        NSString *activity = g_pending_activity;
        if (!MGSeparateApk()) {
            activity = [NSString stringWithContentsOfFile:flag encoding:NSUTF8StringEncoding error:NULL];
            [[NSFileManager defaultManager] removeItemAtPath:flag error:NULL];
        }
        g_pending_activity = nil;
        if (activity.length) {
            MGLog(@"run: the activity %@ asked for", activity);
            MGCALL1(megler_start_activity, [activity UTF8String]);
        }
    }
    if (java) [NSTimer scheduledTimerWithTimeInterval:0.5 target:self selector:@selector(shotTick) userInfo:nil repeats:YES];
    /* The window has the focus from now on: a NativeActivity app waits for it before it animates (APP_CMD_GAINED_FOCUS). */
    MGCALL1(megler_set_focused, 1);
}

- (void)shotTick { shoot_picture(); }

/* While the keyboard is up, Back is the keyboard's, as on Android: it goes away and the app is told so, not given the key. */
- (void)backDown
{
    _back_was_keyboard = _keys.up;
    if (_back_was_keyboard) {
        [_keys close];
        return;
    }
    MGCALL2(megler_key, 4, 1);
}

- (void)backUp
{
    if (_back_was_keyboard) return;
    MGCALL2(megler_key, 4, 0);
}

- (void)backHeld:(UILongPressGestureRecognizer *)g
{
    UIActionSheet *sheet;
    if (g.state != UIGestureRecognizerStateBegan) return;
    sheet = [[UIActionSheet alloc] initWithTitle:nil delegate:self cancelButtonTitle:@"Cancel" destructiveButtonTitle:@"Close the app"
                               otherButtonTitles:@"Menu", @"Back", nil];
    [sheet showFromRect:_back.frame inView:self.view animated:YES];
}

- (void)actionSheet:(UIActionSheet *)sheet clickedButtonAtIndex:(NSInteger)index
{
    NSString *title = index >= 0 ? [sheet buttonTitleAtIndex:index] : nil;
    if ([title isEqualToString:@"Close the app"]) {
        MGCALL0(megler_stop);
    } else if ([title isEqualToString:@"Menu"]) {
        MGCALL2(megler_key, 82, 1);
        MGCALL2(megler_key, 82, 0);
    } else if ([title isEqualToString:@"Back"]) {
        MGCALL2(megler_key, 4, 1);
        MGCALL2(megler_key, 4, 0);
    }
}

/* A pointer id for each finger, the lowest free one, as Android numbers them. */
- (int)idFor:(UITouch *)t make:(BOOL)make
{
    NSUInteger i;
    NSValue *key = [NSValue valueWithNonretainedObject:t];
    for (i = 0; i < _touches.count; i++)
        if ([_touches[i] isEqual:key]) return (int)i;
    if (!make) return -1;
    for (i = 0; i < _touches.count; i++)
        if (_touches[i] == [NSNull null]) {
            _touches[i] = key;
            return (int)i;
        }
    [_touches addObject:key];
    return (int)_touches.count - 1;
}

- (void)send:(NSSet *)touches phase:(int)phase
{
    CGFloat scale = MGSurfaceScale();
    for (UITouch *t in touches) {
        int pid = [self idFor:t make:phase == 0];
        CGPoint p = [t locationInView:_gl];
        if (pid < 0) continue;
        MGCALL4(megler_touch, phase, pid, MGFloatBits((float)(p.x * scale)), MGFloatBits((float)(p.y * scale)));
        if (phase >= 2) _touches[(NSUInteger)pid] = [NSNull null];
    }
}

- (void)touchesBegan:(NSSet *)touches withEvent:(UIEvent *)event { [self send:touches phase:0]; }
- (void)touchesMoved:(NSSet *)touches withEvent:(UIEvent *)event { [self send:touches phase:1]; }
- (void)touchesEnded:(NSSet *)touches withEvent:(UIEvent *)event { [self send:touches phase:2]; }
- (void)touchesCancelled:(NSSet *)touches withEvent:(UIEvent *)event { [self send:touches phase:3]; }

@end
