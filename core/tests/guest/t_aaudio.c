/*
 * AAudio as an app that decodes its own sound uses it: libaaudio.so opened by
 * name and its functions looked up, as Spotify's native core does; and the
 * OpenSL ES way its Oboe takes where AAudio is not chosen. Run by
 * core/tests/mg_tests.c, which reads the results t_aaudio_run and
 * t_opensl_oboe_run fill in; and SoLoud's own way of OpenSL ES, t_opensl_soloud_run.
 */
#include <stdint.h>

void *dlopen(const char *, int);
void *dlsym(void *, const char *);
int usleep(unsigned);
int strcmp(const char *, const char *);

typedef struct AAudioStreamBuilder AAudioStreamBuilder;
typedef struct AAudioStream AAudioStream;
typedef int32_t (*data_cb_t)(AAudioStream *, void *, void *, int32_t);

static int32_t (*createStreamBuilder)(AAudioStreamBuilder **);
static void (*setSampleRate)(AAudioStreamBuilder *, int32_t);
static void (*setChannelCount)(AAudioStreamBuilder *, int32_t);
static void (*setFormat)(AAudioStreamBuilder *, int32_t);
static void (*setDirection)(AAudioStreamBuilder *, int32_t);
static void (*setDataCallback)(AAudioStreamBuilder *, data_cb_t, void *);
static int32_t (*openStream)(AAudioStreamBuilder *, AAudioStream **);
static int32_t (*deleteBuilder)(AAudioStreamBuilder *);
static int32_t (*requestStart)(AAudioStream *);
static int32_t (*requestStop)(AAudioStream *);
static int32_t (*requestPause)(AAudioStream *);
static int32_t (*requestFlush)(AAudioStream *);
static int32_t (*closeStream)(AAudioStream *);
static int32_t (*getState)(AAudioStream *);
static int32_t (*waitForStateChange)(AAudioStream *, int32_t, int32_t *, int64_t);
static int32_t (*writeStream)(AAudioStream *, const void *, int32_t, int64_t);
static int32_t (*getFramesPerBurst)(AAudioStream *);
static int32_t (*getSampleRate)(AAudioStream *);
static int32_t (*getFormat)(AAudioStream *);
static int64_t (*getFramesWritten)(AAudioStream *);
static int64_t (*getFramesRead)(AAudioStream *);
static int32_t (*getTimestamp)(AAudioStream *, int32_t, int64_t *, int64_t *);
static int32_t (*readStream)(AAudioStream *, void *, int32_t, int64_t);
static int32_t (*getDirection)(AAudioStream *);
static int32_t (*getInputPreset)(AAudioStream *);
static const char *(*resultToText)(int32_t);

static volatile int g_calls, g_stop_after;
static volatile int g_wrong_frames;

static int32_t fill(AAudioStream *stream, void *user, void *data, int32_t frames)
{
    float *out = (float *)data;
    int32_t i;
    (void)user;
    if (frames != getFramesPerBurst(stream)) g_wrong_frames++;
    for (i = 0; i < frames * 2; i++) out[i] = 0.25f;
    g_calls++;
    return g_stop_after && g_calls >= g_stop_after ? 1 : 0;   /* AAUDIO_CALLBACK_RESULT_STOP */
}

#define LOOK(var, name) (var = (__typeof__(var))dlsym(lib, name)) != 0

static AAudioStream *open_with(int32_t rate, int32_t channels, int32_t format, int32_t direction, data_cb_t cb, int32_t *result)
{
    AAudioStreamBuilder *b = 0;
    AAudioStream *s = 0;
    createStreamBuilder(&b);
    setSampleRate(b, rate);
    setChannelCount(b, channels);
    setFormat(b, format);
    setDirection(b, direction);
    if (cb) setDataCallback(b, cb, 0);
    *result = openStream(b, &s);
    deleteBuilder(b);
    return s;
}

/*
 * r[0]  every function was found                    r[1]  the callback stream opened (0)
 * r[2]  its burst in frames                         r[3]  its rate and format: 48000 * 10 + 2 (float)
 * r[4]  the state after start and waiting (4)       r[5]  callbacks in 300 ms
 * r[6]  callbacks of another size than the burst    r[7]  frames read, more than 0
 * r[8]  getTimestamp while started (0)              r[9]  the state after stop (10)
 * r[10] callbacks after stop, in 100 ms             r[11] the written stream: frames taken of 22050
 * r[12] milliseconds that took                      r[13] a full stream written with no wait: frames taken
 * r[14] an input stream's open (-889)               r[15] a 24-bit packed one's (-883)
 * r[16] a callback stream that stops itself: its state (10) r[17] its callbacks (3)
 * r[18] pause, flush, start and stop of the written stream, all 0, summed
 * r[19] resultToText(-885) is "AAUDIO_ERROR_TIMEOUT"
 */
