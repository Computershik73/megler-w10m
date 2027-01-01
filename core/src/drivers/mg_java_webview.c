/*
 * What Android's platform gives the WebView besides the framework's Java: the natives of android.webkit.WebViewLibraryLoader,
 * which are libwebviewchromium_loader.so's on Android, and those of libwebviewchromium_plat_support.so, which the WebView's
 * glue loads by name and whose natives its classes declare (docs/JAVA.md, "The WebView").
 *
 * The loader. On Android the zygote reserves address space for the WebView's library, an isolated process loads it once to
 * write its relocated RELRO, and each app loads it into its reservation with that RELRO, by android_dlopen_ext with
 * ANDROID_DLEXT_RESERVED_ADDRESS and USE_RELRO, in the linker namespace of the WebView's class loader. Here there is one
 * process, with no RELRO to share, and so no range to share it in: nativeReserveAddressSpace takes nothing and says it
 * did, and nativeLoadWithRelroFile loads the library wherever its own size fits, as dlopen would, and runs its
 * constructors. (It was loaded into the 130 MB the WebView asks for, as android_dlopen_ext does with
 * RESERVED_ADDRESS_HINT; the library and the patcher's code take 72 MB, and the other 58 stayed reserved for nothing,
 * out of a 2 GB address space where Spotify's WebView ended out of memory wanting 126 MB in one piece.) The
 * library is found as the class loader's namespace finds it: the loader's findLibrary names "<apk>!/lib/<abi>/<name>", an
 * APK whose libraries are used from it as they are (the WebView's are stored, not extracted), and that APK is given to the
 * linker to read libraries from. JNI_OnLoad is not run here: as on Android it runs when the WebView's own LibraryLoader calls
 * System.loadLibrary("webviewchromium"), which finds the library loaded (dvm/mg_dvm_jvm.c, load_native).
 *
 * The platform support. libwebviewchromium_plat_support.so gives the WebView the tables of functions it draws through on a
 * canvas: GraphicsUtils.nativeGetDrawSWFunctionTable (Skia's canvas under an android.graphics.Canvas, which the WebView
 * draws into directly when it can), DrawFunctor.nativeGetFunctionTable (the draw functor of a hardware-accelerated canvas) and
 * DrawGLFunctor's functor (the same before Android 10). The draw functor's table is there where the
 * shell keeps pictures on the graphics processor (the draw functor, below): a WebView's canvas in a view list then says it is
 * hardware-accelerated, and Chromium draws its page with OpenGL ES on the WebView's render thread here. It does by Android 9's
 * functor where the app is told of an Android before 10 (GL_create, below). nativeGetDrawGLFunctionTable's table, of
 * GraphicBuffers for Android 5's, is null: Chromium takes no notice of it any more. The software
 * table is there too (sw_access_pixels, below), for a canvas that is not hardware-accelerated: a canvas of a Bitmap of the
 * core's hands Chromium its pixels, which it draws into directly; any other canvas has none, and Chromium draws a page into a
 * Bitmap of its own and draws that bitmap into the view's canvas (JavaBrowserViewRendererHelper, its "auxiliary bitmap").
 * The library itself is a name the linker knows as a system library (bionic/mg_bionic.c), so that System.loadLibrary finds
 * and "loads" it.
 */
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../artvm/mg_artvm.h"
#include "../bionic/mg_bionic.h"
#include "../dvm/mg_dvm_internal.h"
#include "../ld/mg_ld.h"
#include "../mg_core.h"
#include "../ndk/mg_egl.h"
#include "mg_java.h"
#include "mg_java_gfx.h"
#include "mg_java_gl.h"

#define N(name) static void name(mg_jcall *c)

/* What nativeReserveAddressSpace was asked for, which is not taken (see the top). */
static i64 g_asked;

/* nativeReserveAddressSpace(long size): true, nothing reserved. */
N(Loader_reserve)
{
    g_asked = c->args[0].j;
    c->ret.z = g_asked > 0;
}

/*
 * "<apk>!/lib/<abi>/<name>": the APK's guest path into apk, and true. A plain path (a library that is a file of its own) or
 * anything else: false.
 */
static bool apk_of(const char *found, char *apk, size_t n)
{
    const char *bang = strstr(found, "!/");
    size_t k;
    if (!bang) return false;
    k = (size_t)(bang - found);
    if (k + 1 > n) return false;
    memcpy(apk, found, k);
    apk[k] = 0;
    return true;
}

/*
 * nativeLoadWithRelroFile(String lib, String relro, ClassLoader loader): WebViewFactory's LIBLOAD_* codes. 0 loaded; 6 the
 * library could not be found or loaded (LIBLOAD_FAILED_TO_LOAD_LIBRARY); 10 the class loader names no library of that name
 * (LIBLOAD_FAILED_TO_FIND_NAMESPACE).
 */
N(Loader_load)
{
    const char *lib = mg_dvm_string_utf8(c->args[0].l);
    mg_jobj *loader = c->args[2].l;
    char name[200], apk[400];
    mg_jvalue arg, found;
    const char *path;
    char *host;
    mg_lib *l;
    size_t n;
    int scope, previous;
    bool ok;
    c->ret.i = 6;
    if (!lib || !loader) return;
    /* findLibrary takes the name System.loadLibrary would: "webviewchromium" for libwebviewchromium.so. */
    n = strlen(lib);
    if (!strncmp(lib, "lib", 3) && n > 6 && !strcmp(lib + n - 3, ".so")) snprintf(name, sizeof(name), "%.*s", (int)(n - 6), lib + 3);
    else mg_strlcpy(name, lib, sizeof(name));
    arg.j = 0;
    arg.l = mg_dvm_new_string(name);
    found.j = 0;
    if (!mg_dvm_call_virtual(loader, "findLibrary", "(Ljava/lang/String;)Ljava/lang/String;", &arg, &found) || !found.l) {
        mg_dvm_clear_pending();
        mg_warn("webview: the WebView's class loader finds no library %s", lib);
        c->ret.i = 10;
        return;
    }
    path = mg_dvm_string_utf8(found.l);
    if (!path || !apk_of(path, apk, sizeof(apk))) {
        mg_warn("webview: the WebView's library is %s, which is not in an APK; only an APK's are loaded so", path ? path : "nothing");
        return;
    }
    /*
     * In the ELF scope of the WebView's class loader (a name space of its own, android/webkit/WebViewFactory.java), whose APK
     * that scope reads its libraries from: Chromium's System.loadLibrary("webviewchromium") from the WebView's classes then
     * finds this library there, and its JNI_OnLoad finds the WebView's classes, not an app's of the same names.
     */
    scope = mg_dvm_loader_scope(loader);
    previous = mg_ld_set_scope(scope);
    l = mg_ld_find_lib(lib);
    if (!l) {
        host = scope ? NULL : mg_fs_host_path(apk);
        if (!scope && (!host || !mg_ld_add_apk(host))) {
            mg_warn("webview: %s cannot be read for its libraries", apk);
            free(host);
            mg_ld_set_scope(previous);
            return;
        }
        free(host);
        mg_info("webview: loading %s from %s%s", lib, apk, scope ? ", in the WebView's own scope" : "");
        l = mg_ld_load(lib);
        if (!l) {
            mg_warn("webview: %s did not load", lib);
            mg_ld_set_scope(previous);
            return;
        }
    }
    ok = mg_ld_init(l);
    mg_ld_set_scope(previous);
    if (!ok) {
        mg_warn("webview: the constructors of %s did not run", lib);
        return;
    }
    mg_info("webview: %s loaded at %p, %u MB of address space with the patcher's code (of the %u MB the WebView asked to reserve, none is)",
            lib, mg_ld_lib_base(l), (unsigned)(mg_ld_lib_extent(l) >> 20), (unsigned)(g_asked >> 20));
    c->ret.i = 0;
}

/*
 * The software one: AwDrawSWFunctionTable (Chromium's android_webview/public/browser/draw_sw.h), whose access_pixels hands
 * the WebView the pixels under a Java Canvas as Skia's SkCanvasState (version 1, a stable ABI of Skia's own:
 * SkCanvasStateUtils, which Chromium makes an SkCanvas of), inside an AwPixelInfo of version 3. Here a canvas of a Bitmap of
 * the core's has its pixels (mg_java_gfx_canvas_raster): one raster layer, R, G, B, A premultiplied (Skia's N32 on Android),
 * with the canvas's matrix and its clip's box. Any other canvas (one that only records) gets null, and Chromium goes on as
 * before, drawing into a Bitmap of its own.
 *
 * Why. With no table Chromium drew each frame into a new Bitmap of the WebView's whole size (its "auxiliary bitmap": 12 to 15
 * MB at 1440 pixels wide, ten a second), which only the collector took back. Google's sign-in page in Play Store filled the
 * process's two gigabytes with them: Bitmaps could no longer be made ("Error allocating bitmap"), frames went undrawn, and the
 * app ended. android/webkit/WebView.java draws every frame through one Bitmap of what the window shows of the view, which
 * Chromium now draws into.
 */
typedef struct sk_clip_rect { i32 left, top, right, bottom; } sk_clip_rect;
typedef struct sk_mc_state {
    float matrix[9];
    i32 clip_rect_count;
    sk_clip_rect *clip_rects;
} sk_mc_state;
typedef struct sk_layer_state {
    i32 type;                          /* 1: raster */
    i32 x, y, width, height;
    sk_mc_state mc;
    union {
        struct {
            i32 config;                /* 2: ARGB_8888, Skia's N32 */
            u64 row_bytes;
            void *pixels;
        } raster;
        struct { i32 texture_id; } gpu;
    } u;
} sk_layer_state;
typedef struct sk_canvas_state_v1 {
    i32 version;                       /* 1 */
    i32 width, height, alignment_padding;
    sk_mc_state mc;
    i32 layer_count;
    sk_layer_state *layers;
    void *original_canvas;             /* Skia's own pointer: none here */
} sk_canvas_state_v1;
typedef struct aw_pixel_info {
    int version;                       /* 3 */
    sk_canvas_state_v1 *state;
} aw_pixel_info;
#if MG_HOST_ARM32
/* The layout Chromium's Skia reads, on 32-bit ARM. */
_Static_assert(sizeof(sk_layer_state) == 88 && offsetof(sk_layer_state, u) == 64, "SkCanvasLayerState's layout");
_Static_assert(sizeof(sk_canvas_state_v1) == 72 && offsetof(sk_canvas_state_v1, layers) == 64, "SkCanvasState_v1's layout");
#endif

/* One access_pixels's: what it handed over, kept together, and the canvas whose bitmap stays locked until release_pixels. */
typedef struct sw_pixels {
    aw_pixel_info info;                /* first: what Chromium gives back is a pointer to it */
    sk_canvas_state_v1 state;
    sk_layer_state layer;
    sk_clip_rect clip[2];
    i64 canvas;
} sw_pixels;

