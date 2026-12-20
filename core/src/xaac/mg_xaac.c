/*
 * libxaac's decoder and its MPEG-D DRC decoder behind mg_xaac.h, driven as Android's c2.android.xaac.decoder drives them
 * (frameworks/av, media/codec2/components/xaac/C2SoftXaacDec.cpp): the same calls in the same order.
 */
#include "mg_xaac.h"

#include "ixheaacd_type_def.h"
#include "ixheaacd_error_standards.h"
#include "ixheaacd_apicmd_standards.h"
#include "ixheaacd_memory_standards.h"
#include "ixheaacd_aac_config.h"
#include "impd_apicmd_standards.h"
#include "impd_drc_config_params.h"

IA_ERRORCODE ixheaacd_dec_api(pVOID p_ia_module_obj, WORD32 i_cmd, WORD32 i_idx, pVOID pv_value);
IA_ERRORCODE ia_drc_dec_api(pVOID p_ia_module_obj, WORD32 i_cmd, WORD32 i_idx, pVOID pv_value);

#define DRC_BUF 16384 /* the DRC decoder's input and output: 4096 samples of two channels, as Android gives it */
#define MAX_ALLOCS 24

/* Blocks of memory had for libxaac, each with its size as allocated (to be had again by the decoder made at a flush). */
typedef struct xblocks {
    void *p[2 * MAX_ALLOCS];
    u32 size[2 * MAX_ALLOCS];
    int n;
} xblocks;

struct mg_xaac {
    void *dec, *drc;                   /* the two modules' API objects */
    bool made;                         /* init_decoder went through: the decoder has all its memory and takes calls */
    bool dead;                         /* it could not be made again at a flush: nothing of libxaac's is left, every call fails (mg_xaac_dead) */
    xblocks mem;                       /* the decoder's memory */
    xblocks drc_mem;                   /* the DRC decoder's, made again with each configuration */
    xblocks spare;                     /* at a flush, the memory of the decoder before, for the new one to take (xalloc) */
    u8 *in;                            /* the decoder's input buffer and output buffer (its memory) */
    u32 in_size;
    u8 *out;
    u32 out_size;
    u8 *drc_in, *drc_out;
    i16 *pcm;                          /* what decode hands back: a frame, two channels at most */
    size_t pcm_cap;
    bool initialized, config_flush;    /* C2SoftXaacDec's mIsCodecInitialized, mIsCodecConfigFlushRequired */
    bool drc_present;                  /* mMpegDDRCPresent */
    i32 rate, channels, wordsize, object_type;
    i32 last_frames;                   /* the newest frame's length, for the silence of one that failed */
    i64 units, failed;
    /* What it was opened with, to start again from at a flush. */
    u8 *asc;
    size_t asc_size;
    mg_xaac_drc settings;
};

void mg_xaac_drc_default(mg_xaac_drc *drc)
{
    drc->target_ref_level = 64; /* -16 dB */
    drc->encoded_target_level = -1;
    drc->cut = 127;
    drc->boost = 127;
    drc->heavy = 1;
    drc->effect = 3; /* limited playback range */
}

bool mg_xaac_takes(u32 aot)
{
    return aot == 1 || aot == 2 || aot == 4 || aot == 5 || aot == 17 || aot == 23 || aot == 29 || aot == 39 || aot == 42;
}

u32 mg_xaac_object_type(const u8 *d, size_t n)
{
    u32 aot;
    if (!d || n < 1) return 0;
    aot = d[0] >> 3;
    if (aot == 31) aot = n < 2 ? 0 : 32 + (((u32)(d[0] & 7) << 3) | (d[1] >> 5));
    return aot;
}

/* The tests' allocation that is to fail, counted from 1 (mg_xaac_test_fail_alloc); 0 for none. And the blocks allocated so far. */
static int g_fail_alloc;
static int g_new_blocks; /* (not atomic: the tests read it with one decoder at work) */

void mg_xaac_test_fail_alloc(int n) { g_fail_alloc = n; }

int mg_xaac_test_new_blocks(void) { return g_new_blocks; }

