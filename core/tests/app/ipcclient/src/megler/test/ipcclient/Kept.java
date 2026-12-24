package megler.test.ipcclient;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceItem;
import android.app.slice.SliceSpec;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PatternMatcher;
import android.util.ArraySet;
import android.util.Log;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;

/**
 * The framework's objects that Megler's parcel keeps as themselves, to the host and back: the host reads each with its
 * CREATOR and writes it again (its transaction 14), and here every one is compared with what went.
 *   kept-filters       IntentFilters in a typed array: actions, categories, schemes, an authority, a path, a type, a priority
 *   kept-package       a PackageInfo whose two services and itself share one ApplicationInfo, which holds itself in its metaData
 *   kept-network       a NetworkRequest
 *   kept-notification  a Notification with a PendingIntent of this app's, an action and a picture
 *   kept-credentials   Android 14's GetCredentialRequest, its options' bundles and allowed providers
 *   kept-slice         a Slice of a text, an Icon of a picture and an action with a slice in it
 *   kept-bundle        a Bundle with pictures of three kinds, a TreeMap, a LinkedHashMap, an ArraySet, and an object bound to this
 *                      process, which alone is null there
 */
final class Kept {
    private static final String TAG = "IpcClient";
    private final Context context;
    private final IBinder service;

    Kept(Context context, IBinder service) { this.context = context; this.service = service; }

