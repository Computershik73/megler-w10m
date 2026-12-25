package megler.test.data;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.pdf.PdfDocument;
import android.location.GnssStatus;
import android.net.Uri;
import android.os.Parcel;
import android.text.Layout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.DisplayCutout;
import android.view.View;
import android.widget.FrameLayout;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.Inflater;

/**
 * The step "named-members": members of Android's classes that real apps' code names and Megler's framework was without
 * (dex2oat's word on 32 of them, 2026-12-24). Returns what did not hold, "" when all did. The ones later than android.jar's
 * Android are reached by reflection.
 */
final class NamedMembers {
    private NamedMembers() {}

    private static void same(StringBuilder bad, String what, Object want, Object is) {
        if (want == null ? is != null : !want.equals(is)) bad.append(bad.length() > 0 ? "; " : "").append(what).append(' ').append(is).append(" and not ").append(want);
    }

    static String all(Context c, File files) throws Exception {
        StringBuilder bad = new StringBuilder();
        pdf(bad, files);
        cutout(bad);
        boring(bad);
        gradient(bad);
        rest(bad, c);
        kept(bad, c);
        return bad.toString();
    }

    /* What a class is made with, it gives back (tools/compat/keep-arguments.py: the generated ones forgot it). */
    private static void kept(StringBuilder bad, Context c) {
        android.text.Annotation a = new android.text.Annotation("font", "title");
        same(bad, "Annotation.getKey", "font", a.getKey());
        same(bad, "Annotation.getValue", "title", a.getValue());
        same(bad, "AccessibilityEvent.getEventType", 32, android.view.accessibility.AccessibilityEvent.obtain(32).getEventType());
        same(bad, "ShortcutInfo.getId", "one", new android.content.pm.ShortcutInfo.Builder(c, "one").setShortLabel("1").build().getId());
        android.print.PageRange p = new android.print.PageRange(2, 5);
        same(bad, "PageRange", "2-5", p.getStart() + "-" + p.getEnd());
        same(bad, "PageRange.equals", "true false", p.equals(new android.print.PageRange(2, 5)) + " " + p.equals(new android.print.PageRange(2, 6)));
        same(bad, "PageRange.hashCode", p.hashCode(), new android.print.PageRange(2, 5).hashCode());
        Throwable cause = new IllegalStateException("inner");
        Throwable t = new android.security.keystore.KeyPermanentlyInvalidatedException("gone", cause);
        same(bad, "an exception's message", "gone", t.getMessage());
        same(bad, "an exception's cause", cause, t.getCause());
    }

    private static int find(byte[] in, String what, int from) {
        byte[] w = what.getBytes();
        for (int i = from; i + w.length <= in.length; i++) {
            int k = 0;
            while (k < w.length && in[i + k] == w[k]) k++;
            if (k == w.length) return i;
        }
        return -1;
    }

    /* Two pages written, the second's content set in; and the file read again: its table of objects, and a page's picture. */
    private static void pdf(StringBuilder bad, File files) throws Exception {
        PdfDocument doc = new PdfDocument();
        PdfDocument.PageInfo a4 = new PdfDocument.PageInfo.Builder(595, 842, 1).create();
        same(bad, "content of a page", new Rect(0, 0, 595, 842), a4.getContentRect());
        PdfDocument.Page page = doc.startPage(a4);
        same(bad, "the page's own words", a4, page.getInfo());
        Canvas canvas = page.getCanvas();
        same(bad, "canvas", "595x842", canvas.getWidth() + "x" + canvas.getHeight());
        Paint paint = new Paint();
        paint.setColor(Color.RED);
        canvas.drawRect(100, 100, 200, 200, paint);
        paint.setColor(Color.BLACK);
        paint.setTextSize(30);
        canvas.drawText("Megler", 100, 300, paint);
        String refused = "";
        try { doc.startPage(a4); } catch (IllegalStateException e) { refused += "a"; }
        try { doc.writeTo(new ByteArrayOutputStream()); } catch (IllegalStateException e) { refused += "b"; }
        doc.finishPage(page);
        same(bad, "canvas of a page that is done", null, page.getCanvas());
        PdfDocument.Page second = doc.startPage(new PdfDocument.PageInfo.Builder(300, 200, 2).setContentRect(new Rect(50, 40, 250, 160)).create());
        paint.setColor(Color.BLUE);
        second.getCanvas().drawRect(-20, -20, 500, 500, paint);       // (only its content is drawn on)
        doc.finishPage(second);
        same(bad, "pages", 2, doc.getPages().size());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.writeTo(out);
        doc.close();
        try { doc.startPage(a4); } catch (IllegalStateException e) { refused += "c"; }
        try { new PdfDocument.PageInfo.Builder(10, 10, 0).setContentRect(new Rect(0, 0, 11, 10)); } catch (IllegalArgumentException e) { refused += "d"; }
        same(bad, "refused", "abcd", refused);
        byte[] file = out.toByteArray();
        try (FileOutputStream f = new FileOutputStream(new File(files, "named.pdf"))) { f.write(file); }
        same(bad, "head", 0, find(file, "%PDF-1.4", 0));
        int start = find(file, "startxref\n", 0);
        int table = Integer.parseInt(new String(file, start + 10, find(file, "\n%%EOF", start) - start - 10).trim());
        String head = new String(file, table, 9);
        same(bad, "table", "xref\n0 9\n", head);
        for (int i = 1; i < 9; i++) {
            int at = Integer.parseInt(new String(file, table + 9 + 20 * i, 10));
            same(bad, "object " + i, i + " 0 obj", new String(file, at, 7));
        }
        // The first page's picture: its rows, each with the row above taken off.
        int image = find(file, "/Subtype/Image", 0), w = number(file, "/Width ", image), h = number(file, "/Height ", image), length = number(file, "/Length ", image);
        Inflater in = new Inflater();
        in.setInput(file, find(file, "stream\n", image) + 7, length);
        byte[] rows = new byte[(3 * w + 1) * h];
        int got = 0;
        for (int n; got < rows.length && (n = in.inflate(rows, got, rows.length - got)) > 0; ) got += n;
        same(bad, "bytes of the picture", rows.length, got);
        for (int y = 1; y < h; y++) for (int x = 1; x < 3 * w + 1; x++) rows[y * (3 * w + 1) + x] += rows[(y - 1) * (3 * w + 1) + x];
        same(bad, "beside the square", "ffffff", pixel(rows, w, h, 595, 842, 50, 150));
        same(bad, "the square", "ff0000", pixel(rows, w, h, 595, 842, 150, 150));
        same(bad, "under the square", "ffffff", pixel(rows, w, h, 595, 842, 150, 230));
        int dark = 0;
        for (int x = 100; x < 210; x++) if (!pixel(rows, w, h, 595, 842, x, 290).equals("ffffff")) dark++;
        if (dark < 10) bad.append("; no words on the page");
    }