int t_aaudio_run(int *r)
{
    void *lib = dlopen("libaaudio.so", 0);
    AAudioStream *s;
    int32_t res, next = 0;
    int64_t frame = 0, when = 0;
    static int16_t pcm[22050];
    int i, before;
    for (i = 0; i < 20; i++) r[i] = -1;
    if (!lib) return 0;
    r[0] = LOOK(createStreamBuilder, "AAudio_createStreamBuilder") && LOOK(setSampleRate, "AAudioStreamBuilder_setSampleRate") &&
           LOOK(setChannelCount, "AAudioStreamBuilder_setChannelCount") && LOOK(setFormat, "AAudioStreamBuilder_setFormat") &&
           LOOK(setDirection, "AAudioStreamBuilder_setDirection") && LOOK(setDataCallback, "AAudioStreamBuilder_setDataCallback") &&
           LOOK(openStream, "AAudioStreamBuilder_openStream") && LOOK(deleteBuilder, "AAudioStreamBuilder_delete") &&
           LOOK(requestStart, "AAudioStream_requestStart") && LOOK(requestStop, "AAudioStream_requestStop") &&
           LOOK(requestPause, "AAudioStream_requestPause") && LOOK(requestFlush, "AAudioStream_requestFlush") &&
           LOOK(closeStream, "AAudioStream_close") && LOOK(getState, "AAudioStream_getState") &&
           LOOK(waitForStateChange, "AAudioStream_waitForStateChange") && LOOK(writeStream, "AAudioStream_write") &&
           LOOK(getFramesPerBurst, "AAudioStream_getFramesPerBurst") && LOOK(getSampleRate, "AAudioStream_getSampleRate") &&
           LOOK(getFormat, "AAudioStream_getFormat") && LOOK(getFramesWritten, "AAudioStream_getFramesWritten") &&
           LOOK(getFramesRead, "AAudioStream_getFramesRead") && LOOK(getTimestamp, "AAudioStream_getTimestamp") &&
           LOOK(resultToText, "AAudio_convertResultToText");
    if (!r[0]) return 0;

    /* A callback stream: stereo float at 48 kHz. */
    s = open_with(48000, 2, 2, 0, fill, &res);
    r[1] = res;
    if (!s) return 0;
    r[2] = getFramesPerBurst(s);
    r[3] = getSampleRate(s) * 10 + getFormat(s);
    requestStart(s);
    waitForStateChange(s, 3, &next, 100000000);      /* STARTING: it is already past it */
    r[4] = next;
    usleep(300000);
    r[5] = g_calls;
    r[6] = g_wrong_frames;
    r[7] = getFramesRead(s) > 0;
    r[8] = getTimestamp(s, 1, &frame, &when);
    requestStop(s);
    r[9] = getState(s);
    before = g_calls;
    usleep(100000);
    r[10] = g_calls - before;
    closeStream(s);

    /* A written stream: a second of mono 16-bit at 22050 Hz, taken as fast as it plays. */
    s = open_with(22050, 1, 1, 0, 0, &res);
    if (s) {
        uint64_t t0, t1;
        struct { long s, ns; } ts;
        extern int clock_gettime(int, void *);
        for (i = 0; i < 22050; i++) pcm[i] = (int16_t)(i * 64);
        requestStart(s);
        clock_gettime(1, &ts);
        t0 = (uint64_t)ts.s * 1000 + (uint64_t)ts.ns / 1000000;
        r[11] = writeStream(s, pcm, 22050, 3000000000LL);
        clock_gettime(1, &ts);
        t1 = (uint64_t)ts.s * 1000 + (uint64_t)ts.ns / 1000000;
        r[12] = (int)(t1 - t0);
        /* Paused, it plays nothing: once what it holds is full, a write that does not wait takes nothing more. */
        r[18] = requestPause(s);
        writeStream(s, pcm, 22050, 0);
        r[13] = writeStream(s, pcm, 22050, 0);
        r[18] += requestFlush(s) + requestStart(s) + requestStop(s);
        closeStream(s);
    }

    open_with(48000, 2, 1, 1, 0, &res);               /* AAUDIO_DIRECTION_INPUT */
    r[14] = res;
    open_with(48000, 2, 3, 0, 0, &res);               /* AAUDIO_FORMAT_PCM_I24_PACKED */
    r[15] = res;

    /* A callback that says stop on its third call. */
    g_calls = 0;
    g_stop_after = 3;
    s = open_with(48000, 2, 2, 0, fill, &res);
    if (s) {
        requestStart(s);
        usleep(200000);
        r[16] = getState(s);
        r[17] = g_calls;
        closeStream(s);
    }
    r[19] = !strcmp(resultToText(-885), "AAUDIO_ERROR_TIMEOUT");
    return 1;
}

