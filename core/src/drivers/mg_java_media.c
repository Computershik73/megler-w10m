/*
 * Decoders for Java apps' android.media.MediaCodec: megler.MediaCodecNative's natives, which the framework's MediaCodec
 * decodes through. The decoding proper is the shell's (megler_codec_host in megler.h: Media Foundation's decoder transforms on a phone). What
 * is here is everything between what an app may hand MediaCodec and the one form the shell is given:
 *
 * - Pictures (H.264, H.265). MediaCodec is fed access units with start codes, and the parameter sets either in the
 *   stream or apart from it, as csd-0 and csd-1 or in a buffer flagged as codec-specific data. Some apps hand over the
 *   length-prefixed units of an MP4 instead, or its avcC or hvcC record as csd-0. Every unit becomes Annex-B, access
 *   unit delimiters are left out (a parameter set put in front of one would end the unit before it), the parameter
 *   sets are kept, and the first unit after a start or a flush gets them in front of its slices when it does not
 *   carry them itself: a decoder that starts afresh needs them before its first slice.
 * - Display order. MediaCodec hands pictures out in display order. A shell's decoder that gives them in decode order
 *   says how far out they can be (megler_codec_host.reorder): that many are held here, sorted by time, and the earliest
 *   goes on when one more comes; at the end of the stream all of them go. A decoder that said it gives them in order
 *   and then does not is caught at its first picture out of place, and pictures are held back from then on.
 * - Sound (AAC, MP3). One packet per queued buffer. AAC's AudioSpecificConfig comes as csd-0 or in a codec-specific
 *   buffer; ADTS headers (which some apps leave on, saying "is-adts") are taken off, and the first one gives the
 *   configuration when nothing else did; with neither, one is made from the format's rate and channels. MP3's rate
 *   and channels are its first frame's when the format said none or said them wrong.
 * - AAC that Windows' decoder does not decode (xHE-AAC, AAC-LD, AAC-ELD: any audio object type but LC and HE-AAC v1
 *   and v2) is decoded here, by libxaac (xaac/mg_xaac.h), as is any AAC where the shell has no AAC decoder: its frames
 *   wait here, each with its packet's time, until Java takes them. The format's DRC keys go to it (setDrc).
 * - Opus, which every Android phone decodes and no shell does: always here, by libopus (opus/mg_opus.h), a packet a buffer.
 *   csd-0 to csd-2, or the first buffers, are its head and what is left out of the sound; its frames wait here as AAC's do.
 * - VP9 and VP8, which every Android phone decodes: a frame a buffer, handed on as it is. Where the shell has no decoder of
 *   them they are decoded here, by libvpx (vpx/mg_vpx.h), into pictures in memory; neither has pictures out of order.
 *
 * A frame handed to Java (nextFrame) is the shell's picture, kept until freeFrame; renderFrame turns it into the
 * Bitmap that MediaCodec then draws into the app's Surface. Sound is 16-bit, one or two channels (Opus: as many as it has).
 *
 * A shell's decoder on the graphics processor (Media Foundation's with a Direct3D 11 device: DXVA) gives pictures that
 * stay there, already turned into colour (MEGLER_CODEC_GPU). For a TextureView's texture, showFrame makes such a picture
 * the texture's newest frame on the graphics processor, as an OpenGL ES frame is (SurfaceTexture.meglerGpuFrame), and the
 * view draws it from there: nothing is copied through the memory, no colour is worked out by the processor, nothing is
 * uploaded again. Where the picture is wanted in memory (a SurfaceView's software buffer, a texture an app samples with
 * OpenGL itself) renderFrame reads it there first, once.
 */
#include "mg_java.h"

#include "../aacenc/mg_aacenc.h"

#include <stdlib.h>
#include <string.h>

#include "../dvm/mg_dvm.h"
#include "../host/mg_host.h"
#include "../mg_core.h"
#include "../ndk/mg_image_reader.h"
#include "../opus/mg_opus.h"
#include "../vpx/mg_vpx.h"
#include "../xaac/mg_xaac.h"
#include "mg_java_gfx.h"

#define N(name) static void name(mg_jcall *c)

enum { FLAG_CONFIG = 2, FLAG_EOS = 4 };

/* The shell's decoders: set when the app starts, before any of its code runs. */
static megler_codec_host g_host;

void mg_java_media_set_host(const megler_codec_host *host)
{
    if (host) g_host = *host;
    else memset(&g_host, 0, sizeof(g_host));
}

const megler_codec_host *mg_java_media_host(void) { return &g_host; }

/* Opus: libopus' in the core and no shell's (opus/mg_opus.h). */
enum { KIND_OPUS = 100 };

static const char *kind_name(int kind)
{
    return kind == MEGLER_CODEC_H264 ? "H.264" : kind == MEGLER_CODEC_H265 ? "H.265" : kind == MEGLER_CODEC_AAC ? "AAC" : kind == MEGLER_CODEC_MP3 ? "MP3"
         : kind == MEGLER_CODEC_VP9  ? "VP9"
         : kind == MEGLER_CODEC_VP8  ? "VP8"
         : kind == KIND_OPUS ? "Opus"
                                     : "?";
}

/* VP9 and VP8: libvpx's where the shell has no decoder of them. */
static bool is_vpx(int kind) { return kind == MEGLER_CODEC_VP9 || kind == MEGLER_CODEC_VP8; }

/* "an H.264 decoder", "a VP9 decoder": for the log. */
static const char *article(int kind) { return is_vpx(kind) ? "a" : "an"; }

/* MIME types are compared as Android compares them, without regard to case. */
static bool same_type(const char *a, const char *b)
{
    for (; *a && *b; a++, b++)
        if ((*a >= 'A' && *a <= 'Z' ? *a + 32 : *a) != *b) return false;
    return !*a && !*b;
}

static int kind_of(const char *mime)
{
    if (!mime) return 0;
    if (same_type(mime, "video/avc")) return MEGLER_CODEC_H264;
    if (same_type(mime, "video/hevc")) return MEGLER_CODEC_H265;
    if (same_type(mime, "video/x-vnd.on2.vp9")) return MEGLER_CODEC_VP9;
    if (same_type(mime, "video/x-vnd.on2.vp8")) return MEGLER_CODEC_VP8;
    if (same_type(mime, "audio/mp4a-latm")) return MEGLER_CODEC_AAC;
    if (same_type(mime, "audio/mpeg")) return MEGLER_CODEC_MP3;
    if (same_type(mime, "audio/opus")) return KIND_OPUS;
    return 0;
}

typedef struct blob {
    u8 *d;
    size_t n, cap;
} blob;

static void blob_add(blob *b, const void *d, size_t n)
{
    if (b->n + n > b->cap) {
        b->cap = (b->n + n) * 2 + 64;
        b->d = (u8 *)mg_realloc(b->d, b->cap);
    }
    if (n) memcpy(b->d + b->n, d, n);
    b->n += n;
}

static void blob_set(blob *b, const void *d, size_t n)
{
    b->n = 0;
    blob_add(b, d, n);
}

static void blob_free(blob *b)
{
    free(b->d);
    memset(b, 0, sizeof(*b));
}

struct mg_mframe {
    void *picture;                     /* the shell's; NULL for a picture decoded here (libvpx's), whose memory follows the frame's */
    megler_codec_picture p;
    struct mg_mframe *next;
};

struct mg_mcodec {
    int kind;
    mg_lock lock;                      /* the shell's calls for the decoder, one at a time, and everything below */
    void *dec;                         /* the shell's decoder; NULL until it is opened */
    i32 width, height;                 /* as configured, then the latest picture's */
    i32 asked_rate, asked_channels;    /* sound: as configured */
    i32 rate, channels;                /* sound: what the decoder was opened for */
    /* Pictures: the parameter sets, one NAL unit each without its start code; and whether the decoder needs them next. */
    blob vps, sps, pps;
    bool fresh;
    /* AAC: the AudioSpecificConfig the decoder was opened with, and whether it is the app's (else made here or taken from ADTS). */
    blob asc;
    bool asc_given;
    /* Pictures out of the decoder, sorted by time, and those that go to Java in this order. */
    mg_mframe *sorted, *ready, **ready_tail;
    i32 nsorted;
    /*
     * How many are held back besides what the shell says (megler_codec_host.reorder): learnt when a picture comes out earlier
     * than one already gone on, since the last flush, the time of which is `gone`.
     */
    i32 learnt;
    i64 gone;
    bool any_gone;
    blob unit;                         /* the unit being put together for the decoder */
    i64 pushed, pictures, blocks, failed;
    /* AAC through libxaac instead of the shell's decoder: its decoder, the format's DRC settings, and its frames in order. */
    mg_xaac *xaac;
    mg_xaac_drc drc;
    struct mg_mpcm *pcm, **pcm_tail;
    /* VP9 and VP8 through libvpx instead of the shell's decoder. */
    mg_vpx *vpx;
    /* Opus, always through libopus; its sound waits in `pcm` as libxaac's does. */
    mg_opus *opus;
};

