/*
 * Native code's decoders and media files in a Java app: libmediandk's AMediaCodec and AMediaExtractor, which are the framework's
 * own MediaCodec and MediaExtractor (megler.media.NativeMedia says why, and what was there before). A handle holds the number
 * its object has there, so nothing of Java's is kept here; formats pass as bytes (ndk/mg_media.c packs and unpacks them); a
 * buffer's memory is the direct buffer's, which the codec keeps for as long as the app has the buffer.
 *
 * Any thread of the app's may call: one that has never run Java is made known to the Java machine as the first call is made.
 */
#include "mg_java_nmedia.h"

#include <stdlib.h>
#include <string.h>

#include "../artvm/mg_artvm.h"
#include "../dvm/mg_dvm_internal.h"
#include "../jni/mg_jni.h"
#include "../ld/mg_ld.h"
#include "../mg_core.h"
#include "../ndk/mg_media.h"
#include "../ndk/mg_ndk.h"
#include "mg_java.h"

#define N(name) static void name(mg_jcall *c)
#define NATIVE_MEDIA "megler/media/NativeMedia"

enum { E_UNKNOWN = -10000, E_UNSUPPORTED = -10002, E_OBJECT = -10003, E_PARAMETER = -10004 };

typedef struct ncodec {
    i32 id;
    mg_ncodec_told told;
    void *userdata;
} ncodec;

typedef struct nextractor {
    i32 id;
} nextractor;

/*
 * Each function native code calls is a scope of its own, as a native method is (mg_artvm_call_begin): what Java hands to C for it is let go
 * of as it ends. An app's decoding thread is in no native method of the layer's, and under ART every output's five numbers would have been
 * one more array that each later call writes back and reads again, and every buffer held for good.
 */
#define SCOPE(type, name, params, args)            \
    static type scoped_##name params;              \
    type mg_##name params                          \
    {                                              \
        mg_artvm_call scope;                       \
        type r;                                    \
        mg_artvm_call_begin(&scope);               \
        r = scoped_##name args;                    \
        mg_artvm_call_end(&scope);                 \
        return r;                                  \
    }                                              \
    static type scoped_##name params

static bool call(const char *method, const char *sig, const mg_jvalue *args, mg_jvalue *ret)
{
    char why[300];
    ret->j = 0;
    if (mg_dvm_call_static(NATIVE_MEDIA, method, sig, args, ret)) return true;
    mg_note_once("java: native code's media: %s: %s", method, mg_dvm_describe_pending(why, sizeof(why)));
    mg_dvm_clear_pending();
    return false;
}

/* A call that answers an int: an error's number where Java threw. */
static int call_int(const char *method, const char *sig, const mg_jvalue *args)
{
    mg_jvalue ret;
    return call(method, sig, args, &ret) ? ret.i : E_UNKNOWN;
}

static int of_id(i32 id, const char *method)
{
    mg_jvalue a;
    a.j = 0;
    a.i = id;
    return call_int(method, "(I)I", &a);
}

static u8 *direct(mg_jobj *b, size_t *size)
{
    mg_jvalue address, capacity;
    address.j = 0;
    capacity.i = 0;
    if (size) *size = 0;
    if (!b) return NULL;
    if (!mg_dvm_get_field(b, "address", &address) || !mg_dvm_get_field(b, "capacity", &capacity)) {
        mg_dvm_clear_pending();
        return NULL;
    }
    if (size) *size = (size_t)capacity.i;
    return (u8 *)(mg_addr)address.j;
}

static void *format_of(mg_jobj *bytes) { return bytes ? mg_media_format_unpack(bytes->u.arr.data, (size_t)bytes->u.arr.len) : NULL; }

/* ------------------------------------------------------------------ codecs */

SCOPE(void *, ncodec_new, (const char *what, int how), (what, how))
{
    mg_jvalue a[2], ret;
    ncodec *c;
    memset(a, 0, sizeof(a));
    if (!what) return NULL;
    a[0].l = mg_dvm_new_string(what);
    a[1].i = how;
    if (!a[0].l || !call("codec", "(Ljava/lang/String;I)I", a, &ret) || !ret.i) return NULL;
    c = (ncodec *)mg_alloc(sizeof(*c));
    c->id = ret.i;
    return c;
}

