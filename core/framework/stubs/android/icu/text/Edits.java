package android.icu.text;

/** Compile-only: ICU's own, in libcore (core-libart). */
public final class Edits {
    public Edits() { }
    public boolean hasChanges() { throw new RuntimeException("stub"); }
    public Iterator getFineIterator() { throw new RuntimeException("stub"); }
    public static final class Iterator {
        public boolean findSourceIndex(int i) { throw new RuntimeException("stub"); }
        public boolean hasChange() { throw new RuntimeException("stub"); }
        public boolean next() { throw new RuntimeException("stub"); }
        public int destinationIndex() { throw new RuntimeException("stub"); }
        public int sourceIndex() { throw new RuntimeException("stub"); }
        public int newLength() { throw new RuntimeException("stub"); }
        public int oldLength() { throw new RuntimeException("stub"); }
        public int destinationIndexFromSourceIndex(int i) { throw new RuntimeException("stub"); }
    }
}