/* A frame of sound decoded in the core (libxaac's, libopus'), until Java takes it. */
typedef struct mg_mpcm {
    struct mg_mpcm *next;
    i64 time_us;
    i32 rate, channels, frames;
    i16 samples[1];
} mg_mpcm;

/* ------------------------------------------------------------- pictures */

static void frame_free(mg_mframe *f)
{
    if (!f) return;
    if (f->picture && g_host.release_picture) g_host.release_picture(g_host.user, f->picture);
    free(f);
}

static void drop_frames(mg_mcodec *c)
{
    mg_mframe *f, *next;
    for (f = c->sorted; f; f = next) {
        next = f->next;
        frame_free(f);
    }
    for (f = c->ready; f; f = next) {
        next = f->next;
        frame_free(f);
    }
    c->sorted = c->ready = NULL;
    c->ready_tail = &c->ready;
    c->nsorted = 0;
}

/*
 * Everything the decoder has ready, sorted in; the earliest go on to Java while more are held than the decoder can be out
 * of order by (all of them, at the end of the stream). How far that is, is the shell's to say; but a decoder that says
 * "in display order" may not be for every stream (a Media Foundation decoder in low-latency mode trusts the stream to
 * say how far its pictures are reordered), so a picture that comes out after a later one has gone on is told in the log,
 * goes on as it is, and from then on four are held back, and twice as many each time it happens again, up to sixteen.
 */
static void pull_pictures(mg_mcodec *c, bool all)
{
    i32 keep;
    for (;;) {
        mg_mframe *f, **p;
        megler_codec_picture pic;
        void *h;
        if (!c->dec || !g_host.pull_picture) break;
        memset(&pic, 0, sizeof(pic));
        h = g_host.pull_picture(g_host.user, c->dec, &pic);
        if (!h) break;
        if (pic.width <= 0 || pic.height <= 0 || (pic.format != MEGLER_CODEC_GPU && !pic.data) || (pic.format == MEGLER_CODEC_NV12 && !pic.chroma) ||
            (pic.format != MEGLER_CODEC_NV12 && pic.format != MEGLER_CODEC_RGBA && pic.format != MEGLER_CODEC_BGRA && pic.format != MEGLER_CODEC_GPU) ||
            (pic.format == MEGLER_CODEC_GPU && (!g_host.read_picture || !g_host.show_picture))) {
            if (g_host.release_picture) g_host.release_picture(g_host.user, h);
            c->failed++;
            mg_warn("media codec: the shell's %s decoder gave a picture that cannot be shown (format %d, %dx%d)", kind_name(c->kind), pic.format, pic.width,
                    pic.height);
            continue;
        }
        if (c->any_gone && pic.time_us < c->gone && c->learnt < 16) {
            c->learnt = c->learnt ? c->learnt * 2 : 4;
            mg_warn("media codec: the shell's %s decoder gave a picture of %lld ms after one of %lld ms: %d pictures are held back from now on to put them "
                    "in order", kind_name(c->kind), (long long)(pic.time_us / 1000), (long long)(c->gone / 1000), (int)(g_host.reorder + c->learnt));
            /* (What is out already does not count again: the pictures decoded before this one are as late as it is.) */
            c->any_gone = false;
        }
        f = (mg_mframe *)mg_alloc(sizeof(*f));
        f->picture = h;
        f->p = pic;
        for (p = &c->sorted; *p && (*p)->p.time_us <= pic.time_us; p = &(*p)->next) {}
        f->next = *p;
        *p = f;
        c->nsorted++;
        if (!c->pictures++) mg_info("media codec: the first %s picture, %dx%d %s, at %lld ms", kind_name(c->kind), pic.width, pic.height,
                                   pic.format == MEGLER_CODEC_NV12 ? "NV12" : pic.format == MEGLER_CODEC_RGBA ? "RGBA" : pic.format == MEGLER_CODEC_BGRA ? "BGRA"
                                                                                                                    : "on the graphics processor",
                                   (long long)(pic.time_us / 1000));
    }
    keep = all ? 0 : g_host.reorder + c->learnt;
    while (c->nsorted > keep) {
        mg_mframe *f = c->sorted;
        c->sorted = f->next;
        c->nsorted--;
        if (!c->any_gone || f->p.time_us > c->gone) c->gone = f->p.time_us;
        c->any_gone = true;
        f->next = NULL;
        *c->ready_tail = f;
        c->ready_tail = &f->next;
    }
}

static int nal_type(const mg_mcodec *c, const u8 *n) { return c->kind == MEGLER_CODEC_H264 ? (n[0] & 0x1f) : ((n[0] >> 1) & 0x3f); }

static bool starts_with_code(const u8 *d, size_t n) { return n >= 3 && !d[0] && !d[1] && (d[2] == 1 || (n >= 4 && !d[2] && d[3] == 1)); }

typedef void (*nal_fn)(mg_mcodec *c, const u8 *nal, size_t n, void *arg);

/* The NAL units of an avcC or hvcC record (MP4's form of the parameter sets), when that is what `d` is. */
static bool each_record_nal(mg_mcodec *c, const u8 *d, size_t n, nal_fn fn, void *arg)
{
    size_t i;
    int arrays, a, k;
    if (n < 7 || d[0] != 1) return false;
    if (c->kind == MEGLER_CODEC_H264) {
        int sps = d[5] & 0x1f;
        for (i = 6, k = 0; k < sps; k++) {
            size_t len;
            if (i + 2 > n || (len = (size_t)d[i] << 8 | d[i + 1]) > n - i - 2) return true;
            fn(c, d + i + 2, len, arg);
            i += 2 + len;
        }
        if (i >= n) return true;
        for (a = d[i++], k = 0; k < a; k++) {
            size_t len;
            if (i + 2 > n || (len = (size_t)d[i] << 8 | d[i + 1]) > n - i - 2) return true;
            fn(c, d + i + 2, len, arg);
            i += 2 + len;
        }
        return true;
    }
    if (n < 23) return false;
    for (arrays = d[22], i = 23, a = 0; a < arrays; a++) {
        int count;
        if (i + 3 > n) return true;
        count = d[i + 1] << 8 | d[i + 2];
        for (i += 3, k = 0; k < count; k++) {
            size_t len;
            if (i + 2 > n || (len = (size_t)d[i] << 8 | d[i + 1]) > n - i - 2) return true;
            fn(c, d + i + 2, len, arg);
            i += 2 + len;
        }
    }
    return true;
}

/* Each NAL unit of `d` to fn: Annex-B (start codes) or the length-prefixed form, four bytes of length before each. */
static void each_nal(mg_mcodec *c, const u8 *d, size_t n, nal_fn fn, void *arg)
{
    size_t i = 0, start = (size_t)-1;
    if (!starts_with_code(d, n)) {
        while (i + 4 <= n) {
            u32 len = (u32)d[i] << 24 | (u32)d[i + 1] << 16 | (u32)d[i + 2] << 8 | d[i + 3];
            i += 4;
            if (len == 0 || len > n - i) break;
            fn(c, d + i, len, arg);
            i += len;
        }
        return;
    }
    while (i + 3 <= n) {
        if (!d[i] && !d[i + 1] && d[i + 2] == 1) {
            if (start != (size_t)-1) {
                size_t end = i;
                while (end > start && !d[end - 1]) end--; /* the zero before a four-byte start code */
                if (end > start) fn(c, d + start, end - start, arg);
            }
            i += 3;
            start = i;
        } else {
            i++;
        }
    }
    if (start != (size_t)-1 && start < n) fn(c, d + start, n - start, arg);
}

enum { HAS_VPS = 1, HAS_SPS = 2, HAS_PPS = 4 };

typedef struct unit_walk {
    blob *out;
    int params, slices;
} unit_walk;

static void put_nal(blob *out, const u8 *nal, size_t n)
{
    static const u8 code[4] = { 0, 0, 0, 1 };
    blob_add(out, code, 4);
    blob_add(out, nal, n);
}

/* One NAL unit of the app's: a parameter set is kept (and passed on in its place), a delimiter dropped, the rest passed on. */
static void take_nal(mg_mcodec *c, const u8 *nal, size_t n, void *arg)
{
    unit_walk *w = (unit_walk *)arg;
    int t;
    if (!n) return;
    t = nal_type(c, nal);
    if (c->kind == MEGLER_CODEC_H264) {
        if (t == 9) return;
        if (t == 7) {
            blob_set(&c->sps, nal, n);
            w->params |= HAS_SPS;
        } else if (t == 8) {
            blob_set(&c->pps, nal, n);
            w->params |= HAS_PPS;
        } else if (t >= 1 && t <= 5) {
            w->slices++;
        }
    } else {
        if (t == 35) return;
        if (t == 32) {
            blob_set(&c->vps, nal, n);
            w->params |= HAS_VPS;
        } else if (t == 33) {
            blob_set(&c->sps, nal, n);
            w->params |= HAS_SPS;
        } else if (t == 34) {
            blob_set(&c->pps, nal, n);
            w->params |= HAS_PPS;
        } else if (t < 32) {
            w->slices++;
        }
    }
    if (w->out) put_nal(w->out, nal, n);
}

