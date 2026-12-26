package java.nio;

/** As Android 14's android.jar has it: the seven methods a buffer class gives back itself from are no longer final. */
public abstract class Buffer {
    Buffer() {}
    public final native int capacity();
    public final native int position();
    public native Buffer position(int newPosition);
    public final native int limit();
    public native Buffer limit(int newLimit);
    public native Buffer mark();
    public native Buffer reset();
    public native Buffer clear();
    public native Buffer flip();
    public native Buffer rewind();
    public final native int remaining();
    public final native boolean hasRemaining();
}
