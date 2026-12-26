// A part of Megler's framework (tools/build-framework.sh): a decoded picture's planes (MediaCodec.getOutputImage), for an app that gave
// its codec no surface. The bytes are the output's own (luma, then U and V in turn) and are the app's until it releases the output.
package megler.media;

import android.graphics.Rect;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class CodecImage extends android.media.Image {
    private final ByteBuffer mBytes;
    private final int mWidth, mHeight, mStride, mRows;
    private final long mTime;
    private Rect mCrop;
    private Plane[] mPlanes;
    private boolean mClosed;

    /** `stride` bytes a row, `rows` rows of luma: both even. `pts`: microseconds. */
    public CodecImage(ByteBuffer bytes, int width, int height, int stride, int rows, long pts) {
        mBytes = bytes;
        mWidth = width;
        mHeight = height;
        mStride = stride;
        mRows = rows;
        mTime = pts * 1000;
        mCrop = new Rect(0, 0, width, height);
    }

    private void valid() { if (mClosed) throw new IllegalStateException("Image is already closed"); }

    @Override public int getFormat() { valid(); return android.graphics.ImageFormat.YUV_420_888; }
    @Override public int getWidth() { valid(); return mWidth; }
    @Override public int getHeight() { valid(); return mHeight; }
    @Override public long getTimestamp() { valid(); return mTime; }
    @Override public int getTransform() { valid(); return 0; }
    @Override public int getScalingMode() { valid(); return 0; }
    @Override public Rect getCropRect() { valid(); return new Rect(mCrop); }
    @Override public void setCropRect(Rect r) { valid(); if (r != null) mCrop = new Rect(r); }
    @Override public android.hardware.HardwareBuffer getHardwareBuffer() { valid(); return null; }
    @Override public int getPlaneCount() { return 3; }

    @Override public Plane[] getPlanes() {
        valid();
        if (mPlanes == null) {
            int luma = mStride * mRows, chroma = mStride * ((mHeight + 1) / 2) - 1;
            mPlanes = new Plane[] { new Part(0, mStride * (mHeight - 1) + mWidth, 1), new Part(luma, chroma, 2), new Part(luma + 1, chroma, 2) };
        }
        return mPlanes;
    }

    @Override public void close() { mClosed = true; }

    private final class Part extends Plane {
        private final ByteBuffer mPart;
        private final int mPixel;

        Part(int from, int size, int pixel) {
            ByteBuffer b = mBytes.duplicate();
            b.clear();
            b.position(from);
            b.limit(from + size);
            mPart = b.slice().order(ByteOrder.nativeOrder());
            mPixel = pixel;
        }

        @Override public ByteBuffer getBuffer() { valid(); return mPart; }
        @Override public int getPixelStride() { valid(); return mPixel; }
        @Override public int getRowStride() { valid(); return mStride; }
    }
}
