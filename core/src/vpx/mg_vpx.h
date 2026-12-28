/*
 * VP9 and VP8 decoded by libvpx, the decoder of both that Android has as c2.android.vp9.decoder and c2.android.vp8.decoder
 * (external/libvpx, BSD licence).
 *
 * Every Android phone decodes VP9 and VP8 (its compatibility definition asks for both), and apps and servers count on it:
 * YouTube has some of a video's sizes in VP9 alone, and its player, told to show one of those, started such a video again
 * and again and never showed it where there was no VP9 decoder. Windows 10 Mobile has none: Media Foundation's there takes
 * H.264 and H.265.
 *
 * libvpx's own files are in core/third_party/libvpx, as they are in AOSP (its README.md says which version, and what was
 * taken): the decoders alone, 8 bits a sample, with their NEON functions on ARM and in plain C elsewhere. Each of its C files
 * is compiled by one mg_vpx_lib_*.c of this folder (mg_vpx_config.h). The build scripts name core/third_party/libvpx as an
 * include path.
 *
 * A decoder has threads of its own (libvpx's workers) and gives a picture for each sample that shows one, at once: VP9 and
 * VP8 have no pictures out of order. Calls for one decoder come one at a time; any thread.
 */
#ifndef MG_VPX_H
#define MG_VPX_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* (MEGLER_API: the shell's MediaCodec calls these, and on a PC the shell and the core are two images.) */
#include "../../include/megler.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_vpx mg_vpx;

/* A picture, 8 bits a sample, its chroma at half the size both ways (4:2:0), in the decoder's memory until its next call. */
typedef struct mg_vpx_picture {
    int32_t width, height;
    const uint8_t *y, *u, *v;
    int32_t y_stride, uv_stride;
    int32_t matrix;                        /* as the stream says: 1 BT.601, 2 BT.709 (MEGLER_CODEC_BT601, _BT709), 0 it does not */
    bool full_range;
} mg_vpx_picture;

/*
 * A decoder of VP9, or of VP8, with as many threads as `threads` says (0: as the processor has, four at most). NULL, and a
 * line in the log, when there is no memory for it.
 */
MEGLER_API mg_vpx *mg_vpx_open(bool vp9, int32_t threads);

/*
 * One sample: a frame, or the frames of a VP9 superframe. True when it was decoded; `shown` then says whether it gave a
 * picture, in *out (a frame that is only to be referred to gives none). False for a sample that cannot be decoded -- it is
 * damaged, or refers to a frame that never came, as after a seek before the next key frame -- and mg_vpx_error says why. The
 * decoder goes on with the next.
 */
MEGLER_API bool mg_vpx_decode(mg_vpx *v, const uint8_t *sample, size_t n, mg_vpx_picture *out, bool *shown);
MEGLER_API const char *mg_vpx_error(const mg_vpx *v);

MEGLER_API void mg_vpx_close(mg_vpx *v);

/* A picture as NV12: the luma's rows, and the U and V of each pair of rows side by side (a last odd row or column has its own). */
MEGLER_API void mg_vpx_nv12(const mg_vpx_picture *p, uint8_t *y, int32_t y_stride, uint8_t *uv, int32_t uv_stride);

/* Which libvpx this is ("v1.15.2"), for the log. */
MEGLER_API const char *mg_vpx_version(void);

#ifdef __cplusplus
}
#endif

#endif
