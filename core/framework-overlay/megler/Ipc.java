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
// order. The callee sees the caller's uid (Binder.getCallingUid). A proxy the caller lets go of is said to the side that
// made the binder, which lets go of it once every proxy of it is gone.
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
import java.util.IdentityHashMap;

public final class Ipc {
    private Ipc() {}
    static final String TAG = "MeglerIpc";
    /** The folder of the channels' files: beside the services' shared state, which every app's process mounts. */
    public static final String DIR = MicroG.SHARED + "/ipc";
    /** The request a server is started out of sight for (AppRunner): this word and the channel file's name. */
    public static final String MARKER = "megler.Ipc:";

    /* A message's first byte. */
    private static final byte CALL = 1, REPLY = 2, ONEWAY = 3, ACK = 4, RELEASE = 5;
    /* A reply's status. */
    private static final int OK = 0, NOT_HANDLED = 1, NO_TARGET = 2;
    /* The root's handle, and its transactions. */
    static final int ROOT = 0;
    private static final int BIND = 1, UNBIND = 2;
    /* The client's calls: the first 8 slots (mg_ipc.h's MG_IPC_UP), served by the server; the server's: the next 4. */
    private static final int UP = 8, SLOTS = 12;

    // ------------------------------------------------------------------------------------------------ a channel's side

    /** One side of a channel: its exported binders, its proxies of the other side's, the threads that serve its slots. */
    public static final class Connection implements Flat.Live {
        final long ch;
        final boolean server;
        final String peerPackage;
        final int peerUid, peerPid;
        private volatile boolean dead;
        private final Object lock = new Object();
        private final HashMap<Integer, Export> exports = new HashMap<>();
        private final IdentityHashMap<IBinder, Export> exported = new IdentityHashMap<>();
        private int nextId = 1;
        private final HashMap<Integer, ProxyRef> proxies = new HashMap<>();
        private final ArrayList<Runnable> onDeath = new ArrayList<>();
        /* One-way calls, run in the order they came. */
        private final java.util.concurrent.ExecutorService oneway;

