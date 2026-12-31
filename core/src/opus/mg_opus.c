/*
 * libopus' decoder behind mg_opus.h, with what is left out of the sound counted as Android's C2SoftOpusDec counts it, and
 * the head read as its OpusHeader.cpp reads it.
 */
#include "mg_opus.h"

/* (The library's functions are the core's own: mg_opus_config.h.) */
#define OPUS_EXPORT
#include "../../third_party/opus/opus.h"
#include "../../third_party/opus/opus_multistream.h"

#define MOST_CHANNELS 8
#define MOST_FRAMES 5760 /* 120 ms, the longest packet there is */
#define HEAD_LEAST 19

struct mg_opus {
    OpusMSDecoder *dec;
    i16 *pcm;                          /* MOST_FRAMES of the channels */
    i32 channels;
    i32 skip, preroll;                 /* csd-1 and csd-2, in frames: left out at the beginning, and after a seek */
    i32 left_out;                      /* how many frames are still to be left out */
    int heads;                         /* of the three buffers of codec-specific data, how many have come */
    bool by_buffer;                    /* they come in buffers, not with the format */
    bool any;                          /* a packet has come */
    bool started;                      /* and one since the last flush, whose time was `last_us` */
    i64 last_us;
    i32 last_frames;                   /* the newest good packet's length, for one that is broken */
};

static int g_fail_alloc;

void mg_opus_test_fail_alloc(int n) { g_fail_alloc = n; }

static void *try_alloc(size_t n) { return g_fail_alloc > 0 && --g_fail_alloc == 0 ? NULL : mg_try_alloc(n); }

const char *mg_opus_version(void) { return opus_get_version_string(); }

i32 mg_opus_channels(const mg_opus *o) { return o ? o->channels : 0; }

/* Frames of 48000 Hz in so many nanoseconds, 8 bytes with the lowest first; -1 for what is no such time (over ten seconds). */
static i32 frames_of(const u8 *d, size_t n)
{
    u64 ns = 0;
    int i;
    if (n != 8) return -1;
    for (i = 7; i >= 0; i--) ns = ns << 8 | d[i];
    return ns > 10000000000ull ? -1 : (i32)(ns * MG_OPUS_RATE / 1000000000ull);
}

/* A decoder for these channels and streams in place of the one there is, which stays where this one cannot be had. */
static bool make(mg_opus *o, i32 channels, int streams, int coupled, const u8 *map, int gain)
{
    const opus_int32 size = opus_multistream_decoder_get_size(streams, coupled);
    OpusMSDecoder *dec = size > 0 ? (OpusMSDecoder *)try_alloc((size_t)size) : NULL;
    i16 *pcm = dec ? (i16 *)try_alloc((size_t)MOST_FRAMES * (size_t)channels * sizeof(i16)) : NULL;
    int e = OPUS_ALLOC_FAIL;
    if (pcm) e = opus_multistream_decoder_init(dec, MG_OPUS_RATE, channels, streams, coupled, map);
    if (pcm && e == OPUS_OK) e = opus_multistream_decoder_ctl(dec, OPUS_SET_GAIN(gain));
    if (!pcm || e != OPUS_OK) {
        mg_warn("opus: no decoder for %d channels in %d streams: %s", channels, streams, opus_strerror(e));
        free(dec);
        free(pcm);
        return false;
    }
    free(o->dec);
    free(o->pcm);
    o->dec = dec;
    o->pcm = pcm;
    o->channels = channels;
    return true;
}

/* An OpusHead (RFC 7845, 5.1; the numbers' lowest byte first), and the decoder it asks for. */
static bool head(mg_opus *o, const u8 *d, size_t n)
{
    u8 map[MOST_CHANNELS] = { 0, 1 };
    int channels, streams, coupled, i;
    if (n < HEAD_LEAST || memcmp(d, "OpusHead", 8)) return false;
    channels = d[9];
    streams = 1;
    coupled = channels == 2;
    if (channels < 1 || channels > MOST_CHANNELS || (!d[18] && channels > 2)) return false;
    if (d[18]) {
        /* (More than one stream, each of one channel or two: which of theirs each channel is.) */
        if (n < (size_t)(21 + channels)) return false;
        streams = d[19];
        coupled = d[20];
        if (streams < 1 || coupled > streams || streams + coupled > MOST_CHANNELS) return false;
        for (i = 0; i < channels; i++) map[i] = d[21 + i];
    }
    if (!make(o, channels, streams, coupled, map, (i16)(d[16] | d[17] << 8))) return false;
    /* (What csd-1 says goes before it; and 80 ms is what RFC 7845 has before a place that is gone to.) */
    o->skip = o->left_out = d[10] | d[11] << 8;
    o->preroll = MG_OPUS_RATE * 80 / 1000;
    o->heads = 1;
    return true;
}

static void left_out(mg_opus *o, int which, const u8 *d, size_t n)
{
    const i32 frames = frames_of(d, n);
    if (frames < 0) return;
    if (which == 1) o->skip = o->left_out = frames;
    else o->preroll = frames;
}

/*
 * The three in one, as Android's own encoder writes its csd-0: each behind a marker of 8 bytes and its length in 8 more.
 * False where there is no head among them.
 */
