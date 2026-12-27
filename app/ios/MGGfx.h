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

#ifdef __cplusplus
}
#endif
