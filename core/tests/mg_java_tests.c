/*
 * The Java driver, seen from outside:
 *
 *   mg_tests --java <hello | demos> <apk> <data dir> <android root> [picture dir | -] [verbose]
 *
 * The APKs are the test apps of core/tests/app (tools/build-test-app.sh):
 * ordinary Android apps with no native code. Each is started through
 * megler_run as the shell would start it, with a stand-in for the shell's
 * drawing (mg_gfx_standin.c) and a window host that keeps each picture it is
 * handed.
 *
 * `hello` is an Application, one Activity, and a layout from its resources
 * with a TextView, a Button, a view that draws for itself and a picture.
 * Checked: what the app says in the log, in the order Android would have it
 * say it; pixels of the pictures where the layout puts known colours; that a
 * touch on the button runs its listener and the next picture shows the
 * change; pause and resume; that Back takes the activity down in order and
 * ends the app. And measured: what a picture and a touch cost in objects and
 * instructions, since nothing is collected yet.
 *
 * `demos` is the less tame one: a ListView with an adapter, an AlertDialog,
 * SharedPreferences, delayed messages, an AsyncTask, a second Activity
 * started for a result, a Toast. The test touches the first row; the app goes
 * down its list by itself and says in the log how each went.
 *
 * `natives` is the one with native code: a library of its own, built by the
 * NDK, which a second library of the APK's is needed by. The app goes through
 * JNI and the NDK step by step (core/tests/app/natives) and says how each
 * went; the test reads that, and looks at the bitmap the library painted
 * where the app drew it. Then a second library of it draws on two
 * SurfaceViews and a TextureView through ANativeWindow_fromSurface, with EGL
 * from a thread of its own and in software, and the test looks at the window
 * and taps through the surfaces' changes. Only where guest code can run.
 *
 * `gl` is OpenGL ES from Java: a GLSurfaceView's renderer on the layer's GL thread, EGL14 on a pbuffer, EGL10 and GL10 on a
 * SurfaceView from a thread of the app's, and the window composed of the views and the frames under them. OpenGL ES is the
 * stand-in that draws (mg_gl_standin.c), for every app here.
 *
 * `camera` is the old android.hardware.Camera as a code scanner uses it, on a stand-in for the shell's cameras
 * (mg_camera_standin.c): the cameras, their parameters, a preview on a SurfaceView with frames in the app's buffers, focus,
 * the torch, preview callbacks, the front camera on a TextureView, and the pictures the previews put in the window. Run a
 * second time with every camera refused, as Windows refuses one the user said no to.
 *
 * `splits` is an app in several APKs (core/tests/app/splits): what it is given is a bundle of them, an .apks or an .xapk,
 * which is unpacked as the shell unpacks one (megler_bundle_unpack, for this screen's density and English and Russian) and
 * started from the base and the folder of splits that come out. The app's native library, its pictures for each density,
 * its strings for each language, more code and an asset pack are all in its splits; it says in the log whether each was
 * found, and what Android would tell it of its splits. Checked besides: the picture only a split has, in the window; and
 * the .xapk's expansion file, which the app finds in its own Android/obb.
 *
 * `isolated` is an app with isolated splits (core/tests/app/isolated, android:isolatedSplits), built as Chrome 158 is: an
 * Application in its base and its activity in the feature split "browser", and a split "more" that uses that one. Given as a
 * bundle and unpacked as `splits` is. Its activity says whether its class loader, its context and the split contexts are as
 * Android gives them: each feature split its own loader under the base's (or the split it uses), the base's without them.
 *
 * `playclient` and `playstore` are Play Feature Delivery (docs/PLAY-FEATURE-DELIVERY.md): an app that asks the Play Store
 * for a feature module as Play Core does, and a stand-in for the Play Store whose split install service answers as the
 * Play Store's. They are two processes on a phone, with a folder in common; here they are run in turn over one data folder
 * (run_playclient): the client told promptly that there is no Play Store, or that it did not take the request up; the
 * Play Store's run taking the request up as the client's call, and its installer session adding the split to the client's
 * APKs; the client that lost the split again (an update without it) asking anew, not told INSTALLED from what the Play Store
 * said before; the client started with the module, and answered from what the Play Store said; and a module handed over
 * as a file, which the client copies and loads as SplitCompat does.
 *
 * `screen` has its surface resized and turned from the host's side, as the shell does for a PC's window and a phone turned
 * (megler_set_surface): an activity that takes no configuration change is made again with its saved state, its views' and
 * what it retained, unless a size changed across none of the sizes its resources are made for; one that takes them all hears
 * onConfigurationChanged; one that is stopped meets the change as it comes back; the application, its callbacks and a display
 * listener hear it; the configuration, the metrics, the display's rotation and the resources chosen follow, and the pictures
 * come at the new size with the views laid out for it. And what the app asks of the screen's way up -- its manifest's
 * android:screenOrientation, setRequestedOrientation -- reaches a stand-in for the shell (megler_display_host).
 *
 * `scroll` is a screen made as WhatsApp's first one is: a ScrollView over a column taller than it, whose cards -- clipped to
 * their outlines, one given a new background once the screen is laid out -- lie below its edge until the app scrolls to them;
 * their pixels are looked at then. Run again with the flag no-node-damage (the script's "no-node-damage").
 *
 * `crossapp` and `plugin` are two apps that work together, as Total Commander and its plug-ins do, in two runs with one
 * data folder. The first has the second listed among the phone's apps (MG_JAVA_OTHER_APKS=<the plugin's APK>; any app can
 * be given others so, `app` too): it finds it installed, finds its service by the service's action, binds it and calls it
 * -- the second app's code runs inside the first for that (megler.HostedApps) -- resolves an intent to an activity of it and
 * asks the shell for that activity, with the whole Intent written where the other app reads it. The second is then started
 * as the shell starts an app another one asked for (MG_JAVA_START_ACTIVITY=@<the first's data folder>/launch-request.txt):
 * with that activity and no other, and the Intent whole.
 *
 * `procs` has activities, services and receivers in two processes, as the Google app has: run from its launcher (the
 * script's `launcher`), and started for another app's request for its activity in the other process (`alias`, its intent
 * reaching an alias of it), which the app then runs as (run_procs).
 *
 * `isoproc` binds an isolated service as two instances, each a process of its own with its own copy of the app's native
 * library, as Chrome's renderers are (run_isoproc).
 *
 * `forks` has native code that makes copies of the app's process while its Java side runs (run_forks).
 *
 * `phoenix` restarts its own process as ProcessPhoenix does (Viber): run three times over one data folder (the script's
 * `first`, `second`, `third`), each run a process of its own, as the shell starts the app again for the activities its
 * process ended with (run_phoenix).
 *
 * `first` is hello started as the player starts an app on a PC's window or on an Xbox's television (`pc`, `xbox`): the
 * player's busy overlay must go at the app's first picture, whichever way it came and at whatever size, the surface changed
 * and the bars' insets told as the app starts (an Xbox's), and the pictures after the change come at the new size.
 *
 * `app` is any APK at all, or a bundle of split APKs, unpacked first as for `splits`: started, left to itself until it is
 * still, its picture written, then whatever the script on the command line says -- a
 * touch, a wait, Back, each followed by another picture -- and a summary of
 * how it stands. Nothing is checked but that it started: it is for looking
 * at what a real app does here (docs/JAVA.md, "Real apps").
 *
 * A process runs one app, so each is a run of its own. Each picture is also
 * written out as a BMP when a folder is named, to be looked at.
 */
#include <stdio.h>
#include <stdlib.h>
#include <time.h>

#include "../include/megler.h"
#include "../src/apk/mg_apk.h"
#include "../src/appx/mg_appx.h"
#include "../src/artvm/mg_artvm.h"
#include "../src/bionic/mg_bionic.h"
#include "../src/drivers/mg_driver.h"
#include "../src/drivers/mg_java.h"
#include "../src/drivers/mg_java_gfx.h"
#include "../src/drivers/mg_java_gl.h"
#include "../src/dvm/mg_dvm.h"
#include "../src/mg_base.h"
#include "../src/mg_core.h"
#include "../src/host/mg_host.h"
#include "../src/ndk/mg_audio.h"
#include "../src/ndk/mg_egl.h"
#include "../src/run/mg_run.h"
#include "../src/zip/mg_zip.h"
#include "zlib.h"
#include "mg_camera_standin.h"
#include "mg_location_standin.h"
#include "mg_wifi_standin.h"
#include "mg_sensor_standin.h"
#include "mg_speech_standin.h"
#include "mg_bluetooth_standin.h"
#include "mg_nfc_standin.h"
#include "mg_codec_standin.h"
#include "mg_gfx_standin.h"
#include "mg_gfx_record.h"
#include "mg_gfx_tests.h"
#include "mg_gl_standin.h"
#include "mg_tests.h"

const char *megler_data_dir(void);

static int g_checks, g_failed;
static bool running(void);

static void say(const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
    printf("\n");
    fflush(stdout);
}

#define CHECK(cond)                                                    \
    do {                                                               \
        g_checks++;                                                    \
        if (!(cond)) {                                                 \
            g_failed++;                                                \
            say("  FAIL %s:%d: %s", __FILE__, __LINE__, #cond);        \
        }                                                              \
    } while (0)

/* ---------------------------------------------------------------- the log */

#define MAX_LINES 40000        /* (the data app's second run says more than 8000 where the machine is slow: its stacks every two seconds, and what came after was not found) */
static mg_lock g_log_lock = MG_LOCK_INIT;
static char *g_lines[MAX_LINES];
static volatile i32 g_nlines;
static int g_verbose;

/* A line is there before it is counted: the tests read the lines up to the count without the lock, and one of them met a line that was counted and not there yet. */
static void keep_line(const char *line)
{
    if (g_nlines >= MAX_LINES) return;
    g_lines[g_nlines] = mg_strdup(line);
    mg_atomic_add(&g_nlines, 1);
}

/* Every line of the layer's log, kept; the app's own (android.util.Log) are among them as "I/Tag: text". */
MEGLER_CB void mg_java_tests_log(int level, const char *line, void *user)
{
    (void)user;
    mg_lock_acquire(&g_log_lock);
    keep_line(line);
    if (g_nlines == MAX_LINES - 1) keep_line("the test keeps no more lines than these: what comes now is not found");
    mg_lock_release(&g_log_lock);
    if (g_verbose || level >= MEGLER_LOG_WARN) {
        printf("%s%s\n", level >= MEGLER_LOG_ERROR ? "E " : level == MEGLER_LOG_WARN ? "W " : "  ", line);
        fflush(stdout);
    }
}

/* The first line at or after `from` that contains the text; -1 when there is none. */
static int find_line(const char *text, int from)
{
    int i, found = -1;
    mg_lock_acquire(&g_log_lock);
    for (i = from < 0 ? 0 : from; i < g_nlines && found < 0; i++)
        if (strstr(g_lines[i], text)) found = i;
    mg_lock_release(&g_log_lock);
    return found;
}

/* How many lines of the log contain the text. */
static int count_lines(const char *text)
{
    int i, n = 0;
    mg_lock_acquire(&g_log_lock);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], text)) n++;
    mg_lock_release(&g_log_lock);
    return n;
}

static const char *line_at(int i) { return i >= 0 && i < g_nlines ? g_lines[i] : ""; }
const char *megler_data_dir(void);

/* Waits for a line of the log, up to `seconds`, while the app runs; its number, or -1. That a step is "ok" is not waited for once the app has said it FAILED. */
static int wait_line(const char *text, int from, int seconds)
{
    char failed[200] = "";
    size_t n = strlen(text);
    int tries, at = -1;
    if (n > 3 && n + 8 < sizeof(failed) && !strcmp(text + n - 3, " ok")) {
        memcpy(failed, text, n - 2);
        strcpy(failed + n - 2, "FAILED");
    }
    for (tries = 0; tries < seconds * 100 && (at = find_line(text, from)) < 0 && running(); tries++) {
        if (failed[0] && tries % 20 == 19 && find_line(failed, from) >= 0) break;
        mg_sleep_ns(10000000ull);
    }
    return at >= 0 ? at : find_line(text, from);
}

/* A line the app must have said after line `*at`; `*at` moves to it, so that a row of these checks the order too. */
static void expect_line(const char *text, int *at, int seconds)
{
    int found = wait_line(text, *at + 1, seconds);
    g_checks++;
    if (found < 0) {
        g_failed++;
        say("  FAIL: the log has no \"%s\" after line %d", text, *at);
    } else {
        *at = found;
    }
}

/*
 * The app's line `text`, said as its activity resumed, looked for after line `from` (where the pause was said) as
 * expect_line looks; *said is where it was. The gl app says "onResume" after glView.onResume() has let its GL thread go,
 * as an app does, so what that thread says next may come before it in the log: the thread's own lines are looked for from
 * the pause on, not from the resume. resumed_end then takes `*at` past both.
 */
static void expect_resumed(const char *text, int from, int *said)
{
    *said = from;
    expect_line(text, said, 30);
}
static void resumed_end(int *at, int said)
{
    if (said > *at) *at = said;
}

/* "…name=x,y,WxH…" of a line: the four numbers. */
static bool rect_in(const char *line, const char *name, int r[4])
{
    char key[40];
    const char *p;
    snprintf(key, sizeof(key), "%s=", name);
    p = strstr(line, key);
    return p && sscanf(p + strlen(key), "%d,%d,%dx%d", &r[0], &r[1], &r[2], &r[3]) == 4;
}

static void say_app_lines(const char *tag)
{
    int i;
    say("  what the app said:");
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], tag)) say("    %s", g_lines[i]);
}

/* ------------------------------------------------------------ the window */

static struct {
    mg_lock lock;
    u8 *pixels;                        /* the last picture, copied: the memory handed over is the app's and is drawn into again */
    int width, height, stride;
    volatile i32 pictures;
    const char *dir;
    /* Pictures that came as a part (present_pixels_part), and pixels outside the part they said had changed that had changed. */
    i32 parts;
    long stale;
    /* Pictures shown from a canvas, unflushed (megler_gfx_host.present), as a shell that draws elsewhere than in memory shows them. */
    volatile i32 from_canvas;
    /*
     * The first picture, as the shell's window keeps it (app/Megler/player/WindowHost.h, firstPicture): when it came, its size,
     * and its way -- from the canvas on the graphics processor (present_canvas, below) or through the memory.
     */
    u64 first_ns;
    int first_width, first_height;
    bool first_from_canvas;
} W = { MG_LOCK_INIT, NULL, 0, 0, 0, 0, NULL, 0, 0, 0, 0, 0, 0, false };

/* A picture is being shown from the canvas (present_canvas, one call at a time with the others): the first's way. */
static volatile i32 g_canvas_showing;

/* A picture came: counted as the shell's window counts them, as it comes (WindowHost::pictures); the first kept. */
static void picture_came(int width, int height)
{
    if (W.pictures) return;
    W.first_ns = mg_time_monotonic_ns();
    W.first_width = width;
    W.first_height = height;
    W.first_from_canvas = g_canvas_showing != 0;
}

static MEGLER_CB void present_pixels(void *user, const void *pixels, int width, int height, int stride)
{
    (void)user;
    picture_came(width, height);
    mg_lock_acquire(&W.lock);
    if (W.width != width || W.height != height || W.stride != stride) {
        free(W.pixels);
        W.pixels = (u8 *)mg_alloc((size_t)stride * (size_t)height);
        W.width = width;
        W.height = height;
        W.stride = stride;
    }
    memcpy(W.pixels, pixels, (size_t)stride * (size_t)height);
    mg_lock_release(&W.lock);
    mg_atomic_add(&W.pictures, 1);
}

/* Pixels that differ between two runs of `n` pixels. */
static long pixels_differing(const u8 *a, const u8 *b, int n)
{
    long d = 0;
    int i;
    if (n <= 0 || !memcmp(a, b, (size_t)n * 4)) return 0;
    for (i = 0; i < n; i++) d += memcmp(a + 4 * i, b + 4 * i, 4) != 0;
    return d;
}

/*
 * A picture of which the layer says only a rectangle changed: that rectangle is copied, as a shell that keeps its last picture
 * would, and the rest is compared with what was kept. A pixel that changed outside the rectangle would be stale on such a
 * shell: the window's dirty region missed it.
 */
static MEGLER_CB void present_pixels_part(void *user, const void *pixels, int width, int height, int stride, int x, int y, int part_width, int part_height)
{
    const u8 *src = (const u8 *)pixels;
    int row;
    if (!W.pixels || W.width != width || W.height != height || W.stride != stride || x < 0 || y < 0 || x + part_width > width || y + part_height > height) {
        present_pixels(user, pixels, width, height, stride);
        return;
    }
    picture_came(width, height);
    mg_lock_acquire(&W.lock);
    for (row = 0; row < height; row++) {
        const u8 *s = src + (size_t)row * (size_t)stride;
        u8 *d = W.pixels + (size_t)row * (size_t)stride;
        if (row < y || row >= y + part_height) {
            W.stale += pixels_differing(s, d, width);
            continue;
        }
        W.stale += pixels_differing(s, d, x) + pixels_differing(s + 4 * (x + part_width), d + 4 * (x + part_width), width - x - part_width);
        memcpy(d + 4 * x, s + 4 * x, (size_t)part_width * 4);
    }
    W.parts++;
    mg_lock_release(&W.lock);
    mg_atomic_add(&W.pictures, 1);
}

/*
 * megler_gfx_host.present, as a shell that draws on a graphics processor has it: the window's picture shown from the canvas that
 * drew it, which the layer has not flushed. The stand-in's canvas draws straight into the memory, which is its picture, so that
 * is shown, the same way as a picture handed over by present_pixels(_part): the same checks hold for both.
 */
/*
 * megler_gfx_host.gl_frame and gl_place, as a shell that composes the window on its graphics processor has them: each layer's
 * place and last frame kept, the views' picture as `present` last showed it kept, and the window composed of the two -- the
 * frames of the layers under the views at their places, scaled to them, opaque (those with MEGLER_GL_OVERLAY after the
 * others), the views' premultiplied colours over them; then the frames of the layers over the views (MEGLER_GL_ABOVE),
 * opaque or, with MEGLER_GL_TRANSLUCENT, their premultiplied colours over what is there -- whenever either changes, then
 * shown as a picture handed to present_pixels is. The frames come out of the GL stand-in's surfaces by their "shared
 * handles" (mg_gl_standin_shared). With the script's "readback" gl_frame says no, and the core composes the window itself.
 * With "windows" there is no gl_frame: each surface is made on a window of the shell's (gl_window), as BlackBerry 10's has it,
 * and what is in it at a swap (gl_window_shown) is the layer's frame.
 */
#define GL_LAYERS 8
static struct {
    mg_lock lock;
    bool refuse, windows, used;
    struct {
        i32 x, y, w, h;
        int flags;                     /* gl_place's MEGLER_GL_* */
        u8 *frame;                     /* R, G, B, A, rows bottom first */
        int fw, fh;
    } layers[GL_LAYERS];
    u8 *views, *out;                   /* B, G, R, A premultiplied, rows top first */
    int vw, vh;
    volatile i32 frames, places, composed;
    volatile i32 made, gone, wrong;    /* windows given, given up, and calls about one that is not there */
    void *window[32];
    volatile i32 unlocked;             /* frames refused because the core held the surface's keyed mutex */
    /* The next frames handed over while another thread makes a call of OpenGL ES (turn_probe): asked for, made, gone on. */
    volatile i32 probe_turns, probes, probes_free;
} GL = { MG_LOCK_INIT };

/*
 * The data run's: 4 MB counted toward the collector in pieces of a picture's size, on a thread that has never run Android code. Then, as an app's sound callback does on
 * Megler's mixer's thread, the Java machine asked for this thread's JNIEnv by the app's own way into it: there is none, which is what it says.
 */
static MG_HOSTCB void count_native_memory(void *arg)
{
    void *const vm = mg_artvm_vm(), *env = arg;
    int i;
    for (i = 0; i < 8; i++) mg_dvm_gc_native((i64)512 << 10);
    if (vm) {
        i32 (*const get)(void *, void **, i32) = MG_GFN(i32 (*)(void *, void **, i32), (*(void ***)vm)[6 /* GetEnv */]);
        const i32 said = get(vm, &env, 0x00010006);
        if (said != -2 /* JNI_EDETACHED */ || env) {
            say("  a thread of the host's asked for its JNIEnv: %d", (int)said);
            return;
        }
    }
    *(bool *)arg = true;
}

/*
 * Whether a call of OpenGL ES's on another thread goes on while a frame is being handed over: it does where the swapping
 * thread holds no turn of the display for it (mg_egl_turn_pause). A thread of the test's own makes the call; the swap's
 * thread waits two seconds at the most for it, so that a turn held makes the probe late, never stuck.
 */
static mg_lock g_probe_lock = MG_LOCK_INIT;
static volatile i32 g_probe_go, g_probe_done;

static MG_HOSTCB void probe_main(void *arg)
{
    typedef u32 (*fn_error)(void);
    fn_error error = (fn_error)mg_egl_host("glGetError");
    i32 seen = 0;
    (void)arg;
    for (;;) {
        while (g_probe_go == seen) mg_sleep_ns(1000000ull);
        seen = g_probe_go;
        if (seen < 0) return;
        if (error) error();
        mg_atomic_xchg(&g_probe_done, seen);
    }
}

static bool turn_probe(void)
{
    static mg_thread *prober;
    i32 go;
    int waited;
    mg_lock_acquire(&g_probe_lock);
    if (!prober) prober = mg_thread_start(probe_main, NULL, 256 * 1024, "turn-probe");
    go = mg_atomic_add(&g_probe_go, 1);
    for (waited = 0; waited < 2000 && g_probe_done != go; waited++) mg_sleep_ns(1000000ull);
    mg_lock_release(&g_probe_lock);
    return g_probe_done == go;
}

/* With GL.lock held: the window composed and shown. */
static void gl_compose(void)
{
    int i, r, col, pass;
    size_t stride = (size_t)GL.vw * 4;
    if (!GL.views) return;
    memcpy(GL.out, GL.views, stride * (size_t)GL.vh);
    for (pass = 0; pass < 3; pass++)
        for (i = 0; i < GL_LAYERS; i++) {
            int flags = GL.layers[i].flags, which = (flags & MEGLER_GL_ABOVE) ? 2 : (flags & MEGLER_GL_OVERLAY) ? 1 : 0;
            i32 x0, y0, x1, y1;
            if (which != pass || !GL.layers[i].frame || GL.layers[i].w <= 0 || GL.layers[i].h <= 0) continue;
            x0 = GL.layers[i].x < 0 ? 0 : GL.layers[i].x;
            y0 = GL.layers[i].y < 0 ? 0 : GL.layers[i].y;
            x1 = GL.layers[i].x + GL.layers[i].w > GL.vw ? GL.vw : GL.layers[i].x + GL.layers[i].w;
            y1 = GL.layers[i].y + GL.layers[i].h > GL.vh ? GL.vh : GL.layers[i].y + GL.layers[i].h;
            for (r = y0; r < y1; r++) {
                i32 lr = r - GL.layers[i].y, fr = GL.layers[i].fh - 1 - (i32)((i64)lr * GL.layers[i].fh / GL.layers[i].h);
                for (col = x0; col < x1; col++) {
                    i32 fc = (i32)((i64)(col - GL.layers[i].x) * GL.layers[i].fw / GL.layers[i].w);
                    const u8 *g = GL.layers[i].frame + ((size_t)fr * (size_t)GL.layers[i].fw + (size_t)fc) * 4;
                    const u8 *v = GL.views + (size_t)r * stride + (size_t)col * 4;
                    u8 *o = GL.out + (size_t)r * stride + (size_t)col * 4;
                    if (pass == 2) {
                        /* Over the views: opaque, or its premultiplied colours over what is there. */
                        u32 a = (flags & MEGLER_GL_TRANSLUCENT) ? g[3] : 255u, left = 255u - a;
                        o[0] = (u8)(g[2] + (o[0] * left + 127) / 255 > 255 ? 255 : g[2] + (o[0] * left + 127) / 255);
                        o[1] = (u8)(g[1] + (o[1] * left + 127) / 255 > 255 ? 255 : g[1] + (o[1] * left + 127) / 255);
                        o[2] = (u8)(g[0] + (o[2] * left + 127) / 255 > 255 ? 255 : g[0] + (o[2] * left + 127) / 255);
                        o[3] = (u8)(a + (o[3] * left + 127) / 255 > 255 ? 255 : a + (o[3] * left + 127) / 255);
                    } else {
                        u32 left = 255u - v[3];
                        o[0] = (u8)(v[0] + (g[2] * left + 127) / 255);
                        o[1] = (u8)(v[1] + (g[1] * left + 127) / 255);
                        o[2] = (u8)(v[2] + (g[0] * left + 127) / 255);
                        o[3] = 255;
                    }
                }
            }
        }
    present_pixels(NULL, GL.out, GL.vw, GL.vh, GL.vw * 4);
    mg_atomic_add(&GL.composed, 1);
}

static bool g_angle_on;                /* MG_JAVA_ANGLE: AT.on, below */
static bool angle_gl_frame(int layer, void *share_handle, int width, int height);

static MEGLER_CB bool gl_frame(void *user, int layer, void *share_handle, int width, int height)
{
    const u8 *rgba;
    int w, h;
    (void)user;
    /* With ANGLE itself the handle is Direct3D's: its frames are taken as the shell takes them (angle_gl_frame). */
    if (g_angle_on && !GL.refuse && layer >= 0 && layer < GL_LAYERS) return angle_gl_frame(layer, share_handle, width, height);
    if (GL.refuse || layer < 0 || layer >= GL_LAYERS || !mg_gl_standin_shared(share_handle, &rgba, &w, &h) || w != width || h != height) return false;
    /* (While natives_stack asks: another thread's call of OpenGL ES meanwhile.) */
    if (GL.probe_turns > 0 && mg_atomic_add(&GL.probe_turns, -1) >= 0) {
        bool free_ = turn_probe();
        mg_atomic_add(&GL.probes, 1);
        if (free_) mg_atomic_add(&GL.probes_free, 1);
    }
    /* The surface's keyed mutex first, as the shell's AcquireSync: a frame whose mutex the core still holds is not taken. */
    if (!mg_gl_standin_keyed(share_handle, true)) {
        mg_atomic_add(&GL.unlocked, 1);
        return false;
    }
    mg_lock_acquire(&GL.lock);
    GL.used = true;
    if (GL.layers[layer].fw != w || GL.layers[layer].fh != h) {
        free(GL.layers[layer].frame);
        GL.layers[layer].frame = (u8 *)mg_alloc((size_t)w * (size_t)h * 4);
        GL.layers[layer].fw = w;
        GL.layers[layer].fh = h;
    }
    memcpy(GL.layers[layer].frame, rgba, (size_t)w * (size_t)h * 4);
    mg_gl_standin_keyed(share_handle, false);
    if (GL.layers[layer].w > 0) gl_compose();
    mg_lock_release(&GL.lock);
    mg_atomic_add(&GL.frames, 1);
    return true;
}

/* megler_gfx_host.gl_window, gl_window_shown and gl_window_gone ("windows"): a window is a number of bytes the stand-in's EGL knows the size of. */
static MEGLER_CB void *gl_window(void *user, int layer, int width, int height, int red, int alpha)
{
    void *w = NULL;
    int i;
    (void)user;
    if (layer < 0 || layer >= GL_LAYERS || width <= 0 || height <= 0 || red < 5 || alpha < 0) return NULL;
    mg_lock_acquire(&GL.lock);
    for (i = 0; i < 32 && GL.window[i]; i++) {}
    if (i < 32) GL.window[i] = w = mg_alloc(16);
    mg_lock_release(&GL.lock);
    if (!w) return NULL;
    mg_gl_standin_window_size(w, width, height);
    mg_atomic_add(&GL.made, 1);
    return w;
}
static int gl_window_at(const void *window)
{
    int i;
    for (i = 0; i < 32 && GL.window[i] != window; i++) {}
    return window ? i : 32;
}
static MEGLER_CB void gl_window_shown(void *user, int layer, void *window)
{
    const u8 *rgba;
    int w, h;
    (void)user;
    mg_lock_acquire(&GL.lock);
    if (layer < 0 || layer >= GL_LAYERS || gl_window_at(window) == 32 || !mg_gl_standin_window_pixels(window, &rgba, &w, &h)) {
        mg_atomic_add(&GL.wrong, 1);
    } else {
        GL.used = true;
        if (GL.layers[layer].fw != w || GL.layers[layer].fh != h) {
            free(GL.layers[layer].frame);
            GL.layers[layer].frame = (u8 *)mg_alloc((size_t)w * (size_t)h * 4);
            GL.layers[layer].fw = w;
            GL.layers[layer].fh = h;
        }
        memcpy(GL.layers[layer].frame, rgba, (size_t)w * (size_t)h * 4);
        if (GL.layers[layer].w > 0) gl_compose();
        mg_atomic_add(&GL.frames, 1);
    }
    mg_lock_release(&GL.lock);
}
static MEGLER_CB void gl_window_gone(void *user, void *window)
{
    int i;
    (void)user;
    mg_lock_acquire(&GL.lock);
    i = gl_window_at(window);
    if (i == 32) mg_atomic_add(&GL.wrong, 1);
    else {
        free(window);
        GL.window[i] = NULL;
        mg_atomic_add(&GL.gone, 1);
    }
    mg_lock_release(&GL.lock);
}

static MEGLER_CB void gl_place(void *user, int layer, int x, int y, int width, int height, int flags)
{
    (void)user;
    if (layer < 0 || layer >= GL_LAYERS) return;
    mg_lock_acquire(&GL.lock);
    GL.used = true;
    GL.layers[layer].x = x;
    GL.layers[layer].y = y;
    GL.layers[layer].w = width > 0 ? width : 0;
    GL.layers[layer].h = width > 0 ? height : 0;
    GL.layers[layer].flags = width > 0 ? flags : 0;
    if (width <= 0) {
        free(GL.layers[layer].frame);
        GL.layers[layer].frame = NULL;
        GL.layers[layer].fw = GL.layers[layer].fh = 0;
    }
    mg_lock_release(&GL.lock);
    mg_atomic_add(&GL.places, 1);
}

/*
 * MG_JAVA_ANGLE=<the folder of Megler's ANGLE for this PC> (build/angle/x64/dist), in the desktop builds of the tests, which
 * load Windows' DLLs: OpenGL ES is ANGLE itself instead of the stand-in, driven by the core's EGL as on a phone -- the
 * WebView's Chromium on Direct3D 11 of this PC's graphics processor, at feature level 9_3 where the data folder's flags have
 * egl-level-9_3 -- and the shell keeps pictures on the graphics processor as a phone's does (megler_gfx_host.texture_frame
 * and draw_texture), so that the WebView's draw functor is drawn, as on a phone. A picture is taken by its shared handle
 * through ANGLE's own EGL (EGL_ANGLE_d3d_share_handle_client_buffer: a pbuffer of that texture, on a context of its own),
 * under its keyed mutex, read back and kept; draw_texture draws what was kept with the stand-in's drawing, the right way
 * up. (A shell's own copies its picture on its graphics processor instead: app/Megler/player/GfxHost.cpp, textureFrame.)
 */
static struct {
    mg_lock lock;
    bool on;
    void *display, *config, *context;
    struct {
        int id, w, h;
        u32 *bgra;                     /* 0xAARRGGBB premultiplied, rows top first */
        u32 version;
    } kept[8];
    volatile i32 frames, refused, drawn;
} AT = { MG_LOCK_INIT };

/*
 * A frame of ANGLE's read back by its shared handle, rows bottom first as OpenGL reads them (R, G, B, A), through ANGLE's own
 * EGL: a pbuffer of that texture (EGL_ANGLE_d3d_share_handle_client_buffer) on a context of the test's own, under the
 * texture's keyed mutex; the calling thread's context and surfaces current again after it. With AT.lock held.
 */
static bool angle_read_shared(void *share_handle, int width, int height, u8 *rgba)
{
    enum {
        EGL_NONE_ = 0x3038, EGL_WIDTH_ = 0x3057, EGL_HEIGHT_ = 0x3056, EGL_SURFACE_TYPE_ = 0x3033, EGL_PBUFFER_BIT_ = 1, EGL_RED_SIZE_ = 0x3024,
        EGL_GREEN_SIZE_ = 0x3023, EGL_BLUE_SIZE_ = 0x3022, EGL_ALPHA_SIZE_ = 0x3021, EGL_DRAW_ = 0x3059, EGL_READ_ = 0x305A,
        EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE_ = 0x3200, EGL_CONTEXT_CLIENT_VERSION_ = 0x3098, GL_RGBA_ = 0x1908, GL_UNSIGNED_BYTE_ = 0x1401
    };
    typedef void *(*fn_get_display)(void *);
    typedef unsigned (*fn_choose)(void *, const int *, void **, int, int *);
    typedef void *(*fn_create_context)(void *, void *, void *, const int *);
    typedef void *(*fn_client_buffer)(void *, unsigned, void *, void *, const int *);
    typedef unsigned (*fn_make_current)(void *, void *, void *, void *);
    typedef unsigned (*fn_destroy)(void *, void *);
    typedef void *(*fn_current)(void);
    typedef void *(*fn_current_surface)(int);
    typedef void (*fn_read)(int, int, int, int, unsigned, unsigned, void *);
    static const int want[] = { EGL_SURFACE_TYPE_, EGL_PBUFFER_BIT_, EGL_RED_SIZE_, 8, EGL_GREEN_SIZE_, 8, EGL_BLUE_SIZE_, 8, EGL_ALPHA_SIZE_, 8, EGL_NONE_ };
    static const int es2[] = { EGL_CONTEXT_CLIENT_VERSION_, 2, EGL_NONE_ };
    fn_client_buffer client_buffer = (fn_client_buffer)mg_egl_host("eglCreatePbufferFromClientBuffer");
    fn_make_current make_current = (fn_make_current)mg_egl_host("eglMakeCurrent");
    fn_destroy destroy_surface = (fn_destroy)mg_egl_host("eglDestroySurface");
    fn_current current_display = (fn_current)mg_egl_host("eglGetCurrentDisplay"), current_context = (fn_current)mg_egl_host("eglGetCurrentContext");
    fn_current_surface current_surface = (fn_current_surface)mg_egl_host("eglGetCurrentSurface");
    fn_read read_pixels = (fn_read)mg_egl_host("glReadPixels");
    void *was_display, *was_draw, *was_read, *was_context, *pb = NULL, *mutex;
    int attribs[] = { EGL_WIDTH_, width, EGL_HEIGHT_, height, EGL_NONE_ };
    bool ok = false;
    int i;
    if (!share_handle || width <= 0 || height <= 0 || !rgba || !client_buffer || !make_current || !destroy_surface || !current_display
        || !current_context || !current_surface || !read_pixels)
        return false;
    was_display = current_display();
    was_draw = current_surface(EGL_DRAW_);
    was_read = current_surface(EGL_READ_);
    was_context = current_context();
    if (!AT.display) {
        fn_get_display get_display = (fn_get_display)mg_egl_host("eglGetDisplay");
        fn_choose choose = (fn_choose)mg_egl_host("eglChooseConfig");
        fn_create_context create_context = (fn_create_context)mg_egl_host("eglCreateContext");
        void *configs[32];
        int n = 0;
        AT.display = get_display ? get_display(NULL) : NULL;
        if (AT.display && choose && create_context && choose(AT.display, want, configs, 32, &n)) {
            /* The configuration whose format is the texture's (ANGLE checks): tried in EGL's order until one takes it. */
            for (i = 0; i < n && !AT.config; i++) {
                void *probe = client_buffer(AT.display, EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE_, share_handle, configs[i], attribs);
                if (probe) {
                    AT.config = configs[i];
                    destroy_surface(AT.display, probe);
                }
            }
            if (AT.config) AT.context = create_context(AT.display, AT.config, NULL, es2);
        }
        say("  (the shell's pictures on the graphics processor: a configuration %s, a context %s)", AT.config ? "found" : "NOT found",
            AT.context ? "made" : "NOT made");
    }
    if (AT.context) pb = client_buffer(AT.display, EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE_, share_handle, AT.config, attribs);
    if (pb && make_current(AT.display, pb, pb, AT.context)) {
        mutex = mg_egl_surface_mutex(AT.display, pb);
        if (!mutex || mg_egl_keyed_mutex(mutex, true)) {
            read_pixels(0, 0, width, height, GL_RGBA_, GL_UNSIGNED_BYTE_, rgba);
            if (mutex) mg_egl_keyed_mutex(mutex, false);
            ok = true;
        }
    }
    if (was_context) make_current(was_display, was_draw, was_read, was_context);
    else make_current(AT.display, NULL, NULL, NULL);
    if (pb) destroy_surface(AT.display, pb);
    return ok;
}

/* With AT.lock held: a frame kept as the picture of `id`, its rows bottom first as OpenGL's; false where there is no room for one more. */
static bool texture_keep(int id, int width, int height, const u8 *rgba)
{
    int slot = -1, i, r;
    for (i = 0; i < (int)MG_COUNT(AT.kept) && slot < 0; i++)
        if (AT.kept[i].id == id) slot = i;
    for (i = 0; i < (int)MG_COUNT(AT.kept) && slot < 0; i++)
        if (!AT.kept[i].id) slot = i;
    if (slot < 0) return false;
    if (AT.kept[slot].w != width || AT.kept[slot].h != height || !AT.kept[slot].bgra) {
        free(AT.kept[slot].bgra);
        AT.kept[slot].bgra = (u32 *)malloc((size_t)width * (size_t)height * 4);
    }
    AT.kept[slot].id = id;
    AT.kept[slot].w = width;
    AT.kept[slot].h = height;
    AT.kept[slot].version++;
    /* OpenGL's rows are bottom first; kept top first, as B, G, R, A. */
    for (r = 0; r < height && AT.kept[slot].bgra; r++) {
        const u8 *s = rgba + (size_t)(height - 1 - r) * (size_t)width * 4;
        u32 *d = AT.kept[slot].bgra + (size_t)r * (size_t)width;
        for (i = 0; i < width; i++, s += 4) d[i] = (u32)s[3] << 24 | (u32)s[0] << 16 | (u32)s[1] << 8 | s[2];
    }
    return true;
}

static MEGLER_CB bool angle_texture_frame(void *user, int id, void *share_handle, int width, int height)
{
    typedef int (*fn_error)(void);
    fn_error egl_error = (fn_error)mg_egl_host("eglGetError");
    u8 *rgba;
    bool ok = false;
    int i;
    (void)user;
    if (!share_handle) {
        mg_lock_acquire(&AT.lock);
        for (i = 0; i < (int)MG_COUNT(AT.kept); i++)
            if (AT.kept[i].id == id) {
                free(AT.kept[i].bgra);
                memset(&AT.kept[i], 0, sizeof(AT.kept[i]));
            }
        mg_lock_release(&AT.lock);
        return true;
    }
    if (id <= 0 || width <= 0 || height <= 0 || !egl_error) return false;
    rgba = (u8 *)malloc((size_t)width * (size_t)height * 4);
    mg_lock_acquire(&AT.lock);
    ok = rgba && angle_read_shared(share_handle, width, height, rgba) && texture_keep(id, width, height, rgba);
    mg_lock_release(&AT.lock);
    free(rgba);
    if (ok) mg_atomic_add(&AT.frames, 1);
    else if (mg_atomic_add(&AT.refused, 1) < 3)
        say("  (a picture by its shared handle could not be taken: EGL error 0x%x)", (unsigned)egl_error());
    return ok;
}

/* megler_gfx_host.texture_frame with the stand-in: the surface behind the handle kept, under its keyed mutex (gl_frame). */
static MEGLER_CB bool standin_texture_frame(void *user, int id, void *share_handle, int width, int height)
{
    const u8 *rgba;
    int w, h;
    bool ok;
    if (!share_handle) return angle_texture_frame(user, id, NULL, 0, 0);
    if (id <= 0 || !mg_gl_standin_shared(share_handle, &rgba, &w, &h) || w != width || h != height) return false;
    if (!mg_gl_standin_keyed(share_handle, true)) {
        mg_atomic_add(&GL.unlocked, 1);
        return false;
    }
    mg_lock_acquire(&AT.lock);
    ok = texture_keep(id, w, h, rgba);
    mg_lock_release(&AT.lock);
    mg_gl_standin_keyed(share_handle, false);
    if (ok) mg_atomic_add(&AT.frames, 1);
    return ok;
}

/*
 * megler_codec_host.put_planes with the stand-in: a YV12 picture native code drew in software on a view's window, kept as the
 * picture of the view's id, for the view to draw (angle_draw_texture); its colours as BT.601 has them, in video range. `*keep`
 * is the window's until it is gone.
 */
static struct {
    volatile i32 put, gone;
} PLANES;

static MEGLER_CB int standin_put_planes(void *user, void **keep, const megler_codec_planes *p, int texture_id)
{
    u8 *rgba;
    int x, y, k;
    bool ok;
    (void)user;
    if (!p) {
        if (*keep == &PLANES) mg_atomic_add(&PLANES.gone, 1);
        *keep = NULL;
        return 0;
    }
    rgba = (u8 *)malloc((size_t)p->width * (size_t)p->height * 4);
    if (!rgba) return 0;
    for (y = 0; y < p->height; y++)
        for (x = 0; x < p->width; x++) {
            /* (texture_keep takes the rows bottom first, as OpenGL has them.) */
            u8 *to = rgba + ((size_t)(p->height - 1 - y) * (size_t)p->width + (size_t)x) * 4;
            const int c = 298 * (p->y[(size_t)y * (size_t)p->y_stride + (size_t)x] - 16), at = y / 2 * p->uv_stride + x / 2, d = p->u[at] - 128, e = p->v[at] - 128;
            const int rgb[3] = { (c + 409 * e + 128) >> 8, (c - 100 * d - 208 * e + 128) >> 8, (c + 516 * d + 128) >> 8 };
            for (k = 0; k < 3; k++) to[k] = (u8)(rgb[k] < 0 ? 0 : rgb[k] > 255 ? 255 : rgb[k]);
            to[3] = 255;
        }
    mg_lock_acquire(&AT.lock);
    ok = texture_keep(texture_id, p->width, p->height, rgba);
    mg_lock_release(&AT.lock);
    free(rgba);
    *keep = &PLANES;
    if (ok) mg_atomic_add(&PLANES.put, 1);
    return ok ? 1 : 0;
}

/*
 * megler_gfx_host.gl_frame with ANGLE itself (a game's window surface): the frame taken as a shell takes it, the core having
 * let go of its keyed mutex meanwhile, and read back for the window's picture (gl_compose) at a layer's first frame and then
 * every two seconds -- MG_JAVA_ANGLE_READBACK=every: each frame -- so that what the game's thread does for a frame, which
 * the processor's profile measures here (a game's speed on ANGLE, docs/PERFORMANCE.md), is the game's, ANGLE's and the
 * core's, as on a phone whose shell copies the frame on its own device, and not a whole frame read back each time.
 */
static bool angle_gl_frame(int layer, void *share_handle, int width, int height)
{
    static u64 read_at[GL_LAYERS];
    static int every = -1;
    const u64 now = mg_time_monotonic_ns();
    u8 *rgba;
    bool ok = true;
    if (every < 0) every = getenv("MG_JAVA_ANGLE_READBACK") && !strcmp(getenv("MG_JAVA_ANGLE_READBACK"), "every") ? 1 : 0;
    if (!share_handle || width <= 0 || height <= 0) return false;
    if (every || !read_at[layer] || now - read_at[layer] >= 2000000000ull || GL.layers[layer].fw != width || GL.layers[layer].fh != height) {
        read_at[layer] = now;
        rgba = (u8 *)mg_alloc((size_t)width * (size_t)height * 4);
        mg_lock_acquire(&AT.lock);
        ok = rgba && angle_read_shared(share_handle, width, height, rgba);
        mg_lock_release(&AT.lock);
        if (ok) {
            mg_lock_acquire(&GL.lock);
            GL.used = true;
            free(GL.layers[layer].frame);
            GL.layers[layer].frame = rgba;
            rgba = NULL;
            GL.layers[layer].fw = width;
            GL.layers[layer].fh = height;
            if (GL.layers[layer].w > 0) gl_compose();
            mg_lock_release(&GL.lock);
        }
        free(rgba);
    }
    if (ok) mg_atomic_add(&GL.frames, 1);
    return ok;
}

static MEGLER_CB void angle_draw_texture(void *user, void *canvas, int id, float left, float top, float right, float bottom, int alpha)
{
    megler_gfx_image img;
    megler_gfx_paint paint;
    float src[4], dst[4];
    int i;
    (void)user;
    mg_lock_acquire(&AT.lock);
    for (i = 0; i < (int)MG_COUNT(AT.kept); i++)
        if (AT.kept[i].id == id && AT.kept[i].bgra) break;
    if (i < (int)MG_COUNT(AT.kept)) {
        memset(&img, 0, sizeof(img));
        img.pixels = AT.kept[i].bgra;
        img.width = AT.kept[i].w;
        img.height = AT.kept[i].h;
        img.stride = AT.kept[i].w * 4;
        img.id = 0x7F000000u | (u32)id;
        img.version = AT.kept[i].version;
        memset(&paint, 0, sizeof(paint));
        paint.color = (u32)(alpha < 0 ? 0 : alpha > 255 ? 255 : alpha) << 24;
        paint.blend = MEGLER_GFX_BLEND_SRC_OVER;
        paint.filter_mode = -1;
        src[0] = 0;
        src[1] = 0;
        src[2] = (float)img.width;
        src[3] = (float)img.height;
        dst[0] = left;
        dst[1] = top;
        dst[2] = right;
        dst[3] = bottom;
        mg_gfx_standin()->draw_bitmap(NULL, canvas, &img, src, dst, &paint);
        mg_atomic_add(&AT.drawn, 1);
    }
    mg_lock_release(&AT.lock);
}

/*
 * A shell's own drawing in place of the stand-in's: the PC's test program gives its shell's (app/Megler/player/GfxHost.cpp, Direct2D and DirectWrite,
 * where MEGLER_TESTS_SHELL=1 tools/build-desktop.sh put it in) as the environment's MG_TEST_DRAWN_BY=shell asks, with Android's own fonts from the folder
 * MEGLER_GFX_FONTS names: text as a phone has it, its widths and its lines, where the stand-in has a box for each letter. Of each canvas the memory it draws
 * for is kept here, for the pictures.
 */
static const megler_gfx_host *g_shell_gfx;
static struct {
    mg_lock lock;
    struct { void *canvas; const void *pixels; int w, h, stride; } of[512];
} g_shell_canvases = { MG_LOCK_INIT, { { 0, 0, 0, 0, 0 } } };

MEGLER_API void mg_tests_drawn_by(const megler_gfx_host *shell) { g_shell_gfx = shell; }

/* And its decoders and encoders in place of the stand-in's, as MG_TEST_DECODED_BY=shell asks: a film is seen as Windows decodes it. */
static const megler_codec_host *g_shell_codec;
MEGLER_API void mg_tests_decoded_by(const megler_codec_host *shell) { g_shell_codec = shell; }

/* And its PDF files (the pdf_ functions of its drawing: app/Megler/player/PdfHost.cpp, Windows.Data.Pdf), with its drawing. */
static const megler_gfx_host *g_shell_pdf;
MEGLER_API void mg_tests_pdf_by(const megler_gfx_host *shell) { g_shell_pdf = shell; }

static MEGLER_CB void *shell_canvas_new(void *user, void *pixels, int width, int height, int stride)
{
    void *canvas = g_shell_gfx->canvas_new(user, pixels, width, height, stride);
    int i;
    mg_lock_acquire(&g_shell_canvases.lock);
    for (i = 0; canvas && i < (int)MG_COUNT(g_shell_canvases.of) && g_shell_canvases.of[i].canvas; i++) { }
    if (canvas && i < (int)MG_COUNT(g_shell_canvases.of)) {
        g_shell_canvases.of[i].canvas = canvas;
        g_shell_canvases.of[i].pixels = pixels;
        g_shell_canvases.of[i].w = width;
        g_shell_canvases.of[i].h = height;
        g_shell_canvases.of[i].stride = stride;
    }
    mg_lock_release(&g_shell_canvases.lock);
    return canvas;
}

static void shell_canvas_gone(void *canvas)
{
    int i;
    mg_lock_acquire(&g_shell_canvases.lock);
    for (i = 0; i < (int)MG_COUNT(g_shell_canvases.of); i++)
        if (g_shell_canvases.of[i].canvas == canvas) g_shell_canvases.of[i].canvas = NULL;
    mg_lock_release(&g_shell_canvases.lock);
}
static MEGLER_CB void shell_canvas_free(void *user, void *canvas)
{
    shell_canvas_gone(canvas);
    g_shell_gfx->canvas_free(user, canvas);
}
static MEGLER_CB void shell_canvas_discard(void *user, void *canvas)
{
    shell_canvas_gone(canvas);
    g_shell_gfx->canvas_discard(user, canvas);
}

static bool canvas_pixels(void *canvas, const void **pixels, int *width, int *height, int *stride)
{
    int i;
    if (!g_shell_gfx) return mg_gfx_standin_pixels(canvas, pixels, width, height, stride);
    g_shell_gfx->flush(g_shell_gfx->user, canvas);
    mg_lock_acquire(&g_shell_canvases.lock);
    for (i = 0; i < (int)MG_COUNT(g_shell_canvases.of) && g_shell_canvases.of[i].canvas != canvas; i++) { }
    if (i < (int)MG_COUNT(g_shell_canvases.of)) {
        *pixels = g_shell_canvases.of[i].pixels;
        *width = g_shell_canvases.of[i].w;
        *height = g_shell_canvases.of[i].h;
        *stride = g_shell_canvases.of[i].stride;
    }
    mg_lock_release(&g_shell_canvases.lock);
    return i < (int)MG_COUNT(g_shell_canvases.of);
}

/* With MG_GFX_RECORD: the app's drawing written to that file (mg_gfx_record.c), the window's canvas last shown, which each
   picture written puts into the record, for `tools/build-tests.sh win`'s --gfx-replay to draw again with Direct2D. */
static bool g_recording;
static void *volatile g_shown_canvas;

static MEGLER_CB bool present_canvas(void *user, void *canvas, int x, int y, int width, int height)
{
    const void *pixels;
    int w, h, stride, r;
    if (!canvas_pixels(canvas, &pixels, &w, &h, &stride) || !pixels) return false;
    g_shown_canvas = canvas;
    mg_atomic_xchg(&g_canvas_showing, 1);
    mg_lock_acquire(&GL.lock);
    if (GL.used) {
        /* The shell composes the window: the views' picture is kept, as the shell's snapshot of it, and the window composed. */
        if (GL.vw != w || GL.vh != h) {
            free(GL.views);
            free(GL.out);
            GL.views = (u8 *)mg_alloc((size_t)w * (size_t)h * 4);
            GL.out = (u8 *)mg_alloc((size_t)w * (size_t)h * 4);
            GL.vw = w;
            GL.vh = h;
        }
        for (r = 0; r < h; r++) memcpy(GL.views + (size_t)r * (size_t)w * 4, (const u8 *)pixels + (size_t)r * (size_t)stride, (size_t)w * 4);
        gl_compose();
        mg_lock_release(&GL.lock);
        mg_atomic_add(&W.from_canvas, 1);
        mg_atomic_xchg(&g_canvas_showing, 0);
        return true;
    }
    mg_lock_release(&GL.lock);
    if (x == 0 && y == 0 && width == w && height == h) present_pixels(user, pixels, w, h, stride);
    else present_pixels_part(user, pixels, w, h, stride, x, y, width, height);
    mg_atomic_add(&W.from_canvas, 1);
    mg_atomic_xchg(&g_canvas_showing, 0);
    return true;
}

/* A pixel of the last picture as 0xRRGGBB (the picture is opaque). */
static u32 pixel(int x, int y)
{
    u32 v = 0;
    mg_lock_acquire(&W.lock);
    if (W.pixels && x >= 0 && y >= 0 && x < W.width && y < W.height) memcpy(&v, W.pixels + (size_t)y * (size_t)W.stride + 4 * (size_t)x, 4);
    mg_lock_release(&W.lock);
    return v & 0xFFFFFFu;
}

/* How many pixels of a rectangle of the last picture are of one colour. */
static int count_colour(const int r[4], u32 rgb)
{
    int x, y, n = 0;
    for (y = r[1]; y < r[1] + r[3]; y++)
        for (x = r[0]; x < r[0] + r[2]; x++)
            if (pixel(x, y) == rgb) n++;
    return n;
}

static void write_picture(const char *name)
{
    char *path;
    if (g_recording && g_shown_canvas) mg_gfx_record_shown(g_shown_canvas);
    if (!W.dir || !W.pixels) return;
    path = mg_sprintf("%s/%s.bmp", W.dir, name);
    mg_lock_acquire(&W.lock);
    if (mg_gfx_write_bmp(path, W.pixels, W.width, W.height, W.stride)) say("  picture written: %s (%dx%d)", path, W.width, W.height);
    else say("  (could not write %s)", path);
    mg_lock_release(&W.lock);
    free(path);
}

/*
 * Waits until the app is still: no new picture for a moment, 160 ms of which its main loop has waited for something to do.
 * The second half matters: under qemu a single picture can take the main thread longer than any fixed moment, and a main
 * loop that does not wait is one that is busy drawing it (or has not drawn its first yet). And 160 ms outlast what the
 * framework delays by itself after a touch (a pressed state held for 64 ms, a tap recognised after 100).
 */
/* When megler_run was called, and whether settle() has said what the start cost. */
static u64 g_start_ns;
static bool g_start_said;

static void settle(void)
{
    mg_java_stats st;
    i32 pictures, idle;
    u64 since = mg_time_monotonic_ns();
    int tries;
    mg_java_get_stats(&st);
    /* (The views' pictures: an OpenGL surface drawn continuously is a new picture every frame and never still.) */
    pictures = st.frames;
    idle = st.idle_ms;
    for (tries = 0; tries < 6000 && running(); tries++) {
        mg_sleep_ns(10000000ull);
        mg_java_get_stats(&st);
        if (st.frames != pictures) {
            pictures = st.frames;
            idle = st.idle_ms;
            since = mg_time_monotonic_ns();
        } else if (st.idle_ms - idle >= 160 && mg_time_monotonic_ns() - since >= 200000000ull) {
            break;
        }
    }
    /*
     * The first time after the start: what the start cost, as a measure of the interpreter on real code -- the instructions
     * every thread executed, and the time from megler_run to the last picture before the app came to rest.
     */
    if (g_start_ns && !g_start_said) {
        g_start_said = true;
        say("  the start: %.1f M instructions on all threads, %.2f s to the last picture before the app rested", (double)mg_dvm_executed_all() / 1e6,
            (double)(since - g_start_ns) / 1e9);
    }
}

static void tap(int x, int y)
{
    megler_touch(0, 1, (float)x, (float)y);
    mg_sleep_ns(60000000ull);
    megler_touch(2, 1, (float)x, (float)y);
}

/*
 * A tap, and another every twenty seconds, four at most, while the line that comes of it is not said: Chromium drops the touches of a page until its renderer is told that the page
 * was shown (DropInputEventsBeforeFirstPaint), and a user taps again, too. False: nothing came of any.
 */
static bool tap_until(int x, int y, const char *line)
{
    int n;
    for (n = 1; n <= 4; n++) {
        tap(x, y);
        if (wait_line(line, 0, 20) < 0) continue;
        if (n > 1) say("  tapped %d times before something came of it", n);
        return true;
    }
    return false;
}

/*
 * The shell's keyboard, played by the test: what the app asked of it is counted and kept, and the test types by calling
 * what a shell calls (megler_text_commit, megler_text_key, megler_keyboard_closed, megler_keyboard_height). Both of the host's
 * functions are called on the app's main thread.
 */
static struct {
    volatile i32 shown, hidden;        /* how many times each was asked: a show afresh, and a hide */
    volatile i32 again;                /* shows of the last show's field once more (MEGLER_KEYBOARD_F_AGAIN), counted apart */
    volatile i32 again_wrong;          /* ... of those, the ones whose three were not the last show's */
    volatile i32 kind, flags, enter;   /* of the last show afresh */
    u32 thread;                        /* the thread the last request came on */
} K;

static MEGLER_CB void keyboard_show(void *user, int kind, int flags, int enter)
{
    (void)user;
    if (flags & MEGLER_KEYBOARD_F_AGAIN) {
        K.thread = mg_thread_self_id();
        if (kind != K.kind || (flags & ~MEGLER_KEYBOARD_F_AGAIN) != K.flags || enter != K.enter) mg_atomic_add(&K.again_wrong, 1);
        mg_atomic_add(&K.again, 1);
        return;
    }
    K.kind = kind;
    K.flags = flags;
    K.enter = enter;
    K.thread = mg_thread_self_id();
    mg_atomic_add(&K.shown, 1);
}

static MEGLER_CB void keyboard_hide(void *user)
{
    (void)user;
    K.thread = mg_thread_self_id();
    mg_atomic_add(&K.hidden, 1);
}

/*
 * The host's clipboard (megler_keyboard_host's write_clipboard and read_clipboard), played by the test as Windows' is
 * (player/KeyboardHost.cpp): what the app copies is kept, as UTF-16, and read back; the test may put another app's text
 * there, empty it, or have the reads fail (`fail`: no answer, as when Windows refuses or is slower than its bound), when
 * the core gives the app its own last copy.
 */
static struct {
    volatile i32 writes, reads;
    volatile i32 fail;
    u16 text[256];
    volatile i32 len;
} CB;

static MEGLER_CB void clipboard_write(void *user, const uint16_t *text, int length)
{
    (void)user;
    if (length < 0) length = 0;
    if (length > (int)(sizeof(CB.text) / sizeof(CB.text[0]))) length = (int)(sizeof(CB.text) / sizeof(CB.text[0]));
    if (length) memcpy(CB.text, text, (size_t)length * sizeof(u16));
    CB.len = length;
    mg_atomic_add(&CB.writes, 1);
}

static MEGLER_CB void clipboard_read(void *user, megler_clipboard_result result, void *context)
{
    (void)user;
    mg_atomic_add(&CB.reads, 1);
    if (!CB.fail) result(context, CB.text, CB.len);
}

static int g_screen_w = 480, g_screen_h = 800, g_screen_dpi = 160;

void mg_tests_java_set_screen(int width, int height, int dpi)
{
    g_screen_w = width;
    g_screen_h = height;
    g_screen_dpi = dpi;
}

/* Whether the app's manifest asks for portrait (demos does; hello does not say). */
static bool g_portrait;
/* Not one of the test apps: nothing is known of what its manifest says. */
static bool g_any_app;
static bool g_crash_app;
static bool g_microg_app;
/* The camera app: it alone has cameras (the stand-in), so that the others still see a phone without one. */
static bool g_camera_app;
static bool g_gl_app;
/*
 * The WebView app is given fonts of Windows' own (megler_run_config.host_fonts), as the shell gives an app those it
 * finds: the files of the Windows these tests run on, or beside (WSL has its disk at /mnt/c), by the names Windows 10
 * and 11 keep them under -- or of the folder MG_JAVA_HOST_FONTS, "none" for none. What each is for, and the writing the
 * app's page must then have a font for (the app's "writings" line). None found: the page's writing is the root's alone.
 */
static bool g_webview_app;
static const struct { const char *file, *langs, *writings; } g_font_files[] = {
    { "segoeui.ttf", "und-Arab und-Hebr", "arabic hebrew" },
    { "LeelawUI.ttf", "und-Thai", "thai" },
    { "Nirmala.ttc", "und-Deva", "devanagari" },      /* Windows 11's */
    { "Nirmala.ttf", "und-Deva", "devanagari" },      /* Windows 10's */
    { "seguiemj.ttf", "und-Zsye", "emoji" },
    { "msyh.ttc", "zh-Hans", "han" },
    { "YuGothR.ttc", "ja", "kana" },
    { "malgun.ttf", "ko", "hangul" },
};
static megler_host_font g_fonts_given[MG_COUNT(g_font_files)];
static const char *g_fonts_writings[MG_COUNT(g_font_files)];
static int g_fonts_given_count;

static void find_host_fonts(void)
{
    static const char *const folders[] = { "/mnt/c/Windows/Fonts", "C:\\Windows\\Fonts" };
    const char *asked = getenv("MG_JAVA_HOST_FONTS");
    size_t f, i;
    g_fonts_given_count = 0;
    for (f = 0; f < (asked ? 1 : MG_COUNT(folders)) && !g_fonts_given_count; f++) {
        const char *folder = asked ? asked : folders[f];
        for (i = 0; i < MG_COUNT(g_font_files); i++) {
            char *path = mg_sprintf("%s/%s", folder, g_font_files[i].file);
            mg_stat st;
            int err = 0;
            if (!mg_path_stat(path, &st, &err) || st.size < 1024) {
                free(path);
                continue;
            }
            g_fonts_given[g_fonts_given_count].path = path;
            g_fonts_given[g_fonts_given_count].index = 0;
            g_fonts_given[g_fonts_given_count].langs = g_font_files[i].langs;
            g_fonts_writings[g_fonts_given_count++] = g_font_files[i].writings;
        }
    }
}
/* The Bluetooth app: it alone has a radio (the stand-in), so that the others still see a phone without one. */
static bool g_bluetooth_app;
static bool g_nfc_app;
static volatile i32 g_exited;
static int g_status;
static char g_reason[1600];
/* Started by the test itself, past megler_run: see start(). */
static bool g_direct;
/* `splits`: the folder of splits the bundle was unpacked into, which the app is started with; and whether it was an .xapk. */
static char *g_splits_dir;
static bool g_xapk;
/*
 * `playclient` and `playstore` (run_playclient): which of the two the run is of; for the client's, whether the phone has
 * no Play Store, whether the module the Play Store added is taken away before it starts (the script's `lost`), and how far
 * the earlier runs came -- 0 no Play Store, 1 one that does not answer, 2 the module added, 3 the second module's file
 * there to take, 4 the module added and lost, 5 the module added after the run began (the script's `running`: the run not
 * given the split that is there).
 */
#define PLAY_CLIENT "megler.test.playclient"
static bool g_play_client, g_play_store, g_play_no_store, g_play_lost, g_play_running, g_play_held;
/* The Play Store's confirmation of a session (REQUIRES_USER_CONFIRMATION): the stand-in Play Store asked for the module
   `confirm` (`playstore confirm`), the client shown that confirmation (`playclient confirm`), and the Play Store started for
   it (`playstore confirmed`). */
static bool g_play_confirm, g_play_store_confirm, g_play_confirmed;
/* The request the test writes for the stand-in Play Store's `confirm` run, as the client writes one. */
#define PLAY_CONFIRM_REQUEST "20"
static int g_play_phase;
/*
 * `lvlclient` and `playstore licensing` (run_lvlclient): Google Play licensing (docs/PLAY-LICENSING.md) -- the client on a
 * phone without the Play Store (the script's `no-store`), or with the stand-in Play Store among its apps
 * (MG_JAVA_OTHER_APKS), whose side of the files the test plays; and that Play Store's run on the checks the client left.
 */
#define LVL_CLIENT "megler.test.lvlclient"
static bool g_lvl_client, g_lvl_no_store, g_lvl_store, g_lvl_refused, g_lvl_held;

/* Whether the app is still there to wait for. */
static bool running(void)
{
    const char *reason = NULL;
    if (!g_direct) {
        int tries;
        if (megler_running()) return true;
        /*
         * The core says "not running" a moment before it tells the shell why (mg_run_ended: the flag, a line in the log, then
         * on_exit), so the end is there to read only when on_exit has been through. The crash test once read the status and the
         * reason in that moment and found neither.
         */
        for (tries = 0; tries < 500 && !g_exited; tries++) mg_sleep_ns(10000000ull);
        return false;
    }
    if (!g_exited && mg_java_ended(&g_status, &reason)) {
        mg_strlcpy(g_reason, reason ? reason : "", sizeof(g_reason));
        mg_atomic_xchg(&g_exited, 1);
    }
    return !g_exited;
}

static MEGLER_CB void on_exit_cb(void *user, int status, const char *reason)
{
    (void)user;
    g_status = status;
    mg_strlcpy(g_reason, reason ? reason : "", sizeof(g_reason));
    mg_atomic_xchg(&g_exited, 1);
}

static const char *g_android_root;

/* The bars the app asked away, in order (megler_system_bars_host.wanted, on the app's main thread): ",0,1" and so on. */
static char g_bars_heard[128];
static mg_lock g_bars_lock = MG_LOCK_INIT;

static MEGLER_CB void bars_wanted(void *user, int bars)
{
    size_t n;
    (void)user;
    mg_lock_acquire(&g_bars_lock);
    n = strlen(g_bars_heard);
    if (n + 8 < sizeof(g_bars_heard)) snprintf(g_bars_heard + n, sizeof(g_bars_heard) - n, ",%d", bars);
    mg_lock_release(&g_bars_lock);
}

/* What the app asked of Windows' volume (megler_audio_host.volume, on its threads), in order: "0.600 -1;0.667 0;". Windows takes each. */
static char g_volume_asked[256];
static mg_lock g_volume_lock = MG_LOCK_INIT;

/* The data app's sound output: a block is taken when there is room for it, as a phone's takes it, and heard 120 ms after it was given. */
static MEGLER_CB bool sound_open(void *user, int rate) { (void)user; return rate > 0; }
static MEGLER_CB void sound_write(void *user, const i16 *samples, int frames)
{
    static u64 next;
    const u64 now = mg_time_monotonic_ns();
    (void)user;
    (void)samples;
    if (!next || now > next + 200000000ull) next = now;
    next += (u64)frames * 1000000000ull / 44100;
    if (next > now) mg_sleep_ns(next - now);
}
static MEGLER_CB int sound_delay(void *user) { (void)user; return 120000; }

static MEGLER_CB bool volume_asked(void *user, float level, int mute)
{
    size_t n;
    (void)user;
    mg_lock_acquire(&g_volume_lock);
    n = strlen(g_volume_asked);
    if (n + 16 < sizeof(g_volume_asked)) snprintf(g_volume_asked + n, sizeof(g_volume_asked) - n, "%.3f %d;", (double)level, mute);
    mg_lock_release(&g_volume_lock);
    return true;
}

/* Whether the app has asked that of Windows' volume by now, waited for up to `seconds`. */
static bool wait_volume_asked(const char *asked, int seconds)
{
    int tries;
    for (tries = 0; tries <= seconds * 50; tries++) {
        bool same;
        mg_lock_acquire(&g_volume_lock);
        same = !strcmp(g_volume_asked, asked);
        mg_lock_release(&g_volume_lock);
        if (same) return true;
        mg_sleep_ns(20000000ull);
    }
    mg_lock_acquire(&g_volume_lock);
    say("  Windows' volume was asked \"%s\", not \"%s\"", g_volume_asked, asked);
    mg_lock_release(&g_volume_lock);
    return false;
}

/* How the app asked for the screen to be held (megler_display_host.orientation, on one of its threads), in order: ",-1,7,0". */
static char g_orientations_heard[128];
static mg_lock g_orientations_lock = MG_LOCK_INIT;

static MEGLER_CB void display_orientation(void *user, int requested)
{
    size_t n;
    (void)user;
    mg_lock_acquire(&g_orientations_lock);
    n = strlen(g_orientations_heard);
    if (n + 8 < sizeof(g_orientations_heard)) snprintf(g_orientations_heard + n, sizeof(g_orientations_heard) - n, ",%d", requested);
    mg_lock_release(&g_orientations_lock);
}

/* How bright the app asked the screen to be (megler_display_host.brightness, on its main thread), in percent, in order: ",25,-1". */
static char g_brightness_heard[128];
static mg_lock g_brightness_lock = MG_LOCK_INIT;

static MEGLER_CB void display_brightness(void *user, float level)
{
    size_t n;
    (void)user;
    mg_lock_acquire(&g_brightness_lock);
    n = strlen(g_brightness_heard);
    if (n + 8 < sizeof(g_brightness_heard)) snprintf(g_brightness_heard + n, sizeof(g_brightness_heard) - n, ",%d", level < 0 ? -1 : (int)(level * 100.0f + 0.5f));
    mg_lock_release(&g_brightness_lock);
}

/* Whether a window of the app's keeps the screen on (megler_display_host.window_awake, on its main thread), in order: ",1,0". */
static char g_window_awake_heard[64];
static mg_lock g_window_awake_lock = MG_LOCK_INIT;

static MEGLER_CB void display_window_awake(void *user, bool on)
{
    size_t n;
    (void)user;
    mg_lock_acquire(&g_window_awake_lock);
    n = strlen(g_window_awake_heard);
    if (n + 4 < sizeof(g_window_awake_heard)) snprintf(g_window_awake_heard + n, sizeof(g_window_awake_heard) - n, ",%d", on ? 1 : 0);
    mg_lock_release(&g_window_awake_lock);
}

/* What the app's media session told (megler_media_session_host), in order: "state=3 actions=6;meta=Song/Band/Record 256x128 ff336699;". */
static char g_media_heard[512];
static mg_lock g_media_lock = MG_LOCK_INIT;

static void media_heard(const char *what)
{
    size_t n;
    mg_lock_acquire(&g_media_lock);
    n = strlen(g_media_heard);
    if (n + strlen(what) + 1 < sizeof(g_media_heard)) mg_strlcpy(g_media_heard + n, what, sizeof(g_media_heard) - n);
    mg_lock_release(&g_media_lock);
}

static MEGLER_CB void media_state(void *user, int state, long long actions)
{
    char t[64];
    (void)user;
    snprintf(t, sizeof(t), "state=%d actions=%lld;", state, actions);
    media_heard(t);
}

static MEGLER_CB void media_metadata(void *user, const char *title, const char *artist, const char *album, const uint32_t *art, int w, int h)
{
    char t[200];
    (void)user;
    snprintf(t, sizeof(t), "meta=%s/%s/%s %dx%d %08x;", title ? title : "-", artist ? artist : "-", album ? album : "-", w, h, art ? (unsigned)art[0] : 0u);
    media_heard(t);
}

/*
 * The phone's notifications as the app has them shown (megler_notification_host): a line in the log for each, and what a user
 * does with it as the words under its title ask (Notices.java): "press", "away", "button <number>", "reply <number> <words>".
 */
static struct { char key[20], title[40]; } g_notices[32];
static int g_nnotices;
static mg_lock g_notices_lock = MG_LOCK_INIT;
static MEGLER_CB bool notices_allowed(void *user) { (void)user; return true; }
static MEGLER_CB void notices_show(void *user, const megler_notification *n)
{
    char buttons[300] = "", text[200], *p;
    int i;
    (void)user;
    for (i = 0; i < n->button_count; i++) {
        const size_t at = strlen(buttons);
        snprintf(buttons + at, sizeof(buttons) - at, " %d/%d/%s/%s", n->buttons[i].number, n->buttons[i].kind, n->buttons[i].title, n->buttons[i].hint);
    }
    mg_strlcpy(text, n->text, sizeof(text));
    for (p = text; *p; p++)
        if (*p == '\n') *p = '|';
    mg_info("phone: shows %s how=%d text=%s sub=%s icon=%dx%d/%08x picture=%dx%d until=%d buttons:%s.", n->title, n->how, text, n->sub, n->icon_w, n->icon_h,
            n->icon ? (unsigned)n->icon[0] : 0u, n->picture_w, n->picture_h, n->until_ms != 0, buttons);
    mg_lock_acquire(&g_notices_lock);
    for (i = 0; i < g_nnotices && strcmp(g_notices[i].key, n->key); i++) {}
    if (i < (int)MG_COUNT(g_notices)) {
        mg_strlcpy(g_notices[i].key, n->key, sizeof(g_notices[i].key));
        mg_strlcpy(g_notices[i].title, n->title, sizeof(g_notices[i].title));
        if (i == g_nnotices) g_nnotices++;
    }
    mg_lock_release(&g_notices_lock);
    if (!strcmp(n->sub, "press")) CHECK(megler_notification_answer(n->key, MEGLER_NOTIFICATION_PRESSED, NULL));
    else if (!strcmp(n->sub, "away")) CHECK(megler_notification_answer(n->key, MEGLER_NOTIFICATION_PUT_AWAY, NULL));
    else if (!strncmp(n->sub, "button ", 7)) CHECK(megler_notification_answer(n->key, atoi(n->sub + 7), NULL));
    else if (!strncmp(n->sub, "reply ", 6)) CHECK(megler_notification_answer(n->key, atoi(n->sub + 6), strchr(n->sub + 6, ' ') + 1));
}
static MEGLER_CB void notices_hide(void *user, const char *key)
{
    char title[40] = "nothing it showed";
    int i;
    (void)user;
    mg_lock_acquire(&g_notices_lock);
    for (i = 0; i < g_nnotices; i++)
        if (!strcmp(g_notices[i].key, key)) mg_strlcpy(title, g_notices[i].title, sizeof(title));
    mg_lock_release(&g_notices_lock);
    mg_info("phone: takes away %s.", title);
}

/* What the app asked of the phone (megler_system_host): "launch=com.example.other/com.example.other.Main;install=Viewed.apk;". */
static char g_system_heard[512];
/* The launches of the apps the data app's links went to (links_requests), apart from what system_requests checks. */
static char g_links_heard[256];
static mg_lock g_system_lock = MG_LOCK_INIT;

static void system_heard(const char *what)
{
    size_t n;
    mg_lock_acquire(&g_system_lock);
    n = strlen(g_system_heard);
    if (n + strlen(what) + 1 < sizeof(g_system_heard)) mg_strlcpy(g_system_heard + n, what, sizeof(g_system_heard) - n);
    mg_lock_release(&g_system_lock);
}

static const char *phone_apps_fixture(void);

/* What becomes of an app handed over, as its session learns it: the user says no to com.example.store; com.example.split is
   installed, the app in the phone's apps. */
static void install_told(const char *name)
{
    if (!strcmp(name, "com.example.store.apk")) {
        char *dir = mg_sprintf("%s/installs", phone_apps_fixture()), *path = mg_sprintf("%s/%s.txt", dir, name);
        static unsigned times;
        char told[96];
        int n = snprintf(told, sizeof(told), "%u%u\tdeclined\tNot installed: Megler was told no.\n", (unsigned)time(NULL), ++times);
        mg_path_mkdirs(dir);
        mg_file_write_all(path, told, (size_t)n);
        free(path);
        free(dir);
    } else if (!strcmp(name, "com.example.split.apks")) {
        char *path = mg_sprintf("%s/apps.txt", phone_apps_fixture());
        FILE *f = fopen(path, "ab");
        if (f) {
            fputs("com.example.split\tcom.example.split.Main\tSplit\t1.0\t1\n", f);
            fclose(f);
        }
        free(path);
    }
}

static MEGLER_CB bool system_install(void *user, const char *host_path, const char *name)
{
    char t[160], inside[32] = "";
    mg_stat st;
    size_t len = strlen(name);
    (void)user;
    /* A bundle of an app's APKs (a session of several): how many it has. */
    if (len > 5 && !strcmp(name + len - 5, ".apks")) {
        mg_zip z;
        char err[120];
        if (mg_zip_open(&z, host_path, err, sizeof(err))) {
            snprintf(inside, sizeof(inside), "(%u)", (unsigned)z.count);
            mg_zip_close(&z);
        } else {
            snprintf(inside, sizeof(inside), "(not a ZIP)");
        }
    }
    snprintf(t, sizeof(t), "install=%s%s%s;", name, inside, mg_path_stat(host_path, &st, NULL) ? "" : "(no file)");
    system_heard(t);
    install_told(name);
    if (!strncmp(name, "adbtest-", 8)) {
        /* An APK `adb install` sent a test app's daemon (docs/ADB.md, pm install; named so by whoever runs adb against it):
           installed, among the phone's apps at its version, as Megler's installer puts it. */
        mg_apk_info *info = (mg_apk_info *)mg_alloc(sizeof(*info));
        if (mg_apk_read_info(host_path, info) && info->package[0]) {
            char *path = mg_sprintf("%s/apps.txt", phone_apps_fixture());
            FILE *f = fopen(path, "ab");
            if (f) {
                fprintf(f, "%s\t%s.Main\t%s\t%s\t%d\n", info->package, info->package, info->label[0] ? info->label : info->package,
                        info->version_name[0] ? info->version_name : "1", info->version_code);
                fclose(f);
            }
            free(path);
        }
        mg_apk_info_free(info);
        free(info);
    }
    return true;
}

/*
 * A session's folder, for a shell that takes one (megler_system_host.install_folder): in the app's part of the shared storage;
 * its APKs named, and the folder moved away and removed, as Megler moves it -- the session has no files after it. Then what
 * becomes of the app is told as for the APK or the bundle install_apk gets.
 */
static MG_HOSTCB void folder_apk(const char *name, bool is_dir, void *user)
{
    char *list = (char *)user;
    size_t n = strlen(name);
    if (is_dir || n < 5 || strcmp(name + n - 4, ".apk")) return;
    /* (Sorted by hand: a listing is in no order, and there are two.) */
    if (list[0] && strcmp(name, list) < 0) {
        char was[100];
        mg_strlcpy(was, list, sizeof(was));
        snprintf(list, 200, "%s+%s", name, was);
    } else {
        snprintf(list + strlen(list), 200 - strlen(list), "%s%s", list[0] ? "+" : "", name);
    }
}

static MG_HOSTCB void folder_remove_one(const char *name, bool is_dir, void *user)
{
    char *path = mg_sprintf("%s/%s", (const char *)user, name);
    if (!is_dir) mg_path_remove(path, NULL);
    free(path);
}

static MEGLER_CB bool system_install_folder(void *user, const char *host_path, const char *name)
{
    char t[300], apks[200] = "", *own = mg_sprintf("%s/apps/megler.test.data/sdcard/Android/data/megler.test.data/.megler-sessions/megler-", megler_storage_dir());
    char *taken = mg_sprintf("%s/%s.taken", phone_apps_fixture(), name);
    bool ours = !strncmp(host_path, own, strlen(own)), moved;
    (void)user;
    mg_path_list(host_path, folder_apk, apks, NULL);
    moved = mg_path_rename(host_path, taken, NULL);
    snprintf(t, sizeof(t), "folder=%s(%s)%s%s;", name, apks, ours ? "" : "(not in the shared storage)", moved ? "" : "(not moved)");
    system_heard(t);
    mg_path_list(taken, folder_remove_one, taken, NULL);
    mg_path_rmdir(taken, NULL);
    if (moved) install_told(name);
    free(taken);
    free(own);
    return moved;
}

/* What Megler does with the apps the app asks to uninstall, as the app learns it: com.example.split goes from the phone's
   apps (the list as the fixture made it); the user keeps com.example.other. */
static MEGLER_CB bool system_uninstall(void *user, const char *package)
{
    (void)user;
    if (!strcmp(package, "com.example.split")) {
        char *path = mg_sprintf("%s/apps.txt", phone_apps_fixture());
        static const char list[] = "com.example.other\tcom.example.other.Main\tOther\t1.0\t3\n";
        mg_file_write_all(path, list, sizeof(list) - 1);
        free(path);
    } else if (!strcmp(package, "com.example.other")) {
        char *dir = mg_sprintf("%s/installs", phone_apps_fixture()), *path = mg_sprintf("%s/%s.uninstall.txt", dir, package);
        static unsigned times;
        char told[96];
        int n = snprintf(told, sizeof(told), "%u%u\tdeclined\tNot uninstalled: Megler was told no.\n", (unsigned)time(NULL), ++times);
        mg_path_mkdirs(dir);
        mg_file_write_all(path, told, (size_t)n);
        free(path);
        free(dir);
    }
    return true;
}

/*
 * A microphone that hears a steady ramp, 0, 1, 2 ... in each channel, for as long as it is started, a hundredth of a second at a time and by the clock: what the data app's
 * step microphone reads back through AudioRecord. It says what it was asked for (g_mic_heard).
 */
/* What the command line says after the screen's size: for `app` the steps of its script, for `data` the run it is to be. */
static int g_script_count;
static char **g_script;

static char g_mic_heard[512];
static volatile i32 g_mic_on;
static mg_thread *g_mic_thread;
static int g_mic_rate, g_mic_channels;

static MG_HOSTCB void mic_feed(void *arg)
{
    int16_t s[2 * 1920];
    int16_t next = 0;
    const int frames = g_mic_rate / 100 < 1 ? 1 : g_mic_rate / 100 > 1920 ? 1920 : g_mic_rate / 100;
    u64 due = mg_time_monotonic_ns();
    int i;
    (void)arg;
    while (g_mic_on) {
        const u64 now = mg_time_monotonic_ns();
        if (now < due) {
            mg_sleep_ns(due - now);
            continue;
        }
        for (i = 0; i < frames * g_mic_channels; i++) s[i] = (int16_t)(next + i / g_mic_channels);
        next = (int16_t)(next + frames);
        megler_microphone_push(s, frames);
        due += 10000000ull;
    }
}

static MEGLER_CB bool mic_start(void *user, int rate, int channels)
{
    size_t n = strlen(g_mic_heard);
    (void)user;
    snprintf(g_mic_heard + n, sizeof(g_mic_heard) - n, "start %d %d;", rate, channels);
    g_mic_rate = rate;
    g_mic_channels = channels;
    g_mic_on = 1;
    g_mic_thread = mg_thread_start(mic_feed, NULL, 0, "test microphone");
    return true;
}

static MEGLER_CB void mic_stop(void *user)
{
    size_t n = strlen(g_mic_heard);
    (void)user;
    g_mic_on = 0;
    if (g_mic_thread) mg_thread_join(g_mic_thread);
    g_mic_thread = NULL;
    snprintf(g_mic_heard + n, sizeof(g_mic_heard) - n, "stop;");
}

/*
 * The phone's picker and camera (megler_system_host.pick), for the pickers app: each request answered in turn, from a thread
 * of its own as the shell answers from its picker, with what g_pick_script says for it -- files of the test's own written into
 * the request's folder (photo.png, a picture of 640 x 480; doc.pdf; the camera's IMG_<time>.jpg, that picture again; its
 * VID_<time>.mp4), or "-", the user backing out. The first request hides the app's window while its "picker" is up, turns the
 * screen meanwhile, and shows it again a moment after the answer, as Windows 10 Mobile's FileOpenPicker does. What each request asked is said in
 * g_pick_heard: "<kind> <types,> <o|m><max> s<start> d<duration> q<quality>;".
 */
static bool g_pickers_app, g_webview_app;
static char g_pick_heard[1024];
static volatile i32 g_picks;
static const char *const g_pick_script[] = { "photo.png", "photo.png doc.pdf", "photo.png", "photo.png", "-", "doc.pdf",
                                             "IMG_20261111_120000.jpg", "IMG_20261111_120001.jpg", "VID_20261111_120002.mp4", "photo.png",
                                             "turned.jpg", "dir:Documents/Picked", "-", "save:", "apart:", "save:" };

typedef struct pick_job {
    unsigned id;
    int number;                        /* which request of the run, from 0 */
    char folder[600], name[200];       /* and the name the app proposes for a file to save */
} pick_job;

/* A PNG of w x h, its rows a gradient: zlib's deflate, the chunks' checksums. The caller frees it. */
static u8 *make_png(int w, int h, size_t *size)
{
    size_t raw_len = (size_t)h * (size_t)(1 + 3 * w), at = 0;
    uLongf z_len = compressBound((uLong)raw_len);
    u8 *raw = (u8 *)malloc(raw_len), *z = (u8 *)malloc(z_len), *png = NULL;
    int x, y;
    if (raw && z) {
        for (y = 0; y < h; y++) {
            raw[at++] = 0;
            for (x = 0; x < w; x++) {
                raw[at++] = (u8)(x * 255 / w);
                raw[at++] = (u8)(y * 255 / h);
                raw[at++] = 0x80;
            }
        }
        if (compress(z, &z_len, raw, (uLong)raw_len) == Z_OK && (png = (u8 *)malloc(8 + 25 + 12 + z_len + 12)) != NULL) {
            static const u8 sig[8] = { 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a };
            u8 ihdr[13];
            size_t n = 0;
            const u8 *chunks[3];
            const char *types[3] = { "IHDR", "IDAT", "IEND" };
            size_t lens[3];
            int k;
            memcpy(png, sig, 8);
            n = 8;
            ihdr[0] = (u8)(w >> 24); ihdr[1] = (u8)(w >> 16); ihdr[2] = (u8)(w >> 8); ihdr[3] = (u8)w;
            ihdr[4] = (u8)(h >> 24); ihdr[5] = (u8)(h >> 16); ihdr[6] = (u8)(h >> 8); ihdr[7] = (u8)h;
            ihdr[8] = 8; ihdr[9] = 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
            chunks[0] = ihdr; lens[0] = 13;
            chunks[1] = z; lens[1] = z_len;
            chunks[2] = NULL; lens[2] = 0;
            for (k = 0; k < 3; k++) {
                uLong crc;
                png[n++] = (u8)(lens[k] >> 24); png[n++] = (u8)(lens[k] >> 16); png[n++] = (u8)(lens[k] >> 8); png[n++] = (u8)lens[k];
                memcpy(png + n, types[k], 4);
                if (lens[k]) memcpy(png + n + 4, chunks[k], lens[k]);
                crc = crc32(0, png + n, (uInt)(4 + lens[k]));
                n += 4 + lens[k];
                png[n++] = (u8)(crc >> 24); png[n++] = (u8)(crc >> 16); png[n++] = (u8)(crc >> 8); png[n++] = (u8)crc;
            }
            *size = n;
        }
    }
    free(raw);
    free(z);
    return png;
}

/* One of the test's files, written into a request's folder under `name`: what its extension says it is. */
static bool write_pick_file(const char *folder, const char *name)
{
    char *path = mg_sprintf("%s/%s", folder, name);
    bool ok = false;
    if (!strcmp(name, "turned.jpg")) {
        /* A JPEG's start alone, its Exif saying a quarter turn (orientation 6): what a phone's camera writes held upright. */
        static const u8 jpeg[] = { 0xFF, 0xD8, 0xFF, 0xE1, 0x00, 0x22, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0x00, 0x2A, 0, 0, 0, 8,
                                   0x00, 0x01, 0x01, 0x12, 0x00, 0x03, 0, 0, 0, 1, 0x00, 0x06, 0, 0, 0, 0, 0, 0, 0xFF, 0xD9 };
        ok = mg_file_write_all(path, jpeg, sizeof(jpeg));
    } else if (strstr(name, ".png") || strstr(name, ".jpg")) {
        size_t size = 0;
        u8 *png = make_png(640, 480, &size);
        ok = png && mg_file_write_all(path, png, size);
        free(png);
    } else if (strstr(name, ".pdf")) {
        static const char pdf[] = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n";
        ok = mg_file_write_all(path, pdf, sizeof(pdf) - 1);
    } else if (strstr(name, ".mp4")) {
        static const u8 mp4[] = { 0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2', 0, 0, 0, 0, 'i', 's', 'o', 'm', 'm', 'p', '4', '2',
                                  0, 0, 0, 8, 'f', 'r', 'e', 'e' };
        ok = mg_file_write_all(path, mp4, sizeof(mp4));
    }
    free(path);
    return ok;
}

/*
 * Files the user chose a place for that is in none of the phone's folders (megler_system_host.open_saved): the stand-in's, in a folder of its own
 * under the word it gave, opened by the operating system's plain calls. And what the app shares (megler_system_host.share), into g_share_heard: its
 * text, what it is about, and each file by its name with what it begins with.
 */
static char *saved_path(const char *path)
{
    const char *slash = strchr(path, '/');
    char *dir = mg_sprintf("%s/chosen-elsewhere", megler_data_dir()), *file;
    mg_path_mkdirs(dir);
    file = mg_sprintf("%s/%.*s", dir, slash ? (int)(slash - path) : (int)strlen(path), path);
    free(dir);
    return file;
}
static MEGLER_CB void *saved_open(void *user, const char *path, int flags, int kind, int *err)
{
    char *file = saved_path(path);
    void *h = mg_host_open_handle(file, flags, kind, err);
    (void)user;
    free(file);
    return h;
}
static MEGLER_CB bool saved_remove(void *user, const char *path, int *err)
{
    char *file = saved_path(path);
    bool ok = mg_path_remove(file, err);
    (void)user;
    free(file);
    return ok;
}
static char g_share_heard[1024];
static MEGLER_CB bool system_share(void *user, const megler_share *w)
{
    size_t n = strlen(g_share_heard);
    int i;
    (void)user;
    n += (size_t)snprintf(g_share_heard + n, sizeof(g_share_heard) - n, "%s|%s", w->text ? w->text : "-", w->subject ? w->subject : "-");
    for (i = 0; i < w->file_count && n < sizeof(g_share_heard) - 80; i++) {
        size_t len = 0;
        u8 *data = (u8 *)mg_file_read_all(w->files[i], &len);
        const char *name = strrchr(w->files[i], '/');
        n += (size_t)snprintf(g_share_heard + n, sizeof(g_share_heard) - n, "|%s %s", name ? name + 1 : w->files[i],
                              data && len == 5 && !memcmp(data, "noted", 5) ? "noted" : data && len > 8 && !memcmp(data + 1, "PNG", 3) ? "a picture" : "something else");
        free(data);
    }
    mg_strlcpy(g_share_heard + n, ";", sizeof(g_share_heard) - n);
    return true;
}

/* And a file of the app's opened with the phone's own app of its kind (megler_system_host.open_file): its name, what it begins with, and whether it is the shared
   storage's own file and no copy. */
static char g_open_heard[512];
static MEGLER_CB bool system_open_file(void *user, const char *host_path)
{
    const size_t n = strlen(g_open_heard);
    const char *name = strrchr(host_path, '/');
    size_t len = 0;
    u8 *data = (u8 *)mg_file_read_all(host_path, &len);
    (void)user;
    if (data && (strstr(host_path, ".ics") || strstr(host_path, ".vcf"))) {
        /* (An event or a contact handed on as a file: its lines, but for those that are of this moment.) */
        char *text = mg_sprintf("%.*s", (int)len, (const char *)data), *line, *end;
        for (line = text; *line; line = end) {
            end = strstr(line, "\r\n");
            if (end) *end = 0, end += 2;
            else end = line + strlen(line);
            if (strncmp(line, "UID:", 4) && strncmp(line, "DTSTAMP:", 8)) mg_info("test: a file's line: %s", line);
        }
        free(text);
        free(data);
        return true;
    }
    snprintf(g_open_heard + n, sizeof(g_open_heard) - n, "%s %s%s;", name ? name + 1 : host_path,
             data && len == 5 && !memcmp(data, "noted", 5) ? "noted" : data && len > 8 && !memcmp(data + 1, "PNG", 3) ? "a picture" : "something else",
             strstr(host_path, "megler-picked") ? "" : ", itself");
    free(data);
    return true;
}

/* What the phone's own apps are asked to open (megler_system_host.open_url), whole: the core's log has a web page's site and the scheme of any other address. The
   phone has the apps that Windows brings and no other -- and none for its contacts where the pickers app runs, whose contact goes on as a file. */
static MEGLER_CB void system_open_url(void *user, const char *uri)
{
    (void)user;
    mg_info("test: opened %s", uri);
}
/* The battery read anew, as an app asks for what goes into it (megler_system_host.look_at_battery): 3 mA more go out of it each time, where it is measured. */
static MEGLER_CB void system_look_at_battery(void *user)
{
    mg_battery b;
    (void)user;
    mg_battery_read(&b);
    if (!b.has_current) return;
    b.current_ua -= 3000;
    mg_battery_set(&b);
}
static MEGLER_CB bool system_can_open(void *user, const char *uri)
{
    static const char *const has[] = { "ms-people:", "ms-clock:", "ms-photos:", "ms-settings", "outlookcal:", "calculator:", "bingmaps:", "mswindowsmusic:", "msnweather:" };
    int i;
    (void)user;
    for (i = g_pickers_app ? 1 : 0; i < (int)MG_COUNT(has); i++)
        if (!strncmp(uri, has[i], strlen(has[i]))) return true;
    return false;
}
/* And its calendar's page for a new event (megler_system_host.add_event); there is none for the pickers app. */
static MEGLER_CB bool system_add_event(void *user, const megler_event *e)
{
    (void)user;
    if (g_pickers_app) return false;
    mg_info("test: an event: %s, at %s, %s, %lld to %lld%s, %s", e->title ? e->title : "-", e->place ? e->place : "-", e->notes ? e->notes : "-", (long long)e->begin,
            (long long)e->end, e->all_day ? ", whole days" : "", e->rule ? e->rule : "once");
    return true;
}

/* And a picture for the phone's background or its lock screen (megler_system_host.set_wallpaper): which, and what kind of a file. */
static char g_paper_heard[256];
static MEGLER_CB int system_set_wallpaper(void *user, const char *host_path, int which)
{
    const size_t n = strlen(g_paper_heard);
    size_t len = 0;
    u8 *data;
    (void)user;
    if (!host_path) return 3;
    data = (u8 *)mg_file_read_all(host_path, &len);
    snprintf(g_paper_heard + n, sizeof(g_paper_heard) - n, "%d %s;", which, data && len > 8 && !memcmp(data + 1, "PNG", 3) ? "png" : data && len > 8 && data[0] == 0xFF && data[1] == 0xD8 ? "jpeg" : "nothing");
    free(data);
    return which;
}

/* And a sound for the phone's tones (megler_system_host.save_tone): its file, its name and its size. The phone of the test keeps an MP3, and no other. */
static char g_tone_heard[256];
static MEGLER_CB int system_save_tone(void *user, const char *host_path, const char *name)
{
    const size_t n = strlen(g_tone_heard);
    const char *base = host_path, *p;
    size_t len = 0;
    char *data;
    (void)user;
    if (!host_path) return MEGLER_TONE_KEPT;
    for (p = host_path; *p; p++)
        if (*p == '/' || *p == '\\') base = p + 1;
    data = mg_file_read_all(host_path, &len);
    snprintf(g_tone_heard + n, sizeof(g_tone_heard) - n, "%s \"%s\" %u;", base, name ? name : "-", data ? (unsigned)len : 0);
    free(data);
    return strstr(host_path, ".mp3") ? MEGLER_TONE_KEPT : MEGLER_TONE_UNFIT;
}

static MG_HOSTCB void pick_answer(void *arg)
{
    pick_job *job = (pick_job *)arg;
    const char *script = job->number < (int)MG_COUNT(g_pick_script) ? g_pick_script[job->number] : "-";
    const char *names[4];
    char copy[200], *word, *space;
    int n = 0;
    bool hides = g_pickers_app && job->number == 0;
    if (hides) {
        /* The picker comes up over the app: its window hidden, as Windows 10 Mobile's picker hides it -- and the phone turned
           meanwhile, the app's surface with it, so that the activity that asked is made again before its answer comes. */
        mg_sleep_ns(50000000ull);
        megler_set_paused(true);
        mg_sleep_ns(100000000ull);
        megler_set_surface(g_screen_h, g_screen_w, g_screen_dpi, 1);
    }
    mg_sleep_ns(200000000ull);
    mg_strlcpy(copy, script, sizeof(copy));
    if (!strcmp(script, "save:") || !strcmp(script, "apart:")) {
        /* A file the app makes, empty when the answer comes, by the name the app proposed: in the shared storage's Documents, or anywhere else. */
        const bool apart = script[0] == 'a';
        char *path = apart ? saved_path("{word-1}/") : NULL, *guest = apart ? NULL : mg_sprintf("/sdcard/Documents/%s", job->name);
        if (guest) path = mg_fs_host_path(guest);
        if (path && mg_file_write_all(path, "", 0)) {
            names[0] = apart ? job->name : guest + sizeof("/sdcard/") - 1;
            names[1] = "{word-1}";
            megler_pick_done(job->id, MEGLER_PICK_OK, apart ? 2 : 1, names);
        } else {
            megler_pick_done(job->id, MEGLER_PICK_FAILED, 0, NULL);
        }
        free(path);
        free(guest);
        free(job);
        return;
    }
    for (word = copy; strcmp(script, "-") && word && *word && n < 4; word = space ? space + 1 : NULL) {
        space = strchr(word, ' ');
        if (space) *space = 0;
        if (!strncmp(word, "dir:", 4)) {
            /* A folder the user picked (MEGLER_PICK_FOLDER): made in the app's shared storage, and its path there the answer. */
            char *guest = mg_sprintf("/sdcard/%s", word + 4), *host = mg_fs_host_path(guest);
            if (host && mg_path_mkdirs(host)) names[n++] = word + 4;
            free(guest);
            free(host);
        } else if (write_pick_file(job->folder, word)) {
            names[n++] = word;
        }
    }
    megler_pick_done(job->id, strcmp(script, "-") ? MEGLER_PICK_OK : MEGLER_PICK_CANCELED, n, names);
    if (hides) {
        /* The window back a moment after the picker's answer, which waits for it. */
        mg_sleep_ns(300000000ull);
        megler_set_paused(false);
    }
    free(job);
}

static MEGLER_CB bool system_pick(void *user, const megler_pick_request *r)
{
    pick_job *job;
    char types[200];
    size_t n = strlen(g_pick_heard), i;
    mg_thread *t;
    (void)user;
    mg_strlcpy(types, r->types, sizeof(types));
    for (i = 0; types[i]; i++)
        if (types[i] == '\n') types[i] = types[i + 1] ? ',' : 0;
    snprintf(g_pick_heard + n, sizeof(g_pick_heard) - n, "%d %s %c%d s%d d%d q%d%s%s;", r->kind, types, r->multiple ? 'm' : 'o', r->max, r->start,
             r->duration_s, r->quality, r->initial && r->initial[0] ? " i" : "", r->initial ? r->initial : "");
    job = (pick_job *)calloc(1, sizeof(*job));
    if (!job) return false;
    job->id = r->id;
    job->number = (int)mg_atomic_add(&g_picks, 1) - 1;
    mg_strlcpy(job->folder, r->folder, sizeof(job->folder));
    mg_strlcpy(job->name, r->initial ? r->initial : "", sizeof(job->name));
    t = mg_thread_start(pick_answer, job, 0, "test picker");
    if (!t) {
        free(job);
        return false;
    }
    mg_thread_detach(t);
    return true;
}

/*
 * The phone's own folders for the data app (megler_storage_host): one link, /sdcard/Movies, a folder of the data folder's
 * (phone-movies, kept from the first run to the second), handed over by the operating system's plain calls as the storage
 * tests' stand-in does. And Windows' pictures of its files (thumbnail), answered a moment later on a thread of the stand-in's
 * own as the shell answers: a PNG of 48 x 36, green -- as wide as a video's frame, which Windows was not seen to turn, so
 * that the media provider turns it by the video's own quarter turn (the data app's step media-thumbnails). Each asked for is
 * counted in g_pictures_asked.
 */
static char *g_movies_dir;
static volatile i32 g_pictures_asked;

static char *movies_path(int link, const char *rel)
{
    if (link != 0 || !g_movies_dir) return NULL;
    return rel[0] ? mg_sprintf("%s/%s", g_movies_dir, rel) : mg_strdup(g_movies_dir);
}

static MEGLER_CB void *movies_open(void *user, int link, const char *rel, int flags, int kind, int *err)
{
    char *path = movies_path(link, rel);
    void *h;
    (void)user;
    if (!path) {
        *err = MEGLER_STORAGE_NOT_FOUND;
        return NULL;
    }
    h = mg_host_open_handle(path, flags, kind, err);
    free(path);
    return h;
}

static MEGLER_CB bool movies_mkdir(void *user, int link, const char *rel, int *err)
{
    char *path = movies_path(link, rel);
    bool ok = path && mg_path_mkdir(path, err);
    (void)user;
    if (!path) *err = MEGLER_STORAGE_NOT_FOUND;
    free(path);
    return ok;
}

static MEGLER_CB bool movies_remove(void *user, int link, const char *rel, bool dir, int *err)
{
    char *path = movies_path(link, rel);
    bool ok = path && (dir ? mg_path_rmdir(path, err) : mg_path_remove(path, err));
    (void)user;
    if (!path) *err = MEGLER_STORAGE_NOT_FOUND;
    free(path);
    return ok;
}

static MEGLER_CB bool movies_rename(void *user, int from_link, const char *from, int to_link, const char *to, int *err)
{
    char *a = movies_path(from_link, from), *b = movies_path(to_link, to);
    bool ok = a && b && mg_path_rename(a, b, err);
    (void)user;
    if (!a || !b) *err = MEGLER_STORAGE_NOT_FOUND;
    free(a);
    free(b);
    return ok;
}

typedef struct movies_picture {
    char *path;
    megler_storage_thumbnail_done done;
    void *core;
} movies_picture;

typedef struct picture_bytes {
    u8 *data;
    size_t len, cap;
} picture_bytes;

static MEGLER_CB bool picture_bytes_add(void *sink, const void *data, size_t size)
{
    picture_bytes *b = (picture_bytes *)sink;
    if (b->len + size > b->cap) {
        size_t cap = (b->len + size) * 2;
        u8 *grown = (u8 *)realloc(b->data, cap);
        if (!grown) return false;
        b->data = grown;
        b->cap = cap;
    }
    memcpy(b->data + b->len, data, size);
    b->len += size;
    return true;
}

static MG_HOSTCB void movies_picture_run(void *arg)
{
    movies_picture *p = (movies_picture *)arg;
    mg_stat st;
    mg_sleep_ns(30000000ull);
    if (!mg_path_stat(p->path, &st, NULL) || st.is_dir) {
        p->done(p->core, MEGLER_STORAGE_NOT_FOUND, NULL, 0);
    } else {
        u32 px[48 * 36];
        picture_bytes png;
        int i;
        memset(&png, 0, sizeof(png));
        for (i = 0; i < 48 * 36; i++) px[i] = 0xFF00FF00u;
        if (mg_gfx_standin()->image_encode(NULL, px, 48, 36, 48 * 4, MEGLER_GFX_PNG, 100, picture_bytes_add, &png))
            p->done(p->core, MEGLER_STORAGE_OK, png.data, png.len);
        else
            p->done(p->core, MEGLER_STORAGE_FAILED, NULL, 0);
        free(png.data);
    }
    free(p->path);
    free(p);
}

static MEGLER_CB bool movies_thumbnail(void *user, int link, const char *rel, int size, int mode, megler_storage_thumbnail_done done, void *core)
{
    char *path = movies_path(link, rel);
    movies_picture *p;
    mg_thread *t;
    (void)user;
    (void)size;
    (void)mode;
    if (!path) return false;
    p = (movies_picture *)mg_alloc(sizeof(*p));
    p->path = path;
    p->done = done;
    p->core = core;
    mg_atomic_add(&g_pictures_asked, 1);
    t = mg_thread_start(movies_picture_run, p, 0, "test-picture");
    if (!t) {
        free(p->path);
        free(p);
        return false;
    }
    mg_thread_detach(t);
    return true;
}

static megler_storage_host data_storage(void)
{
    static const megler_storage_link movies[] = { { "Movies", true } };
    megler_storage_host h;
    memset(&h, 0, sizeof(h));
    free(g_movies_dir);
    g_movies_dir = mg_sprintf("%s/phone-movies", megler_data_dir());
    mg_path_mkdirs(g_movies_dir);
    h.links = movies;
    h.link_count = 1;
    h.open = movies_open;
    h.make_folder = movies_mkdir;
    h.remove = movies_remove;
    h.rename = movies_rename;
    h.thumbnail = movies_thumbnail;
    return h;
}

/*
 * The phone's check of its user (megler_biometric_host), for the data app's step biometric: ready; it verifies the user
 * when its message has "Sign in" in it, else the user says no. What it was asked is said in g_bio_heard, the message's
 * lines joined by '|'.
 */
static char g_bio_heard[256];

static MEGLER_CB int bio_available(void *user)
{
    (void)user;
    return MEGLER_BIOMETRIC_READY;
}

static MEGLER_CB int bio_verify(void *user, const char *message)
{
    size_t n = strlen(g_bio_heard), i;
    (void)user;
    snprintf(g_bio_heard + n, sizeof(g_bio_heard) - n, "verify %s;", message);
    for (i = n; g_bio_heard[i]; i++)
        if (g_bio_heard[i] == '\n') g_bio_heard[i] = '|';
    return strstr(message, "Sign in") ? MEGLER_BIOMETRIC_VERIFIED : MEGLER_BIOMETRIC_CANCELED;
}

/*
 * The user's answers to the permission groups the app asks for (megler_system_host.permission), as the shell keeps them: in a
 * file of the data folder, so that the data app's second run finds what its first left. For the data app the user lets it
 * have every group but the camera, which is refused each time it is asked, the second time for good; and the contacts,
 * which the shell would grant with no one asked (it has nothing behind them), the user refused in the app's App
 * Permissions: denied for good, never to be asked. Every other app has every group granted, as before there were
 * questions. What was asked is said in g_permissions_asked, each group followed by ';'.
 */
static bool g_data_app;
static char g_permissions_asked[256];
/*
 * Google Play services' own use of the location ("gms_location"): one answer of the user's for every app, which nobody has
 * given when an app starts. Asked, the user takes a moment and allows it -- or, with the script `deny`, refuses it for good.
 * g_gms_asked counts the questions.
 */
static int g_gms_location = MEGLER_PERMISSION_UNDECIDED, g_gms_asked;

static int permission_in(char *path, const char *group, int state)
{
    char *text, *at;
    size_t size = 0, glen = strlen(group);
    text = (char *)mg_file_read_all(path, &size);
    free(path);
    if (!text) return state;
    text = (char *)realloc(text, size + 1);
    if (!text) return state;
    text[size] = 0;
    /* "group=state" lines; the last one of a group counts. */
    for (at = text; (at = strstr(at, group)) != NULL; at += glen)
        if ((at == text || at[-1] == '\n') && at[glen] == '=') state = atoi(at + glen + 1);
    free(text);
    return state;
}

/* The shell's file, and the data app's own of that name over it: how its step "recording-refused" has the user change their mind. */
static int permission_kept(const char *group)
{
    const int state = permission_in(mg_sprintf("%s/test-permissions.txt", megler_data_dir()), group, MEGLER_PERMISSION_UNDECIDED);
    return permission_in(mg_sprintf("%s/apps/megler.test.data/data/test-permissions.txt", megler_data_dir()), group, state);
}

/* A computer asks to debug the app over adb (docs/ADB.md), where the data folder's apps folder has USB debugging on: the
   test's user allows it always, as the shell's Always allow. */
static MEGLER_CB int system_adb_key(void *user, const char *fingerprint, const char *comment)
{
    (void)user;
    mg_info("test: a computer asks to debug over adb, %s (%s): allowed always", fingerprint, comment);
    return 2;
}

static MEGLER_CB int system_permission(void *user, const char *group, bool ask)
{
    int state;
    (void)user;
    if (!strcmp(group, "gms_location")) {
        if (ask && g_gms_location == MEGLER_PERMISSION_UNDECIDED) {
            g_gms_asked++;
            mg_sleep_ns(300000000ull);
            g_gms_location = g_script_count && !strcmp(g_script[0], "deny") ? MEGLER_PERMISSION_DENIED_FIXED : MEGLER_PERMISSION_GRANTED;
        }
        return g_gms_location;
    }
    if (!g_data_app) {
        /* (Every other app is let have what it asks for; what was asked of the user is noted all the same: gms-host's Google
           Location Accuracy, which no app has an answer kept for until the user is asked.) */
        if (!strcmp(group, "location_accuracy") && !ask) return MEGLER_PERMISSION_UNDECIDED;
        /* MG_JAVA_ASK: a group the user has not been asked about yet, and allows once asked (tools/gms-process-apps.sh), after MG_JAVA_ASK_MS milliseconds: a user who does not answer. */
        {
            static volatile bool asked;
            const char *undecided = getenv("MG_JAVA_ASK");
            if (undecided && !strcmp(undecided, group)) {
                const char *ms = getenv("MG_JAVA_ASK_MS");
                if (ask && !asked && ms) mg_sleep_ns((u64)atoi(ms) * 1000000ull);
                if (!(asked |= ask)) return MEGLER_PERMISSION_UNDECIDED;
            }
        }
        if (ask) {
            size_t n = strlen(g_permissions_asked);
            snprintf(g_permissions_asked + n, sizeof(g_permissions_asked) - n, "%s;", group);
        }
        return MEGLER_PERMISSION_GRANTED;
    }
    if (!strcmp(group, "contacts")) {
        if (ask) {
            size_t n = strlen(g_permissions_asked);
            snprintf(g_permissions_asked + n, sizeof(g_permissions_asked) - n, "%s;", group);
        }
        return MEGLER_PERMISSION_DENIED_FIXED;
    }
    state = permission_kept(group);
    /* (The microphone was let have in a run before all of these: the step "recording-refused" says otherwise for a while.) */
    if (!strcmp(group, "microphone") && state == MEGLER_PERMISSION_UNDECIDED) state = MEGLER_PERMISSION_GRANTED;
    if (ask && state != MEGLER_PERMISSION_GRANTED && state != MEGLER_PERMISSION_DENIED_FIXED) {
        char *path = mg_sprintf("%s/test-permissions.txt", megler_data_dir());
        FILE *f;
        size_t n = strlen(g_permissions_asked);
        snprintf(g_permissions_asked + n, sizeof(g_permissions_asked) - n, "%s;", group);
        state = strcmp(group, "camera") ? MEGLER_PERMISSION_GRANTED : state == MEGLER_PERMISSION_DENIED ? MEGLER_PERMISSION_DENIED_FIXED : MEGLER_PERMISSION_DENIED;
        f = fopen(path, "ab");
        if (f) {
            fprintf(f, "%s=%d\n", group, state);
            fclose(f);
        }
        free(path);
    }
    return state;
}

/* megler_back_answered's: how often it was told, what the last time, and how long after `from`. */
typedef struct back_heard {
    int times, verdict;
    u64 from;
    int after_ms;
} back_heard;
static void heard_back(int verdict, void *user)
{
    back_heard *h = (back_heard *)user;
    h->times++;
    h->verdict = verdict;
    h->after_ms = (int)((mg_time_monotonic_ns() - h->from) / 1000000ull);
}

/* The app went to the back by itself (megler_system_host.to_back; webview's run "tab", whose shell is as BlackBerry 10's). */
static MEGLER_CB void system_to_back(void *user)
{
    (void)user;
    mg_info("shell: the app's window put away");
}

/* The phone's vibration (megler_system_host.vibrate_at), a line for each time it is asked (the data app's step "vibration"). */
static MEGLER_CB int system_vibrate_at(void *user, int ms, int strength)
{
    (void)user;
    if (ms >= 0 && strength > 0) mg_info("shell: vibrate %d at %d", ms, strength);
    else if (ms >= 0) mg_info("shell: vibrate %d", ms);
    return 1;
}

/* The mouse pointer's shape (megler_system_host.pointer), a line for each change (the data app's page "pointer"). */
static MEGLER_CB void system_pointer(void *user, int shape)
{
    (void)user;
    mg_info("shell: pointer %d", shape);
}

/*
 * The shell's part in one app starting another's activity: what is heard is the package and the activity's class. The request
 * may carry more after the class -- '~' and the name of the file the app wrote the whole intent into (megler.PhoneApps) --
 * which the shell hands on as it is: the latest request is kept whole in the data folder's launch-request.txt, for a run of
 * that other app to be started with (MG_JAVA_START_ACTIVITY=@<that file>: the crossapp and plugin test apps).
 */
static MEGLER_CB bool system_launch(void *user, const char *package, const char *activity)
{
    char t[420];
    const char *more = activity ? strchr(activity, '~') : NULL;
    (void)user;
    snprintf(t, sizeof(t), "launch=%s/%.*s;", package, activity ? (int)(more ? (size_t)(more - activity) : strlen(activity)) : 1, activity ? activity : "-");
    if (!strcmp(package, "com.example.browser") || !strcmp(package, "com.example.maps")) {
        mg_lock_acquire(&g_system_lock);
        if (strlen(g_links_heard) + strlen(t) + 1 < sizeof(g_links_heard)) strcat(g_links_heard, t);
        mg_lock_release(&g_system_lock);
        return true;
    }
    system_heard(t);
    if (activity) {
        char *path = mg_sprintf("%s/launch-request.txt", megler_data_dir());
        mg_file_write_all(path, activity, strlen(activity));
        free(path);
    }
    return true;
}

/*
 * megler_system_host.background_app: the Play Store started out of sight for the licensing client (megler.PlayLicensing) or
 * Play Feature Delivery's (megler.PlaySplits), heard as "background=<package>/<request>;" and its end as
 * "background-end=<package>/<request>;"; the start open, but refused in the licensing client's run `refused` (Windows could
 * not start the Play Store's package), and lost 20 s after it in the feature client's runs with no Play Store to take it. An app
 * run by --java app with MG_JAVA_BACKGROUND=refused is told that whatever it started did not take its request
 * (tools/gms-process-apps.sh gone); and with MG_JAVA_BACKGROUND=<folder> a script plays Windows' part (asleep): "state" in it
 * says how the start stands (MEGLER_BACKGROUND_...), and "start" is written with the request at each start.
 */
static u64 g_background_at;
static int background_by_script(const char *folder, const char *request, int what)
{
    char path[420], *said;
    size_t size = 0;
    int state;
    snprintf(path, sizeof(path), "%s/%s", folder, what == MEGLER_BACKGROUND_START ? "start" : "state");
    if (what == MEGLER_BACKGROUND_END) return 0;
    if (what == MEGLER_BACKGROUND_START) return mg_file_write_all(path, request, strlen(request)) ? 1 : 0;
    said = (char *)mg_file_read_all(path, &size);
    state = said && size ? atoi(said) : 0;
    free(said);
    return state;
}
static MEGLER_CB int system_background(void *user, const char *package, const char *request, int what)
{
    char t[420];
    const char *by = getenv("MG_JAVA_BACKGROUND");
    (void)user;
    if (by && strchr(by, '/')) return background_by_script(by, request, what);
    if (what == MEGLER_BACKGROUND_STATE) {
        /* (Play Feature Delivery's runs with no Play Store to take the request, 1 and 4: Windows could not start it, as an
           OpenAsync says that waited for a process it could not start -- here 20 s after the start.) */
        if (g_play_client && (g_play_phase == 1 || g_play_phase == 4))
            return mg_time_monotonic_ns() - g_background_at < 20000000000ull ? MEGLER_BACKGROUND_OPENING : MEGLER_BACKGROUND_FAILED;
        if (by && !strcmp(by, "refused")) return MEGLER_BACKGROUND_FAILED;
        return MEGLER_BACKGROUND_OPEN;
    }
    if (what == MEGLER_BACKGROUND_START) g_background_at = mg_time_monotonic_ns();
    snprintf(t, sizeof(t), "%s=%s/%s;", what == MEGLER_BACKGROUND_START ? "background" : "background-end", package, request);
    system_heard(t);
    return what == MEGLER_BACKGROUND_START && !g_lvl_refused ? 1 : 0;
}

/* The value of a string (or a number) of an APK's report (megler_apk_report) by its key, "" for none. */
static void report_value(const char *report, const char *key, char *out, size_t size)
{
    char find[48];
    const char *at;
    size_t n = 0;
    out[0] = 0;
    snprintf(find, sizeof(find), "\"%s\":", key);
    at = report ? strstr(report, find) : NULL;
    if (!at) return;
    at += strlen(find);
    if (*at == '"') {
        for (at++; *at && *at != '"' && n + 1 < size; at++) {
            if (*at == '\\' && at[1]) at++;
            out[n++] = *at;
        }
    } else {
        while (*at && *at != ',' && *at != '}' && n + 1 < size) out[n++] = *at++;
    }
    out[n] = 0;
}

/*
 * MG_JAVA_OTHER_APKS: further apps the phone has, the paths of their APKs with ':' between them. Each is listed and described
 * in the apps folder as the shell does it (library/PhoneAppsList.cpp): its line in apps.txt, its activities
 * (megler_apk_describe_activities) and where its APK is (source.txt), so that the app run finds it installed and can read
 * its APK at /data/app/<package>-1/base.apk: the crossapp test app with the plugin one, Total Commander with its plug-ins.
 */
static void other_apks(const char *dir, FILE *list)
{
    const char *all = getenv("MG_JAVA_OTHER_APKS");
    while (all && *all) {
        const char *end = strchr(all, ':');
        size_t n = end ? (size_t)(end - all) : strlen(all);
        char *apk = mg_sprintf("%.*s", (int)n, all), *report = megler_apk_report(apk);
        char package[128], activity[160], label[96], version[48], code[24];
        mg_stat st;
        report_value(report, "package", package, sizeof(package));
        report_value(report, "activity", activity, sizeof(activity));
        report_value(report, "label", label, sizeof(label));
        report_value(report, "versionName", version, sizeof(version));
        report_value(report, "versionCode", code, sizeof(code));
        if (package[0] && mg_path_stat(apk, &st, NULL)) {
            char *own = mg_sprintf("%s/%s", dir, package), *path = mg_sprintf("%s/source.txt", own);
            char *source = mg_sprintf("description 6\n%s\n%llu\n%s\n", apk, (unsigned long long)st.size, code[0] ? code : "0");
            const bool described = megler_apk_describe_activities(apk, NULL, own);
            fprintf(list, "%s\t%s\t%s\t%s\t%s\n", package, activity, label[0] ? label : package, version, code[0] ? code : "0");
            mg_file_write_all(path, source, strlen(source));
            say("  another app the phone has: %s (%s), %s", package, apk, described ? "described" : "NOT described");
            free(source);
            free(path);
            free(own);
        } else {
            say("  (MG_JAVA_OTHER_APKS: %s is not an APK that can be read)", apk);
        }
        megler_free(report);
        free(apk);
        all = end ? end + 1 : NULL;
    }
}

/*
 * The apps folder the data app is given (megler_run_config.apps_dir): one other app, with an icon of 2 x 2, and its activities
 * as the shell describes them (megler_apk_describe_activities): Main, its launcher entry; Settings, which makes shortcuts,
 * with a label and an icon of 3 x 3 of its own; Hidden, not exported; and Second, an alias of Main, another launcher entry.
 */
/*
 * The Play Store's services another app may bind, as the shell describes them (megler_apk_describe_activities:
 * <package>/services.json in the apps folder), on Play Feature Delivery's client's phone: its licensing service, under the
 * permission the Play Store's has (megler.PlayLicensing refuses the bind of an app that does not ask for it).
 */
static void play_store_services(const char *dir)
{
    static const char services[] =
        "{\"package\":\"com.android.vending\",\"services\":[{\"name\":\"com.google.android.finsky.services.LicensingService\","
        "\"permission\":\"com.android.vending.CHECK_LICENSE\",\"filters\":[{\"id\":1,\"actions\":[\"com.android.vending.licensing.ILicensingService\"],"
        "\"categories\":[],\"schemes\":[],\"hosts\":[],\"types\":[]}]}]}";
    char *own = mg_sprintf("%s/com.android.vending", dir), *path = mg_sprintf("%s/services.json", own);
    mg_path_mkdirs(own);
    mg_file_write_all(path, services, sizeof(services) - 1);
    free(path);
    free(own);
}

static const char *phone_apps_fixture(void)
{
    static const unsigned char png[] = {
        0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x02, 0x00, 0x00,
        0x00, 0x02, 0x08, 0x06, 0x00, 0x00, 0x00, 0x72, 0xb6, 0x0d, 0x24, 0x00, 0x00, 0x00, 0x14, 0x49, 0x44, 0x41, 0x54, 0x78, 0xda, 0x63,
        0x34, 0x4e, 0x9b, 0xf9, 0x9f, 0x81, 0x81, 0x81, 0x81, 0x89, 0x01, 0x0a, 0x00, 0x20, 0xe2, 0x02, 0x35, 0x31, 0xce, 0xf5, 0x2d, 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82
    };
    static char *dir;
    char *path;
    FILE *f;
    if (dir) return dir;
    dir = mg_sprintf("%s/phone-apps", megler_data_dir());
    mg_path_mkdirs(dir);
    path = mg_sprintf("%s/apps.txt", dir);
    f = fopen(path, "wb");
    if (f) {
        fputs("com.example.other\tcom.example.other.Main\tOther\t1.0\t3\n", f);
        /* A browser and a maps app, for the data app's links (links_requests). */
        fputs("com.example.browser\tcom.example.browser.Main\tExample Browser\t1.0\t1\n", f);
        fputs("com.example.maps\tcom.example.maps.Main\tExample Maps\t1.0\t1\n", f);
        /* The other of Play Feature Delivery's two apps (run_playclient): the Play Store on the client's phone, unless the run
           is of a phone without one; the client on the Play Store's. */
        if (g_play_client && !g_play_no_store) {
            fputs("com.android.vending\tmegler.test.playstore.Main\tPlay Store\t1.0\t1\n", f);
            play_store_services(dir);
        }
        if (g_play_store && !g_lvl_store) fputs(PLAY_CLIENT "\t" PLAY_CLIENT ".Main\tPlay client\t1.0\t1\n", f);
        other_apks(dir, f);
        fclose(f);
    }
    free(path);
    /* (What Megler told of an APK on an earlier run is old news.) */
    path = mg_sprintf("%s/installs/com.example.store.apk.txt", dir);
    remove(path);
    free(path);
    path = mg_sprintf("%s/installs/com.example.other.uninstall.txt", dir);
    remove(path);
    free(path);
    path = mg_sprintf("%s/com.example.other.png", dir);
    f = fopen(path, "wb");
    if (f) {
        fwrite(png, 1, sizeof(png), f);
        fclose(f);
    }
    free(path);
    {
        static const unsigned char png3[] = {
            0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x03, 0x00, 0x00,
            0x00, 0x03, 0x08, 0x06, 0x00, 0x00, 0x00, 0x56, 0x28, 0xb5, 0xbf, 0x00, 0x00, 0x00, 0x11, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9c, 0x63,
            0x50, 0x48, 0x58, 0xf0, 0x1f, 0x86, 0x19, 0x70, 0x72, 0x00, 0x67, 0x94, 0x13, 0x18, 0xea, 0x6e, 0x41, 0xd0, 0x00, 0x00, 0x00, 0x00,
            0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82
        };
        static const char activities[] =
            "{\"package\":\"com.example.other\",\"label\":\"Other\",\"icon\":0,\"category\":0,\"game\":true,\"activities\":["
            "{\"name\":\"com.example.other.Main\",\"label\":\"Other\",\"exported\":true,\"filters\":[{\"id\":1,"
            "\"actions\":[\"android.intent.action.MAIN\"],\"categories\":[\"android.intent.category.LAUNCHER\"],\"schemes\":[],\"hosts\":[],\"types\":[]}]},"
            "{\"name\":\"com.example.other.Settings\",\"label\":\"Other Settings\",\"icon\":2131230721,\"exported\":true,\"filters\":[{\"id\":1,"
            "\"actions\":[\"android.intent.action.CREATE_SHORTCUT\"],\"categories\":[\"android.intent.category.DEFAULT\"],\"schemes\":[],\"hosts\":[],\"types\":[]}]},"
            "{\"name\":\"com.example.other.Hidden\",\"exported\":false,\"filters\":[]},"
            "{\"name\":\"com.example.other.Second\",\"enabled\":true,\"target\":\"com.example.other.Main\",\"label\":\"Other Second\",\"exported\":true,"
            "\"filters\":[{\"id\":1,\"actions\":[\"android.intent.action.MAIN\"],\"categories\":[\"android.intent.category.LAUNCHER\"],\"schemes\":[],"
            "\"hosts\":[],\"types\":[]}]}],\"certificates\":[\"3003020107\"],\"signature_scheme\":3,"
            /* (its key was replaced: the certificate it had before, and the one in use) */
            "\"certificate_history\":[{\"certificate\":\"3003020105\",\"flags\":3},{\"certificate\":\"3003020107\",\"flags\":31}]}";
        char *own = mg_sprintf("%s/com.example.other", dir);
        mg_path_mkdirs(own);
        path = mg_sprintf("%s/activities.json", own);
        mg_file_write_all(path, activities, sizeof(activities) - 1);
        free(path);
        path = mg_sprintf("%s/7f080001.png", own);
        mg_file_write_all(path, png3, sizeof(png3));
        free(path);
        /* The browser: its filter takes web links of any host. The maps app: geo:, and its site's places, a filter that asks to
           be verified (https://maps.example.org/place/..., which says nothing of it). Both as the shell describes them. */
        {
            static const char launcher[] = "{\"id\":1,\"actions\":[\"android.intent.action.MAIN\"],\"categories\":[\"android.intent.category.LAUNCHER\"],"
                                           "\"schemes\":[],\"hosts\":[],\"types\":[],\"ports\":[],\"paths\":[],\"ssps\":[]}";
            char *browser = mg_sprintf("{\"package\":\"com.example.browser\",\"label\":\"Example Browser\",\"icon\":0,\"activities\":["
                                       "{\"name\":\"com.example.browser.Main\",\"label\":\"Example Browser\",\"exported\":true,\"filters\":[%s,"
                                       "{\"id\":2,\"actions\":[\"android.intent.action.VIEW\"],\"categories\":[\"android.intent.category.DEFAULT\","
                                       "\"android.intent.category.BROWSABLE\"],\"schemes\":[\"http\",\"https\"],\"hosts\":[],\"types\":[],\"ports\":[],"
                                       "\"paths\":[],\"ssps\":[]}]}],\"certificates\":[\"3003020107\"]}", launcher);
            char *maps = mg_sprintf("{\"package\":\"com.example.maps\",\"label\":\"Example Maps\",\"icon\":0,\"activities\":["
                                    "{\"name\":\"com.example.maps.Main\",\"label\":\"Example Maps\",\"exported\":true,\"filters\":[%s,"
                                    "{\"id\":2,\"actions\":[\"android.intent.action.VIEW\"],\"categories\":[\"android.intent.category.DEFAULT\","
                                    "\"android.intent.category.BROWSABLE\"],\"schemes\":[\"geo\"],\"hosts\":[],\"types\":[],\"ports\":[],\"paths\":[],"
                                    "\"ssps\":[]},"
                                    "{\"id\":3,\"actions\":[\"android.intent.action.VIEW\"],\"categories\":[\"android.intent.category.DEFAULT\","
                                    "\"android.intent.category.BROWSABLE\"],\"schemes\":[\"https\"],\"hosts\":[\"maps.example.org\"],\"types\":[],"
                                    "\"ports\":[-1],\"paths\":[{\"kind\":\"prefix\",\"value\":\"/place/\"}],\"ssps\":[],\"autoVerify\":true}]}],"
                                    "\"certificates\":[\"3003020107\"]}", launcher);
            const char *names[2] = { "com.example.browser", "com.example.maps" }, *texts[2] = { browser, maps };
            int k;
            for (k = 0; k < 2; k++) {
                char *app = mg_sprintf("%s/%s", dir, names[k]), *file = mg_sprintf("%s/activities.json", app);
                mg_path_mkdirs(app);
                mg_file_write_all(file, texts[k], strlen(texts[k]));
                free(file);
                free(app);
            }
            free(browser);
            free(maps);
            /* (No default apps from an earlier run: the steps set theirs and take them back. But an app the test's user names,
               mg_tests --java app, keeps the folder's defaults.ini from its last run, as a phone's apps folder keeps it: what
               Android's own Settings set in one run -- the night mode, the font size, the languages -- is the next run's, as
               another process's.) */
            path = mg_sprintf("%s/defaults.ini", dir);
            if (!g_any_app) remove(path);
            /* The data app finds the media volume an older Megler kept for every app, 5 of 15, which kept every app quiet: taken
               out as it first reads the media volume, which is Windows' now (media_volume_changes, stream-volumes). */
            if (g_data_app) mg_file_write_all(path, "volume_music=5\n", 15);
            free(path);
        }
        /* Which APK that is, as the shell writes it beside the description (PhoneAppsList.cpp): the file is where the data
           app finds the other app's APK, /data/app/com.example.other-1/base.apk (phone-apps-source). */
        {
            static const char apk[] = "PK the other app's APK";
            char *file = mg_sprintf("%s/other.apk", dir), *source = mg_sprintf("description 6\n%s\n%u\n3\n", file, (unsigned)(sizeof(apk) - 1));
            mg_file_write_all(file, apk, sizeof(apk) - 1);
            path = mg_sprintf("%s/source.txt", own);
            mg_file_write_all(path, source, strlen(source));
            free(path);
            free(source);
            free(file);
        }
        /* And what it takes, as it measured itself in a package of its own (run/mg_storage_use.h): storage-use-other. */
        if (g_data_app) {
            static const char use[] = "data=20000\r\ncache=300\r\ncode=1022\r\napk=22\r\nprivate-code=1000\r\nprivate-data=20000\r\nprivate-cache=300\r\n"
                                      "time=1700000000000\r\nvolume=0\r\nfolder=C:/another/package\r\n";
            char *there = mg_sprintf("%s/apps/com.example.other", megler_storage_dir());
            mg_path_mkdirs(there);
            path = mg_sprintf("%s/storage.txt", there);
            mg_file_write_all(path, use, sizeof(use) - 1);
            free(path);
            free(there);
        }
        free(own);
    }
    /* Which APK the Play Store's phone has the client installed from: the copy in the library the client's runs are of,
       beside which the Play Store's installer adds a split (megler.Native.addSplit). */
    if (g_play_store && !g_lvl_store) {
        char *own = mg_sprintf("%s/" PLAY_CLIENT, dir), *file = mg_sprintf("%s/library/playclient.apk", megler_data_dir()), *source;
        mg_stat st;
        memset(&st, 0, sizeof(st));
        mg_path_stat(file, &st, NULL);
        source = mg_sprintf("description 2\n%s\n%u\n1\n", file, (unsigned)st.size);
        mg_path_mkdirs(own);
        path = mg_sprintf("%s/source.txt", own);
        mg_file_write_all(path, source, strlen(source));
        free(path);
        free(source);
        free(file);
        free(own);
    }
    return dir;
}

/*
 * Google Play services as the test is given them (MG_JAVA_GMS_APK): an APK, or a bundle of a base and splits (.apks, .xapk),
 * as Play Store installs Google's own -- unpacked as the shell unpacks one into its library, for this screen's density in
 * English and Russian, the folder of its splits then megler_run_config.gms_splits_dir, as the shell gives the splits it
 * copies beside the shared copy of their APK. MG_JAVA_GMS_SPLITS names such a folder for an APK. NULL for none.
 */
static const char *gms_apk(const char **splits_dir)
{
    static char *base, *splits;
    const char *given = getenv("MG_JAVA_GMS_APK");
    size_t n = given ? strlen(given) : 0;
    *splits_dir = getenv("MG_JAVA_GMS_SPLITS");
    if (n < 6 || (strcmp(given + n - 5, ".apks") && strcmp(given + n - 5, ".xapk"))) return given;
    if (!base) {
        char *dir = mg_sprintf("%s/library", megler_data_dir()), *json;
        mg_path_mkdirs(dir);
        base = mg_sprintf("%s/gms.apk", dir);
        splits = mg_sprintf("%s/gms.apk.splits", dir);
        json = megler_bundle_unpack(given, base, splits, g_screen_dpi, "en,ru", NULL, NULL);
        say("Google Play services' bundle unpacked as the shell unpacks one: %s, for %d dpi, in English and Russian", given, g_screen_dpi);
        say("  %s", json ? json : "(nothing)");
        CHECK(json && strstr(json, "\"ok\":true"));
        megler_free(json);
        free(dir);
    }
    *splits_dir = splits;
    return base;
}

/* `procs` started for another app's request (its script's `alias`: run_procs). */
static bool g_procs_alias;

/* A string as megler.Flat writes it: its length and its UTF-8 bytes, -1 for none. */
static size_t flat_str(u8 *out, const char *s)
{
    u32 n = s ? (u32)strlen(s) : 0xFFFFFFFFu;
    out[0] = (u8)(n >> 24); out[1] = (u8)(n >> 16); out[2] = (u8)(n >> 8); out[3] = (u8)n;
    if (s) memcpy(out + 4, s, strlen(s));
    return 4 + (s ? strlen(s) : 0);
}

/*
 * Another app's request for an activity of procs, as the shell hands it over (megler.PhoneApps.start): the request names the
 * activity, Far, and the intent written for it into the services' folder (megler.Flat) names the component it reached,
 * FarAlias, an alias of Far's that names no process, with an extra -- as Gemini's link reaches the Google app's
 * MainAssistantDeeplink, an alias of its GatewayActivity.
 */
static void procs_request(void)
{
    static const u8 head[] = { 0x4D, 0x67, 0x49, 0x46, 0, 0, 0, 1 };
    u8 b[256];
    size_t n = 0;
    char *dir = mg_sprintf("%s/services/data/intents/megler.test.procs", megler_storage_dir()), *path = mg_sprintf("%s/70-1-1", dir);
    memcpy(b, head, sizeof(head));
    n = sizeof(head);
    n += flat_str(b + n, NULL);        /* action, data, type, package */
    n += flat_str(b + n, NULL);
    n += flat_str(b + n, NULL);
    n += flat_str(b + n, NULL);
    n += flat_str(b + n, "megler.test.procs/megler.test.procs.FarAlias");
    b[n++] = 0x10; b[n++] = 0; b[n++] = 0; b[n++] = 0;      /* FLAG_ACTIVITY_NEW_TASK */
    b[n++] = 0; b[n++] = 0; b[n++] = 0; b[n++] = 0;         /* no categories */
    n += flat_str(b + n, NULL);        /* identifier */
    b[n++] = 0;                        /* no selector */
    b[n++] = 0;                        /* no clip data */
    b[n++] = 1;                        /* extras: one string */
    b[n++] = 0; b[n++] = 0; b[n++] = 0; b[n++] = 1;
    n += flat_str(b + n, "via");
    b[n++] = 1;
    n += flat_str(b + n, "alias");
    mg_path_mkdirs(dir);
    CHECK(mg_file_write_all(path, b, n));
    megler_start_activity("megler.test.procs.Far~70-1-1");
    free(path);
    free(dir);
}

/*
 * gms-host's runs "messages" and "boot": Google Play services settled, as on a phone in use -- they have registered it, and a Google
 * account is signed in --, and told of Android's boot today by another app (`told`), or never (run_gms_host).
 */
static void gms_settled(const char *apk, bool told)
{
    static const char registered[] = "s android_id 123\n", accounts[] = "{\"accounts\":[{\"name\":\"someone@example.com\",\"type\":\"com.google\"}]}";
    char *dirs[3] = { mg_sprintf("%s/services/data/com.google.android.gms/shared_prefs", megler_storage_dir()),
                      mg_sprintf("%s/services/data/accounts", megler_storage_dir()), mg_sprintf("%s/flags", megler_data_dir()) };
    char *files[3] = { mg_sprintf("%s/Checkin.xml", dirs[0]), mg_sprintf("%s/accounts.json", dirs[1]), mg_sprintf("%s/gms-boot-later", dirs[2]) };
    int i;
    for (i = 0; i < 3; i++) mg_path_mkdirs(dirs[i]);
    CHECK(mg_file_write_all(files[0], registered, sizeof(registered) - 1) && mg_file_write_all(files[1], accounts, sizeof(accounts) - 1) && mg_file_write_all(files[2], "", 0));
    for (i = 0; i < 3; i++) {
        free(files[i]);
        free(dirs[i]);
    }
    if (told) mg_run_services_boot_done(megler_storage_dir(), apk);
}

/*
 * An app begun before its shell's window is laid out (megler_app_waits): on a screen taken to lie down, and told once the framework is up, has
 * read that one and waits, the one it is to have. Not a line of the app's own comes before that.
 */
static bool g_begin_early;
static mg_thread *g_early;
static int g_early_at = -1;
static MG_HOSTCB void let_go(void *arg)
{
    int tries;
    (void)arg;
    /* (By what it does, not by a clock: under a loaded emulator the framework took two seconds to come so far, and nothing was waited for.) */
    for (tries = 0; tries < 12000 && !mg_run_waits_for_shell(); tries++) mg_sleep_ns(10000000ull);
    CHECK(tries < 12000);
    mg_sleep_ns(300000000ull);
    CHECK(find_line("I/HelloTest:", 0) < 0);
    megler_set_surface(g_screen_w, g_screen_h, g_screen_dpi, 0);
    mg_lock_acquire(&g_log_lock);
    g_early_at = g_nlines;
    mg_lock_release(&g_log_lock);
    megler_app_goes(NULL);
}

static int g_ended_unseen;                     /* what the shell says of how the app ended before (megler_run_config.ended_unseen; `kept`) */

static bool start(const char *apk, const char *android_root)
{
    static megler_run_config cfg;
    g_android_root = android_root;
    memset(&cfg, 0, sizeof(cfg));
    cfg.apk_path = apk;
    cfg.ended_unseen = g_ended_unseen;
    cfg.gms_apk_path = gms_apk(&cfg.gms_splits_dir);
    if (g_script_count && (!strcmp(g_script[0], "messages") || !strcmp(g_script[0], "boot"))) gms_settled(cfg.gms_apk_path, g_script[0][0] == 'm');
    cfg.gsf_apk_path = getenv("MG_JAVA_GSF_APK");
    /* (A phone with a SIM in it: "<operator>,<MCC and MNC>".) */
    if (g_any_app && getenv("MG_JAVA_SIM") && *getenv("MG_JAVA_SIM")) {
        static char sim[80];
        megler_cellular c = { .sim_ready = true, .network_type = 10 };
        char *comma;
        snprintf(sim, sizeof(sim), "%s", getenv("MG_JAVA_SIM"));
        if ((comma = strchr(sim, ',')) != NULL) *comma = 0, c.mcc_mnc = comma + 1;
        c.operator_name = sim;
        megler_set_cellular(&c);
    }
    cfg.splits_dir = g_splits_dir;
    cfg.android_root = android_root;
    if (g_webview_app) {
        find_host_fonts();
        cfg.host_fonts = g_fonts_given_count ? g_fonts_given : NULL;
        cfg.host_font_count = g_fonts_given_count;
    }
    /* Unless another is asked for, a small phone at Android's base density: a dp is a pixel, and the layout's numbers can be read off the picture. */
    cfg.width = g_screen_w;
    cfg.height = g_screen_h;
    cfg.density_dpi = g_screen_dpi;
    cfg.on_exit = on_exit_cb;
    cfg.window.present_pixels = present_pixels;
    cfg.window.present_pixels_part = present_pixels_part;
    cfg.gfx = g_shell_gfx ? *g_shell_gfx : *mg_gfx_standin();
    if (g_shell_gfx) {
        cfg.gfx.canvas_new = shell_canvas_new;
        cfg.gfx.canvas_free = shell_canvas_free;
        if (cfg.gfx.canvas_discard) cfg.gfx.canvas_discard = shell_canvas_discard;
    }
    if (g_shell_pdf) {
        cfg.gfx.pdf_open = g_shell_pdf->pdf_open;
        cfg.gfx.pdf_page = g_shell_pdf->pdf_page;
        cfg.gfx.pdf_draw = g_shell_pdf->pdf_draw;
        cfg.gfx.pdf_close = g_shell_pdf->pdf_close;
    }
    cfg.gfx.present = present_canvas;
    cfg.gfx.gl_frame = gl_frame;
    cfg.gfx.gl_place = gl_place;
    if (GL.windows) {
        cfg.gfx.gl_frame = NULL;
        cfg.gfx.gl_window = gl_window;
        cfg.gfx.gl_window_shown = gl_window_shown;
        cfg.gfx.gl_window_gone = gl_window_gone;
    }
    /* With ANGLE itself (MG_JAVA_ANGLE), pictures kept on the graphics processor, as a phone's shell keeps them. */
    if (AT.on) {
        cfg.gfx.texture_frame = angle_texture_frame;
        cfg.gfx.draw_texture = angle_draw_texture;
    } else if (g_gl_app && !GL.refuse) {
        /* And in `gl`, with the stand-in; its second run's shell keeps none. */
        cfg.gfx.texture_frame = standin_texture_frame;
        cfg.gfx.draw_texture = angle_draw_texture;
    } else if (!GL.refuse) {
        /* Else those alone an app's own decoder drew in memory (put_planes, below). */
        cfg.gfx.draw_texture = angle_draw_texture;
    }
    if (getenv("MG_GFX_RECORD") && *getenv("MG_GFX_RECORD")) g_recording = mg_gfx_record_wrap(&cfg.gfx, getenv("MG_GFX_RECORD"));
    cfg.keyboard.show = keyboard_show;
    cfg.keyboard.hide = keyboard_hide;
    memset((void *)&CB, 0, sizeof(CB));
    cfg.keyboard.write_clipboard = clipboard_write;
    cfg.keyboard.read_clipboard = clipboard_read;
    cfg.bars.wanted = bars_wanted;
    cfg.audio.volume = volume_asked;
    /* And the data app's sound goes to an output, which takes it as it is played and says it is heard 120 ms after (step "audio-track-heard"). */
    if (g_data_app) {
        cfg.audio.open = sound_open;
        cfg.audio.write = sound_write;
        cfg.audio.delay = sound_delay;
    }
    g_bars_heard[0] = 0;
    cfg.display.orientation = display_orientation;
    g_orientations_heard[0] = 0;
    cfg.display.brightness = display_brightness;
    g_brightness_heard[0] = 0;
    cfg.display.window_awake = display_window_awake;
    g_window_awake_heard[0] = 0;
    cfg.media_session.state = media_state;
    cfg.media_session.metadata = media_metadata;
    g_media_heard[0] = 0;
    cfg.notifications.allowed = notices_allowed;
    cfg.notifications.show = notices_show;
    cfg.notifications.hide = notices_hide;
    g_nnotices = 0;
    cfg.system.open_url = system_open_url;
    cfg.system.can_open = system_can_open;
    cfg.system.look_at_battery = system_look_at_battery;
    cfg.system.add_event = system_add_event;
    cfg.system.install_apk = system_install;
    /* (The data app's second run has a shell that takes no folder, as Megler's was up to 0.1.0.971 and other shells are.) */
    cfg.system.install_folder = g_data_app && !(g_script_count && !strcmp(g_script[0], "run:2")) ? system_install_folder : NULL;
    cfg.system.launch_app = system_launch;
    cfg.system.uninstall_app = system_uninstall;
    cfg.system.permission = system_permission;
    cfg.system.adb_key = system_adb_key;
    cfg.system.background_app = system_background;
    cfg.system.vibrate_at = system_vibrate_at;
    /* (webview's run "tab": a shell whose browser brings nobody back to an app, as BlackBerry 10's.) */
    cfg.system.web_tabs = g_webview_app && g_script_count && !strcmp(g_script[0], "tab");
    if (cfg.system.web_tabs) cfg.system.to_back = system_to_back;
    cfg.system.pointer = system_pointer;
    /* The phone's picker and camera, answered by the test for the pickers app and the WebView's file input (system_pick); any
       other app has none here. */
    if (g_pickers_app || g_webview_app) cfg.system.pick = system_pick;
    if (g_pickers_app) {
        cfg.system.open_saved = saved_open;
        cfg.system.remove_saved = saved_remove;
        cfg.system.share = system_share;
        cfg.system.open_file = system_open_file;
        cfg.system.set_wallpaper = system_set_wallpaper;
        cfg.system.save_tone = system_save_tone;
    }
    g_pick_heard[0] = g_share_heard[0] = 0;
    g_system_heard[0] = 0;
    g_links_heard[0] = 0;
    g_permissions_asked[0] = 0;
    cfg.apps_dir = phone_apps_fixture();
    /* Decoders for MediaCodec that decode nothing but take samples only as a real one must have them (mg_codec_standin.c). */
    cfg.codec = g_shell_codec ? *g_shell_codec : *mg_codec_standin();
    /* And the pictures an app's own decoder draws in memory, kept as a phone's shell keeps them; `natives`' second run's keeps none. */
    if (!AT.on && !GL.refuse) cfg.codec.put_planes = standin_put_planes;
    /* (The pickers app has them too: the package manager answers a camera app's intents where the device has a camera.) */
    if (g_camera_app || g_pickers_app) cfg.camera = *mg_camera_standin();
    /* The phone in Moscow, the location on (mg_location_standin.c). */
    cfg.location = *mg_location_standin();
    /* Its Wi-Fi on, four networks in range, connected to the first (mg_wifi_standin.c), its scans counted from each start. */
    mg_wifi_standin_reset();
    cfg.wifi = *mg_wifi_standin();
    /* A device with one of each sensor, each reading a known value in Windows' units and signs (mg_sensor_standin.c). */
    cfg.sensors = *mg_sensor_standin();
    /* A Bluetooth LE radio with a MeshCore radio and a beacon in range (mg_bluetooth_standin.c), as it starts: the Bluetooth app's,
       and with MG_JAVA_BLUETOOTH any app's, as a phone with Bluetooth has it (Android's Settings' Bluetooth screens). */
    if (g_bluetooth_app || (g_any_app && getenv("MG_JAVA_BLUETOOTH") && *getenv("MG_JAVA_BLUETOOTH"))) {
        mg_bluetooth_standin_reset();
        cfg.bluetooth = *mg_bluetooth_standin();
        /* (The Bluetooth app's radio says what it is two seconds after it is asked, as a slow Windows does: its step radio-unknown.) */
        if (g_bluetooth_app) mg_bluetooth_standin_slow(2000);
    }
    /* An NFC controller that is on, reads tags and emulates cards, a tag and a reader at hand (mg_nfc_standin.c). */
    if (g_nfc_app) {
        mg_nfc_standin_reset();
        cfg.nfc = *mg_nfc_standin();
    }
    /*
     * A microphone that hears a ramp (mic_start), and a SIM of the country the run's language and region are in, as a
     * phone's is -- the US in the first run (en-US), Russia in the second (ru-RU): the data app's steps microphone,
     * telephony and locale, which takes the SIM's country for the region's.
     */
    cfg.microphone.start = mic_start;
    cfg.microphone.stop = mic_stop;
    g_mic_heard[0] = 0;
    /* And the phone's own Movies, with Windows' pictures of what is in it: the data app's media steps. */
    if (g_data_app) cfg.storage = data_storage();
    /* And a phone that checks its user (bio_verify): the data app's step biometric. */
    cfg.biometric.available = bio_available;
    cfg.biometric.verify = bio_verify;
    g_bio_heard[0] = 0;
    /* And the phone's voices, an English and a Russian one, that speak a tone (mg_speech_standin.c): any app's TextToSpeech, the
       data app's step text-to-speech. */
    cfg.speech = *mg_speech_standin();
    {
        static const megler_cellular us = { true, "Test Operator", "310260", 13, false }, ru = { true, "Test Operator", "25001", 13, false };
        megler_set_cellular(g_script_count && !strcmp(g_script[0], "run:2") ? &ru : &us);
    }
    /* The framework says which window each touch went to when it finds this in the environment: asked for with verbose 2. */
    if (g_verbose >= 2 && mg_bionic_find("setenv")) ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("TL_TOUCH_LOG", "1", 1);
    /* And every window's views with their frames, every three seconds while it lays out: verbose 3. */
    if (g_verbose >= 3 && mg_bionic_find("setenv")) ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("TL_VIEW_DUMP", "1", 1);
    /* MG_JAVA_VD_TRACE=1: every vector drawable an app draws is said in its log, with its tint and filter (android.graphics.drawable.VectorDrawable's TL_VD_TRACE). */
    if (getenv("MG_JAVA_VD_TRACE") && mg_bionic_find("setenv")) ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("TL_VD_TRACE", "1", 1);
    /* MG_TEST_GMS_MAIN_STANDS=1: gms-host asks Google Play services' provider while its main thread stands on a latch (run_gms_host). */
    if (getenv("MG_TEST_GMS_MAIN_STANDS") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_TEST_GMS_MAIN_STANDS", "1", 1);
    /* MG_TEST_GMS_MAIN_BUSY=1: and while its main thread computes for four seconds (run_gms_host). */
    if (getenv("MG_TEST_GMS_MAIN_BUSY") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_TEST_GMS_MAIN_BUSY", "1", 1);
    /* MG_TEST_GMS_AFTER=1: and for the first time once the app has been on the screen for a while (run_gms_host). */
    if (getenv("MG_TEST_GMS_AFTER") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_TEST_GMS_AFTER", "1", 1);
    if (getenv("MG_MICROG_DROIDGUARD_TEST") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_MICROG_DROIDGUARD_TEST", "1", 1);
    if (getenv("MG_MICROG_DROIDGUARD_HANDLE_TEST") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_MICROG_DROIDGUARD_HANDLE_TEST", "1", 1);
    if (getenv("MG_MICROG_POTOKEN_VM_TEST") && mg_bionic_find("setenv"))
        ((int (*)(const char *, const char *, int))mg_bionic_find("setenv"))("MG_MICROG_POTOKEN_VM_TEST", "1", 1);
    say("a Java app through megler_run (%s on the Android root %s)", apk, android_root);
    {
        /* What the shell reads before it starts an app: this is a Java app it can run, and how it asks to be held. */
        char *report = g_splits_dir ? megler_apk_report_splits(apk, g_splits_dir) : megler_apk_report(apk);
        CHECK(report && strstr(report, "\"engine\":\"java\"") && strstr(report, "\"runnable\":true"));
        /* The app whose launcher entries are aliases, the first one disabled: what is started is what the enabled one stands for. */
        if (g_crash_app) CHECK(report && strstr(report, "\"activity\":\"megler.test.crash.First\""));
        if (!g_any_app) CHECK(report && strstr(report, g_portrait ? "\"orientation\":\"portrait\"" : "\"orientation\":\"unspecified\""));
        /*
         * The permissions its manifest asks for, in its order, with the last Android each is asked on; and its receiver of
         * Google Play services' SMS Retriever: what the app's own package declares to Windows is made of them.
         */
        if (g_data_app) {
            CHECK(report && strstr(report, "\"permissions\":[\"android.permission.RECEIVE_SMS\",\"android.permission.READ_SMS\",\"android.permission.READ_PHONE_STATE\","
                                           "\"android.permission.READ_CALL_LOG\",\"android.permission.READ_EXTERNAL_STORAGE\",\"android.permission.WRITE_EXTERNAL_STORAGE\","
                                           "\"android.permission.CAMERA\",\"android.permission.RECORD_AUDIO\",\"android.permission.MODIFY_AUDIO_SETTINGS\",\"android.permission.READ_CONTACTS\",\"android.permission.VIBRATE\"],"
                                           "\"permissionMaxSdk\":[0,0,0,0,0,28,0,0,0,0,0],\"smsRetriever\":true"));
            CHECK(report && !strstr(report, "smsRetrieverInCode"));
            if (report) {
                /* (The names as the shell reads them, for megler_appx_capabilities: the messages, the call history, the camera and the libraries.) */
                static const char *const names[] = { "android.permission.RECEIVE_SMS", "android.permission.READ_EXTERNAL_STORAGE", "android.permission.CAMERA",
                                                     "android.permission.READ_PHONE_STATE" };
                CHECK(mg_appx_capabilities(names, 4, false) == (MG_APPX_CAP_CHAT | MG_APPX_CAP_PICTURES | MG_APPX_CAP_VIDEOS | MG_APPX_CAP_MUSIC |
                                                                 MG_APPX_CAP_WEBCAM | MG_APPX_CAP_CALL_HISTORY));
            }
        }
        /*
         * An app that registers the SMS Retriever's receiver at run time and whose manifest says nothing of it (the microG test
         * app, as a bank's app): found in its code. The other test apps name it nowhere; the data app has it in its manifest.
         */
        if (g_microg_app) CHECK(report && strstr(report, "\"smsRetriever\":true,\"smsRetrieverInCode\":true"));
        else if (!g_data_app && !g_any_app) CHECK(report && !strstr(report, "smsRetriever"));
        megler_free(report);
    }
    {
        /* What another app's launcher is told of this one's activities (megler_apk_describe_activities): each, with its
           filters; for the app whose launcher entries are aliases, each alias with what it stands for, the disabled one so,
           and the label of its first activity, a resource, as the app's strings have it. */
        char *dir = mg_sprintf("%s/activities-described", megler_data_dir()), *path = mg_sprintf("%s/activities.json", dir);
        size_t size = 0;
        u8 *bytes;
        char *json = NULL;
        CHECK(megler_apk_describe_activities(apk, g_splits_dir, dir));
        bytes = mg_file_read_all(path, &size);
        if (bytes && (json = (char *)realloc(bytes, size + 1)) != NULL) json[size] = 0;
        else free(bytes);
        CHECK(json && strstr(json, "\"activities\":[{\"name\":"));
        /* (The test apps are not signed: their certificates are none. A real app's are its own.) */
        if (!g_any_app) CHECK(json && strstr(json, "],\"certificates\":[]}"));
        /* The kind of app it says it is: the crash app a game, both ways, the data app one for work; nothing where it says none. */
        if (g_crash_app) CHECK(json && strstr(json, ",\"category\":0,\"game\":true,\"activities\":["));
        else if (g_data_app) CHECK(json && strstr(json, ",\"category\":7,\"activities\":[") && !strstr(json, "\"game\":"));
        else if (!g_any_app) CHECK(json && !strstr(json, "\"category\":") && !strstr(json, "\"game\":"));
        if (g_crash_app) {
            CHECK(json && strstr(json, "{\"name\":\"megler.test.crash.First\",\"label\":\"Megler Crash\",\"exported\":false,\"filters\":[]}"));
            CHECK(json && strstr(json, "{\"name\":\"megler.test.crash.IconDark\",\"enabled\":false,\"target\":\"megler.test.crash.Second\",\"exported\":true,"));
            CHECK(json && strstr(json, "{\"name\":\"megler.test.crash.IconLight\",\"enabled\":true,\"target\":\"megler.test.crash.First\",\"exported\":true,"
                                       "\"filters\":[{\"id\":1,\"actions\":[\"android.intent.action.MAIN\"],\"categories\":[\"android.intent.category.LAUNCHER\"],"
                                       "\"schemes\":[],\"hosts\":[],\"types\":[],\"ports\":[],\"paths\":[],\"ssps\":[]}]}"));
        }
        /* The data app's filters for links, as Android's IntentFilter has them: a path pattern, a path prefix, a host's port. */
        if (g_data_app) {
            CHECK(json && strstr(json, "\"schemes\":[\"https\"],\"hosts\":[\"github.example\"],\"types\":[],\"ports\":[-1],"
                                       "\"paths\":[{\"kind\":\"glob\",\"value\":\"/.*/.*\"}],\"ssps\":[]}"));
            CHECK(json && strstr(json, "\"hosts\":[\"open\"],\"types\":[],\"ports\":[-1],\"paths\":[{\"kind\":\"prefix\",\"value\":\"/item/\"}]"));
            CHECK(json && strstr(json, "\"schemes\":[\"megler-port\"],\"hosts\":[\"here\"],\"types\":[],\"ports\":[8080],"));
        }
        if (json) say("  activities described: %.200s", json);
        free(json);
        free(path);
        free(dir);
    }
    g_start_ns = mg_time_monotonic_ns();
    /* MG_JAVA_START_ACTIVITY: an activity of the app another app asks for, as the shell hands it over (Play Store asking
       microG for its sign-in) before the app runs: the app's first activity, in place of its launcher one. "@<file>" is
       the request that file holds: the one another app's run left (system_launch), with the name of its intent's file. */
    if (getenv("MG_JAVA_START_ACTIVITY")) {
        const char *ask = getenv("MG_JAVA_START_ACTIVITY");
        if (ask[0] == '@') {
            size_t size = 0;
            char *text = (char *)mg_file_read_all(ask + 1, &size), request[200];
            snprintf(request, sizeof(request), "%.*s", text ? (int)size : 0, text ? text : "");
            request[strcspn(request, "\r\n")] = 0;
            say("  another app's request, from %s: %s", ask + 1, request[0] ? request : "(none)");
            if (request[0]) megler_start_activity(request);
            free(text);
        } else {
            megler_start_activity(ask);
        }
    }
    /* The stand-in Play Store is started as the shell starts the Play Store for an app's request for a feature module: with
       the word that the app has one, where an activity's name is (megler.PlaySplits.MARKER). */
    /* (The client's checks or requests, as the shell of the Play Store's package started out of sight hands them over: with
       MEGLER_BACKGROUND_PREFIX, no activity started for them.) */
    if (g_play_store_confirm) {
        /* A request for the module `confirm`, as the client writes it, the latest of its folder. */
        static const char request[] = "{\"code\":2,\"package\":\"" PLAY_CLIENT "\",\"asked\":\"[module confirm]\",\"version\":1,\"installed\":0,"
                                      "\"list\":[{\"module_name\":[\"string\",\"confirm\"]}],\"background\":true}";
        char *path = mg_sprintf("%s/services/play-splits/" PLAY_CLIENT "/" PLAY_CONFIRM_REQUEST ".request", megler_data_dir());
        CHECK(mg_file_write_all(path, request, strlen(request)));
        free(path);
    }
    if (g_play_confirmed) {
        /* What the client asked the shell to start: the Play Store's confirmation, its class and the file of its Intent. */
        char *path = mg_sprintf("%s/launch-request.txt", megler_data_dir());
        size_t size = 0;
        char *text = mg_file_read_all(path, &size);
        char request[200];
        snprintf(request, sizeof(request), "%.*s", text ? (int)size : 0, text ? text : "");
        say("  the client's request of the Play Store: %s", request[0] ? request : "(none)");
        CHECK(!strncmp(request, "megler.test.playstore.Main~", 27));
        if (request[0]) megler_start_activity(request);
        free(text);
        free(path);
    } else if (g_play_store) megler_start_activity(g_lvl_store ? MEGLER_BACKGROUND_PREFIX "megler.PlayLicensing." LVL_CLIENT : MEGLER_BACKGROUND_PREFIX "megler.PlaySplits." PLAY_CLIENT);
    if (g_procs_alias) procs_request();
    if (g_begin_early) {
        cfg.width = g_screen_h;
        cfg.height = g_screen_w;
        cfg.rotation = 1;
        megler_app_waits(true);
        g_early = mg_thread_start(let_go, NULL, 256u << 10, "the shell is ready");
    }
    if (megler_run(&cfg)) return true;
#if !MG_HOST_ARM32
    {
        /*
         * megler_run refuses every app on a host that cannot run guest code. A Java app with no native library needs none, so
         * here the driver is started as megler_run would have started it: the APK read, the app's folders named, the driver's start.
         */
        static mg_apk_info info;
        say("  (megler_run: %s -- the Java driver is started directly)", megler_last_error());
        if (mg_apk_read_info(apk, &info) && !strcmp(info.engine, "java")) {
            mg_run_saved_files(&cfg.system);
            mg_run_files(megler_data_dir(), megler_storage_dir(), info.package, &cfg.storage);
            g_direct = mg_driver_java.start(&cfg, &info);
            if (g_direct) return true;
        }
    }
#endif
    g_checks++;
    g_failed++;
    say("  FAIL: not started: %s", megler_last_error());
    return false;
}

/* The user's stop, and the app's end: the activity taken down in order, the main loop ended, status 0. */
static void stop_and_end(const char *destroyed_line, int *at)
{
    int tries;
    megler_stop();
    expect_line(destroyed_line, at, 30);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited);
    CHECK(g_exited && g_status == 0);
    if (g_exited) say("  the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    else say("  the app did not end after the stop");
}

/*
 * Back on the app's first screen, and its end. As on Android 12 and later, Back sends the task of a root activity to the
 * back and nothing finishes: megler_back says so, the shell's cue to give the Back to the system, which takes the window
 * away. Hidden then and shown again, the app goes on; the user's stop ends it.
 */
static void back_and_end(const char *destroyed_line, int *at)
{
    const int answer = megler_back(400, 10000);
    CHECK(answer == MEGLER_BACK_LEAVE && running());
    if (answer != MEGLER_BACK_LEAVE) say("  Back on the first screen: answered %d, not to the back", answer);
    megler_set_paused(true);
    megler_set_paused(false);
    stop_and_end(destroyed_line, at);
}

/* --------------------------------------------------------------- measuring */

/*
 * MG_JAVA_PROFILE in the environment names a step to put under the runtime's profile (mg_dvm_profile): "start" (from
 * before the app starts to its first pictures), and for `demos` "dialog" (from the finger on the first row to the dialog
 * on the screen) or "scroll" (one drag of the list). The report is printed when the step is over. Without it nothing is
 * profiled and the steps are only timed.
 */
static const char *g_profile_step;

static bool profiled(const char *step) { return g_profile_step && !strcmp(g_profile_step, step); }

static void profile_line(const char *text, void *user)
{
    (void)user;
    say("  %s", text);
}

static void profile_begin(const char *step)
{
    if (profiled(step)) mg_dvm_profile(true);
}

static void profile_end(const char *step)
{
    if (!profiled(step)) return;
    mg_dvm_profile(false);
    say("  the profile of \"%s\":", step);
    /* The twenty methods that cost most; MG_JAVA_PROFILE_TOP asks for more (every method that ran, with a large number). */
    mg_dvm_profile_report(getenv("MG_JAVA_PROFILE_TOP") && atoi(getenv("MG_JAVA_PROFILE_TOP")) > 0 ? atoi(getenv("MG_JAVA_PROFILE_TOP")) : 20, profile_line, NULL);
}

/* ----------------------------------------------------------------- screen */

/*
 * Whether the last picture is `w` x `h` and its two halves are the two colours: left and right (across), or top and bottom --
 * what the screen app's activities draw, laid out at the surface's size. Looked at in its lower part, below the field at the
 * top left.
 */
static bool halves(int w, int h, u32 first, u32 second, bool across)
{
    bool sized;
    mg_lock_acquire(&W.lock);
    sized = W.width == w && W.height == h;
    mg_lock_release(&W.lock);
    if (!sized) return false;
    if (across)
        return pixel(w / 4, h * 3 / 4) == first && pixel(w / 2 - 3, h * 3 / 4) == first && pixel(w / 2 + 3, h * 3 / 4) == second && pixel(w - 4, h * 3 / 4) == second;
    return pixel(w / 2, h / 4) == first && pixel(w / 2, h / 2 - 3) == first && pixel(w / 2, h / 2 + 3) == second && pixel(w / 2, h - 4) == second;
}

/* Waits up to five seconds for the brightness the app asked for to be `want`; whether it is. */
static bool brightness_heard(const char *want)
{
    char heard[sizeof(g_brightness_heard)];
    int tries;
    for (tries = 0; tries < 250; tries++) {
        mg_lock_acquire(&g_brightness_lock);
        mg_strlcpy(heard, g_brightness_heard, sizeof(heard));
        mg_lock_release(&g_brightness_lock);
        if (!strcmp(heard, want)) return true;
        mg_sleep_ns(20000000ull);
    }
    say("  the brightness the app asked for: \"%s\", not \"%s\"", heard, want);
    return false;
}

/* Waits up to five seconds for what the app's windows said of keeping the screen on to be `want`; whether it is. */
static bool window_awake_heard(const char *want)
{
    char heard[sizeof(g_window_awake_heard)];
    int tries;
    for (tries = 0; tries < 250; tries++) {
        mg_lock_acquire(&g_window_awake_lock);
        mg_strlcpy(heard, g_window_awake_heard, sizeof(heard));
        mg_lock_release(&g_window_awake_lock);
        if (!strcmp(heard, want)) return true;
        mg_sleep_ns(20000000ull);
    }
    say("  what the app's windows said of keeping the screen on: \"%s\", not \"%s\"", heard, want);
    return false;
}

/* Waits up to five seconds for the orientations the app asked for to be `want`; whether they are. */
static bool orientations_heard(const char *want)
{
    char heard[sizeof(g_orientations_heard)];
    int tries;
    for (tries = 0; tries < 250; tries++) {
        mg_lock_acquire(&g_orientations_lock);
        mg_strlcpy(heard, g_orientations_heard, sizeof(heard));
        mg_lock_release(&g_orientations_lock);
        if (!strcmp(heard, want)) return true;
        mg_sleep_ns(20000000ull);
    }
    say("  the orientations the app asked for: \"%s\", not \"%s\"", heard, want);
    return false;
}

#define RED 0xFF0000u
#define BLUE 0x0000FFu
#define GREEN 0x00C000u
#define YELLOW 0xFFFF00u

/* A key of the app's Main that sets the app's own languages, and what Main, made again in them for the `count`th time, says of them. */
static void screen_language(int key, const char *set, int count, const char *said, int *at)
{
    char line[200];
    megler_key(key, true);
    megler_key(key, false);
    snprintf(line, sizeof(line), "I/ScreenTest: Main.own [%s] phone=en-US", set);
    expect_line(line, at, 30);
    expect_line("I/ScreenTest: Main.onDestroy changing=true changes=0x4", at, 30);
    snprintf(line, sizeof(line), "I/ScreenTest: Main.onCreate count=%d state=saved retained=kept%d", count, count - 1);
    expect_line(line, at, 10);
    snprintf(line, sizeof(line), "I/ScreenTest: Main.language %s own=[%s] phone=en-US", said, set);
    expect_line(line, at, 10);
    expect_line("I/ScreenTest: Main.onResume", at, 10);
}

/*
 * The run after (the script's `tongue`), on the data folder that one left with the app's own languages set: they are there from its first moment. None again: the phone's.
 */
static int run_screen_tongue(void)
{
    int at = -1;
    expect_line("I/ScreenTest: Main.onCreate count=1 state=none retained=none", &at, 120);
    expect_line("I/ScreenTest: Main.language ru-UA,uk-UA,en-US ru-UA \xD0\xA0\xD1\x83\xD1\x81\xD1\x81\xD0\xBA\xD0\xB8\xD0\xB9 own=[uk-UA,ru-UA] phone=en-US", &at, 30);
    expect_line("I/ScreenTest: Main.onResume", &at, 30);
    settle();
    screen_language(137, "", 2, "en-US en-US English", &at);
    CHECK(count_lines("I/ScreenTest: Main.onCreate ") == 2);
    if (g_failed) say_app_lines("I/ScreenTest:");
    stop_and_end("I/ScreenTest: Main.onDestroy changing=false", &at);
    return g_failed;
}

static int run_screen(void)
{
    int at = -1, mark;
    if (g_script_count && !strcmp(g_script[0], "tongue")) return run_screen_tongue();
    /* Upright, as it starts: Main's halves side by side, the field typed into, the screen held as the system likes (it asks nothing). */
    expect_line("I/ScreenTest: App.onCreate w=480 h=800 sw=480 orientation=1 dpi=160", &at, 120);
    expect_line("I/ScreenTest: Main.onCreate count=1 state=none retained=none", &at, 60);
    expect_line("I/ScreenTest: Main.config w=480 h=800 sw=480 orientation=1 dpi=160 rotation=0 metrics=480x800 res=narrow", &at, 30);
    /* onPostCreate after onStart (and, below, after onRestoreInstanceState) and before onResume: not at the creation's end. */
    expect_line("I/ScreenTest: Main.onStart", &at, 30);
    expect_line("I/ScreenTest: Main.onPostCreate state=none", &at, 30);
    expect_line("I/ScreenTest: Main.onResume", &at, 30);
    settle();
    CHECK(halves(480, 800, RED, BLUE, true));
    write_picture("screen-1-upright");
    CHECK(orientations_heard(",-1"));

    /*
     * Turned a quarter anticlockwise, as a phone is into landscape: the application and its callbacks hear the new configuration,
     * Main, which takes none, is made again -- paused, stopped, its state saved with the field's text, what it retains kept,
     * destroyed as it changes configurations (orientation and screen size, 0x480) -- and the one made again has them all back,
     * in a configuration, metrics and resources (values-w700dp) of the new size, and the display turned. The display listener
     * hears it, and the picture comes at the new size.
     */
    say("  the surface turned: 800 x 480, 90 degrees");
    megler_set_surface(800, 480, 160, 1);
    expect_line("I/ScreenTest: App.callbacks w=800 h=480 sw=480 orientation=2 dpi=160", &at, 30);
    expect_line("I/ScreenTest: App.onConfigurationChanged w=800 h=480 sw=480 orientation=2 dpi=160", &at, 10);
    expect_line("I/ScreenTest: Main.onPause changing=true", &at, 10);
    expect_line("I/ScreenTest: Main.onStop changing=true", &at, 10);
    expect_line("I/ScreenTest: Main.onSaveInstanceState field=typed", &at, 10);
    expect_line("I/ScreenTest: Main.onRetain", &at, 10);
    expect_line("I/ScreenTest: Main.onDestroy changing=true changes=0x480", &at, 10);
    expect_line("I/ScreenTest: Main.onCreate count=2 state=saved retained=kept1", &at, 30);
    expect_line("I/ScreenTest: Main.config w=800 h=480 sw=480 orientation=2 dpi=160 rotation=1 metrics=800x480 res=wide", &at, 10);
    expect_line("I/ScreenTest: Main.onStart", &at, 10);
    expect_line("I/ScreenTest: Main.onRestoreInstanceState field=typed", &at, 10);
    expect_line("I/ScreenTest: Main.onPostCreate state=saved", &at, 10);
    expect_line("I/ScreenTest: Main.onResume", &at, 10);
    CHECK(wait_line("I/ScreenTest: App.display 0 rotation=1 size=800x480", 0, 10) >= 0);
    settle();
    CHECK(halves(800, 480, RED, BLUE, true));
    write_picture("screen-2-turned");

    /*
     * Narrower, as a PC's window dragged, staying over 700 dp: the screen's size is all that changed, and it crosses none of the
     * sizes the app's resources are made for, so Main is not made again, nor told (it takes no change itself): its views hear the
     * new configuration and are laid out at the new size.
     */
    say("  the surface resized: 750 x 480");
    mark = at;
    megler_set_surface(750, 480, 160, 1);
    expect_line("I/ScreenTest: App.onConfigurationChanged w=750 h=480 sw=480 orientation=2 dpi=160", &at, 30);
    expect_line("I/ScreenTest: Main.right.view onConfigurationChanged w=750 h=480 sw=480 orientation=2 dpi=160", &at, 10);
    expect_line("I/ScreenTest: Main.right.view size 375x480", &at, 10);
    settle();
    CHECK(find_line("I/ScreenTest: Main.onCreate", mark + 1) < 0 && find_line("I/ScreenTest: Main.onPause", mark + 1) < 0);
    CHECK(find_line("I/ScreenTest: Main.onConfigurationChanged", 0) < 0);
    CHECK(halves(750, 480, RED, BLUE, true));

    /* Narrower still, across 700 dp: a size its resources are made for, and Main is made again (the screen's size alone, 0x400), narrow now. */
    say("  the surface resized: 600 x 480");
    megler_set_surface(600, 480, 160, 1);
    expect_line("I/ScreenTest: Main.onDestroy changing=true changes=0x400", &at, 30);
    expect_line("I/ScreenTest: Main.onCreate count=3 state=saved retained=kept2", &at, 30);
    expect_line("I/ScreenTest: Main.config w=600 h=480 sw=480 orientation=2 dpi=160 rotation=1 metrics=600x480 res=narrow", &at, 10);
    expect_line("I/ScreenTest: Main.onResume", &at, 10);
    settle();
    CHECK(halves(600, 480, RED, BLUE, true));

    /*
     * Handled, started as another app would start it, covers Main: its manifest asks for the screen held upright (sensorPortrait,
     * 7), which the shell hears. Then the screen turned upright, as the shell turns it: Handled takes every change itself and hears
     * onConfigurationChanged, its views laid out again; Main, stopped, is not made again yet.
     */
    megler_start_activity("megler.test.screen.Handled");
    expect_line("I/ScreenTest: Handled.onCreate w=600 h=480 sw=480 orientation=2 dpi=160 requested=7", &at, 30);
    /* (and it sets the app's own language in the app's resources: no change of the system's, nothing made again for it, so
       Main's changes below are the screen's alone, 0x480, not 0x484 with the locale's) */
    expect_line("I/ScreenTest: Handled.language fr", &at, 10);
    expect_line("I/ScreenTest: Handled.onResume", &at, 10);
    /* (Main saves its state as it stops behind the other: the system might end the app from here on.) */
    expect_line("I/ScreenTest: Main.onStop changing=false", &at, 10);
    expect_line("I/ScreenTest: Main.onSaveInstanceState field=typed", &at, 10);
    CHECK(orientations_heard(",-1,7"));
    settle();
    CHECK(halves(600, 480, GREEN, YELLOW, false));
    say("  the surface turned upright: 480 x 800");
    mark = at;
    megler_set_surface(480, 800, 160, 0);
    expect_line("I/ScreenTest: Handled.onConfigurationChanged w=480 h=800 sw=480 orientation=1 dpi=160 rotation=0 metrics=480x800 res=narrow", &at, 30);
    expect_line("I/ScreenTest: Handled.bottom.view onConfigurationChanged w=480 h=800 sw=480 orientation=1 dpi=160", &at, 10);
    /* The app's listener of the display hears of it, and not the one Handled registered in its onCreate: on Android the screen is turned for an activity before that. */
    CHECK(wait_line("I/ScreenTest: App.display 0 rotation=0 size=480x800", mark, 10) >= 0 && find_line("I/ScreenTest: Handled.display", 0) < 0);
    settle();
    CHECK(find_line("I/ScreenTest: Handled.onCreate", mark + 1) < 0 && find_line("I/ScreenTest: Main.onCreate count=4", 0) < 0);
    CHECK(halves(480, 800, GREEN, YELLOW, false));
    write_picture("screen-3-handled");

    /* A tap: Handled asks for landscape (setRequestedOrientation), which the shell hears. */
    tap(240, 600);
    expect_line("I/ScreenTest: Handled.asked landscape requested=0", &at, 30);
    CHECK(orientations_heard(",-1,7,0"));

    /*
     * Back: Handled finishes, and Main comes back to a screen upright where it was made for one lying down: it is made again now,
     * from where it was, stopped (no pause, no stop), with the state it saved then and is not asked for again; the screen is again as Main wants it, which is nothing.
     */
    mark = at;
    megler_back(400, 10000);
    expect_line("I/ScreenTest: Main.onDestroy changing=true changes=0x480", &at, 30);
    CHECK(find_line("I/ScreenTest: Main.onSaveInstanceState", mark + 1) < 0);
    expect_line("I/ScreenTest: Main.onCreate count=4 state=saved retained=kept3", &at, 10);
    expect_line("I/ScreenTest: Main.config w=480 h=800 sw=480 orientation=1 dpi=160 rotation=0 metrics=480x800 res=narrow", &at, 10);
    expect_line("I/ScreenTest: Main.onRestoreInstanceState field=typed", &at, 10);
    expect_line("I/ScreenTest: Main.onResume", &at, 10);
    CHECK(orientations_heard(",-1,7,0,-1"));
    settle();
    CHECK(halves(480, 800, RED, BLUE, true));
    write_picture("screen-4-back");
    CHECK(find_line("I/ScreenTest: Handled.onDestroy changing=false", 0) >= 0);
    /*
     * The app's own languages, set by its code (LocaleManager.setApplicationLocales, to which AppCompat's in-app choice of a language goes on such an Android): Main is made again for the language
     * alone (0x4) and in it, the phone's after it in its list. Of Ukrainian and Russian the app has the second: that is what it is shown in, and Locale.getDefault(). It stays so for its next run
     * (`tongue`, above).
     */
    screen_language(135, "de-DE", 5, "de-DE,en-US de-DE Deutsch", &at);
    screen_language(136, "uk-UA,ru-UA", 6, "ru-UA,uk-UA,en-US ru-UA \xD0\xA0\xD1\x83\xD1\x81\xD1\x81\xD0\xBA\xD0\xB8\xD0\xB9", &at);
    /* Its referrer the system's, which started it (megler.AppRunner.SHELL_REFERRER), each of the six times it was made. */
    CHECK(count_lines("I/ScreenTest: Main.referrer android-app://android") == 6 && count_lines("I/ScreenTest: Main.referrer ") == 6);
    if (g_failed) say_app_lines("I/ScreenTest:");
    stop_and_end("I/ScreenTest: Main.onDestroy changing=false", &at);
    return g_failed;
}

/* ------------------------------------------------------------------ first */

/*
 * `first`: hello started as the player starts an app, on a PC's window or on an Xbox's television (the script's first word,
 * `pc` or `xbox`), and the player's busy overlay -- "Starting <app>..." -- as ui/PlayerScreen.cpp has it now: up from Play
 * until the first picture has come, whichever way it came (WindowHost::pictures; the window here counts them as they come,
 * as the shell's does), gone at the first. It used to wait for a Present that had succeeded, and on an Xbox it stayed up
 * while the app drew (0.1.0.671). Polled here every 10 ms as the player polls every 250 (and is told at once besides).
 *
 * On a PC the window is the start's, a phone-shaped one at 125 percent (500 x 950 at 200 dpi, the command line's), with no
 * bars over it. On an Xbox the player may start the app in the television's safe area -- 864 x 486 of the 960 x 540 an app
 * has, at 200 percent: 1280 x 720 at 237 dpi within the render cap of 1280, the command line's -- before Windows has given
 * the player the whole screen (UseCoreWindow): the surface then follows to the whole of it, 1422 x 800 at the same pixels
 * for a DIP, and the safe area's margins are told as the bars' insets (48 and 27 DIPs: 71, 40, 71, 40 pixels) -- the
 * surface asked for while the app starts, which the session tells the moment megler_run has returned, before the app's
 * first picture. The overlay must go with the first picture all the same, whatever size it came at, and the pictures after
 * the change come at the new size.
 */
static int g_first_xbox;

/* Before megler_run, as the player's start tells them: the bars' insets (an Xbox's: none yet, its safe area not given). */
static void first_before_run(void)
{
    megler_set_insets(0, 0, 0, 0);
}

static int run_first(void)
{
    const u64 play = g_start_ns, poll = 10000000ull;
    u64 down = 0, now;
    int polls = 0, root_w = 0, root_h = 0, line;
    bool up_after_picture = false, down_before_picture = false;
    say("  the player's start on %s: the surface %dx%d at %d dpi%s", g_first_xbox ? "an Xbox's television" : "a PC's window", g_screen_w, g_screen_h,
        g_screen_dpi, g_first_xbox ? "; then the whole television, 1422x800, and the safe area's insets, as the app starts" : "");
    if (g_first_xbox) {
        /* What followWindow asks once the player has the whole television, held while megler_run ran and told the moment it returned. */
        megler_set_insets(71, 40, 71, 40);
        megler_set_surface(1422, 800, g_screen_dpi, 0);
    }
    /* The busy overlay, as the player decides it at each poll: the app started (or running), no picture yet; the app has not ended. */
    for (;;) {
        const i32 pictures = W.pictures;
        const bool ended = !running();
        const bool up = !ended && pictures == 0;
        now = mg_time_monotonic_ns();
        if (!up) {
            down = now;
            down_before_picture = pictures == 0;
            break;
        }
        if (now - play > 120000000000ull) break;
        polls++;
        mg_sleep_ns(poll);
    }
    CHECK(down != 0);
    CHECK(!down_before_picture);
    CHECK(W.pictures >= 1 && W.first_ns != 0);
    if (down && W.first_ns) {
        /* Gone at the first poll after the first picture came: within 100 ms, a sleep of 10 ms being as long as Windows makes it
           (the player's poll is 250 ms, and the window's word comes before it). */
        CHECK(down >= W.first_ns && down - W.first_ns <= 100000000ull);
        say("  the first picture came %.0f ms after Play, %dx%d, %s; the busy overlay went %.1f ms after it (%d polls of %d ms)",
            (double)(W.first_ns - play) / 1e6, W.first_width, W.first_height,
            W.first_from_canvas ? "drawn on the canvas and shown from it (megler_gfx_host.present: the shell's graphics processor)" : "through the memory (present_pixels)",
            (double)(down - W.first_ns) / 1e6, polls, (int)(poll / 1000000ull));
    }
    /* And stays down: a picture shown, the app running, nothing stopping it. */
    settle();
    CHECK(running());
    up_after_picture = running() && W.pictures == 0;
    CHECK(!up_after_picture);
    /* The app follows the surface it was told: on an Xbox the pictures after the change are the whole television's. */
    if (g_first_xbox) {
        CHECK(W.width == 1422 && W.height == 800);
        CHECK(find_line("run: the surface is 1422x800", 0) >= 0);
    } else {
        CHECK(W.width == g_screen_w && W.height == g_screen_h);
    }
    line = wait_line("I/HelloTest: layout focus=true root=", 0, 30);
    CHECK(line >= 0);
    if (line >= 0) {
        const char *p = strstr(line_at(line), "root=");
        if (p && sscanf(p + 5, "%dx%d", &root_w, &root_h) == 2) say("  the app's root view: %dx%d of the picture's %dx%d", root_w, root_h, W.width, W.height);
    }
    write_picture(g_first_xbox ? "first-xbox" : "first-pc");
    say("  %d pictures; the window's last %dx%d", (int)W.pictures, W.width, W.height);
    return g_failed;
}

/* ------------------------------------------------------------------ hello */

typedef struct cost {
    mg_dvm_stats dvm;
    mg_java_stats java;
    u64 bitmap_bytes, ns;
    u32 bitmaps;
} cost;

static void cost_now(cost *c)
{
    mg_dvm_get_stats(&c->dvm);
    mg_java_get_stats(&c->java);
    mg_java_gfx_stats(&c->bitmap_bytes, &c->bitmaps);
    c->ns = mg_time_monotonic_ns();
}

static void say_cost(const char *what, const cost *a, const cost *b)
{
    double seconds = (double)(b->ns - a->ns) / 1e9;
    i32 pictures = b->java.frames - a->java.frames, turns = b->java.polls - a->java.polls;
    u64 objects = b->dvm.objects - a->dvm.objects, bytes = b->dvm.object_bytes - a->dvm.object_bytes, steps = b->dvm.instructions - a->dvm.instructions;
    say("  %s, %.1f s: %d pictures, %d turns of the main loop; %u objects (%u KB) made; %u thousand instructions; bitmaps now %u (%u KB)", what, seconds, (int)pictures,
        (int)turns, (unsigned)objects, (unsigned)(bytes >> 10), (unsigned)(steps / 1000), (unsigned)b->bitmaps, (unsigned)(b->bitmap_bytes >> 10));
    if (pictures > 0)
        say("    for each picture: %u objects, %u bytes, %u thousand instructions", (unsigned)(objects / (u64)pictures), (unsigned)(bytes / (u64)pictures),
            (unsigned)(steps / 1000 / (u64)pictures));
}

static int by_u64(const void *a, const void *b) { return *(const u64 *)a < *(const u64 *)b ? -1 : *(const u64 *)a > *(const u64 *)b; }

/*
 * A main loop with nothing to do sleeps, as Android's does in nativePollOnce, and is awake at once for what the shell has for
 * it. It came round every 8 ms until 0.1.0.989: 65 to 120 wakes a second and 3 to 5% of a core of an app that stood still on
 * the HP Elite x3. (Four turns a second are left, for what changes without waking it.)
 */
static void main_loop_rests(void)
{
    mg_java_stats a, b;
    u64 took[9];
    int i;
    settle();
    mg_java_get_stats(&a);
    mg_sleep_ns(1000000000ull);
    mg_java_get_stats(&b);
    say("  the main loop at rest: %d turns in a second, %d ms of it asleep", (int)(b.polls - a.polls), (int)(b.idle_ms - a.idle_ms));
    CHECK(b.polls - a.polls <= 20);
    CHECK(b.idle_ms - a.idle_ms >= 900);
    for (i = 0; i < (int)MG_COUNT(took); i++) {
        u64 since;
        mg_sleep_ns(300000000ull + (u64)i * 7000000ull);
        mg_java_get_stats(&a);
        since = mg_time_monotonic_ns();
        megler_redraw();
        do {
            mg_sleep_ns(200000);
            mg_java_get_stats(&b);
        } while (b.polls == a.polls && mg_time_monotonic_ns() - since < 2000000000ull);
        took[i] = mg_time_monotonic_ns() - since;
    }
    qsort(took, MG_COUNT(took), sizeof(took[0]), by_u64);
    say("  and awake for what comes in %.1f ms (the median of %d times; the longest %.1f)", (double)took[MG_COUNT(took) / 2] / 1e6, (int)MG_COUNT(took),
        (double)took[MG_COUNT(took) - 1] / 1e6);
    CHECK(took[MG_COUNT(took) / 2] < 60000000ull);
}

static volatile i32 g_between;
static void MEGLER_CB between_called(void *user)
{
    volatile i32 *n = (volatile i32 *)user;
    CHECK(!strcmp(mg_thread_name(mg_thread_current()), "RenderThread"));
    if (*n == 0) CHECK(megler_between_frames(between_called, user));
    mg_atomic_add(n, 1);
}

static int run_hello(void)
{
    int at = -1, layout, button[4], swatch[4], mark[4], text[4], root[4], i, black_before, black_after, dp = g_screen_dpi / 160;
    i32 pictures;
    cost c0, c1;
    memset(button, 0, sizeof(button));
    memset(swatch, 0, sizeof(swatch));
    memset(mark, 0, sizeof(mark));
    memset(text, 0, sizeof(text));

    /* The start, in Android's order: the Application first, then the activity's three steps, the views found by their ids in between. */
    expect_line("I/HelloTest: App.onCreate package=megler.test.hello", &at, 120);
    /* (A touch while it starts is none of the app's: its button is pressed once below, by the first touch after.) */
    tap(g_screen_w / 2, g_screen_h / 2);
    CHECK(find_line("java: a touch before the app's first frame is not given to it", 0) >= 0);
    /* (Begun before its shell was ready, on a screen lying down: held until it was, and this line, its first, after that.) */
    if (g_early) {
        CHECK(g_early_at >= 0 && at >= g_early_at);
        CHECK(find_line("ms for the window and what the phone is: the screen is another than it was begun with", 0) >= 0);
        say("  begun before its shell was ready: %s", line_at(find_line("java: the app's own code waited", 0)));
        mg_thread_join(g_early);
        g_early = NULL;
    }
    /* Its class loader: a PathClassLoader over the APK, the one loader of all its classes, which finds the APK's other files too; the system's classes name Android's boot loader. */
    expect_line("I/HelloTest: loader=dalvik.system.PathClassLoader same=true manifest=true loads=true missing=true system=java.lang.BootClassLoader apk=true", &at, 60);
    expect_line("I/HelloTest: onCreate app=1 state=none", &at, 60);
    expect_line("I/HelloTest: views text=\"not pressed\" button=\"Press\"", &at, 60);
    /* A copy of a message is a message (Message.obtain(Message) answered null, and no button of a support-library dialog did anything)... */
    expect_line("I/HelloTest: message copy=true", &at, 30);
    expect_line("I/HelloTest: onStart", &at, 30);
    expect_line("I/HelloTest: onResume", &at, 30);
    layout = wait_line("I/HelloTest: layout focus=true", 0, 30);
    CHECK(layout >= 0);
    /* ... and the copy, sent, arrives at the first one's handler saying what the first said. */
    CHECK(wait_line("I/HelloTest: message what=7 arg=1,2 obj=word when=true", 0, 30) >= 0);
    {
        /* A launcher's questions (AppWidgetHostView, LauncherApps): Android 9's padding of a widget's frame, 8 dp each way; this app's one launcher activity, with its label and icon. */
        char want[200];
        snprintf(want, sizeof(want), "I/HelloTest: launcher padding=Rect(%d, %d - %d, %d)", 8 * dp, 8 * dp, 8 * dp, 8 * dp);
        CHECK(find_line(want, 0) >= 0);
        CHECK(find_line("I/HelloTest: launcher activities=1 first=megler.test.hello.MainActivity label=Hello icon=true resolved=true", 0) >= 0);
    }
#if defined(MG_HAVE_SQLITE) && MG_HAVE_SQLITE
    /* The phone's contacts (megler.ContactsProvider), as a sync adapter uses them: a client of the authority, a batch of a raw contact and its data by back
       references, the contact made of it with Android's computed name, alternative name, phone and lookup key, a phone lookup by the last digits, the dirty
       mark the app's change sets and the adapter's clears, the raw contact as an entity of its three data rows, the adapter's sync state, Android's label of
       a mobile, its photo as a file and as a stream, and deletes: the app's marks the raw contact deleted and takes its contact away, the adapter's takes the raw contact. (Viber's and
       WhatsApp's sync adapters ended at once with a database error: no provider.) */
    CHECK(wait_line("I/HelloTest: contacts client=true batch=4 name=John Smith alt=Smith, John phone=1 lookup=true phonelookup=1 dirty=1 synced=0 entity=3 "
                    "syncstate=true label=Mobile deleted=1 contacts=0 left=0 photo=4,4 numbers=2,1", 0, 120) >= 0);
#endif
    /* A row of no fixed width shares what its weighted, widthless children asked for equally among them, as Android does for an app written for Android 7 or later. */
    CHECK(find_line("I/HelloTest: row unlimited=140:70+70 exact=200:100+100", 0) >= 0);
    {
        /* A switch is two thumbs and its track's padding wide -- or what the thumb's picture leaves empty at its sides, where that is more --, as Android measures
           it: 47 dp and 27 high, the theme's. The track's picture is a few pixels that are stretched. */
        int sw = 0, sh = 0, thumb = 0, trackpad = 0, track = 0, line = find_line("I/HelloTest: switch width=", 0);
        CHECK(line >= 0 && sscanf(strstr(line_at(line), "switch width="), "switch width=%d height=%d thumb=%d trackpad=%d track=%d", &sw, &sh, &thumb, &trackpad, &track) == 5);
        CHECK(thumb > 0 && sw == 2 * thumb + trackpad && sw > sh && sw > track);
        CHECK(sw >= 46 * dp && sw <= 47 * dp && sh == 27 * dp);
        say("  a switch: %d x %d, its thumb %d, its track's padding %d, the track's picture %d wide", sw, sh, thumb, trackpad, track);
    }
    wait_line("I/HelloTest: layout text=", layout, 10);
    CHECK(rect_in(line_at(layout), "button", button) && rect_in(line_at(find_line("layout swatch=", layout)), "swatch", swatch));
    CHECK(rect_in(line_at(find_line("layout mark=", layout)), "mark", mark) && rect_in(line_at(find_line("layout text=", layout)), "text", text));
    CHECK(sscanf(strstr(line_at(layout), "root=") ? strstr(line_at(layout), "root=") + 5 : "", "%dx%d", &root[2], &root[3]) == 2);
    say("  laid out: text %d,%d %dx%d; button %d,%d %dx%d; the drawn view %d,%d %dx%d; the picture %d,%d %dx%d", text[0], text[1], text[2], text[3], button[0], button[1], button[2],
        button[3], swatch[0], swatch[1], swatch[2], swatch[3], mark[0], mark[1], mark[2], mark[3]);
    /* What the layout file says, in pixels at this density: full width, the button 64 dp high, the drawn view 100, the picture 64 square, one under the other. */
    CHECK(button[2] == g_screen_w && button[3] == 64 * dp && swatch[2] == g_screen_w && swatch[3] == 100 * dp && mark[2] == 64 * dp && mark[3] == 64 * dp && text[2] == g_screen_w);
    CHECK(button[1] == text[1] + text[3] && swatch[1] == button[1] + button[3] && mark[1] == swatch[1] + swatch[3]);

    /* The first picture. */
    settle();
    profile_end("start");
    CHECK(W.pictures >= 1 && W.width == g_screen_w && W.height == g_screen_h);
    write_picture("hello-1-started");
    main_loop_rests();
    {
        /* Drawn again when the shell asks (megler_redraw), though nothing on the page moves: for a picture of it (the flag ui-frame). */
        const i32 had = W.pictures;
        int tries;
        megler_redraw();
        for (tries = 0; tries < 1000 && W.pictures == had && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(W.pictures > had);
        settle();
    }
    {
        /* A call of the shell's made by the thread that draws, though no frame comes (megler_between_frames), and one asked for in it, which is made after it; frames go on. */
        const i32 had = W.pictures;
        int tries;
        g_between = 0;
        CHECK(megler_between_frames(between_called, (void *)&g_between));
        for (tries = 0; tries < 1000 && g_between < 2 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_between == 2);
        CHECK(W.pictures == had);
        megler_redraw();
        for (tries = 0; tries < 1000 && W.pictures == had && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(W.pictures > had);
        settle();
    }
    /* The view that draws for itself: its field, the red rectangle at (10,10)-(50,30), the green one moved to (60,10), 20 wide until pressed. */
    CHECK(pixel(swatch[0] + 300, swatch[1] + 60 * dp) == 0x2060C0);
    CHECK(pixel(swatch[0] + 20, swatch[1] + 20) == 0xFF0000 && pixel(swatch[0] + 9, swatch[1] + 20) == 0x2060C0 && pixel(swatch[0] + 50, swatch[1] + 20) == 0x2060C0);
    CHECK(pixel(swatch[0] + 70, swatch[1] + 20) == 0x00C000 && pixel(swatch[0] + 90, swatch[1] + 20) == 0x2060C0);
    {
        /* Two letters made twice the paint's size by a span are drawn as the same letters by a paint of twice the size: the same count of pixels in the colour only they have. */
        int by_span[4], by_paint[4], spanned, plain;
        by_span[0] = swatch[0] + 200;
        by_paint[0] = swatch[0] + 340;
        by_span[1] = by_paint[1] = swatch[1] + 35;
        by_span[2] = by_paint[2] = 140;
        by_span[3] = by_paint[3] = 65;
        spanned = count_colour(by_span, 0x800080);
        plain = count_colour(by_paint, 0x800080);
        say("  two letters at twice the size: %d pixels when a span says so, %d when the paint does", spanned, plain);
        CHECK(plain > 0 && spanned == plain);
    }
    /* A shape with no colour of its own, tinted, is filled with the tint, and its rounded corner leaves the field showing: Material's tab indicator. */
    CHECK(pixel(swatch[0] + 40, swatch[1] + 65) == 0xC06020 && pixel(swatch[0] + 10, swatch[1] + 50) == 0x2060C0 && pixel(swatch[0] + 75, swatch[1] + 65) == 0x2060C0);
    /* The PNG from the resources, 16 pixels stretched to 64 dp: orange left, green right, a transparent border through which the layout's grey shows. */
    CHECK(pixel(mark[0] + mark[2] / 4, mark[1] + mark[3] / 2) == 0xFF8000 && pixel(mark[0] + 3 * mark[2] / 4, mark[1] + mark[3] / 2) == 0x00A040);
    CHECK(pixel(mark[0] + 1, mark[1] + 1) == 0xE0E0E0 && pixel(mark[0] + mark[2] + 100, mark[1] + mark[3] / 2) == 0xE0E0E0);
    /* A surface nothing has drawn on leaves the view behind it to be seen; one with a frame shows the frame (the bottom right corner). */
    CHECK(wait_line("I/HelloTest: surface frame posted", 0, 30) >= 0);
    settle();
    CHECK(pixel(g_screen_w - 60, g_screen_h - 20) == 0x00A000 && pixel(g_screen_w - 20, g_screen_h - 20) == 0xC000C0);
    /* The text: the stand-in draws a box for each letter, in the text's colour. */
    black_before = count_colour(text, 0x000000);
    CHECK(black_before > 0);

    /* A touch on the button: its listener runs, the text changes, the view is asked to draw again, and the next picture shows both. */
    pictures = W.pictures;
    tap(button[0] + button[2] / 2, button[1] + button[3] / 2);
    expect_line("I/HelloTest: onClick presses=1 text=\"pressed 1\"", &at, 30);
    for (i = 0; i < 500 && W.pictures == pictures; i++) mg_sleep_ns(10000000ull);
    settle();
    CHECK(W.pictures > pictures);
    write_picture("hello-2-pressed");
    CHECK(pixel(swatch[0] + 90, swatch[1] + 20) == 0x00C000 && pixel(swatch[0] + 110, swatch[1] + 20) == 0x2060C0);
    black_after = count_colour(text, 0x000000);
    say("  the text's pixels: %d black before the press (\"not pressed\"), %d after (\"pressed 1\")", black_before, black_after);
    /* Ten letters became eight. */
    CHECK(black_after > 0 && black_after * 10 == black_before * 8);
    mg_sleep_ns(150000000ull);
    tap(button[0] + 10, button[1] + 10);
    expect_line("I/HelloTest: onClick presses=2 text=\"pressed 2\"", &at, 30);
    settle();
    write_picture("hello-3-pressed-twice");
    CHECK(pixel(swatch[0] + 110, swatch[1] + 20) == 0x00C000);
    /* A touch beside the button is not a press. */
    tap(swatch[0] + 200, swatch[1] + 50);
    mg_sleep_ns(300000000ull);
    CHECK(find_line("onClick presses=3", 0) < 0);

    /* What it costs, since nothing is collected: standing still, and being pressed ten times. */
    mg_dvm_count_instructions(true);
    settle();
    cost_now(&c0);
    mg_sleep_ns(3000000000ull);
    cost_now(&c1);
    say_cost("idle", &c0, &c1);
    cost_now(&c0);
    for (i = 0; i < 10; i++) {
        char want[64];
        /*
         * One press at a time, each waited for until the app has drawn what came of it and is still: the framework shows
         * a pressed button for a moment after the finger leaves and then un-presses it by a delayed message, and when
         * that message runs between the next press's down and up, that press is no click. On a phone no finger is that
         * quick; here a picture can take the main thread longer than the gap between two presses.
         */
        snprintf(want, sizeof(want), "onClick presses=%d ", 3 + i);
        tap(button[0] + 40, button[1] + 30);
        wait_line(want, 0, 30);
        settle();
    }
    settle();
    cost_now(&c1);
    say_cost("ten presses", &c0, &c1);
    mg_dvm_count_instructions(false);
    expect_line("I/HelloTest: onClick presses=12", &at, 30);
    say("  in all so far: %u classes linked, %u objects (%u KB), %u KB of tables and classes", (unsigned)c1.dvm.classes_linked, (unsigned)c1.dvm.objects,
        (unsigned)(c1.dvm.object_bytes >> 10), (unsigned)(c1.dvm.meta_bytes >> 10));

    /*
     * The shell hides the app and shows it again. Hidden and not heard, its main thread is no longer sampled from the
     * sampler's next ten seconds' lines on (hot_main), and it is again within a second of the app's being shown: Twitter,
     * Telegram and Facebook Lite in the background had the sampler wake every 5 ms for hours (0.1.0.695, 0.1.0.696).
     */
    {
        const int before = g_nlines;
        megler_set_paused(true);
        expect_line("I/HelloTest: onPause draws=true", &at, 30);
        /* (and, its activity stopped, the activity told to let go of what only its UI needed: TRIM_MEMORY_UI_HIDDEN) */
        expect_line("I/HelloTest: onStop", &at, 30);
        expect_line("I/HelloTest: onTrimMemory 20", &at, 30);
        CHECK(wait_line("hot: the app is not on the screen and nothing of it is heard", before, 40) >= 0);
        {
            /*
             * Its garbage collected five seconds on (AppRunner.sCollectHidden: by Android's runtime, whose call it is), and, memory
             * short meanwhile, the levels an app out of sight is told: TRIM_MEMORY_BACKGROUND and _MODERATE.
             */
            int mat = find_line("I/HelloTest: onTrimMemory 20", before);
            if (mg_artvm_routed()) CHECK(wait_line("I/HelloTest: collected out of sight", before, 40) >= 0);
            mg_java_memory_measures_test(300, 300, -1, -1);
            expect_line("I/HelloTest: onTrimMemory 40", &mat, 30);
            mg_java_memory_measures_test(200, 200, -1, -1);
            expect_line("I/HelloTest: onTrimMemory 60", &mat, 30);
            mg_java_memory_measures_test(900, 900, -1, -1);
            CHECK(wait_line("memory: room again", before, 30) >= 0);
            mg_java_memory_measures_test(-1, -1, -1, -1);
        }
        megler_set_paused(false);
        expect_line("I/HelloTest: onResume", &at, 30);
        CHECK(wait_line("hot: the main thread is sampled again, after ", before, 30) >= 0);
    }
    {
        /*
         * Memory running short, told as Android tells it (drivers/mg_java.c, memory_look), with the measures it goes by set
         * here: 300 MB of addresses free is TRIM_MEMORY_RUNNING_MODERATE, 200 _LOW, 120 _CRITICAL with onLowMemory, each told
         * once as the level rises and never again for the same, and forgotten when there is room again; then the use against
         * the limit, 92% of it _LOW, told afresh. X's WebView (0.1.0.758) went from 433 MB of addresses free to 84 in seventy
         * seconds and ended in V8's out-of-memory crash, never told.
         */
        const int trims = count_lines("I/HelloTest: onTrimMemory"), lows = count_lines("I/HelloTest: onLowMemory");
        const int before = g_nlines;
        /* (A place in the log of its own: what the app does meanwhile, its layers shown again, is looked for after the same line as before.) */
        int mat = at;
        mg_java_memory_measures_test(300, 300, -1, -1);
        expect_line("I/HelloTest: onTrimMemory 5", &mat, 30);
        mg_java_memory_measures_test(200, 200, -1, -1);
        expect_line("I/HelloTest: onTrimMemory 10", &mat, 30);
        mg_java_memory_measures_test(120, 100, -1, -1);
        expect_line("I/HelloTest: onTrimMemory 15", &mat, 30);
        expect_line("I/HelloTest: onLowMemory", &mat, 30);
        CHECK(wait_line("memory: running short (120 MB of addresses free, the largest stretch 100 MB): the app is told onTrimMemory(15) and "
                        "onLowMemory", before, 5) >= 0);
        /* (Two more looks at the same level, two seconds apart: nothing more told.) */
        mg_sleep_ns(4500000000ull);
        CHECK(count_lines("I/HelloTest: onTrimMemory") - trims == 3);
        CHECK(count_lines("I/HelloTest: onLowMemory") - lows == 1);
        mg_java_memory_measures_test(900, 900, -1, -1);
        CHECK(wait_line("memory: room again", before, 30) >= 0);
        mg_java_memory_measures_test(900, 900, 920, 1000);
        expect_line("I/HelloTest: onTrimMemory 10", &mat, 30);
        CHECK(wait_line("memory: running short (900 MB of addresses free, the largest stretch 900 MB; 920 MB in use of 1000)", before, 5) >= 0);
        CHECK(count_lines("I/HelloTest: onLowMemory") - lows == 1);
        {
            /* And by the phone's own memory, where its system ends an app once that runs short (BlackBerry 10's home screen): each level at once, not at the
               next look two or ten seconds on. */
            const int from = g_nlines;
            u64 began;
            mg_java_memory_measures_test(900, 900, -1, -1);
            CHECK(wait_line("memory: room again", from, 30) >= 0);
            began = mg_time_monotonic_ns();
            mg_java_memory_room_test(120);
            expect_line("I/HelloTest: onTrimMemory 5", &mat, 30);
            mg_java_memory_room_test(35);
            expect_line("I/HelloTest: onTrimMemory 15", &mat, 30);
            say("  told by the phone's own memory, twice, within %.1f s", (double)(mg_time_monotonic_ns() - began) / 1e9);
            CHECK(wait_line("35 MB of the phone's left until its system ends an app): the app is told onTrimMemory(15)", from, 5) >= 0);
            mg_java_memory_room_test(-1);
        }
        mg_java_memory_measures_test(-1, -1, -1, -1);
        say("  memory running short: told onTrimMemory 5, 10 and 15 with onLowMemory by the addresses, 10 again by the use after the room");
    }
    {
        /*
         * A view that draws as Compose's does (Layers, in the bottom left corner): its nodes changed thirty times once the app
         * is shown again, the view invalidated whole each time. No frame drawn in part may miss anything (the count of misses
         * at the end), none may reach the view's own green field below its nodes (what changed is found node by node, call by
         * call: megler.Gfx.damage), and the last picture shows the bar's yellow part 120 long and the square, opaque, moved
         * 120 along.
         */
        int from, line, parts = 0, low = 0, l, t, r, b;
        expect_line("I/HelloTest: layers started", &at, 30);
        from = at;
        expect_line("I/HelloTest: layers steps=30", &at, 60);
        for (line = find_line("D/ViewRoot: drawn in part ", from); line >= 0 && line < at; line = find_line("D/ViewRoot: drawn in part ", line + 1)) {
            if (sscanf(strstr(line_at(line), "drawn in part ") + 14, "%d,%d-%d,%d", &l, &t, &r, &b) != 4) continue;
            parts++;
            if (b > g_screen_h - 60) low++;
        }
        settle();
        write_picture("hello-4-layers");
        say("  a view drawn as Compose's: %d frames drawn in part while its nodes changed, %d of them reaching its own field", parts, low);
        CHECK(parts > 0 && low == 0);
        CHECK(pixel(10, g_screen_h - 115) == 0xE0A000 && pixel(150, g_screen_h - 115) == 0x2050A0);
        CHECK(pixel(130, g_screen_h - 90) == 0x00A0A0 && pixel(10, g_screen_h - 90) != 0x00A0A0 && pixel(100, g_screen_h - 20) == 0x40A040);
    }

    /*
     * Back on the first screen, as React Native's and Flutter's activities take it: handed on, and the task sent to the back
     * a while later -- the first time after 900 ms, past what megler_back waits for an app that showed nothing new, so that
     * Back is the app's and the next, a moment later, the system's without reaching the app; then after 150 ms, within the
     * wait. Nothing finished: hidden then, the activity is paused and stopped, shown again started and resumed; and the
     * user's stop takes it down.
     *
     * And whoever has to say soon whose the key is (megler_back_answered, a BlackBerry Classic's) hears it once: that it is the
     * app's, at the time it named, of the first, which has said nothing by then; that the app left, of the second, as soon as it does.
     */
    {
        back_heard h = { 0, -1, mg_time_monotonic_ns() };
        int answer = megler_back_answered(400, 10000, 100, heard_back, &h);
        expect_line("I/HelloTest: back 1 handed on for 900 ms", &at, 10);
        CHECK(answer == MEGLER_BACK_TAKEN);
        CHECK(h.times == 1 && h.verdict == MEGLER_BACK_TAKEN && h.after_ms >= 100 && h.after_ms < 400);
        expect_line("java: the app went to the back with no Back waiting", &at, 10);
        memset(&h, 0, sizeof(h));
        answer = megler_back_answered(400, 10000, 100, heard_back, &h);
        CHECK(answer == MEGLER_BACK_LEAVE && find_line("I/HelloTest: back 2", at) < 0);
        CHECK(h.times == 1 && h.verdict == MEGLER_BACK_LEAVE);
        memset(&h, 0, sizeof(h));
        h.from = mg_time_monotonic_ns();
        answer = megler_back_answered(400, 10000, 5000, heard_back, &h);
        expect_line("I/HelloTest: back 2 handed on for 150 ms", &at, 10);
        CHECK(answer == MEGLER_BACK_LEAVE && running());
        CHECK(h.times == 1 && h.verdict == MEGLER_BACK_LEAVE && h.after_ms < 5000);
        say("  who has to say soon whose Back is heard that the app left after %d ms", h.after_ms);
        say("  Back on the first screen: the app's and then the system's when the app went to the back late, the system's when soon");
        /*
         * A Back the app answers by starting the phone's home screen (ACTION_MAIN with CATEGORY_HOME), as Facebook's sign-in
         * and first-run screens do, having looked for it among the activities of other apps: the home is none of this app's
         * (its launcher activity's filter has CATEGORY_LAUNCHER, not CATEGORY_HOME), and starting it sends the app to the
         * back, nothing finished. The app's own launcher activity answered for the home, and Facebook, finding only itself
         * there, ended the app instead (Messenger and Facebook Lite, 0.1.0.673).
         */
        answer = megler_back(400, 10000);
        expect_line("I/HelloTest: back 3 goes home, this app's activities for it: 0", &at, 10);
        CHECK(answer == MEGLER_BACK_LEAVE && running());
        CHECK(find_line("-> the phone's home: the app goes to the back", 0) >= 0);
        CHECK(find_line("I/HelloTest: onDestroy", 0) < 0);
    }
    if (mg_artvm_routed()) {
        /*
         * A block bigger than any reserve of addresses finds no room, and the app's heap, clamped at 192 MB, holds little: it gives all it can at once, down to 64 (artvm/mg_artvm.c, HEAP_SMALL). In
         * steps, to 96 first, each left a hole of its own: Arknights' collector asks for 64 MB and a little more three times within a second, and found none for the third with 282 MB free (0.1.0.1046).
         */
        u32 count = 0;
        const u32 held = mg_host_reserve_held(&count);
        int tries;
        CHECK(count > 0);
        mg_artvm_heap_out("a block bigger than any reserve, says the test", ((u64)(count ? held / count : 48) << 20) + 1);
        for (tries = 0; tries < 12 && find_line("(a block bigger than any reserve, says the test; its footprint", 0) < 0; tries++) mg_artvm_heap_await();
        /* (From 128 where the addresses were said to be few before, as under qemu.) */
        CHECK(find_line(" MB to 64 (a block bigger than any reserve, says the test; its footprint", 0) >= 0);
        if (find_line("says the test; its footprint", 0) >= 0) say("  %s", line_at(find_line("says the test; its footprint", 0)));
    }
    megler_set_paused(true);
    expect_line("I/HelloTest: onPause", &at, 30);
    expect_line("I/HelloTest: onStop", &at, 30);
    megler_set_paused(false);
    expect_line("I/HelloTest: onResume", &at, 30);
    /* And Back once more, which the app takes as CoolReader does, finishing its activity a moment later: megler_back says it
       ended, the shell's cue to close as the app goes. */
    {
        int tries;
        /* (A second of quiet: the app's end, after its activity is destroyed, took 180 to 410 ms in the emulator beside the
           other tests, and a quiet of 400 ms then said "showed nothing new".) */
        const int answer = megler_back(1000, 10000);
        expect_line("I/HelloTest: back 4 finishes in 100 ms", &at, 10);
        CHECK(answer == MEGLER_BACK_ENDED);
        expect_line("I/HelloTest: onDestroy presses=12", &at, 30);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && g_status == 0 && !g_reason[0]);
        if (g_exited) say("  Back that the app ends with: the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    }
    {
        /*
         * The JIT's caches (dvm/mg_dvm_jit_cache.c, docs/JIT.md "Kept between runs"): what this run compiled written as the
         * app ended; and in the second run on the same data folder (the script's `again`, tools/build-tests.sh), the code the
         * first compiled taken from them in another process -- every address it reaches its table's, filled again here --
         * and the same checks above passed with it.
         */
        u32 compiled = 0, framework = 0, app = 0;
        const bool again = g_script_count && !strcmp(g_script[0], "again");
        int first = find_line("jit: the app's first frame came ", 0);
        mg_dvm_jit_counts(&compiled, &framework, &app);
        say("  the JIT: %u methods compiled, %u taken from its caches (%u of the framework's, %u of the app's)%s%s", (unsigned)compiled,
            (unsigned)(framework + app), (unsigned)framework, (unsigned)app, first >= 0 ? "; " : "", first >= 0 ? strstr(line_at(first), "jit: ") : "");
        CHECK(first >= 0);
        /* (Written as it ended, or before: as it went to the background, when nothing was compiled after that.) */
        if (compiled && !mg_flag("no-jit-cache")) CHECK(find_line("jit: its caches written (", 0) >= 0);
        if (again) {
            CHECK(find_line("jit: the framework's cache ", 0) >= 0 && find_line(" DEX files, written ", 0) >= 0);
            CHECK(framework + app > 0);
        }
    }
    say_app_lines("/HelloTest: ");
    return g_failed;
}

/* ----------------------------------------------------------------- scroll */

/*
 * `scroll` (core/tests/app/scroll): a screen made as WhatsApp's first one is, scrolled to the two cards that lay just below
 * its ScrollView's bottom edge. Each card is clipped to its outline and has a button in it; card B is given a plain colour
 * once the screen is laid out, before its first frame, as WhatsApp gives its own (a ColorDrawable, whose bounds are empty
 * until the card is drawn). Both must be drawn, their buttons with them: on a Lumia 650 WhatsApp's card, its "Accept and
 * continue" button in it, never was (0.1.0.685), scrolled to or not. Run a second time with the flag no-node-damage (the
 * script's "no-node-damage"): the frames drawn by the views' rectangles alone. And above the cards two ImageViews whose
 * picture draws into their padding: drawn there by the one that does not crop to its padding (LottieAnimationView does not),
 * not by the one that does.
 */
static int run_scroll(void)
{
    const bool no_damage = g_script_count && !strcmp(g_script[0], "no-node-damage");
    int at = -1, line, plain[4], cropped[4], a[4], b[4];
    memset(plain, 0, sizeof(plain));
    memset(cropped, 0, sizeof(cropped));
    memset(a, 0, sizeof(a));
    memset(b, 0, sizeof(b));
    if (no_damage) CHECK(wait_line("flag: no-node-damage is on", 0, 60) >= 0);
    /* Laid out: the column 80 px taller than its ScrollView, and card B's new background, not drawn yet, of no size. */
    expect_line("I/ScrollTest: laid out over=80 cardB=ColorDrawable bounds=[0,0][0,0]", &at, 120);
    line = wait_line("I/ScrollTest: shown ", 0, 60);
    CHECK(line >= 0 && rect_in(line_at(line), "plain", plain) && rect_in(line_at(line), "cropped", cropped));
    settle();
    write_picture(no_damage ? "scroll-nodamage-1-shown" : "scroll-1-shown");
    /* The picture in the padding of the ImageView that does not crop to it, not in that of the one that does; in both middles. */
    CHECK(pixel(plain[0] + 5, plain[1] + 5) == 0xE0A000 && pixel(plain[0] + plain[2] / 2, plain[1] + plain[3] / 2) == 0xE0A000);
    CHECK(pixel(cropped[0] + 5, cropped[1] + 5) == 0x2060C0 && pixel(cropped[0] + cropped[2] / 2, cropped[1] + cropped[3] / 2) == 0xE0A000);
    /* F12: the app scrolls to the bottom, and the cards come into view. */
    megler_key(142, true);
    megler_key(142, false);
    line = wait_line("I/ScrollTest: scrolled y=80 range=80 ", 0, 60);
    CHECK(line >= 0 && rect_in(line_at(line), "a", a) && rect_in(line_at(line), "b", b));
    settle();
    write_picture(no_damage ? "scroll-nodamage-2-bottom" : "scroll-2-bottom");
    say("  scrolled to the bottom: card A at %d,%d %dx%d shows %06x beside its button and %06x in it; card B at %d,%d %dx%d %06x and %06x",
        a[0], a[1], a[2], a[3], (unsigned)pixel(a[0] + 6, a[1] + a[3] / 2), (unsigned)pixel(a[0] + a[2] / 2, a[1] + a[3] / 2),
        b[0], b[1], b[2], b[3], (unsigned)pixel(b[0] + 6, b[1] + b[3] / 2), (unsigned)pixel(b[0] + b[2] / 2, b[1] + b[3] / 2));
    /* Each card: its own colour beside its button (12 px of it to the button's left), and the button green in the middle. */
    CHECK(a[2] > 0 && pixel(a[0] + 6, a[1] + a[3] / 2) == 0x604080 && pixel(a[0] + a[2] / 2, a[1] + a[3] / 2) == 0x21C063);
    CHECK(b[2] > 0 && pixel(b[0] + 6, b[1] + b[3] / 2) == 0x406080 && pixel(b[0] + b[2] / 2, b[1] + b[3] / 2) == 0x21C063);
    /* And the red square in each card's top left corner, cut by the outline: card A's, 2 px inside the card, leaves the corner's
       first two rows and columns to the screen's colour beneath; card B's plain colour's, the card's bounds, cuts nothing. */
    CHECK(pixel(a[0], a[1]) == 0x0A1014 && pixel(a[0] + 1, a[1] + 1) == 0x0A1014 && pixel(a[0] + 2, a[1] + 2) == 0xC02020);
    CHECK(pixel(b[0], b[1]) == 0xC02020 && pixel(b[0] + 10, b[1] + 10) == 0xC02020);
    /*
     * A TextureView turned by 20 degrees and set back, shrunk to half its width, and moved by offsetLeftAndRight (F10, Main.texture):
     * it draws by calls in its parent's list, and the frame walk leaves what changed in a View's list to the View, which said where it
     * is alone: the corners of a turned video, the sides of a shrunk one, stayed on the screen.
     */
    {
        const u32 page = 0x0A1014, colour = 0xE0A000;
        int t[4] = { 0, 0, 0, 0 }, cx, cy, step;
        megler_key(140, true);
        megler_key(140, false);
        line = wait_line("I/ScrollTest: texture shown at=", 0, 60);
        CHECK(line >= 0 && rect_in(line_at(line), "at", t) && t[2] == 100 && t[3] == 60);
        cx = t[0] + 50;
        cy = t[1] + 30;
        settle();
        CHECK(pixel(cx - 45, cy - 25) == colour && pixel(cx - 36, cy - 43) == page);
        for (step = 2; step <= 6; step++) {
            char want[48];
            snprintf(want, sizeof(want), "I/ScrollTest: texture step %d", step);
            megler_key(140, true);
            megler_key(140, false);
            CHECK(wait_line(want, 0, 60) >= 0);
            settle();
            if (step == 2) {          /* turned: a corner of it above its box, a corner of its box the page's */
                CHECK(pixel(cx - 36, cy - 43) == colour && pixel(cx - 47, cy - 27) == page);
            } else if (step == 3) {   /* set back */
                CHECK(pixel(cx - 36, cy - 43) == page && pixel(cx + 36, cy + 43) == page && pixel(cx - 45, cy - 25) == colour);
            } else if (step == 4) {   /* shrunk */
                CHECK(pixel(cx - 40, cy) == page && pixel(cx + 40, cy) == page && pixel(cx, cy) == colour);
            } else if (step == 5) {   /* moved */
                CHECK(pixel(cx, cy) == page && pixel(cx - 20, cy) == page && pixel(cx - 150, cy) == colour);
            } else {                  /* taken away */
                CHECK(pixel(cx - 150, cy) == page && pixel(cx, cy) == page);
            }
        }
        say("  a TextureView turned, set back, shrunk, moved and taken away: nothing of it left where it was");
    }
    /*
     * A keyboard and a mouse, as Android has them (issue #84): F11 with Shift held comes with its meta state; the wheel a
     * notch away from the user over the list scrolls it 64 px back (its vertical scroll factor at 160 dpi), and F11 says so;
     * the mouse moved over the top part with no button down is a hover there, ENTER (9) and MOVE (7) of a mouse, and leaving
     * it EXIT (10). Before, a key's meta state was 0, the wheel was dropped and a mouse was only a finger.
     */
    megler_key_meta(141, true, 0x41);
    megler_key_meta(141, false, 0x41);
    CHECK(wait_line("I/ScrollTest: key F11 shift=true y=80", 0, 60) >= 0);
    megler_mouse(MEGLER_MOUSE_WHEEL, 100.0f, 200.0f, 1.0f);
    megler_key(141, true);
    megler_key(141, false);
    CHECK(wait_line("I/ScrollTest: key F11 shift=false y=16", 0, 60) >= 0);
    megler_mouse(MEGLER_MOUSE_HOVER, 100.0f, 100.0f, 0.0f);
    megler_mouse(MEGLER_MOUSE_HOVER, 110.0f, 100.0f, 0.0f);
    CHECK(wait_line("I/ScrollTest: hover action=9 mouse=true", 0, 60) >= 0);
    CHECK(wait_line("I/ScrollTest: hover action=7 mouse=true", 0, 60) >= 0);
    megler_mouse(MEGLER_MOUSE_LEAVE, 0.0f, 0.0f, 0.0f);
    CHECK(wait_line("I/ScrollTest: hover action=10 mouse=true", 0, 60) >= 0);
    /*
     * A game controller (issue #91): said by the shell, it is an InputDevice the app's listener hears of, a gamepad and a
     * joystick with its axes' ranges and its buttons; its A a key of its own device and source (KEYBOARD | GAMEPAD), which the
     * app leaves unhandled and which comes again as the D-pad's centre with FLAG_FALLBACK, as Generic.kcm has it; its sticks,
     * triggers and hat ACTION_MOVE of SOURCE_JOYSTICK, each trigger as LTRIGGER and BRAKE. Before there was the touch screen
     * alone, and nothing of a controller reached an app. (Its first press shows where the focus is, the window being in the
     * touch mode, and is no press of the centre there, as on Android: megler.ViewRoot.key. The second is.)
     */
    {
        const float axes[MEGLER_GAMEPAD_AXES] = { 0.5f, -1.0f, 0.0f, 0.0f, 0.25f, 0.0f, 1.0f, 0.0f };
        megler_input_device(MEGLER_DEVICE_ID_GAMEPADS, MEGLER_DEVICE_GAMEPAD, true, "Test pad", 0x045e, 0x02ea);
        CHECK(wait_line("I/ScrollTest: device added id=16 gamepad=true joystick=true name=Test pad vendor=45e controller=1 x=true hasA=true", 0, 60) >= 0);
        megler_device_key(MEGLER_DEVICE_ID_GAMEPADS, 96, true, 0);
        megler_device_key(MEGLER_DEVICE_ID_GAMEPADS, 96, false, 0);
        CHECK(wait_line("I/ScrollTest: key BUTTON_A down=true repeat=0 longpress=false device=16 source=0x501 fallback=false ctrl=false", 0, 60) >= 0);
        CHECK(wait_line("I/ScrollTest: key DPAD_CENTER down=false repeat=0 longpress=false device=16 source=0x501 fallback=true ctrl=false", 0, 60) >= 0);
        CHECK(find_line("I/ScrollTest: key DPAD_CENTER down=true", 0) < 0);
        megler_device_key(MEGLER_DEVICE_ID_GAMEPADS, 96, true, 0);
        megler_device_key(MEGLER_DEVICE_ID_GAMEPADS, 96, false, 0);
        CHECK(wait_line("I/ScrollTest: key DPAD_CENTER down=true repeat=0 longpress=false device=16 source=0x501 fallback=true ctrl=false", 0, 60) >= 0);
        megler_gamepad_axes(MEGLER_DEVICE_ID_GAMEPADS, axes);
        CHECK(wait_line("I/ScrollTest: joystick device=16 x=0.5 y=-1.0 z=0.0 rz=0.0 lt=0.25 brake=0.25 rt=0.0 hatx=1.0 haty=0.0", 0, 60) >= 0);
        megler_input_device(MEGLER_DEVICE_ID_GAMEPADS, MEGLER_DEVICE_GAMEPAD, false, NULL, 0, 0);
        CHECK(wait_line("I/ScrollTest: device removed id=16 listed=false", 0, 60) >= 0);
    }
    /*
     * A keyboard's key held (issue #84): its downs after the first are its repeats, the first of them a long press, with the
     * keyboard's device and Ctrl held matching hasModifiers(META_CTRL_ON), whichever side's it was.
     */
    megler_input_device(MEGLER_DEVICE_ID_KEYBOARD, MEGLER_DEVICE_KEYBOARD, true, "Keyboard", 0, 0);
    CHECK(wait_line("I/ScrollTest: device added id=2 gamepad=false", 0, 60) >= 0);
    megler_key_meta(54, true, 0x3000);
    megler_key_meta(54, true, 0x3000);
    megler_key_meta(54, false, 0x3000);
    CHECK(wait_line("I/ScrollTest: key Z down=true repeat=0 longpress=false device=2 source=0x101 fallback=false ctrl=true", 0, 60) >= 0);
    CHECK(wait_line("I/ScrollTest: key Z down=true repeat=1 longpress=true device=2 source=0x101 fallback=false ctrl=true", 0, 60) >= 0);
    /*
     * A mouse's right button over the top part (issue #84): a press of SOURCE_MOUSE and TOOL_TYPE_MOUSE with the button held,
     * ACTION_BUTTON_PRESS of that button, and at its release ACTION_BUTTON_RELEASE and the up. It was a finger's touch.
     */
    megler_mouse(MEGLER_MOUSE_BUTTONS, 100.0f, 100.0f, (float)MEGLER_BUTTON_SECONDARY);
    megler_mouse(MEGLER_MOUSE_BUTTONS, 100.0f, 100.0f, 0.0f);
    CHECK(wait_line("I/ScrollTest: touch action=0 mouse=true tool=3 buttons=2", 0, 60) >= 0);
    CHECK(wait_line("I/ScrollTest: button press 2 state=2 mouse=true", 0, 60) >= 0);
    CHECK(wait_line("I/ScrollTest: button release 2 state=0 mouse=true", 0, 60) >= 0);
    CHECK(wait_line("I/ScrollTest: touch action=1 mouse=true tool=3 buttons=0", 0, 60) >= 0);
    /* (The core keeps the shell's devices across runs: the next run of this test starts without the keyboard again.) */
    megler_input_device(MEGLER_DEVICE_ID_KEYBOARD, MEGLER_DEVICE_KEYBOARD, false, NULL, 0, 0);
    CHECK(wait_line("I/ScrollTest: device removed id=2 listed=false", 0, 60) >= 0);
    /*
     * Two views over a group, in its overlay (F8, Main.overlay): once they have been drawn there one is moved and the other is given
     * another colour. Both stood as they were first drawn.
     */
    {
        int o[4] = { 0, 0, 0, 0 };
        megler_key(138, true);
        megler_key(138, false);
        line = wait_line("I/ScrollTest: overlay anew=", 0, 60);
        CHECK(line >= 0 && strstr(line_at(line), "overlay anew=true ") != NULL && rect_in(line_at(line), "host", o));
        settle();
        CHECK(o[2] == 120 && pixel(o[0] + 60, o[1] + 20) == 0xC06020 && pixel(o[0] + 20, o[1] + 20) != 0xC06020);
        CHECK(o[2] == 120 && pixel(o[0] + 100, o[1] + 20) == 0x20C0A0);
        say("  a group's overlay: the view moved there and the one drawn anew are seen as they are now");
    }
    /*
     * Views with display lists of their own invalidated while hidden under a GONE or transparent parent, or clipped outside
     * their parent (F9, Main.unseen): no frame scheduled and no hidden list recorded while unseen, and both drawn once shown.
     */
    {
        int h[4] = { 0, 0, 0, 0 }, cb[4] = { 0, 0, 0, 0 };
        megler_key(139, true);
        megler_key(139, false);
        line = wait_line("I/ScrollTest: unseen quiet=", 0, 60);
        CHECK(line >= 0 && strstr(line_at(line), "unseen quiet=true ") != NULL);
        CHECK(line >= 0 && rect_in(line_at(line), "holder", h) && rect_in(line_at(line), "clip", cb));
        settle();
        CHECK(h[2] == 60 && h[3] == 40 && pixel(h[0] + 30, h[1] + 20) == 0x30D0A0);
        CHECK(cb[2] == 60 && cb[3] == 40 && pixel(cb[0] + 30, cb[1] + 20) == 0x40C0E0);
        say("  unseen views (GONE, alpha 0, clipped off): no frames scheduled while unseen, both drawn once shown");
    }
    /*
     * What is drawn though nobody sees it there (F7, Main.elsewhere): a list out of sight goes on scrolling itself, and a view drawn
     * through its ghost shows what changes in it.
     */
    {
        int g[4] = { 0, 0, 0, 0 };
        megler_key(137, true);
        megler_key(137, false);
        line = wait_line("I/ScrollTest: elsewhere scrolled=", 0, 60);
        CHECK(line >= 0 && strstr(line_at(line), "elsewhere scrolled=90 ") != NULL);
        CHECK(line >= 0 && strstr(line_at(line), " anew=true ") != NULL);
        CHECK(line >= 0 && rect_in(line_at(line), "shared", g));
        settle();
        CHECK(g[2] == 60 && g[3] == 40 && pixel(g[0] + 30, g[1] + 20) == 0xC0A030);
        say("  a list scrolling out of sight gets where it goes; a view drawn through its ghost shows what changes in it");
    }
    back_and_end("I/ScrollTest: destroyed", &at);
    say_app_lines("/ScrollTest: ");
    return g_failed;
}

/* ------------------------------------------------------------- the keyboard */

/* Waits until the app has asked for the keyboard `count` times in all, a few seconds at most. */
static bool shown_times(i32 count)
{
    int tries;
    for (tries = 0; tries < 1000 && K.shown < count && running(); tries++) mg_sleep_ns(10000000ull);
    return K.shown == count;
}

/* Waits until the app has asked for the keyboard of the same field once more (MEGLER_KEYBOARD_F_AGAIN) `count` times in all, or more. */
static bool again_times(i32 count)
{
    int tries;
    for (tries = 0; tries < 1000 && K.again < count && running(); tries++) mg_sleep_ns(10000000ull);
    return K.again >= count;
}

/* A key typed with the left Ctrl held, as the Windows shell sends one (META_CTRL_ON | META_CTRL_LEFT_ON). */
static void ctrl_key(int code)
{
    megler_key_meta(code, true, 0x3000);
    megler_key_meta(code, false, 0x3000);
}

/* Waits until the app has written to the host's clipboard `count` times in all, a few seconds at most. */
static bool clipboard_writes(i32 count)
{
    int tries;
    for (tries = 0; tries < 1000 && CB.writes < count && running(); tries++) mg_sleep_ns(10000000ull);
    return CB.writes == count;
}

/* Another app's copy in the host's clipboard (NULL: emptied). */
static void clipboard_holds(const u16 *text, i32 len)
{
    if (len) memcpy(CB.text, text, (size_t)len * sizeof(u16));
    CB.len = len;
}

/* An input method of the shell's (megler.h, megler_text_edit), played by the test in the "typing" screen's fields: it asks, composes, corrects and takes away, in whole characters. */
static volatile i32 g_moved;
static void MEGLER_CB method_moved(void *user) { (void)user; mg_atomic_add(&g_moved, 1); }

/* The field as it is said to be: where the selection starts, how much is before, in and after it. */
static bool field_is(megler_text_state *s, int position, int before, int selected, int after)
{
    const bool ok = megler_text_state_read(s, 20000);
    if (ok && s->field && s->position == position && s->before_n == before && s->selected_n == selected && s->after_n == after) return true;
    say("  the field is said to be: %s, field %d, at %d, %d before, %d selected, %d after", ok ? "known" : "not known", ok ? s->field : 0, ok ? s->position : 0, ok ? s->before_n : 0, ok ? s->selected_n : 0,
        ok ? s->after_n : 0);
    return false;
}

static void method_in_fields(const int name[4], const int echo[4], const int secret[4], int *at)
{
    static megler_text_state s;
    i32 shown, moved;
    int field;
    say("an input method in the fields: composed, corrected, asked");
    CHECK(!megler_text_state_read(&s, 0) || !s.field);
    megler_text_watch(method_moved, NULL);
    CHECK(field_is(&s, 1, 1, 0, 8) && s.before[0] == '#' && s.after[0] == 0x436 && s.after[7] == '?' && s.caps == 0);
    field = s.field;
    megler_text_edit(field, MEGLER_EDIT_SELECT, NULL, 0, 9);
    CHECK(field_is(&s, 0, 0, 9, 0) && s.selected[1] == 0x436);
    megler_text_edit(field, MEGLER_EDIT_COMMIT, "", 1, 0);
    expect_line("I/DemoTest: typing: name=\"\" cursor=0", at, 30);
    /* A word as it is typed, and what it is corrected to. */
    megler_text_edit(field, MEGLER_EDIT_COMPOSE, "he", 1, 0);
    expect_line("I/DemoTest: typing: name=\"he\" cursor=2", at, 30);
    megler_text_edit(field, MEGLER_EDIT_COMPOSE, "hel", 1, 0);
    expect_line("I/DemoTest: typing: name=\"hel\" cursor=3", at, 30);
    CHECK(field_is(&s, 3, 3, 0, 0) && s.before[2] == 'l');
    megler_text_edit(field, MEGLER_EDIT_COMMIT, "Hello ", 1, 0);
    expect_line("I/DemoTest: typing: name=\"Hello \" cursor=6", at, 30);
    /* An emoji is one character, and one goes. */
    megler_text_edit(field, MEGLER_EDIT_COMPOSE, "\xF0\x9F\x98\x80z", 1, 0);
    megler_text_edit(field, MEGLER_EDIT_FINISH, NULL, 0, 0);
    expect_line("I/DemoTest: typing: name=\"Hello \xF0\x9F\x98\x80z\" cursor=9", at, 30);
    CHECK(field_is(&s, 8, 8, 0, 0) && s.before[6] == 0x1F600);
    megler_text_edit(field, MEGLER_EDIT_SELECT, NULL, 7, 7);
    CHECK(field_is(&s, 7, 7, 0, 1) && s.after[0] == 'z');
    megler_text_edit(field, MEGLER_EDIT_DELETE, NULL, 1, 1);
    expect_line("I/DemoTest: typing: name=\"Hello \" cursor=6", at, 30);
    megler_text_edit(field, MEGLER_EDIT_DELETE, NULL, 0, 5);
    CHECK(field_is(&s, 6, 6, 0, 0));
    /* A word gone back to. */
    megler_text_edit(field, MEGLER_EDIT_REGION, NULL, 0, 5);
    megler_text_edit(field, MEGLER_EDIT_COMMIT, "Howdy", 1, 0);
    expect_line("I/DemoTest: typing: name=\"Howdy \" cursor=5", at, 30);
    CHECK(field_is(&s, 5, 5, 0, 1));
    /* What is composed goes on while the keyboard types as ever. */
    megler_text_commit("!");
    expect_line("I/DemoTest: typing: name=\"Howdy! \" cursor=6", at, 30);
    CHECK(field_is(&s, 6, 6, 0, 1));
    mg_sleep_ns(200000000ull);
    CHECK(g_moved == 0);
    /* The cursor moved by a key is not the method's doing. */
    moved = g_moved;
    megler_text_key(MEGLER_TEXT_LEFT);
    {
        int i;
        for (i = 0; i < 1500 && g_moved == moved && running(); i++) mg_sleep_ns(10000000ull);
    }
    CHECK(g_moved == moved + 1 && field_is(&s, 5, 5, 0, 2));
    /* A word not finished as the user touches another place stays as it was typed, and what comes next goes in there. */
    megler_text_edit(field, MEGLER_EDIT_SELECT, NULL, 7, 7);
    megler_text_edit(field, MEGLER_EDIT_COMPOSE, "yo", 1, 0);
    expect_line("I/DemoTest: typing: name=\"Howdy! yo\" cursor=9", at, 30);
    settle();
    shown = K.shown;
    tap(name[0] + 3, name[1] + name[3] / 2);
    CHECK(shown_times(shown + 1));
    settle();
    CHECK(megler_text_state_read(&s, 20000) && s.field && s.field != field && s.position == 0 && s.after_n == 9);
    megler_text_edit(s.field, MEGLER_EDIT_COMMIT, "-", 1, 0);
    expect_line("I/DemoTest: typing: name=\"-Howdy! yo\" cursor=1", at, 30);
    settle();
    /* Another field: what was meant for the one before does not come there. This one's app sets its text back after each letter, and what is composed is composed on. */
    shown = K.shown;
    tap(echo[0] + 60, echo[1] + echo[3] / 2);
    CHECK(shown_times(shown + 1));
    settle();
    megler_text_edit(field, MEGLER_EDIT_COMMIT, "zzz", 1, 0);
    CHECK(megler_text_state_read(&s, 20000) && s.field && s.field != field && s.before_n + s.after_n == 3);
    megler_text_edit(s.field, MEGLER_EDIT_SELECT, NULL, 3, 3);
    megler_text_edit(s.field, MEGLER_EDIT_COMPOSE, "d", 1, 0);
    expect_line("I/DemoTest: typing: echo set back \"abcd\" cursor=4", at, 30);
    settle();
    megler_text_edit(s.field, MEGLER_EDIT_COMPOSE, "de", 1, 0);
    expect_line("I/DemoTest: typing: echo set back \"abcde\" cursor=5", at, 30);
    settle();
    megler_text_edit(s.field, MEGLER_EDIT_COMMIT, "DEF", 1, 0);
    expect_line("I/DemoTest: typing: echo set back \"abcDEF\" cursor=6", at, 30);
    settle();
    megler_text_watch(NULL, NULL);
    /* The first field as it was. */
    shown = K.shown;
    tap(name[0] + 60, name[1] + name[3] / 2);
    CHECK(shown_times(shown + 1));
    settle();
    ctrl_key(29);
    megler_text_commit("#\xD0\xB6HeXll!?");
    expect_line("I/DemoTest: typing: name=\"#\xD0\xB6HeXll!?\" cursor=9", at, 30);
    (void)secret;
}

/*
 * The row "typing" of the demos list opens a screen with four text fields and a box of one digit (core/tests/app/demos,
 * Typing). The test is the keyboard: a touch of a field must ask for it, with the field's kind; what it then sends must
 * arrive in the field, in order, text and editing keys alike; and the field's own pixels must show it.
 */
static void type_into_fields(const int row[4], int *at)
{
    int name[4], number[4], secret[4], note[4], code[4], echo[4], query[4], layout, typed, fewer;
    i32 shown, hidden, again;
    memset(name, 0, sizeof(name));
    memset(code, 0, sizeof(code));
    memset(echo, 0, sizeof(echo));
    say("the keyboard: text typed into the demos app's fields");
    /* Typed while no field has the focus: it goes nowhere, and the framework's log says so (megler.InputMethods in the overlay). */
    megler_text_commit("x");
    expect_line("java: the first thing the keyboard sent (text) reached the core and waits for the app's main thread", at, 30);
    expect_line("I/Megler: keyboard: the first thing the keyboard sent, typed text (1 character), finds megler.DecorView, which takes no text: it goes there as keys", at, 30);
    tap(row[0] + row[2] / 2, row[1] + row[3] * 7 + row[3] / 2);
    expect_line("I/DemoTest: list: clicked row 7 \"typing\"", at, 30);
    /* A field that sets its selection again in its onSelectionChanged, as WhatsApp's MentionableEntry does: told once a
       selection has moved, with its new ends, and not when it stays (it was told of each end, again and again, until the
       stack ran out). */
    expect_line("I/DemoTest: typing: selection calls=3 3,3 8,8 11,11 at 11,11", at, 30);
    expect_line("I/DemoTest: typing: created", at, 30);
    layout = wait_line("I/DemoTest: typing: layout name=", *at, 30);
    CHECK(layout >= 0 && rect_in(line_at(layout), "name", name) && rect_in(line_at(layout), "number", number) && rect_in(line_at(layout), "secret", secret)
          && rect_in(line_at(layout), "note", note) && rect_in(line_at(layout), "code", code) && rect_in(line_at(layout), "echo", echo)
          && rect_in(line_at(layout), "query", query));
    settle();
    if (layout < 0) return;

    /* A touch of the first field: the keyboard is asked for, for a line of text whose Enter is Done, on the app's main thread and not on this one. */
    shown = K.shown;
    tap(name[0] + 60, name[1] + name[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT && K.flags == 0 && K.enter == MEGLER_ENTER_DONE);
    CHECK(K.thread != 0 && K.thread != mg_thread_self_id());
    settle();
    CHECK(count_colour(name, 0x102030) == 0);
    /* The keyboard comes up and says how much it covers before anything is typed, as a phone's shell does. */
    megler_keyboard_height(g_screen_h * 2 / 5);
    /* It comes as an inset animation of the keyboard's type (WindowInsetsAnimation, through the views' callbacks, as
       React Native's keyboard controller is moved by): prepared, started with the bounds none and its height, frames of
       its progress, ended. */
    {
        char start[128];
        snprintf(start, sizeof(start), "I/DemoTest: typing: ime start lower=0 upper=%d duration=250", g_screen_h * 2 / 5);
        expect_line("I/DemoTest: typing: ime prepare type=8", at, 30);
        expect_line(start, at, 30);
        expect_line("I/DemoTest: typing: ime end type=8 fraction=1.0 steps=several", at, 30);
        CHECK(find_line("I/MeglerViews: the keyboard comes as an inset animation of 250 ms to the views' callbacks (WindowInsetsAnimation)", 0) >= 0);
    }
    settle();
    /* Text, as the keyboard commits it. */
    megler_text_commit("Hello");
    expect_line("I/DemoTest: typing: name=\"Hello\" cursor=5", at, 30);
    /* The log's next word on it: once it reaches a field, which one and what the text's length did; the text itself is not there. */
    expect_line("I/Megler: keyboard: typed text (5 characters) now goes to android.widget.EditText, which has the focus and an input connection; "
                "its text was 0 characters long and is 5 now", at, 30);
    settle();
    write_picture("demos-8-typed");
    typed = count_colour(name, 0x102030);
    CHECK(typed > 0);
    /* Backspace: one letter fewer, in the text and in the picture (the stand-in draws a box a letter). */
    megler_text_key(MEGLER_TEXT_BACKSPACE);
    expect_line("I/DemoTest: typing: name=\"Hell\" cursor=4", at, 30);
    settle();
    fewer = count_colour(name, 0x102030);
    say("  the field's own pixels: %d of the text's colour for \"Hello\", %d for \"Hell\"", typed, fewer);
    CHECK(fewer > 0 && fewer * 5 == typed * 4);
    /* The cursor keys, which go as keys, between two pieces of text: everything arrives in the order it was sent. */
    megler_text_key(MEGLER_TEXT_LEFT);
    megler_text_key(MEGLER_TEXT_LEFT);
    megler_text_commit("X");
    expect_line("I/DemoTest: typing: name=\"HeXll\" cursor=3", at, 30);
    megler_text_key(MEGLER_TEXT_HOME);
    megler_text_commit("\xD0\x81\xD0\xB6");                     /* two Cyrillic letters, UTF-8 */
    expect_line("I/DemoTest: typing: name=\"\xD0\x81\xD0\xB6HeXll\" cursor=2", at, 30);
    megler_text_key(MEGLER_TEXT_END);
    megler_text_key(MEGLER_TEXT_DELETE);                              /* nothing after the end to delete */
    megler_text_commit("!");
    expect_line("I/DemoTest: typing: name=\"\xD0\x81\xD0\xB6HeXll!\" cursor=8", at, 30);
    megler_text_key(MEGLER_TEXT_HOME);
    megler_text_key(MEGLER_TEXT_DELETE);
    expect_line("I/DemoTest: typing: name=\"\xD0\xB6HeXll!\" cursor=0", at, 30);
    /* Enter in a field of one line is the field's action: IME_ACTION_DONE, 6. */
    megler_text_key(MEGLER_TEXT_ENTER);
    expect_line("I/DemoTest: typing: action name 6", at, 30);
    /* Done put the keyboard away: the shell says it covers nothing now. */
    megler_keyboard_height(0);
    settle();

    /* Another field: asked again, for a number with a decimal point, whose Enter is Next. */
    shown = K.shown;
    tap(number[0] + 60, number[1] + number[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_NUMBER && K.flags == MEGLER_KEYBOARD_F_DECIMAL && K.enter == MEGLER_ENTER_NEXT);
    megler_text_commit("4");
    megler_text_commit("2.5");
    expect_line("I/DemoTest: typing: number=\"42.5\"", at, 30);
    /* A password. */
    shown = K.shown;
    tap(secret[0] + 60, secret[1] + secret[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_PASSWORD);
    megler_text_commit("pw");
    expect_line("I/DemoTest: typing: secret=\"pw\"", at, 30);
    megler_text_key(MEGLER_TEXT_BACKSPACE);
    megler_text_commit("w");
    expect_line("I/DemoTest: typing: secret=\"pw\"", at, 30);
    /* A note of several lines: Enter is a new line there, and the keyboard is told so. */
    shown = K.shown;
    tap(note[0] + 60, note[1] + 30);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT && K.flags == (MEGLER_KEYBOARD_F_MULTILINE | MEGLER_KEYBOARD_F_CAP_SENTENCES) && K.enter == MEGLER_ENTER_NEWLINE);
    /* The password field left says (in numbers only) that it holds what the keyboard typed. */
    expect_line("keyboard: the password field android.widget.EditText holds what the keyboard typed (2 characters)", at, 30);
    megler_text_commit("one");
    megler_text_key(MEGLER_TEXT_ENTER);
    megler_text_commit("two");
    expect_line("I/DemoTest: typing: note=\"one|two\" cursor=7", at, 30);
    settle();
    write_picture("demos-9-fields");
    /* A box of one digit as Viber's activation code is made of (EnterCodeEditTextLayout), told setTextIsSelectable(false): a
       touch asks for the keyboard, for a number, and what it sends arrives. Such a box took no touch at all (0.1.0.699). */
    shown = K.shown;
    tap(code[0] + code[2] / 2, code[1] + code[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_NUMBER && K.flags == 0);
    megler_text_commit("7");
    expect_line("I/DemoTest: typing: code=\"7\" cursor=1", at, 30);
    /*
     * A field whose app sets its text back after each change, a turn later, with the cursor at its end -- the Google app's
     * Gemini field does, and setText restarts the input each time. The text comes in order, and after each character the
     * keyboard is asked for the field once more, not afresh: the field is as the keyboard left it, and a shell that began its
     * text afresh would tell the phone's keyboard after every letter that what it typed was gone (Gemini's text came out
     * reversed on an HP Elite x3, 0.1.0.739).
     */
    shown = K.shown;
    tap(echo[0] + 60, echo[1] + echo[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT && K.flags == 0);
    settle();
    shown = K.shown;
    again = K.again;
    megler_text_commit("a");
    expect_line("I/DemoTest: typing: echo set back \"a\" cursor=1", at, 30);
    megler_text_commit("b");
    expect_line("I/DemoTest: typing: echo set back \"ab\" cursor=2", at, 30);
    megler_text_commit("c");
    expect_line("I/DemoTest: typing: echo set back \"abc\" cursor=3", at, 30);
    CHECK(again_times(again + 3));
    mg_sleep_ns(300000000ull);
    settle();
    say("  a field set back after each character: asked for %d times afresh and %d times once more meanwhile", (int)(K.shown - shown), (int)(K.again - again));
    CHECK(K.shown == shown && K.again_wrong == 0);

    /*
     * A search box of several lines whose Enter is Search (it takes IME_FLAG_NO_ENTER_ACTION off, as Google Play's search
     * box has none): Enter is the search -- the action, 3, then the Enter key it stands for, which the listener sees as
     * IME_NULL, 0, as on Android -- and no line end goes into the text: what is typed next follows "cats" on its line. Until
     * 0.1.0.794 the framework made a new line of Enter in any field of several lines without that flag, and Google Play
     * never searched.
     */
    shown = K.shown;
    tap(query[0] + 60, query[1] + query[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT && K.flags == MEGLER_KEYBOARD_F_MULTILINE && K.enter == MEGLER_ENTER_SEARCH);
    settle();
    megler_text_commit("cats");
    expect_line("I/DemoTest: typing: query=\"cats\" cursor=4", at, 30);
    megler_text_key(MEGLER_TEXT_ENTER);
    expect_line("I/DemoTest: typing: action query 3", at, 30);
    expect_line("I/DemoTest: typing: action query 0", at, 30);
    megler_text_commit("?");
    expect_line("I/DemoTest: typing: query=\"cats?\" cursor=5", at, 30);
    settle();

    /* The keyboard says how much of the surface it covers, then that the user put it away: the app goes on, and the next touch of a field asks again. */
    hidden = K.hidden;
    megler_keyboard_height(g_screen_h * 2 / 5);
    mg_sleep_ns(300000000ull);
    megler_keyboard_closed();
    megler_keyboard_height(0);
    mg_sleep_ns(300000000ull);
    settle();
    CHECK(running() && K.hidden == hidden);
    shown = K.shown;
    tap(name[0] + 60, name[1] + name[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT);
    settle();
    /*
     * The field that has the keyboard, touched where its cursor already is: the keyboard is asked for once more as it is
     * (MEGLER_KEYBOARD_F_AGAIN, with the field's own three) and not afresh, so that a shell's keyboard keeps what it is
     * composing (megler.h; issue #7). The first touch here puts the cursor at the text's end, wherever the touch before
     * left it; the second finds it there. (A touch of the field that has the focus asks twice, at the touch and at its
     * click: one more or two.)
     */
    tap(name[0] + name[2] - 8, name[1] + name[3] / 2);
    mg_sleep_ns(300000000ull);
    settle();
    shown = K.shown;
    again = K.again;
    tap(name[0] + name[2] - 8, name[1] + name[3] / 2);
    CHECK(again_times(again + 1));
    mg_sleep_ns(300000000ull);
    settle();
    CHECK(K.shown == shown && K.again_wrong == 0);
    /* What the keyboard then types goes in at the cursor, and the field is as the keyboard left it: touched there, once more. */
    megler_text_commit("?");
    expect_line("I/DemoTest: typing: name=\"\xD0\xB6HeXll!?\" cursor=8", at, 30);
    again = K.again;
    tap(name[0] + name[2] - 8, name[1] + name[3] / 2);
    CHECK(again_times(again + 1));
    mg_sleep_ns(300000000ull);
    settle();
    CHECK(K.shown == shown && K.again_wrong == 0);
    /* Touched at its beginning the cursor moves there: the keyboard begins afresh (and the touch's click asks once more). */
    again = K.again;
    tap(name[0] + 3, name[1] + name[3] / 2);
    CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_TEXT && K.flags == 0);
    CHECK(again_times(again + 1));
    settle();
    megler_text_commit("#");
    expect_line("I/DemoTest: typing: name=\"#\xD0\xB6HeXll!?\" cursor=1", at, 30);
    method_in_fields(name, echo, secret, at);
    /*
     * The clipboard with a keyboard's Ctrl held (issue #109): Ctrl+A and Ctrl+C give the field's text to the host's clipboard,
     * as UTF-16; Ctrl+V pastes another app's text from there over the selection, an emoji's surrogate pair whole, and types
     * no "v"; with the host's read failing it pastes the app's own last copy; with the host's clipboard empty, nothing (and
     * still no "v": the Backspace after it takes the "?"). In the password field Ctrl+C and Ctrl+X give the host nothing and
     * cut nothing, and Ctrl+V pastes. Ctrl+V typed a "v" and copies never left the app before.
     */
    {
        static const u16 copied[] = { '#', 0x436, 'H', 'e', 'X', 'l', 'l', '!', '?' };
        static const u16 other[] = { 'W', 'i', 'n', ' ', 0x2713, ' ', 0xD83D, 0xDE00 };
        static const u16 ok[] = { 'o', 'k' };
        i32 writes = CB.writes;
        say("the clipboard: Ctrl+A, Ctrl+C and Ctrl+V between a field and the host's clipboard");
        ctrl_key(29);                                           /* KEYCODE_A */
        ctrl_key(31);                                           /* KEYCODE_C */
        CHECK(clipboard_writes(writes + 1) && CB.len == 9 && !memcmp(CB.text, copied, sizeof(copied)));
        clipboard_holds(other, 8);
        ctrl_key(50);                                           /* KEYCODE_V */
        expect_line("I/DemoTest: typing: name=\"Win \xE2\x9C\x93 \xF0\x9F\x98\x80\" cursor=8", at, 30);
        CB.fail = 1;
        ctrl_key(29);
        ctrl_key(50);
        expect_line("I/DemoTest: typing: name=\"#\xD0\xB6HeXll!?\" cursor=9", at, 30);
        CB.fail = 0;
        clipboard_holds(NULL, 0);
        ctrl_key(50);
        megler_text_key(MEGLER_TEXT_BACKSPACE);
        expect_line("I/DemoTest: typing: name=\"#\xD0\xB6HeXll!\" cursor=8", at, 30);
        megler_text_commit("?");
        expect_line("I/DemoTest: typing: name=\"#\xD0\xB6HeXll!?\" cursor=9", at, 30);
        CHECK(CB.reads >= 3 && CB.writes == writes + 1);
        shown = K.shown;
        tap(secret[0] + 60, secret[1] + secret[3] / 2);
        CHECK(shown_times(shown + 1) && K.kind == MEGLER_KEYBOARD_PASSWORD);
        settle();
        ctrl_key(29);
        ctrl_key(31);
        ctrl_key(52);                                           /* KEYCODE_X */
        clipboard_holds(ok, 2);
        ctrl_key(50);
        expect_line("I/DemoTest: typing: secret=\"ok\"", at, 30);
        say("  the host's clipboard: %d writes, %d reads", (int)CB.writes, (int)CB.reads);
        CHECK(CB.writes == writes + 1 && find_line("I/DemoTest: typing: secret=\"\"", 0) < 0);
    }
    /* Back: the screen goes, and with it the field that wanted the keyboard. */
    megler_key(4, true);
    megler_key(4, false);
    expect_line("I/DemoTest: typing: destroyed name=\"#\xD0\xB6HeXll!?\"", at, 30);
    settle();
    CHECK(K.hidden > hidden);
    say("  the keyboard was asked for %d times afresh and %d times once more, and sent away %d times", (int)K.shown, (int)K.again, (int)K.hidden);
}

/* The last line from `from` on that holds `text`, or -1. */
static int last_line(const char *text, int from)
{
    int found = -1, i;
    while ((i = find_line(text, found >= 0 ? found + 1 : from)) >= 0) found = i;
    return found;
}

/*
 * Dialogs with a text field, over which the keyboard comes up (core/tests/app/demos, KeyboardDialogs): what each window's
 * softInputMode asks is done, as Android does it. A keyboard that covers 500 of the 800 rows leaves 300.
 *  - The focused field must lie wholly between the top of the screen and the top of the keyboard.
 *  - A dialog that is resized ("top", which asks so; "scroll", which leaves it unspecified and holds a ScrollView) must be
 *    centred in those 300 rows.
 *  - One that is panned ("bottom", which asks so; "theme", which says nothing and has its theme's adjustPan) must keep its
 *    size and be moved up exactly as far as brings its field's bottom edge to the keyboard's top.
 *  - Once the keyboard has gone, each is where it was before.
 * On the phone the shell said the keyboard covered 513 of 1280 rows, and Apktool M's search dialog had its field above the
 * screen's top edge.
 */
static void keyboard_and_dialogs(const int row[4], int *at)
{
    static const char *const tags[] = { "top", "bottom", "scroll", "theme" };
    static const bool panned[] = { false, true, false, true };
    const int kbd = 500, space = g_screen_h - kbd;
    int k;
    say("the keyboard over dialogs: resized, panned, and as the contents or the theme decide");
    tap(row[0] + row[2] / 2, row[1] + row[3] * 8 + row[3] / 2);
    expect_line("I/DemoTest: list: clicked row 8 \"dialogs and the keyboard\"", at, 30);
    expect_line("I/DemoTest: keyboard: created", at, 30);
    for (k = 0; k < 4; k++) {
        char want[80];
        int field0[4] = { 0 }, window0[4] = { 0 }, field[4] = { 0 }, window[4] = { 0 }, line;
        i32 shown;
        snprintf(want, sizeof(want), "I/DemoTest: keyboard: %s field=", tags[k]);
        line = wait_line(want, *at + 1, 30);
        CHECK(line >= 0);
        if (line < 0) return;
        *at = line;
        settle();
        line = last_line(want, *at);
        CHECK(rect_in(line_at(line), "field", field0) && rect_in(line_at(line), "window", window0));
        /* A touch of the field asks for the keyboard; the keyboard says how much it covers. */
        shown = K.shown;
        tap(field0[0] + 30, field0[1] + field0[3] / 2);
        CHECK(shown_times(shown + 1));
        megler_keyboard_height(kbd);
        settle();
        line = last_line(want, *at);
        CHECK(rect_in(line_at(line), "field", field) && rect_in(line_at(line), "window", window));
        say("  %s: the field at rows %d to %d and the window at %d to %d, under a keyboard from row %d; without it %d to %d and %d to %d", tags[k], field[1],
            field[1] + field[3], window[1], window[1] + window[3], space, field0[1], field0[1] + field0[3], window0[1], window0[1] + window0[3]);
        CHECK(field[1] >= 0 && field[1] + field[3] <= space);
        if (panned[k]) {
            CHECK(field[1] + field[3] == space && window[3] == window0[3]);
        } else {
            CHECK(window[3] <= space && abs(window[1] - (space - window[3]) / 2) <= 1);
        }
        /* The keyboard put away by the user: the dialog goes back where it was. Back then closes it, and the next one comes. */
        megler_keyboard_closed();
        megler_keyboard_height(0);
        settle();
        line = last_line(want, *at);
        CHECK(rect_in(line_at(line), "field", field) && rect_in(line_at(line), "window", window));
        CHECK(field[1] == field0[1] && window[1] == window0[1] && window[3] == window0[3]);
        megler_key(4, true);
        megler_key(4, false);
        snprintf(want, sizeof(want), "I/DemoTest: keyboard: %s closed", tags[k]);
        expect_line(want, at, 30);
    }
    expect_line("I/DemoTest: keyboard: all shown", at, 30);
    settle();
    megler_key(4, true);
    megler_key(4, false);
    settle();
}

/* ------------------------------------------------------------------ demos */

/* The last picture, kept: to be compared with a later one. */
static u8 *snapshot(void)
{
    u8 *copy = NULL;
    mg_lock_acquire(&W.lock);
    if (W.pixels) {
        copy = (u8 *)mg_alloc((size_t)W.stride * (size_t)W.height);
        memcpy(copy, W.pixels, (size_t)W.stride * (size_t)W.height);
    }
    mg_lock_release(&W.lock);
    return copy;
}

/* How many pixels of a rectangle differ between a kept picture and the last one. */
/* So many pixels at the right edge are not compared: a list's scroll bar is there for a while after the list comes and after it is scrolled. */
static int g_bar;

static int count_changed(const u8 *before, const int r[4])
{
    int x, y, n = 0;
    if (!before) return 0;
    mg_lock_acquire(&W.lock);
    for (y = r[1]; y < r[1] + r[3]; y++)
        for (x = r[0]; x < r[0] + r[2]; x++)
            if (x >= 0 && y >= 0 && x < W.width - g_bar && y < W.height
                && memcmp(before + (size_t)y * (size_t)W.stride + 4 * (size_t)x, W.pixels + (size_t)y * (size_t)W.stride + 4 * (size_t)x, 3) != 0)
                n++;
    mg_lock_release(&W.lock);
    return n;
}

/* The smallest rectangle that holds every pixel that differs between a kept picture and the last one; false when none does. */
static bool changed_box(const u8 *before, int r[4])
{
    int x, y, x0 = 1 << 30, y0 = 1 << 30, x1 = -1, y1 = -1;
    if (!before) return false;
    mg_lock_acquire(&W.lock);
    for (y = 0; y < W.height; y++)
        for (x = 0; x < W.width - g_bar; x++)
            if (memcmp(before + (size_t)y * (size_t)W.stride + 4 * (size_t)x, W.pixels + (size_t)y * (size_t)W.stride + 4 * (size_t)x, 3) != 0) {
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
            }
    mg_lock_release(&W.lock);
    r[0] = x0;
    r[1] = y0;
    r[2] = x1 - x0 + 1;
    r[3] = y1 - y0 + 1;
    return x1 >= 0;
}

/*
 * The dialog, once the app has said where it is: its panel drawn over a list that is dimmed around it, and a finger on its
 * "Yes" button, which is a window of its own above the list's. `list` is the picture of the list alone.
 */
static void answer_dialog(const u8 *list, int *at, const char *picture)
{
    int showing = wait_line("I/DemoTest: dialog: showing=true", *at + 1, 60), window[4], yes[4], outside[4];
    memset(window, 0, sizeof(window));
    memset(yes, 0, sizeof(yes));
    CHECK(showing >= 0 && rect_in(line_at(showing), "window", window) && rect_in(line_at(showing), "yes", yes));
    if (showing < 0 || yes[2] <= 0) return;
    *at = showing;
    settle();
    write_picture(picture);
    say("  the dialog is at %d,%d %dx%d, its Yes at %d,%d %dx%d", window[0], window[1], window[2], window[3], yes[0], yes[1], yes[2], yes[3]);
    /* Inside the window, away from its edges, the picture is no longer the list's; and the list around it is dimmed, so it changed too. */
    {
        int inner[4];
        inner[0] = window[0] + window[2] / 4;
        inner[1] = window[1] + window[3] / 4;
        inner[2] = window[2] / 2;
        inner[3] = window[3] / 2;
        CHECK(count_changed(list, inner) > inner[2] * inner[3] / 2);
    }
    outside[0] = 0;
    outside[1] = 0;
    outside[2] = W.width;
    outside[3] = 40;
    CHECK(count_changed(list, outside) > outside[2] * outside[3] / 2);
    /* A finger beside the button does not answer; one on it does, and the dialog is gone. */
    tap(yes[0] + yes[2] / 2, yes[1] + yes[3] / 2);
    expect_line("I/DemoTest: dialog: answered yes", at, 30);
}

/*
 * What the app's first dialog may take from the finger to its own report of itself: thirty million bytecode instructions
 * (it takes three; it took seven hundred million, thirty seconds under qemu and fourteen on a phone, when the framework
 * answered one question about one resource's name by reading the names of all of them in every language: docs/JAVA.md,
 * "What an AlertDialog cost"), and five seconds under qemu, where the whole app starts in about one.
 */
#define DIALOG_BUDGET_INSTRUCTIONS 30000000ull
#define DIALOG_BUDGET_NS 5000000000ull

static int run_demos(void)
{
    static const char *const chain[] = {
        "I/DemoTest: preferences: runs=1 name=h\xc3\xa9llo flag=true big=1099511627776 ratio=0.25 missing=default contains=true committed=true keys=6 file=true new=false",
        "I/DemoTest: delayed: order=abc after the delay on the main thread",
        "I/DemoTest: task: background sum=500500 progress=pre;500;1000; delivered on the main thread",
        "I/DemoTest: second: asked for",
        "I/DemoTest: second: created with number=21 text=from the list",
    };
    int at = -1, shown, row[4], back[4], toast[4], place, changed;
    u8 *list, *with_toast;
    u64 dialog_started;
    mg_dvm_stats dialog_before;
    size_t i;
    memset(row, 0, sizeof(row));
    memset(back, 0, sizeof(back));
    memset(toast, 0, sizeof(toast));
    g_bar = 12;
    expect_line("I/DemoTest: list: created with 40 rows", &at, 120);
    shown = wait_line("I/DemoTest: list: shown rows=", 0, 60);
    CHECK(shown >= 0 && rect_in(line_at(shown), "row0", row));
    /* A layout of the list whose data has not changed puts its rows back without asking the adapter for any of them again. */
    CHECK(wait_line("I/DemoTest: list: laid out again, rows bound again 0 rows=", 0, 30) >= 0);
    /* Another app asks for an activity of this one (megler_start_activity, as Play Store asks microG for its sign-in): the
       main loop hands the ask to the framework, which refuses an activity the manifest does not export, as Android does. */
    megler_start_activity("megler.test.demos.Second");
    CHECK(wait_line("another app asked for megler.test.demos.Second, which this app does not export", 0, 30) >= 0);
    settle();
    write_picture("demos-1-list");
    profile_end("start");
    list = snapshot();
    say("  the list's first row is at %d,%d, %dx%d", row[0], row[1], row[2], row[3]);
    if (row[2] <= 0) return g_failed;
    {
        /*
         * One drag of the list by half the screen's height, up and back down to where it began: forty rows do not fit, so
         * the list scrolls, rows leave at one end and are bound again at the other. What a picture of that costs, since
         * nothing is collected; and the list is where it was afterwards, pixel for pixel.
         */
        cost c0, c1;
        int k, x = row[0] + row[2] / 2, y0 = row[1] + row[3] * 10, travel = g_screen_h / 2, all[4], moved;
        profile_begin("scroll");
        mg_dvm_count_instructions(true);
        cost_now(&c0);
        megler_touch(0, 1, (float)x, (float)y0);
        for (k = 1; k <= 20; k++) {
            mg_sleep_ns(16000000ull);
            megler_touch(1, 1, (float)x, (float)(y0 - travel * k / 20));
        }
        for (k = 19; k >= 0; k--) {
            mg_sleep_ns(16000000ull);
            megler_touch(1, 1, (float)x, (float)(y0 - travel * k / 20));
        }
        /* (Held still before it is let go, so that it is not flung.) */
        mg_sleep_ns(150000000ull);
        megler_touch(1, 1, (float)x, (float)y0);
        mg_sleep_ns(150000000ull);
        megler_touch(2, 1, (float)x, (float)y0);
        settle();
        cost_now(&c1);
        mg_dvm_count_instructions(false);
        say_cost("a drag of the list by half the screen and back", &c0, &c1);
        profile_end("scroll");
        CHECK(c1.java.frames - c0.java.frames >= 4);
        all[0] = all[1] = 0;
        all[2] = W.width;
        all[3] = W.height;
        moved = count_changed(list, all);
        CHECK(moved == 0);
        if (moved) {
            int box[4];
            if (changed_box(list, box)) say("  (%d pixels are not where they were before the drag, within %d,%d %dx%d)", moved, box[0], box[1], box[2], box[3]);
            write_picture("demos-5-drag-moved");
        }
        CHECK(find_line("list: clicked row", 0) < 0);
        {
            /*
             * Moves that come faster than the frames go out batched (AppRunner.moveBatched): thirty moves of 2 pixels up
             * sent at once, held and lifted, then thirty down. The list has every move as a sample (an event's history and
             * itself), in fewer events, and is where it was. (Not up and back in one batch: the event's own place would be
             * where the finger came down, and the list, which reads only that, would take it for a tap. And told once more
             * where it is before it is lifted, as a finger held still is: how fast it went is reckoned from the last moves
             * alone, and where the thirty did not fall into one millisecond, on a slow machine, the list was flung.)
             */
            int burst, events = 0, samples = 0, from, got;
            for (burst = 0; burst < 2; burst++) {
                int dir = burst == 0 ? -1 : 1, start = burst == 0 ? y0 : y0 - 60;
                from = g_nlines;
                megler_touch(0, 1, (float)x, (float)start);
                for (k = 1; k <= 30; k++) megler_touch(1, 1, (float)x, (float)(start + dir * 2 * k));
                mg_sleep_ns(150000000ull);
                megler_touch(1, 1, (float)x, (float)(start + dir * 60));
                mg_sleep_ns(150000000ull);
                megler_touch(2, 1, (float)x, (float)(start + dir * 60));
                got = wait_line("I/DemoTest: list: a finger's moves came as ", from, 30);
                events = samples = 0;
                if (got >= 0) sscanf(strstr(line_at(got), "came as ") + 8, "%d events of %d samples", &events, &samples);
                say("  thirty moves at once, and one more, came to the list as %d events of %d samples", events, samples);
                CHECK(samples == 31);
                CHECK(events >= 1 && events < 31);
                CHECK(find_line("list: a move's samples out of order", from) < 0);
                settle();
            }
            moved = count_changed(list, all);
            CHECK(moved == 0);
            if (moved) {
                int box[4];
                if (changed_box(list, box)) say("  (%d pixels are not where they were before the batched moves, within %d,%d %dx%d)", moved, box[0], box[1], box[2], box[3]);
                write_picture("demos-5-batched-moved");
            }
            CHECK(find_line("list: clicked row", 0) < 0);
        }
    }

    /* A finger on the first row: the list runs down from there. The dialog first, which waits for its own button. */
    profile_begin("dialog");
    mg_dvm_count_instructions(true);
    mg_dvm_get_stats(&dialog_before);
    dialog_started = mg_time_monotonic_ns();
    tap(row[0] + row[2] / 2, row[1] + row[3] / 2);
    expect_line("I/DemoTest: list: clicked row 0 \"dialog\"", &at, 30);
    {
        /* How long the first dialog of an app takes to come up, from the finger to its report of itself (which the app makes 300 ms after showing it). */
        int showing = wait_line("I/DemoTest: dialog: showing=true", at + 1, 120);
        u64 took = mg_time_monotonic_ns() - dialog_started;
        mg_dvm_stats after;
        mg_dvm_get_stats(&after);
        if (!profiled("dialog")) mg_dvm_count_instructions(false);
        profile_end("dialog");
        say("  the first dialog was up %u ms after the finger (300 of them the app's own wait before it says so): %u thousand instructions, %u objects (%u KB)",
            (unsigned)(took / 1000000ull), (unsigned)((after.instructions - dialog_before.instructions) / 1000), (unsigned)(after.objects - dialog_before.objects),
            (unsigned)((after.object_bytes - dialog_before.object_bytes) >> 10));
        CHECK(showing >= 0);
        /* The budget in instructions holds on any machine; the one in time only says that nothing else has become as slow. */
        CHECK(after.instructions - dialog_before.instructions < DIALOG_BUDGET_INSTRUCTIONS);
        if (!g_profile_step) CHECK(took < DIALOG_BUDGET_NS);
    }
    answer_dialog(list, &at, "demos-2-dialog");
    for (i = 0; i < MG_COUNT(chain); i++) expect_line(chain[i], &at, 60);

    /* The second activity is on top now and waits for its button. A finger where the list's seventh row was is the second activity's, not the list's. */
    place = wait_line("I/DemoTest: second: shown back=", at, 30);
    CHECK(place >= 0 && rect_in(line_at(place), "back", back));
    settle();
    write_picture("demos-3-second");
    CHECK(pixel(10, row[1] + row[3] * 6 + row[3] / 2) == 0x204020);                 /* its own background, where the list was */
    tap(10, row[1] + row[3] * 6 + row[3] / 2);
    mg_sleep_ns(600000000ull);
    CHECK(find_line("list: clicked row 6", 0) < 0);
    if (back[2] > 0) tap(back[0] + back[2] / 2, back[1] + back[3] / 2);
    expect_line("I/DemoTest: second: result request=7 ok=true answer=42", &at, 30);
    expect_line("I/DemoTest: list: resumed", &at, 30);

    /*
     * The toast: a window of its own over the list for two seconds, which the app cannot ask the place of. So it is looked
     * for in the picture: while it is shown, what differs from the list alone is one patch, in the lower half of the screen
     * and across its middle, most of it not the list's any more; afterwards the list is back.
     */
    place = wait_line("I/DemoTest: toast: shown", at, 30);
    CHECK(place >= 0);
    expect_line("I/DemoTest: all done", &at, 30);
    settle();
    write_picture("demos-4-toast");
    with_toast = snapshot();
    CHECK(changed_box(list, toast));
    changed = count_changed(list, toast);
    say("  the toast is at %d,%d %dx%d; %d of its %d pixels are not the list's while it is shown", toast[0], toast[1], toast[2], toast[3], changed, toast[2] * toast[3]);
    CHECK(toast[2] >= 60 && toast[3] >= 20 && toast[1] > W.height / 2 && toast[0] < W.width / 2 && toast[0] + toast[2] > W.width / 2);
    CHECK(toast[2] > 0 && changed > toast[2] * toast[3] / 2);
    mg_sleep_ns(2600000000ull);
    settle();
    write_picture("demos-5-after");
    changed = count_changed(with_toast, toast);
    CHECK(toast[2] > 0 && changed > toast[2] * toast[3] / 2);
    {
        /* And what is left is the list as it was before anything was touched. */
        int all[4];
        all[0] = all[1] = 0;
        all[2] = W.width;
        all[3] = W.height;
        changed = count_changed(list, all);
        say("  after the toast %d pixels differ from the list's first picture", changed);
        CHECK(changed == 0);
    }
    free(with_toast);

    /*
     * The list still answers a finger, after a second activity has come and gone over it. (On the phone it did not: the
     * list's window had been taken away and put back, and the list took no touch for a row any more.) A row touched now
     * does its own thing alone: the dialog again, by its picture and its button; then the toast's row.
     */
    tap(row[0] + row[2] / 2, row[1] + row[3] / 2);
    expect_line("I/DemoTest: list: clicked row 0 \"dialog\"", &at, 30);
    answer_dialog(list, &at, "demos-6-dialog-again");
    expect_line("I/DemoTest: row 0 done", &at, 30);
    mg_sleep_ns(300000000ull);
    tap(row[0] + row[2] / 2, row[1] + row[3] * 5 + row[3] / 2);
    expect_line("I/DemoTest: list: clicked row 5 \"toast\"", &at, 30);
    expect_line("I/DemoTest: row 5 done", &at, 30);
    /* A touch that moves down the list and comes up elsewhere is a scroll that has nowhere to go, not a click. */
    megler_touch(0, 1, (float)(row[0] + 100), (float)(row[1] + row[3] * 2 + 10));
    for (i = 1; i <= 8; i++) {
        mg_sleep_ns(20000000ull);
        megler_touch(1, 1, (float)(row[0] + 100), (float)(row[1] + row[3] * 2 + 10 + 12 * (int)i));
    }
    megler_touch(2, 1, (float)(row[0] + 100), (float)(row[1] + row[3] * 4 + 10));
    mg_sleep_ns(500000000ull);
    CHECK(find_line("list: clicked row", at + 1) < 0);
    {
        /*
         * A row held down shows that it is pressed inside its own rectangle and nowhere else: the row's background is a
         * ripple whose mask is the row. (The framework drew it as a disc as wide as the screen, over the rows above and
         * below: its inflater dropped the mask.) Then the finger is lifted, which is a click on a row that does nothing.
         */
        int held[4], above[4], below[4], in, out_above, out_below;
        held[0] = above[0] = below[0] = row[0];
        held[2] = above[2] = below[2] = row[2];
        held[3] = above[3] = below[3] = row[3] - 2;
        held[1] = row[1] + row[3] * 6 + 1;
        above[1] = row[1] + row[3] * 4 + 1;
        below[1] = row[1] + row[3] * 8 + 1;
        settle();
        free(list);
        list = snapshot();
        megler_touch(0, 1, (float)(row[0] + 60), (float)(row[1] + row[3] * 6 + row[3] / 2));
        mg_sleep_ns(400000000ull);
        settle();
        write_picture("demos-7-row-held");
        in = count_changed(list, held);
        out_above = count_changed(list, above);
        out_below = count_changed(list, below);
        say("  a row held down: %d of its %d pixels show it; %d and %d pixels of the rows two above and two below changed", in, held[2] * held[3], out_above, out_below);
        CHECK(in > held[2] * held[3] / 2);
        CHECK(out_above == 0 && out_below == 0);
        megler_touch(2, 1, (float)(row[0] + 60), (float)(row[1] + row[3] * 6 + row[3] / 2));
        expect_line("I/DemoTest: list: clicked row 6 \"seven\"", &at, 30);
        settle();
    }
    free(list);
    type_into_fields(row, &at);
    keyboard_and_dialogs(row, &at);
    back_and_end("I/DemoTest: list: destroyed", &at);
    {
        /*
         * The frame meter (mg_java.c): a line every five seconds while the app draws, and at its end one for the whole run,
         * with the frames drawn and the share of the screen drawn again in each: less than all of it, since the windows draw
         * their dirty regions (the typing screen's cursor and fields, a row pressed).
         */
        int meter = find_line("java: frames in all, ", 0);
        const char *counts = strstr(line_at(meter), " s: "), *share = strstr(line_at(meter), "redrawn ");
        unsigned drawn = 0, percent = 100;
        CHECK(meter >= 0 && counts && sscanf(counts + 4, "%u drawn", &drawn) == 1 && drawn >= 10);
        CHECK(share && sscanf(share, "redrawn %u%%", &percent) == 1 && percent < 100);
        CHECK(find_line("java: frames ", 0) >= 0 && find_line("java: frames ", 0) < meter);
        if (meter >= 0) say("  %s", line_at(meter));
    }
    if (!getenv("MEGLER_CPU") || strcmp(getenv("MEGLER_CPU"), "off") != 0) {
        /*
         * The processor's profile (run/mg_cpu.c): at the first frame the startup's lines, its steps from the runtime's start to
         * the first activity and the split of its time; at the end the whole run's, its shares of the process's time adding up
         * to all of it, bytecode's among them (under qemu the stand-in's drawing takes most), and a line of what bytecode was
         * sampled most. Each line whole: the log holds 1024 bytes a line. (Not with the profile turned off, MEGLER_CPU=off: the
         * demos app run so to compare its times with the profile's.)
         */
        static const char *const parts[] = { "bytecode ", "runtime ", "collector ", "JIT ", "libraries ", "Megler ", "drawing ", "graphics ",
                                             "Windows ", "no module ", "not seen ", "not sampled ", "other threads ", "profile " };
        int start = find_line("cpu: startup: the first frame ", 0), whole = find_line("cpu: the whole run, ", 0);
        const char *s = line_at(start), *w = line_at(whole);
        double sum = 0, bytecode = 0;
        size_t i;
        CHECK(start >= 0 && strstr(s, "the runtime ") && strstr(s, "AppRunner.run ") && strstr(s, "onCreate ") && strstr(s, "the first activity ") &&
              strstr(s, "classes linked") && strlen(s) < 1000);
        CHECK(find_line("cpu: startup's time, the process ", 0) >= 0);
        CHECK(whole >= 0);
        for (i = 0; i < MG_COUNT(parts) && whole >= 0; i++) {
            /* (Each top-level part as "<name><share>%", after the line's colon.) */
            const char *at = strstr(strchr(w + 5, ':'), parts[i]);
            /* (The name as a whole word: "JIT " not inside another.) */
            while (at && at[-1] != ' ' && at[-1] != '(') at = strstr(at + 1, parts[i]);
            double v = -1;
            if (at && sscanf(at + strlen(parts[i]), "%lf%%", &v) == 1) sum += v;
            else CHECK(!"a part of the whole run's line");
            if (i == 0) bytecode = v;
        }
        say("  the whole run's parts add up to %.1f%% of the process's time, bytecode %.1f%%", sum, bytecode);
        /* (Under ART no bytecode is run by Megler's own runtime: its share is 0, and there is no line of it.) */
        CHECK(sum > 90.0 && sum < 115.0 && (mg_artvm_routed() || bytecode > 0.5) && strlen(w) < 1000);
        CHECK(mg_artvm_routed() || find_line("cpu: bytecode, ", 0) >= 0);
        if (start >= 0) say("  %s", s);
        if (whole >= 0) say("  %s", w);
    }
    say_app_lines("/DemoTest: ");
    return g_failed;
}

/* ---------------------------------------------------------------- natives */

/* Whether the middles of the four quarters of a rectangle of the last picture are the colours named (0xRRGGBB): top left, top right, bottom left, bottom right. */
static bool quarters_are(const int r[4], const u32 want[4])
{
    int i;
    for (i = 0; i < 4; i++)
        if (pixel(r[0] + (i % 2) * r[2] / 2 + r[2] / 4, r[1] + (i / 2) * r[3] / 2 + r[3] / 4) != want[i]) return false;
    return true;
}

/* Waits up to `seconds` for a rectangle of the window to show them. */
static bool quarters_shown(const int r[4], const u32 want[4], int seconds)
{
    int tries;
    for (tries = 0; tries < seconds * 20 && running(); tries++) {
        if (quarters_are(r, want)) return true;
        mg_sleep_ns(50000000ull);
    }
    return quarters_are(r, want);
}

/* Waits up to `seconds` for a rectangle of the window to show them within twelve steps a channel, as colours made of a video's do. */
static bool quarters_near(const int r[4], const u32 want[4], int seconds)
{
    int tries, i, s, off = 1;
    for (tries = 0; tries <= seconds * 20 && off && (running() || !tries); tries++) {
        if (tries) mg_sleep_ns(50000000ull);
        for (i = off = 0; i < 4; i++) {
            const u32 got = pixel(r[0] + (i % 2) * r[2] / 2 + r[2] / 4, r[1] + (i / 2) * r[3] / 2 + r[3] / 4);
            for (s = 0; s < 24; s += 8)
                if (abs((int)(got >> s & 255) - (int)(want[i] >> s & 255)) > 12) off++;
        }
    }
    return !off;
}

/*
 * Native code on SurfaceViews (core/tests/app/natives: WindowTest, jni/windows.c), after the other steps. A render thread of
 * the library's own draws with EGL on the window ANativeWindow_fromSurface gave for the left view's surface, Asphalt 9's way
 * (docs/JAVA.md, "A SurfaceView drawn by native code"); the right view is drawn in software, ANativeWindow_lock in RGB 565 at
 * 32 x 16. Each frame is a colour with its left half in another, so the quarters of the view say where the frame went. The
 * test looks at the window after each phase the app says and taps for the next: the surface given half the view's size
 * (the same window resized; the EGL surface follows at its next swap), the view taken out of the window while the renderer
 * swaps (its window no longer valid, the swap refused, the surface destroyed), the view put back (a new window, a new
 * surface at the 64 x 32 its geometry asks for). `tap_at` is a place where a tap reaches the activity's root.
 */
static void natives_windows(const int tap_at[2])
{
    static const u32 first[4] = { 0xFFFF00, 0xFF00FF, 0xFF00FF, 0xFF00FF }, second[4] = { 0x0000FF, 0x00FFFF, 0x00FFFF, 0x00FFFF };
    static const u32 painted[4] = { 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF }, texture_frame[4] = { 0xFF0000, 0x00FF00, 0x00FF00, 0x00FF00 };
    int line, egl[4], full[4], lock[4], texture[4];
    char text[200], trace[400];
    memset(egl, 0, sizeof(egl));
    memset(lock, 0, sizeof(lock));
    memset(texture, 0, sizeof(texture));
    /* Phase 1: thirty frames on the first window, at the view's size; the lock view painted, and the TextureView's texture. */
    line = wait_line("I/NativesWindow: phase 1 ", 0, 120);
    CHECK(line >= 0 && rect_in(line_at(line), "egl", egl) && rect_in(line_at(line), "lock", lock) && rect_in(line_at(line), "texture", texture));
    memcpy(full, egl, sizeof(full));
    CHECK(find_line("java: ANativeWindow_fromSurface: a window of android/view/SurfaceView's surface", 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: surface-changed %dx%d window=1 same=0 %dx%d format=2 for %dx%d", egl[2], egl[3], egl[2], egl[3], egl[2], egl[3]);
    CHECK(find_line(text, 0) >= 0);
    CHECK(find_line("I/NativesWindow: render: display egl=1.4 configs=1 chosen=1 context=1 version=3", 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: render: window 1 surface %dx%d made=1 current=1 format=2 lock=-22", egl[2], egl[3]);
    CHECK(find_line(text, 0) >= 0);
    snprintf(text, sizeof(text), "egl: window surface %dx%d on a view's window", egl[2], egl[3]);
    CHECK(find_line(text, 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: lock %dx%d 32x16 stride=32 format=4 geometry=0 rc=0 post=0", lock[2], lock[3]);
    CHECK(find_line(text, 0) >= 0);
    /* A Surface on a child of the lock view's SurfaceControl (GeckoView's, issue #71): a window of the view's surface, of its
       size -- or of the geometry lockPaint set just before, 32x16, where that window is still there. */
    {
        char other[200];
        snprintf(text, sizeof(text), "I/NativesWindow: child-window %dx%d %dx%d valid=true", lock[2], lock[3], lock[2], lock[3]);
        snprintf(other, sizeof(other), "I/NativesWindow: child-window %dx%d 32x16 valid=true", lock[2], lock[3]);
        CHECK(find_line(text, 0) >= 0 || find_line(other, 0) >= 0);
        /* The view's Surface, the child's and the view's control read back from a parcel (an AIDL call's, as Firefox hands its
           GPU process its surface, reports #196 #267): windows of the same view's surface. */
        snprintf(text, sizeof(text), "I/NativesWindow: parcel-window %dx%d own=%dx%d child=%dx%d control=%dx%d valid=true", lock[2], lock[3], lock[2], lock[3],
                 lock[2], lock[3], lock[2], lock[3]);
        snprintf(other, sizeof(other), "I/NativesWindow: parcel-window %dx%d own=32x16 child=32x16 control=32x16 valid=true", lock[2], lock[3]);
        CHECK(find_line(text, 0) >= 0 || find_line(other, 0) >= 0);
        /* The window's dataspace, set and read back through the functions Facebook's AV1 decoder looks up. */
        CHECK(find_line("I/NativesWindow: dataspace set=0 got=0x10c10000", 0) >= 0);
        /* A Surface on a control of no parent that is put under the view's afterwards (Facebook's full-screen video): the
           view's window once the reparent is applied, not before, and none when taken out again. */
        snprintf(text, sizeof(text), "I/NativesWindow: reparent-window %dx%d before=no window unapplied=no window applied=%dx%d detached=no window", lock[2],
                 lock[3], lock[2], lock[3]);
        snprintf(other, sizeof(other), "I/NativesWindow: reparent-window %dx%d before=no window unapplied=no window applied=32x16 detached=no window", lock[2],
                 lock[3]);
        CHECK(find_line(text, 0) >= 0 || find_line(other, 0) >= 0);
    }
    /*
     * A SurfaceTexture's window: half the texture's size asked for (ANativeWindow_setBuffersGeometry) and given, RGBX_8888,
     * posted to the texture -- which keeps the frame at that size, not the view's (Facebook's decoder's 536x670 pictures for a
     * 1440x1800 view: a bitmap of 1440x1800 could not be had, 0.1.0.872) -- and drawn by the TextureView scaled to it. The
     * window's own size stays the texture's.
     */
    CHECK(find_line("java: ANativeWindow_fromSurface: a window of android/graphics/SurfaceTexture, ", 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: texture-lock %dx%d %dx%d stride=%d format=2 geometry=0 rc=0 post=0 window=%dx%d", texture[2], texture[3],
             texture[2] / 2, texture[3] / 2, texture[2] / 2, texture[2], texture[3]);
    CHECK(find_line(text, 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: texture-front %dx%d", texture[2] / 2, texture[3] / 2);
    CHECK(find_line(text, 0) >= 0);
    CHECK(quarters_shown(egl, first, 30));
    CHECK(quarters_shown(lock, painted, 30));
    CHECK(quarters_shown(texture, painted, 30));
    /*
     * The TextureView's listener told of each new frame the view draws (WindowTest: three frames posted after the first was
     * drawn, the texture's three bitmaps taking turns, the one in front then the one the view drew): heard of at the next
     * draw, before any tap. It went by the bitmap in front, and heard nothing so (Facebook's feed video, 0.1.0.934).
     */
    CHECK(wait_line("I/NativesWindow: texture-posts rc=0 post=0 rc=0 post=0 rc=0 post=0", 0, 30) >= 0);
    CHECK(wait_line("I/NativesWindow: texture-updated 2 after-posts", 0, 30) >= 0);
    CHECK(find_line("I/NativesWindow: texture-updated 2 after-posts tapped", 0) < 0);
    /*
     * The flag trace-surfaces (on for this app, mg_tests_java_run): the first frame read back just before it was handed over,
     * its centre and its 4 x 4 grid the quarters drawn (R, G, B, A: yellow the top left, magenta the rest); the view's place
     * in the window when it said it; and the views' picture over it clear at the whole grid (alpha 0: the hole).
     */
    snprintf(trace, sizeof(trace), "java: trace-surfaces: layer 0 (android/view/SurfaceView) frame %dx%d, swap 1: centre ff00ffff; grid (rows from the top) "
             "ffff00ff ffff00ff ff00ffff ff00ffff / ffff00ff ffff00ff ff00ffff ff00ffff / ff00ffff ff00ffff ff00ffff ff00ffff / ff00ffff ff00ffff ff00ffff ff00ffff; ", egl[2], egl[3]);
    CHECK(find_line(trace, 0) >= 0);
    snprintf(trace, sizeof(trace), "java: OpenGL layer 0 (android/view/SurfaceView) is at %d,%d %dx%d in the window: its frames go there", egl[0], egl[1], egl[2], egl[3]);
    CHECK(find_line(trace, 0) >= 0);
    snprintf(trace, sizeof(trace), "java: trace-surfaces: the views' picture over layer 0 at %d,%d %dx%d, alpha (0 the hole): 00 00 00 00 / 00 00 00 00 / 00 00 00 00 / 00 00 00 00",
             egl[0], egl[1], egl[2], egl[3]);
    CHECK(find_line(trace, 0) >= 0);
    write_picture("natives-2");
    tap(tap_at[0], tap_at[1]);
    /* Phase 2: the surface half the view's size -- the same window, its size now that -- and the renderer's surface with it. */
    line = wait_line("I/NativesWindow: phase 2 ", 0, 120);
    CHECK(line >= 0 && rect_in(line_at(line), "egl", egl) && rect_in(line_at(line), "lock", lock));
    snprintf(text, sizeof(text), "I/NativesWindow: surface-changed %dx%d window=1 same=1 %dx%d format=2", full[2] / 2, full[3] / 2, full[2] / 2, full[3] / 2);
    CHECK(find_line(text, 0) >= 0);
    /* The renderer's surface asked its size as surfaceChanged tells of the new one, before the renderer swaps: the new size
       (Android's EGL asks the window; the surface's own until its next swap kept DevilutionX drawing 1600x1200 of 2560x1600,
       issue #65). */
    snprintf(text, sizeof(text), "I/NativesWindow: surface-changed %dx%d window=1 same=1 %dx%d format=2 for %dx%d egl=%dx%d", full[2] / 2, full[3] / 2, full[2] / 2,
             full[3] / 2, full[2] / 2, full[3] / 2, full[2] / 2, full[3] / 2);
    CHECK(find_line(text, 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesWindow: render: window 1 surface now %dx%d after ", full[2] / 2, full[3] / 2);
    CHECK(find_line(text, 0) >= 0);
    CHECK(find_line("java: a window surface of native code's is ", 0) >= 0);
    CHECK(quarters_shown(egl, first, 30));
    /* The surface of the new size traced at its first swap with where its frames go, and the views' hole there as last looked at. */
    snprintf(trace, sizeof(trace), "java: trace-surfaces: layer 0 (android/view/SurfaceView) frame %dx%d, swap 1: centre ff00ffff; ", full[2] / 2, full[3] / 2);
    line = find_line(trace, 0);
    snprintf(trace, sizeof(trace), "; at %d,%d %dx%d, said ", full[0], full[1], full[2], full[3]);
    CHECK(line >= 0 && strstr(line_at(line), trace) && strstr(line_at(line), GL.refuse ? " s ago, composed here; " : " s ago, composed by the shell; ")
          && strstr(line_at(line), "; the views' alpha over it ") && strstr(line_at(line), " s ago: 00 00 00 00 / 00 00 00 00 / 00 00 00 00 / 00 00 00 00"));
    /*
     * EGL14 and native code on one EGL, as on Android (WindowTest.egl14): EGL14's display and context used by native code by
     * their handles -- a pbuffer of its own made by the context's EGL_CONFIG_ID and made current there, as Rive's renderer does
     * (Spotify's Wrapped cards) --, each side seeing the context the other made current, and a window surface made through
     * EGL14 on the TextureView's Surface, drawn and swapped by native code, its frame in the texture.
     */
    line = find_line("I/NativesWindow: egl14 ", 0);
    CHECK(line >= 0 && strstr(line_at(line), "egl14 ok "));
    if (line >= 0) say("  %s", strstr(line_at(line), "egl14 "));
    /* Java's SurfaceTexture in native code's hands, on that context (<android/surface_texture.h>: Images.texture, jni/images.c). */
    line = find_line("I/NativesWindow: native-texture ", 0);
    if (line >= 0) say("  %s", strstr(line_at(line), "native-texture "));
    CHECK(line >= 0 && strstr(line_at(line), "native-texture held=1,1 none=1 window=1 posted=2 updated=2 timed=1 matrix=1,-1,1 detached=0 attached=0 again=0 pixel=17,34,51,255"));
    /*
     * Its EGL surface destroyed by the main thread while a thread of the library's had it current (HERE WeGo's map): the destroy
     * taken, the surface still that thread's to query, draw on and swap, and ended only when it let it go.
     */
    snprintf(text, sizeof(text), "I/NativesWindow: texture-egl-elsewhere made=1 destroyed=1 queried=1 width=%d swapped=1 error=0x3000 released=1", texture[2]);
    CHECK(find_line(text, 0) >= 0);
    CHECK(find_line("egl: a window surface destroyed while it is current on a thread: ended once no thread has it current", 0) >= 0);
    CHECK(find_line("egl: a window surface destroyed while it was current is ended now that no thread has it current", 0) >= 0);
    /* The texture drawn once with EGL from the main thread: read back, turned the right way up, given to the texture. */
    snprintf(text, sizeof(text), "I/NativesWindow: texture-egl surface %dx%d made=1 swapped=1 error=0x3000", texture[2], texture[3]);
    CHECK(find_line(text, 0) >= 0);
    CHECK(quarters_shown(texture, texture_frame, 30));
    write_picture("natives-3");
    tap(tap_at[0], tap_at[1]);
    /* Phase 3: the view taken out while the renderer swaps: its window no longer valid, the next swap refused, the surface destroyed. */
    line = wait_line("I/NativesWindow: phase 3 ", 0, 120);
    CHECK(line >= 0 && strstr(line_at(line), "egl=gone") && rect_in(line_at(line), "lock", lock) && rect_in(line_at(line), "texture", texture));
    CHECK(find_line("I/NativesWindow: surface-destroyed", 0) >= 0);
    CHECK(find_line("java: the surface of android/view/SurfaceView has gone", 0) >= 0);
    line = find_line("I/NativesWindow: render: window 1 swap refused error=0x300b after ", 0);
    CHECK(line >= 0 && strstr(line_at(line), " width=-19"));
    /* The lock view and the TextureView alone in the row, the one drawn again at its new size, the other's frame scaled to it. */
    CHECK(quarters_shown(lock, painted, 30));
    CHECK(quarters_shown(texture, texture_frame, 30));
    write_picture("natives-4");
    tap(tap_at[0], tap_at[1]);
    /* Phase 4: the view back: a new surface, a new window, the renderer's new surface at the geometry it asked for, 64 x 32. */
    line = wait_line("I/NativesWindow: phase 4 ", 0, 120);
    CHECK(line >= 0 && rect_in(line_at(line), "egl", egl) && rect_in(line_at(line), "lock", lock));
    snprintf(text, sizeof(text), "I/NativesWindow: surface-changed %dx%d window=2 same=0 %dx%d format=2", full[2] / 2, full[3] / 2, full[2] / 2, full[3] / 2);
    CHECK(find_line(text, 0) >= 0);
    CHECK(find_line("I/NativesWindow: render: window 2 surface 64x32 made=1 current=1 format=2 lock=-22", 0) >= 0);
    CHECK(quarters_shown(egl, second, 30));
    CHECK(quarters_shown(lock, painted, 30));
    /*
     * The texture drawn in software in YV12 meanwhile, as an app's own video decoder draws it (TikTok Lite's): both frames the
     * shell's as they are where it takes them (put_planes), its listener told and the view drawn with the newest; in the run
     * whose shell takes none, turned into colours by the core.
     */
    CHECK(find_line("I/NativesWindow: texture-yv12 32x16 stride=32 format=0x32315659 geometry=0 rc=0 post=0", 0) >= 0);
    CHECK(rect_in(line_at(wait_line("I/NativesWindow: phase 4 ", 0, 1)), "texture", texture) && quarters_near(texture, painted, 30));
    CHECK(PLANES.put == (GL.refuse ? 0 : 2));
    CHECK((find_line("java: the YV12 frames native code draws on ", 0) >= 0) == !GL.refuse);
    write_picture("natives-5");
}

/* Whether a pixel is a colour (0xRRGGBB) within two steps a channel: a mix is arithmetic, rounded either way. */
static bool pixel_near(int x, int y, u32 want)
{
    u32 got = pixel(x, y);
    int s;
    for (s = 0; s < 24; s += 8)
        if (abs((int)((got >> s) & 255) - (int)((want >> s) & 255)) > 2) return false;
    return true;
}

/* Waits up to `seconds` for a pixel of the window to be near a colour. */
static bool pixel_shown(int x, int y, u32 want, int seconds)
{
    int tries;
    for (tries = 0; tries < seconds * 20 && running(); tries++) {
        if (pixel_near(x, y, want)) return true;
        mg_sleep_ns(50000000ull);
    }
    return pixel_near(x, y, want);
}

/*
 * Two SurfaceViews one over the other (core/tests/app/natives: StackTest, jni/windows.c), as HERE WeGo has its map and
 * Flutter's view of its whole interface: under, an ordinary one, drawn blue; over it, one ordered on top of the window
 * (setZOrderOnTop) with a transparent format, drawn clear with its right half red at half alpha, premultiplied; between
 * them, in the window, two yellow boxes. A render thread of the library's own draws on each, both at once. As Android has
 * it: in the left half the blue under the window's hole and the left box over it, both seen through the clear frame on
 * top; in the right half the half red over the blue, and over the right box. Up to package 681 a surface on top was
 * shown nowhere -- its view drew no hole and said no place -- and HERE WeGo showed its map alone, the taps going to the
 * interface no one saw. And, where the shell takes the frames, a call of OpenGL ES's on another thread goes on while a
 * frame is handed over: the swapping thread holds no turn of the display meanwhile (mg_egl_turn_pause).
 */
static void natives_stack(const int tap_at[2])
{
    int line, stack[4], left[4], right[4], y, x_left, x_right;
    char text[200];
    memset(stack, 0, sizeof(stack));
    memset(left, 0, sizeof(left));
    memset(right, 0, sizeof(right));
    /* The tap after the window test's last step puts the stack's views in the window. */
    tap(tap_at[0], tap_at[1]);
    line = wait_line("I/NativesStack: drawn ", 0, 120);
    CHECK(line >= 0 && rect_in(line_at(line), "stack", stack) && rect_in(line_at(line), "left", left) && rect_in(line_at(line), "right", right));
    if (line < 0 || stack[2] <= 0) return;
    CHECK(find_line("I/NativesWindow: stack: under window surface made=1", 0) >= 0 && find_line("I/NativesWindow: stack: over window surface made=1", 0) >= 0);
    /* The window under is RGBX_8888 as an opaque SurfaceView's; the one over RGBA_8888, its format TRANSPARENT. */
    snprintf(text, sizeof(text), "I/NativesStack: under surface %dx%d window format 2", stack[2], stack[3]);
    CHECK(find_line(text, 0) >= 0);
    snprintf(text, sizeof(text), "I/NativesStack: over surface %dx%d window format 1", stack[2], stack[3]);
    CHECK(find_line(text, 0) >= 0);
    /* The surface on top said where it is and how: over the views, translucent. */
    snprintf(text, sizeof(text) - 1, "is at %d,%d %dx%d in the window, over the views, translucent: its frames go there", stack[0], stack[1], stack[2], stack[3]);
    CHECK(find_line(text, 0) >= 0);
    y = stack[1] + stack[3] / 2;
    x_left = stack[0] + stack[2] * 2 / 5;
    x_right = stack[0] + stack[2] * 3 / 5;
    CHECK(pixel_shown(x_left, y, 0x0000FF, 30));
    CHECK(pixel_shown(left[0] + left[2] / 2, left[1] + left[3] / 2, 0xFFFF00, 30));
    CHECK(pixel_shown(x_right, y, 0x80007F, 30));
    CHECK(pixel_shown(right[0] + right[2] / 2, right[1] + right[3] / 2, 0xFF7F00, 30));
    say("  the stack at %d,%d %dx%d: left %06x, its box %06x; right %06x, its box %06x (blue, yellow; half red over blue 80007f, over yellow ff7f00)",
        stack[0], stack[1], stack[2], stack[3], (unsigned)pixel(x_left, y), (unsigned)pixel(left[0] + left[2] / 2, left[1] + left[3] / 2),
        (unsigned)pixel(x_right, y), (unsigned)pixel(right[0] + right[2] / 2, right[1] + right[3] / 2));
    write_picture("natives-6");
    /* Three threads draw at once (the stack's two and the window test's renderer): the display's calls take turns. */
    CHECK(find_line("egl: two threads have contexts of the app's display current at once", 0) >= 0);
    if (!GL.refuse) {
        int tries;
        mg_atomic_xchg(&GL.probe_turns, 3);
        for (tries = 0; tries < 600 && GL.probes < 3; tries++) mg_sleep_ns(50000000ull);
        say("  frames handed over while another thread called OpenGL ES: %d probed, %d of them with the call going on meanwhile", (int)GL.probes,
            (int)GL.probes_free);
        CHECK(GL.probes == 3 && GL.probes_free == 3);
    }
}

/*
 * A NativeActivity of the app's own (core/tests/app/natives: Glue, jni/natives_activity.c), as KOReader's MainActivity is, started
 * at the tap after the stack's: the Java driver runs it, the framework's NativeActivity loads its library and calls its entry
 * with an ANativeActivity whose clazz is Glue, and the library's JNI calls on clazz -- on the main thread and from a thread of
 * its own that attaches -- are Glue's own methods (under the NativeActivity driver, a stand-in's that answered zero: KOReader
 * ended at its start, issue #23). The callbacks in the framework's order; the window, the whole of the activity's, in RGB 565 as
 * NativeActivity's is, painted green by the library and all of the window that is seen; a tap in it read from the input queue
 * on the library's thread, in the window's coordinates; and Back, which the library leaves unhandled, gone on to the activity,
 * which finishes. Each touch the library reads it hands back to Glue's Java, which gives it to the window's decor view, as
 * Unity 4 and 5 on NativeActivity do (forwardMotionEventToDalvik): it reaches the activity's onTouchEvent and the library
 * reads it once. (The decor put it into the input queue again before, and each touch came round for ever: CLARC,
 * com.GoldenTricycle.ClarcPrem, froze after a few steps.)
 */
static void natives_activity(const int tap_at[2])
{
    static const char *const order[] = { "I/NativesActivity: Java onCreate", "I/NativesActivity: onCreate sdk=", "I/NativesActivity: onStart",
                                         "I/NativesActivity: onResume" };
    int line, at = 0, i, w = 0, h = 0, x, y;
    char text[200], *flags = mg_sprintf("%s/flags", megler_data_dir()), *flag = mg_sprintf("%s/trace-input", flags);
    /* The flag trace-input from here on: read where the activity lays out and where its native code takes its first event. */
    mg_path_mkdirs(flags);
    CHECK(mg_file_write_all(flag, "", 0));
    free(flags);
    tap(tap_at[0], tap_at[1]);
    for (i = 0; i < (int)MG_COUNT(order); i++) expect_line(order[i], &at, 60);
    /* Then, as the window is added and laid out: its input queue, its surface's window, its focus. */
    CHECK(wait_line("I/NativesActivity: input queue", at, 30) >= 0 && wait_line("I/NativesActivity: window ", at, 30) >= 0
          && wait_line("I/NativesActivity: focus 1", at, 30) >= 0);
    CHECK(find_line("java: NativeActivity megler/test/natives/Glue: libnatives_activity.so, ANativeActivity_onCreate", 0) >= 0);
    /* The activity's SDK version is Build.VERSION.SDK_INT; no state saved before; its data folder. */
    CHECK(find_line("I/NativesActivity: onCreate sdk=", 0) >= 0 && strstr(line_at(find_line("I/NativesActivity: onCreate sdk=", 0)), " saved=0 internal=yes"));
    CHECK(find_line("I/NativesActivity: main: clazz is megler.test.natives.Glue, answer(20)=41, greeting=hello from Glue", 0) >= 0);
    CHECK(wait_line("I/NativesActivity: thread: clazz is megler.test.natives.Glue, answer(20)=41, greeting=hello from Glue", 0, 30) >= 0);
    CHECK(find_line("I/NativesActivity: content ", 0) >= 0);
    line = find_line("I/NativesActivity: window ", 0);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "window ") + 7, "%dx%d", &w, &h) == 2 && strstr(line_at(line), " format=4 lock=0"));
    say("  Glue's window %dx%d (the screen %dx%d)", w, h, g_screen_w, g_screen_h);
    CHECK(w > g_screen_w / 2 && h > g_screen_h / 2);
    x = g_screen_w / 2;
    y = g_screen_h / 2;
    CHECK(pixel_shown(x, y, 0x00FF00, 30));
    /* The surface is all of the window that is seen: the title bar its theme has, which says where the content is (content
       0,56), is not drawn over it, as Android draws none of a window's views when the app has taken its surface. */
    CHECK(pixel_shown(x, 10, 0x00FF00, 30));
    write_picture("natives-7");
    tap(x, y);
    snprintf(text, sizeof(text), "I/NativesActivity: touch down at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/NativesActivity: touch up at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    /* Handed back to the decor: the activity's onTouchEvent has it, and the library read each of the two once. */
    snprintf(text, sizeof(text), "I/NativesActivity: Java onTouchEvent down at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/NativesActivity: Java onTouchEvent up at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    mg_sleep_ns(1000000000ull);
    snprintf(text, sizeof(text), "I/NativesActivity: touch down at %d,%d", x, y);
    say("  the library read the touch down %d time(s), the activity's onTouchEvent had it %d time(s)", count_lines(text),
        count_lines("I/NativesActivity: Java onTouchEvent down at "));
    CHECK(count_lines(text) == 1);
    snprintf(text, sizeof(text), "I/NativesActivity: touch up at %d,%d", x, y);
    CHECK(count_lines(text) == 1);
    /* And off the middle, where a turned or mirrored axis would show (Minecraft's touches on a Lumia 950 XL in landscape did not
       land where the finger was): AMotionEvent_getX and _getY are the window's pixels the shell gave, as Android's. */
    x = g_screen_w / 4 + 3;
    y = g_screen_h * 3 / 4 + 5;
    tap(x, y);
    snprintf(text, sizeof(text), "I/NativesActivity: touch down at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/NativesActivity: touch up at %d,%d", x, y);
    CHECK(wait_line(text, 0, 30) >= 0);
    /* The flag's lines: the event as the library took it from its queue, and the activity's content and root in its window. */
    snprintf(text, sizeof(text), "input: the app took DOWN of pointer index 0 (source 0x1002, device ");
    line = wait_line(text, 0, 30);
    CHECK(line >= 0 && strstr(line_at(line), " ms in its queue: id 1 at "));
    snprintf(text, sizeof(text), " at %d.0,%d.0", x, y);
    CHECK(find_line(text, 0) >= 0 && strstr(line_at(find_line(text, 0)), "input: the app took DOWN"));
    snprintf(text, sizeof(text), "the window's root %dx%d", w, h);
    line = find_line("I/Megler: NativeActivity megler.test.natives.Glue: its content at ", 0);
    CHECK(line >= 0 && strstr(line_at(line), text));
    mg_path_remove(flag, NULL);
    free(flag);
    megler_back(400, 10000);
    at = find_line("I/NativesActivity: touch up at ", 0);
    expect_line("I/NativesActivity: key 4 down, not handled", &at, 30);
    expect_line("I/NativesActivity: Java onBackPressed", &at, 30);
    CHECK(wait_line("I/NativesActivity: Java onDestroy", at, 30) >= 0);
    CHECK(find_line("I/NativesActivity: input queue destroyed", at) >= 0 && find_line("I/NativesActivity: window destroyed", at) >= 0
          && find_line("I/NativesActivity: onDestroy", at) >= 0);
}

/*
 * An older version's libraries in the app's library folder before its start, as an update leaves the folder on a phone that
 * Megler up to 0.1.0.685 placed it on (ld/mg_ld_place.c): a library this version has not, under the name the step own-file
 * unpacks one of its own as and loads by its path (TikTok Lite 47.7.4's libnpth.so, which the older version's in the folder
 * took the place of), and libnatives_dep.so of the APK entry's size and other bytes, which the old rule kept. The step
 * library-folder sums the folder against the APK's entries.
 */
static void natives_older_libraries(const char *apk)
{
    char *dir = mg_sprintf("%s/apps/megler.test.natives/data/lib", megler_data_dir()), *path = mg_sprintf("%s/libunpacked.so", dir), err[160];
    mg_zip z;
    mg_path_mkdirs(dir);
    CHECK(mg_file_write_all(path, "an older version's library, which this one has not", 51));
    free(path);
    if (mg_zip_open(&z, apk, err, sizeof(err))) {
        const mg_zip_entry *e = mg_zip_find(&z, "lib/armeabi-v7a/libnatives_dep.so");
        CHECK(e != NULL);
        if (e) {
            u8 *other = (u8 *)mg_alloc((size_t)e->usize);
            memset(other, 0x5A, (size_t)e->usize);
            path = mg_sprintf("%s/libnatives_dep.so", dir);
            CHECK(mg_file_write_all(path, other, (size_t)e->usize));
            free(path);
            free(other);
        }
        mg_zip_close(&z);
    } else {
        say("  FAIL: %s does not open: %s", apk, err);
        CHECK(false);
    }
    free(dir);
}

static int run_natives(void)
{
    static const char *const steps[] = { "load", "registered", "primitives", "stack-mix", "overloads", "arrays", "bounds", "strings", "callback", "throw-native",
                                         "throw-java", "find-class", "references", "reflection", "monitor", "thread", "thread-daemon", "needed-library", "asset-of-its-own", "asset",
                                         "bitmap", "bitmap-forms", "hardware-buffer", "image-reader", "native-media", "recorder-permission", "direct-buffer", "configuration", "library-folder", "loaded-once", "named-in-maps", "own-file", "own-file-same-name",
                                         "dlopen-own-file", "missing-library",
                                         "missing-method", "signal-idle", "looper-watched", "looper-woken", "gc-held", "loose-words", "attached-decodes", "system-icu", "system-sound", "abi", "device", "string-alloc", "many-args", "deep-callbacks",
                                         "art-dexfile", "crash-handler", "sensors" };
    int at = -1, layout, pic[4], i;
    char want[120];
    memset(pic, 0, sizeof(pic));
    expect_line("I/NativesTest: onCreate", &at, 120);
    /* The older version's libraries the test left in the folder (natives_older_libraries): the one this version has not, removed;
       libnatives_dep.so, of the entry's size, summed against the APK's and written again. */
    CHECK(find_line(" of an older version's, which this one has not, removed: libunpacked.so", 0) >= 0);
    CHECK(find_line(" summed against the APK's", 0) >= 0);
    /* Its activity names its library with android.app.lib_name, as Qt's does: an activity of its own, which the Java driver runs. */
    CHECK(find_line("run: megler.test.natives (", 0) >= 0 && find_line(") with the java driver", 0) >= 0);
    /* The library's own line (__android_log_print), from its JNI_OnLoad: run when the class that loads it is first used. */
    expect_line("I/NativesLib: JNI_OnLoad call 1", &at, 60);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(want, sizeof(want), "I/NativesTest: %s ok", steps[i]);
        expect_line(want, &at, 60);
    }
    snprintf(want, sizeof(want), "I/NativesTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(want, &at, 60);
    /* The descriptor the library watches on the main thread's looper: its callback comes with a later turn of the message loop. */
    expect_line("I/NativesTest: looper ok", &at, 30);
    /* The library's sensor queue on that looper (the stand-in's sensors, mg_sensor_standin.c): its events in Android's units and
       signs, at the rate it asked for, then the queue ended. */
    CHECK(wait_line("I/NativesTest: sensors-events ok", 0, 60) >= 0);
    /* Loaded three times over by the app, loaded once. */
    CHECK(find_line("JNI_OnLoad call 2", 0) < 0);
    layout = wait_line("I/NativesTest: layout focus=true", 0, 30);
    CHECK(layout >= 0 && rect_in(line_at(layout), "picture", pic));
    settle();
    write_picture("natives-1");
    /* The bitmap the library painted through libjnigraphics, drawn pixel for pixel 16 in from its view's corner: green corner, red left, blue right, the dark field around. */
    CHECK(pixel(pic[0] + 16 + 4, pic[1] + 16 + 4) == 0x00FF00 && pixel(pic[0] + 16 + 20, pic[1] + 16 + 40) == 0xFF0000 && pixel(pic[0] + 16 + 40, pic[1] + 16 + 4) == 0x0000FF);
    CHECK(pixel(pic[0] + 16 + 15, pic[1] + 16 + 15) == 0x00FF00 && pixel(pic[0] + 16 + 16, pic[1] + 16 + 16) == 0xFF0000 && pixel(pic[0] + 16 + 62, pic[1] + 16 + 30) == 0x0000FF);
    CHECK(pixel(pic[0] + 8, pic[1] + 8) == 0x202020 && pixel(pic[0] + 16 + 70, pic[1] + 40) == 0x202020);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/NativesTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    /* Native code on SurfaceViews: taps on the picture, which takes none itself, reach the activity's root. */
    {
        int tap_at[2];
        tap_at[0] = pic[0] + pic[2] / 2;
        tap_at[1] = pic[1] + pic[3] / 2;
        natives_windows(tap_at);
        natives_stack(tap_at);
        natives_activity(tap_at);
    }
    back_and_end("I/NativesTest: onDestroy", &at);
    /* The renderer, swapping when the activity went, ended with it (the view's surface gone, its swaps refused), and nothing threw. */
    CHECK(wait_line("I/NativesWindow: render: ended", 0, 30) >= 0 && find_line("I/NativesWindow: stopped", 0) >= 0);
    /* And the stack's two, likewise. */
    CHECK(find_line("I/NativesStack: stopped", 0) >= 0 && find_line("I/NativesWindow: stack: under ended after ", 0) >= 0 &&
          find_line("I/NativesWindow: stack: over ended after ", 0) >= 0);
    CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    say_app_lines("/NativesTest: ");
    say_app_lines("/NativesWindow: ");
    say_app_lines("/NativesStack: ");
    say_app_lines("/NativesActivity: ");
    return g_failed;
}

/* ----------------------------------------------------------------- splits */

/* What the app is told its splits are: those the unpacking keeps at this density, in English and Russian, sorted. */
static const char k_split_names[] = "I/SplitsTest: split-names config.armeabi_v7a,config.en,config.mdpi,config.ru,config.xxhdpi,extra,more,pack,pack1,pack2,pack3,pack4,pack5";

/*
 * The bundle unpacked as the shell unpacks one, into <data dir>/library: splits.apk and splits.apk.splits. False, with a
 * failed check, when it does not come out.
 */
static bool unpack_bundle(const char *bundle, char **apk)
{
    char *dir = mg_sprintf("%s/library", megler_data_dir()), *json;
    size_t n = strlen(bundle);
    mg_path_mkdirs(dir);
    *apk = mg_sprintf("%s/splits.apk", dir);
    g_splits_dir = mg_sprintf("%s/splits.apk.splits", dir);
    g_xapk = n > 5 && !strcmp(bundle + n - 5, ".xapk");
    say("a bundle unpacked as the shell unpacks one: %s, for %d dpi, in English and Russian", bundle, g_screen_dpi);
    json = megler_bundle_unpack(bundle, *apk, g_splits_dir, g_screen_dpi, "en,ru", NULL, NULL);
    say("  %s", json ? json : "(nothing)");
    CHECK(json && strstr(json, "\"ok\":true"));
    free(dir);
    if (!json || !strstr(json, "\"ok\":true")) {
        megler_free(json);
        return false;
    }
    megler_free(json);
    return true;
}

static int run_splits(void)
{
    static const char *const steps[] = { "split-dirs", "package-info", "code-path", "native", "drawable", "drawable-mdpi", "string", "string-ru", "string-de",
                                         "asset-base", "asset-pack", "many-splits", "feature", "obb" };
    int at = -1, layout, pic[4], i;
    char want[160];
    memset(pic, 0, sizeof(pic));
    expect_line("I/SplitsTest: onCreate", &at, 120);
    expect_line(k_split_names, &at, 30);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(want, sizeof(want), "I/SplitsTest: %s ok", steps[i]);
        expect_line(want, &at, 60);
    }
    snprintf(want, sizeof(want), "I/SplitsTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(want, &at, 30);
    /* The expansion file is there after the .xapk, and not after the .apks, which has none. */
    CHECK(find_line(g_xapk ? "I/SplitsTest: obb present in /storage/emulated/0/Android/obb/megler.test.splits" : "I/SplitsTest: obb absent", 0) >= 0);
    /* The library came out of the split, which the core says when it places it for the class loader; the split is mounted beside the base. */
    CHECK(find_line("run: the app is in 14 APKs, its base and the splits config.armeabi_v7a, config.en, config.mdpi, config.ru, config.xxhdpi, extra, more, pack, "
                    "pack1, pack2, pack3, pack4, pack5", 0) >= 0);
    CHECK(find_line("java: the app's 1 native library (armeabi-v7a) is in /data/data/megler.test.splits/lib", 0) >= 0);
    CHECK(find_line("I/SplitsLib: answer from the split's library", 0) >= 0);
    CHECK(find_line("/data/app/megler.test.splits-1/split_config.armeabi_v7a.apk", 0) >= 0);
    /* And in the app's other process, whose class loader is of a scope of its own over the base: the library is the split's
       there too, as Play Store's background process loads its own to install an app (package 574: "dlopen failed: library
       ".../base.apk!/lib/armeabi-v7a/libmappedcountercacheversionjni.so" not found", and every install ended in error 1000). */
    CHECK(wait_line("I/SplitsTest: other-process answer=4242 loader=megler.ServiceClassLoader", 0, 60) >= 0);
    /* The picture only the density split has, drawn in the window: magenta all over its middle. */
    layout = wait_line("I/SplitsTest: layout picture=", 0, 30);
    CHECK(layout >= 0 && rect_in(line_at(layout), "picture", pic));
    settle();
    write_picture(g_xapk ? "splits-xapk" : "splits-apks");
    CHECK(pic[2] > 2 && pic[3] > 2 && pixel(pic[0] + pic[2] / 2, pic[1] + pic[3] / 2) == 0xFF00FF && pixel(pic[0] + 1, pic[1] + 1) == 0xFF00FF);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/SplitsTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    back_and_end("I/SplitsTest: onDestroy", &at);
    say_app_lines("/SplitsTest: ");
    return g_failed;
}

/* ------------------------------------------------------- isolated splits */

/*
 * `isolated`: the steps its activity says (core/tests/app/isolated/split/browser/.../Browser.java), each "ok"; and what the
 * core says of the splits it keeps off the app's class path and of the loader that opened one.
 */
static int run_isolated(void)
{
    static const char *const steps[] = { "base-loader", "split-loader", "base-class", "activity-context", "split-context", "uses-split",
                                         "no-such-split", "package-info", "split-drawable", "replace-loader" };
    int at = -1, i;
    char want[160];
    expect_line("I/IsolatedTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(want, sizeof(want), "I/IsolatedTest: %s ok", steps[i]);
        expect_line(want, &at, 60);
    }
    snprintf(want, sizeof(want), "I/IsolatedTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(want, &at, 30);
    CHECK(find_line("java: the app loads its splits in isolation (android:isolatedSplits): browser has a class loader of its own", 0) >= 0);
    CHECK(find_line("java: the app loads its splits in isolation (android:isolatedSplits): more has a class loader of its own", 0) >= 0);
    CHECK(find_line("over /data/app/megler.test.isolated-1/split_browser.apk: an isolated split's, scope", 0) >= 0);
    CHECK(find_line("over /data/app/megler.test.isolated-1/split_more.apk: an isolated split's, scope", 0) >= 0);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/IsolatedTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    back_and_end("I/IsolatedTest: onDestroy", &at);
    say_app_lines("/IsolatedTest: ");
    return g_failed;
}

/* ------------------------------------------------- Play Feature Delivery */

/*
 * playclient and playstore (docs/PLAY-FEATURE-DELIVERY.md): an app that asks the Play Store for a feature module as Play
 * Core does, and a stand-in for the Play Store. On a phone they are two processes with a folder in common
 * (<storage>/services/play-splits); here a process runs one app, so they are run in turn over one data folder, each run
 * finding what the one before left (tools/build-tests.sh):
 *
 *   playclient no-store   a phone without the Play Store: the app is told PLAY_STORE_NOT_FOUND at once
 *   playclient            a phone with one: the request is written and the Play Store asked for -- the test's shell starts
 *                         nothing -- and the app is told SERVICE_DIED once twenty seconds pass with the request not taken up;
 *                         asked again in that run, the Play Store is not started again for it, and the app is told so at once
 *   playclient held       started anew: the Play Store is not started for a while after a request it did not take (the
 *                         phone showed it every twenty seconds, issue #76); the app is told SERVICE_DIED at once
 *   playstore             started as the shell starts the Play Store for the request: Megler takes it up and passes it to
 *                         the app's own service as the client's call; the service installs the module `extra`, and the
 *                         split is added to the client's APKs
 *   playclient lost       the split taken away before the client starts, as Google Play's update of an app it did not know
 *                         to have the module leaves it out: the module asked again is not answered INSTALLED from what the
 *                         Play Store said, but asked of the Play Store anew (TikTok Lite waited so, issue #6)
 *   playstore             installs `extra` again for that request
 *   playclient            the client has the module: its class loads, the module asked again is answered INSTALLED at
 *                         once as the Play Store answers a request with nothing to do, the service's other calls are
 *                         answered, and the module `files` is asked for
 *   playstore             hands `files` over as a file of its provider, which is copied to where the client can read it
 *   playclient            takes the file as SplitCompat takes one, and loads it
 *
 * The client is run from a copy in <data dir>/library, as the shell keeps an app, its splits in the folder beside it; that
 * copy is the app the Play Store's phone has (phone_apps_fixture).
 */
#define PLAY_FOLDER "services/play-splits/" PLAY_CLIENT

static bool play_file(const char *rest)
{
    char *path = mg_sprintf("%s/%s", megler_data_dir(), rest);
    mg_stat st;
    const bool is = mg_path_stat(path, &st, NULL) && !st.is_dir && st.size > 0;
    free(path);
    return is;
}

/* What the app asked of the phone, once it has asked `want` (or nothing, for ""). */
static void play_asked(const char *want)
{
    char heard[sizeof(g_system_heard)];
    int tries;
    for (tries = 0; tries < 150; tries++) {
        mg_lock_acquire(&g_system_lock);
        mg_strlcpy(heard, g_system_heard, sizeof(heard));
        mg_lock_release(&g_system_lock);
        if (!strcmp(heard, want) || !*want) break;
        mg_sleep_ns(20000000ull);
    }
    say("  asked of the phone: %s", *heard ? heard : "(nothing)");
    CHECK(!strcmp(heard, want));
}

/* The client's copy in the library, and the folder of its splits when the Play Store has added one; which run this is. */
static const char *play_client_before(const char *apk)
{
    char *dir = mg_sprintf("%s/library", megler_data_dir()), *copy = mg_sprintf("%s/library/playclient.apk", megler_data_dir());
    size_t size = 0;
    void *bytes = mg_file_read_all(apk, &size);
    mg_path_mkdirs(dir);
    CHECK(bytes && mg_file_write_all(copy, bytes, size));
    free(bytes);
    free(dir);
    if (g_play_lost) {
        /* The app installed again without the module the Play Store added: Google Play's update of it, when it did not know. */
        char *split = mg_sprintf("%s/library/playclient.apk.splits/split_extra.apk", megler_data_dir());
        CHECK(play_file("library/playclient.apk.splits/split_extra.apk") && mg_path_remove(split, NULL));
        free(split);
    }
    /* (`running`: the split there, the run started without it, as an app that ran when the Play Store added it) */
    if (play_file("library/playclient.apk.splits/split_extra.apk") && !g_play_running) g_splits_dir = mg_sprintf("%s.splits", copy);
    g_play_phase = g_play_no_store ? 0 : g_play_lost ? 4 : g_play_running ? 5 : g_play_held ? 6 : g_play_confirm ? 7 : !g_splits_dir ? 1 : !play_file(PLAY_FOLDER "/3.request") ? 2 : 3;
    if (g_play_confirm) {
        /* (the client's word for its confirm steps, in its shared folder) */
        char *mark = mg_sprintf("%s/" PLAY_FOLDER "/confirm-mode", megler_data_dir());
        CHECK(mg_file_write_all(mark, "1", 1));
        free(mark);
    }
    say("the Play client's run %d: %s", g_play_phase,
        g_play_phase == 0 ? "a phone without the Play Store" : g_play_phase == 1 ? "a Play Store that does not take the request up"
        : g_play_phase == 6 ? "started anew after a request the Play Store did not take"
        : g_play_phase == 2 ? "the module extra added by the Play Store" : g_play_phase == 3 ? "the module files there to take"
        : g_play_phase == 4 ? "the module extra installed, and the app installed again without it"
        : "the module extra installed while the app ran");
    return copy;
}

static int run_playclient(void)
{
    static const char *const steps0[] = { "bound", "licensing", "no-store" }, *const steps1[] = { "bound", "licensing", "unanswered", "held" };
    static const char *const steps6[] = { "bound", "licensing", "held" };
    static const char *const steps2[] = { "split-listed", "split-loaded", "bound", "licensing", "installed", "session-states", "deferred", "cancel-unknown", "files-asked" };
    static const char *const steps3[] = { "split-listed", "split-loaded", "bound", "licensing", "files-given", "files-loaded" };
    static const char *const steps5[] = { "bound", "licensing", "installed-as-files" };
    /* (Run 4, the module lost, is the client's first run again: it has no module and asks for it.) */
    const char *const *steps = g_play_phase == 0 ? steps0 : g_play_phase == 1 || g_play_phase == 4 ? steps1 : g_play_phase == 2 ? steps2
                             : g_play_phase == 5 ? steps5 : g_play_phase == 6 ? steps6 : steps3;
    const int count = g_play_phase == 0 ? (int)MG_COUNT(steps0) : g_play_phase == 1 || g_play_phase == 4 ? (int)MG_COUNT(steps1)
                    : g_play_phase == 2 ? (int)MG_COUNT(steps2) : g_play_phase == 5 ? (int)MG_COUNT(steps5) : g_play_phase == 6 ? (int)MG_COUNT(steps6)
                    : (int)MG_COUNT(steps3);
    static const char bg[] = "background=com.android.vending/megler.PlaySplits." PLAY_CLIENT ";";
    static const char bg_end[] = "background-end=com.android.vending/megler.PlaySplits." PLAY_CLIENT ";";
    char text[200];
    int at = -1, i;
    expect_line("I/PlayClientTest: onCreate", &at, 120);
    expect_line(g_play_phase < 2 || g_play_phase >= 4 ? "I/PlayClientTest: splits null files-asked=false"
                : g_play_phase == 2 ? "I/PlayClientTest: splits [extra] files-asked=false" : "I/PlayClientTest: splits [extra] files-asked=true", &at, 60);
    for (i = 0; i < count; i++) {
        snprintf(text, sizeof(text), "I/PlayClientTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    snprintf(text, sizeof(text), "I/PlayClientTest: done ok=%d failed=0", count);
    expect_line(text, &at, 60);
    /* The bind is Megler's stand-in's in every run: the Play Store is another process, if the phone has it at all. */
    CHECK(find_line("I/MeglerPlaySplits: the app binds the Play Store's split install service", 0) >= 0);
    /* The Play Store's licensing service bound by an app that does not ask for its permission (this one): refused as Android
       refuses it -- or, with no Play Store, the bind failing (megler.PlayLicensing). Nothing is written or started for it. */
    CHECK(find_line(g_play_phase == 0 ? "I/PlayClientTest: licensing bind: unbound" : "I/PlayClientTest: licensing bind: refused", 0) >= 0);
    if (g_play_phase == 0)
        CHECK(find_line("I/MeglerPlayLicensing: the app binds the Play Store's licensing service: the phone has no Play Store; the bind fails", 0) >= 0);
    switch (g_play_phase) {
    case 0:
        /* No Play Store among the phone's apps: Play Core's error for that, at once; nothing written, nothing started. */
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -14: the phone has no Play Store to ask for [module extra]", 0) >= 0);
        CHECK(find_line("I/PlayClientTest: asked extra: error -14 quick=true", 0) >= 0);
        CHECK(!play_file(PLAY_FOLDER "/1.request"));
        play_asked("");
        break;
    case 1:
        /* The request written and the Play Store asked for, with the word that this app has a request; none comes up here,
           and the app is not left waiting. */
        CHECK(find_line("I/MeglerPlaySplits: request 1 ([module extra]): the Play Store is started for it", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -9: the Play Store did not take request 1", 0) >= 0);
        CHECK(find_line("I/PlayClientTest: asked extra: error -9 quick=false", 0) >= 0);
        /* Not started again in this run, nor for a quarter of an hour after: the app asked again is told -9 at once. */
        CHECK(find_line("I/MeglerPlaySplits: the Play Store is not started again for the app's requests in this run of the app, nor for 15 min after (1 in a row): "
                        "it did not take request 1", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -9: the Play Store is not started again for [module extra] in this run of the app: "
                        "it did not take request 1", 0) >= 0);
        CHECK(play_file(PLAY_FOLDER "/1.request") && !play_file(PLAY_FOLDER "/1.events") && !play_file(PLAY_FOLDER "/2.request") && play_file(PLAY_FOLDER "/holds"));
        /* Started in the background, the app staying in front; lost there, and let go of. */
        CHECK(find_line("I/MeglerPlaySplits: request 1 ([module extra]): the Play Store is started for it, in the background", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 1: the Play Store started in the background for it is not to be had", 0) >= 0);
        snprintf(text, sizeof(text), "%s%s", bg, bg_end);
        play_asked(text);
        break;
    case 6:
        /* Started anew within the quarter of an hour: request 1, not taken, is not passed to the Play Store again, and nothing
           else is; the app is told why at once. */
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -9: the Play Store is not started again for [module extra] for ", 0) >= 0);
        CHECK(find_line(" more (1 request of the app it failed or did not take, the last ", 0) >= 0 && find_line(" ago: it did not take request 1)", 0) >= 0);
        CHECK(find_line("the Play Store is started for it", 0) < 0);
        CHECK(!play_file(PLAY_FOLDER "/1.events") && !play_file(PLAY_FOLDER "/2.request"));
        play_asked("");
        break;
    case 4:
        /* What the Play Store said of request 1, INSTALLED, is so no longer: the app has no such split now. Not said to the
           app again, but asked of the Play Store anew (which the test's shell does not start: SERVICE_DIED). */
        CHECK(find_line("I/MeglerPlaySplits: request 1 ([module extra]) asked again: what the Play Store said of it is so no longer"
                        " (the app has no module extra among its splits); asked anew", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 2 ([module extra]): the Play Store is started for it", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -9: the Play Store did not take request 2", 0) >= 0);
        CHECK(find_line("answered from what the Play Store said of it", 0) < 0 && find_line("is in state 5", 0) < 0);
        /* (the Play Store's run before took request 1 and served it: what held the app's requests back was let go then) */
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -9: the Play Store is not started again for [module extra] in this run of the app: "
                        "it did not take request 2", 0) >= 0);
        CHECK(play_file(PLAY_FOLDER "/2.request") && !play_file(PLAY_FOLDER "/2.events") && !play_file(PLAY_FOLDER "/3.request"));
        snprintf(text, sizeof(text), "%s%s", bg, bg_end);
        play_asked(text);
        break;
    case 2:
        /* The module of the run before, which the Play Store has installed since and the app now runs with: answered as the
           Play Store answers a request with nothing to do, and the Play Store not started for it (Play Core answers so
           itself; an app that asks anyway is not to see the Play Store come in front). The module `files` is a new request,
           and the Play Store is started for that. */
        CHECK(find_line("I/MeglerPlaySplits: [module extra]: every module asked for is among the app's splits: answered INSTALLED (session 0)", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 2 ([module extra]) asked again", 0) < 0);
        CHECK(find_line("I/MeglerPlaySplits: the app asks for its sessions: 0", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -5: a deferred install or uninstall (transaction 8) asked for [module extra]", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: the app is told error -4: session 77 to cancel is none the Play Store is working on for this app", 0) >= 0);
        CHECK(wait_line("I/MeglerPlaySplits: request 3 ([module files]): the Play Store is started for it", 0, 30) >= 0);
        CHECK(play_file(PLAY_FOLDER "/3.request"));
        /* (the request open as the run ends: its start not let go of yet) */
        play_asked(bg);
        break;
    case 5:
        /* The module the Play Store installed into the app's package after this run of it began (issue #76: TikTok Lite asked
           for df_edit_filter again and again, the Play Store shown each time): what the Play Store said of request 2 is so
           still -- the split is beside the APK --, and its INSTALLED is given as SplitCompat's files, the split just
           installed, which the app loads while it runs, as Android gives a running app what was installed into it. The Play
           Store is not asked again. */
        CHECK(find_line("I/MeglerPlaySplits: request 2 ([module extra]) asked again: answered from what the Play Store said of it", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: session 41 installed modules into the app after this run of it began: given as 1 split files to take", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 2: session 41 is in state 3, with 1 split files to take", 0) >= 0);
        CHECK(find_line("asked anew", 0) < 0 && !play_file(PLAY_FOLDER "/3.request"));
        play_asked("");
        break;
    default:
        /* The file the Play Store handed over, where this app reads it; nothing more is asked of the Play Store. */
        CHECK(find_line("I/MeglerPlaySplits: request 3 ([module files]) asked again: answered from what the Play Store said of it", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 3: session 42 is in state 3, with 1 split files to take", 0) >= 0);
        CHECK(play_file(PLAY_FOLDER "/files/42/files.apk"));
        play_asked("");
        break;
    }
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/PlayClientTest: onDestroy", &at);
    if (g_failed) {
        say_app_lines("/PlayClientTest: ");
        say_app_lines("/MeglerPlaySplits: ");
    }
    return g_failed;
}

static int run_playstore(void)
{
    /* The client's latest request: for the module the stand-in installs with a session (1, and 2 once the client lost it), or
       for the one it hands over as a file (3). */
    const int request = play_file(PLAY_FOLDER "/3.request") ? 3 : play_file(PLAY_FOLDER "/2.request") ? 2 : 1;
    const bool files = request == 3;
    const int session = files ? 42 : 41, last = files ? 3 : 5;
    char text[200];
    int at = -1, said = -1, i;
    /* Started in the background for the client's request: no activity, as Android starts a process for a service. */
    expect_line("I/Megler: started in the background for another app's request (megler.PlaySplits." PLAY_CLIENT "): no activity is started", &said, 120);
    /* Megler takes the request up in the Play Store's process, and binds the Play Store's own service for it. */
    snprintf(text, sizeof(text), "I/MeglerPlaySplits: request %d of " PLAY_CLIENT " ([module %s]) is taken up: passed to the Play Store's split install service as the app's call",
             request, files ? "files" : "extra");
    expect_line(text, &said, 120);
    expect_line("I/PlayStoreTest: service bound action=com.google.android.play.core.splitinstall.BIND_SPLIT_INSTALL_SERVICE", &at, 60);
    /* The service is called as the client: the call's package is one of the calling uid's, and that app is in front. */
    snprintf(text, sizeof(text), "I/PlayStoreTest: startInstall package=" PLAY_CLIENT " modules=[%s] playcore=11004 caller-owns=true", files ? "files" : "extra");
    expect_line(text, &at, 60);
    /* The client's splits as Android names them: none before the module is added, and none once it was lost; the module, its
       file there to be read, when the client asks for the second module. */
    expect_line(files ? "I/PlayStoreTest: the app's splits as the Play Store sees them: [extra] same=true readable=true"
                      : "I/PlayStoreTest: the app's splits as the Play Store sees them: none", &at, 60);
    snprintf(text, sizeof(text), "I/PlayStoreTest: Start install for package: " PLAY_CLIENT " session %d", session);
    expect_line(text, &at, 60);
    /* What the service says, kept in its order for the client: the callback's call, then each state. The client is in front
       all along, as on Android: nothing brings it back. */
    snprintf(text, sizeof(text), "I/MeglerPlaySplits: request %d of " PLAY_CLIENT ": the Play Store calls the callback (call 2)", request);
    expect_line(text, &said, 60);
    for (i = 1; i <= last; i++) {
        snprintf(text, sizeof(text), "I/MeglerPlaySplits: request %d of " PLAY_CLIENT ": the Play Store says session %d is in state %d", request, session, i);
        expect_line(text, &said, 120);
    }
    /* ...and the end. */
    snprintf(text, sizeof(text), "I/MeglerPlaySplits: request %d of " PLAY_CLIENT " is over; the app, in front all along, reads it", request);
    expect_line(text, &said, 60);
    CHECK(find_line("the app is shown again", 0) < 0);
    if (files) {
        /* The split read out of the Play Store's provider here, where it can be, into the folder the client reads. */
        CHECK(find_line("I/PlayStoreTest: the provider's file files.apk is opened", 0) >= 0);
        CHECK(find_line("I/MeglerPlaySplits: request 3 of " PLAY_CLIENT ": 1 split files copied for the app to take", 0) >= 0);
        CHECK(play_file(PLAY_FOLDER "/files/42/files.apk"));
    } else {
        /* No session for what the store brings by itself, in Android's words where installing is forbidden; the client's is the first. */
        CHECK(find_line("I/PlayStoreTest: brought by itself: User restriction prevents installing", 0) >= 0);
        /* The session that inherits the client's APKs: its split added beside the client's APK in the library. */
        CHECK(find_line("I/Megler: install: session 1 made for " PLAY_CLIENT ", to add to the APKs it is installed with", 0) >= 0);
        CHECK(find_line("java: the split extra is added to " PLAY_CLIENT " (split_extra.apk beside its other splits); the app has it from its next start", 0) >= 0);
        CHECK(find_line("I/PlayStoreTest: install session 1 status=0 package=" PLAY_CLIENT, 0) >= 0);
        CHECK(play_file("library/playclient.apk.splits/split_extra.apk"));
    }
    snprintf(text, sizeof(text), PLAY_FOLDER "/%d.events", request);
    CHECK(play_file(text));
    /* The request served: what held the client's requests back (the one before that this Play Store did not take) is let go. */
    CHECK(!play_file(PLAY_FOLDER "/holds"));
    /* And nothing asked of the shell: the client is in front all along, and the Play Store showed nothing. */
    play_asked("");
    CHECK(find_line("I/PlayStoreTest: onCreate", 0) < 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0 && find_line("I/PlayStoreTest: refused", 0) < 0);
    /* The shell's stop ends it, with no activity to finish. */
    {
        int tries;
        megler_stop();
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && g_status == 0);
        if (g_exited) say("  the Play Store ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
        else say("  the Play Store did not end after the stop");
    }
    if (g_failed) {
        say_app_lines("/PlayStoreTest: ");
        say_app_lines("/MeglerPlaySplits: ");
    }
    return g_failed;
}

/* The text of a file of the client's Play folder, NULL when it is not there; the caller frees it. */
static char *play_read(const char *name)
{
    char *path = mg_sprintf("%s/" PLAY_FOLDER "/%s", megler_data_dir(), name), *text = NULL;
    size_t size = 0;
    void *bytes = mg_file_read_all(path, &size);
    if (bytes) text = mg_sprintf("%.*s", (int)size, (const char *)bytes);
    free(bytes);
    free(path);
    return text;
}

/* Lines added to a file of the client's Play folder, as the Play Store's side adds them. */
static void play_append(const char *name, const char *lines)
{
    char *path = mg_sprintf("%s/" PLAY_FOLDER "/%s", megler_data_dir(), name);
    FILE *f = fopen(path, "ab");
    CHECK(f != NULL);
    if (f) {
        fputs(lines, f);
        fclose(f);
    }
    free(path);
}

/*
 * playstore confirm: the stand-in Play Store, started in the background for the request the test wrote (the module
 * `confirm`), answers REQUIRES_USER_CONFIRMATION with a PendingIntent of its activity; Megler writes that activity's Intent
 * beside the request and names it in the state for the app. playstore confirmed: the Play Store started in front for the
 * confirmation the client showed -- its activity is started with the Intent of its own PendingIntent.
 */
static int run_playstore_confirm(void)
{
    int at = -1, said = -1;
    if (g_play_store_confirm) {
        char *events;
        expect_line("I/Megler: started in the background for another app's request (megler.PlaySplits." PLAY_CLIENT "): no activity is started", &said, 120);
        expect_line("I/PlayStoreTest: startInstall package=" PLAY_CLIENT " modules=[confirm] playcore=0 caller-owns=true", &at, 60);
        expect_line("I/MeglerPlaySplits: request " PLAY_CONFIRM_REQUEST " of " PLAY_CLIENT ": the Play Store asks the user to confirm session 44 (megler.test.playstore.Main): the app is given it to show", &said, 60);
        expect_line("I/MeglerPlaySplits: request " PLAY_CONFIRM_REQUEST " of " PLAY_CLIENT ": the Play Store says session 44 is in state 8", &said, 60);
        events = play_read(PLAY_CONFIRM_REQUEST ".events");
        /* (org.json writes a slash escaped) */
        CHECK(events && strstr(events, "\"user_confirmation_intent\":[\"confirm\",{\"file\":\"" PLAY_CONFIRM_REQUEST ".confirm-44\",\"component\":\"com.android.vending\\/megler.test.playstore.Main\"}]") != NULL);
        if (events && g_failed) say("  the events: %s", events);
        free(events);
        CHECK(play_file(PLAY_FOLDER "/" PLAY_CONFIRM_REQUEST ".confirm-44"));
        CHECK(find_line("I/PlayStoreTest: onCreate", 0) < 0);
        play_asked("");
        {
            int tries;
            megler_stop();
            for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
            CHECK(g_exited && g_status == 0);
        }
    } else {
        /* Its activity, started with the Intent of the Play Store's own PendingIntent, as the confirmation is on Android. */
        expect_line("I/MeglerPlaySplits: an app shows the confirmation " PLAY_CONFIRM_REQUEST ".confirm-44: its activity started with the Intent of the Play Store's own PendingIntent", &said, 120);
        expect_line("I/PlayStoreTest: onCreate confirm_session=44", &at, 60);
        CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
        back_and_end("I/PlayStoreTest: onDestroy", &at);
    }
    if (g_failed) {
        say_app_lines("/PlayStoreTest: ");
        say_app_lines("/MeglerPlaySplits: ");
    }
    return g_failed;
}

/*
 * playclient confirm: the client asks for the module `confirm`; the test, as the Play Store's side, takes the request up and
 * says REQUIRES_USER_CONFIRMATION with the confirmation the Play Store wrote in its run before. The client gets a
 * PendingIntent of its own and shows it (startIntentSenderForResult): the shell is asked to start the Play Store's activity
 * in front, with the file of its Intent, the request is followed again, and INSTALLED, said after, reaches the client.
 */
static int run_playconfirm(void)
{
    static const char *const steps[] = { "bound", "confirm-asked", "confirm-shown", "confirmed-installed" };
    char text[600], name[32];
    int at = -1, i, request = 0;
    expect_line("I/PlayClientTest: onCreate", &at, 120);
    expect_line("I/PlayClientTest: bound ok", &at, 60);
    CHECK(wait_line("I/MeglerPlaySplits: request 21 ([module confirm]): the Play Store is started for it, in the background", 0, 60) >= 0);
    request = 21;
    snprintf(name, sizeof(name), "%d.events", request);
    snprintf(text, sizeof(text),
             "{\"taken\":true}\n{\"state\":{\"session_id\":[\"int\",44],\"status\":[\"int\",8],\"error_code\":[\"int\",0],\"bytes_downloaded\":[\"long\",0],"
             "\"total_bytes_to_download\":[\"long\",1000],\"module_names\":[\"list\",[[\"string\",\"confirm\"]]],"
             "\"user_confirmation_intent\":[\"confirm\",{\"file\":\"" PLAY_CONFIRM_REQUEST ".confirm-44\",\"component\":\"com.android.vending/megler.test.playstore.Main\"}]}}\n");
    play_append(name, text);
    expect_line("I/PlayClientTest: confirm-asked ok", &at, 60);
    expect_line("I/PlayClientTest: confirm-shown ok", &at, 60);
    CHECK(wait_line("I/MeglerPlaySplits: the app shows the Play Store's confirmation " PLAY_CONFIRM_REQUEST ".confirm-44, the Play Store in front with it: request 21 is followed again", 0, 30) >= 0);
    /* The Play Store's activity asked for in front -- its class, the file of its Intent after it -- after the start in the
       background was let go of with the request's end. */
    play_asked("background=com.android.vending/megler.PlaySplits." PLAY_CLIENT ";background-end=com.android.vending/megler.PlaySplits." PLAY_CLIENT
               ";launch=com.android.vending/megler.test.playstore.Main;");
    /* The user's answer given, the Play Store goes on: INSTALLED. */
    play_append(name, "{\"state\":{\"session_id\":[\"int\",44],\"status\":[\"int\",5],\"error_code\":[\"int\",0],\"bytes_downloaded\":[\"long\",1000],"
                      "\"total_bytes_to_download\":[\"long\",1000],\"module_names\":[\"list\",[[\"string\",\"confirm\"]]]}}\n");
    expect_line("I/PlayClientTest: confirmed-installed ok", &at, 60);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/PlayClientTest: %s ok", steps[i]);
        CHECK(find_line(text, 0) >= 0);
    }
    expect_line("I/PlayClientTest: done ok=4 failed=0", &at, 30);
    {
        char *mark = mg_sprintf("%s/" PLAY_FOLDER "/confirm-mode", megler_data_dir());
        mg_path_remove(mark, NULL);
        free(mark);
    }
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/PlayClientTest: onDestroy", &at);
    if (g_failed) {
        say_app_lines("/PlayClientTest: ");
        say_app_lines("/MeglerPlaySplits: ");
    }
    return g_failed;
}

/* ------------------------------------------------------ Google Play licensing */

/*
 * lvlclient and playstore licensing (docs/PLAY-LICENSING.md): an app that checks its licence as Google's License
 * Verification Library does (and as PairIP's check, its second version), on Megler's stand-in for the Play Store's licensing
 * service, and the stand-in Play Store whose licensing service answers. Run in turn over one data folder
 * (tools/build-tests.sh):
 *
 *   lvlclient no-store    a phone without the Play Store: the bind fails at once, nothing written, nothing started
 *   lvlclient             a phone with the stand-in Play Store (MG_JAVA_OTHER_APKS, described as the shell describes it):
 *                         the bind writes a visit and asks the shell to start the Play Store in the background
 *                         (megler_system_host.background_app), and this test plays the Play Store's side of the files --
 *                         the app is connected only once it says its service is bound; each answer it writes (LICENSED
 *                         with signed data, NOT_LICENSED with none, the second version's Bundle) reaches the app's
 *                         listener exactly; the visit let go, its start is let go of too, the next checks are a new visit,
 *                         the Play Store started again, and left unanswered
 *   playstore licensing   the stand-in Play Store, started as the shell starts it in the background for the client: no
 *                         activity, Megler takes that visit up, binds the Play Store's own licensing service and passes it
 *                         the client's two checks as the client's calls, off the main thread; the answers are written for
 *                         the client, which is not asked to be shown (it is in front)
 *   lvlclient refused     the Play Store's start in the background refused: the bind fails (LVL's RETRY), and the visit
 *                         holds the next ones back -- not again in this run, nor for 15 minutes after (the file `holds`)
 *   lvlclient held        the run after: the bind fails at once, nothing asked of the shell
 */
#define LVL_FOLDER "services/play-splits/" LVL_CLIENT "/licensing"

/* The text of a file of the client's licensing folder, NULL when it is not there; the caller frees it. */
static char *lvl_read(const char *name)
{
    char *path = mg_sprintf("%s/" LVL_FOLDER "/%s", megler_data_dir(), name), *text = NULL;
    size_t size = 0;
    void *bytes = mg_file_read_all(path, &size);
    if (bytes) text = mg_sprintf("%.*s", (int)size, (const char *)bytes);
    free(bytes);
    free(path);
    return text;
}

static bool lvl_has(const char *name)
{
    char *text = lvl_read(name);
    const bool has = text != NULL;
    free(text);
    return has;
}

/* Lines added to a file of the client's licensing folder, as the Play Store's side adds them. */
static void lvl_append(const char *name, const char *lines)
{
    char *path = mg_sprintf("%s/" LVL_FOLDER "/%s", megler_data_dir(), name);
    FILE *f = fopen(path, "ab");
    CHECK(f != NULL);
    if (f) {
        fputs(lines, f);
        fclose(f);
    }
    free(path);
}

/* The line of check `id` in visit `visit`'s asks, once the app has written it (60 s at most): copied to `line`. */
static bool lvl_ask(int visit, int id, char *line, size_t size)
{
    char name[32], want[32];
    int tries;
    snprintf(name, sizeof(name), "%d.asks", visit);
    snprintf(want, sizeof(want), "\"check\":%d", id);
    for (tries = 0; tries < 600; tries++) {
        char *text = lvl_read(name), *at = text;
        while (at && *at) {
            char *end = strchr(at, '\n'), *hit;
            if (!end) break;
            *end = 0;
            hit = strstr(at, want);
            if (hit && (hit[strlen(want)] == ',' || hit[strlen(want)] == '}')) {
                mg_strlcpy(line, at, size);
                free(text);
                return true;
            }
            at = end + 1;
        }
        free(text);
        mg_sleep_ns(100000000ull);
    }
    say("  visit %d has no check %d in its asks", visit, id);
    line[0] = 0;
    return false;
}

/* The nonce a check's line carries, and the one the app said it made for that check: the same. */
static long long lvl_nonce(const char *line, int id)
{
    char said[48];
    const char *n = strstr(line, "\"nonce\":");
    long long nonce = n ? strtoll(n + 8, NULL, 10) : 0;
    snprintf(said, sizeof(said), "I/LvlClientTest: check %d nonce=", id);
    {
        int at = find_line(said, 0);
        const char *l = at >= 0 ? strstr(line_at(at), "nonce=") : NULL;
        CHECK(n != NULL && l != NULL && strtoll(l + 6, NULL, 10) == nonce);
    }
    return nonce;
}

static int run_lvlclient(void)
{
    static const char bg[] = "background=com.android.vending/megler.PlayLicensing." LVL_CLIENT ";";
    static const char bg_end[] = "background-end=com.android.vending/megler.PlayLicensing." LVL_CLIENT ";";
    static const char *const steps[] = { "bind-waits", "connected", "licensed", "not-licensed", "v2", "new-visit" };
    char text[400], line[400];
    int at = -1, i;
    expect_line("I/LvlClientTest: onCreate", &at, 120);
    /* Megler's Binder: two calls passed on at once, each its own thread's caller. */
    expect_line("I/LvlClientTest: relayed-uid-per-thread ok", &at, 60);
    if (g_lvl_no_store) {
        /* No Play Store among the phone's apps: the bind fails, as on Android; nothing written, nothing asked of the shell. */
        expect_line("I/LvlClientTest: bound=false", &at, 30);
        expect_line("I/LvlClientTest: no-store ok", &at, 30);
        expect_line("I/LvlClientTest: done ok=2 failed=0", &at, 30);
        CHECK(find_line("I/MeglerPlayLicensing: the app binds the Play Store's licensing service: the phone has no Play Store; the bind fails", 0) >= 0);
        CHECK(!lvl_has("1.request"));
        play_asked("");
    } else if (g_lvl_refused || g_lvl_held) {
        /* The Play Store's start in the background refused: the bind fails, as on a phone whose Play Store cannot be reached,
           and the visit holds the next ones back, in this run and for 15 minutes after. The run after binds in those 15
           minutes: the bind fails at once, nothing asked of the shell. */
        char *holds;
        expect_line("I/LvlClientTest: bound=false", &at, 30);
        expect_line("I/LvlClientTest: no-store ok", &at, 30);
        expect_line("I/LvlClientTest: done ok=2 failed=0", &at, 30);
        if (g_lvl_refused) {
            CHECK(find_line("(a bind): the Play Store is started in the background to bind its licensing service for the app", 0) >= 0);
            CHECK(find_line("is lost: the Play Store could not be started in the background; the app's checks are not passed on", 0) >= 0);
            CHECK(find_line("I/MeglerPlayLicensing: the Play Store is not started for the app's checks again in this run, nor for 15 min after (1 in a row)", 0) >= 0);
            play_asked(bg);
        } else {
            CHECK(find_line("I/MeglerPlayLicensing: the app binds the Play Store's licensing service: the bind fails, the Play Store is not started for the app's checks for ", 0) >= 0);
            CHECK(find_line("is started in the background", 0) < 0);
            play_asked("");
        }
        holds = lvl_read("holds");
        CHECK(holds && strstr(holds, "\"failures\":1") && strstr(holds, "\"version\":1") && strstr(holds, "could not be started in the background"));
        if (holds) say("  the holds: %s", holds);
        free(holds);
    } else {
        /* The bind: a visit written, the Play Store asked for with the word that this app binds its licensing service -- and
           the app not connected before the Play Store says its service is bound. */
        expect_line("I/LvlClientTest: bound=true", &at, 30);
        CHECK(wait_line("I/MeglerPlayLicensing: visit 1 (a bind): the Play Store is started in the background to bind its licensing service for the app", 0, 30) >= 0);
        expect_line("I/LvlClientTest: bind-waits ok", &at, 60);
        {
            char *request = lvl_read("1.request");
            CHECK(request && strstr(request, "\"app\":\"" LVL_CLIENT "\"") && strstr(request, "\"version\":1") && strstr(request, "\"background\":true"));
            free(request);
        }
        play_asked(bg);
        /* The Play Store's side: the visit taken up, its service bound. */
        lvl_append("1.events", "{\"taken\":true}\n{\"bound\":true}\n");
        expect_line("I/LvlClientTest: connected ok", &at, 60);
        /* (with how long after the Play Store's start, in the log for tuning the waits) */
        CHECK(find_line("I/MeglerPlayLicensing: visit 1: the Play Store's licensing service is bound, ", 0) >= 0
              && find_line(" ms after the Play Store was started; 1 connections told", 0) >= 0);
        /* Check 1, as LVL asks: its nonce and package as the app gave them; answered LICENSED with data the server signed. */
        CHECK(lvl_ask(1, 1, line, sizeof(line)));
        CHECK(strstr(line, "\"package\":\"" LVL_CLIENT "\"") != NULL && strstr(line, "\"v2\"") == NULL);
        snprintf(text, sizeof(text), "{\"answer\":1,\"code\":0,\"signedData\":\"0|%lld|" LVL_CLIENT "|1|test-user|1700000000000\",\"signature\":\"c2lnbmF0dXJl\"}\n",
                 lvl_nonce(line, 1));
        lvl_append("1.events", text);
        expect_line("I/LvlClientTest: licensed ok", &at, 60);
        /* The app's word that it runs behind the Play Store, before its first check. */
        {
            char *asks = lvl_read("1.asks");
            CHECK(asks && !strncmp(asks, "{\"seen\":true}\n", 14));
            free(asks);
        }
        /* Check 2: NOT_LICENSED, which the Play Store gives with no data. */
        CHECK(lvl_ask(1, 2, line, sizeof(line)));
        lvl_nonce(line, 2);
        lvl_append("1.events", "{\"answer\":2,\"code\":1}\n");
        expect_line("I/LvlClientTest: not-licensed ok", &at, 60);
        /* Check 3, the second version: the package and the extras as written; its answer a code and a Bundle -- and with it,
           the visit let go. */
        CHECK(lvl_ask(1, 3, line, sizeof(line)));
        CHECK(strstr(line, "\"v2\":true") != NULL && strstr(line, "\"extras\":{\"source\":[\"string\",\"test\"]}") != NULL
              && strstr(line, "\"package\":\"" LVL_CLIENT "\"") != NULL);
        lvl_append("1.events", "{\"answer\":3,\"v2\":true,\"code\":0,\"bundle\":{\"LICENSE_DATA\":[\"string\",\"token-" LVL_CLIENT "\"]}}\n{\"released\":true}\n");
        expect_line("I/LvlClientTest: v2 ok", &at, 60);
        /* Checks 4 and 5, after the visit was let go: visit 2, the Play Store asked for again; not answered here, so nothing in
           the ten seconds LVL waits. Visit 1's asks and events are gone with it (only its answers' readers had them). */
        expect_line("I/LvlClientTest: new-visit ok", &at, 60);
        CHECK(find_line("I/MeglerPlayLicensing: visit 1 is over: the Play Store let it go", 0) >= 0);
        CHECK(find_line("I/MeglerPlayLicensing: visit 2 (check 4): the Play Store is started in the background to bind its licensing service for the app", 0) >= 0);
        /* A visit with answers holds nothing back. */
        CHECK(!lvl_has("holds"));
        CHECK(lvl_has("2.request") && !lvl_has("1.request") && !lvl_has("1.asks") && !lvl_has("1.events") && !lvl_has("2.events"));
        CHECK(lvl_ask(2, 4, line, sizeof(line)));
        lvl_nonce(line, 4);
        CHECK(lvl_ask(2, 5, line, sizeof(line)));
        CHECK(strstr(line, "\"v2\":true") != NULL);
        /* The Play Store started for visit 1, let go of when it let the visit go, and started again for visit 2. */
        snprintf(text, sizeof(text), "%s%s%s", bg, bg_end, bg);
        play_asked(text);
        for (i = 0; i < (int)MG_COUNT(steps); i++) {
            snprintf(text, sizeof(text), "I/LvlClientTest: %s ok", steps[i]);
            CHECK(find_line(text, 0) >= 0);
        }
        expect_line("I/LvlClientTest: done ok=7 failed=0", &at, 30);
        /* Each answer given as the Play Store's service gave it. */
        CHECK(find_line("I/MeglerPlayLicensing: check 1: the Play Store's licensing service answers 0; given to the app's listener", 0) >= 0);
        CHECK(find_line("I/MeglerPlayLicensing: check 2: the Play Store's licensing service answers 1; given to the app's listener", 0) >= 0);
        CHECK(find_line("I/MeglerPlayLicensing: check 3 (the second version): the Play Store's licensing service answers 0; given to the app's listener", 0) >= 0);
    }
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/LvlClientTest: onDestroy", &at);
    if (g_failed) {
        say_app_lines("/LvlClientTest: ");
        say_app_lines("/MeglerPlayLicensing: ");
    }
    return g_failed;
}

static int run_lvlstore(void)
{
    char text[400], line[400];
    char *events;
    long long nonce = 0;
    int at = -1, said = -1;
    /* What the client left: visit 2, with check 4 (the first version) and check 5 (the second). */
    CHECK(lvl_ask(2, 4, line, sizeof(line)));
    {
        const char *n = strstr(line, "\"nonce\":");
        if (n) nonce = strtoll(n + 8, NULL, 10);
    }
    /* Started in the background for the client's checks: no activity, as Android starts a process for a service. */
    expect_line("I/Megler: started in the background for another app's request (megler.PlayLicensing." LVL_CLIENT "): no activity is started", &said, 120);
    /* Megler takes the visit up in the Play Store's process, and binds the Play Store's own licensing service for it. */
    expect_line("I/MeglerPlayLicensing: visit 2 of " LVL_CLIENT " is taken up in the background: its checks go to the Play Store's licensing service as the app's calls", &said, 120);
    expect_line("I/PlayStoreTest: licensing bound action=com.android.vending.licensing.ILicensingService", &at, 60);
    expect_line("I/MeglerPlayLicensing: visit 2 of " LVL_CLIENT ": the licensing service is bound; the app's checks are waited for", &said, 60);
    /* Each check as the client's call: the package one of the calling uid's, on a thread that is not the main one. */
    snprintf(text, sizeof(text), "I/PlayStoreTest: checkLicense package=" LVL_CLIENT " nonce=%lld caller-owns=true off-main=true", nonce);
    expect_line(text, &at, 60);
    expect_line("I/PlayStoreTest: checkLicenseV2 package=" LVL_CLIENT " extras=test caller-owns=true off-main=true", &at, 60);
    CHECK(wait_line("I/MeglerPlayLicensing: visit 2 of " LVL_CLIENT ": check 4 answered 0 by the licensing service", 0, 60) >= 0);
    CHECK(wait_line("I/MeglerPlayLicensing: visit 2 of " LVL_CLIENT ": check 5 answered 0 by the licensing service", 0, 60) >= 0);
    expect_line("I/MeglerPlayLicensing: visit 2 of " LVL_CLIENT " is over (every check passed is answered), ", &said, 60);
    CHECK(find_line("2 of 2 checks answered: the app, in front, reads it; this process waits to be let go of", 0) >= 0);
    /* What the client will read: taken, bound, each check passed and its answer as the service gave it, and the visit's end. */
    events = lvl_read("2.events");
    CHECK(events && !strncmp(events, "{\"taken\":true}\n{\"bound\":true}\n", 30));
    snprintf(text, sizeof(text), "{\"answer\":4,\"code\":0,\"signedData\":\"0|%lld|" LVL_CLIENT "|1|store-user|1700000000000\",\"signature\":\"c3RvcmUtc2lnbmF0dXJl\"}\n", nonce);
    CHECK(events && strstr(events, text) != NULL);
    CHECK(events && strstr(events, "{\"answer\":5,\"code\":0,\"v2\":true,\"bundle\":{\"LICENSE_DATA\":[\"string\",\"store-token-" LVL_CLIENT "\"]}}\n") != NULL);
    CHECK(events && strstr(events, "{\"passed\":4}\n") != NULL && strstr(events, "{\"passed\":5}\n") != NULL);
    CHECK(events && strlen(events) >= 18 && !strcmp(events + strlen(events) - 18, "{\"released\":true}\n"));
    free(events);
    /* And nothing asked of the shell: the client is in front all along, and the Play Store showed nothing. */
    play_asked("");
    CHECK(find_line("I/PlayStoreTest: onCreate", 0) < 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    /* The shell's stop ends it, with no activity to finish. */
    {
        int tries;
        megler_stop();
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && g_status == 0);
        if (g_exited) say("  the Play Store ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
        else say("  the Play Store did not end after the stop");
    }
    if (g_failed) {
        say_app_lines("/PlayStoreTest: ");
        say_app_lines("/MeglerPlayLicensing: ");
    }
    return g_failed;
}

/* The script (g_script, above), as main gives it. */
void mg_tests_java_set_script(int count, char **steps)
{
    g_script_count = count;
    g_script = steps;
}

/* ------------------------------------------------------------------- data */

/*
 * `data`: a database through the framework's android.database.sqlite, on the SQLite compiled into the core. The app
 * says how each step went. It is run twice by the script, the second time on the data folder the first left: the
 * script names the run it expects ("run:2") and the app says which run its own database makes it.
 */
/*
 * A battery nobody would take for the default: 37 of 100 and going down, off the charger, 3.712 V, 30.1 degrees; and measured: 250 mA go out of it, 1105 mAh are
 * in it of the 2900 it holds today, it held 3000 new (the step "battery-measured").
 */
static const mg_battery k_battery_run2 = { 37, 100, 3, 0, 2, 3712, 301, true, "Li-poly", true, -250000, 1105000, 2900000, 3000000, 4199 };

/*
 * The copies the first run inflated into the data folder's dex (its APK's deflated DEX, dvm/mg_dvm_apk.c) damaged in the
 * middle, their size and header kept, as a power cut leaves such a file whose pages were still in Windows' cache: the
 * Play Store's classes6.dex on an Xbox Series S (0.1.0.953), Google Play services' copy on a Lumia 650 (625). How many.
 */
typedef struct dex_copies {
    char *dir;
    int damaged;
} dex_copies;

static MG_HOSTCB void damage_dex_copy(const char *name, bool is_dir, void *user)
{
    dex_copies *d = (dex_copies *)user;
    char *path;
    size_t n = 0;
    u8 *b;
    if (is_dir || !strstr(name, "-classes") || strstr(name, ".part")) return;
    path = mg_sprintf("%s/%s", d->dir, name);
    b = mg_file_read_all(path, &n);
    if (b && n > 0x1000) {
        b[n / 2] ^= 0x5A;
        b[n / 2 + 1] ^= 0xA5;
        if (mg_file_write_all(path, b, n)) d->damaged++;
    }
    free(b);
    free(path);
}

static int damage_dex_copies(void)
{
    dex_copies d;
    int err = 0;
    d.dir = mg_sprintf("%s/dex", megler_data_dir());
    d.damaged = 0;
    mg_path_list(d.dir, damage_dex_copy, &d, &err);
    free(d.dir);
    return d.damaged;
}

/*
 * The battery changing under the app, as the shell reports it (megler_set_battery). The app has a receiver registered for the
 * battery's broadcasts, which has heard the battery once already, when it was registered. It must hear each change once, on the
 * main thread: not the same battery reported again, not a voltage, a temperature or a current that changed alone; and that the
 * charger was connected or taken away when it was, before the battery's own news, which is Android's order. What is in it, which
 * the phone counts by the second, is news of its own ten seconds after the last. `on_battery`: the app was started on its battery
 * (the second run), so that the first change here is also a charger connected.
 */
static void battery_changes(bool on_battery)
{
    static const megler_battery charging = { 80, 2, 2, 0, INT_MIN, true }, discharging = { 79, 3, 0, 3900, 312, true }, warmer = { 79, 3, 0, 3890, 320, true },
                              lower = { 78, 3, 0, 3890, 320, true }, counted = { 78, 3, 0, 3890, 320, true, true, -1000, 7600, 0, 0 },
                              low = { 14, 3, 0, 3500, 320, true, true, -1200, 1368, 0, 0 }, okay = { 21, 3, 0, 3580, 320, true, true, -900, 2052, 0, 0 };
    int heard, power;
    u64 lower_at;
    CHECK(wait_line("I/DataTest: battery-heard 1 ", 0, 30) >= 0);
    /* The job of the step "job-conditions", which needs a charger: it runs where the app was started on one, and waits where it was not. */
    if (on_battery) CHECK(find_line("I/Megler: job 48 (.Main$Work) waits for a charger", 0) >= 0 && find_line("I/DataTest: job 48 run=", 0) < 0);
    else CHECK(wait_line("I/DataTest: job 48 run=1 ", 0, 30) >= 0);
    /* On a USB charger at 80: the voltage is not said and is made of the level, the temperature is not said and is 25.0. */
    megler_set_battery(&charging);
    heard = wait_line("I/DataTest: battery-heard 2 level=80/100 status=2 plugged=2 health=2 voltage=4040 temperature=250 present=true technology=Li-ion", 0, 30);
    power = find_line("I/DataTest: power-heard android.intent.action.ACTION_POWER_CONNECTED", 0);
    CHECK(heard >= 0 && (on_battery ? power >= 0 && power < heard : power < 0));
    CHECK(wait_line("I/DataTest: job 48 run=1 ", 0, 30) >= 0 && find_line("I/DataTest: job 48 stopped", 0) < 0);
    /* The same again is no news; off the charger and one lower is, and so is the charger's going. */
    megler_set_battery(&charging);
    megler_set_battery(&discharging);
    heard = wait_line("I/DataTest: battery-heard 3 level=79/100 status=3 plugged=0 health=2 voltage=3900 temperature=312 present=true technology=Li-ion", 0, 30);
    power = find_line("I/DataTest: power-heard android.intent.action.ACTION_POWER_DISCONNECTED", 0);
    CHECK(heard >= 0 && power >= 0 && power < heard);
    CHECK(wait_line("I/DataTest: job 48 stopped reason=6", 0, 30) >= 0);
    /* Warmer and a little less voltage at the same level is not broadcast; the next change carries both. */
    megler_set_battery(&warmer);
    megler_set_battery(&lower);
    CHECK(wait_line("I/DataTest: battery-heard 4 level=78/100 status=3 plugged=0 health=2 voltage=3890 temperature=320 present=true technology=Li-ion", 0, 30) >= 0);
    lower_at = mg_time_monotonic_ns();
    /* What is in it, 7600 mWh, that is 2000 mAh, alone: ten seconds after the last. (The other lines have no such number: Windows did not say it then.) */
    megler_set_battery(&counted);
    CHECK(wait_line("I/DataTest: battery-heard 5 level=78/100 status=3 plugged=0 health=2 voltage=3890 temperature=320 present=true technology=Li-ion charge=2000000", 0, 40) >= 0);
    CHECK(mg_time_monotonic_ns() - lower_at > 8000000000ull);
    /* Low, and all right again: said of it once each, before the battery's own news. */
    megler_set_battery(&low);
    heard = wait_line("I/DataTest: battery-heard 6 level=14/100 status=3 plugged=0 health=2 voltage=3500 temperature=320 present=true technology=Li-ion charge=360000", 0, 30);
    power = find_line("I/DataTest: power-heard android.intent.action.BATTERY_LOW", 0);
    CHECK(heard >= 0 && power >= 0 && power < heard);
    megler_set_battery(&okay);
    heard = wait_line("I/DataTest: battery-heard 7 level=21/100 status=3 plugged=0 health=2 voltage=3580 temperature=320 present=true technology=Li-ion charge=540000", 0, 30);
    power = find_line("I/DataTest: power-heard android.intent.action.BATTERY_OKAY", 0);
    CHECK(heard >= 0 && power >= 0 && power < heard);
    /* That it charges is said where it began to, and that it no longer does. */
    CHECK((find_line("I/DataTest: power-heard android.os.action.CHARGING", 0) >= 0) == on_battery && find_line("I/DataTest: power-heard android.os.action.DISCHARGING", 0) >= 0);
    /* Seven in all, the first being the one every receiver gets when it registers, and nothing came anywhere but on the main thread. */
    CHECK(count_lines("I/DataTest: battery-heard ") == 7 && count_lines("I/DataTest: power-heard ") == (on_battery ? 6 : 4) && count_lines("OFF THE MAIN THREAD") == 0);
}

/*
 * The app's notifications (Notices.java): what the phone was given of them -- the words, the pictures, the buttons, how --, what it
 * was not (what only says that something runs, a group's summary beside the group's messages, one of no channel, one of a blocked
 * one), what was taken away, and that the app heard what the user did. The first run leaves one, which is pressed in the second, as
 * the shell says it of a notification whose app had ended: its page is opened with all it was given.
 */
static void notifications_shown(int run)
{
    static char left[20];
    static const char *const shown[] = {
        "phone: shows Anna how=0 text=Hi sub=reply 2 Hello there icon=8x8/ffff0000 picture=0x0 until=0 buttons: 0/1/Read/ 1/0/Open/ 2/2/Reply/Your words.",
        "phone: shows Pressed how=0 text=goes sub=press icon=0x0/00000000 picture=0x0 until=0 buttons:.",
        "phone: shows Button how=0 text=stays sub=button 0 icon=0x0/00000000 picture=0x0 until=0 buttons: 0/1/Do/.",
        "phone: shows News how=1 text=low ", "phone: shows Usual how=33 text=in front ", "phone: shows Mute how=2 text=no sound ",
        "phone: shows First how=0 text=of two ", "phone: shows Second how=0 text=of two ", "phone: shows Alone how=0 text=a summary of nothing ",
        "phone: shows Trip: Boris how=16 text=Anna: Hi|Boris: Where to? ", "phone: shows Short how=0 text=lived sub= icon=0x0/00000000 picture=0x0 until=1 ",
        "phone: shows Once how=0 text=one ", "phone: shows Once how=1 text=two ",
        "phone: takes away Short.", "phone: takes away First.", "phone: takes away Second.", "phone: takes away Mute.", "phone: takes away Alone."
    };
    static const char *const not_shown[] = { "phone: shows Running", "phone: shows Load", "phone: shows Nowhere", "phone: shows Off", "phone: shows Guest", "phone: shows Two messages", "phone: takes away Pressed", "phone: takes away nothing" };
    size_t i;
    CHECK(wait_line("I/DataTest: notices ok", 0, 90) >= 0);
    for (i = 0; i < MG_COUNT(shown) + MG_COUNT(not_shown); i++) {
        const bool wanted = i < MG_COUNT(shown);
        const char *line = wanted ? shown[i] : not_shown[i - MG_COUNT(shown)];
        g_checks++;
        if ((find_line(line, 0) >= 0) == wanted) continue;
        g_failed++;
        say("  FAIL: the phone was %sgiven \"%s\"", wanted ? "not " : "", line);
    }
    /* (What says the same again and makes no sound is not shown again.) */
    CHECK(count_lines("phone: shows Once how=1 text=two ") == count_lines("phone: shows Once how=0 text=one "));
    if (run == 1) {
        CHECK(wait_line("phone: shows Left how=0 text=for the next run ", 0, 30) >= 0);
        left[0] = 0;
        for (i = 0; i < (size_t)g_nnotices; i++)
            if (!strcmp(g_notices[i].title, "Left")) mg_strlcpy(left, g_notices[i].key, sizeof(left));
        CHECK(strlen(left) == 16);
    } else if (left[0]) {
        char request[64];
        CHECK(find_line("phone: shows Left", 0) < 0);
        snprintf(request, sizeof(request), "%s%s", MEGLER_NOTIFICATION_PREFIX, left);
        megler_start_activity(request);
        CHECK(wait_line("I/DataTest: page-of-notice word=kept words=[a, b] at=Point(3, 4) data=talk:7", 0, 30) >= 0);
    }
}

/*
 * The phone's text messages and calls, given as the shell gives them (megler_sms_received, megler_call_logged; megler.Phone):
 * a message from a number is SMS_RECEIVED, its sender, time and text read back from its PDU, and in content://sms/inbox; a
 * longer one from a sender with a name, in Russian and holding the app-specific SMS token, comes in two parts and sends the
 * token's PendingIntent; a missed call rings with its number, to the receiver and to TelephonyManager's listener, is idle
 * again and is in content://call_log/calls. The numbers are made up.
 */
static void phone_events(void)
{
    const char *ready;
    char token[16] = "", *text;
    int line = wait_line("I/DataTest: phone-ready token=", 0, 30);
    CHECK(line >= 0);
    if (line < 0) return;
    ready = strstr(line_at(line), "token=");
    if (ready) mg_strlcpy(token, ready + 6, sizeof(token));
    CHECK(strlen(token) == 11);
    megler_sms_received("+15555550123", "Megler test code 123456", 1767225600000ll);
    CHECK(wait_line("I/DataTest: sms-heard parts=1 from=+15555550123 time=1767225600000 body=Megler test code 123456", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: sms-inbox rows=1 body=Megler test code 123456 type=1", 0, 30) >= 0);
    text = mg_sprintf("\xd0\x9a\xd0\xbe\xd0\xb4 \xd0\xb4\xd0\xbb\xd1\x8f \xd0\xb2\xd1\x85\xd0\xbe\xd0\xb4\xd0\xb0: 654321. "
                      "A message longer than one part of seventy characters, as the code comes. %s", token);
    megler_sms_received("Megler", text, 1767225660000ll);
    CHECK(wait_line("I/DataTest: sms-heard parts=2 from=Megler time=1767225660000 body=", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: sms-token-heard parts=2 from=Megler", 0, 30) >= 0);
    free(text);
    megler_call_logged("+15555550199", 1767225720000ll, 3, 0);
    CHECK(wait_line("I/DataTest: call-state RINGING number=+15555550199", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: call-listener 1 +15555550199", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: call-state IDLE number=+15555550199", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: call-log rows=1 number=+15555550199 type=3", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: call-listener 0 +15555550199", 0, 30) >= 0);
}

/*
 * The phone's network changing under the app, as the shell says it (megler_set_network; megler.Connectivity). The app has, from its
 * step network-state on, the default network's callback, a callback of unmetered networks and receivers of CONNECTIVITY_ACTION and
 * the Wi-Fi's NETWORK_STATE_CHANGED_ACTION, each told of the network it started on (the Internet over Wi-Fi, netId `n`). Then:
 *   - no network: the default's callback hears it lost and reads no active network, no NetworkInfo, metered, no networks, no
 *     capabilities of the one lost, Wi-Fi not connected and WifiManager's connection DISCONNECTED; the unmetered callback hears it
 *     lost; CONNECTIVITY_ACTION says no connectivity, the Wi-Fi's broadcast not connected. The default's callback then requests a
 *     network twice: the request with a timeout of 1.5 s is unavailable when it passes, the other waits;
 *   - the cellular network, metered (n + 1): the default's callback and the waiting request hear it available, validated, metered,
 *     and TelephonyManager says its data is connected; the unmetered callback hears nothing; CONNECTIVITY_ACTION says it;
 *   - a Wi-Fi network behind a captive portal, not metered (n + 2): available to the three, not validated; CONNECTIVITY_ACTION says the
 *     cellular network went, failing over, and the Wi-Fi network came;
 *   - the same Wi-Fi network once it reaches the Internet: its capabilities changed, validated, to the two callbacks; no broadcast;
 *   - NULL, the network before any call: which is that one, and nothing is told.
 * Each callback on the connectivity thread and each broadcast on the main thread, no line twice. And the jobs the app schedules
 * when the network goes, as Android's job scheduler holds them back: none runs with no network but the one whose deadline
 * comes (64, at it); the one that needs any network (61) runs on the cellular network; those that need an unmetered one (62,
 * and 63 asked as a NetworkRequest) wait through it and the captive portal, and run once the Wi-Fi network is validated.
 */
static void network_changes(void)
{
    static const megler_network none = { MEGLER_NETWORK_NONE, MEGLER_NETWORK_WIFI, false, false },
                                cellular = { MEGLER_NETWORK_INTERNET, MEGLER_NETWORK_CELLULAR, true, false },
                                abroad = { MEGLER_NETWORK_INTERNET, MEGLER_NETWORK_CELLULAR, true, true },
                                portal = { MEGLER_NETWORK_CONSTRAINED, MEGLER_NETWORK_WIFI, false, false },
                                wifi = { MEGLER_NETWORK_INTERNET, MEGLER_NETWORK_WIFI, false, false };
    char text[400];
    mg_network now;
    int n;
    CHECK(wait_line("I/DataTest: net-ready", 0, 30) >= 0);
    mg_network_read(&now);
    n = now.net_id;
    snprintf(text, sizeof(text), "I/DataTest: net-default available %d wifi internet=true validated=true portal=false unmetered=true roaming=false active=true info=WIFI/true "
             "metered=false supplicant=COMPLETED data=0", n);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-unmetered available %d", n);
    CHECK(wait_line(text, 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-broadcast 1 WIFI/true type=1 noConnectivity=false failover=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-wifi-broadcast WIFI/true", 0, 30) >= 0);

    megler_set_network(&none);
    snprintf(text, sizeof(text), "I/DataTest: net-default lost %d active=null info=null metered=true all=0 caps=null wifi=false supplicant=DISCONNECTED/-1 current=null", n);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-unmetered lost %d", n);
    CHECK(wait_line(text, 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-broadcast 2 WIFI/false type=1 noConnectivity=true failover=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-wifi-broadcast WIFI/false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-timed-request unavailable", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-jobs scheduled type63=2 request63=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-job 64 network=none deadline=true", 0, 30) >= 0);
    CHECK(find_line("I/DataTest: net-job 61 ", 0) < 0 && find_line("I/DataTest: net-job 62 ", 0) < 0 && find_line("I/DataTest: net-job 63 ", 0) < 0);

    mg_wifi_standin_leave(true);
    megler_set_network(&cellular);
    snprintf(text, sizeof(text), "I/DataTest: net-default available %d cellular internet=true validated=true portal=false unmetered=false roaming=false active=true "
             "info=MOBILE/true metered=true supplicant=DISCONNECTED data=2", n + 1);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-waiting-request available %d cellular internet=true validated=true portal=false unmetered=false roaming=false", n + 1);
    CHECK(wait_line(text, 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-broadcast 3 MOBILE/true type=0 noConnectivity=false failover=false", 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-job 61 network=%d cellular internet=true validated=true portal=false unmetered=false roaming=false deadline=false", n + 1);
    CHECK(wait_line(text, 0, 30) >= 0);

    /* On a Wi-Fi network while the Internet goes over another -- the cellular network's here, a VPN's as a rule --: WifiManager has that Wi-Fi all the same. */
    mg_wifi_standin_leave(false);
    megler_set_network(&abroad);
    snprintf(text, sizeof(text), "I/DataTest: net-default caps %d cellular internet=true validated=true portal=false unmetered=false roaming=true supplicant=COMPLETED", n + 1);
    CHECK(wait_line(text, 0, 30) >= 0);

    megler_set_network(&portal);
    snprintf(text, sizeof(text), "I/DataTest: net-default available %d wifi internet=true validated=false portal=true unmetered=true roaming=false active=true "
             "info=WIFI/true metered=false supplicant=COMPLETED data=0", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-unmetered available %d", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-waiting-request available %d wifi internet=true validated=false portal=true", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-broadcast 4 MOBILE/false type=0 noConnectivity=false failover=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-broadcast 5 WIFI/true type=1 noConnectivity=false failover=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: net-wifi-broadcast WIFI/true", find_line("I/DataTest: net-wifi-broadcast WIFI/false", 0), 30) >= 0);

    /* (The jobs that want an unmetered network had the portal's, which is not validated: they wait still.) */
    CHECK(find_line("I/DataTest: net-job 62 ", 0) < 0 && find_line("I/DataTest: net-job 63 ", 0) < 0);
    megler_set_network(&wifi);
    snprintf(text, sizeof(text), "I/DataTest: net-default caps %d wifi internet=true validated=true portal=false unmetered=true roaming=false", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-job 62 network=%d wifi internet=true validated=true portal=false unmetered=true roaming=false deadline=false", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-job 63 network=%d wifi internet=true validated=true portal=false unmetered=true roaming=false deadline=false", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    snprintf(text, sizeof(text), "I/DataTest: net-unmetered caps %d wifi internet=true validated=true portal=false unmetered=true roaming=false", n + 2);
    CHECK(wait_line(text, 0, 30) >= 0);
    megler_set_network(NULL);
    mg_network_read(&now);
    CHECK(now.net_id == n + 2 && now.access == MEGLER_NETWORK_INTERNET && now.transport == MEGLER_NETWORK_WIFI);

    /* A moment for anything told twice to come, then each count: nothing more than the above, nothing on another thread. */
    mg_sleep_ns(1000000000ull);
    CHECK(count_lines("I/DataTest: net-default available ") == 3 && count_lines("I/DataTest: net-default lost ") == 1 && count_lines("I/DataTest: net-default caps ") == 5);
    CHECK(count_lines("I/DataTest: net-unmetered available ") == 2 && count_lines("I/DataTest: net-unmetered lost ") == 1 && count_lines("I/DataTest: net-unmetered caps ") == 3);
    CHECK(count_lines("I/DataTest: net-broadcast ") == 5 && count_lines("I/DataTest: net-wifi-broadcast ") == 3);
    CHECK(count_lines("I/DataTest: net-timed-request ") == 1 && count_lines("I/DataTest: net-waiting-request ") == 2 && count_lines("net-cellular-request") == 0);
    CHECK(count_lines("OFF THE CONNECTIVITY THREAD") == 0 && count_lines("OFF THE MAIN THREAD") == 0);
    CHECK(count_lines("I/DataTest: net-job ") == 4);
}

/*
 * Where the sound goes changing under the app, as the shell says it (megler_set_audio_output; megler.AudioOutput). The app has,
 * from audio-out-ready on, a receiver of ACTION_AUDIO_BECOMING_NOISY and ACTION_HEADSET_PLUG and an AudioDeviceCallback, which
 * have heard what there is when they were registered: the jack empty (the sticky HEADSET_PLUG), the earpiece, the loudspeaker
 * and the microphone. Then:
 *   - a wired headset in the jack: HEADSET_PLUG says so, with its name and its microphone; the callback has the headset's
 *     output and input added, and AudioManager says a wired headset is on and media's sound goes to it; no BECOMING_NOISY;
 *   - the same again: no news;
 *   - Bluetooth headphones in its place (the headset out): BECOMING_NOISY first, as Android sends it before anything else,
 *     then HEADSET_PLUG with the jack empty, the headset's two removed and the headphones added, the sound routed to them;
 *   - the loudspeaker again: BECOMING_NOISY, the headphones removed, no HEADSET_PLUG (the jack was empty already).
 * MediaRouter2's system controller has each as its selected route meanwhile.
 * Each broadcast and callback on the main thread, none twice.
 */
static void audio_output_changes(void)
{
    int noisy, plug, added;
    CHECK(wait_line("I/DataTest: audio-out-ready wired=false sticky=0 outputs=1,2", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: audio-plug state=0 name= microphone=0", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: audio-added 1,2,15in wired=false a2dp=false routed=2 route=Phone/2 1true15true0", 0, 30) >= 0);

    megler_set_audio_output(MEGLER_AUDIO_OUT_WIRED_HEADSET, "Headset Jack");
    CHECK(wait_line("I/DataTest: audio-plug state=1 name=Headset Jack microphone=1", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: audio-added 3/Headset Jack,3in/Headset Jack wired=true a2dp=false routed=3/Headset Jack route=Headset Jack/3 1true15true0", 0, 30) >= 0);
    CHECK(find_line("I/DataTest: audio-noisy ", 0) < 0);
    megler_set_audio_output(MEGLER_AUDIO_OUT_WIRED_HEADSET, "Headset Jack");

    megler_set_audio_output(MEGLER_AUDIO_OUT_BLUETOOTH_A2DP, "Buds");
    added = wait_line("I/DataTest: audio-added 8/Buds wired=false a2dp=true routed=8/Buds route=Buds/8 1true15true0", 0, 30);
    noisy = find_line("I/DataTest: audio-noisy wired=false a2dp=true", 0);
    plug = find_line("I/DataTest: audio-plug state=0 name= microphone=0", find_line("I/DataTest: audio-plug state=1 ", 0));
    CHECK(added >= 0 && noisy >= 0 && plug > noisy && find_line("I/DataTest: audio-removed 3/Headset Jack,3in/Headset Jack", 0) >= 0);

    megler_set_audio_output(MEGLER_AUDIO_OUT_SPEAKER, NULL);
    CHECK(wait_line("I/DataTest: audio-removed 8/Buds", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: audio-noisy wired=false a2dp=false", 0, 30) >= 0);

    /* A moment for anything told twice to come, then each count. */
    mg_sleep_ns(1000000000ull);
    CHECK(count_lines("I/DataTest: audio-noisy ") == 2 && count_lines("I/DataTest: audio-plug ") == 3 && count_lines("I/DataTest: audio-added ") == 3 &&
          count_lines("I/DataTest: audio-removed ") == 2 && count_lines("OFF THE MAIN THREAD") == 0);
}

/*
 * Windows' volume, which is Android's media volume, moved under the app as the shell moves it (megler_set_media_volume;
 * android.media.AudioManager). The app has, from volume-ready on, a receiver of VOLUME_CHANGED_ACTION and
 * STREAM_MUTE_CHANGED_ACTION and a local media session's controller, and its media volume is its own, 15 (the stream-volumes
 * step's). Then:
 *   - Windows' volume at 0.4, which an app may set: the app hears 6 for each of the three media streams (music, speech,
 *     accessibility), told the stream whose volume they are (alias 3), its controller hears 6/15; it sets 9 itself, which
 *     goes to Windows (0.600, the mute as it is) and is heard as 9;
 *   - Windows' word of that (0.6): no news;
 *   - Windows muted: the app hears its media streams muted and reads 0; it steps the volume up, which goes to Windows (10 of
 *     15, unmuted) and is heard as 10, unmuted;
 *   - Windows' volume at 0.8, which an app may not set (a phone's): 12 heard; the app sets 5, which stays the app's own --
 *     Windows is not asked -- and its mixer plays the media streams that much quieter than Windows has them (5 under 12 on
 *     its 48 dB curve), not quieter twice;
 *   - Windows' volume at 0.94: Windows' move ends the app's own lowering, 14 heard and the mixer's gain 1 again;
 *   - not followed any more: the app's own, its highest, 15.
 * Each broadcast and callback on the main thread. And the media volume an older Megler kept for every app, which the run
 * began with in the store (phone_apps_fixture), was taken out as the app first read it, and said.
 */
static void media_volume_changes(void)
{
    int at = -1;
    float gain;
    mg_media_volume now;
    CHECK(wait_line("I/DataTest: volume-ready now=15 fixed=false", 0, 30) >= 0);
    at = find_line("I/DataTest: volume-ready ", 0);

    megler_set_media_volume(0.4f, false, true);
    expect_line("I/DataTest: volume-changed stream=3 value=6 prev=15 alias=3 now=6", &at, 30);
    CHECK(wait_line("I/DataTest: volume-changed stream=9 value=6 prev=15 alias=3", 0, 30) >= 0 &&
          wait_line("I/DataTest: volume-changed stream=10 value=6 prev=15 alias=3", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: volume-info 6/15", 0, 30) >= 0);
    expect_line("I/DataTest: volume-set 9 now=9", &at, 30);
    CHECK(wait_volume_asked("0.600 -1;", 30));
    expect_line("I/DataTest: volume-changed stream=3 value=9 prev=6 alias=3 now=9", &at, 30);
    CHECK(wait_line("I/DataTest: volume-info 9/15", 0, 30) >= 0);

    megler_set_media_volume(0.6f, false, true);
    megler_set_media_volume(0.6f, true, true);
    expect_line("I/DataTest: volume-muted stream=3 muted=true now=0", &at, 30);
    expect_line("I/DataTest: volume-raised now=10 muted=false", &at, 30);
    CHECK(wait_volume_asked("0.600 -1;0.667 0;", 30));
    /* What the app set is the volume from then on, Windows' word of it still to come: a mute not told of yet would be news again. */
    mg_media_volume_read(&now);
    CHECK(now.level > 0.66f && now.level < 0.67f && !now.muted);
    CHECK(wait_line("I/DataTest: volume-muted stream=3 muted=false now=10", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: volume-changed stream=3 value=10 prev=9 alias=3 now=10", 0, 30) >= 0);

    megler_set_media_volume(0.8f, false, false);
    expect_line("I/DataTest: volume-changed stream=3 value=12 prev=10 alias=3", &at, 30);
    expect_line("I/DataTest: volume-set 5 now=5", &at, 30);
    expect_line("I/DataTest: volume-changed stream=3 value=5 prev=12 alias=3 now=5", &at, 30);
    gain = mg_audio_stream_gain_of(3);
    say("  the music stream's gain in the app's mixer, 5 under Windows' 12: %.4f", (double)gain);
    CHECK(gain > 0.07f && gain < 0.08f && mg_audio_stream_gain_of(9) == gain);

    megler_set_media_volume(0.94f, false, false);
    expect_line("I/DataTest: volume-changed stream=3 value=14 prev=5 alias=3 now=14", &at, 30);
    CHECK(mg_audio_stream_gain_of(3) == 1.0f);

    megler_set_media_volume(-1.0f, false, false);
    expect_line("I/DataTest: volume-changed stream=3 value=15 prev=14 alias=3 now=15", &at, 30);

    /* A moment for anything told twice to come, then each count. */
    mg_sleep_ns(1000000000ull);
    CHECK(count_lines("I/DataTest: volume-changed stream=3 ") == 7 && count_lines("I/DataTest: volume-muted stream=3 ") == 2 &&
          count_lines("I/DataTest: volume-set ") == 2 && count_lines("I/DataTest: volume-raised ") == 1);
    CHECK(wait_volume_asked("0.600 -1;0.667 0;", 0));
    CHECK(count_lines("OFF THE MAIN THREAD") == 0);
    CHECK(find_line("stream 3 (volume_music) was kept at 5 of 15 for every app by an older Megler", 0) >= 0);
}

/*
 * The phone's bars, as the shell has them. Said to cover 60 pixels at the top and 90 at the bottom (megler_set_insets), they
 * keep the app's content off them: its decor moves it down by 60 and shortens it by 150. Then the app hides and shows them
 * -- the status bar by its window's WindowInsetsController, both by its decor's system UI flags -- and the shell is asked
 * each time (megler_system_bars_host): nothing hidden at the first frame, then the status bar, nothing, both, nothing.
 */
static void bars_and_insets(void)
{
    char heard[sizeof(g_bars_heard)];
    int tries;
    megler_set_insets(0, 60, 0, 90);
    CHECK(wait_line("I/DataTest: bars-insets moved=60 shrunk=150", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: bars-step 4", 0, 30) >= 0);
    for (tries = 0; tries < 100; tries++) {
        mg_lock_acquire(&g_bars_lock);
        mg_strlcpy(heard, g_bars_heard, sizeof(heard));
        mg_lock_release(&g_bars_lock);
        if (!strcmp(heard, ",0,1,0,3,0")) break;
        mg_sleep_ns(20000000ull);
    }
    say("  the bars the app asked away: %s", heard);
    CHECK(!strcmp(heard, ",0,1,0,3,0"));
    CHECK(find_line("I/DataTest: bars hide FAILED", 0) < 0 && find_line("I/DataTest: bars show FAILED", 0) < 0);
    megler_set_insets(0, 0, 0, 0);
}

/* Whether `s` ends with `tail`. */
static bool ends_with(const char *s, const char *tail)
{
    size_t n = strlen(s), m = strlen(tail);
    return n >= m && !strcmp(s + n - m, tail);
}

/*
 * The app's media session, as the phone's media controls have it: its state (playing; play and pause allowed) and what it
 * plays (title, artist, album, and its picture made at most 256 on a side) come to the shell (megler_media_session_host);
 * then the controls' next key, which that state does not allow, does nothing, and their pause key reaches the session's
 * onPause on the main thread (megler_key, android.media.session.MediaSession).
 */
static void media_session_keys(void)
{
    static const char want[] = "state=3 actions=6;meta=Song/Band/Record 256x128 ff336699;";
    char heard[sizeof(g_media_heard)];
    int tries;
    CHECK(wait_line("I/DataTest: media-session waiting", 0, 30) >= 0);
    for (tries = 0; tries < 100; tries++) {
        mg_lock_acquire(&g_media_lock);
        mg_strlcpy(heard, g_media_heard, sizeof(heard));
        mg_lock_release(&g_media_lock);
        if (ends_with(heard, want)) break;
        mg_sleep_ns(20000000ull);
    }
    say("  the media session told: %s", heard);
    /* (What it told last: the data app's step media-key-controller made a session of its own before, and released it.) */
    CHECK(ends_with(heard, want));
    megler_key(87, true);
    megler_key(87, false);
    megler_key(127, true);
    megler_key(127, false);
    CHECK(wait_line("I/DataTest: media-session paused", 0, 30) >= 0);
    CHECK(find_line("I/DataTest: media-session next", 0) < 0 && count_lines("media-session paused OFF THE MAIN THREAD") == 0);
}

/*
 * What the data app asked of the phone's own apps (its step asks-phone, megler.WindowsApps): each address whole, in this order, as the shell is to open it -- a
 * letter with whom it is to, what about and its text out of the intent's extras, what its link says itself before those; a call; a message with its text; a
 * contact, by its extras and by its rows; a search, in the browser; a page of the settings; the clock; the mail app and the calculator by their categories -- and
 * the two events for the calendar. The core's log has none of it but the schemes.
 */
static void asks_phone(void)
{
    static const char *const opened[] = {
        "mailto:help@megler.example,b%20c@megler.example?cc=one@megler.example&subject=%C3%9Cber%20%26%20under&body=line%0D%0A%D1%82%D0%B5%D0%BA%D1%81%D1%82%3F",
        "mailto:a@megler.example?subject=Own&body=x%20y",
        "mailto:a@megler.example?bcc=b@megler.example",
        "tel:+123456",
        "tel:+12(34)5%23",
        "tel:",
        "sms:+123,+456?body=hi%20%26%20by",
        "sms:+789?body=old",
        "ms-people:savetocontact?PhoneNumber=%2B123&ContactName=Ann%20B",
        "ms-people:savetocontact?PhoneNumber=%2B77&Email=c%40megler.example&ContactName=C",
        "https://www.google.com/search?q=a%20b",
        "https://megler.example/x",
        "ms-settings:network-wifi",
        "ms-settings:network-status",
        "ms-clock:",
        "mailto:",
        "calculator:" };
    char text[400];
    int at = find_line("I/DataTest: intents-and-filters", 0), i, from = 0;
    /* (The step's own part of the log: what other steps open is not looked at.) */
    from = find_line("startActivity android.intent.action.SENDTO -> Windows, mailto:", 0);
    if (from < 0 || at < 0) {
        CHECK(from >= 0 && at >= 0);
        return;
    }
    for (i = 0; i < (int)MG_COUNT(opened); i++) {
        snprintf(text, sizeof(text), "test: opened %s", opened[i]);
        from = find_line("test: opened ", i ? from + 1 : from);
        if (from < 0 || !strstr(line_at(from), text) || strlen(strstr(line_at(from), text)) != strlen(text)) say("  opened %d: %s", i, from < 0 ? "nothing" : line_at(from));
        CHECK(from >= 0 && strstr(line_at(from), text) && strlen(strstr(line_at(from), text)) == strlen(text));
        if (from < 0) return;
    }
    CHECK(from < at);
    CHECK(wait_line("test: an event: Tea, at Home, -, 1800000000000 to 1800003600000, FREQ=WEEKLY;COUNT=3", 0, 30) >= 0);
    CHECK(wait_line("test: an event: Trip, at -, -, 1799971200000 to 1800057600000, whole days, once", 0, 30) >= 0);
    CHECK(find_line("java: the phone has no app for nobodys:", 0) >= 0);
    CHECK(find_line("startActivity Intent { act=android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS }: a screen of the system's that is not here", 0) >= 0);
    CHECK(find_line("java: the app opens mailto:a", 0) < 0 && find_line("java: the app opens sms:+", 0) < 0);
}

/*
 * Where the data app's links went (its steps "link-...", megler.Resolver): its own sign-in page on a site its filter is not
 * verified for, to Windows' browser and not to itself, the log saying the link's scheme and host and not its code; a web link
 * to the browser the user chose; geo: to the app chosen "Always"; "Open with" shown with this app and the maps app, and
 * closed; and the maps app's place, its site asked off the main thread and silent on it, to Windows' browser.
 */
static void links_requests(void)
{
    static const char want[] = "launch=com.example.browser/com.example.browser.Main;launch=com.example.maps/com.example.maps.Main;";
    char heard[sizeof(g_links_heard)];
    int tries;
    CHECK(wait_line("I/Megler: links: https://github.example -> Windows' browser: the browser: ", 0, 30) >= 0);
    CHECK(find_line("is not approved for github.example (not verified, not allowed in its settings)", 0) >= 0);
    CHECK(wait_line("test: opened https://github.example/login/device?user_code=AB-CD", 0, 30) >= 0);
    CHECK(find_line("java: the app opens https://github.example", 0) >= 0 && find_line("java: the app opens https://github.example/", 0) < 0);
    CHECK(find_line("links: https://github.example/login", 0) < 0 && find_line("I/DataTest: linked ", 0) < 0);
    CHECK(wait_line("I/Megler: links: https://example.net -> com.example.browser/Main: the browser", 0, 30) >= 0);
    CHECK(wait_line("I/Megler: links: geo: -> com.example.maps/Main: the user's \"Always\" for android.intent.action.VIEW|geo|", 0, 30) >= 0);
    CHECK(wait_line("I/Megler: links: geo: -> Open with: this app's megler.test.data/Main$Linked, com.example.maps/Main, Windows' own apps (2 activities take it, and Windows)", 0, 30) >= 0);
    CHECK(wait_line("I/Megler: links: geo: -> Open with was closed, nothing opened", 0, 30) >= 0);
    CHECK(wait_line("I/Megler: links: https://maps.example.org -> Windows' browser: the browser: Example Maps is not approved for maps.example.org", 0, 60) >= 0);
    for (tries = 0; tries < 150; tries++) {
        mg_lock_acquire(&g_system_lock);
        mg_strlcpy(heard, g_links_heard, sizeof(heard));
        mg_lock_release(&g_system_lock);
        if (!strcmp(heard, want)) break;
        mg_sleep_ns(20000000ull);
    }
    say("  the links started: %s", heard);
    CHECK(!strcmp(heard, want));
}

/*
 * What the data app asked of the phone (megler_system_host), in order: to start the other app the apps folder has, by its
 * launch intent; to install the APK it opened with ACTION_VIEW; to install its PackageInstaller sessions' files, by their
 * apps' names -- their folders, in the first run, whose shell takes them; the one's APK and a bundle of the other's two in the
 * second, whose shell takes none -- and the copy of an APK it opened by a provider's URI. The sessions' status comes back to the
 * app once Megler has told it: STATUS_FAILURE_ABORTED (3) for the one the user said no to, STATUS_SUCCESS (0) for the one the
 * phone's apps then have.
 */
static void system_requests(void)
{
    /* (Then, of its activities, Settings by its class, and Second, an alias, as what it stands for.) */
#define SYSTEM_WANT "launch=com.example.other/com.example.other.Main;launch=com.example.other/com.example.other.Settings;" \
                    "launch=com.example.other/com.example.other.Main;install=Viewed.apk;"
    const char *want = g_script_count && !strcmp(g_script[0], "run:2")
                           ? SYSTEM_WANT "install=com.example.store.apk;install=com.example.split.apks(2);install=Handed.apk;"
                           : SYSTEM_WANT "folder=com.example.store.apk(base.apk);folder=com.example.split.apks(base.apk+split_config.xxhdpi.apk);folder=Handed.apk(Handed.apk);";
#undef SYSTEM_WANT
    char heard[sizeof(g_system_heard)];
    int tries;
    for (tries = 0; tries < 150; tries++) {
        mg_lock_acquire(&g_system_lock);
        mg_strlcpy(heard, g_system_heard, sizeof(heard));
        mg_lock_release(&g_system_lock);
        if (!strcmp(heard, want)) break;
        mg_sleep_ns(20000000ull);
    }
    say("  the app asked of the phone: %s", heard);
    CHECK(!strcmp(heard, want));
    CHECK(wait_line("I/DataTest: install-status 3 session=true package=com.example.store", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: install-status 0 session=false package=com.example.split", 0, 30) >= 0);
    /* A session's preapproval, Android 14's (Uptodown asks for one before each download): told at once, STATUS_SUCCESS with
       EXTRA_PRE_APPROVAL; the user is asked when the session is committed. */
    CHECK(wait_line("I/DataTest: preapproval-status 0 pre=true session=true package=com.example.preapproved", 0, 30) >= 0);
    /* As on Android, the app installed is told of before its session's status. Then the app uninstalls it through the
       package installer (system_uninstall takes it out of the phone's apps): it hears of its going, then STATUS_SUCCESS; and
       STATUS_FAILURE_ABORTED for the other app, which the user keeps. */
    CHECK(wait_line("I/DataTest: package-broadcast android.intent.action.PACKAGE_ADDED com.example.split replacing=false uid=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: package-broadcast android.intent.action.PACKAGE_REMOVED com.example.split replacing=false uid=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: package-broadcast android.intent.action.PACKAGE_FULLY_REMOVED com.example.split replacing=false uid=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: uninstall-status 0 package=com.example.split", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: uninstall-status 3 package=com.example.other", 0, 30) >= 0);
    /* The microphone was asked for at the rate and channels the app's AudioRecord has, and let go when it stopped. */
    say("  the microphone was asked: %s", g_mic_heard);
    CHECK(strstr(g_mic_heard, "start 16000 1;stop;") != NULL);
    /* The phone was asked to check the user twice, with each prompt's title and description, in the prompts' order. */
    say("  the phone's check was asked: %s", g_bio_heard);
    CHECK(strstr(g_bio_heard, "verify Sign in|to the test;verify Say no;") != NULL);
}

/*
 * The result of an activity one app starts in another for one (megler.AppResults), both sides in the data app (its
 * Main.Answer). Asked for Answer as another app asks, the app finishes it with its result, writes that in the services' folder
 * for com.example.other, which waits for it, and brings that app to the front (launch_app with no activity). Then the app asks
 * com.example.other for its activity Main for a result and puts Answer's result where that app would have written it; when
 * the shell shows the app again, onActivityResult has it: RESULT_OK and its intent whole (megler.Flat), the int[] among its
 * extras too.
 */
static void app_results(int *at)
{
    static const char want[] = "launch=com.example.other/-;launch=com.example.other/com.example.other.Main;";
    char heard[sizeof(g_system_heard)];
    size_t n;
    megler_start_activity("megler.test.data.Main$Answer");
    expect_line("I/DataTest: app-results asked written=true note=megler.test.data moved=true", at, 30);
    CHECK(find_line("phone apps: megler.test.data.Main$Answer finished with -1; back to com.example.other", 0) >= 0);
    mg_lock_acquire(&g_system_lock);
    mg_strlcpy(heard, g_system_heard, sizeof(heard));
    mg_lock_release(&g_system_lock);
    n = strlen(heard);
    CHECK(n >= sizeof(want) - 1 && !strcmp(heard + n - (sizeof(want) - 1), want));
    megler_set_paused(true);
    megler_set_paused(false);
    expect_line("I/DataTest: app-results answered request=77 result=-1 authAccount=someone@example.com n=7 skipped=true", at, 30);
    /*
     * Then Android's Settings screens that Megler has (megler.SystemScreens), which the app opens: its own info (Force stop,
     * Clear storage), which Back closes; then the accounts of a type it names, none, and the files received over Bluetooth, none,
     * which Back closes too.
     */
    expect_line("D/Megler: launch megler.SystemScreens$AppInfo", at, 30);
    settle();
    megler_key(4, true);
    megler_key(4, false);
    expect_line("D/Megler: finish megler.SystemScreens$AppInfo", at, 30);
    expect_line("D/Megler: launch megler.SystemScreens$Accounts", at, 30);
    expect_line("I/Megler: accounts screen: 0 account(s) of megler.test.none, 0 type(s) to add", at, 30);
    settle();
    megler_key(4, true);
    megler_key(4, false);
    expect_line("D/Megler: finish megler.SystemScreens$Accounts", at, 30);
    expect_line("D/Megler: launch megler.SystemScreens$BluetoothFiles", at, 30);
    settle();
    megler_key(4, true);
    megler_key(4, false);
    expect_line("D/Megler: finish megler.SystemScreens$BluetoothFiles", at, 30);
    /* (Another app's on Android, all three: the app's own callbacks of activities hear of its activity alone, left and come back to.) */
    expect_line("I/DataTest: pages the app's callbacks heard of: Main paused; Main stopped; Main started; Main resumed; Main paused; Main stopped; "
                "Main started; Main resumed; Main paused; Main stopped; Main started; Main resumed; ", at, 30);
}

/* A link as long as a sign-in's reaches the activity whose filter takes it. */
static void app_link(int *at)
{
    char link[1200], code[1001];
    memset(code, 'c', sizeof(code) - 1);
    code[sizeof(code) - 1] = 0;
    snprintf(link, sizeof(link), MEGLER_LINK_PREFIX "data-link://signed-in?code=%s", code);
    megler_start_activity(link);
    expect_line("I/DataTest: app-link action=android.intent.action.VIEW browsable=true host=signed-in code=1000", at, 30);
}

/*
 * How important the app is to the system, as it asks it of itself (megler.Importance; its Main.Sight): in front, then its window
 * hidden, there with a service started, in the foreground and stopped, and shown again.
 */
static void importance_out_of_sight(int *at)
{
    megler_start_activity("megler.test.data.Main$Sight");
    expect_line("I/DataTest: importance out of sight now", at, 30);
    megler_set_paused(true);
    expect_line("I/DataTest: importance in front now", at, 60);
    megler_set_paused(false);
    expect_line("I/DataTest: importance ok: 100 400 300 125 300 400 100;", at, 60);
    /* And that screen's own view invalidated whole: what did not change is not drawn again (Sight.asked). */
    expect_line("I/DataTest: window-asked ok", at, 30);
    /* (Said a second after the steps, whatever is said meanwhile.) */
    CHECK(wait_line("I/DataTest: fragment-loaders-came ok", 0, 30) >= 0);
    expect_line("D/Megler: finish megler.test.data.Main$Sight", at, 30);
}

/*
 * A phone nobody uses, as a job asks for one (setRequiresDeviceIdle; the app's Main.Quiet, where 300 ms out of sight are Android's 31 minutes): the job waits
 * while the app is in front, and one with a deadline runs at it all the same; it runs once the window has been hidden that long, is stopped as the user comes
 * back, whatever it says of itself then, and runs again the next time.
 */
static void jobs_of_a_resting_phone(int *at)
{
    megler_start_activity("megler.test.data.Main$Quiet");
    expect_line("I/DataTest: job 49 waits for 8", at, 30);
    expect_line("I/DataTest: job 50 run=1 importance=100 deadline=true", at, 30);
    CHECK(find_line("I/DataTest: job 49 run=", 0) < 0);
    megler_set_paused(true);
    expect_line("I/DataTest: job 49 run=1 importance=400 deadline=false", at, 30);
    megler_set_paused(false);
    expect_line("I/DataTest: job 49 stopped reason=8", at, 30);
    megler_set_paused(true);
    expect_line("I/DataTest: job 49 run=2 importance=400 deadline=false", at, 30);
    megler_set_paused(false);
    expect_line("D/Megler: finish megler.test.data.Main$Quiet", at, 30);
}

static int run_data(void)
{
    static const char *const steps[] = { "open", "kept", "insert", "query", "types", "update", "delete", "rollback", "commit", "deferred-transaction", "constraint",
                                         "statement", "text", "bad-sql", "memory", "upgrade", "wal-restored", "wal-read-only", "left",
                                         /* And the storage as an app sees it. */
                                         "environment", "own-folders", "cache-cleared", "volumes", "volume-infos", "space",
                                         /* And the phone's media through MediaStore (megler.MediaProvider): saved to the gallery,
                                            seen as the storage permission lets it -- the first run only what it saved itself --,
                                            queried with the app's SQL, read, thumbnailed, watched, scanned and deleted. */
                                         "media-save", "media-gated", "media-query", "media-bundle", "media-read", "media-thumbnails",
                                         "media-observer", "media-scanner", "media-delete", "media-songs",
                                         "permissions", "implied-permissions", "download",
                                         /* And a folder moved out of a folder of the phone's own, as Files by Google moves one out of DCIM: the
                                            rename refused, each file copied and checked by its AssetFileDescriptor's length. */
                                         "link-move", "list-root",
                                         /* And the battery, the time zone, TLS (conscrypt's: a TLS server and client of the app's own on loopback,
                                            and an https URL through Android's HTTP client; or, where its library is not in the Android root, the
                                            stand-in that fails politely), the app's network security configuration (an authority of its own
                                            trusted for the names it gives it, the rest refused, pins), Android's key store's key pairs and their
                                            X.509 certificates (and an attestation challenge refused; an RSA pair without one signing and
                                            encrypting every way, and what the store says of its keys, KeyInfo, issues #46 and #56;
                                            and a key no provider takes refused at once;
                                            and Google Play services' keys in an app's process, one store in their shared data and not the app's;
                                            and Tink's master key and the key set it encrypts, in the app's store and in theirs, found again by
                                            the second run, and their key set whose key is in no store removed, issue #21),
                                            and the list of decoders: the stand-in's H.264, AAC and MP3 (mg_codec_standin.c), and no H.265. And
                                            the phone's sensors, the stand-in's (mg_sensor_standin.c), listed and listened to. And
                                            android.test.base, which an app made for Android 10 or before has: junit.framework.Assert
                                            as Facebook's SDK asserts the main thread, its failures worded as Android's, a TestSuite
                                            of a TestCase's class run. And the phone's network as ConnectivityManager tells it while
                                            the shell says nothing (the Internet over Wi-Fi, not metered; a request for a cellular
                                            network unavailable at once); what it does when the network changes is network_changes'. */
                                         "battery", "battery-measured", "connectivity", "network-state", "network-request-unsatisfied", "dns-servers", "network-handle", "network-classes", "network-errors", "local-sockets", "dns-resolver", "system-libs", "apache-http-legacy", "apache-http-client", "junit-assert", "junit-messages", "junit-test-case", "preloaded-drawables", "location", "magnetic-field", "sensors", "timezone", "locale", "phone-number", "phone-number-abroad", "messages-counted", "message-not-sent", "service-state", "tls", "tls-loopback", "tls-https",
                                         "network-trust", "network-trust-domains", "network-trust-pins", "network-trust-user", "keystore", "keystore-strongbox-spec", "keystore-certificates", "keystore-oaep", "keystore-key-info", "integrity-profile", "integrity-callbacks", "keybox-attestation", "keystore-foreign-key", "keystore-hosted", "keystore-tink", "keystore-tink-hosted", "path-op", "text-path", "base64-streams", "piped-streams", "trace-bytes", "codecs", "codec-limits",
                                         /* And what Android's WebView asks of the platform before it shows a page, each answered as Android
                                            answers it: the app's id within its user (UserHandle.getAppId), whether cleartext HTTP is
                                            permitted (NetworkSecurityPolicy), a compatibility change's state for the app's target
                                            (CompatChanges), the WebView APK added to the app's resources as a shared library, and
                                            the cameras there are (none, as a device without one says). And Android 13's Safety
                                            Center's manager, there and saying it is off, as on a phone without one. And an intent
                                            written in XML, read as AndroidX's preferences read theirs (Intent.parseIntent). */
                                         "user-handle",
                                         "cleartext",
                                         "compat-change",
                                         "shared-library",
                                         "cameras",
                                         "safety-center",
                                         "parse-intent",
                                         /* And XML through android.util.Xml: a serializer and a pull parser, kXML's. And a stored file of
                                            the APK as a descriptor whose number is taken from its ParcelFileDescriptor. And the app's task as
                                            ActivityManager describes it. And registerReceiver's other forms through a ContextWrapper. And a
                                            ViewGroup made without its constructor calling an overridable setWillNotDraw. And an EditText's
                                            cursor and selection handles. And ParcelFileDescriptor's dup, detachFd and adoptFd, its pipe and socket pair, and one
                                            through a Parcel (writeToParcel and CREATOR), as an AIDL stub passes it; the
                                            descriptors of a parcel nobody read, closed with it; and a CursorWindow's rows. And a theme
                                            attribute that names itself. And MessageQueue.next(), and the app's storage statistics. And a
                                            broadcast that names its receiver, which reaches that receiver alone. And a service stopped from
                                            another thread, destroyed on the main thread, a PendingIntent's creator, and a receiver registered with a
                                            Handler, which hears on its thread, preferences whose keys have spaces, and an
                                            account removed, told as Android 8 tells it. And the platform's
                                            MediaMetadata through a Parcel, as MediaMetadataCompat makes it, and PlaybackState with a
                                            custom action, as PlaybackStateCompat makes it, and a RemoteUserInfo, as AndroidX Media
                                            makes one. And a proxy of an interface of 600 methods. And sound from Java: an
                                            AudioTrack written to, a MediaPlayer of a WAV and of an Ogg Vorbis asset, a SoundPool. */
                                         "xml", "asset-fd", "tasks", "wrapper-receiver", "viewgroup-flag", "text-drawables", "pfd-dup", "pfd-detach-stream", "pfd-parcel", "typed-object", "parcel-descriptors", "asset-streams", "provider-streams", "cursor-window-parcel", "bitmap-heap-buffer", "notification-parcel", "pfd-pipe",
                                         /* (receiver-made-late: a manifest's receiver made as its broadcast is given to it, on the main thread: Facebook Lite's second start.) */
                                         "theme-selfref", "dialog-panel", "queue-next", "proc-apart", "storage-stats", "storage-use", "storage-use-other", "storage-use-sizes", "storage-use-external", "storage-clear-now", "broadcast-explicit", "receiver-made-late", "service-stop-thread", "bound-service-lifetime", "service-bindings", "start-ids", "process-scope", "job-scheduler", "job-content-trigger", "job-conditions", "downloads", "download-resume", "xml-transformer", "download-manager", "rollback-service", "preferences-types", "system-update-service", "role-manager", "art-manager", "progress-subclass", "telephony", "microphone", "microphone-muted", "microphone-numbered", "recording-refused", "biometric", "lock-screens", "process-ends-as-it-starts", "process-ends-in-its-service", "process-for-a-busy-app", "provider-process", "base64-android", "manage-storage", "ordered-broadcast", "hardware-accelerated", "descendant-invalidated", "invalidate-override", "invalidate-in-constructor", "image-matrix-before-layout", "delegate-last-scope", "own-first-scope", "boot-loader-framework", "asked-answers", "shortcuts", "back-callbacks", "asset-manager-manifest", "added-apks", "choice-of-languages", "choice-by-number", "choice-of-several", "choice-by-density", "choice-when-turned", "resources-of-others", "languages-named", "colour-of-lightness", "attribute-by-number", "cut-table-language", "value-cookies", "big-asset", "file-available", "path-iterator", "mutable-context", "exec", "crc32c", "class-value", "nine-patch-constructors", "subscription-ids", "filter-categories", "intent-categories", "resolved-filter", "broadcast-identity", "arrays-ranges", "collection-factories", "unmodifiable-collectors", "objects-java9", "java-atomics", "java-io", "java-time", "java-streams", "java-others", "motion-event-obtain", "key-event-api", "input-devices", "thread-stack", "thread-ids", "thread-priority-of", "icu-number", "icu-new-units", "audio-route", "expand-template", "list-fragment", "fragment-saved-state", "stub-said", "handler-thread", "thread-starts", "managed-dialog", "input-format", "dialog-of-stopped", "zoom-buttons", "zip-path-validator", "list-row-click", "animation-listener", "animation-set", "animation-end", "animation-frames", "animation-removed", "row-out", "page-out", "wait-interrupt", "looper-interrupt", "circular-reveal", "animatorset-null-child", "animator-values", "time-animator-end", "detached-animator", "animator-listener", "animator-not-animation", "observer-merged", "popup-measured-attached", "popup-on-screen", "popup-dropdown-fill", "theme-wrapper-assets", "dialog-fragment-view", "window-token", "task-stack-builder", "drawable-container-children", "canvas-draw-mesh", "accessibility-actions", "observer-tree", "typeface-descriptor", "typeface-families", "locale-kept", "font-of-apk", "typeface-path", "device-provisioned", "global-switches", "settings-by-address", "time-zones", "users", "app-restrictions", "start-asked", "pending-intent-creator", "pending-intent-flags", "pending-intent-options", "alarm-replace-cancel", "alarm-listeners", "wake-lock", "cell-info-update", "messenger-forwarded", "insets-builder", "insets-consumed", "insets-siblings", "insets-decor", "broadcast-handler", "broadcast-unregistered", "prefs-spaced-key", "prefs-null-key", "account-removed", "sync", "google-signed-out", "accounts-seen", "package-installer", "batch-operations", "wifi", "media-metadata", "playback-state", "remote-user-info", "media-key-controller", "container-state", "context-params", "theme-accent", "system-colors", "system-colors-v31", "resources-table", "phone-apps", "phone-apps-source", "package-parser", "phone-apps-activities", "phone-apps-signatures", "apk-signers", "archive-components", "own-words", "archive-label-icon", "web-addresses", "check-signatures", "install-intent", "install-session", "install-splits", "install-provider", "install-kept", "install-preapproval", "bitmap-bytes", "bitmap-reuse", "file-read-only", "file-execute", "file-times", "gl-debug-helper", "resources-array-override", "handler-looper", "link-properties", "custom-tabs", "app-dir-database", "nsd", "component-state", "disabled-activities", "component-state-google", "downloads-removed", "media-own-file", "adaptive-icon", "idle-handler", "uri-builder", "documents-contract", "resources-manager", "documents-provider", "package-service", "url-query-sanitizer", "html-tag-handler", "stats-manager", "hidden-interface-types", "credential-manager", "credential-provider-values", "credential-request-values", "many-interfaces", "proxy-many-methods", "apk-path", "archive-meta-data", "maps-paths", "runtime-library-file", "shared-memory", "bundle-stream", "never-null", "own-renderer", "view-told", "view-told-plain", "view-told-bubble", "transition-groups", "fit-system-windows", "own-strength", "animated-pictures", "shaders-and-points", "photo-turned", "picture-by-descriptor", "provider-by-bundle", "asks-phone", "intents-and-filters", "constants-given", "own-fonts-family", "own-fonts-axes", "own-fonts-views", "own-fonts-mapped", "fonts-of-a-provider", "movie", "pdf-pages", "pdfium", "sound-effects", "apk-optimization",
                                         /* And an <inset> whose insets are fractions of its bounds, WhatsApp's adaptive icon's 0.01% among them. */
                                         "inset-fraction",
                                         /* And a WorkSource through a Parcel and back, as a location request of Google Play services' carries one. */
                                         "work-source",
                                         /* And a Parcelable kept as its marshalled bytes and restored from them in another parcel, as Facebook
                                            keeps an activity's (OpaqueParcelable): the objects it wrote come back with the bytes. */
                                         "parcel-marshall",
                                         /* And PathMeasure along lines and curves, its segments and contours, as Lottie moves and trims shapes. */
                                         "path-measure",
                                         /* And Path.addPath with a matrix or an offset mapping the added path alone, as Lottie fills a group's shapes. */
                                         "path-add",
                                         /* And Android 13's PackageManager calls with a flags object, answered as those with an int. */
                                         "package-flags",
                                         /* And a module's resources as Google Play services' DynamiteLoader makes them: the platform's
                                            with a ResourcesLoader of an APK of resources alone added (the app's assets/loader.apk). */
                                         "resources-loader",
                                         /* And a LocationRequest as Android 12 makes one, and a request of the passive interval through LocationManager
                                            (built with its minimum update interval set, as Android wants one; refused with none set). */
                                         "location-request",
                                         /* And a provider's file through a ContentProviderClient, as Google Play services' DynamiteLoader reads its configuration. */
                                         "provider-client-file",
                                         /* And bitmaps through a Parcel as a marker's picture goes from Google Play services' maps client to its module. */
                                         "bitmap-parcel",
                                         /* And a layout of layout, -v31 and -v33 inflated as the Settings library's main switch bar inflates its
                                            own: the -v33 one Android 14 chooses, its frame there, with the dimensions and drawables of -v31 alone. */
                                         "layout-api-level",
                                         /* And Resources of the app's own over the implementation of the activity's (getImpl, setImpl, the hidden
                                            Resources(ClassLoader)), as Tuya Smart's dynamic strings make them: alike in everything, a theme rebased. */
                                         "resources-impl",
                                         /* And the process's Application through ActivityThread's hidden fields, on a thread of the Application's
                                            own while it is created, as Tuya Smart's library loader asks, and afterwards. */
                                         "activity-thread-application",
                                         /* And its hidden mBoundApplication with the package's LoadedApk (class loader, package, directories,
                                            Application), as Mir Pay's protection library reads it through JNI from attachBaseContext. */
                                         "activity-thread-bound-application",
                                         /* And Application's hidden attach(Context), by reflection, as a packer attaches the Application
                                            it makes: the base context given, the package's LoadedApk in mLoadedApk. */
                                         "application-attach",
                                         /* And its Instrumentation in the hidden mInstrumentation, which TikTok Lite's "mini" app replaces. */
                                         "activity-thread-instrumentation",
                                         /* And the app's Context as Google Play's PairIP makes it before the Application exists:
                                            mBoundApplication's LoadedApk and ContextImpl.createAppContext, by reflection. */
                                         "activity-thread-bound-context", "hidden-members", "window-roots", "root-events", "view-root-impl", "hidden-view-members", "thread-states", "activity-records", "start-through-instrumentation",
                                         /* And the hidden ServiceManager, the platform's services each a binder that refuses every
                                            transaction and any other name a service that is not there, as Shizuku's SystemServiceHelper
                                            asks it (Morphe Manager ended at its start without the class); and its "window" cast to
                                            IBinder, as Instagram asks whether there is a navigation bar (it ended on a null). */
                                         "service-manager",
                                         "service-manager-window",
                                         /* And DateUtils' ranges into a Formatter, and a duration in words (both answered null). And
                                            a size as Android 9's Formatter words and rounds it, with flags and without (issue #17). */
                                         "date-range", "format-file-size",
                                         /* And Android's FloatMath, which cocos2d-x 2.x sizes its labels with (the stub answered 0). */
                                         "float-math",
                                         /* And dates as Android words them: DateFormat's patterns for a skeleton, ICU's for en-US and
                                            ru-RU (Messenger's chat list's "MMMd, yyyy" through a medium format's clone), the locale's
                                            clock; DateFormat.format's letters and the names, the 12/24 hours of the settings; DateUtils'
                                            dates and relative times in the run's locale, en-US and then ru-RU. */
                                         "date-patterns", "date-format-letters", "date-utils-locale",
                                         /* And a RoundRectShape with an inset of nothing, as Messenger's rounded backgrounds: filled
                                            whole; an inset smaller both ways a hole; the outlines Android's. */
                                         "round-rect-shape",
                                         /* And an ALPHA_8 bitmap drawn as a mask in the paint's colour (filtered), as Skia draws it:
                                            Instagram Lite's icon glyphs were black on its dark theme. */
                                         "alpha8-mask",
                                         /* And whether a view is shown, heard by its drawables (onVisibilityAggregated): said once the
                                            window is attached, checked below. */
                                         "visibility-aggregated",
                                         "visibility-heard",
                                         "keyboard-visible", "codec-opus",
                                         /* And a list's rows taken out and put back as RecyclerView's scrap, heard as Android tells them
                                            whether they are shown: said once the window has the list, checked below. */
                                         "visibility-scrap",
                                         /* And a view added to a group or inflated into one hears its layout parameters through its own
                                            setLayoutParams, as Android's ViewGroup gives them (Citymapper's bottom sheet container). */
                                         "add-view-params",
                                         /* And a table whose rows and cells leave layout_width or layout_height out inflates, with Android's
                                            sizes for what is left out (Device Info HW). */
                                         "table-cells",
                                         /* And a TableRow's 0dp cells with a weight share the row, a stretchable column takes the rest,
                                            a spanning cell is placed by its gravity (EhViewer's category table, issues #95, #100). */
                                         "table-weights",
                                         /* And a LayoutTransition keeps its animators and has Android's defaults (Office's PanelImpl,
                                            issue #96). */
                                         "layout-transition",
                                         /* And a grid whose cells leave them out inflates: what is left out is wrap_content (YouTube's
                                            res/lzI.xml). */
                                         "grid-cells",
                                         /* And a SearchView's query field and close button have Android's ids, found by name
                                            (YouTube ReVanced Extended's settings). */
                                         "search-view-ids",
                                         /* And an AutoCompleteTextView made with its drop-down's own theme, Android 7's
                                            constructor (Instagram's Direct composer). */
                                         "autocomplete-popup-theme",
                                         /* And the framework's numbers of the platform's internal resources (megler.IR) are the
                                            table's that is read, as getIdentifier finds them by name. */
                                         "platform-ids",
                                         /* And the built-in screen, as YouTube measures it for its form factor: a display of
                                            ALL_INCLUDING_DISABLED whose type is internal, its smallest width the configuration's. */
                                         "display-form-factor",
                                         /* And a LayerDrawable has a constant state, whose copy is a drawable of its kind with the layers'
                                            copies: a ripple, a layer list with ids and insets, a transition (YouTube's watch page). */
                                         "layer-copy",
                                         /* And the wrappers Android gives a constant state have one, as a nine-patch, a shape and a
                                            list of colours have: an inset made in code is copied for each row of a menu (EhViewer's
                                            drawer, Material's NavigationView). */
                                         "wrapper-copy",
                                         /* And a slider's thumb from XML, a shape and a vector icon in an inset layer list, copied
                                            through its constant state and sized as Material's Slider does (WhatsApp's chat theme
                                            preview). */
                                         "thumb-copy",
                                         /* And an <animated-rotate> is Android's AnimatedRotateDrawable, which an app finds by its
                                            layer's id and starts as an Animatable: it turns step by step round its pivot while it
                                            runs (Apple Music's download icon). */
                                         "animated-rotate",
                                         /* And android.text.TextLine has Android's cache of lines, sCached, which apps empty by
                                            reflection (Apple Music's workaround for the cache's leak). */
                                         "text-line",
                                         /* And a <drawable class="..."> is the class's drawable inflated by its own inflate with
                                            the element's attributes, as Android's DrawableInflater makes it. */
                                         "drawable-class",
                                         /* And PhoneAccount.builder() and toBuilder() give builders that keep what is set (Teams'
                                            start, reports #238 #239). */
                                         "phone-account",
                                         /* And libcore has Android 11's Os.memfd_create (Chrome Canary, report #214). */
                                         "memfd",
                                         /* And Android 13's SystemCleaner and java.lang.ref.Cleaner (OpenBubbles, report #218). */
                                         "system-cleaner",
                                         /* And a reference that comes to @null is no value in a styled attribute array: a tint that is a
                                            colour @null by day leaves the image without one (WhatsApp's settings on a PC). */
                                         "null-reference",
                                         /* And styles that are each other's parents in a ring (Deezer's artist page). */
                                         "styles-in-a-ring",
                                         /* And BidiFormatter wraps a text in an embedding with marks where its direction is not the
                                            context's, and gives it as it is where it is (Deezer's search). */
                                         "bidi-wrap",
                                         /* And a context's setTheme puts the new style onto the theme it has made, the same object, so
                                            what took the theme before sees the switch (YouTube's dark theme). */
                                         "theme-switch",
                                         /* And Choreographer's vsync callbacks are called at the next frame with its data, and one removed
                                            is not (YouTube's watch page waited for one for ever). */
                                         "vsync-callback",
                                         /* And the last frame's time is in Choreographer's field of Android's name, mLastFrameTimeNanos,
                                            which Sentry reads by reflection (Discord's log said there was no such field). */
                                         "choreographer-last-frame-field",
                                         /* And a Looper's quitSafely handles what was due before it ends, the front of the queue first, and
                                            quit nothing (Viber's main thread waited for good for WebRTC's EglRenderer.release). */
                                         "looper-quit-safely",
                                         /* And PrecomputedText is the text it was made of -- characters, spans, paragraphs and the parameters
                                            it was made with -- so a SpannableString of one keeps the spans, and a TextView shows it (Ozon's
                                            chat). */
                                         "precomputed-text",
                                         /* And ColorSpace has the named spaces, the RGB ones as ColorSpace.Rgb (YouTube casts sRGB to it in
                                            its settings), connectors between them, and Color the colours of a space. */
                                         "color-space",
                                         /* And a paint with a RuntimeShader fills with what its AGSL program makes (the core runs
                                            it), not with its own colour: YouTube's buttons under a video were black pills under its
                                            light (issue #24). */
                                         "runtime-shader",
                                         /* And one whose program returns a colour uniform fills with it at the paint's alpha, one
                                            that returns its input with the input: Cobo's dialog scrims and cards were left out
                                            (issue #107); a plain float4 colour is worked on by the program. */
                                         "runtime-shader-fallback",
                                         /* And a program with a function, a feather and a grain input is run over what is drawn, at
                                            the canvas's offset and through a node's list: Spotify's Wrapped cards had grey noise
                                            behind their text, the grain input drawn as it was. */
                                         "runtime-shader-program",
                                         /* And Canvas.drawColor(long, BlendMode) draws, into a bitmap and a node's list. */
                                         "draw-color-long-blend",
                                         /* And BlendMode.MULTIPLY is its own blend, not PorterDuff's MULTIPLY (MODULATE). */
                                         "blend-multiply",
                                         /* And a paint's BlurMaskFilter blurs what it fills, into a bitmap and through a node's list:
                                            the glows of the Google app's Gemini screen were solid ovals. */
                                         "blur-mask-filter",
                                         /* And radii too large for a rounded rectangle are scaled down together, as Skia's: a tall one
                                            with large radii is a capsule (drawRoundRect, addRoundRect, GradientDrawable, a node's list),
                                            not an ellipse -- the Google app's Gemini suggestions had ellipses beside them. */
                                         "round-rect-radii",
                                         /* And an edit tells the span watchers of the spans it moved: an EditText's onSelectionChanged
                                            follows the cursor as text is typed through its input connection. */
                                         "selection-follows-typing",
                                         /* And a text appearance set on a field keeps its text and cursor (setAllCaps sets the text again
                                            only for another transformation, textAllCaps="false" changes nothing), and a text set tells
                                            onSelectionChanged its cursor: the Google app's Gemini field typed "cba" for "abc". */
                                         "text-appearance-keeps-cursor",
                                         /* And what a field's watchers see of what the keyboard types, as on Android: its listeners
                                            before its own onTextChanged, the text, the cursor and the layout already the new ones
                                            (YouTube's comment field ended at a Backspace, the layout still the old text's); and the
                                            other edits of an input connection as Android's BaseInputConnection makes them, the
                                            composing text a span that follows the field's own edits. */
                                         "watchers-see-the-edit", "input-connection-edits",
                                         /* And ViewGroup.cleanupLayoutState takes a group's layout request back: a group whose requestLayout
                                            calls it on itself (Compose's AndroidViewsHandler) hears each requestLayout of a child. */
                                         "cleanup-layout-state",
                                         /* And the calendar's events of a time, asked as CalendarContract's helpers ask: an empty cursor of
                                            the columns asked for, not null (Citymapper reads its count on a worker thread at each start). */
                                         "calendar-instances",
                                         /* And the package "android" has the platform's signature, a certificate (microG's location service
                                            reads it for every app it has a location for), given when asked for and not otherwise. */
                                         "platform-signature",
                                         /* And a LayerDrawable told it is not visible: its layers drawn all the same, as Android's. */
                                         "layer-drawable-hidden",
                                         /* And a BoringLayout one line whatever its width, as Android's (a badge's text in two lines). */
                                         "boring-layout-one-line",
                                         /* And a view made on a worker thread with a state list for its background, its invalidateDrawable
                                            asserting the main thread, as Facebook builds its tab bar's tabs: the view the callback last. */
                                         "background-callback-last",
                                         /* And a search result's title as Transit shows one: its markup hidden by a ReplacementSpan of no
                                            width and the rest coloured by a span of its own, on an android:singleLine TextView, whose
                                            transformation gave the view a String: the markup drawn, the colour gone. */
                                         "single-line-spans",
                                         /* And such a title measured wide and then narrower, as a weighted LinearLayout measures it: the
                                            ellipsis where the narrower width ends (the first, wider layout was kept, the line cut). */
                                         "ellipsis-narrower",
                                         /* And a field of several lines that scrolls horizontally, as Chrome's address bar: one line as
                                            wide as its text, not ellipsized (an editable text never is); wrapped once it no longer scrolls. */
                                         "scrolling-lines",
                                         /* And the same markup as Transit's Compose screens read it: a regular expression of a tag and
                                            thirteen optional fields, found from where the last tag ended (ICU's matcher). */
                                         "markup-regex",
                                         /* And AudioAttributes equal by what they hold: built alike, and through a Parcel. */
                                         "audio-attributes-equal",
                                         /* And a notification channel as Android's: its defaults (the default notification sound with
                                            Notification.AUDIO_ATTRIBUTES_DEFAULT...), what the app sets kept, Messenger's copy of one
                                            through the getters; copy(), equals, through a Parcel and through XML. */
                                         "notification-channel", "notification-channel-copy",
                                         /* And a channel group as Android's: its description, one list of channels, clone(), equals,
                                            through a Parcel and through XML. */
                                         "notification-channel-group",
                                         /* And the app's channels and groups as Android's system keeps them: one set whichever
                                            NotificationManager is asked, the system's copies, what an app may change of a channel,
                                            deleted and made again, a conversation's channel, groups with their channels; and kept
                                            across the runs (checked below). */
                                         "notification-channels-shared", "notification-channels-rules", "notification-channels-kept",
                                         /* And Android's Geocoder with no geocode provider (no Google Play services): not present, no
                                            addresses and no error, the arguments checked; and an Address as Android's, through a Parcel. */
                                         "geocoder", "address",
                                         /* And system APIs that Play services' own services are made with: a GeofenceProvider with no
                                            geofencing hardware to be told of, and a hardware geofence's request as a value; and
                                            Android 14's SharedConnectivityService, which nothing binds, with the values it is told. */
                                         "geofence-provider", "shared-connectivity",
                                         /* And later APIs and attributes that apps and Play services met missing: a view named for a
                                            shared element transition in its layout (android:transitionName: itself, by a string, by a
                                            style); ListFormatter by a type and a width (Android 13) over ICU 60's list patterns;
                                            DeviceConfig (a system API): the process's own flags and their listeners; and
                                            SeekBarPreference, hidden from apps' code and named in their preference files: made, bound
                                            to its row's bar, dragged, refused, stepped by a key, set in code, read back. */
                                         "transition-name", "list-formatter", "device-config", "seekbar-preference",
                                         /* And SparseArray's and LongSparseArray's removals by index, which leave the indexes until the array is read again. */
                                         "sparse-array-remove-at",
                                         /* And Android's RemoteCallbackList (callbacks by their binder with cookies, a broadcast over the
                                            callbacks as they were when it began, kill), which androidx's MediaSessionCompat keeps its
                                            controllers' callbacks in. */
                                         "remote-callback-list",
                                         /* And a media session's token and controllers, as an app that plays through its own session uses
                                            them (Deezer's play button is a controller's TransportControls.play()): the token through a
                                            Parcel, transport controls reaching the session's Callback on its handler's thread with the
                                            controller's package, a controller's Callback and getters, a command and a media key through
                                            the controller, a remote session's volume through its VolumeProvider, a Rating. */
                                         "session-token", "session-controller", "session-controller-callback", "session-controller-command",
                                         "session-remote-volume", "rating",
                                         "audio-track", "audio-track-notifications", "audio-track-heard", "audio-track-paused", "audio-track-stop", "playback-params", "media-player", "media-player-ogg", "media-player-ready", "media-player-closed-fd", "sound-pool", "sound-pool-streams", "sound-ahead", "sound-kept", "sound-least", "sound-shaped", "sound-now",
                                         /* And TextToSpeech with Megler's engine on the stand-in's voices (mg_speech_standin.c): its
                                            package and service listed, its voices' check; the rest says "tts-done" (below). */
                                         "text-to-speech",
                                         /* And MediaCodec over the stand-in for the shell's decoders: H.264 shown on a Surface in display
                                            order, a flush, a flush with an input and an output the app held from before it (refused,
                                            as on Android, and none of the pictures after it lost), the asynchronous mode's flush with
                                            start() from the callbacks' thread as TikTok Lite's player makes it, parameter sets in a
                                            codec-config buffer, the asynchronous mode, AAC with an AudioSpecificConfig and with ADTS
                                            headers, a decoder that fills while its pictures wait, MP3; AAC's profiles, xHE-AAC's found
                                            the AAC decoder; xHE-AAC decoded by libxaac; mono AAC in one channel, by the stand-in and
                                            by libxaac; VP9 and VP8, which the stand-in has no decoder of, by libvpx. */
                                         "codec-avc", "image-readers", "message-queue", "message-life", "small-classes", "api-access", "descriptors", "descriptors-read", "clocks", "vibration", "foreground-padding", "phone-and-memory", "clipboard", "aac-encoder", "recorder", "film-bytes", "film-surface", "film-recorder", "table-viewed", "managers-there", "db-windows", "db-statements", "db-text", "db-log", "app-op-packages", "db-folder", "view-wishes", "measured-once", "backgrounds-said", "from-the-right", "tree-slash", "platform-names", "finger-speed", "touch-uncopied", "codec-no-surface", "film-upright", "player-film", "player-large", "player-stream", "stream-file", "stream-played", "stream-live", "codec-gl", "codec-vp9", "codec-vp8", "codec-avc-flush", "codec-avc-flush-stale", "codec-avc-async-flush", "codec-avc-inband", "codec-avc-async", "codec-aac", "codec-aac-adts",
                                         "codec-aac-mono", "codec-aac-mono-xaac", "codec-avc-full", "codec-size-changed", "codec-configured-again", "codec-texture-time", "codec-at-its-time", "codec-forgotten", "codec-mp3", "codec-aac-profiles", "codec-xhe",
                                         /* And a TextureView whose listener keeps its texture when it is detached: given back, and not
                                            said available again when attached again; not given back, a new one (textureview-kept-done). */
                                         "textureview-looks", "textureview-kept",
                                         /* And protected media, of which Megler plays none and says so as an Android device without the
                                            scheme does: no scheme supported by MediaDrm or MediaCrypto, neither to be made
                                            (UnsupportedSchemeException, MediaCryptoException), no decoder of protected content, an
                                            encrypted sample refused. */
                                         "drm-no-scheme", "drm-no-secure-decoder",
                                         /* And the network from Java, on loopback: names, an HTTP server of the app's own and HttpURLConnection, UDP, a server
                                            socket closed under the thread waiting in accept, a java.nio selector, the interfaces, ConnectivityManager. */
                                         "net-localhost", "net-http", "net-udp", "net-close", "net-nio", "net-interfaces", "net-connectivity",
                                         /* And Android 14's HttpEngine (Megler's own, megler.http), as the Google Play Store and gRPC's
                                            Cronet transport use it: the builder and its options; UrlRequests through redirects, reads,
                                            uploads, failures and a cancel, on an HTTP/1.1 server of the app's own; its URLConnections;
                                            and, where conscrypt's TLS is (qemu), BidirectionalStreams over HTTP/2 to a server of the
                                            app's own: the first under a default SSLContext that gives no sockets (the engine's TLS is the
                                            platform's own, whatever Play services' ProviderInstaller made the default), echoes with
                                            trailers, flow control both ways, cancel and resets, and RFC 7541's header compression
                                            examples. */
                                         "http-engine", "http-engine-request", "http-engine-upload", "http-engine-failures", "http-engine-connection",
                                         "http-engine-own-tls", "http-engine-stream", "http-engine-stream-flow", "http-engine-stream-cancel",
                                         "http-engine-hpack",
                                         /* And Android 14's SDK extensions (7 of R, S, T and U), by which the Play Store's build for
                                            Android 14 takes HttpEngine, built with the options its wrapper sets. */
                                         "sdk-extensions",
                                         /* And RenderNodes and Pictures as display lists, as Compose uses them: nodes recorded once and drawn as their
                                            bitmaps were, three of a screen's size among them; the kids' properties changed and the parent not
                                            recorded again; nodes nested and moved; one discarded and recorded again; what a list keeps (a paint, a
                                            path, a matrix and a picture as they were, a bitmap as it is); two hundred nodes of 1440 x 2560. */
                                         "render-nodes", "render-node-props", "render-node-nested", "render-node-rerecord", "render-node-snapshots",
                                         "render-node-memory",
                                         /* And links and addresses as Android resolves them (megler.Resolver): the paths, ports and
                                            CATEGORY_DEFAULT of filters; a site's links not verified for the app going to the browser
                                            (Komi Store's sign-in, issue #12), unless the user allowed them; the browser the user chose;
                                            "Always"; "Open with"; and a site asked whether it is an app's (links_requests). And
                                            AppAuth's browser choice, each browser with its resolved filter (issue #92). */
                                         "intent-filter-data", "link-unverified", "link-default-browser", "link-appauth-browsers", "link-always",
                                         "link-chooser", "link-verified-unknown",
                                         /* And the platform's preference row (preference_material), its icon Android's hidden
                                            PreferenceImageView held to its 48 dp (issue #15). */
                                         "preference-image-view",
                                         /* And the Bluetooth adapter's listen methods, each throwing IOException as Android's does with
                                            no Bluetooth service, none saying null (issue #19). */
                                         "bluetooth-listen",
                                         /* And the display's one mode, equal however it is had, and its HDR arrays empty, never
                                            null (issue #55, Moonlight V+). */
                                         "display-modes",
                                         /* And Android 9's hidden PackageParser.parsePackageLite (issue #59, the Lenovo App Store). */
                                         "package-lite",
                                         /* And a PackageInstaller session active only while it is open or committed (issue #59). */
                                         "install-session-active",
                                         /* And views attached and detached in pairs, whatever adds or removes them (issue #22): the
                                            line attach-pairs below. */
                                         "attach-pairs",
                                         /* And lineHeight as Android spaces lines, between them and not after the last: one line as
                                            high as its font whatever the lineHeight (issue #14). */
                                         "line-height",
                                         /* And Android's sound picker, Megler's (megler.RingtonePicker): "Default notification sound"
                                            and "None", the one checked as the app's sound is, OK's and Cancel's results, where
                                            startActivity threw and WhatsApp's "Notification tone" ended it (0.1.0.734). */
                                         "platform-members", "account-chooser", "ringtone-picker",
                                         /* And the base context's class loader in Android's field, mClassLoader, which Chromium's
                                            BundleUtils sets by reflection (Chrome 101's start). */
                                         "context-class-loader",
                                         /* And the Wi-Fi network's sticky broadcast and its name out of its quotes (Settings'
                                            Network & internet). */
                                         "wifi-network-sticky",
                                         /* And a sound's title, "None" and "Default (None)" (Settings' Sound). */
                                         "ringtone-title", "default-sounds",
                                         /* And the permission controller's screens opening nothing instead of throwing (Settings'
                                            "App permissions"). */
                                         "permission-screens",
                                         /* And framework fragments' options menus in their activity's (Settings' VPN "+"). */
                                         "fragment-options-menu",
                                         /* And KeyChain's service, the Android root's authorities as Settings' Trusted credentials
                                            lists them. */
                                         "keychain-authorities",
                                         /* And a layer-list's layers placed by Android's gravity (Settings' tiles' glyphs in the
                                            middle of their circles). */
                                         "layer-gravity",
                                         /* And the apps' look, the system-wide night mode and font size every app shares (megler.Look). */
                                         "look-shared",
                                         /* And the languages Android's Settings gives every app, as an app starts (megler.Look). */
                                         "locales-shared",
                                         /* And Developer options' animation scales, every app's (megler.Look). */
                                         "animation-scales",
                                         /* And the screen's brightness: Settings' level for every app, and a window's own (the
                                            shell's stand-in hears it, below). */
                                         "screen-brightness",
                                         /* And a framework fragment's state kept for the activity made in its place. */
                                         "fragment-state-kept", "fragment-loaders", "module-ends-nothing",
                                         /* And a WifiConfiguration made as Android makes one. */
                                         "wifi-configuration-new",
                                         /* And Android's hidden TelephonyManager.getDefault, the application's. */
                                         "telephony-default",
                                         /* And android.net.http.SslCertificate as Android's. */
                                         "ssl-certificate",
                                         /* And no spell checker enabled: an empty array, as a phone with none answers. */
                                         "spell-checkers",
                                         /* And the phone's own settings, one store for every app: defaults, an app's write refused,
                                            auto-rotate and the 24-hour format acted on. */
                                         "phone-settings-store",
                                         /* And the user's captions, for every app: their size, style and language. */
                                         "captions",
                                         /* And the streams' volumes, the phone's for every app. */
                                         "stream-volumes",
                                         /* And Android's screen lock as its lock settings service keeps it. */
                                         "lock-settings",
                                         /* And Android 9's keystore as Settings' VPN screens reach it: unlocked, their profiles kept. */
                                         "keystore-platform",
                                         /* And a spinner's items from its layout (android:entries: the VPN dialog's type). */
                                         "spinner-entries",
                                         /* And the screen's own density where Display size chose none. */
                                         "density-stable",
                                         /* And a network joined and the radio turned, as Settings' Wi-Fi does it (WifiNative over the
                                            stand-in's Wi-Fi). */
                                         "wifi-join",
                                         /* And Android's own location switch, every app's (Settings' Location). */
                                         "location-switch",
                                         /* And a component exported by Android's default: a filter and no android:exported. */
                                         "exported-default",
                                         /* And the Wi-Fi network the phone is on, for Settings' network details. */
                                         "wifi-current-network",
                                         /* And Android 9's hidden members Settings calls that Megler's framework had under later
                                            names or not at all (its Wi-Fi list's network selection status). */
                                         "platform9-members",
                                         /* And the night mode met while the app runs: a theme made then has the night's styles
                                            (values-night, and the platform's Theme.DeviceDefault.Settings dark, which Android's
                                            Settings is of), and the day's once it is back. */
                                         "night-styles", "night-icons",
                                         /* And Settings' Display > Device theme, the same night mode (megler.Look). */
                                         "device-theme",
                                         /* And a framework fragment's request answered to the fragment (Settings' Sound's ringtone
                                            picker, through Android 9's startActivityForResultAsUser). */
                                         "fragment-result",
                                         /* And Android's hidden MathUtils as Android's (Settings' Brightness level). */
                                         "math-utils",
                                         /* And Region's outline path, obtain, two-operand op, quickReject and translate (Messenger's
                                            call screen). */
                                         "region-members",
                                         /* And a device context through a wrapper, with the camera service (CameraX, Sberbank's QR
                                            scanner). */
                                         "device-context",
                                         /* And Android 12's TextRunShaper: a run shaped into positioned glyphs (Google's Calculator). */
                                         "text-run-shaper",
                                         /* And Path.approximate and PathInterpolator over it (Google's Calculator's arrow). */
                                         "path-approximate",
                                         /* And Notification.Builder's extras past a null (issue #44, Media3's MediaStyle). */
                                         "notification-extras",
                                         /* And a notification read back by its own app, whole (report 332, Instagram). */
                                         "notification-fields",
                                         /* And members of Android's classes that real apps name: PdfDocument, a cutout's
                                            bounds, Android 13's BoringLayout, Android 12's focal gradient ... */
                                         "named-members", "picture-regions", "shapes", "colour-filters", "tints", "text-measures", "animations", "vectors", "states",
                                         "list-positions", "outlines", "render-effects", "meshes", "shadows", "resource-addresses", "nine-patches", "quarter-turns", "bitmap-copies",
                                         "drawable-paints", "text-moves", "focus-rules", "text-lines", "text-directions", "text-scrolls", "text-fields", "ripple-drawn", "animation-matrix", "scrolled-first", "scroll-bars", "fading-edges", "running-line", "late-frames", "text-told", "words-taken", "backspace-whole", "paint-has-glyph", "texts", "text-long-line", "text-drawn", "links-made", "drawable-same", "menus-inflated", "layout-turns", "layers-nested", "seek-bar", "picture-bars", "progress-moves", "switch-slides", "page-kept", "pictures-told", "values-equal", "films-read", "film-muxed", "sounds-read", "sounds-decoded", "opus-decoded", "opus-found", "opus-played", "photos-told", "scripts-run",
                                         /* And runOnUiThread before an activity is attached: posted, as Android's (issue #53,
                                            react-native-splash-screen). */
                                         "run-on-ui-thread",
                                         /* And a context's attribution source and its preferences by file (Google's libraries,
                                            Chrome, Play Store). */
                                         "attribution-source",
                                         "preferences-kept",
                                         /* And icons of bytes, files and content URIs (AndroidX's IconCompat). */
                                         "icon-kinds",
                                         /* And a keyboard's committed content's URI and description (InputContentInfoCompat). */
                                         "input-content-info",
                                         /* And a RemoteAction's and a RemoteInput's values as built. */
                                         "remote-action-input",
                                         /* And font variation settings read into axes and back (TypefaceCompatApi26Impl). */
                                         "font-variation-axes",
                                         /* And a text view's action mode callbacks and variation settings given back (AppCompat). */
                                         "text-view-callbacks",
                                         /* And animations along a path and through a converter, keyframes without values, a
                                            PathInterpolator of a path (androidx.transition). */
                                         "path-animators",
                                         /* And the drawable of the element a parser is on (Drawable.createFromXmlInner). */
                                         "drawable-xml-inner",
                                         /* And a PendingIntent of activities with options (AndroidX's TaskStackBuilder). */
                                         "pending-activities",
                                         /* And Intent.normalizeMimeType, toURI and the typed array extra. */
                                         "intent-members",
                                         "intent-uris",
                                         /* java.nio's buffers by Android 14's signatures (Chrome's message reader). */
                                         "later-buffers", "later-objects",
                                         /* And a window's features, asked for until its content is set (Qt 6 after androidx's splash screen). */
                                         "window-features",
                                         /* And the time zone data's version (Google's libraries as they start). */
                                         "tzdata-version",
                                         /* And the process's memory and getMemoryStat's summaries (Google's Primes). */
                                         "memory-stats", "memory-free",
                                         /* And Rect.unflattenFromString, FeatureInfo.getGlEsVersion, BlendModeColorFilter.getMode. */
                                         "small-values",
                                         /* And FocusFinder's next focus by direction (RecyclerView's and NestedScrollView's keys). */
                                         "focus-finder",
                                         /* And the window's system UI flags and bars' appearance given again as they are, from a
                                            view's insets listener: nothing changes (the line system-ui-same below). */
                                         "system-ui-same",
                                         /* And a second layout pass that asks nothing more after it (the line second-pass below). */
                                         "second-pass",
                                         /* And a view that asks for its layout as it is measured (the line asks-in-measure below). */
                                         "asks-in-measure",
                                         /* And a view's visible rectangle under a transformed parent (the line visible-rect-transformed
                                            below). */
                                         "visible-rect-transformed",
                                         /* And views of a list's header and footer found by id and tag before its first layout, through
                                            the list and the activity (WhatsApp's contact info, its media_card_stub). */
                                         "list-header-views",
                                         /* And the framework's Parcelables through their CREATORs, as code outside the framework reads
                                            them: a ResultReceiver copied as androidx's credentials library copies it (WhatsApp's passkey
                                            offer), a ComponentName as Google Play services' binders read one (Play Store's app
                                            registration), value classes' bytes through marshall, every CREATOR there. */
                                         "framework-creators",
                                         /* And AudioEffect's effect types, Android's UUIDs (PCRADIO's start). */
                                         "audio-effect-types",
                                         /* And the system property http.agent, RuntimeInit's (TikTok's start). */
                                         "http-agent",
                                         /* And the manifest's android:installLocation in the app's PackageInfo (Yandex Pro's start). */
                                         "install-location",
                                         /* And a theme copied while another thread applies its styles again (Instagram's tabs). */
                                         "theme-copy-race",
                                         /* And ParcelFileDescriptor.fromSocket's descriptor (Facebook Lite's early socket). */
                                         "pfd-from-socket",
                                         /* And the device media's sound is routed to, the loudspeaker (Spotify 9.2's player). */
                                         "audio-route-devices",
                                         /* And KeyguardManager's lock, which changes nothing (iVMS-4500's live view, report #226). */
                                         "keyguard-lock",
                                         /* And YuvImage's JPEG of a part of an NV21 picture (Rostelecom's face check, report #234). */
                                         "yuv-jpeg",
                                         /* And a view told onRtlPropertiesChanged before its first measure (Compose's focus owner, report #199). */
                                         "rtl-properties",
                                         /* And permissions' defining packages and their groups' info (Aurora Store, report #266). */
                                         "permission-definers",
                                         /* And a class loaded with the boot class loader finds the framework's (Instagram Lite). */
                                         "boot-loaded-class",
                                         /* And such classes loaded while the collector is at work (Instagram Lite's second process). */
                                         "boot-loaded-collecting",
                                         /* And an APK that two class loaders open: its code in memory once (Bilibili's four processes). */
                                         "dex-opened-twice",
                                         /* And a request of the passive provider, for which nothing is found (Google's location in every app). */
                                         "location-for-others" };
    int at = -1, want = 0, run = 0, line, i;
    char text[120];
    if (g_script_count) sscanf(g_script[0], "run:%d", &want);
    expect_line("I/DataTest: onCreate", &at, 120);
    line = wait_line("I/DataTest: run ", at, 60);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), ": run ") ? strstr(line_at(line), ": run ") : "", ": run %d", &run) == 1 && run >= 1 && (!want || run == want));
    say("  this is run %d of the app on its database", run);
    /* The second starts with its cache cleared, as asked before it (mg_tests_java_run): the core says so, and the ask is gone. */
    if (run == 2) CHECK(find_line("run: the app's cache was cleared, as asked: ", 0) >= 0 && !megler_clear_cache_asked("megler.test.data"));
    /* And its DEX file's damaged copy (damage_dex_copies) inflated again from its APK, the damaged one replaced (dvm/mg_dvm_dex.c). */
    if (run == 2) CHECK(find_line(": the damaged copy is replaced", 0) >= 0 && find_line("could not be inflated again", 0) < 0);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/DataTest: %s ok", steps[i]);
        expect_line(text, &at, 60);
    }
    /* What the step "vibration" had the phone's motor do, in order: a buzz; a pattern's two; a call's again and again, and off; one called off by another that
       begins with a pause; a long press; and as strongly as asked, a pattern's two and half a click. */
    {
        static const char *const buzzes[] = { "50", "61", "82", "33", "33", "33", "0", "4000", "0", "71", "30", "41 at 100", "43 at 255", "20 at 128" };
        int at = -1, k;
        for (k = 0; k < (int)MG_COUNT(buzzes); k++) {
            snprintf(text, sizeof(text), "shell: vibrate %s", buzzes[k]);
            expect_line(text, &at, 5);
        }
        g_checks++;
        if (count_lines("shell: vibrate 33") > 9) { g_failed++; say("  FAIL: a pattern of 53 ms played for 300 ms buzzed %d times", count_lines("shell: vibrate 33")); }
    }
    snprintf(text, sizeof(text), "I/DataTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 60);
    /* The clipboard's listeners, told by a message the step "clipboard" left behind. */
    CHECK(wait_line("I/DataTest: clipboard-heard ok", 0, 60) >= 0);
    /* The window's own brightness (screen-brightness) told to the shell as it was set, and the phone's own as it ended. */
    CHECK(brightness_heard(",25,-1"));
    /* The window's FLAG_KEEP_SCREEN_ON with it, told apart from Sleep's timeout: on while it held, off as it ended; and a wake lock of the screen's after it. */
    CHECK(window_awake_heard(",1,0,1,0"));
    /* The pair asked for with an attestation challenge in the step keystore-certificates, refused: said once an alias, by whom
       (keybox-attestation's are said too, under their own aliases). */
    CHECK(count_lines(", alias megler-test-attested: refused, as by a phone whose keymaster cannot attest") == 1);
    {
        int said = find_line("I/Megler: keystore: an EC key pair with an attestation challenge (", 0);
        CHECK(said >= 0 && strstr(line_at(said), " asked for by megler.test.data.Main.lambda$keystoreCertificates$"));
    }
    /* The integrity tools -- the device profile (integrity-profile) and the keybox attestation (keybox-attestation) -- run in
       full where this build has them (MEGLER_INTEGRITY_TOOLS=1, its framework too), and otherwise were found not there: the
       framework without them, as a release's, a profile in the app's data not applied, a challenged pair still refused. */
    {
        int profile = find_line("I/DataTest: integrity-profile ", 0), keybox = find_line("I/DataTest: keybox-attestation ", 0);
#if defined(MEGLER_INTEGRITY_TOOLS) && MEGLER_INTEGRITY_TOOLS
        CHECK(profile >= 0 && strstr(line_at(profile), "integrity-profile absent=true fields=true properties=true ordinary=true blocked=true invalid=true json=true props-disabled=true unblocked=true"));
        CHECK(keybox >= 0 && strstr(line_at(keybox), " cases: EC/RSA, challenge, caller"));
#else
        CHECK(profile >= 0 && strstr(line_at(profile), "integrity-profile not in this build (MEGLER_INTEGRITY_TOOLS): run "));
        CHECK(keybox >= 0 && strstr(line_at(keybox), "keybox-attestation not in this build (MEGLER_INTEGRITY_TOOLS): "));
#endif
        say("  the integrity tools: %s", profile >= 0 && strstr(line_at(profile), "not in this build") ? "not in this build" : "in this build");
    }
    /* Android's screens of the phone's lock (the step lock-screens: SET_NEW_PASSWORD, the security settings, and Android's
       Settings' component PackageManager answered for the first) opened Windows' sign-in options, where the phone's PIN and
       Windows Hello are set up. */
    CHECK(count_lines("-> Windows' sign-in options (ms-settings:signinoptions)") >= 3);
    CHECK(find_line("cmp=com.android.settings/.password.SetNewPasswordActivity } -> Windows' sign-in options", 0) >= 0);
    CHECK(find_line("java: the app opens ms-settings:signinoptions", 0) >= 0);
    /* Android's "free up space" (the step manage-storage: StorageManager.ACTION_MANAGE_STORAGE) opened Megler's page of what
       can go, where Android's Settings' Storage ended on an ActivityNotFoundException (report #278); and so did the older name of it,
       MANAGE_PACKAGE_STORAGE, which Play Store has. */
    CHECK(count_lines("startActivity android.os.storage.action.MANAGE_STORAGE -> Windows, megler:storage") == 1);
    CHECK(count_lines("startActivity android.intent.action.MANAGE_PACKAGE_STORAGE -> Windows, megler:storage") == 1);
    /* Play Store's row of the apps not used for long names Google's permission controller (the step permission-screens): said not to be here. */
    CHECK(find_line("com.android.permissioncontroller.permission.ui.ManagePermissionsActivity }: a screen of the system's that is not here", 0) >= 0);
    /* And which app may have what, by the shell's own pages where it opens them (BlackBerry 10's; the flag shell-pages): its list of the apps, and one app's settings. */
    CHECK((find_line("java: the app opens megler:permissions/megler.test.data", 0) >= 0) == mg_flag("shell-pages"));
    CHECK(count_lines("java: the app opens megler:permissions") == (mg_flag("shell-pages") ? 2 : 0));
    CHECK(find_line("java: the app opens megler:storage", 0) >= 0);
    asks_phone();
    /* android.test.base was put on its class path before its code, as for an app made for Android 10 or before (mg_java.c). */
    CHECK(count_lines("java: the app's class path has android.test.base (JUnit 3's junit.framework, android.test) before its own code") == 1);
    /*
     * The TLS the app had is the one the Android root gives: conscrypt's where its library is there and this host runs guest code
     * (mg_dvm.c: MG_GUEST_CODE) -- the phone's and qemu-arm's, and the desktop core's with its processor's root (root-x86_64).
     */
    {
        char *crypto = mg_sprintf("%s/lib/libjavacrypto.so", g_android_root ? g_android_root : ".");
        mg_stat st;
        bool there = mg_path_stat(crypto, &st, NULL) && !st.is_dir, with = MG_GUEST_CODE && there;
        free(crypto);
        say("  TLS: %s", with ? "conscrypt's (its library is in the Android root)" : "the runtime's stand-in, which has none");
        CHECK(find_line(with ? "I/DataTest: tls-is conscrypt provider=com.android.org.conscrypt.OpenSSLProvider" : "I/DataTest: tls-is none provider=megler.security.RuntimeProvider", 0) >= 0);
        /* A server's certificates refused by the app's trust (RootTrustManager), said once a host with why and with the issuer of
           the last: 127.0.0.1's, refused twice in the step network-trust -- through a socket and by the host-aware check. */
        if (with) {
            int said = find_line("W/Megler: TLS: 127.0.0.1's certificates refused (", 0);
            CHECK(said >= 0 && strstr(line_at(said), ", the last issued by ") && strstr(line_at(said), "Trust anchor for certification path not found"));
            CHECK(count_lines("W/Megler: TLS: 127.0.0.1's certificates refused (") == 1);
        }
        /* Android 14's HttpEngine, made by the app (the steps http-engine*): said once a run; with TLS, the HTTP/2 connections
           its streams made, each with its protocol, cipher suite and time (the same lines tell a phone's log the Play Store's). */
        CHECK(count_lines("I/Megler: HttpEngine: the app made one: Megler's own") == 1);
        if (with) {
            int h2 = find_line("I/Megler: HttpEngine: HTTP/2 to localhost:", 0);
            CHECK(h2 >= 0 && strstr(line_at(h2), " (TLSv1.") && strstr(line_at(h2), " ms"));
        }
    }
    /* The media provider indexed the shared storage, said in the log with what it found and how long it took; and each file
       the app saved to the gallery said with where it went. */
    {
        int indexed = find_line("I/Megler: media: the shared storage indexed: ", 0);
        CHECK(indexed >= 0 && strstr(line_at(indexed), " files, ") && strstr(line_at(indexed), " folders listed, ") && strstr(line_at(indexed), " ms"));
        CHECK(find_line("I/Megler: media: the app saved Pictures/Megler Test/megler-portrait", 0) >= 0);
        /* The video's thumbnail is Windows' picture of it, from the stand-in for the shell's (data_storage), turned upright by
           the video's own quarter turn: 36 x 48. */
        CHECK(g_pictures_asked > 0 && find_line("I/Megler: media: thumbnails from Windows' own pictures, the first of Movies/Megler Test/megler-clip", 0) >= 0);
        CHECK(find_line(": 36x48 in ", 0) >= 0);
    }
    /* The app's network security configuration, said in the log once as it was read (android.security.net.config.XmlConfigSource):
       the base configuration with Android's authorities alone (its debug-overrides not counted), and a <domain-config> inside
       another, taking cleartext and the anchors from it. */
    CHECK(find_line("I/NetworkSecurityConfig: the app's network security configuration xml/network_security_config: base-config: cleartext refused, anchors system;", 0) >= 0);
    CHECK(find_line("; domain-config of nested.sub.megler.test: cleartext permitted, anchors @raw/trust_test_ca;", 0) >= 0);
    /* Google Play services' key set of a key in no store (keystore-tink-hosted), removed once and said so, with why. */
    CHECK(count_lines("W/Megler: AndroidKeyStore: Google Play services' key megler-tink-lost is in no store they read (made in another app's process by a Megler before 0.1.0.734): its key set ") == 1);
    /* The state of a component of a package the phone does not have (component-state) is Android's IllegalArgumentException, said once. */
    CHECK(find_line("I/Megler: the enabled state of a component of com.facebook.appmanager, which the phone does not have: IllegalArgumentException, as Android answers", 0) >= 0);
    /* The app's notification channels and groups, kept in its data folder by NotificationManager: none at the first run's start,
       and at the second's what the first left -- shared-1, rules-1-parent, rules-1-conversation and kept, and three it deleted
       (rules-1-a and rules-1-a2 with their group, kept-deleted), the group kept-group -- said once as they are read; neither
       run failed to read or write them. */
    if (run == 2) CHECK(find_line("I/Megler: notification channels: 4 kept from the app's last run and 8 deleted, 1 group", 0) >= 0);
    else CHECK(find_line("I/Megler: notification channels: ", 0) < 0);
    CHECK(count_lines("I/Megler: notification channels: ") <= 1 && find_line("W/Megler: notification channels: ", 0) < 0);
    /*
     * What requestPermissions asked comes back by a message of its own, after the method that asked has returned. In the first
     * run the user is asked about the storage, the messages, the phone, the calls and the camera, one after another, and the
     * activity is paused around the answer and resumed after it; the camera, refused, is asked for again after the rationale,
     * refused for good, and then a third time with no one asked. In the second run what the first left is kept: no one asked.
     */
    if (run == 2 && want == 2) {
        expect_line("I/DataTest: permission-result ok after done=true paused=false rationale=false", &at, 30);
    } else {
        expect_line("I/DataTest: permission-result ok after done=true paused=true rationale=true", &at, 30);
        CHECK(wait_line("I/DataTest: permission-resumed", 0, 30) >= 0);
        CHECK(wait_line("I/DataTest: permission-again denied=true paused=true rationale=false", 0, 30) >= 0);
    }
    CHECK(wait_line("I/DataTest: permission-for-good denied=true paused=false rationale=false", 0, 30) >= 0);
    /* A fragment's request, answered to the fragment. */
    CHECK(wait_line("I/DataTest: permission-fragment ok", 0, 30) >= 0);
    say("  the user was asked about: %s", g_permissions_asked[0] ? g_permissions_asked : "nothing");
    CHECK(!strcmp(g_permissions_asked, run == 2 && want == 2 ? "" : "storage;sms;phone;call_log;camera;camera;"));
    CHECK(find_line("permissions: the app requests READ_EXTERNAL_STORAGE ", 0) >= 0);
    /* So does the battery's sticky broadcast to a receiver registered for it, once. */
    expect_line("I/DataTest: battery-received ok", &at, 180);
    /* And the network's sticky broadcast (CONNECTIVITY_ACTION), once, to the receiver registered for it. */
    CHECK(wait_line("I/DataTest: connectivity-received ok", 0, 30) >= 0);
    /* The PendingIntent sent with an OnFinished and options (the step "pending-intent-options"): its receiver heard it. */
    CHECK(wait_line("I/DataTest: pending-intent-options-sent ok v=5", 0, 30) >= 0);
    /* No scan of the Wi-Fi for an app that may not have the location (the step "wifi"): refused before the shell was asked. */
    CHECK(wait_line("I/DataTest: wifi ok", 0, 120) >= 0);
    CHECK(mg_wifi_standin_scans() == 0);
    CHECK(find_line("I/MeglerWifi: a scan refused: the app holds no location permission (ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)", 0) >= 0);
    /* The phone's location, asked for in the step "location": a fix delivered on the main thread, after which the listener is
       removed and the location no longer followed. */
    CHECK(wait_line("I/DataTest: location-update ok", 0, 30) >= 0);
    /* And the request of the passive interval of the step "location-request": a fix, on the main thread, after which it is removed. */
    CHECK(wait_line("I/DataTest: location-passive ok", 0, 30) >= 0);
    /* And of the step "location-for-others": a request of the passive provider has the phone find nothing for it, and hears what is found for another; and an app out of sight has next to nothing found. */
    CHECK(wait_line("I/DataTest: location-for-others-heard ok alone=0 ", 0, 120) >= 0);
    /* And the Geocoder's listener of the step "geocoder", with no provider: no addresses, on a thread that is not the main one. */
    CHECK(wait_line("I/DataTest: geocoder-listener ok", 0, 30) >= 0);
    CHECK(find_line("I/Geocoder: no geocode provider: the app's Google Play services have none, or none here", 0) >= 0);
    {
        int starts = 0, stops = 0, tries;
        for (tries = 0; tries < 40; tries++) {
            mg_location_standin_counts(&starts, &stops);
            if (starts >= 1 && stops >= starts) break;
            mg_sleep_ns(100000000ull);
        }
        CHECK(starts >= 1 && stops == starts);
        CHECK(find_line("location: on: the app may have it", 0) >= 0 && find_line("location: the phone's location is followed, every 1000 ms", 0) >= 0
              && find_line("location: no longer followed", 0) >= 0);
    }
    /*
     * The phone's sensors, asked for in the step "sensors": every sensor's first event in Android's units and signs, the
     * accelerometer's at the rate asked for, a flush of all, then the listener removed -- each of the stand-in's sensors
     * started (the accelerometer every 20 ms, SENSOR_DELAY_GAME) and none left running.
     */
    CHECK(wait_line("I/DataTest: sensors-events ok", 0, 60) >= 0);
    {
        int kind, tries, starts = 0, ms = 0;
        bool running = true;
        for (tries = 0; tries < 40 && running; tries++) {
            running = false;
            for (kind = MEGLER_SENSOR_ACCELEROMETER; kind <= MEGLER_SENSOR_BAROMETER; kind++) running |= mg_sensor_standin_running(kind);
            if (running) mg_sleep_ns(100000000ull);
        }
        CHECK(!running);
        mg_sensor_standin_counts(MEGLER_SENSOR_ACCELEROMETER, &starts, NULL, &ms);
        CHECK(starts >= 1 && ms == 20);
        for (kind = MEGLER_SENSOR_ACCELEROMETER; kind <= MEGLER_SENSOR_BAROMETER; kind++) {
            mg_sensor_standin_counts(kind, &starts, NULL, NULL);
            CHECK(starts >= 1);
        }
        CHECK(find_line("sensors: the device has 11: accelerometer, magnetic_field, orientation, gyroscope, light, pressure, proximity, gravity, ", 0) >= 0
              && find_line("sensors: accelerometer: Test Accelerometer by Megler Tests, of the accelerometer; 39.23 at most, in steps of 0.002394, 10000 us apart", 0) >= 0);
    }
    /* The broadcasts of the step "broadcast-explicit", once delivered: the relayed one, which names Target, reached Target alone. */
    CHECK(wait_line("I/DataTest: broadcast-relay ok relay=1 target=1 off=0 remote=0 here=1 registered=1", 0, 30) >= 0);
    /* The receiver of the step "receiver-made-late": made on the main thread, once the broadcast was given to it. */
    CHECK(wait_line("I/DataTest: receiver-made ok heard=1", 0, 30) >= 0);
    /* The service of the step "service-stop-thread", stopped from another thread: destroyed on the main thread, as on Android. */
    CHECK(wait_line("I/DataTest: service-stop ok main=1 elsewhere=0", 0, 30) >= 0);
    /* The service of the step "bound-service-lifetime": its stopSelf in onBind left it while bound; the unbind ended it. */
    CHECK(wait_line("I/DataTest: bound-service ok destroyed-while-bound=0 unbound=1 destroyed=1", 0, 30) >= 0);
    /* The step "service-bindings": onBind once for an intent, onUnbind, onRebind, a connection let go of at once, none made without
       BIND_AUTO_CREATE, a connection's executor -- each as Android's activity manager has it. */
    CHECK(wait_line("I/DataTest: service-bindings-lived ok", 0, 60) >= 0);
    /* The browser's Custom Tabs connection bound (step custom-tabs): Windows' browser's, Megler's, answering warmup and a new session. */
    CHECK(wait_line("I/DataTest: custom-tabs-bound ok com.android.browser/.CustomTabsService warmup=true session=true", 0, 30) >= 0);
    /* The app's own service registered over multicast DNS, found by a discovery of its type, resolved (step nsd: megler.Mdns). */
    CHECK(wait_line("I/DataTest: nsd-loop ok registered found type=_megtest._tcp. resolved port=4242 host=true", 0, 60) >= 0);
    /*
     * The step "thread-starts": its bench said, and the runtime's census of the threads Java started (every ten seconds with
     * the main thread's lines, mg_dvm_art.c), with the slowest start's steps and the HandlerThreads' run() to their looper.
     */
    CHECK(find_line("I/DataTest: thread-starts bench: 12 threads, start() to run() ", 0) >= 0);
    /* (What Megler's own runtime alone says -- this census, the lines of its DEX files, stubs and waits below -- is not
       looked for under ART: such a run had thirteen failures for good, and two real ones went unseen among them.) */
    if (!mg_artvm_routed()) {
        CHECK(wait_line(" started by Java in 10 s, from start() to run() ", 0, 30) >= 0);
        CHECK(find_line(" its runtime's record, ", 0) >= 0 && find_line(" HandlerThreads from run() to their looper's notify (what getLooper() waits for) ", 0) >= 0);
    }
    /* The service of the step "start-ids": a stop by its first start's id did not stop it, one by its latest did. */
    CHECK(wait_line("I/DataTest: start-ids ok early=false latest=true", 0, 30) >= 0);
    /* The step "install-kept": the installer session the first run left open, found again by the second, as Android keeps one. */
    if (g_script_count && !strcmp(g_script[0], "run:2")) {
        CHECK(find_line("I/DataTest: install-kept found session ", 0) >= 0);
        CHECK(find_line("I/Megler: install: open sessions of an earlier run found again, as Android keeps them: ", 0) >= 0 && find_line(" for com.example.kept", 0) >= 0);
        CHECK(find_line("900 for com.example.before", 0) >= 0);
    } else {
        CHECK(find_line("I/DataTest: install-kept made session ", 0) >= 0);
    }
    /* The service of the step "start-asked": it started itself again, and a stop by its first start's id kept that instance. */
    CHECK(wait_line("I/DataTest: start-asked ok first=false second=true made=1", 0, 30) >= 0);
    /* The service of the step "process-scope", in a process of another name: its own class scope, with that name and statics
       of its own. */
    CHECK(wait_line("I/DataTest: process-scope process=megler.test.data:elsewhere marker=0 loader=ServiceClassLoader application=true here=false", 0, 30) >= 0);
    /* Its scope has the APK's DEX files read for the app's own, not a copy (dvm/mg_dvm_apk.c; ART's, tools/android9-art/patch-art.py). */
    CHECK(find_line(mg_artvm_routed() ? "of the DEX files of /data/app/megler.test.data-1/base.apk were open already in this app: the same memory"
                                      : "of its DEX files are the ones read before, shared", 0) >= 0);
    /* (ART's own, of the step dex-opened-twice.) */
    if (mg_artvm_routed()) CHECK(find_line("of the DEX files of /data/data/megler.test.data/cache/twice.apk were open already in this app: the same memory", 0) >= 0);
    /* The base context of its Application has the package's LoadedApk in Android's field, this process's own (Alipay, report #350). */
    CHECK(wait_line("I/DataTest: process-base loader=true application=true resources=true thread=true attached=true", 0, 30) >= 0);
    /* Its loader is a PathClassLoader under the boot class path's, as Android's loader of a process is, read by reflection as
       Facebook Lite's shell reads it (megler.ServiceClassLoader): one dexElement, the APK's DexFile, which defines the process's
       own Twin for the loader; the app's library folder on its path; a parent the app put there asked for a class the process
       has not; and a DEX file the process opened for no loader in the process's scope (its ModuleProbe not there before, the
       loader's after, with the APK's Twin). Under ART its parent is the framework's own loader, the system's PathClassLoader,
       the platform's own libraries follow the APK, and no loader has the classes of a DEX file opened for none, as on Android. */
    if (mg_artvm_routed()) {
        int said = wait_line("I/DataTest: process-loader path=true parent=PathClassLoader elements=", 0, 30);
        CHECK(said >= 0 && strstr(line_at(said), " apk=true libraries=true defined=true above=true opened=false/false twin=none") != NULL);
    } else {
        CHECK(wait_line("I/DataTest: process-loader path=true parent=BootClassLoader elements=1 apk=true libraries=true defined=true above=true opened=false/true twin=app", 0, 30) >= 0);
    }
    /* A binder of another process throwing: the app's own kind of exception logged there and the call false with an empty reply,
       an IllegalStateException on to the caller, as Binder.execTransact has them (WeChat, reports #200 and #202). */
    CHECK(wait_line("I/DataTest: process-exception unknown=false/0 known=java.lang.IllegalStateException: elsewhere refuses", 0, 30) >= 0);
    CHECK(find_line("W/Binder: *** Uncaught remote exception!", 0) >= 0);
    if (!mg_artvm_routed()) CHECK(find_line("elsewhere.dex: opened by the code of scope", 0) >= 0);
    /* A thread of that process ending with an uncaught exception ends that process, as on Android, and the app goes on; the log
       names the process (megler.Processes.threadsOf): Facebook Lite's ":fbns" was "Google Play services' thread AppCreate". */
    CHECK(wait_line("E/Megler: process megler.test.data:elsewhere's thread ElsewhereEnds ended with an uncaught exception; its process ends with it, as on Android", 0, 30) >= 0);
    CHECK(wait_line(") ends: its thread ElsewhereEnds ended with an uncaught exception", 0, 30) >= 0);
    /*
     * Its DEX file, which the APK deflates, inflated into the data folder on the first run and viewed from there, not read into
     * memory; the second run finds it there and makes none (dvm/mg_dvm_apk.c).
     */
    if (!mg_artvm_routed())
        CHECK(find_line(g_script_count && !strcmp(g_script[0], "run:2") ? "1 inflated into the data folder's dex (0 of them now)"
                                                                         : "1 inflated into the data folder's dex (1 of them now)", 0) >= 0);
    /*
     * And a copy of it named the old way, with a hash of the APK's path, which the version in that path made anew at every
     * update of Megler: put there in the first run, removed when the second reads its DEX files.
     */
    if (!mg_artvm_routed()) {
        int at = find_line(" of its DEX files are views of files", 0);
        const char *line = at >= 0 ? line_at(at) : NULL, *dvm = line ? strstr(line, "dvm: ") : NULL, *colon = dvm ? strchr(dvm + 5, ':') : NULL;
        char base[64] = "", *stale;
        mg_stat st;
        int err = 0;
        if (dvm && colon && (size_t)(colon - dvm - 5) < sizeof(base)) memcpy(base, dvm + 5, (size_t)(colon - dvm - 5));
        CHECK(base[0] != 0);
        stale = mg_sprintf("%s/dex/%s-0badf00d-classes.dex-00000000-1", megler_data_dir(), base);
        if (g_script_count && !strcmp(g_script[0], "run:2")) {
            CHECK(!mg_path_stat(stale, &st, &err));
        } else {
            mg_file *f = mg_file_open(stale, MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, &err);
            CHECK(f != NULL);
            if (f) mg_file_close(f);
        }
        free(stale);
    }
    /* And its broadcast, an object of its process's class in it: this process's receiver has it as one of its own class. */
    CHECK(wait_line("I/DataTest: process-intent note=from elsewhere", 0, 30) >= 0);
    /* And a bundle in a reply of its binder, holding an object of its process's class: given this process's loader, the
       object is of this process's class (Bundle.setClassLoader, as WhatsApp reads Google Play services' TokenData). */
    CHECK(wait_line("I/DataTest: process-bundle note=in a bundle", 0, 30) >= 0);
    /* Descriptors in an object of the app's given to another of its processes: one duplicate each, which that process closes. */
    CHECK(wait_line("I/DataTest: process-descriptors word, end; word, end; word, end; word, end; word, end; word, end", 0, 60) >= 0);
    /*
     * And a file's lock between the two processes, which are class scopes of one virtual machine (the libcore overlay's
     * FileLockTable): the other's tryLock() answers null and its lock() waits, where the library's one table of locks threw
     * OverlappingFileLockException; within one process it still does. A lock lasts while its channel is open; shared locks
     * are held together.
     */
    CHECK(wait_line("I/DataTest: file-locks-across-scopes same=overlapping other=null waits=waiting then=granted back=null forgotten=null "
                    "closed=locked shared=locked exclusive=null", 0, 60) >= 0);
    /* The jobs of the step "job-scheduler", run: the one scheduled with its extra, the one given work with both pieces, in order. */
    CHECK(wait_line("I/DataTest: job 41 said=hello", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 42 work=one,two,", 0, 30) >= 0);
    /* And a service that is no JobService but gives its JobServiceEngine's binder, as AndroidX's JobIntentService: its work taken through the engine. */
    CHECK(wait_line("I/DataTest: job 43 work=three,four, through its engine", 0, 30) >= 0);
    /* The jobs of the step "job-content-trigger", held until their content changed and told what did: the two descendants
       told (once each, the other URI not); the one of a deadline, at it, with nothing its own changed; the one scheduled
       again from its run, at once with the change told during it; the one that asked for another run, with its change again. */
    CHECK(wait_line("I/DataTest: job 44 run=1 uris=[content://megler.test.data.jobs/watched/7, content://megler.test.data.jobs/watched/8] "
                    "authorities=[megler.test.data.jobs] deadline=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 45 run=1 uris=null authorities=null deadline=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 46 run=1 uris=[content://megler.test.data.jobs/again/1] authorities=[megler.test.data.jobs] deadline=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 46 run=2 uris=[content://megler.test.data.jobs/again/2] authorities=[megler.test.data.jobs] deadline=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 47 run=1 uris=[content://megler.test.data.jobs/failed] authorities=[megler.test.data.jobs] deadline=false", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: job 47 run=2 uris=[content://megler.test.data.jobs/failed] authorities=[megler.test.data.jobs] deadline=false", 0, 60) >= 0);
    /* The download of the step "downloads": done, its row and file with the server's five bytes, the cookie sent, its cursor's
       observer told. */
    CHECK(wait_line("I/DataTest: downloads ok status=200 bytes=5 body=hello cookie=true observed=true file=5", 0, 30) >= 0);
    /* The step "download-resume"'s (issue #83): its first try cut after six of ten bytes, the second asked for the rest by Range
       and If-Range, the file not under its name meanwhile and the six bytes beside it, the row waiting to retry between, the
       whole file at the end and no part left. */
    CHECK(wait_line("I/DataTest: download-resume ok status=200 body=megler-ok! range=bytes=6- if-range=\"v1\" early=false part=6 waited=true left=false", 0, 40) >= 0);
    /* The step "download-manager"'s, through DownloadManager (issue #40): complete, its header sent, its row as DownloadManager's
       columns say it (successful, no reason, nine bytes of nine, its title and the server's type, its file's URI and name), no
       failed one, its content URI reading the file, removed and in no query, the file kept where the app asked it put. */
    CHECK(wait_line("I/DataTest: download-manager ok status=8 reason=0 bytes=9/9 title=spawn.mpq type=application/x-mpq local=true name=true"
                    " header=true failed=0 content=true body=megler-dm mime=application/x-mpq removed=1 left=0 file=9", 0, 30) >= 0);
    /* The list of the step "list-row-click": its row, clickable itself, clicked by a tap. */
    CHECK(wait_line("I/DataTest: list-row-click rows=3 clicked=true", 0, 30) >= 0);
    /* The fragments the steps "list-fragment" and "fragment-saved-state" added in the activity's onCreate have their views
       once that onCreate has returned, as on Android, and not before: the lists of the ListFragments, and the saved state
       given to onCreateView. */
    CHECK(wait_line("I/DataTest: list-fragment-views ok", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: fragment-saved-state-view ok", 0, 30) >= 0);
    /* The step "visibility-aggregated": an ImageView's picture and a view's background hidden with their parent made GONE and
       taken out of the window, shown with it again, as Android's onVisibilityAggregated tells them. */
    CHECK(wait_line("I/DataTest: visibility-aggregated attached true true, gone false false, visible true true, removed false false", 0, 30) >= 0);
    /* And what a view hears of its own visibility and of that of those over it, in a window alone (the step "visibility-heard"). */
    CHECK(wait_line("I/DataTest: visibility-heard in no window [], attached [top+ in+ hidden~ under~], changed [hidden+ under+of hidden top- in-of top hidden-of top under-of top], out of it again []", 0, 30) >= 0);
    /* The step "visibility-scrap", as Android's: a row out of its list not shown; each row put back tells the list's rows they
       are shown; a row taken out and removed hears its detach alone and keeps its background visible; a row out while its list
       was shown again hears it once back; a row's own visibility changed while it is out says nothing. */
    CHECK(wait_line("I/DataTest: visibility-scrap attached=[a+ b+] out-shown=false put-back=[a+ a+ b+] dropped=[bx] b-background=true "
                    "missed=[a- a+] a-background=true own-while-out=[a+] removed=[a- ax]", 0, 30) >= 0);
    /* The step "attach-pairs": each view's onAttachedToWindow and onDetachedFromWindow in pairs, as on Android. A child added in its
       group's own onAttachedToWindow, as react-native-screens' ScreenStack adds its screens, attached once and after it (it was
       attached twice, issue #22); a sibling added in a child's, once; a sibling taken out in a child's onDetachedFromWindow, and the
       children after it detached all the same; a row taken out and put back hearing nothing, removed so its detach; a child in a
       transition attached until it ends; removeAllViews, a child moved between groups, and the whole taken out of the window. */
    CHECK(wait_line("I/DataTest: attach-pairs stack=[s+ c+] removed=[cx sx] again=[s+ c+] removed=[cx sx] sibling=[g+ a+ b+] "
                    "removes=[px qx rx ox] r-attached=false back=[o+ q+ r+] scrap=[] dropped=[wx] transition=[]true ended=[tx] "
                    "all=[2x 1x] moved=[mx m+] gone=[lx fx mx nx]", 0, 30) >= 0);
    /* The step "system-ui-same": a view's insets listener gives the window its system UI flags and its bars' appearance again
       as they are, as YouTube's full-screen controller does; over 30 frames the insets came a few times and the window was laid
       out a few times, not at every frame (ReVanced Extended's watch page was laid out 57 times a second). */
    CHECK(wait_line("I/DataTest: system-ui-same held", 0, 30) >= 0);
    /* The step "second-pass": a group that asks its child for layout from its own onLayout gets the second pass at once, and
       the window asks for no layout after it, as Android's leaves the requests made for that pass (it was laid out once more
       at the next frame). */
    CHECK(wait_line("I/DataTest: second-pass layouts=2 pending=false", 0, 30) >= 0);
    /* The step "asks-in-measure": a window's views are not in a layout while they are measured, as Android has it. YouTube's watch page, told that they are, asked for its next layout by a task after each: it was laid out
     * at every frame for as long as it was open, a sixth to a third of a BlackBerry Passport's main thread (0.1.0.84). */
    {
        const int at = wait_line("I/DataTest: asks-in-measure measured=", 0, 60);
        const char *n = at >= 0 ? strstr(line_at(at), " measured=") : NULL;
        CHECK(n && atoi(n + 10) >= 1 && atoi(n + 10) <= 4 && strstr(n, " as measured=false as laid out=true"));
        say("  %s", at >= 0 ? line_at(at) : "a view that asks for its layout as it is measured: nothing said");
    }
    /* The step "visible-rect-transformed": a leaf of 40 x 40 at 10,10 of a group at 20,30 scaled by a half and moved down 5 is
       seen at 25,40 to 45,60 of the outer group, through the group's transformation, as Android's getChildVisibleRect has it;
       its offset there, its local rectangle (its own size scaled), and a leaf outside the group not seen. */
    CHECK(wait_line("I/DataTest: visible-rect-transformed seen=true [25,40][45,60] offset=25,40 local=[0,0][20,20] away=false", 0, 30) >= 0);
    /* The view animation of the step "animation-listener": its listener told through the view's handler, after the frames that
       started and ended it, not inside its parent's dispatchDraw (Animation.fireStart; Telegram's settings ended the app). */
    CHECK(wait_line("I/DataTest: animation-listener heard=start end", 0, 30) >= 0);
    /* The screens of the step "animation-set", the old one leaving its stack as androidx's fragments and react-native-screens
       take one away: both sets' listeners heard the start and the end inside the drawing, as Android's AnimationSet tells them;
       the leaving view's own set told its end, the progress came to 1, the operation was completed, and the view is out of the
       stack and the window and not drawn again (AnimationSet.getTransformation; Discord's first screen stayed over its login). */
    CHECK(wait_line("I/DataTest: animation-set leaving outer=start-in-draw end-in-draw inner=end-in-draw progress=1.0 completed=true parent=null "
                    "attached=false drawn-after=0 entering=start-in-draw end-in-draw animation=null", 0, 30) >= 0);
    /* The views of the step "animation-end": 4PDA's tab, whose set's listener hears the end inside the drawing and, for the
       clearAnimation it calls there, once more after the frame, where it hides the tab; a set started again from its listener
       three times over; a faded-out view taken away by its listener before it is drawn whole; an animation that stays, its view
       told of its end all the same; one whose view left the window with its parent, nothing said (megler-w10m's issue 138). */
    CHECK(wait_line("I/DataTest: animation-end tab=end-in-draw end hidden=true rounds=3 whole=0 filled=start end kept lost=start gone", 0, 30) >= 0);
    /* The step "animation-frames": a fade under two groups whose lists a listener has recorded again in every frame. It took two
       steps in each, its parent's list recorded with theirs and again after them, and at its end was drawn whole before its
       listener was told (View.meglerRecordNow; the check above failed for it now and then). */
    CHECK(wait_line("I/DataTest: animation-frames steps in a frame: 1, drawn whole: 0, frames seen: true", 0, 30) >= 0);
    /* The views of the step "animation-removed", taken out of their group while their animations run: drawn to the end, attached
       and with no parent, and detached then; one added elsewhere meanwhile goes on there; one cleared is gone; one in a view
       transition out at its animation's end. */
    CHECK(wait_line("I/DataTest: animation-removed at=1 true true true out=start removed end detached drawn=true moved=start detached attached goes on "
                    "cleared=start end detached passing=start end detached parent=true false", 0, 30) >= 0);
    /* The view of the step "row-out", deep in a row its parent takes out and puts back, which asks to be drawn again meanwhile
       (it stayed as it was, for good); and the same with a page removed from the window and added again. */
    CHECK(wait_line("I/DataTest: row-out first=true back=true again=true attached", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: page-out first=true back=true again=true attached detached attached", 0, 30) >= 0);
    /* The child of the step "detached-animator", fading through View.animate() when it was taken from its list's scrap and removed
       (RecyclerView's layout taking a stale child): nothing heard inside the removal, so it was still in the scrap to be unscrapped
       (Spotify's carousel met null there), and its animation went on to its end, the listener told once, afterwards. */
    CHECK(wait_line("I/DataTest: detached-animator removed unscrapped heard=nothing attached-before=true after=false parent=null", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: detached-animator ended heard=end alpha=0.0 attached=false", 0, 30) >= 0);
    /* The one-shot listener of the step "observer-merged", on the observer a view had before it was in a window: run once, that
       observer dead by then, while a listener left in place heard several layouts. */
    CHECK(wait_line("I/DataTest: observer-merged runs=1 dead=true layouts=several", 0, 30) >= 0);
    /* The drop-down popup of the step "popup-measured-attached", measured after showAsDropDown returned, in its window. */
    CHECK(wait_line("I/DataTest: popup-measured-attached measured=true unattached=false showing=true", 0, 30) >= 0);
    /* The popup of the step "popup-on-screen", shown at the bottom right corner: moved back onto the screen. */
    CHECK(wait_line("I/DataTest: popup-on-screen within=true", 0, 30) >= 0);
    /* The drop-down of the step "popup-dropdown-fill", filling its parent with clipping off: the app's frame, from its corner. */
    CHECK(wait_line("I/DataTest: popup-dropdown-fill filled=true", 0, 30) >= 0);
    /* The DialogFragment of the step "dialog-fragment-view": its onCreateView found its dialog made, with a window. */
    CHECK(wait_line("I/DataTest: dialog-fragment-view created=true dialog=true", 0, 30) >= 0);
    /* The activity's own window has the activity's token as its views are attached (the step "window-token"'s other half). */
    CHECK(wait_line("I/DataTest: window-attached token=true activity's=true", 0, 30) >= 0);
    /* The PendingIntent the step "pending-intent-flags" sent: the one it asked for first, with the extras FLAG_UPDATE_CURRENT gave. */
    CHECK(wait_line("I/DataTest: pending-intent-sent ok v=3", 0, 30) >= 0);
    /* The alarms of the step "alarm-replace-cancel": the one set twice went off once, the cancelled one never, the repeating one
       three times, until it was cancelled. */
    CHECK(wait_line("I/DataTest: alarms ok moved=1 cancelled=0 repeated=3", 0, 30) >= 0);
    /* The listeners' alarms of the step "alarm-listeners", as Google Play services sets theirs: the one set twice went off once,
       the cancelled one never, those with an Executor and a WorkSource once each, the repeating one three times, each heard on
       the step's thread. And the wake lock of the step "wake-lock" let go when acquire's timeout was up. */
    CHECK(wait_line("I/DataTest: alarm-listeners-heard ok moved=1 cancelled=0 exact=1 window=1 repeated=3 on-its-thread=true", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: wake-lock-timed ok", 0, 60) >= 0);
    /* The message of the step "messenger-forwarded", sent through a binder that passed it on: received whole, with the uid. */
    CHECK(wait_line("I/DataTest: messenger-forwarded ok what=7 arg1=42 uid=true", 0, 30) >= 0);
    /* The receiver of the step "broadcast-handler", registered with a Handler: it heard on that Handler's thread. */
    CHECK(wait_line("I/DataTest: broadcast-on-handler ok thread=broadcast-handler", 0, 30) >= 0);
    /* The account the step "account-removed" added and removed: told as removed, with its name and type. */
    CHECK(wait_line("I/DataTest: account-removed-broadcast ok removed=removed by run ", 0, 30) >= 0);
    /* The stub the step "stub-said" called: its first call said, with the app's method that called it (megler-stubs.txt). */
    if (!mg_artvm_routed())
        CHECK(find_line("api: android/app/Activity.getContentScene()Landroid/transition/Scene; is a stub here (its signature alone), first called from megler/test/data/Main", 0) >= 0
              && find_line("api: android/os/Process.getStartUptimeMillis()J is a stub here", 0) < 0);
    else   /* (ART's are said with the ten seconds' lines, several on one: tools/android9-art/patch-art.py, stubsaid.) */
        CHECK(wait_line("android.app.Activity.getContentScene() <- megler.test.data.Main", 0, 30) >= 0 && find_line("of the framework's signatures called so far, each said once with who called it first", 0) >= 0);
    /* The sync the step "sync" asked for: on the adapter's own thread, with the provider's client, the account syncable. */
    CHECK(wait_line("I/DataTest: sync-performed ok thread=SyncAdapterThread-", 0, 30) >= 0);
    /* The sound the step "audio-track" and those after it started: each MediaPlayer played to its end, the SoundPool's sound played once loaded. */
    /* The step "audio-track"'s track, closed: the loudest sample it wrote (a 440 Hz sine of 8000 at 22050 Hz: 7999) and its
       stream (music) at its gain (the volume at its highest), as they came -- what tells an app's quiet sound from the mixer's
       (issue #99). */
    CHECK(wait_line("the loudest sample written 7999 of 32767; Android's stream 3, at a gain of 1.000", 0, 30) >= 0);
    /* (The step "audio-track-stop"'s: heard to the last frame written before the stop.) */
    CHECK(wait_line("audio: a Java track closed: 11013 frames written, 11013 played", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: media-player-done ok", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: media-player-ogg-done ok", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: media-player-ready-done ok", 0, 30) >= 0);
    CHECK(wait_line("I/DataTest: sound-pool-played ok", 0, 30) >= 0);
    /*
     * The step "text-to-speech": TextToSpeech bound Megler's engine on the stand-in's voices (mg_speech_standin.c), and all it
     * checked held -- the languages, the voices, an utterance heard for as long as its sound and its words' ranges, one stopped,
     * a WAV written -- and the voices' check answered. The last thing spoken, the WAV's, was made as this SSML: the voice's
     * language, the usual rate and twice the pitch (an octave, 12 semitones), and a mark before each word.
     */
    CHECK(wait_line("I/DataTest: tts-done ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: tts-check-data ok", 0, 30) >= 0);
    {
        char heard[4096];
        int speaks = mg_speech_standin_heard(heard, sizeof(heard));
        say("  speech: %d made, the last %s", speaks, heard);
        CHECK(speaks >= 3 && !strcmp(heard, "test-en|<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"en-US\">"
                                            "<prosody rate=\"1.00\" pitch=\"+12.0st\"><mark name=\"0\"/>Testing <mark name=\"1\"/>one <mark name=\"2\"/>two."
                                            "</prosody></speak>"));
    }
    /* The idle handlers of the step "idle-handler": the one that answered false ran once, the one that answered true again after it. */
    CHECK(wait_line("I/DataTest: idle-handler-done ok", 0, 30) >= 0);
    /* The asynchronous decoder of "codec-avc-async": every picture came to its callback, in display order, on its handler's thread. */
    CHECK(wait_line("I/DataTest: codec-avc-async-done ok", 0, 30) >= 0);
    /* "textureview-kept": a texture the listener kept and the app gave back is shown again without onSurfaceTextureAvailable,
       one not given back is replaced by a new one, said available (as Android's TextureView; TikTok Lite at a swipe, 0.1.0.917). */
    CHECK(wait_line("I/DataTest: textureview-kept-done ", 0, 90) >= 0 && find_line("I/DataTest: textureview-kept-done ok", 0) >= 0);
    {
        /* A thread that has never run Android code, as Megler's render thread, counts a picture's memory toward the next collection: more than the megabyte ART is told of
           at once, several times over. Under ART it asked for its JNIEnv, and the app ended (Google's, 0.1.0.995). */
        bool counted = false;
        mg_thread *t = mg_thread_start(count_native_memory, &counted, 0, "host-counts");
        if (t) mg_thread_join(t);
        CHECK(counted);
    }
    /* "codec-gl": the first picture and a canvas' frame through the memory, the others as their hardware buffers (SurfaceTexture.updateTexImage). */
    CHECK(find_line("java: a SurfaceTexture's frame of ", 0) >= 0);
    CHECK(count_lines(" as its decoder's hardware buffer, not copied (updateTexImage)") >= 2);
    CHECK(count_lines("could NOT be put on its OpenGL ES texture") == 0);
    /* "codec-at-its-time": a picture released with a time is on the SurfaceView then, not as it was released. */
    CHECK(wait_line("I/DataTest: codec-at-its-time-done ", 0, 90) >= 0 && find_line("I/DataTest: codec-at-its-time-done ok", 0) >= 0);
    CHECK(wait_line("I/DataTest: codec-forgotten-done ", 0, 90) >= 0 && find_line("I/DataTest: codec-forgotten-done ok", 0) >= 0);
    /* The window's insets, when its views are first laid out, say the frame they are relative to: the screen, which the window fills. */
    {
        int frame = wait_line("I/DataTest: insets-frame ", 0, 30), fw = 0, fh = 0;
        CHECK(frame >= 0 && sscanf(strstr(line_at(frame), "insets-frame ") + 13, "%dx%d", &fw, &fh) == 2 && fw > 0 && fh > 0);
        if (frame >= 0) say("  %s", strstr(line_at(frame), "insets-frame "));
    }
    /*
     * The time zone the app has is the one the shell named before the start (megler_set_timezone, below): in the first run a zone with
     * summer time, whose winter's noon by Greenwich is 13:00 and whose summer's is 14:00; in the second a name no tzdata has, which is
     * GMT and a line in the log, and breaks nothing.
     */
    CHECK(find_line(run == 2 && want == 2 ? "I/DataTest: timezone is GMT winter=2023-01-15 12:00 +0000 summer=2023-07-15 12:00 +0000"
                                           : "I/DataTest: timezone is Europe/Berlin winter=2023-01-15 13:00 +0100 summer=2023-07-15 14:00 +0200", 0) >= 0);
    if (run == 2 && want == 2) CHECK(find_line("java: the phone's time zone is given as \"Nowhere/At_All\", which the Android root's tzdata does not have", 0) >= 0);
    /* And the language and region are the ones named before the start (megler_set_locale, below): English (United States) in the first run, Russian (Russia) in the second. */
    CHECK(find_line(run == 2 && want == 2 ? "I/DataTest: locale is ru-RU network=ru sim=ru config=ru-RU" : "I/DataTest: locale is en-US network=us sim=us config=en-US", 0) >= 0);
    /* The step audio-route told the shell each change of where a call's sound goes: the earpiece, the loudspeaker, and back. */
    CHECK(find_line("java: the app's sound goes to the earpiece, for a call", 0) >= 0);
    CHECK(find_line("java: the app's sound goes to the loudspeaker, for a call on speaker", 0) >= 0);
    CHECK(find_line("java: the app's sound goes where it always does", 0) >= 0);
    /* A popup list that wraps its content has room for all its rows, inside what the list and the popup's background keep clear. */
    expect_line("I/DataTest: popup ok rows=3", &at, 30);
    /* A platform DialogFragment's dialog, made by its onCreateDialog, shows over the activity and goes with dismiss(). */
    expect_line("I/DataTest: dialog-fragment ok", &at, 30);
    /* The decor's content moved into a view of the app's own, which takes its place in the decor: laid out and shown, no cast to the decor's parameters. */
    expect_line("I/DataTest: decor-reparent ok", &at, 30);
    /* An alert with a message taller than the screen fits on it, its button wholly there to be pressed. */
    expect_line("I/DataTest: dialog-tall ok", &at, 30);
    expect_line("I/DataTest: typed-without-flag ok", &at, 30);
    /* A SurfaceView is drawn again for each surface made on it, so that the second has a place too. */
    expect_line("I/DataTest: surface-anew ok", &at, 30);
    /* A dialog without a window title is told "at most" for its height and never "exactly" (megler.DecorView.makeContent, as
       Android's screen_simple): a content that measures its parts with its own height spec, as Telegram's alert, has them
       one under the other inside the window. And the activity's content still fills its window. */
    expect_line("I/DataTest: dialog-wrap ok", &at, 30);
    /* A panel window's root view draws on the window's frame, hardware accelerated, and a SurfaceView straight in that root on
       one that does not say so (megler.ViewRoot.ScreenCanvas): where a WebView in a window of its own is drawn by its functor. */
    expect_line("I/DataTest: panel-root ok", &at, 30);
    /* A SurfaceView with an onDraw of its own: its surface's frame under what it draws, and over it where the surface is on top. */
    expect_line("I/DataTest: surface-own-draw ok", &at, 30);
    /* The mouse from view to view: the pointer's shape each asks for, a line of the shell's for each change (Pointing.java). */
    {
        const char *want = " 1002 1000 1008 1000 1002 1008 1004 1003 1007 1000 0 1002 1008 1000 1013 1000";
        char heard[256] = "";
        int i = at, shape;
        expect_line("I/DataTest: pointer-shapes over true true refused refused refused refused refused true true true true", &at, 30);
        while ((i = find_line("shell: pointer ", i + 1)) >= 0 && i < at) {
            const char *p = strstr(line_at(i), "shell: pointer ");
            if (p && sscanf(p, "shell: pointer %d", &shape) == 1 && strlen(heard) < sizeof(heard) - 12) sprintf(heard + strlen(heard), " %d", shape);
        }
        g_checks++;
        if (strcmp(heard, want)) { g_failed++; say("  FAIL: the mouse's pointer was%s, not%s", heard, want); }
    }
    /* Children that come, go and are hidden in a group that animates that (LayoutTransition): what is heard, seen and where they stand meanwhile. */
    expect_line("I/DataTest: layout-transition-runs ok", &at, 30);
    /* A window that takes no focus is not touch-modal (megler.ViewRoot.dispatchTouch): a touch outside it goes to the activity under it. */
    expect_line("I/DataTest: quiet-popup-touch ok", &at, 30);
    /* And its parameters given to the window manager again from its own layout ask for no other layout (megler.ViewRoot.setLayoutParams). */
    expect_line("I/DataTest: quiet-popup-layout ok", &at, 30);
    /* A music app's screen reaches its own playback service (android.media.browse.MediaBrowser, MediaBrowsing.java). */
    CHECK(wait_line("I/DataTest: media-browser ok", 0, 60) >= 0);
    /* What a window and a surface show, copied for the app (android.view.PixelCopy, Copies.java). */
    CHECK(wait_line("I/DataTest: pixel-copy ok", 0, 60) >= 0);
    CHECK(wait_line("I/DataTest: animations-run ok", 0, 60) >= 0);
    CHECK(wait_line("I/DataTest: states-seen ok", 0, 60) >= 0);
    /* A dialog's and a popup's shadows on the screen, there while they are and gone with them (Shadows.java, the step "shadows"). */
    CHECK(wait_line("I/DataTest: window-shadow ok", 0, 90) >= 0);
    /* And what is behind a dialog, a dialog over a dialog and a sheet from the bottom is dimmed as much as on Android (Dims.java). */
    CHECK(wait_line("I/DataTest: window-dim ok", 0, 90) >= 0);
    /* The keys that move the focus in a window, the touch mode, and who has it when what had it is gone (Focus.java). */
    CHECK(wait_line("I/DataTest: focus-keys ok", 0, 90) >= 0);
    /* The keyboard's actions in a field, the Enter among them that its app hears as a key, and an error said beside it (Fields.java). */
    CHECK(wait_line("I/DataTest: field-actions ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: service-ended-its-process ok", 0, 60) >= 0);
    CHECK(wait_line("I/DataTest: process-for-a-busy-app-made ok", 0, 60) >= 0);
    CHECK(wait_line("I/DataTest: view-root-impl-there ok", 0, 60) >= 0);
    CHECK(wait_line("I/DataTest: instrumentation-answered ok", 0, 60) >= 0);
    /* What the keyboard types to and when it comes and goes with a window (Keyboards.java); a view that takes no text hears what is typed here as keys. */
    /* (Minutes away on a loaded machine, behind all that is posted before it.) */
    if (wait_line("I/DataTest: keyboard-states typing", 0, 400) >= 0) {
        megler_text_commit("aB");
        megler_text_key(MEGLER_TEXT_BACKSPACE);
        megler_text_commit("c");
        megler_text_key(MEGLER_TEXT_ENTER);
    }
    CHECK(wait_line("I/DataTest: keyboard-states ok", 0, 90) >= 0);
    /* A finger on a button, on one in what scrolls and on one that takes the focus: when it is pressed and clicked, and the ripple it sends (Presses.java). */
    CHECK(wait_line("I/DataTest: finger-presses ok", 0, 90) >= 0);
    /* The keys in a list and in a grid: the row they select, how far that scrolls, and what Enter does with it (ListKeys.java). */
    CHECK(wait_line("I/DataTest: list-keys ok", 0, 90) >= 0);
    /* A list dragged by a finger, and what scrolls together with the view it is in (Nested.java). */
    CHECK(wait_line("I/DataTest: list-drag ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: nested-scroll ok", 0, 90) >= 0);
    /* What is posted to views before there is a window, and while a layout is asked for, is run once they are laid out (Posted.java). */
    CHECK(wait_line("I/DataTest: posted-in-time ok", 0, 90) >= 0);
    /* A frame held back by an OnPreDrawListener (megler.ViewRoot.heldBack). */
    CHECK(wait_line("I/DataTest: frame-held ok", 0, 90) >= 0);
    /* Scroll bars that come with a view and with a scroll and go by themselves, and a line of text that runs through its view (Edges.java). */
    CHECK(wait_line("I/DataTest: edges-alive ok", 0, 90) >= 0);
    /* The menu a long press brings, of a view, of a list's row and of a text under a mouse (Menus.java). */
    CHECK(wait_line("I/DataTest: context-menus ok", 0, 90) >= 0);
    /* The children of a group animated in their turns, and a list that travels to a row far off (Turns.java). */
    CHECK(wait_line("I/DataTest: turns-taken ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: bars-alive ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: alerts-asked ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: dropped-down ok", 0, 90) >= 0);
    /* The widgets of Android's first years -- SlidingDrawer (Winamp, report #357), Gallery, ZoomControls, AnalogClock, AdapterViewFlipper -- and the lists by cursors (Olds.java). */
    CHECK(wait_line("I/DataTest: old-widgets ok", 0, 90) >= 0);
    CHECK(find_line("DataTest: what a terrible failure, with its cause", 0) >= 0 && find_line("java.lang.IllegalStateException: the cause of it", 0) >= 0);
    CHECK(wait_line("I/DataTest: windows-come ok", 0, 120) >= 0);
    /* A view that changed all over asks for a corner to be drawn again (Comings.asked). */
    CHECK(wait_line("I/DataTest: part-asked ok", 0, 90) >= 0);
    /* What is told later and elsewhere: how the phone is held, what is done to files, what a provider answers (Heard.java). */
    CHECK(wait_line("I/DataTest: heard-of ok", 0, 90) >= 0);
    /* A screen another covers: its window hidden, its views attached all the while (Covers.java; Activity.meglerStop). */
    CHECK(wait_line("I/DataTest: covered-screen ok", 0, 90) >= 0);
    /* What an activity is told of its stages, one made again on the way with its state saved (Heed.Stages). */
    CHECK(wait_line("I/DataTest: activity-stages ok", 0, 90) >= 0);
    /* And what it asks for in its onCreate, which nobody need be asked about, is answered once it has been laid out, as from Android's dialog. */
    CHECK(wait_line("I/DataTest: permission-answered ok", 0, 10) >= 0);
    /* The flags of the system UI: those of all the window's views that are seen, given before the window is there too, and who is told of them (Heed.systemUi). */
    CHECK(wait_line("I/DataTest: system-ui-flags ok", 0, 90) >= 0);
    /* The sound's focus among an app's own players; and what Android tells one at once as it begins to listen: the heat, the bars, a key, the phone (Heed.focus, first). */
    CHECK(wait_line("I/DataTest: audio-focus ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: told-at-once ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: transitions ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: animated-picture-plays ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: tones ok", 0, 90) >= 0);
    CHECK(wait_line("I/DataTest: equalizer-panel ok", 0, 90) >= 0);
    /* The action bar of a plain activity, with a view of the app's own, an item that opens into one, a list and tabs; and the options menu of a window without one. */
    CHECK(wait_line("I/DataTest: action-bars ok", 0, 90) >= 0);
    /* 40 ms and 250 ms at 44.1 kHz, all of each heard; at nine tenths of the most there is, by one sine. */
    CHECK(find_line("audio: a Java track closed: 1764 frames written, 1764 played", 0) >= 0);
    CHECK(find_line("audio: a Java track closed: 11025 frames written, 11025 played", 0) >= 0);
    CHECK(find_line("the loudest sample written 29489 of 32767", 0) >= 0 || find_line("the loudest sample written 29490 of 32767", 0) >= 0);
    /* A player of before Android 5: a RemoteControlClient and a receiver for the buttons, which are a media session's since (Players.java). */
    CHECK(wait_line("I/DataTest: old-player ok", 0, 90) >= 0);
    notifications_shown(run);
    /* And the battery an app reads is the core's (mg_battery_read): a full one on mains when nothing was set, in the second run the one set before it. */
    CHECK(find_line(run == 2 && want == 2 ? "I/DataTest: battery is level=37/100 status=3 plugged=0 health=2 voltage=3712 temperature=301 present=true technology=Li-poly charge=1105000 capacity=37 charging=false"
                                           : "I/DataTest: battery is level=100/100 status=5 plugged=1 health=2 voltage=4200 temperature=250 present=true technology=Li-ion capacity=100 charging=true",
                    0) >= 0);
    battery_changes(run == 2 && want == 2);
    phone_events();
    network_changes();
    audio_output_changes();
    media_volume_changes();
    bars_and_insets();
    media_session_keys();
    system_requests();
    links_requests();
    app_results(&at);
    app_link(&at);
    importance_out_of_sight(&at);
    jobs_of_a_resting_phone(&at);
    /*
     * The second run has the flags trace-net, trace-exceptions and trace-stacks on (tools/build-tests.sh puts them in its
     * data folder): the network steps' connections are said with where to and how they ended, the names looked up with their
     * addresses, the exceptions the steps throw and catch with their messages, and five seconds in, every thread's stack, the
     * main thread's among them, and the network steps' threads as they end; and with trace-calls-android.media.session.PlaybackState,
     * the calls the playback-state step makes of that class and its nested ones, with what they return.
     */
    if (run == 2 && want == 2) {
        CHECK(find_line("network: TCP to [0:0:0:0:0:ffff:7f00:1]:", 0) >= 0 && find_line("network: the name 127.0.0.1: 1 addresses, the first 127.0.0.1", 0) >= 0);
        /* And what went over a connection, said when the app closes it: the TLS client of "tls-loopback" sent a handshake record first (16 03). */
        if (find_line("I/DataTest: tls-is conscrypt", 0) >= 0)
            CHECK(find_line(" ms (the app learnt it by ", 0) >= 0);
            CHECK(find_line(": closed by the app after ", 0) >= 0 && find_line(" calls (first 1603", 0) >= 0 && find_line(": the first bytes sent, ", 0) >= 0 &&
                  find_line(": the first bytes received, ", 0) >= 0);
        CHECK(find_line("dvm: thrown on thread ", 0) >= 0 && find_line("android/database/sqlite/SQLiteConstraintException: UNIQUE constraint failed", 0) >= 0);
        /* dex-code-out: the app's DEX file viewed without its code, its methods run from copies of their code items (mg_dvm_dex.c). */
        CHECK(find_line("dvm: DEX files are viewed without their code", 0) >= 0);
        /* trace-cpu: the processor the app had, every five seconds, and its busiest threads. */
        CHECK(find_line("cpu: every five seconds", 0) >= 0 && find_line("of the phone's ", 0) >= 0 && find_line("threads that ran guest code, the most: ", 0) >= 0);
        /* trace-native-stacks: every ten seconds a round; on a host where threads are stopped by signals (this one) it says at its start that it does
           not look (a round could come after the run is over). */
        CHECK((find_line("stacks: native round", 0) >= 0 && find_line("stacks: native thread 1 ", 0) >= 0) || find_line("stacks: native threads are not looked at", 0) >= 0);
        /* trace-profile: the busiest threads sampled; on a host where threads are stopped by signals (this one) it says it does not. */
        CHECK(find_line("profile: sampling the busiest threads", 0) >= 0 || find_line("profile: threads are not sampled on this host", 0) >= 0);
        CHECK(find_line("stacks: round 1, ", 0) >= 0 && find_line("\"main\"", find_line("stacks: round 1, ", 0)) >= 0 && find_line("stacks:   ", 0) >= 0
              && find_line("stacks: thread ", 0) >= 0 && find_line("\" ends, ", 0) >= 0);
        CHECK(find_line("calls: every call of a method of a class whose name starts with android/media/session/PlaybackState is said", 0) >= 0
              && find_line("android/media/session/PlaybackState$CustomAction$Builder.<init>(Ljava/lang/String;Ljava/lang/CharSequence;I)V", 0) >= 0
              && find_line("android/media/session/PlaybackState$Builder.build returns android/media/session/PlaybackState", 0) >= 0
              && find_line("android/media/session/PlaybackState.writeToParcel returns", 0) >= 0);
        /* And with trace-calls-within-android.media.session.PlaybackState, the calls its methods make of other classes: the Parcel's writes
           of writeToParcel, which no prefix of trace-calls names. */
        CHECK(find_line("calls: every call made inside a method of a class whose name starts with android/media/session/PlaybackState is said", 0) >= 0
              && find_line(": android/os/Parcel.writeLong(J)V", find_line("android/media/session/PlaybackState.writeToParcel(Landroid/os/Parcel;I)V", 0)) >= 0);
        /* An int argument is said too: the state the step sets, STATE_PLAYING (3). */
        CHECK(find_line("PlaybackState$Builder.setState(IJFJ)Landroid/media/session/PlaybackState$Builder; 3", 0) >= 0
              || find_line("PlaybackState$Builder.setState(IJFJ)Landroid/media/session/PlaybackState$Builder; (compiled) 3", 0) >= 0);
        /* And a byte[], given and returned, with trace-calls-megler.test.data.Bytes: its length, its first bytes in hex and as text
           (the step trace-bytes), as an answer Google Play services' DroidGuard keeps to itself was seen. */
        CHECK(find_line("megler/test/data/Bytes.echo([B)[B [B of 6: 6d65676c6572 \"megler\"", 0) >= 0
              || find_line("megler/test/data/Bytes.echo([B)[B (compiled) [B of 6: 6d65676c6572 \"megler\"", 0) >= 0);
        CHECK(find_line("megler/test/data/Bytes.echo returns [B of 6: 6d65676c6572 \"megler\"", 0) >= 0);
        /* trace-files-libjavacore: the files libcore's own native code opens for the app's Java, each with the path and what the
           open gave (bionic/mg_libc_io.c, file_said) -- as openat, the system call libc.so's open makes through __openat. */
        CHECK(find_line("files: libjavacore.so+0x", 0) >= 0 && find_line(" openat(\"/", find_line("files: libjavacore.so+0x", 0)) >= 0);
    }
    /* The core's own word that it is its SQLite, on its files. */
    CHECK(find_line("sqlite: SQLite 3.", 0) >= 0);
    /* An empty list of decoders is the answer, not a gap: the codecs step asked, and nothing said the class was missing. */
    CHECK(find_line("megler/MediaCodecNative is not there yet", 0) < 0);
    /*
     * The main thread standing in Object.wait: F12 makes the app wait 8 s on a lock another thread notifies then (stuckMain), and after
     * 5 s the main thread's sampler says its stack, the app's method in it, with what it waits on (mg_dvm_stuck_say). TikTok Lite's
     * screen stayed black on a Lumia 650 with its main thread in Object.wait, and nothing said where (package 619).
     */
    megler_key(142, true);
    megler_key(142, false);
    expect_line("I/DataTest: stuck-main ok", &at, 60);
    if (!mg_artvm_routed())
        CHECK(find_line("stuck: the main thread has stood ", 0) >= 0 && find_line("in wait() of a java/lang/Object", 0) >= 0
              && find_line("stuck:   megler/test/data/Main.stuckMain line ", 0) >= 0);
    else
        CHECK(find_line("stuck: the main thread has stood in a wait for ", 0) >= 0 && find_line("thread \"main\" (WAITING)", 0) >= 0
              && find_line("at megler.test.data.Main.stuckMain(", 0) >= 0 && find_line("stuck: thread \"stuck-releaser\" (TIMED_WAITING", 0) >= 0);
    /* And not its looper's wait for the next message, which is the main thread with nothing to do (looper_idle). */
    CHECK(find_line("in wait() of a android/os/MessageQueue", 0) < 0);
    /*
     * Every thread said at once when asked while the app runs (megler_say_stacks: the shell's flag ui-stacks-<n>), here while
     * stuckHolder holds its monitor 6 s and the main thread waits to enter it: the main thread's wait with the holder's number,
     * and the holder's stack, then the native round. TikTok Lite stood still at a swipe eight minutes in (0.1.0.916), when
     * trace-stacks had said its lines long before and nothing said where its threads were.
     */
    mg_sleep_ns(1500000000ull);
    megler_say_stacks();
    if (mg_artvm_routed()) {
        /* (ART says its threads' stacks itself, for a SIGQUIT, once the native round is said.) */
        int first = wait_line("stacks: native round now", 0, 30), head = wait_line("stacks: ART's threads now (SIGQUIT)", first < 0 ? 0 : first, 30);
        CHECK(first >= 0 && head > first);
        CHECK(wait_line("at megler.test.data.Main.stuckHolder(", head < 0 ? 0 : head, 30) >= 0);
    } else {
        int head = wait_line("stacks: every Java thread now (asked for while the app runs)", 0, 30), m;
        CHECK(head >= 0);
        CHECK(wait_line("stacks: native round now", head, 30) >= 0); /* (After the last of them: each is a line of its own, and they take a while.) */
        for (m = find_line(" to enter the monitor of a java/lang/Object (", head); m >= 0 && !strstr(line_at(m), "stacks: thread "); m = find_line(" to enter the monitor of a java/lang/Object (", m + 1)) {}
        CHECK(m >= 0 && strstr(line_at(m), "\"main\", waiting ") != NULL);
        CHECK(find_line("stacks:   megler/test/data/Main.stuckHolder line ", head) >= 0);
    }
    /*
     * The main thread's profile says what its waits were on, every 10 s (mg_java.c, hot_waits_say): the looper's, and the 8 s
     * of stuckMain's (looked for once the holder's step is over: said at the end of its 10 s), by the class of the object and
     * the method that waits. Facebook's main thread was 21% in Object.wait while its feed was flung (0.1.0.877), and nothing
     * said on what.
     */
    CHECK(find_line(mg_artvm_routed() ? "waiting in android.os.MessageQueue.nativePollOnce from android.os.MessageQueue.next (its looper's wait for a message)"
                                      : "waiting on a android/os/MessageQueue in wait() from android/os/MessageQueue.next (its looper's wait for a message)", 0) >= 0);
    /* Then a monitor another thread holds for 6 s while it sleeps: the report says the holder's stack as well as the main
       thread's. Smash Hit's said only the holder's number (0.1.0.681). */
    expect_line("I/DataTest: stuck-holder ok", &at, 60);
    if (!mg_artvm_routed()) {
        CHECK(find_line("waiting on a java/lang/Object in wait() from megler/test/data/Main.stuckMain", 0) >= 0);
        CHECK(find_line("and 1 holder of the monitors waited for:", 0) >= 0 && find_line("stuck: thread ", 0) >= 0
              && find_line("stuck:   megler/test/data/Main.stuckHolder line ", 0) >= 0);
    } else {
        int who = find_line("thread \"main\" (BLOCKED, to enter the monitor of a java.lang.Object ", 0);
        CHECK(who >= 0 && strstr(line_at(who), "that \"stuck-holder\" holds)") != NULL);
        CHECK(find_line("stuck: thread \"stuck-holder\" (TIMED_WAITING", 0) >= 0);
    }
    /* An Instrumentation of the app's own put in ActivityThread.mInstrumentation (F10, Main.replacedInstrumentation): it is asked
       for the next activity started, makes one of another class for a name of no class, and is called at each step of that
       one's life before the activity is, as TikTok Lite's "mini" app has its own make the activities of a feature module it
       does not have yet (the field was not there: NoSuchFieldException, 0.1.0.699). */
    megler_key(140, true);
    megler_key(140, false);
    expect_line("I/DataTest: instrumentation-replaced ok", &at, 30);
    /* A translucent activity over the app's (F11, Main$Clear): the one below paused, not stopped, its window still there. TikTok
       Lite's consent dialog, translucent, left the screen black behind it (package 619). */
    megler_key(141, true);
    megler_key(141, false);
    expect_line("I/DataTest: translucent-over ok", &at, 30);
    /* Android 14's Credential Manager asking credential providers for a passkey (F9, Main.credentialProviders), as Megler's
       asks Google Play services' hosted in the app (megler.Credentials): the app's own provider bound by the manager's
       binding alone, and asked only by the capabilities its manifest declares (the other, of Google's ID tokens, not at
       all); its one entry opened at once and its screen's assertion the app's answer, Back there the user's cancel, two
       entries a list whose second is chosen, a password alone "no credential". Google's sign-in in Play Store asked for the
       account's passkey and heard "no credential" from a manager with no provider (0.1.0.953). */
    megler_key(139, true);
    megler_key(139, false);
    expect_line("I/DataTest: credential-providers ok", &at, 60);
    CHECK(find_line("I/Credentials: a passkey request for example.com of megler.test.data: asks .Main$Passkeys", 0) >= 0);
    CHECK(find_line("I/Credentials: a passkey request for example.com of megler.test.data: 2 entries from 1 providers: someone1@example.com (", 0) >= 0);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/DataTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    settle();
    write_picture(run == 1 ? "data-1" : "data-2");
    back_and_end("I/DataTest: onDestroy", &at);
    say_app_lines("/DataTest: ");
    return g_failed;
}

/* --------------------------------------------------------------------- gc */

/*
 * `gc`: the collector as an app meets it (core/tests/app/gc). References cleared and enqueued, finalizers run once and an
 * object they bring back kept, far more made than the heap holds with what is kept checked, four threads allocating at once,
 * bitmaps freed through their finalizers. The app runs with the collector's poison on (mg_tests_java_run): an object freed
 * while still in use would read as 0xDB.
 */
static int run_gc(void)
{
    static const char *const steps[] = { "weak", "soft", "phantom", "finalize", "resurrect", "churn", "threads", "many-threads", "kept", "pressure", "handles", "bitmaps", "lowered" };
    int at = -1, i, tries, weak_most = -1, released = 0;
    char text[120];
    u64 collections = 0, pause_ns = 0, live;
    uint64_t bitmap_bytes = 0;
    uint32_t bitmaps = 0;
    expect_line("I/GcTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        if (!strcmp(steps[i], "kept")) {
            /* The slots C keeps objects in grow in number while native calls end on four threads, each of which looks whether one holds a handle of its own. */
            static mg_jobj *slots[4000];
            static void *between[MG_COUNT(slots)];
            expect_line("I/GcTest: kept begins", &at, 120);
            for (tries = 0; mg_artvm_routed() && tries < (int)MG_COUNT(slots); tries++) {
                size_t n;
                mg_dvm_add_root(&slots[tries]);
                /* (Memory of the size a list of them would be in, taken and zeroed at once, and a block that a list made longer cannot grow over: one that was
                   let go of while a thread still read it is read as nothing.) */
                between[tries] = malloc(40);
                for (n = 0; n < 4; n++) free(calloc((size_t)tries + 1 + n * 64, sizeof(void *)));
                if (tries % 8 == 7) mg_sleep_ns(200000);
            }
            for (tries = 0; tries < (int)MG_COUNT(slots); tries++) free(between[tries]);
        }
        bool stays = false;
        if (!strcmp(steps[i], "lowered")) {
            /*
             * The addresses are few: under ART the heap, clamped at its limit, 192 MB, keeps 128 of them at the main thread's
             * next look. Then a block of malloc finds no room, and it gives what it may do without of those as well: this
             * thread waits for that look, and is told that there is room.
             */
            bool room, low = false;
            int k;
            expect_line("I/GcTest: lowered ready", &at, 120);
            /* (The step pressure's pictures may have taken all the addresses there are before they were collected, as qemu lays the process out: the heap gave for them, to 96 MB or twice
               what it held then.) */
            for (k = 0; k < g_nlines; k++) low = low || (strstr(g_lines[k], "art: the heap's growth limit lowered from 192 MB to ") && strstr(g_lines[k], "(a picture found no room"));
            if (mg_artvm_routed() && !low) {
                mg_artvm_heap_low("few addresses, says the test");
                /* (To 128 MB, or twice what it holds where that is more: four busy threads had it hold 58 to 80 MB.) */
                expect_line("(few addresses, says the test; its footprint", &at, 60);
            }
            room = mg_g_malloc_no_room(17u << 10);
            if (mg_artvm_routed()) {
                CHECK(room);
                /*
                 * And others find none, each given a reserve of addresses until there is none left. The heap keeps twice what it holds, 96 MB at the least, or where that leaves
                 * nothing to give (what four busy threads have it hold differs from run to run) 24 MB more than it holds, 64 at the least.
                 */
                for (tries = 0; tries < 8 && mg_host_reserve_held(NULL); tries++) CHECK(mg_g_malloc_no_room(17u << 10));
                CHECK(!mg_host_reserve_held(NULL));
                (void)mg_g_malloc_no_room(17u << 10);
                /* (Lowered already, for the pictures, and holding little, it has nothing to give, and says so.) */
                k = wait_line("I/GcTest: lowered ok: ", at, 600);
                stays = low && k >= 0 && strstr(line_at(k), "lowered ok: it stays ");
                if (!stays) expect_line("(a block of the app's malloc found no room; its footprint", &at, 60);
            }
        }
        snprintf(text, sizeof(text), "I/GcTest: %s ok%s", steps[i], !mg_artvm_routed() || strcmp(steps[i], "lowered") ? "" : stays ? ": it stays " : ": from ");
        expect_line(text, &at, 600);
    }
    snprintf(text, sizeof(text), "I/GcTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 120);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/GcTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    /* The app finishes itself. */
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0);
    /* The collector ran, the heap is a fraction of what was made, and the dropped bitmaps' pixels went with their finalizers. */
    mg_dvm_gc_totals(&collections, &pause_ns);
    live = mg_dvm_live_bytes();
    mg_java_gfx_stats(&bitmap_bytes, &bitmaps);
    say("  %u collections, %.0f ms in all; %u MB live at the end; %u bitmaps (%u KB) left of the 40 dropped and the app's own", (unsigned)collections,
        (double)pause_ns / 1e6, (unsigned)(live >> 20), (unsigned)bitmaps, (unsigned)(bitmap_bytes >> 10));
    CHECK(collections >= 5);
    CHECK(live < (64u << 20));
    CHECK(bitmaps < 20);
    /*
     * Under ART (tools/android9-art-app.sh gc): the bridge's handles swept as they grew, the weak global references they
     * hold far below ART's 51200 though the step handles kept 60000 strings alive, and the unused ones let go of.
     */
    for (i = 0; i < g_nlines; i++) {
        const char *p = strstr(g_lines[i], "art: handles swept");
        int d, f, r, st, all, weak;
        if (!p || !(p = strstr(p, "): ")) || sscanf(p, "): %d let go of, %d freed (objects collected), %d unused strings and arrays freed; %d of %d strong, %d weak",
                                                       &d, &f, &r, &st, &all, &weak) != 6) continue;
        if (weak > weak_most) weak_most = weak;
        released += r;
    }
    if (weak_most >= 0) {
        say("  ART's handles: at most %d weak global references in the lines said, %d unused strings and arrays let go of", weak_most, released);
        CHECK(weak_most < 30000);
        /* (A string a native is handed has a handle of the call's own, with no weak reference: there is nothing then to let go of. The flag art-handles-all:
           every one has a handle that is kept, as they had.) */
        CHECK(released > 0 || weak_most < 2000);
    }
    say_app_lines("/GcTest: ");
    return g_failed;
}

/* ------------------------------------------------------------------ jit */

/*
 * `jit`: ART's JIT as an app meets it (core/tests/app/jit; docs/ART-PLAN.md, milestone 6; run under ART by
 * tools/android9-art-app.sh jit). Methods made hot until the JIT compiles them, their answers the interpreter's; null, an
 * index out of bounds and a stack too deep thrown from compiled code -- null from a call, a field read and written and an
 * array's length, each with ART's message for its instruction, and a stack too deep twice and on a thread of its own size
 * (ART's implicit checks: the fault of the compiled code's own access, its handler's), and ART's own run-tests 122-npe (each
 * kind of instruction's NullPointerException, its line) and 018-stack-overflow; a class loaded after a method was
 * compiled seen by it; four threads at once; the compiled rounds faster than the first;
 * string constants given as others by the flags string-swap-<old>=<new> where its data folder has them, and Build as its
 * props.txt and sdk-<N> say (the step swap); a micro-benchmark said (bench).
 */
/* Whether the data folder's flags have `name`. */
static bool jit_flag(const char *name)
{
    char *path = mg_sprintf("%s/flags/%s", megler_data_dir(), name);
    mg_stat st;
    bool there = mg_path_stat(path, &st, NULL);
    free(path);
    return there;
}

/* The value of the data folder's props.txt line that starts with `prefix` ("ro.product.model="), into `value`; false: none. */
static bool jit_prop(const char *prefix, char *value, size_t n)
{
    char *path = mg_sprintf("%s/props.txt", megler_data_dir());
    size_t size = 0;
    char *text = (char *)mg_file_read_all(path, &size), *p;
    bool found = false;
    free(path);
    if (!text) return false;
    for (p = text; p && *p; p = strchr(p, '\n') ? strchr(p, '\n') + 1 : NULL)
        if (!strncmp(p, prefix, strlen(prefix))) {
            size_t k = 0;
            p += strlen(prefix);
            while (p[k] && p[k] != '\n' && p[k] != '\r' && k + 1 < n) k++;
            memcpy(value, p, k);
            value[k] = 0;
            found = true;
            break;
        }
    free(text);
    return found;
}

static int run_jit(void)
{
    static const char *const steps[] = { "ints", "longs", "doubles", "calls", "strings", "osr", "osr-floats", "null", "null-kinds", "bounds",
                                         "stack", "stack-thread", "art-122-npe", "art-018-soe", "throw", "deopt", "threads",
                                         "speed", "swap", "hot", "bench" };
    int at = -1, i, tries;
    char text[240];
    expect_line("I/JitTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/JitTest: %s ok", steps[i]);
        expect_line(text, &at, 900);
    }
    snprintf(text, sizeof(text), "I/JitTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 120);
    {
        /*
         * The step swap's string constants: given as others where the data folder's flags say so -- in the interpreter,
         * the JIT's code and code compiled ahead of time alike, which the step checks are the same -- themselves otherwise;
         * the log says each swap once. And Build as the app's profile says: props.txt's model, the flag sdk-<N>'s level.
         */
        const bool before = jit_flag("string-swap-megler-swap-before=megler-swap-after"), late = jit_flag("string-swap-megler-swap-late=megler-swap-later");
        char model[80] = "Pixel";
        int sdk;
        snprintf(text, sizeof(text), "I/JitTest: swap: %s %s ", before ? "megler-swap-after" : "megler-swap-before", late ? "megler-swap-later" : "megler-swap-late");
        CHECK(find_line(text, 0) >= 0);
        CHECK(count_lines("strings: a string the flag string-swap-megler-swap-before=megler-swap-after names was given as \"megler-swap-after\"") == (before ? 1 : 0));
        CHECK(count_lines("strings: a string the flag string-swap-megler-swap-late=megler-swap-later names was given as \"megler-swap-later\"") == (late ? 1 : 0));
        jit_prop("ro.product.model=", model, sizeof(model));
        for (sdk = 99; sdk >= 16; sdk--) {
            snprintf(text, sizeof(text), "sdk-%d", sdk);
            if (jit_flag(text)) break;
        }
        snprintf(text, sizeof(text), "I/JitTest: build: %s %d ", model, sdk >= 16 ? sdk : 34);
        CHECK(find_line(text, 0) >= 0);
        if (find_line(text, 0) < 0) say("  (expected \"%s\")", text);
    }
    if (mg_artvm_routed()) {
        /*
         * The step hot: the main thread about 3 s each running in Hot.spin, blocked entering the monitor of a Hot$Gate the
         * thread hot-holder holds, in Hot.blocked, and waiting on a Hot$Bell in Hot.waits -- each found by ART's sampler of the
         * main thread (patch-art.py "hotsampler"; artvm/mg_artvm.c, mg_artvm_hot_start) in its lines' places for a share of
         * their samples that comes, over all the lines, to half a second's worth or more of the 300 its 10 ms make in 3 s; and
         * Megler's own sampler's line, which under ART said "outside Java 100%", not said.
         */
        static const char *const places[] = {
            "% runnable in megler.test.jit.Hot.spin from megler.test.jit.Hot.run",
            "% blocked in megler.test.jit.Hot.blocked to enter the monitor of a megler.test.jit.Hot$Gate from megler.test.jit.Hot.run, held by thread ",
            "% waiting in java.lang.Object.wait on a megler.test.jit.Hot$Bell from megler.test.jit.Hot.waits",
        };
        double seen[MG_COUNT(places)] = { 0 };
        bool holder = false;
        int k, lines = 0;
        CHECK(find_line("hot: the main thread is sampled by ART every ", 0) >= 0);
        CHECK(find_line("hot: the main thread, ", 0) < 0);
        /* (And what it did up to the app's first frame is said once, as that has come: the start's samples alone.) */
        i = find_line("hot: the app's first frame has come: what its main thread did until then", 0);
        CHECK(i >= 0 && find_line("hot: the app's first frame has come: ", i + 1) < 0);
        if (i >= 0) {
            const int at = find_line("hot: the main thread (ART), ", i);
            unsigned n = 0, s = 0;
            CHECK(at > i && at < i + 40 && sscanf(strstr(g_lines[at], "hot: the main thread (ART), "), "hot: the main thread (ART), %u samples in %u s:", &n, &s) == 2);
            /* (The two are said by threads of their own, in either order.) */
            CHECK(n > 0 && find_line("cpu: startup: the first frame ", 0) >= 0);
            say("  the start: %u samples in %u s", n, s);
        }
        for (i = 0; i < g_nlines; i++) {
            const char *l = g_lines[i], *p = strstr(l, "hot: the main thread (ART), ");
            unsigned n;
            if (!p || !strstr(p, ", where it was:") || sscanf(p, "hot: the main thread (ART), %u samples", &n) != 1) continue;
            lines++;
            for (k = 0; k < (int)MG_COUNT(places); k++) {
                const char *q = strstr(p, places[k]), *d;
                unsigned share = 0, mul = 1;
                if (!q) continue;
                for (d = q; d > p && d[-1] >= '0' && d[-1] <= '9'; d--, mul *= 10) share += (unsigned)(d[-1] - '0') * mul;
                seen[k] += (double)n * share / 100.0;
                if (k == 1 && strstr(q, "\"hot-holder\"")) holder = true;
            }
        }
        say("  ART's sampler of the main thread: %d lines of places; about %.0f samples running in Hot.spin, %.0f blocked in "
            "Hot.blocked%s, %.0f waiting in Hot.waits", lines, seen[0], seen[1], holder ? " (held by hot-holder)" : "", seen[2]);
        for (k = 0; k < (int)MG_COUNT(places); k++) CHECK(seen[k] >= 50.0);
        CHECK(holder);
        if (g_failed) for (i = 0; i < g_nlines; i++) if (strstr(g_lines[i], "hot: the main thread")) say("  %s", g_lines[i]);
    }
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/JitTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0);
    say_app_lines("/JitTest: ");
    return g_failed;
}

/* ------------------------------------------------------------------ crash */

/*
 * `crash early`: the app's Application throws in its onCreate, before the main loop, whose Looper says the trace of what it lets through: an exception with a
 * trace of twenty thousand frames, its cause a StackOverflowError. The app ends for it and not for a fault of the layer's own over so many frames, the shell is
 * told where it was thrown, and the log has the frames, the first and the last of so many (megler.Thrown). Megler's own runtime says those it recorded as the
 * exception was made, not those an app set after.
 */
static int run_crash_early(void)
{
    const bool art = mg_artvm_routed();
    int at = -1, tries;
    expect_line("I/CrashTest: application onCreate, about to throw", &at, 120);
    for (tries = 0; tries < 6000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == -1);
    say("  the app's end, as the shell is told it: %s", g_reason);
    CHECK(strstr(g_reason, "java.lang.IllegalStateException: thrown in the application's onCreate, caused by java.lang.StackOverflowError") &&
          strstr(g_reason, "(in megler.test.crash.App.level0)"));
    CHECK(find_line("java: the main thread ended with java.lang.IllegalStateException: thrown in the application's onCreate", 0) >= 0);
    CHECK(find_line("  at megler.test.crash.App.deeper(App.java:", 0) >= 0 && find_line("Caused by: java.lang.StackOverflowError", 0) >= 0);
    if (art) {
        CHECK(find_line("  at megler.test.crash.App.level0(App.java:1)", 0) >= 0 && find_line("  at megler.test.crash.App.level59(App.java:60)", 0) >= 0);
        CHECK(find_line("  ... 19920 frames of 20000 not said", 0) >= 0 && find_line("level60(", 0) < 0);
        CHECK(find_line("  at megler.test.crash.App.level19999(App.java:20000)", 0) >= 0);
    } else {
        CHECK(find_line("  at megler.test.crash.App.onCreate(App.java:", 0) >= 0);
    }
    CHECK(find_line("I/CrashTest: first onCreate", 0) < 0);
    return g_failed;
}

/*
 * `crash handled`, `crash reported`: the app has a handler of uncaught exceptions of its own (App's comment), which gets the main thread's as on Android, once its
 * frames are in the log. One goes back into the main loop and ends the app later with an exit of its own, which is what the shell is told; one exits at once, and
 * the shell is told of the exception.
 */
static int run_crash_handled(bool reported)
{
    int at = -1, tries;
    expect_line("java: the main thread ended with java.lang.IllegalStateException: thrown in the application's onCreate", &at, 120);
    if (reported) {
        expect_line("I/CrashTest: handler reports thrown in the application's onCreate", &at, 60);
    } else {
        expect_line("I/CrashTest: handler has thrown in the application's onCreate of main, main true, platform's true", &at, 60);
        expect_line("the app's handler of uncaught exceptions goes back into the main loop: the app goes on", &at, 60);
        expect_line("I/CrashTest: a message after it", &at, 60);
        expect_line("I/CrashTest: the loop ended of another", &at, 60);
    }
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    say("  the app's end, as the shell is told it: %d, %s", (int)g_status, g_reason);
    if (reported) {
        CHECK(g_exited && g_status == -1 && strstr(g_reason, "nothing caught java.lang.IllegalStateException: thrown in the application's onCreate (in megler.test.crash.App.onCreate)"));
        CHECK(!strcmp(megler_last_error(), g_reason));
    } else {
        CHECK(g_exited && g_status == 5 && !g_reason[0]);
    }
    return g_failed;
}

/*
 * `crash`: an activity whose onCreate throws and nothing catches it. The app ends, as it would on Android; what is
 * checked is that the shell is told why in one sentence, the same one in on_exit's reason and in megler_last_error.
 */
static int run_crash(void)
{
    int at = -1, tries;
    expect_line("I/CrashTest: first onCreate", &at, 120);
    /* The app is written for Android 6: a row of no fixed width leaves its weighted, widthless children what they asked for, the rule Android keeps for apps that old. */
    expect_line("I/CrashTest: row unlimited=140:40+100 exact=200:100+100", &at, 30);
    /*
     * First starts Gate for a result from its first onResume: its window waits for the result, as on Android, so it hears no
     * focus before it (the original showed it at once, and it lost a focus it was never given when Gate covered it).
     */
    expect_line("I/CrashTest: gate onCreate", &at, 60);
    /* Gate recreates itself once (Activity.recreate, AppRunner.recreate): stopped as one being made again, then the same
       component again with the state it saved, which still gives First its result. */
    expect_line("I/CrashTest: gate stop changing=true", &at, 60);
    /* (Gate is started through an alias, GateAlias: recreated, the alias's target is made again, and the alias stays its
       component, as on Android -- Play Store's main activity, started through its launcher's alias, was looked for by the
       alias's name and the app ended, package 570.) */
    expect_line("I/CrashTest: gate recreated state=7 component=megler.test.crash.GateAlias", &at, 60);
    expect_line("I/CrashTest: first order resume,result:7:-1,resume,focus:true,", &at, 60);
    /* Gate, finished, is stopped and destroyed only once First is back and drawn and the main thread is idle, as on Android:
       work its onPause posted as it finished ran before, and found it not destroyed (Pyaterochka's sign-in saved its result
       so, and lost it when the layer destroyed the activity in the same message). */
    {
        int work = find_line("I/CrashTest: gate work after finish destroyed=false", 0), after = work;
        CHECK(work >= 0);
        if (work >= 0) expect_line("I/CrashTest: gate onDestroy finishing", &after, 30);
    }
    /*
     * FLAG_ACTIVITY_CLEAR_TOP as Android has it, First found by its class though started through an alias: with the flag
     * alone, Top goes and so does First, and a new First is made; with FLAG_ACTIVITY_SINGLE_TOP as well, Top goes and the
     * second First stays and hears onNewIntent. No onActivityResult that nothing asked for (the original gave one).
     */
    expect_line("I/CrashTest: top onCreate standard", &at, 60);
    /* Who started an activity for a result, which its result goes to, is its caller (getCallingActivity, getCallingPackage);
       one started without a result has none, as on Android, where the layer named whoever started it -- and the app is
       who launched it, either way (Android 14's getLaunchedFromPackage and getLaunchedFromUid). */
    CHECK(find_line("I/CrashTest: gate caller=megler.test.crash.First package=megler.test.crash", 0) >= 0);
    /* (Waited for: Top says it just after its onCreate, which the line above waited for -- found at once, it was missed
       once by a moment under qemu, the line the next in the log.) */
    CHECK(wait_line("I/CrashTest: top caller=null package=null launched=megler.test.crash uid=mine", 0, 30) >= 0);
    expect_line("I/CrashTest: first onCreate again creations=2", &at, 60);
    expect_line("I/CrashTest: top onCreate single", &at, 60);
    expect_line("I/CrashTest: first onNewIntent third creations=2", &at, 60);
    const int new_intent = at;
    /*
     * Instagram's way in. First starts Trampoline and finishes: Trampoline is the task's root, the lowest activity not
     * finishing (the layer said the root was one started by none). It starts Main twice with CLEAR_TOP and SINGLE_TOP; Main,
     * not the root, finishes in onCreate, and is never started: not after its onCreate, and not by the second start, which
     * passes over a finishing one (the layer brought it back, onRestart and onStart, and Instagram failed for the state its
     * onCreate never made).
     */
    expect_line("I/CrashTest: trampoline onCreate root=true", &at, 60);
    expect_line("I/CrashTest: main onCreate root=false", &at, 60);
    /*
     * Activity.finishAffinity: Trampoline starts Away, of an affinity of its own, which starts AwayTop, of the same, which
     * finishes their affinity. Both go together, AwayTop finishing at once, and Away is not resumed on the way down, as on
     * Android; Trampoline, of the package's affinity, stays and comes back. The layer finished them one by one, each the top
     * in its turn, and resumed the one under each first: Messenger's main activity, resumed so under its first-run screen,
     * asked for that screen again (0.1.0.673).
     */
    expect_line("I/CrashTest: away onResume 1 finishing=false", &at, 60);
    expect_line("I/CrashTest: away-top finishAffinity finishing=true", &at, 60);
    expect_line("I/CrashTest: trampoline back after the affinity went", &at, 60);
    CHECK(find_line("I/CrashTest: away onResume 2", 0) < 0 && find_line("I/CrashTest: away-top onDestroy", 0) >= 0);
    /*
     * An activity of launch mode singleTask started again by the one above it, with no flag: the one on the stack is
     * brought back (onNewIntent; onRestart first when it had been stopped, which depends on how soon Over asks) and the one
     * above goes, as on Android; the layer made a second one (Viber's RegistrationActivity, four in one session, 0.1.0.699).
     */
    expect_line("I/CrashTest: hub onCreate creations=1", &at, 60);
    expect_line("I/CrashTest: over onCreate", &at, 60);
    expect_line("I/CrashTest: hub onNewIntent again creations=1", &at, 60);
    CHECK(find_line("I/CrashTest: over onDestroy finishing=true", 0) >= 0 && find_line("I/CrashTest: hub onCreate creations=2", 0) < 0);
    expect_line("I/CrashTest: second onCreate, about to throw", &at, 60);
    CHECK(find_line("I/CrashTest: main onStart", 0) < 0 && find_line("I/CrashTest: main onRestart", 0) < 0);
    /* (The second First stayed through SINGLE_TOP, and goes only when it finishes itself for Trampoline.) */
    CHECK(find_line("I/CrashTest: first onDestroy null", 0) >= 0 && find_line("I/CrashTest: top onDestroy standard", 0) >= 0 &&
          find_line("I/CrashTest: top onDestroy single", 0) >= 0 && find_line("I/CrashTest: first onDestroy again", 0) > new_intent);
    CHECK(find_line("I/CrashTest: first unexpected result", 0) < 0);
    /*
     * Who started each (Activity.getReferrer), as Android says it: the system for the first First, started for the tap on the
     * app's tile (megler.AppRunner.SHELL_REFERRER); the app for the activities it started, Gate made again as well, and while
     * the second First hears its new intent; what the second First gave the activities it started (onProvideReferrer, their
     * Intent.EXTRA_REFERRER); and the name Trampoline gave Away (Intent.EXTRA_REFERRER_NAME). It was null for every one.
     */
    CHECK(find_line("I/CrashTest: first referrer android-app://android", 0) >= 0);
    CHECK(count_lines("I/CrashTest: gate referrer android-app://megler.test.crash") == 2 && count_lines("I/CrashTest: gate referrer ") == 2);
    CHECK(find_line("I/CrashTest: top referrer standard android-app://megler.test.crash", 0) >= 0);
    CHECK(find_line("I/CrashTest: first referrer again android-app://megler.test.crash", 0) >= 0);
    CHECK(find_line("I/CrashTest: top referrer single https://megler.test/first-again", 0) >= 0);
    CHECK(find_line("I/CrashTest: first onNewIntent referrer android-app://megler.test.crash", 0) >= 0);
    CHECK(find_line("I/CrashTest: away referrer android-app://megler.test.crash.trampoline", 0) >= 0);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == -1);
    say("  the app's end, as the shell is told it: %s", g_reason);
    CHECK(strstr(g_reason, "java.lang.IllegalStateException: thrown in onCreate") && strstr(g_reason, "(in megler.test.crash.Second.onCreate)"));
    /* Of its causes the innermost is named, cut short, and the one in between is not: the sentence fits a dialog whatever the app threw. */
    CHECK(strstr(g_reason, "thrown in onCreate, caused by java.io.IOException: the innermost cause, which says what went wrong, at length: xxx") && strstr(g_reason, "xxx... (in megler.test"));
    CHECK(!strstr(g_reason, "a cause in between") && !strchr(g_reason, '\n') && strlen(g_reason) < 440);
    CHECK(!strcmp(megler_last_error(), g_reason));
    /* The framework's own word for it, as Android's log has it, and the stack. */
    CHECK(find_line("E/Looper: uncaught exception on main", 0) >= 0 && find_line("\tat megler.test.crash.Second.onCreate(Second.java:", 0) >= 0);
    CHECK(find_line("java: the main thread ended with java.lang.IllegalStateException: thrown in onCreate", 0) >= 0);
    return g_failed;
}

/* --------------------------------------------------------------------- gl */

/* The swaps of window surfaces so far. */
static u64 gl_swaps(void)
{
    mg_java_gl_stats st;
    mg_java_gl_get_stats(&st);
    return (u64)st.swaps;
}

/* Whether the GL threads have swapped since there were `before` swaps: waited for, ten seconds at the most. */
static bool gl_swapped_since(u64 before)
{
    int tries;
    for (tries = 0; tries < 1000 && gl_swaps() == before && running(); tries++) mg_sleep_ns(10000000ull);
    return gl_swaps() > before;
}

/*
 * `gl`: OpenGL ES from Java (core/tests/app/gl), with the stand-in that draws (mg_gl_standin.c) where ANGLE would be. A
 * GLSurfaceView's renderer on the layer's GL thread -- its calls in Android's order, sixty frames a second at most, none
 * when not asked for in RENDERMODE_WHEN_DIRTY and one when asked, an event queued to it, a fixed size, a pause and a
 * resume that bring a new context, a pause and a resume with the context kept, and a surface refused at a resume, which
 * loses the context; EGL14 on a pbuffer; EGL10 and GL10 on a SurfaceView of the app's own thread; EGL10 on a TextureView, in
 * a configuration of several samples. And the picture: the frames under the views, where the views left holes, the label and
 * the TextureView over the GL view.
 */
static int run_gl(void)
{
    int at = -1, said = -1, changed, line, gl[4], label[4], egl[4], tex[4], tries;
    long ms = -1;
    char text[200];
    mg_java_gl_stats st0, st1;
    memset(gl, 0, sizeof(gl));
    memset(label, 0, sizeof(label));
    memset(egl, 0, sizeof(egl));
    memset(tex, 0, sizeof(tex));
    expect_line("I/GlTest: onCreate", &at, 120);
    /* The version the device says it offers is what a context can be made of (the stand-in has OpenGL ES 3). */
    expect_line("I/GlTest: device gles=3.0 req=0x30000", &at, 30);
    /* EGL14 on a pbuffer, on a thread of the app's: how an app asks the GPU's name. */
    CHECK(wait_line("I/GlTest: egl14 pbuffer made=true egl=1.4 pixel=255,0,128 width=16 version=2 current=true released=true max-texture=4096 error=0", 0, 120) >= 0);
    /* The app's display, made here for the first time, without ANGLE's structured buffers for uniform blocks (a Direct3D buffer
       for each range bound) and without its contexts lost on a GL_OUT_OF_MEMORY (Android's drivers lose none for it; Chrome's
       ANGLE ran every context it made on the one lost: ndk/mg_egl.c, k_app_features_off). */
    CHECK(!strcmp(mg_gl_standin_app_features_off(), "allowTranslateUniformBlockToStructuredBuffer loseContextOnOutOfMemory"));
    /* (And ANGLE's translated shaders kept with its programs, on without a flag: no context translates a shader again --
       angle/0009-d3d-shader-cache.patch loads them over Direct3D 11; the flag no-shader-cache turns it off.) */
    CHECK(!strcmp(mg_gl_standin_app_features_on(), "cacheCompiledShader"));
    CHECK(find_line("egl: asking ANGLE for a display as Direct3D 11, without its allowTranslateUniformBlockToStructuredBuffer and "
                    "loseContextOnOutOfMemory", 0) >= 0);
    /* (The app logs the strings just after that line, on the same thread: waited for too, not looked for at once. The stand-in
       names five extensions, GL_ANGLE_get_tex_level_parameter among them, which the core asks of an EGL image's texture; the app is told
       two more, GL_KHR_texture_compression_astc_ldr and GL_OES_compressed_ETC1_RGB8_texture, whose textures the core decodes:
       ndk/mg_gltex.c.) */
    CHECK(wait_line("I/GlTest: egl14 strings vendor=Megler renderer=stand-in for OpenGL ES version=OpenGL ES 2.0 (stand-in) extensions=7", 0, 30) >= 0);
    /* And an encoder's surface drawn on with it: white, red, green and blue as light as they are in a film (BT.601), at the times the app gave them. */
    CHECK(wait_line("I/GlTest: egl14 encoder made=true width=64 light=235,82,144,41, times=0,40000,80000,120000,", 0, 60) >= 0);
    /* The renderer, on the GL thread with its context current: created, changed, drawn, in that order. */
    expect_line("I/GlTest: created 1 thread=GLThread ", &at, 120);
    CHECK(strstr(line_at(at), "current=true version=2 config=8/16") != NULL);
    expect_line("I/GlTest: strings vendor=Megler renderer=stand-in for OpenGL ES version=OpenGL ES 2.0 (stand-in) extensions=7 gl10=Megler", &at, 30);
    expect_line("I/GlTest: program linked=1 position=0 color=0 log=stand-in: program", &at, 30);
    /* GLUtils as Android's: an ALPHA_8 bitmap up as GL_ALPHA bytes, the app's unpack alignment of 4 kept. */
    expect_line("I/GlTest: glutils alpha8 format=0x1906 type=0x1401 error=0 align=4", &at, 30);
    /*
     * A SurfaceTexture consumed with OpenGL ES: updateTexImage puts the newest frame drawn through its Surface on the external
     * texture, rows top first, its alpha kept -- a half cleared to nothing is nothing there, not black -- and the next frame
     * after it; the transform is Android's for such a buffer. updateTexImage did nothing: WebRTC's pictures black (issue #88),
     * KMPlayer's video under a subtitles' texture of Flutter's that read opaque black (issue #77).
     */
    expect_line("I/GlTest: surfacetexture top=0,0,0,0 bottom=0,0,255,255 second=255,0,0,255 matrix=1,-1,1 error=0", &at, 30);
    CHECK(find_line("java: a SurfaceTexture's frame of 4x4 is on its OpenGL ES texture", 0) >= 0);
    expect_line("I/GlTest: changed ", &at, 30);
    expect_line("I/GlTest: first frame on GLThread", &at, 30);
    CHECK(strstr(line_at(at), "error=0") != NULL);
    line = wait_line("I/GlTest: layout ", 0, 60);
    CHECK(line >= 0 && rect_in(line_at(line), "gl", gl) && rect_in(line_at(line), "label", label) && rect_in(line_at(line), "egl", egl)
          && rect_in(line_at(line), "texture", tex) && tex[2] == 48 && tex[3] == 32);
    snprintf(text, sizeof(text), "I/GlTest: changed %dx%d on GLThread", gl[2], gl[3]);
    CHECK(find_line(text, 0) >= 0);
    /* RENDERMODE_CONTINUOUSLY, paced as a swap interval of 1 paces it: thirty frames take half a second at least. */
    line = wait_line("I/GlTest: continuous 30 frames in ", 0, 120);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), " in ") + 4, "%ld", &ms) == 1 && ms >= 480);
    say("  thirty frames drawn continuously took %ld ms", ms);
    /*
     * The pacing itself, on times made up. A surface's first swap waits for nothing, and one 5 ms after it waits its sixtieth
     * of a second out. Frames of 60 ms wait for nothing at all: every second one of them waited a whole period more, being
     * later than the tenth of a second a surface is owed (Asphalt Nitro at 15 frames a second on a Lumia 950 XL). And after
     * one late frame the quick ones wait for nothing until what it was late by is made up: the fourth of them here.
     */
    {
        const u64 period = 16666667ull, a_ms = 1000000ull;
        u64 due = 0, now = 1000 * a_ms, waited = 0;
        int k;
        CHECK(mg_java_gl_pace(&due, now) == 0);
        now += 5 * a_ms;
        CHECK(mg_java_gl_pace(&due, now) == period - 5 * a_ms);
        now = due;
        for (k = 0; k < 20; k++) {
            now += 60 * a_ms;
            waited += mg_java_gl_pace(&due, now);
        }
        CHECK(waited == 0 && due == now);
        now += 60 * a_ms;
        waited += mg_java_gl_pace(&due, now);
        for (k = 0; k < 3; k++) {
            now += 5 * a_ms;
            waited += mg_java_gl_pace(&due, now);
        }
        CHECK(waited == 0);
        now += 5 * a_ms;
        CHECK(mg_java_gl_pace(&due, now) == 5 * period - 80 * a_ms);
    }
    /* RENDERMODE_WHEN_DIRTY: nothing drawn while nothing asks, one frame for one requestRender. An event on the GL thread. */
    expect_line("I/GlTest: when-dirty idle frames=0", &at, 60);
    expect_line("I/GlTest: request-render frames=1", &at, 60);
    expect_line("I/GlTest: event on GLThread ", &at, 60);
    CHECK(strstr(line_at(at), "current=true vendor=Megler") != NULL);
    /*
     * EGL10 and GL10 from the app's own thread on the bottom SurfaceView: a 565 configuration found by exact match, a version-1
     * context -- of OpenGL ES 1 where EGL makes it, as ANGLE does, with the configuration of the surface (ndk/mg_egl.c), and
     * of 2, said, where it does not (the stand-in in the readback run).
     */
    line = wait_line("I/GlTest: egl10 configs=12 exact565=true made=true surface=", 0, 60);
    snprintf(text, sizeof(text), "surface=%dx%d egl=1.4", egl[2], egl[3]);
    CHECK(line >= 0 && strstr(line_at(line), text));
    line = wait_line("I/GlTest: egl10 swapped 5 ok=true error=12288", 0, 60);
    CHECK(line >= 0);
    if (line >= 0) say("  %s", strstr(line_at(line), "egl10 swapped"));
    if (GL.refuse) {
        CHECK(line >= 0 && strstr(line_at(line), "gl=OpenGL ES 2.0 (stand-in)"));
        CHECK(find_line("java: this OpenGL ES has no version 1", 0) >= 0);
    } else {
        CHECK(line >= 0 && strstr(line_at(line), "gl=OpenGL ES-CM 1.1 (stand-in)"));
        CHECK(find_line("java: this OpenGL ES has no version 1", 0) < 0);
        CHECK(find_line("egl: OpenGL ES 1: its contexts are made with the configuration of their window surface", 0) >= 0);
    }
    /*
     * EGL10 on the TextureView, asking for two samples a pixel at least, as Telegram does for its first page's picture: there
     * is such a configuration, as on every phone (there was none, and the page was without it), and one who asks for no
     * samples is still given one without first.
     */
    CHECK(wait_line("I/GlTest: texture configs=1 samples=4/1 unasked=0/0", 0, 60) >= 0);
    line = wait_line("I/GlTest: texture round 1 made=true swapped=true size=48x32 then 48x32 error=12288", 0, 60);
    CHECK(line >= 0);
    /* Its frames stay on the graphics processor where the shell keeps such pictures, as native code's do; else each is read back. */
    if (GL.refuse) CHECK(AT.frames == 0 && AT.drawn == 0);
    else CHECK(AT.frames >= 2 && find_line("java: the OpenGL ES frames Java draws for a TextureView stay on the graphics processor", 0) >= 0);
    settle();
    write_picture("gl-1");
    /*
     * Who composed the window: the shell, from the surfaces' frames by their shared handles and the views as `present` showed
     * them, nothing read back -- or, when it said no ("readback"), the core, from frames read back and the views' memory.
     */
    say("  the window composed by %s: %d frames handed to the shell, %d places told, %d pictures composed there", GL.refuse ? "the core" : "the shell",
        (int)GL.frames, (int)GL.places, (int)GL.composed);
    if (GL.refuse) CHECK(find_line("java: the shell did not take an OpenGL ES frame", 0) >= 0 && GL.composed == 0);
    else if (GL.windows) {
        say("  each surface on a window of the shell's: %d given, %d given up, %d calls about one that is not there", (int)GL.made, (int)GL.gone, (int)GL.wrong);
        CHECK(find_line("java: the app draws with EGL on a view: its frames go into a window of their own", 0) >= 0 && GL.frames > 0 && GL.places > 0 && GL.composed > 0);
        CHECK(GL.made >= 2 && GL.gone < GL.made && GL.wrong == 0);
    } else CHECK(find_line("java: the app draws with EGL on a view: from now on its window is composed by the shell", 0) >= 0 && GL.frames > 0 && GL.places > 0 && GL.composed > 0);
    /* The views over the frames: the GL view's blue, the action bar's shadow on its first rows, the triangle's yellow at its centroid, the label over it, the
       EGL10 view's green. */
    CHECK(pixel(gl[0] + 4, gl[1] + 8) == 0x0080FF && (pixel(gl[0] + 4, gl[1]) & 0xFF00) < 0x7800);
    CHECK(pixel(gl[0] + gl[2] / 2, gl[1] + gl[3] * 7 / 12) == 0xFFFF00);
    CHECK(pixel(gl[0] + gl[2] / 2, gl[1] + gl[3] / 8) == 0x0080FF);
    CHECK(pixel(label[0] + 2, label[1] + 2) == 0xFF00FF);
    CHECK(pixel(egl[0] + egl[2] / 2, egl[1] + egl[3] / 2) == 0x00FF00);
    /* And the TextureView's frame among the views, the right way up: orange over violet. */
    CHECK(pixel(tex[0] + 4, tex[1] + 8) == 0xFF8000 && pixel(tex[0] + tex[2] - 4, tex[1] + tex[3] - 4) == 0x8000FF);
    /* A fixed size half the view's: a new surface, onSurfaceChanged with that size, the frame scaled into the view. */
    expect_line("I/GlTest: fixed size asked ", &at, 60);
    snprintf(text, sizeof(text), "I/GlTest: changed %dx%d on GLThread", gl[2] / 2, gl[3] / 2);
    expect_line(text, &at, 60);
    expect_line("I/GlTest: ready frames=", &at, 60);
    settle();
    write_picture("gl-2");
    CHECK(pixel(gl[0] + 4, gl[1] + 8) == 0x0080FF);
    CHECK(pixel(gl[0] + gl[2] / 2, gl[1] + gl[3] * 7 / 12) == 0xFFFF00);
    CHECK(pixel(label[0] + 2, label[1] + 2) == 0xFF00FF);
    /* (The TextureView is 64 wide by now, its right edge where it was, and drawn again: the texture's buffers are of that size
       from then on, and so is the surface after the swap that found it so, as on Android.) */
    CHECK(wait_line("I/GlTest: texture round 2 made=true swapped=true size=48x32 then 64x32 error=12288", 0, 60) >= 0);
    if (!GL.refuse) CHECK(AT.frames >= 4 && AT.drawn > 0);
    CHECK(pixel(tex[0] + tex[2] - 60, tex[1] + 8) == 0xFF8000 && pixel(tex[0] + tex[2] - 4, tex[1] + tex[3] - 4) == 0x8000FF);
    /* Paused: no frames. Resumed: the context made again (it was not to be kept), onSurfaceCreated and onSurfaceChanged again, a frame. */
    megler_set_paused(true);
    expect_line("I/GlTest: onPause", &at, 30);
    mg_sleep_ns(300000000ull);
    mg_java_gl_get_stats(&st0);
    mg_sleep_ns(500000000ull);
    mg_java_gl_get_stats(&st1);
    CHECK(st1.swaps == st0.swaps);
    megler_set_paused(false);
    expect_resumed("I/GlTest: onResume", at, &said);
    expect_line("I/GlTest: created 2 thread=GLThread ", &at, 60);
    expect_line("I/GlTest: changed ", &at, 30);
    changed = at;                      /* (The GL thread may be before the main thread's onResume.) */
    resumed_end(&at, said);
    for (tries = 0; tries < 1000 && st1.swaps == st0.swaps && running(); tries++) {
        mg_sleep_ns(10000000ull);
        mg_java_gl_get_stats(&st1);
    }
    CHECK(st1.swaps > st0.swaps);
    /*
     * From its second onResume on the app keeps its context over a pause, as a game does (libGDX): paused and resumed, it gets
     * a new surface and the renderer is not told to make its things again. Then the surface refused as the app comes back
     * (EGL_BAD_ALLOC, as Direct3D refused Age of History II's beside 1.2 GB of the game's): the context is lost -- let go of,
     * a new one made, the surface asked for again at once -- so the renderer is told (created 3), and draws. And one refused
     * twice running: the second time, beside a context with nothing in it, nothing more is lost; it is asked for again a
     * second later, the renderer told then (created 4).
     */
    {
        int sw = 0, sh = 0;
        u64 before;
        const char *size = strstr(line_at(changed), "changed ");
        mg_gl_standin_stats sb;
        /* (The surface the thread makes is told from the other view's by its size.) */
        CHECK(size && sscanf(size + 8, "%dx%d", &sw, &sh) == 2 && sw > 0 && sh > 0 && (sw != egl[2] || sh != egl[3]));
        megler_set_paused(true);
        expect_line("I/GlTest: onPause", &at, 30);
        mg_sleep_ns(300000000ull);
        before = gl_swaps();
        megler_set_paused(false);
        expect_resumed("I/GlTest: onResume 3 keeps-context=true", at, &said);
        expect_line("I/GlTest: changed ", &at, 30);
        resumed_end(&at, said);
        CHECK(gl_swapped_since(before));
        CHECK(find_line("I/GlTest: created 3", 0) < 0 && find_line("has no surface to draw on", 0) < 0);
        megler_set_paused(true);
        expect_line("I/GlTest: onPause", &at, 30);
        mg_sleep_ns(300000000ull);
        before = gl_swaps();
        mg_gl_standin_refuse_surfaces(1, sw, sh);
        megler_set_paused(false);
        expect_resumed("I/GlTest: onResume 4", at, &said);
        if (GL.windows) {
            expect_line("java: no ", &at, 30);
            CHECK(strstr(line_at(at), " surface on a window of the shell's (EGL error 0x3003)") != NULL && !strstr(line_at(at), "read back"));
        } else {
            expect_line("egl: eglCreatePbufferSurface was refused (EGL error 0x3003)", &at, 30);
            expect_line("egl: as it was refused, the Direct3D device is not known; memory: ", &at, 30);
        }
        expect_line("java: GLThread 1 has no surface to draw on beside what its context holds: the context is lost", &at, 30);
        expect_line("I/GlTest: created 3 thread=GLThread ", &at, 60);
        CHECK(strstr(line_at(at), "current=true version=2") != NULL);
        expect_line("I/GlTest: changed ", &at, 30);
        resumed_end(&at, said);
        CHECK(gl_swapped_since(before));
        mg_gl_standin_stats_get(&sb);
        CHECK(sb.refused_surfaces == 1 && find_line("asks again every second", 0) < 0);
        megler_set_paused(true);
        expect_line("I/GlTest: onPause", &at, 30);
        mg_sleep_ns(300000000ull);
        before = gl_swaps();
        mg_gl_standin_refuse_surfaces(2, sw, sh);
        megler_set_paused(false);
        expect_resumed("I/GlTest: onResume 5", at, &said);
        expect_line("java: GLThread 1 has no surface to draw on beside what its context holds: the context is lost", &at, 30);
        expect_line("java: GLThread 1 has no surface to draw on; it goes on without one and asks again every second", &at, 30);
        expect_line("java: GLThread 1 has a surface again", &at, 30);
        expect_line("I/GlTest: created 4 thread=GLThread ", &at, 60);
        expect_line("I/GlTest: changed ", &at, 30);
        resumed_end(&at, said);
        CHECK(gl_swapped_since(before));
        mg_gl_standin_stats_get(&sb);
        CHECK(sb.refused_surfaces == 3 && count_lines("the context is lost") == 2 && find_line("I/GlTest: created 5", 0) < 0);
        mg_gl_standin_refuse_surfaces(0, 0, 0);
        mg_java_gl_get_stats(&st1);
    }
    say("  %u swaps of window surfaces, %u of them shown, on %u GL threads; %d pictures in all, %d of them as a part", (unsigned)st1.swaps, (unsigned)st1.shown,
        (unsigned)st1.threads, (int)W.pictures, (int)W.parts);
    /* Composed here, a new GL frame under unchanged views is handed over as the part it changed; the test's shell hands whole pictures. */
    if (GL.refuse) CHECK(W.parts > 0);
    line = find_line("java: OpenGL frames ", 0);
    if (line >= 0) say("  %s", line_at(line));
    back_and_end("I/GlTest: onDestroy", &at);
    CHECK(wait_line("java: GLThread 1 ended", 0, 30) >= 0);
    CHECK(wait_line("I/GlTest: egl10 ended", 0, 30) >= 0);
    CHECK(wait_line("I/GlTest: texture ended", 0, 30) >= 0);
    CHECK(find_line("FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    say_app_lines("/GlTest: ");
    return g_failed;
}

/* ----------------------------------------------------------------- camera */

enum { CQ_R, CQ_G, CQ_B, CQ_W };

/* Whether the middles of the four quarters of a rectangle of the last picture are the colours named, each channel within 3. */
static bool camera_quarters(const int r[4], const int want[4])
{
    static const u32 rgb[4] = { 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF };
    int i;
    for (i = 0; i < 4; i++) {
        u32 p = pixel(r[0] + (i % 2) * r[2] / 2 + r[2] / 4, r[1] + (i / 2) * r[3] / 2 + r[3] / 4), c = rgb[want[i]];
        int k;
        for (k = 0; k < 24; k += 8)
            if (abs((int)((p >> k) & 255) - (int)((c >> k) & 255)) > 3) return false;
    }
    return true;
}

/* Waits up to `seconds` for a rectangle of the window to show the quarters named. */
static bool camera_shown(const int r[4], const int want[4], int seconds)
{
    int tries;
    for (tries = 0; tries < seconds * 20 && running(); tries++) {
        if (camera_quarters(r, want)) return true;
        mg_sleep_ns(50000000ull);
    }
    return camera_quarters(r, want);
}

/*
 * `camera` (core/tests/app/camera): the old camera API on the stand-in's two cameras, whose pictures are four quarters of
 * known colours, numbered. The app checks what it is given -- the information, the parameters as Android keeps them, the
 * buffers in their order (a too-small one taken off and the frame given as null, as Android's JNI does), each frame's every
 * byte, the threads the callbacks come on (the opener's looper; the main one for an opener without), a slow preview callback
 * missing frames rather than queueing them, autofocus and its cancelling, the torch, stop and release, Camera2's torch -- and says how each
 * step went. The test looks at the window while each preview runs: the back camera's picture in the SurfaceView turned 90
 * degrees (its orientation, as the app set the display's), the front camera's in the TextureView mirrored and then turned,
 * as Android shows a front camera; then it taps, and the app goes on. The TextureView is framed as VK mp3 mod frames its QR
 * scanner's camera picture: after it has drawn, its parent paints its corners white with a rounded rectangle toggled to an
 * inverse path (on the phone, taken as an ordinary path, that white covered the whole picture). With "denied" every camera is refused: the app's
 * first open fails as Android's does ("Fail to connect to camera service") and the log says why.
 */
static int run_camera(void)
{
    static const char *const steps[] = { "permission", "features", "info", "open", "busy", "parameters", "orientation", "buffers" };
    static const char *const after[] = { "preview", "autofocus", "torch", "callback", "one-shot", "stop", "picture", "own-drawing", "release", "camera2", "flashlight" };
    /* Top left, top right, bottom left, bottom right: the back camera's quarters turned 90 degrees; the front's mirrored, then turned 90. */
    static const int back[4] = { CQ_B, CQ_R, CQ_W, CQ_G }, front[4] = { CQ_W, CQ_G, CQ_B, CQ_R };
    mg_camera_standin_counts k;
    char text[120];
    int at = -1, line, sv[4], tv[4], i;
    memset(sv, 0, sizeof(sv));
    memset(tv, 0, sizeof(tv));
    expect_line("I/CameraTest: onCreate", &at, 120);
    if (g_script_count && !strcmp(g_script[0], "denied")) {
        expect_line("I/CameraTest: denied ok", &at, 120);
        CHECK(find_line("camera: camera 0 could not be opened: the user or the system refused Megler the camera: the stand-in refuses", 0) >= 0);
        CHECK(find_line("I/CameraTest: open refused java.lang.RuntimeException: Fail to connect to camera service cameras=2", 0) >= 0);
        /* Enumerated again and again (as a page's navigator.mediaDevices through Chromium): refused at once, Windows asked once a camera. */
        expect_line("I/CameraTest: denied-again ok", &at, 120);
        CHECK(find_line("camera: camera 0 refused at once, as Android refuses an app without the camera permission", 0) >= 0);
        mg_camera_standin_counts_get(&k);
        CHECK(k.asked == 2);
        if (k.asked != 2) mg_info("test: the stand-in was asked to open a camera %d times, not 2", k.asked);
        expect_line("I/CameraTest: done ok=2 failed=0", &at, 60);
        back_and_end("I/CameraTest: onDestroy", &at);
        say_app_lines("/CameraTest: ");
        return g_failed;
    }
    line = wait_line("I/CameraTest: layout ", 0, 120);
    CHECK(line >= 0 && rect_in(line_at(line), "surface", sv) && rect_in(line_at(line), "texture", tv) && sv[2] > 0 && tv[2] > 0);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/CameraTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    expect_line("I/CameraTest: preview running", &at, 120);
    /* The back camera's preview in the SurfaceView: the sensor's picture turned 90 degrees and scaled to the view. */
    CHECK(camera_shown(sv, back, 60));
    write_picture("camera-back");
    tap(sv[0] + sv[2] / 2, sv[1] + sv[3] / 2);
    for (i = 0; i < (int)MG_COUNT(after); i++) {
        snprintf(text, sizeof(text), "I/CameraTest: %s ok", after[i]);
        expect_line(text, &at, 120);
    }
    /* The torch went on through the parameters while the camera streamed, and off again. */
    CHECK(find_line("camera stand-in: the torch is on", 0) >= 0 && find_line("camera stand-in: the torch is off", 0) >= 0);
    expect_line("I/CameraTest: front running", &at, 120);
    /* The front camera's preview in the TextureView: mirrored, then turned as the app set it, under its frame's white corners. */
    CHECK(camera_shown(tv, front, 60));
    CHECK(pixel(tv[0] + tv[2] - 1, tv[1]) == 0xFFFFFF);
    /*
     * The frame's canvas says the frame's size, as a view's does on Android, so that its rounded rectangle is the frame's and
     * its bottom corners are white as well (with the screen's size they were the picture, the rectangle reaching past them).
     */
    snprintf(text, sizeof(text), "I/CameraTest: viewfinder canvas=%dx%d view=%dx%d", tv[2], tv[3], tv[2], tv[3]);
    CHECK(find_line(text, 0) >= 0);
    CHECK(pixel(tv[0] + tv[2] - 1, tv[1] + tv[3] - 1) == 0xFFFFFF && pixel(tv[0], tv[1] + tv[3] - 1) == 0xFFFFFF);
    write_picture("camera-front");
    tap(tv[0] + tv[2] / 2, tv[1] + tv[3] / 2);
    expect_line("I/CameraTest: front ok", &at, 120);
    snprintf(text, sizeof(text), "I/CameraTest: done ok=%d failed=0", (int)(MG_COUNT(steps) + MG_COUNT(after) + 1));
    expect_line(text, &at, 60);
    /* Every camera opened was closed, the stand-in streamed at the size the app set, and what the core said of it. */
    mg_camera_standin_counts_get(&k);
    say("  the stand-in: %d opened, %d closed, %d started, %d stopped, %d pictures, %d focused, %d focusing cancelled", k.opened, k.closed, k.started, k.stopped,
        k.frames, k.focused, k.cancelled);
    CHECK(k.opened == k.closed && k.started == k.stopped && k.frames > 0 && k.focused >= 1 && !k.torch && k.width == 320 && k.height == 240);
    CHECK(find_line("camera: camera 0's first picture, 320x240", 0) >= 0 && find_line("camera: camera 1 closed", 0) >= 0);
    CHECK(find_line("FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/CameraTest: onDestroy", &at);
    say_app_lines("/CameraTest: ");
    return g_failed;
}

/*
 * The Bluetooth LE app (core/tests/app/bluetooth) on the stand-in for the shell's radio (mg_bluetooth_standin.c), as MeshCore's
 * app uses it: each step in order, the radio said two seconds after it is asked (radio-unknown: the app is answered at once
 * meanwhile, and hears of the radio by its broadcast); the radio turned off when the app is ready for it, as a user would,
 * and turned on again by the app's request to enable it, which asks the radio itself (power), not the phone's settings;
 * then what the stand-in was asked, and what the core said.
 */
static int run_bluetooth(void)
{
    /* (First, as an app made for Android 14 has it: no android.test.base, which it does not ask for -- JUnit 3's Assert not there.) */
    static const char *const steps[] = { "no-test-base", "radio-unknown", "adapter", "permissions", "names", "alias-name", "alias-set", "scan", "scan-legacy", "discovery", "connect", "discover", "mtu", "notify", "write",
                                         "write-no-response", "write-old", "read", "rssi", "bond-on-demand", "unbond", "bond-asked", "disconnect",
                                         "dropped", "unreachable" };
    mg_bluetooth_standin_counts n;
    char text[120];
    int at = -1, i;
    expect_line("I/BluetoothTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/BluetoothTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    expect_line("I/BluetoothTest: turn the radio off", &at, 60);
    mg_bluetooth_standin_radio(false);
    expect_line("I/BluetoothTest: radio-off ok", &at, 120);
    expect_line("I/BluetoothTest: enable ok", &at, 120);
    snprintf(text, sizeof(text), "I/BluetoothTest: done ok=%d failed=0", (int)MG_COUNT(steps) + 2);
    expect_line(text, &at, 60);
    mg_bluetooth_standin_get(&n);
    say("  the stand-in: %d scans (%d active, %d stopped), %d connections asked for, %d left, %d bytes written, MTU %d asked, %d pairings (%d answered, "
        "%d by the user, PIN \"%s\"), %d removed, the settings shown %d times, the radio turned %d times",
        n.scans, n.scans_active, n.scans_stopped, n.connects, n.connected, n.written, n.mtu_asked, n.bonds, n.pairing_answers, n.asked_user, n.pin, n.unbonds,
        n.settings, n.powers);
    /* The scans (the app's two and its discovery) ran actively and stopped; every connection ended; the writes, the MTU, the pairings and the radio's turning on as the app made them. */
    CHECK(n.scans == 3 && n.scans_active == 3 && n.scans_stopped == 3 && !n.scanning);
    CHECK(n.connects == 3 && n.connected == 0 && n.connect_type == MEGLER_BT_ADDRESS_UNKNOWN);
    CHECK(n.written == 15 && n.mtu_asked == 247);
    CHECK(n.bonds == 2 && n.pairing_answers == 2 && n.asked_user == 1 && !strcmp(n.pin, "123456") && n.unbonds == 1 && n.settings == 0 && n.powers == 1);
    /* What the core said of it: the radio, the device heard, the connection, its database, the pairing's question and answers. */
    CHECK(find_line("bluetooth: the radio is on (\"Test Radio\")", 0) >= 0);
    CHECK(find_line("bluetooth: heard C0:FF:EE:00:00:01 (random) \"MeshCore-Test\", -50 dBm, takes connections", 0) >= 0);
    CHECK(find_line("bluetooth: connection 1 to C0:FF:EE:00:00:01 (random)", 0) >= 0 && find_line("bluetooth: connection 1 to C0:FF:EE:00:00:01 made", 0) >= 0);
    CHECK(find_line("bluetooth: connection 1: 3 services, 4 characteristics, 1 descriptors (status 0)", 0) >= 0);
    CHECK(find_line("bluetooth: C0:FF:EE:00:00:01 asks for a PIN to pair", 0) >= 0);
    CHECK(find_line("bluetooth: C0:FF:EE:00:00:01's pairing answered with the app's PIN", 0) >= 0
          && find_line("bluetooth: C0:FF:EE:00:00:01's pairing not answered by the app: the user is asked", 0) >= 0);
    /* The radio turned off by the test and on again by the app (enable): asked of the shell, not shown in Windows' settings. */
    CHECK(find_line("bluetooth: the radio is off", 0) >= 0 && find_line("bluetooth: the radio to be turned on, as the app asks", 0) >= 0
          && find_line("bluetooth: the phone's Bluetooth settings shown", 0) < 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    CHECK(find_line("java: the app's class path has android.test.base", 0) < 0);
    back_and_end("I/BluetoothTest: onDestroy", &at);
    if (g_failed) say_app_lines("/BluetoothTest: ");
    return g_failed;
}

/*
 * NFC (the test app nfc, on the stand-in for the shell's controller, mg_nfc_standin.c), as an app reads tags and emulates a
 * card: the adapter and the features; NDEF records and messages written and read; the app's AID groups registered as its
 * HostApduService's XML has them, the group of the category other turned on at once, and the reader's visit to it answered
 * by the card -- a GET DATA later, by sendResponseApdu -- and an AID no service has answered 6A82; a tag in reader mode, its
 * NDEF message, ISO-DEP's APDUs and NFC-A's frames, its leaving; a tag by foreground dispatch; the default payment service
 * asked for and the reader's visit to it; a preferred service; the NFC settings.
 */
static int run_nfc(void)
{
    static const char *const steps[] = { "adapter", "ndef", "card-emulation", "hce-other", "reader", "foreground-dispatch", "default-payment", "preferred",
                                         "settings" };
    mg_nfc_standin_counts n;
    char text[120];
    int at = -1, i;
    expect_line("I/NfcTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/NfcTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    snprintf(text, sizeof(text), "I/NfcTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 60);
    mg_nfc_standin_get(&n);
    say("  the stand-in: readers %d on, %d off; %d transceives; %d groups registered; asked enabled %d, in front %d, disabled %d; settings %d; "
        "the card answered %s", n.readers_on, n.readers_off, n.transceives, n.groups, n.enabled, n.foreground, n.disabled, n.settings, n.responses);
    /* The card's answers: the loyalty card's SELECT, its GET DATA (later), an AID nobody has; the payment card's PPSE. */
    CHECK(!strcmp(n.responses, "1:9000 1:CAFE9000 1:6A82 2:6F009000"));
    CHECK(n.readers_on == 2 && n.readers_off == 2 && n.transceives == 4 && n.groups == 2);
    /* (Enabled: the loyalty card as it was registered, the payment card made the default, both again as the preferred service is unset.) */
    CHECK(n.enabled == 4 && n.foreground == 2 && n.disabled == 0 && n.settings == 1);
    CHECK(find_line("nfc: the controller is on; it reads tags and cards; it emulates cards for the apps (host card emulation)", 0) >= 0);
    CHECK(find_line("nfc: the app's AID group megler.test.nfc.Card#1 (payment) registered: 325041592E5359532E4444463031 A0000006581010", 0) >= 0);
    CHECK(find_line("nfc: a tag held to the phone (7): NfcA IsoDep, its UID 04A1B2C3D4E5F6", 0) >= 0);
    CHECK(find_line("I/Nfc: connection 1: the AID A0000000999999 is no service's of the app's", 0) >= 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/NfcTest: onDestroy", &at);
    if (g_failed) say_app_lines("/NfcTest: ");
    return g_failed;
}

/*
 * The phone's Wi-Fi (the test app wifi, on the stand-in for the shell's Wi-Fi, mg_wifi_standin.c), as an app and Google Play
 * services' network location in it use it: a scan asked for and its broadcast, its networks as ScanResults, a second scan no
 * sooner than three seconds after the first, two requests answered by one scan and its callback, the connection's network,
 * a ScanResult through a Parcel. Three scans of the stand-in's in all, and what the core and the framework said of them.
 */
static int run_wifi(void)
{
    static const char *const steps[] = { "permission", "scan", "results", "copies", "second-scan", "joined", "connection", "parcel", "saved" };
    char text[120];
    int at = -1, i;
    expect_line("I/WifiTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/WifiTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    snprintf(text, sizeof(text), "I/WifiTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 60);
    say("  the stand-in: %d scans", mg_wifi_standin_scans());
    CHECK(mg_wifi_standin_scans() == 3);
    /* The core's word on each scan and the framework's on who asked and what it found. */
    CHECK(find_line("wifi: on: the phone's Wi-Fi can be scanned", 0) >= 0);
    CHECK(find_line("wifi: scan 1 found 4 networks (1 on 5 GHz), the strongest at -46 dBm, in ", 0) >= 0);
    CHECK(find_line("wifi: scan 3 found 4 networks (1 on 5 GHz), the strongest at -48 dBm, in ", 0) >= 0);
    CHECK(find_line("I/MeglerWifi: a scan asked for by megler.test.wifi.Main", 0) >= 0);
    CHECK(find_line("I/MeglerWifi: scan 1 found 4 networks in ", 0) >= 0 &&
          find_line(", the strongest \"Megler Test\" (00:11:22:33:44:55) at -46 dBm, 2437 MHz", 0) >= 0);
    CHECK(find_line("I/MeglerWifi: 4 results of a scan ", 0) >= 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0 && find_line("I/MeglerWifi: a scan refused", 0) < 0);
    back_and_end("I/WifiTest: onDestroy", &at);
    if (g_failed) say_app_lines("/WifiTest: ");
    return g_failed;
}

/* ----------------------------------------------------------------- actions */

/*
 * `gsettings` (core/tests/app/gsettings), with Google Services Framework beside it (MG_JAVA_GSF_APK: the stand-in gsfstand, or Google's own): Google's settings asked for by names and by their
 * beginnings, held against what was written (the app says what it asked). They are answered out of the database itself, but for the first question of all, which finds none: the framework's
 * provider makes it. As that provider is made it reads and digests them all, which every app that uses Google Play services waited for at each of its starts, 0.16 s of a BlackBerry Leap's processor.
 */
static int run_gsettings(void)
{
    const int at = wait_line("I/GSettings: ", 0, 300), read = find_line("I/MeglerGservices: changed: read again in ", 0);
    CHECK(at >= 0 && strstr(line_at(at), "GSettings: PASS: ") != NULL);
    CHECK(read >= 0 && find_line(", by its own provider", 0) < 0);
    say("  %s", at >= 0 ? line_at(at) : "Google's settings: nothing said");
    return g_failed;
}

/*
 * `actions` (core/tests/app/actions): the toolbar that floats beside what is selected, in a view and in text fields, the
 * contextual bar in the action bar's place, a list that chooses several rows, a Toolbar whose menu changes while it is shown.
 * The app touches itself as the shell would and looks at what came of it; here its steps are waited for in their order, the
 * pictures are taken, and Back is pressed as the shell presses it. View.startActionMode answered null before: no text of a
 * WebView, of Compose or of Firefox could be copied or pasted.
 */
static int run_actions(void)
{
    static const char *const steps[] = {
        "floating", "wants picture floating", "floating-click", "floating-more", "wants picture floating-more", "floating-more-click", "floating-less",
        "floating-invalidate", "floating-menu-changed", "floating-moves", "floating-hides", "floating-returns", "floating-finish", "floating-replaced",
        "floating-view-gone", "floating-view-back", "refused", "window-own", "group-own", "group-floating", "group-done",
        "contextual", "wants picture contextual", "contextual-click", "wants back", "contextual-back", "contextual-done", "contextual-close",
        "list-long-press", "list-release", "list-tap-chooses", "wants picture list", "list-item", "list-tap-leaves", "list-tap-ends", "list-tap-opens",
        "text-long-press", "text-release", "wants picture text", "text-copy", "text-insert", "text-insert-release", "text-paste", "text-all-press",
        "text-all-release", "text-all", "text-tap-ends", "text-custom", "text-custom-release", "text-custom-click", "wants back", "text-back",
        "text-refused", "text-refused-release", "drag-stage", "drag-begins", "drag-over", "drag-out", "wants picture drag", "drag-drop", "drag-again", "drag-back",
        "drag-to-text", "drag-text-drop", "drag-word", "drag-word-released", "drag-word-up", "drag-word-down", "menu-added", "menu-click", "menu-own-listener", "menu-retitled", "menu-hidden", "visible-part", "visible-none",
        "search-described", "search-remembered", "search-view", "search-suggests", "wants picture suggestions", "search-chosen", "search-dialog", "wants picture search",
        "search-dialog-sent", "dialog-shown", "dialog-kept", "fragments-kept", "keys-sent", "dialog-screen-touched", "quick-taps", "wants tap", "slow-press", "screen-asked-for", "wants backs", "stands-still",
    };
    char text[160];
    int at = -1, i, own = 0;
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        const bool wants = !strncmp(steps[i], "wants ", 6);
        snprintf(text, sizeof(text), "I/ActionsTest: %s%s", steps[i], wants ? "" : " ok");
        expect_line(text, &at, i ? 30 : 120);
        if (!wants) { own++; continue; }
        if (!strcmp(steps[i], "wants back")) { megler_back(400, 10000); continue; }
        if (!strcmp(steps[i], "wants backs")) {
            /* Pressed twice while the app stands still: neither is answered in time, and where its threads are is said by itself, once. */
            CHECK(megler_back(100, 300) == MEGLER_BACK_TAKEN && find_line("java: Back found no answer twice", 0) < 0);
            CHECK(megler_back(100, 300) == MEGLER_BACK_TAKEN && wait_line("java: Back found no answer twice", 0, 10) >= 0);
            CHECK(wait_line("stacks: native round now", 0, 30) >= 0);
            CHECK(wait_line(mg_artvm_routed() ? "at megler.test.actions.Main.standsStill(" : "stacks:   megler/test/actions/Main.standsStill line ", 0, 30) >= 0);
            continue;
        }
        if (!strcmp(steps[i], "wants tap")) {
            int x = 0, y = 0;
            CHECK(at >= 0 && sscanf(strstr(line_at(at), "wants tap ") + 10, "%d,%d", &x, &y) == 2);
            tap(x, y);
            continue;
        }
        settle();
        snprintf(text, sizeof(text), "actions-%s", steps[i] + 14);
        write_picture(text);
        megler_key(142, true);
        megler_key(142, false);
        snprintf(text, sizeof(text), "I/ActionsTest: %s ok", steps[i] + 6);
        expect_line(text, &at, 30);
        own++;
    }
    snprintf(text, sizeof(text), "I/ActionsTest: done ok=%d failed=0", own);
    expect_line(text, &at, 30);
    CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    if (g_failed) say_app_lines("/ActionsTest: ");
    return g_failed;
}

/*
 * The system's picker and camera (the test app pickers, on the test's stand-in for the shell's, system_pick): each intent an
 * app sends Android's documents UI, photo picker and camera app answered as the app expects -- the files' URIs and ClipData,
 * the photo written to the app's own FileProvider and a thumbnail without one, the video to a file: URI, RESULT_CANCELED for
 * a cancel, a chooser unwrapped, a WebView's file input left to the platform -- and what the package manager says of those
 * intents. The first request's picker hides the window: its result waits until the window is back and comes before onResume.
 * What the shell was asked for each, and the log saying what was asked and answered with no file's name in it.
 */
static int run_pickers(void)
{
    static const char *const steps[] = { "resolve", "get-content", "open-multiple", "pick-images", "pick-media", "cancel", "chooser",
                                         "capture-output", "capture-inline", "video", "web-input", "orientation", "write-refused", "open-tree",
                                         "save-cancel", "save-linked", "save-apart", "share-text", "share-files", "share-chosen",
                                         "open-alone", "open-chosen", "open-shared", "open-gone", "print", "wallpaper", "ringtone", "set-as",
                                         "event-file", "contact-file", "downloads" };
    static const char heard[] = "0 image/* o0 s1 d0 q-1;0 image/*,application/pdf m0 s0 d0 q-1;0 image/* m5 s1 d0 q-1;0 image/* o0 s1 d0 q-1;"
                                "0 */* o0 s0 d0 q-1;0 application/pdf o0 s0 d0 q-1;1 image/jpeg o0 s1 d0 q-1;1 image/jpeg o0 s1 d0 q-1;"
                                "2 video/mp4 o0 s2 d15 q0;0 image/* m0 s1 d0 q-1;0 image/jpeg o0 s1 d0 q-1;3  o0 s0 d0 q-1 iDocuments;"
                                "4 text/plain o0 s0 d0 q-1 inote.txt;4 text/plain o0 s0 d0 q-1 inote 1.5.txt;4 application/json o0 s0 d0 q-1 ibackup_ all.json;"
                                "4 application/pdf o0 s0 d0 q-1 iLetter_ 1.pdf;";
    /* (A picture's end of a name in the app's provider, and a file's with what no name of Windows' has and no end that says its type.) */
    static const char shared[] = "https://example.org/post|About it;-|-|photo-out.jpg a picture|with_ a note.txt noted;";
    char text[160];
    int at = -1, i, asked, stop, made, started, result, resume;
    expect_line("I/PickersTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/PickersTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    snprintf(text, sizeof(text), "I/PickersTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 60);
    say("  the shell was asked: %s", g_pick_heard);
    CHECK(!strcmp(g_pick_heard, heard));
    say("  and given to share: %s", g_share_heard);
    CHECK(!strcmp(g_share_heard, shared));
    CHECK(find_line("I/PickersTest: asked with: Taker|Windows apps|Mail, messages and others|", 0) >= 0);
    /* A file of the app's shown by Windows' app of its kind: where no Android app shows it, at once; where one does, asked about. A copy under the file's own name, but
       for one of the shared storage; and one that is not there is said so, no more. */
    say("  and to open: %s", g_open_heard);
    CHECK(!strcmp(g_open_heard, "photo-out.jpg a picture;photo.png a picture;kept.txt noted, itself;kept.txt noted, itself;"));
    /* (The second time out of the list of the phone's downloads, where it is the last that came.) */
    CHECK(find_line("I/PickersTest: downloads: Downloads: kept.txt|", 0) >= 0 && find_line("|a-before.txt|", 0) >= 0);
    CHECK(find_line("I/PickersTest: asked with: Taker|Windows apps|Photos, documents and others|", 0) >= 0);
    CHECK(find_line("links: file:// (text/plain) -> Windows' own apps: no Android app takes it", 0) >= 0);
    CHECK(find_line("I/MeglerOpenFile: a file of content://megler.test.pickers.files, image/jpeg: it could not be read", 0) >= 0);
    /* The phone's background: a picture for both screens, a part of it for the lock screen, a file's own bytes for the start screen; and "Set as", answered with the lock screen.
       (The stand-in's encoder writes a PNG whatever it is asked for, and the app's photo is one.) */
    say("  and for the background: %s", g_paper_heard);
    CHECK(!strcmp(g_paper_heard, "3 png;2 png;1 png;2 png;"));
    /* A sound the app makes the phone's: given to the phone's page for it, once, and the user told where to choose it; or that this one is of no use there. */
    say("  and for the phone's tones: %s", g_tone_heard);
    CHECK(!strcmp(g_tone_heard, "Song 1.mp3 \"Song 1\" 4100;Other.ogg \"Other\" 100;"));
    CHECK(find_line("I/Toast: Saved among the phone's ringtones. Choose it in the phone's Settings, under Personalization > Sounds.", 0) >= 0);
    CHECK(find_line("I/Toast: Windows can't use this sound as a ringtone. The phone's own stays as it is.", 0) >= 0);
    CHECK(find_line("I/PickersTest: which screen: Home screen|Lock screen|Home and lock screens|", 0) >= 0);
    /* An event for the calendar and a contact, where the phone has no page of its own for either: a calendar's file and a card, each line of it (folded where it is long, a
       letter never cut; a comma and a semicolon of the text written out). */
    {
        static const char *const lines[] = { "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Megler//Android app//EN", "BEGIN:VEVENT", "DTSTART:20270115T080000Z", "DTEND:20270115T090000Z",
                                             "SUMMARY:Tea\\, and more\\; \xD1\x87\xD0\xB0\xD0\xB9",
                                             "DESCRIPTION:one\\ntwo \xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6",
                                             " \xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6\xD0\xB6", "RRULE:FREQ=MONTHLY;BYDAY=2TU", "END:VEVENT",
                                             "END:VCALENDAR", "BEGIN:VCARD", "VERSION:3.0", "FN:Ann\\, B", "N:Ann\\, B", "TEL:+123", "EMAIL:a@megler.example", "END:VCARD" };
        int from = -1;
        for (i = 0; i < (int)MG_COUNT(lines); i++) {
            const char *got = NULL;
            from = find_line("test: a file's line: ", from + 1);
            if (from >= 0) got = strstr(line_at(from), "line: ") + 6;
            if (!got || strcmp(got, lines[i])) say("  line %d of the files: \"%s\", not \"%s\"", i, got ? got : "none", lines[i]);
            CHECK(got && !strcmp(got, lines[i]));
            if (!got) break;
        }
    }
    /* The first: asked, the window hidden by its picker (onStop) and the screen turned meanwhile, answered; once the window is
       back the activity that asked is made again for the turn, and the result is the new one's, after its onStart and before
       its onResume, as Android hands a relaunched activity its pending result. */
    asked = find_line("I/MeglerPickers: request 1 (android.intent.action.GET_CONTENT of image/*) asked of the shell for megler.test.pickers.Main, request code 11", 0);
    stop = find_line("I/PickersTest: onStop", asked);
    made = find_line("I/PickersTest: onCreate instance=2 restored step=1", stop);
    started = find_line("I/PickersTest: onStart", made);
    result = find_line("I/PickersTest: result 11 -1 content://megler.picked/1/photo.png instance=2", started);
    resume = find_line("I/PickersTest: onResume", result);
    CHECK(asked >= 0 && stop > asked && made > stop && started > made && result > started && resume > result);
    CHECK(find_line("relaunch megler.test.pickers.Main as megler.test.pickers.Main for the configuration changes", stop) > 0);
    CHECK(find_line("I/MeglerPickers: the answer waits for the app to be in front again", asked) > 0);
    /* What the core and the framework said of each: the requests, the answers, the results -- extensions, never names. */
    CHECK(find_line("java: the app asks for the phone's picker (request 1): a file of image/*", 0) >= 0);
    CHECK(find_line("java: the app asks for the phone's picker (request 2): several files of image/* application/pdf", 0) >= 0);
    CHECK(find_line("java: the app asks for the phone's picker (request 3): several files of image/*, at most 5", 0) >= 0);
    CHECK(find_line("java: the app asks for the phone's camera (request 9): a video, at most 15 s, low quality", 0) >= 0);
    CHECK(find_line("java: the phone's answer to request 2: 2 files: .png .pdf", 0) >= 0);
    CHECK(find_line("java: the phone's answer to request 9: 1 file: .mp4", 0) >= 0);
    CHECK(find_line("java: the phone's answer to request 5: the user backed out", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 2 (android.intent.action.OPEN_DOCUMENT of image/* application/pdf): RESULT_OK, 2 files (.png .pdf) in the ClipData, "
                    "to megler.test.pickers.Main (request code 12)", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 5 (android.intent.action.GET_CONTENT of */*): RESULT_CANCELED, the user backed out", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 7 (android.media.action.IMAGE_CAPTURE of image/jpeg): RESULT_OK, the photo (.jpg) written to the app's content: URI", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 8 (android.media.action.IMAGE_CAPTURE of image/jpeg): RESULT_OK, a photo of ", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 9 (android.media.action.VIDEO_CAPTURE of video/mp4): RESULT_OK, the video (.mp4) written to the app's file: URI", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 10 (a WebView's file input of image/*): the page's file input has 1 file (.png)", 0) >= 0);
    CHECK(find_line("W/MeglerPickers: a picked file opened to write (mode w): refused", 0) >= 0);
    /* The folder (ACTION_OPEN_DOCUMENT_TREE): asked as a folder opening where the app said, answered as a folder, given as a
       tree of the external storage provider -- its name said nowhere of Megler's. */
    CHECK(find_line("java: the app asks for the phone's picker (request 12): a folder, opening in one it names", 0) >= 0);
    CHECK(find_line("java: the phone's answer to request 12: a place", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 12 (android.intent.action.OPEN_DOCUMENT_TREE of a folder): RESULT_OK, a folder of the phone's storage, "
                    "as a tree of com.android.externalstorage.documents, to megler.test.pickers.Main (request code 21)", 0) >= 0);
    /* And a place for a file the app makes (ACTION_CREATE_DOCUMENT), in the shared storage and out of it. */
    CHECK(find_line("java: the app asks for the phone's picker (request 14): a place to save a file of text/plain", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 14 (android.intent.action.CREATE_DOCUMENT of a file to save, text/plain): RESULT_OK, a file made in the phone's storage (.txt), "
                    "to megler.test.pickers.Main (request code 23)", 0) >= 0);
    CHECK(find_line("I/MeglerPickers: request 15 (android.intent.action.CREATE_DOCUMENT of a file to save, application/json): RESULT_OK, a file made where the user chose, "
                    "elsewhere than in it (.json)", 0) >= 0);
    mg_lock_acquire(&g_log_lock);
    for (i = 0; i < g_nlines; i++)
        if ((strstr(g_lines[i], "java: ") || strstr(g_lines[i], "/MeglerPickers: ")) && (strstr(g_lines[i], "photo.png") || strstr(g_lines[i], "doc.pdf") || strstr(g_lines[i], "IMG_") || strstr(g_lines[i], "VID_")
                                                                                     || strstr(g_lines[i], "Picked"))) {
            say("  a line that names a picked file: %s", g_lines[i]);
            g_failed++;
        }
    g_checks++;
    mg_lock_release(&g_log_lock);
    {
        /* The camera's photo went where the app said, and its copy here with it; a picked file stays for the app to read later. */
        char *taken = mg_sprintf("%s/megler-picked/7", mg_fs_internal_dir()), *kept = mg_sprintf("%s/megler-picked/1/photo.png", mg_fs_internal_dir());
        char *taken_host = mg_fs_host_path(taken), *kept_host = mg_fs_host_path(kept);
        mg_stat st;
        int err = 0;
        CHECK(taken_host && !mg_path_stat(taken_host, &st, &err));
        CHECK(kept_host && mg_path_stat(kept_host, &st, &err) && st.size > 0);
        free(taken);
        free(kept);
        free(taken_host);
        free(kept_host);
    }
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0 && find_line("ActivityNotFoundException", 0) < 0);
    back_and_end("I/PickersTest: onDestroy", &at);
    if (g_failed) say_app_lines("/PickersTest: ");
    return g_failed;
}

/*
 * Two apps that work together, as Total Commander and its plug-ins do; this is the one that asks (the test app crossapp; the
 * phone has the test app plugin beside it, MG_JAVA_OTHER_APKS). It finds the other app installed. It resolves an intent to
 * the other app's activity and asks for that activity twice: by an intent its filter takes, and by its class for a result,
 * with an Intent of everything. The shell hears the package and the class each time; the request names the file the Intent
 * was written into as well (megler.PhoneApps), and the last one stays in the data folder for the plugin app's run, which
 * is started with it and says what it got (run_plugin). Then it finds the other app's
 * service as Total Commander finds a plug-in's (by the action alone), and reads the other app's resources by their numbers,
 * that app's own and not this one's (getResourcesForApplication, getText, an item's loadLabel and loadXmlMetaData, getXml:
 * what Android's Settings does with Google Play services' injected location settings), binds it by the action and the class, and calls it:
 * the service runs inside this app (megler.HostedApps), made by the other app's own classes in an Application of that app
 * made once, with that app's package name, resources and a data folder of its own in the folder every app shares, and the
 * Binder it gives takes a call and calls back a Binder handed to it. Bound again by the action within the package it is the
 * same service; unbound it is destroyed, and bound again made again. The other app's service for itself alone, the one
 * behind a permission this app does not ask for, and a service of an app the phone has not are not bound (false, and the
 * log says why). Megler's own entry gives the same Binder, and a handler set for a package answers for it. And now that the
 * other app's service runs here, so do its screens that are asked for here (megler.HostedApps.activity; Total Commander's
 * LAN plug-in's "New server"): one this app opens for a result, which says it is the other app's, with its service's
 * instance, tells the service by a broadcast within its package and answers; one for the plug-in alone, which the service
 * opens itself and which opens the first again by an action with no package. Neither is asked of the shell. This app is
 * not given the screen for the plug-in alone, nor the launcher's intent, here.
 */
static int run_crossapp(void)
{
    static const char *const steps[] = { "installed", "resolve", "send-implicit", "send", "services", "resources", "bind", "call", "callback", "bind-action", "unbind",
                                         "refused", "entry", "handler", "activity", "activity-own", "activity-refused" };
    static const char want[] = "launch=megler.test.plugin/megler.test.plugin.Shown;launch=megler.test.plugin/megler.test.plugin.Shown;";
    static const char asked[] = "megler.test.plugin.Shown~";
    char text[120], heard[sizeof(g_system_heard)], *path, *request;
    size_t size = 0;
    int at = -1, i;
    expect_line("I/CrossAppTest: onCreate", &at, 120);
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/CrossAppTest: %s ok", steps[i]);
        expect_line(text, &at, 120);
    }
    snprintf(text, sizeof(text), "I/CrossAppTest: done ok=%d failed=0", (int)MG_COUNT(steps));
    expect_line(text, &at, 60);
    mg_lock_acquire(&g_system_lock);
    mg_strlcpy(heard, g_system_heard, sizeof(heard));
    mg_lock_release(&g_system_lock);
    say("  the app asked of the phone: %s", heard);
    CHECK(!strcmp(heard, want));
    path = mg_sprintf("%s/launch-request.txt", megler_data_dir());
    request = (char *)mg_file_read_all(path, &size);
    CHECK(request && size > sizeof(asked) - 1 && !memcmp(request, asked, sizeof(asked) - 1));
    free(request);
    free(path);
    /* The other app's service ran here: its package hosted once, its Application made once, the service made twice (bound,
       unbound, bound again) and destroyed once, with the service of its own it binds; and each refusal has its reason. */
    CHECK(find_line("hosted apps: megler.test.plugin 1.7 runs inside megler.test.crossapp for its services (3 in its manifest), its data in "
                    "/data/megler-services/hosted/megler.test.plugin", 0) >= 0);
    CHECK(find_line("I/PluginTest: application created 1 package=megler.test.plugin", 0) >= 0 && find_line("I/PluginTest: application created 2", 0) < 0);
    CHECK(find_line("I/PluginTest: service created 1 package=megler.test.plugin", 0) >= 0 && find_line("I/PluginTest: service created 2 package=megler.test.plugin", 0) >= 0 &&
          find_line("I/PluginTest: service created 3", 0) < 0);
    CHECK(find_line("I/PluginTest: service bound action=megler.test.plugin.IPlugin", 0) >= 0);
    CHECK(find_line("hosted apps: bound megler.test.plugin/megler.test.plugin.PluginService for megler.test.plugin.IPlugin: megler.test.plugin.PluginService$", 0) >= 0);
    CHECK(find_line("I/PluginTest: its own service bound megler.test.plugin/.Private local=true", 0) >= 0);
    CHECK(find_line("I/PluginTest: service destroyed", 0) >= 0 && find_line("I/PluginTest: its own service destroyed", 0) >= 0);
    CHECK(find_line("hosted apps: megler.test.plugin has no service another app may bind for megler.test.plugin/.Private", 0) >= 0);
    CHECK(find_line("hosted apps: megler.test.plugin/megler.test.plugin.Guarded is not bound here: this app does not ask for its permission megler.test.plugin.BIND", 0) >= 0);
    /* Its screens ran here too once its service did: the one this app asked for, and the one the service opened itself,
       which opened the first again. Each said whose it was, and the service heard both; none was asked of the phone (the
       two launches above are all). The screen for the plug-in alone is not this app's to open here. */
    CHECK(find_line("hosted apps: megler.test.plugin/megler.test.plugin.Panel opens inside megler.test.crossapp", 0) >= 0);
    CHECK(find_line("hosted apps: megler.test.plugin/megler.test.plugin.Inner opens inside megler.test.crossapp", 0) >= 0);
    CHECK(find_line("D/Megler: launch megler.test.plugin.Panel", 0) >= 0 && find_line("D/Megler: launch megler.test.plugin.Inner", 0) >= 0);
    CHECK(find_line("I/PluginTest: panel created 1 package=megler.test.plugin title=Megler Plug-in note=Note(9, nine, null, [], null) mine=true application=1 "
                    "service=true", 0) >= 0);
    CHECK(find_line("I/PluginTest: inner created 1 megler.test.plugin|Inner|true", 0) >= 0);
    CHECK(find_line("I/PluginTest: panel created 2 package=megler.test.plugin title=Megler Plug-in note=null mine=false application=1 service=true", 0) >= 0);
    CHECK(find_line("I/PluginTest: service heard panel 1 in megler.test.plugin", 0) >= 0 && find_line("I/PluginTest: service heard panel 2 in megler.test.plugin", 0) >= 0);
    CHECK(find_line("I/PluginTest: inner heard megler.test.plugin|Inner|true|5/-1/megler.test.plugin.PANEL_DONE/Note(10, ten, null, [], null)", 0) >= 0);
    CHECK(find_line("I/CrossAppTest: result of 78: -1", 0) >= 0 && find_line("I/CrossAppTest: result of 77", 0) < 0 && find_line("I/CrossAppTest: result of 5", 0) < 0);
    CHECK(find_line("hosted apps: megler.test.plugin/.Inner is not opened here: it is not for other apps", 0) >= 0);
    CHECK(find_line("phone apps: starting megler.test.plugin/megler.test.plugin.Shown", 0) >= 0);
    CHECK(find_line("phone apps: megler.test.crossapp.Main waits for the result of megler.test.plugin/megler.test.plugin.Shown (request 77)", 0) >= 0);
    /* What cannot go to another app's process is said, by its key and class, and the rest goes. */
    CHECK(find_line("an intent for another app: its extra binder (android.os.Binder) stays here: a Binder reaches no other app's process", 0) >= 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    back_and_end("I/CrossAppTest: onDestroy", &at);
    if (g_failed) say_app_lines("/CrossAppTest: ");
    return g_failed;
}

/*
 * The app asked (the test app plugin), started as the shell starts it for the request the crossapp app's run left
 * (MG_JAVA_START_ACTIVITY=@<its data folder>/launch-request.txt, in the same data folder): its first activity is the one
 * asked for, Shown, not its launcher one and then it, and Shown's intent is the one the other app wrote, whole -- the
 * action, the data and its type, both categories, the flags, and every extra a process can hand another: strings and
 * numbers, arrays, a Bundle, a list of Uris, a Parcelable and a Serializable of classes both apps have (made by this app's
 * own classes), an Intent. The Parcelable of a class this app has not is left out, with a line saying so. The file the
 * intent came in is gone; the other request's, which no run was started with, is still there. Shown finishes with a
 * result: it is written for the app that waits for it, that app is brought to the front, and this one ends with its last
 * activity.
 */
static int run_plugin(void)
{
    static const char *const lines[] = {
        "I/PluginTest: application created 1 package=megler.test.plugin",
        "D/Megler: launch megler.test.plugin.Shown",
        "I/PluginTest: shown action=megler.test.plugin.SHOW data=content://megler.test.crossapp/notes/7?x=1#part type=text/plain "
            "component=megler.test.plugin/.Shown package=null",
        "I/PluginTest: shown flags=0x10000001 categories=[android.intent.category.DEFAULT, megler.test.category.EXTRA]",
        "I/PluginTest: shown keys=[android.intent.extra.STREAM, big, bytes, count, flag, inner, longs, nested, note, notes, ratio, strings, tag, text, uris, wide]",
        "I/PluginTest: shown text=hello, plug-in wide=e9 4e2d 1f600 count=42 big=1234567890123 flag=true ratio=2.5 longs=[1, -2, 3000000000] "
            "bytes=[1, -2, 127] strings=[a, null, c] nested=in/5/[x, y]",
        "I/PluginTest: shown uris=[content://megler.test.crossapp/files/a.txt, content://megler.test.crossapp/files/b%20c.txt] uri=true "
            "stream=content://megler.test.crossapp/files/a.txt",
        "I/PluginTest: shown note=Note(7, seven, content://megler.test.crossapp/notes/7, [t1, t2], v, Note(8, eight, null, [], null)) mine=true "
            "notes=[Note(1, one, null, [], null), Note(2, two, null, [], null)] tag=Tag(blue, 3) mine=true",
        "I/PluginTest: shown only=null binder=null inner=megler.test.INNER/down",
        "I/PluginTest: shown left=1 application=megler.test.plugin.App created=1",
    };
    static const char want[] = "launch=megler.test.crossapp/-;";
    char heard[sizeof(g_system_heard)];
    size_t n;
    int at = -1, i, tries;
    for (i = 0; i < (int)MG_COUNT(lines); i++) expect_line(lines[i], &at, 120);
    /* What Megler said of the request -- what the intent is like, nothing of its data or extras -- and of what it left out. */
    CHECK(find_line("I/Megler: another app asked for megler.test.plugin.Shown with its intent: action megler.test.plugin.SHOW, type text/plain, content: data, "
                    "flags 0x10000001, 16 extra(s)", 0) >= 0);
    CHECK(find_line("an intent from another app: its megler.test.crossapp.Only cannot be read here", 0) >= 0);
    CHECK(wait_line("phone apps: megler.test.plugin.Shown finished with -1; back to megler.test.crossapp", 0, 60) >= 0);
    expect_line("I/PluginTest: shown onDestroy", &at, 60);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0);
    if (g_exited) say("  the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    else say("  the app did not end with its only activity");
    mg_lock_acquire(&g_system_lock);
    mg_strlcpy(heard, g_system_heard, sizeof(heard));
    mg_lock_release(&g_system_lock);
    say("  the app asked of the phone: %s", heard);
    n = strlen(heard);
    CHECK(n >= sizeof(want) - 1 && !strcmp(heard + n - (sizeof(want) - 1), want));
    /* The launcher activity was not made, before the one asked for or after it. */
    CHECK(find_line("D/Megler: launch megler.test.plugin.Main", 0) < 0 && find_line("I/PluginTest: main onCreate", 0) < 0);
    CHECK(find_line(" FAILED", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    if (g_failed) {
        say_app_lines("/PluginTest: ");
        say_app_lines("/Megler: ");
    }
    return g_failed;
}

/* What a component of the test app procs says of its process (App.report): told `process` every way an app asks -- by
   /proc/self/cmdline, and by the file of its pid, too --, the Application made in `process` and the first there, its classes
   from `loader`. */
static void procs_line(char *out, size_t size, const char *who, const char *process, const char *loader)
{
    snprintf(out, size, "I/ProcsTest: %s process=%s thread=%s my=%s am=%s cmdline=%s bypid=%s app=%s#1 context=%s#1 loader=%s", who, process,
             process, process, process, process, process, process, process, loader);
}

/* The line activity `who` of `process` says of the security provider ProcsTest (`what`: "providers" and the like): its own
   process's, first in the list, by its name and through MessageDigest's lookups (megler.test.procs.App.providers). */
static void providers_line(char *out, size_t size, const char *who, const char *what, const char *process)
{
    snprintf(out, size, "I/ProcsTest: %s %s first=ProcsTest:%s named=%s digest=%s digestNamed=%s", who, what, process, process, process, process);
}

/*
 * `procs` (core/tests/app/procs): an app's processes, as the Google app has them -- its launcher activity Main in the
 * package's own process, Far in ":far", a service and a receiver in each. Run from the launcher, the app runs as its
 * package's process and ":far" is a class scope of its own (megler.Processes); run for another app's request for Far whose
 * intent reached FarAlias (the script's `alias`: procs_request), an alias of Far's that names no process, it runs as ":far"
 * -- its Application made for that process, /proc/self/cmdline saying it -- Far's intent names the alias, and the package's
 * own process is the scope. Either way each component is told its own process by Application.getProcessName,
 * ActivityThread.currentProcessName, Process.myProcessName, its ActivityManager, /proc/self/cmdline and the cmdline of
 * its Process.myPid (issue #141), and has its process's Application, one made there; the other activity, of the other
 * process, answers the first with its process's name. The receiver of the own process hears the broadcast, the other's is not run.
 * Each process has its own list of security providers, which its Application puts a provider of one name first in, as the
 * Google app's puts SslGuard. A process whose code calls System.exit, as Gecko's child processes do, ends alone (Exiting,
 * in ":exiting"), and a component of it made later starts it again; one whose thread throws to its end ends too, its
 * clients told. Each process has a pid of its own. The app ends with its first activity.
 */
static int run_procs(void)
{
    const bool far = g_procs_alias;
    const char *own = far ? "megler.test.procs:far" : "megler.test.procs", *other = far ? "megler.test.procs" : "megler.test.procs:far";
    char line[400], made[120];
    int at = -1, tries, first, second, third;
    say("  the app is started %s", far ? "for another app's request for Far, its intent reaching FarAlias (Far's alias, in :far)" : "from its launcher (Main)");
    if (far) {
        expect_line("java: the app runs as the process megler.test.procs:far", &at, 120);
        expect_line("I/Megler: the app runs as the process megler.test.procs:far, its first activity's (megler.test.procs.Far);", &at, 120);
    }
    snprintf(made, sizeof(made), "I/ProcsTest: application made in %s #1", own);
    expect_line(made, &at, 120);
    if (far) {
        expect_line("I/Megler: another app asked for megler.test.procs.Far with its intent: action null, type null, no data, flags 0x10000000, 1 extra(s)", &at, 120);
        expect_line("I/ProcsTest: far intent megler.test.procs.FarAlias via=alias", &at, 120);
    } else {
        expect_line("I/ProcsTest: main intent megler.test.procs.Main via=null", &at, 120);
    }
    procs_line(line, sizeof(line), far ? "far" : "main", own, "PathClassLoader");
    expect_line(line, &at, 120);
    /* The services: the own process's in the app's scope, the other's in that process's, whose Application is made once. */
    procs_line(line, sizeof(line), far ? "far-service" : "near-service", own, "PathClassLoader");
    CHECK(wait_line(line, 0, 120) >= 0);
    snprintf(made, sizeof(made), "I/ProcsTest: application made in %s #1", other);
    CHECK(wait_line(made, 0, 120) >= 0);
    procs_line(line, sizeof(line), far ? "near-service" : "far-service", other, "ServiceClassLoader");
    CHECK(wait_line(line, 0, 120) >= 0);
    /* FarService, bound on the main thread in whichever process it is, has its own loader as the thread's context class
       loader, and so has a thread it starts (Bilibili concept's ":ijkservice" loaded the app's scope's class by it, #102). */
    CHECK(wait_line("I/ProcsTest: far-service context loader: own, its thread's own", 0, 120) >= 0);
    CHECK(wait_line("I/ProcsTest: a library nobody has, in megler.test.procs: null", 0, 120) >= 0);
    CHECK(wait_line("I/ProcsTest: a library nobody has, in megler.test.procs:far: null", 0, 120) >= 0);
    /*
     * Under ART, the loader of the app's other process (megler.ServiceClassLoader, as Google Play services' is where an app
     * hosts them) is one ART walks itself, a PathClassLoader's way (tools/android9-art/patch-art.py, "svcloader"): a class of
     * the APK nothing named yet is there through findLoadedClass, and the APK's 100 classes looked up by name are found -- none
     * through a call of the loader's loadClass in Java past the framework's ClassNotFoundException, the Play Store's verifier
     * waiting seconds on them (0.1.0.957). (And ART never says "Unsupported class loader" for such a loader: at the end.)
     */
    {
        const int k = wait_line("I/ProcsTest: far-service lookups loader=", 0, 120);
        CHECK(k >= 0);
        if (k >= 0) say("  FarService's %s", strstr(line_at(k), "lookups "));
        if (k >= 0 && mg_artvm_routed()) {
            snprintf(line, sizeof(line), "I/ProcsTest: far-service lookups loader=%s walk=found found=100 us=", far ? "PathClassLoader" : "ServiceClassLoader");
            CHECK(strstr(line_at(k), line) != NULL);
        }
    }
    /* The other activity: in the other process's scope, with that scope's Application, the services' one. */
    procs_line(line, sizeof(line), far ? "main" : "far", other, "ServiceClassLoader");
    CHECK(wait_line(line, 0, 120) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: %s heard %s: -1 from %s", far ? "far" : "main", far ? "Main" : "Far", other);
    CHECK(wait_line(line, 0, 120) >= 0);
    /*
     * Each process has a pid of its own, as on Android: the own scope's the app's, the other's one of its own, not the app's
     * (Process.myPid). Gecko keeps its child processes by pid, and with the app's in all of them Fennec's parent took a child
     * for itself (issue #93).
     */
    snprintf(line, sizeof(line), "I/ProcsTest: %s pid the-app's", far ? "far" : "main");
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: %s pid its-own", far ? "main" : "far");
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: %s pids differ=true", far ? "far" : "main");
    CHECK(wait_line(line, 0, 60) >= 0);
    CHECK(wait_line(far ? "I/ProcsTest: far bound .Near" : "I/ProcsTest: main bound .Near", 0, 60) >= 0);
    CHECK(wait_line(far ? "I/ProcsTest: far bound .FarService" : "I/ProcsTest: main bound .FarService", 0, 60) >= 0);
    /*
     * Each process's list of security providers is its own, a fresh process's at first (java.security.Security): both
     * Applications put the provider ProcsTest first, at 1, the other's into a list without the first's; each activity finds
     * its own process's, as the first in the list, by its name and through MessageDigest's lookups; and the other taking its
     * own out of its list leaves the first's.
     */
    snprintf(line, sizeof(line), "I/ProcsTest: provider in %s at=1 before=", own);
    first = wait_line(line, 0, 60);
    snprintf(line, sizeof(line), "I/ProcsTest: provider in %s at=1 before=", other);
    second = wait_line(line, 0, 60);
    CHECK(first >= 0 && second >= 0);
    if (first >= 0 && second >= 0) {
        const char *a = strstr(line_at(first), "before="), *b = strstr(line_at(second), "before=");
        CHECK(a && b && !strcmp(a, b) && !strstr(a, "ProcsTest"));
        if (a && b && strcmp(a, b)) say("  the lists differ: %s, %s", a, b);
    }
    /* Both processes have the app's shared library android.test.base, the other's scope too (issue #80). */
    snprintf(line, sizeof(line), "I/ProcsTest: junit in %s: yes", own);
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: junit in %s: yes", other);
    CHECK(wait_line(line, 0, 60) >= 0);
    /* Each process's Application is created with its own loader the thread's context class loader (ServiceLoader's). */
    snprintf(line, sizeof(line), "I/ProcsTest: context loader in %s: own", own);
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: context loader in %s: own", other);
    CHECK(wait_line(line, 0, 60) >= 0);
    providers_line(line, sizeof(line), far ? "far" : "main", "providers", own);
    CHECK(wait_line(line, 0, 60) >= 0);
    providers_line(line, sizeof(line), far ? "main" : "far", "providers", other);
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: %s removed its provider: first=", far ? "main" : "far");
    second = wait_line(line, 0, 60);
    CHECK(second >= 0 && !strstr(line_at(second), "first=ProcsTest")
          && strstr(line_at(second), " named=none digest=none(NoSuchAlgorithmException) digestNamed=none(NoSuchProviderException)"));
    /* A context made from an activity's (of another configuration, the package's own again) is its process's. */
    snprintf(line, sizeof(line), "I/ProcsTest: main derived config=megler.test.procs#1 loader=true package=megler.test.procs#1 loader=true");
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(line, sizeof(line), "I/ProcsTest: far derived config=megler.test.procs:far#1 loader=true package=megler.test.procs:far#1 loader=true");
    CHECK(wait_line(line, 0, 60) >= 0);
    snprintf(made, sizeof(made), "providers after %s removed its:", far ? "Main" : "Far");
    providers_line(line, sizeof(line), far ? "far" : "main", made, own);
    CHECK(wait_line(line, 0, 60) >= 0);
    /* The own process's receiver hears the broadcast; the other process's is not run. */
    snprintf(line, sizeof(line), "I/ProcsTest: %s process=%s", far ? "far-receiver" : "near-receiver", own);
    CHECK(wait_line(line, 0, 60) >= 0);
    CHECK(find_line(far ? "I/ProcsTest: near-receiver" : "I/ProcsTest: far-receiver", 0) < 0);
    CHECK(wait_line(far ? "I/ProcsTest: far onDestroy" : "I/ProcsTest: main onDestroy", 0, 60) >= 0);
    /*
     * Then Broken, in ":broken", whose Application throws: that process ends as it crashes on Android -- its FATAL EXCEPTION
     * -- Broken is not made, the first activity hears RESULT_CANCELED (0) and finishes, and the app goes on to its end.
     */
    second = wait_line("I/ProcsTest: application made in megler.test.procs:broken #1", 0, 120);
    CHECK(second >= 0);
    CHECK(wait_line("E/AndroidRuntime: FATAL EXCEPTION: main", second, 60) > second && find_line("Process: megler.test.procs:broken, PID: ", second) > second
          && find_line("Unable to create application megler.test.procs.App: java.lang.IllegalStateException: procs: the Application of :broken fails on purpose", second) > second);
    CHECK(wait_line("E/Megler: starting megler.test.procs.Broken failed: process megler.test.procs:broken ended as its Application was made", second, 60) > second);
    /*
     * A provider of each process called with objects of the app's own classes, a Parcelable, a list of them, a Serializable and a map of those, and answering with such; and a message sent through
     * the Messenger it gave: each reader has them of its own process's classes (UC Browser's ":resident" could not cast what its main process called it with).
     */
    {
        const char *const asked[] = { "megler.test.procs", "megler.test.procs:far" };
        int k;
        /* (Started as ":far", the app has the package's own process's provider made in that one.) */
        for (k = far ? 1 : 0; k < 2; k++) {
            snprintf(line, sizeof(line), "I/ProcsTest: asked in %s: made by %s, listed by %s, said by %s, mapped by %s", asked[k], own, own, own, own);
            CHECK(wait_line(line, 0, 120) >= 0);
            snprintf(line, sizeof(line), "I/ProcsTest: answered in %s: made by %s, listed by %s, said by %s, mapped by %s", own, asked[k], asked[k], asked[k], asked[k]);
            CHECK(wait_line(line, 0, 60) >= 0);
            snprintf(line, sizeof(line), "I/ProcsTest: told in %s: made by %s, listed by %s, said by %s, mapped by %s", asked[k], own, own, own, own);
            CHECK(wait_line(line, 0, 60) >= 0);
        }
        CHECK(find_line("; what it asked with is another", 0) < 0 && find_line(": java.lang.ClassCastException", 0) < 0);
    }
    snprintf(line, sizeof(line), "I/ProcsTest: %s heard Broken: 0 null", far ? "far" : "main");
    CHECK(wait_line(line, second, 60) > second);
    /* Threads made by four threads at the same time, while two look for a security provider (Shown.threadsAtOnce): dvm/mg_dvm_art.c, code_process_art. */
    snprintf(line, sizeof(line), "I/ProcsTest: %s threads at once: 1000 of 1000, providers found meanwhile: true", far ? "far" : "main");
    CHECK(wait_line(line, second, 120) > second);
    /*
     * Then an activity of each process started from the other's code with an object of the app's own class among its extras, and
     * sent another in a second intent: each is of the receiving process's class (Seen; WeChat's WebViewStubProxyUI, report #337).
     */
    CHECK(wait_line("I/ProcsTest: seen in megler.test.procs: made from megler.test.procs:far", second, 60) > second);
    CHECK(wait_line("I/ProcsTest: seen in megler.test.procs: told from megler.test.procs:far", second, 60) > second);
    CHECK(wait_line("I/ProcsTest: seen in megler.test.procs:far: made from megler.test.procs", second, 60) > second);
    CHECK(wait_line("I/ProcsTest: seen in megler.test.procs:far: told from megler.test.procs", second, 60) > second);
    /*
     * Then Exiting, in ":exiting", whose onDestroy calls System.exit(0) as Gecko's child processes do (issue #32): that process
     * ends alone, as on Android -- the app goes on, with no FATAL EXCEPTION -- and Exiting bound again is in a fresh
     * ":exiting", its Application made again as the first of its process, which a start asking it to end ends too, with
     * Process.killProcess of its own pid, which does not return: its client hears it disconnected. A third one has a thread
     * hand an exception to its handler, as kotlinx.coroutines does with one nobody handles: the process's default handler,
     * the app's of that process over the platform's, has it, and the process ends alone. It was the last handler any process
     * had set, over those of the others, and the app's own ended the app (Bilibili concept, issue #141).
     */
    third = wait_line("I/ProcsTest: exiting-service onDestroy in megler.test.procs:exiting", second, 60);
    CHECK(third > second);
    CHECK(wait_line("I/Megler: process megler.test.procs:exiting (pid ", third, 60) > third && wait_line(") ends: its code called exit(0)", third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: %s alive after :exiting ended", far ? "far" : "main");
    CHECK(wait_line(line, third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: %s bound .Exiting", far ? "far" : "main");
    CHECK(wait_line(line, third, 60) > third);
    CHECK(wait_line("I/ProcsTest: exiting-service started in megler.test.procs:exiting exit=true", third, 60) > third);
    CHECK(wait_line("I/ProcsTest: exiting-service there still", third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: %s disconnected .Exiting", far ? "far" : "main");
    CHECK(wait_line(line, third, 60) > third);
    CHECK(wait_line("I/ProcsTest: handler of megler.test.procs:exiting told of Coroutine in megler.test.procs:exiting: procs: handed over on purpose", third, 60) > third);
    CHECK(wait_line(") ends: its thread Coroutine ended with an uncaught exception", third, 60) > third);
    snprintf(made, sizeof(made), "I/ProcsTest: %s handler=%s", far ? "far" : "main", own);
    CHECK(wait_line(made, third, 60) > third);
    CHECK(count_lines(line) == 2);
    CHECK(count_lines(") ends: its code called exit(0)") == 1 && count_lines(") ends: Process.killProcess") == 1);
    /*
     * Then a thread of the other process -- not isolated -- throws to its end: that process ends, as on Android, and the first
     * activity, bound to its service since the start, hears it disconnected and finishes. Fennec's GPU process went on with
     * no Gecko after its Gecko thread faulted, and the browser was never told (issue #93). Its process's default handler is
     * told first, and a thread before it that has a handler of its own ended nothing.
     */
    snprintf(line, sizeof(line), "I/ProcsTest: %s kept Kept: procs: kept on purpose", far ? "near-service" : "far-service");
    CHECK(wait_line(line, third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: %s throws on a thread in %s", far ? "near-service" : "far-service", other);
    CHECK(wait_line(line, third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: handler of %s told of Thrower in %s: procs: a thread of %s throws on purpose", other, other, other);
    CHECK(wait_line(line, third, 60) > third);
    CHECK(wait_line("thread Thrower ended with an uncaught exception; its process ends with it, as on Android", third, 60) > third);
    CHECK(wait_line(") ends: its thread Thrower ended with an uncaught exception", third, 60) > third);
    snprintf(line, sizeof(line), "I/ProcsTest: %s disconnected %s", far ? "far" : "main", far ? ".Near" : ".FarService");
    CHECK(wait_line(line, third, 60) > third);
    CHECK(count_lines("I/ProcsTest: application made in megler.test.procs:exiting #1") == 3);
    CHECK(find_line("exiting-service FAILED", 0) < 0);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0);
    if (g_exited) say("  the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    else say("  the app did not end with its first activity");
    /* (Broken's, and of the two threads that threw to their ends; the one handed over goes to no log but its handler's.) */
    CHECK(find_line("I/ProcsTest: broken made", 0) < 0 && count_lines("FATAL EXCEPTION") == 3);
    snprintf(line, sizeof(line), "Process: %s, PID: 3000", other);
    CHECK(find_line("E/AndroidRuntime: FATAL EXCEPTION: Kept", third) > third && find_line("E/AndroidRuntime: FATAL EXCEPTION: Thrower", third) > third
          && find_line(line, third) > third);
    /* Each process found the platform's handler as it started, set its own over it, and no handler was told of another's. */
    CHECK(count_lines("I/ProcsTest: handler in ") == 6 && count_lines(" found=the platform's set=megler.test.procs") == 6);
    CHECK(count_lines("I/ProcsTest: handler of ") == 2);
    /* One Application in each process, and no other process named; started for Far, its launcher activity came second. */
    CHECK(count_lines("I/ProcsTest: application made in ") == 6);
    /* No DEX file the processes' loaders opened had ART say "Unsupported class loader" for its loader (the class loader
       context of each: megler.ServiceClassLoader is a PathClassLoader to ART, patch-art.py "svcloader"). */
    if (mg_artvm_routed()) CHECK(find_line("Unsupported class loader", 0) < 0);
    /*
     * The addresses said as each other process started (bionic/mg_libc_mem.c, mg_mmap_census_line); and under ART the APK's
     * DEX, stored (the app's file dex-stored, as Google Play's apps have it), mapped by each process's loader, is the one
     * copy-on-write view (cow_again): Instagram's ":fbns" mapped its 196 MB of DEX a second time (issue #296).
     */
    {
        const int k = find_line("memory: the addresses as process ", 0);
        CHECK(k >= 0);
        if (k >= 0) say("  %.200s", strstr(line_at(k), "memory: "));
        if (mg_artvm_routed()) {
            CHECK(mg_mmap_cow_again() >= 1);
            say("  the APK's DEX mapped again by another process's loader, given the view there was: %u time(s)", (unsigned)mg_mmap_cow_again());
        }
    }
    if (far) CHECK(find_line("D/Megler: launch megler.test.procs.Far", 0) >= 0 && find_line("D/Megler: launch megler.test.procs.Far", 0) < find_line("D/Megler: launch megler.test.procs.Main", 0));
    else CHECK(find_line("the app runs as the process", 0) < 0);
    CHECK(find_line(" FAILED", 0) < 0);
    if (g_failed) {
        say_app_lines("/ProcsTest: ");
        say_app_lines("/Megler: ");
    }
    return g_failed;
}

/*
 * `kept` (core/tests/app/kept): an app that the system ends out of the user's sight comes back on the page it was on (megler.KeptTask), as an Android app does whose process Android ended. Seventeen runs over
 * one data folder, each a process of its own; one that is ended so ends with its app running, no word said to it (g_left_running), and the next is told of it or not (megler_run_config.ended_unseen).
 *
 * `leaves`: Splash, which keeps no history, opens First and is gone, First opens Second for a result, and the window is hidden: each page has saved its state, and the task is kept. `comes`: Second is
 * there again with what was typed into it, its bold word, its box and its own objects, First not made; it finishes, and First is made from its state and has the result before it is in front. `closed`:
 * the same, the user having closed the app: from Splash. `asked`: another app asks for Third: it comes over the pages the task has, none of which is made until it finishes; then Second finishes with
 * nobody looking, and First, not made still, has its result to come. `result`: First is made, and has it. `fails`: First cannot take its state: the app is started again from its first page. `over`,
 * `seen`: a page that leaves the one under it to be seen: both are made. `goes`: both finish as they are made from their states, and the app, of which nothing is left, is started again from its first page. And `clears`: a page started with FLAG_ACTIVITY_NEW_TASK and _CLEAR_TASK is the root of a task begun again, those that were in
 * it gone; it finishes, and with it the app. `kills`, `killed`: Second ends the process over First, and the app is started again for First, which has its state, and no result.
 * `quits`: Second ends the process with nobody looking, and `breaks` comes back on it all the same; an exception ends it there, again unseen, and `broken` comes back on First, the one on top having gone
 * with it. `notes`, `noted`: a notification of First's whose page is Second with First above it (TaskStackBuilder), pressed after the user has closed the app: Second comes, and First is made as it finishes.
 */
enum { KEPT_LEAVES = 1, KEPT_COMES, KEPT_CLOSED, KEPT_ASKED, KEPT_RESULT, KEPT_FAILS, KEPT_OVER, KEPT_SEEN, KEPT_GOES, KEPT_CLEARS, KEPT_KILLS, KEPT_KILLED, KEPT_QUITS, KEPT_BREAKS, KEPT_BROKEN, KEPT_NOTES, KEPT_NOTED };
static int g_kept_run;
static bool g_left_running;                    /* the app is not stopped at the run's end: the process ends under it */

static char *kept_path(const char *name) { return mg_sprintf("%s/apps/megler.test.kept/data/%s", megler_data_dir(), name); }
static bool kept_there(const char *name)
{
    char *path = kept_path(name);
    mg_stat st;
    const bool there = mg_path_stat(path, &st, NULL);
    free(path);
    return there;
}
/* What tells the app how to be: a file of that name in its data folder, or none. */
static void kept_tell(const char *name, bool on)
{
    char *path = kept_path(name), *dir = kept_path(".");
    mg_path_mkdirs(dir);
    if (on) {
        FILE *f = fopen(path, "wb");
        CHECK(f != NULL);
        if (f) fclose(f);
    } else {
        remove(path);
    }
    free(dir);
    free(path);
}

static int run_kept(void)
{
    static const char k_first[] = "text 'typed into the first', bold 0-5, ticked true, root: true", k_second[] = "text 'typed into the second', bold 0-5, ticked true, root: false";
    static const char k_state[] = "mark 7:%s, marks [2:two, 3:three], words [serializable], number 42, binder null, asked with ";
    char line[400], state[200];
    int at = -1, tries;
    const int run = g_kept_run;
    const bool ends = run == KEPT_FAILS || run == KEPT_GOES || run == KEPT_CLEARS || run == KEPT_KILLS || run == KEPT_QUITS || run == KEPT_BREAKS;
    say("  run %d: %s", run, g_ended_unseen == MEGLER_ENDED_UNSEEN ? "after the system ended the app out of sight" : "after the user closed it, or none before");
    /* (The task is taken up before any of the app's code runs, its Application's too.) */
    if (run == KEPT_COMES || run == KEPT_ASKED)
        expect_line("I/Megler: the system had ended the app out of sight: it comes back on megler.test.kept.Second, with 1 under it", &at, 120);
    if (run == KEPT_RESULT || run == KEPT_FAILS) expect_line("I/Megler: the system had ended the app out of sight: it comes back on megler.test.kept.First", &at, 120);
    if (run == KEPT_SEEN || run == KEPT_GOES) expect_line("I/Megler: the system had ended the app out of sight: it comes back on megler.test.kept.Over, with 1 under it", &at, 120);
    if (run == KEPT_KILLED) expect_line("I/Megler: the app is started again: it comes back on megler.test.kept.First", &at, 120);
    if (run == KEPT_BREAKS) expect_line("I/Megler: the app had ended itself out of sight: it comes back on megler.test.kept.Second, with 1 under it", &at, 120);
    if (run == KEPT_BROKEN) expect_line("I/Megler: the app had ended for an exception out of sight: it comes back on megler.test.kept.First", &at, 120);
    expect_line("I/KeptTest: a process begins", &at, 120);
    if (run == KEPT_LEAVES || run == KEPT_CLOSED || run == KEPT_OVER || run == KEPT_CLEARS || run == KEPT_KILLS || run == KEPT_QUITS || run == KEPT_NOTES) {
        CHECK(find_line("ended the app out of sight", 0) < 0);
        expect_line("I/KeptTest: splash made, with a state: false, no history: true", &at, 60);
        expect_line("I/KeptTest: first made, with a state: false, asked with 1:asked, by null, root: false", &at, 60);
        expect_line("I/Megler: megler.test.kept.Splash keeps no history: it is finished as another covers it", &at, 60);
        expect_line("I/KeptTest: splash gone, finishing: true", &at, 60);
        /* (In front, nothing is kept.) */
        CHECK(!kept_there(".megler-task"));
    }
    if (run == KEPT_LEAVES || run == KEPT_CLOSED) {
        expect_line("I/KeptTest: second made, with a state: false, asked with 4:asked too, by .First, root: false", &at, 60);
        expect_line("I/KeptTest: second in front: start ", &at, 60);
        /* As a page that covers it takes it off the screen it saves its state, after onStop (an app made for Android 9 and later). */
        expect_line("I/KeptTest: first stopped, saved before it: false", &at, 60);
        expect_line("I/KeptTest: first saves its state", &at, 60);
        megler_set_paused(true);
        expect_line("I/KeptTest: second stopped, saved before it: false", &at, 60);
        expect_line("I/KeptTest: second saves its state", &at, 60);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Second, ", &at, 60);
    } else if (run == KEPT_COMES) {
        expect_line("I/Megler: comes back: megler.test.kept.Second, from the state it saved before the system ended the app", &at, 60);
        snprintf(state, sizeof(state), k_state, "second");
        snprintf(line, sizeof(line), "I/KeptTest: second made, with a state: true, %s4:asked too, by .First, root: false", state);
        expect_line(line, &at, 60);
        snprintf(line, sizeof(line), "I/KeptTest: second in front: start restored %s", k_second);
        expect_line(line, &at, 60);
        mg_sleep_ns(500000000ull);
        CHECK(find_line("I/KeptTest: first", 0) < 0 && find_line("I/KeptTest: splash", 0) < 0 && !kept_there(".megler-task"));
        kept_tell("finish", true);
        expect_line("I/Megler: comes back: megler.test.kept.First, from the state it saved before the system ended the app", &at, 60);
        snprintf(state, sizeof(state), k_state, "first");
        snprintf(line, sizeof(line), "I/KeptTest: first made, with a state: true, %s1:asked, by null, root: true", state);
        expect_line(line, &at, 60);
        snprintf(line, sizeof(line), "I/KeptTest: first in front: start restored result 11/-1/carried %s", k_first);
        expect_line(line, &at, 60);
        expect_line("I/KeptTest: second gone, finishing: true", &at, 60);
        kept_tell("finish", false);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
        /* In front again it is the app as it is that counts. */
        megler_set_paused(false);
        expect_line("I/KeptTest: first in front: start text", &at, 60);
        CHECK(!kept_there(".megler-task"));
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
    } else if (run == KEPT_ASKED) {
        expect_line("I/KeptTest: third made, with a state: false, asked with null, by null, root: false", &at, 60);
        expect_line("I/KeptTest: third in front: start ", &at, 60);
        CHECK(find_line("I/KeptTest: second", 0) < 0 && find_line("I/KeptTest: first", 0) < 0);
        snprintf(line, sizeof(line), "I/KeptTest: second in front: start restored %s", k_second);
        expect_line(line, &at, 60);
        CHECK(find_line("I/KeptTest: first", 0) < 0);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Second, ", &at, 60);
        /* It finishes with nobody looking: the page under it is not made for that, and has the result to come. */
        kept_tell("finish", true);
        expect_line("I/KeptTest: second gone, finishing: true", &at, 60);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
        CHECK(find_line("I/KeptTest: first", 0) < 0);
        kept_tell("finish", false);
    } else if (run == KEPT_RESULT) {
        snprintf(line, sizeof(line), "I/KeptTest: first in front: start restored result 11/-1/carried %s", k_first);
        expect_line(line, &at, 60);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
    } else if (run == KEPT_FAILS) {
        expect_line("I/Megler: comes back: megler.test.kept.First, from the state it saved before the system ended the app", &at, 120);
        expect_line("the app ends as it comes back on the page it was on: it is started again, from its first page", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for its first page (megler_restart_asked)", &at, 60);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && megler_restart_asked() && !kept_there(".megler-task"));
        kept_tell("fails", false);
    } else if (run == KEPT_OVER) {
        expect_line("I/KeptTest: over in front: start ", &at, 60);
        mg_sleep_ns(500000000ull);
        CHECK(find_line("I/KeptTest: first stopped", 0) < 0);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Over, ", &at, 60);
    } else if (run == KEPT_SEEN) {
        expect_line("I/KeptTest: over in front: start restored text 'typed into the one over', bold 0-5, ticked true, root: false", &at, 120);
        snprintf(line, sizeof(line), "I/KeptTest: first in front: start restored %s", k_first);
        expect_line(line, &at, 60);
        mg_sleep_ns(300000000ull);
        CHECK(find_line("I/KeptTest: first stopped", 0) < 0 && find_line("I/KeptTest: over stopped", 0) < 0);
        kept_tell("over", false);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Over, ", &at, 60);
    }
    if (run == KEPT_GOES) {
        expect_line("the pages the app came back on have finished by themselves, and nothing is left of it: it is started again, from its first page", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for its first page (megler_restart_asked)", &at, 60);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && megler_restart_asked() && !kept_there(".megler-task") && find_line("I/KeptTest: splash", 0) < 0);
        kept_tell("goes", false);
    }
    if (run == KEPT_CLEARS) {
        expect_line("I/KeptTest: second in front: start ", &at, 60);
        kept_tell("finish", true);
        expect_line("I/KeptTest: third made, with a state: false, asked with null, by null, root: true", &at, 60);
        expect_line("I/KeptTest: third in front: start ", &at, 60);
        expect_line("I/KeptTest: second gone, finishing: true", &at, 60);
        expect_line("I/KeptTest: first gone, finishing: true", &at, 60);
        expect_line("I/KeptTest: third gone, finishing: true", &at, 60);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && g_status == 0 && !g_reason[0] && !megler_restart_asked() && !kept_there(".megler-task"));
        CHECK(count_lines("I/KeptTest: first made") == 1 && count_lines("I/KeptTest: second made") == 1);
        kept_tell("clears", false);
        kept_tell("finish", false);
    }
    if (run == KEPT_KILLS) {
        expect_line("I/KeptTest: second in front: start ", &at, 60);
        expect_line("I/KeptTest: first saves its state", &at, 60);
        kept_tell("finish", true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
        expect_line("I/Megler: the app's process megler.test.kept ends (exit 0) with megler.test.kept.First under the page on top: the app is started again for it", &at, 60);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && g_status == 0 && megler_restart_asked() && kept_there(".megler-task"));
        kept_tell("kills", false);
        kept_tell("finish", false);
    } else if (run == KEPT_QUITS || run == KEPT_BREAKS) {
        const char *how = run == KEPT_QUITS ? "quits" : "breaks";
        if (run == KEPT_QUITS) {
            expect_line("I/KeptTest: second in front: start ", &at, 60);
        } else {
            snprintf(line, sizeof(line), "I/KeptTest: second in front: start restored %s", k_second);
            expect_line(line, &at, 60);
        }
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Second, ", &at, 60);
        kept_tell(how, true);
        kept_tell("finish", true);
        expect_line(run == KEPT_QUITS ? "I/Megler: the app ends its process while nobody sees it: it comes back on the page it was on"
                                      : "I/Megler: the app ends for an exception while nobody sees it: it comes back on the page under the one it was on", &at, 60);
        for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
        CHECK(g_exited && !megler_restart_asked() && kept_there(".megler-task"));
        kept_tell(how, false);
        kept_tell("finish", false);
    } else if (run == KEPT_NOTES) {
        FILE *f;
        char *path = kept_path("note-key");
        expect_line("I/KeptTest: second in front: start ", &at, 60);
        CHECK(wait_line("phone: shows Second ", 0, 60) >= 0 && g_nnotices == 1);
        f = fopen(path, "wb");
        CHECK(f != NULL);
        if (f) {
            fputs(g_notices[0].key, f);
            fclose(f);
        }
        free(path);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 2 pages, the one on top megler.test.kept.Second, ", &at, 60);
        kept_tell("notes", false);
    } else if (run == KEPT_NOTED) {
        at = -1;
        expect_line("I/KeptTest: second made, with a state: false, asked with 9:noted, by null, root: false", &at, 120);
        expect_line("I/KeptTest: second in front: start ", &at, 60);
        CHECK(find_line("a notification of an earlier run was pressed: its page is opened", 0) >= 0);
        kept_tell("finish", true);
        expect_line("I/Megler: made as it comes to the front: megler.test.kept.First, which was started with those over it", &at, 60);
        expect_line("I/KeptTest: first made, with a state: false, asked with 8:above, by null, root: true", &at, 60);
        expect_line("I/KeptTest: first in front: start ", &at, 60);
        kept_tell("finish", false);
        kept_tell("noted", false);
        kept_tell("note-key", false);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
    } else if (run == KEPT_BROKEN) {
        snprintf(line, sizeof(line), "I/KeptTest: first in front: start restored result 11/0/null %s", k_first);
        expect_line(line, &at, 60);
        CHECK(find_line("I/KeptTest: second", 0) < 0);
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
    } else if (run == KEPT_KILLED) {
        snprintf(line, sizeof(line), "I/KeptTest: first in front: start restored result 11/0/null %s", k_first);
        expect_line(line, &at, 60);
        CHECK(find_line("I/KeptTest: splash", 0) < 0 && !megler_restart_asked());
        megler_set_paused(true);
        expect_line("I/Megler: the task is kept: 1 page, megler.test.kept.First, ", &at, 60);
    }
    if (!ends) CHECK(kept_there(".megler-task") && count_lines("I/KeptTest: a process begins") == 1 && running());
    if (!ends) CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    if (g_failed) {
        say_app_lines("/KeptTest: ");
        say_app_lines("/Megler: ");
    }
    /* (The process ends with the app out of sight in it, as Windows ends one: nothing is told.) */
    g_left_running = !ends;
    return g_failed;
}

/*
 * `stack` (core/tests/app/stack): the ways through an app's pages, which it goes itself (its Scenes), holding what each page was called with against what Android 14 calls: a result, right away and from
 * one that finished under another, one cleared from above another or finished by its asker; up to the page the manifest names; several started at once, of which the last alone is made; a
 * notification's with those that lead to it; and what its user must allow it on a page of Android's Settings: to modify those, and to put a service's window over everything.
 */
static int run_stack(void)
{
    static const char *const scenes[] = { "answers", "answers-from-under", "cleared", "finished-by-its-asker", "up-over-two", "up-to-a-new-one", "up-to-none", "several", "with-its-parents", "if-needed", "made-again-twice", "all-at-once" };
    char line[80];
    int at = -1;
    size_t i;
    for (i = 0; i < MG_COUNT(scenes); i++) {
        snprintf(line, sizeof(line), "I/StackTest: %s ok", scenes[i]);
        CHECK(wait_line(line, 0, 90) >= 0);
    }
    /* A page that finishes while the app is out of sight: the one under it is not brought to the front there, unseen, and is once the app is seen again. */
    {
        int hidden = wait_line("I/StackTest: to be hidden", 0, 60), gone;
        CHECK(hidden >= 0);
        megler_set_paused(true);
        gone = wait_line("I/StackTest:   Deep.onDestroy", hidden, 30);
        CHECK(gone >= 0);
        mg_sleep_ns(700000000ull);
        CHECK(find_line("I/StackTest:   List.onRestart", hidden) < 0 && find_line("I/StackTest:   List.onResume", hidden) < 0);
        megler_set_paused(false);
        CHECK(wait_line("I/StackTest: finishes-unseen ok", 0, 60) >= 0);
        CHECK(wait_line("I/StackTest: may-modify-settings ok", 0, 60) >= 0);
    }
    /* The service's window came first; a page and a dialog of its own came after, and lie under it. A touch there is its, and Back the page's. */
    CHECK(wait_line("I/StackTest: the page: Modify system settings: Allow modifying system settings, on false", 0, 60) >= 0);
    CHECK(wait_line("I/StackTest: the page: Display over other apps: Allow display over other apps, on false", 0, 60) >= 0);
    CHECK(wait_line("I/StackTest: over a page and its dialog", 0, 60) >= 0);
    CHECK(pixel_shown(240, 400, 0x00c040, 20));
    tap(240, 400);
    CHECK(wait_line("I/StackTest: the window over everything was tapped", 0, 20) >= 0);
    CHECK(pixel_shown(240, 400, 0x00c040, 5));
    megler_back(400, 10000);
    CHECK(wait_line("I/StackTest: over-everything ok", 0, 60) >= 0);
    CHECK(wait_line("I/StackTest: nothing-over-it ok", 0, 60) >= 0);
    /* Dialogs that fill the screen, between the phone's bars or under them; and what the first paints in the place of what is behind it dims the page, which is white. */
    CHECK(wait_line("I/StackTest: to have bars", 0, 60) >= 0);
    megler_set_insets(0, 60, 0, 90);
    CHECK(wait_line("I/StackTest: a sheet over the page", 0, 60) >= 0);
    CHECK(pixel_shown(240, 400, 0x7f7f7f, 1));
    write_picture("stack-a-sheet");
    CHECK(wait_line("I/StackTest: fills-the-screen ok", 0, 60) >= 0);
    megler_set_insets(0, 0, 0, 0);
    expect_line("I/StackTest: done failed=0", &at, 60);
    if (g_failed) say_app_lines("/StackTest: ");
    return g_failed;
}

/* `phoenix`'s run: 1, 2 or 3 (the script's first, second, third), 4 (`stale`), 5 or 6 (`kills`, `killed`), 7 or 8 (`covers`, `covered`). */
static int g_phoenix_run;

/* Whether the record the app is started again from is in the shared folder (megler.Restarts). */
static bool phoenix_record(void)
{
    char *path = mg_sprintf("%s/services/data/intents/megler.test.phoenix/restart", megler_storage_dir());
    mg_stat st;
    bool there = mg_path_stat(path, &st, NULL);
    free(path);
    return there;
}

/* Big-endian, as Java's DataOutputStream writes. */
static size_t be_put(u8 *b, u64 v, int bytes)
{
    int k;
    for (k = 0; k < bytes; k++) b[k] = (u8)(v >> (8 * (bytes - 1 - k)));
    return (size_t)bytes;
}

/*
 * The fourth run's record (the script's `stale`): one that asks for Rebirth, written two minutes ago, as by a process whose
 * restart the shell could not make -- in megler.Restarts' form: its magic and version, the time, the count in a row, the
 * process that ended, and its one activity (with no intent: the age is looked at first).
 */
static void phoenix_stale_record(void)
{
    static const char ended[] = "megler.test.phoenix", cls[] = "megler.test.phoenix.Rebirth";
    char *dir = mg_sprintf("%s/services/data/intents/megler.test.phoenix", megler_storage_dir()), *path = mg_sprintf("%s/restart", dir);
    u8 b[160];
    size_t n = 0;
    FILE *f;
    n += be_put(b + n, 0x4D675273, 4);
    n += be_put(b + n, 1, 4);
    n += be_put(b + n, (u64)time(NULL) * 1000ull - 120000ull, 8);
    n += be_put(b + n, 1, 4);
    n += be_put(b + n, sizeof(ended) - 1, 2);
    memcpy(b + n, ended, sizeof(ended) - 1);
    n += sizeof(ended) - 1;
    n += be_put(b + n, 1, 4);
    n += be_put(b + n, sizeof(cls) - 1, 2);
    memcpy(b + n, cls, sizeof(cls) - 1);
    n += sizeof(cls) - 1;
    n += be_put(b + n, 0, 4);
    mg_path_mkdirs(dir);
    f = fopen(path, "wb");
    CHECK(f != NULL);
    if (f) {
        CHECK(fwrite(b, 1, n, f) == n);
        fclose(f);
    }
    free(dir);
    free(path);
}

/*
 * `phoenix` (core/tests/app/phoenix): an app that restarts its own process as ProcessPhoenix 1.x does, as Viber does
 * (0.1.0.758) -- three runs over one data folder, each a process of its own, as the shell starts the app again (the core
 * stays past the app's exit here: mg_guest_exit_stays). First, from the launcher: Main starts Rebirth, of ":phoenix", from
 * the Application's context and calls Runtime.exit(0) before Rebirth is made; the app ends with status 0, asks to be
 * started again (megler_restart_asked), Rebirth's intent written in the shared folder, and Rebirth was not made. Second:
 * the app runs as ":phoenix" for Rebirth, with Rebirth's intent whole -- its extras' list of intents, the one to start
 * again marked as reborn -- in place of the launcher activity; Rebirth starts that intent, finishes, exits, and the app
 * asks again, for Main. Third: the app runs as its main process for Main, given the intent Rebirth started (its extras and
 * its flags), which ends the process with nothing to come: the app ends, not to be started again, the record taken. Fourth
 * (`stale`): a record of two minutes ago, as from a process the shell could not start again, is not taken -- the app starts
 * from its launcher, and restarts itself anew.
 *
 * And ProcessPhoenix 3's way, two runs over a folder of their own (`kills`, `killed`; Aurora Store's): Main starts Rebirth and stays, Rebirth ends Main's process by its pid, goes on -- it starts
 * the intent --, finishes and exits; the app asks for Main at once. Then the app runs for Main, one start after the first.
 *
 * And a process ended by the page on top of another of its own, two runs over a folder of their own (`covers`, `covered`; Kuaishou's): Main opens Cover, which ends the process once Main has
 * stopped; the app asks for Main, as Android starts the process again for the activity below the one it has no state of. Then Main runs alone, ends the process, and the app ends.
 */
static int run_phoenix(void)
{
    int at = -1, tries;
    const int run = g_phoenix_run;
    const bool again = run != 3 && run != 6 && run != 8;
    say("  run %d: %s", run, run == 1 ? "from the launcher" : run == 2 ? "started again for Rebirth, of :phoenix" : run == 3 ? "started again for Main, by Rebirth"
                                       : run == 4 ? "from the launcher, a record of two minutes ago in the shared folder"
                                       : run == 5 ? "from the launcher, its process ended by Rebirth" : run == 6 ? "started again for Main, by the Rebirth that ended its process"
                                       : run == 7 ? "from the launcher, its process ended by the page over it" : "started again for Main, which a page that ended the process covered");
    if (run == 7) {
        CHECK(!phoenix_record());
        expect_line("I/PhoenixTest: main first in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: cover ends its process, main stopped: true in megler.test.phoenix", &at, 60);
        expect_line("I/Megler: the app's process megler.test.phoenix ends (exit 0) with megler.test.phoenix.Main under the page on top: the app is started again for it", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for megler.test.phoenix.Main (megler_restart_asked)", &at, 60);
    } else if (run == 8) {
        expect_line("I/Megler: the app is started again for megler.test.phoenix.Main, which its process megler.test.phoenix started as it ended", &at, 120);
        expect_line("I/PhoenixTest: main first in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main, once covered, ends alone, task-root=true", &at, 60);
        CHECK(find_line("D/Megler: launch megler.test.phoenix.Cover", 0) < 0);
    } else if (run == 5) {
        CHECK(!phoenix_record());
        expect_line("I/PhoenixTest: main first in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main started Rebirth and leaves its end to it", &at, 60);
        expect_line("I/PhoenixTest: application made in megler.test.phoenix:phoenix", &at, 120);
        expect_line("I/PhoenixTest: rebirth in megler.test.phoenix:phoenix intents=1 next=megler.test.phoenix.Main reborn=1 note=carried", &at, 120);
        expect_line("I/Megler: Process.killProcess: the process megler.test.phoenix:phoenix ends the app's main process and goes on", &at, 60);
        expect_line("I/PhoenixTest: rebirth goes on, the main process 4242 ended; its own is another: true", &at, 60);
        expect_line("I/Megler: process megler.test.phoenix:phoenix (pid ", &at, 60);
        expect_line("I/Megler: the app's process megler.test.phoenix ends (exit 0) with megler.test.phoenix.Main to come: the app is started again for it", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for megler.test.phoenix.Main (megler_restart_asked)", &at, 60);
    } else if (run == 6) {
        expect_line("I/Megler: the app is started again for megler.test.phoenix.Main, which its process megler.test.phoenix started as it ended", &at, 120);
        CHECK(find_line("starts in a row)", 0) < 0);
        expect_line("I/PhoenixTest: application made in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main reborn=1 in megler.test.phoenix flags=0x8000 word=again task-root=true", &at, 120);
        expect_line("I/PhoenixTest: main ends with nothing to come", &at, 60);
    } else if (run == 4) {
        /* A record older than a minute is not taken: the app starts as from its launcher, and restarts itself anew. */
        expect_line("s ago to be started again for megler.test.phoenix.Rebirth: too long ago, the app starts as it would", &at, 120);
        CHECK(find_line("I/Megler: the app's process megler.test.phoenix asked 12", 0) >= 0);
        CHECK(!phoenix_record());
        expect_line("I/PhoenixTest: application made in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main first in megler.test.phoenix", &at, 60);
        expect_line("I/Megler: the app's process megler.test.phoenix ends (exit 0) with megler.test.phoenix.Rebirth to come: the app is started again for it", &at, 60);
    } else if (run == 1) {
        CHECK(!phoenix_record());
        expect_line("I/PhoenixTest: application made in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main first in megler.test.phoenix", &at, 60);
        expect_line("I/EventLog: sqlite_db_corrupt: /data/data/megler.test.phoenix/databases/viber_messages", &at, 60);
        expect_line("D/Megler: startActivity Intent { flg=0x10000000 cmp=megler.test.phoenix/.Rebirth (has extras) } -> megler.test.phoenix.Rebirth", &at, 60);
        expect_line("java: Runtime.exit(0)", &at, 60);
        expect_line("I/Megler: the app's process megler.test.phoenix ends (exit 0) with megler.test.phoenix.Rebirth to come: the app is started again for it", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for megler.test.phoenix.Rebirth (megler_restart_asked)", &at, 60);
    } else if (run == 2) {
        expect_line("I/Megler: the app is started again for megler.test.phoenix.Rebirth, which its process megler.test.phoenix started as it ended", &at, 120);
        expect_line("I/Megler: the app runs as the process megler.test.phoenix:phoenix, its first activity's (megler.test.phoenix.Rebirth);", &at, 60);
        expect_line("I/PhoenixTest: application made in megler.test.phoenix:phoenix", &at, 120);
        expect_line("I/PhoenixTest: rebirth in megler.test.phoenix:phoenix intents=1 next=megler.test.phoenix.Main reborn=1 note=carried flags=0x10000000", &at, 120);
        expect_line("I/Megler: the app's process megler.test.phoenix:phoenix ends (exit 0) with megler.test.phoenix.Main to come: the app is started again for it", &at, 60);
        expect_line("run: the app ends to be started again, a new process, for megler.test.phoenix.Main (megler_restart_asked)", &at, 60);
    } else {
        expect_line("I/Megler: the app is started again for megler.test.phoenix.Main, which its process megler.test.phoenix:phoenix started as it ended (2 starts in a row)", &at, 120);
        expect_line("I/PhoenixTest: application made in megler.test.phoenix", &at, 120);
        expect_line("I/PhoenixTest: main reborn=1 in megler.test.phoenix flags=0x8000 word=again task-root=true", &at, 120);
        expect_line("I/PhoenixTest: main ends with nothing to come", &at, 60);
        expect_line("java: Runtime.exit(0)", &at, 60);
    }
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0 && !g_reason[0]);
    if (g_exited) say("  the app ended with status %d%s%s%s", g_status, g_reason[0] ? ": " : "", g_reason, megler_restart_asked() ? ", to be started again" : "");
    else say("  the app did not end");
    /* Started again after the first two, for what they left in the shared folder; not after the third, which took it. */
    CHECK(megler_restart_asked() == again);
    CHECK(phoenix_record() == again);
    /* The activity to come was never made in the process that ended: Rebirth in the first run, Main in the second. */
    if (run == 1) CHECK(find_line("I/PhoenixTest: rebirth", 0) < 0 && find_line("D/Megler: launch megler.test.phoenix.Rebirth", 0) < 0);
    if (run == 2) CHECK(find_line("D/Megler: launch megler.test.phoenix.Main", 0) < 0 && find_line("I/PhoenixTest: main", 0) < 0);
    /* Started again, the app's first activity is the one it came back for, never its launcher's before it. */
    if (run == 2) CHECK(find_line("D/Megler: launch megler.test.phoenix.Rebirth", 0) >= 0);
    if (run == 3) CHECK(find_line("I/PhoenixTest: main first", 0) < 0 && count_lines("D/Megler: launch megler.test.phoenix.Main") == 1);
    if (run == 3) CHECK(find_line("the app's process megler.test.phoenix ends", 0) < 0);
    if (run == 5) CHECK(find_line("I/PhoenixTest: main reborn", 0) < 0);
    CHECK(count_lines("I/PhoenixTest: application made in ") == (run == 5 ? 2 : 1));
    CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    if (g_failed) {
        say_app_lines("/PhoenixTest: ");
        say_app_lines("/Megler: ");
    }
    return g_failed;
}

/* `push`: whether this is the run of the app that is opened by its user (the script's `opened`), not started for its messages. */
static bool g_push_opened;

/* A message in the app's folder as megler-push (or a shell) writes it: its values, and what `more` has besides. */
static void push_message(const char *name, int n, const char *more)
{
    char *dir = mg_sprintf("%s/services/data/push/megler.test.push", megler_storage_dir()), *path = mg_sprintf("%s/%s", dir, name);
    FILE *f;
    mg_path_mkdirs(dir);
    f = fopen(path, "wb");
    CHECK(f != NULL);
    if (f) {
        fprintf(f, "sfrom\t123456789\nsn\t%d\nigoogle.ttl\t2419200\nlgoogle.sent_time\t%lld\nsgoogle.message_id\t0:%d%%a\n%s", n, (long long)time(NULL) * 1000 - 7000, n, more);
        fclose(f);
    }
    free(dir);
    free(path);
}
static bool push_left(const char *name)
{
    char *path = mg_sprintf("%s/services/data/push/megler.test.push/%s", megler_storage_dir(), name);
    mg_stat st;
    const bool there = mg_path_stat(path, &st, NULL);
    free(path);
    return there;
}

/*
 * `push` (core/tests/app/push): Google's messages that the shell took in for the app (megler.h, MEGLER_PUSH_REQUEST; megler.Push). Started for three that wait, the app
 * has them in their order with their values as they were, says of itself that nobody sees it, makes no page, goes on while a service of its works, and ends with
 * nothing left to do. A file that is no message goes, one that is being written stays. Opened (`opened`), it hears of one as it runs, and stays.
 */
static int run_push(void)
{
    int at = -1, tries;
    CHECK(wait_line("I/PushTest: application made", 0, 120) >= 0);
    if (g_push_opened) {
        expect_line("I/PushTest: main", &at, 60);
        push_message("1767225600-0009", 9, "");
        megler_start_activity(MEGLER_PUSH_REQUEST);
        expect_line("I/PushTest: message to megler.test.push ordered=true importance=100 from=123456789:String google.message_id=0:9%a:String", &at, 30);
        expect_line("I/PushTest: done with 9", &at, 30);
        mg_sleep_ns(1500000000ull);
        CHECK(running() && !push_left("1767225600-0009") && find_line("the process ends", 0) < 0);
        return g_failed;
    }
    expect_line("I/PushTest: message to megler.test.push ordered=true importance=400 body=two<n>lines<t>and \\ \xd0\x9f:String from=123456789:String google.message_id=0:1%a:String google.sent_time=", &at, 60);
    CHECK(find_line("google.ttl=2419200:Integer n=1:String rawData=00ff10:byte[]", at) == at);
    expect_line("I/PushTest: message to megler.test.push ordered=true importance=400 does=work:String", &at, 30);
    CHECK(find_line(" n=2:String", at) == at);
    /* (The third as soon as the second is handed over: what a message has the app do takes nobody else's turn.) */
    expect_line("I/PushTest: message to megler.test.push ordered=true importance=", &at, 30);
    CHECK(find_line(" n=3:String", at) == at);
    CHECK(wait_line("I/PushTest: work begins", 0, 30) >= 0);
    CHECK(wait_line("I/PushTest: done with 3", 0, 30) >= 0 && count_lines("I/PushTest: done with ") == 3);
    CHECK(find_line("I/MeglerPush: 3 messages of Google's for the app, the oldest sent ", 0) >= 0);
    CHECK(find_line("W/MeglerPush: a message that is none", 0) < 0 && !push_left("1767225600-0001") && !push_left("1767225600-0002") && !push_left("1767225600-0003")
          && !push_left("1767225600-0004") && push_left("1767225600-0005.new"));
    expect_line("I/PushTest: work is done", &at, 40);
    expect_line("I/MeglerPush: started for its messages, and quiet for ", &at, 40);
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(!running());
    CHECK(find_line("I/PushTest: main", 0) < 0 && find_line("D/Megler: launch ", 0) < 0 && find_line("FATAL EXCEPTION", 0) < 0);
    if (g_failed) {
        say_app_lines("/PushTest: ");
        say_app_lines("/MeglerPush: ");
        say_app_lines("/Megler: ");
    }
    return g_failed;
}

/*
 * `forks` (core/tests/app/forks): copies of an app's process made by its native code -- a child that ends, one that works
 * (memory, text, the time, a mapping, a thread), a pipe, a file, a child that traces its parent as PairIP's does -- on a
 * quiet app and under load (threads that allocate, the collector, threads starting), and one that lives on beside 100 MB of
 * the app's. A copy that hangs is killed after 10 s and counted.
 */
static int run_forks(void)
{
    static const char *const steps[] = {
        "a child that ends", "a child that works", "a pipe from the child", "a file by the child", "a child that traces its parent",
        "under load: a child that ends", "under load: a child that works", "under load: a pipe", "under load: a trace",
        "a child that lives 5 s, the app 100 MB more",
    };
    size_t i;
    CHECK(wait_line("I/forks: done: ", 0, 600) >= 0);
    for (i = 0; i < sizeof(steps) / sizeof(steps[0]); i++) {
        char line[160];
        snprintf(line, sizeof(line), "I/forks: %s: ok", steps[i]);
        CHECK(find_line(line, 0) >= 0);
    }
    CHECK(find_line("I/forks: done: 0 failed", 0) >= 0);
    CHECK(running());
    return 0;
}

/*
 * `isoproc` (core/tests/app/isoproc): isolated processes, as Chrome's renderers are -- an isolated service bound by
 * Context.bindIsolatedService as the instances "0" and "1", each a process of its own (megler.Processes.instance) with its
 * own copy of the app's native library: each counts from 1 where the launcher's copy has counted to 3, has a pid of its own
 * that its native code's getpid says too, is told it is isolated, and a thread its native code makes finds its copy's
 * symbols (the linker's scope goes with the thread). Then "1" _exits from such a thread: that process ends alone (the core
 * parks the thread), the activity hears onServiceDisconnected, and the app goes on; "0" let go -- its last binding -- ends
 * too, and bound again is a new process whose copy counts from 1, while the launcher's goes on to 4. Before that each of the
 * two had mapped 4 MB, registered an exit function and a thread key, and started four threads (waiting for good, sleeping,
 * in timed waits, spinning): each end stops them and gives all of it back, and the app's exit runs none of it.
 */
static int run_isoproc(void)
{
    int at = -1, exit_at, tries;
    expect_line("I/IsoprocTest: main bump=1,2,3 pid=4242 native-pid=4242 isolated=false thread-own=1", &at, 120);
    expect_line("I/IsoprocTest: bound true true", &at, 60);
    CHECK(wait_line("I/IsoprocTest: renderer bound in megler.test.isoproc:sandboxed:megler.test.isoproc.Renderer:0 isolated=true", 0, 120) >= 0);
    CHECK(wait_line("I/IsoprocTest: renderer bound in megler.test.isoproc:sandboxed:megler.test.isoproc.Renderer:1 isolated=true", 0, 120) >= 0);
    CHECK(wait_line("I/IsoprocTest: instance 0 bump=1,2 pid-own=true native-pid-same=true isolated=1 thread-own=1", 0, 120) >= 0);
    CHECK(wait_line("I/IsoprocTest: instance 1 bump=1,2 pid-own=true native-pid-same=true isolated=1 thread-own=1", 0, 120) >= 0);
    CHECK(wait_line("I/IsoprocTest: pids-differ=true", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: held true true", 0, 60) >= 0);
    /* "1" then has four threads in the machine's own code all the time (JNI's FindClass and GetMethodID) and three of Java's: its end stops each where
       it holds nothing of the machine's, and what the app collects after it is collected. Chrome 159 stood still for good at that. */
    CHECK(wait_line("I/IsoprocTest: busy true", 0, 60) >= 0);
    /* Its /proc/self/statm is its own memory -- the 4 MB it holds -- not the whole app's (Chrome's renderer, 0.1.0.806). */
    CHECK(wait_line("I/IsoprocTest: statm own=true apart=true", 0, 60) >= 0);
    /* Its cmdline is its own name, by /proc/self and by its pid (both: 3), and the app's process's the package's. */
    CHECK(wait_line("I/IsoprocTest: named own=3 app=3", 0, 60) >= 0);
    /* A library loaded by its path into the APK, as SoLoader loads one: a copy of each process's own too, the app's among them. */
    CHECK(wait_line("I/IsoprocTest: by path 0=1 1=1 app=1 and again 0=2 app=2", 0, 60) >= 0);
    /* The app's own code run by two of them and by the app, compiled as it runs: what it resolves is each one's own (on ART theirs is not the code compiled ahead, "scopeshares"). */
    CHECK(wait_line("I/IsoprocTest: worked 0=350046 60000 1 true app=350046 60000 1 true 1=350046 60000 1 true app again=350046 120000 2 true", 0, 60) >= 0);
    exit_at = wait_line("guest: _exit(7) by the process of scope ", 0, 60);
    CHECK(exit_at >= 0);
    /* A library of its was in its JNI_OnLoad then: its thread stops there and lets go of what every loading holds. A native method called after is refused, on the
       main thread with the message that called it, and so is another library. */
    CHECK(wait_line("I/IsoprocTest: after its process's end, refused: true", 0, 60) >= 0);
    CHECK(wait_line("has ended: a message whose code called into it (", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: a library after its process's end, refused: true", 0, 60) >= 0);
    CHECK(wait_line("I/Megler: process megler.test.isoproc:sandboxed:megler.test.isoproc.Renderer:1 (pid ", 0, 60) >= 0
          && find_line("ends: its code called exit(7)", 0) >= 0);
    CHECK(wait_line("I/IsoprocTest: instance 1 disconnected", 0, 60) >= 0);
    CHECK(wait_line("ends: its last binding went (megler.test.isoproc.Renderer)", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: bound 0 again true", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: instance 0-again bump=1,2 pid-own=true native-pid-same=true isolated=1 thread-own=1", 0, 120) >= 0);
    CHECK(wait_line("I/IsoprocTest: new process for 0: pid-new=true; main bump=4", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: chain done 40 all-fresh=true", 0, 300) >= 0);
    /* A thread of the last process throws to its end: the process ends with it, and its client hears so. */
    CHECK(wait_line("'s thread Thrower ended with an uncaught exception; its process ends with it, as on Android", 0, 60) >= 0);
    CHECK(wait_line("ends: its thread Thrower ended with an uncaught exception", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: thrower disconnected", 0, 60) >= 0);
    /* The next one's message on the main thread throws: that process ends alone, as on Android its own main thread's would
       end it (exteraGram's ":widgets", report #240), its client hears so, and the app goes on. */
    CHECK(wait_line("code on the main thread ended with an uncaught exception; its process ends with it, as on Android, and the app goes on", 0, 60) >= 0);
    CHECK(wait_line("ends: its thread main ended with an uncaught exception", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: main-thrower disconnected", 0, 60) >= 0);
    /*
     * A thread of the next one's native code runs an undefined instruction, as Chromium's IMMEDIATE_CRASH ends a WebView
     * renderer out of memory, and one of the next's calls abort(): each process ends alone, as the kernel's signal ends it on
     * Android, its client is told, and the app runs on (its launcher's copy counting on). It was the whole app's end.
     */
    CHECK(wait_line("fault: illegal instruction", 0, 60) >= 0);
    CHECK(wait_line("fault: the process of pid ", 0, 60) >= 0 && find_line("ends with signal 4, as on Android: the thread was its own; the app runs on", 0) >= 0);
    CHECK(wait_line("guest: a fatal fault (signal 4) in the process of scope ", 0, 60) >= 0);
    CHECK(wait_line(":c0 (pid ", 0, 60) >= 0 && find_line("ends: signal 4 ended it (a fatal fault in its code, or its abort)", 0) >= 0);
    CHECK(wait_line("I/IsoprocTest: crasher 0 disconnected; main bump=5", 0, 60) >= 0);
    CHECK(wait_line("guest: abort()", 0, 60) >= 0);
    CHECK(wait_line("guest: abort() (signal 6) in the process of scope ", 0, 60) >= 0);
    CHECK(wait_line(":c1 (pid ", 0, 60) >= 0 && find_line("ends: signal 6 ended it (a fatal fault in its code, or its abort)", 0) >= 0);
    CHECK(wait_line("I/IsoprocTest: crasher 1 disconnected; main bump=6", 0, 60) >= 0);
    /* And in the JNI_OnLoad of a library just being loaded, and in a constructor: what that holds is let go of, for the app loads one below. */
    CHECK(wait_line("guest: _exit(5) by the process of scope ", 0, 60) >= 0);
    CHECK(wait_line("ended as a library of its was being loaded: Runtime's monitor is let go of (held 1 times)", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: crasher 2 disconnected; main bump=7", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: crasher 3 disconnected; main bump=8", 0, 60) >= 0);
    CHECK(wait_line("guest: _exit(6) by the process of scope ", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: crasher 4 disconnected; main bump=9", 0, 60) >= 0);
    CHECK(running());
    /*
     * The main threads of the next three are Java's, and their processes end in the middle of its methods, as Chromium's do. ART forgets the first, frames and all, so that it can go with its stack; the
     * second is in a method that holds a lock, and stays, and so does the third, in a read of libcore's: its AsynchronousCloseMonitor is on that stack, in a list the next read goes through (the one of
     * the channel's other end below). What is collected after that is collected.
     */
    CHECK(wait_line("guest: _exit(8) by the process of scope ", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: main-exit 0 disconnected", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: main-exit 1 disconnected", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: main-exit 2 disconnected", 0, 60) >= 0);
    if (mg_artvm_routed()) {
        CHECK(wait_line(" (ChildMain) of an ended process goes, and what it was in the middle of in Java, 2 native methods deep, with it", 0, 60) >= 0);
        CHECK(wait_line("I/IsoprocTest: threads of ended processes [LockedMain, ReadingMain]", 0, 120) >= 0);
        CHECK(find_line(" (LockedMain) of an ended process goes", 0) < 0 && find_line(" (ReadingMain) of an ended process goes", 0) < 0);
    }
    /* And one with an end of a channel it was handed ends by an exception it had put in words before: it is that process's all the same, and the channel's other end hears it. */
    CHECK(wait_line("I/IsoprocTest: handed 1", 0, 60) >= 0);
    CHECK(wait_line("ends: its thread Reporter ended with an uncaught exception", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: the channel's other end hears -1", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: handed disconnected", 0, 60) >= 0);
    /* One more posts a message of its code to the main thread and _exits before it is due: the message is not run, the app goes on. */
    CHECK(wait_line("I/IsoprocTest: poster disconnected", 0, 60) >= 0);
    CHECK(wait_line(":p (pid ", 0, 60) >= 0);
    CHECK(wait_line("has ended: a message of its code (megler.test.isoproc.Renderer$", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: collected", 0, 60) >= 0);
    CHECK(wait_line("I/IsoprocTest: loaded after it: 7", 0, 60) >= 0);
    /* (Four times: the slow library's, those of the three that ended in the loading of one.) */
    {
        int at3 = -1, left = 0;
        while ((at3 = find_line("ended as a library of its was being loaded: Runtime's monitor is let go of (held 1 times)", at3 + 1)) >= 0) left++;
        CHECK(left == 4);
    }
    CHECK(wait_line("I/IsoprocTest: done", 0, 60) >= 0);
    CHECK(wait_line("an ended process's message ran", 0, 1) < 0);
    /*
     * Each ended process gave back what it held: its threads stopped (the four it made, and the one that _exited), its copies of
     * the two libraries unloaded (three in "1", which loads another as it ends), the 4 MB it mapped unmapped, its exit function
     * and thread key forgotten -- the app's own exit, below, would have called that exit function in unmapped code.
     */
    {
        int k, from = 0, given = 0;
        /* (Fifty-five end: "1" and "0", which held all that, "0" again, the chain's, the two throwers, the five crashers and what comes after them, which held nothing.) */
        for (k = 0; k < 60 && given < 2; k++) {
            int at2 = wait_line(" ended: ", from, 60), stopped = -1, ended = -1, libs = -1, lib_mb = -1, mapped_mb = -1, own_mb = -1, calls = -1,
                keys = -1;
            const char *l = strstr(line_at(at2), " ended: ");
            if (at2 < 0 || !l) break;
            from = at2 + 1;
            /* (Its threads end on a Windows host, where their stacks go back; here, on POSIX's, they wait for good.) */
            if (sscanf(l, " ended: %d of its threads stopped for good (%d of them ended, their stacks given back); its %d libraries (%d MB)"
                          " unloaded, %d MB of its mappings and %d MB of the libraries' own reservations given back, %d exit functions and"
                          " signal handlers and %d thread keys",
                       &stopped, &ended, &libs, &lib_mb, &mapped_mb, &own_mb, &calls, &keys) == 8) {
                say("  an ended process: %d threads stopped (%d ended), %d libraries, %d MB of mappings, %d of reservations, %d calls and %d keys"
                    " forgotten", stopped, ended, libs, mapped_mb, own_mb, calls, keys);
                CHECK(ended == 0);
                if (stopped >= 4 && libs >= 2 && mapped_mb >= 4 && calls >= 1 && keys >= 1) given++;
            }
        }
        CHECK(given == 2);
        CHECK(find_line("still may run its code after 30 s", 0) < 0);
    }
    for (tries = 0; tries < 3000 && running(); tries++) mg_sleep_ns(10000000ull);
    CHECK(g_exited && g_status == 0);
    if (g_exited) say("  the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    else say("  the app did not end with its activity");
    /* The connection let go is not told its process ended; nothing failed. */
    CHECK(find_line("I/IsoprocTest: instance 0 disconnected", 0) < 0);
    CHECK(find_line("E/IsoprocTest", 0) < 0 && find_line("binding megler.test.isoproc.Renderer", 0) < 0);
    if (g_failed) {
        say_app_lines("/IsoprocTest: ");
        say_app_lines("/Megler: ");
    }
    return g_failed;
}

/* Regression: a client and GmsCore carry incompatible classes of identical names. */
static int run_microg(void)
{
    if (getenv("MG_TEST_GMS_PARTIAL_RESOURCES")) {
        CHECK(wait_line("I/MicroGTest: PASS same-package partial resources preserve GMS AppCompat style", 0, 1200) >= 0);
        CHECK(find_line("E/MicroGTest: FAILED", 0) < 0);
        say_app_lines("/MicroGTest: ");
        return g_failed;
    }
    /* Opt-in live integration check: Google's signed DroidGuard VM response is needed.
       A local Binder call can block the app's main thread while Volley delivers it. */
    if (getenv("MG_MICROG_DROIDGUARD_TEST"))
        CHECK(wait_line("I/MicroGTest: DROIDGUARD PASS signed Google response on main thread", 0, 1200) >= 0);
    if (getenv("MG_MICROG_DROIDGUARD_HANDLE_TEST"))
        CHECK(wait_line("I/MicroGTest: DROIDGUARD HANDLE PASS", 0, 1200) >= 0);
    if (getenv("MG_MICROG_POTOKEN_VM_TEST"))
        CHECK(wait_line("I/MicroGTest: POTOKEN VM PASS bytes=", 0, 1200) >= 0);
    CHECK(wait_line("I/MicroGTest: PASS isolated GmsCore broker", 0, 1200) >= 0);
    /* The Java framework and a native library in Play Store/GmsCore must
       describe the same build after the Java driver has initialized it. */
    CHECK(mg_sysprop("ro.build.version.sdk") && !strcmp(mg_sysprop("ro.build.version.sdk"), "34"));
    CHECK(mg_sysprop("ro.build.version.release") && !strcmp(mg_sysprop("ro.build.version.release"), "14"));
    CHECK(mg_sysprop("ro.build.version.incremental") && !strcmp(mg_sysprop("ro.build.version.incremental"), "1"));
    CHECK(mg_sysprop("ro.build.version.security_patch") && !strcmp(mg_sysprop("ro.build.version.security_patch"), "2024-01-01"));
    CHECK(mg_sysprop("ro.build.id") && !strcmp(mg_sysprop("ro.build.id"), "AP1A"));
    CHECK(mg_sysprop("ro.build.fingerprint") && !strcmp(mg_sysprop("ro.build.fingerprint"), "google/sailfish/sailfish:14/AP1A/1:user/release-keys"));
    CHECK(mg_sysprop("ro.product.model") && !strcmp(mg_sysprop("ro.product.model"), "Pixel"));
    CHECK(mg_sysprop("ro.product.device") && !strcmp(mg_sysprop("ro.product.device"), "sailfish"));
    CHECK(find_line("storage and resources, dynamite modules, accounts", 0) >= 0);
    /* And microG's GCM registration service answers with a Messenger's binder that says it is android.os.IMessenger, the one
       Firebase's MessengerIpcClient takes for an app's FCM token. */
    CHECK(find_line("accounts, GCM's messenger", 0) >= 0);
    /* microG's broker read the client's features, one array kept as objects and one written out in Android's layout. */
    CHECK(find_line("Feature[megler_inline,9]", 0) >= 0 && find_line("Feature[megler_probe,7]", 0) >= 0);
    CHECK(find_line("E/MicroGTest: FAILED", 0) < 0);
    CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    /* microG heard the boot (megler.MicroG.boot), with its device registration turned on, as Megler turns it on unless microG's
       settings turned it off (Play Store has no Android ID without it), and its check-in trigger started the registration: its
       request went out. (Not its "Started Google device registration in foreground mode": microG starts a service in the
       foreground only where PowerManager says it is not let past the battery optimizations, which no package is since the
       framework says every one is.) */
    CHECK(find_line("I/MicroG: device registration turned on (checkin_enable_service)", 0) >= 0);
    CHECK(find_line("D/GmsCheckinClient: -- Request --", 0) >= 0);
    say_app_lines("/MicroGTest: ");
    return g_failed;
}

/*
 * Google's own Play services hosted in an app (their stand-in, the test app gms-own: a service of com.google.android.gms, no
 * microG in it), run with MG_JAVA_GMS_APK naming it. Their code is told it runs in its application's process: the process
 * name of its ApplicationInfo is the one Application.getProcessName gives it here, the app's. They take that process for
 * their main one, the only one where GmsModuleFinder makes their module configuration again at once; in every app that
 * hosted them the names differed, and each module scan asked for another, five a second, without end.
 *
 * And their package context's attribution tag, which the identity of a location request of their own is made of
 * (ClientIdentity.c, a class of that name in the stand-in as in GmsCore): GmsCore refuses such a request where it is null,
 * and Megler gives one only where the user lets Google Play services' own features have the location. Nobody has said at
 * the start: asked for plainly, no tag and no one asked; for an identity, no tag at once and the user asked, once, on a
 * thread of the framework's (the stand-in's user takes 0.3 s); then the tag "megler.app" once allowed -- or, run with
 * `deny`, none for good, and nobody asked again. An attribution context keeps its own tag either way.
 */
static int run_gms_host(void)
{
    const bool deny = g_script_count && !strcmp(g_script[0], "deny");
    /*
     * Run with MG_TEST_GMS_MAIN_BUSY (the third of the runs, which ends here): their provider asked, before their Application
     * is attached, by a thread of the app's while the main thread computes for four seconds (Main.askWhileMainBusy). The main
     * thread takes nothing posted to it meanwhile, so their Application is attached on the asking thread a quarter of a
     * second into the wait, and the provider answers while the main thread is still busy (the stand-in's takes two seconds to
     * attach). The thread waited for the main thread to be done and attach it: Google Maps' login controller, which asks
     * their accounts provider as the map's activity starts, was answered after the start, and the GetToken binding it then
     * made came behind a check of the main thread's that waits for that controller -- a white screen for good at every start
     * (HP Elite x3, 0.1.0.727 to 785).
     */
    if (getenv("MG_TEST_GMS_MAIN_BUSY")) {
        int at = wait_line("I/GmsHostTest: the main thread was busy for ", 0, 600);
        const char *busy = at >= 0 ? strstr(line_at(at), " busy for ") : NULL;
        const char *after = at >= 0 ? strstr(line_at(at), "their provider answered after ") : NULL;
        int attached = find_line("I/GmsOwnTest: application attached", 0);
        CHECK(busy && atol(busy + 10) >= 4000 && strstr(busy, " ms (true)"));
        CHECK(busy && after && atol(after + strlen("their provider answered after ")) < atol(busy + 10));
        CHECK(attached >= 0 && attached < at);
        /* (On a thread of theirs since 2026-12-30, megler.Later, which begins at once: neither the main thread nor the asking one.) */
        CHECK(find_line("I/GmsOwnTest: application attached on megler-gms-main", 0) >= 0);
        say("  %s", at >= 0 ? line_at(at) : "a provider asked while the main thread is busy: nothing said");
        /*
         * And what Maps does next (Main.bindAndWait): the thread binds a service of theirs by its name and waits for the answer, which comes on the main thread, and there a check that waits for the thread comes first. The
         * answer was held back until the app's first frame (megler.Later), and Maps stood white for good once more on a phone signed in to Google (a BlackBerry Passport, 0.1.0.84). It is given on a thread of theirs now;
         * a connection that will be told on the main thread alone is told there after.
         */
        at = wait_line("I/GmsHostTest: the main thread waited ", 0, 120);
        busy = at >= 0 ? strstr(line_at(at), " waited ") : NULL;
        CHECK(busy && atol(busy + 8) < 6000 && strstr(busy, " binding of theirs: true"));
        say("  %s", at >= 0 ? line_at(at) : "a binding that the main thread waits for: nothing said");
        CHECK(find_line("I/GmsHostTest: a binding asked for on a thread that waits was told on megler-gms-main", 0) >= 0);
        CHECK(find_line("I/Megler: Google Play services: the main thread stands in a wait with 2 answer(s) of theirs behind it: given on a thread of theirs, the first to \"gms-host-main-busy\"", 0) >= 0);
        CHECK(wait_line("I/GmsHostTest: the connection for the main thread alone was told there: true", 0, 120) >= 0);
        CHECK(find_line("FATAL EXCEPTION", 0) < 0);
        return g_failed;
    }
    /*
     * Run with MG_TEST_GMS_AFTER (as "after", which ends here): the first thing of theirs is asked for when the app has been on the screen for a while (Main.useAfter). Their Application, two seconds in the making, is made on a
     * thread of theirs, and the main thread goes on meanwhile; it is told of the binding once that is there.
     */
    if (getenv("MG_TEST_GMS_AFTER")) {
        const int at = wait_line("I/GmsHostTest: a service bound after the first frame: ", 0, 600);
        const char *stood = at >= 0 ? strstr(line_at(at), ", the main thread stood ") : NULL;
        const char *after = at >= 0 ? strstr(line_at(at), " after ") : NULL;
        CHECK(find_line("I/GmsHostTest: a service bound after the first frame: true on the main thread after ", 0) >= 0);
        CHECK(stood && atol(stood + strlen(", the main thread stood ")) < 1800);
        while (after && strstr(after + 1, " after ")) after = strstr(after + 1, " after ");
        CHECK(after && atol(after + strlen(" after ")) >= 2000);
        CHECK(find_line("I/MicroG: their application created on megler-gms-main: ", 0) >= 0);
        say("  %s", at >= 0 ? line_at(at) : "a service of theirs asked for after the first frame: nothing said");
        CHECK(find_line("FATAL EXCEPTION", 0) < 0);
        return g_failed;
    }
    /*
     * Run as "messages" and as "boot" (each ends here): the services settled, nothing of their boot is done while the app starts
     * (drivers/mg_java.c, gms_boot_hold). Once it is quiet, they are told of the boot where that is owed them, and where another
     * app had them told today the connection for the app's cloud messages is all that is asked for.
     */
    if (g_script_count && (!strcmp(g_script[0], "messages") || !strcmp(g_script[0], "boot"))) {
        const bool messages = g_script[0][0] == 'm';
        CHECK(wait_line("java: ... not yet: their boot work waits until the app has started and is quiet", 0, 600) >= 0);
        CHECK(find_line("I/GmsOwnTest: told of the boot", 0) < 0 && find_line("I/GmsOwnTest: messages' service started", 0) < 0);
        if (messages) {
            CHECK(wait_line("I/GmsOwnTest: messages' service started, for null", 0, 600) >= 0);
            CHECK(find_line("java: ... and are not told of Android's boot here: it was done today", 0) >= 0);
            CHECK(find_line("I/GmsOwnTest: told of the boot", 0) < 0);
        } else {
            CHECK(wait_line("I/GmsOwnTest: told of the boot: android.intent.action.BOOT_COMPLETED", 0, 600) >= 0);
            CHECK(find_line("I/GmsOwnTest: messages' service started", 0) < 0);
        }
        CHECK(find_line("FATAL EXCEPTION", 0) < 0);
        say("  Google Play services settled, their boot %s", messages ? "done today by another app: the messages' connection alone" : "owed: told of it once the app was quiet");
        return g_failed;
    }
    CHECK(wait_line("I/GmsOwnTest: main process true application=megler.test.gmshost current=megler.test.gmshost", 0, 600) >= 0);
    CHECK(find_line("I/GmsHostTest: package permissions true", 0) >= 0);
    /* Android 14's Credential Manager, which answers "no credential" here, is kept from an app whose manifest has AndroidX's
       credential provider for Google Play services (gms-host's) while they are hosted: X's Google button did nothing. (The
       data app, with neither, is given it: its step credential-manager.) */
    CHECK(wait_line("I/GmsHostTest: credential service null, of the application null", 0, 60) >= 0);
    CHECK(find_line("I/MicroG: the app has a credential provider of its own for Google Play services "
                    "(androidx.credentials.playservices.CredentialProviderPlayServicesImpl): Android 14's Credential Manager, which has "
                    "no provider to ask here, is not given to it", 0) >= 0);
    CHECK(find_line("I/MicroG: Google Play services' application runs in this process, megler.test.gmshost, as its main one", 0) >= 0);
    CHECK(find_line("I/GmsHostTest: started ComponentInfo{com.google.android.gms/megler.test.gmsown.Probe}", 0) >= 0);
    CHECK(wait_line("I/GmsOwnTest: attribution tag plain=null asked=false first=null asked=true", 0, 120) >= 0);
    CHECK(wait_line(deny ? "I/GmsOwnTest: attribution tag later=null again=null attributed=probe"
                         : "I/GmsOwnTest: attribution tag later=megler.app again=megler.app attributed=probe", 0, 300) >= 0);
    /* The user was asked once (the core says the question as it is answered). */
    CHECK(find_line("java: the app asks for the permission group gms_location: ", 0) >= 0 && g_gms_asked == 1);
    CHECK(find_line(deny ? "permissions: Google Play services' own use of the location, the user asked: not allowed, for every app"
                         : "permissions: Google Play services' own use of the location, the user asked: allowed, for every app", 0) >= 0);
    say("  Google Play services' own location: the user asked %d time(s), %s", g_gms_asked, deny ? "and refused it" : "and allowed it");
    /*
     * The app's binding of their location API (an app's FusedLocationProviderClient's) has Google Location Accuracy settled:
     * the app holds the location and no answer is kept, the setting not there, so the user is asked (the test's shell answers
     * Allow) and the answer written into Google's settings (the stand-in's, as Google Services Framework's are), once.
     */
    CHECK(wait_line("I/GmsHostTest: location api connected true", 0, 300) >= 0);
    /*
     * Their provider asked by a thread of the app's that holds a lock, while their Application (attached slowly, App) was being
     * attached for a binding whose onServiceConnected wants that lock (Main.askUnderLock): the binding comes once the attaching
     * is done. Smash Hit's main thread stood ten seconds there at every start: the thread waited for a request of its own
     * behind that binding on the main thread's queue (0.1.0.681).
     */
    {
        int at = wait_line("I/GmsHostTest: bound under the provider's lock after ", 0, 300);
        const char *ms = strstr(line_at(at), " after ");
        CHECK(at >= 0 && ms && atol(ms + 7) < 8000);
        CHECK(find_line("I/GmsHostTest: provider asked under a lock true", 0) >= 0);
        say("  %s", at >= 0 ? line_at(at) : "a binding under the provider's lock: none");
    }
    /*
     * And their provider asked, before their Application is attached, by a thread holding a lock that the main thread then waits
     * to enter (Main.askWhileMainWaits, the first thing the app does): the thread is answered at once and the main thread goes
     * on, their Application attached after. The thread waited ten seconds for the main thread to attach it, which the main
     * thread, waiting for the thread's lock, could not: Citymapper stood so at every start, Google Maps initialized in its
     * Application.onCreate under DynamiteModule's lock while the thread that held it asked their Chimera provider (0.1.0.690).
     */
    if (!getenv("MG_TEST_GMS_MAIN_STANDS")) {
        int at = wait_line("I/GmsHostTest: the main thread entered the asking thread's lock after ", 0, 300);
        const char *ms = at >= 0 ? strstr(line_at(at), " after ") : NULL;
        CHECK(at >= 0 && ms && atol(ms + 7) < 5000 && strstr(ms, " ms, their provider answered true"));
        CHECK(at >= 0 && find_line("I/GmsOwnTest: application attached", 0) > at);
        CHECK(find_line("I/MicroG: Google Play services' provider is asked by a thread (gms-host-main-waits) holding a monitor that the main thread "
                        "waits to enter: it answers before their Application is attached", 0) >= 0);
        say("  %s", at >= 0 ? line_at(at) : "a provider asked while the main thread waits for the asking thread: nothing said");
    } else {
        /*
         * Or, run with MG_TEST_GMS_MAIN_STANDS (the second of the two runs), by a thread that the main thread stands waiting
         * for on a latch (Main.askWhileMainStands): the main thread runs nothing posted to it, so their Application is
         * attached on the asking thread a quarter of a second into the wait, and the provider answers with it attached (the
         * stand-in's takes two seconds to attach). The thread waited ten seconds for the main thread and was then given the
         * provider with no Application attached: Google Drive, whose StartupActivity.onCreate awaits a latch so, stood black
         * for 16 s at every start and then found no account on a phone that was signed in (0.1.0.699).
         */
        int at = wait_line("I/GmsHostTest: the main thread stood on the asking thread's latch for ", 0, 300);
        const char *ms = at >= 0 ? strstr(line_at(at), " for ") : NULL;
        int attached = find_line("I/GmsOwnTest: application attached", 0);
        CHECK(at >= 0 && ms && atol(ms + 5) < 8000 && strstr(ms, " ms, their provider answered true"));
        CHECK(at >= 0 && attached >= 0 && attached < at);
        CHECK(find_line("I/GmsOwnTest: application attached on megler-gms-main", 0) >= 0);
        say("  %s", at >= 0 ? line_at(at) : "a provider asked while the main thread stands on the asking thread's latch: nothing said");
    }
    CHECK(wait_line("I/GmsOwnTest: settings network_location_opt_in=1", 0, 120) >= 0);
    CHECK(wait_line("I/MeglerLocation: Google Location Accuracy on: the user was asked, and said Allow -- Google Play services' network location may find "
                    "the phone from the Wi-Fi networks around it", 0, 60) >= 0);
    say("  the user was asked about: %s", g_permissions_asked[0] ? g_permissions_asked : "nothing");
    {
        const char *at = g_permissions_asked;
        int asked = 0;
        while ((at = strstr(at, "location_accuracy;")) != NULL) {
            asked++;
            at++;
        }
        CHECK(asked == 1);
    }
    /*
     * Google's network location's fix, as the module hands it to the fused provider (the stand-in's, of 5 m, by a PendingIntent of
     * Google Play services' sent with an OnFinished, its intent marked with the module's release), seen on its way; Windows'
     * fix the cell network's 600 m. The app's own LocationManager has the better one, Google's, for getLastKnownLocation of
     * "network" and as the first fix of a "gps" request, each named for the provider asked; Google Play services' own "gps"
     * request (their fused provider's) is handed no fix of Windows' cell network while Google's is fresh.
     */
    CHECK(wait_line("I/GmsOwnTest: network location fix sent true", 0, 60) >= 0);
    CHECK(find_line("I/MeglerLocation: Google's network location: its first fix, 5 m accurate", 0) >= 0);
    CHECK(wait_line("I/GmsHostTest: last network fix 5 m network", 0, 60) >= 0);
    CHECK(wait_line("I/GmsHostTest: first gps fix 5 m gps", 0, 60) >= 0);
    CHECK(find_line("I/GmsOwnTest: own gps fix too soon", 0) < 0);
    /* And the network location's next round, run by an alarm of Google Play services' kind (setExact with an Executor and a
       WorkSource, as GmsAlarm sets theirs on Android 12 and later), which never went off: it did, and its second fix was sent. */
    CHECK(wait_line("I/GmsOwnTest: network location alarm went off", 0, 60) >= 0);
    CHECK(wait_line("I/GmsOwnTest: network location second fix sent true", 0, 30) >= 0);
    /*
     * Google Play services from a bundle (gms-own.apks: a base and the splits config.mdpi, config.xxhdpi, config.en and pack),
     * as Play Store installs Google's own, unpacked for 160 dpi in English and Russian: the app has their base and the splits
     * kept, and their resources are those of all four. An activity of theirs, started by the app and run here as their
     * account settings are, reads a picture that is in their density's split alone (16 x 16, mdpi's), the word of their
     * English split, and both again through a context of another configuration, as AppCompat wraps an activity's: the
     * picture was not there ("Manage your Google Account" ended Play Store on the Google logo's NotFoundException,
     * 0.1.0.685), and that context's resources were the app's, whose label it read under their label's number. Its theme
     * has none of the app's theme's attributes (gms-host's gms_host_mark): it began from a copy of the app's theme. And,
     * naming none, it has the platform's default for their target (Theme.DeviceDefault.Light.DarkActionBar, 0x0103013f),
     * not the number of the app's theme.
     */
    CHECK(find_line("java: Google Play services are in 4 APKs, their base and the splits config.en, config.mdpi, pack", 0) >= 0);
    CHECK(find_line("I/MicroG: Google Play services' splits, whose resources and files join their base's: config.en, config.mdpi, pack (4 APKs)", 0) >= 0);
    CHECK(wait_line("-> Google Play services' megler.test.gmsown.Lockup, here", 0, 60) >= 0);
    CHECK(wait_line("I/GmsOwnTest: lockup 16x16 word=english wrapped 16x16 word=english label=Google Play services (a stand-in) "
                    "splits=[config.en, config.mdpi, pack] host theme attribute false theme 0x103013f", 0, 120) >= 0);
    /* Started by the app for a result, it is told the app started it, by the app's own activity -- it was told its own
       package, as Google Play services' sign-in activity was when Microsoft Outlook started it, and Google refused the token
       asked for in Google Play services' name (issue #46) -- and, another uid's, not who launched it (Android 14's). */
    CHECK(wait_line("I/GmsOwnTest: lockup started by megler.test.gmshost (megler.test.gmshost.Main), launched by null uid none", 0, 60) >= 0);
    /*
     * Their assets read by native code (the app's library, jni/gmshost.c; their bundle has a split of assets alone, pack):
     * the NDK's asset manager of their context's AssetManager reads their base's asset and their split's, lists the split's
     * folder, and has none of the app's; that of the app's AssetManager reads the app's and none of theirs; and the same
     * AssetManager is the same manager each time. AAssetManager_fromJava took no notice of the AssetManager it was given
     * and looked in the app's APKs alone: the map library inside Google Play services (microG's MapLibre) found none of its
     * sprites and glyphs, and Citymapper's map had no icons and no labels (0.1.0.690).
     */
    CHECK(find_line("java: AAssetManager_fromJava: an AssetManager of other APKs than the app's own -- native code reads the assets of its 4 APK(s), the first ", 0) >= 0);
    CHECK(find_line("I/GmsHostTest: native assets: theirs [an asset of Google Play services' base] as Java reads it true, their split's "
                    "[an asset of a split of Google Play services] folder [note.txt], the app's through theirs null; the app's [the host app's own asset], "
                    "theirs through the app's null null folder []; one manager each true", 0) >= 0);
    /*
     * Android's Geocoder, answered by their geocode provider (the stand-in's GeocodeProvider, not exported), bound as the system
     * binds it -- the first request a synchronous one on the main thread, which binds it there before it waits -- and asked on
     * a thread of the Geocoder's own, with the app's package, uid and locale: a place at a point and of a name, in the request's
     * locale, the provider's error an IOException, and Android 13's listener forms answered off the main thread, an error to
     * onError. isPresent says there is one.
     */
    CHECK(wait_line("I/GmsHostTest: geocoder on the main thread: 1 address(es) [Red Square | Moscow, 109012 | Moscow RU 55.7539,37.6208 en_US]", 0, 120) >= 0);
    CHECK(find_line("I/GmsOwnTest: geocode provider bound on the main thread", 0) >= 0);
    CHECK(find_line("I/MicroG: bound megler.test.gmsown.Geocode for com.android.location.service.GeocodeProvider, as the system binds it", 0) >= 0);
    CHECK(find_line("I/GmsOwnTest: geocode at a point for megler.test.gmshost (the app's uid) in en_US off the main thread true, at most 1", 0) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder present true", 0, 60) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder at a point: 1 address(es) [Red Square | Moscow, 109012 | Moscow RU 55.7539,37.6208 ru_RU]", 0, 60) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder of a name: 1 address(es) [Red Square | Moscow, 109012 | Moscow RU 55.7539,37.6208 ru_RU]", 0, 60) >= 0);
    CHECK(find_line("I/GmsOwnTest: geocode of a name for megler.test.gmshost (the app's uid) in ru_RU off the main thread true, within 0.0,0.0,0.0,0.0, at most 1", 0) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder of no place: no place called Atlantis", 0, 60) >= 0);
    CHECK(find_line("within 10.0,20.0,30.0,40.0, at most 1", 0) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder listener: 1 address(es) [Red Square | Moscow, 109012 | Moscow RU 55.7539,37.6208 ru_RU] off the main thread true", 0, 60) >= 0);
    CHECK(wait_line("I/GmsHostTest: geocoder listener of an error: no place south of the equator", 0, 60) >= 0);
    /* (What a listener throws ends in the log, as at a one-way call of a binder's on Android: Opera Mini's onError throws the IOException, and ended the app.) */
    CHECK(wait_line("I/GmsHostTest: geocoder listener that throws: told of an error 1 time(s), of addresses 1 time(s)", 0, 60) >= 0);
    CHECK(find_line("*** Uncaught remote exception!  (Exceptions are not yet supported across processes.)", 0) >= 0);
    CHECK(find_line("I/Geocoder: Google Play services' geocode provider answers the app's geocoding", 0) >= 0);
    CHECK(find_line("geocoder FAILED", 0) < 0 && find_line("geocoder on the main thread FAILED", 0) < 0 && find_line("geocoder listener FAILED", 0) < 0 &&
          find_line("of an error FAILED", 0) < 0);
    /*
     * A provider of the app's own (WhoAsks) asked by their code, hosted here (the stand-in's Probe, on a thread of its own),
     * is told that Google Play services ask it for the length of the call, as on Android, where the call comes from their
     * process: getCallingPackage is their package and Binder.getCallingUid their uid (10014, the shared one), the app's with
     * the identity cleared and theirs again restored; a provider of theirs that it asks from inside the call is told the
     * app asks, and their code that is asked for the caller there is told the app's uid; and once the call is over the
     * thread's caller is the app again. Asked by the app, it is told the app throughout. Every provider call was the app's
     * own: Files by Google's provider of a folder for Quick Share (FolderSharingContentProvider), which answers Google Play
     * services alone, threw UnsupportedOperationException on their thread, and no folder was shared (0.1.0.699).
     */
    CHECK(wait_line("I/GmsOwnTest: the app's provider asked by Google Play services: caller com.google.android.gms uid 10014 com.google.uid.shared:10014, "
                    "uid cleared 10100 megler.test.gmshost restored 10014 com.google.uid.shared:10014, "
                    "identity cleared megler.test.gmshost 10100 megler.test.gmshost restored com.google.android.gms 10014 com.google.uid.shared:10014, "
                    "their provider asked from inside: caller megler.test.gmshost uid 10100, then com.google.android.gms 10014 com.google.uid.shared:10014; "
                    "after the call uid 10100", 0, 120) >= 0);
    CHECK(wait_line("I/GmsHostTest: the app's provider asked by the app: caller megler.test.gmshost uid 10100 megler.test.gmshost, "
                    "uid cleared 10100 megler.test.gmshost restored 10100 megler.test.gmshost, "
                    "identity cleared megler.test.gmshost 10100 megler.test.gmshost restored megler.test.gmshost 10100 megler.test.gmshost, "
                    "their provider asked from inside: caller megler.test.gmshost uid 10100, then megler.test.gmshost 10100 megler.test.gmshost", 0, 60) >= 0);
    /*
     * The recoverable key store as their daily sync of keys finds it, every method there and failing as Android's is declared
     * to; and an Error in a background task of theirs, which they hand to the main thread for their process to end of it: the
     * app goes on. initRecoveryService was not there, and every app of a phone signed in to Google ended of that Error half a
     * minute after its start (Facebook Lite, WhatsApp, Play Store; a BlackBerry Passport, 0.1.0.78).
     */
    CHECK(wait_line("I/GmsOwnTest: key store: SecurityException [getRecoverySecretTypes], answers [createRecoverySession, getRootCertificates], "
                    "InternalRecoveryServiceException [generateKey, getAliases, getKey, getKeyChainSnapshot, getRecoveryStatus, importKey, initRecoveryService, "
                    "removeKey, setRecoverySecretTypes, setRecoveryStatus, setServerParams, setSnapshotCreatedPendingIntent], anything else {}; 18 methods", 0, 120) >= 0);
    CHECK(wait_line("I/GmsOwnTest: the main thread goes on after an Error of theirs", 0, 60) >= 0);
    CHECK(find_line("E/Megler: Google Play services' code on the main thread ended with an uncaught exception; on Android its process would, and the app goes on", 0) >= 0);
    CHECK(find_line("java: the main thread ended with", 0) < 0);
    /* And their process ended by themselves, by killProcess and then exit, as they do to have new experiment settings read. */
    CHECK(wait_line("I/GmsOwnTest: the app goes on after their process ended itself; the thread that did ended there", 0, 60) >= 0);
    CHECK(find_line("W/Megler: System.exit(0): Google Play services' own code ends their process to start them again; here that process is the app's, which goes on", 0) >= 0);
    /*
     * And an activity of theirs whose onCreate throws, having asked to be finished after (their help screen, whose layout's
     * logo was missing, 0.1.0.686): the app goes on, the activity is taken off the stack and never destroyed -- their
     * lifecycle threw at its destruction -- and the app's activity is resumed after it.
     */
    {
        int failed = wait_line("E/Megler: starting megler.test.gmsown.Broken failed", 0, 60);
        CHECK(failed >= 0 && find_line("broken on purpose", failed) >= 0);
        CHECK(wait_line("I/GmsHostTest: resumed", failed + 1, 30) > failed);
        mg_sleep_ns(1000000000ull);
        CHECK(find_line("I/GmsOwnTest: broken destroyed", 0) < 0 && find_line("D/Megler: finish megler.test.gmsown.Broken", 0) < 0);
    }
    CHECK(find_line("FATAL EXCEPTION", 0) < 0);
    say_app_lines("/GmsOwnTest: ");
    say_app_lines("/GmsHostTest: geocoder");
    say_app_lines("/GmsHostTest: native assets");
    return g_failed;
}

/* -------------------------------------------------------------- any app */

/*
 * The script: "tap:X,Y", "drag:X,Y,X2,Y2", "press:X,Y", "move:X,Y" and "lift" (a finger that stays, for what shows meanwhile),
 * "wait:MILLISECONDS", "back", "key:CODE", "keymeta:CODE,META" (megler_key_meta: 67,12288 is Ctrl and Backspace), "start:REQUEST" (another app asks for an
 * activity of the app's, MG_JAVA_START_ACTIVITY's way but while the app runs), in the order given. After each the app is waited for
 * until it is still (a minute at most) and its picture written as app-N. And the keyboard's part, as a phone's shell plays it:
 * "type:TEXT" (megler_text_commit), "textkey:N" (megler_text_key, MEGLER_TEXT_*), "kbd:PIXELS" (megler_keyboard_height); "insets:LEFT,TOP,RIGHT,BOTTOM",
 * what the phone's bars cover (megler_set_insets). "leave": the window is hidden, and once the app's task is kept the process ends under it with no word said, as the system ends
 * an app out of the user's sight; the next run over the same data with MG_JAVA_ENDED=unseen comes back as such a one does (megler.KeptTask).
 */
static int run_app(void)
{
    char name[40];
    int i, n = 1, x = 0, y = 0, x2, y2, k, ms, code, tries;
    /* MG_JAVA_PROFILE=after:N: the profile from the end of the script's Nth step (0: from the start of the script) to its end. */
    int after = g_profile_step && !strncmp(g_profile_step, "after:", 6) ? atoi(g_profile_step + 6) : -1;
    i32 pictures = W.pictures;
    /* The first picture can be long in coming: a real app's start under qemu is minutes of class linking. */
    for (tries = 0; tries < 60000 && W.pictures == pictures && running(); tries++) mg_sleep_ns(10000000ull);
    settle();
    say("  started: %d pictures so far, the app %s", (int)W.pictures, running() ? "runs" : "has ended");
    write_picture("app-1");
    for (i = 0; i < g_script_count && running(); i++) {
        const char *s = g_script[i];
        if (i == after) mg_dvm_profile(true);
        if (sscanf(s, "tap:%d,%d", &x, &y) == 2) {
            tap(x, y);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "drag:%d,%d,%d,%d", &x, &y, &x2, &y2) == 4) {
            /* A finger put down, moved in twelve steps and held a moment before it is lifted, so that what it dragged is not flung on. */
            megler_touch(0, 1, (float)x, (float)y);
            for (k = 1; k <= 12; k++) {
                mg_sleep_ns(30000000ull);
                megler_touch(1, 1, (float)(x + (x2 - x) * k / 12), (float)(y + (y2 - y) * k / 12));
            }
            mg_sleep_ns(400000000ull);
            megler_touch(2, 1, (float)x2, (float)y2);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "press:%d,%d", &x, &y) == 2) {
            megler_touch(0, 1, (float)x, (float)y);
            mg_sleep_ns(900000000ull);
        } else if (sscanf(s, "move:%d,%d", &x2, &y2) == 2) {
            for (k = 1; k <= 12; k++) {
                mg_sleep_ns(30000000ull);
                megler_touch(1, 1, (float)(x + (x2 - x) * k / 12), (float)(y + (y2 - y) * k / 12));
            }
            x = x2;
            y = y2;
            mg_sleep_ns(400000000ull);
        } else if (!strcmp(s, "lift")) {
            megler_touch(2, 1, (float)x, (float)y);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "wait:%d", &ms) == 1) {
            mg_sleep_ns((u64)ms * 1000000ull);
        } else if (!strncmp(s, "hide:", 5) || !strncmp(s, "show:", 5)) {
            /* The window hidden, or shown again, once the app has said the line. */
            CHECK(wait_line(s + 5, 0, 300) >= 0);
            megler_set_paused(*s == 'h');
            continue;
        } else if (!strcmp(s, "leave")) {
            megler_set_paused(true);
            CHECK(wait_line("I/Megler: the task is kept: ", 0, 300) >= 0);
            g_left_running = true;
            break;
        } else if (!strcmp(s, "back")) {
            megler_key(4, true);
            megler_key(4, false);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "keymeta:%d,%d", &code, &x) == 2) {
            megler_key_meta(code, true, x);
            megler_key_meta(code, false, x);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "key:%d", &code) == 1) {
            megler_key(code, true);
            megler_key(code, false);
            mg_sleep_ns(300000000ull);
        } else if (!strncmp(s, "type:", 5)) {
            megler_text_commit(s + 5);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "textkey:%d", &code) == 1) {
            megler_text_key(code);
            mg_sleep_ns(300000000ull);
        } else if (sscanf(s, "insets:%d,%d,%d,%d", &x, &y, &x2, &y2) == 4) {
            megler_set_insets(x, y, x2, y2);
            say("  %s", s);
        } else if (sscanf(s, "kbd:%d", &code) == 1) {
            megler_keyboard_height(code);
            mg_sleep_ns(300000000ull);
        } else if (!strncmp(s, "start:", 6)) {
            /* Another app's request for one of the app's activities while it runs, as the shell hands it over
               (megler_start_activity): "<class>" or "<class>~<its intent's file in the services' folder>". */
            megler_start_activity(s + 6);
            mg_sleep_ns(300000000ull);
        } else {
            say("  (the script's \"%s\" is not understood)", s);
            continue;
        }
        settle();
        snprintf(name, sizeof(name), "app-%d", ++n);
        say("  after %s: %d pictures, the app %s", s, (int)W.pictures, running() ? "runs" : "has ended");
        write_picture(name);
    }
    if (!running()) say("  the app ended with status %d%s%s", g_status, g_reason[0] ? ": " : "", g_reason);
    if (g_recording) mg_gfx_record_end();
    /* With MG_JAVA_PROFILE=start: what ran from the app's start to the end of the script. */
    profile_end("start");
    if (after >= 0 && after < g_script_count) {
        mg_dvm_profile(false);
        say("  the profile of the script from its step %d:", after + 1);
        mg_dvm_profile_report(getenv("MG_JAVA_PROFILE_TOP") && atoi(getenv("MG_JAVA_PROFILE_TOP")) > 0 ? atoi(getenv("MG_JAVA_PROFILE_TOP")) : 20, profile_line, NULL);
    }
    return g_failed;
}

/* ---------------------------------------------------------------- webview */

/*
 * `webview`: Android's System WebView (core/tests/app/webview), which is Chromium, from the WebView APK in the Android root,
 * running in the app's process (docs/JAVA.md, "The WebView"), on pages of an HTTP server of the app's own on 127.0.0.1. The
 * app logs each step; the test waits for each, looks at the picture the window shows -- the page's yellow bar and blue
 * body, drawn through the views like any other view -- and then plays the user: a tap on the page's text field, which must
 * ask for the keyboard, and text typed with it, which must arrive in the field; then a page of Chromium's layers, each of
 * whose boxes must be whole in the picture, and a key that lets the app go on. Chromium's start under qemu takes minutes
 * of class linking and its first page seconds: the waits are long.
 */
/*
 * The run "tab": a page an app opens in a browser's Custom Tab, where the shell says that its browser brings nobody back
 * (megler_system_host.web_tabs). It is a screen of Megler's on top of the app's (megler.BrowserTab), the page under a bar of the
 * colour the app asked for; the page's redirect to the app's scheme opens the app's activity for it, and the one that opened
 * the tab has the address, the tab gone; Back closes one, which its caller hears; and an Auth Tab's result is the address it
 * waited for. The phone's browser is asked for none of it. And the app, sent to the back by itself at the end, is put away by such a shell.
 */
static int run_webview_tab(void)
{
    const int bar[4] = { 60, 4, g_screen_w - 120, 6 }, body[4] = { 0, 100, g_screen_w, g_screen_h - 110 };
    int k, turn, line, pages = -1;
    CHECK(wait_line("a browser's tab of Megler's: http://127.0.0.1", 0, 600) >= 0);
    for (turn = 0; turn < 2; turn++) {
        line = wait_line("I/WebViewTest: tab-agent ", pages + 1, 600);
        CHECK(line >= 0 && strstr(line_at(line), "tab-agent ok"));
        if (line < 0) return g_failed;
        if (!turn) say("  %s", strstr(line_at(line), "tab-agent "));
        pages = line;
        for (k = 0; k < 240 && count_colour(body, 0x1E78C8) < body[2] * body[3] * 9 / 10; k++) mg_sleep_ns(250000000ull);
        settle();
        write_picture(turn ? "webview-tab-2" : "webview-tab-1");
        say("  the tab: %d of %d pixels of its bar the app's colour, %d of %d under it the page's", count_colour(bar, 0x1DB954), bar[2] * bar[3], count_colour(body, 0x1E78C8), body[2] * body[3]);
        CHECK(count_colour(bar, 0x1DB954) == bar[2] * bar[3]);
        CHECK(count_colour(body, 0x1E78C8) >= body[2] * body[3] * 9 / 10);
        if (!turn) {
            tap(g_screen_w / 2, g_screen_h / 2);
            CHECK(wait_line("I/WebViewTest: tab-back android.intent.action.VIEW meglertest://tab?code=xyz42 browsable=true", 0, 300) >= 0);
            CHECK(wait_line("I/WebViewTest: tab ok url=meglertest://tab?code=xyz42", 0, 60) >= 0);
            CHECK(find_line("D/Megler: finish megler.BrowserTab", 0) >= 0);
        } else {
            CHECK(megler_back(400, 10000) >= 0);
            CHECK(wait_line("I/WebViewTest: tab-closed ok", 0, 120) >= 0);
        }
    }
    CHECK(wait_line("I/WebViewTest: tab-auth ok url=meglerauth://done?state=7", 0, 300) >= 0);
    CHECK(wait_line("java: the app went to the back by itself: the shell puts its window behind", 0, 60) >= 0);
    CHECK(wait_line("shell: the app's window put away", 0, 10) >= 0);
    CHECK(find_line("java: the app opens ", 0) < 0);
    CHECK(find_line("E/Looper: uncaught exception", 0) < 0);
    return g_failed;
}

static int run_webview(void)
{
    static const char *const steps[] = { "provider", "load", "bridge", "draw", "draw-node", "canvas", "js", "cookies-manager", "cookies", "redirect" };
    char text[120];
    int at = -1, i, line, x = -1, y = -1, bar[4], body[4];
    i32 shown;
    /* (The second run, the script's "multiprocess", has the flag webview-multiprocess: mg_tests_java_run.) */
    const bool multi = g_script_count && !strcmp(g_script[0], "multiprocess"), sandbox = g_script_count && !strcmp(g_script[0], "sandbox");
    expect_line("I/WebViewTest: onCreate", &at, 120);
    if (g_script_count && !strcmp(g_script[0], "tab")) return run_webview_tab();
    /*
     * The run "sandbox" (Sandbox.java): the WebView package's JavaScript sandbox, bound as androidx.javascriptengine binds it, runs
     * scripts in a process of its own -- a copy of Chromium's library of its own, which goes with it --, and the app's first
     * WebView starts after it as if it had never been.
     */
    if (sandbox) {
        CHECK(wait_line("I/WebViewTest: sandbox-done", 0, 600) >= 0);
        CHECK(find_line("I/WebViewTest: sandbox ok said=said 42 ", 0) >= 0);
        line = wait_line("process com.android.webview:js_sandboxed_process0 (pid ", 0, 60);
        CHECK(line >= 0);
        line = wait_line("process of scope ", 0, 60);
        CHECK(line >= 0 && strstr(line_at(line), " its 1 libraries ("));
        if (line >= 0) say("  %s", strstr(line_at(line), "process of scope "));
    }
    /* The default User-Agent before any WebView: given before Chromium was loaded, and the WebView's own once it is. */
    line = wait_line("I/WebViewTest: default user-agent ", 0, 120);
    CHECK(line >= 0 && wait_line("I/WebViewFactory: Loading ", 0, 600) > line);
    CHECK(wait_line("I/WebViewTest: user-agent-default ok", 0, 600) >= 0);
    /* Each in its turn; the bridge's call comes from the page's script while it loads, so is looked for from the start. */
    for (i = 0; i < (int)MG_COUNT(steps); i++) {
        snprintf(text, sizeof(text), "I/WebViewTest: %s ok", steps[i]);
        line = wait_line(text, 0, 600);
        CHECK(line >= 0);
        if (line < 0) say("  no \"%s\"", text);
    }
    line = find_line("I/WebViewTest: provider ok", 0);
    if (line >= 0) say("  %s", strstr(line_at(line), "provider ok"));
    /*
     * The writing the page has a font for (issue #7: Japanese and Chinese were boxes in a WebView). The root's own fonts
     * are Latin's, Greek's and Cyrillic's; for the rest Chromium's Skia has the host's fonts, after Android's own in
     * Android's font list as the driver made it (drivers/mg_java.c, mount_host_fonts) -- here Windows' fonts where
     * find_host_fonts found them, each of which must have given the page the writing it is for.
     */
    line = wait_line("I/WebViewTest: writings ", 0, 120);
    CHECK(line >= 0 && strstr(line_at(line), " latin=1"));
    if (line >= 0) {
        const char *said = strstr(line_at(line), "writings ");
        say("  %s (with %d of Windows' fonts given)", said, g_fonts_given_count);
        for (i = 0; i < g_fonts_given_count; i++) {
            const char *w = g_fonts_writings[i];
            while (*w) {
                size_t n = strcspn(w, " ");
                snprintf(text, sizeof(text), " %.*s=1", (int)n, w);
                CHECK(strstr(said, text) != NULL);
                if (!strstr(said, text)) say("  no font for%s with %s given for %s", text, g_fonts_given[i].path, g_fonts_given[i].langs);
                w += n;
                while (*w == ' ') w++;
            }
        }
        if (g_fonts_given_count) {
            int has = find_line("java: Android's font list (/system/etc/fonts.xml) has ", 0);
            CHECK(has >= 0);
            if (has >= 0) say("  %s", strstr(line_at(has), "java: "));
        } else {
            say("  (none of Windows' fonts found to give the app: the page's writing is the root's own)");
        }
    }
    /*
     * What the page draws with WebGL, every step's pixels read back by it (assets/webgl.js): with ANGLE itself only, for the
     * stand-in draws nothing. At Direct3D's feature level 9_3 as well, where no page is offered textures of depth.
     */
    {
        const int webgl = find_line("I/WebViewTest: webgl ", 0);
        CHECK(webgl >= 0);
        if (webgl >= 0) say("  %.600s", strstr(line_at(webgl), "webgl "));
        if (webgl >= 0 && g_angle_on) {
            CHECK(strstr(line_at(webgl), "webgl ok "));
            CHECK(strstr(line_at(webgl), mg_flag("egl-level-9_3") ? " depth-textures=false " : " depth-textures=true "));
            if (!mg_flag("egl-level-9_3")) CHECK(strstr(line_at(webgl), " points=drawn "));
        }
    }
    /* androidx.webkit's way to the WebView's support-library glue: found, and its features asked. */
    line = find_line("I/WebViewTest: glue ", 0);
    if (line >= 0) say("  %s", strstr(line_at(line), "glue "));
    CHECK(find_line("I/WebViewTest: glue ok", 0) >= 0);
    /*
     * The WebView's own word on how it runs: in this process, its renderer threads of the app's; in a run with the flag
     * webview-multiprocess (the script's "multiprocess", the suite's second run) its renderer in an isolated process of the app's, the
     * WebView package's SandboxedProcessService0 in a scope over the WebView's APK with a library of its own
     * (megler.Processes.webView), as Android 9 runs it.
     */
    CHECK(find_line(multi ? "multiprocess=true" : "multiprocess=false", 0) >= 0);
    if (multi) {
        CHECK(find_line("the WebView runs its renderer in a process of its own (multiprocess), as Android 9 does", 0) >= 0);
        line = find_line("org.chromium.content.app.SandboxedProcessService", 0);
        CHECK(line >= 0 && strstr(line_at(line), "isolated, pid "));
        if (line >= 0) say("  %s", strstr(line_at(line), "process "));
        CHECK(find_line(": a class scope of its own, and its Application, org.chromium.android_webview.nonembedded.WebViewApkApplication", 0) >= 0);
        /* (Its renderer's copy of the library, loaded by Chromium's own System.loadLibrary in that process's scope.) */
        CHECK(count_lines("webview: libwebviewchromium.so loaded at ") == 1);
        CHECK(find_line("binding org.chromium.content.app.SandboxedProcessService", 0) < 0);
    } else {
        CHECK(find_line("SandboxedProcessService", 0) < 0);
    }
    {
        /* Its library holds its own size of address space, not the 130 MB the WebView asks to reserve (drivers/mg_java_webview.c). */
        unsigned mb = 0;
        line = find_line("webview: libwebviewchromium.so loaded at ", 0);
        CHECK(line >= 0 && sscanf(strstr(line_at(line), ", ") + 2, "%u MB of address space", &mb) == 1 && mb > 60);
        /* (The 32-bit ones: the library for x86_64 is itself 133 MB.) */
        if (sizeof(void *) == 4) CHECK(mb < 100);
        say("  the WebView's library: %u MB of address space", mb);
    }
    /* The text field: where it is, as the page says, once the page with it is loaded again after the redirect. */
    line = wait_line("I/WebViewTest: input-at ", 0, 300);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "input-at ") + 9, "%d,%d", &x, &y) == 2);
    if (line < 0) return g_failed;
    /* The window shows the page: the yellow bar along the top of the WebView, under the action bar and the few rows its shadow falls on, and the blue body. */
    settle();
    write_picture("webview-1");
    bar[0] = 0; bar[1] = 64; bar[2] = g_screen_w; bar[3] = 26;
    body[0] = 0; body[1] = 300; body[2] = g_screen_w; body[3] = 200;
    say("  the window: %d of %d pixels of the bar yellow, %d of %d of the body blue", count_colour(bar, 0xFFD200), bar[2] * bar[3],
        count_colour(body, 0x1E78C8), body[2] * body[3]);
    CHECK(count_colour(bar, 0xFFD200) == bar[2] * bar[3]);
    CHECK(count_colour(body, 0x1E78C8) == body[2] * body[3]);
    /*
     * The platform's software table handed over (drivers/mg_java_webview.c) and read by Chromium as it reads it -- straight
     * into the WebView bitmap's pixels, where its GPU can share textures across threads (EGLImage and fence syncs: gpu_info's
     * can_support_threaded_texture_mailbox), as ANGLE's on the phone and the stand-in's can -- and no bitmap of Chromium's own
     * that could not be made or let go.
     */
    CHECK(find_line("webview: the platform's software table is handed over", 0) >= 0);
    CHECK(find_line("webview: Chromium draws straight into a canvas's pixels", 0) >= 0);
    CHECK(find_line("Error allocating bitmap", 0) < 0 && find_line("Error unlocking java bitmap pixels", 0) < 0);
    /*
     * In a 32-bit process Chromium's budgets for the graphics processor's memory are Megler's, which are the process's
     * addresses on the phones' driver (megler.WebViewFlags.switches): put on the WebView's command line as it starts, and read
     * back from it there. A 64-bit process keeps Chromium's own.
     */
    if (sizeof(void *) == 4)
        CHECK(find_line("I/Megler: the WebView's command line has --force-gpu-mem-available-mb=64 --force-gpu-mem-discardable-limit-mb=32", 0) >= 0);
    else
        CHECK(find_line("--force-gpu-mem-available-mb=", 0) < 0);
    /* (And at Direct3D's level 9_3 no page is offered textures of depth, which nothing reads there.) */
    if (mg_flag("egl-level-9_3")) CHECK(find_line(" --disable-gl-extensions=GL_ANGLE_depth_texture,GL_OES_depth_texture", 0) >= 0);
    /*
     * A WebView made for its user agent alone (as Gameloft's games make one) has the default agent; in a 32-bit process its
     * provider waits (megler.LazyWebView), so Chromium's library is loaded only after it, for the WebView the app shows,
     * whose provider is made once the app asks more of it than its agent. (The run "sandbox" has loaded it before, for the cookies.)
     */
    {
        const int agent = find_line("I/WebViewTest: agent-only ok", 0), loading = find_line("webview: loading libwebviewchromium.so", 0);
        CHECK(agent >= 0);
        if (sizeof(void *) == 4 && !sandbox) {
            CHECK(agent >= 0 && loading > agent);
            CHECK(find_line(" ms ago has its provider now, for ", 0) >= 0);
        }
    }
    /* A tap on the field gives it the focus and asks for the keyboard. */
    shown = K.shown;
    tap(x, y);
    CHECK(wait_line("I/WebViewTest: input-focused ok", 0, 120) >= 0);
    CHECK(shown_times(shown + 1));
    say("  the keyboard was asked for: kind %d, flags %d, enter %d", (int)K.kind, (int)K.flags, (int)K.enter);
    shown = K.shown;
    megler_text_commit("hello");
    CHECK(wait_line("I/WebViewTest: input ok value=hello", 0, 120) >= 0);
    /*
     * A text area has the focus then, and the host's keyboard is asked for that. What Chromium's input connection does it does
     * on a thread of its own (InputConnection.getHandler) and refuses elsewhere: an Enter, which begins a batch edit there,
     * ended the app when all of it was called on the main thread (My Kyivstar's web page on a Lumia 735, 0.1.0.989).
     */
    CHECK(wait_line("I/WebViewTest: area-focused ok", 0, 60) >= 0);
    CHECK(shown_times(shown + 1) || K.shown > shown);                /* (Chromium may restart its input once more) */
    megler_text_commit("ab");
    megler_text_key(MEGLER_TEXT_ENTER);
    megler_text_commit("cd");
    megler_text_key(MEGLER_TEXT_BACKSPACE);
    CHECK(wait_line("I/WebViewTest: area ok value=ab|c", 0, 60) >= 0);
    settle();
    write_picture("webview-2");
    /*
     * Chromium's layers that paint only part of themselves, drawn in software as every page is here (and on a phone of
     * Direct3D feature level 9_3): each box whole, where the page says it is. With HitTestOpaqueness on -- the AOSP WebView's
     * field trial testing config turns it on -- a layer's recording is bounded by what it paints, and the software draw
     * squeezed the box of a Material-like checkbox into a third of itself, and the box in an empty layer likewise
     * (megler.WebViewFlags, which turns it off through the WebView's developer-mode flags). A layer that paints all of itself
     * is the control.
     */
    line = wait_line("I/WebViewTest: layers-at ", 0, 300);
    {
        static const char *const ids[] = { "box", "inner", "full" };
        static const u32 colours[] = { 0xD01F7A, 0x1F7AD0, 0x1FD07A };
        int ox = 0, oy = 0, k;
        CHECK(line >= 0 && sscanf(strstr(line_at(line), "layers-at ") + 10, "%d,%d", &ox, &oy) == 2);
        settle();
        write_picture("webview-3");
        for (k = 0; line >= 0 && k < 3; k++) {
            int r[4] = { 0, 0, 0, 0 }, inset[4], n;
            char key[16];
            const char *at;
            snprintf(key, sizeof(key), " %s=", ids[k]);
            at = strstr(line_at(line), key);
            CHECK(at && sscanf(at + strlen(key), "%d,%d,%d,%d", &r[0], &r[1], &r[2], &r[3]) == 4 && r[2] > 8 && r[3] > 8);
            if (!at) continue;
            /* (two pixels in from each edge: what is inside is the box's colour alone) */
            inset[0] = ox + r[0] + 2;
            inset[1] = oy + r[1] + 2;
            inset[2] = r[2] - 4;
            inset[3] = r[3] - 4;
            n = count_colour(inset, colours[k]);
            say("  the layers' page: #%s at %d,%d %dx%d, %d of its %d inner pixels its colour", ids[k], ox + r[0], oy + r[1], r[2], r[3], n,
                inset[2] * inset[3]);
            /* (squeezed, a box kept 15 to 25 of each hundred of these pixels) */
            CHECK(n * 100 >= inset[2] * inset[3] * 95);
        }
    }
    megler_key(142, true);     /* KEYCODE_F12: the app goes on */
    megler_key(142, false);
    /*
     * A page's video (Main.video): Chromium's MediaCodec draws its pictures on the surface of an image reader of native code's
     * (AImageReader, ndk/mg_image_reader.c), whose hardware buffers it draws in the page. The stand-in's decoder makes each one
     * flat grey: with ANGLE itself (MG_JAVA_ANGLE) the video's place in the window is that grey, and the page round it is there.
     * (With such readers missing it was black, or the whole page was gone: "Unable to initialize GrPromiseImageTexture".)
     */
    line = wait_line("I/WebViewTest: video ", 0, 300);
    CHECK(line >= 0 && strstr(line_at(line), "video ok "));
    if (line >= 0) {
        int v[4] = { 0, 0, 0, 0 }, ox = 0, oy = 0, px, py, grey = 0, blue[4];
        const char *at = strstr(line_at(line), " at="), *window = strstr(line_at(line), " window=");
        say("  %s", strstr(line_at(line), "video "));
        CHECK(at && sscanf(at + 4, "%d,%d,%d,%d", &v[0], &v[1], &v[2], &v[3]) == 4 && window && sscanf(window + 8, "%d,%d", &ox, &oy) == 2 && v[2] > 60 && v[3] > 40);
        settle();
        write_picture("webview-video");
        for (py = oy + v[1] + 4; py < oy + v[1] + v[3] - 4; py++)
            for (px = ox + v[0] + 4; px < ox + v[0] + v[2] - 4; px++) {
                const u32 c = pixel(px, py);
                if ((c & 255) > 8 && (c & 255) == (c >> 8 & 255) && (c & 255) == (c >> 16 & 255)) grey++;
            }
        blue[0] = ox;
        blue[1] = oy + v[1] + v[3] + 8;
        blue[2] = v[2];
        blue[3] = 40;
        say("  the page's video: %d of its %d pixels grey, %d of %d under it the page's blue%s", grey, (v[2] - 8) * (v[3] - 8), count_colour(blue, 0x1E78C8), blue[2] * blue[3],
            g_angle_on ? "" : " (OpenGL ES is a stand-in that draws nothing: not looked at)");
        if (g_angle_on) {
            CHECK(grey * 100 >= (v[2] - 8) * (v[3] - 8) * 98);
            CHECK(count_colour(blue, 0x1E78C8) == blue[2] * blue[3]);
        }
        /* And the page takes the picture itself, on a canvas and as a texture of WebGL's: the same grey (Main.videoTaken). */
        line = find_line("I/WebViewTest: video-taken ", 0);
        CHECK(line >= 0);
        if (line >= 0) say("  %s", strstr(line_at(line), "video-taken "));
        if (line >= 0 && g_angle_on) {
            const char *canvas = strstr(line_at(line), " canvas="), *webgl = strstr(line_at(line), " webgl=");
            int c[4] = { 0, 0, 0, 0 }, g[4] = { 0, 0, 0, 0 };
            CHECK(canvas && sscanf(canvas + 8, "%d.%d.%d.%d", &c[0], &c[1], &c[2], &c[3]) == 4 && c[0] > 8 && c[0] == c[1] && c[1] == c[2] && c[3] == 255);
            CHECK(webgl && sscanf(webgl + 7, "%d.%d.%d.%d", &g[0], &g[1], &g[2], &g[3]) == 4 && g[0] > 8 && g[0] == g[1] && g[1] == g[2] && g[3] == 255);
            CHECK(strstr(line_at(line), " error=0"));
        }
        megler_key(142, true);
        megler_key(142, false);
        /*
         * And in full screen (Main.fullVideo), which a tap on it asks for: Chromium gives the app a view of its own for its window,
         * no WebView, and draws the page in that: the video from side to side, black above and below it. (A page was drawn in a
         * WebView's onDraw alone: every frame of that view threw, and the video was black in full screen in every app that shows
         * web pages; Via on an HP Elite x3, 0.1.0.1013.) Then back: the page as it was.
         */
        line = wait_line("I/WebViewTest: full-at ", 0, 300);
        CHECK(line >= 0 && sscanf(strstr(line_at(line), "full-at ") + 8, "%d,%d", &px, &py) == 2);
        if (line >= 0) tap(px, py);
        line = wait_line("I/WebViewTest: full ", 0, 300);
        CHECK(line >= 0 && strstr(line_at(line), "full ok "));
        if (line >= 0) {
            int f[4] = { 0, 0, 0, 0 }, seen[4], above[4], tries;
            at = strstr(line_at(line), " at=");
            say("  %s", strstr(line_at(line), "full "));
            CHECK(at && sscanf(at + 4, "%d,%d,%d,%d", &f[0], &f[1], &f[2], &f[3]) == 4 && f[2] >= 300 && f[3] > f[2]);
            seen[0] = f[0] + 4;
            seen[2] = f[2] - 8;
            seen[3] = f[2] * 3 / 4 - 8;
            seen[1] = f[1] + (f[3] - f[2] * 3 / 4) / 2 + 4;
            above[0] = f[0];
            above[1] = f[1];
            above[2] = f[2];
            above[3] = (f[3] - f[2] * 3 / 4) / 2 - 4;
            /* (Its first frame there needs programs of the graphics library's own not made yet: each is compiled first.) */
            for (tries = 0; tries < 80; tries++) {
                settle();
                for (grey = 0, py = seen[1]; py < seen[1] + seen[3]; py++)
                    for (px = seen[0]; px < seen[0] + seen[2]; px++) {
                        const u32 c = pixel(px, py);
                        if ((c & 255) > 8 && (c & 255) == (c >> 8 & 255) && (c & 255) == (c >> 16 & 255)) grey++;
                    }
                if (!g_angle_on || grey * 100 >= seen[2] * seen[3] * 98) break;
                mg_sleep_ns(250000000ull);
            }
            write_picture("webview-full");
            say("  the page's video in full screen, after %d ms: %d of its %d pixels grey, %d of %d above it black", tries * 250, grey, seen[2] * seen[3], count_colour(above, 0), above[2] * above[3]);
            if (g_angle_on) {
                CHECK(grey * 100 >= seen[2] * seen[3] * 98);
                /* (But for the picture of Chromium's button there, "play on another screen".) */
                CHECK(count_colour(above, 0) * 100 >= above[2] * above[3] * 98);
            }
            megler_key(142, true);
            megler_key(142, false);
            CHECK(wait_line("I/WebViewTest: full-left ok", 0, 300) >= 0);
            settle();
            write_picture("webview-full-left");
            for (grey = 0, py = oy + v[1] + 4; py < oy + v[1] + v[3] - 4; py++)
                for (px = ox + v[0] + 4; px < ox + v[0] + v[2] - 4; px++) {
                    const u32 c = pixel(px, py);
                    if ((c & 255) > 8 && (c & 255) == (c >> 8 & 255) && (c & 255) == (c >> 16 & 255)) grey++;
                }
            say("  and back in the page: %d of its %d pixels grey, %d of %d under it the page's blue", grey, (v[2] - 8) * (v[3] - 8), count_colour(blue, 0x1E78C8), blue[2] * blue[3]);
            if (g_angle_on) {
                CHECK(grey * 100 >= (v[2] - 8) * (v[3] - 8) * 98);
                CHECK(count_colour(blue, 0x1E78C8) == blue[2] * blue[3]);
            }
            megler_key(142, true);
            megler_key(142, false);
        }
    }
    /* A second WebView, a banner, drawn through a RenderNode, dismissed and destroyed between its draws: the app goes on. */
    CHECK(wait_line("I/WebViewTest: dismiss ok", 0, 300) >= 0);
    /*
     * A page's <input type=file> in a WebView the app gives no chrome client (it is none to the app: getWebChromeClient is
     * null): tapped, it opens the phone's picker -- the stand-in (system_pick) picks its picture -- where Android's WebView
     * with no client answers it with nothing; and the page reads the file through the picked file's content: URI, its name,
     * type and bytes as Chromium has them from the provider (megler.Pickers).
     */
    line = wait_line("I/WebViewTest: file-at ", 0, 300);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "file-at ") + 8, "%d,%d", &x, &y) == 2);
    CHECK(line >= 0 && strstr(line_at(line), "chrome-client=null"));
    if (line >= 0) CHECK(tap_until(x, y, " (a WebView's file input of image/*) asked of the shell"));
    CHECK(wait_line("I/WebViewTest: file-input ok photo.png image/png ", 0, 300) >= 0);
    /* (Whatever the request's number is: a data folder kept from an earlier start goes on counting.) */
    CHECK(find_line(" (a WebView's file input of image/*): the page's file input has 1 file (.png)", 0) >= 0);
    /*
     * An in-app message as Spotify's shows one (Main.popup): a page handed over with loadData in base64, an interface object
     * with overloaded methods, the page's touchable rectangles in CSS pixels times the app's density, a filter that keeps the
     * WebView every touch outside them. The page's scale is the app's density; the overloads reach the app off the main
     * thread; a tap on the button's middle goes through the filter to the page, whose click calls callV2 with its boolean.
     */
    CHECK(wait_line("I/WebViewTest: popup document-ready without rectangles", 0, 300) >= 0);
    line = wait_line("I/WebViewTest: popup-at ", 0, 300);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "popup-at ") + 9, "%d,%d", &x, &y) == 2);
    CHECK(find_line("I/WebViewTest: popup-scale ok", 0) >= 0);
    CHECK(find_line("I/WebViewTest: popup document-ready [{", 0) >= 0 && strstr(line_at(find_line("I/WebViewTest: popup document-ready [{", 0)), "main=false"));
    if (line >= 0) {
        settle();
        tap(x, y);
    }
    CHECK(wait_line("I/WebViewTest: popup-touch ", 0, 120) >= 0 && strstr(line_at(wait_line("I/WebViewTest: popup-touch ", 0, 1)), " inside "));
    line = wait_line("I/WebViewTest: popup ok id=open", 0, 120);
    CHECK(line >= 0);
    /* (The message's container is raised over a flat sibling added after it: the tap is the raised one's, by Z, as on Android.) */
    CHECK(find_line("I/WebViewTest: popup-under ", 0) < 0);
    /* (The app goes on from the page's call alone: without it nothing below comes, and each step would be waited for.) */
    if (line < 0) return g_failed;
    line = find_line("I/WebViewTest: popup-scale ", 0);
    if (line >= 0) say("  the in-app message: %s", strstr(line_at(line), "popup-scale "));
    /*
     * A mouse over WebViews, as Android has one (Main.mouse; issues #97, #98, #104). The left button's click on the page's
     * button, its press and release moved over it first: Chromium makes pointerdown, mousedown, pointerup, mouseup and click
     * of a mouse of ACTION_BUTTON_PRESS and _RELEASE, as on Android (a Capacitor game's cards took no click, a canvas
     * no press).
     */
    line = wait_line("I/WebViewTest: mouse-at ", 0, 300);
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "mouse-at ") + 9, "%d,%d", &x, &y) == 2);
    line = find_line("I/WebViewTest: mouse-wheel-factor ", 0);
    if (line >= 0) say("  %s", strstr(line_at(line), "mouse-wheel-factor "));
    if (x > 0) {
        settle();
        megler_mouse(MEGLER_MOUSE_HOVER, (float)x - 10.0f, (float)y, 0.0f);
        megler_mouse(MEGLER_MOUSE_HOVER, (float)x, (float)y, 0.0f);
        mg_sleep_ns(100000000ull);
        megler_mouse(MEGLER_MOUSE_BUTTONS, (float)x, (float)y, (float)MEGLER_BUTTON_PRIMARY);
        mg_sleep_ns(80000000ull);
        megler_mouse(MEGLER_MOUSE_BUTTONS, (float)x, (float)y, 0.0f);
    }
    line = wait_line("I/WebViewTest: mouse-click ", 0, 120);
    CHECK(line >= 0 && strstr(line_at(line), "mouse-click ok"));
    if (line >= 0) say("  the mouse's click on the page: %s", strstr(line_at(line), "mouse-click "));
    /*
     * The right button on the page's text: Chromium's menu for a mouse's selection (SelectionPopupControllerImpl, Android 14's
     * drop-down) inflated from the WebView's own layout and shown as a window of its own, which takes the focus from the
     * app's; the app lives on (its ListView was null: the app ended, issue #98). The phone's Back closes the menu.
     */
    line = wait_line("I/WebViewTest: mouse-text-at ", 0, 120);
    x = y = 0;
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "mouse-text-at ") + 14, "%d,%d", &x, &y) == 2);
    /* (Not where the app is told of an older Android, by the flag sdk-28: that Chromium has none.) */
    if (x > 0 && find_line("java: the app is told it runs on API ", 0) < 0) {
        int focus = find_line("I/WebViewTest: window-focus false", 0);
        megler_mouse(MEGLER_MOUSE_HOVER, (float)x, (float)y, 0.0f);
        mg_sleep_ns(100000000ull);
        megler_mouse(MEGLER_MOUSE_BUTTONS, (float)x, (float)y, (float)MEGLER_BUTTON_SECONDARY);
        mg_sleep_ns(80000000ull);
        megler_mouse(MEGLER_MOUSE_BUTTONS, (float)x, (float)y, 0.0f);
        CHECK(wait_line("I/WebViewTest: window-focus false", focus + 1, 60) > focus);
        settle();
        write_picture("webview-4");
        CHECK(find_line("E/Looper: uncaught exception", 0) < 0);
        megler_key(4, true);     /* KEYCODE_BACK: the menu goes */
        megler_key(4, false);
        CHECK(wait_line("I/WebViewTest: window-focus true", focus + 1, 60) > focus);
    }
    /*
     * The wheel over the WebView in the list (as GitHub's README in its RecyclerView), and then over a page taller than its
     * WebView: that page scrolls, by Chromium's notch (the theme's listPreferredItemHeight). Before, a notch moved Chromium
     * by nothing.
     */
    megler_key(140, true);     /* KEYCODE_F10 */
    megler_key(140, false);
    line = wait_line("I/WebViewTest: mouse-wheel-at ", 0, 180);
    x = y = 0;
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "mouse-wheel-at ") + 15, "%d,%d", &x, &y) == 2);
    if (x > 0) {
        megler_mouse(MEGLER_MOUSE_HOVER, (float)x, (float)y, 0.0f);
        for (i = 0; i < 3; i++) {
            megler_mouse(MEGLER_MOUSE_WHEEL, (float)x, (float)y, -1.0f);
            mg_sleep_ns(50000000ull);
        }
        settle();
    }
    megler_key(139, true);     /* KEYCODE_F9 */
    megler_key(139, false);
    line = wait_line("I/WebViewTest: mouse-wheel-list ", 0, 60);
    CHECK(line >= 0 && strstr(line_at(line), "mouse-wheel-list ok "));      /* (what the page leaves of the wheel moves the list) */
    if (line >= 0) say("  the wheel over the WebView in the list: %s", strstr(line_at(line), "mouse-wheel-list "));
    line = wait_line("I/WebViewTest: mouse-scroll-at ", 0, 120);
    x = y = 0;
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "mouse-scroll-at ") + 16, "%d,%d", &x, &y) == 2);
    if (x > 0) {
        megler_mouse(MEGLER_MOUSE_HOVER, (float)x, (float)y, 0.0f);
        for (i = 0; i < 3; i++) {
            megler_mouse(MEGLER_MOUSE_WHEEL, (float)x, (float)y, -1.0f);
            mg_sleep_ns(50000000ull);
        }
    }
    line = wait_line("I/WebViewTest: mouse-scroll ", find_line("I/WebViewTest: mouse-scroll-at ", 0) + 1, 120);
    CHECK(line >= 0 && strstr(line_at(line), "mouse-scroll ok"));
    if (line >= 0) say("  the wheel over a page taller than its WebView: %s", strstr(line_at(line), "mouse-scroll "));
    /* A page that changed as the view beside it moved, and said nothing of it (Main.beside): on the screen as it is now. */
    line = wait_line("I/WebViewTest: beside-at ", 0, 180);
    x = y = 0;
    CHECK(line >= 0 && sscanf(strstr(line_at(line), "beside-at ") + 10, "%d,%d", &x, &y) == 2);
    /* (Looked at for ten seconds at most, as another page of the app's goes on drawing: waiting for the whole app to be still took a minute.) */
    {
        int tries;
        for (tries = 0; x > 0 && tries < 100 && pixel(x, y) != 0x20A040; tries++) mg_sleep_ns(100000000ull);
    }
    CHECK(x > 0 && pixel(x, y) == 0x20A040);
    if (x > 0) say("  a page that changed as the view beside it moved: %06x at %d,%d", (unsigned)pixel(x, y), x, y);
    if (x > 0 && pixel(x, y) != 0x20A040) write_picture("webview-beside");
    /* (That page's answer about bar codes, before the key takes the page away: on a busy PC it came a moment after, and nobody was there to hear it.) */
    line = wait_line("I/WebViewTest: barcode: ", 0, 60);
    CHECK(line >= 0 && !strstr(line_at(line), "undefined\"") == !strstr(line_at(line), "\"none\""));
    if (line >= 0) say("  %s", line_at(line));
    megler_key(140, true);     /* KEYCODE_F10 */
    megler_key(140, false);
    /* A page in a row that a list has moved up by a window, and one in a column that a ScrollView has scrolled by one (Main.row): what came into the window is drawn, at its top and at its bottom. */
    {
        static const char *const ways[] = { "I/WebViewTest: row-at ", "I/WebViewTest: scrolled-at " };
        int way;
        for (way = 0; way < 2; way++) {
            int bottom = 0, tries;
            line = wait_line(ways[way], 0, 180);
            x = y = 0;
            CHECK(line >= 0 && sscanf(strstr(line_at(line), "-at ") + 4, "%d,%d,%d", &x, &y, &bottom) == 3);
            /* (As above.) */
            for (tries = 0; x > 0 && tries < 100 && (pixel(x, y) != 0x20A040 || pixel(x, bottom) != 0x20A040); tries++) mg_sleep_ns(100000000ull);
            CHECK(x > 0 && pixel(x, y) == 0x20A040);
            CHECK(x > 0 && pixel(x, bottom) == 0x20A040);
            if (x > 0) say("  a page in a %s: %06x at %d,%d, %06x at %d,%d", way ? "column that scrolled" : "row that moved", (unsigned)pixel(x, y), x, y, (unsigned)pixel(x, bottom), x, bottom);
            if (x > 0 && (pixel(x, y) != 0x20A040 || pixel(x, bottom) != 0x20A040)) write_picture(way ? "webview-scrolled" : "webview-row");
            megler_key(140, true);     /* KEYCODE_F10 */
            megler_key(140, false);
        }
    }
    /*
     * The renderer in a process of its own is ended (WebViewRenderProcess.terminate): its process ends (its last binding goes),
     * the WebView the app watches is told onRenderProcessGone -- not a crash -- and the app goes on; a new WebView's page is
     * then drawn by a new renderer process. In a single process there is none to end.
     */
    CHECK(wait_line(multi ? "I/WebViewTest: render-process apart" : "I/WebViewTest: render-process none", 0, 300) >= 0);
    if (multi) {
        int first;
        CHECK(wait_line("I/WebViewTest: terminate true", 0, 60) >= 0);
        CHECK(wait_line("ends: its last binding went (org.chromium.content.app.SandboxedProcessService", 0, 120) >= 0);
        CHECK(wait_line("I/WebViewTest: render-process-gone ok stage=20 did-crash=false", 0, 120) >= 0);
        CHECK(wait_line("I/WebViewTest: renderer-again ok", 0, 600) >= 0);
        first = find_line("org.chromium.content.app.SandboxedProcessService", 0);
        CHECK(first >= 0 && find_line("org.chromium.content.app.SandboxedProcessService", first + 1) > first);
        CHECK(find_line("Render process's crash wasn't handled", 0) < 0);
    }
    expect_line("I/WebViewTest: done", &at, 120);
    for (i = 0; i < g_nlines; i++)
        if (strstr(g_lines[i], "/WebViewTest: ") && strstr(g_lines[i], " FAILED")) say("  %s", g_lines[i]);
    back_and_end("I/WebViewTest: onDestroy", &at);
    say_app_lines("/WebViewTest: ");
    return g_failed;
}

int mg_tests_java_run(const char *which, const char *apk, const char *android_root, const char *picture_dir, int verbose)
{
    g_verbose = verbose;
    g_profile_step = getenv("MG_JAVA_PROFILE");
    /* MG_JAVA_TRACE=1: the runtime's trace, which names every class it links and every exception thrown, caught or not. */
    if (getenv("MG_JAVA_TRACE") && atoi(getenv("MG_JAVA_TRACE")) > 0) mg_dvm_set_trace(atoi(getenv("MG_JAVA_TRACE")));
    profile_begin("start");
    W.dir = picture_dir;
    if (picture_dir) mg_path_mkdirs(picture_dir);
    g_portrait = !strcmp(which, "demos");
    g_any_app = !strcmp(which, "app");
    /* MG_JAVA_SPLITS: for an app that is not a test's, the folder of its splits (as the library keeps an app's beside its base). */
    if (g_any_app && getenv("MG_JAVA_SPLITS")) g_splits_dir = mg_strdup(getenv("MG_JAVA_SPLITS"));
    g_crash_app = !strcmp(which, "crash");
    g_camera_app = !strcmp(which, "camera");
    g_gl_app = !strcmp(which, "gl");
    /* (hello is begun before its shell is ready for it.) */
    g_begin_early = !strcmp(which, "hello");
    g_webview_app = !strcmp(which, "webview");
    g_bluetooth_app = !strcmp(which, "bluetooth");
    g_nfc_app = !strcmp(which, "nfc");
    g_pickers_app = !strcmp(which, "pickers");
    g_webview_app = !strcmp(which, "webview");
    g_data_app = !strcmp(which, "data");
    g_microg_app = !strcmp(which, "microg");
    /* gms-host runs where Windows finds the phone by the cell network alone (600 m), as Transit's user's phone does: Google Play
       services' network location's fix is then the better one (run_gms_host). */
    mg_location_standin_cell(!strcmp(which, "gms-host"));
    /* The data app runs with the phone's look told (megler_set_theme): a cobalt accent and a light theme; its step theme-accent checks what an app sees of it. */
    if (!strcmp(which, "data")) megler_set_theme(0xFF0063B1u, false);
    /* The camera app's second run: every camera refused, as Windows refuses Megler the camera when the user has said no. */
    mg_camera_standin_refuse(g_camera_app && g_script_count && !strcmp(g_script[0], "denied"));
    /* The shell does not compose the window ("readback"): the core reads the GL frames back and composes it, as before. */
    GL.refuse = g_script_count && !strcmp(g_script[0], "readback");
    GL.windows = g_script_count && !strcmp(g_script[0], "windows");
    /* natives runs with the flag trace-surfaces on (a file in the data folder's flags, as on the phone): natives_windows checks what it says. */
    if (!strcmp(which, "natives")) {
        char *flags = mg_sprintf("%s/flags", megler_data_dir()), *flag = mg_sprintf("%s/flags/trace-surfaces", megler_data_dir());
        mg_path_mkdirs(flags);
        mg_file_write_all(flag, "", 0);
        free(flags);
        free(flag);
        natives_older_libraries(apk);
    }
    /*
     * data runs with the flag texture-pictures on: a decoder's pictures go through a SurfaceTexture's reader though the stand-in shares no textures ("codec-gl"); and
     * with stand-in-phone, without which it does nothing: many of its steps act on what is everybody's on a phone (its Main.java says which).
     */
    if (!strcmp(which, "data")) {
        static const char *const k_flag[] = { "texture-pictures", "stand-in-phone" };
        char *flags = mg_sprintf("%s/flags", megler_data_dir());
        size_t n;
        mg_path_mkdirs(flags);
        for (n = 0; n < MG_COUNT(k_flag); n++) {
            char *flag = mg_sprintf("%s/%s", flags, k_flag[n]);
            mg_file_write_all(flag, "", 0);
            free(flag);
        }
        free(flags);
    }
    /* webview's other runs: with the flag webview-multiprocess, its renderer in a process of its own; and with the WebView
       package's JavaScript sandbox before the first WebView (run_webview; the app asks for the flag test-js-sandbox); and with nothing
       but a browser's tab (run_webview_tab; test-browser-tab). */
    if (!strcmp(which, "webview") && g_script_count && (!strcmp(g_script[0], "multiprocess") || !strcmp(g_script[0], "sandbox") || !strcmp(g_script[0], "tab"))) {
        char *flags = mg_sprintf("%s/flags", megler_data_dir()),
             *flag = mg_sprintf("%s/flags/%s", megler_data_dir(), !strcmp(g_script[0], "tab") ? "test-browser-tab" : strcmp(g_script[0], "sandbox") ? "webview-multiprocess" : "test-js-sandbox");
        mg_path_mkdirs(flags);
        mg_file_write_all(flag, "", 0);
        free(flags);
        free(flag);
    }
    /* scroll's second run: with the flag no-node-damage, its frames drawn by the views' rectangles alone (run_scroll). */
    if (!strcmp(which, "scroll") && g_script_count && !strcmp(g_script[0], "no-node-damage")) {
        char *flags = mg_sprintf("%s/flags", megler_data_dir()), *flag = mg_sprintf("%s/flags/no-node-damage", megler_data_dir());
        mg_path_mkdirs(flags);
        mg_file_write_all(flag, "", 0);
        free(flags);
        free(flag);
    }
    /* crash's other runs: its Application throws as it starts (run_crash_early, run_crash_handled; the app asks for the flag). In the two its own exit ends the run,
       not this process. */
    if (!strcmp(which, "crash") && g_script_count) {
        char *flags = mg_sprintf("%s/flags", megler_data_dir()), *flag = mg_sprintf("%s/flags/test-crash-%s", megler_data_dir(), g_script[0]);
        if (strcmp(g_script[0], "early")) mg_atomic_xchg(&mg_guest_exit_stays, 1);
        mg_path_mkdirs(flags);
        mg_file_write_all(flag, "", 0);
        free(flags);
        free(flag);
    }
    /* The data app's second run is on another battery than the one the core has when nobody has said: what the app then reads is what was set here. */
    if ((!strcmp(which, "data") && g_script_count && !strcmp(g_script[0], "run:2")) || getenv("MG_JAVA_BATTERY"))      /* (or for a look at an app that shows it) */
        mg_battery_set(&k_battery_run2);
    /* And with its cache to be cleared as it starts, as Megler's app page asks for it (megler_ask_clear_cache): its step cache-cleared
       finds what the first run left in its cache folders gone, and its other files there. */
    if (!strcmp(which, "data") && g_script_count && !strcmp(g_script[0], "run:2")) {
        CHECK(megler_ask_clear_cache("megler.test.data") && megler_clear_cache_asked("megler.test.data"));
    }
    /* And the copy of its deflated DEX the first run inflated into the data folder's dex damaged (damage_dex_copies): the second
       run inflates it again from its APK as its first class is needed, and goes on (run_data). */
    if (!strcmp(which, "data") && g_script_count && !strcmp(g_script[0], "run:2")) CHECK(damage_dex_copies() >= 1);
    /* And in a time zone the shell names, as it must, before the app starts: one with summer time, and in the second run a name that is no zone's. */
    if (!strcmp(which, "data")) megler_set_timezone(g_script_count && !strcmp(g_script[0], "run:2") ? "Nowhere/At_All" : "Europe/Berlin");
    /* And in the language and region the shell names, likewise before the start: English (United States), and in the second run Russian (Russia). */
    if (!strcmp(which, "data")) megler_set_locale(g_script_count && !strcmp(g_script[0], "run:2") ? "ru-RU" : "en-US");
    if (getenv("MG_JAVA_LANGUAGE")) megler_set_locale(getenv("MG_JAVA_LANGUAGE"));      /* (for a look at an app in another: ar-EG, he-IL) */
    /* For an app that is not a test's, MG_JAVA_TIMEZONE names the zone it is started in: a real app as on a phone that has one. */
    if (!strcmp(which, "app") && getenv("MG_JAVA_TIMEZONE")) megler_set_timezone(getenv("MG_JAVA_TIMEZONE"));
    /* And MG_JAVA_INSETS what the phone's bars cover, "left,top,right,bottom", known before the app starts as on a phone (the step insets: tells it later). */
    if (!strcmp(which, "app") && getenv("MG_JAVA_INSETS")) {
        int l, t, r, b;
        if (sscanf(getenv("MG_JAVA_INSETS"), "%d,%d,%d,%d", &l, &t, &r, &b) == 4) megler_set_insets(l, t, r, b);
    }
    /* The test apps' frames drawn in part are each checked against the whole screen drawn again (megler.ViewRoot.checkPart). */
    mg_java_check_partial(!g_any_app);
    /*
     * And the collector runs often under the test apps (every 2 MB made) with its poison on: an object freed while something
     * still used it would read as 0xDB. An app that is not a test's runs as on the phone.
     */
    if (!g_any_app) {
        mg_dvm_gc_set_poison(true);
        mg_dvm_gc_set_min_budget(2u << 20);
        /* And it compacts after every collection, as in the runtime's tests (mg_dvm_tests.c), unless MEGLER_GC_COMPACT says otherwise. */
        if (!getenv("MEGLER_GC_COMPACT")) mg_dvm_gc_set_compact(2);
    }
    /*
     * OpenGL ES is the stand-in that draws, as for any app here: there is no ANGLE under qemu or on this PC. A real app that
     * asks the GPU's name is told "stand-in for OpenGL ES". It makes OpenGL ES 1 as ANGLE does, with a configuration alone --
     * but in the runs whose shell refuses the frames ("readback"), where it plays an EGL without version 1: `gl` checks both.
     */
    if (getenv("MG_JAVA_ANGLE") && *getenv("MG_JAVA_ANGLE")) {
        /* ANGLE itself, loaded from that folder; EGL then finds it loaded by its name (ndk/mg_egl.c, angle). */
        char *gles = mg_sprintf("%s/libGLESv2.dll", getenv("MG_JAVA_ANGLE")), *egl = mg_sprintf("%s/libEGL.dll", getenv("MG_JAVA_ANGLE"));
        AT.on = mg_dl_open(gles) != NULL && mg_dl_open(egl) != NULL;
        g_angle_on = AT.on;
        say("OpenGL ES is %s (MG_JAVA_ANGLE)", AT.on ? "ANGLE itself, from that folder" : "nothing: ANGLE did not load from that folder");
        free(gles);
        free(egl);
        CHECK(AT.on);
        if (!AT.on) return g_failed;
        mg_egl_set_provider(NULL);
    } else {
        mg_egl_set_provider(mg_gl_standin);
    }
    mg_gl_standin_reset(true, !GL.refuse);
    /*
     * An app that brings a GL stack of its own -- the WebView's Chromium, whose ANGLE loads every function of EGL and OpenGL ES
     * and makes its context before the first page -- gets every function there (the stand-in's complete mode). A test app
     * of OpenGL from Java gets the stand-in as it is, which says "no such function" for what it does not have.
     */
    mg_gl_standin_set_complete(g_any_app || !strcmp(which, "webview"));
    /* (MG_JAVA_GL=complete3: that driver of OpenGL ES 3.0, for an app's engine that wants 3.0 -- Unity 6's.) */
    mg_gl_standin_set_complete3(g_any_app && getenv("MG_JAVA_GL") && !strcmp(getenv("MG_JAVA_GL"), "complete3"));
    /*
     * `splits` is given a bundle, unpacked first as the shell unpacks one; the app is its base and the folder of its splits.
     * So is `app` when what it is given is named as a bundle (.apks, .xapk, .apkm): a real app that comes in several APKs.
     */
    if (!strcmp(which, "splits") || !strcmp(which, "isolated") || (g_any_app && strlen(apk) > 5 && (!strcmp(apk + strlen(apk) - 5, ".apks") || !strcmp(apk + strlen(apk) - 5, ".xapk") ||
                                       !strcmp(apk + strlen(apk) - 5, ".apkm")))) {
        char *base = NULL;
        if (!unpack_bundle(apk, &base)) {
            free(base);
            say("%d checks, %d failed", g_checks, g_failed);
            return g_failed;
        }
        apk = base;
    }
    /*
     * `playclient` and `playstore` are run in turn over one data folder (run_playclient): the client from its copy in the
     * library, with the splits the Play Store's run has added beside it; its first run (the script's `no-store`) on a phone
     * that has no Play Store, and one (`lost`) with the split the Play Store added taken away.
     */
    g_play_client = !strcmp(which, "playclient");
    g_play_store = !strcmp(which, "playstore");
    g_play_confirm = g_play_client && g_script_count && !strcmp(g_script[0], "confirm");
    g_play_store_confirm = g_play_store && g_script_count && !strcmp(g_script[0], "confirm");
    g_play_confirmed = g_play_store && g_script_count && !strcmp(g_script[0], "confirmed");
    g_play_no_store = g_play_client && g_script_count && !strcmp(g_script[0], "no-store");
    g_play_lost = g_play_client && g_script_count && !strcmp(g_script[0], "lost");
    g_play_running = g_play_client && g_script_count && !strcmp(g_script[0], "running");
    g_play_held = g_play_client && g_script_count && !strcmp(g_script[0], "held");
    /* Google Play licensing: the client (`no-store`: on a phone without the Play Store), and the Play Store's run on what it
       left (`licensing`). */
    g_lvl_client = !strcmp(which, "lvlclient");
    g_lvl_no_store = g_lvl_client && g_script_count && !strcmp(g_script[0], "no-store");
    g_lvl_store = g_play_store && g_script_count && !strcmp(g_script[0], "licensing");
    /* (`refused`: the Play Store's start in the background refused; `held`: the run after, whose checks that holds back.) */
    g_lvl_refused = g_lvl_client && g_script_count && !strcmp(g_script[0], "refused");
    g_lvl_held = g_lvl_client && g_script_count && !strcmp(g_script[0], "held");
    g_procs_alias = !strcmp(which, "procs") && g_script_count && !strcmp(g_script[0], "alias");
    /* `push`: opened by its user, or started for what waits: three messages, one that is none and one that is being written. */
    if (!strcmp(which, "push")) {
        char *flags = mg_sprintf("%s/flags", megler_data_dir()), *soon = mg_sprintf("%s/push-soon", flags);
        FILE *f;
        mg_atomic_xchg(&mg_guest_exit_stays, 1);
        g_push_opened = g_script_count && !strcmp(g_script[0], "opened");
        mg_path_mkdirs(flags);
        f = fopen(soon, "wb");
        if (f) fclose(f);
        free(soon);
        free(flags);
        if (!g_push_opened) {
            push_message("1767225600-0002", 2, "sdoes\twork\n");
            push_message("1767225600-0001", 1, "sbody\ttwo\\nlines\\tand \\\\ \xd0\x9f\nbrawData\t00ff10\n");
            push_message("1767225600-0003", 3, "");
            push_message("1767225600-0005.new", 5, "");
            {
                char *none = mg_sprintf("%s/services/data/push/megler.test.push/1767225600-0004", megler_storage_dir());
                f = fopen(none, "wb");
                if (f) { fputs("nothing of a message\n\nq\t\n", f); fclose(f); }
                free(none);
            }
            megler_start_activity(MEGLER_BACKGROUND_PREFIX MEGLER_PUSH_REQUEST);
            megler_start_activity(MEGLER_PUSH_REQUEST);     /* (and as the shell sees that some wait: nothing of what it was started for changes) */
        }
    }
    /* `phoenix`: which of its three runs this is; the app's own exit ends the run, not this process (mg_guest_exit_stays). */
    if (!strcmp(which, "phoenix")) {
        g_phoenix_run = !g_script_count ? 1 : !strcmp(g_script[0], "stale") ? 4 : !strcmp(g_script[0], "third") ? 3 : !strcmp(g_script[0], "second") ? 2
                        : !strcmp(g_script[0], "kills") ? 5 : !strcmp(g_script[0], "killed") ? 6 : !strcmp(g_script[0], "covers") ? 7 : !strcmp(g_script[0], "covered") ? 8 : 1;
        mg_atomic_xchg(&mg_guest_exit_stays, 1);
        if (g_phoenix_run == 4) phoenix_stale_record();
        if (g_phoenix_run == 5 || g_phoenix_run == 7) {
            /* (What tells Main: a file in its own data folder.) */
            char *dir = mg_sprintf("%s/apps/megler.test.phoenix/data", megler_data_dir()), *file = mg_sprintf("%s/%s", dir, g_script[0]);
            FILE *f;
            mg_path_mkdirs(dir);
            f = fopen(file, "wb");
            CHECK(f != NULL);
            if (f) fclose(f);
            free(dir);
            free(file);
        }
    }
    /* A real app (run_app): how it had ended before, MG_JAVA_ENDED=unseen or otherwise; not said without it. */
    if (g_any_app && getenv("MG_JAVA_ENDED")) g_ended_unseen = !strcmp(getenv("MG_JAVA_ENDED"), "unseen") ? MEGLER_ENDED_UNSEEN : MEGLER_ENDED_OTHERWISE;
    /* `kept`: which of its runs this is, and how the one before ended. */
    if (!strcmp(which, "kept")) {
        static const char *const k_runs[] = { "leaves", "comes", "closed", "asked", "result", "fails", "over", "seen", "goes", "clears", "kills", "killed", "quits", "breaks", "broken", "notes", "noted" };
        for (g_kept_run = 1; g_script_count && g_kept_run < (int)MG_COUNT(k_runs) && strcmp(g_script[0], k_runs[g_kept_run - 1]); g_kept_run++) {}
        g_ended_unseen = g_kept_run == KEPT_COMES || g_kept_run == KEPT_ASKED || g_kept_run == KEPT_RESULT || g_kept_run == KEPT_FAILS || g_kept_run == KEPT_SEEN || g_kept_run == KEPT_GOES ? MEGLER_ENDED_UNSEEN
                         : g_kept_run == KEPT_CLOSED || g_kept_run == KEPT_NOTED ? MEGLER_ENDED_BY_USER : MEGLER_ENDED_OTHERWISE;
        if (g_kept_run == KEPT_FAILS || g_kept_run == KEPT_OVER || g_kept_run == KEPT_GOES || g_kept_run == KEPT_CLEARS || g_kept_run == KEPT_KILLS || g_kept_run == KEPT_NOTES || g_kept_run == KEPT_NOTED) kept_tell(k_runs[g_kept_run - 1], true);
        if (g_kept_run == KEPT_ASKED) megler_start_activity("megler.test.kept.Third");
        if (g_kept_run == KEPT_NOTED) {
            char key[40] = "", ask[80], *path = kept_path("note-key");
            FILE *f = fopen(path, "rb");
            CHECK(f && fread(key, 1, sizeof(key) - 1, f) > 0);
            if (f) fclose(f);
            free(path);
            snprintf(ask, sizeof(ask), "megler.notification:%s", key);
            megler_start_activity(ask);
        }
        mg_atomic_xchg(&mg_guest_exit_stays, 1);
    }
    if (g_play_client) apk = play_client_before(apk);
    /* `first`: the player's start on a PC (the script's `pc`) or an Xbox (`xbox`), what it tells the core before megler_run. */
    g_first_xbox = !strcmp(which, "first") && g_script_count && !strcmp(g_script[0], "xbox");
    if (!strcmp(which, "first")) first_before_run();
    if (start(apk, android_root)) {
        if (!strcmp(which, "first")) run_first();
        else if (!strcmp(which, "microg")) run_microg();
        else if (!strcmp(which, "gms-host")) run_gms_host();
        else if (!strcmp(which, "demos")) run_demos();
        else if (!strcmp(which, "natives")) run_natives();
        else if (!strcmp(which, "crash")) !g_script_count ? run_crash() : !strcmp(g_script[0], "early") ? run_crash_early() : run_crash_handled(!strcmp(g_script[0], "reported"));
        else if (!strcmp(which, "data")) run_data();
        else if (!strcmp(which, "gc")) run_gc();
        else if (!strcmp(which, "jit")) run_jit();
        else if (!strcmp(which, "gl")) run_gl();
        else if (!strcmp(which, "webview")) run_webview();
        else if (!strcmp(which, "camera")) run_camera();
        else if (!strcmp(which, "splits")) run_splits();
        else if (!strcmp(which, "isolated")) run_isolated();
        else if (g_play_confirm) run_playconfirm();
        else if (g_play_store_confirm || g_play_confirmed) run_playstore_confirm();
        else if (g_play_client) run_playclient();
        else if (g_lvl_store) run_lvlstore();
        else if (g_play_store) run_playstore();
        else if (g_lvl_client) run_lvlclient();
        else if (!strcmp(which, "screen")) run_screen();
        else if (!strcmp(which, "scroll")) run_scroll();
        else if (!strcmp(which, "actions")) run_actions();
        else if (!strcmp(which, "gsettings")) run_gsettings();
        else if (!strcmp(which, "bluetooth")) run_bluetooth();
        else if (!strcmp(which, "nfc")) run_nfc();
        else if (!strcmp(which, "wifi")) run_wifi();
        else if (!strcmp(which, "pickers")) run_pickers();
        else if (!strcmp(which, "crossapp")) run_crossapp();
        else if (!strcmp(which, "plugin")) run_plugin();
        else if (!strcmp(which, "procs")) run_procs();
        else if (!strcmp(which, "phoenix")) run_phoenix();
        else if (!strcmp(which, "push")) run_push();
        else if (!strcmp(which, "kept")) run_kept();
        else if (!strcmp(which, "stack")) run_stack();
        else if (!strcmp(which, "isoproc")) run_isoproc();
        else if (!strcmp(which, "forks")) run_forks();
        else if (g_any_app) run_app();
        else run_hello();
        if (running() && !g_left_running) {
            if (g_direct) mg_driver_java.stop();
            else megler_stop();
            mg_sleep_ns(500000000ull);
        }
    }
    /*
     * Pictures drawn in part: none may differ from the screen drawn whole (the window's dirty region missed nothing), and none
     * may have changed outside the part it said (the clip held).
     */
    say("  %d pictures, %d of them presented as a part, %d shown from the window's canvas without a flush; %ld pixels changed outside the part said",
        (int)W.pictures, (int)W.parts, (int)W.from_canvas, W.stale);
    CHECK(W.stale == 0);
    {
        /*
         * OpenGL ES's surfaces have keyed mutexes, as ANGLE's do on the phone: nothing the app drew or the core read on one may
         * have been dropped for want of it, and the shell refused no frame because the core still held it.
         */
        mg_gl_standin_stats st;
        mg_gl_standin_stats_get(&st);
        if (st.dropped || GL.unlocked) say("  %d clears, draws or reads of a surface whose keyed mutex was not held, dropped; %d frames the shell could not take", (int)st.dropped, (int)GL.unlocked);
        if (!g_any_app) CHECK(st.dropped == 0 && GL.unlocked == 0);
    }
    /* An app that shows pictures and composes no OpenGL frames has them shown from its canvas (megler_gfx_host.present). */
    if (W.pictures > 0 && count_lines("java: the app draws with EGL on a view") == 0) CHECK(W.from_canvas > 0);
    /* (In the webview app's run "tab" the bar over the page, or a part of it, is drawn alone while Chromium has a newer page than the window shows; the check draws that one, and its own frame comes next.) */
    if (!g_any_app)
        CHECK(count_lines("a frame drawn in part missed") ==
              (g_webview_app && g_script_count && !strcmp(g_script[0], "tab") ? count_lines("][480,55])") : 0));
    /* Every object the core keeps in C is known to the collector (mg_dvm_add_root's table has room for all). */
    CHECK(count_lines(" roots registered in C") == 0);
    /* And nothing was written past the end of a block of the heap (Windows is asked; a glibc sees it itself as the block is freed, and ends the program). */
    CHECK(mg_test_heap_whole());
    {
        /* The host (C) stacks the runtime's threads reserve, and the deepest any was seen to use: where the census would. */
        u32 threads = 0, attached = 0;
        u64 frames = 0, c_reserved = 0, c_peak = 0;
        mg_dvm_stats st;
        mg_dvm_thread_census(&threads, &attached, &frames, &c_reserved, &c_peak);
        mg_dvm_get_stats(&st);
        say("  threads %u (%u attached), frame stacks %u MB, host stacks %u MB (the deepest used %u KB)",
            (unsigned)threads, (unsigned)attached, (unsigned)(frames >> 20), (unsigned)(c_reserved >> 20), (unsigned)(c_peak >> 10));
        say("  the runtime's tables and classes %u KB: classes %u, methods %u, fields %u, vtables %u, the DEX files' tables %u (their caches %u), "
            "names %u, those of files not viewed yet %u (%u classes linked)",
            (unsigned)(st.meta_bytes >> 10), (unsigned)(st.meta_classes >> 10), (unsigned)(st.meta_methods >> 10), (unsigned)(st.meta_fields >> 10),
            (unsigned)(st.meta_vtables >> 10), (unsigned)(st.meta_dex >> 10), (unsigned)(st.meta_dex_caches >> 10), (unsigned)(st.meta_names >> 10), (unsigned)(st.meta_pools >> 10),
            (unsigned)st.classes_linked);
    }
    say("%d checks, %d failed", g_checks, g_failed);
    return g_failed;
}
