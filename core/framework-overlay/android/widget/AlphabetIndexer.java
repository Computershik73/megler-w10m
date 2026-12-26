package android.widget;

import android.database.Cursor;
import android.database.DataSetObserver;
import android.util.SparseIntArray;

/**
 * Megler: the sections of a list that a cursor sorted by a column gives, one for each character of an alphabet, as Android's (contacts and music lists
 * with their fast scroller): a section begins at the first row whose text is not before its letter, found by halves and kept until the data changes.
 */
public class AlphabetIndexer extends DataSetObserver implements SectionIndexer {
    protected Cursor mDataCursor;
    protected int mColumnIndex;
    protected CharSequence mAlphabet;
    private final String[] mLetters;
    private final SparseIntArray mStarts;
    private final java.text.Collator mCollator;
    public AlphabetIndexer(Cursor cursor, int sortedColumnIndex, CharSequence alphabet) {
        mDataCursor = cursor;
        mColumnIndex = sortedColumnIndex;
        mAlphabet = alphabet;
        mLetters = new String[alphabet.length()];
        for (int i = 0; i < mLetters.length; i++) mLetters[i] = Character.toString(alphabet.charAt(i));
        mStarts = new SparseIntArray(mLetters.length);
        if (cursor != null) cursor.registerDataSetObserver(this);
        mCollator = java.text.Collator.getInstance();
        mCollator.setStrength(java.text.Collator.PRIMARY);
    }
    @Override public Object[] getSections() { return mLetters; }
    public void setCursor(Cursor cursor) {
        if (mDataCursor != null) mDataCursor.unregisterDataSetObserver(this);
        mDataCursor = cursor;
        if (cursor != null) cursor.registerDataSetObserver(this);
        mStarts.clear();
    }
    protected int compare(String word, String letter) { return mCollator.compare(word.length() == 0 ? " " : word.substring(0, 1), letter); }
    @Override public int getPositionForSection(int section) {
        final Cursor c = mDataCursor;
        if (c == null || mAlphabet == null || section <= 0) return 0;
        if (section >= mLetters.length) section = mLetters.length - 1;
        final int was = c.getPosition(), count = c.getCount();
        final char letter = mAlphabet.charAt(section);
        final String target = Character.toString(letter);
        final int known = mStarts.get(letter, Integer.MIN_VALUE);
        if (known >= 0) return known;
        /* (Between the starts already known of the letters before and after it.) */
        int lo = 0, hi = count;
        final int before = mStarts.get(mAlphabet.charAt(section - 1), Integer.MIN_VALUE);
        if (before >= 0) lo = before;
        while (lo < hi) {
            final int mid = (lo + hi) >>> 1;
            c.moveToPosition(mid);
            final String text = c.getString(mColumnIndex);
            /* (A row with no text is before any letter.) */
            if (text == null || compare(text, target) < 0) lo = mid + 1;
            else hi = mid;
        }
        mStarts.put(letter, lo);
        c.moveToPosition(was);
        return lo;
    }
    @Override public int getSectionForPosition(int position) {
        final int was = mDataCursor.getPosition();
        mDataCursor.moveToPosition(position);
        final String text = mDataCursor.getString(mColumnIndex);
        mDataCursor.moveToPosition(was);
        for (int i = 0; i < mLetters.length; i++) if (compare(text, mLetters[i]) == 0) return i;
        return 0;
    }
    @Override public void onChanged() {
        super.onChanged();
        mStarts.clear();
    }
    @Override public void onInvalidated() {
        super.onInvalidated();
        mStarts.clear();
    }
}
