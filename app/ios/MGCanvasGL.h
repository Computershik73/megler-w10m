/*
 * The window of an app whose user interface is Java, drawn on the graphics processor: megler_gfx_host over OpenGL ES 2.0,
 * with MGGfx.m's CoreGraphics for what it does not draw and for every other canvas (MGCanvasGL.m says how).
 */
#import <QuartzCore/QuartzCore.h>

#include "megler.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * `base` (MGGfxHost's) with the window's canvas drawn here. `on_shown` is called on the main thread as the window's pictures
 * begin to be the layer's (YES), and as they are present_pixels' again (NO).
 */
megler_gfx_host MGCanvasHost(megler_gfx_host base, void (*on_shown)(BOOL shown));

/* The layer the window is shown in; again after its size changed. On the main thread. */
void MGCanvasLayer(CAEAGLLayer *layer);

/* Whether the window is shown by the layer now. */
BOOL MGCanvasShown(void);
/* The window's picture came through its memory (present_pixels): the layer is not what is to be seen. Any thread. */
void MGCanvasCovered(void);

/*
 * Before Megler leaves the front: the frame under way ended, the graphics processor finished, and nothing drawn from then
 * on; NO as it is back, the window drawn again where frames were left out. On the main thread.
 */
void MGCanvasHold(BOOL hold);

/* The window as it is shown, for the shots (the caller releases it); NULL where it is not shown here. Not on the render thread. */
CGImageRef MGCanvasShot(void);

#ifdef __cplusplus
}
#endif
