/*
 * Android's Canvas over CoreGraphics (MGGfx.h).
 *
 * A canvas is a CGBitmapContext over the bitmap's own memory: B, G, R, A premultiplied, the top row first, which is
 * CoreGraphics' "premultiplied first, 32-bit little-endian". Its base transform turns CoreGraphics' y-up into Android's
 * y-down, so that the drawing's coordinates are the bitmap's pixels. What is drawn is in the memory as soon as a call
 * returns: flush and touched have nothing to do.
 *
 * The matrix is the core's (set_matrix gives it whole) and is applied around each call: CoreGraphics keeps its CTM in
 * the graphics state together with the clip, and Android's save and restore keep the clip only. A clip is made in the
 * matrix of its moment and stays where it fell in pixels. A layer (save_layer) is a CoreGraphics transparency layer,
 * put onto the picture with the layer's alpha and blend at its restore.
 */
#import "MGGfx.h"

#import <CoreText/CoreText.h>
#import <ImageIO/ImageIO.h>
#import <MobileCoreServices/MobileCoreServices.h>
#import <UIKit/UIKit.h>

#include <libkern/OSAtomic.h>
#include <pthread.h>

#import "MGCore.h"
#import "MGEGL.h"

static NSString *g_fonts;
static CGColorSpaceRef g_rgb;

/* --------------------------------------------------------------- canvases */

#define MAX_DEPTH 512

typedef struct mgcanvas {
    CGContextRef cg;
    int width, height;
    CGAffineTransform m;               /* the drawing's coordinates to the bitmap's pixels (y down) */
    int depth;
    uint8_t layer[MAX_DEPTH];          /* whether the save at that depth opened a transparency layer */
} mgcanvas;

static void *g_canvas_new(void *user, void *pixels, int width, int height, int stride)
{
    mgcanvas *c = (mgcanvas *)calloc(1, sizeof(*c));
    c->cg = CGBitmapContextCreate(pixels, (size_t)width, (size_t)height, 8, (size_t)stride, g_rgb,
                                  kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
    if (!c->cg) {
        free(c);
        return NULL;
    }
    c->width = width;
    c->height = height;
    c->m = CGAffineTransformIdentity;
    CGContextTranslateCTM(c->cg, 0, height);
    CGContextScaleCTM(c->cg, 1, -1);
    return c;
}

static void g_canvas_free(void *user, void *canvas)
{
    mgcanvas *c = (mgcanvas *)canvas;
    if (!c) return;
    while (c->depth > 0) {
        if (c->depth <= MAX_DEPTH && c->layer[c->depth - 1]) CGContextEndTransparencyLayer(c->cg);
        CGContextRestoreGState(c->cg);
        c->depth--;
    }
    CGContextRelease(c->cg);
    free(c);
}

static void g_flush(void *user, void *canvas) { }
static void g_touched(void *user, void *canvas) { }

static CGBlendMode blend_of(int b)
{
    switch (b) {
    case MEGLER_GFX_BLEND_CLEAR: return kCGBlendModeClear;
    case MEGLER_GFX_BLEND_SRC: return kCGBlendModeCopy;
    case MEGLER_GFX_BLEND_DST_OVER: return kCGBlendModeDestinationOver;
    case MEGLER_GFX_BLEND_SRC_IN: return kCGBlendModeSourceIn;
    case MEGLER_GFX_BLEND_DST_IN: return kCGBlendModeDestinationIn;
    case MEGLER_GFX_BLEND_SRC_OUT: return kCGBlendModeSourceOut;
    case MEGLER_GFX_BLEND_DST_OUT: return kCGBlendModeDestinationOut;
    case MEGLER_GFX_BLEND_SRC_ATOP: return kCGBlendModeSourceAtop;
    case MEGLER_GFX_BLEND_DST_ATOP: return kCGBlendModeDestinationAtop;
    case MEGLER_GFX_BLEND_XOR: return kCGBlendModeXOR;
    case MEGLER_GFX_BLEND_PLUS: return kCGBlendModePlusLighter;
    case MEGLER_GFX_BLEND_MODULATE: return kCGBlendModeMultiply;
    case MEGLER_GFX_BLEND_SCREEN: return kCGBlendModeScreen;
    case MEGLER_GFX_BLEND_OVERLAY: return kCGBlendModeOverlay;
    case MEGLER_GFX_BLEND_DARKEN: return kCGBlendModeDarken;
    case MEGLER_GFX_BLEND_LIGHTEN: return kCGBlendModeLighten;
    default: return kCGBlendModeNormal;
    }
}

static void set_rgba(CGContextRef cg, uint32_t argb, bool fill, float alpha_times)
{
    CGFloat a = (CGFloat)((argb >> 24) & 255) / 255 * alpha_times, r = (CGFloat)((argb >> 16) & 255) / 255,
            g = (CGFloat)((argb >> 8) & 255) / 255, b = (CGFloat)(argb & 255) / 255;
    if (fill) CGContextSetRGBFillColor(cg, r, g, b, a);
    else CGContextSetRGBStrokeColor(cg, r, g, b, a);
}

static void g_save(void *user, void *canvas)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGContextSaveGState(c->cg);
    if (c->depth < MAX_DEPTH) c->layer[c->depth] = 0;
    c->depth++;
}

static void g_save_layer(void *user, void *canvas, const float *bounds, int alpha, int blend)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGContextSaveGState(c->cg);
    if (bounds) {
        /* The upright box round the bounds in the bitmap's pixels, as Android cuts a layer's clip. */
        CGRect r = CGRectApplyAffineTransform(CGRectMake(bounds[0], bounds[1], bounds[2] - bounds[0], bounds[3] - bounds[1]), c->m);
        CGContextClipToRect(c->cg, r);
    }
    /* A layer whose blend is DST draws nothing at its restore: put on with no alpha. */
    CGContextSetAlpha(c->cg, blend == MEGLER_GFX_BLEND_DST ? 0 : (CGFloat)alpha / 255);
    CGContextSetBlendMode(c->cg, blend_of(blend));
    CGContextBeginTransparencyLayer(c->cg, NULL);
    CGContextSetAlpha(c->cg, 1);
    CGContextSetBlendMode(c->cg, kCGBlendModeNormal);
    if (c->depth < MAX_DEPTH) c->layer[c->depth] = 1;
    c->depth++;
}

/* The blur of a layer is not made: such a layer is put on sharp, as megler.h allows. */
static void g_save_layer_blur(void *user, void *canvas, const float *bounds, int alpha, float rx, float ry, bool clamp)
{
    g_save_layer(user, canvas, bounds, alpha, MEGLER_GFX_BLEND_SRC_OVER);
}

static void g_restore(void *user, void *canvas)
{
    mgcanvas *c = (mgcanvas *)canvas;
    if (c->depth <= 0) return;
    c->depth--;
    if (c->depth < MAX_DEPTH && c->layer[c->depth]) CGContextEndTransparencyLayer(c->cg);
    CGContextRestoreGState(c->cg);
}

/* Android's matrix, row by row: scaleX, skewX, transX, skewY, scaleY, transY, and the perspective row (left out). */
static void g_set_matrix(void *user, void *canvas, const float *m)
{
    mgcanvas *c = (mgcanvas *)canvas;
    c->m = m ? CGAffineTransformMake(m[0], m[3], m[1], m[4], m[2], m[5]) : CGAffineTransformIdentity;
}

static CGMutablePathRef path_of(const float *p, int count)
{
    CGMutablePathRef path = CGPathCreateMutable();
    int i = 0;
    while (i < count) {
        int verb = (int)p[i++];
        switch (verb) {
        case MEGLER_GFX_PATH_MOVE:
            if (i + 2 > count) return path;
            CGPathMoveToPoint(path, NULL, p[i], p[i + 1]);
            i += 2;
            break;
        case MEGLER_GFX_PATH_LINE:
            if (i + 2 > count) return path;
            CGPathAddLineToPoint(path, NULL, p[i], p[i + 1]);
            i += 2;
            break;
        case MEGLER_GFX_PATH_QUAD:
            if (i + 4 > count) return path;
            CGPathAddQuadCurveToPoint(path, NULL, p[i], p[i + 1], p[i + 2], p[i + 3]);
            i += 4;
            break;
        case MEGLER_GFX_PATH_CUBIC:
            if (i + 6 > count) return path;
            CGPathAddCurveToPoint(path, NULL, p[i], p[i + 1], p[i + 2], p[i + 3], p[i + 4], p[i + 5]);
            i += 6;
            break;
        default:
            CGPathCloseSubpath(path);
            break;
        }
    }
    return path;
}

/* Clips to a shape given in the matrix of the moment; for a difference, everything of the bitmap but the shape. */
static void clip_to(mgcanvas *c, CGPathRef shape, bool even_odd, int op)
{
    CGContextRef cg = c->cg;
    if (op == MEGLER_GFX_CLIP_DIFFERENCE) {
        CGMutablePathRef p = CGPathCreateMutable();
        CGPathAddRect(p, NULL, CGRectMake(-1, -1, c->width + 2, c->height + 2));
        CGPathAddPath(p, &c->m, shape);
        CGContextAddPath(cg, p);
        CGContextEOClip(cg);
        CGPathRelease(p);
        return;
    }
    {
        CGMutablePathRef p = CGPathCreateMutable();
        CGPathAddPath(p, &c->m, shape);
        CGContextAddPath(cg, p);
        if (even_odd) CGContextEOClip(cg);
        else CGContextClip(cg);
        CGPathRelease(p);
    }
}