SCOPE(int, ncodec_delete, (void *codec), (codec))
{
    ncodec *c = (ncodec *)codec;
    mg_jvalue a, ret;
    if (!c) return 0;
    a.j = 0;
    a.i = c->id;
    call("release", "(I)V", &a, &ret);
    free(c);
    return 0;
}

SCOPE(int, ncodec_configure, (void *codec, const void *format, mg_nwindow *window, u32 flags), (codec, format, window, flags))
{
    ncodec *c = (ncodec *)codec;
    mg_jvalue a[4];
    size_t n = 0;
    u8 *packed;
    if (!c) return E_OBJECT;
    memset(a, 0, sizeof(a));
    a[0].i = c->id;
    if (window) {
        a[2].l = mg_java_window_surface(window);
        if (!a[2].l) {
            mg_warn("java: AMediaCodec_configure with a window that is no Surface of the app's: refused");
            return E_UNSUPPORTED;
        }
    }
    packed = mg_media_format_pack(format, &n);
    a[1].l = mg_dvm_new_array("[B", (i32)n);
    if (a[1].l && n) memcpy(a[1].l->u.arr.data, packed, n);
    free(packed);
    if (!a[1].l) {
        mg_dvm_clear_pending();
        return E_UNKNOWN;
    }
    a[3].i = (i32)flags;
    return call_int("configure", "(I[BLandroid/view/Surface;I)I", a);
}

SCOPE(int, ncodec_start, (void *c), (c)) { return c ? of_id(((ncodec *)c)->id, "start") : E_OBJECT; }
SCOPE(int, ncodec_stop, (void *c), (c)) { return c ? of_id(((ncodec *)c)->id, "stop") : E_OBJECT; }
SCOPE(int, ncodec_flush, (void *c), (c)) { return c ? of_id(((ncodec *)c)->id, "flush") : E_OBJECT; }

SCOPE(gssize, ncodec_dequeue_input, (void *codec, i64 timeout_us), (codec, timeout_us))
{
    mg_jvalue a[2];
    if (!codec) return E_OBJECT;
    a[0].j = 0;
    a[0].i = ((ncodec *)codec)->id;
    a[1].j = timeout_us;
    return call_int("dequeueInput", "(IJ)I", a);
}

static u8 *buffer_of(void *codec, const char *method, size_t index, size_t *size)
{
    mg_jvalue a[2], ret;
    if (size) *size = 0;
    if (!codec || index > 0x7FFFFFFFu) return NULL;
    a[0].j = a[1].j = 0;
    a[0].i = ((ncodec *)codec)->id;
    a[1].i = (i32)index;
    return call(method, "(II)Ljava/nio/ByteBuffer;", a, &ret) ? direct(ret.l, size) : NULL;
}

SCOPE(u8 *, ncodec_input, (void *c, size_t index, size_t *size), (c, index, size)) { return buffer_of(c, "input", index, size); }
SCOPE(u8 *, ncodec_output, (void *c, size_t index, size_t *size), (c, index, size)) { return buffer_of(c, "output", index, size); }

SCOPE(int, ncodec_queue_input, (void *codec, size_t index, i64 offset, size_t size, u64 time_us, u32 flags), (codec, index, offset, size, time_us, flags))
{
    mg_jvalue a[6];
    if (!codec) return E_OBJECT;
    if (index > 0x7FFFFFFFu || offset < 0 || offset > 0x7FFFFFFF || size > 0x7FFFFFFFu) return E_PARAMETER;
    memset(a, 0, sizeof(a));
    a[0].i = ((ncodec *)codec)->id;
    a[1].i = (i32)index;
    a[2].i = (i32)offset;
    a[3].i = (i32)size;
    a[4].j = (i64)time_us;
    a[5].i = (i32)flags;
    return call_int("queueInput", "(IIIIJI)I", a);
}

