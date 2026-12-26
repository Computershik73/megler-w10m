package android.icu.text;

import android.icu.util.ULocale;

/** Compile-only declarations: Android 9's core-libart.dex (ICU 60) has these classes at run time, with these signatures. */
public class DecimalFormatSymbols implements Cloneable, java.io.Serializable {
    public static DecimalFormatSymbols getInstance(ULocale locale) { return null; }
    public static DecimalFormatSymbols getInstance(java.util.Locale locale) { return null; }
    public char getZeroDigit() { return 0; }
    public String[] getDigitStrings() { return null; }
    public String getPercentString() { return null; }
    public String getPerMillString() { return null; }
    public String getMinusSignString() { return null; }
    public String getPlusSignString() { return null; }
    public String getDecimalSeparatorString() { return null; }
    public Object clone() { return null; }
}
