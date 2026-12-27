/*
 * libmediandk's image readers: AImageReader and AImage (<media/NdkImageReader.h>, <media/NdkImage.h>), Android 7's and 8's.
 *
 * A reader is a surface to draw on and a queue behind it: each picture drawn there -- by a decoder, a canvas, OpenGL ES --
 * is an image the app takes, reads or draws from its hardware buffer, and gives back.
 *
 * Why. Chromium shows a page's video so from Android 9 on (gpu/command_buffer/service/image_reader_gl_owner.cc): its
 * MediaCodec draws on the surface of an AImageReader, and each picture's hardware buffer is made an EGL image of. With no
 * such functions here a call of one answered 0, which is AMEDIA_OK, and no reader: 620 pictures were decoded and none
 * shown. Chrome's page kept a black field with the sound going on (an HP Elite x3, 0.1.0.996), and a browser on Android's
 * WebView lost the whole page for as long as the video played ("Unable to initialize GrPromiseImageTexture"; Lightning on a
 * Lumia 950 XL, 0.1.0.989).
 *
 * What a picture is here: a hardware buffer of R, G, B, A (ndk/mg_ahb.c), whatever the reader's format -- Android's own are
 * the decoder's YUV, which its OpenGL ES turns into colour as it samples them; so do Megler's decoders on the graphics
 * processor before a picture comes here. A reader of YUV_420_888 for the CPU has its luma and chroma, made of the colours
 * where the picture did not come so, as the image's planes are first asked for; its buffer the other way round.
 *
 * The producer's side is Java's (megler.media.ReaderTexture, a SurfaceTexture whose pictures go here: drivers/
 * mg_java_images.c), so that whatever can draw on a texture's surface can draw on a reader's: MediaCodec, lockCanvas, native
 * code's window (ANativeWindow_lock, an EGL surface), the camera's preview.
 *
 * As Android has it: at most `maxImages` images are the app's at once; a reader has one more for who draws, and a picture
 * that comes while all of them are taken or wait takes the place of the oldest that waits, so that who draws never stands
 * still. No picture has a fence: it is ready when it is there.
 */
#include <stdlib.h>
#include <string.h>

#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../drivers/mg_java.h"
#include "../drivers/mg_java_gfx.h"
#include "../host/mg_host.h"
#include "../ld/mg_ld.h"
#include "mg_ahb.h"
#include "mg_egl.h"
#include "mg_image_reader.h"
#include "mg_ndk.h"

#define READER_MAGIC 0x52644D49u       /* "IMdR" */
#define IMAGE_MAGIC 0x67614D49u        /* "IMag" */
#define MOST_IMAGES 64                 /* BufferQueue's slots */

/* media_status_t */
enum { E_UNKNOWN = -10000, E_UNSUPPORTED = -10002, E_OBJECT = -10003, E_PARAMETER = -10004 };

#define U_CPU_READ_MASK 0xFull
#define U_CPU_READ_OFTEN 3ull
#define U_PROTECTED 0x4000ull

/* AImageReader_ImageListener and AImageReader_BufferRemovedListener. */
typedef struct g_image_listener {
    void *context;
    void (*on_image)(void *context, mg_image_reader *reader);
} g_image_listener;
typedef struct g_removed_listener {
    void *context;
    void (*on_removed)(void *context, mg_image_reader *reader, void *buffer);
} g_removed_listener;

struct mg_image {
    u32 magic;
    mg_image_reader *reader;
    mg_image *next;                    /* of its reader's free ones, or of those that wait, the oldest first */
    i32 width, height;                 /* 0: it has no memory yet */
    i64 time_ns;
    mg_ahb *buffer;                    /* R, G, B, A */
    u8 *yuv;                           /* the luma, then U and V in turn (yuv_stride) */
    u8 *packed;                        /* RGB_888 or RGB_565 */
    bool rgba_there, yuv_there, packed_there;      /* which of them have the picture */
    bool there_already;                /* the buffer has it, on the graphics processor (mg_image_picture) */
    bool taken;                        /* the app has it */
};

