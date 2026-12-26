package android.renderscript;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.util.Log;
import android.view.Surface;

import java.lang.reflect.Array;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Cells in native memory, laid out as Android's CPU driver lays them out: rows a multiple of 16 bytes apart, or as a bitmap
 * has its own where the allocation shares it (USAGE_SHARED, what createFromBitmap makes since Android 4.3). Such a one reads
 * the bitmap again when it has changed since, and what a script writes to it is the bitmap's at once.
 */
public class Allocation extends BaseObj {
    public static final int USAGE_SCRIPT = 0x0001;
    public static final int USAGE_GRAPHICS_TEXTURE = 0x0002;
    public static final int USAGE_GRAPHICS_VERTEX = 0x0004;
    public static final int USAGE_GRAPHICS_CONSTANTS = 0x0008;
    public static final int USAGE_GRAPHICS_RENDER_TARGET = 0x0010;
    public static final int USAGE_IO_INPUT = 0x0020;
    public static final int USAGE_IO_OUTPUT = 0x0040;
    public static final int USAGE_SHARED = 0x0080;

    Type mType;
    Bitmap mBitmap;
    int mUsage;
    MipmapControl mMipmapControl = MipmapControl.MIPMAP_NONE;
    boolean mAutoPadding;
    private OnBufferAvailableListener mBufferNotifier;
    private Surface mSurface;
    private long mTimeStamp = -1;
    /** The cells: their buffer (which keeps the memory), its address, how far apart rows and layers are. */
    private ByteBuffer mMemory;
    long mAt;
    int mStride, mSlice;
    private int mBitmapSeen;

    protected Allocation() { super(); }
    private Allocation(RenderScript rs, Type t, int usage, MipmapControl mips, Bitmap shared) {
        super(rs);
        if ((usage & ~(USAGE_SCRIPT | USAGE_GRAPHICS_TEXTURE | USAGE_GRAPHICS_VERTEX | USAGE_GRAPHICS_CONSTANTS | USAGE_GRAPHICS_RENDER_TARGET
                | USAGE_IO_INPUT | USAGE_IO_OUTPUT | USAGE_SHARED)) != 0) throw new RSIllegalArgumentException("Unknown usage specified.");
        if ((usage & USAGE_IO_INPUT) != 0 && (usage & ~(USAGE_IO_INPUT | USAGE_GRAPHICS_TEXTURE | USAGE_SCRIPT)) != 0)
            throw new RSIllegalArgumentException("Invalid usage combination.");
        mType = t;
        mUsage = usage;
        mMipmapControl = mips;
        mBitmap = shared;
        lay();
    }

    private void lay() {
        final int row = Math.max(mType.mDimX, 1) * mType.mElement.mSize, rows = Math.max(mType.mDimY, 1);
        mStride = mBitmap != null ? row : (row + 15) & ~15;
        mSlice = mStride * rows;
        long size = (long) mSlice * Math.max(mType.mDimZ, 1) * (mType.mDimFaces ? 6 : 1);
        if (mType.mArrays != null) for (int a : mType.mArrays) size *= a;
        if (mType.mDimYuv != 0) size += (long) uvStride() * ((rows + 1) / 2) * (mType.mDimYuv == android.graphics.ImageFormat.YV12 ? 2 : 1);
        if (size <= 0 || size > Integer.MAX_VALUE - 16) throw new RSRuntimeException("Allocation creation failed.");
        mMemory = ByteBuffer.allocateDirect((int) size).order(ByteOrder.nativeOrder());
        mAt = android.graphics.Bitmap.meglerBufferAddress(mMemory);
        if (mAt == 0) throw new RSRuntimeException("Allocation creation failed.");
    }
    /** The rows of the colours of a YUV picture: a V and a U each two cells (NV21), or a plane of each (YV12). */
    int uvStride() { return mType.mDimYuv == android.graphics.ImageFormat.YV12 ? (mStride / 2 + 15) & ~15 : mStride; }
    long vAt() { return mAt + (long) mStride * mType.mDimY; }
    long uAt() { return mType.mDimYuv == android.graphics.ImageFormat.YV12 ? vAt() + (long) uvStride() * ((mType.mDimY + 1) / 2) : vAt() + 1; }

    public Type getType() { return mType; }
    public Element getElement() { return mType.getElement(); }
    public int getUsage() { return mUsage; }
    public MipmapControl getMipmap() { return mMipmapControl; }
    public int getBytesSize() {
        return mType.mDimYuv != 0 ? (int) Math.ceil(mType.getCount() * mType.getElement().getBytesSize() * 1.5) : mType.getCount() * mType.getElement().getBytesSize();
    }
    public long getStride() { return mStride; }
    public ByteBuffer getByteBuffer() {
        if (mType.hasFaces()) throw new RSInvalidStateException("Cubemap is not supported for getByteBuffer().");
        if (mType.getYuv() == android.graphics.ImageFormat.NV21 || mType.getYuv() == android.graphics.ImageFormat.YV12 || mType.getYuv() == android.graphics.ImageFormat.YUV_420_888)
            throw new RSInvalidStateException("YUV format is not supported for getByteBuffer().");
        ByteBuffer b = mMemory.duplicate();
        b.clear();
        return (mUsage & USAGE_IO_INPUT) != 0 ? b.asReadOnlyBuffer() : b;
    }
    public long getTimeStamp() { return mTimeStamp; }
    public void setAutoPadding(boolean useAutoPadding) { mAutoPadding = useAutoPadding; }
    protected void finalize() throws Throwable { super.finalize(); }
    public void destroy() {
        super.destroy();
        mMemory = null;
        mAt = 0;
        mBitmap = null;
    }

