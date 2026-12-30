// Overlay of core/framework/gen-src/android/os/SharedMemory.java (tools/build-framework.sh), a generated stub whose memory was none: map()
// answered null, which Android's never does, and an app that puts anything into it ended there with a NullPointerException. This is
// Android's own class (AOSP 14, android/os/SharedMemory.java) on the core's shared memory (megler.Native.sharedMemory: a region of ashmem's, as
// Android's is), mapped by mmap: every mapping, in native code too, is a view of the same pages. What differs is how the descriptor is held
// (a ParcelFileDescriptor) and how the buffer is made and freed (libcore's DirectByteBuffer and NioUtils, which the framework is not compiled against).
/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package android.os;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

public final class SharedMemory implements Parcelable, Closeable {
    private static final int EINVAL = 22, ENOMEM = 12;

    private ParcelFileDescriptor mFd;
    private final int mSize;

    private SharedMemory(ParcelFileDescriptor fd) {
        if (fd == null) throw new IllegalArgumentException("Unable to create SharedMemory from a null FileDescriptor");
        mFd = fd;
        mSize = megler.Native.sharedMemorySize(fd.getFd());
        if (mSize <= 0) throw new IllegalArgumentException("FileDescriptor is not a valid ashmem fd");
    }

    public static SharedMemory create(String name, int size) throws ErrnoException {
        if (size <= 0) throw new IllegalArgumentException("Size must be greater than zero");
        final int fd = megler.Native.sharedMemory(name == null ? "" : name, size);
        if (fd < 0) throw new ErrnoException("SharedMemory_create", ENOMEM);
        return new SharedMemory(ParcelFileDescriptor.adoptFd(fd));
    }

    private void checkOpen() {
        if (mFd == null) throw new IllegalStateException("SharedMemory is closed");
    }

    public static SharedMemory fromFileDescriptor(ParcelFileDescriptor fd) { return new SharedMemory(ParcelFileDescriptor.adoptFd(fd.detachFd())); }

    private static void validateProt(int prot) {
        if ((prot & ~(OsConstants.PROT_READ | OsConstants.PROT_WRITE | OsConstants.PROT_EXEC | OsConstants.PROT_NONE)) != 0) throw new IllegalArgumentException("Invalid prot value");
    }

    /** What a mapping made from now on may be: it is only ever taken away. */
    public boolean setProtect(int prot) {
        checkOpen();
        validateProt(prot);
        return megler.Native.sharedMemoryProtect(mFd.getFd(), prot);
    }

    public FileDescriptor getFileDescriptor() { return mFd == null ? new FileDescriptor() : mFd.getFileDescriptor(); }
    public int getFd() { return mFd == null ? -1 : mFd.getFd(); }
    public int getSize() {
        checkOpen();
        return mSize;
    }

    public ByteBuffer mapReadWrite() throws ErrnoException { return map(OsConstants.PROT_READ | OsConstants.PROT_WRITE, 0, mSize); }
    public ByteBuffer mapReadOnly() throws ErrnoException { return map(OsConstants.PROT_READ, 0, mSize); }

    public ByteBuffer map(int prot, int offset, int length) throws ErrnoException {
        checkOpen();
        validateProt(prot);
        if (offset < 0) throw new IllegalArgumentException("Offset must be >= 0");
        if (length <= 0) throw new IllegalArgumentException("Length must be > 0");
        if (offset + length > mSize) throw new IllegalArgumentException("offset + length must not exceed getSize()");
        final long address = Os.mmap(0, length, prot, OsConstants.MAP_SHARED, mFd.getFileDescriptor(), offset);
        final boolean readOnly = (prot & OsConstants.PROT_WRITE) == 0;
        // (The mapping goes with the last buffer on it, or by unmap: the buffer's own cleaner.)
        final Runnable unmapper = () -> {
            try { Os.munmap(address, length); } catch (ErrnoException e) { /* as Android's */ }
        };
        try {
            java.lang.reflect.Constructor<?> c = Class.forName("java.nio.DirectByteBuffer").getDeclaredConstructor(int.class, long.class, FileDescriptor.class, Runnable.class, boolean.class);
            c.setAccessible(true);
            return (ByteBuffer) c.newInstance(length, address, mFd.getFileDescriptor(), unmapper, readOnly);
        } catch (ReflectiveOperationException e) {
            unmapper.run();
            throw new ErrnoException("mmap", EINVAL);
        }
    }

    public static void unmap(ByteBuffer buffer) {
        if (!buffer.getClass().getName().equals("java.nio.DirectByteBuffer")) throw new IllegalArgumentException("ByteBuffer wasn't created by #map(int, int, int); can't unmap");
        try {
            Class.forName("java.nio.NioUtils").getMethod("freeDirectBuffer", ByteBuffer.class).invoke(null, buffer);
        } catch (ReflectiveOperationException e) {
            android.util.Log.w("SharedMemory", "a mapping was not given back", e);
        }
    }

    @Override public void close() {
        final ParcelFileDescriptor fd = mFd;
        mFd = null;
        try {
            if (fd != null) fd.close();
        } catch (IOException e) { /* as Android's */ }
    }

    @Override public int describeContents() { return CONTENTS_FILE_DESCRIPTOR; }
    @Override public void writeToParcel(Parcel dest, int flags) {
        checkOpen();
        dest.writeFileDescriptor(mFd.getFileDescriptor());
    }

    public ParcelFileDescriptor getFdDup() throws IOException {
        checkOpen();
        return ParcelFileDescriptor.dup(mFd.getFileDescriptor());
    }

    public static final Parcelable.Creator<SharedMemory> CREATOR = new Parcelable.Creator<SharedMemory>() {
        @Override public SharedMemory createFromParcel(Parcel source) { return new SharedMemory(source.readFileDescriptor()); }
        @Override public SharedMemory[] newArray(int size) { return new SharedMemory[size]; }
    };
}
