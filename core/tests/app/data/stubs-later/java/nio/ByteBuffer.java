package java.nio;

/** As Android 14's android.jar has it: what Buffer's methods give back is a ByteBuffer. Only what LaterBuffers calls. */
public abstract class ByteBuffer extends Buffer {
    ByteBuffer() {}
    public static native ByteBuffer allocate(int capacity);
    public static native ByteBuffer allocateDirect(int capacity);
    public static native ByteBuffer wrap(byte[] array);
    @Override public native ByteBuffer position(int newPosition);
    @Override public native ByteBuffer limit(int newLimit);
    @Override public native ByteBuffer mark();
    @Override public native ByteBuffer reset();
    @Override public native ByteBuffer clear();
    @Override public native ByteBuffer flip();
    @Override public native ByteBuffer rewind();
    public abstract ByteBuffer slice();
    public abstract ByteBuffer duplicate();
    public final native ByteBuffer order(ByteOrder order);
    public abstract byte get();
    public abstract byte get(int index);
    public abstract ByteBuffer put(byte b);
    public abstract ByteBuffer putInt(int value);
    public abstract int getInt();
    public abstract CharBuffer asCharBuffer();
}
