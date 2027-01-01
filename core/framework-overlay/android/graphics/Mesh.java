// Overlay of core/framework/gen-src/android/graphics/Mesh.java (tools/build-framework.sh), a generated stub.
// Android 14's custom mesh (Canvas.drawMesh, BaseRecordingCanvas.drawMesh): holds a MeshSpecification's vertex and index
// buffers and uniform values in the core (mg_agsl.c, megler.Gfx.mesh*), drawn directly onto a Canvas or recorded into a
// RenderNode's display list (issue #129: COUI's Mesh shadows).
package android.graphics;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.util.Objects;

public class Mesh {
    public static final int TRIANGLES = 0;
    public static final int TRIANGLE_STRIP = 1;

    long meglerNative;
    final float mLeft, mTop, mRight, mBottom;

    Mesh() { mLeft = mTop = mRight = mBottom = 0; }

    public Mesh(MeshSpecification meshSpec, int mode, Buffer vertexBuffer, int vertexCount, RectF bounds) {
        this(meshSpec, mode, vertexBuffer, vertexCount, null, false, bounds);
    }

    public Mesh(MeshSpecification meshSpec, int mode, Buffer vertexBuffer, int vertexCount, ShortBuffer indexBuffer, RectF bounds) {
        this(meshSpec, mode, vertexBuffer, vertexCount, Objects.requireNonNull(indexBuffer, "indexBuffer cannot be null"), true, bounds);
    }

    private Mesh(MeshSpecification meshSpec, int mode, Buffer vertexBuffer, int vertexCount,
                 ShortBuffer indexBuffer, boolean indexed, RectF bounds) {
        Objects.requireNonNull(meshSpec, "meshSpec cannot be null");
        Objects.requireNonNull(vertexBuffer, "vertexBuffer cannot be null");
        Objects.requireNonNull(bounds, "bounds cannot be null");
        if (meshSpec.meglerNative == 0) throw new IllegalArgumentException("Invalid MeshSpecification");
        if (mode != TRIANGLES && mode != TRIANGLE_STRIP)
            throw new IllegalArgumentException("Invalid mode " + mode);
        if (vertexCount <= 0)
            throw new IllegalArgumentException("vertexCount must be > 0");
        long needBytes = (long) vertexCount * (long) meshSpec.meglerStride;
        if (needBytes <= 0 || needBytes > (1 << 28))
            throw new IllegalArgumentException("Vertex data size out of range: " + needBytes);
        byte[] verts = extractVertexBytes(vertexBuffer, (int) needBytes);
        short[] indices = null;
        if (indexed) {
            ShortBuffer dup = indexBuffer.duplicate();
            int icount = dup.remaining();
            if (icount < 3) throw new IllegalArgumentException("Index buffer must have at least 3 indices");
            indices = new short[icount];
            dup.get(indices);
        } else if (vertexCount < 3) {
            throw new IllegalArgumentException("vertexCount must be at least 3");
        }
        mLeft = bounds.left;
        mTop = bounds.top;
        mRight = bounds.right;
        mBottom = bounds.bottom;
        long ptr = megler.Gfx.meshNew(meshSpec.meglerNative, mode, verts, vertexCount, indices,
                                      new float[] { mLeft, mTop, mRight, mBottom });
        if (ptr == 0) throw new IllegalArgumentException("Mesh construction failed");
        meglerNative = ptr;
    }

