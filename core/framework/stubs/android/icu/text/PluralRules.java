package android.icu.text;

/** Compile-only declarations: Android 9's core-libart.dex (ICU 60) has this class at run time, with these signatures. */
public class PluralRules implements java.io.Serializable {
    public static final String KEYWORD_ZERO = "zero", KEYWORD_ONE = "one", KEYWORD_TWO = "two", KEYWORD_FEW = "few", KEYWORD_MANY = "many", KEYWORD_OTHER = "other";
    private PluralRules() {}
    public static PluralRules forLocale(java.util.Locale locale) { return null; }
    public String select(double number) { return null; }
    public java.util.Set<String> getKeywords() { return null; }
}
