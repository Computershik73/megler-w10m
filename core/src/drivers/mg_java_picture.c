/*
 * The NDK's picture decoder, AImageDecoder (android/imagedecoder.h; libjnigraphics, from API 30): a picture file's bytes --
 * the app's memory, a file's, an asset's -- decoded by native code into memory of its own. Native code is told API 28 here
 * and the framework's Java says 34 (mg_bionic.h, mg_sdk_level), and there is code that goes by the Java's: YouTube 21.44's
 * libgoogle3.so calls these through weak imports without asking, and with none of them there it was a call through a null
 * pointer, the app's end some seconds after its start (report 308).
 *
 * The decoders are those under the framework's BitmapFactory (mg_java_gfx_picture: the core's WebP and PNG, the shell's
 * for the rest), which give B, G, R, A, premultiplied, at the size asked for. The rest is here, as Android's
 * imagedecoder.cpp and hwui's ImageDecoder have it: a JPEG stands as its EXIF orientation says, and the size said is that
 * one (BitmapFactory turns nothing); what the header says; the format asked for -- RGBA_8888, RGB_565 for a picture without
 * alpha, A_8 for a grey one, RGBA_F16 --, colours not multiplied by alpha, a crop out of the scaled picture; and what each
 * call refuses. A data space is taken, and the pixels stay sRGB's. An animated picture is its first frame, as the
 * framework's ImageDecoder shows it, and is said to be still.
 */
#include <stdlib.h>
#include <string.h>

#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../ld/mg_ld.h"
#include "../mg_core.h"
#include "mg_java_gfx.h"

enum {
    G_SUCCESS = 0, G_INCOMPLETE = -1, G_ERROR = -2, G_INVALID_CONVERSION = -3, G_INVALID_SCALE = -4, G_BAD_PARAMETER = -5,
    G_INVALID_INPUT = -6, G_SEEK_ERROR = -7, G_INTERNAL_ERROR = -8, G_UNSUPPORTED_FORMAT = -9, G_FINISHED = -10,
    G_INVALID_STATE = -11,
};
/* AndroidBitmapFormat, its alpha flags, and ADATASPACE_SRGB. */
enum { G_NONE = 0, G_RGBA_8888 = 1, G_RGB_565 = 4, G_A_8 = 8, G_RGBA_F16 = 9, G_RGBA_1010102 = 10 };
enum { G_ALPHA_PREMUL = 0, G_ALPHA_OPAQUE = 1 };
#define G_SRGB 142671872

/* ARect. */
typedef struct g_rect { i32 left, top, right, bottom; } g_rect;

typedef struct g_about {
    const char *mime;                  /* NULL: no picture Android's decoder reads */
    bool alpha, grey;
    int turn;                          /* EXIF's orientation, 1 to 8 */
} g_about;

typedef struct g_decoder {
    const u8 *data;                    /* the app's, which keeps it until the decoder is deleted */
    size_t size;
    u8 *owned;                         /* a file's bytes, read whole */
    int reader;                        /* mg_java_gfx_picture's */
    g_about about;
    int w, h;                          /* the picture's size as it stands, its orientation done */
    int target_w, target_h;
    g_rect crop;
    bool cropped, straight;
    int format;
} g_decoder;

/* ------------------------------------------------------------------ what a file's header says */

static u32 rd16(const u8 *p, bool big) { return big ? (u32)p[0] << 8 | p[1] : (u32)p[1] << 8 | p[0]; }
static u32 rd32(const u8 *p, bool big) { return big ? rd16(p, true) << 16 | rd16(p + 2, true) : rd16(p + 2, false) << 16 | rd16(p, false); }

/* The orientation in a TIFF block's first directory (tag 0x0112), as an EXIF block is one: 1 when it says none. */
static int tiff_turn(const u8 *t, size_t n)
{
    bool big;
    u32 at, i, count;
    if (n >= 6 && !memcmp(t, "Exif\0\0", 6)) {
        t += 6;
        n -= 6;
    }
    if (n < 10) return 1;
    if (!memcmp(t, "II*\0", 4)) big = false;
    else if (!memcmp(t, "MM\0*", 4)) big = true;
    else return 1;
    at = rd32(t + 4, big);
    if (at > n - 2) return 1;
    count = rd16(t + at, big);
    for (i = 0; i < count && (size_t)at + 2 + 12 * (size_t)(i + 1) <= n; i++) {
        const u8 *e = t + at + 2 + 12 * (size_t)i;
        if (rd16(e, big) == 0x0112) {
            const u32 v = rd16(e + 8, big);
            return rd16(e + 2, big) == 3 && v >= 1 && v <= 8 ? (int)v : 1;
        }
    }
    return 1;
}

