/*
 * A library of the test app `natives` (megler.test.natives.Media): native code's own decoders and media files, libmediandk's
 * AMediaExtractor and AMediaCodec, used as VLC, Unity's VideoPlayer and FFmpeg use them. Every function is looked up in the
 * library, which the NDK this is built with has not all of for its oldest Android.
 */
#include <jni.h>

#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

typedef struct info { int32_t offset, size; int64_t time_us; uint32_t flags; } info;
typedef struct callbacks {
    void (*input)(void *codec, void *user, int32_t index);
    void (*output)(void *codec, void *user, int32_t index, info *i);
    void (*format)(void *codec, void *user, void *format);
    void (*error)(void *codec, void *user, int error, int32_t action, const char *detail);
} callbacks;
typedef ssize_t (*read_at)(void *user, off64_t offset, void *buffer, size_t size);
typedef ssize_t (*get_size)(void *user);

#define FUNCTIONS(X)                                                                         \
    X(void *, AMediaMuxer_new, (int, int))                                                    \
    X(int, AMediaMuxer_delete, (void *))                                                      \
    X(int, AMediaMuxer_setOrientationHint, (void *, int))                                     \
    X(ssize_t, AMediaMuxer_addTrack, (void *, const void *))                                  \
    X(int, AMediaMuxer_start, (void *))                                                       \
    X(int, AMediaMuxer_stop, (void *))                                                        \
    X(int, AMediaMuxer_writeSampleData, (void *, size_t, const uint8_t *, const info *))      \
    X(void *, AMediaFormat_new, (void))                                                       \
    X(int, AMediaFormat_delete, (void *))                                                     \
    X(int, AMediaFormat_copy, (void *, void *))                                               \
    X(bool_t, AMediaFormat_getInt32, (void *, const char *, int32_t *))                       \
    X(bool_t, AMediaFormat_getInt64, (void *, const char *, int64_t *))                       \
    X(bool_t, AMediaFormat_getString, (void *, const char *, const char **))                  \
    X(bool_t, AMediaFormat_getBuffer, (void *, const char *, void **, size_t *))              \
    X(bool_t, AMediaFormat_getRect, (void *, const char *, int32_t *, int32_t *, int32_t *, int32_t *)) \
    X(bool_t, AMediaFormat_getDouble, (void *, const char *, double *))                       \
    X(void, AMediaFormat_setDouble, (void *, const char *, double))                           \
    X(void, AMediaFormat_setInt32, (void *, const char *, int32_t))                           \
    X(void, AMediaFormat_setString, (void *, const char *, const char *))                     \
    X(void *, AMediaDataSource_new, (void))                                                   \
    X(void, AMediaDataSource_delete, (void *))                                                \
    X(void, AMediaDataSource_setUserdata, (void *, void *))                                   \
    X(void, AMediaDataSource_setReadAt, (void *, read_at))                                    \
    X(void, AMediaDataSource_setGetSize, (void *, get_size))                                  \
    X(void *, AMediaExtractor_new, (void))                                                    \
    X(int, AMediaExtractor_delete, (void *))                                                  \
    X(int, AMediaExtractor_setDataSourceFd, (void *, int, off64_t, off64_t))                  \
    X(int, AMediaExtractor_setDataSourceCustom, (void *, void *))                             \
    X(size_t, AMediaExtractor_getTrackCount, (void *))                                        \
    X(void *, AMediaExtractor_getTrackFormat, (void *, size_t))                               \
    X(int, AMediaExtractor_selectTrack, (void *, size_t))                                     \
    X(ssize_t, AMediaExtractor_readSampleData, (void *, uint8_t *, size_t))                   \
    X(uint32_t, AMediaExtractor_getSampleFlags, (void *))                                     \
    X(int, AMediaExtractor_getSampleTrackIndex, (void *))                                     \
    X(int64_t, AMediaExtractor_getSampleTime, (void *))                                       \
    X(ssize_t, AMediaExtractor_getSampleSize, (void *))                                       \
    X(bool_t, AMediaExtractor_advance, (void *))                                              \
    X(int, AMediaExtractor_seekTo, (void *, int64_t, int))                                    \
    X(void *, AMediaCodec_createDecoderByType, (const char *))                                \
    X(void *, AMediaCodec_createCodecByName, (const char *))                                  \
    X(void *, AMediaCodec_createEncoderByType, (const char *))                                \
    X(int, AMediaCodec_delete, (void *))                                                      \
    X(int, AMediaCodec_configure, (void *, const void *, ANativeWindow *, void *, uint32_t))  \
    X(int, AMediaCodec_start, (void *))                                                       \
    X(int, AMediaCodec_stop, (void *))                                                        \
    X(int, AMediaCodec_flush, (void *))                                                       \
    X(ssize_t, AMediaCodec_dequeueInputBuffer, (void *, int64_t))                             \
    X(uint8_t *, AMediaCodec_getInputBuffer, (void *, size_t, size_t *))                      \
    X(int, AMediaCodec_queueInputBuffer, (void *, size_t, off_t, size_t, uint64_t, uint32_t)) \
    X(ssize_t, AMediaCodec_dequeueOutputBuffer, (void *, info *, int64_t))                    \
    X(uint8_t *, AMediaCodec_getOutputBuffer, (void *, size_t, size_t *))                     \
    X(void *, AMediaCodec_getOutputFormat, (void *))                                          \
    X(int, AMediaCodec_releaseOutputBuffer, (void *, size_t, bool_t))                         \
    X(int, AMediaCodec_getName, (void *, char **))                                            \
    X(void, AMediaCodec_releaseName, (void *, char *))                                        \
    X(int, AMediaCodec_setAsyncNotifyCallback, (void *, callbacks, void *))

