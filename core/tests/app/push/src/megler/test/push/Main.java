package megler.test.push;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

public class Main extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView v = new TextView(this);
        v.setText(getIntent().hasExtra("chat") ? "The chat with " + getIntent().getStringExtra("chat") : "Messages");
        setContentView(v);
        Log.i("PushTest", "main" + (getIntent().hasExtra("chat") ? " for the chat with " + getIntent().getStringExtra("chat") : ""));
    }
}
