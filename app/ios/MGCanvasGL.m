/*
 * The window of a Java app drawn on the graphics processor (MGCanvasGL.h): megler_gfx_host over OpenGL ES 2.0.
 *
 * Until 0.1.0.120 every view was drawn by CoreGraphics into the window's memory, 3 MB of which were then copied and given to
 * Core Animation for each frame: scrolling Play Store on an iPad 2, 26 to 150 ms a frame drawing and 11 to 47 ms showing it.
 *
 * It is Megler for BlackBerry 10's drawing (app/bb10/gpu.c there, which has the measurements behind most of what follows),
 * with iOS's window, text, colours and background. What draws every canvas otherwise is MGGfx.m's host over CoreGraphics
 * (`B` here), and so it does still: a bitmap's canvas, and the window's until its first present. The window's canvas moves to
 * the graphics processor at its first present:
 *
 *   - Its picture is a texture of the canvas's size behind a framebuffer, premultiplied, row 0 the top, kept so by drawing
 *     row 0 at OpenGL's y 0. A frame draws the part it changes onto it; the present draws it over the layer's renderbuffer.
 *   - Drawn by programs: draw_color, filled rectangles, round rectangles and ovals (smoothed at their edges), gradients,
 *     bitmaps (a texture for each id and version), text that is upright and filled with a colour (CoreText's glyphs, their
 *     masks in an atlas of pages), layers (a texture each), and the pictures kept on the graphics processor (texture_frame:
 *     a WebView's page), which need no hole in the window here. A clip that is more than a rectangle is the stencil's.
 *   - Drawings of a kind in a row are one draw (a batch).
 *   - Anything else (a path, an outline, a shadow, a pattern) is CoreGraphics' own drawing on a small canvas of its own,
 *     whole and uncut, and kept as a texture (kept_make): it moves with its view as the list scrolls and is not drawn again.
 *     What is too large for that is drawn into the window's memory, which is this file's scratch, and laid over the picture.
 *
 * The context belongs to the core's render thread, which alone draws the window's canvas. A frame is from its first drawing
 * to its present, and g_frame is held for so long: the main thread takes it to stop the drawing before Megler leaves the
 * front (iOS ends a process that uses OpenGL ES in the background), and to read the picture for a shot. A frame begun while
 * the drawing is held draws nothing and the window is drawn again whole afterwards (megler_redraw).
 *
 * The flag gfx-soft (a file in <data>/flags) leaves the window to CoreGraphics.
 */
#import "MGCanvasGL.h"

#import <OpenGLES/EAGL.h>
#import <OpenGLES/EAGLDrawable.h>
#import <OpenGLES/ES2/gl.h>
#import <OpenGLES/ES2/glext.h>

#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <mach/mach_time.h>
#include <unistd.h>

#import "MGCore.h"
#import "MGEGL.h"
#import "MGGfx.h"

/* ---------------------------------------------------------------------------------------------------------- state */

static megler_gfx_host B;                    /* CoreGraphics' drawing: every canvas not here, and what is not drawn here */

typedef struct gtarget {
    GLuint tex, fbo;
    int stencil;                             /* the stencil attached (g_stencil_no), 0 none */
} gtarget;

typedef struct gstate {
    float m[6];
    int clip[4];                             /* left, top, right, bottom, in pixels within the canvas */
    bool complex;                            /* the clip is more than that rectangle (a path, a cut, a turn): the stencil's */
    int nclips;                              /* the clip operations in force (g_clips[0, nclips)) */
    int layer;                               /* the layer this save opened, -1 none */
    int target;                              /* what is drawn into: 0 the canvas's picture, n the layer n - 1 */
} gstate;

/*
 * A clip that is more than a rectangle of pixels is kept in the stencil: its top bit set where the clip lets a drawing
 * through (the low seven count a path's windings as it is filled). Each such clip (a path, a turned or cut-out rectangle)
 * is an operation of the canvas's: its triangles (a fan of each figure, in OpenGL's coordinates), its fill rule, and
 * whether it intersects or cuts out, with the box of pixels it was made in. The stencil holds the first g_clips_made of
 * them; a restore to fewer has it made again, from nothing, at the next drawing that needs it.
 */
typedef struct clipop {
    float *tri;
    int nverts, fill, op;
    int box[4];
} clipop;
static clipop *g_clips;
static int g_nclips, g_clips_cap, g_clips_made = -1;

/*
 * A paint's colour filter as the programs k_fs_matrix and k_fs_filter take it (filter_of): a colour matrix (its four rows of
 * four and, in 255ths, the numbers added), or a colour put on by a blend mode (the colour, and what it and the texel
 * under it are multiplied by).
 */
enum { FILTER_NONE = 0, FILTER_MATRIX, FILTER_COLOUR };
typedef struct gfilter {
    int kind;
    float v[20];
} gfilter;

typedef struct glayer {
    gtarget t;
    int box[4];
    int alpha, blend;
    long long used;
    gfilter filter;                          /* what its pixels go through as it is put on (save_layer_paint) */
} glayer;

#define MAX_LAYERS 12
#define MAX_DEPTH 256

static bool blend_funcs(int mode, GLenum *s, GLenum *d);

typedef struct gpu_canvas {
    gtarget pic;
    gstate st[MAX_DEPTH];
    int depth;
    glayer layers[MAX_LAYERS];
    int nlayers;
    int lost;                                /* saves past what is kept: nothing is drawn until they are restored */
} gpu_canvas;

typedef struct gcan {
    void *soft;                              /* B's canvas over the memory */
    uint8_t *px;
    int w, h, stride;
    gpu_canvas *g;                           /* non-NULL: on the graphics processor */
    int tries;                               /* how often it was moved there */
} gcan;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static EAGLContext *g_ctx;                   /* the render thread's, of MGEGL.m's sharegroup */
static bool g_failed;                        /* given up for this process */
static gcan *g_window;                       /* the canvas on the graphics processor */

/* The layer the window is shown in, as the main thread last said (MGCanvasLayer), and its storage here. */
static CAEAGLLayer *g_layer;
static int g_layer_no, g_storage_no;         /* raised with every change; the one the storage was made for */
static GLuint g_show_rb, g_show_fbo;
static GLint g_show_w, g_show_h;
static bool g_shown;                         /* the layer has a frame and is what is seen */
static void (*g_on_shown)(BOOL shown);

/* A frame being drawn holds g_frame (frame_begin, frame_end); g_open and g_skip are the render thread's own. */
static pthread_mutex_t g_frame = PTHREAD_MUTEX_INITIALIZER;
static bool g_open, g_skip;
static volatile bool g_held;                 /* Megler is not in front */
static volatile bool g_missed;               /* a frame was not drawn meanwhile */

/* Programs: a colour; a bitmap (the paint's alpha); a tinted bitmap; a glyph; a round shape; a radial gradient; the filters. */
static GLuint g_prog_color, g_prog_tex, g_prog_tint, g_prog_mask, g_prog_round, g_prog_present, g_prog_radial, g_prog_matrix, g_prog_filter;
static GLint g_loc_matrix, g_loc_filter;
#define PATCHES 8
static GLuint g_patch[PATCHES];              /* what B drew, uploaded: a ring, each upload a new texture of its size */
static int g_patch_at;
static GLuint g_stencil;                     /* one stencil of the canvas's size, every target's that needs one */
static int g_stencil_w, g_stencil_h;
static uint8_t *g_rows;                      /* rows packed for an upload or a read */
static size_t g_rows_cap;

/* What was drawn here and what by CoreGraphics for it, said every 10 s. */
static struct {
    unsigned native, patched, kept, kept_made, read_back, layers, bitmaps_made, bitmaps_gone, glyphs_made, frames, draws, skipped;
    double base_ms, show_ms, swap_ms;
} g_said;
static size_t g_bitmap_bytes;                /* of the bitmaps made textures */
static long long g_said_at;

/* Why CoreGraphics drew: a call's name and the reason, counted (said with the 10 s line). */
#define WHYS 24
static struct {
    char what[40];
    unsigned n;
} g_why[WHYS];

static void why(const char *what)
{
    int i;
    for (i = 0; i < WHYS; i++) {
        if (!g_why[i].what[0]) snprintf(g_why[i].what, sizeof(g_why[i].what), "%s", what);
        if (!strcmp(g_why[i].what, what)) {
            g_why[i].n++;
            return;
        }
    }
}

/* (iOS has no clock_gettime before 10.) */
static long long now_us(void)
{
    static mach_timebase_info_data_t tb;
    if (!tb.denom) mach_timebase_info(&tb);
    return (long long)(mach_absolute_time() * tb.numer / tb.denom / 1000);
}

static bool flag(const char *name)
{
    struct stat st;
    return stat([[MGDataFolder() stringByAppendingPathComponent:[NSString stringWithFormat:@"flags/%s", name]] fileSystemRepresentation], &st) == 0;
}

/* ------------------------------------------------------------------------------------------- OpenGL's state, kept */

/*
 * What OpenGL's state is, as this file last set it: each setter calls the driver only when it changes. A sequence that
 * sets the stencil's functions, the colour mask or the attributes itself ends with st_forget().
 */
static struct {
    GLuint fbo, prog, tex;
    int box[4];
    int blend;                               /* 0 none, 1 SRC_OVER, else 2 + a Porter-Duff mode */
    int stencil;                             /* 0 off, 1 the clip's test (the top bit) */
    bool scissor, valid;
} S;

static void st_forget(void)
{
    memset(&S, 0, sizeof(S));
    S.fbo = S.prog = S.tex = ~0u;
    S.blend = S.stencil = -1;
    S.box[0] = S.box[2] = -1;
    S.scissor = false;
    S.valid = true;
}

static void st_fbo(GLuint fbo, int w, int h)
{
    if (!S.valid) st_forget();
    if (S.fbo == fbo) return;
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glViewport(0, 0, w, h);
    S.fbo = fbo;
}

static void st_box(const int *box)
{
    if (!S.scissor) {
        glEnable(GL_SCISSOR_TEST);
        S.scissor = true;
    }
    if (!memcmp(S.box, box, sizeof(S.box))) return;
    glScissor(box[0], box[1], box[2] - box[0], box[3] - box[1]);
    memcpy(S.box, box, sizeof(S.box));
}

static void st_prog(GLuint p)
{
    if (S.prog == p) return;
    glUseProgram(p);
    S.prog = p;
}

static void st_tex(GLuint t)
{
    if (S.tex == t) return;
    glBindTexture(GL_TEXTURE_2D, t);
    S.tex = t;
}

/* OpenGL's blending for a Porter-Duff mode of premultiplied colours; false for the others. */
static bool blend_funcs(int mode, GLenum *s, GLenum *d)
{
    switch (mode) {
    case MEGLER_GFX_BLEND_CLEAR: *s = GL_ZERO; *d = GL_ZERO; break;
    case MEGLER_GFX_BLEND_SRC: *s = GL_ONE; *d = GL_ZERO; break;
    case MEGLER_GFX_BLEND_DST: *s = GL_ZERO; *d = GL_ONE; break;
    case MEGLER_GFX_BLEND_SRC_OVER: *s = GL_ONE; *d = GL_ONE_MINUS_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_DST_OVER: *s = GL_ONE_MINUS_DST_ALPHA; *d = GL_ONE; break;
    case MEGLER_GFX_BLEND_SRC_IN: *s = GL_DST_ALPHA; *d = GL_ZERO; break;
    case MEGLER_GFX_BLEND_DST_IN: *s = GL_ZERO; *d = GL_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_SRC_OUT: *s = GL_ONE_MINUS_DST_ALPHA; *d = GL_ZERO; break;
    case MEGLER_GFX_BLEND_DST_OUT: *s = GL_ZERO; *d = GL_ONE_MINUS_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_SRC_ATOP: *s = GL_DST_ALPHA; *d = GL_ONE_MINUS_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_DST_ATOP: *s = GL_ONE_MINUS_DST_ALPHA; *d = GL_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_XOR: *s = GL_ONE_MINUS_DST_ALPHA; *d = GL_ONE_MINUS_SRC_ALPHA; break;
    case MEGLER_GFX_BLEND_PLUS: *s = GL_ONE; *d = GL_ONE; break;
    case MEGLER_GFX_BLEND_MODULATE: *s = GL_ZERO; *d = GL_SRC_COLOR; break;
    case MEGLER_GFX_BLEND_SCREEN: *s = GL_ONE; *d = GL_ONE_MINUS_SRC_COLOR; break;
    default: return false;
    }
    return true;
}

/* 0 none, 1 SRC_OVER, 2 + mode a Porter-Duff mode's. */
static void st_blend(int b)
{
    GLenum s = GL_ONE, d = GL_ONE_MINUS_SRC_ALPHA;
    if (S.blend == b) return;
    if (b == 0) {
        glDisable(GL_BLEND);
    } else {
        if (S.blend <= 0) glEnable(GL_BLEND);
        if (b >= 2) blend_funcs(b - 2, &s, &d);
        glBlendFunc(s, d);
    }
    S.blend = b;
}

static void st_stencil(int mode)
{
    if (S.stencil == mode) return;
    if (mode == 0) {
        glDisable(GL_STENCIL_TEST);
    } else {
        glEnable(GL_STENCIL_TEST);
        glStencilMask(0x00);
        glStencilFunc(GL_EQUAL, 0x80, 0x80);
        glStencilOp(GL_KEEP, GL_KEEP, GL_KEEP);
    }
    S.stencil = mode;
}

/* ------------------------------------------------------------------------------------------------------- programs */

/* Every vertex: where (OpenGL's), uv, a colour (premultiplied), a shape's four numbers, a scale, and what it is (K_*). */
#define VF 14
enum { A_POS, A_UV, A_COLOR, A_EXTRA, A_SCALE, A_KIND };
enum { K_COLOR = 0, K_BITMAP = 1, K_TINTED = 2, K_GLYPH = 3, K_ROUND = 4, K_RADIAL = 5 };

static const char *k_vs =
    "attribute vec2 a_pos; attribute vec2 a_uv; attribute vec4 a_color; attribute vec4 a_extra; attribute float a_scale;\n"
    "varying vec2 v_uv; varying vec4 v_color; varying vec4 v_extra; varying float v_scale;\n"
    "void main() { v_uv = a_uv; v_color = a_color; v_extra = a_extra; v_scale = a_scale; gl_Position = vec4(a_pos, 0.0, 1.0); }\n";

static const char *k_fs_color = "precision mediump float; varying lowp vec4 v_color;\nvoid main() { gl_FragColor = v_color; }\n";

/* A bitmap (u_tex) by the paint's alpha. */
static const char *k_fs_tex =
    "precision mediump float; varying highp vec2 v_uv; varying lowp vec4 v_color; uniform lowp sampler2D u_tex;\n"
    "void main() { gl_FragColor = texture2D(u_tex, v_uv) * v_color.a; }\n";

/* A tinted one, or a glyph: the colour by the texel's alpha (Android's SRC_IN colour filter; the atlas has only alpha). */
static const char *k_fs_tint =
    "precision mediump float; varying highp vec2 v_uv; varying lowp vec4 v_color; uniform lowp sampler2D u_tex;\n"
    "void main() { gl_FragColor = v_color * texture2D(u_tex, v_uv).a; }\n";

/*
 * A round rectangle or an oval, in its own units from its centre: v_uv the point, v_extra its half size and its corners'
 * radii, v_scale the canvas's pixels to a unit; its edge smoothed over a pixel by the distance to it: in a corner to the
 * ellipse, by its slope there; elsewhere to the nearer side, so that a corner of no radius is a rectangle's.
 */
static const char *k_fs_round =
    "precision highp float; varying vec2 v_uv; varying vec4 v_color; varying vec4 v_extra; varying float v_scale;\n"
    "void main() {\n"
    "  vec2 q = abs(v_uv) - (v_extra.xy - v_extra.zw);\n"
    "  vec2 m = max(q, 0.0) / v_extra.zw;\n"
    "  float k = length(m);\n"
    "  float d = k > 0.0001 ? k * (k - 1.0) / length(m / v_extra.zw) : max(q.x - v_extra.z, q.y - v_extra.w);\n"
    "  gl_FragColor = v_color * clamp(0.5 - d * v_scale, 0.0, 1.0);\n"
    "}\n";

