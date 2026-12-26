package megler.test.gmsstand;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceSpec;
import android.content.Intent;
import android.credentials.ClearCredentialStateException;
import android.credentials.CreateCredentialException;
import android.credentials.Credential;
import android.credentials.GetCredentialException;
import android.credentials.GetCredentialResponse;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;
import android.service.credentials.BeginCreateCredentialRequest;
import android.service.credentials.BeginCreateCredentialResponse;
import android.service.credentials.BeginGetCredentialOption;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.BeginGetCredentialResponse;
import android.service.credentials.ClearCredentialStateRequest;
import android.service.credentials.CredentialEntry;
import android.service.credentials.CredentialProviderService;
import android.service.credentials.GetCredentialRequest;
import android.util.Log;
import java.util.Collections;
import megler.test.same.Ticket;

/**
 * The stand-in's credential provider, as Google Play services' of passkeys: asked for one, it does as the option's data say --
 * "one": an entry, whose screen (Key) gives it; "none": its exception; "late": no answer, but it hears the request cancelled.
 */
public class Keys extends CredentialProviderService {
    private static final String TYPE = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL", HINT = "androidx.credentials.provider.credentialEntry.";
    /** The requests that were cancelled while it had not answered. */
    static volatile int cancelled;

    @Override public void onBeginGetCredential(BeginGetCredentialRequest request, CancellationSignal signal, OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> callback) {
        BeginGetCredentialOption o = request.getBeginGetCredentialOptions().get(0);
        String how = o.getCandidateQueryData().getString("how"), who = request.getCallingAppInfo().getPackageName();
        Log.i(Api.TAG, "a passkey asked for by " + who + " in " + getPackageName() + "'s own process: " + how);
        if ("none".equals(how)) { callback.onError(new GetCredentialException("android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL", "none here")); return; }
        if ("late".equals(how)) { signal.setOnCancelListener(() -> { cancelled++; Log.i(Api.TAG, "the passkey is not wanted any more"); }); return; }
        PendingIntent pi = PendingIntent.getActivity(this, 1, new Intent().setClassName(getPackageName(), "megler.test.gmsstand.Keys$Key").putExtra("ticket", Ticket.whole()).putExtra("for", who),
            PendingIntent.FLAG_UPDATE_CURRENT);
        Slice.Builder s = new Slice.Builder(Uri.EMPTY, new SliceSpec(o.getType(), 1));
        s.addText("someone@example.com", null, Collections.singletonList(HINT + "SLICE_HINT_USER_NAME"));
        s.addAction(pi, new Slice.Builder(s).addHints(Collections.singletonList(HINT + "SLICE_HINT_PENDING_INTENT")).build(), null);
        callback.onResult(new BeginGetCredentialResponse.Builder().addCredentialEntry(new CredentialEntry(o, s.build())).build());
    }
    @Override public void onBeginCreateCredential(BeginCreateCredentialRequest request, CancellationSignal signal, OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException> callback) {
        callback.onError(new CreateCredentialException("android.credentials.CreateCredentialException.TYPE_NO_CREATE_OPTIONS", null));
    }
    @Override public void onClearCredentialState(ClearCredentialStateRequest request, CancellationSignal signal, OutcomeReceiver<Void, ClearCredentialStateException> callback) { callback.onResult(null); }

    /** The entry's screen, in the client: the passkey's answer, of the request the manager filled in. */
    public static class Key extends Activity {
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            GetCredentialRequest request = getIntent().getParcelableExtra(CredentialProviderService.EXTRA_GET_CREDENTIAL_REQUEST);
            Ticket t = getIntent().getParcelableExtra("ticket");
            String why = t == null ? "no ticket" : t.wrong();
            Bundle data = new Bundle();
            data.putString("androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON", why != null ? why
                : request.getCredentialOptions().get(0).getCredentialRetrievalData().getString("say") + " for " + request.getCallingAppInfo().getPackageName() + ", asked by " + getIntent().getStringExtra("for"));
            setResult(RESULT_OK, new Intent().putExtra(CredentialProviderService.EXTRA_GET_CREDENTIAL_RESPONSE, new GetCredentialResponse(new Credential(TYPE, data))));
            finish();
        }
    }
}