/* What an input stream's callback heard: a ramp, each frame one more than the last (the test's microphone), in the stream's format. */
static volatile int g_heard_calls, g_heard_frames, g_heard_breaks, g_heard_stop, g_heard_loud;
static int g_heard_next;

static int16_t ramp_of(const void *data, int32_t i, int32_t format)
{
    if (format == 2) return (int16_t)(((const float *)data)[i] * 32768.0f);
    if (format == 4) return (int16_t)(((const int32_t *)data)[i] >> 16);
    return ((const int16_t *)data)[i];
}

static int32_t hear(AAudioStream *stream, void *user, void *data, int32_t frames)
{
    const int32_t format = getFormat(stream);
    int32_t i;
    (void)user;
    for (i = 0; i < frames; i++) {
        const int16_t x = ramp_of(data, i, format);
        if (g_heard_frames + i && x != (int16_t)g_heard_next) g_heard_breaks++;
        g_heard_next = x + 1;
        if (x) g_heard_loud++;
    }
    g_heard_frames += frames;
    g_heard_calls++;
    return g_heard_stop && g_heard_calls >= g_heard_stop ? 1 : 0;
}

/*
 * AAudio's input streams, as Oboe records: after t_aaudio_run, which looked the functions up. The test's microphone hears a ramp.
 * r[0]  read, getDirection and getInputPreset are there   r[1]  a callback stream's open: mono, 48 kHz, float (0)
 * r[2]  its direction (1) and preset (6), as 16           r[3]  callbacks in 300 ms
 * r[4]  frames out of the ramp's order (0)                r[5]  the frames it was given are the callbacks' bursts, and as many were read
 * r[6]  callbacks after the stop, in 100 ms               r[7]  started again: callbacks in 200 ms
 * r[8]  a callback that says stop on its third call: the state (10), and r[9] its calls (3)
 * r[10] a read stream (stereo, 16 kHz, 16-bit): frames read of 3200 with a second's time
 * r[11] of them out of order (0)                          r[12] milliseconds that took
 * r[13] frames read with no wait just after (fewer than 3200)   r[14] pause (-890)   r[15] a write (-898)
 * r[16] a read once stopped (-895)                        r[17] 32-bit samples out of order (0) of the 800 read
 * r[18] another stream started: the first reads silence, its frames of 800   r[19] samples of them that are not 0
 * r[20] three channels' open (-882)                       r[21] what the second one read of 800
 */
