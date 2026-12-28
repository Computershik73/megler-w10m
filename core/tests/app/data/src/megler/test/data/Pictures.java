package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Rect;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;

/** Pictures that move (a GIF and a WebP: ImageDecoder's AnimatedImageDrawable, Movie), which showed their first frame alone, and PDF files, which had no pages. */
final class Pictures {
    private Pictures() {}

    /* Five frames of 14x9 each, made by PIL, which says what each looks like (the CRC-32 of its colours, nothing where it is empty): some a part of the picture, laid over the
       one before or in its place, some gone with the next. */
    private static final byte[] GIF = Base64.decode("R0lGODlhDgAJAIEAAAAAAMgAPAnIWgAAACH/C05FVFNDQVBFMi4wAwEBAAAh+QQFBgAAACwAAAAADgAJAAAIIAADCBwIoKDBggMJHjSYUOBChg0fSpxIsaLFixgBCAgIACH5BA0GAAAALAAAAAAOAA"
            + "kAgQAAAKAePAnIWgAAAAghAAEIHEiwIIAACBMaFJhQ4cKGCBcehCixosWLGC0KABAQACH5BAkAAAAALAIAAQALAAgAgQAAAHg8PAnIWgAAAAgdAAEIHEhwYICDCAsiTEhw4UGFDgtKnEiRogAAAQEA"
            + "IfkEBQYAAAAsAAAAAA4ACQCBAAAAUFo8CchaAAAACCAAAQgcSLCgwYMIEw4MwLAhwoYOD0Jk+HCiwosFBQwMCAAh+QQFBgAAACwGAAMACAAGAIEAAAAoeDwJyFoAAAAIFwABCBxIMIDBgwIPIgSg0G"
            + "DChgMFEAwIADs=", 0);
    private static final String GIF_FRAMES = "26e5d55e 04dc9650 9ba351ab 828905da 1424975a";
    private static final byte[] WEBP = Base64.decode("UklGRrIBAABXRUJQVlA4WAoAAAASAAAADQAACAAAQU5JTQYAAAAAAAAAAgBBTk1GTAAAAAAAAAAAAA0AAAgAACgAAANWUDhMMwAAAC8NAAIQFyAWTIaV/xWiWDDZmz9QagKBJM7xJ5n/gGsPpiLZ2I"
            + "cv/VMIKkNE/+OWHwAAAwBBTk1GSAAAAAEAAAAAAAoAAAgAACgAAAFWUDhMLwAAAC8KAAIQFyAQSKKceUQhQUL1f/CuQCCJc/xJ5j/g2gOZMMRul/4RBJUhov+B5QGgAEFOTUZEAAAAAgAAAQAABwAA"
            + "BgAAKAAAAVZQOEwsAAAALweAARAXIBBIgh5yRCFBiqmuVSCQxDn+JPMfcO2BTBhit1TyyilERP9jeVBBTk1GRgAAAAMAAAEAAAUAAAYAACgAAAFWUDhMLQAAAC8FgAEQFyAWTOZ/RhWiWDDFeyNLIJ"
            + "DEOf4k8x9w7YFMGGJe/VPIKURE/4P1EQBBTk1GSAAAAAQAAAIAAAUAAAQAACgAAABWUDhMLwAAAC8FAAEQFyAQSPKnGWNEsWCK90aRQCCJc/xJ5j/g2oOaAAQY69I/hZxCRPQ/1g8AAA==", 0);
    private static final String WEBP_FRAMES = "26e5d55e 50089186 abebe267 d65d020c 79f231e1";

