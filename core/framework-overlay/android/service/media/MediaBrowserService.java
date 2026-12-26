// Overlay of core/framework/gen-src/android/service/media/MediaBrowserService.java (tools/build-framework.sh).
// The generated class gave no binder and asked its service nothing. This one is Android's: a client is given the root the service
// names for it, the session's token once there is one, and what the service has below each item the client is subscribed to, again
// each time the service says that it changed. The other side of it, and why, is in android/media/browse/MediaBrowser.java here.
package android.service.media;

import android.app.Service;
import android.content.Intent;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager.RemoteUserInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.util.ArrayMap;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

public abstract class MediaBrowserService extends Service {
    @Override public void dump(java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {}
    private static final String TAG = "MediaBrowserService";
    public static final String SERVICE_INTERFACE = "android.media.browse.MediaBrowserService";
    public static final String KEY_MEDIA_ITEM = "media_item";
    /* (What a service that does not take the options, or does not give single items, leaves to this class.) */
    private static final int OPTIONS_LEFT = 1, NO_ITEMS = 2;

    private final ArrayMap<MediaBrowser.Client, Connection> mConnections = new ArrayMap<>();
    private final Handler mHandler = new Handler();
    private final ServiceBinder mBinder = new ServiceBinder(this);
    private Connection mCurrent;
    private MediaSession.Token mSession;

    public MediaBrowserService() {}

    private static final class Connection {
        final String pkg;
        final int pid, uid;
        final Bundle hints;
        final MediaBrowser.Client client;
        BrowserRoot root;
        final HashMap<String, List<Subscriber>> subscribers = new HashMap<>();
        Connection(String p, int pi, int u, Bundle h, MediaBrowser.Client c) { pkg = p; pid = pi; uid = u; hints = h; client = c; }
    }
    private static final class Subscriber {
        final IBinder token;
        final Bundle options;
        Subscriber(IBinder t, Bundle o) { token = t; options = o; }
    }

    /** What a client of the service is given: each call is done on the service's own thread. @hide */
    public static final class ServiceBinder extends Binder {
        private final MediaBrowserService mService;
        ServiceBinder(MediaBrowserService s) { super(SERVICE_INTERFACE); mService = s; }
        public void connect(String pkg, int pid, int uid, Bundle hints, MediaBrowser.Client client) { mService.mHandler.post(() -> mService.connect(new Connection(pkg, pid, uid, hints, client))); }
        public void disconnect(MediaBrowser.Client client) { mService.mHandler.post(() -> mService.mConnections.remove(client)); }
        public void addSubscription(String id, IBinder token, Bundle options, MediaBrowser.Client client) { of(client, "addSubscription", id, c -> mService.subscribe(id, c, token, options)); }
        public void removeSubscription(String id, IBinder token, MediaBrowser.Client client) { of(client, "removeSubscription", id, c -> mService.unsubscribe(id, c, token)); }
        public void getMediaItem(String id, ResultReceiver receiver, MediaBrowser.Client client) { of(client, "getMediaItem", id, c -> mService.loadItem(id, c, receiver)); }
        private void of(MediaBrowser.Client client, String what, String id, java.util.function.Consumer<Connection> work) {
            mService.mHandler.post(() -> {
                Connection c = mService.mConnections.get(client);
                if (c == null) Log.w(TAG, what + " for callback that isn't registered id=" + id); else work.accept(c);
            });
        }
    }

    private void connect(Connection c) {
        mCurrent = c;
        try { c.root = onGetRoot(c.pkg, c.uid, c.hints); } finally { mCurrent = null; }
        if (c.root == null) {
            Log.i(TAG, "No root for client " + c.pkg + " from service " + getClass().getName());
            c.client.onConnectFailed();
            return;
        }
        mConnections.put(c.client, c);
        if (mSession != null) c.client.onConnect(c.root.getRootId(), mSession, c.root.getExtras());
    }
    private void subscribe(String id, Connection c, IBinder token, Bundle options) {
        List<Subscriber> all = c.subscribers.get(id);
        if (all == null) c.subscribers.put(id, all = new ArrayList<>());
        for (Subscriber s : all) if (s.token == token && MediaBrowser.sameOptions(options, s.options)) return;
        all.add(new Subscriber(token, options));
        loadChildren(id, c, options);
    }
    private void unsubscribe(String id, Connection c, IBinder token) {
        List<Subscriber> all = c.subscribers.get(id);
        boolean had = all != null && (token == null || all.removeIf(s -> s.token == token));
        if (had && (token == null || all.isEmpty())) c.subscribers.remove(id);
        if (!had) Log.w(TAG, "removeSubscription called for " + id + " which is not subscribed");
    }
    private void loadChildren(String id, Connection c, Bundle options) {
        Result<List<MediaBrowser.MediaItem>> result = new Result<List<MediaBrowser.MediaItem>>(id) {
            @Override void sent(List<MediaBrowser.MediaItem> list, int flags) {
                if (mConnections.get(c.client) != c) return;            /* (gone meanwhile) */
                List<MediaBrowser.MediaItem> part = (flags & OPTIONS_LEFT) != 0 ? page(list, options) : list;
                c.client.onLoadChildren(id, part == null ? null : new ArrayList<>(part), options);
            }
        };
        mCurrent = c;
        try { if (options == null) onLoadChildren(id, result); else onLoadChildren(id, result, options); } finally { mCurrent = null; }
        if (!result.done()) throw new IllegalStateException("onLoadChildren must call detach() or sendResult() before returning for package=" + c.pkg + " id=" + id);
    }
    private static List<MediaBrowser.MediaItem> page(List<MediaBrowser.MediaItem> list, Bundle options) {
        if (list == null) return null;
        int page = options.getInt(MediaBrowser.EXTRA_PAGE, -1), size = options.getInt(MediaBrowser.EXTRA_PAGE_SIZE, -1);
        if (page == -1 && size == -1) return list;
        int from = size * page;
        if (page < 0 || size < 1 || from >= list.size()) return Collections.emptyList();
        return list.subList(from, Math.min(from + size, list.size()));
    }
    private void loadItem(String id, Connection c, ResultReceiver receiver) {
        Result<MediaBrowser.MediaItem> result = new Result<MediaBrowser.MediaItem>(id) {
            @Override void sent(MediaBrowser.MediaItem item, int flags) {
                if (mConnections.get(c.client) != c) return;
                if ((flags & NO_ITEMS) != 0) { receiver.send(-1, null); return; }
                Bundle data = new Bundle();
                data.putParcelable(KEY_MEDIA_ITEM, item);
                receiver.send(0, data);
            }
        };
        mCurrent = c;
        try { onLoadItem(id, result); } finally { mCurrent = null; }
        if (!result.done()) throw new IllegalStateException("onLoadItem must call detach() or sendResult() before returning for id=" + id);
    }

    @Override public IBinder onBind(Intent intent) { return SERVICE_INTERFACE.equals(intent.getAction()) ? mBinder : null; }
    public abstract BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints);
    public abstract void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result);
    public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result, Bundle options) {
        result.mFlags = OPTIONS_LEFT;
        onLoadChildren(parentId, result);
    }
    public void onLoadItem(String itemId, Result<MediaBrowser.MediaItem> result) {
        result.mFlags = NO_ITEMS;
        result.sendResult(null);
    }

    public void setSessionToken(MediaSession.Token token) {
        if (token == null) throw new IllegalArgumentException("Session token may not be null.");
        if (mSession != null) throw new IllegalStateException("The session token has already been set.");
        mSession = token;
        mHandler.post(() -> { for (Connection c : new ArrayList<>(mConnections.values())) c.client.onConnect(c.root.getRootId(), token, c.root.getExtras()); });
    }
    public MediaSession.Token getSessionToken() { return mSession; }
    private Connection current() {
        if (mCurrent == null) throw new IllegalStateException("This should be called inside of onGetRoot or onLoadChildren or onLoadItem methods");
        return mCurrent;
    }
    public final Bundle getBrowserRootHints() { Bundle hints = current().hints; return hints == null ? null : new Bundle(hints); }
    public final RemoteUserInfo getCurrentBrowserInfo() { Connection c = current(); return new RemoteUserInfo(c.pkg, c.pid, c.uid); }

    public void notifyChildrenChanged(String parentId) { changed(parentId, null); }
    public void notifyChildrenChanged(String parentId, Bundle options) {
        if (options == null) throw new IllegalArgumentException("options cannot be null in notifyChildrenChanged");
        changed(parentId, options);
    }
    private void changed(String parentId, Bundle options) {
        if (parentId == null) throw new IllegalArgumentException("parentId cannot be null in notifyChildrenChanged");
        mHandler.post(() -> {
            for (Connection c : new ArrayList<>(mConnections.values())) {
                List<Subscriber> all = c.subscribers.get(parentId);
                if (all != null) for (Subscriber s : new ArrayList<>(all)) if (overlap(options, s.options)) loadChildren(parentId, c, s.options);
            }
        });
    }
    /* Whether what changed and what is subscribed to have an item in common, each a page of the item's children or all of them. */
    private static boolean overlap(Bundle a, Bundle b) {
        long[] x = range(a), y = range(b);
        return x[0] <= y[1] && y[0] <= x[1];
    }
    private static long[] range(Bundle o) {
        int page = o == null ? -1 : o.getInt(MediaBrowser.EXTRA_PAGE, -1), size = o == null ? -1 : o.getInt(MediaBrowser.EXTRA_PAGE_SIZE, -1);
        return page == -1 || size == -1 ? new long[] { 0, Integer.MAX_VALUE } : new long[] { (long) page * size, (long) page * size + size - 1 };
    }

    /** What the service answers with, at once or, after detach(), when it has it. */
    public class Result<T> {
        private final Object mOf;
        private boolean mDetached, mSent;
        private int mFlags;
        Result(Object of) { mOf = of; }
        public void sendResult(T result) {
            if (mSent) throw new IllegalStateException("sendResult() called twice for: " + mOf);
            mSent = true;
            sent(result, mFlags);
        }
        public void detach() {
            if (mDetached) throw new IllegalStateException("detach() called when detach() had already been called for: " + mOf);
            if (mSent) throw new IllegalStateException("detach() called when sendResult() had already been called for: " + mOf);
            mDetached = true;
        }
        boolean done() { return mDetached || mSent; }
        void sent(T result, int flags) {}
    }

    public static final class BrowserRoot {
        public static final String EXTRA_EXCLUDE_CAPABILITIES = "android.service.media.extra.EXCLUDE_CAPABILITIES";
        public static final String EXTRA_OFFLINE = "android.service.media.extra.OFFLINE";
        public static final String EXTRA_RECENT = "android.service.media.extra.RECENT";
        public static final String EXTRA_SUGGESTED = "android.service.media.extra.SUGGESTED";
        private final String mRootId;
        private final Bundle mExtras;
        public BrowserRoot(String rootId, Bundle extras) {
            if (rootId == null) throw new IllegalArgumentException("The root id in BrowserRoot cannot be null. Use null for BrowserRoot instead.");
            mRootId = rootId;
            mExtras = extras;
        }
        public String getRootId() { return mRootId; }
        public Bundle getExtras() { return mExtras; }
    }
}
