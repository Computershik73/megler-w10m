// Overlay of core/framework/gen-src/android/media/browse/MediaBrowser.java (tools/build-framework.sh).
// The generated class did nothing: connect() was never answered. This one is Android's: it binds the service, is told its root,
// its extras and its session's token, and passes on what the service has below an item, for as long as it is subscribed.
//
// Why. A music or podcast app's screens reach its own playback service so (androidx's MediaBrowserCompat is made of this class
// on every Android from 8 on, MediaBrowserServiceCompat of MediaBrowserService): without an answer the app has no controller,
// and its player's buttons do nothing. 13 of 32 real apps looked at name it.
//
// The service's side is called as the object it is (MediaBrowserService.ServiceBinder): an app's processes are all in one here.
// Each side's work is done on its own handler's thread, as on Android.
package android.media.browse;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.media.MediaDescription;
import android.media.session.MediaSession;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.ResultReceiver;
import android.service.media.MediaBrowserService;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class MediaBrowser {
    private static final String TAG = "MediaBrowser";
    public static final String EXTRA_PAGE = "android.media.browse.extra.PAGE";
    public static final String EXTRA_PAGE_SIZE = "android.media.browse.extra.PAGE_SIZE";
    private static final int DISCONNECTING = 0, DISCONNECTED = 1, CONNECTING = 2, CONNECTED = 3, SUSPENDED = 4;
    private static final String[] STATES = { "CONNECT_STATE_DISCONNECTING", "CONNECT_STATE_DISCONNECTED", "CONNECT_STATE_CONNECTING", "CONNECT_STATE_CONNECTED", "CONNECT_STATE_SUSPENDED" };

    private final Context mContext;
    private final ComponentName mServiceComponent;
    private final ConnectionCallback mCallback;
    private final Bundle mRootHints;
    private final Handler mHandler = new Handler();
    private final int mPid = android.os.Process.myPid();
    private final ArrayMap<String, Subscription> mSubscriptions = new ArrayMap<>();
    private volatile int mState = DISCONNECTED;
    private volatile String mRootId;
    private volatile MediaSession.Token mToken;
    private volatile Bundle mExtras;
    private Connection mConnection;
    private MediaBrowserService.ServiceBinder mService;
    private Client mClient;

    public MediaBrowser(Context context, ComponentName serviceComponent, ConnectionCallback callback, Bundle rootHints) {
        if (context == null) throw new IllegalArgumentException("context must not be null");
        if (serviceComponent == null) throw new IllegalArgumentException("service component must not be null");
        if (callback == null) throw new IllegalArgumentException("connection callback must not be null");
        mContext = context;
        mServiceComponent = serviceComponent;
        mCallback = callback;
        mRootHints = rootHints == null ? null : new Bundle(rootHints);
    }

    public void connect() {
        if (mState != DISCONNECTING && mState != DISCONNECTED)
            throw new IllegalStateException("connect() called while neither disconnecting nor disconnected (state=" + STATES[mState] + ")");
        mState = CONNECTING;
        mHandler.post(() -> {
            if (mState == DISCONNECTING) return;
            mState = CONNECTING;
            mConnection = new Connection();
            boolean bound = false;
            try {
                bound = mContext.bindService(new Intent(MediaBrowserService.SERVICE_INTERFACE).setComponent(mServiceComponent), mConnection, Context.BIND_AUTO_CREATE);
            } catch (Exception e) {
                Log.e(TAG, "Failed binding to service " + mServiceComponent);
            }
            if (!bound) {
                close();
                mCallback.onConnectionFailed();
            }
        });
    }
    public void disconnect() {
        /* (In any state. A connect() before this is done with is for after it.) */
        mState = DISCONNECTING;
        mHandler.post(() -> {
            if (mClient != null && mService != null) mService.disconnect(mClient);
            int state = mState;
            close();
            if (state != DISCONNECTING) mState = state;
        });
    }
    private void close() {
        if (mConnection != null) try { mContext.unbindService(mConnection); } catch (IllegalArgumentException e) {}
        mState = DISCONNECTED;
        mConnection = null;
        mService = null;
        mClient = null;
        mRootId = null;
        mToken = null;
    }

    public boolean isConnected() { return mState == CONNECTED; }
    private void connected(String what) { if (!isConnected()) throw new IllegalStateException(what + "() called while not connected (state=" + STATES[mState] + ")"); }
    public ComponentName getServiceComponent() { connected("getServiceComponent"); return mServiceComponent; }
    public String getRoot() { connected("getRoot"); return mRootId; }
    public Bundle getExtras() { connected("getExtras"); return mExtras; }
    public MediaSession.Token getSessionToken() { connected("getSessionToken"); return mToken; }

    public void subscribe(String parentId, SubscriptionCallback callback) { add(parentId, null, callback); }
    public void subscribe(String parentId, Bundle options, SubscriptionCallback callback) {
        if (options == null) throw new IllegalArgumentException("options cannot be null");
        add(parentId, new Bundle(options), callback);
    }
    private void add(String parentId, Bundle options, SubscriptionCallback callback) {
        if (TextUtils.isEmpty(parentId)) throw new IllegalArgumentException("parentId cannot be empty.");
        if (callback == null) throw new IllegalArgumentException("callback cannot be null");
        Subscription sub = mSubscriptions.get(parentId);
        if (sub == null) mSubscriptions.put(parentId, sub = new Subscription());
        sub.put(mContext, options, callback);
        /* (Not connected: the service is told of it once it is.) */
        if (isConnected()) mService.addSubscription(parentId, callback.mToken, options, mClient);
    }
    public void unsubscribe(String parentId) { remove(parentId, null); }
    public void unsubscribe(String parentId, SubscriptionCallback callback) {
        if (callback == null) throw new IllegalArgumentException("callback cannot be null");
        remove(parentId, callback);
    }
    private void remove(String parentId, SubscriptionCallback callback) {
        if (TextUtils.isEmpty(parentId)) throw new IllegalArgumentException("parentId cannot be empty.");
        Subscription sub = mSubscriptions.get(parentId);
        if (sub == null) return;
        if (callback == null) {
            if (isConnected()) mService.removeSubscription(parentId, null, mClient);
        } else for (int i = sub.callbacks.size() - 1; i >= 0; i--) if (sub.callbacks.get(i) == callback) {
            if (isConnected()) mService.removeSubscription(parentId, callback.mToken, mClient);
            sub.callbacks.remove(i);
            sub.options.remove(i);
        }
        if (callback == null || sub.callbacks.isEmpty()) mSubscriptions.remove(parentId);
    }
    public void getItem(String mediaId, ItemCallback cb) {
        if (TextUtils.isEmpty(mediaId)) throw new IllegalArgumentException("mediaId cannot be empty.");
        if (cb == null) throw new IllegalArgumentException("cb cannot be null.");
        if (!isConnected()) {
            Log.i(TAG, "Not connected, unable to retrieve the MediaItem.");
            mHandler.post(() -> cb.onError(mediaId));
            return;
        }
        mService.getMediaItem(mediaId, new ResultReceiver(mHandler) {
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (!isConnected()) return;
                if (code != 0 || data == null || !data.containsKey(MediaBrowserService.KEY_MEDIA_ITEM)) { cb.onError(mediaId); return; }
                Parcelable item = data.getParcelable(MediaBrowserService.KEY_MEDIA_ITEM);
                if (item != null && !(item instanceof MediaItem)) cb.onError(mediaId); else cb.onItemLoaded((MediaItem) item);
            }
        }, mClient);
    }

    /** The service's way back to one connection: a new one each time, so that what comes late of an old one is dropped. @hide */
    public final class Client {
        private boolean current(String what) {
            if (this == mClient && mState != DISCONNECTING && mState != DISCONNECTED) return true;
            if (mState != DISCONNECTING && mState != DISCONNECTED) Log.i(TAG, what + " for " + mServiceComponent + " with mServiceConnection=" + mConnection + " this=" + MediaBrowser.this);
            return false;
        }
        public void onConnect(String root, MediaSession.Token session, Bundle extras) {
            mHandler.post(() -> {
                if (!current("onConnect")) return;
                if (mState != CONNECTING) { Log.w(TAG, "onConnect from service while mState=" + STATES[mState] + "... ignoring"); return; }
                mRootId = root;
                mToken = session;
                mExtras = extras;
                mState = CONNECTED;
                mCallback.onConnected();
                for (Map.Entry<String, Subscription> e : new ArrayMap<>(mSubscriptions).entrySet())
                    for (int i = 0; i < e.getValue().callbacks.size() && isConnected(); i++) mService.addSubscription(e.getKey(), e.getValue().callbacks.get(i).mToken, e.getValue().options.get(i), this);
            });
        }
        public void onConnectFailed() {
            mHandler.post(() -> {
                Log.e(TAG, "onConnectFailed for " + mServiceComponent);
                if (!current("onConnectFailed")) return;
                if (mState != CONNECTING) { Log.w(TAG, "onConnect from service while mState=" + STATES[mState] + "... ignoring"); return; }
                close();
                mCallback.onConnectionFailed();
            });
        }
        public void onLoadChildren(String parentId, List<MediaItem> list, Bundle options) {
            mHandler.post(() -> {
                if (!current("onLoadChildren")) return;
                Subscription sub = mSubscriptions.get(parentId);
                SubscriptionCallback cb = sub == null ? null : sub.get(mContext, options);
                if (cb == null) return;
                if (options == null) { if (list == null) cb.onError(parentId); else cb.onChildrenLoaded(parentId, list); }
                else if (list == null) cb.onError(parentId, options); else cb.onChildrenLoaded(parentId, list, options);
            });
        }
    }

    private final class Connection implements ServiceConnection {
        private boolean current() { return mConnection == this && mState != DISCONNECTING && mState != DISCONNECTED; }
        private void run(Runnable r) { if (Thread.currentThread() == mHandler.getLooper().getThread()) r.run(); else mHandler.post(r); }
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            run(() -> {
                if (!current()) return;
                if (!(binder instanceof MediaBrowserService.ServiceBinder)) {
                    Log.e(TAG, mServiceComponent + " is no media browser service that can be reached here: " + binder);
                    close();
                    mCallback.onConnectionFailed();
                    return;
                }
                mService = (MediaBrowserService.ServiceBinder) binder;
                mClient = new Client();
                mState = CONNECTING;
                mService.connect(mContext.getPackageName(), mPid, Binder.getCallingUid(), mRootHints == null ? null : new Bundle(mRootHints), mClient);
            });
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            run(() -> {
                if (!current()) return;
                mService = null;
                mClient = null;
                mState = SUSPENDED;
                mCallback.onConnectionSuspended();
            });
        }
    }

    /** What is asked about one item: each callback with the options (a page of it) it was given with. */
    private static final class Subscription {
        final List<SubscriptionCallback> callbacks = new ArrayList<>();
        final List<Bundle> options = new ArrayList<>();
        private int at(Context c, Bundle o) {
            if (o != null) o.setClassLoader(c.getClassLoader());
            for (int i = 0; i < options.size(); i++) if (sameOptions(options.get(i), o)) return i;
            return -1;
        }
        SubscriptionCallback get(Context c, Bundle o) { int i = at(c, o); return i < 0 ? null : callbacks.get(i); }
        void put(Context c, Bundle o, SubscriptionCallback cb) {
            int i = at(c, o);
            if (i >= 0) callbacks.set(i, cb);
            else { callbacks.add(cb); options.add(o); }
        }
    }
    /** Whether two subscriptions ask for the same page of an item (Android's MediaBrowserUtils.areSameOptions). @hide */
    public static boolean sameOptions(Bundle a, Bundle b) { return a == b || page(a, EXTRA_PAGE) == page(b, EXTRA_PAGE) && page(a, EXTRA_PAGE_SIZE) == page(b, EXTRA_PAGE_SIZE); }
    private static int page(Bundle o, String key) { return o == null ? -1 : o.getInt(key, -1); }

    public static class ConnectionCallback {
        public ConnectionCallback() {}
        public void onConnected() {}
        public void onConnectionSuspended() {}
        public void onConnectionFailed() {}
        public void onDisconnected() {}
    }

    public static abstract class SubscriptionCallback {
        final Binder mToken = new Binder();
        public SubscriptionCallback() {}
        public void onChildrenLoaded(String parentId, List<MediaItem> children) {}
        public void onChildrenLoaded(String parentId, List<MediaItem> children, Bundle options) {}
        public void onError(String parentId) {}
        public void onError(String parentId, Bundle options) {}
    }

    public static abstract class ItemCallback {
        public ItemCallback() {}
        public void onItemLoaded(MediaItem item) {}
        public void onError(String mediaId) {}
    }

    public static class MediaItem implements Parcelable {
        public static final int FLAG_BROWSABLE = 1;
        public static final int FLAG_PLAYABLE = 2;
        private final int mFlags;
        private final MediaDescription mDescription;
        public MediaItem(MediaDescription description, int flags) {
            if (description == null) throw new IllegalArgumentException("description cannot be null");
            if (TextUtils.isEmpty(description.getMediaId())) throw new IllegalArgumentException("description must have a non-empty media id");
            mFlags = flags;
            mDescription = description;
        }
        private MediaItem(Parcel in) { mFlags = in.readInt(); mDescription = MediaDescription.CREATOR.createFromParcel(in); }
        @Override public int describeContents() { return 0; }
        @Override public void writeToParcel(Parcel out, int flags) { out.writeInt(mFlags); mDescription.writeToParcel(out, flags); }
        public static final Parcelable.Creator<MediaItem> CREATOR = new Parcelable.Creator<MediaItem>() {
            @Override public MediaItem createFromParcel(Parcel in) { return new MediaItem(in); }
            @Override public MediaItem[] newArray(int n) { return new MediaItem[n]; }
        };
        @Override public String toString() { return "MediaItem{mFlags=" + mFlags + ", mDescription=" + mDescription + '}'; }
        public int getFlags() { return mFlags; }
        public boolean isBrowsable() { return (mFlags & FLAG_BROWSABLE) != 0; }
        public boolean isPlayable() { return (mFlags & FLAG_PLAYABLE) != 0; }
        public MediaDescription getDescription() { return mDescription; }
        public String getMediaId() { return mDescription.getMediaId(); }
    }
}
