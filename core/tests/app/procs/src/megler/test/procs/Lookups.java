package megler.test.procs;

import java.lang.reflect.Method;

/**
 * Class lookups by name through the class loader of the process it runs in (FarService: megler.ServiceClassLoader in ":far"
 * run from the launcher, as Google Play services' classes are in an app that hosts them). First a class of the APK nothing
 * named yet, asked of the loader's findLoadedClass: a runtime that walks the loader itself, a PathClassLoader's way (ART for
 * a PathClassLoader, and for megler.ServiceClassLoader since tools/android9-art/patch-art.py "svcloader"), defines it there
 * and answers it; one that does not, null. Then the first lookups of the APK's 100 classes C0..C99 by name, timed: each, where
 * the runtime does not walk the loader, a call of its loadClass in Java past a ClassNotFoundException of the platform's.
 */
final class Lookups {
    private Lookups() {}

    static String probe(ClassLoader own) {
        String walk;
        try {
            Method m = ClassLoader.class.getDeclaredMethod("findLoadedClass", String.class);
            m.setAccessible(true);
            walk = m.invoke(own, Lookups.class.getName() + "$Unnamed") != null ? "found" : "none";
        } catch (Throwable t) {
            walk = "error " + t.getClass().getSimpleName();
        }
        int found = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            try {
                if (Class.forName(Lookups.class.getName() + "$C" + i, false, own) != null) found++;
            } catch (Throwable t) {
                // (counted as not found)
            }
        }
        long us = (System.nanoTime() - t0) / 1000;
        return "walk=" + walk + " found=" + found + " us=" + us;
    }

    /* Named only by the string above. */
    static final class Unnamed {}

    /* The classes looked up by name. */
    static final class C0 {}
    static final class C1 {}
    static final class C2 {}
    static final class C3 {}
    static final class C4 {}
    static final class C5 {}
    static final class C6 {}
    static final class C7 {}
    static final class C8 {}
    static final class C9 {}
    static final class C10 {}
    static final class C11 {}
    static final class C12 {}
    static final class C13 {}
    static final class C14 {}
    static final class C15 {}
    static final class C16 {}
    static final class C17 {}
    static final class C18 {}
    static final class C19 {}
    static final class C20 {}
    static final class C21 {}
    static final class C22 {}
    static final class C23 {}
    static final class C24 {}
    static final class C25 {}
    static final class C26 {}
    static final class C27 {}
    static final class C28 {}
    static final class C29 {}
    static final class C30 {}
    static final class C31 {}
    static final class C32 {}
    static final class C33 {}
    static final class C34 {}
    static final class C35 {}
    static final class C36 {}
    static final class C37 {}
    static final class C38 {}
    static final class C39 {}
    static final class C40 {}
    static final class C41 {}
    static final class C42 {}
    static final class C43 {}
    static final class C44 {}
    static final class C45 {}
    static final class C46 {}
    static final class C47 {}
    static final class C48 {}
    static final class C49 {}
    static final class C50 {}
    static final class C51 {}
    static final class C52 {}
    static final class C53 {}
    static final class C54 {}
    static final class C55 {}
    static final class C56 {}
    static final class C57 {}
    static final class C58 {}
    static final class C59 {}
    static final class C60 {}
    static final class C61 {}
    static final class C62 {}
    static final class C63 {}
    static final class C64 {}
    static final class C65 {}
    static final class C66 {}
    static final class C67 {}
    static final class C68 {}
    static final class C69 {}
    static final class C70 {}
    static final class C71 {}
    static final class C72 {}
    static final class C73 {}
    static final class C74 {}
    static final class C75 {}
    static final class C76 {}
    static final class C77 {}
    static final class C78 {}
    static final class C79 {}
    static final class C80 {}
    static final class C81 {}
    static final class C82 {}
    static final class C83 {}
    static final class C84 {}
    static final class C85 {}
    static final class C86 {}
    static final class C87 {}
    static final class C88 {}
    static final class C89 {}
    static final class C90 {}
    static final class C91 {}
    static final class C92 {}
    static final class C93 {}
    static final class C94 {}
    static final class C95 {}
    static final class C96 {}
    static final class C97 {}
    static final class C98 {}
    static final class C99 {}
}
