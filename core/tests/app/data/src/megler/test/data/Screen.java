package megler.test.data;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * What the screen shows (megler.ViewRoot's picture of it), one thing after the other, each waited for: frames come when they come. A line
 * in the log at the end, "&lt;name&gt; ok" or what was not seen, with the colours at the given places then.
 */
final class Screen {
    interface Seen { boolean on(Bitmap screen); }

    private final String mName;
    private final int[][] mPlaces;
    private final StringBuilder mBad = new StringBuilder();
    private final Handler mLater = new Handler(Looper.getMainLooper());

    Screen(String name, int[]... places) {
        mName = name;
        mPlaces = places;
    }

    void until(String what, Seen seen, Runnable then) { until(what, seen, SystemClock.uptimeMillis(), then); }
    private void until(String what, Seen seen, long since, Runnable then) {
        try {
            Bitmap screen = now();
            if (screen == null || !seen.on(screen)) {
                if (SystemClock.uptimeMillis() - since < 15000) {
                    mLater.postDelayed(() -> until(what, seen, since, then), 60);
                    return;
                }
                mBad.append(what).append(": not seen");
                if (screen != null) for (int[] at : mPlaces) mBad.append(' ').append(at[0]).append(',').append(at[1]).append('=').append(hex(screen, at[0], at[1]));
                mBad.append("; ");
            }
            then.run();
        } catch (Exception e) {
            Log.i("DataTest", mName + " FAILED " + mBad + what + ": " + e);
        }
    }
    void done() { Log.i("DataTest", mName + (mBad.length() == 0 ? " ok" : " FAILED " + mBad)); }

    /** The screen's picture, the frame that is being drawn done; null before the first. */
    static Bitmap now() {
        try {
            java.lang.reflect.Field f = Class.forName("megler.ViewRoot").getDeclaredField("sScreen");
            f.setAccessible(true);
            Class.forName("megler.Gfx").getMethod("frameWait").invoke(null);
            return (Bitmap) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
    static String hex(Bitmap b, int x, int y) { return Integer.toHexString(b.getPixel(x, y)); }
    /** How much darker than white a point is. */
    static int dark(Bitmap b, int x, int y) { return 255 - Color.green(b.getPixel(x, y)); }
}
