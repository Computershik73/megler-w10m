package android.icu.util;

/** Android's ICU's own class (core-libart's icu4j): compiled against, not put in the dex. */
public abstract class TimeZone {
    public static TimeZone getDefault() { return null; }
    public String getID() { return null; }
    public int getOffset(long date) { return 0; }
}
