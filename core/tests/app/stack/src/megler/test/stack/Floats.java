package megler.test.stack;

import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** A service's window over everything, as a floating button or a menu over a game has it ("Display over other apps"): green, in the middle of the screen; it takes touches and no keys. */
public class Floats extends Service {
    private View mShown;
    private static Floats sNow;
    /** Whether the window is on the screen, by the window manager's own word (its view is not told, as on Android). */
    static String state() {
        try {
            final Object root = sNow == null || sNow.mShown == null ? null : Class.forName("megler.ViewRoot").getMethod("of", View.class).invoke(null, sNow.mShown);
            return root == null ? "none" : (Boolean) root.getClass().getMethod("hidden").invoke(root) ? "hidden" : "shown";
        } catch (ReflectiveOperationException e) { return "" + e; }
    }
    @Override public int onStartCommand(Intent i, int flags, int id) {
        mShown = new View(this);
        mShown.setBackgroundColor(0xFF00C040);
        mShown.setOnClickListener(v -> Scenes.tapped());
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(120, 80, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        getSystemService(WindowManager.class).addView(mShown, lp);
        sNow = this;
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() {
        if (mShown != null) getSystemService(WindowManager.class).removeView(mShown);
        sNow = null;
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