typedef uint8_t bool_t;
#define DECLARE(ret, name, args) static ret (*p_##name) args;
FUNCTIONS(DECLARE)

static const char *look_up(void)
{
    void *m = dlopen("libmediandk.so", RTLD_NOW);
    const char *const *mime;
#define LOOK_UP(ret, name, args) if (!(p_##name = (ret (*) args)dlsym(m, #name))) return #name;
    FUNCTIONS(LOOK_UP)
    /* The keys are variables: old ones and new. */
    mime = (const char *const *)dlsym(m, "AMEDIAFORMAT_KEY_DISPLAY_CROP");
    if (!mime || strcmp(*mime, "crop")) return "AMEDIAFORMAT_KEY_DISPLAY_CROP";
    mime = (const char *const *)dlsym(m, "AMEDIACODEC_KEY_VIDEO_BITRATE");
    return mime && !strcmp(*mime, "video-bitrate") ? NULL : "AMEDIACODEC_KEY_VIDEO_BITRATE";
}

static int64_t now_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

/* What was decoded: how many outputs, whether each was right, the bytes of all. */
typedef struct tally {
    int outputs, right, ended, formats, colour, stride, rows, width, height, last;
    int64_t bytes, time;
} tally;

static void saw_format(tally *t, void *f)
{
    int32_t l = -1, top = -1, r = -1, b = -1;
    t->formats++;
    p_AMediaFormat_getInt32(f, "color-format", &t->colour);
    p_AMediaFormat_getInt32(f, "stride", &t->stride);
    p_AMediaFormat_getInt32(f, "slice-height", &t->rows);
    p_AMediaFormat_getInt32(f, "width", &t->width);
    p_AMediaFormat_getInt32(f, "height", &t->height);
    if (p_AMediaFormat_getRect(f, "crop", &l, &top, &r, &b) && (l || top || r != t->width - 1 || b != t->height - 1)) t->width = -1;
}

/* A picture's bytes, with no surface: flat, as the stand-in's decoder makes them, of another grey than the one before. */
static void saw_output(tally *t, void *codec, size_t index, const info *i, int video, int window)
{
    size_t size = 0;
    if (i->flags & 4) t->ended = 1;
    if (!i->size) return;
    t->outputs++;
    t->bytes += i->size;
    t->time = i->time_us;
    if (video && !window) {
        const uint8_t *p = p_AMediaCodec_getOutputBuffer(codec, index, &size), *q = p ? p + i->offset : NULL;
        int x, y, wrong = !q || size < (size_t)(i->offset + i->size) || i->size != t->stride * t->rows * 3 / 2;
        for (y = 0; !wrong && y < t->height; y += t->height - 1)
            for (x = 0; x < t->width; x++) wrong |= q[y * t->stride + x] != q[0];
        if (!wrong && q[0] != t->last && q[t->stride * t->rows] == 128) t->right++;
        if (!wrong) t->last = q[0];
    } else if (!video) {
        const uint8_t *p = p_AMediaCodec_getOutputBuffer(codec, index, &size);
        if (p && size >= (size_t)(i->offset + i->size)) t->right++;
    }
}

