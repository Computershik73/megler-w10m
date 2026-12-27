/*
 * A voice's sound made shorter or longer at its own pitch: what Android's PlaybackParams asks for with a speed (a film or a
 * message played at one and a half). In the mixer's rate, stereo floats, on the mixer's thread (mg_audio.c).
 */
#ifndef MG_AUDIO_STRETCH_H
#define MG_AUDIO_STRETCH_H

#include "../mg_base.h"

typedef struct mg_stretch mg_stretch;

mg_stretch *mg_stretch_new(void);              /* NULL: no memory */
/* What it holds is gone. */
void mg_stretch_clear(mg_stretch *t);
/* Frames of input for one of output, kept within 0.1 to 8. */
void mg_stretch_tempo(mg_stretch *t, float tempo);
/* How many frames of input it still wants for its next piece; 0: it has them. */
int mg_stretch_wants(const mg_stretch *t);
/* `n` frames of input, no more than it wants, which stand for `source` frames of the voice's own. */
void mg_stretch_put(mg_stretch *t, const float *in, int n, double source);
/*
 * Adds up to `n` frames of output to the mix, a chunk's at most, times the two gains: how many there were. With `end` no more input is
 * coming for now, and what it holds comes out though it does not make a whole piece.
 */
int mg_stretch_mix(mg_stretch *t, float *mix, int n, float left, float right, bool end);
/* The voice's own frames put in and not come out yet. */
double mg_stretch_held(const mg_stretch *t);

#endif