struct mg_image_reader {
    u32 magic;
    volatile i32 refs;
    mg_lock lock;                      /* what follows */
    i32 width, height, format, max_images;
    u64 usage;
    bool closed;
    mg_image *free, *waiting;
    int images, taken;                 /* how many there are, and how many of them the app has */
    g_image_listener listener;
    g_removed_listener removed;
    mg_nwindow *window;                /* what native code draws on (AImageReader_getWindow): a reference of the reader's */
    int display;                       /* the display its app draws its pictures on (mg_egl_ahb_picture's `which`), once one was; -1 before */
    u32 posted, unread, direct;
    volatile i32 telling;              /* listeners being called now */
};
static MG_THREAD_LOCAL mg_image_reader *t_telling;    /* the reader this thread is calling the listeners of */

/* ------------------------------------------------------------------ images */

static i32 yuv_stride(i32 width) { return (width + 1) & ~1; }
static size_t yuv_bytes(i32 width, i32 height) { return (size_t)yuv_stride(width) * ((size_t)height + (size_t)((height + 1) / 2)); }

/* The memory of an image that is no one's, let go of: it is to be of another size, or goes. */
static void image_empty(mg_image *i)
{
    mg_ahb *b = i->buffer;
    g_removed_listener l;
    if (b) {
        mg_lock_acquire(&i->reader->lock);
        l = i->reader->removed;
        mg_lock_release(&i->reader->lock);
        if (l.on_removed) MG_GFN(void (*)(void *, mg_image_reader *, void *), l.on_removed)(l.context, i->reader, b);
        mg_ahb_let_go(b);
    }
    free(i->yuv);
    free(i->packed);
    i->buffer = NULL;
    i->yuv = i->packed = NULL;
    i->rgba_there = i->yuv_there = i->packed_there = false;
}

static void image_free(mg_image *i)
{
    if (!i) return;
    image_empty(i);
    i->magic = 0;
    free(i);
}

static void images_free(mg_image *first)
{
    while (first) {
        mg_image *next = first->next;
        image_free(first);
        first = next;
    }
}

u8 *mg_image_pixels(mg_image *i)
{
    u8 *p;
    if (!i->buffer) i->buffer = mg_ahb_new((u32)i->width, (u32)i->height, i->reader->usage & ~(u64)U_PROTECTED);
    p = i->buffer ? mg_ahb_pixels(i->buffer) : NULL;
    if (p) i->rgba_there = true;
    return p;
}

bool mg_image_picture(mg_image *i, bool (*copy)(void *, void *), void *user)
{
    mg_image_reader *r = i->reader;
    if (r->display < 0 || mg_image_reader_wants_yuv(r)) return false;
    if (!i->buffer) i->buffer = mg_ahb_new((u32)i->width, (u32)i->height, r->usage & ~(u64)U_PROTECTED);
    if (!i->buffer || !mg_egl_ahb_picture(i->buffer, r->display, copy, user)) return false;
    i->rgba_there = i->there_already = true;
    r->direct++;
    return true;
}

u8 *mg_image_yuv(mg_image *i, i32 *stride, u8 **chroma)
{
    if (!i->yuv) i->yuv = (u8 *)malloc(yuv_bytes(i->width, i->height));
    if (!i->yuv) return NULL;
    *stride = yuv_stride(i->width);
    *chroma = i->yuv + (size_t)*stride * (size_t)i->height;
    i->yuv_there = true;
    return i->yuv;
}

/*
 * The colours' luma and chroma, in 256ths: BT.601 under 720 lines and BT.709 from there, video range, which is what Android's
 * decoders and who reads them take a stream that does not say to be (drivers/mg_java_media.c turns pictures into colour so).
 */
