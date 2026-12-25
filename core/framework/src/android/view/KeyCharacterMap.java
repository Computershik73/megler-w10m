package android.view;

/**
 * What a device's keys type, as Android's Generic.kcm has it for a US keyboard: each key's label, its character alone, with
 * Shift (or Caps Lock), and the number it stands for; the number pad's digits with Num Lock only. Every device has this map
 * here (Android's virtual keyboard's Virtual.kcm is the same for these keys). getEvents gives the keys that type a text.
 * There were letters, digits and six signs, no shifted signs, no label or number, and getEvents gave nothing.
 * With Ctrl, Alt or Meta a key types nothing: Ctrl+Z typed a z into the field, and Ctrl+B a b.
 */
public class KeyCharacterMap implements android.os.Parcelable {
    public static final int VIRTUAL_KEYBOARD = -1, FULL = 4;
    public static final int NUMERIC = 1, PREDICTIVE = 2, ALPHA = 3, SPECIAL_FUNCTION = 5, BUILT_IN_KEYBOARD = 0;
    public static final int COMBINING_ACCENT = -2147483648;
    public static final int COMBINING_ACCENT_MASK = 2147483647;
    public static final char HEX_INPUT = (char) 61184;
    public static final char PICKER_DIALOG_INPUT = (char) 61185;
    public static final int MODIFIER_BEHAVIOR_CHORDED = 0;
    public static final int MODIFIER_BEHAVIOR_CHORDED_OR_TOGGLED = 1;
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.KeyCharacterMap.class);

    /* Per key code: label, base, shifted (0 none); the number pad's digit keys type only with Num Lock (NUM_LOCK_ONLY). */
    private static final char[] LABEL = new char[KeyEvent.LAST_KEYCODE + 1], BASE = new char[LABEL.length], SHIFT = new char[LABEL.length],
        NUMBER = new char[LABEL.length];
    private static final boolean[] NUM_LOCK_ONLY = new boolean[LABEL.length];
    private static void key(int code, char label, char base, char shift) { LABEL[code] = label; BASE[code] = base; SHIFT[code] = shift; }
    static {
        for (int i = 0; i < 26; i++) key(KeyEvent.KEYCODE_A + i, (char) ('A' + i), (char) ('a' + i), (char) ('A' + i));
        String shifted = ")!@#$%^&*(";
        for (int i = 0; i < 10; i++) { key(KeyEvent.KEYCODE_0 + i, (char) ('0' + i), (char) ('0' + i), shifted.charAt(i)); NUMBER[KeyEvent.KEYCODE_0 + i] = (char) ('0' + i); }
        for (int i = 0; i < 10; i++) { key(KeyEvent.KEYCODE_NUMPAD_0 + i, (char) ('0' + i), (char) ('0' + i), (char) ('0' + i)); NUM_LOCK_ONLY[KeyEvent.KEYCODE_NUMPAD_0 + i] = true; NUMBER[KeyEvent.KEYCODE_NUMPAD_0 + i] = (char) ('0' + i); }
        key(KeyEvent.KEYCODE_NUMPAD_DOT, '.', '.', '.'); NUM_LOCK_ONLY[KeyEvent.KEYCODE_NUMPAD_DOT] = true;
        key(KeyEvent.KEYCODE_NUMPAD_DIVIDE, '/', '/', '/'); key(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, '*', '*', '*');
        key(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, '-', '-', '-'); key(KeyEvent.KEYCODE_NUMPAD_ADD, '+', '+', '+');
        key(KeyEvent.KEYCODE_NUMPAD_COMMA, ',', ',', ','); key(KeyEvent.KEYCODE_NUMPAD_EQUALS, '=', '=', '=');
        key(KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN, '(', '(', '('); key(KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN, ')', ')', ')');
        key(KeyEvent.KEYCODE_NUMPAD_ENTER, '\0', '\n', '\n');
        key(KeyEvent.KEYCODE_SPACE, ' ', ' ', ' '); key(KeyEvent.KEYCODE_ENTER, '\0', '\n', '\n'); key(KeyEvent.KEYCODE_TAB, '\0', '\t', '\t');
        key(KeyEvent.KEYCODE_COMMA, ',', ',', '<'); key(KeyEvent.KEYCODE_PERIOD, '.', '.', '>'); key(KeyEvent.KEYCODE_SLASH, '/', '/', '?');
        key(KeyEvent.KEYCODE_SEMICOLON, ';', ';', ':'); key(KeyEvent.KEYCODE_APOSTROPHE, '\'', '\'', '"');
        key(KeyEvent.KEYCODE_LEFT_BRACKET, '[', '[', '{'); key(KeyEvent.KEYCODE_RIGHT_BRACKET, ']', ']', '}');
        key(KeyEvent.KEYCODE_BACKSLASH, '\\', '\\', '|'); key(KeyEvent.KEYCODE_GRAVE, '`', '`', '~');
        key(KeyEvent.KEYCODE_MINUS, '-', '-', '_'); key(KeyEvent.KEYCODE_EQUALS, '=', '=', '+');
        key(KeyEvent.KEYCODE_AT, '@', '@', '@'); key(KeyEvent.KEYCODE_PLUS, '+', '+', '+');
        key(KeyEvent.KEYCODE_STAR, '*', '*', '*'); NUMBER[KeyEvent.KEYCODE_STAR] = '*';
        key(KeyEvent.KEYCODE_POUND, '#', '#', '#'); NUMBER[KeyEvent.KEYCODE_POUND] = '#';
    }

    private final int mDeviceId;
    private KeyCharacterMap(int deviceId) { mDeviceId = deviceId; }
    public static KeyCharacterMap load(int id) { return new KeyCharacterMap(id); }
    /** Whether any device has the key (InputManager.deviceHasKeys). */
    public static boolean deviceHasKey(int code) { return deviceHasKeys(new int[] { code })[0]; }
    public static boolean[] deviceHasKeys(int[] codes) { return new android.hardware.input.InputManager().deviceHasKeys(codes); }
    public int getKeyboardType() { return FULL; }
    /** A full keyboard's: Shift, Ctrl and Alt go for the keys pressed while they are held, and for none after them. */
    public int getModifierBehavior() { return MODIFIER_BEHAVIOR_CHORDED; }

    private static boolean valid(int code) { return code > 0 && code < LABEL.length; }
    /**
     * The character the key types with that meta state, as Android's: Shift and Caps Lock shift a letter, Shift a sign; 0 for none, and with Ctrl, Alt or
     * Meta, for which the map has nothing (KeyCharacterMap::matchesMetaState wants these exactly as they are held). (Not here: the accents that Alt with
     * C, E, I, N, S and U gives.)
     */
    public int get(int code, int meta) {
        if (!valid(code)) return 0;
        meta = KeyEvent.normalizeMetaState(meta);
        if ((meta & (KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON | KeyEvent.META_META_ON)) != 0) return 0;
        if (NUM_LOCK_ONLY[code] && (meta & KeyEvent.META_NUM_LOCK_ON) == 0) return 0;
        boolean shift = (meta & KeyEvent.META_SHIFT_ON) != 0;
        boolean letter = code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z;
        if (letter && (meta & KeyEvent.META_CAPS_LOCK_ON) != 0) shift = !shift;
        return shift ? SHIFT[code] : BASE[code];
    }
    public char getDisplayLabel(int code) { return valid(code) ? LABEL[code] : '\0'; }
    public char getNumber(int code) { return valid(code) ? NUMBER[code] : '\0'; }
    public char getMatch(int code, char[] chars) { return getMatch(code, chars, 0); }
    /** The first of `chars` the key types with any meta state, the one it types with `meta` preferred. */
    public char getMatch(int code, char[] chars, int meta) {
        if (chars == null) throw new IllegalArgumentException("chars must not be null.");
        if (!valid(code)) return '\0';
        int preferred = get(code, meta);
        for (char c : chars) if (preferred != 0 && c == preferred) return c;
        for (char c : chars) if (c != 0 && (c == BASE[code] || c == SHIFT[code])) return c;
        return '\0';
    }
    public boolean isPrintingKey(int code) {
        switch (Character.getType(getDisplayLabel(code))) {
            case Character.SPACE_SEPARATOR: case Character.LINE_SEPARATOR: case Character.PARAGRAPH_SEPARATOR: case Character.CONTROL: case Character.FORMAT: return false;
            default: return true;
        }
    }
    @Deprecated public boolean getKeyData(int code, KeyData d) {
        if (d == null || d.meta == null || d.meta.length < KeyData.META_LENGTH) throw new IllegalArgumentException("results.meta.length must be >= " + KeyData.META_LENGTH);
        char label = getDisplayLabel(code);
        if (label == 0) return false;
        d.displayLabel = label;
        d.number = getNumber(code);
        d.meta[0] = (char) get(code, 0);
        d.meta[1] = (char) get(code, KeyEvent.META_SHIFT_ON);
        d.meta[2] = (char) get(code, KeyEvent.META_ALT_ON);
        d.meta[3] = (char) get(code, KeyEvent.META_ALT_ON | KeyEvent.META_SHIFT_ON);
        return true;
    }
    /**
     * The key events that type `chars` on this map, Shift pressed around each shifted one (its own down and up, as Android
     * gives them), all of the virtual keyboard's; null where one character has no key.
     */
    public KeyEvent[] getEvents(char[] chars) {
        if (chars == null) throw new IllegalArgumentException("chars must not be null.");
        java.util.ArrayList<KeyEvent> out = new java.util.ArrayList<>();
        long t = android.os.SystemClock.uptimeMillis();
        for (char c : chars) {
            int code = 0;
            boolean shift = false;
            for (int k = 1; k < LABEL.length && code == 0; k++) {
                if (NUM_LOCK_ONLY[k]) continue;
                if (BASE[k] == c) code = k;
                else if (SHIFT[k] == c) { code = k; shift = true; }
            }
            if (code == 0) return null;
            int meta = shift ? KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON : 0;
            if (shift) out.add(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta, mDeviceId, 0));
            out.add(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta, mDeviceId, 0));
            out.add(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta, mDeviceId, 0));
            if (shift) out.add(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0, mDeviceId, 0));
        }
        return out.toArray(new KeyEvent[0]);
    }
    /* Accents: the dead keys of a US map are none, and these are Android's combinations of the common ones. */
    private static final String ACCENTS = "̀́̂̃̈", GRAVE = "aeiouAEIOU", GRAVED = "àèìòùÀÈÌÒÙ",
        ACUTED = "áéíóúÁÉÍÓÚ", CIRCED = "âêîôûÂÊÎÔÛ",
        TILDE = "anoANO", TILDED = "ãñõÃÑÕ", UMLAUTED = "äëïöüÄËÏÖÜ";
    /** The character an accent (a combining one, or its spacing form) and a letter make together, as Android's; 0 for none. */
    public static int getDeadChar(int accent, int c) {
        if (c == accent || c == ' ') return accent;
        int a = ACCENTS.indexOf(accent);
        if (a < 0) a = "`´^~¨".indexOf(accent);
        if (a < 0) return 0;
        if (a == 3) { int i = TILDE.indexOf(c); return i < 0 ? 0 : TILDED.charAt(i); }
        int i = GRAVE.indexOf(c);
        if (i < 0) return 0;
        return (a == 0 ? GRAVED : a == 1 ? ACUTED : a == 2 ? CIRCED : UMLAUTED).charAt(i);
    }
    public static int getCombiningChar(int c) {
        int i = "`´^~¨".indexOf(c);
        return i < 0 ? 0 : ACCENTS.charAt(i);
    }
    public int describeContents() { return 0; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static android.view.KeyCharacterMap load(java.lang.String p0, java.lang.String p1) { return null; }
    public static android.view.KeyCharacterMap obtainEmptyMap(int p0) { return null; }
    public android.view.KeyCharacterMap.FallbackAction getFallbackAction(int p0, int p1) { return null; }
    public int getMappedKeyOrDefault(int p0, int p1) { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class FallbackAction {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public int keyCode;
        public int metaState;
        public static android.view.KeyCharacterMap.FallbackAction obtain() { return new FallbackAction(); }
        public void recycle() {}
        protected FallbackAction() {}
    }
    public static class KeyData {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final int META_LENGTH = 4;
        public char displayLabel;
        public char[] meta = new char[META_LENGTH];
        public char number;
        public KeyData() {}
    }
    public static class UnavailableException extends android.util.AndroidRuntimeException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public UnavailableException(java.lang.String p0) { super(p0); }
        UnavailableException() { this((java.lang.String) null); }
    }
    // ---- end of generated nested classes
}
