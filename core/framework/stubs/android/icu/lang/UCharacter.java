package android.icu.lang;

/** Compile-only: what megler.Backspace and android.text ask of libcore's own. */
public final class UCharacter {
    private UCharacter() {}
    public static boolean hasBinaryProperty(int ch, int property) { throw new RuntimeException("stub"); }
    public static int getCombiningClass(int ch) { throw new RuntimeException("stub"); }
    public static int getIntPropertyValue(int ch, int type) { throw new RuntimeException("stub"); }
    public static int getMirror(int ch) { throw new RuntimeException("stub"); }
    public interface JoiningType {
        int NON_JOINING = 0, JOIN_CAUSING = 1, DUAL_JOINING = 2, LEFT_JOINING = 3, RIGHT_JOINING = 4, TRANSPARENT = 5;
    }
    public interface LineBreak {
        int OPEN_PUNCTUATION = 20, QUOTATION = 23;
    }
    public interface WordBreak {
        int MIDLETTER = 4, MIDNUMLET = 11, SINGLE_QUOTE = 15;
    }
}
