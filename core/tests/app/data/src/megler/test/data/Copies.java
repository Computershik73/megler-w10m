package megler.test.data;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** PixelCopy: what a surface and what a window show, in a bitmap, and the answer to every request. Once the activity's window is laid out. */
final class Copies {
    private Copies() {}

    private interface Ask { void ask(PixelCopy.OnPixelCopyFinishedListener told, Handler on); }

    /* The answer to a request: its number, -1 where none came, -2 where the asking failed. */
    private static int answer(Handler on, Ask ask) throws InterruptedException {
        int[] got = { -1 };
        CountDownLatch told = new CountDownLatch(1);
        try { ask.ask(result -> { got[0] = result; told.countDown(); }, on); } catch (IllegalArgumentException e) { return -2; }
        told.await(10, TimeUnit.SECONDS);
        return got[0];
    }
    private static void same(StringBuilder bad, String what, Object want, Object is) { if (!want.equals(is)) bad.append(what).append(": ").append(is).append(", not ").append(want).append("; "); }

    private static String all(Activity a) throws InterruptedException {
        StringBuilder bad = new StringBuilder();
        HandlerThread thread = new HandlerThread("copies");
        thread.start();
        Handler on = new Handler(thread.getLooper());

        SurfaceTexture texture = new SurfaceTexture(0);
        texture.setDefaultBufferSize(40, 20);
        Surface surface = new Surface(texture);
        Bitmap small = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888);
        same(bad, "a surface with no frame yet", PixelCopy.ERROR_SOURCE_NO_DATA, answer(on, (told, h) -> PixelCopy.request(surface, small, told, h)));
        Canvas c = surface.lockCanvas(null);
        c.drawColor(0xff102030);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(0xffa0b0c0);
        c.drawRect(20, 0, 40, 20, p);
        surface.unlockCanvasAndPost(c);
        same(bad, "a surface", PixelCopy.SUCCESS, answer(on, (told, h) -> PixelCopy.request(surface, small, told, h)));
        same(bad, "its picture at half its size", "ff102030 ffa0b0c0", Integer.toHexString(small.getPixel(4, 5)) + " " + Integer.toHexString(small.getPixel(15, 5)));
        same(bad, "a part of it", PixelCopy.SUCCESS, answer(on, (told, h) -> PixelCopy.request(surface, new Rect(20, 0, 40, 20), small, told, h)));
        same(bad, "that part's picture", "ffa0b0c0 ffa0b0c0", Integer.toHexString(small.getPixel(3, 5)) + " " + Integer.toHexString(small.getPixel(15, 5)));
        same(bad, "a part of no size", -2, answer(on, (told, h) -> PixelCopy.request(surface, new Rect(5, 5, 5, 5), small, told, h)));
        surface.release();
        same(bad, "a released surface", -2, answer(on, (told, h) -> PixelCopy.request(surface, small, told, h)));

        /* The window: asked from this thread, and compared with its views drawn on the main one. */
        android.view.View decor = a.getWindow().getDecorView();
        int w = decor.getWidth(), h = decor.getHeight();
        if (w == 0 || h == 0) return bad.append("the window has no size").toString();
        Bitmap shown = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888), copy = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888), part = Bitmap.createBitmap(50, 30, Bitmap.Config.ARGB_8888);
        same(bad, "a window", PixelCopy.SUCCESS, answer(on, (told, t) -> PixelCopy.request(a.getWindow(), copy, told, t)));
        same(bad, "a part of a window", PixelCopy.SUCCESS, answer(on, (told, t) -> PixelCopy.request(a.getWindow(), new Rect(10, 40, 60, 70), part, told, t)));
        CountDownLatch drawn = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> { decor.draw(new Canvas(shown)); drawn.countDown(); });
        drawn.await(10, TimeUnit.SECONDS);
        int differ = 0, clear = 0;
        for (int y = 0; y < h; y += 3) for (int x = 0; x < w; x += 3) {
            int v = copy.getPixel(x, y);
            if (v != shown.getPixel(x, y)) differ++;
            if (v >>> 24 == 0) clear++;
        }
        /* (A line of the activity's text may have changed between the two.) */
        if (differ > w * h / 9 / 10 || clear > w * h / 9 / 10) bad.append("the window's copy: ").append(differ).append(" of ").append(w * h / 9).append(" pixels differ, ").append(clear).append(" are clear; ");
        same(bad, "the part's picture", Integer.toHexString(copy.getPixel(12, 42)), Integer.toHexString(part.getPixel(2, 2)));
        thread.quitSafely();
        return bad.toString();
    }

    static void start(Activity a) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> new Thread(() -> {
            String bad;
            try { bad = all(a); } catch (Throwable t) { Log.w("DataTest", "pixel-copy", t); bad = t.toString(); }
            Log.i("DataTest", "pixel-copy " + (bad.isEmpty() ? "ok" : "FAILED " + bad));
        }, "pixel-copy").start(), 1500);
    }
}
