/*
 * EGL over EAGL.
 *
 * Android's EGL is a display, configurations, surfaces and contexts; iOS has
 * contexts (EAGLContext) and nothing else: no default framebuffer, no
 * surfaces, no configurations. So:
 *
 * - A surface is renderbuffers: a colour one (from the shell's CAEAGLLayer
 *   for the app's window, plain storage for a pbuffer) and depth and stencil
 *   ones as its configuration says. Renderbuffers belong to a sharegroup, and
 *   every context made here is in one sharegroup.
 * - Framebuffer objects do not travel between contexts, so a surface has a
 *   framebuffer of its own in every context it has been current with, made
 *   the first time, with the surface's renderbuffers attached.
 * - What Android calls framebuffer 0, the current surface, is that
 *   framebuffer: glBindFramebuffer(0) binds it, and asking which framebuffer
 *   is bound says 0 while it is. The few calls that name the default
 *   framebuffer's buffers by Android's names (GL_BACK, GL_COLOR_EXT) are
 *   translated while it is bound.
 * - The first time a context is made current EGL sets its viewport and
 *   scissor to the surface; iOS leaves them empty, and an app that relies on
 *   EGL's would draw nothing.
 *
 * Every context is made with the API of the device's best (OpenGL ES 3 where
 * iOS 7 and an A7 give it, else 2), whatever version the app asked for: one
 * sharegroup takes contexts of one API only, and an OpenGL ES 3 context runs
 * an app written for 2. The version the app asked for is what it is told.
 *
 * Called from the core, built to Android's calling convention: every function
 * here takes 32-bit arguments only, which both conventions pass alike, except
 * eglClientWaitSyncKHR, which says how it takes its 64-bit one.
 */
#import "MGEGL.h"
#import "MGBackground.h"

#import "MGCore.h"

#import <OpenGLES/EAGL.h>
#import <OpenGLES/EAGLDrawable.h>
#import <OpenGLES/ES2/gl.h>
#import <OpenGLES/ES2/glext.h>
#import <UIKit/UIKit.h>

#include <dlfcn.h>
#include <pthread.h>

#include "../../core/src/host/darwin/mg_darwin_malloc.h"

typedef int EGLint;
typedef unsigned EGLBoolean, EGLenum;

#define EGL_SUCCESS 0x3000
#define EGL_NOT_INITIALIZED 0x3001
#define EGL_BAD_ACCESS 0x3002
#define EGL_BAD_ALLOC 0x3003
#define EGL_BAD_ATTRIBUTE 0x3004
#define EGL_BAD_CONFIG 0x3005
#define EGL_BAD_CONTEXT 0x3006
#define EGL_BAD_DISPLAY 0x3008
#define EGL_BAD_MATCH 0x3009
#define EGL_BAD_DEVICE_EXT 0x322B
#define EGL_GL_TEXTURE_LEVEL_KHR 0x30BC
#define EGL_GL_TEXTURE_2D_KHR 0x30B1
#define EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE 0x3200
#define EGL_BAD_NATIVE_WINDOW 0x300B
#define EGL_BAD_PARAMETER 0x300C
#define EGL_BAD_SURFACE 0x300D
#define EGL_BUFFER_SIZE 0x3020
#define EGL_ALPHA_SIZE 0x3021
#define EGL_BLUE_SIZE 0x3022
#define EGL_GREEN_SIZE 0x3023
#define EGL_RED_SIZE 0x3024
#define EGL_DEPTH_SIZE 0x3025
#define EGL_STENCIL_SIZE 0x3026
#define EGL_CONFIG_CAVEAT 0x3027
#define EGL_CONFIG_ID 0x3028
#define EGL_LEVEL 0x3029
#define EGL_MAX_PBUFFER_HEIGHT 0x302A
#define EGL_MAX_PBUFFER_PIXELS 0x302B
#define EGL_MAX_PBUFFER_WIDTH 0x302C
#define EGL_NATIVE_RENDERABLE 0x302D
#define EGL_NATIVE_VISUAL_ID 0x302E
#define EGL_NATIVE_VISUAL_TYPE 0x302F
#define EGL_SAMPLES 0x3031
#define EGL_SAMPLE_BUFFERS 0x3032
#define EGL_SURFACE_TYPE 0x3033
#define EGL_TRANSPARENT_TYPE 0x3034
#define EGL_TRANSPARENT_BLUE_VALUE 0x3035
#define EGL_TRANSPARENT_GREEN_VALUE 0x3036
#define EGL_TRANSPARENT_RED_VALUE 0x3037
#define EGL_NONE 0x3038
#define EGL_BIND_TO_TEXTURE_RGB 0x3039
#define EGL_BIND_TO_TEXTURE_RGBA 0x303A
#define EGL_MIN_SWAP_INTERVAL 0x303B
#define EGL_MAX_SWAP_INTERVAL 0x303C
#define EGL_LUMINANCE_SIZE 0x303D
#define EGL_ALPHA_MASK_SIZE 0x303E
#define EGL_COLOR_BUFFER_TYPE 0x303F
#define EGL_RENDERABLE_TYPE 0x3040
#define EGL_MATCH_NATIVE_PIXMAP 0x3041
#define EGL_CONFORMANT 0x3042
#define EGL_RGB_BUFFER 0x308E
#define EGL_DONT_CARE (-1)
#define EGL_VENDOR 0x3053
#define EGL_VERSION 0x3054
#define EGL_EXTENSIONS 0x3055
#define EGL_CLIENT_APIS 0x308D
#define EGL_HEIGHT 0x3056
#define EGL_WIDTH 0x3057
#define EGL_LARGEST_PBUFFER 0x3058
#define EGL_DRAW 0x3059
#define EGL_READ 0x305A
#define EGL_RENDER_BUFFER 0x3086
#define EGL_BACK_BUFFER 0x3084
#define EGL_SWAP_BEHAVIOR 0x3093
#define EGL_BUFFER_DESTROYED 0x3095
#define EGL_HORIZONTAL_RESOLUTION 0x3090
#define EGL_VERTICAL_RESOLUTION 0x3091
#define EGL_PIXEL_ASPECT_RATIO 0x3092
#define EGL_MULTISAMPLE_RESOLVE 0x3099
#define EGL_MULTISAMPLE_RESOLVE_DEFAULT 0x309A
#define EGL_TEXTURE_FORMAT 0x3080
#define EGL_TEXTURE_TARGET 0x3081
#define EGL_NO_TEXTURE 0x305C
#define EGL_CONTEXT_CLIENT_VERSION 0x3098
#define EGL_CONTEXT_CLIENT_TYPE 0x3097
#define EGL_OPENGL_ES_API 0x30A0
#define EGL_OPENGL_ES_BIT 1
#define EGL_OPENGL_ES2_BIT 4
#define EGL_OPENGL_ES3_BIT 0x40
#define EGL_PBUFFER_BIT 1
#define EGL_WINDOW_BIT 4
#define EGL_RECORDABLE_ANDROID 0x3142
#define EGL_FRAMEBUFFER_TARGET_ANDROID 0x3147
#define EGL_DEVICE_EXT 0x322C
#define EGL_D3D11_DEVICE_ANGLE 0x33A1
#define EGL_D3D_TEXTURE_ANGLE 0x33A3
#define EGL_SYNC_FENCE_KHR 0x30F9
#define EGL_SYNC_TYPE_KHR 0x30F7
#define EGL_SYNC_STATUS_KHR 0x30F1
#define EGL_SIGNALED_KHR 0x30F2
#define EGL_UNSIGNALED_KHR 0x30F3
#define EGL_SYNC_CONDITION_KHR 0x30F8
#define EGL_SYNC_PRIOR_COMMANDS_COMPLETE_KHR 0x30F0
#define EGL_TIMEOUT_EXPIRED_KHR 0x30F5
#define EGL_CONDITION_SATISFIED_KHR 0x30F6
#define EGL_SYNC_FLUSH_COMMANDS_BIT_KHR 0x0001

/* Android's names for the default framebuffer's buffers (GL_EXT_discard_framebuffer, OpenGL ES 3). */
#define GL_COLOR_ 0x1800
#define GL_DEPTH_ 0x1801
#define GL_STENCIL_ 0x1802
#define GL_BACK_ 0x0405
#define GL_DRAW_FRAMEBUFFER_ 0x8CA9
#define GL_READ_FRAMEBUFFER_ 0x8CA8
#define GL_DRAW_FRAMEBUFFER_BINDING_ 0x8CA6
#define GL_READ_FRAMEBUFFER_BINDING_ 0x8CAA
#define GL_DEPTH_STENCIL_ATTACHMENT_ 0x821A

/* ---------------------------------------------------------------- objects */

typedef struct mgconfig {
    EGLint id, r, g, b, a, depth, stencil, visual;
} mgconfig;

/* RGBA first: what Android lists first, and what apps that take the first configuration they are offered get. */
static const mgconfig g_configs[] = {
    { 1, 8, 8, 8, 8, 24, 8, 1 },
    { 2, 8, 8, 8, 8, 24, 0, 1 },
    { 3, 8, 8, 8, 8, 16, 0, 1 },
    { 4, 8, 8, 8, 8, 0, 0, 1 },
    { 5, 8, 8, 8, 0, 24, 8, 2 },
    { 6, 8, 8, 8, 0, 24, 0, 2 },
    { 7, 8, 8, 8, 0, 16, 0, 2 },
    { 8, 8, 8, 8, 0, 0, 0, 2 },
    { 9, 5, 6, 5, 0, 24, 8, 4 },
    { 10, 5, 6, 5, 0, 16, 0, 4 },
    { 11, 5, 6, 5, 0, 0, 0, 4 },
    { 12, 8, 8, 8, 8, 0, 8, 1 },
};
#define NCONFIGS (int)(sizeof(g_configs) / sizeof(g_configs[0]))

typedef struct mgcontext mgcontext;

/*
 * A pbuffer's picture, shared: what eglQuerySurfacePointerANGLE gives for EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE, as ANGLE
 * gives a Direct3D texture's shared handle on Windows. The texture is the sharegroup's, the colour of the pbuffer itself:
 * the shell copies it into one of its own (MGEGLCopyShared) and draws that on the graphics processor (megler_gfx_host's
 * texture_frame and draw_texture: the WebView's pages, drawn by Chromium through the draw functor).
 */
#define SHARE_MAGIC 0x4d475348u        /* "MGSH" */
typedef struct mgshare {
    uint32_t magic;
    GLuint texture;
    int width, height;
} mgshare;

