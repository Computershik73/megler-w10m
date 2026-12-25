package megler;

import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

/**
 * How much of a text a Backspace takes, by the rules of Android's BaseKeyListener (getOffsetForBackspaceKey): the last character, but an emoji whole --
 * a flag's two letters, a key's cap, one with its skin or its look, a family joined to one, a flag of tags --, and a line's end of two characters. (It
 * took one character, or a pair of surrogates: of a family the last child, of a flag half.) What a span shows as one thing, an emoji of the app's own
 * font, goes whole too.
 */
public final class Backspace {
    private static final int JOINER = 0x200D, KEYCAP = 0x20E3, LAST_TAG = 0xE007F;
    private Backspace() {}

    /** Where the text to delete begins, for a cursor there. */
    public static int from(CharSequence t, int cursor) {
        if (cursor <= 1) return 0;
        final int last = Character.codePointBefore(t, cursor);
        int at = cursor - Character.charCount(last);
        if (last == '\n') { if (t.charAt(at - (at > 0 ? 1 : 0)) == '\r') at--; }
        else if (letterOfFlag(last)) {
            /* (By twos from where the row of them begins: the last one alone where they are odd.) */
            int n = 1;
            for (int i = at; i > 0 && letterOfFlag(Character.codePointBefore(t, i)); i -= 2) n++;
            if (n % 2 == 0) at -= 2;
        } else if (last == LAST_TAG) {
            int i = at;
            while (i > 0 && tag(Character.codePointBefore(t, i))) i -= 2;
            if (i > 0 && emoji(Character.codePointBefore(t, i))) at = i - Character.charCount(Character.codePointBefore(t, i));
        } else if (last == KEYCAP) {
            int i = look(t, at);
            if (i > 0 && keyOfCap(t.charAt(i - 1))) at = i - 1;
        } else if (looks(last)) {
            /* (With what it says the look of, which may be a member of a family.) */
            if (at > 0) {
                final int of = Character.codePointBefore(t, at);
                if (emoji(of)) at = joined(t, at - Character.charCount(of));
                else if (!looks(of) && UCharacter.getCombiningClass(of) == 0) at -= Character.charCount(of);
            }
        } else if (skin(last)) at = skinned(t, at);
        else if (emoji(last)) at = joined(t, at);
        return whole(t, at, true);
    }
    /* Before a skin: whose it is, with a look between them or not. */
    private static int skinned(CharSequence t, int at) {
        final int i = look(t, at);
        if (i == 0) return at;
        final int of = Character.codePointBefore(t, i);
        if (!hasSkins(of)) return at;
        return i == at ? joined(t, i - Character.charCount(of)) : i - Character.charCount(of);
    }
    /* Before an emoji: those it is joined to, each with its skin or its look. */
    private static int joined(CharSequence t, int at) {
        while (at > 1 && t.charAt(at - 1) == JOINER) {
            final int i = look(t, at - 1);
            if (i == 0) break;
            final int of = Character.codePointBefore(t, i);
            if (!emoji(of)) break;
            at = i - Character.charCount(of);
            if (skin(of)) return skinned(t, at);
        }
        return at;
    }
    /* Over a character that says how the one before it looks. */
    private static int look(CharSequence t, int at) { return at > 0 && looks(t.charAt(at - 1)) ? at - 1 : at; }
    private static boolean looks(int c) { return c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0100 && c <= 0xE01EF; }
    private static boolean letterOfFlag(int c) { return c >= 0x1F1E6 && c <= 0x1F1FF; }
    private static boolean keyOfCap(int c) { return c >= '0' && c <= '9' || c == '#' || c == '*'; }
    private static boolean tag(int c) { return c >= 0xE0020 && c <= 0xE007E; }
    private static boolean skin(int c) { return c >= 0x1F3FB && c <= 0x1F3FF; }
    /* (Those newer than the tables that are here are where all the pictures are.) */
    private static boolean emoji(int c) { return c >= 0x1F300 && c <= 0x1FAFF || UCharacter.hasBinaryProperty(c, UProperty.EMOJI); }
    private static boolean hasSkins(int c) { return c == 0x1F91D || c == 0x1F93C || c >= 0x1F900 || UCharacter.hasBinaryProperty(c, UProperty.EMOJI_MODIFIER_BASE); }

    /** A place within what a span shows as one thing moved to its beginning or its end. */
    public static int whole(CharSequence t, int at, boolean toBeginning) {
        if (!(t instanceof Spanned)) return at;
        for (ReplacementSpan s : ((Spanned) t).getSpans(at, at, ReplacementSpan.class)) {
            final int a = ((Spanned) t).getSpanStart(s), b = ((Spanned) t).getSpanEnd(s);
            if (a < at && b > at) at = toBeginning ? a : b;
        }
        return at;
    }
    /** Where the character after the cursor ends, for a Delete. */
    public static int to(CharSequence t, int cursor) {
        if (cursor >= t.length() - 1) return t.length();
        final int end = Math.min(t.length(), cursor + 64);
        return whole(t, cursor + new Graphemes(t.subSequence(cursor, end).toString(), null).cursor(0, android.graphics.Paint.CURSOR_AFTER), false);
    }
}