    void valid() {
        mRS.validate();
        if (mAt == 0) throw new RSInvalidStateException("using a destroyed object.");
    }

    // ---- with a script

    /** The cells as a script is to read them: the bitmap's of now, where it is one's. */
    void toRead() {
        valid();
        if (mBitmap != null && mBitmap.getGenerationId() != mBitmapSeen) load(mBitmap);
    }
    /** A script has written. */
    void wrote() {
        if (mBitmap != null) store(mBitmap);
    }
    private void load(Bitmap b) {
        mMemory.clear();
        if (mStride == mType.mDimX * mType.mElement.mSize) {
            b.copyPixelsToBuffer(mMemory);
        } else {
            ByteBuffer tight = ByteBuffer.allocateDirect(mType.mDimX * mType.mElement.mSize * mType.mDimY).order(ByteOrder.nativeOrder());
            b.copyPixelsToBuffer(tight);
            megler.Rs.copy(Bitmap.meglerBufferAddress(tight), mType.mDimX * mType.mElement.mSize, mAt, mStride, mType.mDimX * mType.mElement.mSize, mType.mDimY);
            // (Here and below: touched after it, so that what an address alone was handed down of is there until the copying is done.)
            tight.clear();
        }
        mMemory.clear();
        if (b == mBitmap) mBitmapSeen = b.getGenerationId();
    }
    private void store(Bitmap b) {
        final int row = mType.mDimX * mType.mElement.mSize;
        mMemory.clear();
        if (mStride == row) {
            b.copyPixelsFromBuffer(mMemory);
        } else {
            ByteBuffer tight = ByteBuffer.allocateDirect(row * mType.mDimY).order(ByteOrder.nativeOrder());
            megler.Rs.copy(mAt, mStride, Bitmap.meglerBufferAddress(tight), row, row, mType.mDimY);
            b.copyPixelsFromBuffer(tight);
        }
        mMemory.clear();
        if (b == mBitmap) mBitmapSeen = b.getGenerationId();
    }

    // ---- made

    public static Allocation[] createAllocations(RenderScript rs, Type t, int usage, int numAlloc) {
        if (numAlloc <= 0 || numAlloc > 16) throw new RSIllegalArgumentException("Illegal argument for numAlloc: " + numAlloc);
        Allocation[] all = new Allocation[numAlloc];
        for (int i = 0; i < numAlloc; i++) all[i] = createTyped(rs, t, usage);
        return all;
    }
    public static Allocation createTyped(RenderScript rs, Type type, MipmapControl mips, int usage) {
        rs.validate();
        if (type == null || type.mElement == null) throw new RSInvalidStateException("Bad Type");
        return new Allocation(rs, type, usage, mips, null);
    }
    public static Allocation createTyped(RenderScript rs, Type type, int usage) { return createTyped(rs, type, MipmapControl.MIPMAP_NONE, usage); }
    public static Allocation createTyped(RenderScript rs, Type type) { return createTyped(rs, type, MipmapControl.MIPMAP_NONE, USAGE_SCRIPT); }
    public static Allocation createSized(RenderScript rs, Element e, int count, int usage) {
        rs.validate();
        return new Allocation(rs, new Type.Builder(rs, e).setX(count).create(), usage, MipmapControl.MIPMAP_NONE, null);
    }
    public static Allocation createSized(RenderScript rs, Element e, int count) { return createSized(rs, e, count, USAGE_SCRIPT); }

