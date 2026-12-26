package dalvik.system;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class CloseGuard {
    public static CloseGuard get() { return null; }
    public static void setEnabled(boolean enabled) {}
    public void open(String closer) {}
    public void close() {}
    public void warnIfOpen() {}
}