/* The next sample into an input buffer of the codec's; 0 once the end has been queued. */
static int feed(void *x, void *codec, size_t index)
{
    size_t room = 0;
    uint8_t *to = p_AMediaCodec_getInputBuffer(codec, index, &room);
    const ssize_t n = to ? p_AMediaExtractor_readSampleData(x, to, room) : -1;
    if (n < 0) {
        p_AMediaCodec_queueInputBuffer(codec, index, 0, 0, 0, 4);
        return 0;
    }
    p_AMediaCodec_queueInputBuffer(codec, index, 0, (size_t)n, (uint64_t)p_AMediaExtractor_getSampleTime(x), 0);
    p_AMediaExtractor_advance(x);
    return 1;
}

static void decode(void *x, void *codec, tally *t, int video, int window)
{
    const int64_t give = now_ms() + 20000;
    int more = 1;
    t->last = -1;
    while (!t->ended && now_ms() < give) {
        info i;
        ssize_t at = more ? p_AMediaCodec_dequeueInputBuffer(codec, 0) : -1;
        if (at >= 0) more = feed(x, codec, (size_t)at);
        at = p_AMediaCodec_dequeueOutputBuffer(codec, &i, 10000);
        if (at == -2) {
            void *f = p_AMediaCodec_getOutputFormat(codec);
            saw_format(t, f);
            p_AMediaFormat_delete(f);
        }
        if (at < 0) continue;
        saw_output(t, codec, (size_t)at, &i, video, window);
        p_AMediaCodec_releaseOutputBuffer(codec, (size_t)at, (bool_t)window);
    }
}

/* Five pictures of 64x48, each of a grey of its own, made H.264 of: the units that came, the keys among them, the codec's own data. */
static void encode(char *text, size_t room)
{
    const int32_t w = 64, h = 48;
    const int64_t give = now_ms() + 20000;
    void *f = p_AMediaFormat_new(), *codec = p_AMediaCodec_createEncoderByType("video/avc"), *csd = NULL;
    int given = 0, units = 0, keys = 0, config = 0, ended = 0, rc;
    int64_t last = -1;
    size_t csd_size = 0;
    if (!codec) {
        snprintf(text, room, "none");
        return;
    }
    p_AMediaFormat_setString(f, "mime", "video/avc");
    p_AMediaFormat_setInt32(f, "width", w);
    p_AMediaFormat_setInt32(f, "height", h);
    p_AMediaFormat_setInt32(f, "color-format", 21);
    p_AMediaFormat_setInt32(f, "bitrate", 200000);
    p_AMediaFormat_setInt32(f, "frame-rate", 30);
    p_AMediaFormat_setInt32(f, "i-frame-interval", 10);
    rc = p_AMediaCodec_configure(codec, f, NULL, NULL, 1);     /* AMEDIACODEC_CONFIGURE_FLAG_ENCODE */
    if (!rc) rc = p_AMediaCodec_start(codec);
    while (!rc && !ended && now_ms() < give) {
        info i;
        ssize_t at = given <= 5 ? p_AMediaCodec_dequeueInputBuffer(codec, 0) : -1;
        if (at >= 0) {
            size_t size = 0;
            uint8_t *to = p_AMediaCodec_getInputBuffer(codec, (size_t)at, &size);
            if (given == 5 || !to || size < (size_t)(w * h * 3 / 2)) {
                p_AMediaCodec_queueInputBuffer(codec, (size_t)at, 0, 0, 0, 4);
                given = 6;
            } else {
                memset(to, 40 + 30 * given, (size_t)(w * h));
                memset(to + w * h, 128, (size_t)(w * h / 2));
                p_AMediaCodec_queueInputBuffer(codec, (size_t)at, 0, (size_t)(w * h * 3 / 2), (uint64_t)(given * 33333), 0);
                given++;
            }
        }
        at = p_AMediaCodec_dequeueOutputBuffer(codec, &i, 10000);
        if (at == -2) {
            void *of = p_AMediaCodec_getOutputFormat(codec);
            p_AMediaFormat_getBuffer(of, "csd-0", &csd, &csd_size);
            p_AMediaFormat_delete(of);
        }
        if (at < 0) continue;
        if (i.flags & 4) ended = 1;
        if (i.flags & 2) config++;
        else if (i.size > 0 && i.time_us > last) {
            units++;
            keys += i.flags & 1;
            last = i.time_us;
        }
        p_AMediaCodec_releaseOutputBuffer(codec, (size_t)at, 0);
    }
    p_AMediaCodec_stop(codec);
    p_AMediaCodec_delete(codec);
    p_AMediaFormat_delete(f);
    snprintf(text, room, "%d: %d units, %d key, config=%d csd=%d ended=%d", rc, units, keys, config, csd_size > 4, ended);
}

