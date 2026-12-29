// Overlay: android.media.MediaRouter2, in place of the generated stub (core/framework/gen-src): the media router of Android 11 and later.
//
// Why. The stub had no system controller (getSystemController: null), which every phone has, and Poweramp, which asks it where the sound goes as each track begins and as its output changes, met the
// null each time: "getSelectedRoutes() on a null object reference" on its player's thread, sixteen times in one session (a BlackBerry with a screen of 720 x 720, 2026-12-28).
//
// What there is. The system's routing session alone: its one selected route is where the phone's sound goes now (megler.AudioOutput: the loudspeaker, headphones, Bluetooth), named and typed so, with
// the media volume of the phone. An app that looks for such routes (registerRouteCallback) finds it in getRoutes, and it and the controllers' callbacks are told as it changes. There is no
// other app's route provider here, so a transfer to any other route fails, as Android says it: a Cast device is the app's own business, through Google Play services.
package android.media;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

@SuppressWarnings({"unchecked", "rawtypes"})
public final class MediaRouter2 {
    public static final int SCANNING_STATE_NOT_SCANNING = 0;
    public static final int SCANNING_STATE_SCANNING_FULL = 2;
    public static final int SCANNING_STATE_WHILE_INTERACTIVE = 1;
    private static final String SYSTEM_SESSION = "SYSTEM_SESSION";

    private static MediaRouter2 sInstance;
    public static synchronized MediaRouter2 getInstance(android.content.Context c) {
        java.util.Objects.requireNonNull(c, "context must not be null");
        if (sInstance == null) sInstance = new MediaRouter2();
        return sInstance;
    }
    public static MediaRouter2 getInstance(android.content.Context c, String client) { return getInstance(c); }
    public static MediaRouter2 getInstance(android.content.Context c, String client, android.os.UserHandle user) { return getInstance(c); }
    public static MediaRouter2 getInstance(android.content.Context c, String client, Executor e, Runnable gone) { return getInstance(c); }
    protected MediaRouter2() {}

    /** One who is told: its callback, the executor it asked for, and what routes it looks for. */
    private static final class Told {
        final Object callback;
        final Executor executor;
        final RouteDiscoveryPreference wanted;
        Told(Object callback, Executor executor, RouteDiscoveryPreference wanted) { this.callback = callback; this.executor = executor; this.wanted = wanted; }
    }
    private final CopyOnWriteArrayList<Told> mRoutes = new CopyOnWriteArrayList<>(), mControllers = new CopyOnWriteArrayList<>(), mTransfers = new CopyOnWriteArrayList<>(),
        mListings = new CopyOnWriteArrayList<>();
    private static void add(CopyOnWriteArrayList<Told> to, Executor e, Object callback, RouteDiscoveryPreference wanted) {
        java.util.Objects.requireNonNull(e, "executor must not be null");
        java.util.Objects.requireNonNull(callback, "callback must not be null");
        // (One that is registered already: with what it asks for now.)
        remove(to, callback);
        to.add(new Told(callback, e, wanted));
    }
    private static void remove(CopyOnWriteArrayList<Told> from, Object callback) { for (Told t : from) if (t.callback == callback) from.remove(t); }

    private final RoutingController mSystem = new RoutingController();
    private RouteListingPreference mListing;