/*
 * Memory for libxaac, aligned as it asks; freed with the decoder (or with the DRC decoder's configuration). At a flush the
 * smallest block of the decoder before that holds it, zeroed as a new one is: the new decoder asks for the same blocks in
 * the same order, and none is had anew. Each flush used to give back an xHE-AAC decoder's memory and ask for it again --
 * some 16 MB in one block, at every loop of a video of Facebook's -- and a 32-bit process short of addresses had no room
 * for it the second time (0.1.0.940).
 */
static void *xalloc(mg_xaac *x, xblocks *list, u32 size, u32 align)
{
    u8 *p;
    size_t raw;
    uintptr_t a;
    int i, best = -1;
    if (list->n >= MAX_ALLOCS) return NULL;
    if (g_fail_alloc > 0 && --g_fail_alloc == 0) return NULL;
    if (align < 8) align = 8;
    raw = (size_t)size + align;
    for (i = 0; i < x->spare.n; i++)
        if (x->spare.p[i] && x->spare.size[i] >= raw && (best < 0 || x->spare.size[i] < x->spare.size[best])) best = i;
    if (best >= 0) {
        p = (u8 *)x->spare.p[best];
        raw = x->spare.size[best];
        x->spare.p[best] = NULL;
        memset(p, 0, raw);
    } else {
        p = (u8 *)mg_try_alloc(raw);
        if (!p) return NULL;
        g_new_blocks++;
    }
    list->p[list->n] = p;
    list->size[list->n++] = (u32)raw;
    a = ((uintptr_t)p + align - 1) & ~(uintptr_t)(align - 1);
    return (void *)a;
}

static void free_list(xblocks *b)
{
    while (b->n > 0) {
        b->n--;
        free(b->p[b->n]);
        b->p[b->n] = NULL;
    }
}

/* The blocks of `from` kept for the decoder made next (spare), `from` left empty. */
static void keep_blocks(mg_xaac *x, xblocks *from)
{
    while (from->n > 0 && x->spare.n < 2 * MAX_ALLOCS) {
        from->n--;
        x->spare.p[x->spare.n] = from->p[from->n];
        x->spare.size[x->spare.n++] = from->size[from->n];
    }
    free_list(from);
}

static u32 blocks_kb(const xblocks *b)
{
    u64 n = 0;
    int i;
    for (i = 0; i < b->n; i++) n += b->size[i];
    return (u32)((n + 1023) >> 10);
}

static bool fatal(IA_ERRORCODE e) { return (e & IA_FATAL_ERROR) != 0; }

static IA_ERRORCODE dec(mg_xaac *x, WORD32 cmd, WORD32 idx, void *v) { return ixheaacd_dec_api(x->dec, cmd, idx, v); }
static IA_ERRORCODE drc(mg_xaac *x, WORD32 cmd, WORD32 idx, void *v) { return ia_drc_dec_api(x->drc, cmd, idx, v); }