#define MAX_FBOS 8
typedef struct mgsurface {
    const mgconfig *config;
    int width, height;
    GLuint color, depth, stencil;      /* renderbuffers of the sharegroup; depth == stencil when packed */
    GLuint texture;                    /* a pbuffer's colour, where it is a texture of the sharegroup (8 bits a channel) */
    mgshare share;                     /* its handle, where it is */
    void *layer;                       /* the CAEAGLLayer, retained; NULL for a pbuffer */
    struct {
        mgcontext *ctx;
        GLuint fbo;
    } fbos[MAX_FBOS];
    int current;                       /* contexts it is current with */
    bool doomed;                       /* destroyed by the app while current: goes when it is no longer */
} mgsurface;

struct mgcontext {
    void *eagl;                        /* EAGLContext, retained */
    EGLint version;                    /* as the app asked */
    const mgconfig *config;
    mgsurface *draw, *read;
    bool viewport_set;                 /* EGL has set the viewport and scissor once */
    GLuint app_draw, app_read;         /* what the app has bound; 0 for the default framebuffer */
    int current;                       /* threads it is current on: 0 or 1 */
    bool doomed;
    GLenum unit;                       /* the active texture unit, from GL_TEXTURE0 */
    GLuint bound_2d[16];               /* the 2D texture the app bound in each unit, by its own name (EGL images below) */
};

typedef struct thread_state {
    mgcontext *ctx;
    EGLint error;
} thread_state;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_key_t g_key;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;
static int g_display_token;
static bool g_initialized;
static EAGLRenderingAPI g_api;
static EAGLContext *g_root;            /* the sharegroup's, current only under g_lock on the thread that needs it */

static void make_key(void) { pthread_key_create(&g_key, free); }

static thread_state *me(void)
{
    thread_state *t;
    pthread_once(&g_once, make_key);
    t = (thread_state *)pthread_getspecific(g_key);
    if (!t) {
        t = (thread_state *)calloc(1, sizeof(*t));
        pthread_setspecific(g_key, t);
    }
    return t;
}

static void set_error(EGLint e) { me()->error = e; }

static bool good_display(void *d) { return d == &g_display_token; }

static const mgconfig *config_of(void *c)
{
    const mgconfig *k = (const mgconfig *)c;
    return k >= g_configs && k < g_configs + NCONFIGS ? k : NULL;
}

/* Runs `fn` with the sharegroup's own context current on this thread, then puts back whatever was. Under g_lock. */
static void with_root(void (^fn)(void))
{
    EAGLContext *was = [EAGLContext currentContext];
    [EAGLContext setCurrentContext:g_root];
    fn();
    glFlush();
    [EAGLContext setCurrentContext:was];
}

/* ---------------------------------------------------------------- display */

static void *e_GetPlatformDisplayEXT(EGLenum platform, void *native, const EGLint *attribs) { return &g_display_token; }
static void *e_GetPlatformDisplay(EGLenum platform, void *native, const intptr_t *attribs) { return &g_display_token; }
static void *e_GetDisplay(void *native) { return &g_display_token; }

static EGLBoolean e_Initialize(void *d, EGLint *major, EGLint *minor)
{
    if (!good_display(d)) {
        set_error(EGL_BAD_DISPLAY);
        return 0;
    }
    /* (iOS ends a process that asks anything of OpenGL while it is out of sight: none there until it is shown.) */
    if (!g_initialized && MGBackgroundHeadless()) {
        set_error(EGL_NOT_INITIALIZED);
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    if (!g_initialized) {
        g_root = [[EAGLContext alloc] initWithAPI:kEAGLRenderingAPIOpenGLES3];
        g_api = kEAGLRenderingAPIOpenGLES3;
        if (!g_root) {
            g_root = [[EAGLContext alloc] initWithAPI:kEAGLRenderingAPIOpenGLES2];
            g_api = kEAGLRenderingAPIOpenGLES2;
        }
        g_initialized = g_root != nil;
        /* (The graphics libraries' malloc zones are there now.) */
        mg_darwin_malloc_pack_more();
        MGLog(@"egl-eagl: EGL over EAGL, OpenGL ES %d%s", g_api == kEAGLRenderingAPIOpenGLES3 ? 3 : 2, g_root ? "" : " -- no context could be made");
    }
    pthread_mutex_unlock(&g_lock);
    if (!g_initialized) {
        set_error(EGL_NOT_INITIALIZED);
        return 0;
    }
    if (major) *major = 1;
    if (minor) *minor = 4;
    set_error(EGL_SUCCESS);
    return 1;
}

static EGLBoolean e_Terminate(void *d) { return good_display(d); }

static EGLint e_GetError(void)
{
    thread_state *t = me();
    EGLint e = t->error ? t->error : EGL_SUCCESS;
    t->error = EGL_SUCCESS;
    return e;
}

static const char *e_QueryString(void *d, EGLint name)
{
    switch (name) {
    case EGL_VENDOR: return "Megler (EAGL)";
    case EGL_VERSION: return "1.4 Megler";
    case EGL_CLIENT_APIS: return "OpenGL_ES";
    case EGL_EXTENSIONS:
        return "EGL_KHR_fence_sync EGL_EXT_device_query EGL_EXT_platform_base EGL_KHR_surfaceless_context EGL_ANGLE_query_surface_pointer "
               "EGL_ANGLE_surface_d3d_texture_2d_share_handle EGL_KHR_image EGL_KHR_image_base EGL_KHR_gl_texture_2D_image";
    }
    set_error(EGL_BAD_PARAMETER);
    return NULL;
}

/* The core asks for ANGLE's Direct3D device to decide that the shell shows its frames: a token stands for one. */
static EGLBoolean e_QueryDisplayAttribEXT(void *d, EGLint attribute, intptr_t *value)
{
    if (attribute != EGL_DEVICE_EXT) {
        set_error(EGL_BAD_ATTRIBUTE);
        return 0;
    }
    *value = (intptr_t)&g_root;
    return 1;
}

/*
 * EGL_EXT_device_query's third function: the device's own extensions -- none (it is EAGL's sharegroup, no Direct3D or DRM
 * device). Chromium's WebView asks for it once it has the display's device, and called through nothing where there was
 * none (the iPad 2, 2026-12-19).
 */
static const char *e_QueryDeviceStringEXT(void *device, EGLint name)
{
    if (!device) {
        set_error(EGL_BAD_DEVICE_EXT);
        return NULL;
    }
    if (name == EGL_EXTENSIONS) return "";
    set_error(EGL_BAD_PARAMETER);
    return NULL;
}
static EGLBoolean e_QueryDeviceAttribEXT(void *device, EGLint attribute, intptr_t *value)
{
    if (attribute != EGL_D3D11_DEVICE_ANGLE) {
        set_error(EGL_BAD_ATTRIBUTE);
        return 0;
    }
    *value = (intptr_t)&g_root;
    return 1;
}

/* --------------------------------------------------------- configurations */

static EGLint renderable(void) { return EGL_OPENGL_ES_BIT | EGL_OPENGL_ES2_BIT | (g_api == kEAGLRenderingAPIOpenGLES3 ? EGL_OPENGL_ES3_BIT : 0); }

static bool attrib_of(const mgconfig *c, EGLint name, EGLint *value)
{
    switch (name) {
    case EGL_CONFIG_ID: *value = c->id; return true;
    case EGL_BUFFER_SIZE: *value = c->r + c->g + c->b + c->a; return true;
    case EGL_RED_SIZE: *value = c->r; return true;
    case EGL_GREEN_SIZE: *value = c->g; return true;
    case EGL_BLUE_SIZE: *value = c->b; return true;
    case EGL_ALPHA_SIZE: *value = c->a; return true;
    case EGL_DEPTH_SIZE: *value = c->depth; return true;
    case EGL_STENCIL_SIZE: *value = c->stencil; return true;
    case EGL_NATIVE_VISUAL_ID: *value = c->visual; return true;
    case EGL_SURFACE_TYPE: *value = EGL_WINDOW_BIT | EGL_PBUFFER_BIT; return true;
    case EGL_RENDERABLE_TYPE: case EGL_CONFORMANT: *value = renderable(); return true;
    case EGL_COLOR_BUFFER_TYPE: *value = EGL_RGB_BUFFER; return true;
    case EGL_CONFIG_CAVEAT: case EGL_TRANSPARENT_TYPE: *value = EGL_NONE; return true;
    case EGL_MAX_PBUFFER_WIDTH: case EGL_MAX_PBUFFER_HEIGHT: *value = 4096; return true;
    case EGL_MAX_PBUFFER_PIXELS: *value = 4096 * 4096; return true;
    case EGL_MIN_SWAP_INTERVAL: *value = 0; return true;
    case EGL_MAX_SWAP_INTERVAL: *value = 1; return true;
    case EGL_NATIVE_RENDERABLE: case EGL_RECORDABLE_ANDROID: case EGL_FRAMEBUFFER_TARGET_ANDROID: *value = 1; return true;
    case EGL_SAMPLES: case EGL_SAMPLE_BUFFERS: case EGL_LEVEL: case EGL_LUMINANCE_SIZE: case EGL_ALPHA_MASK_SIZE:
    case EGL_BIND_TO_TEXTURE_RGB: case EGL_BIND_TO_TEXTURE_RGBA: case EGL_NATIVE_VISUAL_TYPE: case EGL_TRANSPARENT_RED_VALUE:
    case EGL_TRANSPARENT_GREEN_VALUE: case EGL_TRANSPARENT_BLUE_VALUE: *value = 0; return true;
    }
    return false;
}

static EGLBoolean e_GetConfigAttrib(void *d, void *config, EGLint name, EGLint *value)
{
    const mgconfig *c = config_of(config);
    if (!c) {
        set_error(EGL_BAD_CONFIG);
        return 0;
    }
    if (!attrib_of(c, name, value)) {
        set_error(EGL_BAD_ATTRIBUTE);
        return 0;
    }
    return 1;
}

static EGLBoolean e_GetConfigs(void *d, void **configs, EGLint size, EGLint *count)
{
    int i, n = 0;
    if (!good_display(d)) {
        set_error(EGL_BAD_DISPLAY);
        return 0;
    }
    for (i = 0; i < NCONFIGS; i++) {
        if (configs && n < size) configs[n] = (void *)&g_configs[i];
        if (configs && n >= size) break;
        n++;
    }
    *count = n;
    return 1;
}

/* EGL's order: larger colour (of the components asked for) first, then smaller buffers, depth and stencil. */
static const EGLint *g_sort_attribs;

static int color_bits(const mgconfig *c, const EGLint *attribs)
{
    int bits = 0;
    bool r = false, g = false, b = false, a = false;
    for (; attribs && attribs[0] != EGL_NONE; attribs += 2) {
        if (attribs[1] == 0 || attribs[1] == EGL_DONT_CARE) continue;
        if (attribs[0] == EGL_RED_SIZE) r = true;
        if (attribs[0] == EGL_GREEN_SIZE) g = true;
        if (attribs[0] == EGL_BLUE_SIZE) b = true;
        if (attribs[0] == EGL_ALPHA_SIZE) a = true;
    }
    if (r) bits += c->r;
    if (g) bits += c->g;
    if (b) bits += c->b;
    if (a) bits += c->a;
    return bits;
}

static int by_egl_order(const void *x, const void *y)
{
    const mgconfig *a = *(const mgconfig *const *)x, *b = *(const mgconfig *const *)y;
    int ca = color_bits(a, g_sort_attribs), cb = color_bits(b, g_sort_attribs);
    if (ca != cb) return cb - ca;
    if (a->r + a->g + a->b + a->a != b->r + b->g + b->b + b->a) return (a->r + a->g + a->b + a->a) - (b->r + b->g + b->b + b->a);
    if (a->depth != b->depth) return a->depth - b->depth;
    if (a->stencil != b->stencil) return a->stencil - b->stencil;
    return a->id - b->id;
}

static EGLBoolean e_ChooseConfig(void *d, const EGLint *attribs, void **configs, EGLint size, EGLint *count)
{
    const mgconfig *found[NCONFIGS];
    const EGLint *a;
    int i, n = 0;
    if (!good_display(d)) {
        set_error(EGL_BAD_DISPLAY);
        return 0;
    }
    for (i = 0; i < NCONFIGS; i++) {
        const mgconfig *c = &g_configs[i];
        bool ok = true;
        for (a = attribs; a && a[0] != EGL_NONE && ok; a += 2) {
            EGLint have = 0, want = a[1];
            if (want == EGL_DONT_CARE) continue;
            switch (a[0]) {
            case EGL_RED_SIZE: case EGL_GREEN_SIZE: case EGL_BLUE_SIZE: case EGL_ALPHA_SIZE: case EGL_DEPTH_SIZE:
            case EGL_STENCIL_SIZE: case EGL_BUFFER_SIZE: case EGL_SAMPLES: case EGL_SAMPLE_BUFFERS:
            case EGL_LUMINANCE_SIZE: case EGL_ALPHA_MASK_SIZE:
                attrib_of(c, a[0], &have);
                ok = have >= want;
                break;
            case EGL_SURFACE_TYPE: case EGL_RENDERABLE_TYPE: case EGL_CONFORMANT:
                attrib_of(c, a[0], &have);
                ok = (have & want) == want;
                break;
            case EGL_CONFIG_ID: case EGL_NATIVE_VISUAL_ID:
                attrib_of(c, a[0], &have);
                ok = have == want;
                break;
            case EGL_CONFIG_CAVEAT: case EGL_TRANSPARENT_TYPE: case EGL_COLOR_BUFFER_TYPE:
                attrib_of(c, a[0], &have);
                ok = have == want;
                break;
            case EGL_BIND_TO_TEXTURE_RGB: case EGL_BIND_TO_TEXTURE_RGBA:
                ok = want == 0;
                break;
            default:
                /* (Android's RECORDABLE and FRAMEBUFFER_TARGET, and anything else: every configuration has it.) */
                break;
            }
        }
        if (ok) found[n++] = c;
    }
    if (!n) {
        /* (Said, a few times: what was asked that no configuration has -- Chromium's ANGLE found none on the iPad 2.) */
        static int said;
        if (said++ < 8) {
            NSMutableString *what = [NSMutableString string];
            for (a = attribs; a && a[0] != EGL_NONE; a += 2) [what appendFormat:@" 0x%x=0x%x", (unsigned)a[0], (unsigned)a[1]];
            MGLog(@"egl-eagl: eglChooseConfig: no configuration has%@", what);
        }
    }
    g_sort_attribs = attribs;
    pthread_mutex_lock(&g_lock);
    qsort(found, (size_t)n, sizeof(found[0]), by_egl_order);
    pthread_mutex_unlock(&g_lock);
    if (configs) {
        for (i = 0; i < n && i < size; i++) configs[i] = (void *)found[i];
        *count = n < size ? n : size;
    } else {
        *count = n;
    }
    return 1;
}

/* --------------------------------------------------------------- surfaces */

/* The depth and stencil renderbuffers of a configuration, in the sharegroup. Under g_lock, with the root context current. */
static void make_depth(mgsurface *s)
{
    const mgconfig *c = s->config;
    if (c->depth && c->stencil) {
        glGenRenderbuffers(1, &s->depth);
        glBindRenderbuffer(GL_RENDERBUFFER, s->depth);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8_OES, s->width, s->height);
        s->stencil = s->depth;
    } else if (c->depth) {
        glGenRenderbuffers(1, &s->depth);
        glBindRenderbuffer(GL_RENDERBUFFER, s->depth);
        glRenderbufferStorage(GL_RENDERBUFFER, c->depth > 16 ? GL_DEPTH_COMPONENT24_OES : GL_DEPTH_COMPONENT16, s->width, s->height);
    } else if (c->stencil) {
        glGenRenderbuffers(1, &s->stencil);
        glBindRenderbuffer(GL_RENDERBUFFER, s->stencil);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_STENCIL_INDEX8, s->width, s->height);
    }
}