SCOPE(gssize, ncodec_dequeue_output, (void *codec, mg_ncodec_info *info, i64 timeout_us), (codec, info, timeout_us))
{
    mg_jvalue a[2], ret;
    const i64 *v;
    if (!codec) return E_OBJECT;
    if (!info) return E_PARAMETER;
    a[0].j = 0;
    a[0].i = ((ncodec *)codec)->id;
    a[1].j = timeout_us;
    if (!call("dequeueOutput", "(IJ)[J", a, &ret) || !ret.l || ret.l->u.arr.len < 5) return E_UNKNOWN;
    v = (const i64 *)ret.l->u.arr.data;
    if (v[0] >= 0) {
        info->offset = (i32)v[1];
        info->size = (i32)v[2];
        info->time_us = v[3];
        info->flags = (u32)v[4];
    }
    return (gssize)v[0];
}

static int released(void *codec, size_t index, bool render, bool timed, i64 at)
{
    mg_jvalue a[5];
    if (!codec) return E_OBJECT;
    if (index > 0x7FFFFFFFu) return E_PARAMETER;
    memset(a, 0, sizeof(a));
    a[0].i = ((ncodec *)codec)->id;
    a[1].i = (i32)index;
    a[2].z = render;
    a[3].z = timed;
    a[4].j = at;
    return call_int("releaseOutput", "(IIZZJ)I", a);
}

SCOPE(int, ncodec_release_output, (void *c, size_t index, bool render), (c, index, render)) { return released(c, index, render, false, 0); }
SCOPE(int, ncodec_release_output_at, (void *c, size_t index, i64 time_ns), (c, index, time_ns)) { return released(c, index, true, true, time_ns); }

SCOPE(void *, ncodec_format, (void *codec, int which, size_t index), (codec, which, index))
{
    mg_jvalue a[3], ret;
    if (!codec || index > 0x7FFFFFFFu) return NULL;
    memset(a, 0, sizeof(a));
    a[0].i = ((ncodec *)codec)->id;
    a[1].i = which;
    a[2].i = (i32)index;
    return call("format", "(III)[B", a, &ret) ? format_of(ret.l) : NULL;
}

SCOPE(int, ncodec_set_window, (void *codec, mg_nwindow *window), (codec, window))
{
    mg_jvalue a[2];
    if (!codec) return E_OBJECT;
    a[0].j = a[1].j = 0;
    a[0].i = ((ncodec *)codec)->id;
    a[1].l = window ? mg_java_window_surface(window) : NULL;
    if (!a[1].l) return E_PARAMETER;
    return call_int("surface", "(ILandroid/view/Surface;)I", a);
}

SCOPE(int, ncodec_name, (void *codec, char **name), (codec, name))
{
    mg_jvalue a, ret;
    if (!codec) return E_OBJECT;
    if (!name) return E_PARAMETER;
    a.j = 0;
    a.i = ((ncodec *)codec)->id;
    *name = call("name", "(I)Ljava/lang/String;", &a, &ret) && ret.l ? mg_strdup(mg_dvm_string_utf8(ret.l)) : NULL;
    return *name ? 0 : E_UNKNOWN;
}

SCOPE(int, ncodec_tell, (void *codec, mg_ncodec_told told, void *userdata), (codec, told, userdata))
{
    ncodec *c = (ncodec *)codec;
    mg_jvalue a[2];
    if (!c) return E_OBJECT;
    c->told = told;
    c->userdata = userdata;
    a[0].j = 0;
    a[0].i = c->id;
    a[1].j = told.input || told.output || told.format || told.error ? (i64)(mg_addr)c : 0;
    return call_int("callback", "(IJ)I", a);
}

