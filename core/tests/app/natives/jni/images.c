/*
 * A library of the test app `natives` (megler.test.natives.Images): an image reader of native code's, libmediandk's AImageReader,
 * asked for as Chromium asks for the one each video of a page has (gpu/command_buffer/service/image_reader_gl_owner.cc):
 * YUV_420_888 pictures for the graphics processor, a listener, the Java Surface of its window for whoever draws, the newest
 * image taken with its fence, its hardware buffer. Its functions are looked up in the library, which the NDK this is built with
 * does not have for its oldest Android.
 */
#include <jni.h>

#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

typedef struct listener { void *context; void (*fn)(void *context, void *reader); } listener;
typedef struct ahb_desc { uint32_t width, height, layers, format; uint64_t usage; uint32_t stride, rfu0; uint64_t rfu1; } ahb_desc;

#define FUNCTIONS(X)                                                                                                                    \
    X(m, int, AImageReader_newWithUsage, (int32_t, int32_t, int32_t, uint64_t, int32_t, void **))                                      \
    X(m, void, AImageReader_delete, (void *))                                                                                          \
    X(m, int, AImageReader_getWindow, (void *, ANativeWindow **))                                                                      \
    X(m, int, AImageReader_getWidth, (const void *, int32_t *))                                                                        \
    X(m, int, AImageReader_getHeight, (const void *, int32_t *))                                                                       \
    X(m, int, AImageReader_getFormat, (const void *, int32_t *))                                                                       \
    X(m, int, AImageReader_getMaxImages, (const void *, int32_t *))                                                                    \
    X(m, int, AImageReader_acquireNextImage, (void *, void **))                                                                        \
    X(m, int, AImageReader_acquireLatestImageAsync, (void *, void **, int *))                                                          \
    X(m, int, AImageReader_setImageListener, (void *, const listener *))                                                               \
    X(m, void, AImage_delete, (void *))                                                                                                \
    X(m, void, AImage_deleteAsync, (void *, int))                                                                                      \
    X(m, int, AImage_getWidth, (const void *, int32_t *))                                                                              \
    X(m, int, AImage_getHeight, (const void *, int32_t *))                                                                             \
    X(m, int, AImage_getFormat, (const void *, int32_t *))                                                                             \
    X(m, int, AImage_getCropRect, (const void *, int32_t *))                                                                           \
    X(m, int, AImage_getTimestamp, (const void *, int64_t *))                                                                          \
    X(m, int, AImage_getNumberOfPlanes, (const void *, int32_t *))                                                                     \
    X(m, int, AImage_getPlaneData, (const void *, int, uint8_t **, int *))                                                             \
    X(m, int, AImage_getHardwareBuffer, (const void *, void **))                                                                       \
    X(a, jobject, ANativeWindow_toSurface, (JNIEnv *, ANativeWindow *))                                                                \
    X(a, void, AHardwareBuffer_describe, (const void *, ahb_desc *))                                                                   \
    X(a, int, AHardwareBuffer_lock, (void *, uint64_t, int32_t, const void *, void **))                                                \
    X(a, int, AHardwareBuffer_unlock, (void *, int32_t *))

#define TEXTURE_FUNCTIONS(X)                                                                                                            \
    X(a, void *, ASurfaceTexture_fromSurfaceTexture, (JNIEnv *, jobject))                                                              \
    X(a, void, ASurfaceTexture_release, (void *))                                                                                      \
    X(a, ANativeWindow *, ASurfaceTexture_acquireANativeWindow, (void *))                                                              \
    X(a, int, ASurfaceTexture_attachToGLContext, (void *, uint32_t))                                                                   \
    X(a, int, ASurfaceTexture_detachFromGLContext, (void *))                                                                           \
    X(a, int, ASurfaceTexture_updateTexImage, (void *))                                                                                \
    X(a, void, ASurfaceTexture_getTransformMatrix, (void *, float *))                                                                  \
    X(a, int64_t, ASurfaceTexture_getTimestamp, (void *))

#define DECLARE(lib, ret, name, args) static ret (*p_##name) args;
FUNCTIONS(DECLARE)
TEXTURE_FUNCTIONS(DECLARE)

static int g_told;
static void *g_told_of;
static void told(void *context, void *reader)
{
    ++*(int *)context;
    g_told_of = reader;
}

/* A picture's first pixel, or its last, as its hardware buffer has it: R, G, B, A from the lowest byte up. */
static uint32_t pixel(void *image, int last, ahb_desc *d)
{
    void *buffer = NULL, *at = NULL;
    uint32_t value = 0;
    memset(d, 0, sizeof(*d));
    if (p_AImage_getHardwareBuffer(image, &buffer) != 0 || !buffer) return 0;
    p_AHardwareBuffer_describe(buffer, d);
    if (p_AHardwareBuffer_lock(buffer, 3, -1, NULL, &at) != 0 || !at) return 0;
    memcpy(&value, (uint8_t *)at + (last ? ((d->height - 1) * d->stride + d->width - 1) * 4 : 0), 4);
    p_AHardwareBuffer_unlock(buffer, NULL);
    return value;
}

