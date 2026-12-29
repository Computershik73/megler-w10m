/*
 * libaaudio.so: AAudio's output streams over the mixer (mg_audio.c), and its input streams over the microphone (mg_mic.c).
 *
 * AAudio (Android 8.0) is the NDK's own way to play PCM, which apps that
 * decode their sound themselves use where it is there: Spotify's native core
 * opens libaaudio.so by name and plays every track through it. A stream is
 * a voice of the mixer fed from a ring of the stream's own buffers, each
 * "a burst" long (10 ms, or the frames per callback the app asked for). The
 * sound reaches them in one of AAudio's two ways:
 *
 *   - a data callback: when a buffer has been played, the mixer's thread asks
 *     the app for the next one, as Android's audio thread does; at the start
 *     the ring is filled with silence, so the first callbacks come at once;
 *   - AAudioStream_write: the app's frames are copied into the ring, and the
 *     call waits, up to its timeout, while every buffer is waiting to be
 *     played. What a write leaves in a buffer it did not fill goes to the
 *     mixer as it is, a shorter buffer, so that nothing written waits for
 *     the next write to be heard.
 *
 * Java's AudioTrack, and the music MediaPlayer decodes, are written streams
 * too (mg_pcm_*, for drivers/mg_java_audio.c): a blocking write there waits
 * for room only while the stream plays, as AudioTrack's does (its
 * obtainBuffer: "Non-blocking if track is stopped or paused"; pause() and
 * stop() interrupt a write that waits).
 *
 * An input stream hears the microphone, in one of AAudio's two ways: a data
 * callback is given each burst of it on a thread of the stream's own, or
 * AAudioStream_read takes what was heard, waiting for it up to its timeout.
 * Oboe, which many apps record through (tuners, karaoke, voice notes, games'
 * voice chat), has no other way from Android 8.1 on: it asks AAudio alone, and
 * where that has no input stream the app has no microphone. One recording at a
 * time, as AudioRecord and OpenSL ES's recorder have it (mg_mic.h); where the
 * microphone is refused the app hears silence at its pace, as on Android with
 * the microphone switched off.
 *
 * Formats are those the mixer takes (16-bit, 32-bit, float); 24-bit packed is
 * refused as an invalid format, which apps take as a reason to ask for
 * another. A stream's state changes when it is asked to, never later: there
 * is no STARTING between OPEN and STARTED.
 *
 * A closed stream's record is kept, not freed: the mixer may be about to
 * call back into it from a chunk it mixed before the stream was closed, and
 * the record says it is closed. Its buffers are freed.
 */
#include "../bionic/mg_bionic.h"
#include "../host/mg_host.h"
#include "../run/mg_run.h"
#include "mg_audio.h"
#include "mg_mic.h"

#define AA_OK 0
#define AA_ERROR_ILLEGAL_ARGUMENT (-898)
#define AA_ERROR_INTERNAL (-896)
#define AA_ERROR_INVALID_STATE (-895)
#define AA_ERROR_INVALID_HANDLE (-892)
#define AA_ERROR_UNIMPLEMENTED (-890)
#define AA_ERROR_UNAVAILABLE (-889)
#define AA_ERROR_NULL (-886)
#define AA_ERROR_TIMEOUT (-885)
#define AA_ERROR_INVALID_FORMAT (-883)
#define AA_ERROR_OUT_OF_RANGE (-882)
#define AA_ERROR_INVALID_RATE (-880)

enum {
    ST_UNINITIALIZED, ST_UNKNOWN, ST_OPEN, ST_STARTING, ST_STARTED, ST_PAUSING, ST_PAUSED, ST_FLUSHING, ST_FLUSHED,
    ST_STOPPING, ST_STOPPED, ST_CLOSING, ST_CLOSED, ST_DISCONNECTED
};
enum { FMT_UNSPECIFIED = 0, FMT_I16 = 1, FMT_FLOAT = 2, FMT_I24_PACKED = 3, FMT_I32 = 4 };
enum { DIR_OUTPUT = 0, DIR_INPUT = 1 };
enum { CALLBACK_CONTINUE = 0, CALLBACK_STOP = 1 };

/* Buffers in the ring; at most one fewer may wait to be played, so the one being filled is never one of them. */
#define AA_BUFFERS 16
/* ... in a Java track's: it holds as many frames as the app asked for (stream_full), however its writes cut them up. */
#define AA_JAVA_BUFFERS 64
#define AA_DEFAULT_IN_USE 4

typedef struct aa_builder {
    i32 device, rate, channels, format, sharing, direction, capacity, performance, usage, content, preset, session, policy;
    i32 frames_per_callback, channel_mask, spatialization;
    bool privacy, spatialized;
    mg_addr data_cb, error_cb;
    void *data_user, *error_user;
} aa_builder;

/* What an input stream has besides, under its stream's lock. */
typedef struct aa_input {
    u32 starts;                        /* times it was started: the callback's thread hears the microphone for one of them */
    u32 mic;                           /* the recording's token while it hears (mg_mic_start); 0: silence */
    bool silent;                       /* the user has taken the microphone from the app, which is not told so (mg_mic_asks) */
    bool has_thread, in_callback;
    u32 thread;                        /* the callback's thread, as mg_thread_self_id says it there */
    u64 read;                          /* frames the app was given: AAudioStream_read's and the callback's */
    u64 since, silence;                /* of a read stream that hears nothing: when that began, and the frames of it read */
} aa_input;

typedef struct aa_stream {
    aa_builder b;                      /* as asked, with what was unspecified filled in */
    mg_voice *voice;
    aa_input *in;                      /* an input stream's; NULL: an output's, whose voice there is */
    mg_lock lock;
    mg_cond cond;                      /* a buffer played, or the state changed */
    volatile i32 state;
    u32 frame_bytes, burst, in_use;    /* bytes per frame; frames per buffer; buffers that may wait at once */
    u32 ring;                          /* buffers in the ring: AA_BUFFERS, or AA_JAVA_BUFFERS for a Java track */
    u8 *mem;                           /* ring * burst frames */
    u32 next, fill;                    /* the buffer being filled, and how many of its frames are */
    u32 waiting;                       /* buffers handed to the mixer and not yet played */
    u32 frames_in[AA_JAVA_BUFFERS];    /* how many frames each buffer handed over holds */
    u32 waiting_frames;                /* and those of the buffers waiting, together */
    u32 limit;                         /* a Java track's: how many frames it holds, the app's buffer size (mg_pcm_buffer) */
    u32 generation;                    /* one more at each flush or stop: a waiting write gives up */
    u64 written;
    u32 xruns;
    i32 busy;                          /* the mixer's thread is in this stream's callback */
    u32 waiters;                       /* threads waiting on `cond` (under `lock`) */
    bool closed, released, callback_stopped;
    bool java;                         /* a Java track's (mg_pcm_open): not said as AAudio's */
    u32 first;                         /* a Java track's: how many frames it has before it is heard, played from its beginning (mg_pcm_first), */
    bool begun;                        /* ... which it has been since it was made, flushed or stopped */
    /* A Java track's, for the line said as it closes: how often it was started, and its volume, the loudest it was set to. */
    u32 starts;
    float gain_l, gain_r, gain_max;
    /* ... and the loudest sample the app wrote (16-bit), as it came: a sound quieter than on Android is the app's own when this
       is low, the mixer's when it is not (issue #99: XStreaming ~20 dB below another app). */
    i32 peak_in;
} aa_stream;

