package android.icu.text;

/** Compile-only: ICU's own, in libcore (core-libart). */
public abstract class CaseMap {
    public static Upper toUpper() { throw new RuntimeException("stub"); }
    public static final class Upper extends CaseMap {
        public <A extends Appendable> A apply(java.util.Locale locale, CharSequence src, A dest, Edits edits) { throw new RuntimeException("stub"); }
    }
}
