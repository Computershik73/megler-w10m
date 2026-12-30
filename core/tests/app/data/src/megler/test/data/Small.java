package megler.test.data;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.MessageQueue;
import android.os.ParcelFileDescriptor;
import android.util.Half;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Size;
import android.util.SizeF;
import android.util.StateSet;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The platform's small classes, whose methods were signatures alone or not quite Android's. */
final class Small {
    private Small() {}

    private static String thrown(java.util.concurrent.Callable<?> what) {
        try { return "nothing, but " + what.call(); } catch (Throwable t) { return t.getClass().getSimpleName() + ": " + t.getMessage(); }
    }

    static String classes() throws Exception {
        final StringBuilder said = new StringBuilder();
        // Half: 1.5 is 0x3e00, and there and back.
        said.append(Integer.toHexString(Half.toHalf(1.5f) & 0xffff)).append(' ').append(Half.toFloat((short) 0xc100)).append(' ').append(Half.toString(Half.toHalf(0.1f))).append(' ').append(Half.greater(Half.toHalf(2), Half.toHalf(1)));
        android.util.MutableInt m = new android.util.MutableInt(5);
        m.value++;
        said.append("; ").append(m.value).append(' ').append(new android.util.MutableBoolean(true).value);
        said.append("; ").append(Size.parseSize("640*480")).append(' ').append(SizeF.parseSizeF("1.5x2")).append(' ').append(thrown(() -> Size.parseSize("640")).replaceAll(":.*", ""));
        final StringBuilder printed = new StringBuilder();
        new android.util.StringBuilderPrinter(printed).println("printed");
        said.append("; ").append(printed.toString().trim());
        // (Hidden, and asked for by reflection: how long something took, as dumpsys says it.)
        printed.setLength(0);
        Class.forName("android.util.TimeUtils").getMethod("formatDuration", long.class, StringBuilder.class).invoke(null, 93784005L, printed);
        said.append("; ").append(printed);
        said.append("; ").append(android.util.TimeUtils.getTimeZone(3600000, false, 1546300800000L, "fr").getID());
        said.append("; ").append(StateSet.dump(new int[] { android.R.attr.state_pressed, android.R.attr.state_enabled }).trim());
        // A value skipped where there is none: it went round for ever.
        final JsonReader r = new JsonReader(new StringReader("[]"));
        r.beginArray();
        said.append("; ").append(thrown(() -> { r.skipValue(); return "skipped"; }).replaceAll(":.*", ""));
        final JsonReader n = new JsonReader(new StringReader("\ufeff{\"a\": 01, \"b\": TRUE, \"c\": [1, {\"d\": 2}], \"e\": 12345678901234567890}"));
        n.setLenient(true);
        n.beginObject();
        said.append(' ').append(n.nextName()).append(n.nextString()).append(' ').append(n.nextName()).append(n.nextBoolean()).append(' ').append(n.nextName());
        n.skipValue();
        said.append(' ').append(n.nextName()).append(n.peek() == JsonToken.NUMBER ? n.nextString() : "?");
        final android.util.DisplayMetrics d = new android.util.DisplayMetrics();
        d.setToDefaults();
        said.append("; ").append(d.widthPixels).append(' ').append(d.density > 0);
        // What is in the map in the parcel is what was in it then.
        final android.os.Parcel p = android.os.Parcel.obtain();
        final android.content.ContentValues v = new android.content.ContentValues();
        v.put("k", 1);
        v.writeToParcel(p, 0);
        v.put("k", 2);
        p.setDataPosition(0);
        said.append("; ").append(android.content.ContentValues.CREATOR.createFromParcel(p).get("k"));
        p.recycle();
        return said.toString();
    }