/* What an app asks of AAudio, said for its first calls: a stream it gives up on is the last line here. */
static volatile i32 g_said;
#define AA_SAY(...)                                                                                     \
    do {                                                                                                \
        if (mg_atomic_add(&g_said, 1) <= 60) mg_info("aaudio: " __VA_ARGS__);                           \
    } while (0)

static const char *format_name(i32 f)
{
    switch (f) {
    case FMT_I16: return "16-bit";
    case FMT_FLOAT: return "float";
    case FMT_I24_PACKED: return "24-bit packed";
    case FMT_I32: return "32-bit";
    default: return "unspecified";
    }
}

static const char *state_name(i32 s)
{
    static const char *const names[] = { "AAUDIO_STREAM_STATE_UNINITIALIZED", "AAUDIO_STREAM_STATE_UNKNOWN", "AAUDIO_STREAM_STATE_OPEN",
                                         "AAUDIO_STREAM_STATE_STARTING", "AAUDIO_STREAM_STATE_STARTED", "AAUDIO_STREAM_STATE_PAUSING",
                                         "AAUDIO_STREAM_STATE_PAUSED", "AAUDIO_STREAM_STATE_FLUSHING", "AAUDIO_STREAM_STATE_FLUSHED",
                                         "AAUDIO_STREAM_STATE_STOPPING", "AAUDIO_STREAM_STATE_STOPPED", "AAUDIO_STREAM_STATE_CLOSING",
                                         "AAUDIO_STREAM_STATE_CLOSED", "AAUDIO_STREAM_STATE_DISCONNECTED" };
    return s >= 0 && s < (i32)MG_COUNT(names) ? names[s] : "Unrecognized AAudio state.";
}

static void set_state(aa_stream *s, i32 state)
{
    s->state = state;
    mg_cond_broadcast(&s->cond);
}

/* ---------------------------------------------------------------- builder */

static i32 AAudio_createStreamBuilder(aa_builder **out)
{
    aa_builder *b;
    if (!out) return AA_ERROR_NULL;
    b = (aa_builder *)mg_alloc(sizeof(*b));
    b->sharing = 1;                    /* AAUDIO_SHARING_MODE_SHARED */
    b->performance = 10;               /* AAUDIO_PERFORMANCE_MODE_NONE */
    b->usage = 1;                      /* AAUDIO_USAGE_MEDIA */
    b->content = 2;                    /* AAUDIO_CONTENT_TYPE_MUSIC */
    b->preset = 6;                     /* AAUDIO_INPUT_PRESET_VOICE_RECOGNITION, Android's for one that says none */
    b->session = -1;                   /* AAUDIO_SESSION_ID_NONE */
    b->policy = 1;                     /* AAUDIO_ALLOW_CAPTURE_BY_ALL */
    b->spatialization = 1;             /* AAUDIO_SPATIALIZATION_BEHAVIOR_AUTO */
    *out = b;
    return AA_OK;
}

#define SETTER(name, field)                                         \
    static void AAudioStreamBuilder_##name(aa_builder *b, i32 v)  \
    {                                                               \
        if (b) b->field = v;                                        \
    }
SETTER(setDeviceId, device)
SETTER(setSampleRate, rate)
SETTER(setChannelCount, channels)
SETTER(setSamplesPerFrame, channels)
SETTER(setFormat, format)
SETTER(setSharingMode, sharing)
SETTER(setDirection, direction)
SETTER(setBufferCapacityInFrames, capacity)
SETTER(setPerformanceMode, performance)
SETTER(setUsage, usage)
SETTER(setContentType, content)
SETTER(setInputPreset, preset)
SETTER(setSessionId, session)
SETTER(setAllowedCapturePolicy, policy)
SETTER(setFramesPerDataCallback, frames_per_callback)
SETTER(setChannelMask, channel_mask)
SETTER(setSpatializationBehavior, spatialization)
#undef SETTER

static void AAudioStreamBuilder_setPrivacySensitive(aa_builder *b, bool v)
{
    if (b) b->privacy = v;
}

static void AAudioStreamBuilder_setIsContentSpatialized(aa_builder *b, bool v)
{
    if (b) b->spatialized = v;
}

static void AAudioStreamBuilder_setDataCallback(aa_builder *b, mg_addr cb, void *user)
{
    if (!b) return;
    b->data_cb = cb;
    b->data_user = user;
}

static void AAudioStreamBuilder_setErrorCallback(aa_builder *b, mg_addr cb, void *user)
{
    if (!b) return;
    b->error_cb = cb;
    b->error_user = user;
}

/* The package name and attribution tag (Android 12) say who plays; nothing here asks. */
static i32 AAudioStreamBuilder_setPackageName(aa_builder *b, const char *name)
{
    (void)b; (void)name;
    return AA_OK;
}

static i32 AAudioStreamBuilder_delete(aa_builder *b)
{
    free(b);
    return AA_OK;
}

/* ----------------------------------------------------------------- stream */

static void refill(aa_stream *s);

/* A buffer has been played: on the mixer's thread, outside its lock. */
static void voice_done(mg_voice *v, void *user)
{
    aa_stream *s = (aa_stream *)user;
    (void)v;
    mg_lock_acquire(&s->lock);
    if (s->closed || s->released) {
        mg_lock_release(&s->lock);
        return;
    }
    if (s->waiting) {
        u32 oldest = (s->next + s->ring - s->waiting) % s->ring;
        s->waiting_frames -= s->frames_in[oldest] < s->waiting_frames ? s->frames_in[oldest] : s->waiting_frames;
        s->waiting--;
    }
    if (!s->waiting && s->state == ST_STARTED) s->xruns++;
    if (s->waiters) mg_cond_broadcast(&s->cond);
    if (s->b.data_cb) {
        s->busy++;
        refill(s);
        s->busy--;
        if (s->waiters) mg_cond_broadcast(&s->cond);
    }
    mg_lock_release(&s->lock);
}

static u8 *buffer_at(aa_stream *s, u32 i) { return s->mem + (size_t)i * s->burst * s->frame_bytes; }

/* The buffer being filled goes to the mixer: full, or as much of it as a write filled. With the lock held. */
static void hand_over(aa_stream *s)
{
    u32 frames = s->fill ? s->fill : s->burst;
    if (!mg_voice_enqueue(s->voice, buffer_at(s, s->next), frames * s->frame_bytes)) return;
    s->frames_in[s->next] = frames;
    s->waiting++;
    s->waiting_frames += frames;
    s->written += frames;
    s->next = (s->next + 1) % s->ring;
    s->fill = 0;
}

/*
 * Callback streams: the app fills buffers until as many wait as may. Called with the lock held, which is let go
 * while the app's callback runs: the callback may ask the stream things.
 */
