package megler;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * An exception nothing caught, as the core says it (drivers/mg_java.c, the main thread's end): its frames for the log, and the few innermost for the sentence
 * the user is shown. Android's own runtime (artvm/mg_artvm.c) is asked here; Megler's reads its frames itself (dvm/mg_dvm_object.c). Of a recursion without an
 * end only the first and the last frames are said: it has as many as the stack holds, sixteen thousand in 3 MB.
 */
public final class Thrown {
    private static final int FIRST = 60, LAST = 20, CAUSES = 5;
    private Thrown() {}

    /**
     * The frames of t, "  at some.Class.method(File.java:12)" each on a line of its own, then its causes' as printStackTrace has them: "Caused by: ", what the
     * cause is, and its frames without those at the bottom that the one it caused has too.
     */
    public static String stacks(Throwable t) {
        final StringBuilder to = new StringBuilder(2048);
        final Set<Throwable> said = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        StackTraceElement[] above = null;
        for (int n = 0; t != null && n < CAUSES && said.add(t); n++, t = causeOf(t)) {
            final StackTraceElement[] all = framesOf(t);
            int own = all.length;
            if (above != null) {
                for (int k = above.length; k > 0 && own > 0 && all[own - 1].equals(above[k - 1]); k--) own--;
                to.append("Caused by: ").append(nameOf(t)).append('\n');
            }
            for (int i = 0; i < own; i++) {
                if (i == FIRST && own > FIRST + LAST) {
                    to.append("  ... ").append(own - FIRST - LAST).append(" frames of ").append(own).append(" not said\n");
                    i = own - LAST;
                }
                to.append("  at ").append(all[i]).append('\n');
            }
            if (own < all.length) to.append("  ... ").append(all.length - own).append(" more\n");
            above = all;
        }
        return to.toString();
    }

    /** The innermost frames of t, `most` of them or fewer. */
    public static StackTraceElement[] innermost(Throwable t, int most) {
        final StackTraceElement[] all = framesOf(t);
        return all.length <= most ? all : java.util.Arrays.copyOf(all, most);
    }

    /* (An app's own exception may answer these with a null or another exception.) */
    private static StackTraceElement[] framesOf(Throwable t) {
        StackTraceElement[] all = null;
        try { all = t.getStackTrace(); } catch (Throwable e) { android.util.Log.w("Megler", "the frames of a " + t.getClass().getName() + ": " + e); }
        return all != null ? all : new StackTraceElement[0];
    }
    private static Throwable causeOf(Throwable t) {
        try { return t.getCause(); } catch (Throwable e) { return null; }
    }
    private static String nameOf(Throwable t) {
        try { return t.toString(); } catch (Throwable e) { return t.getClass().getName(); }
    }
}
