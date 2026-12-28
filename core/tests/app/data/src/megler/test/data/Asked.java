package megler.test.data;

import android.app.Activity;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.os.health.HealthStats;
import android.os.health.SystemHealthManager;
import android.os.storage.StorageManager;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.View;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Small things that apps ask of the framework, by the logs of their runs, and that answered as a signature does: null, 0 or nothing. Each is to be what Android says
 * where there is nothing to tell -- no statistics, no carrier known -- or what the app itself has set.
 */
final class Asked {
    private Asked() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    static String answers(Activity a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final int none = TrafficStats.getThreadStatsTag(), was = TrafficStats.getAndSetThreadStatsTag(7), set = TrafficStats.getThreadStatsTag();
        final int[] other = new int[1];
        final Thread t = new Thread(() -> other[0] = TrafficStats.getThreadStatsTag());
        t.start();
        t.join();
        TrafficStats.clearThreadStatsTag();
        is(bad, "a thread's traffic tag", "-1 -1 7 -1 -1", none + " " + was + " " + set + " " + other[0] + " " + TrafficStats.getThreadStatsTag());

        // What goes over the app's sockets is counted, for its own uid and in all; another's is not its to know.
        final int own = android.os.Process.myUid();
        final long[] before = { TrafficStats.getUidRxBytes(own), TrafficStats.getTotalTxBytes(), TrafficStats.getUidRxPackets(own), TrafficStats.getUidTxPackets(own) };
        try (java.net.ServerSocket door = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")); java.net.Socket out = new java.net.Socket(door.getInetAddress(), door.getLocalPort());
             java.net.Socket in = door.accept()) {
            out.getOutputStream().write(new byte[3000]);
            final java.io.DataInputStream d = new java.io.DataInputStream(in.getInputStream());
            d.readFully(new byte[3000]);
        }
        is(bad, "3000 bytes sent and received", "true true true true", (TrafficStats.getUidRxBytes(own) - before[0] >= 3000) + " " + (TrafficStats.getTotalTxBytes() - before[1] >= 3000) + " "
            + (TrafficStats.getUidRxPackets(own) > before[2]) + " " + (TrafficStats.getUidTxPackets(own) > before[3]));
        is(bad, "another's traffic, and TCP's", "-1 -1", TrafficStats.getUidRxBytes(own + 1) + " " + TrafficStats.getUidTcpRxBytes(own));
        is(bad, "a subscription there is none of", "-1 -1", SubscriptionManager.getDefaultSubscriptionId() + " " + SubscriptionManager.getDefaultDataSubscriptionId());

        final int[] told = new int[1];
        SubscriptionManager.class.getMethod("addOnSubscriptionsChangedListener", Executor.class, SubscriptionManager.OnSubscriptionsChangedListener.class)
            .invoke(a.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE), (Executor) Runnable::run, new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override public void onSubscriptionsChanged() { told[0]++; }
            });
        is(bad, "a listener of the subscriptions is told as it comes", 1, told[0]);
        is(bad, "a carrier nobody knows", -1, ((TelephonyManager) a.getSystemService(Context.TELEPHONY_SERVICE)).getSimCarrierId());

        final StorageManager storage = a.getSystemService(StorageManager.class);
        final long quota = storage.getCacheQuotaBytes(StorageManager.UUID_DEFAULT);
        is(bad, "a cache may be 64 to 512 MB", true, quota >= 64L << 20 && quota <= 512L << 20);
        is(bad, "a cache's size", true, storage.getCacheSizeBytes(StorageManager.UUID_DEFAULT) > 0);
        String refused = "no";
        try { storage.allocateBytes(StorageManager.UUID_DEFAULT, Long.MAX_VALUE); } catch (java.io.IOException e) { refused = "yes"; }
        is(bad, "more room than there is", "yes", refused);

        final NetworkStatsManager traffic = a.getSystemService(NetworkStatsManager.class);
        final NetworkStats all = traffic.querySummary(ConnectivityManager.TYPE_WIFI, "", 0, System.currentTimeMillis());
        is(bad, "traffic nobody counted", "false 0", all.hasNextBucket() + " " + traffic.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, "", 0, 1).getRxBytes());
        final HealthStats health = a.getSystemService(SystemHealthManager.class).takeMyUidSnapshot();
        is(bad, "a health nobody measured", "UidHealthStats false", health.getDataType() + " " + health.hasMeasurement(1));

        final ApplicationInfo plain = new ApplicationInfo();
        plain.packageName = a.getPackageName();
        is(bad, "the icon of an app that has none", true, plain.loadIcon(a.getPackageManager()) != null);
        is(bad, "a rectangle, short", "[1.0,2.0][3.5,4.0]", new RectF(1, 2, 3.5f, 4).toShortString());
        final View one = new View(a), two = new View(a);
        is(bad, "each view's drawing has a number of its own", "true true", (one.getUniqueDrawingId() == one.getUniqueDrawingId()) + " " + (one.getUniqueDrawingId() != two.getUniqueDrawingId()));
        Log.wtf("DataTest", "what a terrible failure, with its cause", new IllegalStateException("the cause of it"));
        return bad.toString();
    }

    static String shortcuts(Activity a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final ShortcutManager m = a.getSystemService(ShortcutManager.class);
        final ShortcutInfo x = info(a, "x", 0), y = info(a, "y", 1);
        is(bad, "how many, how large", "15 true", m.getMaxShortcutCountPerActivity() + " " + (m.getIconMaxWidth() > 0 && m.getIconMaxHeight() == m.getIconMaxWidth()));
        is(bad, "set", "true x,y", m.setDynamicShortcuts(Arrays.asList(x, y)) + " " + ids(m));
        final ShortcutInfo got = m.getDynamicShortcuts().get(0);
        is(bad, "as it was made", "x's label " + a.getPackageName() + " megler.x true true", got.getShortLabel() + " " + got.getPackage() + " " + got.getIntent().getAction() + " " + got.isEnabled() + " " + got.isDynamic());
        is(bad, "updated", "true another y's label", m.updateShortcuts(Arrays.asList(new ShortcutInfo.Builder(a, "x").setShortLabel("another").build(), info(a, "nobody", 0)))
            + " " + m.getDynamicShortcuts().get(0).getShortLabel() + " " + m.getDynamicShortcuts().get(1).getShortLabel());
        final ShortcutInfo[] many = new ShortcutInfo[14];
        for (int i = 0; i < many.length; i++) many[i] = info(a, "m" + i, 9);
        String refused = "no";
        try { m.addDynamicShortcuts(Arrays.asList(many)); } catch (IllegalArgumentException e) { refused = "yes"; }
        is(bad, "too many", "yes x,y", refused + " " + ids(m));
        is(bad, "as many as may be", true, m.addDynamicShortcuts(Arrays.asList(many).subList(0, 13)) && m.getDynamicShortcuts().size() == 15);
        ShortcutManager.class.getMethod("pushDynamicShortcut", ShortcutInfo.class).invoke(m, info(a, "new", 0));
        is(bad, "one pushes the last out", "15 true false", m.getDynamicShortcuts().size() + " " + ids(m).contains("new") + " " + ids(m).contains("m12"));
        m.removeDynamicShortcuts(Arrays.asList("x"));
        is(bad, "one removed", 14, m.getDynamicShortcuts().size());
        m.removeAllDynamicShortcuts();
        is(bad, "none", 0, m.getDynamicShortcuts().size());
        return bad.toString();
    }
    private static ShortcutInfo info(Context c, String id, int rank) {
        return new ShortcutInfo.Builder(c, id).setShortLabel(id + "'s label").setIntent(new Intent("megler." + id)).setRank(rank).build();
    }
    private static String ids(ShortcutManager m) {
        final List<ShortcutInfo> all = m.getDynamicShortcuts();
        final StringBuilder s = new StringBuilder();
        for (ShortcutInfo i : all) s.append(s.length() == 0 ? "" : ",").append(i.getId());
        return s.toString();
    }
}