static void refill(aa_stream *s)
{
    while (s->state == ST_STARTED && !s->callback_stopped && s->waiting < s->in_use) {
        u8 *buf = buffer_at(s, s->next);
        i32 result;
        mg_lock_release(&s->lock);
        result = MG_GFN(i32 (*)(aa_stream *, void *, void *, i32), s->b.data_cb)(s, s->b.data_user, buf, (i32)s->burst);
        mg_lock_acquire(&s->lock);
        if (s->closed || s->released || s->state != ST_STARTED) return;
        hand_over(s);
        if (result == CALLBACK_STOP) {
            /* What it gave last is still played; no more is asked for. */
            s->callback_stopped = true;
            set_state(s, ST_STOPPED);
        }
    }
}

/* ------------------------------------------------------- input: the microphone */

/* Whether the stream goes on with the start it was started by. With the lock held. */
static bool in_goes_on(const aa_stream *s, u32 starts)
{
    return !s->closed && !s->released && s->state == ST_STARTED && s->in->starts == starts;
}

/* The microphone asked for, for this stream: its token, or 0 for silence. Not with the lock held: Windows may ask the user. */
static u32 in_listen(const aa_stream *s)
{
    const megler_microphone_host *h = &mg_run_config()->microphone;
    const u32 mic = s->in->silent ? 0 : mg_mic_start(h, s->b.rate, s->b.channels);
    mg_info("audio: the app records through AAudio at %d Hz in %d channel%s: %s", (int)s->b.rate, (int)s->b.channels, s->b.channels == 2 ? "s" : "",
            mic ? "the microphone hears" : "the microphone was refused; the app records silence");
    return mic;
}

/* 16-bit samples in the stream's format. */
static void in_convert(const aa_stream *s, void *to, const i16 *from, u32 samples)
{
    u32 i;
    if (s->b.format == FMT_FLOAT) for (i = 0; i < samples; i++) ((float *)to)[i] = (float)from[i] / 32768.0f;
    else if (s->b.format == FMT_I32) for (i = 0; i < samples; i++) ((i32 *)to)[i] = (i32)((u32)(i32)from[i] << 16);
    else memcpy(to, from, samples * sizeof(i16));
}

/* A callback stream's own thread: each burst that was heard goes to the app's data callback, until that says stop, or the app does. */
static MG_HOSTCB void input_thread(void *arg)
{
    aa_stream *s = (aa_stream *)arg;
    aa_input *in = s->in;
    const u32 burst = s->burst, samples = burst * (u32)s->b.channels;
    const u64 burst_ns = (u64)burst * 1000000000ull / (u32)s->b.rate;
    i16 *heard = (i16 *)mg_alloc(sizeof(i16) * samples);
    void *given = s->b.format == FMT_I16 ? (void *)heard : mg_alloc(sizeof(i32) * samples);
    mg_thread_set_priority(NULL, 2);                       /* (as Android's threads for sound: ndk/mg_audio.c) */
    mg_lock_acquire(&s->lock);
    in->thread = mg_thread_self_id();
    for (;;) {
        u32 starts, mic;
        u64 next, now;
        while (!s->released && s->state != ST_STARTED) mg_cond_wait(&s->cond, &s->lock);
        if (s->released) break;
        starts = in->starts;
        mg_lock_release(&s->lock);
        mic = in_listen(s);
        next = mg_time_monotonic_ns();
        mg_lock_acquire(&s->lock);
        in->mic = mic;
        while (in_goes_on(s, starts)) {
            i32 result;
            u32 got;
            mg_lock_release(&s->lock);
            got = (u32)mg_mic_read(mic, heard, (int)samples, true);
            mg_lock_acquire(&s->lock);
            if (got < samples) {
                /* Nothing to hear (refused, or taken over by another recording): silence, at its pace. */
                memset(heard + got, 0, sizeof(i16) * (samples - got));
                next += burst_ns;
                while (in_goes_on(s, starts) && (now = mg_time_monotonic_ns()) < next) mg_cond_wait_ns(&s->cond, &s->lock, next - now);
                now = mg_time_monotonic_ns();
                if (now > next && now - next > 200000000ull) next = now;
            } else next = mg_time_monotonic_ns();
            if (!in_goes_on(s, starts)) break;
            s->written += burst;
            in->in_callback = true;
            mg_lock_release(&s->lock);
            if (given != (void *)heard) in_convert(s, given, heard, samples);
            result = MG_GFN(i32 (*)(aa_stream *, void *, void *, i32), s->b.data_cb)(s, s->b.data_user, given, (i32)burst);
            mg_lock_acquire(&s->lock);
            in->in_callback = false;
            in->read += burst;
            mg_cond_broadcast(&s->cond);
            if (result == CALLBACK_STOP && in_goes_on(s, starts)) set_state(s, ST_STOPPED);
        }
        in->mic = 0;
        mg_lock_release(&s->lock);
        mg_mic_stop(mic);              /* (nothing, when the app's stop or close already let it go) */
        mg_lock_acquire(&s->lock);
    }
    mg_lock_release(&s->lock);
    if (given != (void *)heard) free(given);
    free(heard);
}

static i32 in_start(aa_stream *s)
{
    aa_input *in = s->in;
    i32 result = AA_OK;
    u32 starts = 0, mic;
    AA_SAY("requestStart of an input stream (from %s)", state_name(s->state));
    mg_lock_acquire(&s->lock);
    if (s->closed || s->released) result = AA_ERROR_INVALID_STATE;
    else if (s->state != ST_STARTED) {
        if (s->b.data_cb && !in->has_thread) {
            /* The app's callback runs on it: a megabyte of stack, as the mixer's thread has for the outputs' callbacks. */
            mg_thread *t = mg_thread_start(input_thread, s, ((size_t)1 << 20) + MG_STACK_FAULT_ROOM, "AAudio input");
            if (t) {
                mg_thread_detach(t);
                in->has_thread = true;
            } else result = AA_ERROR_INTERNAL;
        }
        if (result == AA_OK) {
            starts = ++in->starts;
            set_state(s, ST_STARTED);
        }
    }
    mg_lock_release(&s->lock);
    if (!starts || s->b.data_cb) return result;
    /* One that is read: the microphone hears from here on, and what it hears waits for the app (two seconds of it: mg_mic.h). */
    mic = in_listen(s);
    mg_lock_acquire(&s->lock);
    if (in_goes_on(s, starts)) {
        in->mic = mic;
        in->since = mg_time_monotonic_ns();
        in->silence = 0;
        mic = 0;
    }
    mg_lock_release(&s->lock);
    mg_mic_stop(mic);                  /* (stopped while Windows asked) */
    return AA_OK;
}

/* Stopped, closed or let go: the microphone with it, here and now, which also ends the thread's wait for its sound. */
static void in_stop(aa_stream *s, i32 state, bool gone)
{
    aa_input *in = s->in;
    u32 mic;
    mg_lock_acquire(&s->lock);
    if (gone) s->released = true;
    else if (s->closed || s->released) {
        mg_lock_release(&s->lock);
        return;
    }
    set_state(s, state);
    mic = in->mic;
    if (!s->b.data_cb) in->mic = 0;
    mg_lock_release(&s->lock);
    mg_mic_stop(mic);
    /* The app frees what its callback uses right after a close: it returns when that is not running, unless this is it. */
    mg_lock_acquire(&s->lock);
    while (gone && in->in_callback && in->thread != mg_thread_self_id()) mg_cond_wait(&s->cond, &s->lock);
    mg_lock_release(&s->lock);
}