    private static String crc(int[] colors) {
        final ByteBuffer b = ByteBuffer.allocate(4 * colors.length);
        for (int c : colors) b.putInt(c >>> 24 == 0 ? 0 : c);
        final CRC32 crc = new CRC32();
        crc.update(b.array());
        return String.format("%08x", crc.getValue());
    }
    private static String frames(byte[] data) throws Exception {
        final Class<?> k = Class.forName("megler.AnimatedPicture");
        final Object p = k.getMethod("of", byte[].class, boolean.class).invoke(null, data, false);
        if (p == null) return "none";
        final StringBuilder b = new StringBuilder();
        final int n = (Integer) k.getMethod("frames").invoke(p);
        for (int i = 0; i < n; i++) b.append(crc((int[]) k.getMethod("at", int.class).invoke(p, i))).append(' ');
        // (Again from the middle, and backwards: the frames before are drawn anew.)
        return b.append(crc((int[]) k.getMethod("at", int.class).invoke(p, 2)).equals(b.substring(18, 26))).toString();
    }
    static String decoded() throws Exception {
        final StringBuilder b = new StringBuilder();
        if (!frames(GIF).equals(GIF_FRAMES + " true")) b.append("gif ").append(frames(GIF)).append("; ");
        if (!frames(WEBP).equals(WEBP_FRAMES + " true")) b.append("webp ").append(frames(WEBP)).append("; ");
        for (byte[] data : new byte[][] { GIF, WEBP }) {
            final boolean[] animated = new boolean[2];
            final Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(data)), (decoder, info, source) -> {
                animated[0] = info.isAnimated();
                b.append(info.getMimeType()).append(' ').append(info.getSize()).append(' ');
                decoder.setTargetSize(28, 18);
            });
            final Bitmap still = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data)), (decoder, info, source) -> animated[1] = info.isAnimated());
            b.append(d instanceof AnimatedImageDrawable).append(animated[0]).append(animated[1]).append(' ').append(d.getIntrinsicWidth()).append('x').append(d.getIntrinsicHeight()).append(' ')
                .append(still.getWidth()).append('x').append(still.getHeight());
            if (d instanceof AnimatedImageDrawable) b.append(' ').append(((AnimatedImageDrawable) d).getRepeatCount()).append(' ').append(((AnimatedImageDrawable) d).isRunning());
            b.append("; ");
        }
        // One cut off in its third frame has what there is of it.
        b.append(frames(java.util.Arrays.copyOf(GIF, 200)).length() / 9).append(' ');
        // A post-processor draws over each frame; a crop shows a part.
        final Drawable cut = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(GIF)), (decoder, info, source) -> {
            decoder.setCrop(new Rect(0, 0, 7, 9));
            decoder.setPostProcessor(canvas -> { canvas.drawRect(5, 0, 7, 2, paint(Color.BLUE)); return android.graphics.PixelFormat.UNKNOWN; });
        });
        final Bitmap to = Bitmap.createBitmap(7, 9, Bitmap.Config.ARGB_8888);
        cut.setBounds(0, 0, 7, 9);
        cut.draw(new Canvas(to));
        // One shown much smaller than it is has its frames kept so: a pixel of it the mean of those it stands for.
        final Drawable small = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(GIF)), (decoder, info, source) -> decoder.setTargetSize(7, 3));
        final Bitmap little = Bitmap.createBitmap(7, 3, Bitmap.Config.ARGB_8888);
        small.setBounds(0, 0, 7, 3);
        small.draw(new Canvas(little));
        b.append(Integer.toHexString(little.getPixel(0, 0))).append(' ').append(Integer.toHexString(little.getPixel(6, 0))).append(' ');
        return b.append(cut.getIntrinsicWidth()).append(' ').append(Integer.toHexString(to.getPixel(1, 1))).append(' ').append(Integer.toHexString(to.getPixel(6, 1))).append(' ')
            .append(Integer.toHexString(to.getPixel(3, 7))).toString();
    }
    static final String DECODED = "image/gif 14x9 truetruetrue 28x18 14x9 1 false; image/webp 14x9 truetruetrue 28x18 14x9 1 false; 3 ffc8003c 0 7 ffc8003c ff0000ff 0";
    private static android.graphics.Paint paint(int color) { final android.graphics.Paint p = new android.graphics.Paint(); p.setColor(color); return p; }

    /** Two shaders in one, as a colour chooser's square and a picture that fades have them; and a point no wider than a hair, which is a pixel. */
    static String shaders() throws Exception {
        final StringBuilder b = new StringBuilder();
        final Bitmap to = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        final Canvas c = new Canvas(to);
        final android.graphics.Paint p = new android.graphics.Paint();
        // (Of one colour each: the tests' own drawing knows no more of a shader. Android's own tests of ComposeShader, drawn by the shell, look at the rest.)
        final int[][] pairs = { { 0xffff0000, 0xff00ffff }, { 0xff80c0ff, 0xffff8000 }, { 0xff0000ff, 0x80ffffff }, { 0xff0000ff, 0x00000000 } };
        final android.graphics.PorterDuff.Mode[] modes = { android.graphics.PorterDuff.Mode.ADD, android.graphics.PorterDuff.Mode.MULTIPLY, android.graphics.PorterDuff.Mode.DST_IN, android.graphics.PorterDuff.Mode.DST_IN };
        for (int k = 0; k < pairs.length; k++) {
            final android.graphics.Shader[] two = new android.graphics.Shader[2];
            for (int i = 0; i < 2; i++) {
                final Bitmap one = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
                one.eraseColor(pairs[k][i]);
                two[i] = new android.graphics.BitmapShader(one, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT);
            }
            p.setShader(new android.graphics.ComposeShader(two[0], two[1], modes[k]));
            to.eraseColor(0);
            c.drawRect(10, 10, 90, 90, p);
            b.append(Integer.toHexString(to.getPixel(50, 50))).append(to.getPixel(5, 5) == 0 ? " " : "? ");
        }
        p.setShader(null);
        p.setColor(Color.GREEN);
        to.eraseColor(0);
        c.drawPoint(7, 8, p);
        c.scale(3, 3);
        c.drawPoint(5, 5, p);
        b.append(Integer.toHexString(to.getPixel(7, 8))).append(to.getPixel(6, 7) == 0 && to.getPixel(8, 8) == 0).append(' ').append(Integer.toHexString(to.getPixel(15, 15))).append(to.getPixel(14, 14) == 0 && to.getPixel(16, 15) == 0);
        return b.toString();
    }
    static final String SHADERS = "ffffffff ff806000 800000ff 0 ff00ff00true ff00ff00true";

    private static BitmapFactory.Options sizing() {
        final BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        return o;
    }
    private static String said(BitmapFactory.Options o) {
        return o.outWidth + "x" + o.outHeight + " " + o.outMimeType + (o.outColorSpace == null ? "" : o.outColorSpace == ColorSpace.get(ColorSpace.Named.SRGB) ? " sRGB" : " ?");
    }
    /**
     * A picture by a descriptor of its file: its size first and itself next by the same one, which stays where it stands; a stream marked, asked for the size and gone back to; what is no picture;
     * and the sizes of a photograph past its notes, of a WebP and a GIF by their beginnings alone.
     */
    static String byDescriptor(Activity a) throws Exception {
        final StringBuilder b = new StringBuilder();
        final java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        final Bitmap of = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888);
        of.eraseColor(0xff3366cc);
        of.compress(Bitmap.CompressFormat.PNG, 100, png);
        final File f = new File(a.getCacheDir(), "by-descriptor");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(new byte[17]);
            o.write(png.toByteArray());
            o.write(new byte[1 << 20]);
        }
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            for (int from : new int[] { 17, 0 }) {
                r.seek(from);
                final BitmapFactory.Options o = sizing();
                b.append(BitmapFactory.decodeFileDescriptor(r.getFD(), null, o) == null ? "" : "?").append(said(o)).append(" at ").append(r.getFilePointer());
                o.inJustDecodeBounds = false;
                final Bitmap p = BitmapFactory.decodeFileDescriptor(r.getFD(), null, o);
                b.append(p == null ? " none" : " " + p.getWidth() + " " + Integer.toHexString(p.getPixel(5, 5))).append(" at ").append(r.getFilePointer()).append("; ");
            }
        }
        final int[] taken = { 0 };
        final java.io.InputStream file = new java.io.FileInputStream(f) {
            @Override public int read(byte[] d, int at, int n) throws IOException { final int got = super.read(d, at, n); taken[0] += Math.max(0, got); return got; }
        };
        try (java.io.InputStream in = new java.io.BufferedInputStream(file, 1024)) {
            in.skip(17);
            in.mark(1 << 16);
            final BitmapFactory.Options o = sizing();
            BitmapFactory.decodeStream(in, null, o);
            b.append(o.outWidth).append(taken[0] <= 1 << 16 ? " of a little; " : " of much; ");
            in.reset();
            final Bitmap p = BitmapFactory.decodeStream(in);
            b.append(p == null ? "none" : p.getWidth() + "").append("; ");
        }
        final byte[] jpeg = new byte[200000], webp = new byte[20000], gif = new byte[20000];
        final ByteBuffer j = ByteBuffer.wrap(jpeg);
        j.putShort((short) 0xffd8).putShort((short) 0xffe1).putShort((short) 60000).position(4 + 60000);
        j.putShort((short) 0xffe2).putShort((short) 65535).position(4 + 60000 + 2 + 65535);
        j.putShort((short) 0xffc4).putShort((short) 4).putShort((short) 0).putShort((short) 0xffc2).putShort((short) 17).put((byte) 8).putShort((short) 3000).putShort((short) 4000);
        ByteBuffer.wrap(webp).put("RIFF....WEBPVP8X....".getBytes("US-ASCII")).putInt(0x10000000).put(new byte[] { 0x57, 2, 0, (byte) 0x8f, 1, 0 });
        ByteBuffer.wrap(gif).put("GIF89a".getBytes("US-ASCII")).put(new byte[] { 0x40, 1, (byte) 0xf0, 0 });
        for (byte[] d : new byte[][] { jpeg, webp, gif }) {
            final BitmapFactory.Options o = sizing();
            BitmapFactory.decodeStream(new java.io.ByteArrayInputStream(d), null, o);
            b.append(said(o)).append("; ");
        }
        return b.toString();
    }
    static final String BY_DESCRIPTOR = "60x40 image/png sRGB at 17 60 ff3366cc at 17; -1x-1 null at 0 none at 0; 60 of a little; 60; "
        + "4000x3000 image/jpeg sRGB; 600x400 image/webp sRGB; 320x240 image/gif sRGB; ";

    /**
     * How a camera was held, by what its photo says of itself, for ImageDecoder, which turns it: read out of a JPEG's and a WebP's Exif, either way round; and where the picture's corners go then.
     * (The tests' own drawing reads no JPEG; Android's own testRespectOrientation, drawn by the shell, looks at the photos.)
     */
    static String turned() throws Exception {
        final java.lang.reflect.Method read = ImageDecoder.class.getDeclaredMethod("turned", byte[].class), turning = ImageDecoder.class.getDeclaredMethod("turning", int.class, int.class, int.class);
        read.setAccessible(true);
        turning.setAccessible(true);
        final StringBuilder b = new StringBuilder();
        for (int o = 1; o <= 8; o++) {
            final java.nio.ByteOrder order = (o & 1) == 0 ? java.nio.ByteOrder.LITTLE_ENDIAN : java.nio.ByteOrder.BIG_ENDIAN;
            final ByteBuffer exif = ByteBuffer.allocate(38).order(order);
            exif.put((byte) (order == java.nio.ByteOrder.LITTLE_ENDIAN ? 'I' : 'M')).put((byte) (order == java.nio.ByteOrder.LITTLE_ENDIAN ? 'I' : 'M')).putShort((short) 42).putInt(8).putShort((short) 2);
            exif.putShort((short) 0x100).putShort((short) 3).putInt(1).putShort((short) 77).putShort((short) 0).putShort((short) 0x112).putShort((short) 3).putInt(1).putShort((short) o).putShort((short) 0);
            final ByteBuffer jpeg = ByteBuffer.allocate(100), webp = ByteBuffer.allocate(80).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            jpeg.putShort((short) 0xffd8).putShort((short) 0xffe0).putShort((short) 6).putInt(0).putShort((short) 0xffe1).putShort((short) 46).put("Exif\0\0".getBytes("US-ASCII")).put(exif.array()).putShort((short) 0xffda);
            webp.put("RIFF".getBytes("US-ASCII")).putInt(72).put("WEBPVP8 ".getBytes("US-ASCII")).putInt(3).putInt(0).put("EXIF".getBytes("US-ASCII")).putInt(38).put(exif.array());
            final Matrix m = (Matrix) turning.invoke(null, o, 40, 30);
            final float[] corners = { 0, 0, 40, 0, 0, 30 };
            m.mapPoints(corners);
            b.append(read.invoke(null, (Object) jpeg.array())).append(read.invoke(null, (Object) webp.array()));
            for (float f : corners) b.append(b.charAt(b.length() - 1) == ' ' ? "" : ",").append(Math.round(f));
            b.append("; ");
        }
        return b.append(read.invoke(null, (Object) new byte[40])).toString();
    }
    static final String TURNED = "11,0,0,40,0,0,30; 22,40,0,0,0,40,30; 33,40,30,0,30,40,0; 44,0,30,40,30,0,0; 55,0,0,0,40,30,0; 66,30,0,30,40,0,0; 77,30,40,30,0,0,40; 88,0,40,0,0,30,40; 1";

    /** Android's first way: put to a time, and drawn. */
    static String movie() {
        final Movie m = Movie.decodeByteArray(GIF, 0, GIF.length);
        if (m == null) return "none";
        final StringBuilder b = new StringBuilder().append(m.width()).append('x').append(m.height()).append(' ').append(m.duration()).append(' ');
        for (int t : new int[] { 0, 30, 61, 119, 200, 1000 }) {
            b.append(m.setTime(t)).append(' ');
            final Bitmap to = Bitmap.createBitmap(14, 9, Bitmap.Config.ARGB_8888);
            m.draw(new Canvas(to), 0, 0);
            final int[] c = new int[14 * 9];
            to.getPixels(c, 0, 14, 0, 0, 14, 9);
            b.append(crc(c)).append(' ');
        }
        return b.append(Movie.decodeByteArray(WEBP, 0, WEBP.length) == null).toString();
    }
    static String movieWanted() {
        final String[] f = GIF_FRAMES.split(" ");
        return "14x9 240 true " + f[0] + " false " + f[0] + " true " + f[1] + " false " + f[1] + " true " + f[4] + " false " + f[4] + " true";
    }

    /** Played on the screen: its frames in their time, its end told. Then `then`. */
    static void play(Activity a, java.util.function.Consumer<String> then) {
        final StringBuilder b = new StringBuilder();
        final AnimatedImageDrawable d;
        try {
            d = (AnimatedImageDrawable) ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(GIF)));
        } catch (Exception e) {
            then.accept(e.toString());
            return;
        }
        final ImageView v = new ImageView(a);
        v.setImageDrawable(d);
        final Dialog dialog = new Dialog(a);
        dialog.setContentView(v, new android.view.ViewGroup.LayoutParams(140, 90));
        dialog.show();
        final Handler h = new Handler(Looper.getMainLooper());
        final long[] started = new long[1];
        d.registerAnimationCallback(new Animatable2.AnimationCallback() {
            @Override public void onAnimationStart(Drawable who) { b.append("start "); }
            @Override public void onAnimationEnd(Drawable who) {
                // Twice 60, 60, 100 (0 in the file), 60, 60, but for its last frame's, which stays.
                final long took = SystemClock.uptimeMillis() - started[0];
                b.append("end ").append(took >= 600 && took < 1500 ? "in its time" : took + " ms").append(' ').append(d.isRunning());
            }
        });
        final java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        final Runnable look = new Runnable() {
            @Override public void run() {
                final Bitmap to = Bitmap.createBitmap(14, 9, Bitmap.Config.ARGB_8888);
                final Rect was = d.copyBounds();
                d.setBounds(0, 0, 14, 9);
                d.draw(new Canvas(to));
                d.setBounds(was);
                final int[] c = new int[14 * 9];
                to.getPixels(c, 0, 14, 0, 0, 14, 9);
                seen.add(crc(c));
                if (SystemClock.uptimeMillis() - started[0] < 1600) h.postDelayed(this, 15);
                else {
                    final StringBuilder all = new StringBuilder();
                    for (String s : seen) all.append(s).append(' ');
                    dialog.dismiss();
                    then.accept(b + "; " + all.toString().trim().equals(GIF_FRAMES) + (all.toString().trim().equals(GIF_FRAMES) ? "" : " " + all));
                }
            }
        };
        h.postDelayed(() -> { b.append(d.isRunning()).append(' '); started[0] = SystemClock.uptimeMillis(); d.start(); look.run(); }, 200);
    }
    static final String PLAYED = "false start end in its time false; true";

    /** PDF files: the tests' graphics have pages of 300.5 x 200.25 points, every second one turned, whose colours say where one is (mg_gfx_standin.c). */
    static String pages(Activity a) throws Exception {
        final StringBuilder b = new StringBuilder();
        final File f = new File(a.getCacheDir(), "pages.pdf");
        write(f, "%PDF-1.7 pages=3");
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))) {
            b.append(r.getPageCount()).append(' ');
            try (PdfRenderer.Page p = r.openPage(0)) {
                b.append(p.getWidth()).append('x').append(p.getHeight()).append(' ');
                try { r.openPage(1); b.append("two at once "); } catch (IllegalStateException e) { b.append("one at a time "); }
                // The whole page over the whole bitmap; what it leaves empty stays as it was.
                Bitmap to = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888);
                to.eraseColor(Color.WHITE);
                p.render(to, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                b.append(Integer.toHexString(to.getPixel(2, 2))).append(' ').append(Integer.toHexString(to.getPixel(401, 201))).append("; ");
                // A part of it ten times as large, into a clip.
                to.eraseColor(Color.WHITE);
                final Matrix m = new Matrix();
                m.setScale(10, 10);
                m.postTranslate(-1000, -500);
                p.render(to, new Rect(100, 100, 300, 300), m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                b.append(Integer.toHexString(to.getPixel(99, 150))).append(' ').append(Integer.toHexString(to.getPixel(105, 105))).append(' ').append(Integer.toHexString(to.getPixel(299, 299))).append(' ')
                    .append(Integer.toHexString(to.getPixel(300, 299))).append("; ");
                // Turned: a quarter round, its left edge up.
                to = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888);
                m.setRotate(90);
                m.postTranslate(200.25f, 0);
                p.render(to, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                final int c = to.getPixel(100, 50);
                b.append(Math.abs((c >> 8 & 255) - 50) < 3 && Math.abs((c & 255) - 100) < 3 && c >>> 16 == 0xFF28).append(' ').append(Integer.toHexString(to.getPixel(100, 3))).append("; ");
            }
            try (PdfRenderer.Page p = r.openPage(1)) { b.append(p.getIndex()).append(' ').append(p.getWidth()).append('x').append(p.getHeight()).append(' '); }
            try { r.openPage(3); } catch (IllegalArgumentException e) { b.append("no fourth "); }
        }
        write(f, "%PDF-1.7 pages=3 locked");
        try { new PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)); } catch (SecurityException e) { b.append("locked "); }
        write(f, "<html>no such file</html>");
        try { new PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)); } catch (IOException e) { b.append("broken"); }
        return b.toString();
    }
    static final String PAGES = "3 300x200 one at a time ffffffff ff28c864; ffffffff ff286e3c ff28814f ffffffff; true 0; 1 200x300 no fourth locked broken";
    private static void write(File f, String s) throws IOException { try (FileOutputStream o = new FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); } }
}
