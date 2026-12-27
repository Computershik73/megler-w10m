/*
 * WSOLA (waveform-similarity overlap-add): the output is made of pieces of the input 40 to 90 ms long, taken `tempo` times as far
 * apart as they are laid down. Each is faded into the one before over 8 ms, and begins, within the 15 to 20 ms it may, where the
 * input is most like what would have followed that one: the waves of a voice or a string go on unbroken, and none of
 * them is made higher or lower. At a tempo of 1 that place is where the last piece ended, and the output is the input.
 *
 * It holds some 60 to 120 ms of the input, more at a high tempo: an app's clock, the frames played, counts them when they come
 * out (mg_stretch_held).
 */
#include "mg_audio_stretch.h"

#include <stdlib.h>
#include <string.h>

#include "../mg_core.h"
#include "mg_audio.h"

#define MS(n) ((n) * MG_AUDIO_RATE / 1000)

enum {
    OVER = 352,                        /* frames a piece is faded into the last over: 8 ms, a whole number of COARSE */
    COARSE = 4,                        /* the first look at a place takes each fourth frame of each fourth place */
    PIECE_MOST = MS(90), SEEK_MOST = MS(20),
    IN_MOST = 8 * MS(40),              /* (at a tempo of 8 a piece is MS(40) long, and 8 of those are dropped) */
    OUT_MOST = PIECE_MOST + 2 * MG_AUDIO_CHUNK
};

struct mg_stretch {
    float tempo;
    int piece, seek;                   /* frames of a piece, and how far on it may begin */
    double skip;                       /* the part of a frame the last piece should have dropped besides */
    bool joined;                       /* `tail` is the end of a piece, to fade out of */
    int in_n, out_n;
    double in_source, out_source;      /* the voice's own frames that `in` and `out` stand for */
    float tail[OVER * 2];
    float in[IN_MOST * 2];
    float out[OUT_MOST * 2];
};

mg_stretch *mg_stretch_new(void)
{
    mg_stretch *t = (mg_stretch *)calloc(1, sizeof(*t));
    if (t) mg_stretch_tempo(t, 1.0f);
    return t;
}

void mg_stretch_clear(mg_stretch *t)
{
    t->joined = false;
    t->in_n = t->out_n = 0;
    t->skip = t->in_source = t->out_source = 0;
}

void mg_stretch_tempo(mg_stretch *t, float tempo)
{
    float slow;
    if (!(tempo > 0.1f)) tempo = 0.1f;
    if (tempo > 8.0f) tempo = 8.0f;
    t->tempo = tempo;
    /* (A slow voice's pieces are long, for fewer of them to be heard twice; a fast one's short, or whole sounds of speech fall out.) */
    slow = tempo <= 0.5f ? 1.0f : tempo >= 2.0f ? 0.0f : (2.0f - tempo) / 1.5f;
    t->piece = MS(40) + (int)(slow * (float)MS(50));
    t->seek = MS(15) + (int)(slow * (float)MS(5));
}

/* What the next piece drops of the input. */
static int dropped(const mg_stretch *t) { return (int)((double)t->tempo * (t->piece - OVER) + t->skip); }

int mg_stretch_wants(const mg_stretch *t)
{
    const int all = t->piece + t->seek, drop = dropped(t), need = all > drop ? all : drop;
    return need > t->in_n ? need - t->in_n : 0;
}

/* How alike the last piece's end and the input from `at` on are, by every `step`th frame: the square of their correlation, signed, over the input's energy there. */
static float alike(const mg_stretch *t, int at, int step)
{
    const float *a = t->tail, *b = t->in + (size_t)at * 2;
    float sum = 0, energy = 1e-9f;
    int i;
    for (i = 0; i < OVER; i += step) {
        const float x = a[i * 2] + a[i * 2 + 1], y = b[i * 2] + b[i * 2 + 1];
        sum += x * y;
        energy += y * y;
    }
    return (sum < 0 ? -sum * sum : sum * sum) / energy;
}

static int best_place(const mg_stretch *t, int seek)
{
    float most = alike(t, 0, COARSE), a;
    int best = 0, at, lo, hi;
    for (at = COARSE; at < seek; at += COARSE)
        if ((a = alike(t, at, COARSE)) > most) {
            most = a;
            best = at;
        }
    lo = best - (COARSE - 1) > 0 ? best - (COARSE - 1) : 0;
    hi = best + (COARSE - 1) < seek ? best + (COARSE - 1) : seek - 1;
    most = alike(t, best, 1);
    for (at = lo; at <= hi; at++)
        if (at != best && (a = alike(t, at, 1)) > most) {
            most = a;
            best = at;
        }
    return best;
}