static void g_clip_rect(void *user, void *canvas, float left, float top, float right, float bottom, int op)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGMutablePathRef p = CGPathCreateMutable();
    CGPathAddRect(p, NULL, CGRectMake(left, top, right - left, bottom - top));
    clip_to(c, p, false, op);
    CGPathRelease(p);
}

static void g_clip_path(void *user, void *canvas, const float *path, int count, int fill, int op)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGMutablePathRef p = path_of(path, count);
    if (CGPathIsEmpty(p) && op == MEGLER_GFX_CLIP_INTERSECT) CGPathAddRect(p, NULL, CGRectZero);
    clip_to(c, p, fill == MEGLER_GFX_EVEN_ODD, op);
    CGPathRelease(p);
}

static void g_draw_color(void *user, void *canvas, uint32_t color, int blend)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGContextSaveGState(c->cg);
    CGContextSetBlendMode(c->cg, blend_of(blend));
    set_rgba(c->cg, color, true, 1);
    CGContextFillRect(c->cg, CGContextGetClipBoundingBox(c->cg));
    CGContextRestoreGState(c->cg);
}

/* ---------------------------------------------------------------- shaders */

enum { SH_LINEAR, SH_RADIAL, SH_SWEEP, SH_BITMAP };

typedef struct mgshader {
    int kind, tile;
    CGGradientRef gradient;
    CGPoint p0, p1;
    CGFloat radius;
    CGImageRef image;
    CGAffineTransform m;
    uint32_t first_color;
    uint32_t *table;                   /* linear, radial: 256 colours along it, premultiplied B, G, R, A (MGGfxShaderGradient) */
    unsigned serial;
    uint32_t id, version;              /* SH_BITMAP: the bitmap's */
} mgshader;

/* The colours from 0 to 1 in 256 steps: between two stops as they stand, premultiplied afterwards (megler.h, SHADERS). */
static uint32_t *table_of(const uint32_t *colors, const float *positions, int count)
{
    uint32_t *table = (uint32_t *)malloc(256 * sizeof(uint32_t));
    int i, k = 0, n;
    if (!table) return NULL;
    for (i = 0; i < 256; i++) {
        const float t = (float)i / 255;
        float at, next, f, v[4];
        while (k < count - 1 && (positions ? positions[k + 1] : (float)(k + 1) / (count - 1)) <= t) k++;
        at = positions ? positions[k] : (float)k / (count - 1);
        if (k == count - 1 || t <= at) {
            f = 0;
        } else {
            next = positions ? positions[k + 1] : (float)(k + 1) / (count - 1);
            f = next > at ? (t - at) / (next - at) : 0;
        }
        for (n = 0; n < 4; n++) {
            const float a = (float)((colors[k] >> (8 * n)) & 255), b = k < count - 1 ? (float)((colors[k + 1] >> (8 * n)) & 255) : a;
            v[n] = a + (b - a) * f;
        }
        for (n = 0; n < 3; n++) v[n] = v[n] * v[3] / 255;
        table[i] = (uint32_t)(v[0] + 0.5f) | (uint32_t)(v[1] + 0.5f) << 8 | (uint32_t)(v[2] + 0.5f) << 16 | (uint32_t)(v[3] + 0.5f) << 24;
    }
    return table;
}

static unsigned next_serial(void)
{
    static volatile int32_t n;
    return (unsigned)OSAtomicIncrement32(&n);
}

static CGGradientRef gradient_of(const uint32_t *colors, const float *positions, int count)
{
    CGFloat *comps = (CGFloat *)malloc(sizeof(CGFloat) * 4 * (size_t)count), *locs = (CGFloat *)malloc(sizeof(CGFloat) * (size_t)count);
    CGGradientRef g;
    int i;
    for (i = 0; i < count; i++) {
        comps[4 * i] = (CGFloat)((colors[i] >> 16) & 255) / 255;
        comps[4 * i + 1] = (CGFloat)((colors[i] >> 8) & 255) / 255;
        comps[4 * i + 2] = (CGFloat)(colors[i] & 255) / 255;
        comps[4 * i + 3] = (CGFloat)((colors[i] >> 24) & 255) / 255;
        locs[i] = positions ? positions[i] : (CGFloat)i / (count - 1);
    }
    g = CGGradientCreateWithColorComponents(g_rgb, comps, locs, (size_t)count);
    free(comps);
    free(locs);
    return g;
}

static void *g_shader_linear(void *user, float x0, float y0, float x1, float y1, const uint32_t *colors, const float *positions, int count, int tile)
{
    mgshader *s = (mgshader *)calloc(1, sizeof(*s));
    s->kind = SH_LINEAR;
    s->tile = tile;
    s->gradient = gradient_of(colors, positions, count);
    s->p0 = CGPointMake(x0, y0);
    s->p1 = CGPointMake(x1, y1);
    s->m = CGAffineTransformIdentity;
    s->first_color = colors[0];
    s->table = table_of(colors, positions, count);
    s->serial = next_serial();
    return s;
}

static void *g_shader_radial(void *user, float cx, float cy, float radius, const uint32_t *colors, const float *positions, int count, int tile)
{
    mgshader *s = (mgshader *)calloc(1, sizeof(*s));
    s->kind = SH_RADIAL;
    s->tile = tile;
    s->gradient = gradient_of(colors, positions, count);
    s->p0 = CGPointMake(cx, cy);
    s->radius = radius;
    s->m = CGAffineTransformIdentity;
    s->first_color = colors[0];
    s->table = table_of(colors, positions, count);
    s->serial = next_serial();
    return s;
}

/* A sweep is drawn as many narrow wedges, each its colour along the turn. */
static void *g_shader_sweep(void *user, float cx, float cy, const uint32_t *colors, const float *positions, int count)
{
    mgshader *s = (mgshader *)calloc(1, sizeof(*s));
    s->kind = SH_SWEEP;
    s->gradient = gradient_of(colors, positions, count);
    s->p0 = CGPointMake(cx, cy);
    s->m = CGAffineTransformIdentity;
    s->first_color = colors[0];
    {
        /* The colours by angle are kept as a 1x256 strip, read back per wedge. */
        uint8_t *strip = (uint8_t *)calloc(256, 4);
        CGContextRef sc = CGBitmapContextCreate(strip, 256, 1, 8, 1024, g_rgb, kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big);
        CGContextDrawLinearGradient(sc, s->gradient, CGPointMake(0, 0), CGPointMake(256, 0),
                                    kCGGradientDrawsBeforeStartLocation | kCGGradientDrawsAfterEndLocation);
        s->image = CGBitmapContextCreateImage(sc);
        CGContextRelease(sc);
        free(strip);
    }
    return s;
}

static CGImageRef image_of(const megler_gfx_image *im, bool copy)
{
    CGDataProviderRef dp;
    CGImageRef img;
    size_t bytes = (size_t)im->stride * (size_t)im->height;
    if (copy) {
        CFDataRef d = CFDataCreate(NULL, (const UInt8 *)im->pixels, (CFIndex)bytes);
        dp = CGDataProviderCreateWithCFData(d);
        CFRelease(d);
    } else {
        dp = CGDataProviderCreateWithData(NULL, im->pixels, bytes, NULL);
    }
    img = CGImageCreate((size_t)im->width, (size_t)im->height, 8, 32, (size_t)im->stride, g_rgb,
                        kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little, dp, NULL, false, kCGRenderingIntentDefault);
    CGDataProviderRelease(dp);
    return img;
}

static void *g_shader_bitmap(void *user, const megler_gfx_image *image, int tile)
{
    mgshader *s = (mgshader *)calloc(1, sizeof(*s));
    s->kind = SH_BITMAP;
    s->tile = tile;
    s->image = image_of(image, true);
    s->m = CGAffineTransformIdentity;
    s->id = image->id;
    s->version = image->version;
    return s;
}

static void g_shader_matrix(void *user, void *shader, const float *m)
{
    mgshader *s = (mgshader *)shader;
    if (s) s->m = m ? CGAffineTransformMake(m[0], m[3], m[1], m[4], m[2], m[5]) : CGAffineTransformIdentity;
}

static void g_shader_free(void *user, void *shader)
{
    mgshader *s = (mgshader *)shader;
    if (!s) return;
    if (s->gradient) CGGradientRelease(s->gradient);
    if (s->image) CGImageRelease(s->image);
    free(s->table);
    free(s);
}

/* The drawing's coordinates to the shader's own, row by row. */
static bool inverse_of(const mgshader *s, double *inv)
{
    CGAffineTransform i;
    if (s->m.a * s->m.d - s->m.b * s->m.c == 0) return false;
    i = CGAffineTransformInvert(s->m);
    inv[0] = i.a, inv[1] = i.c, inv[2] = i.tx, inv[3] = i.b, inv[4] = i.d, inv[5] = i.ty;
    return true;
}

bool MGGfxShaderGradient(const void *shader, MGGradient *out)
{
    const mgshader *s = (const mgshader *)shader;
    if (!s || !s->table || (s->kind != SH_LINEAR && s->kind != SH_RADIAL) || !inverse_of(s, out->inv)) return false;
    out->kind = s->kind == SH_LINEAR ? MG_GRADIENT_LINEAR : MG_GRADIENT_RADIAL;
    out->tile = s->tile;
    out->a = s->p0.x;
    out->b = s->p0.y;
    out->c = s->kind == SH_LINEAR ? s->p1.x : s->radius;
    out->d = s->kind == SH_LINEAR ? s->p1.y : 0;
    out->table = s->table;
    out->serial = s->serial;
    return true;
}

