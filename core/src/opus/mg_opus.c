#include "mg_opus.h"

#include "../mg_core.h"
#include "../../third_party/opus/opus_multistream.h"

enum { RATE = 48000, MOST = 5760 };      /* a packet lasts 120 ms at the most */

struct mg_opus {
    OpusMSDecoder *dec;
    i32 in, out;                         /* channels: the stream's, and what is given */
    i32 delay, preroll, skip;            /* frames: left out at the start, after a seek, and still to be now */
    i16 *pcm;
};

static bool starts(const u8 *d, size_t n, const char *magic) { return d && n >= 8 && !memcmp(d, magic, 8); }
bool mg_opus_is_head(const u8 *d, size_t n) { return starts(d, n, "OpusHead") || starts(d, n, "AOPUSHDR"); }

static u64 le64(const u8 *d)
{
    u64 v = 0;
    int i;
    for (i = 7; i >= 0; i--) v = v << 8 | d[i];
    return v;
}

static i32 frames_of(const u8 *d, size_t n, i32 otherwise)
{
    u64 ns;
    if (!d || n < 8) return otherwise;
    ns = le64(d);
    return ns > 10000000000ull ? otherwise : (i32)((ns * RATE + 500000000ull) / 1000000000ull);
}

mg_opus *mg_opus_open(const u8 *const csd[3], const size_t csd_size[3], i32 channels)
{
    const u8 *head = csd[0], *delay = csd[1], *roll = csd[2];
    size_t n = head ? csd_size[0] : 0, nd = delay ? csd_size[1] : 0, nr = roll ? csd_size[2] : 0;
    u8 map[255];
    int streams = 1, coupled, error = 0, i, gain = 0, before = 0;
    mg_opus *o;
    if (starts(head, n, "AOPUSHDR")) {
        /* Each: eight letters, its size in eight bytes, itself. */
        const u8 *at = head, *end = head + n;
        head = NULL, n = 0;
        while (end - at >= 16) {
            const u64 size = le64(at + 8);
            if (size > (u64)(end - at - 16)) break;
            if (!memcmp(at, "AOPUSHDR", 8)) head = at + 16, n = (size_t)size;
            else if (!memcmp(at, "AOPUSDLY", 8)) delay = at + 16, nd = (size_t)size;
            else if (!memcmp(at, "AOPUSPRL", 8)) roll = at + 16, nr = (size_t)size;
            at += 16 + size;
        }
    }
    if (channels < 1 || channels > 2) channels = 2;
    coupled = channels - 1;
    map[0] = 0, map[1] = 1;
    if (starts(head, n, "OpusHead") && n >= 19) {
        channels = head[9];
        before = head[10] | head[11] << 8;
        gain = (i16)(head[16] | head[17] << 8);
        if (head[18] == 0) coupled = channels - 1;
        else if (channels && n >= 21u + (size_t)channels) {
            streams = head[19];
            coupled = head[20];
            for (i = 0; i < channels; i++) map[i] = head[21 + i];
        } else channels = 0;
        if (channels < 1 || channels > 8 || (head[18] == 0 && channels > 2)) {
            mg_warn("media codec: an Opus stream of %d channels, by the mapping %d, is not one libopus is asked for here", head[9], head[18]);
            return NULL;
        }
    }
    o = (mg_opus *)mg_alloc(sizeof(*o));
    o->dec = opus_multistream_decoder_create(RATE, channels, streams, coupled, map, &error);
    if (!o->dec) {
        mg_warn("media codec: libopus takes no stream of %d channels in %d streams, %d of them of two: %s", channels, streams, coupled, opus_strerror(error));
        free(o);
        return NULL;
    }
    if (gain) opus_multistream_decoder_ctl(o->dec, OPUS_SET_GAIN(gain));
    o->in = channels;
    o->out = channels > 2 ? 2 : channels;
    o->delay = o->skip = frames_of(delay, nd, before);
    o->preroll = frames_of(roll, nr, RATE * 80 / 1000);
    o->pcm = (i16 *)mg_alloc(sizeof(i16) * MOST * (size_t)channels);
    return o;
}

/* Vorbis' order of channels: which of them goes to the left and to the right, of 256. */
static void to_two(i16 *s, int frames, int channels)
{
    enum { ALL = 256, SOME = 181 };
    static const i16 k[6][8][2] = {
        { { ALL, 0 }, { SOME, SOME }, { 0, ALL } },
        { { ALL, 0 }, { 0, ALL }, { SOME, 0 }, { 0, SOME } },
        { { ALL, 0 }, { SOME, SOME }, { 0, ALL }, { SOME, 0 }, { 0, SOME } },
        { { ALL, 0 }, { SOME, SOME }, { 0, ALL }, { SOME, 0 }, { 0, SOME }, { SOME, SOME } },
        { { ALL, 0 }, { SOME, SOME }, { 0, ALL }, { SOME, 0 }, { 0, SOME }, { ALL / 2, ALL / 2 }, { SOME, SOME } },
        { { ALL, 0 }, { SOME, SOME }, { 0, ALL }, { SOME, 0 }, { 0, SOME }, { SOME, 0 }, { 0, SOME }, { SOME, SOME } },
    };
    const i16(*w)[2] = k[channels - 3];
    i32 all = 0;
    int f, c;
    for (c = 0; c < channels; c++) all += w[c][0];
    for (f = 0; f < frames; f++) {
        i32 l = 0, r = 0;
        for (c = 0; c < channels; c++) {
            const i32 v = s[f * channels + c];
            l += v * w[c][0];
            r += v * w[c][1];
        }
        s[2 * f] = (i16)(l / all);
        s[2 * f + 1] = (i16)(r / all);
    }
}

const i16 *mg_opus_decode(mg_opus *o, const u8 *d, size_t n, i64 time_us, i32 *frames)
{
    int got = n > 0 && n < 0x7FFFFFFF ? opus_multistream_decode(o->dec, d, (opus_int32)n, o->pcm, MOST, 0) : OPUS_BAD_ARG;
    i32 left;
    *frames = 0;
    if (got <= 0) return NULL;
    if (o->in > 2) to_two(o->pcm, got, o->in);
    if (time_us == 0) o->skip = o->delay;
    left = o->skip < got ? o->skip : got;
    o->skip -= left;
    *frames = got - left;
    return o->pcm + left * o->out;
}

i32 mg_opus_channels(const mg_opus *o) { return o->out; }

void mg_opus_flush(mg_opus *o)
{
    if (!o) return;
    opus_multistream_decoder_ctl(o->dec, OPUS_RESET_STATE);
    o->skip = o->preroll;
}

void mg_opus_close(mg_opus *o)
{
    if (!o) return;
    opus_multistream_decoder_destroy(o->dec);
    free(o->pcm);
    free(o);
}