/* The codec's callbacks, on its own thread: the app's functions (each may be missing), as Android's codec calls them. */
#define SELF ((ncodec *)(mg_addr)c->args[0].j)
N(NM_nInput)
{
    if (SELF->told.input) MG_GFN(void (*)(void *, void *, i32), SELF->told.input)(SELF, SELF->userdata, c->args[1].i);
}
N(NM_nOutput)
{
    mg_ncodec_info info;
    memset(&info, 0, sizeof(info));
    info.offset = c->args[2].i;
    info.size = c->args[3].i;
    info.time_us = c->args[4].j;
    info.flags = (u32)c->args[5].i;
    if (SELF->told.output) MG_GFN(void (*)(void *, void *, i32, mg_ncodec_info *), SELF->told.output)(SELF, SELF->userdata, c->args[1].i, &info);
}
N(NM_nFormat)
{
    void *f = format_of(c->args[1].l);
    if (SELF->told.format) MG_GFN(void (*)(void *, void *, void *), SELF->told.format)(SELF, SELF->userdata, f);
    else mg_media_format_free(f);
}
N(NM_nError)
{
    char detail[200];
    const char *s = c->args[3].l ? mg_dvm_string_utf8(c->args[3].l) : "";
    mg_strlcpy(detail, s ? s : "", sizeof(detail));
    if (SELF->told.error) MG_GFN(void (*)(void *, void *, int, i32, const char *), SELF->told.error)(SELF, SELF->userdata, c->args[1].i, c->args[2].i, detail);
}

/* ------------------------------------------------------------------ files */

SCOPE(void *, nextractor_new, (void), ())
{
    mg_jvalue ret;
    nextractor *x;
    if (!call("extractor", "()I", NULL, &ret) || !ret.i) return NULL;
    x = (nextractor *)mg_alloc(sizeof(*x));
    x->id = ret.i;
    return x;
}

SCOPE(int, nextractor_delete, (void *extractor), (extractor))
{
    nextractor *x = (nextractor *)extractor;
    mg_jvalue a, ret;
    if (!x) return 0;
    a.j = 0;
    a.i = x->id;
    call("closeExtractor", "(I)V", &a, &ret);
    free(x);
    return 0;
}

SCOPE(int, nextractor_open_fd, (void *extractor, int fd, i64 offset, i64 length), (extractor, fd, offset, length))
{
    mg_jvalue a[4];
    if (!extractor) return E_OBJECT;
    memset(a, 0, sizeof(a));
    a[0].i = ((nextractor *)extractor)->id;
    a[1].i = fd;
    a[2].j = offset;
    a[3].j = length;
    return call_int("open", "(IIJJ)I", a);
}

SCOPE(int, nextractor_open, (void *extractor, const char *location), (extractor, location))
{
    mg_jvalue a[2];
    if (!extractor) return E_OBJECT;
    if (!location) return E_PARAMETER;
    a[0].j = 0;
    a[0].i = ((nextractor *)extractor)->id;
    a[1].l = mg_dvm_new_string(location);
    return a[1].l ? call_int("open", "(ILjava/lang/String;)I", a) : E_UNKNOWN;
}

SCOPE(int, nextractor_open_source, (void *extractor, void *source), (extractor, source))
{
    mg_jvalue a[2];
    if (!extractor) return E_OBJECT;
    if (!source) return E_PARAMETER;
    a[0].j = 0;
    a[0].i = ((nextractor *)extractor)->id;
    a[1].j = (i64)(mg_addr)source;
    return call_int("open", "(IJ)I", a);
}

N(NM_nRead)
{
    mg_jobj *b = c->args[2].l;
    const i32 offset = c->args[3].i, size = c->args[4].i;
    c->ret.i = -1;
    if (!b || offset < 0 || size < 0 || (u32)offset + (u32)size > b->u.arr.len) return;
    c->ret.i = (i32)mg_media_source_read((void *)(mg_addr)c->args[0].j, c->args[1].j, (u8 *)b->u.arr.data + offset, (size_t)size);
    /* (AMediaDataSourceReadAt answers 0 at the end, a MediaDataSource -1.) */
    if (size && c->ret.i == 0) c->ret.i = -1;
}
N(NM_nSize) { c->ret.j = mg_media_source_size((void *)(mg_addr)c->args[0].j); }

