#include "mg_audio.h"
#include "mg_audio_fx.h"
#include "mg_audio_stretch.h"

#include "../mg_core.h"
#include "../bionic/mg_bionic.h"
#include "../host/mg_host.h"
#include "../run/mg_run.h"

/* NEON where the compiler has it, as in mg_java_gfx.c and mg_java_camera.c. */
#if (MG_ARCH_ARM32 && defined(_MSC_VER)) || (defined(__GNUC__) && (defined(__ARM_NEON) || defined(__ARM_NEON__)))
#define MG_AUDIO_NEON 1
#include <arm_neon.h>
#else
#define MG_AUDIO_NEON 0
#endif

const char *megler_data_dir(void);

#define MAX_QUEUE 64

typedef struct queued {
    const u8 *data;
    u32 frames;
} queued;

struct mg_voice {
    int rate, channels, bits;
    bool is_float, playing, dead;
    u32 frame_bytes;
    queued queue[MAX_QUEUE];
    u32 head, count;
    u32 max_queue;                     /* buffers that may wait at once (mg_voice_set_queue_max), at most MAX_QUEUE */
    u32 pos;                           /* frame within the buffer being played */
    u32 frac;                          /* 16.16 fraction between that frame and the next */
    u32 step;                          /* source frames per output frame, 16.16 */
    float pitch;                       /* mg_voice_set_speed: in `step` already */
    float speed;                       /* and how fast its frames go by, the pitch in it */
    mg_stretch *stretch;               /* what changes its speed besides, NULL: nothing does */
    u32 unfed;                         /* chunks in a row in which the stretcher wanted more than there was */
    u64 heard;                         /* with a stretcher: `position` less what that holds */
    float gain, gain_l, gain_r;
    int stream;                        /* Android's stream (STREAM_*), whose gain the mix applies too */
    int session;                       /* its audio session, whose effects the mix applies too (g_sessions) */
    u32 played;
    u64 position;
    mg_voice_done_fn done;
    void *done_user;
    u32 mixed_to;                      /* frames of the chunk being mixed it has given; less than a chunk: it ran dry there */
    bool resume;                       /* it stopped in the chunk for its callbacks, and the rest of the chunk is its still */
    bool carried;                      /* the frame being played is carry_l, carry_r: the last of a buffer that has ended */
    float carry_l, carry_r;
    u32 dry;                           /* frames of silence since it ran dry while playing (0: it has not) */
    bool edge;                         /* it played to the end of the last chunk and had no more then */
    bool last;                         /* it plays what waits, and then rests (mg_voice_play_out) */
    u32 left;                          /* ... which is so many buffers: what is queued after them waits for it to be set playing again */
    u32 first;                         /* it is to have so many frames before it begins (mg_voice_fill_first; 0: it has begun), */
    u64 first_by;                      /* ... or it begins with what it has then (0: it has none yet) */
    u64 due, due_at;                   /* mg_voice_heard: where it was at the end of the last chunk it is in, and when that is heard (0: not known) */
    u64 told;                          /* and the most that has said */
    u32 feeder;                        /* the thread that queued last (mg_thread_self_id), and when; and what it had run and waited by then (mg_thread_spent) */
    u64 fed_at, fed_ran, fed_waited;
    char was[400];                     /* what that did as its sound broke off (mg_thread_doing) */
    struct mg_voice *next;
};

/*
 * A voice that ran dry while playing and was given more within two seconds: a gap in its sound, its feeding thread late
 * (as Android's "underrun" of a track). Said every ten seconds there was one: the mixer's own writes never run short,
 * the output's count of underruns does not see these.
 */
static u32 g_gaps, g_gap_frames, g_gap_longest;
static u64 g_gaps_said;
/* The last gap, for a line of its own once g_lock is let go: how long, and where its thread was as it began. At most 500 lines a run. */
static struct { u32 frames; char was[400]; } g_gap;
static u32 g_gap_lines;

static void gaps_note(mg_voice *v)
{
    /* Under g_lock, before a chunk's mixing: the voice has something again. */
    if (v->dry && v->dry < 2 * MG_AUDIO_RATE) {
        g_gaps++;
        g_gap_frames += v->dry;
        if (v->dry > g_gap_longest) g_gap_longest = v->dry;
        if (v->was[0]) {
            g_gap.frames = v->dry;
            memcpy(g_gap.was, v->was, sizeof(g_gap.was));
        }
    }
    v->was[0] = 0;
    v->dry = 0;
    v->edge = false;
}

/*
 * What held the mixer's own thread, the longest of each in microseconds: waiting for its lock; mixing, with the app's callbacks; and its output, taking a block -- which
 * waits for room there and so is the mixer's pace -- and saying when one is heard. Said every ten seconds in which the lock, the mixing or that word took longer than what
 * the output holds ahead (50 ms): the sound breaks off then though every thread that feeds it is in time. (A phone's first twenty seconds of music, 0.1.0.1029: the mixer
 * gave half of what it should have, and nothing said where the other half of its time was.)
 */
static struct { u32 lock, mix, take, word; } g_held;
static u32 g_held_lines;

static u64 held_until(u64 from, u32 *most)
{
    const u64 now = mg_time_monotonic_ns(), us = (now - from) / 1000u;
    if (us > *most) *most = us > 0xFFFFFFFFu ? 0xFFFFFFFFu : (u32)us;
    return now;
}

static void gaps_said(void)
{
    u64 now = mg_time_monotonic_ns();
    if (g_gap.frames && g_gap_lines++ < 500) mg_info("audio: a gap of %u ms: %s", (unsigned)(g_gap.frames * 1000u / MG_AUDIO_RATE), g_gap.was);
    g_gap.frames = 0;
    if (!g_gaps_said) g_gaps_said = now;
    if (now - g_gaps_said < 10000000000ull) return;
    if (g_gaps)
        mg_info("audio: 10 s: %u gaps in the app's sound, %.0f ms in all, the longest %.0f ms: a track ran dry, the thread that feeds it late",
                g_gaps, g_gap_frames * 1000.0 / MG_AUDIO_RATE, g_gap_longest * 1000.0 / MG_AUDIO_RATE);
    g_gaps = g_gap_frames = g_gap_longest = 0;
    if ((g_held.lock > 50000u || g_held.mix > 50000u || g_held.word > 50000u) && g_held_lines++ < 200)
        mg_info("audio: 10 s: the mixer's thread was held, at the longest %u ms for its lock, %u ms mixing (the app's callbacks in it), %u ms for the output to say when a block is heard; "
                "the output took a block in %u ms at the longest",
                (unsigned)(g_held.lock / 1000u), (unsigned)(g_held.mix / 1000u), (unsigned)(g_held.word / 1000u), (unsigned)(g_held.take / 1000u));
    memset(&g_held, 0, sizeof(g_held));
    g_gaps_said = now;
}

