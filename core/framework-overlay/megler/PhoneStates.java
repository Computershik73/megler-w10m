// Megler: what is told of the phone's state to whoever listens for it. Android tells each kind it listens for once as it
// begins to (TelephonyRegistry), and again as it changes; here only a call's coming was told. ExoPlayer, on a mobile network,
// asks so whether its 4G is a 5G, takes the first answer and listens no more: with none, it never knew it had left the Wi-Fi.
package megler;

import android.os.Handler;
import android.os.Looper;
import android.telephony.PhoneStateListener;
import android.telephony.AccessNetworkConstants;
import android.telephony.NetworkRegistrationInfo;
import android.telephony.ServiceState;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.concurrent.Executor;

public final class PhoneStates {
    private PhoneStates() {}
    /* What changes with the network. */
    private static final int OF_THE_NETWORK = PhoneStateListener.LISTEN_DATA_CONNECTION_STATE | PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED | PhoneStateListener.LISTEN_SERVICE_STATE;
    private static final class Entry {
        final Object listener; final int events; final Executor on;
        Entry(Object listener, int events, Executor on) { this.listener = listener; this.events = events; this.on = on; }
    }
    private static final ArrayList<Entry> sEntries = new ArrayList<>();
    private static int sData = -1, sType = -1, sService = -1;

    /** A callback's kinds, as the bits a PhoneStateListener is given. */
    public static int events(TelephonyCallback c) {
        int e = 0;
        if (c instanceof TelephonyCallback.ServiceStateListener) e |= PhoneStateListener.LISTEN_SERVICE_STATE;
        if (c instanceof TelephonyCallback.MessageWaitingIndicatorListener) e |= PhoneStateListener.LISTEN_MESSAGE_WAITING_INDICATOR;
        if (c instanceof TelephonyCallback.CallForwardingIndicatorListener) e |= PhoneStateListener.LISTEN_CALL_FORWARDING_INDICATOR;
        if (c instanceof TelephonyCallback.CallStateListener) e |= PhoneStateListener.LISTEN_CALL_STATE;
        if (c instanceof TelephonyCallback.DataConnectionStateListener) e |= PhoneStateListener.LISTEN_DATA_CONNECTION_STATE;
        if (c instanceof TelephonyCallback.DataActivityListener) e |= PhoneStateListener.LISTEN_DATA_ACTIVITY;
        if (c instanceof TelephonyCallback.UserMobileDataStateListener) e |= PhoneStateListener.LISTEN_USER_MOBILE_DATA_STATE;
        if (c instanceof TelephonyCallback.DisplayInfoListener) e |= PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED;
        if (c instanceof TelephonyCallback.ActiveDataSubscriptionIdListener) e |= PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE;
        if (c instanceof TelephonyCallback.CellLocationListener) e |= PhoneStateListener.LISTEN_CELL_LOCATION;
        return e;
    }

    /** `listener` listens for these from now on (0: for nothing more), and is told how each is now. `on`: null, the main thread. */
    public static void listen(Object listener, int events, Executor on, TelephonyManager t) {
        synchronized (sEntries) {
            for (int i = sEntries.size() - 1; i >= 0; i--) if (sEntries.get(i).listener == listener) sEntries.remove(i);
            if ((events & (OF_THE_NETWORK | PhoneStateListener.LISTEN_CELL_LOCATION)) != 0) sEntries.add(new Entry(listener, events & (OF_THE_NETWORK | PhoneStateListener.LISTEN_CELL_LOCATION), on));
            if (sData < 0) { sData = t.getDataState(); sType = t.getDataNetworkType(); sService = t.getSimState(); }
        }
        if (events != 0) tell(listener, events, on, t);
    }
    /** For megler.Connectivity: the network became another. */
    static void networkChanged() {
        final ArrayList<Entry> to;
        final TelephonyManager t = new TelephonyManager();
        int changed = 0;
        synchronized (sEntries) {
            if (sEntries.isEmpty()) { sData = -1; return; }
            final int data = t.getDataState(), type = t.getDataNetworkType(), service = t.getSimState();
            if (data != sData || type != sType) changed |= PhoneStateListener.LISTEN_DATA_CONNECTION_STATE;
            if (type != sType) changed |= PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED;
            if (service != sService) changed |= PhoneStateListener.LISTEN_SERVICE_STATE;
            sData = data; sType = type; sService = service;
            to = new ArrayList<>(sEntries);
        }
        for (Entry e : to) if ((e.events & changed) != 0) tell(e.listener, e.events & changed, e.on, t);
    }

    /** Asked where the phone's cell is (CellLocation.requestLocationUpdate): who listens is told again, that it is not known. */
    public static void cellAgain() {
        final ArrayList<Entry> to;
        synchronized (sEntries) { to = new ArrayList<>(sEntries); }
        for (Entry e : to) if ((e.events & PhoneStateListener.LISTEN_CELL_LOCATION) != 0) tell(e.listener, PhoneStateListener.LISTEN_CELL_LOCATION, e.on, new TelephonyManager());
    }

