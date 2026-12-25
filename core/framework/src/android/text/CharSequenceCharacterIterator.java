package android.text;

import java.text.CharacterIterator;

/** A part of a text gone through char by char: what java.text's BreakIterator reads (Android's hidden class; method.WordIterator uses it). */
public class CharSequenceCharacterIterator implements CharacterIterator {
    private final CharSequence mText;
    private final int mStart, mEnd;
    private int mAt;

    public CharSequenceCharacterIterator(CharSequence text, int start, int end) { mText = text; mStart = mAt = start; mEnd = end; }

    @Override public char current() { return mAt == mEnd ? DONE : mText.charAt(mAt); }
    @Override public char first() { return setIndex(mStart); }
    @Override public char last() { return setIndex(Math.max(mStart, mEnd - 1)); }
    @Override public char next() { if (mAt < mEnd) mAt++; return current(); }
    @Override public char previous() { if (mAt <= mStart) return DONE; mAt--; return current(); }
    @Override public char setIndex(int at) {
        if (at < mStart || at > mEnd) throw new IllegalArgumentException("Invalid position");
        mAt = at;
        return current();
    }
    @Override public int getBeginIndex() { return mStart; }
    @Override public int getEndIndex() { return mEnd; }
    @Override public int getIndex() { return mAt; }
    @Override public Object clone() {
        try { return super.clone(); } catch (CloneNotSupportedException e) { throw new InternalError(); }
    }
}
