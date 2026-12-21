package megler.test.isolated.browser;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** A drawable class of the split "browser" that the base's res/drawable/split_dot.xml names by its tag (Browser's step "split-drawable"). */
public class SplitDot extends Drawable {
    @Override public void draw(Canvas canvas) {}
    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