/* The parameter sets known, in Annex-B, after what `out` holds. */
static void put_params(mg_mcodec *c, blob *out)
{
    if (c->kind == MEGLER_CODEC_H265 && c->vps.n) put_nal(out, c->vps.d, c->vps.n);
    if (c->sps.n) put_nal(out, c->sps.d, c->sps.n);
    if (c->pps.n) put_nal(out, c->pps.d, c->pps.n);
}

static int params_needed(const mg_mcodec *c) { return c->kind == MEGLER_CODEC_H265 ? HAS_VPS | HAS_SPS | HAS_PPS : HAS_SPS | HAS_PPS; }

static bool host_supports(int kind) { return g_host.open && g_host.push && g_host.supports && g_host.supports(g_host.user, kind); }

/* libvpx's decoder of VP9 or VP8, in the core. */
static bool vpx_open(mg_mcodec *c)
{
    c->vpx = mg_vpx_open(c->kind == MEGLER_CODEC_VP9, 0);
    if (c->vpx) mg_info("media codec: a %s decoder of libvpx's (%s), for %dx%d", kind_name(c->kind), mg_vpx_version(), c->width, c->height);
    return c->vpx != NULL;
}

/* A sample through it: its picture, copied out as NV12, waits for Java at once (VP9 and VP8 have none out of order). */
static void vpx_push(mg_mcodec *c, const u8 *d, size_t n, i64 time_us)
{
    mg_vpx_picture pic;
    mg_mframe *f;
    size_t luma, row;
    bool shown;
    c->pushed++;
    if (!mg_vpx_decode(c->vpx, d, n, &pic, &shown)) {
        if (++c->failed <= 3) mg_warn("media codec: libvpx's %s decoder failed on a sample of %u bytes at %lld ms: %s", kind_name(c->kind), (unsigned)n,
                                      (long long)(time_us / 1000), mg_vpx_error(c->vpx));
        return;
    }
    if (!shown) return;
    row = ((size_t)pic.width + 1) & ~(size_t)1;
    luma = row * (size_t)pic.height;
    f = (mg_mframe *)mg_try_alloc(sizeof(*f) + luma + row * (((size_t)pic.height + 1) / 2));
    if (!f) {
        if (++c->failed <= 3) mg_warn("media codec: no memory for a picture of %dx%d: not shown", pic.width, pic.height);
        return;
    }
    f->p.format = MEGLER_CODEC_NV12;
    f->p.width = pic.width;
    f->p.height = pic.height;
    f->p.data = (u8 *)(f + 1);
    f->p.chroma = f->p.data + luma;
    f->p.stride = f->p.chroma_stride = (int)row;
    f->p.matrix = pic.matrix;
    f->p.full_range = pic.full_range;
    f->p.time_us = time_us;
    mg_vpx_nv12(&pic, (u8 *)(f + 1), (i32)row, (u8 *)(f + 1) + luma, (i32)row);
    if (!c->pictures++) mg_info("media codec: the first %s picture, %dx%d NV12, at %lld ms", kind_name(c->kind), pic.width, pic.height, (long long)(time_us / 1000));
    *c->ready_tail = f;
    c->ready_tail = &f->next;
}

static bool video_open(mg_mcodec *c)
{
    megler_codec_format f;
    blob config;
    if (c->dec || c->vpx) return true;
    if (!g_host.open) return false;
    if (is_vpx(c->kind) && !host_supports(c->kind)) return vpx_open(c);
    memset(&config, 0, sizeof(config));
    put_params(c, &config);
    memset(&f, 0, sizeof(f));
    f.width = c->width;
    f.height = c->height;
    f.config = config.d;
    f.config_size = config.n;
    c->dec = g_host.open(g_host.user, c->kind, &f);
    blob_free(&config);
    c->fresh = true;
    if (c->dec) mg_info("media codec: %s %s decoder of the shell's, for %dx%d%s", article(c->kind), kind_name(c->kind), c->width, c->height,
                        c->sps.n || is_vpx(c->kind) ? "" : " (no parameter sets yet)");
    else mg_warn("media codec: the shell would not make %s %s decoder for %dx%d%s", article(c->kind), kind_name(c->kind), c->width, c->height,
                 is_vpx(c->kind) ? ": libvpx's in the core instead" : "");
    return c->dec != NULL || (is_vpx(c->kind) && vpx_open(c));
}

static void xaac_push(mg_mcodec *c, const u8 *d, size_t n, i64 time_us);

static void push(mg_mcodec *c, const u8 *d, size_t n, i64 time_us)
{
    if (c->xaac) {
        xaac_push(c, d, n, time_us);
        return;
    }
    if (c->vpx) {
        vpx_push(c, d, n, time_us);
        return;
    }
    if (!c->dec || !g_host.push) return;
    c->pushed++;
    if (!g_host.push(g_host.user, c->dec, d, n, time_us)) {
        if (++c->failed <= 3) mg_warn("media codec: the shell's %s decoder failed on a sample of %u bytes at %lld ms", kind_name(c->kind), (unsigned)n,
                                      (long long)(time_us / 1000));
    }
}

static void video_decode(mg_mcodec *c, const u8 *d, size_t n, i64 time_us, i32 flags)
{
    unit_walk w;
    if (is_vpx(c->kind)) {
        /* A frame, or a superframe, as it is. (Codec-specific data is VP9's CodecPrivate: its features again, which each frame says.) */
        if (n && !(flags & FLAG_CONFIG) && video_open(c)) {
            push(c, d, n, time_us);
            pull_pictures(c, false);
        }
        if ((flags & FLAG_EOS) && c->dec) {
            if (g_host.drain) g_host.drain(g_host.user, c->dec);
            pull_pictures(c, true);
        }
        return;
    }
    memset(&w, 0, sizeof(w));
    c->unit.n = 0;
    w.out = &c->unit;
    if (n && !((flags & FLAG_CONFIG) && each_record_nal(c, d, n, take_nal, &w))) each_nal(c, d, n, take_nal, &w);
    /* Parameter sets the app sends as such go in front of the next unit, whatever came before. */
    if ((flags & FLAG_CONFIG) && w.params) c->fresh = true;
    if (w.slices && !(flags & FLAG_CONFIG) && video_open(c)) {
        if (c->fresh && (w.params & params_needed(c)) != params_needed(c) && c->sps.n) {
            /* The parameter sets in front, the unit after them: a fresh decoder sees them before its first slice. */
            blob whole;
            memset(&whole, 0, sizeof(whole));
            put_params(c, &whole);
            blob_add(&whole, c->unit.d, c->unit.n);
            push(c, whole.d, whole.n, time_us);
            blob_free(&whole);
        } else {
            push(c, c->unit.d, c->unit.n, time_us);
        }
        c->fresh = false;
        pull_pictures(c, false);
    }
    if ((flags & FLAG_EOS) && c->dec) {
        if (g_host.drain) g_host.drain(g_host.user, c->dec);
        pull_pictures(c, true);
    }
}

/* ---------------------------------------------------------------- sound */

static const i32 k_aac_rates[13] = { 96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350 };

typedef struct bits {
    const u8 *d;
    size_t n, at;
} bits;

static u32 read_bits(bits *b, int count)
{
    u32 v = 0;
    while (count--) {
        u32 bit = b->at / 8 < b->n ? (b->d[b->at / 8] >> (7 - b->at % 8)) & 1 : 0;
        v = v << 1 | bit;
        b->at++;
    }
    return v;
}

/* The rate and channels an AudioSpecificConfig says (of the core stream: HE-AAC's own rate is the decoder's to find). */
static bool asc_parse(const u8 *d, size_t n, i32 *rate, i32 *channels)
{
    bits b = { d, n, 0 };
    u32 aot, sfi, chan;
    if (n < 2) return false;
    aot = read_bits(&b, 5);
    if (aot == 31) aot = 32 + read_bits(&b, 6);
    sfi = read_bits(&b, 4);
    *rate = sfi == 15 ? (i32)read_bits(&b, 24) : sfi < 13 ? k_aac_rates[sfi] : 0;
    chan = read_bits(&b, 4);
    *channels = chan == 7 ? 8 : (i32)chan;
    return aot != 0 && *rate > 0;
}

/* An AudioSpecificConfig of AAC LC (or of the object type given) at the nearest rate the format has an index for. */
static void asc_make(blob *out, int aot, i32 rate, i32 channels)
{
    int sfi = 4, i;
    u8 b[2];
    for (i = 0; i < 13; i++)
        if (abs(k_aac_rates[i] - rate) < abs(k_aac_rates[sfi] - rate)) sfi = i;
    if (channels < 1 || channels > 7) channels = 2;
    b[0] = (u8)(aot << 3 | sfi >> 1);
    b[1] = (u8)((sfi & 1) << 7 | channels << 3);
    blob_set(out, b, 2);
}