int t_aaudio_input(int *r)
{
    void *lib = dlopen("libaaudio.so", 0);
    extern int clock_gettime(int, void *);
    struct { long s, ns; } a, b;
    AAudioStream *s, *other;
    static int16_t pcm[2 * 3200];
    static int32_t wide[2 * 800];
    int32_t res, i;
    int before;
    for (i = 0; i < 22; i++) r[i] = -1;
    r[0] = lib && LOOK(readStream, "AAudioStream_read") && LOOK(getDirection, "AAudioStream_getDirection") && LOOK(getInputPreset, "AAudioStream_getInputPreset");
    if (!r[0]) return 0;

    s = open_with(48000, 1, 2, 1, hear, &res);
    r[1] = res;
    if (!s) return 0;
    r[2] = getDirection(s) * 10 + getInputPreset(s);
    requestStart(s);
    usleep(300000);
    requestStop(s);
    r[3] = before = g_heard_calls;
    r[4] = g_heard_breaks;
    usleep(100000);
    r[5] = g_heard_frames == g_heard_calls * getFramesPerBurst(s) && getFramesRead(s) == g_heard_frames && getFramesWritten(s) == g_heard_frames;
    r[6] = g_heard_calls - before;
    g_heard_calls = g_heard_frames = 0;
    requestStart(s);
    usleep(200000);
    r[7] = g_heard_calls;
    closeStream(s);

    g_heard_calls = g_heard_frames = 0;
    g_heard_stop = 3;
    s = open_with(44100, 1, 1, 1, hear, &res);
    if (s) {
        requestStart(s);
        usleep(200000);
        r[8] = getState(s);
        r[9] = g_heard_calls;
        closeStream(s);
    }

    s = open_with(16000, 2, 1, 1, 0, &res);
    if (s) {
        requestStart(s);
        clock_gettime(1, &a);
        r[10] = readStream(s, pcm, 3200, 1000000000LL);
        clock_gettime(1, &b);
        r[12] = (int)((b.s - a.s) * 1000 + (b.ns - a.ns) / 1000000);
        for (i = 1, r[11] = 0; i < 3200; i++) r[11] += pcm[2 * i] != (int16_t)(pcm[2 * i - 2] + 1) || pcm[2 * i + 1] != pcm[2 * i];
        r[13] = readStream(s, pcm, 3200, 0);
        r[14] = requestPause(s);
        r[15] = writeStream(s, pcm, 16, 0);
        requestStop(s);
        r[16] = readStream(s, pcm, 16, 0);
        closeStream(s);
    }

    s = open_with(8000, 2, 4, 1, 0, &res);
    if (s) {
        requestStart(s);
        r[17] = readStream(s, wide, 800, 1000000000LL) == 800 ? 0 : 1000;
        for (i = 1; i < 800; i++) r[17] += ramp_of(wide, 2 * i, 4) != (int16_t)(ramp_of(wide, 2 * i - 2, 4) + 1);
        /* One microphone: who starts last has it, and the one before hears nothing from then on. */
        other = open_with(8000, 1, 1, 1, 0, &res);
        if (other) {
            requestStart(other);
            r[18] = readStream(s, wide, 800, 1000000000LL);
            for (i = 0, r[19] = 0; i < 2 * 800; i++) r[19] += wide[i] != 0;
            r[21] = readStream(other, pcm, 800, 1000000000LL);
            closeStream(other);
        }
        closeStream(s);
    }
    open_with(48000, 3, 1, 1, 0, &res);
    r[20] = res;
    return 1;
}

/*
 * OpenSL ES as Oboe 1.9's AudioOutputStreamOpenSLES drives it on an Android of API 28 or later, which is Spotify's way where
 * its native code is told 28 (under ART): libOpenSLES.so opened by name and slCreateEngine and the interface IDs looked up
 * in it (EngineOpenSLES::linkOpenSLES); a stereo float player of 44.1 kHz on a queue of two buffers, its configuration asked
 * for as required; the performance mode and the stream type set before Realize and the mode asked back after it
 * (updateStreamParameters: from API 28 on, a failure there ends the stream's open); then one buffer given at the start and
 * one from each callback (requestStart, processBufferCallback), the play state set, stopped and the queue cleared, and the
 * player paused and destroyed (close).
 */
typedef const struct SLObjectItf_ *const *SLObjectItf;
struct SLObjectItf_ {
    uint32_t (*Realize)(SLObjectItf, uint32_t);
    uint32_t (*Resume)(SLObjectItf, uint32_t);
    uint32_t (*GetState)(SLObjectItf, uint32_t *);
    uint32_t (*GetInterface)(SLObjectItf, const void *, void *);
    void *RegisterCallback, *AbortAsyncOperation;
    void (*Destroy)(SLObjectItf);
};
typedef const struct SLEngineItf_ *const *SLEngineItf;
struct SLEngineItf_ {
    void *CreateLEDDevice, *CreateVibraDevice;
    uint32_t (*CreateAudioPlayer)(SLEngineItf, SLObjectItf *, void *, void *, uint32_t, const void *, const uint32_t *);
    uint32_t (*CreateAudioRecorder)(SLEngineItf, SLObjectItf *, void *, void *, uint32_t, const void *, const uint32_t *);
    void *CreateMidiPlayer, *CreateListener, *Create3DGroup;
    uint32_t (*CreateOutputMix)(SLEngineItf, SLObjectItf *, uint32_t, const void *, const uint32_t *);
};
typedef const struct SLPlayItf_ *const *SLPlayItf;
struct SLPlayItf_ {
    uint32_t (*SetPlayState)(SLPlayItf, uint32_t);
    uint32_t (*GetPlayState)(SLPlayItf, uint32_t *);
    uint32_t (*GetDuration)(SLPlayItf, uint32_t *);
    uint32_t (*GetPosition)(SLPlayItf, uint32_t *);
    uint32_t (*RegisterCallback)(SLPlayItf, void (*)(SLPlayItf, void *, uint32_t), void *);
    uint32_t (*SetCallbackEventsMask)(SLPlayItf, uint32_t);
};
typedef const struct SLQueueItf_ *const *SLQueueItf;
typedef struct { uint32_t count, index; } sl_queue_state;
struct SLQueueItf_ {
    uint32_t (*Enqueue)(SLQueueItf, const void *, uint32_t);
    uint32_t (*Clear)(SLQueueItf);
    uint32_t (*GetState)(SLQueueItf, sl_queue_state *);
    uint32_t (*RegisterCallback)(SLQueueItf, void (*)(SLQueueItf, void *), void *);
};
typedef const struct SLConfigItf_ *const *SLConfigItf;
struct SLConfigItf_ {
    uint32_t (*SetConfiguration)(SLConfigItf, const char *, const void *, uint32_t);
    uint32_t (*GetConfiguration)(SLConfigItf, const char *, uint32_t *, void *);
};

