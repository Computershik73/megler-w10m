package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.AnimatedVectorDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RotateDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RatingBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import java.util.TreeSet;

/** What bars are made of, as Android 14's: the layers of a drawable each within the paddings of those under it; a seek bar's track, thumb and marks, and a finger on it; a rating bar's stars. */
final class Bars {
    private Bars() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    /** A drawable of a size and with paddings of its own that notes where it is drawn. */
    private static class Box extends Drawable {
        private final int mW, mH;
        private final Rect mPad = new Rect();
        final StringBuilder drawn = new StringBuilder();
        int alpha = 255;
        Box(int w, int h) { mW = w; mH = h; }
        Box pad(int l, int t, int r, int b) { mPad.set(l, t, r, b); return this; }
        @Override public int getIntrinsicWidth() { return mW; }
        @Override public int getIntrinsicHeight() { return mH; }
        @Override public boolean getPadding(Rect p) { p.set(mPad); return (mPad.left | mPad.top | mPad.right | mPad.bottom) != 0; }
        @Override public void draw(Canvas c) {
            final RectF at = new RectF(getBounds());
            final Matrix m = new Matrix();
            c.getMatrix(m);
            m.mapRect(at);
            drawn.append(Math.round(at.left)).append(' ').append(Math.round(at.top)).append(' ').append(Math.round(at.right)).append(' ').append(Math.round(at.bottom)).append("; ");
        }
        @Override public void setAlpha(int a) { alpha = a; }
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    private static String at(Drawable d) { return d.getBounds().toShortString(); }
    private static String pads(Drawable d) { final Rect p = new Rect(); return d.getPadding(p) + " " + p.toShortString(); }
    private static void lay(View v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
    }
    private static Bitmap draw(View v) {
        final Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        return b;
    }

