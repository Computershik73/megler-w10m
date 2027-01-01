// Overlay of core/framework/src/android/content/MeglerSharedPreferences.java (tools/build-framework.sh).
// It differs in how the file is written: into a file beside it (the name with ".new" after it), synced, then renamed
// over it, as Android's SharedPreferencesImpl keeps a backup so that a write cut short leaves the old file. The original
// wrote the file itself: opening it emptied it and the lines went in only when it was closed, so an app that ended in
// between -- a crash, the phone restarting, an update of the package -- found its preferences empty the next time
// (Asphalt 9's A9HM.xml was found 0 bytes after the game had ended in a race).
// A ".new" file left by a write cut short is what the next write goes into.
//
// And there is one object a file for the whole process (of), whichever context asks for it, as Android's ContextImpl has
// them; and the file is read at the first question, by who asks it, not as the object is made: that was done under the
// lock every other getSharedPreferences waits for, an app's main thread behind Google Play services' slowest (5% of its
// time in WhatsApp's first ten seconds on the HP Elite x3). A thread other than the main one reads it at once: what it
// asked for the main thread finds there. Reading it asks the disk once, for the file; it was five times.
//
// And preferences in the services' shared folder (/data/megler-services: microG's, which every app that hosts microG and
// microG's own app use at once) are kept for several processes. microG keeps its settings in SharedPreferences behind its
// own provider, counting on one process for them; here each process has the provider and a copy of the file in memory, and
// wrote its whole copy on every change: a process that had read the file before the user turned device registration on in
// microG's settings turned it off again with its next write of any other setting (seen on the phone). Such a file is read
// again when another process has written it since (its time and length), and a write puts this process's changes alone
// on what the file holds then.
//
// And a null key is kept, as Android keeps it: writing the file ended in a NullPointerException with one in the map, at every
// write from then on, so nothing the app saved afterwards reached the file (Lemana PRO: the InAppStory SDK puts a value under
// a null key). And the file is written outside the lock the getters take (save).
//
// And a commit that changes nothing writes nothing, as Android's (changesMade), and the file is written through a buffer of
// its own, its escapes made as it goes: every line was a few strings joined and replaced, VK's 112 KB file a megabyte of
// garbage at each of its commits, some twenty a second while its music played -- a collection every few seconds, and
// ExoPlayer's track ran dry in each. How often a file is written is said every 10 s it was written often ("preferences:").
// Everything else is the original's.
package android.content;

import java.io.*;
import java.util.*;