/* Frames of what was heard: all that were asked for, or what there was within the timeout. */
static i32 in_read(aa_stream *s, void *data, i32 frames, i64 timeout_ns)
{
    aa_input *in = s->in;
    const u32 channels = (u32)s->b.channels;
    const u64 end = mg_time_monotonic_ns() + (timeout_ns > 0 ? (u64)timeout_ns : 0);
    i16 heard[1920];
    i32 done = 0;
    u32 starts;
    mg_lock_acquire(&s->lock);
    starts = in->starts;
    while (done < frames && in_goes_on(s, starts)) {
        const u32 mic = in->mic;
        u32 n = (u32)(frames - done), got;
        u64 now = mg_time_monotonic_ns();
        if (n > (u32)MG_COUNT(heard) / channels) n = (u32)MG_COUNT(heard) / channels;
        if (mic) {
            mg_lock_release(&s->lock);
            got = (u32)mg_mic_read_for(mic, heard, (int)(n * channels), end > now ? end - now : 0) / channels;
            mg_lock_acquire(&s->lock);
            if (!got && mg_mic_waiting(mic) < 0 && in->mic == mic) {
                /* (Another recording of the app's has the microphone now, as on Android: this one hears nothing from here on.) */
                in->mic = 0;
                in->since = mg_time_monotonic_ns();
                in->silence = 0;
                continue;
            }
        } else {
            const u64 passed = (now - in->since) * (u32)s->b.rate / 1000000000ull;
            got = passed > in->silence ? (u32)(passed - in->silence) : 0;
            if (got > n) got = n;
            memset(heard, 0, sizeof(i16) * got * channels);
            in->silence += got;
            if (got < n && now < end) {
                const u64 wait = (u64)(n - got) * 1000000000ull / (u32)s->b.rate + 1;
                mg_cond_wait_ns(&s->cond, &s->lock, wait < end - now ? wait : end - now);
            }
        }
        in_convert(s, (u8 *)data + (size_t)done * s->frame_bytes, heard, got * channels);
        done += (i32)got;
        in->read += got;
        if (got < n && mg_time_monotonic_ns() >= end) break;
    }
    mg_lock_release(&s->lock);
    return done;
}

/* Frames heard since it was opened: those the app was given, and those that wait for it. */
static u64 in_heard(aa_stream *s)
{
    int waiting;
    if (s->b.data_cb) return s->written;
    waiting = mg_mic_waiting(s->in->mic);
    return s->in->read + (waiting > 0 ? (u32)waiting / (u32)s->b.channels : 0);
}

static i32 open_input(const aa_builder *b, i32 rate, i32 channels, i32 format, aa_stream **out)
{
    aa_stream *s;
    const int use = mg_mic_asks ? mg_mic_asks() : 0;
    if (!mg_run_config()->microphone.start) {
        mg_note_once("aaudio: an input stream was asked for; there is no microphone here, and the app is told it is unavailable");
        return AA_ERROR_UNAVAILABLE;
    }
    if (use < 0) {
        mg_info("aaudio: the app has no permission to record (RECORD_AUDIO): its input stream is refused");
        return AA_ERROR_INTERNAL;
    }
    if (channels > 2) return AA_ERROR_OUT_OF_RANGE;
    s = (aa_stream *)mg_alloc(sizeof(*s));
    s->in = (aa_input *)mg_alloc(sizeof(*s->in));
    s->in->silent = use > 0;
    s->b = *b;
    s->b.channels = channels;
    s->b.format = format;
    s->b.rate = rate;
    s->frame_bytes = (u32)channels * (format == FMT_I16 ? 2u : 4u);
    s->ring = AA_BUFFERS;
    s->burst = b->frames_per_callback > 0 ? (u32)b->frames_per_callback : (u32)rate / 100;
    if (s->burst < 16) s->burst = 16;
    if (s->burst > (u32)rate) s->burst = (u32)rate;
    s->in_use = AA_DEFAULT_IN_USE;
    mg_lock_init(&s->lock);
    mg_cond_init(&s->cond);
    s->state = ST_OPEN;
    mg_info("aaudio: input stream %d Hz, %d channels, %s, %s, %u frames a burst", (int)rate, (int)channels, format_name(format),
            b->data_cb ? "given to its callback" : "read", (unsigned)s->burst);
    *out = s;
    return AA_OK;
}

static i32 open_stream(aa_builder *b, aa_stream **out, bool java)
{
    aa_stream *s;
    i32 channels, format, rate;
    if (!b || !out) return AA_ERROR_NULL;
    *out = NULL;
    channels = b->channels;
    if (!channels && b->channel_mask) {
        u32 m = (u32)b->channel_mask;
        for (channels = 0; m; m &= m - 1) channels++;
    }
    if (!channels) channels = 2;
    format = b->format ? b->format : FMT_I16;
    rate = b->rate ? b->rate : MG_AUDIO_RATE;
    if (!java)
        AA_SAY("openStream: %s, %d Hz, %d channels, %s, %s, %d frames per callback, capacity %d frames, performance mode %d",
               b->direction == DIR_INPUT ? "input" : "output", (int)rate, (int)channels, format_name(format), b->data_cb ? "a data callback" : "written",
               (int)b->frames_per_callback, (int)b->capacity, (int)b->performance);
    if (b->direction != DIR_OUTPUT && b->direction != DIR_INPUT) return AA_ERROR_ILLEGAL_ARGUMENT;
    if (format != FMT_I16 && format != FMT_FLOAT && format != FMT_I32) {
        mg_note_once("aaudio: a stream in %s samples was asked for; only 16-bit, 32-bit and float are mixed", format_name(format));
        return AA_ERROR_INVALID_FORMAT;
    }
    if (rate < (java ? 4000 : 8000) || rate > 192000) return AA_ERROR_INVALID_RATE;     /* (AudioTrack goes down to 4000 Hz) */
    if (channels > 8) return AA_ERROR_OUT_OF_RANGE;
    if (b->direction == DIR_INPUT) return open_input(b, rate, channels, format, out);
    s = (aa_stream *)mg_alloc(sizeof(*s));
    s->b = *b;
    s->b.channels = channels;
    s->b.format = format;
    s->b.rate = rate;
    s->frame_bytes = (u32)channels * (format == FMT_I16 ? 2u : 4u);
    s->voice = mg_voice_create(rate, channels, format == FMT_I16 ? 16 : 32, format == FMT_FLOAT);
    if (!s->voice) {
        free(s);
        return AA_ERROR_INVALID_FORMAT;
    }
    s->ring = java ? AA_JAVA_BUFFERS : AA_BUFFERS;
    s->burst = b->frames_per_callback > 0 ? (u32)b->frames_per_callback : (u32)rate / 100;
    if (s->burst < 16) s->burst = 16;
    if (s->burst > (u32)rate) s->burst = (u32)rate;
    s->in_use = AA_DEFAULT_IN_USE;
    if (b->capacity > 0) {
        u32 n = ((u32)b->capacity + s->burst - 1) / s->burst;
        s->in_use = n < 2 ? 2 : n > s->ring - 1 ? s->ring - 1 : n;
    }
    s->mem = (u8 *)mg_alloc((size_t)s->ring * s->burst * s->frame_bytes);
    mg_lock_init(&s->lock);
    mg_cond_init(&s->cond);
    s->state = ST_OPEN;
    s->java = java;
    s->gain_l = s->gain_r = 1;
    s->gain_max = -1; /* never set by the app */
    mg_voice_set_done(s->voice, voice_done, s);
    if (java) mg_info("audio: a Java track, %d Hz, %d channels", (int)rate, (int)channels);
    else
        mg_info("aaudio: stream %d Hz, %d channels, %s, %s, %u frames a burst", (int)rate, (int)channels, format_name(format),
                b->data_cb ? "fed by its callback" : "written to", (unsigned)s->burst);
    *out = s;
    return AA_OK;
}