static void *e_CreatePbufferSurface(void *d, void *config, const EGLint *attribs)
{
    const mgconfig *c = config_of(config);
    mgsurface *s;
    if (!good_display(d) || !g_initialized) {
        set_error(EGL_BAD_DISPLAY);
        return NULL;
    }
    if (!c) {
        set_error(EGL_BAD_CONFIG);
        return NULL;
    }
    s = (mgsurface *)calloc(1, sizeof(*s));
    s->config = c;
    s->width = s->height = 1;
    for (; attribs && attribs[0] != EGL_NONE; attribs += 2) {
        if (attribs[0] == EGL_WIDTH) s->width = attribs[1] > 0 ? attribs[1] : 1;
        if (attribs[0] == EGL_HEIGHT) s->height = attribs[1] > 0 ? attribs[1] : 1;
    }
    pthread_mutex_lock(&g_lock);
    with_root(^{
        GLint was;
        glGetIntegerv(GL_RENDERBUFFER_BINDING, &was);
        if (c->r == 8) {
            /* Its colour a texture, so that its picture can be shared (mgshare above). */
            GLint tex_was;
            glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex_was);
            glGenTextures(1, &s->texture);
            glBindTexture(GL_TEXTURE_2D, s->texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, c->a ? GL_RGBA : GL_RGB, s->width, s->height, 0, c->a ? GL_RGBA : GL_RGB, GL_UNSIGNED_BYTE, NULL);
            glBindTexture(GL_TEXTURE_2D, (GLuint)tex_was);
            s->share.magic = SHARE_MAGIC;
            s->share.texture = s->texture;
            s->share.width = s->width;
            s->share.height = s->height;
        } else {
            glGenRenderbuffers(1, &s->color);
            glBindRenderbuffer(GL_RENDERBUFFER, s->color);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_RGB565, s->width, s->height);
        }
        make_depth(s);
        glBindRenderbuffer(GL_RENDERBUFFER, (GLuint)was);
    });
    pthread_mutex_unlock(&g_lock);
    set_error(EGL_SUCCESS);
    return s;
}

/* The app's window: the shell's CAEAGLLayer, handed over as ANGLE would take a Direct3D texture. */
static void *e_CreatePbufferFromClientBuffer(void *d, EGLenum type, void *buffer, void *config, const EGLint *attribs)
{
    const mgconfig *c = config_of(config);
    __block mgsurface *s;
    __block bool ok = false;
    if (!good_display(d) || !g_initialized) {
        set_error(EGL_BAD_DISPLAY);
        return NULL;
    }
    if (!c) {
        set_error(EGL_BAD_CONFIG);
        return NULL;
    }
    if (type != EGL_D3D_TEXTURE_ANGLE || !buffer) {
        set_error(EGL_BAD_PARAMETER);
        return NULL;
    }
    s = (mgsurface *)calloc(1, sizeof(*s));
    s->config = c;
    s->layer = (void *)CFBridgingRetain((__bridge CAEAGLLayer *)buffer);
    pthread_mutex_lock(&g_lock);
    with_root(^{
        GLint was, w = 0, h = 0;
        glGetIntegerv(GL_RENDERBUFFER_BINDING, &was);
        glGenRenderbuffers(1, &s->color);
        glBindRenderbuffer(GL_RENDERBUFFER, s->color);
        ok = [g_root renderbufferStorage:GL_RENDERBUFFER fromDrawable:(__bridge CAEAGLLayer *)s->layer];
        glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH, &w);
        glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_HEIGHT, &h);
        s->width = w;
        s->height = h;
        if (ok && w > 0 && h > 0) make_depth(s);
        glBindRenderbuffer(GL_RENDERBUFFER, (GLuint)was);
    });
    pthread_mutex_unlock(&g_lock);
    if (!ok || s->width <= 0 || s->height <= 0) {
        MGLog(@"egl-eagl: the layer gave no storage for the window's colour (%dx%d)", s->width, s->height);
        CFBridgingRelease(s->layer);
        free(s);
        set_error(EGL_BAD_ALLOC);
        return NULL;
    }
    MGLog(@"egl-eagl: window surface %dx%d on the layer, configuration %d", s->width, s->height, c->id);
    set_error(EGL_SUCCESS);
    return s;
}

static void *e_CreateWindowSurface(void *d, void *config, void *window, const EGLint *attribs)
{
    /* The core makes window surfaces itself, of the shell's layer: nothing comes here with a window of its own. */
    set_error(EGL_BAD_NATIVE_WINDOW);
    return NULL;
}

/* Frees what a surface holds in the sharegroup. Under g_lock. Its framebuffers in contexts other than the current one stay. */
static void surface_free(mgsurface *s)
{
    with_root(^{
        if (s->color) glDeleteRenderbuffers(1, &s->color);
        if (s->texture) glDeleteTextures(1, &s->texture);
        if (s->depth) glDeleteRenderbuffers(1, &s->depth);
        if (s->stencil && s->stencil != s->depth) glDeleteRenderbuffers(1, &s->stencil);
    });
    if (s->layer) CFBridgingRelease(s->layer);
    free(s);
}

