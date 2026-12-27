package android.icu.lang;

/** Compile-only: what megler.Backspace and android.text ask of libcore's own. */
public final class UCharacter {
    private UCharacter() {}
    public static boolean hasBinaryProperty(int ch, int property) { throw new RuntimeException("stub"); }
    public static int getCombiningClass(int ch) { throw new RuntimeException("stub"); }
    public static int getIntPropertyValue(int ch, int type) { throw new RuntimeException("stub"); }
    public static int getMirror(int ch) { throw new RuntimeException("stub"); }
}