    /** The layers of a drawable. */
    static String layers(Context c) {
        final StringBuilder bad = new StringBuilder();
        final Box a = new Box(30, 20).pad(1, 2, 3, 4), b = new Box(28, 10).pad(5, 6, 7, 8), e = new Box(-1, -1);
        final LayerDrawable l = new LayerDrawable(new Drawable[] { a, b, e });
        l.setBounds(0, 0, 100, 100);
        is(bad, "each within those under it", "[0,0][100,100] [1,2][97,96] [6,8][90,88]", at(a) + " " + at(b) + " " + at(e));
        is(bad, "the paddings of all", "true [6,8][10,12]", pads(l));
        is(bad, "large enough for each", "32 20", l.getIntrinsicWidth() + " " + l.getIntrinsicHeight());
        l.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        l.setBounds(0, 0, 100, 101);
        is(bad, "stacked: each the whole", "[0,0][100,101] [0,0][100,101] [0,0][100,101]", at(a) + " " + at(b) + " " + at(e));
        is(bad, "the largest padding", "true [5,6][7,8]", pads(l));
        l.setPadding(9, -1, 0, 3);
        is(bad, "its own", "true [9,6][0,3] 9 -1 0 3", pads(l) + " " + l.getLeftPadding() + " " + l.getTopPadding() + " " + l.getRightPadding() + " " + l.getBottomPadding());
        l.setPaddingRelative(1, 2, 3, 4);
        is(bad, "by start and end", "true [1,2][3,4] 1 3 -1", pads(l) + " " + l.getStartPadding() + " " + l.getEndPadding() + " " + l.getLeftPadding());

        l.setLayerInset(1, 10, 11, 12, 13);
        is(bad, "a layer's insets", "10 11 12 13 [10,11][88,88]", l.getLayerInsetLeft(1) + " " + l.getLayerInsetTop(1) + " " + l.getLayerInsetRight(1) + " " + l.getLayerInsetBottom(1) + " " + at(b));
        l.setLayerInsetStart(1, 20);
        is(bad, "the start before the left", "10 20 [20,11][88,88]", l.getLayerInsetLeft(1) + " " + l.getLayerInsetStart(1) + " " + at(b));
        l.setLayerInsetRelative(1, 2, 3, 4, 5);
        is(bad, "all by start and end", "0 2 3 4 5 [2,3][96,96]", l.getLayerInsetLeft(1) + " " + l.getLayerInsetStart(1) + " " + l.getLayerInsetTop(1) + " " + l.getLayerInsetEnd(1) + " " + l.getLayerInsetBottom(1) + " " + at(b));
        l.setLayerSize(1, 20, 10);
        l.setLayerGravity(1, Gravity.RIGHT | Gravity.BOTTOM);
        is(bad, "a size of its own, in a corner", "20 10 [76,86][96,96]", l.getLayerWidth(1) + " " + l.getLayerHeight(1) + " " + at(b));

        final Drawable solid = new ColorDrawable(0xFF112233), half = new ColorDrawable(0x80112233), none = new ColorDrawable(0);
        is(bad, "seen through where one is", "-1 -3 -2", new LayerDrawable(new Drawable[] { solid, solid }).getOpacity() + " " + new LayerDrawable(new Drawable[] { solid, half }).getOpacity() + " " + new LayerDrawable(new Drawable[] { none, none }).getOpacity());
        l.setOpacity(PixelFormat.OPAQUE);
        is(bad, "or as it is told", "-1", l.getOpacity());

        final LayerDrawable x = (LayerDrawable) c.getDrawable(R.drawable.layers_told);
        x.setBounds(0, 0, 100, 100);
        is(bad, "one from XML", "1 7 -1 true [7,0][9,0] " + PixelFormat.OPAQUE, x.getPaddingMode() + " " + x.getStartPadding() + " " + x.getLeftPadding() + " " + pads(x) + " " + x.getOpacity());
        is(bad, "its layers", "3 -2147483648 5 [3,0][100,100] [0,45][100,55]", x.getLayerInsetStart(0) + " " + x.getLayerInsetEnd(0) + " " + x.getLayerInsetLeft(0) + " " + at(x.getDrawable(0)) + " " + at(x.getDrawable(1)));
        final LayerDrawable copy = (LayerDrawable) x.getConstantState().newDrawable();
        copy.setBounds(0, 0, 100, 100);
        is(bad, "a copy", "1 true [7,0][9,0] " + PixelFormat.OPAQUE + " [3,0][100,100]", copy.getPaddingMode() + " " + pads(copy) + " " + copy.getOpacity() + " " + at(copy.getDrawable(0)));
        return bad.toString();
    }

    /** What an XML picture says of itself. */
    static String told(Context c) {
        final StringBuilder bad = new StringBuilder();
        final BitmapDrawable b = (BitmapDrawable) c.getDrawable(R.drawable.picture_told);
        is(bad, "a picture", "true false false " + (Gravity.BOTTOM | Gravity.RIGHT) + " REPEAT null true 255", b.hasAntiAlias() + " " + b.isFilterBitmap() + " " + b.getPaint().isDither() + " " + b.getGravity() + " " + b.getTileModeX() + " " + b.getTileModeY() + " " + b.isAutoMirrored() + " " + b.getAlpha());
        b.setTileModeXY(null, null);
        b.setGravity(Gravity.FILL);
        b.setBounds(0, 0, 12, 10);
        b.setAlpha(255);
        final Bitmap seen = Bitmap.createBitmap(12, 10, Bitmap.Config.ARGB_8888);
        b.draw(new Canvas(seen));
        is(bad, "half seen through still, and in its colour", "80ff0000 255", Integer.toHexString(seen.getPixel(5, 5)) + " " + b.getAlpha());
        final Drawable copy = b.getConstantState().newDrawable();
        copy.setBounds(0, 0, 12, 10);
        seen.eraseColor(0);
        copy.draw(new Canvas(seen));
        is(bad, "and its copy", "80ff0000", Integer.toHexString(seen.getPixel(5, 5)));
        final android.graphics.drawable.NinePatchDrawable n = (android.graphics.drawable.NinePatchDrawable) c.getDrawable(R.drawable.nine_told);
        is(bad, "a nine-patch", "true true 255 -3", n.isAutoMirrored() + " " + n.getPaint().isDither() + " " + n.getAlpha() + " " + n.getOpacity());
        is(bad, "the picture itself as it was", "false 255", c.getDrawable(R.drawable.nine).isAutoMirrored() + " " + c.getDrawable(R.drawable.nine).getAlpha());
        return bad.toString();
    }

