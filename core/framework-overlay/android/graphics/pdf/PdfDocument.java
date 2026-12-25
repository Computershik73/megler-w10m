/*
 * Megler: android.graphics.pdf.PdfDocument, for an app that writes a PDF of its own (an export, a printed page). Android's
 * draws into Skia's PDF writer, which keeps text as text; there is none here, so a page is a picture: what the app draws goes
 * into a bitmap of some 200 dots an inch, on white, and the file has that picture, losslessly packed, over the whole page.
 * What it refuses is what Android's refuses. It was a stub whose startPage gave null, on which an app ended.
 */
package android.graphics.pdf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

public class PdfDocument {
    // The longer side of a page's picture, in pixels, and no more than three of them to one of the page's own units (1/72 inch).
    private static final int LONGEST = 2400;
    private static final float FINEST = 3f;

    private final List<PageInfo> mPages = new ArrayList<>();
    private final List<Picture> mPictures = new ArrayList<>();
    private Page mCurrent;
    private boolean mClosed;

    private static final class Picture {
        int width, height;
        byte[] packed;
    }

    public PdfDocument() {}

    public Page startPage(PageInfo pageInfo) {
        open();
        if (mCurrent != null) throw new IllegalStateException("Previous page not finished!");
        if (pageInfo == null) throw new IllegalArgumentException("page cannot be null");
        mCurrent = new Page(pageInfo);
        return mCurrent;
    }

    public void finishPage(Page page) {
        open();
        if (page == null) throw new IllegalArgumentException("page cannot be null");
        if (page != mCurrent) throw new IllegalStateException("invalid page");
        if (page.mCanvas == null) throw new IllegalStateException("page already finished");
        mPictures.add(page.finish());
        mPages.add(page.mInfo);
        mCurrent = null;
    }

    public void writeTo(OutputStream out) throws IOException {
        open();
        if (mCurrent != null) throw new IllegalStateException("Current page not finished!");
        if (out == null) throw new IllegalArgumentException("out cannot be null!");
        new Writer(out).write(mPages, mPictures);
    }

    public List<PageInfo> getPages() { return Collections.unmodifiableList(mPages); }

    public void close() {
        if (mCurrent != null) throw new IllegalStateException("Current page not finished!");
        mClosed = true;
        mPictures.clear();
    }

    @Override protected void finalize() throws Throwable { super.finalize(); }

    private void open() {
        if (mClosed) throw new IllegalStateException("document is closed!");
    }

    /** The canvas of a page: as large as the page, in the page's units, its origin the content's corner; drawn at the picture's own fineness. */
    private static final class PageCanvas extends Canvas {
        private final int mWidth, mHeight;
        PageCanvas(Bitmap bitmap, PageInfo info, float scale) {
            super(bitmap);
            mWidth = info.mWidth;
            mHeight = info.mHeight;
            Rect content = info.mContent;
            scale(scale, scale);
            translate(content.left, content.top);
            clipRect(0, 0, content.width(), content.height());
        }
        @Override public int getWidth() { return mWidth; }
        @Override public int getHeight() { return mHeight; }
        @Override public void setBitmap(Bitmap bitmap) { throw new UnsupportedOperationException(); }
    }

    public static final class Page {
        private final PageInfo mInfo;
        private Bitmap mBitmap;
        private Canvas mCanvas;

        private Page(PageInfo info) {
            mInfo = info;
            float scale = Math.min(FINEST, (float) LONGEST / Math.max(info.mWidth, info.mHeight));
            mBitmap = Bitmap.createBitmap(Math.max(1, Math.round(info.mWidth * scale)), Math.max(1, Math.round(info.mHeight * scale)), Bitmap.Config.ARGB_8888);
            mBitmap.eraseColor(0xFFFFFFFF);
            mCanvas = new PageCanvas(mBitmap, info, scale);
        }

        public Canvas getCanvas() { return mCanvas; }
        public PageInfo getInfo() { return mInfo; }

        // The picture as a PDF has one: rows of R, G, B, each after the number of PNG's filter it is written with (the row above taken off).
        private Picture finish() {
            Picture p = new Picture();
            int w = p.width = mBitmap.getWidth(), h = p.height = mBitmap.getHeight();
            ByteArrayOutputStream packed = new ByteArrayOutputStream(1 << 16);
            Deflater deflater = new Deflater(6);
            try (DeflaterOutputStream to = new DeflaterOutputStream(packed, deflater, 1 << 14)) {
                int[] pixels = new int[w];
                byte[] above = new byte[3 * w], row = new byte[3 * w], line = new byte[3 * w + 1];
                line[0] = 2;
                for (int y = 0; y < h; y++) {
                    mBitmap.getPixels(pixels, 0, w, 0, y, w, 1);
                    for (int x = 0, i = 0; x < w; x++) {
                        int c = pixels[x];
                        row[i++] = (byte) (c >> 16);
                        row[i++] = (byte) (c >> 8);
                        row[i++] = (byte) c;
                    }
                    for (int i = 0; i < row.length; i++) line[i + 1] = (byte) (row[i] - above[i]);
                    to.write(line);
                    byte[] was = above;
                    above = row;
                    row = was;
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);       // (memory takes every byte)
            } finally {
                deflater.end();
            }
            p.packed = packed.toByteArray();
            mCanvas = null;
            mBitmap.recycle();
            mBitmap = null;
            return p;
        }
    }

