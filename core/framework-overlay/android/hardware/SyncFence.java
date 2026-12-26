// Overlay of core/framework/gen-src/android/hardware/SyncFence.java (tools/build-framework.sh), in place of the generated stub,
// which waited for nothing and said it had failed: Android says an empty fence has signalled already.
//
// What it is: a descriptor of a fence, or none. Every fence there is here has signalled by the time it is handed out (the layer's
// EGL gives those out so: core/src/ndk/mg_egl.c), so that waiting for one ends at once.
package android.hardware;

import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import java.io.IOException;

public final class SyncFence implements AutoCloseable, android.os.Parcelable {
    public static final long SIGNAL_TIME_INVALID = -1L;
    public static final long SIGNAL_TIME_PENDING = Long.MAX_VALUE;
    public static final Creator<SyncFence> CREATOR = megler.Parcels.kept(SyncFence.class);

    private ParcelFileDescriptor mFd;
    private final long mSignalled;

    private SyncFence(ParcelFileDescriptor fd) {
        mFd = fd;
        mSignalled = fd != null ? System.nanoTime() : SIGNAL_TIME_INVALID;
    }
    public SyncFence(SyncFence other) {
        ParcelFileDescriptor fd = null;
        try { if (other.isValid()) fd = other.getFdDup(); } catch (IOException e) { /* (none, then) */ }
        mFd = fd;
        mSignalled = other.mSignalled;
    }
    public static SyncFence create(ParcelFileDescriptor wrapped) { return new SyncFence(wrapped); }
    public static SyncFence createEmpty() { return new SyncFence((ParcelFileDescriptor) null); }
    public static SyncFence adopt(int fileDescriptor) { return new SyncFence(fileDescriptor >= 0 ? ParcelFileDescriptor.adoptFd(fileDescriptor) : null); }

    public synchronized boolean isValid() { return mFd != null; }
    public synchronized ParcelFileDescriptor getFdDup() throws IOException {
        if (mFd == null) throw new IllegalStateException("Cannot dup the FD of an invalid SyncFence");
        return mFd.dup();
    }
    public boolean await(java.time.Duration timeout) { return true; }
    public boolean awaitForever() { return true; }
    public long getSignalTime() { return isValid() ? mSignalled : SIGNAL_TIME_INVALID; }
    @Override public synchronized void close() {
        if (mFd == null) return;
        try { mFd.close(); } catch (IOException e) { /* (gone all the same) */ }
        mFd = null;
    }

    @Override public int describeContents() { return CONTENTS_FILE_DESCRIPTOR; }
    @Override public void writeToParcel(Parcel out, int flags) { megler.Parcels.write(out, this); }
}