void mg_image_nv12(const u8 *colours, bool bgra, i32 width, i32 height, size_t row, u8 *luma, u8 *chroma, i32 stride)
{
    const bool b709 = height >= 720;
    const i32 yr = b709 ? 47 : 66, yg = b709 ? 157 : 129, yb = b709 ? 16 : 25;
    const i32 ur = b709 ? -26 : -38, ug = b709 ? -87 : -74, ub = b709 ? 113 : 112, vr = 112, vg = b709 ? -102 : -94, vb = b709 ? -10 : -18;
    const int R = bgra ? 2 : 0, B = 2 - R;
    i32 x, y;
    for (y = 0; y < height; y++) {
        const u8 *s = colours + (size_t)y * row;
        u8 *d = luma + (size_t)y * (size_t)stride;
        for (x = 0; x < width; x++, s += 4) d[x] = (u8)(((yr * s[R] + yg * s[1] + yb * s[B] + 128) >> 8) + 16);
        if (stride > width) d[width] = d[width - 1];
    }
    for (y = 0; y < height; y += 2) {
        const u8 *s0 = colours + (size_t)y * row, *s1 = y + 1 < height ? s0 + row : s0;
        u8 *d = chroma + (size_t)(y / 2) * (size_t)stride;
        for (x = 0; x < width; x += 2, d += 2) {
            const i32 a = x * 4, b = x + 1 < width ? a + 4 : a;
            const i32 r = s0[a + R] + s0[b + R] + s1[a + R] + s1[b + R], g = s0[a + 1] + s0[b + 1] + s1[a + 1] + s1[b + 1], bl = s0[a + B] + s0[b + B] + s1[a + B] + s1[b + B];
            d[0] = (u8)(((ur * r + ug * g + ub * bl + 512) >> 10) + 128);
            d[1] = (u8)(((vr * r + vg * g + vb * bl + 512) >> 10) + 128);
        }
    }
}

static bool make_yuv(mg_image *i)
{
    const u8 *rgba = i->rgba_there && i->buffer ? mg_ahb_read(i->buffer) : NULL;
    i32 stride;
    u8 *luma, *chroma;
    if (!rgba || !(luma = mg_image_yuv(i, &stride, &chroma))) return false;
    mg_image_nv12(rgba, false, i->width, i->height, (size_t)i->width * 4, luma, chroma, stride);
    return true;
}

/* And the colours of a picture that came as luma and chroma. */
static bool make_rgba(mg_image *i)
{
    megler_codec_picture p;
    u8 *rgba;
    if (!i->yuv_there || !(rgba = mg_image_pixels(i))) return false;
    memset(&p, 0, sizeof(p));
    p.format = MEGLER_CODEC_NV12;
    p.width = i->width;
    p.height = i->height;
    p.stride = p.chroma_stride = yuv_stride(i->width);
    p.data = i->yuv;
    p.chroma = i->yuv + (size_t)p.stride * (size_t)i->height;
    if (!mg_mcodec_render(&p, rgba, i->width, i->height, i->width * 4)) return false;
    mg_java_gfx_swap_opaque(rgba, rgba, (size_t)i->width * (size_t)i->height);
    mg_ahb_written(i->buffer);
    return true;
}

void *mg_image_buffer(mg_image *i)
{
    void *b;
    mg_lock_acquire(&i->reader->lock);
    b = i->rgba_there || make_rgba(i) ? i->buffer : NULL;
    mg_lock_release(&i->reader->lock);
    return b;
}

static bool make_packed(mg_image *i, int bpp)
{
    const u8 *s = i->rgba_there || make_rgba(i) ? mg_ahb_read(i->buffer) : NULL;
    size_t n = (size_t)i->width * (size_t)i->height, k;
    u8 *d;
    if (!s || (!i->packed && !(i->packed = (u8 *)malloc(n * (size_t)bpp)))) return false;
    for (k = 0, d = i->packed; k < n; k++, s += 4, d += bpp) {
        if (bpp == 3) {
            memcpy(d, s, 3);
        } else {
            const u32 v = ((u32)s[0] >> 3) << 11 | ((u32)s[1] >> 2) << 5 | (u32)s[2] >> 3;
            d[0] = (u8)v;
            d[1] = (u8)(v >> 8);
        }
    }
    i->packed_there = true;
    return true;
}