/* A JPEG's: no alpha, grey with one component, its orientation from the EXIF block before its frame. */
static void about_jpeg(const u8 *d, size_t n, g_about *a)
{
    size_t at = 2;
    a->mime = "image/jpeg";
    while (at + 4 <= n) {
        const u8 mark = d[at + 1];
        size_t len;
        if (d[at] != 0xFF || mark == 0xFF) {
            at++;
            continue;
        }
        if (mark == 0x01 || (mark >= 0xD0 && mark <= 0xD8)) {
            at += 2;
            continue;
        }
        if (mark == 0xD9 || mark == 0xDA) return;
        len = rd16(d + at + 2, true);
        if (len < 2 || len > n - at - 2) return;
        if (mark == 0xE1 && len >= 8 && !memcmp(d + at + 4, "Exif\0\0", 6)) a->turn = tiff_turn(d + at + 4, len - 2);
        if (mark >= 0xC0 && mark <= 0xCF && mark != 0xC4 && mark != 0xC8 && mark != 0xCC) {
            a->grey = len >= 8 && d[at + 9] == 1;
            return;
        }
        at += 2 + len;
    }
}

/* A PNG's: alpha in its colour type or a tRNS chunk, grey of eight bits at most. */
static void about_png(const u8 *d, size_t n, g_about *a)
{
    size_t at = 8;
    a->mime = "image/png";
    if (n < 26) return;
    a->alpha = (d[25] & 4) != 0;
    a->grey = d[25] == 0 && d[24] <= 8;
    while (at + 12 <= n && memcmp(d + at + 4, "IDAT", 4) != 0) {
        const u32 len = rd32(d + at, true);
        if (!memcmp(d + at + 4, "tRNS", 4)) {
            a->alpha = true;
            a->grey = false;
        }
        if (len > n - at - 12) return;
        at += (size_t)len + 12;
    }
}

/* A WebP's: lossy without alpha, lossless as its header's bit says, an extended one as its flags say; its EXIF block's turn. */
static void about_webp(const u8 *d, size_t n, g_about *a)
{
    size_t at = 12;
    a->mime = "image/webp";
    if (n >= 25 && !memcmp(d + 12, "VP8L", 4)) a->alpha = (d[24] & 0x10) != 0;
    if (n < 30 || memcmp(d + 12, "VP8X", 4) != 0) return;
    a->alpha = (d[20] & 0x10) != 0;
    if (!(d[20] & 0x08)) return;
    while (at + 8 <= n) {
        const u32 len = rd32(d + at + 4, false);
        if (len > n - at - 8) return;
        if (!memcmp(d + at, "EXIF", 4)) {
            a->turn = tiff_turn(d + at + 8, len);
            return;
        }
        at += 8 + (size_t)len + (len & 1);
    }
}

/* A GIF's: whether its first frame has a colour that shows what is behind it. */
static void about_gif(const u8 *d, size_t n, g_about *a)
{
    size_t at = 13;
    a->mime = "image/gif";
    if (n < 13) return;
    if (d[10] & 0x80) at += (size_t)3 << ((d[10] & 7) + 1);
    while (at + 8 <= n && d[at] == 0x21) {
        if (d[at + 1] == 0xF9) {
            a->alpha = (d[at + 3] & 1) != 0;
            return;
        }
        at += 2;
        while (at < n && d[at]) at += (size_t)d[at] + 1;
        at++;
    }
}