    static Element elementFromBitmap(RenderScript rs, Bitmap b) {
        final Bitmap.Config bc = b.getConfig();
        if (bc == Bitmap.Config.ALPHA_8) return Element.A_8(rs);
        if (bc == Bitmap.Config.ARGB_4444) return Element.RGBA_4444(rs);
        if (bc == Bitmap.Config.ARGB_8888) return Element.RGBA_8888(rs);
        if (bc == Bitmap.Config.RGB_565) return Element.RGB_565(rs);
        throw new RSInvalidStateException("Bad bitmap type: " + bc);
    }
    private static Type typeFromBitmap(RenderScript rs, Bitmap b, MipmapControl mip) {
        return new Type.Builder(rs, elementFromBitmap(rs, b)).setX(b.getWidth()).setY(b.getHeight()).setMipmaps(mip == MipmapControl.MIPMAP_FULL).create();
    }
    private static Bitmap plain(Bitmap b) {
        Bitmap c = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        new Canvas(c).drawBitmap(b, 0, 0, null);
        return c;
    }
    public static Allocation createFromBitmap(RenderScript rs, Bitmap b, MipmapControl mips, int usage) {
        rs.validate();
        if (b.getConfig() == null) {
            if ((usage & USAGE_SHARED) != 0) throw new RSIllegalArgumentException("USAGE_SHARED cannot be used with a Bitmap that has a null config.");
            return createFromBitmap(rs, plain(b), mips, usage);
        }
        Type t = typeFromBitmap(rs, b, mips);
        // (The bitmap's own memory, as Android's: for one of RGBA, without mipmaps, and for this use alone.)
        final boolean shares = mips == MipmapControl.MIPMAP_NONE && t.getElement().isCompatible(Element.RGBA_8888(rs))
                && usage == (USAGE_SHARED | USAGE_SCRIPT | USAGE_GRAPHICS_TEXTURE);
        Allocation a = new Allocation(rs, t, usage, mips, shares ? b : null);
        a.load(b);
        return a;
    }
    public static Allocation createFromBitmap(RenderScript rs, Bitmap b) {
        return createFromBitmap(rs, b, MipmapControl.MIPMAP_NONE,
                megler.Manifest.targetSdk >= 18 ? USAGE_SHARED | USAGE_SCRIPT | USAGE_GRAPHICS_TEXTURE : USAGE_GRAPHICS_TEXTURE);
    }
    public static Allocation createFromBitmapResource(RenderScript rs, Resources res, int id, MipmapControl mips, int usage) {
        rs.validate();
        if ((usage & (USAGE_SHARED | USAGE_IO_INPUT | USAGE_IO_OUTPUT)) != 0) throw new RSIllegalArgumentException("Unsupported usage specified.");
        Bitmap b = BitmapFactory.decodeResource(res, id);
        Allocation a = createFromBitmap(rs, b, mips, usage);
        b.recycle();
        return a;
    }
    public static Allocation createFromBitmapResource(RenderScript rs, Resources res, int id) {
        return createFromBitmapResource(rs, res, id, MipmapControl.MIPMAP_NONE, USAGE_SCRIPT | USAGE_GRAPHICS_TEXTURE);
    }
    public static Allocation createFromString(RenderScript rs, String str, int usage) {
        rs.validate();
        byte[] utf = str.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Allocation a = createSized(rs, Element.U8(rs), utf.length + 1, usage);
        a.copy1DRangeFrom(0, utf.length, utf);
        return a;
    }
    /** Six faces beside or below one another, each a square: the allocation's faces, one after another. */
    public static Allocation createCubemapFromBitmap(RenderScript rs, Bitmap b, MipmapControl mips, int usage) {
        rs.validate();
        final int h = b.getHeight(), w = b.getWidth();
        if (w % 6 != 0) throw new RSIllegalArgumentException("Cubemap height must be multiple of 6");
        if (w / 6 != h) throw new RSIllegalArgumentException("Only square cube map faces supported");
        if ((h & (h - 1)) != 0) throw new RSIllegalArgumentException("Only power of 2 cube faces supported");
        return faces(rs, new Bitmap[] {
                Bitmap.createBitmap(b, 0, 0, h, h), Bitmap.createBitmap(b, h, 0, h, h), Bitmap.createBitmap(b, 2 * h, 0, h, h),
                Bitmap.createBitmap(b, 3 * h, 0, h, h), Bitmap.createBitmap(b, 4 * h, 0, h, h), Bitmap.createBitmap(b, 5 * h, 0, h, h) }, mips, usage);
    }
    public static Allocation createCubemapFromBitmap(RenderScript rs, Bitmap b) { return createCubemapFromBitmap(rs, b, MipmapControl.MIPMAP_NONE, USAGE_GRAPHICS_TEXTURE); }
    public static Allocation createCubemapFromCubeFaces(RenderScript rs, Bitmap xpos, Bitmap xneg, Bitmap ypos, Bitmap yneg, Bitmap zpos, Bitmap zneg, MipmapControl mips, int usage) {
        final int h = xpos.getHeight();
        for (Bitmap b : new Bitmap[] { xpos, xneg, ypos, yneg, zpos, zneg })
            if (b.getWidth() != h || b.getHeight() != h) throw new RSIllegalArgumentException("Only square cube map faces supported");
        if ((h & (h - 1)) != 0) throw new RSIllegalArgumentException("Only power of 2 cube faces supported");
        return faces(rs, new Bitmap[] { xpos, xneg, ypos, yneg, zpos, zneg }, mips, usage);
    }
    public static Allocation createCubemapFromCubeFaces(RenderScript rs, Bitmap xpos, Bitmap xneg, Bitmap ypos, Bitmap yneg, Bitmap zpos, Bitmap zneg) {
        return createCubemapFromCubeFaces(rs, xpos, xneg, ypos, yneg, zpos, zneg, MipmapControl.MIPMAP_NONE, USAGE_GRAPHICS_TEXTURE);
    }
    private static Allocation faces(RenderScript rs, Bitmap[] face, MipmapControl mips, int usage) {
        Type t = new Type.Builder(rs, elementFromBitmap(rs, face[0])).setX(face[0].getWidth()).setY(face[0].getHeight()).setFaces(true)
                .setMipmaps(mips == MipmapControl.MIPMAP_FULL).create();
        Allocation a = new Allocation(rs, t, usage, mips, null);
        final int row = t.mDimX * t.mElement.mSize;
        for (int i = 0; i < 6; i++) {
            ByteBuffer tight = ByteBuffer.allocateDirect(row * t.mDimY).order(ByteOrder.nativeOrder());
            face[i].copyPixelsToBuffer(tight);
            megler.Rs.copy(Bitmap.meglerBufferAddress(tight), row, a.mAt + (long) i * a.mSlice, a.mStride, row, t.mDimY);
            tight.clear();
        }
        return a;
    }