/* The flag trace-audio-chain: whose sound has just broken off, for what the other threads of that player do then (mg_threads_doing_beside, once g_lock is let go). */
static u32 g_chain_of;
/* A voice has just run dry: when it was last fed, and what its thread does. Under g_lock; a few hundredths of a millisecond, once a gap. */
static void feeder_was(mg_voice *v)
{
    char doing[300];
    u64 ran, waited;
    size_t at;
    v->was[0] = 0;
    if (!v->feeder || !mg_thread_doing(v->feeder, doing, sizeof(doing))) return;
    if (mg_flag("trace-audio-chain")) g_chain_of = v->feeder;
    snprintf(v->was, sizeof(v->was), "last fed %u ms before it began, its thread %s", (unsigned)((mg_time_monotonic_ns() - v->fed_at) / 1000000u), doing);
    at = strlen(v->was);
    if (v->fed_ran && mg_thread_spent(v->feeder, &ran, &waited) && at + 1 < sizeof(v->was))
        snprintf(v->was + at, sizeof(v->was) - at, "; since then it ran %u ms and waited %u", (unsigned)((ran - v->fed_ran) / 1000000u), (unsigned)((waited - v->fed_waited) / 1000000u));
}

static mg_lock g_lock = MG_LOCK_INIT;
static mg_voice *g_voices;
/* Each Android stream's volume as a gain (mg_audio_stream_gain): 1 until Android's Settings lowers one. */
static float g_stream_gain[16] = { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 };
static mg_thread *g_mixer;
static bool g_host_open;
/* What hears each chunk as it is mixed, before the limiter (mg_audio_tap): the tests. */
static void (*volatile g_tap)(void *user, const float *mix, int frames);
static void *volatile g_tap_user;
/*
 * How many chunks in a row the mix has been silence -- no sample that is not zero in the 16 bits the output takes --
 * counted by the mixer's thread alone and read by anyone (mg_audio_heard_within). All ones: nothing has been heard yet.
 */
#define NEVER_HEARD 0xFFFFFFFFu
static volatile u32 g_silent_chunks = NEVER_HEARD;
/*
 * The mixer's rest (megler_audio_host.rest): no voice has given anything for three seconds, the time after which Android's audio thread goes into
 * standby, and nothing is mixed or written until one does. Reddit's video, paused, had a BlackBerry's output play silence for forty minutes. The
 * mixer waits for `g_wake`, which whatever gives it something to do signals under g_lock, and looks around once a second all the same.
 */
static int g_rest_after = 3000 / 10;     /* chunks (the tests' is shorter: mg_audio_rest_after) */
static mg_cond g_wake = MG_COND_INIT;
static bool g_rests;                     /* set by the mixer's thread alone, under g_lock */
/*
 * The sessions with effects on them (mg_audio_session_fx), or that are listened to (mg_audio_capture): their voices are mixed apart, by themselves, and what comes of it
 * goes into the mix. Session 0 is the whole mix. Under g_lock.
 */
enum { SESSIONS = 8, HEARD_KEPT = 1024 };
typedef struct session_sound {
    int id;
    bool used, fx;
    int listeners;
    bool mixed;                        /* one of its voices has given something in this chunk */
    int rings_on;                      /* chunks its filters have still something to give in after the last sound */
    mg_fx_state state;
    float buf[MG_AUDIO_CHUNK * 2];
    float heard[HEARD_KEPT];
    int heard_at;
    u32 quiet;                         /* frames of nothing at the end of `heard` */
} session_sound;
static session_sound *g_sessions[SESSIONS];
static session_sound *session_of(int id)
{
    int i;
    for (i = 0; i < SESSIONS; i++)
        if (g_sessions[i] && g_sessions[i]->used && g_sessions[i]->id == id) return g_sessions[i];
    return NULL;
}
static session_sound *session_make(int id)
{
    session_sound *s = session_of(id);
    int i;
    for (i = 0; !s && i < SESSIONS; i++) {
        if (g_sessions[i] && g_sessions[i]->used) continue;
        if (!g_sessions[i]) g_sessions[i] = (session_sound *)calloc(1, sizeof(session_sound));
        s = g_sessions[i];
        if (!s) return NULL;
        memset(s, 0, sizeof(*s));
        s->id = id;
        s->used = true;
    }
    return s;
}
/* What it sounds like with its effects, kept for whoever listens. */
static void session_done(session_sound *s, float *lr, bool sounds)
{
    int i;
    if (s->fx && (sounds || s->rings_on)) {
        mg_fx_run(&s->state, lr, MG_AUDIO_CHUNK);
        s->rings_on = sounds ? mg_fx_rings(&s->state) / MG_AUDIO_CHUNK : s->rings_on - 1;
    }
    if (!s->listeners) return;
    for (i = 0; i < MG_AUDIO_CHUNK; i++) {
        const float x = (lr[2 * i] + lr[2 * i + 1]) * 0.5f;
        s->heard[s->heard_at] = x;
        s->heard_at = (s->heard_at + 1) % HEARD_KEPT;
        s->quiet = x > 1e-5f || x < -1e-5f ? 0 : s->quiet < 1000000 ? s->quiet + 1 : s->quiet;
    }
}

/* Under g_lock: whether a voice has something for the mixer to do -- to be played, to be stopped where it ended, to be freed. */
static bool voices_wait(void);

/* One sample of a voice's own format as a float in -1..1. */
static float sample_at(const mg_voice *v, const u8 *frame, int channel)
{
    const u8 *p = frame + (size_t)channel * (size_t)(v->bits / 8);
    if (v->bits == 16) return (float)(i16)mg_rd16(p) / 32768.0f;
    if (v->bits == 8) return ((float)*p - 128.0f) / 128.0f;
    if (v->is_float) return mg_f(mg_rd32(p));
    return (float)(i32)mg_rd32(p) / 2147483648.0f;
}

/*
 * The mix to 16 bits (mg_audio.h): a limiter, not a hard clip, where voices summed go past full scale -- cut flat at 32767
 * they crackled (Kingdom Rush Vengeance's effects, many at once: peak 32766). A mix within full scale passes as it is.
 *
 * The gain moves across the chunk, from where the last chunk left it to what this one's peak allows: down by the chunk's
 * end, up over about a quarter of a second; what goes past full scale meanwhile is bent softly towards it. Before, the gain
 * came down at the chunk's first frame to keep its peak under 0.95, came back up a step at each chunk's start, and
 * everything over 0.9 was bent: harmless while an app's sound stayed low, but a song mastered near full scale set the gain
 * stepping a hundred times a second -- Spotify's music on 0.1.0.952, no longer 9.6 dB under it once Android's media volume
 * became Windows' own, sounded "as if too loud" at any volume, a buzz in it.
 */