/* initXAACDecoder: the API object, the configuration before memory, the memory tables and the memory. */
static bool init_decoder(mg_xaac *x)
{
    UWORD32 size = 0, flag = 1;
    WORD32 n = 0, i;
    void *p;
    if (fatal(ixheaacd_dec_api(NULL, IA_API_CMD_GET_API_SIZE, 0, &size)) || !(x->dec = xalloc(x, &x->mem, size, 4))) return false;
    if (fatal(dec(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_API_PRE_CONFIG_PARAMS, NULL))) return false;
    if (fatal(ia_drc_dec_api(NULL, IA_API_CMD_GET_API_SIZE, 0, &size)) || !(x->drc = xalloc(x, &x->mem, size, 4))) return false;
    if (fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_API_PRE_CONFIG_PARAMS, NULL))) return false;
    /* The stream as an MP4 has it: an AudioSpecificConfig first, then raw access units. */
    if (fatal(dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_MP4FLAG, &flag))) return false;
    /* Two channels at most: more are mixed down by the decoder. */
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DOWNMIX_STEREO, &flag);
    if (fatal(dec(x, IA_API_CMD_GET_MEMTABS_SIZE, 0, &size)) || !(p = xalloc(x, &x->mem, size, 4))) return false;
    if (fatal(dec(x, IA_API_CMD_SET_MEMTABS_PTR, 0, p))) return false;
    if (fatal(dec(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_API_POST_CONFIG_PARAMS, NULL))) return false;
    if (fatal(dec(x, IA_API_CMD_GET_N_MEMTABS, 0, &n))) return false;
    for (i = 0; i < n; i++) {
        WORD32 msize = 0, align = 0, type = 0;
        if (fatal(dec(x, IA_API_CMD_GET_MEM_INFO_SIZE, i, &msize)) || fatal(dec(x, IA_API_CMD_GET_MEM_INFO_ALIGNMENT, i, &align)) ||
            fatal(dec(x, IA_API_CMD_GET_MEM_INFO_TYPE, i, &type)))
            return false;
        if (msize < 0 || align < 0 || !(p = xalloc(x, &x->mem, (u32)msize, (u32)align))) return false;
        if (fatal(dec(x, IA_API_CMD_SET_MEM_PTR, i, p))) return false;
        if (type == IA_MEMTYPE_INPUT) {
            x->in = (u8 *)p;
            x->in_size = (u32)msize;
        } else if (type == IA_MEMTYPE_OUTPUT) {
            x->out = (u8 *)p;
            x->out_size = (u32)msize;
        }
    }
    x->made = x->in && x->out;
    return x->made;
}

/* initXAACDrc: the format's DRC settings (their values as C2SoftXaacDec turns them into libxaac's). */
static void init_drc_settings(mg_xaac *x, const mg_xaac_drc *d)
{
    WORD32 v = d->target_ref_level;
    FLOAT32 f;
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_TARGET_LEVEL, &v);
    v = d->target_ref_level; /* (libxaac turns this one into its own units in place) */
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_TARGET_LOUDNESS, &v);
    f = (FLOAT32)(d->cut < 0 ? 0 : d->cut > 127 ? 127 : d->cut) / 127.0f;
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_CUT, &f);
    f = (FLOAT32)(d->boost < 0 ? 0 : d->boost > 127 ? 127 : d->boost) / 127.0f;
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_BOOST, &f);
    v = d->heavy ? 1 : 0;
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_HEAVY_COMP, &v);
    v = d->effect;
    (void)dec(x, IA_API_CMD_SET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_EFFECT_TYPE, &v);
}