int mg_image_planes(mg_image *i, mg_image_plane out[3])
{
    const i32 format = i->reader->format, w = i->width, h = i->height;
    int n = 0, bpp = format == MG_IMAGE_RGB_888 ? 3 : format == MG_IMAGE_RGB_565 ? 2 : 4;
    mg_lock_acquire(&i->reader->lock);
    switch (format) {
    case MG_IMAGE_YUV_420_888:
        if (i->yuv_there || make_yuv(i)) {
            const i32 stride = yuv_stride(w), chroma = stride * ((h + 1) / 2) - 1;
            out[0].data = i->yuv;
            out[0].size = stride * (h - 1) + w;
            out[1].data = i->yuv + (size_t)stride * (size_t)h;
            out[2].data = out[1].data + 1;
            out[1].size = out[2].size = chroma;
            out[0].row_stride = out[1].row_stride = out[2].row_stride = stride;
            out[0].pixel_stride = 1;
            out[1].pixel_stride = out[2].pixel_stride = 2;
            n = 3;
        }
        break;
    case MG_IMAGE_RGBA_8888: case MG_IMAGE_RGBX_8888: case MG_IMAGE_RGB_888: case MG_IMAGE_RGB_565:
        if (bpp == 4 ? i->rgba_there || make_rgba(i) : i->packed_there || make_packed(i, bpp)) {
            out[0].data = bpp == 4 ? mg_ahb_read(i->buffer) : i->packed;
            if (!out[0].data) break;
            out[0].row_stride = w * bpp;
            out[0].pixel_stride = bpp;
            out[0].size = w * h * bpp;
            n = 1;
        }
        break;
    default:
        break;
    }
    mg_lock_release(&i->reader->lock);
    return n;
}

void mg_image_about(const mg_image *i, i32 *width, i32 *height, i64 *time_ns)
{
    if (width) *width = i->width;
    if (height) *height = i->height;
    if (time_ns) *time_ns = i->time_ns;
}

/* ------------------------------------------------------------------ the reader */

mg_image_reader *mg_image_reader_new(i32 width, i32 height, i32 format, u64 usage, i32 max_images)
{
    mg_image_reader *r = (mg_image_reader *)calloc(1, sizeof(*r));
    if (!r) return NULL;
    r->magic = READER_MAGIC;
    r->refs = 1;
    mg_lock_init(&r->lock);
    r->width = width;
    r->height = height;
    r->format = format;
    r->usage = usage;
    r->max_images = max_images < 1 ? 1 : max_images > MOST_IMAGES ? MOST_IMAGES : max_images;
    r->display = -1;
    return r;
}

void mg_image_reader_hold(mg_image_reader *r)
{
    if (r) mg_atomic_add(&r->refs, 1);
}

void mg_image_reader_let_go(mg_image_reader *r)
{
    if (!r || mg_atomic_add(&r->refs, -1) > 0) return;
    mg_image_reader_close(r);
    r->magic = 0;
    free(r);
}

bool mg_image_reader_open(const mg_image_reader *r) { return r && !r->closed; }

void mg_image_reader_on_display(mg_image_reader *r, int which) { r->display = which; }

void mg_image_reader_size(const mg_image_reader *r, i32 *width, i32 *height)
{
    *width = r->width;
    *height = r->height;
}

bool mg_image_reader_wants_yuv(const mg_image_reader *r) { return r->format == MG_IMAGE_YUV_420_888 && (r->usage & U_CPU_READ_MASK) != 0; }

void mg_image_reader_close(mg_image_reader *r)
{
    mg_image *free_ones, *waiting;
    mg_nwindow *window;
    bool first;
    mg_lock_acquire(&r->lock);
    first = !r->closed;
    r->closed = true;
    memset(&r->listener, 0, sizeof(r->listener));
    memset(&r->removed, 0, sizeof(r->removed));
    free_ones = r->free;
    waiting = r->waiting;
    window = r->window;
    r->free = r->waiting = NULL;
    r->window = NULL;
    mg_lock_release(&r->lock);
    images_free(free_ones);
    images_free(waiting);
    if (window) {
        mg_java_image_window_gone(window);
        mg_nwindow_release(window);
    }
    /* (Who calls a listener now has its word of before: the app may take what it is given with it away once this returns.) */
    while (r->telling > (t_telling == r ? 1 : 0)) mg_sleep_ns(200000);
    if (first && r->posted) {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 32)
            mg_info("image reader: one of %d images at most closed: %u pictures came, %u of them on the graphics processor alone, %u never taken", (int)r->max_images,
                    (unsigned)r->posted, (unsigned)r->direct, (unsigned)r->unread);
    }
}

