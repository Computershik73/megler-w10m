package android.renderscript;

import android.content.Context;

import java.util.ArrayList;

/** A context: Android 6's, where create() gives the process's one of its kind, which destroy() leaves as it is. */
public class RenderScript {
    public static final int CREATE_FLAG_NONE = 0x0000;
    public static final int CREATE_FLAG_LOW_LATENCY = 0x0002;
    public static final int CREATE_FLAG_LOW_POWER = 0x0004;
    public static final int CREATE_FLAG_WAIT_FOR_ATTACH = 0x0008;

    private static final ArrayList<RenderScript> sOfProcess = new ArrayList<>();
    private Context mApplicationContext;
    private ContextType mType = ContextType.NORMAL;
    private int mFlags, mVersion;
    private boolean mOfProcess, mDestroyed;
    private RSErrorHandler mErrorCallback;
    private RSMessageHandler mMessageCallback;

    protected RenderScript() {}
    private RenderScript(Context ctx, ContextType ct, int flags, int version) {
        if (ctx != null) mApplicationContext = ctx.getApplicationContext();
        mType = ct;
        mFlags = flags;
        mVersion = version;
    }

    public static RenderScript create(Context ctx) { return create(ctx, ContextType.NORMAL); }
    public static RenderScript create(Context ctx, ContextType ct) { return create(ctx, ct, CREATE_FLAG_NONE); }
    public static RenderScript create(Context ctx, int sdkVersion) { return create(ctx, sdkVersion, ContextType.NORMAL, CREATE_FLAG_NONE); }
    public static RenderScript create(Context ctx, ContextType ct, int flags) { return create(ctx, megler.Manifest.targetSdk, ct, flags); }
    public static RenderScript create(Context ctx, int sdkVersion, ContextType ct, int flags) {
        if (sdkVersion < 23) return internalCreate(ctx, sdkVersion, ct, flags);
        synchronized (sOfProcess) {
            for (RenderScript have : sOfProcess) if (have.mType == ct && have.mFlags == flags && have.mVersion == sdkVersion) return have;
            RenderScript made = internalCreate(ctx, sdkVersion, ct, flags);
            made.mOfProcess = true;
            sOfProcess.add(made);
            return made;
        }
    }
    public static RenderScript createMultiContext(Context ctx, ContextType ct, int flags, int API_number) { return internalCreate(ctx, API_number, ct, flags); }
    private static RenderScript internalCreate(Context ctx, int version, ContextType ct, int flags) {
        if ((flags & ~(CREATE_FLAG_LOW_LATENCY | CREATE_FLAG_LOW_POWER | CREATE_FLAG_WAIT_FOR_ATTACH)) != 0)
            throw new RSIllegalArgumentException("Invalid flags passed.");
        return new RenderScript(ctx, ct, flags, version);
    }
    public static void releaseAllContexts() {
        synchronized (sOfProcess) {
            for (RenderScript have : sOfProcess) have.mDestroyed = true;
            sOfProcess.clear();
        }
    }
    public static long getMinorID() { return 0; }
    public static long getMinorVersion() { return 0; }

    void validate() {
        if (mDestroyed) throw new RSInvalidStateException("Calling RS with no Context active.");
    }
    public final Context getApplicationContext() { return mApplicationContext; }
    public void contextDump() { validate(); }
    public void finish() { validate(); }
    public void destroy() {
        // (The process's context goes with the process, as on Android.)
        if (mOfProcess) return;
        validate();
        mDestroyed = true;
    }
    protected void finalize() throws Throwable { super.finalize(); }
    boolean isAlive() { return !mDestroyed; }

    public void setPriority(Priority p) { validate(); }
    public void sendMessage(int id, int[] data) {}
    public void setMessageHandler(RSMessageHandler msg) { mMessageCallback = msg; }
    public RSMessageHandler getMessageHandler() { return mMessageCallback; }
    public void setErrorHandler(RSErrorHandler msg) { mErrorCallback = msg; }
    public RSErrorHandler getErrorHandler() { return mErrorCallback; }

    public enum ContextType {
        NORMAL(0), DEBUG(1), PROFILE(2);
        int mID;
        ContextType(int id) { mID = id; }
    }
    public enum Priority {
        LOW(15), NORMAL(-8);
        int mID;
        Priority(int id) { mID = id; }
    }
    public static class RSMessageHandler implements Runnable {
        protected int[] mData;
        protected int mID;
        protected int mLength;
        public void run() {}
    }
    public static class RSErrorHandler implements Runnable {
        protected String mErrorMessage;
        protected int mErrorNum;
        public void run() {}
    }
}