bool MGGfxShaderPattern(const void *shader, MGPattern *out)
{
    const mgshader *s = (const mgshader *)shader;
    if (!s || s->kind != SH_BITMAP || !s->id || !inverse_of(s, out->inv)) return false;
    out->id = s->id;
    out->version = s->version;
    out->tile = s->tile;
    return true;
}

/* Fills the clip with a shader, the CTM being the drawing's (canvas matrix applied). */
static void fill_shader(CGContextRef cg, mgshader *s, CGRect clip_box)
{
    CGContextConcatCTM(cg, s->m);
    switch (s->kind) {
    case SH_LINEAR:
        CGContextDrawLinearGradient(cg, s->gradient, s->p0, s->p1, kCGGradientDrawsBeforeStartLocation | kCGGradientDrawsAfterEndLocation);
        break;
    case SH_RADIAL:
        CGContextDrawRadialGradient(cg, s->gradient, s->p0, 0, s->p0, s->radius, kCGGradientDrawsBeforeStartLocation | kCGGradientDrawsAfterEndLocation);
        break;
    case SH_SWEEP: {
        /* 180 wedges; the radius reaches every corner of what may be drawn. */
        uint8_t px[4];
        CGContextRef probe = CGBitmapContextCreate(px, 1, 1, 8, 4, g_rgb, kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big);
        CGFloat r = 4096;
        int i;
        for (i = 0; i < 180; i++) {
            CGFloat a0 = (CGFloat)i / 180 * 2 * M_PI, a1 = (CGFloat)(i + 1.5) / 180 * 2 * M_PI;
            CGMutablePathRef w = CGPathCreateMutable();
            CGPathMoveToPoint(w, NULL, s->p0.x, s->p0.y);
            CGPathAddLineToPoint(w, NULL, s->p0.x + cos(a0) * r, s->p0.y + sin(a0) * r);
            CGPathAddLineToPoint(w, NULL, s->p0.x + cos(a1) * r, s->p0.y + sin(a1) * r);
            CGPathCloseSubpath(w);
            CGContextDrawImage(probe, CGRectMake(-(CGFloat)i * 256 / 180, 0, 256, 1), s->image);
            CGContextSetRGBFillColor(cg, px[0] / 255.0, px[1] / 255.0, px[2] / 255.0, px[3] / 255.0);
            CGContextAddPath(cg, w);
            CGContextFillPath(cg);
            CGPathRelease(w);
        }
        CGContextRelease(probe);
        break;
    }
    case SH_BITMAP: {
        CGFloat w = (CGFloat)CGImageGetWidth(s->image), h = (CGFloat)CGImageGetHeight(s->image);
        /* Images are drawn bottom up by CoreGraphics: turned over within their own rectangle. */
        CGContextTranslateCTM(cg, 0, h);
        CGContextScaleCTM(cg, 1, -1);
        if (s->tile == MEGLER_GFX_TILE_CLAMP) CGContextDrawImage(cg, CGRectMake(0, 0, w, h), s->image);
        else CGContextDrawTiledImage(cg, CGRectMake(0, 0, w, h), s->image);
        break;
    }
    }
}

/* ----------------------------------------------------------------- shapes */

static void stroke_setup(CGContextRef cg, const megler_gfx_paint *p)
{
    static const CGLineCap caps[] = { kCGLineCapButt, kCGLineCapRound, kCGLineCapSquare };
    static const CGLineJoin joins[] = { kCGLineJoinMiter, kCGLineJoinRound, kCGLineJoinBevel };
    CGContextSetLineWidth(cg, p->stroke_width);
    CGContextSetLineCap(cg, caps[p->cap < 3 ? p->cap : 0]);
    CGContextSetLineJoin(cg, joins[p->join < 3 ? p->join : 0]);
    CGContextSetMiterLimit(cg, p->miter_limit);
}

/* A paint's shadow, through the matrix (CoreGraphics takes the offset in the bitmap's space, y up). */
static void shadow_setup(mgcanvas *c, const megler_gfx_paint *p)
{
    CGSize off;
    CGFloat scale, a;
    uint32_t sc = p->shadow_color;
    if (p->shadow_radius <= 0) return;
    off = CGSizeApplyAffineTransform(CGSizeMake(p->shadow_dx, p->shadow_dy), c->m);
    scale = sqrt(fabs(c->m.a * c->m.d - c->m.b * c->m.c));
    a = ((sc >> 24) & 255) < 255 ? ((sc >> 24) & 255) / 255.0 : ((p->color >> 24) & 255) / 255.0;
    {
        CGFloat comps[4] = { ((sc >> 16) & 255) / 255.0, ((sc >> 8) & 255) / 255.0, (sc & 255) / 255.0, a };
        CGColorRef col = CGColorCreate(g_rgb, comps);
        CGContextSetShadowWithColor(c->cg, CGSizeMake(off.width, -off.height), (0.57735f * p->shadow_radius + 0.5f) * 2 * scale, col);
        CGColorRelease(col);
    }
}

static void draw_shape(mgcanvas *c, CGPathRef shape, bool even_odd, const megler_gfx_paint *p, void *shader)
{
    CGContextRef cg = c->cg;
    mgshader *s = (mgshader *)shader;
    bool fill = p->style != MEGLER_GFX_STROKE, stroke = p->style != MEGLER_GFX_FILL;
    CGContextSaveGState(cg);
    CGContextSetShouldAntialias(cg, (p->flags & MEGLER_GFX_ANTI_ALIAS) != 0);
    CGContextSetBlendMode(cg, blend_of(p->blend));
    shadow_setup(c, p);
    CGContextConcatCTM(cg, c->m);
    stroke_setup(cg, p);
    if (!s) {
        set_rgba(cg, p->color, true, 1);
        set_rgba(cg, p->color, false, 1);
        CGContextAddPath(cg, shape);
        CGContextDrawPath(cg, fill && stroke ? (even_odd ? kCGPathEOFillStroke : kCGPathFillStroke)
                              : fill ? (even_odd ? kCGPathEOFill : kCGPathFill) : kCGPathStroke);
    } else {
        int pass;
        CGContextSetAlpha(cg, ((p->color >> 24) & 255) / 255.0);
        for (pass = 0; pass < 2; pass++) {
            if ((pass == 0 && !fill) || (pass == 1 && !stroke)) continue;
            CGContextSaveGState(cg);
            CGContextAddPath(cg, shape);
            if (pass == 1) CGContextReplacePathWithStrokedPath(cg);
            if (pass == 0 && even_odd) CGContextEOClip(cg);
            else CGContextClip(cg);
            fill_shader(cg, s, CGContextGetClipBoundingBox(cg));
            CGContextRestoreGState(cg);
        }
    }
    CGContextRestoreGState(cg);
}

static void g_draw_rect(void *user, void *canvas, float l, float t, float r, float b, const megler_gfx_paint *p, void *shader)
{
    CGMutablePathRef path = CGPathCreateMutable();
    CGPathAddRect(path, NULL, CGRectMake(l, t, r - l, b - t));
    draw_shape((mgcanvas *)canvas, path, false, p, shader);
    CGPathRelease(path);
}

static void g_draw_round_rect(void *user, void *canvas, float l, float t, float r, float b, float rx, float ry, const megler_gfx_paint *p, void *shader)
{
    CGMutablePathRef path = CGPathCreateMutable();
    CGFloat w = r - l, h = b - t;
    rx = rx * 2 > w ? w / 2 : rx;
    ry = ry * 2 > h ? h / 2 : ry;
    /* (CGPathAddRoundedRect is iOS 7's: the corners are drawn by hand.) */
    CGPathMoveToPoint(path, NULL, l + rx, t);
    CGPathAddLineToPoint(path, NULL, r - rx, t);
    CGPathAddCurveToPoint(path, NULL, r - rx * 0.4477f, t, r, t + ry * 0.4477f, r, t + ry);
    CGPathAddLineToPoint(path, NULL, r, b - ry);
    CGPathAddCurveToPoint(path, NULL, r, b - ry * 0.4477f, r - rx * 0.4477f, b, r - rx, b);
    CGPathAddLineToPoint(path, NULL, l + rx, b);
    CGPathAddCurveToPoint(path, NULL, l + rx * 0.4477f, b, l, b - ry * 0.4477f, l, b - ry);
    CGPathAddLineToPoint(path, NULL, l, t + ry);
    CGPathAddCurveToPoint(path, NULL, l, t + ry * 0.4477f, l + rx * 0.4477f, t, l + rx, t);
    CGPathCloseSubpath(path);
    draw_shape((mgcanvas *)canvas, path, false, p, shader);
    CGPathRelease(path);
}

static void g_draw_oval(void *user, void *canvas, float l, float t, float r, float b, const megler_gfx_paint *p, void *shader)
{
    CGMutablePathRef path = CGPathCreateMutable();
    CGPathAddEllipseInRect(path, NULL, CGRectMake(l, t, r - l, b - t));
    draw_shape((mgcanvas *)canvas, path, false, p, shader);
    CGPathRelease(path);
}

static void g_draw_path(void *user, void *canvas, const float *path, int count, int fill, const megler_gfx_paint *p, void *shader)
{
    CGMutablePathRef cp = path_of(path, count);
    draw_shape((mgcanvas *)canvas, cp, fill == MEGLER_GFX_EVEN_ODD, p, shader);
    CGPathRelease(cp);
}

