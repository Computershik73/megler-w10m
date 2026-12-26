package megler;

import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;

/**
 * Where a cursor may stand in a text: between what its reader sees as characters -- a letter with its accents, a pair of surrogates, a flag, a
 * family of emoji -- and how far along the line it is there. Paint.getTextRunCursor, getOffsetForAdvance and getRunCharacterAdvance ask it
 * (they answered 0, and Compose's text fields, which walk a text by the first, had nowhere to go).
 *
 * As Android's own search finds them (minikin's GraphemeBreak.cpp, version 14), by Unicode's rules: what is not seen at all (a soft hyphen, a mark
 * of direction, what fills the place of what an ellipsis stands for) belongs to the character before it, and a consonant after a virama is one with
 * it where the widths, if they are given, say that the font makes it so. But for marks and emoji -- a flag's two letters, one with its skin or its
 * look, a family, a key's cap -- the font is not asked: Android's makes one of each, and where Windows' draws the parts side by side a Delete left
 * half of a flag, and the cursor stood in it.
 */
public final class Graphemes {
    private static final int OTHER = 0, CONTROL = 1, CR = 2, EXTEND = 3, L = 4, LF = 5, LV = 6, LVT = 7, T = 8, V = 9, SPACING_MARK = 10, PREPEND = 11, REGIONAL_INDICATOR = 12,
        E_BASE = 13, E_BASE_GAZ = 14, E_MODIFIER = 15, GLUE_AFTER_ZWJ = 16, ZWJ = 17;
    private final String s;
    private final float[] widths;

    /** A run of text, and the width of each char of it (0 for one that belongs to the glyph before), or null where they are not known. */
    public Graphemes(String run, float[] widths) { s = run; this.widths = widths; }

    /** Whether a cursor may stand before the char at i. */
    public boolean at(int i) {
        if (i <= 0 || i >= s.length()) return true;
        final char before = s.charAt(i - 1), c = s.charAt(i);
        if (Character.isLowSurrogate(c)) return !Character.isHighSurrogate(before);
        if (before < 0x300 && c < 0x300 && c != 0xAD) return before != '\r' || c != '\n';   /* nothing else below joins what is before it */
        final int c1 = s.codePointBefore(i), c2 = s.codePointAt(i), p1 = kind(c1), p2 = kind(c2);
        if (p1 == CR && p2 == LF) return false;
        if (p1 == CONTROL || p1 == CR || p1 == LF || p2 == CONTROL || p2 == CR || p2 == LF) return true;
        if (p1 == L && (p2 == L || p2 == V || p2 == LV || p2 == LVT) || (p1 == LV || p1 == V) && (p2 == V || p2 == T) || (p1 == LVT || p1 == T) && p2 == T) return false;     /* (Korean syllables) */
        if (p2 == EXTEND || p2 == ZWJ || p2 == SPACING_MARK || p1 == PREPEND) return false;
        if (p1 == ZWJ && picture(c2)) {
            int at = i - 1, c0 = 0;
            while (at > 0) {
                c0 = s.codePointBefore(at);
                at -= Character.charCount(c0);
                if (kind(c0) != EXTEND) break;
            }
            if (picture(c0)) return false;
        }
        if (p1 == REGIONAL_INDICATOR && p2 == REGIONAL_INDICATOR) {
            int at = i - 2, n = 1;              /* (by twos from where the row of them begins) */
            while (at > 1 && kind(s.codePointBefore(at)) == REGIONAL_INDICATOR && n < 500) { at -= 2; n++; }
            return n % 2 == 0;
        }
        return widths != null && widths[i] != 0 || UCharacter.getCombiningClass(c1) != 9 || endsSyllable(c1) || Character.getType(c2) != Character.OTHER_LETTER;
    }

