/*
 * megler.media.ReaderTexture's native methods: the pictures drawn on image readers' surfaces, handed to the readers
 * (ndk/mg_image_reader.c), and taken from them again by Java's android.media.ImageReader.
 */
#include <string.h>

#include "../dvm/mg_dvm_internal.h"
#include "../jni/mg_jni.h"
#include "../ndk/mg_image_reader.h"
#include "mg_java.h"
#include "mg_java_gfx.h"

#define N(name) static void name(mg_jcall *c)
#define READER ((mg_image_reader *)(mg_addr)c->args[0].j)
#define IMAGE ((mg_image *)(mg_addr)c->args[0].j)

N(RT_nNew) { c->ret.j = (i64)(mg_addr)mg_image_reader_new(c->args[0].i, c->args[1].i, c->args[2].i, (u64)c->args[3].j, c->args[4].i); }
N(RT_nOpen) { c->ret.z = mg_image_reader_open(READER); }
N(RT_nClose) { if (READER) mg_image_reader_close(READER); }
N(RT_nLetGo) { mg_image_reader_let_go(READER); }
/* nDisplay(long reader, int which): where its pictures are drawn is known before the first (SurfaceTexture's reader). */
N(RT_nDisplay) { mg_image_reader_on_display(READER, c->args[1].i); }
N(RT_nOnGraphicsProcessor) { c->ret.z = mg_mcodec_frame_on_gpu((const mg_mframe *)(mg_addr)c->args[0].j); }

/* The core's bitmap of an android.graphics.Bitmap: its field mNative. */
static i64 bitmap_of(mg_jobj *bitmap)
{
    mg_jvalue v;
    v.j = 0;
    if (!bitmap || !mg_dvm_get_field(bitmap, "mNative", &v)) mg_dvm_clear_pending();
    return v.j;
}

/* nBitmap(long reader, Bitmap b, long when): the bitmap's picture, its alpha premultiplied as it is. */
N(RT_nBitmap)
{
    const i64 bm = bitmap_of(c->args[1].l);
    mg_java_gfx_bitmap b;
    mg_image *i;
    u8 *d;
    i32 y;
    c->ret.z = 0;
    if (!bm || !mg_java_gfx_bitmap_info(bm, &b) || !(i = mg_image_reader_begin(READER, b.width, b.height))) return;
    if (!(d = mg_image_pixels(i))) {
        mg_image_reader_give_up(i);
        return;
    }
    for (y = 0; y < b.height; y++) mg_java_gfx_swap(d + (size_t)y * (size_t)b.width * 4, (const u8 *)b.pixels + (size_t)y * (size_t)b.stride, (size_t)b.width);
    mg_image_reader_post(i, c->args[2].j);
    c->ret.z = 1;
}

/* nRgba(long reader, long addr, int w, int h, boolean flip, long when): a native producer's R, G, B, A, the bottom row first when flip. */
N(RT_nRgba)
{
    const u8 *s = (const u8 *)(mg_addr)c->args[1].j;
    const i32 w = c->args[2].i, h = c->args[3].i;
    const bool flip = c->args[4].z, opaque = mg_java_gfx_raw_is_opaque();
    const size_t row = (size_t)w * 4;
    mg_image *i;
    u8 *d;
    i32 x, y;
    c->ret.z = 0;
    mg_java_gfx_raw_opaque(false);
    if (!s || !(i = mg_image_reader_begin(READER, w, h))) return;
    if (!(d = mg_image_pixels(i))) {
        mg_image_reader_give_up(i);
        return;
    }
    for (y = 0; y < h; y++, d += row) {
        memcpy(d, s + (size_t)(flip ? h - 1 - y : y) * row, row);
        for (x = 0; opaque && x < w; x++) d[x * 4 + 3] = 255;
    }
    mg_image_reader_post(i, c->args[5].j);
    c->ret.z = 1;
}

static bool copy_frame(void *handle, void *frame) { return mg_mcodec_frame_copy((mg_mframe *)frame, handle); }

/*
 * nFrame(long reader, long frame, int w, int h, long when): a decoder's picture. One on the graphics processor stays there
 * where it can; else it comes into memory. One there as luma and chroma goes as it is where the reader is to have it so.
 */
