// Overlay of core/framework/src/megler/InputMethods.java (tools/build-framework.sh).
// It differs in what deliverPending writes in the log. What it does with the keyboard's text is the original's, moved
// unchanged into apply().
//
// Why. On the phone typed text has never been seen to reach a field, and the shell's log can only say that the text left
// the shell (megler_text_commit, megler_text_key). Once per run the first thing the keyboard sends now says where it went:
// - which view has the focus (its class, or none), and whether it gave an input connection;
// - for a text view, its text's length before and after, so it shows whether the commit was applied. The text itself is
//   never written.
// After that a line is written only when something changes: when text arrives while no view has the focus, or while the
// focused view has no input connection, and when text reaches a field again.
// And, for a password field the keyboard typed into, whether the field holds what the keyboard typed, when the field is
// left or its Enter pressed: the lengths and yes or no, never the characters. Facebook said a password was wrong that the
// user had typed right; with the dots in its field nobody could see what it held.
//
// And it differs in how the host is asked for the keyboard (ask). The original calls Native.showKeyboard for every show
// and every restart alike, so the host could not tell the field it already serves, asked for once more -- a touch of the
// field that has the focus (twice: the touch and its click), an app's showSoftInput -- from a field to begin afresh in,
// and began afresh each time. A keyboard that was composing (Chinese, Japanese: the letters typed stand in the field until
// the characters are chosen for them) lost what it composed there: it stayed in the field as typed (issue #7 of
// megler-w10m). Now a show for the connection the host was last asked for, of the same kind, while the keyboard is up
// and the field's selection and length are as the keyboard left them, is Native.showKeyboardAgain, and the host leaves
// its keyboard alone. Anything else is showKeyboard as before: another field; a restart (the app set the text or the
// kind, which makes a new connection, as Android's restartInput does); a cursor the user or the app moved (Android tells
// its keyboard by updateSelection, which ends a composition too; here the keyboard's next replacement would count its
// Backspaces from the wrong place); a view that is no TextView, whose selection is not known here; the keyboard closed or
// sent away since.
//
// And a restart of the field the keyboard is up for, whose text and cursor are as the keyboard left them once the app is
// done (asked a turn of the message loop later, when the app has put its cursor back), is Native.showKeyboardAgain too:
// the app set its own text back. The Google app's Gemini field (RobinTextInputEditText, 17.6.63) does after every
// character typed: its input controller applies its state to the field, setText of the very text and setSelection, and
// setText restarts the input. Each character began the host's text afresh, so the phone's keyboard was told after every
// letter that the text it typed was gone, and Gemini's typed text came out in reverse on an HP Elite x3 (0.1.0.739) --
// whether this is what reversed it there is not known: no Windows 10 Mobile keyboard can be tried here. The text and the
// cursor are compared whole (the text itself, not only its length), so a restart for text the app changed is afresh.
//
// And what the keyboard types to is what Android's InputMethodManager serves: the view with the focus in the window with the
// focus, or that window itself, whether it edits text or not (serve). As the window gets the focus the keyboard comes, goes or
// stays as its softInputMode says (megler.ViewRoot.keyboardComes): nobody asked, so a search page opened without it, and after
// a dialog with a field had closed what was typed had nowhere to go until the field below was touched. The keyboard moves to
// another field with the focus, and stays for one that lost the focus to none. A view that takes no text gets it as keys, as
// native games ask for the keyboard (ANativeActivity_showSoftInput, a surface's showSoftInput): none came. And it comes only
// for the view it serves, and is sent away only by the window it serves, so what an app asks in vain on Android it does here.
//
// And a connection that has a handler of its own (InputConnection.getHandler, since Android 7) is called on that handler's
// thread, as Android calls it: Chromium's, in a WebView, Chrome and every browser made of it, wants it so, and asks the main
// thread for the text while its own waits. Called on the main thread it ended the app at an Enter typed into a text area
// (an AssertionError in its beginBatchEdit: My Kyivstar's web page, 0.1.0.989), and answered with the text of some time before.
//
// And an input method of the shell's -- one that composes, corrects and asks what stands before the cursor, as BlackBerry 10's --
// edits as Android's own do (megler.h, megler_text_edit; megler.TextState): its edits come in the keyboard's queue, and after each
// thing of that queue it is told what the field holds round its cursor. Nothing of this where the shell has none.
package megler;

