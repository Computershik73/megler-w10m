package libcore.util;

/** Compile-only: libcore's own (core-libart), what android.text.format.Time counts by. */
public final class ZoneInfo extends java.util.TimeZone {
    private ZoneInfo() { }
    @Override public int getOffset(int era, int year, int month, int day, int dayOfWeek, int milliseconds) { throw new RuntimeException("stub"); }
    @Override public void setRawOffset(int offsetMillis) { throw new RuntimeException("stub"); }
    @Override public int getRawOffset() { throw new RuntimeException("stub"); }
    @Override public boolean useDaylightTime() { throw new RuntimeException("stub"); }
    @Override public boolean inDaylightTime(java.util.Date date) { throw new RuntimeException("stub"); }
    public static class WallTime {
        public WallTime() { }
        public void localtime(int timeSeconds, ZoneInfo zoneInfo) { throw new RuntimeException("stub"); }
        public int mktime(ZoneInfo zoneInfo) { throw new RuntimeException("stub"); }
        public void setYear(int v) { throw new RuntimeException("stub"); }
        public int getYear() { throw new RuntimeException("stub"); }
        public void setMonth(int v) { throw new RuntimeException("stub"); }
        public int getMonth() { throw new RuntimeException("stub"); }
        public void setMonthDay(int v) { throw new RuntimeException("stub"); }
        public int getMonthDay() { throw new RuntimeException("stub"); }
        public void setHour(int v) { throw new RuntimeException("stub"); }
        public int getHour() { throw new RuntimeException("stub"); }
        public void setMinute(int v) { throw new RuntimeException("stub"); }
        public int getMinute() { throw new RuntimeException("stub"); }
        public void setSecond(int v) { throw new RuntimeException("stub"); }
        public int getSecond() { throw new RuntimeException("stub"); }
        public void setWeekDay(int v) { throw new RuntimeException("stub"); }
        public int getWeekDay() { throw new RuntimeException("stub"); }
        public void setYearDay(int v) { throw new RuntimeException("stub"); }
        public int getYearDay() { throw new RuntimeException("stub"); }
        public void setIsDst(int v) { throw new RuntimeException("stub"); }
        public int getIsDst() { throw new RuntimeException("stub"); }
        public void setGmtOffset(int v) { throw new RuntimeException("stub"); }
        public int getGmtOffset() { throw new RuntimeException("stub"); }
    }
}