SCOPE(size_t, nextractor_tracks, (void *x), (x)) { int n = x ? of_id(((nextractor *)x)->id, "tracks") : 0; return n > 0 ? (size_t)n : 0; }

SCOPE(void *, nextractor_track_format, (void *x, size_t index), (x, index))
{
    mg_jvalue a[2], ret;
    if (!x || index > 0x7FFFFFFFu) return NULL;
    a[0].j = a[1].j = 0;
    a[0].i = ((nextractor *)x)->id;
    a[1].i = (i32)index;
    return call("trackFormat", "(II)[B", a, &ret) ? format_of(ret.l) : NULL;
}

SCOPE(void *, nextractor_file_format, (void *x), (x))
{
    mg_jvalue a, ret;
    if (!x) return NULL;
    a.j = 0;
    a.i = ((nextractor *)x)->id;
    return call("fileFormat", "(I)[B", &a, &ret) ? format_of(ret.l) : NULL;
}

SCOPE(int, nextractor_select, (void *x, size_t index, bool on), (x, index, on))
{
    mg_jvalue a[3];
    if (!x) return E_OBJECT;
    if (index > 0x7FFFFFFFu) return E_PARAMETER;
    memset(a, 0, sizeof(a));
    a[0].i = ((nextractor *)x)->id;
    a[1].i = (i32)index;
    a[2].z = on;
    return call_int("select", "(IIZ)I", a);
}

SCOPE(gssize, nextractor_read, (void *x, u8 *buffer, size_t capacity), (x, buffer, capacity))
{
    mg_jvalue a[2];
    if (!x) return E_OBJECT;
    if (!buffer || capacity > 0x7FFFFFFFu) return E_PARAMETER;
    a[0].j = 0;
    a[0].i = ((nextractor *)x)->id;
    a[1].l = mg_jni_new_direct_buffer(buffer, (i64)capacity);
    if (!a[1].l) {
        mg_dvm_clear_pending();
        return E_UNKNOWN;
    }
    return call_int("read", "(ILjava/nio/ByteBuffer;)I", a);
}

SCOPE(bool, nextractor_advance, (void *x), (x))
{
    mg_jvalue a, ret;
    if (!x) return false;
    a.j = 0;
    a.i = ((nextractor *)x)->id;
    return call("advance", "(I)Z", &a, &ret) && ret.z;
}

SCOPE(int, nextractor_seek, (void *x, i64 time_us, int mode), (x, time_us, mode))
{
    mg_jvalue a[3];
    if (!x) return E_OBJECT;
    memset(a, 0, sizeof(a));
    a[0].i = ((nextractor *)x)->id;
    a[1].j = time_us;
    a[2].i = mode;
    return call_int("seek", "(IJI)I", a);
}

SCOPE(i64, nextractor_sample, (void *x, int what), (x, what))
{
    mg_jvalue a[2], ret;
    if (!x) return -1;
    a[0].j = a[1].j = 0;
    a[0].i = ((nextractor *)x)->id;
    a[1].i = what;
    return call("sample", "(II)J", a, &ret) ? ret.j : -1;
}

/* ------------------------------------------------------------------ files written */

typedef struct nmuxer {
    i32 id;
} nmuxer;

SCOPE(void *, nmuxer_new, (int fd, int format), (fd, format))
{
    mg_jvalue a[2], ret;
    nmuxer *m;
    a[0].j = a[1].j = 0;
    a[0].i = fd;
    a[1].i = format;
    if (!mg_dvm_running() || !call("muxer", "(II)I", a, &ret) || !ret.i) return NULL;
    m = (nmuxer *)mg_alloc(sizeof(*m));
    m->id = ret.i;
    return m;
}

SCOPE(int, nmuxer_delete, (void *muxer), (muxer))
{
    nmuxer *m = (nmuxer *)muxer;
    mg_jvalue a, ret;
    if (!m) return 0;
    a.j = 0;
    a.i = m->id;
    call("closeMuxer", "(I)V", &a, &ret);
    free(m);
    return 0;
}

