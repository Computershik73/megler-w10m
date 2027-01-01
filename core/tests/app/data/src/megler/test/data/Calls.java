package megler.test.data;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Parcel;
import android.telephony.PhoneNumberFormattingTextWatcher;
import android.telephony.PhoneNumberUtils;
import android.telephony.ServiceState;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.TelephonyManager;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Arrays;

/** Telephone numbers of all countries, the text messages an app counts and sends, and the phone's service: the answers are Android's own. */
final class Calls {
    private Calls() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String of(char c, int n) { final char[] all = new char[n]; Arrays.fill(all, c); return new String(all); }

    static String numbers(Context c) {
        final StringBuilder bad = new StringBuilder();
        is(bad, "a Russian number, E.164", "+79123456789", PhoneNumberUtils.formatNumberToE164("8 (912) 345-67-89", "RU"));
        is(bad, "a German one", "+4930123456", PhoneNumberUtils.formatNumberToE164("030/123456", "de"));
        is(bad, "an American one in Japan", null, PhoneNumberUtils.formatNumberToE164("650-291-0000", "jp"));
        is(bad, "RFC 3966", "tel:+44-20-7946-0958", PhoneNumberUtils.formatNumberToRFC3966("020 7946 0958", "GB"));
        is(bad, "written as in Russia", "8 (912) 345-67-89", PhoneNumberUtils.formatNumber("89123456789", "RU"));
        is(bad, "a British one in Russia", "+44 20 7946 0958", PhoneNumberUtils.formatNumber("+442079460958", "RU"));
        is(bad, "what is no number", null, PhoneNumberUtils.formatNumber("not one", "RU"));
        is(bad, "a call for help, and none", "true true false", c.getSystemService(TelephonyManager.class).isEmergencyNumber("112") + " " + PhoneNumberUtils.isEmergencyNumber("911") + " " + PhoneNumberUtils.isEmergencyNumber("9112"));
        // Written while it is typed, as the field of an app that signs in by the number has it.
        final EditText field = new EditText(c);
        field.addTextChangedListener(new PhoneNumberFormattingTextWatcher("RU"));
        final Editable t = field.getText();
        final StringBuilder seen = new StringBuilder();
        for (char k : "89123456789".toCharArray()) { t.append(k); seen.append(t).append('|'); }
        is(bad, "typed", "8|89|891|8 912|8 912 3|8 912 34|8 912 345|8 912 345-6|8 912 345-67|8 912 345-67-8|8 912 345-67-89|", seen.toString());
        final SpannableStringBuilder said = (SpannableStringBuilder) SpannableStringBuilder.valueOf(PhoneNumberUtils.createTtsSpannable("650-555-1234"));
        is(bad, "read aloud", 1, said.getSpans(0, said.length(), android.text.style.TtsSpan.class).length);
        return bad.toString();
    }

    static String messages() {
        final StringBuilder bad = new StringBuilder();
        is(bad, "an empty text", "[1, 0, 160, 1]", Arrays.toString(SmsMessage.calculateLength("", false)));
        is(bad, "in GSM's letters", "[1, 5, 155, 1]", Arrays.toString(SmsMessage.calculateLength("hello", false)));
        is(bad, "a letter that takes two", "[1, 2, 158, 1]", Arrays.toString(SmsMessage.calculateLength("\u20AC", false)));
        is(bad, "in Unicode's", "[1, 6, 64, 3]", Arrays.toString(SmsMessage.calculateLength("\u041F\u0440\u0438\u0432\u0435\u0442", false)));
        is(bad, "161 letters", "[2, 161, 145, 1]", Arrays.toString(SmsMessage.calculateLength(of('a', 161), false)));
        is(bad, "71 of Unicode", "[2, 71, 63, 3]", Arrays.toString(SmsMessage.calculateLength(of('\u0444', 71), false)));
        final StringBuilder sizes = new StringBuilder();
        for (Object p : SmsManager.getDefault().divideMessage(of('a', 400))) sizes.append(((String) p).length()).append(' ');
        for (Object p : SmsManager.getDefault().divideMessage(of('\u0444', 150))) sizes.append(((String) p).length()).append(' ');
        // (A smile of two characters is not torn: the first part ends before it.)
        for (Object p : SmsManager.getDefault().divideMessage(of('\u0444', 66) + "\uD83D\uDE00" + of('\u0444', 10))) sizes.append(((String) p).length()).append(' ');
        is(bad, "divided", "153 153 94 67 67 16 66 12 ", sizes.toString());
        return bad.toString();
    }

