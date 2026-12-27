package android.icu.util;

/** Compile-only declarations: Android 9's core-libart.dex (ICU 60) has these classes at run time, with these signatures. */
public abstract class Calendar implements java.io.Serializable, Cloneable, Comparable<Calendar> {
    public static final int ERA = 0, YEAR = 1, MONTH = 2, WEEK_OF_YEAR = 3, WEEK_OF_MONTH = 4, DATE = 5, DAY_OF_MONTH = 5, DAY_OF_YEAR = 6, DAY_OF_WEEK = 7,
        DAY_OF_WEEK_IN_MONTH = 8, AM_PM = 9, HOUR = 10, HOUR_OF_DAY = 11, MINUTE = 12, SECOND = 13, MILLISECOND = 14, ZONE_OFFSET = 15, DST_OFFSET = 16;
    public static final int SUNDAY = 1, MONDAY = 2, TUESDAY = 3, WEDNESDAY = 4, THURSDAY = 5, FRIDAY = 6, SATURDAY = 7;
    public static final int JANUARY = 0, FEBRUARY = 1, MARCH = 2, APRIL = 3, MAY = 4, JUNE = 5, JULY = 6, AUGUST = 7, SEPTEMBER = 8, OCTOBER = 9, NOVEMBER = 10, DECEMBER = 11, UNDECIMBER = 12;
    public static final int AM = 0, PM = 1;
    protected Calendar() {}
    public static Calendar getInstance() { throw new UnsupportedOperationException(); }
    public static Calendar getInstance(java.util.Locale locale) { throw new UnsupportedOperationException(); }
    public final java.util.Date getTime() { return null; }
    public final void setTime(java.util.Date date) {}
    public long getTimeInMillis() { return 0; }
    public void setTimeInMillis(long ms) {}
    public final int get(int field) { return 0; }
    public final void set(int field, int value) {}
    public final void set(int year, int month, int day) {}
    public final void set(int year, int month, int day, int hour, int minute) {}
    public final void set(int year, int month, int day, int hour, int minute, int second) {}
    public final void clear() {}
    public void add(int field, int amount) {}
    public boolean before(Object when) { return false; }
    public boolean after(Object when) { return false; }
    public int getActualMaximum(int field) { return 0; }
    public int getActualMinimum(int field) { return 0; }
    public int getMaximum(int field) { return 0; }
    public int getMinimum(int field) { return 0; }
    public int getFirstDayOfWeek() { return 0; }
    public void setFirstDayOfWeek(int day) {}
    public TimeZone getTimeZone() { return null; }
    public void setTimeZone(TimeZone zone) {}
    public int compareTo(Calendar other) { return 0; }
    @Override public Object clone() { return null; }
}
