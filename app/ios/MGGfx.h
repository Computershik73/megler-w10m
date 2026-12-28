/*
 * The drawing of an app whose user interface is Java (megler_gfx_host, megler.h): Android's Canvas made of
 * CoreGraphics, its text of CoreText with Android's own fonts, its image files of ImageIO. What Direct2D, DirectWrite
 * and WIC are to Megler on Windows 10 Mobile (app/Megler/player/GfxHost.cpp there).
 *
 * Called by the core (built to Android's calling convention) with 32-bit arguments only, floats as their bits in
 * integer registers, which iOS's convention passes the same way.
 */
#import <CoreGraphics/CoreGraphics.h>
#import <Foundation/Foundation.h>

#include "megler.h"

#ifdef __cplusplus
extern "C" {
#endif

/* The host; `fonts` is the folder with Android's font files (the Android root's fonts/), nil for the system's own. */
megler_gfx_host MGGfxHost(NSString *fonts);

/*
 * Pictures kept on the graphics processor (texture_frame, draw_texture: the WebView's pages, which Chromium draws with
 * OpenGL ES). The window's picture of the views is drawn in memory; where draw_texture draws a picture into it, the
 * window's pixels are cleared there -- a hole, which what is drawn after it covers again, as it covers the picture -- and
 * the picture is shown under the window's on the graphics processor (MGEGLComposeQuads), in place, clipped as the view.
 *
 * MGGfxWindowPixels: present_pixels' memory, the window's canvas (a canvas over other memory is a bitmap's: draw_texture
 * draws nothing there, as megler.h says of a canvas drawn in memory). MGGfxWindowQuads: the pictures to show under the
 * window's, at most `max`, filled into `quads` (MGEGL.h's MGEGLQuad); how many.
 */
void MGGfxWindowPixels(const void *pixels);
int MGGfxWindowQuads(void *quads, int max);

/*
 * The pictures under the window's drawn into `layer` and shown (MGEGLComposeQuads), and with `image` read back too
 * (MGEGLComposeQuadsImage; the caller releases it): how many there were. With the pictures' textures held meanwhile, so
 * that no new picture is copied into one while it is drawn -- the SGX driver ended the process in glDrawArrays where a
 * texture was written on the render thread as the main thread drew it (Google's sign-in, iPad 2). On the main thread.
 */
int MGGfxComposeUnder(void *layer, int window_w, int window_h, CGImageRef *image);

/*
 * For the drawing on the graphics processor (MGCanvasGL.m), whose base is this host.
 *
 * MGGfxShaderGradient: a linear or a radial gradient's kind, tile (MEGLER_GFX_TILE_*), ends (linear: from (a, b) to (c, d);
 * radial: centre (a, b), radius c), the drawing's coordinates to its own (inv, row by row: a b c / d e f), and its 256
 * colours from 0 to 1, premultiplied B, G, R, A, the same while `serial` is. MGGfxShaderPattern: which bitmap a pattern is
 * of. False for a shader of another kind.
 */
enum { MG_GRADIENT_LINEAR, MG_GRADIENT_RADIAL };
typedef struct MGGradient {
    int kind, tile;
    double a, b, c, d;
    double inv[6];
    const uint32_t *table;
    unsigned serial;
} MGGradient;
bool MGGfxShaderGradient(const void *shader, MGGradient *out);
typedef struct MGPattern {
    double inv[6];
    uint32_t id, version;
    int tile;
} MGPattern;
bool MGGfxShaderPattern(const void *shader, MGPattern *out);

/*
 * A text's glyphs in the order they are drawn: each its font (a number that is never another font's), its glyph and where
 * it stands from the text's x (`shift` more) and baseline, y down, in the drawing's coordinates. How many, or -1 where the
 * text has pictures of its own colours in it. `hold` is let go of with MGGfxTextRunDone.
 */
typedef struct MGGlyphAt {
    uint32_t font;
    uint16_t glyph;
    float x, y;
} MGGlyphAt;
int MGGfxTextRun(const uint16_t *text, int count, const megler_gfx_paint *p, void *typeface, float *shift, const MGGlyphAt **out, void **hold);
void MGGfxTextRunDone(void *hold);

/*
 * A glyph's mask at the matrix's `scale`, its pen (fx, fy) into a pixel, thickened by `bold`: what of it has ink, w x h of
 * coverage in `mask` (rows of `side`, side of them at most), its top left (left, top) from the pen's pixel. Nothing to draw:
 * w is 0. False: too large, or its font is no longer known. On one thread.
 */
bool MGGfxGlyphMask(uint32_t font, uint16_t glyph, float scale, float fx, float fy, float bold, bool smooth, uint8_t *mask, int side, int *w, int *h, int *left, int *top);

/* The texture of a picture kept on the graphics processor (texture_frame), its rows bottom first, held -- no new picture is
   copied into it -- until MGGfxPictureLet; 0, and nothing held, where there is none. */
unsigned MGGfxPictureHold(int id);
void MGGfxPictureLet(void);

#ifdef __cplusplus
}
#endif
