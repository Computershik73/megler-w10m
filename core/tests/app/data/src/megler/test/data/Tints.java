package megler.test.data;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.LevelListDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Tints: a view's of each drawable it has, put on, given a mode, kept for the next drawable, and taken away; a drawable's that holds others. */
final class Tints {
    /* DIM laid over RED (SRC_ATOP) is DIMMED; in RED's place (SRC_IN) it is itself. */
    private static final int RED = 0xFFE06020, GREEN = 0xFF20C060, DIM = 0x80000000, DIMMED = 0xFF703010;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        drawables(bad, context);
        views(bad, context);
        bars(bad, context);
        markup(bad, context);
        return bad.toString();
    }

    private static ColorStateList of(int colour) { return ColorStateList.valueOf(colour); }
    private static Drawable red() { return new ColorDrawable(RED); }

    /* The middle of what a drawable draws, and of what a view does. */
    private static int seen(Drawable d) {
        Bitmap on = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, 8, 8);
        d.draw(new Canvas(on));
        return on.getPixel(4, 4);
    }

    private static int seen(View v) {
        Bitmap on = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        int eight = View.MeasureSpec.makeMeasureSpec(8, View.MeasureSpec.EXACTLY);
        v.measure(eight, eight);
        v.layout(0, 0, 8, 8);
        v.draw(new Canvas(on));
        return on.getPixel(4, 4);
    }

    private static void is(StringBuilder bad, String what, int want, int got) { ColorFilters.is(bad, what, want, got); }

    /* One that hears of its mode by the one name, or by the other. */
    private static class Told extends Drawable {
        Object told;
        @Override public void draw(Canvas c) {}
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static void drawables(StringBuilder bad, Context context) {
        Told old = new Told() { @Override public void setTintMode(PorterDuff.Mode m) { told = m; } };
        Told young = new Told() { @Override public void setTintBlendMode(BlendMode m) { told = m; } };
        old.setTintBlendMode(BlendMode.SRC_ATOP);
        if (old.told != PorterDuff.Mode.SRC_ATOP) bad.append("setTintMode is told ").append(old.told).append("; ");
        old.setTintBlendMode(BlendMode.HUE);
        if (old.told != PorterDuff.Mode.SRC_IN) bad.append("setTintMode is told of HUE ").append(old.told).append("; ");
        young.setTintMode(PorterDuff.Mode.MULTIPLY);
        if (young.told != BlendMode.MODULATE) bad.append("setTintBlendMode is told ").append(young.told).append("; ");
        /* Alone and inside others: the first child of each is the red one. */
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[0], red());
        LevelListDrawable levels = new LevelListDrawable();
        levels.addLevel(0, 10, red());
        Object[] all = { "a colour", red(), "in a layer", new LayerDrawable(new Drawable[] { red() }), "in an inset", new InsetDrawable(red(), 0),
                "in a selector", states, "by its level", levels, "a shape", context.getDrawable(R.drawable.tint_shape).mutate() };
        for (int i = 0; i < all.length; i += 2) {
            Drawable d = (Drawable) all[i + 1];
            d.setTintList(of(DIM));
            d.setTintMode(PorterDuff.Mode.SRC_ATOP);
            is(bad, all[i] + " dimmed", DIMMED, seen(d));
            if (d.getConstantState() == null) bad.append(all[i]).append(" has no state; ");
            else is(bad, all[i] + "'s copy", DIMMED, seen(d.getConstantState().newDrawable()));
            d.setTintBlendMode(BlendMode.SRC_IN);
            is(bad, all[i] + " replaced", DIM, seen(d));
            d.setTintBlendMode(BlendMode.SRC_ATOP);
            d.setTintMode(null);
            is(bad, all[i] + ", its mode taken away", DIM, seen(d));
            d.setTintList(null);
            is(bad, all[i] + " as it was", RED, seen(d));
        }
        /* A colour's alpha: a new colour has its own. */
        ColorDrawable c = new ColorDrawable(RED);
        c.setAlpha(128);
        is(bad, "a colour at half", RED & 0xFFFFFF | 0x80000000, seen(c));
        is(bad, "its copy", RED & 0xFFFFFF | 0x80000000, seen(c.getConstantState().newDrawable()));
        c.setColor(GREEN);
        is(bad, "a new colour after it", GREEN, seen(c));
    }

    private static void views(StringBuilder bad, Context context) {
        ImageView image = new ImageView(context);
        image.setImageDrawable(red());
        if (image.getImageTintList() != null || image.getImageTintMode() != null || image.getImageTintBlendMode() != null) bad.append("a picture's tint nobody gave; ");
        is(bad, "a picture", RED, seen(image));
        image.setImageTintList(of(GREEN));
        is(bad, "a picture tinted", GREEN, seen(image));
        image.setImageDrawable(red());
        is(bad, "the next picture", GREEN, seen(image));
        image.setImageTintList(null);
        is(bad, "a picture whose tint was taken away", RED, seen(image));
        image.setImageTintList(of(DIM));
        image.setImageTintMode(PorterDuff.Mode.SRC_ATOP);
        is(bad, "a picture dimmed", DIMMED, seen(image));
        if (image.getImageTintMode() != PorterDuff.Mode.SRC_ATOP || image.getImageTintBlendMode() != BlendMode.SRC_ATOP) bad.append("getImageTintMode; ");
        image.setImageTintBlendMode(null);
        is(bad, "a picture whose mode was taken away", DIM, seen(image));

        View view = new View(context);
        view.setBackgroundTintList(of(DIM));
        view.setBackgroundTintBlendMode(BlendMode.SRC_ATOP);
        view.setBackground(red());
        is(bad, "a background tinted before it came", DIMMED, seen(view));
        if (view.getBackgroundTintMode() != PorterDuff.Mode.SRC_ATOP || view.getBackgroundTintBlendMode() != BlendMode.SRC_ATOP) bad.append("getBackgroundTintMode; ");
        view.setBackgroundTintList(null);
        is(bad, "a background whose tint was taken away", RED, seen(view));
        view.setBackground(null);
        view.setForegroundTintList(of(DIM));
        view.setForegroundTintMode(PorterDuff.Mode.SRC_ATOP);
        view.setForeground(red());
        is(bad, "a foreground tinted before it came", DIMMED, seen(view));
        if (view.getForegroundTintList() == null || view.getForegroundTintMode() != PorterDuff.Mode.SRC_ATOP) bad.append("getForegroundTintList; ");
        view.setForegroundTintList(null);
        is(bad, "a foreground whose tint was taken away", RED, seen(view));

        TextView text = new TextView(context);
        text.setCompoundDrawablesWithIntrinsicBounds(red(), null, null, null);
        text.setCompoundDrawableTintList(of(DIM));
        text.setCompoundDrawableTintMode(PorterDuff.Mode.SRC_ATOP);
        is(bad, "a text's picture", DIMMED, seen(text.getCompoundDrawables()[0]));
        text.setCompoundDrawables(null, red(), null, null);
        is(bad, "a text's next picture", DIMMED, seen(text.getCompoundDrawables()[1]));
        text.setCompoundDrawableTintList(null);
        is(bad, "a text's picture whose tint was taken away", RED, seen(text.getCompoundDrawables()[1]));

        CheckedTextView marked = new CheckedTextView(context);
        marked.setCheckMarkTintList(of(GREEN));
        marked.setCheckMarkDrawable(red());
        is(bad, "a check mark", GREEN, seen(marked.getCheckMarkDrawable()));
        marked.setCheckMarkTintList(null);
        is(bad, "a check mark whose tint was taken away", RED, seen(marked.getCheckMarkDrawable()));

        CheckBox box = new CheckBox(context);
        box.setButtonDrawable(red());
        box.setButtonTintList(of(DIM));
        box.setButtonTintBlendMode(BlendMode.SRC_ATOP);
        is(bad, "a box", DIMMED, seen(box.getButtonDrawable()));
        box.setButtonTintList(null);
        is(bad, "a box whose tint was taken away", RED, seen(box.getButtonDrawable()));

        MenuItem item = new PopupMenu(context, view).getMenu().add("an item");
        item.setIconTintList(of(DIM));
        item.setIcon(red());
        item.setIconTintMode(PorterDuff.Mode.SRC_ATOP);
        is(bad, "a menu item's picture", DIMMED, seen(item.getIcon()));
        item.setIconTintList(null);
        is(bad, "a menu item's picture whose tint was taken away", RED, seen(item.getIcon()));
    }

    private static LayerDrawable three() {
        LayerDrawable d = new LayerDrawable(new Drawable[] { red(), red(), red() });
        d.setId(0, android.R.id.background);
        d.setId(1, android.R.id.secondaryProgress);
        d.setId(2, android.R.id.progress);
        return d;
    }

    private static void three(StringBuilder bad, String what, Drawable d, int background, int secondary, int progress) {
        LayerDrawable l = (LayerDrawable) d;
        is(bad, what + ", its background", background, seen(l.findDrawableByLayerId(android.R.id.background)));
        is(bad, what + ", its second progress", secondary, seen(l.findDrawableByLayerId(android.R.id.secondaryProgress)));
        is(bad, what + ", its progress", progress, seen(l.findDrawableByLayerId(android.R.id.progress)));
    }

    private static void bars(StringBuilder bad, Context context) {
        ProgressBar bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(of(GREEN));
        bar.setSecondaryProgressTintList(of(DIM));
        bar.setSecondaryProgressTintMode(PorterDuff.Mode.SRC_ATOP);
        bar.setProgressDrawable(three());
        three(bad, "a bar tinted before its drawable came", bar.getProgressDrawable(), RED, DIMMED, GREEN);
        bar.setProgressBackgroundTintList(of(GREEN));
        bar.setSecondaryProgressTintList(null);
        bar.setProgressTintList(of(DIM));
        bar.setProgressTintBlendMode(BlendMode.SRC_ATOP);
        three(bad, "a bar tinted anew", bar.getProgressDrawable(), GREEN, RED, DIMMED);
        if (bar.getSecondaryProgressTintList() != null || bar.getSecondaryProgressTintMode() != PorterDuff.Mode.SRC_ATOP || bar.getProgressTintMode() != PorterDuff.Mode.SRC_ATOP
                || bar.getProgressBackgroundTintMode() != null) bad.append("a bar's modes; ");
        /* A drawable of no layers is all progress. */
        bar.setProgressDrawable(red());
        is(bad, "a bar of one drawable", DIMMED, seen(bar.getProgressDrawable()));
        bar.setIndeterminateDrawable(red());
        bar.setIndeterminateTintList(of(GREEN));
        is(bad, "what turns", GREEN, seen(bar.getIndeterminateDrawable()));
        bar.setIndeterminateTintList(null);
        is(bad, "what turns, its tint taken away", RED, seen(bar.getIndeterminateDrawable()));

        SeekBar seek = new SeekBar(context);
        seek.setThumbTintList(of(DIM));
        seek.setThumbTintMode(PorterDuff.Mode.SRC_ATOP);
        seek.setThumb(red());
        is(bad, "a thumb", DIMMED, seen(seek.getThumb()));
        seek.setThumbTintList(null);
        is(bad, "a thumb whose tint was taken away", RED, seen(seek.getThumb()));

        Switch sw = new Switch(context);
        sw.setThumbTintList(of(GREEN));
        sw.setTrackTintList(of(DIM));
        sw.setTrackTintMode(PorterDuff.Mode.SRC_ATOP);
        sw.setThumbDrawable(red());
        sw.setTrackDrawable(red());
        is(bad, "a switch's thumb", GREEN, seen(sw.getThumbDrawable()));
        is(bad, "a switch's track", DIMMED, seen(sw.getTrackDrawable()));
        sw.setThumbTintList(null);
        sw.setTrackTintList(null);
        is(bad, "a switch's thumb whose tint was taken away", RED, seen(sw.getThumbDrawable()));
        is(bad, "a switch's track whose tint was taken away", RED, seen(sw.getTrackDrawable()));
    }

    private static void markup(StringBuilder bad, Context context) {
        ViewGroup all = (ViewGroup) LayoutInflater.from(context).inflate(R.layout.tints, null);
        is(bad, "XML's tint of a picture", DIMMED, seen(all.findViewById(R.id.tint_picture)));
        if (((ImageView) all.findViewById(R.id.tint_picture)).getImageTintMode() != PorterDuff.Mode.SRC_ATOP) bad.append("XML's tint of a picture has another mode; ");
        is(bad, "XML's tint of a picture by a mode", DIM, seen(all.findViewById(R.id.tint_picture_mode)));
        is(bad, "XML's tint of a shape", DIMMED, seen(all.findViewById(R.id.tint_picture_shape)));
        is(bad, "XML's tint of a background", GREEN, seen(all.findViewById(R.id.tint_ground)));
        is(bad, "XML's tint of a background by a mode", DIMMED, seen(all.findViewById(R.id.tint_ground_mode)));
        is(bad, "XML's tint of a foreground", DIMMED, seen(all.findViewById(R.id.tint_over)));
        three(bad, "XML's tints of a bar", ((ProgressBar) all.findViewById(R.id.tint_progress)).getProgressDrawable(), DIMMED, GREEN, DIMMED);
    }
}
