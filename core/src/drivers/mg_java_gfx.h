/*
 * megler.Gfx: the native methods under the Java framework's android.graphics
 * (mg_java_gfx.c). The Java driver registers the table and says where the
 * drawing goes; everything else here is for the rest of the core.
 */
#ifndef MG_JAVA_GFX_H
#define MG_JAVA_GFX_H

#include "../../include/megler.h"
#include "../mg_base.h"
#include "../jni/mg_jni.h"

#ifdef __cplusplus
extern "C" {
#endif

/* The shell's numbers of web pages' pictures (mg_java_webview.c: one for each draw functor) from here on; those of a TextureView's textures are below. */
#define MG_PAGE_PICTURES 0x40000000
/* One of them was drawn anew (any thread). */
void mg_java_gfx_page_drawn(void);

/* The table for mg_dvm_register: every native method of the class "megler/Gfx". */
const mg_jhle *mg_java_gfx_natives(void);
/* Who draws. The struct is copied; NULL: nobody, and the natives do what they can without. Set it before the app's code runs. */
void mg_java_gfx_set_host(const megler_gfx_host *host);
/* What Gfx.present(bm) hands on: the bitmap's memory, with everything drawn into it there, or NULL pixels when bm is 0. */
void mg_java_gfx_set_present(void (*fn)(void *user, const void *pixels, int width, int height, int stride), void *user);
/*
 * What Gfx.present(bm) tries first, when it is set: the shell's canvas that alone draws the bitmap, unflushed, to be shown
 * from the shell's own picture (megler_gfx_host.present). True: shown, and the memory is left as it is. False: the memory is
 * brought up to date and handed to the function above, as without this. Called under the bitmaps' lock.
 */
void mg_java_gfx_set_present_canvas(bool (*fn)(void *user, void *canvas, int width, int height), void *user);
/*
 * After a picture shown that way: when `due` says so, the bitmap's memory is brought up to date and handed to `probe` (a
 * diagnosis of what the window shows: mg_java_gl.c's trace-surfaces). Not under the bitmaps' lock.
 */
void mg_java_gfx_set_present_probe(bool (*due)(void), void (*probe)(const void *pixels, int width, int height, int stride));
/*
 * How the part of the screen a frame changes (left, top, right, bottom; right 0: all of it) is said to the present above, on
 * the thread that is about to present it: the render thread's frames (Gfx.frame) say it so.
 */
void mg_java_gfx_set_present_part(void (*fn)(const i32 part[4]));
/* Until the frame last handed to the render thread has been shown (Gfx.frameWait): before the app's end. */
void mg_java_gfx_frames_wait(void);
/* A call of the shell's made on the render thread between two frames (megler_between_frames). */
bool mg_java_gfx_between(void (MEGLER_CB *fn)(void *user), void *user);
/* Bytes of bitmap memory now allocated and bitmaps alive, for the memory report. */
void mg_java_gfx_stats(uint64_t *bitmap_bytes, uint32_t *bitmaps);
/* How many pictures have been made of shapes blurred by a BlurMaskFilter (blur_kept). */
uint32_t mg_java_gfx_blurs_made(void);

/* What a RenderEffect's program may take of a frame, in nanoseconds, before it is run on fewer pixels (25 ms to begin with); 0: as long as it does. For the tests. */
void mg_java_gfx_effect_budget(float ns);
/* On how many pixels each way a node's (rnNew) programs are run now, of those they cover: 1 all of them, 0 none has been run on the screen. */
float mg_java_gfx_effect_fewer(int64_t node);
/* Whether the shell keeps pictures on the graphics processor for views to draw (megler_gfx_host.texture_frame, draw_texture). */
bool mg_java_gfx_textures(void);
/* Bytes the display lists of RenderNodes and Pictures now take, how many lists there are, and how many nodes. */
void mg_java_gfx_list_stats(uint64_t *bytes, uint32_t *lists, uint32_t *nodes);
/* Nanoseconds the calling thread has spent in the shell's drawing (the megler_gfx_host's calls), summed: the frame meter's. */
u64 mg_java_gfx_host_ns(void);

/*
 * A bitmap by its handle, which is what android.graphics.Bitmap keeps in its
 * field mNative: for libjnigraphics (AndroidBitmap_getInfo, _lockPixels) and
 * for anything else in the core that fills a Bitmap from native code.
 *
 * The memory is the core's order, B, G, R, A, premultiplied, top row first.
 * Android's own (ANDROID_BITMAP_FORMAT_RGBA_8888, which is what native code
 * that locks a bitmap expects to find) is R, G, B, A. So a lock for the app's
 * native code is mg_java_gfx_lock_rgba: it turns the memory to Android's
 * order where it lies, and mg_java_gfx_unlock_rgba turns it back and takes it
 * as changed. Between the two nothing else may read or draw the bitmap,
 * which Android asks of the app as well. Locks of one bitmap nest.
 *
 * False for a handle that is zero or not a live bitmap.
 */
typedef struct mg_java_gfx_bitmap {
    void *pixels;
    i32 width, height, stride;
} mg_java_gfx_bitmap;
/* The memory as it is (B, G, R, A), everything drawn so far in it. */
bool mg_java_gfx_bitmap_info(i64 bm, mg_java_gfx_bitmap *out);
/* After writing through that address in the core's own order. */
void mg_java_gfx_bitmap_changed(i64 bm);
/* Pixels from Android's order into the core's, every alpha 255 whatever it was. */
void mg_java_gfx_swap_opaque(void *dst, const void *src, size_t pixels);
/* Pixels from the core's order into Android's or back, alpha as it is; dst may be src. */
void mg_java_gfx_swap(void *dst, const void *src, size_t pixels);
/*
 * An image file's bytes, as BitmapFactory's native takes them (Gfx.bmDecode), for native code that decodes pictures itself
 * (the NDK's AImageDecoder, mg_java_picture.c). Which decoder reads them, 0 for none, and the picture's own size; then, with
 * that decoder, the picture into width x height pixels of `stride` bytes a row, scaled to that size when it is another: B,
 * G, R, A, premultiplied. No EXIF orientation is looked at.
 */
int mg_java_gfx_picture(const void *data, size_t size, int *width, int *height);
/* Whether a picture has alpha, by its header: a PNG by its colour type, a JPEG never; true for what is no picture of Android's. */
bool mg_java_picture_alpha(const void *data, size_t size);
bool mg_java_gfx_picture_decode(int decoder, const void *data, size_t size, void *pixels, int width, int height, int stride);
/*
 * A part of a picture of w x h that `decoder` reads: its own pixels part[0], part[1] .. part[2], part[3] (left, top, right,
 * bottom, inside it) into width x height pixels, as many or fewer. The picture is decoded whole for it only where its
 * decoder reads no parts.
 */
bool mg_java_gfx_picture_part(int decoder, const void *data, size_t size, int w, int h, const int part[4], void *pixels, int width, int height, int stride);
/*
 * The next R, G, B, A the calling thread hands to a bitmap (Gfx.bmRaw), and no other, has no alpha of its own (a buffer of
 * format RGBX_8888), and 255 is meant. One pass over the picture then does what took one here and two there. False: none has.
 */
void mg_java_gfx_raw_opaque(bool on);
bool mg_java_gfx_raw_is_opaque(void);
bool mg_java_gfx_lock_rgba(i64 bm, mg_java_gfx_bitmap *out);
void mg_java_gfx_unlock_rgba(i64 bm);
/*
 * The same for native code that has a bitmap of a config of fewer bytes a pixel: two (RGB_565) or one (ALPHA_8), in memory of
 * its own, which is put back into the bitmap as the last lock goes, where it was written. False from the second: nobody has
 * the bitmap locked so.
 */
bool mg_java_gfx_lock_form(i64 bm, int bytes, mg_java_gfx_bitmap *out);
bool mg_java_gfx_unlock_form(i64 bm);

/*
 * A canvas's pixels, to be drawn into directly (the WebView's software draw: drivers/mg_java_webview.c): the canvas's bitmap
 * locked in Android's order as mg_java_gfx_lock_rgba locks it, and what the canvas has in effect -- its matrix, as Skia's nine
 * numbers, and its clip's box in the bitmap's pixels. False for a canvas with no bitmap of its own here (a recording
 * canvas's, one whose bitmap is gone). Every true is ended with mg_java_gfx_canvas_raster_end, which takes the pixels as
 * changed.
 */
typedef struct mg_java_gfx_raster {
    void *pixels;
    i32 width, height, stride;
    float matrix[9];
    i32 clip[4];                       /* left, top, right, bottom */
    bool empty;                        /* the clip is empty: nothing is to be drawn */
} mg_java_gfx_raster;
bool mg_java_gfx_canvas_raster(i64 canvas, mg_java_gfx_raster *out);
void mg_java_gfx_canvas_raster_end(i64 canvas);

#ifdef __cplusplus
}
#endif

#endif