    private static SeekBar bar(Context c, Drawable track, Drawable thumb) {
        final SeekBar s = new SeekBar(c);
        s.setBackground(null);
        s.setPadding(10, 2, 20, 4);
        s.setProgressDrawable(track);
        s.setThumb(thumb);
        s.setSplitTrack(false);
        s.setMax(100);
        return s;
    }
    private static boolean touch(View v, int action, float x, float y, long from) {
        final MotionEvent e = MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, x, y, 0);
        try { return v.onTouchEvent(e); } finally { e.recycle(); }
    }
    private static final class Heard implements SeekBar.OnSeekBarChangeListener {
        final StringBuilder all = new StringBuilder();
        @Override public void onProgressChanged(SeekBar s, int p, boolean user) { all.append(p).append(user ? "u " : " "); }
        @Override public void onStartTrackingTouch(SeekBar s) { all.append("start "); }
        @Override public void onStopTrackingTouch(SeekBar s) { all.append("stop "); }
        String said() { final String s = all.toString().trim(); all.setLength(0); return s; }
    }

    /** A seek bar's parts, and a finger on it. */
    static String seek(Context c) {
        final StringBuilder bad = new StringBuilder();
        Box track = new Box(-1, 4), thumb = new Box(16, 12);
        SeekBar s = bar(c, track, thumb);
        is(bad, "the thumb half beyond the ends", "8", s.getThumbOffset());
        s.measure(View.MeasureSpec.makeMeasureSpec(230, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        s.setMaxHeight(6);
        s.setMinHeight(3);
        s.measure(View.MeasureSpec.makeMeasureSpec(230, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        is(bad, "as high as the thumb", 12 + 6, s.getMeasuredHeight());
        lay(s, 230, 36);
        /* (30 for the parts: the thumb at 9..21, the track 6 thick in its middle.) */
        is(bad, "the track from one padding to the other", "[0,12][200,18]", at(track));
        is(bad, "the thumb at the start", "[0,9][16,21]", at(thumb));
        s.setProgress(50);
        is(bad, "in the middle", "[100,9][116,21]", at(thumb));
        s.setProgress(100);
        is(bad, "at the end", "[200,9][216,21]", at(thumb));
        draw(s);
        is(bad, "drawn", "10 14 210 20; | 202 11 218 23; ", track.drawn + "| " + thumb.drawn);
        s.setThumbOffset(0);
        s.setProgress(99);
        s.setProgress(100);            /* (The thumb goes as the progress does.) */
        is(bad, "within the ends", "[184,9][200,21]", at(thumb));
        s.setThumbOffset(8);
        s.setMaxHeight(40);
        final Box wide = new Box(-1, 4);
        s.setProgressDrawable(wide);
        is(bad, "a track thicker than its thumb", "[0,0][200,30] [200,9][216,21]", at(wide) + " " + at(thumb));
        s.setMaxHeight(6);
        s.setEnabled(false);
        final int pale = wide.alpha;
        s.setEnabled(true);
        is(bad, "a disabled one's track, by its style", "255 255", pale + " " + wide.alpha);

        final Box mark = new Box(4, 6);
        s.setTickMark(mark);
        s.setMax(4);
        s.setProgress(1);
        mark.drawn.setLength(0);
        draw(s);
        is(bad, "a mark at each step", "8 15 12 21; 58 15 62 21; 108 15 112 21; 158 15 162 21; 208 15 212 21; ", mark.drawn);
        s.setMax(1);
        mark.drawn.setLength(0);
        draw(s);
        is(bad, "none where there is but one", "", mark.drawn);
        s.setTickMark(null);

        /* (A track that leaves room for its thumb.) */
        s = bar(c, new ColorDrawable(Color.RED), new Box(16, 12));
        s.setProgress(50);
        lay(s, 230, 36);
        Bitmap b = draw(s);
        is(bad, "a track under its thumb", "true true true", (b.getPixel(100, 17) == Color.RED) + " " + (b.getPixel(110, 17) == Color.RED) + " " + (b.getPixel(120, 17) == Color.RED));
        s.setSplitTrack(true);
        b = draw(s);
        is(bad, "one split round it", "true 0 true", (b.getPixel(100, 17) == Color.RED) + " " + b.getPixel(110, 17) + " " + (b.getPixel(120, 17) == Color.RED));

        /* A finger where nothing scrolls. */
        final Heard heard = new Heard();
        final FrameLayout still = new FrameLayout(c);
        s = bar(c, new Box(-1, 4), new Box(16, 12));
        still.addView(s);
        lay(still, 230, 36);
        s.setOnSeekBarChangeListener(heard);
        final long now = SystemClock.uptimeMillis();
        touch(s, MotionEvent.ACTION_DOWN, 110, 10, now);
        is(bad, "moves the thumb at once", "start 50u", heard.said());
        touch(s, MotionEvent.ACTION_MOVE, 160, 10, now);
        touch(s, MotionEvent.ACTION_MOVE, 5, 10, now);
        touch(s, MotionEvent.ACTION_MOVE, 225, 10, now);
        touch(s, MotionEvent.ACTION_UP, 225, 10, now);
        is(bad, "and as it goes, to either end", "75u 0u 100u stop", heard.said());
        touch(s, MotionEvent.ACTION_DOWN, 206, 10, now);
        touch(s, MotionEvent.ACTION_UP, 206, 10, now);
        is(bad, "a thumb held beside its middle stays", "start stop", heard.said());
        s.setEnabled(false);
        is(bad, "not where it is disabled", "false", touch(s, MotionEvent.ACTION_DOWN, 110, 10, now));
        s.setEnabled(true);

        /* And where a page scrolls: not before it goes sideways. */
        final ScrollView page = new ScrollView(c);
        s = bar(c, new Box(-1, 4), new Box(16, 12));
        page.addView(s, new FrameLayout.LayoutParams(230, 36));
        lay(page, 230, 36);
        s.setOnSeekBarChangeListener(heard);
        final int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        touch(s, MotionEvent.ACTION_DOWN, 110, 10, now);
        touch(s, MotionEvent.ACTION_MOVE, 110 + slop, 40, now);
        touch(s, MotionEvent.ACTION_CANCEL, 110, 60, now);
        is(bad, "a page scrolled by a finger on it leaves it", "", heard.said());
        touch(s, MotionEvent.ACTION_DOWN, 110, 10, now);
        touch(s, MotionEvent.ACTION_MOVE, 110 + slop + 1, 10, now);
        is(bad, "one that goes sideways has it", "start true", heard.said().split(" ")[0] + " " + (s.getProgress() > 50 && s.isPressed()));
        touch(s, MotionEvent.ACTION_CANCEL, 110, 10, now);
        is(bad, "until it is taken away", "stop false", heard.said() + " " + s.isPressed());
        s.setProgress(0);
        heard.said();
        touch(s, MotionEvent.ACTION_DOWN, 60, 10, now);
        touch(s, MotionEvent.ACTION_UP, 60, 10, now);
        is(bad, "a tap has the thumb go there", "start 25u stop", heard.said());

        s.setMax(1000);
        is(bad, "a key's step", "50", s.getKeyProgressIncrement());
        s.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
        is(bad, "a key", "75", s.getProgress());
        return bad.toString();
    }

    private static BitmapDrawable star(Context c, int colour) {
        /* (10 x 8, all of its colour: the test's own drawing takes a picture that is laid side by side for its first pixel.) */
        final Bitmap b = Bitmap.createBitmap(10, 8, Bitmap.Config.ARGB_8888);
        b.eraseColor(colour);
        return new BitmapDrawable(c.getResources(), b);
    }
    private static LayerDrawable stars(Context c) {
        final LayerDrawable l = new LayerDrawable(new Drawable[] { star(c, Color.RED), star(c, Color.GREEN), star(c, Color.BLUE) });
        l.setId(0, android.R.id.background);
        l.setId(1, android.R.id.secondaryProgress);
        l.setId(2, android.R.id.progress);
        return l;
    }
    private static String row(Bitmap b, int y, int... xs) {
        final StringBuilder s = new StringBuilder();
        for (int x : xs) { final int p = b.getPixel(x, y); s.append(p == Color.RED ? 'r' : p == Color.GREEN ? 'g' : p == Color.BLUE ? 'b' : p == 0 ? '.' : '?'); }
        return s.toString();
    }

    /** Bars made of pictures side by side: a rating bar's stars, an app's own. */
    static String pictures(Context c) {
        final StringBuilder bad = new StringBuilder();
        final ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setPadding(0, 0, 0, 0);
        p.setProgressDrawableTiled(stars(c));
        final LayerDrawable made = (LayerDrawable) p.getProgressDrawable();
        is(bad, "what is behind, and what is clipped", "true true true", (made.getDrawable(0) instanceof BitmapDrawable) + " " + (made.getDrawable(1) instanceof ClipDrawable) + " " + (made.findDrawableByLayerId(android.R.id.progress) instanceof ClipDrawable));
        p.setMax(100);
        p.setProgress(25);
        p.setSecondaryProgress(50);
        lay(p, 40, 8);
        is(bad, "a picture after the other", "REPEAT CLAMP bbggrrrr", ((BitmapDrawable) made.getDrawable(0)).getTileModeX() + " " + ((BitmapDrawable) made.getDrawable(0)).getTileModeY() + " " + row(draw(p), 4, 4, 8, 14, 18, 24, 28, 34, 38));

        final RatingBar r = new RatingBar(c, null, 0, R.style.Stars);
        is(bad, "a style's stars", "true", r.getProgressDrawable() instanceof LayerDrawable);
        r.setNumStars(4);
        r.setStepSize(0.5f);
        r.setRating(1.5f);
        is(bad, "steps", "8 3 4 1.5 0.5", r.getMax() + " " + r.getProgress() + " " + r.getSecondaryProgress() + " " + r.getRating() + " " + r.getStepSize());
        r.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        final int one = r.getMeasuredWidth() / 4, w = c.getDrawable(R.drawable.star).getIntrinsicWidth();
        is(bad, "as wide as its stars", "12 48", w + " " + r.getMeasuredWidth());

        final String[] heard = { "" };
        r.setOnRatingBarChangeListener((bar, rating, user) -> heard[0] += rating + (user ? "u " : " "));
        lay(r, w * 4, 40);
        final long now = SystemClock.uptimeMillis();
        touch(r, MotionEvent.ACTION_DOWN, one * 2 + one / 4f, 5, now);
        touch(r, MotionEvent.ACTION_UP, one * 2 + one / 4f, 5, now);
        is(bad, "a star that is touched is given whole or by half", "2.5u ", heard[0]);
        r.setIsIndicator(true);
        is(bad, "not where it only shows", "false 2.5", touch(r, MotionEvent.ACTION_DOWN, 3, 5, now) + " " + r.getRating());

        /* A bar with no drawable at all shows nothing. */
        final ProgressBar bare = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bare.setPadding(0, 0, 0, 0);
        bare.setProgressDrawable(null);
        bare.setProgress(50);
        lay(bare, 40, 8);
        final Bitmap b = draw(bare);
        int seen = 0;
        for (int x = 0; x < 40; x++) for (int y = 0; y < 8; y++) if (b.getPixel(x, y) != 0) seen++;
        is(bad, "one of none", 0, seen);
        return bad.toString();
    }

    private static final class Told extends ProgressBar {
        final StringBuilder set = new StringBuilder();
        Told(Context c, int style) { super(c, null, 0, style); }
        @Override public synchronized void setProgress(int p) { if (set != null) set.append(p).append(' '); super.setProgress(p); }
    }

    /** What is shown of a wait, and of a progress that is set from elsewhere. */
    static String moves(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        ProgressBar p = new ProgressBar(c, null, 0, R.style.Waits);
        is(bad, "a style's own drawable and time", "true false true", p.isIndeterminate() + " " + (p.getIndeterminateDrawable() == null) + " " + (p.getInterpolator() instanceof AccelerateInterpolator));
        final RotateDrawable turns = (RotateDrawable) p.getIndeterminateDrawable();
        is(bad, "a turn's middle", "0.25 true 10.0 false", turns.getPivotX() + " " + turns.isPivotXRelative() + " " + turns.getPivotY() + " " + turns.isPivotYRelative());
        p.setPadding(0, 0, 0, 0);
        lay(p, 24, 24);
        draw(p);
        is(bad, "still where it is not in a window", "0 false", turns.getLevel() + " " + p.isAnimating());

        /* Whether it waits is what it was told; a drawable that comes later does not make it wait, nor does its having none. */
        p = new ProgressBar(c, null, 0);
        is(bad, "one with no style", "false null null 0", p.isIndeterminate() + " " + p.getIndeterminateDrawable() + " " + p.getProgressDrawable() + " " + p.getProgress());
        final Box ring = new Box(40, 40), way = new Box(40, 40);
        p.setIndeterminateDrawable(ring);
        p.setProgressDrawable(way);
        p.setProgress(30);
        is(bad, "shows how far it is", "true 30 3000 0", (p.getCurrentDrawable() == way) + " " + p.getProgress() + " " + way.getLevel() + " " + ring.getLevel());
        p.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        is(bad, "as large as its drawable, no more than 48", "40 40", p.getMeasuredWidth() + " " + p.getMeasuredHeight());
        p.setIndeterminate(true);
        is(bad, "or waits", "true 0", (p.getCurrentDrawable() == ring) + " " + p.getProgress());
        p.setProgress(70);
        p.setIndeterminate(false);
        is(bad, "and has not moved by that", "true 30", (p.getCurrentDrawable() == way) + " " + p.getProgress());

        /* An app's own animated vector is what is drawn. */
        p = new ProgressBar(c, null, 0, R.style.WaitsVector);
        is(bad, "an app's animated vector", "true true", (p.getIndeterminateDrawable() instanceof AnimatedVectorDrawable) + " " + p.isIndeterminate());
        p.setIndeterminate(false);
        is(bad, "one that only waits", "true", p.isIndeterminate());
        p = new ProgressBar(c);
        is(bad, "the platform's own", "true true true", (p.getIndeterminateDrawable() instanceof Animatable) + " " + p.isIndeterminate() + " " + (p.getIndeterminateDrawable().getIntrinsicWidth() == p.getIndeterminateDrawable().getIntrinsicHeight()));
        p.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        is(bad, "is 48 dp", Math.round(48 * c.getResources().getDisplayMetrics().density), p.getMeasuredWidth());
        p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        is(bad, "a line's", "true false", (p.getIndeterminateDrawable().getIntrinsicWidth() > p.getIndeterminateDrawable().getIntrinsicHeight()) + " " + p.isIndeterminate());

        /* What a class of an app hears as it is made, and a new end of the way. */
        final Told t = new Told(c, R.style.Stars);
        t.setProgress(5);
        is(bad, "what it is told", "5 ", t.set);
        final Heard heard = new Heard();
        final SeekBar s = new SeekBar(c);
        s.setOnSeekBarChangeListener(heard);
        s.setProgress(40);
        s.setMax(200);
        s.setMax(20);
        s.setMin(10);
        s.setMin(30);
        is(bad, "a listener hears of new ends too", "40 40 20 20 20", heard.said());
        is(bad, "the least no more than the most", "20 20 20", s.getMin() + " " + s.getProgress() + " " + s.getMax());

        /* Another thread's progress is heard and shown in the bar's own. */
        s.setMin(0);
        s.setMax(100);
        heard.said();
        final Thread other = new Thread(() -> { s.setProgress(60); s.setProgress(80); });
        other.start();
        other.join();
        is(bad, "from another thread: known at once, not heard yet", "80 ", s.getProgress() + " " + heard.said());

        /* The place is kept with the page's state. */
        final SparseArray<Parcelable> kept = new SparseArray<>();
        ProgressBar a = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal), b = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        a.setId(R.id.tint_progress);
        b.setId(R.id.tint_progress);
        a.setProgress(33);
        a.setSecondaryProgress(44);
        a.saveHierarchyState(kept);
        b.restoreHierarchyState(kept);
        is(bad, "kept with the page", "33 44", b.getProgress() + " " + b.getSecondaryProgress());
        return bad.toString();
    }

    /** A switch's parts, and a finger on its thumb. */
    static String switches(Context c) {
        final StringBuilder bad = new StringBuilder();
        final Switch s = new Switch(c);
        final Box thumb = new Box(20, 14).pad(3, 1, 2, 1), track = new Box(6, 10).pad(4, 0, 5, 0);
        s.setBackground(null);
        s.setPadding(0, 0, 0, 0);
        s.setMinHeight(0);
        s.setMinimumHeight(0);
        s.setSwitchMinWidth(0);
        s.setShowText(false);
        s.setSwitchPadding(7);
        s.setThumbDrawable(thumb);
        s.setTrackDrawable(track);
        s.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        s.setText("ab");
        lay(s, 100, 40);
        is(bad, "beside its text", "46 7", s.getCompoundPaddingRight() + " " + s.getSwitchPadding());
        draw(s);
        is(bad, "off", "[61,13][100,27] [62,13][82,27]", at(track) + " " + at(thumb));
        s.setChecked(true);
        draw(s);
        is(bad, "on: there at once out of a window", "[61,13][100,27] [77,13][97,27]", at(track) + " " + at(thumb));
        s.setChecked(false);
        s.setSwitchMinWidth(60);
        lay(s, 100, 40);
        draw(s);
        is(bad, "no narrower than that", "[40,13][100,27] [41,13][61,27]", at(track) + " " + at(thumb));
        s.setSwitchMinWidth(0);
        lay(s, 100, 40);

        final StringBuilder heard = new StringBuilder();
        s.setOnCheckedChangeListener((b, on) -> heard.append(on).append(' '));
        final int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        final long now = SystemClock.uptimeMillis();
        touch(s, MotionEvent.ACTION_DOWN, 70, 20, now);
        touch(s, MotionEvent.ACTION_MOVE, 71 + slop, 20, now);
        touch(s, MotionEvent.ACTION_MOVE, 71 + slop + 6, 20, now);
        draw(s);
        is(bad, "the thumb goes with the finger", "[68,13][88,27] false", at(thumb) + " " + s.isChecked());
        touch(s, MotionEvent.ACTION_MOVE, 71 + slop + 9, 20, now);
        touch(s, MotionEvent.ACTION_MOVE, 71 + slop + 9, 20, now + 200);
        touch(s, MotionEvent.ACTION_CANCEL, 71 + slop + 9, 20, now + 300);
        draw(s);
        is(bad, "back where the finger was taken away", "[62,13][82,27] false", at(thumb) + " " + s.isChecked() + heard);
        touch(s, MotionEvent.ACTION_DOWN, 10, 20, now);
        touch(s, MotionEvent.ACTION_MOVE, 40, 20, now);
        touch(s, MotionEvent.ACTION_MOVE, 60, 20, now);
        draw(s);
        is(bad, "not by a finger beside it", "[62,13][82,27]", at(thumb));
        touch(s, MotionEvent.ACTION_CANCEL, 60, 20, now);

        s.setTextOn("ON");
        s.setTextOff("OFF");
        s.setShowText(true);
        s.setThumbTextPadding(3);
        final android.text.TextPaint p = new android.text.TextPaint();
        s.setSwitchTextAppearance(c, R.style.Words);
        p.setTextSize(20);
        lay(s, 300, 40);
        draw(s);
        final int word = (int) Math.ceil(Math.max(android.text.Layout.getDesiredWidth("ON", p), android.text.Layout.getDesiredWidth("OFF", p))) + 6;
        is(bad, "as wide as its words", word + 5, thumb.getBounds().width());
        return bad.toString();
    }

    private static final String NAME = "bars-alive";
    /** Bars in a window: a wait's movement in its time, there and back; one that moves of itself; progress from another thread; a progress that goes there by steps. */
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        final ProgressBar turning = new ProgressBar(a, null, 0, R.style.Waits), vector = new ProgressBar(a, null, 0, R.style.WaitsVector), plain = new ProgressBar(a);
        final SeekBar seek = new SeekBar(a);
        final TreeSet<Integer> levels = new TreeSet<>(), steps = new TreeSet<>();
        final Box way = new Box(-1, 4) { @Override protected boolean onLevelChange(int l) { steps.add(l); return true; } };
        seek.setProgressDrawable(way);
        for (View v : new View[] { turning, vector, plain }) page.addView(v, new LinearLayout.LayoutParams(40, 40));
        final Switch slides = new Switch(a);
        final Box thumb = new Box(20, 14);
        slides.setThumbDrawable(thumb);
        slides.setTrackDrawable(new Box(6, 10));
        slides.setShowText(false);
        page.addView(slides, new LinearLayout.LayoutParams(200, 40));
        page.addView(seek, new LinearLayout.LayoutParams(200, 40));
        d.setContentView(page);
        d.show();
        Focus.laid(NAME, d, bad, () -> {
            is(bad, "all at work", "true true true", turning.isAnimating() + " " + ((Animatable) vector.getIndeterminateDrawable()).isRunning() + " " + ((Animatable) plain.getIndeterminateDrawable()).isRunning());
            final Handler h = new Handler(Looper.getMainLooper());
            final StringBuilder heard = new StringBuilder();
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean user) { heard.append(p).append(Looper.myLooper() == Looper.getMainLooper() ? " " : "! "); }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
            new Thread(() -> { seek.setProgress(10); seek.setProgress(20); }).start();
            final Runnable[] look = new Runnable[1];
            final int[] left = { 60 };
            final TreeSet<Integer> places = new TreeSet<>();
            slides.setChecked(true);
            look[0] = () -> { levels.add(turning.getIndeterminateDrawable().getLevel()); places.add(thumb.getBounds().left); if (left[0]-- > 0) h.postDelayed(look[0], 25); };
            look[0].run();
            h.postDelayed(() -> {
                is(bad, "another thread's, in the bar's own", "10 20 ", heard);
                is(bad, "a switch's thumb slides there", "true", places.size() > 2 && slides.isChecked() ? "true" : String.valueOf(places));
                is(bad, "turned by its level", "true", levels.size() > 6 && levels.last() > 6000 && levels.first() < 2500 ? "true" : String.valueOf(levels));
                steps.clear();
                seek.setProgress(90, true);
                is(bad, "a progress that goes there", "90", String.valueOf(seek.getProgress()));
                h.postDelayed(() -> {
                    is(bad, "by steps", "true 9000", (steps.size() > 1 && steps.first() < 9000 || steps.size() == 1) + " " + (steps.isEmpty() ? "none" : steps.last()));
                    plain.setVisibility(View.INVISIBLE);
                    page.setVisibility(View.INVISIBLE);
                    is(bad, "none works unseen", "false false false", turning.isAnimating() + " " + ((Animatable) vector.getIndeterminateDrawable()).isRunning() + " " + ((Animatable) plain.getIndeterminateDrawable()).isRunning());
                    d.dismiss();
                    Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                    Alerts.start(a);
                }, 700);
            }, 1800);
        });
    }
}