/* configMPEGDDrc: the DRC decoder set up for the stream the decoder found, fed the stream's DRC and loudness configuration. */
static void config_drc(mg_xaac *x)
{
    WORD32 v = 0, i, num_elements = 0, num_config_ext = 0, fmt = 1, sizes[2][16];
    UWORD32 sbr_mode = 0, size = 0;
    void *ptrs[2][16];
    void *p;
    bool any = false;
    free_list(&x->drc_mem);
    x->drc_in = x->drc_out = NULL;
    x->drc_present = false;
    if (fatal(drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_SAMP_FREQ, &x->rate)) ||
        fatal(drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_NUM_CHANNELS, &x->channels)) ||
        fatal(drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_PCM_WDSZ, &x->wordsize)))
        return;
    if (!fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_EFFECT_TYPE, &v))) (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_DRC_EFFECT_TYPE, &v);
    if (!fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_TARGET_LOUDNESS, &v))) (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_DRC_TARGET_LOUDNESS, &v);
    if (!fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_DRC_LOUD_NORM, &v))) (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_DRC_LOUD_NORM, &v);
    (void)dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_SBR_MODE, &sbr_mode);
    if (fatal(drc(x, IA_API_CMD_GET_MEMTABS_SIZE, 0, &size)) || !(p = xalloc(x, &x->drc_mem, size, 4))) return;
    if (fatal(drc(x, IA_API_CMD_SET_MEMTABS_PTR, 0, p)) || fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_API_POST_CONFIG_PARAMS, NULL))) return;
    /* initMPEGDDDrc: its two blocks of memory, and the input and output buffers. */
    for (i = 0; i < 2; i++) {
        WORD32 msize = 0, align = 0, type = 0;
        if (fatal(drc(x, IA_API_CMD_GET_MEM_INFO_SIZE, i, &msize)) || fatal(drc(x, IA_API_CMD_GET_MEM_INFO_ALIGNMENT, i, &align)) ||
            fatal(drc(x, IA_API_CMD_GET_MEM_INFO_TYPE, i, &type)) || msize < 0 || align < 0 || !(p = xalloc(x, &x->drc_mem, (u32)msize, (u32)align)) ||
            fatal(drc(x, IA_API_CMD_SET_MEM_PTR, i, p)))
            return;
    }
    if (!(x->drc_in = (u8 *)xalloc(x, &x->drc_mem, DRC_BUF, 4)) || fatal(drc(x, IA_API_CMD_SET_MEM_PTR, 2, x->drc_in))) return;
    if (!(x->drc_out = (u8 *)xalloc(x, &x->drc_mem, DRC_BUF, 4)) || fatal(drc(x, IA_API_CMD_SET_MEM_PTR, 3, x->drc_out))) return;
    /* The stream's loudness information and DRC configuration, as the decoder found them in its configuration extensions. */
    memset(sizes, 0, sizeof(sizes));
    memset(ptrs, 0, sizeof(ptrs));
    if (fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_EXT_ELE_BUF_SIZES, &sizes[0][0])) ||
        fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_EXT_ELE_PTR, &ptrs)) ||
        fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_SET_BUFF_PTR, NULL)) ||
        fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_NUM_ELE, &num_elements)) ||
        fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_NUM_CONFIG_EXT, &num_config_ext)))
        return;
    for (i = 0; i < num_config_ext && i < 16; i++) {
        if (sizes[0][i] <= 0 || sizes[0][i] > DRC_BUF || !ptrs[0][i]) continue;
        memcpy(x->drc_in, ptrs[0][i], (size_t)sizes[0][i]);
        (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_BITS_FORMAT, &fmt);
        (void)drc(x, IA_API_CMD_SET_INPUT_BYTES_IL_BS, 0, &sizes[0][i]);
        if (!fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_CPY_IL_BSF_BUFF, NULL))) any = true;
    }
    for (i = 0; i < num_elements && i < 16; i++) {
        if (sizes[1][i] <= 0 || sizes[1][i] > DRC_BUF || !ptrs[1][i]) continue;
        memcpy(x->drc_in, ptrs[1][i], (size_t)sizes[1][i]);
        (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_BITS_FORMAT, &fmt);
        (void)drc(x, IA_API_CMD_SET_INPUT_BYTES_IC_BS, 0, &sizes[1][i]);
        if (!fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_CPY_IC_BSF_BUFF, NULL))) any = true;
    }
    if (any) {
        WORD32 frame = sbr_mode == 0 ? 4096 : sbr_mode == 1 ? 2048 : sbr_mode == 3 ? 4096 : 1024, present = 1, out_channels = 0;
        (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_FRAME_SIZE, &frame);
        (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_INT_PRESENT, &present);
        if (fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_CPY_IN_BSF_BUFF, NULL)) || fatal(drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_PROCESS, NULL))) {
            mg_warn("xaac: the stream's MPEG-D DRC configuration was not taken: its sound goes on without it");
            return;
        }
        (void)drc(x, IA_API_CMD_GET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_NUM_CHANNELS, &out_channels);
        x->drc_present = true;
    }
}

/* getXAACStreamInfo */
static bool stream_info(mg_xaac *x)
{
    WORD32 aot = 0;
    if (fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_SAMP_FREQ, &x->rate)) ||
        fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_NUM_CHANNELS, &x->channels)) ||
        fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_PCM_WDSZ, &x->wordsize)))
        return false;
    if (!fatal(dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_XHEAAC_DEC_CONFIG_PARAM_AOT, &aot)) && aot > 0) x->object_type = aot;
    return x->rate > 0 && x->channels > 0 && x->channels <= 8 && x->wordsize == 16;
}

