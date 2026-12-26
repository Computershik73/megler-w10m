package java.nio;

/** As Android 14's android.jar has it, as ByteBuffer here. */
public abstract class CharBuffer extends Buffer {
    CharBuffer() {}
    public static native CharBuffer wrap(char[] array);
    @Override public native CharBuffer position(int newPosition);
    @Override public native CharBuffer limit(int newLimit);
    @Override public native CharBuffer mark();
    @Override public native CharBuffer reset();
    @Override public native CharBuffer clear();
    @Override public native CharBuffer flip();
    @Override public native CharBuffer rewind();
    public abstract CharBuffer slice();
    public abstract char get();
}
