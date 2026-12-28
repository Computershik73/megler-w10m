/*
 * Sound effects (mg_audio_fx.h). The filters are second order ones by Robert Bristow-Johnson's formulas: each of the equalizer's bands a peak about its
 * centre, 0.96 its quality as in Android's own (libeffects' bundle), the bass a shelf.
 */
#include "mg_audio_fx.h"

#include <math.h>
#include <string.h>

#include "mg_audio.h"

const float mg_fx_band_hz[MG_FX_BANDS] = { 60, 230, 910, 3600, 14000 };

static float within(float v, float low, float high) { return v < low ? low : v > high ? high : v; }

bool mg_fx_any(const mg_fx *fx)
{
    int i;
    for (i = 0; i < MG_FX_BANDS; i++)
        if (fx->band_db[i] != 0) return true;
    return fx->bass > 0 || fx->wide > 0 || fx->loud_db != 0;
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

void mg_fx_run(mg_fx_state *s, float *lr, int frames)
{
    int i;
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
