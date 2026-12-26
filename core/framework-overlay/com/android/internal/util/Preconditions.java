// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it): what Android's own
// classes taken in here (android.database.sqlite) check their arguments with.
package com.android.internal.util;

public class Preconditions {
    private Preconditions() {}
    public static void checkArgument(boolean right) { if (!right) throw new IllegalArgumentException(); }
    public static void checkArgument(boolean right, Object said) { if (!right) throw new IllegalArgumentException(String.valueOf(said)); }
    public static void checkArgument(boolean right, String said, Object... with) { if (!right) throw new IllegalArgumentException(String.format(said, with)); }
    public static int checkArgumentNonnegative(int value, String said) { if (value < 0) throw new IllegalArgumentException(said); return value; }
    public static int checkArgumentNonnegative(int value) { if (value < 0) throw new IllegalArgumentException(); return value; }
    public static <T> T checkNotNull(T it) { if (it == null) throw new NullPointerException(); return it; }
    public static <T> T checkNotNull(T it, Object said) { if (it == null) throw new NullPointerException(String.valueOf(said)); return it; }
}