static EGLBoolean e_DestroySurface(void *d, void *surface)
{
    mgsurface *s = (mgsurface *)surface;
    if (!s) {
        set_error(EGL_BAD_SURFACE);
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    if (s->current) s->doomed = true;
    else surface_free(s);
    pthread_mutex_unlock(&g_lock);
    return 1;
}

static EGLBoolean e_QuerySurface(void *d, void *surface, EGLint name, EGLint *value)
{
    mgsurface *s = (mgsurface *)surface;
    if (!s) {
        set_error(EGL_BAD_SURFACE);
        return 0;
    }
    switch (name) {
    case EGL_WIDTH: *value = s->width; return 1;
    case EGL_HEIGHT: *value = s->height; return 1;
    case EGL_CONFIG_ID: *value = s->config->id; return 1;
    case EGL_RENDER_BUFFER: *value = EGL_BACK_BUFFER; return 1;
    case EGL_SWAP_BEHAVIOR: *value = EGL_BUFFER_DESTROYED; return 1;
    case EGL_MULTISAMPLE_RESOLVE: *value = EGL_MULTISAMPLE_RESOLVE_DEFAULT; return 1;
    case EGL_HORIZONTAL_RESOLUTION: case EGL_VERTICAL_RESOLUTION: case EGL_PIXEL_ASPECT_RATIO: *value = EGL_DONT_CARE; return 1;
    case EGL_TEXTURE_FORMAT: case EGL_TEXTURE_TARGET: *value = EGL_NO_TEXTURE; return 1;
    case EGL_LARGEST_PBUFFER: *value = 0; return 1;
    }
    set_error(EGL_BAD_ATTRIBUTE);
    return 0;
}

static EGLBoolean e_SurfaceAttrib(void *d, void *surface, EGLint name, EGLint value) { return 1; }
/*
 * A pbuffer bound to a texture: no surface here can be (its colour is a renderbuffer, and every configuration says
 * EGL_BIND_TO_TEXTURE_RGB(A) false), so EGL_BAD_MATCH, as EGL says for a surface whose EGL_TEXTURE_FORMAT is
 * EGL_NO_TEXTURE. Asked for at all: the ANGLE inside Chromium's WebView loads EGL 1.4's every function and gives up on
 * EGL where one is missing -- its GPU thread then aborted the process (Google's sign-in page on the iPad 2, 2026-12-19).
 */
static EGLBoolean e_BindTexImage(void *d, void *surface, EGLint buffer)
{
    set_error(surface ? EGL_BAD_MATCH : EGL_BAD_SURFACE);
    return 0;
}
static EGLBoolean e_ReleaseTexImage(void *d, void *surface, EGLint buffer)
{
    set_error(surface ? EGL_BAD_MATCH : EGL_BAD_SURFACE);
    return 0;
}
/* A pbuffer's shared picture (mgshare above), as ANGLE gives a Direct3D texture's shared handle. */
/*
 * EGL images of textures (EGL_KHR_image_base, EGL_KHR_gl_texture_2D_image, GL_OES_EGL_image). Chromium's WebView draws
 * on the graphics processor only where they are there (Chromium 128's gpu_info_collector: can_support_threaded_texture_mailbox,
 * else every frame through a bitmap of its own): it hands a texture made on one thread's context to another's through
 * one. EAGL has none, but every context here is in one sharegroup, where a texture's name is the same texture in all
 * of them. So an image is its texture's name, and glEGLImageTargetTexture2DOES makes the texture bound then a second
 * name of it: binding that name (glBindTexture, glFramebufferTexture2D) binds the image's texture, until the name is
 * deleted. A texture's storage given an image is that image's own, as EGL has it; what is written into it is in the
 * image's texture, which every context sees once the writer has flushed and the reader binds it again -- each bind
 * here is one.
 */
#define IMAGE_MAGIC 0x4d47494du        /* "MGIM" */
#define MAX_ALIASED 65536
typedef struct mgimage {
    uint32_t magic;
    GLuint texture;
} mgimage;
static GLuint *g_alias;                /* a texture name -> the image's texture it names (0: itself), names below MAX_ALIASED */
/*
 * An image's texture lives while any name of it does, as EGL keeps an image's storage while any of its siblings has it:
 * deleted by its maker (the core deletes it once the image is destroyed) while another name still binds it, it is only
 * marked, and deleted with that name's going. Chromium drew with a name whose image's texture was gone, and the SGX driver
 * ended the process in its draw (Google's sign-in, iPad 2).
 */
static uint16_t *g_alias_refs;         /* an image's texture -> how many names are aliases of it */
static uint8_t *g_alias_doomed;        /* deleted by its maker meanwhile */

static void alias_drop(GLuint target)
{
    if (!target || target >= MAX_ALIASED || !g_alias_refs) return;
    if (g_alias_refs[target]) g_alias_refs[target]--;
    if (!g_alias_refs[target] && g_alias_doomed[target]) {
        g_alias_doomed[target] = 0;
        glDeleteTextures(1, &target);
    }
}

static GLuint aliased(GLuint name) { return g_alias && name && name < MAX_ALIASED && g_alias[name] ? g_alias[name] : name; }

static void *e_CreateImageKHR(void *d, void *ctx, EGLenum target, void *buffer, const EGLint *attribs)
{
    const GLuint name = (GLuint)(uintptr_t)buffer;
    mgimage *im;
    if (!good_display(d)) {
        set_error(EGL_BAD_DISPLAY);
        return NULL;
    }
    if (target != EGL_GL_TEXTURE_2D_KHR || !name) {
        set_error(EGL_BAD_PARAMETER);
        return NULL;
    }
    for (; attribs && attribs[0] != EGL_NONE; attribs += 2)
        if (attribs[0] == EGL_GL_TEXTURE_LEVEL_KHR && attribs[1] != 0) {
            set_error(EGL_BAD_MATCH);
            return NULL;
        }
    im = (mgimage *)calloc(1, sizeof(*im));
    im->magic = IMAGE_MAGIC;
    im->texture = aliased(name);
    set_error(EGL_SUCCESS);
    return im;
}

static EGLBoolean e_DestroyImageKHR(void *d, void *image)
{
    mgimage *im = (mgimage *)image;
    if (!im || im->magic != IMAGE_MAGIC) {
        set_error(EGL_BAD_PARAMETER);
        return 0;
    }
    im->magic = 0;
    free(im);
    set_error(EGL_SUCCESS);
    return 1;
}

static void g_ActiveTexture(GLenum unit)
{
    mgcontext *c = me()->ctx;
    if (c) c->unit = unit;
    glActiveTexture(unit);
}

static void g_BindTexture(GLenum target, GLuint name)
{
    mgcontext *c = me()->ctx;
    if (target == GL_TEXTURE_2D && c) {
        const GLuint u = c->unit >= GL_TEXTURE0 ? c->unit - GL_TEXTURE0 : 0;
        if (u < 16) c->bound_2d[u] = name;
    }
    glBindTexture(target, target == GL_TEXTURE_2D ? aliased(name) : name);
}

static void g_EGLImageTargetTexture2DOES(GLenum target, void *image)
{
    static int said;
    mgcontext *c = me()->ctx;
    mgimage *im = (mgimage *)image;
    GLuint u, name;
    if (target != GL_TEXTURE_2D || !c || !im || im->magic != IMAGE_MAGIC) return;
    u = c->unit >= GL_TEXTURE0 ? c->unit - GL_TEXTURE0 : 0;
    name = u < 16 ? c->bound_2d[u] : 0;
    if (!name || name >= MAX_ALIASED || name == im->texture) return;
    pthread_mutex_lock(&g_lock);
    if (!g_alias) {
        g_alias_refs = (uint16_t *)calloc(MAX_ALIASED, sizeof(uint16_t));
        g_alias_doomed = (uint8_t *)calloc(MAX_ALIASED, 1);
        g_alias = g_alias_refs && g_alias_doomed ? (GLuint *)calloc(MAX_ALIASED, sizeof(GLuint)) : NULL;
    }
    if (g_alias) {
        if (g_alias[name]) alias_drop(g_alias[name]);
        g_alias[name] = im->texture;
        if (im->texture < MAX_ALIASED) g_alias_refs[im->texture]++;
    }
    pthread_mutex_unlock(&g_lock);
    if (!g_alias) return;
    glBindTexture(GL_TEXTURE_2D, im->texture);
    if (said++ < 3) MGLog(@"egl-eagl: texture %u is now the EGL image of texture %u (the sharegroup's)", name, im->texture);
}

static void g_DeleteTextures(GLsizei n, const GLuint *names)
{
    GLsizei i;
    GLuint own[64];
    GLsizei k = 0;
    /* A name that is an image's is let go of here (and the image's texture with it, where its maker deleted it and no other
       name has it); an image's texture that names still have is only marked. */
    if (g_alias) pthread_mutex_lock(&g_lock);
    for (i = 0; i < n; i++) {
        const GLuint t = names[i];
        if (g_alias && t && t < MAX_ALIASED) {
            if (g_alias[t]) {
                const GLuint target = g_alias[t];
                g_alias[t] = 0;
                alias_drop(target);
            }
            if (g_alias_refs[t]) {
                g_alias_doomed[t] = 1;
                continue;
            }
        }
        if (k == 64) {
            glDeleteTextures(k, own);
            k = 0;
        }
        own[k++] = t;
    }
    if (k) glDeleteTextures(k, own);
    if (g_alias) pthread_mutex_unlock(&g_lock);
}

static void g_FramebufferTexture2D(GLenum target, GLenum attachment, GLenum textarget, GLuint texture, GLint level)
{
    glFramebufferTexture2D(target, attachment, textarget, textarget == GL_TEXTURE_2D ? aliased(texture) : texture, level);
}

/* OpenGL ES's extensions with GL_OES_EGL_image (above), once. */
static const GLubyte *g_GetString(GLenum name)
{
    static char *with;
    const GLubyte *s = glGetString(name);
    if (name != GL_EXTENSIONS || !s) return s;
    if (strstr((const char *)s, "GL_OES_EGL_image ")) return s;
    pthread_mutex_lock(&g_lock);
    if (!with) {
        with = (char *)malloc(strlen((const char *)s) + 32);
        if (with) {
            strcpy(with, (const char *)s);
            strcat(with, " GL_OES_EGL_image");
        }
    }
    pthread_mutex_unlock(&g_lock);
    return with ? (const GLubyte *)with : s;
}

static EGLBoolean e_QuerySurfacePointerANGLE(void *d, void *surface, EGLint name, void **value)
{
    mgsurface *s = (mgsurface *)surface;
    if (!s) {
        set_error(EGL_BAD_SURFACE);
        return 0;
    }
    if (name != EGL_D3D_TEXTURE_2D_SHARE_HANDLE_ANGLE || !s->texture) {
        set_error(EGL_BAD_PARAMETER);
        return 0;
    }
    *value = &s->share;
    set_error(EGL_SUCCESS);
    return 1;
}

/* --------------------------------------------------------------- contexts */

/*
 * A context's first draw, made as it is made: a triangle with an element buffer into a framebuffer of 4x4. The SGX driver
 * takes memory of its own for a context at its first draw, and where the process's addresses are nearly gone then it reads
 * through a null pointer instead (IMGSGX543GLDriver+0x7970): Chromium's WebView's contexts drew first long after they
 * were made, when the page had taken the addresses (Google's sign-in, iPad 2). Made current on this thread for it, and
 * what was current put back.
 */
static void warm(EAGLContext *ctx)
{
    static const char *vs = "attribute vec2 p; void main() { gl_Position = vec4(p, 0.0, 1.0); }";
    static const char *fs = "precision mediump float; void main() { gl_FragColor = vec4(0.0); }";
    static const GLfloat v[] = { -1, -1, 1, -1, 0, 1 };
    static const GLushort ix[] = { 0, 1, 2 };
    EAGLContext *was = [EAGLContext currentContext];
    GLuint rb = 0, fbo = 0, vbo = 0, ibo = 0, prog, s1, s2;
    if (![EAGLContext setCurrentContext:ctx]) return;
    glGenRenderbuffers(1, &rb);
    glBindRenderbuffer(GL_RENDERBUFFER, rb);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8_OES, 4, 4);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, rb);
    s1 = glCreateShader(GL_VERTEX_SHADER);
    glShaderSource(s1, 1, &vs, NULL);
    glCompileShader(s1);
    s2 = glCreateShader(GL_FRAGMENT_SHADER);
    glShaderSource(s2, 1, &fs, NULL);
    glCompileShader(s2);
    prog = glCreateProgram();
    glAttachShader(prog, s1);
    glAttachShader(prog, s2);
    glBindAttribLocation(prog, 0, "p");
    glLinkProgram(prog);
    glUseProgram(prog);
    glGenBuffers(1, &vbo);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(v), v, GL_STATIC_DRAW);
    glGenBuffers(1, &ibo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, sizeof(ix), ix, GL_STATIC_DRAW);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, 0);
    glEnableVertexAttribArray(0);
    glViewport(0, 0, 4, 4);
    glClearColor(0, 0, 0, 0);
    glClear(GL_COLOR_BUFFER_BIT);
    glDrawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0);
    glFinish();
    glDisableVertexAttribArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    glDeleteBuffers(1, &vbo);
    glDeleteBuffers(1, &ibo);
    glUseProgram(0);
    glDeleteProgram(prog);
    glDeleteShader(s1);
    glDeleteShader(s2);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &fbo);
    glDeleteRenderbuffers(1, &rb);
    glViewport(0, 0, 0, 0);
    [EAGLContext setCurrentContext:was];
}

