/*
 * VisualOn's AAC encoder behind mg_aacenc.h, driven as Android's OMX.google.aac.encoder drove it (SoftAACEncoder.cpp).
 */
#include "mg_aacenc.h"

#include "../../third_party/vo-aacenc/voAAC.h"
#include "../../third_party/vo-aacenc/voMem.h"

struct mg_aacenc {
    VO_AUDIO_CODECAPI api;
    VO_MEM_OPERATOR mem;
    VO_HANDLE enc;
    i32 channels;
};

static VO_U32 VO_API m_alloc(VO_S32 id, VO_MEM_INFO *info)
{
    info->VBuffer = malloc(info->Size);
    return info->VBuffer ? 0 : VO_ERR_OUTOF_MEMORY;
}
static VO_U32 VO_API m_free(VO_S32 id, VO_PTR p) { free(p); return 0; }
static VO_U32 VO_API m_set(VO_S32 id, VO_PTR p, VO_U8 value, VO_U32 n) { memset(p, value, n); return 0; }
static VO_U32 VO_API m_copy(VO_S32 id, VO_PTR to, VO_PTR from, VO_U32 n) { memcpy(to, from, n); return 0; }
static VO_U32 VO_API m_check(VO_S32 id, VO_PTR p, VO_U32 n) { return 0; }

static const i32 k_rates[] = { 96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000 };

static int rate_index(i32 rate)
{
    int i;
    for (i = 0; i < (int)MG_COUNT(k_rates); i++) if (k_rates[i] == rate) return i;
    return -1;
}

bool mg_aacenc_rate(i32 rate) { return rate_index(rate) >= 0; }

mg_aacenc *mg_aacenc_open(i32 rate, i32 channels, i32 bits, u8 asc[2])
{
    const int index = rate_index(rate);
    VO_CODEC_INIT_USERDATA user;
    AACENC_PARAM param;
    mg_aacenc *a;
    if (index < 0 || channels < 1 || channels > 2) {
        mg_warn("aac: no encoder for %d Hz in %d channels", rate, channels);
        return NULL;
    }
    a = (mg_aacenc *)mg_alloc(sizeof(*a));
    a->channels = channels;
    a->mem.Alloc = m_alloc;
    a->mem.Copy = m_copy;
    a->mem.Free = m_free;
    a->mem.Set = m_set;
    a->mem.Check = m_check;
    memset(&user, 0, sizeof(user));
    user.memflag = VO_IMF_USERMEMOPERATOR;
    user.memData = &a->mem;
    memset(&param, 0, sizeof(param));
    param.sampleRate = rate;
    param.bitRate = bits > 0 ? bits : (rate * 3 / 2 < 64000 ? rate * 3 / 2 : 64000) * channels;
    param.nChannels = (short)channels;
    if (voGetAACEncAPI(&a->api) != VO_ERR_NONE || a->api.Init(&a->enc, VO_AUDIO_CodingAAC, &user) != VO_ERR_NONE || !a->enc) {
        mg_warn("aac: the encoder found no memory");
        free(a);
        return NULL;
    }
    if (a->api.SetParam(a->enc, VO_PID_AAC_ENCPARAM, &param) != VO_ERR_NONE) {
        mg_warn("aac: the encoder does not take %d Hz in %d channels at %d bits a second", rate, channels, bits);
        mg_aacenc_close(a);
        return NULL;
    }
    asc[0] = (u8)(2 << 3 | index >> 1);
    asc[1] = (u8)((index & 1) << 7 | channels << 3);
    return a;
}

i32 mg_aacenc_encode(mg_aacenc *a, const i16 *pcm, u8 *out)
{
    VO_CODECBUFFER in, unit;
    VO_AUDIO_OUTPUTINFO info;
    memset(&in, 0, sizeof(in));
    memset(&unit, 0, sizeof(unit));
    memset(&info, 0, sizeof(info));
    in.Buffer = (VO_PBYTE)pcm;
    in.Length = (VO_U32)(MG_AACENC_FRAMES * a->channels * (int)sizeof(i16));
    unit.Buffer = out;
    unit.Length = MG_AACENC_UNIT;
    if (a->api.SetInputData(a->enc, &in) != VO_ERR_NONE || a->api.GetOutputData(a->enc, &unit, &info) != VO_ERR_NONE) return 0;
    return unit.Length <= MG_AACENC_UNIT ? (i32)unit.Length : 0;
}

i32 mg_aacenc_channels(const mg_aacenc *a) { return a->channels; }

void mg_aacenc_close(mg_aacenc *a)
{
    if (!a) return;
    if (a->enc) a->api.Uninit(a->enc);
    free(a);
}
