package java.lang;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A value computed lazily for a class and kept with it, as Android 14's java.lang has it (Java 7's API: computeValue, get,
 * remove). Android 9's libcore has none, and Google Play services 26.45 ended its Password Manager's screen with
 * NoClassDefFoundError (a ClassValue of its own) as it opened.
 *
 * Android 14 keeps a class's values in its ClassExt (Class.extData's classValueMap, a field ART 14 added); Android 9's
 * runtimes (ART's mirror::ClassExt, Megler's own) have no such slot. They are kept by the class's loader instead, in
 * ClassLoader.proxyCache, a map Android 9's ClassLoader declares "so that these generated classes can be unloaded with
 * their class loader" and that nothing reads any more (Proxy keeps its classes elsewhere): one entry under a key of this
 * class's own, the loader's store of the values of its classes. A value so lives as long as its class's loader, which
 * is as long as the class can live, and a value that refers to its class or loader keeps alive nothing that would
 * otherwise go. The values of primitive types, which have no loader, are kept here. Within a class, each ClassValue's
 * slot refers to the ClassValue weakly: a ClassValue collected takes its values with it (the slots are dropped as the
 * queue says, OpenJDK's WeakHashMap way).
 *
 * As OpenJDK: computeValue runs with no lock held, and when two threads compute a class's value at once the first value
 * installed is the one every caller gets; a value computed while another was installed and removed is thrown away and
 * the get done again, so that a stale value is never installed. remove of a class that has no value does nothing.
 *
 * get's quick way is a table of this ClassValue's own, the class's slot found by the class's identity, held weakly (the
 * slot is the loader's, and so is what it holds).
 */
public abstract class ClassValue<T> {
    private static final AtomicInteger IDS = new AtomicInteger();
    /** Slots whose ClassValue was collected, dropped from their classes' maps at the next slot made or removed. */
    private static final ReferenceQueue<ClassValue<?>> GONE = new ReferenceQueue<>();
    /** No value yet: every slot's first cell (a slot's cell changes only to a new cell, so it is its own version). */
    private static final Cell EMPTY = new Cell(false, null);
    private static final Slot[] NO_SLOTS = new Slot[0];
    /** How far get looks from a class's place in the table, and the table's largest size. */
    private static final int PROBES = 4, MOST = 4096;

    /** The key of a loader's store in its proxyCache (a list, as the map's other keys are: none is ClassValue alone). */
    private static final List<Class<?>> STORE_KEY = Collections.<Class<?>>singletonList(ClassValue.class);
    private static final Field PROXY_CACHE = proxyCacheField();
    /** The primitive types' store. */
    private static final ConcurrentHashMap<Class<?>, ClassMap> PRIMITIVES = new ConcurrentHashMap<>();
    /** Stores of loaders that have no proxyCache (a runtime other than Android 9's libcore): these live while their values do. */
    private static final WeakHashMap<ClassLoader, ConcurrentHashMap<Class<?>, ClassMap>> ELSEWHERE = new WeakHashMap<>();

    private final int id = IDS.incrementAndGet();
    /** The table's lock (not the ClassValue itself, which a subclass may lock). */
    private final Object lock = new Object();
    @SuppressWarnings("unchecked")
    private volatile WeakReference<Slot>[] table = new WeakReference[16];

    protected ClassValue() {}

    /** The value of the given class, computed by the first get of the class (and the first after a remove). */
    protected abstract T computeValue(Class<?> type);

    @SuppressWarnings("unchecked")
    public T get(Class<?> type) {
        WeakReference<Slot>[] t = table;
        int mask = t.length - 1;
        for (int i = System.identityHashCode(type) & mask, n = 0; n < PROBES; i = (i + 1) & mask, n++) {
            WeakReference<Slot> r = t[i];
            if (r == null) break;
            Slot s = r.get();
            if (s != null && s.type == type) {
                Cell c = s.cell;
                if (c.has) return (T) c.value;
                break;
            }
        }
        return getSlowly(type);
    }

    /** Takes the class's value away: the next get computes it again. */
    public void remove(Class<?> type) {
        if (type == null) throw new NullPointerException();
        Slot s = slot(type, false);
        if (s != null) {
            synchronized (s.map) {
                if (s.cell.has) {
                    s.cell = new Cell(false, null);
                    s.map.drop(s);
                }
            }
        }
        dropGone();
    }

    @SuppressWarnings("unchecked")
    private T getSlowly(Class<?> type) {
        if (type == null) throw new NullPointerException();
        for (;;) {
            Slot s = slot(type, true);
            remember(s);
            Cell seen = s.cell;
            if (seen.has) return (T) seen.value;
            T value = computeValue(type);
            synchronized (s.map) {
                if (s.cell == seen) {
                    s.cell = new Cell(true, value);
                    return value;
                }
            }
            // Another thread's value was installed meanwhile (the next round returns it), or one was installed and
            // removed: this one may be stale, and is computed again.
        }
    }

    /** The class's slot of this ClassValue, made where make says so. */
    private Slot slot(Class<?> type, boolean make) {
        ClassMap m = classMap(type, make);
        if (m == null) return null;
        Slot s = m.find(id);
        if (s != null || !make) return s;
        synchronized (m) {
            s = m.find(id);
            if (s == null) s = m.add(new Slot(this, type, m));
        }
        dropGone();
        return s;
    }

    /** The slot in this ClassValue's table, where get finds it with no lock. */
    @SuppressWarnings("unchecked")
    private void remember(Slot s) {
        synchronized (lock) {
            WeakReference<Slot>[] t = table;
            if (place(t, s, null)) return;
            while (t.length < MOST) {
                WeakReference<Slot>[] bigger = new WeakReference[t.length * 2];
                for (WeakReference<Slot> r : t) {
                    Slot o = r == null ? null : r.get();
                    if (o != null) place(bigger, o, r);
                }
                t = bigger;
                if (place(t, s, null)) {
                    table = t;
                    return;
                }
            }
            // As large as it gets: the slot takes its class's first place.
            table = t;
            t[System.identityHashCode(s.type) & (t.length - 1)] = new WeakReference<>(s);
        }
    }

    /**
     * The slot put in a free place, one of a collected slot or the place of an older slot of its class (by the reference
     * given, else a new one); false where none is near.
     */
    private static boolean place(WeakReference<Slot>[] t, Slot s, WeakReference<Slot> ref) {
        int mask = t.length - 1;
        for (int i = System.identityHashCode(s.type) & mask, n = 0; n < PROBES; i = (i + 1) & mask, n++) {
            WeakReference<Slot> r = t[i];
            Slot o = r == null ? null : r.get();
            if (o == s) return true;
            if (o == null || o.type == s.type) {
                t[i] = ref != null ? ref : new WeakReference<>(s);
                return true;
            }
        }
        return false;
    }

    /** The values of the class, the map of its loader's store, made where make says so. */
    private static ClassMap classMap(Class<?> type, boolean make) {
        ConcurrentHashMap<Class<?>, ClassMap> store = store(type.getClassLoader(), make);
        if (store == null) return null;
        ClassMap m = store.get(type);
        if (m == null && make) {
            ClassMap made = new ClassMap();
            m = store.putIfAbsent(type, made);
            if (m == null) m = made;
        }
        return m;
    }

    /** The loader's store: the maps of its classes' values, kept in the loader's proxyCache. */
    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<Class<?>, ClassMap> store(ClassLoader loader, boolean make) {
        if (loader == null) return PRIMITIVES;
        Map<Object, Object> held = null;
        if (PROXY_CACHE != null) {
            try {
                held = (Map<Object, Object>) PROXY_CACHE.get(loader);
            } catch (IllegalAccessException e) {
                held = null;
            }
        }
        if (held == null) {
            synchronized (ELSEWHERE) {
                ConcurrentHashMap<Class<?>, ClassMap> s = ELSEWHERE.get(loader);
                if (s == null && make) ELSEWHERE.put(loader, s = new ConcurrentHashMap<>());
                return s;
            }
        }
        synchronized (held) {
            Object s = held.get(STORE_KEY);
            if (s == null && make) held.put(STORE_KEY, s = new ConcurrentHashMap<Class<?>, ClassMap>());
            return (ConcurrentHashMap<Class<?>, ClassMap>) s;
        }
    }

    private static Field proxyCacheField() {
        try {
            Field f = ClassLoader.class.getDeclaredField("proxyCache");
            f.setAccessible(true);
            return Map.class.isAssignableFrom(f.getType()) ? f : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Drops the slots of collected ClassValues from their classes' maps. */
    private static void dropGone() {
        for (Object o; (o = GONE.poll()) != null; ) {
            Slot s = (Slot) o;
            synchronized (s.map) {
                s.map.drop(s);
            }
        }
    }

    /** A slot's state: a value (has) or none. Never changed: a new state is a new cell. */
    private static final class Cell {
        final boolean has;
        final Object value;

        Cell(boolean has, Object value) {
            this.has = has;
            this.value = value;
        }
    }

    /** One class's value of one ClassValue, which it refers to weakly. */
    private static final class Slot extends WeakReference<ClassValue<?>> {
        final int id;
        final Class<?> type;
        final ClassMap map;
        volatile Cell cell = EMPTY;

        Slot(ClassValue<?> owner, Class<?> type, ClassMap map) {
            super(owner, GONE);
            this.id = owner.id;
            this.type = type;
            this.map = map;
        }
    }

    /** A class's slots, one for each ClassValue that has computed a value of it: read with no lock, changed under its own. */
    private static final class ClassMap {
        private volatile Slot[] slots = NO_SLOTS;

        ClassMap() {}

        Slot find(int id) {
            for (Slot s : slots) if (s.id == id) return s;
            return null;
        }

        /** (Under the map's lock.) The slots of collected ClassValues left out on the way. */
        Slot add(Slot s) {
            Slot[] old = slots;
            int kept = 0;
            Slot[] now = new Slot[old.length + 1];
            for (Slot o : old) if (o.get() != null) now[kept++] = o;
            now[kept++] = s;
            slots = kept == now.length ? now : java.util.Arrays.copyOf(now, kept);
            return s;
        }

        /** (Under the map's lock.) */
        void drop(Slot s) {
            Slot[] old = slots;
            for (int i = 0; i < old.length; i++) {
                if (old[i] != s) continue;
                Slot[] now = new Slot[old.length - 1];
                System.arraycopy(old, 0, now, 0, i);
                System.arraycopy(old, i + 1, now, i, old.length - i - 1);
                slots = now;
                return;
            }
        }
    }
}