static void *e_CreateContext(void *d, void *config, void *share, const EGLint *attribs)
{
    mgcontext *c;
    EAGLContext *eagl;
    EGLint version = 1;
    if (!good_display(d) || !g_initialized) {
        set_error(EGL_BAD_DISPLAY);
        return NULL;
    }
    for (; attribs && attribs[0] != EGL_NONE; attribs += 2)
        if (attribs[0] == EGL_CONTEXT_CLIENT_VERSION) version = attribs[1];
    if (version == 3 && g_api != kEAGLRenderingAPIOpenGLES3) {
        set_error(EGL_BAD_CONFIG);
        return NULL;
    }
    eagl = [[EAGLContext alloc] initWithAPI:g_api sharegroup:g_root.sharegroup];
    if (!eagl) {
        set_error(EGL_BAD_ALLOC);
        return NULL;
    }
    warm(eagl);
    mg_darwin_malloc_pack_more();
    c = (mgcontext *)calloc(1, sizeof(*c));
    c->eagl = (void *)CFBridgingRetain(eagl);
    c->version = version;
    c->config = config_of(config);
    set_error(EGL_SUCCESS);
    return c;
}

/* The framebuffer a surface has in a context, made with the surface's renderbuffers the first time. The context is current. Under g_lock. */
static GLuint fbo_in(mgsurface *s, mgcontext *c)
{
    int i, free_slot = -1;
    GLuint fbo = 0;
    GLint was;
    for (i = 0; i < MAX_FBOS; i++) {
        if (s->fbos[i].ctx == c) return s->fbos[i].fbo;
        if (!s->fbos[i].ctx && free_slot < 0) free_slot = i;
    }
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &was);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    if (s->texture) glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, s->texture, 0);
    else glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, s->color);
    if (s->depth) glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, s->depth);
    if (s->stencil) glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, s->stencil);
    {
        GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        MGLog(@"egl-eagl: framebuffer %u of a %dx%d surface in context %p: %s (0x%x), colour %u depth %u stencil %u", fbo, s->width, s->height,
              (void *)c, st == GL_FRAMEBUFFER_COMPLETE ? "complete" : "NOT COMPLETE", st, s->texture ? s->texture : s->color, s->depth, s->stencil);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)was);
    if (free_slot >= 0) {
        s->fbos[free_slot].ctx = c;
        s->fbos[free_slot].fbo = fbo;
    }
    return fbo;
}

/* The current context's framebuffer for what Android calls 0 (its draw or its read surface); 0 when it has none. */
static GLuint default_fbo(bool read)
{
    mgcontext *c = me()->ctx;
    mgsurface *s;
    GLuint fbo = 0;
    if (!c) return 0;
    s = read ? c->read : c->draw;
    if (!s) return 0;
    pthread_mutex_lock(&g_lock);
    fbo = fbo_in(s, c);
    pthread_mutex_unlock(&g_lock);
    return fbo;
}

static void context_free(mgcontext *c)
{
    CFBridgingRelease(c->eagl);
    free(c);
}

static void release_current(mgcontext *c)
{
    mgsurface *draw = c->draw, *read = c->read;
    c->current = 0;
    if (draw) {
        draw->current--;
        if (draw->doomed && !draw->current) surface_free(draw);
    }
    if (read && read != draw) {
        read->current--;
        if (read->doomed && !read->current) surface_free(read);
    }
    c->draw = c->read = NULL;
    if (c->doomed) context_free(c);
}