enum { SL_FRAMES = 192 };
static float g_sl_buf[2][SL_FRAMES * 2];
static volatile int g_sl_calls, g_sl_index, g_sl_failed, g_sl_slow, g_sl_inside;

/* Oboe's processBufferCallback: the app's callback fills the next of its buffers, which is queued. (g_sl_slow: it takes 30 ms.) */
static void sl_fill(SLQueueItf queue, void *context)
{
    float *b = g_sl_buf[g_sl_index];
    int i;
    (void)context;
    if (g_sl_slow) {
        g_sl_inside = 1;
        usleep(30000);
    }
    for (i = 0; i < SL_FRAMES * 2; i++) b[i] = 0.25f;
    g_sl_index ^= 1;
    if ((*queue)->Enqueue(queue, b, sizeof(g_sl_buf[0])) != 0) g_sl_failed++;
    g_sl_calls++;
    g_sl_inside = 0;
}

/*
 * r[0]  libOpenSLES.so opened, slCreateEngine and the IDs found (1)     r[1]  the step of the stream's open that failed (0)
 * r[2]  the performance mode's size, asked with no value (4)           r[3]  the stream type told back (3, media)
 * r[4]  the mode asked with 2 bytes of room (7, buffer insufficient)   r[5]  a key a player does not have (2)
 * r[6]  a performance mode that is none (2)                            r[7]  buffers queued at the start (0)
 * r[8]  SetPlayState(PLAYING) (0)                                       r[9]  callbacks in 300 ms
 * r[10] Enqueues refused (0)                                            r[11] the position moved on (1)
 * r[12] callbacks after the stop, in 100 ms                             r[13] buffers queued after the stop and Clear (as many)
 * r[14] destroyed while playing, inside a callback of 30 ms: still inside it when Destroy returned (0, as Android's waits)
 * r[15] callbacks begun after Destroy returned, in 100 ms (0)
 */