mg_image *mg_image_reader_begin(mg_image_reader *r, i32 width, i32 height)
{
    mg_image *i = NULL, **at;
    if (!r || width <= 0 || height <= 0 || width > 16384 || height > 16384) return NULL;
    mg_lock_acquire(&r->lock);
    if (!r->closed) {
        /* (One of this size first, given back last: its memory and its texture are used again.) */
        for (at = &r->free; *at && !i; at = i ? at : &(*at)->next)
            if ((*at)->width == width && (*at)->height == height) {
                i = *at;
                *at = i->next;
            }
        if (!i && r->free) {
            i = r->free;
            r->free = i->next;
        }
        if (!i && r->images <= r->max_images && (i = (mg_image *)calloc(1, sizeof(*i))) != NULL) {
            i->magic = IMAGE_MAGIC;
            i->reader = r;
            r->images++;
        }
        if (!i && r->waiting) {
            i = r->waiting;
            r->waiting = i->next;
            r->unread++;
        }
    }
    mg_lock_release(&r->lock);
    if (!i) return NULL;
    i->next = NULL;
    if (i->width != width || i->height != height) {
        image_empty(i);
        i->width = width;
        i->height = height;
    }
    i->rgba_there = i->yuv_there = i->packed_there = i->there_already = false;
    return i;
}

void mg_image_reader_give_up(mg_image *i)
{
    mg_image_reader *r = i->reader;
    mg_lock_acquire(&r->lock);
    if (!r->closed) {
        i->next = r->free;
        r->free = i;
        i = NULL;
    }
    mg_lock_release(&r->lock);
    image_free(i);
}

void mg_image_reader_post(mg_image *i, i64 time_ns)
{
    mg_image_reader *r = i->reader, *before = t_telling;
    g_image_listener l;
    mg_image **at;
    if (!i->rgba_there && !i->yuv_there) {
        mg_image_reader_give_up(i);
        return;
    }
    if (i->rgba_there && !i->there_already) mg_ahb_written(i->buffer);
    i->time_ns = time_ns;
    mg_lock_acquire(&r->lock);
    if (r->closed) {
        mg_lock_release(&r->lock);
        image_free(i);
        return;
    }
    i->next = NULL;
    for (at = &r->waiting; *at; at = &(*at)->next) {}
    *at = i;
    r->posted++;
    l = r->listener;
    mg_atomic_add(&r->telling, 1);
    mg_lock_release(&r->lock);
    t_telling = r;
    if (l.on_image) MG_GFN(void (*)(void *, mg_image_reader *), l.on_image)(l.context, r);
    t_telling = before;
    mg_atomic_add(&r->telling, -1);
}

int mg_image_reader_take(mg_image_reader *r, bool latest, mg_image **out)
{
    mg_image *i = NULL;
    int status = MG_IMAGE_NONE;
    mg_lock_acquire(&r->lock);
    if (r->taken >= r->max_images) {
        status = MG_IMAGE_TOO_MANY;
    } else if ((i = r->waiting) != NULL) {
        while (latest && i->next) {
            mg_image *newer = i->next;
            i->next = r->free;
            r->free = i;
            r->unread++;
            i = newer;
        }
        r->waiting = i->next;
        i->next = NULL;
        i->taken = true;
        r->taken++;
        mg_atomic_add(&r->refs, 1);
        status = MG_IMAGE_OK;
    }
    mg_lock_release(&r->lock);
    *out = i;
    return status;
}

