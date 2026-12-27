package android.text.method;

import android.text.Editable;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.Spanned;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;

/**
 * Which of Shift, Alt and Sym are held as a text is typed, and which are locked, kept with the text itself as spans: by them an arrow key held
 * with Shift selects (ArrowKeyMovementMethod). As Android's: a key goes down (PRESSED) and up; on a keyboard whose modifiers toggle it then
 * holds for the next key (RELEASED), or for all of them after a second press (LOCKED). The same as bits of a long for input methods.
 */
public abstract class MetaKeyKeyListener {
    public static final int META_SHIFT_ON = 1, META_ALT_ON = 2, META_SYM_ON = 4, META_CAP_LOCKED = 256, META_ALT_LOCKED = 512, META_SYM_LOCKED = 1024;
    public static final int META_SELECTING = 2048;

    private static final Object CAP = new NoCopySpan.Concrete(), ALT = new NoCopySpan.Concrete(), SYM = new NoCopySpan.Concrete(), SELECTING = new NoCopySpan.Concrete();
    private static final Object[] ALL = { CAP, ALT, SYM, SELECTING };
    private static final int PRESSED = Spanned.SPAN_MARK_MARK | 1 << Spanned.SPAN_USER_SHIFT, RELEASED = Spanned.SPAN_MARK_MARK | 2 << Spanned.SPAN_USER_SHIFT,
            USED = Spanned.SPAN_MARK_MARK | 3 << Spanned.SPAN_USER_SHIFT, LOCKED = Spanned.SPAN_MARK_MARK | 4 << Spanned.SPAN_USER_SHIFT;

