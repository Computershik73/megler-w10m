// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it).
package megler;

import java.io.FileDescriptor;
import java.lang.reflect.Field;

/**
 * A FileDescriptor's number, which is libcore's own field: found once, and not at each question -- getDeclaredField makes a
 * new Field every time, and ParcelFileDescriptor.getFd is asked with every asset, picture and socket handed about.
 */
public final class Fd {
    private static final Field NUMBER;
    static {
        Field f = null;
        try {
            f = FileDescriptor.class.getDeclaredField("descriptor");
            f.setAccessible(true);
        } catch (ReflectiveOperationException e) { android.util.Log.w("Megler", "FileDescriptor has no number: " + e); }
        NUMBER = f;
    }
    private Fd() {}
    /** Its number; -1 when it holds none. */
    public static int of(FileDescriptor fd) { try { return NUMBER.getInt(fd); } catch (IllegalAccessException | RuntimeException e) { return -1; } }
    public static void set(FileDescriptor fd, int number) { try { NUMBER.setInt(fd, number); } catch (IllegalAccessException | RuntimeException e) { } }
    /** One for a number. */
    public static FileDescriptor made(int number) { final FileDescriptor fd = new FileDescriptor(); set(fd, number); return fd; }
}
