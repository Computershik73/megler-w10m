package android.icu.text;

/* Compile-only: libcore's own class is what runs. */
public abstract class DateFormat extends java.text.Format {
    public static DateFormat getInstanceForSkeleton(String skeleton, java.util.Locale locale) { throw new UnsupportedOperationException(); }
    public final String format(java.util.Date date) { throw new UnsupportedOperationException(); }
    public void setContext(DisplayContext context) { throw new UnsupportedOperationException(); }
    @Override public final StringBuffer format(Object o, StringBuffer to, java.text.FieldPosition at) { throw new UnsupportedOperationException(); }
    @Override public Object parseObject(String source, java.text.ParsePosition at) { throw new UnsupportedOperationException(); }
}
