package megler.test.data;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;

/**
 * java.nio's buffers as code built against Android 14's android.jar or a later one calls them: ByteBuffer.position(int) and
 * six more give back a ByteBuffer, not the Buffer Android 9's do, and the next call is made on it, or it is returned, kept or
 * handed on as one. Chrome's and Edge's message readers do, and ART's verifier refused the classes whole: the first message
 * ended the browser (megler-reports 299, 306, 307, 311, 317, 323, 330, 331).
 */
final class LaterBuffers {
    private static ByteBuffer kept;

    private LaterBuffers() {}

    /** Each of the seven, the next call on what it gave back: 4 to 12 of 16 is 8 long, its first 4 are written and read. */
    static String chained(ByteBuffer b) {
        ByteBuffer part = b.position(4).limit(12).slice().order(ByteOrder.LITTLE_ENDIAN);
        int left = part.putInt(0x01020304).flip().remaining();
        int read = part.rewind().order(ByteOrder.BIG_ENDIAN).getInt();
        byte marked = part.clear().position(1).mark().position(3).reset().get();
        return part.capacity() + " " + left + " " + Integer.toHexString(read) + " " + marked + " " + b.clear().get(4);
    }

    /** Given back as what the method says it gives. */
    static ByteBuffer at(ByteBuffer b, int position) {
        return b.position(position);
    }

    /** Kept in a field, put into an array, handed on, and one of two on the way to a call. */
    static String kept(ByteBuffer b, boolean first) {
        kept = b.rewind();
        ByteBuffer[] all = { b.limit(8), at(b, 2) };
        ByteBuffer either = first ? b.position(5) : b.duplicate();
        return kept.position() + " " + all[0].limit() + " " + either.get() + " " + (either == b) + " " + either.position();
    }

    /** The other kinds of buffer have them as well. */
    static String chars() {
        CharBuffer c = CharBuffer.wrap(new char[] { 'a', 'b', 'c', 'd' });
        return "" + c.position(1).slice().get() + c.limit(3).position(2).get() + c.clear().remaining() + c.flip().limit();
    }

    static String all() {
        ByteBuffer heap = ByteBuffer.wrap(new byte[] { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15 });
        return chained(ByteBuffer.allocateDirect(16)) + "; " + chained(ByteBuffer.allocate(16)) + "; " + kept(heap, true) + "; " + kept(heap, false) + "; " + chars();
    }
}