    // ---- filled and read

    private static Element.DataType typeOf(Object array) {
        final Class<?> c = array.getClass();
        if (!c.isArray()) throw new RSIllegalArgumentException("Object passed is not an array of primitives.");
        final Class<?> k = c.getComponentType();
        if (!k.isPrimitive()) throw new RSIllegalArgumentException("Object passed is not an Array of primitives.");
        if (k == Long.TYPE) return Element.DataType.SIGNED_64;
        if (k == Integer.TYPE) return Element.DataType.SIGNED_32;
        if (k == Short.TYPE) return Element.DataType.SIGNED_16;
        if (k == Byte.TYPE) return Element.DataType.SIGNED_8;
        if (k == Float.TYPE) return Element.DataType.FLOAT_32;
        if (k == Double.TYPE) return Element.DataType.FLOAT_64;
        throw new RSIllegalArgumentException("Parameter of type " + k.getSimpleName() + "[] is not compatible with data type of allocation");
    }
    /** The array's type, which must be the cells' own. */
    private Element.DataType checked(Object array) {
        final Element.DataType is = mType.mElement.mType, of = typeOf(array);
        boolean ok;
        String said;
        switch (of) {
            case SIGNED_64: ok = is == Element.DataType.SIGNED_64 || is == Element.DataType.UNSIGNED_64; said = "64 bit integer"; break;
            case SIGNED_32: ok = is == Element.DataType.SIGNED_32 || is == Element.DataType.UNSIGNED_32; said = "32 bit integer"; break;
            case SIGNED_16: ok = is == Element.DataType.SIGNED_16 || is == Element.DataType.UNSIGNED_16 || is == Element.DataType.FLOAT_16; said = "16 bit integer"; break;
            case SIGNED_8: ok = is == Element.DataType.SIGNED_8 || is == Element.DataType.UNSIGNED_8; said = "8 bit integer"; break;
            case FLOAT_32: ok = is == Element.DataType.FLOAT_32; said = "32 bit float"; break;
            default: ok = is == Element.DataType.FLOAT_64; said = "64 bit float"; break;
        }
        if (!ok) throw new RSIllegalArgumentException(said + " source does not match allocation type " + is);
        return of;
    }
    /** Values between an array and the memory from `at` on: a view of it in the array's own type. */
    private void move(Object array, int from, int n, int at, boolean in, Buffer view) {
        if (array instanceof byte[]) {
            ByteBuffer b = (ByteBuffer) view;
            b.position(at);
            if (in) b.put((byte[]) array, from, n); else b.get((byte[]) array, from, n);
        } else if (array instanceof short[]) {
            java.nio.ShortBuffer b = (java.nio.ShortBuffer) view;
            b.position(at / 2);
            if (in) b.put((short[]) array, from, n); else b.get((short[]) array, from, n);
        } else if (array instanceof int[]) {
            java.nio.IntBuffer b = (java.nio.IntBuffer) view;
            b.position(at / 4);
            if (in) b.put((int[]) array, from, n); else b.get((int[]) array, from, n);
        } else if (array instanceof float[]) {
            java.nio.FloatBuffer b = (java.nio.FloatBuffer) view;
            b.position(at / 4);
            if (in) b.put((float[]) array, from, n); else b.get((float[]) array, from, n);
        } else if (array instanceof long[]) {
            java.nio.LongBuffer b = (java.nio.LongBuffer) view;
            b.position(at / 8);
            if (in) b.put((long[]) array, from, n); else b.get((long[]) array, from, n);
        } else {
            java.nio.DoubleBuffer b = (java.nio.DoubleBuffer) view;
            b.position(at / 8);
            if (in) b.put((double[]) array, from, n); else b.get((double[]) array, from, n);
        }
    }
    private Buffer viewFor(Object array) {
        ByteBuffer b = mMemory.duplicate().order(ByteOrder.nativeOrder());
        b.clear();
        if (array instanceof byte[]) return b;
        if (array instanceof short[]) return b.asShortBuffer();
        if (array instanceof int[]) return b.asIntBuffer();
        if (array instanceof float[]) return b.asFloatBuffer();
        if (array instanceof long[]) return b.asLongBuffer();
        return b.asDoubleBuffer();
    }
    /** A box of cells and an array of them one after another, its rows without a gap. */
    private void box(int x, int y, int z, int w, int h, int d, Object array, int unit, boolean in) {
        valid();
        final int cell = mType.mElement.mSize, have = Array.getLength(array);
        final boolean pads = mAutoPadding && mType.mElement.mVectorSize == 3;
        final int row = pads ? w * cell / 4 * 3 : w * cell;
        if (x < 0 || y < 0 || z < 0) throw new RSIllegalArgumentException("Offset cannot be negative.");
        if (w < 0 || h < 0 || d < 0) throw new RSIllegalArgumentException("Height or width cannot be negative.");
        if (x + w > Math.max(mType.mDimX, 1) || y + h > Math.max(mType.mDimY, 1) || z + d > Math.max(mType.mDimZ, 1))
            throw new RSIllegalArgumentException(mType.mDimY > 0 ? "Updated region larger than allocation." : "Overflow, Available count " + mType.mElementCount + ", got " + w + " at offset " + x + ".");
        if ((long) have * unit < (long) row * h * d) throw new RSIllegalArgumentException("Array too small for allocation type.");
        final Buffer view = viewFor(array);
        int from = 0;
        for (int k = 0; k < d; k++)
            for (int j = 0; j < h; j++) {
                final int at = (z + k) * mSlice + (y + j) * mStride + x * cell;
                if (pads) {
                    final int three = cell / 4 * 3 / unit;
                    for (int i = 0; i < w; i++, from += three) move(array, from, three, at + i * cell, in, view);
                } else {
                    move(array, from, row / unit, at, in, view);
                    from += row / unit;
                }
            }
        if (in) wrote();
    }
    /** All of it: of a YUV picture its colours too, where the array has them. */
    private void whole(Object array, int unit, boolean in) {
        if (!in) toRead();
        box(0, 0, 0, Math.max(mType.mDimX, 1), Math.max(mType.mDimY, 1), Math.max(mType.mDimZ, 1), array, unit, in);
        if (mType.mDimYuv == 0) return;
        final int w = mType.mDimX, h = mType.mDimY, rows = (h + 1) / 2, have = Array.getLength(array) * unit;
        final Buffer view = viewFor(array);
        final boolean planes = mType.mDimYuv == android.graphics.ImageFormat.YV12;
        final int row = planes ? w / 2 : w;
        int from = w * h;
        for (int j = 0; j < (planes ? 2 * rows : rows) && from + row <= have; j++, from += row)
            move(array, from / unit, row / unit, mStride * h + j * uvStride(), in, view);
    }
    /** `count` cells from the `off`-th on, of an allocation of one dimension or of any seen so. */
    private void line(int off, int count, Object array, int unit, boolean in) {
        valid();
        if (off < 0) throw new RSIllegalArgumentException("Offset must be >= 0.");
        if (count < 1) throw new RSIllegalArgumentException("Count must be >= 1.");
        if (off + count > mType.mElementCount) throw new RSIllegalArgumentException("Overflow, Available count " + mType.mElementCount + ", got " + count + " at offset " + off + ".");
        if (mType.mDimY > 0) {
            // (Cells of several rows: row by row.)
            final int w = mType.mDimX, cell = mType.mElement.mSize;
            final Buffer view = viewFor(array);
            if ((long) Array.getLength(array) * unit < (long) count * cell) throw new RSIllegalArgumentException("Array too small for allocation type.");
            for (int done = 0; done < count; ) {
                final int x = (off + done) % w, y = (off + done) / w, n = Math.min(count - done, w - x);
                move(array, done * cell / unit, n * cell / unit, y * mStride + x * cell, in, view);
                done += n;
            }
            if (in) wrote();
            return;
        }
        box(off, 0, 0, count, 1, 1, array, unit, in);
    }

