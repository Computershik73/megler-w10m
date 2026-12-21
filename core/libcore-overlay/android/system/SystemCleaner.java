package android.system;

import java.lang.ref.Cleaner;

/**
 * Android 13's SystemCleaner (API 33): the one Cleaner of the process, for actions to run once their objects are
 * unreachable. Android 9's libcore has none, and code built for Android 13 asks for it where the device says 33 or later:
 * uniffi's Kotlin bindings free their Rust objects through it (AndroidSystemCleaner), and OpenBubbles ended at its start
 * with NoClassDefFoundError android/system/SystemCleaner (report #218). Its cleaner is java.lang.ref.Cleaner's, with a
 * daemon thread of its own, made at the first call.
 */
public final class SystemCleaner {
    private SystemCleaner() {}

    private static final class Holder {
        static final Cleaner CLEANER = Cleaner.create();
    }

    /** The process's Cleaner. */
    public static Cleaner cleaner() {
        return Holder.CLEANER;
    }
}