    private static int number(byte[] file, String name, int from) {
        int at = find(file, name, from) + name.length(), n = 0;
        while (file[at] >= '0' && file[at] <= '9') n = 10 * n + file[at++] - '0';
        return n;
    }

    private static String pixel(byte[] rows, int w, int h, int pw, int ph, int x, int y) {
        int i = y * h / ph * (3 * w + 1) + 1 + 3 * (x * w / pw);
        return String.format("%02x%02x%02x", rows[i] & 255, rows[i + 1] & 255, rows[i + 2] & 255);
    }

    private static void cutout(StringBuilder bad) throws Exception {
        Rect notch = new Rect(200, 0, 280, 40), none = new Rect();
        DisplayCutout cut = new DisplayCutout(Insets.of(0, 40, 0, 0), null, notch, null, null);
        same(bad, "cutout's top", notch, cut.getBoundingRectTop());
        same(bad, "cutout's left", none, cut.getBoundingRectLeft());
        same(bad, "cutout's right", none, cut.getBoundingRectRight());
        same(bad, "cutout's bottom", none, cut.getBoundingRectBottom());
        same(bad, "cutouts", Collections.singletonList(notch), cut.getBoundingRects());
        same(bad, "cutout again", cut, new DisplayCutout(new Rect(0, 40, 0, 0), Arrays.asList(notch)));
        same(bad, "cutout of a side", new Rect(0, 300, 40, 380), new DisplayCutout(new Rect(40, 0, 0, 0), Arrays.asList(new Rect(0, 300, 40, 380))).getBoundingRectLeft());
        Object whole = DisplayCutout.class.getConstructor(Insets.class, Rect.class, Rect.class, Rect.class, Rect.class, Insets.class)
            .newInstance(Insets.of(0, 40, 0, 0), null, notch, null, null, Insets.of(8, 0, 8, 0));
        same(bad, "waterfall", Insets.of(8, 0, 8, 0), DisplayCutout.class.getMethod("getWaterfallInsets").invoke(whole));
        Class<?> bc = Class.forName("android.view.DisplayCutout$Builder");
        Object b = bc.getConstructor().newInstance();
        bc.getMethod("setSafeInsets", Insets.class).invoke(b, Insets.of(0, 40, 0, 0));
        bc.getMethod("setBoundingRectTop", Rect.class).invoke(b, notch);
        same(bad, "cutout built", cut, bc.getMethod("build").invoke(b));
    }