    /** What failed, or null. */
    String check() throws Exception {
        ArrayList<Parcelable> sent = new ArrayList<>();
        PackageInfo pack = pack();
        NetworkRequest request = new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
        Notification notification = notification();
        Parcelable credentials = credentials();
        Slice slice = slice();
        sent.addAll(Arrays.asList(pack, request, notification, credentials, slice));
        IntentFilter[] filters = { new IntentFilter("com.example.CHANGED"), new IntentFilter("second") };
        filters[0].addCategory("category");
        filters[0].addDataScheme("wear");
        filters[0].addDataAuthority("*.example.com", "8080");
        filters[0].addDataPath("/games/", PatternMatcher.PATTERN_PREFIX);
        filters[0].addDataType("text/plain");
        filters[0].setPriority(7);
        Bundle bundle = bundle();

        Parcel d = Main.ask(), r = Parcel.obtain();
        d.writeInt(sent.size());
        for (Parcelable p : sent) { d.writeString(p.getClass().getName()); p.writeToParcel(d, 0); }
        d.writeTypedArray(filters, 0);
        d.writeBundle(bundle);
        d.writeString("end");
        service.transact(14, d, r, 0);
        r.readException();
        ArrayList<Object> back = new ArrayList<>();
        for (Parcelable p : sent) back.add(((Parcelable.Creator<?>) p.getClass().getField("CREATOR").get(null)).createFromParcel(r));
        IntentFilter[] f = r.createTypedArray(IntentFilter.CREATOR);
        Bundle b = r.readBundle(getClass().getClassLoader());
        String end = r.readString();
        d.recycle(); r.recycle();
        for (int k = 0; k < sent.size(); k++) if (back.get(k) == null || back.get(k) == sent.get(k)) return "kept: a " + sent.get(k).getClass().getName() + " came back as " + (back.get(k) == null ? "null" : "itself");
        if (!"end".equals(end)) return "kept: what follows them is " + end;

        if (f == null || f.length != 2 || f[0] == null || f[1] == null) return "kept-filters: " + Arrays.toString(f);
        boolean ok = f[0].hasAction("com.example.CHANGED") && f[0].countActions() == 1 && f[0].hasCategory("category") && f[0].hasDataScheme("wear") && f[0].hasDataType("text/plain")
            && f[0].countDataAuthorities() == 1 && "*.example.com".equals(f[0].getDataAuthority(0).getHost()) && f[0].getDataAuthority(0).getPort() == 8080
            && f[0].countDataPaths() == 1 && "/games/".equals(f[0].getDataPath(0).getPath()) && f[0].getDataPath(0).getType() == PatternMatcher.PATTERN_PREFIX
            && f[0].getPriority() == 7 && f[0].getDataAuthority(0).match(Uri.parse("wear://a.example.com:8080/games/7")) > 0 && f[0].getDataPath(0).match("/games/7")
            && f[1].hasAction("second") && f[1].countCategories() == 0 && f[1].countDataSchemes() == 0;
        if (!ok) return "kept-filters: priority " + f[0].getPriority() + ", authorities " + f[0].countDataAuthorities() + ", paths " + f[0].countDataPaths() + ", the second " + f[1].countActions();
        Log.i(TAG, "kept-filters: ok");

        PackageInfo pi = (PackageInfo) back.get(0);
        ApplicationInfo ai = pi.applicationInfo;
        ok = "com.example".equals(pi.packageName) && pi.versionCode == 41 && Arrays.equals(new String[] { "a.PERMISSION", "b.PERMISSION" }, pi.requestedPermissions)
            && ai != null && ai.uid == 10123 && ai.metaData != null && ai.metaData.getInt("number") == 5 && pi.services != null && pi.services.length == 2
            && "First".equals(pi.services[0].name) && "Second".equals(pi.services[1].name) && pi.services[0].exported && !pi.services[1].exported;
        if (!ok) return "kept-package: " + pi.packageName + " " + pi.versionCode + " " + Arrays.toString(pi.requestedPermissions) + " " + Arrays.toString(pi.services) + " " + ai;
        if (pi.services[0].applicationInfo != ai || pi.services[1].applicationInfo != ai) return "kept-package: the services' application is another object";
        if (ai.metaData.getParcelable("self") != ai) return "kept-package: the application in its own metaData is " + ai.metaData.getParcelable("self");
        Log.i(TAG, "kept-package: ok, one application for both services and in itself");

        NetworkRequest nr = (NetworkRequest) back.get(1);
        if (!nr.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || !nr.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            || nr.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || !request.toString().equals(nr.toString())) return "kept-network: " + nr + " for " + request;
        Log.i(TAG, "kept-network: ok, " + nr);

        Notification n = (Notification) back.get(2);
        ok = "Your move".equals(n.extras.getString(Notification.EXTRA_TITLE)) && n.icon == 5 && n.when == 1700000000000L && n.actions != null && n.actions.length == 1
            && "Reply".contentEquals(n.actions[0].title) && Arrays.equals(new long[] { 0, 100 }, n.vibrate);
        if (!ok) return "kept-notification: " + n.extras + " icon " + n.icon + " when " + n.when + " actions " + Arrays.toString(n.actions);
        if (!notification.contentIntent.equals(n.contentIntent) || !notification.contentIntent.equals(n.actions[0].actionIntent)) return "kept-notification: its intent is " + n.contentIntent + ", not " + notification.contentIntent;
        String picture = same(notification.largeIcon, n.largeIcon);
        if (picture != null) return "kept-notification: its picture " + picture;
        Log.i(TAG, "kept-notification: ok, with its intent, its action and its picture");

        if (!credentials.toString().equals(back.get(3).toString())) return "kept-credentials: " + back.get(3) + " for " + credentials;
        Log.i(TAG, "kept-credentials: ok, " + back.get(3));

        List<SliceItem> items = ((Slice) back.get(4)).getItems();
        if (items.size() != 3 || !"Player 3".contentEquals(items.get(0).getText()) || !items.get(0).getHints().equals(Collections.singletonList(Slice.HINT_TITLE))
            || items.get(1).getIcon() == null || items.get(1).getIcon().getType() != Icon.TYPE_BITMAP
            || !notification.contentIntent.equals(items.get(2).getAction()) || !"inside".contentEquals(items.get(2).getSlice().getItems().get(0).getText())
            || !Uri.parse("content://slice").equals(((Slice) back.get(4)).getUri())) return "kept-slice: " + items;
        Log.i(TAG, "kept-slice: ok, a text, an icon and an action");

        for (String k : new String[] { "argb", "565", "alpha" }) {
            picture = same(bundle.getParcelable(k), b.getParcelable(k));
            if (picture != null) return "kept-bundle: the picture " + k + " " + picture;
        }
        Object tree = b.get("tree"), linked = b.get("linked"), set = b.get("filter-set");
        if (!(tree instanceof TreeMap) || !bundle.get("tree").equals(tree) || !(linked instanceof LinkedHashMap) || !"[z, a, m]".equals(((LinkedHashMap<?, ?>) linked).keySet().toString()))
            return "kept-bundle: the maps are " + tree + " and " + linked + (linked == null ? "" : ", a " + linked.getClass().getName());
        if (b.getParcelable("bound") != null || !"beside".equals(b.getString("word"))) return "kept-bundle: " + b;
        if (!(set instanceof ArraySet) || !set.equals(bundle.get("filter-set"))) return "kept-bundle: the set is " + set + (set == null ? "" : ", a " + set.getClass().getName());
        Log.i(TAG, "kept-bundle: ok, three pictures, two maps and a set as they were, what is bound to its process null");
        return null;
    }

