package megler.test.natives;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Runs the native library through everything Lib declares, one named step after another. Each step is a line of the log --
 * "name ok" or "name FAILED" and why -- and a line on the screen; the test reads the log, a person the screen. Under the lines is
 * the bitmap the library painted, drawn as it is, pixel for pixel. Between the two, two SurfaceViews native code draws on
 * (WindowTest), whose steps go on after these.
 */
public class Main extends Activity {
    private static final StringBuilder sLines = new StringBuilder();
    private static int sOk, sFailed;
    private static TextView sText;

    static void say(String name, boolean ok, String detail) {
        if (ok) sOk++;
        else sFailed++;
        String line = name + (ok ? " ok" : " FAILED" + (detail == null ? "" : ": " + detail));
        Log.i("NativesTest", line);
        sLines.append(line).append('\n');
        if (sText != null) sText.setText(sLines);
    }

    private interface Step {
        boolean run() throws Throwable;
    }

    private String detail;

    private void step(String name, Step s) {
        detail = null;
        try {
            say(name, s.run(), detail);
        } catch (Throwable t) {
            say(name, false, t.toString());
        }
    }

    /*
     * A step about what the collector lets go of, three times at most, each with arrays of its own. Among the words it scans
     * are random numbers: under Linux the stack guard, one number for the whole process in every frame that has a buffer, and
     * the stack pointer and return address of a setjmp, scrambled. Where one of them happens to be an address in one of the
     * step's arrays it keeps that array for good, about once in a hundred runs (2026-12-24: 9 steps in 160 runs, all by words
     * of the stack of the thread that collects). The next arrays lie elsewhere. What a thread left behind keeps them each time.
     */
    private boolean thrice(String name, Step s) throws Throwable {
        for (int k = 1; !s.run(); k++) {
            if (k == 3) return false;
            Log.i("NativesTest", name + ": " + detail + "; once more, with others");
        }
        return true;
    }

    private boolean looseWords() throws Exception {
        /*
         * Java threads with a word into a big int[] on their C stacks -- one blocked in its native code's own wait (as a
         * socket's read), one parked in Object.wait, one in LockSupport.park -- and nothing else holding the arrays: in
         * Spotify (0.1.0.897) ExoPlayer's, OkHttp's and RxJava's threads kept Rive's 9.6 MB int[] so. Collected, none
         * may stay: on Android nothing holds them.
         */
        final Object lock = new Object();
        final boolean[] lasted = new boolean[3];
        final java.util.ArrayList<java.lang.ref.WeakReference<int[]>> arrays = new java.util.ArrayList<>();
        Thread[] blocked = new Thread[3];
        for (int k = 0; k < 3; k++) {
            // (Made and stashed on a thread of its own that ends: no frame of this thread's ever had it.)
            Thread maker = new Thread(() -> {
                int[] a = new int[1 << 20];
                synchronized (arrays) { arrays.add(new java.lang.ref.WeakReference<>(a)); }
                Lib.stashInside(a);
            }, "loose-maker-" + k);
            maker.start();
            maker.join();
            final int which = k;
            blocked[k] = new Thread(() -> {
                lasted[which] = which == 0 ? Lib.blockWithStash() : which == 1 ? Lib.waitWithStash(lock) : Lib.parkWithStash();
            }, "loose-" + (k == 0 ? "native" : k == 1 ? "wait" : "park"));
            blocked[k].start();
            for (int tries = 0; tries < 500 && !Lib.stashTaken(); tries++) Thread.sleep(10);
        }
        Thread.sleep(200);
        int alive = 0;
        for (int round = 0; round < 10; round++) {
            System.gc();
            System.runFinalization();
            alive = 0;
            synchronized (arrays) {
                for (java.lang.ref.WeakReference<int[]> w : arrays) if (w.get() != null) alive++;
            }
            if (alive == 0) break;
            Thread.sleep(100);
        }
        Lib.unblock();
        synchronized (lock) { lock.notifyAll(); }
        java.util.concurrent.locks.LockSupport.unpark(blocked[2]);
        for (Thread t : blocked) t.join(10000);
        detail = "arrays " + arrays.size() + ", still alive after collections " + alive + ", the words lasted " + lasted[0] + " " + lasted[1] + " " + lasted[2];
        return arrays.size() == 3 && alive == 0 && lasted[0] && lasted[1] && lasted[2];
    }