static g_about about(const u8 *d, size_t n)
{
    static const u8 png[8] = { 0x89, 'P', 'N', 'G', 13, 10, 26, 10 };
    g_about a = { NULL, false, false, 1 };
    if (n >= 3 && d[0] == 0xFF && d[1] == 0xD8 && d[2] == 0xFF) about_jpeg(d, n, &a);
    else if (n >= 8 && !memcmp(d, png, 8)) about_png(d, n, &a);
    else if (n >= 12 && !memcmp(d, "RIFF", 4) && !memcmp(d + 8, "WEBP", 4)) about_webp(d, n, &a);
    else if (n >= 6 && (!memcmp(d, "GIF87a", 6) || !memcmp(d, "GIF89a", 6))) about_gif(d, n, &a);
    else if (n >= 30 && d[0] == 'B' && d[1] == 'M') {
        a.mime = "image/bmp";
        a.alpha = rd16(d + 28, false) == 32;
    } else if (n >= 6 && !d[0] && !d[1] && (d[2] == 1 || d[2] == 2) && !d[3]) {
        a.mime = "image/x-ico";
        a.alpha = true;
    } else if (n >= 12 && !memcmp(d + 4, "ftyp", 4)) {
        if (!memcmp(d + 8, "avif", 4) || !memcmp(d + 8, "avis", 4)) {
            /* (Alpha is a picture of its own there, which its properties, near the file's start, name so.) */
            static const char alpha[] = "auxiliary:alpha";
            const size_t end = n < 8192 ? n : 8192;
            size_t i;
            a.mime = "image/avif";
            for (i = 12; i + sizeof(alpha) - 1 <= end && !a.alpha; i++) a.alpha = !memcmp(d + i, alpha, sizeof(alpha) - 1);
        } else if (!memcmp(d + 8, "hei", 3) || !memcmp(d + 8, "hev", 3) || !memcmp(d + 8, "mif1", 4) || !memcmp(d + 8, "msf1", 4)) a.mime = "image/heif";
    }
    return a;
}

bool mg_java_picture_alpha(const void *data, size_t size)
{
    const g_about a = about((const u8 *)data, size);
    return !a.mime || a.alpha;
}

/* ------------------------------------------------------------------ the decoder */

static void refused(const char *what, const g_about *a, size_t size)
{
    static volatile i32 said;
    if (mg_atomic_add(&said, 1) <= 4) mg_warn("ndk: AImageDecoder: %s (%s, %u bytes)", what, a->mime ? a->mime : "no picture Android knows", (unsigned)size);
}

/* `owned`, when it is not NULL, is freed with the decoder, or here when there is none. */
static int make(const u8 *data, size_t size, u8 *owned, g_decoder **out)
{
    const g_about a = about(data, size);
    int w = 0, h = 0;
    const int reader = a.mime ? mg_java_gfx_picture(data, size, &w, &h) : 0;
    g_decoder *d = reader ? (g_decoder *)calloc(1, sizeof(*d)) : NULL;
    if (!d) {
        refused("a picture not read", &a, size);
        free(owned);
        return !a.mime ? G_UNSUPPORTED_FORMAT : !reader ? G_INVALID_INPUT : G_INTERNAL_ERROR;
    }
    d->data = data;
    d->size = size;
    d->owned = owned;
    d->reader = reader;
    d->about = a;
    d->w = a.turn >= 5 ? h : w;
    d->h = a.turn >= 5 ? w : h;
    d->target_w = d->w;
    d->target_h = d->h;
    d->format = G_RGBA_8888;
    mg_note_once("ndk: native code decodes its pictures itself (AImageDecoder): the first is %s, %dx%d", a.mime, d->w, d->h);
    *out = d;
    return G_SUCCESS;
}

static int g_from_buffer(const void *buffer, size_t length, g_decoder **out)
{
    if (!buffer || !length || !out) return G_BAD_PARAMETER;
    *out = NULL;
    return make((const u8 *)buffer, length, NULL, out);
}

