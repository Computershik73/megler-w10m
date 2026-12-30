package megler;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;

/**
 * A page's element in full screen -- a film, most of all -- where pages are drawn in software (there is no draw functor: megler.WebFunctors). Chromium
 * shows it in a view of its own (AwContents' FullScreenView), which the app puts into its window (WebChromeClient.onShowCustomView), and draws the page
 * there as it did in the WebView. To the framework that view was one like any other: the canvas of its display list says that it is
 * hardware-accelerated, so Chromium made a draw functor, by a table it had never been given, and the app ended on the NULL in it (every phone with
 * BlackBerry 10; 2026-12-28). Megler's own VM makes an exception of such a fault, and the film was black there.
 *
 * So the view is what a WebView is whose page is drawn in software (android.view.View asks is()): it has no list of its own, its canvas says that it is
 * not accelerated, and its frame is drawn through one of two bitmaps in turn, with the bitmap Chromium makes for itself in each frame used again --
 * android.webkit.WebView's meglerDrawThroughBitmap and meglerAuxBitmap have the reasons for both. One page is in full screen at a time: its pictures go
 * once its view is out of the window.
 */
public final class FullPage {
    private FullPage() {}

    private static WeakReference<View> sOf = new WeakReference<>(null);
    private static Bitmap sLast, sSpare, sAux;
    private static Canvas sLastCanvas, sSpareCanvas;
    private static final Rect sArea = new Rect();
    private static boolean sDrawing, sWatched;

    /** Whether it is such a view: a frame of Chromium's own code, the WebView's class loader's, while pages are drawn in software. */
    public static boolean is(View v) {
        if (!(v instanceof FrameLayout)) return false;
        final ClassLoader webView = WebViewFlags.loader();
        return webView != null && v.getClass().getClassLoader() == webView && !WebFunctors.on();
    }

    /** The view's onDraw (`page`), on a canvas that is not accelerated: what the window shows of the view, through a bitmap. */
    public static void draw(View v, Canvas canvas, Consumer<Canvas> page) {
        final Rect a = sArea;
        final int sx = v.getScrollX(), sy = v.getScrollY();
        if (!v.getLocalVisibleRect(a) || !a.intersect(sx, sy, sx + v.getWidth(), sy + v.getHeight())) return;
        if (sOf.get() != v) {
            drop();
            sOf = new WeakReference<>(v);
            android.util.Log.i("WebView", "a page's element in full screen, drawn in software through a bitmap of " + a.width() + "x" + a.height());
        }
        final int w = a.width(), h = a.height();
        Bitmap b = sSpare;
        Canvas c = sSpareCanvas;
        if (b == null || b.getWidth() != w || b.getHeight() != h) {
            if (b != null) b.recycle();
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            c = new Canvas(b);
        } else {
            Gfx.bmEraseMemory(b.meglerNative(), 0);
        }
        final int save = c.save();
        c.translate(-a.left, -a.top);
        sDrawing = true;
        Bitmap.sMeglerAuxThread = Thread.currentThread();
        try {
            page.accept(c);
        } finally {
            Bitmap.sMeglerAuxThread = null;
            sDrawing = false;
        }
        c.restoreToCount(save);
        canvas.drawBitmap(b, a.left, a.top, null);
        sSpare = sLast;
        sSpareCanvas = sLastCanvas;
        sLast = b;
        sLastCanvas = c;
        if (!sWatched) {
            sWatched = true;
            new Handler(Looper.getMainLooper()).postDelayed(FullPage::look, 2000);
        }
    }

    /** Chromium's own bitmap for the frame being drawn, erased (android.webkit.WebView.meglerAuxBitmap); null: it is not one of those. */
    public static Bitmap auxBitmap(int w, int h, Bitmap.Config c) {
        if (!sDrawing || c != Bitmap.Config.ARGB_8888 || w != sArea.width() || h != sArea.height()) return null;
        if (sAux != null && !sAux.isRecycled() && sAux.getWidth() == w && sAux.getHeight() == h) {
            Gfx.bmEraseMemory(sAux.meglerNative(), 0);
            return sAux;
        }
        if (sAux != null) sAux.recycle();
        // (made as any other bitmap: not this question again meanwhile)
        Bitmap.sMeglerAuxThread = null;
        try {
            sAux = Bitmap.createBitmap(w, h, c);
        } finally {
            Bitmap.sMeglerAuxThread = Thread.currentThread();
        }
        return sAux;
    }

    /* The page out of full screen, its view out of the window: some megabytes each of the three. */
    private static void look() {
        final View v = sOf.get();
        if (v != null && v.isAttachedToWindow()) {
            new Handler(Looper.getMainLooper()).postDelayed(FullPage::look, 2000);
            return;
        }
        sWatched = false;
        sOf = new WeakReference<>(null);
        drop();
    }

    private static void drop() {
        for (Bitmap b : new Bitmap[] { sLast, sSpare, sAux }) if (b != null) b.recycle();
        sLast = sSpare = sAux = null;
        sLastCanvas = sSpareCanvas = null;
    }
}
