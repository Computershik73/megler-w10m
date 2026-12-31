package megler.test.kept;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.Log;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.ArrayList;

/**
 * A page with something typed into it and something of its own in its state: a text with a bold word, a box ticked, an object of the app's, a list of them, a serializable one, a number, and a Binder, which
 * goes no further than the process. What each step finds is said.
 */
abstract class Page extends Activity {
    /** What is typed into it. */
    abstract String typed();
    abstract String name();
    private EditText mNote;
    private CheckBox mTick;
    private boolean mSaved;
    /* What it had by the last step, in the order it had it. */
    private String mHad = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null && App.told(this, "fails")) throw new IllegalStateException("made from a state it cannot take");
        final LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        mNote = new EditText(this);
        mNote.setId(R.id.note);
        mTick = new CheckBox(this);
        mTick.setId(R.id.tick);
        l.addView(mNote);
        l.addView(mTick);
        setContentView(l);
        if (state == null) {
            final SpannableString s = new SpannableString(typed());
            s.setSpan(new StyleSpan(Typeface.BOLD), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            mNote.setText(s);
            mTick.setChecked(true);
        }
        // (The run "goes": it finds nothing of what it had in memory, and goes.)
        if (state != null && App.told(this, "goes")) finish();
        final Mark asked = getIntent().getParcelableExtra("mark");
        Log.i("KeptTest", name() + " made, with a state: " + (state != null) + (state == null ? "" : ", mark " + state.getParcelable("mark") + ", marks " + state.getParcelableArrayList("marks")
            + ", words " + state.getSerializable("words") + ", number " + state.getInt("number") + ", binder " + state.getBinder("binder")) + ", asked with " + asked
            + ", by " + (getCallingActivity() != null ? getCallingActivity().getShortClassName() : null) + ", root: " + isTaskRoot());
    }
    @Override protected void onStart() { super.onStart(); mHad += "start "; mSaved = false; }
    @Override protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        mHad += "restored ";
    }
    @Override protected void onActivityResult(int request, int result, Intent data) { mHad += "result " + request + "/" + result + "/" + (data != null ? data.getStringExtra("word") : null) + " "; }
    @Override protected void onResume() {
        super.onResume();
        final CharSequence text = mNote.getText();
        final StyleSpan[] bold = ((Spanned) text).getSpans(0, text.length(), StyleSpan.class);
        Log.i("KeptTest", name() + " in front: " + mHad + "text '" + text + "', bold " + (bold.length == 1 ? ((Spanned) text).getSpanStart(bold[0]) + "-" + ((Spanned) text).getSpanEnd(bold[0]) : bold.length)
            + ", ticked " + mTick.isChecked() + ", root: " + isTaskRoot());
        mHad = "";
    }
    @Override protected void onStop() {
        super.onStop();
        mHad = "";
        Log.i("KeptTest", name() + " stopped, saved before it: " + mSaved);
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        mSaved = true;
        final ArrayList<Mark> marks = new ArrayList<>();
        marks.add(new Mark(2, "two"));
        marks.add(new Mark(3, "three"));
        final ArrayList<String> words = new ArrayList<>();
        words.add("serializable");
        out.putParcelable("mark", new Mark(7, name()));
        out.putParcelableArrayList("marks", marks);
        out.putSerializable("words", words);
        out.putInt("number", 42);
        out.putBinder("binder", new android.os.Binder());
        Log.i("KeptTest", name() + " saves its state");
    }
    @Override protected void onDestroy() { super.onDestroy(); Log.i("KeptTest", name() + " gone, finishing: " + isFinishing()); }
}
