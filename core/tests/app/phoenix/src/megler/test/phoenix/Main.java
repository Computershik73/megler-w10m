package megler.test.phoenix;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.ArrayList;

/**
 * The launcher activity. Started from the launcher, it restarts the app as ProcessPhoenix 1.x's triggerRebirth does -- and as
 * Viber's ViberApplication.exit does from a posted runnable: Rebirth (":phoenix") started from the Application's context
 * with FLAG_ACTIVITY_NEW_TASK and the intents to start again in its extras, then Runtime.exit(0), before Rebirth is made.
 * Started again as one of those intents (its extra "reborn"), it says what it was given and ends the process with nothing to
 * come. With the file "kills" in the app's data folder it does as ProcessPhoenix 3's: its pid is among Rebirth's extras, and its process's end is left to Rebirth.
 * With the file "covers" it takes that file away and opens Cover, which ends the process over it; started again, there being no such file, it says so and ends the process, alone on the screen.
 */
public class Main extends Activity {
    static boolean sStopped;
    @Override
    protected void onStop() {
        super.onStop();
        sStopped = true;
    }
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent got = getIntent();
        int reborn = got.getIntExtra("reborn", 0);
        if (reborn != 0) {
            Log.i("PhoenixTest", "main reborn=" + reborn + " in " + Application.getProcessName() + " flags=0x" + Integer.toHexString(got.getFlags())
                + " word=" + got.getStringExtra("word") + " task-root=" + isTaskRoot());
            new Handler(Looper.getMainLooper()).post(() -> {
                Log.i("PhoenixTest", "main ends with nothing to come");
                Runtime.getRuntime().exit(0);
            });
            return;
        }
        Log.i("PhoenixTest", "main first in " + Application.getProcessName());
        final java.io.File covers = new java.io.File(getApplicationInfo().dataDir, "covers"), covered = new java.io.File(getApplicationInfo().dataDir, "covered");
        if (covers.exists()) {
            covers.renameTo(covered);
            startActivity(new Intent(this, Cover.class));
            return;
        }
        if (covered.exists()) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                Log.i("PhoenixTest", "main, once covered, ends alone, task-root=" + isTaskRoot());
                android.os.Process.killProcess(android.os.Process.myPid());
            }, 500);
            return;
        }
        // As SQLite's Android bindings tell of a malformed database (SQLiteDatabase.onCorruption) before Viber's error handler
        // restarts the app: the event log, which says the database.
        android.util.EventLog.writeEvent(75004, "/data/data/megler.test.phoenix/databases/viber_messages");
        new Handler(Looper.getMainLooper()).post(() -> {
            Application app = getApplication();
            Intent next = new Intent(app, Main.class).putExtra("reborn", 1).putExtra("word", "again").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            ArrayList<Intent> intents = new ArrayList<>();
            intents.add(next);
            Intent phoenix = new Intent(app, Rebirth.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putParcelableArrayListExtra("phoenix_restart_intents", intents).putExtra("note", "carried");
            if (new java.io.File(getApplicationInfo().dataDir, "kills").exists()) {
                app.startActivity(phoenix.putExtra("phoenix_main_process_pid", android.os.Process.myPid()));
                Log.i("PhoenixTest", "main started Rebirth and leaves its end to it");
                return;
            }
            app.startActivity(phoenix);
            Log.i("PhoenixTest", "main started Rebirth and ends its process");
            Runtime.getRuntime().exit(0);
        });
    }
}