static EGLBoolean e_MakeCurrent(void *d, void *draw, void *read, void *context)
{
    thread_state *t = me();
    mgcontext *c = (mgcontext *)context, *old = t->ctx;
    mgsurface *ds = (mgsurface *)draw, *rs = (mgsurface *)read;
    if (c && c->current && c != old) {
        set_error(EGL_BAD_ACCESS);
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    if (old) {
        /* What the old context draws is finished before another thread may take it. */
        glFlush();
        release_current(old);
    }
    t->ctx = NULL;
    if (!c) {
        [EAGLContext setCurrentContext:nil];
        pthread_mutex_unlock(&g_lock);
        set_error(EGL_SUCCESS);
        return 1;
    }
    if (![EAGLContext setCurrentContext:(__bridge EAGLContext *)c->eagl]) {
        pthread_mutex_unlock(&g_lock);
        set_error(EGL_BAD_CONTEXT);
        return 0;
    }
    c->current = 1;
    c->draw = ds;
    c->read = rs ? rs : ds;
    if (ds) ds->current++;
    if (c->read && c->read != ds) c->read->current++;
    t->ctx = c;
    if (ds) {
        GLuint fbo = fbo_in(ds, c);
        /* Framebuffer 0, as the app sees it, is now this surface: bound unless the app has a framebuffer of its own bound. */
        if (!c->app_draw) glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        if (!c->viewport_set) {
            c->viewport_set = true;
            glViewport(0, 0, ds->width, ds->height);
            glScissor(0, 0, ds->width, ds->height);
        }
    }
    pthread_mutex_unlock(&g_lock);
    set_error(EGL_SUCCESS);
    return 1;
}

static EGLBoolean e_DestroyContext(void *d, void *context)
{
    mgcontext *c = (mgcontext *)context;
    if (!c) {
        set_error(EGL_BAD_CONTEXT);
        return 0;
    }
    pthread_mutex_lock(&g_lock);
    if (c->current) c->doomed = true;
    else context_free(c);
    pthread_mutex_unlock(&g_lock);
    return 1;
}

static EGLBoolean e_QueryContext(void *d, void *context, EGLint name, EGLint *value)
{
    mgcontext *c = (mgcontext *)context;
    if (!c) {
        set_error(EGL_BAD_CONTEXT);
        return 0;
    }
    switch (name) {
    case EGL_CONTEXT_CLIENT_VERSION: *value = c->version; return 1;
    case EGL_CONFIG_ID: *value = c->config ? c->config->id : 0; return 1;
    case EGL_CONTEXT_CLIENT_TYPE: *value = EGL_OPENGL_ES_API; return 1;
    case EGL_RENDER_BUFFER: *value = EGL_BACK_BUFFER; return 1;
    }
    set_error(EGL_BAD_ATTRIBUTE);
    return 0;
}

static void *e_GetCurrentContext(void) { return me()->ctx; }

static void *e_GetCurrentSurface(EGLint which)
{
    mgcontext *c = me()->ctx;
    if (!c) return NULL;
    return which == EGL_READ ? c->read : c->draw;
}

static void *e_GetCurrentDisplay(void) { return me()->ctx ? &g_display_token : NULL; }

/* A pbuffer has nothing to show; the app's window is shown by the core through the shell (MGEGLPresent). */
static EGLBoolean e_SwapBuffers(void *d, void *surface)
{
    glFlush();
    return 1;
}

static EGLBoolean e_SwapInterval(void *d, EGLint interval) { return 1; }
static EGLBoolean e_BindAPI(EGLenum api) { return api == EGL_OPENGL_ES_API; }
static EGLenum e_QueryAPI(void) { return EGL_OPENGL_ES_API; }
static EGLBoolean e_WaitClient(void)
{
    if (me()->ctx) glFinish();
    return 1;
}
static EGLBoolean e_WaitNative(EGLint engine) { return 1; }
static EGLBoolean e_ReleaseThread(void) { return e_MakeCurrent(&g_display_token, NULL, NULL, NULL); }

/* ---------------------------------------------------------- fence syncs (GL_APPLE_sync) */

typedef struct mgsync {
    GLsync sync;
} mgsync;

static void *e_CreateSyncKHR(void *d, EGLenum type, const EGLint *attribs)
{
    mgsync *s;
    if (type != EGL_SYNC_FENCE_KHR || !me()->ctx) {
        set_error(EGL_BAD_MATCH);
        return NULL;
    }
    s = (mgsync *)calloc(1, sizeof(*s));
    s->sync = glFenceSyncAPPLE(GL_SYNC_GPU_COMMANDS_COMPLETE_APPLE, 0);
    glFlush();
    return s;
}

static EGLBoolean e_DestroySyncKHR(void *d, void *sync)
{
    mgsync *s = (mgsync *)sync;
    if (!s) return 0;
    if (me()->ctx) glDeleteSyncAPPLE(s->sync);
    free(s);
    return 1;
}

/*
 * Its timeout is 64 bits. The core, built to AAPCS, passes the display, the sync and the flags in r0-r2 and the timeout at
 * the 8-aligned top of the stack, leaving r3 empty; declared with that word in r3 and the timeout as two 32-bit halves,
 * this function takes them where they are by iOS's convention too.
 */
static EGLint e_ClientWaitSyncKHR(void *d, void *sync, EGLint flags, uint32_t r3_unused, uint32_t timeout_lo, uint32_t timeout_hi)
{
    mgsync *s = (mgsync *)sync;
    uint64_t timeout = ((uint64_t)timeout_hi << 32) | timeout_lo;
    GLenum r;
    if (!s || !me()->ctx) return 0;
    r = glClientWaitSyncAPPLE(s->sync, (flags & EGL_SYNC_FLUSH_COMMANDS_BIT_KHR) ? GL_SYNC_FLUSH_COMMANDS_BIT_APPLE : 0,
                              timeout == UINT64_MAX ? GL_TIMEOUT_IGNORED_APPLE : timeout);
    return r == GL_TIMEOUT_EXPIRED_APPLE ? EGL_TIMEOUT_EXPIRED_KHR : r == GL_WAIT_FAILED_APPLE ? 0 : EGL_CONDITION_SATISFIED_KHR;
}

static EGLint e_WaitSyncKHR(void *d, void *sync, EGLint flags)
{
    mgsync *s = (mgsync *)sync;
    if (!s || !me()->ctx) return 0;
    glWaitSyncAPPLE(s->sync, 0, GL_TIMEOUT_IGNORED_APPLE);
    return 1;
}

static EGLBoolean e_GetSyncAttribKHR(void *d, void *sync, EGLint name, EGLint *value)
{
    mgsync *s = (mgsync *)sync;
    if (!s) return 0;
    switch (name) {
    case EGL_SYNC_TYPE_KHR: *value = EGL_SYNC_FENCE_KHR; return 1;
    case EGL_SYNC_CONDITION_KHR: *value = EGL_SYNC_PRIOR_COMMANDS_COMPLETE_KHR; return 1;
    case EGL_SYNC_STATUS_KHR: {
        GLint v = 0;
        if (me()->ctx) glGetSyncivAPPLE(s->sync, GL_SYNC_STATUS_APPLE, 1, NULL, &v);
        *value = v == GL_SIGNALED_APPLE ? EGL_SIGNALED_KHR : EGL_UNSIGNALED_KHR;
        return 1;
    }
    }
    set_error(EGL_BAD_ATTRIBUTE);
    return 0;
}

/* ------------------------------------------------- the default framebuffer */

static void g_BindFramebuffer(GLenum target, GLuint fb)
{
    mgcontext *c = me()->ctx;
    if (c) {
        if (target == GL_FRAMEBUFFER || target == GL_DRAW_FRAMEBUFFER_) c->app_draw = fb;
        if (target == GL_FRAMEBUFFER || target == GL_READ_FRAMEBUFFER_) c->app_read = fb;
    }
    if (!fb) fb = default_fbo(target == GL_READ_FRAMEBUFFER_);
    glBindFramebuffer(target, fb);
}

/* Which framebuffer is bound, as the app sees it: its own, or 0 for the surface's. */
static bool binding_query(GLenum pname, GLint *out)
{
    mgcontext *c = me()->ctx;
    if (!c) return false;
    if (pname == GL_FRAMEBUFFER_BINDING || pname == GL_DRAW_FRAMEBUFFER_BINDING_) {
        *out = (GLint)c->app_draw;
        return true;
    }
    if (pname == GL_READ_FRAMEBUFFER_BINDING_) {
        *out = (GLint)c->app_read;
        return true;
    }
    return false;
}

static void g_GetIntegerv(GLenum pname, GLint *v)
{
    if (!binding_query(pname, v)) glGetIntegerv(pname, v);
}

static void g_GetBooleanv(GLenum pname, GLboolean *v)
{
    GLint i;
    if (binding_query(pname, &i)) *v = i != 0;
    else glGetBooleanv(pname, v);
}

static void g_GetFloatv(GLenum pname, GLfloat *v)
{
    GLint i;
    if (binding_query(pname, &i)) *v = (GLfloat)i;
    else glGetFloatv(pname, v);
}

static void g_DeleteFramebuffers(GLsizei n, const GLuint *fbs)
{
    mgcontext *c = me()->ctx;
    GLsizei i;
    if (c) {
        for (i = 0; i < n; i++) {
            /* Deleting what is bound binds 0, which is the surface's. */
            if (fbs[i] && fbs[i] == c->app_draw) {
                c->app_draw = 0;
                glBindFramebuffer(GL_FRAMEBUFFER, default_fbo(false));
            }
            if (fbs[i] && fbs[i] == c->app_read) c->app_read = 0;
        }
    }
    glDeleteFramebuffers(n, fbs);
}

/* Android names the default framebuffer's buffers GL_COLOR_EXT, GL_DEPTH_EXT, GL_STENCIL_EXT; a framebuffer object's are attachments. */
static GLenum attachment_of(GLenum a)
{
    switch (a) {
    case GL_COLOR_: case GL_BACK_: return GL_COLOR_ATTACHMENT0;
    case GL_DEPTH_: return GL_DEPTH_ATTACHMENT;
    case GL_STENCIL_: return GL_STENCIL_ATTACHMENT;
    }
    return a;
}

static GLenum *translated(GLsizei n, const GLenum *in, GLenum *small)
{
    GLenum *out = n <= 8 ? small : (GLenum *)malloc(sizeof(GLenum) * (size_t)n);
    GLsizei i;
    for (i = 0; i < n; i++) out[i] = attachment_of(in[i]);
    return out;
}

static void g_DiscardFramebufferEXT(GLenum target, GLsizei n, const GLenum *attachments)
{
    mgcontext *c = me()->ctx;
    GLenum small[8], *a;
    if (!c || c->app_draw) {
        glDiscardFramebufferEXT(target, n, attachments);
        return;
    }
    a = translated(n, attachments, small);
    glDiscardFramebufferEXT(target, n, a);
    if (a != small) free(a);
}

typedef void (*fn_invalidate)(GLenum, GLsizei, const GLenum *);
typedef void (*fn_invalidate_sub)(GLenum, GLsizei, const GLenum *, GLint, GLint, GLsizei, GLsizei);
typedef void (*fn_buffers)(GLsizei, const GLenum *);
typedef void (*fn_buffer)(GLenum);

static void g_InvalidateFramebuffer(GLenum target, GLsizei n, const GLenum *attachments)
{
    static fn_invalidate real;
    mgcontext *c = me()->ctx;
    GLenum small[8], *a;
    if (!real) real = (fn_invalidate)dlsym(RTLD_DEFAULT, "glInvalidateFramebuffer");
    if (!real) return;
    if (!c || (target == GL_READ_FRAMEBUFFER_ ? c->app_read : c->app_draw)) {
        real(target, n, attachments);
        return;
    }
    a = translated(n, attachments, small);
    real(target, n, a);
    if (a != small) free(a);
}

static void g_InvalidateSubFramebuffer(GLenum target, GLsizei n, const GLenum *attachments, GLint x, GLint y, GLsizei w, GLsizei h)
{
    static fn_invalidate_sub real;
    mgcontext *c = me()->ctx;
    GLenum small[8], *a;
    if (!real) real = (fn_invalidate_sub)dlsym(RTLD_DEFAULT, "glInvalidateSubFramebuffer");
    if (!real) return;
    if (!c || (target == GL_READ_FRAMEBUFFER_ ? c->app_read : c->app_draw)) {
        real(target, n, attachments, x, y, w, h);
        return;
    }
    a = translated(n, attachments, small);
    real(target, n, a, x, y, w, h);
    if (a != small) free(a);
}

static void g_DrawBuffers(GLsizei n, const GLenum *bufs)
{
    static fn_buffers real;
    mgcontext *c = me()->ctx;
    GLenum small[8], *a;
    if (!real) real = (fn_buffers)dlsym(RTLD_DEFAULT, "glDrawBuffers");
    if (!real) return;
    if (!c || c->app_draw) {
        real(n, bufs);
        return;
    }
    a = translated(n, bufs, small);
    real(n, a);
    if (a != small) free(a);
}

static void g_ReadBuffer(GLenum buf)
{
    static fn_buffer real;
    mgcontext *c = me()->ctx;
    if (!real) real = (fn_buffer)dlsym(RTLD_DEFAULT, "glReadBuffer");
    if (!real) return;
    real(c && !c->app_read ? attachment_of(buf) : buf);
}

static void g_GetFramebufferAttachmentParameteriv(GLenum target, GLenum attachment, GLenum pname, GLint *v)
{
    mgcontext *c = me()->ctx;
    if (c && !(target == GL_READ_FRAMEBUFFER_ ? c->app_read : c->app_draw)) attachment = attachment_of(attachment);
    glGetFramebufferAttachmentParameteriv(target, attachment, pname, v);
}

/* ------------------------------------------------------------- the window */

void MGEGLPresent(CAEAGLLayer *layer)
{
    mgcontext *c = me()->ctx;
    mgsurface *s;
    GLint was;
    if (!c) return;
    s = c->draw;
    if (!s || s->layer != (__bridge void *)layer) {
        if (c->read && c->read->layer == (__bridge void *)layer) s = c->read;
        else return;
    }
    {
        /*
         * Shown by the context that took the layer's storage (renderbufferStorage:fromDrawable:, the sharegroup's own, in
         * with_root): the drawable belongs to it. What the app's context drew is flushed first, so that the other context
         * sees it.
         */
        static int said;
        __block BOOL shown = NO;
        glFlush();
        pthread_mutex_lock(&g_lock);
        with_root(^{
            glBindRenderbuffer(GL_RENDERBUFFER, s->color);
            shown = [g_root presentRenderbuffer:GL_RENDERBUFFER];
        });
        pthread_mutex_unlock(&g_lock);
        /*
         * The app draws on a thread of its own, which has no run loop: Core Animation's implicit transaction that the
         * present opened there is committed only when told to. Without this the frames never reached the screen, the
         * layer's three drawables were never given back, and from the fourth frame on each draw waited a second for one
         * (seen on an iPad 2: 9 ms a frame for three frames, then 1003 ms).
         */
        [CATransaction flush];
        if (!shown && said++ < 5) MGLog(@"egl-eagl: presentRenderbuffer refused the frame");
    }
    (void)was;
}

/* --------------------------------------------- pictures on the graphics processor */

BOOL MGEGLCopyShared(const void *handle, unsigned *texture, int *width, int *height)
{
    const mgshare *src = (const mgshare *)handle;
    __block BOOL ok = NO;
    if (!src || src->magic != SHARE_MAGIC || !src->texture || !g_initialized) return NO;
    pthread_mutex_lock(&g_lock);
    with_root(^{
        static GLuint fbo;
        static int said;
        GLint fb_was = 0, tex_was = 0;
        GLenum e = GL_NO_ERROR, st = 0;
        int n;
        /* (Errors the root context was left with by others first taken away: the copy's own are what decides.) */
        for (n = 0; n < 16 && glGetError() != GL_NO_ERROR; n++) {}
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fb_was);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex_was);
        if (!*texture || *width != src->width || *height != src->height) {
            if (!*texture) glGenTextures(1, (GLuint *)texture);
            glBindTexture(GL_TEXTURE_2D, *texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, src->width, src->height, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
            *width = src->width;
            *height = src->height;
        }
        /* (The root context's own framebuffer, made once: the source as its colour, read by the copy.) */
        if (!fbo) glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, src->texture, 0);
        if ((st = glCheckFramebufferStatus(GL_FRAMEBUFFER)) == GL_FRAMEBUFFER_COMPLETE) {
            glBindTexture(GL_TEXTURE_2D, *texture);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, src->width, src->height);
            e = glGetError();
            ok = e == GL_NO_ERROR;
        }
        if (!ok && said++ < 5)
            MGLog(@"egl-eagl: a shared picture of %dx%d (texture %u) not copied into texture %u: framebuffer status 0x%x, error 0x%x", src->width,
                  src->height, src->texture, *texture, st, e);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)fb_was);
        glBindTexture(GL_TEXTURE_2D, (GLuint)tex_was);
    });
    pthread_mutex_unlock(&g_lock);
    return ok;
}