static i32 AAudioStreamBuilder_openStream(aa_builder *b, aa_stream **out) { return open_stream(b, out, false); }

static i32 AAudioStream_requestStart(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    if (s->in) return in_start(s);
    mg_lock_acquire(&s->lock);
    if (s->closed || s->released) {
        mg_lock_release(&s->lock);
        return AA_ERROR_INVALID_STATE;
    }
    if (!s->java) AA_SAY("requestStart (from %s)", state_name(s->state));
    s->callback_stopped = false;
    set_state(s, ST_STARTED);
    /* A callback stream starts on silence, as many buffers as may wait: the mixer asks for the first real one when the first of them has played. */
    if (s->b.data_cb)
        while (s->waiting < s->in_use) {
            memset(buffer_at(s, s->next), 0, (size_t)s->burst * s->frame_bytes);
            hand_over(s);
        }
    mg_lock_release(&s->lock);
    mg_voice_set_playing(s->voice, true);
    return AA_OK;
}

/* (Pause and flush are an output's: Android answers an input stream so too.) */
static i32 AAudioStream_requestPause(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    if (s->in) return AA_ERROR_UNIMPLEMENTED;
    mg_voice_set_playing(s->voice, false);
    mg_lock_acquire(&s->lock);
    if (!s->closed && !s->released) set_state(s, ST_PAUSED);
    mg_lock_release(&s->lock);
    return AA_OK;
}

/* What waits to be played, and what is half filled, is gone. With the lock held. */
static void drop_queued(aa_stream *s)
{
    mg_voice_clear(s->voice);
    s->waiting = 0;
    s->waiting_frames = 0;
    s->fill = 0;
    s->begun = false;
    s->generation++;
    mg_cond_broadcast(&s->cond);
}

static i32 AAudioStream_requestFlush(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    if (s->in) return AA_ERROR_UNIMPLEMENTED;
    mg_lock_acquire(&s->lock);
    if (s->state == ST_STARTED || s->closed || s->released) {
        mg_lock_release(&s->lock);
        return AA_ERROR_INVALID_STATE;
    }
    drop_queued(s);
    set_state(s, ST_FLUSHED);
    mg_lock_release(&s->lock);
    return AA_OK;
}

/*
 * The stream stops, as AAudio's requestStop and AudioTrack.stop have it: what an app wrote into one that plays is heard to its end, and
 * then it rests; one that is paused drops it. (Dropped at every stop until 2026-12-26: an app writes the last of a sound and stops the track at
 * once, as ExoPlayer does at a film's or a message's end, and the last half second of it -- the track's buffer -- was never heard.)
 */
static void stop_stream(aa_stream *s)
{
    mg_lock_acquire(&s->lock);
    if (!s->closed && !s->released) {
        /* (An AudioTrack never started keeps what was written into it: its stop does nothing.) */
        const bool never = s->java && s->state == ST_OPEN;
        if (s->state == ST_STARTED) mg_voice_play_out(s->voice);
        else if (s->state != ST_STOPPED && !never) drop_queued(s);
        s->begun = false;
        if (!never) set_state(s, ST_STOPPED);
    }
    mg_lock_release(&s->lock);
}

static i32 AAudioStream_requestStop(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    if (s->in) in_stop(s, ST_STOPPED, false);
    else stop_stream(s);
    return AA_OK;
}

/* The mixer lets the stream go and its buffers are freed; the record stays (see the top). */
static void let_go(aa_stream *s, i32 state)
{
    bool first;
    if (s->in) {
        in_stop(s, state, true);
        return;
    }
    mg_lock_acquire(&s->lock);
    first = !s->released;
    s->released = true;
    set_state(s, state);
    mg_lock_release(&s->lock);
    if (!first) return;
    mg_voice_destroy(s->voice);
    mg_lock_acquire(&s->lock);
    s->waiters++;
    while (s->busy) mg_cond_wait(&s->cond, &s->lock);
    s->waiters--;
    mg_lock_release(&s->lock);
    free(s->mem);
    s->mem = NULL;
}

/* Android 11: the stream's resources go, the handle stays until close. */
static i32 AAudioStream_release(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    let_go(s, ST_CLOSING);
    return AA_OK;
}

static i32 AAudioStream_close(aa_stream *s)
{
    if (!s) return AA_ERROR_NULL;
    if (!s->java) AA_SAY("close");
    let_go(s, ST_CLOSED);
    mg_lock_acquire(&s->lock);
    s->closed = true;
    mg_lock_release(&s->lock);
    return AA_OK;
}

static i32 AAudioStream_getState(aa_stream *s) { return s ? s->state : ST_UNINITIALIZED; }

static i32 AAudioStream_waitForStateChange(aa_stream *s, i32 input, i32 *next, i64 timeout_ns)
{
    u64 end;
    i32 result = AA_OK;
    if (!s) return AA_ERROR_NULL;
    end = mg_time_monotonic_ns() + (timeout_ns > 0 ? (u64)timeout_ns : 0);
    mg_lock_acquire(&s->lock);
    while (s->state == input) {
        u64 now = mg_time_monotonic_ns();
        if (now >= end) {
            result = AA_ERROR_TIMEOUT;
            break;
        }
        s->waiters++;
        mg_cond_wait_ns(&s->cond, &s->lock, end - now);
        s->waiters--;
    }
    if (next) *next = s->state;
    mg_lock_release(&s->lock);
    return result;
}

/*
 * Whether a write waits for room: as many buffers wait to be played as may. A Java track counts frames instead, as
 * AudioTrack's size does -- as many wait as it holds -- since each of the app's writes ends a buffer: a track written a
 * little at a time held a few of its hundred milliseconds, and the mixer ran dry whenever its writer was late.
 */
static bool stream_full(const aa_stream *s)
{
    if (s->java) return s->waiting_frames + s->fill >= s->limit || (!s->fill && s->waiting >= s->ring - 1);
    if (s->fill) return false;
    return s->waiting >= s->in_use;
}