/** SharedPreferences kept in a file of typed lines ("i key value"), written on every commit. */
public final class MeglerSharedPreferences implements SharedPreferences {
    private final File file;
    private final HashMap<String, Object> map = new HashMap<>();
    private final java.util.concurrent.CopyOnWriteArrayList<OnSharedPreferenceChangeListener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "SharedPreferencesWriter"); t.setDaemon(true); return t; });
    private final java.util.concurrent.atomic.AtomicBoolean writePending = new java.util.concurrent.atomic.AtomicBoolean();
    /** A file several processes use (see the note at the top), the file's time and length as this process last saw them, and the
        changes this process made that are not written yet. */
    private final boolean shared;
    private final File genFile;
    private long seenTime = -1, seenLength = -1;
    private String seenGen = "";
    private long genLooked;
    private long genSeq;
    private final HashMap<String, Object> unwrittenPuts = new HashMap<>();
    private final HashSet<String> unwrittenRemoves = new HashSet<>();
    private boolean unwrittenClear;
    private long opSeq, clearSeq;
    private final HashMap<String, Long> putSeq = new HashMap<>(), removeSeq = new HashMap<>();

    private boolean loaded;

    public MeglerSharedPreferences(File f) { file = f; genFile = new File(f.getPath() + ".gen"); shared = sharedFile(f); }

    private static final HashMap<String, MeglerSharedPreferences> sAll = new HashMap<>();
    private static final HashSet<String> sFolders = new HashSet<>();
    /**
     * The preferences of a file: the same for all who ask. (Google Play services' package context had a map of its own for each device-protected context it made: each read its
     * files anew, and wrote its own copy of them over what another had written.)
     */
    public static MeglerSharedPreferences of(File file) {
        final String key = file.getAbsolutePath();
        MeglerSharedPreferences p;
        synchronized (sAll) {
            p = sAll.get(key);
            if (p != null) return p;
            sAll.put(key, p = new MeglerSharedPreferences(file));
        }
        final File folder = file.getParentFile();
        boolean first;
        synchronized (sFolders) { first = folder != null && sFolders.add(folder.getPath()); }
        if (first) folder.mkdirs();
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) p.refresh();
        return p;
    }
    /**
     * Those `known` under a name (the ones of `c`'s package and storage), else its file's, known from then on -- unless they were deleted or moved meanwhile (forget): there would be
     * two objects for one file, each writing its values over the other's.
     */
    public static SharedPreferences named(HashMap<String, SharedPreferences> known, Context c, String name) {
        final SharedPreferences p;
        synchronized (known) { p = known.get(name); }
        if (p != null) return p;
        final File file = c.getSharedPreferencesPath(name);
        final MeglerSharedPreferences found = of(file);
        synchronized (sAll) {
            if (sAll.get(file.getAbsolutePath()) == found) synchronized (known) { known.put(name, found); }
        }
        return found;
    }
    private static void forget(Context c, String name, File file) {
        synchronized (sAll) {
            c.meglerForgetPreferences(name);
            sAll.remove(file.getAbsolutePath());
        }
    }
    /**
     * Context.deleteSharedPreferences, as Android's: the file is gone and the object kept for it, which who has it still has; who asks from now on is given an empty one. (The file
     * alone went, and its values came back with the next write.)
     */
    public static boolean delete(Context c, String name) {
        final File file = c.getSharedPreferencesPath(name), next = new File(file.getPath() + ".new"), gen = new File(file.getPath() + ".gen");
        forget(c, name, file);
        file.delete();
        next.delete();
        gen.delete();
        return !file.exists() && !next.exists();
    }
    /**
     * Context.moveSharedPreferencesFrom, as Android's: an app that keeps some of its data where a phone has it before it is unlocked (createDeviceProtectedStorageContext) moves what it
     * had there once, and reads it from there. It was told yes, and nothing was moved: its settings were gone.
     */
    public static boolean move(Context from, Context to, String name) {
        final File source = from.getSharedPreferencesPath(name), target = to.getSharedPreferencesPath(name);
        final int moved = moveFiles(source, target);
        if (moved > 0) {
            forget(from, name, source);
            forget(to, name, target);
        }
        return moved != -1;
    }
    /** The files whose names begin with `from`'s, into the folder of `to`: how many were moved, -1 if one could not be. (Preferences', and with moveDatabaseFrom a database's.) */
    public static int moveFiles(File from, File to) {
        if (from.getParentFile().equals(to.getParentFile())) return 0;
        final File[] all = from.getParentFile().listFiles((folder, name) -> name.startsWith(from.getName()));
        int moved = 0;
        for (File f : all != null ? all : new File[0]) {
            final File target = new File(to.getParentFile(), f.getName());
            android.util.Log.d("ContextImpl", "Migrating " + f + " to " + target);
            if (f.renameTo(target)) { if (moved != -1) moved++; }
            else { android.util.Log.w("ContextImpl", "Failed to migrate " + f); moved = -1; }
        }
        return moved;
    }

    /** Whether the file is in the services' shared folder, as an app hosting microG or microG's own app (whose files are there) names it. */
    private static boolean sharedFile(File f) {
        String path = f.getAbsolutePath();
        if (path.startsWith("/data/megler-services/")) return true;
        String gms = megler.GooglePackages.GMS;
        return (path.startsWith("/data/data/" + gms + "/") || path.startsWith("/data/user/0/" + gms + "/")) && gms.equals(megler.Native.packageName());
    }
    /*
     * A word of its own beside the file, another at each write: a file's time is in seconds on BlackBerry 10, and a write within the same one may leave its length as it was. (Its number, st_ino, tells nothing: the layer makes
     * that of the path.) Each getter asks, and the phone's flash is slow to open a file: what was seen a moment ago is good for that moment, as megler.Accounts has it.
     */
    private static final int LOOK_AGAIN_MS = 300;
    private String genNow() {
        final long now = android.os.SystemClock.uptimeMillis();
        if (genLooked != 0 && now - genLooked < LOOK_AGAIN_MS) return seenGen;
        genLooked = now;
        return gen();
    }
    private String gen() {
        if (!genFile.isFile()) return "";
        try (FileInputStream in = new FileInputStream(genFile)) {
            byte[] b = new byte[64];
            int n = in.read(b);
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
        } catch (IOException e) { return ""; }
    }
    private String writeGen() {
        final String gen = android.os.Process.myPid() + ":" + System.currentTimeMillis() + ":" + (++genSeq);
        try (FileOutputStream out = new FileOutputStream(genFile)) {
            out.write(gen.getBytes("UTF-8"));
        } catch (IOException e) {
            android.util.Log.w("Megler", "preferences: " + file.getName() + "'s generation could not be written: " + e);
        }
        return gen;
    }
    private void see(String gen) {
        if (!shared) return;
        seenTime = file.lastModified();
        seenLength = file.length();
        seenGen = gen;
        genLooked = android.os.SystemClock.uptimeMillis();
    }
    /** Read, the first time; and a shared file another process wrote since: read again, with this process's unwritten changes on top. */
    private synchronized void refresh() {
        if (!loaded) {
            loaded = true;
            see(shared ? gen() : "");
            read(map);
            return;
        }
        if (!shared) return;
        long time = file.lastModified(), length = file.length();
        String gen = genNow();
        if (time == seenTime && length == seenLength && gen.equals(seenGen)) return;
        map.clear();
        seenTime = time;
        seenLength = length;
        seenGen = gen;
        read(map);
        overlayUnwritten(map);
    }
    /* A lock across processes for a shared file's read-modify-write, as megler.Accounts has for its file: made with O_CREAT|O_EXCL,
       the layer's file locks being granted whatever they ask; one left by a process that ended goes after 10 s. False where it is not
       to be had in 2 s, and the file is written without it, as it was before there was one: an app's change is not lost for a lock, nor
       its main thread kept longer. A lock waited for in vain once is not waited for again. */
    private String lockToken;
    private long waitedFor;
    private boolean lock() {
        File l = new File(file.getPath() + ".lock");
        l.getParentFile().mkdirs();
        long until = android.os.SystemClock.uptimeMillis() + 2000;
        final String token = android.os.Process.myPid() + ":" + System.currentTimeMillis() + ":" + System.nanoTime();
        for (;;) {
            try {
                if (l.createNewFile()) {
                    lockToken = token;
                    try (FileOutputStream out = new FileOutputStream(l)) { out.write(token.getBytes("UTF-8")); }
                    catch (IOException e) { /* the lock is still held by us; release checks the token when it can */ }
                    return true;
                }
            } catch (IOException e) { return false; }
            final long made = l.lastModified();
            long age = System.currentTimeMillis() - made;
            if (made != 0 && (age > 10000 || age < -10000)) {
                android.util.Log.w("Megler", "preferences: a lock left by a process that ended is taken away (" + age / 1000 + " s old)");
                l.delete();
                continue;
            }
            if (made != 0 && made == waitedFor) return false;
            if (android.os.SystemClock.uptimeMillis() > until) {
                waitedFor = made;
                android.util.Log.w("Megler", "preferences: " + file.getName() + "'s lock was not had in 2 s: written without it");
                return false;
            }
            try { Thread.sleep(15); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
    }
    private void unlock() {
        String token = lockToken;
        lockToken = null;
        if (token == null) return;
        File l = new File(file.getPath() + ".lock");
        try (FileInputStream in = new FileInputStream(l)) {
            byte[] b = new byte[64];
            int n = in.read(b);
            if (n > 0 && token.equals(new String(b, 0, n, "UTF-8"))) l.delete();
        } catch (IOException e) { /* already gone, or another's */ }
    }
    private void overlayUnwritten(HashMap<String, Object> into) {
        if (unwrittenClear) into.clear();
        for (String k : unwrittenRemoves) into.remove(k);
        into.putAll(unwrittenPuts);
    }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\n", "\\n"); }
    private static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c == '\\' && i + 1 < s.length()) { char n = s.charAt(++i); b.append(n == 'n' ? '\n' : n); } else b.append(c); }
        return b.toString();
    }
    /* A null key, which Android keeps (its map holds it and the XML has an entry with no name): a backslash and a zero,
       which no written key is -- esc doubles a key's own backslashes. */
    private static final String NULL_KEY = "\\0";
    private File written() { return new File(file.getPath() + ".new"); }
    /* The space after a line's key: one the writer escaped ("\ ") is the key's own. GmsCore keys some by an account
       ("Account {name=..., type=com.google}"), and the number of such a line was read from the key's middle. */
    private static int keyEnd(String line) {
        for (int i = 2; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\') i++;
            else if (c == ' ') return i;
        }
        return -1;
    }
    private void read(HashMap<String, Object> map) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() < 3) continue;
                char t = line.charAt(0);
                int sp = keyEnd(line);
                if (sp < 0) continue;
                String raw = line.substring(2, sp), k = NULL_KEY.equals(raw) ? null : unesc(raw), v = line.substring(sp + 1);
                try {
                    read(map, t, k, v);
                } catch (NumberFormatException e) {
                    /* A line that is not what its type says is left out, not the app ended. */
                    android.util.Log.w("Megler", "preferences " + file.getName() + ": a value of type " + t + " that is not one, left out");
                }
            }
        } catch (IOException e) { }
    }
    private static void read(HashMap<String, Object> map, char t, String k, String v) {
        switch (t) {
        case 's': map.put(k, unesc(v)); break;
        case 'i': map.put(k, Integer.parseInt(v)); break;
        case 'l': map.put(k, Long.parseLong(v)); break;
        case 'f': map.put(k, Float.parseFloat(v)); break;
        case 'b': map.put(k, Boolean.parseBoolean(v)); break;
        case 'S': { HashSet<String> set = new HashSet<>(); for (String p : v.split("\u0001", -1)) if (!p.isEmpty()) set.add(unesc(p)); map.put(k, set); break; }
        }
    }
    /*
     * The file written from a copy of the map taken under the preferences' lock, outside it, as Android's SharedPreferencesImpl
     * writes (its writing lock is not the lock the getters take): writes take turns on a lock of their own. The whole write and
     * its sync were done holding the getters' lock, and TikTok Lite's main thread waited 5 to 10 s for a getString while a
     * background apply() synced a large file on a slow phone (report #67).
     */
    private final Object writing = new Object();
    /* The changes made in memory, counted, and how many of them the file has: a write that finds the file has them all
       (an apply() whose changes a commit() wrote meanwhile) writes nothing, as Android's skips a write of an older state. */
    private long changes, written = -1;
    private boolean save() {
        synchronized (writing) {
            final boolean locked = shared && lock();
            try {
                HashMap<String, Object> snapshot;
                long taken, takenClear;
                HashMap<String, Long> takenPuts, takenRemoves;
                synchronized (this) {
                    if (changes == written && file.exists()) return true;
                    file.getParentFile().mkdirs();
                    if (shared) {
                        // What the file holds now, this process's changes on it: another process's settings stay as it wrote them.
                        HashMap<String, Object> now = new HashMap<>();
                        read(now);
                        overlayUnwritten(now);
                        map.clear();
                        map.putAll(now);
                    }
                    snapshot = new HashMap<>(map);
                    taken = changes;
                    takenClear = clearSeq;
                    takenPuts = new HashMap<>(putSeq);
                    takenRemoves = new HashMap<>(removeSeq);
                }
                File next = shared ? new File(file.getPath() + "." + android.os.Process.myPid() + ".new") : written();
                if (!write(next, snapshot) || !next.renameTo(file)) { next.delete(); return false; }
                final String gen = shared ? writeGen() : "";
                synchronized (this) {
                    // (Changes made while it was written stay unwritten: the next write puts them on the file.)
                    if (shared) {
                        if (clearSeq == takenClear) unwrittenClear = false;
                        for (Map.Entry<String, Long> e : takenPuts.entrySet()) {
                            Long cur = putSeq.get(e.getKey());
                            if (cur != null && cur.equals(e.getValue())) { unwrittenPuts.remove(e.getKey()); putSeq.remove(e.getKey()); }
                        }
                        for (Map.Entry<String, Long> e : takenRemoves.entrySet()) {
                            Long cur = removeSeq.get(e.getKey());
                            if (cur != null && cur.equals(e.getValue())) { unwrittenRemoves.remove(e.getKey()); removeSeq.remove(e.getKey()); }
                        }
                    }
                    written = taken;
                    see(gen);
                }
                return true;
            } finally {
                if (locked) unlock();
            }
        }
    }
    /* The lines as they go, through a buffer of chars of its own: what esc() and the key's "\\ " make, without a string a line. */
    private static final class Lines {
        private final Writer w;
        private final char[] buf = new char[8192];
        private int at;
        private long chars;
        Lines(Writer w) { this.w = w; }
        void put(char c) throws IOException { if (at == buf.length) flush(); buf[at++] = c; }
        void put(String s) throws IOException { for (int i = 0, n = s.length(); i < n; i++) put(s.charAt(i)); }
        /* As esc(s), and a space as "\\ " too for a key. */
        void esc(String s, boolean key) throws IOException {
            for (int i = 0, n = s.length(); i < n; i++) {
                char c = s.charAt(i);
                if (c == '\\') { put('\\'); put('\\'); }
                else if (c == '\n') { put('\\'); put('n'); }
                else if (c == ' ' && key) { put('\\'); put(' '); }
                else put(c);
            }
        }
        void flush() throws IOException { chars += at; w.write(buf, 0, at); at = 0; }
    }
    private boolean write(File to, HashMap<String, Object> map) {
        try (FileOutputStream out = new FileOutputStream(to); Writer w = new OutputStreamWriter(out, "UTF-8")) {
            Lines l = new Lines(w);
            for (Map.Entry<String, Object> e : map.entrySet()) {
                Object v = e.getValue();
                char t = v instanceof String ? 's' : v instanceof Integer ? 'i' : v instanceof Long ? 'l' : v instanceof Float ? 'f' : v instanceof Boolean ? 'b' : v instanceof Set ? 'S' : 0;
                if (t == 0) continue;
                l.put(t);
                l.put(' ');
                if (e.getKey() == null) l.put(NULL_KEY); else l.esc(e.getKey(), true);
                l.put(' ');
                if (t == 's') l.esc((String) v, false);
                else if (t == 'S') { for (Object o : (Set<?>) v) { l.esc(String.valueOf(o), false); l.put('\u0001'); } }
                else l.put(String.valueOf(v));
                l.put('\n');
            }
            l.flush();
            w.flush();
            out.getFD().sync();
            said(l.chars);
            return true;
        } catch (IOException e) { return false; }
    }
    /* How often the file is written: said every 10 s in which it was written 20 times or more. */
    private long saidAt, saidChars;
    private int saidWrites, saidUnchanged;
    private synchronized void said(long chars) {
        long now = android.os.SystemClock.uptimeMillis();
        if (saidAt == 0) saidAt = now;
        saidWrites++;
        saidChars += chars;
        if (now - saidAt < 10000) return;
        if (saidWrites >= 20)
            android.util.Log.i("Megler", "preferences: " + file.getName() + " written " + saidWrites + " times in " + (now - saidAt) / 1000 + " s, "
                + saidChars / saidWrites / 1024 + " KB each; " + saidUnchanged + " commits changed nothing and wrote nothing");
        saidAt = now;
        saidWrites = saidUnchanged = 0;
        saidChars = 0;
    }
    public synchronized Map<String, ?> getAll() { refresh(); return new HashMap<>(map); }
    /* A value of another type than is asked for is a ClassCastException, as Android's casts have it (and its documentation), and apps count on it: Chrome tries its address bar's
       place as the yes or no it once was, and takes the exception for the number it is now. Told the default instead, it wrote the number anew each time, heard of the change, and so on
       until the stack ran out (site report 418). */
    public synchronized String getString(String k, String d) { refresh(); String v = (String) map.get(k); return v != null ? v : d; }
    @SuppressWarnings("unchecked") public synchronized Set<String> getStringSet(String k, Set<String> d) { refresh(); Set<String> v = (Set<String>) map.get(k); return v != null ? v : d; }
    public synchronized int getInt(String k, int d) { refresh(); Integer v = (Integer) map.get(k); return v != null ? v : d; }
    public synchronized long getLong(String k, long d) { refresh(); Long v = (Long) map.get(k); return v != null ? v : d; }
    public synchronized float getFloat(String k, float d) { refresh(); Float v = (Float) map.get(k); return v != null ? v : d; }
    public synchronized boolean getBoolean(String k, boolean d) { refresh(); Boolean v = (Boolean) map.get(k); return v != null ? v : d; }
    public synchronized boolean contains(String k) { refresh(); return map.containsKey(k); }
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { if (l != null && !listeners.contains(l)) listeners.add(l); }
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listeners.remove(l); }
    /* As Android's: an editor's changes go to memory at once (under the preferences' lock), apply() writes the file in the
       background (one write for a burst), listeners hear each changed key on the main thread. Editors may be shared between threads. */
    private void notifyChanged(List<String> keys) {
        if (listeners.isEmpty() || keys.isEmpty()) return;
        Runnable r = () -> { for (OnSharedPreferenceChangeListener l : listeners) for (String k : keys) l.onSharedPreferenceChanged(this, k); };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) r.run(); else MAIN.post(r);
    }
    private List<String> toMemory(boolean clear, Set<String> removes, Map<String, Object> puts) {
        ArrayList<String> changed = new ArrayList<>();
        synchronized (this) {
            refresh();
            boolean made = clear && !map.isEmpty();
            if (made) map.clear();
            ArrayList<String> removed = new ArrayList<>();
            for (String k : removes) if (map.remove(k) != null) { changed.add(k); removed.add(k); }
            ArrayList<String> put = new ArrayList<>();
            for (Map.Entry<String, Object> e : puts.entrySet()) {
                String k = e.getKey();
                Object old;
                if (e.getValue() == null) {
                    boolean had = map.containsKey(k);
                    old = map.remove(k);
                    if (had) { changed.add(k); put.add(k); }
                } else {
                    old = map.put(k, e.getValue());
                    if (!Objects.equals(old, e.getValue())) { changed.add(k); put.add(k); }
                }
            }
            /* (Changed nothing: the file has it already, and a write of it is left out -- save -- as Android's changesMade.) */
            if (made || !changed.isEmpty()) changes++;
            else saidUnchanged++;
            if (shared) {
                if (clear && made) {
                    unwrittenClear = true;
                    clearSeq = ++opSeq;
                    unwrittenPuts.clear(); putSeq.clear();
                    unwrittenRemoves.clear(); removeSeq.clear();
                }
                for (String k : removed) {
                    unwrittenPuts.remove(k); putSeq.remove(k);
                    unwrittenRemoves.add(k); removeSeq.put(k, ++opSeq);
                }
                for (String k : put) {
                    Object v = puts.get(k);
                    if (v == null) {
                        unwrittenPuts.remove(k); putSeq.remove(k);
                        unwrittenRemoves.add(k); removeSeq.put(k, ++opSeq);
                    } else {
                        unwrittenRemoves.remove(k); removeSeq.remove(k);
                        unwrittenPuts.put(k, v); putSeq.put(k, ++opSeq);
                    }
                }
            }
        }
        return changed;
    }
    /** As QueuedWork.waitToFinish: apply()'s pending writes done before an activity pauses or stops (the app may be killed after). */
    public static void flushAll() { try { WRITER.submit(() -> {}).get(2, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception e) {} }
    public Editor edit() {
        return new Editor() {
            private final HashMap<String, Object> puts = new HashMap<>();
            private final HashSet<String> removes = new HashSet<>();
            private boolean clear;
            public synchronized Editor putString(String k, String v) { puts.put(k, v); return this; }
            public synchronized Editor putStringSet(String k, Set<String> v) { puts.put(k, v == null ? null : new HashSet<>(v)); return this; }
            public synchronized Editor putInt(String k, int v) { puts.put(k, v); return this; }
            public synchronized Editor putLong(String k, long v) { puts.put(k, v); return this; }
            public synchronized Editor putFloat(String k, float v) { puts.put(k, v); return this; }
            public synchronized Editor putBoolean(String k, boolean v) { puts.put(k, v); return this; }
            public synchronized Editor remove(String k) { removes.add(k); return this; }
            public synchronized Editor clear() { clear = true; return this; }
            private List<String> takeAndApply() {
                boolean c; HashSet<String> r; HashMap<String, Object> p;
                synchronized (this) { c = clear; r = new HashSet<>(removes); p = new HashMap<>(puts); clear = false; removes.clear(); puts.clear(); }
                return toMemory(c, r, p);
            }
            public boolean commit() { List<String> ch = takeAndApply(); boolean ok = save(); notifyChanged(ch); return ok; }
            public void apply() {
                List<String> ch = takeAndApply();
                if (writePending.compareAndSet(false, true)) WRITER.execute(() -> { writePending.set(false); save(); });
                notifyChanged(ch);
            }
        };
    }
}
