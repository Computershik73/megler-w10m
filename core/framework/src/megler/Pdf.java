package megler;

import android.graphics.Bitmap;

/**
 * The pages of a PDF file, for android.graphics.pdf.PdfRenderer: the shell's, where it has a reader of them for its apps (megler_gfx_host.pdf_open and the rest: Windows.Data.Pdf), else
 * PDFium's (megler.Pdfium), where Megler's Android here has it.
 */
public final class Pdf {
    private Pdf() {}
    /** Why `open` gave none, in its out[0]. */
    public static final int BROKEN = 0, PASSWORD = 1, NONE_HERE = 2;

    /** 1: PDFium's, -1: the shell's, 0: not asked yet. */
    private static int sPdfium;
    /** Whether the pages are PDFium's, which reads the file itself by its descriptor. */
    public static synchronized boolean byDescriptor() {
        if (sPdfium == 0) {
            final int[] why = new int[1];
            open((byte[]) null, (byte[]) null, why);
            sPdfium = why[0] == NONE_HERE && Pdfium.load() ? 1 : -1;
        }
        return sPdfium > 0;
    }

    /** The document, how many pages it has in out[0]; or 0, and why. */
    public static long open(byte[] data, String password, int[] out) { return open(data, bytes(password), out); }
    /** The same by a descriptor, which stays open as long as the document does. */
    public static long open(int descriptor, long size, String password, int[] out) { return Pdfium.open(descriptor, size, bytes(password), out); }
    private static byte[] bytes(String password) { return password == null ? null : (password + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8); }
    private static native long open(byte[] data, byte[] password, int[] out);
    /** Whether the document would rather be scaled as it is printed. */
    public static boolean scales(long pdf) { return sPdfium <= 0 || Pdfium.scales(pdf); }        /* (Windows does not say what the file prefers; PDFium says so where it does not) */
    /** The page's size, in points (1/72 inch), as it is to be seen. */
    public static boolean page(long pdf, int page, float[] out) { return sPdfium > 0 ? Pdfium.page(pdf, page, out) : size(pdf, page, out); }
    private static native boolean size(long pdf, int page, float[] out);
    /** A part of the page (left, top, right, bottom, in points) over the whole of the bitmap, a new one; what the page leaves empty is transparent. */
    public static boolean draw(long pdf, int page, float[] part, Bitmap to) { return sPdfium > 0 ? Pdfium.draw(pdf, page, part, to) : draw(pdf, page, part, to.meglerNative()); }
    private static native boolean draw(long pdf, int page, float[] part, long bitmap);
    public static void close(long pdf) {
        if (sPdfium > 0) Pdfium.close(pdf);
        else shut(pdf);
    }
    private static native void shut(long pdf);
}
