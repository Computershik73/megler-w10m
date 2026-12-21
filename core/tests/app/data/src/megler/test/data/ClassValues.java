package megler.test.data;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The data app's step class-value: java.lang.ClassValue, which Android 14 has and Megler's libcore overlay gives Android 9's
 * libcore (core/libcore-overlay/java/lang/ClassValue.java). Google Play services 26.45's Password Manager ended as it opened
 * without it (NoClassDefFoundError: a ClassValue of theirs). This app is built against a stub of it
 * (stubs/java/lang/ClassValue.java), since Android 10's android.jar has none: the class itself is the platform's. Returns the
 * checks that failed, by name (with what was seen), or "" when none did.
 */
final class ClassValues {
    private static final int WAIT = 30;

    private ClassValues() {}

    /** A new string at each computation: its tag, the class's name and how many computations it has made. */
    static final class Counted extends ClassValue<String> {
        final String tag;
        final AtomicInteger computed = new AtomicInteger();

        Counted(String tag) {
            this.tag = tag;
        }

        @Override
        protected String computeValue(Class<?> type) {
            return new String(tag + ":" + type.getName() + "#" + computed.incrementAndGet());
        }
    }

    static String check() throws Exception {
        List<String> failed = new ArrayList<>();
        Counted one = new Counted("one"), two = new Counted("two");
        // A class of libcore's (the boot loader's), the app's own, a primitive type, arrays of each: computed once each, the
        // same object at every get.
        Class<?>[] types = { String.class, ClassValues.class, int.class, long[].class, Main[].class, Main.class };
        String[] first = new String[types.length];
        for (int i = 0; i < types.length; i++) {
            Class<?> c = types[i];
            first[i] = one.get(c);
            if (one.get(c) != first[i]) failed.add("same " + c.getName());
            if (!first[i].startsWith("one:" + c.getName() + "#")) failed.add("value " + first[i]);
        }
        if (one.computed.get() != types.length) failed.add("once " + one.computed.get());
        // Another ClassValue has values of its own for the same classes, and leaves the first one's as they were.
        for (Class<?> c : types) if (!two.get(c).startsWith("two:" + c.getName() + "#")) failed.add("own " + two.get(c));
        for (int i = 0; i < types.length; i++) if (one.get(types[i]) != first[i]) failed.add("kept " + types[i].getName());
        if (one.computed.get() != types.length || two.computed.get() != types.length) failed.add("apart " + one.computed + " " + two.computed);
        // Kept by the class's loader (Android 9's runtimes have no slot in Class for them): in its proxyCache, a map of its
        // classes' values, so that they go with the loader; libcore's classes' in the boot loader's.
        for (Class<?> c : new Class<?>[] { Main.class, String.class }) if (!keptByLoader(c)) failed.add("loader " + c.getName());
        // Many classes (arrays of 1 to 200 dimensions): past the first table's size, each once, each found again.
        Counted many = new Counted("many");
        List<Class<?>> arrays = new ArrayList<>();
        StringBuilder name = new StringBuilder("Ljava.lang.Object;");
        for (int d = 1; d <= 200; d++) {
            name.insert(0, '[');
            arrays.add(Class.forName(name.toString()));
        }
        String[] manyFirst = new String[arrays.size()];
        for (int i = 0; i < arrays.size(); i++) manyFirst[i] = many.get(arrays.get(i));
        int lost = 0;
        for (int i = arrays.size() - 1; i >= 0; i--) if (many.get(arrays.get(i)) != manyFirst[i]) lost++;
        if (lost != 0 || many.computed.get() != arrays.size()) failed.add("many lost=" + lost + " computed=" + many.computed);
        // remove: the next get computes it again (a new object), the class's other values and other classes' kept; a remove
        // of a class without a value does nothing.
        String before = one.get(String.class), twoBefore = two.get(String.class);
        one.remove(String.class);
        String after = one.get(String.class);
        if (after == before || !after.equals("one:java.lang.String#" + (types.length + 1))) failed.add("recomputed " + after);
        if (one.get(String.class) != after) failed.add("after-remove " + one.get(String.class));
        if (two.get(String.class) != twoBefore || one.get(Main.class) != first[types.length - 1]) failed.add("others-kept");
        one.remove(Runnable.class);
        one.remove(Runnable.class);
        if (one.computed.get() != types.length + 1) failed.add("remove-nothing " + one.computed);
        one.remove(String.class);
        one.remove(String.class);
        if (!one.get(String.class).equals("one:java.lang.String#" + (types.length + 2))) failed.add("removed-twice " + one.get(String.class));
        // null is a value: computed once.
        final AtomicInteger nulls = new AtomicInteger();
        ClassValue<Object> none = new ClassValue<Object>() {
            @Override
            protected Object computeValue(Class<?> type) {
                nulls.incrementAndGet();
                return null;
            }
        };
        if (none.get(Short.class) != null || none.get(Short.class) != null || nulls.get() != 1) failed.add("null " + nulls);
        // An exception from computeValue is get's, and nothing is recorded: the next get computes again.
        final AtomicInteger tries = new AtomicInteger();
        ClassValue<String> throwing = new ClassValue<String>() {
            @Override
            protected String computeValue(Class<?> type) {
                if (tries.incrementAndGet() == 1) throw new IllegalStateException("first");
                return "second";
            }
        };
        String thrown = "nothing";
        try {
            throwing.get(Byte.class);
        } catch (IllegalStateException e) {
            thrown = e.getMessage();
        }
        if (!"first".equals(thrown) || !"second".equals(throwing.get(Byte.class)) || tries.get() != 2) failed.add("throw " + thrown + " " + tries);
        // A null class: NullPointerException, as OpenJDK's.
        int npe = 0;
        try {
            one.get(null);
        } catch (NullPointerException e) {
            npe++;
        }
        try {
            one.remove(null);
        } catch (NullPointerException e) {
            npe++;
        }
        if (npe != 2) failed.add("null-class " + npe);
        race(failed);
        lateLoses(failed);
        staleThrownAway(failed);
        // The app's loader still makes proxies, with the values of its classes kept beside its proxies' cache.
        InvocationHandler h = (proxy, m, args) -> "proxied";
        CharSequence p = (CharSequence) Proxy.newProxyInstance(Main.class.getClassLoader(), new Class<?>[] { CharSequence.class }, h);
        if (!"proxied".equals(p.toString()) || one.get(p.getClass()) == null || one.get(Main.class) != first[types.length - 1]) failed.add("proxy");
        return String.join(", ", failed);
    }