import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/**
 * The soft keyboard: the host's keyboard comes up for a focused view that edits text, and what is typed goes to that view's input
 * connection (text committed, backspace as a delete before the cursor, return as the editor action). Text arrives through
 * Native.pollText as a list of strings: "t<text>" commit, "d" delete one, "e" the editor action.
 */
public final class InputMethods {
    /* The window that had the focus last and deals with a keyboard, and what is served in it; the connection to that, its own or (sKeys) one that
       makes keys of what is typed. */
    private static ViewRoot sWindow;
    private static View sFocused;
    private static boolean sKeys;
    private static InputConnection sConn;
    /* Asked for by the app, not only as a window was opened; and to stay whatever comes (InputMethodManager's SHOW_IMPLICIT, SHOW_FORCED). */
    private static boolean sExplicit, sForced;
    private static EditorInfo sInfo;
    private static boolean sShown;
    /* What the log last said of where the keyboard's text goes: 0 nothing yet, 1 into a view's input connection, 2 nowhere for want of a focused view, 3 nowhere for want of an input connection. */
    private static int sSaid;
    /* For a password field: what the keyboard's text and Backspaces make of the text the field had (typed at its end), and whether it was typed into. */
    private static StringBuilder sTyped;
    private static boolean sTypedInto;
    /* What the host was last asked the keyboard for, while that stands (null once the keyboard was sent away or closed): the
       connection and Android's two words about its field; and the field's selection and length as the keyboard last left
       them (a length of -1: no TextView, not known). */
    private static InputConnection sAsked;
    private static int sAskedType, sAskedIme, sLeftStart = -1, sLeftEnd = -1, sLeftLength = -1;
    /* ... the view that connection is of, and the field's text as the keyboard left it (null: not known); and whether a
       restart's asking is waiting for the app's turn to end. */
    private static View sAskedView;
    private static String sLeftText;
    private static boolean sRestartAsk;
    private static android.os.Handler sHandler;
    /* An input method's: how many things of the keyboard's queue were taken; the field's number, another for each asking afresh; what it was last told of the
       cursor, so that what comes of its own edits is not told as the app's; and what it is composing in a text view, which a setText of the same text loses. */
    private static int sTaken, sField;
    private static volatile int sToldStart = -1, sToldEnd = -1;
    private static boolean sApplying, sMoved;
    private static int sComposed = -1;
    private static String sComposing;
    private InputMethods() {}
    private static android.os.Handler handler() { return sHandler != null ? sHandler : (sHandler = new android.os.Handler(android.os.Looper.getMainLooper())); }
    public static View focused() { return sFocused; }
    public static boolean shown() { return sShown; }
    /** Whether what is served takes text, by a connection of its own (InputMethodManager.isAcceptingText). */
    public static boolean accepts() { return sConn != null && !sKeys; }
    /** A window has the focus, and `now` in it is served: whether it is another than the one that had it last. */
    static boolean window(ViewRoot w, View now) {
        boolean another = w != sWindow;
        sWindow = w;
        start(now);
        return another;
    }
    /** The app's windows have lost the focus to another app, or this one is gone: whichever gets it next is another. */
    static void windowGone(ViewRoot w) { if (w == null || w == sWindow) sWindow = null; }
    /** A view of the window got the focus. (One that lost it to none is served on, as on Android, until it leaves its window: gone.) */
    static void focusChanged(ViewRoot w, View now) {
        if (w != sWindow || now == null || now == sFocused && sConn != null) return;
        start(now);
        if (sShown) ask(true);
    }
    /** A view has left its window: nothing is typed to it any more, and unless another is served by the end of the app's turn the keyboard goes. */
    static void gone(View v) {
        if (v != sFocused) return;
        finish();
        handler().post(() -> { if (sFocused == null && sShown) hide(android.view.inputmethod.InputMethodManager.HIDE_NOT_ALWAYS); });
    }
    /** The keyboard as the window that has the focus wants it, once that has been served: here, away (HIDE_NOT_ALWAYS) or as it is. */
    static void windowWants(int how) {
        if (how > 0) show(sFocused, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        else if (how < 0 && sShown) hide(android.view.inputmethod.InputMethodManager.HIDE_NOT_ALWAYS);
        else if (sShown && sConn != null) ask(true);
    }
    private static void start(View v) {
        if (sFocused == v && sConn != null) return;
        if (sConn != null) finishComposing(sConn);
        checkTyped();
        sFocused = v;
        sInfo = new EditorInfo();
        sInfo.packageName = v.getContext().getPackageName();
        sInfo.fieldId = v.getId();
        sConn = v.onCreateInputConnection(sInfo);
        sKeys = sConn == null;
        if (sKeys) sConn = new android.view.inputmethod.BaseInputConnection(v, false);
        sTyped = !sKeys && isPassword(sInfo.inputType) && v instanceof android.widget.TextView ? new StringBuilder(((android.widget.TextView) v).getText()) : null;
        sTypedInto = false;
    }
    private static void finish() { if (sConn != null) finishComposing(sConn); checkTyped(); sConn = null; sFocused = null; }
    /** The handler of a connection that is to be called on another thread than this one; null for one called here. */
    private static android.os.Handler own(InputConnection c) {
        try {
            android.os.Handler h = c.getHandler();
            return h != null && h.getLooper() != android.os.Looper.myLooper() ? h : null;
        } catch (LinkageError e) {
            return null;        // (one made for an Android before 7 has no such method)
        }
    }
    private static void finishComposing(final InputConnection c) {
        android.os.Handler own = own(c);
        if (own != null) own.post(() -> c.finishComposingText());
        else c.finishComposingText();
    }
    public static void restart(View v) {
        if (v != sFocused) return;
        sConn = null;
        start(v);
        if (!sShown || sRestartAsk) return;
        /* The host is asked once the app's turn is over: a setText restarts with the cursor at the start, and the app puts it
           back after (the header says why). */
        sRestartAsk = true;
        handler().post(new Runnable() { public void run() { sRestartAsk = false; if (sShown && sConn != null) ask(true, true); } });
    }
    public static boolean show(View v) { return show(v, 0); }
    /** The keyboard for a view, if it is the one served (InputMethodManager.showSoftInput). */
    public static boolean show(View v, int flags) {
        if (v == null) return false;
        if (!serves(v)) { refused(v); return false; }
        if ((flags & android.view.inputmethod.InputMethodManager.SHOW_FORCED) != 0) sExplicit = sForced = true;
        else if ((flags & android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) == 0) sExplicit = true;
        boolean up = sShown;
        sShown = true;
        ask(up);
        return true;
    }
    public static boolean serves(View v) { return sFocused != null && (v == sFocused || sFocused.checkInputConnectionProxy(v)); }
    private static String sRefused;
    private static void refused(View v) {
        String line = "the keyboard was asked for by " + v.getClass().getName() + (sFocused == null ? " while no window has the focus" : ", and what is typed goes to "
                      + sFocused.getClass().getName()) + ": it does not come, as on Android";
        if (line.equals(sRefused)) return;
        android.util.Log.i("Megler", "keyboard: " + (sRefused = line));
    }
    public static boolean hide() {
        boolean was = sShown;
        /* (Who sent the keyboard away, in a line: in Google's sign-in on the iPad 2 it went the moment it came up, with no word
           of why.) */
        if (was) android.util.Log.i("Megler", "keyboard: sent away by " + callers());
        sShown = sExplicit = sForced = false; sAsked = null; sAskedView = null; Native.showKeyboard(false, 0, 0); return was;
    }
    /** The first frames above this class and the input method manager's, as "Class.method <- Class.method ...". */
    private static String callers() {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String c = e.getClassName();
            if (c.equals(InputMethods.class.getName()) || c.equals("android.view.inputmethod.InputMethodManager")) continue;
            if (n++ > 0) b.append(" <- ");
            b.append(c).append('.').append(e.getMethodName());
            if (n == 6) break;
        }
        return b.toString();
    }
    /** Sent away, unless it was asked for more firmly than the flags allow for (InputMethodManager.HIDE_IMPLICIT_ONLY, HIDE_NOT_ALWAYS). */
    public static boolean hide(int flags) {
        if ((flags & android.view.inputmethod.InputMethodManager.HIDE_IMPLICIT_ONLY) != 0 && (sExplicit || sForced)) return false;
        if ((flags & android.view.inputmethod.InputMethodManager.HIDE_NOT_ALWAYS) != 0 && sForced) return false;
        return hide();
    }
    /** Sent away by a window: the one whose view is served, no other. */
    public static boolean hide(android.os.IBinder window, int flags) { return sFocused != null && window != null && sFocused.getWindowToken() == window && hide(flags); }
    /**
     * The host is asked for its keyboard, for the field being edited (`up`: it was up already, as far as is known here). Once
     * more as it is, when it is up for this very connection and kind and the field's selection and length are as the
     * keyboard left them: what the keyboard is composing is still good. A restart (`restarted`) makes a new connection of the
     * same view: the same so far as the view and its text and cursor are. Afresh otherwise (the header says which and why).
     */
    private static void ask(boolean up) { ask(up, false); }
    private static void ask(boolean up, boolean restarted) {
        int type = sInfo != null ? sInfo.inputType : 1, ime = sInfo != null ? sInfo.imeOptions : 0;
        boolean same = sAsked == sConn || (restarted && sAskedView != null && sAskedView == sFocused);
        boolean again = up && sConn != null && same && sAskedType == type && sAskedIme == ime && asLeft();
        sAsked = sConn; sAskedView = sFocused; sAskedType = type; sAskedIme = ime;
        if (again) { Native.showKeyboardAgain(type, ime); return; }
        /* (What an input method was composing stays as it was typed, as Android's restartInput has it: the next thing it puts in would take its place.) */
        if (sConn != null && TextState.wanted()) {
            boolean was = sApplying;
            sApplying = true;
            finishComposing(sConn);
            sApplying = was;
        }
        left();
        sField++;
        sComposing = null;
        Native.showKeyboard(true, type, ime);
    }
    /**
     * A finger has come up in a text field, and its cursor is where that puts it. Android's text view asks for the keyboard before it moves the cursor: asked for once more as
     * it was, with the field still as the keyboard left it, the host's keyboard went on composing a word at a place the cursor had just left. Where it moved, it is asked afresh.
     */
    public static void touched(View v) {
        if (sShown && sConn != null && v == sFocused && sAsked == sConn && !asLeft()) ask(true);
    }
    /** The edited field's selection, length and text, noted: what the host's keyboard knows of the field from now on. */
    private static void left() {
        if (sFocused instanceof android.widget.TextView) {
            android.widget.TextView t = (android.widget.TextView) sFocused;
            sLeftStart = t.getSelectionStart(); sLeftEnd = t.getSelectionEnd(); sLeftLength = t.length();
            sLeftText = String.valueOf(t.getText());
        } else { sLeftLength = -1; sLeftText = null; }
    }
    /** Whether they are still that. */
    private static boolean asLeft() {
        if (sLeftLength < 0 || !(sFocused instanceof android.widget.TextView)) return false;
        android.widget.TextView t = (android.widget.TextView) sFocused;
        return sLeftStart == t.getSelectionStart() && sLeftEnd == t.getSelectionEnd() && sLeftLength == t.length()
            && sLeftText != null && sLeftText.contentEquals(t.getText());
    }
    /** The host has text for us (an event in the input queue said so). */
    public static void deliverPending() {
        String[] items = Native.pollText();
        if (items == null) return;
        for (String it : items) {
            sTaken++;
            if (it.isEmpty()) continue;
            if (it.charAt(0) == '?' || it.charAt(0) == 'E') { method(it); continue; }
            ViewRoot.imeKeysNow();
            char k = it.charAt(0);
            if (k == 'h') { sShown = sExplicit = sForced = false; sAsked = null; sAskedView = null; tellMethod(null); continue; }   /* the host closed the keyboard */
            int state = sConn == null ? 2 : sKeys ? 3 : 1;
            View target = sFocused;
            int before = state == 1 && state != sSaid ? length(target) : -1;
            final InputConnection conn = sConn;
            final EditorInfo info = sInfo;
            final android.os.Handler own = state == 1 ? own(conn) : null;
            sApplying = true;
            boolean took = own != null ? own.post(() -> apply(conn, info, false, k, it)) : conn != null && apply(conn, info, sKeys, k, it);
            sApplying = false;
            tellMethod(null);
            if (state == 1) typed(k, it);
            if (state != sSaid) tell(state, k, it, target, before, took);
        }
        /* The field is as the keyboard left it now (and as the field's own watchers made that), while it is still the one the
           keyboard is up for -- through a new connection too, when the watchers set the text and so restarted it. */
        if (sAsked != null && (sAsked == sConn || (sAskedView != null && sAskedView == sFocused))) left();
    }
    /** An edit of an input method's ("E<field> <what> <a> <b>\n<text>"), or its question alone ("?"): done, and it is told what the field holds then. */
    private static void method(String it) {
        if (it.charAt(0) == '?') { tellMethod(null); return; }
        int line = it.indexOf('\n');
        String[] n = it.substring(1, line).split(" ");
        final int what = Integer.parseInt(n[1]), a = Integer.parseInt(n[2]), b = Integer.parseInt(n[3]);
        final String text = it.substring(line + 1);
        if (Integer.parseInt(n[0]) != sField || sConn == null || sKeys) { tellMethod(null); return; }
        ViewRoot.imeKeysNow();
        final InputConnection conn = sConn;
        final EditorInfo info = sInfo;
        if (own(conn) != null) { tellMethod(() -> edit(conn, info, what, text, a, b)); return; }
        sApplying = true;
        recompose(conn);
        edit(conn, info, what, text, a, b);
        sApplying = false;
        tellMethod(null);
        if (sSaid != 1) {
            sSaid = 1;
            android.util.Log.i("Megler", "keyboard: an input method's edit goes to " + sFocused.getClass().getName() + ", which has the focus and an input connection");
        }
    }
    /** What megler_text_edit says, on the connection's thread. */
    private static void edit(InputConnection c, EditorInfo info, int what, String text, int a, int b) {
        c.beginBatchEdit();
        switch (what) {
        case 1: c.commitText(text, a); break;
        case 2: c.setComposingText(text, a); break;
        case 3: c.finishComposingText(); break;
        case 4: case 5: {
            Around r = new Around(c, info, null);
            int from = TextState.place(a, r.start, r.before, r.selected, r.after), to = TextState.place(b, r.start, r.before, r.selected, r.after);
            if (what == 4) c.setComposingRegion(from, to);
            else c.setSelection(from, to);
            break;
        }
        case 6: {
            c.finishComposingText();
            int back = a > 0 ? TextState.units(c.getTextBeforeCursor(2 * a, 0), a, true) : 0, on = b > 0 ? TextState.units(c.getTextAfterCursor(2 * b, 0), b, false) : 0;
            if (back > 0 || on > 0) c.deleteSurroundingText(back, on);
            break;
        }
        }
        c.endBatchEdit();
    }
    /** What a field holds round its cursor, asked of its connection on that one's thread; of a text view itself (`view`), which knows its places. */
    private static final class Around {
        int start, end;
        final String before, selected, after;
        Around(InputConnection c, EditorInfo info, View view) {
            before = TextState.before(c.getTextBeforeCursor(TextState.AROUND, 0));
            selected = TextState.after(c.getSelectedText(0));
            after = TextState.after(c.getTextAfterCursor(TextState.AROUND, 0));
            if (view == null && sFocused instanceof android.widget.TextView && c == sConn && own(c) == null) view = sFocused;
            if (view instanceof android.widget.TextView) {
                android.widget.TextView t = (android.widget.TextView) view;
                start = Math.max(0, Math.min(t.getSelectionStart(), t.getSelectionEnd()));
                end = Math.max(start, Math.max(t.getSelectionStart(), t.getSelectionEnd()));
            } else {
                android.view.inputmethod.ExtractedText e = c.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(), 0);
                start = e != null && e.selectionStart >= 0 ? e.startOffset + Math.min(e.selectionStart, e.selectionEnd) : before.length();
                end = start + selected.length();
            }
        }
    }
    /** The shell's input method is told of the field, on the thread of its connection, after `first`; that nothing takes text, where nothing does. */
    private static void tellMethod(final Runnable first) { tellMethod(first, true); }
    private static void tellMethod(final Runnable first, final boolean mine) {
        final int taken = sTaken, field = sField;
        final InputConnection conn = sConn;
        final EditorInfo info = sInfo;
        if (first == null && !TextState.wanted()) return;
        if (conn == null || sKeys || info == null || info.inputType == 0) { TextState.told(taken, 0, 0, 0, mine, null, null, null); return; }
        android.os.Handler own = own(conn);
        if (own == null) { report(conn, info, sFocused, taken, field, mine); return; }
        if (!own.post(() -> { if (first != null) first.run(); if (TextState.wanted()) report(conn, info, null, taken, field, mine); })) TextState.told(taken, 0, 0, 0, mine, null, null, null);
    }
    private static void report(InputConnection c, EditorInfo info, View view, int taken, int field, boolean mine) {
        Around r = new Around(c, info, view);
        sToldStart = r.start;
        sToldEnd = r.end;
        if (view instanceof android.widget.TextView) composing((android.widget.TextView) view);
        TextState.told(taken, field, r.start, c.getCursorCapsMode(info.inputType), mine, r.before, r.selected, r.after);
    }
    /** What is composed in a text view, noted. */
    private static void composing(android.widget.TextView t) {
        CharSequence text = t.getText();
        int from = text instanceof android.text.Spannable ? android.view.inputmethod.BaseInputConnection.getComposingSpanStart((android.text.Spannable) text) : -1;
        int to = from < 0 ? -1 : android.view.inputmethod.BaseInputConnection.getComposingSpanEnd((android.text.Spannable) text);
        sComposing = from >= 0 && to > from ? text.subSequence(from, to).toString() : null;
        sComposed = from;
    }
    /** A field whose app set its own text back (the header: the Google app's does after every letter) composes nothing any more: that it does is set back too, where the text is still there. */
    private static void recompose(InputConnection c) {
        if (sComposing == null || !(sFocused instanceof android.widget.TextView)) return;
        CharSequence text = ((android.widget.TextView) sFocused).getText();
        if (!(text instanceof android.text.Spannable) || android.view.inputmethod.BaseInputConnection.getComposingSpanStart((android.text.Spannable) text) >= 0) return;
        int to = sComposed + sComposing.length();
        if (to <= text.length() && sComposing.contentEquals(text.subSequence(sComposed, to))) c.setComposingRegion(sComposed, to);
    }
    /** The cursor of the field being edited is there now (InputMethodManager.updateSelection): told on, unless it comes of what the keyboard sent. */
    public static void selection(View v, int start, int end) {
        if (v != sFocused || sConn == null || sKeys || sApplying || sMoved || Math.min(start, end) == sToldStart && Math.max(start, end) == sToldEnd || !TextState.wanted()) return;
        sMoved = true;
        handler().post(() -> { sMoved = false; tellMethod(null, false); });
    }
    /** One thing the keyboard sent, as the original's deliverPending handles it, on the connection's thread; false when a commit was refused. */
    private static boolean apply(InputConnection conn, EditorInfo info, boolean keys, char k, String it) {
        switch (k) {
        case 't':
            if (!keys) return conn.commitText(it.substring(1), 1);
            /* (A keyboard gives a view that takes no text its letters one by one.) */
            for (int i = 1, n; i < it.length(); i += n) conn.commitText(it.substring(i, i + (n = Character.charCount(it.codePointAt(i)))), 1);
            return true;
        case 'd': {
            CharSequence sel = conn.getSelectedText(0);
            if (sel != null && sel.length() > 0) conn.commitText("", 1);
            else {
                /* (As much as is one character to who types: an emoji whole.) */
                CharSequence before = conn.getTextBeforeCursor(64, android.view.inputmethod.InputConnection.GET_TEXT_WITH_STYLES);
                int n = before == null || before.length() == 0 ? 1 : before.length() - Backspace.from(before, before.length());
                if (before == null || before.length() == 0) { long t = android.os.SystemClock.uptimeMillis(); conn.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0)); conn.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0)); }
                else conn.deleteSurroundingText(n, 0);
            }
            return true;
        }
        case 'e': {
            int action = enterAction(info);
            if (action == EditorInfo.IME_ACTION_NONE) conn.commitText("\n", 1);
            else conn.performEditorAction(action);
            return true;
        }
        }
        return true;
    }
    /**
     * What Enter does in the field, as Android's own keyboard decides it (LatinIME's InputLogic, CODE_ENTER, with
     * InputTypeUtils.getImeOptionsActionIdFromEditorInfo): IME_ACTION_NONE, a new line, where the field says Enter is no
     * action there (IME_FLAG_NO_ENTER_ACTION, which a text view of several lines sets) or that it has none (IME_ACTION_NONE,
     * a web page's text area); the id of the field's own label for the key, where it has one; else its action, an action
     * not named being Done. Whether the field has lines does not decide it: Google Play's search box (54.3) has lines and
     * Search as its action, and until 0.1.0.794 Enter typed a new line there instead of searching.
     */
    private static int enterAction(EditorInfo info) {
        if (info == null) return EditorInfo.IME_ACTION_DONE;
        if ((info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return EditorInfo.IME_ACTION_NONE;
        int action = info.actionLabel != null && info.actionId != EditorInfo.IME_ACTION_NONE ? info.actionId : info.imeOptions & EditorInfo.IME_MASK_ACTION;
        return action == EditorInfo.IME_ACTION_UNSPECIFIED ? EditorInfo.IME_ACTION_DONE : action;
    }
    /** A line in the log: where what the keyboard sent went, the first time and whenever that changes (see the header). */
    private static void tell(int state, char k, String it, View target, int before, boolean took) {
        String what = k == 't' ? "typed text (" + count(it.length() - 1, "character") + ")" : k == 'd' ? "a Backspace" : "an Enter";
        String lead = sSaid == 0 ? "the first thing the keyboard sent, " + what + "," : what;
        View keys = ViewRoot.keyFocus();
        String window = keys == target ? "" : "; the window's focused view is " + (keys == null ? "none" : keys.getClass().getName());
        String line;
        if (state == 2) {
            line = lead + " finds no window with the focus: it goes nowhere" + window;
        } else if (state == 3) {
            line = lead + " finds " + target.getClass().getName() + ", which takes no text: it goes there as keys" + window;
        } else {
            int after = length(target);
            line = lead + (sSaid == 0 ? " went" : " now goes") + " to " + target.getClass().getName() + ", which has the focus and an input connection"
                   + (k == 't' && !took ? ", and the connection refused it" : "")
                   + (before >= 0 && after >= 0 ? "; its text was " + count(before, "character") + " long and is " + after + " now" : "; it is not a TextView, so its text is not measured")
                   + window;
        }
        sSaid = state;
        android.util.Log.i("Megler", "keyboard: " + line);
    }
    private static boolean isPassword(int type) {
        int cls = type & android.text.InputType.TYPE_MASK_CLASS, variation = type & android.text.InputType.TYPE_MASK_VARIATION;
        return cls == android.text.InputType.TYPE_CLASS_TEXT ? variation == 0x80 || variation == 0x90 || variation == 0xE0
               : cls == android.text.InputType.TYPE_CLASS_NUMBER && variation == 0x10;
    }
    /** What one thing the keyboard sent makes of a password field's text, as typed at its end; its Enter checks it. */
    private static void typed(char k, String it) {
        if (sTyped == null) return;
        if (k == 't') { sTyped.append(it, 1, it.length()); sTypedInto = true; }
        else if (k == 'd') { if (sTyped.length() > 0) sTyped.setLength(sTyped.length() - (sTyped.length() > 1 && Character.isSurrogatePair(sTyped.charAt(sTyped.length() - 2), sTyped.charAt(sTyped.length() - 1)) ? 2 : 1)); sTypedInto = true; }
        else if (k == 'e') checkTyped();
    }
    /** For the password field being left (or whose Enter was pressed): whether it holds what the keyboard typed, in the log. */
    private static void checkTyped() {
        if (sTyped == null || !sTypedInto || !(sFocused instanceof android.widget.TextView)) return;
        sTypedInto = false;
        CharSequence held = ((android.widget.TextView) sFocused).getText();
        String field = sFocused.getClass().getName();
        if (held != null && held.toString().contentEquals(sTyped))
            android.util.Log.i("Megler", "keyboard: the password field " + field + " holds what the keyboard typed (" + count(sTyped.length(), "character") + ")");
        else
            android.util.Log.w("Megler", "keyboard: the password field " + field + " holds " + count(held == null ? 0 : held.length(), "character")
                               + ", not the " + sTyped.length() + " the keyboard typed at its end: the field changed them, or its cursor was moved");
        sTyped = held == null ? new StringBuilder() : new StringBuilder(held);
    }
    private static int length(View v) { return v instanceof android.widget.TextView ? ((android.widget.TextView) v).length() : -1; }
    private static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }
    /** A hardware key with a text view focused: printable keys become text there. */
    public static boolean key(KeyEvent e) { return false; }
}
