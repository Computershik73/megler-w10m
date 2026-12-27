package libcore.util;

/** libcore's own class (core-libart): compiled against, not put in the dex. (The fields' values are given in a constructor: a constant would be compiled into who reads it.) */
public final class CountryTimeZones {
    public java.util.List<TimeZoneMapping> getTimeZoneMappings() { return null; }
    public static final class TimeZoneMapping {
        public final String timeZoneId;
        public final boolean showInPicker;
        public final Long notUsedAfter;
        TimeZoneMapping(String id, boolean shown, Long last) { timeZoneId = id; showInPicker = shown; notUsedAfter = last; }
    }
}
