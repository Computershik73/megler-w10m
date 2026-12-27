package libcore.icu;

/** Compile-only: libcore's own (core-libart), a language's names of days and months. */
public final class LocaleData {
    private LocaleData() { }
    public static LocaleData get(java.util.Locale locale) { throw new RuntimeException("stub"); }
    public String[] amPm, longMonthNames, shortMonthNames, longStandAloneMonthNames, longWeekdayNames, shortWeekdayNames;
    public String narrowAm, narrowPm;
    public char zeroDigit;
}
