/*
 * Megler: what Android's zygote has warm before an app's first line, warmed here beside the app's start.
 *
 * On Android every app process is forked from the zygote, which has made the locale's data (libcore's LocaleData: the
 * number symbols, the calendar's names, the date and time patterns, out of ICU's resource bundles) and java.util.Formatter's
 * and java.text's classes before any app starts (ZygoteInit.preload). Megler starts each app's runtime fresh, and the first
 * String.format of an app paid for all of it on its main thread: 265 ms on the BlackBerry Leap with nothing else running,
 * most of a second while the app was starting (the sound test's own timing, 2026-12-17).
 *
 * So a thread of Megler's does it as the app starts, once the languages are set (megler.Look): the app's first
 * String.format, NumberFormat and DateFormat find the locale's data made, or wait for the rest of it (LocaleData.get is
 * synchronized), never longer than they would have taken alone. A process whose code changes the locale before its first
 * format pays only for the new locale's data, as it would have anyway. The flag no-preload leaves it out.
 */
package megler;

import java.util.Locale;

public final class Preload {
    private Preload() {}

    /** The locale's formats made on a thread of their own; returns at once. */
    public static void started() {
        if (Native.flag("no-preload")) return;
        Thread t = new Thread(Preload::formats, "Megler preload");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private static void formats() {
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            Locale l = Locale.getDefault();
            String.format(l, "%d %.2f %s", 1234, 1.5, "x");
            java.text.NumberFormat.getInstance(l).format(1234.5);
            java.text.NumberFormat.getPercentInstance(l).format(0.5);
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, l).format(new java.util.Date());
        } catch (Throwable e) {
            // (a locale's data that cannot be made: the app's own first use says so as it would have)
        }
        android.util.Log.i("Megler", "preload: the locale's formats made in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
    }
}
