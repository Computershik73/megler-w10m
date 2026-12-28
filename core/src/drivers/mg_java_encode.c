/*
 * megler.MediaCodecNative's encoders of pictures, for MediaCodec and MediaRecorder: over the shell's (megler_codec_host.encode_open and what goes with it: Media Foundation's encoder
 * transforms on a phone). What is done here:
 *
 *   The pictures are brought into the one form the shell takes, NV12: from an app's buffers in the three orders Android has names for (U and V in turn, V and U in turn, apart), and from
 *   what was drawn on the encoder's surface (ndk/mg_image_reader.c, which makes luma and chroma of colours as it takes them: BT.601 under 720 lines, BT.709 from there). One of another size than
 *   the encoder's is drawn into it whole, as Android's surface scales it.
 *
 *   The units are given out as Android's encoders give them: without the marks between pictures (access unit delimiters), and with the parameter sets apart, which are the app's to put where
 *   they belong (csd-0 and csd-1 of the output format); a unit that stands alone has them in front only where the app asked for it (prepend-sps-pps-to-idr-frames).
 */
#include <stdlib.h>
#include <string.h>

#include "../dvm/mg_dvm_internal.h"
#include "../mg_base.h"
#include "../host/mg_host.h"
#include "../ndk/mg_image_reader.h"
#include "../../include/megler.h"
#include "mg_java.h"

#define N(name) static void name(mg_jcall *c)

typedef struct bytes {
    u8 *d;
    size_t n, cap;
} bytes;

static void bytes_add(bytes *b, const void *d, size_t n)
{
    if (b->n + n > b->cap) {
        b->cap = (b->n + n) * 2 + 256;
        b->d = (u8 *)mg_realloc(b->d, b->cap);
    }
    if (n) memcpy(b->d + b->n, d, n);
    b->n += n;
}

typedef struct picenc {
    int kind;
    i32 width, height;
    void *enc;
    u8 *room;                          /* a picture made to its size and order */
    bytes sets, unit;
    u64 pictures, scaled;
} picenc;

#define ENC ((picenc *)(mg_addr)c->args[0].j)

static int kind_of(mg_jobj *mime)
{
    const char *s = mime ? mg_dvm_string_utf8(mime) : NULL;
    int kind = 0, i;
    static const char *const names[] = { "video/avc", "video/hevc" };
    for (i = 0; s && i < 2; i++) {
        const char *a = s, *b = names[i];
        while (*a && *b && (*a >= 'A' && *a <= 'Z' ? *a + 32 : *a) == *b) a++, b++;
        if (!*a && !*b) kind = i ? MEGLER_CODEC_H265 : MEGLER_CODEC_H264;
    }
    return kind;
}

/* pictureEncoderLimits(String mime, int[] out) -> boolean: whether there is one, and out = { the longer side, the shorter, pictures a second, 1 for the graphics chip's }. */
N(Enc_limits)
{
    const megler_codec_host *h = mg_java_media_host();
    megler_codec_limits l;
    mg_jobj *out = c->args[1].l;
    const int kind = kind_of(c->args[0].l);
    memset(&l, 0, sizeof(l));
    c->ret.z = kind && h->encode_limits && h->encode_open && h->encode && h->encode_end && h->encode_pull && h->encode_close && h->encode_limits(h->user, kind, &l);
    if (!c->ret.z || !out || out->u.arr.len < 4) return;
    ((i32 *)out->u.arr.data)[0] = l.max_width;
    ((i32 *)out->u.arr.data)[1] = l.max_height;
    ((i32 *)out->u.arr.data)[2] = l.max_rate;
    ((i32 *)out->u.arr.data)[3] = l.hardware;
}