#define SL_STEP(n, ok) do { if (!r[1] && !(ok)) r[1] = (n); } while (0)
int t_opensl_oboe_run(int *r)
{
    void *lib = dlopen("libOpenSLES.so", 2);
    uint32_t (*create)(SLObjectItf *, uint32_t, const void *, uint32_t, const void *, const uint32_t *) = 0;
    const void *const *iid_engine = 0, *const *iid_play = 0, *const *iid_queue = 0, *const *iid_simple = 0, *const *iid_config = 0;
    SLObjectItf engine_object = 0, mix = 0, player = 0;
    SLEngineItf engine = 0;
    SLPlayItf play = 0;
    SLQueueItf queue = 0;
    SLConfigItf config = 0;
    sl_queue_state st;
    const void *ids[2];
    uint32_t required[2] = { 1, 1 }, mode = 3, type = 3, told = 0, size = 0, ms = 0;
    /* SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE of two; SL_ANDROID_DATAFORMAT_PCM_EX: stereo, 44.1 kHz in millihertz, 32 bits in
       32, front left and right, little-endian, float; SL_DATALOCATOR_OUTPUTMIX and the mix, a pointer after a 32-bit type */
    uint32_t locator[2] = { 0x800007BDu, 2 }, format[8] = { 4, 2, 44100000, 32, 32, 3, 2, 3 };
    struct { uint32_t type; SLObjectItf mix; } out_locator = { 4, 0 };
    void *source[2], *sink[2];
    int i, before;
    for (i = 0; i < 16; i++) r[i] = -1;
    r[1] = 0;
    if (!lib) return 0;
    r[0] = LOOK(create, "slCreateEngine") && LOOK(iid_engine, "SL_IID_ENGINE") && LOOK(iid_play, "SL_IID_PLAY") &&
           LOOK(iid_queue, "SL_IID_BUFFERQUEUE") && LOOK(iid_simple, "SL_IID_ANDROIDSIMPLEBUFFERQUEUE") &&
           LOOK(iid_config, "SL_IID_ANDROIDCONFIGURATION");
    if (!r[0]) return 0;
    source[0] = locator;
    source[1] = format;
    sink[0] = &out_locator;
    sink[1] = 0;
    ids[0] = *iid_queue;
    ids[1] = *iid_config;
    SL_STEP(1, create(&engine_object, 0, 0, 0, 0, 0) == 0 && engine_object);
    SL_STEP(2, (*engine_object)->Realize(engine_object, 0) == 0);
    SL_STEP(3, (*engine_object)->GetInterface(engine_object, *iid_engine, &engine) == 0 && engine);
    SL_STEP(4, (*engine)->CreateOutputMix(engine, &mix, 0, 0, 0) == 0 && mix);
    SL_STEP(5, (*mix)->Realize(mix, 0) == 0);
    out_locator.mix = mix;
    SL_STEP(6, (*engine)->CreateAudioPlayer(engine, &player, source, sink, 2, ids, required) == 0 && player);
    SL_STEP(7, (*player)->GetInterface(player, *iid_config, &config) == 0 && config);
    SL_STEP(8, (*config)->SetConfiguration(config, "androidPerformanceMode", &mode, sizeof(mode)) == 0);
    SL_STEP(9, (*config)->SetConfiguration(config, "androidPlaybackStreamType", &type, sizeof(type)) == 0);
    SL_STEP(10, (*player)->Realize(player, 0) == 0);
    SL_STEP(11, (*player)->GetInterface(player, *iid_play, &play) == 0 && play);
    SL_STEP(12, (*player)->GetInterface(player, *iid_simple, &queue) == 0 && queue);
    SL_STEP(13, (*queue)->RegisterCallback(queue, sl_fill, 0) == 0);
    size = sizeof(told);
    SL_STEP(14, (*config)->GetConfiguration(config, "androidPerformanceMode", &size, &told) == 0 && told == 3 && size == 4);
    if (r[1]) return 1;
    size = 0;
    r[2] = (*config)->GetConfiguration(config, "androidPerformanceMode", &size, 0) == 0 ? (int)size : -2;
    size = sizeof(told);
    told = 99;
    r[3] = (*config)->GetConfiguration(config, "androidPlaybackStreamType", &size, &told) == 0 ? (int)told : -2;
    size = 2;
    r[4] = (int)(*config)->GetConfiguration(config, "androidPerformanceMode", &size, &told);
    size = sizeof(told);
    r[5] = (int)(*config)->GetConfiguration(config, "androidRecordingPreset", &size, &told);
    mode = 9;
    r[6] = (int)(*config)->SetConfiguration(config, "androidPerformanceMode", &mode, sizeof(mode));

    /* requestStart: the queue empty, one buffer given, then playing. */
    st.count = 99;
    (*queue)->GetState(queue, &st);
    r[7] = (int)st.count;
    sl_fill(queue, 0);
    g_sl_calls = 0;
    r[8] = (int)(*play)->SetPlayState(play, 3);
    usleep(300000);
    r[9] = g_sl_calls;
    r[10] = g_sl_failed;
    (*play)->GetPosition(play, &ms);
    r[11] = ms > 0;
    /* requestStop: stopped, then the queue cleared; close: paused, and the objects destroyed. */
    (*play)->SetPlayState(play, 1);
    (*queue)->Clear(queue);
    before = g_sl_calls;
    usleep(100000);
    r[12] = g_sl_calls - before;
    st.count = 99;
    (*queue)->GetState(queue, &st);
    r[13] = (int)st.count;
    /* Played again, and destroyed while its callback runs (Oboe's close pauses first; Spotify's streams end so as it plays). */
    sl_fill(queue, 0);
    g_sl_slow = 1;
    (*play)->SetPlayState(play, 3);
    for (i = 0; i < 100 && !g_sl_inside; i++) usleep(10000);
    (*player)->Destroy(player);
    r[14] = g_sl_inside;
    before = g_sl_calls;
    usleep(100000);
    r[15] = g_sl_calls - before - (r[14] ? 1 : 0);
    g_sl_slow = 0;
    (*mix)->Destroy(mix);
    (*engine_object)->Destroy(engine_object);
    return 1;
}

/*
 * OpenSL ES as SoLoud drives it (soloud_opensles.cpp: Mindustry's sound): no callback of the queue; one buffer of 1024 frames
 * queued at a time, the next given when the play interface has told of the end (SL_PLAYEVENT_HEADATEND), which a loop looks
 * for every millisecond. `buffers` of them, each frame 0.25, then none.
 *
 * r[0]  the step that failed (0)      r[1]  ends told when the last buffer has been played (each buffer's)
 * r[2]  buffers not taken (0)         r[3]  ends told in the 100 ms after that (0)
 */