/* A radial gradient: v_uv the point from its centre in radii, its table (u_tex, 256 x 1, clamped) at the distance. */
static const char *k_fs_radial =
    "precision mediump float; varying vec2 v_uv; varying vec4 v_color; uniform sampler2D u_tex;\n"
    "void main() { float t = min(length(v_uv), 1.0); gl_FragColor = texture2D(u_tex, vec2(t * 0.99609375 + 0.001953125, 0.5)) * v_color.a; }\n";

/*
 * A texture by the paint's alpha and then through its colour filter (gfilter). A matrix takes the colours apart from their
 * alpha and gives them back premultiplied, as megler.h has it (THE PAINT). A colour S put on by a mode:
 * S (k.x + k.y Da) + D k.z + S D k.w is every Porter-Duff mode's, and modulate's, screen's and multiply's.
 */
static const char *k_fs_matrix =
    "precision mediump float; varying vec2 v_uv; varying vec4 v_color; uniform sampler2D u_tex; uniform vec4 u_f[5];\n"
    "void main() {\n"
    "  vec4 c = texture2D(u_tex, v_uv) * v_color.a;\n"
    "  if (c.a > 0.00196) c.rgb = min(c.rgb / c.a, 1.0);\n"
    "  vec4 o = clamp(vec4(dot(u_f[0], c), dot(u_f[1], c), dot(u_f[2], c), dot(u_f[3], c)) + u_f[4], 0.0, 1.0);\n"
    "  gl_FragColor = vec4(o.rgb * o.a, o.a);\n"
    "}\n";
static const char *k_fs_filter =
    "precision mediump float; varying vec2 v_uv; varying vec4 v_color; uniform sampler2D u_tex; uniform vec4 u_f[2];\n"
    "void main() {\n"
    "  vec4 d = texture2D(u_tex, v_uv) * v_color.a;\n"
    "  gl_FragColor = clamp(u_f[0] * (u_f[1].x + u_f[1].y * d.a) + d * u_f[1].z + u_f[0] * d * u_f[1].w, 0.0, 1.0);\n"
    "}\n";

/* The window's picture shown, opaque. */
static const char *k_fs_present =
    "precision mediump float; varying highp vec2 v_uv; uniform lowp sampler2D u_tex;\n"
    "void main() { gl_FragColor = vec4(texture2D(u_tex, v_uv).rgb, 1.0); }\n";

static GLuint shader(GLenum kind, const char *src)
{
    GLuint s = glCreateShader(kind);
    GLint ok = 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512] = "";
        glGetShaderInfoLog(s, sizeof(log), NULL, log);
        MGLog(@"gpu: a shader not compiled: %s", log);
        return 0;
    }
    return s;
}

static GLuint program(const char *fs)
{
    static GLuint v;                         /* one for all of them */
    GLuint p, f = shader(GL_FRAGMENT_SHADER, fs);
    GLint ok = 0, loc;
    if (!v) v = shader(GL_VERTEX_SHADER, k_vs);
    if (!v || !f) return 0;
    p = glCreateProgram();
    glAttachShader(p, v);
    glAttachShader(p, f);
    glBindAttribLocation(p, A_POS, "a_pos");
    glBindAttribLocation(p, A_UV, "a_uv");
    glBindAttribLocation(p, A_COLOR, "a_color");
    glBindAttribLocation(p, A_EXTRA, "a_extra");
    glBindAttribLocation(p, A_SCALE, "a_scale");
    glLinkProgram(p);
    glDetachShader(p, f);
    glDeleteShader(f);
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[512] = "";
        glGetProgramInfoLog(p, sizeof(log), NULL, log);
        MGLog(@"gpu: a program not linked: %s", log);
        return 0;
    }
    glUseProgram(p);
    if ((loc = glGetUniformLocation(p, "u_tex")) >= 0) glUniform1i(loc, 0);
    return p;
}

static bool programs_make(void)
{
    g_prog_color = program(k_fs_color);
    g_prog_tex = program(k_fs_tex);
    g_prog_tint = program(k_fs_tint);
    g_prog_mask = g_prog_tint;
    g_prog_round = program(k_fs_round);
    g_prog_present = program(k_fs_present);
    g_prog_radial = program(k_fs_radial);
    g_prog_matrix = program(k_fs_matrix);
    g_prog_filter = program(k_fs_filter);
    if (g_prog_matrix) g_loc_matrix = glGetUniformLocation(g_prog_matrix, "u_f");
    if (g_prog_filter) g_loc_filter = glGetUniformLocation(g_prog_filter, "u_f");
    /* (The driver's compiler keeps 7.6 MB once it has compiled, on an iPad 2; it comes back by itself for the next shader.) */
    glReleaseShaderCompiler();
    return g_prog_color && g_prog_tex && g_prog_tint && g_prog_round && g_prog_present && g_prog_radial && g_prog_matrix && g_prog_filter;
}

/* ------------------------------------------------------------------------------------------------------- batches */

/*
 * Drawings of one kind in a row, into one target, through one clip, with one texture and blending: one glDrawArrays.
 * Each takes room in the batch for its triangles' vertices; anything that sets OpenGL's state itself flushes it first.
 */
static struct {
    GLuint fbo, prog, tex;
    int w, h, blend, stencil;
    int box[4];
} K;
static float *g_bv;
static int g_bn, g_bcap;

static void pages_settle(void);

static void batch_flush(void)
{
    if (!g_bn) return;
    pages_settle();
    st_fbo(K.fbo, K.w, K.h);
    st_box(K.box);
    st_blend(K.blend);
    st_stencil(K.stencil);
    st_prog(K.prog);
    if (K.tex) st_tex(K.tex);
    glVertexAttribPointer(A_POS, 2, GL_FLOAT, GL_FALSE, VF * 4, g_bv);
    glVertexAttribPointer(A_UV, 2, GL_FLOAT, GL_FALSE, VF * 4, g_bv + 2);
    glVertexAttribPointer(A_COLOR, 4, GL_FLOAT, GL_FALSE, VF * 4, g_bv + 4);
    glVertexAttribPointer(A_EXTRA, 4, GL_FLOAT, GL_FALSE, VF * 4, g_bv + 8);
    glVertexAttribPointer(A_SCALE, 1, GL_FLOAT, GL_FALSE, VF * 4, g_bv + 12);
    glEnableVertexAttribArray(A_POS);
    glEnableVertexAttribArray(A_UV);
    glEnableVertexAttribArray(A_COLOR);
    glEnableVertexAttribArray(A_EXTRA);
    glEnableVertexAttribArray(A_SCALE);
    glDrawArrays(GL_TRIANGLES, 0, g_bn);
    g_bn = 0;
    g_said.draws++;
}

/* The kind of the vertices quad_vtx writes next (K_*). */
static float g_kind;

/* One vertex's numbers. */
static float *vtx(float *v, float x, float y, float u, float t, const float *col, const float *ex, float sc)
{
    v[0] = x, v[1] = y, v[2] = u, v[3] = t;
    v[4] = col[0], v[5] = col[1], v[6] = col[2], v[7] = col[3];
    if (ex) v[8] = ex[0], v[9] = ex[1], v[10] = ex[2], v[11] = ex[3];
    else v[8] = v[9] = v[10] = v[11] = 0;
    v[12] = sc;
    v[13] = g_kind;
    return v + VF;
}

/* A quad (corners: top left, top right, bottom left, bottom right; uv likewise) as two triangles into `v`. */
static float *quad_vtx(float *v, const float *pos, const float *uv, const float *col, const float *ex, float sc)
{
    static const int k[6] = { 0, 1, 2, 1, 3, 2 };
    int i;
    for (i = 0; i < 6; i++) v = vtx(v, pos[2 * k[i]], pos[2 * k[i] + 1], uv[2 * k[i]], uv[2 * k[i] + 1], col, ex, sc);
    return v;
}

/* ------------------------------------------------------------------------------------------- drawing, unbatched */

/* The direct drawings' attributes: a colour and the rest as constants, the positions and uv from arrays. */
static void direct_attribs(const float *pos, const float *uv, const float *col)
{
    glVertexAttribPointer(A_POS, 2, GL_FLOAT, GL_FALSE, 0, pos);
    glEnableVertexAttribArray(A_POS);
    glVertexAttribPointer(A_UV, 2, GL_FLOAT, GL_FALSE, 0, uv);
    glEnableVertexAttribArray(A_UV);
    glDisableVertexAttribArray(A_COLOR);
    glDisableVertexAttribArray(A_EXTRA);
    glDisableVertexAttribArray(A_SCALE);
    glVertexAttrib4f(A_COLOR, col[0], col[1], col[2], col[3]);
    glVertexAttrib4f(A_EXTRA, 0, 0, 0, 0);
    glVertexAttrib1f(A_SCALE, 1);
}

/* -------------------------------------------------------------------------------------------------- the window */

/* The context and the programs, made once, on the render thread. */
static bool context_make(void)
{
    int i;
    if (g_ctx) return true;
    g_ctx = MGEGLSharedContext();
    if (!g_ctx || ![EAGLContext setCurrentContext:g_ctx]) {
        MGLog(@"gpu: no context for the window");
        return false;
    }
    if (!programs_make()) return false;
    glGenTextures(PATCHES, g_patch);
    for (i = 0; i < PATCHES; i++) {
        glBindTexture(GL_TEXTURE_2D, g_patch[i]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glActiveTexture(GL_TEXTURE0);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_DITHER);
    st_forget();
    return true;
}

/* The layer's storage, made again where the layer or its size changed (the device turned). */
static bool storage_fit(void)
{
    CAEAGLLayer *layer;
    int no;
    pthread_mutex_lock(&g_lock);
    layer = g_layer;
    no = g_layer_no;
    pthread_mutex_unlock(&g_lock);
    if (!layer) return false;
    if (no == g_storage_no && g_show_fbo) return true;
    if (!g_show_rb) glGenRenderbuffers(1, &g_show_rb);
    if (!g_show_fbo) glGenFramebuffers(1, &g_show_fbo);
    glBindRenderbuffer(GL_RENDERBUFFER, g_show_rb);
    if (![g_ctx renderbufferStorage:GL_RENDERBUFFER fromDrawable:layer]) {
        MGLog(@"gpu: the window's layer gave no storage");
        return false;
    }
    glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH, &g_show_w);
    glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_HEIGHT, &g_show_h);
    glBindFramebuffer(GL_FRAMEBUFFER, g_show_fbo);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, g_show_rb);
    st_forget();
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
        MGLog(@"gpu: the window's layer of %dx%d is not a complete framebuffer", g_show_w, g_show_h);
        return false;
    }
    g_storage_no = no;
    MGLog(@"gpu: the window is drawn on the graphics processor and shown in a layer of %dx%d", g_show_w, g_show_h);
    return true;
}

/*
 * A frame begins with the first drawing after a present: g_frame is taken, for as long as it lasts. False: Megler is not in
 * front, and nothing of this frame is drawn.
 */
static bool frame_begin(void)
{
    if (!g_open) {
        pthread_mutex_lock(&g_frame);
        g_open = true;
        g_skip = g_held;
        if (!g_skip && [EAGLContext currentContext] != g_ctx) {
            [EAGLContext setCurrentContext:g_ctx];
            st_forget();
        }
    }
    return !g_skip;
}

static void frame_end(void)
{
    if (!g_open) return;
    if (g_skip) {
        g_missed = true;
        g_said.skipped++;
    }
    g_open = g_skip = false;
    pthread_mutex_unlock(&g_frame);
}

/* g_frame for another thread than draws, waited for at most `ms`. */
static bool frame_stop(int ms)
{
    while (pthread_mutex_trylock(&g_frame) != 0) {
        if (ms <= 0) return false;
        usleep(4000);
        ms -= 4;
    }
    return true;
}

/* The pictures of canvases let go of by another thread than draws them, for that one to delete (gone_settle). */
static pthread_mutex_t g_gone_lock = PTHREAD_MUTEX_INITIALIZER;
static gtarget *g_gone_targets;
static int g_ngone_targets;

static void target_gone(const gtarget *t)
{
    gtarget *more;
    if (!t->fbo && !t->tex) return;
    pthread_mutex_lock(&g_gone_lock);
    more = (gtarget *)realloc(g_gone_targets, (size_t)(g_ngone_targets + 1) * sizeof(*more));
    if (more) {
        g_gone_targets = more;
        g_gone_targets[g_ngone_targets++] = *t;
    }
    pthread_mutex_unlock(&g_gone_lock);
}

/* ------------------------------------------------------------------------------------------------------- targets */

static bool target_make(gtarget *t, int w, int h)
{
    batch_flush();
    st_forget();
    glGenTextures(1, &t->tex);
    glBindTexture(GL_TEXTURE_2D, t->tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_BGRA_EXT, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &t->fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, t->fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t->tex, 0);
    t->stencil = 0;
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
        MGLog(@"gpu: a framebuffer of %dx%d is not complete", w, h);
        return false;
    }
    st_forget();
    return true;
}

static void target_free(gtarget *t)
{
    batch_flush();
    st_forget();
    if (t->fbo) glDeleteFramebuffers(1, &t->fbo);
    if (t->tex) glDeleteTextures(1, &t->tex);
    memset(t, 0, sizeof(*t));
}

static gstate *top(gcan *c) { return &c->g->st[c->g->depth]; }

static gtarget *target_of(gcan *c) { return top(c)->target ? &c->g->layers[top(c)->target - 1].t : &c->g->pic; }

static int g_stencil_no;                     /* raised with each stencil made */
static long long g_stencil_used;             /* when a drawing last asked for it (now_us) */
static bool g_no_stencil;                    /* none is to be had: a clip more than a rectangle is its box */

/*
 * The stencil on the target drawn into, before its first use there: a target without one is spared its loading and storing
 * at every pass (the PowerVR draws in tiles). What it holds then is nothing known. False: none could be had.
 */
static bool stencil_on(gcan *c)
{
    gtarget *t = target_of(c);
    g_stencil_used = now_us();
    if (g_stencil && (g_stencil_w != c->w || g_stencil_h != c->h)) {
        glDeleteRenderbuffers(1, &g_stencil);
        g_stencil = 0;
    }
    if (!g_stencil) {
        glGenRenderbuffers(1, &g_stencil);
        glBindRenderbuffer(GL_RENDERBUFFER, g_stencil);
        /* (Eight bits a pixel: with a depth it would be 32, 3 MB of an iPad 2's window.) */
        glRenderbufferStorage(GL_RENDERBUFFER, GL_STENCIL_INDEX8, c->w, c->h);
        g_stencil_w = c->w;
        g_stencil_h = c->h;
        g_stencil_no++;
        g_clips_made = -1;
    }
    if (t->stencil == g_stencil_no) return true;
    batch_flush();
    st_fbo(t->fbo, c->w, c->h);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_stencil);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
        static bool said;
        if (!said) MGLog(@"gpu: a framebuffer of %dx%d takes no stencil: its clips are their boxes", c->w, c->h);
        said = true;
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
        return false;
    }
    t->stencil = g_stencil_no;
    return true;
}

/* The stencil let go of, and every target's hold on it (a framebuffer keeps a deleted renderbuffer that it still has). */
static void stencil_free(gpu_canvas *g)
{
    int i;
    if (!g_stencil) return;
    batch_flush();
    for (i = -1; i < MAX_LAYERS; i++) {
        gtarget *t = i < 0 ? &g->pic : &g->layers[i].t;
        if (!t->fbo || !t->stencil) continue;
        glBindFramebuffer(GL_FRAMEBUFFER, t->fbo);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
        t->stencil = 0;
    }
    glDeleteRenderbuffers(1, &g_stencil);
    g_stencil = 0;
    g_clips_made = -1;
    st_forget();
}

/* Unbatched drawing into the canvas's current target, within `box` (the scissor), the stencil off. */
static void bind(gcan *c, const int *box)
{
    batch_flush();
    st_fbo(target_of(c)->fbo, c->w, c->h);
    st_box(box);
    st_stencil(0);
}

/* A canvas point to OpenGL's: x and y in [-1, 1], row 0 at y -1 (the memory's order). */
static void to_gl(gcan *c, float x, float y, float *out)
{
    out[0] = 2.0f * x / (float)c->w - 1.0f;
    out[1] = 2.0f * y / (float)c->h - 1.0f;
}