/* An ADTS header's length (7 or 9 bytes) and its frame's, when `d` starts with one. */
static bool adts_header(const u8 *d, size_t n, size_t *header, size_t *frame)
{
    if (n < 7 || d[0] != 0xFF || (d[1] & 0xF6) != 0xF0) return false;
    *header = (d[1] & 1) ? 7 : 9;
    *frame = (size_t)(d[3] & 3) << 11 | (size_t)d[4] << 3 | d[5] >> 5;
    return *frame > *header && *frame <= n;
}

/* An MPEG audio frame header's rate and channels. */
static bool mp3_header(const u8 *d, size_t n, i32 *rate, i32 *channels)
{
    static const i32 base[3] = { 44100, 48000, 32000 };
    int version, layer, sri;
    if (n < 4 || d[0] != 0xFF || (d[1] & 0xE0) != 0xE0) return false;
    version = (d[1] >> 3) & 3; /* 3 MPEG-1, 2 MPEG-2, 0 MPEG-2.5 */
    layer = (d[1] >> 1) & 3;
    sri = (d[2] >> 2) & 3;
    if (version == 1 || layer == 0 || sri == 3) return false;
    *rate = base[sri] >> (version == 3 ? 0 : version == 2 ? 1 : 2);
    *channels = (d[3] >> 6) == 3 ? 1 : 2;
    return true;
}

/* ------------------------------------------------------ AAC by libxaac */

static void drop_pcm(mg_mcodec *c)
{
    mg_mpcm *p, *next;
    for (p = c->pcm; p; p = next) {
        next = p->next;
        free(p);
    }
    c->pcm = NULL;
    c->pcm_tail = &c->pcm;
}

static void xaac_close(mg_mcodec *c)
{
    drop_pcm(c);
    mg_xaac_close(c->xaac);
    c->xaac = NULL;
}

static bool xaac_open(mg_mcodec *c)
{
    c->xaac = mg_xaac_open(c->asc.d, c->asc.n, &c->drc);
    if (!c->xaac) return false;
    c->rate = mg_xaac_rate(c->xaac);
    c->channels = mg_xaac_channels(c->xaac);
    mg_info("media codec: an AAC decoder of libxaac's (audio object type %u), %d Hz, %d channels", mg_xaac_object_type(c->asc.d, c->asc.n), c->rate,
            c->channels);
    return true;
}

/* A frame decoded in the core, copied to wait for Java; one there is no memory for is not heard. */
static void keep_pcm(mg_mcodec *c, const i16 *s, i32 frames, i32 channels, i32 rate, i64 time_us)
{
    mg_mpcm *p = (mg_mpcm *)mg_try_alloc(sizeof(*p) + (size_t)frames * (size_t)channels * sizeof(i16));
    if (!p) return;
    p->time_us = time_us;
    p->rate = rate;
    p->channels = channels;
    p->frames = frames;
    memcpy(p->samples, s, (size_t)frames * (size_t)channels * sizeof(i16));
    *c->pcm_tail = p;
    c->pcm_tail = &p->next;
}

/* A packet through libxaac: its frame waits for Java, with the packet's time. */
static void xaac_push(mg_mcodec *c, const u8 *d, size_t n, i64 time_us)
{
    i32 frames = 0, channels;
    const i16 *s = mg_xaac_decode(c->xaac, d, n, &frames);
    c->pushed++;
    channels = mg_xaac_channels(c->xaac);
    if (!s || frames <= 0 || channels <= 0) {
        c->failed++;
        return;
    }
    keep_pcm(c, s, frames, channels, mg_xaac_rate(c->xaac), time_us);
}

/* ----------------------------------------------------- Opus by libopus */

static bool opus_open(mg_mcodec *c, const u8 *const csd[3], const size_t csd_size[3])
{
    drop_pcm(c);
    mg_opus_close(c->opus);
    c->opus = mg_opus_open(csd, csd_size, c->asked_channels);
    if (!c->opus) return false;
    c->rate = MG_OPUS_RATE;
    c->channels = mg_opus_channels(c->opus);
    mg_info("media codec: an Opus decoder of libopus' (%s), %d Hz, %d channels%s", mg_opus_version(), c->rate, c->channels,
            csd[0] && csd_size[0] ? "" : " (no head yet)");
    return true;
}

/* A packet, or a part of the head that comes in a buffer: the packet's sound waits for Java, with the packet's time. */
static void opus_decode_unit(mg_mcodec *c, const u8 *d, size_t n, i64 time_us, i32 flags)
{
    static const u8 *const none[3];
    static const size_t nothing[3];
    const i16 *s;
    i32 frames = 0;
    bool good = true;
    if (!n || (!c->opus && !opus_open(c, none, nothing)) || mg_opus_config(c->opus, d, n, (flags & FLAG_CONFIG) != 0)) return;
    c->pushed++;
    s = mg_opus_decode(c->opus, d, n, time_us, &frames, &good);
    if (!good && ++c->failed <= 3)
        mg_warn("media codec: libopus did not take a packet of %u bytes at %lld ms: what it makes up for a lost one is heard instead", (unsigned)n,
                (long long)(time_us / 1000));
    if (s && frames > 0) keep_pcm(c, s, frames, mg_opus_channels(c->opus), MG_OPUS_RATE, time_us);
}

/* Whether the shell's AAC decoder is the one for this audio object type: Windows' decodes AAC LC and HE-AAC v1 and v2. */
static bool shell_takes(u32 aot) { return aot == 2 || aot == 5 || aot == 29 || !mg_xaac_takes(aot); }

/* A decoder for this rate and channels (and AAC's configuration), the old one closed. */
static bool audio_open(mg_mcodec *c, i32 rate, i32 channels)
{
    megler_codec_format f;
    u32 aot = 0;
    if (c->dec && g_host.close) g_host.close(g_host.user, c->dec);
    c->dec = NULL;
    xaac_close(c);
    if (rate <= 0) rate = 44100;
    if (channels <= 0) channels = 2;
    if (c->kind == MEGLER_CODEC_AAC) {
        i32 r = 0, ch = 0;
        if (!c->asc.n) asc_make(&c->asc, 2, rate, channels);
        if (asc_parse(c->asc.d, c->asc.n, &r, &ch)) {
            rate = r;
            if (ch > 0) channels = ch;
        }
        aot = mg_xaac_object_type(c->asc.d, c->asc.n);
        /*
         * xHE-AAC (USAC): Android's AAC decoder has decoded it since Android 9, and apps that see a newer Android send it --
         * Facebook's every video (0.1.0.872). Windows' AAC decoder (Media Foundation's) takes AAC LC and HE-AAC v1 and v2
         * alone: the rest is libxaac's, as on Android.
         */
        if (!shell_takes(aot)) {
            if (xaac_open(c)) return true;
            if (aot == 42) mg_warn("media codec: the stream is xHE-AAC (USAC, audio object type 42), and libxaac did not take its configuration");
            return false;
        }
    }
    if (!g_host.open) return c->kind == MEGLER_CODEC_AAC && mg_xaac_takes(aot) && xaac_open(c);
    memset(&f, 0, sizeof(f));
    f.sample_rate = rate;
    f.channels = channels;
    if (c->kind == MEGLER_CODEC_AAC) {
        f.config = c->asc.d;
        f.config_size = c->asc.n;
    }
    c->dec = g_host.open(g_host.user, c->kind, &f);
    c->rate = rate;
    c->channels = channels;
    if (c->dec) mg_info("media codec: an %s decoder of the shell's, %d Hz, %d channels", kind_name(c->kind), rate, channels);
    else mg_warn("media codec: the shell would not make an %s decoder for %d Hz, %d channels%s", kind_name(c->kind), rate, channels,
                 c->kind == MEGLER_CODEC_AAC && mg_xaac_takes(aot) ? ": libxaac's instead" : "");
    /* (A Windows without an AAC decoder -- an N edition without its media pack -- has libxaac's for AAC LC and HE-AAC too.) */
    if (!c->dec && c->kind == MEGLER_CODEC_AAC && mg_xaac_takes(aot)) return xaac_open(c);
    return c->dec != NULL;
}

static void audio_decode(mg_mcodec *c, const u8 *d, size_t n, i64 time_us, i32 flags)
{
    if (c->kind == KIND_OPUS) {
        opus_decode_unit(c, d, n, time_us, flags);
    } else if (c->kind == MEGLER_CODEC_AAC) {
        size_t header, frame;
        if (flags & FLAG_CONFIG) {
            /* An AudioSpecificConfig of the app's: a decoder for it, unless it is the one there is. */
            if (n >= 2 && ((!c->dec && !c->xaac) || !c->asc_given || c->asc.n != n || memcmp(c->asc.d, d, n))) {
                blob_set(&c->asc, d, n);
                c->asc_given = true;
                audio_open(c, c->asked_rate, c->asked_channels);
            }
        } else if (adts_header(d, n, &header, &frame)) {
            /* ADTS: each frame without its header; the first header says what the stream is when the app did not. */
            if (!c->asc_given) {
                u8 asc[2];
                int profile = d[2] >> 6, sfi = (d[2] >> 2) & 0xF, chan = (d[2] & 1) << 2 | d[3] >> 6;
                asc[0] = (u8)((profile + 1) << 3 | sfi >> 1);
                asc[1] = (u8)((sfi & 1) << 7 | chan << 3);
                if ((!c->dec && !c->xaac) || c->asc.n != 2 || memcmp(c->asc.d, asc, 2)) {
                    blob_set(&c->asc, asc, 2);
                    audio_open(c, 0, 0);
                }
            }
            while (adts_header(d, n, &header, &frame)) {
                push(c, d + header, frame - header, time_us);
                if (c->rate > 0) time_us += (i64)1024 * 1000000 / c->rate;
                d += frame;
                n -= frame;
            }
        } else if (n) {
            if (!c->dec && !c->xaac) audio_open(c, c->asked_rate, c->asked_channels);
            push(c, d, n, time_us);
        }
    } else if (n && !(flags & FLAG_CONFIG)) {
        i32 rate, channels;
        if (mp3_header(d, n, &rate, &channels) && (!c->dec || rate != c->rate || channels != c->channels)) audio_open(c, rate, channels);
        else if (!c->dec) audio_open(c, c->asked_rate, c->asked_channels);
        push(c, d, n, time_us);
    }
    if ((flags & FLAG_EOS) && c->dec && g_host.drain) g_host.drain(g_host.user, c->dec);
}

