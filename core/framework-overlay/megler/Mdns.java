// Megler: new in the overlay. Multicast DNS service discovery (DNS-SD over mDNS, RFC 6762 and 6763) for NsdManager.
//
// Why. Android's NsdManager finds, resolves and announces the services of the local network (printers, TVs, media servers,
// another device of the app's own) through its mDNS daemon. Megler's was the generated stand-in: discoverServices,
// resolveService and registerService did nothing and called no listener back, and an app waited for ever (issue #74).
//
// Now it is mDNS spoken by the app's own sockets, as Android 14's Java mDNS stack (MdnsDiscoveryManager) speaks it:
//  - discovery: a PTR question for the type (_http._tcp.local.) sent to 224.0.0.251:5353 at once, then after 1, 2, 4 ...
//    seconds, at most a minute apart, until it is stopped; each instance answered is found once, and lost when its record goes
//    (a "goodbye" of TTL 0) or is not renewed in its TTL;
//  - resolution: SRV and TXT questions for the instance, then A and AAAA for the host its SRV names, answered within 6 s or
//    failed;
//  - registration: the service answered for while it is registered -- PTR for its type and for the types' list, SRV, TXT and
//    the host's addresses (the active network's IPv4 and IPv6 ones, megler.Connectivity), under a host name of Android's form
//    (Android_<hex>.local) -- announced twice, and said goodbye to when it is unregistered.
// Questions go from a socket of their own port, so that a responder answers it directly (a "legacy unicast" query, RFC 6762
// 6.7) whatever else holds 5353 on the host (Windows' own mDNS does); answers sent to the group are heard on 5353 where the
// host lets this app share it (SO_REUSEADDR), which a registration needs: where it cannot, a registration fails
// (FAILURE_INTERNAL_ERROR) and discovery still works by the direct answers. Each step is said in the log ("MeglerNsd").
package megler;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Mdns {
    private Mdns() {}

    public static final String TAG = "MeglerNsd";
    static final int PORT = 5353;
    static final int TYPE_A = 1, TYPE_PTR = 12, TYPE_TXT = 16, TYPE_AAAA = 28, TYPE_SRV = 33, TYPE_ANY = 255;
    static final String SERVICES = "_services._dns-sd._udp.local";
    private static final int TTL_HOST = 120, TTL_OTHER = 4500;

    // ---- names

    /** "_http._tcp", "_http._tcp.", "_http._tcp.local." -> "_http._tcp.local", lower case; null for a type that is none. */
    public static String typeName(String type) {
        if (type == null) return null;
        String t = type.trim();
        while (t.endsWith(".")) t = t.substring(0, t.length() - 1);
        if (t.toLowerCase(Locale.ROOT).endsWith(".local")) t = t.substring(0, t.length() - 6);
        // (a subtype: "_printer._sub._http._tcp" or Android 14's "_http._tcp,_printer": the type's own part is asked)
        int comma = t.indexOf(',');
        if (comma >= 0) t = t.substring(0, comma);
        String[] l = t.split("\\.");
        if (l.length < 2 || !l[l.length - 1].matches("_(tcp|udp)") || !l[l.length - 2].startsWith("_")) return null;
        return t.toLowerCase(Locale.ROOT) + ".local";
    }

    /** The labels of a name, the first of an instance's taken whole (it may hold dots): "<instance>" + "." + type. */
    static List<String> labels(String instance, String rest) {
        ArrayList<String> l = new ArrayList<>();
        if (instance != null) l.add(instance);
        for (String s : rest.split("\\.")) if (!s.isEmpty()) l.add(s);
        return l;
    }

    // ---- messages

    /** A resource record as read: its name's labels, type, TTL and data (decoded where it is a name). */
    static final class Record {
        List<String> name;
        int type;
        long ttl;
        byte[] data;
        List<String> target;   /* PTR's name; SRV's host */
        int port;              /* SRV's */
        String key() { return join(name).toLowerCase(Locale.ROOT); }
    }

    static String join(List<String> labels) {
        StringBuilder b = new StringBuilder();
        for (String s : labels) b.append(b.length() > 0 ? "." : "").append(s);
        return b.toString();
    }

    /** A message as read: its questions (names and types) and every record of its answers and the sections after. */
    static final class Message {
        boolean response;
        int id;
        final List<List<String>> questions = new ArrayList<>();
        final List<Integer> questionTypes = new ArrayList<>();
        final List<Record> records = new ArrayList<>();
    }

    private static List<String> readName(byte[] b, int[] at) {
        ArrayList<String> l = new ArrayList<>();
        int p = at[0], jumps = 0;
        boolean jumped = false;
        while (true) {
            if (p >= b.length) throw new IllegalArgumentException("name past the end");
            int len = b[p] & 0xff;
            if (len == 0) { p++; break; }
            if ((len & 0xc0) == 0xc0) {
                if (p + 1 >= b.length || ++jumps > 32) throw new IllegalArgumentException("bad pointer");
                int to = ((len & 0x3f) << 8) | (b[p + 1] & 0xff);
                if (!jumped) at[0] = p + 2;
                jumped = true;
                p = to;
                continue;
            }
            if (p + 1 + len > b.length) throw new IllegalArgumentException("label past the end");
            l.add(new String(b, p + 1, len, StandardCharsets.UTF_8));
            p += 1 + len;
        }
        if (!jumped) at[0] = p;
        return l;
    }

    private static int u16(byte[] b, int p) { return ((b[p] & 0xff) << 8) | (b[p + 1] & 0xff); }

    static Message parse(byte[] b, int length) {
        byte[] m = java.util.Arrays.copyOf(b, length);
        Message msg = new Message();
        if (length < 12) throw new IllegalArgumentException("short");
        msg.id = u16(m, 0);
        msg.response = (m[2] & 0x80) != 0;
        int qd = u16(m, 4), records = u16(m, 6) + u16(m, 8) + u16(m, 10);
        int[] at = { 12 };
        for (int i = 0; i < qd; i++) {
            msg.questions.add(readName(m, at));
            msg.questionTypes.add(u16(m, at[0]));
            at[0] += 4;
        }
        for (int i = 0; i < records; i++) {
            Record r = new Record();
            r.name = readName(m, at);
            r.type = u16(m, at[0]);
            r.ttl = ((long) u16(m, at[0] + 4) << 16) | u16(m, at[0] + 6);
            int len = u16(m, at[0] + 8), start = at[0] + 10;
            if (start + len > m.length) throw new IllegalArgumentException("record past the end");
            r.data = java.util.Arrays.copyOfRange(m, start, start + len);
            if (r.type == TYPE_PTR) {
                int[] p = { start };
                r.target = readName(m, p);
            } else if (r.type == TYPE_SRV && len >= 7) {
                r.port = u16(m, start + 4);
                int[] p = { start + 6 };
                r.target = readName(m, p);
            }
            at[0] = start + len;
            msg.records.add(r);
        }
        return msg;
    }

    /** A message being written: names written whole (no compression), which every reader takes. */
    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int questions, answers, additional;
        private final ByteArrayOutputStream qs = new ByteArrayOutputStream(), an = new ByteArrayOutputStream(), ad = new ByteArrayOutputStream();
        private final boolean response;
        Writer(boolean response) { this.response = response; }

        static void name(ByteArrayOutputStream o, List<String> labels) {
            for (String s : labels) {
                byte[] l = s.getBytes(StandardCharsets.UTF_8);
                int n = Math.min(63, l.length);
                o.write(n);
                o.write(l, 0, n);
            }
            o.write(0);
        }
        static void u16(ByteArrayOutputStream o, int v) { o.write(v >> 8); o.write(v); }
        static void u32(ByteArrayOutputStream o, long v) { u16(o, (int) (v >> 16)); u16(o, (int) v); }

        Writer question(List<String> labels, int type) {
            name(qs, labels);
            u16(qs, type);
            u16(qs, 1);
            questions++;
            return this;
        }
        /* A record: its class IN, with the cache-flush bit for a unique one (SRV, TXT, A, AAAA), as RFC 6762 10.2 has it. */
        Writer record(boolean answer, List<String> labels, int type, long ttl, byte[] data) {
            ByteArrayOutputStream o = answer ? an : ad;
            name(o, labels);
            u16(o, type);
            u16(o, type == TYPE_PTR ? 1 : 0x8001);
            u32(o, ttl);
            u16(o, data.length);
            o.write(data, 0, data.length);
            if (answer) answers++; else additional++;
            return this;
        }
        byte[] bytes(int id) {
            u16(out, id);
            u16(out, response ? 0x8400 : 0);
            u16(out, questions);
            u16(out, answers);
            u16(out, 0);
            u16(out, additional);
            byte[] q = qs.toByteArray(), a = an.toByteArray(), d = ad.toByteArray();
            out.write(q, 0, q.length);
            out.write(a, 0, a.length);
            out.write(d, 0, d.length);
            return out.toByteArray();
        }
        boolean empty() { return answers == 0; }
    }

    static byte[] nameData(List<String> labels) { ByteArrayOutputStream o = new ByteArrayOutputStream(); Writer.name(o, labels); return o.toByteArray(); }
    static byte[] srvData(int port, List<String> host) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Writer.u16(o, 0);
        Writer.u16(o, 0);
        Writer.u16(o, port);
        Writer.name(o, host);
        return o.toByteArray();
    }

    // ---- the sockets

    private static final Object sLock = new Object();
    private static DatagramSocket sQuery;      /* questions out, direct answers in */
    private static MulticastSocket sGroup;     /* the group's messages in, on 5353; null where the host keeps it */
    private static boolean sGroupTried;
    private static InetAddress sGroupAddress;
    private static final List<Listener> sListeners = new ArrayList<>();

    /** What hears every message that comes. */
    public interface Listener { void heard(Message m, InetSocketAddress from, boolean direct); }

    public static void listen(Listener l) { synchronized (sListeners) { if (!sListeners.contains(l)) sListeners.add(l); } }
    public static void unlisten(Listener l) { synchronized (sListeners) { sListeners.remove(l); } }

    private static InetAddress group() throws java.net.UnknownHostException {
        if (sGroupAddress == null) sGroupAddress = InetAddress.getByAddress(new byte[] { (byte) 224, 0, 0, (byte) 251 });
        return sGroupAddress;
    }

    /** The socket questions go from, opened at the first. */
    static DatagramSocket querySocket() throws java.io.IOException {
        synchronized (sLock) {
            if (sQuery == null) {
                DatagramSocket s = new DatagramSocket(0);
                sQuery = s;
                reader(s, true, "MeglerNsd query");
            }
            return sQuery;
        }
    }

    /** The socket of 5353 in the group; null where the host does not share the port. */
    public static MulticastSocket groupSocket() {
        synchronized (sLock) {
            if (sGroup != null || sGroupTried) return sGroup;
            sGroupTried = true;
            try {
                MulticastSocket s = new MulticastSocket(null);
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(PORT));
                s.joinGroup(group());
                s.setTimeToLive(255);
                sGroup = s;
                reader(s, false, "MeglerNsd 5353");
                Log.i(TAG, "mdns: listening on port 5353 of the group 224.0.0.251");
            } catch (Throwable t) {
                Log.w(TAG, "mdns: port 5353 of the group cannot be had here (" + t + "): only answers sent to this app itself are heard, and nothing can be announced");
            }
            return sGroup;
        }
    }

    private static void reader(final DatagramSocket s, final boolean direct, String name) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[9000];
            while (true) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { s.receive(p); }
                catch (java.io.IOException e) { Log.w(TAG, "mdns: " + name + " stopped: " + e); return; }
                Message m;
                try { m = parse(p.getData(), p.getLength()); }
                catch (RuntimeException e) { continue; }
                List<Listener> l;
                synchronized (sListeners) { l = new ArrayList<>(sListeners); }
                InetSocketAddress from = (InetSocketAddress) p.getSocketAddress();
                for (Listener x : l) {
                    try { x.heard(m, from, direct); } catch (Throwable e) { Log.w(TAG, "mdns: a message's handling failed", e); }
                }
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    /** A message to the group, from the socket of questions (or, for an answer, from 5353 where this app has it). */
    static void send(byte[] bytes, boolean answer) {
        try {
            DatagramSocket s = answer && sGroup != null ? sGroup : querySocket();
            s.send(new DatagramPacket(bytes, bytes.length, group(), PORT));
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "mdns: a message could not be sent: " + e);
        }
    }
    static void sendTo(byte[] bytes, InetSocketAddress to) {
        try {
            DatagramSocket s = sGroup != null ? sGroup : querySocket();
            s.send(new DatagramPacket(bytes, bytes.length, to.getAddress(), to.getPort()));
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "mdns: an answer could not be sent: " + e);
        }
    }

    // ---- the work's thread

    private static android.os.Handler sHandler;
    public static synchronized android.os.Handler handler() {
        if (sHandler == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("NsdManager");
            t.start();
            sHandler = new android.os.Handler(t.getLooper());
        }
        return sHandler;
    }

    /** Where a listener hears: its executor, else NsdManager's own thread, as Android's. */
    public static java.util.concurrent.Executor executor(java.util.concurrent.Executor e) { return e != null ? e : r -> handler().post(r); }

    // ---- discovery

    /** A discovery that runs: its type, its listener, the instances it found (by their names) and until when each lives. */
    public static final class Discovery implements Listener {
        public final String type, asked;
        final NsdManager.DiscoveryListener listener;
        public final java.util.concurrent.Executor executor;
        final HashMap<String, Long> found = new HashMap<>();
        long interval = 1000;
        boolean stopped;
        final Runnable query = this::query;

        public Discovery(String type, String asked, NsdManager.DiscoveryListener listener, java.util.concurrent.Executor executor) {
            this.type = type; this.asked = asked; this.listener = listener; this.executor = executor;
        }

        public void start() {
            groupSocket();
            listen(this);
            handler().post(query);
        }

        void query() {
            if (stopped) return;
            send(new Writer(false).question(labels(null, type), TYPE_PTR).bytes(0), false);
            expire();
            handler().postDelayed(query, interval);
            interval = Math.min(interval * 2, 60000);
        }

        public void stop() {
            stopped = true;
            unlisten(this);
            handler().removeCallbacks(query);
        }

        private NsdServiceInfo info(String instance) {
            // (Android tells the type of a found service with its trailing dot: "_http._tcp.")
            return new NsdServiceInfo(instance, type.substring(0, type.length() - 6) + ".");
        }

        private void expire() {
            long now = android.os.SystemClock.elapsedRealtime();
            ArrayList<String> gone = new ArrayList<>();
            synchronized (found) {
                for (Map.Entry<String, Long> e : found.entrySet()) if (e.getValue() < now) gone.add(e.getKey());
                for (String g : gone) found.remove(g);
            }
            for (String g : gone) lost(g);
        }

        private void lost(final String instance) {
            Log.i(TAG, "nsd: " + type + ": " + instance + " lost");
            final NsdServiceInfo i = info(instance);
            executor.execute(() -> { if (!stopped) listener.onServiceLost(i); });
        }

        @Override public void heard(Message m, InetSocketAddress from, boolean direct) {
            if (!m.response || stopped) return;
            String want = type.toLowerCase(Locale.ROOT);
            for (Record r : m.records) {
                if (r.type != TYPE_PTR || r.target == null || r.target.isEmpty() || !r.key().equals(want)) continue;
                // The instance is the first label of the name the PTR points to, whose rest is the type.
                List<String> t = r.target;
                if (!join(t.subList(1, t.size())).toLowerCase(Locale.ROOT).equals(want)) continue;
                final String instance = t.get(0);
                if (r.ttl == 0) {
                    boolean had;
                    synchronized (found) { had = found.remove(instance) != null; }
                    if (had) lost(instance);
                    continue;
                }
                boolean fresh;
                synchronized (found) { fresh = found.put(instance, android.os.SystemClock.elapsedRealtime() + r.ttl * 1000L) == null; }
                if (!fresh) continue;
                Log.i(TAG, "nsd: " + type + ": " + instance + " found (from " + from.getAddress().getHostAddress() + ")");
                final NsdServiceInfo i = info(instance);
                executor.execute(() -> { if (!stopped) listener.onServiceFound(i); });
            }
        }
    }

    // ---- resolution

    /** A resolution: SRV and TXT of the instance, then the addresses of its host, within `TIMEOUT` ms. */
    public static final class Resolution implements Listener {
        static final int TIMEOUT = 6000;
        public final NsdServiceInfo asked;
        final List<String> name;
        final NsdManager.ResolveListener listener;
        public final java.util.concurrent.Executor executor;
        Record srv;
        byte[] txt;
        final ArrayList<InetAddress> addresses = new ArrayList<>();
        boolean done;
        int tries;
        final Runnable again = this::ask, timeout = () -> finish(false, true);

        public Resolution(NsdServiceInfo asked, String type, NsdManager.ResolveListener listener, java.util.concurrent.Executor executor) {
            this.asked = asked; this.name = labels(asked.getServiceName(), type); this.listener = listener; this.executor = executor;
        }

        public void start() {
            groupSocket();
            listen(this);
            handler().post(again);
            handler().postDelayed(timeout, TIMEOUT);
        }

        synchronized void ask() {
            if (done) return;
            Writer w = new Writer(false);
            if (srv == null) w.question(name, TYPE_SRV);
            if (txt == null) w.question(name, TYPE_TXT);
            if (srv != null) { w.question(srv.target, TYPE_A); w.question(srv.target, TYPE_AAAA); }
            send(w.bytes(0), false);
            if (++tries < 6) handler().postDelayed(again, 1000);
        }

        public void stop() {
            synchronized (this) { if (done) return; done = true; }
            unlisten(this);
            handler().removeCallbacks(again);
            handler().removeCallbacks(timeout);
        }

        @Override public void heard(Message m, InetSocketAddress from, boolean direct) {
            if (!m.response) return;
            boolean askHost = false;
            synchronized (this) {
                if (done) return;
                String key = join(name).toLowerCase(Locale.ROOT);
                for (Record r : m.records) {
                    if (r.ttl == 0) continue;
                    if (r.type == TYPE_SRV && r.key().equals(key) && r.target != null) { askHost = srv == null; srv = r; }
                    else if (r.type == TYPE_TXT && r.key().equals(key)) txt = r.data;
                }
                if (srv != null) {
                    String host = join(srv.target).toLowerCase(Locale.ROOT);
                    for (Record r : m.records) {
                        if (!r.key().equals(host) || r.ttl == 0) continue;
                        try {
                            if ((r.type == TYPE_A && r.data.length == 4) || (r.type == TYPE_AAAA && r.data.length == 16)) {
                                InetAddress a = InetAddress.getByAddress(r.data);
                                if (!addresses.contains(a)) addresses.add(a);
                            }
                        } catch (java.net.UnknownHostException e) { }
                    }
                }
            }
            if (srv != null && !addresses.isEmpty()) finish(true, false);
            else if (askHost) handler().post(again);
        }

        private void finish(boolean resolved, boolean timedOut) {
            final NsdServiceInfo out;
            synchronized (this) {
                if (done) return;
                done = true;
                out = new NsdServiceInfo(asked);
                if (resolved) {
                    // IPv4 first, as Android's legacy getHost answers.
                    addresses.sort((a, b) -> (a instanceof Inet4Address ? 0 : 1) - (b instanceof Inet4Address ? 0 : 1));
                    out.setHostAddresses(addresses);
                    out.setPort(srv.port);
                    out.setHostname(join(srv.target));
                    out.setTxtRecords(txt);
                }
            }
            unlisten(this);
            handler().removeCallbacks(again);
            handler().removeCallbacks(timeout);
            Log.i(TAG, "nsd: " + join(name) + (resolved ? " resolved: " + out.getHostAddresses() + " port " + out.getPort() : timedOut ? " not resolved in " + TIMEOUT + " ms" : " not resolved"));
            executor.execute(() -> { if (resolved) listener.onServiceResolved(out); else listener.onResolveFailed(out, NsdManager.FAILURE_INTERNAL_ERROR); });
        }
    }

    // ---- registration

    private static String sHost;
    /** The host name a registered service is on: Android's form, Android_<16 hex>.local, one for the process. */
    public static synchronized String hostName() {
        if (sHost == null) sHost = String.format(Locale.ROOT, "Android_%016x", new java.security.SecureRandom().nextLong()) + ".local";
        return sHost;
    }

    /** A service registered here: answered for until it is unregistered. */
    public static final class Registration implements Listener {
        public final NsdServiceInfo info;
        final String type;
        final List<String> instance, typeLabels, host;
        final List<InetAddress> addresses;
        public volatile boolean ended;

        public Registration(NsdServiceInfo info, String type, List<InetAddress> addresses) {
            this.info = info; this.type = type; this.addresses = addresses;
            this.instance = labels(info.getServiceName(), type);
            this.typeLabels = labels(null, type);
            this.host = labels(null, hostName());
        }

        /* Its records: PTR (the type's and the types' list), SRV, TXT, the host's addresses; TTL 0 for a goodbye. */
        void records(Writer w, boolean answer, boolean goodbye, int askedType, String askedName) {
            long other = goodbye ? 0 : TTL_OTHER, hostTtl = goodbye ? 0 : TTL_HOST;
            boolean all = askedName == null, ptr = all || askedName.equals(join(typeLabels).toLowerCase(Locale.ROOT)),
                    inst = all || askedName.equals(join(instance).toLowerCase(Locale.ROOT)), list = all || askedName.equals(SERVICES),
                    hostAsked = all || askedName.equals(join(host).toLowerCase(Locale.ROOT));
            boolean any = askedType == TYPE_ANY || all;
            if (list && (any || askedType == TYPE_PTR)) w.record(answer, labels(null, SERVICES), TYPE_PTR, other, nameData(typeLabels));
            if (ptr && (any || askedType == TYPE_PTR)) {
                w.record(answer, typeLabels, TYPE_PTR, other, nameData(instance));
                if (!all) { answer = false; inst = true; any = true; hostAsked = true; }
            }
            if (inst && (any || askedType == TYPE_SRV)) {
                w.record(answer, instance, TYPE_SRV, other, srvData(info.getPort(), host));
                if (!all && askedType == TYPE_SRV) { answer = false; hostAsked = true; any = true; }
            }
            if (inst && (any || askedType == TYPE_TXT)) w.record(answer, instance, TYPE_TXT, other, info.getTxtRecord());
            if (hostAsked)
                for (InetAddress a : addresses) {
                    int t = a instanceof Inet4Address ? TYPE_A : TYPE_AAAA;
                    if (any || askedType == t || !answer) w.record(answer, host, t, hostTtl, a.getAddress());
                }
        }

        public void announce(boolean goodbye) {
            Writer w = new Writer(true);
            records(w, true, goodbye, TYPE_ANY, null);
            send(w.bytes(0), true);
        }

        @Override public void heard(Message m, InetSocketAddress from, boolean direct) {
            if (m.response || ended || direct) return;
            Writer w = new Writer(true);
            for (int i = 0; i < m.questions.size(); i++) {
                List<String> q = m.questions.get(i);
                records(w, true, false, m.questionTypes.get(i), join(q).toLowerCase(Locale.ROOT));
            }
            if (w.empty()) return;
            // A question from another port than 5353 is answered to it alone, with its id and its questions (RFC 6762 6.7);
            // one from 5353, to the group.
            if (from.getPort() != PORT) {
                Writer d = new Writer(true);
                for (int i = 0; i < m.questions.size(); i++) d.question(m.questions.get(i), m.questionTypes.get(i));
                for (int i = 0; i < m.questions.size(); i++) records(d, true, false, m.questionTypes.get(i), join(m.questions.get(i)).toLowerCase(Locale.ROOT));
                sendTo(d.bytes(m.id), from);
            } else {
                send(w.bytes(0), true);
            }
        }
    }

    /** The active network's addresses a registered service is on (megler.Connectivity), IPv4 first. */
    public static List<InetAddress> ownAddresses() {
        ArrayList<InetAddress> l = new ArrayList<>();
        android.net.LinkProperties p = Connectivity.now().linkProperties();
        if (p != null)
            for (android.net.LinkAddress a : p.getLinkAddresses())
                if (a.getAddress() instanceof Inet4Address) l.add(0, a.getAddress());
                else if (a.getAddress() instanceof Inet6Address) l.add(a.getAddress());
        return l;
    }
}