static void drop_input(mg_stretch *t, int n)
{
    const double moved = n < t->in_n ? t->in_source * n / t->in_n : t->in_source;
    t->in_source -= moved;
    t->out_source += moved;
    t->in_n -= n;
    memmove(t->in, t->in + (size_t)n * 2, (size_t)t->in_n * 2 * sizeof(float));
}

/* One more piece laid down, `piece` frames of it, that begins within the first `seek`. */
static void lay_piece(mg_stretch *t, int piece, int seek)
{
    const int at = t->joined ? best_place(t, seek) : 0, rest = piece - 2 * OVER;
    const double due = (double)t->tempo * (piece - OVER) + t->skip;
    const float *in = t->in + (size_t)at * 2;
    float *out = t->out + (size_t)t->out_n * 2;
    int i;
    if (t->joined) {
        for (i = 0; i < OVER; i++) {
            const float up = ((float)i + 0.5f) / (float)OVER, down = 1.0f - up;
            out[i * 2] = t->tail[i * 2] * down + in[i * 2] * up;
            out[i * 2 + 1] = t->tail[i * 2 + 1] * down + in[i * 2 + 1] * up;
        }
    } else {
        memcpy(out, in, (size_t)OVER * 2 * sizeof(float));
    }
    memcpy(out + OVER * 2, in + OVER * 2, (size_t)rest * 2 * sizeof(float));
    memcpy(t->tail, in + (size_t)(OVER + rest) * 2, sizeof(t->tail));
    t->joined = true;
    t->out_n += OVER + rest;
    t->skip = due - (int)due;
    drop_input(t, (int)due);
}

/*
 * No more is coming, and what there is does not make a piece: a shorter one, that ends where the input does and stands for no more of it than
 * there is; the last few milliseconds as they are, of a fast voice as many of the last as its time is. (With silence put in after the end
 * instead, a slow voice's last pieces each had their share of it, a stutter.)
 */
static void lay_end(mg_stretch *t)
{
    const int fair = OVER + (int)((double)t->in_n / t->tempo), least = 3 * OVER;
    const float *in;
    float *out;
    int piece = t->in_n < t->piece ? t->in_n : t->piece, seek = t->seek, lay, i;
    if (piece > fair) piece = fair;
    if (piece >= least && t->in_n >= least + COARSE) {
        if (seek > t->in_n - piece) {
            /* (Room to look for a place in: a quarter of what a piece may take, no more than usual.) */
            const int room = piece / 4 < seek ? piece / 4 : seek;
            if (piece > t->in_n - room) piece = t->in_n - room;
            seek = room;
        }
        if (piece >= least) {
            if ((int)((double)t->tempo * (piece - OVER) + t->skip) > t->in_n) piece = OVER + (int)((t->in_n - t->skip) / t->tempo);
            lay_piece(t, piece, seek > 0 ? seek : 1);
            return;
        }
    }
    lay = t->in_n < fair ? t->in_n : fair;
    if (lay > OUT_MOST - t->out_n) lay = OUT_MOST - t->out_n;
    in = t->in + (size_t)(t->in_n - lay) * 2;
    out = t->out + (size_t)t->out_n * 2;
    for (i = 0; i < lay; i++) {
        const float up = t->joined && i < OVER ? ((float)i + 0.5f) / (float)OVER : 1.0f, down = 1.0f - up;
        out[i * 2] = in[i * 2] * up + (down > 0 ? t->tail[i * 2] * down : 0);
        out[i * 2 + 1] = in[i * 2 + 1] * up + (down > 0 ? t->tail[i * 2 + 1] * down : 0);
    }
    t->out_n += lay;
    t->joined = false;
    t->skip = 0;
    drop_input(t, t->in_n);
}

void mg_stretch_put(mg_stretch *t, const float *in, int n, double source)
{
    if (n > IN_MOST - t->in_n) n = IN_MOST - t->in_n;
    if (n > 0) memcpy(t->in + (size_t)t->in_n * 2, in, (size_t)n * 2 * sizeof(float));
    t->in_n += n > 0 ? n : 0;
    t->in_source += source;
}

int mg_stretch_mix(mg_stretch *t, float *mix, int n, float left, float right, bool end)
{
    int i;
    while (t->out_n < n && !mg_stretch_wants(t)) lay_piece(t, t->piece, t->seek);
    while (end && t->out_n < n && t->in_n > 0) lay_end(t);
    if (n > t->out_n) n = t->out_n;
    if (n <= 0) return 0;
    for (i = 0; i < n; i++) {
        mix[i * 2] += t->out[i * 2] * left;
        mix[i * 2 + 1] += t->out[i * 2 + 1] * right;
    }
    t->out_source -= t->out_source * n / t->out_n;
    t->out_n -= n;
    memmove(t->out, t->out + (size_t)n * 2, (size_t)t->out_n * 2 * sizeof(float));
    return n;
}

double mg_stretch_held(const mg_stretch *t) { return t->in_source + t->out_source; }
