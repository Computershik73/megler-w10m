package megler.test.kept;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/** Over First, for a result: gives it and finishes once it is told to (the file "finish" in the app's data folder), in front or out of sight. */
public class Second extends Page {
    @Override String typed() { return "typed into the second"; }
    @Override String name() { return "second"; }
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mLook = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            if (!App.told(Second.this, "finish")) {
                mHandler.postDelayed(this, 50);
                return;
            }
            // (The run "clears": the task begins again with another page, as an app's does once its user has signed in.)
            if (App.told(Second.this, "clears")) {
                startActivity(new Intent(Second.this, Third.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                return;
            }
            // (The run "kills": it ends the process, over First, as a page that fetches the rest of an app's resources does once it has them.)
            if (App.told(Second.this, "kills")) {
                android.os.Process.killProcess(android.os.Process.myPid());
                return;
            }
            // (The runs "quits" and "breaks", nobody seeing it: it ends the process itself, or an exception does.)
            if (App.told(Second.this, "quits")) System.exit(0);
            if (App.told(Second.this, "breaks")) throw new IllegalStateException("asked to");
            setResult(RESULT_OK, new Intent().putExtra("word", "carried"));
            finish();
        }
    };
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        mHandler.postDelayed(mLook, 50);
    }
}