void mg_audio_limit(const float *mix, i16 *out, int frames, float *gain)
{
    const int n = frames * 2;
    const float from = *gain;
    float peak = 0.0f, want, to;
    int i = 0;
#if MG_AUDIO_NEON
    {
        float32x4_t vp = vdupq_n_f32(0.0f);
        for (; i + 4 <= n; i += 4) vp = vmaxq_f32(vp, vabsq_f32(vld1q_f32(mix + i)));
        {
            float32x2_t p2 = vmax_f32(vget_low_f32(vp), vget_high_f32(vp));
            p2 = vpmax_f32(p2, p2);
            peak = vget_lane_f32(p2, 0);
        }
    }
#endif
    for (; i < n; i++) {
        const float a = mix[i] < 0 ? -mix[i] : mix[i];
        if (a > peak) peak = a;
    }
    want = peak > 1.0f ? 1.0f / peak : 1.0f;
    to = want < from ? want : from + (want - from) * 0.04f;
    if (from == 1.0f && to == 1.0f && peak <= 0.98f) {
        /* Common case: within 0.98 full scale and unity gain, convert directly to 16-bit PCM. */
        i = 0;
#if MG_AUDIO_NEON
        {
            const float32x4_t scale = vdupq_n_f32(32767.0f);
            for (; i + 8 <= n; i += 8) {
                const int32x4_t a = vcvtq_s32_f32(vmulq_f32(vld1q_f32(mix + i), scale));
                const int32x4_t b = vcvtq_s32_f32(vmulq_f32(vld1q_f32(mix + i + 4), scale));
                vst1q_s16(out + i, vcombine_s16(vqmovn_s32(a), vqmovn_s32(b)));
            }
        }
#endif
        for (; i < n; i++) out[i] = (i16)(i32)(mix[i] * 32767.0f);
    } else {
        const float dg = frames > 0 ? (to - from) / (float)frames : 0.0f;
        for (i = 0; i < n; i++) {
            const float g = from + dg * (float)(i / 2 + 1);
            float x = mix[i] * g, a = x < 0 ? -x : x, s;
            if (a > 0.98f) {
                /* (0.98 to 1 and beyond into 0.98 to 1: a + k / (1 + k) with k the excess over 0.98, scaled.) */
                const float k = (a - 0.98f) * 50.0f;
                a = 0.98f + 0.02f * k / (1.0f + k);
                x = x < 0 ? -a : a;
            }
            s = x * 32767.0f;
            out[i] = (i16)(s > 32767.0f ? 32767 : s < -32768.0f ? -32768 : (i32)s);
        }
    }
    *gain = to;
}

/* Whether a buffer waits that it is to play: of one that rests after what it had (mg_voice_play_out), none that came later. */
static bool more(const mg_voice *v) { return v->count && !(v->last && !v->left); }

/* The first buffer leaves the queue, played (or, its last frame kept, as good as played). Called with the lock held. */
static void dequeue(mg_voice *v)
{
    if (v->left) v->left--;
    v->pos -= v->queue[v->head].frames;
    v->head = (v->head + 1) % MAX_QUEUE;
    v->count--;
    v->played++;
}

/*
 * Adds a voice to the mix from frame `from` of the chunk to `frames`, or to where its queue runs dry (v->mixed_to). Returns
 * how many of its buffers ended. Called with the lock held.
 *
 * With `tell_first`, it stops where a buffer has ended and before anything of the next is read, for the mixer to call the
 * app's callbacks first and come back: Android's player copies a buffer out of the app's memory before it says the buffer
 * is done, and it says so before it reads a byte of the next (libwilhelm's audioTrack_callBack_pullFromBuffQueue: the
 * callback pending from the last pull is called at the start of the next). An app may rely on that and hand the same
 * memory to the queue again and again, filled anew in each callback -- the GameMaker runner of UNDERTALE's port, with a
 * queue of two buffers. Here, where the app's buffers are read in place and the callbacks came only once the chunk was
 * mixed, the next buffer's start was the old sound up to the chunk's end, and the new from there: a jump at almost every
 * buffer's end and at the mixer's 10 ms chunks after it, the sound played twice in pieces (0.1.0.884 on a Lumia 640 XL,
 * a crackle, issue #85). Between two frames of a voice of another rate, where the next frame is the next buffer's, this
 * buffer's last is kept (v->carried) and the buffer ends before the next is read, as the copy Android's resampler reads.
 */
static u32 mix_frames(mg_voice *v, float *mix, int from, int frames, bool tell_first, float gl, float gr)
{
    u32 ended = 0, step;
    int i = from;
    /* Fast path for 16-bit PCM at the mixer's own rate (44.1 kHz stereo or mono): contiguous runs without per-sample dispatch. */
    if (v->bits == 16 && v->step == 0x10000u && v->frac == 0u && !v->carried && (v->channels == 1 || v->channels == 2)) {
        const float sl = gl * (1.0f / 32768.0f), sr = gr * (1.0f / 32768.0f);
        while (i < frames) {
            u32 avail, run;
            while (v->count && v->pos >= v->queue[v->head].frames) {
                dequeue(v);
                ended++;
            }
            if ((ended && tell_first) || !more(v)) break;
            avail = v->queue[v->head].frames - v->pos;
            run = (u32)(frames - i) < avail ? (u32)(frames - i) : avail;
            if (v->channels == 2) {
                const i16 *s = (const i16 *)(const void *)(v->queue[v->head].data + (size_t)v->pos * 4u);
                float *d = mix + (size_t)i * 2u;
                u32 k = 0;
#if MG_AUDIO_NEON
                {
                    const float gains[4] = { sl, sr, sl, sr };
                    const float32x4_t vg = vld1q_f32(gains);
                    for (; k + 4u <= run; k += 4u) {
                        const int16x8_t raw = vld1q_s16(s + k * 2u);
                        const float32x4_t f0 = vcvtq_f32_s32(vmovl_s16(vget_low_s16(raw)));
                        const float32x4_t f1 = vcvtq_f32_s32(vmovl_s16(vget_high_s16(raw)));
                        vst1q_f32(d + k * 2u, vmlaq_f32(vld1q_f32(d + k * 2u), f0, vg));
                        vst1q_f32(d + k * 2u + 4u, vmlaq_f32(vld1q_f32(d + k * 2u + 4u), f1, vg));
                    }
                }
#endif
                for (; k < run; k++) {
                    d[k * 2u] += (float)s[k * 2u] * sl;
                    d[k * 2u + 1u] += (float)s[k * 2u + 1u] * sr;
                }
            } else {
                const i16 *s = (const i16 *)(const void *)(v->queue[v->head].data + (size_t)v->pos * 2u);
                float *d = mix + (size_t)i * 2u;
                u32 k;
                for (k = 0; k < run; k++) {
                    const float x = (float)s[k];
                    d[k * 2u] += x * sl;
                    d[k * 2u + 1u] += x * sr;
                }
            }
            i += (int)run;
            v->pos += run;
            v->position += run;
        }
        if (i == frames)
            while (v->count && v->pos >= v->queue[v->head].frames) {
                dequeue(v);
                ended++;
            }
        if (!v->count) v->pos = v->frac = 0;
        v->mixed_to = (u32)i;
        return ended;
    }
    for (; i < frames; i++) {
        float l, r;
        if (!v->carried) {
            while (v->count && v->pos >= v->queue[v->head].frames) {
                dequeue(v);
                ended++;
            }
            if ((ended && tell_first) || !more(v)) break;
            /* Fast inner run for resampled 16-bit stereo PCM while pos + 1 stays inside the current buffer. */
            if (v->bits == 16 && v->channels == 2 && v->pos + 1 < v->queue[v->head].frames) {
                const i16 *s = (const i16 *)(const void *)v->queue[v->head].data;
                const u32 limit = v->queue[v->head].frames - 1u;
                const float sl = gl * (1.0f / 32768.0f), sr = gr * (1.0f / 32768.0f);
                const float inv65536 = 1.0f / 65536.0f;
                u32 pos = v->pos, frac = v->frac;
                const u32 vstep = v->step;
                u64 moved = 0;
                for (; i < frames && pos < limit; i++) {
                    const float t = (float)frac * inv65536;
                    const float l0 = (float)s[pos * 2u], r0 = (float)s[pos * 2u + 1u];
                    const float l1 = (float)s[pos * 2u + 2u], r1 = (float)s[pos * 2u + 3u];
                    mix[i * 2] += (l0 + (l1 - l0) * t) * sl;
                    mix[i * 2 + 1] += (r0 + (r1 - r0) * t) * sr;
                    frac += vstep;
                    step = frac >> 16;
                    frac &= 0xFFFFu;
                    pos += step;
                    moved += step;
                }
                v->pos = pos;
                v->frac = frac;
                v->position += moved;
                if (i >= frames) break;
                /* Re-evaluate the boundary frame i with the general path (carry / dequeue). */
                i--;
                continue;
            }
            {
                const u8 *frame = v->queue[v->head].data + (size_t)v->pos * v->frame_bytes;
                l = sample_at(v, frame, 0);
                r = v->channels > 1 ? sample_at(v, frame, 1) : l;
            }
        } else {
            l = v->carry_l;
            r = v->carry_r;
        }
        if (v->frac) {
            /*
             * Between two frames of a voice of another rate: the line from this one to the next (in the next buffer, at the
             * end of this one), where the nearest frame alone dropped or doubled one in every dozen of a 48 kHz voice's at
             * 44.1 and Kingdom Rush Vengeance's music crackled.
             */
            const float t = (float)v->frac / 65536.0f;
            const u8 *next;
            float nl, nr;
            if (v->carried) {
                if (!more(v)) break;               /* (the next buffer has not come yet) */
                next = v->queue[v->head].data;
            } else if (v->pos + 1 < v->queue[v->head].frames) {
                next = v->queue[v->head].data + (size_t)(v->pos + 1) * v->frame_bytes;
            } else {
                v->carry_l = l;
                v->carry_r = r;
                v->carried = true;
                v->pos = v->queue[v->head].frames; /* (dequeue leaves 0) */
                dequeue(v);
                ended++;
                if (tell_first || !more(v)) break;
                next = v->queue[v->head].data;
            }
            nl = sample_at(v, next, 0);
            nr = v->channels > 1 ? sample_at(v, next, 1) : nl;
            l += (nl - l) * t;
            r += (nr - r) * t;
        }
        mix[i * 2] += l * gl;
        mix[i * 2 + 1] += r * gr;
        v->frac += v->step;
        step = v->frac >> 16;
        v->frac &= 0xFFFF;
        v->position += step;
        if (v->carried && step) {
            v->carried = false;
            v->pos = step - 1;
        } else if (!v->carried) {
            v->pos += step;
        }
    }
    /* A buffer played to its last frame with the chunk is done now: its callback is called with this chunk's. */
    if (i == frames && !v->carried)
        while (v->count && v->pos >= v->queue[v->head].frames) {
            dequeue(v);
            ended++;
        }
    if (!v->count && !v->carried) v->pos = v->frac = 0;
    v->mixed_to = (u32)i;
    return ended;
}