static void g_draw_bitmap(void *user, void *canvas, const megler_gfx_image *image, const float *src, const float *dst, const megler_gfx_paint *p)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGContextRef cg = c->cg;
    CGImageRef full = image_of(image, false), part;
    CGRect s = CGRectMake(src[0], src[1], src[2] - src[0], src[3] - src[1]), d = CGRectMake(dst[0], dst[1], dst[2] - dst[0], dst[3] - dst[1]);
    bool whole = s.origin.x == 0 && s.origin.y == 0 && s.size.width == image->width && s.size.height == image->height;
    part = whole ? CGImageRetain(full) : CGImageCreateWithImageInRect(full, CGRectIntegral(s));
    CGImageRelease(full);
    if (!part) return;
    CGContextSaveGState(cg);
    CGContextSetShouldAntialias(cg, (p->flags & MEGLER_GFX_ANTI_ALIAS) != 0);
    CGContextSetInterpolationQuality(cg, (p->flags & MEGLER_GFX_FILTER_BITMAP) ? kCGInterpolationDefault : kCGInterpolationNone);
    CGContextSetBlendMode(cg, blend_of(p->blend));
    CGContextSetAlpha(cg, ((p->color >> 24) & 255) / 255.0);
    shadow_setup(c, p);
    CGContextConcatCTM(cg, c->m);
    CGContextTranslateCTM(cg, d.origin.x, d.origin.y + d.size.height);
    CGContextScaleCTM(cg, 1, -1);
    if (p->filter_mode == MEGLER_GFX_BLEND_SRC_IN || p->filter_mode == MEGLER_GFX_BLEND_SRC_ATOP || p->filter_mode == MEGLER_GFX_BLEND_MODULATE) {
        /* The common tint (an icon in the filter's colour): the picture's alpha as a mask, filled with the colour. */
        CGContextClipToMask(cg, CGRectMake(0, 0, d.size.width, d.size.height), part);
        set_rgba(cg, p->filter_color, true, 1);
        CGContextFillRect(cg, CGRectMake(0, 0, d.size.width, d.size.height));
    } else {
        CGContextDrawImage(cg, CGRectMake(0, 0, d.size.width, d.size.height), part);
    }
    CGContextRestoreGState(cg);
    CGImageRelease(part);
}

/* ------------------------------------------------------------------- text */

typedef struct mgface {
    CGFontRef font;
    CTFontRef system;                  /* where no file of Android's is there: the system's own face */
    int kind;                          /* 0 sans, 1 serif, 2 mono, 3 condensed, 4 cursive, 5 the app's own */
    int weight;
    bool italic, fake_bold, slant;
} mgface;

static pthread_mutex_t g_text_lock = PTHREAD_MUTEX_INITIALIZER;
static NSMutableDictionary *g_files;   /* file name -> CGFont, as NSValue */
static mgface *g_default;

static CGFontRef font_file(NSString *name)
{
    NSValue *v;
    CGFontRef f = NULL;
    if (!g_fonts) return NULL;
    if (!g_files) g_files = [NSMutableDictionary dictionary];
    v = g_files[name];
    if (v) return (CGFontRef)[v pointerValue];
    {
        NSString *path = [g_fonts stringByAppendingPathComponent:name];
        CGDataProviderRef dp = CGDataProviderCreateWithFilename([path fileSystemRepresentation]);
        if (dp) {
            f = CGFontCreateWithDataProvider(dp);
            CGDataProviderRelease(dp);
        }
    }
    g_files[name] = [NSValue valueWithPointer:f];
    return f;
}

static mgface *face_for(int kind, int weight, bool italic)
{
    static const struct { int max; const char *name; } roboto[] = {
        { 150, "Thin" }, { 350, "Light" }, { 450, "Regular" }, { 600, "Medium" }, { 800, "Bold" }, { 1000, "Black" } };
    static const struct { int max; const char *name; } condensed[] = { { 350, "Light" }, { 450, "Regular" }, { 600, "Medium" }, { 1000, "Bold" } };
    mgface *f = (mgface *)calloc(1, sizeof(*f));
    NSString *file = nil;
    size_t i;
    f->kind = kind;
    f->weight = weight;
    f->italic = italic;
    if (kind == 2) {
        file = @"DroidSansMono.ttf";
        f->fake_bold = weight >= 600;
        f->slant = italic;
    } else if (kind == 1) {
        file = [NSString stringWithFormat:@"NotoSerif-%@%@.ttf", weight >= 600 ? @"Bold" : (italic ? @"" : @"Regular"), italic ? @"Italic" : @""];
    } else if (kind == 4) {
        file = weight >= 600 ? @"DancingScript-Bold.ttf" : @"DancingScript-Regular.ttf";
    } else if (kind == 3) {
        for (i = 0; i < sizeof(condensed) / sizeof(condensed[0]); i++)
            if (weight <= condensed[i].max) break;
        file = [NSString stringWithFormat:@"RobotoCondensed-%s%@.ttf", italic && !strcmp(condensed[i].name, "Regular") ? "" : condensed[i].name, italic ? @"Italic" : @""];
    } else {
        for (i = 0; i < sizeof(roboto) / sizeof(roboto[0]); i++)
            if (weight <= roboto[i].max) break;
        file = [NSString stringWithFormat:@"Roboto-%s%@.ttf", italic && !strcmp(roboto[i].name, "Regular") ? "" : roboto[i].name, italic ? @"Italic" : @""];
    }
    f->font = font_file(file);
    if (f->font) CGFontRetain(f->font);
    else {
        /* No file of Android's: the system's Helvetica (or Courier, Times) at the nearest of its weights. */
        NSString *name = kind == 2 ? @"Courier" : kind == 1 ? @"TimesNewRomanPSMT" : weight >= 600 ? @"Helvetica-Bold" : @"Helvetica";
        f->system = CTFontCreateWithName((__bridge CFStringRef)name, 12, NULL);
        f->slant = italic;
    }
    return f;
}

static void *g_typeface_create(void *user, const char *family, int generic, int weight, bool italic)
{
    /* (face_for's strings: the core's threads have no pool of their own.) */
    @autoreleasepool {
    int kind = generic == MEGLER_GFX_MONOSPACE ? 2 : generic == MEGLER_GFX_SERIF ? 1 : 0;
    mgface *f;
    if (family && strstr(family, "condensed")) kind = 3;
    if (family && (!strcmp(family, "cursive") || strstr(family, "casual"))) kind = 4;
    pthread_mutex_lock(&g_text_lock);
    f = face_for(kind, weight, italic);
    pthread_mutex_unlock(&g_text_lock);
    return f;
    }
}

static void *g_typeface_derive(void *user, void *typeface, int weight, bool italic)
{
    @autoreleasepool {
    mgface *base = typeface ? (mgface *)typeface : NULL, *f;
    pthread_mutex_lock(&g_text_lock);
    if (base && base->kind == 5) {
        f = (mgface *)calloc(1, sizeof(*f));
        *f = *base;
        CGFontRetain(f->font);
        f->fake_bold = weight >= 600 && base->weight < 600;
        f->slant = italic && !base->italic;
    } else {
        f = face_for(base ? base->kind : 0, weight, italic);
    }
    pthread_mutex_unlock(&g_text_lock);
    return f;
    }
}

static void *g_typeface_from_data(void *user, const void *data, size_t size)
{
    CFDataRef d = CFDataCreate(NULL, (const UInt8 *)data, (CFIndex)size);
    CGDataProviderRef dp = CGDataProviderCreateWithCFData(d);
    CGFontRef font = CGFontCreateWithDataProvider(dp);
    mgface *f;
    CGDataProviderRelease(dp);
    CFRelease(d);
    if (!font) return NULL;
    f = (mgface *)calloc(1, sizeof(*f));
    f->font = font;
    f->kind = 5;
    f->weight = 400;
    return f;
}

/* A face at a size, its width scaled and its glyphs slanted as the paint says; cached, as the measuring calls come often. */
static CTFontRef ct_font(mgface *f, const megler_gfx_paint *p)
{
    static struct { mgface *f; float size, scale, skew; CTFontRef font; } cache[16];
    static int next;
    CGAffineTransform m;
    CTFontRef font;
    float skew;
    int i;
    if (!f) {
        if (!g_default) g_default = face_for(0, 400, false);
        f = g_default;
    }
    skew = p->text_skew_x + (f->slant ? -0.25f : 0);
    for (i = 0; i < 16; i++)
        if (cache[i].f == f && cache[i].size == p->text_size && cache[i].scale == p->text_scale_x && cache[i].skew == skew) return cache[i].font;
    /* The glyphs drawn y up in CoreText's space: a lean to the right as Android's negative skew means it. */
    m = CGAffineTransformMake(p->text_scale_x, 0, -skew, 1, 0, 0);
    font = f->font ? CTFontCreateWithGraphicsFont(f->font, p->text_size, &m, NULL) : CTFontCreateCopyWithAttributes(f->system, p->text_size, &m, NULL);
    i = next++ % 16;
    if (cache[i].font) CFRelease(cache[i].font);
    cache[i].f = f;
    cache[i].size = p->text_size;
    cache[i].scale = p->text_scale_x;
    cache[i].skew = skew;
    cache[i].font = font;
    return font;
}

