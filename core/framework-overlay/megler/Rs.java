package megler;

/**
 * The loops of RenderScript's intrinsics (core/src/drivers/mg_java_rs.c), for android.renderscript: over cells in native
 * memory, rows a stride apart, for the cells from x0 to x1 of the rows from y0 to y1. Every size is checked before.
 */
public final class Rs {
    private Rs() {}
    public static native void blur(long in, int inStride, long out, int outStride, int w, int h, int cells, float radius, int x0, int x1, int y0, int y1);
    /** A matrix of 16 by columns, and what is added after it, on cells of bytes (0 to 255) or floats. */
    public static native void matrix(long in, int inStride, long out, int outStride, int inCells, boolean inFloat, int outCells, boolean outFloat,
            float[] m, float[] add, int x0, int x1, int y0, int y1);
    /** Four tables of 256, a cell's four bytes each by its own. */
    public static native void table(long in, int inStride, long out, int outStride, byte[] rgba, int x0, int x1, int y0, int y1);
    /** Two pictures put together, the second also what comes of it: `mode` is ScriptIntrinsicBlend's number for it. */
    public static native void blend(long in, int inStride, long inout, int inoutStride, int mode, int x0, int x1, int y0, int y1);
    /** Each cell of its neighbours, 3 by 3 or 5 by 5, those outside being the edge's. */
    public static native void fold(long in, int inStride, long out, int outStride, int w, int h, int cells, boolean isFloat, int side, float[] k,
            int x0, int x1, int y0, int y1);
    public static native void yuv(long y, int yStride, long u, long v, int uvStride, int uvStep, long out, int outStride, int x0, int x1, int y0, int y1);
    /** A picture of another size, by the cubic through four points each way. */
    public static native void size(long in, int inStride, int inW, int inH, long out, int outStride, int outW, int outH, int cells, boolean isFloat,
            int x0, int x1, int y0, int y1);
    public static native void cube(long in, int inStride, long out, int outStride, long cube, int row, int slice, int dx, int dy, int dz,
            int x0, int x1, int y0, int y1);
    public static native void count(long in, int inStride, int cells, int[] counts, int outCells, float[] dot, int x0, int x1, int y0, int y1);
    /** Rows of bytes from one place to another. */
    public static native void copy(long from, int fromStride, long to, int toStride, int bytes, int rows);
}