    public void copyFrom(BaseObj[] d) { throw new RSIllegalArgumentException("Allocations of RenderScript's own objects are not made here."); }
    public void copyFromUnchecked(Object array) { whole(array, typeOf(array).mSize, true); }
    public void copyFromUnchecked(int[] d) { whole(d, 4, true); }
    public void copyFromUnchecked(short[] d) { whole(d, 2, true); }
    public void copyFromUnchecked(byte[] d) { whole(d, 1, true); }
    public void copyFromUnchecked(float[] d) { whole(d, 4, true); }
    public void copyFrom(Object array) { whole(array, checked(array).mSize, true); }
    public void copyFrom(int[] d) { checked(d); whole(d, 4, true); }
    public void copyFrom(short[] d) { checked(d); whole(d, 2, true); }
    public void copyFrom(byte[] d) { checked(d); whole(d, 1, true); }
    public void copyFrom(float[] d) { checked(d); whole(d, 4, true); }
    public void copyTo(Object array) { whole(array, checked(array).mSize, false); }
    public void copyTo(byte[] d) { checked(d); whole(d, 1, false); }
    public void copyTo(short[] d) { checked(d); whole(d, 2, false); }
    public void copyTo(int[] d) { checked(d); whole(d, 4, false); }
    public void copyTo(float[] d) { checked(d); whole(d, 4, false); }