/* configXAACDecoder: an AudioSpecificConfig (or, where that did not finish, the first access unit) through the decoder's start. */
static bool config(mg_xaac *x, const u8 *d, size_t n)
{
    UWORD32 bytes = (UWORD32)n, done = 0;
    WORD32 used = 0;
    if (!n || n > x->in_size) return false;
    memcpy(x->in, d, n);
    (void)dec(x, IA_API_CMD_SET_INPUT_BYTES, 0, &bytes);
    if (x->config_flush) {
        /* A configuration again, after the decoder has run: its own call for a new header. */
        x->initialized = false;
        if (fatal(dec(x, IA_API_CMD_INIT, IA_CMD_TYPE_GA_HDR, NULL))) return false;
    } else if (fatal(dec(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_PROCESS, NULL))) {
        return false;
    }
    if (fatal(dec(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_DONE_QUERY, &done))) return false;
    (void)dec(x, IA_API_CMD_GET_CURIDX_INPUT_BUF, 0, &used);
    if (done) {
        if (!stream_info(x)) return false;
        x->initialized = true;
        config_drc(x);
    }
    return true;
}

mg_xaac *mg_xaac_open(const u8 *asc, size_t n, const mg_xaac_drc *drc_settings)
{
    mg_xaac_drc d;
    mg_xaac *x;
    u32 aot = mg_xaac_object_type(asc, n);
    if (!mg_xaac_takes(aot)) {
        mg_warn("xaac: no decoder of libxaac's for audio object type %u", aot);
        return NULL;
    }
    x = (mg_xaac *)mg_try_alloc(sizeof(*x));
    if (!x) return NULL;
    x->object_type = (i32)aot;
    if (drc_settings) d = *drc_settings;
    else mg_xaac_drc_default(&d);
    if (!init_decoder(x)) {
        mg_warn("xaac: libxaac's decoder could not be made");
        mg_xaac_close(x);
        return NULL;
    }
    init_drc_settings(x, &d);
    if (!config(x, asc, n)) {
        mg_warn("xaac: libxaac's decoder did not take the AudioSpecificConfig (%u bytes, audio object type %u)", (unsigned)n, aot);
        mg_xaac_close(x);
        return NULL;
    }
    x->settings = d;
    x->asc = (u8 *)mg_try_alloc(n);
    if (x->asc) {
        memcpy(x->asc, asc, n);
        x->asc_size = n;
    }
    mg_info("xaac: libxaac's decoder for audio object type %u%s, %d Hz, %d channels%s; its memory %u KB, the DRC decoder's %u KB", aot,
            aot == 42 ? " (xHE-AAC)" : "", x->rate, x->channels, x->drc_present ? ", with the stream's MPEG-D DRC" : "", blocks_kb(&x->mem),
            blocks_kb(&x->drc_mem));
    return x;
}

/* The frame at `pcm` (bytes of the decoder's 16-bit PCM, its channels) made what decode hands back: two channels at most. */
static const i16 *take(mg_xaac *x, const u8 *pcm, u32 bytes, i32 *frames)
{
    i32 ch = x->channels > 0 ? x->channels : 1, out_ch = ch > 2 ? 2 : ch, n = (i32)(bytes / 2 / (u32)ch), i;
    size_t need = (size_t)n * (size_t)out_ch;
    if (n <= 0) return NULL;
    if (need > x->pcm_cap) {
        i16 *p = (i16 *)mg_try_alloc(need * sizeof(i16));
        if (!p) return NULL;
        free(x->pcm);
        x->pcm = p;
        x->pcm_cap = need;
    }
    if (ch == out_ch) memcpy(x->pcm, pcm, need * sizeof(i16));
    else
        for (i = 0; i < n; i++) memcpy(x->pcm + (size_t)i * 2, pcm + (size_t)i * (size_t)ch * 2, 2 * sizeof(i16));
    x->last_frames = n;
    *frames = n;
    return x->pcm;
}

