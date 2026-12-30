package megler;

/**
 * Chromium's WebView drawn on the graphics processor: the platform's draw functor (AwDrawFn), whose table, render thread and
 * pictures are core/src/drivers/mg_java_webview.c's. A WebView's canvas in a view list says it is hardware-accelerated while
 * {@link #on} (android.view.View.drawFromParent); Chromium then has the platform draw its functor
 * (android.webkit.WebViewDelegate.drawWebViewFunctor), which android.webkit.WebView does with {@link #draw} and records as a
 * picture the shell keeps (Canvas.meglerDrawTexture). Where drawing fails again and again, {@link #off} has pages drawn in
 * software from then on, as they were before. A draw that takes long is no failure: the UI thread waits for it a while, and
 * a draw not answered in that time is withdrawn and the WebView shows its last picture ({@link #BUSY}) until the render
 * thread answers again.
 */
public final class WebFunctors {
    private WebFunctors() {}

    /** {@link #draw}'s answer where the render thread did not take the request, which was withdrawn, or was not asked. */
    public static final long BUSY = -1;

    private static int sOn = -1;
    private static int sFailures;

    /** Whether Chromium has the draw functor's table and pages are drawn on the graphics processor. */
    public static boolean on() {
        if (sOn < 0) sOn = nativeOn() ? 1 : 0;
        return sOn > 0;
    }

    /** A functor drawn (true) or not (false); after three failures in a row, pages are drawn in software from then on. */
    public static void drew(boolean ok) {
        if (ok) { sFailures = 0; return; }
        if (++sFailures >= 3) off();
    }

    /** Pages drawn in software from now on. */
    public static void off() {
        if (sOn != 0) android.util.Log.w("WebView", "pages are drawn in software from now on: the draw functor could not be drawn");
        sOn = 0;
    }

    private static native boolean nativeOn();

    /**
     * The functor drawn now on the WebView's render thread, the part of its view at (left, top), width x height in the view's
     * coordinates (with its scroll): the shell's id of its picture and the size of the surface it was drawn on
     * (id | width << 32 | height << 48), the part at the surface's top left; 0 when it could not be drawn. A draw not
     * answered in four seconds is withdrawn -- whether the render thread had begun it or not -- and {@link #BUSY} is
     * answered, as it is at once from then until the render thread answers again; the UI thread goes on meanwhile, so that
     * Chromium's frame future can be signaled on its loop. `solid`: the page hides what is behind it. One that lets it be seen
     * (WebView.setBackgroundColor) is a picture among the views, never in a window of its own under them (wv_window).
     */
    public static native long draw(int functor, int left, int top, int width, int height, boolean solid);

    /**
     * What Chromium made with the render thread's context for this functor let go of there, and waited for: an Android 9 functor's
     * (WebViewDelegate.invokeDrawGlFunctor), whose WebView asks for it before it goes, and as its memory is trimmed.
     */
    public static native void process(int functor);
}
