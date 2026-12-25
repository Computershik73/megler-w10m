package megler;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * Where a cursor may stand in a text: between what its reader sees as characters -- a letter with its accents, a pair of surrogates, a flag, a
 * family of emoji -- and how far along the line it is there. Paint.getTextRunCursor, getOffsetForAdvance and getRunCharacterAdvance ask it
 * (they answered 0, and Compose's text fields, which walk a text by the first, had nowhere to go).
 *
 * The characters are Unicode's, as ICU's iterator finds them. Android's own search (minikin's GraphemeBreak) asks the font too, and so does this
 * where the widths are given: a flag's second half, a skin's colour or a member of a family that has a width of its own is drawn beside the one
 * before it, as a character of its own; and a consonant after a virama that has none is one with it.
 */
public final class Graphemes {
    private final String s;
    private final float[] widths;
    private BreakIterator mIcu;

    /** A run of text, and the width of each char of it (0 for one that belongs to the glyph before), or null where they are not known. */
    public Graphemes(String run, float[] widths) { s = run; this.widths = widths; }

    /** Whether a cursor may stand before the char at i. */
    public boolean at(int i) {
        if (i <= 0 || i >= s.length()) return true;
        char before = s.charAt(i - 1), c = s.charAt(i);
        if (Character.isLowSurrogate(c)) return !Character.isHighSurrogate(before);
        if (before < 0x300 && c < 0x300) return before != '\r' || c != '\n';   /* nothing below joins what is before it */
        if (mIcu == null) { mIcu = BreakIterator.getCharacterInstance(Locale.ROOT); mIcu.setText(s); }
        if (mIcu.isBoundary(i))
            return widths == null || widths[i] != 0 || !isVirama(before) || Character.getType(s.codePointAt(i)) != Character.OTHER_LETTER;
        return widths != null && widths[i] != 0 && joinedByFont(before, s.codePointAt(i));
    }

    /* What only a font's ligature makes one with the character before it: emoji, all but the marks that go on a letter. */
    private static boolean joinedByFont(char before, int c) {
        return c >= 0x1F1E6 && c <= 0x1F1FF || c >= 0x1F3FB && c <= 0x1F3FF || before == 0x200D && Character.getType(c) != Character.NON_SPACING_MARK;
    }

    private static boolean isVirama(char c) {
        return c >= 0x900 && c < 0xE00 && ((c & 0x7F) == 0x4D || c == 0xDCA);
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
