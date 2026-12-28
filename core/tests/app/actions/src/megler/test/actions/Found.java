package megler.test.actions;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Intent;
import android.os.Bundle;

/** Where the app's searches go, as its manifest and res/xml/searchable.xml have it: what was asked for, kept, and back at once. */
public class Found extends Activity {
    static final StringBuilder heard = new StringBuilder();
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        final Intent i = getIntent();
        heard.append(i.getAction()).append(' ').append(i.getStringExtra(SearchManager.QUERY)).append(" of ").append(i.getExtras() == null ? null : i.getExtras().get(SearchManager.USER_QUERY));
        final Bundle data = i.getBundleExtra(SearchManager.APP_DATA);
        if (data != null) heard.append(" with ").append(data.getString("from"));
        heard.append(';');
        finish();
    }
}
