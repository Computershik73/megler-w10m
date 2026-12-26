// Megler: file descriptors across a channel to another app's process (megler.Ipc).
//
// On Android Binder's driver gives the other process a descriptor of its own for the same open file. Here the two are two
// packages' processes, each in an app container of its own: neither can put a handle into the other, and what both reach by a
// path is the services' shared folder alone (MicroG.SHARED). So a descriptor goes as what the other side can make its like of:
//
//   PATH    a file both sides have there -- Google Play services' own private files lie in it, under another name in their own
//           process (Native.sharedPath): opened again by the other side, as it is open here and at the same place in it.
//   COPY    any other file open for reading, one deleted meanwhile among them (their BitmapTeleporter hands over such a one, with
//           the picture's bytes): its content in a file of the channels' folder, which the other side opens and removes at once.
//   STREAM  a pipe, a socket, or a private file open for writing alone: the other side gets the end of a pipe (a socket pair) of
//           its own, and the two sides' ends of the stream (End) carry what goes in at one end to the other, both ways for a
//           socket. The end of the data, and a reader that is gone, are told as a pipe tells them.
//
// Anything else -- a folder, an event's or an epoll's descriptor, shared memory -- cannot go: null at the other side, said in
// the log by megler.Flat.
//
// A stream's data goes in messages of its own (Ipc's STREAM), on a slot each direction of the channel keeps for them (mg_ipc.h):
// the side they come to only puts them by, whatever its other threads wait for -- a callback that reads its pipe to the end
// before it returns among them -- and a thread of the stream's own writes them out. A sender is no more than WINDOW ahead of
// what has been written (CREDIT), so that a reader who takes his time holds up his own stream and nothing else.
package megler;

import android.util.Log;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.ArrayDeque;

final class IpcFd {
    private IpcFd() {}
    private static final int PATH = 1, COPY = 2, STREAM = 3;

    /* The copies' files: this app's name, a number, and this. */
    private static final String COPIED = ".fd";
    private static int sCopies;
    private static boolean sSwept;

    /**
     * The descriptor, written for the other side: it stays the caller's, whatever goes of it goes as a duplicate. `from` and
     * `count`: the part of the file that is meant (an asset's in its APK), or 0 and -1 for all of it; what comes back is where
     * that part begins in what the other side gets.
     */
    static long write(Ipc.Connection c, DataOutputStream out, FileDescriptor fd, long from, long count) throws IOException {
        if (!fd.valid()) throw new IOException("the descriptor is closed");
        Sys.Stat st = Sys.fstat(fd);
        int kind = st.kind(), flags = Sys.flags(fd), access = flags & Sys.O_ACCMODE;
        if (kind == Sys.S_IFREG) {
            String shared = sharedPath(fd, st);
            if (shared != null) {
                out.writeByte(PATH);
                out.writeUTF(shared);
                out.writeInt(flags & (Sys.O_ACCMODE | Sys.O_APPEND));
                out.writeLong(Sys.seek(fd, 0, Sys.SEEK_CUR));
                return from;
            }
            if (access != Sys.O_WRONLY) {
                if (access == Sys.O_RDWR) Log.i(Ipc.TAG, "a file of this app's alone, open for writing too, goes to " + c.peerPackage + " as a copy: what is written into it there stays there");
                boolean part = count >= 0;
                String copy = copied(fd, part ? from : 0, part ? count : Long.MAX_VALUE);
                out.writeByte(COPY);
                out.writeUTF(copy);
                out.writeLong(part ? 0 : Sys.seek(fd, 0, Sys.SEEK_CUR));
                return part ? 0 : from;
            }
        } else if (kind != Sys.S_IFIFO && kind != Sys.S_IFSOCK) {
            throw new IOException("a descriptor of this kind (mode " + Integer.toOctalString(st.mode) + ") reaches no other app's process");
        }
        boolean socket = kind == Sys.S_IFSOCK;
        End end = new End(c, c.streamId(), Sys.dup(fd), socket || access != Sys.O_WRONLY, socket || access != Sys.O_RDONLY, socket);
        if (!c.keep(end)) { end.lost(); throw new IOException("the channel is closed"); }
        out.writeByte(STREAM);
        out.writeInt(end.id);
        out.writeBoolean(end.reads);
        out.writeBoolean(end.writes);
        return from;
    }