/*
 * As mix_frames, for a voice whose speed is changed at its own pitch: its frames go into the stretcher, as many as that wants for its next
 * piece, and the chunk's come out of it. What there is of them goes in at every chunk, not only when a piece is due, for the app to be
 * asked for more as evenly as before. Of a voice that has given too little for four chunks -- its end, or its feeding thread late -- what
 * the stretcher holds is heard to its end; and at once of one that is to rest after what it has (v->last).
 */
static u32 mix_stretched(mg_voice *v, float *mix, int from, int frames, bool tell_first, float gl, float gr)
{
    float in[MG_AUDIO_CHUNK * 2];
    u32 ended = 0;
    int want, given;
    while ((want = mg_stretch_wants(v->stretch)) > 0 && (more(v) || v->carried)) {
        const u64 before = v->position;
        const int n = want < MG_AUDIO_CHUNK ? want : MG_AUDIO_CHUNK;
        memset(in, 0, (size_t)n * 2 * sizeof(float));
        ended += mix_frames(v, in, 0, n, tell_first, 1.0f, 1.0f);
        mg_stretch_put(v->stretch, in, (int)v->mixed_to, (double)(v->position - before));
        if (ended && tell_first) {
            /* (Nothing of the chunk yet: the app's callbacks first, and then again.) */
            v->mixed_to = (u32)from;
            return ended;
        }
        if (!v->mixed_to) break;       /* (between two of its frames, the second not there yet) */
    }
    v->unfed = want > 0 ? v->unfed + 1 : 0;
    given = mg_stretch_mix(v->stretch, mix + (size_t)from * 2, frames - from, gl, gr, want > 0 && !more(v) && (v->last || v->unfed > 4));
    {
        const double held = mg_stretch_held(v->stretch);
        const u64 heard = held >= (double)v->position ? 0 : (u64)((double)v->position - held + 0.5);
        if (heard > v->heard) v->heard = heard;
    }
    v->mixed_to = (u32)(from + given);
    return ended;
}

static u32 mix_voice(mg_voice *v, float *mix, int from, int frames, bool tell_first)
{
    const float gl = v->gain * v->gain_l * g_stream_gain[v->stream], gr = v->gain * v->gain_r * g_stream_gain[v->stream];
    return v->stretch ? mix_stretched(v, mix, from, frames, tell_first, gl, gr) : mix_frames(v, mix, from, frames, tell_first, gl, gr);
}

/* Whether a voice has anything to be heard still: in its queue, or in what changes its speed. */
static bool has_more(const mg_voice *v) { return more(v) || v->carried || (v->stretch && mg_stretch_held(v->stretch) > 0.5); }

/* Whether a voice set playing waits for more before it begins (mg_voice_fill_first). On the mixer's thread, once a chunk, g_lock held. */
static bool still_fills(mg_voice *v)
{
    const u64 now = mg_time_monotonic_ns();
    u64 has = 0;
    u32 i;
    if (!v->first) return false;
    if (!v->playing || !v->count) return true;
    if (!v->first_by) v->first_by = now + 200000000ull;
    for (i = 0; i < v->count; i++) has += v->queue[(v->head + i) % MAX_QUEUE].frames;
    /* (Or as many buffers as it can: pieces so small that they fill it before they are so many frames.) */
    if (has >= v->first || v->count >= MAX_QUEUE - 1 || v->last || now >= v->first_by) v->first = 0;
    return v->first != 0;
}

static bool voices_wait(void)
{
    const mg_voice *v;
    for (v = g_voices; v; v = v->next)
        if (v->dead || (v->playing && (v->last || has_more(v)))) return true;
    return false;
}

/*
 * The flag "record-audio": what the mixer puts out, from the first sound on
 * and for half a minute, written to megler-audio.wav in the data folder. With
 * "record-film" instead, the half minute starts as a film's sound does. Nobody
 * at the PC hears a phone; a file can be fetched and looked at (is it music
 * or noise, is it clipped, are there gaps).
 */
enum { RECORD_SECONDS = 30 };
static i16 *g_record;
static u32 g_record_frames;
static int g_recording = -1;           /* -1 not asked yet, 0 no (or done), 1 waiting for sound or recording, 2 waiting for a film */
static bool g_record_silence;          /* a film's half minute starts at once, quiet or not */