/* Silence of one frame, for a unit that could not be decoded. */
static const i16 *silence(mg_xaac *x, i32 *frames)
{
    i32 n = x->last_frames > 0 ? x->last_frames : 1024, out_ch = x->channels > 2 ? 2 : x->channels > 0 ? x->channels : 2;
    size_t need = (size_t)n * (size_t)out_ch;
    if (need > x->pcm_cap) {
        i16 *p = (i16 *)mg_try_alloc(need * sizeof(i16));
        if (!p) return NULL;
        free(x->pcm);
        x->pcm = p;
        x->pcm_cap = need;
    }
    memset(x->pcm, 0, need * sizeof(i16));
    *frames = n;
    return x->pcm;
}

const i16 *mg_xaac_decode(mg_xaac *x, const u8 *unit, size_t n, i32 *frames)
{
    UWORD32 bytes = (UWORD32)n, done = 0;
    WORD32 used = 0, prerolls = 0, out_bytes = 0, k;
    u32 offset = 0, last = 0, last_bytes = 0;
    IA_ERRORCODE e;
    *frames = 0;
    if (!x || !unit || !n || x->dead) return NULL;
    x->units++;
    if (n > x->in_size) {
        if (!x->failed++) mg_warn("xaac: an access unit of %u bytes is more than the decoder's input (%u bytes)", (unsigned)n, (unsigned)x->in_size);
        return x->initialized ? silence(x, frames) : NULL;
    }
    /* The decoder expects its first frame through its start when the configuration did not finish it (C2SoftXaacDec). */
    if (!x->initialized && (!config(x, unit, n) || !x->initialized)) {
        if (!x->failed++) mg_warn("xaac: the decoder has not started after %lld access units", (long long)x->units);
        return NULL;
    }
    x->config_flush = true;
    memcpy(x->in, unit, n);
    (void)dec(x, IA_API_CMD_SET_INPUT_BYTES, 0, &bytes);
    e = dec(x, IA_API_CMD_EXECUTE, IA_CMD_TYPE_DO_EXECUTE, NULL);
    (void)dec(x, IA_API_CMD_EXECUTE, IA_CMD_TYPE_DONE_QUERY, &done);
    (void)dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_GET_NUM_PRE_ROLL_FRAMES, &prerolls);
    /*
     * USAC's pre-roll: a unit may carry the units before it (AudioPreRoll), whose frames the decoder gives first, one after
     * the other in its output. They only prime the decoder: the unit's own frame, the last, is the one handed back.
     */
    k = 0;
    do {
        if (!done && x->drc_present) {
            void *payload = NULL;
            WORD32 size = 0, fmt = 1, gain_stream = 1;
            (void)dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_GAIN_PAYLOAD_LEN, &size);
            (void)dec(x, IA_API_CMD_GET_CONFIG_PARAM, IA_ENHAACPLUS_DEC_CONFIG_GAIN_PAYLOAD_BUF, &payload);
            if (size > 0 && size <= DRC_BUF && payload) {
                (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_PARAM_BITS_FORMAT, &fmt);
                memcpy(x->drc_in, payload, (size_t)size);
                (void)drc(x, IA_API_CMD_SET_INPUT_BYTES_BS, 0, &size);
                (void)drc(x, IA_API_CMD_SET_CONFIG_PARAM, IA_DRC_DEC_CONFIG_GAIN_STREAM_FLAG, &gain_stream);
                (void)drc(x, IA_API_CMD_INIT, IA_CMD_TYPE_INIT_CPY_BSF_BUFF, NULL);
            }
        }
        (void)dec(x, IA_API_CMD_GET_CURIDX_INPUT_BUF, 0, &used);
        out_bytes = 0;
        (void)dec(x, IA_API_CMD_GET_OUTPUT_BYTES, 0, &out_bytes);
        if (out_bytes < 0 || offset + (u32)out_bytes > x->out_size) break;
        if (x->drc_present && out_bytes > 0 && out_bytes <= DRC_BUF) {
            memcpy(x->drc_in, x->out + offset, (size_t)out_bytes);
            (void)drc(x, IA_API_CMD_SET_INPUT_BYTES, 0, &out_bytes);
            if (!fatal(drc(x, IA_API_CMD_EXECUTE, IA_CMD_TYPE_DO_EXECUTE, NULL))) memcpy(x->out + offset, x->drc_out, (size_t)out_bytes);
        }
        last = offset;
        last_bytes = (u32)out_bytes;
        offset += (u32)out_bytes;
    } while (++k < prerolls);
    if (e != IA_NO_ERROR || !last_bytes) {
        if (!x->failed++) mg_warn("xaac: access unit %lld of %u bytes not decoded (0x%x): a frame of silence instead", (long long)x->units, (unsigned)n, (unsigned)e);
        if (!last_bytes || fatal(e)) return silence(x, frames);
    }
    return take(x, x->out + last, last_bytes, frames);
}