/* The rectangle (l, t, r, b) of the drawing's coordinates through the matrix, as corners (a strip's order). */
static void quad_mapped(gcan *c, const float *m, float l, float t, float r, float b, float *pos)
{
    float x[4] = { l, r, l, r }, y[4] = { t, t, b, b };
    int i;
    for (i = 0; i < 4; i++) to_gl(c, m[0] * x[i] + m[1] * y[i] + m[2], m[3] * x[i] + m[4] * y[i] + m[5], pos + 2 * i);
}

/* A paint's colour, premultiplied: what a program draws into the target. */
static void premul(uint32_t argb, float *out)
{
    float a = (float)((argb >> 24) & 255) / 255.0f;
    out[0] = (float)((argb >> 16) & 255) / 255.0f * a;
    out[1] = (float)((argb >> 8) & 255) / 255.0f * a;
    out[2] = (float)(argb & 255) / 255.0f * a;
    out[3] = a;
}

/* -------------------------------------------------------------------------------------------- pixels, both ways */

static uint8_t *rows_buf(size_t n)
{
    if (n > g_rows_cap) {
        uint8_t *grown = (uint8_t *)realloc(g_rows, n);
        if (!grown) return NULL;
        g_rows = grown;
        g_rows_cap = n;
    }
    return g_rows;
}

/* The target's pixels of `box` into the memory where they are (rows from the box's top, as stored; B, G, R, A). */
static void read_back(gcan *c, GLuint fbo, const int *box)
{
    int w = box[2] - box[0], h = box[3] - box[1], y;
    uint8_t *r;
    if (w <= 0 || h <= 0 || !(r = rows_buf((size_t)w * (size_t)h * 4))) return;
    batch_flush();
    st_fbo(fbo, c->w, c->h);
    glReadPixels(box[0], box[1], w, h, GL_BGRA_EXT, GL_UNSIGNED_BYTE, r);
    for (y = 0; y < h; y++) memcpy(c->px + (size_t)(box[1] + y) * (size_t)c->stride + (size_t)box[0] * 4, r + (size_t)y * (size_t)w * 4, (size_t)w * 4);
    g_said.read_back++;
}

/* All of the memory into the canvas's picture. */
static void upload(gcan *c, GLuint tex)
{
    uint8_t *r;
    int y;
    batch_flush();
    st_tex(tex);
    if (c->stride == c->w * 4) {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, c->w, c->h, GL_BGRA_EXT, GL_UNSIGNED_BYTE, c->px);
        return;
    }
    if (!(r = rows_buf((size_t)c->w * (size_t)c->h * 4))) return;
    for (y = 0; y < c->h; y++) memcpy(r + (size_t)y * (size_t)c->w * 4, c->px + (size_t)y * (size_t)c->stride, (size_t)c->w * 4);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, c->w, c->h, GL_BGRA_EXT, GL_UNSIGNED_BYTE, r);
}

/*
 * The memory's whole pages the kernel's to take while the picture lives in a texture: 3 MB of an iPad 2's window. Nothing
 * reads them there before writing them -- read_back brings what a drawing of CoreGraphics or the core wants, from_gpu all.
 */
static void pixels_idle(gcan *c)
{
    const uintptr_t page = (uintptr_t)getpagesize(), at = ((uintptr_t)c->px + page - 1) & ~(page - 1);
    const uintptr_t end = ((uintptr_t)c->px + (size_t)c->stride * (size_t)c->h) & ~(page - 1);
    if (end > at) madvise((void *)at, end - at, MADV_FREE);
}

/* The colour filter of a paint as a program takes it: FILTER_NONE where it has none, false for one no program does. */
static bool filter_of(const megler_gfx_paint *p, gfilter *f)
{
    float *k = f->v + 4, sa;
    int i;
    f->kind = FILTER_NONE;
    if (p->filter_matrix) {
        const float *m = p->filter_matrix;
        for (i = 0; i < 4; i++, m += 5) {
            memcpy(f->v + 4 * i, m, sizeof(float) * 4);
            f->v[16 + i] = m[4] / 255.0f;
        }
        f->kind = FILTER_MATRIX;
        return true;
    }
    if (p->filter_mode < 0) return true;
    premul(p->filter_color, f->v);
    sa = f->v[3];
    k[0] = k[1] = k[2] = k[3] = 0;
    switch (p->filter_mode) {
    case MEGLER_GFX_BLEND_CLEAR: break;
    case MEGLER_GFX_BLEND_SRC: k[0] = 1; break;
    case MEGLER_GFX_BLEND_DST: k[2] = 1; break;
    case MEGLER_GFX_BLEND_SRC_OVER: k[0] = 1, k[2] = 1 - sa; break;
    case MEGLER_GFX_BLEND_DST_OVER: k[0] = 1, k[1] = -1, k[2] = 1; break;
    case MEGLER_GFX_BLEND_SRC_IN: k[1] = 1; break;
    case MEGLER_GFX_BLEND_DST_IN: k[2] = sa; break;
    case MEGLER_GFX_BLEND_SRC_OUT: k[0] = 1, k[1] = -1; break;
    case MEGLER_GFX_BLEND_DST_OUT: k[2] = 1 - sa; break;
    case MEGLER_GFX_BLEND_SRC_ATOP: k[1] = 1, k[2] = 1 - sa; break;
    case MEGLER_GFX_BLEND_DST_ATOP: k[0] = 1, k[1] = -1, k[2] = sa; break;
    case MEGLER_GFX_BLEND_XOR: k[0] = 1, k[1] = -1, k[2] = 1 - sa; break;
    case MEGLER_GFX_BLEND_PLUS: k[0] = 1, k[2] = 1; break;
    case MEGLER_GFX_BLEND_MODULATE: k[3] = 1; break;
    case MEGLER_GFX_BLEND_SCREEN: k[0] = 1, k[2] = 1, k[3] = -1; break;
    case MEGLER_GFX_BLEND_MULTIPLY: k[0] = 1, k[1] = -1, k[2] = 1 - sa, k[3] = 1; break;
    default: return false;
    }
    f->kind = FILTER_COLOUR;
    return true;
}

/* A quad's texture through a colour filter, unbatched: what is bound (bind) and the blending as they are. */
static void draw_filtered(GLuint tex, const float *pos, const float *uv, float alpha, const gfilter *f)
{
    const bool matrix = f->kind == FILTER_MATRIX;
    float col[4] = { 1, 1, 1, alpha };
    st_prog(matrix ? g_prog_matrix : g_prog_filter);
    glUniform4fv(matrix ? g_loc_matrix : g_loc_filter, matrix ? 5 : 2, f->v);
    st_tex(tex);
    direct_attribs(pos, uv, col);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    g_said.draws++;
}

/* Texture `tex` (tw x th) of [sl, st, sr, sb] (texels) drawn at the box `d` (pixels) of the bound target, by its alpha (and
   then through the filter, where there is one). */
static void draw_tex_box(gcan *c, GLuint tex, int tw, int th, const float *s, const int *d, float alpha, const gfilter *filter)
{
    float pos[8], uv[8], col[4] = { 1, 1, 1, alpha };
    to_gl(c, (float)d[0], (float)d[1], pos);
    to_gl(c, (float)d[2], (float)d[1], pos + 2);
    to_gl(c, (float)d[0], (float)d[3], pos + 4);
    to_gl(c, (float)d[2], (float)d[3], pos + 6);
    uv[0] = s[0] / tw, uv[1] = s[1] / th, uv[2] = s[2] / tw, uv[3] = s[1] / th;
    uv[4] = s[0] / tw, uv[5] = s[3] / th, uv[6] = s[2] / tw, uv[7] = s[3] / th;
    if (filter && filter->kind) {
        draw_filtered(tex, pos, uv, alpha, filter);
        return;
    }
    st_prog(g_prog_tex);
    st_tex(tex);
    direct_attribs(pos, uv, col);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    g_said.draws++;
}

/* ------------------------------------------------------------------------------------------- base drawing for it */

static void box_and(int *box, const int *with)
{
    if (with[0] > box[0]) box[0] = with[0];
    if (with[1] > box[1]) box[1] = with[1];
    if (with[2] < box[2]) box[2] = with[2];
    if (with[3] < box[3]) box[3] = with[3];
}

/* The pixels a drawing of (l, t, r, b) through the matrix can touch, `pad` more each way. */
static void box_whole(gcan *c, float l, float t, float r, float b, float pad, int *box)
{
    const float *m = top(c)->m;
    float x[4] = { l, r, l, r }, y[4] = { t, t, b, b }, x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f, scale;
    int i;
    scale = sqrtf(fabsf(m[0] * m[4] - m[1] * m[3]));
    pad = pad * (scale > 0 ? scale : 1) + 2;
    for (i = 0; i < 4; i++) {
        float px = m[0] * x[i] + m[1] * y[i] + m[2], py = m[3] * x[i] + m[4] * y[i] + m[5];
        if (px < x0) x0 = px;
        if (px > x1) x1 = px;
        if (py < y0) y0 = py;
        if (py > y1) y1 = py;
    }
    box[0] = x0 - pad < -1e6f ? -1000000 : (int)floorf(x0 - pad);
    box[1] = y0 - pad < -1e6f ? -1000000 : (int)floorf(y0 - pad);
    box[2] = x1 + pad > 1e6f ? 1000000 : (int)ceilf(x1 + pad);
    box[3] = y1 + pad > 1e6f ? 1000000 : (int)ceilf(y1 + pad);
}

/* The same within the clip. */
static void box_of(gcan *c, float l, float t, float r, float b, float pad, int *box)
{
    box_whole(c, l, t, r, b, pad, box);
    box_and(box, top(c)->clip);
}

/* ------------------------------------------------------------------------------------ CoreGraphics' drawing for it */

/*
 * What CoreGraphics draws, kept. A path, an outline, a shadow, a picture through a round shape: mostly the same from frame to
 * frame, moved. Each is drawn once on a canvas of its own (`g_scratch`), whole, whatever the clip lets through of it now --
 * a row coming in at the screen's edge shows a little more of it each frame --, and is a texture from then on. It is known
 * by all that says how it looks: the call and its arguments, the paint, the shader, the matrix but for the whole pixels it
 * moves by (of the rest of a pixel, the quarter). The longest unused goes first (KEPT_BYTES).
 */
typedef struct kept_patch {
    uint64_t key;                            /* 0: none */
    GLuint tex;
    int whole[4];                            /* its box, from the whole pixels the matrix moves by */
    long long used;
} kept_patch;
#define KEPT 192
#define KEPT_BYTES ((size_t)12 << 20)
#define SCRATCH 512
static kept_patch g_kept[KEPT];
static size_t g_kept_bytes;
static void *g_scratch;
static uint8_t *g_scratch_px;
static bool rect_cut(gcan *c, GLuint tex, float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1, const float *col,
                     const float *ex, float sc);
static bool native_ok(gcan *c);
static void clip_make(gcan *c);

static uint64_t mix(uint64_t h, const void *data, size_t n)
{
    const uint8_t *p = (const uint8_t *)data;
    uint32_t w;
    for (; n >= 4; n -= 4, p += 4) {
        memcpy(&w, p, 4);
        h = (h ^ w) * 0x9E3779B97F4A7C15ull;
        h ^= h >> 29;
    }
    for (w = 0; n; n--) w = w << 8 | *p++;
    h = (h ^ w) * 0x9E3779B97F4A7C15ull;
    return h ^ h >> 32;
}

enum { KEPT_RECT = 1, KEPT_ROUND, KEPT_OVAL, KEPT_PATH, KEPT_TEXT };
/* A call's number; 0: it is not kept (it reads what is under it). */
static uint64_t kept_key(gcan *c, int what, const megler_gfx_paint *paint, void *shader, void *typeface, const float *args, int nargs, const void *more, size_t more_n)
{
    const float *m = top(c)->m;
    const float turn[4] = { m[0], m[1], m[3], m[4] };
    const int at[4] = { what, (int)((m[2] - floorf(m[2])) * 4), (int)((m[5] - floorf(m[5])) * 4), (int)more_n };
    megler_gfx_paint p = *paint;
    MGGradient g;
    MGPattern b;
    bool colours = false;
    uint64_t h = 0xCBF29CE484222325ull;
    if (paint->blend != MEGLER_GFX_BLEND_SRC_OVER || (shader && !(colours = MGGfxShaderGradient(shader, &g)) && !MGGfxShaderPattern(shader, &b))) return 0;
    p.filter_matrix = NULL;
    h = mix(h, at, sizeof(at));
    h = mix(h, turn, sizeof(turn));
    h = mix(h, &p, sizeof(p));
    if (paint->filter_matrix) h = mix(h, paint->filter_matrix, 20 * sizeof(float));
    h = mix(h, &typeface, sizeof(typeface));
    h = mix(h, args, (size_t)nargs * sizeof(float));
    h = mix(h, more, more_n);
    if (shader && !colours) {
        const uint32_t which[3] = { b.id, b.version, (uint32_t)b.tile };
        h = mix(h, which, sizeof(which));
        h = mix(h, b.inv, sizeof(b.inv));
    } else if (shader) {
        const double ends[4] = { g.a, g.b, g.c, g.d };
        const int kind[2] = { g.kind, g.tile };
        h = mix(h, kind, sizeof(kind));
        h = mix(h, ends, sizeof(ends));
        h = mix(h, g.inv, sizeof(g.inv));
        h = mix(h, g.table, 256 * sizeof(uint32_t));
    }
    return h ? h : 1;
}

/* A box from the whole pixels the matrix moves by, or back (`way` -1, 1). */
static void box_moved(gcan *c, const int *box, int way, int *out)
{
    const int x = (int)floorf(top(c)->m[2]) * way, y = (int)floorf(top(c)->m[5]) * way;
    out[0] = box[0] + x, out[1] = box[1] + y, out[2] = box[2] + x, out[3] = box[3] + y;
}

/* Drawn from what is kept; false: it is to be drawn. */
static bool kept_draw(gcan *c, uint64_t key)
{
    static const float white[4] = { 1, 1, 1, 1 };
    int i, box[4];
    if (!key) return false;
    for (i = 0; i < KEPT; i++) {
        kept_patch *k = &g_kept[i];
        if (k->key != key) continue;
        box_moved(c, k->whole, 1, box);
        g_kind = K_BITMAP;
        rect_cut(c, k->tex, (float)box[0], (float)box[1], (float)box[2], (float)box[3], 0, 0, 1, 1, white, NULL, 1);
        k->used = now_us();
        g_said.kept++;
        return true;
    }
    return false;
}

static void kept_drop(kept_patch *k)
{
    glDeleteTextures(1, &k->tex);
    g_kept_bytes -= (size_t)(k->whole[2] - k->whole[0]) * (size_t)(k->whole[3] - k->whole[1]) * 4;
    memset(k, 0, sizeof(*k));
}

/* The canvas of its own made ready for a drawing of box `whole`; NULL: too large, or it is not to be kept. */
static void *kept_begin(gcan *c, uint64_t key, const int *whole)
{
    const int w = whole[2] - whole[0], h = whole[3] - whole[1];
    const float *m = top(c)->m;
    float at[9] = { m[0], m[1], m[2] - (float)whole[0], m[3], m[4], m[5] - (float)whole[1], 0, 0, 1 };
    int y;
    if (!key || w <= 0 || h <= 0 || w > SCRATCH || h > SCRATCH) return NULL;
    if (!g_scratch) {
        g_scratch_px = (uint8_t *)calloc(SCRATCH, SCRATCH * 4);
        if (!g_scratch_px || !(g_scratch = B.canvas_new(B.user, g_scratch_px, SCRATCH, SCRATCH, SCRATCH * 4))) return NULL;
    }
    for (y = 0; y < h; y++) memset(g_scratch_px + (size_t)y * SCRATCH * 4, 0, (size_t)w * 4);
    B.set_matrix(B.user, g_scratch, at);
    g_said.base_ms -= (double)now_us() / 1000.0;
    return g_scratch;
}