static void record_asked(void)
{
    if (g_recording < 0) g_recording = mg_flag("record-audio") ? 1 : mg_flag("record-film") ? 2 : 0;
}

void mg_audio_film_begins(void)
{
    record_asked();
    if (g_recording == 2) {
        g_record_silence = true;
        g_recording = 1;
    }
}

static void record(const i16 *out, u32 frames)
{
    const u32 want = RECORD_SECONDS * MG_AUDIO_RATE;
    u32 i, n;
    bool loud = false;
    record_asked();
    if (g_recording != 1) return;
    for (i = 0; i < frames * 2 && !loud; i++) loud = out[i] > 64 || out[i] < -64;
    if (!g_record_frames && !loud && !g_record_silence) return;
    if (!g_record) g_record = (i16 *)mg_alloc((size_t)want * 4);
    n = frames < want - g_record_frames ? frames : want - g_record_frames;
    memcpy(g_record + (size_t)g_record_frames * 2, out, (size_t)n * 4);
    g_record_frames += n;
    if (g_record_frames == want) {
        const char *dir = megler_data_dir();
        char *path = mg_sprintf("%s/megler-audio.wav", dir && dir[0] ? dir : ".");
        u32 bytes = want * 4;
        u8 *wav = (u8 *)mg_alloc(44 + (size_t)bytes);
        static const u8 head[44] = { 'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' ', 16, 0, 0, 0, 1, 0, 2, 0,
                                     0, 0, 0, 0, 0, 0, 0, 0, 4, 0, 16, 0, 'd', 'a', 't', 'a', 0, 0, 0, 0 };
        u32 v;
        memcpy(wav, head, 44);
        v = 36 + bytes;
        memcpy(wav + 4, &v, 4);
        v = MG_AUDIO_RATE;
        memcpy(wav + 24, &v, 4);
        v = MG_AUDIO_RATE * 4;
        memcpy(wav + 28, &v, 4);
        memcpy(wav + 40, &bytes, 4);
        memcpy(wav + 44, g_record, bytes);
        mg_info("audio: %d seconds of the mixer's output %s %s", RECORD_SECONDS, mg_file_write_all(path, wav, 44 + (size_t)bytes) ? "written to" : "could NOT be written to",
                path);
        free(wav);
        free(path);
        free(g_record);
        g_record = NULL;
        g_recording = 0;
    }
}

/*
 * When the app's sound is heard. After each chunk written the shell's output says how long it is from now to that chunk's end at the
 * ear (megler_audio_host.delay); with how many frames were written so far that is when the output's first frame would have been
 * heard, `OUT.zero`: one time for as long as the output plays without a break. The output's word is off by some milliseconds from
 * chunk to chunk -- its blocks end by tens of them -- and `zero` goes a sixteenth of the way to it each time (a quarter at first, while the
 * output fills), and all of it where it is out by more than 60 ms for ten chunks in a row: another output, or a break in this one.
 *
 * Before, what was mixed was said to be heard at once: AudioTrack.getTimestamp gave the mixer's place, getLatency 0, and a player that keeps
 * its pictures to the sound by those (ExoPlayer, TikTok's) was ahead of it by all that waits after the mixer.
 */
static struct {
    u64 frames;                        /* written since the output was opened */
    i64 zero;                          /* the monotonic clock's ns */
    i32 learned, out;                  /* how often it was asked and knew; how often in a row it was far off */
    volatile i32 delay_us;             /* -1: not known */
    i32 low, high;                     /* the output's own word since `said_at` */
    u64 said_at;
    volatile i32 anew;                 /* another output has been opened: nothing of this is known of it */
} OUT = { 0, 0, 0, 0, -1, 0, 0, 0, 0 };

static void delay_learned(const megler_run_config *run)
{
    const u64 now = mg_time_monotonic_ns();
    const int us = run->audio.delay ? run->audio.delay(run->audio.user) : -1;
    mg_voice *v;
    i64 due;
    if (mg_atomic_xchg(&OUT.anew, 0)) {
        OUT.learned = OUT.out = 0;
        OUT.frames = OUT.said_at = 0;
        OUT.delay_us = -1;
    }
    OUT.frames += MG_AUDIO_CHUNK;
    if (us >= 0) {
        const i64 zero = (i64)now + (i64)us * 1000 - (i64)(OUT.frames * 1000000000ull / MG_AUDIO_RATE), off = zero - OUT.zero;
        if (!OUT.learned) OUT.zero = zero;
        else if (off > 60000000 || off < -60000000) {
            if (++OUT.out >= 10) OUT.zero = zero, OUT.out = 0;
        } else {
            OUT.zero += off / (OUT.learned < 32 ? 4 : 16);
            OUT.out = 0;
        }
        if (!OUT.learned || us < OUT.low) OUT.low = us;
        if (!OUT.learned || us > OUT.high) OUT.high = us;
        if (OUT.learned < 1000000) OUT.learned++;
    }
    if (!OUT.learned) return;
    due = OUT.zero + (i64)(OUT.frames * 1000000000ull / MG_AUDIO_RATE);
    {
        const i64 delay = (due - (i64)now) / 1000;
        OUT.delay_us = (i32)(delay < 0 ? 0 : delay > 5000000 ? 5000000 : delay);
    }
    mg_lock_acquire(&g_lock);
    for (v = g_voices; v; v = v->next)
        if (!v->dead && v->mixed_to) {
            v->due = v->stretch ? v->heard : v->position;
            v->due_at = (u64)due;
        }
    mg_lock_release(&g_lock);
    /* (Said a second after the first sound, and every five minutes: what an app's pictures are kept to.) */
    if (OUT.learned == 100 || (OUT.said_at && now - OUT.said_at > 300000000000ull)) {
        mg_info("audio: the app's sound is heard %d ms after it is mixed (the output's own word: %d to %d ms)", OUT.delay_us / 1000, OUT.low / 1000, OUT.high / 1000);
        OUT.said_at = now;
        OUT.low = OUT.high = us >= 0 ? us : OUT.delay_us;
    }
}

int mg_audio_delay_us(void) { return OUT.delay_us; }

