package megler.test.wvbench;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * One WebView filling the window, and nothing else, for measuring the WebView's drawing (the
 * player's log: gpu: 10 s, gfx: the render thread, java: frames, webview: draw functor N drawn/asked) without an app's own
 * views around it. The page is the first line of the app's flags/wvbench-url file, or the animation the app brings
 * (assets/anim.html).
 */
public class Main extends Activity {
    private static final String T = "WVBench";
    private static final String DEFAULT_URL = "file:///android_asset/anim.html";
    private WebView web;

    private String url() {
        try {
            String dir = (String) Class.forName("megler.Native").getMethod("dataDir").invoke(null);
            java.io.File f = new java.io.File(dir, "flags/wvbench-url");
            if (f.isFile()) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
                try {
                    String line = r.readLine();
                    if (line != null && line.trim().length() > 0) return line.trim();
                } finally {
                    r.close();
                }
            }
        } catch (Throwable t) {
            Log.w(T, "the url file could not be read: " + t);
        }
        return DEFAULT_URL;
    }

    /** The script of flags/wvbench-js, put into each page once it has content (a probe of the page's own frames and input), or null. */
    private String probe() {
        try {
            String dir = (String) Class.forName("megler.Native").getMethod("dataDir").invoke(null);
            java.io.File f = new java.io.File(dir, "flags/wvbench-js");
            if (f.isFile()) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
                try {
                    StringBuilder b = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) b.append(line).append('\n');
                    return b.length() > 0 ? b.toString() : null;
                } finally {
                    r.close();
                }
            }
        } catch (Throwable t) {
            Log.w(T, "the js file could not be read: " + t);
        }
        return null;
    }

    private void injectProbe() {
        final String js = probe();
        if (js == null) return;
        Log.i(T, "js injected " + js.length() + " bytes");
        web.evaluateJavascript(js, null);
    }

    /** Whether flags/wvbench-touch is there: each touch's age and how long the WebView's own handler took, in the log. */
    private static boolean touchFlag() {
        try {
            String dir = (String) Class.forName("megler.Native").getMethod("dataDir").invoke(null);
            return new java.io.File(dir, "flags/wvbench-touch").isFile();
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class BenchWebView extends WebView {
        private final boolean logTouch;
        BenchWebView(Activity a, boolean logTouch) { super(a); this.logTouch = logTouch; }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            final int action = e.getActionMasked();
            if (!logTouch || action == MotionEvent.ACTION_MOVE) return super.onTouchEvent(e);
            final long before = SystemClock.uptimeMillis(), t0 = System.nanoTime();
            Log.i(T, "touch " + MotionEvent.actionToString(action) + " age=" + (before - e.getEventTime()) + " ev=" + e.getEventTime() + " now=" + before);
            final boolean r = super.onTouchEvent(e);
            Log.i(T, "touch " + MotionEvent.actionToString(action) + " done ms=" + (System.nanoTime() - t0) / 1000000L
                    + " ageAfter=" + (SystemClock.uptimeMillis() - e.getEventTime()) + " r=" + r);
            return r;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new BenchWebView(this, touchFlag());
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageCommitVisible(WebView view, String u) {
                injectProbe();
            }

            @Override
            public void onPageFinished(WebView view, String u) {
                Log.i(T, "page finished " + u + " title=" + view.getTitle());
                injectProbe();
            }
        });
        setContentView(web);
        final String u = url();
        Log.i(T, "load " + u);
        web.loadUrl(u);
    }
}
