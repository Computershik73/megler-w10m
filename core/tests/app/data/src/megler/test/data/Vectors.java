package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.VectorDrawable;
import android.view.View;

/** Vector drawables: what is drawn of their parts. */
final class Vectors {
    private Vectors() {}

    private static Bitmap picture(Drawable d) {
        Bitmap b = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, 100, 60);
        d.draw(new Canvas(b));
        return b;
    }
    /* A row of it, looked at in the middle of each ten pixels: # where something is drawn. */
    private static String row(Bitmap b, int y) {
        StringBuilder s = new StringBuilder();
        for (int x = 5; x < 100; x += 10) s.append(Color.alpha(b.getPixel(x, y)) != 0 ? '#' : '.');
        return s.toString();
    }

    static String still(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        VectorDrawable v = (VectorDrawable) c.getDrawable(R.drawable.vector_parts);
        Bitmap b = picture(v);
        Animations.is(bad, "parts of lines", "..###..... ##......## ..........", row(b, 5) + " " + row(b, 15) + " " + row(b, 25));
        Animations.is(bad, "the first outline only", "###.......", row(b, 45));
        Animations.is(bad, "a hairline", "#####.....", row(b, 35));
        Animations.is(bad, "nothing of a group without a width", "..........", row(b, 55));
        v.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        Animations.is(bad, "mirrored", ".....###..", row(picture(v), 5));
        v.setAutoMirrored(false);
        Animations.is(bad, "not mirrored any more", "..###.....", row(picture(v), 5));
        VectorDrawable made = (VectorDrawable) VectorDrawable.class.getMethod("create", android.content.res.Resources.class, int.class).invoke(null, c.getResources(), R.drawable.vector_parts);
        Animations.is(bad, "made by its number", "100x60 ..###.....", made.getIntrinsicWidth() + "x" + made.getIntrinsicHeight() + " " + row(picture(made), 5));
        PorterDuffColorFilter f = new PorterDuffColorFilter(Color.RED, PorterDuff.Mode.SRC_IN);
        made.setColorFilter(f);
        Animations.is(bad, "its colour filter", "true ffff0000", (made.getColorFilter() == f) + " " + Integer.toHexString(picture(made).getPixel(35, 5)));
        return bad.toString();
    }
}
