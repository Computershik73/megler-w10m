package megler;

import android.graphics.Bitmap;

/**
 * PDFium, Android's own reader of PDF files, for a phone whose shell has none (BlackBerry 10): libmegler_pdf.so of Megler's Android (tools/build-pdfium.sh, tools/pdfium/megler_pdf.cpp), which is
 * loaded as an app opens its first file. It is for one thread at a time: PdfRenderer has the lock.
 */
final class Pdfium {
    private Pdfium() {}
    static boolean load() {
        try {
            System.loadLibrary("megler_pdf");
            return true;
        } catch (UnsatisfiedLinkError e) {
            android.util.Log.w("MeglerPdf", "no PDF files here: neither the phone nor this Megler's Android has a reader of them (" + e.getMessage() + ")");
            return false;
        }
    }
    static native long open(int descriptor, long size, byte[] password, int[] out);
    static native boolean scales(long pdf);
    static native boolean page(long pdf, int page, float[] out);
    static native boolean draw(long pdf, int page, float[] part, Bitmap to);
    static native void close(long pdf);
}
