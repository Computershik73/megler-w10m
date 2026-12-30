package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.text.method.PasswordTransformationMethod;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * What a field's kind of input makes of it, as Android's TextView has it: one line or as many as are typed, a password's dots and letters. And in
 * a window (start): what the keyboard's actions do there -- an app that listens for the key Enter hears it from the keyboard too --, and an error,
 * whose words are shown beside the field until something else is typed.
 */
final class Fields {
    private static final int LINE = InputType.TYPE_CLASS_TEXT, LINES = LINE | InputType.TYPE_TEXT_FLAG_MULTI_LINE, PASSWORD = LINE | InputType.TYPE_TEXT_VARIATION_PASSWORD,
            SEEN = LINE | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;

    private Fields() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        try {
            kinds(bad, c);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    /** One line or several, by its lines and by what Enter types; how its text is shown; its letters. */
    private static String kind(TextView v) {
        v.setText("a");
        String enter = "";
        if (v instanceof EditText) {
            ((EditText) v).setSelection(1);
            v.onKeyDown(KeyEvent.KEYCODE_ENTER, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            enter = v.getText().toString().equals("a\n") ? " enter" : " no enter";
        }
        return Integer.toHexString(v.getInputType()) + (v.isSingleLine() ? " line" : " lines") + (v.getMaxLines() == Integer.MAX_VALUE ? "" : " " + v.getMaxLines()) + enter
                + (v.getTransformationMethod() instanceof PasswordTransformationMethod ? " dots" : "") + (v.getTypeface() == Typeface.MONOSPACE ? " even" : "")
                + (v.getEllipsize() == TextUtils.TruncateAt.END ? " …" : "");
    }
    private static void kinds(StringBuilder bad, Context c) {
        ViewGroup g = (ViewGroup) LayoutInflater.from(c).inflate(R.layout.fields, null);
        String[] want = { "20001 lines enter", "1 line 1 no enter", "20001 lines 5 enter", "81 line 1 no enter dots even", "1 line 1 no enter", "0 line 1 …" };
        for (int i = 0; i < want.length; i++) is(bad, "the layout's field " + i, want[i], kind((TextView) g.getChildAt(i)));
        EditText f = new EditText(c);
        is(bad, "a field made in code", "20001 lines enter", kind(f));
        f.setInputType(LINE);
        is(bad, "told to be a line", "1 line 1 no enter", kind(f));
        f.setInputType(LINES);
        is(bad, "and several", "20001 lines enter", kind(f));
        f.setInputType(PASSWORD);
        is(bad, "a password", "81 line 1 no enter dots even", kind(f));
        f.setInputType(SEEN);
        is(bad, "a password that is seen", "91 line 1 no enter even", kind(f));
        f.setInputType(LINE);
        is(bad, "no password", "1 line 1 no enter", kind(f));
        f.setInputType(InputType.TYPE_CLASS_NUMBER);
        is(bad, "a number", "2 line 1 no enter", kind(f));
        // Its filters an array of one class, as those of WhatsApp's page of a phone number are: the digits' own filter goes with them (site report #403).
        f.setFilters(new android.text.InputFilter.LengthFilter[] { new android.text.InputFilter.LengthFilter(4) });
        f.setText("");
        f.getText().append("1a2b3456").append("789");
        is(bad, "a number's filters", "1278 1", f.getText() + " " + f.getFilters().length);
        // What the keyboard is told of it: Enter is a new line in a text of several, whatever else.
        EditorInfo told = new EditorInfo();
        f.setInputType(LINES);
        f.onCreateInputConnection(told);
        is(bad, "a text's Enter", "true", (told.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0);
        told = new EditorInfo();
        f.setInputType(LINE);
        f.onCreateInputConnection(told);
        is(bad, "a line's Enter", "6 false", (told.imeOptions & EditorInfo.IME_MASK_ACTION) + " " + ((told.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0));
    }

    // ---- in a window
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        final EditText[] f = new EditText[3];
        final List<String> heard = new ArrayList<>();
        for (int i = 0; i < f.length; i++) {
            final int n = i;
            f[i] = new EditText(a);
            f[i].setInputType(LINE);
            f[i].setOnKeyListener((v, code, e) -> { heard.add(n + " " + KeyEvent.keyCodeToString(code).substring(8) + " " + e.getAction()); return false; });
            form.addView(f[i], 300, 60);
        }
        d.setContentView(form);
        d.show();
        Focus.laid("field-actions", d, bad, () -> {
            f[0].requestFocus();
            // (A field that says nothing of its keyboard: its app hears the key, and the focus goes on as it comes up.)
            f[0].onEditorAction(EditorInfo.IME_ACTION_DONE);
            is(bad, "not at once", "[]", heard);
            later(bad, () -> {
                is(bad, "Done, as a key", "[0 ENTER 0, 0 ENTER 1] true", heard + " " + f[1].isFocused());
                heard.clear();
                f[1].setImeOptions(EditorInfo.IME_ACTION_NEXT);
                f[1].onEditorAction(EditorInfo.IME_ACTION_NEXT);
                is(bad, "Next", "true", f[2].isFocused());
                f[2].setImeOptions(EditorInfo.IME_ACTION_SEARCH);
                f[2].setOnEditorActionListener((v, action, e) -> { heard.add("action " + action + (e == null ? "" : " " + e.getAction())); return false; });
                f[2].onEditorAction(EditorInfo.IME_ACTION_SEARCH);
                later(bad, () -> {
                    is(bad, "Search, which its listener leaves", "[action 3, 2 ENTER 0, action 3 0, 2 ENTER 1]", heard);
                    heard.clear();
                    // A key the keyboard sends.
                    EditorInfo info = new EditorInfo();
                    InputConnection to = f[0].onCreateInputConnection(info);
                    f[0].requestFocus();
                    f[0].setText("ab");
                    f[0].setSelection(2);
                    to.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
                    to.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
                    later(bad, () -> {
                        is(bad, "a key the keyboard sends", "[0 DEL 0, 0 DEL 1] a", heard + " " + f[0].getText());
                        error(bad, f[0], f[1], to);
                        d.dismiss();
                        Log.i("DataTest", "field-actions " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                        Keyboards.start(a);
                    });
                });
            });
        });
    }
    private static void later(StringBuilder bad, Focus.Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                then.run();
            } catch (Exception | LinkageError e) {
                Log.i("DataTest", "field-actions FAILED " + bad + e, e);
            }
        }, 60);
    }
    /** The words of an error that are shown now, and whether its icon is. */
    private static String shown(EditText f) throws ReflectiveOperationException {
        f.forceLayout();        /* (its icon is beside the text once it has been measured) */
        f.measure(View.MeasureSpec.makeMeasureSpec(f.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(f.getHeight(), View.MeasureSpec.EXACTLY));
        java.lang.reflect.Field e = TextView.class.getDeclaredField("mEditor");
        e.setAccessible(true);
        final Object editor = e.get(f);
        java.lang.reflect.Field p = editor.getClass().getDeclaredField("mErrorPopup");
        p.setAccessible(true);
        PopupWindow w = (PopupWindow) p.get(editor);
        return (w != null && w.isShowing() ? String.valueOf(((TextView) w.getContentView()).getText()) : "nothing") + (f.getCompoundDrawables()[2] != null ? " icon" : "");
    }
    private static void error(StringBuilder bad, EditText f, EditText other, InputConnection keyboard) throws ReflectiveOperationException {
        f.setError("too short");
        is(bad, "an error", "too short icon too short", shown(f) + " " + f.getError());
        other.requestFocus();
        is(bad, "without the focus", "nothing icon too short", shown(f) + " " + f.getError());
        f.requestFocus();
        is(bad, "with it again", "too short icon", shown(f));
        f.setError("still too short");
        is(bad, "another", "still too short icon", shown(f));
        keyboard.commitText("b", 1);
        is(bad, "once something is typed", "nothing null", shown(f) + " " + f.getError());
        f.setError("no");
        f.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C));
        is(bad, "by a key", "nothing null abc", shown(f) + " " + f.getError() + " " + f.getText());
        f.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { if (s.length() < 6) f.setError(6 - s.length() + " more"); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        keyboard.commitText("d", 1);
        is(bad, "one said as it is typed", "2 more icon", shown(f));
        keyboard.commitText("ef", 1);
        is(bad, "and no more", "nothing", shown(f));
    }
}
