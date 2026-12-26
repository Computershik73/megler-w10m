// Overlay of core/framework/src/android/text/format/Formatter.java (tools/build-framework.sh).
// A size and a time as Android words them since 10: rounded as there (up to 900 of a unit, in thousands, or in 1024s with
// FLAG_IEC_UNITS; two decimals below 100, fewer with FLAG_SHORTER), and in the user's own language -- the number and the
// unit are ICU's for the locale ("15,25 ГБ", "1 min"), the bytes and the petabytes the platform's text (Android 9's ICU has no
// word for the latter). They were English whatever the language:
// Settings said "15,25 GB" above rows of "0,00 ГБ", and so did every app that tells a file's size. The original has two of the
// methods; the size in parts (formatBytes: Android's Settings lays it out so in Storage), the forms with flags (LibChecker)
// and the times said null.
package android.text.format;

import android.content.Context;
import android.content.res.Resources;
import android.icu.text.MeasureFormat;
import android.icu.text.NumberFormat;
import android.icu.util.Measure;
import android.icu.util.MeasureUnit;
import java.util.Locale;

public final class Formatter {
    public static final int FLAG_SHORTER = 1;
    public static final int FLAG_CALCULATE_ROUNDED = 2;
    public static final int FLAG_SI_UNITS = 4;
    public static final int FLAG_IEC_UNITS = 8;

    public Formatter() {}
    /** A size's value and unit apart, and the size the words stand for (with FLAG_CALCULATE_ROUNDED). */
    public static class BytesResult {
        public final String value;
        public final String units;
        /** The units as a screen reader says them (Android 7's to 9's; the same words). */
        public final String unitsContentDescription;
        public final long roundedBytes;
        public BytesResult(String value, String units, String description, long rounded) {
            this.value = value; this.units = units; unitsContentDescription = description; roundedBytes = rounded;
        }
        public BytesResult(String value, String units, long rounded) { this(value, units, units, rounded); }
    }
    /** The number that is written, its unit and its decimals. */
    public static class RoundedBytesResult {
        public final float value;
        public final MeasureUnit units;
        public final int fractionDigits;
        public final long roundedBytes;
        private RoundedBytesResult(float value, MeasureUnit units, int digits, long rounded) {
            this.value = value; this.units = units; fractionDigits = digits; roundedBytes = rounded;
        }
        public static RoundedBytesResult roundBytes(long bytes, int flags) {
            final int step = (flags & FLAG_IEC_UNITS) != 0 ? 1024 : 1000;
            float v = Math.abs((float) bytes);
            long one = 1;
            int unit = 0;
            while (v > 900 && unit < 5) { v /= step; one *= step; unit++; }
            final boolean shorter = (flags & FLAG_SHORTER) != 0;
            final int digits = unit == 0 || v >= 100 ? 0 : v < 1 ? 2 : v < 10 ? (shorter ? 1 : 2) : shorter ? 0 : 2;
            final int parts = digits == 0 ? 1 : digits == 1 ? 10 : 100;
            if (bytes < 0) v = -v;
            return new RoundedBytesResult(v, unit(unit), digits, (flags & FLAG_CALCULATE_ROUNDED) == 0 ? 0 : (long) Math.round(v * parts) * one / parts);
        }
        private static MeasureUnit unit(int n) {
            switch (n) {
            case 0: return MeasureUnit.BYTE;
            case 1: return MeasureUnit.KILOBYTE;
            case 2: return MeasureUnit.MEGABYTE;
            case 3: return MeasureUnit.GIGABYTE;
            case 4: return MeasureUnit.TERABYTE;
            default: return megler.NewUnits.unit("digital", "petabyte");
            }
        }
    }

