package megler.test.stack;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

/** Dialogs that fill the screen, one after the other: where each lies and what it is told of the system's bars. The first is a sheet as Telegram has them. */
final class Sheets {
    interface Said { void all(String s); }
    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final String[] NAMES = { "a sheet", "floating", "as high as the screen", "in the screen", "without limits" };
    private static final int MATCH = WindowManager.LayoutParams.MATCH_PARENT;

    static void begin(Activity p, Said said) {
        final WindowInsets i = p.getWindow().getDecorView().getRootWindowInsets();
        if (i == null || i.getSystemWindowInsetTop() != 60) { sHandler.postDelayed(() -> begin(p, said), 50); return; }
        one(p, 0, "", said);
    }
    private static void one(Activity p, int k, String before, Said said) {
        final Dialog d = new Dialog(p, k == 0 ? android.R.style.Theme_Translucent_NoTitleBar : android.R.style.Theme_DeviceDefault_Dialog);
        final Window w = d.getWindow();
        final View all = new View(p);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(all);
        w.setLayout(MATCH, k == 2 ? 800 : MATCH);
        w.setGravity(Gravity.TOP | Gravity.LEFT);
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        if (k == 0) {
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR);
            all.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            final Behind behind = new Behind();
            all.setBackground(behind);
            /* (Nothing at first: it comes with the sheet, after the window's first pictures.) */
            sHandler.postDelayed(() -> behind.setAlpha(0x80), 150);
        }
        if (k == 3) w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        if (k == 4) w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        d.show();
        sHandler.postDelayed(() -> {
            final View v = w.getDecorView();
            final WindowInsets i = v.getRootWindowInsets();
            final int[] at = new int[2];
            v.getLocationOnScreen(at);
            final String now = before + (k > 0 ? "; " : "") + NAMES[k] + " " + at[0] + "," + at[1] + " " + v.getWidth() + "x" + v.getHeight() + " told " + i.getSystemWindowInsetTop() + "/" + i.getSystemWindowInsetBottom();
            if (k == 0) Log.i("StackTest", "a sheet over the page");
            sHandler.postDelayed(() -> {
                d.dismiss();
                if (k + 1 < NAMES.length) one(p, k + 1, now, said); else said.all(now);
            }, k == 0 ? 1500 : 0);
        }, 250);
    }
    /** What a sheet of Telegram's paints behind itself: not over what is there but in its place. */
    private static final class Behind extends Drawable {
        private final Paint mPaint = new Paint();
        Behind() { mPaint.setColor(0); mPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); }
        @Override public void draw(Canvas c) { if (mPaint.getAlpha() != 0) c.drawRect(getBounds(), mPaint); }
        @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