/* From where the descriptor stands to the file's end; the descriptor stays the app's, and may be closed at once. */
static int g_from_fd(int fd, g_decoder **out)
{
    i64 from, end;
    u8 *whole;
    size_t n, got = 0;
    if (fd <= 0 || !out) return G_BAD_PARAMETER;
    *out = NULL;
    from = mg_fd_seek(fd, 0, 1);
    end = from < 0 ? -1 : mg_fd_seek(fd, 0, 2);
    if (end < 0) return G_BAD_PARAMETER;
    if (mg_fd_seek(fd, from, 0) != from) return G_SEEK_ERROR;
    if (end <= from) return G_INCOMPLETE;
    if (end - from > 0x7fffffff) return G_INVALID_INPUT;
    n = (size_t)(end - from);
    whole = (u8 *)malloc(n);
    if (!whole) return G_INTERNAL_ERROR;
    while (got < n) {
        const u32 want = n - got > (1u << 20) ? 1u << 20 : (u32)(n - got);
        const i32 r = mg_fd_pread(fd, whole + got, want, (u64)from + got);
        if (r <= 0) break;
        got += (size_t)r;
    }
    if (!got) {
        free(whole);
        return G_INVALID_INPUT;
    }
    return make(whole, got, whole, out);
}

static int g_from_asset(void *asset, g_decoder **out)
{
    typedef const void *(*buffer_fn)(void *);
    typedef i64 (*length_fn)(void *);
    static buffer_fn buffer;
    static length_fn length;
    const void *bytes;
    i64 n;
    if (!asset || !out) return G_BAD_PARAMETER;
    *out = NULL;
    if (!length) {
        buffer = (buffer_fn)mg_bionic_find("AAsset_getBuffer");
        length = (length_fn)mg_bionic_find("AAsset_getLength64");
    }
    bytes = buffer ? buffer(asset) : NULL;
    n = length ? length(asset) : 0;
    if (!bytes || n <= 0 || n > 0x7fffffff) return G_INVALID_INPUT;
    return make((const u8 *)bytes, (size_t)n, NULL, out);
}

static void g_delete(g_decoder *d)
{
    if (!d) return;
    free(d->owned);
    free(d);
}

/* ------------------------------------------------------------------ what the app asks for */

static size_t bytes_a_pixel(int format) { return format == G_RGBA_F16 ? 8 : format == G_RGB_565 ? 2 : format == G_A_8 ? 1 : 4; }

static g_rect shown(const g_decoder *d)
{
    g_rect r = { 0, 0, 0, 0 };
    r.right = d->target_w;
    r.bottom = d->target_h;
    return d->cropped ? d->crop : r;
}

static int g_set_format(g_decoder *d, i32 format)
{
    if (!d || format < G_NONE || format > G_RGBA_1010102) return G_BAD_PARAMETER;
    switch (format) {
    case G_NONE: case G_RGBA_8888: d->format = G_RGBA_8888; return G_SUCCESS;
    case G_RGBA_F16: d->format = format; return G_SUCCESS;
    case G_RGB_565: if (d->about.alpha) return G_INVALID_CONVERSION; d->format = format; return G_SUCCESS;
    case G_A_8: if (!d->about.grey) return G_INVALID_CONVERSION; d->format = format; return G_SUCCESS;
    default: return G_INVALID_CONVERSION;
    }
}

static int g_set_straight(g_decoder *d, bool required)
{
    if (!d) return G_BAD_PARAMETER;
    /* (A scaled picture's colours can only be premultiplied ones, as Android has it.) */
    if (required && d->about.alpha && (d->target_w != d->w || d->target_h != d->h)) return G_INVALID_CONVERSION;
    d->straight = required;
    return G_SUCCESS;
}

static int g_set_dataspace(g_decoder *d, i32 dataspace) { return d && dataspace ? G_SUCCESS : G_BAD_PARAMETER; }

static int g_set_target(g_decoder *d, i32 width, i32 height)
{
    if (!d) return G_BAD_PARAMETER;
    if (width <= 0 || height <= 0 || (u64)width * (u64)height * bytes_a_pixel(d->format) > 0x7fffffff) return G_INVALID_SCALE;
    if (d->cropped && (d->crop.right > width || d->crop.bottom > height)) return G_INVALID_SCALE;
    if (d->straight && d->about.alpha && (width != d->w || height != d->h)) return G_INVALID_SCALE;
    d->target_w = width;
    d->target_h = height;
    return G_SUCCESS;
}

