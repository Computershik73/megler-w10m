package megler.test.webview;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Where a page in a browser's tab brings the user back to the app (meglertest://tab, in the run "tab"), made as Facebook's CustomTabActivity is: it hands the address to the
 * activity that opened the tab, which comes back in front and clears the tab away.
 */
public final class Back extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i("WebViewTest", "tab-back " + getIntent().getAction() + " " + getIntent().getDataString() + " browsable=" + getIntent().hasCategory(Intent.CATEGORY_BROWSABLE));
        startActivity(new Intent(this, Main.class).setAction("megler.test.BACK").putExtra("url", getIntent().getDataString())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
}