        private Connection(long ch, boolean server, String peerPackage) {
            this.ch = ch;
            this.server = server;
            this.peerPackage = peerPackage;
            this.peerUid = Native.ipcPeer(ch, 1);
            this.peerPid = Native.ipcPeer(ch, 0);
            this.oneway = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "ipc-oneway " + peerPackage);
                t.setDaemon(true);
                return t;
            });
        }

        /* The threads that serve the other side's calls (the server: the client's 8 slots; the client: the server's 4), and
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

        /** The proxy of the other side's root: what a client asks of the server. */
        IBinder root() { return proxy(ROOT, false); }

        /** This side's root: what the server answers the client's requests with (handle 0). */
        void setRoot(IBinder root) {
            synchronized (lock) {
                Export e = new Export(ROOT, root);
                e.sent = Integer.MAX_VALUE;
                exports.put(ROOT, e);
                exported.put(root, e);
            }
        }

        private void died() {
            ArrayList<Runnable> told;
            ArrayList<RemoteBinder> gone = new ArrayList<>();
            synchronized (lock) {
                if (dead) return;
                dead = true;
                told = new ArrayList<>(onDeath);
                onDeath.clear();
                for (ProxyRef r : proxies.values()) { RemoteBinder p = r.get(); if (p != null) gone.add(p); }
                proxies.clear();
                exports.clear();
                exported.clear();
            }
            Log.i(TAG, "the channel to " + peerPackage + " (pid " + peerPid + ") is closed: " + gone.size() + " proxies dead");
            for (RemoteBinder p : gone) p.died();
            for (Runnable r : told) {
                try { r.run(); } catch (RuntimeException e) { Log.w(TAG, "after the end of " + peerPackage, e); }
            }
            oneway.shutdown();
            Native.ipcClose(ch);
            synchronized (sClients) { if (sClients.get(peerPackage) == this) sClients.remove(peerPackage); }
        }

        /** This side's end, the other side told (its proxies here dead, as at the other's). */
        public void close() { died(); }

        // ---- binders, written and read for the other side (megler.Flat)

        @Override public void writeBinder(DataOutputStream out, IBinder b) throws IOException {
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
                e = exported.get(b);
                if (e == null) {
                    e = new Export(nextId++, b);
                    exports.put(e.id, e);
                    exported.put(b, e);
                }
                if (e.sent != Integer.MAX_VALUE) e.sent++;
            }
            out.writeByte(1);       // this side's
            out.writeInt(e.id);
        }

        @Override public IBinder readBinder(DataInputStream in) throws IOException {
            int kind = in.readByte();
            if (kind == 0) return null;
            int id = in.readInt();
            if (kind == 2) {
                synchronized (lock) { Export e = exports.get(id); return e == null ? null : e.binder; }
            }
            return proxy(id, true);
        }

        private RemoteBinder proxy(int id, boolean counted) {
            synchronized (lock) {
                ProxyRef r = proxies.get(id);
                RemoteBinder p = r == null ? null : r.get();
                if (p == null) {
                    p = new RemoteBinder(this, id);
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
            if (dead || r.id == ROOT || r.received == 0) return;
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream(16);
                DataOutputStream out = new DataOutputStream(b);
                out.writeByte(RELEASE);
                out.writeInt(r.id);
                out.writeInt(r.received);
                exchange(b.toByteArray(), null, -1);
            } catch (IOException | RemoteException e) { /* (closed meanwhile) */ }
        }

        private void released(int id, int count) {
            synchronized (lock) {
                Export e = exports.get(id);
                if (e == null || e.sent == Integer.MAX_VALUE) return;
                e.sent -= count;
                if (e.sent <= 0) { exports.remove(id); exported.remove(e.binder); }
            }
        }

        // ---- a call of this side's

        boolean call(int id, int code, Parcel data, Parcel reply, int flags) throws RemoteException {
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
                writeParcel(out, data);
                msg = b.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);   // (a stream in memory does not fail)
            }
            byte[] answer = exchange(msg, oneWay ? null : reply, oneWay ? ACK : REPLY);
            if (oneWay) return true;
            int status = ((answer[1] & 0xff) << 24) | ((answer[2] & 0xff) << 16) | ((answer[3] & 0xff) << 8) | (answer[4] & 0xff);
            if (status == NO_TARGET) throw new DeadObjectException("the binder is gone from the process of " + peerPackage);
            return status == OK;
        }

        /*
         * A message out and the answer back, on the slot of the call this thread serves for this channel (a call back while
         * it serves one) or on a slot of its own; whatever the other side sends meanwhile on that slot -- a call back of its
         * own, a one-way call, a release -- is served here. The reply's parcel is read into `reply`. (want -1: an ACK.)
         */
        private byte[] exchange(byte[] msg, Parcel reply, int want) throws RemoteException {
            Serving here = Serving.top();
            // (a one-way call being run has no slot of its own to call back on: Serving's slot -1)
            boolean own = here == null || here.conn != this || here.slot < 0;
            int slot = own ? Native.ipcSlotTake(ch) : here.slot;
            if (slot < 0) throw new DeadObjectException("the process of " + peerPackage + " has ended");
            try {
                if (!Native.ipcSend(ch, slot, msg, msg.length)) { died(); throw new DeadObjectException("the process of " + peerPackage + " has ended"); }
                for (;;) {
                    byte[] m = Native.ipcReceive(ch, slot);
                    if (m == null || m.length == 0) { died(); throw new DeadObjectException("the process of " + peerPackage + " has ended"); }
                    if (m[0] == REPLY || m[0] == ACK) {
                        if (m[0] == REPLY && reply != null) readParcel(m, 5, reply, Thread.currentThread().getContextClassLoader());
                        return m;
                    }
                    served(slot, m);
                }
            } finally {
                if (own) Native.ipcSlotGive(ch, slot);
            }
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
                    Native.ipcSend(ch, slot, new byte[] { ACK }, 1);
                    oneway.execute(() -> run(-1, id, code, flags, m, 13, false));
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
            IBinder target;
            synchronized (lock) { Export e = exports.get(id); target = e == null ? null : e.binder; }
            Parcel data = Parcel.obtain(), reply = answer ? Parcel.obtain() : null;
            int status;
            Serving outer = Serving.top();
            Serving.push(new Serving(this, slot));
            Binder.meglerCallingUid(peerUid);
            try {
                if (target == null) status = NO_TARGET;
                else {
                    ClassLoader l = target.getClass().getClassLoader();
                    readParcel(m, at, data, l);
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
                if (outer != null) Binder.meglerCallingUid(outer.conn.peerUid);
                else Binder.meglerCallingUid(-1);
                data.recycle();
            }
            if (!answer) return null;
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream(64 + reply.dataSize());
                DataOutputStream out = new DataOutputStream(b);
                out.writeByte(REPLY);
                out.writeInt(status);
                writeParcel(out, status == OK ? reply : null);
                return b.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            } finally {
                reply.recycle();
            }
        }

        // ---- a parcel: its bytes, and its table of objects written out (megler.Flat), its Binders through this channel

        private void writeParcel(DataOutputStream out, Parcel p) throws IOException {
            if (p == null) { out.writeInt(0); out.writeInt(0); return; }
            byte[] bytes = p.meglerBytes();
            Object[] table = p.meglerObjects();
            out.writeInt(bytes.length);
            out.write(bytes);
            if (table.length == 0) { out.writeInt(0); return; }
            byte[] t = Flat.objects(table, this);
            out.writeInt(t.length);
            out.write(t);
        }

        private void readParcel(byte[] m, int at, Parcel p, ClassLoader l) {
            int n = int32(m, at);
            byte[] bytes = java.util.Arrays.copyOfRange(m, at + 4, at + 4 + n);
            int tn = int32(m, at + 4 + n);
            Object[] table = tn == 0 ? null : Flat.objects(m, at + 8 + n, tn, l != null ? l : ContextImpl.app().getClassLoader(), this);
            p.meglerRestore(bytes, table);
        }
    }

    private static int int32(byte[] m, int at) {
        return ((m[at] & 0xff) << 24) | ((m[at + 1] & 0xff) << 16) | ((m[at + 2] & 0xff) << 8) | (m[at + 3] & 0xff);
    }

    /** A binder this side handed the other: its number, and how many times it went (the other side's proxies of it). */
    private static final class Export {
        final int id;
        final IBinder binder;
        int sent;
        Export(int id, IBinder binder) { this.id = id; this.binder = binder; }
    }

    /** The call a thread serves now, for a call it makes back on the same slot. */
    private static final class Serving {
        final Connection conn;
        final int slot;
        Serving(Connection conn, int slot) { this.conn = conn; this.slot = slot; }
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
        private final ArrayList<DeathRecipient> recipients = new ArrayList<>();
        private boolean gone;
        RemoteBinder(Connection conn, int id) { this.conn = conn; this.id = id; }

        @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (data != null) data.setDataPosition(0);
            boolean r = conn.call(id, code, data, reply, flags);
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
        @Override public String toString() { return "RemoteBinder{" + conn.peerPackage + " #" + id + "}"; }
    }

    /* The proxies the collector takes, told to the side that made their binders (Connection.collected). */
    private static final ReferenceQueue<RemoteBinder> sGone = new ReferenceQueue<>();
    private static final class ProxyRef extends WeakReference<RemoteBinder> {
        final Connection conn;
        final int id;
        int received;
        ProxyRef(RemoteBinder p, Connection conn, int id) { super(p, sGone); this.conn = conn; this.id = id; }
    }
    static {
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
        synchronized (sClients) {
            Connection c = sClients.get(pkg);
            if (c != null && !c.dead()) return c;
        }
        new File(DIR).mkdirs();
        String me = Native.packageName();
        long ch = 0;
        String name = null;
        for (int tries = 0; tries < 4 && ch == 0; tries++) {
            synchronized (sClients) { name = pkg + "~" + me + "." + android.os.Process.myPid() + "." + (sNext++) + ".chan"; }
            ch = Native.ipcCreate(DIR + "/" + name, android.os.Process.myUid());
        }
        if (ch == 0) return null;
        long began = SystemClock.uptimeMillis();
        Native.backgroundApp(pkg, MARKER + name, 1);
        if (!Native.ipcReady(ch, timeoutMs)) {
            Log.w(TAG, "the process of " + pkg + " did not take the channel " + name + " in " + timeoutMs + " ms");
            Native.backgroundApp(pkg, MARKER + name, 0);
            Native.ipcClose(ch);
            return null;
        }
        Connection c = new Connection(ch, false, pkg);
        Log.i(TAG, "a channel to " + pkg + " (pid " + c.peerPid + ", uid " + c.peerUid + ") in " + (SystemClock.uptimeMillis() - began) + " ms: " + name);
        final String request = MARKER + name;
        c.onDeath(() -> Native.backgroundApp(pkg, request, 0));
        c.start();
        synchronized (sClients) { sClients.put(pkg, c); }
        return c;
    }

    /* A service bound over a channel: its connection, the root's number for it, and the binder it gave. */
    private static final class Remote {
        final Context from;
        final Intent intent;
        final ServiceConnection conn;
        final String pkg;
        volatile Connection channel;
        volatile int number;
        volatile ComponentName name;
        volatile boolean unbound;
        Remote(Context from, Intent intent, ServiceConnection conn, String pkg) { this.from = from; this.intent = intent; this.conn = conn; this.pkg = pkg; }
    }
    private static final java.util.IdentityHashMap<ServiceConnection, Remote> sBound = new java.util.IdentityHashMap<>();

    /** bindService over a channel (routes): the binder comes to onServiceConnected on the main thread; false at once only for nothing to bind. */
    public static boolean bind(Context from, Intent intent, ServiceConnection conn) {
        String pkg = packageOf(intent);
        if (pkg == null) return false;
        Remote r = new Remote(from, new Intent(intent), conn, pkg);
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
        Connection c = connect(r.pkg, 30000);
        if (c == null) {
            Log.w(TAG, "no channel to " + r.pkg + " for " + r.intent + ": not bound");
            retry(r, again);
            return;
        }
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeByteArray(Flat.intent(r.intent));
            c.root().transact(BIND, data, reply, 0);
            reply.readException();
            int number = reply.readInt();
            String name = reply.readString();
            IBinder binder = reply.readStrongBinder();
            if (number == 0) {
                Log.w(TAG, "the process of " + r.pkg + " binds nothing for " + r.intent);
                synchronized (sBound) { sBound.remove(r.conn); }
                return;
            }
            r.channel = c;
            r.number = number;
            r.name = name != null ? ComponentName.unflattenFromString(name) : new ComponentName(r.pkg, "");
            Log.i(TAG, "bound " + r.name.flattenToShortString() + " of the process of " + r.pkg + " over its channel: " + binder);
            c.onDeath(() -> lost(r, again));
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

    /* The process of a bound service ended: the client told, and bound again (Android binds a service of BIND_AUTO_CREATE again
       once its process is started again). */
    private static void lost(Remote r, int again) {
        if (r.unbound) return;
        ComponentName name = r.name;
        sMain.post(() -> { if (!r.unbound) r.conn.onServiceDisconnected(name); });
        retry(r, again);
    }

    private static void retry(Remote r, int again) {
        if (r.unbound || again >= 5) {
            synchronized (sBound) { if (!r.unbound) sBound.remove(r.conn); }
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
        Connection c = r.channel;
        int number = r.number;
        if (c != null && !c.dead() && number != 0) {
            Thread t = new Thread(() -> {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInt(number);
                    c.root().transact(UNBIND, data, null, IBinder.FLAG_ONEWAY);
                } catch (RemoteException e) { /* (its process ended) */ }
                finally { data.recycle(); }
            }, "ipc-unbind " + r.pkg);
            t.setDaemon(true);
            t.start();
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------ the server

    /* The channels this process serves, by their file's name. */
    private static final HashMap<String, Connection> sServed = new HashMap<>();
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
        long ch = Native.ipcAttach(DIR + "/" + name, android.os.Process.myUid());
        if (ch == 0) return false;
        // (the client's package is the name's part after "~" but for its last three: pid, number and "chan")
        String[] parts = name.substring(tilde + 1).split("\\.");
        String client = parts.length > 3 ? String.join(".", java.util.Arrays.copyOf(parts, parts.length - 3)) : name.substring(tilde + 1);
        Connection c = new Connection(ch, true, client);
        Host host = new Host(c);
        c.setRoot(host);
        c.onDeath(host::clientEnded);
        synchronized (sServed) { sServed.put(name, c); }
        Log.i(TAG, "the channel of " + client + " (pid " + c.peerPid + ", uid " + c.peerUid + ") taken up: " + name);
        c.start();
        return true;
    }

    /** The flag ipc-host-scan: this process looks for channels made for it (the tests' two processes, which no shell starts). */
    public static void scanIfAsked() {
        if (!Native.flag("ipc-host-scan")) return;
        Thread t = new Thread(() -> {
            String prefix = Native.packageName() + "~";
            for (;;) {
                String[] names = new File(DIR).list();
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
        private int next = 1;
        Host(Connection conn) { this.conn = conn; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
            case BIND: {
                Intent intent = Flat.intent(data.createByteArray(), ContextImpl.app().getClassLoader());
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

        /* The client's process ended: what it bound here is unbound, as Android does when a client process dies. */
        void clientEnded() {
            ArrayList<ServiceConnection> all;
            synchronized (bound) { all = new ArrayList<>(bound.values()); bound.clear(); }
            for (ServiceConnection sc : all) sMain.post(() -> ContextImpl.app().unbindService(sc));
            if (!all.isEmpty()) Log.i(TAG, conn.peerPackage + " ended: " + all.size() + " of its bindings here undone");
        }
    }
}
