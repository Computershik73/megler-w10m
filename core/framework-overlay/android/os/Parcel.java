// Overlay of core/framework/src/android/os/Parcel.java (tools/build-framework.sh).
// It differs in how a Parcelable is read back. The original keeps a Parcelable written into a parcel as itself and hands
// the same object to the reader, which is right while writer and reader share their classes. A service package an app hosts
// (megler.ServiceClassLoader: microG) has classes of its own with the same names as the app's (the Play services client
// library's GetServiceRequest, Feature, Scope...), and a transaction between them then handed one side an object of the
// other side's class: microG's broker could not read Play Store's GetServiceRequest ("Error reading
// com.google.android.gms.common.internal.GetServiceRequest"), and every Play services API Play Store asked for failed.
// Now a reader that says what it wants -- a Creator (readTypedObject, createTypedArray, createTypedArrayList, readTypedList,
// readTypedArray) or a class loader (readParcelable, readParcelableArray, readParcelableList, readValue, readArrayList) --
// gets an object of its own class: when the one kept is of another class of that name, it is written out and read in
// through the reader's creator, as between two processes. Objects of the same class come back as themselves, as before.
//
// And those typed readers read Android's own layout too. The Play services client library writes its typed arrays and
// lists itself (SafeParcelWriter): the count, then each item after a non-zero word, written out in place -- which is what
// Android's createTypedArray reads. The original read an index into its table there, and microG's broker got some other
// object of the table ("bici cannot be cast to [Ljava/lang/Object;" in createTypedArray, Play Store's every request). A
// reference into the table is now a mark word and the index, and a typed reader that finds no mark reads Android's layout.
// And readBundle with a class loader gives the bundle that loader (Bundle.setClassLoader makes its objects of another
// class scope again as the loader's, as Android unparcels a bundle with its loader).
// And the bytes marshall gives carry the table of objects with them, and unmarshall gives a parcel its table back (see
// marshall): Facebook keeps an activity's Parcelables as their marshalled bytes, and Messenger, restoring one in a parcel of
// its own, read null for every object in it and ended.
// And those bytes carry their objects written out as well (megler.Flat.objects), which a parcel unmarshalled in another
// process, or in the app run again, makes them from: VK keeps its account's UserId as such bytes in a file, read null for it
// once started again, and ended (SessionManagementInitTaskLogic).
// And a parcel's bytes and its table can be taken apart and put together again (meglerBytes, meglerObjects, meglerRestore):
// megler.Flat writes a Parcelable for another app's process so, its table's objects each written out in turn.
// And a Serializable of the app's classes is read as the reader's class where another class scope reads it (adaptSerializable).
// And a Bundle written into a parcel has its descriptors duplicated, the copy owning them, as a transaction delivers them
// (withOwnDescriptors): the writer may close its own once the call is made.
// And the duplicates a parcel carries are the parcel's until a reader takes them (mOwned): what no reader took is closed as the
// parcel is let go (recycle), as Android's parcel closes the descriptors it holds. They stayed open: of a parcel written only
// for its size, of a call its callee did not read to the end, of one that failed.
// And an object written with writeTypedObject is laid out as Android's, a word and the object's own writing: AIDL stubs of before
// Android 6 read the word and the CREATOR by hand. A reference into the table there gave them null: the WebView package's
// JavaScript sandbox, asked by androidx.javascriptengine to evaluate a script out of an AssetFileDescriptor (YouTube ReVanced
// Extended's solver of YouTube's challenges), ended at every script (report #329).
// Everything else is the original's, unchanged.
package android.os;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A parcel as Android lays it out: little-endian values in a byte buffer, each padded to 4 bytes, strings as UTF-16 with a
 * length -- so dataPosition()/setDataPosition() and code that patches sizes into a header (SafeParcelable, used throughout
 * Google Play services) work. Objects that live in this process (Bundles, Parcelables, binders, file descriptors, lists, maps)
 * are kept in a side table and written as their index, so they come back as the same objects.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class Parcel {
    private byte[] mBuf = new byte[64];
    private int mSize, mPos;
    private final ArrayList<Object> mObjects = new ArrayList<>();
    private Parcel() {}
    public static Parcel obtain() { return new Parcel(); }
    public static Parcel obtain(IBinder b) { return new Parcel(); }
    public void recycle() {
        mSize = 0; mPos = 0; mObjects.clear(); mLive = null;
        java.util.IdentityHashMap<Object, List<ParcelFileDescriptor>> left = mOwned;
        if (left == null) return;
        mOwned = null;
        for (List<ParcelFileDescriptor> all : left.values()) for (ParcelFileDescriptor d : all) { try { d.close(); } catch (java.io.IOException e) {} }
    }
    /*
     * The descriptors this parcel made for its reader, by the object of the table they are in (a descriptor itself, a bundle's
     * copy): the reader's from when it reads that object (readObj), and closed with the parcel where none did.
     */
    private java.util.IdentityHashMap<Object, List<ParcelFileDescriptor>> mOwned;
    /*
     * The duplicates a parcel made for its reader are marked (ParcelFileDescriptor.meglerForReader), those in an object made again
     * with them too (mForReader); and a parcel that makes an object over for a reader of another class scope (adapt: mMoves) takes
     * the marked ones as they are. A second duplicate left the first with nobody to close it: the WebView's browser never heard
     * its renderer's end of their channel closed as the renderer ended.
     */
    private boolean mForReader, mMoves;
    boolean meglerForReader() { return mForReader; }
    boolean meglerMoves(ParcelFileDescriptor d) { return mMoves && d.meglerForReader; }
    private void own(Object o, List<ParcelFileDescriptor> made) {
        if (o == null || made == null || made.isEmpty()) return;
        if (mOwned == null) mOwned = new java.util.IdentityHashMap<>();
        mOwned.put(o, made);
    }
    /** Megler: closed as the parcel is let go: a descriptor the writer of an answer hands over with it, and has no more use for. */
    public void meglerCloses(ParcelFileDescriptor d) { if (d != null) own(d, new ArrayList<>(java.util.Collections.singletonList(d))); }
    /** Megler: a duplicate made for this parcel's reader (ParcelFileDescriptor.writeToParcel): `made` closes it, for as long as nobody has read it. */
    void meglerWriteOwned(java.io.FileDescriptor fd, ParcelFileDescriptor made) {
        writeObj(fd);
        keep(fd, made);
    }
    private void keep(java.io.FileDescriptor fd, ParcelFileDescriptor made) {
        if (fd == null) return;
        made.meglerKeeps = true;
        own(fd, new ArrayList<>(java.util.Collections.singletonList(made)));
    }
    /*
     * The object of the table, for its reader. A descriptor by itself (a ParcelFileDescriptor's own is written so) stays the parcel's until that is let go, and who
     * reads it has a duplicate, each time, as Android's reader does. Anything else is the reader's now, with what the parcel made for it; what kept a bare descriptor
     * in it lets go of that, whose finalizer closed it under the reader otherwise. And what is made again of a parcel's object -- for the parcel it goes into
     * (mForReader), which keeps the descriptors in its turn, or for a reader of another class scope (mMoves) -- has the descriptors themselves.
     */
    private Object taken(Object o) {
        if (o instanceof java.io.FileDescriptor && !mForReader && !mMoves) {
            final java.io.FileDescriptor copy = ParcelFileDescriptor.meglerDuplicate((java.io.FileDescriptor) o);
            if (copy != null) megler.Processes.claimDescriptor(megler.Fd.of(copy));
            return copy;
        }
        final List<ParcelFileDescriptor> its = mOwned == null ? null : mOwned.remove(o);
        if (its != null && !mForReader) for (ParcelFileDescriptor d : its) {
            if (!mMoves) megler.Processes.claimDescriptor(megler.Fd.of(d.getFileDescriptor()));
            d.meglerLetGo();
        }
        return o;
    }
    /** Megler: this parcel is an object of another's, which keeps its descriptors (megler.Flat). */
    public Parcel meglerAgain() { mForReader = true; return this; }
    /* What was made of the descriptors read out of this parcel, while it is an object made again (ownDescriptors). */
    private List<ParcelFileDescriptor> mMadeAgain;
    void meglerMadeAgain(ParcelFileDescriptor d) { if (mForReader) { if (mMadeAgain == null) mMadeAgain = new ArrayList<>(1); mMadeAgain.add(d); } }
    public int dataSize() { return mSize; }
    public int dataAvail() { return Math.max(0, mSize - mPos); }
    public int dataPosition() { return mPos; }
    public int dataCapacity() { return mBuf.length; }
    public void setDataPosition(int p) { if (p < 0) throw new IllegalArgumentException("Position cannot be negative"); mPos = p; }
    public void setDataSize(int s) { grow(s); mSize = s; if (mPos > s) mPos = s; }
    public void setDataCapacity(int c) { grow(c); }
    private void grow(int n) { if (n > mBuf.length) mBuf = java.util.Arrays.copyOf(mBuf, Math.max(n, mBuf.length * 2)); }
    private int put(int n) { int at = mPos; grow(at + n); mPos = at + n; if (mPos > mSize) mSize = mPos; return at; }
    private int take(int n) { int at = mPos; if (at + n > mSize) { mPos = mSize; return -1; } mPos = at + n; return at; }
    private static int pad(int n) { return (n + 3) & ~3; }
    /*
     * marshall() and unmarshall(): the parcel's bytes, and with them its table of objects (lists, maps, bundles, Parcelables,
     * CharSequences: whatever writeObj kept), which the bytes only point into. A parcel with objects is marshalled to its
     * bytes and a trailer of 16 bytes -- a mark, a number, the objects' count, a mark -- and the table is kept under that
     * number (MARSHALLED, at most MARSHALLED_KEPT of them, the oldest let go first); unmarshall takes the trailer off,
     * and the parcel has the same objects again. Bytes without objects are as before, with no trailer. The objects went
     * with the parcel that wrote them, and a parcel unmarshalled from its bytes read nulls where they had been: Facebook
     * keeps an activity's Parcelables as their marshalled bytes (com.facebook.base.activity.parcel.OpaqueParcelable,
     * restored by unmarshall and its creator), and Messenger, opening a conversation, read null for the list a photo
     * editor's layers had been written as, "Failed to restore", and ended ("Required value was null", in its composer's
     * camera configuration, 0.1.0.673). The tables kept hold what they name (a bundle, a bitmap written into the parcel) for
     * as long as they are kept: 2048 of them, the last used, which an activity's state saved and restored is well within, so
     * that an app that marshalls all the time keeps no more than that alive on a phone allowed 390 MB.
     *
     * Bytes kept past the process (a file) find no table there, so the objects go with them as well, written out
     * (megler.Flat.objects: a Parcelable as its class's name and what its writeToParcel writes, lists, maps, bundles,
     * strings, Serializables), between the data and a trailer of 24 bytes: a mark, this run's number, the table's number,
     * the objects' count, the length of what they were written as, a mark. Unmarshalled where the run is this one and its
     * table still kept, the objects are the same ones; anywhere else they are made again from what was written (by the
     * classes of the app that unmarshalls), and one that could not be written (a Binder, a descriptor) is null. VK keeps its
     * account's UserId so, in a file, and read null for it once started again. Bytes of the trailer of 16 (marshalled
     * before) still give the table they name, when it is kept.
     */
    private static final int MARSHALL_MARK = 0x8C0FFEE2, MARSHALL_FLAT = 0x8C0FFEE3, MARSHALL_END = 0x726C676D, MARSHALLED_KEPT = 2048;
    private static final int MARSHALL_RUN = new java.util.Random().nextInt();
    private static final java.util.LinkedHashMap<Integer, Object[]> MARSHALLED = new java.util.LinkedHashMap<Integer, Object[]>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Object[]> e) { return size() > MARSHALLED_KEPT; }
    };
    private static int sMarshalls = (int) System.nanoTime();
    private static int word(byte[] b, int at) { return (b[at] & 255) | (b[at + 1] & 255) << 8 | (b[at + 2] & 255) << 16 | (b[at + 3] & 255) << 24; }
    private static void putWord(byte[] b, int at, int v) { b[at] = (byte) v; b[at + 1] = (byte) (v >> 8); b[at + 2] = (byte) (v >> 16); b[at + 3] = (byte) (v >> 24); }
    public byte[] marshall() {
        if (mObjects.isEmpty()) return java.util.Arrays.copyOf(mBuf, mSize);
        Object[] objects = mObjects.toArray();
        int key;
        synchronized (MARSHALLED) {
            key = ++sMarshalls;
            MARSHALLED.put(key, objects);
        }
        byte[] flat = megler.Flat.objects(objects);
        int at = mSize + flat.length;
        byte[] out = java.util.Arrays.copyOf(mBuf, at + 24);
        System.arraycopy(flat, 0, out, mSize, flat.length);
        putWord(out, at, MARSHALL_FLAT);
        putWord(out, at + 4, MARSHALL_RUN);
        putWord(out, at + 8, key);
        putWord(out, at + 12, objects.length);
        putWord(out, at + 16, flat.length);
        putWord(out, at + 20, MARSHALL_END);
        return out;
    }
    public void marshall(java.nio.ByteBuffer b) { b.put(marshall()); }
    public void unmarshall(byte[] d, int off, int len) { grow(len); System.arraycopy(d, off, mBuf, 0, len); mSize = len; mPos = 0; unmarshalled(); }
    public void unmarshall(java.nio.ByteBuffer b) { int len = b.remaining(); grow(len); b.get(mBuf, 0, len); mSize = len; mPos = 0; unmarshalled(); }
    /* The table of the bytes just unmarshalled: what their trailer names, the trailer taken off; none without one. */
    private void unmarshalled() {
        mObjects.clear();
        if (mSize < 16 || word(mBuf, mSize - 4) != MARSHALL_END) return;
        if (mSize >= 24 && word(mBuf, mSize - 24) == MARSHALL_FLAT) {
            int run = word(mBuf, mSize - 20), key = word(mBuf, mSize - 16), n = word(mBuf, mSize - 12), length = word(mBuf, mSize - 8);
            int data = mSize - 24 - length;
            if (length >= 0 && data >= 0 && n >= 0) {
                Object[] objects = null;
                if (run == MARSHALL_RUN) synchronized (MARSHALLED) { objects = MARSHALLED.get(key); }
                if (objects == null || objects.length != n) objects = megler.Flat.objects(mBuf, data, length, dalvik.system.VMStack.getClosestUserClassLoader());
                mSize = data;
                if (objects != null && objects.length == n) mObjects.addAll(java.util.Arrays.asList(objects));
                return;
            }
        }
        if (word(mBuf, mSize - 16) != MARSHALL_MARK) return;
        int key = word(mBuf, mSize - 12), n = word(mBuf, mSize - 8);
        mSize -= 16;
        Object[] objects;
        synchronized (MARSHALLED) { objects = MARSHALLED.get(key); }
        if (objects != null && objects.length == n) mObjects.addAll(java.util.Arrays.asList(objects));
    }
    /*
     * For megler.Flat, which writes an Intent's Parcelables for another app -- another process, where this one's table is
     * not: the bytes written so far, the table they point into, and a parcel made of both again, to read from its start.
     * Total Commander hands its Wi-Fi plug-in the files to send as a list of Uris among the Intent's extras.
     */
    public byte[] meglerBytes() { return java.util.Arrays.copyOf(mBuf, mSize); }
    public Object[] meglerObjects() { return mObjects.toArray(); }
    public void meglerRestore(byte[] bytes, Object[] objects) { meglerRestore(bytes, objects, null, null); }
    /** With the descriptors made for the objects (megler.Flat, over a live channel), which are this parcel's until they are read, and the channel. */
    public void meglerRestore(byte[] bytes, Object[] objects, java.util.IdentityHashMap<Object, List<ParcelFileDescriptor>> made, megler.Flat.Live live) {
        mLive = live;
        grow(bytes.length); System.arraycopy(bytes, 0, mBuf, 0, bytes.length); mSize = bytes.length; mPos = 0;
        mObjects.clear();
        if (objects != null) mObjects.addAll(java.util.Arrays.asList(objects));
        mOwned = made;
    }
    /* The channel to another process this came by: what in it names the process that wrote it means another here (AttributionSource). */
    private megler.Flat.Live mLive;
    public megler.Flat.Live meglerLive() { return mLive; }
    public void appendFrom(Parcel p, int off, int len) {
        if (mLive == null) mLive = p.mLive;
        int at = put(len); System.arraycopy(p.mBuf, off, mBuf, at, len);
        if (p.mObjects.isEmpty()) return;
        /* The range names its objects by their numbers in p's table: that comes with it, and the numbers move by what was here before. The descriptors p
           keeps for its reader are duplicated, as Android's are: p closes its own. */
        final int base = mObjects.size(), count = p.mObjects.size();
        for (Object o : p.mObjects.toArray()) {
            if (p.mOwned != null && p.mOwned.containsKey(o)) {
                if (o instanceof java.io.FileDescriptor) {
                    final java.io.FileDescriptor copy = ParcelFileDescriptor.meglerDuplicate((java.io.FileDescriptor) o);
                    if (copy != null) keep(copy, ParcelFileDescriptor.meglerAdopt(copy));
                    o = copy;
                } else {
                    final List<ParcelFileDescriptor> made = new ArrayList<>(1);
                    o = ownDescriptors(o, 0, made, false);
                    own(o, made);
                }
            }
            mObjects.add(o);
        }
        if (base != 0) for (int i = at; i + 8 <= at + len; i += 4) {
            final int k = word(mBuf, i + 4);
            if (word(mBuf, i) != OBJECT || k < 0 || k >= count) continue;
            putWord(mBuf, i + 4, k + base);
            i += 4;
        }
    }
    public boolean hasFileDescriptors() { for (Object o : mObjects) if (o instanceof java.io.FileDescriptor || hasFileDescriptors(o)) return true; return false; }
    public boolean hasFileDescriptors(int off, int len) { return hasFileDescriptors(); }
    /** Whether a value of a bundle's or a parcel's has a descriptor in it: what says so itself (describeContents), and what is in arrays, lists and maps. */
    public static boolean hasFileDescriptors(Object value) {
        if (value instanceof Parcel) return ((Parcel) value).hasFileDescriptors();
        if (value instanceof Parcelable) return (((Parcelable) value).describeContents() & Parcelable.CONTENTS_FILE_DESCRIPTOR) != 0;
        if (value instanceof android.util.SparseArray) {
            final android.util.SparseArray<?> all = (android.util.SparseArray<?>) value;
            for (int i = 0; i < all.size(); i++) if (hasFileDescriptors(all.valueAt(i))) return true;
        } else if (value instanceof Object[]) {
            for (Object v : (Object[]) value) if (hasFileDescriptors(v)) return true;
        } else if (value instanceof java.util.List) {
            for (Object v : (java.util.List<?>) value) if (hasFileDescriptors(v)) return true;
        } else if (value instanceof java.util.Map) {
            for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) value).entrySet()) if (hasFileDescriptors(e.getKey()) || hasFileDescriptors(e.getValue())) return true;
        }
        return false;
    }

    // ---- primitives
    public void writeInt(int v) { int a = put(4); mBuf[a] = (byte) v; mBuf[a + 1] = (byte) (v >> 8); mBuf[a + 2] = (byte) (v >> 16); mBuf[a + 3] = (byte) (v >> 24); }
    public int readInt() { int a = take(4); return a < 0 ? 0 : (mBuf[a] & 255) | (mBuf[a + 1] & 255) << 8 | (mBuf[a + 2] & 255) << 16 | (mBuf[a + 3] & 255) << 24; }
    public void writeLong(long v) { writeInt((int) v); writeInt((int) (v >>> 32)); }
    public long readLong() { long lo = readInt() & 0xffffffffL, hi = readInt(); return hi << 32 | lo; }
    public void writeFloat(float v) { writeInt(Float.floatToRawIntBits(v)); }
    public float readFloat() { return Float.intBitsToFloat(readInt()); }
    public void writeDouble(double v) { writeLong(Double.doubleToRawLongBits(v)); }
    public double readDouble() { return Double.longBitsToDouble(readLong()); }
    public void writeByte(byte v) { writeInt(v); }
    public byte readByte() { return (byte) readInt(); }
    public void writeBoolean(boolean v) { writeInt(v ? 1 : 0); }
    public boolean readBoolean() { return readInt() != 0; }

    // ---- strings
    public void writeString(String s) { writeString16(s); }
    public String readString() { return readString16(); }
    public void writeString16(String s) {
        if (s == null) { writeInt(-1); return; }
        int n = s.length(); writeInt(n);
        int a = put(pad((n + 1) * 2));
        for (int i = 0; i < n; i++) { char c = s.charAt(i); mBuf[a + 2 * i] = (byte) c; mBuf[a + 2 * i + 1] = (byte) (c >> 8); }
        for (int i = a + 2 * n; i < a + pad((n + 1) * 2); i++) mBuf[i] = 0;
    }
    public String readString16() {
        int n = readInt();
        if (n < 0 || n > (mSize - mPos) / 2) return null;
        int a = take(pad((n + 1) * 2)); if (a < 0) return null;
        char[] c = new char[n];
        for (int i = 0; i < n; i++) c[i] = (char) ((mBuf[a + 2 * i] & 255) | (mBuf[a + 2 * i + 1] & 255) << 8);
        return new String(c);
    }
    public void writeString8(String s) {
        if (s == null) { writeInt(-1); return; }
        byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        writeInt(b.length); int a = put(pad(b.length + 1)); System.arraycopy(b, 0, mBuf, a, b.length);
        for (int i = a + b.length; i < a + pad(b.length + 1); i++) mBuf[i] = 0;
    }
    public String readString8() {
        int n = readInt(); if (n < 0 || n > mSize - mPos) return null;
        int a = take(pad(n + 1)); if (a < 0) return null;
        return new String(mBuf, a, n, java.nio.charset.StandardCharsets.UTF_8);
    }
    public void writeStringNoHelper(String s) { writeString16(s); } public String readStringNoHelper() { return readString16(); }
    public void writeString8NoHelper(String s) { writeString8(s); } public String readString8NoHelper() { return readString8(); }
    public void writeString16NoHelper(String s) { writeString16(s); } public String readString16NoHelper() { return readString16(); }
    /* (As Android lays a text out: its letters, and of its spans those that a parcel carries. In bytes of a version of before it is an object.) */
    public void writeCharSequence(CharSequence v) { android.text.TextUtils.writeToParcel(v, this, 0); }
    public boolean meglerObjectNext() { return objectNext(); }
    public CharSequence readCharSequence() { return objectNext() ? (CharSequence) readObj() : android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(this); }
    public void writeCharSequenceArray(CharSequence[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (CharSequence c : v) writeCharSequence(c); }
    public CharSequence[] readCharSequenceArray() { int n = readInt(); if (n < 0) return null; CharSequence[] r = new CharSequence[n]; for (int i = 0; i < n; i++) r[i] = readCharSequence(); return r; }
    public void writeCharSequenceList(ArrayList<CharSequence> v) { if (v == null) { writeInt(-1); return; } writeInt(v.size()); for (CharSequence c : v) writeCharSequence(c); }
    public ArrayList<CharSequence> readCharSequenceList() { int n = readInt(); if (n < 0) return null; ArrayList<CharSequence> r = new ArrayList<>(n); for (int i = 0; i < n; i++) r.add(readCharSequence()); return r; }

    // ---- arrays
    public void writeByteArray(byte[] v) { writeByteArray(v, 0, v == null ? 0 : v.length); }
    public void writeByteArray(byte[] v, int off, int len) {
        if (v == null) { writeInt(-1); return; }
        if (off < 0 || len < 0 || off + len > v.length) throw new ArrayIndexOutOfBoundsException();
        writeInt(len); int a = put(pad(len)); System.arraycopy(v, off, mBuf, a, len);
        for (int i = a + len; i < a + pad(len); i++) mBuf[i] = 0;
    }
    public byte[] createByteArray() { int n = readInt(); if (n < 0 || n > mSize - mPos) return null; int a = take(pad(n)); if (a < 0) return null; return java.util.Arrays.copyOfRange(mBuf, a, a + n); }
    public void readByteArray(byte[] out) { byte[] b = createByteArray(); if (b == null || b.length != out.length) throw new RuntimeException("bad array lengths"); System.arraycopy(b, 0, out, 0, b.length); }
    public void writeBlob(byte[] b) { writeByteArray(b); } public void writeBlob(byte[] b, int off, int len) { writeByteArray(b, off, len); } public byte[] readBlob() { return createByteArray(); }
    public void writeIntArray(int[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (int x : v) writeInt(x); }
    public int[] createIntArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; int[] r = new int[n]; for (int i = 0; i < n; i++) r[i] = readInt(); return r; }
    public void readIntArray(int[] o) { int[] v = createIntArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeLongArray(long[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (long x : v) writeLong(x); }
    public long[] createLongArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 8) return null; long[] r = new long[n]; for (int i = 0; i < n; i++) r[i] = readLong(); return r; }
    public void readLongArray(long[] o) { long[] v = createLongArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeFloatArray(float[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (float x : v) writeFloat(x); }
    public float[] createFloatArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; float[] r = new float[n]; for (int i = 0; i < n; i++) r[i] = readFloat(); return r; }
    public void readFloatArray(float[] o) { float[] v = createFloatArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeDoubleArray(double[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (double x : v) writeDouble(x); }
    public double[] createDoubleArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 8) return null; double[] r = new double[n]; for (int i = 0; i < n; i++) r[i] = readDouble(); return r; }
    public void readDoubleArray(double[] o) { double[] v = createDoubleArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeBooleanArray(boolean[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (boolean x : v) writeInt(x ? 1 : 0); }
    public boolean[] createBooleanArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; boolean[] r = new boolean[n]; for (int i = 0; i < n; i++) r[i] = readInt() != 0; return r; }
    public void readBooleanArray(boolean[] o) { boolean[] v = createBooleanArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeCharArray(char[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (char x : v) writeInt(x); }
    public char[] createCharArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; char[] r = new char[n]; for (int i = 0; i < n; i++) r[i] = (char) readInt(); return r; }
    public void readCharArray(char[] o) { char[] v = createCharArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeShortArray(short[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (short x : v) writeInt(x); }
    public short[] createShortArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; short[] r = new short[n]; for (int i = 0; i < n; i++) r[i] = (short) readInt(); return r; }
    public void readShortArray(short[] o) { short[] v = createShortArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeStringArray(String[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (String s : v) writeString(s); }
    public String[] createStringArray() { int n = readInt(); if (n < 0 || n > dataAvail() / 4) return null; String[] r = new String[n]; for (int i = 0; i < n; i++) r[i] = readString(); return r; }
    public String[] readStringArray() { return createStringArray(); }
    public void readStringArray(String[] o) { String[] v = createStringArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeString8Array(String[] v) { if (v == null) { writeInt(-1); return; } writeInt(v.length); for (String s : v) writeString8(s); }
    public String[] createString8Array() { int n = readInt(); if (n < 0) return null; String[] r = new String[n]; for (int i = 0; i < n; i++) r[i] = readString8(); return r; }
    public void readString8Array(String[] o) { String[] v = createString8Array(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeString16Array(String[] v) { writeStringArray(v); } public String[] createString16Array() { return createStringArray(); } public void readString16Array(String[] o) { readStringArray(o); }
    public void writeStringList(List<String> v) { if (v == null) { writeInt(-1); return; } writeInt(v.size()); for (String s : v) writeString(s); }
    public ArrayList<String> createStringArrayList() { int n = readInt(); if (n < 0) return null; ArrayList<String> r = new ArrayList<>(n); for (int i = 0; i < n; i++) r.add(readString()); return r; }
    public void readStringList(List<String> o) { ArrayList<String> v = createStringArrayList(); o.clear(); if (v != null) o.addAll(v); }
    public void writeSize(android.util.Size s) { writeInt(s.getWidth()); writeInt(s.getHeight()); }
    public android.util.Size readSize() { int w = readInt(); return new android.util.Size(w, readInt()); }
    public void writeSizeF(android.util.SizeF s) { writeFloat(s.getWidth()); writeFloat(s.getHeight()); }
    public android.util.SizeF readSizeF() { float w = readFloat(); return new android.util.SizeF(w, readFloat()); }
    public void writeSparseIntArray(android.util.SparseIntArray v) { if (v == null) { writeInt(-1); return; } writeInt(v.size()); for (int i = 0; i < v.size(); i++) { writeInt(v.keyAt(i)); writeInt(v.valueAt(i)); } }
    public android.util.SparseIntArray readSparseIntArray() { int n = readInt(); if (n < 0) return null; android.util.SparseIntArray r = new android.util.SparseIntArray(n); for (int i = 0; i < n; i++) { int k = readInt(); r.put(k, readInt()); } return r; }

    // ---- objects: an index into this parcel's table (-1 for null)
    /** The word before an index into the table: no count, size or flag Android writes there is this (negative, not -1). */
    private static final int OBJECT = 0x8C0FFEE1;
    private void writeObj(Object o) { writeInt(OBJECT); if (o == null) { writeInt(-1); return; } mObjects.add(o); writeInt(mObjects.size() - 1); }
    private Object readObj() {
        if (readInt() != OBJECT) return null;
        int i = readInt();
        Object o = i >= 0 && i < mObjects.size() ? mObjects.get(i) : null;
        if (o == null) return null;
        o = taken(o);
        if (o instanceof ParcelFileDescriptor && !mForReader && !mMoves) ((ParcelFileDescriptor) o).meglerForReader = false;
        return o;
    }
    /** Whether what comes next is a reference into the table (else it is written out in place, as Android lays it out). */
    private boolean objectNext() {
        int a = mPos;
        if (a + 4 > mSize) return false;
        return ((mBuf[a] & 255) | (mBuf[a + 1] & 255) << 8 | (mBuf[a + 2] & 255) << 16 | (mBuf[a + 3] & 255) << 24) == OBJECT;
    }
    public void writeBundle(Bundle b) {
        if (b == null) { writeObj(null); return; }
        List<ParcelFileDescriptor> made = new ArrayList<>(0);
        Bundle copy = withOwnDescriptors(b, made, mMoves);
        writeObj(copy);
        own(copy, made);
    }

    /*
     * The bundle as a transaction delivers it: its descriptors -- ParcelFileDescriptors in it, or in the Parcelables, arrays and
     * lists it holds -- duplicates the copy owns, as the kernel's binder gives the receiver descriptors of its own. Here a
     * transaction hands the bundle over in place, and its Parcelables were the sender's objects: Chromium's browser gives its
     * renderer the Mojo channel's socket in a FileDescriptorInfo of the Bundle of setupConnection and closes its own copy once
     * the renderer has answered (IParentProcess, called back within that same call here), and the renderer's descriptor was
     * that one: the browser's end of the channel saw it closed, took the renderer for dead and stopped it ("crash detected",
     * the WebView's renderer in a process of its own). A value with no descriptor in it stays itself.
     */
    private static Bundle withOwnDescriptors(Bundle b, List<ParcelFileDescriptor> made, boolean moves) {
        Bundle copy = new Bundle(b);
        for (String k : b.keySet()) {
            Object v = b.get(k), d = ownDescriptors(v, 0, made, moves);
            if (d == v) continue;
            if (d instanceof Bundle) copy.putBundle(k, (Bundle) d);
            else if (d instanceof Parcelable) copy.putParcelable(k, (Parcelable) d);
            else if (d instanceof Parcelable[]) copy.putParcelableArray(k, (Parcelable[]) d);
            else if (d instanceof ArrayList) copy.putParcelableArrayList(k, (ArrayList<Parcelable>) d);
        }
        return copy;
    }

    /* `v` with duplicates of the descriptors in it (each added to `made`), or `v` itself when it holds none (or cannot be made
       again). `moves`: for a parcel that makes an object over (mMoves): those marked for its reader are taken as they are. */
    private static Object ownDescriptors(Object v, int depth, List<ParcelFileDescriptor> made, boolean moves) {
        if (v == null || depth > 4) return v;
        try {
            if (v instanceof ParcelFileDescriptor) {
                ParcelFileDescriptor f = (ParcelFileDescriptor) v, d = moves && f.meglerForReader ? f : f.dup();
                d.meglerForReader = true;
                made.add(d);
                return d;
            }
            if (v instanceof java.io.FileDescriptor) {
                ParcelFileDescriptor d = ParcelFileDescriptor.dup((java.io.FileDescriptor) v);
                d.meglerForReader = true;
                made.add(d);
                return d;
            }
            if (v instanceof Bundle) {
                Bundle b = (Bundle) v, c = withOwnDescriptors(b, made, moves);
                return c.keySet().stream().anyMatch(k -> c.get(k) != b.get(k)) ? c : v;
            }
            if (v instanceof Object[] && !(v instanceof String[])) {
                Object[] a = (Object[]) v, c = null;
                for (int i = 0; i < a.length; i++) {
                    Object d = ownDescriptors(a[i], depth + 1, made, moves);
                    if (d != a[i]) { if (c == null) c = a.clone(); c[i] = d; }
                }
                return c != null ? c : v;
            }
            if (v instanceof Map) {
                Map<Object, Object> c = null;
                for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                    Object d = ownDescriptors(e.getValue(), depth + 1, made, moves);
                    if (d == e.getValue()) continue;
                    if (c == null) c = v instanceof android.util.ArrayMap ? new android.util.ArrayMap<>((Map) v) : new java.util.HashMap<>((Map) v);
                    c.put(e.getKey(), d);
                }
                return c != null ? c : v;
            }
            if (v instanceof List) {
                List<?> a = (List<?>) v;
                ArrayList<Object> c = null;
                for (int i = 0; i < a.size(); i++) {
                    Object d = ownDescriptors(a.get(i), depth + 1, made, moves);
                    if (d != a.get(i)) { if (c == null) c = new ArrayList<>(a); c.set(i, d); }
                }
                return c != null ? c : v;
            }
            if (v instanceof android.content.Intent) {   // (which goes into a parcel as itself)
                Bundle all = ((android.content.Intent) v).getExtras();
                if (all == null || !all.hasFileDescriptors()) return v;
                return new android.content.Intent((android.content.Intent) v).replaceExtras(withOwnDescriptors(all, made, moves));
            }
            if (v instanceof Parcelable) {
                // Written out through its own writeToParcel; made again through its creator only when a descriptor was in it.
                Parcel q = obtain();
                q.mMadeOf = v;
                q.mForReader = true;
                q.mMoves = moves;
                boolean again = false;
                try {
                    ((Parcelable) v).writeToParcel(q, 0);
                    boolean any = false;
                    for (int i = 0; i < q.mObjects.size(); i++) {
                        Object o = q.mObjects.get(i);
                        if (o == v) continue;   // (one that writes itself, megler.Parcels)
                        List<ParcelFileDescriptor> its = q.mOwned == null ? null : q.mOwned.get(o);
                        if (its != null) { made.addAll(its); any = true; continue; }   // (a duplicate of q's own making already)
                        Object d = ownDescriptors(o, depth + 1, made, moves);
                        if (d != o) { q.mObjects.set(i, d); any = true; }
                    }
                    if (!any) return v;
                    Parcelable.Creator<?> c = creator(v.getClass().getName(), v.getClass().getClassLoader());
                    if (c == null) return v;
                    q.setDataPosition(0);
                    Object made2 = c.createFromParcel(q);
                    again = made2 != null;
                    return again ? made2 : v;
                } finally {
                    if (moves && !again) {   // (`v` stays, with its own, which nothing made of them meanwhile may close)
                        if (q.mMadeAgain != null) for (ParcelFileDescriptor d : q.mMadeAgain) d.meglerTake();
                        for (ParcelFileDescriptor d : made) d.meglerKeeps = false;
                        q.mOwned = null;
                    }
                    q.recycle();   // (and what its creator did not read is closed)
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("Megler", "parcel: the descriptors of a " + v.getClass().getName() + " are handed over as they are (" + t + ")");
        }
        return v;
    }
    /** (One of no length where nothing is left to read, as Android reads its length as 0.) */
    public Bundle readBundle() { return dataAvail() == 0 ? new Bundle() : (Bundle) readObj(); }
    public Bundle readBundle(ClassLoader l) { Bundle b = readBundle(); if (b != null && l != null) b.setClassLoader(l); return b; }
    public void writePersistableBundle(PersistableBundle b) { writeObj(b); }
    public PersistableBundle readPersistableBundle() { return (PersistableBundle) readObj(); }
    public PersistableBundle readPersistableBundle(ClassLoader l) { return readPersistableBundle(); }
    public void writeParcelable(Parcelable p, int flags) { writeObj(ownDescriptor(p)); }
    /** Megler: the object as it is, to be made over for a reader of another class scope (megler.Processes). */
    public void meglerWriteItself(Parcelable p) { writeObj(p); }
    /* What is written as an object, with duplicates of the descriptors in it, the parcel's until it is read, as those in a Bundle are (withOwnDescriptors). */
    private Object mMadeOf;
    private <T> T ownDescriptor(T v) {
        try {
            if (v == null || v == mMadeOf || !hasFileDescriptors((Object) v)) return v;
        } catch (RuntimeException e) {   // (an app's own describeContents)
            return v;
        }
        List<ParcelFileDescriptor> made = new ArrayList<>(1);
        Object copy = ownDescriptors(v, 0, made, mMoves);
        own(copy, made);
        return (T) copy;
    }
    public <T extends Parcelable> T readParcelable(ClassLoader l) { return (T) (objectNext() ? adapt(readObj(), l) : readWrittenParcelable(l)); }
    public <T> T readParcelable(ClassLoader l, Class<T> c) { return (T) (objectNext() ? adapt(readObj(), l) : readWrittenParcelable(l)); }
    public Parcelable.Creator<?> readParcelableCreator(ClassLoader l) { return null; }
    public <T> Parcelable.Creator<T> readParcelableCreator(ClassLoader l, Class<T> c) { return null; }
    public void writeParcelableCreator(Parcelable p) { writeString(p == null ? null : p.getClass().getName()); }
    public <T extends Parcelable> void writeTypedObject(T v, int flags) {
        writeInt(v != null ? 1 : 0);
        if (v != null) v.writeToParcel(this, flags);
    }
    public <T> T readTypedObject(Parcelable.Creator<T> c) {
        if (objectNext()) return (T) adapt(readObj(), c);
        return readInt() != 0 ? c.createFromParcel(this) : null;
    }
    public <T extends Parcelable> void writeTypedList(List<T> v) { writeObj(v == null ? null : ownDescriptor(new ArrayList<>(v))); }
    public <T extends Parcelable> void writeTypedList(List<T> v, int flags) { writeTypedList(v); }
    public <T> ArrayList<T> createTypedArrayList(Parcelable.Creator<T> c) {
        if (!objectNext()) return writtenList(c);
        List<T> v = (List<T>) readObj();
        return v == null ? null : (ArrayList<T>) adaptAll(v, c);
    }
    public <T> void readTypedList(List<T> o, Parcelable.Creator<T> c) {
        List<T> v = objectNext() ? (List<T>) readObj() : writtenList(c);
        o.clear();
        if (v != null) o.addAll((List<T>) adaptAll(v, c));
    }
    public <T extends Parcelable> void writeTypedArray(T[] v, int flags) { writeObj(ownDescriptor(v)); }
    public <T> T[] createTypedArray(Parcelable.Creator<T> c) {
        if (!objectNext()) return writtenArray(c);
        return (T[]) adaptArray((Object[]) readObj(), c);
    }
    public <T> void readTypedArray(T[] o, Parcelable.Creator<T> c) {
        T[] v = objectNext() ? (T[]) adaptArray((Object[]) readObj(), c) : writtenArray(c);
        if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length));
    }
    public void writeParcelableArray(Parcelable[] v, int flags) { writeObj(ownDescriptor(v)); }
    public <T> T[] readParcelableArray(ClassLoader l, Class<T> c) {
        Object[] a = adaptArray((Object[]) readObj(), l);
        // (One of another process's is a Parcelable[]: the class asked for makes the array.)
        return (T[]) (a == null || c == null || c.isAssignableFrom(a.getClass().getComponentType()) ? a : java.util.Arrays.copyOf(a, a.length, ((T[]) java.lang.reflect.Array.newInstance(c, 0)).getClass()));
    }
    public Parcelable[] readParcelableArray(ClassLoader l) { return (Parcelable[]) adaptArray((Object[]) readObj(), l); }
    public void writeParcelableList(List<? extends Parcelable> v, int flags) { writeObj(v == null ? null : ownDescriptor(new ArrayList<>(v))); }
    public <T extends Parcelable> List<T> readParcelableList(List<T> o, ClassLoader l) { List<T> v = (List<T>) readObj(); o.clear(); if (v != null) for (T t : v) o.add((T) adapt(t, l)); return o; }
    public List readParcelableList(List o, ClassLoader l, Class c) { return readParcelableList(o, l); }
    public void writeSerializable(java.io.Serializable s) { writeObj(s); }
    public java.io.Serializable readSerializable() { return (java.io.Serializable) adaptSerializable(readObj(), dalvik.system.VMStack.getClosestUserClassLoader()); }
    public Object readSerializable(ClassLoader l, Class c) { return adaptSerializable(readObj(), l != null ? l : dalvik.system.VMStack.getClosestUserClassLoader()); }
    public void writeValue(Object v) { writeObj(ownDescriptor(v)); } public void writeValue(int type, Object v) { writeValue(v); }
    public Object readValue(ClassLoader l) { Object v = readObj(); return v instanceof Parcelable[] ? adaptArray((Object[]) v, l) : adapt(v, l); }
    public void writeMap(Map v) { writeObj(v == null ? null : ownDescriptor(new java.util.HashMap(v))); }
    public void readMap(Map o, ClassLoader l) { Map v = (Map) readObj(); if (v != null) o.putAll(v); }
    public void readMap(Map o, ClassLoader l, Class k, Class v) { readMap(o, l); }
    public java.util.HashMap readHashMap(ClassLoader l) { Map v = (Map) readObj(); return v == null ? null : new java.util.HashMap(v); }
    public java.util.HashMap readHashMap(ClassLoader l, Class k, Class v) { return readHashMap(l); }
    public void writeList(List v) { writeObj(v == null ? null : ownDescriptor(new ArrayList(v))); }
    public void readList(List o, ClassLoader l) { List v = (List) readObj(); if (v != null) o.addAll(v); }
    public void readList(List o, ClassLoader l, Class c) { readList(o, l); }
    public ArrayList readArrayList(ClassLoader l) { List v = (List) readObj(); if (v == null) return null; ArrayList out = new ArrayList(v.size()); for (Object o : v) out.add(adapt(o, l)); return out; }
    public ArrayList readArrayList(ClassLoader l, Class c) { return readArrayList(l); }
    public void writeArray(Object[] v) { writeObj(ownDescriptor(v)); } public Object[] readArray(ClassLoader l) { return (Object[]) readObj(); } public Object[] readArray(ClassLoader l, Class c) { return readArray(l); }
    /* (A copy: what the sender does with its map afterwards is not in the parcel.) */
    public void writeArrayMap(android.util.ArrayMap v) { writeObj(v == null ? null : ownDescriptor(new android.util.ArrayMap(v))); }
    public void readArrayMap(android.util.ArrayMap o, ClassLoader l) { readArrayMap(o, (ClassLoaderProvider) null); }
    public void readArrayMap(android.util.ArrayMap o, ClassLoaderProvider p) { Map v = (Map) readObj(); if (v != null) o.putAll(v); }
    public void writeArraySet(android.util.ArraySet v) { writeObj(v); } public android.util.ArraySet readArraySet(ClassLoader l) { return (android.util.ArraySet) readObj(); }
    public void writeTypedArrayMap(android.util.ArrayMap v, int f) { writeObj(v); } public android.util.ArrayMap createTypedArrayMap(Parcelable.Creator c) { return (android.util.ArrayMap) readObj(); }
    public void writeTypedSparseArray(android.util.SparseArray v, int f) { writeObj(v); } public android.util.SparseArray createTypedSparseArray(Parcelable.Creator c) { return (android.util.SparseArray) readObj(); }
    public void writeSparseArray(android.util.SparseArray v) { writeObj(v); } public android.util.SparseArray readSparseArray(ClassLoader l) { return (android.util.SparseArray) readObj(); }
    public android.util.SparseArray readSparseArray(ClassLoader l, Class c) { return readSparseArray(l); }
    public void writeSparseBooleanArray(android.util.SparseBooleanArray v) { writeObj(v); } public android.util.SparseBooleanArray readSparseBooleanArray() { return (android.util.SparseBooleanArray) readObj(); }
    public void writeStrongBinder(IBinder b) { writeObj(b); } public IBinder readStrongBinder() { return (IBinder) readObj(); }
    public void writeStrongInterface(IInterface i) { writeStrongBinder(i == null ? null : i.asBinder()); }
    public void writeBinderArray(IBinder[] v) { writeObj(v); } public IBinder[] createBinderArray() { return (IBinder[]) readObj(); } public void readBinderArray(IBinder[] o) { IBinder[] v = createBinderArray(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeBinderList(List v) { writeObj(v == null ? null : new ArrayList(v)); } public ArrayList createBinderArrayList() { List v = (List) readObj(); return v == null ? null : new ArrayList(v); } public void readBinderList(List o) { List v = (List) readObj(); o.clear(); if (v != null) o.addAll(v); }
    public void writeInterfaceArray(IInterface[] v) { writeObj(v); } public IInterface[] createInterfaceArray(java.util.function.IntFunction f, java.util.function.Function g) { return (IInterface[]) readObj(); } public void readInterfaceArray(IInterface[] o, java.util.function.Function g) { IInterface[] v = (IInterface[]) readObj(); if (v != null) System.arraycopy(v, 0, o, 0, Math.min(v.length, o.length)); }
    public void writeInterfaceList(List v) { writeObj(v == null ? null : new ArrayList(v)); } public ArrayList createInterfaceArrayList(java.util.function.Function f) { List v = (List) readObj(); return v == null ? null : new ArrayList(v); } public void readInterfaceList(List o, java.util.function.Function f) { List v = (List) readObj(); o.clear(); if (v != null) o.addAll(v); }
    /* (A duplicate, as Android's: the writer may close its own at once.) */
    public void writeFileDescriptor(java.io.FileDescriptor fd) { writeRawFileDescriptor(fd); }
    public ParcelFileDescriptor readFileDescriptor() {
        final Object o = readObj();
        return o instanceof java.io.FileDescriptor ? ParcelFileDescriptor.meglerRead(this, (java.io.FileDescriptor) o, null) : o instanceof ParcelFileDescriptor ? (ParcelFileDescriptor) o : null;
    }
    public void writeRawFileDescriptor(java.io.FileDescriptor fd) {
        final java.io.FileDescriptor copy = ParcelFileDescriptor.meglerDuplicate(fd);
        writeObj(copy);
        if (copy != null) keep(copy, ParcelFileDescriptor.meglerAdopt(copy));
    }
    /** The descriptor, the caller's to close. */
    public java.io.FileDescriptor readRawFileDescriptor() {
        final Object o = readObj();
        return o instanceof java.io.FileDescriptor ? (java.io.FileDescriptor) o : o instanceof ParcelFileDescriptor ? ((ParcelFileDescriptor) o).meglerTake() : null;
    }
    public Parcelable readCreator(Parcelable.Creator c, ClassLoader l) { return (Parcelable) c.createFromParcel(this); }

    // ---- binder headers and exceptions, as AIDL code writes and reads them
    public void writeInterfaceToken(String t) { writeInt(0); writeInt(-1); writeInt(0x53595354 /* 'SYST' */); writeString(t); }
    public void enforceInterface(String t) { readInt(); readInt(); readInt(); readString(); }
    public void enforceNoDataAvail() {}
    public void writeNoException() { writeInt(0); }
    public static int getExceptionCode(Throwable e) {
        return e instanceof SecurityException ? -1 : e instanceof BadParcelableException ? -2 : e instanceof IllegalArgumentException ? -3 : e instanceof NullPointerException ? -4
            : e instanceof IllegalStateException ? -5 : e instanceof NetworkOnMainThreadException ? -6 : e instanceof UnsupportedOperationException ? -7 : e instanceof ServiceSpecificException ? -8 : 0;
    }
    public void writeException(Exception e) {
        int code = getExceptionCode(e);
        if (code == 0) { if (e instanceof RuntimeException) throw (RuntimeException) e; throw new RuntimeException(e); }
        writeInt(code); writeString(e.getMessage()); writeInt(0);
        if (code == -8) writeInt(((ServiceSpecificException) e).errorCode);
    }
    public void writeStackTrace(Throwable t) { writeInt(0); }
    public int readExceptionCode() { int code = readInt(); if (code == -128 /* EX_HAS_REPLY_HEADER */) { int size = readInt(); if (size != 0) setDataPosition(dataPosition() + size - 4); code = 0; } return code; }
    public void readException() { int code = readExceptionCode(); if (code != 0) readException(code, readString()); }
    public Exception createExceptionOrNull(int code, String msg) {
        switch (code) {
        case -1: return new SecurityException(msg);
        case -2: return new BadParcelableException(msg);
        case -3: return new IllegalArgumentException(msg);
        case -4: return new NullPointerException(msg);
        case -5: return new IllegalStateException(msg);
        case -6: return new NetworkOnMainThreadException();
        case -7: return new UnsupportedOperationException(msg);
        case -8: readInt(); return new ServiceSpecificException(readInt(), msg);
        default: return null;
        }
    }
    public void readException(int code, String msg) {
        readInt();                                                          /* the stack trace header */
        Exception e = createExceptionOrNull(code, msg);
        if (e instanceof RuntimeException) throw (RuntimeException) e;
        throw new RuntimeException("Unknown exception code: " + code + " msg " + msg);
    }
    public static boolean compareData(Parcel a, int ao, Parcel b, int bo, int len) {
        if (ao + len > a.mSize || bo + len > b.mSize) return false;
        for (int i = 0; i < len; i++) if (a.mBuf[ao + i] != b.mBuf[bo + i]) return false;
        return true;
    }
    public int compareData(Parcel o) { return compareData(this, 0, o, 0, Math.max(mSize, o.mSize)) ? 0 : 1; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final int EX_HAS_NOTED_APPOPS_REPLY_HEADER = -127;
    public static final int FLAG_IS_REPLY_FROM_BLOCKING_ALLOWED_OBJECT = 1;
    public static final int FLAG_PROPAGATE_ALLOW_BLOCKING = 2;
    public static android.os.Parcelable.Creator STRING_CREATOR;
    public static long getGlobalAllocCount() { return 0L; }
    public static long getGlobalAllocSize() { return 0L; }
    public static int getValueType(java.lang.Object p0) { return 0; }
    protected static android.os.Parcel obtain(int p0) { return null; }
    protected static android.os.Parcel obtain(long p0) { return null; }
    public static void setStackTraceParceling(boolean p0) {}
    public void addFlags(int p0) {}
    public void adoptClassCookies(android.os.Parcel p0) {}
    public boolean allowSquashing() { return false; }
    public java.util.Map copyClassCookies() { return new java.util.HashMap(); }
    public java.lang.Object createFixedArray(java.lang.Class p0, android.os.Parcelable.Creator p1, int[] p2) { return null; }
    public java.lang.Object createFixedArray(java.lang.Class p0, java.util.function.Function p1, int[] p2) { return null; }
    public java.lang.Object createFixedArray(java.lang.Class p0, int[] p1) { return null; }
    public java.io.FileDescriptor[] createRawFileDescriptorArray() {
        final int n = readInt();
        if (n < 0) return null;
        final java.io.FileDescriptor[] f = new java.io.FileDescriptor[n];
        for (int i = 0; i < n; i++) f[i] = readRawFileDescriptor();
        return f;
    }
    public void destroy() {}
    public java.lang.Object getClassCookie(java.lang.Class p0) { return null; }
    public int getFlags() { return (megler.Fill.get(meglerFill, "Flags") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "Flags") : 0); }
    public long getOpenAshmemSize() { return 0L; }
    public boolean hasBinders() { return false; }
    public boolean hasBinders(int p0, int p1) { return false; }
    public boolean hasClassCookie(java.lang.Class p0) { return false; }
    public boolean hasReadWriteHelper() { return false; }
    public boolean isForRpc() { return false; }
    public void markSensitive() {}
    public boolean maybeWriteSquashed(android.os.Parcelable p0) { return false; }
    public boolean pushAllowFds(boolean p0) { return false; }
    public void putClassCookies(java.util.Map p0) {}
    public int readCallingWorkSourceUid() { return 0; }
    public void readFixedArray(java.lang.Object p0) {}
    public void readFixedArray(java.lang.Object p0, android.os.Parcelable.Creator p1) {}
    public void readFixedArray(java.lang.Object p0, java.util.function.Function p1) {}
    public void readRawFileDescriptorArray(java.io.FileDescriptor[] f) {
        if (readInt() != f.length) throw new RuntimeException("bad array lengths");
        for (int i = 0; i < f.length; i++) f[i] = readRawFileDescriptor();
    }
    public android.os.Parcelable readSquashed(android.os.Parcel.SquashReadHelper p0) { return null; }
    public void removeClassCookie(java.lang.Class p0, java.lang.Object p1) {}
    public boolean replaceCallingWorkSourceUid(int p0) { return false; }
    public void restoreAllowFds(boolean p0) {}
    public void restoreAllowSquashing(boolean p0) {}
    public void setClassCookie(java.lang.Class p0, java.lang.Object p1) {}
    public void setFlags(int p0) { meglerFill = megler.Fill.put(meglerFill, "Flags", Integer.valueOf(p0)); }
    public void setPropagateAllowBlocking() {}
    public void setReadWriteHelper(android.os.Parcel.ReadWriteHelper p0) {}
    public void writeFixedArray(java.lang.Object p0, int p1, int[] p2) {}
    public void writeRawFileDescriptorArray(java.io.FileDescriptor[] f) {
        if (f == null) { writeInt(-1); return; }
        writeInt(f.length);
        for (java.io.FileDescriptor fd : f) writeRawFileDescriptor(fd);
    }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface ClassLoaderProvider {
        java.lang.ClassLoader getClassLoader();
    }
    public static class ReadWriteHelper {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcel.ReadWriteHelper DEFAULT = new ReadWriteHelper();
        public ReadWriteHelper() {}
        public java.lang.String readString16(android.os.Parcel p0) { return null; }
        public java.lang.String readString8(android.os.Parcel p0) { return null; }
        public void writeString16(android.os.Parcel p0, java.lang.String p1) {}
        public void writeString8(android.os.Parcel p0, java.lang.String p1) {}
    }
    public interface SquashReadHelper {
        java.lang.Object readRawParceled(android.os.Parcel p0);
    }
    // ---- end of generated nested classes

    // ---- Android's layout, where a writer wrote items out in place (see the overlay's note at the top)

    private <T> T[] writtenArray(Parcelable.Creator<T> c) {
        int n = readInt();
        if (n < 0) return null;
        T[] out = c.newArray(n);
        for (int i = 0; i < n; i++) out[i] = readTypedObject(c);
        return out;
    }
    private <T> ArrayList<T> writtenList(Parcelable.Creator<T> c) {
        int n = readInt();
        if (n < 0) return null;
        ArrayList<T> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(readTypedObject(c));
        return out;
    }
    /** A Parcelable as Android's writeParcelable lays it out: its class's name, then itself through its CREATOR. */
    private Object readWrittenParcelable(ClassLoader l) {
        String name = readString();
        if (name == null) return null;
        Parcelable.Creator<?> c = creator(name, l != null ? l : Parcel.class.getClassLoader());
        if (c == null) throw new BadParcelableException("ClassNotFoundException when unmarshalling: " + name);
        if (c instanceof Parcelable.ClassLoaderCreator) return ((Parcelable.ClassLoaderCreator<?>) c).createFromParcel(this, l);
        return c.createFromParcel(this);
    }

    // ---- a Parcelable read as the reader's class (see the overlay's note at the top)

    /** The object as the reader's creator makes it: itself when it is of the creator's class already. */
    private static Object adapt(Object o, Parcelable.Creator<?> c) {
        if (!(o instanceof Parcelable) || c == null) return o;
        if (o instanceof megler.Flat.Unread) return ((megler.Flat.Unread) o).by(c);
        Class<?> want = c.newArray(0).getClass().getComponentType();
        if (want == null || want.isInstance(o)) return o;
        Parcel p = obtain();
        p.mMoves = true;
        try {
            ((Parcelable) o).writeToParcel(p, 0);
            p.setDataPosition(0);
            return c.createFromParcel(p);
        } finally { p.recycle(); }
    }
    /** The object as the class loader's class of its name makes it, when that is another class than its own. */
    private static Object adapt(Object o, ClassLoader l) {
        if (o instanceof megler.Flat.Unread) return ((megler.Flat.Unread) o).by(l);
        if (!(o instanceof Parcelable)) return adaptSerializable(o, l);
        if (l == null) return o;
        Class<?> have = o.getClass();
        ClassLoader own = have.getClassLoader();
        if (own == null || own == l) return o;
        Parcelable.Creator<?> c = creator(have.getName(), l);
        return c == null ? o : adapt(o, c);
    }
    /*
     * A Serializable of the app's own classes read where another class scope reads it (one of the app's other processes, a
     * service it hosts): serialized and read back with the reader's classes, as Android's readSerializable does between two
     * processes; as itself where the reader has the same class. QQ Lite's ToServiceMsg reads its MsfCommand (an enum) so in
     * its service's process, and got the main process's: "MsfCommand cannot be cast to MsfCommand" at every message (report
     * #103). Objects of the platform's classes are shared by every scope and come back as themselves.
     */
    private static Object adaptSerializable(Object o, final ClassLoader l) {
        if (!(o instanceof java.io.Serializable) || l == null) return o;
        Class<?> have = o.getClass();
        ClassLoader own = have.getClassLoader();
        if (own == null || own == l) return o;
        try {
            if (Class.forName(have.getName(), false, l) == have) return o;
        } catch (Throwable t) {
            return o;
        }
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) { out.writeObject(o); }
            try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())) {
                @Override protected Class<?> resolveClass(java.io.ObjectStreamClass d) throws java.io.IOException, ClassNotFoundException {
                    try { return Class.forName(d.getName(), false, l); } catch (ClassNotFoundException e) { return super.resolveClass(d); }
                }
            }) {
                return in.readObject();
            }
        } catch (Throwable t) {
            android.util.Log.w("Megler", "parcel: a " + have.getName() + " could not be read as the reader's class (" + t + "): as it is");
            return o;
        }
    }
    private static Parcelable.Creator<?> creator(String name, ClassLoader l) {
        try {
            Class<?> k = Class.forName(name, true, l);
            return (Parcelable.Creator<?>) k.getField("CREATOR").get(null);
        } catch (Throwable t) { return null; }
    }
    private static List<?> adaptAll(List<?> v, Parcelable.Creator<?> c) {
        ArrayList<Object> out = new ArrayList<>(v.size());
        for (Object o : v) out.add(adapt(o, c));
        return out;
    }
    private static Object[] adaptArray(Object[] v, Parcelable.Creator<?> c) {
        if (v == null || c == null) return v;
        Object[] out = c.newArray(v.length);
        if (out.getClass().getComponentType().isAssignableFrom(v.getClass().getComponentType())) return v;
        for (int i = 0; i < v.length; i++) out[i] = adapt(v[i], c);
        return out;
    }
    private static Object[] adaptArray(Object[] v, ClassLoader l) {
        if (v == null || l == null) return v;
        boolean same = true;
        Object[] out = v.clone();
        for (int i = 0; i < v.length; i++) { out[i] = adapt(v[i], l); same &= out[i] == v[i]; }
        if (same) return v;
        // An array of the reader's class, as Android's readParcelableArray(loader, class) makes one; Parcelable[] otherwise.
        Class<?> k = null;
        for (Object o : out) if (o != null) { if (k == null) k = o.getClass(); else if (k != o.getClass()) { k = Parcelable.class; break; } }
        Object[] typed = (Object[]) java.lang.reflect.Array.newInstance(k != null ? k : Parcelable.class, out.length);
        System.arraycopy(out, 0, typed, 0, out.length);
        return typed;
    }
}
