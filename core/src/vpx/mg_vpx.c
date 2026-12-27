/* VP9 and VP8 through libvpx: mg_vpx.h. */
#include "mg_vpx.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../host/mg_host.h"
#include "../mg_base.h"
#include "../../third_party/libvpx/vpx/vp8dx.h"
#include "../../third_party/libvpx/vpx/vpx_decoder.h"
#include "../../third_party/libvpx/vpx_config.h"

#if HAVE_NEON
#if defined(_M_ARM64) && defined(_MSC_VER) && !defined(__clang__)
#include <arm64_neon.h>
#else
#include <arm_neon.h>
#endif
#endif

#if VPX_ARCH_ARM
/* What libvpx asks as it starts, to choose among its functions: they are chosen as it is compiled here (vpx_config.h). */
int arm_cpu_caps(void);
int arm_cpu_caps(void) { return 0; }
#endif

struct mg_vpx {
    vpx_codec_ctx_t ctx;
    bool vp9;
    char why[160];                     /* the last failure */
};

const char *mg_vpx_version(void) { return vpx_codec_version_str(); }

mg_vpx *mg_vpx_open(bool vp9, i32 threads)
{
    vpx_codec_dec_cfg_t cfg;
    vpx_codec_err_t e;
    mg_vpx *v = (mg_vpx *)calloc(1, sizeof(*v));
    if (!v) return NULL;
    v->vp9 = vp9;
    memset(&cfg, 0, sizeof(cfg));
    if (threads <= 0) threads = mg_cpu_count();
    cfg.threads = (unsigned)(threads > 4 ? 4 : threads < 1 ? 1 : threads);
    e = vpx_codec_dec_init(&v->ctx, vp9 ? vpx_codec_vp9_dx() : vpx_codec_vp8_dx(), &cfg, 0);
    if (e != VPX_CODEC_OK) {
        mg_warn("vpx: libvpx would not make a decoder of %s (%s)", vp9 ? "VP9" : "VP8", vpx_codec_err_to_string(e));
        free(v);
        return NULL;
    }
    if (vp9 && cfg.threads > 1) {
        /* A picture's rows of blocks side by side too, not its tiles alone (a picture under 512 across has one tile), and each
         * row's edges smoothed as soon as it is there. */
        vpx_codec_control(&v->ctx, VP9D_SET_ROW_MT, 1);
        vpx_codec_control(&v->ctx, VP9D_SET_LOOP_FILTER_OPT, 1);
    }
    return v;
}

void mg_vpx_close(mg_vpx *v)
{
    if (!v) return;
    vpx_codec_destroy(&v->ctx);
    free(v);
}

const char *mg_vpx_error(const mg_vpx *v) { return v->why; }

bool mg_vpx_decode(mg_vpx *v, const u8 *sample, size_t n, mg_vpx_picture *out, bool *shown)
{
    vpx_codec_iter_t at = NULL;
    const vpx_image_t *img;
    vpx_codec_err_t e;
    *shown = false;
    if (!n || n > 0x7fffffff) {
        snprintf(v->why, sizeof(v->why), "a sample of %u bytes", (unsigned)n);
        return false;
    }
    e = vpx_codec_decode(&v->ctx, sample, (unsigned)n, NULL, 0);
    if (e != VPX_CODEC_OK) {
        const char *more = vpx_codec_error_detail(&v->ctx);
        snprintf(v->why, sizeof(v->why), "%s%s%s", vpx_codec_err_to_string(e), more ? ": " : "", more ? more : "");
        /* (What it had decoded before the failure is not shown again.) */
        while (vpx_codec_get_frame(&v->ctx, &at)) {}
        return false;
    }
    /* One picture at most for a sample: the last, should a stream's superframe show two. */
    while ((img = vpx_codec_get_frame(&v->ctx, &at)) != NULL) {
        if (img->fmt != VPX_IMG_FMT_I420 || !img->d_w || !img->d_h) {
            snprintf(v->why, sizeof(v->why), "a picture of a form that is not 4:2:0 of 8 bits (0x%x, %ux%u)", (unsigned)img->fmt, img->d_w, img->d_h);
            return false;
        }
        memset(out, 0, sizeof(*out));
        out->width = (i32)img->d_w;
        out->height = (i32)img->d_h;
        out->y = img->planes[VPX_PLANE_Y];
        out->u = img->planes[VPX_PLANE_U];
        out->v = img->planes[VPX_PLANE_V];
        out->y_stride = img->stride[VPX_PLANE_Y];
        out->uv_stride = img->stride[VPX_PLANE_U];
        out->matrix = img->cs == VPX_CS_BT_709 ? 2 : img->cs == VPX_CS_BT_601 || img->cs == VPX_CS_SMPTE_170 ? 1 : 0;
        out->full_range = img->range == VPX_CR_FULL_RANGE;
        *shown = true;
    }
    return true;
}

void mg_vpx_nv12(const mg_vpx_picture *p, u8 *y, i32 y_stride, u8 *uv, i32 uv_stride)
{
    const i32 cw = (p->width + 1) / 2, ch = (p->height + 1) / 2;
    i32 row;
    for (row = 0; row < p->height; row++) memcpy(y + (size_t)row * (size_t)y_stride, p->y + (ptrdiff_t)row * p->y_stride, (size_t)p->width);
    for (row = 0; row < ch; row++) {
        const u8 *u = p->u + (ptrdiff_t)row * p->uv_stride, *v = p->v + (ptrdiff_t)row * p->uv_stride;
        u8 *to = uv + (size_t)row * (size_t)uv_stride;
        i32 x = 0;
#if HAVE_NEON
        for (; x + 16 <= cw; x += 16) {
            uint8x16x2_t pair;
            pair.val[0] = vld1q_u8(u + x);
            pair.val[1] = vld1q_u8(v + x);
            vst2q_u8(to + 2 * x, pair);
        }
#endif
        for (; x < cw; x++) {
            to[2 * x] = u[x];
            to[2 * x + 1] = v[x];
        }
    }
}