    /** Whether the class's loader keeps its values: a map in the loader's proxyCache that has the class. */
    private static boolean keptByLoader(Class<?> c) throws ReflectiveOperationException {
        java.lang.reflect.Field f = ClassLoader.class.getDeclaredField("proxyCache");
        f.setAccessible(true);
        java.util.Map<?, ?> cache = (java.util.Map<?, ?>) f.get(c.getClassLoader());
        synchronized (cache) {
            for (Object v : cache.values()) if (v instanceof java.util.Map && ((java.util.Map<?, ?>) v).containsKey(c)) return true;
        }
        return false;
    }

    /** Two threads asking at once, both computing (each waits for the other to begin): both get the one value installed first. */
    private static void race(List<String> failed) throws InterruptedException {
        final CountDownLatch both = new CountDownLatch(2);
        final AtomicInteger computed = new AtomicInteger();
        final ClassValue<Object> racing = new ClassValue<Object>() {
            @Override
            protected Object computeValue(Class<?> type) {
                both.countDown();
                try {
                    both.await(WAIT, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                computed.incrementAndGet();
                return new Object();
            }
        };
        final Object[] got = new Object[2];
        Thread[] threads = new Thread[2];
        for (int i = 0; i < 2; i++) {
            final int k = i;
            threads[i] = new Thread(() -> got[k] = racing.get(Thread.class), "class-value-" + i);
            threads[i].start();
        }
        for (Thread t : threads) t.join(WAIT * 2000L);
        if (computed.get() != 2 || got[0] == null || got[0] != got[1] || racing.get(Thread.class) != got[0] || computed.get() != 2)
            failed.add("race computed=" + computed + " same=" + (got[0] != null && got[0] == got[1]));
    }

    /** A thread computing while another installs a value: its own is thrown away, and it gets the one installed. */
    private static void lateLoses(List<String> failed) throws InterruptedException {
        final CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();
        final ClassValue<String> late = new ClassValue<String>() {
            @Override
            protected String computeValue(Class<?> type) {
                int n = calls.incrementAndGet();
                if (n == 1) {
                    in.countDown();
                    try {
                        go.await(WAIT, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return "v" + n;
            }
        };
        final AtomicReference<String> slowGot = new AtomicReference<>();
        Thread slow = new Thread(() -> slowGot.set(late.get(Double.class)), "class-value-late");
        slow.start();
        in.await(WAIT, TimeUnit.SECONDS);
        String mine = late.get(Double.class);
        go.countDown();
        slow.join(WAIT * 1000L);
        if (!"v2".equals(mine) || !"v2".equals(slowGot.get()) || !"v2".equals(late.get(Double.class)) || calls.get() != 2)
            failed.add("late mine=" + mine + " slow=" + slowGot.get() + " calls=" + calls);
    }

    /**
     * A thread computing while another installs a value and a third removes it: what it computed may be stale, and is
     * thrown away; it computes again, and that value is installed (OpenJDK's discard and retry).
     */
    private static void staleThrownAway(List<String> failed) throws InterruptedException {
        final CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();
        final ClassValue<String> stale = new ClassValue<String>() {
            @Override
            protected String computeValue(Class<?> type) {
                int n = calls.incrementAndGet();
                if (n == 1) {
                    in.countDown();
                    try {
                        go.await(WAIT, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return "v" + n;
            }
        };
        final AtomicReference<String> slowGot = new AtomicReference<>();
        Thread slow = new Thread(() -> slowGot.set(stale.get(Float.class)), "class-value-stale");
        slow.start();
        in.await(WAIT, TimeUnit.SECONDS);
        String mine = stale.get(Float.class);
        stale.remove(Float.class);
        go.countDown();
        slow.join(WAIT * 1000L);
        if (!"v2".equals(mine) || !"v3".equals(slowGot.get()) || !"v3".equals(stale.get(Float.class)) || calls.get() != 3)
            failed.add("stale mine=" + mine + " slow=" + slowGot.get() + " calls=" + calls);
    }
}
