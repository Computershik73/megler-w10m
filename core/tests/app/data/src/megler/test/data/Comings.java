package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.PopupWindow;

/** A window comes and goes by the animations of its style: a dialog that slides in from the left and fades away, with its dimming; a popup by an app's style, its content gone from it already; one that has none is there at once. */
final class Comings {
    private static final int BLUE = 0xFF2040C0;
    private Comings() {}
    private static boolean blue(Bitmap b, int x, int y) { return b.getPixel(x, y) == BLUE; }
    /* Between the page's white and the window's blue. */
    private static boolean between(int c) { return Color.red(c) > 0x28 && Color.red(c) < 0xF0 && Color.blue(c) >= 0xBE; }

    static void start(Activity a) {
        final Dialog page = new Dialog(a, android.R.style.Theme_Material_Light_NoActionBar);
        final View white = new View(a);
        white.setBackgroundColor(Color.WHITE);
        page.setContentView(white);
        page.show();
        final Dialog d = new Dialog(a, R.style.Comes);
        final Window w = d.getWindow();
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(new View(a));
        w.setBackgroundDrawable(new ColorDrawable(BLUE));
        w.setElevation(0);
        Shadows.place(w, 200, 200);
        w.setLayout(100, 100);
        final Screen s = new Screen("windows-come", new int[] { 150, 250 }, new int[] { 250, 250 }, new int[] { 20, 700 });
        final int white6 = 0x66;
        s.until("a white page", b -> b.getPixel(250, 250) == Color.WHITE && b.getPixel(20, 700) == Color.WHITE, () -> {
            d.show();
            s.until("a dialog on its way, the page half dark", b -> blue(b, 150, 250) && Color.red(b.getPixel(20, 700)) > white6 + 4 && Color.red(b.getPixel(20, 700)) < 0xFC, () ->
                s.until("and in its place, the page dark", b -> blue(b, 250, 250) && !blue(b, 150, 250) && Color.red(b.getPixel(20, 700)) == white6, () -> {
                    d.dismiss();
                    s.until("going: seen through, the page less dark", b -> !blue(b, 250, 250) && Color.red(b.getPixel(250, 250)) < 0xF0 && Color.red(b.getPixel(20, 700)) > white6 + 4 && Color.red(b.getPixel(20, 700)) < 0xFC, () ->
                        s.until("gone", b -> b.getPixel(250, 250) == Color.WHITE && b.getPixel(20, 700) == Color.WHITE, () -> popup(a, white, page, s)));
                }));
        });
    }
    private static void popup(Activity a, View white, Dialog page, Screen s) {
        final View in = new View(a);
        in.setBackgroundColor(BLUE);
        final PopupWindow p = new PopupWindow(in, 100, 100);
        p.setAnimationStyle(R.style.ComesAndGoes);
        p.showAtLocation(white, Gravity.TOP | Gravity.LEFT, 200, 200);
        s.until("a popup on its way", b -> blue(b, 150, 250), () -> s.until("in its place", b -> blue(b, 250, 250) && !blue(b, 150, 250), () -> {
            p.dismiss();
            s.until("going, though what was in it is its app's again", b -> in.getParent() == null && between(b.getPixel(250, 250)), () -> s.until("gone too", b -> b.getPixel(250, 250) == Color.WHITE, () -> {
                final PopupWindow q = new PopupWindow(in, 100, 100);
                q.showAtLocation(white, Gravity.TOP | Gravity.LEFT, 200, 200);
                s.until("one without a style", b -> blue(b, 250, 250), () -> {
                    q.dismiss();
                    s.until("gone at once", b -> b.getPixel(250, 250) == Color.WHITE, () -> { s.done(); asked(a, page); });
                });
            }));
        }));
    }
    /** A view all of which has another colour asks for a corner of itself to be drawn again: hardware-accelerated drawing takes no notice of the rectangle. */
    private static void asked(Activity a, Dialog page) {
        final int red = 0xFFC04020;
        final int[] colour = { BLUE };
        final View halves = new View(a) {
            private final Paint mPaint = new Paint();
            @Override protected void onDraw(Canvas c) {
                mPaint.setColor(colour[0]);
                c.drawRect(0, 0, getWidth() / 2, getHeight(), mPaint);
                c.drawRect(getWidth() / 2, 0, getWidth(), getHeight(), mPaint);
            }
        };
        page.setContentView(halves);
        final Screen s = new Screen("part-asked", new int[] { 4, 60 }, new int[] { 200, 400 }, new int[] { 460, 700 });
        s.until("blue", b -> blue(b, 200, 400) && blue(b, 460, 700), () -> {
            colour[0] = red;
            halves.invalidate(0, 0, 10, 10);
            s.until("all of it red", b -> b.getPixel(200, 400) == red && b.getPixel(460, 700) == red, () -> { page.dismiss(); s.done(); Heard.start(a); });
        });
    }
}
