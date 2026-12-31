package megler.test.kept;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** The launcher's: opens First and says nothing more. Its manifest says that it keeps no history, so Android finishes it once First covers it, and Back never comes to it. */
public class Splash extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i("KeptTest", "splash made, with a state: " + (state != null) + ", no history: " + ((flags() & android.content.pm.ActivityInfo.FLAG_NO_HISTORY) != 0));
        startActivity(new Intent(this, First.class).putExtra("mark", new Mark(1, "asked")));
    }
    private int flags() {
        try { return getPackageManager().getActivityInfo(getComponentName(), 0).flags; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return -1; }
    }
    @Override protected void onRestart() { super.onRestart(); Log.i("KeptTest", "splash comes back"); }
    @Override protected void onDestroy() { super.onDestroy(); Log.i("KeptTest", "splash gone, finishing: " + isFinishing()); }
}
