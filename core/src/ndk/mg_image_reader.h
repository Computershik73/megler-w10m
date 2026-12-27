/*
 * Image readers: libmediandk's AImageReader and AImage (ndk/mg_image_reader.c says what they are here), and what the
 * framework's Java needs of them: pictures drawn on a reader's surface go in at one end (drivers/mg_java_images.c), and the
 * app takes them out at the other, each a hardware buffer (ndk/mg_ahb.h).
 */
#ifndef MG_IMAGE_READER_H
#define MG_IMAGE_READER_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_image_reader mg_image_reader;
typedef struct mg_image mg_image;

/* AIMAGE_FORMAT_*, the numbers Java's ImageFormat and PixelFormat have too: those there are planes of. */
enum { MG_IMAGE_RGBA_8888 = 1, MG_IMAGE_RGBX_8888 = 2, MG_IMAGE_RGB_888 = 3, MG_IMAGE_RGB_565 = 4, MG_IMAGE_PRIVATE = 0x22, MG_IMAGE_YUV_420_888 = 0x23 };

/* What taking a picture answers (media_status_t's). */
enum { MG_IMAGE_OK = 0, MG_IMAGE_NONE = -30001, MG_IMAGE_TOO_MANY = -30002 };

/*
 * A reader of pictures: `width` x `height` is what who draws on it finds as its size, a picture may have another. A reference
 * of the caller's; it goes with the last one, and each image taken holds one.
 */
mg_image_reader *mg_image_reader_new(i32 width, i32 height, i32 format, u64 usage, i32 max_images);
void mg_image_reader_hold(mg_image_reader *r);
void mg_image_reader_let_go(mg_image_reader *r);
/* No more pictures: those that wait go, and who draws on it is refused from now on. Images taken stay as they are until they are given back. */
void mg_image_reader_close(mg_image_reader *r);
bool mg_image_reader_open(const mg_image_reader *r);
/* On which display its app draws its pictures (mg_egl_ahb_picture's `which`), where that is known before the first is drawn. */
void mg_image_reader_on_display(mg_image_reader *r, int which);
void mg_image_reader_size(const mg_image_reader *r, i32 *width, i32 *height);

/*
 * The producer's side. begin: an image of width x height to draw into, no one else's until it is posted or given up; NULL
 * where the reader is closed, every image is the app's, or there is no memory. Then either its pixels -- R, G, B, A, rows of
 * width * 4 bytes, the top one first -- are written, or, where mg_image_reader_wants_yuv, its luma and chroma: rows of
 * `stride` bytes (width rounded up to a multiple of 2), then U and V in turn at half the size both ways.
 * post: it is the newest, and native code's listener hears of it, on this thread (Java's reader is told by Java). `time_ns`
 * is what the app is told as its time.
 */
mg_image *mg_image_reader_begin(mg_image_reader *r, i32 width, i32 height);
u8 *mg_image_pixels(mg_image *i);
bool mg_image_reader_wants_yuv(const mg_image_reader *r);
u8 *mg_image_yuv(mg_image *i, i32 *stride, u8 **chroma);
void mg_image_reader_post(mg_image *i, i64 time_ns);
void mg_image_reader_give_up(mg_image *i);
/*
 * Or the picture goes into it on the graphics processor (mg_egl_ahb_picture, ndk/mg_egl.h, has `copy`): false where it is to
 * be written into its pixels after all -- the first pictures of a reader, whose app has not yet shown on which display it
 * draws them, and those of one that reads them itself.
 */
bool mg_image_picture(mg_image *i, bool (*copy)(void *handle, void *user), void *user);

/* The app's: the oldest picture that waits, or the newest (`latest`: the others go), into *out; MG_IMAGE_OK, _NONE or _TOO_MANY. */
int mg_image_reader_take(mg_image_reader *r, bool latest, mg_image **out);
void mg_image_give_back(mg_image *i);
void mg_image_about(const mg_image *i, i32 *width, i32 *height, i64 *time_ns);
/* Its hardware buffer (an AHardwareBuffer, no reference taken): R, G, B, A. NULL where there is no memory for it. */
void *mg_image_buffer(mg_image *i);
/* Its planes by its reader's format: three of YUV_420_888, one of the others, none of PRIVATE. */
typedef struct mg_image_plane {
    u8 *data;
    i32 size, row_stride, pixel_stride;
} mg_image_plane;
int mg_image_planes(mg_image *i, mg_image_plane out[3]);
/*
 * A picture of colours -- R, G, B, A, or B, G, R, A where `bgra`; rows of `row` bytes -- as luma, and as U and V in turn at half the
 * size both ways, both in rows of `stride` bytes (the width rounded up to a multiple of 2 at least): BT.601 under 720 lines
 * and BT.709 from there, video range.
 */
void mg_image_nv12(const u8 *colours, bool bgra, i32 width, i32 height, size_t row, u8 *luma, u8 *chroma, i32 stride);

/*
 * What native code draws on (AImageReader_getWindow): the window of a texture of the framework's whose pictures come here
 * (drivers/mg_java_ndk.c), a reference of the caller's; NULL where there is no framework. And the same once the reader is closed.
 */
struct mg_nwindow;
struct mg_nwindow *mg_java_image_window(mg_image_reader *r);
void mg_java_image_window_gone(struct mg_nwindow *w);

#ifdef __cplusplus
}
#endif

#endif
