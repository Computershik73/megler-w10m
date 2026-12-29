/*
 * Sound: voices mixed into one stream for the shell to play.
 *
 * Whatever an app plays PCM through (OpenSL ES buffer queues, AAudio streams,
 * and from Java AudioTrack, MediaPlayer and SoundPool) becomes
 * a voice: a queue of the app's own buffers in the app's own format. One
 * thread here mixes the voices that are playing into 16-bit stereo, ten
 * milliseconds at a time, and hands that to the shell's audio output
 * (megler.h). With no output the thread still consumes the queues in real time,
 * so an app that paces itself by its audio callbacks keeps running, silently.
 */
#ifndef MG_AUDIO_H
#define MG_AUDIO_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_voice mg_voice;
/* A queued buffer has been played to its end. Called on the mixing thread, outside any lock. */
typedef void (*mg_voice_done_fn)(mg_voice *v, void *user);

/* `bits` 8, 16 or 32; `is_float` for 32-bit float samples. NULL for a format that cannot be mixed. */
mg_voice *mg_voice_create(int rate, int channels, int bits, bool is_float);
void mg_voice_destroy(mg_voice *v);
/* The bytes are the caller's and must stay as they are until played. False when the queue is full. */
bool mg_voice_enqueue(mg_voice *v, const void *data, u32 bytes);
/*
 * How many buffers may wait at once (the one being played among them): an OpenSL ES buffer queue's numBuffers, past which
 * Android's Enqueue says SL_RESULT_BUFFER_INSUFFICIENT. 0, or more than the voice can hold: as many as it can (64).
 */
void mg_voice_set_queue_max(mg_voice *v, u32 max);
void mg_voice_clear(mg_voice *v);
void mg_voice_set_playing(mg_voice *v, bool playing);
/* A voice that plays goes on till what waits has been heard, and then rests, as if set not to play. */
void mg_voice_play_out(mg_voice *v);
/*
 * It begins, set playing, once `frames` of its own rate wait to be played, a fifth of a second after it had the first of them at the latest, and at once where it is played out:
 * till then it gives nothing and stands where it is. For one start; 0: with the first of them, as any other.
 */
void mg_voice_fill_first(mg_voice *v, u32 frames);
void mg_voice_set_gain(mg_voice *v, float gain);
/* Left and right, besides the gain: SoundPool's and AudioTrack's two volumes. Both 1 when made. */
void mg_voice_set_gains(mg_voice *v, float left, float right);
/*
 * Android's stream of the voice (AudioManager.STREAM_*: 3, music, when made), and the gain of every voice of a stream:
 * the stream's volume as Android's own Settings sets it for every app (android.media.AudioManager), applied by the mixer
 * besides each voice's own. 1 for every stream until set; a stream outside 0..15 is music.
 */
void mg_voice_set_stream(mg_voice *v, int stream);
void mg_audio_stream_gain(int stream, float gain);
/* The voice's stream, and a stream's gain now (for the log). */
int mg_voice_stream(const mg_voice *v);
float mg_audio_stream_gain_of(int stream);
/*
 * The audio session a voice belongs to (AudioTrack's, MediaPlayer's), 0 when made: what android.media.audiofx's effects are for. A session's effects from now on
 * (mg_audio_fx.h), NULL or ones that change nothing: none; session 0's are for everything that is heard, the other sessions' after their own. False: there are
 * too many sessions with effects at once.
 */
void mg_voice_set_session(mg_voice *v, int session);
struct mg_fx;
bool mg_audio_session_fx(int session, const struct mg_fx *fx);
/*
 * What a session sounds like (0: all of it), for android.media.audiofx.Visualizer: kept while `on`. mg_audio_captured gives the last `frames` (1024 at most) of it,
 * left and right together, -1 to 1, and says whether anything has been heard of it in them.
 */
bool mg_audio_capture(int session, bool on);
bool mg_audio_captured(int session, float *mono, int frames);
/* The mix, `frames` frames of stereo floats, to 16 bits through the mixer's limiter: brought down only where it goes past
   full scale, the gain moving smoothly across the chunk from `*gain` (the last chunk's, 1 at first), which it updates. */
void mg_audio_limit(const float *mix, i16 *out, int frames, float *gain);
/* The rate its frames are played at from now on: SoundPool's playback rate. */
void mg_voice_set_rate(mg_voice *v, int rate);
/*
 * Its frames go by `speed` times as fast from now on, and sound `pitch` times as high: Android's PlaybackParams, each apart from the
 * other (mg_audio_stretch.c), besides the rate. Both 1 when made. False: there was no memory for it, and nothing has changed.
 */
bool mg_voice_set_speed(mg_voice *v, float speed, float pitch);
void mg_voice_set_done(mg_voice *v, mg_voice_done_fn fn, void *user);
/* Buffers waiting (the one being played included), and how many have been played since the last clear. */
u32 mg_voice_queued(mg_voice *v);
u32 mg_voice_played(mg_voice *v);
/* Frames of the voice's own format played since it was created. */
u64 mg_voice_position(mg_voice *v);
/*
 * And those that have been heard by now, which are fewer: what is mixed waits in the shell's output and in the device before it is heard
 * (megler_audio_host.delay). It goes on evenly between two chunks, never back, and comes to mg_voice_position a while after the voice's last.
 * The same as that where the output does not say.
 */