/* pictureEncoderOpen(String mime, int width, int height, int rate, int bits, int keyEvery) -> long: 0 where there is none for that. */
N(Enc_open)
{
    const megler_codec_host *h = mg_java_media_host();
    megler_codec_want want;
    picenc *e;
    void *enc;
    const int kind = kind_of(c->args[0].l);
    memset(&want, 0, sizeof(want));
    want.width = c->args[1].i;
    want.height = c->args[2].i;
    want.rate = c->args[3].i;
    want.bits = c->args[4].i;
    want.key_every = c->args[5].i;
    want.matrix = want.height < 720 ? MEGLER_CODEC_BT601 : MEGLER_CODEC_BT709;   /* (as mg_image_nv12 makes them) */
    c->ret.j = 0;
    if (!kind || !h->encode_open || want.width < 2 || want.height < 2 || want.width > 8192 || want.height > 8192 || ((want.width | want.height) & 1)) return;
    enc = h->encode_open(h->user, kind, &want);
    if (!enc) return;
    e = (picenc *)mg_alloc(sizeof(*e));
    memset(e, 0, sizeof(*e));
    e->kind = kind;
    e->width = want.width;
    e->height = want.height;
    e->enc = enc;
    c->ret.j = (i64)(mg_addr)e;
}

/* ---------------------------------------------------------------- a picture's bytes */

/* One plane of `bpp` bytes a place, `sw` x `sh` places, drawn into `dw` x `dh`: between the four nearest, in 1/256. */
static void scale_plane(const u8 *s, i32 stride, i32 sw, i32 sh, u8 *d, i32 dstride, i32 dw, i32 dh, i32 bpp)
{
    i32 x, y, k;
    for (y = 0; y < dh; y++) {
        const i64 fy = (((i64)2 * y + 1) * sh * 128) / dh - 128;
        const i32 y0 = fy < 0 ? 0 : (i32)(fy >> 8), y1 = y0 + 1 < sh ? y0 + 1 : sh - 1, wy = fy < 0 ? 0 : (i32)(fy & 255);
        const u8 *a = s + (size_t)y0 * stride, *b = s + (size_t)y1 * stride;
        for (x = 0; x < dw; x++) {
            const i64 fx = (((i64)2 * x + 1) * sw * 128) / dw - 128;
            const i32 x0 = fx < 0 ? 0 : (i32)(fx >> 8), x1 = x0 + 1 < sw ? x0 + 1 : sw - 1, wx = fx < 0 ? 0 : (i32)(fx & 255);
            for (k = 0; k < bpp; k++) {
                const i32 top = a[x0 * bpp + k] * (256 - wx) + a[x1 * bpp + k] * wx, low = b[x0 * bpp + k] * (256 - wx) + b[x1 * bpp + k] * wx;
                d[(size_t)y * dstride + x * bpp + k] = (u8)((top * (256 - wy) + low * wy + 32768) >> 16);
            }
        }
    }
}

static u8 *room_of(picenc *e)
{
    if (!e->room) e->room = (u8 *)mg_alloc((size_t)e->width * e->height * 3 / 2);
    return e->room;
}

static bool give(picenc *e, const u8 *luma, i32 stride, const u8 *chroma, i32 chroma_stride, i32 width, i32 height, i64 time_us, bool key)
{
    const megler_codec_host *h = mg_java_media_host();
    megler_codec_picture p;
    memset(&p, 0, sizeof(p));
    if (width != e->width || height != e->height) {
        u8 *to = room_of(e);
        if (!e->scaled++) mg_info("java: an encoder of %dx%d is given pictures of %dx%d: drawn into its size", e->width, e->height, width, height);
        scale_plane(luma, stride, width, height, to, e->width, e->width, e->height, 1);
        scale_plane(chroma, chroma_stride, (width + 1) / 2, (height + 1) / 2, to + (size_t)e->width * e->height, e->width, e->width / 2, e->height / 2, 2);
        luma = to;
        stride = chroma_stride = e->width;
        chroma = to + (size_t)e->width * e->height;
    }
    p.format = MEGLER_CODEC_NV12;
    p.width = e->width;
    p.height = e->height;
    p.data = luma;
    p.stride = stride;
    p.chroma = chroma;
    p.chroma_stride = chroma_stride;
    p.matrix = e->height < 720 ? MEGLER_CODEC_BT601 : MEGLER_CODEC_BT709;
    p.time_us = time_us;
    e->pictures++;
    return h->encode(h->user, e->enc, &p, key);
}

