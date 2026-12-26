package megler.test.data;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaDescription;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Parcel;
import android.os.Process;
import android.service.media.MediaBrowserService;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A music app's screen and its playback service (MediaBrowser, MediaBrowserService): what androidx's classes of those names are
 * made of. The service is this app's own; the client has a thread of its own, and what each side hears is asked for in its order.
 * The line "media-browser ok", or what was heard instead.
 */
final class MediaBrowsing {
    private MediaBrowsing() {}

    private static final LinkedBlockingQueue<String> sHeard = new LinkedBlockingQueue<>();
    private static volatile Music sMusic;
    private static String next() throws InterruptedException { return String.valueOf(sHeard.poll(10, TimeUnit.SECONDS)); }

    public static final class Music extends MediaBrowserService {
        private final ArrayList<MediaBrowser.MediaItem> mItems = new ArrayList<>();
        private MediaSession mSession;
        private void add(int i) {
            Bundle extras = new Bundle();
            extras.putInt("n", i);
            mItems.add(new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId("item" + i).setTitle("Track " + i).setExtras(extras).build(),
                                                  i == 0 ? MediaBrowser.MediaItem.FLAG_BROWSABLE : MediaBrowser.MediaItem.FLAG_PLAYABLE));
        }
        @Override public void onCreate() {
            super.onCreate();
            for (int i = 0; i < 5; i++) add(i);
            mSession = new MediaSession(this, "Music");
            mSession.setCallback(new MediaSession.Callback() { @Override public void onPlay() { sHeard.add("play"); } });
            /* (A client is connected once there is a token, not before.) */
            new Handler().postDelayed(() -> { sHeard.add("token"); setSessionToken(mSession.getSessionToken()); }, 300);
            sMusic = this;
        }
        @Override public void onDestroy() { mSession.release(); sHeard.add("destroyed"); super.onDestroy(); }
        @Override public BrowserRoot onGetRoot(String pkg, int uid, Bundle hints) {
            MediaSessionManager.RemoteUserInfo who = getCurrentBrowserInfo();
            sHeard.add("root for " + hints.getString("who") + getBrowserRootHints().getString("who")
                    + (getPackageName().equals(pkg) && pkg.equals(who.getPackageName()) && uid == Process.myUid() && who.getUid() == uid && who.getPid() == Process.myPid() ? "" : ", a stranger: " + pkg + " " + uid + " " + who.getPid()));
            if (hints.getBoolean("refuse")) return null;
            Bundle extras = new Bundle();
            extras.putInt("k", 5);
            return new BrowserRoot("root", extras);
        }
        @Override public void onLoadChildren(String parent, Result<List<MediaBrowser.MediaItem>> result) {
            result.detach();
            new Handler().post(() -> result.sendResult("root".equals(parent) ? mItems : null));
        }
        @Override public void onLoadItem(String id, Result<MediaBrowser.MediaItem> result) {
            for (MediaBrowser.MediaItem i : mItems) if (id.equals(i.getMediaId())) { result.sendResult(i); return; }
            result.sendResult(null);
        }
    }

    private interface Work { void run() throws Exception; }
    /** Done on the client's thread, and waited for. */
    private static void on(Handler h, Work w) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Throwable[] thrown = new Throwable[1];
        h.post(() -> { try { w.run(); } catch (Throwable e) { thrown[0] = e; } done.countDown(); });
        if (!done.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("the client's thread does not come back");
        if (thrown[0] != null) throw new IllegalStateException(thrown[0]);
    }
    private static MediaBrowser client(Context c, String name, Class<?> service, boolean refuse) {
        Bundle hints = new Bundle();
        hints.putString("who", name);
        hints.putBoolean("refuse", refuse);
        return new MediaBrowser(c, new ComponentName(c, service), new MediaBrowser.ConnectionCallback() {
            @Override public void onConnected() { sHeard.add(name + " connected"); }
            @Override public void onConnectionFailed() { sHeard.add(name + " failed"); }
            @Override public void onConnectionSuspended() { sHeard.add(name + " suspended"); }
        }, hints);
    }
    private static String ids(List<MediaBrowser.MediaItem> items) {
        StringBuilder s = new StringBuilder();
        for (MediaBrowser.MediaItem i : items) s.append(' ').append(i.getMediaId()).append(i.isBrowsable() ? "/" : "").append(i.isPlayable() ? "" : "-");
        return s.toString();
    }
    private static final class Children extends MediaBrowser.SubscriptionCallback {
        private final String mName;
        Children(String name) { mName = name; }
        @Override public void onChildrenLoaded(String parent, List<MediaBrowser.MediaItem> items) { sHeard.add(mName + " of " + parent + ":" + ids(items)); }
        @Override public void onChildrenLoaded(String parent, List<MediaBrowser.MediaItem> items, Bundle options) { sHeard.add(mName + " of " + parent + " page " + options.getInt(MediaBrowser.EXTRA_PAGE) + ":" + ids(items)); }
        @Override public void onError(String parent) { sHeard.add(mName + " of " + parent + ": error"); }
    }
    private static final class Item extends MediaBrowser.ItemCallback {
        @Override public void onItemLoaded(MediaBrowser.MediaItem i) { sHeard.add("item " + (i == null ? null : i.getDescription().getTitle() + " " + i.getDescription().getExtras().getInt("n"))); }
        @Override public void onError(String id) { sHeard.add("item " + id + ": error"); }
    }
    private static void same(StringBuilder bad, String what, String want, String got) { if (!want.equals(got)) bad.append("; ").append(what).append(": ").append(got).append(", not ").append(want); }

    static void start(Context c) {
        new Thread(() -> {
            String bad;
            try { bad = all(c); } catch (Throwable e) { Log.w("DataTest", "media-browser", e); bad = "; " + e; }
            Log.i("DataTest", "media-browser " + (bad.isEmpty() ? "ok" : "FAILED" + bad));
        }, "browsing-test").start();
    }

    private static String all(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        /* As androidx's service hands its items over: the flags, then the description's own parcel. */
        Parcel p = Parcel.obtain();
        p.writeInt(MediaBrowser.MediaItem.FLAG_PLAYABLE);
        new MediaDescription.Builder().setMediaId("m").setTitle("T").setSubtitle("S").setMediaUri(android.net.Uri.parse("http://127.0.0.1/a")).build().writeToParcel(p, 0);
        p.writeInt(77);
        p.setDataPosition(0);
        MediaBrowser.MediaItem read = MediaBrowser.MediaItem.CREATOR.createFromParcel(p);
        same(bad, "an item's parcel", "MediaItem{mFlags=2, mDescription=T, S, null} m http://127.0.0.1/a 77", read + " " + read.getMediaId() + " " + read.getDescription().getMediaUri() + " " + p.readInt());
        p.recycle();

        HandlerThread thread = new HandlerThread("browsing");
        thread.start();
        Handler h = new Handler(thread.getLooper());
        MediaBrowser[] b = new MediaBrowser[1];
        on(h, () -> { b[0] = client(c, "nobody", Object.class, false); b[0].connect(); });
        same(bad, "no such service", "nobody failed", next());

        Children whole = new Children("whole"), page = new Children("page");
        on(h, () -> {
            b[0] = client(c, "a", Music.class, false);
            try { b[0].getRoot(); bad.append("; a root before it is connected"); } catch (IllegalStateException right) {}
            b[0].subscribe("root", whole);
            b[0].connect();
            try { b[0].connect(); bad.append("; connected twice"); } catch (IllegalStateException right) {}
        });
        same(bad, "connecting", "root for aa", next());
        same(bad, "waiting for the session", "token", next());
        same(bad, "with the session", "a connected", next());
        same(bad, "what was subscribed to before", "whole of root: item0/- item1 item2 item3 item4", next());
        on(h, () -> same(bad, "what the service said", "root 5 true true", b[0].getRoot() + " " + b[0].getExtras().getInt("k") + " " + b[0].isConnected() + " " + sMusic.getSessionToken().equals(b[0].getSessionToken())));

        MediaBrowser[] refused = new MediaBrowser[1];
        on(h, () -> { refused[0] = client(c, "b", Music.class, true); refused[0].connect(); });
        same(bad, "another client", "root for bb", next());
        same(bad, "a client refused", "b failed", next());

        Bundle second = new Bundle();
        second.putInt(MediaBrowser.EXTRA_PAGE, 1);
        second.putInt(MediaBrowser.EXTRA_PAGE_SIZE, 2);
        on(h, () -> b[0].subscribe("root", second, page));
        same(bad, "a page", "page of root page 1: item2 item3", next());
        on(h, () -> b[0].subscribe("nothing", new Children("none")));
        same(bad, "an item with nothing to show", "none of nothing: error", next());
        new Handler(c.getMainLooper()).post(() -> { sMusic.add(5); sMusic.notifyChildrenChanged("root"); });
        same(bad, "a change", "whole of root: item0/- item1 item2 item3 item4 item5", next());
        same(bad, "a change of the page", "page of root page 1: item2 item3", next());
        on(h, () -> { b[0].unsubscribe("root", whole); b[0].getItem("item5", new Item()); });
        same(bad, "one item", "item Track 5 5", next());
        on(h, () -> b[0].getItem("missing", new Item()));
        same(bad, "an item that is not there", "item null", next());
        new Handler(c.getMainLooper()).post(() -> sMusic.notifyChildrenChanged("root"));
        same(bad, "a change once one of two has left", "page of root page 1: item2 item3", next());
        on(h, () -> new MediaController(c, b[0].getSessionToken()).getTransportControls().play());
        same(bad, "the player's button", "play", next());
        on(h, () -> { b[0].disconnect(); same(bad, "disconnected", "false", String.valueOf(b[0].isConnected())); });
        same(bad, "with its last client gone", "destroyed", next());
        if (!sHeard.isEmpty()) bad.append("; heard besides: ").append(sHeard);
        thread.quitSafely();
        return bad.toString();
    }
}