    private static void boring(StringBuilder bad) throws Exception {
        TextPaint p = new TextPaint();
        p.setTextSize(20);
        Class<?> k = android.text.BoringLayout.class;
        android.text.BoringLayout.Metrics m = android.text.BoringLayout.isBoring("Some words", p);
        Layout l = (Layout) k.getConstructor(CharSequence.class, TextPaint.class, int.class, Layout.Alignment.class, float.class, float.class, android.text.BoringLayout.Metrics.class, boolean.class,
            TextUtils.TruncateAt.class, int.class, boolean.class).newInstance("Some words", p, 300, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, m, true, null, 300, true);
        same(bad, "boring lines", 1, l.getLineCount());
        same(bad, "boring height", true, l.getHeight() >= 20);
        same(bad, "fallback spacing", true, k.getMethod("isFallbackLineSpacingEnabled").invoke(l));
        Object made = k.getMethod("make", CharSequence.class, TextPaint.class, int.class, Layout.Alignment.class, android.text.BoringLayout.Metrics.class, boolean.class, TextUtils.TruncateAt.class,
            int.class, boolean.class).invoke(null, "Some words that are cut", p, 60, Layout.Alignment.ALIGN_NORMAL, m, true, TextUtils.TruncateAt.END, 60, false);
        same(bad, "boring made", true, made != null && ((Layout) made).getEllipsisCount(0) > 0);
    }

    /* From a circle of 20 to one of 40: the first colour inside the small one, the last at the large one's edge. (The tests' own
       drawing makes a gradient its first colour: where the colours lie is asked of what the constructor makes of them.) */
    private static void gradient(StringBuilder bad) throws Exception {
        Shader s = android.graphics.RadialGradient.class.getConstructor(float.class, float.class, float.class, float.class, float.class, float.class, long[].class, float[].class, Shader.TileMode.class)
            .newInstance(50f, 50f, 20f, 50f, 50f, 40f, new long[] { Color.pack(Color.RED), Color.pack(Color.BLUE) }, null, Shader.TileMode.CLAMP);
        Bitmap b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setShader(s);
        new Canvas(b).drawPaint(p);
        same(bad, "inside the small circle", Integer.toHexString(Color.RED), Integer.toHexString(b.getPixel(62, 50)));
        java.lang.reflect.Method outward = android.graphics.RadialGradient.class.getDeclaredMethod("outward", float.class, float.class, int.class, float[].class);
        outward.setAccessible(true);
        same(bad, "colours from circle to circle", "[0.5, 1.0]", Arrays.toString((float[]) outward.invoke(null, 20f, 40f, 2, null)));
        same(bad, "colours placed", "[0.25, 0.625, 1.0]", Arrays.toString((float[]) outward.invoke(null, 10f, 40f, 3, new float[] { 0, 0.5f, 1 })));
        same(bad, "colours of one circle", "null", Arrays.toString((float[]) outward.invoke(null, 0f, 40f, 2, null)));
    }

    private static void rest(StringBuilder bad, Context c) throws Exception {
        Parcel p = Parcel.obtain();
        new BackgroundColorSpan(0xff123456).writeToParcel(p, 0);
        new ForegroundColorSpan(0xff654321).writeToParcel(p, 0);
        Intent was = new Intent("megler.test.PARCEL", Uri.parse("tel:1")).setComponent(new ComponentName(c, Main.class)).putExtra("n", 5).addCategory("c").addFlags(16);
        was.writeToParcel(p, 0);
        p.setDataPosition(0);
        same(bad, "background span", 0xff123456, new BackgroundColorSpan(p).getBackgroundColor());
        same(bad, "colour span", 0xff654321, new ForegroundColorSpan(p).getForegroundColor());
        Intent i = new Intent("old").putExtra("old", 1);
        i.readFromParcel(p);
        p.recycle();
        same(bad, "intent", true, was.filterEquals(i));
        same(bad, "intent's flags", 16, i.getFlags());
        same(bad, "intent's extras", "5 -1", i.getIntExtra("n", -1) + " " + i.getIntExtra("old", -1));
        final StringBuilder told = new StringBuilder();
        GnssStatus.Callback g = new GnssStatus.Callback() {
            @Override public void onStarted() { super.onStarted(); told.append("s"); }
            @Override public void onSatelliteStatusChanged(GnssStatus status) { super.onSatelliteStatusChanged(status); told.append("c"); }
        };
        g.onStarted();
        g.onSatelliteStatusChanged(null);
        g.onStopped();
        g.onFirstFix(1);
        same(bad, "satellites' callback", "sc", told.toString());
        class Group extends FrameLayout {
            Group() { super(c); }
            void out(int start, int count) { detachViewsFromParent(start, count); }
        }
        Group group = new Group();
        View[] v = new View[4];
        for (int k = 0; k < v.length; k++) group.addView(v[k] = new View(c));
        group.out(1, 2);
        same(bad, "children left", 2, group.getChildCount());
        same(bad, "the last one", v[3], group.getChildAt(1));
        same(bad, "one taken out", null, v[1].getParent());
        same(bad, "scroll bar", 0, v[0].getVerticalScrollbarWidth());
        for (Class<?> k : new Class<?>[] { android.media.AudioTrack.class, android.media.AudioRecord.class })
            k.getMethod("addOnRoutingChangedListener", Class.forName(k.getName() + "$OnRoutingChangedListener"), android.os.Handler.class);
        Class.forName("android.view.SurfaceControlViewHost$SurfacePackage").getMethod("release");
    }
}
