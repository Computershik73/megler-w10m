package android.system;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class ErrnoException extends Exception {
    public final int errno;
    public ErrnoException(String functionName, int errno) { this.errno = errno; }
    public java.io.IOException rethrowAsIOException() throws java.io.IOException { return null; }
}