void MGEGLDeleteTexture(unsigned texture)
{
    if (!texture || !g_initialized) return;
    pthread_mutex_lock(&g_lock);
    with_root(^{
        GLuint t = texture;
        glDeleteTextures(1, &t);
    });
    pthread_mutex_unlock(&g_lock);
}

/* The compositor's own: a context of the sharegroup on the main thread, its layer's storage and framebuffer, a program. */
static struct {
    EAGLContext *ctx;
    void *layer;
    GLuint rb, fbo, program;
    GLint rb_w, rb_h, pos, uv, sampler, alpha;
} C;

static GLuint comp_shader(GLenum type, const char *text)
{
    GLuint sh = glCreateShader(type);
    GLint ok = 0;
    glShaderSource(sh, 1, &text, NULL);
    glCompileShader(sh);
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512] = "";
        glGetShaderInfoLog(sh, sizeof(log), NULL, log);
        MGLog(@"egl-eagl: the compositor's shader did not compile: %s", log);
    }
    return sh;
}

static BOOL comp_ready(CAEAGLLayer *layer)
{
    if (!C.ctx) {
        if (!g_initialized) return NO;
        C.ctx = [[EAGLContext alloc] initWithAPI:g_api sharegroup:g_root.sharegroup];
        if (!C.ctx) return NO;
        warm(C.ctx);
        mg_darwin_malloc_pack_more();
    }
    [EAGLContext setCurrentContext:C.ctx];
    if (!C.program) {
        static const char *vs = "attribute vec2 pos; attribute vec2 uv; varying vec2 v; void main() { gl_Position = vec4(pos, 0.0, 1.0); v = uv; }";
        static const char *fs = "precision mediump float; varying vec2 v; uniform sampler2D t; uniform float a; void main() { gl_FragColor = texture2D(t, v) * a; }";
        GLint ok = 0;
        C.program = glCreateProgram();
        glAttachShader(C.program, comp_shader(GL_VERTEX_SHADER, vs));
        glAttachShader(C.program, comp_shader(GL_FRAGMENT_SHADER, fs));
        glLinkProgram(C.program);
        glGetProgramiv(C.program, GL_LINK_STATUS, &ok);
        if (!ok) MGLog(@"egl-eagl: the compositor's program did not link");
        C.pos = glGetAttribLocation(C.program, "pos");
        C.uv = glGetAttribLocation(C.program, "uv");
        C.sampler = glGetUniformLocation(C.program, "t");
        C.alpha = glGetUniformLocation(C.program, "a");
    }
    {
        /* The layer's storage, again where the layer or its size changed. */
        const CGSize size = layer.bounds.size;
        const GLint w = (GLint)lround(size.width * layer.contentsScale), h = (GLint)lround(size.height * layer.contentsScale);
        if (C.layer != (__bridge void *)layer || w != C.rb_w || h != C.rb_h) {
            if (!C.rb) glGenRenderbuffers(1, &C.rb);
            if (!C.fbo) glGenFramebuffers(1, &C.fbo);
            glBindRenderbuffer(GL_RENDERBUFFER, C.rb);
            if (![C.ctx renderbufferStorage:GL_RENDERBUFFER fromDrawable:layer]) {
                MGLog(@"egl-eagl: the compositor's layer gave no storage");
                return NO;
            }
            glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH, &C.rb_w);
            glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_HEIGHT, &C.rb_h);
            glBindFramebuffer(GL_FRAMEBUFFER, C.fbo);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, C.rb);
            C.layer = (__bridge void *)layer;
            MGLog(@"egl-eagl: the compositor draws pictures on the graphics processor into a layer of %dx%d", (int)C.rb_w, (int)C.rb_h);
        }
    }
    glBindFramebuffer(GL_FRAMEBUFFER, C.fbo);
    return C.rb_w > 0 && C.rb_h > 0;
}

static CGImageRef compose(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h, BOOL read);

void MGEGLComposeQuads(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h)
{
    compose(layer, quads, n, window_w, window_h, NO);
}

void MGEGLWarmCompositor(CAEAGLLayer *layer)
{
    EAGLContext *was = [EAGLContext currentContext];
    if (layer && !C.ctx) comp_ready(layer);
    [EAGLContext setCurrentContext:was];
}

CGImageRef MGEGLComposeQuadsImage(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h)
{
    return compose(layer, quads, n, window_w, window_h, YES);
}

/* Pixels read from the framebuffer bound, w x h, as an image: RGBA premultiplied, the rows turned upright where asked. */
static CGImageRef read_image(GLint w, GLint h, BOOL upright)
{
    const size_t row = (size_t)w * 4;
    uint8_t *px = (uint8_t *)malloc(row * (size_t)h);
    CGColorSpaceRef rgb;
    CGDataProviderRef dp;
    CGImageRef img;
    NSData *data;
    if (!px) return NULL;
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px);
    if (upright) {
        uint8_t *tmp = (uint8_t *)malloc(row);
        GLint y;
        if (tmp)
            for (y = 0; y < h / 2; y++) {
                memcpy(tmp, px + row * y, row);
                memcpy(px + row * y, px + row * (h - 1 - y), row);
                memcpy(px + row * (h - 1 - y), tmp, row);
            }
        free(tmp);
    }
    data = [NSData dataWithBytesNoCopy:px length:row * (size_t)h freeWhenDone:YES];
    dp = CGDataProviderCreateWithCFData((__bridge CFDataRef)data);
    rgb = CGColorSpaceCreateDeviceRGB();
    img = CGImageCreate((size_t)w, (size_t)h, 8, 32, row, rgb, kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big, dp, NULL, false,
                        kCGRenderingIntentDefault);
    CGColorSpaceRelease(rgb);
    CGDataProviderRelease(dp);
    return img;
}

CGImageRef MGEGLTextureImage(unsigned texture, int width, int height)
{
    __block CGImageRef img = NULL;
    if (!texture || width <= 0 || height <= 0 || !g_initialized) return NULL;
    pthread_mutex_lock(&g_lock);
    with_root(^{
        static GLuint fbo;
        GLint fb_was = 0;
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fb_was);
        if (!fbo) glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) img = read_image(width, height, NO);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)fb_was);
    });
    pthread_mutex_unlock(&g_lock);
    return img;
}

static CGImageRef compose(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h, BOOL read)
{
    EAGLContext *was = [EAGLContext currentContext];
    CGImageRef img = NULL;
    int i;
    if (!layer || window_w <= 0 || window_h <= 0) return NULL;
    if (!comp_ready(layer)) {
        [EAGLContext setCurrentContext:was];
        return NULL;
    }
    glViewport(0, 0, C.rb_w, C.rb_h);
    glDisable(GL_SCISSOR_TEST);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    glUseProgram(C.program);
    glUniform1i(C.sampler, 0);
    glActiveTexture(GL_TEXTURE0);
    glEnable(GL_SCISSOR_TEST);
    for (i = 0; i < n; i++) {
        const MGEGLQuad *q = &quads[i];
        const float sx = (float)C.rb_w / window_w, sy = (float)C.rb_h / window_h;
        /* The quad in the layer's normalized coordinates (y up); the texture's bottom row at the quad's bottom. */
        const float x0 = q->x / window_w * 2 - 1, x1 = (q->x + q->w) / window_w * 2 - 1;
        const float y0 = 1 - (q->y + q->h) / window_h * 2, y1 = 1 - q->y / window_h * 2;
        const GLfloat pos[] = { x0, y0, x1, y0, x0, y1, x1, y1 };
        static const GLfloat uv[] = { 0, 0, 1, 0, 0, 1, 1, 1 };
        GLint cx = (GLint)floorf(q->clip_x * sx), cy = (GLint)floorf((window_h - q->clip_y - q->clip_h) * sy);
        GLint cw = (GLint)ceilf(q->clip_w * sx), ch = (GLint)ceilf(q->clip_h * sy);
        if (!q->texture || q->w <= 0 || q->h <= 0 || cw <= 0 || ch <= 0) continue;
        glScissor(cx, cy, cw, ch);
        glBindTexture(GL_TEXTURE_2D, q->texture);
        glUniform1f(C.alpha, q->alpha);
        glVertexAttribPointer((GLuint)C.pos, 2, GL_FLOAT, GL_FALSE, 0, pos);
        glVertexAttribPointer((GLuint)C.uv, 2, GL_FLOAT, GL_FALSE, 0, uv);
        glEnableVertexAttribArray((GLuint)C.pos);
        glEnableVertexAttribArray((GLuint)C.uv);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }
    glDisable(GL_SCISSOR_TEST);
    if (read) img = read_image(C.rb_w, C.rb_h, YES);
    glBindRenderbuffer(GL_RENDERBUFFER, C.rb);
    [C.ctx presentRenderbuffer:GL_RENDERBUFFER];
    [EAGLContext setCurrentContext:was];
    return img;
}