enum { SOLOUD_FRAMES = 1024 };
static int16_t g_soloud_buf[2][SOLOUD_FRAMES * 2];
static volatile int g_soloud_queued, g_soloud_ends;

static void soloud_end(SLPlayItf play, void *context, uint32_t event)
{
    (void)play; (void)context;
    if (event & 1) {                   /* SL_PLAYEVENT_HEADATEND */
        g_soloud_ends++;
        if (g_soloud_queued > 0) g_soloud_queued--;
    }
}

#define SOLOUD_STEP(n, ok) do { if (!r[0] && !(ok)) r[0] = (n); } while (0)
int t_opensl_soloud_run(int *r, int buffers)
{
    void *lib = dlopen("libOpenSLES.so", 2);
    uint32_t (*create)(SLObjectItf *, uint32_t, const void *, uint32_t, const void *, const uint32_t *) = 0;
    const void *const *iid_engine = 0, *const *iid_play = 0, *const *iid_simple = 0;
    SLObjectItf engine_object = 0, mix = 0, player = 0;
    SLEngineItf engine = 0;
    SLPlayItf play = 0;
    SLQueueItf queue = 0;
    /* SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE of two; SL_DATAFORMAT_PCM: stereo, 44.1 kHz in millihertz, 16 bits in 16, front
       left and right, little-endian */
    uint32_t locator[2] = { 0x800007BDu, 2 }, format[7] = { 2, 2, 44100000, 16, 16, 3, 2 }, required[1] = { 1 };
    struct { uint32_t type; SLObjectItf mix; } out_locator = { 4, 0 };
    const void *ids[1];
    void *source[2], *sink[2];
    int i, given = 0, waited;
    for (i = 0; i < 4; i++) r[i] = 0;
    SOLOUD_STEP(100, LOOK(create, "slCreateEngine") && LOOK(iid_engine, "SL_IID_ENGINE") && LOOK(iid_play, "SL_IID_PLAY") &&
                         LOOK(iid_simple, "SL_IID_ANDROIDSIMPLEBUFFERQUEUE"));
    if (r[0]) return 0;
    for (i = 0; i < SOLOUD_FRAMES * 2; i++) g_soloud_buf[0][i] = g_soloud_buf[1][i] = 0x2000;
    ids[0] = *iid_simple;
    source[0] = locator;
    source[1] = format;
    sink[0] = &out_locator;
    sink[1] = 0;
    SOLOUD_STEP(1, create(&engine_object, 0, 0, 0, 0, 0) == 0 && engine_object);
    SOLOUD_STEP(2, (*engine_object)->Realize(engine_object, 0) == 0);
    SOLOUD_STEP(3, (*engine_object)->GetInterface(engine_object, *iid_engine, &engine) == 0 && engine);
    SOLOUD_STEP(4, (*engine)->CreateOutputMix(engine, &mix, 0, 0, 0) == 0 && mix);
    SOLOUD_STEP(5, (*mix)->Realize(mix, 0) == 0);
    out_locator.mix = mix;
    SOLOUD_STEP(6, (*engine)->CreateAudioPlayer(engine, &player, source, sink, 1, ids, required) == 0 && player);
    SOLOUD_STEP(7, (*player)->Realize(player, 0) == 0);
    SOLOUD_STEP(8, (*player)->GetInterface(player, *iid_play, &play) == 0 && play);
    SOLOUD_STEP(9, (*player)->GetInterface(player, *iid_simple, &queue) == 0 && queue);
    SOLOUD_STEP(10, (*play)->RegisterCallback(play, soloud_end, 0) == 0);
    SOLOUD_STEP(11, (*play)->SetCallbackEventsMask(play, 1) == 0);
    SOLOUD_STEP(12, (*play)->SetPlayState(play, 3) == 0);
    if (r[0]) return 0;
    g_soloud_queued = g_soloud_ends = 0;
    for (waited = 0; waited < 20000 && (given < buffers || g_soloud_queued); waited++) {
        if (g_soloud_queued == 0) {
            if ((*queue)->Enqueue(queue, g_soloud_buf[given & 1], sizeof(g_soloud_buf[0])) != 0) r[2]++;
            g_soloud_queued++;
            given++;
        }
        usleep(1000);
    }
    r[1] = g_soloud_ends;
    usleep(100000);
    r[3] = g_soloud_ends - r[1];
    (*player)->Destroy(player);
    (*mix)->Destroy(mix);
    (*engine_object)->Destroy(engine_object);
    return 1;
}