void mg_image_give_back(mg_image *i)
{
    mg_image_reader *r = i->reader;
    mg_lock_acquire(&r->lock);
    if (!i->taken) {
        mg_lock_release(&r->lock);
        return;
    }
    i->taken = false;
    r->taken--;
    if (i->buffer && i->buffer->used) r->display = i->buffer->display;
    if (!r->closed) {
        i->next = r->free;
        r->free = i;
        i = NULL;
    }
    mg_lock_release(&r->lock);
    image_free(i);
    mg_image_reader_let_go(r);
}

/* ------------------------------------------------------------------ AImageReader */

static mg_image_reader *reader_of(const void *p)
{
    mg_image_reader *r = (mg_image_reader *)(mg_addr)p;
    return r && r->magic == READER_MAGIC ? r : NULL;
}

static bool format_is_known(i32 format, u64 usage)
{
    switch (format) {
    case MG_IMAGE_RGBA_8888: case MG_IMAGE_RGBX_8888: case MG_IMAGE_RGB_888: case MG_IMAGE_RGB_565: case MG_IMAGE_YUV_420_888:
    case 0x16: case 0x100: case 0x20: case 0x24: case 0x25: case 0x26: case 0x44363159: case 0x101: case 0x20203859: case 0x48454946:     /* half floats, JPEG, RAW, depth, Y8, HEIC */
        return true;
    case MG_IMAGE_PRIVATE:
        return !(usage & 6);           /* (not for the CPU to read) */
    default:
        return false;
    }
}

static int g_reader_new_with_usage(i32 width, i32 height, i32 format, u64 usage, i32 max_images, mg_image_reader **out)
{
    static volatile i32 said;
    mg_image_reader *r;
    if (!out) return E_PARAMETER;
    *out = NULL;
    if (width <= 0 || height <= 0 || max_images <= 0 || max_images > MOST_IMAGES || !format_is_known(format, usage)) {
        mg_note_once("image reader: AImageReader_new of %dx%d, format 0x%x, usage 0x%llx, %d images: refused, as Android refuses it", (int)width, (int)height, (unsigned)format,
                     (unsigned long long)usage, (int)max_images);
        return E_PARAMETER;
    }
    if (usage & U_PROTECTED) {
        mg_note_once("image reader: AImageReader_newWithUsage for protected pictures: there are none here, refused");
        return E_UNSUPPORTED;
    }
    r = mg_image_reader_new(width, height, format, usage, max_images);
    if (!r) return E_UNKNOWN;
    if (mg_atomic_add(&said, 1) <= 4)
        mg_info("image reader: native code has one (AImageReader): %dx%d, format 0x%x, usage 0x%llx, %d images at most", (int)width, (int)height, (unsigned)format,
                (unsigned long long)usage, (int)max_images);
    *out = r;
    return MG_IMAGE_OK;
}

static int g_reader_new(i32 width, i32 height, i32 format, i32 max_images, mg_image_reader **out)
{
    return g_reader_new_with_usage(width, height, format, U_CPU_READ_OFTEN, max_images, out);
}

static void g_reader_delete(void *reader)
{
    mg_image_reader *r = reader_of(reader);
    if (!r) return;
    mg_image_reader_close(r);
    mg_image_reader_let_go(r);
}

/* The window is made as it is first asked for, by the framework's Java (drivers/mg_java_ndk.c), and is the reader's: the app does not let go of it. */
static int g_reader_window(void *reader, mg_nwindow **out)
{
    mg_image_reader *r = reader_of(reader);
    mg_nwindow *made;
    if (!r || !out) return E_PARAMETER;
    *out = NULL;
    mg_lock_acquire(&r->lock);
    *out = r->window;
    mg_lock_release(&r->lock);
    if (*out) return MG_IMAGE_OK;
    made = mg_java_image_window(r);
    if (!made) return E_UNKNOWN;
    mg_lock_acquire(&r->lock);
    if (!r->window && !r->closed) {
        r->window = made;
        made = NULL;
    }
    *out = r->window;
    mg_lock_release(&r->lock);
    if (made) mg_nwindow_release(made);
    return *out ? MG_IMAGE_OK : E_UNKNOWN;
}