/* ------------------------------------------------------------ the codec */

bool mg_mcodec_supported(const char *mime)
{
    int kind = kind_of(mime);
    /* (The flag codec-no-vp9: neither of the two is listed, as before there was a decoder of them -- to see what an app takes instead, and what it costs.) */
    if (is_vpx(kind) && mg_flag("codec-no-vp9")) return false;
    /* (A compatibility profile's: mg_java_compat.c.) */
    if (kind == MEGLER_CODEC_H265 && mg_java_compat_no_h265()) return false;
    /* (AAC, VP9 and VP8 always: what the shell does not decode, libxaac and libvpx do. And Opus, which is libopus' whatever the shell has.) */
    return kind && g_host.open && (kind == MEGLER_CODEC_AAC || kind == KIND_OPUS || is_vpx(kind) || host_supports(kind));
}

void mg_mcodec_limits(const char *mime, megler_codec_limits *out)
{
    int kind = kind_of(mime);
    megler_codec_limits l;
    memset(&l, 0, sizeof(l));
    if ((kind == MEGLER_CODEC_H264 || kind == MEGLER_CODEC_H265 || (is_vpx(kind) && host_supports(kind))) && g_host.limits &&
        g_host.limits(g_host.user, kind, &l) && l.max_width >= 16 && l.max_height >= 16 && l.max_rate >= 1) {
        if (l.max_width < l.max_height) {
            int t = l.max_width;
            l.max_width = l.max_height;
            l.max_height = t;
        }
        if (l.max_width > 16384) l.max_width = 16384;
        if (l.max_height > 16384) l.max_height = 16384;
        if (l.max_rate > 960) l.max_rate = 960;
    } else {
        /* The shell cannot say: what every phone Megler runs on decodes (a Lumia 650's Snapdragon 212 included). */
        l.max_width = 1920;
        l.max_height = 1088;
        l.max_rate = 30;
        l.hardware = false;
    }
    *out = l;
}

int mg_mcodec_gpu_decodes(int kind)
{
    static volatile i32 said[3];
    megler_codec_limits l;
    int answer;
    if (kind != MEGLER_CODEC_H264 && kind != MEGLER_CODEC_H265) return -1;
    memset(&l, 0, sizeof(l));
    /* (The shell's answer, asked once for each kind and kept there: on a phone, whether its graphics processor has DXVA's
       decoder profile for it, app/Megler/player/CodecHost.cpp, probeDecoder.) */
    answer = !g_host.limits || !g_host.limits(g_host.user, kind, &l) ? -1 : l.hardware ? 1 : 0;
    if (!mg_atomic_xchg(&said[kind], 1))
        mg_info("media: the phone decodes %s on its graphics processor: %s", kind_name(kind),
                answer > 0 ? "yes" : answer == 0 ? "no (the shell's decoder of it is software alone: no DXVA decoder of it, or the shell's flag codec-no-gpu)"
                                                 : "the shell cannot say");
    return answer;
}

mg_mcodec *mg_mcodec_create(const char *mime)
{
    int kind = kind_of(mime);
    mg_mcodec *c;
    if (!kind || !g_host.open) return NULL;
    c = (mg_mcodec *)mg_alloc(sizeof(*c));
    c->kind = kind;
    mg_lock_init(&c->lock);
    c->ready_tail = &c->ready;
    c->pcm_tail = &c->pcm;
    mg_xaac_drc_default(&c->drc);
    return c;
}

static bool is_video(const mg_mcodec *c) { return c->kind == MEGLER_CODEC_H264 || c->kind == MEGLER_CODEC_H265 || is_vpx(c->kind); }

bool mg_mcodec_configure(mg_mcodec *c, i32 width, i32 height, i32 rate, i32 channels, const u8 *const csd[3], const size_t csd_size[3])
{
    bool ok;
    int i;
    if (!c) return false;
    mg_lock_acquire(&c->lock);
    if (is_video(c)) {
        unit_walk w;
        memset(&w, 0, sizeof(w));
        c->width = width > 0 ? width : 0;
        c->height = height > 0 ? height : 0;
        for (i = 0; i < 3 && !is_vpx(c->kind); i++)
            if (csd[i] && csd_size[i] && !each_record_nal(c, csd[i], csd_size[i], take_nal, &w)) each_nal(c, csd[i], csd_size[i], take_nal, &w);
        ok = video_open(c);
    } else {
        c->asked_rate = rate;
        c->asked_channels = channels;
        if (c->kind == MEGLER_CODEC_AAC && csd[0] && csd_size[0] >= 2) {
            blob_set(&c->asc, csd[0], csd_size[0]);
            c->asc_given = true;
        }
        ok = c->kind == KIND_OPUS ? opus_open(c, csd, csd_size) : audio_open(c, rate, channels);
    }
    mg_lock_release(&c->lock);
    return ok;
}

/* The format's DRC keys for AAC (mg_xaac_drc's order); INT32_MIN for a key the format does not have: Android's default. */
void mg_mcodec_set_drc(mg_mcodec *c, const i32 v[6])
{
    if (!c) return;
    mg_lock_acquire(&c->lock);
    if (v[0] != INT32_MIN) c->drc.target_ref_level = v[0];
    if (v[1] != INT32_MIN) c->drc.encoded_target_level = v[1];
    if (v[2] != INT32_MIN) c->drc.cut = v[2];
    if (v[3] != INT32_MIN) c->drc.boost = v[3];
    if (v[4] != INT32_MIN) c->drc.heavy = v[4];
    if (v[5] != INT32_MIN) c->drc.effect = v[5];
    mg_lock_release(&c->lock);
}

void mg_mcodec_decode(mg_mcodec *c, const u8 *data, size_t size, i64 time_us, i32 flags)
{
    if (!c) return;
    mg_lock_acquire(&c->lock);
    if (is_video(c)) video_decode(c, data, data ? size : 0, time_us, flags);
    else audio_decode(c, data, data ? size : 0, time_us, flags);
    mg_lock_release(&c->lock);
}

mg_mframe *mg_mcodec_next_frame(mg_mcodec *c, i64 info[3])
{
    mg_mframe *f;
    if (!c) return NULL;
    mg_lock_acquire(&c->lock);
    pull_pictures(c, false);
    f = c->ready;
    if (f) {
        c->ready = f->next;
        if (!c->ready) c->ready_tail = &c->ready;
        f->next = NULL;
        c->width = f->p.width;
        c->height = f->p.height;
    }
    mg_lock_release(&c->lock);
    if (f && info) {
        info[0] = f->p.time_us;
        info[1] = f->p.width;
        info[2] = f->p.height;
    }
    return f;
}

/* The next block of sound, copied to where `place` says (given its size in bytes); NULL when there is none. */
static void *next_pcm(mg_mcodec *c, i64 info[3], void *(*place)(size_t bytes, void *arg), void *arg)
{
    megler_codec_sound s;
    void *out = NULL;
    mg_mpcm *p;
    mg_lock_acquire(&c->lock);
    memset(&s, 0, sizeof(s));
    if ((p = c->pcm) != NULL) {
        /* libxaac's frame or libopus', as the shell's sound would have come. */
        c->pcm = p->next;
        if (!c->pcm) c->pcm_tail = &c->pcm;
        s.samples = p->samples;
        s.frames = p->frames;
        s.channels = p->channels;
        s.sample_rate = p->rate;
        s.time_us = p->time_us;
    }
    if (p || (c->dec && g_host.pull_sound && g_host.pull_sound(g_host.user, c->dec, &s) && s.samples && s.frames > 0 && s.channels > 0)) {
        size_t bytes = (size_t)s.frames * (size_t)s.channels * 2;
        out = place(bytes, arg);
        if (out) memcpy(out, s.samples, bytes);
        if (!c->blocks++) mg_info("media codec: the first %s sound, %d frames at %d Hz in %d channels, at %lld ms", kind_name(c->kind), s.frames, s.sample_rate,
                                 s.channels, (long long)(s.time_us / 1000));
        if (info) {
            info[0] = s.time_us;
            info[1] = s.sample_rate;
            info[2] = s.channels;
        }
    }
    free(p);
    mg_lock_release(&c->lock);
    return out;
}

