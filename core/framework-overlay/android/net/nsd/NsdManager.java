// Overlay of core/framework/gen-src/android/net/nsd/NsdManager.java (tools/build-framework.sh).
// Network service discovery, as Android 14's NsdManager answers it, over Megler's multicast DNS (megler.Mdns): services of a
// type found and lost, one resolved to its host, port and attributes, one of the app's registered and answered for. The
// generated stand-in's calls did nothing and told no listener anything (issue #74). Each listener is told on the executor it
// was given, else on NsdManager's own thread, as there; one already in use is refused with IllegalArgumentException
// ("listener already in use"), as Android refuses it.
package android.net.nsd;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class NsdManager {
    public static final java.lang.String ACTION_NSD_STATE_CHANGED = "android.net.nsd.STATE_CHANGED";
    public static final int DAEMON_CLEANUP = 18;
    public static final int DAEMON_STARTUP = 19;
    public static final int DISCOVER_SERVICES = 1;
    public static final int DISCOVER_SERVICES_FAILED = 3;
    public static final int DISCOVER_SERVICES_STARTED = 2;
    public static final java.lang.String EXTRA_NSD_STATE = "nsd_state";
    public static final int FAILURE_ALREADY_ACTIVE = 3;
    public static final int FAILURE_BAD_PARAMETERS = 6;
    public static final int FAILURE_INTERNAL_ERROR = 0;
    public static final int FAILURE_MAX_LIMIT = 4;
    public static final int FAILURE_OPERATION_NOT_RUNNING = 5;
    public static final int MDNS_DISCOVERY_MANAGER_EVENT = 23;
    public static final int MDNS_SERVICE_EVENT = 20;
    public static final int NSD_STATE_DISABLED = 1;
    public static final int NSD_STATE_ENABLED = 2;
    public static final int PROTOCOL_DNS_SD = 1;
    public static final int REGISTER_CLIENT = 21;
    public static final int REGISTER_OFFLOAD_ENGINE = 33;
    public static final int REGISTER_SERVICE = 9;
    public static final int REGISTER_SERVICE_CALLBACK = 27;
    public static final int REGISTER_SERVICE_CALLBACK_FAILED = 28;
    public static final int REGISTER_SERVICE_FAILED = 10;
    public static final int REGISTER_SERVICE_SUCCEEDED = 11;
    public static final int RESOLVE_SERVICE = 15;
    public static final int RESOLVE_SERVICE_FAILED = 16;
    public static final int RESOLVE_SERVICE_SUCCEEDED = 17;
    public static final int SERVICE_FOUND = 4;
    public static final int SERVICE_LOST = 5;
    public static final int SERVICE_UPDATED = 29;
    public static final int SERVICE_UPDATED_LOST = 30;
    public static final int STOP_DISCOVERY = 6;
    public static final int STOP_DISCOVERY_FAILED = 7;
    public static final int STOP_DISCOVERY_SUCCEEDED = 8;
    public static final int STOP_RESOLUTION = 24;
    public static final int STOP_RESOLUTION_FAILED = 25;
    public static final int STOP_RESOLUTION_SUCCEEDED = 26;
    public static final java.lang.String SUBTYPE_LABEL_REGEX = "_[\\x20-\\x2b\\x2d\\x2f-\\x7e]{1,62}";
    public static final long TTL_SECONDS_MAX = 36000L;
    public static final long TTL_SECONDS_MIN = 30L;
    public static final java.lang.String TYPE_LABEL_REGEX = "_[a-zA-Z0-9-_]{1,61}[a-zA-Z0-9]";
    public static final java.lang.String TYPE_REGEX = "^(?:(_[\\x20-\\x2b\\x2d\\x2f-\\x7e]{1,62})\\.)?(_[a-zA-Z0-9-_]{1,61}[a-zA-Z0-9]\\._(?:tcp|udp))\\.?((?:,_[\\x20-\\x2b\\x2d\\x2f-\\x7e]{1,62})*)$";
    public static final int UNREGISTER_CLIENT = 22;
    public static final int UNREGISTER_OFFLOAD_ENGINE = 34;
    public static final int UNREGISTER_SERVICE = 12;
    public static final int UNREGISTER_SERVICE_CALLBACK = 31;
    public static final int UNREGISTER_SERVICE_CALLBACK_SUCCEEDED = 32;
    public static final int UNREGISTER_SERVICE_FAILED = 13;
    public static final int UNREGISTER_SERVICE_SUCCEEDED = 14;

    /* What runs for each listener (all of the process's NsdManagers share them, as one daemon's clients). */
    private static final java.util.HashMap<Object, Object> sActive = new java.util.HashMap<>();

    public NsdManager(android.content.Context context, INsdManager service) {}
    NsdManager() { this((android.content.Context) null, (INsdManager) null); }

    public static void checkServiceInfoForRegistration(NsdServiceInfo info) {
        if (info == null) throw new IllegalArgumentException("NsdServiceInfo cannot be null");
        if (android.text.TextUtils.isEmpty(info.getServiceName())) throw new IllegalArgumentException("Service name cannot be empty");
        if (android.text.TextUtils.isEmpty(info.getServiceType())) throw new IllegalArgumentException("Service type cannot be empty");
        if (info.getPort() <= 0) throw new IllegalArgumentException("Invalid port number");
    }
    public static String nameOf(int what) { return Integer.toString(what); }

    private static void checkProtocol(int protocol) {
        if (protocol != PROTOCOL_DNS_SD) throw new IllegalArgumentException("Unsupported protocol");
    }
    private static void claim(Object listener, Object what) {
        if (listener == null) throw new IllegalArgumentException("listener cannot be null");
        synchronized (sActive) {
            if (sActive.containsKey(listener)) throw new IllegalArgumentException("listener already in use");
            sActive.put(listener, what);
        }
    }
    private static Object release(Object listener) { synchronized (sActive) { return sActive.remove(listener); } }
    private static boolean claimed(Object listener) { synchronized (sActive) { return sActive.containsKey(listener); } }

    // ---- discovery
    public void discoverServices(String serviceType, int protocolType, DiscoveryListener listener) {
        discoverServices(serviceType, protocolType, (android.net.Network) null, null, listener);
    }
    public void discoverServices(String serviceType, int protocolType, android.net.Network network, java.util.concurrent.Executor executor, DiscoveryListener listener) {
        checkProtocol(protocolType);
        if (android.text.TextUtils.isEmpty(serviceType)) throw new IllegalArgumentException("Service type cannot be empty");
        final java.util.concurrent.Executor run = megler.Mdns.executor(executor);
        String type = megler.Mdns.typeName(serviceType);
        if (type == null) {
            run.execute(() -> listener.onStartDiscoveryFailed(serviceType, FAILURE_BAD_PARAMETERS));
            return;
        }
        megler.Mdns.Discovery d = new megler.Mdns.Discovery(type, serviceType, listener, run);
        claim(listener, d);
        android.util.Log.i(megler.Mdns.TAG, "nsd: " + megler.Native.packageName() + " discovers " + type);
        run.execute(() -> listener.onDiscoveryStarted(serviceType));
        d.start();
    }
    public void discoverServices(String serviceType, int protocolType, android.net.NetworkRequest request, java.util.concurrent.Executor executor, DiscoveryListener listener) {
        discoverServices(serviceType, protocolType, (android.net.Network) null, executor, listener);
    }
    public void discoverServices(DiscoveryRequest request, java.util.concurrent.Executor executor, DiscoveryListener listener) {
        discoverServices(request.getServiceType(), PROTOCOL_DNS_SD, request.getNetwork(), executor, listener);
    }
    public void stopServiceDiscovery(DiscoveryListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener cannot be null");
        Object d = release(listener);
        if (!(d instanceof megler.Mdns.Discovery)) {
            if (d != null) synchronized (sActive) { sActive.put(listener, d); }
            throw new IllegalArgumentException("listener not registered");
        }
        megler.Mdns.Discovery x = (megler.Mdns.Discovery) d;
        x.stop();
        x.executor.execute(() -> listener.onDiscoveryStopped(x.asked));
    }

    // ---- resolution
    public void resolveService(NsdServiceInfo info, ResolveListener listener) { resolveService(info, null, listener); }
    public void resolveService(NsdServiceInfo info, java.util.concurrent.Executor executor, ResolveListener listener) {
        if (info == null || listener == null) throw new IllegalArgumentException("NsdServiceInfo and listener cannot be null");
        final java.util.concurrent.Executor run = megler.Mdns.executor(executor);
        String type = megler.Mdns.typeName(info.getServiceType());
        if (type == null || android.text.TextUtils.isEmpty(info.getServiceName())) {
            run.execute(() -> listener.onResolveFailed(info, FAILURE_BAD_PARAMETERS));
            return;
        }
        megler.Mdns.Resolution r = new megler.Mdns.Resolution(info, type, new ResolveListener() {
            @Override public void onServiceResolved(NsdServiceInfo i) { if (release(listener) != null) listener.onServiceResolved(i); }
            @Override public void onResolveFailed(NsdServiceInfo i, int code) { if (release(listener) != null) listener.onResolveFailed(i, code); }
        }, run);
        claim(listener, r);
        r.start();
    }
    public void stopServiceResolution(ResolveListener listener) {
        Object r = release(listener);
        if (!(r instanceof megler.Mdns.Resolution)) throw new IllegalArgumentException("listener not registered");
        megler.Mdns.Resolution x = (megler.Mdns.Resolution) r;
        x.stop();
        x.executor.execute(() -> listener.onResolutionStopped(x.asked));
    }
    public void registerServiceInfoCallback(NsdServiceInfo info, java.util.concurrent.Executor executor, ServiceInfoCallback callback) {
        // (Android 14's updates of a resolved service: resolved once here, its updates not followed. The callback stays registered after it, as on Android: an app takes it back when it is done.)
        if (info == null || callback == null) throw new IllegalArgumentException("NsdServiceInfo and callback cannot be null");
        final java.util.concurrent.Executor run = megler.Mdns.executor(executor);
        String type = megler.Mdns.typeName(info.getServiceType());
        if (type == null || android.text.TextUtils.isEmpty(info.getServiceName())) {
            run.execute(() -> callback.onServiceInfoCallbackRegistrationFailed(FAILURE_BAD_PARAMETERS));
            return;
        }
        megler.Mdns.Resolution r = new megler.Mdns.Resolution(info, type, new ResolveListener() {
            @Override public void onServiceResolved(NsdServiceInfo i) { if (claimed(callback)) callback.onServiceUpdated(i); }
            @Override public void onResolveFailed(NsdServiceInfo i, int code) { if (release(callback) != null) callback.onServiceInfoCallbackRegistrationFailed(code); }
        }, run);
        claim(callback, r);
        r.start();
    }
    public void unregisterServiceInfoCallback(ServiceInfoCallback callback) {
        if (callback == null) throw new IllegalArgumentException("callback cannot be null");
        Object r = release(callback);
        if (!(r instanceof megler.Mdns.Resolution)) {
            if (r != null) synchronized (sActive) { sActive.put(callback, r); }
            throw new IllegalArgumentException("listener not registered");
        }
        megler.Mdns.Resolution x = (megler.Mdns.Resolution) r;
        x.stop();
        x.executor.execute(() -> callback.onServiceInfoCallbackUnregistered());
    }

    // ---- registration
    public void registerService(NsdServiceInfo info, int protocolType, RegistrationListener listener) { registerService(info, protocolType, null, listener); }
    public void registerService(NsdServiceInfo info, int protocolType, java.util.concurrent.Executor executor, RegistrationListener listener) {
        checkProtocol(protocolType);
        checkServiceInfoForRegistration(info);
        final java.util.concurrent.Executor run = megler.Mdns.executor(executor);
        final NsdServiceInfo copy = new NsdServiceInfo(info);
        String type = megler.Mdns.typeName(info.getServiceType());
        if (type == null) {
            run.execute(() -> listener.onRegistrationFailed(copy, FAILURE_BAD_PARAMETERS));
            return;
        }
        claim(listener, copy);
        megler.Mdns.handler().post(() -> {
            java.util.List<java.net.InetAddress> addresses = megler.Mdns.ownAddresses();
            if (megler.Mdns.groupSocket() == null || addresses.isEmpty()) {
                release(listener);
                android.util.Log.w(megler.Mdns.TAG, "nsd: " + copy.getServiceName() + " (" + type + ") cannot be registered: "
                    + (addresses.isEmpty() ? "the network has no address" : "port 5353 cannot be had here"));
                run.execute(() -> listener.onRegistrationFailed(copy, FAILURE_INTERNAL_ERROR));
                return;
            }
            megler.Mdns.Registration r = new megler.Mdns.Registration(copy, type, addresses);
            synchronized (sActive) { if (sActive.get(listener) != copy) return; sActive.put(listener, r); }
            megler.Mdns.listen(r);
            r.announce(false);
            megler.Mdns.handler().postDelayed(() -> { if (!r.ended) r.announce(false); }, 1000);
            android.util.Log.i(megler.Mdns.TAG, "nsd: " + copy.getServiceName() + " (" + type + ") registered on port " + copy.getPort() + ", host " + megler.Mdns.hostName() + " " + addresses);
            run.execute(() -> listener.onServiceRegistered(new NsdServiceInfo(copy)));
        });
    }
    public void registerService(AdvertisingRequest request, java.util.concurrent.Executor executor, RegistrationListener listener) {
        // (Android 16's request, whose class here is the generated stand-in that keeps no service: refused as one without it.)
        megler.Mdns.executor(executor).execute(() -> listener.onRegistrationFailed(null, FAILURE_BAD_PARAMETERS));
    }
    public void unregisterService(RegistrationListener listener) {
        Object r = release(listener);
        if (r == null) throw new IllegalArgumentException("listener not registered");
        final java.util.concurrent.Executor run = megler.Mdns.executor(null);
        if (r instanceof megler.Mdns.Registration) {
            megler.Mdns.Registration x = (megler.Mdns.Registration) r;
            x.ended = true;
            megler.Mdns.unlisten(x);
            megler.Mdns.handler().post(() -> x.announce(true));
            run.execute(() -> listener.onServiceUnregistered(new NsdServiceInfo(x.info)));
        } else {
            run.execute(() -> listener.onServiceUnregistered(new NsdServiceInfo((NsdServiceInfo) r)));
        }
    }
    public void registerOffloadEngine(String iface, long capabilities, long priority, java.util.concurrent.Executor executor, OffloadEngine engine) {}
    public void unregisterOffloadEngine(OffloadEngine engine) {}

    public interface DiscoveryListener {
        void onDiscoveryStarted(java.lang.String p0);
        void onDiscoveryStopped(java.lang.String p0);
        void onServiceFound(android.net.nsd.NsdServiceInfo p0);
        void onServiceLost(android.net.nsd.NsdServiceInfo p0);
        void onStartDiscoveryFailed(java.lang.String p0, int p1);
        void onStopDiscoveryFailed(java.lang.String p0, int p1);
    }
    public interface RegistrationListener {
        void onRegistrationFailed(android.net.nsd.NsdServiceInfo p0, int p1);
        void onServiceRegistered(android.net.nsd.NsdServiceInfo p0);
        void onServiceUnregistered(android.net.nsd.NsdServiceInfo p0);
        void onUnregistrationFailed(android.net.nsd.NsdServiceInfo p0, int p1);
    }
    public interface ResolveListener {
        default void onResolutionStopped(android.net.nsd.NsdServiceInfo p0) {}
        void onResolveFailed(android.net.nsd.NsdServiceInfo p0, int p1);
        void onServiceResolved(android.net.nsd.NsdServiceInfo p0);
        default void onStopResolutionFailed(android.net.nsd.NsdServiceInfo p0, int p1) {}
    }
    public interface ServiceInfoCallback {
        void onServiceInfoCallbackRegistrationFailed(int p0);
        void onServiceInfoCallbackUnregistered();
        void onServiceLost();
        void onServiceUpdated(android.net.nsd.NsdServiceInfo p0);
    }
}
