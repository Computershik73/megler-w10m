/*
 * Sound effects (mg_audio_fx.h). The filters are second order ones by Robert Bristow-Johnson's formulas: each of the equalizer's bands a peak about its
 * centre, 0.96 its quality as in Android's own (libeffects' bundle), the bass a shelf. The room is Schroeder's and Moorer's, with the lengths of Jezar's
 * Freeverb: eight echoes side by side, each duller every time it comes round, through four that only spread them, the right side's a little longer.
 */
#include "mg_audio_fx.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

#include "mg_audio.h"

const float mg_fx_band_hz[MG_FX_BANDS] = { 60, 230, 910, 3600, 14000 };

enum { COMBS = 8, PASSES = 4, SPREAD = 23, DELAY = MG_AUDIO_RATE / 10 };
static const int k_comb[COMBS] = { 1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617 }, k_pass[PASSES] = { 556, 441, 341, 225 };
typedef struct mg_fx_room {
    float gain, damp, high;
    int delay, at;
    float back[2][COMBS], dull[2][COMBS], low[2];
    int comb_at[2][COMBS], pass_at[2][PASSES];
    float before[DELAY], comb[2][COMBS][1617 + SPREAD], pass[2][PASSES][556 + SPREAD];
} mg_fx_room;

static float within(float v, float low, float high) { return v < low ? low : v > high ? high : v; }

bool mg_fx_any(const mg_fx *fx)
{
    int i;
    for (i = 0; i < MG_FX_BANDS; i++)
        if (fx->band_db[i] != 0) return true;
    return fx->bass > 0 || fx->wide > 0 || fx->loud_db != 0 || fx->room > 0;
}

static void coefficients(mg_fx_filter *f, double b0, double b1, double b2, double a0, double a1, double a2)
{
    f->b0 = (float)(b0 / a0);
    f->b1 = (float)(b1 / a0);
    f->b2 = (float)(b2 / a0);
    f->a1 = (float)(a1 / a0);
    f->a2 = (float)(a2 / a0);
}

void mg_fx_set(mg_fx_state *s, const mg_fx *fx)
{
    int i;
    s->fx = *fx;
    s->filters = 0;
    for (i = 0; i < MG_FX_BANDS; i++) {
        const double a = pow(10.0, within(fx->band_db[i], -15, 15) / 40.0), w = 2.0 * 3.14159265358979 * mg_fx_band_hz[i] / MG_AUDIO_RATE, alpha = sin(w) / (2.0 * 0.96);
        coefficients(&s->filter[i], 1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a);
        if (fx->band_db[i] != 0) s->filters |= 1 << i;
    }
    {
        const double a = pow(10.0, 15.0 * within(fx->bass, 0, 1) / 40.0), w = 2.0 * 3.14159265358979 * 100.0 / MG_AUDIO_RATE, k = 2.0 * sqrt(a) * sin(w) / 2.0 * sqrt(2.0), c = cos(w);
        coefficients(&s->filter[MG_FX_BANDS], a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k), (a + 1) + (a - 1) * c + k,
                     -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k);
        if (fx->bass > 0) s->filters |= 1 << MG_FX_BANDS;
    }
    if (fx->room > 0 && !s->echo) s->echo = (mg_fx_room *)calloc(1, sizeof(mg_fx_room));
    if (fx->room <= 0) {
        free(s->echo);
        s->echo = NULL;
    } else if (s->echo) {
        mg_fx_room *const r = s->echo;
        const float decay = within(fx->room_decay, 0.1f, 20);
        double power = 0;
        int c;
        for (c = 0; c < 2; c++)
            for (i = 0; i < COMBS; i++) {
                r->back[c][i] = (float)pow(10.0, -3.0 * (k_comb[i] + c * SPREAD) / MG_AUDIO_RATE / decay);
                power += 0.5 / (1.0 - (double)r->back[c][i] * (double)r->back[c][i]);        /* (half for each side) */
            }
        /* (So loud that noise, the same on both sides, comes out of it as loud as it goes in, times what is asked for.) */
        r->gain = (float)(within(fx->room, 0, 4) / sqrt(power));
        r->damp = within(0.6f * (1.0f - fx->room_high) + 0.1f, 0.0f, 0.7f);
        r->high = within(fx->room_dull, 0, 1);
        r->delay = (int)within(fx->room_delay * MG_AUDIO_RATE, 0, DELAY - 1);
    }
    s->side = 1.0f + within(fx->wide, 0, 1);
    s->gain = (float)pow(10.0, within(fx->loud_db, -60, 30) / 20.0);
}

