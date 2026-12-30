package android.icu.text;

/* Compile-only: libcore's own class is what runs. */
public final class RelativeDateTimeFormatter {
    public enum AbsoluteUnit { SUNDAY, MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, DAY, WEEK, MONTH, YEAR, NOW }
    public enum Direction { LAST_2, LAST, THIS, NEXT, NEXT_2, PLAIN }
    public enum Style { LONG, SHORT, NARROW }
    private RelativeDateTimeFormatter() {}
    public static RelativeDateTimeFormatter getInstance(android.icu.util.ULocale locale, NumberFormat nf, Style style, DisplayContext capitalization) { throw new UnsupportedOperationException(); }
    public static RelativeDateTimeFormatter getInstance() { throw new UnsupportedOperationException(); }
    public String format(Direction direction, AbsoluteUnit unit) { throw new UnsupportedOperationException(); }
}
