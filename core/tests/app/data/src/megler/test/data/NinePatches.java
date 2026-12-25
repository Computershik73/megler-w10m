package megler.test.data;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.graphics.NinePatch;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.NinePatchDrawable;
import android.net.Uri;
import android.util.TypedValue;
import android.widget.ImageView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Nine-patches, as Android's classes have them: what a compiled picture says of its stretching, its padding and its edges goes with it wherever it
 * is read from, at whatever density. The picture is res/drawable-xhdpi/nine.9.png, 12 x 10: blue, with one clear column at the left, two at the
 * right and a clear row at the top; stretched in the columns 4 to 8 and the rows 3 to 6; padded by 3, 1, 2 and 4. The test's surface has 160 dots an
 * inch, so the resource is shown half as large.
 */
final class NinePatches {
    private static final int BLUE = 0xff2080e0;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            byte[] png = Addresses.bytes(context.getResources().openRawResource(R.drawable.nine));
            read(bad, png);
            scaled(bad, png);
            resource(bad, context);
            drawn(bad, png);
            streams(bad, context, png);
            decoder(bad, context, png);
            addresses(bad, context);
        } catch (Exception e) {
            bad.append(e).append("; ");
        }
        return bad.toString();
    }

    private static byte[] plain(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.eraseColor(BLUE);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }
    private static Object hidden(Object of, String name, Class<?>[] types, Object... with) throws ReflectiveOperationException {
        return (of instanceof Class ? (Class<?>) of : of.getClass()).getMethod(name, types).invoke(of instanceof Class ? null : of, with);
    }
    /* A chunk in words: the edges of what stretches, the padding (left, right, top, bottom) and the parts' colours. */
    private static String say(byte[] chunk) {
        if (chunk == null) return "none";
        if (!NinePatch.isNinePatchChunk(chunk)) return "no chunk";
        ByteBuffer b = ByteBuffer.wrap(chunk).order(ByteOrder.nativeOrder());
        StringBuilder s = new StringBuilder();
        int nx = chunk[1], ny = chunk[2], nc = chunk[3];
        if (b.getInt(4) != 32 || b.getInt(8) != 32 + 4 * nx || b.getInt(28) != 32 + 4 * (nx + ny) || chunk.length != 32 + 4 * (nx + ny + nc)) s.append("offsets? ");
        for (int i = 0; i < nx + ny; i++) s.append(i == nx ? "/" : i > 0 ? "," : "").append(b.getInt(32 + 4 * i));
        for (int i = 0; i < 4; i++) s.append(i == 0 ? " " : ",").append(b.getInt(12 + 4 * i));
        s.append(" ");
        for (int i = 0; i < nc; i++) { int c = b.getInt(32 + 4 * (nx + ny + i)); s.append(c == 1 ? "." : c == 0 ? "0" : c == BLUE ? "b" : "?"); }
        return s.toString();
    }
    private static String insets(Bitmap b) throws ReflectiveOperationException {
        Rect r = new Rect(9, 9, 9, 9);
        hidden(b, "getOpticalInsets", new Class<?>[] { Rect.class }, r);
        return r.toShortString();
    }

    private static void read(StringBuilder bad, byte[] png) throws Exception {
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
        Animations.is(bad, "size", "12x10 at 160", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity());
        Animations.is(bad, "chunk", "4,8/3,6 3,2,1,4 ....b..b.", say(b.getNinePatchChunk()));
        Animations.is(bad, "insets", "[1,1][2,0]", insets(b));
        // the padding asked for; -1 for a picture that has none; and left alone where there is no picture
        Rect pad = new Rect(7, 7, 7, 7);
        BitmapFactory.decodeStream(new ByteArrayInputStream(png), pad, null);
        Animations.is(bad, "padding", "[3,1][2,4]", pad.toShortString());
        byte[] plain = plain(4, 4);
        Bitmap p = BitmapFactory.decodeStream(new ByteArrayInputStream(plain), pad, null);
        Animations.is(bad, "a plain picture's padding", "[-1,-1][-1,-1] none [0,0][0,0]", pad.toShortString() + " " + say(p.getNinePatchChunk()) + " " + insets(p));
        pad.set(7, 7, 7, 7);
        Object none = BitmapFactory.decodeStream(new ByteArrayInputStream(new byte[100]), pad, null);
        Animations.is(bad, "no picture's", "null [7,7][7,7]", none + " " + pad.toShortString());
        // a copy, or a part, is a picture alone
        Animations.is(bad, "a copy's chunk", "none none", say(b.copy(Bitmap.Config.ARGB_8888, true).getNinePatchChunk()) + " " + say(Bitmap.createBitmap(b, 1, 1, 9, 9).getNinePatchChunk()));
    }

    private static void scaled(StringBuilder bad, byte[] png) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inDensity = 320;
        o.inTargetDensity = 160;
        Rect pad = new Rect();
        Bitmap b = BitmapFactory.decodeStream(new ByteArrayInputStream(png), pad, o);
        Animations.is(bad, "half as large", "6x5 at 160, 2,4/2,3 2,1,1,2 ....b..b., [1,1][1,0], [2,1][1,2]", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity() + ", "
            + say(b.getNinePatchChunk()) + ", " + insets(b) + ", " + pad.toShortString());
        o.inTargetDensity = 640;
        b = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        Animations.is(bad, "twice as large", "24x20 at 640, 8,16/6,12 6,4,2,8 ....b..b., [2,2][4,0]", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity() + ", "
            + say(b.getNinePatchChunk()) + ", " + insets(b));
        // two edges that fall on one place are kept apart, and pushed back in where they would leave the picture
        o.inTargetDensity = 32;
        b = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        Animations.is(bad, "a tenth", "1x1, 0,1/0,1", b.getWidth() + "x" + b.getHeight() + ", " + say(b.getNinePatchChunk()).split(" ")[0]);
        // a picture made for the screen's own density stays as it is, and so does one that is not to be scaled
        o.inTargetDensity = 160;
        o.inScreenDensity = 320;
        b = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        Animations.is(bad, "the screen's density", "12x10 at 320", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity());
        o.inScreenDensity = 0;
        o.inScaled = false;
        byte[] plain = plain(8, 4);
        Bitmap p = BitmapFactory.decodeByteArray(plain, 0, plain.length, o);
        Animations.is(bad, "not to be scaled", "8x4 at 320", p.getWidth() + "x" + p.getHeight() + " at " + p.getDensity());
        o.inScaled = true;
        p = BitmapFactory.decodeByteArray(plain, 0, plain.length, o);
        Animations.is(bad, "scaled", "4x2 at 160", p.getWidth() + "x" + p.getHeight() + " at " + p.getDensity());
        Animations.is(bad, "sizes at other densities", "8 2 4", p.getScaledWidth(320) + " " + p.getScaledHeight(160) + " " + p.getScaledWidth(0));
    }

    /* A nine-patch drawable in words: its size, padding, optical insets, and its outline in 40 x 30. */
    private static String say(Drawable d) {
        if (!(d instanceof NinePatchDrawable)) return d + "";
        Rect pad = new Rect();
        boolean has = d.getPadding(pad);
        Insets i = d.getOpticalInsets();
        d.setBounds(0, 0, 40, 30);
        Outline o = new Outline();
        d.getOutline(o);
        return d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight() + (has ? " " : " not ") + pad.toShortString() + " [" + i.left + "," + i.top + "][" + i.right + "," + i.bottom + "] " + Outlines.say(o);
    }

    private static final String HALF = "6x5 [2,1][1,2] [1,1][1,0] 1,1-39,30 255", WHOLE = "12x10 [3,1][2,4] [1,1][2,0] 1,1-38,30 255";

    private static void resource(StringBuilder bad, Context context) {
        Drawable d = context.getDrawable(R.drawable.nine);
        Animations.is(bad, "resource", HALF, say(d));
        Drawable copy = d.getConstantState().newDrawable(context.getResources());
        copy.setAlpha(51);
        Animations.is(bad, "its copy, fainter", HALF.replace("255", "51"), say(copy));
        Animations.is(bad, "the first one still", HALF, say(d));
        ((NinePatchDrawable) d).setTargetDensity(320);
        Animations.is(bad, "at 320", "12x10 [4,2][2,4] [2,2][2,0] 2,2-38,30 255", say(d));
        // a patch alone has no padding to give, whatever its chunk says
        Bitmap b = BitmapFactory.decodeResource(context.getResources(), R.drawable.nine);
        Animations.is(bad, "of a patch alone", "6x5 not [0,0][0,0] [0,0][0,0] 1,1-39,30 255", say(new NinePatchDrawable(context.getResources(), new NinePatch(b, b.getNinePatchChunk(), null))));
        // without resources: a nine-patch at its own density, a bitmap at the default's
        b.setDensity(320);
        Animations.is(bad, "without resources", "6x5 3x3", new NinePatchDrawable(null, b, b.getNinePatchChunk(), new Rect(), null).getIntrinsicWidth() + "x5 "
            + new BitmapDrawable(null, b).getIntrinsicWidth() + "x" + new BitmapDrawable(null, b).getIntrinsicHeight());
    }

    private static String pixels(Bitmap b, int... at) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < at.length; i += 2) { int c = b.getPixel(at[i], at[i + 1]); s.append(c == 0 ? "." : c == BLUE ? "b" : "?"); }
        return s.toString();
    }

    private static void drawn(StringBuilder bad, byte[] png) throws Exception {
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
        byte[] chunk = b.getNinePatchChunk();
        NinePatch np = new NinePatch(b, chunk, "somewhere");
        Animations.is(bad, "patch", "somewhere 12x10 at 160 alpha null", np.getName() + " " + np.getWidth() + "x" + np.getHeight() + " at " + np.getDensity() + (np.hasAlpha() ? " alpha " : " ") + np.getPaint());
        // at twice its size the clear edges stay as wide as they are: two columns at the right, one at the left and a row at the top
        Bitmap out = Bitmap.createBitmap(24, 20, Bitmap.Config.ARGB_8888);
        int[] at = { 0, 10, 1, 10, 12, 10, 21, 10, 22, 10, 12, 0, 12, 1, 12, 19 };
        np.draw(new Canvas(out), new Rect(0, 0, 24, 20));
        Animations.is(bad, "drawn", ".bbb..bb", pixels(out, at));
        out.eraseColor(0);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        hidden(new Canvas(out), "drawPatch", new Class<?>[] { NinePatch.class, Rect.class, Paint.class }, np, new Rect(0, 0, 24, 20), p);
        Animations.is(bad, "drawPatch", ".bbb..bb true", pixels(out, at) + " " + p.isAntiAlias());
        // a part its maker said nothing is in is not drawn
        byte[] hole = chunk.clone();
        ByteBuffer.wrap(hole).order(ByteOrder.nativeOrder()).putInt(32 + 4 * 4 + 4 * 4, 0);
        out.eraseColor(0);
        new NinePatch(b, hole, null).draw(new Canvas(out), new Rect(0, 0, 24, 20));
        Animations.is(bad, "with a hole", ".b.b..bb", pixels(out, at));
        // on a canvas of twice the patch's density the edges are twice as wide
        Bitmap big = Bitmap.createBitmap(48, 40, Bitmap.Config.ARGB_8888);
        big.setDensity(320);
        np.draw(new Canvas(big), new Rect(0, 0, 48, 40));
        Animations.is(bad, "at another density", ".bbb..bb", pixels(big, 1, 20, 2, 20, 24, 20, 43, 20, 44, 20, 24, 1, 24, 2, 24, 39));
        // and so does a drawable that is shown at another density than its picture's, on a canvas that has none
        big.eraseColor(0);
        Canvas window = new Canvas(big);
        window.setDensity(0);
        NinePatchDrawable d = new NinePatchDrawable(null, b, chunk, new Rect(), null);
        d.setTargetDensity(320);
        d.setBounds(0, 0, 48, 40);
        d.draw(window);
        Animations.is(bad, "a drawable's", ".bbb..bb", pixels(big, 1, 20, 2, 20, 24, 20, 43, 20, 44, 20, 24, 1, 24, 2, 24, 39));
    }

    private static void streams(StringBuilder bad, Context context, byte[] png) throws Exception {
        Resources r = context.getResources();
        TypedValue v = new TypedValue();
        r.openRawResource(R.drawable.nine, v).close();
        Animations.is(bad, "the value's density", "320", v.density + "");
        Animations.is(bad, "resource stream", HALF, say(Drawable.createFromResourceStream(r, v, new ByteArrayInputStream(png), "nine")));
        Animations.is(bad, "resource stream, with options", HALF, say(Drawable.createFromResourceStream(r, v, new ByteArrayInputStream(png), "nine", new BitmapFactory.Options())));
        Animations.is(bad, "stream", WHOLE, say(Drawable.createFromStream(new ByteArrayInputStream(png), "nine")));
        File f = new File(context.getCacheDir(), "nine-patch");
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(png); }
        Animations.is(bad, "path", WHOLE, say(Drawable.createFromPath(f.getPath())));
        Animations.is(bad, "decodeFile", "4,8/3,6 3,2,1,4 ....b..b.", say(BitmapFactory.decodeFile(f.getPath()).getNinePatchChunk()));
        Animations.is(bad, "nothing", "null null null null", Drawable.createFromPath(null) + " " + Drawable.createFromPath(f.getPath() + "-not-there") + " "
            + Drawable.createFromStream(null, "nine") + " " + Drawable.createFromStream(new ByteArrayInputStream(new byte[100]), "nine"));
        Bitmap b = BitmapFactory.decodeResourceStream(r, v, new ByteArrayInputStream(png), null, null);
        Animations.is(bad, "decodeResourceStream", "6x5 at 160", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity());
        ImageView view = new ImageView(context);
        view.setImageURI(Uri.fromFile(f));
        Animations.is(bad, "a file's address in a view", WHOLE, say(view.getDrawable()));
        f.delete();
    }

    private static void decoder(StringBuilder bad, Context context, byte[] png) throws Exception {
        Resources r = context.getResources();
        Animations.is(bad, "decodeDrawable", HALF, say(ImageDecoder.decodeDrawable(ImageDecoder.createSource(r, R.drawable.nine))));
        Rect[] pad = { new Rect() };
        Animations.is(bad, "decodeDrawable of bytes", WHOLE, say(ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(png)))));
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(r, R.drawable.nine), (d, info, source) -> {
            try { hidden(d, "setOutPaddingRect", new Class<?>[] { Rect.class }, pad[0]); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
        });
        Animations.is(bad, "decodeBitmap", "12x10 at 320 4,8/3,6 3,2,1,4 ....b..b. [3,1][2,4]", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity() + " " + say(b.getNinePatchChunk()) + " " + pad[0].toShortString());
        // a plain picture made for a denser screen is made smaller as it is read, unless the app says a size; one of no density has none
        byte[] plain = plain(8, 4);
        Class<?>[] types = { Resources.class, InputStream.class, int.class };
        b = ImageDecoder.decodeBitmap((ImageDecoder.Source) hidden(ImageDecoder.class, "createSource", types, r, new ByteArrayInputStream(plain), 320));
        Bitmap sized = ImageDecoder.decodeBitmap((ImageDecoder.Source) hidden(ImageDecoder.class, "createSource", types, r, new ByteArrayInputStream(plain), 320), (d, info, source) -> d.setTargetSize(6, 3));
        Bitmap coarse = ImageDecoder.decodeBitmap((ImageDecoder.Source) hidden(ImageDecoder.class, "createSource", types, r, new ByteArrayInputStream(plain), 80));
        Bitmap none = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(plain)));
        Animations.is(bad, "a plain picture's densities", "4x2 at 160, 6x3 at 0, 8x4 at 80, 8x4 at 0", b.getWidth() + "x" + b.getHeight() + " at " + b.getDensity() + ", " + sized.getWidth() + "x" + sized.getHeight()
            + " at " + sized.getDensity() + ", " + coarse.getWidth() + "x" + coarse.getHeight() + " at " + coarse.getDensity() + ", " + none.getWidth() + "x" + none.getHeight() + " at " + none.getDensity());
    }

    private static void addresses(StringBuilder bad, Context context) {
        String own = "android.resource://" + context.getPackageName();
        // in a view: a picture, and a drawable that is no picture
        ImageView view = new ImageView(context);
        view.setImageURI(Uri.parse(own + "/drawable/nine"));
        Animations.is(bad, "an address in a view", HALF, say(view.getDrawable()));
        view.setImageURI(Uri.parse(own + "/drawable/tint_shape"));
        Animations.is(bad, "a shape's address in a view", "true", (view.getDrawable() instanceof GradientDrawable) + "");
        view.setImageURI(Uri.parse(own + "/drawable/no_such"));
        Animations.is(bad, "no resource's address in a view", "null", view.getDrawable() + "");
    }
}