/*
 * Frames into the ring: as many as there is room for, waiting while every buffer waits to be played -- up to the
 * timeout, or with `forever` until there is room. A buffer goes to the mixer when it is full, and what is left in one
 * at the end goes as it is. Only a playing stream makes room: before the start (priming) or when paused, a write takes
 * what fits and returns, and one that waits when the stream is paused, stopped or flushed returns with what it took --
 * AAudio's, and AudioTrack's as Android's (AudioTrack::obtainBuffer is non-blocking unless the track is active, and
 * pause() interrupts a write that waits). AudioTrack's writes waited for the play whatever the state: a player's thread
 * that wrote into its paused track, or wrote as another paused it, stood there until the track played again --
 * TikTok Lite's paused players kept for a swipe back, whose stuck writer held the feed's next clip up for good
 * (0.1.0.919). (A static track's own thread waits for its play itself: AudioTrack.startStatic.) How many frames were
 * taken. Of a Java track that does not play, a buffer not full yet waits for the next write or for the play: an app that
 * writes its sound a little at a time before it plays it has all of it in, as many frames as the track holds.
 */
static i32 stream_write(aa_stream *s, const void *data, i32 frames, i64 timeout_ns, bool forever)
{
    const u8 *from = (const u8 *)data;
    u64 end = mg_time_monotonic_ns() + (timeout_ns > 0 ? (u64)timeout_ns : 0);
    u32 generation;
    i32 done = 0;
    mg_lock_acquire(&s->lock);
    generation = s->generation;
    while (done < frames && !s->closed && !s->released && s->generation == generation) {
        u32 n;
        if (stream_full(s)) {
            u64 now = mg_time_monotonic_ns();
            if (forever) {
                if (s->state != ST_STARTED) break;
                s->waiters++;
                mg_cond_wait_ns(&s->cond, &s->lock, 100000000ull);
                s->waiters--;
                continue;
            }
            if (s->state != ST_STARTED || now >= end) break;
            s->waiters++;
            mg_cond_wait_ns(&s->cond, &s->lock, end - now);
            s->waiters--;
            continue;
        }
        n = s->burst - s->fill;
        if (n > (u32)(frames - done)) n = (u32)(frames - done);
        if (s->java && n > s->limit - s->waiting_frames - s->fill) n = s->limit - s->waiting_frames - s->fill;
        memcpy(buffer_at(s, s->next) + (size_t)s->fill * s->frame_bytes, from + (size_t)done * s->frame_bytes, (size_t)n * s->frame_bytes);
        s->fill += n;
        done += (i32)n;
        if (s->fill == s->burst) hand_over(s);
    }
    if (s->fill && !s->closed && !s->released && (!s->java || s->state == ST_STARTED)) hand_over(s);
    mg_lock_release(&s->lock);
    return done;
}

static i32 AAudioStream_write(aa_stream *s, const void *data, i32 frames, i64 timeout_ns)
{
    if (!s || !data) return AA_ERROR_NULL;
    if (frames < 0) return AA_ERROR_ILLEGAL_ARGUMENT;
    if (s->in) return AA_ERROR_ILLEGAL_ARGUMENT;
    if (s->b.data_cb || s->closed || s->released) return AA_ERROR_INVALID_STATE;     /* a callback stream is not written to */
    return stream_write(s, data, frames, timeout_ns, false);
}

static i32 AAudioStream_read(aa_stream *s, void *data, i32 frames, i64 timeout_ns)
{
    if (!s || !data) return AA_ERROR_NULL;
    if (frames < 0 || !s->in) return AA_ERROR_ILLEGAL_ARGUMENT;
    if (s->b.data_cb || s->state != ST_STARTED) return AA_ERROR_INVALID_STATE;       /* ... nor is it read */
    return in_read(s, data, frames, timeout_ns);
}

static i32 AAudioStream_setBufferSizeInFrames(aa_stream *s, i32 frames)
{
    u32 n;
    if (!s) return AA_ERROR_NULL;
    if (frames < 0) return AA_ERROR_ILLEGAL_ARGUMENT;
    n = ((u32)frames + s->burst - 1) / s->burst;
    mg_lock_acquire(&s->lock);
    s->in_use = n < 2 ? 2 : n > s->ring - 1 ? s->ring - 1 : n;
    mg_lock_release(&s->lock);
    return (i32)(s->in_use * s->burst);
}

static i32 AAudioStream_getBufferSizeInFrames(aa_stream *s) { return s ? (i32)(s->in_use * s->burst) : AA_ERROR_NULL; }
static i32 AAudioStream_getFramesPerBurst(aa_stream *s) { return s ? (i32)s->burst : AA_ERROR_NULL; }
static i32 AAudioStream_getBufferCapacityInFrames(aa_stream *s) { return s ? (i32)((s->ring - 1) * s->burst) : AA_ERROR_NULL; }
static i32 AAudioStream_getFramesPerDataCallback(aa_stream *s) { return s ? s->b.frames_per_callback : AA_ERROR_NULL; }
static i32 AAudioStream_getXRunCount(aa_stream *s) { return s ? (i32)s->xruns : AA_ERROR_NULL; }
static i32 AAudioStream_getSampleRate(aa_stream *s) { return s ? s->b.rate : AA_ERROR_NULL; }
static i32 AAudioStream_getChannelCount(aa_stream *s) { return s ? s->b.channels : AA_ERROR_NULL; }
/*
 * The device the stream is routed to, as AudioDeviceInfo.getId numbers it (the framework's megler.AudioOutput): an output's
 * is the output sound goes to now -- the phone's loudspeaker (2), or headphones, Bluetooth... with the core's id of them
 * (mg_audio_output_read) -- and an input's the phone's microphone (15). It was 1, the earpiece, for every stream.
 */
static i32 AAudioStream_getDeviceId(aa_stream *s)
{
    mg_audio_output o;
    if (!s) return AA_ERROR_NULL;
    if (s->b.direction == DIR_INPUT) return 15;
    mg_audio_output_read(&o);
    return o.id;
}
static i32 AAudioStream_getFormat(aa_stream *s) { return s ? s->b.format : AA_ERROR_NULL; }
static i32 AAudioStream_getSharingMode(aa_stream *s) { return s ? 1 : AA_ERROR_NULL; }
static i32 AAudioStream_getPerformanceMode(aa_stream *s) { return s ? s->b.performance : AA_ERROR_NULL; }
static i32 AAudioStream_getDirection(aa_stream *s) { return s ? s->b.direction : AA_ERROR_NULL; }
static i32 AAudioStream_getSessionId(aa_stream *s) { return s ? s->b.session : AA_ERROR_NULL; }
static i32 AAudioStream_getUsage(aa_stream *s) { return s ? s->b.usage : AA_ERROR_NULL; }
static i32 AAudioStream_getContentType(aa_stream *s) { return s ? s->b.content : AA_ERROR_NULL; }
static i32 AAudioStream_getInputPreset(aa_stream *s) { return s ? s->b.preset : AA_ERROR_NULL; }
static i32 AAudioStream_getAllowedCapturePolicy(aa_stream *s) { return s ? s->b.policy : AA_ERROR_NULL; }
static bool AAudioStream_isPrivacySensitive(aa_stream *s) { return s && s->b.privacy; }
static u32 AAudioStream_getChannelMask(aa_stream *s) { return s && s->b.channels == 1 ? 1u : 3u; }  /* MONO, STEREO */
static i32 AAudioStream_getSpatializationBehavior(aa_stream *s) { return s ? s->b.spatialization : AA_ERROR_NULL; }
static bool AAudioStream_isContentSpatialized(aa_stream *s) { return s && s->b.spatialized; }
static bool AAudioStream_isMMapUsed(aa_stream *s) { (void)s; return false; }
/* Android 14: what the output itself is, which is the mixer's. */
static i32 AAudioStream_getHardwareChannelCount(aa_stream *s) { return s ? 2 : AA_ERROR_NULL; }
static i32 AAudioStream_getHardwareSampleRate(aa_stream *s) { return s ? MG_AUDIO_RATE : AA_ERROR_NULL; }
static i32 AAudioStream_getHardwareFormat(aa_stream *s) { return s ? FMT_I16 : AA_ERROR_NULL; }