    /* Unicode's Grapheme_Cluster_Break as Android has it: marks that are not seen extend what is before them, SARA AM is a letter, and a skin's colour extends its emoji (the
       version of Unicode in this libcore has kinds of their own for emoji, which later ones took back). */
    private static int kind(int c) {
        if (c < 0x300) return c == '\r' ? CR : c == '\n' ? LF : c < 0x20 || c >= 0x7F && c < 0xA0 ? CONTROL : c == 0xAD ? EXTEND : OTHER;
        if (c == 0x61C || c == 0x180E || c == 0x200B || c == 0x200E || c == 0x200F || c >= 0x202A && c <= 0x202E || (c | 0xF) == 0x206F || c == 0xFEFF || (c | 0x7F) == 0xE007F) return EXTEND;
        if (c == 0xE33) return OTHER;
        final int k = UCharacter.getIntPropertyValue(c, UProperty.GRAPHEME_CLUSTER_BREAK);
        return k == E_MODIFIER ? EXTEND : k == E_BASE || k == E_BASE_GAZ || k == GLUE_AFTER_ZWJ ? OTHER : k;
    }
    /* A virama that ends its syllable and joins no letter to it. */
    private static boolean endsSyllable(int c) {
        switch (c) {
            case 0xE3A: case 0xE4E: case 0xF84: case 0x103A: case 0x1714: case 0x1734: case 0x17D1: case 0x1BAA: case 0x1BF2: case 0x1BF3: case 0xA806: case 0xA953: case 0xABED: case 0x11134:
            case 0x112EA: case 0x1172B: return true;
            default: return false;
        }
    }
    /* Unicode's Extended_Pictographic, which this libcore's tables have not: from, to. */
    private static final int[] PICTURES = {
        0xA9, 0xA9, 0xAE, 0xAE, 0x203C, 0x203C, 0x2049, 0x2049, 0x2122, 0x2122, 0x2139, 0x2139, 0x2194, 0x2199, 0x21A9, 0x21AA, 0x231A, 0x231B, 0x2328, 0x2328, 0x2388, 0x2388, 0x23CF, 0x23CF,
        0x23E9, 0x23F3, 0x23F8, 0x23FA, 0x24C2, 0x24C2, 0x25AA, 0x25AB, 0x25B6, 0x25B6, 0x25C0, 0x25C0, 0x25FB, 0x25FE, 0x2600, 0x2605, 0x2607, 0x2612, 0x2614, 0x2685, 0x2690, 0x2705,
        0x2708, 0x2712, 0x2714, 0x2714, 0x2716, 0x2716, 0x271D, 0x271D, 0x2721, 0x2721, 0x2728, 0x2728, 0x2733, 0x2734, 0x2744, 0x2744, 0x2747, 0x2747, 0x274C, 0x274C, 0x274E, 0x274E,
        0x2753, 0x2755, 0x2757, 0x2757, 0x2763, 0x2767, 0x2795, 0x2797, 0x27A1, 0x27A1, 0x27B0, 0x27B0, 0x27BF, 0x27BF, 0x2934, 0x2935, 0x2B05, 0x2B07, 0x2B1B, 0x2B1C, 0x2B50, 0x2B50,
        0x2B55, 0x2B55, 0x3030, 0x3030, 0x303D, 0x303D, 0x3297, 0x3297, 0x3299, 0x3299, 0x1F000, 0x1F0FF, 0x1F10D, 0x1F10F, 0x1F12F, 0x1F12F, 0x1F16C, 0x1F171, 0x1F17E, 0x1F17F,
        0x1F18E, 0x1F18E, 0x1F191, 0x1F19A, 0x1F1AD, 0x1F1E5, 0x1F201, 0x1F20F, 0x1F21A, 0x1F21A, 0x1F22F, 0x1F22F, 0x1F232, 0x1F23A, 0x1F23C, 0x1F23F, 0x1F249, 0x1F3FA, 0x1F400, 0x1F53D,
        0x1F546, 0x1F64F, 0x1F680, 0x1F6FF, 0x1F774, 0x1F77F, 0x1F7D5, 0x1F7FF, 0x1F80C, 0x1F80F, 0x1F848, 0x1F84F, 0x1F85A, 0x1F85F, 0x1F888, 0x1F88F, 0x1F8AE, 0x1F8FF, 0x1F90C, 0x1F93A,
        0x1F93C, 0x1F945, 0x1F947, 0x1FAFF, 0x1FC00, 0x1FFFD };
    private static boolean picture(int c) {
        int low = 0, high = PICTURES.length / 2 - 1;
        while (low <= high) {
            final int k = (low + high) >>> 1;
            if (c < PICTURES[2 * k]) high = k - 1;
            else if (c > PICTURES[2 * k + 1]) low = k + 1;
            else return true;
        }
        return false;
    }

    /** Paint.getTextRunCursor: the offset the option (Paint.CURSOR_AFTER ...) names from this one, -1 for CURSOR_AT where none may stand. */
    public int cursor(int offset, int option) {
        int i = offset;
        switch (option) {
            case android.graphics.Paint.CURSOR_AFTER: if (i < s.length()) i++;   // and on to the next
            case android.graphics.Paint.CURSOR_AT_OR_AFTER: while (!at(i)) i++; return i;
            case android.graphics.Paint.CURSOR_BEFORE: if (i > 0) i--;           // and back to the last
            case android.graphics.Paint.CURSOR_AT_OR_BEFORE: while (!at(i)) i--; return i;
            default: return at(i) ? i : -1;
        }
    }

    /** How many places for a cursor the run has, its end not counted: its characters. */
    public int count() {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (at(i)) n++;
        return n;
    }

    /** How far along the line a cursor before the char at offset stands. */
    public float advance(int offset) { return advance(0, offset); }

    /* From the char at `from` on. Inside a ligature it stands at its share of the glyph's width, which its characters have in equal parts. */
    private float advance(int from, int offset) {
        float x = 0, width = 0;
        int glyph = from, n = s.length();
        for (int i = from; i < offset; i++) if (widths[i] != 0) { x += widths[i]; glyph = i; width = widths[i]; }
        if (offset >= n || widths[offset] != 0) return x;
        int next = offset + 1, all = 0, after = 0;
        while (next < n && widths[next] == 0) next++;
        for (int i = glyph; i < next; i++) if (at(i)) { all++; if (i >= offset) after++; }
        return all == 0 ? x : x - width * after / all;
    }

    /** The offset a cursor may stand at that is nearest to x along the line. */
    public int offsetAt(float x) {
        int n = s.length(), glyph = 0, from = 0;
        float at = 0, glyphAt = 0, fromAt = 0;
        for (int i = 0; i < n; i++) {
            if (at(i)) { from = glyph; fromAt = glyphAt; }
            if (widths[i] == 0) continue;
            glyph = i; glyphAt = at; at += widths[i];
            if (at > x) break;
        }
        int best = from;
        float off = Float.MAX_VALUE;
        for (int i = from; i <= n; i++) {
            if (!at(i)) continue;
            float d = fromAt + advance(from, i) - x;
            if (Math.abs(d) < off) { off = Math.abs(d); best = i; }
            if (d >= 0) break;
        }
        return best;
    }
}