    /** "", as Android's, without a context. */
    public static String formatFileSize(Context context, long bytes) { return formatFileSize(context, bytes, FLAG_SI_UNITS); }
    public static String formatShortFileSize(Context context, long bytes) { return formatFileSize(context, bytes, FLAG_SI_UNITS | FLAG_SHORTER); }
    public static String formatFileSize(Context context, long bytes, int flags) {
        if (context == null) return "";
        Resources res = context.getResources();
        Locale locale = res.getConfiguration().getLocales().get(0);
        RoundedBytesResult r = RoundedBytesResult.roundBytes(bytes, flags);
        NumberFormat numbers = numbers(locale, r.fractionDigits);
        final int unit = unit(r);
        String size = unit != 0 ? res.getString(megler.IR.string.fileSizeSuffix, numbers.format((double) r.value), res.getString(unit)) : words(locale, numbers, r);
        return android.text.TextUtils.getLayoutDirectionFromLocale(locale) == android.view.View.LAYOUT_DIRECTION_RTL
                ? android.text.BidiFormatter.getInstance(true).unicodeWrap(size) : size;
    }
    public static BytesResult formatBytes(Resources res, long bytes, int flags) {
        Locale locale = res.getConfiguration().getLocales().get(0);
        RoundedBytesResult r = RoundedBytesResult.roundBytes(bytes, flags);
        NumberFormat numbers = numbers(locale, r.fractionDigits);
        String value = numbers.format((double) r.value);
        String units;
        if (unit(r) != 0) units = res.getString(unit(r));
        else {
            // (ICU says the number and the unit together: the number is taken out, and the spaces round what is left.)
            String whole = words(locale, numbers, r);
            int at = whole.indexOf(value);
            units = trim(at < 0 ? whole : whole.substring(0, at) + whole.substring(at + value.length()));
        }
        return new BytesResult(value, units, r.roundedBytes);
    }
    /* The platform's own word for the unit; 0 where ICU says it. */
    private static int unit(RoundedBytesResult r) {
        return r.units == MeasureUnit.BYTE ? megler.IR.string.byteShort : "petabyte".equals(r.units.getSubtype()) ? megler.IR.string.petabyteShort : 0;
    }
    private static NumberFormat numbers(Locale locale, int digits) {
        NumberFormat f = NumberFormat.getInstance(locale);
        f.setMinimumFractionDigits(digits);
        f.setMaximumFractionDigits(digits);
        f.setGroupingUsed(false);
        if (f instanceof android.icu.text.DecimalFormat) f.setRoundingMode(java.math.BigDecimal.ROUND_HALF_UP);
        return f;
    }
    private static String words(Locale locale, NumberFormat numbers, RoundedBytesResult r) {
        return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT, numbers).format(new Measure(r.value, r.units));
    }
    private static String trim(String s) {
        int from = 0, to = s.length();
        while (from < to && space(s.charAt(from))) from++;
        while (to > from && space(s.charAt(to - 1))) to--;
        return s.substring(from, to);
    }
    private static boolean space(char c) { int t = Character.getType(c); return t == Character.SPACE_SEPARATOR || t == Character.FORMAT; }

    /** One unit, or two while the larger is one ("1 min, 5 sec"; from two on the smaller is rounded away). */
    public static String formatShortElapsedTime(Context context, long millis) {
        long s = millis / 1000;
        int days = (int) (s / 86400), hours = (int) (s / 3600 % 24), minutes = (int) (s / 60 % 60), seconds = (int) (s % 60);
        MeasureFormat f = MeasureFormat.getInstance(context.getResources().getConfiguration().getLocales().get(0), MeasureFormat.FormatWidth.SHORT);
        if (days >= 2 || (days > 0 && hours == 0)) return f.format(new Measure(days + (hours + 12) / 24, MeasureUnit.DAY));
        if (days > 0) return f.formatMeasures(new Measure(days, MeasureUnit.DAY), new Measure(hours, MeasureUnit.HOUR));
        if (hours >= 2 || (hours > 0 && minutes == 0)) return f.format(new Measure(hours + (minutes + 30) / 60, MeasureUnit.HOUR));
        if (hours > 0) return f.formatMeasures(new Measure(hours, MeasureUnit.HOUR), new Measure(minutes, MeasureUnit.MINUTE));
        if (minutes >= 2 || (minutes > 0 && seconds == 0)) return f.format(new Measure(minutes + (seconds + 30) / 60, MeasureUnit.MINUTE));
        if (minutes > 0) return f.formatMeasures(new Measure(minutes, MeasureUnit.MINUTE), new Measure(seconds, MeasureUnit.SECOND));
        return f.format(new Measure(seconds, MeasureUnit.SECOND));
    }
    /** The time in whole minutes, a part of one counted as one. */
    public static String formatShortElapsedTimeRoundingUpToMinutes(Context context, long millis) {
        long minutes = (millis + 59999) / 60000;
        if (minutes > 1) return formatShortElapsedTime(context, minutes * 60000);
        return MeasureFormat.getInstance(context.getResources().getConfiguration().getLocales().get(0), MeasureFormat.FormatWidth.SHORT)
                .format(new Measure(minutes, MeasureUnit.MINUTE));
    }
    @Deprecated public static String formatIpAddress(int ip) { return (ip & 255) + "." + ((ip >> 8) & 255) + "." + ((ip >> 16) & 255) + "." + ((ip >> 24) & 255); }
}