    private void fits(Bitmap b) {
        final Bitmap.Config bc = b.getConfig();
        if (bc == null) throw new RSIllegalArgumentException("Bitmap has an unsupported format for this operation");
        final Element e = mType.mElement;
        boolean ok;
        if (bc == Bitmap.Config.ALPHA_8) ok = e.mKind == Element.DataKind.PIXEL_A;
        else if (bc == Bitmap.Config.ARGB_8888) ok = e.mKind == Element.DataKind.PIXEL_RGBA && e.mSize == 4;
        else if (bc == Bitmap.Config.RGB_565) ok = e.mKind == Element.DataKind.PIXEL_RGB && e.mSize == 2;
        else if (bc == Bitmap.Config.ARGB_4444) ok = e.mKind == Element.DataKind.PIXEL_RGBA && e.mSize == 2;
        else ok = false;
        if (!ok) throw new RSIllegalArgumentException("Allocation kind is " + e.mKind + ", type " + e.mType + " of " + e.mSize + " bytes, passed bitmap was " + bc);
        if (mType.mDimX != b.getWidth() || mType.mDimY != b.getHeight()) throw new RSIllegalArgumentException("Cannot update allocation from bitmap, sizes mismatch");
    }
    public void copyFrom(Bitmap b) {
        valid();
        if (b.getConfig() == null) {
            copyFrom(plain(b));
            return;
        }
        fits(b);
        load(b);
        if (b != mBitmap) wrote();
    }
    public void copyTo(Bitmap b) {
        toRead();
        fits(b);
        if (b != mBitmap) store(b);
    }
    public void copyFrom(Allocation a) {
        valid();
        if (!mType.equals(a.getType()) && !(mType.mElement.isCompatible(a.mType.mElement) && mType.mDimX == a.mType.mDimX && mType.mDimY == a.mType.mDimY && mType.mDimZ == a.mType.mDimZ))
            throw new RSIllegalArgumentException("Types of allocations must match.");
        a.toRead();
        final int row = mType.mDimX * mType.mElement.mSize;
        for (int z = 0; z < Math.max(mType.mDimZ, 1); z++)
            megler.Rs.copy(a.mAt + (long) z * a.mSlice, a.mStride, mAt + (long) z * mSlice, mStride, row, Math.max(mType.mDimY, 1));
        a.valid();
        wrote();
    }