u64 mg_voice_heard(mg_voice *v);
/* How long after it is mixed the app's sound is heard, in microseconds, as last learned; -1 while it is not known. */
int mg_audio_delay_us(void);
/* What that will be once all that waits has been played. */
u64 mg_voice_end(mg_voice *v);
/* Those taken from its queue and not heard yet, for its speed is being changed. */
u32 mg_voice_held(mg_voice *v);

/*
 * The tests' ear: `fn` hears each chunk the mixer mixes, MG_AUDIO_CHUNK frames of stereo floats, before the output's
 * limiter, on the mixer's thread. NULL: none. A chunk being heard as it is taken away may still reach the one before.
 */
void mg_audio_tap(void (*fn)(void *user, const float *mix, int frames), void *user);

/* A film's sound has begun: with the flag "record-film", the half minute the mixer records starts here. */
void mg_audio_film_begins(void);
/*
 * Whether the app was heard within the last `ms` milliseconds of the mixer's time: whether one of the chunks it mixed in
 * them had a sample that is not zero in the output's 16 bits. A voice that plays silence is not heard; false too before the
 * first voice. Any thread. The Java driver's sampler asks, to rest while the app is neither seen nor heard (drivers/mg_java.c).
 */
bool mg_audio_heard_within(u32 ms);
/* Whether something plays in Android's stream `stream` now, whichever of the app's ways of playing it is: a voice set playing that has sound to give, or ran out of it less than a tenth of a second ago. */
bool mg_audio_stream_sounds(int stream);
/* The tests' word: after how long with nothing played the mixer rests (megler_audio_host.rest), 3000 ms as Android's until then. */
void mg_audio_rest_after(int ms);

/*
 * PCM written into a stream, which waits while the stream's buffers are full: AAudio's written streams
 * (ndk/mg_aaudio.c), for Java's AudioTrack and the music MediaPlayer decodes. `format` 1 for 16-bit, 2 for float.
 * mg_pcm_write takes up to `frames` frames and returns how many it took; with `wait`, it waits while the stream plays
 * and is full, as AudioTrack's blocking write does, until all are taken or the stream is paused, stopped, flushed or
 * closed; a stream that does not play takes what fits and returns (Android's obtainBuffer: non-blocking unless active).
 */
typedef struct aa_stream mg_pcm;
mg_pcm *mg_pcm_open(int rate, int channels, int format, int buffer_ms);
/* At most `frames` frames written ahead (AudioTrack's buffer size), as many of them as it can hold: how many it holds. */
int mg_pcm_buffer(mg_pcm *p, int frames);
/* Played from its beginning -- never played yet, stopped or flushed -- it is heard once so many frames have been written (AudioTrack's start threshold: mg_voice_fill_first). */
void mg_pcm_first(mg_pcm *p, int frames);
int mg_pcm_write(mg_pcm *p, const void *frames, int count, bool wait);
void mg_pcm_play(mg_pcm *p, bool play);
void mg_pcm_flush(mg_pcm *p);
/* The stream stops as AudioTrack.stop has it: one that plays is heard to the end of what was written, one paused drops it. mg_pcm_position at that end. */
u64 mg_pcm_stop(mg_pcm *p);
/* Its frames at `rate` to the second from now on (AudioTrack.setPlaybackRate), `speed` times as fast and `pitch` times as high (PlaybackParams). */
bool mg_pcm_speed(mg_pcm *p, int rate, float speed, float pitch);
void mg_pcm_volume(mg_pcm *p, float left, float right);
void mg_pcm_stream(mg_pcm *p, int stream);  /* Android's stream it plays in (mg_voice_set_stream) */
void mg_pcm_session(mg_pcm *p, int session);  /* its audio session (mg_voice_set_session) */
u64 mg_pcm_position(mg_pcm *p);           /* frames played */
u64 mg_pcm_heard(mg_pcm *p);              /* frames heard by now (mg_voice_heard) */
int mg_pcm_pending(mg_pcm *p);            /* frames written and not yet heard */
u32 mg_pcm_dry(mg_pcm *p);                /* how often it ran dry while it played (AudioTrack.getUnderrunCount) */
void mg_pcm_close(mg_pcm *p);

#define MG_AUDIO_RATE 44100
#define MG_AUDIO_CHUNK 441             /* frames mixed at a time: 10 ms */

#ifdef __cplusplus
}
#endif

/*
 * A compressed sound file decoded to 16-bit PCM (drivers/mg_java_audio.c: Ogg Vorbis and WAV here, the rest through the
 * shell's decoder): OpenSL ES players that read a file descriptor or a URI. NULL when it cannot be read or decoded.
 * `channels` 1 or 2 (more are cut to two); `ms` 0 when not known. read gives up to `frames` frames, 0 at the end.
 */
void *mg_audio_dec_open_fd(int fd, i64 offset, i64 length);
void *mg_audio_dec_open_path(const char *guest_path);
void mg_audio_dec_info(void *dec, int *rate, int *channels, u32 *ms);
int mg_audio_dec_read(void *dec, i16 *out, int frames);
void mg_audio_dec_seek(void *dec, i64 frame);
void mg_audio_dec_close(void *dec);

#endif