    public static final class PageInfo {
        private int mWidth, mHeight, mNumber;
        private Rect mContent;

        private PageInfo() {}

        public int getPageWidth() { return mWidth; }
        public int getPageHeight() { return mHeight; }
        public Rect getContentRect() { return mContent; }
        public int getPageNumber() { return mNumber; }

        public static final class Builder {
            private final PageInfo mInfo = new PageInfo();

            public Builder(int pageWidth, int pageHeight, int pageNumber) {
                if (pageWidth <= 0) throw new IllegalArgumentException("page width must be positive");
                if (pageHeight <= 0) throw new IllegalArgumentException("page width must be positive");
                if (pageNumber < 0) throw new IllegalArgumentException("pageNumber must be non negative");
                mInfo.mWidth = pageWidth;
                mInfo.mHeight = pageHeight;
                mInfo.mNumber = pageNumber;
            }

            public Builder setContentRect(Rect contentRect) {
                if (contentRect != null && (contentRect.left < 0 || contentRect.top < 0 || contentRect.right > mInfo.mWidth || contentRect.bottom > mInfo.mHeight))
                    throw new IllegalArgumentException("contentRect does not fit the page");
                mInfo.mContent = contentRect;
                return this;
            }

            public PageInfo create() {
                if (mInfo.mContent == null) mInfo.mContent = new Rect(0, 0, mInfo.mWidth, mInfo.mHeight);
                return mInfo;
            }
        }
    }

    /** The file: a catalog, the list of pages, and for each page itself, what it shows and its picture. */
    private static final class Writer {
        private final OutputStream mOut;
        private final List<Long> mAt = new ArrayList<>();
        private long mWritten;

        Writer(OutputStream out) { mOut = out; }

        private void put(byte[] bytes) throws IOException { mOut.write(bytes); mWritten += bytes.length; }
        private void put(String text) throws IOException { put(text.getBytes("ISO-8859-1")); }
        private void begin() throws IOException { mAt.add(mWritten); put(mAt.size() + " 0 obj\n"); }
        private void stream(String about, byte[] bytes) throws IOException {
            put("<<" + about + "/Length " + bytes.length + ">>\nstream\n");
            put(bytes);
            put("\nendstream\nendobj\n");
        }

        void write(List<PageInfo> pages, List<Picture> pictures) throws IOException {
            int n = pages.size();
            StringBuilder kids = new StringBuilder();
            for (int i = 0; i < n; i++) kids.append(3 + 3 * i).append(" 0 R ");
            put("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
            begin();
            put("<</Type/Catalog/Pages 2 0 R>>\nendobj\n");
            begin();
            put("<</Type/Pages/Count " + n + "/Kids[" + kids.toString().trim() + "]>>\nendobj\n");
            for (int i = 0; i < n; i++) {
                PageInfo info = pages.get(i);
                Picture p = pictures.get(i);
                begin();
                put("<</Type/Page/Parent 2 0 R/MediaBox[0 0 " + info.mWidth + " " + info.mHeight + "]/Resources<</XObject<</P " + (5 + 3 * i) + " 0 R>>>>/Contents " + (4 + 3 * i)
                    + " 0 R>>\nendobj\n");
                begin();
                stream("", ("q " + info.mWidth + " 0 0 " + info.mHeight + " 0 0 cm /P Do Q").getBytes("ISO-8859-1"));
                begin();
                stream("/Type/XObject/Subtype/Image/Width " + p.width + "/Height " + p.height + "/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode"
                    + "/DecodeParms<</Predictor 15/Colors 3/Columns " + p.width + ">>", p.packed);
            }
            long xref = mWritten;
            StringBuilder table = new StringBuilder("xref\n0 " + (mAt.size() + 1) + "\n0000000000 65535 f \n");
            for (long at : mAt) table.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", at));
            put(table + "trailer\n<</Size " + (mAt.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + xref + "\n%%EOF\n");
            mOut.flush();
        }
    }
}