    /** What write() wrote at the other side, as a descriptor of this process's own; null, said in the log, where it cannot be made. */
    static FileDescriptor read(Ipc.Connection c, DataInputStream in) throws IOException {
        int how = in.readByte();
        String what = "a stream";
        try {
            switch (how) {
            case PATH: {
                String path = in.readUTF();
                int flags = in.readInt();
                long at = in.readLong();
                what = path;
                if (!path.startsWith(MicroG.SHARED + "/") || path.contains("/../")) throw new IOException("no file of the services' folder");
                return at(Sys.open(path, flags & (Sys.O_ACCMODE | Sys.O_APPEND), 0), at);
            }
            case COPY: {
                String name = in.readUTF();
                long at = in.readLong();
                what = name;
                if (name.indexOf('/') >= 0 || !name.endsWith(COPIED)) throw new IOException("no copy's file");
                File f = new File(Ipc.DIR, name);
                FileDescriptor fd = Sys.open(f.getPath(), Sys.O_RDONLY, 0);
                f.delete();
                return at(fd, at);
            }
            case STREAM: {
                int id = in.readInt();
                boolean theyRead = in.readBoolean(), theyWrite = in.readBoolean(), both = theyRead && theyWrite;
                FileDescriptor[] two = both ? Sys.socketPair() : Sys.pipe();
                // (What they read is written into this side's end here, and read out of the app's; a pipe's first is its read end.)
                FileDescriptor ours = theyRead ? two[1] : two[0], app = theyRead ? two[0] : two[1];
                End end;
                try { end = new End(c, id, ours, theyWrite, theyRead, both); } catch (IOException e) { Sys.close(app); throw e; }
                if (c.keep(end)) end.begin(true); else end.lost();   // (the other process has ended: the end of the data, and no reader)
                return app;
            }
            }
        } catch (Sys.Failed e) {
            Log.w(Ipc.TAG, "a descriptor from " + c.peerPackage + " (" + what + ") cannot be had here: " + e.getMessage());
            return null;
        }
        throw new IOException("a descriptor of an unknown kind, " + how);
    }

    private static FileDescriptor at(FileDescriptor fd, long at) throws IOException {
        if (at > 0) {
            try { Sys.seek(fd, at, Sys.SEEK_SET); } catch (IOException e) { Sys.close(fd); throw e; }
        }
        return fd;
    }

    /* The file's path in the services' folder, when it lies there and is still the one at its path; null otherwise. */
    private static String sharedPath(FileDescriptor fd, Sys.Stat st) {
        try {
            String link = Sys.link(fd);
            String shared = link.startsWith("/") ? Native.sharedPath(link) : null;
            return shared != null && Sys.stat(shared).same(st) ? shared : null;
        } catch (IOException e) {
            return null;
        }
    }

    /* So much of the file from there in a new file of the channels' folder: its name. */
    private static String copied(FileDescriptor fd, long from, long count) throws IOException {
        String mine = Native.packageName() + ".";
        String name;
        synchronized (IpcFd.class) {
            if (!sSwept) {
                sSwept = true;
                new File(Ipc.DIR).mkdirs();
                // (What an earlier run of this app left: its calls are over, and nobody will open them.)
                String[] left = new File(Ipc.DIR).list();
                if (left != null) for (String n : left) if (n.startsWith(mine) && n.endsWith(COPIED) && digits(n, mine.length(), n.length() - COPIED.length())) new File(Ipc.DIR, n).delete();
            }
            name = mine + ++sCopies + COPIED;
        }
        File f = new File(Ipc.DIR, name);
        boolean whole = false;
        try (java.io.FileOutputStream to = new java.io.FileOutputStream(f)) {
            byte[] b = new byte[32 << 10];
            long at = 0;
            for (int n; at < count && (n = Sys.read(fd, b, 0, (int) Math.min(b.length, count - at), from + at)) > 0; at += n) to.write(b, 0, n);
            whole = true;
        } finally {
            if (!whole) f.delete();
        }
        return name;
    }
    private static boolean digits(String s, int from, int to) {
        for (int k = from; k < to; k++) if (s.charAt(k) < '0' || s.charAt(k) > '9') return false;
        return to > from;
    }

    // ------------------------------------------------------------------------------------------------ a stream

    /* What an end is told by the other: OPEN, the other end is there (from the side that got the descriptor), and both begin;
       DATA; END, no more comes; CREDIT, so many bytes written out; CLOSED, nobody reads what is sent. */
    static final int OPEN = 1, DATA = 2, END = 3, CREDIT = 4, CLOSED = 5;
    private static final int CHUNK = 32 << 10, WINDOW = 256 << 10;