static bool unified(mg_opus *o, const u8 *d, size_t n)
{
    const u8 *part[3] = { NULL, NULL, NULL };
    static const char *const marks[3] = { "AOPUSHDR", "AOPUSDLY", "AOPUSPRL" };
    size_t size[3] = { 0, 0, 0 }, at = 0;
    int i;
    while (at + 16 <= n) {
        const u32 length = (u32)d[at + 8] | (u32)d[at + 9] << 8;
        for (i = 0; i < 3 && memcmp(d + at, marks[i], 8); i++) {}
        if (i == 3) {
            at++;
            continue;
        }
        if (length > n - at - 16) break;
        part[i] = d + at + 16;
        size[i] = length;
        at += 16 + (size_t)length;
    }
    if (!part[0] || !head(o, part[0], size[0])) return false;
    for (i = 1; i < 3; i++)
        if (part[i]) left_out(o, i, part[i], size[i]);
    o->heads = 3;
    return true;
}

static bool is_head(const u8 *d, size_t n) { return n >= 8 && (!memcmp(d, "OpusHead", 8) || !memcmp(d, "AOPUS", 5)); }

static bool any_head(mg_opus *o, const u8 *d, size_t n) { return d[0] == 'A' ? unified(o, d, n) : head(o, d, n); }

mg_opus *mg_opus_open(const u8 *const csd[3], const size_t csd_size[3], i32 channels)
{
    static const u8 plain[2] = { 0, 1 };
    mg_opus *o = (mg_opus *)try_alloc(sizeof(*o));
    int i;
    if (!o) return NULL;
    if (csd[0] && csd_size[0]) {
        if (!is_head(csd[0], csd_size[0]) || !any_head(o, csd[0], csd_size[0])) {
            mg_warn("opus: %u bytes of codec-specific data that are no head of an Opus stream a decoder can be made for", (unsigned)csd_size[0]);
            mg_opus_close(o);
            return NULL;
        }
        for (i = 1; i < 3; i++)
            if (csd[i] && csd_size[i]) left_out(o, i, csd[i], csd_size[i]);
        o->heads = 3;
        return o;
    }
    if (channels != 1) channels = 2;
    if (!make(o, channels, 1, channels == 2, plain, 0)) {
        mg_opus_close(o);
        return NULL;
    }
    o->by_buffer = true;
    return o;
}

bool mg_opus_config(mg_opus *o, const u8 *d, size_t n, bool flagged)
{
    if (!o || !n) return flagged;
    if (!o->by_buffer || o->any || o->heads >= 3) return flagged || (!o->any && is_head(d, n));
    if (o->heads == 0) {
        if (!is_head(d, n)) return flagged;
        if (!any_head(o, d, n)) mg_warn("opus: %u bytes of codec-specific data that are no head of an Opus stream a decoder can be made for", (unsigned)n);
        return true;
    }
    /* (An app that does not say what its buffers are gives these two after the head all the same: Android counts them.) */
    if (!flagged && frames_of(d, n) < 0) return false;
    left_out(o, o->heads, d, n);
    o->heads++;
    return true;
}

const i16 *mg_opus_decode(mg_opus *o, const u8 *packet, size_t n, i64 time_us, i32 *frames, bool *good)
{
    int got, lasts;
    i32 from;
    *frames = 0;
    *good = true;
    if (!o || !o->dec || !n) return NULL;
    /*
     * A packet of time 0 is the stream's first, whether or not there was a seek to it, and what is left out before it is
     * the beginning's. (Android begins to count anew at each packet of time 0. Here at the first of several: where more is
     * left out than a packet has, the next ones are of time 0 too, and an app that gives every packet the time 0 is heard.)
     */
    if (time_us == 0 && (!o->started || o->last_us != 0)) o->left_out = o->skip;
    o->any = o->started = true;
    o->last_us = time_us;
    /* (How long it is, by its first bytes: libopus takes stack of the thread's for as many frames as it is told there is room for.) */
    lasts = n > 0x7FFFFFFF ? OPUS_INVALID_PACKET : opus_packet_get_nb_samples(packet, (opus_int32)n, MG_OPUS_RATE);
    got = lasts > 0 && lasts <= MOST_FRAMES ? opus_multistream_decode(o->dec, packet, (opus_int32)n, o->pcm, lasts, 0) : OPUS_INVALID_PACKET;
    if (got > 0) {
        o->last_frames = got;
    } else {
        *good = false;
        got = opus_multistream_decode(o->dec, NULL, 0, o->pcm, o->last_frames ? o->last_frames : MG_OPUS_RATE / 50, 0);
        if (got <= 0) return NULL;
    }
    from = o->left_out < got ? o->left_out : got;
    o->left_out -= from;
    *frames = got - from;
    return *frames ? o->pcm + (size_t)from * (size_t)o->channels : NULL;
}

void mg_opus_flush(mg_opus *o)
{
    if (!o || !o->dec) return;
    (void)opus_multistream_decoder_ctl(o->dec, OPUS_RESET_STATE);
    /* (Nothing decoded yet: a player that seeks to where it begins before it has begun hears its beginning.) */
    o->left_out = o->any ? o->preroll : o->skip;
    o->started = false;
}

void mg_opus_close(mg_opus *o)
{
    if (!o) return;
    free(o->dec);
    free(o->pcm);
    free(o);
}
