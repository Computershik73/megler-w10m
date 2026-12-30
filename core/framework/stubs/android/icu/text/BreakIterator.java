package android.icu.text;

/** Compile-only: what android.text asks of libcore's own. */
public abstract class BreakIterator implements Cloneable {
    public static final int DONE = -1;
    protected BreakIterator() {}
    public abstract int first();
    public abstract int last();
    public abstract int next(int n);
    public abstract int next();
    public abstract int previous();
    public abstract int following(int offset);
    public int preceding(int offset) { throw new RuntimeException("stub"); }
    public boolean isBoundary(int offset) { throw new RuntimeException("stub"); }
    public abstract int current();
    public int getRuleStatus() { throw new RuntimeException("stub"); }
    public abstract java.text.CharacterIterator getText();
    public void setText(String newText) { throw new RuntimeException("stub"); }
    public abstract void setText(java.text.CharacterIterator newText);
    public static BreakIterator getWordInstance() { throw new RuntimeException("stub"); }
    public static BreakIterator getWordInstance(java.util.Locale where) { throw new RuntimeException("stub"); }
    public static BreakIterator getWordInstance(android.icu.util.ULocale where) { throw new RuntimeException("stub"); }
    public static BreakIterator getLineInstance(java.util.Locale where) { throw new RuntimeException("stub"); }
    public static BreakIterator getLineInstance(android.icu.util.ULocale where) { throw new RuntimeException("stub"); }
    public static BreakIterator getCharacterInstance(java.util.Locale where) { throw new RuntimeException("stub"); }
}
