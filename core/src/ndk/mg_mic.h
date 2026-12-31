/*
 * The microphone (megler_microphone_host), for whatever records: Java's AudioRecord (drivers/mg_java.c), OpenSL ES's
 * audio recorder (ndk/mg_opensles.c) and AAudio's input streams (ndk/mg_aaudio.c).
 *
 * The shell pushes what it hears into a ring of two seconds (megler_microphone_push); a reader takes it out, waiting for
 * it when asked to block. One recording at a time, as on Android: a second start takes the microphone over, and the
 * recording taken over from reads nothing more and stops nothing when it ends.
 */
#ifndef MG_MIC_H
#define MG_MIC_H

#include "../../include/megler.h"
#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * The microphone asked of the shell (`h`: the run's megler_microphone_host), as 16-bit PCM at `rate` Hz (4000 to 192000)
 * in `channels` (1 or 2) -- Windows asks the user the first time, and the call waits for the answer. The recording's
 * token, for the two below, when the microphone hears; 0 when it does not (none there: h->start is zero; or refused).
 */
u32 mg_mic_start(const megler_microphone_host *h, int rate, int channels);
/* The microphone no longer wanted by the recording `token` (0, or one taken over from: nothing happens). */
void mg_mic_stop(u32 token);
/*
 * Up to `want` samples heard (frames times channels) for the recording `token`; how many. With `blocking` it waits for
 * all of them while the recording goes on; when nothing comes for a second (the microphone gone) the rest is silence, so
 * that the app does not hang. Without, and once the recording has stopped, what the ring holds. 0 for a recording taken
 * over from.
 */
int mg_mic_read(u32 token, i16 *out, int want, bool blocking);
/*
 * The same, waiting for all of them for `wait_ns` in all at the most (AAudioStream_read's timeout; 0: what there is), with no
 * silence put in; how many. And how many the ring holds for the recording, -1 for one stopped or taken over from.
 */
int mg_mic_read_for(u32 token, i16 *out, int want, u64 wait_ns);
int mg_mic_waiting(u32 token);
/* Of what the ring holds for the recording the last `samples` stay, and what was heard before them goes. */
void mg_mic_keep(u32 token, u32 samples);
/*
 * The microphone muted (Android's AudioManager.setMicrophoneMute, what "mute" does in some apps' calls): every recording of the app's reads silence, at the
 * microphone's own pace, and nothing that was said meanwhile is read afterwards. Muted already or not, before a recording or in the middle of one.
 */
void mg_mic_mute(bool muted);
bool mg_mic_muted(void);
/*
 * Whether the app may record as its user decided (Android's RECORD_AUDIO; megler.Permissions.use), asked by native code's
 * recorders as they are realized: 0 yes; 1 silence, and no word of it; -1 no recorder. NULL in an app without Java: yes.
 */
extern int (*mg_mic_asks)(void);

#ifdef __cplusplus
}
#endif

#endif
