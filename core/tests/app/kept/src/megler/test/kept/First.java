package megler.test.kept;

import android.content.Intent;
import android.os.Bundle;

/** Opens the next page for a result the first time it is in front: Second, or Over where the run is about a page that leaves this one to be seen. */
public class First extends Page {
    private boolean mOpened;
    @Override String typed() { return "typed into the first"; }
    @Override String name() { return "first"; }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mOpened = state != null;
    }
    @Override protected void onResume() {
        super.onResume();
        if (mOpened) return;
        mOpened = true;
        startActivityForResult(new Intent(this, App.told(this, "over") ? Over.class : Second.class).putExtra("mark", new Mark(4, "asked too")), 11);
    }
}
