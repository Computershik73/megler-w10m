package megler.test.gmsstand;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import megler.test.same.Ticket;

/**
 * A screen of the stand-in's that its own process makes the intent of, with objects of its classes in it: started by the
 * client, it reads them.
 */
public class SignIn extends Activity {
    static Intent intent(Context c) {
        return new Intent().setClassName(c.getPackageName(), "megler.test.gmsstand.SignIn")
            .putExtra("ticket", Ticket.whole()).putExtra("tickets", new Ticket[] { Ticket.whole() }).putExtra("stub", new Ticket.Stub("kept"));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i = getIntent();
        Ticket t = i.getParcelableExtra("ticket");
        android.os.Parcelable[] all = i.getParcelableArrayExtra("tickets");
        Object stub = i.getSerializableExtra("stub");
        String why = t == null ? "no ticket" : t.wrong();
        if (why == null && (all == null || all.length != 1 || !(all[0] instanceof Ticket) || ((Ticket) all[0]).wrong() != null)) why = "the tickets " + java.util.Arrays.toString(all);
        if (why == null && !(stub instanceof Ticket.Stub && "kept".equals(((Ticket.Stub) stub).word))) why = "the stub " + stub;
        Log.i("GmsScreen", "a sign-in: " + (why == null ? "its ticket is whole" : why));
        setResult(RESULT_OK, new Intent().putExtra("said", why == null ? "ok" : why));
        finish();
    }
}