#define GETTER(name, field)                                  \
    static int name(const void *reader, i32 *out)            \
    {                                                        \
        const mg_image_reader *r = reader_of(reader);        \
        if (!r || !out) return E_PARAMETER;                  \
        *out = r->field;                                     \
        return MG_IMAGE_OK;                                  \
    }
GETTER(g_reader_width, width)
GETTER(g_reader_height, height)
GETTER(g_reader_format, format)
GETTER(g_reader_max, max_images)
#undef GETTER

static int take(void *reader, bool latest, mg_image **out)
{
    mg_image_reader *r = reader_of(reader);
    if (!r || !out) return E_PARAMETER;
    return mg_image_reader_take(r, latest, out);
}

static int g_reader_next(void *reader, mg_image **out) { return take(reader, false, out); }
static int g_reader_latest(void *reader, mg_image **out) { return take(reader, true, out); }

/* (The fence an image is ready at: none, -1, as it is there when it is taken.) */
static int g_reader_next_async(void *reader, mg_image **out, i32 *fence)
{
    if (!fence) return E_PARAMETER;
    *fence = -1;
    return take(reader, false, out);
}
static int g_reader_latest_async(void *reader, mg_image **out, i32 *fence)
{
    if (!fence) return E_PARAMETER;
    *fence = -1;
    return take(reader, true, out);
}

static int g_reader_listener(void *reader, const g_image_listener *l)
{
    mg_image_reader *r = reader_of(reader);
    if (!r) return E_PARAMETER;
    mg_lock_acquire(&r->lock);
    if (l) r->listener = *l;
    else memset(&r->listener, 0, sizeof(r->listener));
    mg_lock_release(&r->lock);
    return MG_IMAGE_OK;
}

static int g_reader_removed(void *reader, const g_removed_listener *l)
{
    mg_image_reader *r = reader_of(reader);
    if (!r) return E_PARAMETER;
    mg_lock_acquire(&r->lock);
    if (l) r->removed = *l;
    else memset(&r->removed, 0, sizeof(r->removed));
    mg_lock_release(&r->lock);
    return MG_IMAGE_OK;
}

/* ------------------------------------------------------------------ AImage */

static mg_image *image_of(const void *p)
{
    mg_image *i = (mg_image *)(mg_addr)p;
    return i && i->magic == IMAGE_MAGIC && i->taken ? i : NULL;
}

static void g_image_delete(void *image)
{
    mg_image *i = image_of(image);
    if (i) mg_image_give_back(i);
}

/* (What the graphics processor still draws of it is before whatever is drawn into it next, in the order of the one device: ndk/mg_egl.c.) */
static void g_image_delete_async(void *image, i32 fence)
{
    if (fence >= 0) mg_fd_close(fence);
    g_image_delete(image);
}

static int g_image_width(const void *image, i32 *out)
{
    const mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = i ? i->width : -1;
    return i ? MG_IMAGE_OK : E_OBJECT;
}

static int g_image_height(const void *image, i32 *out)
{
    const mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = i ? i->height : -1;
    return i ? MG_IMAGE_OK : E_OBJECT;
}

static int g_image_format(const void *image, i32 *out)
{
    const mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = i ? i->reader->format : -1;
    return i ? MG_IMAGE_OK : E_OBJECT;
}

static int g_image_crop(const void *image, i32 *rect)
{
    const mg_image *i = image_of(image);
    if (!image || !rect) return E_PARAMETER;
    if (!i) return E_OBJECT;
    rect[0] = rect[1] = 0;
    rect[2] = i->width;
    rect[3] = i->height;
    return MG_IMAGE_OK;
}

static int g_image_time(const void *image, i64 *out)
{
    const mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = i ? i->time_ns : -1;
    return i ? MG_IMAGE_OK : E_OBJECT;
}

static int planes_by_format(i32 format)
{
    switch (format) {
    case MG_IMAGE_YUV_420_888: return 3;
    case MG_IMAGE_PRIVATE: return 0;
    default: return 1;
    }
}