/*
 * pictureEncoderPlanes(long h, byte[] data, int order, int stride, int rows, long timeUs, boolean key) -> boolean: a picture of the encoder's size from an app's buffer, luma in `rows` rows of
 * `stride` bytes, then the colours by `order`: 0 U and V in turn, 1 V and U in turn, 2 U's rows and then V's, half as long. False when it is too short, or the encoder failed.
 */
enum { ORDER_UV, ORDER_VU, ORDER_APART };
N(Enc_planes)
{
    picenc *e = ENC;
    mg_jobj *a = c->args[1].l;
    const i32 order = c->args[2].i, stride = c->args[3].i, rows = c->args[4].i;
    const u8 *d = a ? (const u8 *)a->u.arr.data : NULL, *chroma;
    size_t want;
    i32 x, y;
    c->ret.z = false;
    if (!e || !d || stride < e->width || rows < e->height) return;
    want = (size_t)stride * rows + (order == ORDER_APART ? (size_t)(stride / 2) * (rows / 2) + (size_t)(stride / 2) * (e->height / 2 - 1) + e->width / 2 : (size_t)stride * (e->height / 2 - 1) + e->width);
    if ((size_t)a->u.arr.len < want) return;
    chroma = d + (size_t)stride * rows;
    if (order != ORDER_UV) {
        u8 *to = room_of(e) + (size_t)e->width * e->height;
        const u8 *v = chroma + (size_t)(stride / 2) * (rows / 2);
        for (y = 0; y < e->height / 2; y++)
            for (x = 0; x < e->width / 2; x++) {
                u8 *at = to + (size_t)y * e->width + 2 * x;
                at[0] = order == ORDER_VU ? chroma[(size_t)y * stride + 2 * x + 1] : chroma[(size_t)y * (stride / 2) + x];
                at[1] = order == ORDER_VU ? chroma[(size_t)y * stride + 2 * x] : v[(size_t)y * (stride / 2) + x];
            }
        chroma = to;
    }
    c->ret.z = give(e, d, stride, chroma, order == ORDER_UV ? stride : e->width, e->width, e->height, c->args[5].j, c->args[6].z != 0);
}

/* pictureEncoderImage(long h, long image, long timeUs, boolean key) -> boolean: what was drawn on the encoder's surface (megler.media.ReaderTexture.take's). */
N(Enc_image)
{
    picenc *e = ENC;
    mg_image *i = (mg_image *)(mg_addr)c->args[1].j;
    mg_image_plane p[3];
    i32 width = 0, height = 0;
    i64 when = 0;
    c->ret.z = false;
    if (!e || !i || mg_image_planes(i, p) != 3) return;
    mg_image_about(i, &width, &height, &when);
    c->ret.z = give(e, p[0].data, p[0].row_stride, p[1].data, p[1].row_stride, width, height, c->args[2].j, c->args[3].z != 0);
}

N(Enc_end)
{
    const megler_codec_host *h = mg_java_media_host();
    if (ENC) h->encode_end(h->user, ENC->enc);
}

/* ---------------------------------------------------------------- a unit's bytes */

/* The NAL unit from `at` on: where its bytes begin (behind the mark 00 00 01) and how many they are; the place to look on from. n for the end. */
static size_t next_nal(const u8 *b, size_t n, size_t at, size_t *start, size_t *size)
{
    size_t i;
    while (at + 3 <= n && !(b[at] == 0 && b[at + 1] == 0 && b[at + 2] == 1)) at++;
    if (at + 3 > n) return n;
    *start = at + 3;
    for (i = *start; i + 3 <= n; i++)
        if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] <= 1) break;   /* (the next mark, or zeros in front of it) */
    if (i + 3 > n) i = n;
    *size = i - *start;
    return i;
}

static mg_jobj *java_bytes(const u8 *d, size_t n)
{
    mg_jobj *a = mg_dvm_new_array("[B", (i32)n);
    if (a && n) memcpy(a->u.arr.data, d, n);
    return a;
}