    public void copy1DRangeFromUnchecked(int off, int count, Object array) { line(off, count, array, typeOf(array).mSize, true); }
    public void copy1DRangeFromUnchecked(int off, int count, int[] d) { line(off, count, d, 4, true); }
    public void copy1DRangeFromUnchecked(int off, int count, short[] d) { line(off, count, d, 2, true); }
    public void copy1DRangeFromUnchecked(int off, int count, byte[] d) { line(off, count, d, 1, true); }
    public void copy1DRangeFromUnchecked(int off, int count, float[] d) { line(off, count, d, 4, true); }
    public void copy1DRangeFrom(int off, int count, Object array) { line(off, count, array, checked(array).mSize, true); }
    public void copy1DRangeFrom(int off, int count, int[] d) { checked(d); line(off, count, d, 4, true); }
    public void copy1DRangeFrom(int off, int count, short[] d) { checked(d); line(off, count, d, 2, true); }
    public void copy1DRangeFrom(int off, int count, byte[] d) { checked(d); line(off, count, d, 1, true); }
    public void copy1DRangeFrom(int off, int count, float[] d) { checked(d); line(off, count, d, 4, true); }
    public void copy1DRangeFrom(int off, int count, Allocation data, int dataOff) { copy2DRangeFrom(off, 0, count, 1, data, dataOff, 0); }
    public void copy1DRangeToUnchecked(int off, int count, Object array) { toRead(); line(off, count, array, typeOf(array).mSize, false); }
    public void copy1DRangeToUnchecked(int off, int count, int[] d) { toRead(); line(off, count, d, 4, false); }
    public void copy1DRangeToUnchecked(int off, int count, short[] d) { toRead(); line(off, count, d, 2, false); }
    public void copy1DRangeToUnchecked(int off, int count, byte[] d) { toRead(); line(off, count, d, 1, false); }
    public void copy1DRangeToUnchecked(int off, int count, float[] d) { toRead(); line(off, count, d, 4, false); }
    public void copy1DRangeTo(int off, int count, Object array) { toRead(); line(off, count, array, checked(array).mSize, false); }
    public void copy1DRangeTo(int off, int count, int[] d) { checked(d); toRead(); line(off, count, d, 4, false); }
    public void copy1DRangeTo(int off, int count, short[] d) { checked(d); toRead(); line(off, count, d, 2, false); }
    public void copy1DRangeTo(int off, int count, byte[] d) { checked(d); toRead(); line(off, count, d, 1, false); }
    public void copy1DRangeTo(int off, int count, float[] d) { checked(d); toRead(); line(off, count, d, 4, false); }

    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, Object array) { box(xoff, yoff, 0, w, h, 1, array, checked(array).mSize, true); }
    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, byte[] data) { checked(data); box(xoff, yoff, 0, w, h, 1, data, 1, true); }
    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, short[] data) { checked(data); box(xoff, yoff, 0, w, h, 1, data, 2, true); }
    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, int[] data) { checked(data); box(xoff, yoff, 0, w, h, 1, data, 4, true); }
    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, float[] data) { checked(data); box(xoff, yoff, 0, w, h, 1, data, 4, true); }
    public void copy2DRangeFrom(int xoff, int yoff, int w, int h, Allocation data, int dataXoff, int dataYoff) { copy3DRangeFrom(xoff, yoff, 0, w, h, 1, data, dataXoff, dataYoff, 0); }
    public void copy2DRangeFrom(int xoff, int yoff, Bitmap data) {
        valid();
        if (data.getConfig() == null) data = plain(data);
        final int w = data.getWidth(), h = data.getHeight(), row = w * mType.mElement.mSize;
        if (xoff < 0 || yoff < 0) throw new RSIllegalArgumentException("Offset cannot be negative.");
        if (xoff + w > mType.mDimX || yoff + h > mType.mDimY) throw new RSIllegalArgumentException("Updated region larger than allocation.");
        ByteBuffer tight = ByteBuffer.allocateDirect(Math.max(row * h, data.getByteCount())).order(ByteOrder.nativeOrder());
        data.copyPixelsToBuffer(tight);
        megler.Rs.copy(Bitmap.meglerBufferAddress(tight), row, mAt + (long) yoff * mStride + (long) xoff * mType.mElement.mSize, mStride, row, h);
        tight.clear();
        wrote();
    }
    public void copy2DRangeTo(int xoff, int yoff, int w, int h, Object array) { toRead(); box(xoff, yoff, 0, w, h, 1, array, checked(array).mSize, false); }
    public void copy2DRangeTo(int xoff, int yoff, int w, int h, byte[] data) { checked(data); toRead(); box(xoff, yoff, 0, w, h, 1, data, 1, false); }
    public void copy2DRangeTo(int xoff, int yoff, int w, int h, short[] data) { checked(data); toRead(); box(xoff, yoff, 0, w, h, 1, data, 2, false); }
    public void copy2DRangeTo(int xoff, int yoff, int w, int h, int[] data) { checked(data); toRead(); box(xoff, yoff, 0, w, h, 1, data, 4, false); }
    public void copy2DRangeTo(int xoff, int yoff, int w, int h, float[] data) { checked(data); toRead(); box(xoff, yoff, 0, w, h, 1, data, 4, false); }
    public void copy3DRangeFrom(int xoff, int yoff, int zoff, int w, int h, int d, Object array) { box(xoff, yoff, zoff, w, h, d, array, checked(array).mSize, true); }
    public void copy3DRangeTo(int xoff, int yoff, int zoff, int w, int h, int d, Object array) { toRead(); box(xoff, yoff, zoff, w, h, d, array, checked(array).mSize, false); }
    public void copy3DRangeFrom(int xoff, int yoff, int zoff, int w, int h, int d, Allocation data, int dataXoff, int dataYoff, int dataZoff) {
        valid();
        data.toRead();
        if (xoff < 0 || yoff < 0 || zoff < 0 || dataXoff < 0 || dataYoff < 0 || dataZoff < 0) throw new RSIllegalArgumentException("Offset cannot be negative.");
        if (w < 0 || h < 0 || d < 0) throw new RSIllegalArgumentException("Height or width cannot be negative.");
        if (mType.mElement.mSize != data.mType.mElement.mSize) throw new RSIllegalArgumentException("Types of allocations must match.");
        if (xoff + w > mType.mDimX || yoff + h > Math.max(mType.mDimY, 1) || zoff + d > Math.max(mType.mDimZ, 1)
                || dataXoff + w > data.mType.mDimX || dataYoff + h > Math.max(data.mType.mDimY, 1) || dataZoff + d > Math.max(data.mType.mDimZ, 1))
            throw new RSIllegalArgumentException("Updated region larger than allocation.");
        final int cell = mType.mElement.mSize;
        for (int k = 0; k < d; k++)
            megler.Rs.copy(data.mAt + (long) (dataZoff + k) * data.mSlice + (long) dataYoff * data.mStride + (long) dataXoff * cell, data.mStride,
                    mAt + (long) (zoff + k) * mSlice + (long) yoff * mStride + (long) xoff * cell, mStride, w * cell, h);
        data.valid();
        wrote();
    }

    public void setFromFieldPacker(int xoff, FieldPacker fp) {
        valid();
        final byte[] data = fp.getData();
        final int cell = mType.mElement.mSize, count = data.length / cell;
        if (cell * count != data.length) throw new RSIllegalArgumentException("Field packer length " + data.length + " not divisible by element size " + cell + ".");
        line(xoff, count, data, 1, true);
    }
    public void setFromFieldPacker(int xoff, int component_number, FieldPacker fp) { setFromFieldPacker(xoff, 0, 0, component_number, fp); }
    public void setFromFieldPacker(int xoff, int yoff, int zoff, int component_number, FieldPacker fp) {
        valid();
        final Element e = mType.mElement;
        if (component_number >= e.getSubElementCount()) throw new RSIllegalArgumentException("Component_number " + component_number + " out of range.");
        if (xoff < 0 || yoff < 0 || zoff < 0) throw new RSIllegalArgumentException("Offset must be >= 0.");
        final byte[] data = fp.getData();
        final int length = fp.getPos(), want = e.mElements[component_number].getBytesSize() * e.mArraySizes[component_number];
        if (length != want) throw new RSIllegalArgumentException("Field packer sizelength " + length + " does not match component size " + want + ".");
        move(data, 0, length, zoff * mSlice + yoff * mStride + xoff * e.mSize + e.mOffsetInBytes[component_number], true, viewFor(data));
    }
    public void copyToFieldPacker(int xoff, int yoff, int zoff, int component_number, FieldPacker fp) {
        valid();
        final Element e = mType.mElement;
        if (component_number >= e.getSubElementCount()) throw new RSIllegalArgumentException("Component_number " + component_number + " out of range.");
        final byte[] data = fp.getData();
        final int want = e.mElements[component_number].getBytesSize() * e.mArraySizes[component_number];
        if (data.length != want) throw new RSIllegalArgumentException("Field packer sizelength " + data.length + " does not match component size " + want + ".");
        move(data, 0, want, zoff * mSlice + yoff * mStride + xoff * e.mSize + e.mOffsetInBytes[component_number], false, viewFor(data));
    }

    public void syncAll(int srcLocation) {
        switch (srcLocation) {
            case USAGE_GRAPHICS_TEXTURE: case USAGE_SCRIPT:
                if ((mUsage & USAGE_SHARED) != 0) toRead();
                break;
            case USAGE_GRAPHICS_CONSTANTS: case USAGE_GRAPHICS_VERTEX: break;
            case USAGE_SHARED:
                if ((mUsage & USAGE_SHARED) != 0) wrote();
                break;
            default: throw new RSIllegalArgumentException("Source must be exactly one usage type.");
        }
        mRS.validate();
    }
    public void generateMipmaps() { valid(); }
    public synchronized void resize(int dimX) {
        if (mRS != null && megler.Manifest.targetSdk >= 21) throw new RSRuntimeException("Resize is not allowed in API 21+.");
        if (mType.getY() > 0 || mType.getZ() > 0 || mType.hasFaces() || mType.hasMipmaps()) throw new RSInvalidStateException("Resize only support for 1D allocations at this time.");
        final ByteBuffer was = mMemory;
        final int keep = Math.min(dimX, mType.mDimX) * mType.mElement.mSize;
        mType = new Type.Builder(mRS, mType.mElement).setX(dimX).create();
        lay();
        megler.Rs.copy(Bitmap.meglerBufferAddress(was), keep, mAt, keep, keep, 1);
        was.clear();
    }

    /** (A camera's or a film's pictures given to an allocation, and one's shown in a surface: neither is had here.) */
    public Surface getSurface() {
        if ((mUsage & USAGE_IO_INPUT) == 0) throw new RSInvalidStateException("Allocation is not a surface texture.");
        Log.w("Megler", "renderscript: an allocation filled from a surface (USAGE_IO_INPUT) is not had here");
        return mSurface;
    }
    public void setSurface(Surface sur) {
        mRS.validate();
        if ((mUsage & USAGE_IO_OUTPUT) == 0) throw new RSInvalidStateException("Allocation is not USAGE_IO_OUTPUT.");
        mSurface = sur;
    }
    public void ioSend() {
        if ((mUsage & USAGE_IO_OUTPUT) == 0) throw new RSIllegalArgumentException("Can only send buffer if IO_OUTPUT usage specified.");
        valid();
        if (mSurface == null || !mSurface.isValid() || mType.mElement.mSize != 4) return;
        Bitmap b = Bitmap.createBitmap(mType.mDimX, mType.mDimY, Bitmap.Config.ARGB_8888);
        store(b);
        Canvas c = mSurface.lockCanvas(null);
        if (c == null) return;
        c.drawBitmap(b, 0, 0, null);
        mSurface.unlockCanvasAndPost(c);
    }
    public void ioReceive() {
        if ((mUsage & USAGE_IO_INPUT) == 0) throw new RSIllegalArgumentException("Can only receive if IO_INPUT usage specified.");
        valid();
    }
    public void setOnBufferAvailableListener(OnBufferAvailableListener callback) { mBufferNotifier = callback; }

    public interface OnBufferAvailableListener {
        void onBufferAvailable(Allocation a);
    }
    public enum MipmapControl {
        MIPMAP_NONE(0), MIPMAP_FULL(1), MIPMAP_ON_SYNC_TO_TEXTURE(2);
        int mID;
        MipmapControl(int id) { mID = id; }
    }
}