    private static PackageInfo pack() {
        ApplicationInfo a = new ApplicationInfo();
        a.packageName = "com.example";
        a.uid = 10123;
        a.metaData = new Bundle();
        a.metaData.putInt("number", 5);
        a.metaData.putParcelable("self", a);
        PackageInfo p = new PackageInfo();
        p.packageName = "com.example";
        p.versionCode = 41;
        p.applicationInfo = a;
        p.requestedPermissions = new String[] { "a.PERMISSION", "b.PERMISSION" };
        p.services = new ServiceInfo[] { new ServiceInfo(), new ServiceInfo() };
        for (int k = 0; k < 2; k++) {
            p.services[k].applicationInfo = a;
            p.services[k].packageName = a.packageName;
            p.services[k].name = k == 0 ? "First" : "Second";
            p.services[k].exported = k == 0;
        }
        return p;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent("open").setComponent(new ComponentName(context, Main.class)), 0);
        Notification n = new Notification.Builder(context, "games").setSmallIcon(5).setContentTitle("Your move").setContentText("Player 3 waits").setContentIntent(open).build();
        n.when = 1700000000000L;
        n.vibrate = new long[] { 0, 100 };
        n.actions = new Notification.Action[] { new Notification.Action(7, "Reply", open) };
        n.largeIcon = picture(Bitmap.Config.ARGB_8888, false);
        return n;
    }

    /* (Android 14's classes, which the SDK these apps are built against has not.) */
    private Parcelable credentials() throws Exception {
        Bundle asked = new Bundle(), candidate = new Bundle();
        asked.putString("json", "{\"challenge\":\"AQID\"}");
        candidate.putBoolean("silent", true);
        Class<?> option = Class.forName("android.credentials.CredentialOption$Builder"), get = Class.forName("android.credentials.GetCredentialRequest$Builder");
        Object o = option.getConstructor(String.class, Bundle.class, Bundle.class).newInstance("a.type", asked, candidate);
        option.getMethod("setIsSystemProviderRequired", boolean.class).invoke(o, true);
        option.getMethod("addAllowedProvider", ComponentName.class).invoke(o, new ComponentName("com.example", "Provider"));
        Object g = get.getConstructor(Bundle.class).newInstance(new Bundle());
        get.getMethod("addCredentialOption", Class.forName("android.credentials.CredentialOption")).invoke(g, option.getMethod("build").invoke(o));
        get.getMethod("setOrigin", String.class).invoke(g, "https://example.com");
        return (Parcelable) get.getMethod("build").invoke(g);
    }

    private Slice slice() {
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent("open").setComponent(new ComponentName(context, Main.class)), 0);
        Slice inside = new Slice.Builder(Uri.parse("content://slice/in"), new SliceSpec("entry", 1)).addText("inside", null, Collections.<String>emptyList()).build();
        return new Slice.Builder(Uri.parse("content://slice"), new SliceSpec("entry", 1)).addText("Player 3", null, Collections.singletonList(Slice.HINT_TITLE))
            .addIcon(Icon.createWithBitmap(picture(Bitmap.Config.ARGB_8888, false)), null, Collections.<String>emptyList()).addAction(open, inside, null).build();
    }

    private static Bundle bundle() {
        Bundle b = new Bundle();
        b.putParcelable("argb", picture(Bitmap.Config.ARGB_8888, true));
        b.putParcelable("565", picture(Bitmap.Config.RGB_565, false));
        b.putParcelable("alpha", picture(Bitmap.Config.ALPHA_8, true));
        TreeMap<String, Integer> tree = new TreeMap<>();
        LinkedHashMap<String, Integer> linked = new LinkedHashMap<>();
        for (String s : new String[] { "z", "a", "m" }) { tree.put(s, (int) s.charAt(0)); linked.put(s, (int) s.charAt(0)); }
        b.putSerializable("tree", tree);
        b.putSerializable("linked", linked);
        ArraySet<ComponentName> set = new ArraySet<>();
        set.add(new ComponentName("com.example", "A"));
        set.add(new ComponentName("com.example", "B"));
        try {
            // (what Megler's own framework puts so: a Bundle's put of any object is not in the SDK)
            android.os.BaseBundle.class.getMethod("putObject", String.class, Object.class).invoke(b, "filter-set", set);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        b.putParcelable("bound", (Parcelable) (Object) new android.view.SurfaceControl.Transaction());   // (one since Android 12)
        b.putString("word", "beside");
        return b;
    }

    /* Nine by seven, every pixel another, some half clear. */
    private static Bitmap picture(Bitmap.Config c, boolean mutable) {
        Bitmap b = Bitmap.createBitmap(9, 7, c);
        for (int y = 0; y < 7; y++) for (int x = 0; x < 9; x++) b.setPixel(x, y, (x % 3 == 0 ? 0xFF : 0x80) << 24 | (x * 28) << 16 | (y * 36) << 8 | (x * y * 5));
        b.setDensity(320);
        return mutable ? b : b.copy(c, false);
    }

    private static String same(Bitmap a, Bitmap b) {
        if (b == null) return "is null";
        if (a == b) return "is the same object";
        if (b.getWidth() != 9 || b.getHeight() != 7 || a.getConfig() != b.getConfig() || a.isMutable() != b.isMutable() || a.hasAlpha() != b.hasAlpha() || a.getDensity() != b.getDensity())
            return "is " + b.getWidth() + "x" + b.getHeight() + " " + b.getConfig() + " mutable " + b.isMutable() + " alpha " + b.hasAlpha() + " density " + b.getDensity()
                + ", not " + a.getConfig() + " mutable " + a.isMutable() + " alpha " + a.hasAlpha() + " density " + a.getDensity();
        for (int y = 0; y < 7; y++) for (int x = 0; x < 9; x++)
            if (a.getPixel(x, y) != b.getPixel(x, y)) return "has " + Integer.toHexString(b.getPixel(x, y)) + " at " + x + "," + y + ", not " + Integer.toHexString(a.getPixel(x, y));
        return null;
    }
}