/* (Rounded down, as BitmapFactory's inSampleSize is here.) */
static int g_sampled(const g_decoder *d, int sample, i32 *width, i32 *height)
{
    if (!d || !width || !height || sample < 1) return G_BAD_PARAMETER;
    *width = d->w / sample > 0 ? d->w / sample : 1;
    *height = d->h / sample > 0 ? d->h / sample : 1;
    return G_SUCCESS;
}

static int g_set_crop(g_decoder *d, g_rect r)
{
    if (!d) return G_BAD_PARAMETER;
    if (!r.left && !r.top && !r.right && !r.bottom) {
        d->cropped = false;
        return G_SUCCESS;
    }
    if (r.left >= r.right || r.top >= r.bottom || r.left < 0 || r.top < 0 || r.right > d->target_w || r.bottom > d->target_h) return G_BAD_PARAMETER;
    d->crop = r;
    d->cropped = true;
    return G_SUCCESS;
}

/* The header's words are the decoder's own. */
static const g_decoder *g_header(const g_decoder *d) { return d; }
static i32 g_header_width(const g_decoder *d) { return d ? d->w : 0; }
static i32 g_header_height(const g_decoder *d) { return d ? d->h : 0; }
static const char *g_header_mime(const g_decoder *d) { return d ? d->about.mime : NULL; }
static i32 g_header_format(const g_decoder *d) { return d ? G_RGBA_8888 : G_NONE; }
static int g_header_alpha(const g_decoder *d) { return !d ? G_BAD_PARAMETER : d->about.alpha ? G_ALPHA_PREMUL : G_ALPHA_OPAQUE; }
static i32 g_header_dataspace(const g_decoder *d) { return d ? G_SRGB : G_BAD_PARAMETER; }

static size_t g_minimum_stride(g_decoder *d)
{
    g_rect r;
    if (!d) return 0;
    r = shown(d);
    return (size_t)(r.right - r.left) * bytes_a_pixel(d->format);
}

/* ------------------------------------------------------------------ the pixels */

/* v / 255 as a half: v is 1 to 255, so the exponent is one of eight and the number a normal one. */
static u16 half_of(u8 v)
{
    u32 e = 14, m;
    if (!v) return 0;
    if (v == 255) return 0x3C00;
    /* (v / 255 * 2^k in [1, 2) for the first k that brings it there; its fraction in ten bits, rounded.) */
    for (m = v; m < 255; m *= 2) e--;
    m = ((m - 255) * 1024 + 127) / 255;
    return (u16)(((e + 1) << 10) + m);
}

static u8 straight_of(u8 c, u8 a) { const u32 v = ((u32)c * 255 + a / 2) / a; return (u8)(v > 255 ? 255 : v); }

/* A row of the decoder's pixels -- B, G, R, A, premultiplied -- in the format asked for; `to` may be `row` for RGBA_8888. */
static void put_row(const g_decoder *d, u8 *to, const u8 *row, int n)
{
    const bool straight = d->straight && d->about.alpha;
    int x;
    switch (d->format) {
    case G_RGB_565:
        for (x = 0; x < n; x++, row += 4, to += 2) {
            const u32 p = (u32)(row[2] >> 3) << 11 | (u32)(row[1] >> 2) << 5 | (u32)(row[0] >> 3);
            to[0] = (u8)p;
            to[1] = (u8)(p >> 8);
        }
        return;
    case G_A_8:
        for (x = 0; x < n; x++) to[x] = row[4 * x + 1];
        return;
    case G_RGBA_F16:
        for (x = 0; x < n; x++, row += 4, to += 8) {
            const u8 a = row[3];
            const bool divide = straight && a && a != 255;
            u16 h[4];
            h[0] = half_of(divide ? straight_of(row[2], a) : row[2]);
            h[1] = half_of(divide ? straight_of(row[1], a) : row[1]);
            h[2] = half_of(divide ? straight_of(row[0], a) : row[0]);
            h[3] = half_of(a);
            memcpy(to, h, 8);
        }
        return;
    default:
        mg_java_gfx_swap(to, row, (size_t)n);
        if (straight)
            for (x = 0; x < n; x++, to += 4)
                if (to[3] && to[3] != 255) {
                    to[0] = straight_of(to[0], to[3]);
                    to[1] = straight_of(to[1], to[3]);
                    to[2] = straight_of(to[2], to[3]);
                }
        return;
    }
}

