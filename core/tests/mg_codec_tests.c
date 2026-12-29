/* The decoders behind MediaCodec over real decoders: mg_codec_tests.h says what is checked. */
#include "mg_codec_tests.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../include/megler.h"
#include "../src/drivers/mg_java.h"
#include "../src/mg_base.h"
#include "../src/host/mg_host.h"
#include "../src/vpx/mg_vpx.h"
#include "../src/xaac/mg_xaac.h"
#include "mg_d3d_second.h"
#include "zlib.h"

static int g_checks, g_failed;
static mg_test_sink g_sink;
static void *g_sink_user;

static void say(const char *fmt, ...)
{
    char line[600];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof(line), fmt, ap);
    va_end(ap);
    if (g_sink) g_sink(line, g_sink_user);
    else {
        fputs(line, stdout);
        fputc('\n', stdout);
        fflush(stdout);
    }
}

#define CHECK(cond)                                                    \
    do {                                                               \
        g_checks++;                                                    \
        if (!(cond)) {                                                 \
            g_failed++;                                                \
            say("  FAIL %s:%d: %s", __FILE__, __LINE__, #cond);        \
        }                                                              \
    } while (0)

/* ----------------------------------------------------------------- the streams (tools/media-test-streams.py's form) */

typedef struct record {
    u32 flags, size;
    i64 time_us;
    const u8 *data;
} record;

typedef struct stream {
    u8 *file;
    char mime[33];
    i32 width, height, rate, channels;
    record *csd, *samples;
    int ncsd, nsamples;
} stream;

static bool stream_read(stream *s, const char *dir, const char *name)
{
    char *path = mg_sprintf("%s/%s", dir, name);
    size_t size = 0, at = 60;
    u32 i, count;
    memset(s, 0, sizeof(*s));
    s->file = mg_file_read_all(path, &size);
    free(path);
    if (!s->file || size < 60 || memcmp(s->file, "MGMEDIA1", 8)) return false;
    memcpy(s->mime, s->file + 8, 32);
    s->width = (i32)mg_rd32(s->file + 40);
    s->height = (i32)mg_rd32(s->file + 44);
    s->rate = (i32)mg_rd32(s->file + 48);
    s->channels = (i32)mg_rd32(s->file + 52);
    count = mg_rd32(s->file + 56);
    s->csd = (record *)mg_alloc(sizeof(record) * (count + 1));
    s->samples = (record *)mg_alloc(sizeof(record) * (count + 1));
    for (i = 0; i < count; i++) {
        record r;
        if (at + 16 > size) return false;
        r.flags = mg_rd32(s->file + at);
        r.size = mg_rd32(s->file + at + 4);
        memcpy(&r.time_us, s->file + at + 8, 8);
        r.data = s->file + at + 16;
        at += 16 + r.size;
        if (at > size) return false;
        if (r.flags & 2) s->csd[s->ncsd++] = r;
        else s->samples[s->nsamples++] = r;
    }
    return true;
}

static void stream_free(stream *s)
{
    free(s->file);
    free(s->csd);
    free(s->samples);
    memset(s, 0, sizeof(*s));
}

static int picture_number(i64 time_us) { return (int)((time_us * 30 + 500000) / 1000000); }

/* ------------------------------------------------------------------------------------------------------- pictures */

typedef struct pictures {
    int n, numbers[64];
    bool grey, sized;
    i32 width, height;
    /* From picture `split` on (when it is not 0), the pictures are another stream's, numbered from there, of that size. */
    int split;
    i32 split_width, split_height;
    int fed, first_after;              /* units fed so far, and how many there were when the first picture came out */
} pictures;

/* Every picture the codec has ready: its number, and whether its middle is the grey that number says, before and after renderFrame. */
static void take_pictures(mg_mcodec *c, const stream *s, pictures *out)
{
    i64 info[3];
    mg_mframe *f;
    while ((f = mg_mcodec_next_frame(c, info)) != NULL) {
        const megler_codec_picture *p = mg_mcodec_frame_picture(f);
        int number = picture_number(info[0]), second = out->split && number >= out->split, want = 16 + 8 * (second ? number - out->split : number), x, y;
        i32 w = second ? out->split_width : s->width, h = second ? out->split_height : s->height;
        long sum = 0;
        u8 *bgra;
        if (!p) {
            /* (A picture on the graphics processor that could not be read into memory.) */
            if (out->grey) say("  picture %d: not to be had in memory", number);
            out->grey = false;
            if (out->n < (int)MG_COUNT(out->numbers)) out->numbers[out->n] = number;
            out->n++;
            mg_mcodec_free_frame(f);
            continue;
        }
        bgra = (u8 *)mg_alloc((size_t)p->width * (size_t)p->height * 4);
        /* (The luma itself where the picture is NV12; one turned into colour by the host is checked by its colour alone.) */
        if (p->format == MEGLER_CODEC_NV12) {
            for (y = p->height / 2 - 8; y < p->height / 2 + 8; y++)
                for (x = p->width / 2 - 8; x < p->width / 2 + 8; x++) sum += p->data[(size_t)y * (size_t)p->stride + (size_t)x];
            if (labs(sum / 256 - want) > 4) {
                if (out->grey) say("  picture %d: its luma is %ld, not %d", number, sum / 256, want);
                out->grey = false;
            }
        }
        if (mg_mcodec_render(p, bgra, p->width, p->height, p->width * 4)) {
            const u8 *px = bgra + ((size_t)(p->height / 2) * (size_t)p->width + (size_t)(p->width / 2)) * 4;
            int rgb = (298 * (want - 16) + 128) >> 8;
            if (abs(px[0] - rgb) > 8 || abs(px[1] - rgb) > 8 || abs(px[2] - rgb) > 8 || px[3] != 255) {
                if (out->grey) say("  picture %d: drawn as %d, %d, %d, not %d", number, px[2], px[1], px[0], rgb);
                out->grey = false;
            }
        } else {
            out->grey = false;
        }
        free(bgra);
        if (p->width != w || p->height != h || info[1] != p->width || info[2] != p->height) {
            if (out->sized) say("  picture %d: %dx%d, not %dx%d", number, p->width, p->height, w, h);
            out->sized = false;
        }
        out->width = p->width;
        out->height = p->height;
        if (out->n < (int)MG_COUNT(out->numbers)) out->numbers[out->n] = number;
        out->n++;
        mg_mcodec_free_frame(f);
    }
}

static bool in_order(const pictures *p, int first, int count)
{
    int i;
    if (p->n != count) return false;
    for (i = 0; i < count; i++)
        if (p->numbers[i] != first + i) return false;
    return true;
}

static void say_numbers(const char *what, const pictures *p)
{
    char line[400];
    size_t k = 0;
    int i;
    line[0] = 0;
    for (i = 0; i < p->n && i < (int)MG_COUNT(p->numbers) && k + 8 < sizeof(line); i++) k += (size_t)snprintf(line + k, sizeof(line) - k, " %d", p->numbers[i]);
    say("  %s: %d pictures%s%s, %dx%d", what, p->n, p->n ? ":" : "", line, p->width, p->height);
}

enum { CSD, IN_FIRST_UNIT, CONFIG_BUFFER, LENGTH_PREFIXED };

/* A unit with its start codes turned into four-byte lengths, as MP4 has it. */
static u8 *length_prefixed(const u8 *d, size_t n, size_t *out_n)
{
    u8 *out = (u8 *)mg_alloc(n + 64);
    size_t i = 0, k = 0, start = (size_t)-1;
    while (i + 3 <= n) {
        if (!d[i] && !d[i + 1] && d[i + 2] == 1) {
            if (start != (size_t)-1) {
                size_t end = i, len;
                while (end > start && !d[end - 1]) end--;
                len = end - start;
                out[k++] = (u8)(len >> 24), out[k++] = (u8)(len >> 16), out[k++] = (u8)(len >> 8), out[k++] = (u8)len;
                memcpy(out + k, d + start, len);
                k += len;
            }
            i += 3;
            start = i;
        } else {
            i++;
        }
    }
    if (start != (size_t)-1) {
        size_t len = n - start;
        out[k++] = (u8)(len >> 24), out[k++] = (u8)(len >> 16), out[k++] = (u8)(len >> 8), out[k++] = (u8)len;
        memcpy(out + k, d + start, len);
        k += len;
    }
    *out_n = k;
    return out;
}

/* MP4's avcC record of an SPS and a PPS (each given with its four-byte start code). */
static size_t avcc(const record *sps, const record *pps, u8 *out)
{
    size_t k = 0, ns = sps->size - 4, np = pps->size - 4;
    out[k++] = 1;
    out[k++] = sps->data[5];
    out[k++] = sps->data[6];
    out[k++] = sps->data[7];
    out[k++] = 0xFF;
    out[k++] = 0xE1;
    out[k++] = (u8)(ns >> 8), out[k++] = (u8)ns;
    memcpy(out + k, sps->data + 4, ns);
    k += ns;
    out[k++] = 1;
    out[k++] = (u8)(np >> 8), out[k++] = (u8)np;
    memcpy(out + k, pps->data + 4, np);
    return k + np;
}

/* Samples from..to of the stream through a configured codec, the last with the end of the stream when `end`. */
static void feed_pictures(mg_mcodec *c, const stream *s, int from, int to, bool end, int form, pictures *out)
{
    int i;
    for (i = from; i < to; i++) {
        const record *r = &s->samples[i];
        i32 flags = end && i == to - 1 ? 4 : 0;
        if (form == IN_FIRST_UNIT && i == from) {
            size_t n = r->size;
            int k;
            u8 *unit, *at;
            for (k = 0; k < s->ncsd; k++) n += s->csd[k].size;
            unit = at = (u8 *)mg_alloc(n);
            for (k = 0; k < s->ncsd; k++) memcpy(at, s->csd[k].data, s->csd[k].size), at += s->csd[k].size;
            memcpy(at, r->data, r->size);
            mg_mcodec_decode(c, unit, n, r->time_us, flags);
            free(unit);
        } else if (form == LENGTH_PREFIXED) {
            size_t n;
            u8 *unit = length_prefixed(r->data, r->size, &n);
            mg_mcodec_decode(c, unit, n, r->time_us, flags);
            free(unit);
        } else {
            mg_mcodec_decode(c, r->data, r->size, r->time_us, flags);
        }
        out->fed++;
        take_pictures(c, s, out);
        if (out->n && !out->first_after) out->first_after = out->fed;
    }
}

static mg_mcodec *open_pictures(const stream *s, int form)
{
    const u8 *csd[3] = { NULL, NULL, NULL };
    size_t size[3] = { 0, 0, 0 };
    u8 record_bytes[600];
    mg_mcodec *c = mg_mcodec_create(s->mime);
    int k;
    if (!c) return NULL;
    if (form == CSD)
        for (k = 0; k < s->ncsd && k < 3; k++) csd[k] = s->csd[k].data, size[k] = s->csd[k].size;
    if (form == LENGTH_PREFIXED && s->ncsd == 2 && s->csd[0].size + s->csd[1].size < 500) {
        csd[0] = record_bytes;
        size[0] = avcc(&s->csd[0], &s->csd[1], record_bytes);
    }
    if (!mg_mcodec_configure(c, s->width, s->height, 0, 0, csd, size)) {
        mg_mcodec_destroy(c);
        return NULL;
    }
    if (form == CONFIG_BUFFER) {
        u8 both[600];
        size_t n = 0;
        for (k = 0; k < s->ncsd && n + s->csd[k].size <= sizeof(both); k++) memcpy(both + n, s->csd[k].data, s->csd[k].size), n += s->csd[k].size;
        mg_mcodec_decode(c, both, n, 0, 2);
    }
    return c;
}

static void test_pictures(const char *dir, const char *file, const char *name)
{
    static const char *const forms[] = { "the parameter sets as csd", "the parameter sets in the first unit", "the parameter sets in a codec-config buffer",
                                         "length-prefixed units, csd-0 the avcC record" };
    stream s;
    int form, idr = -1, i;
    if (!stream_read(&s, dir, file)) {
        g_checks++;
        g_failed++;
        say("  FAIL: %s/%s cannot be read", dir, file);
        return;
    }
    if (!mg_mcodec_supported(s.mime)) {
        say("%s: no decoder here (%s)", name, s.mime);
        stream_free(&s);
        return;
    }
    for (form = CSD; form <= LENGTH_PREFIXED; form++) {
        pictures p;
        mg_mcodec *c;
        if (form == LENGTH_PREFIXED && strcmp(s.mime, "video/avc")) continue;
        memset(&p, 0, sizeof(p));
        p.grey = p.sized = true;
        c = open_pictures(&s, form);
        say("%s, %s", name, forms[form]);
        CHECK(c != NULL);
        if (!c) continue;
        feed_pictures(c, &s, 0, s.nsamples, true, form, &p);
        say_numbers("in display order", &p);
        say("  (the first picture came out after %d units%s)", p.first_after, p.first_after == s.nsamples ? ", at the end of the stream" : "");
        CHECK(in_order(&p, 0, s.nsamples));
        CHECK(p.grey && p.sized);
        CHECK(mg_mcodec_size(c) == (s.width << 16 | s.height));
        mg_mcodec_destroy(c);
    }
    /* A flush after seven units, then from the IDR at picture 12: that and the eleven after it, and nothing from before the flush. */
    for (i = 0; i < s.nsamples; i++)
        if (picture_number(s.samples[i].time_us) == 12) idr = i;
    {
        pictures before, after;
        mg_mcodec *c = open_pictures(&s, CSD);
        memset(&before, 0, sizeof(before));
        memset(&after, 0, sizeof(after));
        before.grey = before.sized = after.grey = after.sized = true;
        say("%s, a flush after seven units, then from the IDR at 12", name);
        CHECK(c && idr > 7);
        if (c && idr > 7) {
            feed_pictures(c, &s, 0, 7, false, CSD, &before);
            mg_mcodec_flush(c);
            take_pictures(c, &s, &before);
            feed_pictures(c, &s, idr, s.nsamples, true, CSD, &after);
            say_numbers("before the flush", &before);
            say_numbers("after it", &after);
            CHECK(in_order(&after, 12, s.nsamples - idr));
            CHECK(after.grey && after.sized);
        }
        mg_mcodec_destroy(c);
    }
    stream_free(&s);
}

/*
 * A stream that changes its size, as adaptive streaming makes one: the 24 pictures of avc.mgau, then the parameter sets
 * of avc-small.mgau in a codec-config buffer and its 12 pictures at 96 x 64, their times going on from the first's. All
 * 36 come out in order, each at its own size.
 */
static void test_size_change(const char *dir)
{
    stream big, small;
    pictures p;
    mg_mcodec *c;
    u8 both[600];
    size_t n = 0;
    int i, k;
    if (!stream_read(&big, dir, "avc.mgau") || !stream_read(&small, dir, "avc-small.mgau")) {
        g_checks++;
        g_failed++;
        say("  FAIL: avc.mgau or avc-small.mgau in %s cannot be read", dir);
        return;
    }
    say("H.264 that changes its size from %dx%d to %dx%d", big.width, big.height, small.width, small.height);
    memset(&p, 0, sizeof(p));
    p.grey = p.sized = true;
    p.split = big.nsamples;
    p.split_width = small.width;
    p.split_height = small.height;
    c = open_pictures(&big, CSD);
    CHECK(c != NULL);
    if (c) {
        feed_pictures(c, &big, 0, big.nsamples, false, CSD, &p);
        for (k = 0; k < small.ncsd && n + small.csd[k].size <= sizeof(both); k++) memcpy(both + n, small.csd[k].data, small.csd[k].size), n += small.csd[k].size;
        mg_mcodec_decode(c, both, n, 0, 2);
        for (i = 0; i < small.nsamples; i++) {
            const record *r = &small.samples[i];
            mg_mcodec_decode(c, r->data, r->size, r->time_us + (i64)big.nsamples * 1000000 / 30, i == small.nsamples - 1 ? 4 : 0);
            take_pictures(c, &big, &p);
        }
        say_numbers("in display order", &p);
        CHECK(in_order(&p, 0, big.nsamples + small.nsamples));
        CHECK(p.grey && p.sized);
        CHECK(mg_mcodec_size(c) == (small.width << 16 | small.height));
        mg_mcodec_destroy(c);
    }
    stream_free(&big);
    stream_free(&small);
}

/* ---------------------------------------------------------------------------------------------------------- sound */

static size_t put_adts(u8 *out, const u8 *frame, size_t n)
{
    size_t len = n + 7;
    out[0] = 0xFF;
    out[1] = 0xF1;
    out[2] = (u8)(1 << 6 | 4 << 2);
    out[3] = (u8)(2 << 6 | (len >> 11));
    out[4] = (u8)(len >> 3);
    out[5] = (u8)((len & 7) << 5 | 0x1F);
    out[6] = 0xFC;
    memcpy(out + 7, frame, n);
    return len;
}

/*
 * The tone of the first channel's middle half (a decoder's start and end are its own business): its pitch from the first
 * and the last of its rising crossings of zero, each placed between its two samples, and its level from its squares.
 */
static void tone_of(const i16 *pcm, i64 frames, i64 channels, i64 rate, double *hz, double *rms)
{
    i64 from = frames / 4, to = frames * 3 / 4, f, crossings = 0;
    double sum = 0, first = -1, last = -1;
    *hz = *rms = 0;
    if (channels <= 0) return;
    for (f = from; f < to && f > 0; f++) {
        double a = pcm[(size_t)(f - 1) * (size_t)channels], b = pcm[(size_t)f * (size_t)channels];
        if (a < 0 && b >= 0) {
            last = (double)(f - 1) + a / (a - b);
            if (first < 0) first = last;
            crossings++;
        }
        sum += b * b;
    }
    if (crossings > 1 && rate > 0) {
        *hz = (double)(crossings - 1) * (double)rate / (last - first);
        *rms = sqrt(sum / (double)(to - from));
    }
}

/*
 * `rms_low`..`rms_high`: how loud the tone's middle half is to come out. `flush_at`: that many packets first, then a flush
 * and the whole stream from its start (0: none), as a player that seeks back or loops does.
 */
static void test_sound_flushed(const char *dir, const char *file, const char *name, bool adts, int per_packet, double rms_low, double rms_high,
                               int flush_at);

static void test_sound(const char *dir, const char *file, const char *name, bool adts, int per_packet, double rms_low, double rms_high)
{
    test_sound_flushed(dir, file, name, adts, per_packet, rms_low, rms_high, 0);
}

static void test_sound_flushed(const char *dir, const char *file, const char *name, bool adts, int per_packet, double rms_low, double rms_high,
                               int flush_at)
{
    stream s;
    mg_mcodec *c;
    const u8 *csd[3] = { NULL, NULL, NULL };
    size_t size[3] = { 0, 0, 0 }, have = 0, cap = 0;
    i16 *pcm = NULL;
    i64 info[3], rate = 0, channels = 0, last_time = -1;
    bool timed = true;
    int i, blocks = 0;
    if (!stream_read(&s, dir, file)) {
        g_checks++;
        g_failed++;
        say("  FAIL: %s/%s cannot be read", dir, file);
        return;
    }
    if (!mg_mcodec_supported(s.mime)) {
        say("%s: no decoder here (%s)", name, s.mime);
        stream_free(&s);
        return;
    }
    say("%s", name);
    c = mg_mcodec_create(s.mime);
    if (!adts && s.ncsd) csd[0] = s.csd[0].data, size[0] = s.csd[0].size;
    /* MP3 is configured with no rate or channels: its first frame says them. */
    CHECK(c && mg_mcodec_configure(c, 0, 0, per_packet == 1152 ? 0 : s.rate, per_packet == 1152 ? 0 : s.channels, csd, size));
    if (c && flush_at > 0) {
        u8 *pk;
        size_t bytes;
        for (i = 0; i < flush_at && i < s.nsamples; i++) {
            mg_mcodec_decode(c, s.samples[i].data, s.samples[i].size, s.samples[i].time_us, 0);
            while ((pk = mg_mcodec_next_pcm(c, info, &bytes)) != NULL) free(pk);
        }
        mg_mcodec_flush(c);
    }
    for (i = 0; c && i < s.nsamples; i++) {
        const record *r = &s.samples[i];
        u8 *pk;
        size_t bytes;
        u8 framed[2048];
        if (adts && r->size + 7 <= sizeof(framed)) mg_mcodec_decode(c, framed, put_adts(framed, r->data, r->size), r->time_us, i == s.nsamples - 1 ? 4 : 0);
        else mg_mcodec_decode(c, r->data, r->size, r->time_us, i == s.nsamples - 1 ? 4 : 0);
        while ((pk = mg_mcodec_next_pcm(c, info, &bytes)) != NULL) {
            if (have + bytes / 2 > cap) {
                cap = (have + bytes / 2) * 2;
                pcm = (i16 *)mg_realloc(pcm, cap * 2);
            }
            memcpy(pcm + have, pk, bytes);
            have += bytes / 2;
            free(pk);
            blocks++;
            rate = info[1];
            channels = info[2];
            if (info[0] < last_time) timed = false;
            last_time = info[0];
        }
    }
    {
        /* The left channel's tone. */
        i64 frames = channels > 0 ? (i64)(have / (size_t)channels) : 0;
        double rms = 0, hz = 0;
        tone_of(pcm, frames, channels, rate, &hz, &rms);
        say("  %d blocks, %lld frames (%d packets of %d), %lld Hz in %lld channels; a tone of %.1f Hz at %.0f RMS", blocks, (long long)frames, s.nsamples, per_packet,
            (long long)rate, (long long)channels, hz, rms);
        CHECK(frames >= (i64)(s.nsamples - 3) * per_packet && frames <= (i64)s.nsamples * per_packet);
        /* (In the stream's channels: a mono stream in one, as Android's decoders give it.) */
        CHECK(rate == 44100 && channels == (s.channels > 2 ? 2 : s.channels) && timed);
        /* (The stream's tone is half of full scale, made stereo by ffmpeg at 3 dB less in each channel: 8192 RMS; 11585 mono.) */
        CHECK(hz > 437 && hz < 443);
        CHECK(rms > rms_low && rms < rms_high);
    }
    free(pcm);
    mg_mcodec_destroy(c);
    stream_free(&s);
}

/*
 * Two decoders at once, as an app plays a film: pictures on one thread and sound on another, each decoder made, fed its
 * whole stream and closed, five times over, while the other does the same. Each run gives what it gives alone.
 */
typedef struct together {
    const char *dir;
    bool video;
    int good, runs;
} together;

static MG_HOSTCB void together_run(void *arg)
{
    together *t = (together *)arg;
    int run;
    for (run = 0; run < t->runs; run++) {
        stream s;
        mg_mcodec *c;
        if (!stream_read(&s, t->dir, t->video ? "avc.mgau" : "aac.mgau")) return;
        if (t->video) {
            pictures p;
            memset(&p, 0, sizeof(p));
            p.grey = p.sized = true;
            c = open_pictures(&s, CSD);
            if (c) {
                feed_pictures(c, &s, 0, s.nsamples, true, CSD, &p);
                if (in_order(&p, 0, s.nsamples) && p.grey && p.sized) t->good++;
                mg_mcodec_destroy(c);
            }
        } else {
            const u8 *csd[3] = { s.csd[0].data, NULL, NULL };
            size_t size[3] = { s.csd[0].size, 0, 0 }, frames = 0;
            int i;
            c = mg_mcodec_create(s.mime);
            if (c && mg_mcodec_configure(c, 0, 0, s.rate, s.channels, csd, size)) {
                for (i = 0; i < s.nsamples; i++) {
                    i64 info[3];
                    size_t bytes;
                    u8 *pcm;
                    mg_mcodec_decode(c, s.samples[i].data, s.samples[i].size, s.samples[i].time_us, i == s.nsamples - 1 ? 4 : 0);
                    while ((pcm = mg_mcodec_next_pcm(c, info, &bytes)) != NULL) {
                        frames += bytes / 4;
                        free(pcm);
                    }
                }
                if (frames == (size_t)s.nsamples * 1024) t->good++;
            }
            mg_mcodec_destroy(c);
        }
        stream_free(&s);
    }
}

static void test_together(const char *dir)
{
    together video = { dir, true, 0, 5 }, sound = { dir, false, 0, 5 };
    mg_thread *a, *b;
    say("H.264 and AAC decoded at once on two threads, five times each");
    a = mg_thread_start(together_run, &video, 1 << 20, "codec-video");
    b = mg_thread_start(together_run, &sound, 1 << 20, "codec-sound");
    CHECK(a && b);
    if (a) mg_thread_join(a);
    if (b) mg_thread_join(b);
    say("  %d and %d of 5 runs gave everything", video.good, sound.good);
    CHECK(video.good == 5 && sound.good == 5);
}

/* ----------------------------------------------------------------------------------- libxaac itself (xaac/mg_xaac.h) */

/* What a decoder of mg_xaac's gave for a stream: its PCM whole, its memory, and the blocks it allocated after its open. */
typedef struct xaac_run {
    i16 *pcm;
    size_t samples, cap;
    i64 frames, frames_after_flush;
    i32 rate, channels;
    u32 kb, drc_kb, drc_kb_after_flush;
    int blocks_opening, blocks_decoding, blocks_flushing;
} xaac_run;

static void xaac_keep(xaac_run *r, const i16 *pcm, size_t n)
{
    if (r->samples + n > r->cap) {
        r->cap = (r->samples + n) * 2;
        r->pcm = (i16 *)mg_realloc(r->pcm, r->cap * sizeof(i16));
    }
    memcpy(r->pcm + r->samples, pcm, n * sizeof(i16));
    r->samples += n;
}

/*
 * The stream's units through one decoder of mg_xaac's, its PCM kept; then, flushed (as a player seeks, or Facebook's
 * loops), the second half again. The DRC decoder's memory fitted to the stream or not, and what is tried first, as
 * mg_xaac_test_drc_fit says, from its open to its close.
 */
static bool xaac_decode(const stream *s, bool fit, u32 first, xaac_run *r)
{
    mg_xaac *x;
    int k, blocks;
    memset(r, 0, sizeof(*r));
    if (s->ncsd < 1) return false;
    mg_xaac_test_drc_fit(fit, first);
    blocks = mg_xaac_test_new_blocks();
    x = mg_xaac_open(s->csd[0].data, s->csd[0].size, NULL);
    r->blocks_opening = mg_xaac_test_new_blocks() - blocks;
    if (!x) {
        mg_xaac_test_drc_fit(true, 0);
        return false;
    }
    blocks = mg_xaac_test_new_blocks();
    for (k = 0; k < s->nsamples; k++) {
        i32 frames = 0;
        const i16 *pcm = mg_xaac_decode(x, s->samples[k].data, s->samples[k].size, &frames);
        if (pcm && frames > 0) {
            xaac_keep(r, pcm, (size_t)frames * (size_t)mg_xaac_channels(x));
            r->frames += frames;
        }
    }
    r->blocks_decoding = mg_xaac_test_new_blocks() - blocks;
    r->rate = mg_xaac_rate(x);
    r->channels = mg_xaac_channels(x);
    r->kb = mg_xaac_memory_kb(x);
    r->drc_kb = mg_xaac_drc_memory_kb(x);
    blocks = mg_xaac_test_new_blocks();
    mg_xaac_flush(x);
    for (k = s->nsamples / 2; k < s->nsamples; k++) {
        i32 frames = 0;
        const i16 *pcm = mg_xaac_decode(x, s->samples[k].data, s->samples[k].size, &frames);
        if (pcm && frames > 0) {
            xaac_keep(r, pcm, (size_t)frames * (size_t)mg_xaac_channels(x));
            r->frames_after_flush += frames;
        }
    }
    r->blocks_flushing = mg_xaac_test_new_blocks() - blocks;
    r->drc_kb_after_flush = mg_xaac_drc_memory_kb(x);
    mg_xaac_close(x);
    mg_xaac_test_drc_fit(true, 0);
    return true;
}

static bool xaac_same(const xaac_run *a, const xaac_run *b)
{
    return a->frames == b->frames && a->frames_after_flush == b->frames_after_flush && a->samples == b->samples &&
           (!a->samples || !memcmp(a->pcm, b->pcm, a->samples * sizeof(i16)));
}

/*
 * One stream through libxaac's decoder three times: its DRC decoder's memory fitted to the stream (mg_xaac.c,
 * config_drc), libxaac's own estimate of the most a stream needs (as before the fitting), and fitted after a first try
 * of 4 bytes, which is short (libxaac says so before it writes past it, and the estimate is taken, then fitted).
 * (The fitted decoder of the first stream with DRC tries 512 KB first, and is made again at what it used; one after it
 * tries what that one was fitted to, and fits at once.) The PCM
 * the same to the bit each time, before a flush and after it. With DRC: the fitted memory 4 MB under the estimate, and
 * a flush makes the DRC decoder again in the blocks it had. Without: no DRC decoder's memory, and none allocated at the
 * start (it was 17.9 MB allocated and given back, until bea2b321b).
 */
static void test_xaac_stream(const char *dir, const char *file, const char *name, bool drc, i32 channels, int per_unit, double rms_low,
                             double rms_high /* 0, 0: not a single tone */, bool narrowed /* made again once started (mg_xaac.c, narrow) */)
{
    stream s;
    xaac_run fitted, estimate, short_first, hinted;
    double hz = 0, rms = 0;
    if (!stream_read(&s, dir, file)) {
        say("%s: %s/%s could not be read", name, dir, file);
        CHECK(false);
        return;
    }
    say("%s (%s) through libxaac's decoder: its DRC decoder's memory fitted to the stream, as libxaac estimates the most, "
        "and fitted after a first try too small",
        name, file);
    CHECK(xaac_decode(&s, true, 0, &fitted));
    CHECK(xaac_decode(&s, false, 0, &estimate));
    CHECK(xaac_decode(&s, true, 4, &short_first));
    CHECK(xaac_decode(&s, true, 0, &hinted));
    say("  %lld frames, %lld after a flush, %d Hz, %d channels; the decoder %u KB, its DRC decoder %u KB (%u KB as libxaac "
        "estimates), %d blocks allocated decoding, %d at the flush",
        (long long)fitted.frames, (long long)fitted.frames_after_flush, (int)fitted.rate, (int)fitted.channels, (unsigned)fitted.kb,
        (unsigned)fitted.drc_kb, (unsigned)estimate.drc_kb, fitted.blocks_decoding, fitted.blocks_flushing);
    /*
     * A frame for each unit (libxaac's first is short; a stream whose PCE is in its frames starts at its second, and made
     * again for it, at its third), in the stream's channels: mono one, more than two mixed down to two.
     */
    CHECK(fitted.rate == 44100 && fitted.channels == channels);
    CHECK(fitted.frames >= (i64)(s.nsamples - 3) * per_unit && fitted.frames <= (i64)s.nsamples * per_unit);
    CHECK(fitted.frames_after_flush >= (i64)(s.nsamples - s.nsamples / 2 - 3) * per_unit &&
          fitted.frames_after_flush <= (i64)(s.nsamples - s.nsamples / 2) * per_unit);
    if (rms_high > 0) {
        /* (The tone of 440 Hz each stream has: in the first channel, before the flush.) */
        tone_of(fitted.pcm, fitted.frames, fitted.channels, fitted.rate, &hz, &rms);
        say("  a tone of %.1f Hz at %.0f RMS", hz, rms);
        CHECK(hz > 437 && hz < 443 && rms > rms_low && rms < rms_high);
    }
    CHECK(xaac_same(&fitted, &estimate));
    CHECK(xaac_same(&fitted, &short_first));
    CHECK(xaac_same(&fitted, &hinted));
    CHECK(fitted.drc_kb == short_first.drc_kb && fitted.drc_kb == fitted.drc_kb_after_flush);
    /* (Made again once started, a decoder may need blocks its spare ones were too small for.) */
    CHECK((narrowed || fitted.blocks_decoding == 0) && fitted.blocks_flushing == 0);
    if (drc) {
        /* (On ARM: the DRC decoder 4810 KB, 11379 as libxaac estimates; 17903 before 38ab9ea2c.) */
        CHECK(fitted.drc_kb > 0 && fitted.drc_kb + 4096 < estimate.drc_kb && fitted.drc_kb < 6144);
        /* A decoder after a fitted one tries what that was fitted to: it fits at once, its DRC decoder made once. */
        say("  blocks allocated at the open: %d fitted (the process's first), %d after it", fitted.blocks_opening, hinted.blocks_opening);
        CHECK(hinted.drc_kb == fitted.drc_kb && hinted.blocks_opening < fitted.blocks_opening);
    } else {
        CHECK(fitted.drc_kb == 0 && estimate.drc_kb == 0);
    }
    free(fitted.pcm);
    free(estimate.pcm);
    free(short_first.pcm);
    free(hinted.pcm);
    stream_free(&s);
}

int mg_codec_xaac_run(const char *streams, mg_test_sink sink, void *user, int *checks)
{
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    say("libxaac's decoder in the core (xaac/mg_xaac.h) on the streams in %s", streams);
    /*
     * The tones: 8192 RMS in each channel of the stereo ones, 11585 in the mono one (the same tone, not made stereo at 3 dB
     * less); xHE-AAC's as its MPEG-D DRC makes it, about 1960 (mg_codec_tests_run). Until 355198236 the mono stream came out
     * as stereo of half its frames (libxaac asked to mix down to stereo): 11666 frames for 23332, a sample a channel.
     */
    test_xaac_stream(streams, "xhe.mgau", "xHE-AAC (USAC), stereo, with MPEG-D DRC", true, 2, 2048, 1500, 2600, false);
    test_xaac_stream(streams, "aac.mgau", "AAC LC, stereo", false, 2, 1024, 6500, 10000, false);
    test_xaac_stream(streams, "aac-mono.mgau", "AAC LC, mono", false, 1, 1024, 9500, 14000, false);
    /* (And mono whose channels a PCE says: in its AudioSpecificConfig, as an MP4's, and in its frames, as ADTS's.) */
    test_xaac_stream(streams, "aac-mono-pce.mgau", "AAC LC, mono, its PCE in its AudioSpecificConfig", false, 1, 1024, 9500, 14000, false);
    test_xaac_stream(streams, "aac-mono-pce-adts.mgau", "AAC LC, mono, its PCE in its frames", false, 1, 1024, 9500, 14000, true);
    test_xaac_stream(streams, "aac51.mgau", "AAC LC, 5.1, mixed down to stereo", false, 2, 1024, 0, 0, false);
    *checks += g_checks;
    return g_failed;
}

/* ------------------------------------------------------------------------------------- libvpx itself (vpx/mg_vpx.h) */

/* A picture's CRC-32, its planes' rows one after another (I420), as ffmpeg says a frame's. */
static u32 picture_crc(const mg_vpx_picture *p)
{
    const int cw = (p->width + 1) / 2, ch = (p->height + 1) / 2;
    uLong c = crc32(0, NULL, 0);
    int y;
    for (y = 0; y < p->height; y++) c = crc32(c, p->y + (ptrdiff_t)y * p->y_stride, (uInt)p->width);
    for (y = 0; y < ch; y++) c = crc32(c, p->u + (ptrdiff_t)y * p->uv_stride, (uInt)cw);
    for (y = 0; y < ch; y++) c = crc32(c, p->v + (ptrdiff_t)y * p->uv_stride, (uInt)cw);
    return (u32)c;
}

/* Whether mg_vpx_nv12 gives the picture's planes, in rows longer than the picture, with nothing written past them. */
static bool nv12_right(const mg_vpx_picture *p)
{
    const i32 cw = (p->width + 1) / 2, ch = (p->height + 1) / 2, row = p->width + 37;
    u8 *y = (u8 *)malloc((size_t)row * (size_t)p->height), *uv = (u8 *)malloc((size_t)row * (size_t)ch);
    bool right = y && uv;
    i32 i, x;
    if (right) {
        memset(y, 0xA5, (size_t)row * (size_t)p->height);
        memset(uv, 0xA5, (size_t)row * (size_t)ch);
        mg_vpx_nv12(p, y, row, uv, row);
    }
    for (i = 0; right && i < p->height; i++) {
        right = !memcmp(y + (size_t)i * (size_t)row, p->y + (ptrdiff_t)i * p->y_stride, (size_t)p->width);
        for (x = p->width; right && x < row; x++) right = y[(size_t)i * (size_t)row + (size_t)x] == 0xA5;
    }
    for (i = 0; right && i < ch; i++) {
        const u8 *to = uv + (size_t)i * (size_t)row, *u = p->u + (ptrdiff_t)i * p->uv_stride, *v = p->v + (ptrdiff_t)i * p->uv_stride;
        for (x = 0; right && x < cw; x++) right = to[2 * x] == u[x] && to[2 * x + 1] == v[x];
        for (x = 2 * cw; right && x < row; x++) right = to[x] == 0xA5;
    }
    free(y);
    free(uv);
    return right;
}

/* Samples of `s` from `from` on through `v`: how many pictures were the wanted ones, to the bit. */
static int vpx_right(mg_vpx *v, const stream *s, int from, const u32 *want, int count, bool *nv12)
{
    int i, right = 0;
    for (i = from; i < s->nsamples && i < count; i++) {
        mg_vpx_picture p;
        bool shown = false;
        if (!mg_vpx_decode(v, s->samples[i].data, s->samples[i].size, &p, &shown)) {
            say("  sample %d: %s", i, mg_vpx_error(v));
            continue;
        }
        if (!shown || p.width != s->width || p.height != s->height) {
            say("  sample %d: %s %dx%d", i, shown ? "a picture of" : "no picture;", shown ? p.width : s->width, shown ? p.height : s->height);
            continue;
        }
        if (picture_crc(&p) == want[i]) right++;
        else if (right == i - from) say("  picture %d is not what ffmpeg's decoder has: %08x, not %08x", i, picture_crc(&p), want[i]);
        if (nv12 && !nv12_right(&p)) *nv12 = false;
    }
    return right;
}

/* A stream of vpx-crc.txt: every picture right to the bit, on one thread and on four, and again after samples that are damaged. */
static void test_vpx_stream(const char *dir, const char *file, const u32 *want, int count)
{
    stream s;
    int threads;
    if (!stream_read(&s, dir, file)) {
        CHECK(!"a stream of vpx-crc.txt can be read");
        return;
    }
    say("%s: %s, %dx%d, %d samples", file, s.mime, s.width, s.height, s.nsamples);
    CHECK(s.nsamples == count);
    for (threads = 1; threads <= 4; threads += 3) {
        mg_vpx *v = mg_vpx_open(!strcmp(s.mime, "video/x-vnd.on2.vp9"), threads);
        bool nv12 = true, shown = false;
        mg_vpx_picture p;
        int right;
        u8 *bad;
        CHECK(v != NULL);
        if (!v) break;
        right = vpx_right(v, &s, 0, want, count, &nv12);
        say("  on %d thread%s: %d of %d pictures as ffmpeg's decoder has them", threads, threads > 1 ? "s" : "", right, count);
        CHECK(right == count);
        CHECK(nv12);
        /* Nothing, a key frame cut short, and one with its middle changed: refused with a reason, or decoded to something; and all
           of the stream right again from its key frame on. */
        CHECK(!mg_vpx_decode(v, s.samples[0].data, 0, &p, &shown) && !shown && mg_vpx_error(v)[0]);
        CHECK(!mg_vpx_decode(v, s.samples[0].data, 5, &p, &shown) && !shown && mg_vpx_error(v)[0]);
        say("  a key frame of 5 bytes: %s", mg_vpx_error(v));
        bad = (u8 *)mg_alloc(s.samples[0].size);
        memcpy(bad, s.samples[0].data, s.samples[0].size);
        memset(bad + s.samples[0].size / 2, 0xFF, s.samples[0].size / 4);
        mg_vpx_decode(v, bad, s.samples[0].size, &p, &shown);
        mg_vpx_decode(v, s.samples[1].data, s.samples[1].size / 2, &p, &shown);
        free(bad);
        right = vpx_right(v, &s, 0, want, count, NULL);
        CHECK(right == count);
        mg_vpx_close(v);
    }
    stream_free(&s);
}

static MEGLER_CB bool none_supported(void *user, int kind) { (void)user, (void)kind; return false; }
static MEGLER_CB void *none_opened(void *user, int kind, const megler_codec_format *format) { (void)user, (void)kind, (void)format; return NULL; }

int mg_codec_vpx_run(const char *streams, mg_test_sink sink, void *user, int *checks)
{
    megler_codec_host none;
    char *path = mg_sprintf("%s/vpx-crc.txt", streams), *text, *line, *next;
    size_t size = 0;
    int files = 0;
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    say("libvpx's decoders in the core (vpx/mg_vpx.h, %s) on the streams in %s", mg_vpx_version(), streams);
    text = (char *)mg_file_read_all(path, &size);
    free(path);
    CHECK(text != NULL);
    for (line = text; text && line < text + size; line = next) {
        u32 want[64];
        int count = 0;
        char *word, *end = (char *)memchr(line, '\n', (size_t)(text + size - line));
        if (!end) break;
        *end = 0;
        next = end + 1;
        word = strchr(line, ' ');
        if (!word) continue;
        *word++ = 0;
        while (*word && count < (int)MG_COUNT(want)) {
            want[count++] = (u32)strtoul(word, &word, 16);
            while (*word == ' ' || *word == '\r') word++;
        }
        test_vpx_stream(streams, line, want, count);
        files++;
    }
    free(text);
    CHECK(files == 3);
    /*
     * And through the core's MediaCodec where the shell has no decoder of them: their pictures from libvpx, in memory. They are
     * listed all the same, as AAC is, and H.264 is not; the size said is what every phone Megler runs on decodes.
     */
    memset(&none, 0, sizeof(none));
    none.supports = none_supported;
    none.open = none_opened;
    mg_java_media_set_host(&none);
    {
        megler_codec_limits l;
        CHECK(mg_mcodec_supported("video/x-vnd.on2.vp9") && mg_mcodec_supported("video/x-vnd.on2.vp8") && !mg_mcodec_supported("video/avc"));
        mg_mcodec_limits("video/x-vnd.on2.vp9", &l);
        CHECK(l.max_width == 1920 && l.max_height == 1088 && l.max_rate == 30 && !l.hardware);
    }
    test_pictures(streams, "vp9.mgau", "VP9, by libvpx in the core");
    test_pictures(streams, "vp8.mgau", "VP8, by libvpx in the core");
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}

/* ---------------------------------------------------------------------------------------------------------- speed */

static void speed_of(const char *dir, const char *file)
{
    stream s;
    mg_mcodec *c;
    u8 *bgra;
    i64 info[3], last = -1;
    u64 start, render_ns = 0, total_ns;
    int i, pictures = 0, first_after = 0;
    bool ordered = true;
    i32 w = 0, h = 0;
    char *path = mg_sprintf("%s/%s", dir, file);
    mg_stat st;
    bool there = mg_path_stat(path, &st, NULL);
    free(path);
    if (!there) {
        say("%s: not there (tools/media-test-streams.py --speed makes it)", file);
        return;
    }
    if (!stream_read(&s, dir, file)) {
        g_checks++;
        g_failed++;
        say("  FAIL: %s/%s cannot be read", dir, file);
        return;
    }
    if (!mg_mcodec_supported(s.mime)) {
        say("%s: no decoder here (%s)", file, s.mime);
        stream_free(&s);
        return;
    }
    c = open_pictures(&s, CSD);
    CHECK(c != NULL);
    bgra = (u8 *)mg_alloc((size_t)s.width * (size_t)s.height * 4);
    start = mg_time_monotonic_ns();
    for (i = 0; c && i < s.nsamples; i++) {
        mg_mframe *f;
        mg_mcodec_decode(c, s.samples[i].data, s.samples[i].size, s.samples[i].time_us, i == s.nsamples - 1 ? 4 : 0);
        while ((f = mg_mcodec_next_frame(c, info)) != NULL) {
            u64 t = mg_time_monotonic_ns();
            const megler_codec_picture *p = mg_mcodec_frame_picture(f);
            if (p && p->width <= s.width && p->height <= s.height) mg_mcodec_render(p, bgra, p->width, p->height, p->width * 4);
            render_ns += mg_time_monotonic_ns() - t;
            if (info[0] <= last) ordered = false;
            last = info[0];
            w = (i32)info[1];
            h = (i32)info[2];
            if (!pictures++) first_after = i + 1;
            mg_mcodec_free_frame(f);
        }
    }
    total_ns = mg_time_monotonic_ns() - start;
    if (pictures) {
        double decode_ms = (double)(total_ns - render_ns) / 1e6 / pictures, render_ms = (double)render_ns / 1e6 / pictures;
        say("%s: %d pictures of %dx%d (the first after %d units): %.2f ms a picture to decode, %.2f ms to turn into a bitmap; %.0f pictures a second in all",
            file, pictures, w, h, first_after, decode_ms, render_ms, pictures / ((double)total_ns / 1e9));
    } else {
        say("%s: no picture came out", file);
    }
    CHECK(pictures == s.nsamples && ordered && w == s.width && h == s.height);
    free(bgra);
    mg_mcodec_destroy(c);
    stream_free(&s);
}

/* renderFrame alone, with no decoder at work beside it: a picture of 1920 x 1080 in NV12 into a bitmap, the best of ten. */
static void speed_of_render(void)
{
    enum { W = 1920, H = 1080 };
    u8 *nv12 = (u8 *)mg_alloc((size_t)W * H * 3 / 2), *bgra = (u8 *)mg_alloc((size_t)W * H * 4);
    megler_codec_picture p;
    u64 best = (u64)-1;
    u32 seed = 1;
    size_t i;
    int run;
    for (i = 0; i < (size_t)W * H * 3 / 2; i++) {
        seed = seed * 1103515245u + 12345u;
        nv12[i] = (u8)(seed >> 16);
    }
    memset(&p, 0, sizeof(p));
    p.format = MEGLER_CODEC_NV12;
    p.width = W;
    p.height = H;
    p.data = nv12;
    p.chroma = nv12 + (size_t)W * H;
    p.stride = p.chroma_stride = W;
    for (run = 0; run < 10; run++) {
        u64 t = mg_time_monotonic_ns();
        mg_mcodec_render(&p, bgra, W, H, W * 4);
        t = mg_time_monotonic_ns() - t;
        if (t < best) best = t;
    }
    say("renderFrame alone: a picture of %dx%d in NV12 into a bitmap in %.2f ms (the best of ten)", W, H, (double)best / 1e6);
    free(nv12);
    free(bgra);
}

int mg_codec_speed_run(const char *streams, const struct megler_codec_host *host, mg_test_sink sink, void *user, int *checks)
{
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    mg_java_media_set_host(host);
    say("how fast the decoders behind MediaCodec are (the streams in %s)", streams);
    speed_of_render();
    speed_of(streams, "speed-avc-720p.mgau");
    speed_of(streams, "speed-avc-1080p.mgau");
    speed_of(streams, "speed-hevc-1080p.mgau");
    speed_of(streams, "speed-vp9-720p.mgau");
    speed_of(streams, "speed-vp9-1080p.mgau");
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}

/* ----------------------------------------------------------------- pictures encoded */

typedef struct units {
    u8 *bytes[64];
    size_t size[64];
    i64 time_us[64];
    bool key[64];
    int n;
} units;

/* Picture `n` of a film: a slope of light that wanders, a bright square on its way over it, and colours that change from top to bottom. */
static void enc_picture(u8 *nv12, int w, int h, int n)
{
    int x, y;
    const int sx = (n * 7) % (w - w / 8), sy = (n * 3) % (h - h / 8);
    for (y = 0; y < h; y++)
        for (x = 0; x < w; x++) nv12[y * w + x] = (u8)(x >= sx && x < sx + w / 8 && y >= sy && y < sy + h / 8 ? 220 : 40 + ((x + 2 * n) % w) * 120 / w + y * 40 / h);
    for (y = 0; y < h / 2; y++)
        for (x = 0; x < w / 2; x++) {
            nv12[w * h + y * w + 2 * x] = (u8)(90 + y * 70 / (h / 2));
            nv12[w * h + y * w + 2 * x + 1] = (u8)(160 - x * 60 / (w / 2));
        }
}

/* How near `b` is to `a`, in decibels: 10 log10(255^2 / the mean square of what they differ by). */
static double enc_near(const u8 *a, int as, const u8 *b, int bs, int w, int h)
{
    double sum = 0;
    int x, y;
    for (y = 0; y < h; y++)
        for (x = 0; x < w; x++) {
            const double d = (double)a[y * as + x] - b[y * bs + x];
            sum += d * d;
        }
    sum /= (double)w * h;
    return sum <= 0 ? 99 : 10 * log10(255.0 * 255.0 / sum);
}

static void enc_pulls(const megler_codec_host *host, void *e, units *all)
{
    megler_codec_unit u;
    memset(&u, 0, sizeof(u));
    while (all->n < (int)MG_COUNT(all->bytes) && host->encode_pull(host->user, e, &u)) {
        all->bytes[all->n] = (u8 *)mg_alloc(u.size ? u.size : 1);
        memcpy(all->bytes[all->n], u.data, u.size);
        all->size[all->n] = u.size;
        all->time_us[all->n] = u.time_us;
        all->key[all->n] = u.key;
        all->n++;
    }
}

/* The first NAL unit's type, and whether one of the type `want` is there. */
static int enc_nal(const u8 *b, size_t n, bool h264, int want, bool *has)
{
    int first = -1;
    size_t i;
    *has = false;
    for (i = 0; i + 3 < n; i++) {
        int type;
        if (b[i] || b[i + 1] || b[i + 2] != 1) continue;
        type = h264 ? b[i + 3] & 31 : b[i + 3] >> 1 & 63;
        if (first < 0) first = type;
        if (type == want) *has = true;
        i += 2;
    }
    return first;
}

static void test_encoded(const megler_codec_host *host, int kind, int w, int h)
{
    enum { PICTURES = 40, EVERY = 15, ASKED = 20 };
    const bool h264 = kind == MEGLER_CODEC_H264;
    megler_codec_want want;
    megler_codec_format format;
    megler_codec_picture p;
    units all;
    u8 *film = (u8 *)mg_alloc((size_t)w * h * 3 / 2);
    void *e, *d;
    int i, keys = 0, since = 0, longest = 0, seen = 0, fed = 0;
    size_t bytes = 0;
    double worst = 99, sum = 0, worst_colour = 99;
    u64 t;
    memset(&all, 0, sizeof(all));
    memset(&want, 0, sizeof(want));
    want.width = w;
    want.height = h;
    want.rate = 30;
    want.bits = w * h * 4;
    want.key_every = EVERY;
    want.matrix = h >= 720 ? MEGLER_CODEC_BT709 : MEGLER_CODEC_BT601;
    e = host->encode_open(host->user, kind, &want);
    CHECK(e != NULL);
    if (!e) {
        free(film);
        return;
    }
    t = mg_time_monotonic_ns();
    for (i = 0; i < PICTURES; i++) {
        enc_picture(film, w, h, i);
        memset(&p, 0, sizeof(p));
        p.format = MEGLER_CODEC_NV12;
        p.width = w;
        p.height = h;
        p.data = film;
        p.stride = w;
        p.chroma = film + (size_t)w * h;
        p.chroma_stride = w;
        p.matrix = want.matrix;
        p.time_us = (i64)i * 1000000 / 30;
        if (!host->encode(host->user, e, &p, i == ASKED)) break;
        fed++;
        enc_pulls(host, e, &all);
    }
    host->encode_end(host->user, e);
    enc_pulls(host, e, &all);
    t = mg_time_monotonic_ns() - t;
    host->encode_close(host->user, e);
    CHECK(fed == PICTURES);
    CHECK(all.n == PICTURES);
    for (i = 0; i < all.n; i++) {
        bool slice, sets;
        CHECK(all.time_us[i] == (i64)i * 1000000 / 30);
        enc_nal(all.bytes[i], all.size[i], h264, h264 ? 5 : 19, &slice);
        enc_nal(all.bytes[i], all.size[i], h264, h264 ? 7 : 32, &sets);
        bytes += all.size[i];
        if (all.key[i]) {
            keys++;
            since = 0;
            CHECK(sets && (slice || !h264));
        } else if (++since > longest) longest = since;
    }
    CHECK(all.n && all.key[0]);
    CHECK(all.n <= ASKED || all.key[ASKED]);
    CHECK(keys >= PICTURES / EVERY && longest < EVERY + 1);
    /* (A film as plain as this takes fewer bits than it may.) */
    CHECK(bytes * 8 < (size_t)want.bits * PICTURES / 30 * 2);
    memset(&format, 0, sizeof(format));
    format.width = w;
    format.height = h;
    d = host->open(host->user, kind, &format);
    CHECK(d != NULL);
    for (i = 0; d && i <= all.n; i++) {
        void *picture;
        if (i < all.n) CHECK(host->push(host->user, d, all.bytes[i], all.size[i], all.time_us[i]));
        else host->drain(host->user, d);
        while ((picture = host->pull_picture(host->user, d, &p)) != NULL) {
            if (p.format == MEGLER_CODEC_NV12 && p.width == w && p.height == h) {
                double near;
                enc_picture(film, w, h, seen);
                near = enc_near(film, w, p.data, p.stride, w, h);
                sum += near;
                if (near < worst) worst = near;
                near = enc_near(film + (size_t)w * h, w, p.chroma, p.chroma_stride, w, h / 2);
                if (near < worst_colour) worst_colour = near;
                CHECK(p.time_us == (i64)seen * 1000000 / 30);
            } else CHECK(p.format == MEGLER_CODEC_NV12 && p.width == w && p.height == h);
            seen++;
            host->release_picture(host->user, picture);
        }
    }
    if (d) host->close(host->user, d);
    CHECK(seen == PICTURES);
    CHECK(worst > 28 && worst_colour > 30);
    say("  %s, %dx%d: %d pictures in %.1f ms each, %d kbit a second of %d asked, %d of them stand alone; decoded again %.1f dB near on the whole, %.1f at the worst, colour %.1f", h264 ? "H.264" : "H.265", w, h, all.n,
        (double)t / 1e6 / PICTURES, (int)(bytes * 8 * 30 / PICTURES / 1000), want.bits / 1000, keys, seen ? sum / seen : 0.0, worst, worst_colour);
    for (i = 0; i < all.n; i++) free(all.bytes[i]);
    free(film);
}

/*
 * Encoders made, given a few pictures and closed, one after the other, some of them in the middle of their work: a chip's encoder works on threads of its own, and NVIDIA's ended the
 * whole program as they were closed (PictureEncoder.cpp, close). MG_ENCODERS=<n> in the environment: so many, to look for it.
 */
static void test_encoders_closed(const struct megler_codec_host *host, int kind)
{
    const char *asked = getenv("MG_ENCODERS");
    const int turns = asked ? atoi(asked) : 12, w = 320, h = 240;
    u8 *film = (u8 *)malloc((size_t)w * h * 3 / 2);
    int turn, made = 0, units = 0;
    u64 t = mg_time_monotonic_ns();
    for (turn = 0; film && turn < turns; turn++) {
        megler_codec_want want;
        megler_codec_picture p;
        megler_codec_unit unit;
        int i;
        void *e;
        memset(&want, 0, sizeof(want));
        want.width = w, want.height = h, want.rate = 30, want.bits = w * h * 4, want.key_every = 15, want.matrix = MEGLER_CODEC_BT601;
        e = host->encode_open(host->user, kind, &want);
        CHECK(e != NULL);
        if (!e) break;
        made++;
        for (i = 0; i < 1 + turn % 5; i++) {
            enc_picture(film, w, h, i);
            memset(&p, 0, sizeof(p));
            p.format = MEGLER_CODEC_NV12, p.width = w, p.height = h, p.data = film, p.stride = w, p.chroma = film + (size_t)w * h, p.chroma_stride = w, p.matrix = want.matrix;
            p.time_us = (i64)i * 1000000 / 30;
            CHECK(host->encode(host->user, e, &p, false));
        }
        if (turn % 3) host->encode_end(host->user, e);
        while (host->encode_pull(host->user, e, &unit)) units++;
        host->encode_close(host->user, e);
    }
    say("  %d encoders of %s made and closed, %d units of them, %.0f ms each", made, kind == MEGLER_CODEC_H264 ? "H.264" : "H.265", units, made ? (double)(mg_time_monotonic_ns() - t) / 1e6 / made : 0.0);
    free(film);
}

int mg_codec_encode_run(const struct megler_codec_host *host, bool there, mg_test_sink sink, void *user, int *checks)
{
    static const int sizes[][2] = { { 320, 240 }, { 480, 854 }, { 1280, 720 } };
    int kind;
    size_t i;
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    say("pictures encoded, and decoded again");
    for (kind = MEGLER_CODEC_H264; kind <= MEGLER_CODEC_H265; kind++) {
        megler_codec_limits l;
        memset(&l, 0, sizeof(l));
        if (!host->encode_limits || !host->encode_limits(host->user, kind, &l)) {
            say("  no encoder of %s here", kind == MEGLER_CODEC_H264 ? "H.264" : "H.265");
            CHECK(!there || kind != MEGLER_CODEC_H264);
            continue;
        }
        CHECK(l.max_width >= 1280 && l.max_height >= 720 && l.max_rate >= 30);
        for (i = 0; i < MG_COUNT(sizes); i++) test_encoded(host, kind, sizes[i][0], sizes[i][1]);
        test_encoders_closed(host, kind);
    }
    *checks += g_checks;
    return g_failed;
}

int mg_codec_tests_h265_run(const char *streams, const struct megler_codec_host *host, const char *how, mg_test_sink sink, void *user, int *checks)
{
    char name[200];
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    mg_java_media_set_host(host);
    snprintf(name, sizeof(name), "H.265, %s", how);
    test_pictures(streams, "hevc.mgau", name);
    snprintf(name, sizeof(name), "H.265 Main 10, %s", how);
    test_pictures(streams, "hevc10.mgau", name);
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}

/*
 * Pictures decoded on the graphics processor: `file` through a host whose pictures stay there (MEGLER_CODEC_GPU), each
 * shown as the newest frame of a texture of the gfx host's (show_picture) and drawn by a canvas on the graphics processor
 * (draw_texture), as a TextureView draws a video's, copied there into a texture of another device's (copy_picture), as an
 * image reader's app has it, and read into memory too (read_picture): the middle is the grey the picture's number says all
 * three ways. 24 pictures, in order, every one of them on the graphics processor.
 */
static bool gpu_pictures(const char *streams, const char *file, const struct megler_gfx_host *gfx)
{
    enum { SIDE = 64, ID = 7 };
    stream s;
    mg_mcodec *c;
    u32 *px = (u32 *)mg_alloc(SIDE * SIDE * 4);
    void *cv;
    int i, shown = 0, read = 0, gpu = 0, total = 0, last = -1, copied = 0;
    bool ordered = true;
    mg_d3d_second *second = NULL;
    i64 info[3];
    say("pictures on the graphics processor, shown from there and read back (%s)", file);
    if (!stream_read(&s, streams, file)) {
        CHECK(!"the stream can be read");
        free(px);
        return false;
    }
    cv = gfx->canvas_new(gfx->user, px, SIDE, SIDE, SIDE * 4);
    c = open_pictures(&s, CSD);
    CHECK(c != NULL && cv != NULL);
    for (i = 0; c && cv && i < s.nsamples; i++) {
        mg_mframe *f;
        mg_mcodec_decode(c, s.samples[i].data, s.samples[i].size, s.samples[i].time_us, i == s.nsamples - 1 ? 4 : 0);
        while ((f = mg_mcodec_next_frame(c, info)) != NULL) {
            int number = picture_number(info[0]), want = (298 * (16 + 8 * number - 16) + 128) >> 8;
            const megler_codec_picture *p;
            total++;
            if (number <= last) ordered = false;
            last = number;
            if (mg_mcodec_frame_on_gpu(f)) {
                if (!gpu++) CHECK((second = mg_d3d_second_open((int)info[1], (int)info[2])) != NULL);
                if (second && mg_mcodec_frame_copy(f, mg_d3d_second_handle(second))) {
                    const u32 mid = mg_d3d_second_middle(second);
                    if (abs((int)(mid & 255) - want) <= 8 && abs((int)(mid >> 8 & 255) - want) <= 8 && abs((int)(mid >> 16 & 255) - want) <= 8) copied++;
                    else say("  picture %d copied for another device: %08x, not %d", number, mid, want);
                }
                if (mg_mcodec_frame_show(f, ID)) {
                    u32 mid;
                    int r, g, b;
                    gfx->draw_color(gfx->user, cv, 0xFF000000u, MEGLER_GFX_BLEND_SRC);
                    gfx->draw_texture(gfx->user, cv, ID, 0, 0, SIDE, SIDE, 255);
                    gfx->flush(gfx->user, cv);
                    mid = px[(SIDE / 2) * SIDE + SIDE / 2];
                    b = (int)(mid & 255), g = (int)(mid >> 8 & 255), r = (int)(mid >> 16 & 255);
                    if (abs(r - want) <= 8 && abs(g - want) <= 8 && abs(b - want) <= 8) shown++;
                    else if (shown >= 0) {
                        say("  picture %d shown from the graphics processor: %d, %d, %d, not %d", number, r, g, b, want);
                        shown = -1000;
                    }
                }
            }
            p = mg_mcodec_frame_picture(f);
            if (p && p->format != MEGLER_CODEC_NV12) {
                u32 mid;
                memcpy(&mid, p->data + (size_t)(p->height / 2) * (size_t)p->stride + (size_t)(p->width / 2) * 4, 4);
                if (abs((int)(mid & 255) - want) <= 8 && abs((int)(mid >> 8 & 255) - want) <= 8 && abs((int)(mid >> 16 & 255) - want) <= 8) read++;
                else if (read >= 0) {
                    say("  picture %d read back: %d, %d, %d, not %d", number, (int)(mid >> 16 & 255), (int)(mid >> 8 & 255), (int)(mid & 255), want);
                    read = -1000;
                }
            }
            mg_mcodec_free_frame(f);
        }
    }
    say("  %d pictures, %d of them on the graphics processor, %d shown from there as they should be, %d read back as they should be, %d copied for another device so", total, gpu,
        shown, read, copied);
    if (!gpu) {
        say("  (this host's pictures are not on the graphics processor: nothing more to check)");
    } else {
        CHECK(total == s.nsamples && ordered);
        CHECK(gpu == total);
        CHECK(shown == total);
        CHECK(read == total);
        CHECK(copied == total);
    }
    mg_d3d_second_close(second);
    if (c) mg_mcodec_destroy(c);
    if (cv) gfx->canvas_free(gfx->user, cv);
    gfx->texture_frame(gfx->user, ID, NULL, 0, 0);
    stream_free(&s);
    free(px);
    return gpu > 0;
}

/*
 * The pictures an app's own decoder draws in memory (put_planes): YV12 ones of four colours, a quarter of the picture each,
 * their rows longer than the picture, shown as the newest frame of a texture of the gfx host's and drawn from there by a
 * canvas: three of one size, the colours moved on by one each time, and one of another size. Every quarter has its colour, and
 * the upper left corner all of its (where an Adreno 530's driver left blocks out of the copies to a decoder's texture).
 * Then the window is gone. `taken`: libvpx's pictures were carried to the graphics processor here, and so these must be.
 */
static void gpu_planes(const struct megler_gfx_host *gfx, bool taken)
{
    enum { SIDE = 64, ID = 9 };
    static const u8 yuv[4][3] = { { 81, 90, 240 }, { 145, 54, 34 }, { 41, 240, 110 }, { 235, 128, 128 } }; /* BT.601's red, green, blue and white */
    static const u32 rgb[4] = { 0xFF0000u, 0x00FF00u, 0x0000FFu, 0xFFFFFFu };
    static const int sizes[4][2] = { { 576, 1024 }, { 576, 1024 }, { 576, 1024 }, { 798, 576 } };
    u32 *px = (u32 *)mg_alloc(SIDE * SIDE * 4);
    void *cv = gfx->canvas_new(gfx->user, px, SIDE, SIDE, SIDE * 4), *keep = NULL;
    int n, right = 0, shown = 0, whole = 0;
    say("the pictures an app's own decoder draws in memory, shown from the graphics processor");
    CHECK(cv != NULL);
    for (n = 0; cv && n < 4; n++) {
        const int w = sizes[n][0], h = sizes[n][1], ys = ((w + 15) & ~15) + 32, cs = ((w / 2 + 15) & ~15) + 16;
        u8 *y = (u8 *)mg_alloc((size_t)ys * (size_t)h), *u = (u8 *)mg_alloc((size_t)cs * (size_t)(h / 2)), *v = (u8 *)mg_alloc((size_t)cs * (size_t)(h / 2));
        megler_codec_planes p;
        int row, x, q, s;
        memset(y, 16, (size_t)ys * (size_t)h);
        memset(u, 0, (size_t)cs * (size_t)(h / 2));
        memset(v, 255, (size_t)cs * (size_t)(h / 2));
        for (row = 0; row < h; row++)
            for (x = 0; x < w; x++) y[row * ys + x] = yuv[((row >= h / 2) * 2 + (x >= w / 2) + n) & 3][0];
        for (row = 0; row < h / 2; row++)
            for (x = 0; x < w / 2; x++) {
                const u8 *of = yuv[((row >= h / 4) * 2 + (x >= w / 4) + n) & 3];
                u[row * cs + x] = of[1];
                v[row * cs + x] = of[2];
            }
        memset(&p, 0, sizeof(p));
        p.width = w, p.height = h;
        p.y = y, p.u = u, p.v = v;
        p.y_stride = ys, p.uv_stride = cs;
        p.matrix = MEGLER_CODEC_BT601;
        s = mg_mcodec_planes_show(&keep, &p, ID);
        /* (Copied before it came back: what the app draws next is not the picture shown.) */
        memset(y, 16, (size_t)ys * (size_t)h);
        free(y), free(u), free(v);
        if (!s) continue;
        shown++;
        gfx->draw_color(gfx->user, cv, 0xFF000000u, MEGLER_GFX_BLEND_SRC);
        gfx->draw_texture(gfx->user, cv, ID, 0, 0, SIDE, SIDE, 255);
        gfx->flush(gfx->user, cv);
        for (q = 0; q < 4; q++) {
            const u32 want = rgb[(q + n) & 3], have = px[(SIDE / 4 + (q >> 1) * SIDE / 2) * SIDE + SIDE / 4 + (q & 1) * SIDE / 2];
            int k, off = 0;
            for (k = 0; k < 24; k += 8)
                if (abs((int)(have >> k & 255) - (int)(want >> k & 255)) > 12) off++;
            if (off) say("  picture %d of %dx%d, quarter %d: %08x, not %06x", n, w, h, q, have, want);
            else right++;
        }
        /* Each of its points one of the canvas': the corner of 64 by 64. */
        gfx->draw_texture(gfx->user, cv, ID, 0, 0, (float)w, (float)h, 255);
        gfx->flush(gfx->user, cv);
        for (q = x = 0; q < SIDE * SIDE; q++) {
            int k, off = 0;
            for (k = 0; k < 24; k += 8)
                if (abs((int)(px[q] >> k & 255) - (int)(rgb[n & 3] >> k & 255)) > 12) off++;
            if (off && !x++) say("  picture %d of %dx%d: %08x at %d,%d of its corner, not %06x", n, w, h, px[q], q % SIDE, q / SIDE, rgb[n & 3]);
        }
        if (!x) whole++;
    }
    if (!taken && !shown) {
        say("  (this host's pictures are not carried to the graphics processor: nothing more to check)");
    } else {
        say("  %d of 4 pictures taken, %d of their 16 quarters in their colours, %d of their corners whole", shown, right, whole);
        CHECK(shown == 4);
        CHECK(right == 16);
        CHECK(whole == 4);
        CHECK(keep != NULL);
    }
    mg_mcodec_planes_show(&keep, NULL, 0);
    CHECK(keep == NULL);
    if (cv) gfx->canvas_free(gfx->user, cv);
    gfx->texture_frame(gfx->user, ID, NULL, 0, 0);
    free(px);
}

/* H.264's, which the graphics processor decodes, and VP9's and VP8's, which libvpx does and the shell carries there; and an app's own. */
int mg_codec_gpu_run(const char *streams, const struct megler_codec_host *host, const struct megler_gfx_host *gfx, mg_test_sink sink, void *user,
                     int *checks)
{
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    mg_java_media_set_host(host);
    gpu_pictures(streams, "avc.mgau", gfx);
    gpu_pictures(streams, "vp9.mgau", gfx);
    gpu_planes(gfx, gpu_pictures(streams, "vp8.mgau", gfx));
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}

/* avc.mgau decoded whole by `c` (end of stream at its last unit), each picture shown as texture ID by `cv` and read back: how
   many came, were on the graphics processor, were shown and read back as they should be, and whether they came in order. */
static void gpu_decode(const stream *s, mg_mcodec *c, const struct megler_gfx_host *gfx, void *cv, int side, u32 *px, int counts[4], bool *ordered)
{
    enum { ID = 7 };
    int i, last = -1;
    i64 info[3];
    memset(counts, 0, 4 * sizeof(int));
    *ordered = true;
    for (i = 0; c && cv && i < s->nsamples; i++) {
        mg_mframe *f;
        mg_mcodec_decode(c, s->samples[i].data, s->samples[i].size, s->samples[i].time_us, i == s->nsamples - 1 ? 4 : 0);
        while ((f = mg_mcodec_next_frame(c, info)) != NULL) {
            int number = picture_number(info[0]), want = (298 * (16 + 8 * number - 16) + 128) >> 8;
            const megler_codec_picture *p;
            counts[0]++;
            if (number <= last) *ordered = false;
            last = number;
            if (mg_mcodec_frame_on_gpu(f)) {
                counts[1]++;
                if (mg_mcodec_frame_show(f, ID)) {
                    u32 mid;
                    gfx->draw_color(gfx->user, cv, 0xFF000000u, MEGLER_GFX_BLEND_SRC);
                    gfx->draw_texture(gfx->user, cv, ID, 0, 0, (float)side, (float)side, 255);
                    gfx->flush(gfx->user, cv);
                    mid = px[(side / 2) * side + side / 2];
                    if (abs((int)(mid >> 16 & 255) - want) <= 8 && abs((int)(mid >> 8 & 255) - want) <= 8 && abs((int)(mid & 255) - want) <= 8) counts[2]++;
                }
            }
            p = mg_mcodec_frame_picture(f);
            if (p && p->format != MEGLER_CODEC_NV12) {
                u32 mid;
                memcpy(&mid, p->data + (size_t)(p->height / 2) * (size_t)p->stride + (size_t)(p->width / 2) * 4, 4);
                if (abs((int)(mid & 255) - want) <= 8 && abs((int)(mid >> 8 & 255) - want) <= 8 && abs((int)(mid >> 16 & 255) - want) <= 8) counts[3]++;
            }
            mg_mcodec_free_frame(f);
        }
    }
    gfx->texture_frame(gfx->user, ID, NULL, 0, 0);
}

int mg_codec_gpu_lost_run(const char *streams, const struct megler_codec_host *host, const struct megler_gfx_host *gfx, void (*lose)(void), mg_test_sink sink,
                          void *user, int *checks)
{
    enum { SIDE = 64 };
    static const char *const ways[4] = { "before the loss", "the device lost after a flush: moved at its next sample",
                                         "the device lost before a flush: moved at the flush", "a decoder opened after the losses" };
    stream s;
    mg_mcodec *c, *d = NULL;
    u32 *px = (u32 *)mg_alloc(SIDE * SIDE * 4);
    void *cv;
    int way, counts[4];
    bool ordered;
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    mg_java_media_set_host(host);
    say("pictures decoded on the graphics processor, its device lost and made again between the decodes (avc.mgau)");
    if (!stream_read(&s, streams, "avc.mgau")) {
        CHECK(!"avc.mgau can be read");
        mg_java_media_set_host(NULL);
        free(px);
        *checks += g_checks;
        return g_failed;
    }
    cv = gfx->canvas_new(gfx->user, px, SIDE, SIDE, SIDE * 4);
    c = open_pictures(&s, CSD);
    CHECK(c != NULL && cv != NULL);
    for (way = 0; c && cv && way < 4; way++) {
        if (way == 1) {
            mg_mcodec_flush(c);
            lose();
            /* (The next call of a canvas makes the new device.) */
            gfx->draw_color(gfx->user, cv, 0xFF000000u, MEGLER_GFX_BLEND_SRC);
        } else if (way == 2) {
            lose();
            gfx->draw_color(gfx->user, cv, 0xFF000000u, MEGLER_GFX_BLEND_SRC);
            mg_mcodec_flush(c);
        } else if (way == 3) {
            d = open_pictures(&s, CSD);
            CHECK(d != NULL);
        }
        gpu_decode(&s, way == 3 ? d : c, gfx, cv, SIDE, px, counts, &ordered);
        say("  %s: %d pictures, %d on the graphics processor, %d shown from there and %d read back as they should be%s", ways[way], counts[0], counts[1],
            counts[2], counts[3], ordered ? "" : ", NOT in order");
        if (!way && !counts[1]) {
            say("  (this host's pictures are not on the graphics processor: nothing more to check)");
            break;
        }
        CHECK(counts[0] == s.nsamples && ordered);
        CHECK(counts[1] == counts[0]);
        CHECK(counts[2] == counts[0]);
        CHECK(counts[3] == counts[0]);
    }
    if (d) mg_mcodec_destroy(d);
    if (c) mg_mcodec_destroy(c);
    if (cv) gfx->canvas_free(gfx->user, cv);
    stream_free(&s);
    free(px);
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}

int mg_codec_tests_run(const char *streams, const struct megler_codec_host *host, mg_test_sink sink, void *user, int *checks)
{
    g_checks = g_failed = 0;
    g_sink = sink;
    g_sink_user = user;
    mg_java_media_set_host(host);
    say("the decoders behind MediaCodec, over real ones (the streams in %s)", streams);
    CHECK(mg_mcodec_supported("video/avc") && mg_mcodec_supported("audio/mp4a-latm") && mg_mcodec_supported("audio/mpeg"));
    test_pictures(streams, "avc.mgau", "H.264");
    test_size_change(streams);
    test_pictures(streams, "hevc.mgau", "H.265");
    test_pictures(streams, "hevc10.mgau", "H.265 Main 10");
    test_pictures(streams, "vp9.mgau", "VP9");
    test_pictures(streams, "vp8.mgau", "VP8");
    test_sound(streams, "aac.mgau", "AAC with its AudioSpecificConfig", false, 1024, 6500, 10000);
    test_sound(streams, "aac.mgau", "AAC with ADTS headers and nothing else", true, 1024, 6500, 10000);
    test_sound(streams, "aac-mono.mgau", "AAC, mono", false, 1024, 9500, 14000);
    test_sound(streams, "mp3.mgau", "MP3, configured without its rate or channels", false, 1152, 6500, 10000);
    /*
     * xHE-AAC, which Windows' decoder does not decode: libxaac's in the core (xaac/mg_xaac.h), whatever the host. Frames of
     * 2048 (a 1024-sample core with 2:1 eSBR). The same 8192-RMS tone, with the stream's MPEG-D DRC applied as Android's
     * defaults ask (loudness normalized to -16 dB, "limited playback range"): about 1960 RMS, as libxaac's own test decoder
     * gives with -target_loudness:-16 -effect:3; 8100 would be the tone without its DRC.
     */
    test_sound(streams, "xhe.mgau", "xHE-AAC (USAC) with MPEG-D DRC, by libxaac", false, 2048, 1500, 2600);
    /* (And again after a flush halfway: until 0.1.0.875 every unit after one failed, and the sound went on as silence.) */
    test_sound_flushed(streams, "xhe.mgau", "xHE-AAC after a flush halfway", false, 2048, 1500, 2600, 11);
    test_together(streams);
    mg_java_media_set_host(NULL);
    *checks += g_checks;
    return g_failed;
}
