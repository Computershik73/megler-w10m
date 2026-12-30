/*
 * A stand-in for the shell's drawing (megler_gfx_host), for tests: portable C
 * that draws straight into the bitmaps' memory and gives the same pixels on
 * every machine. It is not a renderer to look at: mg_gfx_standin.c says what
 * it leaves out and what it draws in place of the real thing (text is boxes).
 */
#ifndef MG_GFX_STANDIN_H
#define MG_GFX_STANDIN_H

#include "../include/megler.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * A shader of a shell's own that draws through the stand-in (the BB10 player's gradients, app/bb10/gfx.c): what its
 * shader functions return in place of the stand-in's, this at its start. `color` is the colour the stand-in's own rules
 * give it (a gradient's first colour, premultiplied), for a call that takes one colour; `at` is its colour, premultiplied,
 * at a point of the drawing's coordinates (where the canvas's matrix takes the pixel's centre from), which every pixel a
 * call paints gets -- the paint's alpha, its colour filter and the layers' alpha applied over it as over `color`.
 * `same_along_x`: the colour does not change along the drawing's x (a vertical gradient), so that a row of a canvas
 * without a turn is one colour. The stand-in's own shaders have `at` NULL.
 */
typedef struct mg_gfx_standin_shader {
    uint32_t color;
    uint32_t (*at)(const struct mg_gfx_standin_shader *self, double x, double y);
    bool same_along_x;
    /* Optional, NULL for none: the colours of n points along a line, (x + i dx, y + i dy) for i from 0, into out -- a row of
       pixels in one call, as at() would give each. */
    void (*span)(const struct mg_gfx_standin_shader *self, double x, double y, double dx, double dy, int n, uint32_t *out);
} mg_gfx_standin_shader;

/*
 * Fills of a whole canvas left to write until a drawing needs the pixels, or flush (the contract's point for reading the
 * memory), and not written at all where an opaque picture covers them: off unless a shell asks; one for all canvases.
 */
void mg_gfx_standin_defer_fills(bool on);

/*
 * For a shell that draws its canvases' shapes by code of its own, smooth at their edges, on the stand-in's canvases (the BB10 player: app/bb10/smooth.c). None of
 * it changes what the host's functions below draw, but for the first where a shell asks for it.
 *
 * Clips by a path, or by a rectangle that is turned, are their boxes here; with `cover` they are what they should be, their edges smooth. `cover` puts how much of
 * each pixel of `box` the path covers through the matrix into `out`, rows `stride` apart, all 0 before; or, with `out` NULL, the path's bounds in pixels into
 * `bounds`. False where it cannot. One for all canvases; NULL: boxes, as at first. A canvas whose clips the shell sees to itself has boxes all the same once
 * mg_gfx_standin_box_clips has been called for it, and nothing is cut out of them there. What is drawn through such a clip is whole at the clip's restore, at a flush and as the canvas goes.
 */
typedef bool (*mg_gfx_standin_cover)(const float *path, int count, int fill, const float *m, const int *box, uint8_t *out, int stride, float *bounds);
void mg_gfx_standin_smooth_clips(mg_gfx_standin_cover cover);
void mg_gfx_standin_box_clips(void *canvas);
/* The clip in force `reach` pixels wider each way, within the canvas, and a box: for a layer that is blurred before the clip cuts it (megler.h, save_layer_blur). Until the restore of the save it is in. */
void mg_gfx_standin_widen(void *canvas, int reach);
/* The canvas's matrix, and the box of its clip in pixels; false where that box is empty. */
bool mg_gfx_standin_matrix(void *canvas, float *m);
bool mg_gfx_standin_clip(void *canvas, int *box);
/* A mask of how much of each pixel is covered, `mw` x `mh`, drawn with its top left at (x, y) in the paint's colour or the shader's: glyphs. */
void mg_gfx_standin_coverage(void *canvas, const uint8_t *mask, int mw, int mh, int pitch, int x, int y, const megler_gfx_paint *paint, void *shader);
/* The same a row's pixels of one coverage at a time, for a shape: the pen once, then its spans, the canvas left as it is meanwhile. */
typedef struct mg_gfx_standin_pen {
    void *canvas, *shader;
    const megler_gfx_paint *paint;
    uint32_t color;
} mg_gfx_standin_pen;
void mg_gfx_standin_pen_begin(mg_gfx_standin_pen *p, void *canvas, const megler_gfx_paint *paint, void *shader);
void mg_gfx_standin_pen_span(const mg_gfx_standin_pen *p, int y, int x, int len, uint8_t coverage);
/* `n` pixels of a picture (premultiplied B, G, R, A) from pixel (x, y) on, by the paint's alpha, colour filter and blend, as draw_bitmap puts its own. */
void mg_gfx_standin_row(void *canvas, int y, int x, int n, const uint32_t *px, const megler_gfx_paint *paint);

/* The host, every function of it filled in but `present`; `user` is not used. */
const megler_gfx_host *mg_gfx_standin(void);

/*
 * The memory a canvas of the stand-in's draws into, which always holds its picture: for a test that shows a canvas's
 * picture as a shell with megler_gfx_host.present would, from the canvas and not from a flushed bitmap.
 */
bool mg_gfx_standin_pixels(void *canvas, const void **pixels, int *width, int *height, int *stride);

/*
 * A bitmap of the layer's (B, G, R, A premultiplied, top row first) as a
 * 24-bit BMP file any viewer opens, the colours un-premultiplied and the
 * alpha left out. False when the file cannot be written.
 */
bool mg_gfx_write_bmp(const char *host_path, const void *pixels, int width, int height, int stride);

#ifdef __cplusplus
}
#endif

#endif
