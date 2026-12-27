package android.text.method;

import android.text.CharSequenceCharacterIterator;
import android.text.Selection;
import android.text.TextUtils;
import java.text.BreakIterator;
import java.util.Locale;

/**
 * Where the words round a place in a text begin and end, as Android's: by the language's rules, in a window of fifty chars to either side of what is
 * asked about; what lies between two words -- spaces, signs -- is no word.
 */
public class WordIterator implements Selection.PositionIterator {
    private static final int WINDOW = 50;
    private final BreakIterator mWords;
    private CharSequence mText;
    private int mStart, mEnd;

    public WordIterator() { this(Locale.getDefault()); }
    public WordIterator(Locale locale) { mWords = BreakIterator.getWordInstance(locale); }

    public void setCharSequence(CharSequence text, int start, int end) {
        if (start < 0 || end > text.length()) throw new IndexOutOfBoundsException("input indexes are outside the CharSequence");
        mText = text;
        mStart = Math.max(0, start - WINDOW);
        mEnd = Math.min(text.length(), end + WINDOW);
        mWords.setText(new CharSequenceCharacterIterator(text, mStart, mEnd));
    }
    private int in(int offset) {
        if (offset < mStart || offset > mEnd) throw new IllegalArgumentException("Invalid offset: " + offset + ". Valid range is [" + mStart + ", " + mEnd + "]");
        return offset;
    }
    private boolean onLetter(int offset) { return offset >= mStart && offset < mEnd && Character.isLetterOrDigit(Character.codePointAt(mText, offset)); }
    private boolean afterLetter(int offset) { return offset > mStart && offset <= mEnd && Character.isLetterOrDigit(Character.codePointBefore(mText, offset)); }

    /** The start of a word before the place, the end of one after it; DONE where there is none. */
    @Override public int preceding(int offset) { in(offset); do offset = before(offset); while (offset != BreakIterator.DONE && !onLetter(offset)); return offset; }
    @Override public int following(int offset) { in(offset); do offset = after(offset); while (offset != BreakIterator.DONE && !afterLetter(offset)); return offset; }
    /* (java.text's iterator refuses the ends of its text, where ICU's says DONE.) */
    private int before(int offset) { return offset <= mStart ? BreakIterator.DONE : mWords.preceding(offset); }
    private int after(int offset) { return offset >= mEnd ? BreakIterator.DONE : mWords.following(offset); }
    public boolean isBoundary(int offset) { return mWords.isBoundary(in(offset)); }
    public int nextBoundary(int offset) { return after(in(offset)); }
    public int prevBoundary(int offset) { return before(in(offset)); }

    /** The start and the end of the word the place is in or at the edge of; between two words, of the one after it and of the one before it. */
    public int getBeginning(int offset) { return beginning(offset, false); }
    public int getEnd(int offset) { return end(offset, false); }
    /** As these, but of the other of the two words there. */
    public int getPrevWordBeginningOnTwoWordsBoundary(int offset) { return beginning(offset, true); }
    public int getNextWordEndOnTwoWordBoundary(int offset) { return end(offset, true); }
    private int beginning(int offset, boolean previous) {
        in(offset);
        if (onLetter(offset)) return mWords.isBoundary(offset) && (!afterLetter(offset) || !previous) ? offset : before(offset);
        return afterLetter(offset) ? before(offset) : BreakIterator.DONE;
    }
    private int end(int offset, boolean next) {
        in(offset);
        if (afterLetter(offset)) return mWords.isBoundary(offset) && (!onLetter(offset) || !next) ? offset : after(offset);
        return onLetter(offset) ? after(offset) : BreakIterator.DONE;
    }

    public boolean isOnPunctuation(int offset) { return offset >= mStart && offset < mEnd && TextUtils.isPunctuation(Character.codePointAt(mText, offset)); }
    public boolean isAfterPunctuation(int offset) { return offset > mStart && offset <= mEnd && TextUtils.isPunctuation(Character.codePointBefore(mText, offset)); }
    public int getPunctuationBeginning(int offset) {
        while (in(offset) != BreakIterator.DONE && !(isOnPunctuation(offset) && !isAfterPunctuation(offset))) { offset = prevBoundary(offset); if (offset == BreakIterator.DONE) break; }
        return offset;
    }
    public int getPunctuationEnd(int offset) {
        while (in(offset) != BreakIterator.DONE && !(!isOnPunctuation(offset) && isAfterPunctuation(offset))) { offset = nextBoundary(offset); if (offset == BreakIterator.DONE) break; }
        return offset;
    }
    /** What stands within a word without ending it: an apostrophe, a colon, a full stop (Unicode's MidLetter, MidNumLet and Single_Quote). */
    public static boolean isMidWordPunctuation(Locale locale, int code) {
        return code == '\'' || code == '.' || code == ':' || code == 0xB7 || code == 0x387 || code == 0x55F || code == 0x5F4 || code == 0x2018 || code == 0x2019 || code == 0x2024
                || code == 0x2027 || code == 0xFE13 || code == 0xFE52 || code == 0xFE55 || code == 0xFF07 || code == 0xFF0E || code == 0xFF1A;
    }
}