    private static Object spanOf(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return CAP;
            case KeyEvent.KEYCODE_ALT_LEFT: case KeyEvent.KEYCODE_ALT_RIGHT: case KeyEvent.KEYCODE_NUM: return ALT;
            case KeyEvent.KEYCODE_SYM: return SYM;
            default: return null;
        }
    }
    private static Object spanOfMeta(int meta) { return meta == META_SHIFT_ON ? CAP : meta == META_ALT_ON ? ALT : meta == META_SYM_ON ? SYM : meta == META_SELECTING ? SELECTING : null; }
    private static boolean toggles(KeyEvent e) { return e.getKeyCharacterMap().getModifierBehavior() == KeyCharacterMap.MODIFIER_BEHAVIOR_CHORDED_OR_TOGGLED; }

    public boolean onKeyDown(View v, Editable c, int code, KeyEvent e) {
        Object what = spanOf(code);
        if (what == null) return false;
        int state = c.getSpanFlags(what);
        if (state == RELEASED) c.setSpan(what, 0, 0, LOCKED);
        else if (state == LOCKED) c.removeSpan(what);
        else if (state != PRESSED && state != USED) c.setSpan(what, 0, 0, PRESSED);   /* (else it repeats) */
        return true;
    }
    public boolean onKeyUp(View v, Editable c, int code, KeyEvent e) {
        Object what = spanOf(code);
        if (what == null) return false;
        int state = c.getSpanFlags(what);
        if (!toggles(e) || state == USED) c.removeSpan(what);
        else if (state == PRESSED) c.setSpan(what, 0, 0, RELEASED);
        return true;
    }
    public static void startSelecting(View v, Spannable c) { c.setSpan(SELECTING, 0, 0, PRESSED); }
    public static void stopSelecting(View v, Spannable c) { c.removeSpan(SELECTING); }
    public void clearMetaKeyState(View v, Editable c, int states) { clearMetaKeyState(c, states); }
    public static void clearMetaKeyState(Editable c, int states) {
        for (int meta : new int[] { META_SHIFT_ON, META_ALT_ON, META_SYM_ON, META_SELECTING }) if ((states & meta) != 0) c.removeSpan(spanOfMeta(meta));
    }
    public static void resetMetaState(Spannable t) { for (Object what : ALL) t.removeSpan(what); }
    /** A key was typed: what was held is used, what was released is over. */
    public static void adjustMetaAfterKeypress(Spannable c) {
        for (Object what : ALL) {
            if (what == SELECTING) continue;
            int state = c.getSpanFlags(what);
            if (state == PRESSED) c.setSpan(what, 0, 0, USED);
            else if (state == RELEASED) c.removeSpan(what);
        }
    }
    protected static void resetLockedMeta(Spannable c) { for (Object what : ALL) if (c.getSpanFlags(what) == LOCKED) c.removeSpan(what); }

    private static int active(CharSequence t, Object what, int on, int locked) {
        int state = t instanceof Spanned ? ((Spanned) t).getSpanFlags(what) : 0;
        return state == LOCKED ? locked : state != 0 ? on : 0;
    }
    public static int getMetaState(CharSequence t) {
        return active(t, CAP, META_SHIFT_ON, META_CAP_LOCKED) | active(t, ALT, META_ALT_ON, META_ALT_LOCKED) | active(t, SYM, META_SYM_ON, META_SYM_LOCKED)
                | active(t, SELECTING, META_SELECTING, META_SELECTING);
    }
    /** 0, 1 where it is held or 2 where it is locked. */
    public static int getMetaState(CharSequence t, int meta) { Object what = spanOfMeta(meta); return what == null ? 0 : active(t, what, 1, 2); }
    public static int getMetaState(CharSequence t, KeyEvent e) { return toggles(e) ? e.getMetaState() | getMetaState(t) : e.getMetaState(); }
    public static int getMetaState(CharSequence t, int meta, KeyEvent e) {
        int state = getMetaState(t, e);
        return meta == META_SELECTING ? (state & META_SELECTING) != 0 ? 1 : 0 : getMetaState((long) state, meta);
    }
    public static boolean isMetaTracker(CharSequence t, Object what) { return what == CAP || what == ALT || what == SYM || what == SELECTING; }
    public static boolean isSelectingMetaTracker(CharSequence t, Object what) { return what == SELECTING; }

    /* The same in a long: for Shift (1), Alt (2) and Sym (4) the bit itself, and above it by so many: locked, used, pressed, released. */
    private static final int LOCK = 8, USE = 32, PRESS = 40, RELEASE = 48;
    private static final int[] METAS = { META_SHIFT_ON, META_ALT_ON, META_SYM_ON };
    private static long mask(int meta) { long m = meta; return m | m << LOCK | m << USE | m << PRESS | m << RELEASE; }
    private static boolean has(long state, int meta, int what) { return (state & (long) meta << what) != 0; }
    private static int metaOf(int code) { Object what = spanOf(code); return what == CAP ? META_SHIFT_ON : what == ALT ? META_ALT_ON : what == SYM ? META_SYM_ON : 0; }
    public static int getMetaState(long state) { return (int) (state & (META_SHIFT_ON | META_ALT_ON | META_SYM_ON | META_CAP_LOCKED | META_ALT_LOCKED | META_SYM_LOCKED)); }
    public static int getMetaState(long state, int meta) {
        if (meta != META_SHIFT_ON && meta != META_ALT_ON && meta != META_SYM_ON) return 0;
        return has(state, meta, LOCK) ? 2 : (state & meta) != 0 ? 1 : 0;
    }
    public static long handleKeyDown(long state, int code, KeyEvent e) {
        int meta = metaOf(code);
        if (meta == 0 || has(state, meta, PRESS)) return state;
        if (has(state, meta, RELEASE)) return state & ~mask(meta) | meta | (long) meta << LOCK;
        if (has(state, meta, USE)) return state;
        return has(state, meta, LOCK) ? state & ~mask(meta) : state | meta | (long) meta << PRESS;
    }
    public static long handleKeyUp(long state, int code, KeyEvent e) {
        int meta = metaOf(code);
        if (meta == 0) return state;
        if (!toggles(e) || has(state, meta, USE)) return state & ~mask(meta);
        return has(state, meta, PRESS) ? state | meta | (long) meta << RELEASE : state;
    }
    public static long adjustMetaAfterKeypress(long state) {
        for (int meta : METAS) {
            if (has(state, meta, PRESS)) state = state & ~mask(meta) | meta | (long) meta << USE;
            else if (has(state, meta, RELEASE)) state &= ~mask(meta);
        }
        return state;
    }
    public static long resetLockedMeta(long state) { for (int meta : METAS) if (has(state, meta, LOCK)) state &= ~mask(meta); return state; }
    public long clearMetaKeyState(long state, int which) { for (int meta : METAS) if ((which & meta) != 0 && has(state, meta, LOCK)) state &= ~mask(meta); return state; }
}