    private static byte[] extractVertexBytes(Buffer buf, int needBytes) {
        if (buf instanceof ByteBuffer) {
            ByteBuffer dup = ((ByteBuffer) buf).duplicate();
            if (dup.remaining() < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes (" + dup.remaining() + ") < " + needBytes);
            byte[] out = new byte[needBytes];
            dup.get(out);
            return out;
        }
        if (buf instanceof FloatBuffer) {
            FloatBuffer dup = ((FloatBuffer) buf).duplicate();
            if ((long) dup.remaining() * 4L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 4) putIntLE(out, at, Float.floatToRawIntBits(dup.get()));
            return out;
        }
        if (buf instanceof IntBuffer) {
            IntBuffer dup = ((IntBuffer) buf).duplicate();
            if ((long) dup.remaining() * 4L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 4) putIntLE(out, at, dup.get());
            return out;
        }
        if (buf instanceof ShortBuffer) {
            ShortBuffer dup = ((ShortBuffer) buf).duplicate();
            if ((long) dup.remaining() * 2L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 2) {
                int v = dup.get();
                out[at] = (byte) v;
                if (at + 1 < needBytes) out[at + 1] = (byte) (v >>> 8);
            }
            return out;
        }
        if (buf instanceof CharBuffer) {
            CharBuffer dup = ((CharBuffer) buf).duplicate();
            if ((long) dup.remaining() * 2L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 2) {
                int v = dup.get();
                out[at] = (byte) v;
                if (at + 1 < needBytes) out[at + 1] = (byte) (v >>> 8);
            }
            return out;
        }
        if (buf instanceof LongBuffer) {
            LongBuffer dup = ((LongBuffer) buf).duplicate();
            if ((long) dup.remaining() * 8L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 8) putLongLE(out, at, dup.get(), needBytes);
            return out;
        }
        if (buf instanceof DoubleBuffer) {
            DoubleBuffer dup = ((DoubleBuffer) buf).duplicate();
            if ((long) dup.remaining() * 8L < needBytes)
                throw new IllegalArgumentException("vertexBuffer remaining bytes < " + needBytes);
            byte[] out = new byte[needBytes];
            for (int at = 0; at < needBytes; at += 8) putLongLE(out, at, Double.doubleToRawLongBits(dup.get()), needBytes);
            return out;
        }
        throw new IllegalArgumentException("Unsupported vertexBuffer type: " + buf.getClass().getName());
    }

    private static void putIntLE(byte[] out, int at, int v) {
        out[at] = (byte) v;
        if (at + 1 < out.length) out[at + 1] = (byte) (v >>> 8);
        if (at + 2 < out.length) out[at + 2] = (byte) (v >>> 16);
        if (at + 3 < out.length) out[at + 3] = (byte) (v >>> 24);
    }

    private static void putLongLE(byte[] out, int at, long v, int limit) {
        for (int b = 0; b < 8 && at + b < limit; b++) out[at + b] = (byte) (v >>> (b * 8));
    }

    private static String named(String uniformName) {
        if (uniformName == null) throw new NullPointerException("The uniformName parameter must not be null");
        return uniformName;
    }

    public void setColorUniform(String uniformName, int color) {
        named(uniformName);
        if (meglerNative == 0 || !megler.Gfx.meshColor(meglerNative, uniformName, color))
            throw new IllegalArgumentException("No color uniform named \"" + uniformName + "\"");
    }

    public void setColorUniform(String uniformName, long color) {
        setColorUniform(uniformName, Color.toArgb(color));
    }

    public void setColorUniform(String uniformName, Color color) {
        if (color == null) throw new NullPointerException("The color parameter must not be null");
        setColorUniform(uniformName, color.toArgb());
    }

    private void updateFloats(String uniformName, float[] values) {
        named(uniformName);
        if (meglerNative == 0 || !megler.Gfx.meshFloats(meglerNative, uniformName, values))
            throw new IllegalArgumentException("No float uniform named \"" + uniformName + "\" of length " + values.length);
    }

    private void updateInts(String uniformName, int[] values) {
        named(uniformName);
        if (meglerNative == 0 || !megler.Gfx.meshInts(meglerNative, uniformName, values))
            throw new IllegalArgumentException("No int uniform named \"" + uniformName + "\" of length " + values.length);
    }

    public void setFloatUniform(String uniformName, float value) {
        updateFloats(uniformName, new float[] { value });
    }

    public void setFloatUniform(String uniformName, float value1, float value2) {
        updateFloats(uniformName, new float[] { value1, value2 });
    }

    public void setFloatUniform(String uniformName, float value1, float value2, float value3) {
        updateFloats(uniformName, new float[] { value1, value2, value3 });
    }

    public void setFloatUniform(String uniformName, float value1, float value2, float value3, float value4) {
        updateFloats(uniformName, new float[] { value1, value2, value3, value4 });
    }

    public void setFloatUniform(String uniformName, float[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        updateFloats(uniformName, values);
    }

    public void setIntUniform(String uniformName, int value) {
        updateInts(uniformName, new int[] { value });
    }

    public void setIntUniform(String uniformName, int value1, int value2) {
        updateInts(uniformName, new int[] { value1, value2 });
    }

    public void setIntUniform(String uniformName, int value1, int value2, int value3) {
        updateInts(uniformName, new int[] { value1, value2, value3 });
    }

    public void setIntUniform(String uniformName, int value1, int value2, int value3, int value4) {
        updateInts(uniformName, new int[] { value1, value2, value3, value4 });
    }

    public void setIntUniform(String uniformName, int[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        updateInts(uniformName, values);
    }

    @Override protected void finalize() throws Throwable {
        if (meglerNative != 0) {
            megler.Gfx.meshFree(meglerNative);
            meglerNative = 0;
        }
        super.finalize();
    }
}