BOOL MGEGLCapture(CAEAGLLayer *layer, NSString *path)
{
    mgcontext *c = me()->ctx;
    mgsurface *s;
    GLint was = 0, align = 4;
    NSMutableData *px;
    CGColorSpaceRef rgb;
    CGContextRef bmp;
    CGImageRef img;
    NSData *png;
    int w, h, y;
    if (!c || !(s = c->draw) || s->layer != (__bridge void *)layer) return NO;
    w = s->width;
    h = s->height;
    px = [NSMutableData dataWithLength:(NSUInteger)(w * h * 4)];
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &was);
    glGetIntegerv(GL_PACK_ALIGNMENT, &align);
    {
        GLfloat clear[4] = { 0 };
        GLint vp[4] = { 0 };
        glGetFloatv(GL_COLOR_CLEAR_VALUE, clear);
        glGetIntegerv(GL_VIEWPORT, vp);
        MGLog(@"egl-eagl: capture: context %@ (ours %@), framebuffer %d bound (the surface's %u, the app's %u), clear colour %.2f %.2f %.2f, viewport %d,%d %dx%d, error 0x%x",
              [EAGLContext currentContext] == (__bridge EAGLContext *)c->eagl ? @"current" : @"NOT current", (__bridge EAGLContext *)c->eagl, was,
              fbo_in(s, c), c->app_draw, clear[0], clear[1], clear[2], vp[0], vp[1], vp[2], vp[3], glGetError());
    }
    pthread_mutex_lock(&g_lock);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo_in(s, c));
    pthread_mutex_unlock(&g_lock);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px.mutableBytes);
    glPixelStorei(GL_PACK_ALIGNMENT, align);
    glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)was);
    /* OpenGL's rows run bottom up. */
    for (y = 0; y < h / 2; y++) {
        uint8_t *a = (uint8_t *)px.mutableBytes + (size_t)y * (size_t)w * 4, *b = (uint8_t *)px.mutableBytes + (size_t)(h - 1 - y) * (size_t)w * 4, t;
        int i;
        for (i = 0; i < w * 4; i++) {
            t = a[i];
            a[i] = b[i];
            b[i] = t;
        }
    }
    rgb = CGColorSpaceCreateDeviceRGB();
    bmp = CGBitmapContextCreate(px.mutableBytes, (size_t)w, (size_t)h, 8, (size_t)w * 4, rgb, kCGImageAlphaNoneSkipLast | kCGBitmapByteOrder32Big);
    img = bmp ? CGBitmapContextCreateImage(bmp) : NULL;
    png = img ? UIImagePNGRepresentation([UIImage imageWithCGImage:img]) : nil;
    if (img) CGImageRelease(img);
    if (bmp) CGContextRelease(bmp);
    CGColorSpaceRelease(rgb);
    return png && [png writeToFile:path atomically:YES];
}

void MGEGLFinish(void)
{
    if (!g_root) return;
    pthread_mutex_lock(&g_lock);
    with_root(^{ glFinish(); });
    pthread_mutex_unlock(&g_lock);
}

EAGLContext *MGEGLSharedContext(void)
{
    EAGLContext *ctx;
    if (!g_initialized && !e_Initialize(&g_display_token, NULL, NULL)) return nil;
    ctx = [[EAGLContext alloc] initWithAPI:g_api sharegroup:g_root.sharegroup];
    if (!ctx) return nil;
    warm(ctx);
    mg_darwin_malloc_pack_more();
    return ctx;
}

NSString *MGEGLDescribe(void)
{
    EAGLContext *probe, *was;
    NSString *out;
    int version = 3;
    if (MGBackgroundHeadless()) return @"started out of sight, OpenGL ES not asked";
    probe = [[EAGLContext alloc] initWithAPI:kEAGLRenderingAPIOpenGLES3];
    was = [EAGLContext currentContext];
    if (!probe) {
        probe = [[EAGLContext alloc] initWithAPI:kEAGLRenderingAPIOpenGLES2];
        version = 2;
    }
    if (!probe) return @"no OpenGL ES";
    [EAGLContext setCurrentContext:probe];
    out = [NSString stringWithFormat:@"OpenGL ES %d on %s (%s)", version, (const char *)glGetString(GL_RENDERER), (const char *)glGetString(GL_VERSION)];
    [EAGLContext setCurrentContext:was];
    return out;
}

/* ------------------------------------------------------------ the names */

static const struct {
    const char *name;
    void *fn;
} g_names[] = {
    { "eglGetPlatformDisplayEXT", (void *)e_GetPlatformDisplayEXT },
    { "eglGetPlatformDisplay", (void *)e_GetPlatformDisplay },
    { "eglGetDisplay", (void *)e_GetDisplay },
    { "eglInitialize", (void *)e_Initialize },
    { "eglTerminate", (void *)e_Terminate },
    { "eglGetError", (void *)e_GetError },
    { "eglQueryString", (void *)e_QueryString },
    { "eglQueryDisplayAttribEXT", (void *)e_QueryDisplayAttribEXT },
    { "eglQueryDeviceAttribEXT", (void *)e_QueryDeviceAttribEXT },
    { "eglQueryDeviceStringEXT", (void *)e_QueryDeviceStringEXT },
    { "eglGetConfigs", (void *)e_GetConfigs },
    { "eglChooseConfig", (void *)e_ChooseConfig },
    { "eglGetConfigAttrib", (void *)e_GetConfigAttrib },
    { "eglCreatePbufferSurface", (void *)e_CreatePbufferSurface },
    { "eglCreatePbufferFromClientBuffer", (void *)e_CreatePbufferFromClientBuffer },
    { "eglCreateWindowSurface", (void *)e_CreateWindowSurface },
    { "eglDestroySurface", (void *)e_DestroySurface },
    { "eglQuerySurface", (void *)e_QuerySurface },
    { "eglSurfaceAttrib", (void *)e_SurfaceAttrib },
    { "eglBindTexImage", (void *)e_BindTexImage },
    { "eglReleaseTexImage", (void *)e_ReleaseTexImage },
    { "eglQuerySurfacePointerANGLE", (void *)e_QuerySurfacePointerANGLE },
    { "eglCreateImageKHR", (void *)e_CreateImageKHR },
    { "eglDestroyImageKHR", (void *)e_DestroyImageKHR },
    { "eglCreateContext", (void *)e_CreateContext },
    { "eglDestroyContext", (void *)e_DestroyContext },
    { "eglQueryContext", (void *)e_QueryContext },
    { "eglMakeCurrent", (void *)e_MakeCurrent },
    { "eglGetCurrentContext", (void *)e_GetCurrentContext },
    { "eglGetCurrentSurface", (void *)e_GetCurrentSurface },
    { "eglGetCurrentDisplay", (void *)e_GetCurrentDisplay },
    { "eglSwapBuffers", (void *)e_SwapBuffers },
    { "eglSwapInterval", (void *)e_SwapInterval },
    { "eglBindAPI", (void *)e_BindAPI },
    { "eglQueryAPI", (void *)e_QueryAPI },
    { "eglWaitClient", (void *)e_WaitClient },
    { "eglWaitGL", (void *)e_WaitClient },
    { "eglWaitNative", (void *)e_WaitNative },
    { "eglReleaseThread", (void *)e_ReleaseThread },
    { "eglCreateSyncKHR", (void *)e_CreateSyncKHR },
    { "eglDestroySyncKHR", (void *)e_DestroySyncKHR },
    { "eglClientWaitSyncKHR", (void *)e_ClientWaitSyncKHR },
    { "eglWaitSyncKHR", (void *)e_WaitSyncKHR },
    { "eglGetSyncAttribKHR", (void *)e_GetSyncAttribKHR },
    { "glBindFramebuffer", (void *)g_BindFramebuffer },
    { "glActiveTexture", (void *)g_ActiveTexture },
    { "glBindTexture", (void *)g_BindTexture },
    { "glDeleteTextures", (void *)g_DeleteTextures },
    { "glFramebufferTexture2D", (void *)g_FramebufferTexture2D },
    { "glEGLImageTargetTexture2DOES", (void *)g_EGLImageTargetTexture2DOES },
    { "glGetString", (void *)g_GetString },
    { "glGetIntegerv", (void *)g_GetIntegerv },
    { "glGetBooleanv", (void *)g_GetBooleanv },
    { "glGetFloatv", (void *)g_GetFloatv },
    { "glDeleteFramebuffers", (void *)g_DeleteFramebuffers },
    { "glDiscardFramebufferEXT", (void *)g_DiscardFramebufferEXT },
    { "glInvalidateFramebuffer", (void *)g_InvalidateFramebuffer },
    { "glInvalidateSubFramebuffer", (void *)g_InvalidateSubFramebuffer },
    { "glDrawBuffers", (void *)g_DrawBuffers },
    { "glReadBuffer", (void *)g_ReadBuffer },
    { "glGetFramebufferAttachmentParameteriv", (void *)g_GetFramebufferAttachmentParameteriv },
};

void *MGEGLResolve(const char *name)
{
    size_t i;
    void *fn;
    for (i = 0; i < sizeof(g_names) / sizeof(g_names[0]); i++)
        if (!strcmp(g_names[i].name, name)) {
            /* ES 3's own are given only where the device's OpenGL ES has them. */
            if (name[0] == 'g' && (!strcmp(name, "glInvalidateFramebuffer") || !strcmp(name, "glInvalidateSubFramebuffer")
                                   || !strcmp(name, "glDrawBuffers") || !strcmp(name, "glReadBuffer"))
                && !dlsym(RTLD_DEFAULT, name))
                return NULL;
            return g_names[i].fn;
        }
    if (name[0] == 'e') return NULL;
    fn = dlsym(RTLD_DEFAULT, name);
    return fn;
}
