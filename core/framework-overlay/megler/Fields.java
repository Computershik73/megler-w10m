// Megler: a framework's object by the fields it holds, for another process (megler.Flat, over a live channel).
//
// Android's framework classes write their fields into a parcel one by one. 174 of Megler's put themselves into the parcel's table
// of objects instead (megler.Parcels.kept: an IntentFilter, a PackageInfo, a notification's action, the credential requests),
// which is right within a process and nothing outside it: Google Play services in a process of their own read null for each. So
// between two processes such an object goes as its class's name and the fields that are not at their default, and the other
// side makes an object of its own class of that name with them, no constructor run. The two packages may be of two versions of
// Megler's: a field one of them has not is left out.
//
// What goes so: a class of the framework's own (android.*) that a parcel keeps or that writes nothing (Notification), and the
// plain objects it holds (an IntentFilter's authorities, a slice's pair). What does not, and is null on the other side, with a
// line in the log: what is bound to its process -- a context, a view, a handler, a surface, anything that holds an address of
// the core's.
package megler;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class Fields {
    /** The class (null where this process has none of that name, or none that goes so), and its fields by the names they go by. */
    final Class<?> cls;
    final String[] names;
    private final Field[] fields;
    /* Those that would hold an address of the core's. */
    private final Field[] addresses;

    private Fields(Class<?> cls, String[] names, Field[] fields, Field[] addresses) {
        this.cls = cls; this.names = names; this.fields = fields; this.addresses = addresses;
    }

    private static final ConcurrentHashMap<Class<?>, Fields> KNOWN = new ConcurrentHashMap<>();
    /* Of these, and of whatever extends them, nothing goes. */
    private static final Class<?>[] BOUND = {
        android.content.Context.class, android.content.ContentProvider.class, android.content.ContentResolver.class, android.content.BroadcastReceiver.class,
        android.content.pm.PackageManager.class, android.content.res.Resources.class, android.content.res.Resources.Theme.class, android.content.res.AssetManager.class,
        android.content.res.TypedArray.class, android.os.Handler.class, android.os.Looper.class, android.os.MessageQueue.class, android.os.Parcel.class,
        android.view.View.class, android.view.Window.class, android.view.Surface.class, android.view.SurfaceControl.class, android.view.SurfaceControl.Transaction.class,
        android.view.InputDevice.class, android.view.KeyCharacterMap.class, android.view.DragAndDropPermissions.class, android.graphics.drawable.Drawable.class,
        android.graphics.Canvas.class, android.graphics.Paint.class, android.graphics.Typeface.class, android.hardware.HardwareBuffer.class,
    };

    /* (On ART the framework has a loader of its own, over the runtime's.) */
    private static final ClassLoader OWN = Fields.class.getClassLoader();
    /** Whether the class is the runtime's or the framework's, not an app's. */
    static boolean boot(ClassLoader l) { return l == OWN || l == Object.class.getClassLoader(); }
    static boolean boot(Class<?> k) { return boot(k.getClassLoader()); }

    private static final ConcurrentHashMap<Class<?>, Boolean> CREATORS = new ConcurrentHashMap<>();
    /** Whether something reads the framework's class back from what it writes: its CREATOR. */
    static boolean creator(Class<?> k) {
        Boolean has = CREATORS.get(k);
        if (has == null) {
            try { has = k.getField("CREATOR").get(null) instanceof android.os.Parcelable.Creator; } catch (ReflectiveOperationException | RuntimeException e) { has = false; }
            CREATORS.put(k, has);
        }
        return has;
    }

    /* Why nothing of the class goes by its fields, or null where it does. */
    private static String refused(Class<?> k) {
        if (!boot(k) || !k.getName().startsWith("android.")) return "nothing writes its class out";
        if (k.isInterface() || k.isArray() || k.isEnum() || k.isAnnotation() || Modifier.isAbstract(k.getModifiers())) return "nothing writes its class out";
        if (k.isAnonymousClass() || k.isLocalClass() || k.isSynthetic()) return "it is a piece of this process's code";
        for (Class<?> b : BOUND) if (b.isAssignableFrom(k)) return "it is bound to its process";
        return null;
    }

    /** How `v` goes: as its class, or as the framework's class that an app's own extends. */
    static Fields of(Object v) throws Flat.NotFlat {
        Class<?> k = v.getClass();
        while (!boot(k)) k = k.getSuperclass();
        Fields f = KNOWN.get(k);
        if (f == null) {
            String why = refused(k);
            if (why != null) throw new Flat.NotFlat(why);
            KNOWN.put(k, f = read(k));
        }
        try {
            for (Field a : f.addresses) if (a.getLong(v) != 0) throw new Flat.NotFlat("its " + a.getName() + " is an address of this process");
        } catch (IllegalAccessException e) { throw new Flat.NotFlat(e.toString()); }
        return f;
    }

    /* The class's own fields and those above it, by name; one whose name a class below has as well, with its own class's before it. */
    private static Fields read(Class<?> k) {
        LinkedHashMap<String, Field> all = new LinkedHashMap<>();
        ArrayList<Field> addresses = new ArrayList<>(0);
        for (Class<?> c = k; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
                f.setAccessible(true);
                String n = f.getName(), low = n.toLowerCase(java.util.Locale.ROOT);
                if (f.getType() == long.class && (low.contains("native") || low.endsWith("ptr") || low.endsWith("handle"))) { addresses.add(f); continue; }
                all.put(all.containsKey(n) ? c.getName() + "." + n : n, f);
            }
        }
        return new Fields(k, all.keySet().toArray(new String[0]), all.values().toArray(new Field[0]), addresses.toArray(new Field[0]));
    }

    /** The other side's class of that name as this side has it: its fields in the order of the other's names, null for one this side has not. */
    static Fields here(String cls, String[] names) {
        try {
            Class<?> k = Class.forName(cls, true, OWN);
            if (refused(k) == null) {
                Fields own = KNOWN.get(k);
                if (own == null) KNOWN.put(k, own = read(k));
                HashMap<String, Field> by = new HashMap<>();
                for (int i = 0; i < own.names.length; i++) by.put(own.names[i], own.fields[i]);
                Field[] f = new Field[names.length];
                for (int i = 0; i < f.length; i++) f[i] = by.get(names[i]);
                return new Fields(k, names, f, own.addresses);
            }
        } catch (ClassNotFoundException | LinkageError e) { /* (a class of another version's) */ }
        return new Fields(null, names, new Field[names.length], new Field[0]);
    }

    int count() { return fields.length; }

    /** The field's value, or null where it is what a new object has: null, 0, false. */
    Object get(int i, Object v) {
        try {
            Object x = fields[i].get(v);
            if (x == null || !fields[i].getType().isPrimitive()) return x;
            boolean none = x instanceof Boolean ? !(Boolean) x : x instanceof Character ? (Character) x == 0
                : x instanceof Float ? Float.floatToRawIntBits((Float) x) == 0 : x instanceof Double ? Double.doubleToRawLongBits((Double) x) == 0 : ((Number) x).longValue() == 0;
            return none ? null : x;
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    /** An object of the class, every field at its default; null where there is no such class here. */
    Object make() {
        if (cls == null) return null;
        try {
            if (sAllocate == null) {
                Class<?> u = Class.forName("sun.misc.Unsafe");
                Field one = u.getDeclaredField("theUnsafe");
                one.setAccessible(true);
                sUnsafe = one.get(null);
                sAllocate = u.getMethod("allocateInstance", Class.class);
            }
            return sAllocate.invoke(sUnsafe, cls);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static Object sUnsafe;
    private static volatile Method sAllocate;

    /** The field set to what came for it, made again in the field's own type where another kind of list, set, map or array came. */
    void set(int i, Object v, Object x) {
        Field f = i < fields.length ? fields[i] : null;
        if (f == null || x == null) return;
        try {
            f.set(v, fit(f.getType(), x));
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            android.util.Log.w("Megler", "a value from another process: " + cls.getName() + "." + f.getName() + " cannot be a " + x.getClass().getName() + " here (" + e + ")");
        }
    }

    @SuppressWarnings("unchecked")
    private static Object fit(Class<?> t, Object x) throws ReflectiveOperationException {
        if (x == null || t.isPrimitive() || t.isInstance(x)) return x;
        if (t.isArray() && x instanceof Object[]) {
            Object[] from = (Object[]) x;
            Object to = Array.newInstance(t.getComponentType(), from.length);
            for (int k = 0; k < from.length; k++) Array.set(to, k, fit(t.getComponentType(), from[k]));
            return to;
        }
        if (x instanceof Collection && Collection.class.isAssignableFrom(t)) {
            Collection<Object> to = (Collection<Object>) made(t, java.util.Set.class.isAssignableFrom(t) ? new LinkedHashSet<>() : new ArrayList<>());
            to.addAll((Collection<Object>) x);
            return to;
        }
        if (x instanceof Map && Map.class.isAssignableFrom(t)) {
            Map<Object, Object> to = (Map<Object, Object>) made(t, new LinkedHashMap<>());
            to.putAll((Map<Object, Object>) x);
            return to;
        }
        return x;   // (Field.set says what is wrong)
    }

    private static Object made(Class<?> t, Object otherwise) {
        if (!t.isInterface() && !Modifier.isAbstract(t.getModifiers())) {
            try { return t.getConstructor().newInstance(); } catch (ReflectiveOperationException e) { /* (one made another way: an unmodifiable one) */ }
        }
        return otherwise;
    }

    /** An empty set or map of the runtime's class of that name, or `otherwise` where it has none that is made empty. */
    static Object empty(String cls, Class<?> kind, Object otherwise) {
        try {
            Class<?> k = Class.forName(cls, true, OWN);
            if (kind.isAssignableFrom(k)) return made(k, otherwise);
        } catch (ClassNotFoundException | LinkageError e) { /* (an app's own) */ }
        return otherwise;
    }
}