static void *place_malloc(size_t bytes, void *arg)
{
    *(size_t *)arg = bytes;
    return malloc(bytes ? bytes : 1);
}

u8 *mg_mcodec_next_pcm(mg_mcodec *c, i64 info[3], size_t *bytes)
{
    size_t n = 0;
    u8 *out = c ? (u8 *)next_pcm(c, info, place_malloc, &n) : NULL;
    if (bytes) *bytes = out ? n : 0;
    return out;
}

/*
 * A picture on the graphics processor is read into memory only where something reads it there: a SurfaceView's software
 * buffer, a texture an app samples with OpenGL itself. A TextureView shows it where it is (mg_mcodec_frame_show).
 */
const megler_codec_picture *mg_mcodec_frame_picture(mg_mframe *f)
{
    megler_codec_picture mem;
    if (!f) return NULL;
    if (f->p.format != MEGLER_CODEC_GPU) return &f->p;
    memset(&mem, 0, sizeof(mem));
    if (!g_host.read_picture || !g_host.read_picture(g_host.user, f->picture, &mem) || !mem.data || mem.width != f->p.width || mem.height != f->p.height ||
        (mem.format != MEGLER_CODEC_NV12 && mem.format != MEGLER_CODEC_RGBA && mem.format != MEGLER_CODEC_BGRA) || (mem.format == MEGLER_CODEC_NV12 && !mem.chroma)) {
        mg_note_once("media codec: a picture on the graphics processor could not be read into memory: it is not shown");
        return NULL;
    }
    mem.time_us = f->p.time_us;
    f->p = mem;
    return &f->p;
}

bool mg_mcodec_frame_on_gpu(const mg_mframe *f) { return f && f->p.format == MEGLER_CODEC_GPU; }

int mg_mcodec_frame_show(mg_mframe *f, i32 texture_id)
{
    int shown;
    if (!f || texture_id <= 0 || f->p.format != MEGLER_CODEC_GPU || !g_host.show_picture) return 0;
    shown = g_host.show_picture(g_host.user, f->picture, (int)texture_id);
    return shown >= 0 && shown <= 2 ? shown : 0;
}

int mg_mcodec_planes_show(void **keep, const megler_codec_planes *planes, i32 texture_id)
{
    int shown;
    if (!g_host.put_planes || (planes ? texture_id <= 0 : !*keep)) return 0;
    shown = g_host.put_planes(g_host.user, keep, planes, (int)texture_id);
    return shown >= 0 && shown <= 2 ? shown : 0;
}

bool mg_mcodec_frame_copy(mg_mframe *f, void *shared)
{
    return f && shared && f->p.format == MEGLER_CODEC_GPU && g_host.copy_picture && g_host.copy_picture(g_host.user, f->picture, shared);
}

void mg_mcodec_free_frame(mg_mframe *f) { frame_free(f); }

bool mg_mcodec_failed(mg_mcodec *c)
{
    bool failed;
    if (!c) return false;
    mg_lock_acquire(&c->lock);
    failed = mg_xaac_dead(c->xaac);
    mg_lock_release(&c->lock);
    return failed;
}

void mg_mcodec_flush(mg_mcodec *c)
{
    if (!c) return;
    mg_lock_acquire(&c->lock);
    if (c->dec && g_host.flush) g_host.flush(g_host.user, c->dec);
    mg_xaac_flush(c->xaac);
    mg_opus_flush(c->opus);
    drop_pcm(c);
    drop_frames(c);
    c->fresh = true;
    c->any_gone = false;
    mg_lock_release(&c->lock);
}

void mg_mcodec_destroy(mg_mcodec *c)
{
    if (!c) return;
    mg_lock_acquire(&c->lock);
    drop_frames(c);
    if (c->dec && g_host.close) g_host.close(g_host.user, c->dec);
    c->dec = NULL;
    xaac_close(c);
    mg_vpx_close(c->vpx);
    c->vpx = NULL;
    mg_opus_close(c->opus);
    c->opus = NULL;
    mg_lock_release(&c->lock);
    mg_info("media codec: %s %s decoder closed after %lld samples, %lld pictures, %lld blocks of sound, %lld failures", article(c->kind), kind_name(c->kind),
            (long long)c->pushed, (long long)c->pictures, (long long)c->blocks, (long long)c->failed);
    blob_free(&c->vps);
    blob_free(&c->sps);
    blob_free(&c->pps);
    blob_free(&c->asc);
    blob_free(&c->unit);
    free(c);
}

i32 mg_mcodec_size(mg_mcodec *c)
{
    i32 s;
    if (!c) return 0;
    mg_lock_acquire(&c->lock);
    s = c->width << 16 | (c->height & 0xffff);
    mg_lock_release(&c->lock);
    return s;
}

static u8 clamp8(i32 v) { return (u8)(v < 0 ? 0 : v > 255 ? 255 : v); }

/*
 * NV12 to the bitmaps' B, G, R, A: Y'CbCr to R'G'B' with the factors in 256ths, BT.601 or BT.709, video range (luma 16 to
 * 235) or full. What the stream does not say is what Android takes: BT.601 under 720 lines, BT.709 from there. Each
 * luma's term (with the rounding) and each chroma's come from tables of 256, a block of 2 x 2 pixels shares its chroma's,
 * and a sum is brought into 0..255 by a table as well, as (sum >> 8) + 384 can only be 95 to 931. The pixels are the same
 * as with the factors multiplied out for every pixel, which took 13.0 ms for a picture of 1920 x 1080 on the PC this was
 * written on, built as the app is (/O2); this takes 3.8 ms.
 */
static inline void put_bgra(u8 *d, const u8 *clip, i32 l, i32 r, i32 g, i32 b)
{
    u32 px = (u32)clip[(l + b) >> 8] | (u32)clip[(l + g) >> 8] << 8 | (u32)clip[(l + r) >> 8] << 16 | 0xFF000000u;
    memcpy(d, &px, 4);
}

/*
 * Sixteen pixels of a row at a time with NEON, the same pixels as the tables give: each channel is
 * (ky (Y - y0) + 128 + the chroma's term) >> 8 brought into 0..255, in 32 bits -- what lt + rt and clip[] are; vqshrun's
 * shift takes a negative sum to 0 and the narrowing a sum past 255 to 255. 576 x 1024, TikTok Lite's videos: 15 ms on
 * the Leap with the tables, 4 with this. MSVC's 32-bit ARM compiler has the intrinsics without defining __ARM_NEON__
 * (Megler.exe on Windows 10 Mobile is built by it), as mg_java_gfx.c and mg_java_camera.c take them; the test
 * test_codec_nv12_exact holds this to the tables' pixels.
 */
#if (MG_ARCH_ARM32 && defined(_MSC_VER)) || (defined(__GNUC__) && (defined(__ARM_NEON) || defined(__ARM_NEON__)))
#define MG_MEDIA_NEON 1
#include <arm_neon.h>
#else
#define MG_MEDIA_NEON 0
#endif

#if MG_MEDIA_NEON
static inline uint8x8_t nv12_channel(int32x4_t l0, int32x4_t l1, int32x4_t c0, int32x4_t c1)
{
    return vqmovn_u16(vcombine_u16(vqshrun_n_s32(vaddq_s32(l0, c0), 8), vqshrun_n_s32(vaddq_s32(l1, c1), 8)));
}

/* Eight pixels: luma (s16, Y - y0), the pairs' chroma terms (s32, one each for two pixels) widened to the pixels. */
static inline void nv12_eight(u8 *d, int16x8_t yy, i32 ky, int32x4_t rlo, int32x4_t rhi, int32x4_t glo, int32x4_t ghi, int32x4_t blo, int32x4_t bhi)
{
    const int32x4_t half = vdupq_n_s32(128);
    int32x4_t l0 = vaddq_s32(vmull_n_s16(vget_low_s16(yy), (int16_t)ky), half), l1 = vaddq_s32(vmull_n_s16(vget_high_s16(yy), (int16_t)ky), half);
    uint8x8x4_t o;
    o.val[0] = nv12_channel(l0, l1, blo, bhi);
    o.val[1] = nv12_channel(l0, l1, glo, ghi);
    o.val[2] = nv12_channel(l0, l1, rlo, rhi);
    o.val[3] = vdup_n_u8(255);
    vst4_u8(d, o);
}