/* pictureEncoderUnit(long h, long[] about, boolean sets) -> byte[]: the next unit, null when none is ready; about = { its time, 1 where it stands alone }. `sets`: those that stand alone have the parameter sets in front. */
N(Enc_unit)
{
    static const u8 mark[4] = { 0, 0, 0, 1 };
    const megler_codec_host *h = mg_java_media_host();
    picenc *e = ENC;
    mg_jobj *about = c->args[1].l;
    megler_codec_unit u;
    c->ret.l = NULL;
    if (!e || !about || about->u.arr.len < 2) return;
    memset(&u, 0, sizeof(u));
    while (h->encode_pull(h->user, e->enc, &u)) {
        const bool h264 = e->kind == MEGLER_CODEC_H264;
        bytes sets = { NULL, 0, 0 };
        size_t at = 0, start = 0, size = 0;
        e->unit.n = 0;
        while ((at = next_nal(u.data, u.size, at, &start, &size)) <= u.size && start) {
            const int type = !size ? -1 : h264 ? u.data[start] & 31 : u.data[start] >> 1 & 63;
            if (h264 ? type == 7 || type == 8 : type >= 32 && type <= 34) {
                bytes_add(&sets, mark, 4);
                bytes_add(&sets, u.data + start, size);
            } else if (size && !(h264 ? type == 9 : type == 35)) {
                bytes_add(&e->unit, mark, 4);
                bytes_add(&e->unit, u.data + start, size);
            }
            start = 0;
            if (at >= u.size) break;
        }
        if (sets.n && !e->sets.n) bytes_add(&e->sets, sets.d, sets.n);
        free(sets.d);
        if (!e->unit.n) continue;
        ((i64 *)about->u.arr.data)[0] = u.time_us;
        ((i64 *)about->u.arr.data)[1] = u.key;
        if (u.key && c->args[2].z && e->sets.n) {
            bytes whole = { NULL, 0, 0 };
            bytes_add(&whole, e->sets.d, e->sets.n);
            bytes_add(&whole, e->unit.d, e->unit.n);
            c->ret.l = java_bytes(whole.d, whole.n);
            free(whole.d);
        } else c->ret.l = java_bytes(e->unit.d, e->unit.n);
        return;
    }
}

/* pictureEncoderSets(long h) -> byte[]: the stream's parameter sets, each behind its mark, once its first unit has come out. */
N(Enc_sets) { c->ret.l = ENC && ENC->sets.n ? java_bytes(ENC->sets.d, ENC->sets.n) : NULL; }

/* pictureEncoderBits(long h, int bits): so many a second from the next picture on. */
N(Enc_bits)
{
    const megler_codec_host *h = mg_java_media_host();
    if (ENC && h->encode_bits && c->args[1].i > 0) h->encode_bits(h->user, ENC->enc, c->args[1].i);
}

N(Enc_close)
{
    const megler_codec_host *h = mg_java_media_host();
    picenc *e = ENC;
    if (!e) return;
    h->encode_close(h->user, e->enc);
    free(e->room);
    free(e->sets.d);
    free(e->unit.d);
    free(e);
}

static const mg_jhle k_encode[] = {
    { "megler/MediaCodecNative", "pictureEncoderLimits", NULL, Enc_limits },
    { "megler/MediaCodecNative", "pictureEncoderOpen", NULL, Enc_open },
    { "megler/MediaCodecNative", "pictureEncoderPlanes", NULL, Enc_planes },
    { "megler/MediaCodecNative", "pictureEncoderImage", NULL, Enc_image },
    { "megler/MediaCodecNative", "pictureEncoderEnd", NULL, Enc_end },
    { "megler/MediaCodecNative", "pictureEncoderUnit", NULL, Enc_unit },
    { "megler/MediaCodecNative", "pictureEncoderSets", NULL, Enc_sets },
    { "megler/MediaCodecNative", "pictureEncoderBits", NULL, Enc_bits },
    { "megler/MediaCodecNative", "pictureEncoderClose", NULL, Enc_close },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_encode_natives(void) { return k_encode; }
