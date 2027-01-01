package android.content;

import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

public abstract class ContentProvider implements ComponentCallbacks2 {
    public interface PipeDataWriter<T> { void writeDataToPipe(ParcelFileDescriptor out, Uri u, String mime, Bundle o, T args); }
    private Context mContext;
    private String mAuthority;
    private boolean mExported;
    private String mReadPermission, mWritePermission;
    public ContentProvider() {}
    public ContentProvider(Context c, String readPerm, String writePerm, Object[] pathPerms) { mContext = c; mReadPermission = readPerm; mWritePermission = writePerm; }
    public final Context getContext() { return mContext; }
    public final Context requireContext() { if (mContext == null) throw new IllegalStateException("Cannot find context from the provider."); return mContext; }
    public void attachInfo(Context c, ProviderInfo info) {
        if (mContext == null) {
            mContext = c;
            if (info != null) { mAuthority = info.authority; mExported = info.exported; mReadPermission = info.readPermission; mWritePermission = info.writePermission; }
            onCreate();
        }
    }
    public abstract boolean onCreate();
    public abstract Cursor query(Uri u, String[] proj, String sel, String[] args, String sort);
    public Cursor query(Uri u, String[] proj, String sel, String[] args, String sort, android.os.CancellationSignal c) { return query(u, proj, sel, args, sort); }
    public Cursor query(Uri u, String[] proj, Bundle args, android.os.CancellationSignal c) {
        if (args == null) args = Bundle.EMPTY;
        /* (Without an order in SQL one is made of the columns to sort by, as Android's makes it.) */
        String sort = args.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER);
        if (sort == null && args.containsKey(ContentResolver.QUERY_ARG_SORT_COLUMNS)) sort = ContentResolver.createSqlSortClause(args);
        return query(u, proj, args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION), args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS), sort, c);
    }
    public abstract String getType(Uri u);
    public abstract Uri insert(Uri u, ContentValues v);
    public Uri insert(Uri u, ContentValues v, Bundle extras) { return insert(u, v); }
    public abstract int delete(Uri u, String sel, String[] args);
    /* (Which rows is in the extras. It was left out: every row was deleted, or changed.) */
    public int delete(Uri u, Bundle extras) {
        if (extras == null) extras = Bundle.EMPTY;
        return delete(u, extras.getString(ContentResolver.QUERY_ARG_SQL_SELECTION), extras.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS));
    }
    public abstract int update(Uri u, ContentValues v, String sel, String[] args);
    public int update(Uri u, ContentValues v, Bundle extras) {
        if (extras == null) extras = Bundle.EMPTY;
        return update(u, v, extras.getString(ContentResolver.QUERY_ARG_SQL_SELECTION), extras.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS));
    }
    public int bulkInsert(Uri u, ContentValues[] v) { for (ContentValues c : v) insert(u, c); return v.length; }
    public Bundle call(String method, String arg, Bundle extras) { return null; }
    public Bundle call(String authority, String method, String arg, Bundle extras) { return call(method, arg, extras); }
    public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException { throw new java.io.FileNotFoundException("No files supported by provider at " + u); }
    public ParcelFileDescriptor openFile(Uri u, String mode, android.os.CancellationSignal c) throws java.io.FileNotFoundException { return openFile(u, mode); }
    public AssetFileDescriptor openAssetFile(Uri u, String mode) throws java.io.FileNotFoundException { ParcelFileDescriptor fd = openFile(u, mode); return fd != null ? new AssetFileDescriptor(fd, 0, -1) : null; }
    public AssetFileDescriptor openAssetFile(Uri u, String mode, android.os.CancellationSignal c) throws java.io.FileNotFoundException { return openAssetFile(u, mode); }
    /** As Android's: the file itself where anything will do or its type is one asked for; a provider that converts writes its own. */
    public AssetFileDescriptor openTypedAssetFile(Uri u, String mime, Bundle o) throws java.io.FileNotFoundException {
        if ("*/*".equals(mime)) return openAssetFile(u, "r");
        String type = getType(u);
        if (type != null && ClipDescription.compareMimeTypes(type, mime)) return openAssetFile(u, "r");
        throw new java.io.FileNotFoundException("Can't open " + u + " as type " + mime);
    }
    /** As Android's: the file the column "_data" of the address's one row names (this and openPipeHelper answered that there was none). */
    protected final ParcelFileDescriptor openFileHelper(Uri u, String mode) throws java.io.FileNotFoundException {
        String path;
        try (Cursor c = query(u, new String[] { "_data" }, null, null, null)) {
            int n = c != null ? c.getCount() : 0;
            if (n != 1) throw new java.io.FileNotFoundException((n == 0 ? "No entry for " : "Multiple items at ") + u);
            c.moveToFirst();
            int i = c.getColumnIndex("_data");
            path = i >= 0 ? c.getString(i) : null;
        }
        if (path == null) throw new java.io.FileNotFoundException("Column _data not found.");
        return ParcelFileDescriptor.open(new java.io.File(path), ParcelFileDescriptor.parseMode(mode));
    }
    /** As Android's: the reading end of a pipe that `w` writes on a thread of AsyncTask's, closed for it once it returns. */
    public <T> ParcelFileDescriptor openPipeHelper(final Uri u, final String mime, final Bundle o, final T args, final PipeDataWriter<T> w) throws java.io.FileNotFoundException {
        final ParcelFileDescriptor[] pipe;
        try { pipe = ParcelFileDescriptor.createPipe(); } catch (java.io.IOException e) { throw new java.io.FileNotFoundException("failure making pipe"); }
        try {
            android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
                try { w.writeDataToPipe(pipe[1], u, mime, o, args); }
                finally {
                    try { pipe[1].close(); } catch (java.io.IOException e) { android.util.Log.w("ContentProvider", "Failure closing pipe", e); }
                }
            });
        } catch (RuntimeException e) {
            try { pipe[1].close(); } catch (java.io.IOException ignored) {}
            try { pipe[0].close(); } catch (java.io.IOException ignored) {}
            throw e;
        }
        return pipe[0];
    }
    public String[] getStreamTypes(Uri u, String filter) { return null; }
    public Uri canonicalize(Uri u) { return null; }
    public Uri uncanonicalize(Uri u) { return u; }
    public boolean refresh(Uri u, Bundle extras, android.os.CancellationSignal c) { return false; }
    public void shutdown() {}
    public void onConfigurationChanged(android.content.res.Configuration c) {}
    public void onLowMemory() {}
    public void onTrimMemory(int level) {}
    /*
     * Megler: the app's package. Every caller is in the app's one process here, whose uid (Binder.getCallingUid) and pid are
     * the app's: Google Play services' providers, hosted in it, see the caller the pid names too. It was the provider's own
     * package, and microG's account provider, called by Classroom's GoogleAuthUtil, said "UID [10100] is not related to
     * packageName [com.google.android.gms] (seems to be com.google.android.apps.classroom)" for every list of accounts.
     *
     * But for a provider of the app's while Google Play services' own code, hosted here, calls it: then it is Google Play
     * services' package, and Binder.getCallingUid their uid, as the call comes from their process on Android
     * (megler.Callers: Files by Google's provider of a shared folder answers no one else, Quick Share).
     */
    public final String getCallingPackage() { return megler.Callers.callingPackage(this); }
    public final String getCallingPackageUnchecked() { return getCallingPackage(); }
    public final String getReadPermission() { return mReadPermission; }
    public final String getWritePermission() { return mWritePermission; }
    protected final void setReadPermission(String p) { mReadPermission = p; }
    protected final void setWritePermission(String p) { mWritePermission = p; }
    protected final void setAuthorities(String a) { mAuthority = a; }
    public final String getAuthority() { return mAuthority; }
    public boolean isTemporary() { return false; }
    /* Each operation applied in its turn, as Android's: it was an empty answer, of no result for any of them. */
    public ContentProviderResult[] applyBatch(java.util.ArrayList<ContentProviderOperation> ops) throws OperationApplicationException {
        ContentProviderResult[] results = new ContentProviderResult[ops.size()];
        for (int i = 0; i < results.length; i++) results[i] = ops.get(i).apply(this, results, i);
        return results;
    }
    public ContentProviderResult[] applyBatch(String authority, java.util.ArrayList<ContentProviderOperation> ops) throws OperationApplicationException { return applyBatch(ops); }
    public void dump(java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {}
    /* As Android's: the caller is the app, its package and its uid, until the identity is restored (megler.Callers). */
    public final void restoreCallingIdentity(CallingIdentity token) {
        if (token == null) return;
        if (token.meglerAcross == 0) { megler.Callers.restore(token.binderToken); return; }
        megler.Ipc.restoreCallingPackage(token.meglerAcross);
        android.os.Binder.restoreCallingIdentity(token.binderToken);
    }
    public final CallingIdentity clearCallingIdentity() {
        CallingIdentity token = new CallingIdentity();
        token.meglerAcross = megler.Ipc.clearCallingPackage();
        token.binderToken = token.meglerAcross != 0 ? android.os.Binder.clearCallingIdentity() : megler.Callers.clear(true);
        return token;
    }
    // ---- An address' user, as Android 14 reads and writes it ("10@media")
    public static int getUserIdFromAuthority(String auth, int defaultUserId) {
        if (auth == null) return defaultUserId;
        int end = auth.lastIndexOf('@');
        if (end == -1) return defaultUserId;
        String userIdString = auth.substring(0, end);
        try {
            return Integer.parseInt(userIdString);
        } catch (NumberFormatException e) {
            android.util.Log.w("ContentProvider", "Error parsing userId.", e);
            return android.os.UserHandle.USER_NULL;
        }
    }
    public static int getUserIdFromAuthority(String auth) {
        return getUserIdFromAuthority(auth, android.os.UserHandle.USER_CURRENT);
    }
    public static int getUserIdFromUri(Uri uri, int defaultUserId) {
        if (uri == null) return defaultUserId;
        return getUserIdFromAuthority(uri.getAuthority(), defaultUserId);
    }
    public static int getUserIdFromUri(Uri uri) {
        return getUserIdFromUri(uri, android.os.UserHandle.USER_CURRENT);
    }
    public static String getAuthorityWithoutUserId(String auth) {
        if (auth == null) return null;
        int end = auth.lastIndexOf('@');
        return auth.substring(end+1);
    }
    public static Uri getUriWithoutUserId(Uri uri) {
        if (uri == null) return null;
        Uri.Builder builder = uri.buildUpon();
        builder.authority(getAuthorityWithoutUserId(uri.getAuthority()));
        return builder.build();
    }
    public static boolean uriHasUserId(Uri uri) {
        if (uri == null) return false;
        return !android.text.TextUtils.isEmpty(uri.getUserInfo());
    }
    public static Uri maybeAddUserId(Uri uri, int userId) {
        if (uri == null) return null;
        if (userId != android.os.UserHandle.USER_CURRENT
                && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            if (!uriHasUserId(uri)) {
                //We don't add the user Id if there's already one
                Uri.Builder builder = uri.buildUpon();
                builder.encodedAuthority("" + userId + "@" + uri.getEncodedAuthority());
                return builder.build();
            }
        }
        return uri;
    }
    public static Uri createContentUriForUser(
            Uri contentUri, android.os.UserHandle userHandle) {
        if (!ContentResolver.SCHEME_CONTENT.equals(contentUri.getScheme())) {
            throw new IllegalArgumentException(String.format(
                "Given URI [%s] is not a content URI: ", contentUri));
        }

        int userId = userHandle.getIdentifier();
        if (uriHasUserId(contentUri)) {
            if (String.valueOf(userId).equals(contentUri.getUserInfo())) {
                return contentUri;
            }
            throw new IllegalArgumentException(String.format(
                "Given URI [%s] already has a user ID, different from given user handle [%s]",
                contentUri,
                userId));
        }

        Uri.Builder builder = contentUri.buildUpon();
        builder.encodedAuthority(
                "" + userHandle.getIdentifier() + "@" + contentUri.getEncodedAuthority());
        return builder.build();
    }
    public static android.os.UserHandle getUserHandleFromUri(Uri uri) {
        return android.os.UserHandle.of(getUserIdFromUri(uri, android.os.Process.myUserHandle().getIdentifier()));
    }
    public static boolean isAuthorityRedirectedForCloneProfile(String authority) {
        // For now, only MediaProvider gets redirected.
        return android.provider.MediaStore.AUTHORITY.equals(authority);
    }
    // ---- platform API stubs (tools/compat/genstubs.py)
    public static final class CallingIdentity { CallingIdentity() {}
        int meglerAcross;   /* of a call from another app's process (megler.Ipc.clearCallingPackage) */
        // ---- generated by tools/compat/fillmembers.py (CallingIdentity): the platform's members this class does not write (signatures only)
        public long binderToken;
        public android.content.AttributionSource callingAttributionSource;
        public CallingIdentity(android.content.ContentProvider p0, long p1, android.content.AttributionSource p2) { this(); }
        // ---- end of generated members (CallingIdentity)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public ContentProvider(android.content.Context p0, java.lang.String p1, java.lang.String p2, android.content.pm.PathPermission[] p3) { this(); }
    public int checkUriPermission(android.net.Uri p0, int p1, int p2) { return 0; }
    protected int enforceReadPermissionInner(android.net.Uri p0, android.content.AttributionSource p1) { return 0; }
    protected int enforceWritePermissionInner(android.net.Uri p0, android.content.AttributionSource p1) { return 0; }
    public android.app.AppOpsManager getAppOpsManager() { return null; }
    public android.content.AttributionSource getCallingAttributionSource() { return mContext == null ? null : mContext.getAttributionSource(); }
    public java.lang.String getCallingAttributionTag() { return null; }
    public int getCallingDeviceId() { return 0; }
    public java.lang.String getCallingFeatureId() { return null; }
    public android.content.pm.PathPermission[] getPathPermissions() { return (android.content.pm.PathPermission[]) megler.Fill.get(meglerFill, "PathPermissions"); }
    protected boolean matchesOurAuthorities(java.lang.String p0) { return mAuthority != null && java.util.Arrays.asList(mAuthority.split(";")).contains(p0); }
    public void onCallingPackageChanged() {}
    public android.net.Uri rejectInsert(android.net.Uri p0, android.content.ContentValues p1) { return p0.buildUpon().appendPath("0").build(); }
    public void setAppOps(int p0, int p1) {}
    protected void setPathPermissions(android.content.pm.PathPermission[] p0) { meglerFill = megler.Fill.put(meglerFill, "PathPermissions", p0); }
    public void setTransportLoggingEnabled(boolean p0) {}
    public android.net.Uri validateIncomingUri(android.net.Uri p0) { return p0; }
    // ---- end of generated members
}