i32 mg_xaac_rate(const mg_xaac *x) { return x ? x->rate : 0; }

bool mg_xaac_dead(const mg_xaac *x) { return x && x->dead; }

i32 mg_xaac_channels(const mg_xaac *x) { return !x ? 0 : x->channels > 2 ? 2 : x->channels; }

/*
 * The decoder's memory of the stream dropped, its configuration kept: libxaac's decoder made again, in the memory of the
 * one before (xalloc), and started with the same AudioSpecificConfig and settings. Not Android's configflushDecode
 * (IA_CMD_TYPE_FLUSH_MEM twice): after that every access unit failed (0x80000000), and a video that looped or was sought
 * in went on in silence -- Facebook's, whose player flushes at each loop (0.1.0.874: 234 of 558 units).
 */
void mg_xaac_flush(mg_xaac *x)
{
    if (!x || !x->asc || x->dead) return;
    keep_blocks(x, &x->drc_mem);
    keep_blocks(x, &x->mem);
    x->dec = x->drc = NULL;
    x->in = x->out = x->drc_in = x->drc_out = NULL;
    x->in_size = x->out_size = 0;
    x->initialized = x->config_flush = x->drc_present = x->made = false;
    if (!init_decoder(x)) {
        /*
         * Dead, and nothing of libxaac's kept: init_decoder can stop with an API object made and its tables not (the
         * memory short), and made was still the last decoder's -- the close then told that half-made object the end of its
         * input and libxaac wrote through null (Facebook on 0.1.0.940, "could not be made again at a flush" first, then a
         * fault in mg_xaac_close). Decode gives nothing from now on and the codec says so to the app (mg_xaac_dead,
         * drivers/mg_java_media.c), as Android's MediaCodec goes to its error state.
         */
        free_list(&x->drc_mem);
        free_list(&x->mem);
        free_list(&x->spare);
        x->dec = x->drc = NULL;
        x->in = x->out = NULL;
        x->in_size = x->out_size = 0;
        x->made = false;
        x->dead = true;
        mg_warn("xaac: libxaac's decoder could not be made again at a flush: the codec has failed (its app is told)");
        return;
    }
    init_drc_settings(x, &x->settings);
    if (!config(x, x->asc, x->asc_size)) mg_warn("xaac: libxaac's decoder did not take the AudioSpecificConfig again at a flush");
    free_list(&x->spare);
}

void mg_xaac_close(mg_xaac *x)
{
    if (!x) return;
    /*
     * The end of its input told only to a decoder that was made whole: one whose memory could not all be had (a 32-bit
     * process short of addresses) has an API object without its tables, and libxaac wrote through null there -- Instagram
     * ended at its next video so, the decoder said "could not be made" first (0.1.0.880 and 885).
     */
    if (x->dec && x->made && !x->dead) (void)dec(x, IA_API_CMD_INPUT_OVER, 0, NULL);
    if (x->units) mg_info("xaac: a decoder closed after %lld access units, %lld not decoded", (long long)x->units, (long long)x->failed);
    free_list(&x->drc_mem);
    free_list(&x->mem);
    free_list(&x->spare);
    free(x->pcm);
    free(x->asc);
    free(x);
}