static int g_decode(g_decoder *d, void *pixels, size_t stride, size_t size)
{
    g_rect r;
    size_t pixel, line;
    int w, h, n, rows, x, y;
    bool direct;
    u8 *whole, *row = NULL;
    if (!d || !pixels || !stride) return G_BAD_PARAMETER;
    r = shown(d);
    n = r.right - r.left;
    rows = r.bottom - r.top;
    pixel = bytes_a_pixel(d->format);
    if (stride % pixel || stride < (size_t)n * pixel || stride > 0x7fffffff || (u64)stride * (u64)(rows - 1) + (size_t)n * pixel > size) return G_BAD_PARAMETER;
    /* The file's own way up: turned by a quarter, its rows are the columns of what is asked for. */
    w = d->about.turn >= 5 ? d->target_h : d->target_w;
    h = d->about.turn >= 5 ? d->target_w : d->target_h;
    /* A picture as it is, R, G, B, A: decoded where the app wants it. */
    direct = d->format == G_RGBA_8888 && d->about.turn == 1 && !d->cropped;
    line = direct ? stride : (size_t)w * 4;
    whole = direct ? (u8 *)pixels : (u64)w * (u64)h > 0x1fffffff ? NULL : (u8 *)malloc(line * (size_t)h);
    if (whole && d->about.turn != 1) {
        row = (u8 *)malloc((size_t)n * 4);
        if (!row) {
            free(whole);
            whole = NULL;
        }
    }
    if (!whole) return G_INTERNAL_ERROR;
    if (!mg_java_gfx_picture_decode(d->reader, d->data, d->size, whole, w, h, (int)line)) {
        refused("a picture not decoded", &d->about, d->size);
        free(row);
        if (!direct) free(whole);
        return G_ERROR;
    }
    for (y = 0; y < rows; y++) {
        const int oy = r.top + y;
        const u8 *from = whole + (size_t)oy * line + 4 * (size_t)r.left;
        if (d->about.turn != 1) {
            for (x = 0; x < n; x++) {
                const int ox = r.left + x;
                int sx, sy;
                switch (d->about.turn) {
                case 2: sx = w - 1 - ox; sy = oy; break;
                case 3: sx = w - 1 - ox; sy = h - 1 - oy; break;
                case 4: sx = ox; sy = h - 1 - oy; break;
                case 5: sx = oy; sy = ox; break;
                case 6: sx = oy; sy = h - 1 - ox; break;
                case 7: sx = w - 1 - oy; sy = h - 1 - ox; break;
                default: sx = w - 1 - oy; sy = ox; break;
                }
                memcpy(row + 4 * (size_t)x, whole + (size_t)sy * line + 4 * (size_t)sx, 4);
            }
            from = row;
        }
        put_row(d, (u8 *)pixels + (size_t)y * stride, from, n);
    }
    free(row);
    if (!direct) free(whole);
    return G_SUCCESS;
}

/* ------------------------------------------------------------------ API 31's: the frames of an animation, of which there are none here */

typedef struct g_frame { g_rect rect; bool alpha; } g_frame;

static bool g_is_animated(g_decoder *d) { (void)d; return false; }
static i32 g_repeat_count(g_decoder *d) { return d ? 0 : G_BAD_PARAMETER; }
/* (Both refuse a picture that is not animated.) */
static int g_advance(g_decoder *d) { (void)d; return G_BAD_PARAMETER; }
static int g_rewind(g_decoder *d) { (void)d; return G_BAD_PARAMETER; }
static g_frame *g_frame_create(void) { return (g_frame *)calloc(1, sizeof(g_frame)); }
static void g_frame_delete(g_frame *f) { free(f); }
static int g_frame_info(g_decoder *d, g_frame *f)
{
    if (!d || !f) return G_BAD_PARAMETER;
    f->rect.left = f->rect.top = 0;
    f->rect.right = d->w;
    f->rect.bottom = d->h;
    f->alpha = d->about.alpha;
    return G_SUCCESS;
}
static i64 g_frame_duration(const g_frame *f) { (void)f; return 0; }
static bool g_frame_alpha(const g_frame *f) { return f && f->alpha; }
static i32 g_frame_dispose(const g_frame *f) { return f ? 1 : G_BAD_PARAMETER; }      /* ANDROID_IMAGE_DECODER_DISPOSE_OP_NONE */
static i32 g_frame_blend(const g_frame *f) { return f ? 1 : G_BAD_PARAMETER; }        /* ANDROID_IMAGE_DECODER_BLEND_OP_SRC */
static void g_handle_previous(g_decoder *d, bool here) { (void)d; (void)here; }
#if !MG_ARCH_X86
/* (Not on 32-bit x86, where Android's code expects the callee to take the result's address off the stack.) */
static g_rect g_frame_rect(const g_frame *f)
{
    static const g_rect none;
    return f ? f->rect : none;
}
#endif

