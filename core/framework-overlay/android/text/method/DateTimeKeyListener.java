// Overlay of core/framework/gen-src/android/text/method/DateTimeKeyListener.java, which was signatures alone: a field for a date
// with its time (inputType="datetime") accepts what Android's does, of what is typed and of what is pasted.
package android.text.method;

public class DateTimeKeyListener extends NumberKeyListener {
    public static final char[] CHARACTERS = "0123456789amp:/- ".toCharArray();
    private static DateTimeKeyListener sInstance;
    public DateTimeKeyListener() {}
    public DateTimeKeyListener(java.util.Locale l) {}
    /** The one there is, as Android keeps it. */
    public static synchronized DateTimeKeyListener getInstance() { if (sInstance == null) sInstance = new DateTimeKeyListener(); return sInstance; }
    public static DateTimeKeyListener getInstance(java.util.Locale l) { return getInstance(); }
    protected char[] getAcceptedChars() { return CHARACTERS; }
    public int getInputType() { return android.text.InputType.TYPE_CLASS_DATETIME | android.text.InputType.TYPE_DATETIME_VARIATION_NORMAL; }
}