/* The text as CoreText is to have it: controls and what Android draws nothing for made zero-width spaces, a tab a space. */
static CFStringRef text_of(const uint16_t *text, int count)
{
    unichar *u = (unichar *)malloc(sizeof(unichar) * (size_t)(count > 0 ? count : 1));
    CFStringRef s;
    int i;
    for (i = 0; i < count; i++) {
        unichar ch = text[i];
        if (ch == '\t') ch = ' ';
        else if (ch < 0x20 || (ch >= 0x7F && ch <= 0x9F)) ch = 0x200B;
        u[i] = ch;
    }
    s = CFStringCreateWithCharacters(NULL, u, count);
    free(u);
    return s;
}

/*
 * The attributes a text is laid out with (the caller releases them). Made and let go of by hand: the core's threads, which
 * measure and draw every text, have no autorelease pool, and an object left to one stays, with its font, till the thread ends.
 */
static CFDictionaryRef attributes_of(const megler_gfx_paint *p, void *typeface, bool spaced)
{
    CFMutableDictionaryRef d = CFDictionaryCreateMutable(NULL, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    CFDictionarySetValue(d, kCTFontAttributeName, ct_font((mgface *)typeface, p));
    CFDictionarySetValue(d, kCTForegroundColorFromContextAttributeName, kCFBooleanTrue);
    if (spaced && p->letter_spacing != 0) {
        const float kern = p->letter_spacing * p->text_size * p->text_scale_x;
        CFNumberRef n = CFNumberCreate(NULL, kCFNumberFloatType, &kern);
        CFDictionarySetValue(d, kCTKernAttributeName, n);
        CFRelease(n);
    }
    return d;
}

static CTLineRef line_of(const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface)
{
    CFStringRef s = text_of(text, count);
    CFDictionaryRef attrs = attributes_of(p, typeface, true);
    CFAttributedStringRef as = CFAttributedStringCreate(NULL, s, attrs);
    CTLineRef line = CTLineCreateWithAttributedString(as);
    CFRelease(as);
    CFRelease(attrs);
    CFRelease(s);
    return line;
}

/*
 * The lines made last, kept: the framework measures a text several times over as it lays it out, and the render thread then
 * draws it in frame after frame, and a line of CoreText's is a tenth of a millisecond and more to make on an iPad 2. Known by
 * the text and what of the paint has a say in where its glyphs go. All of it under g_text_lock; an entry in use by a drawing
 * (MGGfxTextRun) is let go of after it.
 */
typedef struct mgline {
    struct mgline *next;               /* in its bucket */
    uint32_t hash, used;
    int count, users;
    bool dropped;                      /* out of the table: freed with its last user */
    void *face;
    float size, scale, skew, spacing;
    CTLineRef line;
    float width;
    int glyphs;                        /* -1: not asked for yet, -2: not to be drawn glyph by glyph */
    MGGlyphAt *at;
    uint16_t text[];
} mgline;
#define LINES 512
#define LINE_TEXT 400                  /* longer ones are made each time */
static mgline *g_lines[256];
static int g_nlines;
static uint32_t g_line_clock;

static void line_free(mgline *l)
{
    if (l->line) CFRelease(l->line);
    free(l->at);
    free(l);
}

/* Out of the table: the oldest half, or all of them. */
static void lines_drop(bool all)
{
    int i;
    for (i = 0; i < 256; i++) {
        mgline **at = &g_lines[i];
        while (*at) {
            mgline *l = *at;
            if (!all && g_line_clock - l->used < LINES / 2) {
                at = &l->next;
                continue;
            }
            *at = l->next;
            g_nlines--;
            if (l->users) l->dropped = true;
            else line_free(l);
        }
    }
}

/* The text's line, its user counted (line_let). */
static mgline *line_kept(const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface)
{
    uint32_t h = 2166136261u, bits;
    mgline *l;
    int i;
    for (i = 0; i < count; i++) h = (h ^ text[i]) * 16777619u;
    memcpy(&bits, &p->text_size, 4);
    h = (h ^ bits) * 16777619u;
    h = (h ^ (uint32_t)(uintptr_t)typeface) * 16777619u;
    h ^= h >> 15;
    if (count <= LINE_TEXT)
        for (l = g_lines[h & 255]; l; l = l->next)
            if (l->hash == h && l->count == count && l->face == typeface && l->size == p->text_size && l->scale == p->text_scale_x && l->skew == p->text_skew_x &&
                l->spacing == p->letter_spacing && !memcmp(l->text, text, sizeof(uint16_t) * (size_t)count)) {
                l->used = ++g_line_clock;
                l->users++;
                return l;
            }
    l = (mgline *)calloc(1, sizeof(*l) + sizeof(uint16_t) * (size_t)count);
    if (!l) return NULL;
    l->line = line_of(text, count, p, typeface);
    l->width = (float)CTLineGetTypographicBounds(l->line, NULL, NULL, NULL);
    l->hash = h;
    l->count = count;
    l->face = typeface;
    l->size = p->text_size;
    l->scale = p->text_scale_x;
    l->skew = p->text_skew_x;
    l->spacing = p->letter_spacing;
    l->glyphs = -1;
    l->used = ++g_line_clock;
    l->users = 1;
    memcpy(l->text, text, sizeof(uint16_t) * (size_t)count);
    if (count > LINE_TEXT) {
        l->dropped = true;
        return l;
    }
    if (g_nlines >= LINES) lines_drop(false);
    l->next = g_lines[h & 255];
    g_lines[h & 255] = l;
    g_nlines++;
    return l;
}

static void line_let(mgline *l)
{
    if (l && --l->users == 0 && l->dropped) line_free(l);
}

static float g_text_measure(void *user, const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface)
{
    mgline *l;
    float w = 0;
    if (count <= 0) return 0;
    pthread_mutex_lock(&g_text_lock);
    if ((l = line_kept(text, count, p, typeface)) != NULL) w = l->width;
    line_let(l);
    pthread_mutex_unlock(&g_text_lock);
    return w;
}

static float g_text_metrics(void *user, const megler_gfx_paint *p, void *typeface, float *out)
{
    CTFontRef font;
    CGRect box;
    float asc, desc, lead;
    pthread_mutex_lock(&g_text_lock);
    font = ct_font((mgface *)typeface, p);
    asc = (float)CTFontGetAscent(font);
    desc = (float)CTFontGetDescent(font);
    lead = (float)CTFontGetLeading(font);
    box = CTFontGetBoundingBox(font);
    pthread_mutex_unlock(&g_text_lock);
    out[0] = -(float)(box.origin.y + box.size.height);
    out[1] = -asc;
    out[2] = desc;
    out[3] = -(float)box.origin.y;
    out[4] = lead;
    if (out[0] > out[1]) out[0] = out[1];
    if (out[3] < out[2]) out[3] = out[2];
    return asc + desc + lead;
}

static void g_text_bounds(void *user, const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface, float *out)
{
    static CGContextRef scratch;
    CTLineRef line;
    CGRect r;
    float grow = p->style != MEGLER_GFX_FILL ? p->stroke_width / 2 : 0;
    out[0] = out[1] = out[2] = out[3] = 0;
    if (count <= 0) return;
    pthread_mutex_lock(&g_text_lock);
    if (!scratch) {
        static uint8_t px[4];
        scratch = CGBitmapContextCreate(px, 1, 1, 8, 4, g_rgb, kCGImageAlphaPremultipliedLast);
    }
    line = line_of(text, count, p, typeface);
    CGContextSetTextPosition(scratch, 0, 0);
    r = CTLineGetImageBounds(line, scratch);
    CFRelease(line);
    pthread_mutex_unlock(&g_text_lock);
    if (CGRectIsNull(r) || r.size.width <= 0) return;
    out[0] = (float)r.origin.x - grow;
    out[1] = -(float)(r.origin.y + r.size.height) - grow;
    out[2] = (float)(r.origin.x + r.size.width) + grow;
    out[3] = -(float)r.origin.y + grow;
}

static void g_text_widths(void *user, const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface, float *out)
{
    mgline *line;
    CFArrayRef runs;
    CFIndex r, nr;
    memset(out, 0, sizeof(float) * (size_t)(count > 0 ? count : 0));
    if (count <= 0) return;
    pthread_mutex_lock(&g_text_lock);
    if (!(line = line_kept(text, count, p, typeface))) {
        pthread_mutex_unlock(&g_text_lock);
        return;
    }
    runs = CTLineGetGlyphRuns(line->line);
    nr = CFArrayGetCount(runs);
    for (r = 0; r < nr; r++) {
        CTRunRef run = (CTRunRef)CFArrayGetValueAtIndex(runs, r);
        CFIndex n = CTRunGetGlyphCount(run), i;
        CGSize *adv = (CGSize *)malloc(sizeof(CGSize) * (size_t)(n ? n : 1));
        CFIndex *idx = (CFIndex *)malloc(sizeof(CFIndex) * (size_t)(n ? n : 1));
        CTRunGetAdvances(run, CFRangeMake(0, 0), adv);
        CTRunGetStringIndices(run, CFRangeMake(0, 0), idx);
        for (i = 0; i < n; i++)
            if (idx[i] >= 0 && idx[i] < count) out[idx[i]] += (float)adv[i].width;
        free(adv);
        free(idx);
    }
    line_let(line);
    pthread_mutex_unlock(&g_text_lock);
}

static int g_text_break(void *user, const uint16_t *text, int count, float max_width, const megler_gfx_paint *p, void *typeface, bool words)
{
    int lf = -1, upto = count, i, n;
    CFStringRef s;
    CFAttributedStringRef as;
    CTTypesetterRef ts;
    CFDictionaryRef attrs;
    for (i = 0; i < count; i++)
        if (text[i] == '\n') {
            lf = i;
            break;
        }
    if (lf >= 0) upto = lf;
    if (upto <= 0) return lf >= 0 ? 1 : 0;
    pthread_mutex_lock(&g_text_lock);
    s = text_of(text, upto);
    attrs = attributes_of(p, typeface, false);
    as = CFAttributedStringCreate(NULL, s, attrs);
    CFRelease(attrs);
    ts = CTTypesetterCreateWithAttributedString(as);
    n = (int)(words ? CTTypesetterSuggestLineBreak(ts, 0, max_width) : CTTypesetterSuggestClusterBreak(ts, 0, max_width));
    if (words && n > 0) {
        /* CoreText may give a line one word that does not fit; a cluster break then, as megler.h asks. */
        CTLineRef l = CTTypesetterCreateLine(ts, CFRangeMake(0, n));
        double w = CTLineGetTypographicBounds(l, NULL, NULL, NULL) - CTLineGetTrailingWhitespaceWidth(l);
        CFRelease(l);
        if (w > max_width + 0.01) n = (int)CTTypesetterSuggestClusterBreak(ts, 0, max_width);
    }
    CFRelease(ts);
    CFRelease(as);
    CFRelease(s);
    pthread_mutex_unlock(&g_text_lock);
    /* All of the line fits: the line feed that ends it is counted with it. */
    if (n >= upto && lf >= 0) return lf + 1;
    return n;
}

static void g_draw_text(void *user, void *canvas, const uint16_t *text, int count, float x, float y, const megler_gfx_paint *p, void *typeface, void *shader)
{
    mgcanvas *c = (mgcanvas *)canvas;
    CGContextRef cg = c->cg;
    CTLineRef line;
    double w;
    bool fill = p->style != MEGLER_GFX_STROKE, stroke = p->style != MEGLER_GFX_FILL || (p->flags & MEGLER_GFX_FAKE_BOLD);
    if (count <= 0) return;
    pthread_mutex_lock(&g_text_lock);
    line = line_of(text, count, p, typeface);
    pthread_mutex_unlock(&g_text_lock);
    w = CTLineGetTypographicBounds(line, NULL, NULL, NULL);
    if (p->text_align == MEGLER_GFX_ALIGN_CENTER) x -= (float)w / 2;
    else if (p->text_align == MEGLER_GFX_ALIGN_RIGHT) x -= (float)w;
    if (p->letter_spacing != 0) x += p->letter_spacing * p->text_size * p->text_scale_x / 2;
    CGContextSaveGState(cg);
    CGContextSetShouldAntialias(cg, (p->flags & MEGLER_GFX_ANTI_ALIAS) != 0);
    CGContextSetShouldSmoothFonts(cg, false);
    CGContextSetBlendMode(cg, blend_of(p->blend));
    shadow_setup(c, p);
    CGContextConcatCTM(cg, c->m);
    /* The drawing is y down: glyphs turned upright again. */
    CGContextSetTextMatrix(cg, CGAffineTransformMakeScale(1, -1));
    CGContextSetTextPosition(cg, x, y);
    set_rgba(cg, p->color, true, 1);
    set_rgba(cg, p->color, false, 1);
    CGContextSetLineWidth(cg, p->style != MEGLER_GFX_FILL ? p->stroke_width : p->text_size / 24);
    if (shader) {
        CGContextSetTextDrawingMode(cg, kCGTextClip);
        CTLineDraw(line, cg);
        CGContextSetAlpha(cg, ((p->color >> 24) & 255) / 255.0);
        fill_shader(cg, (mgshader *)shader, CGContextGetClipBoundingBox(cg));
    } else {
        CGContextSetTextDrawingMode(cg, fill && stroke ? kCGTextFillStroke : fill ? kCGTextFill : kCGTextStroke);
        CTLineDraw(line, cg);
    }
    CGContextRestoreGState(cg);
    CFRelease(line);
}

/* ------------------------------------------------ glyphs for the graphics processor's drawing (MGCanvasGL.m) */

/*
 * The fonts of the runs asked for, each once (a fallback's CTFont is another object with every line), numbered from 0, with
 * the times all were let go of in the number's upper half: what stands for a glyph elsewhere is never another font's.
 */
#define FONTS 192
static CTFontRef g_run_fonts[FONTS];
static int g_nrun_fonts;
static uint32_t g_run_times;

static uint32_t font_number(CTFontRef font)
{
    int i;
    for (i = 0; i < g_nrun_fonts; i++)
        if (g_run_fonts[i] == font || CFEqual(g_run_fonts[i], font)) return g_run_times << 16 | (uint32_t)i;
    if (g_nrun_fonts == FONTS) {
        /* (The lines kept have the numbers in them.) */
        for (i = 0; i < FONTS; i++) CFRelease(g_run_fonts[i]);
        g_nrun_fonts = 0;
        g_run_times = (g_run_times + 1) & 0xFFFF;
        lines_drop(true);
    }
    g_run_fonts[g_nrun_fonts] = (CTFontRef)CFRetain(font);
    return g_run_times << 16 | (uint32_t)g_nrun_fonts++;
}

static void line_glyphs(mgline *l)
{
    CFArrayRef runs = CTLineGetGlyphRuns(l->line);
    const CFIndex nr = CFArrayGetCount(runs);
    const uint32_t times = g_run_times;
    CFIndex r, total = 0, n = 0;
    for (r = 0; r < nr; r++) total += CTRunGetGlyphCount((CTRunRef)CFArrayGetValueAtIndex(runs, r));
    l->glyphs = -2;
    if (!(l->at = (MGGlyphAt *)malloc(sizeof(MGGlyphAt) * (size_t)(total + 1)))) return;
    for (r = 0; r < nr; r++) {
        CTRunRef run = (CTRunRef)CFArrayGetValueAtIndex(runs, r);
        const CFIndex k = CTRunGetGlyphCount(run);
        CTFontRef font = (CTFontRef)CFDictionaryGetValue(CTRunGetAttributes(run), kCTFontAttributeName);
        CGGlyph *g;
        CGPoint *at;
        uint32_t number;
        CFIndex i;
        /* (Pictures for letters -- emoji -- have colours of their own: CoreGraphics draws such a text whole.) */
        if (!font || (CTFontGetSymbolicTraits(font) & kCTFontColorGlyphsTrait)) return;
        number = font_number(font);
        if (g_run_times != times) return;    /* (every font let go of: this line is out of the table, and drawn whole) */
        g = (CGGlyph *)malloc(sizeof(CGGlyph) * (size_t)(k + 1));
        at = (CGPoint *)malloc(sizeof(CGPoint) * (size_t)(k + 1));
        CTRunGetGlyphs(run, CFRangeMake(0, 0), g);
        CTRunGetPositions(run, CFRangeMake(0, 0), at);
        for (i = 0; i < k; i++) {
            l->at[n].font = number;
            l->at[n].glyph = g[i];
            l->at[n].x = (float)at[i].x;
            l->at[n++].y = -(float)at[i].y;
        }
        free(g);
        free(at);
    }
    l->glyphs = (int)n;
}

int MGGfxTextRun(const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface, float *shift, const MGGlyphAt **out, void **hold)
{
    mgline *l;
    int n = -1;
    *hold = NULL;
    if (count <= 0) return 0;
    pthread_mutex_lock(&g_text_lock);
    if ((l = line_kept(text, count, p, typeface)) != NULL) {
        if (l->glyphs == -1) line_glyphs(l);
        if (l->glyphs >= 0) {
            n = l->glyphs;
            *out = l->at;
            *hold = l;
            /* (As g_draw_text places it.) */
            *shift = p->text_align == MEGLER_GFX_ALIGN_CENTER ? -l->width / 2 : p->text_align == MEGLER_GFX_ALIGN_RIGHT ? -l->width : 0;
            if (p->letter_spacing != 0) *shift += p->letter_spacing * p->text_size * p->text_scale_x / 2;
        } else {
            line_let(l);
        }
    }
    pthread_mutex_unlock(&g_text_lock);
    return n;
}

void MGGfxTextRunDone(void *hold)
{
    if (!hold) return;
    pthread_mutex_lock(&g_text_lock);
    line_let((mgline *)hold);
    pthread_mutex_unlock(&g_text_lock);
}

bool MGGfxGlyphMask(uint32_t number, uint16_t glyph, float scale, float fx, float fy, float bold, bool smooth, uint8_t *mask, int side, int *w, int *h, int *left, int *top)
{
    static CGContextRef cg;
    static uint8_t *px;
    static int cg_side;
    const int i = (int)(number & 0xFFFF);
    CTFontRef font = NULL;
    CGGlyph g = glyph;
    CGRect box;
    CGFloat grow;
    int x0, y0, bw, bh, up, l, r, t, b, y;
    *w = *h = *left = *top = 0;
    pthread_mutex_lock(&g_text_lock);
    if (number >> 16 == g_run_times && i < g_nrun_fonts) font = (CTFontRef)CFRetain(g_run_fonts[i]);
    pthread_mutex_unlock(&g_text_lock);
    if (!font) return false;
    if (!cg || cg_side != side) {
        if (cg) CGContextRelease(cg);
        free(px);
        cg = NULL;
        px = (uint8_t *)calloc((size_t)side, (size_t)side);
        if (px) cg = CGBitmapContextCreate(px, (size_t)side, (size_t)side, 8, (size_t)side, NULL, kCGImageAlphaOnly);
        cg_side = side;
        if (!cg) {
            CFRelease(font);
            return false;
        }
        CGContextSetAllowsFontSubpixelPositioning(cg, true);
        CGContextSetShouldSubpixelPositionFonts(cg, true);
        CGContextSetAllowsFontSubpixelQuantization(cg, false);
        CGContextSetShouldSubpixelQuantizeFonts(cg, false);
        CGContextSetShouldSmoothFonts(cg, false);
    }
    CTFontGetBoundingRectsForGlyphs(font, kCTFontDefaultOrientation, &g, &box, 1);
    if (CGRectIsNull(box) || box.size.width <= 0 || box.size.height <= 0) {
        CFRelease(font);
        return true;
    }
    /* The box in pixels, y up, with room for what it does not say: the smoothing, a slant, the thickening. */
    grow = 2 + bold * scale + (CGAffineTransformIsIdentity(CTFontGetMatrix(font)) ? 0 : 0.3f * CTFontGetSize(font) * scale);
    x0 = (int)floor(box.origin.x * scale + fx - grow);
    bw = (int)ceil((box.origin.x + box.size.width) * scale + fx + grow) - x0;
    y0 = (int)floor(box.origin.y * scale - fy - grow);
    up = (int)ceil((box.origin.y + box.size.height) * scale - fy + grow);
    bh = up - y0;
    if (bw > side || bh > side) {
        CFRelease(font);
        return false;
    }
    /* (Rows from the top: the glyph's box in the context's top left corner, whose y goes up from the bottom.) */
    for (y = 0; y < bh; y++) memset(px + y * side, 0, (size_t)bw);
    CGContextSaveGState(cg);
    CGContextClipToRect(cg, CGRectMake(0, side - bh, bw, bh));
    CGContextTranslateCTM(cg, fx - x0, side - up - fy);
    CGContextScaleCTM(cg, scale, scale);
    CGContextSetTextMatrix(cg, CGAffineTransformIdentity);
    CGContextSetShouldAntialias(cg, smooth);
    CGContextSetTextDrawingMode(cg, bold > 0 ? kCGTextFillStroke : kCGTextFill);
    CGContextSetLineWidth(cg, bold);
    CGContextSetAlpha(cg, 1);
    {
        const CGPoint at = { 0, 0 };
        CTFontDrawGlyphs(font, &g, &at, 1, cg);
    }
    CGContextRestoreGState(cg);
    CFRelease(font);
    /* What of it has ink. */
    for (t = 0; t < bh; t++) {
        for (l = 0; l < bw && !px[t * side + l]; l++) { }
        if (l < bw) break;
    }
    if (t == bh) return true;
    for (b = bh; b > t; b--) {
        for (l = 0; l < bw && !px[(b - 1) * side + l]; l++) { }
        if (l < bw) break;
    }
    l = bw;
    r = 0;
    for (y = t; y < b; y++) {
        const uint8_t *row = px + y * side;
        int x;
        for (x = 0; x < l; x++)
            if (row[x]) l = x;
        for (x = bw; x > r; x--)
            if (row[x - 1]) r = x;
    }
    for (y = t; y < b; y++) memcpy(mask + (y - t) * side, px + y * side + l, (size_t)(r - l));
    *w = r - l;
    *h = b - t;
    *left = x0 + l;
    *top = t - up;
    return true;
}

/* ------------------------------------------------------------ image files */

static CGImageSourceRef source_of(const void *data, size_t size)
{
    CFDataRef d = CFDataCreate(NULL, (const UInt8 *)data, (CFIndex)size);
    CGImageSourceRef src = CGImageSourceCreateWithData(d, NULL);
    CFRelease(d);
    return src;
}

/*
 * (These run on the app's threads, which have no autorelease pool of their own: what ImageIO leaves to one stays to the
 * thread's end.)
 */
static bool g_image_size(void *user, const void *data, size_t size, int *width, int *height)
{
    @autoreleasepool {
    CGImageSourceRef src = source_of(data, size);
    CFDictionaryRef props;
    bool ok = false;
    if (!src) return false;
    props = CGImageSourceGetCount(src) ? CGImageSourceCopyPropertiesAtIndex(src, 0, NULL) : NULL;
    if (props) {
        NSNumber *w = ((__bridge NSDictionary *)props)[(id)kCGImagePropertyPixelWidth], *h = ((__bridge NSDictionary *)props)[(id)kCGImagePropertyPixelHeight];
        if (w && h) {
            *width = w.intValue;
            *height = h.intValue;
            ok = *width > 0 && *height > 0;
        }
        CFRelease(props);
    }
    CFRelease(src);
    return ok;
    }
}

/*
 * One at a time: ImageIO unpacks a picture whole before any of it is drawn, and an app asks for several at once from as many
 * threads. One wanted at half its size or less is made small as it is unpacked (a JPEG's blocks), not after.
 */
static bool g_image_decode(void *user, const void *data, size_t size, void *pixels, int width, int height, int stride)
{
    static pthread_mutex_t one = PTHREAD_MUTEX_INITIALIZER;
    int full_w = 0, full_h = 0;
    if (!g_image_size(user, data, size, &full_w, &full_h)) full_w = full_h = 0;
    @autoreleasepool {
    CGImageSourceRef src = source_of(data, size);
    CGImageRef img = NULL;
    CGContextRef cg;
    if (!src) return false;
    pthread_mutex_lock(&one);
    if (CGImageSourceGetCount(src)) {
        if (full_w >= 2 * width && full_h >= 2 * height)
            img = CGImageSourceCreateThumbnailAtIndex(src, 0, (__bridge CFDictionaryRef)@{
                (id)kCGImageSourceCreateThumbnailFromImageAlways: @YES,
                (id)kCGImageSourceThumbnailMaxPixelSize: @(MAX(width, height)),
                (id)kCGImageSourceShouldCache: @NO
            });
        if (!img) img = CGImageSourceCreateImageAtIndex(src, 0, (__bridge CFDictionaryRef)@{ (id)kCGImageSourceShouldCache: @NO });
    }
    CFRelease(src);
    if ((double)full_w * full_h >= 2e6)
        MGLog(@"gfx: a picture of %dx%d unpacked for %dx%d", full_w, full_h, width, height);
    if (!img) {
        pthread_mutex_unlock(&one);
        return false;
    }
    cg = CGBitmapContextCreate(pixels, (size_t)width, (size_t)height, 8, (size_t)stride, g_rgb, kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
    if (cg) {
        CGContextSetBlendMode(cg, kCGBlendModeCopy);
        CGContextSetInterpolationQuality(cg, kCGInterpolationHigh);
        CGContextDrawImage(cg, CGRectMake(0, 0, width, height), img);
        CGContextRelease(cg);
    }
    CGImageRelease(img);
    pthread_mutex_unlock(&one);
    return cg != NULL;
    }
}

static bool g_image_encode(void *user, const void *pixels, int width, int height, int stride, int format, int quality, megler_gfx_write write,
                           void *sink)
{
    @autoreleasepool {
    megler_gfx_image im = { pixels, width, height, stride, 0, 0 };
    CGImageRef img = image_of(&im, false);
    NSMutableData *out = [NSMutableData data];
    CGImageDestinationRef dst = CGImageDestinationCreateWithData((__bridge CFMutableDataRef)out, format == MEGLER_GFX_PNG ? kUTTypePNG : kUTTypeJPEG, 1, NULL);
    bool ok = false;
    if (dst && img) {
        NSDictionary *opts = format == MEGLER_GFX_PNG ? @{} : @{ (id)kCGImageDestinationLossyCompressionQuality: @(quality / 100.0) };
        CGImageDestinationAddImage(dst, img, (__bridge CFDictionaryRef)opts);
        ok = CGImageDestinationFinalize(dst);
    }
    if (dst) CFRelease(dst);
    if (img) CGImageRelease(img);
    return ok && write(sink, out.bytes, out.length);
    }
}

/* ------------------------------------------- pictures on the graphics processor (MGGfx.h) */

#define MAX_PICTURES 16
static struct {
    int id;                            /* 0: a free place */
    unsigned tex[2];                   /* the picture's texture of the sharegroup (only [0]: copies and compositions take turns) */
    int w[2], h[2];
    int front;                         /* the one shown */
    BOOL placed;
    CGRect at, clip;                   /* in the window's pixels, the top left 0, 0 */
    float alpha;
} g_pics[MAX_PICTURES];
static pthread_mutex_t g_pics_lock = PTHREAD_MUTEX_INITIALIZER;
/* Held while a picture's texture is written, read back, deleted or drawn on the graphics processor (MGGfxComposeUnder). */
static pthread_mutex_t g_gpu_lock = PTHREAD_MUTEX_INITIALIZER;
static const void *g_window_px[2];      /* the window's memory: the last two present_pixels was given */

void MGGfxWindowPixels(const void *pixels)
{
    pthread_mutex_lock(&g_pics_lock);
    if (pixels != g_window_px[0]) {
        g_window_px[1] = g_window_px[0];
        g_window_px[0] = pixels;
    }
    pthread_mutex_unlock(&g_pics_lock);
}

static int pic_slot(int id, BOOL make)
{
    int i, free_at = -1;
    for (i = 0; i < MAX_PICTURES; i++) {
        if (g_pics[i].id == id) return i;
        if (!g_pics[i].id && free_at < 0) free_at = i;
    }
    if (!make || free_at < 0) return -1;
    memset(&g_pics[free_at], 0, sizeof(g_pics[free_at]));
    g_pics[free_at].id = id;
    return free_at;
}

/* A new picture of `id`: copied into the texture not shown, which is then the one shown. NULL: the id is done with. */
static bool g_texture_frame(void *user, int id, void *share_handle, int width, int height)
{
    static int said;
    int i, back;
    unsigned tex;
    int w, h;
    BOOL ok;
    if (id <= 0) return false;
    pthread_mutex_lock(&g_pics_lock);
    i = pic_slot(id, share_handle != NULL);
    if (i < 0) {
        pthread_mutex_unlock(&g_pics_lock);
        return share_handle == NULL;
    }
    if (!share_handle) {
        unsigned t0 = g_pics[i].tex[0], t1 = g_pics[i].tex[1];
        g_pics[i].id = 0;
        pthread_mutex_unlock(&g_pics_lock);
        pthread_mutex_lock(&g_gpu_lock);
        MGEGLDeleteTexture(t0);
        MGEGLDeleteTexture(t1);
        pthread_mutex_unlock(&g_gpu_lock);
        return true;
    }
    /* (One texture an id: a copy and a composition never overlap, both under g_gpu_lock, so the picture shown is the one written.) */
    back = 0;
    tex = g_pics[i].tex[back];
    w = g_pics[i].w[back];
    h = g_pics[i].h[back];
    pthread_mutex_unlock(&g_pics_lock);
    pthread_mutex_lock(&g_gpu_lock);
    ok = MGEGLCopyShared(share_handle, &tex, &w, &h);
    pthread_mutex_unlock(&g_gpu_lock);
    pthread_mutex_lock(&g_pics_lock);
    if (g_pics[i].id == id) {
        g_pics[i].tex[back] = tex;
        g_pics[i].w[back] = w;
        g_pics[i].h[back] = h;
        if (ok) g_pics[i].front = back;
    }
    pthread_mutex_unlock(&g_pics_lock);
    if (said++ < 3) MGLog(@"gfx: picture %d of %dx%d kept on the graphics processor%s", id, width, height, ok ? "" : " -- NOT copied");
    return ok;
}

/*
 * The id's picture in the window's canvas: the rectangle under the canvas's matrix, within its clip, cleared to nothing in
 * the window's pixels and noted, for MGGfxWindowQuads. Only in the window's canvas.
 */
static void g_draw_texture(void *user, void *canvas, int id, float left, float top, float right, float bottom, int alpha)
{
    mgcanvas *c = (mgcanvas *)canvas;
    const void *px;
    CGRect at, clip;
    int i;
    if (!c || right <= left || bottom <= top) return;
    px = CGBitmapContextGetData(c->cg);
    pthread_mutex_lock(&g_pics_lock);
    if ((i = pic_slot(id, NO)) < 0) {
        pthread_mutex_unlock(&g_pics_lock);
        return;
    }
    if (!px || (px != g_window_px[0] && px != g_window_px[1])) {
        /*
         * A canvas over a bitmap's memory (a picture of a view drawn into a Bitmap, PixelCopy's, a test's): the picture read
         * back from the graphics processor and drawn into it as it is -- its rows come bottom first, and CoreGraphics, in this
         * y-down space, puts an image's first row at the rectangle's bottom (turned over within its rectangle as well, the
         * WebView test's draw-node read the page's bar at the bottom).
         */
        const int f = g_pics[i].front;
        const unsigned tex = g_pics[i].tex[f];
        const int w = g_pics[i].w[f], h = g_pics[i].h[f];
        CGImageRef img;
        pthread_mutex_unlock(&g_pics_lock);
        pthread_mutex_lock(&g_gpu_lock);
        img = tex ? MGEGLTextureImage(tex, w, h) : NULL;
        pthread_mutex_unlock(&g_gpu_lock);
        if (!img) return;
        CGContextSaveGState(c->cg);
        CGContextConcatCTM(c->cg, c->m);
        CGContextSetAlpha(c->cg, alpha / 255.0f);
        CGContextSetInterpolationQuality(c->cg, kCGInterpolationDefault);
        CGContextDrawImage(c->cg, CGRectMake(left, top, right - left, bottom - top), img);
        CGContextRestoreGState(c->cg);
        CGImageRelease(img);
        return;
    }
    at = CGRectApplyAffineTransform(CGRectMake(left, top, right - left, bottom - top), c->m);
    clip = CGRectIntersection(CGContextGetClipBoundingBox(c->cg), at);
    g_pics[i].placed = !CGRectIsEmpty(clip);
    g_pics[i].at = at;
    g_pics[i].clip = clip;
    g_pics[i].alpha = alpha / 255.0f;
    pthread_mutex_unlock(&g_pics_lock);
    if (!CGRectIsEmpty(clip)) CGContextClearRect(c->cg, at);
}

int MGGfxWindowQuads(void *quads, int max)
{
    MGEGLQuad *q = (MGEGLQuad *)quads;
    int i, n = 0;
    pthread_mutex_lock(&g_pics_lock);
    for (i = 0; i < MAX_PICTURES && n < max; i++) {
        if (!g_pics[i].id || !g_pics[i].placed || !g_pics[i].tex[g_pics[i].front]) continue;
        q[n].texture = g_pics[i].tex[g_pics[i].front];
        q[n].x = (float)g_pics[i].at.origin.x;
        q[n].y = (float)g_pics[i].at.origin.y;
        q[n].w = (float)g_pics[i].at.size.width;
        q[n].h = (float)g_pics[i].at.size.height;
        q[n].clip_x = (float)g_pics[i].clip.origin.x;
        q[n].clip_y = (float)g_pics[i].clip.origin.y;
        q[n].clip_w = (float)g_pics[i].clip.size.width;
        q[n].clip_h = (float)g_pics[i].clip.size.height;
        q[n].alpha = g_pics[i].alpha;
        n++;
    }
    pthread_mutex_unlock(&g_pics_lock);
    return n;
}

int MGGfxComposeUnder(void *layer, int window_w, int window_h, CGImageRef *image)
{
    MGEGLQuad quads[8];
    int n;
    pthread_mutex_lock(&g_gpu_lock);
    n = MGGfxWindowQuads(quads, 8);
    if (image) *image = n ? MGEGLComposeQuadsImage((__bridge CAEAGLLayer *)layer, quads, n, window_w, window_h) : NULL;
    else if (n) MGEGLComposeQuads((__bridge CAEAGLLayer *)layer, quads, n, window_w, window_h);
    pthread_mutex_unlock(&g_gpu_lock);
    return n;
}

unsigned MGGfxPictureHold(int id)
{
    unsigned tex = 0;
    int i;
    pthread_mutex_lock(&g_gpu_lock);
    pthread_mutex_lock(&g_pics_lock);
    if (id > 0 && (i = pic_slot(id, NO)) >= 0) tex = g_pics[i].tex[g_pics[i].front];
    pthread_mutex_unlock(&g_pics_lock);
    if (!tex) pthread_mutex_unlock(&g_gpu_lock);
    return tex;
}

void MGGfxPictureLet(void) { pthread_mutex_unlock(&g_gpu_lock); }

static void g_bitmap_gone(void *user, uint32_t id) { }
static bool g_present(void *user, void *canvas, int x, int y, int width, int height) { return false; }
static bool g_gl_frame(void *user, int layer, void *share_handle, int width, int height) { return false; }
static void g_gl_place(void *user, int layer, int x, int y, int width, int height, int flags) { }

megler_gfx_host MGGfxHost(NSString *fonts)
{
    megler_gfx_host h;
    memset(&h, 0, sizeof(h));
    if (!g_rgb) g_rgb = CGColorSpaceCreateDeviceRGB();
    g_fonts = [fonts copy];
    h.canvas_new = g_canvas_new;
    h.canvas_free = g_canvas_free;
    h.flush = g_flush;
    h.touched = g_touched;
    h.save = g_save;
    h.save_layer = g_save_layer;
    h.save_layer_blur = g_save_layer_blur;
    h.restore = g_restore;
    h.set_matrix = g_set_matrix;
    h.clip_rect = g_clip_rect;
    h.clip_path = g_clip_path;
    h.draw_color = g_draw_color;
    h.draw_rect = g_draw_rect;
    h.draw_round_rect = g_draw_round_rect;
    h.draw_oval = g_draw_oval;
    h.draw_path = g_draw_path;
    h.draw_bitmap = g_draw_bitmap;
    h.draw_text = g_draw_text;
    h.text_measure = g_text_measure;
    h.text_metrics = g_text_metrics;
    h.text_bounds = g_text_bounds;
    h.text_break = g_text_break;
    h.text_widths = g_text_widths;
    h.typeface_create = g_typeface_create;
    h.typeface_derive = g_typeface_derive;
    h.typeface_from_data = g_typeface_from_data;
    h.shader_linear = g_shader_linear;
    h.shader_radial = g_shader_radial;
    h.shader_sweep = g_shader_sweep;
    h.shader_bitmap = g_shader_bitmap;
    h.shader_matrix = g_shader_matrix;
    h.shader_free = g_shader_free;
    h.image_size = g_image_size;
    h.image_decode = g_image_decode;
    h.image_encode = g_image_encode;
    h.bitmap_gone = g_bitmap_gone;
    h.present = g_present;
    h.gl_frame = g_gl_frame;
    h.gl_place = g_gl_place;
    h.texture_frame = g_texture_frame;
    h.draw_texture = g_draw_texture;
    return h;
}
