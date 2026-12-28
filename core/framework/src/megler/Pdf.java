package megler;

/** A PDF file as the shell shows its pages (megler_gfx_host.pdf_open and the rest: Windows.Data.Pdf), for android.graphics.pdf.PdfRenderer. */
public final class Pdf {
    private Pdf() {}
    /** Why `open` gave none, in its out[0]. */
    public static final int BROKEN = 0, PASSWORD = 1, NONE_HERE = 2;
    /** The document, how many pages it has in out[0]; or 0, and why. */
    public static long open(byte[] data, String password, int[] out) {
        return open(data, password == null ? null : (password + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8), out);
    }
    private static native long open(byte[] data, byte[] password, int[] out);
    /** The page's size, in points (1/72 inch), as it is to be seen. */
    public static native boolean page(long pdf, int page, float[] out);
    /** A part of the page (left, top, right, bottom, in points) over the whole of the bitmap; what the page leaves empty is transparent. */
    public static native boolean draw(long pdf, int page, float[] part, long bitmap);
    public static native void close(long pdf);
}