/*
 * An OpenSL ES recorder whose app is late for the sound: two buffers of `frames`, which the callback only counts; another thread takes what is in the one that is full and queues it again, after
 * `late` microseconds each time (none: at once). As WhatsApp records a voice note or a call's voice, on a phone that is busy. The microphone hears a ramp (mg_tests.c), so whatever is missing shows.
 *
 * r[0]  the step that failed (0)      r[1]  buffers taken             r[2]  samples that do not follow the one before
 */
typedef const struct SLRecordItf_ *const *SLRecordItf;
struct SLRecordItf_ { uint32_t (*SetRecordState)(SLRecordItf, uint32_t); };
static int16_t g_late_pcm[2][4096];
static volatile int g_late_full;
static void late_full(SLQueueItf queue, void *context) { (void)queue; (void)context; __sync_fetch_and_add(&g_late_full, 1); }
int t_opensl_late_run(int *r, int rate, int frames, int late, int buffers)
{
    void *lib = dlopen("libOpenSLES.so", 2);
    uint32_t (*create)(SLObjectItf *, uint32_t, const void *, uint32_t, const void *, const uint32_t *) = 0;
    const void *const *iid_engine = 0, *const *iid_record = 0, *const *iid_simple = 0;
    SLObjectItf engine_object = 0, recorder = 0;
    SLEngineItf engine = 0;
    SLRecordItf record = 0;
    SLQueueItf queue = 0;
    uint32_t from[6] = { 3, 1, 0xFFFFFFFFu, 0, 0, 0 }, to[2] = { 0x800007BDu, 2 }, format[7] = { 2, 1, 0, 16, 16, 4, 2 }, required[1] = { 1 };
    const void *ids[1];
    void *source[2], *sink[2];
    int i, taken = 0, waited, last = 0, any = 0;
    r[0] = r[1] = r[2] = 0;
    format[2] = (uint32_t)rate * 1000;
    SOLOUD_STEP(100, LOOK(create, "slCreateEngine") && LOOK(iid_engine, "SL_IID_ENGINE") && LOOK(iid_record, "SL_IID_RECORD") && LOOK(iid_simple, "SL_IID_ANDROIDSIMPLEBUFFERQUEUE"));
    if (r[0]) return 0;
    ids[0] = *iid_simple;
    source[0] = from, source[1] = 0, sink[0] = to, sink[1] = format;
    SOLOUD_STEP(1, create(&engine_object, 0, 0, 0, 0, 0) == 0 && engine_object);
    SOLOUD_STEP(2, (*engine_object)->Realize(engine_object, 0) == 0);
    SOLOUD_STEP(3, (*engine_object)->GetInterface(engine_object, *iid_engine, &engine) == 0 && engine);
    SOLOUD_STEP(4, (*engine)->CreateAudioRecorder(engine, &recorder, source, sink, 1, ids, required) == 0 && recorder);
    SOLOUD_STEP(5, (*recorder)->Realize(recorder, 0) == 0);
    SOLOUD_STEP(6, (*recorder)->GetInterface(recorder, *iid_record, &record) == 0 && record);
    SOLOUD_STEP(7, (*recorder)->GetInterface(recorder, *iid_simple, &queue) == 0 && queue);
    SOLOUD_STEP(8, (*queue)->RegisterCallback(queue, late_full, 0) == 0);
    g_late_full = 0;
    SOLOUD_STEP(9, (*queue)->Enqueue(queue, g_late_pcm[0], (uint32_t)frames * 2) == 0 && (*queue)->Enqueue(queue, g_late_pcm[1], (uint32_t)frames * 2) == 0);
    SOLOUD_STEP(10, (*record)->SetRecordState(record, 3) == 0);
    for (waited = 0; !r[0] && waited < 10000 && taken < buffers; waited++) {
        const int16_t *b = g_late_pcm[taken & 1];
        if (g_late_full <= taken) { usleep(1000); continue; }
        if (late) usleep((unsigned)late);
        for (i = 0; i < frames; i++) {
            if (any && b[i] != (int16_t)(last + 1)) r[2]++;
            last = b[i], any = 1;
        }
        SOLOUD_STEP(11, (*queue)->Enqueue(queue, b, (uint32_t)frames * 2) == 0);
        taken++;
    }
    r[1] = taken;
    if (record) (*record)->SetRecordState(record, 1);
    if (recorder) (*recorder)->Destroy(recorder);
    if (engine_object) (*engine_object)->Destroy(engine_object);
    return 1;
}