/* What was drawn there made a texture, and that drawn. */
static void kept_end(gcan *c, uint64_t key, const int *whole)
{
    const int w = whole[2] - whole[0], h = whole[3] - whole[1];
    const size_t bytes = (size_t)w * (size_t)h * 4;
    kept_patch *k;
    uint8_t *r;
    int i, y;
    g_said.base_ms += (double)now_us() / 1000.0;
    if (!(r = rows_buf(bytes))) return;
    for (y = 0; y < h; y++) memcpy(r + (size_t)y * (size_t)w * 4, g_scratch_px + (size_t)y * SCRATCH * 4, (size_t)w * 4);
    for (;;) {
        kept_patch *oldest = NULL;
        for (i = 0, k = NULL; i < KEPT; i++) {
            if (!g_kept[i].key) k = &g_kept[i];
            else if (!oldest || g_kept[i].used < oldest->used) oldest = &g_kept[i];
        }
        if (k && (g_kept_bytes + bytes <= KEPT_BYTES || !oldest)) break;
        /* (Its texture may be in the batch.) */
        batch_flush();
        kept_drop(oldest);
        st_forget();
    }
    glGenTextures(1, &k->tex);
    st_tex(k->tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_BGRA_EXT, GL_UNSIGNED_BYTE, r);
    k->key = key;
    box_moved(c, whole, -1, k->whole);
    k->used = now_us();
    g_kept_bytes += bytes;
    g_said.kept_made++;
    kept_draw(c, key);
}

/*
 * What is too large to be kept, in `box`: drawn into the window's memory, onto transparent pixels, then laid over the target
 * by SRC_OVER (`over`); or onto the target's own pixels read back, which it then replaces there (a blend that reads what is
 * under it). B's canvas over that memory follows none of the canvas's saves and clips: the box is its clip, and the canvas's
 * own cuts what is laid on (the scissor, the stencil).
 */
