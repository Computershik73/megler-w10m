/*
 * Opus decoded in the core, with Xiph's libopus (core/third_party/opus, BSD), as every Android has it (c2.android.opus.decoder, OMX.google.opus.decoder). Neither Windows' decoders nor BlackBerry
 * 10's have it. Telegram's voice notes are Opus, and it asks Android for the decoder: they were silent, with no word of why.
 *
 * As Android's does it (C2SoftOpusDec): 48 kHz whatever the header says; the header's gain; the sound before the stream's own beginning (the codec's delay, csd-1 or the header's pre-skip) left
 * out at its start, and the pre-roll (csd-2) after a seek. More than two channels are mixed down to two, which is what Megler's sound takes.
 */
#ifndef MG_OPUS_H
#define MG_OPUS_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_opus mg_opus;

/* Whether that is a stream's header: "OpusHead", or Android's three in one ("AOPUSHDR"). */
bool mg_opus_is_head(const u8 *d, size_t n);
/* A decoder. `csd`: the header, the codec's delay and the pre-roll (nanoseconds, eight bytes each), any of them NULL; with no header `channels` are what comes out. NULL, and a line in the log, for a header libopus does not take. */
mg_opus *mg_opus_open(const u8 *const csd[3], const size_t csd_size[3], i32 channels);
/* A packet, of that time: 16-bit samples, interleaved, in the decoder's memory until the next call, and how many frames (0 where all of it is left out). NULL for one that is no Opus. */
const i16 *mg_opus_decode(mg_opus *o, const u8 *d, size_t n, i64 time_us, i32 *frames);
i32 mg_opus_channels(const mg_opus *o);
/* A seek. */
void mg_opus_flush(mg_opus *o);
void mg_opus_close(mg_opus *o);

#ifdef __cplusplus
}
#endif

#endif
