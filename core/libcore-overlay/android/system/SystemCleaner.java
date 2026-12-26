package android.system;

import java.lang.ref.Cleaner;

/**
 * Android 13's android.system.SystemCleaner (API 33): one Cleaner for the whole process, whose actions run on a daemon thread
 * of the platform's. Android 9's libcore has none; UniFFI's Kotlin bindings take it on Android 13 and later
 * (AndroidSystemCleaner), and Proton Mail, told API 34, ended at its start with NoClassDefFoundError (report #276).
 */
public final class SystemCleaner {
    private SystemCleaner() {}

    private static final class Holder {
        static final Cleaner CLEANER = Cleaner.create(r -> {
            Thread t = new Thread(r, "SystemCleaner");
            t.setDaemon(true);
            return t;
        });
    }

    /** The process's Cleaner, made at its first use. */
    public static Cleaner cleaner() {
        return Holder.CLEANER;
    }
}
