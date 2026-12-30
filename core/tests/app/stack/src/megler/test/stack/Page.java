package megler.test.stack;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** A page of the app's: it says what is called on it (Scenes), its class' name first. */
public class Page extends Activity {
    final String name = getClass().getSimpleName();
    boolean resumed;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        final android.widget.TextView t = new android.widget.TextView(this);
        t.setText(name);
        setContentView(t);
        Scenes.said(name, "onCreate" + (state != null ? " with a state" : ""));
    }
    @Override protected void onRestart() { super.onRestart(); Scenes.said(name, "onRestart"); }
    @Override protected void onStart() { super.onStart(); Scenes.said(name, "onStart"); }
    @Override protected void onActivityResult(int request, int code, Intent data) { Scenes.said(name, "result " + request + "/" + code + "/" + (data == null ? null : data.getStringExtra("word"))); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); Scenes.said(name, "onNewIntent " + i.getStringExtra("word")); }
    @Override protected void onResume() { super.onResume(); resumed = true; Scenes.said(name, "onResume"); Scenes.front(this); }
    @Override protected void onPause() { resumed = false; Scenes.said(name, "onPause"); super.onPause(); }
    @Override protected void onStop() { super.onStop(); Scenes.said(name, "onStop"); }
    @Override protected void onDestroy() { super.onDestroy(); Scenes.said(name, "onDestroy"); }
    void open(Class<?> page) { startActivity(new Intent(this, page)); }
    void ask(Class<?> page, int request) { startActivityForResult(new Intent(this, page), request); }
    void answer(int code, String word) { setResult(code, new Intent().putExtra("word", word)); }
}
