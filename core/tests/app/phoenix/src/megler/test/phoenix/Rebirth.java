package megler.test.phoenix;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import java.util.ArrayList;

/** ProcessPhoenix 1.x's activity, as Viber has it: in ":phoenix", it starts the intents it was given, finishes and exits. Given the main process's pid, as ProcessPhoenix 3's is, it ends that one first. */
public class Rebirth extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ArrayList<Intent> intents = getIntent().getParcelableArrayListExtra("phoenix_restart_intents");
        Intent next = intents != null && !intents.isEmpty() ? intents.get(0) : null;
        Log.i("PhoenixTest", "rebirth in " + Application.getProcessName() + " intents=" + (intents == null ? -1 : intents.size())
            + " next=" + (next == null || next.getComponent() == null ? null : next.getComponent().getClassName())
            + " reborn=" + (next == null ? 0 : next.getIntExtra("reborn", 0)) + " note=" + getIntent().getStringExtra("note")
            + " flags=0x" + Integer.toHexString(getIntent().getFlags()));
        if (intents == null) return;
        int main = getIntent().getIntExtra("phoenix_main_process_pid", -1);
        if (main != -1) {
            android.os.Process.killProcess(main);
            Log.i("PhoenixTest", "rebirth goes on, the main process " + main + " ended; its own is another: " + (android.os.Process.myPid() != main));
        }
        startActivities(intents.toArray(new Intent[intents.size()]));
        finish();
        Runtime.getRuntime().exit(0);
    }
}