static bool patch_begin(gcan *c, const int *box, bool over)
{
    static const float same[9] = { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
    const float *m = top(c)->m;
    float at[9] = { m[0], m[1], m[2], m[3], m[4], m[5], 0, 0, 1 };
    int y;
    if (box[2] <= box[0] || box[3] <= box[1]) return false;
    if (over) {
        for (y = box[1]; y < box[3]; y++) memset(c->px + (size_t)y * (size_t)c->stride + (size_t)box[0] * 4, 0, (size_t)(box[2] - box[0]) * 4);
    } else {
        read_back(c, target_of(c)->fbo, box);
    }
    g_said.base_ms -= (double)now_us() / 1000.0;
    B.save(B.user, c->soft);
    B.set_matrix(B.user, c->soft, same);
    B.clip_rect(B.user, c->soft, (float)box[0], (float)box[1], (float)box[2], (float)box[3], MEGLER_GFX_CLIP_INTERSECT);
    B.set_matrix(B.user, c->soft, at);
    return true;
}

static void patch_end(gcan *c, const int *box, bool over)
{
    float s[4];
    int w = box[2] - box[0], h = box[3] - box[1], y;
    GLuint tex = g_patch[g_patch_at];
    uint8_t *r;
    B.restore(B.user, c->soft);
    g_said.base_ms += (double)now_us() / 1000.0;
    g_patch_at = (g_patch_at + 1) % PATCHES;
    /* A texture of its own size, its storage new (glTexImage2D): the driver need not wait for the last drawing from it. */
    if (!(r = rows_buf((size_t)w * (size_t)h * 4))) return;
    for (y = 0; y < h; y++) memcpy(r + (size_t)y * (size_t)w * 4, c->px + (size_t)(box[1] + y) * (size_t)c->stride + (size_t)box[0] * 4, (size_t)w * 4);
    batch_flush();
    st_tex(tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_BGRA_EXT, GL_UNSIGNED_BYTE, r);
    s[0] = 0;
    s[1] = 0;
    s[2] = (float)w;
    s[3] = (float)h;
    if (top(c)->complex) clip_make(c);
    bind(c, box);
    if (top(c)->complex && !g_no_stencil) st_stencil(1);
    st_blend(over ? 1 : 0);
    draw_tex_box(c, tex, w, h, s, box, 1.0f, NULL);
    g_said.patched++;
}

/* CoreGraphics draws it (`call`, onto the canvas `soft`), in the box (l, t, r, b) can touch; kept as `key` where that is not 0. */
#define BASE_DRAWS(l, t, r, b, pad, blend, key, call)                                                                  \
    do {                                                                                                               \
        int whole_[4], box_[4];                                                                                        \
        const bool over_ = (blend) == MEGLER_GFX_BLEND_SRC_OVER;                                                       \
        void *soft;                                                                                                    \
        box_whole(c, (l), (t), (r), (b), (pad), whole_);                                                               \
        memcpy(box_, whole_, sizeof(box_));                                                                            \
        box_and(box_, top(c)->clip);                                                                                   \
        if (box_[2] <= box_[0] || box_[3] <= box_[1]) break;                                                           \
        if ((soft = kept_begin(c, (key), whole_)) != NULL) {                                                           \
            call;                                                                                                      \
            kept_end(c, (key), whole_);                                                                                \
        } else if (patch_begin(c, box_, over_)) {                                                                      \
            soft = c->soft;                                                                                            \
            call;                                                                                                      \
            patch_end(c, box_, over_);                                                                                 \
        }                                                                                                              \
    } while (0)

/* ------------------------------------------------------------------------------ the canvas on the graphics processor */

static void said_maybe(void)
{
    long long now = now_us();
    if (!g_said_at) g_said_at = now;
    if (now - g_said_at < 10000000) return;
    if (g_said.frames || g_said.skipped) {
        char line[900];
        int i, n = 0;
        MGLog(@"gpu: %.1f s: %u frames, %.1f ms showing each (%.1f of it the layer's present); %u drawn here in %u draws; CoreGraphics drew %u kept as textures "
              @"(%u drawn from those, %.1f MB) and %u laid on (%u read back first), %.1f ms in all; %u layers; %u bitmaps and %u glyphs made textures, %u bitmaps' let go "
              @"(%.1f MB of them now); %u frames not drawn, Megler not in front",
              (double)(now - g_said_at) / 1e6, g_said.frames, g_said.frames ? g_said.show_ms / g_said.frames : 0, g_said.frames ? g_said.swap_ms / g_said.frames : 0,
              g_said.native, g_said.draws, g_said.kept_made, g_said.kept, (double)g_kept_bytes / 1048576, g_said.patched, g_said.read_back, g_said.base_ms,
              g_said.layers, g_said.bitmaps_made, g_said.glyphs_made, g_said.bitmaps_gone, (double)g_bitmap_bytes / 1048576, g_said.skipped);
        line[0] = 0;
        for (i = 0; i < WHYS && g_why[i].what[0] && n < (int)sizeof(line) - 80; i++)
            n += snprintf(line + n, sizeof(line) - (size_t)n, "%s%s %u", i ? ", " : "", g_why[i].what, g_why[i].n);
        if (line[0]) MGLog(@"gpu: what CoreGraphics drew, and why: %s", line);
    }
    memset(g_why, 0, sizeof(g_why));
    memset(&g_said, 0, sizeof(g_said));
    g_said_at = now;
}

/* The canvas to the graphics processor: its picture a texture, what the memory holds to begin with. */
static bool to_gpu(gcan *c)
{
    gpu_canvas *g = (gpu_canvas *)calloc(1, sizeof(*g));
    if (!g) return false;
    if (!target_make(&g->pic, c->w, c->h)) {
        target_free(&g->pic);
        free(g);
        return false;
    }
    c->g = g;
    g->st[0].m[0] = g->st[0].m[4] = 1;
    g->st[0].clip[2] = c->w;
    g->st[0].clip[3] = c->h;
    g->st[0].layer = -1;
    upload(c, g->pic.tex);
    pixels_idle(c);
    while (g_nclips > 0) free(g_clips[--g_nclips].tri);
    g_clips_made = -1;
    return true;
}

/* Back to CoreGraphics alone: the picture into the memory, the textures let go. With the context current. */
static void from_gpu(gcan *c)
{
    int all[4] = { 0, 0, c->w, c->h }, i;
    gpu_canvas *g = c->g;
    float m[9] = { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
    if (!g) return;
    batch_flush();
    read_back(c, g->pic.fbo, all);
    for (i = 0; i < MAX_LAYERS; i++) target_free(&g->layers[i].t);
    target_free(&g->pic);
    memcpy(m, g->st[g->depth].m, sizeof(float) * 6);
    B.set_matrix(B.user, c->soft, m);
    free(g);
    c->g = NULL;
}

/* Whether the canvas's drawing goes on here now: it does not while Megler is not in front, nor past the saves kept. */
static bool gpu_ready(gcan *c) { return !c->g->lost && frame_begin(); }

typedef struct tris {
    float *v;                                /* x, y pairs, in OpenGL's coordinates, three a triangle */
    int n, cap;
    float box[4];                            /* their pixels' bounds */
} tris;

static bool tris_add(tris *t, float x, float y)
{
    if (t->n == t->cap) {
        int cap = t->cap * 2 + 192;
        float *v = (float *)realloc(t->v, sizeof(float) * 2 * (size_t)cap);
        if (!v) return false;
        t->v = v;
        t->cap = cap;
    }
    t->v[2 * t->n] = x;
    t->v[2 * t->n + 1] = y;
    t->n++;
    return true;
}

/* A path through the matrix as a fan of each figure, from its first point (stencil-then-cover's: any shape, either rule). */
static bool path_tris(gcan *c, const float *path, int count, tris *t)
{
    const float *m = top(c)->m;
    float fx = 0, fy = 0, px = 0, py = 0, gl0[2], gl1[2], first[2] = { 0, 0 };
    bool open = false;
    int i = 0, k, figure_n = 0;
    memset(t, 0, sizeof(*t));
    t->box[0] = t->box[1] = 1e30f;
    t->box[2] = t->box[3] = -1e30f;
#define MAPX(x, y) (m[0] * (x) + m[1] * (y) + m[2])
#define MAPY(x, y) (m[3] * (x) + m[4] * (y) + m[5])
    /* An edge from the last point to (x, y), in pixels: a triangle with the figure's first point. */
#define EDGE(x, y)                                                                                                     \
    do {                                                                                                               \
        float ex = (x), ey = (y);                                                                                      \
        if (ex < t->box[0]) t->box[0] = ex;                                                                            \
        if (ex > t->box[2]) t->box[2] = ex;                                                                            \
        if (ey < t->box[1]) t->box[1] = ey;                                                                            \
        if (ey > t->box[3]) t->box[3] = ey;                                                                            \
        if (figure_n >= 1) {                                                                                           \
            to_gl(c, px, py, gl0);                                                                                     \
            to_gl(c, ex, ey, gl1);                                                                                     \
            if (!tris_add(t, first[0], first[1]) || !tris_add(t, gl0[0], gl0[1]) || !tris_add(t, gl1[0], gl1[1])) return false; \
        }                                                                                                              \
        px = ex;                                                                                                       \
        py = ey;                                                                                                       \
        figure_n++;                                                                                                    \
    } while (0)
    while (i < count) {
        int verb = (int)path[i++];
        if (verb == MEGLER_GFX_PATH_MOVE && i + 1 < count) {
            fx = MAPX(path[i], path[i + 1]);
            fy = MAPY(path[i], path[i + 1]);
            i += 2;
            px = fx;
            py = fy;
            to_gl(c, fx, fy, first);
            figure_n = 0;
            open = true;
            EDGE(fx, fy);
        } else if (verb == MEGLER_GFX_PATH_LINE && i + 1 < count) {
            EDGE(MAPX(path[i], path[i + 1]), MAPY(path[i], path[i + 1]));
            i += 2;
        } else if (verb == MEGLER_GFX_PATH_QUAD && i + 3 < count) {
            float x0 = px, y0 = py, cx = MAPX(path[i], path[i + 1]), cy = MAPY(path[i], path[i + 1]);
            float x2 = MAPX(path[i + 2], path[i + 3]), y2 = MAPY(path[i + 2], path[i + 3]);
            float len = fabsf(cx - x0) + fabsf(cy - y0) + fabsf(x2 - cx) + fabsf(y2 - cy);
            int n = len < 4 ? 2 : len > 400 ? 32 : (int)sqrtf(len) + 2;
            for (k = 1; k <= n; k++) {
                float u = (float)k / n, a = (1 - u) * (1 - u), b = 2 * u * (1 - u), d = u * u;
                EDGE(a * x0 + b * cx + d * x2, a * y0 + b * cy + d * y2);
            }
            i += 4;
        } else if (verb == MEGLER_GFX_PATH_CUBIC && i + 5 < count) {
            float x0 = px, y0 = py, ax = MAPX(path[i], path[i + 1]), ay = MAPY(path[i], path[i + 1]);
            float bx = MAPX(path[i + 2], path[i + 3]), by = MAPY(path[i + 2], path[i + 3]);
            float x3 = MAPX(path[i + 4], path[i + 5]), y3 = MAPY(path[i + 4], path[i + 5]);
            float len = fabsf(ax - x0) + fabsf(ay - y0) + fabsf(bx - ax) + fabsf(by - ay) + fabsf(x3 - bx) + fabsf(y3 - by);
            int n = len < 4 ? 2 : len > 400 ? 40 : (int)sqrtf(len) + 3;
            for (k = 1; k <= n; k++) {
                float u = (float)k / n, v = 1 - u;
                float a = v * v * v, b = 3 * u * v * v, d = 3 * u * u * v, e = u * u * u;
                EDGE(a * x0 + b * ax + d * bx + e * x3, a * y0 + b * ay + d * by + e * y3);
            }
            i += 6;
        } else if (verb == MEGLER_GFX_PATH_CLOSE) {
            if (open) EDGE(fx, fy);
        } else {
            break;
        }
    }
#undef EDGE
#undef MAPX
#undef MAPY
    return true;
}

/* The triangles' windings counted in the stencil's low seven bits (colour left alone), within the bound scissor. */
static void stencil_count(const tris *t, int fill)
{
    float uv[2] = { 0, 0 }, col[4] = { 0, 0, 0, 0 };
    glEnable(GL_STENCIL_TEST);
    glColorMask(GL_FALSE, GL_FALSE, GL_FALSE, GL_FALSE);
    glStencilFunc(GL_ALWAYS, 0, 0xFF);
    if (fill == MEGLER_GFX_EVEN_ODD) {
        glStencilMask(0x01);
        glStencilOp(GL_KEEP, GL_KEEP, GL_INVERT);
    } else {
        glStencilMask(0x7F);
        glStencilOpSeparate(GL_FRONT, GL_KEEP, GL_KEEP, GL_INCR_WRAP);
        glStencilOpSeparate(GL_BACK, GL_KEEP, GL_KEEP, GL_DECR_WRAP);
    }
    st_prog(g_prog_color);
    direct_attribs(t->v, uv, col);
    glDisableVertexAttribArray(A_UV);
    glDrawArrays(GL_TRIANGLES, 0, t->n);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    g_said.draws++;
}

/* A quad over the box of pixels, with the colour program, in `col`. */
static void cover_box(gcan *c, const int *box, const float *col)
{
    float pos[8], uv[8] = { 0 };
    to_gl(c, (float)box[0], (float)box[1], pos);
    to_gl(c, (float)box[2], (float)box[1], pos + 2);
    to_gl(c, (float)box[0], (float)box[3], pos + 4);
    to_gl(c, (float)box[2], (float)box[3], pos + 6);
    st_prog(g_prog_color);
    direct_attribs(pos, uv, col);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    g_said.draws++;
}

/* One clip operation into the stencil: its windings counted, then the top bit kept where it lets through, the low bits cleared. */
static void clip_apply(gcan *c, const clipop *o)
{
    float none[4] = { 0, 0, 0, 0 };
    tris t;
    bind(c, o->box);
    st_blend(0);
    memset(&t, 0, sizeof(t));
    t.v = o->tri;
    t.n = o->nverts;
    stencil_count(&t, o->fill);
    glColorMask(GL_FALSE, GL_FALSE, GL_FALSE, GL_FALSE);
    glStencilMask(0xFF);
    if (o->op == MEGLER_GFX_CLIP_INTERSECT) glStencilFunc(GL_LESS, 0x80, 0xFF);     /* the top bit and windings: 0x81 and up */
    else glStencilFunc(GL_EQUAL, 0x80, 0xFF);                                       /* the top bit and none */
    glStencilOp(GL_ZERO, GL_ZERO, GL_REPLACE);
    cover_box(c, o->box, none);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    st_forget();
}

/* The stencil made to hold the clip in force, if it does not: the new operations added, or all of them again. */
static void clip_make(gcan *c)
{
    gstate *s = top(c);
    int i, from;
    if (g_no_stencil) return;
    if (!stencil_on(c)) {
        g_no_stencil = true;
        return;
    }
    if (g_clips_made == s->nclips) return;
    batch_flush();
    if (g_clips_made < 0 || g_clips_made > s->nclips) {
        /* From nothing: the top bit everywhere (everything let through), the windings none. */
        st_fbo(target_of(c)->fbo, c->w, c->h);
        glDisable(GL_SCISSOR_TEST);
        glStencilMask(0xFF);
        glClearStencil(0x80);
        glClear(GL_STENCIL_BUFFER_BIT);
        st_forget();
        from = 0;
    } else {
        from = g_clips_made;
    }
    for (i = from; i < s->nclips; i++) clip_apply(c, &g_clips[i]);
    g_clips_made = s->nclips;
}

/* A clip operation of the canvas's: its triangles kept, the state's clip more than a rectangle from now on. */
static void clip_add(gcan *c, const float *path, int count, int fill, int op)
{
    gstate *s = top(c);
    tris t;
    clipop *o;
    if (!path_tris(c, path, count, &t)) {
        free(t.v);
        return;
    }
    if (g_nclips >= g_clips_cap) {
        int cap = g_clips_cap * 2 + 16;
        clipop *grown = (clipop *)realloc(g_clips, sizeof(clipop) * (size_t)cap);
        if (!grown) {
            free(t.v);
            return;
        }
        g_clips = grown;
        g_clips_cap = cap;
    }
    /* (Those past the state's: a restore's leftovers, gone.) */
    while (g_nclips > s->nclips) free(g_clips[--g_nclips].tri);
    if (g_clips_made > g_nclips) g_clips_made = -1;
    o = &g_clips[g_nclips++];
    o->tri = t.v;
    o->nverts = t.n;
    o->fill = fill;
    o->op = op;
    memcpy(o->box, s->clip, sizeof(o->box));
    s->nclips = g_nclips;
    s->complex = true;
}

/* A path filled with a colour (stencil, then cover), through the clip. */
static bool path_native(gcan *c, const float *path, int count, int fill, const megler_gfx_paint *paint)
{
    gstate *s = top(c);
    tris t;
    int box[4];
    float col[4];
    if (!path_tris(c, path, count, &t)) {
        free(t.v);
        return false;
    }
    if (t.n < 3) {
        free(t.v);
        return true;
    }
    box[0] = (int)floorf(t.box[0]) - 1;
    box[1] = (int)floorf(t.box[1]) - 1;
    box[2] = (int)ceilf(t.box[2]) + 1;
    box[3] = (int)ceilf(t.box[3]) + 1;
    box_and(box, s->clip);
    if (box[2] <= box[0] || box[3] <= box[1]) {
        free(t.v);
        return true;
    }
    /* (Its low bits none, whether the clip needs the top one or not.) */
    clip_make(c);
    if (g_no_stencil) {
        free(t.v);
        return false;
    }
    bind(c, box);
    st_blend(0);
    stencil_count(&t, fill);
    premul(paint->color, col);
    glStencilMask(0x7F);
    if (s->complex) {
        /* Inside the clip (the top bit) with windings: drawn; the windings cleared either way. */
        glStencilFunc(GL_LESS, 0x80, 0xFF);
        glStencilOp(GL_ZERO, GL_ZERO, GL_ZERO);
    } else {
        glStencilFunc(GL_NOTEQUAL, 0, 0x7F);
        glStencilOp(GL_KEEP, GL_ZERO, GL_ZERO);
    }
    st_blend(1);
    cover_box(c, box, col);
    st_forget();
    free(t.v);
    g_said.native++;
    return true;
}

/* ------------------------------------------------------------------------------------------- native, batched */

/*
 * Room in the batch for `n` vertices of a drawing into the canvas's current target through its clip (the stencil's, if
 * it is more than a rectangle), with that program, texture and blending: the batch flushed first if any of it differs.
 */
static float *room_box(gcan *c, GLuint prog, GLuint tex, int blend, int n, bool scissored)
{
    gstate *s = top(c);
    GLuint fbo = target_of(c)->fbo;
    int stencil = s->complex && !g_no_stencil ? 1 : 0, whole[4] = { 0, 0, c->w, c->h };
    const int *box = scissored || stencil ? s->clip : whole;
    if (stencil) {
        clip_make(c);
        stencil = !g_no_stencil;
    }
    /* (No texture asked: the batch's own stays, a colour or a glyph needing none.) */
    if (!tex && g_bn) tex = K.tex;
    if (g_bn && (K.fbo != fbo || K.prog != prog || K.tex != tex || K.blend != blend || K.stencil != stencil || memcmp(K.box, box, sizeof(K.box))))
        batch_flush();
    K.fbo = fbo;
    K.prog = prog;
    K.tex = tex;
    K.blend = blend;
    K.stencil = stencil;
    K.w = c->w;
    K.h = c->h;
    memcpy(K.box, box, sizeof(K.box));
    if (g_bn + n > g_bcap) {
        int cap = (g_bn + n) * 2 + 1024;
        float *v = (float *)realloc(g_bv, sizeof(float) * VF * (size_t)cap);
        if (!v) return NULL;
        g_bv = v;
        g_bcap = cap;
    }
    g_bn += n;
    return g_bv + (size_t)(g_bn - n) * VF;
}

/* Room for a drawing that the scissor cuts to the clip (a turned one). */
static float *room(gcan *c, GLuint prog, GLuint tex, int blend, int n) { return room_box(c, prog, tex, blend, n, true); }

static int g_blend = 1;                      /* st_blend's, for the drawings rect_cut makes */

/*
 * An unturned rectangle of pixels [x0, x1) x [y0, y1) with its uv, cut to the clip's rectangle here (its uv with it), into
 * the batch with the scissor the whole canvas: false when nothing of it is left. The kind is g_kind's.
 */
static bool rect_cut(gcan *c, GLuint tex, float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1, const float *col,
                     const float *ex, float sc)
{
    gstate *s = top(c);
    float pos[8], uv[8], *v, cx0 = (float)s->clip[0], cy0 = (float)s->clip[1], cx1 = (float)s->clip[2], cy1 = (float)s->clip[3];
    if (x1 < x0) {
        float t = x0;
        x0 = x1, x1 = t, t = u0, u0 = u1, u1 = t;
    }
    if (y1 < y0) {
        float t = y0;
        y0 = y1, y1 = t, t = v0, v0 = v1, v1 = t;
    }
    if (x1 <= cx0 || x0 >= cx1 || y1 <= cy0 || y0 >= cy1 || x1 <= x0 || y1 <= y0) return false;
    if (x0 < cx0) u0 += (u1 - u0) * (cx0 - x0) / (x1 - x0), x0 = cx0;
    if (x1 > cx1) u1 -= (u1 - u0) * (x1 - cx1) / (x1 - x0), x1 = cx1;
    if (y0 < cy0) v0 += (v1 - v0) * (cy0 - y0) / (y1 - y0), y0 = cy0;
    if (y1 > cy1) v1 -= (v1 - v0) * (y1 - cy1) / (y1 - y0), y1 = cy1;
    {
        GLuint prog = g_kind == K_BITMAP ? g_prog_tex : g_kind == K_TINTED ? g_prog_tint : g_kind == K_GLYPH ? g_prog_mask : g_kind == K_ROUND ? g_prog_round : g_kind == K_RADIAL ? g_prog_radial : g_prog_color;
        if (!(v = room_box(c, prog, tex, g_blend, 6, false))) return false;
    }
    to_gl(c, x0, y0, pos);
    to_gl(c, x1, y0, pos + 2);
    to_gl(c, x0, y1, pos + 4);
    to_gl(c, x1, y1, pos + 6);
    uv[0] = u0, uv[1] = v0, uv[2] = u1, uv[3] = v0, uv[4] = u0, uv[5] = v1, uv[6] = u1, uv[7] = v1;
    quad_vtx(v, pos, uv, col, ex, sc);
    return true;
}

/* A shape's paint the programs draw: filled, a colour, no filter, no shadow; SRC_OVER, or with `any` a mode OpenGL blends by. */
static bool plain_fill(const megler_gfx_paint *p, void *shader, bool any)
{
    GLenum s, d;
    return !shader && p->style == MEGLER_GFX_FILL && (p->blend == MEGLER_GFX_BLEND_SRC_OVER || (any && blend_funcs(p->blend, &s, &d))) && p->filter_mode < 0 &&
           !p->filter_matrix && p->shadow_radius <= 0;
}

/* Why a call is CoreGraphics': the first reason that holds. */
static const char *reason(const megler_gfx_paint *p, void *shader, const char *what, char *buf, size_t cap)
{
    const char *r;
    if (shader) r = "shader";
    else if (p && p->shadow_radius > 0) r = "shadow";
    else if (p && p->style != MEGLER_GFX_FILL) r = "stroke";
    else if (p && p->blend != MEGLER_GFX_BLEND_SRC_OVER) r = "blend";
    else if (p && (p->filter_mode >= 0 || p->filter_matrix)) r = "filter";
    else r = "other";
    snprintf(buf, cap, "%s:%s", what, r);
    return buf;
}

static float stroke_pad(const megler_gfx_paint *p)
{
    float pad = p->style != MEGLER_GFX_FILL ? (p->stroke_width > 0 ? p->stroke_width : 1) * (p->join == MEGLER_GFX_JOIN_MITER ? p->miter_limit : 1) : 0;
    if (p->shadow_radius > 0) pad += p->shadow_radius * 3 + fabsf(p->shadow_dx) + fabsf(p->shadow_dy);
    return pad + 1;
}

static void round_native(gcan *c, float l, float t, float r, float b, float rx, float ry, const megler_gfx_paint *paint);

/* A filled rectangle, through the matrix; unturned, on whole pixels, or with its edges smoothed where it is to be and they fall between. */
static void rect_native(gcan *c, float l, float t, float r, float b, const megler_gfx_paint *paint)
{
    gstate *s = top(c);
    const int code = paint->blend == MEGLER_GFX_BLEND_SRC_OVER ? 1 : paint->blend == MEGLER_GFX_BLEND_SRC ? 0 : 2 + paint->blend;
    float pos[8], uv[8] = { 0 }, col[4], *v;
    premul(paint->color, col);
    if (s->m[1] == 0 && s->m[3] == 0) {
        float x0 = s->m[0] * l + s->m[2], x1 = s->m[0] * r + s->m[2], y0 = s->m[4] * t + s->m[5], y1 = s->m[4] * b + s->m[5];
        float bx0 = ceilf((x0 < x1 ? x0 : x1) - 0.5f), bx1 = ceilf((x0 < x1 ? x1 : x0) - 0.5f);
        float by0 = ceilf((y0 < y1 ? y0 : y1) - 0.5f), by1 = ceilf((y0 < y1 ? y1 : y0) - 0.5f);
        if ((paint->flags & MEGLER_GFX_ANTI_ALIAS) && code == 1 && r > l && b > t &&
            (fabsf(x0 - roundf(x0)) > 0.02f || fabsf(x1 - roundf(x1)) > 0.02f || fabsf(y0 - roundf(y0)) > 0.02f || fabsf(y1 - roundf(y1)) > 0.02f)) {
            round_native(c, l, t, r, b, 0, 0, paint);
            return;
        }
        g_kind = K_COLOR;
        g_said.native++;
        g_blend = code;
        rect_cut(c, 0, bx0, by0, bx1, by1, 0, 0, 0, 0, col, NULL, 1);
        g_blend = 1;
        return;
    }
    g_said.native++;
    if (!(v = room(c, g_prog_color, 0, code, 6))) return;
    quad_mapped(c, s->m, l, t, r, b, pos);
    quad_vtx(v, pos, uv, col, NULL, 1);
}

/* A round rectangle (an oval: radii of half its size) filled with a colour, its edges smoothed. */
static void round_native(gcan *c, float l, float t, float r, float b, float rx, float ry, const megler_gfx_paint *paint)
{
    gstate *s = top(c);
    float col[4], pos[8], uv[8], ex[4], hw = (r - l) / 2, hh = (b - t) / 2, scale = sqrtf(fabsf(s->m[0] * s->m[4] - s->m[1] * s->m[3]));
    float px = scale > 0 ? 1.0f / scale : 1.0f, *v;
    /* (A pixel more each way, for the smoothing: the uv the shape's own units, from its centre.) */
    float el = l - px, er = r + px, et = t - px, eb = b + px;
    premul(paint->color, col);
    if (rx > hw) rx = hw;
    if (ry > hh) ry = hh;
    if (rx < 0.01f) rx = 0.01f;
    if (ry < 0.01f) ry = 0.01f;
    quad_mapped(c, s->m, el, et, er, eb, pos);
    uv[0] = el - (l + hw), uv[1] = et - (t + hh), uv[2] = er - (l + hw), uv[3] = et - (t + hh);
    uv[4] = el - (l + hw), uv[5] = eb - (t + hh), uv[6] = er - (l + hw), uv[7] = eb - (t + hh);
    ex[0] = hw, ex[1] = hh, ex[2] = rx, ex[3] = ry;
    g_kind = K_ROUND;
    g_said.native++;
    if (s->m[1] == 0 && s->m[3] == 0) {
        rect_cut(c, 0, s->m[0] * el + s->m[2], s->m[4] * et + s->m[5], s->m[0] * er + s->m[2], s->m[4] * eb + s->m[5], uv[0], uv[1], uv[2], uv[5], col, ex,
                 scale > 0 ? scale : 1);
        return;
    }
    if (!(v = room(c, g_prog_round, 0, 1, 6))) return;
    quad_vtx(v, pos, uv, col, ex, scale > 0 ? scale : 1);
}

/*
 * Gradients (MGGfxShaderGradient) by the programs: a rectangle filled with a linear or a radial one that clamps, its table a texture
 * of 256 x 1 kept by the gradient's serial. A linear one's t is the same function of the canvas's x and y everywhere (the
 * matrices are affine), so the vertices carry it and the bitmaps' program draws it; a radial one's point from its centre
 * likewise, and its program takes the length.
 */
#define GRADS 32
static struct {
    unsigned serial;
    GLuint tex;
    long long used;
} g_grads[GRADS];

static GLuint grad_tex(const MGGradient *pg)
{
    int i, slot = 0;
    for (i = 0; i < GRADS; i++)
        if (g_grads[i].tex && g_grads[i].serial == pg->serial) {
            g_grads[i].used = now_us();
            return g_grads[i].tex;
        }
    for (i = 0; i < GRADS; i++) {
        if (!g_grads[i].tex) {
            slot = i;
            break;
        }
        if (g_grads[i].used < g_grads[slot].used) slot = i;
    }
    batch_flush();
    st_forget();
    if (!g_grads[slot].tex) {
        glGenTextures(1, &g_grads[slot].tex);
        glBindTexture(GL_TEXTURE_2D, g_grads[slot].tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    } else {
        glBindTexture(GL_TEXTURE_2D, g_grads[slot].tex);
    }
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 256, 1, 0, GL_BGRA_EXT, GL_UNSIGNED_BYTE, pg->table);
    st_forget();
    g_grads[slot].serial = pg->serial;
    g_grads[slot].used = now_us();
    return g_grads[slot].tex;
}

/* A gradient's paint the programs draw: linear or radial, clamped, filled, SRC_OVER, no filter, no shadow. */
static bool grad_fill(const megler_gfx_paint *p, void *shader, MGGradient *pg)
{
    if (!shader || !MGGfxShaderGradient(shader, pg)) return false;
    if (pg->tile != MEGLER_GFX_TILE_CLAMP) return false;
    if (pg->kind == MG_GRADIENT_LINEAR) {
        if (!((pg->c - pg->a) * (pg->c - pg->a) + (pg->d - pg->b) * (pg->d - pg->b) > 0)) return false;
    } else if (pg->kind != MG_GRADIENT_RADIAL || !(pg->c > 0)) {
        return false;
    }
    return p->style == MEGLER_GFX_FILL && p->blend == MEGLER_GFX_BLEND_SRC_OVER && p->filter_mode < 0 && !p->filter_matrix && p->shadow_radius <= 0;
}

/* The gradient's uv at a point of the drawing's coordinates. */
static void grad_uv(const MGGradient *pg, double x, double y, float *uv)
{
    double u = pg->inv[0] * x + pg->inv[1] * y + pg->inv[2], v = pg->inv[3] * x + pg->inv[4] * y + pg->inv[5];
    if (pg->kind == MG_GRADIENT_LINEAR) {
        double dx = pg->c - pg->a, dy = pg->d - pg->b, t = ((u - pg->a) * dx + (v - pg->b) * dy) / (dx * dx + dy * dy);
        /* (Clamped well past the ends, for the floats: the texture clamps the rest.) */
        if (t < -4) t = -4;
        if (t > 5) t = 5;
        uv[0] = (float)(t * (255.0 / 256.0) + 0.5 / 256.0);
        uv[1] = 0.5f;
    } else {
        uv[0] = (float)((u - pg->a) / pg->c);
        uv[1] = (float)((v - pg->b) / pg->c);
    }
}

static bool grad_native(gcan *c, float l, float t, float r, float b, const megler_gfx_paint *paint, const MGGradient *pg)
{
    gstate *s = top(c);
    const float *m = s->m;
    float pos[8], uv[8], col[4], *v;
    double det = (double)m[0] * m[4] - (double)m[1] * m[3];
    GLuint tex;
    int i;
    if (!(fabs(det) > 1e-30)) return true;
    if (!(tex = grad_tex(pg))) return false;
    col[0] = col[1] = col[2] = 1;
    col[3] = (float)((paint->color >> 24) & 255) / 255.0f;
    g_kind = pg->kind == MG_GRADIENT_RADIAL ? K_RADIAL : K_BITMAP;
    g_said.native++;
    if (m[1] == 0 && m[3] == 0) {
        /* (Unturned: on whole pixels, each corner's uv at the drawing's point there.) */
        float x0 = m[0] * l + m[2], x1 = m[0] * r + m[2], y0 = m[4] * t + m[5], y1 = m[4] * b + m[5];
        float bx[2] = { ceilf((x0 < x1 ? x0 : x1) - 0.5f), ceilf((x0 < x1 ? x1 : x0) - 0.5f) };
        float by[2] = { ceilf((y0 < y1 ? y0 : y1) - 0.5f), ceilf((y0 < y1 ? y1 : y0) - 0.5f) };
        if (bx[1] <= bx[0] || by[1] <= by[0]) return true;
        for (i = 0; i < 4; i++) {
            float X = bx[i & 1], Y = by[i >> 1];
            to_gl(c, X, Y, pos + 2 * i);
            grad_uv(pg, (X - m[2]) / m[0], (Y - m[5]) / m[4], uv + 2 * i);
        }
    } else {
        float x[4] = { l, r, l, r }, y[4] = { t, t, b, b };
        quad_mapped(c, m, l, t, r, b, pos);
        for (i = 0; i < 4; i++) grad_uv(pg, x[i], y[i], uv + 2 * i);
    }
    if (!(v = room(c, g_kind == K_RADIAL ? g_prog_radial : g_prog_tex, tex, 1, 6))) return false;
    quad_vtx(v, pos, uv, col, NULL, 1);
    return true;
}

/* ------------------------------------------------------------------------------------------------- the host's calls */

#define C ((gcan *)canvas)

static void *w_canvas_new(void *user, void *pixels, int width, int height, int stride)
{
    gcan *c = (gcan *)calloc(1, sizeof(*c));
    if (!c) return NULL;
    c->soft = B.canvas_new(user, pixels, width, height, stride);
    if (!c->soft) {
        free(c);
        return NULL;
    }
    c->px = (uint8_t *)pixels;
    c->w = width;
    c->h = height;
    c->stride = stride;
    return c;
}

static void w_canvas_free(void *user, void *canvas)
{
    gcan *c = C;
    int i;
    if (!c) return;
    if (c->g) {
        /* (By the main thread, as a rule: the textures go as the render thread shows its next frame.) */
        for (i = 0; i < MAX_LAYERS; i++) target_gone(&c->g->layers[i].t);
        target_gone(&c->g->pic);
        free(c->g);
        c->g = NULL;
        if (g_window == c) g_window = NULL;
    }
    B.canvas_free(user, c->soft);
    free(c);
}

/* `fn` with the context current on this thread and no frame under way; false where the drawing would not stop for it. */
static bool between_frames(void (^fn)(void))
{
    EAGLContext *was;
    if (g_open && [EAGLContext currentContext] == g_ctx) {
        fn();                                /* (the render thread, in its frame) */
        return true;
    }
    if (g_held || !frame_stop(100)) return false;
    was = [EAGLContext currentContext];
    [EAGLContext setCurrentContext:g_ctx];
    st_forget();
    fn();
    glFlush();
    [EAGLContext setCurrentContext:was];
    pthread_mutex_unlock(&g_frame);
    return true;
}

static void w_flush(void *user, void *canvas)
{
    gcan *c = C;
    if (c->g) {
        static int said;
        bool ok;
        if (g_open && c->g->depth > 0) {
            /* In the middle of a frame: what is outside the layers, the picture's own. */
            int all[4] = { 0, 0, c->w, c->h };
            if (gpu_ready(c)) read_back(c, c->g->pic.fbo, all);
            return;
        }
        /*
         * The window's memory asked for between frames: the core shows it the memory's way from now on -- an app's OpenGL
         * frames composed with the views (mg_java_gl.c) --, so the window goes back to CoreGraphics, its picture into the
         * memory. A later present asked of this canvas brings it back here (w_present), a few times.
         */
        ok = between_frames(^{ from_gpu(c); });
        if (ok && g_window == c) g_window = NULL;
        if (said++ < 5)
            MGLog(@"gpu: the window's memory is asked for: %s", ok ? "drawn by CoreGraphics again" : "a frame is being drawn, the memory stays as it was");
        return;
    }
    if (B.flush) B.flush(user, c->soft);
}

static void w_touched(void *user, void *canvas)
{
    gcan *c = C;
    if (c->g) {
        between_frames(^{ upload(c, c->g->pic.tex); });
        return;
    }
    if (B.touched) B.touched(user, c->soft);
}

static void w_save(void *user, void *canvas)
{
    gcan *c = C;
    gpu_canvas *g = c->g;
    if (!g) {
        B.save(user, c->soft);
        return;
    }
    if (g->lost || g->depth + 1 >= MAX_DEPTH) {
        g->lost++;
        return;
    }
    g->st[g->depth + 1] = g->st[g->depth];
    g->depth++;
    g->st[g->depth].layer = -1;
}

static void clip_whole(gstate *s)
{
    if (s->clip[2] < s->clip[0]) s->clip[2] = s->clip[0];
    if (s->clip[3] < s->clip[1]) s->clip[3] = s->clip[1];
}

static void layer_open(gcan *c, const float *bounds, int alpha, int blend)
{
    gpu_canvas *g = c->g;
    gstate *s;
    glayer *l;
    int box[4];
    if (g->lost || g->depth + 1 >= MAX_DEPTH || g->nlayers >= MAX_LAYERS || !gpu_ready(c)) {
        g->lost++;
        return;
    }
    g->st[g->depth + 1] = g->st[g->depth];
    g->depth++;
    s = &g->st[g->depth];
    if (bounds) {
        box_of(c, bounds[0], bounds[1], bounds[2], bounds[3], 0, box);
        box_and(s->clip, box);
    }
    clip_whole(s);
    l = &g->layers[g->nlayers];
    if (!l->t.fbo && !target_make(&l->t, c->w, c->h)) {
        target_free(&l->t);
        g->depth--;
        g->lost++;
        return;
    }
    memcpy(l->box, s->clip, sizeof(l->box));
    l->alpha = alpha < 0 ? 0 : alpha > 255 ? 255 : alpha;
    l->blend = blend;
    l->filter.kind = FILTER_NONE;
    l->used = now_us();
    s->layer = g->nlayers;
    s->target = ++g->nlayers;
    /* Transparent to begin with, in its box. */
    if (l->box[2] > l->box[0] && l->box[3] > l->box[1]) {
        bind(c, l->box);
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    g_said.layers++;
}

static void w_save_layer(void *user, void *canvas, const float *bounds, int alpha, int blend)
{
    gcan *c = C;
    if (!c->g) B.save_layer(user, c->soft, bounds, alpha, blend);
    else layer_open(c, bounds, alpha, blend);
}

static void w_save_layer_blur(void *user, void *canvas, const float *bounds, int alpha, float rx, float ry, bool clamp)
{
    gcan *c = C;
    if (!c->g) B.save_layer_blur(user, c->soft, bounds, alpha, rx, ry, clamp);
    else layer_open(c, bounds, alpha, MEGLER_GFX_BLEND_SRC_OVER);
}

static void w_restore(void *user, void *canvas)
{
    gcan *c = C;
    gpu_canvas *g = c->g;
    gstate *s;
    float m[6];
    if (!g) {
        B.restore(user, c->soft);
        return;
    }
    if (g->lost) {
        g->lost--;
        return;
    }
    if (g->depth <= 0) return;
    s = &g->st[g->depth];
    /* (The matrix is not the save's to keep, megler.h: the one in force stays.) */
    memcpy(m, s->m, sizeof(m));
    if (s->layer >= 0) {
        glayer *l = &g->layers[s->layer];
        const bool draw = gpu_ready(c);
        float src[4];
        GLenum bs, bd;
        g->depth--;
        if (g_clips_made > g->st[g->depth].nclips) g_clips_made = -1;
        if (draw && l->blend != MEGLER_GFX_BLEND_DST && l->box[2] > l->box[0] && l->box[3] > l->box[1]) {
            if (g->st[g->depth].complex) clip_make(c);
            bind(c, l->box);
            if (g->st[g->depth].complex && !g_no_stencil) st_stencil(1);
            if (!blend_funcs(l->blend, &bs, &bd)) {
                static bool said;
                if (!said) MGLog(@"gpu: a layer's blend mode %d is put on as SRC_OVER", l->blend);
                said = true;
                st_blend(1);
            } else {
                st_blend(2 + l->blend);
            }
            src[0] = (float)l->box[0];
            src[1] = (float)l->box[1];
            src[2] = (float)l->box[2];
            src[3] = (float)l->box[3];
            draw_tex_box(c, l->t.tex, c->w, c->h, src, l->box, (float)l->alpha / 255.0f, &l->filter);
        }
        g->nlayers--;
    } else {
        g->depth--;
        if (g_clips_made > g->st[g->depth].nclips) g_clips_made = -1;
    }
    memcpy(g->st[g->depth].m, m, sizeof(m));
    /* The outermost: the frame is drawn (frame_draw in core/src/drivers/mg_java_gfx.c), whether it is shown next or read. */
    if (g->depth == 0 && g_open) {
        if (!g_skip) {
            batch_flush();
            glFlush();
        }
        frame_end();
    }
}

static void w_set_matrix(void *user, void *canvas, const float *matrix)
{
    static const float same[6] = { 1, 0, 0, 0, 1, 0 };
    gcan *c = C;
    if (!c->g) B.set_matrix(user, c->soft, matrix);
    else if (!c->g->lost) memcpy(top(c)->m, matrix ? matrix : same, sizeof(float) * 6);
}

static void clip_rect_to(gstate *s, float l, float t, float r, float b)
{
    /* Each edge at the first pixel whose centre is inside. */
    float x0 = s->m[0] * l + s->m[2], x1 = s->m[0] * r + s->m[2], y0 = s->m[4] * t + s->m[5], y1 = s->m[4] * b + s->m[5];
    int box[4];
    box[0] = (int)ceilf((x0 < x1 ? x0 : x1) - 0.5f);
    box[2] = (int)ceilf((x0 < x1 ? x1 : x0) - 0.5f);
    box[1] = (int)ceilf((y0 < y1 ? y0 : y1) - 0.5f);
    box[3] = (int)ceilf((y0 < y1 ? y1 : y0) - 0.5f);
    box_and(s->clip, box);
}

static void w_clip_rect(void *user, void *canvas, float l, float t, float r, float b, int op)
{
    gcan *c = C;
    gstate *s;
    if (!c->g) {
        B.clip_rect(user, c->soft, l, t, r, b, op);
        return;
    }
    if (c->g->lost) return;
    s = top(c);
    if (op == MEGLER_GFX_CLIP_INTERSECT && s->m[1] == 0 && s->m[3] == 0) {
        clip_rect_to(s, l, t, r, b);
    } else {
        float rp[] = { MEGLER_GFX_PATH_MOVE, l, t, MEGLER_GFX_PATH_LINE, r, t, MEGLER_GFX_PATH_LINE, r, b, MEGLER_GFX_PATH_LINE, l, b, MEGLER_GFX_PATH_CLOSE };
        if (op == MEGLER_GFX_CLIP_INTERSECT) {
            int box[4];
            box_of(c, l, t, r, b, 0, box);
            box_and(s->clip, box);
        }
        clip_whole(s);
        clip_add(c, rp, (int)(sizeof(rp) / sizeof(rp[0])), MEGLER_GFX_WINDING, op);
    }
    clip_whole(s);
}

static void path_bounds(const float *path, int count, float *out)
{
    int i = 0;
    out[0] = out[1] = 1e30f;
    out[2] = out[3] = -1e30f;
    while (i < count) {
        int verb = (int)path[i++], n = verb == MEGLER_GFX_PATH_MOVE || verb == MEGLER_GFX_PATH_LINE ? 1 : verb == MEGLER_GFX_PATH_QUAD ? 2 : verb == MEGLER_GFX_PATH_CUBIC ? 3 : 0, k;
        for (k = 0; k < n && i + 1 < count; k++, i += 2) {
            if (path[i] < out[0]) out[0] = path[i];
            if (path[i] > out[2]) out[2] = path[i];
            if (path[i + 1] < out[1]) out[1] = path[i + 1];
            if (path[i + 1] > out[3]) out[3] = path[i + 1];
        }
    }
    if (out[0] > out[2]) out[0] = out[1] = out[2] = out[3] = 0;
}

/* A path that is an upright rectangle: four corners, closed or not. */
static bool path_is_rect(const float *p, int count, float *out)
{
    float x[5], y[5];
    int i = 0, n = 0;
    while (i < count) {
        const int verb = (int)p[i++];
        if (verb == MEGLER_GFX_PATH_CLOSE) {
            if (i != count) return false;
            break;
        }
        if (verb != (n ? MEGLER_GFX_PATH_LINE : MEGLER_GFX_PATH_MOVE) || n == 5 || i + 1 >= count + 0) return false;
        x[n] = p[i];
        y[n++] = p[i + 1];
        i += 2;
    }
    if (n == 5 && (x[4] != x[0] || y[4] != y[0])) return false;
    if (n < 4) return false;
    if (!((x[0] == x[1] && y[1] == y[2] && x[2] == x[3] && y[3] == y[0]) || (y[0] == y[1] && x[1] == x[2] && y[2] == y[3] && x[3] == x[0]))) return false;
    out[0] = fminf(x[0], x[2]);
    out[1] = fminf(y[0], y[2]);
    out[2] = fmaxf(x[0], x[2]);
    out[3] = fmaxf(y[0], y[2]);
    return true;
}

static void w_clip_path(void *user, void *canvas, const float *path, int count, int fill, int op)
{
    gcan *c = C;
    gstate *s;
    float pb[4];
    if (!c->g) {
        B.clip_path(user, c->soft, path, count, fill, op);
        return;
    }
    if (c->g->lost) return;
    s = top(c);
    if (op == MEGLER_GFX_CLIP_INTERSECT && s->m[1] == 0 && s->m[3] == 0 && path_is_rect(path, count, pb)) {
        clip_rect_to(s, pb[0], pb[1], pb[2], pb[3]);
        clip_whole(s);
        return;
    }
    if (op == MEGLER_GFX_CLIP_INTERSECT) {
        int box[4];
        path_bounds(path, count, pb);
        box_of(c, pb[0], pb[1], pb[2], pb[3], 0, box);
        box_and(s->clip, box);
    }
    clip_whole(s);
    clip_add(c, path, count, fill, op);
}

/* Whether there is anything to draw in. */
static bool native_ok(gcan *c)
{
    gstate *s = top(c);
    return s->clip[2] > s->clip[0] && s->clip[3] > s->clip[1];
}

/* Whether a drawing on a canvas that is here is to be made at all. */
static bool draws(gcan *c) { return gpu_ready(c) && native_ok(c); }

/* The blending of a Porter-Duff mode as st_blend has it; -1 for the others. */
static int blend_code(int mode)
{
    GLenum s, d;
    if (mode == MEGLER_GFX_BLEND_SRC_OVER) return 1;
    if (mode == MEGLER_GFX_BLEND_SRC) return 0;
    return blend_funcs(mode, &s, &d) ? 2 + mode : -1;
}

static void w_draw_color(void *user, void *canvas, uint32_t color, int blend)
{
    gcan *c = C;
    gstate *s;
    float col[4];
    const int code = blend_code(blend);
    if (!c->g) {
        B.draw_color(user, c->soft, color, blend);
        return;
    }
    if (!draws(c)) return;
    s = top(c);
    premul(blend == MEGLER_GFX_BLEND_CLEAR ? 0 : color, col);
    if (!s->complex && (blend == MEGLER_GFX_BLEND_SRC || blend == MEGLER_GFX_BLEND_CLEAR)) {
        bind(c, s->clip);
        glClearColor(col[0], col[1], col[2], col[3]);
        glClear(GL_COLOR_BUFFER_BIT);
        g_said.native++;
        return;
    }
    if (code >= 0) {
        g_kind = K_COLOR;
        g_blend = code;
        rect_cut(c, 0, (float)s->clip[0], (float)s->clip[1], (float)s->clip[2], (float)s->clip[3], 0, 0, 0, 0, col, NULL, 1);
        g_blend = 1;
        g_said.native++;
        return;
    }
    why("color:blend");
    if (patch_begin(c, s->clip, false)) {
        B.draw_color(user, c->soft, color, blend);
        patch_end(c, s->clip, false);
    }
}

static void w_draw_rect(void *user, void *canvas, float l, float t, float r, float b, const megler_gfx_paint *paint, void *shader)
{
    gcan *c = C;
    char rb[48];
    MGGradient pg;
    uint64_t key;
    if (!c->g) {
        B.draw_rect(user, c->soft, l, t, r, b, paint, shader);
        return;
    }
    if (!draws(c)) return;
    if (plain_fill(paint, shader, true)) {
        rect_native(c, l, t, r, b, paint);
        return;
    }
    if (grad_fill(paint, shader, &pg) && grad_native(c, l, t, r, b, paint, &pg)) return;
    key = kept_key(c, KEPT_RECT, paint, shader, NULL, (const float[]){ l, t, r, b }, 4, NULL, 0);
    if (kept_draw(c, key)) return;
    why(reason(paint, shader, "rect", rb, sizeof(rb)));
    BASE_DRAWS(l, t, r, b, stroke_pad(paint), paint->blend, key, B.draw_rect(user, soft, l, t, r, b, paint, shader));
}

static void w_draw_round_rect(void *user, void *canvas, float l, float t, float r, float b, float rx, float ry, const megler_gfx_paint *paint, void *shader)
{
    gcan *c = C;
    char rb[48];
    uint64_t key;
    if (!c->g) {
        B.draw_round_rect(user, c->soft, l, t, r, b, rx, ry, paint, shader);
        return;
    }
    if (!draws(c)) return;
    if (plain_fill(paint, shader, false) && r > l && b > t) {
        round_native(c, l, t, r, b, rx, ry, paint);
        return;
    }
    key = kept_key(c, KEPT_ROUND, paint, shader, NULL, (const float[]){ l, t, r, b, rx, ry }, 6, NULL, 0);
    if (kept_draw(c, key)) return;
    why(reason(paint, shader, "round", rb, sizeof(rb)));
    BASE_DRAWS(l, t, r, b, stroke_pad(paint), paint->blend, key, B.draw_round_rect(user, soft, l, t, r, b, rx, ry, paint, shader));
}

static void w_draw_oval(void *user, void *canvas, float l, float t, float r, float b, const megler_gfx_paint *paint, void *shader)
{
    gcan *c = C;
    char rb[48];
    uint64_t key;
    if (!c->g) {
        B.draw_oval(user, c->soft, l, t, r, b, paint, shader);
        return;
    }
    if (!draws(c)) return;
    if (plain_fill(paint, shader, false) && r > l && b > t) {
        round_native(c, l, t, r, b, (r - l) / 2, (b - t) / 2, paint);
        return;
    }
    key = kept_key(c, KEPT_OVAL, paint, shader, NULL, (const float[]){ l, t, r, b }, 4, NULL, 0);
    if (kept_draw(c, key)) return;
    why(reason(paint, shader, "oval", rb, sizeof(rb)));
    BASE_DRAWS(l, t, r, b, stroke_pad(paint), paint->blend, key, B.draw_oval(user, soft, l, t, r, b, paint, shader));
}

static void w_draw_path(void *user, void *canvas, const float *path, int count, int fill, const megler_gfx_paint *paint, void *shader)
{
    gcan *c = C;
    float pb[4];
    char rb[48];
    uint64_t key;
    if (!c->g) {
        B.draw_path(user, c->soft, path, count, fill, paint, shader);
        return;
    }
    if (!draws(c)) return;
    if (plain_fill(paint, shader, true) && fill == MEGLER_GFX_WINDING && path_is_rect(path, count, pb)) {
        rect_native(c, pb[0], pb[1], pb[2], pb[3], paint);
        return;
    }
    path_bounds(path, count, pb);
    if (plain_fill(paint, shader, false)) {
        /* By the stencil, its edges hard, where they are asked to be or where it is too large to be kept: CoreGraphics' are smoothed. */
        int whole[4];
        box_whole(c, pb[0], pb[1], pb[2], pb[3], 0, whole);
        if ((!(paint->flags & MEGLER_GFX_ANTI_ALIAS) || whole[2] - whole[0] > SCRATCH || whole[3] - whole[1] > SCRATCH) && path_native(c, path, count, fill, paint)) return;
    }
    key = kept_key(c, KEPT_PATH, paint, shader, NULL, (const float[]){ (float)fill }, 1, path, (size_t)count * sizeof(float));
    if (kept_draw(c, key)) return;
    why(reason(paint, shader, "path", rb, sizeof(rb)));
    BASE_DRAWS(pb[0], pb[1], pb[2], pb[3], stroke_pad(paint), paint->blend, key, B.draw_path(user, soft, path, count, fill, paint, shader));
}

/* ------------------------------------------------------------------------------------------------------ bitmaps */

typedef struct gbitmap {
    uint32_t id, version;
    GLuint tex;
    int w, h, filter;
    size_t bytes;
    long long used;
} gbitmap;

#define BITMAPS 512
#define BITMAP_BUDGET ((size_t)28 << 20)     /* the iPad 2 has 512 MB for everything */
static gbitmap g_bitmaps[BITMAPS];
static volatile bool g_trim;                 /* iOS is short of memory: what no frame lately used goes */

static void bitmap_drop(gbitmap *b)
{
    glDeleteTextures(1, &b->tex);
    g_bitmap_bytes -= b->bytes;
    memset(b, 0, sizeof(*b));
}

static gbitmap *bitmap_of(const megler_gfx_image *im)
{
    const size_t bytes = (size_t)im->width * (size_t)im->height * 4;
    const uint8_t *px = (const uint8_t *)im->pixels;
    gbitmap *b = NULL, *oldest;
    int i;
    for (i = 0; i < BITMAPS; i++)
        if (g_bitmaps[i].id == im->id && g_bitmaps[i].tex) {
            b = &g_bitmaps[i];
            break;
        }
    if (b && b->version == im->version && b->w == im->width && b->h == im->height) {
        b->used = now_us();
        return b;
    }
    batch_flush();
    if (!b) {
        for (i = 0; i < BITMAPS && !b; i++)
            if (!g_bitmaps[i].tex) b = &g_bitmaps[i];
        /* (Over the budget, or no room: the least used lately goes, as often as needed.) */
        while (!b || g_bitmap_bytes + bytes > BITMAP_BUDGET) {
            oldest = NULL;
            for (i = 0; i < BITMAPS; i++)
                if (g_bitmaps[i].tex && &g_bitmaps[i] != b && (!oldest || g_bitmaps[i].used < oldest->used)) oldest = &g_bitmaps[i];
            if (!oldest) break;
            bitmap_drop(oldest);
            if (!b) b = oldest;
        }
        if (!b) return NULL;
    }
    if (im->stride != im->width * 4) {
        uint8_t *r = rows_buf(bytes);
        int y;
        if (!r) return NULL;
        for (y = 0; y < im->height; y++) memcpy(r + (size_t)y * (size_t)im->width * 4, px + (size_t)y * (size_t)im->stride, (size_t)im->width * 4);
        px = r;
    }
    st_forget();
    if (!b->tex) {
        glGenTextures(1, &b->tex);
        glBindTexture(GL_TEXTURE_2D, b->tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        b->filter = GL_NEAREST;
    }
    /* (Its storage new each time: a picture that changes, a video's, is not waited for by the driver while the last frame draws it.) */
    glBindTexture(GL_TEXTURE_2D, b->tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, im->width, im->height, 0, GL_BGRA_EXT, GL_UNSIGNED_BYTE, px);
    st_forget();
    g_bitmap_bytes += bytes - b->bytes;
    b->bytes = bytes;
    b->w = im->width;
    b->h = im->height;
    b->id = im->id;
    b->version = im->version;
    b->used = now_us();
    g_said.bitmaps_made++;
    return b;
}

/*
 * The bitmaps gone since the last frame: any thread says so, the collector's among them, while the render thread draws from
 * the textures. Theirs go as that thread has shown its frame (gone_settle).
 */
static uint32_t *g_gone;
static int g_ngone, g_gone_cap;

static void w_bitmap_gone(void *user, uint32_t id)
{
    if (g_ctx) {
        pthread_mutex_lock(&g_gone_lock);
        if (g_ngone == g_gone_cap) {
            uint32_t *more = (uint32_t *)realloc(g_gone, (size_t)(g_gone_cap * 2 + 256) * sizeof(*more));
            if (more) {
                g_gone = more;
                g_gone_cap = g_gone_cap * 2 + 256;
            }
        }
        if (g_ngone < g_gone_cap) g_gone[g_ngone++] = id;
        pthread_mutex_unlock(&g_gone_lock);
    }
    if (B.bitmap_gone) B.bitmap_gone(user, id);
}

/* What other threads let go of, deleted, and what iOS wants back: between two frames, with the context current. */
static void gone_settle(void)
{
    const bool trim = g_trim;
    const long long now = now_us();
    int i, k;
    /* (A layer's texture is the canvas's size, and a dialog's fade is over in a moment.) */
    if (g_window && g_window->g && g_window->g->depth == 0)
        for (i = 0; i < MAX_LAYERS; i++) {
            glayer *l = &g_window->g->layers[i];
            if (l->t.fbo && now - l->used > 5000000) target_free(&l->t);
        }
    if (g_stencil && g_window && g_window->g && g_window->g->depth == 0 && now - g_stencil_used > 5000000) stencil_free(g_window->g);
    if (!g_ngone && !g_ngone_targets && !trim) return;
    pthread_mutex_lock(&g_gone_lock);
    for (i = 0; i < g_ngone_targets; i++) target_free(&g_gone_targets[i]);
    g_ngone_targets = 0;
    for (i = 0; i < BITMAPS; i++) {
        if (!g_bitmaps[i].tex) continue;
        for (k = 0; k < g_ngone && g_gone[k] != g_bitmaps[i].id; k++) { }
        if (k == g_ngone && !(trim && now - g_bitmaps[i].used > 1000000)) continue;
        bitmap_drop(&g_bitmaps[i]);
        g_said.bitmaps_gone++;
    }
    g_ngone = 0;
    pthread_mutex_unlock(&g_gone_lock);
    if (trim) {
        for (i = 0; i < KEPT; i++)
            if (g_kept[i].key && now - g_kept[i].used > 1000000) kept_drop(&g_kept[i]);
        g_trim = false;
    }
    st_forget();
}

static void w_draw_bitmap(void *user, void *canvas, const megler_gfx_image *im, const float *src, const float *dst, const megler_gfx_paint *paint)
{
    gcan *c = C;
    const bool tint = paint->filter_mode == MEGLER_GFX_BLEND_SRC_IN && !paint->filter_matrix;
    const int code = blend_code(paint->blend);
    gfilter through = { FILTER_NONE, { 0 } };
    char rb[48];
    if (!c->g) {
        B.draw_bitmap(user, c->soft, im, src, dst, paint);
        return;
    }
    if (!draws(c)) return;
    if (im && im->pixels && im->width > 0 && im->height > 0 && im->width <= 4096 && im->height <= 4096 && code >= 0 && (tint || filter_of(paint, &through)) &&
        paint->shadow_radius <= 0) {
        gstate *s = top(c);
        gbitmap *b;
        int seen[4];
        box_of(c, dst[0], dst[1], dst[2], dst[3], 0, seen);
        if (seen[2] <= seen[0] || seen[3] <= seen[1]) return;
        if ((b = bitmap_of(im)) != NULL) {
            float pos[8], uv[8], col[4], *v;
            const float a = (float)((paint->color >> 24) & 255) / 255.0f;
            const int filter = (paint->flags & MEGLER_GFX_FILTER_BITMAP) ? GL_LINEAR : GL_NEAREST;
            if (b->filter != filter) {
                batch_flush();
                st_tex(b->tex);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
                b->filter = filter;
            }
            quad_mapped(c, s->m, dst[0], dst[1], dst[2], dst[3], pos);
            uv[0] = src[0] / im->width, uv[1] = src[1] / im->height, uv[2] = src[2] / im->width, uv[3] = src[1] / im->height;
            uv[4] = src[0] / im->width, uv[5] = src[3] / im->height, uv[6] = src[2] / im->width, uv[7] = src[3] / im->height;
            if (tint) {
                premul(paint->filter_color, col);
                col[0] *= a, col[1] *= a, col[2] *= a, col[3] *= a;
            } else {
                col[0] = col[1] = col[2] = 1;
                col[3] = a;
            }
            g_said.native++;
            if (through.kind) {
                /* (By a program of its own, whose numbers no batch has: drawn at once, within the clip.) */
                if (s->complex) clip_make(c);
                bind(c, s->clip);
                if (s->complex && !g_no_stencil) st_stencil(1);
                st_blend(code);
                draw_filtered(b->tex, pos, uv, a, &through);
                return;
            }
            g_kind = tint ? K_TINTED : K_BITMAP;
            if (s->m[1] == 0 && s->m[3] == 0) {
                g_blend = code;
                rect_cut(c, b->tex, s->m[0] * dst[0] + s->m[2], s->m[4] * dst[1] + s->m[5], s->m[0] * dst[2] + s->m[2], s->m[4] * dst[3] + s->m[5], uv[0], uv[1],
                         uv[2], uv[5], col, NULL, 1);
                g_blend = 1;
                return;
            }
            if ((v = room(c, tint ? g_prog_tint : g_prog_tex, b->tex, code, 6)) != NULL) quad_vtx(v, pos, uv, col, NULL, 1);
            return;
        }
    }
    why(reason(paint, NULL, "bitmap", rb, sizeof(rb)));
    BASE_DRAWS(dst[0], dst[1], dst[2], dst[3], stroke_pad(paint), paint->blend, 0, B.draw_bitmap(user, soft, im, src, dst, paint));
}

/* -------------------------------------------------------------------------------------------------------- text */

/*
 * The glyphs' masks, in pages of 512 x 512 of alpha, filled shelf by shelf in memory; what is new of a page goes to its
 * texture before the next batch is drawn (pages_settle). Small pages, for the PowerVR copies a texture written while a frame
 * that draws from it is not done. A glyph is known by its font, its size (the matrix's scale), the quarter of a pixel it
 * stands at and whether it is thickened. With every page full all are begun again.
 */
#define PAGE 512
#define PAGES 6
#define GLYPHS 4096
static struct {
    GLuint tex;
    uint8_t *px;
    int x, y, h;                             /* the shelf: where the next goes, and how high it is */
    int from, to;                            /* the rows not yet in the texture */
} g_pages[PAGES];
static int g_page;
typedef struct gglyph {
    uint64_t key;                            /* 0: none */
    float scale;
    int16_t page, x, y, w, h, left, top;
} gglyph;
static gglyph g_glyphs[GLYPHS];
static int g_nglyphs;

static void pages_settle(void)
{
    int i;
    for (i = 0; i < PAGES; i++) {
        if (g_pages[i].to <= g_pages[i].from) continue;
        st_tex(g_pages[i].tex);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, g_pages[i].from, PAGE, g_pages[i].to - g_pages[i].from, GL_ALPHA, GL_UNSIGNED_BYTE, g_pages[i].px + g_pages[i].from * PAGE);
        g_pages[i].from = PAGE;
        g_pages[i].to = 0;
    }
}

static void pages_empty(void)
{
    int i;
    batch_flush();
    for (i = 0; i < PAGES; i++) {
        g_pages[i].x = g_pages[i].y = g_pages[i].h = 0;
        g_pages[i].from = PAGE;
        g_pages[i].to = 0;
    }
    g_page = 0;
    g_nglyphs = 0;
    memset(g_glyphs, 0, sizeof(g_glyphs));
}

/* Room for w x h in a page; -1 when all are full. */
static int page_room(int w, int h, int *x, int *y)
{
    for (; g_page < PAGES; g_page++) {
        const int i = g_page;
        if (!g_pages[i].tex) {
            g_pages[i].px = (uint8_t *)calloc(PAGE, PAGE);
            if (!g_pages[i].px) return -1;
            batch_flush();
            glGenTextures(1, &g_pages[i].tex);
            st_tex(g_pages[i].tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_ALPHA, PAGE, PAGE, 0, GL_ALPHA, GL_UNSIGNED_BYTE, g_pages[i].px);
            g_pages[i].from = PAGE;
        }
        if (g_pages[i].x + w + 1 > PAGE) {
            g_pages[i].x = 0;
            g_pages[i].y += g_pages[i].h + 1;
            g_pages[i].h = 0;
        }
        if (g_pages[i].y + h + 1 > PAGE) continue;
        *x = g_pages[i].x;
        *y = g_pages[i].y;
        g_pages[i].x += w + 1;
        if (h > g_pages[i].h) g_pages[i].h = h;
        if (*y < g_pages[i].from) g_pages[i].from = *y;
        if (*y + h > g_pages[i].to) g_pages[i].to = *y + h;
        return i;
    }
    return -1;
}

/* A glyph's place, made if it is new. NULL: it is drawn otherwise (`full` set: the pages are, and it is worth another try). */
static gglyph *glyph_of(uint64_t key, float scale, uint32_t font, uint16_t glyph, int qx, int qy, float bold, bool smooth, bool *full)
{
    static uint8_t mask[256 * 256];
    unsigned h = (unsigned)((key ^ (key >> 29)) * 2654435761u) ^ (unsigned)(scale * 1021.0f), i;
    gglyph *g = NULL;
    int w, hh, left, topp, page, x, y;
    for (i = 0; i < GLYPHS; i++) {
        g = &g_glyphs[(h + i) & (GLYPHS - 1)];
        if (!g->key || (g->key == key && g->scale == scale)) break;
    }
    if (i == GLYPHS || (!g->key && g_nglyphs > GLYPHS * 3 / 4)) {
        *full = true;
        return NULL;
    }
    if (g->key) return g;
    if (!MGGfxGlyphMask(font, glyph, scale, (float)qx / 4, (float)qy / 4, bold, smooth, mask, 256, &w, &hh, &left, &topp)) return NULL;
    memset(g, 0, sizeof(*g));
    if (w > 0 && hh > 0) {
        if ((page = page_room(w, hh, &x, &y)) < 0) {
            *full = true;
            return NULL;
        }
        for (i = 0; i < (unsigned)hh; i++) memcpy(g_pages[page].px + (y + (int)i) * PAGE + x, mask + i * 256, (size_t)w);
        g->page = (int16_t)page;
        g->x = (int16_t)x;
        g->y = (int16_t)y;
        g->w = (int16_t)w;
        g->h = (int16_t)hh;
        g->left = (int16_t)left;
        g->top = (int16_t)topp;
    }
    g->key = key;
    g->scale = scale;
    g_nglyphs++;
    g_said.glyphs_made++;
    return g;
}

static bool text_native(gcan *c, const uint16_t *text, int count, float x, float y, const megler_gfx_paint *paint, void *tf, void *shader)
{
    static struct { gglyph *g; int px, py; } at[512];
    gstate *s = top(c);
    const float *m = s->m, bold = (paint->flags & MEGLER_GFX_FAKE_BOLD) ? paint->text_size / 24 : 0;
    const bool smooth = (paint->flags & MEGLER_GFX_ANTI_ALIAS) != 0;
    const MGGlyphAt *run;
    void *hold;
    float col[4], shift = 0;
    bool full = false, ok = true;
    int i, n, tries;
    if (shader || paint->style != MEGLER_GFX_FILL || paint->blend != MEGLER_GFX_BLEND_SRC_OVER || paint->filter_mode >= 0 || paint->filter_matrix || paint->shadow_radius > 0)
        return false;
    if (m[1] != 0 || m[3] != 0 || m[0] <= 0 || m[4] != m[0]) return false;
    n = MGGfxTextRun(text, count, paint, tf, &shift, &run, &hold);
    if (n < 0) return false;
    if (n > 512) ok = false;
    for (tries = 0; ok && tries < 2; tries++) {
        full = false;
        for (i = 0; ok && i < n; i++) {
            const float gx = m[0] * (x + shift + run[i].x) + m[2], gy = m[4] * (y + run[i].y) + m[5];
            int px = (int)floorf(gx), py = (int)floorf(gy), qx = (int)((gx - (float)px) * 4 + 0.5f), qy = (int)((gy - (float)py) * 4 + 0.5f);
            uint64_t key;
            if (qx == 4) qx = 0, px++;
            if (qy == 4) qy = 0, py++;
            key = (uint64_t)1 << 63 | (uint64_t)run[i].font << 24 | (uint64_t)run[i].glyph << 8 | (uint64_t)(qx << 4 | qy << 2 | (bold > 0) << 1 | smooth);
            at[i].g = glyph_of(key, m[0], run[i].font, run[i].glyph, qx, qy, bold, smooth, &full);
            at[i].px = px;
            at[i].py = py;
            if (!at[i].g) ok = false;
        }
        if (ok || !full) break;
        /* (Every page full: begun again, this run's glyphs with them.) */
        pages_empty();
        ok = tries == 0;
    }
    MGGfxTextRunDone(hold);
    if (!ok) return false;
    premul(paint->color, col);
    g_kind = K_GLYPH;
    for (i = 0; i < n; i++) {
        const gglyph *g = at[i].g;
        const float x0 = (float)(at[i].px + g->left), y0 = (float)(at[i].py + g->top);
        if (!g->w) continue;
        rect_cut(c, g_pages[g->page].tex, x0, y0, x0 + g->w, y0 + g->h, (float)g->x / PAGE, (float)g->y / PAGE, (float)(g->x + g->w) / PAGE, (float)(g->y + g->h) / PAGE,
                 col, NULL, 1);
    }
    g_said.native++;
    return true;
}

static void w_draw_text(void *user, void *canvas, const uint16_t *text, int count, float x, float y, const megler_gfx_paint *paint, void *tf, void *shader)
{
    gcan *c = C;
    float w, l, r, pad;
    const float size = paint->text_size;
    char rb[48];
    uint64_t key;
    if (!c->g) {
        B.draw_text(user, c->soft, text, count, x, y, paint, tf, shader);
        return;
    }
    if (count <= 0 || !draws(c)) return;
    if (text_native(c, text, count, x, y, paint, tf, shader)) return;
    key = kept_key(c, KEPT_TEXT, paint, shader, tf, (const float[]){ x, y }, 2, text, (size_t)count * sizeof(*text));
    if (kept_draw(c, key)) return;
    why(reason(paint, shader, top(c)->m[1] != 0 || top(c)->m[3] != 0 || top(c)->m[0] != top(c)->m[4] ? "text-turned" : "text", rb, sizeof(rb)));
    w = B.text_measure(user, text, count, paint, tf);
    l = paint->text_align == MEGLER_GFX_ALIGN_CENTER ? x - w / 2 : paint->text_align == MEGLER_GFX_ALIGN_RIGHT ? x - w : x;
    r = l + w;
    pad = stroke_pad(paint) + size * 0.3f + fabsf(paint->text_skew_x) * size;
    BASE_DRAWS(l, y - size * 1.3f, r, y + size * 0.6f, pad, paint->blend, key, B.draw_text(user, soft, text, count, x, y, paint, tf, shader));
}

/* --------------------------------------------------------------- pictures kept on the graphics processor (MGGfx.h) */

/*
 * A WebView's page or a TextureView's picture, where it belongs among the views. Drawn at once, its texture held meanwhile:
 * another thread writes the next picture into it with a context of its own, and the PowerVR's driver ends a process that
 * draws from a texture then.
 */
static void w_draw_texture(void *user, void *canvas, int id, float l, float t, float r, float b, int alpha)
{
    static const float uv[8] = { 0, 1, 1, 1, 0, 0, 1, 0 };       /* (its rows come bottom first) */
    gcan *c = C;
    const float col[4] = { 1, 1, 1, (float)alpha / 255.0f };
    float pos[8], *v;
    unsigned tex;
    if (!c->g) {
        B.draw_texture(user, c->soft, id, l, t, r, b, alpha);
        return;
    }
    if (!draws(c) || r <= l || b <= t) return;
    batch_flush();
    if (!(tex = MGGfxPictureHold(id))) return;
    /* (Bound anew, whatever is: what the other context wrote is seen only then.) */
    S.tex = ~0u;
    g_kind = K_BITMAP;
    if ((v = room(c, g_prog_tex, tex, 1, 6)) != NULL) {
        quad_mapped(c, top(c)->m, l, t, r, b, pos);
        quad_vtx(v, pos, uv, col, NULL, 1);
        batch_flush();
        glFlush();
        S.tex = ~0u;
        g_said.native++;
    }
    MGGfxPictureLet();
}

/* ------------------------------------------------------------------------------------------------- the frame shown */

static void shown(bool on)
{
    if (g_shown == on) return;
    g_shown = on;
    dispatch_async(dispatch_get_main_queue(), ^{
        if (g_on_shown) g_on_shown(on ? YES : NO);
    });
}

/* The window's picture shown: the canvas moved here at its first present (unless gfx-soft), then drawn over the layer. */
static bool present(void *canvas)
{
    static const float pos[8] = { -1, 1, 1, 1, -1, -1, 1, -1 }, uv[8] = { 0, 0, 1, 0, 0, 1, 1, 1 }, col[4] = { 1, 1, 1, 1 };
    static const GLenum stencil[1] = { GL_STENCIL_ATTACHMENT };
    gcan *c = C;
    long long t0, t1;
    if (!c->g) {
        bool ok;
        if (g_failed || g_window || c->tries >= 4 || g_held) return false;
        c->tries++;
        if (flag("gfx-soft")) {
            MGLog(@"gpu: the window is drawn by CoreGraphics (the flag gfx-soft)");
            g_failed = true;
            return false;
        }
        if (!frame_begin()) {
            frame_end();
            return false;
        }
        ok = context_make() && storage_fit();
        /* (What the canvas before had goes first: a window's picture is 3 MB on an iPad 2.) */
        if (ok) gone_settle();
        ok = ok && to_gpu(c);
        if (ok) {
            g_window = c;
        } else {
            MGLog(@"gpu: the window stays drawn by CoreGraphics");
            g_failed = true;
            frame_end();
            return false;
        }
    }
    if (g_window != c) return false;
    if (!frame_begin()) {
        frame_end();
        return true;
    }
    t0 = now_us();
    batch_flush();
    if (c->g->pic.stencil) {
        /* (What the stencil holds is of no use to the next frame: the tiles need not be stored.) */
        st_fbo(c->g->pic.fbo, c->w, c->h);
        glDiscardFramebufferEXT(GL_FRAMEBUFFER, 1, stencil);
    }
    g_clips_made = -1;
    if (storage_fit()) {
        st_fbo(g_show_fbo, g_show_w, g_show_h);
        glDisable(GL_SCISSOR_TEST);
        S.scissor = false;
        st_stencil(0);
        st_blend(0);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        st_prog(g_prog_present);
        st_tex(c->g->pic.tex);
        direct_attribs(pos, uv, col);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindRenderbuffer(GL_RENDERBUFFER, g_show_rb);
        t1 = now_us();
        [g_ctx presentRenderbuffer:GL_RENDERBUFFER];
        g_said.swap_ms += (double)(now_us() - t1) / 1000.0;
        shown(true);
    }
    g_said.show_ms += (double)(now_us() - t0) / 1000.0;
    g_said.frames++;
    gone_settle();
    said_maybe();
    frame_end();
    return true;
}

/* (The render thread has no autorelease pool of its own.) */
static bool w_present(void *user, void *canvas, int x, int y, int width, int height)
{
    @autoreleasepool {
        return present(canvas);
    }
}

/* ------------------------------------------------------------------------------------------------------ MGCanvasGL.h */

megler_gfx_host MGCanvasHost(megler_gfx_host base, void (*on_shown)(BOOL))
{
    megler_gfx_host h = base;
    B = base;
    g_on_shown = on_shown;
    h.canvas_new = w_canvas_new;
    h.canvas_free = w_canvas_free;
    h.flush = w_flush;
    h.touched = w_touched;
    h.save = w_save;
    h.save_layer = w_save_layer;
    h.save_layer_blur = w_save_layer_blur;
    h.restore = w_restore;
    h.set_matrix = w_set_matrix;
    h.clip_rect = w_clip_rect;
    h.clip_path = w_clip_path;
    h.draw_color = w_draw_color;
    h.draw_rect = w_draw_rect;
    h.draw_round_rect = w_draw_round_rect;
    h.draw_oval = w_draw_oval;
    h.draw_path = w_draw_path;
    h.draw_bitmap = w_draw_bitmap;
    h.draw_text = w_draw_text;
    h.bitmap_gone = w_bitmap_gone;
    h.present = w_present;
    h.draw_texture = w_draw_texture;
    [[NSNotificationCenter defaultCenter] addObserverForName:UIApplicationDidReceiveMemoryWarningNotification object:nil queue:nil
                                                  usingBlock:^(NSNotification *n) { g_trim = true; }];
    return h;
}

void MGCanvasLayer(CAEAGLLayer *layer)
{
    pthread_mutex_lock(&g_lock);
    g_layer = layer;
    g_layer_no++;
    pthread_mutex_unlock(&g_lock);
}

BOOL MGCanvasShown(void) { return g_shown; }

void MGCanvasCovered(void) { shown(false); }

void MGCanvasHold(BOOL hold)
{
    if (hold) {
        const bool stopped = frame_stop(1000);
        g_held = true;
        if (!stopped) {
            MGLog(@"gpu: a frame took more than a second to end as Megler left the front");
            return;
        }
        if (g_ctx) {
            EAGLContext *was = [EAGLContext currentContext];
            [EAGLContext setCurrentContext:g_ctx];
            glFinish();
            [EAGLContext setCurrentContext:was];
        }
        pthread_mutex_unlock(&g_frame);
    } else {
        g_held = false;
        if (g_missed) {
            g_missed = false;
            MGLog(@"gpu: frames were not drawn while Megler was not in front: the window is drawn again");
            MGCALL0(megler_redraw);
        }
    }
}

CGImageRef MGCanvasShot(void)
{
    CGImageRef img = NULL;
    if (!g_shown || g_held || !frame_stop(1000)) return NULL;
    if (g_window && g_window->g) img = MGEGLTextureImage(g_window->g->pic.tex, g_window->w, g_window->h);
    pthread_mutex_unlock(&g_frame);
    return img;
}