    private boolean attachedDecodes() throws Exception {
        /*
         * Rive's image decode as Spotify runs it (Lib.decodeToBitmap): threads of the library's own, attached for good and
         * waiting for work between decodes as Rive's "Rive CmdServer" threads do, have Java decode a picture to an int[] and
         * let go of it. Spotify's process kept them (the large objects' [I from 1 to 251 MB, made by decodeToBitmap) until a
         * 14 MB new[] of Rive's found no room. Collected, none of them may stay: on Android nothing holds them.
         */
        Bitmap picture = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xFF336699);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        if (!picture.compress(Bitmap.CompressFormat.PNG, 100, png)) { detail = "no PNG"; return false; }
        picture.recycle();
        byte[] encoded = png.toByteArray();
        int threads = 3, times = 4;
        synchronized (Lib.decoded) { Lib.decoded.clear(); }
        int started = Lib.decodersStart(threads);
        int done = started == threads ? Lib.decodersRun(encoded, times, 0xFF336699) : -1;
        int made, alive = 0;
        synchronized (Lib.decoded) { made = Lib.decoded.size(); }
        for (int round = 0; round < 10; round++) {
            System.gc();
            System.runFinalization();
            alive = 0;
            synchronized (Lib.decoded) {
                for (java.lang.ref.WeakReference<int[]> w : Lib.decoded) if (w.get() != null) alive++;
            }
            if (alive == 0) break;
            Thread.sleep(100);
        }
        Lib.decodersStop();
        detail = "threads " + started + " decoded " + done + " of " + threads * times + ", made " + made + ", still alive after collections " + alive;
        return started == threads && done == threads * times && made == threads * times && alive == 0;
    }

    /** The painted bitmap, 16 pixels in from the view's corner, on a dark field. */
    static class Picture extends View {
        Bitmap bitmap;

        Picture(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF202020);
            if (bitmap != null) canvas.drawBitmap(bitmap, 16, 16, null);
        }
    }

    private Picture picture;
    private WindowTest windows;
    private StackTest stack;
    private boolean glueStarted;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFE0E0E0);
        picture = new Picture(this);
        root.addView(picture, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 96));
        /* Native code on SurfaceViews, under the picture; its steps go on after the others, one for each tap of the test's. */
        windows = new WindowTest(this);
        root.addView(windows.view(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 120));
        /* (The tap after the stack's starts a NativeActivity of the app's own, Glue.) */
        root.setOnTouchListener((v, e) -> {
            if (e.getAction() != android.view.MotionEvent.ACTION_UP) return true;
            if (stack != null && !glueStarted) {
                glueStarted = true;
                startActivity(new android.content.Intent(this, Glue.class));
            } else {
                windows.tapped();
            }
            return true;
        });
        /* And, at the tap after the window test's last step, two SurfaceViews one over the other, the one over the window translucent, under the row (StackTest). */
        windows.afterLast = () -> {
            if (stack != null) return;
            stack = new StackTest(this);
            root.addView(stack.view(), 2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
        };
        sText = new TextView(this);
        sText.setTextColor(0xFF000000);
        sText.setTextSize(10);
        root.addView(sText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        Log.i("NativesTest", "onCreate");
        runAll();
        Log.i("NativesTest", "done ok=" + sOk + " failed=" + sFailed);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        int[] at = new int[2];
        picture.getLocationOnScreen(at);
        Log.i("NativesTest", "layout focus=" + focus + " picture=" + at[0] + "," + at[1] + "," + picture.getWidth() + "x" + picture.getHeight());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (stack != null) stack.end();
        windows.end();
        Log.i("NativesTest", "onDestroy");
    }

    private void runAll() {
        final String libDir = getApplicationInfo().nativeLibraryDir;

        step("load", () -> {
            detail = "calls=" + Lib.onLoadCalls + " class=" + Lib.onLoadClass;
            return Lib.onLoadCalls == 1 && Lib.onLoadClass == Lib.class;
        });
        step("registered", () -> Lib.addInts(2, 3) == 5 && new Lib(7).instanceTimes(6) == 42 && "RegisterNatives".equals(Lib.registeredHow()));
        step("primitives", () -> !Lib.flip(true) && Lib.flip(false) && Lib.nextByte((byte) 127) == (byte) -128 && Lib.nextChar('a') == 'b' && Lib.nextChar('￿') == 0
                && Lib.nextShort((short) 32767) == (short) -32768 && Lib.nextInt(Integer.MAX_VALUE) == Integer.MIN_VALUE && Lib.nextLong(Long.MAX_VALUE) == Long.MIN_VALUE
                && Lib.nextLong(0xFFFFFFFFL) == 0x100000000L && Lib.half(3f) == 1.5f && Lib.twice(1.25) == 2.5 && Lib.twice(-1e300) == -2e300);
        step("stack-mix", () -> {
            double want = 1 + (double) (2L << 40) + 3.5 + 4 + (double) -5L + (double) 6.25f + 7.125 + (double) (1L << 50) + 9 + 0.5;
            double got = Lib.mix(1, 2L << 40, 3.5, 4, -5L, 6.25f, 7.125, 1L << 50, 9, 0.5);
            long wantLong = (1L << 40) * 3 + 2 * 5 + (-3L << 35) * 7 + (byte) -4 * 11 + 5L * 13 + (short) -6 * 17 + 'A' * 19 + 23;
            long gotLong = new Lib(0).mixLong(1L << 40, 2, -3L << 35, (byte) -4, 5L, (short) -6, 'A', true);
            detail = got + " for " + want + ", " + gotLong + " for " + wantLong;
            return got == want && gotLong == wantLong;
        });
        step("overloads", () -> Lib.over(5) == 6 && Lib.over("abc") == 3);
        step("arrays", () -> {
            int[] ints = { 1, 2, 3, -10 };
            byte[] bytes = new byte[8];
            double[] doubles = { 0.25, 0.5, 1.0 };
            boolean[] z = { false, true };
            char[] c = { 'x', 'q' };
            short[] s = { 0, -7 };
            float[] f = { 0f, 2.5f };
            long[] squares = Lib.squares(5);
            String[] words = Lib.words("a bc def");
            boolean ok = Lib.sum(ints) == -4 && Arrays.equals(ints, new int[] { -1, -2, -3, 10 });
            Lib.fill(bytes, 2, 3, (byte) 9);
            ok &= Arrays.equals(bytes, new byte[] { 0, 0, 9, 9, 9, 0, 0, 0 });
            ok &= squares.length == 5 && squares[0] == 0 && squares[4] == 16L * 1000000007L;
            ok &= Lib.sumCritical(doubles) == 1.75 && doubles[0] == 0.75 && doubles[2] == 1.5;
            ok &= Lib.others(z, c, s, f) == 1000 + 'q' - 7 + 2 && z[0] == false && c[0] == 'r' && s[0] == -8 && f[0] == 5f;
            ok &= words.length == 3 && "a".equals(words[0]) && "bc".equals(words[1]) && "def".equals(words[2]) && Lib.total(words) == 6;
            return ok;
        });
        step("bounds", () -> {
            int bits = Lib.bounds(new int[] { 1, 2, 3, 4 }, new Object[2], "abcd");
            detail = "0x" + Integer.toHexString(bits);
            return bits == 31;
        });
        step("strings", () -> {
            int[] bytes = new int[1];
            String world = Lib.region("hello wörld", 6, 5, bytes);
            detail = Lib.greet("мир") + " | " + Lib.reverse("ab€c") + " | " + world + " " + bytes[0];
            return "hello, мир".equals(Lib.greet("мир")) && "c€ba".equals(Lib.reverse("ab€c")) && "wörld".equals(world) && bytes[0] == 6
                    && "".equals(Lib.reverse(""));
        });
        step("callback", () -> {
            final Object[] seen = new Object[4];
            long before = Lib.counter;
            int r = Lib.callBack((a, b, c, s) -> {
                seen[0] = a;
                seen[1] = b;
                seen[2] = c;
                seen[3] = s;
                return a * 2;
            }, 21);
            Lib made = Lib.make(9, "made");
            detail = r + " " + Arrays.toString(seen) + " counter+" + (Lib.counter - before);
            return r == 42 && seen[0].equals(21) && seen[1].equals(21L << 33) && seen[2].equals(5.25) && "from native".equals(seen[3])
                    && Lib.counter - before == "from native/1.5".length() && made.factor == 9 && "made".equals(made.label) && made.instanceTimes(2) == 18;
        });
        step("throw-native", () -> {
            String first = null;
            int code = 0;
            try {
                Lib.throwIt("thrown in C");
            } catch (IllegalStateException e) {
                first = e.getMessage();
            }
            try {
                Lib.throwOwn(77);
            } catch (Lib.Failure e) {
                code = e.code;
            }
            detail = first + " " + code;
            return "thrown in C".equals(first) && code == 77;
        });
        step("throw-java", () -> "thrown in Java".equals(Lib.catchIt(() -> {
            throw new UnsupportedOperationException("thrown in Java");
        })) && "nothing was thrown".equals(Lib.catchIt(() -> { })));
        step("find-class", () -> {
            String missing = Lib.find("megler/test/natives/Nothing"), missingArray = Lib.find("[Lno/such/Thing;");
            boolean stillMissing = false;
            try {
                Class.forName("megler.test.natives.Nothing");
            } catch (ClassNotFoundException e) {
                stillMissing = true;
            }
            detail = missing + " " + missingArray + " " + stillMissing;
            return "found".equals(Lib.find("megler/test/natives/Lib$Failure")) && "found".equals(Lib.find("[Lmegler/test/natives/Lib;")) && "found".equals(Lib.find("[[I"))
                    && "found".equals(Lib.find("android/view/View")) && "java.lang.ClassNotFoundException".equals(missing)
                    && "java.lang.ClassNotFoundException".equals(missingArray) && stillMissing;
        });
        step("references", () -> {
            int bits = Lib.refs(new Lib(1));
            detail = "0x" + Integer.toHexString(bits);
            return bits == 0xFFFF;
        });
        step("reflection", () -> {
            int[] out = new int[2];
            Lib.counter = 31;
            Object m = Lib.reflect(Lib.class.getDeclaredMethod("addInts", int.class, int.class), Lib.class.getDeclaredField("counter"), out);
            detail = out[0] + " " + out[1] + " " + m + " " + Lib.reflected[0];
            return out[0] == 42 && out[1] == 31 && m instanceof Method && "staticBack".equals(((Method) m).getName())
                    && "x/2.0".equals(((Method) m).invoke(null, "x", 2f)) && Lib.reflected[0] instanceof Field && "factor".equals(((Field) Lib.reflected[0]).getName());
        });
        step("monitor", () -> Lib.monitor(new Object()));
        step("thread", () -> {
            Lib.ThreadReport r = new Lib.ThreadReport();
            boolean started = Lib.startThread(r, "native-worker", false);
            detail = "started=" + started + " called=" + r.called + " GetEnv " + r.before + "/" + r.after + " attach=" + r.rc + " app=" + r.app + " string=" + r.string + " kept=" + r.kept
                    + " name=" + r.name + " daemon=" + r.daemon + " group=" + r.group + " after detach=" + Lib.afterDetach();
            return started && r.called && r.before == -2 && r.rc == 0 && r.after == 0 && !r.app && r.string && r.kept && "native-worker".equals(r.name) && !r.daemon
                    && "main".equals(r.group) && Lib.afterDetach() == -2;
        });
        step("thread-daemon", () -> {
            Lib.ThreadReport r = new Lib.ThreadReport();
            boolean started = Lib.startThread(r, "native-daemon", true);
            detail = "called=" + r.called + " name=" + r.name + " daemon=" + r.daemon;
            return started && r.called && "native-daemon".equals(r.name) && r.daemon;
        });
        step("needed-library", () -> Lib.dep(1L << 33) == (1L << 33) * 4242);
        // The same by an AssetManager the app made: none of the app's assets, but those of the APKs put into it (a copy of the app's own, and one with an asset of the same name in
        // it, which was added last and is the one found).
        step("asset-of-its-own", () -> {
            final java.lang.reflect.Method add = android.content.res.AssetManager.class.getMethod("addAssetPath", String.class);
            final android.content.res.AssetManager own = android.content.res.AssetManager.class.getDeclaredConstructor().newInstance();
            final String app = Lib.readAsset(getAssets(), "note.txt"), none = Lib.readAsset(own, "note.txt");
            final java.io.File copy = new java.io.File(getFilesDir(), "copy.apk"), other = new java.io.File(getFilesDir(), "other.apk");
            java.nio.file.Files.copy(new java.io.File(getPackageCodePath()).toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            add.invoke(own, copy.getPath());
            final String copied = Lib.readAsset(own, "note.txt");
            try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(other))) {
                z.putNextEntry(new java.util.zip.ZipEntry("assets/note.txt"));
                z.write("of another APK".getBytes("UTF-8"));
                z.closeEntry();
            }
            add.invoke(own, other.getPath());
            detail = app + " / " + none + " / " + copied + " / " + Lib.readAsset(own, "note.txt");
            return app != null && none == null && app.equals(copied) && "of another APK".equals(Lib.readAsset(own, "note.txt"));
        });
        step("asset", () -> {
            String text = Lib.readAsset(getAssets(), "note.txt");
            detail = String.valueOf(text);
            return text != null && "an asset, read from native code".equals(text.trim()) && Lib.readAsset(getAssets(), "nothing.txt") == null;
        });
        step("bitmap", () -> {
            Bitmap bm = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            String told = Lib.paint(bm);
            detail = told + " " + Integer.toHexString(bm.getPixel(4, 4)) + " " + Integer.toHexString(bm.getPixel(20, 40)) + " " + Integer.toHexString(bm.getPixel(40, 4)) + " "
                    + Integer.toHexString(bm.getPixel(63, 63));
            picture.bitmap = bm;
            picture.invalidate();
            return "64x64 stride=256 format=1 rc=0".equals(told) && bm.getPixel(4, 4) == 0xFF00FF00 && bm.getPixel(20, 40) == 0xFFFF0000 && bm.getPixel(40, 4) == 0xFF0000FF
                    && bm.getPixel(15, 15) == 0xFF00FF00 && bm.getPixel(16, 16) == 0xFFFF0000 && bm.getPixel(63, 63) == 0x80FFFFFF;
        });
        // One of two bytes a pixel and one of its alpha alone are so to native code; it writes one pixel, and the others keep what they had.
        step("bitmap-forms", () -> {
            Bitmap two = Bitmap.createBitmap(4, 2, Bitmap.Config.RGB_565), one = Bitmap.createBitmap(4, 2, Bitmap.Config.ALPHA_8), four = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            two.setPixels(new int[] { 0xFF123456, 0xFFFFFFFF, 0xFF000000, 0xFF0000FF, 0xFF00FF00, 0xFFFF0000, 0xFF808080, 0xFF00FFFF }, 0, 4, 0, 0, 4, 2);
            one.setPixels(new int[] { 0x80000000, 0xFF000000, 0, 0x01000000, 0x02000000, 0x03000000, 0xFE000000, 0x40000000 }, 0, 4, 0, 0, 4, 2);
            four.setHasAlpha(false);
            detail = Lib.forms(two, 0xF81F) + ", " + Lib.forms(one, 0x41) + ", " + Lib.forms(four, 0) + "; " + Integer.toHexString(two.getPixel(0, 0) & 0xFFF8FCF8) + " "
                    + Integer.toHexString(two.getPixel(1, 0)) + " " + Integer.toHexString(two.getPixel(3, 1)) + ", " + Integer.toHexString(one.getPixel(0, 0)) + " " + Integer.toHexString(one.getPixel(1, 0)) + " "
                    + Integer.toHexString(one.getPixel(3, 1));
            return ("4x2 stride=8 format=4 flags=1 rc=0,0 one: 11aa ffff 0 1f 7e0 f800 8410 7ff, 4x2 stride=4 format=8 flags=0 rc=0,0 one: 80 ff 0 1 2 3 fe 40, "
                    + "1x1 stride=4 format=1 flags=1 rc=0,0 one: 0; ff103450 ffff00ff ff00ffff, 80000000 41000000 40000000").equals(detail);
        });
        // A hardware buffer of native code's as a Java HardwareBuffer (AHardwareBuffer_toHardwareBuffer), and back
        // (_fromHardwareBuffer), and a Bitmap of what it holds (Bitmap.wrapHardwareBuffer), as Office's airspace.Image draws
        // its content (issue #75); closed, it is no buffer.
        step("hardware-buffer", () -> {
            android.hardware.HardwareBuffer hb = Lib.hardwareBuffer();
            if (hb == null) { detail = "none"; return false; }
            String held = Lib.heldBuffer(hb);
            Bitmap bm = Bitmap.wrapHardwareBuffer(hb, null);
            detail = hb.getWidth() + "x" + hb.getHeight() + " format=" + hb.getFormat() + " layers=" + hb.getLayers() + " held=" + held
                    + (bm != null ? " " + Integer.toHexString(bm.getPixel(0, 0)) + " " + Integer.toHexString(bm.getPixel(3, 1)) + " mutable=" + bm.isMutable() : " no bitmap");
            boolean ok = hb.getWidth() == 4 && hb.getHeight() == 2 && hb.getFormat() == 1 && hb.getLayers() == 1 && "4x2 format 1".equals(held)
                    && bm != null && bm.getWidth() == 4 && bm.getPixel(0, 0) == 0xFFFF0000 && bm.getPixel(3, 1) == 0xFF00FF00 && !bm.isMutable();
            hb.close();
            return ok && hb.isClosed() && Bitmap.wrapHardwareBuffer(hb, null) == null;
        });
        // Native code's image reader (libmediandk's AImageReader), as Chromium has one for each video of a page: drawn on by
        // native code through its window and by Java through its Surface (ANativeWindow_toSurface), its pictures taken (jni/images.c).
        step("image-reader", () -> {
            detail = Images.reader();
            return ("made=0 again=0 refused=-10004,-10004 about=8x4,23,2 window=1 none=-30001,1,-1"
                    + "; drawn=0 told=1,1 taken=0,-1 6x2 0,0,6,2 format=23 planes=3 timed=1 buffer=6x2,1 ff0000ff ff00ff00 yuv=52,90,5a,f0"
                    + "; surface=1 told=4 first=ffff0000 newest=ff604020 third=-30002; quiet=4; gone=1").equals(detail);
        });
        // Native code's decoders and media files (libmediandk's AMediaCodec and AMediaExtractor), as VLC, Unity's films and FFmpeg have
        // them: a film's pictures as bytes, on a surface and from callbacks, a sound, a file through a reader of its own; and an encoder, as
        // a game that records itself has it (jni/nmedia.c).
        step("native-media", () -> {
            detail = Media.run(getAssets(), getCacheDir());
            return detail.startsWith("open=0 tracks=1 video/avc 64x48 ") && detail.contains(" csd=1 rate=23.5 sample=0,1,1; c2.megler.avc.decoder encoder=0: 5 units, 1 key, config=1 csd=1 ended=1 buffers=0: 90 of 90, ended=1 formats=1 colour=21 64x48 64x48")
                    && detail.contains("; surface=0: 90, ended=1 colour=7f000789; called back=0: 90 of 90, ended=1 formats=1 errors=0; own reader=0: 90 samples, read=1, after=-1; written=0: 90; sound=0: audio/mp4a-latm ")
                    && detail.contains(", bytes, ended=1; threads=3, read 90 of 64x48 turned 90; shown ") && detail.endsWith(", the last 64x48 grey");
        });
        // OpenSL ES's recorder, for an app that may record and one that may not (jni/recorder.c): 9 is SL_RESULT_CONTENT_UNSUPPORTED.
        step("recorder-permission", () -> "0 9 0".equals(detail = Recorder.asked()));
        step("direct-buffer", () -> {
            ByteBuffer mine = ByteBuffer.allocateDirect(16);
            mine.put(0, (byte) 5);
            mine.put(3, (byte) 200);
            long sum = Lib.bufferSum(mine);
            ByteBuffer theirs = Lib.sharedBuffer();
            boolean ok = sum == 205 * 1000 + 16 && mine.get(15) == 77;
            ok &= theirs != null && theirs.isDirect() && theirs.capacity() == 8 && theirs.get(3) == 4 && theirs.get(7) == 8;
            theirs.put(0, (byte) 99);
            detail = sum + " " + theirs + " " + Lib.sharedAt(0);
            return ok && Lib.sharedAt(0) == 99;
        });
        step("configuration", () -> {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            String told = Lib.configuration(getAssets());
            /* Native code's level: Java's SDK_INT, or under ART 28, ART 9's, whose structures it may read (mg_java.c). */
            String sdk = String.valueOf(Build.VERSION.SDK_INT);
            if (told.contains(" sdk=28 ") && Build.VERSION.SDK_INT > 28) sdk = "28";
            String want = "density=" + dm.densityDpi + " sdk=" + sdk + " orientation=" + (dm.widthPixels >= dm.heightPixels ? 2 : 1) + " w="
                    + dm.widthPixels * 160 / dm.densityDpi + " h=" + dm.heightPixels * 160 / dm.densityDpi + " lang=en";
            detail = told + " for " + want;
            return want.equals(told);
        });
        step("library-folder", () -> {
            String found = ((dalvik.system.BaseDexClassLoader) getClassLoader()).findLibrary("natives");
            File lib = new File(libDir, "libnatives.so"), dep = new File(libDir, "libnatives_dep.so");
            detail = libDir + " " + found + " " + lib.length() + " " + dep.length();
            byte[] magic = new byte[4];
            try (FileInputStream in = new FileInputStream(lib)) {
                in.read(magic);
            }
            /*
             * The folder holds the APK's libraries and nothing else, each of the entry's bytes, as ByteDance's librarian sums them
             * against the APK's entries: the test put an older version's there before the start (mg_java_tests.c) -- a library this
             * one has not, and libnatives_dep.so of the entry's size and other bytes, which Megler up to 0.1.0.685 kept.
             */
            java.util.TreeSet<String> want = new java.util.TreeSet<>(), have = new java.util.TreeSet<>(Arrays.asList(new File(libDir).list()));
            boolean same = true;
            try (java.util.zip.ZipFile apk = new java.util.zip.ZipFile(getPackageCodePath())) {
                for (java.util.Enumeration<? extends java.util.zip.ZipEntry> en = apk.entries(); en.hasMoreElements();) {
                    java.util.zip.ZipEntry e = en.nextElement();
                    String name = e.getName();
                    if (!name.startsWith("lib/armeabi-v7a/") || !name.endsWith(".so")) continue;
                    File placed = new File(libDir, name.substring(16));
                    want.add(placed.getName());
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    byte[] buf = new byte[8192];
                    int n;
                    try (FileInputStream in = new FileInputStream(placed)) {
                        while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
                    }
                    if (placed.length() != e.getSize() || crc.getValue() != e.getCrc()) {
                        same = false;
                        detail += " " + placed.getName() + " is not the APK's";
                    }
                }
            }
            detail += " folder=" + have + " apk=" + want;
            return lib.getPath().equals(found) && lib.length() > 1000 && dep.length() > 1000 && magic[0] == 0x7F && magic[1] == 'E' && magic[2] == 'L' && magic[3] == 'F'
                    && want.equals(have) && same;
        });
        step("loaded-once", () -> {
            System.loadLibrary("natives");
            System.load(libDir + "/libnatives.so");
            detail = "calls=" + Lib.onLoadCalls;
            return Lib.onLoadCalls == 1;
        });
        step("named-in-maps", () -> {
            /* What maps calls a library's file opens, as on Android: the same bytes as in the library folder, not to be written (NetEase's libnesec.so reads its own so). */
            String named = null;
            try (java.io.BufferedReader maps = new java.io.BufferedReader(new java.io.FileReader("/proc/self/maps"))) {
                for (String line; (line = maps.readLine()) != null;) if (line.endsWith("/libnatives.so")) named = line.substring(line.indexOf('/'));
            }
            File there = new File(String.valueOf(named)), here = new File(libDir, "libnatives.so");
            boolean same = true;
            try (FileInputStream a = new FileInputStream(there); FileInputStream b = new FileInputStream(here)) {
                byte[] x = new byte[65536], y = new byte[65536];
                for (int n; (n = a.read(x)) == b.read(y) && n > 0;) same &= Arrays.equals(x, y);
            }
            String written = "written";
            try (FileOutputStream out = new FileOutputStream(there, true)) { out.write(0); } catch (java.io.IOException e) { written = e.getMessage(); }
            detail = named + " " + there.length() + " of " + here.length() + " same=" + same + " " + written + " " + Arrays.toString(there.getParentFile().list());
            return named != null && named.startsWith("/data/app/megler.test.natives-1/lib/") && there.length() == here.length() && here.length() > 1000 && same && written.contains("Permission denied")
                    && there.getParentFile().list().length == new File(libDir).list().length;
        });
        step("own-file", () -> {
            /* A library the app unpacks for itself and loads by its path: the bytes of the second one under a name no APK has. */
            File copy = new File(getFilesDir(), "libunpacked.so");
            byte[] buf = new byte[65536];
            int n;
            try (FileInputStream in = new FileInputStream(new File(libDir, "libnatives_dep.so")); FileOutputStream out = new FileOutputStream(copy)) {
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            System.load(copy.getPath());
            return true;
        });
        step("own-file-same-name", () -> {
            /*
             * A library of the APK's name and size and other bytes, made by the app and loaded by its path before anything loaded
             * the APK's of that name: the APK's libnatives_alt.so with the "version 1" of its text made "version 2". On Android
             * System.load loads the file it is given; TikTok Lite 47.7.4 loads the libnpth.so it unpacks so.
             */
            File src = new File(libDir, "libnatives_alt.so"), dir = new File(getFilesDir(), "own"), copy = new File(dir, "libnatives_alt.so");
            byte[] bytes = new byte[(int) src.length()], from = "natives_alt version 1".getBytes("US-ASCII");
            try (FileInputStream in = new FileInputStream(src)) {
                int at = 0, n;
                while (at < bytes.length && (n = in.read(bytes, at, bytes.length - at)) > 0) at += n;
            }
            int found = -1, times = 0;
            for (int i = 0; i + from.length <= bytes.length; i++) {
                int k = 0;
                while (k < from.length && bytes[i + k] == from[k]) k++;
                if (k == from.length) {
                    found = i;
                    times++;
                }
            }
            if (times != 1) {
                detail = "the library has its text " + times + " times";
                return false;
            }
            bytes[found + from.length - 1] = '2';
            dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(copy)) {
                out.write(bytes);
            }
            System.load(copy.getPath());
            String said = Alt.version();
            detail = "said=" + said + " size=" + copy.length() + "/" + src.length();
            return "natives_alt version 2".equals(said) && copy.length() == src.length();
        });
        step("dlopen-own-file", () -> {
            /* A library the app wrote itself, in a folder no library came from before, opened by native code by its path. */
            File dir = new File(getFilesDir(), "dl"), copy = new File(dir, "libdlopened.so");
            byte[] buf = new byte[65536];
            int n;
            dir.mkdirs();
            try (FileInputStream in = new FileInputStream(new File(libDir, "libnatives_dep.so")); FileOutputStream out = new FileOutputStream(copy)) {
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            int answer = Lib.dlopenAnswer(copy.getPath());
            detail = "answer=" + answer;
            return answer == 4242;
        });
        step("missing-library", () -> {
            String byName = null, byPath = null;
            try {
                System.loadLibrary("nothere");
            } catch (UnsatisfiedLinkError e) {
                byName = e.getMessage();
            }
            try {
                System.load(libDir + "/libghost.so");
            } catch (UnsatisfiedLinkError e) {
                byPath = e.getMessage();
            }
            detail = byName + " | " + byPath;
            return byName != null && byName.contains("PathClassLoader") && byName.endsWith("couldn't find \"libnothere.so\"") && byPath != null
                    && byPath.equals("dlopen failed: library \"" + libDir + "/libghost.so\" not found");
        });
        step("missing-method", () -> {
            try {
                Lib.notThere();
            } catch (UnsatisfiedLinkError e) {
                detail = e.getMessage();
                return "No implementation found for void megler.test.natives.Lib.notThere() (tried Java_megler_test_natives_Lib_notThere and Java_megler_test_natives_Lib_notThere__)"
                        .equals(e.getMessage());
            }
            return false;
        });
        step("signal-idle", () -> {
            /*
             * A thread that waits for its next message, and has no native looper, hears a signal at once: Unity's collector stops the
             * threads it knows with one, the app's main thread among them, and waits for each to answer.
             */
            final android.os.HandlerThread t = new android.os.HandlerThread("signalled");
            t.start();
            final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
            new android.os.Handler(t.getLooper()).post(() -> { Lib.signalMe(); ready.countDown(); });
            boolean there = ready.await(10, java.util.concurrent.TimeUnit.SECONDS);
            Thread.sleep(100);
            int most = there ? Lib.signalIt(10) : -9;
            t.quitSafely();
            t.join(10000);
            detail = "the longest " + most + " us";
            return most >= 0 && most < 500000;
        });
        step("looper-watched", () -> {
            int r = Lib.watchLooper(new Lib.LooperReport());
            detail = "watchLooper=" + r;
            return r == 1;
        });
        step("looper-woken", () -> {
            /*
             * A thread whose looper native code has asked for waits in it (android.os.MessageQueue.nativePollOnce), without an end when there is no
             * message: one posted wakes it there, one of a later time comes at its time, and a quit ends it. It looked every 8 ms.
             */
            final android.os.HandlerThread t = new android.os.HandlerThread("native-looper");
            t.start();
            final android.os.Handler h = new android.os.Handler(t.getLooper());
            final boolean[] has = { false };
            h.post(() -> has[0] = Lib.hasLooper());
            long most = 0;
            for (int i = 0; i < 10; i++) {
                Thread.sleep(30);
                final java.util.concurrent.CountDownLatch come = new java.util.concurrent.CountDownLatch(1);
                final long at = System.nanoTime();
                h.post(come::countDown);
                if (!come.await(10, java.util.concurrent.TimeUnit.SECONDS)) { detail = "message " + i + " never came, looper " + has[0]; return false; }
                most = Math.max(most, System.nanoTime() - at);
            }
            Object queue = t.getLooper().getQueue();
            java.lang.reflect.Method polling = android.os.MessageQueue.class.getMethod("isPolling");
            boolean waits = false;
            for (int i = 0; i < 100 && !waits; i++) { Thread.sleep(10); waits = (Boolean) polling.invoke(queue); }
            final java.util.concurrent.CountDownLatch later = new java.util.concurrent.CountDownLatch(1);
            final long at = System.nanoTime();
            final long[] came = { 0 };
            h.postDelayed(() -> { came[0] = System.nanoTime() - at; later.countDown(); }, 80);
            boolean delayed = later.await(10, java.util.concurrent.TimeUnit.SECONDS) && came[0] >= 79000000L;
            t.quitSafely();
            t.join(10000);
            detail = "looper " + has[0] + ", the longest " + most / 100000 / 10.0 + " ms, waits " + waits + ", later " + came[0] / 1000000 + " ms, ended " + !t.isAlive()
                + ", polling then " + polling.invoke(queue);
            return has[0] && most < 1000000000L && waits && delayed && !t.isAlive() && !(Boolean) polling.invoke(queue);
        });
        step("gc-held", () -> {
            /* Twice: the global reference made in the first call must hold across the second's collection too. */
            int first = Lib.holdAcrossGc(), second = Lib.holdAcrossGc();
            detail = "first " + first + " second " + second;
            return first == 1 && second == 1;
        });
        step("loose-words", () -> thrice("loose-words", this::looseWords));
        step("attached-decodes", () -> thrice("attached-decodes", this::attachedDecodes));
        step("system-icu", () -> {
            /* Android 9's ICU is version 60; it is the Android root's, the one libcore uses. */
            int v = Lib.icuVersion();
            detail = "version=" + v;
            return v == 60;
        });
        step("system-sound", () -> {
            /*
             * The system's libraries opened by name from the app's code, a function found in each (libvulkan.so is said not to be
             * there), and sound through AAudio and through OpenSL ES as Oboe opens it from API 28 on: alike on Megler's runtime
             * and on ART, whose native code is told API 28 (Spotify's Oboe took OpenSL ES there and its stream's open failed).
             */
            int[] r = new int[5];
            Lib.systemSound(r);
            detail = "opened=0x" + Integer.toHexString(r[0]) + " found=0x" + Integer.toHexString(r[1]) + " aaudio-callbacks=" + r[2]
                    + " opensl-failed-step=" + r[3] + " opensl-callbacks=" + r[4];
            return r[0] == 0x7F && r[1] == 0x7F && r[2] >= 10 && r[3] == 0 && r[4] >= 10;
        });
        step("abi", () -> {
            /*
             * What SoLoader asks to choose an app's libraries: the hidden ApplicationInfo.primaryCpuAbi by reflection, then
             * Build.SUPPORTED_ABIS kept to those of the process's width (Process.is64Bit). Both must say 32-bit ARM.
             */
            Object primary = android.content.pm.ApplicationInfo.class.getDeclaredField("primaryCpuAbi").get(getApplicationInfo());
            detail = "primary=" + primary + " is64=" + android.os.Process.is64Bit() + " supported=" + java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS);
            return "armeabi-v7a".equals(primary) && !android.os.Process.is64Bit() && "armeabi-v7a".equals(android.os.Build.SUPPORTED_ABIS[0])
                    && android.os.Build.SUPPORTED_64_BIT_ABIS.length == 0;
        });
        step("device", () -> {
            /* The device a game chooses its detail by: Build's fields and the properties native code reads name the same one. */
            String model = Lib.systemProperty("ro.product.model"), device = Lib.systemProperty("ro.product.device"),
                   maker = Lib.systemProperty("ro.product.manufacturer"), platform = Lib.systemProperty("ro.board.platform");
            detail = "model=" + android.os.Build.MODEL + "/" + model + " device=" + android.os.Build.DEVICE + "/" + device + " maker="
                    + android.os.Build.MANUFACTURER + "/" + maker + " platform=" + platform;
            // (And what it says of its radio is no empty text: Aurora Store threw the whole description away for one, and asked Google Play for a Pixel 9a's apps.)
            if (!"unknown".equals(android.os.Build.getRadioVersion())) return false;
            return "Pixel".equals(android.os.Build.MODEL) && android.os.Build.MODEL.equals(model) && android.os.Build.DEVICE.equals(device)
                    && android.os.Build.MANUFACTURER.equals(maker) && "msm8996".equals(platform);
        });
        step("string-alloc", () -> {
            /* A string AllocObject made and a String constructor called on it through JNI, as an app-lock library makes its hashes. */
            String s = Lib.allocatedString("hash\u00e9".getBytes(java.nio.charset.StandardCharsets.UTF_8), new char[] { 'a', 'b', 'c' });
            detail = "string=" + s;
            return "hash\u00e9|abc".equals(s) && s.length() == 9 && s.hashCode() == "hash\u00e9|abc".hashCode();
        });
        step("many-args", () -> {
            /* Java called back from native code with 78 arguments (mg_jni.c's JARGS), through "..." and through jvalues. */
            Object[] names = new Object[33];
            for (int k = 0; k < names.length; k++) names[k] = "o" + k;
            int r = Lib.manyArgs(names);
            detail = "" + r;
            return r == 3139533;
        });
        step("deep-callbacks", () -> {
            /*
             * Native code and Java calling each other 150 levels deep on a thread of the default stack, as Meta's FlexLayout
             * measures a layout (Instagram, Messenger and Facebook Lite ended at their sign-in screens with "StackOverflowError: 22
             * calls from native code deep"): Android's threads have 1 MB for it.
             */
            /* At the bottom a collection on that thread, then one by this thread while that one waits there, then garbage made
               where what the collections lost would be: each level's string, held by its native frame alone, must be as it was. */
            final int[] got = { -2 };
            final Throwable[] failed = new Throwable[1];
            final java.util.concurrent.CountDownLatch atBottom = new java.util.concurrent.CountDownLatch(1), collected = new java.util.concurrent.CountDownLatch(1);
            final String[] junk = new String[512];
            Lib.deepest = () -> {
                System.gc();
                atBottom.countDown();
                try { collected.await(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                for (int k = 0; k < 20000; k++) junk[k % junk.length] = "garbage of the layout " + k;
            };
            Thread t = new Thread(() -> {
                try { got[0] = Lib.down(150); } catch (Throwable e) { failed[0] = e; }
            }, "deep-layout");
            t.start();
            /* (Not waited for where the thread could not go so deep: what stopped it is said, and the step fails.) */
            while (!atBottom.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (!t.isAlive()) {
                    Lib.deepest = null;
                    detail = "the thread ended at depth " + got[0] + ": " + failed[0];
                    return false;
                }
            }
            System.gc();
            collected.countDown();
            t.join();
            Lib.deepest = null;
            detail = "depth " + got[0] + ", " + Lib.levelBytes() + " bytes of stack a level" + (failed[0] != null ? " " + failed[0] : "");
            Log.i("NativesTest", "deep-callbacks: " + detail);
            return got[0] == 150 && failed[0] == null;
        });
        step("art-dexfile", () -> {
            /*
             * DexFile.mCookie as Android 9 has it: [0] the oat file (the app's code compiled ahead of time, or none), [1] the art::DexFile of the APK's classes.dex,
             * whose fields native code reads (AppGuard, Ark ReCode's protection); and the same cookie through reflection.
             */
            String apk = getPackageCodePath();
            long crc;
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk)) {
                crc = zip.getEntry("classes.dex").getCrc();
            }
            detail = Lib.dexFile(getClassLoader(), apk, crc);
            if (detail != null) return false;
            Object list = field(Class.forName("dalvik.system.BaseDexClassLoader"), "pathList").get(getClassLoader());
            Object[] elements = (Object[]) field(list.getClass(), "dexElements").get(list);
            Object dexFile = field(elements[0].getClass(), "dexFile").get(elements[0]);
            long[] cookie = (long[]) field(dexFile.getClass(), "mCookie").get(dexFile);
            detail = Arrays.toString(cookie);
            return cookie.length >= 2 && cookie[0] == 0 && cookie[1] > 0 && (cookie[1] & 3) == 0
                    && cookie == field(dexFile.getClass(), "mInternalCookie").get(dexFile);
        });
        step("crash-handler", () -> {
            /*
             * The app's own SIGSEGV handler in place, as a crash reporter's is in nearly every app: a null object's field and
             * a stack too deep in compiled code are still ART's (its implicit checks are faults, which its handler turns into
             * exceptions, ahead of any of the app's, as libsigchain keeps it on Android), and the app's handler is never
             * called for them. Compiled by the JIT first (or ahead of time).
             */
            Holder h = new Holder(3);
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 20000; i++) s += readX(h) + down(i & 15);
                Thread.sleep(20);
            }
            Lib.segvHandler(true);
            boolean npe = false, soe = false;
            try {
                try {
                    readX(null);
                } catch (NullPointerException e) {
                    npe = true;
                }
                try {
                    down(10000000);
                } catch (StackOverflowError e) {
                    soe = true;
                }
            } finally {
                Lib.segvHandler(false);
            }
            int calls = Lib.segvHandlerCalls();
            detail = "null " + npe + ", stack " + soe + ", the app's handler called " + calls + " times";
            return npe && soe && calls == 0 && s > 0;
        });
        /* (The last: what comes is in a queue of 256 events, five seconds of them, and this thread is to take them soon.) */
        step("sensors", () -> {
            /* The phone's sensors through the NDK (jni/natives.c, watchSensors): its events come later, on this thread's looper. */
            int r = Lib.watchSensors(new Lib.SensorReport());
            detail = "watchSensors=" + r;
            return r == 1;
        });
    }

    static final class Holder {
        int x;
        Holder(int x) { this.x = x; }
    }

    static int readX(Holder h) {
        return h.x + 1;
    }

    static int down(int n) {
        return n <= 0 ? 0 : 1 + down(n - 1);
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