static aw_pixel_info *sw_access_pixels(void *env, mg_jobj *java_canvas)
{
    static volatile i32 said, said_none, said_why;
    mg_java_gfx_raster r;
    sw_pixels *p;
    mg_jvalue v;
    (void)env;
    /* Chromium hands over its own JNI reference: under ART one of ART's, made a handle here (Megler's runtime's are its
       objects already). */
    if (mg_artvm_routed()) java_canvas = mg_artvm_handle((void *)java_canvas);
    /* (Why none is handed over, said once: where none ever is, Chromium draws every frame into a new Bitmap of its own.) */
    if (!MG_RUNTIME_OBJ(java_canvas) || !mg_dvm_instance_of(java_canvas, "android/graphics/Canvas")) {
        if (mg_atomic_add(&said_why, 1) == 1) mg_info("webview: access_pixels was given %p, no Canvas of the runtime's: Chromium draws into a bitmap of its own", (void *)java_canvas);
        return NULL;
    }
    v.j = 0;
    if (!mg_dvm_get_field(java_canvas, "mNative", &v)) {
        mg_dvm_clear_pending();
        if (mg_atomic_add(&said_why, 1) == 1) mg_info("webview: access_pixels: the Canvas has no mNative: Chromium draws into a bitmap of its own");
        return NULL;
    }
    if (!v.j || !mg_java_gfx_canvas_raster(v.j, &r)) {
        if (mg_atomic_add(&said_none, 1) == 1) mg_info("webview: a canvas with no pixels of the core's: Chromium draws into a bitmap of its own");
        return NULL;
    }
    p = (sw_pixels *)calloc(1, sizeof(*p));
    if (!p) {
        mg_java_gfx_canvas_raster_end(v.j);
        return NULL;
    }
    p->canvas = v.j;
    p->clip[0].left = r.clip[0];
    p->clip[0].top = r.clip[1];
    p->clip[0].right = r.clip[2];
    p->clip[0].bottom = r.clip[3];
    p->clip[1] = p->clip[0];
    p->layer.type = 1;
    p->layer.width = r.width;
    p->layer.height = r.height;
    memcpy(p->layer.mc.matrix, r.matrix, sizeof(r.matrix));
    p->layer.mc.clip_rect_count = 1;
    p->layer.mc.clip_rects = &p->clip[1];
    p->layer.u.raster.config = 2;
    p->layer.u.raster.row_bytes = (u64)r.stride;
    p->layer.u.raster.pixels = r.pixels;
    p->state.version = 1;
    p->state.width = r.width;
    p->state.height = r.height;
    memcpy(p->state.mc.matrix, r.matrix, sizeof(r.matrix));
    p->state.mc.clip_rect_count = 1;
    p->state.mc.clip_rects = &p->clip[0];
    p->state.layer_count = 1;
    p->state.layers = &p->layer;
    p->info.version = 3;
    p->info.state = &p->state;
    if (mg_atomic_add(&said, 1) == 1)
        mg_info("webview: Chromium draws straight into a canvas's pixels (%dx%d, clip %d,%d to %d,%d)", (int)r.width, (int)r.height,
                (int)r.clip[0], (int)r.clip[1], (int)r.clip[2], (int)r.clip[3]);
    return &p->info;
}

static void sw_release_pixels(aw_pixel_info *info)
{
    sw_pixels *p = (sw_pixels *)info;
    if (!p) return;
    mg_java_gfx_canvas_raster_end(p->canvas);
    free(p);
}

/*
 * AwDrawSWFunctionTable (android_webview/public/browser/draw_sw.h): its version (kAwDrawSWFunctionTableVersion, 1) first,
 * then the two functions. Without the version Chromium took release_pixels for access_pixels and handed it the JNIEnv to
 * free: the heap of Play Store's process was corrupted at the first frame of Google's sign-in page.
 */
typedef struct aw_draw_sw_table {
    i32 version;
    void *access_pixels, *release_pixels;
} aw_draw_sw_table;
_Static_assert(offsetof(aw_draw_sw_table, access_pixels) == sizeof(void *) && offsetof(aw_draw_sw_table, release_pixels) == 2 * sizeof(void *),
               "AwDrawSWFunctionTable's layout");
static const aw_draw_sw_table k_sw_table = { 1, (void *)sw_access_pixels, (void *)sw_release_pixels };

N(SW_table)
{
    mg_info("webview: the platform's software table is handed over");
    c->ret.j = (i64)(mg_addr)&k_sw_table;
}

/*
 * The draw functor: AwDrawFn (Chromium's android_webview/public/browser/draw_fn.h, version 4), which Chromium draws a page
 * through on a canvas that is hardware-accelerated, as HWUI's WebViewFunctor has it drawn on Android. The table below is
 * Chromium's (DrawFunctor.nativeGetFunctionTable) where pictures can be kept on the graphics processor (the shell's
 * megler_gfx_host.texture_frame and draw_texture, EGL's shared pbuffer textures) and the flag no-webview-gpu is not set;
 * Chromium makes a functor of it for each WebView (create_functor_v3: its callbacks), and on a hardware-accelerated canvas
 * has the platform draw it (WebViewDelegate.drawWebViewFunctor). A WebView's canvas says it is hardware-accelerated where the
 * table was given (megler.WebFunctors.on; android/webkit/WebView.java): a view list's, the shell's on the graphics processor.
 *
 * The functor is drawn at once, on a thread of its own here (the WebView's "render thread"), as HWUI's render thread draws it,
 * the UI thread waiting as HWUI's does for a frame it cannot let go of before it is drawn: on_sync, then draw_gl, with a context
 * of OpenGL ES 3 current on a pbuffer of the part of the view the window shows, rounded up, of the WebView's own display
 * (ndk/mg_egl.c, webview_display: the one Chromium's own EGL calls are given), cleared, its viewport the pbuffer, its scissor
 * the part. The parameters are HWUI's for a functor drawn on a surface of that size: the clip the part, in the surface's pixels
 * from its top left; the transform the view's coordinates to those pixels (a translation by the part's corner); sRGB.
 * Chromium draws its frame into the pbuffer as into HWUI's surface, the right way up for OpenGL; its texture is then the
 * shell's picture of the functor (mg_java_gl_share_frame, the keyed mutex let go for the copy), which the view's list draws
 * where the part is (DL_TEXTURE, turned as a TextureView's frame is), nothing read back. Before, every frame of a page was
 * drawn by Chromium's software compositor into a bitmap and uploaded again to be drawn (sw_access_pixels above).
 *
 * A functor released (release_functor, Chromium's AwDrawFnImpl going) has its last callbacks on the render thread:
 * on_context_destroyed with the context current, if it was ever drawn, then on_destroyed; its pbuffer and picture go with it.
 * One context serves every functor, as HWUI's one context does. Every callback takes and returns only integers and pointers,
 * so Chromium's code (softfp) and this (the host's convention) call each other as they are.
 */
typedef void *EGLDisplay, *EGLConfig, *EGLSurface, *EGLContext;
typedef i32 EGLint;

enum {
    AW_DRAW_FN_VERSION = 4,
    WV_FUNCTORS = 32,
    WV_ROUND = 64,                     /* a pbuffer's size, rounded up to this: a part that changes a little keeps its pbuffer */
    WV_PICTURES = MG_PAGE_PICTURES,    /* the shell's ids of functors' pictures: above any a TextureView's texture is given */
    WV_WAIT_MS = 500,                  /* how long the UI thread waits for a functor's draw before it withdraws it: see wv_ask */
#if defined(__QNXNTO__)
    WV_WAIT_ES2_MS = WV_WAIT_MS,       /* (BlackBerry 10's OpenGL ES 2 is the driver's own, and makes a program in milliseconds) */
#else
    WV_WAIT_ES2_MS = 15000,            /* the same on a display of OpenGL ES 2 at most (Direct3D 9_3) */
#endif
};

/* wv_ask's answer where the render thread was not asked, or the request was withdrawn: megler.WebFunctors.BUSY. */
#define WV_BUSY ((i64)-1)

typedef struct aw_sync_params {
    i32 version;
    bool apply_force_dark;
} aw_sync_params;

typedef struct aw_draw_gl_params {
    i32 version;
    i32 clip_left, clip_top, clip_right, clip_bottom;
    i32 width, height;
    bool deprecated_0;                 /* was is_layer */
    float transform[16];               /* column by column, as OpenGL's */
    float transfer_g, transfer_a, transfer_b, transfer_c, transfer_d, transfer_e, transfer_f;
    float to_xyz_d50[9];               /* row by row */
    i32 overlays_mode;                 /* 0: none */
    void *get_surface_control;
    void *merge_transaction;
} aw_draw_gl_params;

typedef struct aw_callbacks {
    void *on_sync, *on_context_destroyed, *on_destroyed, *draw_gl;
    void *init_vk, *draw_vk, *post_draw_vk;
    void *remove_overlays;             /* version 3 on */
} aw_callbacks;

typedef struct aw_draw_fn_table {
    i32 version;
    void *query_render_mode, *create_functor, *release_functor, *create_functor_v3, *report_rendering_threads;
} aw_draw_fn_table;

#if MG_HOST_ARM32
/* The layouts Chromium's code reads, on 32-bit ARM. */
_Static_assert(offsetof(aw_draw_gl_params, transform) == 32 && offsetof(aw_draw_gl_params, to_xyz_d50) == 124 &&
               offsetof(aw_draw_gl_params, overlays_mode) == 160 && sizeof(aw_draw_gl_params) == 172, "AwDrawFn_DrawGLParams's layout");
_Static_assert(sizeof(aw_callbacks) == 32 && sizeof(aw_draw_fn_table) == 24, "AwDrawFnFunctorCallbacks', AwDrawFnFunctionTable's layouts");
#endif

typedef struct wv_functor {
    i32 id;                            /* 0: a free slot */
    void *data;
    aw_callbacks cb;
    bool released;                     /* release_functor: its last callbacks are the render thread's to make */
    bool drawn;                        /* draw_gl has run: on_context_destroyed is owed at the end */
    EGLSurface surface;                /* its pbuffer, pw x ph */
    int pw, ph;
    EGLSurface win;                    /* the surface of its page's own window (the shell's webview_window), win_w x win_h; NULL: none, or it draws into a texture */
    int win_w, win_h;
    mg_java_gl_share share;
    u32 tex[2], fbo[2];                /* by name: the textures the page is drawn into (taking turns), and their framebuffers */
    int cur;                           /* the one drawn into next */
    u32 old_tex[2], old_fbo[2];        /* those of the size before, which the shell may be drawing a frame with yet; and the draws since */
    int old_age;
    void *fence;                       /* the EGL fence sync of the last draw into tex[cur ^ 1], until the shell takes it (mg_java_webview_fence) */
    u32 draws;
    u64 draw_ns;
    u64 setup_ns, chromium_ns, swap_ns;
} wv_functor;

