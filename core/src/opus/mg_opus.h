/*
 * Opus, decoded in the core with Xiph's libopus -- the library that is Android's decoder of it too (external/libopus
 * behind c2.android.opus.decoder, OMX.google.opus.decoder), BSD licence. Every Android phone decodes Opus, and none of
 * the shells has a decoder an app's MediaCodec could be given: WhatsApp's voice notes (Ogg Opus, played by ExoPlayer) ran
 * to their end with no sound, as ExoPlayer found no decoder for audio/opus and chose no track.
 *
 * libopus' own files are in core/third_party/opus, unchanged, the decoder's alone and their folders made one (its
 * README.md says what was taken). Each of its C files is compiled by one mg_opus_lib_*.c of this folder, as
 * mg_opus_config.h says. No build script names the folder: libopus includes its headers with "", from beside the file.
 *
 * As C2SoftOpusDec does it (frameworks/av, media/codec2/components/opus): the sound is 48000 Hz whatever the stream was
 * made from, in the stream's channels (up to 8, in the order Vorbis has them); csd-0 is the OpusHead, whose gain is
 * applied; csd-1 is how much is left out at the beginning, and csd-2 how much after a seek, in nanoseconds, 8 bytes each.
 * A packet that is wholly left out gives nothing, and one cut at its beginning keeps its time.
 */
#ifndef MG_OPUS_H
#define MG_OPUS_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

#define MG_OPUS_RATE 48000

typedef struct mg_opus mg_opus;

/*
 * A decoder for these csd-0, csd-1 and csd-2 (sizes 0 for those there are not; csd-0 may hold all three behind Android's
 * markers, "AOPUSHDR"). Without a csd-0 it is one for `channels` (1 or 2, anything else is 2), until the head comes in a
 * buffer (mg_opus_config). NULL, with a line in the log, for a head that is none, or where there is no memory.
 */
mg_opus *mg_opus_open(const u8 *const csd[3], const size_t csd_size[3], i32 channels);

/*
 * A buffer before the first packet that may be the head, or what is left out after it: `flagged` where the app says it is
 * codec-specific data. True when it was that and is done with -- one sent again after a packet too, which Android ignores.
 */
bool mg_opus_config(mg_opus *o, const u8 *d, size_t n, bool flagged);

/*
 * One packet. Its PCM, 16-bit and interleaved, stays in the decoder's memory until the next call; `*frames` is how many
 * sample frames (0: nothing of it is to be heard). `*good` is false for a packet that libopus could not decode: what
 * libopus makes up for one that was lost, of the length of the packet before, stands in for it, so that the sound keeps
 * its time (Android's decoder goes to its error state there).
 */
const i16 *mg_opus_decode(mg_opus *o, const u8 *packet, size_t n, i64 time_us, i32 *frames, bool *good);

i32 mg_opus_channels(const mg_opus *o);
const char *mg_opus_version(void);

/* A seek: nothing of the stream before is used again. */
void mg_opus_flush(mg_opus *o);
void mg_opus_close(mg_opus *o);

/* Tests: the n-th of the allocations from now (1 the next) fails, as one does when the process is out of addresses. */
void mg_opus_test_fail_alloc(int n);

#ifdef __cplusplus
}
#endif

#endif