    /** Members Android has public, called as an app calls them. */
    static String access(Activity a) {
        final StringBuilder said = new StringBuilder();
        final android.widget.TextView t = new android.widget.TextView(a);
        t.setText("kept");
        t.setFreezesText(true);
        final android.os.Parcelable s = t.onSaveInstanceState();
        final android.widget.TextView u = new android.widget.TextView(a);
        u.onRestoreInstanceState(s);
        said.append(u.getText());
        final android.widget.ImageView i = new android.widget.ImageView(a);
        said.append(' ').append(i.onCreateDrawableState(0) != null);
        final android.widget.LinearLayout group = new android.widget.LinearLayout(a);
        group.addView(t);
        group.dispatchSetSelected(true);
        group.dispatchSetActivated(true);
        said.append(' ').append(t.isSelected()).append(' ').append(t.isActivated());
        // A layout of the app's own that asks LinearLayout for its parameters, by the type Android gives them.
        final int[] weight = new int[1];
        new android.widget.LinearLayout(a) {
            { final LayoutParams lp = super.generateLayoutParams(new LayoutParams(3, 4, 5)); weight[0] = lp.width * 100 + lp.height * 10 + (int) lp.weight; }
        };
        said.append(' ').append(weight[0]);
        final android.widget.Switch w = new android.widget.Switch(a);
        w.onMeasure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED);
        said.append(' ').append(w.getMeasuredWidth() > 0);
        return said.toString();
    }

    /** A message's life, and a loop's rules. */
    static String messages() throws Exception {
        final StringBuilder said = new StringBuilder();
        final HandlerThread t = new HandlerThread("messages");
        t.start();
        final LinkedBlockingQueue<Message> had = new LinkedBlockingQueue<>();
        final LinkedBlockingQueue<String> heard = new LinkedBlockingQueue<>();
        final CountDownLatch go = new CountDownLatch(1);
        final Handler h = new Handler(t.getLooper()) {
            @Override public void handleMessage(Message m) {
                heard.add(m.what + " " + m.arg1 + " " + m.obj);
                if (m.what == 1) heard.add(thrown(() -> { sendMessage(m); return "sent"; }).replaceAll(".*\\} ", "").replaceAll("@.*", ""));
                had.add(m);
            }
        };
        h.post(() -> { try { go.await(); } catch (InterruptedException e) { } });
        final Message m = h.obtainMessage(1, 2, 0, "obj");
        h.sendMessage(m);
        // In the queue once: a second time is refused, and what waits behind it is still there.
        said.append(thrown(() -> h.sendMessage(m)).replaceAll("\\{.*\\} ", ""));
        said.append("; ").append(thrown(() -> { m.recycle(); return "given back"; }));
        h.sendEmptyMessage(3);
        go.countDown();
        said.append("; ").append(heard.poll(10, TimeUnit.SECONDS)).append(", ").append(heard.poll(10, TimeUnit.SECONDS)).append(", ").append(heard.poll(10, TimeUnit.SECONDS));
        had.poll(10, TimeUnit.SECONDS);
        had.poll(10, TimeUnit.SECONDS);
        // Handled, it is emptied, and is the next one obtained by somebody.
        final CountDownLatch through = new CountDownLatch(1);
        h.post(through::countDown);
        through.await(10, TimeUnit.SECONDS);
        for (int i = 0; i < 200 && m.getTarget() != null; i++) Thread.sleep(5);     /* (that last one may have been it: until it is given back) */
        said.append("; emptied ").append(m.what).append(' ').append(m.obj).append(' ').append(m.getTarget());
        final List<Boolean> again = Collections.synchronizedList(new ArrayList<>());
        h.post(() -> again.add(thrown(() -> { Looper.prepare(); return "two"; }).equals("RuntimeException: Only one Looper may be created per thread")));
        // A pipe watched on the loop: told when there is something to read, once more when the other end is closed, and no more then.
        final ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        final LinkedBlockingQueue<Integer> events = new LinkedBlockingQueue<>();
        t.getLooper().getQueue().addOnFileDescriptorEventListener(pipe[0].getFileDescriptor(), MessageQueue.OnFileDescriptorEventListener.EVENT_INPUT, (fd, what) -> {
            events.add(what);
            if ((what & MessageQueue.OnFileDescriptorEventListener.EVENT_ERROR) != 0) return 0;
            try { new java.io.FileInputStream(fd).read(new byte[8]); } catch (java.io.IOException e) { }
            return MessageQueue.OnFileDescriptorEventListener.EVENT_INPUT;
        });
        final Integer quiet = events.poll(300, TimeUnit.MILLISECONDS);
        final java.io.OutputStream out = new java.io.FileOutputStream(pipe[1].getFileDescriptor());
        out.write(7);
        final Integer first = events.poll(10, TimeUnit.SECONDS), none = events.poll(300, TimeUnit.MILLISECONDS);
        pipe[1].close();
        final Integer closed = events.poll(10, TimeUnit.SECONDS);
        said.append("; pipe ").append(quiet).append(' ').append(first).append(' ').append(none).append(' ').append(closed != null && (closed & MessageQueue.OnFileDescriptorEventListener.EVENT_ERROR) != 0);
        pipe[0].close();
        final CountDownLatch last = new CountDownLatch(1);
        h.post(last::countDown);
        last.await(10, TimeUnit.SECONDS);
        said.append("; prepared twice ").append(again);
        t.quit();
        t.join(10000);
        said.append("; dead ").append(h.sendEmptyMessage(1));
        said.append("; ").append(thrown(() -> { Looper.getMainLooper().quit(); return "quit"; }));
        // No stack trace is kept for a file that is opened (CloseGuard, as Android's own start leaves it).
        said.append("; guard ").append(Class.forName("dalvik.system.CloseGuard").getMethod("isEnabled").invoke(null));
        return said.toString();
    }

    private static String content(java.io.File f) throws java.io.IOException {
        final byte[] b = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { return in.read(b) < 0 ? "" : new String(b, 0, b.length, "UTF-8"); }
    }
    private static void written(java.io.File f, String text) throws java.io.IOException { try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) { out.write(text.getBytes("UTF-8")); } }

    /** Files copied by the platform's own method, descriptors opened as asked for, and who hears that one is closed. */
    static String descriptors(Activity a) throws Exception {
        final StringBuilder said = new StringBuilder();
        final java.io.File dir = new java.io.File(a.getFilesDir(), "descriptors"), from = new java.io.File(dir, "from"), to = new java.io.File(dir, "to");
        dir.mkdirs();
        to.delete();
        final StringBuilder big = new StringBuilder();
        while (big.length() < 1300000) big.append("one line of the file ").append(big.length()).append('\n');
        written(from, big.toString());
        // FileUtils.copy: streams, and descriptors with a listener and one who calls it off.
        try (java.io.FileInputStream in = new java.io.FileInputStream(from); java.io.FileOutputStream out = new java.io.FileOutputStream(to)) { said.append(android.os.FileUtils.copy((java.io.InputStream) in, out) == from.length()); }
        said.append(' ').append(content(to).contentEquals(big));
        final List<Long> steps = new ArrayList<>();
        try (java.io.FileInputStream in = new java.io.FileInputStream(from); java.io.FileOutputStream out = new java.io.FileOutputStream(to)) {
            android.os.FileUtils.copy(in.getFD(), out.getFD(), null, Runnable::run, steps::add);
        }
        said.append(' ').append(content(to).contentEquals(big)).append(' ').append(steps.size() >= 3 && steps.get(steps.size() - 1) == from.length());
        final android.os.CancellationSignal off = new android.os.CancellationSignal();
        off.cancel();
        said.append(' ').append(thrown(() -> { try (java.io.FileInputStream in = new java.io.FileInputStream(from); java.io.FileOutputStream out = new java.io.FileOutputStream(to)) { return android.os.FileUtils.copy(in, out, off, null, null); } }).replaceAll(":.*", ""));
        // Opened to be written alone it keeps what is in it; one that is not there is made only when asked for; a folder has a descriptor too.
        written(to, "0123456789");
        try (ParcelFileDescriptor p = ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_WRITE_ONLY)) { new java.io.FileOutputStream(p.getFileDescriptor()).write('x'); }
        said.append("; ").append(content(to));
        try (ParcelFileDescriptor p = ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_APPEND)) { new java.io.FileOutputStream(p.getFileDescriptor()).write('y'); }
        said.append(' ').append(content(to));
        try (ParcelFileDescriptor p = ParcelFileDescriptor.open(to, ParcelFileDescriptor.parseMode("rwt"))) { said.append(' ').append(p.getStatSize()); }
        said.append("; ").append(thrown(() -> ParcelFileDescriptor.open(new java.io.File(dir, "none"), ParcelFileDescriptor.MODE_READ_WRITE)).replaceAll(":.*", "")).append(' ').append(new java.io.File(dir, "none").exists());
        try (ParcelFileDescriptor p = ParcelFileDescriptor.open(dir, ParcelFileDescriptor.MODE_READ_ONLY)) { said.append(' ').append(p.getFd() > 2).append(p.getStatSize()); }
        // A document provider's descriptor: its owner hears that the client is through with it, how, and that it let go of it.
        final HandlerThread t = new HandlerThread("closes");
        t.start();
        final LinkedBlockingQueue<String> closed = new LinkedBlockingQueue<>();
        final ParcelFileDescriptor.OnCloseListener l = e -> closed.add(e == null ? "well" : e.getClass().getSimpleName() + " " + e.getMessage());
        final int all = ParcelFileDescriptor.parseMode("rw");
        ParcelFileDescriptor.open(to, all, new Handler(t.getLooper()), l).close();
        said.append("; ").append(closed.poll(10, TimeUnit.SECONDS));
        ParcelFileDescriptor.open(to, all, new Handler(t.getLooper()), l).closeWithError("disk full");
        said.append(", ").append(closed.poll(10, TimeUnit.SECONDS));
        ParcelFileDescriptor.adoptFd(ParcelFileDescriptor.open(to, all, new Handler(t.getLooper()), l).detachFd()).close();
        said.append(", ").append(closed.poll(10, TimeUnit.SECONDS));
        t.quit();
        final ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
        pipe[1].closeWithError("half of it");
        said.append("; ").append(pipe[0].canDetectErrors()).append(' ').append(thrown(() -> new ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).read()));
        final ParcelFileDescriptor was = ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_READ_ONLY);
        was.close();
        said.append("; ").append(thrown(was::getFd));
        // A bundle knows of the descriptors in it.
        final android.os.Bundle b = new android.os.Bundle(), in = new android.os.Bundle();
        b.putBundle("in", in);
        said.append("; ").append(b.hasFileDescriptors());
        try (ParcelFileDescriptor p = ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_READ_ONLY)) {
            in.putParcelableArray("all", new android.os.Parcelable[] { p });
            said.append(b.hasFileDescriptors());
        }
        to.delete();
        from.delete();
        return said.toString();
    }

    /* How many of the process's descriptors are open on the file. */
    private static int openOn(java.io.File f) {
        int n = 0;
        for (String i : new java.io.File("/proc/self/fd").list()) try { if (android.system.Os.readlink("/proc/self/fd/" + i).endsWith("/" + f.getName())) n++; } catch (android.system.ErrnoException e) { }
        return n;
    }
    /* The same, once they are `so` many: the finalizers' thread closes what nobody read, and on a loaded machine the collections are over before it has. */
    private static int openOn(java.io.File f, int so) throws InterruptedException {
        for (int i = 0; i < 60 && openOn(f) != so; i++) collected();
        return openOn(f);
    }
    private static void collected() throws InterruptedException { for (int i = 0; i < 4; i++) { System.gc(); System.runFinalization(); Thread.sleep(20); } }
    private interface Into { void write(android.os.Parcel p) throws Exception; }
    private interface From { ParcelFileDescriptor read(android.os.Parcel p) throws Exception; }
    private static ParcelFileDescriptor through(Into into, From from) throws Exception {
        final android.os.Parcel p = android.os.Parcel.obtain();
        try { into.write(p); p.setDataPosition(0); return from == null ? null : from.read(p); } finally { p.recycle(); }
    }

    /** A descriptor read out of a parcel is its reader's alone: the collector closes nothing under it, and of those nobody read none stays open. */
    static String descriptorsRead(Activity a) throws Exception {
        final StringBuilder said = new StringBuilder();
        final java.io.File f = new java.io.File(a.getFilesDir(), "read-out-of-a-parcel.txt");
        written(f, "0123456789");
        final List<ParcelFileDescriptor> got = new ArrayList<>();
        final ClassLoader l = Small.class.getClassLoader();
        try (ParcelFileDescriptor d = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) {
            // As the stubs AIDL makes have it, as an object, and bare.
            got.add(through(p -> d.writeToParcel(p, 0), ParcelFileDescriptor.CREATOR::createFromParcel));
            got.add(through(p -> p.writeParcelable(d, 0), p -> p.readParcelable(l)));
            got.add(through(p -> p.writeFileDescriptor(d.getFileDescriptor()), android.os.Parcel::readFileDescriptor));
            // Within objects, one in the other.
            final Bundle b = new Bundle(), in = new Bundle();
            in.putParcelable("asset", new android.content.res.AssetFileDescriptor(d, 0, 10));
            b.putBundle("in", in);
            got.add(through(p -> p.writeBundle(b), p -> { final Bundle r = p.readBundle(l).getBundle("in"); r.setClassLoader(l); return ((android.content.res.AssetFileDescriptor) r.getParcelable("asset")).getParcelFileDescriptor(); }));
            final Intent i = new Intent("x").putExtra("all", new android.os.Parcelable[] { d });
            got.add(through(p -> p.writeParcelable(i, 0), p -> (ParcelFileDescriptor) ((Intent) p.readParcelable(l)).getParcelableArrayExtra("all")[0]));
            // A parcel put behind another's own objects, and gone since.
            got.add(through(p -> {
                final android.os.Parcel q = android.os.Parcel.obtain();
                q.writeInt(7);
                d.writeToParcel(q, 0);
                p.writeBundle(b);
                p.appendFrom(q, 0, q.dataSize());
                q.recycle();
            }, p -> { p.readBundle(l); return p.readInt() == 7 ? ParcelFileDescriptor.CREATOR.createFromParcel(p) : null; }));
            // In a list and a map of the app's own.
            got.add(through(p -> p.writeTypedList(Collections.singletonList(d)), p -> p.createTypedArrayList(ParcelFileDescriptor.CREATOR).get(0)));
            got.add(through(p -> p.writeMap(Collections.singletonMap("d", d)), p -> (ParcelFileDescriptor) p.readHashMap(l).get("d")));
            // Read twice: two of them.
            got.add(through(p -> d.writeToParcel(p, 0), p -> { ParcelFileDescriptor.CREATOR.createFromParcel(p).close(); p.setDataPosition(0); return ParcelFileDescriptor.CREATOR.createFromParcel(p); }));
        }
        collected();
        final byte[] ten = new byte[16];
        final java.util.Set<Integer> numbers = new java.util.HashSet<>();
        for (int i = 0; i < got.size(); i++) {
            String is = "none";
            try {
                numbers.add(got.get(i).getFd());
                android.system.Os.lseek(got.get(i).getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
                is = new String(ten, 0, android.system.Os.read(got.get(i).getFileDescriptor(), ten, 0, 16), "UTF-8");
            } catch (Exception e) { is = e.toString(); }
            if (!"0123456789".equals(is)) said.append(i).append(": ").append(is).append("; ");
        }
        said.append(got.size()).append(' ').append(numbers.size()).append(' ').append(openOn(f, 9));
        for (ParcelFileDescriptor d : got) if (d != null) d.close();
        said.append(' ').append(openOn(f));
        // Nobody read them: gone with the parcel, and with one that was only dropped.
        try (ParcelFileDescriptor d = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) {
            for (int i = 0; i < 10; i++) through(p -> d.writeToParcel(p, 0), null);
            final Thread t = new Thread(() -> { for (int i = 0; i < 10; i++) d.writeToParcel(android.os.Parcel.obtain(), 0); });
            t.start();
            t.join();   // (and nothing of its stack is left to hold the last)
        }
        collected();
        said.append(' ').append(openOn(f, 0));
        f.delete();
        return said.toString();
    }

    /** Clocks, an interrupted sleep, a handler's one messenger, the collector's figures. */
    static String clocks() throws Exception {
        final StringBuilder said = new StringBuilder();
        final long cpu = android.os.SystemClock.currentThreadTimeMillis(), up = android.os.SystemClock.uptimeMillis();
        android.os.SystemClock.sleep(300);
        said.append(android.os.SystemClock.uptimeMillis() - up >= 300).append(' ').append(android.os.SystemClock.currentThreadTimeMillis() - cpu < 150);
        final boolean[] slept = new boolean[2];
        final Thread t = new Thread(() -> {
            final long from = android.os.SystemClock.uptimeMillis();
            android.os.SystemClock.sleep(300);
            slept[0] = android.os.SystemClock.uptimeMillis() - from >= 300;
            slept[1] = Thread.interrupted();
        });
        t.start();
        Thread.sleep(50);
        t.interrupt();
        t.join();
        said.append("; ").append(slept[0]).append(' ').append(slept[1]);
        final Handler h = new Handler(Looper.getMainLooper());
        final android.os.Messenger one = new android.os.Messenger(h), two = new android.os.Messenger(h);
        said.append("; ").append(one.equals(two)).append(' ').append(one.getBinder() == two.getBinder()).append(' ').append(one.equals(new android.os.Messenger(new Handler(Looper.getMainLooper()))));
        said.append("; ").append(Long.parseLong(android.os.Debug.getRuntimeStat("art.gc.gc-count")) >= 0).append(' ').append(android.os.Debug.getRuntimeStats().containsKey("art.gc.gc-time")).append(' ').append(android.os.Debug.threadCpuTimeNanos() > 0);
        return said.toString();
    }

    /** Another package's resource table (the platform's stands for Google Play services' here) cut to two languages: read and kept the first time, viewed in its file from then on, the same byte by byte. */
    static String tables() throws Exception {
        final Class<?> core = Class.forName("megler.Native");
        final java.lang.reflect.Method read = core.getMethod("readApkResourceTable", int.class, String[].class), view = core.getMethod("viewApkResourceTable", int.class, String[].class);
        final String[] languages = { "eo", "en" };
        final byte[] table = (byte[]) read.invoke(null, 1, languages);
        final java.nio.ByteBuffer kept = (java.nio.ByteBuffer) view.invoke(null, 1, languages);
        if (kept == null) return "not kept";
        final byte[] seen = new byte[kept.remaining()];
        final boolean direct = kept.isDirect();
        kept.get(seen);
        return (table.length > 1000000) + " " + direct + " " + java.util.Arrays.equals(table, seen) + " " + view.invoke(null, 1, new String[] { "tlh" }) + " " + view.invoke(null, 99, languages);
    }
    /** Services every phone of Android 12 and later has, of which Megler has no more than their managers, asked by code that does not look for null (by reflection: this app is built against Android 10). */
    static String managers(Activity a) throws Exception {
        final StringBuilder said = new StringBuilder();
        final Class<?> index = Class.forName("android.app.appsearch.AppSearchManager"), of = Class.forName("android.app.appsearch.AppSearchManager$SearchContext");
        final Object which = Class.forName(of.getName() + "$Builder").getMethod("build").invoke(Class.forName(of.getName() + "$Builder").getConstructor(String.class).newInstance("a"));
        final java.util.function.Consumer<Object> told = said::append;
        final java.util.concurrent.Executor here = Runnable::run;
        final Object search = a.getSystemService(index);
        index.getMethod("createSearchSession", of, java.util.concurrent.Executor.class, java.util.function.Consumer.class).invoke(search, which, here, told);
        said.append("; ");
        index.getMethod("createGlobalSearchSession", java.util.concurrent.Executor.class, java.util.function.Consumer.class).invoke(search, here, told);
        final Class<?> toggles = Class.forName("android.hardware.SensorPrivacyManager"), files = Class.forName("android.security.FileIntegrityManager");
        said.append("; ").append(toggles.getMethod("supportsSensorToggle", int.class).invoke(a.getSystemService(toggles), 1));
        said.append(' ').append(files.getMethod("isApkVeritySupported").invoke(a.getSystemService(files)));
        return said.toString();
    }
    /**
     * A FrameLayout whose foreground has a padding of its own: a child is set in by the larger of that and the layout's own, not by both (it is measured by the layout's own alone, as one child is
     * on Android: 94 high); and what an app says of a view to a screen reader, kept.
     */
    static String foreground(Activity a) throws Exception {
        android.widget.FrameLayout f = new android.widget.FrameLayout(a);
        f.setPadding(10, 3, 10, 3);
        f.setForeground(new android.graphics.drawable.ColorDrawable(0) {
            @Override public boolean getPadding(android.graphics.Rect r) { r.set(4, 8, 4, 8); return true; }
        });
        f.setForegroundGravity(android.view.Gravity.CENTER);
        f.setForegroundGravity(android.view.Gravity.FILL);
        android.view.View v = new android.view.View(a);
        f.addView(v, new android.widget.FrameLayout.LayoutParams(-1, -1));
        final int hundred = android.view.View.MeasureSpec.makeMeasureSpec(100, android.view.View.MeasureSpec.EXACTLY);
        f.measure(hundred, hundred);
        f.layout(0, 0, 100, 100);
        StringBuilder said = new StringBuilder().append(v.getLeft()).append(' ').append(v.getTop()).append(' ').append(v.getRight()).append(' ').append(v.getBottom());
        for (String what : new String[] { "AccessibilityHeading", "ScreenReaderFocusable" }) {
            java.lang.reflect.Method is = android.view.View.class.getMethod("is" + what);
            said.append(' ').append(is.invoke(v));
            android.view.View.class.getMethod("set" + what, boolean.class).invoke(v, true);
            said.append(' ').append(is.invoke(v));
        }
        return said.toString();
    }
    /**
     * The earth's magnetic field: how far a compass' north is from the map's, at three places, against the World Magnetic Model's own values for the start of 2020 (its report, table of test values, at sea
     * level). It was 0 everywhere, and an app's compass showed the magnetic north for the true one: by 11 degrees in Moscow, 13 in San Francisco.
     */
    static String magnetic() {
        final StringBuilder bad = new StringBuilder();
        final java.util.GregorianCalendar day = new java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"));
        day.clear();
        day.set(2020, 0, 1);
        for (double[] p : new double[][] { { 80, 0, -1.28, 83.14, 55000.1 }, { 0, 120, 0.16, -15.42, 41104.9 }, { -80, 240, 69.36, -72.20, 55120.6 } }) {
            final android.hardware.GeomagneticField f = new android.hardware.GeomagneticField((float) p[0], (float) p[1], 0, day.getTimeInMillis());
            if (Math.abs(f.getDeclination() - p[2]) > 0.02 || Math.abs(f.getInclination() - p[3]) > 0.02 || Math.abs(f.getFieldStrength() - p[4]) > 5)
                bad.append(p[0]).append(' ').append(p[1]).append(": ").append(f.getDeclination()).append(' ').append(f.getInclination()).append(' ').append(f.getFieldStrength()).append("; ");
        }
        return bad.toString();
    }
    /** One modem and one SIM, by every way to ask; and what this process has in memory: some megabytes, by whichever of Debug's words, and nothing of another's. */
    static String phoneAndMemory(Activity a) throws Exception {
        final android.telephony.TelephonyManager t = (android.telephony.TelephonyManager) a.getSystemService(Activity.TELEPHONY_SERVICE);
        final StringBuilder said = new StringBuilder();
        for (String what : new String[] { "getPhoneCount", "getSimCount", "getActiveModemCount", "getSupportedModemCount", "getMaxNumberOfSimultaneouslyActiveSims", "isMultiSimSupported" })
            said.append(android.telephony.TelephonyManager.class.getMethod(what).invoke(t)).append(' ');
        final android.os.Debug.MemoryInfo m = new android.os.Debug.MemoryInfo();
        final java.lang.reflect.Method of = android.os.Debug.class.getMethod("getMemoryInfo", int.class, android.os.Debug.MemoryInfo.class);
        final long pss = android.os.Debug.getPss();
        said.append(of.invoke(null, android.os.Process.myPid(), m)).append(' ').append(of.invoke(null, 1, new android.os.Debug.MemoryInfo())).append(' ');
        return said.append(pss > 3000 && pss < 4000000).append(' ').append(Math.abs(m.getTotalPss() - pss) < 60000).toString();
    }
    /** What the phone's motor is asked for: the test beside reads "shell: vibrate <ms>" (mg_java_tests.c, vibrations). */
    static String vibration(Activity a) throws Exception {
        final StringBuilder said = new StringBuilder();
        final android.os.Vibrator v = (android.os.Vibrator) a.getSystemService(android.content.Context.VIBRATOR_SERVICE);
        said.append(v.hasVibrator());
        v.vibrate(50);
        Thread.sleep(80);
        v.vibrate(new long[] { 0, 61, 40, 82 }, -1);
        Thread.sleep(400);
        // A call's: until it is answered.
        v.vibrate(android.os.VibrationEffect.createWaveform(new long[] { 20, 33 }, 0));
        Thread.sleep(300);
        v.cancel();
        // One takes the place of another, and what cannot be is refused as Android refuses it, or said in the log alone.
        v.vibrate(new long[] { 0, 4000 }, 0);
        Thread.sleep(300);      // (Its own thread asks for it: on a machine with every core busy, not within 50 ms.)
        v.vibrate(new long[] { 100, 71 }, -1);
        Thread.sleep(300);
        v.vibrate(0);
        said.append("; ").append(thrown(() -> { v.vibrate(new long[] { 1, 2 }, 2); return "vibrates"; }).replaceAll(":.*", ""));
        said.append("; ").append(thrown(() -> android.os.VibrationEffect.createOneShot(10, 0)).replaceAll(":.*", ""));
        said.append(' ').append(thrown(() -> android.os.VibrationEffect.createWaveform(new long[] { 1, 2 }, new int[] { 255 }, -1)).replaceAll(":.*", ""));
        said.append(' ').append(thrown(() -> android.os.VibrationEffect.createOneShot(0, 200)).replaceAll(":.*", ""));
        final java.lang.reflect.Method duration = android.os.VibrationEffect.class.getMethod("getDuration");
        said.append("; ").append(duration.invoke(android.os.VibrationEffect.createWaveform(new long[] { 100, 60 }, -1))).append(' ').append(duration.invoke(android.os.VibrationEffect.createWaveform(new long[] { 1, 6 }, 1)))
            .append(' ').append(duration.invoke(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_DOUBLE_CLICK)));
        // And a view's: a long press, unless the view has none.
        final android.view.View view = new android.view.View(a);
        said.append("; ").append(view.isHapticFeedbackEnabled()).append(' ').append(view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS));
        view.setHapticFeedbackEnabled(false);
        said.append(' ').append(view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS));
        // As strongly as asked, where the phone can.
        said.append("; ").append(v.hasAmplitudeControl());
        Thread.sleep(60);
        v.vibrate(android.os.VibrationEffect.createWaveform(new long[] { 41, 42, 43 }, new int[] { 100, 0, 255 }, -1));
        Thread.sleep(300);
        // (A click at half its strength: Android 11's, which the SDK this is made with has not.)
        final Object half = android.os.VibrationEffect.class.getMethod("startComposition").invoke(null);
        half.getClass().getMethod("addPrimitive", int.class, float.class).invoke(half, 1, 0.5f);
        v.vibrate((android.os.VibrationEffect) half.getClass().getMethod("compose").invoke(half));
        Thread.sleep(100);
        return said.toString();
    }
}