/* The asynchronous way: all of it in the codec's own callbacks. */
typedef struct async_run {
    void *x;
    tally t;
    int more, errors;
    pthread_mutex_t lock;
    pthread_cond_t done;
} async_run;
static void on_input(void *codec, void *user, int32_t index)
{
    async_run *a = (async_run *)user;
    if (a->more) a->more = feed(a->x, codec, (size_t)index);
}
static void on_output(void *codec, void *user, int32_t index, info *i)
{
    async_run *a = (async_run *)user;
    saw_output(&a->t, codec, (size_t)index, i, 1, 0);
    p_AMediaCodec_releaseOutputBuffer(codec, (size_t)index, 0);
    if (!a->t.ended) return;
    pthread_mutex_lock(&a->lock);
    pthread_cond_signal(&a->done);
    pthread_mutex_unlock(&a->lock);
}
static void on_format(void *codec, void *user, void *format)
{
    (void)codec;
    saw_format(&((async_run *)user)->t, format);
    p_AMediaFormat_delete(format);
}
static void on_error(void *codec, void *user, int error, int32_t action, const char *detail)
{
    (void)codec; (void)error; (void)action; (void)detail;
    ((async_run *)user)->errors++;
}

/* The app's own reader of a file, over the descriptor. */
typedef struct range { int fd; off64_t from, length; int reads; } range;
#include <unistd.h>
static ssize_t read_range(void *user, off64_t offset, void *buffer, size_t size)
{
    range *r = (range *)user;
    r->reads++;
    if (offset >= r->length) return 0;
    if ((off64_t)size > r->length - offset) size = (size_t)(r->length - offset);
    return pread64(r->fd, buffer, size, r->from + offset);
}
static ssize_t size_range(void *user) { return (ssize_t)((range *)user)->length; }

/* A thread of native code's own that knows nothing of Java, as a player's are: it makes a decoder, asks it its name, and ends. */
static void *own_thread(void *out)
{
    void *x = p_AMediaExtractor_new(), *codec = p_AMediaCodec_createDecoderByType("audio/mp4a-latm");
    char *name = NULL;
    if (codec) p_AMediaCodec_getName(codec, &name);
    *(int *)out = x && name && strstr(name, "aac") != NULL;
    if (codec) {
        p_AMediaCodec_releaseName(codec, name);
        p_AMediaCodec_delete(codec);
    }
    if (x) p_AMediaExtractor_delete(x);
    return NULL;
}

#define SAY(...) at += (size_t)snprintf(text + at, sizeof(text) - at, __VA_ARGS__)

/*
 * A film (H.264 in MP4) and a sound (AAC in MP4), each a part of the app's APK: the film's one track as its format tells it; its
 * pictures' bytes; the same pictures on `surface`; from the callbacks; after a seek, through a reader of the app's own; and the sound's PCM.
 */
