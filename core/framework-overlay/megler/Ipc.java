// Megler: Binder between two apps' processes (docs/MICROG.md, "A process of their own").
//
// On Windows 10 Mobile each Android app is a package of its own, in an app container of its own, and what two packages of
// Megler's both reach is the publisher's shared folder. A channel (core/src/run/mg_ipc.c, megler.Native.ipc*) is a file
// there that both processes map, with the file's byte-range locks as its signals: the app's process makes it (the
// client), and the process of the app it binds a service of -- Google Play services' own -- attaches to it (the server,
// started out of sight for the request "megler.Ipc:<the file's name>", or finding the file itself: the flag ipc-host-scan).
//
// Over a channel a transaction goes as Binder's driver carries it: the Parcel's bytes, and its table of objects written
// out (megler.Flat), a Binder in it as a number of the channel's -- the other side makes a proxy of it (RemoteBinder), or
// finds its own object again when the number is one of its own. A call waits on the slot it was made on; a call the other
// side makes back while it serves one (to a binder this side passed it) comes on that same slot, and runs on the thread
// that waits there, as Binder runs it on the waiting thread. A one-way call is acknowledged as it arrives, and run in
// order. The callee sees the caller's uid (Binder.getCallingUid; megler.Peers: who the other side is). A proxy the caller
// lets go of is said to the side that made the binder, which lets go of it once every proxy of it is gone. A file descriptor
// goes as megler.IpcFd says.
//
// Each side holds a byte of the file for as long as it lives, and the system lets go of a process's locks however it ends:
// the other side learns of the end at once (a thread waits on that byte), its proxies are dead (DeadObjectException,
// linkToDeath's recipients told), and a service bound across is disconnected (onServiceDisconnected), as when Android's
// service process dies.
//
// What a client binds over a channel: the server's root (handle 0, Host) binds the service in its own process as the
// client's request, and answers its binder. Which bindings go so: megler.Services asks routes() (the flag
// ipc-bind-<package>; Google Play services' once they run in a process of their own, the flag gms-process).
package megler;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;

public final class Ipc {
    private Ipc() {}
    static final String TAG = "MeglerIpc";
    /** The folder of the channels' files: beside the services' shared state, which every app's process mounts. */
    public static final String DIR = MicroG.SHARED + "/ipc";
    /** The request a server is started out of sight for (AppRunner): this word and the channel file's name. */
    public static final String MARKER = "megler.Ipc:";

    /* A message's first byte. */
    private static final byte CALL = 1, REPLY = 2, ONEWAY = 3, ACK = 4, RELEASE = 5, STREAM = 6;
    /*
     * What this side can read: the other's messages may hold no more than its number says (peerLevel). The two packages may be of
     * two versions of Megler's, each app being updated by itself. 1: the first the channel was released with.
     */
    static final int LEVEL = 1;
    /* A reply's status. */
    private static final int OK = 0, NOT_HANDLED = 1, NO_TARGET = 2;
    /* The root's handle, that of the same root for Google Play services' own code in an app's process (Speaker), and its
       transactions. */
    static final int ROOT = 0, OWN_ROOT = -1;
    private static final int BIND = 1, UNBIND = 2, START = 3, STOP = 4, BROADCAST = 5, P_QUERY = 6, P_INSERT = 7, P_UPDATE = 8,
        P_DELETE = 9, P_TYPE = 10, P_CALL = 11, P_OPEN = 12, P_OPEN_TYPED = 13, P_STREAM_TYPES = 14;
    /* What the client is, and the permissions it holds now (megler.Peers). */
    static final int INTRODUCE = 15, PERMISSIONS = 16;
    /* The client's root: what the server's process sends the client's app (a broadcast for it). */
    private static final int DELIVER = 21;
    /* Either's: a provider's rows changed (changed()); the accounts did (accountsChanged). */
    private static final int CHANGED = 22, ACCOUNTS = 23;
    /* What the client listens for of the server's broadcasts to all and to its own package, and one of them (toListeners). */
    private static final int LISTENS = 17, HEAR = 24;
    /* What the client is to the system changed (megler.Importance): the word in the channel's file says to what. */
    private static final int IMPORTANCE = 18;
    /* A PendingIntent's sender (Pending): its send. */
    private static final int SEND = 1;
    /* The client's messages: the first 9 slots (mg_ipc.h's MG_IPC_UP), served by the server; the server's: the next 5. The last of
       each is for the streams' messages alone. */
    private static final int UP = 9, SLOTS = 14;

    // ------------------------------------------------------------------------------------------------ a channel's side

    /** One side of a channel: its exported binders, its proxies of the other side's, the threads that serve its slots. */
    public static final class Connection {
        final long ch;
        final boolean server;
        final String peerPackage;
        /* The other app's uid as this process knows it, and a pid for its process (megler.Peers). */
        final int peerUid, peerPid, peerLevel;
        /* What the other side was told last that this process is (Importance.say). */
        int saidToBe = android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        private volatile boolean dead;
        private final Object lock = new Object();
        private final HashMap<Integer, Export> exports = new HashMap<>();
        /* By their binder: what the app was handed, or handed over, and what Google Play services' own code was (Speaker). */
        private final IdentityHashMap<IBinder, Export> exported = new IdentityHashMap<>(), exportedOwn = new IdentityHashMap<>();
        private int nextId = 1;
        private final HashMap<Integer, ProxyRef> proxies = new HashMap<>();
        private final ArrayList<Runnable> onDeath = new ArrayList<>();
        /* One-way calls, run in the order they came; and this side's own on their way out, in the order they were made. (Each
           a thread that ends once there has been nothing for it for a while.) */
        private final java.util.concurrent.ExecutorService oneway, outgoing;
        private int outBytes;