    /** One side's end of a stream: `fd`, read and sent to the other end, or what comes from there written into it, or both. */
    static final class End {
        private final Ipc.Connection conn;
        final int id;
        final long made = android.os.SystemClock.uptimeMillis();
        private final FileDescriptor fd, wake, waker;
        final boolean reads, writes, socket;
        private boolean begun;
        private int running;
        /* Sent: so many bytes not written out yet at the other end; nobody reads them there. */
        private int ahead;
        private boolean unread;
        /* Come, to be written; no more comes. */
        private final ArrayDeque<byte[]> come = new ArrayDeque<>();
        private boolean ended;

        /* (`fd` is this end's from here on, closed with it -- and closed here where the end cannot be made.) */
        End(Ipc.Connection conn, int id, FileDescriptor fd, boolean reads, boolean writes, boolean socket) throws IOException {
            this.conn = conn;
            this.id = id;
            this.fd = fd;
            this.reads = reads;
            this.writes = writes;
            this.socket = socket;
            FileDescriptor[] two = { null, null };
            if (reads) {
                try { two = Sys.pipe(); } catch (IOException e) { Sys.close(fd); throw e; }
            }
            wake = two[0];
            waker = two[1];
        }

        /* Its threads started, once: at the side that got the descriptor at once, the first of them telling the other end. */
        void begin(boolean first) {
            synchronized (this) {
                if (begun) return;
                begun = true;
                running = (reads ? 1 : 0) + (writes ? 1 : 0);
            }
            if (reads) run("ipc-fd-out ", () -> { if (first) tell(OPEN, null, 0); send(); });
            if (writes) run("ipc-fd-in ", () -> { if (first && !reads) tell(OPEN, null, 0); receive(); });
        }

        private void run(String name, Runnable r) {
            // (A stack of 128 KB: these threads read and write a buffer, and an app in 2 GB has none to spare.)
            Thread t = new Thread(null, () -> { r.run(); finish(); }, name + conn.peerPackage, 128 << 10);
            t.setDaemon(true);
            t.start();
        }

        private boolean tell(int what, byte[] b, int n) { return conn.tell(id, what, b, n); }

        boolean begun() { synchronized (this) { return begun; } }

        /** What the other end says (on the thread of the streams' slot: nothing here waits). */
        void told(int what, byte[] b, int n) {
            if (what == OPEN) { begin(false); return; }
            synchronized (this) {
                switch (what) {
                case DATA: if (writes) come.add(b); break;
                case END: ended = true; break;
                case CREDIT: ahead -= n; break;
                case CLOSED: unread = true; wake(); break;
                }
                notifyAll();
            }
        }

        /** The other process has ended: what has come is written out still, and then it is the end. */
        void lost() {
            synchronized (this) {
                ended = unread = true;
                wake();
                notifyAll();
                if (begun) return;
                begun = true;
            }
            finish();
        }

        /* The thread that waits for the descriptor (send), out of its wait. */
        private void wake() {
            if (waker != null && waker.valid()) try { Sys.write(waker, new byte[1], 0, 1); } catch (IOException e) { /* (its thread is over) */ }
        }

        /* What the descriptor gives, sent as it comes, until its end or until nobody wants it. */
        private void send() {
            byte[] b = new byte[CHUNK];
            try {
                for (;;) {
                    synchronized (this) {
                        while (ahead >= WINDOW && !unread) wait();
                        if (unread) return;
                    }
                    if (!Sys.waitReadable(fd, wake)) return;
                    int n = Sys.read(fd, b, 0, b.length);
                    if (n <= 0) break;
                    synchronized (this) { ahead += n; }
                    if (!tell(DATA, b, n)) return;
                }
            } catch (IOException | InterruptedException e) { /* (its end, whatever ended it: a socket its other side reset) */ }
            tell(END, null, 0);
        }

        /* What comes from the other end, written into the descriptor, until its end or until nobody reads it. */
        private void receive() {
            for (;;) {
                byte[] b;
                synchronized (this) {
                    while (come.isEmpty() && !ended) try { wait(); } catch (InterruptedException e) { /* (on) */ }
                    if (come.isEmpty()) break;
                    b = come.remove();
                }
                try {
                    for (int at = 0; at < b.length; ) at += Sys.write(fd, b, at, b.length - at);
                } catch (IOException e) {
                    // (EPIPE: whoever read it is gone, and the writer at the other side is to learn it)
                    tell(CLOSED, null, 0);
                    return;
                }
                tell(CREDIT, null, b.length);
            }
            if (socket) try { Sys.shutdownWrite(fd); } catch (IOException e) { /* (closed meanwhile) */ }
        }

        /* One of its threads is over; with the last, its descriptors are closed. */
        private void finish() {
            synchronized (this) { if (--running > 0) return; }
            conn.let(this);
            Sys.close(fd);
            synchronized (this) { Sys.close(wake); Sys.close(waker); }
        }
    }
}