/* The functors, the render thread and what is asked of it, under g_wv_lock; one draw is asked for at a time (g_wv_serial). */
static mg_lock g_wv_lock = MG_LOCK_INIT, g_wv_serial = MG_LOCK_INIT;
static mg_cond g_wv_wake = MG_COND_INIT, g_wv_answered = MG_COND_INIT;
static struct {
    i32 started;                       /* 0 not yet, 1 the render thread runs, 2 it could not be started */
    i32 next_id;
    i32 releases;                      /* functors released whose last callbacks are owed */
    wv_functor f[WV_FUNCTORS];
    /* the draw asked for (asked: until the render thread takes it, or the asker withdraws it), and its answer */
    bool asked, done;
    i32 ask_id, ask_l, ask_t, ask_w, ask_h;
    bool ask_solid;
    bool ask_process;                  /* no draw: what the functor made with the context to be let go of (wv_process) */
    i64 answer;
    bool behind;                       /* a request was withdrawn: none is made until the render thread is back at its wait */
    u64 behind_since;
    i32 wait_ms;                       /* a test's, in place of WV_WAIT_MS (mg_java_webview_wait_ms) */
    u64 ask_ns;                        /* the UI thread's wait for a draw, summed over asks */
    u32 asks;
    /* the render thread's own */
    i32 egl;                           /* 0 not tried, 1 ready, 2 none */
    EGLDisplay display;
    EGLConfig config;
    EGLContext context;
    int version;
    EGLContext (*create_context)(EGLDisplay, EGLConfig, EGLContext, const EGLint *);
    EGLSurface (*create_pbuffer)(EGLDisplay, EGLConfig, const EGLint *);
    EGLSurface (*create_window_surface)(EGLDisplay, EGLConfig, void *, const EGLint *);
    u32 (*swap)(EGLDisplay, EGLSurface);
    u32 (*swap_interval)(EGLDisplay, EGLint);
    i32 windows;                       /* whether pages may have windows of their own (the flag no-webview-direct: not): 0 not asked yet, 1, -1 */
    u32 (*destroy_surface)(EGLDisplay, EGLSurface);
    u32 (*make_current)(EGLDisplay, EGLSurface, EGLSurface, EGLContext);
    EGLint (*get_error)(void);
    EGLContext (*current_context)(void);
    void (*viewport)(i32, i32, i32, i32), (*scissor)(i32, i32, i32, i32);
    void (*enable)(u32), (*disable)(u32), (*clear)(u32), (*bind_framebuffer)(u32, u32), (*color_mask)(u8, u8, u8, u8);
    void (*clear_color)(float, float, float, float);
    /* by name (mg_java_gl_shares_textures): the textures a functor is drawn into, and their framebuffers */
    void (*gen_textures)(i32, u32 *), (*delete_textures)(i32, const u32 *);
    void (*bind_texture)(u32, u32);
    void (*tex_image_2d)(u32, i32, i32, i32, i32, i32, u32, u32, const void *);
    void (*tex_parameter)(u32, u32, i32);
    void (*gen_framebuffers)(i32, u32 *), (*delete_framebuffers)(i32, const u32 *);
    void (*framebuffer_texture_2d)(u32, u32, u32, u32, i32);
    u32 (*check_framebuffer_status)(u32);
    void (*finish)(void), (*flush)(void);
    /* EGL_KHR_fence_sync: the texture's fence, waited for by the shell (eglClientWaitSyncKHR) instead of glFinish here */
    void *(*create_sync)(void *display, u32 type, const i32 *attribs);
    u32 (*destroy_sync)(void *display, void *sync);
    bool textures;                     /* the functions above are there */
    bool synced;                       /* the functor's on_sync is over in the draw under way */
} W;

/*
 * The configuration of the render thread's pbuffers: one whose texture the display shares (EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE,
 * what the shell takes a functor's picture by), the first such of those EGL gives for OpenGL ES 3, else 2, eight bits a
 * channel. From Direct3D feature level 10_0 on every one is shared; at 9_3 Direct3D shares B8G8R8A8 textures alone, and
 * Megler's ANGLE makes a pbuffer of any other format unshared there (angle/0005-share-handles-feature-level-9.patch): each
 * is tried with a pbuffer of 64x64 until one has a handle. EGL's own order puts B8G8R8A8 first, but a functor whose picture
 * had no handle would go undrawn, so it is made sure of here. False where none has one: pages are drawn in software.
 */
static struct {
    mg_lock lock;
    i32 state;                         /* 0 not tried, 1 found, 2 none */
    EGLConfig config;
    int version;
} WP = { MG_LOCK_INIT, 0, NULL, 0 };

static bool wv_pick(void)
{
    enum {
        EGL_NONE = 0x3038, EGL_SURFACE_TYPE = 0x3033, EGL_PBUFFER_BIT = 1, EGL_RENDERABLE_TYPE = 0x3040, EGL_OPENGL_ES2_BIT = 4,
        EGL_OPENGL_ES3_BIT = 0x40, EGL_RED_SIZE = 0x3024, EGL_GREEN_SIZE = 0x3023, EGL_BLUE_SIZE = 0x3022, EGL_ALPHA_SIZE = 0x3021,
        EGL_WIDTH = 0x3057, EGL_HEIGHT = 0x3056, EGL_CONFIG_ID = 0x3028, EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE = 0x3200
    };
    /* No depth, no stencil: Chromium's frame needs neither (its render target has no stencil). */
    EGLint want[] = { EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8,
                      EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE };
    static const EGLint probe[] = { EGL_WIDTH, 64, EGL_HEIGHT, 64, EGL_NONE };
    u32 (*choose)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *);
    EGLSurface (*create_pbuffer)(EGLDisplay, EGLConfig, const EGLint *);
    u32 (*destroy_surface)(EGLDisplay, EGLSurface);
    u32 (*query_pointer)(EGLDisplay, EGLSurface, EGLint, void **);
    u32 (*config_attrib)(EGLDisplay, EGLConfig, EGLint, EGLint *);
    EGLDisplay display;
    EGLConfig configs[32];
    EGLint n, id = 0;
    int version, i, tried = 0;
    bool by_name = mg_java_gl_shares_textures();
    if (WP.state) return WP.state == 1;
    mg_lock_acquire(&WP.lock);
    if (!WP.state) {
        choose = (u32(*)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *))mg_egl_host("eglChooseConfig");
        create_pbuffer = (EGLSurface(*)(EGLDisplay, EGLConfig, const EGLint *))mg_egl_host("eglCreatePbufferSurface");
        destroy_surface = (u32(*)(EGLDisplay, EGLSurface))mg_egl_host("eglDestroySurface");
        query_pointer = (u32(*)(EGLDisplay, EGLSurface, EGLint, void **))mg_egl_host("eglQuerySurfacePointerANGLE");
        config_attrib = (u32(*)(EGLDisplay, EGLConfig, EGLint, EGLint *))mg_egl_host("eglGetConfigAttrib");
        /* Chromium's display: what its own eglGetDisplay is given (ndk/mg_egl.c). */
        display = mg_egl_display_for_library("libwebviewchromium.so");
        for (version = 3; version >= 2 && !WP.config && choose && create_pbuffer && destroy_surface && display && (by_name || query_pointer); version--) {
            want[3] = version == 3 ? EGL_OPENGL_ES3_BIT : EGL_OPENGL_ES2_BIT;
            n = 0;
            if (!choose(display, want, configs, (EGLint)MG_COUNT(configs), &n)) n = 0;
            for (i = 0; i < n && !WP.config; i++) {
                EGLSurface pb;
                void *handle = NULL;
                if (by_name) {
                    /* (The shell draws the page's texture by its name: no pbuffer's texture to share.) */
                    WP.config = configs[i];
                    WP.version = version;
                    break;
                }
                pb = create_pbuffer(display, configs[i], probe);
                tried++;
                if (!pb) continue;
                if (!query_pointer(display, pb, EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE, &handle)) handle = NULL;
                destroy_surface(display, pb);
                if (!handle) continue;
                WP.config = configs[i];
                WP.version = version;
            }
        }
        if (WP.config && config_attrib) config_attrib(display, WP.config, EGL_CONFIG_ID, &id);
        if (WP.config && by_name)
            mg_info("webview: the render thread's pages are drawn into textures of EGL configuration %d (OpenGL ES %d), which the shell draws by name",
                    (int)id, WP.version);
        else if (WP.config)
            mg_info("webview: the render thread's pbuffers are of EGL configuration %d (OpenGL ES %d), whose texture the display shares (%d tried)",
                    (int)id, WP.version, tried);
        else
            mg_warn("webview: no EGL configuration's pbuffer has a texture the display shares (%d tried): pages are drawn in software", tried);
        mg_atomic_xchg(&WP.state, WP.config ? 1 : 2);
    }
    mg_lock_release(&WP.lock);
    return WP.state == 1;
}

/*
 * Whether Chromium is given the table: pictures can be kept on the graphics processor, the render thread's pbuffers have a
 * texture the display shares, and no flag says otherwise.
 */
static void wv_egl_ahead(void);

static bool wv_wanted(void)
{
    static i32 wanted = -1;
    if (wanted < 0) {
        bool on = !mg_flag("no-webview-gpu") && mg_java_gfx_textures() && (mg_java_gl_shares_frames() || mg_java_gl_shares_textures()) && wv_pick();
        wanted = on ? 1 : 0;
        /*
         * On the app's own OpenGL ES, whichever its setting Graphics chose (megler_run_config.gles): Chromium's GPU code is
         * the app's process's, and its EGL and OpenGL ES calls go to the one library the process has -- Mesa's DLLs and ANGLE's
         * cannot both serve it, an app's code being bound to one of them. What the WebView needs of it is asked at run time
         * either way (a pbuffer whose texture is shared, wv_pick; fences and images of textures, mg_egl.c), and where Mesa's has
         * none of it, pages are drawn in software, as said here.
         */
        mg_info("webview: %s%s", on ? "pages are drawn on the graphics processor, through the platform's draw functor"
                                    : "pages are drawn in software: no draw functor (the flag no-webview-gpu, no pictures kept on the graphics "
                                      "processor, or no pbuffer whose texture is shared)",
                mg_egl_is_mesa() ? "; Chromium draws on Mesa's freedreno, the app's OpenGL ES (a process has one)" : "");
        if (on) {
            /*
             * With the flag webview-budgets this process's threads have the whole of a 100 ms period instead of the default 10 and 30 ms: Chromium's renderer main thread (nice 0: at normal) and its
             * compositor threads (nice -4 and less: above normal) use more than that while a page scrolls, and past their budget they fall to the process's priority, behind every thread that still
             * has one. On a Classic a touch waited 7 to 15 ms with it and 30 to 100 without (wvbench; Alex Nguyen). On a Leap it was the other way: 32 touches a run on the animated page, the handler
             * done after 45, 55 and 63 ms on average with it, and after 32, 37 and 44 without. So it is not for every phone until it is known what makes the difference.
             */
            if (mg_flag("webview-budgets") && !mg_flag("no-thread-budgets")) {
                mg_thread_budgets(99, 99, 99, 100);
                mg_thread_budgets_apply();
            }
            wv_egl_ahead();
        }
    }
    return wanted > 0;
}