/* (Of an input stream the microphone writes, and the app reads.) */
static i64 AAudioStream_getFramesWritten(aa_stream *s) { return !s ? AA_ERROR_NULL : s->in ? (i64)in_heard(s) : (i64)(s->written + s->fill); }
static i64 AAudioStream_getFramesRead(aa_stream *s) { return s && s->in ? (i64)s->in->read : s && s->voice && !s->released ? (i64)mg_voice_position(s->voice) : 0; }

/* Where playing has got to and when: the frames the mixer has taken, now. Only while started, as on Android. */
static i32 AAudioStream_getTimestamp(aa_stream *s, i32 clock, i64 *frame, i64 *time_ns)
{
    (void)clock;
    if (!s || !frame || !time_ns) return AA_ERROR_NULL;
    if (s->state != ST_STARTED || s->released) return AA_ERROR_INVALID_STATE;
    /* (The frame that is heard now, as Android's says: what is mixed is heard some time after. An input's: the last one the microphone heard.) */
    *frame = s->in ? (i64)in_heard(s) : (i64)mg_voice_heard(s->voice);
    *time_ns = (i64)mg_time_monotonic_ns();
    return AA_OK;
}

static const char *AAudio_convertStreamStateToText(i32 state) { return state_name(state); }

static const char *AAudio_convertResultToText(i32 r)
{
    switch (r) {
    case AA_OK: return "AAUDIO_OK";
    case -899: return "AAUDIO_ERROR_DISCONNECTED";
    case AA_ERROR_ILLEGAL_ARGUMENT: return "AAUDIO_ERROR_ILLEGAL_ARGUMENT";
    case -896: return "AAUDIO_ERROR_INTERNAL";
    case AA_ERROR_INVALID_STATE: return "AAUDIO_ERROR_INVALID_STATE";
    case AA_ERROR_INVALID_HANDLE: return "AAUDIO_ERROR_INVALID_HANDLE";
    case AA_ERROR_UNIMPLEMENTED: return "AAUDIO_ERROR_UNIMPLEMENTED";
    case AA_ERROR_UNAVAILABLE: return "AAUDIO_ERROR_UNAVAILABLE";
    case -888: return "AAUDIO_ERROR_NO_FREE_HANDLES";
    case -887: return "AAUDIO_ERROR_NO_MEMORY";
    case AA_ERROR_NULL: return "AAUDIO_ERROR_NULL";
    case AA_ERROR_TIMEOUT: return "AAUDIO_ERROR_TIMEOUT";
    case -884: return "AAUDIO_ERROR_WOULD_BLOCK";
    case AA_ERROR_INVALID_FORMAT: return "AAUDIO_ERROR_INVALID_FORMAT";
    case AA_ERROR_OUT_OF_RANGE: return "AAUDIO_ERROR_OUT_OF_RANGE";
    case -881: return "AAUDIO_ERROR_NO_SERVICE";
    case AA_ERROR_INVALID_RATE: return "AAUDIO_ERROR_INVALID_RATE";
    default: return "Unrecognized AAudio error.";
    }
}

/* Hidden, but looked up by name by some apps: never the memory-mapped path, which there is not. */
static i32 AAudio_getMMapPolicy(void) { return 1; }  /* AAUDIO_POLICY_NEVER */
static i32 AAudio_setMMapPolicy(i32 policy)
{
    (void)policy;
    return AA_OK;
}

/* ------------------------------------------------- written streams for Java */

mg_pcm *mg_pcm_open(int rate, int channels, int format, int buffer_ms)
{
    aa_builder *b = NULL;
    aa_stream *s = NULL;
    AAudio_createStreamBuilder(&b);
    b->rate = rate;
    b->channels = channels;
    b->format = format == 2 ? FMT_FLOAT : FMT_I16;
    open_stream(b, &s, true);
    AAudioStreamBuilder_delete(b);
    if (s) {
        AAudioStream_setBufferSizeInFrames(s, rate * buffer_ms / 1000);
        s->limit = s->in_use * s->burst;
    }
    return s;
}

int mg_pcm_buffer(mg_pcm *p, int frames)
{
    u32 most, held;
    if (!p || frames <= 0) return 0;
    mg_lock_acquire(&p->lock);
    /*
     * As many as the app asks for, up to the four megabytes Android's audio service has for an app's tracks. One nothing has been written to yet gets a ring of larger buffers
     * where its own hold less: they held 63 hundredths of a second at the most whatever was asked for, and a sound written whole before it was played was cut off there (until
     * 2026-12-29).
     */
    most = (4u << 20) / p->frame_bytes;
    if ((u32)frames > most) frames = (int)most;
    if ((u32)frames > (p->ring - 1) * p->burst && !p->written && !p->waiting && !p->fill && !p->closed && !p->released) {
        const u32 burst = ((u32)frames + p->ring - 2) / (p->ring - 1);
        u8 *mem = (u8 *)mg_try_alloc((size_t)p->ring * burst * p->frame_bytes);
        if (mem) {
            free(p->mem);
            p->mem = mem;
            p->burst = burst;
        }
    }
    most = (p->ring - 1) * p->burst;
    p->limit = held = (u32)frames < most ? (u32)frames : most;
    mg_lock_release(&p->lock);
    mg_info("audio: the Java track holds %d frames (%d ms), %d asked for", (int)held, (int)((i64)held * 1000 / p->b.rate), frames);
    return (int)held;
}

void mg_pcm_first(mg_pcm *p, int frames)
{
    if (p) p->first = frames > 0 ? (u32)frames : 0;
}

int mg_pcm_write(mg_pcm *p, const void *frames, int count, bool wait)
{
    if (!p || !frames || count <= 0 || p->closed || p->released) return 0;
    if (p->java && p->b.format == FMT_I16) {
        const i16 *x = (const i16 *)frames;
        i32 i, n = count * p->b.channels, peak = p->peak_in;
        for (i = 0; i < n; i++) {
            const i32 a = x[i] < 0 ? -(i32)x[i] : (i32)x[i];
            if (a > peak) peak = a;
        }
        p->peak_in = peak > 32767 ? 32767 : peak;
    }
    return stream_write(p, frames, count, 0, wait);
}

/* What was written to a track that did not play and does not fill a buffer (stream_write) goes to the mixer now. */
static void play_rest(mg_pcm *p)
{
    mg_lock_acquire(&p->lock);
    if (p->fill && !p->closed && !p->released) hand_over(p);
    mg_lock_release(&p->lock);
}

