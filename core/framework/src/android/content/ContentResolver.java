package android.content;

import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.HashMap;

/** Content by URI: the app's own providers (by authority), files, and the app's resources. */
public class ContentResolver {
    public static final String SCHEME_CONTENT = "content", SCHEME_FILE = "file", SCHEME_ANDROID_RESOURCE = "android.resource",
        CURSOR_ITEM_BASE_TYPE = "vnd.android.cursor.item", CURSOR_DIR_BASE_TYPE = "vnd.android.cursor.dir", ANY_CURSOR_ITEM_TYPE = "vnd.android.cursor.item/*",
        QUERY_ARG_SQL_SELECTION = "android:query-arg-sql-selection", QUERY_ARG_SQL_SELECTION_ARGS = "android:query-arg-sql-selection-args",
        QUERY_ARG_SQL_SORT_ORDER = "android:query-arg-sql-sort-order", EXTRA_SIZE = "android.content.extra.SIZE";
    public static final int NOTIFY_SYNC_TO_NETWORK = 1, NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS = 2, SYNC_OBSERVER_TYPE_SETTINGS = 1;
    private static final HashMap<String, ContentProvider> sProviders = new HashMap<>();
    private static final ArrayList<Object[]> sObservers = new ArrayList<>();
    private static ContentResolver sSelf;
    private final Context mContext;
    /* The one provider this resolver is of, whatever an address says (wrap); null: each address' own. */
    private ContentProvider mWrapped;
    public ContentResolver(Context c) { mContext = c; }
    public static ContentResolver wrap(ContentProvider p) {
        java.util.Objects.requireNonNull(p);
        final ContentResolver r = new ContentResolver(p.getContext());
        r.mWrapped = p;
        return r;
    }
    public static ContentResolver wrap(ContentProviderClient c) { return wrap(c.meglerProvider()); }
    public static synchronized ContentResolver self() { if (sSelf == null) sSelf = new ContentResolver(null); return sSelf; }
    public static void register(String authorities, ContentProvider p) {
        if (authorities == null) return;
        synchronized (sProviders) { for (String a : authorities.split(";")) sProviders.put(a.trim(), p); }
    }
    private ContentProvider provider(Uri u) { if (mWrapped != null) return mWrapped; if (u == null || !SCHEME_CONTENT.equals(u.getScheme())) return null; return byAuthority(u.getAuthority()); }
    private ContentProvider byAuthority(String a) {
        if (mWrapped != null) return mWrapped;
        ContentProvider p; synchronized (sProviders) { p = sProviders.get(a); }
        /* (One of another of the app's processes, that process started for it now: megler.Processes.providerElsewhere.) */
        if (p == null) p = megler.Processes.providerElsewhere(a);
        /* A provider of the app's: as it is, or for Google Play services' hosted code one that names them as the caller (megler.Callers). */
        if (p != null) return megler.Callers.through(p);
        if ("settings".equals(a)) return megler.SettingsProvider.INSTANCE;
        if ("downloads".equals(a)) return megler.Downloads.INSTANCE;
        /* the phone's shared storage as Android's documents provider of it (megler.ExternalStorage: the trees of folders picked) */
        if (megler.ExternalStorage.AUTHORITY.equals(a)) return megler.ExternalStorage.provider();
        /* the photos, videos and sounds of the shared storage, MediaStore's (megler.MediaProvider) */
        if ("media".equals(a)) return megler.MediaProvider.INSTANCE;
        /* the phone's text messages and calls that came while the app ran (megler.Phone) */
        if ("sms".equals(a)) return megler.Phone.SMS;
        if ("call_log".equals(a)) return megler.Phone.CALL_LOG;
        /* the phone's contacts, as ContactsProvider2 keeps them for an app (megler.ContactsProvider) */
        if (megler.ContactsProvider.AUTHORITY.equals(a)) return megler.ContactsProvider.INSTANCE;
        /* the WebView's developer-mode flags, which the WebView DevTools app would provide (megler.WebViewFlags) */
        ContentProvider web = megler.WebViewFlags.provider(a);
        if (web != null) return web;
        return megler.GmsProviders.forAuthority(a, mContext);
    }
    public final ContentProviderClient acquireContentProviderClient(Uri u) { ContentProvider p = provider(u); return p == null ? null : new ContentProviderClient(p); }
    public final ContentProviderClient acquireContentProviderClient(String a) { ContentProvider p = byAuthority(a); return p == null ? null : new ContentProviderClient(p); }
    public final ContentProviderClient acquireUnstableContentProviderClient(Uri u) { return acquireContentProviderClient(u); }
    public final ContentProviderClient acquireUnstableContentProviderClient(String a) { return acquireContentProviderClient(a); }
    public final Cursor query(Uri u, String[] proj, String sel, String[] args, String sort) { return query(u, proj, sel, args, sort, null); }
    /** The phone's own providers (media, contacts, calendar...): there is no such data here, so an empty answer, as a phone
     *  with none would give; an authority nobody has gives null, as on Android. */
    private static Cursor systemEmpty(Uri u, String[] proj) {
        String a = u == null ? null : u.getAuthority();
        if (a == null) return null;
        switch (a) {
        case "media": case "com.android.contacts": case "contacts": case "com.android.calendar": case "call_log": case "sms": case "mms":
        case "mms-sms": case "downloads": case "user_dictionary": case "com.android.externalstorage.documents": case "com.android.providers.media.documents":
        case "com.android.providers.downloads.documents": case "telephony": case "icc":
            return new android.database.MatrixCursor(proj != null ? proj : new String[] { "_id" });
        default: return null;
        }
    }
    public final Cursor query(Uri u, String[] proj, String sel, String[] args, String sort, android.os.CancellationSignal c) { return query(u, proj, createSqlQueryBundle(sel, args, sort), c); }
    /* (As Android's since 8.0: every query comes to the provider's one with a Bundle, whose own is the older two; and it can be cancelled, before it and while it runs.) */
    public final Cursor query(Uri u, String[] proj, Bundle args, android.os.CancellationSignal c) {
        java.util.Objects.requireNonNull(u, "uri");
        final ContentProvider p = provider(u);
        if (p == null) return systemEmpty(u, proj);
        if (c != null) c.throwIfCanceled();
        final Cursor found = p.query(u, proj, args, c);
        if (found != null) found.getCount();                    /* (run now, on this thread, as Android's does) */
        return found;
    }
    public final String getType(Uri u) {
        ContentProvider p = provider(u);
        if (p != null && mWrapped != null) return p.getType(u);
        // (As Android's: of a provider that throws there is no type, and a line in the log.)
        if (p != null) {
            try {
                return p.getType(u);
            } catch (RuntimeException e) {
                android.util.Log.w("ContentResolver", "Failed to get type for: " + u + " (" + e.getMessage() + ")");
                return null;
            }
        }
        String path = u.getPath();
        return path == null ? null : java.net.URLConnection.guessContentTypeFromName(path);
    }
    public String[] getStreamTypes(Uri u, String filter) { ContentProvider p = provider(u); return p == null ? null : p.getStreamTypes(u, filter); }
    /* (Each to the provider's method with extras, as Android's since 11, whose own is the older one; many at once to its bulkInsert, which providers make one transaction, not to insert for each.) */
    public final Uri insert(Uri u, ContentValues v) { return insert(u, v, null); }
    public final Uri insert(Uri u, ContentValues v, Bundle extras) { java.util.Objects.requireNonNull(u, "url"); ContentProvider p = provider(u); return p == null ? null : p.insert(u, v, extras); }
    public final int update(Uri u, ContentValues v, String sel, String[] args) { return update(u, v, createSqlQueryBundle(sel, args)); }
    public final int update(Uri u, ContentValues v, Bundle extras) { java.util.Objects.requireNonNull(u, "uri"); ContentProvider p = provider(u); return p == null ? 0 : p.update(u, v, extras); }
    public final int delete(Uri u, String sel, String[] args) { return delete(u, createSqlQueryBundle(sel, args)); }
    public final int delete(Uri u, Bundle extras) { java.util.Objects.requireNonNull(u, "url"); ContentProvider p = provider(u); return p == null ? 0 : p.delete(u, extras); }
    public final int bulkInsert(Uri u, ContentValues[] v) { java.util.Objects.requireNonNull(u, "url"); java.util.Objects.requireNonNull(v, "values"); ContentProvider p = provider(u); return p == null ? 0 : p.bulkInsert(u, v); }
    public final boolean refresh(Uri u, Bundle extras, android.os.CancellationSignal c) {
        java.util.Objects.requireNonNull(u, "url");
        final ContentProvider p = provider(u);
        if (p == null) return false;
        if (c != null) c.throwIfCanceled();
        return p.refresh(u, extras, c);
    }
    /*
     * A batch of operations, to the provider of the authority, as Android's: it was null whatever the batch, and Viber's
     * reset of its data built it of operations that were null too. An authority no provider here has -- the phone's
     * contacts, another app's -- is answered as a provider of no rows answers: deletes and updates of nothing, an assertion
     * of none, an insert that fails (OperationApplicationException, which the caller must catch); Android names it unknown
     * with an IllegalArgumentException only where no app of the phone provides it.
     */
    public ContentProviderResult[] applyBatch(String authority, ArrayList<ContentProviderOperation> ops) throws android.os.RemoteException, OperationApplicationException {
        java.util.Objects.requireNonNull(authority, "authority");
        java.util.Objects.requireNonNull(ops, "operations");
        ContentProvider p = byAuthority(authority);
        return p != null ? p.applyBatch(authority, ops) : NO_ROWS.applyBatch(authority, ops);
    }
    private static final ContentProvider NO_ROWS = new ContentProvider() {
        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri u, String[] proj, String sel, String[] args, String sort) { return systemEmpty(u, proj); }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { return null; }
        @Override public int delete(Uri u, String sel, String[] args) { return 0; }
        @Override public int update(Uri u, ContentValues v, String sel, String[] args) { return 0; }
    };
    public final Bundle call(Uri u, String method, String arg, Bundle extras) { ContentProvider p = provider(u); return p == null ? null : megler.Processes.answerFor(p.call(method, arg, megler.Processes.argumentsFor(extras, p)), p); }
    public final Bundle call(String authority, String method, String arg, Bundle extras) {
        ContentProvider p = byAuthority(authority);
        return p == null ? null : megler.Processes.answerFor(p.call(method, arg, megler.Processes.argumentsFor(extras, p)), p);
    }
    public final java.io.InputStream openInputStream(Uri u) throws java.io.FileNotFoundException {
        if (u == null) throw new java.io.FileNotFoundException("null uri");
        String s = u.getScheme();
        if (SCHEME_FILE.equals(s) || s == null) {
            String path = u.getPath();
            if (path != null && path.startsWith("/android_asset/")) { try { return megler.ContextImpl.app().getAssets().open(path.substring(15)); } catch (java.io.IOException e) { throw new java.io.FileNotFoundException(path); } }
            return new java.io.FileInputStream(path);
        }
        if (SCHEME_ANDROID_RESOURCE.equals(s)) {
            OpenResourceIdResult r = getResourceId(u);
            try { return r.r.openRawResource(r.id); }
            catch (android.content.res.Resources.NotFoundException e) { throw new java.io.FileNotFoundException("Resource does not exist: " + u); }
        }
        ContentProvider p = provider(u);
        if (p != null) {
            android.content.res.AssetFileDescriptor fd = p.openAssetFile(u, "r");
            if (fd == null) throw new java.io.FileNotFoundException(u.toString());
            try { return fd.createInputStream(); }
            catch (java.io.IOException e) {
                try { fd.close(); } catch (java.io.IOException ignored) {}
                throw new java.io.FileNotFoundException(e.toString());
            } catch (RuntimeException e) {
                try { fd.close(); } catch (java.io.IOException ignored) {}
                throw e;
            }
        }
        throw new java.io.FileNotFoundException("No content provider: " + u);
    }
    /**
     * The resource an address android.resource://package/number or android.resource://package/type/name is of, as Android's: in that package's own
     * resources, and a FileNotFoundException that says what is wrong with an address that is of none.
     */
    public OpenResourceIdResult getResourceId(Uri u) throws java.io.FileNotFoundException {
        String pkg = u.getAuthority();
        if (android.text.TextUtils.isEmpty(pkg)) throw new java.io.FileNotFoundException("No authority: " + u);
        OpenResourceIdResult found = new OpenResourceIdResult();
        try { found.r = megler.ContextImpl.app().getPackageManager().getResourcesForApplication(pkg); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new java.io.FileNotFoundException("No package found for authority: " + u); }
        java.util.List<String> path = u.getPathSegments();
        if (path == null) throw new java.io.FileNotFoundException("No path: " + u);
        if (path.size() == 1) {
            try { found.id = Integer.parseInt(path.get(0)); }
            catch (NumberFormatException e) { throw new java.io.FileNotFoundException("Single path segment is not a resource ID: " + u); }
        } else if (path.size() == 2) found.id = found.r.getIdentifier(path.get(1), path.get(0), pkg);
        else throw new java.io.FileNotFoundException("More than two path segments: " + u);
        if (found.id == 0) throw new java.io.FileNotFoundException("No resource found for: " + u);
        return found;
    }
    public class OpenResourceIdResult {
        public android.content.res.Resources r;
        public int id;
    }
    public final java.io.OutputStream openOutputStream(Uri u) throws java.io.FileNotFoundException { return openOutputStream(u, "w"); }
    public final java.io.OutputStream openOutputStream(Uri u, String mode) throws java.io.FileNotFoundException {
        String s = u.getScheme();
        if (SCHEME_FILE.equals(s) || s == null && u.getPath() != null && u.getPath().startsWith("/")) return new java.io.FileOutputStream(u.getPath(), mode.contains("a"));
        ContentProvider p = provider(u);
        if (p != null) {
            // (Closing the stream closes the descriptor, as Android's AssetFileDescriptor.createOutputStream does: a provider
            // hears that what was written is done -- the media provider reads the file's size and headers then. Asked of
            // openAssetFile, as Android asks: a provider may write that one alone.)
            android.content.res.AssetFileDescriptor fd = p.openAssetFile(u, mode);
            if (fd != null) {
                try { return fd.createOutputStream(); }
                catch (java.io.IOException e) {
                    try { fd.close(); } catch (java.io.IOException ignored) {}
                    throw new java.io.FileNotFoundException("Unable to create stream");
                } catch (RuntimeException e) {
                    try { fd.close(); } catch (java.io.IOException ignored) {}
                    throw e;
                }
            }
        }
        throw new java.io.FileNotFoundException("No content provider: " + u);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(Uri u, String mode) throws java.io.FileNotFoundException {
        if (SCHEME_FILE.equals(u.getScheme())) return android.os.ParcelFileDescriptor.open(new java.io.File(u.getPath()), android.os.ParcelFileDescriptor.parseMode(mode));
        ContentProvider p = provider(u);
        if (p != null) {
            /* (As Android's: the provider's openAssetFile is asked, and a part of a file is no file to give.) */
            android.content.res.AssetFileDescriptor fd = p.openAssetFile(u, mode);
            if (fd == null) return null;
            if (fd.getDeclaredLength() < 0) return fd.getParcelFileDescriptor();
            try { fd.close(); } catch (java.io.IOException ignored) {}
            throw new java.io.FileNotFoundException("Not a whole file");
        }
        if (SCHEME_ANDROID_RESOURCE.equals(u.getScheme())) {   /* (a part of the APK) */
            try { openAssetFileDescriptor(u, mode).close(); } catch (java.io.FileNotFoundException e) { throw e; } catch (java.io.IOException ignored) {}
            throw new java.io.FileNotFoundException("Not a whole file");
        }
        throw new java.io.FileNotFoundException("No content provider: " + u);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(Uri u, String mode, android.os.CancellationSignal c) throws java.io.FileNotFoundException { return openFileDescriptor(u, mode); }
    public final android.content.res.AssetFileDescriptor openAssetFileDescriptor(Uri u, String mode) throws java.io.FileNotFoundException {
        ContentProvider p = provider(u);
        if (p != null) return p.openAssetFile(u, mode);
        if (SCHEME_ANDROID_RESOURCE.equals(u.getScheme())) {
            if (!"r".equals(mode)) throw new java.io.FileNotFoundException("Can't write resources: " + u);
            OpenResourceIdResult r = getResourceId(u);
            try { return r.r.openRawResourceFd(r.id); }
            catch (android.content.res.Resources.NotFoundException e) { throw new java.io.FileNotFoundException("Resource does not exist: " + u); }
        }
        android.os.ParcelFileDescriptor pfd = openFileDescriptor(u, mode);
        return new android.content.res.AssetFileDescriptor(pfd, 0, -1);
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(Uri u, String mime, Bundle o) throws java.io.FileNotFoundException {
        ContentProvider p = provider(u);
        if (p != null) return p.openTypedAssetFile(u, mime, o);
        return openAssetFileDescriptor(u, "r");
    }
    /* The same with a signal to cancel by, which nothing here waits on: these answered null, and a null descriptor is no
       FileNotFoundException to the app that asked (the platform's openFile, openAssetFile and openTypedAssetFile are these). */
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, java.lang.String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException { return openAssetFileDescriptor(p0, p1); }
    public android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.net.Uri p0, java.lang.String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException { return openAssetFileDescriptor(p0, p1); }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, java.lang.String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException { return openFileDescriptor(p0, p1); }
    public android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, java.lang.String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException { return openTypedAssetFileDescriptor(p0, p1, p2); }
    public android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, java.lang.String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException { return openTypedAssetFileDescriptor(p0, p1, p2); }
    public final void registerContentObserver(Uri u, boolean descendants, ContentObserver o) {
        if (u == null || o == null) throw new NullPointerException("registerContentObserver: " + (u == null ? "no URI" : "no observer"));
        synchronized (sObservers) { sObservers.add(new Object[] { u, descendants, o }); }
        /* (The phone's own switches, which another app's process may change: a watcher of their file then tells this one.) */
        android.provider.Settings.meglerObserving(u, descendants);
    }
    /* (Android's for another user, which is the one user here: the stubs registered nothing.) */
    public void registerContentObserver(Uri u, boolean descendants, ContentObserver o, int user) { registerContentObserver(u, descendants, o); }
    public void registerContentObserverAsUser(Uri u, boolean descendants, ContentObserver o, android.os.UserHandle user) { registerContentObserver(u, descendants, o); }
    public final void unregisterContentObserver(ContentObserver o) { java.util.Objects.requireNonNull(o, "observer"); synchronized (sObservers) { for (int i = sObservers.size() - 1; i >= 0; i--) if (sObservers.get(i)[2] == o) sObservers.remove(i); } }
    /*
     * A change told, as Android's ContentService tells it. Its tree of observers has a level for the authority and one for each
     * segment of the path (the scheme is not in it): an observer registered at a changed URI or anywhere below it is told,
     * unless the change says NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS and the observer takes descendants (the notifier tells more
     * particular URIs for those); one above it only if it takes descendants. Here an observer registered below a changed URI
     * was never told, the segments were compared as text ("content://a/b" took a change of "content://a/bc"), and the
     * overloads with flags, a collection of URIs or a user were generated stubs that told no one. The observer that tells is
     * told too if it asks for its own changes (deliverSelfNotifications), with selfChange; each observer hears the URIs of
     * one telling in one dispatch, with its flags.
     */
    public void notifyChange(Uri u, ContentObserver observer) { notifyChange(u, observer, true); }
    public void notifyChange(Uri u, ContentObserver observer, boolean sync) { notifyChange(java.util.Collections.singletonList(u), observer, sync ? NOTIFY_SYNC_TO_NETWORK : 0); }
    public void notifyChange(Uri u, ContentObserver observer, int flags) { notifyChange(java.util.Collections.singletonList(u), observer, flags); }
    public void notifyChange(Uri u, ContentObserver observer, boolean sync, int user) { notifyChange(u, observer, sync); }
    public void notifyChange(Uri u, ContentObserver observer, int flags, int user) { notifyChange(u, observer, flags); }
    public void notifyChange(Uri[] uris, ContentObserver observer, int flags, int user) { notifyChange(java.util.Arrays.asList(uris), observer, flags); }
    public void notifyChange(java.lang.Iterable uris, ContentObserver observer, int flags) {
        ArrayList<Uri> list = new ArrayList<>();
        for (Object u : uris) list.add((Uri) u);
        notifyChange(list, observer, flags);
    }
    public void notifyChange(java.util.Collection uris, ContentObserver observer, int flags) {
        ArrayList<Object[]> list; synchronized (sObservers) { list = new ArrayList<>(sObservers); }
        boolean wantsSelf = observer != null && observer.deliverSelfNotifications();
        java.util.LinkedHashMap<ContentObserver, ArrayList<Uri>> told = new java.util.LinkedHashMap<>();
        for (Object o : uris) {
            Uri u = (Uri) o;
            if (u == null) throw new NullPointerException("notifyChange: no URI");
            java.util.List<String> changed = treeSegments(u);
            for (Object[] e : list) {
                ContentObserver to = (ContentObserver) e[2];
                if (to == observer && !wantsSelf) continue;
                if (!tells(treeSegments((Uri) e[0]), (Boolean) e[1], changed, flags)) continue;
                ArrayList<Uri> its = told.get(to);
                if (its == null) told.put(to, its = new ArrayList<>());
                if (!its.contains(u)) its.add(u);
            }
        }
        for (java.util.Map.Entry<ContentObserver, ArrayList<Uri>> t : told.entrySet()) t.getKey().dispatchChange(t.getKey() == observer, t.getValue(), flags);
        megler.Ipc.changed(uris, flags);   /* (and Google Play services', or the app they serve, in a process of their own) */
    }
    /* A URI's levels in that tree: its authority, then its path's segments. */
    private static java.util.List<String> treeSegments(Uri u) {
        ArrayList<String> s = new ArrayList<>();
        s.add(u.getAuthority());
        s.addAll(u.getPathSegments());
        return s;
    }
    /* Whether an observer registered at `at` hears a change of `changed` (both as tree levels). */
    private static boolean tells(java.util.List<String> at, boolean descendants, java.util.List<String> changed, int flags) {
        int n = Math.min(at.size(), changed.size());
        for (int i = 0; i < n; i++) if (!java.util.Objects.equals(at.get(i), changed.get(i))) return false;
        if (at.size() >= changed.size()) return !(descendants && (flags & NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS) != 0);   /* at it, or below it */
        return descendants;                                                                                            /* above it */
    }
    /* The URI permissions the app keeps from one run to the next, as Android's activity manager keeps them (megler.UriGrants). */
    public void takePersistableUriPermission(Uri u, int flags) { megler.UriGrants.take(u, flags); }
    public void releasePersistableUriPermission(Uri u, int flags) { megler.UriGrants.release(u, flags); }
    public java.util.List<android.content.UriPermission> getPersistedUriPermissions() { return megler.UriGrants.list(); }
    // Syncs: the app's own sync adapters, run by megler.Syncs (the stubs said sync was off and could not be turned on: Gmail).
    public static void requestSync(android.accounts.Account a, String authority, Bundle extras) {
        if (extras == null) throw new IllegalArgumentException("Must specify extras.");
        validateSyncExtrasBundle(extras);
        megler.Syncs.request(a, authority, extras);
    }
    public static void requestSyncAsUser(android.accounts.Account a, String authority, int user, Bundle extras) { megler.Syncs.request(a, authority, extras); }
    public static void requestSync(android.content.SyncRequest r) {
        if (r.isPeriodic()) megler.Syncs.addPeriodic(r.getAccount(), r.getProvider(), r.getBundle(), r.getSyncRunTime());
        else megler.Syncs.request(r.getAccount(), r.getProvider(), r.getBundle());
    }
    public static void setSyncAutomatically(android.accounts.Account a, String authority, boolean sync) { megler.Syncs.setAutomatic(a, authority, sync); }
    public static void setSyncAutomaticallyAsUser(android.accounts.Account a, String authority, boolean sync, int user) { megler.Syncs.setAutomatic(a, authority, sync); }
    public static boolean getSyncAutomatically(android.accounts.Account a, String authority) { return megler.Syncs.automatic(a, authority); }
    public static boolean getSyncAutomaticallyAsUser(android.accounts.Account a, String authority, int user) { return megler.Syncs.automatic(a, authority); }
    public static boolean getMasterSyncAutomatically() { return megler.Syncs.master(); }
    public static boolean getMasterSyncAutomaticallyAsUser(int user) { return megler.Syncs.master(); }
    public static void setMasterSyncAutomatically(boolean sync) { megler.Syncs.setMaster(sync); }
    public static void setMasterSyncAutomaticallyAsUser(boolean sync, int user) { megler.Syncs.setMaster(sync); }
    public static int getIsSyncable(android.accounts.Account a, String authority) { return megler.Syncs.syncable(a, authority); }
    public static int getIsSyncableAsUser(android.accounts.Account a, String authority, int user) { return megler.Syncs.syncable(a, authority); }
    public static void setIsSyncable(android.accounts.Account a, String authority, int syncable) { megler.Syncs.setSyncable(a, authority, syncable); }
    public static void setIsSyncableAsUser(android.accounts.Account a, String authority, int syncable, int user) { megler.Syncs.setSyncable(a, authority, syncable); }
    public static boolean isSyncActive(android.accounts.Account a, String authority) { return megler.Syncs.active(a, authority); }
    public static boolean isSyncPending(android.accounts.Account a, String authority) { return megler.Syncs.pending(a, authority); }
    public static boolean isSyncPendingAsUser(android.accounts.Account a, String authority, int user) { return megler.Syncs.pending(a, authority); }
    public static void cancelSync(android.accounts.Account a, String authority) { megler.Syncs.cancel(a, authority); }
    public static void cancelSyncAsUser(android.accounts.Account a, String authority, int user) { megler.Syncs.cancel(a, authority); }
    public static void addPeriodicSync(android.accounts.Account a, String authority, Bundle extras, long seconds) {
        validateSyncExtrasBundle(extras);
        if (invalidPeriodicExtras(extras)) throw new IllegalArgumentException("illegal extras were set");
        megler.Syncs.addPeriodic(a, authority, extras, seconds); }
    public static void removePeriodicSync(android.accounts.Account a, String authority, Bundle extras) { megler.Syncs.removePeriodic(a, authority); }
    public static Object addStatusChangeListener(int mask, android.content.SyncStatusObserver callback) { return megler.Syncs.addListener(mask, callback); }
    public static void removeStatusChangeListener(Object handle) { megler.Syncs.removeListener(handle); }
    public static android.content.SyncAdapterType[] getSyncAdapterTypes() { return megler.Syncs.types(); }
    public static android.content.SyncAdapterType[] getSyncAdapterTypesAsUser(int user) { return megler.Syncs.types(); }
    public void startSync(Uri u, Bundle extras) { requestSync(null, u != null ? u.getAuthority() : null, extras); }
    public final Uri canonicalize(Uri u) { java.util.Objects.requireNonNull(u, "url"); ContentProvider p = provider(u); return p == null ? null : p.canonicalize(u); }
    public final Uri uncanonicalize(Uri u) { java.util.Objects.requireNonNull(u, "url"); ContentProvider p = provider(u); return p == null ? null : p.uncanonicalize(u); }
    public final Uri canonicalizeOrElse(Uri u) { final Uri c = canonicalize(u); return c != null ? c : u; }
    /*
     * As Android's: the provider asked for a picture of about that size (openTypedAssetFile with EXTRA_SIZE, a Point: the media
     * provider's thumbnail; any other provider's whole file), decoded subsampled to about that size (the larger of the two
     * ratios, as Android's), and an IOException where there is none. The whole file decoded at its full size was what it was: a gallery of thumbnails of
     * 13-megapixel photos, each 52 MB.
     */
    public android.graphics.Bitmap loadThumbnail(Uri u, android.util.Size s, android.os.CancellationSignal c) throws java.io.IOException {
        java.util.Objects.requireNonNull(u);
        java.util.Objects.requireNonNull(s);
        Bundle opts = new Bundle();
        opts.putParcelable(EXTRA_SIZE, new android.graphics.Point(s.getWidth(), s.getHeight()));
        android.content.res.AssetFileDescriptor afd = openTypedAssetFileDescriptor(u, "image/*", opts);
        if (afd == null) throw new java.io.FileNotFoundException("No thumbnail of " + u);
        byte[] data;
        java.io.InputStream opened;
        try { opened = afd.createInputStream(); }
        catch (java.io.IOException | RuntimeException e) {
            try { afd.close(); } catch (java.io.IOException ignored) {}
            throw e;
        }
        try (java.io.InputStream in = opened) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            data = out.toByteArray();
        }
        if (c != null) c.throwIfCanceled();
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = s.getWidth() > 0 && s.getHeight() > 0 ? Math.max(o.outWidth / s.getWidth(), o.outHeight / s.getHeight()) : 1;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample > 1 ? sample : 1;
        android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (bitmap == null) throw new java.io.IOException("Failed to decode the thumbnail of " + u);
        return bitmap;
    }
    /* Its context's attribution source and tag, as Android's resolver has them from the context that made it. */
    public android.content.AttributionSource getAttributionSource() { return (mContext != null ? mContext : megler.ContextImpl.app()).getAttributionSource(); }
    public java.lang.String getAttributionTag() { return mContext != null ? mContext.getAttributionTag() : null; }
    public static void cancelSync(android.content.SyncRequest r) {
        if (r == null) throw new IllegalArgumentException("request cannot be null");
        if (r.isPeriodic()) megler.Syncs.removePeriodic(r.getAccount(), r.getProvider());
        megler.Syncs.cancel(r.getAccount(), r.getProvider());
    }
    // ---- Android 14's own words: a query's and a sync's arguments, deprecated paths
    private static final String[] SYNC_ERROR_NAMES = { "already-in-progress", "authentication-error", "io-error", "parse-error", "conflict", "too-many-deletions", "too-many-retries", "internal-error" };
    public static Bundle createSqlQueryBundle(String selection, String[] selectionArgs) { return createSqlQueryBundle(selection, selectionArgs, null); }
    public static Bundle createSqlQueryBundle(String selection, String[] selectionArgs, String sortOrder) {
        if (selection == null && selectionArgs == null && sortOrder == null) return null;
        final Bundle queryArgs = new Bundle();
        if (selection != null) queryArgs.putString(QUERY_ARG_SQL_SELECTION, selection);
        if (selectionArgs != null) queryArgs.putStringArray(QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
        if (sortOrder != null) queryArgs.putString(QUERY_ARG_SQL_SORT_ORDER, sortOrder);
        return queryArgs;
    }
    public static String createSqlSortClause(Bundle queryArgs) {
        String[] columns = queryArgs.getStringArray(QUERY_ARG_SORT_COLUMNS);
        if (columns == null || columns.length == 0) {
            throw new IllegalArgumentException("Can't create sort clause without columns.");
        }

        String query = android.text.TextUtils.join(", ", columns);

        // Interpret PRIMARY and SECONDARY collation strength as no-case collation based
        // on their javadoc descriptions.
        int collation = queryArgs.getInt(
                ContentResolver.QUERY_ARG_SORT_COLLATION, java.text.Collator.IDENTICAL);
        if (collation == java.text.Collator.PRIMARY || collation == java.text.Collator.SECONDARY) {
            query += " COLLATE NOCASE";
        }

        int sortDir = queryArgs.getInt(QUERY_ARG_SORT_DIRECTION, Integer.MIN_VALUE);
        if (sortDir != Integer.MIN_VALUE) {
            switch (sortDir) {
                case QUERY_SORT_DIRECTION_ASCENDING:
                    query += " ASC";
                    break;
                case QUERY_SORT_DIRECTION_DESCENDING:
                    query += " DESC";
                    break;
                default:
                    throw new IllegalArgumentException("Unsupported sort direction value."
                            + " See ContentResolver documentation for details.");
            }
        }
        return query;
    }
    public static Bundle includeSqlSelectionArgs(Bundle queryArgs,
            String selection, String[] selectionArgs) {
        if (selection != null) {
            queryArgs.putString(QUERY_ARG_SQL_SELECTION, selection);
        }
        if (selectionArgs != null) {
            queryArgs.putStringArray(QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
        }
        return queryArgs;
    }
    public static java.io.File encodeToFile(Uri uri) {
        return new java.io.File(translateDeprecatedDataPath(uri));
    }
    public static Uri decodeFromFile(java.io.File file) {
        return translateDeprecatedDataPath(file.getAbsolutePath());
    }
    public static Uri translateDeprecatedDataPath(String path) {
        final String ssp = "//" + path.substring(DEPRECATE_DATA_PREFIX.length());
        return Uri.parse(new Uri.Builder().scheme(SCHEME_CONTENT)
                .encodedOpaquePart(ssp).build().toString());
    }
    public static String translateDeprecatedDataPath(Uri uri) {
        return DEPRECATE_DATA_PREFIX + uri.getEncodedSchemeSpecificPart().substring(2);
    }
    public static void validateSyncExtrasBundle(Bundle extras) {
        try {
            for (String key : extras.keySet()) {
                Object value = extras.get(key);
                if (value == null) continue;
                if (value instanceof Long) continue;
                if (value instanceof Integer) continue;
                if (value instanceof Boolean) continue;
                if (value instanceof Float) continue;
                if (value instanceof Double) continue;
                if (value instanceof String) continue;
                if (value instanceof android.accounts.Account) continue;
                throw new IllegalArgumentException("unexpected value type: "
                        + value.getClass().getName());
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException exc) {
            throw new IllegalArgumentException("error unparceling Bundle", exc);
        }
    }
    public static boolean invalidPeriodicExtras(Bundle extras) {
        return extras.getBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_DO_NOT_RETRY, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_BACKOFF, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_SETTINGS, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_INITIALIZE, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_FORCE, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, false)
                || extras.getBoolean(ContentResolver.SYNC_EXTRAS_SCHEDULE_AS_EXPEDITED_JOB, false);
    }
    public static String syncErrorToString(int error) {
        if (error < 1 || error > SYNC_ERROR_NAMES.length) {
            return String.valueOf(error);
        }
        return SYNC_ERROR_NAMES[error - 1];
    }
    public static int syncErrorStringToInt(String error) {
        for (int i = 0, n = SYNC_ERROR_NAMES.length; i < n; i++) {
            if (SYNC_ERROR_NAMES[i].equals(error)) {
                return i + 1;
            }
        }
        if (error != null) {
            try {
                return Integer.parseInt(error);
            } catch (NumberFormatException e) {
                android.util.Log.d("ContentResolver", "error parsing sync error: " + error);
            }
        }
        return 0;
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final android.content.Intent ACTION_SYNC_CONN_STATUS_CHANGED = new Intent("com.android.sync.SYNC_CONN_STATUS_CHANGED");
    public static final int CONTENT_PROVIDER_PUBLISH_TIMEOUT_MILLIS = 0;
    public static final int CONTENT_PROVIDER_READY_TIMEOUT_MILLIS = 0;
    public static final java.lang.String CONTENT_SERVICE_NAME = "content";
    public static final boolean DEPRECATE_DATA_COLUMNS = true;
    public static final java.lang.String DEPRECATE_DATA_PREFIX = "/mnt/content/";
    public static final java.lang.String EXTRA_HONORED_ARGS = "android.content.extra.HONORED_ARGS";
    public static final java.lang.String EXTRA_REFRESH_SUPPORTED = "android.content.extra.REFRESH_SUPPORTED";
    public static final java.lang.String EXTRA_TOTAL_COUNT = "android.content.extra.TOTAL_COUNT";
    public static final java.lang.String MIME_TYPE_DEFAULT = "application/octet-stream";
    public static final int NOTIFY_DELETE = 16;
    public static final int NOTIFY_INSERT = 4;
    public static final int NOTIFY_NO_DELAY = 32768;
    public static final int NOTIFY_UPDATE = 8;
    public static final java.lang.String QUERY_ARG_GROUP_COLUMNS = "android:query-arg-group-columns";
    public static final java.lang.String QUERY_ARG_LIMIT = "android:query-arg-limit";
    public static final java.lang.String QUERY_ARG_OFFSET = "android:query-arg-offset";
    public static final java.lang.String QUERY_ARG_SORT_COLLATION = "android:query-arg-sort-collation";
    public static final java.lang.String QUERY_ARG_SORT_COLUMNS = "android:query-arg-sort-columns";
    public static final java.lang.String QUERY_ARG_SORT_DIRECTION = "android:query-arg-sort-direction";
    public static final java.lang.String QUERY_ARG_SORT_LOCALE = "android:query-arg-sort-locale";
    public static final java.lang.String QUERY_ARG_SQL_GROUP_BY = "android:query-arg-sql-group-by";
    public static final java.lang.String QUERY_ARG_SQL_HAVING = "android:query-arg-sql-having";
    public static final java.lang.String QUERY_ARG_SQL_LIMIT = "android:query-arg-sql-limit";
    public static final int QUERY_SORT_DIRECTION_ASCENDING = 0;
    public static final int QUERY_SORT_DIRECTION_DESCENDING = 1;
    public static final java.lang.String REMOTE_CALLBACK_ERROR = "error";
    public static final java.lang.String REMOTE_CALLBACK_RESULT = "result";
    public static final int SYNC_ERROR_AUTHENTICATION = 2;
    public static final int SYNC_ERROR_CONFLICT = 5;
    public static final int SYNC_ERROR_INTERNAL = 8;
    public static final int SYNC_ERROR_IO = 3;
    public static final int SYNC_ERROR_PARSE = 4;
    public static final int SYNC_ERROR_SYNC_ALREADY_IN_PROGRESS = 1;
    public static final int SYNC_ERROR_TOO_MANY_DELETIONS = 6;
    public static final int SYNC_ERROR_TOO_MANY_RETRIES = 7;
    public static final int SYNC_EXEMPTION_NONE = 0;
    public static final int SYNC_EXEMPTION_PROMOTE_BUCKET = 1;
    public static final int SYNC_EXEMPTION_PROMOTE_BUCKET_WITH_TEMP = 2;
    public static final java.lang.String SYNC_EXTRAS_ACCOUNT = "account";
    public static final java.lang.String SYNC_EXTRAS_DISALLOW_METERED = "allow_metered";
    public static final java.lang.String SYNC_EXTRAS_DISCARD_LOCAL_DELETIONS = "discard_deletions";
    public static final java.lang.String SYNC_EXTRAS_DO_NOT_RETRY = "do_not_retry";
    public static final java.lang.String SYNC_EXTRAS_EXPECTED_DOWNLOAD = "expected_download";
    public static final java.lang.String SYNC_EXTRAS_EXPECTED_UPLOAD = "expected_upload";
    public static final java.lang.String SYNC_EXTRAS_EXPEDITED = "expedited";
    public static final java.lang.String SYNC_EXTRAS_FORCE = "force";
    public static final java.lang.String SYNC_EXTRAS_IGNORE_BACKOFF = "ignore_backoff";
    public static final java.lang.String SYNC_EXTRAS_IGNORE_SETTINGS = "ignore_settings";
    public static final java.lang.String SYNC_EXTRAS_INITIALIZE = "initialize";
    public static final java.lang.String SYNC_EXTRAS_MANUAL = "force";
    public static final java.lang.String SYNC_EXTRAS_OVERRIDE_TOO_MANY_DELETIONS = "deletions_override";
    public static final java.lang.String SYNC_EXTRAS_PRIORITY = "sync_priority";
    public static final java.lang.String SYNC_EXTRAS_REQUIRE_CHARGING = "require_charging";
    public static final java.lang.String SYNC_EXTRAS_SCHEDULE_AS_EXPEDITED_JOB = "schedule_as_expedited_job";
    public static final java.lang.String SYNC_EXTRAS_UPLOAD = "upload";
    public static final int SYNC_OBSERVER_TYPE_ACTIVE = 4;
    public static final int SYNC_OBSERVER_TYPE_ALL = 2147483647;
    public static final int SYNC_OBSERVER_TYPE_PENDING = 2;
    public static final int SYNC_OBSERVER_TYPE_STATUS = 8;
    public static final java.lang.String SYNC_VIRTUAL_EXTRAS_EXEMPTION_FLAG = "v_exemption";
    public static android.content.SyncInfo getCurrentSync() { return null; }
    public static java.util.List getCurrentSyncs() { return new java.util.ArrayList(); }
    public static java.util.List getCurrentSyncsAsUser(int p0) { return new java.util.ArrayList(); }
    public static java.util.List getPeriodicSyncs(android.accounts.Account p0, java.lang.String p1) { return new java.util.ArrayList(); }
    public static java.lang.String getSyncAdapterPackageAsUser(java.lang.String p0, java.lang.String p1, int p2) { return null; }
    public static java.lang.String[] getSyncAdapterPackagesForAuthorityAsUser(java.lang.String p0, int p1) { return null; }
    public static boolean hasInvalidScheduleAsEjExtras(android.os.Bundle p0) { return false; }
    public static void onDbCorruption(java.lang.String p0, java.lang.String p1, java.lang.Throwable p2) {}
    public void cancelSync(android.net.Uri p0) {}
    public int checkUriPermission(android.net.Uri p0, int p1, int p2) { return 0; }
    public android.os.Bundle getCache(android.net.Uri p0) { return null; }
    public java.util.List getOutgoingPersistedUriPermissions() { return new java.util.ArrayList(); }
    public java.util.List getOutgoingUriPermissions() { return new java.util.ArrayList(); }
    public java.lang.String getPackageName() { return (mContext != null ? mContext : megler.ContextImpl.app()).getOpPackageName(); }
    public int getTargetSdkVersion() { return (mContext != null ? mContext : megler.ContextImpl.app()).getApplicationInfo().targetSdkVersion; }
    public android.graphics.drawable.Drawable getTypeDrawable(java.lang.String p0) { return null; }
    public android.content.ContentResolver.MimeTypeInfo getTypeInfo(java.lang.String p0) { return null; }
    public int getUserId() { return 0; }
    public void putCache(android.net.Uri p0, android.os.Bundle p1) {}
    public int resolveUserId(android.net.Uri p0) { return 0; }
    public void takePersistableUriPermission(java.lang.String p0, android.net.Uri p1, int p2) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class MimeTypeInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public MimeTypeInfo(android.graphics.drawable.Icon p0, java.lang.CharSequence p1, java.lang.CharSequence p2) {}
        public java.lang.CharSequence getContentDescription() { return (java.lang.CharSequence) meglerProps.get("ContentDescription"); }
        public android.graphics.drawable.Icon getIcon() { return (android.graphics.drawable.Icon) meglerProps.get("Icon"); }
        public java.lang.CharSequence getLabel() { return (java.lang.CharSequence) meglerProps.get("Label"); }
        MimeTypeInfo() { this((android.graphics.drawable.Icon) null, (java.lang.CharSequence) null, (java.lang.CharSequence) null); }
    }
    // ---- end of generated nested classes
}
