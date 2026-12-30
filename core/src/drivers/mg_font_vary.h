/*
 * A font file with axes (OpenType's variable fonts, TrueType outlines) at one place of them, made into an ordinary font
 * file; and one font out of a collection (mg_font_vary.c).
 *
 * Android's FreeType draws such a file at any weight, width or fill it has an axis for: Typeface.Builder's and Paint's
 * setFontVariationSettings ("'wght' 700"), a res/font family's fontVariationSettings. The shells' text layers do not --
 * DirectWrite learned it in Windows 10 1709, which no phone has --, and draw the file's default: every weight asked of
 * such a file (WhatsApp carries one, "gla", Spotify "spotify_mix", Google Play services Google Sans Flex) was the regular
 * one, and no icon of Material Symbols was filled. So the outlines and widths are worked out here, as the specification and
 * fontTools' instancer have it, and the shell is given a font like any other.
 */
#ifndef MG_FONT_VARY_H
#define MG_FONT_VARY_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * The `index`th font of the file (0 where it is no collection) at tags[i] = values[i], every other axis at its default; a
 * value past its axis' ends is the end, an axis the font has not is passed over. Its hints are left out, being those of the
 * default outlines. malloc'd, *out_size bytes; NULL where there is nothing to make: no such font in the file, or one without
 * axes that stands alone, or whose outlines are PostScript's (CFF2): it is drawn as it is.
 */
u8 *mg_font_at(const u8 *font, size_t size, int index, const u32 *tags, const float *values, int count, size_t *out_size);

#ifdef __cplusplus
}
#endif

#endif
