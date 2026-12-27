// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it).
package megler;

/**
 * The phone's vibration (megler_system_host.vibrate: on for so many milliseconds, five seconds at the most, or off), played as android.os.Vibrator
 * is asked to: a pattern's times one after the other, from its repeat index on again and again until it is called off or another takes its place.
 * The strength cannot be set. It was asked for by apps and heard by nobody: nothing in Megler vibrated.
 */
public final class Vibration {
    private Vibration() {}
    /* As much as the phone takes at a time. */
    private static final int MOST = 5000;
    /* The pattern under way: another object, or none, and the one before it ends. Its lock is this class. */
    private static Object sPlaying;

    /** Whether there is something that vibrates: a phone's motor. */
    public static boolean there() { return nativeVibrate(-1) != 0; }
    /** One buzz, in place of what there is. */
    public static void once(long ms) { play(new long[] { ms }, new boolean[] { true }, -1); }
    /** For as long as each says, on or not, then from `repeat` on again; -1: once. */
    public static void play(final long[] ms, final boolean[] on, final int repeat) {
        final Object mine = new Object();
        synchronized (Vibration.class) {
            // (What was under way goes on until it is over, or until something else is on: not into a pattern that begins with a pause.)
            if (sPlaying != null && (!on[0] || ms[0] == 0)) nativeVibrate(0);
            sPlaying = mine;
            Vibration.class.notifyAll();
            if (ms.length == 1 && on[0] && repeat < 0 && ms[0] <= MOST) {
                nativeVibrate((int) ms[0]);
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
            nativeVibrate(0);
        }
    }

    private static void played(Object mine, long[] ms, boolean[] on, int repeat) {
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
                    if (on[i]) nativeVibrate((int) Math.min(left, MOST));
                    final long until = left > MOST ? android.os.SystemClock.uptimeMillis() + MOST - 50 : end;
                    for (long rest; (rest = until - android.os.SystemClock.uptimeMillis()) > 0 && sPlaying == mine; )
                        try { Vibration.class.wait(rest); } catch (InterruptedException e) { return; }
                }
                at = end;
            }
            if (sPlaying == mine) sPlaying = null;
        }
    }

    /** On for so many milliseconds; 0: off; below 0: nothing changed. Whether there is one. */
    private static native int nativeVibrate(int ms);
}
