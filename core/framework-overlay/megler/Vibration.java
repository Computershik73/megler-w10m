// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it).
package megler;

/**
 * The phone's vibration (megler_system_host.vibrate: on for so many milliseconds, five seconds at the most, or off), played as android.os.Vibrator
 * is asked to: a pattern's times one after the other, from its repeat index on again and again until it is called off or another takes its place,
 * each as strongly as it says where the phone's strength is to be set (megler_system_host.vibrate_at: a BlackBerry's; not a phone of Windows').
 */
public final class Vibration {
    private Vibration() {}
    /* As much as the phone takes at a time. */
    private static final int MOST = 5000;
    /* The pattern under way: another object, or none, and the one before it ends. Its lock is this class. */
    private static Object sPlaying;

    /** Whether there is something that vibrates: a phone's motor. */
    public static boolean there() { return nativeVibrate(-1, -1) != 0; }
    /** Whether it does so more or less strongly as it is told. */
    public static boolean strengths() { return nativeStrengths(); }
    /** One buzz, in place of what there is. */
    public static void once(long ms) { play(new long[] { ms }, new int[] { -1 }, -1); }
    /** For as long as each says, as strongly as each says (0: not at all, 1 to 255, -1 as the phone does), then from `repeat` on again; -1: once. */
    public static void play(final long[] ms, final int[] on, final int repeat) {
        final Object mine = new Object();
        synchronized (Vibration.class) {
            // (What was under way goes on until it is over, or until something else is on: not into a pattern that begins with a pause.)
            if (sPlaying != null && (on[0] == 0 || ms[0] == 0)) nativeVibrate(0, 0);
            sPlaying = mine;
            Vibration.class.notifyAll();
            if (ms.length == 1 && on[0] != 0 && repeat < 0 && ms[0] <= MOST) {
                nativeVibrate((int) ms[0], on[0]);
                return;
            }
        }
        final Thread t = new Thread("vibrator") { @Override public void run() { played(mine, ms, on, repeat); } };
        t.setDaemon(true);
        t.start();
    }
    public static void stop() {
        synchronized (Vibration.class) {
            if (sPlaying == null) return;
            sPlaying = null;
            Vibration.class.notifyAll();
            nativeVibrate(0, 0);
        }
    }

    private static void played(Object mine, long[] ms, int[] on, int repeat) {
        synchronized (Vibration.class) {
            long at = android.os.SystemClock.uptimeMillis();
            for (int i = 0; sPlaying == mine; i++) {
                if (i == ms.length) {
                    if (repeat < 0) break;
                    i = repeat;
                }
                final long end = at + ms[i];
                // (It stops by itself when its time is over. On for longer than the phone takes at once: again before that is over.)
                for (long left = ms[i]; left > 0 && sPlaying == mine; left = end - android.os.SystemClock.uptimeMillis()) {
                    if (on[i] != 0) nativeVibrate((int) Math.min(left, MOST), on[i]);
                    final long until = left > MOST ? android.os.SystemClock.uptimeMillis() + MOST - 50 : end;
                    for (long rest; (rest = until - android.os.SystemClock.uptimeMillis()) > 0 && sPlaying == mine; )
                        try { Vibration.class.wait(rest); } catch (InterruptedException e) { return; }
                }
                at = end;
            }
            if (sPlaying == mine) sPlaying = null;
        }
    }

    /** On for so many milliseconds, so strongly; 0: off; below 0: nothing changed. Whether there is one. */
    private static native int nativeVibrate(int ms, int strength);
    private static native boolean nativeStrengths();
}
