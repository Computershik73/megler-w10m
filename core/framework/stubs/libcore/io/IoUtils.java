package libcore.io;

import java.io.FileDescriptor;
import java.io.IOException;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class IoUtils {
    public static void closeQuietly(AutoCloseable closeable) { }
    public static void closeQuietly(FileDescriptor fd) { }
    public static void setBlocking(FileDescriptor fd, boolean blocking) throws IOException { }
}
