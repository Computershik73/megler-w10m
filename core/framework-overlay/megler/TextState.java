package megler;

/**
 * What an input method of the shell's knows of the text field being edited, and the arithmetic of its places (megler.h, megler_text_edit;
 * core/src/drivers/mg_java_text.c). It counts whole characters, Android's connections UTF-16: a place is the start of what is known
 * before the cursor, as Android counts, and the characters from there. megler.InputMethods is who tells and applies.
 */
final class TextState {
    private TextState() {}
    /** How much is told of on each side of the cursor (MEGLER_TEXT_AROUND). */
    static final int AROUND = 512;
    /** Whether the shell has an input method that asks. */
    static native boolean wanted();
    /**
     * The field as it is once `taken` things the keyboard sent were dealt with: its number (0: none that takes text), where the selection starts, the capitals
     * wanted there, whether this comes of what the keyboard sent, and the text before the selection, in it and after it.
     */
    static native void told(int taken, int field, int start, int caps, boolean own, String before, String selected, String after);

    /** What stands before the cursor, no half of a pair at its start. */
    static String before(CharSequence s) {
        if (s == null) return "";
        int n = s.length(), from = n > AROUND ? n - AROUND : 0;
        if (from < n && from + AROUND <= n && Character.isLowSurrogate(s.charAt(from))) from++;
        return s.subSequence(from, n).toString();
    }
    static String after(CharSequence s) { return s == null ? "" : s.length() > AROUND ? s.subSequence(0, AROUND).toString() : s.toString(); }

    /** Android's place of the input method's `p`: `start` is where the selection starts, the three texts what was told of round it. */
    static int place(int p, int start, String before, String selected, String after) {
        int away = p - (start - before.length() + before.codePointCount(0, before.length()));
        if (away < 0) {
            int back = Math.min(-away, before.codePointCount(0, before.length()));
            return start - (before.length() - before.offsetByCodePoints(before.length(), -back));
        }
        String rest = selected + after;
        return start + rest.offsetByCodePoints(0, Math.min(away, rest.codePointCount(0, rest.length())));
    }
    /** How many of Android's units the last (`last`) or first `n` characters of a text are. */
    static int units(CharSequence s, int n, boolean last) {
        if (s == null || n <= 0) return 0;
        int all = Character.codePointCount(s, 0, s.length());
        if (n >= all) return s.length();
        return last ? s.length() - Character.offsetByCodePoints(s, s.length(), -n) : Character.offsetByCodePoints(s, 0, n);
    }
}