    static String notSent(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final String action = c.getPackageName() + ".MESSAGE_SENT";
        final int[] told = { 0, Integer.MIN_VALUE };
        final BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { synchronized (told) { told[0]++; told[1] = getResultCode(); told.notifyAll(); } }
        };
        final android.os.HandlerThread ears = new android.os.HandlerThread("ears");
        ears.start();
        c.registerReceiver(r, new IntentFilter(action), null, new android.os.Handler(ears.getLooper()));
        try {
            final PendingIntent sent = PendingIntent.getBroadcast(c, 0, new Intent(action).setPackage(c.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            SmsManager.getDefault().sendTextMessage("+10000000000", null, "text", sent, null);
            final ArrayList<String> parts = new ArrayList<>(Arrays.asList("one", "two"));
            SmsManager.getDefault().sendMultipartTextMessage("+10000000000", null, parts, new ArrayList<>(Arrays.asList(sent, sent)), null);
            final long until = android.os.SystemClock.uptimeMillis() + 5000;
            synchronized (told) { while (told[0] < 3 && android.os.SystemClock.uptimeMillis() < until) told.wait(100); }
            is(bad, "an app that sends hears that it did not go", "3 " + SmsManager.RESULT_ERROR_GENERIC_FAILURE, told[0] + " " + told[1]);
        } finally { c.unregisterReceiver(r); ears.quit(); }
        for (String[] wrong : new String[][] { { "", "text" }, { "+1", "" } }) {
            try { SmsManager.getDefault().sendTextMessage(wrong[0], null, wrong[1], null, null); is(bad, "no address or no text", "IllegalArgumentException", "nothing"); }
            catch (IllegalArgumentException e) {}
        }
        return bad.toString();
    }

    static String service(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final TelephonyManager t = a.getSystemService(TelephonyManager.class);
        final ServiceState s = t.getServiceState();
        if (a.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) is(bad, "without the permission", null, s);
        else {
            final boolean sim = t.getSimState() == TelephonyManager.SIM_STATE_READY;
            is(bad, "the slot's SIM", t.getSimState(), t.getSimState(0));
            is(bad, "no second slot", TelephonyManager.SIM_STATE_UNKNOWN, t.getSimState(1));
            is(bad, "in service", sim ? ServiceState.STATE_IN_SERVICE : ServiceState.STATE_OUT_OF_SERVICE, s.getState());
            is(bad, "whose", sim ? t.getNetworkOperatorName() + " " + t.getNetworkOperator() : "null null", s.getOperatorAlphaLong() + " " + s.getOperatorNumeric());
            is(bad, "roaming", t.isNetworkRoaming(), s.getRoaming());
            is(bad, "registered for data", sim, s.toString().contains("domain=PS transportType=WWAN registrationState=HOME"));
        }
        // A state an app makes itself keeps what it is told, by way of a parcel too.
        final ServiceState made = new ServiceState();
        made.setStateOff();
        is(bad, "off", ServiceState.STATE_POWER_OFF, made.getState());
        made.setStateOutOfService();
        is(bad, "out of service", ServiceState.STATE_OUT_OF_SERVICE, made.getState());
        made.setState(ServiceState.STATE_IN_SERVICE);
        made.setOperatorName("Long", "Short", "25001");
        made.setRoaming(true);
        final Parcel p = Parcel.obtain();
        made.writeToParcel(p, 0);
        p.setDataPosition(0);
        final ServiceState again = (ServiceState) ServiceState.CREATOR.createFromParcel(p);
        p.recycle();
        is(bad, "through a parcel", made, again);
        is(bad, "and what it holds", "0 Long Short 25001 true " + made.hashCode(), again.getState() + " " + again.getOperatorAlphaLong() + " " + again.getOperatorAlphaShort() + " " + again.getOperatorNumeric() + " " + again.getRoaming() + " " + again.hashCode());
        return bad.toString();
    }
}
