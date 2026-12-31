// Overlay of core/framework/gen-src/android/graphics/MeshSpecification.java (tools/build-framework.sh), a generated stub.
// Android 14's custom mesh specification: compiles the vertex and fragment AGSL programs in the core (mg_agsl.c, megler.Gfx.ms*),
// validating the vertex attributes, stride, varyings (adding float2 position when omitted) and alpha type, as Skia's
// SkMeshSpecification does (issue #129: COUI's Mesh shadows).
package android.graphics;

import java.util.Objects;

public class MeshSpecification {
    public static final int ALPHA_TYPE_UNKNOWN = 0;
    public static final int ALPHA_TYPE_OPAQUE = 1;
    public static final int ALPHA_TYPE_PREMULTIPLIED = 2;
    public static final int ALPHA_TYPE_UNPREMULTIPLIED = 3;
    public static final int TYPE_FLOAT = 0;
    public static final int TYPE_FLOAT2 = 1;
    public static final int TYPE_FLOAT3 = 2;
    public static final int TYPE_FLOAT4 = 3;
    public static final int TYPE_UBYTE4 = 4;

    long meglerNative;
    final int meglerStride;

    protected MeshSpecification() { meglerStride = 0; }
    private MeshSpecification(long nativePtr, int stride) {
        meglerNative = nativePtr;
        meglerStride = stride;
    }

    public static MeshSpecification make(Attribute[] attributes, int vertexStride, Varying[] varyings,
                                         String vertexShader, String fragmentShader) {
        return make(attributes, vertexStride, varyings, vertexShader, fragmentShader,
                    ColorSpace.get(ColorSpace.Named.SRGB), ALPHA_TYPE_PREMULTIPLIED);
    }

    public static MeshSpecification make(Attribute[] attributes, int vertexStride, Varying[] varyings,
                                         String vertexShader, String fragmentShader, ColorSpace colorSpace) {
        return make(attributes, vertexStride, varyings, vertexShader, fragmentShader,
                    colorSpace, ALPHA_TYPE_PREMULTIPLIED);
    }

    public static MeshSpecification make(Attribute[] attributes, int vertexStride, Varying[] varyings,
                                         String vertexShader, String fragmentShader, ColorSpace colorSpace, int alphaType) {
        Objects.requireNonNull(attributes, "attributes cannot be null");
        Objects.requireNonNull(varyings, "varyings cannot be null");
        Objects.requireNonNull(vertexShader, "vertexShader cannot be null");
        Objects.requireNonNull(fragmentShader, "fragmentShader cannot be null");
        Objects.requireNonNull(colorSpace, "colorSpace cannot be null");
        int[] attrData = new int[attributes.length * 2];
        String[] attrNames = new String[attributes.length];
        for (int i = 0; i < attributes.length; i++) {
            Attribute a = Objects.requireNonNull(attributes[i], "attribute cannot be null");
            attrData[i * 2] = a.mType;
            attrData[i * 2 + 1] = a.mOffset;
            attrNames[i] = Objects.requireNonNull(a.mName, "attribute name cannot be null");
        }
        int[] varyTypes = new int[varyings.length];
        String[] varyNames = new String[varyings.length];
        for (int i = 0; i < varyings.length; i++) {
            Varying v = Objects.requireNonNull(varyings[i], "varying cannot be null");
            varyTypes[i] = v.mType;
            varyNames[i] = Objects.requireNonNull(v.mName, "varying name cannot be null");
        }
        long ptr = megler.Gfx.msNew(attrData, attrNames, vertexStride, varyTypes, varyNames, vertexShader, fragmentShader, alphaType);
        if (ptr == 0) throw new IllegalArgumentException("MeshSpecification construction failed");
        return new MeshSpecification(ptr, vertexStride);
    }

    @Override protected void finalize() throws Throwable {
        if (meglerNative != 0) {
            megler.Gfx.msFree(meglerNative);
            meglerNative = 0;
        }
        super.finalize();
    }

    public static class Attribute {
        private final int mType;
        private final int mOffset;
        private final String mName;
        public Attribute(int type, int offset, String name) {
            mType = type;
            mOffset = offset;
            mName = Objects.requireNonNull(name, "name cannot be null");
        }
        Attribute() { mType = 0; mOffset = 0; mName = ""; }
        public int getType() { return mType; }
        public int getOffset() { return mOffset; }
        public String getName() { return mName; }
        @Override public String toString() { return "Attribute{type=" + mType + ", offset=" + mOffset + ", name=" + mName + "}"; }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Attribute)) return false;
            Attribute a = (Attribute) o;
            return mType == a.mType && mOffset == a.mOffset && Objects.equals(mName, a.mName);
        }
        @Override public int hashCode() { return Objects.hash(mType, mOffset, mName); }
    }

    public static class Varying {
        private final int mType;
        private final String mName;
        public Varying(int type, String name) {
            mType = type;
            mName = Objects.requireNonNull(name, "name cannot be null");
        }
        Varying() { mType = 0; mName = ""; }
        public int getType() { return mType; }
        public String getName() { return mName; }
        @Override public String toString() { return "Varying{type=" + mType + ", name=" + mName + "}"; }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Varying)) return false;
            Varying v = (Varying) o;
            return mType == v.mType && Objects.equals(mName, v.mName);
        }
        @Override public int hashCode() { return Objects.hash(mType, mName); }
    }
}