static i32 nv12_row_neon(const u8 *row0, const u8 *row1, const u8 *uv, u8 *d0, u8 *d1, i32 w, i32 ky, i32 y0, i32 rv, i32 gu, i32 gv, i32 bu)
{
    i32 x = 0;
    for (; x + 16 <= w; x += 16) {
        uint8x8x2_t c = vld2_u8(uv + x);       /* 8 pairs: U, V */
        int16x8_t u = vsubq_s16(vreinterpretq_s16_u16(vmovl_u8(c.val[0])), vdupq_n_s16(128));
        int16x8_t v = vsubq_s16(vreinterpretq_s16_u16(vmovl_u8(c.val[1])), vdupq_n_s16(128));
        int32x4_t r[2], g[2], b[2];
        int k;
        r[0] = vmull_n_s16(vget_low_s16(v), (int16_t)rv), r[1] = vmull_n_s16(vget_high_s16(v), (int16_t)rv);
        g[0] = vnegq_s32(vmlal_n_s16(vmull_n_s16(vget_low_s16(u), (int16_t)gu), vget_low_s16(v), (int16_t)gv));
        g[1] = vnegq_s32(vmlal_n_s16(vmull_n_s16(vget_high_s16(u), (int16_t)gu), vget_high_s16(v), (int16_t)gv));
        b[0] = vmull_n_s16(vget_low_s16(u), (int16_t)bu), b[1] = vmull_n_s16(vget_high_s16(u), (int16_t)bu);
        for (k = 0; k < 2; k++) {
            /* (Pairs 4k..4k+3: each term twice, for the pair's two pixels.) */
            int32x4x2_t rr = vzipq_s32(r[k], r[k]), gg = vzipq_s32(g[k], g[k]), bb = vzipq_s32(b[k], b[k]);
            int16x8_t y;
            y = vsubq_s16(vreinterpretq_s16_u16(vmovl_u8(vld1_u8(row0 + x + 8 * k))), vdupq_n_s16((int16_t)y0));
            nv12_eight(d0 + 4 * (size_t)(x + 8 * k), y, ky, rr.val[0], rr.val[1], gg.val[0], gg.val[1], bb.val[0], bb.val[1]);
            if (row1) {
                y = vsubq_s16(vreinterpretq_s16_u16(vmovl_u8(vld1_u8(row1 + x + 8 * k))), vdupq_n_s16((int16_t)y0));
                nv12_eight(d1 + 4 * (size_t)(x + 8 * k), y, ky, rr.val[0], rr.val[1], gg.val[0], gg.val[1], bb.val[0], bb.val[1]);
            }
        }
    }
    return x;
}
#endif

static void nv12_to_bgra(const megler_codec_picture *p, u8 *dst, i32 w, i32 h, i32 stride)
{
    bool b709 = p->matrix == MEGLER_CODEC_BT709 || (p->matrix != MEGLER_CODEC_BT601 && p->height >= 720);
    i32 ky, rv, gu, gv, bu, y0, i, x, y;
    i32 lt[256], rt[256], gut[256], gvt[256], bt[256];
    u8 clip[1024];
    if (p->full_range) {
        ky = 256, y0 = 0;
        rv = b709 ? 403 : 359, gu = b709 ? 48 : 88, gv = b709 ? 120 : 183, bu = b709 ? 475 : 454;
    } else {
        ky = 298, y0 = 16;
        rv = b709 ? 459 : 409, gu = b709 ? 55 : 100, gv = b709 ? 136 : 208, bu = b709 ? 541 : 516;
    }
    for (i = 0; i < 256; i++) {
        lt[i] = ky * (i - y0) + 128 + (384 << 8);
        rt[i] = rv * (i - 128);
        gut[i] = gu * (i - 128);
        gvt[i] = gv * (i - 128);
        bt[i] = bu * (i - 128);
    }
    for (i = 0; i < 1024; i++) clip[i] = clamp8(i - 384);
    for (y = 0; y < h; y += 2) {
        const u8 *row0 = p->data + (size_t)y * (size_t)p->stride, *row1 = row0 + p->stride;
        const u8 *uv = p->chroma + (size_t)(y / 2) * (size_t)p->chroma_stride;
        u8 *d0 = dst + (size_t)y * (size_t)stride, *d1 = d0 + stride;
        bool second = y + 1 < h;
        x = 0;
#if MG_MEDIA_NEON
        x = nv12_row_neon(row0, second ? row1 : NULL, uv, d0, d1, w, ky, y0, rv, gu, gv, bu);
#endif
        for (; x < w; x += 2) {
            i32 r = rt[uv[x + 1]], g = -gut[uv[x]] - gvt[uv[x + 1]], b = bt[uv[x]];
            bool two = x + 1 < w;
            put_bgra(d0 + 4 * x, clip, lt[row0[x]], r, g, b);
            if (two) put_bgra(d0 + 4 * x + 4, clip, lt[row0[x + 1]], r, g, b);
            if (second) {
                put_bgra(d1 + 4 * x, clip, lt[row1[x]], r, g, b);
                if (two) put_bgra(d1 + 4 * x + 4, clip, lt[row1[x + 1]], r, g, b);
            }
        }
    }
}

bool mg_mcodec_render(const megler_codec_picture *p, void *bgra, i32 width, i32 height, i32 stride)
{
    i32 w, h, x, y;
    if (!p || !bgra || width <= 0 || height <= 0) return false;
    w = width < p->width ? width : p->width;
    h = height < p->height ? height : p->height;
    if (p->format == MEGLER_CODEC_GPU) return false;
    if (p->format == MEGLER_CODEC_RGBA || p->format == MEGLER_CODEC_BGRA) {
        const int red = p->format == MEGLER_CODEC_RGBA ? 0 : 2;
        for (y = 0; y < h; y++) {
            const u8 *s = p->data + (size_t)y * (size_t)p->stride;
            u8 *d = (u8 *)bgra + (size_t)y * (size_t)stride;
            for (x = 0; x < w; x++, s += 4, d += 4) {
                d[0] = s[2 - red];
                d[1] = s[1];
                d[2] = s[red];
                d[3] = 255;
            }
        }
        return true;
    }
    nv12_to_bgra(p, (u8 *)bgra, w, h, stride);
    return true;
}

bool mg_mcodec_render_rgba(const megler_codec_picture *p, void *rgba, i32 width, i32 height, i32 stride)
{
    const bool bgra = p && p->format == MEGLER_CODEC_BGRA;
    i32 y;
    if (!bgra && !mg_mcodec_render(p, rgba, width, height, stride)) return false;
    /* (What the shell reads back from the graphics processor is turned as it is copied; the rest where it lies.) */
    for (y = 0; y < height && y < p->height; y++) {
        u8 *d = (u8 *)rgba + (size_t)y * (size_t)stride;
        mg_java_gfx_swap_opaque(d, bgra ? p->data + (size_t)y * (size_t)p->stride : d, (size_t)(width < p->width ? width : p->width));
    }
    return true;
}

/* ------------------------------------------------------------ natives */

#define CODEC ((mg_mcodec *)(mg_addr)c->args[0].j)

N(Media_supported) { c->ret.j = mg_mcodec_supported(mg_dvm_string_utf8(c->args[0].l)) ? 1 : 0; }

/* limits(String mime, int[] out): out = { longer side, shorter side, frames a second at that size, 1 on the graphics processor } */
N(Media_limits)
{
    mg_jobj *a = c->args[1].l;
    megler_codec_limits l;
    mg_mcodec_limits(mg_dvm_string_utf8(c->args[0].l), &l);
    if (a && a->u.arr.len >= 4) {
        i32 *o = (i32 *)a->u.arr.data;
        o[0] = l.max_width;
        o[1] = l.max_height;
        o[2] = l.max_rate;
        o[3] = l.hardware ? 1 : 0;
    }
}

N(Media_create) { c->ret.j = (i64)(mg_addr)mg_mcodec_create(mg_dvm_string_utf8(c->args[0].l)); }

static const u8 *array_bytes(mg_jobj *a, size_t *n)
{
    *n = a ? a->u.arr.len : 0;
    return a && a->u.arr.len ? (const u8 *)a->u.arr.data : NULL;
}

/* configure(long h, int width, int height, int rate, int channels, byte[] csd0, byte[] csd1, byte[] csd2) */
N(Media_configure)
{
    const u8 *csd[3];
    size_t size[3];
    int i;
    for (i = 0; i < 3; i++) csd[i] = array_bytes(c->args[5 + i].l, &size[i]);
    c->ret.j = mg_mcodec_configure(CODEC, c->args[1].i, c->args[2].i, c->args[3].i, c->args[4].i, csd, size) ? 1 : 0;
}

/* decode(long h, byte[] data, int len, long ptsUs, int flags): one access unit or packet, or codec-specific data */
/* setDrc(long h, int targetRefLevel, int encodedTargetLevel, int cut, int boost, int heavy, int effect): AAC's DRC keys,
   before configure; Integer.MIN_VALUE for one the format has not */
N(Media_setDrc)
{
    i32 v[6];
    int i;
    for (i = 0; i < 6; i++) v[i] = c->args[1 + i].i;
    mg_mcodec_set_drc(CODEC, v);
}

N(Media_decode)
{
    size_t n = 0;
    const u8 *d = array_bytes(c->args[1].l, &n);
    if (c->args[2].i >= 0 && (size_t)c->args[2].i < n) n = (size_t)c->args[2].i;
    mg_mcodec_decode(CODEC, d, d ? n : 0, c->args[3].j, c->args[4].i);
    /* -1: the codec has failed for good (an AAC decoder of libxaac's that could not be made again at a flush): MediaCodec's error state. */
    c->ret.i = mg_mcodec_failed(CODEC) ? -1 : 0;
}

