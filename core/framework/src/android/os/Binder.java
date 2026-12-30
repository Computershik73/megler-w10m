package android.os;

/** A local binder: everything runs in one process here, so transact() calls onTransact() directly. */
public class Binder implements IBinder {
    private IInterface mOwner;
    private String mDescriptor;
    public Binder() {}
    public Binder(String descriptor) { mDescriptor = descriptor; }
    /* The app's own process, or that of the app whose call from another process runs here (megler.Ipc). */
    public static final int getCallingPid() {
        int[] relayed = sMeglerRelayed.isEmpty() ? null : sMeglerRelayed.get(Thread.currentThread());
        return relayed != null && relayed[1] == 0 ? relayed[2] : android.os.Process.myPid();
    }
    /*
     * The app's uid, the one process's -- or, for the length of a call made as another's: Google Play services', for a call
     * their hosted code makes into a provider of the app's (megler.Callers: Files by Google's shared folder); another app's,
     * for a call passed on from its process (megler.PlaySplits gives the Play Store's split install service the request an
     * app made of it, megler.PlayLicensing its licensing service an app's licence check; meglerCallingUid) -- until the callee
     * clears the identity, as Binder tells a service on Android.
     */
    public static final int getCallingUid() {
        if (!sMeglerRelayed.isEmpty()) {
            int[] relayed = sMeglerRelayed.get(Thread.currentThread());
            if (relayed != null && relayed[1] == 0) return relayed[0];
        }
        return megler.Callers.callingUid();
    }
    /*
     * Megler: the calls passed on from other apps' processes, each on the thread that makes it, until meglerCallingUid(-1)
     * there: by thread, the caller's uid, whether the callee cleared it, and its pid. Each thread its own, as each binder thread is on
     * Android: a split install request is passed on the Play Store's main thread while a licence check is passed on a thread
     * of its own (the Play Store's licensing service blocks its caller while its libraries load), and each is the call of
     * the app that made it -- with one slot for both, one could be told the other's caller, or its own process.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Thread, int[]> sMeglerRelayed = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long RELAYED = 0x4D45474C52450001L, RELAYED_CLEARED = 0x4D45474C52450002L, NOTHING_CLEARED = 0x4D45474C52450003L;
    /** @hide */
    public static void meglerCallingUid(int uid) {
        if (uid < 0) sMeglerRelayed.remove(Thread.currentThread());
        else sMeglerRelayed.put(Thread.currentThread(), new int[] { uid, 0, android.os.Process.myPid() });
    }
    /** The caller of what this thread runs from here on: another process's (megler.Ipc). What it was is given back by meglerCallerWas. @hide */
    public static Object meglerCaller(int uid, int pid) { return sMeglerRelayed.put(Thread.currentThread(), new int[] { uid, 0, pid }); }
    /** @hide */
    public static void meglerCallerWas(Object was) {
        if (was == null) sMeglerRelayed.remove(Thread.currentThread());
        else sMeglerRelayed.put(Thread.currentThread(), (int[]) was);
    }
    public static final int getCallingUidOrThrow() { return getCallingUid(); }
    public static final UserHandle getCallingUserHandle() { return UserHandle.getUserHandleForUid(getCallingUid()); }
    public static final long clearCallingIdentity() {
        int[] relayed = sMeglerRelayed.isEmpty() ? null : sMeglerRelayed.get(Thread.currentThread());
        if (relayed != null) {
            boolean was = relayed[1] != 0;
            relayed[1] = 1;
            return was ? RELAYED_CLEARED : RELAYED;
        }
        final long token = megler.Callers.clear(false);
        return token != 0 ? token : NOTHING_CLEARED;   // (a token is never 0 on Android)
    }
    public static final void restoreCallingIdentity(long token) {
        if (token == RELAYED || token == RELAYED_CLEARED) {
            int[] relayed = sMeglerRelayed.get(Thread.currentThread());
            if (relayed != null) relayed[1] = token == RELAYED_CLEARED ? 1 : 0;
            return;
        }
        if (token != NOTHING_CLEARED) megler.Callers.restore(token);
    }
    public static final int getThreadStrictModePolicy() { return 0; }
    public static final void setThreadStrictModePolicy(int policyMask) {}
    public static final void flushPendingCommands() {}
    /** For a program without a loop of its own: its thread answers calls until the process ends. */
    public static final void joinThreadPool() { for (;;) SystemClock.sleep(Integer.MAX_VALUE); }
    public static boolean isProxy(IInterface iface) { return false; }
    public void attachInterface(IInterface owner, String descriptor) { mOwner = owner; mDescriptor = descriptor; }
    public String getInterfaceDescriptor() { return mDescriptor; }
    public boolean pingBinder() { return true; }
    public boolean isBinderAlive() { return true; }
    public IInterface queryLocalInterface(String descriptor) { if (mDescriptor != null && mDescriptor.equals(descriptor)) return mOwner; return null; }
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(getInterfaceDescriptor()); return true; }
        return false;
    }
    public void dump(java.io.FileDescriptor fd, String[] args) {}
    public void dumpAsync(java.io.FileDescriptor fd, String[] args) {}
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter fout, String[] args) {}
    /*
     * The call made at once, onTransact on the caller's thread. Into a binder of another of the app's processes (megler.Processes:
     * a class scope of its own) a RuntimeException the callee throws ends as Android's Binder.execTransact ends it there: one of
     * the kinds a reply carries (Parcel.getExceptionCode) goes on to the caller, as readException throws it again; any other,
     * and any at all in a one-way call, is the callee's process's to log ("Uncaught remote exception") and the call fails, false
     * and an empty reply, which the caller's proxy reads as no exception and nothing. WeChat's web pages (its ":tools" process)
     * ask the main process's WebViewStubService for the account through its proxy; before sign-in the stub throws WeChat's own
     * NoResetUinStack, which reached the web page's main thread here and ended the app halfway through signing in (reports
     * #200, #202). In one process, as on Android, the exception reaches the caller.
     */
    public final boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (data != null) data.setDataPosition(0);
        boolean r;
        try {
            r = onTransact(code, data, reply, flags);
        } catch (RuntimeException e) {
            boolean oneway = (flags & FLAG_ONEWAY) != 0;
            if (!oneway && Parcel.getExceptionCode(e) != 0 || !megler.Processes.otherProcess(this)) throw e;
            android.util.Log.w("Binder", "*** Uncaught remote exception!  (Exceptions are not yet supported across processes.)", e);
            if (reply != null) reply.setDataSize(0);
            r = false;
        }
        if (reply != null) reply.setDataPosition(0);
        return r;
    }
    public void linkToDeath(DeathRecipient recipient, int flags) {}
    public boolean unlinkToDeath(DeathRecipient recipient, int flags) { return true; }
    /** Android's, for the warnings of a system process that calls into an app: the binder given, always. (They answered null.) */
    public static IBinder allowBlocking(IBinder binder) { return binder; }
    public static IBinder defaultBlocking(IBinder binder) { return binder; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final boolean CHECK_PARCEL_SIZE = false;
    public static boolean LOG_RUNTIME_EXCEPTION;
    public static final int UNSET_WORKSOURCE = -1;
    public static void allowBlockingForCurrentThread() {}
    public static void blockUntilThreadAvailable() {}
    public static long clearCallingWorkSource() { return 0L; }
    public static void copyAllowBlocking(android.os.IBinder p0, android.os.IBinder p1) {}
    public static void defaultBlockingForCurrentThread() {}
    public static void disableStackTracking() {}
    public static void enableStackTracking() {}
    public static int getCallingUidOrWtf(java.lang.String p0) { return 0; }
    public static int getCallingWorkSourceUid() { return 0; }
    public static boolean isDirectlyHandlingTransaction() { return false; }
    public static boolean isDirectlyHandlingTransactionNative() { return false; }
    public static boolean isStackTrackingEnabled() { return false; }
    public static void restoreCallingWorkSource(long p0) {}
    public static long setCallingWorkSourceUid(int p0) { return 0L; }
    public static void setDumpDisabled(java.lang.String p0) {}
    public static void setGlobalInheritRt(boolean p0) {}
    public static void setIsDirectlyHandlingTransactionOverride(boolean p0) {}
    public static void setProxyTransactListener(android.os.Binder.ProxyTransactListener p0) {}
    public static void setWarnOnBlocking(boolean p0) {}
    public static void transactionCallback(int p0, int p1, int p2, int p3) {}
    public void forceDowngradeToSystemStability() {}
    public android.os.IBinder getExtension() { return (android.os.IBinder) megler.Fill.get(meglerFill, "Extension"); }
    public int getMaxTransactionId() { return 0; }
    public java.lang.String getTransactionName(int p0) { return null; }
    public java.lang.String getTransactionTraceName(int p0) { return null; }
    public int handleShellCommand(android.os.ParcelFileDescriptor p0, android.os.ParcelFileDescriptor p1, android.os.ParcelFileDescriptor p2, java.lang.String[] p3) { return 0; }
    public void markVintfStability() {}
    protected void onUnhandledException(int p0, int p1, java.lang.Exception p2) {}
    public void setExtension(android.os.IBinder p0) { meglerFill = megler.Fill.put(meglerFill, "Extension", p0); }
    public void setInheritRt(boolean p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class PropagateWorkSourceTransactListener implements android.os.Binder.ProxyTransactListener {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public PropagateWorkSourceTransactListener() {}
        public void onTransactEnded(java.lang.Object p0) {}
        public java.lang.Object onTransactStarted(android.os.IBinder p0, int p1) { return null; }
    }
    public interface ProxyTransactListener {
        void onTransactEnded(java.lang.Object p0);
        java.lang.Object onTransactStarted(android.os.IBinder p0, int p1);
        default java.lang.Object onTransactStarted(android.os.IBinder p0, int p1, int p2) { return null; }
    }
    // ---- end of generated nested classes
}