    /** Where the phone's sound goes now, as Android's system provider tells of it. */
    private static MediaRoute2Info route() {
        final AudioDeviceInfo device = megler.AudioOutput.current();
        final int type = device.getType();
        final CharSequence name = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ? "Phone" : device.getProductName();
        final AudioManager audio = audio();
        return new MediaRoute2Info.Builder(MediaRoute2Info.ROUTE_ID_DEFAULT, name == null || name.length() == 0 ? "Phone" : name)
            // (A call's Bluetooth headset is one of Android's routes under its music's type.)
            .setType(type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ? MediaRoute2Info.TYPE_BLUETOOTH_A2DP : type)
            .addFeature(MediaRoute2Info.FEATURE_LIVE_AUDIO).addFeature(MediaRoute2Info.FEATURE_LIVE_VIDEO).addFeature(MediaRoute2Info.FEATURE_LOCAL_PLAYBACK)
            .setConnectionState(MediaRoute2Info.CONNECTION_STATE_CONNECTED).setSystemRoute(true)
            .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE).setVolumeMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).setVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC)).build();
    }
    private static AudioManager audio() { return (AudioManager) megler.ContextImpl.app().getSystemService(android.content.Context.AUDIO_SERVICE); }

    /** megler.AudioOutput: the sound goes elsewhere now, and each who looks for the phone's own route is told of it. Main thread. */
    public static void meglerOutputChanged() {
        final MediaRouter2 r;
        synchronized (MediaRouter2.class) { r = sInstance; }
        if (r == null) return;
        final List now = Collections.singletonList(route());
        for (Told t : r.mRoutes) {
            if (!looksFor(t.wanted, (MediaRoute2Info) now.get(0))) continue;
            t.executor.execute(() -> { ((RouteCallback) t.callback).onRoutesChanged(now); ((RouteCallback) t.callback).onRoutesUpdated(now); });
        }
        for (Told t : r.mControllers) t.executor.execute(() -> ((ControllerCallback) t.callback).onControllerUpdated(r.mSystem));
    }
    private static boolean looksFor(RouteDiscoveryPreference wanted, MediaRoute2Info route) { return wanted != null && route.hasAnyFeatures(wanted.getPreferredFeatures()); }

    public RoutingController getSystemController() { return mSystem; }
    public List getControllers() { ArrayList l = new ArrayList(); l.add(mSystem); return l; }
    public RoutingController getController(String id) { return SYSTEM_SESSION.equals(id) ? mSystem : null; }
    /** The routes that the callbacks registered look for: none without one. */
    public List getRoutes() {
        final MediaRoute2Info route = route();
        for (Told t : mRoutes) if (looksFor(t.wanted, route)) return Collections.singletonList(route);
        return new ArrayList();
    }
    public List getAllRoutes() { return Collections.singletonList(route()); }
    public String getClientPackageName() { return null; }

    public void registerRouteCallback(Executor e, RouteCallback c, RouteDiscoveryPreference wanted) {
        java.util.Objects.requireNonNull(wanted, "preference must not be null");
        add(mRoutes, e, c, wanted);
    }
    public void unregisterRouteCallback(RouteCallback c) { remove(mRoutes, c); }
    public void registerControllerCallback(Executor e, ControllerCallback c) { add(mControllers, e, c, null); }
    public void unregisterControllerCallback(ControllerCallback c) { remove(mControllers, c); }
    public void registerTransferCallback(Executor e, TransferCallback c) { add(mTransfers, e, c, null); }
    public void unregisterTransferCallback(TransferCallback c) { remove(mTransfers, c); }

    /** To the phone's own route the sound goes already; there is no provider of another. */
    public void transferTo(MediaRoute2Info route) {
        java.util.Objects.requireNonNull(route, "route must not be null");
        if (MediaRoute2Info.ROUTE_ID_DEFAULT.equals(route.getId())) return;
        for (Told t : mTransfers) t.executor.execute(() -> ((TransferCallback) t.callback).onTransferFailure(route));
    }
    public void transferTo(MediaRoute2Info route, RoutingChangeInfo why) { transferTo(route); }
    public void transfer(RoutingController c, MediaRoute2Info route) { transferTo(route); }
    public void transfer(RoutingController c, MediaRoute2Info route, RoutingChangeInfo why) { transferTo(route); }
    public void stop() {}
    public void setRouteVolume(MediaRoute2Info route, int volume) { if (MediaRoute2Info.ROUTE_ID_DEFAULT.equals(route.getId())) mSystem.setVolume(volume); }

    public RouteListingPreference getRouteListingPreference() { return mListing; }
    public void setRouteListingPreference(RouteListingPreference p) {
        mListing = p;
        for (Told t : mListings) t.executor.execute(() -> ((java.util.function.Consumer) t.callback).accept(p));
    }
    public void registerRouteListingPreferenceUpdatedCallback(Executor e, java.util.function.Consumer c) { add(mListings, e, c, null); }
    public void unregisterRouteListingPreferenceUpdatedCallback(java.util.function.Consumer c) { remove(mListings, c); }
    public void setOnGetControllerHintsListener(OnGetControllerHintsListener l) {}

    /* Nothing is looked for: the phone's own output is known as it changes. */
    public ScanToken requestScan(ScanRequest r) { return new ScanToken(); }
    public void cancelScanRequest(ScanToken t) {}
    public void startScan() {}
    public void stopScan() {}
    public boolean showSystemOutputSwitcher() { return false; }
    public boolean showSystemOutputSwitcher(android.media.session.MediaSession.Token t) { return false; }
    public void registerDeviceSuggestionsUpdatesCallback(Executor e, DeviceSuggestionsUpdatesCallback c) {}
    public void unregisterDeviceSuggestionsUpdatesCallback(DeviceSuggestionsUpdatesCallback c) {}
    public java.util.Map getDeviceSuggestions() { return new java.util.HashMap(); }
    public void setDeviceSuggestions(List l) {}
    public void clearDeviceSuggestions() {}
    public void notifyDeviceSuggestionRequested() {}
    public void registerSystemSessionOverridesListener(Executor e, SystemSessionOverridesListener l) {}
    public void unregisterSystemSessionOverridesListener(SystemSessionOverridesListener l) {}
    public java.util.Set getSystemSessionOverridesAppIds() { return new java.util.HashSet(); }

    /** The system's session, the only one there is. */
    public static class RoutingController {
        protected RoutingController() {}
        public String getId() { return SYSTEM_SESSION; }
        public String getOriginalId() { return SYSTEM_SESSION; }
        public android.os.Bundle getControlHints() { return null; }
        public List getSelectedRoutes() { return Collections.singletonList(route()); }
        public List getSelectableRoutes() { return new ArrayList(); }
        public List getDeselectableRoutes() { return new ArrayList(); }
        public List getTransferableRoutes() { return new ArrayList(); }
        public RoutingSessionInfo getRoutingSessionInfo() { return new RoutingSessionInfo.Builder(SYSTEM_SESSION, "").addSelectedRoute(MediaRoute2Info.ROUTE_ID_DEFAULT).build(); }
        public int getVolumeHandling() { return MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE; }
        public int getVolumeMax() { return audio().getStreamMaxVolume(AudioManager.STREAM_MUSIC); }
        public int getVolume() { return audio().getStreamVolume(AudioManager.STREAM_MUSIC); }
        public void setVolume(int volume) {
            if (volume < 0 || volume > getVolumeMax()) { android.util.Log.w("MR2", "setVolume: the target volume is out of range"); return; }
            audio().setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
        }
        public boolean isReleased() { return false; }
        /* (The system's is never let go of, nor are its routes changed.) */
        public void release() {}
        public void selectRoute(MediaRoute2Info route) {}
        public void selectRoute(MediaRoute2Info route, RoutingChangeInfo why) {}
        public void deselectRoute(MediaRoute2Info route) {}
        public void deselectRoute(MediaRoute2Info route, RoutingChangeInfo why) {}
        public boolean wasTransferInitiatedBySelf() { return false; }
        @Override public String toString() { return "RoutingController{ id=" + getId() + ", selectedRoutes=" + getSelectedRoutes() + " }"; }
    }

    public static abstract class ControllerCallback {
        public ControllerCallback() {}
        public void onControllerUpdated(RoutingController c) {}
        public void onControllerUpdated(RoutingController c, boolean later) { onControllerUpdated(c); }
    }
    public static abstract class RouteCallback {
        public RouteCallback() {}
        public void onPreferredFeaturesChanged(List l) {}
        public void onRoutesAdded(List l) {}
        public void onRoutesChanged(List l) {}
        public void onRoutesRemoved(List l) {}
        public void onRoutesUpdated(List l) {}
    }
    public static abstract class TransferCallback {
        public TransferCallback() {}
        public void onRequestFailed(int why) {}
        public void onStop(RoutingController c) {}
        public void onTransfer(RoutingController from, RoutingController to) {}
        public void onTransferFailure(MediaRoute2Info route) {}
    }
    public interface OnGetControllerHintsListener { android.os.Bundle onGetControllerHints(MediaRoute2Info route); }
    public interface SystemSessionOverridesListener { void onSystemSessionOverridesChanged(java.util.Set apps); }
    public interface DeviceSuggestionsUpdatesCallback {
        void onSuggestionsCleared(String by);
        void onSuggestionsRequested();
        void onSuggestionsUpdated(String by, List l);
    }
    public static final class ScanToken {
        protected ScanToken() {}
    }
    public static final class ScanRequest {
        private boolean mScreenOff;
        protected ScanRequest() {}
        public boolean isScreenOffScan() { return mScreenOff; }
        public static final class Builder {
            private boolean mScreenOff;
            public Builder() {}
            public Builder setScreenOffScan(boolean on) { mScreenOff = on; return this; }
            public ScanRequest build() { ScanRequest r = new ScanRequest(); r.mScreenOff = mScreenOff; return r; }
        }
    }
}