static i64 *long_array(mg_jobj *a) { return a && a->u.arr.len >= 3 ? (i64 *)a->u.arr.data : NULL; }

/* nextFrame(long h, long[] info) -> a frame (0: none yet); info = { ptsUs, width, height } */
N(Media_nextFrame) { c->ret.j = (i64)(mg_addr)mg_mcodec_next_frame(CODEC, long_array(c->args[1].l)); }

static void *place_array(size_t bytes, void *arg)
{
    mg_jobj *a = mg_dvm_new_array("[B", (i32)bytes);
    *(mg_jobj **)arg = a;
    return a ? a->u.arr.data : NULL;
}

/* nextPcm(long h, long[] info) -> 16-bit PCM (null: none yet); info = { ptsUs, rate, channels } */
N(Media_nextPcm)
{
    mg_jobj *a = NULL;
    mg_mcodec *codec = CODEC;
    c->ret.l = codec && next_pcm(codec, long_array(c->args[1].l), place_array, &a) ? a : NULL;
}

/* The core's bitmap of an android.graphics.Bitmap: its field mNative. */
static i64 bitmap_of(mg_jobj *bitmap)
{
    mg_jvalue v;
    v.j = 0;
    if (!bitmap || !mg_dvm_get_field(bitmap, "mNative", &v)) mg_dvm_clear_pending();
    return v.j;
}

/* A decoder's frames put on the screen (renderFrame, showFrame) over 10 s, said while they come: a Java app's video frame rate. */
static volatile i32 g_shown_frames;
static u64 g_shown_since_ns;

static void shown_count(void)
{
    u64 now = mg_time_monotonic_ns();
    mg_atomic_add(&g_shown_frames, 1);
    if (!g_shown_since_ns) g_shown_since_ns = now;
    if (now - g_shown_since_ns >= 10000000000ull) {
        i32 n = mg_atomic_xchg(&g_shown_frames, 0);
        mg_info("media codec: 10 s: %d frames put on the screen, %.1f a second", n, n * 1e9 / (double)(now - g_shown_since_ns));
        g_shown_since_ns = now;
    }
}

/* renderFrame(long frame, Bitmap dst): the frame's picture into a Bitmap of its size */
N(Media_renderFrame)
{
    mg_java_gfx_bitmap b;
    i64 bm = bitmap_of(c->args[1].l);
    c->ret.j = 0;
    if (!bm || !mg_java_gfx_bitmap_info(bm, &b)) return;
    if (!mg_mcodec_render(mg_mcodec_frame_picture((mg_mframe *)(mg_addr)c->args[0].j), b.pixels, b.width, b.height, b.stride)) return;
    mg_java_gfx_bitmap_changed(bm);
    c->ret.j = 1;
    shown_count();
}

/* showFrame(long frame, int texture): a picture on the graphics processor made the newest frame of a TextureView's texture
   (SurfaceTexture.meglerGpuId), drawn from there: 1, for the view to draw; 2, shown already under the views, the view not to
   be drawn again; 0 where it is not on it or cannot be shown so (renderFrame then). */
N(Media_showFrame)
{
    c->ret.i = mg_mcodec_frame_show((mg_mframe *)(mg_addr)c->args[0].j, c->args[1].i);
    if (c->ret.i) shown_count();
}

/*
 * yuvFrame(long frame, ByteBuffer dst, int stride, int rows): a picture's bytes for an app that gave its codec no surface, as a phone's
 * decoders give them (COLOR_FormatYUV420SemiPlanar): `rows` rows of `stride` bytes of luma, then U and V in turn, half as many.
 */
N(Media_yuvFrame)
{
    const megler_codec_picture *p = mg_mcodec_frame_picture((mg_mframe *)(mg_addr)c->args[0].j);
    mg_jobj *b = c->args[1].l;
    const i32 stride = c->args[2].i, rows = c->args[3].i;
    mg_jvalue address, capacity;
    u8 *luma, *chroma;
    i32 y;
    c->ret.z = 0;
    address.j = 0;
    capacity.i = 0;
    if (!p || !b || !mg_dvm_get_field(b, "address", &address) || !mg_dvm_get_field(b, "capacity", &capacity)) {
        mg_dvm_clear_pending();
        return;
    }
    if (!address.j || stride < p->width || rows < p->height || (stride & 1) || (rows & 1) || (i64)capacity.i < (i64)stride * rows * 3 / 2) return;
    luma = (u8 *)(mg_addr)address.j;
    chroma = luma + (size_t)stride * (size_t)rows;
    if (p->format == MEGLER_CODEC_NV12) {
        const size_t pairs = (size_t)((p->width + 1) / 2) * 2;
        for (y = 0; y < p->height; y++) memcpy(luma + (size_t)y * (size_t)stride, p->data + (size_t)y * (size_t)p->stride, (size_t)p->width);
        for (y = 0; y < (p->height + 1) / 2; y++) memcpy(chroma + (size_t)y * (size_t)stride, p->chroma + (size_t)y * (size_t)p->chroma_stride, pairs);
    } else {
        mg_image_nv12(p->data, p->format == MEGLER_CODEC_BGRA, p->width, p->height, (size_t)p->stride, luma, chroma, stride);
    }
    c->ret.z = 1;
}

N(Media_freeFrame) { mg_mcodec_free_frame((mg_mframe *)(mg_addr)c->args[0].j); }
N(Media_flush) { mg_mcodec_flush(CODEC); }
N(Media_destroy) { mg_mcodec_destroy(CODEC); }
N(Media_size) { c->ret.i = mg_mcodec_size(CODEC); }

/*
 * Sound encoded (aacenc/mg_aacenc.h), for MediaCodec's encoder and MediaRecorder:
 *   encoderOpen(int rate, int channels, int bits, byte[] asc) -> long     the encoder (0: none for that); asc gets two bytes
 *   encoderUnit(long h, byte[] pcm, int offset, byte[] out) -> int        a frame of 1024 samples a channel, 16-bit in the processor's order: its access unit's bytes, 0 when it failed
 *   encoderClose(long h)
 */
static u8 *array_room(mg_jobj *a, size_t *n) { return (u8 *)array_bytes(a, n); }

N(Media_encoderOpen)
{
    size_t n = 0;
    u8 *asc = array_room(c->args[3].l, &n);
    c->ret.j = asc && n >= 2 ? (i64)(mg_addr)mg_aacenc_open(c->args[0].i, c->args[1].i, c->args[2].i, asc) : 0;
}

N(Media_encoderUnit)
{
    mg_aacenc *a = (mg_aacenc *)(mg_addr)c->args[0].j;
    size_t have = 0, room = 0;
    const u8 *pcm = array_bytes(c->args[1].l, &have);
    u8 *out = array_room(c->args[3].l, &room);
    const i32 at = c->args[2].i;
    i16 frame[2 * MG_AACENC_FRAMES];
    const size_t want = a ? (size_t)MG_AACENC_FRAMES * (size_t)mg_aacenc_channels(a) * sizeof(i16) : 0;
    c->ret.i = 0;
    if (!a || !pcm || !out || at < 0 || (size_t)at > have || have - (size_t)at < want || room < MG_AACENC_UNIT) return;
    memcpy(frame, pcm + at, want);
    c->ret.i = mg_aacenc_encode(a, frame, out);
}

N(Media_encoderClose) { mg_aacenc_close((mg_aacenc *)(mg_addr)c->args[0].j); }

static const mg_jhle k_media[] = {
    { "megler/MediaCodecNative", "supported", NULL, Media_supported },
    { "megler/MediaCodecNative", "limits", NULL, Media_limits },
    { "megler/MediaCodecNative", "create", NULL, Media_create },
    { "megler/MediaCodecNative", "configure", NULL, Media_configure },
    { "megler/MediaCodecNative", "setDrc", NULL, Media_setDrc },
    { "megler/MediaCodecNative", "decode", NULL, Media_decode },
    { "megler/MediaCodecNative", "nextFrame", NULL, Media_nextFrame },
    { "megler/MediaCodecNative", "nextPcm", NULL, Media_nextPcm },
    { "megler/MediaCodecNative", "renderFrame", NULL, Media_renderFrame },
    { "megler/MediaCodecNative", "showFrame", NULL, Media_showFrame },
    { "megler/MediaCodecNative", "yuvFrame", NULL, Media_yuvFrame },
    { "megler/MediaCodecNative", "freeFrame", NULL, Media_freeFrame },
    { "megler/MediaCodecNative", "flush", NULL, Media_flush },
    { "megler/MediaCodecNative", "destroy", NULL, Media_destroy },
    { "megler/MediaCodecNative", "size", NULL, Media_size },
    { "megler/MediaCodecNative", "encoderOpen", NULL, Media_encoderOpen },
    { "megler/MediaCodecNative", "encoderUnit", NULL, Media_encoderUnit },
    { "megler/MediaCodecNative", "encoderClose", NULL, Media_encoderClose },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_media_natives(void) { return k_media; }