static void filter_run(mg_fx_filter *f, float *lr, int frames)
{
    const float b0 = f->b0, b1 = f->b1, b2 = f->b2, a1 = f->a1, a2 = f->a2;
    int c, i;
    for (c = 0; c < 2; c++) {
        float z0 = f->z[c][0], z1 = f->z[c][1];
        float *p = lr + c;
        for (i = 0; i < frames; i++, p += 2) {
            const float x = *p, y = b0 * x + z0;
            z0 = b1 * x - a1 * y + z1;
            z1 = b2 * x - a2 * y;
            *p = y;
        }
        /* (What is left after the sound has ended goes to nothing, not to numbers too small for the processor's quick way.) */
        f->z[c][0] = z0 < 1e-15f && z0 > -1e-15f ? 0 : z0;
        f->z[c][1] = z1 < 1e-15f && z1 > -1e-15f ? 0 : z1;
    }
}

static void room_run(mg_fx_room *r, float *lr, int frames)
{
    const float keep = 1.0f - r->damp, damp = r->damp, high = r->high;
    int i, c, k;
    for (i = 0; i < frames; i++) {
        float in, came[2];
        r->before[r->at] = (lr[2 * i] + lr[2 * i + 1]) * 0.5f + 1e-18f;
        in = r->before[(r->at + DELAY - r->delay) % DELAY] * r->gain;
        r->at = (r->at + 1) % DELAY;
        for (c = 0; c < 2; c++) {
            float out = 0;
            for (k = 0; k < COMBS; k++) {
                const int n = k_comb[k] + c * SPREAD, at = r->comb_at[c][k];
                const float y = r->comb[c][k][at];
                r->dull[c][k] = y * keep + r->dull[c][k] * damp;
                r->comb[c][k][at] = in + r->dull[c][k] * r->back[c][k];
                r->comb_at[c][k] = at + 1 == n ? 0 : at + 1;
                out += y;
            }
            for (k = 0; k < PASSES; k++) {
                const int n = k_pass[k] + c * SPREAD, at = r->pass_at[c][k];
                const float y = r->pass[c][k][at] - out * 0.5f;       /* (as loud as what goes in, at every pitch) */
                r->pass[c][k][at] = out + y * 0.5f;
                r->pass_at[c][k] = at + 1 == n ? 0 : at + 1;
                out = y;
            }
            r->low[c] += (out - r->low[c]) * 0.3f;                /* (what lies under some 2.5 kHz) */
            came[c] = r->low[c] + (out - r->low[c]) * high;
        }
        lr[2 * i] += came[0];
        lr[2 * i + 1] += came[1];
    }
}

void mg_fx_clear(mg_fx_state *s)
{
    free(s->echo);
    memset(s, 0, sizeof(*s));
}

int mg_fx_rings(const mg_fx_state *s) { return MG_AUDIO_RATE / 2 + (s->echo ? (int)(within(s->fx.room_decay, 0.1f, 20) * MG_AUDIO_RATE) + DELAY : 0); }

void mg_fx_run(mg_fx_state *s, float *lr, int frames)
{
    int i;
    if (s->echo) room_run(s->echo, lr, frames);
    for (i = 0; i <= MG_FX_BANDS; i++)
        if (s->filters >> i & 1) filter_run(&s->filter[i], lr, frames);
        else memset(s->filter[i].z, 0, sizeof(s->filter[i].z));
    if (s->side != 1.0f)
        for (i = 0; i < frames; i++) {
            const float m = (lr[2 * i] + lr[2 * i + 1]) * 0.5f, d = (lr[2 * i] - lr[2 * i + 1]) * 0.5f * s->side;
            lr[2 * i] = m + d;
            lr[2 * i + 1] = m - d;
        }
    if (s->gain != 1.0f)
        for (i = 0; i < 2 * frames; i++) {
            const float x = lr[i] * s->gain, a = x < 0 ? -x : x;
            /* (From four fifths of full scale on it is bent towards full scale: louder, and not cut flat.) */
            const float k = (a - 0.8f) * 5.0f, y = a <= 0.8f ? a : 0.8f + 0.2f * k / (1.0f + k);
            lr[i] = x < 0 ? -y : y;
        }
}