#define SAY(...) at += (size_t)snprintf(text + at, sizeof(text) - at, __VA_ARGS__)
#define LOOK_UP(lib, ret, name, args)                                                                           \
    p_##name = (ret (*) args)dlsym(lib, #name);                                                                 \
    if (!p_##name) {                                                                                            \
        SAY("no %s", #name);                                                                                    \
        return (*env)->NewStringUTF(env, text);                                                                 \
    }

/*
 * A SurfaceTexture of Java's, on an external texture of the context current on this thread, in native code's hands
 * (<android/surface_texture.h>): two frames drawn on its window, each put on the texture; its time and its matrix; off that
 * texture and onto another; let go of, which leaves the texture as it is. `null_too`: what is no SurfaceTexture is none here.
 */
JNIEXPORT jstring JNICALL Java_megler_test_natives_Images_texture(JNIEnv *env, jclass cls, jobject surface_texture, jobject null_too, jint second)
{
    void *a = dlopen("libandroid.so", RTLD_NOW), *t, *u;
    ANativeWindow *win;
    ANativeWindow_Buffer b;
    float m[16];
    int64_t when = 0, later = 0;
    int i, k, posted = 0, updated = 0;
    char text[500];
    size_t at = 0;
    TEXTURE_FUNCTIONS(LOOK_UP)
    memset(m, 0, sizeof(m));
    t = p_ASurfaceTexture_fromSurfaceTexture(env, surface_texture);
    u = p_ASurfaceTexture_fromSurfaceTexture(env, surface_texture);
    SAY("held=%d,%d none=%d", t != NULL, u != NULL && u != t, p_ASurfaceTexture_fromSurfaceTexture(env, null_too) == NULL);
    if (!t || !u) return (*env)->NewStringUTF(env, text);
    p_ASurfaceTexture_release(u);
    win = p_ASurfaceTexture_acquireANativeWindow(t);
    SAY(" window=%d", win != NULL);
    for (k = 0; win && k < 2; k++) {
        ANativeWindow_setBuffersGeometry(win, 4, 4, WINDOW_FORMAT_RGBA_8888);
        if (ANativeWindow_lock(win, &b, NULL) != 0) break;
        for (i = 0; i < 16; i++) ((uint32_t *)b.bits)[i / 4 * b.stride + i % 4] = k ? 0xFF332211u : 0xFF0000FFu;
        posted += ANativeWindow_unlockAndPost(win) == 0;
        updated += p_ASurfaceTexture_updateTexImage(t) == 0;
        if (k) later = p_ASurfaceTexture_getTimestamp(t);
        else when = p_ASurfaceTexture_getTimestamp(t);
    }
    if (win) ANativeWindow_release(win);
    p_ASurfaceTexture_getTransformMatrix(t, m);
    SAY(" posted=%d updated=%d timed=%d matrix=%d,%d,%d", posted, updated, when > 0 && later > when, (int)m[0], (int)m[5], (int)m[13]);
    SAY(" detached=%d", p_ASurfaceTexture_detachFromGLContext(t));
    SAY(" attached=%d again=%d", p_ASurfaceTexture_attachToGLContext(t, (uint32_t)second), p_ASurfaceTexture_updateTexImage(t));
    p_ASurfaceTexture_release(t);
    return (*env)->NewStringUTF(env, text);
}

JNIEXPORT jstring JNICALL Java_megler_test_natives_Images_reader(JNIEnv *env, jclass cls)
{
    void *m = dlopen("libmediandk.so", RTLD_NOW), *a = dlopen("libandroid.so", RTLD_NOW);
    void *r = NULL, *second = NULL, *image = NULL, *other = NULL, *third = NULL;
    ANativeWindow *win = NULL, *same = NULL, *back;
    ANativeWindow_Buffer b;
    listener l = { &g_told, told };
    int32_t w = 0, h = 0, f = 0, n = 0, crop[4] = { -1, -1, -1, -1 };
    int64_t when = 0;
    int fence = 7, rc, rc2, rc3, size = 0, i;
    uint8_t *luma = NULL, *u = NULL, *v = NULL;
    ahb_desc d;
    uint32_t first, last;
    jobject surface;
    jmethodID draw = (*env)->GetStaticMethodID(env, cls, "draw", "(Landroid/view/Surface;I)Z"), valid = (*env)->GetStaticMethodID(env, cls, "valid", "(Landroid/view/Surface;)Z");
    char text[900];
    size_t at = 0;
    FUNCTIONS(LOOK_UP)
    g_told = 0;
    rc = p_AImageReader_newWithUsage(8, 4, 0x23, 0x100, 2, &r);
    rc2 = p_AImageReader_newWithUsage(8, 4, 0x22, 0x100, 1, &second);
    if (second) p_AImageReader_delete(second);
    SAY("made=%d again=%d refused=%d", rc, rc2, p_AImageReader_newWithUsage(0, 4, 0x23, 0x100, 2, &second));
    SAY(",%d", p_AImageReader_newWithUsage(8, 4, 0x22, 0x3, 2, &second));      /* (PRIVATE pictures are not for the CPU to read) */
    if (!r) return (*env)->NewStringUTF(env, text);
    p_AImageReader_getWidth(r, &w);
    p_AImageReader_getHeight(r, &h);
    p_AImageReader_getFormat(r, &f);
    p_AImageReader_getMaxImages(r, &n);
    SAY(" about=%dx%d,%x,%d", w, h, f, n);
    p_AImageReader_setImageListener(r, &l);
    p_AImageReader_getWindow(r, &win);
    p_AImageReader_getWindow(r, &same);
    SAY(" window=%d", win && win == same);
    if (!win) return (*env)->NewStringUTF(env, text);
    image = &l;
    rc = p_AImageReader_acquireLatestImageAsync(r, &image, &fence);
    SAY(" none=%d,%d,%d", rc, image == NULL, fence);

    /* Drawn by native code, at a size of its own: red, the last pixel green. */
    ANativeWindow_setBuffersGeometry(win, 6, 2, WINDOW_FORMAT_RGBA_8888);
    rc = ANativeWindow_lock(win, &b, NULL);
    for (i = 0; rc == 0 && i < 12; i++) ((uint32_t *)b.bits)[i / 6 * b.stride + i % 6] = i == 11 ? 0xFF00FF00u : 0xFF0000FFu;
    if (rc == 0) rc = ANativeWindow_unlockAndPost(win);
    SAY("; drawn=%d told=%d,%d", rc, g_told, g_told_of == r);
    fence = 7;
    rc = p_AImageReader_acquireLatestImageAsync(r, &image, &fence);
    SAY(" taken=%d,%d", rc, fence);
    if (!image) return (*env)->NewStringUTF(env, text);
    p_AImage_getWidth(image, &w);
    p_AImage_getHeight(image, &h);
    p_AImage_getCropRect(image, crop);
    p_AImage_getFormat(image, &f);
    p_AImage_getNumberOfPlanes(image, &n);
    p_AImage_getTimestamp(image, &when);
    first = pixel(image, 0, &d);
    last = pixel(image, 1, &d);
    SAY(" %dx%d %d,%d,%d,%d format=%x planes=%d timed=%d buffer=%ux%u,%u %08x %08x", w, h, crop[0], crop[1], crop[2], crop[3], f, n, when > 0, d.width, d.height, d.format, first, last);
    if (p_AImage_getPlaneData(image, 0, &luma, &size) == 0 && p_AImage_getPlaneData(image, 1, &u, &size) == 0 && p_AImage_getPlaneData(image, 2, &v, &size) == 0)
        SAY(" yuv=%x,%x,%x,%x", luma[0], luma[11], u[0], v[0]);
    p_AImage_delete(image);

    /* Drawn by Java on the Surface of the same window: three pictures, of which two images can be had. */
    surface = p_ANativeWindow_toSurface(env, win);
    back = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    SAY("; surface=%d", back == win);
    if (back) ANativeWindow_release(back);
    if (!surface) return (*env)->NewStringUTF(env, text);
    if (!(*env)->CallStaticBooleanMethod(env, cls, draw, surface, 3)) SAY(" not drawn");
    image = other = third = NULL;
    rc = p_AImageReader_acquireNextImage(r, &image);
    rc2 = p_AImageReader_acquireLatestImageAsync(r, &other, &fence);
    rc3 = p_AImageReader_acquireNextImage(r, &third);
    SAY(" told=%d first=%08x newest=%08x third=%d", g_told, rc == 0 ? pixel(image, 0, &d) : 0, rc2 == 0 ? pixel(other, 1, &d) : 0, rc3);
    if (image) p_AImage_deleteAsync(image, -1);
    if (other) p_AImage_deleteAsync(other, -1);

    /* No one is told any more; and the reader gone, its surface is no surface. */
    p_AImageReader_setImageListener(r, NULL);
    (*env)->CallStaticBooleanMethod(env, cls, draw, surface, 1);
    SAY("; quiet=%d", g_told);
    p_AImageReader_delete(r);
    SAY("; gone=%d", !(*env)->CallStaticBooleanMethod(env, cls, valid, surface));
    return (*env)->NewStringUTF(env, text);
}