N(RT_nFrame)
{
    mg_mframe *f = (mg_mframe *)(mg_addr)c->args[1].j;
    const megler_codec_picture *p;
    mg_image *i;
    bool there;
    c->ret.z = 0;
    if (!f || !(i = mg_image_reader_begin(READER, c->args[2].i, c->args[3].i))) return;
    if (mg_mcodec_frame_on_gpu(f) && mg_image_picture(i, copy_frame, f)) {
        mg_image_reader_post(i, c->args[4].j);
        c->ret.z = 1;
        return;
    }
    p = mg_mcodec_frame_picture(f);
    if (!p || p->width != c->args[2].i || p->height != c->args[3].i) {
        mg_image_reader_give_up(i);
        return;
    }
    if (p->format == MEGLER_CODEC_NV12 && mg_image_reader_wants_yuv(READER)) {
        i32 stride = 0, y;
        u8 *chroma = NULL, *luma = mg_image_yuv(i, &stride, &chroma);
        const size_t pairs = (size_t)((p->width + 1) / 2) * 2;
        for (y = 0; luma && y < p->height; y++) memcpy(luma + (size_t)y * (size_t)stride, p->data + (size_t)y * (size_t)p->stride, (size_t)p->width);
        for (y = 0; luma && y < (p->height + 1) / 2; y++) memcpy(chroma + (size_t)y * (size_t)stride, p->chroma + (size_t)y * (size_t)p->chroma_stride, pairs);
        there = luma != NULL;
    } else {
        u8 *d = mg_image_pixels(i);
        there = d && mg_mcodec_render_rgba(p, d, p->width, p->height, p->width * 4);
    }
    if (!there) {
        mg_image_reader_give_up(i);
        return;
    }
    mg_image_reader_post(i, c->args[4].j);
    c->ret.z = 1;
}

/* nTake(long reader, boolean latest, long[] about) -> an image: 0 none waits, -1 the app has as many as it may; about = { width, height, time } */
N(RT_nTake)
{
    mg_jobj *a = c->args[2].l;
    mg_image *i = NULL;
    const int status = mg_image_reader_take(READER, c->args[1].z, &i);
    c->ret.j = status == MG_IMAGE_OK ? (i64)(mg_addr)i : status == MG_IMAGE_TOO_MANY ? -1 : 0;
    if (i && a && a->u.arr.len >= 3) {
        i64 *out = (i64 *)a->u.arr.data;
        i32 w, h;
        mg_image_about(i, &w, &h, &out[2]);
        out[0] = w;
        out[1] = h;
    }
}

N(RT_nGiveBack) { mg_image_give_back(IMAGE); }
N(RT_nBuffer) { c->ret.l = mg_java_hardware_buffer(mg_image_buffer(IMAGE)); }

/* nPlane(long image, int index, int[] strides) -> its bytes; strides = { row, pixel } */
N(RT_nPlane)
{
    mg_jobj *a = c->args[2].l;
    mg_image_plane p[3];
    const int n = mg_image_planes(IMAGE, p), k = c->args[1].i;
    c->ret.l = NULL;
    if (k < 0 || k >= n || !a || a->u.arr.len < 2) return;
    ((i32 *)a->u.arr.data)[0] = p[k].row_stride;
    ((i32 *)a->u.arr.data)[1] = p[k].pixel_stride;
    c->ret.l = mg_jni_new_direct_buffer(p[k].data, p[k].size);
}

#define RT(name, sig, fn) { "megler/media/ReaderTexture", name, sig, fn }
static const mg_jhle k_images[] = {
    RT("nNew", "(IIIJI)J", RT_nNew),
    RT("nOpen", "(J)Z", RT_nOpen),
    RT("nClose", "(J)V", RT_nClose),
    RT("nLetGo", "(J)V", RT_nLetGo),
    RT("nDisplay", "(JI)V", RT_nDisplay),
    RT("nOnGraphicsProcessor", "(J)Z", RT_nOnGraphicsProcessor),
    RT("nBitmap", "(JLandroid/graphics/Bitmap;J)Z", RT_nBitmap),
    RT("nRgba", "(JJIIZJ)Z", RT_nRgba),
    RT("nFrame", "(JJIIJ)Z", RT_nFrame),
    RT("nTake", "(JZ[J)J", RT_nTake),
    RT("nGiveBack", "(J)V", RT_nGiveBack),
    RT("nBuffer", "(J)Landroid/hardware/HardwareBuffer;", RT_nBuffer),
    RT("nPlane", "(JI[I)Ljava/nio/ByteBuffer;", RT_nPlane),
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_images_natives(void) { return k_images; }
