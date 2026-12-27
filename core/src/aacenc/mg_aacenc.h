/*
 * Sound encoded as AAC LC in the core, for an app that records with MediaCodec or MediaRecorder: VisualOn's encoder, which was Android's own
 * (OMX.google.aac.encoder, frameworks/av/media/libstagefright/codecs/aacenc) until Android took another, Apache License 2.0.
 *
 * Its own files are in core/third_party/vo-aacenc (its README.md says which tag, and what was taken); each of its C files is compiled by one
 * mg_aacenc_lib_*.c of this folder. Windows has an AAC encoder too (Media Foundation's); this one is the same on every host, and is told in one call
 * what Media Foundation wants a transform, two media types and a sample for.
 */
#ifndef MG_AACENC_H
#define MG_AACENC_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_aacenc mg_aacenc;

/* The frames of sound in an access unit, and the most bytes one has (6144 bits a channel). */
#define MG_AACENC_FRAMES 1024
#define MG_AACENC_UNIT 1536
/* How many frames late the sound comes out of a decoder: what the encoder looks ahead for, and the decoder's own first frame. */
#define MG_AACENC_DELAY 1600

/* Whether AAC has this rate (8000 to 96000 Hz, twelve of them). */
bool mg_aacenc_rate(i32 rate);

/*
 * An encoder of 16-bit sound of one channel or two at about `bits` a second (0: one and a half for each sample, 64000 a channel at most; what the
 * encoder does not do at this rate: what it takes for it, as Android's did); its AudioSpecificConfig into `asc`. NULL, and a line in the log, for a rate or channels AAC LC has not here.
 */
mg_aacenc *mg_aacenc_open(i32 rate, i32 channels, i32 bits, u8 asc[2]);

/* The next access unit, with no header, of MG_AACENC_FRAMES frames of interleaved samples: how many bytes are in `out`, which has MG_AACENC_UNIT; 0 when it failed. */
i32 mg_aacenc_encode(mg_aacenc *a, const i16 *pcm, u8 *out);

i32 mg_aacenc_channels(const mg_aacenc *a);

void mg_aacenc_close(mg_aacenc *a);

#ifdef __cplusplus
}
#endif

#endif