static MG_HOSTCB void mixer_thread(void *arg)
{
    static float mix[MG_AUDIO_CHUNK * 2];
    static i16 out[MG_AUDIO_CHUNK * 2];
    u64 next = mg_time_monotonic_ns();
    int unplayed = 0;                    /* chunks in a row nothing was mixed in */
    (void)arg;
    /*
     * Above the app's threads, as Android's mixer is above them all: it has little to do and that each ten milliseconds. It ran as any thread does; where the highest
     * thread runs and no other (QNX) it had the processor after all that were busy: TikTok Lite's sound stood still for up to 110 ms a hundred times in ten seconds
     * on a BlackBerry Leap, while the threads that fed it ran at an audio thread's priority (mg_gthread_feeds_audio).
     */
#if defined(__QNXNTO__)
    mg_thread_set_priority(NULL, 3);
#else
    mg_thread_set_priority(NULL, 2);
#endif
    for (;;) {
        const megler_run_config *run = mg_run_config();
        struct { mg_voice *v; u32 ended; mg_voice_done_fn fn; void *user; } done[32];
        int ndone = 0, i;
        bool mixed = false, heard = false;
        u64 at;
        mg_voice *v, **link;
        if (g_rests) {
            const u64 from = mg_time_monotonic_ns();
            u64 waited;
            mg_lock_acquire(&g_lock);
            if (!voices_wait()) mg_cond_wait_ns(&g_wake, &g_lock, 1000000000ull);
            mg_lock_release(&g_lock);
            waited = mg_time_monotonic_ns() - from;
            /* (A voice that has something and gives none of it does not have the mixer go round without a pause.) */
            if (waited < 1000000ull && unplayed > g_rest_after) {
                mg_sleep_ns(10000000ull);
                waited += 10000000ull;
            }
            /* (The mixer's time goes on, by which mg_audio_heard_within tells.) */
            if (g_silent_chunks < NEVER_HEARD - 1 - 1000) g_silent_chunks += (u32)(waited / 10000000ull);
        }
        memset(mix, 0, sizeof(mix));
        at = mg_time_monotonic_ns();
        /*
         * A voice whose queue runs dry within the chunk has its callbacks called, and what they queued is mixed into the rest of
         * the same chunk. An app that keeps one buffer queued and gives the next from its callback (cocos2d-x's mixer: 512
         * frames at a time) was heard for 512 frames of every 882, the rest of the second chunk silent until the next one
         * began: Kingdom Rush Vengeance's crackle, 50 gaps a second. Android's audio thread asks for the next buffer as the
         * last one runs out, and plays on. And a voice stops where each of its buffers ends, for its callback to be called
         * before the next is read, as Android's player does (mix_voice): a round for each buffer that ends in the chunk; in
         * the last round they are played on, the callbacks after (buffers of fewer than fourteen frames).
         */
        {
            enum { ROUNDS = 32 };
            int round;
            for (round = 0; round < ROUNDS; round++) {
                bool again = false;
                ndone = 0;
                mg_lock_acquire(&g_lock);
                if (!round) at = held_until(at, &g_held.lock);
                for (i = 0; round == 0 && i < SESSIONS; i++)
                    if (g_sessions[i] && g_sessions[i]->used) {
                        g_sessions[i]->mixed = false;
                        memset(g_sessions[i]->buf, 0, sizeof(g_sessions[i]->buf));
                    }
                for (link = &g_voices; (v = *link) != NULL;) {
                    if (v->dead) {
                        *link = v->next;
                        free(v->stretch);
                        free(v);
                        continue;
                    }
                    if (round == 0) {
                        v->mixed_to = 0;
                        v->resume = !still_fills(v);
                        if ((v->dry || v->edge) && (v->count || !v->playing)) gaps_note(v);
                    }
                    if (v->resume && v->playing && has_more(v) && v->mixed_to < MG_AUDIO_CHUNK) {
                        const u32 from = v->mixed_to;
                        session_sound *const apart = v->session ? session_of(v->session) : NULL;
                        u32 ended = mix_voice(v, apart ? apart->buf : mix, (int)from, MG_AUDIO_CHUNK, round < ROUNDS - 1);
                        if (v->mixed_to > from) {
                            mixed = true;
                            if (apart) apart->mixed = true;
                        }
                        v->resume = ended && v->mixed_to < MG_AUDIO_CHUNK;
                        if (v->resume) again = true;
                        if (ended && v->done && ndone < (int)MG_COUNT(done)) {
                            done[ndone].v = v;
                            done[ndone].ended = ended;
                            done[ndone].fn = v->done;
                            done[ndone].user = v->done_user;
                            ndone++;
                        }
                    } else {
                        v->resume = false;              /* (nothing more of it in this chunk) */
                    }
                    link = &v->next;
                }
                mg_lock_release(&g_lock);
                /* The app refills its queue from here, as it does from Android's audio thread. */
                for (i = 0; i < ndone; i++) {
                    u32 k;
                    for (k = 0; k < done[i].ended; k++) done[i].fn(done[i].v, done[i].user);
                }
                if (!again) break;
            }
            mg_lock_acquire(&g_lock);
            for (v = g_voices; v; v = v->next)
                if (!v->dead && v->playing && v->last && !more(v) && !(v->stretch && mg_stretch_held(v->stretch) > 0.5)) {
                    /* (Heard to its end, but for the frame it would have gone from into the next buffer's.) */
                    if (v->carried) v->position++;
                    if (v->stretch) {
                        mg_stretch_clear(v->stretch);
                        v->heard = v->position;
                    }
                    v->playing = v->last = v->edge = v->carried = false;
                    v->pos = v->frac = v->dry = 0;
                } else if (!v->dead && v->playing && !v->count) {
                    /* (Ran dry in this chunk after some of it, or silent all of it since.) */
                    const u32 before = v->dry;
                    /*
                     * The last frame of a voice of another rate is kept, for the line from it to the first of the next buffer (mix_frames). Where none has come for a whole chunk
                     * it has been played, and counts. Until 2026-12-29 such a track stood one frame short of what was written for as long as nothing more was: an app that waits
                     * for its head to come to the end of its sound, as the best known example of a tone does, waited for good; of its gaps nothing was said; and the mixer did not
                     * go to rest while it was there.
                     */
                    if (v->carried && !v->mixed_to && !(v->stretch && mg_stretch_held(v->stretch) > 0.5)) {
                        v->position++;
                        if (v->stretch) v->heard = v->position;
                        v->carried = false;
                        v->pos = v->frac = 0;
                    }
                    if (v->dry) v->dry += MG_AUDIO_CHUNK;
                    else if (v->mixed_to > 0 && v->mixed_to < MG_AUDIO_CHUNK) v->dry = MG_AUDIO_CHUNK - v->mixed_to;
                    else if (v->mixed_to == MG_AUDIO_CHUNK) v->edge = true;
                    else if (v->edge) v->dry = MG_AUDIO_CHUNK, v->edge = false;
                    if (v->dry && !before) feeder_was(v);
                    if (v->dry > 4 * MG_AUDIO_RATE) v->dry = 4 * MG_AUDIO_RATE;
                }
            mg_lock_release(&g_lock);
            if (g_chain_of) {
                mg_info("audio: its sound breaks off; of its player's threads");
                if (MG_HOST_WINDOWS) mg_gthreads_doing_beside(g_chain_of);
                else mg_threads_doing_beside(g_chain_of);
                g_chain_of = 0;
            }
            gaps_said();
        }
        mg_lock_acquire(&g_lock);
        {
            session_sound *all = NULL;
            int k;
            for (k = 0; k < SESSIONS; k++) {
                session_sound *const s = g_sessions[k];
                if (!s || !s->used) continue;
                if (!s->id) {
                    all = s;
                    continue;
                }
                session_done(s, s->buf, s->mixed);
                if (!s->mixed && !s->rings_on) continue;
                mixed = true;
                for (i = 0; i < MG_AUDIO_CHUNK * 2; i++) mix[i] += s->buf[i];
            }
            if (all) {
                session_done(all, mix, mixed);
                if (all->rings_on) mixed = true;
            }
        }
        mg_lock_release(&g_lock);
        if (g_tap) g_tap(g_tap_user, mix, MG_AUDIO_CHUNK);
        /*
         * Whether anything of this chunk is heard: a voice playing zeroes, or too low for 16 bits (a sample is cut towards
         * zero below), is silence.
         */
        for (i = 0; mixed && !heard && i < MG_AUDIO_CHUNK * 2; i++) heard = mix[i] * 32767.0f >= 1.0f || mix[i] * 32767.0f <= -1.0f;
        if (heard) {
            g_silent_chunks = 0;
            /* (Heard in the background: the system timer's finer tick back, mg_run_timer_check.) */
            if (mg_run_paused()) mg_run_timer_check();
        }
        else if (g_silent_chunks < NEVER_HEARD - 1 && !g_rests) g_silent_chunks++;
        if (mixed) {
            if (g_rests) {
                mg_lock_acquire(&g_lock);
                g_rests = false;
                mg_lock_release(&g_lock);
                next = mg_time_monotonic_ns();
                mg_atomic_xchg(&OUT.anew, 1);         /* (the output begins again: when it is heard is learned anew) */
            }
            unplayed = 0;
        } else {
            unplayed++;
            if (g_rests) continue;
        }
        /*
         * An app that has ended is heard no more, and the shell's output is given nothing of it: YouTube, ended, had the mixer
         * hand the output a hundred blocks of silence a second for five hours, to Windows an app playing, never suspended, and
         * an Elite x3's battery went from 90% to 1% (0.1.0.695). What its threads still queue is consumed at the mixer's own
         * pace, as with no output.
         */
        if (g_host_open && run->audio.write && !mg_run_over()) {
            static float limit_gain = 1.0f;
            mg_audio_limit(mix, out, MG_AUDIO_CHUNK, &limit_gain);
            record(out, MG_AUDIO_CHUNK);
            at = held_until(at, &g_held.mix);
            /* Silence is written too: the output paces the mixer, and write returns when there is room for more. */
            run->audio.write(run->audio.user, out, MG_AUDIO_CHUNK);
            at = held_until(at, &g_held.take);
            delay_learned(run);
            held_until(at, &g_held.word);
            if (unplayed >= g_rest_after && run->audio.rest) {
                mg_lock_acquire(&g_lock);
                g_rests = true;
                mg_lock_release(&g_lock);
                run->audio.rest(run->audio.user);
            }
        } else {
            u64 now;
            next += 10000000ull;
            now = mg_time_monotonic_ns();
            if (next > now) mg_sleep_ns(next - now);
            else if (now - next > 200000000ull) next = now;
        }
    }
}