void mg_pcm_play(mg_pcm *p, bool play)
{
    if (!p) return;
    if (play) {
        p->starts++;
        play_rest(p);
        /* (Paused and played again it goes on with what it has, as Android's does.) */
        if (!p->begun && p->first && p->voice && !p->released) mg_voice_fill_first(p->voice, p->first);
        p->begun = true;
        AAudioStream_requestStart(p);
        play_rest(p);                  /* (what a write of another thread's left just before the state changed) */
    } else AAudioStream_requestPause(p);
}

void mg_pcm_flush(mg_pcm *p)
{
    if (!p) return;
    mg_lock_acquire(&p->lock);
    if (!p->closed && !p->released) drop_queued(p);
    mg_lock_release(&p->lock);
}

u64 mg_pcm_stop(mg_pcm *p)
{
    u64 end = 0;
    if (!p) return 0;
    stop_stream(p);
    mg_lock_acquire(&p->lock);
    if (!p->closed && !p->released) end = mg_voice_end(p->voice);
    mg_lock_release(&p->lock);
    return end;
}

bool mg_pcm_speed(mg_pcm *p, int rate, float speed, float pitch)
{
    bool ok = false;
    if (!p) return false;
    mg_lock_acquire(&p->lock);
    if (!p->closed && !p->released && (ok = mg_voice_set_speed(p->voice, speed, pitch))) mg_voice_set_rate(p->voice, rate);
    mg_lock_release(&p->lock);
    return ok;
}

void mg_pcm_volume(mg_pcm *p, float left, float right)
{
    if (!p) return;
    p->gain_l = left;
    p->gain_r = right;
    if (left > p->gain_max) p->gain_max = left;
    if (right > p->gain_max) p->gain_max = right;
    if (p->voice && !p->released) mg_voice_set_gains(p->voice, left, right);
}

void mg_pcm_stream(mg_pcm *p, int stream)
{
    if (p && p->voice && !p->released) mg_voice_set_stream(p->voice, stream);
}

void mg_pcm_session(mg_pcm *p, int session)
{
    if (p && p->voice && !p->released) mg_voice_set_session(p->voice, session);
}

u64 mg_pcm_position(mg_pcm *p) { return p && p->voice && !p->released ? mg_voice_position(p->voice) : 0; }
u64 mg_pcm_heard(mg_pcm *p) { return p && p->voice && !p->released ? mg_voice_heard(p->voice) : 0; }
u32 mg_pcm_dry(mg_pcm *p) { return p ? p->xruns : 0; }
int mg_pcm_pending(mg_pcm *p) { return p && !p->released ? (int)(p->waiting_frames + p->fill + mg_voice_held(p->voice)) : 0; }

void mg_pcm_close(mg_pcm *p)
{
    if (!p) return;
    /* (How often its sound broke off: the mixer found nothing of it while it played, its last frames' end included.) */
    /* (And whether it was ever started, how far it played, and its volume: a track never started or set to silence is the app's
       doing -- a player that never got going, a video that plays muted.) */
    if (p->java && p->written)
        mg_info("audio: a Java track closed: %llu frames written, %llu played, started %u times, it ran dry %u times while playing; "
                "its volume %.2f/%.2f%s; the loudest sample written %d of 32767; Android's stream %d, at a gain of %.3f",
                (unsigned long long)p->written,
                (unsigned long long)(p->voice && !p->released ? mg_voice_position(p->voice) : 0), (unsigned)p->starts, (unsigned)p->xruns, (double)p->gain_l, (double)p->gain_r,
                p->gain_max < 0 ? " (never set)" : p->gain_max == 0 ? " (never above silence)" : "", (int)p->peak_in,
                p->voice ? mg_voice_stream(p->voice) : 3, (double)mg_audio_stream_gain_of(p->voice ? mg_voice_stream(p->voice) : 3));
    AAudioStream_close(p);
}

#define D(fn) { #fn, (void *)(fn) }
static const mg_sym g_tab[] = {
    D(AAudio_createStreamBuilder), D(AAudio_convertResultToText), D(AAudio_convertStreamStateToText), D(AAudio_getMMapPolicy),
    D(AAudio_setMMapPolicy),
    D(AAudioStreamBuilder_setDeviceId), D(AAudioStreamBuilder_setSampleRate), D(AAudioStreamBuilder_setChannelCount),
    D(AAudioStreamBuilder_setSamplesPerFrame), D(AAudioStreamBuilder_setFormat), D(AAudioStreamBuilder_setSharingMode),
    D(AAudioStreamBuilder_setDirection), D(AAudioStreamBuilder_setBufferCapacityInFrames), D(AAudioStreamBuilder_setPerformanceMode),
    D(AAudioStreamBuilder_setUsage), D(AAudioStreamBuilder_setContentType), D(AAudioStreamBuilder_setInputPreset),
    D(AAudioStreamBuilder_setSessionId), D(AAudioStreamBuilder_setAllowedCapturePolicy), D(AAudioStreamBuilder_setFramesPerDataCallback),
    D(AAudioStreamBuilder_setChannelMask), D(AAudioStreamBuilder_setSpatializationBehavior), D(AAudioStreamBuilder_setPrivacySensitive),
    D(AAudioStreamBuilder_setIsContentSpatialized), D(AAudioStreamBuilder_setDataCallback), D(AAudioStreamBuilder_setErrorCallback),
    D(AAudioStreamBuilder_setPackageName), { "AAudioStreamBuilder_setAttributionTag", (void *)AAudioStreamBuilder_setPackageName },
    D(AAudioStreamBuilder_openStream), D(AAudioStreamBuilder_delete),
    D(AAudioStream_release), D(AAudioStream_close), D(AAudioStream_requestStart), D(AAudioStream_requestPause), D(AAudioStream_requestFlush),
    D(AAudioStream_requestStop), D(AAudioStream_getState), D(AAudioStream_waitForStateChange), D(AAudioStream_read), D(AAudioStream_write),
    D(AAudioStream_setBufferSizeInFrames), D(AAudioStream_getBufferSizeInFrames), D(AAudioStream_getFramesPerBurst),
    D(AAudioStream_getBufferCapacityInFrames), D(AAudioStream_getFramesPerDataCallback), D(AAudioStream_getXRunCount),
    D(AAudioStream_getSampleRate), D(AAudioStream_getChannelCount), { "AAudioStream_getSamplesPerFrame", (void *)AAudioStream_getChannelCount },
    D(AAudioStream_getDeviceId), D(AAudioStream_getFormat), D(AAudioStream_getSharingMode), D(AAudioStream_getPerformanceMode),
    D(AAudioStream_getDirection), D(AAudioStream_getFramesWritten), D(AAudioStream_getFramesRead), D(AAudioStream_getSessionId),
    D(AAudioStream_getTimestamp), D(AAudioStream_getUsage), D(AAudioStream_getContentType), D(AAudioStream_getInputPreset),
    D(AAudioStream_getAllowedCapturePolicy), D(AAudioStream_isPrivacySensitive), D(AAudioStream_getChannelMask),
    D(AAudioStream_getSpatializationBehavior), D(AAudioStream_isContentSpatialized), D(AAudioStream_isMMapUsed),
    D(AAudioStream_getHardwareChannelCount), D(AAudioStream_getHardwareSampleRate), D(AAudioStream_getHardwareFormat),
    MG_END
};
#undef D

const mg_sym *mg_aaudio_table(void) { return g_tab; }