static wv_functor *wv_find(i32 id)
{
    int i;
    for (i = 0; i < WV_FUNCTORS; i++)
        if (W.f[i].id == id && id) return &W.f[i];
    return NULL;
}

static bool wv_start(void);
static bool wv_egl(void);

static i32 wv_query_render_mode(void) { return 0; }   /* AW_DRAW_FN_RENDER_MODE_OPENGL_ES */

static i32 wv_create_functor_v3(void *data, i32 version, const aw_callbacks *cb)
{
    wv_functor *f = NULL;
    i32 id = 0;
    int i;
    if (!cb) return 0;
    mg_lock_acquire(&g_wv_lock);
    for (i = 0; i < WV_FUNCTORS && !f; i++)
        if (!W.f[i].id) f = &W.f[i];
    if (f) {
        memset(f, 0, sizeof(*f));
        id = ++W.next_id;
        if (id >= WV_PICTURES) id = W.next_id = 1;
        f->id = id;
        f->data = data;
        /* remove_overlays is only there from version 3 */
        memcpy(&f->cb, cb, version >= 3 ? sizeof(aw_callbacks) : offsetof(aw_callbacks, remove_overlays));
    }
    mg_lock_release(&g_wv_lock);
    if (!f) mg_warn("webview: more than %d draw functors at once: Chromium's next WebView gets none", WV_FUNCTORS);
    else mg_info("webview: draw functor %d made (callbacks of version %d)", (int)id, (int)version);
#if defined(__APPLE__)
    /*
     * The render thread's context made now, with the first functor, not at its first draw: a driver may take memory of its own
     * for a context then (iOS's SGX at a context's first draw, which MGEGL makes as it makes the context), and by the first
     * draw the page has taken the process's addresses -- the iPad 2's 1 GB ran out so in Google's sign-in. (Elsewhere at the
     * first draw, as before: many a WebView is made and never shown, an advertisement's or a sign-in's, and ANGLE's Direct3D
     * device for it is some 20 MB and a tenth of a second of the thread that makes the view.)
     */
    if (f) wv_egl();
#endif
    return id;
}

static i32 wv_create_functor(void *data, const aw_callbacks *cb) { return wv_create_functor_v3(data, 2, cb); }

static void wv_release_functor(i32 id)
{
    wv_functor *f;
    void *data = NULL, *on_destroyed = NULL;
    bool thread = wv_start();
    mg_lock_acquire(&g_wv_lock);
    f = wv_find(id);
    if (f && !f->released) {
        if (thread) {
            f->released = true;
            W.releases++;
            mg_cond_signal(&g_wv_wake);
        } else {
            /* No render thread to make its last callback: made here (it was never drawn). */
            data = f->data;
            on_destroyed = f->cb.on_destroyed;
            memset(f, 0, sizeof(*f));
        }
    }
    mg_lock_release(&g_wv_lock);
    if (on_destroyed) MG_GFN(void (*)(i32, void *), on_destroyed)(id, data);
}

/* report_rendering_threads: for the performance hints Android gives the threads; none here. */
static void wv_report_threads(i32 id, const i32 *threads, u32 count) { (void)id; (void)threads; (void)count; }

static const aw_draw_fn_table k_draw_fn_table = {
    AW_DRAW_FN_VERSION, (void *)wv_query_render_mode, (void *)wv_create_functor, (void *)wv_release_functor, (void *)wv_create_functor_v3,
    (void *)wv_report_threads,
};

/*
 * Android 9's functor (Chromium's android_webview/public/browser/draw_gl.h), which Chromium draws a page through where Build.VERSION.SDK_INT is below 29: in an app told of an older
 * Android than the others are -- every Flutter app where ANGLE draws at Direct3D 9_x (a Lumia 930, a 650: mg_java_compat.c), or one with the flag sdk-28. It never asks for the table
 * above there. What is drawn is the same: Chromium has one function for every WebView (DrawGLFunctor.nativeSetChromiumAwDrawGLFunction), called with the WebView's own word (its
 * AwGLFunctor) and what is wanted -- the frame taken over (sync), drawn (draw), what it made with the context let go of (process) -- so each is a functor of the table's kind here, and
 * its callbacks are these. Up to 0.1.0.1046 none was made: DrawGLFunctor threw "requestDrawGL on already destroyed DrawGLFunctor" at every frame, and the page stayed black, an
 * advertisement's in the middle of a book with it (report 411, a Lumia 930).
 *
 * The WebView's word is good until nativeDestroyGLFunctor returns: its AwGLFunctor is deleted then, and nothing calls it any more. What it made with the context goes before that,
 * as Chromium asks for it (WebViewDelegate.invokeDrawGlFunctor, wv_process) and waits.
 */
typedef struct aw_gl_info {
    i32 version, mode;
    i32 clip_left, clip_top, clip_right, clip_bottom, width, height;
    bool is_layer;
    float transform[16];
} aw_gl_info;
enum { AW_GL_VERSION = 3, AW_GL_DRAW = 0, AW_GL_PROCESS = 1, AW_GL_PROCESS_NO_CONTEXT = 2, AW_GL_SYNC = 3 };
_Static_assert(offsetof(aw_gl_info, is_layer) == 32 && offsetof(aw_gl_info, transform) == 36 && sizeof(aw_gl_info) == 100, "AwDrawGLInfo's layout");

static void *g_aw_draw_gl;             /* Chromium's function */

static void gl_call(void *view, i32 mode, const aw_draw_gl_params *p)
{
    aw_gl_info i;
    memset(&i, 0, sizeof(i));
    i.version = AW_GL_VERSION;
    i.mode = mode;
    if (p) {
        i.clip_left = p->clip_left;
        i.clip_top = p->clip_top;
        i.clip_right = p->clip_right;
        i.clip_bottom = p->clip_bottom;
        i.width = p->width;
        i.height = p->height;
        memcpy(i.transform, p->transform, sizeof(i.transform));
    }
    MG_GFN(void (*)(mg_addr, aw_gl_info *, void *), g_aw_draw_gl)((mg_addr)view, &i, NULL);
}

static void gl_sync(i32 id, void *view, aw_sync_params *p) { (void)id; (void)p; gl_call(view, AW_GL_SYNC, NULL); }
static void gl_draw(i32 id, void *view, aw_draw_gl_params *p) { (void)id; gl_call(view, AW_GL_DRAW, p); }
static void gl_process(i32 id, void *view) { (void)id; gl_call(view, AW_GL_PROCESS, NULL); }

static const aw_callbacks k_gl_callbacks = { .on_sync = (void *)gl_sync, .on_context_destroyed = (void *)gl_process, .draw_gl = (void *)gl_draw };

/* draw_gl's get_surface_control and merge_transaction, for overlays, which are never asked for (overlays_mode 0). */
static void *wv_no_surface_control(void) { return NULL; }
static void wv_no_transaction(void *transaction) { (void)transaction; }

/*
 * The render thread's EGL: a context of the WebView's display, OpenGL ES 3 where it has it, and the configuration of its
 * pbuffers, one whose texture the display shares (wv_pick).
 */
static mg_lock g_egl_lock = MG_LOCK_INIT;
static mg_cond g_egl_done = MG_COND_INIT;
static i32 g_egl_state;                /* 0 not begun, 1 under way, 2 ready, 3 none */