        private Connection(long ch, boolean server, String peerPackage) {
            this.ch = ch;
            this.server = server;
            this.peerPackage = peerPackage;
            this.peerUid = Peers.uidOf(peerPackage);
            this.peerPid = Peers.pid();
            this.peerLevel = Native.ipcPeer(ch, 2);
            this.oneway = inOrder("ipc-oneway " + peerPackage);
            this.outgoing = inOrder("ipc-out " + peerPackage);
        }
        static java.util.concurrent.ExecutorService inOrder(String name) {
            java.util.concurrent.ThreadPoolExecutor e = new java.util.concurrent.ThreadPoolExecutor(1, 1, 10, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, name);
                    t.setDaemon(true);
                    return t;
                });
            e.allowCoreThreadTimeOut(true);
            return e;
        }

        /* The threads that serve the other side's messages (the server: the client's 9 slots; the client: the server's 5), and
           the one that waits for the other side's end. */
        private void start() {
            for (int s = server ? 0 : UP; s < (server ? UP : SLOTS); s++) {
                final int slot = s;
                Thread t = new Thread(() -> serve(slot), "ipc-binder " + peerPackage + " " + slot);
                t.setDaemon(true);
                t.start();
            }
            Thread w = new Thread(() -> { Native.ipcWatch(ch); died(); }, "ipc-watch " + peerPackage);
            w.setDaemon(true);
            w.start();
        }

        public boolean dead() { return dead; }
        public int peerUid() { return peerUid; }
        public String peerPackage() { return peerPackage; }

        /** Run when the other side ends (at once where it has already). */
        public void onDeath(Runnable r) {
            synchronized (lock) {
                if (!dead) { onDeath.add(r); return; }
            }
            r.run();
        }
        /** No longer: what `r` was for has been let go of. */
        void forget(Runnable r) { synchronized (lock) { onDeath.remove(r); } }

        /** The proxy of the other side's root: what a client asks of the server, the app or (own) Google Play services' own code. */
        IBinder root(boolean own) { return proxy(own ? OWN_ROOT : ROOT, false, own); }

        /** This side's root: what the server answers the client's requests with (handle 0, and OWN_ROOT). */
        void setRoot(IBinder root) {
            synchronized (lock) {
                Export e = new Export(ROOT, root, false), own = new Export(OWN_ROOT, root, true);
                e.sent = own.sent = Integer.MAX_VALUE;
                exports.put(ROOT, e);
                exports.put(OWN_ROOT, own);
                exported.put(root, e);
                exportedOwn.put(root, own);
            }
        }

        private void died() {
            ArrayList<Runnable> told;
            ArrayList<RemoteBinder> gone = new ArrayList<>();
            ArrayList<IpcFd.End> ends;
            synchronized (lock) {
                if (dead) return;
                dead = true;
                told = new ArrayList<>(onDeath);
                onDeath.clear();
                for (ProxyRef r : proxies.values()) { RemoteBinder p = r.get(); if (p != null) gone.add(p); }
                proxies.clear();
                exports.clear();
                exported.clear();
                exportedOwn.clear();
                ends = new ArrayList<>(streams.values());
            }
            Log.i(TAG, "the channel to " + peerPackage + " (pid " + peerPid + ") is closed: " + gone.size() + " proxies dead");
            for (IpcFd.End e : ends) e.lost();
            for (RemoteBinder p : gone) p.died();
            for (Runnable r : told) {
                try { r.run(); } catch (RuntimeException e) { Log.w(TAG, "after the end of " + peerPackage, e); }
            }
            oneway.shutdown();
            outgoing.shutdown();
            Native.ipcClose(ch);
            synchronized (sClients) { if (sClients.get(peerPackage) == this) sClients.remove(peerPackage); }
        }

        /** This side's end, the other side told (its proxies here dead, as at the other's). */
        public void close() { died(); }

        // ---- binders, written and read for the other side (megler.Flat)

        /*
         * Who speaks over a channel from an app to Google Play services: the app -- or (own) their own code, which runs in the
         * app's process as their screens do (megler.MicroG.activity), and is them to their process and not the app. Whoever a
         * call is made as, every binder in it and in its answer is his: his calls through it are made so, and the other side's
         * come to it so. So a binder that both of them hold has two numbers, and its number says who calls (Export.own); the
         * roots are two to begin with (ROOT, OWN_ROOT).
         */
        private final class Speaker implements Flat.Live {
            final boolean own;
            Speaker(boolean own) { this.own = own; }
            @Override public void writeBinder(DataOutputStream out, IBinder b) throws IOException { Connection.this.writeBinder(out, b, own); }
            @Override public IBinder readBinder(DataInputStream in) throws IOException { return Connection.this.readBinder(in, own); }
            @Override public int[] here(String pkg, int uid, int pid) { return Peers.here(Connection.this, own, pkg, uid, pid); }
            @Override public void writePending(DataOutputStream out, android.app.PendingIntent pi) throws IOException { Connection.this.writePending(out, pi, own); }
            @Override public android.app.PendingIntent readPending(DataInputStream in) throws IOException { return Connection.this.readPending(in, own); }
            @Override public long writeDescriptor(DataOutputStream out, java.io.FileDescriptor fd, long from, long count) throws IOException {
                return IpcFd.write(Connection.this, out, fd, from, count);
            }
            @Override public java.io.FileDescriptor readDescriptor(DataInputStream in) throws IOException { return IpcFd.read(Connection.this, in); }
        }
        private final Speaker app = new Speaker(false), theirs = new Speaker(true);

        private void writeBinder(DataOutputStream out, IBinder b, boolean own) throws IOException {
            if (b == null) { out.writeByte(0); return; }
            if (b instanceof RemoteBinder) {
                RemoteBinder r = (RemoteBinder) b;
                if (r.conn != this) throw new IOException("a binder of a third process's (" + r.conn.peerPackage + ") goes to " + peerPackage + " no further");
                out.writeByte(2);   // the other side's own
                out.writeInt(r.id);
                return;
            }
            Export e;
            synchronized (lock) {
                if (dead) throw new IOException("the channel is closed");
                IdentityHashMap<IBinder, Export> made = own ? exportedOwn : exported;
                e = made.get(b);
                if (e == null) {
                    e = new Export(nextId++, b, own);
                    exports.put(e.id, e);
                    made.put(b, e);
                }
                if (e.sent != Integer.MAX_VALUE) e.sent++;
            }
            out.writeByte(1);       // this side's
            out.writeInt(e.id);
        }

        private IBinder readBinder(DataInputStream in, boolean own) throws IOException {
            int kind = in.readByte();
            if (kind == 0) return null;
            int id = in.readInt();
            if (kind == 2) {
                synchronized (lock) { Export e = exports.get(id); return e == null ? null : e.binder; }
            }
            return proxy(id, true, own);
        }

        // ---- file descriptors: the streams of those that go so (megler.IpcFd)

        /* The streams between the two processes, this side's ends of them: the maker numbers a stream, the server with numbers below 0. */
        private final HashMap<Integer, IpcFd.End> streams = new HashMap<>();
        private int lastStream;
        int streamId() { synchronized (lock) { return server ? -++lastStream : ++lastStream; } }
        boolean keep(IpcFd.End end) {
            ArrayList<IpcFd.End> unopened = new ArrayList<>(0);
            synchronized (lock) {
                if (dead) return false;
                // (One the other side has not opened in a minute it did not take: what held it could not be read there.)
                long now = SystemClock.uptimeMillis();
                for (IpcFd.End e : streams.values()) if (now - e.made > 60000 && !e.begun()) unopened.add(e);
                streams.put(end.id, end);
            }
            for (IpcFd.End e : unopened) e.lost();
            return true;
        }
        void let(IpcFd.End end) { synchronized (lock) { if (streams.get(end.id) == end) streams.remove(end.id); } }

        /* A message to a stream's other end: false where there is none any more. (Never from a thread that serves a slot.) */
        boolean tell(int id, int what, byte[] b, int n) {
            if (dead) return false;
            boolean data = what == IpcFd.DATA;
            byte[] m = new byte[10 + (data ? n : 0)];
            m[0] = STREAM;
            put32(m, 1, id);
            m[5] = (byte) what;
            put32(m, 6, n);
            if (data) System.arraycopy(b, 0, m, 10, n);
            int slot = Native.ipcSlotTake(ch, true);
            if (slot < 0) return false;
            try {
                byte[] a = Native.ipcSend(ch, slot, m, m.length) ? Native.ipcReceive(ch, slot) : null;
                if (a == null || a.length == 0) { died(); return false; }
                return a.length > 1 && a[1] != 0;
            } finally {
                Native.ipcSlotGive(ch, slot);
            }
        }

        /*
         * A PendingIntent: who made it, its kind, request code, flags and intent, and a binder that sends it where it was made
         * (Pending) -- or its own one, back where it came from. The other side makes a PendingIntent of it whose sends go
         * there (PendingIntent.meglerRemote); an activity's of Google Play services' is started in the app's process, where
         * their activities run.
         */
        private void writePending(DataOutputStream out, android.app.PendingIntent pi, boolean own) throws IOException {
            IBinder sender = pi.meglerRemoteSender();
            if (sender == null) sender = Pending.of(pi);
            out.writeUTF(pi.getCreatorPackage());
            out.writeInt(pi.meglerKind());
            out.writeInt(pi.meglerRequest());
            out.writeInt(pi.meglerFlags());
            byte[] intent = Flat.intent(pi.meglerIntent());
            out.writeInt(intent.length);
            out.write(intent);
            writeBinder(out, sender, own);
        }

        private android.app.PendingIntent readPending(DataInputStream in, boolean own) throws IOException {
            String creator = in.readUTF();
            int kind = in.readInt(), request = in.readInt(), flags = in.readInt();
            byte[] intent = new byte[in.readInt()];
            in.readFully(intent);
            IBinder sender = readBinder(in, own);
            if (sender instanceof Pending) return ((Pending) sender).pi;
            if (sender == null) return null;
            synchronized (lock) {
                java.lang.ref.WeakReference<android.app.PendingIntent> had = pendings.get(sender);
                android.app.PendingIntent p = had == null ? null : had.get();
                if (p != null) return p;
                p = android.app.PendingIntent.meglerRemote(creator, kind, request, flags, Flat.intent(intent, reader(own)), sender);
                pendings.put(sender, new java.lang.ref.WeakReference<>(p));
                return p;
            }
        }
        /* The PendingIntents made for the other side's, by their sender's proxy: one PendingIntent for one of theirs. */
        private final java.util.WeakHashMap<IBinder, java.lang.ref.WeakReference<android.app.PendingIntent>> pendings = new java.util.WeakHashMap<>();

        private RemoteBinder proxy(int id, boolean counted, boolean own) {
            synchronized (lock) {
                ProxyRef r = proxies.get(id);
                RemoteBinder p = r == null ? null : r.get();
                if (p == null) {
                    reap();
                    p = new RemoteBinder(this, id, own);
                    r = new ProxyRef(p, this, id);
                    proxies.put(id, r);
                    if (dead) p.died();
                }
                if (counted) r.received++;
                return p;
            }
        }

        /* A proxy the collector took: the other side told, with how many times it was handed this binder. */
        void collected(ProxyRef r) {
            synchronized (lock) { if (proxies.get(r.id) == r) proxies.remove(r.id); }
            if (dead || r.id == ROOT || r.id == OWN_ROOT || r.received == 0) return;
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream(16);
                DataOutputStream out = new DataOutputStream(b);
                out.writeByte(RELEASE);
                out.writeInt(r.id);
                out.writeInt(r.received);
                post(b.toByteArray(), true);
            } catch (IOException | RemoteException e) { /* (closed meanwhile) */ }
        }

        private void released(int id, int count) {
            synchronized (lock) {
                Export e = exports.get(id);
                if (e == null || e.sent == Integer.MAX_VALUE) return;
                e.sent -= count;
                if (e.sent <= 0) { exports.remove(id); (e.own ? exportedOwn : exported).remove(e.binder); }
            }
        }

        // ---- a call of this side's

        boolean call(int id, boolean own, int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (dead) throw new DeadObjectException("the process of " + peerPackage + " has ended");
            boolean oneWay = (flags & IBinder.FLAG_ONEWAY) != 0;
            byte[] msg;
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream(64 + (data != null ? data.dataSize() : 0));
                DataOutputStream out = new DataOutputStream(b);
                out.writeByte(oneWay ? ONEWAY : CALL);
                out.writeInt(id);
                out.writeInt(code);
                out.writeInt(flags);
                writeParcel(out, data, own);
                msg = b.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);   // (a stream in memory does not fail)
            }
            if (oneWay) { post(msg, false); return true; }
            byte[] answer = exchange(msg, reply, own);
            int status = ((answer[1] & 0xff) << 24) | ((answer[2] & 0xff) << 16) | ((answer[3] & 0xff) << 8) | (answer[4] & 0xff);
            if (status == NO_TARGET) throw new DeadObjectException("the binder is gone from the process of " + peerPackage);
            return status == OK;
        }

        /*
         * A one-way message, sent by a thread of its own: its caller goes on at once, as on Android, whatever the other process
         * does. One that Windows has suspended -- an app out of sight -- takes nothing until it runs again, and Google Play
         * services' thread that tells it of a place or a message would wait for it with whatever it holds, and the app in front
         * for them. What waits so is OUT_MAX at most, as Binder's space for one-way calls: past it a call fails, too large.
         */
        private static final int OUT_MAX = 512 << 10;
        private void post(byte[] msg, boolean always) throws RemoteException {
            synchronized (outgoing) {
                if (dead) throw new DeadObjectException("the process of " + peerPackage + " has ended");
                if (!always && outBytes > 0 && outBytes + msg.length > OUT_MAX)
                    throw new android.os.TransactionTooLargeException("one-way calls of " + outBytes + " bytes wait for the process of " + peerPackage + " already");
                outBytes += msg.length;
                try {
                    outgoing.execute(() -> {
                        try { exchange(msg, null, false); } catch (RemoteException e) { /* (its process ended) */ }
                        finally { synchronized (outgoing) { outBytes -= msg.length; } }
                    });
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    throw new DeadObjectException("the process of " + peerPackage + " has ended");
                }
            }
        }

        /*
         * A message out and the answer back, on the slot of the call this thread serves for this channel (a call back while
         * it serves one) or on a slot of its own; whatever the other side sends meanwhile on that slot -- a call back of its
         * own, a one-way call, a release -- is served here. The reply's parcel is read into `reply`.
         */
        private byte[] exchange(byte[] msg, Parcel reply, boolean as) throws RemoteException {
            Serving here = Serving.top();
            // (a one-way call being run has no slot of its own to call back on: Serving's slot -1)
            boolean own = here == null || here.conn != this || here.slot < 0;
            int slot = own ? Native.ipcSlotTake(ch, false) : here.slot;
            if (slot < 0) throw new DeadObjectException("the process of " + peerPackage + " has ended");
            if (own) waiting(1);
            try {
                if (!Native.ipcSend(ch, slot, msg, msg.length)) { died(); throw new DeadObjectException("the process of " + peerPackage + " has ended"); }
                for (;;) {
                    byte[] m = Native.ipcReceive(ch, slot);
                    if (m == null || m.length == 0) { died(); throw new DeadObjectException("the process of " + peerPackage + " has ended"); }
                    if (m[0] == REPLY || m[0] == ACK) {
                        if (m[0] == REPLY && reply != null) readParcel(m, 5, reply, as ? null : Thread.currentThread().getContextClassLoader(), as);
                        return m;
                    }
                    served(slot, m);
                }
            } finally {
                if (own) { waiting(-1); Native.ipcSlotGive(ch, slot); }
            }
        }

        /* What the other process is started and kept running for (Native.backgroundApp's request): a client's, where a shell
           starts it; and the calls of this side's that wait for it, and since when none was answered (keep). */
        String request;
        final java.util.concurrent.atomic.AtomicInteger waits = new java.util.concurrent.atomic.AtomicInteger();
        volatile long waitsSince;
        /* (keep's own: the starts since it was last seen running, by how often this app had been hidden then (AppRunner.hides),
           the next one's time, the last start's and request's.) */
        int starts, hides;
        long startNext, startedAt, askedAt;
        private void waiting(int n) {
            final boolean first = waits.getAndAdd(n) == 0;
            if (first || n < 0) waitsSince = SystemClock.uptimeMillis();
            if (first && request != null && AppRunner.pausedByHost()) keepNow(false);
        }

        // ---- the other side's calls

        private void serve(int slot) {
            for (;;) {
                byte[] m = Native.ipcReceive(ch, slot);
                if (m == null || m.length == 0) { died(); return; }
                served(slot, m);
            }
        }

        /* One message of the other side's on a slot, served, and its answer sent there. */
        private void served(int slot, byte[] m) {
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(m, 1, m.length - 1));
                switch (m[0]) {
                case CALL: {
                    int id = in.readInt(), code = in.readInt(), flags = in.readInt();
                    byte[] answer = run(slot, id, code, flags, m, 13, true);
                    Native.ipcSend(ch, slot, answer, answer.length);
                    return;
                }
                case ONEWAY: {
                    final int id = in.readInt(), code = in.readInt(), flags = in.readInt();
                    // (In the queue before it is acknowledged: the caller's next may come on another slot, to another thread.)
                    try { oneway.execute(() -> run(-1, id, code, flags, m, 13, false)); } catch (java.util.concurrent.RejectedExecutionException e) { /* (closed meanwhile) */ }
                    Native.ipcSend(ch, slot, new byte[] { ACK }, 1);
                    return;
                }
                case STREAM: {
                    IpcFd.End end;
                    synchronized (lock) { end = streams.get(in.readInt()); }
                    int what = in.readByte(), n = in.readInt();
                    if (end != null) end.told(what, what == IpcFd.DATA ? java.util.Arrays.copyOfRange(m, 10, 10 + n) : null, n);
                    Native.ipcSend(ch, slot, new byte[] { ACK, (byte) (end != null ? 1 : 0) }, 2);
                    return;
                }
                case RELEASE:
                    released(in.readInt(), in.readInt());
                    Native.ipcSend(ch, slot, new byte[] { ACK }, 1);
                    return;
                default:
                    Log.w(TAG, "a message of kind " + m[0] + " from " + peerPackage + " is not one there is: the channel is closed");
                    died();
                }
            } catch (IOException e) {
                Log.w(TAG, "a message from " + peerPackage + " cannot be read: the channel is closed", e);
                died();
            }
        }

        /* A call of the other side's run on its target, as the caller's; its REPLY (or null for a one-way call). */
        private byte[] run(int slot, int id, int code, int flags, byte[] m, int at, boolean answer) {
            final IBinder target;
            final boolean own;
            synchronized (lock) { Export e = exports.get(id); target = e == null ? null : e.binder; own = e != null && e.own; }
            Parcel data = Parcel.obtain(), reply = answer ? Parcel.obtain() : null;
            int status;
            Serving.push(new Serving(this, slot, own));
            // (own: a call within Google Play services, from another process of theirs. A one-way call's caller has no pid, as on Android.)
            Object outer = Binder.meglerCaller(own ? android.os.Process.myUid() : peerUid, answer ? peerPid : 0);
            try {
                if (target == null) status = NO_TARGET;
                else {
                    ClassLoader l = target.getClass().getClassLoader();
                    readParcel(m, at, data, l, own);
                    try {
                        status = target.transact(code, data, reply, flags) ? OK : NOT_HANDLED;
                    } catch (RemoteException | RuntimeException e) {
                        // (Binder's way: an exception the callee did not write itself goes to the caller in the reply)
                        status = OK;
                        if (reply != null) {
                            reply.setDataSize(0);
                            reply.setDataPosition(0);
                            reply.writeException(e instanceof RuntimeException ? (RuntimeException) e : new IllegalStateException(e));
                        }
                        if (!answer) Log.w(TAG, "a one-way call of " + peerPackage + "'s threw", e);
                    } catch (Error e) {
                        Log.e(TAG, "a call of " + peerPackage + "'s to " + target + " (" + code + ") ended with an error", e);
                        status = OK;
                        if (reply != null) {
                            reply.setDataSize(0);
                            reply.setDataPosition(0);
                            reply.writeException(new IllegalStateException(e.toString()));
                        }
                    }
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "a call of " + peerPackage + "'s cannot be read", e);
                status = NOT_HANDLED;
            } finally {
                Serving.pop();
                Binder.meglerCallerWas(outer);
                data.recycle();
            }
            if (!answer) return null;
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream(64 + reply.dataSize());
                DataOutputStream out = new DataOutputStream(b);
                out.writeByte(REPLY);
                out.writeInt(status);
                writeParcel(out, status == OK ? reply : null, own);
                return b.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            } finally {
                reply.recycle();
            }
        }

        // ---- a parcel: its bytes, and its table of objects written out (megler.Flat), its Binders through this channel

        private void writeParcel(DataOutputStream out, Parcel p, boolean own) throws IOException {
            if (p == null) { out.writeInt(0); out.writeInt(0); return; }
            byte[] bytes = p.meglerBytes();
            Object[] table = p.meglerObjects();
            out.writeInt(bytes.length);
            out.write(bytes);
            if (table.length == 0) { out.writeInt(0); return; }
            byte[] t = Flat.objects(table, own ? theirs : app);
            out.writeInt(t.length);
            out.write(t);
        }

        private void readParcel(byte[] m, int at, Parcel p, ClassLoader l, boolean own) {
            int n = int32(m, at);
            byte[] bytes = java.util.Arrays.copyOfRange(m, at + 4, at + 4 + n);
            int tn = int32(m, at + 4 + n);
            // (A class of the framework's own, as this side's root is, says nothing of the app's.)
            if (l == null || Fields.boot(l)) l = reader(own);
            IdentityHashMap<Object, java.util.List<android.os.ParcelFileDescriptor>> made = new IdentityHashMap<>();
            Object[] table = tn == 0 ? null : Flat.objects(m, at + 8 + n, tn, l, own ? theirs : app, made);
            p.meglerRestore(bytes, table, made.isEmpty() ? null : made, own ? theirs : app);
        }
    }

    /* The classes for what a call or its answer brings: the app's -- a channel is taken up before the app's class loader is
       made: waited for -- or, where it is Google Play services' own code's in an app's process (Speaker), theirs. */
    private static ClassLoader reader(boolean own) {
        if (own && !GooglePackages.GMS.equals(Native.packageName())) return Flat.THEIRS;
        AppRunner.awaitClassLoader(30000);
        return ContextImpl.app().getClassLoader();
    }

    private static int int32(byte[] m, int at) {
        return ((m[at] & 0xff) << 24) | ((m[at + 1] & 0xff) << 16) | ((m[at + 2] & 0xff) << 8) | (m[at + 3] & 0xff);
    }
    private static void put32(byte[] m, int at, int v) {
        m[at] = (byte) (v >> 24); m[at + 1] = (byte) (v >> 16); m[at + 2] = (byte) (v >> 8); m[at + 3] = (byte) v;
    }

    /** The package whose call from another process this thread serves now (a provider's getCallingPackage), or null. */
    public static String callingPackage() {
        Serving s = Serving.top();
        return s == null ? null : s.cleared ? Native.packageName() : s.own ? GooglePackages.GMS : s.conn.peerPackage;
    }
    /** The channel whose call this thread serves now, whoever at its other end calls (Speaker); null on any other thread. */
    static Connection serving() { Serving s = Serving.top(); return s == null ? null : s.conn; }
    /** ContentProvider.clearCallingIdentity on such a thread: the package is this app's from here on. 0 on any other thread, else what restoreCallingPackage puts back. */
    public static int clearCallingPackage() {
        Serving s = Serving.top();
        if (s == null) return 0;
        int was = s.cleared ? 2 : 1;
        s.cleared = true;
        return was;
    }
    public static void restoreCallingPackage(int was) {
        Serving s = Serving.top();
        if (s != null && was == 1) s.cleared = false;
    }

    /** A PendingIntent of this process's, sent for the other side (Connection.writePending): its binder, one for each. */
    private static final class Pending extends Binder {
        private static final java.util.WeakHashMap<android.app.PendingIntent, Pending> ALL = new java.util.WeakHashMap<>();
        final android.app.PendingIntent pi;
        private Pending(android.app.PendingIntent pi) { this.pi = pi; }
        static Pending of(android.app.PendingIntent pi) {
            synchronized (ALL) {
                Pending p = ALL.get(pi);
                if (p == null) ALL.put(pi, p = new Pending(pi));
                return p;
            }
        }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != SEND) return super.onTransact(code, data, reply, flags);
            int resultCode = data.readInt();
            Intent fill = (Intent) data.readValue(null);
            try {
                pi.send(ContextImpl.app(), resultCode, fill);
                if (reply != null) reply.writeInt(0);
            } catch (android.app.PendingIntent.CanceledException e) {
                if (reply != null) reply.writeInt(1);
            }
            return true;
        }
    }

    /** A PendingIntent of another process's sent where it was made (PendingIntent.meglerRemote's send): false when it was canceled. */
    public static boolean sendRemote(IBinder sender, int code, Intent fill) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInt(code);
            data.writeValue(fill);
            sender.transact(SEND, data, reply, 0);
            return reply.readInt() == 0;
        } catch (RemoteException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * A PendingIntent whose process has ended (its send found no answer): one of Google Play services' is sent for them all the
     * same, in the process they have next, as Android keeps a PendingIntent whatever becomes of its maker's process. False
     * where its process is there (it was canceled), or it is another app's, which is not started for it.
     */
    public static boolean sendAfter(android.app.PendingIntent p, Intent filled) {
        IBinder sender = p.meglerRemoteSender();
        String pkg = p.getCreatorPackage();
        if (sender == null || sender.isBinderAlive() || !GooglePackages.GMS.equals(pkg) || pkg.equals(Native.packageName())) return false;
        oneWay(pkg, p.isBroadcast() ? BROADCAST : START, filled);
        return true;
    }

    /** A binder this side handed the other: its number, who calls it (Speaker), and how many times it went (the other side's proxies of it). */
    private static final class Export {
        final int id;
        final IBinder binder;
        final boolean own;
        int sent;
        Export(int id, IBinder binder, boolean own) { this.id = id; this.binder = binder; this.own = own; }
    }

    /** The call a thread serves now, for a call it makes back on the same slot. */
    private static final class Serving {
        final Connection conn;
        final int slot;
        final boolean own;      /* Google Play services' own (Speaker) */
        boolean cleared;        /* clearCallingPackage */
        Serving(Connection conn, int slot, boolean own) { this.conn = conn; this.slot = slot; this.own = own; }
        private static final ThreadLocal<ArrayDeque<Serving>> STACK = ThreadLocal.withInitial(ArrayDeque::new);
        static Serving top() { return STACK.get().peek(); }
        static void push(Serving s) { STACK.get().push(s); }
        static void pop() { STACK.get().pop(); }
    }

    // ------------------------------------------------------------------------------------------------ proxies

    /** A binder of the other side's process: its calls go over the channel. */
    public static final class RemoteBinder implements IBinder {
        final Connection conn;
        final int id;
        final boolean own;      /* its calls are Google Play services' own (Speaker) */
        private final ArrayList<DeathRecipient> recipients = new ArrayList<>();
        private boolean gone;
        RemoteBinder(Connection conn, int id, boolean own) { this.conn = conn; this.id = id; this.own = own; }

        @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (data != null) data.setDataPosition(0);
            boolean r = conn.call(id, own, code, data, reply, flags);
            if (reply != null) reply.setDataPosition(0);
            return r;
        }
        @Override public String getInterfaceDescriptor() throws RemoteException {
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                transact(INTERFACE_TRANSACTION, data, reply, 0);
                return reply.readString();
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        @Override public boolean pingBinder() { return !conn.dead(); }
        @Override public boolean isBinderAlive() { return !conn.dead(); }
        @Override public IInterface queryLocalInterface(String descriptor) { return null; }
        @Override public void dump(java.io.FileDescriptor fd, String[] args) {}
        @Override public void dumpAsync(java.io.FileDescriptor fd, String[] args) {}
        @Override public void linkToDeath(DeathRecipient r, int flags) throws RemoteException {
            synchronized (recipients) {
                if (gone) throw new DeadObjectException("the process of " + conn.peerPackage + " has ended");
                recipients.add(r);
            }
        }
        @Override public boolean unlinkToDeath(DeathRecipient r, int flags) {
            synchronized (recipients) { return recipients.remove(r); }
        }
        void died() {
            ArrayList<DeathRecipient> told;
            synchronized (recipients) {
                if (gone) return;
                gone = true;
                told = new ArrayList<>(recipients);
                recipients.clear();
            }
            for (DeathRecipient r : told) {
                try { r.binderDied(this); } catch (RuntimeException e) { Log.w(TAG, "a death recipient threw", e); }
            }
        }
        @Override public String toString() { return "RemoteBinder{" + conn.peerPackage + " #" + id + (own ? ", as itself" : "") + "}"; }
    }

    /* The proxies the collector takes, told to the side that made their binders (Connection.collected). */
    private static final ReferenceQueue<RemoteBinder> sGone = new ReferenceQueue<>();
    private static final class ProxyRef extends WeakReference<RemoteBinder> {
        final Connection conn;
        final int id;
        int received;
        ProxyRef(RemoteBinder p, Connection conn, int id) { super(p, sGone); this.conn = conn; this.id = id; }
    }
    /* (Its thread is started with the first proxy: every app's broadcasts ask this class whether one is for a client of its
       process, deliverToClient, and an app that has no channel has no thread of it.) */
    private static boolean sReaping;
    private static synchronized void reap() {
        if (sReaping) return;
        sReaping = true;
        Thread t = new Thread(() -> {
            for (;;) {
                try {
                    ProxyRef r = (ProxyRef) sGone.remove();
                    r.conn.collected(r);
                } catch (InterruptedException e) { /* (on) */ }
            }
        }, "ipc-proxies");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------------------------------------ the client

    /* The channels to the processes of other apps, by their package. */
    private static final HashMap<String, Connection> sClients = new HashMap<>();
    private static int sNext;

    /** Whether a binding of `intent` goes to another app's process over a channel: the flag ipc-bind-<its package>. */
    public static boolean routes(Intent intent) {
        String pkg = packageOf(intent);
        return pkg != null && !pkg.equals(Native.packageName()) && Native.flag("ipc-bind-" + pkg);
    }

    private static String packageOf(Intent i) {
        if (i == null) return null;
        return i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
    }

    /**
     * The channel to `pkg`'s process, made and its process asked for: started out of sight for the request
     * "megler.Ipc:<file>" (megler_system_host.background_app) or finding the file itself; waited for up to `timeoutMs`. Null
     * where it did not come. Not on the main thread.
     */
    public static Connection connect(String pkg, int timeoutMs) {
        if (hostedHere(pkg)) return null;
        // One opening at a time for a package: the threads that ask meanwhile wait for it, each as long as it waits (the
        // main thread not long, waitFor), and none makes a channel of its own -- the first asks of an app are many at once.
        Opening o;
        boolean mine = false;
        synchronized (sClients) {
            Connection c = sClients.get(pkg);
            if (c != null && !c.dead()) return c;
            o = sOpening.get(pkg);
            if (o == null) {
                o = new Opening();
                sOpening.put(pkg, o);
                mine = true;
            }
        }
        if (!mine) {
            try { o.done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { /* (as it is) */ }
            return o.result;
        }
        final Opening opening = o;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // (the main thread does not open it itself: a thread of its own does, as long as it takes, and the main thread waits
            // its own while)
            Thread t = new Thread(() -> open(pkg, opening), "ipc-open " + pkg);
            t.setDaemon(true);
            t.start();
            try { o.done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { /* (as it is) */ }
            return o.result;
        }
        open(pkg, o);
        return o.result;
    }

    /* An opening of a channel to a package's process, which the threads that ask meanwhile wait for. */
    private static final class Opening {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        volatile Connection result;
    }
    private static final HashMap<String, Opening> sOpening = new HashMap<>();
    /* How long a channel's opening is waited for, as long as the other app's cold start takes. */
    private static final int OPEN_MS = 60000;
    /* The packages whose process has had a channel of this one's, and the openings that came to nothing since, by package. */
    private static final java.util.HashSet<String> sHad = new java.util.HashSet<>();
    private static final HashMap<String, Integer> sFailures = new HashMap<>();

    private static void open(String pkg, Opening o) {
        try {
            final int hides = AppRunner.hides();
            o.result = openNow(pkg, OPEN_MS);
            // (One that came to nothing while this app was out of sight says nothing of the package.)
            if (o.result == null && (AppRunner.pausedByHost() || AppRunner.hides() != hides)) return;
            boolean leave;
            synchronized (sClients) {
                Integer n = sFailures.get(pkg);
                sFailures.put(pkg, o.result != null ? 0 : n == null ? 1 : n + 1);
                if (o.result != null) sHad.add(pkg);
                // (One that was here before may be again in a moment: Windows ended it, or its package is being updated.)
                leave = o.result == null && sFailures.get(pkg) >= (sHad.contains(pkg) ? 3 : 1);
            }
            // (Before those that wait for this opening go on: they ask again in this process then, hostedHere.)
            if (leave && GooglePackages.GMS.equals(pkg)) MicroG.hostHere();
        } finally {
            synchronized (sClients) {
                if (o.result != null) sClients.put(pkg, o.result);
                sOpening.remove(pkg);
            }
            o.done.countDown();
        }
        if (o.result == null) return;
        // (Once it is among the channels to look after, and told whether or not one was looked after before: a keeper that finds none
        // waits until it is told.)
        if (o.result.request != null) { startKeeping(); keepNow(false); }
        Importance.say(o.result);
        listen(o.result);
    }

    private static Connection openNow(String pkg, int timeoutMs) {
        new File(DIR).mkdirs();
        String me = Native.packageName();
        long ch = 0;
        String name = null;
        for (int tries = 0; tries < 4 && ch == 0; tries++) {
            synchronized (sClients) { name = pkg + "~" + me + "." + android.os.Process.myPid() + "." + (sNext++) + ".chan"; }
            ch = Native.ipcCreate(DIR + "/" + name, android.os.Process.myUid(), LEVEL);
        }
        if (ch == 0) return null;
        long began = SystemClock.uptimeMillis();
        // (The tests' other process finds the file by itself, and no shell starts it.)
        final boolean finds = Native.flag("ipc-host-scan");
        String why = Native.backgroundApp(pkg, MARKER + name, 1) == 0 && !finds ? "nothing here can start it" : null;
        // (By the time this app runs: Windows suspends it out of sight, and gives up a start under way with it -- made anew as
        // this app is in front again.)
        int turns = timeoutMs / 500, hides = AppRunner.hides();
        while (why == null && !Native.ipcReady(ch, 500)) {
            final boolean front = !AppRunner.pausedByHost();
            if (!finds && front && AppRunner.hides() != hides) {
                hides = AppRunner.hides();
                turns = timeoutMs / 500;
                Native.backgroundApp(pkg, MARKER + name, 1);
            } else if (--turns <= 0) why = "it did not take the channel";
            // (refused, or ended before it came to it: the shell's log says which)
            else if (!finds && front && Native.backgroundApp(pkg, MARKER + name, 2) <= 0) why = "it is not to be had now";
        }
        if (why != null) {
            Log.w(TAG, "no channel to the process of " + pkg + ", after " + (SystemClock.uptimeMillis() - began) + " ms: " + why + " (" + name + ")");
            Native.backgroundApp(pkg, MARKER + name, 0);
            Native.ipcClose(ch);
            return null;
        }
        Connection c = new Connection(ch, false, pkg);
        c.setRoot(new ClientRoot(c));
        Log.i(TAG, "a channel to " + pkg + " (pid " + c.peerPid + ", uid " + c.peerUid + ") in " + (SystemClock.uptimeMillis() - began) + " ms: " + name);
        final String request = MARKER + name;
        c.onDeath(() -> Native.backgroundApp(pkg, request, 0));
        if (!finds) c.request = request;
        c.start();
        Importance.say(c);
        Peers.introduce(c);
        Gsf.check();
        return c;
    }

    /*
     * Windows lets another package's process run out of sight for as long as this app's connection to its app service is there
     * (megler.play), which it ends as this app goes out of sight itself, minimized or with the screen off: "Windows canceled
     * the task (SystemPolicy)", "app: suspending", the HP's log says. The process stands then as it is, its end of the channel
     * held, and an app that is in front again would wait for its answers for good. So the connection is looked after: once a
     * second while this app is in front, or a call of its waits; and one that is gone is opened again for the same channel.
     * The process goes on where it stood, and answers what was asked meanwhile. A call that has waited ten seconds over a
     * connection that looks open has the request handed over once more: the shell closes one that does not answer. And one
     * that Windows refuses START_TIMES times, some half a minute, with this app in front, is given up: the calls that wait
     * throw as if the process had ended, and the next ask opens a channel anew -- or has them run here (open).
     */
    private static final int START_TIMES = 5;
    private static final Object sKeep = new Object();
    private static boolean sKeeping, sKeepNow;
    private static long sFrontAt;
    /** The connections looked at now: this app is in front again (`front`), or a call waits. */
    static void keepNow(boolean front) {
        synchronized (sKeep) {
            sKeepNow = true;
            // (That Windows ended a connection meanwhile is told in the first moments after it: looked at more often then.)
            if (front) sFrontAt = SystemClock.uptimeMillis();
            sKeep.notifyAll();
        }
    }
    private static void startKeeping() {
        synchronized (sKeep) {
            if (sKeeping) return;
            sKeeping = true;
        }
        Thread t = new Thread(() -> {
            for (;;) {
                final boolean busy = keep();
                synchronized (sKeep) {
                    try {
                        if (!sKeepNow && busy) sKeep.wait(SystemClock.uptimeMillis() - sFrontAt < 3000 ? 100 : 1000);
                        else if (!sKeepNow) sKeep.wait();
                    } catch (InterruptedException e) { /* (on) */ }
                    sKeepNow = false;
                }
            }
        }, "ipc-keep");
        t.setDaemon(true);
        t.start();
    }
    /* Whether there is one to look after. */
    private static boolean keep() {
        final boolean front = !AppRunner.pausedByHost();
        boolean any = false;
        for (Connection c : connected(false)) {
            final boolean waits = c.waits.get() > 0;
            if (c.request == null || !front && !waits) continue;
            any = true;
            final long now = SystemClock.uptimeMillis();
            final int state = Native.backgroundApp(c.peerPackage, c.request, 2);
            if (state <= 0) {
                if (front && c.hides != AppRunner.hides()) { c.hides = AppRunner.hides(); c.starts = 0; }
                if (c.starts > 0 && now < c.startNext) continue;
                if (front && c.starts >= START_TIMES) {
                    Log.w(TAG, "the process of " + c.peerPackage + " could not be started again, asked for " + c.starts + " times: its channel is given up, with "
                               + c.waits.get() + " calls that wait");
                    c.close();
                    continue;
                }
                if (c.starts == 0) Log.i(TAG, "what keeps the process of " + c.peerPackage + " running was ended by Windows: started again"
                                         + (waits ? ", " + c.waits.get() + " calls wait for it" : ""));
                Native.backgroundApp(c.peerPackage, c.request, 1);
                c.startedAt = now;
                c.startNext = now + Math.min(30000, 1000L << Math.min(c.starts, 5));
                c.starts++;
            } else if (state == 2) {
                // (One that lasts: its next end is a new one. One that Windows ends at once is started ever more rarely.)
                if (c.starts > 0 && now - c.startedAt > 10000) c.starts = 0;
                if (waits && now - c.waitsSince > 10000 && now - c.askedAt > 10000) {
                    c.askedAt = now;
                    Log.i(TAG, c.waits.get() + " calls to the process of " + c.peerPackage + " wait, none answered for " + (now - c.waitsSince) + " ms: it is asked again");
                    Native.backgroundApp(c.peerPackage, c.request, 1);
                }
            }
        }
        return any;
    }

    /*
     * On Android a broadcast sent to all, or to Google Play services' package, reaches the receivers of it in whichever process
     * they are. Their screens run in the app that starts them, and register receivers here for what their services say
     * (Broadcasts.packageOf); and an app may listen for what they tell everyone. So the app tells their process which of
     * their actions it has receivers for -- as it opens the channel, and as another is registered --, and that process sends it
     * those. (The system's own broadcasts each process makes for itself.)
     */
    private static boolean theirAction(String a) { return a != null && a.startsWith("com.google."); }
    private static final HashSet<String> sListened = new HashSet<>();
    /** A receiver was registered in this process: of an action of theirs their process does not know of yet. */
    static void listens(android.content.IntentFilter f) {
        ArrayList<String> more = null;
        for (int k = 0; k < f.countActions(); k++) {
            String a = f.getAction(k);
            if (!theirAction(a) || GooglePackages.GMS.equals(Native.packageName())) continue;
            synchronized (sListened) { if (!sListened.add(a)) continue; }
            if (more == null) more = new ArrayList<>();
            more.add(a);
        }
        // (told as the channel is opened where there is none yet: listen)
        if (more == null || !MicroG.remote()) return;
        final ArrayList<String> all = more;
        for (Connection c : connected(false)) if (GooglePackages.GMS.equals(c.peerPackage)) sender(c.peerPackage).execute(() -> tell(c, LISTENS, "what this app listens for", d -> d.writeStringList(all)));
    }
    /** Told of what this app is to the system now, which the word in the channel's file says (megler.Importance). */
    static void importanceChanged(Connection c) {
        sender(c.peerPackage).execute(() -> tell(c, IMPORTANCE, "how important this app is", d -> {}));
    }
    /** Whether this process has served a channel. */
    static boolean served() { synchronized (sServed) { return sWatching; } }
    private static void listen(Connection c) {
        if (!GooglePackages.GMS.equals(c.peerPackage)) return;
        ArrayList<String> all = Broadcasts.heard(Ipc::theirAction);
        if (!all.isEmpty()) tell(c, LISTENS, "what this app listens for", d -> d.writeStringList(all));
    }
    /* The client whose broadcast is being sent here. */
    private static final ThreadLocal<Host> sSends = new ThreadLocal<>();
    /** A broadcast this process sends to all, or to its own package: to the apps it serves that listen for it, too. */
    static void toListeners(Intent i) {
        if (!theirAction(i.getAction()) || i.getComponent() != null || (i.getPackage() != null && !i.getPackage().equals(Native.packageName()))) return;
        ArrayList<Host> to = new ArrayList<>(0);
        final Host from = sSends.get();
        synchronized (sServed) { for (Host h : sHosts) if (h != from && !h.conn.dead() && h.listens.contains(i.getAction())) to.add(h); }
        final Intent copy = to.isEmpty() ? null : new Intent(i);
        for (Host h : to) tell(h.conn, HEAR, i, d -> d.writeValue(copy));
    }

    /*
     * What the process of a package takes over a channel, in the file "<package>.host" beside the channels: the version of their
     * files' layout, and the level of the messages (LEVEL). It says so itself, at each of its starts (hostStarted): a package
     * that an older Megler made has said nothing, and its process would leave a channel unanswered. By it an app settles before
     * its first ask whether Google Play services are asked in their own process or run in the app's (MicroG.remote).
     */
    private static File hostFile(String pkg) { return new File(DIR, pkg + ".host"); }
    private static String hostSays() { return "channel " + Native.ipcVersion() + "\nlevel "; }

    /** At the start of a process whose package others ask over channels, Google Play services' own: said what it takes. */
    static void hostStarted() {
        String me = Native.packageName();
        if (!GooglePackages.GMS.equals(me)) return;
        sweep(me);
        if (hostLevel(me) == LEVEL) return;
        File f = hostFile(me), t = new File(DIR, me + "." + android.os.Process.myPid() + ".host");
        try {
            f.getParentFile().mkdirs();
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(t)) { out.write((hostSays() + LEVEL + "\n").getBytes("UTF-8")); }
            if (!t.renameTo(f)) throw new IOException("not renamed");
            Log.i(TAG, "this process takes channels of other apps', at level " + LEVEL + ": said in " + f);
        } catch (IOException e) {
            t.delete();
            Log.w(TAG, "that this process takes channels could not be said in " + f + ": " + e.getMessage());
        }
    }

    /* The channels to this process that nobody has any more, their files (1.8 MB each) taken away: a client's that ended at the
       same time as the process it spoke to, or before it came. (One that ends first is swept up by the other, mg_ipc.c.) */
    private static void sweep(String me) {
        String[] names = new File(DIR).list();
        int n = 0;
        if (names != null) for (String s : names) if (s.startsWith(me + "~") && s.endsWith(".chan") && Native.ipcSweep(DIR + "/" + s)) n++;
        if (n > 0) Log.i(TAG, n + " channels of processes that are gone taken away");
    }

    /** The level of the messages the process of `pkg` takes; 0 where it has not said so, or its channels are of another version. */
    static int hostLevel(String pkg) {
        byte[] b = new byte[64];
        int n = 0;
        try (java.io.FileInputStream in = new java.io.FileInputStream(hostFile(pkg))) {
            for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k;
            String says = new String(b, 0, n, "UTF-8"), start = hostSays();
            return says.startsWith(start) ? Integer.parseInt(says.substring(start.length()).trim()) : 0;
        } catch (IOException | NumberFormatException e) { return 0; }
    }

    /** What `pkg`'s process said is taken back, as it did not come when it was asked for: it is asked again later (askLater). */
    static void hostGone(String pkg) { hostFile(pkg).delete(); }

    /**
     * The process of `pkg` asked for a channel once, a while after this app's start: what it takes it says as it starts, and its
     * package, installed or updated just now, may not have run yet. This app has gone the other way by then; the ones that start
     * after it go to that process. At most once in an hour, whichever app asks.
     */
    static void askLater(String pkg) {
        final File asked = new File(DIR, pkg + ".asked");
        Thread t = new Thread(() -> {
            SystemClock.sleep(ASK_LATER_MS);
            long ago = System.currentTimeMillis() - asked.lastModified();
            if (hostLevel(pkg) > 0 || (ago >= 0 && ago < 3600000)) return;
            try {
                asked.getParentFile().mkdirs();
                new java.io.FileOutputStream(asked).close();
                asked.setLastModified(System.currentTimeMillis());
            } catch (IOException e) { /* (asked all the same) */ }
            Connection c = openNow(pkg, OPEN_MS);
            Log.i(TAG, "the process of " + pkg + " asked whether it takes channels: " + (c != null && hostLevel(pkg) > 0 ? "it does" : "it does not"));
            if (c != null) c.close();
        }, "ipc-ask");
        t.setDaemon(true);
        t.start();
    }
    private static final int ASK_LATER_MS = 30000;
    /** The same at once, waited for `ms` at the most: the level that process takes, 0 where it has not said so by then. */
    static int askNow(String pkg, long ms) {
        final long began = SystemClock.uptimeMillis();
        Thread t = new Thread(() -> {
            Connection c = openNow(pkg, OPEN_MS);
            if (c != null) c.close();
        }, "ipc-ask");
        t.setDaemon(true);
        t.start();
        // (It says so as it starts, before it answers.)
        while (hostLevel(pkg) == 0 && t.isAlive() && SystemClock.uptimeMillis() - began < ms) SystemClock.sleep(50);
        final int level = hostLevel(pkg);
        Log.i(TAG, "the process of " + pkg + " asked whether it takes channels, and waited for: " + (level > 0 ? "it does" : "nothing said") + " after "
            + (SystemClock.uptimeMillis() - began) + " ms");
        return level;
    }

    /* Whether what is asked of `pkg` is asked in this process after all: Google Play services, once their own process was not to
       be had (MicroG.hostHere). The asks that waited for it are made again here. */
    private static boolean hostedHere(String pkg) { return GooglePackages.GMS.equals(pkg) && !MicroG.remote() && !Native.flag("ipc-bind-" + pkg); }

    /*
     * How long a call waits for the other app's process: a thread of the app's as long as that process's cold start takes;
     * the main thread no longer than Android lets an app's main thread stand before it calls it not responding (5 s) -- on
     * Android Google Play services' process is there already, and an app's main thread never waits for its start. Past it the
     * call has no answer (a provider's null, no binder), said once.
     */
    private static final int MAIN_WAIT_MS = 5000;
    private static boolean sMainSaid;
    static Connection connectForCall(String pkg, String what) {
        boolean main = Looper.myLooper() == Looper.getMainLooper();
        Connection c = connect(pkg, main ? MAIN_WAIT_MS : OPEN_MS);
        if (c == null && main) {
            synchronized (sClients) { if (sMainSaid) return null; sMainSaid = true; }
            Log.w(TAG, what + " asked on the main thread before the process of " + pkg + " was there: not waited for longer than "
                  + MAIN_WAIT_MS + " ms (the process goes on starting)");
        }
        return c;
    }

    /**
     * The app's start (AppRunner, before its Application is made): where Google Play services run in a process of their own
     * (gms-process) and the app's manifest says it uses them (the meta-data com.google.android.gms.version, which their client
     * library brings), their process is asked for at once, on a thread of its own: it is there by the app's first ask of
     * them, which waited for its cold start before (Facebook: ten seconds on the HP Elite x3, 0.1.0.947).
     */
    public static void warmGms() {
        if (!MicroG.remote() || !Manifest.appMetaData.containsKey("com.google.android.gms.version")) return;
        Thread t = new Thread(() -> {
            long began = SystemClock.uptimeMillis();
            Connection c = connect(GooglePackages.GMS, OPEN_MS);
            Log.i(TAG, "Google Play services' process asked for at the app's start: " + (c != null ? "there in " + (SystemClock.uptimeMillis() - began) + " ms" : "not there"));
        }, "ipc-warm");
        t.setDaemon(true);
        t.start();
    }

    /** The live channels of this process: those it serves, or those it asks others over. */
    static java.util.List<Connection> connected(boolean served) {
        HashMap<String, Connection> all = served ? sServed : sClients;
        ArrayList<Connection> l = new ArrayList<>(0);
        synchronized (all) { for (Connection c : all.values()) if (!c.dead()) l.add(c); }
        return l;
    }

    /* A service bound over a channel: its connection, the root's number for it, and the binder it gave. */
    private static final class Remote {
        final boolean own;      /* bound by Google Play services' own code here (Speaker) */
        final Context from;
        final Intent intent;
        final ServiceConnection conn;
        final String pkg;
        volatile Connection channel;
        volatile int number;
        volatile ComponentName name;
        volatile boolean unbound;
        private Runnable told;   // run when the process it is bound in ends
        Remote(Context from, Intent intent, ServiceConnection conn, String pkg, boolean own) {
            this.from = from; this.intent = intent; this.conn = conn; this.pkg = pkg; this.own = own;
        }

        /* Bound over a channel, as the number the other side has it by; `ended` is run when that side's process ends. */
        synchronized void made(Connection c, int number, Runnable ended) {
            this.channel = c;
            this.number = number;
            told = ended;
            c.onDeath(ended);
        }
        /* Let go of there, once (one-way, after what was asked before it), and forgotten here: a channel lives as long as the
           app, and its bindings come and go. */
        synchronized void letGo() {
            Connection c = channel;
            int n = number;
            number = 0;
            if (c == null || n == 0) return;
            c.forget(told);
            if (c.dead()) return;
            Parcel data = Parcel.obtain();
            try {
                data.writeInt(n);
                c.root(false).transact(UNBIND, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) { /* (its process ended) */ }
            finally { data.recycle(); }
        }
    }
    private static final java.util.IdentityHashMap<ServiceConnection, Remote> sBound = new java.util.IdentityHashMap<>();

    /** bindService over a channel (routes), for the app or (own) for Google Play services' own code here: the binder comes to
     *  onServiceConnected on the main thread; false at once only for nothing to bind. */
    public static boolean bind(Context from, Intent intent, ServiceConnection conn, boolean own) {
        String pkg = packageOf(intent);
        if (pkg == null) return false;
        Remote r = new Remote(from, new Intent(intent), conn, pkg, own);
        synchronized (sBound) {
            if (sBound.containsKey(conn)) return true;
            sBound.put(conn, r);
        }
        Thread t = new Thread(() -> bindNow(r, 0), "ipc-bind " + pkg);
        t.setDaemon(true);
        t.start();
        return true;
    }

    private static final Handler sMain = new Handler(Looper.getMainLooper());

    private static void bindNow(Remote r, int again) {
        Connection c = connect(r.pkg, OPEN_MS);
        if (c == null && hostedHere(r.pkg)) { bindHere(r); return; }
        if (c == null) {
            Log.w(TAG, "no channel to " + r.pkg + " for " + r.intent + ": not bound");
            retry(r, again);
            return;
        }
        if (r.unbound) return;   // (let go of while that process started)
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeValue(r.intent);
            c.root(r.own).transact(BIND, data, reply, 0);
            reply.readException();
            int number = reply.readInt();
            String name = reply.readString();
            IBinder binder = reply.readStrongBinder();
            if (number == 0) {
                Log.w(TAG, "the process of " + r.pkg + " binds nothing for " + r.intent);
                synchronized (sBound) { if (sBound.get(r.conn) == r) sBound.remove(r.conn); }
                return;
            }
            r.name = name != null ? ComponentName.unflattenFromString(name) : new ComponentName(r.pkg, "");
            Log.i(TAG, "bound " + r.name.flattenToShortString() + " of the process of " + r.pkg + " over its channel: " + binder);
            final long since = SystemClock.uptimeMillis();
            r.made(c, number, () -> lost(r, SystemClock.uptimeMillis() - since >= LIVED_MS ? 0 : again));
            if (r.unbound) { r.letGo(); return; }   // (let go of while it was made: unbind had nothing to tell the other side)
            sMain.post(() -> {
                if (r.unbound) return;
                if (binder == null) r.conn.onNullBinding(r.name); else r.conn.onServiceConnected(r.name, binder);
            });
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "binding " + r.intent + " in the process of " + r.pkg + " failed", e);
            retry(r, again);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /* A binding that waited for the other process, made in this one (hostedHere): the client hears of it as of any here. */
    private static void bindHere(Remote r) {
        if (!r.unbound && !MicroG.bind(r.from, r.intent, r.conn)) Log.w(TAG, "nothing here binds " + r.intent);
        synchronized (sBound) { if (sBound.get(r.conn) == r) sBound.remove(r.conn); }
        // (let go of while it was made: unbind found the one that waited)
        if (r.unbound) MicroG.unbind(r.conn);
    }

    /* The process of a bound service ended: the client told, and bound again (Android binds a service of BIND_AUTO_CREATE again
       once its process is started again), a little later each time; one that was there a minute counts as the first time, as
       Android starts counting a service's restarts again: Windows may end that process as often as it likes. */
    private static final int LIVED_MS = 60000;
    private static void lost(Remote r, int again) {
        if (r.unbound) return;
        ComponentName name = r.name;
        sMain.post(() -> { if (!r.unbound) r.conn.onServiceDisconnected(name); });
        retry(r, again);
    }

    private static void retry(Remote r, int again) {
        if (r.unbound) return;
        if (again >= 5) {
            Log.w(TAG, r.intent + " is not bound in the process of " + r.pkg + " again: it has not stayed");
            synchronized (sBound) { if (sBound.get(r.conn) == r) sBound.remove(r.conn); }
            return;
        }
        sMain.postDelayed(() -> {
            if (r.unbound) return;
            Thread t = new Thread(() -> bindNow(r, again + 1), "ipc-bind " + r.pkg);
            t.setDaemon(true);
            t.start();
        }, 1000L << again);
    }

    /** unbindService of a binding made over a channel; false where it is not one. */
    public static boolean unbind(ServiceConnection conn) {
        Remote r;
        synchronized (sBound) { r = sBound.remove(conn); }
        if (r == null) return false;
        r.unbound = true;
        r.letGo();
        return true;
    }

    /* One thread for each process asked: what goes there gets there in the order it was asked in, as on Android -- a service
       started and stopped, one started twice --, also while that process starts. */
    private static final HashMap<String, java.util.concurrent.Executor> sSenders = new HashMap<>();
    private static java.util.concurrent.Executor sender(String pkg) {
        synchronized (sSenders) {
            java.util.concurrent.Executor e = sSenders.get(pkg);
            if (e == null) sSenders.put(pkg, e = Connection.inOrder("ipc-send " + pkg));
            return e;
        }
    }

    /*
     * The client's other asks of the other app's process, through its root: a service started or stopped, a broadcast sent
     * there (each one-way, on that process's sender: Android's are not waited for either), a binding made at once (bindNow), and
     * that process's providers (RemoteProvider).
     */
    private static void oneWay(String pkg, int code, Intent intent) {
        final Intent copy = new Intent(intent);   // (as it is now: the caller may go on with his)
        oneWay(pkg, code, copy, data -> data.writeValue(copy), () -> {
            if (code == START) MicroG.start(ContextImpl.app(), copy);
            else if (code == STOP) MicroG.stop(copy);
            else MicroG.sendAsSystem(copy);
        });
    }
    private interface Says { void in(Parcel data); }
    /* `here`: what is done instead where Google Play services run in this app's process after all. */
    private static void oneWay(String pkg, int code, Object what, Says says, Runnable here) {
        sender(pkg).execute(() -> {
            Connection c = connect(pkg, OPEN_MS);
            if (c == null && hostedHere(pkg)) { here.run(); return; }
            if (c == null) { Log.w(TAG, "no channel to " + pkg + ": " + what + " is not sent"); return; }
            tell(c, code, what, says);
        });
    }
    private static void tell(Connection c, int code, Object what, Says says) {
        Parcel data = Parcel.obtain();
        try {
            says.in(data);
            c.root(false).transact(code, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.w(TAG, "the process of " + c.peerPackage + " ended before " + what + " reached it");
        } finally { data.recycle(); }
    }

    /**
     * The accounts changed (megler.Accounts): the apps this process serves are told, and Google Play services where they run in a
     * process of their own -- but the one at the end of `from`, which said so. True where they do: that process tells them.
     */
    static boolean accountsChanged(java.util.List<android.accounts.Account> came, java.util.List<android.accounts.Account> gone, Connection from) {
        final Says says = data -> { data.writeStringList(words(came)); data.writeStringList(words(gone)); };
        for (Connection c : connected(true)) if (c != from) tell(c, ACCOUNTS, "that the accounts changed", says);
        if (!MicroG.remote()) return false;
        if (from == null || !GooglePackages.GMS.equals(from.peerPackage))
            oneWay(GooglePackages.GMS, ACCOUNTS, "that the accounts changed", says, () -> Accounts.tellServices(gone));
        return true;
    }
    private static ArrayList<String> words(java.util.List<android.accounts.Account> all) {
        ArrayList<String> l = new ArrayList<>();
        for (android.accounts.Account a : all) { l.add(a.name); l.add(a.type); }
        return l;
    }
    private static ArrayList<android.accounts.Account> accounts(java.util.List<String> words) {
        ArrayList<android.accounts.Account> l = new ArrayList<>();
        for (int i = 0; words != null && i + 1 < words.size(); i += 2) l.add(new android.accounts.Account(words.get(i), words.get(i + 1)));
        return l;
    }
    private static void accountsThere(Parcel data, Connection from) {
        final ArrayList<android.accounts.Account> came = accounts(data.createStringArrayList()), gone = accounts(data.createStringArrayList());
        Accounts.changedThere(came, gone, from);
    }
    /** startService of a service of the other app's process. */
    public static void start(String pkg, Intent intent) { oneWay(pkg, START, intent); }
    /** stopService there. */
    public static void stop(String pkg, Intent intent) { oneWay(pkg, STOP, intent); }
    /** A broadcast to the other app's receivers. */
    public static void broadcast(String pkg, Intent intent) { oneWay(pkg, BROADCAST, intent); }

    /* The binders of the services the system has bound there (bindNow), by what it bound them for: kept, as it keeps them, while
       their process is there. */
    private static final HashMap<Intent.FilterComparison, IBinder> sSystemBound = new HashMap<>();

    /** A service of Google Play services' bound at once, as the system binds one (Geocoder's provider): its binder, or null; the
     *  same again after. (The system has every right there, as they themselves have: called as they call.) */
    public static IBinder bindNow(String pkg, Intent intent, long timeoutMs) {
        final Intent.FilterComparison key = new Intent.FilterComparison(new Intent(intent));
        synchronized (sSystemBound) {
            IBinder had = sSystemBound.get(key);
            if (had != null && had.isBinderAlive()) return had;
        }
        Connection c = Looper.myLooper() == Looper.getMainLooper() ? connectForCall(pkg, "a binding of " + intent) : connect(pkg, (int) Math.min(timeoutMs, OPEN_MS));
        if (c == null) return null;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeValue(intent);
            c.root(true).transact(BIND, data, reply, 0);
            reply.readException();
            int number = reply.readInt();
            reply.readString();
            IBinder b = reply.readStrongBinder();
            if (number == 0 || b == null) return null;
            synchronized (sSystemBound) { sSystemBound.put(key, b); }
            return b;
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "binding " + intent + " in the process of " + pkg + " at once failed", e);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static final HashMap<String, RemoteProvider> sProviders = new HashMap<>(), sOwnProviders = new HashMap<>();
    /** A provider of the other app's process, by its authority: its calls go there (one object for each authority), as the app's
     *  or (own) as Google Play services' own code's. */
    public static android.content.ContentProvider provider(String pkg, String authority, boolean own) {
        synchronized (sProviders) {
            HashMap<String, RemoteProvider> all = own ? sOwnProviders : sProviders;
            RemoteProvider p = all.get(authority);
            if (p == null) all.put(authority, p = new RemoteProvider(pkg, authority, own));
            return p;
        }
    }

    /**
     * A provider of another app's process: each call a transaction of its root, as the caller's. A query's rows come whole,
     * each value by its type (Flat), into a MatrixCursor; a call's Bundle and an insert's values go as Parcelables do. Where that
     * process is not to be had and its app runs here (hostedHere), a call goes to the provider here.
     */
    static final class RemoteProvider extends android.content.ContentProvider {
        private final String pkg, authority;
        private final boolean own;
        RemoteProvider(String pkg, String authority, boolean own) { this.pkg = pkg; this.authority = authority; this.own = own; }
        @Override public boolean onCreate() { return true; }

        /* A call that only reads, in which their process ended, is made once more, as Android's ContentResolver makes it of the
           provider's next process; one that writes is not known to have come to nothing. */
        private Parcel ask(int code, android.net.Uri u, Object... values) {
            boolean[] ended = new boolean[1];
            Parcel r = askOnce(code, u, values, ended);
            return ended[0] && (code == P_QUERY || code == P_TYPE || code == P_OPEN || code == P_OPEN_TYPED || code == P_STREAM_TYPES) ? askOnce(code, u, values, ended) : r;
        }
        private Parcel askOnce(int code, android.net.Uri u, Object[] values, boolean[] ended) {
            Connection c = connectForCall(pkg, "the provider " + authority);
            if (c == null) { Log.w(TAG, "no channel to " + pkg + " for its provider " + authority); return null; }
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeString(authority);
                data.writeString(u == null ? null : u.toString());
                for (Object v : values) data.writeValue(v);
                c.root(own).transact(code, data, reply, 0);
                reply.readException();   // (what the provider threw is the caller's, as on Android)
                return reply;
            } catch (RemoteException e) {
                ended[0] = c.dead();
                Log.w(TAG, "the process of " + pkg + " ended in a call of its provider " + authority, e);
                reply.recycle();
                return null;
            } finally {
                data.recycle();
            }
        }
        /* The provider that runs here instead, for a call that got no answer; null where there is none. */
        private android.content.ContentProvider here(Parcel answer) { return answer == null && hostedHere(pkg) ? MicroG.provider(authority, null) : null; }
        /* A file of the provider's (IpcFd: a descriptor of this process's own), or what it says there is none for. */
        private android.content.res.AssetFileDescriptor file(Parcel r, android.net.Uri u) throws java.io.FileNotFoundException {
            if (r == null) throw new java.io.FileNotFoundException("no answer of the provider of " + u);
            try {
                String none = r.readString();
                if (none != null) throw new java.io.FileNotFoundException(none);
                return (android.content.res.AssetFileDescriptor) r.readValue(null);
            } finally { r.recycle(); }
        }
        @Override public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri u, String mode) throws java.io.FileNotFoundException {
            Parcel r = ask(P_OPEN, u, mode);
            android.content.ContentProvider h = here(r);
            return h != null ? h.openAssetFile(u, mode) : file(r, u);
        }
        @Override public android.os.ParcelFileDescriptor openFile(android.net.Uri u, String mode) throws java.io.FileNotFoundException {
            Parcel r = ask(P_OPEN, u, mode);
            android.content.ContentProvider h = here(r);
            if (h != null) return h.openFile(u, mode);
            android.content.res.AssetFileDescriptor a = file(r, u);
            return a == null ? null : a.getParcelFileDescriptor();
        }
        @Override public android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri u, String type, Bundle options) throws java.io.FileNotFoundException {
            Parcel r = ask(P_OPEN_TYPED, u, type, options);
            android.content.ContentProvider h = here(r);
            return h != null ? h.openTypedAssetFile(u, type, options) : file(r, u);
        }
        @Override public String[] getStreamTypes(android.net.Uri u, String type) {
            Parcel r = ask(P_STREAM_TYPES, u, type);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? null : h.getStreamTypes(u, type); }
            try { return (String[]) r.readValue(null); } finally { r.recycle(); }
        }
        @Override public android.database.Cursor query(android.net.Uri u, String[] projection, String selection, String[] args, String sort) {
            Parcel r = ask(P_QUERY, u, projection, selection, args, sort);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? null : h.query(u, projection, selection, args, sort); }
            try {
                if (r.readInt() == 0) return null;
                String[] columns = r.createStringArray();
                int rows = r.readInt();
                android.database.MatrixCursor m = new android.database.MatrixCursor(columns, rows);
                for (int k = 0; k < rows; k++) {
                    Object[] row = new Object[columns.length];
                    for (int j = 0; j < columns.length; j++) row[j] = r.readValue(own ? null : reader(false));
                    m.addRow(row);
                }
                Bundle extras = r.readBundle(own ? null : reader(false));
                if (extras != null) m.setExtras(extras);
                return m;
            } finally { r.recycle(); }
        }
        @Override public android.database.Cursor query(android.net.Uri u, String[] projection, Bundle args, android.os.CancellationSignal cancel) {
            if (args == null) return query(u, projection, null, null, null);
            return query(u, projection, args.getString("android:query-arg-sql-selection"), args.getStringArray("android:query-arg-sql-selection-args"),
                         args.getString("android:query-arg-sql-sort-order"));
        }
        @Override public String getType(android.net.Uri u) {
            Parcel r = ask(P_TYPE, u);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? null : h.getType(u); }
            try { return r.readString(); } finally { r.recycle(); }
        }
        @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) {
            Parcel r = ask(P_INSERT, u, valuesOf(v));
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? null : h.insert(u, v); }
            try { String s = r.readString(); return s == null ? null : android.net.Uri.parse(s); } finally { r.recycle(); }
        }
        @Override public int update(android.net.Uri u, android.content.ContentValues v, String selection, String[] args) {
            Parcel r = ask(P_UPDATE, u, valuesOf(v), selection, args);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? 0 : h.update(u, v, selection, args); }
            try { return r.readInt(); } finally { r.recycle(); }
        }
        @Override public int delete(android.net.Uri u, String selection, String[] args) {
            Parcel r = ask(P_DELETE, u, selection, args);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? 0 : h.delete(u, selection, args); }
            try { return r.readInt(); } finally { r.recycle(); }
        }
        @Override public Bundle call(String method, String arg, Bundle extras) {
            Parcel r = ask(P_CALL, null, method, arg, extras);
            if (r == null) { android.content.ContentProvider h = here(r); return h == null ? null : h.call(method, arg, extras); }
            try { return r.readBundle(own ? null : reader(false)); } finally { r.recycle(); }
        }
        @Override public Bundle call(String authority, String method, String arg, Bundle extras) { return call(method, arg, extras); }
    }

    /* ContentValues across, as a map of its keys and values (Megler's ContentValues keeps itself in a parcel's table, this
       process's object), and back. */
    static java.util.HashMap<String, Object> valuesOf(android.content.ContentValues v) {
        if (v == null) return null;
        java.util.HashMap<String, Object> m = new java.util.HashMap<>();
        for (String k : v.keySet()) m.put(k, v.get(k));
        return m;
    }
    @SuppressWarnings("unchecked")
    static android.content.ContentValues contentValues(Object o) {
        if (!(o instanceof java.util.Map)) return null;
        android.content.ContentValues v = new android.content.ContentValues();
        for (java.util.Map.Entry<Object, Object> e : ((java.util.Map<Object, Object>) o).entrySet()) {
            String k = String.valueOf(e.getKey());
            Object x = e.getValue();
            if (x == null) v.putNull(k);
            else if (x instanceof String) v.put(k, (String) x);
            else if (x instanceof Integer) v.put(k, (Integer) x);
            else if (x instanceof Long) v.put(k, (Long) x);
            else if (x instanceof Double) v.put(k, (Double) x);
            else if (x instanceof Float) v.put(k, (Float) x);
            else if (x instanceof Boolean) v.put(k, (Boolean) x);
            else if (x instanceof Short) v.put(k, (Short) x);
            else if (x instanceof Byte) v.put(k, (Byte) x);
            else if (x instanceof byte[]) v.put(k, (byte[]) x);
            else v.put(k, x.toString());
        }
        return v;
    }

    /** The client's root: what the other app's process sends this app -- a broadcast for it (deliverToClient). */
    private static final class ClientRoot extends Binder {
        private final Connection conn;
        ClientRoot(Connection conn) { this.conn = conn; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == CHANGED) { changedThere(data); return true; }
            if (code == ACCOUNTS) { accountsThere(data, conn); return true; }
            if (code == HEAR) {
                Intent i = (Intent) data.readValue(null);
                if (i != null) sMain.post(() -> Broadcasts.heardThere(i));
                return true;
            }
            if (code != DELIVER) return super.onTransact(code, data, reply, flags);
            Intent i = (Intent) data.readValue(null);
            if (i == null) return true;
            Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
            sMain.post(() -> app.sendBroadcast(i));
            Log.i(TAG, "a broadcast from the process of " + conn.peerPackage + " for this app: " + i);
            return true;
        }
    }

    /**
     * A broadcast this process sends for another app whose process has a channel to it (its client, Google Play services'
     * FCM message for an app): sent there through the client's root, and true; false where there is no such client.
     */
    public static boolean deliverToClient(Intent i) {
        synchronized (sServed) { if (sServed.isEmpty()) return false; }
        String pkg = packageOf(i);
        if (pkg == null || pkg.equals(Native.packageName())) return false;
        Connection c = null;
        synchronized (sServed) {
            for (Connection s : sServed.values()) if (!s.dead() && pkg.equals(s.peerPackage)) c = s;
        }
        if (c == null) return false;
        // (One-way, and in the order they were sent: the channel's own queue, Connection.post.)
        Parcel data = Parcel.obtain();
        try {
            data.writeValue(i);
            c.root(false).transact(DELIVER, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.w(TAG, "the process of " + pkg + " did not hear a broadcast for it (" + e.getMessage() + "): " + i);
        } finally { data.recycle(); }
        return true;
    }

    /**
     * A change of a provider's rows told in this process (ContentResolver.notifyChange), told in the other as well, whose
     * observers Android's system would tell: Google Play services' own rows to the apps that watch them -- the flags of their
     * client library (com.google.android.gms.phenotype) -- and what an app says of theirs to them.
     */
    public static void changed(java.util.Collection<android.net.Uri> uris, int flags) {
        if (sTelling.get() != null) return;   // (it came from there)
        ArrayList<Connection> to = new ArrayList<>(0);
        synchronized (sServed) { for (Connection c : sServed.values()) if (!c.dead()) to.add(c); }
        synchronized (sClients) { for (Connection c : sClients.values()) if (!c.dead()) to.add(c); }
        if (to.isEmpty()) return;
        ArrayList<String> theirs = new ArrayList<>();
        for (android.net.Uri u : uris) if (u.getAuthority() != null && u.getAuthority().startsWith("com.google.android.")) theirs.add(u.toString());
        if (theirs.isEmpty()) return;
        for (Connection c : to) {
            Parcel data = Parcel.obtain();
            try {
                data.writeStringList(theirs);
                data.writeInt(flags);
                c.root(false).transact(CHANGED, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) { /* (its process ended, or has more to hear than it can take) */ }
            finally { data.recycle(); }
        }
    }
    private static final ThreadLocal<Boolean> sTelling = new ThreadLocal<>();
    private static void changedThere(Parcel data) {
        ArrayList<android.net.Uri> uris = new ArrayList<>();
        for (String u : data.createStringArrayList()) uris.add(android.net.Uri.parse(u));
        tellHere(uris, data.readInt());
    }
    /** What another process changed told to the observers of this one alone. */
    static void tellHere(java.util.Collection<android.net.Uri> uris, int flags) {
        sTelling.set(Boolean.TRUE);
        try { ContextImpl.app().getContentResolver().notifyChange(uris, null, flags); } finally { sTelling.remove(); }
    }

    // ------------------------------------------------------------------------------------------------ the server

    /* The channels this process serves, by their file's name. */
    private static final HashMap<String, Connection> sServed = new HashMap<>();
    private static final ArrayList<Host> sHosts = new ArrayList<>();
    /* Files the scan could not take up, by when it first tried: one is tried again for 15 s (a client may not have made it
       whole yet when the scan finds it), then left. */
    private static final HashMap<String, Long> sTried = new HashMap<>();

    /** A request this process was started for, or is handed while it runs (AppRunner): a channel to take up. */
    public static boolean requested(String request) {
        if (request == null || !request.startsWith(MARKER)) return false;
        final String name = request.substring(MARKER.length());
        Thread t = new Thread(() -> accept(name), "ipc-accept");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** The channel of that file taken up: attached to, and its client's calls served. False where it is not a live client's. */
    public static boolean accept(String name) {
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || !name.endsWith(".chan")) return false;
        int tilde = name.indexOf('~');
        String me = Native.packageName();
        if (tilde <= 0 || !name.substring(0, tilde).equals(me)) return false;
        synchronized (sServed) {
            Connection c = sServed.get(name);
            if (c != null && !c.dead()) return true;
        }
        long ch = Native.ipcAttach(DIR + "/" + name, android.os.Process.myUid(), LEVEL);
        if (ch == 0) return false;
        // (the client's package is the name's part after "~" but for its last three: pid, number and "chan")
        String[] parts = name.substring(tilde + 1).split("\\.");
        String client = parts.length > 3 ? String.join(".", java.util.Arrays.copyOf(parts, parts.length - 3)) : name.substring(tilde + 1);
        Connection c = new Connection(ch, true, client);
        Host host = new Host(c);
        c.setRoot(host);
        synchronized (sServed) { sServed.put(name, c); sHosts.add(host); }
        c.onDeath(() -> {
            host.clientEnded();
            synchronized (sServed) { if (sServed.get(name) == c) sServed.remove(name); sHosts.remove(host); }
            Importance.changed();
        });
        Log.i(TAG, "the channel of " + client + " (pid " + c.peerPid + ", uid " + c.peerUid + ") taken up: " + name + "; memory "
              + (Native.memoryInUse() >> 20) + " MB of " + (Native.memoryLimit() >> 20));
        watchServed();
        c.start();
        Importance.changed();
        new Thread(Accounts::serving, "ipc-accounts").start();
        return true;
    }

    /*
     * While this process serves channels, once a minute: which, and its memory against the limit the shell has (Windows'
     * for a package out of sight was 70 MB on the HP): whether Windows lets a process serving Google Play services live
     * out of sight, and how big it is there, is for a phone's log to say (with the shell's own lines: the limit changed,
     * the use counted over it, suspended, the task canceled).
     */
    private static boolean sWatching;
    private static void watchServed() {
        synchronized (sServed) {
            if (sWatching) return;
            sWatching = true;
        }
        Thread t = new Thread(() -> {
            long began = SystemClock.uptimeMillis();
            for (;;) {
                SystemClock.sleep(60000);
                StringBuilder who = new StringBuilder();
                int n = 0;
                synchronized (sServed) {
                    for (Connection c : sServed.values()) if (!c.dead()) { who.append(n++ > 0 ? ", " : "").append(c.peerPackage); }
                }
                Log.i(TAG, "serving " + n + " channel(s)" + (n > 0 ? " (" + who + ")" : "") + " " + (SystemClock.uptimeMillis() - began) / 60000
                      + " min after the first; memory " + (Native.memoryInUse() >> 20) + " MB of " + (Native.memoryLimit() >> 20));
            }
        }, "ipc-served");
        t.setDaemon(true);
        t.start();
    }

    /** The flag ipc-host-scan: this process looks for channels made for it (the tests' two processes, which no shell starts). */
    public static void scanIfAsked() {
        if (!Native.flag("ipc-host-scan")) return;
        Thread t = new Thread(() -> {
            String prefix = Native.packageName() + "~";
            for (;;) {
                String[] names = new File(DIR).list();
                // (a name whose file has gone is a new client's when it comes again)
                if (names != null) synchronized (sServed) { sTried.keySet().retainAll(java.util.Arrays.asList(names)); }
                if (names != null) for (String n : names) {
                    if (!n.startsWith(prefix) || !n.endsWith(".chan")) continue;
                    long now = SystemClock.uptimeMillis();
                    synchronized (sServed) {
                        Long first = sTried.get(n);
                        if (sServed.containsKey(n) || (first != null && now - first > 15000)) continue;
                    }
                    if (!accept(n)) synchronized (sServed) { if (!sTried.containsKey(n)) sTried.put(n, now); }
                }
                SystemClock.sleep(200);
            }
        }, "ipc-scan");
        t.setDaemon(true);
        t.start();
        Log.i(TAG, "looking for channels made for " + Native.packageName() + " (the flag ipc-host-scan)");
    }

    /** The server's root: binds what its client asks for in this process, as the client's request. */
    private static final class Host extends Binder {
        private final Connection conn;
        private final HashMap<Integer, ServiceConnection> bound = new HashMap<>();
        /* The actions the client has receivers of (LISTENS); under sServed's lock. */
        final HashSet<String> listens = new HashSet<>();
        private int next = 1;
        Host(Connection conn) { this.conn = conn; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
            case BIND: {
                // (its service is made once the Application is: the 20 s for its binding count from there)
                AppRunner.awaitCreated(30000);
                Intent intent = (Intent) data.readValue(null);
                final Object done = new Object();
                final IBinder[] got = new IBinder[1];
                final ComponentName[] name = new ComponentName[1];
                final boolean[] came = new boolean[1];
                ServiceConnection sc = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName n, IBinder b) {
                        synchronized (done) { got[0] = b; name[0] = n; came[0] = true; done.notifyAll(); }
                    }
                    @Override public void onServiceDisconnected(ComponentName n) {}
                    @Override public void onNullBinding(ComponentName n) {
                        synchronized (done) { name[0] = n; came[0] = true; done.notifyAll(); }
                    }
                };
                boolean asked = intent != null && ContextImpl.app().bindService(intent, sc, Context.BIND_AUTO_CREATE);
                long until = SystemClock.uptimeMillis() + 20000;
                synchronized (done) {
                    while (asked && !came[0] && SystemClock.uptimeMillis() < until) {
                        try { done.wait(until - SystemClock.uptimeMillis()); } catch (InterruptedException e) { break; }
                    }
                }
                int number = 0;
                if (asked && came[0]) {
                    synchronized (bound) { number = next++; bound.put(number, sc); }
                } else if (asked) {
                    ContextImpl.app().unbindService(sc);
                }
                Log.i(TAG, conn.peerPackage + " binds " + intent + (number != 0 ? ": " + name[0] : ": nothing"));
                reply.writeNoException();
                reply.writeInt(number);
                reply.writeString(name[0] != null ? name[0].flattenToString() : null);
                reply.writeStrongBinder(got[0]);
                return true;
            }
            case START: case STOP: case BROADCAST: {
                Intent intent = (Intent) data.readValue(null);
                if (intent == null) return true;
                Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
                Log.i(TAG, conn.peerPackage + (code == START ? " starts " : code == STOP ? " stops " : " sends ") + intent);
                sMain.post(() -> {
                    if (code == START) app.startService(intent);
                    else if (code == STOP) app.stopService(intent);
                    else {
                        // (its own receivers have heard it there: toListeners)
                        sSends.set(this);
                        try { app.sendBroadcast(intent); } finally { sSends.remove(); }
                    }
                });
                return true;
            }
            case P_QUERY: case P_INSERT: case P_UPDATE: case P_DELETE: case P_TYPE: case P_CALL:
            case P_OPEN: case P_OPEN_TYPED: case P_STREAM_TYPES:
                provide(code, data, reply);
                return true;
            case CHANGED: changedThere(data); return true;
            case ACCOUNTS: accountsThere(data, conn); return true;
            case IMPORTANCE: Importance.changed(); return true;
            case LISTENS: {
                ArrayList<String> more = data.createStringArrayList();
                synchronized (sServed) { if (more != null) listens.addAll(more); }
                return true;
            }
            case INTRODUCE:
                Peers.introduced(conn, (android.content.pm.PackageInfo) data.readValue(null), data.readString());
                reply.writeNoException();
                return true;
            case PERMISSIONS:
                Peers.permissions(conn, data.createStringArrayList());
                reply.writeNoException();
                return true;
            case UNBIND: {
                ServiceConnection sc;
                synchronized (bound) { sc = bound.remove(data.readInt()); }
                if (sc != null) sMain.post(() -> ContextImpl.app().unbindService(sc));
                return true;
            }
            default:
                return super.onTransact(code, data, reply, flags);
            }
        }

        /* A call of the client's to a provider of this process's, its answer in `reply` (RemoteProvider). */
        private void provide(int code, Parcel data, Parcel reply) {
            // (a call that came before this process's Application was made -- the channel is taken up first -- waits for it,
            // as one waits on Android for the provider's process to start and publish it)
            if (!AppRunner.awaitCreated(30000)) Log.w(TAG, "a provider call of " + conn.peerPackage + "'s before this app's Application was made, 30 s on");
            ClassLoader l = ContextImpl.app().getClassLoader();
            String authority = data.readString(), uri = data.readString();
            android.net.Uri u = uri == null ? android.net.Uri.parse("content://" + authority) : android.net.Uri.parse(uri);
            android.content.ContentResolver r = ContextImpl.app().getContentResolver();
            reply.writeNoException();
            switch (code) {
            case P_QUERY: {
                String[] projection = (String[]) data.readValue(l);
                String selection = (String) data.readValue(l);
                String[] args = (String[]) data.readValue(l);
                String sort = (String) data.readValue(l);
                android.database.Cursor c = r.query(u, projection, selection, args, sort);
                if (c == null) { reply.writeInt(0); return; }
                try {
                    reply.writeInt(1);
                    String[] columns = c.getColumnNames();
                    reply.writeStringArray(columns);
                    reply.writeInt(c.getCount());
                    c.moveToPosition(-1);
                    while (c.moveToNext())
                        for (int j = 0; j < columns.length; j++) {
                            switch (c.getType(j)) {
                            case android.database.Cursor.FIELD_TYPE_NULL: reply.writeValue(null); break;
                            case android.database.Cursor.FIELD_TYPE_INTEGER: reply.writeValue(c.getLong(j)); break;
                            case android.database.Cursor.FIELD_TYPE_FLOAT: reply.writeValue(c.getDouble(j)); break;
                            case android.database.Cursor.FIELD_TYPE_BLOB: reply.writeValue(c.getBlob(j)); break;
                            default: reply.writeValue(c.getString(j));
                            }
                        }
                    reply.writeBundle(c.getExtras());
                } finally { c.close(); }
                return;
            }
            case P_TYPE: reply.writeString(r.getType(u)); return;
            case P_INSERT: {
                android.net.Uri made = r.insert(u, contentValues(data.readValue(l)));
                reply.writeString(made == null ? null : made.toString());
                return;
            }
            case P_UPDATE:
                reply.writeInt(r.update(u, contentValues(data.readValue(l)), (String) data.readValue(l), (String[]) data.readValue(l)));
                return;
            case P_DELETE:
                reply.writeInt(r.delete(u, (String) data.readValue(l), (String[]) data.readValue(l)));
                return;
            case P_CALL: {
                String method = (String) data.readValue(l), arg = (String) data.readValue(l);
                Bundle extras = (Bundle) data.readValue(l);
                reply.writeBundle(r.call(u, method, arg, extras));
                return;
            }
            case P_OPEN: case P_OPEN_TYPED: {
                String what = (String) data.readValue(l);
                android.content.res.AssetFileDescriptor file;
                try {
                    file = code == P_OPEN ? r.openAssetFileDescriptor(u, what) : r.openTypedAssetFileDescriptor(u, what, (Bundle) data.readValue(l));
                } catch (java.io.FileNotFoundException e) {
                    reply.writeString(e.getMessage() != null ? e.getMessage() : "no file for " + u);
                    return;
                }
                reply.writeString(null);
                reply.writeValue(file);
                if (file != null) reply.meglerCloses(file.getParcelFileDescriptor());   // (once the answer, with the client's own, is written)
                return;
            }
            case P_STREAM_TYPES: reply.writeValue(r.getStreamTypes(u, (String) data.readValue(l))); return;
            }
        }

        /* The client's process ended: what it bound here is unbound, as Android does when a client process dies. */
        void clientEnded() {
            ArrayList<ServiceConnection> all;
            synchronized (bound) { all = new ArrayList<>(bound.values()); bound.clear(); }
            for (ServiceConnection sc : all) sMain.post(() -> ContextImpl.app().unbindService(sc));
            if (!all.isEmpty()) Log.i(TAG, conn.peerPackage + " ended: " + all.size() + " of its bindings here undone");
        }
    }
}