SCOPE(int, nmuxer_place, (void *m, gfloat latitude, gfloat longitude), (m, latitude, longitude))
{
    mg_jvalue a[3];
    if (!m) return E_OBJECT;
    memset(a, 0, sizeof(a));
    a[0].i = ((nmuxer *)m)->id;
    a[1].f = mg_gf(latitude);
    a[2].f = mg_gf(longitude);
    return call_int("muxerPlace", "(IFF)I", a);
}

SCOPE(int, nmuxer_turned, (void *m, int degrees), (m, degrees))
{
    mg_jvalue a[2];
    if (!m) return E_OBJECT;
    a[0].j = a[1].j = 0;
    a[0].i = ((nmuxer *)m)->id;
    a[1].i = degrees;
    return call_int("muxerTurned", "(II)I", a);
}

SCOPE(gssize, nmuxer_track, (void *m, const void *format), (m, format))
{
    mg_jvalue a[2];
    size_t n = 0;
    u8 *packed;
    if (!m) return E_OBJECT;
    if (!format) return E_PARAMETER;
    a[0].j = 0;
    a[0].i = ((nmuxer *)m)->id;
    packed = mg_media_format_pack(format, &n);
    a[1].l = mg_dvm_new_array("[B", (i32)n);
    if (a[1].l && n) memcpy(a[1].l->u.arr.data, packed, n);
    free(packed);
    if (!a[1].l) {
        mg_dvm_clear_pending();
        return E_UNKNOWN;
    }
    return call_int("muxerTrack", "(I[B)I", a);
}

SCOPE(gssize, nmuxer_tracks, (void *m), (m)) { return m ? of_id(((nmuxer *)m)->id, "muxerTracks") : E_OBJECT; }

SCOPE(void *, nmuxer_format, (void *m, size_t index), (m, index))
{
    mg_jvalue a[2], ret;
    if (!m || index > 0x7FFFFFFFu) return NULL;
    a[0].j = a[1].j = 0;
    a[0].i = ((nmuxer *)m)->id;
    a[1].i = (i32)index;
    return call("muxerFormat", "(II)[B", a, &ret) ? format_of(ret.l) : NULL;
}

SCOPE(int, nmuxer_start, (void *m), (m)) { return m ? of_id(((nmuxer *)m)->id, "muxerStart") : E_OBJECT; }
SCOPE(int, nmuxer_stop, (void *m), (m)) { return m ? of_id(((nmuxer *)m)->id, "muxerStop") : E_OBJECT; }

SCOPE(int, nmuxer_write, (void *m, size_t track, const u8 *data, const mg_ncodec_info *info), (m, track, data, info))
{
    mg_jvalue a[7];
    if (!m) return E_OBJECT;
    if (!data || !info || track > 0x7FFFFFFFu || info->offset < 0 || info->size < 0) return E_PARAMETER;
    memset(a, 0, sizeof(a));
    a[0].i = ((nmuxer *)m)->id;
    a[1].i = (i32)track;
    a[2].l = mg_jni_new_direct_buffer((void *)(mg_addr)data, (i64)info->offset + info->size);
    if (!a[2].l) {
        mg_dvm_clear_pending();
        return E_UNKNOWN;
    }
    a[3].i = info->offset;
    a[4].i = info->size;
    a[5].j = info->time_us;
    a[6].i = (i32)info->flags;
    return call_int("muxerWrite", "(IILjava/nio/ByteBuffer;IIJI)I", a);
}

static const mg_jhle k_nmedia[] = {
    { NATIVE_MEDIA, "nInput", "(JI)V", NM_nInput },
    { NATIVE_MEDIA, "nOutput", "(JIIIJI)V", NM_nOutput },
    { NATIVE_MEDIA, "nFormat", "(J[B)V", NM_nFormat },
    { NATIVE_MEDIA, "nError", "(JIILjava/lang/String;)V", NM_nError },
    { NATIVE_MEDIA, "nRead", "(JJ[BII)I", NM_nRead },
    { NATIVE_MEDIA, "nSize", "(J)J", NM_nSize },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_nmedia_natives(void) { return k_nmedia; }
