package android.renderscript;

import android.graphics.ImageFormat;

/** An element and how many there are of it, each way. */
public class Type extends BaseObj {
    int mDimX, mDimY, mDimZ;
    boolean mDimMipmaps, mDimFaces;
    int mDimYuv;
    int mElementCount;
    Element mElement;
    int[] mArrays;
    static final int mMaxArrays = 4;

    protected Type() { super(); }
    private Type(RenderScript rs) { super(rs); }

    public Element getElement() { return mElement; }
    public int getX() { return mDimX; }
    public int getY() { return mDimY; }
    public int getZ() { return mDimZ; }
    public int getYuv() { return mDimYuv; }
    public boolean hasMipmaps() { return mDimMipmaps; }
    public boolean hasFaces() { return mDimFaces; }
    public int getCount() { return mElementCount; }
    public int getArray(int arrayNum) {
        if (arrayNum < 0 || arrayNum >= mMaxArrays) throw new RSIllegalArgumentException("Array dimension out of range.");
        return mArrays == null || arrayNum >= mArrays.length ? 0 : mArrays[arrayNum];
    }
    public int getArrayCount() { return mArrays == null ? 0 : mArrays.length; }

    void count() {
        int x = Math.max(mDimX, 1), y = Math.max(mDimY, 1), z = Math.max(mDimZ, 1), faces = mDimFaces ? 6 : 1;
        int n = x * y * z * faces;
        while (mDimMipmaps && (x > 1 || y > 1 || z > 1)) {
            if (x > 1) x >>= 1;
            if (y > 1) y >>= 1;
            if (z > 1) z >>= 1;
            n += x * y * z * faces;
        }
        if (mArrays != null) for (int a : mArrays) n *= a;
        mElementCount = n;
    }

    public static Type createX(RenderScript rs, Element e, int dimX) {
        if (dimX < 1) throw new RSInvalidStateException("Dimension must be >= 1.");
        return new Builder(rs, e).setX(dimX).create();
    }
    public static Type createXY(RenderScript rs, Element e, int dimX, int dimY) {
        if (dimX < 1 || dimY < 1) throw new RSInvalidStateException("Dimension must be >= 1.");
        return new Builder(rs, e).setX(dimX).setY(dimY).create();
    }
    public static Type createXYZ(RenderScript rs, Element e, int dimX, int dimY, int dimZ) {
        if (dimX < 1 || dimY < 1 || dimZ < 1) throw new RSInvalidStateException("Dimension must be >= 1.");
        return new Builder(rs, e).setX(dimX).setY(dimY).setZ(dimZ).create();
    }

    public enum CubemapFace {
        POSITIVE_X(0), NEGATIVE_X(1), POSITIVE_Y(2), NEGATIVE_Y(3), POSITIVE_Z(4), NEGATIVE_Z(5),
        @Deprecated POSITVE_X(0), @Deprecated POSITVE_Y(2), @Deprecated POSITVE_Z(4);
        int mID;
        CubemapFace(int id) { mID = id; }
    }

    public static class Builder {
        RenderScript mRS;
        int mDimX = 1, mDimY, mDimZ, mYuv;
        boolean mDimMipmaps, mDimFaces;
        final int[] mArray = new int[mMaxArrays];
        Element mElement;
        public Builder(RenderScript rs, Element e) {
            mRS = rs;
            mElement = e;
        }
        public Builder setX(int value) {
            if (value < 1) throw new RSIllegalArgumentException("Values of less than 1 for Dimension X are not valid.");
            mDimX = value;
            return this;
        }
        public Builder setY(int value) {
            if (value < 1) throw new RSIllegalArgumentException("Values of less than 1 for Dimension Y are not valid.");
            mDimY = value;
            return this;
        }
        public Builder setZ(int value) {
            if (value < 1) throw new RSIllegalArgumentException("Values of less than 1 for Dimension Z are not valid.");
            mDimZ = value;
            return this;
        }
        public Builder setArray(int dim, int value) {
            if (dim < 0 || dim >= mMaxArrays) throw new RSIllegalArgumentException("Array dimension out of range.");
            mArray[dim] = value;
            return this;
        }
        public Builder setMipmaps(boolean value) { mDimMipmaps = value; return this; }
        public Builder setFaces(boolean value) { mDimFaces = value; return this; }
        public Builder setYuvFormat(int yuvFormat) {
            switch (yuvFormat) {
                case ImageFormat.NV21: case ImageFormat.YV12: case ImageFormat.YUV_420_888: break;
                default: throw new RSIllegalArgumentException("Only ImageFormat.NV21, .YV12, and .YUV_420_888 are supported..");
            }
            mYuv = yuvFormat;
            return this;
        }
        public Type create() {
            if (mDimZ > 0) {
                if (mDimX < 1 || mDimY < 1) throw new RSInvalidStateException("Both X and Y dimension required when Z is present.");
                if (mDimFaces) throw new RSInvalidStateException("Cube maps not supported with 3D types.");
            }
            if (mDimY > 0 && mDimX < 1) throw new RSInvalidStateException("X dimension required when Y is present.");
            if (mDimFaces && mDimY < 1) throw new RSInvalidStateException("Cube maps require 2D Types.");
            if (mYuv != 0 && (mDimZ != 0 || mDimFaces || mDimMipmaps)) throw new RSInvalidStateException("YUV only supports basic 2D.");
            int arrays = 0;
            for (int i = mMaxArrays - 1; i >= 0; i--) {
                if (mArray[i] != 0 && arrays == 0) arrays = i + 1;
                if (mArray[i] == 0 && arrays != 0) throw new RSInvalidStateException("Array dimensions must be contigous from 0.");
            }
            Type t = new Type(mRS);
            t.mElement = mElement;
            t.mDimX = mDimX;
            t.mDimY = mDimY;
            t.mDimZ = mDimZ;
            t.mDimMipmaps = mDimMipmaps;
            t.mDimFaces = mDimFaces;
            t.mDimYuv = mYuv;
            if (arrays != 0) t.mArrays = java.util.Arrays.copyOf(mArray, arrays);
            t.count();
            return t;
        }
    }
}
