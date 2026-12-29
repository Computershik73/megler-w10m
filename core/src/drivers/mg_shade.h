/*
 * mg_shade.h -- the shadows under what is raised, worked out.
 *
 * Android draws two shadows under a view or a layer that stands higher than what it lies on (its elevation and its
 * translationZ): an ambient one, close round it on all sides, and a spot one, thrown by a light in front of the display
 * above the middle of its top edge, which lies lower and reaches further the higher the thing stands. Here is their shape,
 * as Skia works it out for Android (SkShadowUtils::DrawShadow): the border each begins at, the corners of that border, and
 * how far inside it the shadow has its full strength; and the small pictures they are drawn from. Nothing here draws:
 * mg_java_gfx.c does, with the shell's bitmaps, so that every shell has shadows.
 */
#ifndef MG_SHADE_H
#define MG_SHADE_H

#include "../mg_base.h"

/* The light, in pixels: over the display's point (x, y), `z` in front of it, `radius` wide. */
typedef struct mg_shade_light {
    float x, y, z, radius;
} mg_shade_light;

/* A rectangle with round corners: left, top, right, bottom, and the radii at its top left, top right, bottom right and bottom left. */
typedef struct mg_shade_box {
    float side[4], round[4];
} mg_shade_box;

/* One of a caster's shadows: the border it begins at, and how far inside that it has its full strength. */
typedef struct mg_shade_part {
    mg_shade_box border;
    float reach;
} mg_shade_part;

enum { MG_SHADE_AMBIENT, MG_SHADE_SPOT, MG_SHADE_PARTS };

/* How strong Android's two shadows are where they have their full strength, of 255 (its themes' ambientShadowAlpha 0.039 and spotShadowAlpha 0.19). */
#define MG_SHADE_AMBIENT_ALPHA 9
#define MG_SHADE_SPOT_ALPHA 48

/* A box's radii made such that two of them fit on each side, none below 0. */
void mg_shade_fit(mg_shade_box *b);

/* A box cut to another: a corner that stays has its own radius, one that comes from `by` has that one's, one where a side of each meet is sharp. False: nothing is left. */
bool mg_shade_cut(mg_shade_box *b, const mg_shade_box *by);

/* Whether the rectangle lies wholly inside the box, its round corners taken off. */
bool mg_shade_inside(const mg_shade_box *b, const float *r);

/*
 * Both shadows of a caster `z` pixels above what it lies on. The light and the caster are in the same coordinates, `unit`
 * of which are a pixel (1 where they are pixels).
 */
void mg_shade_parts(const mg_shade_light *light, const mg_shade_box *caster, float z, float unit, mg_shade_part out[MG_SHADE_PARTS]);

/* The shadow's strength, 0 to 1, at `t` (0 to 1) of the way from its border to where it is full. */
float mg_shade_at(float t);

/*
 * The picture a round-cornered shadow is drawn from: a corner's cells each way, three alike between them, a corner's again.
 * `round` is the border's radius and `reach` its corner's side against the way the shadow takes to its full strength: the
 * first in parts of a corner's side, 0 to 1. Every pixel is `rgb`, multiplied by the shadow's strength there, which is its
 * alpha.
 */
#define MG_SHADE_SIDE(cells) (2 * (cells) + 3)
void mg_shade_mask(u32 *px, i32 stride, i32 cells, float round, float reach, u32 rgb);

/*
 * A closed shape's straight edges, x0 y0 x1 y1 each: whether it is as good as a rectangle with round corners, and that one.
 * False: another shape; `out` has its box all the same (no corners), or nothing at all with no edge.
 */
bool mg_shade_shape_box(const float *edges, i32 count, mg_shade_box *out);

/*
 * The picture of any other shape's shadow, w x h cells over the rectangle `over` (in the edges' coordinates): the shape,
 * its edge spread over `spread` on both sides of it (MG_SHADE_SPOT), or on the outside alone (MG_SHADE_AMBIENT). False
 * where there is no memory for it.
 */
bool mg_shade_shape_mask(const float *edges, i32 count, bool even_odd, int part, const float *over, float spread, i32 w, i32 h, u32 *px, i32 stride, u32 rgb);

/*
 * The picture of a closed shape blurred, w x h cells over the rectangle `over`: a Gaussian's of the standard deviation `sigma` (in the edges' coordinates) but for a few hundredths,
 * by three means one after another of what lies within `sigma` of each cell. False where there is no memory for it.
 */
bool mg_shade_blur_mask(const float *edges, i32 count, bool even_odd, const float *over, float sigma, i32 w, i32 h, u32 *px, i32 stride, u32 rgb);

#endif
