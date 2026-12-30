/*
 * What a session's sound effects (android.media.audiofx: Equalizer, BassBoost, Virtualizer, LoudnessEnhancer, the two reverbs) make of its sound, on the mixer's
 * stereo floats at its own rate (MG_AUDIO_RATE). mg_audio.c has a session's voices mixed apart for it.
 */
#ifndef MG_AUDIO_FX_H
#define MG_AUDIO_FX_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

enum { MG_FX_BANDS = 5 };
/* An equalizer's bands, as Android's own has them: their centres in Hz. */
extern const float mg_fx_band_hz[MG_FX_BANDS];

typedef struct mg_fx {
    float band_db[MG_FX_BANDS];        /* how much louder each band is, -15 to 15 */
    float bass;                        /* 0 to 1: what lies under some 100 Hz up to 15 dB louder */
    float wide;                        /* 0 to 1: how much further apart left and right are */
    float loud_db;                     /* the whole louder, bent softly where it goes past full scale */
    float room;                        /* how much of a room's sound is added, 1: as much as there is of the sound itself; 0: none */
    float room_decay;                  /* how long that takes to fall by 60 dB, in seconds */
    float room_high;                   /* how long its high notes take, of that: 0.1 to 2 */
    float room_delay;                  /* how much later it begins, in seconds, a tenth at most */
    float room_dull;                   /* how loud its high notes are, 0 to 1 */
} mg_fx;

typedef struct mg_fx_filter { float b0, b1, b2, a1, a2, z[2][2]; } mg_fx_filter;
typedef struct mg_fx_state {
    mg_fx fx;
    mg_fx_filter filter[MG_FX_BANDS + 1];
    int filters;
    float side, gain;
    struct mg_fx_room *echo;           /* the room's own memory, while it has any */
} mg_fx_state;

/* Whether these make any difference. */
bool mg_fx_any(const mg_fx *fx);
/* The filters for these; what they hold of the sound so far stays, so that a change is heard as one and not as a break. */
void mg_fx_set(mg_fx_state *s, const mg_fx *fx);
/* `frames` frames of stereo, in place. */
void mg_fx_run(mg_fx_state *s, float *lr, int frames);
/* No effects from here on, and nothing left of the sound so far. */
void mg_fx_clear(mg_fx_state *s);
/* For how many frames after the last sound there is something to be heard. */
int mg_fx_rings(const mg_fx_state *s);

#ifdef __cplusplus
}
#endif

#endif