void mg_audio_rest_after(int ms) { g_rest_after = ms / 10; }

bool mg_audio_stream_sounds(int stream)
{
    const mg_voice *v;
    bool sounds = false;
    mg_lock_acquire(&g_lock);
    for (v = g_voices; v && !sounds; v = v->next)
        sounds = !v->dead && v->playing && v->stream == stream && (has_more(v) || (v->dry && v->dry < MG_AUDIO_RATE / 10));
    mg_lock_release(&g_lock);
    return sounds;
}

bool mg_audio_heard_within(u32 ms)
{
    const u32 silent = g_silent_chunks;
    return silent != NEVER_HEARD && (u64)silent * (MG_AUDIO_CHUNK * 1000 / MG_AUDIO_RATE) < ms;
}

/*
 * The mixer's thread, started with the first voice, and the run's output, opened then. An output the run names later
 * (another run in the same process: the tests) is opened when the next voice is made; the one tried is not tried again.
 */
static bool g_open_asked;
static bool (MEGLER_CB *g_open_tried)(void *user, int rate);

static void ensure_mixer(void)
{
    const megler_run_config *run = mg_run_config();
    if (g_mixer && g_open_asked && run->audio.open == g_open_tried) return;
    mg_lock_acquire(&g_lock);
    if (!g_open_asked || run->audio.open != g_open_tried) {
        g_open_asked = true;
        g_open_tried = run->audio.open;
        g_host_open = run->audio.open && run->audio.open(run->audio.user, MG_AUDIO_RATE);
        mg_atomic_xchg(&OUT.anew, 1);
        if (!g_host_open) mg_warn("audio: no output; the app's sound is consumed silently");
    }
    /*
     * The apps' own code runs on this thread: OpenSL ES buffer queues' callbacks and AAudio's data callbacks, where a
     * game mixes its sound. Android has them on a thread with pthread's default stack, a megabyte, and a game's frames
     * there are what it likes: Smash Hit's QiAudio::fillBuffer and QiAudioChannel::fillBuffer take 128 KB each, the
     * second inside the first once a channel plays. On the 256 KB this thread had, the second's first store was below
     * the stack -- a fault Windows has no stack to dispatch, so the process ended with nothing said, when the game's
     * first channel played (0.1.0.690: closed after the splash screen).
     */
    if (!g_mixer) g_mixer = mg_thread_start(mixer_thread, NULL, ((size_t)1 << 20) + MG_STACK_FAULT_ROOM, "audio-mixer");
    mg_lock_release(&g_lock);
}

mg_voice *mg_voice_create(int rate, int channels, int bits, bool is_float)
{
    mg_voice *v;
    if (rate < 4000 || rate > 192000 || channels < 1 || channels > 8 || (bits != 8 && bits != 16 && bits != 32)) return NULL;
    v = (mg_voice *)mg_alloc(sizeof(*v));
    v->rate = rate;
    v->channels = channels;
    v->bits = bits;
    v->is_float = is_float;
    v->frame_bytes = (u32)(channels * bits / 8);
    v->step = (u32)(((u64)rate << 16) / MG_AUDIO_RATE);
    v->gain = v->gain_l = v->gain_r = v->pitch = v->speed = 1.0f;
    v->stream = 3;
    v->max_queue = MAX_QUEUE;
    ensure_mixer();
    mg_lock_acquire(&g_lock);
    v->next = g_voices;
    g_voices = v;
    mg_lock_release(&g_lock);
    return v;
}

void mg_voice_destroy(mg_voice *v)
{
    if (!v) return;
    mg_lock_acquire(&g_lock);
    v->playing = false;
    v->done = NULL;
    v->dead = true;                    /* the mixer frees it: it may be in the middle of this voice's callbacks */
    if (g_rests) mg_cond_signal(&g_wake);
    mg_lock_release(&g_lock);
}

bool mg_voice_enqueue(mg_voice *v, const void *data, u32 bytes)
{
    bool ok = false;
    mg_lock_acquire(&g_lock);
    if (v->count < v->max_queue && bytes >= v->frame_bytes) {
        queued *q = &v->queue[(v->head + v->count) % MAX_QUEUE];
        q->data = (const u8 *)data;
        q->frames = bytes / v->frame_bytes;
        v->count++;
        v->feeder = mg_thread_self_id();
        v->fed_at = mg_time_monotonic_ns();
        if (!mg_thread_spent(v->feeder, &v->fed_ran, &v->fed_waited)) v->fed_ran = 0;
        if (g_rests && v->playing) mg_cond_signal(&g_wake);
        ok = true;
    }
    mg_lock_release(&g_lock);
    return ok;
}

void mg_voice_set_queue_max(mg_voice *v, u32 max)
{
    mg_lock_acquire(&g_lock);
    v->max_queue = max && max < MAX_QUEUE ? max : MAX_QUEUE;
    mg_lock_release(&g_lock);
}

