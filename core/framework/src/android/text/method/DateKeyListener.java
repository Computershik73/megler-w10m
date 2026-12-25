package android.text.method;
public class DateKeyListener extends NumberKeyListener {
    public static final char[] CHARACTERS = "0123456789/-.".toCharArray();
    public DateKeyListener() {} public DateKeyListener(java.util.Locale l) {}
    private static DateKeyListener sInstance;
    /** The one there is, as Android keeps it: a field told the same input type again has the same listener. */
    public static synchronized DateKeyListener getInstance() { if (sInstance == null) sInstance = new DateKeyListener(); return sInstance; }
    public static DateKeyListener getInstance(java.util.Locale l) { return getInstance(); }
    protected char[] getAcceptedChars() { return CHARACTERS; }
    public int getInputType() { return android.text.InputType.TYPE_CLASS_DATETIME | android.text.InputType.TYPE_DATETIME_VARIATION_DATE; }
}