    private static void tell(Object l, int events, Executor on, TelephonyManager t) {
        final ServiceState service = (events & PhoneStateListener.LISTEN_SERVICE_STATE) != 0 ? service(t) : null;
        final int data = t.getDataState(), type = t.getDataNetworkType(), call = t.getCallState(), sub = SubscriptionManager.getDefaultDataSubscriptionId();
        final TelephonyDisplayInfo display = new TelephonyDisplayInfo(type, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE, t.isNetworkRoaming());
        final Runnable tells = l instanceof PhoneStateListener ? () -> {
            final PhoneStateListener p = (PhoneStateListener) l;
            if (service != null) p.onServiceStateChanged(service);
            if ((events & PhoneStateListener.LISTEN_MESSAGE_WAITING_INDICATOR) != 0) p.onMessageWaitingIndicatorChanged(false);
            if ((events & PhoneStateListener.LISTEN_CALL_FORWARDING_INDICATOR) != 0) p.onCallForwardingIndicatorChanged(false);
            if ((events & PhoneStateListener.LISTEN_CALL_STATE) != 0) p.onCallStateChanged(call, "");
            if ((events & PhoneStateListener.LISTEN_DATA_CONNECTION_STATE) != 0) { p.onDataConnectionStateChanged(data, type); p.onDataConnectionStateChanged(data); }
            if ((events & PhoneStateListener.LISTEN_DATA_ACTIVITY) != 0) p.onDataActivity(0);
            if ((events & PhoneStateListener.LISTEN_USER_MOBILE_DATA_STATE) != 0) p.onUserMobileDataStateChanged(true);
            if ((events & PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED) != 0) p.onDisplayInfoChanged(display);
            if ((events & PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE) != 0) p.onActiveDataSubscriptionIdChanged(sub);
            if ((events & PhoneStateListener.LISTEN_CELL_LOCATION) != 0) p.onCellLocationChanged(android.telephony.CellLocation.getEmpty());
        } : () -> {
            if (service != null) ((TelephonyCallback.ServiceStateListener) l).onServiceStateChanged(service);
            if ((events & PhoneStateListener.LISTEN_MESSAGE_WAITING_INDICATOR) != 0) ((TelephonyCallback.MessageWaitingIndicatorListener) l).onMessageWaitingIndicatorChanged(false);
            if ((events & PhoneStateListener.LISTEN_CALL_FORWARDING_INDICATOR) != 0) ((TelephonyCallback.CallForwardingIndicatorListener) l).onCallForwardingIndicatorChanged(false);
            if ((events & PhoneStateListener.LISTEN_CALL_STATE) != 0) ((TelephonyCallback.CallStateListener) l).onCallStateChanged(call);
            if ((events & PhoneStateListener.LISTEN_DATA_CONNECTION_STATE) != 0) ((TelephonyCallback.DataConnectionStateListener) l).onDataConnectionStateChanged(data, type);
            if ((events & PhoneStateListener.LISTEN_DATA_ACTIVITY) != 0) ((TelephonyCallback.DataActivityListener) l).onDataActivity(0);
            if ((events & PhoneStateListener.LISTEN_USER_MOBILE_DATA_STATE) != 0) ((TelephonyCallback.UserMobileDataStateListener) l).onUserMobileDataStateChanged(true);
            if ((events & PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED) != 0) ((TelephonyCallback.DisplayInfoListener) l).onDisplayInfoChanged(display);
            if ((events & PhoneStateListener.LISTEN_CELL_LOCATION) != 0) ((TelephonyCallback.CellLocationListener) l).onCellLocationChanged(android.telephony.CellLocation.getEmpty());
            if ((events & PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE) != 0) ((TelephonyCallback.ActiveDataSubscriptionIdListener) l).onActiveDataSubscriptionIdChanged(sub);
        };
        if (on != null) on.execute(tells);
        else new Handler(Looper.getMainLooper()).post(tells);
    }
    /**
     * The phone's service: in it with a SIM that is, with the operator, and the network registered for calls and for data. (Android's own class since after 0.1.0.1046. What was here before kept
     * nothing it was told: "in service" without a SIM too, and no operator.)
     */
    public static ServiceState service(TelephonyManager t) {
        final ServiceState s = new ServiceState();
        s.setStateOutOfService();
        if (t.getSimState() != TelephonyManager.SIM_STATE_READY) return s;
        s.setVoiceRegState(ServiceState.STATE_IN_SERVICE);
        s.setDataRegState(ServiceState.STATE_IN_SERVICE);
        final String name = t.getNetworkOperatorName(), plmn = t.getNetworkOperator();
        s.setOperatorName(name, name, plmn);
        for (int domain : new int[] { NetworkRegistrationInfo.DOMAIN_CS, NetworkRegistrationInfo.DOMAIN_PS }) {
            final boolean calls = domain == NetworkRegistrationInfo.DOMAIN_CS;
            s.addNetworkRegistrationInfo(new NetworkRegistrationInfo.Builder()
                .setDomain(domain).setTransportType(AccessNetworkConstants.TRANSPORT_TYPE_WWAN).setRegisteredPlmn(plmn)
                .setRegistrationState(t.isNetworkRoaming() ? NetworkRegistrationInfo.REGISTRATION_STATE_ROAMING : NetworkRegistrationInfo.REGISTRATION_STATE_HOME)
                .setAccessNetworkTechnology(t.getNetworkType())
                .setAvailableServices(calls ? java.util.Arrays.asList(NetworkRegistrationInfo.SERVICE_TYPE_VOICE, NetworkRegistrationInfo.SERVICE_TYPE_SMS)
                                            : java.util.Arrays.asList(NetworkRegistrationInfo.SERVICE_TYPE_DATA))
                .build());
        }
        return s;
    }
}