static const char *g_result_text(int result)
{
    static const char *const k_text[] = {
        "Success", "Incomplete input", "Error in the input", "Invalid conversion", "Invalid scale", "Bad parameter", "Invalid input",
        "Could not rewind", "Internal error", "Unsupported format", "Finished", "Invalid state",
    };
    return result <= 0 && result >= G_INVALID_STATE ? k_text[-result] : NULL;
}

static const mg_sym k_java_picture[] = {
    MG_WRAP("AImageDecoder_createFromBuffer", g_from_buffer), MG_WRAP("AImageDecoder_createFromFd", g_from_fd),
    MG_WRAP("AImageDecoder_createFromAAsset", g_from_asset), MG_WRAP("AImageDecoder_delete", g_delete),
    MG_WRAP("AImageDecoder_setAndroidBitmapFormat", g_set_format), MG_WRAP("AImageDecoder_setUnpremultipliedRequired", g_set_straight),
    MG_WRAP("AImageDecoder_setDataSpace", g_set_dataspace), MG_WRAP("AImageDecoder_setTargetSize", g_set_target),
    MG_WRAP("AImageDecoder_computeSampledSize", g_sampled), MG_WRAP("AImageDecoder_setCrop", g_set_crop),
    MG_WRAP("AImageDecoder_getHeaderInfo", g_header), MG_WRAP("AImageDecoderHeaderInfo_getWidth", g_header_width),
    MG_WRAP("AImageDecoderHeaderInfo_getHeight", g_header_height), MG_WRAP("AImageDecoderHeaderInfo_getMimeType", g_header_mime),
    MG_WRAP("AImageDecoderHeaderInfo_getAndroidBitmapFormat", g_header_format), MG_WRAP("AImageDecoderHeaderInfo_getAlphaFlags", g_header_alpha),
    MG_WRAP("AImageDecoderHeaderInfo_getDataSpace", g_header_dataspace), MG_WRAP("AImageDecoder_getMinimumStride", g_minimum_stride),
    MG_WRAP("AImageDecoder_decodeImage", g_decode), MG_WRAP("AImageDecoder_resultToString", g_result_text),
    MG_WRAP("AImageDecoder_isAnimated", g_is_animated), MG_WRAP("AImageDecoder_getRepeatCount", g_repeat_count),
    MG_WRAP("AImageDecoder_advanceFrame", g_advance), MG_WRAP("AImageDecoder_rewind", g_rewind),
    MG_WRAP("AImageDecoder_getFrameInfo", g_frame_info), MG_WRAP("AImageDecoder_setInternallyHandleDisposePrevious", g_handle_previous),
    MG_WRAP("AImageDecoderFrameInfo_create", g_frame_create), MG_WRAP("AImageDecoderFrameInfo_delete", g_frame_delete),
    MG_WRAP("AImageDecoderFrameInfo_getDuration", g_frame_duration), MG_WRAP("AImageDecoderFrameInfo_hasAlphaWithinBounds", g_frame_alpha),
    MG_WRAP("AImageDecoderFrameInfo_getDisposeOp", g_frame_dispose), MG_WRAP("AImageDecoderFrameInfo_getBlendOp", g_frame_blend),
#if !MG_ARCH_X86
    MG_WRAP("AImageDecoderFrameInfo_getFrameRect", g_frame_rect),
#endif
    MG_END
};

const mg_sym *mg_java_picture_table(void) { return k_java_picture; }
