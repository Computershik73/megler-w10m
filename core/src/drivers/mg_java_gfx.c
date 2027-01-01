/*
 * megler.Gfx: the native methods under the Java framework's android.graphics.
 *
 * The framework (core/framework) has Bitmap, Canvas, Paint, Path, Typeface
 * and the shaders in Java, on the 54 native methods of megler.Gfx. A bitmap's
 * pixels and everything that is
 * bookkeeping are this file's, and what has to be drawn, measured or decoded
 * goes to the shell through megler_gfx_host (megler.h, which is the contract for
 * that side and says what each call means). This comment is the other side:
 * what the Java passes.
 *
 * Handles are Java longs. A bitmap, a canvas, a typeface, a shader, a
 * display list and a node are objects of this file; a shader holds the
 * shell's own. 0 is "none" everywhere.
 *
 * A bitmap is 4 * width * height bytes from calloc, B, G, R, A premultiplied,
 * top row first: what Direct2D, WIC and the phone's swap chain take as it
 * is. Android's own order is R, G, B, A, and it shows in two places, which
 * convert: bmRaw (copyPixelsToBuffer, copyPixelsFromBuffer, texture uploads,
 * frames from native producers) and mg_java_gfx_lock_rgba (libjnigraphics).
 * Colours that cross as ints are 0xAARRGGBB and not premultiplied: getPixel
 * and setPixel convert, as Android's do.
 *
 * A Paint arrives as its int[20] (android.graphics.Paint.mP), floats as their
 * bits; a null or short array is the default paint:
 *
 *    0  colour, 0xAARRGGBB not premultiplied; setAlpha changes its top byte
 *    1  style: 0 FILL, 1 STROKE, 2 FILL_AND_STROKE
 *    2  stroke width (float); 0 is a hairline
 *    3  flags, the framework's own bits and not Android's: 1 anti-alias,
 *       2 filter bitmaps, 4 fake bold, 8 underline, 16 strike through
 *    4  cap: 0 BUTT, 1 ROUND, 2 SQUARE
 *    5  join: 0 MITER, 1 ROUND, 2 BEVEL
 *    6  text size (float), 12 to start with
 *    7  text align: 0 LEFT, 1 CENTER, 2 RIGHT
 *    8  miter limit (float), 4 to start with
 *    9  shadow radius (float; 0: none), 10 and 11 its offset (floats),
 *   12  its colour
 *   13  text scale x (float), 1 to start with
 *   14  text skew x (float)
 *   15  letter spacing in ems (float)
 *   16  transfer mode, a PorterDuff.Mode number (3, SRC_OVER, to start with)
 *   17  the colour filter's colour, 18 its mode (-1: no filter)
 *   19  255, and never anything else: nothing reads it
 *
 * The PorterDuff numbers are 0 CLEAR, 1 SRC, 2 DST, 3 SRC_OVER, 4 DST_OVER,
 * 5 SRC_IN, 6 DST_IN, 7 SRC_OUT, 8 DST_OUT, 9 SRC_ATOP, 10 DST_ATOP, 11 XOR,
 * 12 ADD, 13 MULTIPLY, 14 SCREEN, 15 OVERLAY, 16 DARKEN, 17 LIGHTEN; the
 * framework turns every BlendMode it has no number for into 3.
 *
 * A Path arrives as its float[] and how many of them count: an operation and
 * its operands, over and over (android.graphics.Path.ops):
 *
 *    0 MOVE x y            10 RMOVE dx dy       (from the last point)
 *    1 LINE x y            11 RLINE dx dy
 *    2 QUAD cx cy x y      12 RQUAD, both points from the last point
 *    3 CUBIC 3 points      13 RCUBIC, all three from the last point
 *    4 CLOSE
 *    5 ARC l t r b start sweep move   an arc of the oval in that rectangle,
 *                          degrees, 0 at three o'clock, positive clockwise;
 *                          joined to what is there by a line unless `move`
 *    6 RECT l t r b ccw    7 OVAL l t r b ccw
 *    8 RRECT l t r b rx ry ccw
 *   14 RRECT8 l t r b and (rx, ry) for the top left, top right, bottom right
 *                          and bottom left corner, then ccw
 *    9 TRANSFORM m0..m5    everything before it goes through the matrix
 *
 * with a fill rule beside it, 0 winding or 1 even-odd, and 2 more for
 * Android's inverse rules (Path.meglerFill): filled, a path so is everything
 * the path does not cover, within the clip; clipped by, it is the clip taken
 * out (and taken out, the clip kept). The shell sees no inverse rule: a fill
 * is given to it as a rectangle that holds the canvas's clip and the path
 * inside it, by even-odd (draw_path), and a clip as the other op
 * (cv_clip_path). The shell is not shown the stream: path_build turns it into
 * figures of lines and Beziers with every coordinate absolute, and the bounds,
 * the hit test and the length are worked out here from the same figures.
 *
 * A matrix arrives as six floats, Android's first two rows: x' = m0 x + m1 y
 * + m2, y' = m3 x + m4 y + m5. cvMatrix(set = false) is Canvas.concat, which
 * is a pre-concatenation: what is drawn afterwards goes through the new
 * matrix first and then through what the canvas had. The canvas's matrix is
 * kept here and the shell is given the product whole.
 *
 * Also kept here, per canvas: the save count, and the clip's bounding box in
 * pixels, which is what cvClipBounds and the booleans of cvClipRect and
 * cvClipPath answer from. It is the box of the boxes: exact while clips are
 * rectangles under a matrix that does not rotate, and never too small.
 *
 * DISPLAY LISTS. A RenderNode's canvas and a Picture's record what is drawn
 * instead of drawing it, as Android's do, and the list is drawn again
 * wherever the node or the picture is drawn (cvRecord, cvEndRecord,
 * cvDrawNode, cvDrawList). A recording canvas is a canvas of this file with
 * no bitmap and no shell's half: it keeps its save count, matrix and clip as
 * any canvas does (they start as the identity and (0, 0, width, height)),
 * and each call that would reach the shell is written to the list instead,
 * with its arguments as they are then: the paint unpacked, the path built,
 * the matrix, the text. What a call refers to is referred to, as on Android:
 * a bitmap (its pixels as they are when the list is drawn), a shader (with
 * its local matrix as it was when recorded), a node, another list. Each of
 * those is kept alive by the lists that refer to it, whatever the Java does
 * with its own object.
 *
 * A node (rnNew) is a list and the properties it is drawn with, which the
 * Java keeps and hands over whole (rnSet) before anything is drawn that may
 * draw the node: its place, its matrix, alpha, clips, outline and layer. A
 * node drawn into another's list is that node, not a copy of it: a node
 * drawn later is drawn with its list and properties as they are then. A
 * picture's list is the one it had when drawn into another list.
 */
#include <math.h>
#include <stdio.h>

#include "../artvm/mg_artvm.h"
#include "../bionic/mg_bionic.h"
#include "../dvm/mg_dvm.h"
#include "../host/mg_host.h"
#include "../mg_core.h"
#include "../webp/mg_webp.h"
#include "../apk/mg_icon.h"
#include "mg_agsl.h"
#include "mg_font_vary.h"
#include "../zip/mg_zip.h"
#include "mg_java.h"
#include "mg_java_gfx.h"
#include "mg_shade.h"

/* NEON where the compiler has it, as in mg_java_camera.c. */
#if (MG_ARCH_ARM32 && defined(_MSC_VER)) || (defined(__GNUC__) && (defined(__ARM_NEON) || defined(__ARM_NEON__)))
#define MG_GFX_NEON 1
#include <arm_neon.h>
#else
#define MG_GFX_NEON 0
#endif

#define N(name) static void name(mg_jcall *c)

#define BM_MAGIC 0x31504d42u
#define CV_MAGIC 0x31564e43u
#define TF_MAGIC 0x31434654u
#define SH_MAGIC 0x31444853u
#define DL_MAGIC 0x31534c44u
#define RN_MAGIC 0x31444e52u
#define FX_MAGIC 0x31584645u
#define MS_MAGIC 0x3150534du
#define MH_MAGIC 0x3148534du

typedef struct gcanvas gcanvas;
typedef struct gdlist gdlist;

typedef struct gbitmap {
    u32 magic;
    i32 w, h, stride;
    u8 *px;
    gcanvas *canvases;
    u32 id, version;                   /* for a shell that keeps textures: megler_gfx_image */
    i32 rgba_locks;                    /* above zero: the memory is in Android's order (mg_java_gfx_lock_rgba) */
    u8 *formed;                        /* its pixels in two bytes or one each for native code that locks them so (mg_java_gfx_lock_form); kept for the next lock */
    size_t formed_size;
    i32 form, form_locks;              /* how many bytes a pixel, and how many hold it */
    struct gshader *shaders;           /* the shaders made of it, which do not keep it (gshader.bm), under g_lock */
    i32 refs;                          /* display lists that draw it: it outlives the Java's bmFree until the last goes */
    bool released;                     /* the Java has freed it (bmFree), and only lists keep it */
    i32 presenting;                    /* its canvas is being shown, outside g_lock (present_bitmap): g_presented */
    u32 opaque_version;                /* the version whose every alpha is known to be 255 (G_bmRaw); 0: none */
} gbitmap;

typedef struct gstate {
    float m[6];
    float clip[4];                     /* the clip's bounding box, in pixels */
    bool empty;
    bool clipped;                      /* something has been taken from the clip: it is no longer the whole bitmap for certain */
    bool layer;                        /* the save that made this state began a layer */
} gstate;

struct gcanvas {
    u32 magic;
    gbitmap *bm;                       /* NULL once the bitmap is freed: nothing is drawn through the canvas any more */
    void *host;
    gcanvas *next;
    bool dirty;                        /* drawn through since its last flush */
    bool stale;                        /* the memory was written behind its back */
    bool closing;                      /* cv_free has begun: not a candidate for canvas_from / canvas_rest */
    gstate *st;                        /* st[depth] is the current one */
    i32 depth, cap;
    float sent[6];                     /* the matrix the shell has */
    gdlist *rec;                       /* a recording canvas's list (no bitmap, no shell's half): what is drawn is written there */
    bool shadows;                      /* the screen's: what is raised throws its shadow on it (cvShadows). On Android no other canvas has shadows */
};

typedef struct gface {
    u32 magic;
    void *host;                        /* NULL: the shell's default face */
    i32 weight;
    bool italic;
    i32 base;                          /* its family's own weight, which bold adds 300 to: minikin's fBaseWeight */
} gface;

static megler_gfx_host G;
/*
 * The time spent in the shell's drawing, summed for each thread: GFX(statement) runs a statement that calls G and adds what
 * it took, by the clock. Two readings of the clock a call; the Java driver's frame meter reads the main thread's sum
 * (mg_java_gfx_host_ns). And the thread says it draws meanwhile, for the processor's profile (mg_dvm_drawing_begins).
 */
static MG_THREAD_LOCAL u64 t_host_ns;
#define GFX(statement)                                    \
    do {                                                  \
        const int gfx_was_ = mg_dvm_drawing_begins();     \
        u64 gfx_started_ = mg_time_monotonic_ns();        \
        statement;                                        \
        t_host_ns += mg_time_monotonic_ns() - gfx_started_; \
        mg_dvm_drawing_ends(gfx_was_);                    \
    } while (0)
static struct {
    void (*fn)(void *user, const void *pixels, int width, int height, int stride);
    void *user;
    bool (*canvas_fn)(void *user, void *canvas, int width, int height);
    void *canvas_user;
    bool (*probe_due)(void);
    void (*probe)(const void *pixels, int width, int height, int stride);
} g_present;
/* The bitmaps' counts, each bitmap's list of canvases and their two flags, and the typefaces made. */
static mg_lock g_lock = MG_LOCK_NAMED("the drawing's lock");
/* A bitmap's canvas shown without g_lock (present_bitmap) is shown whole before anything flushes or frees that canvas. */
static mg_cond g_presented = MG_COND_INIT;
static void bm_wait_presented(gbitmap *b)
{
    while (b->presenting) {
        mg_thread_wait_say("a bitmap's showing by the render thread (the shell's present)");
        mg_cond_wait(&g_presented, &g_lock);
    }
}
static u64 g_bytes;
static u32 g_count, g_next_id;
static gface g_default_face = { TF_MAGIC, NULL, 400, false, 400 };
static struct derived {
    gface *from, *made;
    i32 weight;
    bool italic;
} *g_derived;
static i32 g_nderived, g_cap_derived;

static bool missing(const char *fn)
{
    mg_note_once("gfx: the shell has no %s: what it would draw or answer is missing", fn);
    return false;
}
#define HAS(fn) (G.fn != NULL || missing(#fn))

static i64 handle(const void *p) { return (i64)(mg_addr)p; }
static void *pointer(i64 h) { return (void *)(mg_addr)h; }

/*
 * A shader as the Java holds it: the shell's, and what a display list needs
 * to know of it. Its local matrix can change after a list drew with it
 * (Shader.setLocalMatrix), and the Java can free it while a list still
 * draws with it; a list keeps it alive and remembers the matrix it had.
 */
enum { SH_OTHER = 0, SH_LINEAR = 1, SH_RADIAL = 2, SH_SWEEP = 3, SH_BITMAP = 4 };

typedef struct gstops {
    u32 *colors;
    float *positions;
    i32 count;
} gstops;

typedef struct gshader {
    u32 magic;
    void *host;
    float m[6];
    bool has_m;                        /* m is its local matrix (shMatrix); without, it has none */
    bool released;                     /* the Java is done with it (shFree) */
    i32 refs;                          /* display lists that draw with it */
    int kind, tile;                    /* SH_*, for evaluating a paint's shader over a custom mesh (cvDrawMesh) */
    float pts[4];
    gstops stops;
    /*
     * The bitmap it was made of, for a mesh alone, or NULL once that is gone: known here and not kept, as the shell's shader has the pixels
     * of its own. Kept, every picture an app rounds with a BitmapShader stayed after its recycle() until the collector came by.
     */
    gbitmap *bm;
    struct gshader *bm_next;
} gshader;

static gshader *sh_new(void *host)
{
    gshader *s;
    if (!host) return NULL;
    s = (gshader *)mg_alloc(sizeof(*s));
    s->magic = SH_MAGIC;
    s->host = host;
    return s;
}

static gshader *sh_of(i64 h)
{
    gshader *s = (gshader *)pointer(h);
    return s && s->magic == SH_MAGIC ? s : NULL;
}

static void *sh_host(const gshader *s) { return s ? s->host : NULL; }

/* (Under g_lock.) The bitmap's shaders know it no longer: it goes. */
static void bm_shaders_forget(gbitmap *b)
{
    gshader *s, *next;
    for (s = b->shaders; s; s = next) {
        next = s->bm_next;
        s->bm = NULL;
        s->bm_next = NULL;
    }
    b->shaders = NULL;
}

static void sh_destroy(gshader *s)
{
    if (HAS(shader_free)) GFX(G.shader_free(G.user, s->host));
    free(s->stops.colors);
    free(s->stops.positions);
    mg_lock_acquire(&g_lock);
    if (s->bm) {
        gshader **link = &s->bm->shaders;
        while (*link && *link != s) link = &(*link)->bm_next;
        if (*link) *link = s->bm_next;
    }
    mg_lock_release(&g_lock);
    s->magic = 0;
    free(s);
}

static void sh_release(gshader *s)
{
    bool last;
    mg_lock_acquire(&g_lock);
    s->released = true;
    last = s->refs == 0;
    mg_lock_release(&g_lock);
    if (last) sh_destroy(s);
}

static void sh_ref(gshader *s)
{
    mg_lock_acquire(&g_lock);
    s->refs++;
    mg_lock_release(&g_lock);
}

static void sh_unref(gshader *s)
{
    bool last;
    mg_lock_acquire(&g_lock);
    last = --s->refs == 0 && s->released;
    mg_lock_release(&g_lock);
    if (last) sh_destroy(s);
}

/* The elements of a primitive array of that type with at least that many of them; NULL for anything else. */
static void *elements(mg_jobj *a, char etype, u32 at_least)
{
    if (!a || a->kind != MG_J_PRIM_ARRAY || a->u.arr.etype != etype || a->u.arr.len < at_least) return NULL;
    return a->u.arr.data;
}
static u32 length_of(mg_jobj *a) { return a && a->kind == MG_J_PRIM_ARRAY ? a->u.arr.len : 0; }

/* A float that is a number, or the fallback. */
static float number(float f, float fallback) { return isfinite(f) ? f : fallback; }
/* A double as an int without leaving its range, which C leaves undefined. */
static i32 whole(double v)
{
    if (!(v == v)) return 0;
    if (v > 2000000000.0) return 2000000000;
    if (v < -2000000000.0) return -2000000000;
    return (i32)v;
}

/* ---------------------------------------------------------------- colours */

/* A colour as Android passes it (0xAARRGGBB, not premultiplied) to the word a pixel is, and back, with the original's rounding. */
static u32 premultiplied(u32 c)
{
    u32 a = c >> 24, r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
    if (a == 255) return c;
    r = (r * a + 127) / 255;
    g = (g * a + 127) / 255;
    b = (b * a + 127) / 255;
    return a << 24 | r << 16 | g << 8 | b;
}

static u32 unpremultiplied(u32 p)
{
    u32 a = p >> 24, r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
    if (!a) return 0;
    if (a == 255) return p;
    r = (r * 255 + a / 2) / a;
    g = (g * 255 + a / 2) / a;
    b = (b * 255 + a / 2) / a;
    if (r > 255) r = 255;
    if (g > 255) g = 255;
    if (b > 255) b = 255;
    return a << 24 | r << 16 | g << 8 | b;
}

/*
 * One channel of S put on D by a PorterDuff number, both premultiplied and in
 * 0..1 (megler.h has the table). The same expressions give the alpha when the
 * channel passed is the alpha itself.
 */
static float blend_channel(int mode, float s, float d, float sa, float da)
{
    float both = s * (1 - da) + d * (1 - sa);
    switch (mode) {
    case MEGLER_GFX_BLEND_CLEAR: return 0;
    case MEGLER_GFX_BLEND_SRC: return s;
    case MEGLER_GFX_BLEND_DST: return d;
    case MEGLER_GFX_BLEND_DST_OVER: return d + s * (1 - da);
    case MEGLER_GFX_BLEND_SRC_IN: return s * da;
    case MEGLER_GFX_BLEND_DST_IN: return d * sa;
    case MEGLER_GFX_BLEND_SRC_OUT: return s * (1 - da);
    case MEGLER_GFX_BLEND_DST_OUT: return d * (1 - sa);
    case MEGLER_GFX_BLEND_SRC_ATOP: return s * da + d * (1 - sa);
    case MEGLER_GFX_BLEND_DST_ATOP: return d * sa + s * (1 - da);
    case MEGLER_GFX_BLEND_XOR: return both;
    case MEGLER_GFX_BLEND_PLUS: return s + d > 1 ? 1 : s + d;
    case MEGLER_GFX_BLEND_MODULATE: return s * d;
    case MEGLER_GFX_BLEND_SCREEN: return s + d - s * d;
    case MEGLER_GFX_BLEND_OVERLAY: return both + (2 * d <= da ? 2 * s * d : sa * da - 2 * (da - d) * (sa - s));
    case MEGLER_GFX_BLEND_DARKEN: return both + (s * da < d * sa ? s * da : d * sa);
    case MEGLER_GFX_BLEND_LIGHTEN: return both + (s * da > d * sa ? s * da : d * sa);
    case MEGLER_GFX_BLEND_MULTIPLY: return both + s * d;
    default: return s + d * (1 - sa);
    }
}

/* ---- Android's BlendModes past PorterDuff's (API 29), megler.h's table: the W3C's separable and non-separable modes */

static float clamp01(float v) { return v > 0 ? (v < 1 ? v : 1) : 0; }

/* B(Sc, Dc) of a separable mode, on unpremultiplied colours in 0..1. */
static float blend_separable(int mode, float sc, float dc)
{
    switch (mode) {
    case MEGLER_GFX_BLEND_COLOR_DODGE: return dc <= 0 ? 0 : sc >= 1 ? 1 : (dc / (1 - sc) < 1 ? dc / (1 - sc) : 1);
    case MEGLER_GFX_BLEND_COLOR_BURN: return dc >= 1 ? 1 : sc <= 0 ? 0 : 1 - ((1 - dc) / sc < 1 ? (1 - dc) / sc : 1);
    case MEGLER_GFX_BLEND_HARD_LIGHT: return sc <= 0.5f ? 2 * sc * dc : 1 - 2 * (1 - sc) * (1 - dc);
    case MEGLER_GFX_BLEND_SOFT_LIGHT:
        if (sc <= 0.5f) return dc - (1 - 2 * sc) * dc * (1 - dc);
        return dc + (2 * sc - 1) * ((dc <= 0.25f ? ((16 * dc - 12) * dc + 4) * dc : sqrtf(dc)) - dc);
    case MEGLER_GFX_BLEND_DIFFERENCE: return sc > dc ? sc - dc : dc - sc;
    case MEGLER_GFX_BLEND_EXCLUSION: return sc + dc - 2 * sc * dc;
    default: return sc;
    }
}

static float lum3(const float *c) { return 0.3f * c[0] + 0.59f * c[1] + 0.11f * c[2]; }

static void clip_color(float *c)
{
    float l = lum3(c), n = c[0], x = c[0];
    int i;
    for (i = 1; i < 3; i++) {
        if (c[i] < n) n = c[i];
        if (c[i] > x) x = c[i];
    }
    for (i = 0; i < 3; i++) {
        if (n < 0 && l - n > 0) c[i] = l + (c[i] - l) * l / (l - n);
        if (x > 1 && x - l > 0) c[i] = l + (c[i] - l) * (1 - l) / (x - l);
    }
}

static void set_lum(float *c, float l)
{
    float d = l - lum3(c);
    c[0] += d;
    c[1] += d;
    c[2] += d;
    clip_color(c);
}

static float sat3(const float *c)
{
    float n = c[0] < c[1] ? (c[0] < c[2] ? c[0] : c[2]) : (c[1] < c[2] ? c[1] : c[2]);
    float x = c[0] > c[1] ? (c[0] > c[2] ? c[0] : c[2]) : (c[1] > c[2] ? c[1] : c[2]);
    return x - n;
}

static void set_sat(float *c, float s)
{
    int mx = 0, mn = 0, md, i;
    for (i = 1; i < 3; i++) {
        if (c[i] > c[mx]) mx = i;
        if (c[i] < c[mn]) mn = i;
    }
    if (mx == mn) {
        c[0] = c[1] = c[2] = 0;
        return;
    }
    md = 3 - mx - mn;
    c[md] = (c[md] - c[mn]) * s / (c[mx] - c[mn]);
    c[mx] = s;
    c[mn] = 0;
}

/*
 * S put on D by any of megler.h's numbers, the whole pixel: alpha then red, green and blue, premultiplied, in 0..1. The
 * PorterDuff ones are blend_channel's; the BlendModes past them take the colours together (the last four need all three).
 * The Android shell's own blending, where its Android has no such mode (before API 29), is this too.
 */
void mg_gfx_blend_pixel(int mode, const float *s, const float *d, float *o)
{
    float sa = s[0], da = d[0], sc[3], dc[3], b[3];
    int i;
    if (mode < MEGLER_GFX_BLEND_COLOR_DODGE || mode > MEGLER_GFX_BLEND_LUMINOSITY) {
        for (i = 0; i < 4; i++) o[i] = blend_channel(mode, s[i], d[i], sa, da);
        return;
    }
    for (i = 0; i < 3; i++) {
        sc[i] = sa > 0 ? clamp01(s[i + 1] / sa) : 0;
        dc[i] = da > 0 ? clamp01(d[i + 1] / da) : 0;
    }
    switch (mode) {
    case MEGLER_GFX_BLEND_HUE:
        b[0] = sc[0], b[1] = sc[1], b[2] = sc[2];
        set_sat(b, sat3(dc));
        set_lum(b, lum3(dc));
        break;
    case MEGLER_GFX_BLEND_SATURATION:
        b[0] = dc[0], b[1] = dc[1], b[2] = dc[2];
        set_sat(b, sat3(sc));
        set_lum(b, lum3(dc));
        break;
    case MEGLER_GFX_BLEND_COLOR:
        b[0] = sc[0], b[1] = sc[1], b[2] = sc[2];
        set_lum(b, lum3(dc));
        break;
    case MEGLER_GFX_BLEND_LUMINOSITY:
        b[0] = dc[0], b[1] = dc[1], b[2] = dc[2];
        set_lum(b, lum3(sc));
        break;
    default:
        for (i = 0; i < 3; i++) b[i] = blend_separable(mode, sc[i], dc[i]);
        break;
    }
    o[0] = sa + da - sa * da;
    for (i = 0; i < 3; i++) o[i + 1] = s[i + 1] * (1 - da) + d[i + 1] * (1 - sa) + sa * da * clamp01(b[i]);
}

/*
 * What a colour filter makes of a plain colour: the filter's colour as the
 * source on the paint's as the destination. Android filters a paint's colour
 * before the shape's coverage comes into it, so for a plain colour the
 * filter can be done once here and the shell be spared it.
 */
static u32 filtered(int mode, u32 filter, u32 color)
{
    float s[4], d[4], o[4];
    u32 out = 0;
    int i;
    for (i = 0; i < 4; i++) {
        s[i] = (float)((filter >> (24 - 8 * i)) & 255) / 255.0f;
        d[i] = (float)((color >> (24 - 8 * i)) & 255) / 255.0f;
    }
    for (i = 1; i < 4; i++) {
        s[i] *= s[0];
        d[i] *= d[0];
    }
    mg_gfx_blend_pixel(mode, s, d, o);
    if (!(o[0] > 0)) return 0;
    if (o[0] > 1) o[0] = 1;
    for (i = 0; i < 4; i++) {
        float v = i ? o[i] / o[0] : o[0];
        if (!(v > 0)) v = 0;
        if (v > 1) v = 1;
        out |= (u32)(v * 255.0f + 0.5f) << (24 - 8 * i);
    }
    return out;
}

/* The same for a colour matrix (megler_gfx_paint.filter_matrix): four rows of five, red to blue as they are, not premultiplied. */
static u32 matrixed(const float *m, u32 color)
{
    float in[4], v;
    u32 out = 0;
    int i;
    for (i = 0; i < 4; i++) in[i] = (float)((color >> (i == 3 ? 24 : 16 - 8 * i)) & 255);
    for (i = 0; i < 4; i++, m += 5) {
        v = m[0] * in[0] + m[1] * in[1] + m[2] * in[2] + m[3] * in[3] + m[4];
        if (!(v > 0)) v = 0;
        if (v > 255) v = 255;
        out |= (u32)(v + 0.5f) << (i == 3 ? 24 : 16 - 8 * i);
    }
    return out;
}

/* ---------------------------------------------------------------- bitmaps */

/* (`say`: a big one that finds no room says so and the address map; bm_new_collecting says it only after its second try.) */
static gbitmap *bm_make(i64 w, i64 h, bool say)
{
    gbitmap *b;
    /* The original's limit: 2^28 pixels, a gigabyte. calloc refuses long before that on a phone. */
    if (w <= 0 || h <= 0 || w > 0x7fffffff / 4 || w * h > ((i64)1 << 28)) return NULL;
    b = (gbitmap *)calloc(1, sizeof(*b));
    if (!b) return NULL;
    /*
     * A big block (mg_base.c, "big blocks"): in a 32-bit process pixels of 512 KB or more go at the top of the free addresses,
     * away from the heap's segments that cut up what such pictures left at the bottom (Facebook, 0.1.0.876); where no free
     * stretch holds them, one of the reserves of addresses (mg_host.h) gives them its top. Facebook ended on 0.1.0.872 with
     * java.lang.OutOfMemoryError: Bitmap 1536x2048 (12 MB, a picture its native code decoded), its 32-bit process's free
     * addresses cut into stretches of 7 MB at most, both 48 MB reserves still kept.
     */
    b->px = (u8 *)mg_big_alloc_pixels((size_t)h * (size_t)w * 4, "bitmaps' pixels");
    if (!b->px) {
        free(b);
        /*
         * What cut the addresses up, where a big one found none: the map, with what lies on each side of each free stretch
         * (mg_host_address_map, at most twice a minute). Facebook's 12 MB found no room on 0.1.0.876 with 365 MB free and
         * no map said after it.
         */
        if (say && (u64)w * (u64)h * 4 >= ((u64)4 << 20)) {
            char why[96];
            snprintf(why, sizeof(why), "a bitmap of %dx%d (%llu KB) found no room", (int)w, (int)h, (unsigned long long)((u64)w * (u64)h * 4 >> 10));
            mg_warn("gfx: %s", why);
            mg_host_address_map(why, false);
        }
        return NULL;
    }
    b->magic = BM_MAGIC;
    b->w = (i32)w;
    b->h = (i32)h;
    b->stride = (i32)w * 4;
    mg_lock_acquire(&g_lock);
    if (!++g_next_id) g_next_id = 1;
    b->id = g_next_id;
    g_bytes += (u64)b->stride * (u64)b->h;
    g_count++;
    mg_lock_release(&g_lock);
    /* Pixels a Bitmap object keeps alive: the collector counts them toward its next collection, as Android counts a bitmap's. */
    mg_dvm_gc_native((i64)b->stride * (i64)b->h);
    return b;
}

static gbitmap *bm_new(i64 w, i64 h) { return bm_make(w, h, true); }

/*
 * A bitmap the Java makes (Bitmap.createBitmap, reconfigure): where its pixels find no room even with a reserve of
 * addresses, the heap is collected and what the collection found to finalize is finalized -- Bitmaps the app let go of
 * without recycle(), whose finalizers free their pixels -- and it is tried once more before the Java throws
 * OutOfMemoryError. Android's runtime collects as native memory grows (VMRuntime.registerNativeAllocation, which a
 * Bitmap's NativeAllocationRegistry calls), so a picture let go of has gone by the time a phone's 4 GB of addresses run
 * short; here they count toward the next collection too (mg_dvm_gc_native), but a 32-bit process's 2 GB on Windows run
 * short before. Facebook's 12 MB AVIF picture found no room so (0.1.0.876) and ended the app. Only here, where the call
 * holds nothing of the Java's: a decode or a copy holds its arrays' elements.
 */
static gbitmap *bm_new_collecting(i64 w, i64 h)
{
    gbitmap *b = bm_make(w, h, false);
    u64 bytes = 0;
    u32 count = 0;
    if (b || w <= 0 || h <= 0 || w > 0x7fffffff / 4 || w * h > ((i64)1 << 28)) return b;
    /*
     * Under ART, first the heap's tail, where the heap does not need it (artvm/mg_artvm.c, "the heap's tail"): 64 MB in one
     * stretch, the system's from now on, and the picture tried there at once.
     */
    if (mg_artvm_routed() && mg_artvm_heap_give("a picture found no room") && (b = bm_make(w, h, false)) != NULL) {
        mg_info("gfx: a bitmap of %dx%d was made once the heap gave back its tail", (int)w, (int)h);
        return b;
    }
    mg_java_gfx_stats(&bytes, &count);
    mg_info("gfx: a bitmap of %dx%d found no room (%u bitmaps hold %u MB): the heap is collected and finalized, and it is tried once more",
            (int)w, (int)h, (unsigned)count, (unsigned)(bytes >> 20));
    mg_dvm_gc("a bitmap found no room", NULL);
    mg_dvm_gc_run_finalization();
    b = bm_make(w, h, false);
    /* (Nor then: what the heap may still grow into, before the Java throws.) */
    if (!b && mg_artvm_routed()) mg_artvm_heap_give_last("a picture found no room after a collection");
    if (!b) b = bm_make(w, h, true);
    mg_java_gfx_stats(&bytes, &count);
    mg_info("gfx: the bitmap of %dx%d %s after the collection (%u bitmaps hold %u MB)", (int)w, (int)h, b ? "was made" : "found no room either",
            (unsigned)count, (unsigned)(bytes >> 20));
    return b;
}

static gbitmap *bm_of(i64 h)
{
    gbitmap *b = (gbitmap *)pointer(h);
    return b && b->magic == BM_MAGIC ? b : NULL;
}

static u32 *bm_row(const gbitmap *b, i32 y) { return (u32 *)(void *)(b->px + (size_t)y * (size_t)b->stride); }

/* Before the pixels are read: what was drawn through the bitmap's canvases goes into the memory. */
static void bm_settle(gbitmap *b)
{
    gcanvas *v;
    mg_lock_acquire(&g_lock);
    bm_wait_presented(b);
    for (v = b->canvases; v; v = v->next)
        if (v->dirty) {
            if (v->host && G.flush) GFX(G.flush(G.user, v->host));
            v->dirty = false;
        }
    mg_lock_release(&g_lock);
}

static bool cv_has_layer(const gcanvas *v)
{
    i32 i;
    for (i = 1; i <= v->depth; i++)
        if (v->st[i].layer) return true;
    return false;
}

/* With g_lock held: the canvas whose shell surface currently holds `b`'s picture (or can draw it without reading memory
   back), ignoring older stale or closing canvases still awaiting finalization on `b->canvases`. */
static gcanvas *bm_current_canvas(const gbitmap *b)
{
    gcanvas *it, *clean = NULL;
    if (b->rgba_locks || b->form_locks) return NULL;
    for (it = b->canvases; it; it = it->next) {
        if (it->dirty) return !it->closing && it->host && !it->stale ? it : NULL;
        if (!clean && !it->closing && it->host && !it->stale) clean = it;
    }
    return clean;
}

/* After the pixels were written by anything but a canvas: the canvases are told before they next draw, and a kept copy is no good. */
static void bm_changed(gbitmap *b)
{
    gcanvas *v;
    mg_lock_acquire(&g_lock);
    b->version++;
    for (v = b->canvases; v; v = v->next) {
        v->stale = true;
        if (!v->closing && !v->dirty && v->host && G.canvas_rest && !cv_has_layer(v))
            GFX(G.canvas_rest(G.user, v->host));
    }
    mg_lock_release(&g_lock);
}

/* The memory itself goes: nothing refers to the bitmap any more, neither the Java nor a display list. */
static void bm_destroy(gbitmap *b)
{
    if (G.bitmap_gone) GFX(G.bitmap_gone(G.user, b->id));
    b->magic = 0;
    mg_big_free(b->px);
    free(b->formed);
    free(b);
}

/*
 * The Java is done with the bitmap (bmFree: recycle() or the collector), or
 * the core with one it made. While a display list still draws it, its
 * pixels stay (it is counted until then) and the list draws them as they
 * are, as on Android; the last list to go frees it (bm_unref).
 */
static void bm_free(gbitmap *b)
{
    gcanvas *v;
    i32 i;
    bool kept;
    mg_lock_acquire(&g_lock);
    bm_wait_presented(b);
    /*
     * A Canvas can outlive its Bitmap (recycle() while a Canvas still holds
     * it). Its shell half goes now, as the shell is promised it: every save
     * undone, flushed, while the memory is still there. The canvas itself
     * stays, counts its saves as before, and draws nothing from here on.
     * (Memory that nothing reads any more is not brought up to date: the
     * window's picture was read back from the graphics processor each time
     * the screen was turned, to be let go of at once.)
     */
    for (v = b->canvases; v; v = v->next) {
        if (v->host) {
            for (i = v->depth; i > 0 && G.restore; i--) GFX(G.restore(G.user, v->host));
            if (b->refs <= 0 && G.canvas_discard) {
                GFX(G.canvas_discard(G.user, v->host));
            } else {
                if (v->dirty && G.flush) GFX(G.flush(G.user, v->host));
                if (G.canvas_free) GFX(G.canvas_free(G.user, v->host));
            }
        }
        v->host = NULL;
        v->bm = NULL;
        v->dirty = false;
    }
    b->canvases = NULL;
    kept = b->refs > 0;
    b->released = true;
    if (!kept) {
        bm_shaders_forget(b);
        g_bytes -= (u64)b->stride * (u64)b->h;
        g_count--;
    }
    mg_lock_release(&g_lock);
    if (!kept) bm_destroy(b);
}

/* A display list draws the bitmap, or no longer does. */
static void bm_ref(gbitmap *b)
{
    mg_lock_acquire(&g_lock);
    b->refs++;
    mg_lock_release(&g_lock);
}

static void bm_unref(gbitmap *b)
{
    bool last;
    mg_lock_acquire(&g_lock);
    last = --b->refs == 0 && b->released;
    if (last) {
        bm_shaders_forget(b);
        g_bytes -= (u64)b->stride * (u64)b->h;
        g_count--;
    }
    mg_lock_release(&g_lock);
    if (last) bm_destroy(b);
}

static void image_of(const gbitmap *b, megler_gfx_image *out)
{
    out->pixels = b->px;
    out->width = b->w;
    out->height = b->h;
    out->stride = b->stride;
    out->id = b->id;
    out->version = b->version;
}

/*
 * Red and blue change places: between this file's order and Android's, either way; dst may be src. `opaque`: every alpha
 * becomes 255 on the way. A video an app decodes itself goes through here whole, picture by picture (TikTok Lite's 576x722
 * and 720x1280 on a Lumia 830), so eight pixels at a time where there is NEON.
 */
static void swap_red_blue(u8 *dst, const u8 *src, size_t pixels, bool opaque)
{
    size_t i = 0;
#if MG_GFX_NEON
    /* (Not vld4 and vst4: MSVC puts the four registers of each on the stack and takes them back.) */
    const uint32x4_t colours = vdupq_n_u32(0x00FF00FFu), alpha = vdupq_n_u32(opaque ? 0xFF000000u : 0u);
    for (; i + 8 <= pixels; i += 8) {
        const uint32x4_t a = vreinterpretq_u32_u8(vld1q_u8(src + 4 * i)), b = vreinterpretq_u32_u8(vld1q_u8(src + 4 * i + 16));
        const uint32x4_t c = vreinterpretq_u32_u16(vrev32q_u16(vreinterpretq_u16_u32(a)));
        const uint32x4_t d = vreinterpretq_u32_u16(vrev32q_u16(vreinterpretq_u16_u32(b)));
#if defined(_MSC_VER)
        __prefetch(src + 4 * i + 256);
#else
        __builtin_prefetch(src + 4 * i + 256);
#endif
        vst1q_u8(dst + 4 * i, vreinterpretq_u8_u32(vorrq_u32(vbslq_u32(colours, c, a), alpha)));
        vst1q_u8(dst + 4 * i + 16, vreinterpretq_u8_u32(vorrq_u32(vbslq_u32(colours, d, b), alpha)));
    }
#endif
    for (; i < pixels; i++) {
        u8 b = src[4 * i], r = src[4 * i + 2];
        dst[4 * i] = r;
        dst[4 * i + 1] = src[4 * i + 1];
        dst[4 * i + 2] = b;
        dst[4 * i + 3] = opaque ? 255 : src[4 * i + 3];
    }
}

void mg_java_gfx_swap_opaque(void *dst, const void *src, size_t pixels) { swap_red_blue((u8 *)dst, (const u8 *)src, pixels, true); }
void mg_java_gfx_swap(void *dst, const void *src, size_t pixels) { swap_red_blue((u8 *)dst, (const u8 *)src, pixels, false); }

/* What the calling thread's next pixels from R, G, B, A (G_bmRaw) have for alpha: true, anything, and 255 is meant. */
static MG_THREAD_LOCAL bool t_raw_opaque;
void mg_java_gfx_raw_opaque(bool on) { t_raw_opaque = on; }
bool mg_java_gfx_raw_is_opaque(void) { return t_raw_opaque; }

/* ---- scaling a bitmap without the shell: createScaledBitmap, and every picture a resource scales to the screen's density */

/* For each pixel of a row or column of the result: the first source pixel that makes it, how many do, and how much of each. */
typedef struct gtaps {
    i32 *first, *count, max;
    float *weight;
} gtaps;

static void taps_free(gtaps *t)
{
    free(t->first);
    free(t->count);
    free(t->weight);
}

/*
 * `from` pixels onto `to`. Not smooth: the nearest one. Smooth and growing:
 * the two around the place, by distance. Smooth and shrinking: every pixel
 * the result's pixel covers, by how much of it, which is what keeps a picture
 * reduced several times from breaking up.
 */
static bool taps_make(gtaps *t, i32 from, i32 to, bool mirrored, bool smooth)
{
    double step = (double)from / (double)to;
    i32 i, k;
    t->max = !smooth ? 1 : to >= from ? 2 : (i32)ceil(step) + 1;
    t->first = (i32 *)malloc(sizeof(i32) * (size_t)to);
    t->count = (i32 *)malloc(sizeof(i32) * (size_t)to);
    t->weight = (float *)malloc(sizeof(float) * (size_t)to * (size_t)t->max);
    if (!t->first || !t->count || !t->weight) {
        taps_free(t);
        return false;
    }
    for (i = 0; i < to; i++) {
        i32 q = mirrored ? to - 1 - i : i, first, count = 1;
        float *w = t->weight + (size_t)i * (size_t)t->max;
        w[0] = 1;
        if (!smooth) {
            first = (i32)floor(((double)q + 0.5) * step);
        } else if (to >= from) {
            double at = ((double)q + 0.5) * step - 0.5, low = floor(at);
            first = (i32)low;
            if (first >= 0 && first + 1 < from && at > low) {
                count = 2;
                w[0] = (float)(1 - (at - low));
                w[1] = (float)(at - low);
            }
        } else {
            double a = (double)q * step, b = (double)(q + 1) * step;
            i32 last = (i32)ceil(b) - 1;
            first = (i32)floor(a);
            if (last > from - 1) last = from - 1;
            if (last < first) last = first;
            count = last - first + 1;
            if (count > t->max) count = t->max;
            for (k = 0; k < count; k++) {
                double lo = a > first + k ? a : first + k, hi = b < first + k + 1 ? b : first + k + 1;
                w[k] = (float)((hi > lo ? hi - lo : 0) / step);
            }
        }
        if (first < 0) first = 0;
        if (first > from - 1) first = from - 1;
        if (first + count > from) count = from - first;
        t->first[i] = first;
        t->count[i] = count;
    }
    return true;
}

/* The part (x, y, w, h) of `s` onto all of `d`. False when out of memory. */
static bool bm_scale(const gbitmap *s, i32 x, i32 y, i32 w, i32 h, gbitmap *d, bool mirror_x, bool mirror_y, bool smooth)
{
    gtaps tx, ty;
    i32 i, j, a, b, ch;
    memset(&tx, 0, sizeof(tx));
    memset(&ty, 0, sizeof(ty));
    if (!taps_make(&tx, w, d->w, mirror_x, smooth)) return false;
    if (!taps_make(&ty, h, d->h, mirror_y, smooth)) {
        taps_free(&tx);
        return false;
    }
    for (j = 0; j < d->h; j++) {
        u8 *out = d->px + (size_t)j * (size_t)d->stride;
        const float *wy = ty.weight + (size_t)j * (size_t)ty.max;
        for (i = 0; i < d->w; i++, out += 4) {
            const float *wx = tx.weight + (size_t)i * (size_t)tx.max;
            float sum[4] = { 0, 0, 0, 0 };
            if (tx.count[i] == 1 && ty.count[j] == 1) {
                memcpy(out, s->px + (size_t)(y + ty.first[j]) * (size_t)s->stride + 4 * (size_t)(x + tx.first[i]), 4);
                continue;
            }
            for (b = 0; b < ty.count[j]; b++) {
                const u8 *in = s->px + (size_t)(y + ty.first[j] + b) * (size_t)s->stride + 4 * (size_t)(x + tx.first[i]);
                for (a = 0; a < tx.count[i]; a++, in += 4) {
                    float k = wx[a] * wy[b];
                    for (ch = 0; ch < 4; ch++) sum[ch] += k * (float)in[ch];
                }
            }
            for (ch = 0; ch < 4; ch++) out[ch] = (u8)(sum[ch] >= 254.5f ? 255 : sum[ch] <= 0 ? 0 : (int)(sum[ch] + 0.5f));
        }
    }
    taps_free(&tx);
    taps_free(&ty);
    return true;
}

/* ----------------------------------------------------------------- paints */

enum {
    P_COLOR, P_STYLE, P_STROKE, P_FLAGS, P_CAP, P_JOIN, P_TEXTSIZE, P_ALIGN, P_MITER, P_SHRAD, P_SHDX, P_SHDY, P_SHCOL,
    P_SCALEX, P_SKEWX, P_LSPACE, P_XFER, P_CFCOLOR, P_CFMODE, P_ALPHA, P_BLUR, P_BLURSTYLE, P_COUNT
};
enum { PF_AA = 1, PF_FILTER = 2, PF_FAKEBOLD = 4, PF_UNDERLINE = 8, PF_STRIKE = 16, PF_UNDRAWABLE = 32, PF_ALPHA_MASK = 64, PF_RTL = 128 };
/* A P_CFMODE of its own for a colour matrix, whose 20 numbers then follow the packet (Paint.setColorFilter): P_COUNT_MATRIX ints in all. */
enum { CF_MATRIX = 100, CF_NUMBERS = 20, P_COUNT_MATRIX = P_COUNT + CF_NUMBERS };

typedef struct gpaint {
    megler_gfx_paint p;
    bool underline, strike;            /* drawn here, as rectangles */
    bool undrawable;                   /* its shader is one the framework cannot draw (Paint's PF_UNDRAWABLE) */
    float blur;                        /* a BlurMaskFilter's radius (P_BLUR), 0 for none: what the paint fills is drawn blurred (shape_call) */
    int blur_style;                    /* ... and its style, BLUR_NORMAL to BLUR_INNER (BlurMaskFilter.Blur's order) */
    bool alpha_mask;                   /* the bitmap drawn is an ALPHA_8 one (Paint's PF_ALPHA_MASK): its alpha in the paint's colour */
    int filter_full;                   /* the colour filter's mode, any of megler.h's (-1: none), for filtering a plain colour here */
} gpaint;

/*
 * A blend number the shell can be given: PorterDuff's, and Android's BlendModes past them where the shell says it draws
 * them (megler_gfx_host.blend_max); anything else is SRC_OVER, as it was to every shell before.
 */
static int blend_known(i32 mode) { return mode >= 0 && mode <= MEGLER_GFX_BLEND_LUMINOSITY ? (int)mode : MEGLER_GFX_BLEND_SRC_OVER; }
static int blend_number(i32 mode)
{
    int max = G.blend_max > MEGLER_GFX_BLEND_MULTIPLY ? (G.blend_max < MEGLER_GFX_BLEND_LUMINOSITY ? G.blend_max : MEGLER_GFX_BLEND_LUMINOSITY)
                                                     : MEGLER_GFX_BLEND_MULTIPLY;
    return mode >= 0 && mode <= max ? (int)mode : MEGLER_GFX_BLEND_SRC_OVER;
}

/*
 * The paint of a drawing call, unpacked and made safe to hand on: a packet of
 * `ints` (P_COUNT, or P_COUNT_MATRIX with a colour matrix, which stays where it is:
 * the paint is good while the packet is). No array is the default paint: what
 * drawBitmap(bitmap, ..., null) draws with.
 */
static void paint_unpack(const i32 *a, u32 ints, gpaint *out)
{
    megler_gfx_paint *p = &out->p;
    memset(out, 0, sizeof(*out));
    p->color = 0xFF000000u;
    p->flags = MEGLER_GFX_ANTI_ALIAS;
    p->miter_limit = 4;
    p->text_size = 12;
    p->text_scale_x = 1;
    p->blend = MEGLER_GFX_BLEND_SRC_OVER;
    p->filter_mode = -1;
    out->filter_full = -1;
    if (!a) return;
    p->color = (u32)a[P_COLOR];
    p->style = a[P_STYLE] == 1 || a[P_STYLE] == 2 ? (int)a[P_STYLE] : MEGLER_GFX_FILL;
    p->stroke_width = number(mg_f((u32)a[P_STROKE]), 0);
    if (p->stroke_width < 0) p->stroke_width = 0;
    /* (Filled and stroked by a line of no width is filled, as Skia has it: it had a hair round it, a shape a pixel too large.) */
    if (p->style == MEGLER_GFX_FILL_AND_STROKE && p->stroke_width == 0) p->style = MEGLER_GFX_FILL;
    p->flags = (a[P_FLAGS] & PF_AA ? MEGLER_GFX_ANTI_ALIAS : 0) | (a[P_FLAGS] & PF_FILTER ? MEGLER_GFX_FILTER_BITMAP : 0) |
               (a[P_FLAGS] & PF_FAKEBOLD ? MEGLER_GFX_FAKE_BOLD : 0) | (a[P_FLAGS] & PF_RTL ? MEGLER_GFX_TEXT_RTL : 0);
    out->underline = (a[P_FLAGS] & PF_UNDERLINE) != 0;
    out->strike = (a[P_FLAGS] & PF_STRIKE) != 0;
    out->undrawable = (a[P_FLAGS] & PF_UNDRAWABLE) != 0;
    out->alpha_mask = (a[P_FLAGS] & PF_ALPHA_MASK) != 0;
    p->cap = a[P_CAP] == 1 || a[P_CAP] == 2 ? (int)a[P_CAP] : MEGLER_GFX_CAP_BUTT;
    p->join = a[P_JOIN] == 1 || a[P_JOIN] == 2 ? (int)a[P_JOIN] : MEGLER_GFX_JOIN_MITER;
    p->miter_limit = number(mg_f((u32)a[P_MITER]), 4);
    if (!(p->miter_limit > 0)) p->miter_limit = 4;
    p->text_size = number(mg_f((u32)a[P_TEXTSIZE]), 12);
    /* (0 is a size: text that is there and not seen, as apps hide a button's. The shells take none that is not above it.) */
    if (p->text_size == 0) p->text_size = 0.01f;
    if (!(p->text_size > 0)) p->text_size = 12;
    p->text_align = a[P_ALIGN] == 1 || a[P_ALIGN] == 2 ? (int)a[P_ALIGN] : MEGLER_GFX_ALIGN_LEFT;
    p->text_scale_x = number(mg_f((u32)a[P_SCALEX]), 1);
    if (!(p->text_scale_x > 0)) p->text_scale_x = 1;
    p->text_skew_x = number(mg_f((u32)a[P_SKEWX]), 0);
    p->letter_spacing = number(mg_f((u32)a[P_LSPACE]), 0);
    p->blend = blend_number(a[P_XFER]);
    if (a[P_CFMODE] == CF_MATRIX) {
        const float *m = (const float *)(const void *)(a + P_COUNT);
        int i;
        for (i = 0; i < CF_NUMBERS && ints >= P_COUNT_MATRIX && isfinite(m[i]); i++) {}
        if (i == CF_NUMBERS) p->filter_matrix = m;
    } else if (a[P_CFMODE] >= 0) {
        p->filter_mode = blend_number(a[P_CFMODE]);
        out->filter_full = blend_known(a[P_CFMODE]);
    }
    p->filter_color = (u32)a[P_CFCOLOR];
    p->shadow_radius = number(mg_f((u32)a[P_SHRAD]), 0);
    if (!(p->shadow_radius > 0)) p->shadow_radius = 0;
    p->shadow_dx = number(mg_f((u32)a[P_SHDX]), 0);
    p->shadow_dy = number(mg_f((u32)a[P_SHDY]), 0);
    p->shadow_color = (u32)a[P_SHCOL];
    out->blur = number(mg_f((u32)a[P_BLUR]), 0);
    if (!(out->blur > 0)) out->blur = 0;
    out->blur_style = a[P_BLURSTYLE] >= 0 && a[P_BLURSTYLE] <= 3 ? (int)a[P_BLURSTYLE] : 0;
}

static void paint_of(mg_jobj *array, gpaint *out) { paint_unpack((const i32 *)elements(array, 'I', P_COUNT), length_of(array), out); }

/*
 * The paint for one drawing call. False when the call draws nothing: DST
 * leaves the picture as it is, and so does a shape or text whose paint has a
 * shader the framework cannot draw (a RuntimeShader's AGSL): its colours are
 * not known, and the paint's own colour -- opaque black unless set -- is not
 * what it would draw (YouTube's light over its buttons made them black pills,
 * issue #24). A bitmap is drawn all the same, as the shader does not come into
 * it on Android either. `plain` says the paint's own colour is what is drawn
 * (no shader, no bitmap), and then a colour filter is done here.
 */
static bool paint_for(mg_jobj *array, bool plain, gpaint *out)
{
    paint_of(array, out);
    if (out->p.blend == MEGLER_GFX_BLEND_DST) return false;
    if (plain && out->undrawable) return false;
    if (plain && out->p.filter_mode >= 0) {
        out->p.color = filtered(out->filter_full >= 0 ? out->filter_full : out->p.filter_mode, out->p.filter_color, out->p.color);
        out->p.filter_mode = -1;
    }
    if (plain && out->p.filter_matrix) {
        out->p.color = matrixed(out->p.filter_matrix, out->p.color);
        out->p.filter_matrix = NULL;
    }
    return true;
}

/* ------------------------------------------------------------------ paths */

/* Path.meglerFill's second bit: the inverse of the fill rule in the first (MEGLER_GFX_WINDING or MEGLER_GFX_EVEN_ODD). The shell never sees it. */
#define FILL_INVERSE 2

/* What the shell is given (megler.h, draw_path), and what the questions about a path are answered from. */
typedef struct gpath {
    float *v;
    i32 n, cap;
    float sx, sy, cx, cy;              /* where the figure began, and the current point */
    bool any;                          /* something has been put in it */
    bool open;                         /* a figure is begun and not closed */
    i32 segments;                      /* in that figure */
    float fixed[192];
} gpath;

static void path_init(gpath *p)
{
    memset(p, 0, offsetof(gpath, fixed));
    p->v = p->fixed;
    p->cap = (i32)MG_COUNT(p->fixed);
}

static void path_free(gpath *p)
{
    if (p->v != p->fixed) free(p->v);
}

static void path_put(gpath *p, int verb, const float *xy, int count)
{
    if (p->n + 1 + count > p->cap) {
        /* (`count` is a whole built path's in path_append, not a verb's few: twice the room may not be enough.) */
        i32 cap = p->cap * 2 + 64;
        float *v;
        if (cap < p->n + 1 + count) cap = p->n + 1 + count + 64;
        v = (float *)mg_alloc(sizeof(float) * (size_t)cap);
        memcpy(v, p->v, sizeof(float) * (size_t)p->n);
        path_free(p);
        p->v = v;
        p->cap = cap;
    }
    p->v[p->n++] = (float)verb;
    if (count) memcpy(p->v + p->n, xy, sizeof(float) * (size_t)count);
    p->n += count;
}

static void path_move(gpath *p, float x, float y)
{
    float xy[2];
    xy[0] = x;
    xy[1] = y;
    path_put(p, MEGLER_GFX_PATH_MOVE, xy, 2);
    p->sx = p->cx = x;
    p->sy = p->cy = y;
    p->any = p->open = true;
    p->segments = 0;
}

/*
 * A segment is about to be added, and needs a figure to be added to. A path
 * that starts with a line starts at (0, 0), as Android's does; after a close
 * the next figure starts where the closed one did.
 */
static void path_segment(gpath *p)
{
    if (!p->any) path_move(p, 0, 0);
    else if (!p->open) path_move(p, p->cx, p->cy);
    p->segments++;
}

static void path_line(gpath *p, float x, float y)
{
    float xy[2];
    path_segment(p);
    xy[0] = x;
    xy[1] = y;
    path_put(p, MEGLER_GFX_PATH_LINE, xy, 2);
    p->cx = x;
    p->cy = y;
}

static void path_quad(gpath *p, float x1, float y1, float x, float y)
{
    float xy[4];
    path_segment(p);
    xy[0] = x1;
    xy[1] = y1;
    xy[2] = x;
    xy[3] = y;
    path_put(p, MEGLER_GFX_PATH_QUAD, xy, 4);
    p->cx = x;
    p->cy = y;
}

static void path_cubic(gpath *p, float x1, float y1, float x2, float y2, float x, float y)
{
    float xy[6];
    path_segment(p);
    xy[0] = x1;
    xy[1] = y1;
    xy[2] = x2;
    xy[3] = y2;
    xy[4] = x;
    xy[5] = y;
    path_put(p, MEGLER_GFX_PATH_CUBIC, xy, 6);
    p->cx = x;
    p->cy = y;
}

static void path_close(gpath *p)
{
    if (!p->open) return;
    /* A figure of one point has nothing to close; the next segment still starts a figure of its own from there. */
    if (p->segments) path_put(p, MEGLER_GFX_PATH_CLOSE, NULL, 0);
    p->cx = p->sx;
    p->cy = p->sy;
    p->open = false;
}

/* Another built path's figures after this one's. A built path is verbs, each with its numbers after it, as path_put writes
   them: the whole of it goes in as its first verb with everything after that as the verb's numbers. */
static void path_append(gpath *p, const gpath *q)
{
    if (q->n) path_put(p, (int)q->v[0], q->v + 1, q->n - 1);
}

static void path_rect(gpath *p, float l, float t, float r, float b)
{
    path_move(p, l, t);
    path_line(p, r, t);
    path_line(p, r, b);
    path_line(p, l, b);
    path_close(p);
}

/* How far along its tangents a cubic's control points lie to make a quarter of a circle of radius one. */
#define QUARTER 0.5522847f

/* The ellipse in a rectangle, clockwise as seen with y down, from three o'clock. */
static void path_oval(gpath *p, float l, float t, float r, float b)
{
    float cx = (l + r) / 2, cy = (t + b) / 2, rx = (r - l) / 2, ry = (b - t) / 2, kx = rx * QUARTER, ky = ry * QUARTER;
    path_move(p, cx + rx, cy);
    path_cubic(p, cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry);
    path_cubic(p, cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy);
    path_cubic(p, cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry);
    path_cubic(p, cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy);
    path_close(p);
}

/*
 * A rounded rectangle's radii as Android's Skia takes them (SkRRect::setRectXY, setRectRadii): where the radii along a side
 * add up to more than its length, every radius is scaled down by the one factor that makes the tightest side fit (the CSS
 * rule for overlapping curves), so that a radius larger than a tall, narrow rectangle allows gives it round ends -- a
 * capsule -- and not the ellipse of each radius cut to half its own side, as they were cut here. The Google app's Gemini
 * screen (17.6.63) has capsules of its emphasis colour beside its suggestions, with a corner radius larger than their
 * width: they were drawn as ellipses (an "arch" where the row cuts one). rx, ry: the top left, top right, bottom right and
 * bottom left corners'; a corner without both radii is square, and all are where one is not finite, as Skia's.
 */
static void rrect_fit(float w, float h, float *rx, float *ry)
{
    double scale = 1, s;
    int i;
    for (i = 0; i < 4; i++)
        if (!isfinite(rx[i]) || !isfinite(ry[i])) {
            for (i = 0; i < 4; i++) rx[i] = ry[i] = 0;
            return;
        }
    for (i = 0; i < 4; i++)
        if (!(rx[i] > 0) || !(ry[i] > 0)) rx[i] = ry[i] = 0;
    if ((s = (double)rx[0] + rx[1]) > w) scale = fmin(scale, w / s);
    if ((s = (double)ry[1] + ry[2]) > h) scale = fmin(scale, h / s);
    if ((s = (double)rx[2] + rx[3]) > w) scale = fmin(scale, w / s);
    if ((s = (double)ry[3] + ry[0]) > h) scale = fmin(scale, h / s);
    if (scale < 1)
        for (i = 0; i < 4; i++) {
            rx[i] = (float)(rx[i] * scale);
            ry[i] = (float)(ry[i] * scale);
        }
}

/* A rectangle with a quarter ellipse at each corner: (rx, ry) for the top left, top right, bottom right, bottom left, as Android's addRoundRect(float[8]). */
static void path_round_rect(gpath *p, float l, float t, float r, float b, const float *rad)
{
    float rx[4], ry[4], w, h;
    int i;
    if (l > r) {
        w = l;
        l = r;
        r = w;
    }
    if (t > b) {
        h = t;
        t = b;
        b = h;
    }
    w = r - l;
    h = b - t;
    for (i = 0; i < 4; i++) {
        rx[i] = rad[2 * i];
        ry[i] = rad[2 * i + 1];
    }
    rrect_fit(w, h, rx, ry);
    path_move(p, l + rx[0], t);
    path_line(p, r - rx[1], t);
    path_cubic(p, r - rx[1] + rx[1] * QUARTER, t, r, t + ry[1] - ry[1] * QUARTER, r, t + ry[1]);
    path_line(p, r, b - ry[2]);
    path_cubic(p, r, b - ry[2] + ry[2] * QUARTER, r - rx[2] + rx[2] * QUARTER, b, r - rx[2], b);
    path_line(p, l + rx[3], b);
    path_cubic(p, l + rx[3] - rx[3] * QUARTER, b, l, b - ry[3] + ry[3] * QUARTER, l, b - ry[3]);
    path_line(p, l, t + ry[0]);
    path_cubic(p, l, t + ry[0] - ry[0] * QUARTER, l + rx[0] - rx[0] * QUARTER, t, l + rx[0], t);
    path_close(p);
}

/*
 * An arc of the ellipse in a rectangle: from `start` degrees through `sweep`
 * degrees, 0 at three o'clock and positive clockwise as seen with y down.
 * It begins a figure when `move` says so or nothing is there yet, and is
 * otherwise joined to the current point by a line. A whole turn or more is
 * the whole ellipse, after which the current point is the arc's start, as
 * the original leaves it.
 */
static void path_arc(gpath *p, float l, float t, float r, float b, float start, float sweep, bool move)
{
    double cx = ((double)l + r) / 2, cy = ((double)t + b) / 2, rx = ((double)r - l) / 2, ry = ((double)b - t) / 2;
    double a = (double)start * 3.14159265358979323846 / 180, whole_sweep = (double)sweep * 3.14159265358979323846 / 180, step, k;
    float x0, y0;
    int pieces, i;
    if (!(rx > 0) || !(ry > 0) || !isfinite(start) || !isfinite(sweep)) return;
    x0 = (float)(cx + rx * cos(a));
    y0 = (float)(cy + ry * sin(a));
    if (move || !p->any) path_move(p, x0, y0);
    else path_line(p, x0, y0);
    if (fabs((double)sweep) >= 360) {
        path_oval(p, l, t, r, b);
        path_move(p, x0, y0);
        return;
    }
    if (sweep == 0) return;
    /* Pieces of a quarter turn at most, each one cubic: off the true arc by less than three parts in ten thousand of the radius. */
    pieces = (int)ceil(fabs((double)sweep) / 90);
    step = whole_sweep / pieces;
    k = 4.0 / 3.0 * tan(step / 4);
    for (i = 0; i < pieces; i++) {
        double a1 = a + step, c0 = cos(a), s0 = sin(a), c1 = cos(a1), s1 = sin(a1);
        path_cubic(p, (float)(cx + rx * (c0 - k * s0)), (float)(cy + ry * (s0 + k * c0)), (float)(cx + rx * (c1 + k * s1)),
                   (float)(cy + ry * (s1 - k * c1)), (float)(cx + rx * c1), (float)(cy + ry * s1));
        a = a1;
    }
}

static void map_point(const float *m, float x, float y, float *ox, float *oy)
{
    *ox = m[0] * x + m[1] * y + m[2];
    *oy = m[3] * x + m[4] * y + m[5];
}

/* How many coordinates follow each verb of a built path. */
static int verb_floats(int verb) { return verb == MEGLER_GFX_PATH_QUAD ? 4 : verb == MEGLER_GFX_PATH_CUBIC ? 6 : verb == MEGLER_GFX_PATH_CLOSE ? 0 : 2; }

/* Everything in the path so far through a matrix: Path.transform, which the framework records as an operation. */
static void path_transform(gpath *p, const float *m)
{
    i32 i = 0, k;
    while (i < p->n) {
        int count = verb_floats((int)p->v[i++]);
        for (k = 0; k < count; k += 2) map_point(m, p->v[i + k], p->v[i + k + 1], &p->v[i + k], &p->v[i + k + 1]);
        i += count;
    }
    map_point(m, p->sx, p->sy, &p->sx, &p->sy);
    map_point(m, p->cx, p->cy, &p->cx, &p->cy);
}

enum {
    OP_MOVE, OP_LINE, OP_QUAD, OP_CUBIC, OP_CLOSE, OP_ARC, OP_RECT, OP_OVAL, OP_RRECT, OP_TRANSFORM, OP_RMOVE, OP_RLINE, OP_RQUAD, OP_RCUBIC, OP_RRECT8,
    OP_SUB, OP_COUNT
};

/* How deep paths added to paths are built as their own (OP_SUB); deeper, a sub-path's stream is taken as this one's. */
#define SUB_DEPTH 32

/*
 * The framework's stream of operations into figures. It follows the original
 * step by step, its oddities included, since the Java keeps its own idea of
 * the last point beside it: a rectangle leaves that point at its (l, t), an
 * oval leaves it alone, and the direction flags of the oval and the round
 * rectangles are not used. A stream that ends in the middle of an operation,
 * or holds a number that is no operation, ends there.
 *
 * A transform (Path.transform, offset) maps everything built before it. A path
 * added to this one with a matrix or an offset, or one that was transformed
 * itself, is a sub-path (OP_SUB, its length, its own stream): built on its own,
 * its transforms its own, and its figures put after this one's, the current
 * point and figure from there on its. Path.addPath put the added path's stream
 * and its transform after this one's, and the transform moved this one's
 * figures too: Lottie puts a group's shapes into one path with the group's
 * matrix, and VK's pause button had its first bar moved by the group's offset
 * twice (one bar where it belongs, the other below it and to its right).
 */
static void path_build_at(gpath *p, const float *f, i32 n, int depth);

static void path_build(gpath *p, const float *f, i32 n) { path_build_at(p, f, n, 0); }

static void path_build_at(gpath *p, const float *f, i32 n, int depth)
{
    static const int operands[OP_COUNT] = { 2, 2, 4, 6, 0, 7, 5, 5, 7, 6, 2, 2, 4, 6, 13, 1 };
    float lx = 0, ly = 0, ox, oy, rad[8];
    i32 i = 0;
    int op, k;
    path_init(p);
    while (i < n) {
        if (!(f[i] >= 0 && f[i] < OP_COUNT)) break;
        op = (int)f[i++];
        if (i + operands[op] > n) break;
        if (op == OP_SUB) {
            const float len = f[i];
            gpath q;
            if (!(len >= 0 && len <= (float)(n - i - 1))) break;
            if (depth >= SUB_DEPTH) {
                /* (Too deep: its stream goes on as this one's.) */
                i++;
                continue;
            }
            path_build_at(&q, f + i + 1, (i32)len, depth + 1);
            if (q.any) {
                path_append(p, &q);
                p->sx = q.sx;
                p->sy = q.sy;
                p->cx = lx = q.cx;
                p->cy = ly = q.cy;
                p->any = true;
                p->open = q.open;
                p->segments = q.segments;
            }
            path_free(&q);
            i += 1 + (i32)len;
            continue;
        }
        ox = op >= OP_RMOVE && op <= OP_RCUBIC ? lx : 0;
        oy = op >= OP_RMOVE && op <= OP_RCUBIC ? ly : 0;
        switch (op) {
        case OP_MOVE:
        case OP_RMOVE:
            lx = f[i] + ox;
            ly = f[i + 1] + oy;
            path_move(p, lx, ly);
            break;
        case OP_LINE:
        case OP_RLINE:
            lx = f[i] + ox;
            ly = f[i + 1] + oy;
            path_line(p, lx, ly);
            break;
        case OP_QUAD:
        case OP_RQUAD:
            path_quad(p, f[i] + ox, f[i + 1] + oy, f[i + 2] + ox, f[i + 3] + oy);
            lx = p->cx;
            ly = p->cy;
            break;
        case OP_CUBIC:
        case OP_RCUBIC:
            path_cubic(p, f[i] + ox, f[i + 1] + oy, f[i + 2] + ox, f[i + 3] + oy, f[i + 4] + ox, f[i + 5] + oy);
            lx = p->cx;
            ly = p->cy;
            break;
        case OP_CLOSE:
            if (p->any) {
                path_close(p);
                lx = p->cx;
                ly = p->cy;
            }
            break;
        case OP_ARC:
            path_arc(p, f[i], f[i + 1], f[i + 2], f[i + 3], f[i + 4], f[i + 5], f[i + 6] != 0);
            lx = p->cx;
            ly = p->cy;
            break;
        case OP_RECT: {
            float l = f[i], t = f[i + 1], r = f[i + 2], b = f[i + 3];
            if (f[i + 4] != 0) {
                path_move(p, l, t);
                path_line(p, l, b);
                path_line(p, r, b);
                path_line(p, r, t);
                path_close(p);
            } else {
                path_rect(p, l < r ? l : r, t < b ? t : b, l < r ? r : l, t < b ? b : t);
            }
            lx = l;
            ly = t;
            break;
        }
        case OP_OVAL:
            path_oval(p, f[i] < f[i + 2] ? f[i] : f[i + 2], f[i + 1] < f[i + 3] ? f[i + 1] : f[i + 3], f[i] < f[i + 2] ? f[i + 2] : f[i],
                      f[i + 1] < f[i + 3] ? f[i + 3] : f[i + 1]);
            break;
        case OP_RRECT:
            for (k = 0; k < 8; k++) rad[k] = f[i + 4 + (k & 1)];
            path_round_rect(p, f[i], f[i + 1], f[i + 2], f[i + 3], rad);
            break;
        case OP_RRECT8:
            path_round_rect(p, f[i], f[i + 1], f[i + 2], f[i + 3], f + i + 4);
            break;
        default: /* OP_TRANSFORM */
            path_transform(p, f + i);
            map_point(f + i, lx, ly, &lx, &ly);
            break;
        }
        i += operands[op];
    }
}

/* Whether anything of it would be drawn: at least one line or curve. */
static bool path_draws(const gpath *p)
{
    i32 i = 0;
    while (i < p->n) {
        int verb = (int)p->v[i++];
        if (verb != MEGLER_GFX_PATH_MOVE) return true;
        i += 2;
    }
    return false;
}

typedef struct gbox {
    float l, t, r, b;
    bool any;
} gbox;

static void box_x(gbox *o, float x)
{
    if (x < o->l) o->l = x;
    if (x > o->r) o->r = x;
}

static void box_y(gbox *o, float y)
{
    if (y < o->t) o->t = y;
    if (y > o->b) o->b = y;
}

static void box_point(gbox *o, float x, float y)
{
    if (!o->any) {
        o->l = o->r = x;
        o->t = o->b = y;
        o->any = true;
        return;
    }
    box_x(o, x);
    box_y(o, y);
}

/* r cut down to clip; whether anything is left. */
static bool rect_and(float *r, const float *clip)
{
    if (clip[0] > r[0]) r[0] = clip[0];
    if (clip[1] > r[1]) r[1] = clip[1];
    if (clip[2] < r[2]) r[2] = clip[2];
    if (clip[3] < r[3]) r[3] = clip[3];
    return r[2] > r[0] && r[3] > r[1];
}

static void box_add(gbox *o, const float *r)
{
    if (!(r[2] > r[0]) || !(r[3] > r[1])) return;
    if (!o->any) {
        o->l = r[0];
        o->t = r[1];
        o->r = r[2];
        o->b = r[3];
        o->any = true;
        return;
    }
    if (r[0] < o->l) o->l = r[0];
    if (r[1] < o->t) o->t = r[1];
    if (r[2] > o->r) o->r = r[2];
    if (r[3] > o->b) o->b = r[3];
}

static void box_add_box(gbox *o, const gbox *b)
{
    float r[4];
    if (!b->any) return;
    r[0] = b->l;
    r[1] = b->t;
    r[2] = b->r;
    r[3] = b->b;
    box_add(o, r);
}

/* Where one coordinate of a Bezier turns round between its ends, if it does: the points that can lie outside the end points' box. */
static int bezier_turns(int order, const float *v, double *at)
{
    int count = 0;
    if (order == 2) {
        double den = (double)v[0] - 2.0 * v[1] + v[2];
        if (den != 0) at[count++] = ((double)v[0] - v[1]) / den;
    } else {
        double a = -(double)v[0] + 3.0 * v[1] - 3.0 * v[2] + v[3], b = 2.0 * ((double)v[0] - 2.0 * v[1] + v[2]), k = (double)v[1] - v[0], disc;
        if (fabs(a) < 1e-12) {
            if (b != 0) at[count++] = -k / b;
        } else {
            disc = b * b - 4 * a * k;
            if (disc >= 0) {
                disc = sqrt(disc);
                at[count++] = (-b + disc) / (2 * a);
                at[count++] = (-b - disc) / (2 * a);
            }
        }
    }
    return count;
}

static float bezier_at(int order, const float *v, double t)
{
    double u = 1 - t;
    if (order == 2) return (float)(u * u * v[0] + 2 * u * t * v[1] + t * t * v[2]);
    return (float)(u * u * u * v[0] + 3 * u * u * t * v[1] + 3 * u * t * t * v[2] + t * t * t * v[3]);
}

/* The box round the path's lines and curves themselves, not round the curves' control points. A point nothing is drawn from does not count. */
static void path_bounds(const gpath *p, gbox *o)
{
    float cx = 0, cy = 0, sx = 0, sy = 0, xs[4], ys[4];
    double at[2];
    i32 i = 0;
    int k, turns, count, order;
    memset(o, 0, sizeof(*o));
    while (i < p->n) {
        int verb = (int)p->v[i++];
        const float *q = p->v + i;
        count = verb_floats(verb);
        i += count;
        if (verb == MEGLER_GFX_PATH_MOVE) {
            sx = cx = q[0];
            sy = cy = q[1];
            continue;
        }
        if (verb == MEGLER_GFX_PATH_CLOSE) {
            cx = sx;
            cy = sy;
            continue;
        }
        box_point(o, cx, cy);
        box_point(o, q[count - 2], q[count - 1]);
        if (verb != MEGLER_GFX_PATH_LINE) {
            order = count / 2;
            xs[0] = cx;
            ys[0] = cy;
            for (k = 0; k < order; k++) {
                xs[k + 1] = q[2 * k];
                ys[k + 1] = q[2 * k + 1];
            }
            turns = bezier_turns(order, xs, at);
            for (k = 0; k < turns; k++)
                if (at[k] > 0 && at[k] < 1) box_x(o, bezier_at(order, xs, at[k]));
            turns = bezier_turns(order, ys, at);
            for (k = 0; k < turns; k++)
                if (at[k] > 0 && at[k] < 1) box_y(o, bezier_at(order, ys, at[k]));
        }
        cx = q[count - 2];
        cy = q[count - 1];
    }
}

typedef void (*edge_fn)(void *ctx, float x0, float y0, float x1, float y1);

/*
 * The path as straight edges: a curve is sixteen chords, which is what the
 * original measures a path's length by. `closed` adds the edge that closes
 * every figure left open, for a question about the inside.
 */
static void path_edges(const gpath *p, bool closed, edge_fn fn, void *ctx)
{
    float cx = 0, cy = 0, sx = 0, sy = 0, xs[4], ys[4], px, py, x, y;
    bool open = false;
    i32 i = 0;
    int k, count, order;
    while (i < p->n) {
        int verb = (int)p->v[i++];
        const float *q = p->v + i;
        count = verb_floats(verb);
        i += count;
        if (verb == MEGLER_GFX_PATH_MOVE || verb == MEGLER_GFX_PATH_CLOSE) {
            if (open && (closed || verb == MEGLER_GFX_PATH_CLOSE)) fn(ctx, cx, cy, sx, sy);
            open = false;
            if (verb == MEGLER_GFX_PATH_MOVE) {
                sx = q[0];
                sy = q[1];
            }
            cx = sx;
            cy = sy;
            continue;
        }
        open = true;
        if (verb == MEGLER_GFX_PATH_LINE) {
            fn(ctx, cx, cy, q[0], q[1]);
        } else {
            order = count / 2;
            xs[0] = cx;
            ys[0] = cy;
            for (k = 0; k < order; k++) {
                xs[k + 1] = q[2 * k];
                ys[k + 1] = q[2 * k + 1];
            }
            px = cx;
            py = cy;
            for (k = 1; k <= 16; k++) {
                x = k == 16 ? q[count - 2] : bezier_at(order, xs, k / 16.0);
                y = k == 16 ? q[count - 1] : bezier_at(order, ys, k / 16.0);
                fn(ctx, px, py, x, y);
                px = x;
                py = y;
            }
        }
        cx = q[count - 2];
        cy = q[count - 1];
    }
    if (open && closed) fn(ctx, cx, cy, sx, sy);
}

typedef struct ghit {
    float x, y;
    i32 winding, crossings;
} ghit;

/* A ray from the point to the right: which edges it crosses, and which way they go. */
static void hit_edge(void *ctx, float x0, float y0, float x1, float y1)
{
    ghit *h = (ghit *)ctx;
    if ((y0 <= h->y) == (y1 <= h->y)) return;
    if ((double)x0 + ((double)h->y - y0) * ((double)x1 - x0) / ((double)y1 - y0) <= h->x) return;
    h->winding += y1 > y0 ? 1 : -1;
    h->crossings++;
}

static void length_edge(void *ctx, float x0, float y0, float x1, float y1)
{
    *(double *)ctx += hypot((double)x1 - x0, (double)y1 - y0);
}

/* The path of a native's arguments: the float[] and how much of it counts. False when there is no array. */
static bool path_of(mg_jobj *array, i32 n, gpath *p)
{
    const float *f = (const float *)elements(array, 'F', 0);
    if (!f) return false;
    if (n < 0) n = 0;
    if ((u32)n > length_of(array)) n = (i32)length_of(array);
    path_build(p, f, n);
    return true;
}

/* ---------------------------------------------------------- display lists */

/*
 * A display list: the calls a recording canvas was given, one after
 * another, each a dl_head and what that kind of call carries, a multiple of
 * eight bytes long. It is written once, by its canvas, and read from then on
 * by whoever draws it; it goes when the last of its owners does -- the Java's
 * Picture or the node it was recorded for, and the lists that draw it.
 */
struct gdlist {
    u32 magic;
    i32 refs;
    u8 *ops;
    size_t n, cap;
    i32 width, height;                 /* the size it was recorded at */
    /* What the frame walk (Gfx.damage) worked out once, the list being written no more: the box its own calls draw in, in
       the coordinates it starts in (own_kind 0 not yet, 1 nothing, 2 own, 3 all of the clip), and whether it draws nodes or
       other lists (kids). Read and written by the main thread only. */
    float own[4];
    i32 own_kind;
    bool kids;
};

typedef struct geffect geffect;

/* A RenderNode: the list it draws and what it draws it with, as the Java last handed it over (rnSet). */
typedef struct gnode {
    u32 magic;
    i32 refs;                          /* the Java's RenderNode, and each list that draws the node */
    gdlist *list;                      /* NULL: none recorded, or discarded */
    float left, top, right, bottom;
    float m[6];                        /* its transform, applied after the move to (left, top) */
    float alpha;
    float clip[4];                     /* setClipRect's rectangle, in the node's own coordinates */
    float outline[4], radius;          /* the outline's rectangle and corner radius (outline_kind 1) */
    float *outline_path;               /* the outline's path, built (outline_kind 2) */
    i32 outline_n, outline_fill, outline_kind;
    i32 flags;                         /* RN_* */
    i32 layer_alpha;                   /* 0..255: the alpha a layer of the node is put on with */
    i32 layer_paint[P_COUNT_MATRIX];            /* the layer's paint, as Paint.mP (RN_LAYER_PAINT); zeros after it when it has no colour matrix */
    geffect *fx;                       /* what is made of its picture before it is put on (rnEffect), or NULL */
    float fx_fewer;                    /* on how many pixels each way its programs were run for what is on the screen (fx_fewer); 0: none was */
    u32 ver;                           /* one more each time rnSet changes a property, and at rnDiscard */
    /* What its shadow is drawn from (shade_of): how high it stands (elevation and translationZ), its outline's alpha and the two
       shadows' colours (rnShadow); and its outline as the caster: none, a rectangle with round corners, or another shape and its box. */
    float z, cast_alpha;
    u32 ambient, spot;
    i32 cast_kind;                     /* CAST_* */
    mg_shade_box cast;
    u32 outline_sum;                   /* its path's numbers, summed: what tells another shape */
    struct gshaded *shaded;            /* where the frame walk last found its shadow; the main thread's */
    /*
     * Where the frame walk (Gfx.damage) last found the node drawn: its list then (held), its properties' ver, the matrix
     * and the clip it was drawn with, the box on the screen it drew in, and the walk's number then (seen_multi: found twice
     * in that walk). All of it the main thread's; the render thread reads the seen box while no walk runs (node_play).
     *
     * `defer`: a View's own node whose whole box was invalidated, what changed in it left to the walk (rnDefer). Once a
     * list is recorded for it after the invalidation -- `ends`, the lists recorded for it, kept or not, beyond defer_min --
     * the walk compares that list with the one it saw. An invalidation made while its list was being recorded (an
     * animation's, from its draw) is for the list recorded after that one: defer_max, the last of them.
     */
    gdlist *seen_list;
    u32 seen_ver, seen_no;
    float seen_m[6], seen_clip[4], seen_box[4];
    bool seen, seen_any, seen_whole, seen_multi, defer;
    u32 ends, defer_min, defer_max;
} gnode;

/* gnode.flags, as the Java packs them (android.graphics.RenderNode, Megler's overlay). RN_VIEW: a View's own node (its list
   the view's drawing), whose changes the View's invalidations say. */
enum { RN_IDENTITY = 1, RN_CLIP_BOUNDS = 2, RN_CLIP_RECT = 4, RN_CLIP_OUTLINE = 8, RN_LAYER = 16, RN_LAYER_PAINT = 32, RN_VIEW = 64 };

/* gnode.cast_kind. */
enum { CAST_NONE, CAST_ROUND, CAST_SHAPE };

typedef struct dl_head {
    u16 kind;
    u16 matrix;                        /* 1: the call's paint has a colour matrix, its 20 numbers the last bytes of the call (op_matrix) */
    u32 size;                          /* of the whole call, this head included */
} dl_head;

enum {
    DL_SAVE = 1, DL_SAVE_LAYER, DL_RESTORE, DL_MATRIX, DL_CLIP_RECT, DL_CLIP_PATH, DL_COLOR, DL_RECT, DL_RRECT, DL_OVAL, DL_PATH, DL_LINES,
    DL_BITMAP, DL_BITMAP_M, DL_TEXT, DL_NODE, DL_LIST, DL_TEXTURE, DL_SHADOW, DL_MESH
};

/* A shader as a call drew with it: the shader, and the local matrix it had then. */
typedef struct gshot {
    gshader *sh;
    float m[6];
    bool has_m;
} gshot;

typedef struct dl_layer {
    dl_head h;
    float bounds[4];
    i32 bounded, alpha, blend;
    float blur[3];                     /* radius x, radius y, clamp: a blurred layer's (cv_save), when blurred */
    i32 blurred;
    i32 filter_mode;                   /* its colour filter (cv_save_layer): -1 for none, or a matrix's (h.matrix) */
    u32 filter_color;
} dl_layer;

typedef struct dl_matrix {
    dl_head h;
    float m[6];
    i32 set;
} dl_matrix;

typedef struct dl_rect {               /* DL_CLIP_RECT (r[0..3], op), DL_RECT and DL_OVAL (r[0..3]), DL_RRECT (r[0..5]) */
    dl_head h;
    float r[6];
    i32 op;
    gpaint p;
    gshot s;
} dl_rect;

typedef struct dl_path {               /* DL_CLIP_PATH (fill, op), DL_PATH (fill, p, s), DL_LINES (points, p, s); n floats follow */
    dl_head h;
    i32 fill, op, points, n;
    gpaint p;
    gshot s;
} dl_path;

typedef struct dl_color {
    dl_head h;
    u32 color;
    i32 blend;
} dl_color;

typedef struct dl_texture {            /* DL_TEXTURE: a picture the shell keeps on the graphics processor (draw_texture) */
    dl_head h;
    i32 id, alpha;
    float dst[4];
    i32 version;                       /* a web page's: the pages' pictures drawn till then (g_pages_drawn); 0 for the others */
} dl_texture;

typedef struct dl_bitmap {             /* DL_BITMAP (src, dst), DL_BITMAP_M (m) */
    dl_head h;
    gbitmap *b;
    u32 version;                       /* the bitmap's when recorded: a list recorded again over new pixels is not the same list */
    float src[4], dst[4], m[6];
    gpaint p;
} dl_bitmap;

typedef struct dl_text {               /* count UTF-16 units follow */
    dl_head h;
    float x, y;
    void *face;
    i32 count;
    gpaint p;
    gshot s;
} dl_text;

typedef struct dl_node {
    dl_head h;
    gnode *node;
} dl_node;

typedef struct dl_list {
    dl_head h;
    gdlist *list;
} dl_list;

/*
 * DL_SHADOW: the shadow of a node that stands higher than what is drawn here (gnode.z), where the node itself is drawn later. How
 * high, its outline and the colours are the node's, as they are when the list is drawn; `alpha` what the node is drawn with
 * beside its own (a View's), and `cut` what is left of the outline (`cuts`: a View's setClipBounds, a circular reveal).
 */
typedef struct dl_shadow {
    dl_head h;
    gnode *node;
    float alpha;
    i32 cuts;
    mg_shade_box cut;
} dl_shadow;

typedef struct gmesh_shot gmesh_shot;

typedef struct dl_mesh {
    dl_head h;
    gmesh_shot *shot;
    i32 mesh_blend;
    gpaint p;
    gshot s;
    gbitmap *bm;
    u32 bm_version;
    i32 tile_x, tile_y, filter;
    mg_agsl *paint_rs;
    i32 has_inv;
    float inv[6];
} dl_mesh;

/* How deep nodes and lists may be drawn inside each other: deeper is taken for a list that draws itself. */
#define DL_DEPTH 200

static u64 g_dl_bytes;
static u32 g_dl_count, g_rn_count;

static gdlist *dl_new(i32 width, i32 height)
{
    gdlist *l = (gdlist *)mg_alloc(sizeof(*l));
    l->magic = DL_MAGIC;
    l->refs = 1;
    l->width = width;
    l->height = height;
    mg_lock_acquire(&g_lock);
    g_dl_count++;
    mg_lock_release(&g_lock);
    return l;
}

static gdlist *dl_of(i64 h)
{
    gdlist *l = (gdlist *)pointer(h);
    return l && l->magic == DL_MAGIC ? l : NULL;
}

static gnode *rn_of(i64 h)
{
    gnode *n = (gnode *)pointer(h);
    return n && n->magic == RN_MAGIC ? n : NULL;
}

static void dl_ref(gdlist *l)
{
    mg_lock_acquire(&g_lock);
    l->refs++;
    mg_lock_release(&g_lock);
}

static void rn_ref(gnode *n)
{
    mg_lock_acquire(&g_lock);
    n->refs++;
    mg_lock_release(&g_lock);
}

static void rn_unref(gnode *n);
static void fx_unref(geffect *e);
static void mshot_unref(gmesh_shot *s);

/* The last owner is gone: what the list refers to is let go of, and the list goes. */
static void dl_unref(gdlist *l)
{
    size_t at;
    bool last;
    if (!l) return;
    mg_lock_acquire(&g_lock);
    last = --l->refs == 0;
    if (last) {
        g_dl_bytes -= l->cap;
        g_dl_count--;
    }
    mg_lock_release(&g_lock);
    if (!last) return;
    for (at = 0; at < l->n; at += ((const dl_head *)(const void *)(l->ops + at))->size) {
        const dl_head *h = (const dl_head *)(const void *)(l->ops + at);
        switch (h->kind) {
        case DL_RECT:
        case DL_RRECT:
        case DL_OVAL:
            if (((const dl_rect *)h)->s.sh) sh_unref(((const dl_rect *)h)->s.sh);
            break;
        case DL_PATH:
        case DL_LINES:
            if (((const dl_path *)h)->s.sh) sh_unref(((const dl_path *)h)->s.sh);
            break;
        case DL_TEXT:
            if (((const dl_text *)h)->s.sh) sh_unref(((const dl_text *)h)->s.sh);
            break;
        case DL_BITMAP:
        case DL_BITMAP_M: bm_unref(((const dl_bitmap *)h)->b); break;
        case DL_NODE: rn_unref(((const dl_node *)h)->node); break;
        case DL_SHADOW: rn_unref(((const dl_shadow *)h)->node); break;
        case DL_LIST: dl_unref(((const dl_list *)h)->list); break;
        case DL_MESH: {
            const dl_mesh *o = (const dl_mesh *)h;
            mshot_unref(o->shot);
            if (o->s.sh) sh_unref(o->s.sh);
            if (o->bm) bm_unref(o->bm);
            if (o->paint_rs) mg_agsl_free(o->paint_rs);
            break;
        }
        default: break;
        }
    }
    l->magic = 0;
    free(l->ops);
    free(l);
}

static void rn_unref(gnode *n)
{
    bool last;
    mg_lock_acquire(&g_lock);
    last = --n->refs == 0;
    if (last) g_rn_count--;
    mg_lock_release(&g_lock);
    if (!last) return;
    dl_unref(n->list);
    dl_unref(n->seen_list);
    fx_unref(n->fx);
    free(n->outline_path);
    n->magic = 0;
    free(n);
}

/* Room for one more call of `size` bytes and `extra` after them, zeroed, its head filled in. Valid until the next. */
static void *dl_put(gdlist *l, int kind, size_t size, size_t extra)
{
    size_t whole = (size + extra + 7) & ~(size_t)7;
    dl_head *h;
    if (l->n + whole > l->cap) {
        size_t cap = l->cap * 2 > l->n + whole ? l->cap * 2 : l->n + whole + 256;
        l->ops = (u8 *)mg_realloc(l->ops, cap);
        mg_lock_acquire(&g_lock);
        g_dl_bytes += cap - l->cap;
        mg_lock_release(&g_lock);
        /* The collector counts it as it counts pixels: a RenderNode or a Picture let go of is what frees it. */
        mg_dvm_gc_native((i64)(cap - l->cap));
        l->cap = cap;
    }
    h = (dl_head *)(void *)(l->ops + l->n);
    memset(h, 0, whole);
    h->kind = (u16)kind;
    h->size = (u32)whole;
    l->n += whole;
    return h;
}

/*
 * A colour matrix is kept as the last bytes of the call that is drawn with it, and the paint in the call without it: lists are
 * compared byte by byte (diff_pass), and a pointer would say nothing of what it points to. `extra` as dl_put's.
 */
static void *dl_put_paint(gdlist *l, int kind, size_t size, size_t extra, const float *matrix)
{
    dl_head *h = (dl_head *)dl_put(l, kind, size, extra + (matrix ? sizeof(float) * CF_NUMBERS : 0));
    if (matrix) {
        h->matrix = 1;
        memcpy((u8 *)h + h->size - sizeof(float) * CF_NUMBERS, matrix, sizeof(float) * CF_NUMBERS);
    }
    return h;
}

static const float *op_matrix(const dl_head *h)
{
    return h->matrix ? (const float *)(const void *)((const u8 *)h + h->size - sizeof(float) * CF_NUMBERS) : NULL;
}

/* The paint in a call put with dl_put_paint, and that paint again when the call is drawn. */
static void op_paint_keep(gpaint *in, const gpaint *p)
{
    *in = *p;
    in->p.filter_matrix = NULL;
}

static gpaint op_paint(const dl_head *h, const gpaint *in)
{
    gpaint p = *in;
    p.p.filter_matrix = op_matrix(h);
    return p;
}

/* The shader of a call being recorded, as it is now. */
static void shot_of(gshader *s, gshot *out)
{
    memset(out, 0, sizeof(*out));
    if (!s) return;
    sh_ref(s);
    out->sh = s;
    out->has_m = s->has_m;
    memcpy(out->m, s->m, sizeof(out->m));
}

/* Before a recorded call is drawn again: its shader given the matrix it had then, when it has another now. True when it was. */
static bool shot_on(const gshot *s)
{
    gshader *sh = s->sh;
    if (!sh || !G.shader_matrix || (sh->has_m == s->has_m && (!s->has_m || !memcmp(sh->m, s->m, sizeof(s->m))))) return false;
    GFX(G.shader_matrix(G.user, sh->host, s->has_m ? s->m : NULL));
    return true;
}

/* And after it: the shader's own matrix back. */
static void shot_off(const gshot *s, bool was)
{
    if (was) GFX(G.shader_matrix(G.user, s->sh->host, s->sh->has_m ? s->sh->m : NULL));
}

/* --------------------------------------------------------------- canvases */

static gcanvas *cv_of(i64 h)
{
    gcanvas *v = (gcanvas *)pointer(h);
    return v && v->magic == CV_MAGIC ? v : NULL;
}

static gstate *cv_state(gcanvas *v) { return &v->st[v->depth]; }

static void matrix_identity(float *m)
{
    m[0] = m[4] = 1;
    m[1] = m[2] = m[3] = m[5] = 0;
}

/* a then b as one matrix: a point goes through b first. That is Android's preConcat(b) on a. */
static void matrix_concat(const float *a, const float *b, float *out)
{
    float r[6];
    r[0] = a[0] * b[0] + a[1] * b[3];
    r[1] = a[0] * b[1] + a[1] * b[4];
    r[2] = a[0] * b[2] + a[1] * b[5] + a[2];
    r[3] = a[3] * b[0] + a[4] * b[3];
    r[4] = a[3] * b[1] + a[4] * b[4];
    r[5] = a[3] * b[2] + a[4] * b[5] + a[5];
    memcpy(out, r, sizeof(r));
}

static bool matrix_invert(const float *m, float *out)
{
    double det = (double)m[0] * m[4] - (double)m[1] * m[3];
    if (!(fabs(det) > 1e-30)) return false;
    out[0] = (float)(m[4] / det);
    out[1] = (float)(-m[1] / det);
    out[3] = (float)(-m[3] / det);
    out[4] = (float)(m[0] / det);
    out[2] = (float)(((double)m[1] * m[5] - (double)m[4] * m[2]) / det);
    out[5] = (float)(((double)m[3] * m[2] - (double)m[0] * m[5]) / det);
    return true;
}

/* The bounding box of a rectangle through a matrix. */
static void matrix_box(const float *m, float l, float t, float r, float b, float *out)
{
    gbox o;
    float x, y;
    memset(&o, 0, sizeof(o));
    map_point(m, l, t, &x, &y);
    box_point(&o, x, y);
    map_point(m, r, t, &x, &y);
    box_point(&o, x, y);
    map_point(m, r, b, &x, &y);
    box_point(&o, x, y);
    map_point(m, l, b, &x, &y);
    box_point(&o, x, y);
    out[0] = o.l;
    out[1] = o.t;
    out[2] = o.r;
    out[3] = o.b;
}

static void clip_intersect(gstate *s, const float *box)
{
    if (box[0] > s->clip[0]) s->clip[0] = box[0];
    if (box[1] > s->clip[1]) s->clip[1] = box[1];
    if (box[2] < s->clip[2]) s->clip[2] = box[2];
    if (box[3] < s->clip[3]) s->clip[3] = box[3];
    if (!(s->clip[0] < s->clip[2]) || !(s->clip[1] < s->clip[3])) s->empty = true;
}

/* A rectangle cut out of the clip changes the clip's box only when it takes a whole side of it away. */
static void clip_difference(gstate *s, const float *box)
{
    bool wide = box[0] <= s->clip[0] && box[2] >= s->clip[2], tall = box[1] <= s->clip[1] && box[3] >= s->clip[3];
    if (wide && tall) s->empty = true;
    else if (wide && box[1] <= s->clip[1] && box[3] > s->clip[1]) s->clip[1] = box[3];
    else if (wide && box[3] >= s->clip[3] && box[1] < s->clip[3]) s->clip[3] = box[1];
    else if (tall && box[0] <= s->clip[0] && box[2] > s->clip[0]) s->clip[0] = box[2];
    else if (tall && box[2] >= s->clip[2] && box[0] < s->clip[2]) s->clip[2] = box[0];
}

/* The shell's canvas is given the matrix when it is not the one it has. */
static void cv_send_matrix(gcanvas *v, const float *m)
{
    if (!v->host || memcmp(v->sent, m, sizeof(v->sent)) == 0) return;
    memcpy(v->sent, m, sizeof(v->sent));
    if (HAS(set_matrix)) GFX(G.set_matrix(G.user, v->host, m));
}

/* Whether a drawing call through the canvas now reaches every pixel of the bitmap: nothing saved, so no layer, and nothing taken from the clip. */
static bool cv_whole(gcanvas *v) { return v->depth == 0 && !v->st[0].clipped && !v->st[0].empty; }

/*
 * The shell's canvas is about to change the picture. What other canvases of
 * the same bitmap have drawn is put into the memory first, this one is told
 * when the memory changed behind its back, and the others will be told
 * before they draw again. `replaces`: the call puts a colour of its own in
 * every pixel, so what the memory holds does not matter and the shell is not
 * made to take it back for nothing.
 */
static void cv_changes(gcanvas *v, bool replaces)
{
    gcanvas *o;
    mg_lock_acquire(&g_lock);
    bm_wait_presented(v->bm);
    for (o = v->bm->canvases; o; o = o->next) {
        if (o == v) continue;
        if (o->dirty) {
            if (o->host && G.flush) GFX(G.flush(G.user, o->host));
            o->dirty = false;
            v->stale = true;
        }
        o->stale = true;
        if (!o->closing && o->host && G.canvas_rest && !cv_has_layer(o))
            GFX(G.canvas_rest(G.user, o->host));
    }
    if (v->stale) {
        if (G.touched && !replaces) GFX(G.touched(G.user, v->host));
        v->stale = false;
    }
    v->dirty = true;
    v->bm->version++;
    mg_lock_release(&g_lock);
}

/* Before a drawing call: whether anything can be drawn through the canvas now, and if so the shell's canvas made ready for it. */
static bool cv_draw(gcanvas *v, bool replaces)
{
    if (!v || !v->bm || !v->host || cv_state(v)->empty) return false;
    cv_changes(v, replaces);
    return true;
}

/* How many pixels a layer's blur (radius x, radius y) reaches past what is in it: three of the shell's standard deviations (save_layer_blur). */
static float blur_pixels(const float *m, const float *blur)
{
    float det = m[0] * m[4] - m[1] * m[3], radius = (blur[0] + blur[1]) / 2;
    float scale = (float)sqrt(fabs((double)det));
    return radius > 0 && isfinite(scale) ? (float)ceil(3 * (0.57735f * radius + 0.5f) * scale) + 1 : 0;
}

static void clip_grow(float *clip, float by)
{
    clip[0] -= by;
    clip[1] -= by;
    clip[2] += by;
    clip[3] += by;
}

/*
 * A save, or a layer's: `layer` with its alpha and blend, `blur` (radius x, radius y, clamp) for a layer put onto the
 * picture blurred (save_layer_blur, megler.h): source-over, through save_layer, sharp, where the shell has no blur; and
 * `filter` for one put onto it through a colour filter, the paint that has it (save_layer_paint; save_layer, unfiltered,
 * where the shell has none).
 */
static i32 cv_save_by(gcanvas *v, const float *bounds, bool layer, int alpha, int blend, const float *blur, const megler_gfx_paint *filter)
{
    gstate *s;
    if (v->depth + 1 >= v->cap) {
        v->cap = v->cap * 2 + 8;
        v->st = (gstate *)mg_realloc(v->st, sizeof(gstate) * (size_t)v->cap);
    }
    v->st[v->depth + 1] = v->st[v->depth];
    v->depth++;
    s = cv_state(v);
    s->layer = layer;
    /* (What lies outside the clip by less than the blur reaches is seen inside it: a part of the screen drawn again.) */
    if (layer && blur && G.save_layer_blur && !s->empty) clip_grow(s->clip, blur_pixels(s->m, blur));
    if (bounds) {
        float box[4];
        matrix_box(s->m, bounds[0], bounds[1], bounds[2], bounds[3], box);
        clip_intersect(s, box);
        s->clipped = true;
    }
    if (v->host) {
        /* A layer the shell cannot make is still a save: the restores must go on matching. */
        if (layer && blur && G.save_layer_blur) GFX(G.save_layer_blur(G.user, v->host, bounds, alpha, blur[0], blur[1], blur[2] != 0));
        else if (layer && filter && G.save_layer_paint) GFX(G.save_layer_paint(G.user, v->host, bounds, filter));
        else if (layer && HAS(save_layer)) GFX(G.save_layer(G.user, v->host, bounds, alpha, blur ? MEGLER_GFX_BLEND_SRC_OVER : blend));
        else if (HAS(save)) GFX(G.save(G.user, v->host));
    }
    if (v->rec) {
        if (layer) {
            dl_layer *o = (dl_layer *)dl_put_paint(v->rec, DL_SAVE_LAYER, sizeof(*o), 0, filter ? filter->filter_matrix : NULL);
            if (bounds) memcpy(o->bounds, bounds, sizeof(o->bounds));
            o->bounded = bounds != NULL;
            o->alpha = alpha;
            o->blend = blend;
            o->blurred = blur != NULL;
            if (blur) memcpy(o->blur, blur, sizeof(o->blur));
            o->filter_mode = filter ? filter->filter_mode : -1;
            o->filter_color = filter ? filter->filter_color : 0;
        } else {
            dl_put(v->rec, DL_SAVE, sizeof(dl_head), 0);
        }
    }
    /* What Canvas.save returns: the count before it, the number restoreToCount takes to undo it. */
    return v->depth;
}

static i32 cv_save(gcanvas *v, const float *bounds, bool layer, int alpha, int blend, const float *blur)
{
    return cv_save_by(v, bounds, layer, alpha, blend, blur, NULL);
}

/* A layer by a paint: its alpha, blend and colour filter. */
static i32 cv_save_layer(gcanvas *v, const float *bounds, const megler_gfx_paint *p)
{
    return cv_save_by(v, bounds, true, (int)(p->color >> 24), p->blend, NULL, p->filter_mode >= 0 || p->filter_matrix ? p : NULL);
}

static void cv_restore(gcanvas *v)
{
    bool layer;
    if (v->depth <= 0) return;
    layer = cv_state(v)->layer;
    v->depth--;
    if (v->rec) dl_put(v->rec, DL_RESTORE, sizeof(dl_head), 0);
    if (v->host) {
        /* A layer ending is drawing: it is put onto the picture now. */
        if (layer && v->bm) cv_changes(v, false);
        if (HAS(restore)) GFX(G.restore(G.user, v->host));
        cv_send_matrix(v, cv_state(v)->m);
    }
}

static void cv_free(gcanvas *v)
{
    gcanvas **link;
    /* A recording canvas freed before cvEndRecord: what it recorded goes with it. */
    dl_unref(v->rec);
    v->rec = NULL;
    if (v->bm) {
        mg_lock_acquire(&g_lock);
        v->closing = true;
        mg_lock_release(&g_lock);
    }
    while (v->depth > 0) cv_restore(v);
    mg_lock_acquire(&g_lock);
    if (v->bm) bm_wait_presented(v->bm);
    if (v->bm) {
        for (link = &v->bm->canvases; *link; link = &(*link)->next)
            if (*link == v) {
                *link = v->next;
                break;
            }
    }
    if (v->host) {
        if (v->dirty && G.flush) GFX(G.flush(G.user, v->host));
        if (G.canvas_free) GFX(G.canvas_free(G.user, v->host));
    }
    mg_lock_release(&g_lock);
    v->magic = 0;
    free(v->st);
    free(v);
}

/* ------------------------------------------------------------ Gfx: bitmaps */

N(G_bmNew) { c->ret.j = handle(bm_new_collecting(c->args[0].i, c->args[1].i)); }

N(G_bmFree)
{
    gbitmap *b = bm_of(c->args[0].j);
    if (b) bm_free(b);
}

/*
 * (long bm, int argb): Bitmap.eraseColor. The framework erases the screen's
 * bitmap before every frame and then draws the views into it through its
 * canvas. Where a canvas of the bitmap can do the erasing, it is drawing
 * like the rest; otherwise a shell with a surface of its own would be made
 * to take the whole memory back once a frame, only to draw all over it.
 */
N(G_bmErase)
{
    gbitmap *b = bm_of(c->args[0].j);
    u32 v = premultiplied((u32)c->args[1].i), *row;
    gcanvas *through;
    i32 x, y;
    if (!b) return;
    mg_lock_acquire(&g_lock);
    for (through = b->canvases; through; through = through->next)
        if (through->host && cv_whole(through)) break;
    mg_lock_release(&g_lock);
    if (through && G.draw_color && cv_draw(through, true)) {
        GFX(G.draw_color(G.user, through->host, (u32)c->args[1].i, MEGLER_GFX_BLEND_SRC));
        return;
    }
    bm_settle(b);
    if (!v) {
        memset(b->px, 0, (size_t)b->stride * (size_t)b->h);
    } else {
        for (y = 0; y < b->h; y++) {
            row = bm_row(b, y);
            for (x = 0; x < b->w; x++) row[x] = v;
        }
    }
    bm_changed(b);
}

/*
 * (long bm, int argb): the memory itself made one colour, never through a canvas of the bitmap, which would draw it in the
 * shell and have it read back before memory is next written (the WebView's bitmap, which Chromium draws into directly,
 * android/webkit/WebView.java).
 */
N(G_bmEraseMemory)
{
    gbitmap *b = bm_of(c->args[0].j);
    u32 v = premultiplied((u32)c->args[1].i), *row;
    i32 x, y;
    if (!b) return;
    bm_settle(b);
    if (!v) {
        memset(b->px, 0, (size_t)b->stride * (size_t)b->h);
    } else {
        for (y = 0; y < b->h; y++) {
            row = bm_row(b, y);
            for (x = 0; x < b->w; x++) row[x] = v;
        }
    }
    bm_changed(b);
}

N(G_bmGetPixel)
{
    gbitmap *b = bm_of(c->args[0].j);
    i32 x = c->args[1].i, y = c->args[2].i;
    if (!b || x < 0 || y < 0 || x >= b->w || y >= b->h) return;
    bm_settle(b);
    c->ret.i = (i32)unpremultiplied(bm_row(b, y)[x]);
}

N(G_bmSetPixel)
{
    gbitmap *b = bm_of(c->args[0].j);
    i32 x = c->args[1].i, y = c->args[2].i;
    if (!b || x < 0 || y < 0 || x >= b->w || y >= b->h) return;
    bm_settle(b);
    bm_row(b, y)[x] = premultiplied((u32)c->args[3].i);
    bm_changed(b);
}

/* (long bm, int[] px, int offset, int stride, int x, int y, int w, int h, boolean set): Bitmap.getPixels and setPixels. The stride may be negative. */
N(G_bmPixels)
{
    gbitmap *b = bm_of(c->args[0].j);
    i32 *px = (i32 *)elements(c->args[1].l, 'I', 0);
    i64 len = length_of(c->args[1].l), off = c->args[2].i, stride = c->args[3].i, x = c->args[4].i, y = c->args[5].i, w = c->args[6].i, h = c->args[7].i;
    i64 first, last, r, k;
    bool set = c->args[8].z != 0;
    if (!b || !px || x < 0 || y < 0 || w < 0 || h < 0 || x + w > b->w || y + h > b->h) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "pixels out of bounds");
        return;
    }
    if (!w || !h) return;
    /* The rows' places in the array run evenly from the first to the last, so those two say whether every one is inside it. */
    first = off;
    last = off + (h - 1) * stride;
    if (first < 0 || last < 0 || first + w > len || last + w > len) {
        mg_dvm_throw("java/lang/ArrayIndexOutOfBoundsException", "pixels");
        return;
    }
    bm_settle(b);
    for (r = 0; r < h; r++) {
        u32 *row = bm_row(b, (i32)(y + r)) + (size_t)x;
        i32 *at = px + (size_t)(off + r * stride);
        if (set) {
            for (k = 0; k < w; k++) row[k] = premultiplied((u32)at[k]);
        } else {
            for (k = 0; k < w; k++) at[k] = (i32)unpremultiplied(row[k]);
        }
    }
    if (set) bm_changed(b);
}

/*
 * (long bm, long address, boolean set): all the pixels to or from native
 * memory, as copyPixelsToBuffer and copyPixelsFromBuffer mean them and as GL
 * takes a texture: premultiplied and in Android's order, R, G, B, A. The
 * address is a direct buffer's or a native producer's, with room for all of
 * it; that is the Java's to see to.
 */
N(G_bmRaw)
{
    gbitmap *b = bm_of(c->args[0].j);
    u8 *at = (u8 *)pointer(c->args[1].j);
    if (!b || !at) return;
    bm_settle(b);
    if (c->args[2].z) {
        /* (Taken once: what the app's code fills on this thread while the picture is handed on has an alpha of its own.) */
        const bool opaque = t_raw_opaque;
        t_raw_opaque = false;
        swap_red_blue(b->px, at, (size_t)b->w * (size_t)b->h, opaque);
        bm_changed(b);
        b->opaque_version = opaque ? b->version : 0;
    } else {
        swap_red_blue(at, b->px, (size_t)b->w * (size_t)b->h, false);
    }
}

/* (long bm): every pixel's alpha made 255 and its colours left as they are -- a frame that an opaque TextureView shows,
   whose producer wrote RGBA with alpha 0 (SurfaceTexture.meglerPostRgba). */
N(G_bmOpaque)
{
    gbitmap *b = bm_of(c->args[0].j);
    i32 x, y;
    if (!b) return;
    /* (G_bmRaw made it so a moment ago, and nothing has been written or drawn since.) */
    if (b->opaque_version && b->opaque_version == b->version && !b->canvases) return;
    bm_settle(b);
    for (y = 0; y < b->h; y++) {
        u32 *row = bm_row(b, y);
        x = 0;
#if MG_GFX_NEON
        for (; x + 4 <= b->w; x += 4) vst1q_u32(row + x, vorrq_u32(vld1q_u32(row + x), vdupq_n_u32(0xFF000000u)));
#endif
        for (; x < b->w; x++) row[x] |= 0xFF000000u;
    }
    bm_changed(b);
}

/* Nothing in the framework's Java calls it. What it gives is the memory as it is here, B, G, R, A. */
N(G_bmAddress)
{
    gbitmap *b = bm_of(c->args[0].j);
    if (!b) return;
    bm_settle(b);
    c->ret.j = handle(b->px);
}

/* Who decodes a picture: the core's WebP decoder, its PNG decoder where the shell has none, or the shell. */
enum { PICTURE_NONE, PICTURE_WEBP, PICTURE_PNG, PICTURE_SHELL };

int mg_java_gfx_picture(const void *data, size_t size, int *width, int *height)
{
    bool sized = false;
    int w = 0, h = 0, by = PICTURE_SHELL;
    if (!data || !size) return PICTURE_NONE;
    /*
     * A WebP picture is the core's own to decode (webp/mg_webp.h): the phone's decoder has no WebP. In a build without
     * the decoder it goes to the shell like any other picture, for whatever the shell can make of it.
     */
    if (mg_webp_is(data, size)) {
        if (mg_webp_available()) by = PICTURE_WEBP;
        else mg_note_once("java: the app has WebP pictures, and this build of the layer has no WebP decoder in it (build/webp: tools/webp-fetch.sh): they are left to the shell's");
    }
    if (by == PICTURE_WEBP) sized = mg_webp_size(data, size, &w, &h);
    else if ((!G.image_size || !G.image_decode) && (sized = mg_png_size(data, size, &w, &h))) by = PICTURE_PNG;
    else if (HAS(image_size)) GFX(sized = G.image_size(G.user, data, size, &w, &h));
    if (!sized || w <= 0 || h <= 0) return PICTURE_NONE;
    *width = w;
    *height = h;
    return by;
}

bool mg_java_gfx_picture_decode(int decoder, const void *data, size_t size, void *pixels, int width, int height, int stride)
{
    bool decoded = false;
    if (decoder == PICTURE_WEBP) return mg_webp_decode(data, size, pixels, width, height, stride);
    if (decoder == PICTURE_PNG) return mg_png_decode_bgra(data, size, pixels, width, height, stride);
    if (decoder == PICTURE_SHELL && HAS(image_decode)) GFX(decoded = G.image_decode(G.user, data, size, pixels, width, height, stride));
    return decoded;
}

/* The whole picture, made smaller by as much as the part is to be, and the part cut out of it. */
static bool picture_cut(int decoder, const void *data, size_t size, int w, int h, const int part[4], void *pixels, int width, int height, int stride)
{
    const i64 pw = part[2] - part[0], ph = part[3] - part[1];
    i64 sw = ((i64)w * width + pw / 2) / pw, sh = ((i64)h * height + ph / 2) / ph, x, y;
    u8 *whole = NULL;
    bool decoded;
    int r;
    if (sw < width) sw = width;
    if (sh < height) sh = height;
    if (sw * sh <= ((i64)1 << 28)) whole = (u8 *)mg_big_alloc((size_t)sw * (size_t)sh * 4, "a picture decoded whole for a part of it");
    if (!whole) {
        mg_warn("gfx: a picture of %dx%d finds no room at %lldx%lld to have a part of it cut out", w, h, (long long)sw, (long long)sh);
        return false;
    }
    decoded = mg_java_gfx_picture_decode(decoder, data, size, whole, (int)sw, (int)sh, (int)sw * 4);
    x = (i64)part[0] * sw / w;
    y = (i64)part[1] * sh / h;
    if (x > sw - width) x = sw - width;
    if (y > sh - height) y = sh - height;
    for (r = 0; decoded && r < height; r++)
        memcpy((u8 *)pixels + (size_t)r * (size_t)stride, whole + ((size_t)(y + r) * (size_t)sw + (size_t)x) * 4, (size_t)width * 4);
    mg_big_free(whole);
    return decoded;
}

bool mg_java_gfx_picture_part(int decoder, const void *data, size_t size, int w, int h, const int part[4], void *pixels, int width, int height, int stride)
{
    bool decoded = false;
    if (decoder == PICTURE_WEBP) decoded = mg_webp_decode_part(data, size, part, pixels, width, height, stride);
    else if (decoder == PICTURE_SHELL && G.image_decode_part) GFX(decoded = G.image_decode_part(G.user, data, size, part, pixels, width, height, stride));
    return decoded || picture_cut(decoder, data, size, w, h, part, pixels, width, height, stride);
}

/*
 * (byte[] data, int offset, int length, int sample, int[] outWH, boolean boundsOnly) -> long
 *
 * An image file into a new bitmap. `sample` is BitmapFactory's inSampleSize,
 * a power of two the framework has made of what the app asked: the result is
 * the picture's own size divided by it, rounded down, at least one pixel.
 * outWH gets that size, and whether the picture has alpha where it has a
 * third place. boundsOnly: the size and no bitmap. 0 when the bytes
 * are no image the shell can read, and then outWH is left alone.
 */
N(G_bmDecode)
{
    const u8 *data = (const u8 *)elements(c->args[0].l, 'B', 1);
    i64 len = length_of(c->args[0].l), off = c->args[1].i, n = c->args[2].i;
    i32 sample = c->args[3].i, *wh = (i32 *)elements(c->args[4].l, 'I', 2);
    int w = 0, h = 0, by;
    gbitmap *b;
    if (!data || off < 0 || n <= 0 || off + n > len) return;
    if (sample < 1) sample = 1;
    data += (size_t)off;
    by = mg_java_gfx_picture(data, (size_t)n, &w, &h);
    if (!by) return;
    w = w / sample > 0 ? w / sample : 1;
    h = h / sample > 0 ? h / sample : 1;
    if (c->args[5].z) {
        if (wh) {
            wh[0] = w;
            wh[1] = h;
            if (length_of(c->args[4].l) > 2) wh[2] = mg_java_picture_alpha(data, (size_t)n);
        }
        return;
    }
    if (by == PICTURE_SHELL && !HAS(image_decode)) return;
    b = bm_new(w, h);
    if (!b) return;
    if (!mg_java_gfx_picture_decode(by, data, (size_t)n, b->px, b->w, b->h, b->stride)) {
        bm_free(b);
        return;
    }
    if (wh) {
        wh[0] = w;
        wh[1] = h;
        if (length_of(c->args[4].l) > 2) wh[2] = mg_java_picture_alpha(data, (size_t)n);
    }
    c->ret.j = handle(b);
}

/* (byte[] data, int n) -> boolean: whether a picture has alpha, by the first n bytes of its file */
N(G_bmAlpha)
{
    const u8 *data = (const u8 *)elements(c->args[0].l, 'B', 1);
    const u32 all = length_of(c->args[0].l), n = c->args[1].i < 0 ? 0 : (u32)c->args[1].i < all ? (u32)c->args[1].i : all;
    c->ret.z = data && n && mg_java_picture_alpha(data, n);
}

/*
 * PDF files (megler.Pdf, for android.graphics.pdf.PdfRenderer): the shell's pages. (Where it has none, megler.Pdfium's, whose natives are its own library's.)
 *
 * (byte[] data, byte[] password, ended by a zero, or null, int[] out) -> long: how many pages in `out`; 0, and why.
 */
N(Pdf_open)
{
    const void *data = elements(c->args[0].l, 'B', 1), *password = elements(c->args[1].l, 'B', 1);
    i32 *out = (i32 *)elements(c->args[2].l, 'I', 1);
    int pages = 0, why = MEGLER_PDF_BROKEN;
    void *pdf = NULL;
    if (!out) return;
    out[0] = 2;
    if (!G.pdf_open || !G.pdf_page || !G.pdf_draw || !G.pdf_close) {
        mg_note_once("gfx: the app opens a PDF file, and this shell shows none: Megler's Android does, where it has PDFium");
        return;
    }
    if (data) GFX(pdf = G.pdf_open(G.user, data, (size_t)length_of(c->args[0].l), (const char *)password, &pages, &why));
    out = (i32 *)elements(c->args[2].l, 'I', 1);
    out[0] = pdf ? pages : why;
    c->ret.j = handle(pdf);
}

/* (long pdf, int page, float[] out) -> boolean: its size in points */
N(Pdf_page)
{
    float w = 0, h = 0, *out = (float *)elements(c->args[2].l, 'F', 2);
    bool there = false;
    if (!out || !c->args[0].j) return;
    GFX(there = G.pdf_page(G.user, pointer(c->args[0].j), c->args[1].i, &w, &h));
    if (!there || !(w > 0) || !(h > 0)) return;
    out = (float *)elements(c->args[2].l, 'F', 2);
    out[0] = w;
    out[1] = h;
    c->ret.z = true;
}

/* (long pdf, int page, float[] part, long bitmap) -> boolean */
N(Pdf_draw)
{
    const float *part = (const float *)elements(c->args[2].l, 'F', 4);
    gbitmap *b = bm_of(c->args[3].j);
    bool drawn = false;
    float p[4];
    if (!part || !b || !c->args[0].j) return;
    memcpy(p, part, sizeof(p));
    bm_settle(b);
    GFX(drawn = G.pdf_draw(G.user, pointer(c->args[0].j), c->args[1].i, p, b->px, b->w, b->h, b->stride));
    bm_changed(b);
    c->ret.z = drawn;
}
N(Pdf_close) { if (c->args[0].j) GFX(G.pdf_close(G.user, pointer(c->args[0].j))); }

/*
 * (byte[] data, int offset, int length, int[] part) -> long
 *
 * A part of an image file in a new bitmap (BitmapRegionDecoder). `part` is ten numbers: the picture's own pixels, left, top,
 * right and bottom, inside it; the width and height they are made, their own or smaller; where in the bitmap they go; and
 * the bitmap's size. What they do not cover of the bitmap stays empty. 0 when it cannot be read.
 */
N(G_bmDecodePart)
{
    const u8 *data = (const u8 *)elements(c->args[0].l, 'B', 1);
    const i32 *p = (const i32 *)elements(c->args[3].l, 'I', 10);
    i64 len = length_of(c->args[0].l), off = c->args[1].i, n = c->args[2].i;
    int w = 0, h = 0, by, part[4];
    i32 width, height, x, y;
    gbitmap *b;
    if (!data || !p || off < 0 || n <= 0 || off + n > len) return;
    part[0] = p[0], part[1] = p[1], part[2] = p[2], part[3] = p[3];
    width = p[4], height = p[5], x = p[6], y = p[7];
    data += (size_t)off;
    by = mg_java_gfx_picture(data, (size_t)n, &w, &h);
    if (!by || part[0] < 0 || part[1] < 0 || part[0] >= part[2] || part[1] >= part[3] || part[2] > w || part[3] > h) return;
    if (width < 1 || height < 1 || width > part[2] - part[0] || height > part[3] - part[1]) return;
    if (x < 0 || y < 0 || (i64)x + width > p[8] || (i64)y + height > p[9]) return;
    b = bm_new(p[8], p[9]);
    if (!b) return;
    if (!mg_java_gfx_picture_part(by, data, (size_t)n, w, h, part, b->px + (size_t)y * (size_t)b->stride + (size_t)x * 4, width, height, b->stride)) {
        bm_free(b);
        return;
    }
    c->ret.j = handle(b);
}

typedef struct gbytes {
    u8 *data;
    size_t size, cap;
} gbytes;

static MEGLER_CB bool bytes_write(void *sink, const void *data, size_t size)
{
    gbytes *o = (gbytes *)sink;
    u8 *grown;
    if (size > 0x7fffffffu - o->size) return false;
    if (o->size + size > o->cap) {
        size_t cap = (o->size + size) * 2 + 4096;
        grown = (u8 *)realloc(o->data, cap);
        if (!grown) return false;
        o->data = grown;
        o->cap = cap;
    }
    if (size) memcpy(o->data + o->size, data, size);
    o->size += size;
    return true;
}

/* (long bm, int format, int quality) -> byte[]: Bitmap.compress. The framework passes 0 for JPEG and 1 for everything else, which is written as PNG. */
N(G_bmCompress)
{
    gbitmap *b = bm_of(c->args[0].j);
    i32 quality = c->args[2].i;
    gbytes out;
    mg_jobj *array;
    bool encoded = false;
    if (!b || !HAS(image_encode)) return;
    memset(&out, 0, sizeof(out));
    bm_settle(b);
    if (quality < 0) quality = 0;
    if (quality > 100) quality = 100;
    GFX(encoded = G.image_encode(G.user, b->px, b->w, b->h, b->stride, c->args[1].i == 0 ? MEGLER_GFX_JPEG : MEGLER_GFX_PNG, quality, bytes_write, &out));
    if (encoded && out.size) {
        array = mg_dvm_new_array("[B", (i32)out.size);
        if (array) memcpy(array->u.arr.data, out.data, out.size);
        c->ret.l = array;
    }
    free(out.data);
}

/* A turned or slanted copy is drawing, which is the shell's: through a canvas made for the one call. */
static void bm_copy_drawn(gbitmap *s, i32 x, i32 y, i32 w, i32 h, const float *m, bool filter, gbitmap *d)
{
    megler_gfx_image image;
    megler_gfx_paint p;
    gpaint def;
    float src[4], dst[4];
    void *cv;
    if (!HAS(canvas_new) || !HAS(draw_bitmap)) return;
    GFX(cv = G.canvas_new(G.user, d->px, d->w, d->h, d->stride));
    if (!cv) return;
    paint_of(NULL, &def);
    p = def.p;
    p.flags = filter ? MEGLER_GFX_ANTI_ALIAS | MEGLER_GFX_FILTER_BITMAP : 0;
    image_of(s, &image);
    src[0] = (float)x;
    src[1] = (float)y;
    src[2] = (float)(x + w);
    src[3] = (float)(y + h);
    dst[0] = dst[1] = 0;
    dst[2] = (float)w;
    dst[3] = (float)h;
    if (G.set_matrix) GFX(G.set_matrix(G.user, cv, m));
    GFX(G.draw_bitmap(G.user, cv, &image, src, dst, &p));
    if (G.flush) GFX(G.flush(G.user, cv));
    if (G.canvas_free) GFX(G.canvas_free(G.user, cv));
}

/*
 * (long src, int x, int y, int w, int h, float[] matrix or null, boolean filter) -> long
 *
 * Bitmap.createBitmap(source, x, y, w, h, matrix, filter): a new bitmap of
 * that part of the source, through the matrix. Its size is the box of the
 * part through the matrix, rounded, as the Java works it out for itself.
 * Without a matrix it is a copy; with one that only scales and mirrors,
 * which is createScaledBitmap and every picture a resource fits to the
 * screen's density, it is scaled here; anything else is drawn by the shell.
 */
N(G_bmCopy)
{
    gbitmap *s = bm_of(c->args[0].j), *d;
    i64 x = c->args[1].i, y = c->args[2].i, w = c->args[3].i, h = c->args[4].i;
    const float *m = (const float *)elements(c->args[5].l, 'F', 6);
    float box[4], moved[6];
    i32 r, nw, nh;
    bool filter = c->args[6].z != 0;
    if (!s || x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > s->w || y + h > s->h) return;
    bm_settle(s);
    if (!m) {
        d = bm_new(w, h);
        if (!d) return;
        for (r = 0; r < (i32)h; r++) memcpy(bm_row(d, r), bm_row(s, (i32)(y + r)) + (size_t)x, (size_t)w * 4);
        c->ret.j = handle(d);
        return;
    }
    matrix_box(m, 0, 0, (float)w, (float)h, box);
    nw = whole(floor((double)box[2] - box[0] + 0.5));
    nh = whole(floor((double)box[3] - box[1] + 0.5));
    d = bm_new(nw > 0 ? nw : 1, nh > 0 ? nh : 1);
    if (!d) return;
    if (m[1] == 0 && m[3] == 0 && m[0] != 0 && m[4] != 0 && isfinite(m[0]) && isfinite(m[4])) {
        if (!bm_scale(s, (i32)x, (i32)y, (i32)w, (i32)h, d, m[0] < 0, m[4] < 0, filter)) {
            bm_free(d);
            return;
        }
    } else {
        memcpy(moved, m, sizeof(moved));
        moved[2] -= box[0];
        moved[5] -= box[1];
        bm_copy_drawn(s, (i32)x, (i32)y, (i32)w, (i32)h, moved, filter, d);
    }
    c->ret.j = handle(d);
}

/* ----------------------------------------------------------- Gfx: canvases */

/* A canvas's own half: nothing saved, the identity, the clip (0, 0, width, height). */
static gcanvas *cv_alloc(i32 width, i32 height)
{
    gcanvas *v = (gcanvas *)mg_alloc(sizeof(*v));
    gstate *s;
    v->magic = CV_MAGIC;
    v->cap = 8;
    v->st = (gstate *)mg_alloc(sizeof(gstate) * (size_t)v->cap);
    s = cv_state(v);
    matrix_identity(s->m);
    matrix_identity(v->sent);
    s->clip[2] = (float)width;
    s->clip[3] = (float)height;
    if (!(s->clip[2] > 0) || !(s->clip[3] > 0)) s->empty = true;
    return v;
}

static gcanvas *cv_make_ex(gbitmap *b, bool *reused_host)
{
    gcanvas *v = cv_alloc(b->w, b->h), *o;
    if (reused_host) *reused_host = false;
    v->bm = b;
    /* When an unfinalized or idle canvas on `b` already holds `b`'s current GPU picture with no open layers, hand that
       surface straight to the new canvas and put older idle canvases on `b` to rest: an app that makes `new Canvas(b)` each
       frame then pays neither a GPU readback+re-upload round-trip nor one retained GPU render target per uncollected Canvas. */
    if (G.canvas_from && HAS(canvas_new)) {
        mg_lock_acquire(&g_lock);
        bm_wait_presented(b);
        o = bm_current_canvas(b);
        if (o && !cv_has_layer(o)) {
            GFX(v->host = G.canvas_from(G.user, b->px, b->w, b->h, b->stride, o->host));
            if (v->host) {
                v->dirty = o->dirty;
                if (o->dirty) {
                    o->dirty = false;
                    o->stale = true;
                }
                for (o = b->canvases; o; o = o->next)
                    if (!o->closing && !o->dirty && o->host && G.canvas_rest && !cv_has_layer(o))
                        GFX(G.canvas_rest(G.user, o->host));
                v->next = b->canvases;
                b->canvases = v;
                if (reused_host) *reused_host = true;
                mg_lock_release(&g_lock);
                return v;
            }
        }
        mg_lock_release(&g_lock);
    }
    /* What other canvases have drawn is in the memory before the shell reads it as this one's picture. */
    bm_settle(b);
    /* Without the shell's half the canvas still counts saves and keeps its matrix and clip, so that the Java's bookkeeping holds; it draws nothing. */
    if (HAS(canvas_new)) GFX(v->host = G.canvas_new(G.user, b->px, b->w, b->h, b->stride));
    mg_lock_acquire(&g_lock);
    for (o = b->canvases; o; o = o->next)
        if (!o->closing && !o->dirty && o->host && G.canvas_rest && !cv_has_layer(o))
            GFX(G.canvas_rest(G.user, o->host));
    v->next = b->canvases;
    b->canvases = v;
    mg_lock_release(&g_lock);
    return v;
}

static gcanvas *cv_make(gbitmap *b) { return cv_make_ex(b, NULL); }

N(G_cvNew)
{
    gbitmap *b = bm_of(c->args[0].j);
    if (b) {
        bool reused_host = false;
        gcanvas *v = cv_make_ex(b, &reused_host);
        /* Count newly allocated backing targets toward native GC pressure so discarded `(Bitmap, Canvas)` wrappers do not
           accumulate GPU targets while waiting for finalization. (One drawn in memory holds nothing of the kind: an app that makes
           a canvas a frame over a screen's bitmap would have the collector run every few frames for it.) */
        if (v && v->host && !reused_host && G.canvas_holds) {
            size_t held = 0;
            GFX(held = G.canvas_holds(G.user, v->host));
            if (held) mg_dvm_gc_native((i64)held);
        }
        c->ret.j = handle(v);
    }
}

/*
 * (int width, int height) -> long: a canvas that records (RenderNode.beginRecording, Picture.beginRecording). Its clip
 * starts as (0, 0, width, height), as a RecordingCanvas's does, for what the Java asks of it; nothing is left out of the
 * list for being outside it, as nothing is on Android.
 */
N(G_cvRecord)
{
    i32 w = c->args[0].i, h = c->args[1].i;
    gcanvas *v = cv_alloc(w, h);
    v->rec = dl_new(w, h);
    c->ret.j = handle(v);
}

/*
 * (long cv) -> long: the list a recording canvas has made, for the caller to keep and free (dlFree); the canvas records no
 * more, and the Java frees it as any other (cvFree). 0 for a canvas that was not recording.
 */
static gdlist *cv_end_record(gcanvas *v)
{
    gdlist *l;
    if (!v || !v->rec) return NULL;
    l = v->rec;
    v->rec = NULL;
    /* The list is not written to again: what was allocated beyond it is given back. */
    if (l->cap > l->n + 64) {
        size_t cap = l->n ? l->n : 8;
        l->ops = (u8 *)mg_realloc(l->ops, cap);
        mg_lock_acquire(&g_lock);
        g_dl_bytes -= l->cap - cap;
        mg_lock_release(&g_lock);
        l->cap = cap;
    }
    return l;
}

N(G_cvEndRecord) { c->ret.j = handle(cv_end_record(cv_of(c->args[0].j))); }

N(G_cvFree)
{
    gcanvas *v = cv_of(c->args[0].j);
    if (v) cv_free(v);
}

N(G_cvSave)
{
    gcanvas *v = cv_of(c->args[0].j);
    c->ret.i = v ? cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL) : 1;
}

/* (long, l, t, r, b, int alpha[, int mode]): saveLayerAlpha, and saveLayer with a Paint's alpha and transfer mode. A rectangle with no area is "no bounds". */
static void save_layer(mg_jcall *c, int mode)
{
    gcanvas *v = cv_of(c->args[0].j);
    float bounds[4];
    i32 alpha = c->args[5].i;
    bool bounded;
    if (!v) {
        c->ret.i = 1;
        return;
    }
    bounds[0] = c->args[1].f;
    bounds[1] = c->args[2].f;
    bounds[2] = c->args[3].f;
    bounds[3] = c->args[4].f;
    bounded = bounds[2] - bounds[0] > 0 && bounds[3] - bounds[1] > 0;
    if (alpha < 0) alpha = 0;
    if (alpha > 255) alpha = 255;
    c->ret.i = cv_save(v, bounded ? bounds : NULL, true, alpha, mode, NULL);
}

N(G_cvSaveLayer) { save_layer(c, MEGLER_GFX_BLEND_SRC_OVER); }

/*
 * (long, l, t, r, b, int alpha, float radiusX, float radiusY, boolean clamp): a layer put onto the picture blurred, for a view
 * with Android's RenderEffect.createBlurEffect (android.view.View.drawFromParent, overlaid). Radii in the matrix's units.
 */
N(G_cvSaveLayerBlur)
{
    gcanvas *v = cv_of(c->args[0].j);
    float bounds[4], blur[3];
    i32 alpha = c->args[5].i;
    bool bounded;
    if (!v) {
        c->ret.i = 1;
        return;
    }
    bounds[0] = c->args[1].f;
    bounds[1] = c->args[2].f;
    bounds[2] = c->args[3].f;
    bounds[3] = c->args[4].f;
    bounded = bounds[2] - bounds[0] > 0 && bounds[3] - bounds[1] > 0;
    blur[0] = c->args[6].f > 0 ? c->args[6].f : 0;
    blur[1] = c->args[7].f > 0 ? c->args[7].f : 0;
    blur[2] = c->args[8].z ? 1.0f : 0.0f;
    if (alpha < 0) alpha = 0;
    if (alpha > 255) alpha = 255;
    c->ret.i = cv_save(v, bounded ? bounds : NULL, true, alpha, MEGLER_GFX_BLEND_SRC_OVER, blur[0] > 0 || blur[1] > 0 ? blur : NULL);
}
N(G_cvSaveLayerMode) { save_layer(c, blend_number(c->args[6].i)); }

/* (long, l, t, r, b, int[] paint): saveLayer with a Paint that has a colour filter; of the paint its alpha, transfer mode and filter. */
N(G_cvSaveLayerPaint)
{
    gcanvas *v = cv_of(c->args[0].j);
    float bounds[4];
    gpaint p;
    int i;
    c->ret.i = 1;
    if (!v) return;
    for (i = 0; i < 4; i++) bounds[i] = c->args[1 + i].f;
    paint_of(c->args[5].l, &p);
    c->ret.i = cv_save_layer(v, bounds[2] - bounds[0] > 0 && bounds[3] - bounds[1] > 0 ? bounds : NULL, &p.p);
}

N(G_cvRestore)
{
    gcanvas *v = cv_of(c->args[0].j);
    if (v) cv_restore(v);
}

N(G_cvRestoreTo)
{
    gcanvas *v = cv_of(c->args[0].j);
    i32 count = c->args[1].i;
    if (!v) return;
    while (v->depth + 1 > count && v->depth > 0) cv_restore(v);
}

N(G_cvSaveCount)
{
    gcanvas *v = cv_of(c->args[0].j);
    c->ret.i = v ? v->depth + 1 : 1;
}

/*
 * The canvas's matrix set to `m`, or `m` concatenated to it. A list drawn again sets its matrices relative to the one the
 * canvas had when the list began (`base`), as Android plays a recorded setMatrix; the Java's own setMatrix has none.
 */
static void cv_matrix(gcanvas *v, const float *m, bool set, const float *base)
{
    gstate *s = cv_state(v);
    if (set && base) matrix_concat(base, m, s->m);
    else if (set) memcpy(s->m, m, sizeof(s->m));
    else matrix_concat(s->m, m, s->m);
    cv_send_matrix(v, s->m);
    if (v->rec) {
        dl_matrix *o = (dl_matrix *)dl_put(v->rec, DL_MATRIX, sizeof(*o), 0);
        memcpy(o->m, m, sizeof(o->m));
        o->set = set;
    }
}

/* (long, float[6], boolean set): Canvas.setMatrix, or concat and with it translate, scale, rotate and skew. */
N(G_cvMatrix)
{
    gcanvas *v = cv_of(c->args[0].j);
    const float *m = (const float *)elements(c->args[1].l, 'F', 6);
    int i;
    if (!v || !m) return;
    for (i = 0; i < 6; i++)
        if (!isfinite(m[i])) return;
    cv_matrix(v, m, c->args[2].z != 0, NULL);
}

N(G_cvGetMatrix)
{
    gcanvas *v = cv_of(c->args[0].j);
    float *m = (float *)elements(c->args[1].l, 'F', 6);
    if (v && m) memcpy(m, cv_state(v)->m, sizeof(float) * 6);
}

/* A rectangle taken as the clip (MEGLER_GFX_CLIP_INTERSECT) or out of it. Whether anything is left of the clip. */
static bool cv_clip_rect(gcanvas *v, float l, float t, float r, float b, int op)
{
    gstate *s = cv_state(v);
    float box[4], swap;
    if (l > r) {
        swap = l;
        l = r;
        r = swap;
    }
    if (t > b) {
        swap = t;
        t = b;
        b = swap;
    }
    matrix_box(s->m, l, t, r, b, box);
    s->clipped = true;
    if (op == MEGLER_GFX_CLIP_INTERSECT) clip_intersect(s, box);
    else if (s->m[1] == 0 && s->m[3] == 0) clip_difference(s, box);
    if (v->host && HAS(clip_rect)) GFX(G.clip_rect(G.user, v->host, l, t, r, b, op));
    if (v->rec) {
        dl_rect *o = (dl_rect *)dl_put(v->rec, DL_CLIP_RECT, sizeof(*o), 0);
        o->r[0] = l;
        o->r[1] = t;
        o->r[2] = r;
        o->r[3] = b;
        o->op = op;
    }
    return !s->empty;
}

/* (long, l, t, r, b, int op: 1 intersect, 0 difference) -> whether anything is left of the clip. The Java passes no other op. */
N(G_cvClipRect)
{
    gcanvas *v = cv_of(c->args[0].j);
    c->ret.z = 1;
    if (v) c->ret.z = cv_clip_rect(v, c->args[1].f, c->args[2].f, c->args[3].f, c->args[4].f, c->args[5].i == 0 ? MEGLER_GFX_CLIP_DIFFERENCE : MEGLER_GFX_CLIP_INTERSECT);
}

/* A built path taken as the clip or out of it. Whether anything is left of the clip. */
static bool cv_clip_path(gcanvas *v, const gpath *p, int fill, int op)
{
    gstate *s = cv_state(v);
    gbox o;
    float box[4];
    s->clipped = true;
    if (fill & FILL_INVERSE) {
        /* Inside an inverse path is outside the path: clipping to it is taking the path out, and taking it out keeps it. */
        op = op == MEGLER_GFX_CLIP_INTERSECT ? MEGLER_GFX_CLIP_DIFFERENCE : MEGLER_GFX_CLIP_INTERSECT;
        fill &= ~FILL_INVERSE;
    }
    if (op == MEGLER_GFX_CLIP_INTERSECT) {
        path_bounds(p, &o);
        /* Nothing is inside a path with nothing in it. */
        if (!o.any) {
            s->empty = true;
        } else {
            matrix_box(s->m, o.l, o.t, o.r, o.b, box);
            clip_intersect(s, box);
        }
    }
    if (v->host && HAS(clip_path)) GFX(G.clip_path(G.user, v->host, p->v, p->n, fill, op));
    if (v->rec) {
        dl_path *d = (dl_path *)dl_put(v->rec, DL_CLIP_PATH, sizeof(*d), sizeof(float) * (size_t)p->n);
        d->fill = fill;
        d->op = op;
        d->n = p->n;
        if (p->n) memcpy(d + 1, p->v, sizeof(float) * (size_t)p->n);
    }
    return !s->empty;
}

/* (long, float[] path, int n, int fill, int op) -> whether anything is left of the clip */
N(G_cvClipPath)
{
    gcanvas *v = cv_of(c->args[0].j);
    int fill = c->args[3].i & (MEGLER_GFX_EVEN_ODD | FILL_INVERSE), op = c->args[4].i == 0 ? MEGLER_GFX_CLIP_DIFFERENCE : MEGLER_GFX_CLIP_INTERSECT;
    gpath p;
    c->ret.z = 1;
    if (!v || !path_of(c->args[1].l, c->args[2].i, &p)) return;
    c->ret.z = cv_clip_path(v, &p, fill, op);
    path_free(&p);
}

/*
 * (long, int[4] out) -> boolean: the clip's box in the drawing's own
 * coordinates, whole numbers that take all of it in; false and zeros when
 * the clip is empty. Under a matrix that rotates it is the box of the box.
 */
N(G_cvClipBounds)
{
    gcanvas *v = cv_of(c->args[0].j);
    i32 *out = (i32 *)elements(c->args[1].l, 'I', 4);
    float inverse[6], box[4];
    gstate *s;
    if (!out) return;
    out[0] = out[1] = out[2] = out[3] = 0;
    if (!v) return;
    s = cv_state(v);
    if (s->empty || !matrix_invert(s->m, inverse)) return;
    matrix_box(inverse, s->clip[0], s->clip[1], s->clip[2], s->clip[3], box);
    out[0] = whole(floor(box[0]));
    out[1] = whole(floor(box[1]));
    out[2] = whole(ceil(box[2]));
    out[3] = whole(ceil(box[3]));
    c->ret.z = 1;
}

static void draw_color(gcanvas *v, u32 color, int blend)
{
    bool replaces = blend == MEGLER_GFX_BLEND_SRC || blend == MEGLER_GFX_BLEND_CLEAR;
    if (blend == MEGLER_GFX_BLEND_DST || !v) return;
    if (v->rec) {
        dl_color *o = (dl_color *)dl_put(v->rec, DL_COLOR, sizeof(*o), 0);
        o->color = color;
        o->blend = blend;
        return;
    }
    if (!v->host || !HAS(draw_color) || !cv_draw(v, replaces && cv_whole(v))) return;
    GFX(G.draw_color(G.user, v->host, color, blend));
}

/* (long, int color, int mode): Canvas.drawColor. */
N(G_cvDrawColor) { draw_color(cv_of(c->args[0].j), (u32)c->args[1].i, blend_number(c->args[2].i)); }

static void draw_rect(gcanvas *v, float l, float t, float r, float b, const gpaint *p, void *shader)
{
    float swap;
    if (l > r) {
        swap = l;
        l = r;
        r = swap;
    }
    if (t > b) {
        swap = t;
        t = b;
        b = swap;
    }
    if (!v || !v->host || !HAS(draw_rect) || !cv_draw(v, false)) return;
    GFX(G.draw_rect(G.user, v->host, l, t, r, b, &p->p, shader));
}

/*
 * A path filled or stroked. Filled by an inverse rule, it is everything within the clip that the path does not cover: what
 * the shell is given is a rectangle a pixel larger than the clip's box, in the drawing's coordinates, and the path's own
 * figures after it, by even-odd -- the path's inside then lies inside the rectangle twice, and is left out. That is exact for
 * INVERSE_EVEN_ODD, and for INVERSE_WINDING wherever the path winds no more than once round a point (a rounded rectangle,
 * a circle, any outline that does not cross itself), which is what an inverse path is used for: corners painted over to
 * round a view. Whatever of the path lies outside the rectangle is outside the clip too. A stroke is drawn by the path's
 * own rule, inverse or not (Android would stroke and then invert the outline of the stroke, which nothing has been seen to
 * ask for).
 */
static void draw_path(gcanvas *v, const gpath *path, int fill, const gpaint *p, void *shader)
{
    if ((fill & FILL_INVERSE) && p->p.style != MEGLER_GFX_STROKE) {
        gstate *s;
        float inverse[6], box[4];
        gpath whole;
        if (!v || !v->host || !HAS(draw_path)) return;
        s = cv_state(v);
        if (s->empty || !matrix_invert(s->m, inverse)) return;
        matrix_box(inverse, s->clip[0] - 1, s->clip[1] - 1, s->clip[2] + 1, s->clip[3] + 1, box);
        path_init(&whole);
        path_rect(&whole, box[0], box[1], box[2], box[3]);
        path_append(&whole, path);
        if (cv_draw(v, false)) GFX(G.draw_path(G.user, v->host, whole.v, whole.n, MEGLER_GFX_EVEN_ODD, &p->p, shader));
        path_free(&whole);
        return;
    }
    if (!v || !v->host || !path_draws(path) || !HAS(draw_path) || !cv_draw(v, false)) return;
    GFX(G.draw_path(G.user, v->host, path->v, path->n, fill & MEGLER_GFX_EVEN_ODD, &p->p, shader));
}

/* A call with a rectangle's numbers, written to a recording canvas's list. */
static void rec_rect(gdlist *l, int kind, const float *r, int count, const gpaint *p, gshader *sh)
{
    dl_rect *o = (dl_rect *)dl_put_paint(l, kind, sizeof(*o), 0, p->p.filter_matrix);
    memcpy(o->r, r, sizeof(float) * (size_t)count);
    op_paint_keep(&o->p, p);
    shot_of(sh, &o->s);
}

/* A built path written to a recording canvas's list (DL_PATH), or the points of drawLines and drawPoints (DL_LINES). */
static void rec_path(gdlist *l, int kind, const float *f, i32 n, int fill, bool points, const gpaint *p, gshader *sh)
{
    dl_path *o = (dl_path *)dl_put_paint(l, kind, sizeof(*o), sizeof(float) * (size_t)n, p->p.filter_matrix);
    o->fill = fill;
    o->points = points;
    o->n = n;
    op_paint_keep(&o->p, p);
    shot_of(sh, &o->s);
    if (n) memcpy(o + 1, f, sizeof(float) * (size_t)n);
}

/*
 * What one drawing call fills, as the call records or draws it (shape_put): DL_RECT, DL_RRECT or DL_OVAL with its numbers
 * in r (four, or six with the radii), DL_PATH with a built path's floats (f, n) and its fill, DL_LINES with the points of
 * drawLines or drawPoints, DL_TEXT with a run of text. shape_call draws it as the paint says, its blur too.
 */
typedef struct gshape {
    int kind;
    const float *r;
    const float *f;
    i32 n;
    int fill;
    bool points;
    const u16 *text;
    i32 count;
    float x, y;
    void *face;
} gshape;

static void shape_call(gcanvas *v, const gshape *s, const gpaint *p, gshader *sh);

/* (long, l, t, r, b, int[] paint, long shader) */
N(G_cvDrawRect)
{
    gcanvas *v = cv_of(c->args[0].j);
    gshader *sh = sh_of(c->args[6].j);
    float r[4];
    gpaint p;
    gshape s;
    int i;
    if (!paint_for(c->args[5].l, !sh, &p)) return;
    for (i = 0; i < 4; i++) r[i] = c->args[1 + i].f;
    memset(&s, 0, sizeof(s));
    s.kind = DL_RECT;
    s.r = r;
    shape_call(v, &s, &p, sh);
}

static void draw_round_rect(gcanvas *v, float l, float t, float r, float b, float rx, float ry, const gpaint *p, void *shader)
{
    float swap;
    if (l > r) {
        swap = l;
        l = r;
        r = swap;
    }
    if (t > b) {
        swap = t;
        t = b;
        b = swap;
    }
    /* Radii too large for the rectangle are scaled down together, as Skia's setRectXY does (rrect_fit). */
    if (isfinite(rx) && isfinite(ry) && rx > 0 && ry > 0 && (r - l < 2 * rx || b - t < 2 * ry)) {
        double scale = fmin((r - l) / (2.0 * rx), (b - t) / (2.0 * ry));
        rx = (float)(rx * scale);
        ry = (float)(ry * scale);
    }
    /* Without both radii the corners are square. */
    if (!(rx > 0) || !(ry > 0) || !isfinite(rx) || !isfinite(ry)) {
        draw_rect(v, l, t, r, b, p, shader);
        return;
    }
    if (!v || !v->host || !HAS(draw_round_rect) || !cv_draw(v, false)) return;
    GFX(G.draw_round_rect(G.user, v->host, l, t, r, b, rx, ry, &p->p, shader));
}

/* (long, l, t, r, b, rx, ry, int[] paint, long shader) */
N(G_cvDrawRRect)
{
    gcanvas *v = cv_of(c->args[0].j);
    gshader *sh = sh_of(c->args[8].j);
    float r[6];
    gpaint p;
    gshape s;
    int i;
    if (!paint_for(c->args[7].l, !sh, &p)) return;
    for (i = 0; i < 6; i++) r[i] = c->args[1 + i].f;
    memset(&s, 0, sizeof(s));
    s.kind = DL_RRECT;
    s.r = r;
    shape_call(v, &s, &p, sh);
}

static void draw_oval(gcanvas *v, float l, float t, float r, float b, const gpaint *p, void *shader)
{
    float swap;
    if (l > r) {
        swap = l;
        l = r;
        r = swap;
    }
    if (t > b) {
        swap = t;
        t = b;
        b = swap;
    }
    if (!v || !v->host || !HAS(draw_oval) || !cv_draw(v, false)) return;
    GFX(G.draw_oval(G.user, v->host, l, t, r, b, &p->p, shader));
}

/* (long, l, t, r, b, int[] paint, long shader) */
N(G_cvDrawOval)
{
    gcanvas *v = cv_of(c->args[0].j);
    gshader *sh = sh_of(c->args[6].j);
    float r[4];
    gpaint p;
    gshape s;
    int i;
    if (!paint_for(c->args[5].l, !sh, &p)) return;
    for (i = 0; i < 4; i++) r[i] = c->args[1 + i].f;
    memset(&s, 0, sizeof(s));
    s.kind = DL_OVAL;
    s.r = r;
    shape_call(v, &s, &p, sh);
}

/* (long, l, t, r, b, float start, float sweep, boolean useCenter, int[] paint, long shader): the arc alone, or the wedge to the oval's centre. */
N(G_cvDrawArc)
{
    gcanvas *v = cv_of(c->args[0].j);
    float l = c->args[1].f, t = c->args[2].f, r = c->args[3].f, b = c->args[4].f;
    gshader *sh = sh_of(c->args[9].j);
    gpaint p;
    gpath path;
    gshape s;
    if (!paint_for(c->args[8].l, !sh, &p)) return;
    path_init(&path);
    if (c->args[7].z) {
        path_move(&path, (l + r) / 2, (t + b) / 2);
        path_arc(&path, l, t, r, b, c->args[5].f, c->args[6].f, false);
        path_close(&path);
    } else {
        path_arc(&path, l, t, r, b, c->args[5].f, c->args[6].f, true);
    }
    memset(&s, 0, sizeof(s));
    s.kind = DL_PATH;
    s.f = path.v;
    s.n = path.n;
    s.fill = MEGLER_GFX_WINDING;
    shape_call(v, &s, &p, sh);
    path_free(&path);
}

/* (long, float[] path, int n, int fill, int[] paint, long shader) */
N(G_cvDrawPath)
{
    gcanvas *v = cv_of(c->args[0].j);
    gshader *sh = sh_of(c->args[5].j);
    int fill = c->args[3].i & (MEGLER_GFX_EVEN_ODD | FILL_INVERSE);
    gpaint p;
    gpath path;
    gshape s;
    if (!paint_for(c->args[4].l, !sh, &p) || !path_of(c->args[1].l, c->args[2].i, &path)) return;
    memset(&s, 0, sizeof(s));
    s.kind = DL_PATH;
    s.f = path.v;
    s.n = path.n;
    s.fill = fill;
    shape_call(v, &s, &p, sh);
    path_free(&path);
}

/*
 * drawLines: every four floats a line, stroked whatever the paint's style.
 * drawPoints: every two floats a point as wide as the stroke -- a square, or
 * a circle when the cap is round --, filled. A hairline point is the pixel it
 * lies in, by the matrix the canvas has when it is drawn: centred on a corner
 * of the pixels, as whole numbers are, it was a quarter of each of four.
 */
static void draw_lines(gcanvas *v, const float *f, i32 n, bool points, const gpaint *paint, void *shader)
{
    gpaint p = *paint;
    gpath path;
    float half;
    i32 i;
    if (!v) return;
    path_init(&path);
    if (points) {
        const float *m = cv_state(v)->m;
        double det = fabs((double)m[0] * m[4] - (double)m[1] * m[3]);
        const bool pixel = !(p.p.stroke_width > 0) && m[1] == 0 && m[3] == 0 && m[0] > 0 && m[4] > 0;
        half = p.p.stroke_width > 0 ? p.p.stroke_width / 2 : det > 0 ? (float)(0.5 / sqrt(det)) : 0.5f;
        for (i = 0; i + 1 < n; i += 2) {
            if (pixel) {
                const float x = (floorf(f[i] * m[0] + m[2]) - m[2]) / m[0], y = (floorf(f[i + 1] * m[4] + m[5]) - m[5]) / m[4];
                path_rect(&path, x, y, x + 1 / m[0], y + 1 / m[4]);
            } else if (p.p.cap == MEGLER_GFX_CAP_ROUND) path_oval(&path, f[i] - half, f[i + 1] - half, f[i] + half, f[i + 1] + half);
            else path_rect(&path, f[i] - half, f[i + 1] - half, f[i] + half, f[i + 1] + half);
        }
        p.p.style = MEGLER_GFX_FILL;
    } else {
        for (i = 0; i + 3 < n; i += 4) {
            path_move(&path, f[i], f[i + 1]);
            path_line(&path, f[i + 2], f[i + 3]);
        }
        p.p.style = MEGLER_GFX_STROKE;
    }
    draw_path(v, &path, MEGLER_GFX_WINDING, &p, shader);
    path_free(&path);
}

/* (long, float[] pts, int offset, int count, int[] paint, long shader, boolean points) */
N(G_cvDrawLines)
{
    gcanvas *v = cv_of(c->args[0].j);
    const float *f = (const float *)elements(c->args[1].l, 'F', 0);
    i64 off = c->args[2].i, n = c->args[3].i;
    gshader *sh = sh_of(c->args[5].j);
    gpaint p;
    gshape s;
    if (!v || !f || off < 0 || n < 0 || off + n > length_of(c->args[1].l) || !paint_for(c->args[4].l, !sh, &p)) return;
    memset(&s, 0, sizeof(s));
    s.kind = DL_LINES;
    s.f = f + off;
    s.n = (i32)n;
    s.fill = MEGLER_GFX_WINDING;
    s.points = c->args[6].z != 0;
    shape_call(v, &s, &p, sh);
}

/*
 * A part of one bitmap onto a rectangle of a canvas. As Android has it: a
 * source or a destination with no area draws nothing, and a source that
 * reaches outside the bitmap is cut to it, the destination with it.
 */
static void draw_bitmap(gcanvas *v, gbitmap *b, float *src, float *dst, const gpaint *p, const float *matrix)
{
    static int canvas_copy = -1;
    megler_gfx_image image;
    bool ready = false;
    float sw = src[2] - src[0], sh = src[3] - src[1], dw = dst[2] - dst[0], dh = dst[3] - dst[1], cut;
    if (!v || !v->host || !b || !(sw > 0) || !(sh > 0) || !(dw > 0) || !(dh > 0)) return;
    if (src[0] < 0) {
        cut = -src[0];
        src[0] = 0;
        dst[0] += cut * dw / sw;
    }
    if (src[1] < 0) {
        cut = -src[1];
        src[1] = 0;
        dst[1] += cut * dh / sh;
    }
    if (src[2] > (float)b->w) {
        cut = src[2] - (float)b->w;
        src[2] = (float)b->w;
        dst[2] -= cut * dw / sw;
    }
    if (src[3] > (float)b->h) {
        cut = src[3] - (float)b->h;
        src[3] = (float)b->h;
        dst[3] -= cut * dh / sh;
    }
    if (!(src[2] > src[0]) || !(src[3] > src[1]) || !(dst[2] > dst[0]) || !(dst[3] > dst[1]) || !HAS(draw_bitmap)) return;
    /* Reject an invisible blit before settling its source. A dirty source
       can force a GPU readback even when the host would draw no pixels. */
    const gstate *state = cv_state(v);
    if (state->empty) return;
    if (!(p->p.shadow_radius > 0 && (p->p.shadow_color >> 24))) {
        float box[4];
        matrix_box(matrix ? matrix : state->m, dst[0], dst[1], dst[2], dst[3], box);
        /* Leave a pixel of slack for antialiasing and fractional coordinates. */
        if (box[2] + 1 < state->clip[0] || box[0] - 1 > state->clip[2] ||
            box[3] + 1 < state->clip[1] || box[1] - 1 > state->clip[3]) return;
    }
    /* A single current canvas can supply its picture without bringing it back
       to memory. Do not use this for self-copies or competing bitmap canvases. */
    if (canvas_copy < 0) canvas_copy = !mg_flag("no-canvas-copy");
    if (G.draw_canvas && canvas_copy && v->bm != b) {
        bool drawn = false;
        if (!(ready = cv_draw(v, false))) return;
        mg_lock_acquire(&g_lock);
        gcanvas *source = bm_current_canvas(b);
        if (source)
            GFX(drawn = G.draw_canvas(G.user, v->host, source->host, src, dst, &p->p));
        mg_lock_release(&g_lock);
        if (drawn) return;
    }
    /* What is drawn from must otherwise be in memory, including self-copies. */
    bm_settle(b);
    if (!ready && !cv_draw(v, false)) return;
    image_of(b, &image);
    GFX(G.draw_bitmap(G.user, v->host, &image, src, dst, &p->p));
}

/*
 * The paint of an ALPHA_8 bitmap (Canvas.meglerMaskPaint): Android draws such a bitmap as a mask, its alpha in the paint's colour
 * put through the paint's colour filter (Skia colours an alpha-only image with the paint). Here every bitmap keeps the colours drawn
 * into it, and the shell draws a bitmap's own: the paint's colour, filtered, becomes a filter of its own, SRC_IN, which keeps of
 * each pixel its alpha alone (already multiplied by the paint's, as megler.h has it) and gives it that colour. Instagram Lite's and
 * Facebook Lite's icon glyphs are drawn into ALPHA_8 bitmaps with a black paint and drawn from them in the text's colour: they were
 * black on a dark theme.
 */
static void alpha_mask_paint(megler_gfx_paint *p)
{
    u32 c = p->filter_mode >= 0 ? filtered(p->filter_mode, p->filter_color, p->color) : p->filter_matrix ? matrixed(p->filter_matrix, p->color) : p->color;
    p->filter_matrix = NULL;
    p->filter_mode = MEGLER_GFX_BLEND_SRC_IN;
    p->filter_color = c | 0xFF000000u;
    p->color = (c & 0xFF000000u) | (p->color & 0x00FFFFFFu);
}

/* The paint of a call that draws a bitmap. drawBitmap without a Paint samples smoothly, as the original has it. False: it draws nothing. */
static bool bitmap_paint(mg_jobj *paint, gpaint *p)
{
    if (!paint_for(paint, false, p)) return false;
    if (!paint) p->p.flags |= MEGLER_GFX_FILTER_BITMAP;
    if (p->alpha_mask) alpha_mask_paint(&p->p);
    return true;
}

/* A bitmap drawn, written to a recording canvas's list: the bitmap itself, whose pixels are those it has when the list is drawn. */
static dl_bitmap *rec_bitmap(gdlist *l, int kind, gbitmap *b, const gpaint *p)
{
    dl_bitmap *o = (dl_bitmap *)dl_put_paint(l, kind, sizeof(*o), 0, p->p.filter_matrix);
    bm_ref(b);
    o->b = b;
    o->version = b->version;
    op_paint_keep(&o->p, p);
    return o;
}

/* (long cv, long bm, sl, st, sr, sb, dl, dt, dr, db, int[] paint or null) */
N(G_cvDrawBitmap)
{
    gcanvas *v = cv_of(c->args[0].j);
    gbitmap *b = bm_of(c->args[1].j);
    float src[4], dst[4];
    gpaint p;
    int i;
    for (i = 0; i < 4; i++) {
        src[i] = c->args[2 + i].f;
        dst[i] = c->args[6 + i].f;
    }
    if (!v || !b || !bitmap_paint(c->args[10].l, &p)) return;
    if (v->rec) {
        dl_bitmap *o = rec_bitmap(v->rec, DL_BITMAP, b, &p);
        memcpy(o->src, src, sizeof(src));
        memcpy(o->dst, dst, sizeof(dst));
        return;
    }
    draw_bitmap(v, b, src, dst, &p, NULL);
}

/* The whole bitmap through a matrix of its own, which is the canvas's for the one call. */
static void draw_bitmap_m(gcanvas *v, gbitmap *b, const float *m, const gpaint *p)
{
    float src[4], dst[4], through[6];
    if (!v || !v->host || !b) return;
    src[0] = src[1] = dst[0] = dst[1] = 0;
    src[2] = dst[2] = (float)b->w;
    src[3] = dst[3] = (float)b->h;
    matrix_concat(cv_state(v)->m, m, through);
    cv_send_matrix(v, through);
    draw_bitmap(v, b, src, dst, p, through);
    cv_send_matrix(v, cv_state(v)->m);
}

/* (long cv, long bm, float[6] matrix, int[] paint or null) */
N(G_cvDrawBitmapM)
{
    gcanvas *v = cv_of(c->args[0].j);
    gbitmap *b = bm_of(c->args[1].j);
    const float *m = (const float *)elements(c->args[2].l, 'F', 6);
    gpaint p;
    int i;
    if (!v || !b || !m) return;
    for (i = 0; i < 6; i++)
        if (!isfinite(m[i])) return;
    if (!bitmap_paint(c->args[3].l, &p)) return;
    if (v->rec) {
        dl_bitmap *o = rec_bitmap(v->rec, DL_BITMAP_M, b, &p);
        memcpy(o->m, m, sizeof(o->m));
        return;
    }
    draw_bitmap_m(v, b, m, &p);
}

/*
 * A picture the shell keeps on the graphics processor (megler_gfx_host.texture_frame: a TextureView's frames that an app made
 * with OpenGL ES), drawn into a rectangle of the canvas: by the shell, nothing read back; recorded by its id, so that a list
 * draws the picture the id has when it is drawn.
 */
static void draw_texture(gcanvas *v, int id, const float *dst, int alpha)
{
    if (!v || !v->host || id <= 0 || !G.draw_texture || !(dst[2] > dst[0]) || !(dst[3] > dst[1])) return;
    if (!cv_draw(v, false)) return;
    GFX(G.draw_texture(G.user, v->host, id, dst[0], dst[1], dst[2], dst[3], alpha < 0 ? 0 : alpha > 255 ? 255 : alpha));
}

/* (long cv, int id, float l, t, r, b, int alpha) */
/*
 * A page's picture keeps its number, whatever Chromium drew into it since: how many were drawn is written into the call, or a list
 * recorded again with a new picture would be the same as the one before, byte by byte (dl_same, diff_pass), and nothing of it drawn. A
 * WebView has no list of its own and has its box drawn whenever it is invalidated. The view Chromium shows a page's element in full screen
 * in is one like any other (android.webkit.WebView.meglerDrawElsewhere), and stayed at the first picture drawn in it.
 */
static volatile i32 g_pages_drawn;
void mg_java_gfx_page_drawn(void) { mg_atomic_add(&g_pages_drawn, 1); }

N(G_cvDrawTexture)
{
    gcanvas *v = cv_of(c->args[0].j);
    float dst[4];
    int i;
    for (i = 0; i < 4; i++) {
        dst[i] = c->args[2 + i].f;
        if (!isfinite(dst[i])) return;
    }
    if (!v || c->args[1].i <= 0) return;
    if (v->rec) {
        dl_texture *o = (dl_texture *)dl_put(v->rec, DL_TEXTURE, sizeof(*o), 0);
        o->id = c->args[1].i;
        o->alpha = c->args[6].i;
        memcpy(o->dst, dst, sizeof(dst));
        o->version = o->id >= MG_PAGE_PICTURES ? g_pages_drawn : 0;
        return;
    }
    draw_texture(v, c->args[1].i, dst, c->args[6].i);
}

/* textureGone(int id): the shell's copy of that id's picture let go (its SurfaceTexture released). */
N(G_textureGone)
{
    if (c->args[0].i > 0 && G.texture_frame) GFX(G.texture_frame(G.user, c->args[0].i, NULL, 0, 0));
}

/* Whether the shell keeps pictures on the graphics processor (texture_frame and draw_texture). */
bool mg_java_gfx_textures(void) { return G.texture_frame != NULL && G.draw_texture != NULL; }

/* -------------------------------------------------------------- Gfx: text */

static gface *tf_of(i64 h)
{
    gface *f = (gface *)pointer(h);
    return f && f->magic == TF_MAGIC ? f : NULL;
}

static void *tf_host(i64 h)
{
    gface *f = tf_of(h);
    return f ? f->host : NULL;
}

/* The part of a string a native is to work on, with the original's forgiveness for a range that is not one. NULL for no string. */
static const u16 *text_of(mg_jobj *s, i32 start, i32 end, i32 *count)
{
    i32 n = 0;
    const u16 *u = s ? mg_dvm_string_utf16(s, &n) : NULL;
    *count = 0;
    if (!u) return NULL;
    if (start < 0) start = 0;
    if (end > n || end < 0) end = n;
    if (end < start) end = start;
    *count = end - start;
    return u + start;
}

/*
 * How far a character goes on, in 64ths of a pixel, as Android's fonts have it (FreeType's 26.6). A shell's are any numbers, and their sum is one thing or
 * another by a hair as it is made from the left, from the right or by pieces: a text as wide as its line was taken for wider, and what is laid out from
 * the right began a hair off the edge. In 64ths they add up the same whatever way.
 */
static float in_64ths(float w)
{
    w = number(w, 0);
    return (float)(floor((double)w * 64.0 + 0.5) / 64.0);
}

/* Each unit's advance; false where the shell does not say. */
static bool text_advances(const u16 *text, i32 count, const gpaint *p, void *face, float *out)
{
    i32 i;
    if (!HAS(text_widths)) return false;
    memset(out, 0, (size_t)count * sizeof(*out));
    GFX(G.text_widths(G.user, text, count, &p->p, face, out));
    for (i = 0; i < count; i++) out[i] = in_64ths(out[i]);
    return true;
}

/* A text is as wide as its characters together. */
static float text_width(const u16 *text, i32 count, const gpaint *p, void *face)
{
    float some[128], *each = some, width = 0;
    i32 i;
    if (count <= 0) return 0;
    if (count > (i32)MG_COUNT(some)) each = (float *)malloc((size_t)count * sizeof(*each));
    if (each && text_advances(text, count, p, face, each)) {
        for (i = 0; i < count; i++) width += each[i];
    } else if (HAS(text_measure)) {
        GFX(width = G.text_measure(G.user, text, count, &p->p, face));
        width = number(width, 0);
    }
    if (each != some) free(each);
    return width;
}

/*
 * The flag trace-text: each short run of text (eight units at most) the first time it is drawn at a size, or every time it
 * is left out for a clip with nothing left in it -- its place on the canvas in pixels, the clip's box there, its size and
 * colour, and whether it went to the shell -- 120 lines at most. Sberbank Online's PIN pad (0.1.0.782, an HP Elite x3)
 * showed the small letters of its keys and none of their digits but the 1's until a key was pressed; under qemu and on a
 * PC the same keyboard's digits are drawn, and this says on the phone whether the core hands a digit to the shell.
 */
static void trace_text(const gcanvas *v, const u16 *text, i32 count, float x, float y, const gpaint *p, bool drawn)
{
    static i32 lines, on = -1;
    static u32 seen[256];
    const gstate *s;
    char run[8 * 6 + 1], *at = run;
    u32 key = 2166136261u;
    i32 i, slot;
    if (on < 0) on = mg_flag("trace-text") ? 1 : 0;
    if (!on || count > 8 || lines >= 120) return;
    s = cv_state((gcanvas *)v);
    for (i = 0; i < count; i++) key = (key ^ text[i]) * 16777619u;
    key = (key ^ (u32)(p->p.text_size * 4)) * 16777619u;
    if (!key) key = 1;
    mg_lock_acquire(&g_lock);
    for (slot = 0; slot < (i32)MG_COUNT(seen) && seen[slot] && seen[slot] != key; slot++) {}
    if (drawn && slot < (i32)MG_COUNT(seen) && seen[slot] == key) {
        mg_lock_release(&g_lock);
        return;
    }
    if (slot < (i32)MG_COUNT(seen)) seen[slot] = key;
    lines++;
    mg_lock_release(&g_lock);
    for (i = 0; i < count; i++) {
        if (text[i] >= 0x20 && text[i] < 0x7F && text[i] != '"') *at++ = (char)text[i];
        else at += snprintf(at, 7, "\\u%04x", text[i]);
    }
    *at = 0;
    mg_info("gfx: text \"%s\" at %.0f,%.0f (pixels %.0f,%.0f), size %.1f, colour %08x: %s; the clip's box %.0f,%.0f to %.0f,%.0f%s", run, x, y,
            s->m[0] * x + s->m[1] * y + s->m[2], s->m[3] * x + s->m[4] * y + s->m[5], p->p.text_size, p->p.color,
            drawn ? "drawn" : "left out", s->clip[0], s->clip[1], s->clip[2], s->clip[3], s->empty ? " (nothing left)" : "");
}

/*
 * A run of text, its baseline at y and x by the paint's alignment. An
 * underline and a strike-through are bars drawn here, where the original
 * puts them: a ninth of the text's size below the baseline and three tenths
 * above it, an eighteenth thick.
 */
static void draw_text(gcanvas *v, const u16 *text, i32 count, float x, float y, const gpaint *paint, void *face, void *shader)
{
    gpaint p = *paint;
    float width, size, thick;
    bool drawn;
    if (!v || !v->host || !text || count <= 0) return;
    drawn = HAS(draw_text) && cv_draw(v, false);
    trace_text(v, text, count, x, y, &p, drawn);
    if (drawn) GFX(G.draw_text(G.user, v->host, text, count, x, y, &p.p, face, shader));
    if (!p.underline && !p.strike) return;
    width = text_width(text, count, &p, face);
    size = p.p.text_size;
    thick = size / 18 > 1 ? size / 18 : 1;
    if (p.p.text_align == MEGLER_GFX_ALIGN_CENTER) x -= width / 2;
    else if (p.p.text_align == MEGLER_GFX_ALIGN_RIGHT) x -= width;
    p.p.style = MEGLER_GFX_FILL;
    if (p.underline) draw_rect(v, x, y + size / 9, x + width, y + size / 9 + thick, &p, shader);
    if (p.strike) draw_rect(v, x, y - size * 0.3f, x + width, y - size * 0.3f + thick, &p, shader);
}

/* ------------------------------------------------------- a paint's blur */

static bool path_hull(const float *v, i32 n, float *out);
static void paint_reach(const gpaint *p, bool stroked, float *r);
static void rect_sorted(const float *r, float *out);
static void path_view(gpath *p, const float *f, i32 n);

/* BlurMaskFilter.Blur's order (Paint's P_BLURSTYLE). */
enum { BLUR_NORMAL, BLUR_SOLID, BLUR_OUTER, BLUR_INNER };

/* One shape of a call put as the call itself puts it: into the recording canvas's list, or drawn. */
static void shape_put(gcanvas *v, const gshape *s, const gpaint *p, gshader *sh)
{
    if (v->rec) {
        if (s->kind == DL_TEXT) {
            dl_text *o = (dl_text *)dl_put_paint(v->rec, DL_TEXT, sizeof(*o), sizeof(u16) * (size_t)s->count, p->p.filter_matrix);
            o->x = s->x;
            o->y = s->y;
            o->face = s->face;
            o->count = s->count;
            op_paint_keep(&o->p, p);
            shot_of(sh, &o->s);
            memcpy(o + 1, s->text, sizeof(u16) * (size_t)s->count);
        } else if (s->kind == DL_PATH || s->kind == DL_LINES) {
            rec_path(v->rec, s->kind, s->f, s->n, s->fill, s->points, p, sh);
        } else {
            rec_rect(v->rec, s->kind, s->r, s->kind == DL_RRECT ? 6 : 4, p, sh);
        }
        return;
    }
    switch (s->kind) {
    case DL_RECT: draw_rect(v, s->r[0], s->r[1], s->r[2], s->r[3], p, sh_host(sh)); break;
    case DL_RRECT: draw_round_rect(v, s->r[0], s->r[1], s->r[2], s->r[3], s->r[4], s->r[5], p, sh_host(sh)); break;
    case DL_OVAL: draw_oval(v, s->r[0], s->r[1], s->r[2], s->r[3], p, sh_host(sh)); break;
    case DL_PATH: {
        gpath path;
        path_view(&path, s->f, s->n);
        draw_path(v, &path, s->fill, p, sh_host(sh));
        break;
    }
    case DL_LINES: draw_lines(v, s->f, s->n, s->points, p, sh_host(sh)); break;
    case DL_TEXT: draw_text(v, s->text, s->count, s->x, s->y, p, s->face, sh_host(sh)); break;
    default: break;
    }
}

/*
 * The box a shape's ink lies in, in the coordinates it is drawn in, its stroke and shadow included: false when it has none
 * (a path filled by an inverse rule, which is everything round it). A run of text's box is its advance, a size to each side
 * and above, half a size below: room for any face's ink.
 */
static bool shape_box(const gshape *s, const gpaint *p, float *out)
{
    switch (s->kind) {
    case DL_RECT:
    case DL_RRECT:
    case DL_OVAL:
        rect_sorted(s->r, out);
        paint_reach(p, p->p.style != MEGLER_GFX_FILL, out);
        return true;
    case DL_PATH:
        if ((s->fill & FILL_INVERSE) && p->p.style != MEGLER_GFX_STROKE) return false;
        if (!path_hull(s->f, s->n, out)) out[0] = out[1] = out[2] = out[3] = 0;
        paint_reach(p, p->p.style != MEGLER_GFX_FILL, out);
        return true;
    case DL_LINES: {
        gbox b;
        i32 i;
        memset(&b, 0, sizeof(b));
        for (i = 0; i + 1 < s->n; i += 2) box_point(&b, s->f[i], s->f[i + 1]);
        out[0] = b.l;
        out[1] = b.t;
        out[2] = b.r;
        out[3] = b.b;
        paint_reach(p, true, out);
        return true;
    }
    case DL_TEXT: {
        float size = p->p.text_size, width = text_width(s->text, s->count, p, s->face), x = s->x;
        if (p->p.text_align == MEGLER_GFX_ALIGN_CENTER) x -= width / 2;
        else if (p->p.text_align == MEGLER_GFX_ALIGN_RIGHT) x -= width;
        out[0] = x - size;
        out[1] = s->y - 2 * size;
        out[2] = x + width + size;
        out[3] = s->y + size / 2 + 1;
        paint_reach(p, false, out);
        return true;
    }
    default:
        return false;
    }
}

/*
 * A drawing call's shape with its paint, recorded or drawn; blurred when the paint has a BlurMaskFilter, as Skia's mask filter
 * blurs: what the call covers, by a standard deviation of 0.57735 * radius + 0.5 in the drawing's coordinates, in the paint's
 * colours. The shape is drawn sharp into a layer that the shell blurs as it puts it onto the picture (save_layer_blur, megler.h),
 * as large as the shape and three standard deviations round it. The other styles cut the blur with the shape once more, in a
 * layer of their own round that: OUTER keeps it outside the shape (the shape drawn DST_OUT over it), SOLID the shape whole and
 * the blur round it (taken out where the shape is, and the shape added: S + B * (1 - S)), INNER inside the shape (the shape
 * drawn first, and the blur put onto it by a layer of SRC_IN: a shape drawn DST_IN would change nothing outside itself). A
 * list records the layers and the sharp shapes, and is drawn again so. A shell without the blur has a plain layer: the shape
 * is drawn sharp, as before.
 *
 * Why. The filter was dropped and its shapes drawn sharp. The Google app (17.6.63) draws its Gemini glows with it: the Gemini
 * screen's glowing rings and borders (drawables of a SweepGradient blurred, its azuz and azvm), and the waves of its voice
 * search, AI Mode and Lens (a shape filled three times, blurred by eight, four and one times a radius: dvld.e, dvkz.a). Gemini's
 * first screen on an HP Elite x3 (0.1.0.739) had solid purple ovals beside its first suggestions and a solid pill after its
 * headline.
 */
static bool blur_kept(gcanvas *v, const gshape *s, const gpaint *p, float sigma);

static void shape_call(gcanvas *v, const gshape *s, const gpaint *p, gshader *sh)
{
    gpaint sharp, cut;
    float box[4], blur[3], grow, sigma, radius;
    bool boxed, around;
    if (!v) return;
    if (!(p->blur > 0)) {
        shape_put(v, s, p, sh);
        return;
    }
    radius = p->blur < 1000 ? p->blur : 1000;
    sigma = 0.57735f * radius + 0.5f;
    if (!sh && blur_kept(v, s, p, sigma)) return;
    grow = 3 * sigma + 1;
    boxed = shape_box(s, p, box);
    if (boxed) {
        box[0] -= grow;
        box[1] -= grow;
        box[2] += grow;
        box[3] += grow;
    }
    sharp = *p;
    sharp.blur = 0;
    blur[0] = blur[1] = radius;
    blur[2] = 0;
    /* The shape once more, opaque and of no colour of its own: what the other styles cut the blur with. */
    cut = sharp;
    cut.p.color = 0xFF000000u;
    cut.p.filter_mode = -1;
    cut.p.filter_matrix = NULL;
    cut.p.shadow_radius = 0;
    cut.p.blend = MEGLER_GFX_BLEND_SRC_OVER;
    around = p->blur_style != BLUR_NORMAL;
    if (around) cv_save(v, boxed ? box : NULL, true, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    if (p->blur_style == BLUR_INNER) {
        shape_put(v, s, &cut, NULL);
        cv_save(v, boxed ? box : NULL, true, 255, MEGLER_GFX_BLEND_SRC_IN, NULL);
    }
    cv_save(v, boxed ? box : NULL, true, 255, MEGLER_GFX_BLEND_SRC_OVER, blur);
    shape_put(v, s, &sharp, sh);
    cv_restore(v);
    if (p->blur_style == BLUR_OUTER || p->blur_style == BLUR_SOLID) {
        cut.p.blend = MEGLER_GFX_BLEND_DST_OUT;
        shape_put(v, s, &cut, NULL);
    }
    if (p->blur_style == BLUR_SOLID) {
        sharp.p.blend = MEGLER_GFX_BLEND_PLUS;
        shape_put(v, s, &sharp, sh);
    }
    if (p->blur_style == BLUR_INNER) cv_restore(v);
    if (around) cv_restore(v);
}

/* (long cv, String, int start, int end, float x, float y, int[] paint, long typeface, long shader): Canvas.drawText, the part of the string as one run. */
N(G_cvDrawText)
{
    gcanvas *v = cv_of(c->args[0].j);
    void *face = tf_host(c->args[7].j);
    gshader *sh = sh_of(c->args[8].j);
    const u16 *text;
    i32 count;
    gpaint p;
    gshape s;
    text = text_of(c->args[1].l, c->args[2].i, c->args[3].i, &count);
    if (!v || !text || count <= 0 || !paint_for(c->args[6].l, !sh, &p)) return;
    memset(&s, 0, sizeof(s));
    s.kind = DL_TEXT;
    s.text = text;
    s.count = count;
    s.x = c->args[4].f;
    s.y = c->args[5].f;
    s.face = face;
    shape_call(v, &s, &p, sh);
}

/* ------------------------------------------------- Gfx: display lists drawn */

static void node_play(gcanvas *v, gnode *n, int depth);
static void shadow_play(gcanvas *v, const dl_shadow *o);

/* While the render thread draws a frame the frame walk went through (G_damage): the screen's canvas and the walk's number, by
   whose boxes node_play leaves out a node that draws nowhere in the part drawn; and how many it left out, for its log. */
static MG_THREAD_LOCAL gcanvas *t_cull_v;
static MG_THREAD_LOCAL u32 t_cull_no;
static u32 g_culled;
/*
 * Bitmaps a frame of the window drew (frame_show) whose pixels had been written since the frame recorded them (their version
 * is another): a list draws a bitmap by reference, as it is when the list is drawn, and the render thread draws a frame while
 * the main thread records the next -- so a bitmap written in place for the next frame meanwhile would be shown half written
 * (a WebView's page drawn in software is erased and drawn again in its one bitmap: android/webkit/WebView.java). Counted for
 * the render thread's line; said at once the first time.
 */
static volatile i32 g_rewritten;
static MG_THREAD_LOCAL bool t_in_frame;

static void bitmap_drawn(const gbitmap *b, u32 recorded)
{
    if (!t_in_frame || b->version == recorded) return;
    if (mg_atomic_add(&g_rewritten, 1) == 1)
        mg_warn("gfx: a frame drew a bitmap (%dx%d) whose pixels were written after the frame was recorded: it showed them as they were being written",
                (int)b->w, (int)b->h);
}

static bool rects_meet(const float *a, const float *b) { return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]; }

/* A recorded path as the functions that take a built one take it. */
static void path_view(gpath *p, const float *f, i32 n)
{
    memset(p, 0, offsetof(gpath, fixed));
    p->v = (float *)(mg_addr)f;
    p->n = n;
    p->cap = n;
    p->any = n > 0;
}

/* The calls of a list that draw or clip with a path, each on a frame of its own: a path is large, and lists are drawn inside each other. */
static MG_NOINLINE void play_path(gcanvas *v, const dl_path *o, int kind)
{
    gpath p;
    gpaint paint;
    bool was;
    path_view(&p, (const float *)(o + 1), o->n);
    if (kind == DL_CLIP_PATH) {
        cv_clip_path(v, &p, o->fill, o->op);
        return;
    }
    paint = op_paint(&o->h, &o->p);
    was = shot_on(&o->s);
    if (kind == DL_PATH) draw_path(v, &p, o->fill, &paint, sh_host(o->s.sh));
    else draw_lines(v, (const float *)(o + 1), o->n, o->points != 0, &paint, sh_host(o->s.sh));
    shot_off(&o->s, was);
}

/* Its other calls that draw with a paint, on a frame of their own for the paint's sake. */
static MG_NOINLINE void play_paint(gcanvas *v, const dl_head *h)
{
    float src[4], dst[4];
    gpaint p;
    bool was;
    switch (h->kind) {
    case DL_RECT:
    case DL_RRECT:
    case DL_OVAL: {
        const dl_rect *o = (const dl_rect *)(const void *)h;
        p = op_paint(h, &o->p);
        was = shot_on(&o->s);
        if (h->kind == DL_RECT) draw_rect(v, o->r[0], o->r[1], o->r[2], o->r[3], &p, sh_host(o->s.sh));
        else if (h->kind == DL_RRECT) draw_round_rect(v, o->r[0], o->r[1], o->r[2], o->r[3], o->r[4], o->r[5], &p, sh_host(o->s.sh));
        else draw_oval(v, o->r[0], o->r[1], o->r[2], o->r[3], &p, sh_host(o->s.sh));
        shot_off(&o->s, was);
        break;
    }
    case DL_BITMAP:
    case DL_BITMAP_M: {
        const dl_bitmap *o = (const dl_bitmap *)(const void *)h;
        p = op_paint(h, &o->p);
        bitmap_drawn(o->b, o->version);
        if (h->kind == DL_BITMAP_M) {
            draw_bitmap_m(v, o->b, o->m, &p);
            break;
        }
        memcpy(src, o->src, sizeof(src));
        memcpy(dst, o->dst, sizeof(dst));
        draw_bitmap(v, o->b, src, dst, &p, NULL);
        break;
    }
    case DL_TEXT: {
        const dl_text *o = (const dl_text *)(const void *)h;
        p = op_paint(h, &o->p);
        was = shot_on(&o->s);
        draw_text(v, (const u16 *)(const void *)(o + 1), o->count, o->x, o->y, &p, o->face, sh_host(o->s.sh));
        shot_off(&o->s, was);
        break;
    }
    default: break;
    }
}

/* A layer a list saves. */
static MG_NOINLINE void play_layer(gcanvas *v, const dl_layer *o)
{
    megler_gfx_paint p;
    memset(&p, 0, sizeof(p));
    p.color = (u32)o->alpha << 24;
    p.blend = o->blend;
    p.filter_mode = o->filter_mode;
    p.filter_color = o->filter_color;
    p.filter_matrix = op_matrix(&o->h);
    cv_save_by(v, o->bounded ? o->bounds : NULL, true, o->alpha, o->blend, o->blurred ? o->blur : NULL,
               p.filter_mode >= 0 || p.filter_matrix ? &p : NULL);
}

static void play_mesh(gcanvas *v, const dl_mesh *o);

/*
 * A list drawn on a canvas: every call again, on this canvas, from the
 * matrix and clip it has now. It is drawn inside a save of its own, as
 * Android draws a picture or a node's list, so that whatever the list left
 * saved or set is undone after it; a restore it has beyond its own saves is
 * not done.
 */
static void list_play(gcanvas *v, gdlist *l, int depth)
{
    float base[6];
    i32 floor_depth;
    size_t at;
    if (!v || !l) return;
    if (depth > DL_DEPTH) {
        mg_note_once("gfx: display lists drawn inside each other more than %d deep, which is a list that draws itself: what is deeper is left out", DL_DEPTH);
        return;
    }
    dl_ref(l);
    cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    floor_depth = v->depth;
    memcpy(base, cv_state(v)->m, sizeof(base));
    for (at = 0; at < l->n; at += ((const dl_head *)(const void *)(l->ops + at))->size) {
        const dl_head *h = (const dl_head *)(const void *)(l->ops + at);
        switch (h->kind) {
        case DL_SAVE: cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL); break;
        case DL_SAVE_LAYER: play_layer(v, (const dl_layer *)h); break;
        case DL_RESTORE:
            if (v->depth > floor_depth) cv_restore(v);
            break;
        case DL_MATRIX: {
            const dl_matrix *o = (const dl_matrix *)h;
            cv_matrix(v, o->m, o->set != 0, base);
            break;
        }
        case DL_CLIP_RECT: {
            const dl_rect *o = (const dl_rect *)h;
            cv_clip_rect(v, o->r[0], o->r[1], o->r[2], o->r[3], o->op);
            break;
        }
        case DL_CLIP_PATH:
        case DL_PATH:
        case DL_LINES: play_path(v, (const dl_path *)h, h->kind); break;
        case DL_COLOR: draw_color(v, ((const dl_color *)h)->color, ((const dl_color *)h)->blend); break;
        case DL_RECT:
        case DL_RRECT:
        case DL_OVAL:
        case DL_BITMAP:
        case DL_BITMAP_M:
        case DL_TEXT: play_paint(v, h); break;
        case DL_NODE: node_play(v, ((const dl_node *)h)->node, depth + 1); break;
        case DL_SHADOW: shadow_play(v, (const dl_shadow *)h); break;
        case DL_LIST: list_play(v, ((const dl_list *)h)->list, depth + 1); break;
        case DL_TEXTURE: draw_texture(v, ((const dl_texture *)h)->id, ((const dl_texture *)h)->dst, ((const dl_texture *)h)->alpha); break;
        case DL_MESH: play_mesh(v, (const dl_mesh *)h); break;
        default: break;
        }
    }
    while (v->depth >= floor_depth) cv_restore(v);
    dl_unref(l);
}

/* A node's outline as the clip: its rectangle, with round corners when it has a radius, or its path. */
static MG_NOINLINE void node_clip_outline(gcanvas *v, const gnode *n)
{
    gpath p;
    float rad[8];
    int i;
    if (n->outline_kind == 2) {
        path_view(&p, n->outline_path, n->outline_n);
        cv_clip_path(v, &p, n->outline_fill, MEGLER_GFX_CLIP_INTERSECT);
    } else if (n->radius > 0) {
        for (i = 0; i < 8; i++) rad[i] = n->radius;
        path_init(&p);
        path_round_rect(&p, n->outline[0], n->outline[1], n->outline[2], n->outline[3], rad);
        cv_clip_path(v, &p, MEGLER_GFX_WINDING, MEGLER_GFX_CLIP_INTERSECT);
        path_free(&p);
    } else {
        cv_clip_rect(v, n->outline[0], n->outline[1], n->outline[2], n->outline[3], MEGLER_GFX_CLIP_INTERSECT);
    }
}

/*
 * A node whose layer has a colour filter, for a shell whose layers cannot
 * have one (no save_layer_paint): drawn into a bitmap of the node's size and
 * the bitmap put on with the layer's paint, as every node was drawn before
 * nodes kept lists.
 */
static MG_NOINLINE void node_through_bitmap(gcanvas *v, const gnode *n, gdlist *l, float w, float h, int depth)
{
    i32 bw = (i32)ceil(w), bh = (i32)ceil(h);
    float src[4], dst[4];
    gbitmap *b;
    gcanvas *t;
    gpaint p;
    b = bm_new(bw > 0 ? bw : 1, bh > 0 ? bh : 1);
    if (!b) return;
    t = cv_make(b);
    list_play(t, l, depth);
    paint_unpack(n->layer_paint, P_COUNT_MATRIX, &p);
    p.p.color = (p.p.color & 0x00FFFFFFu) | (u32)n->layer_alpha << 24;
    src[0] = src[1] = dst[0] = dst[1] = 0;
    src[2] = dst[2] = (float)b->w;
    src[3] = dst[3] = (float)b->h;
    draw_bitmap(v, b, src, dst, &p, NULL);
    /* This temporary has no readers after the composition. Its canvas must
       submit pending commands, but reading its pixels back would be wasted. */
    if (t->host && G.canvas_discard) {
        while (t->depth > 0) cv_restore(t);
        GFX(G.canvas_discard(G.user, t->host));
        t->host = NULL;
        t->dirty = false;
    }
    cv_free(t);
    bm_free(b);
}

/* The same through a layer of the shell's, which it puts on by the paint. */
static MG_NOINLINE void node_through_filter(gcanvas *v, const gnode *n, gdlist *l, const float *bounds, int depth)
{
    gpaint p;
    if (!(bounds[2] > bounds[0]) || !(bounds[3] > bounds[1])) return;
    paint_unpack(n->layer_paint, P_COUNT_MATRIX, &p);
    p.p.color = (p.p.color & 0x00FFFFFFu) | (u32)n->layer_alpha << 24;
    cv_save_layer(v, bounds, &p.p);
    list_play(v, l, depth);
}

/* ------------------------------------------------------- a node's RenderEffect */

/*
 * What Android's RenderEffect makes of the picture a node draws before it is put where the node is (android.graphics.RenderEffect
 * and RenderNode.setRenderEffect, overlaid; a View's effect is its node's; Compose's Modifier.blur and graphicsLayer give a
 * layer's node one). An effect is a tree: each kind does its part to what its input gives, and an effect with no input takes the
 * node's own picture, cut to the node's size as the layer is that Android draws it into. It is drawn from the outside in, by
 * layers inside each other: a blur is a layer the shell blurs, a colour filter one it puts on by a paint, what is moved is drawn
 * moved, what is blended is a layer put on another. Only a RuntimeShader needs the picture itself: that is drawn into a bitmap,
 * and the program run over it (mg_agsl.c).
 *
 * A node's effects were left out, whatever they were, and of a View's all but the blur.
 */
enum { FX_BLUR = 1, FX_PAINT, FX_OFFSET, FX_LIST, FX_BLEND, FX_PROGRAM, FX_CHAIN };
#define FX_DEPTH 48                    /* effects made of effects, deeper than this, are what they are made of */
#define FX_FEWER 0.7f                  /* a step to fewer pixels each way, and FX_LEAST the least of them */
#define FX_LEAST 0.2f

/* What a program may take of a frame before it is run on fewer pixels (fx_fewer); 0: as long as it does (the tests). */
static float g_fx_budget = 25000000.0f;
void mg_java_gfx_effect_budget(float ns) { g_fx_budget = ns; }

struct geffect {
    u32 magic;
    i32 refs;                          /* the Java's RenderEffect, the effects made of it, each node that has it */
    i32 kind, deep;
    float f[3];                        /* FX_BLUR: Android's radii, and whether the edge is carried on; FX_OFFSET: how far */
    i32 paint[P_COUNT_MATRIX];         /* FX_PAINT: the colour filter, FX_BLEND: the mode, in Paint.mP's places */
    gdlist *list;                      /* FX_LIST: what is there in the picture's place, a bitmap or a shader's colours everywhere */
    mg_agsl *rs;                       /* FX_PROGRAM: the RuntimeShader as it was when the effect was made, */
    char *child;                       /* the input of its that is given the picture (NULL: none) */
    bool ran_away;
    geffect *in, *in2;                 /* FX_BLEND: what is under, and what is put on it; FX_CHAIN: the outer effect and the inner */
};

/* What an effect without an input is given: another effect's picture, or in the end the node's. */
typedef struct fx_from {
    const geffect *fx;
    const struct fx_from *from;        /* what that effect is given in its turn */
    gdlist *list;                      /* the node's list and its size, where fx is NULL */
    float w, h;
    int depth;
    float fewer;                       /* on how many of the canvas's pixels each way a program is run (fx_fewer) */
} fx_from;

static geffect *fx_of(i64 h)
{
    geffect *e = (geffect *)pointer(h);
    return e && e->magic == FX_MAGIC ? e : NULL;
}

static geffect *fx_ref(geffect *e)
{
    if (!e) return NULL;
    mg_lock_acquire(&g_lock);
    e->refs++;
    mg_lock_release(&g_lock);
    return e;
}

static void fx_unref(geffect *e)
{
    bool last;
    if (!e) return;
    mg_lock_acquire(&g_lock);
    last = --e->refs == 0;
    mg_lock_release(&g_lock);
    if (!last) return;
    dl_unref(e->list);
    mg_agsl_free(e->rs);
    free(e->child);
    fx_unref(e->in);
    fx_unref(e->in2);
    e->magic = 0;
    free(e);
}

static bool fx_reach(const geffect *e, const fx_from *from, float *r);
static void fx_play(gcanvas *v, const geffect *e, const fx_from *from);

/* How far round a layer's own pixels its blur is seen, for one of Android's radii: three standard deviations, and one for the edge. */
static float blur_reach(float radius) { return radius > 0 ? 3 * (0.57735f * radius + 0.5f) + 1 : 0; }

/* The box an effect's input draws in, in the node's coordinates. False: it can draw anywhere. */
static bool fx_input_reach(const geffect *in, const fx_from *from, float *r)
{
    if (in) return fx_reach(in, from, r);
    if (from->fx) return fx_reach(from->fx, from->from, r);
    r[0] = r[1] = 0;
    r[2] = from->w;
    r[3] = from->h;
    return true;
}

/* Whether a colour filter gives colour to a pixel that has none. */
static bool filter_fills(const i32 *paint)
{
    gpaint p;
    paint_unpack(paint, P_COUNT_MATRIX, &p);
    if (p.p.filter_matrix) return matrixed(p.p.filter_matrix, 0) >> 24 != 0;
    return p.p.filter_mode >= 0 && filtered(p.p.filter_mode, p.p.filter_color, 0) >> 24 != 0;
}

/* The box an effect draws in. False: it can draw anywhere, and only the clip bounds it. */
static bool fx_reach(const geffect *e, const fx_from *from, float *r)
{
    float s[4];
    switch (e->kind) {
    case FX_BLUR:
        if (!fx_input_reach(e->in, from, r)) return false;
        /* (With its edge carried on it ends where the picture does.) */
        if (e->f[2] == 0 && r[2] > r[0] && r[3] > r[1]) {
            r[0] -= blur_reach(e->f[0]);
            r[1] -= blur_reach(e->f[1]);
            r[2] += blur_reach(e->f[0]);
            r[3] += blur_reach(e->f[1]);
        }
        return true;
    case FX_PAINT: return !filter_fills(e->paint) && fx_input_reach(e->in, from, r);
    case FX_OFFSET:
        if (!fx_input_reach(e->in, from, r)) return false;
        r[0] += e->f[0];
        r[1] += e->f[1];
        r[2] += e->f[0];
        r[3] += e->f[1];
        return true;
    case FX_BLEND:
        if (!fx_input_reach(e->in, from, r) || !fx_input_reach(e->in2, from, s)) return false;
        if (s[0] < r[0]) r[0] = s[0];
        if (s[1] < r[1]) r[1] = s[1];
        if (s[2] > r[2]) r[2] = s[2];
        if (s[3] > r[3]) r[3] = s[3];
        return true;
    case FX_CHAIN: {
        fx_from inner;
        memset(&inner, 0, sizeof(inner));
        inner.fx = e->in2;
        inner.from = from;
        return fx_reach(e->in, &inner, r);
    }
    default: return false;
    }
}

/* What an effect is given, drawn. */
static void fx_input(gcanvas *v, const geffect *in, const fx_from *from)
{
    i32 d = v->depth;
    if (in) {
        fx_play(v, in, from);
        return;
    }
    if (from->fx) {
        fx_play(v, from->fx, from->from);
        return;
    }
    cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    if (cv_clip_rect(v, 0, 0, from->w, from->h, MEGLER_GFX_CLIP_INTERSECT)) list_play(v, from->list, from->depth);
    while (v->depth > d) cv_restore(v);
}

/* One program at a time: a node drawn on the screen can be drawn into a bitmap of the app's meanwhile, with the same instance of it. */
static mg_lock g_fx_run = MG_LOCK_NAMED("a RenderEffect's program");

/*
 * On how many of its pixels each way a node's programs are run: all of them, or fewer where they take more than their part of a frame.
 * Decided when the whole of what the effect draws is drawn, and kept while parts of it are drawn again: a part on other pixels than the rest
 * would be sharper or less sharp than what is beside it. `was`: how it is on the screen now, 0 before anything was; `area`: the pixels of
 * the whole.
 */
static float fx_fewer(const geffect *e, float was, double area)
{
    float one, other, ns, now = was > 0 ? was : 1;
    if (e->kind == FX_PROGRAM && g_fx_budget > 0) {
        /* (Not run before: a thousand pixels of it first, where the whole is many. A phone took most of a second for its first frame.) */
        if (!(mg_agsl_cost(e->rs) > 0) && area > 1 << 16) {
            static const float as_it_is[6] = { 1, 0, 0, 0, 1, 0 };
            u32 *some = (u32 *)mg_alloc(sizeof(u32) * 1024);
            mg_lock_acquire(&g_fx_run);
            mg_agsl_render(e->rs, some, 64, 16, 64 * 4, as_it_is);
            mg_lock_release(&g_fx_run);
            free(some);
        }
        ns = mg_agsl_cost(e->rs);
        while (now > FX_LEAST && area * now * now * ns > g_fx_budget) now *= FX_FEWER;
        /* (Up again only where that leaves room: it would go back and forth.) */
        if (now < 1 && area * now * now * ns / (FX_FEWER * FX_FEWER) < g_fx_budget * 0.6f) now = now / FX_FEWER > 0.99f ? 1 : now / FX_FEWER;
        return now;
    }
    if (!e->in && !e->in2) return e->kind == FX_PROGRAM ? 1 : now;
    one = e->in ? fx_fewer(e->in, was, area) : 1;
    other = e->in2 ? fx_fewer(e->in2, was, area) : 1;
    return one < other ? one : other;
}

/* Whether a program is part of the effect. */
static bool fx_runs(const geffect *e) { return e && (e->kind == FX_PROGRAM || fx_runs(e->in) || fx_runs(e->in2)); }


/*
 * A RuntimeShader over the picture it is given (RenderEffect.createRuntimeShaderEffect), or over nothing (createShaderEffect with
 * one). The picture is drawn into a bitmap at the canvas's scale, whole, since the program may look at any of it; the program is run
 * for what of the canvas can be drawn on, its coordinates the node's, and what it makes is drawn as a bitmap. One that takes too
 * long for a frame is run on fewer pixels (fx_fewer). One that ran away leaves the picture as it was.
 */
static MG_NOINLINE void fx_program(gcanvas *v, geffect *e, const fx_from *from)
{
    const float *clip = cv_state(v)->clip;
    float inv[6], at[4], from_box[4], src[4], dst[4], m[6], own[6], scale, k, det;
    i32 x0, y0, w, h, sx = 0, sy = 0;
    gbitmap *in = NULL, *out;
    gcanvas *t;
    gpaint p;
    bool ok;
    u64 t0;
    static volatile i32 said;
    if (e->ran_away || !matrix_invert(cv_state(v)->m, inv)) {
        fx_input(v, NULL, from);
        return;
    }
    matrix_box(inv, clip[0], clip[1], clip[2], clip[3], at);
    det = cv_state(v)->m[0] * cv_state(v)->m[4] - cv_state(v)->m[1] * cv_state(v)->m[3];
    scale = (float)sqrt(fabs((double)det));
    if (!(scale > 0.25f)) scale = 0.25f;
    if (scale > 4) scale = 4;
    det = scale;
    if (from->fewer > 0) scale *= from->fewer;
    while ((double)(at[2] - at[0]) * scale * (double)(at[3] - at[1]) * scale > 3 << 20 && scale > 0.05f) scale *= FX_FEWER;
    /* (A pixel more on each side where they are drawn larger: what is between two is of both.) */
    x0 = whole(floor(at[0] * scale)) - (scale < det);
    y0 = whole(floor(at[1] * scale)) - (scale < det);
    w = whole(ceil(at[2] * scale)) + (scale < det) - x0;
    h = whole(ceil(at[3] * scale)) + (scale < det) - y0;
    if (w <= 0 || h <= 0 || (double)w * h > 16 << 20) return;
    k = 1 / scale;
    if (e->child) {
        i32 sw, sh;
        if (!fx_input_reach(NULL, from, from_box)) memcpy(from_box, at, sizeof(at));
        sx = whole(floor(from_box[0] * scale));
        sy = whole(floor(from_box[1] * scale));
        sw = whole(ceil(from_box[2] * scale)) - sx;
        sh = whole(ceil(from_box[3] * scale)) - sy;
        if (sw > 0 && sh > 0 && (double)sw * sh <= 16 << 20) in = bm_new(sw, sh);
        if (in) {
            t = cv_make(in);
            matrix_identity(m);
            m[0] = m[4] = scale;
            m[2] = (float)-sx;
            m[5] = (float)-sy;
            cv_matrix(t, m, true, NULL);
            fx_input(t, NULL, from);
            bm_settle(in);
            cv_free(t);
        }
    }
    out = bm_new(w, h);
    if (!out) {
        if (in) bm_free(in);
        return;
    }
    m[0] = m[4] = k;
    m[1] = m[3] = 0;
    m[2] = (float)x0 * k;
    m[5] = (float)y0 * k;
    own[0] = own[4] = scale;
    own[1] = own[3] = 0;
    own[2] = (float)-sx;
    own[5] = (float)-sy;
    mg_lock_acquire(&g_fx_run);
    if (e->child && in) mg_agsl_child_image(e->rs, e->child, (const u32 *)(const void *)in->px, in->w, in->h, in->stride, 0, 0, 3, 3, true, own);
    else if (e->child) mg_agsl_child_none(e->rs, e->child);
    t0 = mg_time_monotonic_ns();
    ok = mg_agsl_render(e->rs, (u32 *)(void *)out->px, w, h, out->stride, m);
    t0 = mg_time_monotonic_ns() - t0;
    mg_lock_release(&g_fx_run);
    if (in) bm_free(in);
    if (mg_atomic_add(&said, 1) <= 3)
        mg_info("gfx: a RenderEffect's AGSL program is run here, over %dx%d pixels in %.1f ms, on %.2f of the canvas's each way (said three times)", (int)w, (int)h,
                (double)t0 / 1e6, (double)from->fewer);
    if (ok) {
        bm_changed(out);
        paint_unpack(NULL, 0, &p);
        p.p.flags = scale != 1 ? MEGLER_GFX_FILTER_BITMAP : 0;
        src[0] = src[1] = 0;
        src[2] = (float)w;
        src[3] = (float)h;
        dst[0] = (float)x0 * k;
        dst[1] = (float)y0 * k;
        dst[2] = (float)(x0 + w) * k;
        dst[3] = (float)(y0 + h) * k;
        draw_bitmap(v, out, src, dst, &p, NULL);
    } else {
        e->ran_away = true;
        mg_warn("gfx: a RenderEffect's AGSL program ran away (a loop of too many turns, or inputs nested too deep): its picture is drawn without it");
        fx_input(v, NULL, from);
    }
    bm_free(out);
}

/* An effect drawn: its part done to what it is given. */
static void fx_play(gcanvas *v, const geffect *e, const fx_from *from)
{
    const i32 d = v->depth;
    float r[4], m[6];
    bool boxed;
    gpaint p;
    if (cv_state(v)->empty) return;
    boxed = fx_reach(e, from, r);
    if (boxed && (!(r[2] > r[0]) || !(r[3] > r[1]))) return;
    switch (e->kind) {
    case FX_BLUR:
        /* (A picture whose edge is carried on is its layer's whole; else the layer has room for the blur round it.) */
        if (e->f[0] > 0 || e->f[1] > 0) cv_save(v, boxed ? r : NULL, true, 255, MEGLER_GFX_BLEND_SRC_OVER, e->f);
        fx_input(v, e->in, from);
        break;
    case FX_PAINT:
        paint_unpack(e->paint, P_COUNT_MATRIX, &p);
        p.p.color = 0xFF000000u;
        p.p.blend = MEGLER_GFX_BLEND_SRC_OVER;
        cv_save_layer(v, boxed ? r : NULL, &p.p);
        fx_input(v, e->in, from);
        break;
    case FX_OFFSET:
        cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
        matrix_identity(m);
        m[2] = e->f[0];
        m[5] = e->f[1];
        cv_matrix(v, m, false, NULL);
        fx_input(v, e->in, from);
        break;
    case FX_LIST: list_play(v, e->list, from->depth + 1); break;
    case FX_BLEND:
        paint_unpack(e->paint, P_COUNT, &p);
        p.p.color = 0xFF000000u;
        p.p.filter_mode = -1;
        p.p.filter_matrix = NULL;
        cv_save(v, boxed ? r : NULL, true, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
        fx_input(v, e->in, from);
        cv_save_layer(v, boxed ? r : NULL, &p.p);
        fx_input(v, e->in2, from);
        break;
    case FX_PROGRAM: fx_program(v, (geffect *)(uintptr_t)e, from); break;
    case FX_CHAIN: {
        fx_from inner;
        memset(&inner, 0, sizeof(inner));
        inner.fx = e->in2;
        inner.from = from;
        inner.depth = from->depth;
        inner.fewer = from->fewer;
        fx_play(v, e->in, &inner);
        break;
    }
    default: break;
    }
    while (v->depth > d) cv_restore(v);
}

/* What an effect made of a node's list is given: the list, cut to the node's size. */
static void fx_own(fx_from *own, gdlist *l, float w, float h, int depth)
{
    memset(own, 0, sizeof(*own));
    own->list = l;
    own->w = w;
    own->h = h;
    own->depth = depth;
}

/*
 * A node drawn through its effect. The clips of the node cut what the effect makes, not what it is made of, and its layer's alpha,
 * mode and filter are for that too; a translucent node is not cut to its bounds (RenderNodeDrawable, setViewProperties). What the
 * frame walk found of the nodes in it is where they draw without the effect: none is left out by it.
 */
static MG_NOINLINE void node_through_effect(gcanvas *v, gnode *live, const gnode *n, gdlist *l, float w, float h, int depth)
{
    gcanvas *culled = t_cull_v;
    const float *clip = cv_state(v)->clip, *all = n->seen_box;
    float r[4];
    bool boxed;
    fx_from own;
    gpaint p;
    fx_own(&own, l, w, h, depth);
    own.fewer = n->fx_fewer > 0 ? n->fx_fewer : 1;
    if (fx_runs(n->fx)) {
        /* (On the screen, by where the frame walk found the effect to draw: the whole of it, or a part again. Anywhere else as it is there.) */
        const bool screen = culled == v && n->seen_no == t_cull_no && n->seen_any && !n->seen_multi;
        if (screen && clip[0] <= all[0] && clip[1] <= all[1] && clip[2] >= all[2] && clip[3] >= all[3]) {
            own.fewer = fx_fewer(n->fx, n->fx_fewer, (double)(all[2] - all[0]) * (double)(all[3] - all[1]));
            mg_lock_acquire(&g_lock);
            live->fx_fewer = own.fewer;
            mg_lock_release(&g_lock);
        }
    }
    if ((n->flags & RN_CLIP_BOUNDS) && n->alpha >= 1) cv_clip_rect(v, 0, 0, w, h, MEGLER_GFX_CLIP_INTERSECT);
    if (n->flags & RN_CLIP_RECT) cv_clip_rect(v, n->clip[0], n->clip[1], n->clip[2], n->clip[3], MEGLER_GFX_CLIP_INTERSECT);
    if (n->flags & RN_CLIP_OUTLINE) node_clip_outline(v, n);
    if (cv_state(v)->empty) return;
    paint_unpack(n->flags & RN_LAYER_PAINT ? n->layer_paint : NULL, P_COUNT_MATRIX, &p);
    p.p.color = (p.p.color & 0x00FFFFFFu) | (u32)n->layer_alpha << 24;
    if (n->layer_alpha < 255 || p.p.blend != MEGLER_GFX_BLEND_SRC_OVER || p.p.filter_mode >= 0 || p.p.filter_matrix) {
        boxed = fx_reach(n->fx, &own, r);
        if (boxed && (!(r[2] > r[0]) || !(r[3] > r[1]))) return;
        cv_save_layer(v, boxed ? r : NULL, &p.p);
    }
    t_cull_v = NULL;
    fx_play(v, n->fx, &own);
    t_cull_v = culled;
}

/*
 * A node drawn on a canvas as Android's RenderNodeDrawable draws it, with
 * the properties it has now: moved to (left, top), through its matrix; a
 * layer when it has one or is translucent, bounded by its own rectangle (and
 * its clip rectangle), put on with its alpha and the layer paint's mode;
 * otherwise clipped to its bounds when it clips to them, and to its clip
 * rectangle; then to its outline; then its list, through its effect when it
 * has one (node_through_effect). Nothing is drawn of a node
 * with no list, no alpha, or an outline to clip to that is empty.
 */
static void node_play(gcanvas *v, gnode *live, int depth)
{
    float w, h, through[6], at[6] = { 1, 0, 0, 0, 1, 0 }, bounds[4];
    i32 d0, flags, blend = MEGLER_GFX_BLEND_SRC_OVER, filter = -1;
    gdlist *l;
    gnode copy, *n = &copy;
    float outline_path[128], *outline_made = NULL;
    if (!v || !live) return;
    /*
     * The node as it is now, read under the lock its setter writes it under (rnSet): the render thread draws a frame while
     * the main thread may set the properties for the next. Its outline's path is copied too, as the setter frees the one
     * it replaces.
     */
    mg_lock_acquire(&g_lock);
    l = live->list;
    if (l) l->refs++;
    copy = *live;
    if (copy.fx) copy.fx->refs++;
    if (copy.outline_path && copy.outline_n > 0) {
        float *to = copy.outline_n <= (i32)MG_COUNT(outline_path) ? outline_path : (outline_made = (float *)mg_alloc(sizeof(float) * (size_t)copy.outline_n));
        memcpy(to, copy.outline_path, sizeof(float) * (size_t)copy.outline_n);
        copy.outline_path = to;
    }
    mg_lock_release(&g_lock);
    flags = n->flags;
    if (flags & RN_LAYER_PAINT) {
        blend = blend_number(n->layer_paint[P_XFER]);
        filter = n->layer_paint[P_CFMODE];
    }
    if (!l || !(n->alpha > 0) || ((flags & RN_CLIP_OUTLINE) && !n->outline_kind) || ((flags & RN_LAYER) && blend == MEGLER_GFX_BLEND_DST)) {
        dl_unref(l);
        fx_unref(copy.fx);
        free(outline_made);
        return;
    }
    /*
     * Nothing of it can show where the clip is empty: a view's list under a parent that clips it away while part of the screen
     * is drawn (the views' lists: android.view.View, overlaid), every call of it skipped. Nor where the frame walk found it
     * drawing nowhere in the part of the screen the frame draws (G_damage): a node drawn once in the frame, by its box then.
     */
    if (cv_state(v)->empty ||
        (t_cull_v == v && copy.seen_no == t_cull_no && !copy.seen_multi && (!copy.seen_any || !rects_meet(copy.seen_box, cv_state(v)->clip)))) {
        if (!cv_state(v)->empty) g_culled++;
        dl_unref(l);
        fx_unref(copy.fx);
        free(outline_made);
        return;
    }
    w = n->right - n->left;
    h = n->bottom - n->top;
    d0 = v->depth;
    cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    at[2] = n->left;
    at[5] = n->top;
    if (flags & RN_IDENTITY) memcpy(through, at, sizeof(through));
    else matrix_concat(at, n->m, through);
    cv_matrix(v, through, false, NULL);
    if (n->fx) {
        node_through_effect(v, live, n, l, w, h, depth);
        while (v->depth > d0) cv_restore(v);
        dl_unref(l);
        fx_unref(copy.fx);
        free(outline_made);
        return;
    }
    if (flags & RN_LAYER) {
        bounds[0] = bounds[1] = 0;
        bounds[2] = w;
        bounds[3] = h;
        if (flags & RN_CLIP_RECT) {
            if (n->clip[0] > bounds[0]) bounds[0] = n->clip[0];
            if (n->clip[1] > bounds[1]) bounds[1] = n->clip[1];
            if (n->clip[2] < bounds[2]) bounds[2] = n->clip[2];
            if (n->clip[3] < bounds[3]) bounds[3] = n->clip[3];
        }
        if (filter >= 0) {
            /* (Clipped before it: a filter can give transparent pixels a colour, and those outside are none of the node's.) */
            cv_clip_rect(v, bounds[0], bounds[1], bounds[2], bounds[3], MEGLER_GFX_CLIP_INTERSECT);
            if (flags & RN_CLIP_OUTLINE) node_clip_outline(v, n);
            if (G.save_layer_paint) node_through_filter(v, n, l, bounds, depth);
            else node_through_bitmap(v, n, l, w, h, depth);
            while (v->depth > d0) cv_restore(v);
            dl_unref(l);
            free(outline_made);
            return;
        }
        /* A layer with no area is no layer to cv_save: the node then draws nothing. */
        if (!(bounds[2] > bounds[0]) || !(bounds[3] > bounds[1])) cv_clip_rect(v, 0, 0, 0, 0, MEGLER_GFX_CLIP_INTERSECT);
        else cv_save(v, bounds, true, n->layer_alpha, blend, NULL);
    } else {
        if (flags & RN_CLIP_BOUNDS) cv_clip_rect(v, 0, 0, w, h, MEGLER_GFX_CLIP_INTERSECT);
        if (flags & RN_CLIP_RECT) cv_clip_rect(v, n->clip[0], n->clip[1], n->clip[2], n->clip[3], MEGLER_GFX_CLIP_INTERSECT);
    }
    if (flags & RN_CLIP_OUTLINE) node_clip_outline(v, n);
    list_play(v, l, depth);
    while (v->depth > d0) cv_restore(v);
    dl_unref(l);
    free(outline_made);
}

/* ------------------------------------------- Gfx: the shadows under raised nodes */

/*
 * A node that stands higher than what it lies on (rnShadow: a View's elevation and translationZ, a RenderNode's) has the two
 * shadows Android gives it (mg_shade.h). The list that draws the node draws them first, by a call of their own (DL_SHADOW:
 * ViewGroup.dispatchDraw puts several of like height before all of those nodes, as Android does), and they are drawn when
 * the list is, from what the node is then: the shape of its outline, its place, its height. They are drawn from small
 * pictures through the shell's draw_bitmap, a corner's stretched between the corners, so that a shadow of any size costs a
 * few small draws and no shell has to know of shadows. The flag no-shadows draws none.
 */

static bool shadows_on(void)
{
    static int on = -1;
    if (on < 0) on = !mg_flag("no-shadows");
    return on > 0;
}

/* The light (Gfx.light), read and set under g_lock. z 0: none has been said, and nothing has a shadow. */
static mg_shade_light g_light;

/* A node's two shadows as they are drawn from one place: worked out by shade_of. Compared byte by byte (walk_shadow): no holes. */
typedef struct gshade {
    mg_shade_part part[MG_SHADE_PARTS];
    mg_shade_box caster;               /* the node's outline, in the coordinates the parts are in */
    u32 alpha[MG_SHADE_PARTS], rgb[MG_SHADE_PARTS];
    i32 covers;                        /* the node hides all that is under its outline: what of a shadow lies there is not drawn */
    i32 upright;                       /* the coordinates are the canvas's pixels; else the node's own, drawn through m */
    i32 shape;                         /* the outline is no rectangle with round corners: a picture of its own */
    u32 shape_sum;                     /* ... of this path */
    float m[6];
    float box[4];                      /* what both of them draw in, in the canvas's pixels */
} gshade;

typedef struct gedges {
    float *v;
    i32 n, cap;                        /* edges */
    const float *m;                    /* the matrix they go through, or none */
} gedges;

static void edge_keep(void *ctx, float x0, float y0, float x1, float y1)
{
    gedges *e = (gedges *)ctx;
    float *q;
    if (e->n >= e->cap) {
        e->cap = e->cap * 2 + 64;
        e->v = (float *)mg_realloc(e->v, sizeof(float) * 4 * (size_t)e->cap);
    }
    if (e->m) {
        map_point(e->m, x0, y0, &x0, &y0);
        map_point(e->m, x1, y1, &x1, &y1);
    }
    q = e->v + 4 * (size_t)e->n++;
    q[0] = x0;
    q[1] = y0;
    q[2] = x1;
    q[3] = y1;
}

/* What a node casts its shadow with, from its outline: worked out as the outline is set (rnSet), not each time it is drawn. */
static i32 cast_of(i32 kind, const float *box, float radius, const float *path, i32 path_n, i32 fill, mg_shade_box *out)
{
    gedges e;
    gpath p;
    i32 i, got;
    memset(out, 0, sizeof(*out));
    if (kind == 1) {
        if (!(box[2] > box[0]) || !(box[3] > box[1])) return CAST_NONE;
        memcpy(out->side, box, sizeof(out->side));
        for (i = 0; i < 4; i++) out->round[i] = radius;
        mg_shade_fit(out);
        return CAST_ROUND;
    }
    if (kind != 2 || path_n <= 0 || (fill & FILL_INVERSE)) return CAST_NONE;
    memset(&e, 0, sizeof(e));
    path_view(&p, path, path_n);
    path_edges(&p, true, edge_keep, &e);
    got = mg_shade_shape_box(e.v, e.n, out) ? CAST_ROUND : out->side[2] > out->side[0] ? CAST_SHAPE : CAST_NONE;
    free(e.v);
    return got;
}

/* The bytes' sum (FNV-1a), carried on from `sum`. */
static u32 bytes_sum(u32 sum, const void *bytes, size_t n)
{
    const u8 *b = (const u8 *)bytes;
    size_t i;
    for (i = 0; i < n; i++) sum = (sum ^ b[i]) * 16777619u;
    return sum;
}

/* A node copied with the light, under the lock both are set under. Its outline's path stays the node's: only its length is good. */
static void shade_read(const gnode *live, gnode *n, mg_shade_light *light)
{
    mg_lock_acquire(&g_lock);
    *n = *live;
    *light = g_light;
    mg_lock_release(&g_lock);
}

/*
 * The shadows of a node drawn from the matrix `state`, on a canvas in the display's pixels. False: it has none -- it does
 * not stand higher, is not to be seen, has no outline, or none is left of it. Skia draws them in pixels whatever the scale:
 * the height and the light are the display's, not the node's.
 */
static bool shade_of(const gnode *n, const dl_shadow *o, const mg_shade_light *at, const float *state, gshade *s)
{
    static const float k_full[MG_SHADE_PARTS] = { MG_SHADE_AMBIENT_ALPHA, MG_SHADE_SPOT_ALPHA };
    float place[6] = { 1, 0, 0, 0, 1, 0 }, m[6], back[6], r[4], det, unit = 1;
    const float alpha = o->alpha * n->alpha * n->cast_alpha;
    mg_shade_light light = *at;
    mg_shade_box by;
    gbox all;
    int i, k;
    memset(s, 0, sizeof(*s));
    if (!(n->z > 0) || !(alpha > 0) || !n->cast_kind || !(light.z > 0)) return false;
    place[2] = n->left;
    place[5] = n->top;
    matrix_concat(state, place, m);
    if (!(n->flags & RN_IDENTITY)) matrix_concat(m, n->m, m);
    det = m[0] * m[4] - m[1] * m[3];
    if (!isfinite(det) || !(fabsf(det) > 1e-6f) || !isfinite(m[2]) || !isfinite(m[5])) return false;
    s->caster = n->cast;
    s->shape = n->cast_kind == CAST_SHAPE;
    if (n->flags & RN_CLIP_RECT) {
        memset(&by, 0, sizeof(by));
        memcpy(by.side, n->clip, sizeof(by.side));
        if (!mg_shade_cut(&s->caster, &by)) return false;
    }
    if (o->cuts && !mg_shade_cut(&s->caster, &o->cut)) return false;
    /* (Cut, another shape is as good as the rectangle that is left: it is so for as long as an animation lasts.) */
    if (memcmp(s->caster.side, n->cast.side, sizeof(n->cast.side)) != 0) s->shape = 0;
    if (s->shape) {
        s->shape_sum = bytes_sum(bytes_sum(2166136261u, &n->outline_fill, sizeof(n->outline_fill)), &n->outline_sum, sizeof(n->outline_sum));
    }
    s->upright = fabsf(m[1]) + fabsf(m[3]) < 1e-4f * (fabsf(m[0]) + fabsf(m[4]));
    if (s->upright) {
        /* In pixels, a mirrored one's corners changed over. */
        const float scale = sqrtf(fabsf(det));
        by = s->caster;
        matrix_box(m, by.side[0], by.side[1], by.side[2], by.side[3], s->caster.side);
        for (i = 0; i < 4; i++) {
            k = m[0] < 0 ? i ^ 1 : i;
            if (m[4] < 0) k = 3 - k;
            s->caster.round[i] = by.round[k] * scale;
        }
        mg_shade_fit(&s->caster);
        matrix_identity(s->m);
        if (s->shape) s->shape_sum = bytes_sum(s->shape_sum, m, sizeof(float) * 2) ^ bytes_sum(2166136261u, m + 3, sizeof(float) * 2);
    } else {
        if (!matrix_invert(m, back)) return false;
        map_point(back, light.x, light.y, &light.x, &light.y);
        unit = 1 / sqrtf(fabsf(det));
        memcpy(s->m, m, sizeof(s->m));
    }
    mg_shade_parts(&light, &s->caster, n->z, unit, s->part);
    s->covers = alpha >= 1;
    memset(&all, 0, sizeof(all));
    for (k = 0; k < MG_SHADE_PARTS; k++) {
        const u32 color = k == MG_SHADE_AMBIENT ? n->ambient : n->spot;
        s->alpha[k] = (u32)(k_full[k] * alpha * (float)(color >> 24) / 255);
        if (!s->alpha[k]) {
            memset(&s->part[k], 0, sizeof(s->part[k]));
            continue;
        }
        s->rgb[k] = color & 0x00FFFFFFu;
        matrix_box(s->m, s->part[k].border.side[0], s->part[k].border.side[1], s->part[k].border.side[2], s->part[k].border.side[3], r);
        box_add(&all, r);
    }
    if (!all.any) return false;
    s->box[0] = all.l - 1;
    s->box[1] = all.t - 1;
    s->box[2] = all.r + 1;
    s->box[3] = all.b + 1;
    return isfinite(s->box[0]) && isfinite(s->box[1]) && isfinite(s->box[2]) && isfinite(s->box[3]);
}

/*
 * The pictures shadows are drawn from, those last used: a corner's by its cells and the two numbers that make it
 * (mg_shade_mask), a shape's by its path, its part and how far its edge is spread (mg_shade_shape_mask).
 */
typedef struct gmask {
    gbitmap *b;
    u32 key[6], used;
} gmask;

typedef struct gmasks {
    gmask kept[24];
    u32 clock, made;
} gmasks;
static gmasks M;
/* And those that shapes blurred by a BlurMaskFilter are drawn from (blur_kept). */
static gmasks B;
static mg_lock g_mask_lock = MG_LOCK_NAMED("the shadows' pictures");

/* The picture with that key, held for the caller (bm_unref), or NULL: none is kept. */
static gbitmap *mask_kept(gmasks *m, const u32 key[6])
{
    gbitmap *b = NULL;
    int i;
    mg_lock_acquire(&g_mask_lock);
    for (i = 0; i < (int)MG_COUNT(m->kept) && !b; i++)
        if (m->kept[i].b && !memcmp(m->kept[i].key, key, sizeof(m->kept[i].key))) {
            m->kept[i].used = ++m->clock;
            b = m->kept[i].b;
            bm_ref(b);
        }
    mg_lock_release(&g_mask_lock);
    return b;
}

/* A new one kept under its key, in the place of the one not used for the longest. */
static void mask_keep(gmasks *m, const u32 key[6], gbitmap *b)
{
    gbitmap *old;
    gmask *at = &m->kept[0];
    int i;
    mg_lock_acquire(&g_mask_lock);
    for (i = 0; i < (int)MG_COUNT(m->kept) && at->b; i++)
        if (!m->kept[i].b || m->kept[i].used < at->used) at = &m->kept[i];
    old = at->b;
    at->b = b;
    memcpy(at->key, key, sizeof(at->key));
    at->used = ++m->clock;
    m->made++;
    mg_lock_release(&g_mask_lock);
    if (old) bm_free(old);
}

/* All of them let go (another shell's from now on). */
static void masks_drop(void)
{
    int i;
    for (i = 0; i < 2 * (int)MG_COUNT(M.kept); i++) {
        gmask *const at = i < (int)MG_COUNT(M.kept) ? &M.kept[i] : &B.kept[i - (int)MG_COUNT(M.kept)];
        gbitmap *b;
        mg_lock_acquire(&g_mask_lock);
        b = at->b;
        at->b = NULL;
        mg_lock_release(&g_mask_lock);
        if (b) bm_free(b);
    }
}

/* A number above 0 as one of steps 1/16 of a doubling apart, and back: a shadow's edge that is 2 % wider is the same to the eye. */
static i32 step_of(float v) { return whole(floor(log2(v > 1e-6f ? v : 1e-6f) * 16 + 0.5)); }
static float step_back(i32 step) { return (float)exp2(step / 16.0); }

static gbitmap *corner_mask(i32 cells, float round, float reach, u32 rgb)
{
    u32 key[6] = { 0 };
    gbitmap *b;
    key[0] = (u32)cells;
    key[1] = (u32)(round * 64 + 0.5f);
    key[2] = (u32)step_of(reach);
    key[3] = rgb;
    if ((b = mask_kept(&M, key)) != NULL) return b;
    b = bm_new(MG_SHADE_SIDE(cells), MG_SHADE_SIDE(cells));
    if (!b) return NULL;
    mg_shade_mask((u32 *)(void *)b->px, b->stride, cells, (float)key[1] / 64, step_back((i32)key[2]), rgb);
    bm_changed(b);
    bm_ref(b);
    mask_keep(&M, key, b);
    return b;
}

/* The paint a shadow's picture is drawn with: only its alpha and that it is smooth. Its edges are the picture's: the pieces' own are sharp, so that none lies over another's. */
static void shade_paint(gpaint *p, u32 alpha)
{
    paint_unpack(NULL, 0, p);
    p->p.color = alpha << 24;
    p->p.flags = MEGLER_GFX_FILTER_BITMAP;
}

/* One of the shadows of a rectangle with round corners, in nine pieces, those left out that its caster hides. */
static MG_NOINLINE void shade_corners(gcanvas *v, const gshade *s, int k)
{
    const mg_shade_part *a = &s->part[k];
    const float *side = a->border.side, *round = a->border.round;
    float corner = a->reach, half = (side[2] - side[0] < side[3] - side[1] ? side[2] - side[0] : side[3] - side[1]) / 2;
    float xs[4], ys[4], sx[4], sy[4], src[4], dst[4], finest;
    gbitmap *pic[4] = { NULL, NULL, NULL, NULL };
    gpaint p;
    i32 cells = 8, i, j, x, y;
    if (!(half > 0) || !(a->reach > 0)) return;
    for (i = 0; i < 4; i++)
        if (round[i] > corner) corner = round[i];
    if (corner > half) corner = half;
    /* As many cells as pixels, or twelve over the way to its full strength where that is fewer. */
    finest = 12 * corner / a->reach < corner ? 12 * corner / a->reach : corner;
    while (cells < 128 && (float)cells < finest) cells *= 2;
    for (i = 0; i < 4; i++) {
        for (j = 0; j < i && round[j] != round[i]; j++) {}
        if (j < i) {
            pic[i] = pic[j];
            if (pic[i]) bm_ref(pic[i]);
        } else {
            pic[i] = corner_mask(cells, round[i] < corner ? round[i] / corner : 1, corner / a->reach, s->rgb[k]);
        }
    }
    shade_paint(&p, s->alpha[k]);
    xs[0] = side[0];
    xs[1] = side[0] + corner;
    xs[2] = side[2] - corner;
    xs[3] = side[2];
    ys[0] = side[1];
    ys[1] = side[1] + corner;
    ys[2] = side[3] - corner;
    ys[3] = side[3];
    if (s->upright)
        for (i = 1; i < 3; i++) {
            /* (Between whole pixels, for a shell that smooths a bitmap's edges whatever it is told.) */
            xs[i] = floorf(xs[i] + 0.5f);
            ys[i] = floorf(ys[i] + 0.5f);
        }
    /* Where those lie in the picture: less than a cell off the corner's inner side, for the whole pixels, and the three cells after it are as its last. */
    sx[0] = sy[0] = 0;
    sx[1] = (xs[1] - xs[0]) / corner * (float)cells;
    sy[1] = (ys[1] - ys[0]) / corner * (float)cells;
    sx[3] = sy[3] = (float)MG_SHADE_SIDE(cells);
    sx[2] = sx[3] - (xs[3] - xs[2]) / corner * (float)cells;
    sy[2] = sy[3] - (ys[3] - ys[2]) / corner * (float)cells;
    for (y = 0; y < 3; y++)
        for (x = 0; x < 3; x++) {
            gbitmap *b = pic[y == 2 ? (x == 2 ? 2 : 3) : x == 2 ? 1 : 0];
            dst[0] = xs[x];
            dst[1] = ys[y];
            dst[2] = xs[x + 1];
            dst[3] = ys[y + 1];
            if (!b || !(dst[2] > dst[0]) || !(dst[3] > dst[1]) || (s->covers && mg_shade_inside(&s->caster, dst))) continue;
            /* (Between the corners the middle one of the three cells that are alike: whatever a smooth shell reads beside it is the same.) */
            src[0] = x == 1 ? (float)(cells + 1) : sx[x];
            src[1] = y == 1 ? (float)(cells + 1) : sy[y];
            src[2] = x == 1 ? (float)(cells + 2) : sx[x + 1];
            src[3] = y == 1 ? (float)(cells + 2) : sy[y + 1];
            draw_bitmap(v, b, src, dst, &p, s->m);
        }
    for (i = 0; i < 4; i++)
        if (pic[i]) bm_unref(pic[i]);
}

/* One of the shadows of any other shape, a picture of all of it. `n`'s outline path is the caller's copy. */
static MG_NOINLINE void shade_shape(gcanvas *v, const gshade *s, int k, const gnode *n, const float *place)
{
    const mg_shade_part *a = &s->part[k];
    const float *side = a->border.side;
    const float w = side[2] - side[0], h = side[3] - side[1], longer = w > h ? w : h;
    float src[4], dst[4], cell, m[6], spread;
    u32 key[6] = { 0 };
    gbitmap *b;
    gpaint p;
    i32 cw, ch;
    if (!(w > 0) || !(h > 0) || !(a->reach > 0)) return;
    cell = a->reach / 8 > longer / 96 ? a->reach / 8 : longer / 96;
    cw = whole(ceil(w / cell));
    ch = whole(ceil(h / cell));
    cw = cw < 4 ? 4 : cw > 96 ? 96 : cw;
    ch = ch < 4 ? 4 : ch > 96 ? 96 : ch;
    /* What its edge is spread over to each side: the spot shadow's all of the way to its border, the ambient one's that border's distance. */
    spread = s->caster.side[0] - side[0];
    if (k == MG_SHADE_SPOT) spread = a->reach / 2;
    key[0] = 0x80000000u | (u32)k << 16 | (u32)cw << 8 | (u32)ch;
    key[1] = s->shape_sum;
    key[2] = (u32)step_of(spread / longer);
    key[3] = s->rgb[k];
    key[4] = (u32)step_of(w / h);
    if (!(b = mask_kept(&M, key))) {
        gedges e;
        gpath path;
        memset(&e, 0, sizeof(e));
        /* The shape where the part has it: the spot one's is larger, about the light's foot -- all that matters is the box it fills. */
        memcpy(m, place, sizeof(m));
        if (k == MG_SHADE_SPOT) {
            const float inner[4] = { side[0] + spread, side[1] + spread, side[2] - spread, side[3] - spread };
            const float *c = s->caster.side;
            const float sx = (inner[2] - inner[0]) / (c[2] - c[0]), sy = (inner[3] - inner[1]) / (c[3] - c[1]);
            const float grow[6] = { sx, 0, inner[0] - c[0] * sx, 0, sy, inner[1] - c[1] * sy };
            matrix_concat(grow, m, m);
        }
        e.m = m;
        path_view(&path, n->outline_path, n->outline_n);
        path_edges(&path, true, edge_keep, &e);
        b = bm_new(cw, ch);
        if (b && !mg_shade_shape_mask(e.v, e.n, (n->outline_fill & MEGLER_GFX_EVEN_ODD) != 0, k, side, spread, cw, ch, (u32 *)(void *)b->px, b->stride, s->rgb[k])) {
            bm_free(b);
            b = NULL;
        }
        free(e.v);
        if (!b) return;
        bm_changed(b);
        bm_ref(b);
        mask_keep(&M, key, b);
    }
    shade_paint(&p, s->alpha[k]);
    src[0] = src[1] = 0;
    src[2] = (float)cw;
    src[3] = (float)ch;
    memcpy(dst, side, sizeof(dst));
    draw_bitmap(v, b, src, dst, &p, s->m);
    bm_unref(b);
}

/*
 * A filled shape under a BlurMaskFilter recorded as a picture made once and kept, not as a layer blurred again each time its list is drawn. (True: it is recorded.)
 *
 * React Native draws its boxShadow so (OutsetBoxShadowDrawable). What such a layer costs: BBPlayer's player on an Idol 4S (issue #175; its log does not say whose layer it was) drew
 * fifty frames a second with one of some thirty pixels a side in each, the song's progress alone changing, and spent 1.04 s in five of its render thread on ending their drawings,
 * where a frame without one takes a quarter of that.
 *
 * What does not change along a side is left out of the picture and drawn drawn-out: a rectangle with round corners is one small picture whatever its size, in nine pieces, and so is
 * any shape with straight sides about its middle. A cell is a pixel, or a quarter of the standard deviation where that is more (half of it where the picture would be too large), and
 * begins at a whole number; the edges in cells are the picture's key, to a sixteenth of one. A large shape of another kind that is new in each frame would be worked out each time:
 * after eight of them in a second it is drawn by its layer again.
 */
enum { BLUR_CELLS = 60000, BLUR_LARGE = 16384, BLUR_NEW_MOST = 8 };

/* Where along x (at 0) or y (at 1) the shape has nothing but lines that go that way: about its middle, from `gap[0]` to `gap[1]`. */
static void straight_part(const gedges *e, int at, float lo, float hi, float *gap)
{
    const float mid = (lo + hi) / 2;
    i32 i;
    gap[0] = lo;
    gap[1] = hi;
    for (i = 0; i < e->n && gap[0] < gap[1]; i++) {
        const float *q = e->v + 4 * i, a = q[at] < q[at + 2] ? q[at] : q[at + 2], b = q[at] < q[at + 2] ? q[at + 2] : q[at];
        if (fabsf(q[1 - at] - q[3 - at]) < 1e-3f * (hi - lo) && b - a > 0) continue;
        if (b <= mid && b > gap[0]) gap[0] = b;
        else if (a >= mid && a < gap[1]) gap[1] = a;
        else if (a < mid && b > mid) gap[0] = gap[1] = mid;
    }
}

static MG_NOINLINE bool blur_kept(gcanvas *v, const gshape *s, const gpaint *p, float sigma)
{
    static int off = -1;
    static u64 since;
    static u32 made;
    const float reach = 3 * sigma;
    float cell = sigma / 4 > 1 ? sigma / 4 : 1, box[4], gap[4], over[4], cut[2], place[2][4], within[2][4], src[4], dst[4];
    u32 key[6] = { 0 }, sum[2] = { 2166136261u, 5381 };
    gedges e;
    gpath path;
    gpaint quick;
    gbitmap *b;
    i32 cells[2], n[2], i, k, x, y;
    bool done = false;
    if (off < 0) off = mg_flag("no-kept-blurs");
    if (off || !v->rec || p->p.style != MEGLER_GFX_FILL || p->blur_style != BLUR_NORMAL || p->p.filter_mode >= 0 || p->p.filter_matrix || p->p.shadow_radius > 0 ||
        p->p.blend != MEGLER_GFX_BLEND_SRC_OVER || p->undrawable || !(p->p.color >> 24)) return false;
    if (s->kind != DL_RECT && s->kind != DL_RRECT && s->kind != DL_OVAL && (s->kind != DL_PATH || (s->fill & FILL_INVERSE))) return false;
    memset(&e, 0, sizeof(e));
    if (s->kind == DL_PATH) {
        path_view(&path, s->f, s->n);
        path_edges(&path, true, edge_keep, &e);
    } else {
        path_init(&path);
        if (s->kind == DL_OVAL) {
            path_oval(&path, s->r[0], s->r[1], s->r[2], s->r[3]);
        } else if (s->kind == DL_RRECT) {
            const float round[8] = { s->r[4], s->r[5], s->r[4], s->r[5], s->r[4], s->r[5], s->r[4], s->r[5] };
            path_round_rect(&path, s->r[0], s->r[1], s->r[2], s->r[3], round);
        } else {
            path_rect(&path, s->r[0], s->r[1], s->r[2], s->r[3]);
        }
        path_edges(&path, true, edge_keep, &e);
        path_free(&path);
    }
    if (!e.n) goto end;
    box[0] = box[2] = e.v[0];
    box[1] = box[3] = e.v[1];
    for (i = 0; i < 2 * e.n; i++) {
        const float *q = e.v + 2 * i;
        if (!isfinite(q[0]) || !isfinite(q[1])) goto end;
        if (q[0] < box[0]) box[0] = q[0];
        if (q[0] > box[2]) box[2] = q[0];
        if (q[1] < box[1]) box[1] = q[1];
        if (q[1] > box[3]) box[3] = q[1];
    }
    if (!(box[2] > box[0]) || !(box[3] > box[1])) goto end;
    straight_part(&e, 0, box[0], box[2], gap);
    straight_part(&e, 1, box[1], box[3], gap + 2);
lay:
    for (k = 0; k < 2; k++) {
        /* The part along which nothing changes, three standard deviations off what does: all of it but three cells and three pixels at the most is cut out of the picture. */
        const float from = gap[2 * k] + reach, to = gap[2 * k + 1] - reach, keep = 3 * cell + 2;
        float *at = place[k], *in = within[k], whole_of;
        at[0] = floorf(box[k] - reach);
        whole_of = box[k + 2] + reach - at[0];
        cut[k] = to - from > 2 * keep ? floorf(to - from - keep) : 0;
        cells[k] = whole(ceil((whole_of - cut[k]) / cell));
        in[0] = 0;
        n[k] = 1;
        if (cut[k] > 0) {
            /* (Between whole numbers, which are whole pixels as a rule: see shade_corners. The middle one of the cells that are alike is drawn out.) */
            at[1] = floorf(from + cell + 0.5f);
            at[2] = floorf(to - cell + 0.5f);
            in[1] = (at[1] - at[0]) / cell;
            in[2] = (at[2] - cut[k] - at[0]) / cell;
            n[k] = 3;
        }
        in[n[k]] = (float)cells[k];
        at[n[k]] = at[0] + cut[k] + in[n[k]] * cell;
    }
    if (cells[0] < 2 || cells[1] < 2 || cells[0] > 4000 || cells[1] > 4000 || cells[0] * cells[1] > BLUR_CELLS) {
        if (cells[0] < 2 || cells[1] < 2 || cell > sigma * 0.3f) goto end;
        cell = sigma / 2;
        goto lay;
    }
    for (i = 0; i < 2 * e.n; i++) {
        float *q = e.v + 2 * i;
        for (k = 0; k < 2; k++) {
            const float mid = (gap[2 * k] + gap[2 * k + 1]) / 2;
            i32 step;
            if (cut[k] > 0 && q[k] > mid) q[k] -= cut[k];
            q[k] = (q[k] - place[k][0]) / cell;
            step = whole(floor(q[k] * 16 + 0.5));
            sum[0] = (sum[0] ^ (u32)step) * 16777619u;
            sum[1] = sum[1] * 33 + (u32)step;
        }
    }
    key[0] = (u32)cells[0] << 16 | (u32)cells[1];
    key[1] = sum[0];
    key[2] = sum[1];
    key[3] = p->p.color & 0x00FFFFFFu;
    key[4] = (u32)e.n;
    key[5] = (u32)(sigma / cell * 1024 + 0.5f) << 1 | (u32)(s->kind == DL_PATH && (s->fill & MEGLER_GFX_EVEN_ODD) != 0);
    if (!(b = mask_kept(&B, key))) {
        if (cells[0] * cells[1] > BLUR_LARGE) {
            const u64 now = mg_time_monotonic_ns();
            if (now - since > 1000000000ull) {
                since = now;
                made = 0;
            }
            if (++made > BLUR_NEW_MOST) goto end;
        }
        over[0] = over[1] = 0;
        over[2] = (float)cells[0];
        over[3] = (float)cells[1];
        b = bm_new(cells[0], cells[1]);
        if (b && !mg_shade_blur_mask(e.v, e.n, (key[5] & 1) != 0, over, sigma / cell, cells[0], cells[1], (u32 *)(void *)b->px, b->stride, key[3])) {
            bm_free(b);
            b = NULL;
        }
        if (!b) goto end;
        bm_changed(b);
        bm_ref(b);
        mask_keep(&B, key, b);
        if (B.made <= 8)
            mg_info("gfx: a shape of %.0fx%.0f blurred by %.1f pixels is drawn from a picture of %dx%d from now on (the flag no-kept-blurs: through a layer blurred each time)",
                    (double)(box[2] - box[0]), (double)(box[3] - box[1]), (double)sigma, (int)cells[0], (int)cells[1]);
    }
    shade_paint(&quick, p->p.color >> 24);
    for (y = 0; y < n[1]; y++)
        for (x = 0; x < n[0]; x++) {
            dl_bitmap *o;
            dst[0] = place[0][x];
            dst[1] = place[1][y];
            dst[2] = place[0][x + 1];
            dst[3] = place[1][y + 1];
            src[0] = within[0][x];
            src[1] = within[1][y];
            src[2] = within[0][x + 1];
            src[3] = within[1][y + 1];
            if (!(dst[2] > dst[0]) || !(dst[3] > dst[1])) continue;
            o = rec_bitmap(v->rec, DL_BITMAP, b, &quick);
            memcpy(o->src, src, sizeof(src));
            memcpy(o->dst, dst, sizeof(dst));
        }
    bm_unref(b);
    done = true;
end:
    free(e.v);
    return done;
}

/* A node's shadows drawn on a canvas that has them (cvShadows). */
static MG_NOINLINE void shadow_play(gcanvas *v, const dl_shadow *o)
{
    float outline_path[128], *made = NULL;
    mg_shade_light light;
    gnode n;
    gshade s;
    int k;
    if (!v || !v->shadows || !v->host || !o->node || cv_state(v)->empty || !shadows_on()) return;
    mg_lock_acquire(&g_lock);
    n = *o->node;
    light = g_light;
    if (n.cast_kind == CAST_SHAPE && n.outline_path && n.outline_n > 0) {
        float *to = n.outline_n <= (i32)MG_COUNT(outline_path) ? outline_path : (made = (float *)mg_alloc(sizeof(float) * (size_t)n.outline_n));
        memcpy(to, n.outline_path, sizeof(float) * (size_t)n.outline_n);
        n.outline_path = to;
    }
    mg_lock_release(&g_lock);
    if (shade_of(&n, o, &light, cv_state(v)->m, &s) && rects_meet(s.box, cv_state(v)->clip)) {
        float place[6] = { 1, 0, 0, 0, 1, 0 };
        if (s.shape && s.upright) {
            /* (The outline's own coordinates to the parts', which for one that is not upright are the same.) */
            float to[6] = { 1, 0, 0, 0, 1, 0 };
            to[2] = n.left;
            to[5] = n.top;
            matrix_concat(cv_state(v)->m, to, place);
            if (!(n.flags & RN_IDENTITY)) matrix_concat(place, n.m, place);
        }
        cv_send_matrix(v, s.m);
        for (k = 0; k < MG_SHADE_PARTS; k++) {
            if (!s.alpha[k]) continue;
            if (s.shape) shade_shape(v, &s, k, &n, place);
            else shade_corners(v, &s, k);
        }
        cv_send_matrix(v, cv_state(v)->m);
    }
    free(made);
}

/* --------------------------------------- Gfx: what a frame changes, node by node */

/*
 * The frame walk (Gfx.damage). Before a frame is handed to the render thread the main thread goes through what the frame
 * draws -- the window's calls and every node and list they draw, with the matrix and clip each is drawn with -- and finds
 * what changed since the frame before, node by node, as Android's renderer does (HWUI's DamageAccumulator), so that only
 * that part of the screen is drawn again. The views' invalidations said rectangles of their boxes, and Compose invalidates
 * its whole view (AndroidComposeView) for a change of any of its layers -- a progress bar's, a scroll -- so that Spotify
 * drew a third of the screen again in every frame (package 662).
 *
 * Each node keeps where the walk last found it (gnode.seen_*), and is compared with that:
 *  - drawn with another matrix or clip, or with properties changed (ver), or not found before: where it was and where it
 *    is now are damaged;
 *  - its list another one, where the walk answers for what is in it -- any node but a View's own, and a View's own whose
 *    whole box was invalidated (rnDefer): the two compared call by call (diff_pass), each with its own matrices and clips.
 *    A call that differs, or is drawn with another matrix or clip, damages where it drew and where it draws; a node in it
 *    is compared as a node. Lists of another shape, or with more than WALK_CHANGED calls changed, damage the whole node;
 *  - otherwise nothing of its own; the nodes it draws are compared.
 * What changed in a View's own list otherwise is the View's to say (the rectangles of View.meglerDamage). The nodes the
 * window's own calls draw are compared likewise. Where a node draws is the box of its own calls (list_own: worked out once
 * for each list, which never changes once recorded) and of its nodes', each as clipped.
 *
 * A shadow (DL_SHADOW) is where its node and the light put it, whatever the list says: each is kept as the walk last found it
 * (gshaded), and one that is another now, or is no longer drawn at all, damages where it was and where it is.
 *
 * The render thread then leaves out a node that draws nowhere in the part of the screen being drawn (node_play), by the
 * box this walk found for it.
 *
 * A window's own view is in no list but the frame's. Invalidated whole -- by an app, for its own reasons, in every step of an
 * animation: Discord's views call it so as they fade -- it had the whole window drawn again each time, 90 ms a frame on a Lumia
 * 930. Now the frame's own calls are compared with the last frame's likewise (`own`), and what does not differ is left as it is.
 * What its pictures show may have changed with nobody saying so but by this: a picture whose pixels were written since the
 * call that draws it was recorded is drawn again then, wherever it is.
 */

#define WALK_STATES 4096               /* the matrices and clips saved inside each other, over all the lists being walked */
#define WALK_CHANGED 24                /* the calls of a list compared one by one at most; beyond, the whole node changed */
#define WALK_FAR 1e30f                 /* no clip yet: a list's own calls measured where it starts (list_own) */

enum { W_UPDATE, W_COMPARE };

typedef struct wstate {
    float m[6];
    float clip[4];                     /* the clip's box, in the coordinates the walk started in */
    bool whole;                        /* inside a blurred layer, which spreads what is drawn: all of the clip changes */
} wstate;

static struct {
    wstate *st;                        /* WALK_STATES of them: each list walked uses those above the ones its caller uses */
    i32 used;
    u32 no;                            /* this walk's number; never 0 */
    gbox damage;
    gdlist *was;                       /* the last frame walked, held; its size */
    i32 was_w, was_h;
    bool pictures;                     /* pictures written since they were recorded are damaged too */
    /* For the log: the walks since `since`, the nodes found, those moved or changed, the lists compared call by call and
       those of them taken whole, the share of the screen damaged, the time. */
    u32 walks, nodes, moved, diffed, whole_diffs, owned, owned_whole;
    double area, screen;
    u64 ns, since;
} W;

/* The walk done for the frame about to be handed over (G_damage to G_frame). */
static u32 g_walk_ready;

static void walk_damage(const float *r) { box_add(&W.damage, r); }

/* A call that draws a picture whose pixels were written since it was recorded. */
static bool picture_written(const dl_head *h)
{
    if (h->kind == DL_MESH) {
        const dl_mesh *m = (const dl_mesh *)(const void *)h;
        return m->bm && m->bm->version != m->bm_version;
    }
    {
        const dl_bitmap *o = (const dl_bitmap *)(const void *)h;
        return (h->kind == DL_BITMAP || h->kind == DL_BITMAP_M) && o->b && o->b->version != o->version;
    }
}

/* The box round a built path's points, its curves' control points with them, so no smaller than the path. False: no point. */
static bool path_hull(const float *v, i32 n, float *out)
{
    gbox o;
    i32 i = 0;
    int k, count;
    memset(&o, 0, sizeof(o));
    while (i < n) {
        count = verb_floats((int)v[i++]);
        for (k = 0; k + 1 < count && i + k + 1 < n; k += 2) box_point(&o, v[i + k], v[i + k + 1]);
        i += count;
    }
    out[0] = o.l;
    out[1] = o.t;
    out[2] = o.r;
    out[3] = o.b;
    return o.any;
}

/* A box grown by how far a stroke reaches past the line it follows -- half its width, more at a mitred corner or a square
   cap -- when `stroked`, and by the paint's shadow where it has one. */
static void paint_reach(const gpaint *p, bool stroked, float *r)
{
    float s, sh[4];
    if (stroked) {
        s = p->p.stroke_width > 0 ? p->p.stroke_width : 1;
        s *= 0.5f * (p->p.join == MEGLER_GFX_JOIN_MITER && p->p.miter_limit > 1.5f ? p->p.miter_limit : 1.5f);
        r[0] -= s;
        r[1] -= s;
        r[2] += s;
        r[3] += s;
    }
    if (!(p->p.shadow_radius > 0) || !(p->p.shadow_color >> 24)) return;
    s = p->p.shadow_radius * 2 + 1;
    sh[0] = r[0] + p->p.shadow_dx - s;
    sh[1] = r[1] + p->p.shadow_dy - s;
    sh[2] = r[2] + p->p.shadow_dx + s;
    sh[3] = r[3] + p->p.shadow_dy + s;
    if (sh[0] < r[0]) r[0] = sh[0];
    if (sh[1] < r[1]) r[1] = sh[1];
    if (sh[2] > r[2]) r[2] = sh[2];
    if (sh[3] > r[3]) r[3] = sh[3];
}

/* A rectangle as given, its sides in order. */
static void rect_sorted(const float *r, float *out)
{
    out[0] = r[0] < r[2] ? r[0] : r[2];
    out[1] = r[1] < r[3] ? r[1] : r[3];
    out[2] = r[0] < r[2] ? r[2] : r[0];
    out[3] = r[1] < r[3] ? r[3] : r[1];
}

/* A run of text's box: the ink the shell says it has (text_bounds), where the paint's alignment puts it, with the bars of an
   underline and a strike-through (draw_text) and the shadow. */
static int text_local(const dl_text *o, float *out)
{
    const u16 *text = (const u16 *)(const void *)(o + 1);
    const megler_gfx_paint *p = &o->p.p;
    float ink[4] = { 0, 0, 0, 0 }, r[4], x = o->x, width = 0, size = p->text_size, thick;
    gbox b;
    if (o->count <= 0) return 0;
    memset(&b, 0, sizeof(b));
    if (p->text_align != MEGLER_GFX_ALIGN_LEFT || o->p.underline || o->p.strike) width = text_width(text, o->count, &o->p, o->face);
    if (p->text_align == MEGLER_GFX_ALIGN_CENTER) x -= width / 2;
    else if (p->text_align == MEGLER_GFX_ALIGN_RIGHT) x -= width;
    if (HAS(text_bounds)) {
        GFX(G.text_bounds(G.user, text, o->count, p, o->face, ink));
    } else {
        /* (A shell that cannot say: a box no run is likely to leave, two ems a code unit either way and two ems up.) */
        ink[0] = -size * 2 * (float)o->count;
        ink[1] = -size * 2;
        ink[2] = size * 2 * (float)o->count;
        ink[3] = size;
    }
    r[0] = x + ink[0];
    r[1] = o->y + ink[1];
    r[2] = x + ink[2];
    r[3] = o->y + ink[3];
    box_add(&b, r);
    if (o->p.underline || o->p.strike) {
        thick = size / 18 > 1 ? size / 18 : 1;
        r[0] = x;
        r[1] = o->y - size * 0.3f;
        r[2] = x + width;
        r[3] = o->y + size / 9 + thick;
        box_add(&b, r);
    }
    if (!b.any) return 0;
    out[0] = b.l;
    out[1] = b.t;
    out[2] = b.r;
    out[3] = b.b;
    paint_reach(&o->p, false, out);
    return 1;
}

/* A drawing call's box in the coordinates it is drawn in: 0 it draws nothing, 1 the box in out, 2 all of the clip. */
static int op_local(const dl_head *h, float *out)
{
    switch (h->kind) {
    case DL_COLOR:
        return ((const dl_color *)(const void *)h)->blend == MEGLER_GFX_BLEND_DST ? 0 : 2;
    case DL_RECT:
    case DL_RRECT:
    case DL_OVAL: {
        const dl_rect *o = (const dl_rect *)(const void *)h;
        rect_sorted(o->r, out);
        paint_reach(&o->p, o->p.p.style != MEGLER_GFX_FILL, out);
        return 1;
    }
    case DL_PATH: {
        const dl_path *o = (const dl_path *)(const void *)h;
        if ((o->fill & FILL_INVERSE) && o->p.p.style != MEGLER_GFX_STROKE) return 2;
        if (!path_hull((const float *)(const void *)(o + 1), o->n, out)) return 0;
        paint_reach(&o->p, o->p.p.style != MEGLER_GFX_FILL, out);
        return 1;
    }
    case DL_LINES: {
        const dl_path *o = (const dl_path *)(const void *)h;
        const float *f = (const float *)(const void *)(o + 1);
        gbox b;
        i32 i;
        memset(&b, 0, sizeof(b));
        for (i = 0; i + 1 < o->n; i += 2) box_point(&b, f[i], f[i + 1]);
        if (!b.any) return 0;
        out[0] = b.l;
        out[1] = b.t;
        out[2] = b.r;
        out[3] = b.b;
        paint_reach(&o->p, true, out);
        return 1;
    }
    case DL_BITMAP:
        rect_sorted(((const dl_bitmap *)(const void *)h)->dst, out);
        return 1;
    case DL_BITMAP_M: {
        const dl_bitmap *o = (const dl_bitmap *)(const void *)h;
        if (!o->b) return 0;
        matrix_box(o->m, 0, 0, (float)o->b->w, (float)o->b->h, out);
        return 1;
    }
    case DL_TEXT:
        return text_local((const dl_text *)(const void *)h, out);
    case DL_TEXTURE:
        rect_sorted(((const dl_texture *)(const void *)h)->dst, out);
        return 1;
    case DL_MESH: {
        const dl_mesh *o = (const dl_mesh *)(const void *)h;
        const float *mb = o->shot ? (const float *)(const void *)o->shot : NULL;
        if (!mb) return 0;
        rect_sorted(mb, out);
        return 1;
    }
    default:
        return 0;
    }
}

/* A drawing call's box in the walk's coordinates, drawn from state s, a pixel wider all round for antialiasing; false when nothing of it is inside the clip. */
static bool op_box(const dl_head *h, const wstate *s, float *out)
{
    float r[4];
    int k = op_local(h, r);
    if (!k) return false;
    if (k == 2 || s->whole) {
        memcpy(out, s->clip, sizeof(s->clip));
    } else {
        matrix_box(s->m, r[0], r[1], r[2], r[3], out);
        out[0] -= 1;
        out[1] -= 1;
        out[2] += 1;
        out[3] += 1;
    }
    return rect_and(out, s->clip);
}

/*
 * A call that changes the matrix or the clip applied to a walk's state, as list_play applies it to a canvas: `base` the
 * matrix the list began with, which a recorded setMatrix is relative to. A layer's bounds are a clip, and a blurred layer
 * spreads what is drawn into it over all of it. A save is the caller's to make. False: the call is none of these.
 */
static bool walk_state_op(wstate *s, const dl_head *h, const float *base)
{
    float r[4];
    switch (h->kind) {
    case DL_SAVE_LAYER: {
        const dl_layer *o = (const dl_layer *)(const void *)h;
        if (o->blurred) clip_grow(s->clip, blur_pixels(s->m, o->blur));
        if (o->bounded) {
            matrix_box(s->m, o->bounds[0], o->bounds[1], o->bounds[2], o->bounds[3], r);
            rect_and(s->clip, r);
        }
        if (o->blurred) s->whole = true;
        return true;
    }
    case DL_MATRIX: {
        const dl_matrix *o = (const dl_matrix *)(const void *)h;
        if (o->set) matrix_concat(base, o->m, s->m);
        else matrix_concat(s->m, o->m, s->m);
        return true;
    }
    case DL_CLIP_RECT: {
        const dl_rect *o = (const dl_rect *)(const void *)h;
        if (o->op == MEGLER_GFX_CLIP_INTERSECT) {
            matrix_box(s->m, o->r[0], o->r[1], o->r[2], o->r[3], r);
            rect_and(s->clip, r);
        }
        return true;
    }
    case DL_CLIP_PATH: {
        const dl_path *o = (const dl_path *)(const void *)h;
        if (o->op != MEGLER_GFX_CLIP_INTERSECT) return true;
        if (path_hull((const float *)(const void *)(o + 1), o->n, r)) {
            matrix_box(s->m, r[0], r[1], r[2], r[3], r);
            rect_and(s->clip, r);
        } else {
            /* (Nothing is inside a path with nothing in it.) */
            s->clip[2] = s->clip[0];
            s->clip[3] = s->clip[1];
        }
        return true;
    }
    default:
        return false;
    }
}

/* Whether what a layer's call draws changes all of its clip: a layer put on by another mode than SRC_OVER, blurred, or through a colour filter. */
static bool layer_all(const dl_head *h)
{
    const dl_layer *o = (const dl_layer *)(const void *)h;
    return o->blurred || o->blend != MEGLER_GFX_BLEND_SRC_OVER || o->filter_mode >= 0 || h->matrix;
}

static bool far_box(const float *r) { return r[0] <= -WALK_FAR / 2 || r[1] <= -WALK_FAR / 2 || r[2] >= WALK_FAR / 2 || r[3] >= WALK_FAR / 2; }

/*
 * The box a list's own calls draw in -- not its nodes', which the walk goes into, but the pictures' it draws -- in the
 * coordinates the list starts in, and whether it draws nodes or pictures at all (gdlist.own_kind, own, kids). Worked out
 * the first time the walk needs it: a list is not written to again once recorded.
 */
static void list_own(gdlist *l)
{
    wstate st[64];
    i32 d = 0;
    size_t at;
    gbox own;
    float r[4];
    bool all = false;
    int k;
    l->own_kind = 3;                   /* (meanwhile: a list that drew itself would draw everything) */
    l->kids = false;
    memset(&own, 0, sizeof(own));
    matrix_identity(st[0].m);
    st[0].clip[0] = st[0].clip[1] = -WALK_FAR;
    st[0].clip[2] = st[0].clip[3] = WALK_FAR;
    st[0].whole = false;
    for (at = 0; at < l->n; at += ((const dl_head *)(const void *)(l->ops + at))->size) {
        const dl_head *h = (const dl_head *)(const void *)(l->ops + at);
        if (h->kind == DL_NODE || h->kind == DL_LIST || h->kind == DL_SHADOW) l->kids = true;
        if (all) continue;
        if (h->kind == DL_SAVE || h->kind == DL_SAVE_LAYER) {
            if (d + 1 >= (i32)MG_COUNT(st)) {
                all = true;
                continue;
            }
            st[d + 1] = st[d];
            d++;
            if (h->kind == DL_SAVE) continue;
            walk_state_op(&st[d], h, st[0].m);
            /* (A layer put on by another mode changes what is under all of it, whatever is drawn into it.) */
            if (layer_all(h)) {
                if (far_box(st[d].clip)) all = true;
                else box_add(&own, st[d].clip);
            }
            continue;
        }
        if (h->kind == DL_RESTORE) {
            if (d > 0) d--;
            continue;
        }
        if (walk_state_op(&st[d], h, st[0].m) || h->kind == DL_NODE || h->kind == DL_SHADOW) continue;
        if (h->kind == DL_LIST) {
            gdlist *sub = ((const dl_list *)(const void *)h)->list;
            if (!sub) continue;
            if (!sub->own_kind) list_own(sub);
            if (sub->own_kind == 3 || (sub->own_kind == 2 && st[d].whole)) {
                memcpy(r, st[d].clip, sizeof(r));
            } else if (sub->own_kind == 2) {
                matrix_box(st[d].m, sub->own[0], sub->own[1], sub->own[2], sub->own[3], r);
                if (!rect_and(r, st[d].clip)) continue;
            } else {
                continue;
            }
        } else {
            k = op_local(h, r);
            if (!k) continue;
            if (k == 2 || st[d].whole) {
                memcpy(r, st[d].clip, sizeof(r));
            } else {
                matrix_box(st[d].m, r[0], r[1], r[2], r[3], r);
                if (!rect_and(r, st[d].clip)) continue;
            }
        }
        if (far_box(r)) all = true;
        else box_add(&own, r);
    }
    l->own[0] = own.l;
    l->own[1] = own.t;
    l->own[2] = own.r;
    l->own[3] = own.b;
    l->own_kind = all ? 3 : own.any ? 2 : 1;
}

/* A list's own box (list_own) drawn from state s into out, a pixel wider all round. */
static void own_box(gdlist *l, const wstate *s, gbox *out)
{
    float r[4];
    if (!l->own_kind) list_own(l);
    if (l->own_kind == 3 || (l->own_kind == 2 && s->whole)) {
        box_add(out, s->clip);
    } else if (l->own_kind == 2) {
        matrix_box(s->m, l->own[0], l->own[1], l->own[2], l->own[3], r);
        r[0] -= 1;
        r[1] -= 1;
        r[2] += 1;
        r[3] += 1;
        if (rect_and(r, s->clip)) box_add(out, r);
    }
}

static void walk_node(gnode *live, const wstate *at, int mode, int depth, gbox *out);
static void walk_shadow(const dl_shadow *o, const wstate *at, int mode, gbox *out);

/* A list drawn from state `at`: its own box and its nodes' into out, the nodes compared (W_COMPARE) or only noted (W_UPDATE). */
static void walk_list(gdlist *l, const wstate *at, int mode, int depth, gbox *out)
{
    i32 base = W.used, d;
    size_t pos;
    if (!l || depth > DL_DEPTH) return;
    own_box(l, at, out);
    if (!l->kids && !W.pictures) return;
    if (base >= WALK_STATES) {
        /* (Saved too deep to follow: all it may draw is damaged.) */
        walk_damage(at->clip);
        return;
    }
    W.st[base] = *at;
    d = base;
    for (pos = 0; pos < l->n; pos += ((const dl_head *)(const void *)(l->ops + pos))->size) {
        const dl_head *h = (const dl_head *)(const void *)(l->ops + pos);
        if (h->kind == DL_SAVE || h->kind == DL_SAVE_LAYER) {
            if (d + 1 >= WALK_STATES) {
                walk_damage(W.st[d].clip);
                break;
            }
            W.st[d + 1] = W.st[d];
            d++;
            if (h->kind == DL_SAVE_LAYER) walk_state_op(&W.st[d], h, at->m);
            continue;
        }
        if (h->kind == DL_RESTORE) {
            if (d > base) d--;
            continue;
        }
        if (walk_state_op(&W.st[d], h, at->m)) continue;
        if (W.pictures && picture_written(h)) {
            float r[4];
            if (op_box(h, &W.st[d], r)) walk_damage(r);
        }
        if (h->kind == DL_SHADOW) walk_shadow((const dl_shadow *)(const void *)h, &W.st[d], mode, out);
        if (h->kind != DL_NODE && h->kind != DL_LIST) continue;
        W.used = d + 1;
        if (h->kind == DL_NODE) walk_node(((const dl_node *)(const void *)h)->node, &W.st[d], mode, depth + 1, out);
        else walk_list(((const dl_list *)(const void *)h)->list, &W.st[d], mode, depth + 1, out);
    }
    W.used = base;
}

static bool same_state(const wstate *a, const wstate *b)
{
    return a->whole == b->whole && memcmp(a->m, b->m, sizeof(a->m)) == 0 && memcmp(a->clip, b->clip, sizeof(a->clip)) == 0;
}

/*
 * A node's list against the one the walk last saw it draw (`was`), both from the node's state: call by call, each keeping
 * its own matrices and clips. Without `act` it only counts: -1 when the lists are of another shape -- calls added or taken
 * away, of other kinds, another picture drawn, saved too deep -- else how many drawing calls differ or are drawn
 * with another matrix or clip. With `act`, those damage where they drew and where they draw, a layer whose call or state
 * differs damages all of it, the nodes are compared as nodes (another node in an old one's place damages where the old one
 * was), and the nodes' boxes go into the node's box.
 */
static int diff_pass(const gdlist *was, const gdlist *now, const wstate *ns, int depth, gbox *box, bool act)
{
    i32 base = W.used, half, da, db;
    size_t pa, pb;
    int changed = 0;
    float r[4];
    if (WALK_STATES - base < 4) return -1;
    half = (WALK_STATES - base) / 2;
    da = base;
    db = base + half;
    W.st[da] = *ns;
    W.st[db] = *ns;
    for (pa = pb = 0; pa < was->n && pb < now->n;) {
        const dl_head *ha = (const dl_head *)(const void *)(was->ops + pa), *hb = (const dl_head *)(const void *)(now->ops + pb);
        /* (Calls of one kind may differ in size: a run of text, a path. Only a call of another kind is another shape.) */
        bool same = ha->size == hb->size && memcmp(ha, hb, ha->size) == 0;
        if (ha->kind != hb->kind) return -1;
        pa += ha->size;
        pb += hb->size;
        switch (ha->kind) {
        case DL_SAVE:
        case DL_SAVE_LAYER:
            if (da + 1 >= base + half || db + 1 >= base + 2 * half) {
                W.used = base;
                return -1;
            }
            W.st[da + 1] = W.st[da];
            W.st[db + 1] = W.st[db];
            da++;
            db++;
            if (ha->kind == DL_SAVE) break;
            walk_state_op(&W.st[da], ha, ns->m);
            walk_state_op(&W.st[db], hb, ns->m);
            if (same && same_state(&W.st[da], &W.st[db])) break;
            changed++;
            if (act) {
                walk_damage(W.st[da].clip);
                walk_damage(W.st[db].clip);
            }
            break;
        case DL_RESTORE:
            if (da > base) da--;
            if (db > base + half) db--;
            break;
        case DL_MATRIX:
        case DL_CLIP_RECT:
        case DL_CLIP_PATH:
            walk_state_op(&W.st[da], ha, ns->m);
            walk_state_op(&W.st[db], hb, ns->m);
            break;
        case DL_NODE:
            if (act) {
                gnode *na = ((const dl_node *)(const void *)ha)->node, *nb = ((const dl_node *)(const void *)hb)->node;
                bool any = false;
                if (na != nb && na) {
                    mg_lock_acquire(&g_lock);
                    any = na->seen && na->seen_any;
                    memcpy(r, na->seen_box, sizeof(r));
                    mg_lock_release(&g_lock);
                }
                if (any) walk_damage(r);
                W.used = db + 1;
                walk_node(nb, &W.st[db], W_COMPARE, depth + 1, box);
                W.used = base;
            }
            break;
        case DL_SHADOW:
            /* (Of another node than before: the old one's, if nothing draws it now, is found gone at the walk's end.) */
            if (act) walk_shadow((const dl_shadow *)(const void *)hb, &W.st[db], W_COMPARE, box);
            break;
        case DL_LIST: {
            gdlist *la = ((const dl_list *)(const void *)ha)->list, *lb = ((const dl_list *)(const void *)hb)->list;
            bool moved;
            if (la != lb) {
                W.used = base;
                return -1;
            }
            moved = !same_state(&W.st[da], &W.st[db]);
            if (moved) changed++;
            if (act && lb) {
                if (moved) {
                    gbox ob;
                    memset(&ob, 0, sizeof(ob));
                    own_box(la, &W.st[da], &ob);
                    own_box(lb, &W.st[db], &ob);
                    box_add_box(&W.damage, &ob);
                }
                W.used = db + 1;
                walk_list(lb, &W.st[db], W_COMPARE, depth + 1, box);
                W.used = base;
            }
            break;
        }
        default:
            if (same && same_state(&W.st[da], &W.st[db])) {
                if (act && W.pictures && picture_written(hb) && op_box(hb, &W.st[db], r)) walk_damage(r);
                break;
            }
            changed++;
            if (act) {
                if (op_box(ha, &W.st[da], r)) walk_damage(r);
                if (op_box(hb, &W.st[db], r)) walk_damage(r);
            }
            break;
        }
    }
    W.used = base;
    return pa < was->n || pb < now->n ? -1 : changed;
}

/* A node whose list is another than the walk last saw (walk_node): compared call by call, or damaged whole where they differ too much. */
static void walk_diff(const gnode *n, gdlist *was, gdlist *now, const wstate *ns, int depth, gbox *box)
{
    int changed = was && now ? diff_pass(was, now, ns, depth, box, false) : -1;
    W.diffed++;
    if (changed < 0 || changed > WALK_CHANGED) {
        W.whole_diffs++;
        walk_list(now, ns, W_UPDATE, depth + 1, box);
        if (n->seen_any) walk_damage(n->seen_box);
        box_add_box(&W.damage, box);
        return;
    }
    diff_pass(was, now, ns, depth, box, true);
    own_box(now, ns, box);
}

/*
 * A node drawn from state `at` (walk_list): where it draws worked out -- its place, matrix and clips as node_play draws it
 * -- compared with where the walk last found it, when the walk answers for it (see above), and noted for the next walk and
 * for the render thread (node_play). Its box goes into out.
 */
static void walk_node(gnode *live, const wstate *at, int mode, int depth, gbox *out)
{
    fx_from given;
    gbox before;
    gnode n;
    gdlist *l, *was;
    wstate ns;
    gbox box;
    float lc[4], ob[4], r[4], to[6] = { 1, 0, 0, 0, 1, 0 };
    i32 blend = MEGLER_GFX_BLEND_SRC_OVER, filter = -1;
    bool clips = false, draws, own, all, ob_any = false;
    if (!live || depth > DL_DEPTH) return;
    /* The node as it is now, as node_play reads it; its outline path's box worked out under the lock rnSet frees it under. */
    mg_lock_acquire(&g_lock);
    l = live->list;
    if (l) l->refs++;
    n = *live;
    if (n.fx) n.fx->refs++;
    if (n.outline_kind == 2 && n.outline_path && n.outline_n > 0) ob_any = path_hull(n.outline_path, n.outline_n, ob);
    mg_lock_release(&g_lock);
    W.nodes++;
    if (n.flags & RN_LAYER_PAINT) {
        blend = blend_number(n.layer_paint[P_XFER]);
        filter = n.layer_paint[P_CFMODE];
    }
    draws = l && n.alpha > 0 && !((n.flags & RN_CLIP_OUTLINE) && !n.outline_kind) && !((n.flags & RN_LAYER) && blend == MEGLER_GFX_BLEND_DST);
    /* (A layer put on by another mode than SRC_OVER, or through a colour filter, changes all of it whatever is drawn into it.) */
    all = n.fx || ((n.flags & RN_LAYER) && (blend != MEGLER_GFX_BLEND_SRC_OVER || filter >= 0));
    to[2] = n.left;
    to[5] = n.top;
    matrix_concat(at->m, to, ns.m);
    if (!(n.flags & RN_IDENTITY)) matrix_concat(ns.m, n.m, ns.m);
    lc[0] = lc[1] = -WALK_FAR;
    lc[2] = lc[3] = WALK_FAR;
    /* (An effect draws as far as it reaches, and is cut to the node's bounds as node_through_effect cuts it.) */
    if (n.fx) {
        fx_own(&given, l, n.right - n.left, n.bottom - n.top, depth);
        if (fx_reach(n.fx, &given, r)) {
            rect_and(lc, r);
            clips = true;
        }
    }
    if (n.fx ? (n.flags & RN_CLIP_BOUNDS) && n.alpha >= 1 : (n.flags & (RN_LAYER | RN_CLIP_BOUNDS)) != 0) {
        r[0] = r[1] = 0;
        r[2] = n.right - n.left;
        r[3] = n.bottom - n.top;
        rect_and(lc, r);
        clips = true;
    }
    if (n.flags & RN_CLIP_RECT) {
        rect_and(lc, n.clip);
        clips = true;
    }
    if ((n.flags & RN_CLIP_OUTLINE) && n.outline_kind == 1) {
        rect_and(lc, n.outline);
        clips = true;
    }
    if ((n.flags & RN_CLIP_OUTLINE) && n.outline_kind == 2) {
        if (ob_any) rect_and(lc, ob);
        else lc[2] = lc[0];
        clips = true;
    }
    memcpy(ns.clip, at->clip, sizeof(ns.clip));
    if (clips) {
        if (lc[2] > lc[0] && lc[3] > lc[1]) {
            matrix_box(ns.m, lc[0], lc[1], lc[2], lc[3], r);
            if (!rect_and(ns.clip, r)) draws = false;
        } else {
            draws = false;
        }
    }
    if (!(ns.clip[2] > ns.clip[0]) || !(ns.clip[3] > ns.clip[1])) draws = false;
    ns.whole = at->whole || n.fx;
    /* (What changes in a node with an effect changes all the effect draws, wherever in it that is.) */
    before = W.damage;
    if (n.fx) memset(&W.damage, 0, sizeof(W.damage));
    /*
     * Any node moved, changed in its properties or new is damaged, a View's too: a View moved by offsetTopAndBottom, as a
     * ListView scrolls its rows, says only where it now is, and the place it left was the list's whole invalidation's
     * before the walk. What changed in a View's list is the View's to say unless it left that to the walk (own).
     */
    own = !(n.flags & RN_VIEW) || (n.defer && n.ends > n.defer_min);
    memset(&box, 0, sizeof(box));
    if (mode == W_COMPARE && n.seen) {
        bool moved = n.seen_ver != n.ver || n.seen_whole != ns.whole || memcmp(n.seen_m, ns.m, sizeof(ns.m)) != 0 ||
                     memcmp(n.seen_clip, ns.clip, sizeof(ns.clip)) != 0;
        if (moved) {
            if (draws) walk_list(l, &ns, W_UPDATE, depth + 1, &box);
            if (draws && all) box_add(&box, ns.clip);
            if (n.seen_any) walk_damage(n.seen_box);
            box_add_box(&W.damage, &box);
            W.moved++;
        } else if (own && l != n.seen_list) {
            if (draws) walk_diff(&n, n.seen_list, l, &ns, depth, &box);
            if (draws && all) box_add(&box, ns.clip);
        } else if (draws) {
            walk_list(l, &ns, W_COMPARE, depth + 1, &box);
            if (all) box_add(&box, ns.clip);
        }
    } else if (mode == W_COMPARE) {
        /* (Not found before: all it draws is new.) */
        if (draws) walk_list(l, &ns, W_UPDATE, depth + 1, &box);
        if (draws && all) box_add(&box, ns.clip);
        box_add_box(&W.damage, &box);
    } else if (draws) {
        walk_list(l, &ns, mode, depth + 1, &box);
        if (all) box_add(&box, ns.clip);
    }
    if (n.fx) {
        if (W.damage.any && draws) box_add(&W.damage, ns.clip);
        box_add_box(&W.damage, &before);
    }
    mg_lock_acquire(&g_lock);
    was = live->seen_list;
    live->seen_list = l;
    live->seen_ver = n.ver;
    memcpy(live->seen_m, ns.m, sizeof(ns.m));
    memcpy(live->seen_clip, ns.clip, sizeof(ns.clip));
    live->seen_whole = ns.whole;
    if (live->seen_no == W.no) {
        /* Drawn twice in one frame: the box round both, and the render thread does not leave it out by it. */
        live->seen_multi = true;
        if (box.any && live->seen_any) {
            gbox both = box;
            box_add(&both, live->seen_box);
            box = both;
        }
    } else {
        live->seen_multi = false;
    }
    if (box.any) {
        live->seen_box[0] = box.l;
        live->seen_box[1] = box.t;
        live->seen_box[2] = box.r;
        live->seen_box[3] = box.b;
    }
    live->seen_any = box.any || (live->seen_multi && live->seen_any);
    live->seen_no = W.no;
    live->seen = true;
    /* (A View's own node: an invalidation answered, unless one made while the list was being recorded waits for the next.) */
    if ((n.flags & RN_VIEW) && own) {
        if (n.ends > n.defer_max) live->defer = false;
        else live->defer_min = n.defer_max;
    }
    mg_lock_release(&g_lock);
    dl_unref(was);
    fx_unref(n.fx);
    box_add_box(out, &box);
}

/* A shadow as the walk last found it: its node (held), what was drawn and where, and that walk's number. All of it the main thread's. */
typedef struct gshaded {
    struct gshaded *next;
    gnode *node;
    gshade was;
    float box[4];                      /* within the clip */
    bool any;
    u32 no;
} gshaded;

static gshaded *g_shaded;

/* A shadow drawn from state `at` (walk_list): compared with the one its node had, when the walk compares, and kept for the next. Its box goes into out. */
static void walk_shadow(const dl_shadow *o, const wstate *at, int mode, gbox *out)
{
    mg_shade_light light;
    gnode n;
    gshade s;
    gshaded *e;
    float box[4] = { 0, 0, 0, 0 };
    bool any;
    if (!o->node || !shadows_on()) return;
    shade_read(o->node, &n, &light);
    any = shade_of(&n, o, &light, at->m, &s);
    if (any) {
        memcpy(box, at->whole ? at->clip : s.box, sizeof(box));
        any = rect_and(box, at->clip);
    }
    e = o->node->shaded;
    if (!e) {
        if (!any) return;
        e = (gshaded *)mg_alloc(sizeof(*e));
        rn_ref(o->node);
        e->node = o->node;
        e->next = g_shaded;
        g_shaded = e;
        o->node->shaded = e;
    } else if (e->no == W.no) {
        /* Drawn twice in one frame: only one is kept to compare with, so both are drawn again each time. */
        if (!any) return;
        walk_damage(box);
        box_add(out, box);
        if (e->any) {
            gbox both;
            memset(&both, 0, sizeof(both));
            box_add(&both, e->box);
            box_add(&both, box);
            box[0] = both.l;
            box[1] = both.t;
            box[2] = both.r;
            box[3] = both.b;
        }
        memcpy(e->box, box, sizeof(e->box));
        e->any = true;
        return;
    }
    if (mode == W_COMPARE && (any != e->any || (any && (memcmp(&s, &e->was, sizeof(s)) != 0 || memcmp(box, e->box, sizeof(box)) != 0)))) {
        if (e->any) walk_damage(e->box);
        if (any) walk_damage(box);
    }
    e->was = s;
    memcpy(e->box, box, sizeof(e->box));
    e->any = any;
    e->no = W.no;
    if (any) box_add(out, box);
}

/* At the walk's end: the shadows it did not find, whose nodes nothing draws any more, or nothing raises. Where each was is damaged. */
static void walk_shadows_gone(void)
{
    gshaded **at = &g_shaded, *e;
    while ((e = *at) != NULL) {
        if (e->no == W.no) {
            at = &e->next;
            continue;
        }
        if (e->any) walk_damage(e->box);
        *at = e->next;
        e->node->shaded = NULL;
        rn_unref(e->node);
        free(e);
    }
}

/*
 * (long rec, int width, int height, int[4] out, boolean compare, boolean own) -> boolean: Gfx.damage. The frame the recording
 * canvas has recorded so far walked (above), from the screen's corner with the screen as the clip, before it is handed over;
 * `compare` false (a frame drawn whole) only notes where every node is; `own`: what the frame's own calls changed is found
 * too, against the last frame walked. True with the rectangle of the screen that changed in out[0..3], false when nothing did.
 */
N(G_damage)
{
    gcanvas *v = cv_of(c->args[0].j);
    i32 *out = (i32 *)elements(c->args[3].l, 'I', 4), w = c->args[1].i, h = c->args[2].i;
    wstate at;
    gbox box;
    u64 t0 = mg_time_monotonic_ns(), now;
    double area = 0;
    if (!v || !v->rec || !out || w <= 0 || h <= 0) return;
    if (!W.st) W.st = (wstate *)mg_alloc(sizeof(wstate) * WALK_STATES);
    if (++W.no == 0) W.no = 1;
    W.used = 0;
    memset(&W.damage, 0, sizeof(W.damage));
    memset(&box, 0, sizeof(box));
    matrix_identity(at.m);
    at.clip[0] = at.clip[1] = 0;
    at.clip[2] = (float)w;
    at.clip[3] = (float)h;
    at.whole = false;
    if (c->args[4].z && c->args[5].z) {
        const int changed = W.was && W.was_w == w && W.was_h == h ? diff_pass(W.was, v->rec, &at, 0, &box, false) : -1;
        W.owned++;
        W.pictures = true;
        if (changed < 0 || changed > WALK_CHANGED) {
            /* (Another frame altogether, a window come or gone among them: all of it.) */
            W.owned_whole++;
            walk_list(v->rec, &at, W_UPDATE, 0, &box);
            walk_damage(at.clip);
        } else {
            diff_pass(W.was, v->rec, &at, 0, &box, true);
            own_box(v->rec, &at, &box);
        }
        W.pictures = false;
    } else {
        walk_list(v->rec, &at, c->args[4].z ? W_COMPARE : W_UPDATE, 0, &box);
    }
    walk_shadows_gone();
    {
        gdlist *was = W.was;
        mg_lock_acquire(&g_lock);
        v->rec->refs++;
        mg_lock_release(&g_lock);
        W.was = v->rec;
        W.was_w = w;
        W.was_h = h;
        dl_unref(was);
    }
    g_walk_ready = W.no;
    out[0] = out[1] = out[2] = out[3] = 0;
    if (W.damage.any) {
        out[0] = whole(floor(W.damage.l > 0 ? W.damage.l : 0));
        out[1] = whole(floor(W.damage.t > 0 ? W.damage.t : 0));
        out[2] = whole(ceil(W.damage.r < (float)w ? W.damage.r : (float)w));
        out[3] = whole(ceil(W.damage.b < (float)h ? W.damage.b : (float)h));
        if (out[2] > out[0] && out[3] > out[1]) {
            c->ret.z = 1;
            area = (double)(out[2] - out[0]) * (out[3] - out[1]);
        }
    }
    now = mg_time_monotonic_ns();
    W.walks++;
    W.area += area;
    W.screen += (double)w * h;
    W.ns += now - t0;
    if (!W.since) W.since = now;
    if (now - W.since >= 5000000000ull && W.walks) {
        mg_info("gfx: the frame walk, %.1f s: %u frames, %.0f nodes and %.2f ms each; a frame %.1f nodes moved or changed, %.1f lists compared "
                "call by call (%.1f of them taken whole); what the nodes changed, %.1f%% of the screen a frame; the window's own view "
                "asked for whole in %u of them, %u of those another frame altogether",
                (double)(now - W.since) / 1e9, (unsigned)W.walks, (double)W.nodes / W.walks, (double)W.ns / 1e6 / W.walks,
                (double)W.moved / W.walks, (double)W.diffed / W.walks, (double)W.whole_diffs / W.walks, W.screen > 0 ? 100 * W.area / W.screen : 0,
                (unsigned)W.owned, (unsigned)W.owned_whole);
        W.walks = W.nodes = W.moved = W.diffed = W.whole_diffs = W.owned = W.owned_whole = 0;
        W.area = W.screen = 0;
        W.ns = 0;
        W.since = now;
    }
}

/* ---------------------------------------------- Gfx: display lists natives */

/* (long cv, long node): Canvas.drawRenderNode. A recording canvas writes the node itself to its list; any other draws it now. */
N(G_cvDrawNode)
{
    gcanvas *v = cv_of(c->args[0].j);
    gnode *n = rn_of(c->args[1].j);
    if (!v || !n) return;
    if (v->rec) {
        dl_node *o = (dl_node *)dl_put(v->rec, DL_NODE, sizeof(*o), 0);
        rn_ref(n);
        o->node = n;
        return;
    }
    node_play(v, n, 0);
}

/*
 * (long cv, long node, float alpha, float left, top, right, bottom, float radius): the shadow of a node that is drawn after it
 * (ViewGroup.dispatchDraw), where the canvas's matrix puts the node. `alpha` is what the node is drawn with beside its own; the
 * rectangle, when `radius` is not below 0, is what of the node is to be seen, with that radius at its corners.
 */
N(G_cvDrawShadow)
{
    gcanvas *v = cv_of(c->args[0].j);
    dl_shadow now, *o = &now;
    gnode *n = rn_of(c->args[1].j);
    const float alpha = number(c->args[2].f, 0), radius = number(c->args[7].f, -1);
    int i;
    if (!v || !n || !(alpha > 0)) return;
    if (v->rec) o = (dl_shadow *)dl_put(v->rec, DL_SHADOW, sizeof(*o), 0);
    else memset(&now, 0, sizeof(now));
    o->node = n;
    o->alpha = alpha < 1 ? alpha : 1;
    o->cuts = radius >= 0;
    for (i = 0; i < 4 && o->cuts; i++) {
        o->cut.side[i] = c->args[3 + i].f;
        o->cut.round[i] = radius;
    }
    if (v->rec) rn_ref(n);
    else shadow_play(v, o);
}

/* (long cv, boolean on): whether what is raised throws its shadow on the canvas: the screen's alone, as on Android (megler.ViewRoot). */
N(G_cvShadows)
{
    gcanvas *v = cv_of(c->args[0].j);
    if (v) v->shadows = c->args[1].z != 0;
}

/*
 * (float x, float y, float z, float radius): the light the shadows are thrown by, in the display's pixels: over its point (x, y),
 * z in front of it, radius wide. As Android has it (HardwareRenderer.setLightSourceGeometry), one for all the windows.
 */
N(G_light)
{
    mg_shade_light l;
    l.x = number(c->args[0].f, 0);
    l.y = number(c->args[1].f, 0);
    l.z = number(c->args[2].f, 0);
    l.radius = number(c->args[3].f, 0);
    mg_lock_acquire(&g_lock);
    g_light = l;
    mg_lock_release(&g_lock);
}

/*
 * (long node, float z, float outlineAlpha, int ambient, int spot): what the node's shadow is drawn from beside its outline (rnSet):
 * how high it stands, how opaque its outline says it is, the two shadows' colours. No change of the node itself: the frame walk
 * finds a shadow that is another now by what it draws.
 */
N(G_rnShadow)
{
    gnode *n = rn_of(c->args[0].j);
    if (!n) return;
    mg_lock_acquire(&g_lock);
    n->z = number(c->args[1].f, 0);
    n->cast_alpha = number(c->args[2].f, 0);
    n->ambient = (u32)c->args[3].i;
    n->spot = (u32)c->args[4].i;
    mg_lock_release(&g_lock);
}

/* (long cv, long list): a Picture drawn. A recording canvas writes the list to its own, as it is; any other draws it now. */
N(G_cvDrawList)
{
    gcanvas *v = cv_of(c->args[0].j);
    gdlist *l = dl_of(c->args[1].j);
    if (!v || !l) return;
    if (v->rec) {
        dl_list *o = (dl_list *)dl_put(v->rec, DL_LIST, sizeof(*o), 0);
        dl_ref(l);
        o->list = l;
        return;
    }
    list_play(v, l, 0);
}

/* (long list): the Java's Picture is done with the list it had (a new recording, close(), the collector). */
N(G_dlFree) { dl_unref(dl_of(c->args[0].j)); }

/* () -> long: a RenderNode's native half, with Android's defaults: at (0, 0) with no size, no transform, opaque, clipping to its bounds. */
N(G_rnNew)
{
    gnode *n = (gnode *)mg_alloc(sizeof(*n));
    n->magic = RN_MAGIC;
    n->refs = 1;
    matrix_identity(n->m);
    n->alpha = 1;
    n->flags = RN_IDENTITY | RN_CLIP_BOUNDS;
    n->layer_alpha = 255;
    n->ambient = n->spot = 0xFF000000u;
    mg_lock_acquire(&g_lock);
    g_rn_count++;
    mg_lock_release(&g_lock);
    c->ret.j = handle(n);
}

/* (long node): the Java's RenderNode is gone. The node stays while a list draws it. */
N(G_rnFree)
{
    gnode *n = rn_of(c->args[0].j);
    if (n) rn_unref(n);
}

/* Whether two lists are the same calls with the same arguments: the nodes, bitmaps (at the same version) and faces they name the same ones. */
static bool dl_same(const gdlist *a, const gdlist *b)
{
    return a->n == b->n && a->width == b->width && a->height == b->height && (a->n == 0 || memcmp(a->ops, b->ops, a->n) == 0);
}

/*
 * (long node, long cv): endRecording. What the canvas recorded is the node's list from now on; the one it had goes. A list
 * the same as the one the node has is let go of instead, and the node keeps its own: Compose records a layer again
 * whenever its view is drawn, and a View is recorded again whenever it is invalidated, the same calls as often as not; the
 * frame walk (Gfx.damage) then sees at once that nothing in it changed.
 */
N(G_rnEnd)
{
    gnode *n = rn_of(c->args[0].j);
    gdlist *l = cv_end_record(cv_of(c->args[1].j)), *old;
    if (!n) {
        dl_unref(l);
        return;
    }
    mg_lock_acquire(&g_lock);
    old = n->list;
    n->ends++;
    if (old && l && dl_same(old, l)) {
        mg_lock_release(&g_lock);
        dl_unref(l);
        return;
    }
    n->list = l;
    mg_lock_release(&g_lock);
    dl_unref(old);
}

/* (long node): discardDisplayList. The list the frame walk last saw goes with it, and the walk takes the node as changed. */
N(G_rnDiscard)
{
    gnode *n = rn_of(c->args[0].j);
    gdlist *old, *seen;
    if (!n) return;
    mg_lock_acquire(&g_lock);
    old = n->list;
    n->list = NULL;
    seen = n->seen_list;
    n->seen_list = NULL;
    n->ver++;
    mg_lock_release(&g_lock);
    dl_unref(old);
    dl_unref(seen);
}

/*
 * (long node, boolean recording): a View's own node whose whole box was invalidated (android.view.View, overlaid,
 * meglerDefer): what of it changed -- calls of its list, nodes it draws -- is left to the frame walk (Gfx.damage), not the
 * whole box drawn again; `recording`, said while the node's list is being recorded, is for the list recorded after it. A
 * ListView whose overscroll glow invalidates it from its draw had the frame walk compare the list being recorded then, and
 * the glow's next steps went undrawn (gnode.defer).
 */
N(G_rnDefer)
{
    gnode *n = rn_of(c->args[0].j);
    u32 after;
    if (!n) return;
    mg_lock_acquire(&g_lock);
    after = n->ends + (c->args[1].z ? 1u : 0u);
    if (!n->defer) {
        n->defer = true;
        n->defer_min = n->defer_max = after;
    } else if (after > n->defer_max) {
        n->defer_max = after;
    }
    mg_lock_release(&g_lock);
}

/*
 * (long node, float[20] f, int[5] i, float[] outline path or null, int[] layer paint or null): the node's properties, as
 * android.graphics.RenderNode (Megler's overlay) packs them before anything is drawn that may draw the node:
 *
 *   f  0-3 left, top, right, bottom; 4-9 its matrix (RN_IDENTITY: none); 10 alpha; 11-14 setClipRect's rectangle
 *      (RN_CLIP_RECT); 15-18 the outline's rectangle and 19 its corner radius (outline kind 1)
 *   i  0 the RN_* flags; 1 the outline's kind: 0 none or empty, 1 a rectangle, 2 a path; 2 the alpha a layer is put
 *      on with, 0..255; 3 the path's fill rule (1 even-odd); 4 how many floats of the path count
 *
 * The path is the framework's operations (android.graphics.Path.ops), built here. The layer paint is Paint.mP, a colour
 * matrix after it, read for its mode and colour filter (RN_LAYER_PAINT). A property that changes counts in the node's ver, for the frame walk; the
 * same properties handed over again do not.
 */
N(G_rnSet)
{
    gnode *n = rn_of(c->args[0].j);
    const float *f = (const float *)elements(c->args[1].l, 'F', 20);
    const i32 *k = (const i32 *)elements(c->args[2].l, 'I', 5), *given = (const i32 *)elements(c->args[4].l, 'I', P_COUNT);
    gpath p;
    float *path = NULL, *old_path, m[6], alpha, radius;
    i32 path_n = 0, path_fill = 0, kind, flags, layer_alpha, paint[P_COUNT_MATRIX], cast_kind = CAST_NONE;
    mg_shade_box cast;
    u32 sum = 0;
    bool changed, outlined;
    int i;
    if (!n || !f || !k) return;
    /* The outline's path built first; then everything set at once, under the lock node_play reads it under. */
    kind = k[1] == 1 || k[1] == 2 ? k[1] : 0;
    if (kind == 2) {
        if (!path_of(c->args[3].l, k[4], &p)) {
            kind = 0;
        } else {
            path_fill = k[3] & (MEGLER_GFX_EVEN_ODD | FILL_INVERSE);
            path_n = p.n;
            path = (float *)mg_alloc(sizeof(float) * (size_t)(p.n > 0 ? p.n : 1));
            if (p.n) memcpy(path, p.v, sizeof(float) * (size_t)p.n);
            path_free(&p);
        }
    }
    for (i = 0; i < 6; i++) m[i] = number(f[4 + i], i == 0 || i == 4 ? 1.0f : 0.0f);
    alpha = number(f[10], 1);
    radius = number(f[19], 0);
    flags = given ? k[0] : k[0] & ~RN_LAYER_PAINT;
    memset(paint, 0, sizeof(paint));
    if (given) {
        const bool matrix = given[P_CFMODE] == CF_MATRIX;
        memcpy(paint, given, sizeof(i32) * (matrix && length_of(c->args[4].l) >= P_COUNT_MATRIX ? P_COUNT_MATRIX : P_COUNT));
        if (matrix && length_of(c->args[4].l) < P_COUNT_MATRIX) paint[P_CFMODE] = -1;
    }
    layer_alpha = k[2] < 0 ? 0 : k[2] > 255 ? 255 : k[2];
    /* (Whether the outline is another: nothing but this sets it, so it is compared before the lock, and the shadow's shape worked out.) */
    outlined = n->outline_kind != kind || (kind == 1 && (memcmp(n->outline, f + 15, sizeof(n->outline)) != 0 || n->radius != radius)) ||
               (kind == 2 && (n->outline_n != path_n || n->outline_fill != path_fill ||
                              (path_n > 0 && memcmp(n->outline_path, path, sizeof(float) * (size_t)path_n) != 0)));
    if (outlined) {
        cast_kind = cast_of(kind, f + 15, radius, path, path_n, path_fill, &cast);
        if (kind == 2) sum = bytes_sum(2166136261u, path, sizeof(float) * (size_t)path_n);
    }
    mg_lock_acquire(&g_lock);
    /*
     * (What a flag leaves unused is not compared: the Java leaves the matrix's places as they were when the node has none, and an
     * outline that nothing is clipped to is the shadow's alone, which the walk compares by itself.)
     */
    changed = n->left != f[0] || n->top != f[1] || n->right != f[2] || n->bottom != f[3] || n->alpha != alpha || n->flags != flags ||
              n->layer_alpha != layer_alpha || (!(flags & RN_IDENTITY) && memcmp(n->m, m, sizeof(m)) != 0) ||
              ((flags & RN_CLIP_RECT) && memcmp(n->clip, f + 11, sizeof(n->clip)) != 0) || ((flags & RN_CLIP_OUTLINE) && outlined) ||
              ((flags & RN_LAYER_PAINT) && memcmp(n->layer_paint, paint, sizeof(n->layer_paint)) != 0);
    if (changed) n->ver++;
    n->left = f[0];
    n->top = f[1];
    n->right = f[2];
    n->bottom = f[3];
    memcpy(n->m, m, sizeof(m));
    n->alpha = alpha;
    for (i = 0; i < 4; i++) {
        n->clip[i] = f[11 + i];
        n->outline[i] = f[15 + i];
    }
    n->radius = radius;
    n->flags = flags;
    n->outline_kind = kind;
    n->layer_alpha = layer_alpha;
    old_path = n->outline_path;
    n->outline_path = path;
    n->outline_n = path_n;
    if (kind == 2) n->outline_fill = path_fill;
    if (outlined) {
        n->cast_kind = cast_kind;
        n->cast = cast;
        n->outline_sum = sum;
    }
    if (given) memcpy(n->layer_paint, paint, sizeof(n->layer_paint));
    mg_lock_release(&g_lock);
    free(old_path);
}

/* (long node) -> long: the bytes its list takes (computeApproximateMemoryUsage). */
N(G_rnBytes)
{
    gnode *n = rn_of(c->args[0].j);
    if (n) c->ret.j = (i64)sizeof(*n) + (n->list ? (i64)(sizeof(gdlist) + n->list->cap) : 0);
}

/* (String, int start, int end, int[] paint, long typeface) -> float: the run's advance width */
N(G_txMeasure)
{
    gpaint p;
    i32 count;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    paint_of(c->args[3].l, &p);
    c->ret.f = text ? text_width(text, count, &p, tf_host(c->args[4].j)) : 0;
}

/* (String s, int start, int end, int[] paint, long typeface) -> int: how many of its characters no font of the shell's has; none where it does not say. */
N(G_txMissing)
{
    gpaint p;
    i32 count, none = 0;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    paint_of(c->args[3].l, &p);
    if (text && count > 0 && G.text_missing) GFX(none = G.text_missing(G.user, text, count, &p.p, tf_host(c->args[4].j)));
    c->ret.i = none;
}

/*
 * (int[] paint, long typeface, float[5] out) -> float
 *
 * The face's measures at the paint's text size, y down from the baseline:
 * out = top, ascent (both negative), descent, bottom (both positive),
 * leading; returns the line spacing, -ascent + descent + leading. The Java
 * reads the five by those places (Paint.getFontMetrics).
 */
N(G_txMetrics)
{
    float *out = (float *)elements(c->args[2].l, 'F', 5), m[5] = { 0, 0, 0, 0, 0 }, spacing;
    gpaint p;
    int i;
    paint_of(c->args[0].l, &p);
    if (!HAS(text_metrics)) return;
    GFX(spacing = G.text_metrics(G.user, &p.p, tf_host(c->args[1].j), m));
    if (out)
        for (i = 0; i < 5; i++) out[i] = number(m[i], 0);
    c->ret.f = number(spacing, 0);
}

/* (String, int start, int end, int[] paint, long typeface, int[4] out): the ink's box from the run's start on the baseline, whole numbers that take it in. */
N(G_txBounds)
{
    i32 *out = (i32 *)elements(c->args[5].l, 'I', 4), count;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    float box[4] = { 0, 0, 0, 0 };
    gpaint p;
    if (!out) return;
    out[0] = out[1] = out[2] = out[3] = 0;
    paint_of(c->args[3].l, &p);
    if (!text || count <= 0 || !HAS(text_bounds)) return;
    GFX(G.text_bounds(G.user, text, count, &p.p, tf_host(c->args[4].j), box));
    if (!(box[2] > box[0]) || !(box[3] > box[1])) return;
    out[0] = whole(floor(box[0]));
    out[1] = whole(floor(box[1]));
    out[2] = whole(ceil(box[2]));
    out[3] = whole(ceil(box[3]));
}

/*
 * (String, int start, int end, float maxWidth, int[] paint, long typeface, boolean words) -> int
 *
 * How many chars from `start` fit in the width: by characters for
 * Paint.breakText, by words for StaticLayout's lines, which asks again by
 * characters when the answer is 0.
 */
N(G_txBreak)
{
    i32 count, fit;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    float max_width = c->args[3].f;
    gpaint p;
    paint_of(c->args[4].l, &p);
    if (!text || count <= 0 || !HAS(text_break)) return;
    if (!(max_width > 0)) return;
    GFX(fit = G.text_break(G.user, text, count, max_width, &p.p, tf_host(c->args[5].j), c->args[6].z != 0));
    c->ret.i = fit < 0 ? 0 : fit > count ? count : fit;
}

/* (String, int start, int end, int[] paint, long typeface, float[] out): each char's advance. An array too short for them is left alone. */
N(G_txWidths)
{
    i32 count;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    float *out;
    gpaint p;
    paint_of(c->args[3].l, &p);
    if (!text || count <= 0) return;
    out = (float *)elements(c->args[5].l, 'F', (u32)count);
    if (out) text_advances(text, count, &p, tf_host(c->args[4].j), out);
}

/* Whether the shell's outlines are draw_path's stream as megler.h has it: verbs 0 to 4, each with all its numbers, every number one. */
static bool outline_stream(const float *v, size_t n)
{
    size_t i = 0, k, count;
    while (i < n) {
        if (!(v[i] >= MEGLER_GFX_PATH_MOVE && v[i] <= MEGLER_GFX_PATH_CLOSE) || v[i] != (float)(int)v[i]) return false;
        if (i == 0 && v[i] != MEGLER_GFX_PATH_MOVE) return false;
        count = (size_t)verb_floats((int)v[i++]);
        if (count > n - i) return false;
        for (k = 0; k < count; k++)
            if (!isfinite(v[i + k])) return false;
        i += count;
    }
    return true;
}

/*
 * (String, int start, int end, float x, float y, int[] paint, long typeface) -> float[]: Paint.getTextPath, the outlines of
 * the run's glyphs where drawText would put it, as draw_path's stream, whose verbs are those of the Java Path's own stream
 * (MOVE, LINE, QUAD, CUBIC, CLOSE). Empty for no text; null when the shell gives no outlines, and the Java makes do.
 */
N(G_txPath)
{
    i32 count;
    const u16 *text = text_of(c->args[0].l, c->args[1].i, c->args[2].i, &count);
    gpaint p;
    gbytes out;
    bool given = false;
    mg_jobj *array;
    paint_of(c->args[5].l, &p);
    if (!text) return;
    if (count <= 0) {
        c->ret.l = mg_dvm_new_array("[F", 0);
        return;
    }
    if (!HAS(text_path)) return;
    memset(&out, 0, sizeof(out));
    GFX(given = G.text_path(G.user, text, count, c->args[3].f, c->args[4].f, &p.p, tf_host(c->args[6].j), bytes_write, &out));
    if (given && (out.size % sizeof(float) != 0 || !outline_stream((const float *)out.data, out.size / sizeof(float)))) {
        mg_note_once("gfx: the shell's text_path gave what is not draw_path's stream: Paint.getTextPath makes do with the run's box");
        given = false;
    }
    if (given) {
        array = mg_dvm_new_array("[F", (i32)(out.size / sizeof(float)));
        if (array && out.size) memcpy(array->u.arr.data, out.data, out.size);
        c->ret.l = array;
    }
    free(out.data);
}

/* --------------------------------------------------------- Gfx: typefaces */

static gface *tf_new(void *host, i32 weight, bool italic)
{
    gface *f = (gface *)mg_alloc(sizeof(*f));
    f->magic = TF_MAGIC;
    f->host = host;
    f->weight = f->base = weight < 1 ? 1 : weight > 999 ? 999 : weight;
    f->italic = italic;
    return f;
}

/*
 * (String family, int style) -> long: Typeface.create(family, style). The
 * style is Typeface's: 1 bold, 2 italic. What the name says beyond the
 * family is read here as the original reads it: "medium", "light", "thin"
 * and "black" in it are weights, "mono" is the monospaced face, and "serif"
 * without "sans" the one with serifs.
 */
N(G_tfCreate)
{
    const char *name = c->args[0].l ? mg_dvm_string_utf8(c->args[0].l) : NULL;
    i32 style = c->args[1].i, weight = (style & 1) ? 700 : 400;
    int generic = MEGLER_GFX_SANS;
    char family[96], *at;
    void *host = NULL;
    mg_strlcpy(family, name && name[0] ? name : "sans-serif", sizeof(family));
    for (at = family; *at; at++)
        if (*at >= 'A' && *at <= 'Z') *at = (char)(*at + 32);
    if (strstr(family, "medium")) weight = (style & 1) ? 800 : 500;
    else if (strstr(family, "light")) weight = 300;
    else if (strstr(family, "thin")) weight = 200;
    else if (strstr(family, "black")) weight = 900;
    if (strstr(family, "mono")) generic = MEGLER_GFX_MONOSPACE;
    else if (strstr(family, "serif") && !strstr(family, "sans")) generic = MEGLER_GFX_SERIF;
    if (HAS(typeface_create)) GFX(host = G.typeface_create(G.user, family, generic, weight, (style & 2) != 0));
    c->ret.j = handle(tf_new(host, weight, (style & 2) != 0));
}

/* () -> long: Typeface.DEFAULT, which is what a Paint without a typeface draws with as well. */
N(G_tfDefault) { c->ret.j = handle(&g_default_face); }

/*
 * (long tf, int style, int weight) -> long: the same font at another weight
 * and slant; weight 0 is "by the style". The Java makes a new Typeface for
 * every such call and typefaces are never freed, so each is made once here.
 */
N(G_tfDerive)
{
    gface *from = tf_of(c->args[0].j), *made = NULL;
    i32 style = c->args[1].i, weight, i;
    bool italic = (style & 2) != 0;
    void *host = NULL;
    if (!from) from = &g_default_face;
    /* (Bold is 300 more than the family's own, as Android has it: 700 of the usual ones, 800 of a medium one.) */
    weight = c->args[2].i > 0 ? c->args[2].i : from->base + ((style & 1) ? 300 : 0);
    if (weight > 999) weight = 999;
    mg_lock_acquire(&g_lock);
    for (i = 0; i < g_nderived && !made; i++)
        if (g_derived[i].from == from && g_derived[i].weight == weight && g_derived[i].italic == italic) made = g_derived[i].made;
    mg_lock_release(&g_lock);
    if (!made) {
        if (HAS(typeface_derive)) GFX(host = G.typeface_derive(G.user, from->host, weight, italic));
        made = tf_new(host, weight, italic);
        made->base = from->base;
        mg_lock_acquire(&g_lock);
        if (g_nderived == g_cap_derived) {
            g_cap_derived = g_cap_derived * 2 + 16;
            g_derived = (struct derived *)mg_realloc(g_derived, sizeof(*g_derived) * (size_t)g_cap_derived);
        }
        g_derived[g_nderived].from = from;
        g_derived[g_nderived].made = made;
        g_derived[g_nderived].weight = weight;
        g_derived[g_nderived].italic = italic;
        g_nderived++;
        mg_lock_release(&g_lock);
    }
    c->ret.j = handle(made);
}

/*
 * (byte[] font, int index, int[] tags, float[] values) -> byte[]: that font of the file at that place of its axes, as an
 * ordinary font file (mg_font_vary.h); null where the file is to be drawn as it is.
 */
N(G_tfAt)
{
    const u8 *font = (const u8 *)elements(c->args[0].l, 'B', 1);
    const u32 *tags = (const u32 *)elements(c->args[2].l, 'I', 0);
    const float *values = (const float *)elements(c->args[3].l, 'F', 0);
    const u32 ntags = length_of(c->args[2].l), nvalues = length_of(c->args[3].l), n = !tags || !values ? 0 : ntags < nvalues ? ntags : nvalues;
    size_t size = 0;
    u8 *made = font ? mg_font_at(font, length_of(c->args[0].l), c->args[1].i, tags, values, (int)n, &size) : NULL;
    mg_jobj *array;
    if (!made) return;
    array = mg_dvm_new_array("[B", (i32)size);
    if (array && array->u.arr.data) memcpy(array->u.arr.data, made, size);
    c->ret.l = array;
    free(made);
}

/* (byte[] data) -> long, 0 when it is not a font: fonts out of the app's assets and resources */
N(G_tfFromData)
{
    const u8 *data = (const u8 *)elements(c->args[0].l, 'B', 1);
    void *host;
    if (!data || !HAS(typeface_from_data)) return;
    GFX(host = G.typeface_from_data(G.user, data, length_of(c->args[0].l)));
    if (host) c->ret.j = handle(tf_new(host, 400, false));
}

/*
 * (String path) -> long, 0 where the file is not there or not a font: a face from a font file (Typeface.createFromFile,
 * Typeface.Builder(File)). The Java read the file into an array (Files.readAllBytes) for tfFromData, and libcore's
 * channel read it through a direct buffer of its size, which it keeps for the thread's next read: Facebook read its 20 MB
 * font so on two threads (0.1.0.876), six allocations of 20 MB the process held from then on -- the arrays, the buffers and
 * the shell's copies -- 120 MB of its 2 GB of addresses. Android's maps the file. Here a view of the file is the shell's to
 * read (its copy is the face's), unmapped at once; and a file asked for again, the same size and time, is the same face --
 * faces are never freed, so each call made one more copy.
 *
 * And the same bytes under the same name are the same face, whatever the file's time says: Facebook's font was a face
 * twice on 0.1.0.877, five seconds apart -- two allocations of 20288 KB of the shell's the census named no one's, 40 MB
 * held from then on -- its asset store having written the file again, or touched it. So each face keeps a sum of its
 * file's bytes (font_sum), and a file of a name and size known whose time or id differ is summed through its view: the
 * same sum is the same face, which takes the file's new time. And a face is made by one thread at a time
 * (g_font_making), so that two asking for one file at once make one.
 */
#define FONT_FILES 32
static struct {
    char *host;
    u64 size, id, sum;
    i64 mtime;
    gface *face;
} g_font_files[FONT_FILES];
static u32 g_nfont_files;
static mg_lock g_font_making = MG_LOCK_NAMED("the fonts' making");

/* A font file's bytes summed (FNV-1a, a word at a time, then the bytes left): some 10 ms for Facebook's 20 MB on a phone. */
static u64 font_sum(const u8 *p, size_t n)
{
    u64 h = 0xcbf29ce484222325ull ^ (u64)n;
    size_t i = 0;
    for (; i + 4 <= n; i += 4) {
        u32 w;
        memcpy(&w, p + i, 4);
        h = (h ^ w) * 0x100000001b3ull;
    }
    for (; i < n; i++) h = (h ^ p[i]) * 0x100000001b3ull;
    return h;
}

N(G_tfFromFile)
{
    const char *path = c->args[0].l ? mg_dvm_string_utf8(c->args[0].l) : NULL;
    char *host = path && path[0] ? mg_fs_host_path(path) : NULL;
    mg_file *f = NULL;
    mg_stat st;
    void *base = NULL, *view = NULL, *host_face = NULL;
    const u8 *data;
    u8 *bytes = NULL;
    size_t mapped = 0;
    gface *face = NULL;
    u64 sum = 0;
    int err = 0;
    bool making = false, named = false, again = false;
    u32 i;
    if (!host || !HAS(typeface_from_data)) goto done;
    f = mg_file_open(host, MG_O_READ, &err);
    memset(&st, 0, sizeof(st));
    if (!f || !mg_file_stat(f, &st) || st.is_dir || st.size < 12 || st.size > 0x7fffffffu) goto done;
    mg_lock_acquire(&g_font_making);
    making = true;
    mg_lock_acquire(&g_lock);
    for (i = 0; i < g_nfont_files && !face; i++) {
        if (g_font_files[i].size != st.size || strcmp(g_font_files[i].host, host)) continue;
        if (g_font_files[i].mtime == st.mtime_ns && g_font_files[i].id == st.id) face = g_font_files[i].face;
        else named = true;
    }
    mg_lock_release(&g_lock);
    if (face) goto done;
    view = mg_file_map(f, 0, (size_t)st.size, &base, &mapped);
    if (!view) {
        u64 at = 0;
        bytes = (u8 *)mg_big_alloc((size_t)st.size, "a font file's bytes");
        while (bytes && at < st.size) {
            i64 n = mg_file_pread(f, bytes + at, (size_t)(st.size - at), at, &err);
            if (n <= 0) break;
            at += (u64)n;
        }
        if (bytes && at < st.size) {
            mg_big_free(bytes);
            bytes = NULL;
        }
    }
    data = view ? (const u8 *)view : bytes;
    if (data) sum = font_sum(data, (size_t)st.size);
    /* (A name and size known, its time or id not: the face of the same bytes, if there is one, with the file's new time.) */
    if (data && named) {
        mg_lock_acquire(&g_lock);
        for (i = 0; i < g_nfont_files && !face; i++)
            if (g_font_files[i].size == st.size && g_font_files[i].sum == sum && !strcmp(g_font_files[i].host, host)) {
                face = g_font_files[i].face;
                g_font_files[i].mtime = st.mtime_ns;
                g_font_files[i].id = st.id;
            }
        mg_lock_release(&g_lock);
        again = face != NULL;
    }
    if (data && !face) GFX(host_face = G.typeface_from_data(G.user, data, (size_t)st.size));
    if (view) mg_section_unmap(base, mapped);
    if (bytes) mg_big_free(bytes);
    if (again) {
        mg_info("gfx: the font file %s is the face it was (its time or id changed, its %llu KB did not)", path, (unsigned long long)(st.size >> 10));
        goto done;
    }
    if (!host_face) goto done;
    face = tf_new(host_face, 400, false);
    mg_lock_acquire(&g_lock);
    if (g_nfont_files < FONT_FILES) {
        g_font_files[g_nfont_files].host = host;
        g_font_files[g_nfont_files].size = st.size;
        g_font_files[g_nfont_files].id = st.id;
        g_font_files[g_nfont_files].mtime = st.mtime_ns;
        g_font_files[g_nfont_files].sum = sum;
        g_font_files[g_nfont_files].face = face;
        g_nfont_files++;
        host = NULL;
    }
    mg_lock_release(&g_lock);
    mg_info("gfx: the font file %s is a face now (%llu KB, %s%s)", path, (unsigned long long)(st.size >> 10), view ? "read through a view of it" : "read whole",
            named ? "; another of its name and size had other bytes" : "");
done:
    if (making) mg_lock_release(&g_font_making);
    if (f) mg_file_close(f);
    free(host);
    if (face) c->ret.j = handle(face);
}

/*
 * (int apk, String path) -> long, 0 where there is no such file, it is no font, or it is a small one (the caller reads it then): a face from a font file of an APK (Resources.getFont, Font.Builder), one
 * for the file however often it is asked for.
 *
 * Such a file was inflated into an array for each Font.Builder, the shell copied it for each face made of it, one of them made only to see whether it is a font: Google's Calculator inflated its Google Sans
 * (4.6 MB) twice at each start, a quarter of a second of the BlackBerry Leap's main thread, and had it five times in its memory. Now a file that is stored in the APK is read where it lies there; one that is
 * deflated is inflated once and kept, in the app's code_cache -- beside the APK where that is another package's, Google Play services', for all that host them --, and every later start has a view of it. A
 * shell that takes bytes that stay (typeface_from_kept) reads of it what it draws.
 */
#define FONT_KEPT (128u << 10)
#define FONT_VIEWS 64
static struct {
    const mg_zip_entry *e;
    const u8 *data;
    gface *face;
    bool asked;                        /* the shell has been asked for the face */
} g_font_views[FONT_VIEWS];
static u32 g_nfont_views;

/* The fonts kept of an app's APKs before its base was what it is now: away. */
typedef struct old_fonts {
    const char *dir;
    i64 before;
} old_fonts;
static MG_HOSTCB void old_font_away(const char *name, const mg_stat *st, void *user)
{
    const old_fonts *o = (const old_fonts *)user;
    char *path;
    int err;
    if (st->is_dir || st->mtime_ns >= o->before) return;
    path = mg_sprintf("%s/%s", o->dir, name);
    mg_path_remove(path, &err);
    free(path);
}

/* A view of a whole file of `size` bytes, or of `size` from `offset` on; NULL: it is not there, or another. */
static const u8 *view_of(const char *path, u64 offset, size_t size)
{
    mg_file *f = mg_file_open(path, MG_O_READ, NULL);
    void *base = NULL;
    size_t mapped = 0;
    const u8 *b = NULL;
    mg_stat st;
    if (f && mg_file_stat(f, &st) && (offset ? st.size >= offset + size : st.size == size)) b = (const u8 *)mg_file_read_view(f, offset, size, &base, &mapped);
    if (f) mg_file_close(f);
    return b;
}

static const u8 *font_of_apk(int apk, const mg_zip *z, const mg_zip_entry *e, const char **how)
{
    bool own = false;
    const char *file = mg_java_apk_path(apk, &own);
    char *dir = NULL, *kept, *part;
    const u8 *b;
    u8 *data;
    size_t size = 0;
    u64 offset = 0;
    mg_stat st;
    int err = 0;
    if (!file) return NULL;
    *how = "read where it lies in the APK";
    if (mg_zip_stored_at(z, e, &offset) && (b = view_of(file, offset, (size_t)e->usize)) != NULL) return b;
    if (own) {
        char *guest = mg_sprintf("%s/code_cache/megler-fonts", mg_fs_internal_dir());
        dir = mg_fs_host_path(guest);
        free(guest);
        if (!dir) return NULL;
        kept = mg_sprintf("%s/%08x-%u.ttf", dir, (unsigned)e->crc, (unsigned)e->usize);
    } else {
        kept = mg_sprintf("%s.%08x.ttf", file, (unsigned)e->crc);
    }
    *how = "inflated at an earlier start, a view of what was kept";
    b = view_of(kept, 0, (size_t)e->usize);
    if (!b && (data = mg_zip_read(z, e, 64u << 20, &size)) != NULL) {
        *how = "inflated, and kept for the next start";
        if (dir) {
            old_fonts o;
            mg_path_mkdirs(dir);
            o.dir = dir;
            o.before = mg_path_stat(file, &st, &err) ? st.mtime_ns : 0;
            mg_path_list_stat(dir, old_font_away, &o, &err);
        }
        /* (Written aside and renamed: another process of the app's, or another app, may read it meanwhile, or write it too.) */
        part = mg_sprintf("%s.%u.part", kept, (unsigned)mg_thread_self_id());
        if (!mg_file_write_all(part, data, size) || !mg_path_rename(part, kept, &err)) mg_path_remove(part, &err);
        else b = view_of(kept, 0, size);
        free(part);
        if (b) free(data);
        else {
            *how = "inflated";
            b = data;
        }
    }
    free(kept);
    free(dir);
    return b;
}

/* The place of such a file of an APK's among those held, its bytes there; -1 for none. Under g_font_making. */
static int font_view(int apk, const char *path)
{
    const mg_zip *z = path && path[0] ? mg_java_apk(apk) : NULL;
    const mg_zip_entry *e = z ? mg_zip_find(z, path) : NULL;
    const char *how = "";
    const u8 *data;
    u32 i;
    if (!e || e->usize < FONT_KEPT || e->usize > (64u << 20)) return -1;
    for (i = 0; i < g_nfont_views; i++) if (g_font_views[i].e == e) return (int)i;
    if (g_nfont_views >= FONT_VIEWS || (data = font_of_apk(apk, z, e, &how)) == NULL) return -1;
    mg_info("gfx: the font %s of APK %d, %u KB: %s", path, apk, (unsigned)(e->usize >> 10), how);
    g_font_views[g_nfont_views].e = e;
    g_font_views[g_nfont_views].data = data;
    return (int)g_nfont_views++;
}

N(G_tfFromApk)
{
    const char *path = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    gface *face = NULL;
    int at;
    if (!HAS(typeface_from_data)) return;
    mg_lock_acquire(&g_font_making);
    if ((at = font_view(c->args[0].i, path)) >= 0) {
        const size_t size = (size_t)g_font_views[at].e->usize;
        if (!g_font_views[at].asked) {
            void *host = NULL;
            g_font_views[at].asked = true;
            if (HAS(typeface_from_kept)) GFX(host = G.typeface_from_kept(G.user, g_font_views[at].data, size));
            else GFX(host = G.typeface_from_data(G.user, g_font_views[at].data, size));
            if (host) g_font_views[at].face = tf_new(host, 400, false);
        }
        face = g_font_views[at].face;
    }
    mg_lock_release(&g_font_making);
    if (face) c->ret.j = handle(face);
}

/* (int apk, String path) -> ByteBuffer: that file's bytes, there for as long as the process runs and read where they lie; null where tfFromApk is 0 for want of the file or of its size. */
N(G_fontOfApk)
{
    const char *path = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    int at;
    mg_lock_acquire(&g_font_making);
    at = font_view(c->args[0].i, path);
    mg_lock_release(&g_font_making);
    if (at >= 0) c->ret.l = mg_jni_new_direct_buffer((void *)(mg_addr)g_font_views[at].data, (i64)g_font_views[at].e->usize);
}

N(G_tfWeight)
{
    gface *f = tf_of(c->args[0].j);
    c->ret.i = f ? f->weight : 400;
}

/* ----------------------------------------------------------- Gfx: shaders */

/*
 * Android premultiplies a gradient's colours before it goes from one to the next (Shader.cpp's kInterpolateColorsInPremul_Flag,
 * for the linear, the radial and the sweep alike); the shells go between them as they stand and premultiply afterwards
 * (megler.h). The two differ where the alpha changes and the colour with it: white to Color.TRANSPARENT, which is a black
 * of alpha 0, went through grey -- Google Play's rows of apps had a grey bar at either end, over white, where Android shows
 * nothing. The stops are made such that the shells' way comes to Android's: beside a stop of alpha 0 its neighbour's
 * colour, the stop twice at its place where its two neighbours differ; between two others the colour at each eighth.
 */
#define STOPS_BETWEEN 7

static void stops_as_android(gstops *s)
{
    u32 *colors;
    float *positions;
    i32 i, k, n = 0;
    bool same = true;
    for (i = 0; i + 1 < s->count; i++) {
        const u32 a = s->colors[i], b = s->colors[i + 1];
        if (a >> 24 != b >> 24 && ((a ^ b) & 0xFFFFFF)) same = false;
    }
    if (same) return;
    colors = (u32 *)mg_alloc(sizeof(u32) * (size_t)s->count * (STOPS_BETWEEN + 3));
    positions = (float *)mg_alloc(sizeof(float) * (size_t)s->count * (STOPS_BETWEEN + 3));
    for (i = 0; i + 1 < s->count; i++) {
        const u32 a = s->colors[i], b = s->colors[i + 1], aa = a >> 24, ba = b >> 24;
        const float at = s->positions[i], to = s->positions[i + 1];
        const u32 from = aa ? a : b & 0xFFFFFF, end = ba ? b : a & 0xFFFFFF;
        if (!n || colors[n - 1] != from || positions[n - 1] != at) {
            colors[n] = from;
            positions[n++] = at;
        }
        for (k = 1; aa && ba && aa != ba && ((a ^ b) & 0xFFFFFF) && k <= STOPS_BETWEEN; k++) {
            const float t = (float)k / (STOPS_BETWEEN + 1), wa = (1 - t) * (float)aa, wb = t * (float)ba, w = wa + wb;
            u32 c = (u32)(w + 0.5f) << 24;
            int shift;
            for (shift = 0; shift < 24; shift += 8)
                c |= (u32)(((float)((a >> shift) & 255) * wa + (float)((b >> shift) & 255) * wb) / w + 0.5f) << shift;
            colors[n] = c;
            positions[n++] = at + (to - at) * t;
        }
        colors[n] = end;
        positions[n++] = to;
    }
    free(s->colors);
    free(s->positions);
    s->colors = colors;
    s->positions = positions;
    s->count = n;
}

/*
 * A gradient's stops as the shell is promised them: two or more, positions
 * in 0..1 that never go down. The Java passes colours, and positions or
 * null for "evenly"; the original takes positions fewer than the colours as
 * none, and no colours as black.
 */
static void stops_of(mg_jobj *colors, mg_jobj *positions, gstops *out)
{
    const u32 *cs = (const u32 *)elements(colors, 'I', 1);
    i32 n = cs ? (i32)length_of(colors) : 1, i;
    const float *ps = (const float *)elements(positions, 'F', (u32)n);
    out->count = n < 2 ? 2 : n;
    out->colors = (u32 *)mg_alloc(sizeof(u32) * (size_t)out->count);
    out->positions = (float *)mg_alloc(sizeof(float) * (size_t)out->count);
    for (i = 0; i < n; i++) {
        float at = ps ? number(ps[i], 0) : n == 1 ? 0 : (float)i / (float)(n - 1);
        if (at < 0) at = 0;
        if (at > 1) at = 1;
        if (i && at < out->positions[i - 1]) at = out->positions[i - 1];
        out->colors[i] = cs ? cs[i] : 0xFF000000u;
        out->positions[i] = at;
    }
    if (n < 2) {
        out->colors[1] = out->colors[0];
        out->positions[1] = 1;
    }
    stops_as_android(out);
}

static void stops_free(gstops *s)
{
    free(s->colors);
    free(s->positions);
}

/* Shader.TileMode as the Java numbers it: 0 CLAMP (and DECAL), 1 REPEAT, 2 MIRROR. */
static int tile_number(i32 tile) { return tile == 1 || tile == 2 ? (int)tile : MEGLER_GFX_TILE_CLAMP; }

/* (x0, y0, x1, y1, int[] colors, float[] positions, int tile) -> long */
N(G_shLinear)
{
    gstops s;
    void *made;
    gshader *sh;
    int tile = tile_number(c->args[6].i);
    if (!HAS(shader_linear)) return;
    stops_of(c->args[4].l, c->args[5].l, &s);
    GFX(made = G.shader_linear(G.user, c->args[0].f, c->args[1].f, c->args[2].f, c->args[3].f, s.colors, s.positions, s.count, tile));
    sh = sh_new(made);
    if (sh) {
        sh->kind = SH_LINEAR;
        sh->tile = tile;
        sh->pts[0] = c->args[0].f;
        sh->pts[1] = c->args[1].f;
        sh->pts[2] = c->args[2].f;
        sh->pts[3] = c->args[3].f;
        sh->stops = s;
        c->ret.j = handle(sh);
    } else {
        stops_free(&s);
    }
}

/* (cx, cy, r, int[] colors, float[] positions, int tile) -> long */
N(G_shRadial)
{
    gstops s;
    void *made;
    gshader *sh;
    int tile = tile_number(c->args[5].i);
    if (!HAS(shader_radial)) return;
    stops_of(c->args[3].l, c->args[4].l, &s);
    GFX(made = G.shader_radial(G.user, c->args[0].f, c->args[1].f, c->args[2].f, s.colors, s.positions, s.count, tile));
    sh = sh_new(made);
    if (sh) {
        sh->kind = SH_RADIAL;
        sh->tile = tile;
        sh->pts[0] = c->args[0].f;
        sh->pts[1] = c->args[1].f;
        sh->pts[2] = c->args[2].f;
        sh->stops = s;
        c->ret.j = handle(sh);
    } else {
        stops_free(&s);
    }
}

/* (cx, cy, int[] colors, float[] positions) -> long */
N(G_shSweep)
{
    gstops s;
    void *made;
    gshader *sh;
    if (!HAS(shader_sweep)) return;
    stops_of(c->args[2].l, c->args[3].l, &s);
    GFX(made = G.shader_sweep(G.user, c->args[0].f, c->args[1].f, s.colors, s.positions, s.count));
    sh = sh_new(made);
    if (sh) {
        sh->kind = SH_SWEEP;
        sh->tile = MEGLER_GFX_TILE_CLAMP;
        sh->pts[0] = c->args[0].f;
        sh->pts[1] = c->args[1].f;
        sh->stops = s;
        c->ret.j = handle(sh);
    } else {
        stops_free(&s);
    }
}

/* (long bm, int tile) -> long: the bitmap as it is now. The Java passes the x tile mode for both directions. */
N(G_shBitmap)
{
    gbitmap *b = bm_of(c->args[0].j);
    megler_gfx_image image;
    void *made;
    gshader *sh;
    int tile = tile_number(c->args[1].i);
    if (!b || !HAS(shader_bitmap)) return;
    bm_settle(b);
    image_of(b, &image);
    GFX(made = G.shader_bitmap(G.user, &image, tile));
    sh = sh_new(made);
    if (sh) {
        sh->kind = SH_BITMAP;
        sh->tile = tile;
        mg_lock_acquire(&g_lock);
        sh->bm = b;
        sh->bm_next = b->shaders;
        b->shaders = sh;
        mg_lock_release(&g_lock);
        c->ret.j = handle(sh);
    }
}

/* (long shader, float[6] or null): Shader.setLocalMatrix. Kept here as well, for the lists that drew with the matrix before. */
N(G_shMatrix)
{
    gshader *s = sh_of(c->args[0].j);
    const float *m = (const float *)elements(c->args[1].l, 'F', 6);
    int i;
    if (!s || !HAS(shader_matrix)) return;
    for (i = 0; m && i < 6; i++)
        if (!isfinite(m[i])) return;
    s->has_m = m != NULL;
    if (m) memcpy(s->m, m, sizeof(s->m));
    GFX(G.shader_matrix(G.user, s->host, m));
}

N(G_shFree)
{
    gshader *s = sh_of(c->args[0].j);
    if (s) sh_release(s);
}

/* -------------------------------------------------- Gfx: RuntimeShader's AGSL */

/*
 * A RuntimeShader's program, run here on the processor (mg_agsl.c): the framework's RuntimeShader keeps one, gives it its
 * uniforms and inputs at each draw, and has it rendered into a bitmap over what the paint covers, which it then fills with
 * as a bitmap shader. A handle is an mg_agsl; 0 where the program is not understood (said once a program, with why).
 */
static u32 g_agsl_refused[32];
static i32 g_agsl_nrefused;

static u32 agsl_hash(const char *s)
{
    u32 h = 2166136261u;
    for (; *s; s++) h = (h ^ (u8)*s) * 16777619u;
    return h;
}

static mg_agsl *rs_of(i64 h) { return (mg_agsl *)pointer(h); }

/* (String sksl) -> long */
N(G_rsNew)
{
    const char *src = c->args[0].l ? mg_dvm_string_utf8(c->args[0].l) : NULL;
    char err[200];
    mg_agsl *s;
    if (!src) return;
    s = mg_agsl_new(src, err, sizeof(err));
    if (!s) {
        u32 h = agsl_hash(src);
        bool said = false;
        i32 i;
        char first[64];
        size_t n = 0;
        const char *at = src;
        mg_lock_acquire(&g_lock);
        for (i = 0; i < g_agsl_nrefused; i++)
            if (g_agsl_refused[i] == h) said = true;
        if (!said && g_agsl_nrefused < (i32)(sizeof(g_agsl_refused) / sizeof(g_agsl_refused[0]))) g_agsl_refused[g_agsl_nrefused++] = h;
        mg_lock_release(&g_lock);
        if (!said) {
            while (*at == ' ' || *at == '\n' || *at == '\r' || *at == '\t') at++;
            while (at[n] && at[n] != '\n' && n < sizeof(first) - 1) n++;
            memcpy(first, at, n);
            first[n] = 0;
            mg_warn("gfx: a RuntimeShader's AGSL program is not run here (%s); it begins \"%s\": a paint with it fills with what it holds "
                    "that can be drawn, else nothing", err, first);
        }
        return;
    }
    c->ret.j = handle(s);
}

N(G_rsFree) { mg_agsl_free(rs_of(c->args[0].j)); }

/* (long rs, String name) -> int: mg_agsl_kind's */
N(G_rsKind)
{
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    c->ret.i = rs_of(c->args[0].j) && name ? mg_agsl_kind(rs_of(c->args[0].j), name) : 0;
}

/* (long rs, String name, float[] values) -> boolean */
N(G_rsFloats)
{
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    const float *v = (const float *)elements(c->args[2].l, 'F', 0);
    c->ret.z = rs_of(c->args[0].j) && name && v && mg_agsl_set_floats(rs_of(c->args[0].j), name, v, (int)length_of(c->args[2].l));
}

/* (long rs, String name, int[] values) -> boolean */
N(G_rsInts)
{
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    const i32 *v = (const i32 *)elements(c->args[2].l, 'I', 0);
    c->ret.z = rs_of(c->args[0].j) && name && v && mg_agsl_set_ints(rs_of(c->args[0].j), name, v, (int)length_of(c->args[2].l));
}

/* (long rs, String name, int argb) -> boolean */
N(G_rsColor)
{
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    c->ret.z = rs_of(c->args[0].j) && name && mg_agsl_set_color(rs_of(c->args[0].j), name, (u32)c->args[2].i);
}

/* A local matrix's inverse as the Java passes it: float[6], or null for none. */
static const float *rs_inverse(mg_jobj *a)
{
    const float *m = (const float *)elements(a, 'F', 6);
    int i;
    for (i = 0; m && i < 6; i++)
        if (!isfinite(m[i])) return NULL;
    return m;
}

/* (long rs, String name, long bm, int tileX, int tileY, boolean filter, float[] inverse) -> boolean: a BitmapShader input */
N(G_rsChildBitmap)
{
    mg_agsl *s = rs_of(c->args[0].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    gbitmap *b = bm_of(c->args[2].j);
    if (!s || !name) return;
    if (!b || b->rgba_locks) {
        c->ret.z = mg_agsl_child_none(s, name);
        return;
    }
    bm_settle(b);
    c->ret.z = mg_agsl_child_image(s, name, (const u32 *)(const void *)b->px, b->w, b->h, b->stride, b->id, b->version, c->args[3].i,
                                   c->args[4].i, c->args[5].z != 0, rs_inverse(c->args[6].l));
}

/* (long rs, String name, long child, float[] inverse) -> boolean: another RuntimeShader as the input (0: none) */
N(G_rsChildShader)
{
    mg_agsl *s = rs_of(c->args[0].j), *child = rs_of(c->args[2].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    if (!s || !name) return;
    c->ret.z = child ? mg_agsl_child_shader(s, name, child, rs_inverse(c->args[3].l)) : mg_agsl_child_none(s, name);
}

/* (long rs) -> long: changes whenever what it would render does */
N(G_rsSerial) { c->ret.j = rs_of(c->args[0].j) ? (i64)mg_agsl_serial(rs_of(c->args[0].j)) : 0; }

/* (long rs, long bm, float[6] m) -> boolean: the program run for every pixel of the bitmap, the pixel (x, y)'s centre at
   (m0 (x + 0.5) + m1 (y + 0.5) + m2, m3 (x + 0.5) + m4 (y + 0.5) + m5) in its coordinates */
N(G_rsRender)
{
    mg_agsl *s = rs_of(c->args[0].j);
    gbitmap *b = bm_of(c->args[1].j);
    const float *m = (const float *)elements(c->args[2].l, 'F', 6);
    if (!s || !b || !m) return;
    bm_settle(b);
    c->ret.z = mg_agsl_render(s, (u32 *)(void *)b->px, b->w, b->h, b->stride, m);
    bm_changed(b);
}

static void rs_pixels(void *data, uint32_t *out, int count, const float *m) { mg_agsl_render((mg_agsl *)data, (u32 *)out, count, 1, count * 4, m); }
static void rs_done(void *data) { mg_agsl_free((mg_agsl *)data); }

/* (long rs) -> long: the program as a shader of the shell's, run by the graphics processor with its uniforms as they are now (megler_gfx_host.shader_program); 0: it is run here. */
N(G_rsProgram)
{
    mg_agsl *s = rs_of(c->args[0].j), *own;
    mg_agsl_uniform u[48];
    megler_gfx_uniform of[48];
    megler_gfx_program p;
    void *made;
    int i, n;
    if (!s || !HAS(shader_program) || (n = mg_agsl_uniforms(s, u, 48)) < 0 || !mg_agsl_source(s) || !(own = mg_agsl_copy(s))) return;
    for (i = 0; i < n; i++) {
        of[i].name = u[i].name;
        of[i].values = u[i].values;
        of[i].rows = u[i].rows;
        of[i].columns = u[i].columns;
        of[i].count = u[i].count;
        of[i].whole = u[i].whole;
    }
    p.source = mg_agsl_source(s);
    p.uniforms = of;
    p.count = n;
    p.pixels = rs_pixels;
    p.done = rs_done;
    p.data = own;
    GFX(made = G.shader_program(G.user, &p));
    if (made) c->ret.j = handle(sh_new(made));
    else mg_agsl_free(own);
}

/* ----------------------------------------------------- Gfx: RenderEffects */

/*
 * (int kind, float[3] or null, int[] paint or null, long list, long in, long in2) -> long: a RenderEffect's half here, one of FX_*
 * with what the kind takes (geffect); the list and the effects it is made of are held. An effect made of effects too deep is the
 * one it is made of.
 */
N(G_fxNew)
{
    const float *f = (const float *)elements(c->args[1].l, 'F', 3);
    const i32 *paint = (const i32 *)elements(c->args[2].l, 'I', P_COUNT);
    gdlist *l = dl_of(c->args[3].j);
    geffect *in = fx_of(c->args[4].j), *in2 = fx_of(c->args[5].j), *e;
    i32 kind = c->args[0].i, deep = 1, i;
    if (kind < FX_BLUR || kind > FX_CHAIN || kind == FX_PROGRAM || (kind == FX_LIST && !l) || (kind == FX_CHAIN && (!in || !in2)) ||
        ((kind == FX_PAINT || kind == FX_BLEND) && !paint))
        return;
    if (in) deep = in->deep + 1;
    if (in2 && in2->deep >= deep) deep = in2->deep + 1;
    if (deep > FX_DEPTH) {
        mg_note_once("gfx: RenderEffects made of each other more than %d deep: what is beyond is left out", FX_DEPTH);
        c->ret.j = handle(fx_ref(in ? in : in2));
        return;
    }
    e = (geffect *)mg_alloc(sizeof(*e));
    e->magic = FX_MAGIC;
    e->refs = 1;
    e->kind = kind;
    e->deep = deep;
    for (i = 0; f && i < 3; i++) e->f[i] = number(f[i], 0);
    if (paint) {
        const bool matrix = paint[P_CFMODE] == CF_MATRIX;
        memcpy(e->paint, paint, sizeof(i32) * (matrix && length_of(c->args[2].l) >= P_COUNT_MATRIX ? P_COUNT_MATRIX : P_COUNT));
        if (matrix && length_of(c->args[2].l) < P_COUNT_MATRIX) e->paint[P_CFMODE] = -1;
    }
    if (l) dl_ref(l);
    e->list = l;
    e->in = fx_ref(in);
    e->in2 = fx_ref(in2);
    c->ret.j = handle(e);
}

/* (long rs, String input or null) -> long: a RuntimeShader as an effect, as its uniforms and inputs are now; 0 where the program has no such input. */
N(G_fxProgram)
{
    mg_agsl *s = rs_of(c->args[0].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    geffect *e;
    size_t n;
    if (!s || (name && mg_agsl_kind(s, name) != MG_AGSL_SHADER)) return;
    s = mg_agsl_copy(s);
    if (!s) return;
    e = (geffect *)mg_alloc(sizeof(*e));
    e->magic = FX_MAGIC;
    e->refs = 1;
    e->kind = FX_PROGRAM;
    e->deep = 1;
    e->rs = s;
    if (name) {
        n = strlen(name) + 1;
        e->child = (char *)mg_alloc(n);
        memcpy(e->child, name, n);
    }
    c->ret.j = handle(e);
}

/* (long effect): the Java's RenderEffect is gone. The effect stays while a node or another effect has it. */
N(G_fxFree) { fx_unref(fx_of(c->args[0].j)); }

float mg_java_gfx_effect_fewer(int64_t node) { return rn_of(node) ? rn_of(node)->fx_fewer : 0; }

/* (long node, long effect or 0): RenderNode.setRenderEffect, handed over with the node's properties (rnSet). */
N(G_rnEffect)
{
    gnode *n = rn_of(c->args[0].j);
    geffect *e = fx_ref(fx_of(c->args[1].j)), *old;
    if (!n) {
        fx_unref(e);
        return;
    }
    mg_lock_acquire(&g_lock);
    old = n->fx;
    n->fx = e;
    if (old != e) n->ver++;
    mg_lock_release(&g_lock);
    fx_unref(old);
}

/* ----------------------------------------------------- Gfx: custom meshes */

/* (bounds[4] is first in gmesh_shot so op_local can read it without the rest of the definition above.) */
struct gmesh_shot {
    float bounds[4];
    i32 refs;
    mg_agsl_mesh *mesh;
};

typedef struct gmesh_spec {
    u32 magic;
    mg_agsl_mesh_spec *sp;
} gmesh_spec;

typedef struct gmesh {
    u32 magic;
    mg_agsl_mesh *mesh;
    float bounds[4];
    u64 shot_serial;
    gmesh_shot *shot;
} gmesh;

static mg_lock g_mesh_run = MG_LOCK_NAMED("a Mesh's AGSL program");

static gmesh_spec *ms_of(i64 h)
{
    gmesh_spec *s = (gmesh_spec *)pointer(h);
    return s && s->magic == MS_MAGIC ? s : NULL;
}

static gmesh *mesh_of(i64 h)
{
    gmesh *m = (gmesh *)pointer(h);
    return m && m->magic == MH_MAGIC ? m : NULL;
}

static void mshot_unref(gmesh_shot *s)
{
    bool last;
    if (!s) return;
    mg_lock_acquire(&g_lock);
    last = --s->refs == 0;
    mg_lock_release(&g_lock);
    if (last) {
        mg_agsl_mesh_free(s->mesh);
        free(s);
    }
}

static gmesh_shot *mesh_snapshot(gmesh *m)
{
    gmesh_shot *s;
    u64 ser;
    mg_lock_acquire(&g_lock);
    ser = mg_agsl_mesh_serial(m->mesh);
    if (!m->shot || m->shot_serial != ser) {
        mg_agsl_mesh *copy = mg_agsl_mesh_copy(m->mesh);
        if (!copy) {
            mg_lock_release(&g_lock);
            return NULL;
        }
        if (m->shot && --m->shot->refs == 0) {
            mg_agsl_mesh_free(m->shot->mesh);
            free(m->shot);
        }
        s = (gmesh_shot *)mg_alloc(sizeof(*s));
        memcpy(s->bounds, m->bounds, sizeof(s->bounds));
        s->refs = 1;
        s->mesh = copy;
        m->shot = s;
        m->shot_serial = ser;
    }
    s = m->shot;
    s->refs++;
    mg_lock_release(&g_lock);
    return s;
}

typedef struct gshot_sampler {
    const gshot *s;
    bool has_inv;
    float inv[6];
} gshot_sampler;

static int mesh_tile_coord(int i, int n, int mode)
{
    if (i >= 0 && i < n) return i;
    if (mode == MEGLER_GFX_TILE_REPEAT) {
        i %= n;
        return i < 0 ? i + n : i;
    }
    if (mode == MEGLER_GFX_TILE_MIRROR) {
        int p = 2 * n;
        i %= p;
        if (i < 0) i += p;
        return i < n ? i : p - 1 - i;
    }
    return i < 0 ? 0 : n - 1;
}

static void mesh_stops_sample(const gstops *st, float t, int tile, float *rgba)
{
    int i;
    u32 c0, c1;
    float p0, p1, f, a0, r0, g0, b0, a1, r1, g1, b1;
    if (!st || st->count <= 0 || !isfinite(t)) {
        rgba[0] = rgba[1] = rgba[2] = rgba[3] = 0;
        return;
    }
    if (tile == MEGLER_GFX_TILE_REPEAT) {
        t = t - floorf(t);
    } else if (tile == MEGLER_GFX_TILE_MIRROR) {
        t = t - 2.0f * floorf(t * 0.5f);
        if (t > 1.0f) t = 2.0f - t;
    } else {
        t = clamp01(t);
    }
    if (t <= st->positions[0]) {
        c0 = c1 = premultiplied(st->colors[0]);
        f = 0;
    } else if (t >= st->positions[st->count - 1]) {
        c0 = c1 = premultiplied(st->colors[st->count - 1]);
        f = 0;
    } else {
        for (i = 0; i + 1 < st->count - 1 && t > st->positions[i + 1]; i++) {}
        p0 = st->positions[i];
        p1 = st->positions[i + 1];
        c0 = premultiplied(st->colors[i]);
        c1 = premultiplied(st->colors[i + 1]);
        f = p1 > p0 ? (t - p0) / (p1 - p0) : 1.0f;
    }
    a0 = (float)(c0 >> 24) * (1.0f / 255.0f);
    r0 = (float)((c0 >> 16) & 255) * (1.0f / 255.0f);
    g0 = (float)((c0 >> 8) & 255) * (1.0f / 255.0f);
    b0 = (float)(c0 & 255) * (1.0f / 255.0f);
    if (f <= 0.0f) {
        rgba[0] = r0; rgba[1] = g0; rgba[2] = b0; rgba[3] = a0;
        return;
    }
    a1 = (float)(c1 >> 24) * (1.0f / 255.0f);
    r1 = (float)((c1 >> 16) & 255) * (1.0f / 255.0f);
    g1 = (float)((c1 >> 8) & 255) * (1.0f / 255.0f);
    b1 = (float)(c1 & 255) * (1.0f / 255.0f);
    rgba[0] = r0 + (r1 - r0) * f;
    rgba[1] = g0 + (g1 - g0) * f;
    rgba[2] = b0 + (b1 - b0) * f;
    rgba[3] = a0 + (a1 - a0) * f;
}

static void mesh_sample_gshot(void *user, float x, float y, float *rgba)
{
    const gshot_sampler *ctx = (const gshot_sampler *)user;
    const gshader *sh = ctx->s ? ctx->s->sh : NULL;
    if (!sh || !isfinite(x) || !isfinite(y)) {
        rgba[0] = rgba[1] = rgba[2] = rgba[3] = 0;
        return;
    }
    if (ctx->has_inv) {
        float nx = ctx->inv[0] * x + ctx->inv[1] * y + ctx->inv[2];
        y = ctx->inv[3] * x + ctx->inv[4] * y + ctx->inv[5];
        x = nx;
    }
    if (sh->kind == SH_LINEAR) {
        float dx = sh->pts[2] - sh->pts[0], dy = sh->pts[3] - sh->pts[1], len2 = dx * dx + dy * dy;
        float t = len2 > 1e-12f ? ((x - sh->pts[0]) * dx + (y - sh->pts[1]) * dy) / len2 : 1.0f;
        mesh_stops_sample(&sh->stops, t, sh->tile, rgba);
    } else if (sh->kind == SH_RADIAL) {
        float dx = x - sh->pts[0], dy = y - sh->pts[1];
        float t = sh->pts[2] > 1e-6f ? sqrtf(dx * dx + dy * dy) / sh->pts[2] : 1.0f;
        mesh_stops_sample(&sh->stops, t, sh->tile, rgba);
    } else if (sh->kind == SH_SWEEP) {
        float t = atan2f(y - sh->pts[1], x - sh->pts[0]) * (1.0f / 6.283185307f);
        if (t < 0.0f) t += 1.0f;
        mesh_stops_sample(&sh->stops, t, MEGLER_GFX_TILE_CLAMP, rgba);
    } else if (sh->kind == SH_BITMAP && sh->bm && !sh->bm->rgba_locks && sh->bm->w > 0 && sh->bm->h > 0) {
        const gbitmap *b = sh->bm;
        float fx = floorf(x - 0.5f), fy = floorf(y - 0.5f), wx = (x - 0.5f) - fx, wy = (y - 0.5f) - fy;
        int ix = (int)fx, iy = (int)fy, sx, sy, c;
        float q[4][4];
        for (sy = 0; sy < 2; sy++)
            for (sx = 0; sx < 2; sx++) {
                int tx = mesh_tile_coord(ix + sx, b->w, sh->tile), ty_c = mesh_tile_coord(iy + sy, b->h, sh->tile);
                u32 v = bm_row(b, ty_c)[tx];
                int k = sy * 2 + sx;
                q[k][0] = (float)((v >> 16) & 255) * (1.0f / 255.0f);
                q[k][1] = (float)((v >> 8) & 255) * (1.0f / 255.0f);
                q[k][2] = (float)(v & 255) * (1.0f / 255.0f);
                q[k][3] = (float)(v >> 24) * (1.0f / 255.0f);
            }
        for (c = 0; c < 4; c++)
            rgba[c] = (q[0][c] * (1.0f - wx) + q[1][c] * wx) * (1.0f - wy) + (q[2][c] * (1.0f - wx) + q[3][c] * wx) * wy;
    } else {
        rgba[0] = rgba[1] = rgba[2] = rgba[3] = 0;
    }
}

static u32 mesh_post_filter(void *user, u32 premul_px)
{
    const gpaint *p = (const gpaint *)user;
    u32 c = unpremultiplied(premul_px);
    if (p->p.filter_matrix) c = matrixed(p->p.filter_matrix, c);
    else if (p->p.filter_mode >= 0) c = filtered(p->filter_full >= 0 ? p->filter_full : p->p.filter_mode, p->p.filter_color, c);
    return premultiplied(c);
}

static bool mesh_blend_needs_cov(int blend)
{
    return blend == MEGLER_GFX_BLEND_CLEAR || blend == MEGLER_GFX_BLEND_SRC || blend == MEGLER_GFX_BLEND_SRC_IN ||
           blend == MEGLER_GFX_BLEND_DST_IN || blend == MEGLER_GFX_BLEND_SRC_OUT || blend == MEGLER_GFX_BLEND_DST_ATOP ||
           blend == MEGLER_GFX_BLEND_MODULATE;
}

static MG_NOINLINE void draw_mesh_impl(gcanvas *v, mg_agsl_mesh *mesh, const float *bounds, int mesh_blend, const gpaint *p,
                                       const gshot *s, gbitmap *bm, int tile_x, int tile_y, bool filter,
                                       mg_agsl *paint_rs, const float *inv)
{
    const float *M, *clip;
    float sb[4], bbox[4], tbox[4], fwd[6], src[4], dst[4], l, t, r, b, step = 1.0f;
    static const float ident_m[6] = { 1, 0, 0, 0, 1, 0 };
    i32 x0, y0, w, h, d0;
    gbitmap *out;
    u8 *cov = NULL;
    mg_agsl_mesh_paint mp;
    gshot_sampler sctx;
    bool aborted = false, ok;
    if (!v || !mesh || cv_state(v)->empty || p->p.blend == MEGLER_GFX_BLEND_DST) return;
    M = cv_state(v)->m;
    clip = cv_state(v)->clip;
    rect_sorted(bounds, sb);
    if (!(sb[2] > sb[0]) || !(sb[3] > sb[1])) return;
    matrix_box(M, sb[0], sb[1], sb[2], sb[3], bbox);
    if (!rects_meet(bbox, clip)) return;

    if (bm && !bm->rgba_locks) bm_settle(bm);
    if (s && s->sh && s->sh->kind == SH_BITMAP && s->sh->bm && !s->sh->bm->rgba_locks) bm_settle(s->sh->bm);

    mg_lock_acquire(&g_mesh_run);
    ok = mg_agsl_mesh_box(mesh, M, tbox, &aborted);
    mg_lock_release(&g_mesh_run);
    if (!ok) {
        if (aborted) mg_note_once("gfx: a Mesh's vertex AGSL program ran away (a loop of too many turns): left out");
        return;
    }
    l = tbox[0] > clip[0] ? tbox[0] : clip[0];
    t = tbox[1] > clip[1] ? tbox[1] : clip[1];
    r = tbox[2] < clip[2] ? tbox[2] : clip[2];
    b = tbox[3] < clip[3] ? tbox[3] : clip[3];
    if (!(r > l) || !(b > t)) return;
    while ((double)(r - l) * step * (double)(b - t) * step > (4 << 20) && step > 0.05f) step *= 0.7f;
    x0 = whole(floor((double)l * step)) - (step < 1.0f);
    y0 = whole(floor((double)t * step)) - (step < 1.0f);
    w = whole(ceil((double)r * step)) + (step < 1.0f) - x0;
    h = whole(ceil((double)b * step)) + (step < 1.0f) - y0;
    if (w <= 0 || h <= 0 || (double)w * h > (16 << 20)) return;

    out = bm_new(w, h);
    if (!out) return;
    if (mesh_blend_needs_cov(p->p.blend)) {
        cov = (u8 *)calloc((size_t)w * (size_t)h, 1);
        if (!cov) {
            bm_free(out);
            return;
        }
    }

    fwd[0] = M[0] * step; fwd[1] = M[1] * step; fwd[2] = M[2] * step - (float)x0;
    fwd[3] = M[3] * step; fwd[4] = M[4] * step; fwd[5] = M[5] * step - (float)y0;
    memset(&mp, 0, sizeof(mp));
    mp.alpha = (float)(p->p.color >> 24) * (1.0f / 255.0f);
    mp.blend_fn = mg_gfx_blend_pixel;
    mp.blend_mode = blend_known(mesh_blend);
    if (p->p.filter_mode >= 0 || p->p.filter_matrix) {
        mp.post_fn = mesh_post_filter;
        mp.post_user = (void *)(uintptr_t)p;
    }
    if (paint_rs) {
        mp.kind = MG_AGSL_PAINT_AGSL;
        mp.agsl = paint_rs;
        mp.inv = inv;
    } else if (bm && !bm->rgba_locks) {
        mp.kind = MG_AGSL_PAINT_IMAGE;
        mp.px = (const u32 *)(const void *)bm->px;
        mp.w = bm->w;
        mp.h = bm->h;
        mp.stride = bm->stride;
        mp.tile_x = tile_x;
        mp.tile_y = tile_y;
        mp.filter = filter;
        mp.inv = inv;
    } else if (s && s->sh) {
        memset(&sctx, 0, sizeof(sctx));
        sctx.s = s;
        if (s->has_m && matrix_invert(s->m, sctx.inv)) sctx.has_inv = true;
        mp.kind = MG_AGSL_PAINT_CALLBACK;
        mp.sample = mesh_sample_gshot;
        mp.sample_user = &sctx;
    } else {
        mp.kind = MG_AGSL_PAINT_SOLID;
        mp.color = p->undrawable ? 0 : p->p.color;
    }

    mg_lock_acquire(&g_mesh_run);
    ok = mg_agsl_mesh_render(mesh, (u32 *)(void *)out->px, cov, w, h, out->stride, fwd, &mp);
    mg_lock_release(&g_mesh_run);
    if (!ok) {
        mg_note_once("gfx: a Mesh's fragment AGSL program ran away (a loop of too many turns, or inputs nested too deep): left out");
        free(cov);
        bm_free(out);
        return;
    }
    bm_changed(out);

    src[0] = src[1] = 0;
    src[2] = (float)w;
    src[3] = (float)h;
    dst[0] = (float)x0 / step;
    dst[1] = (float)y0 / step;
    dst[2] = (float)(x0 + w) / step;
    dst[3] = (float)(y0 + h) / step;

    d0 = v->depth;
    cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    cv_matrix(v, ident_m, true, NULL);
    if (!cov) {
        gpaint blit;
        paint_unpack(NULL, 0, &blit);
        blit.p.blend = p->p.blend;
        blit.p.flags = step < 1.0f ? MEGLER_GFX_FILTER_BITMAP : 0;
        draw_bitmap(v, out, src, dst, &blit, NULL);
    } else if (p->p.blend == MEGLER_GFX_BLEND_CLEAR || p->p.blend == MEGLER_GFX_BLEND_SRC) {
        gbitmap *mask = bm_new(w, h);
        if (mask) {
            i32 mx, my;
            gpaint erase_p, put_p;
            for (my = 0; my < h; my++) {
                u32 *mrow = bm_row(mask, my);
                const u8 *crow = cov + (size_t)my * (size_t)w;
                for (mx = 0; mx < w; mx++) mrow[mx] = crow[mx] ? 0xFFFFFFFFu : 0u;
            }
            bm_changed(mask);
            paint_unpack(NULL, 0, &erase_p);
            erase_p.p.blend = MEGLER_GFX_BLEND_DST_OUT;
            erase_p.p.flags = step < 1.0f ? MEGLER_GFX_FILTER_BITMAP : 0;
            draw_bitmap(v, mask, src, dst, &erase_p, NULL);
            bm_free(mask);
            if (p->p.blend == MEGLER_GFX_BLEND_SRC) {
                paint_unpack(NULL, 0, &put_p);
                put_p.p.blend = MEGLER_GFX_BLEND_SRC_OVER;
                put_p.p.flags = step < 1.0f ? MEGLER_GFX_FILTER_BITMAP : 0;
                draw_bitmap(v, out, src, dst, &put_p, NULL);
            }
        }
    } else if (v->bm && step == 1.0f) {
        i32 mx, my;
        bm_settle(v->bm);
        for (my = 0; my < h; my++) {
            i32 dy = y0 + my;
            const u32 *srow;
            const u8 *crow;
            u32 *drow;
            if (dy < 0 || dy >= v->bm->h) continue;
            srow = bm_row(out, my);
            crow = cov + (size_t)my * (size_t)w;
            drow = bm_row(v->bm, dy);
            for (mx = 0; mx < w; mx++) {
                i32 dx = x0 + mx;
                float sf[4], df[4], of[4];
                u32 spx, dpx;
                int k;
                if (dx < 0 || dx >= v->bm->w || !crow[mx]) continue;
                spx = srow[mx];
                dpx = drow[dx];
                for (k = 0; k < 4; k++) {
                    sf[k] = (float)((spx >> (24 - 8 * k)) & 255) * (1.0f / 255.0f);
                    df[k] = (float)((dpx >> (24 - 8 * k)) & 255) * (1.0f / 255.0f);
                }
                mg_gfx_blend_pixel(p->p.blend, sf, df, of);
                drow[dx] = ((u32)(clamp01(of[0]) * 255.0f + 0.5f) << 24) |
                           ((u32)(clamp01(of[1]) * 255.0f + 0.5f) << 16) |
                           ((u32)(clamp01(of[2]) * 255.0f + 0.5f) << 8) |
                           (u32)(clamp01(of[3]) * 255.0f + 0.5f);
            }
        }
        bm_changed(v->bm);
    } else {
        gpaint blit;
        paint_unpack(NULL, 0, &blit);
        blit.p.blend = p->p.blend;
        blit.p.flags = step < 1.0f ? MEGLER_GFX_FILTER_BITMAP : 0;
        draw_bitmap(v, out, src, dst, &blit, NULL);
    }
    while (v->depth > d0) cv_restore(v);
    free(cov);
    bm_free(out);
}

static void play_mesh(gcanvas *v, const dl_mesh *o)
{
    gpaint p;
    if (!o->shot) return;
    p = op_paint(&o->h, &o->p);
    if (o->bm) bitmap_drawn(o->bm, o->bm_version);
    draw_mesh_impl(v, o->shot->mesh, o->shot->bounds, o->mesh_blend, &p, &o->s, o->bm, o->tile_x, o->tile_y,
                   o->filter != 0, o->paint_rs, o->has_inv ? o->inv : NULL);
}

/* (int[] attrs, String[] attrNames, int stride, int[] varyTypes, String[] varyNames, String vs, String fs, int alphaType) -> long */
N(G_msNew)
{
    mg_jobj *ja = c->args[0].l, *jan = c->args[1].l, *jv = c->args[3].l, *jvn = c->args[4].l;
    const char *vs = c->args[5].l ? mg_dvm_string_utf8(c->args[5].l) : NULL;
    const char *fs = c->args[6].l ? mg_dvm_string_utf8(c->args[6].l) : NULL;
    i32 na, nv, i;
    const i32 *ad, *vd;
    mg_agsl_attr attrs[16];
    mg_agsl_varying varys[16];
    mg_agsl_mesh_spec *sp;
    gmesh_spec *ms;
    char err[240];
    if (!ja || !jan || !jv || !jvn || jan->kind != MG_J_OBJ_ARRAY || jvn->kind != MG_J_OBJ_ARRAY || !vs || !fs) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "null MeshSpecification parameter");
        return;
    }
    na = (i32)jan->u.oarr.len;
    nv = (i32)jvn->u.oarr.len;
    if (na < 1 || na > 8 || (i32)length_of(ja) != na * 2) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "attribute count must be 1..8");
        return;
    }
    if (nv < 0 || nv > 6 || (i32)length_of(jv) != nv) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "varying count must be 0..6");
        return;
    }
    ad = (const i32 *)elements(ja, 'I', (u32)(na * 2));
    vd = nv > 0 ? (const i32 *)elements(jv, 'I', (u32)nv) : NULL;
    if (!ad || (nv > 0 && !vd)) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "invalid attribute or varying array");
        return;
    }
    for (i = 0; i < na; i++) {
        attrs[i].type = ad[i * 2];
        attrs[i].offset = ad[i * 2 + 1];
        attrs[i].name = jan->u.oarr.v[i] ? mg_dvm_string_utf8(jan->u.oarr.v[i]) : NULL;
    }
    for (i = 0; i < nv; i++) {
        varys[i].type = vd[i];
        varys[i].name = jvn->u.oarr.v[i] ? mg_dvm_string_utf8(jvn->u.oarr.v[i]) : NULL;
    }
    sp = mg_agsl_mesh_spec_new(attrs, na, c->args[2].i, varys, nv, vs, fs, c->args[7].i, err, sizeof(err));
    if (!sp) {
        mg_dvm_throw("java/lang/IllegalArgumentException", err[0] ? err : "invalid MeshSpecification");
        return;
    }
    ms = (gmesh_spec *)mg_alloc(sizeof(*ms));
    ms->magic = MS_MAGIC;
    ms->sp = sp;
    c->ret.j = handle(ms);
}

N(G_msFree)
{
    gmesh_spec *ms = ms_of(c->args[0].j);
    if (!ms) return;
    ms->magic = 0;
    mg_agsl_mesh_spec_unref(ms->sp);
    free(ms);
}

/* (long ms, int mode, byte[] verts, int vcount, short[] indices, float[4] bounds) -> long */
N(G_meshNew)
{
    gmesh_spec *ms = ms_of(c->args[0].j);
    mg_jobj *jverts = c->args[2].l, *jidx = c->args[4].l;
    const float *bounds = (const float *)elements(c->args[5].l, 'F', 4);
    u32 vbytes = length_of(jverts), icount = length_of(jidx);
    const void *verts = vbytes > 0 ? elements(jverts, 'B', vbytes) : NULL;
    const u16 *indices = jidx ? (icount > 0 ? (const u16 *)elements(jidx, 'S', icount) : (const u16 *)"") : NULL;
    mg_agsl_mesh *am;
    gmesh *m;
    char err[240];
    int i;
    if (!ms || !bounds) {
        mg_dvm_throw("java/lang/IllegalArgumentException", "invalid MeshSpecification or bounds");
        return;
    }
    for (i = 0; i < 4; i++)
        if (!isfinite(bounds[i])) {
            mg_dvm_throw("java/lang/IllegalArgumentException", "non-finite mesh bounds");
            return;
        }
    am = mg_agsl_mesh_new(ms->sp, c->args[1].i, verts, (size_t)vbytes, c->args[3].i,
                          jidx ? indices : NULL, jidx ? (int)icount : 0, err, sizeof(err));
    if (!am) {
        mg_dvm_throw("java/lang/IllegalArgumentException", err[0] ? err : "invalid Mesh");
        return;
    }
    m = (gmesh *)mg_alloc(sizeof(*m));
    m->magic = MH_MAGIC;
    m->mesh = am;
    memcpy(m->bounds, bounds, sizeof(m->bounds));
    c->ret.j = handle(m);
}

N(G_meshFree)
{
    gmesh *m = mesh_of(c->args[0].j);
    gmesh_shot *shot;
    if (!m) return;
    mg_lock_acquire(&g_lock);
    m->magic = 0;
    shot = m->shot;
    m->shot = NULL;
    mg_lock_release(&g_lock);
    mshot_unref(shot);
    mg_agsl_mesh_free(m->mesh);
    free(m);
}

static void mesh_drop_shot_locked(gmesh *m)
{
    if (m->shot && m->shot_serial != mg_agsl_mesh_serial(m->mesh)) {
        gmesh_shot *old = m->shot;
        m->shot = NULL;
        if (--old->refs == 0) {
            mg_agsl_mesh_free(old->mesh);
            free(old);
        }
    }
}

/* (long mesh, String name, float[] values) -> boolean */
N(G_meshFloats)
{
    gmesh *m = mesh_of(c->args[0].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    u32 n = length_of(c->args[2].l);
    const float *v = n > 0 ? (const float *)elements(c->args[2].l, 'F', n) : NULL;
    bool ok = false;
    if (!m || !name || !v) return;
    mg_lock_acquire(&g_lock);
    mg_lock_acquire(&g_mesh_run);
    ok = mg_agsl_mesh_set_floats(m->mesh, name, v, (int)n);
    mg_lock_release(&g_mesh_run);
    if (ok) mesh_drop_shot_locked(m);
    mg_lock_release(&g_lock);
    c->ret.z = ok;
}

/* (long mesh, String name, int[] values) -> boolean */
N(G_meshInts)
{
    gmesh *m = mesh_of(c->args[0].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    u32 n = length_of(c->args[2].l);
    const i32 *v = n > 0 ? (const i32 *)elements(c->args[2].l, 'I', n) : NULL;
    bool ok = false;
    if (!m || !name || !v) return;
    mg_lock_acquire(&g_lock);
    mg_lock_acquire(&g_mesh_run);
    ok = mg_agsl_mesh_set_ints(m->mesh, name, v, (int)n);
    mg_lock_release(&g_mesh_run);
    if (ok) mesh_drop_shot_locked(m);
    mg_lock_release(&g_lock);
    c->ret.z = ok;
}

/* (long mesh, String name, int argb) -> boolean */
N(G_meshColor)
{
    gmesh *m = mesh_of(c->args[0].j);
    const char *name = c->args[1].l ? mg_dvm_string_utf8(c->args[1].l) : NULL;
    bool ok = false;
    if (!m || !name) return;
    mg_lock_acquire(&g_lock);
    mg_lock_acquire(&g_mesh_run);
    ok = mg_agsl_mesh_set_color(m->mesh, name, (u32)c->args[2].i);
    mg_lock_release(&g_mesh_run);
    if (ok) mesh_drop_shot_locked(m);
    mg_lock_release(&g_lock);
    c->ret.z = ok;
}

/* (long cv, long mesh, int blendMode, int[] paint, long shader, long shaderBm, int tileX, int tileY, boolean filter, long shaderRs, float[] shaderInv) */
N(G_cvDrawMesh)
{
    gcanvas *v = cv_of(c->args[0].j);
    gmesh *m = mesh_of(c->args[1].j);
    int mesh_blend = blend_known(c->args[2].i);
    gpaint p;
    gshader *sh = sh_of(c->args[4].j);
    gbitmap *bm = bm_of(c->args[5].j);
    int tile_x = c->args[6].i, tile_y = c->args[7].i;
    bool filter = c->args[8].z != 0;
    mg_agsl *rs = rs_of(c->args[9].j);
    const float *inv = rs_inverse(c->args[10].l);
    float own[6];
    bool held = false;
    if (!v || !m) return;
    paint_of(c->args[3].l, &p);
    if (p.p.blend == MEGLER_GFX_BLEND_DST) return;
    /* A shader of the picture of a program, or of several shaders: its bitmap, held while it is drawn, as a BitmapShader's comes from the Java. */
    if (!bm && sh && sh->kind == SH_BITMAP) {
        mg_lock_acquire(&g_lock);
        bm = sh->bm;
        if (bm) bm->refs++;
        mg_lock_release(&g_lock);
        held = bm != NULL;
        tile_x = tile_y = sh->tile;
        filter = true;
        if (held && sh->has_m && matrix_invert(sh->m, own)) inv = own;
        sh = NULL;
    }
    if (v->rec) {
        gmesh_shot *shot = mesh_snapshot(m);
        dl_mesh *o;
        if (!shot) {
            if (held) bm_unref(bm);
            return;
        }
        o = (dl_mesh *)dl_put_paint(v->rec, DL_MESH, sizeof(*o), 0, p.p.filter_matrix);
        o->shot = shot;
        o->mesh_blend = mesh_blend;
        op_paint_keep(&o->p, &p);
        shot_of(sh, &o->s);
        if (bm) {
            bm_ref(bm);
            o->bm = bm;
            o->bm_version = bm->version;
            o->tile_x = tile_x;
            o->tile_y = tile_y;
            o->filter = filter ? 1 : 0;
        }
        if (rs) o->paint_rs = mg_agsl_copy(rs);
        if (inv) {
            o->has_inv = 1;
            memcpy(o->inv, inv, sizeof(o->inv));
        }
        if (held) bm_unref(bm);
        return;
    }
    {
        gshot s;
        memset(&s, 0, sizeof(s));
        if (sh) {
            s.sh = sh;
            s.has_m = sh->has_m;
            memcpy(s.m, sh->m, sizeof(s.m));
        }
        draw_mesh_impl(v, m->mesh, m->bounds, mesh_blend, &p, &s, bm, tile_x, tile_y, filter, rs, inv);
        if (held) bm_unref(bm);
    }
}

/* ------------------------------------------------------------- Gfx: paths */

/* (float[] path, int n, float[4] out): Path.computeBounds. Zeros for a path with nothing in it. */
N(G_pathBounds)
{
    float *out = (float *)elements(c->args[2].l, 'F', 4);
    gpath p;
    gbox o;
    if (!out || !path_of(c->args[0].l, c->args[1].i, &p)) return;
    path_bounds(&p, &o);
    out[0] = o.l;
    out[1] = o.t;
    out[2] = o.r;
    out[3] = o.b;
    path_free(&p);
}

/* (float[] path, int n) -> float[]: the path as it is drawn, for Path.getPathIterator: verbs MEGLER_GFX_PATH_*, each with its
   numbers after it, the arcs, ovals and round rectangles in cubics and everything through the transforms after it. */
N(G_pathSegments)
{
    mg_jobj *array;
    gpath p;
    if (!path_of(c->args[0].l, c->args[1].i, &p)) return;
    array = mg_dvm_new_array("[F", p.n);
    if (array && p.n) memcpy(array->u.arr.data, p.v, sizeof(float) * (size_t)p.n);
    c->ret.l = array;
    path_free(&p);
}

/* (float[] path, int n, int fill, float x, float y) -> boolean: whether the point is inside the path as it would be filled */
N(G_pathContains)
{
    gpath p;
    ghit h;
    if (!path_of(c->args[0].l, c->args[1].i, &p)) return;
    memset(&h, 0, sizeof(h));
    h.x = c->args[3].f;
    h.y = c->args[4].f;
    path_edges(&p, true, hit_edge, &h);
    c->ret.z = (c->args[2].i & MEGLER_GFX_EVEN_ODD) ? (h.crossings & 1) != 0 : h.winding != 0;
    if (c->args[2].i & FILL_INVERSE) c->ret.z = !c->ret.z;
    path_free(&p);
}

/*
 * (float[] path, int n, float[2] out) -> float: PathMeasure's length. As in
 * the original it is the length of everything in the path, every figure and
 * the closing lines of the closed ones, where Android measures the first
 * figure. out gets the path's first point, which the Java does not read.
 */
N(G_pathLength)
{
    float *out = (float *)elements(c->args[2].l, 'F', 2);
    double length = 0;
    gpath p;
    if (!path_of(c->args[0].l, c->args[1].i, &p)) return;
    path_edges(&p, false, length_edge, &length);
    if (out && p.n >= 3) {
        out[0] = p.v[1];
        out[1] = p.v[2];
    }
    c->ret.f = (float)length;
    path_free(&p);
}

/* ------------------------------------------------------------ Gfx: present */

/* (long bm): the window's views are drawn, in the screen's bitmap; 0 when there is nothing to show. */
/*
 * Gfx.bmDiffer(a, b, box): how many pixels differ between two bitmaps of one size outside the rectangles box[0..3] and
 * box[4..7] (left, top, right, bottom) as they are given, and then the box round them in box[0..3]. For the tests' check of a
 * window drawn in part (megler.ViewRoot): the screen outside the part drawn against the whole drawn again.
 */
N(G_bmDiffer)
{
    gbitmap *a = bm_of(c->args[0].j), *b = bm_of(c->args[1].j);
    i32 *box = (i32 *)elements(c->args[2].l, 'I', 8);
    i32 x, y, n = 0, skip[8] = { 0, 0, 0, 0, 0, 0, 0, 0 };
    c->ret.j = 0;
    if (!a || !b || a->w != b->w || a->h != b->h) {
        c->ret.i = -1;
        return;
    }
    bm_settle(a);
    bm_settle(b);
    if (box) {
        memcpy(skip, box, sizeof(skip));
        box[0] = box[1] = box[2] = box[3] = 0;
    }
    for (y = 0; y < a->h; y++) {
        const u32 *ra = bm_row(a, y), *rb = bm_row(b, y);
        if (!memcmp(ra, rb, (size_t)a->w * 4)) continue;
        for (x = 0; x < a->w; x++) {
            if (ra[x] == rb[x] || (x >= skip[0] && x < skip[2] && y >= skip[1] && y < skip[3]) || (x >= skip[4] && x < skip[6] && y >= skip[5] && y < skip[7]))
                continue;
            if (box) {
                if (n == 0 || x < box[0]) box[0] = x;
                if (n == 0 || y < box[1]) box[1] = y;
                if (n == 0 || x + 1 > box[2]) box[2] = x + 1;
                if (n == 0 || y + 1 > box[3]) box[3] = y + 1;
            }
            n++;
        }
    }
    c->ret.i = n;
}

/* ------------------------------------------------------ Gfx: the render thread */

/*
 * The window's frames drawn onto the screen and shown off the main thread, as Android's RenderThread draws what the UI thread
 * recorded. megler.ViewRoot records a frame -- every window, the part of the screen it changes cleared -- into a list
 * (a recording canvas: views draw their own lists by reference, Canvas.meglerRecordFrame) and hands it over (Gfx.frame); the
 * render thread plays that list onto the screen's canvas, which only it draws on, and shows the screen (present_bitmap, the
 * shell's present), while the main thread goes on to its next frame. One frame is handed over at a time: the main thread
 * waits for the one before to be drawn (Gfx.frameWaitDrawn), and the render thread takes the next once it has shown the
 * one before, which paces the main thread to the screen as its own present did. (It waited for the frame before to be
 * shown, through 0.1.0.877: Facebook's main thread on the HP Elite x3 waited 830 to 870 ms in five seconds, flinging its
 * feed, for presents of 11.6 to 18.4 ms -- Android's UI thread waits for its RenderThread to take the next frame up, not
 * for the graphics processor, which the present waits for.) What the list draws is kept
 * by it (nodes, lists, bitmaps and shaders are counted references), and a node's properties are read under the lock its
 * setter takes (node_play, rnSet). Before, the main thread drew every view's list onto the screen and waited for the shell's
 * present itself: Spotify's spent 26% of its time drawing the lists and 62% presenting, 27 ms a frame, of which its own
 * Java was 10. The flag no-render-thread draws and shows each frame on the main thread, as before.
 */
static mg_lock g_rt_lock = MG_LOCK_NAMED("the render thread's lock");
static mg_cond g_rt_wake = MG_COND_INIT, g_rt_idle = MG_COND_INIT;
static struct {
    i32 started;                       /* 0 not yet, 1 it runs, 2 none: frames are drawn and shown on the main thread */
    bool drawing;                      /* a frame has been handed over and is not drawn yet (list set while it is not taken up) */
    bool showing;                      /* the render thread shows a frame it has drawn */
    gcanvas *cv;                       /* the frame handed over: the screen's canvas and bitmap, the list, the part it changes */
    gbitmap *bm;
    gdlist *list;
    i32 part[4];
    u32 cull;                          /* the frame walk that went through it (frame_show), or 0 */
    u32 frames;                        /* for the log, since `since` */
    u64 play_ns, show_ns, wait_ns, since;
    u64 handed_at;                     /* when the frame was handed over (G_frame) */
    u64 begin_ns;                      /* for the log: from a frame's hand-over to the render thread's taking it up, in all */
    void (MEGLER_CB *between)(void *user);   /* the shell's call to be made on this thread, no frame being drawn (megler_between_frames) */
    void *between_user;
} R;
static void (*g_present_part)(const i32 part[4]);

void mg_java_gfx_set_present_part(void (*fn)(const i32 part[4])) { g_present_part = fn; }

/* The bitmap shown: from the shell's own picture of it where it can, else its memory brought up to date (Gfx.present). */
static void present_bitmap(gbitmap *b)
{
    /*
     * Shown from the shell's own picture of the bitmap where it can (megler_gfx_host.present): when one canvas draws the bitmap
     * and nothing was written into the memory behind it. The canvas is then not flushed, and stays dirty: whatever reads
     * the memory later flushes it first (bm_settle), as it always has.
     */
    static i32 said;
    const char *why = NULL;
    if (g_present.canvas_fn) {
        gcanvas *only;
        void *host = NULL;
        bool shown = false;
        /*
         * The shell's present (its drawing ended, the window's copy, the swap chain's Present) runs without g_lock: it waits for
         * the swap chain 10 to 26 ms a frame on a Lumia 650, and the main thread's recording (cvRecord, rnEnd, cvDrawNode) takes
         * g_lock for every list it makes -- it waited there, 24 to 28 ms a frame, and nothing above 30 frames a second was
         * drawn. Only the render thread draws the screen's canvas, and the main thread lets it go or reads it only after
         * Gfx.frameWait; anything else that would flush or free it waits for the present (bm_wait_presented). The shell keeps
         * its own state under its own locks, and Direct2D's factory is a multithreaded one.
         */
        mg_lock_acquire(&g_lock);
        only = bm_current_canvas(b);
        if (only) {
            host = only->host;
            b->presenting++;
        } else {
            only = b->canvases;
            why = !only ? "no canvas draws it" : (b->rgba_locks || b->form_locks) ? "its memory is locked in Android's order"
                : !only->host ? "its canvas is not the shell's" : only->stale ? "its memory was written behind its canvas"
                : "more than one canvas draws it";
        }
        mg_lock_release(&g_lock);
        if (host) {
            shown = g_present.canvas_fn(g_present.canvas_user, host, b->w, b->h);
            mg_lock_acquire(&g_lock);
            if (--b->presenting == 0) mg_cond_broadcast(&g_presented);
            mg_lock_release(&g_lock);
            if (!shown) why = "the shell would not show its canvas";
        }
        if (shown) {
            /* (A look at what was shown, for a diagnosis, when one is asked for: the memory brought up to date for it.) */
            if (g_present.probe && g_present.probe_due && g_present.probe_due()) {
                bm_settle(b);
                g_present.probe(b->px, b->w, b->h, b->stride);
            }
            return;
        }
    }
    /* (Why, the first times: AIDA64's every frame went through memory on a Lumia 650, 14 ms of read-back each, and the
       log did not say which of the conditions above failed.) */
    if (why && said < 3) {
        said++;
        mg_info("gfx: the window's picture went through memory, %ux%u: %s", (unsigned)b->w, (unsigned)b->h, why);
    }
    bm_settle(b);
    g_present.fn(g_present.user, b->px, b->w, b->h, b->stride);
}

/* The frame drawn: what frame_show does before it shows the screen. The time it took. */
static u64 frame_draw(gcanvas *v, gdlist *l, const i32 part[4], u32 cull)
{
    u64 t0 = mg_time_monotonic_ns();
    i32 d0 = v->depth;
    cv_save(v, NULL, false, 255, MEGLER_GFX_BLEND_SRC_OVER, NULL);
    if (part[2] > 0) {
        cv_clip_rect(v, (float)part[0], (float)part[1], (float)part[2], (float)part[3], MEGLER_GFX_CLIP_INTERSECT);
        draw_color(v, 0, MEGLER_GFX_BLEND_CLEAR);
    }
    t_cull_v = cull ? v : NULL;
    t_cull_no = cull;
    t_in_frame = true;
    list_play(v, l, 0);
    t_in_frame = false;
    t_cull_v = NULL;
    while (v->depth > d0) cv_restore(v);
    dl_unref(l);
    return mg_time_monotonic_ns() - t0;
}

/* The screen shown, once its frame is drawn (frame_draw), unless part[2] is -1; counted for the render thread's line. */
static void frame_present(gbitmap *b, const i32 part[4], u64 draw_ns)
{
    const u64 t1 = mg_time_monotonic_ns();
    if (part[2] != -1) {
        if (g_present_part) g_present_part(part);
        if (g_present.fn) present_bitmap(b);
    }
    mg_lock_acquire(&g_rt_lock);
    R.frames++;
    R.play_ns += draw_ns;
    R.show_ns += mg_time_monotonic_ns() - t1;
    mg_lock_release(&g_rt_lock);
}

/*
 * A frame drawn onto the screen's canvas and shown (not when part[2] is -1), on the calling thread; the list is let go. A
 * frame of part of the screen (part[2] above 0) is drawn clipped to the part, cleared first; with `cull` the number of the
 * frame walk that went through it (G_damage), whose boxes leave out the nodes that draw nowhere in the part (node_play).
 */
static void frame_show(gcanvas *v, gbitmap *b, gdlist *l, const i32 part[4], u32 cull)
{
    frame_present(b, part, frame_draw(v, l, part, cull));
}

static MG_HOSTCB void rt_main(void *arg)
{
    (void)arg;
    /*
     * At Android's priority for a render thread: hwui's RenderThread runs at PRIORITY_DISPLAY, and ActivityManager raises the
     * top app's render thread with its UI thread (TOP_APP_PRIORITY_BOOST) -- above an app's ordinary threads, here above
     * normal (mg_thread_set_priority 1, the level an app's thread at nice -4 to -15 has). At normal it waited behind the
     * app's own: Facebook puts its layout and feed threads above normal, and on the HP Elite x3 (0.1.0.877) its render
     * thread took 11.6 to 18.4 ms to show each frame and the main thread waited 830 to 870 ms in five seconds for it,
     * flinging the feed at 13 to 25 frames a second, though the render thread's own work was not half of a frame's time.
     */
    mg_thread_set_priority(NULL, 1);
    mg_lock_acquire(&g_rt_lock);
    for (;;) {
        gcanvas *v;
        gbitmap *b;
        gdlist *l;
        i32 part[4];
        u32 cull;
        u64 now, drawn;
        while (!R.list && !R.between) mg_cond_wait(&g_rt_wake, &g_rt_lock);
        if (R.between) {
            void (MEGLER_CB *const fn)(void *user) = R.between;
            void *const user = R.between_user;
            R.between = NULL;
            mg_lock_release(&g_rt_lock);
            fn(user);
            mg_lock_acquire(&g_rt_lock);
            continue;
        }
        now = mg_time_monotonic_ns();
        if (now > R.handed_at) R.begin_ns += now - R.handed_at;
        v = R.cv;
        b = R.bm;
        l = R.list;
        memcpy(part, R.part, sizeof(part));
        cull = R.cull;
        R.list = NULL;
        mg_lock_release(&g_rt_lock);
        drawn = frame_draw(v, l, part, cull);
        /* Drawn: the main thread may hand over the next frame while this one is shown (rt_wait_for). */
        mg_lock_acquire(&g_rt_lock);
        R.drawing = false;
        R.showing = true;
        mg_cond_broadcast(&g_rt_idle);
        mg_lock_release(&g_rt_lock);
        frame_present(b, part, drawn);
        mg_lock_acquire(&g_rt_lock);
        R.showing = false;
        if (!R.list) {
            R.cv = NULL;
            R.bm = NULL;
        }
        mg_cond_broadcast(&g_rt_idle);
        now = mg_time_monotonic_ns();
        if (!R.since) R.since = now;
        if (now - R.since >= 5000000000ull && R.frames) {
            /* (And how long a frame handed over waited for the render thread to take it up: the present before it, the thread's turn on a core.) */
            mg_info("gfx: the render thread, %.1f s: %u frames drawn and shown off the main thread, %.1f ms drawing the lists and %.1f ms showing each, "
                    "%.1f ms from its hand-over to its drawing begun; "
                    "the main thread waited %.1f ms in all for the frame before to be drawn (or shown, where it read the screen); %.1f nodes a frame left out, drawing nowhere in the part drawn; "
                    "%d bitmaps drawn since the start whose pixels were written after the frame was recorded",
                    (double)(now - R.since) / 1e9, (unsigned)R.frames, (double)R.play_ns / 1e6 / R.frames, (double)R.show_ns / 1e6 / R.frames,
                    (double)R.begin_ns / 1e6 / R.frames, (double)R.wait_ns / 1e6, (double)g_culled / R.frames, (int)g_rewritten);
            g_culled = 0;
            R.frames = 0;
            R.play_ns = R.show_ns = R.wait_ns = R.begin_ns = 0;
            R.since = now;
        }
    }
}

/* Whether frames go to the render thread, which is started the first time. */
static bool rt_on(void)
{
    if (R.started) return R.started == 1;
    mg_lock_acquire(&g_rt_lock);
    if (!R.started) {
        mg_thread *t = mg_flag("no-render-thread") ? NULL : mg_thread_start(rt_main, NULL, 1u << 20, "RenderThread");
        if (t) mg_thread_detach(t);
        R.started = t ? 1 : 2;
        mg_info("gfx: %s", t ? "the window's frames are drawn and shown by a render thread of their own, off the main thread"
                             : "the window's frames are drawn and shown on the main thread (the flag no-render-thread, or no thread)");
    }
    mg_lock_release(&g_rt_lock);
    return R.started == 1;
}

/* megler_between_frames. */
bool mg_java_gfx_between(void (MEGLER_CB *fn)(void *user), void *user)
{
    bool ok;
    mg_lock_acquire(&g_rt_lock);
    ok = fn && R.started == 1 && !R.between;
    if (ok) {
        R.between = fn;
        R.between_user = user;
        mg_cond_signal(&g_rt_wake);
    }
    mg_lock_release(&g_rt_lock);
    return ok;
}

/* Until the frame handed over last has been shown; `drawn`: only drawn, its showing perhaps still under way. */
static void rt_wait_for(bool drawn)
{
    u64 t0;
    if (R.started != 1) return;
    t0 = mg_time_monotonic_ns();
    mg_lock_acquire(&g_rt_lock);
    while (R.drawing || (!drawn && R.showing)) {
        /* (Said to the main thread's samples: what this wait is, the graphics processor's pace behind it.) */
        mg_thread_wait_say(R.drawing ? "the render thread's drawing of the frame before" : "the render thread's showing of the frame before");
        mg_cond_wait(&g_rt_idle, &g_rt_lock);
    }
    R.wait_ns += mg_time_monotonic_ns() - t0;
    mg_lock_release(&g_rt_lock);
}

static void rt_wait(void) { rt_wait_for(false); }

void mg_java_gfx_frames_wait(void) { rt_wait(); }

/*
 * (long screen canvas, long screen bitmap, long recording canvas, int left, int top, int right, int bottom): Gfx.frame. What the
 * recording canvas recorded (its recording ended here) drawn onto the screen's canvas and the screen shown, `part` the part of
 * it the frame changes (right 0: all of it; -1: drawn and not shown); by the render thread, once the frame before has been shown.
 * The call returns once the frame before has been drawn.
 */
N(G_frame)
{
    gcanvas *v = cv_of(c->args[0].j), *rec = cv_of(c->args[2].j);
    gbitmap *b = bm_of(c->args[1].j);
    gdlist *l = cv_end_record(rec);
    i32 part[4];
    u32 cull = g_walk_ready;
    u64 t0;
    int i;
    /* (The frame walk's boxes are this frame's: the walk ran on what was recorded, and no other runs until it is drawn.) */
    g_walk_ready = 0;
    for (i = 0; i < 4; i++) part[i] = c->args[3 + i].i;
    if (!v || !b || !l) {
        dl_unref(l);
        return;
    }
    if (!rt_on()) {
        frame_show(v, b, l, part, cull);
        return;
    }
    t0 = mg_time_monotonic_ns();
    mg_lock_acquire(&g_rt_lock);
    while (R.drawing) {
        mg_thread_wait_say("the render thread's drawing of the frame before");
        mg_cond_wait(&g_rt_idle, &g_rt_lock);
    }
    R.wait_ns += mg_time_monotonic_ns() - t0;
    R.cv = v;
    R.bm = b;
    R.list = l;
    memcpy(R.part, part, sizeof(part));
    R.cull = cull;
    R.drawing = true;
    R.handed_at = mg_time_monotonic_ns();
    mg_cond_signal(&g_rt_wake);
    mg_lock_release(&g_rt_lock);
}

/* Gfx.frameWait(): until the frame handed over last has been shown (before the screen's bitmap is let go of, or read). */
N(G_frameWait)
{
    (void)c;
    rt_wait();
}

/*
 * Gfx.frameWaitDrawn(): until the frame handed over last has been drawn, its showing perhaps still under way -- before the
 * main thread gives the nodes the next frame's properties and walks them (megler.ViewRoot.handOver), which the render thread
 * reads only while it draws.
 */
N(G_frameWaitDrawn)
{
    (void)c;
    rt_wait_for(true);
}

/* Gfx.frameDrawing(): whether the render thread is still drawing the frame handed over last -- asked, not waited for. */
N(G_frameDrawing)
{
    bool drawing;
    if (R.started != 1) {
        c->ret.z = 0;
        return;
    }
    mg_lock_acquire(&g_rt_lock);
    drawing = R.drawing;
    mg_lock_release(&g_rt_lock);
    c->ret.z = drawing;
}

/* (long bm): the bitmap shown as it is, on the calling thread, after any frame handed to the render thread; 0: nothing to show. */
N(G_present)
{
    gbitmap *b = bm_of(c->args[0].j);
    if (!g_present.fn) return;
    rt_wait();
    if (!b) {
        g_present.fn(g_present.user, NULL, 0, 0, 0);
        return;
    }
    present_bitmap(b);
}

static const mg_jhle k_gfx[] = {
    { "megler/Gfx", "bmNew", "(II)J", G_bmNew },
    { "megler/Gfx", "bmFree", "(J)V", G_bmFree },
    { "megler/Gfx", "bmErase", "(JI)V", G_bmErase },
    { "megler/Gfx", "bmEraseMemory", "(JI)V", G_bmEraseMemory },
    { "megler/Gfx", "bmDiffer", NULL, G_bmDiffer },
    { "megler/Gfx", "bmGetPixel", "(JII)I", G_bmGetPixel },
    { "megler/Gfx", "bmSetPixel", "(JIII)V", G_bmSetPixel },
    { "megler/Gfx", "bmPixels", "(J[IIIIIIIZ)V", G_bmPixels },
    { "megler/Gfx", "bmRaw", "(JJZ)V", G_bmRaw },
    { "megler/Gfx", "bmOpaque", "(J)V", G_bmOpaque },
    { "megler/Gfx", "bmAddress", "(J)J", G_bmAddress },
    { "megler/Gfx", "bmDecode", "([BIII[IZ)J", G_bmDecode },
    { "megler/Gfx", "bmAlpha", "([BI)Z", G_bmAlpha },
    { "megler/Gfx", "bmDecodePart", "([BII[I)J", G_bmDecodePart },
    { "megler/Pdf", "open", "([B[B[I)J", Pdf_open },
    { "megler/Pdf", "size", "(JI[F)Z", Pdf_page },
    { "megler/Pdf", "draw", "(JI[FJ)Z", Pdf_draw },
    { "megler/Pdf", "shut", "(J)V", Pdf_close },
    { "megler/Gfx", "bmCompress", "(JII)[B", G_bmCompress },
    { "megler/Gfx", "bmCopy", "(JIIII[FZ)J", G_bmCopy },
    { "megler/Gfx", "cvNew", "(J)J", G_cvNew },
    { "megler/Gfx", "cvFree", "(J)V", G_cvFree },
    { "megler/Gfx", "cvSave", "(J)I", G_cvSave },
    { "megler/Gfx", "cvSaveLayer", "(JFFFFI)I", G_cvSaveLayer },
    { "megler/Gfx", "cvSaveLayerBlur", "(JFFFFIFFZ)I", G_cvSaveLayerBlur },
    { "megler/Gfx", "cvSaveLayerMode", "(JFFFFII)I", G_cvSaveLayerMode },
    { "megler/Gfx", "cvSaveLayerPaint", "(JFFFF[I)I", G_cvSaveLayerPaint },
    { "megler/Gfx", "cvRestore", "(J)V", G_cvRestore },
    { "megler/Gfx", "cvRestoreTo", "(JI)V", G_cvRestoreTo },
    { "megler/Gfx", "cvSaveCount", "(J)I", G_cvSaveCount },
    { "megler/Gfx", "cvMatrix", "(J[FZ)V", G_cvMatrix },
    { "megler/Gfx", "cvGetMatrix", "(J[F)V", G_cvGetMatrix },
    { "megler/Gfx", "cvClipRect", "(JFFFFI)Z", G_cvClipRect },
    { "megler/Gfx", "cvClipPath", "(J[FIII)Z", G_cvClipPath },
    { "megler/Gfx", "cvClipBounds", "(J[I)Z", G_cvClipBounds },
    { "megler/Gfx", "cvDrawColor", "(JII)V", G_cvDrawColor },
    { "megler/Gfx", "cvDrawRect", "(JFFFF[IJ)V", G_cvDrawRect },
    { "megler/Gfx", "cvDrawRRect", "(JFFFFFF[IJ)V", G_cvDrawRRect },
    { "megler/Gfx", "cvDrawOval", "(JFFFF[IJ)V", G_cvDrawOval },
    { "megler/Gfx", "cvDrawArc", "(JFFFFFFZ[IJ)V", G_cvDrawArc },
    { "megler/Gfx", "cvDrawPath", "(J[FII[IJ)V", G_cvDrawPath },
    { "megler/Gfx", "cvDrawLines", "(J[FII[IJZ)V", G_cvDrawLines },
    { "megler/Gfx", "cvDrawBitmap", "(JJFFFFFFFF[I)V", G_cvDrawBitmap },
    { "megler/Gfx", "cvDrawBitmapM", "(JJ[F[I)V", G_cvDrawBitmapM },
    { "megler/Gfx", "cvDrawTexture", "(JIFFFFI)V", G_cvDrawTexture },
    { "megler/Gfx", "textureGone", "(I)V", G_textureGone },
    { "megler/Gfx", "cvDrawText", "(JLjava/lang/String;IIFF[IJJ)V", G_cvDrawText },
    { "megler/Gfx", "txMeasure", "(Ljava/lang/String;II[IJ)F", G_txMeasure },
    { "megler/Gfx", "txMissing", "(Ljava/lang/String;II[IJ)I", G_txMissing },
    { "megler/Gfx", "txMetrics", "([IJ[F)F", G_txMetrics },
    { "megler/Gfx", "txBounds", "(Ljava/lang/String;II[IJ[I)V", G_txBounds },
    { "megler/Gfx", "txBreak", "(Ljava/lang/String;IIF[IJZ)I", G_txBreak },
    { "megler/Gfx", "txWidths", "(Ljava/lang/String;II[IJ[F)V", G_txWidths },
    { "megler/Gfx", "txPath", "(Ljava/lang/String;IIFF[IJ)[F", G_txPath },
    { "megler/Gfx", "tfCreate", "(Ljava/lang/String;I)J", G_tfCreate },
    { "megler/Gfx", "tfDefault", "()J", G_tfDefault },
    { "megler/Gfx", "tfDerive", "(JII)J", G_tfDerive },
    { "megler/Gfx", "tfAt", "([BI[I[F)[B", G_tfAt },
    { "megler/Gfx", "tfFromData", "([B)J", G_tfFromData },
    { "megler/Gfx", "tfFromApk", NULL, G_tfFromApk },
    { "megler/Gfx", "fontOfApk", NULL, G_fontOfApk },
    { "megler/Gfx", "tfFromFile", "(Ljava/lang/String;)J", G_tfFromFile },
    { "megler/Gfx", "tfWeight", "(J)I", G_tfWeight },
    { "megler/Gfx", "shLinear", "(FFFF[I[FI)J", G_shLinear },
    { "megler/Gfx", "shRadial", "(FFF[I[FI)J", G_shRadial },
    { "megler/Gfx", "shSweep", "(FF[I[F)J", G_shSweep },
    { "megler/Gfx", "shBitmap", "(JI)J", G_shBitmap },
    { "megler/Gfx", "shMatrix", "(J[F)V", G_shMatrix },
    { "megler/Gfx", "shFree", "(J)V", G_shFree },
    { "megler/Gfx", "rsNew", "(Ljava/lang/String;)J", G_rsNew },
    { "megler/Gfx", "rsFree", "(J)V", G_rsFree },
    { "megler/Gfx", "rsKind", "(JLjava/lang/String;)I", G_rsKind },
    { "megler/Gfx", "rsFloats", "(JLjava/lang/String;[F)Z", G_rsFloats },
    { "megler/Gfx", "rsInts", "(JLjava/lang/String;[I)Z", G_rsInts },
    { "megler/Gfx", "rsColor", "(JLjava/lang/String;I)Z", G_rsColor },
    { "megler/Gfx", "rsChildBitmap", "(JLjava/lang/String;JIIZ[F)Z", G_rsChildBitmap },
    { "megler/Gfx", "rsChildShader", "(JLjava/lang/String;J[F)Z", G_rsChildShader },
    { "megler/Gfx", "rsSerial", "(J)J", G_rsSerial },
    { "megler/Gfx", "rsRender", "(JJ[F)Z", G_rsRender },
    { "megler/Gfx", "rsProgram", "(J)J", G_rsProgram },
    { "megler/Gfx", "msNew", "([I[Ljava/lang/String;I[I[Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)J", G_msNew },
    { "megler/Gfx", "msFree", "(J)V", G_msFree },
    { "megler/Gfx", "meshNew", "(JI[BI[S[F)J", G_meshNew },
    { "megler/Gfx", "meshFree", "(J)V", G_meshFree },
    { "megler/Gfx", "meshFloats", "(JLjava/lang/String;[F)Z", G_meshFloats },
    { "megler/Gfx", "meshInts", "(JLjava/lang/String;[I)Z", G_meshInts },
    { "megler/Gfx", "meshColor", "(JLjava/lang/String;I)Z", G_meshColor },
    { "megler/Gfx", "cvDrawMesh", "(JJI[IJJIIZJ[F)V", G_cvDrawMesh },
    { "megler/Gfx", "pathBounds", "([FI[F)V", G_pathBounds },
    { "megler/Gfx", "pathSegments", "([FI)[F", G_pathSegments },
    { "megler/Gfx", "pathContains", "([FIIFF)Z", G_pathContains },
    { "megler/Gfx", "pathLength", "([FI[F)F", G_pathLength },
    { "megler/Gfx", "present", "(J)V", G_present },
    { "megler/Gfx", "frame", "(JJJIIII)V", G_frame },
    { "megler/Gfx", "frameWait", "()V", G_frameWait },
    { "megler/Gfx", "frameWaitDrawn", "()V", G_frameWaitDrawn },
    { "megler/Gfx", "frameDrawing", "()Z", G_frameDrawing },
    { "megler/Gfx", "cvRecord", "(II)J", G_cvRecord },
    { "megler/Gfx", "cvEndRecord", "(J)J", G_cvEndRecord },
    { "megler/Gfx", "cvDrawNode", "(JJ)V", G_cvDrawNode },
    { "megler/Gfx", "cvDrawShadow", "(JJFFFFFF)V", G_cvDrawShadow },
    { "megler/Gfx", "cvShadows", "(JZ)V", G_cvShadows },
    { "megler/Gfx", "light", "(FFFF)V", G_light },
    { "megler/Gfx", "cvDrawList", "(JJ)V", G_cvDrawList },
    { "megler/Gfx", "dlFree", "(J)V", G_dlFree },
    { "megler/Gfx", "rnNew", "()J", G_rnNew },
    { "megler/Gfx", "rnFree", "(J)V", G_rnFree },
    { "megler/Gfx", "rnEnd", "(JJ)V", G_rnEnd },
    { "megler/Gfx", "rnDiscard", "(J)V", G_rnDiscard },
    { "megler/Gfx", "rnSet", "(J[F[I[F[I)V", G_rnSet },
    { "megler/Gfx", "rnShadow", "(JFFII)V", G_rnShadow },
    { "megler/Gfx", "rnDefer", "(JZ)V", G_rnDefer },
    { "megler/Gfx", "rnEffect", "(JJ)V", G_rnEffect },
    { "megler/Gfx", "fxNew", "(I[F[IJJJ)J", G_fxNew },
    { "megler/Gfx", "fxProgram", "(JLjava/lang/String;)J", G_fxProgram },
    { "megler/Gfx", "fxFree", "(J)V", G_fxFree },
    { "megler/Gfx", "damage", "(JII[IZZ)Z", G_damage },
    { "megler/Gfx", "rnBytes", "(J)J", G_rnBytes },
    { NULL, NULL, NULL, NULL },
};

/* --------------------------------------------------------- for the driver */

const mg_jhle *mg_java_gfx_natives(void) { return k_gfx; }

void mg_java_gfx_set_host(const megler_gfx_host *host)
{
    masks_drop();
    if (host) G = *host;
    else memset(&G, 0, sizeof(G));
}

u64 mg_java_gfx_host_ns(void) { return t_host_ns; }

void mg_java_gfx_list_stats(uint64_t *bytes, uint32_t *lists, uint32_t *nodes)
{
    mg_lock_acquire(&g_lock);
    if (bytes) *bytes = g_dl_bytes;
    if (lists) *lists = g_dl_count;
    if (nodes) *nodes = g_rn_count;
    mg_lock_release(&g_lock);
}

void mg_java_gfx_set_present(void (*fn)(void *user, const void *pixels, int width, int height, int stride), void *user)
{
    g_present.fn = fn;
    g_present.user = user;
}

void mg_java_gfx_set_present_canvas(bool (*fn)(void *user, void *canvas, int width, int height), void *user)
{
    g_present.canvas_fn = fn;
    g_present.canvas_user = user;
}

void mg_java_gfx_set_present_probe(bool (*due)(void), void (*probe)(const void *pixels, int width, int height, int stride))
{
    g_present.probe_due = due;
    g_present.probe = probe;
}

uint32_t mg_java_gfx_blurs_made(void) { return B.made; }

void mg_java_gfx_stats(uint64_t *bitmap_bytes, uint32_t *bitmaps)
{
    mg_lock_acquire(&g_lock);
    if (bitmap_bytes) *bitmap_bytes = g_bytes;
    if (bitmaps) *bitmaps = g_count;
    mg_lock_release(&g_lock);
}

static void info_of(const gbitmap *b, mg_java_gfx_bitmap *out)
{
    if (!out) return;
    out->pixels = b->px;
    out->width = b->w;
    out->height = b->h;
    out->stride = b->stride;
}

bool mg_java_gfx_bitmap_info(i64 bm, mg_java_gfx_bitmap *out)
{
    gbitmap *b = bm_of(bm);
    if (!b) return false;
    bm_settle(b);
    info_of(b, out);
    return true;
}

void mg_java_gfx_bitmap_changed(i64 bm)
{
    gbitmap *b = bm_of(bm);
    if (b) bm_changed(b);
}

bool mg_java_gfx_lock_rgba(i64 bm, mg_java_gfx_bitmap *out)
{
    gbitmap *b = bm_of(bm);
    bool first;
    if (!b) return false;
    bm_settle(b);
    mg_lock_acquire(&g_lock);
    first = b->rgba_locks++ == 0;
    mg_lock_release(&g_lock);
    if (first) swap_red_blue(b->px, b->px, (size_t)b->w * (size_t)b->h, false);
    info_of(b, out);
    return true;
}

/* A pixel of the memory in RGB_565's two bytes, and such two bytes as a pixel. */
static u32 pixel_565(u32 p) { return (p >> 8 & 0xF800u) | (p >> 5 & 0x07E0u) | (p >> 3 & 0x001Fu); }
static u32 pixel_of_565(u32 v)
{
    const u32 r = v >> 11 & 31, g = v >> 5 & 63, b = v & 31;
    return 0xFF000000u | (r << 3 | r >> 2) << 16 | (g << 2 | g >> 4) << 8 | (b << 3 | b >> 2);
}

/*
 * The memory they are given in stays the bitmap's until the bitmap goes, at one address, as a bitmap's pixels do on Android: a library that keeps the address of its
 * first lock and writes there after it has let go of it writes into nobody else's.
 */
bool mg_java_gfx_lock_form(i64 bm, int bytes, mg_java_gfx_bitmap *out)
{
    gbitmap *b = bm_of(bm);
    u8 *made = NULL;
    size_t size;
    bool locked, first;
    i32 x, y;
    if (!b || (bytes != 1 && bytes != 2)) return false;
    bm_settle(b);
    size = (size_t)b->w * (size_t)b->h * (size_t)bytes;
    mg_lock_acquire(&g_lock);
    first = b->form_locks == 0;
    if (first) {
        /* (Taken out while it is filled anew: the bitmap may have been drawn on since.) */
        made = b->formed;
        b->formed = NULL;
        if (made && b->formed_size != size) {
            free(made);
            made = NULL;
        }
    }
    mg_lock_release(&g_lock);
    if (first) {
        if (!made) made = (u8 *)malloc(size);
        if (!made) return false;
        for (y = 0; y < b->h; y++) {
            const u32 *row = bm_row(b, y);
            u8 *a = made + (size_t)y * (size_t)b->w * (size_t)bytes;
            if (bytes == 1) for (x = 0; x < b->w; x++) a[x] = (u8)(row[x] >> 24);
            else for (x = 0; x < b->w; x++) ((u16 *)(void *)a)[x] = (u16)pixel_565(row[x]);
        }
    }
    mg_lock_acquire(&g_lock);
    if (!b->formed) {
        b->formed = made;
        b->formed_size = size;
        b->form = bytes;
        made = NULL;
    }
    locked = b->formed && b->form == bytes;
    if (locked) {
        b->form_locks++;
        info_of(b, out);
        if (out) {
            out->pixels = b->formed;
            out->stride = b->w * bytes;
        }
    }
    mg_lock_release(&g_lock);
    free(made);
    return locked;
}

bool mg_java_gfx_unlock_form(i64 bm)
{
    gbitmap *b = bm_of(bm);
    u8 *formed = NULL;
    bool changed = false;
    i32 x, y, bytes = 0;
    if (!b || b->form_locks <= 0) return false;
    mg_lock_acquire(&g_lock);
    if (--b->form_locks == 0) {
        formed = b->formed;
        bytes = b->form;
    }
    mg_lock_release(&g_lock);
    if (!formed) return true;
    /* (Only what native code wrote: a pixel it left alone keeps what the two bytes have no room for.) */
    for (y = 0; y < b->h; y++) {
        u32 *row = bm_row(b, y);
        const u8 *a = formed + (size_t)y * (size_t)b->w * (size_t)bytes;
        for (x = 0; x < b->w; x++) {
            const u32 was = row[x], v = bytes == 1 ? a[x] : ((const u16 *)(const void *)a)[x];
            if (bytes == 1) {
                if (was >> 24 == v) continue;
                row[x] = v << 24;
            } else {
                if (pixel_565(was) == v && was >> 24 == 255) continue;
                row[x] = pixel_565(was) == v ? was | 0xFF000000u : pixel_of_565(v);
            }
            changed = true;
        }
    }
    if (changed) bm_changed(b);
    return true;
}

bool mg_java_gfx_canvas_raster(i64 canvas, mg_java_gfx_raster *out)
{
    gcanvas *v = cv_of(canvas);
    mg_java_gfx_bitmap px;
    gstate *s;
    if (!v || v->rec || !v->bm || !mg_java_gfx_lock_rgba(handle(v->bm), &px)) return false;
    s = cv_state(v);
    out->pixels = px.pixels;
    out->width = px.width;
    out->height = px.height;
    out->stride = px.stride;
    out->matrix[0] = s->m[0]; out->matrix[1] = s->m[1]; out->matrix[2] = s->m[2];
    out->matrix[3] = s->m[3]; out->matrix[4] = s->m[4]; out->matrix[5] = s->m[5];
    out->matrix[6] = out->matrix[7] = 0;
    out->matrix[8] = 1;
    out->empty = s->empty;
    out->clip[0] = s->empty ? 0 : whole(floor(s->clip[0]));
    out->clip[1] = s->empty ? 0 : whole(floor(s->clip[1]));
    out->clip[2] = s->empty ? 0 : whole(ceil(s->clip[2]));
    out->clip[3] = s->empty ? 0 : whole(ceil(s->clip[3]));
    /* (the clip within the bitmap: a box past its edges draws nothing there) */
    if (out->clip[0] < 0) out->clip[0] = 0;
    if (out->clip[1] < 0) out->clip[1] = 0;
    if (out->clip[2] > px.width) out->clip[2] = px.width;
    if (out->clip[3] > px.height) out->clip[3] = px.height;
    return true;
}

void mg_java_gfx_canvas_raster_end(i64 canvas)
{
    gcanvas *v = cv_of(canvas);
    if (v && v->bm) mg_java_gfx_unlock_rgba(handle(v->bm));
}

void mg_java_gfx_unlock_rgba(i64 bm)
{
    gbitmap *b = bm_of(bm);
    bool last;
    if (!b) return;
    mg_lock_acquire(&g_lock);
    last = b->rgba_locks > 0 && --b->rgba_locks == 0;
    mg_lock_release(&g_lock);
    if (!last) return;
    swap_red_blue(b->px, b->px, (size_t)b->w * (size_t)b->h, false);
    bm_changed(b);
}