static int g_image_plane_count(const void *image, i32 *out)
{
    const mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = i ? planes_by_format(i->reader->format) : -1;
    return i ? MG_IMAGE_OK : E_OBJECT;
}

static int plane(const void *image, i32 index, mg_image_plane *out)
{
    mg_image *i = image_of(image);
    mg_image_plane p[3];
    int n;
    if (!image) return E_PARAMETER;
    if (!i) return E_OBJECT;
    if (index < 0 || index >= planes_by_format(i->reader->format)) return E_PARAMETER;
    n = mg_image_planes(i, p);
    if (index >= n) return E_UNSUPPORTED;
    *out = p[index];
    return MG_IMAGE_OK;
}

static int g_image_pixel_stride(const void *image, i32 index, i32 *out)
{
    mg_image_plane p;
    const int status = out ? plane(image, index, &p) : E_PARAMETER;
    if (status == MG_IMAGE_OK) *out = p.pixel_stride;
    return status;
}

static int g_image_row_stride(const void *image, i32 index, i32 *out)
{
    mg_image_plane p;
    const int status = out ? plane(image, index, &p) : E_PARAMETER;
    if (status == MG_IMAGE_OK) *out = p.row_stride;
    return status;
}

static int g_image_plane_data(const void *image, i32 index, u8 **data, i32 *size)
{
    mg_image_plane p;
    const int status = data && size ? plane(image, index, &p) : E_PARAMETER;
    if (status == MG_IMAGE_OK) {
        *data = p.data;
        *size = p.size;
    }
    return status;
}

/* (No reference is taken for the app, as on Android: it acquires one to keep the buffer past the image.) */
static int g_image_buffer(const void *image, void **out)
{
    mg_image *i = image_of(image);
    if (!image || !out) return E_PARAMETER;
    *out = NULL;
    if (!i) return E_OBJECT;
    *out = mg_image_buffer(i);
    return *out ? MG_IMAGE_OK : E_UNKNOWN;
}

static const mg_sym g_tab[] = {
    MG_WRAP("AImageReader_new", g_reader_new),
    MG_WRAP("AImageReader_newWithUsage", g_reader_new_with_usage),
    MG_WRAP("AImageReader_delete", g_reader_delete),
    MG_WRAP("AImageReader_getWindow", g_reader_window),
    MG_WRAP("AImageReader_getWidth", g_reader_width),
    MG_WRAP("AImageReader_getHeight", g_reader_height),
    MG_WRAP("AImageReader_getFormat", g_reader_format),
    MG_WRAP("AImageReader_getMaxImages", g_reader_max),
    MG_WRAP("AImageReader_acquireNextImage", g_reader_next),
    MG_WRAP("AImageReader_acquireLatestImage", g_reader_latest),
    MG_WRAP("AImageReader_acquireNextImageAsync", g_reader_next_async),
    MG_WRAP("AImageReader_acquireLatestImageAsync", g_reader_latest_async),
    MG_WRAP("AImageReader_setImageListener", g_reader_listener),
    MG_WRAP("AImageReader_setBufferRemovedListener", g_reader_removed),
    MG_WRAP("AImage_delete", g_image_delete),
    MG_WRAP("AImage_deleteAsync", g_image_delete_async),
    MG_WRAP("AImage_getWidth", g_image_width),
    MG_WRAP("AImage_getHeight", g_image_height),
    MG_WRAP("AImage_getFormat", g_image_format),
    MG_WRAP("AImage_getCropRect", g_image_crop),
    MG_WRAP("AImage_getTimestamp", g_image_time),
    MG_WRAP("AImage_getNumberOfPlanes", g_image_plane_count),
    MG_WRAP("AImage_getPlanePixelStride", g_image_pixel_stride),
    MG_WRAP("AImage_getPlaneRowStride", g_image_row_stride),
    MG_WRAP("AImage_getPlaneData", g_image_plane_data),
    MG_WRAP("AImage_getHardwareBuffer", g_image_buffer),
    MG_END
};

const mg_sym *mg_image_reader_table(void) { return g_tab; }