void mg_voice_clear(mg_voice *v)
{
    mg_lock_acquire(&g_lock);
    v->head = v->count = v->left = v->pos = v->frac = 0;
    v->carried = false;
    v->played = 0;
    if (v->stretch) {
        mg_stretch_clear(v->stretch);
        v->heard = v->position;
        v->unfed = 0;
    }
    mg_lock_release(&g_lock);
}

void mg_voice_set_playing(mg_voice *v, bool playing)
{
    mg_lock_acquire(&g_lock);
    v->playing = playing;
    v->last = false;
    v->left = 0;
    if (g_rests && playing) mg_cond_signal(&g_wake);
    mg_lock_release(&g_lock);
}

void mg_voice_play_out(mg_voice *v)
{
    mg_lock_acquire(&g_lock);
    if (v->playing) {
        v->last = true;
        v->left = v->count;
    }
    if (g_rests) mg_cond_signal(&g_wake);
    mg_lock_release(&g_lock);
}

void mg_voice_fill_first(mg_voice *v, u32 frames)
{
    mg_lock_acquire(&g_lock);
    v->first = frames;
    v->first_by = 0;
    mg_lock_release(&g_lock);
}

u64 mg_voice_end(mg_voice *v)
{
    u64 end;
    u32 i;
    mg_lock_acquire(&g_lock);
    end = v->position + (v->carried ? 1 : 0) - (v->count ? v->pos : 0);
    for (i = 0; i < v->count; i++) end += v->queue[(v->head + i) % MAX_QUEUE].frames;
    mg_lock_release(&g_lock);
    return end;
}

void mg_voice_set_gain(mg_voice *v, float gain) { v->gain = gain < 0 ? 0 : gain; }

void mg_voice_set_gains(mg_voice *v, float left, float right)
{
    v->gain_l = left < 0 ? 0 : left;
    v->gain_r = right < 0 ? 0 : right;
}

void mg_voice_set_stream(mg_voice *v, int stream) { v->stream = stream >= 0 && stream < 16 ? stream : 3; }

void mg_voice_set_session(mg_voice *v, int session) { v->session = session > 0 ? session : 0; }

/* A session with nothing left on it is mixed with the others again. */
static void session_leave(session_sound *s)
{
    if (!s->fx && !s->listeners) s->used = false;
}

bool mg_audio_session_fx(int session, const mg_fx *fx)
{
    const bool any = fx && mg_fx_any(fx);
    session_sound *s;
    mg_lock_acquire(&g_lock);
    s = any ? session_make(session) : session_of(session);
    if (s) {
        s->fx = any;
        if (any) mg_fx_set(&s->state, fx);
        else mg_fx_clear(&s->state);
        session_leave(s);
    }
    mg_lock_release(&g_lock);
    return s || !any;
}

bool mg_audio_capture(int session, bool on)
{
    session_sound *s;
    mg_lock_acquire(&g_lock);
    s = on ? session_make(session) : session_of(session);
    if (s) {
        if (on && !s->listeners) s->quiet = HEARD_KEPT;
        s->listeners += on ? 1 : s->listeners > 0 ? -1 : 0;
        session_leave(s);
    }
    mg_lock_release(&g_lock);
    return s != NULL;
}

bool mg_audio_captured(int session, float *mono, int frames)
{
    session_sound *s;
    bool any = false;
    int i;
    if (frames < 0 || frames > HEARD_KEPT) return false;
    mg_lock_acquire(&g_lock);
    s = session_of(session);
    /* (While the mixer rests nothing is put behind the last sound: what there is is old.) */
    if (s && s->listeners && !g_rests && s->quiet < (u32)frames) {
        for (i = 0; i < frames; i++) mono[i] = s->heard[(s->heard_at + HEARD_KEPT - frames + i) % HEARD_KEPT];
        any = true;
    }
    mg_lock_release(&g_lock);
    if (!any) memset(mono, 0, sizeof(float) * (size_t)frames);
    return any;
}

int mg_voice_stream(const mg_voice *v) { return v ? v->stream : 3; }
float mg_audio_stream_gain_of(int stream) { return stream >= 0 && stream < 16 ? g_stream_gain[stream] : 1.0f; }

void mg_audio_stream_gain(int stream, float gain)
{
    if (stream < 0 || stream >= 16) return;
    g_stream_gain[stream] = gain < 0 ? 0 : gain > 1 ? 1 : gain;
}

static void set_step(mg_voice *v)
{
    v->step = v->pitch == 1.0f ? (u32)(((u64)v->rate << 16) / MG_AUDIO_RATE) : (u32)((double)v->rate * (double)v->pitch * 65536.0 / MG_AUDIO_RATE);
}

void mg_voice_set_rate(mg_voice *v, int rate)
{
    if (rate < 1000 || rate > 400000) return;
    mg_lock_acquire(&g_lock);
    v->rate = rate;
    set_step(v);
    mg_lock_release(&g_lock);
}

bool mg_voice_set_speed(mg_voice *v, float speed, float pitch)
{
    const float tempo = speed / pitch;
    mg_stretch *made = NULL;
    bool ok;
    if (!(speed > 0) || !(pitch > 0)) return false;
    if ((tempo < 0.999f || tempo > 1.001f) && !v->stretch) made = mg_stretch_new();
    mg_lock_acquire(&g_lock);
    if (!v->stretch && made) {
        v->heard = v->position;
        v->unfed = 0;
        v->stretch = made;
        made = NULL;
    }
    ok = v->stretch || (tempo >= 0.999f && tempo <= 1.001f);
    if (ok) {
        v->pitch = pitch;
        v->speed = speed;
        set_step(v);
        /* (Once made, it stays as the voice goes back to its own speed: what it holds goes on into what follows.) */
        if (v->stretch) mg_stretch_tempo(v->stretch, tempo);
    }
    mg_lock_release(&g_lock);
    free(made);
    return ok;
}

void mg_voice_set_done(mg_voice *v, mg_voice_done_fn fn, void *user)
{
    mg_lock_acquire(&g_lock);
    v->done = fn;
    v->done_user = user;
    mg_lock_release(&g_lock);
}

u32 mg_voice_queued(mg_voice *v) { return v->count; }
u32 mg_voice_played(mg_voice *v) { return v->played; }
u64 mg_voice_position(mg_voice *v) { return v->stretch ? v->heard : v->position; }
u32 mg_voice_held(mg_voice *v) { return v->stretch ? (u32)(v->position - v->heard) : 0; }

u64 mg_voice_heard(mg_voice *v)
{
    const u64 now = mg_time_monotonic_ns();
    u64 at;
    mg_lock_acquire(&g_lock);
    at = v->stretch ? v->heard : v->position;
    if (v->due_at) {
        u64 heard = v->due;
        if (now < v->due_at) {
            const double yet = (double)(v->due_at - now) * 1e-9 * (double)v->rate * (double)v->speed;
            heard = yet < (double)heard ? heard - (u64)yet : 0;
        }
        if (heard < at) at = heard;
    }
    if (at < v->told) at = v->told;
    v->told = at;
    mg_lock_release(&g_lock);
    return at;
}

void mg_audio_tap(void (*fn)(void *user, const float *mix, int frames), void *user)
{
    g_tap = NULL;
    g_tap_user = user;
    g_tap = fn;
}
