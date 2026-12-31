// Megler: an Intent as bytes another app can read -- another Windows process, with classes of its own.
//
// Why not a Parcel's. Megler's Parcel (android.os.Parcel, overlaid) keeps what is not a number or a string -- a Bundle, a
// Parcelable, a list -- in a table of this process's objects, and its bytes hold only their places in it: marshalled and read
// in another process, every one of them is null. So an Intent that goes to another app (megler.PhoneApps.start, the file the
// other app reads at megler.AppRunner.startRequested) or comes back from it as a result (megler.AppResults) is written out
// here, value by value: its action, data, type, package, component, flags, categories, identifier, selector, clip data and
// its extras -- strings, numbers, their arrays, Bundles, lists, maps, Uris, Intents, Serializables, and any other Parcelable
// by its class's name, the bytes its writeToParcel gives and the table those bytes point into (each object of it written the
// same way). The reader makes a Parcelable with the CREATOR of its own class of that name, as Android's receiver does.
//
// What cannot go, as on Android or because there is no other process to reach back into: a Binder, a file descriptor, a
// PendingIntent (Megler's is this process's object), and a Parcelable of a class the receiver does not have. Such a value is
// left out, with a line in the log, and the rest of the Intent goes.
//
// Total Commander showed the need: it hands its Wi-Fi plug-in the files to send as an Intent with an action, a type, a
// category and a list of Uris among the extras, of which the plug-in got the activity's class alone.
//
// And a parcel's table of objects is written the same way (objects), for the bytes Parcel.marshall gives: an app keeps them
// in a file, and the app run again reads them back (VK keeps its account's UserId so, and read null for it, and ended).
//
// And for a live channel to another app's process (megler.Ipc: Google Play services in a process of their own), a Binder
// can go, as Binder's driver carries one: the channel writes it as a number of its own and the other side makes a proxy of
// it, or finds its own object again (Live, objects(table, live), objects(bytes, ..., live)). Without a channel it is left out.
// A PendingIntent goes so too: what it is, and a binder its sends go through to where it was made. And a file descriptor, as
// a descriptor of the other side's own (megler.IpcFd), by itself, in a ParcelFileDescriptor or in an AssetFileDescriptor. And
// an object of the framework's that writes nothing but itself (megler.Parcels.kept), by the fields it holds (megler.Fields); a
// picture, as its pixels; and a set or a map as the class it is of. These the other side of a channel reads alone: what is
// kept in a file for another app may be read by one that an older Megler runs.
package megler;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.BaseBundle;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PersistableBundle;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public final class Flat {
    private Flat() {}
    private static final String TAG = "Megler";
    private static final int MAGIC = 0x4D674946, VERSION = 1;
    /* How deep values may hold values: an Intent's extras are a few levels; a structure that holds itself ends here. */
    private static final int DEPTH = 24;
    private static final int NULL = 0, STRING = 1, INT = 2, LONG = 3, BOOLEAN = 4, DOUBLE = 5, FLOAT = 6, SHORT = 7, BYTE = 8, CHAR = 9,
        BYTES = 10, INTS = 11, LONGS = 12, BOOLEANS = 13, DOUBLES = 14, FLOATS = 15, SHORTS = 16, CHARS = 17, STRINGS = 18, TEXTS = 19,
        BUNDLE = 20, PERSISTABLE = 21, INTENT = 22, COMPONENT = 23, URI = 24, LIST = 25, MAP = 26, PARCELABLES = 27, OBJECTS = 28,
        SPARSE = 29, SERIALIZABLE = 30, PARCELABLE = 31,
        /* Over a live channel alone, whose sides say what they can read (megler.Ipc.LEVEL): these are of 1. */
        BINDER = 32, PENDING = 33, DESCRIPTOR = 34, ASSET = 35, FIELDS = 36, AGAIN = 37, SET = 38, MAPPING = 39, PICTURE = 40;
    /* Read: a value the receiver cannot have (a Parcelable of a class it lacks): left out of what held it. */
    private static final Object DROPPED = new Object();
    /*
     * Written for a parcel's table (objects): a value that cannot go is null there, as every one was before, and said once
     * for its class (UNWRITTEN, the first 64 classes) -- an app marshalls its saved state, a Binder in it, again and again.
     */
    private static final ThreadLocal<Boolean> QUIET = new ThreadLocal<>();
    /* What is being read, for the log: an intent another app sent (intent(byte[], ...)), or a parcel's table that another
       process or run marshalled (objects(byte[], ...)). */
    private static final ThreadLocal<String> FROM = new ThreadLocal<>();
    private static String from() { String f = FROM.get(); return f != null ? f : "an intent from another app"; }
    private static final java.util.Set<String> UNWRITTEN = new java.util.HashSet<>();
    private static void unwritten(Object v, String why) {
        String cls = v == null ? "null" : v.getClass().getName();
        synchronized (UNWRITTEN) {
            if (UNWRITTEN.size() >= 64 || !UNWRITTEN.add(cls)) return;
        }
        Log.w(TAG, "parcel: a " + cls + " in marshalled bytes is this process's alone (" + why + "): read in another process or run, it is null");
    }
    /*
     * What an intent for a screen of Google Play services' holds, read from their process in an app's: the screen runs in the
     * app (megler.MicroG.activity), and its classes make what is theirs in the intent. The app has none of them, or another
     * under the same short name; and their class loader is made as the first of their screens starts, not for an intent that may
     * never be sent (their classes take 119 MB of the app's addresses). So an object that is not of the platform's classes stays
     * as it came, Unread, until the screen's class loader makes it (megler.Processes.forLoader, Parcel.readParcelable).
     */
    private static final ClassLoader LATER = new ClassLoader(Flat.class.getClassLoader()) { };
    /**
     * For what Google Play services' own code in an app's process is given (megler.Ipc.Speaker): the platform's classes, and
     * theirs (MicroG.gmsLoader), whose loader is made only as one of them is met -- the account manager is answered so too,
     * with plain values as a rule. A name for this class alone, no loader to look anything up with.
     */
    static final ClassLoader THEIRS = new ClassLoader(Flat.class.getClassLoader()) { };
    private static Class<?> named(String cls, boolean init, ClassLoader l) throws ClassNotFoundException {
        if (l != THEIRS) return Class.forName(cls, init, l);
        Class<?> k = platforms(cls);
        if (k != null) return k;
        ClassLoader theirs = MicroG.gmsLoader();
        if (theirs == null) throw new ClassNotFoundException(cls);
        return Class.forName(cls, init, theirs);
    }
    public static final class Unread implements Parcelable {
        private final String cls;       /* null: a Serializable, whose bytes these are */
        private final byte[] bytes;
        private final Object[] table;
        private final Live live;        /* the channel it came by */
        private Unread(String cls, byte[] bytes, Object[] table, Live live) { this.cls = cls; this.bytes = bytes; this.table = table; this.live = live; }
        /** The object, made by `l`'s class of its name; null where it has none, or it cannot be read. */
        public Object by(ClassLoader l) {
            if (l == null || l == LATER) return null;
            if (cls == null) { Object o = serializable(bytes, l); return o == DROPPED ? null : o; }
            java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made = new java.util.IdentityHashMap<>(0);
            Object o = create(cls, bytes, table(made), l, live, made);
            return o == DROPPED ? null : o;
        }
        /* The table for one who makes the object: the descriptors in it duplicated, since another may make it as well. `made`: what closes those nobody reads. */
        private Object[] table(java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made) {
            Object[] t = table;
            for (int k = 0; k < table.length; k++) {
                if (!(table[k] instanceof android.os.ParcelFileDescriptor)) continue;
                if (t == table) t = table.clone();
                t[k] = null;
                try {
                    android.os.ParcelFileDescriptor d = ((android.os.ParcelFileDescriptor) table[k]).dup();
                    t[k] = d;
                    made.put(d, new ArrayList<>(java.util.Collections.singletonList(d)));
                } catch (IOException e) {
                    Log.w(TAG, from() + ": a descriptor of its " + cls + " is gone (" + e + ")");
                }
            }
            return t;
        }
        /** The same by the class whose CREATOR that is. */
        public Object by(Parcelable.Creator<?> c) {
            if (cls == null) return null;
            Parcel p = Parcel.obtain();
            try {
                java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made = new java.util.IdentityHashMap<>(0);
                p.meglerAgain().meglerRestore(bytes, table(made), made, live);
                return c.createFromParcel(p);
            } finally {
                p.recycle();
            }
        }
        @Override public int describeContents() { return 0; }
        @Override public void writeToParcel(Parcel out, int flags) { Parcels.write(out, this); }   // (itself, as what holds it is in a parcel of this process's)
        public static final Creator<Unread> CREATOR = Parcels.kept(Unread.class);
        @Override public String toString() { return "Unread{" + (cls == null ? "a Serializable" : cls) + "}"; }
    }
    /** The platform's class of that name, or null. (Its loader finds the app's classes too: what it finds is asked whose it is.) */
    static Class<?> platforms(String cls) {
        try {
            Class<?> k = Class.forName(cls, false, Flat.class.getClassLoader());
            return Fields.boot(k) ? k : null;
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    /* Written: a value that cannot go to another process. */
    static final class NotFlat extends Exception {
        NotFlat(String why) { super(why, null, false, false); }
    }

    /*
     * What one intent, or one parcel's table, is written or read with. The live channel it goes by, or null: bytes that an app
     * marshals while a value of its is written for a channel are not read by the channel's other side as it reads them, so
     * they begin without one. And the objects that went by their fields (FIELDS), in the order they were begun, with the classes
     * they are of: one that comes again, or holds itself, goes as its number (AGAIN), and a class's name and its fields' are said
     * once. What is thrown away again, since something in it cannot go, is not counted (back). The reader numbers what it reads
     * the same way.
     */
    private static final class Now {
        final Live live;
        /* The descriptors made as a table of a live channel's is read: whoever holds the value closes those nobody took. */
        final ArrayList<android.os.ParcelFileDescriptor> made;
        /* (within an object that goes by its fields) */
        boolean inside;
        final ArrayList<Object> objects = new ArrayList<>(0);
        final ArrayList<Fields> classes = new ArrayList<>(0);
        private java.util.IdentityHashMap<Object, Integer> numbers;
        private static final int MOST = 20000;
        Now(Live live, ArrayList<android.os.ParcelFileDescriptor> made) { this.live = live; this.made = made; }
        int number(Object v) { Integer n = numbers == null ? null : numbers.get(v); return n == null ? -1 : n; }
        void add(Object v) throws NotFlat {
            if (objects.size() >= MOST) throw new NotFlat("more than " + MOST + " objects hang together in it");
            if (numbers == null) numbers = new java.util.IdentityHashMap<>();
            numbers.put(v, objects.size());
            objects.add(v);
        }
        void back(int objects, int classes) {
            while (this.objects.size() > objects) numbers.remove(this.objects.remove(this.objects.size() - 1));
            while (this.classes.size() > classes) this.classes.remove(this.classes.size() - 1);
        }
    }
    private static final ThreadLocal<Now> NOW = new ThreadLocal<>();
    private static Live live() { Now n = NOW.get(); return n == null ? null : n.live; }
    /* A new one for what is written or read from here on; `ended` with what this gave puts the outer one back. */
    private static Now begun(Live live, ArrayList<android.os.ParcelFileDescriptor> made) { Now outer = NOW.get(); NOW.set(new Now(live, made)); return outer; }
    /* An intent within what is written or read, whose bytes the other side may leave unread: by the same channel, its objects its own. */
    private static Now within() { Now outer = NOW.get(); return outer == null ? begun(null, null) : begun(outer.live, outer.made); }
    private static void ended(Now outer) { if (outer == null) NOW.remove(); else NOW.set(outer); }

    /* The value into `one` alone, so that one that cannot go leaves nothing behind it. */
    private static void apart(ByteArrayOutputStream one, Object v, int depth) throws IOException, NotFlat {
        Now s = NOW.get();
        int objects = s.objects.size(), classes = s.classes.size();
        one.reset();
        try {
            writeValue(new DataOutputStream(one), v, depth);
        } catch (NotFlat | RuntimeException e) {
            s.back(objects, classes);
            throw e;
        }
    }

    /** The Intent as bytes; never null. */
    public static byte[] intent(Intent i) {
        Now outer = within();
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            writeIntent(out, i, 0);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);   // (a stream in memory does not fail)
        } finally { ended(outer); }
    }

    /** The Intent those bytes are, its Parcelables made by `l`'s classes; null for bytes that are not an Intent's. */
    public static Intent intent(byte[] bytes, ClassLoader l) {
        if (bytes == null) return null;
        Now outer = within();
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return null;
            return readIntent(in, l != null ? l : Flat.class.getClassLoader(), 0);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "an intent from another app cannot be read: " + e);
            return null;
        } finally { ended(outer); }
    }

    // ---- an activity's saved state and its intent, for the app run again (megler.KeptTask)

    /** The state as bytes; what of it cannot go (a Binder) is left out, and said once for its class. Never null. */
    static byte[] state(Bundle b) { return kept(new Intent().putExtra("state", b)); }
    /** The same of an activity's intent. */
    static byte[] kept(Intent i) {
        final Boolean was = QUIET.get();
        QUIET.set(Boolean.TRUE);
        try { return intent(i); }
        finally { if (was == null) QUIET.remove(); else QUIET.set(was); }
    }
    /** The state those bytes are, its objects made by `l`'s classes; null for bytes that are none. */
    static Bundle state(byte[] bytes, ClassLoader l) {
        final String was = FROM.get();
        FROM.set("a page's saved state");
        try {
            final Intent i = intent(bytes, l);
            return i == null ? null : i.getBundleExtra("state");
        } finally { if (was == null) FROM.remove(); else FROM.set(was); }
    }

    // ---- a parcel's table of objects, for the bytes Parcel.marshall gives

    private static final int TABLE = 0x4D675442;

    /**
     * The objects of a parcel's table as bytes another process -- or this app run again, reading a file -- makes them from:
     * each written apart, as an Intent's values are, and one that cannot go (a Binder, a descriptor, this process's
     * PendingIntent, a class nothing writes out) as null, which every one of them was there before. Never null.
     */
    public static byte[] objects(Object[] table) { return objects(table, null); }

    /** A parcel's table for a live channel: as objects(Object[]), its Binders through `live`. */
    public static byte[] objects(Object[] table, Live live) {
        boolean outer = QUIET.get() == null;
        if (outer) QUIET.set(Boolean.TRUE);
        Now now = begun(live, null);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + 32 * table.length);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(TABLE);
            out.writeInt(VERSION);
            out.writeInt(table.length);
            ByteArrayOutputStream one = new ByteArrayOutputStream(64);
            for (Object o : table) {
                try {
                    apart(one, o, 0);
                    one.writeTo(out);
                } catch (NotFlat | RuntimeException e) {
                    unwritten(o, e instanceof NotFlat ? e.getMessage() : e.toString());
                    out.writeByte(NULL);
                }
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);   // (a stream in memory does not fail)
        } finally {
            ended(now);
            if (outer) QUIET.remove();
        }
    }

    /**
     * The objects those bytes (objects(Object[])'s) are, made by `l`'s classes; null for one of a class it lacks, and null for
     * bytes that are not a table's.
     */
    public static Object[] objects(byte[] b, int off, int len, ClassLoader l) { return objects(b, off, len, l, null, null, null); }
    private static Object[] objects(byte[] b, int off, int len, ClassLoader l, Live live, ArrayList<android.os.ParcelFileDescriptor> all,
                                    java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made) {
        String outer = FROM.get();
        FROM.set("a value from another process or run");
        Now now = begun(live, all);
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b, off, len));
            if (in.readInt() != TABLE || in.readInt() != VERSION) return null;
            Object[] table = new Object[count(in)];
            ClassLoader loader = l != null ? l : Flat.class.getClassLoader();
            for (int k = 0; k < table.length; k++) {
                int before = all == null ? 0 : all.size();
                Object x = readValue(in, loader, 0);
                table[k] = x == DROPPED ? null : x;
                if (made != null && all != null && all.size() > before && table[k] != null) made.put(table[k], new ArrayList<>(all.subList(before, all.size())));
            }
            return table;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "parcel: the objects of bytes marshalled by another run cannot be read: " + e);
            return null;
        } finally {
            ended(now);
            if (outer == null) FROM.remove(); else FROM.set(outer);
        }
    }

    /** A live channel to another process (megler.Ipc), through which a Binder goes as a number of the channel's. */
    public interface Live {
        /** The binder written for the other side, or an IOException where it cannot go. */
        void writeBinder(DataOutputStream out, android.os.IBinder b) throws IOException;
        android.os.IBinder readBinder(DataInputStream in) throws IOException;
        /** A PendingIntent of either side's: what it is, and the binder its sends go through. */
        void writePending(DataOutputStream out, android.app.PendingIntent p) throws IOException;
        android.app.PendingIntent readPending(DataInputStream in) throws IOException;
        /** A descriptor, or the `count` bytes of its file from `from` on (0 and -1: all of it): where that part begins in what the other side gets. */
        long writeDescriptor(DataOutputStream out, java.io.FileDescriptor fd, long from, long count) throws IOException;
        /** One of this process's own, or null where it cannot be made here. */
        java.io.FileDescriptor readDescriptor(DataInputStream in) throws IOException;
        /** The uid and pid a process there says a package has, as this process has them (Peers.here). */
        int[] here(String pkg, int uid, int pid);
    }

    /**
     * A table from a live channel: as objects(byte[], ...), its Binders through `live`; `made` gets the descriptors made for each
     * of its objects (Parcel.meglerRestore).
     */
    public static Object[] objects(byte[] b, int off, int len, ClassLoader l, Live live,
                                   java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made) {
        ArrayList<android.os.ParcelFileDescriptor> all = new ArrayList<>();
        Object[] table = objects(b, off, len, l, live, all, made);
        // (None of a table that could not be read to its end is anybody's.)
        if (table == null) for (android.os.ParcelFileDescriptor d : all) { try { d.close(); } catch (IOException e) { } }
        return table;
    }

    // ---- an Intent

    private static void writeIntent(DataOutputStream out, Intent i, int depth) throws IOException {
        str(out, i.getAction());
        str(out, i.getData() == null ? null : i.getData().toString());
        str(out, i.getType());
        str(out, i.getPackage());
        str(out, i.getComponent() == null ? null : i.getComponent().flattenToString());
        out.writeInt(i.getFlags());
        java.util.Set<String> categories = i.getCategories();
        out.writeInt(categories == null ? 0 : categories.size());
        if (categories != null) for (String c : categories) str(out, c);
        str(out, i.getIdentifier());
        Intent selector = depth < DEPTH ? i.getSelector() : null;
        out.writeBoolean(selector != null);
        if (selector != null) writeIntent(out, selector, depth + 1);
        ClipData clip = depth < DEPTH ? i.getClipData() : null;
        out.writeBoolean(clip != null);
        if (clip != null) writeClip(out, clip, depth + 1);
        Bundle extras = i.getExtras();
        out.writeBoolean(extras != null);
        if (extras != null) writeBundle(out, extras, depth + 1);
    }

    private static Intent readIntent(DataInputStream in, ClassLoader l, int depth) throws IOException {
        Intent i = new Intent();
        i.setAction(str(in));
        String data = str(in), type = str(in);
        if (data != null || type != null) i.setDataAndType(data == null ? null : Uri.parse(data), type);
        i.setPackage(str(in));
        String component = str(in);
        if (component != null) i.setComponent(ComponentName.unflattenFromString(component));
        // (Read by Google Play services' own code there, or by the account manager, which starts it, it is their classes' at once.)
        if (live() != null && l != THEIRS && MicroG.runsHere(i)) l = LATER;
        i.setFlags(in.readInt());
        for (int n = count(in); n > 0; n--) i.addCategory(str(in));
        String identifier = str(in);
        if (identifier != null) i.setIdentifier(identifier);
        if (in.readBoolean()) i.setSelector(readIntent(in, l, depth + 1));
        if (in.readBoolean()) i.setClipData(readClip(in, l, depth + 1));
        if (in.readBoolean()) {
            Bundle extras = new Bundle();
            readBundle(in, extras, l, depth + 1);
            i.replaceExtras(extras);
        }
        return i;
    }

    /* Clip data: its label and types, and each item's text, HTML, Uri and Intent. */
    private static void writeClip(DataOutputStream out, ClipData clip, int depth) throws IOException {
        ClipDescription d = clip.getDescription();
        str(out, d == null || d.getLabel() == null ? null : d.getLabel().toString());
        int types = d == null ? 0 : d.getMimeTypeCount();
        out.writeInt(types);
        for (int k = 0; k < types; k++) str(out, d.getMimeType(k));
        out.writeInt(clip.getItemCount());
        for (int k = 0; k < clip.getItemCount(); k++) {
            ClipData.Item item = clip.getItemAt(k);
            str(out, item.getText() == null ? null : item.getText().toString());
            str(out, item.getHtmlText());
            str(out, item.getUri() == null ? null : item.getUri().toString());
            Intent intent = depth < DEPTH ? item.getIntent() : null;
            out.writeBoolean(intent != null);
            if (intent != null) writeIntent(out, intent, depth + 1);
        }
    }

    private static ClipData readClip(DataInputStream in, ClassLoader l, int depth) throws IOException {
        String label = str(in);
        String[] types = new String[count(in)];
        for (int k = 0; k < types.length; k++) types[k] = str(in);
        ClipData clip = null;
        for (int n = count(in); n > 0; n--) {
            String text = str(in), html = str(in), uri = str(in);
            Intent intent = in.readBoolean() ? readIntent(in, l, depth + 1) : null;
            ClipData.Item item = new ClipData.Item(text, html, intent, uri == null ? null : Uri.parse(uri));
            if (clip == null) clip = new ClipData(label, types, item); else clip.addItem(item);
        }
        return clip;
    }

    // ---- a bundle: each value written apart, so that one that cannot go leaves the others whole

    private static void writeBundle(DataOutputStream out, BaseBundle b, int depth) throws IOException {
        // (Values that always go -- strings, numbers and their arrays -- straight into the body; the others each apart first.)
        ByteArrayOutputStream body = new ByteArrayOutputStream(256);
        DataOutputStream to = new DataOutputStream(body);
        ByteArrayOutputStream one = null;
        int n = 0;
        for (String key : new ArrayList<>(b.keySet())) {
            Object v = b.get(key);
            if (plain(v)) {
                str(to, key);
                try {
                    writeValue(to, v, depth);
                } catch (NotFlat e) {
                    throw new IllegalStateException(e);   // (a plain value always goes)
                }
                n++;
                continue;
            }
            if (one == null) one = new ByteArrayOutputStream(64);
            try {
                apart(one, v, depth);
            } catch (NotFlat e) {
                if (QUIET.get() == null) Log.w(TAG, "an intent for another app: its extra " + key + " (" + v.getClass().getName() + ") stays here: " + e.getMessage());
                else unwritten(v, e.getMessage());
                continue;
            }
            str(to, key);
            one.writeTo(to);
            n++;
        }
        out.writeInt(n);
        body.writeTo(out);
    }

    /* A value writeValue always writes: nothing in it can be one that cannot go. */
    private static boolean plain(Object v) {
        return v == null || v instanceof String || v instanceof Integer || v instanceof Long || v instanceof Boolean || v instanceof Double
            || v instanceof Float || v instanceof Short || v instanceof Byte || v instanceof Character || v instanceof byte[] || v instanceof int[]
            || v instanceof long[] || v instanceof boolean[] || v instanceof double[] || v instanceof float[] || v instanceof short[]
            || v instanceof char[] || v instanceof String[];
    }

    private static void readBundle(DataInputStream in, BaseBundle b, ClassLoader l, int depth) throws IOException {
        for (int n = count(in); n > 0; n--) {
            String key = str(in);
            Object v = readValue(in, l, depth);
            if (v != DROPPED) b.putObject(key, v);
        }
    }

    // ---- a value

    private static void writeValue(DataOutputStream out, Object v, int depth) throws IOException, NotFlat {
        if (depth > DEPTH) throw new NotFlat("it is nested too deep");
        if (v == null) { out.writeByte(NULL); return; }
        if (v instanceof String) { out.writeByte(STRING); str(out, (String) v); }
        else if (v instanceof Integer) { out.writeByte(INT); out.writeInt((Integer) v); }
        else if (v instanceof Long) { out.writeByte(LONG); out.writeLong((Long) v); }
        else if (v instanceof Boolean) { out.writeByte(BOOLEAN); out.writeBoolean((Boolean) v); }
        else if (v instanceof Double) { out.writeByte(DOUBLE); out.writeDouble((Double) v); }
        else if (v instanceof Float) { out.writeByte(FLOAT); out.writeFloat((Float) v); }
        else if (v instanceof Short) { out.writeByte(SHORT); out.writeShort((Short) v); }
        else if (v instanceof Byte) { out.writeByte(BYTE); out.writeByte((Byte) v); }
        else if (v instanceof Character) { out.writeByte(CHAR); out.writeChar((Character) v); }
        else if (v instanceof byte[]) { byte[] a = (byte[]) v; out.writeByte(BYTES); out.writeInt(a.length); out.write(a); }
        else if (v instanceof int[]) { int[] a = (int[]) v; out.writeByte(INTS); out.writeInt(a.length); for (int x : a) out.writeInt(x); }
        else if (v instanceof long[]) { long[] a = (long[]) v; out.writeByte(LONGS); out.writeInt(a.length); for (long x : a) out.writeLong(x); }
        else if (v instanceof boolean[]) { boolean[] a = (boolean[]) v; out.writeByte(BOOLEANS); out.writeInt(a.length); for (boolean x : a) out.writeBoolean(x); }
        else if (v instanceof double[]) { double[] a = (double[]) v; out.writeByte(DOUBLES); out.writeInt(a.length); for (double x : a) out.writeDouble(x); }
        else if (v instanceof float[]) { float[] a = (float[]) v; out.writeByte(FLOATS); out.writeInt(a.length); for (float x : a) out.writeFloat(x); }
        else if (v instanceof short[]) { short[] a = (short[]) v; out.writeByte(SHORTS); out.writeInt(a.length); for (short x : a) out.writeShort(x); }
        else if (v instanceof char[]) { char[] a = (char[]) v; out.writeByte(CHARS); out.writeInt(a.length); for (char x : a) out.writeChar(x); }
        else if (v instanceof String[]) { String[] a = (String[]) v; out.writeByte(STRINGS); out.writeInt(a.length); for (String x : a) str(out, x); }
        else if (v instanceof CharSequence[]) {
            CharSequence[] a = (CharSequence[]) v;
            out.writeByte(TEXTS); out.writeInt(a.length);
            for (CharSequence x : a) str(out, x == null ? null : x.toString());
        }
        // (text with spans goes as its characters)
        else if (v instanceof CharSequence) { out.writeByte(STRING); str(out, v.toString()); }
        else if (v instanceof Bundle) { out.writeByte(BUNDLE); writeBundle(out, (Bundle) v, depth + 1); }
        else if (v instanceof Unread) {
            Unread u = (Unread) v;
            if (u.cls == null) { out.writeByte(SERIALIZABLE); out.writeInt(u.bytes.length); out.write(u.bytes); return; }
            out.writeByte(PARCELABLE);
            str(out, u.cls);
            out.writeInt(u.bytes.length); out.write(u.bytes);
            out.writeInt(u.table.length);
            for (Object o : u.table) writeValue(out, o, depth + 1);
        }
        else if (v instanceof PersistableBundle) { out.writeByte(PERSISTABLE); writeBundle(out, (PersistableBundle) v, depth + 1); }
        else if (v instanceof Intent) { out.writeByte(INTENT); writeIntent(out, (Intent) v, depth + 1); }
        else if (v instanceof ComponentName) { out.writeByte(COMPONENT); str(out, ((ComponentName) v).flattenToString()); }
        else if (v instanceof Uri) { out.writeByte(URI); str(out, v.toString()); }
        else if (v instanceof java.util.List) {
            java.util.List<?> a = (java.util.List<?>) v;
            out.writeByte(LIST); out.writeInt(a.size());
            for (Object x : a) writeValue(out, x, depth + 1);
        }
        else if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            if (live() == null || v.getClass() == HashMap.class || !Fields.boot(v.getClass())) out.writeByte(MAP);
            else { out.writeByte(MAPPING); str(out, v.getClass().getName()); }
            out.writeInt(m.size());
            for (Map.Entry<?, ?> e : m.entrySet()) { writeValue(out, e.getKey(), depth + 1); writeValue(out, e.getValue(), depth + 1); }
        }
        else if (v instanceof Object[] && (v instanceof Parcelable[] || v.getClass() == Object[].class)) {
            Object[] a = (Object[]) v;
            out.writeByte(v instanceof Parcelable[] ? PARCELABLES : OBJECTS); out.writeInt(a.length);
            for (Object x : a) writeValue(out, x, depth + 1);
        }
        else if (v instanceof java.util.Set && live() != null && Fields.boot(v.getClass())) {
            Object[] a = ((java.util.Set<?>) v).toArray();
            out.writeByte(SET); str(out, v.getClass().getName()); out.writeInt(a.length);
            for (Object x : a) writeValue(out, x, depth + 1);
        }
        else if (v instanceof android.graphics.Bitmap) writePicture(out, (android.graphics.Bitmap) v);
        else if (v instanceof android.util.SparseArray) {
            android.util.SparseArray<?> a = (android.util.SparseArray<?>) v;
            out.writeByte(SPARSE); out.writeInt(a.size());
            for (int k = 0; k < a.size(); k++) { out.writeInt(a.keyAt(k)); writeValue(out, a.valueAt(k), depth + 1); }
        }
        else if (v instanceof android.os.IBinder || v instanceof android.os.IInterface) {
            Live live = live();
            if (live == null) throw new NotFlat("a Binder reaches no other app's process");
            android.os.IBinder b = v instanceof android.os.IBinder ? (android.os.IBinder) v : ((android.os.IInterface) v).asBinder();
            ByteArrayOutputStream one = new ByteArrayOutputStream(16);
            try {
                live.writeBinder(new DataOutputStream(one), b);
            } catch (IOException e) {
                throw new NotFlat(e.getMessage());
            }
            out.writeByte(BINDER);
            one.writeTo(out);
        }
        else if (v instanceof java.io.FileDescriptor || v instanceof android.os.ParcelFileDescriptor || (v instanceof android.content.res.AssetFileDescriptor && live() != null)) {
            Live live = live();
            if (live == null) throw new NotFlat("a file descriptor reaches no other app's process");
            android.content.res.AssetFileDescriptor asset = v instanceof android.content.res.AssetFileDescriptor ? (android.content.res.AssetFileDescriptor) v : null;
            java.io.FileDescriptor fd = asset != null ? asset.getFileDescriptor()
                : v instanceof java.io.FileDescriptor ? (java.io.FileDescriptor) v : ((android.os.ParcelFileDescriptor) v).getFileDescriptor();
            if (fd == null) throw new NotFlat("it has no descriptor");
            ByteArrayOutputStream one = new ByteArrayOutputStream(128);
            long start;
            try {
                start = live.writeDescriptor(new DataOutputStream(one), fd, asset != null ? asset.getStartOffset() : 0, asset != null ? asset.getDeclaredLength() : -1);
            } catch (IOException e) {
                throw new NotFlat(e.getMessage());
            }
            if (asset != null) { out.writeByte(ASSET); out.writeLong(start); out.writeLong(asset.getDeclaredLength()); }
            else { out.writeByte(DESCRIPTOR); out.writeBoolean(v instanceof android.os.ParcelFileDescriptor); }
            one.writeTo(out);
        }
        else if (v instanceof android.app.PendingIntent && live() != null) {
            ByteArrayOutputStream one = new ByteArrayOutputStream(128);
            try {
                live().writePending(new DataOutputStream(one), (android.app.PendingIntent) v);
            } catch (IOException e) {
                throw new NotFlat(e.getMessage());
            }
            out.writeByte(PENDING);
            one.writeTo(out);
        }
        else if (v instanceof Parcelable) writeParcelable(out, (Parcelable) v, depth);
        // (what an object that goes by its fields holds: an array of the framework's own plain objects, or one of them)
        else if (NOW.get().inside && v instanceof Object[] && Fields.boot(v.getClass().getComponentType()) && !java.io.Serializable.class.isAssignableFrom(v.getClass().getComponentType())) {
            Object[] a = (Object[]) v;
            out.writeByte(OBJECTS); out.writeInt(a.length);
            for (Object x : a) writeValue(out, x, depth + 1);
        }
        else if (NOW.get().inside && !(v instanceof java.io.Serializable)) writeFields(out, v, depth);
        else if (v instanceof java.io.Serializable) {
            ByteArrayOutputStream b = new ByteArrayOutputStream(128);
            try (java.io.ObjectOutputStream o = new java.io.ObjectOutputStream(b)) {
                o.writeObject(v);
            } catch (IOException | RuntimeException e) {
                throw new NotFlat("it cannot be serialized (" + e + ")");
            }
            out.writeByte(SERIALIZABLE); out.writeInt(b.size()); b.writeTo(out);
        }
        else throw new NotFlat("nothing writes its class out");
    }

    /* A Parcelable of any class: its class's name, the bytes it writes and the objects those bytes point to. */
    private static void writeParcelable(DataOutputStream out, Parcelable v, int depth) throws IOException, NotFlat {
        Parcel p = Parcel.obtain();
        try {
            byte[] bytes;
            Object[] table;
            try {
                v.writeToParcel(p, 0);
                bytes = p.meglerBytes();
                table = p.meglerObjects();
            } catch (RuntimeException e) {
                throw new NotFlat("it cannot be written (" + e + ")");
            }
            // (Megler's PendingIntent and IntentSender write themselves so, and the classes of megler.Parcels.kept)
            boolean kept = false;
            for (Object o : table) kept |= o == v;
            if (kept && live() == null) throw new NotFlat("it is an object of this process only");
            // (and one of the framework's that writes nothing, or that nothing reads back: a Notification)
            if (kept || (live() != null && Fields.boot(v.getClass()) && ((bytes.length == 0 && table.length == 0) || !Fields.creator(v.getClass())))) {
                writeFields(out, v, depth);
                return;
            }
            out.writeByte(PARCELABLE);
            str(out, v.getClass().getName());
            out.writeInt(bytes.length); out.write(bytes);
            out.writeInt(table.length);
            for (Object o : table) writeValue(out, o, depth + 1);
        } finally {
            p.recycle();
        }
    }

    /* An object of the framework's by the fields it holds (megler.Fields): those of them that cannot go are left out, each said in the log. */
    private static void writeFields(DataOutputStream out, Object v, int depth) throws IOException, NotFlat {
        Now s = NOW.get();
        int had = s.number(v);
        if (had >= 0) { out.writeByte(AGAIN); out.writeInt(had); return; }
        Fields f = Fields.of(v);
        s.add(v);
        out.writeByte(FIELDS);
        int known = s.classes.indexOf(f);
        out.writeInt(known);
        if (known < 0) {
            s.classes.add(f);
            str(out, f.cls.getName());
            out.writeInt(f.names.length);
            for (String n : f.names) str(out, n);
        }
        boolean outer = s.inside;
        s.inside = true;
        try {
            ByteArrayOutputStream one = new ByteArrayOutputStream(64);
            for (int k = 0; k < f.count(); k++) {
                Object x = f.get(k, v);
                if (x == null) continue;
                try {
                    apart(one, x, depth + 1);
                } catch (NotFlat | RuntimeException e) {
                    unwritten(x, "in a " + f.cls.getName() + ": " + (e instanceof NotFlat ? e.getMessage() : e.toString()));
                    continue;
                }
                out.writeShort(k);
                one.writeTo(out);
            }
            out.writeShort(-1);
        } finally {
            s.inside = outer;
        }
    }

    /* A picture: its pixels as Megler keeps every config's (premultiplied RGBA). One the graphics processor alone holds goes as a plain one. */
    private static void writePicture(DataOutputStream out, android.graphics.Bitmap b) throws IOException, NotFlat {
        if (live() == null) throw new NotFlat("a picture's pixels are this process's");
        if (b.isRecycled()) throw new NotFlat("it is recycled");
        if (b.getConfig() == android.graphics.Bitmap.Config.HARDWARE) b = b.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        long n = 4L * b.getWidth() * b.getHeight();
        if (n > 64 << 20) throw new NotFlat("its pixels take " + (n >> 20) + " MB");
        java.nio.ByteBuffer pixels = java.nio.ByteBuffer.allocateDirect((int) n);
        b.meglerCopyRgba(pixels);
        byte[] bytes = new byte[(int) n];
        pixels.get(bytes);
        out.writeByte(PICTURE);
        out.writeInt(b.getWidth()); out.writeInt(b.getHeight()); str(out, b.getConfig().name()); out.writeInt(b.getDensity());
        out.writeByte((b.isMutable() ? 1 : 0) | (b.hasAlpha() ? 2 : 0) | (b.isPremultiplied() ? 4 : 0));
        out.writeInt(bytes.length); out.write(bytes);
    }

    private static android.graphics.Bitmap readPicture(DataInputStream in) throws IOException {
        int w = in.readInt(), h = in.readInt();
        String config = str(in);
        int density = in.readInt(), is = in.readByte();
        byte[] bytes = bytes(in);
        java.nio.ByteBuffer pixels = java.nio.ByteBuffer.allocateDirect(bytes.length);
        pixels.put(bytes).flip();
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.valueOf(config));
        b.setHasAlpha((is & 2) != 0);
        b.setPremultiplied((is & 4) != 0);
        b.meglerSetRgba(pixels);
        b.setDensity(density);
        if ((is & 1) != 0) return b;
        android.graphics.Bitmap kept = b.copy(b.getConfig(), false);
        kept.setDensity(density);
        b.recycle();
        return kept;
    }

    private static Object readValue(DataInputStream in, ClassLoader l, int depth) throws IOException {
        if (depth > DEPTH + 2) throw new IOException("nested too deep");
        int tag = in.readByte();
        switch (tag) {
        case NULL: return null;
        case BINDER: {
            Live live = live();
            if (live == null) throw new IOException("a Binder outside a live channel");
            return live.readBinder(in);
        }
        case PENDING: {
            Live live = live();
            if (live == null) throw new IOException("a PendingIntent outside a live channel");
            return live.readPending(in);
        }
        case DESCRIPTOR: case ASSET: {
            Live live = live();
            if (live == null) throw new IOException("a file descriptor outside a live channel");
            boolean wrapped = tag == ASSET || in.readBoolean();
            long start = tag == ASSET ? in.readLong() : 0, length = tag == ASSET ? in.readLong() : -1;
            java.io.FileDescriptor fd = live.readDescriptor(in);
            if (fd == null) return null;
            // (One by itself, as a ParcelFileDescriptor writes its own: kept until the object it is in is read, Parcel.taken.)
            if (!wrapped && NOW.get().made == null) return fd;
            android.os.ParcelFileDescriptor made = wrapped ? android.os.ParcelFileDescriptor.meglerAdopt(fd) : android.os.ParcelFileDescriptor.meglerKeeper(fd);
            if (NOW.get().made != null) NOW.get().made.add(made);
            return tag == ASSET ? new android.content.res.AssetFileDescriptor(made, start, length) : wrapped ? made : fd;
        }
        case STRING: return str(in);
        case INT: return in.readInt();
        case LONG: return in.readLong();
        case BOOLEAN: return in.readBoolean();
        case DOUBLE: return in.readDouble();
        case FLOAT: return in.readFloat();
        case SHORT: return in.readShort();
        case BYTE: return in.readByte();
        case CHAR: return in.readChar();
        case BYTES: return bytes(in);
        case INTS: { int[] a = new int[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readInt(); return a; }
        case LONGS: { long[] a = new long[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readLong(); return a; }
        case BOOLEANS: { boolean[] a = new boolean[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readBoolean(); return a; }
        case DOUBLES: { double[] a = new double[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readDouble(); return a; }
        case FLOATS: { float[] a = new float[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readFloat(); return a; }
        case SHORTS: { short[] a = new short[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readShort(); return a; }
        case CHARS: { char[] a = new char[count(in)]; for (int k = 0; k < a.length; k++) a[k] = in.readChar(); return a; }
        case STRINGS: { String[] a = new String[count(in)]; for (int k = 0; k < a.length; k++) a[k] = str(in); return a; }
        case TEXTS: { CharSequence[] a = new CharSequence[count(in)]; for (int k = 0; k < a.length; k++) a[k] = str(in); return a; }
        case BUNDLE: { Bundle b = new Bundle(); readBundle(in, b, l, depth + 1); return b; }
        case PERSISTABLE: { PersistableBundle b = new PersistableBundle(); readBundle(in, b, l, depth + 1); return b; }
        case INTENT: return readIntent(in, l, depth + 1);
        case COMPONENT: return ComponentName.unflattenFromString(str(in));
        case URI: return Uri.parse(str(in));
        case LIST: {
            ArrayList<Object> a = new ArrayList<>();
            for (int n = count(in); n > 0; n--) { Object x = readValue(in, l, depth + 1); if (x != DROPPED) a.add(x); }
            return a;
        }
        case MAP: {
            HashMap<Object, Object> m = new HashMap<>();
            for (int n = count(in); n > 0; n--) {
                Object k = readValue(in, l, depth + 1), x = readValue(in, l, depth + 1);
                if (k != DROPPED && x != DROPPED) m.put(k, x);
            }
            return m;
        }
        case SET: case MAPPING: {
            String cls = str(in);
            if (tag == SET) {
                @SuppressWarnings("unchecked") java.util.Set<Object> a = (java.util.Set<Object>) Fields.empty(cls, java.util.Set.class, new java.util.LinkedHashSet<>());
                for (int n = count(in); n > 0; n--) { Object x = readValue(in, l, depth + 1); if (x != DROPPED) a.add(x); }
                return a;
            }
            @SuppressWarnings("unchecked") Map<Object, Object> m = (Map<Object, Object>) Fields.empty(cls, Map.class, new java.util.LinkedHashMap<>());
            for (int n = count(in); n > 0; n--) {
                Object k = readValue(in, l, depth + 1), x = readValue(in, l, depth + 1);
                if (k != DROPPED && x != DROPPED) m.put(k, x);
            }
            return m;
        }
        case PICTURE: return readPicture(in);
        case AGAIN: return NOW.get().objects.get(in.readInt());
        case FIELDS: {
            Now s = NOW.get();
            int known = in.readInt();
            Fields f;
            if (known >= 0) f = s.classes.get(known);
            else {
                String cls = str(in);
                String[] names = new String[count(in)];
                for (int k = 0; k < names.length; k++) names[k] = str(in);
                f = Fields.here(cls, names);
                s.classes.add(f);
                if (f.cls == null) Log.w(TAG, from() + ": there is no " + cls + " here, it is left out");
            }
            Object made = f.make();
            s.objects.add(made != null ? made : DROPPED);
            for (int k; (k = in.readShort()) >= 0; ) {
                Object x = readValue(in, l, depth + 1);
                if (made != null && x != DROPPED) f.set(k, made, x);
            }
            return made != null ? made : DROPPED;
        }
        case PARCELABLES: {
            Parcelable[] a = new Parcelable[count(in)];
            for (int k = 0; k < a.length; k++) { Object x = readValue(in, l, depth + 1); a[k] = x instanceof Parcelable ? (Parcelable) x : null; }
            return a;
        }
        case OBJECTS: {
            Object[] a = new Object[count(in)];
            for (int k = 0; k < a.length; k++) { Object x = readValue(in, l, depth + 1); a[k] = x == DROPPED ? null : x; }
            return a;
        }
        case SPARSE: {
            android.util.SparseArray<Object> a = new android.util.SparseArray<>();
            for (int n = count(in); n > 0; n--) { int k = in.readInt(); Object x = readValue(in, l, depth + 1); if (x != DROPPED) a.put(k, x); }
            return a;
        }
        case SERIALIZABLE: {
            byte[] b = bytes(in);
            return l == LATER ? new Unread(null, b, null, null) : serializable(b, l);
        }
        case PARCELABLE: {
            String cls = str(in);
            byte[] b = bytes(in);
            Object[] table = new Object[count(in)];
            for (int k = 0; k < table.length; k++) { Object x = readValue(in, l, depth + 1); table[k] = x == DROPPED ? null : x; }
            if (l == LATER && platforms(cls) == null) {
                // (A descriptor by itself stays with what kept it: who makes the object has a duplicate, Unread.table.)
                ArrayList<android.os.ParcelFileDescriptor> made = NOW.get() == null ? null : NOW.get().made;
                for (int k = 0; made != null && k < table.length; k++) {
                    if (!(table[k] instanceof java.io.FileDescriptor)) continue;
                    for (android.os.ParcelFileDescriptor d : made) if (d.getFileDescriptor() == table[k]) { table[k] = d.meglerHolds(); break; }
                }
                return new Unread(cls, b, table, live());
            }
            return create(cls, b, table, l, live(), null);
        }
        default: throw new IOException("an unknown value, " + tag);
        }
    }

    /* A Serializable of the reader's classes, or DROPPED. */
    private static Object serializable(byte[] b, ClassLoader l) {
        try (java.io.ObjectInputStream o = new java.io.ObjectInputStream(new ByteArrayInputStream(b)) {
            @Override protected Class<?> resolveClass(java.io.ObjectStreamClass d) throws IOException, ClassNotFoundException {
                try { return named(d.getName(), false, l); } catch (ClassNotFoundException e) { return super.resolveClass(d); }
            }
        }) {
            return o.readObject();
        } catch (Exception | LinkageError e) {
            Log.w(TAG, from() + ": a Serializable of it cannot be read here (" + e + ")");
            return DROPPED;
        }
    }

    /* The Parcelable of the reader's class `cls`, read by its CREATOR from the bytes and the table its writer gave. */
    private static Object create(String cls, byte[] bytes, Object[] table, ClassLoader l, Live live,
                                 java.util.IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made) {
        Parcel p = Parcel.obtain();
        try {
            Class<?> k = named(cls, true, l);
            Object creator = k.getField("CREATOR").get(null);
            if (!(creator instanceof Parcelable.Creator)) throw new IllegalStateException("it has no CREATOR");
            p.meglerAgain().meglerRestore(bytes, table, made, live);   // (the descriptors in it: what holds this keeps them)
            return creator instanceof Parcelable.ClassLoaderCreator ? ((Parcelable.ClassLoaderCreator<?>) creator).createFromParcel(p, l == THEIRS ? k.getClassLoader() : l)
                : ((Parcelable.Creator<?>) creator).createFromParcel(p);
        } catch (Throwable t) {
            // (as on Android, where the receiver's unparcelling of a class it lacks fails)
            Log.w(TAG, from() + ": its " + cls + " cannot be read here (" + t + ") and is left out");
            return DROPPED;
        } finally {
            p.recycle();
        }
    }

    // ---- strings and byte arrays: a length, -1 for none, and the bytes

    private static void str(DataOutputStream out, String s) throws IOException {
        if (s == null) { out.writeInt(-1); return; }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String str(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) return null;
        if (n > in.available()) throw new IOException("a string longer than what is left");
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] bytes(DataInputStream in) throws IOException {
        byte[] b = new byte[count(in)];
        in.readFully(b);
        return b;
    }

    /* A count of things that follow, each at least a byte: never more than the bytes left. */
    private static int count(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > in.available()) throw new IOException("a count of " + n + " with " + in.available() + " bytes left");
        return n;
    }
}