JNIEXPORT jstring JNICALL Java_megler_test_natives_Media_film(JNIEnv *env, jclass cls, jobject surface, jint fd, jlong from, jlong length, jint sound, jlong sound_from, jlong sound_length, jint again)
{
    const char *missing = look_up(), *mime = "";
    char text[1400], made[120], *name = NULL;
    size_t at = 0, csd = 0;
    void *x, *f, *g, *codec, *source, *csd0 = NULL;
    ANativeWindow *window;
    int32_t w = 0, h = 0;
    int64_t duration = 0;
    double rate = 0;
    range own = { fd, from, length, 0 };
    async_run a;
    tally t;
    int rc;
    (void)cls;
    if (missing) {
        SAY("no %s", missing);
        return (*env)->NewStringUTF(env, text);
    }
    x = p_AMediaExtractor_new();
    rc = p_AMediaExtractor_setDataSourceFd(x, fd, from, length);
    SAY("open=%d tracks=%d", rc, (int)p_AMediaExtractor_getTrackCount(x));
    f = p_AMediaExtractor_getTrackFormat(x, 0);
    if (rc || !f) return (*env)->NewStringUTF(env, text);
    p_AMediaFormat_getString(f, "mime", &mime);
    p_AMediaFormat_getInt32(f, "width", &w);
    p_AMediaFormat_getInt32(f, "height", &h);
    p_AMediaFormat_getInt64(f, "durationUs", &duration);
    p_AMediaFormat_getBuffer(f, "csd-0", &csd0, &csd);
    g = p_AMediaFormat_new();
    p_AMediaFormat_copy(g, f);
    p_AMediaFormat_setDouble(g, "frame-rate", 23.5);
    p_AMediaFormat_getDouble(g, "frame-rate", &rate);
    SAY(" %s %dx%d %dms csd=%d rate=%.1f", mime, w, h, (int)(duration / 1000), csd > 4 && csd0 && ((uint8_t *)csd0)[3] == 1, rate);
    p_AMediaExtractor_selectTrack(x, 0);
    SAY(" sample=%d,%d,%d", p_AMediaExtractor_getSampleTrackIndex(x), (int)p_AMediaExtractor_getSampleFlags(x), p_AMediaExtractor_getSampleSize(x) > 0);

    /* Into buffers. */
    codec = p_AMediaCodec_createDecoderByType(mime);
    if (!codec) {
        SAY("; no codec");
        return (*env)->NewStringUTF(env, text);
    }
    p_AMediaCodec_getName(codec, &name);
    encode(made, sizeof(made));
    SAY("; %s encoder=%s", name ? name : "?", made);
    p_AMediaCodec_releaseName(codec, name);
    memset(&t, 0, sizeof(t));
    rc = p_AMediaCodec_configure(codec, g, NULL, NULL, 0);
    if (!rc) rc = p_AMediaCodec_start(codec);
    if (!rc) decode(x, codec, &t, 1, 0);
    SAY(" buffers=%d: %d of %d, ended=%d formats=%d colour=%d %dx%d %dx%d", rc, t.right, t.outputs, t.ended, t.formats, t.colour, t.width, t.height, t.stride, t.rows);

    /* The same codec again, onto the surface, from the beginning. */
    p_AMediaCodec_stop(codec);
    p_AMediaExtractor_seekTo(x, 0, 0);
    window = ANativeWindow_fromSurface(env, surface);
    memset(&t, 0, sizeof(t));
    rc = p_AMediaCodec_configure(codec, g, window, NULL, 0);
    if (!rc) rc = p_AMediaCodec_start(codec);
    if (!rc) decode(x, codec, &t, 1, 1);
    SAY("; surface=%d: %d, ended=%d colour=%x", rc, t.outputs, t.ended, t.colour);
    p_AMediaCodec_delete(codec);
    if (window) ANativeWindow_release(window);

    /* From the callbacks, by the codec's name. */
    p_AMediaExtractor_seekTo(x, 0, 0);
    memset(&a, 0, sizeof(a));
    a.x = x;
    a.more = 1;
    a.t.last = -1;
    pthread_mutex_init(&a.lock, NULL);
    pthread_cond_init(&a.done, NULL);
    codec = p_AMediaCodec_createCodecByName("OMX.google.h264.decoder");
    if (codec) {
        callbacks c = { on_input, on_output, on_format, on_error };
        struct timespec give;
        rc = p_AMediaCodec_setAsyncNotifyCallback(codec, c, &a);
        if (!rc) rc = p_AMediaCodec_configure(codec, g, NULL, NULL, 0);
        pthread_mutex_lock(&a.lock);
        if (!rc) rc = p_AMediaCodec_start(codec);
        clock_gettime(CLOCK_REALTIME, &give);
        give.tv_sec += 20;
        while (!rc && !a.t.ended && pthread_cond_timedwait(&a.done, &a.lock, &give) == 0) {}
        pthread_mutex_unlock(&a.lock);
        p_AMediaCodec_delete(codec);
        SAY("; called back=%d: %d of %d, ended=%d formats=%d errors=%d", rc, a.t.right, a.t.outputs, a.t.ended, a.t.formats, a.errors);
    } else {
        SAY("; no codec by name");
    }
    p_AMediaExtractor_delete(x);
    p_AMediaFormat_delete(f);
    p_AMediaFormat_delete(g);

    /* The film once more through the app's own reader; and no more of it than its samples, which are written to a file of their own (a remuxed film). */
    source = p_AMediaDataSource_new();
    p_AMediaDataSource_setUserdata(source, &own);
    p_AMediaDataSource_setReadAt(source, read_range);
    p_AMediaDataSource_setGetSize(source, size_range);
    x = p_AMediaExtractor_new();
    rc = p_AMediaExtractor_setDataSourceCustom(x, source);
    p_AMediaExtractor_selectTrack(x, 0);
    {
        uint8_t sample[2000];
        int samples = 0, written = 0, out = -1;
        void *muxer = p_AMediaMuxer_new(again, 0);
        f = p_AMediaExtractor_getTrackFormat(x, 0);
        if (muxer) {
            p_AMediaMuxer_setOrientationHint(muxer, 90);
            out = (int)p_AMediaMuxer_addTrack(muxer, f);
            p_AMediaMuxer_start(muxer);
        }
        for (;;) {
            info i = { 0, (int32_t)p_AMediaExtractor_readSampleData(x, sample, sizeof(sample)), p_AMediaExtractor_getSampleTime(x), p_AMediaExtractor_getSampleFlags(x) };
            if (i.size <= 0) break;
            samples++;
            if (out >= 0 && p_AMediaMuxer_writeSampleData(muxer, (size_t)out, sample, &i) == 0) written++;
            if (!p_AMediaExtractor_advance(x)) break;
        }
        SAY("; own reader=%d: %d samples, read=%d, after=%d", rc, samples, own.reads > 0, p_AMediaExtractor_getSampleTrackIndex(x));
        rc = muxer ? p_AMediaMuxer_stop(muxer) : -1;
        if (muxer) p_AMediaMuxer_delete(muxer);
        if (f) p_AMediaFormat_delete(f);
        SAY("; written=%d: %d", rc, written);
    }
    p_AMediaExtractor_delete(x);
    p_AMediaDataSource_delete(source);

    /* And the sound. */
    x = p_AMediaExtractor_new();
    rc = p_AMediaExtractor_setDataSourceFd(x, sound, sound_from, sound_length);
    f = p_AMediaExtractor_getTrackFormat(x, 0);
    if (!rc && f) {
        int32_t hz = 0, channels = 0;
        p_AMediaFormat_getString(f, "mime", &mime);
        p_AMediaFormat_getInt32(f, "sample-rate", &hz);
        p_AMediaFormat_getInt32(f, "channel-count", &channels);
        p_AMediaExtractor_selectTrack(x, 0);
        codec = p_AMediaCodec_createDecoderByType(mime);
        memset(&t, 0, sizeof(t));
        rc = codec ? p_AMediaCodec_configure(codec, f, NULL, NULL, 0) : -1;
        if (!rc) rc = p_AMediaCodec_start(codec);
        if (!rc) decode(x, codec, &t, 0, 0);
        SAY("; sound=%d: %s %d/%d, %d of %d, %s, ended=%d", rc, mime, hz, channels, t.right, t.outputs, t.bytes > 10000 ? "bytes" : "few", t.ended);
        if (codec) p_AMediaCodec_delete(codec);
    } else {
        SAY("; no sound: %d", rc);
    }
    if (f) p_AMediaFormat_delete(f);
    p_AMediaExtractor_delete(x);
    {
        pthread_t thread;
        int k, there = 0, ok = 0;
        for (k = 0; k < 3; k++, ok += there)
            if (pthread_create(&thread, NULL, own_thread, &there) != 0 || pthread_join(thread, NULL) != 0) there = 0;
        SAY("; threads=%d", ok);
    }
    return (*env)->NewStringUTF(env, text);
}