static bool wv_egl_make(void)
{
    enum { EGL_NONE = 0x3038, EGL_CONTEXT_CLIENT_VERSION = 0x3098 };
    EGLint context[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    W.egl = 2;
    W.create_context = (EGLContext(*)(EGLDisplay, EGLConfig, EGLContext, const EGLint *))mg_egl_host("eglCreateContext");
    W.create_pbuffer = (EGLSurface(*)(EGLDisplay, EGLConfig, const EGLint *))mg_egl_host("eglCreatePbufferSurface");
    W.create_window_surface = (EGLSurface(*)(EGLDisplay, EGLConfig, void *, const EGLint *))mg_egl_host_native("eglCreateWindowSurface");
    W.swap = (u32(*)(EGLDisplay, EGLSurface))mg_egl_host_native("eglSwapBuffers");
    W.swap_interval = (u32(*)(EGLDisplay, EGLint))mg_egl_host_native("eglSwapInterval");
    W.destroy_surface = (u32(*)(EGLDisplay, EGLSurface))mg_egl_host("eglDestroySurface");
    W.make_current = (u32(*)(EGLDisplay, EGLSurface, EGLSurface, EGLContext))mg_egl_host("eglMakeCurrent");
    W.get_error = (EGLint(*)(void))mg_egl_host("eglGetError");
    W.current_context = (EGLContext(*)(void))mg_egl_host("eglGetCurrentContext");
    W.viewport = (void (*)(i32, i32, i32, i32))mg_egl_host("glViewport");
    W.scissor = (void (*)(i32, i32, i32, i32))mg_egl_host("glScissor");
    W.enable = (void (*)(u32))mg_egl_host("glEnable");
    W.disable = (void (*)(u32))mg_egl_host("glDisable");
    W.clear = (void (*)(u32))mg_egl_host("glClear");
    W.bind_framebuffer = (void (*)(u32, u32))mg_egl_host("glBindFramebuffer");
    W.color_mask = (void (*)(u8, u8, u8, u8))mg_egl_host("glColorMask");
    W.clear_color = (void (*)(float, float, float, float))mg_egl_host("glClearColor");
    W.gen_textures = (void (*)(i32, u32 *))mg_egl_host("glGenTextures");
    W.delete_textures = (void (*)(i32, const u32 *))mg_egl_host("glDeleteTextures");
    W.bind_texture = (void (*)(u32, u32))mg_egl_host("glBindTexture");
    W.tex_image_2d = (void (*)(u32, i32, i32, i32, i32, i32, u32, u32, const void *))mg_egl_host("glTexImage2D");
    W.tex_parameter = (void (*)(u32, u32, i32))mg_egl_host("glTexParameteri");
    W.gen_framebuffers = (void (*)(i32, u32 *))mg_egl_host("glGenFramebuffers");
    W.delete_framebuffers = (void (*)(i32, const u32 *))mg_egl_host("glDeleteFramebuffers");
    W.framebuffer_texture_2d = (void (*)(u32, u32, u32, u32, i32))mg_egl_host("glFramebufferTexture2D");
    W.check_framebuffer_status = (u32 (*)(u32))mg_egl_host("glCheckFramebufferStatus");
    W.finish = (void (*)(void))mg_egl_host("glFinish");
    W.flush = (void (*)(void))mg_egl_host("glFlush");
    W.create_sync = (void *(*)(void *, u32, const i32 *))mg_egl_host("eglCreateSyncKHR");
    W.destroy_sync = (u32 (*)(void *, void *))mg_egl_host("eglDestroySyncKHR");
    W.textures = W.gen_textures && W.delete_textures && W.bind_texture && W.tex_image_2d && W.tex_parameter && W.gen_framebuffers && W.delete_framebuffers &&
                 W.framebuffer_texture_2d && W.check_framebuffer_status && W.finish;
    if (!W.create_context || !W.create_pbuffer || !W.destroy_surface || !W.make_current || !W.get_error || !W.current_context || !W.viewport || !W.scissor ||
        !W.enable || !W.disable || !W.clear || !W.bind_framebuffer || !W.clear_color) {
        mg_warn("webview: EGL or OpenGL ES lacks what the render thread draws with: pages are drawn in software");
        return false;
    }
    /* Chromium's display: what its own eglGetDisplay is given (ndk/mg_egl.c). */
    W.display = mg_egl_display_for_library("libwebviewchromium.so");
    if (!W.display || !wv_pick()) return false;
    W.config = WP.config;
    W.version = WP.version;
    context[1] = W.version;
    {
        /*
         * The shell's context, where it shares textures with the render thread by name: the two are of one share group, so a
         * texture drawn here is the shell's to draw by its name (mg_java_gl_shares_textures). The shell's may be made later
         * with this context as its share_context (mg_java_webview_context).
         */
        const megler_gfx_host *sh = mg_java_gl_shell();
        void *share = mg_java_gl_shares_textures() && sh && sh->gl_share_context ? sh->gl_share_context(sh->user) : NULL;
        W.context = W.create_context(W.display, W.config, share, context);
        if (!W.context && share && W.version > 2) {
            /*
             * The shell's is of OpenGL ES 2, and an EGL may let one of 3 share with none but its like: a BlackBerry Passport's, whose Adreno 330 has both (EGL_BAD_CONTEXT; vycandy1995-lgtm, 0.1.0.86). Of 2 as well then, as
             * on a phone that has no 3: Chromium draws by what the current context is.
             */
            const EGLint error = W.get_error();
            context[1] = 2;
            W.context = W.create_context(W.display, W.config, share, context);
            if (W.context) {
                mg_info("webview: a context of OpenGL ES %d does not share with the shell's of 2 (EGL error 0x%x): the render thread's is of 2", W.version, (unsigned)error);
                W.version = 2;
            }
        }
        if (W.context && share) mg_info("webview: the render thread's context shares with the shell's (textures by name)");
    }
    if (!W.context) {
        mg_warn("webview: no OpenGL ES %d context for the render thread (EGL error 0x%x): pages are drawn in software", W.version, (unsigned)W.get_error());
        return false;
    }
    mg_info("webview: the render thread draws Chromium's functors with OpenGL ES %d on the WebView's display", W.version);
    W.egl = 1;
    return true;
}

/*
 * The render thread's EGL made ahead of its first draw (wv_wanted): resolving the EGL and OpenGL ES functions, the context
 * shared with the shell's and the configuration picked take some 45 ms of the first draw's setup, and the WebView's provider
 * is loading for half a second after wv_wanted is first asked. The thread starts once; a draw that comes first waits for it.
 */
static bool wv_egl(void)
{
    bool ok;
    mg_lock_acquire(&g_egl_lock);
    while (g_egl_state == 1) mg_cond_wait(&g_egl_done, &g_egl_lock);
    if (g_egl_state) {
        ok = g_egl_state == 2;
        mg_lock_release(&g_egl_lock);
        return ok;
    }
    g_egl_state = 1;
    mg_lock_release(&g_egl_lock);
    ok = wv_egl_make();
    mg_lock_acquire(&g_egl_lock);
    g_egl_state = ok ? 2 : 3;
    mg_cond_broadcast(&g_egl_done);
    mg_lock_release(&g_egl_lock);
    return ok;
}

static void MG_HOSTCB wv_egl_ahead_main(void *unused)
{
    (void)unused;
    wv_egl();
}

static void wv_egl_ahead(void)
{
    static volatile i32 begun;
    mg_thread *t;
    if (mg_atomic_xchg(&begun, 1)) return;
    t = mg_thread_start(wv_egl_ahead_main, NULL, 1u << 20, "WebView EGL");
    if (t) mg_thread_detach(t);
    else mg_atomic_xchg(&begun, 0);
}

/* Two textures of a functor's and their framebuffers deleted, the context current. */
static void wv_two_free(u32 *tex, u32 *fbo)
{
    if (W.delete_framebuffers) W.delete_framebuffers(2, fbo);
    if (W.delete_textures) W.delete_textures(2, tex);
    tex[0] = tex[1] = fbo[0] = fbo[1] = 0;
}

/* The textures a functor is drawn into (by name), let go: the context current on its pbuffer for it. */
static void wv_textures_free(wv_functor *f)
{
    if (!f->tex[0] && !f->tex[1] && !f->fbo[0] && !f->fbo[1] && !f->old_tex[0]) return;
    if (W.egl == 1 && W.context && f->surface && W.make_current(W.display, f->surface, f->surface, W.context)) {
        wv_two_free(f->tex, f->fbo);
        wv_two_free(f->old_tex, f->old_fbo);
    }
    memset(f->tex, 0, sizeof(f->tex)), memset(f->fbo, 0, sizeof(f->fbo));
    memset(f->old_tex, 0, sizeof(f->old_tex)), memset(f->old_fbo, 0, sizeof(f->old_fbo));
    f->cur = 0;
}

/*
 * The part has another size: the textures it was drawn into are kept until two draws later (wv_draw). The shell draws the frame before on a thread of its own, by a texture's
 * name: deleted under it, that name is nobody's, or already another picture's. (Those of a size before that go now.) The context current on the functor's pbuffer.
 */
static void wv_textures_retire(wv_functor *f)
{
    if (!f->tex[0]) return;
    if (!W.make_current(W.display, f->surface, f->surface, W.context)) return;
    wv_two_free(f->old_tex, f->old_fbo);
    memcpy(f->old_tex, f->tex, sizeof(f->tex)), memcpy(f->old_fbo, f->fbo, sizeof(f->fbo));
    memset(f->tex, 0, sizeof(f->tex)), memset(f->fbo, 0, sizeof(f->fbo));
    f->old_age = 0;
    f->cur = 0;
}

/*
 * The two textures a functor is drawn into (by name), pw x ph, R, G, B, A, and their framebuffers: the context current. False:
 * the driver refused one (nothing kept).
 */
static bool wv_textures_make(wv_functor *f, int pw, int ph)
{
    enum {
        GL_TEXTURE_2D = 0x0DE1, GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401, GL_TEXTURE_MIN_FILTER = 0x2801, GL_TEXTURE_MAG_FILTER = 0x2800,
        GL_LINEAR = 0x2601, GL_TEXTURE_WRAP_S = 0x2802, GL_TEXTURE_WRAP_T = 0x2803, GL_CLAMP_TO_EDGE = 0x812F,
        GL_FRAMEBUFFER = 0x8D40, GL_COLOR_ATTACHMENT0 = 0x8CE0, GL_FRAMEBUFFER_COMPLETE = 0x8CD5
    };
    int i;
    if (!W.textures) return false;
    W.gen_textures(2, f->tex);
    W.gen_framebuffers(2, f->fbo);
    for (i = 0; i < 2; i++) {
        if (!f->tex[i] || !f->fbo[i]) break;
        W.bind_texture(GL_TEXTURE_2D, f->tex[i]);
        W.tex_image_2d(GL_TEXTURE_2D, 0, GL_RGBA, pw, ph, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
        W.tex_parameter(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        W.tex_parameter(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        W.tex_parameter(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        W.tex_parameter(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        W.bind_framebuffer(GL_FRAMEBUFFER, f->fbo[i]);
        W.framebuffer_texture_2d(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, f->tex[i], 0);
        if (W.check_framebuffer_status(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) break;
    }
    W.bind_framebuffer(GL_FRAMEBUFFER, 0);
    if (i < 2) {
        if (W.delete_framebuffers) W.delete_framebuffers(2, f->fbo);
        if (W.delete_textures) W.delete_textures(2, f->tex);
        f->tex[0] = f->tex[1] = f->fbo[0] = f->fbo[1] = 0;
        return false;
    }
    f->cur = 0;
    return true;
}

/* The functor's pbuffer let go, for one of another size (`again`: its pictures are kept a while) or for good. */
static void wv_surface_free(wv_functor *f, bool again)
{
    if (!f->surface) return;
    if (again) wv_textures_retire(f);
    else wv_textures_free(f);
    W.make_current(W.display, NULL, NULL, NULL);
    W.destroy_surface(W.display, f->surface);
    f->surface = NULL;
    f->pw = f->ph = 0;
    memset(&f->share, 0, sizeof(f->share));
}

static int wv_round(int n) { return (n + WV_ROUND - 1) / WV_ROUND * WV_ROUND; }

/*
 * The pbuffer as HWUI leaves its surface for a functor (Chromium leaves the state it drew with, as HWUI then sets its own):
 * the surface's framebuffer, cleared, its viewport the surface, its scissor the part (w x h, at the top left), no stencil test
 * (with one Chromium draws into a texture of its own and that through the stencil).
 */
static void wv_prepare(wv_functor *f, int w, int h, bool window)
{
    enum { GL_FRAMEBUFFER = 0x8D40, GL_SCISSOR_TEST = 0x0C11, GL_STENCIL_TEST = 0x0B90, GL_COLOR_BUFFER_BIT = 0x4000 };
    W.bind_framebuffer(GL_FRAMEBUFFER, !window && mg_java_gl_shares_textures() && f->fbo[f->cur] ? f->fbo[f->cur] : 0);
    W.disable(GL_SCISSOR_TEST);
    W.disable(GL_STENCIL_TEST);
    if (W.color_mask) W.color_mask(1, 1, 1, 1);
    W.clear_color(0, 0, 0, 0);
    W.clear(GL_COLOR_BUFFER_BIT);
    W.viewport(0, 0, f->pw, f->ph);
    W.enable(GL_SCISSOR_TEST);
    W.scissor(0, f->ph - h, w, h);
}

/*
 * The flag trace-webview: what a functor's draw left in its pbuffer, said for its first 30 draws and every 100th after -- the
 * OpenGL error, and the colour (R, G, B, A) at the middle of the part and of its four quarters, read back -- to tell a page
 * Chromium drew from one it did not.
 */
static void wv_trace(wv_functor *f, int l, int t, int w, int h)
{
    static int wanted = -1;
    typedef void (*fn_read)(i32, i32, i32, i32, u32, u32, void *);
    typedef u32 (*fn_error)(void);
    static fn_read read_pixels;
    static fn_error gl_error;
    static const int at[5][2] = { { 1, 1 }, { 1, 3 }, { 3, 1 }, { 3, 3 }, { 2, 2 } };
    char line[300];
    size_t used;
    u32 err;
    int i, k = (int)f->draws + 1;
    if (wanted < 0) wanted = mg_flag("trace-webview") ? 1 : 0;
    if (!wanted || (k > 30 && k % 100)) return;
    if (!read_pixels) read_pixels = (fn_read)mg_egl_host("glReadPixels");
    if (!gl_error) gl_error = (fn_error)mg_egl_host("glGetError");
    if (!read_pixels || !gl_error) return;
    err = gl_error();
    used = (size_t)snprintf(line, sizeof(line), "webview: functor %d draw %d, part %d,%d %dx%d of %dx%d: GL error 0x%x; colours", (int)f->id, k, l, t, w, h, f->pw, f->ph,
                            (unsigned)err);
    for (i = 0; i < 5 && used + 16 < sizeof(line); i++) {
        u8 px[4] = { 0, 0, 0, 0 };
        int x = w * at[i][0] / 4, y = f->ph - h * at[i][1] / 4;   /* from the part's top left, in OpenGL's rows */
        read_pixels(x, y, 1, 1, 0x1908 /* GL_RGBA */, 0x1401 /* GL_UNSIGNED_BYTE */, px);
        used += mg_put(line + used, sizeof(line) - used, " %02x%02x%02x%02x", px[0], px[1], px[2], px[3]);
    }
    mg_info("%s", line);
}

/*
 * The functor drawn, the part of its view at (l, t), w x h in the view's coordinates (with its scroll): on the render thread.
 * The shell's id of its picture and the pbuffer's size (id | width << 32 | height << 48); 0 when it was not drawn.
 */
/* The page's own window let go of: its surface, before the shell may do away with the window. */
static void wv_window_free(wv_functor *f)
{
    if (!f->win) return;
    W.make_current(W.display, NULL, NULL, W.context);
    W.destroy_surface(W.display, f->win);
    f->win = NULL;
}

/*
 * A page drawn straight into a window of its own (megler_gfx_host.webview_window), pw x ph, where the shell has one for this frame: a child window under the shell's on BlackBerry 10, which
 * the shell leaves open where the page is drawn. No texture, no fence, no picture handed over, and nothing of the page for the shell to draw. True: its surface is current. False: the frame goes
 * into a texture, as where there is no such window: the shell says so for each frame, by what the views do with the page. (Alex Nguyen's, on a BlackBerry Classic.)
 */
static bool wv_window(wv_functor *f, const megler_gfx_host *sh, int pw, int ph)
{
    void *win;
    if (!sh || !sh->webview_window || !sh->webview_window_shown || !W.create_window_surface || !W.swap || !mg_java_gl_shares_textures()) return false;
    if (!W.windows) W.windows = mg_flag("no-webview-direct") ? -1 : 1;
    if (W.windows < 0) return false;
    if (f->win && (f->win_w != pw || f->win_h != ph)) wv_window_free(f);
    win = sh->webview_window(sh->user, WV_PICTURES + f->id, pw, ph);
    if (!win) return false;
    if (!f->win) {
        f->win = W.create_window_surface(W.display, W.config, win, NULL);
        if (!f->win) {
            mg_warn("webview: no surface of %dx%d on the window of draw functor %d's page (EGL error 0x%x): pages are drawn into textures", pw, ph, (int)f->id, (unsigned)W.get_error());
            W.windows = -1;
            return false;
        }
        f->win_w = pw;
        f->win_h = ph;
        if (!W.make_current(W.display, f->win, f->win, W.context)) {
            mg_warn("webview: the surface of a page's window could not be made current (EGL error 0x%x): pages are drawn into textures", (unsigned)W.get_error());
            wv_window_free(f);
            W.windows = -1;
            return false;
        }
        /* (Shown with the views' next frame, not at the screen's next refresh: this thread, and the UI thread that waits for the draw, are not to wait for that.) */
        if (W.swap_interval) W.swap_interval(W.display, 0);
        return true;
    }
    return W.make_current(W.display, f->win, f->win, W.context) != 0;
}

/* (`solid`: the page hides what is behind it. What a window under the views' would show there otherwise is not what lies behind the page among them: such a page is a texture, drawn over it.) */
static i64 wv_draw(wv_functor *f, int l, int t, int w, int h, bool solid)
{
    enum { EGL_WIDTH = 0x3057, EGL_HEIGHT = 0x3056, EGL_NONE = 0x3038 };
    /* sRGB, as skcms names it: the transfer function and the primaries to XYZ D50. */
    static const float to_xyz[9] = { 0.436065674f, 0.385147095f, 0.143066406f, 0.222488403f, 0.716873169f,
                                     0.060607910f, 0.013916016f, 0.097076416f, 0.714096069f };
    aw_sync_params sync;
    aw_draw_gl_params p;
    const megler_gfx_host *sh = mg_java_gl_shell();
    bool window;
    int pw, ph;
    u64 t0, ready, rendered, finished;
    t0 = mg_time_monotonic_ns();
    if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || !f->cb.draw_gl || !wv_egl()) return 0;
    pw = wv_round(w);
    ph = wv_round(h);
    window = solid && wv_window(f, sh, pw, ph);
    if (!window) {
        /* A new pbuffer where the part has outgrown this one, or shrunk to under half of it either way. */
        if (!f->surface || pw > f->pw || ph > f->ph || pw * 2 < f->pw || ph * 2 < f->ph) {
            EGLint attribs[] = { EGL_WIDTH, 0, EGL_HEIGHT, 0, EGL_NONE };
            wv_surface_free(f, true);
            attribs[1] = pw;
            attribs[3] = ph;
            f->surface = W.create_pbuffer(W.display, W.config, attribs);
            if (!f->surface) {
                mg_warn("webview: no %dx%d pbuffer for draw functor %d (EGL error 0x%x)", pw, ph, (int)f->id, (unsigned)W.get_error());
                return 0;
            }
            f->pw = pw;
            f->ph = ph;
        }
        if (!W.make_current(W.display, f->surface, f->surface, W.context)) {
            mg_warn("webview: the render thread's context could not be made current (EGL error 0x%x)", (unsigned)W.get_error());
            return 0;
        }
        if (mg_java_gl_shares_textures() && !f->tex[0] && !wv_textures_make(f, f->pw, f->ph)) {
            mg_warn("webview: no %dx%d texture for draw functor %d: pages are drawn in software", f->pw, f->ph, (int)f->id);
            return 0;
        }
        if (f->old_tex[0] && ++f->old_age > 2) wv_two_free(f->old_tex, f->old_fbo);
        /* (The surface's size, as large as the part or larger: what the picture handed over has.) */
        pw = f->pw;
        ph = f->ph;
    }
    ready = mg_time_monotonic_ns();
    memset(&sync, 0, sizeof(sync));
    sync.version = AW_DRAW_FN_VERSION;
    if (f->cb.on_sync) MG_GFN(void (*)(i32, void *, aw_sync_params *), f->cb.on_sync)(f->id, f->data, &sync);
    mg_lock_acquire(&g_wv_lock);
    W.synced = true;
    mg_cond_broadcast(&g_wv_answered);
    mg_lock_release(&g_wv_lock);
    memset(&p, 0, sizeof(p));
    p.version = AW_DRAW_FN_VERSION;
    p.clip_left = 0;
    p.clip_top = 0;
    p.clip_right = w;
    p.clip_bottom = h;
    p.width = pw;
    p.height = ph;
    p.transform[0] = p.transform[5] = p.transform[10] = p.transform[15] = 1;
    p.transform[12] = (float)-l;
    p.transform[13] = (float)-t;
    p.transfer_g = 2.4f;
    p.transfer_a = (float)(1 / 1.055);
    p.transfer_b = (float)(0.055 / 1.055);
    p.transfer_c = (float)(1 / 12.92);
    p.transfer_d = 0.04045f;
    memcpy(p.to_xyz_d50, to_xyz, sizeof(to_xyz));
    p.overlays_mode = 0;
    p.get_surface_control = (void *)wv_no_surface_control;
    p.merge_transaction = (void *)wv_no_transaction;
    wv_prepare(f, w, h, window);
    MG_GFN(void (*)(i32, void *, aw_draw_gl_params *), f->cb.draw_gl)(f->id, f->data, &p);
    f->drawn = true;
    /*
     * Chromium's first draw sets up its GL (GpuServiceWebView) before it looks at the context current, and that leaves the
     * context Chromium made to look at the driver current, drawing into it instead: then the frame is drawn again, into ours.
     */
    if (W.current_context() != W.context) {
        static volatile i32 said;
        EGLSurface s = window ? f->win : f->surface;
        if (!mg_atomic_xchg(&said, 1)) mg_info("webview: draw functor %d left a context of Chromium's current; drawn again, in the render thread's", (int)f->id);
        if (!W.make_current(W.display, s, s, W.context)) return 0;
        wv_prepare(f, w, h, window);
        MG_GFN(void (*)(i32, void *, aw_draw_gl_params *), f->cb.draw_gl)(f->id, f->data, &p);
        if (W.current_context() != W.context && !W.make_current(W.display, s, s, W.context)) return 0;
    }
    rendered = mg_time_monotonic_ns();
    if (window) {
        wv_trace(f, l, t, w, h);
        if (!W.swap(W.display, f->win)) {
            /* (This frame is then drawn in software, and the next into a texture.) */
            mg_note_once("webview: a page's own window could not be shown: pages are drawn into textures");
            wv_window_free(f);
            W.windows = -1;
            return 0;
        }
        sh->webview_window_shown(sh->user, WV_PICTURES + f->id);
    } else if (mg_java_gl_shares_textures()) {
        /*
         * The texture is whole before the shell draws it: a fence sync of this context's commands (EGL_KHR_fence_sync), which
         * the shell waits for (eglClientWaitSyncKHR) before it draws the texture -- not glFinish here, which held the UI
         * thread that asked for the draw until the graphics processor had finished the page's frame. Where the driver has
         * no fence, glFinish as before.
         *
         * And the frame's commands are given to the graphics processor here (glFlush), as HWUI's swap at a frame's end gives
         * them on Android: until then neither this fence opens nor Chromium's own, made as it lets go of the tiles it has
         * laid on the page. Its GPU thread waits for those before it draws a tile anew, and with nothing given before this
         * thread's next draw, a page nobody asked to draw again kept it waiting (mg_egl.c, host_fence_wait).
         */
        void *fence = W.create_sync && W.destroy_sync ? W.create_sync(W.display, 0x30F9 /* EGL_SYNC_FENCE_KHR */, NULL) : NULL;
        void *old;
        if (!fence && W.finish) W.finish();
        else if (W.flush) W.flush();
        W.bind_framebuffer(0x8D40, f->fbo[f->cur]);
        wv_trace(f, l, t, w, h);
        /* (The fence before the picture is handed over: the shell that takes the new texture finds its fence.) */
        mg_lock_acquire(&g_wv_lock);
        old = f->fence;
        f->fence = fence;
        mg_lock_release(&g_wv_lock);
        if (old) W.destroy_sync(W.display, old);
        if (!sh || !sh->texture_frame || !sh->texture_frame(sh->user, WV_PICTURES + f->id, (void *)(mg_addr)f->tex[f->cur], f->pw, f->ph)) {
            if (fence) {
                mg_lock_acquire(&g_wv_lock);
                if (f->fence == fence) f->fence = NULL;
                mg_lock_release(&g_wv_lock);
                W.destroy_sync(W.display, fence);
            }
            mg_note_once("webview: the shell did not take a functor's picture: pages are drawn in software");
            return 0;
        }
        f->cur ^= 1;
    } else {
        wv_trace(f, l, t, w, h);
        if (!mg_java_gl_share_frame(W.display, f->surface, &f->share, WV_PICTURES + f->id, f->pw, f->ph)) {
#if !MG_MOBILE_GRAPHICS
            if (f->share.mutex_failed) wv_surface_free(f, false);
#endif
            mg_note_once("webview: the shell did not take a functor's picture: pages are drawn in software");
            return 0;
        }
    }
    f->draws++;
    mg_java_gfx_page_drawn();
    finished = mg_time_monotonic_ns();
    f->draw_ns += finished - t0;
    f->setup_ns += ready - t0;
    f->chromium_ns += rendered - ready;
    f->swap_ns += finished - rendered;
    if (finished - t0 >= 100000000ull && (f->draws < 20 || f->draws % 120 == 0))
        mg_info("webview: slow frame %d: setup %.1f ms, Chromium %.1f ms, %s %.1f ms",
                (int)f->id, (double)(ready - t0) / 1e6, (double)(rendered - ready) / 1e6, window ? "its window's swap" : "shared picture",
                (double)(finished - rendered) / 1e6);
    if (f->draws == 1 || f->draws % 60 == 0)
        mg_info("webview: draw functor %d drawn %u times, %u us each (setup %u, Chromium %u, %s %u) (the last %dx%d of a %dx%d %s)", (int)f->id, (unsigned)f->draws,
                (unsigned)(f->draw_ns / f->draws / 1000), (unsigned)(f->setup_ns / f->draws / 1000), (unsigned)(f->chromium_ns / f->draws / 1000),
                window ? "swap" : "picture", (unsigned)(f->swap_ns / f->draws / 1000), w, h, pw, ph, window ? "window of its own" : "pbuffer");
    return (i64)(u32)(WV_PICTURES + f->id) | ((i64)pw << 32) | ((i64)ph << 48);
}

/*
 * What a functor that was drawn made with the context let go of by Chromium, the context current on what it was last drawn on: at its end, or as an Android 9 functor's WebView asks
 * (wv_process), which may be drawn again after. One of those is told where there is nothing to have the context current on, too: it must not keep it.
 */
static void wv_context_goes(wv_functor *f)
{
    EGLSurface s = f->surface ? f->surface : f->win;
    if (!f->drawn || !f->cb.on_context_destroyed) return;
    if (W.egl == 1 && s && W.make_current(W.display, s, s, W.context)) MG_GFN(void (*)(i32, void *), f->cb.on_context_destroyed)(f->id, f->data);
    else if (f->cb.on_context_destroyed == k_gl_callbacks.on_context_destroyed) gl_call(f->data, AW_GL_PROCESS_NO_CONTEXT, NULL);
}

/* Released functors' last callbacks, on the render thread; called with g_wv_lock held, which is let go around them. */
static void wv_releases(void)
{
    int i;
    for (i = 0; i < WV_FUNCTORS; i++) {
        wv_functor *f = &W.f[i];
        u64 t0;
        if (!f->id || !f->released) continue;
        mg_lock_release(&g_wv_lock);
        t0 = mg_time_monotonic_ns();
        wv_context_goes(f);
        if (f->cb.on_destroyed) MG_GFN(void (*)(i32, void *), f->cb.on_destroyed)(f->id, f->data);
        /* (The shell lets its picture go first: the textures are deleted after.) */
        mg_java_gl_share_gone(WV_PICTURES + f->id);
        wv_window_free(f);
        {
            const megler_gfx_host *const sh = mg_java_gl_shell();
            if (sh && sh->webview_window_gone) sh->webview_window_gone(sh->user, WV_PICTURES + f->id);
        }
        if (f->fence && W.destroy_sync) W.destroy_sync(W.display, f->fence);
        f->fence = NULL;
        if (f->surface) wv_surface_free(f, false);
        mg_info("webview: draw functor %d gone, drawn %u times", (int)f->id, (unsigned)f->draws);
        /* (What a draw asked for meanwhile waited for: wv_ask.) */
        if (mg_time_monotonic_ns() - t0 >= 1000000000ull)
            mg_info("webview: draw functor %d's last callbacks took %d ms", (int)f->id, (int)((mg_time_monotonic_ns() - t0) / 1000000ull));
        mg_lock_acquire(&g_wv_lock);
        memset(f, 0, sizeof(*f));
        W.releases--;
    }
}

static MG_HOSTCB void wv_main(void *arg)
{
    (void)arg;
    /* A thread of the app's: Chromium's code runs on it, and may call Java. */
    mg_gthread_self();
    mg_dvm_self();
    mg_dvm_thread_attach("WebView RenderThread", NULL, true);
    /*
     * At the display's level, as Android's RenderThread is (nice -10: above normal here), and an app's thread for the watch of
     * starved threads: below normal, as it ran before, the page drawn into every frame of a WebView waited behind the app's
     * other threads (Spotify's Wrapped popup, 20 ms a functor's draw, 0.1.0.889).
     */
    mg_thread_set_app(mg_thread_current());
    mg_thread_set_priority(NULL, 1);
    mg_lock_acquire(&g_wv_lock);
    for (;;) {
        while (!W.asked && W.releases <= 0 && !W.behind) mg_cond_wait(&g_wv_wake, &g_wv_lock);
        if (W.behind) {
            /* Back from what kept it while a request waited and was withdrawn (wv_ask): draws are asked for again. */
            W.behind = false;
            mg_cond_broadcast(&g_wv_answered);
            mg_info("webview: the render thread answers again, %d ms after a draw was withdrawn: functors are drawn again",
                    (int)((mg_time_monotonic_ns() - W.behind_since) / 1000000ull));
        }
        if (W.releases > 0) wv_releases();
        if (W.asked) {
            wv_functor *f = wv_find(W.ask_id);
            i32 l = W.ask_l, t = W.ask_t, w = W.ask_w, h = W.ask_h;
            const bool solid = W.ask_solid, process = W.ask_process;
            i64 answer = 0;
            W.asked = W.synced = W.ask_process = false;
            mg_lock_release(&g_wv_lock);
            /* (Only this thread frees a slot: f stays this functor's while it draws.) */
            if (f && !f->released && process) wv_context_goes(f);
            else if (f && !f->released) answer = wv_draw(f, l, t, w, h, solid);
            if (mg_dvm_pending()) {
                char what[300];
                mg_dvm_describe_pending(what, sizeof(what));
                mg_warn("webview: draw functor %d threw %s", (int)(f ? f->id : 0), what);
                mg_dvm_clear_pending();
            }
            mg_lock_acquire(&g_wv_lock);
            W.answer = answer;
            W.done = true;
            mg_cond_broadcast(&g_wv_answered);
        }
    }
}

static bool wv_start(void)
{
    if (W.started) return W.started == 1;
    mg_lock_acquire(&g_wv_lock);
    if (!W.started) {
        mg_thread *t = mg_thread_start(wv_main, NULL, 2u << 20, "WebView RenderThread");
        if (t) mg_thread_detach(t);
        else mg_warn("webview: the render thread could not be started: pages are drawn in software");
        W.started = t ? 1 : 2;
    }
    mg_lock_release(&g_wv_lock);
    return W.started == 1;
}

/* megler.WebFunctors.nativeOn(): whether Chromium is given the table, and the render thread may be asked to draw. */
N(WF_on) { c->ret.z = wv_wanted(); }

/*
 * The functor drawn on the render thread, the part of the view at (l, t), w x h; the calling thread waits. The shell's id of
 * its picture and the pbuffer's size (id | width << 32 | height << 48); 0 when it could not be drawn; WV_BUSY when the
 * render thread was not asked, or the request was withdrawn at the wait's end.
 *
 * The wait is HWUI's for a frame it cannot let go of, and the UI thread must not stay in it: Chromium's frame future, which
 * the render thread's draw waits for (FrameFuture::GetFrame), is signaled by the browser's own work on the UI thread's loop
 * (SynchronousCompositorBrowserFilter). A draw waited for to its end here hung the app when that frame was not ready yet --
 * a page loading, the URL field focused: the UI thread in wv_ask, the render thread in GetFrame, neither able to move. So a
 * draw not answered in time is withdrawn, whether the render thread had taken it or not, and none is made until the render
 * thread is back at its wait (W.behind), the WebView showing its last picture meanwhile and asking to be drawn again a tenth
 * of a second later (android.webkit.WebView.meglerDrawFunctor, WebFunctors.BUSY). The pages stay on the graphics processor
 * throughout: a draw that outlasted the wait is still drawn on the render thread, and its picture is the next frame's. (Not
 * before the functor's on_sync is over: until then Android's UI thread stands, too.)
 *
 * (At Direct3D feature level 9_3 -- OpenGL ES 2 at most -- a draw that needs a program of Skia's not made yet waits for it
 * to be compiled, by D3DCompile on the phone's processor -- a Lumia 650's Cortex-A7 -- and the first frames of a page need
 * ten and more of them, which ANGLE keeps for the next start: EGL_ANDROID_blob_cache. There the log speaks later.)
 */
static i64 wv_ask(i32 id, i32 l, i32 t, i32 w, i32 h, bool solid)
{
    const int wait_ms = W.wait_ms > 0 ? W.wait_ms : WP.version == 2 ? WV_WAIT_ES2_MS : WV_WAIT_MS;
    u64 t0, until;
    i64 answer = 0;
    if (!wv_start()) return 0;
    mg_lock_acquire(&g_wv_serial);
    mg_lock_acquire(&g_wv_lock);
    if (W.behind) {
        mg_lock_release(&g_wv_lock);
        mg_lock_release(&g_wv_serial);
        return WV_BUSY;
    }
    W.ask_id = id;
    W.ask_l = l;
    W.ask_t = t;
    W.ask_w = w;
    W.ask_h = h;
    W.ask_solid = solid;
    W.done = false;
    W.asked = true;
    mg_cond_signal(&g_wv_wake);
    t0 = mg_time_monotonic_ns();
    until = t0 + (u64)wait_ms * 1000000u;
    while (!W.done) {
        u64 now = mg_time_monotonic_ns();
        if (now >= until) break;
        mg_cond_wait_ns(&g_wv_answered, &g_wv_lock, until - now);
    }
    /* (Taken, and Chromium still in on_sync: there it takes over what the UI thread has made of the page, which Android's UI thread waits for the end of in every frame. What it
       waits for of the UI thread's comes after that, in draw_gl.) */
    while (!W.done && !W.asked && !W.synced) mg_cond_wait(&g_wv_answered, &g_wv_lock);
    if (!W.done) {
        /*
         * Not answered in time: withdrawn, whether the render thread had taken it or not, and none is asked for until it is
         * back at its wait. The UI thread goes on so that the browser's own work can run -- the frame the render thread's
         * draw waits for is made on the UI thread's loop (Chromium's SynchronousCompositorBrowserFilter): a draw waited for
         * to its end here hung the app when that frame was not signaled yet (a page loading, the URL field focused), the
         * UI thread in wv_ask and the render thread in FrameFuture::GetFrame. The WebView shows its last picture meanwhile
         * (android.webkit.WebView.meglerDrawFunctor) and asks to be drawn again a tenth of a second later.
         */
        bool taken = !W.asked;
        W.asked = false;
        W.behind = true;
        W.behind_since = mg_time_monotonic_ns();
        mg_cond_signal(&g_wv_wake);
        answer = WV_BUSY;
        if (taken)
            mg_warn("webview: draw functor %d has been drawing for %d ms on the render thread: withdrawn, and none is asked for until it answers",
                    (int)id, wait_ms);
        else
            mg_warn("webview: the render thread did not take draw functor %d's draw in %d ms: withdrawn, and none is asked for until it answers",
                    (int)id, wait_ms);
    } else {
        answer = W.answer;
        W.ask_ns += mg_time_monotonic_ns() - t0;
        if (++W.asks % 60 == 0)
            mg_info("webview: draw functor %d asked %u times, the UI thread waited %u us each", (int)id, (unsigned)W.asks,
                    (unsigned)(W.ask_ns / W.asks / 1000));
    }
    mg_lock_release(&g_wv_lock);
    mg_lock_release(&g_wv_serial);
    return answer;
}

/*
 * What an Android 9 functor made with the context let go of on the render thread, and waited for: Android 9's invokeFunctor, which holds the UI thread for as long as that takes, and
 * after which the WebView deletes what the functor calls. A draw the render thread is still in after it was withdrawn (wv_ask) is over first. False: not in twenty seconds, which is said.
 */
static bool wv_process(i32 id)
{
    const u64 t0 = mg_time_monotonic_ns(), until = t0 + 20000000000ull;
    u64 now;
    bool done;
    if (W.started != 1) return true;     /* (nothing was ever drawn) */
    mg_lock_acquire(&g_wv_serial);
    mg_lock_acquire(&g_wv_lock);
    while (W.behind && (now = mg_time_monotonic_ns()) < until) mg_cond_wait_ns(&g_wv_answered, &g_wv_lock, until - now);
    done = !W.behind;
    if (done) {
        W.ask_id = id;
        W.ask_process = true;
        W.done = false;
        W.asked = true;
        mg_cond_signal(&g_wv_wake);
        while (!W.done && (now = mg_time_monotonic_ns()) < until) mg_cond_wait_ns(&g_wv_answered, &g_wv_lock, until - now);
        done = W.done;
        if (!done) {
            /* (Withdrawn as a draw is.) */
            W.asked = W.ask_process = false;
            W.behind = true;
            W.behind_since = mg_time_monotonic_ns();
            mg_cond_signal(&g_wv_wake);
        }
    }
    mg_lock_release(&g_wv_lock);
    mg_lock_release(&g_wv_serial);
    if (!done) mg_warn("webview: draw functor %d's page is to go, and the render thread did not come to it in %d ms", (int)id, (int)((mg_time_monotonic_ns() - t0) / 1000000ull));
    return done;
}

/* megler.WebFunctors.process(int functor): an Android 9 functor's (WebViewDelegate.invokeDrawGlFunctor). */
N(WF_process) { wv_process(c->args[0].i); }

/* DrawGLFunctor.nativeSetChromiumAwDrawGLFunction(long function): Chromium's one function, given whether it is used or not. */
N(GL_function) { g_aw_draw_gl = (void *)(mg_addr)c->args[0].j; }

/* DrawGLFunctor.nativeCreateGLFunctor(long view): a WebView's functor of Android 9's kind; 0, which its draws throw for, where there is none to give. */
N(GL_create)
{
    static volatile i32 said;
    const i32 id = g_aw_draw_gl ? wv_create_functor_v3((void *)(mg_addr)c->args[0].j, AW_DRAW_FN_VERSION, &k_gl_callbacks) : 0;
    if (id && !mg_atomic_xchg(&said, 1)) mg_info("webview: draw functor %d is of Android 9's kind: the app is told of an Android before 10, and Chromium with it", (int)id);
    c->ret.j = id;
}

/* DrawGLFunctor.nativeDestroyGLFunctor(long functor): nothing of the WebView's is called from here on. Its picture and surface go on the render thread. */
N(GL_destroy)
{
    const i32 id = (i32)c->args[0].j;
    wv_functor *f;
    mg_lock_acquire(&g_wv_lock);
    f = wv_find(id);
    if (f) memset(&f->cb, 0, sizeof(f->cb));
    mg_lock_release(&g_wv_lock);
    wv_release_functor(id);
}

/* megler.WebFunctors.draw(int functor, int left, int top, int width, int height, boolean solid): wv_ask. */
N(WF_draw) { c->ret.j = wv_wanted() ? wv_ask(c->args[0].i, c->args[1].i, c->args[2].i, c->args[3].i, c->args[4].i, c->args[5].i != 0) : 0; }

const void *mg_java_webview_draw_fn_table(void) { return &k_draw_fn_table; }

i64 mg_java_webview_draw_functor(i32 functor, int left, int top, int width, int height, bool solid) { return wv_ask(functor, left, top, width, height, solid); }

void mg_java_webview_wait_ms(int ms)
{
    mg_lock_acquire(&g_wv_lock);
    W.wait_ms = ms;
    mg_lock_release(&g_wv_lock);
}

/* The render thread's EGL context, once it has one: the shell's context shares with it (mg_java_gl_shares_textures). */
void *mg_java_webview_context(void)
{
    void *ctx;
    mg_lock_acquire(&g_wv_lock);
    ctx = W.egl == 1 ? W.context : NULL;
    mg_lock_release(&g_wv_lock);
    return ctx;
}

/*
 * The fence sync (EGLsyncKHR) of the last picture `id` (the shell's picture id, WV_PICTURES + the functor's, as texture_frame
 * handed it over) which the shell waits for (eglClientWaitSyncKHR) before it draws the texture, and destroys
 * (eglDestroySyncKHR) after; NULL where none is owed (the driver has no fence, or the shell took it already). The shell's
 * render thread, before it draws the texture.
 */
void *mg_java_webview_fence(int id)
{
    void *fence = NULL;
    int i;
    mg_lock_acquire(&g_wv_lock);
    for (i = 0; i < WV_FUNCTORS; i++) {
        if (W.f[i].id && W.f[i].id == id - WV_PICTURES) {
            fence = W.f[i].fence;
            W.f[i].fence = NULL;
            break;
        }
    }
    mg_lock_release(&g_wv_lock);
    return fence;
}

void mg_java_webview_forget_egl(void)
{
    mg_lock_acquire(&g_wv_serial);
    mg_lock_acquire(&g_egl_lock);
    while (g_egl_state == 1) mg_cond_wait(&g_egl_done, &g_egl_lock);    /* (one under way would be taken for the new display's) */
    g_egl_state = 0;
    mg_cond_broadcast(&g_egl_done);
    mg_lock_release(&g_egl_lock);
    W.egl = 0;
    W.display = W.config = W.context = NULL;
    mg_lock_acquire(&WP.lock);
    WP.state = 0;
    WP.config = NULL;
    WP.version = 0;
    mg_lock_release(&WP.lock);
    mg_lock_release(&g_wv_serial);
}

/* DrawFunctor.nativeGetFunctionTable: the draw functor's table where pages are drawn on the graphics processor (above). */
N(DrawFn_table)
{
    c->ret.j = wv_wanted() ? (i64)(mg_addr)&k_draw_fn_table : 0;
    if (c->ret.j) mg_info("webview: the platform's draw functor table is handed over (version %d)", AW_DRAW_FN_VERSION);
}

/* The platform support's other table: none (see the top). */
N(Null_table) { c->ret.j = 0; }

static const mg_jhle k_webview[] = {
    { "android/webkit/WebViewLibraryLoader", "nativeReserveAddressSpace", NULL, Loader_reserve },
    { "android/webkit/WebViewLibraryLoader", "nativeLoadWithRelroFile", NULL, Loader_load },
    { "com/android/webview/chromium/GraphicsUtils", "nativeGetDrawSWFunctionTable", NULL, SW_table },
    { "com/android/webview/chromium/GraphicsUtils", "nativeGetDrawGLFunctionTable", NULL, Null_table },
    { "com/android/webview/chromium/DrawFunctor", "nativeGetFunctionTable", NULL, DrawFn_table },
    { "com/android/webview/chromium/DrawGLFunctor", "nativeCreateGLFunctor", NULL, GL_create },
    { "com/android/webview/chromium/DrawGLFunctor", "nativeDestroyGLFunctor", NULL, GL_destroy },
    { "com/android/webview/chromium/DrawGLFunctor", "nativeSetChromiumAwDrawGLFunction", NULL, GL_function },
    { "megler/WebFunctors", "nativeOn", NULL, WF_on },
    { "megler/WebFunctors", "process", NULL, WF_process },
    { "megler/WebFunctors", "draw", NULL, WF_draw },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_webview_natives(void) { return k_webview; }
