// Overlay of core/framework/gen-src/android/net/DnsResolver.java (tools/build-framework.sh).
// It differs in asking: the generated stub took a question and never answered it. The questions go the way native code's do (android_res_nquery and
// android_res_nsend, core/src/bionic/mg_netdb.c), each waited for on a thread of its own, and the answers come on the app's executor. query() asks for the
// addresses of both kinds, or of the one named, and gives those of all the answers; which network is asked is the host's to say, as elsewhere here.
package android.net;

import android.os.CancellationSignal;
import android.system.ErrnoException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

public final class DnsResolver {
    public static final int CLASS_IN = 1;
    public static final int TYPE_A = 1, TYPE_PTR = 12, TYPE_TXT = 16, TYPE_AAAA = 28, TYPE_SRV = 33, TYPE_ANY = 255;
    public static final int FLAG_EMPTY = 0, FLAG_NO_RETRY = 1, FLAG_NO_CACHE_STORE = 2, FLAG_NO_CACHE_LOOKUP = 4;
    public static final int ERROR_PARSE = 0, ERROR_SYSTEM = 1;

    public interface Callback<T> {
        void onAnswer(T answer, int rcode);
        void onError(DnsException error);
    }
    public static class DnsException extends Exception {
        public final int code;
        public DnsException(int code, Throwable cause) {
            super(cause);
            this.code = code;
        }
    }
    public static final class DnsResponse {
        public final byte[] answerbuf;
        public final int rcode;
        public DnsResponse(byte[] answerbuf, int rcode) {
            this.answerbuf = answerbuf;
            this.rcode = rcode;
        }
    }

    private static final DnsResolver ONE = new DnsResolver();
    private DnsResolver() {}
    public static DnsResolver getInstance() { return ONE; }

    public void rawQuery(Network network, byte[] query, int flags, Executor executor, CancellationSignal signal, Callback<? super byte[]> callback) {
        final byte[] asked = query.clone();
        ask(() -> read(megler.Native.dnsSend(asked, flags), "resNetworkSend"), executor, signal, callback);
    }
    public void rawQuery(Network network, String domain, int nsClass, int nsType, int flags, Executor executor, CancellationSignal signal, Callback<? super byte[]> callback) {
        ask(() -> read(megler.Native.dnsQuery(domain, nsClass, nsType, flags), "resNetworkQuery"), executor, signal, callback);
    }
    public void query(Network network, String domain, int flags, Executor executor, CancellationSignal signal, Callback<? super List<InetAddress>> callback) {
        ask(() -> addresses(domain, flags, TYPE_AAAA, TYPE_A), executor, signal, callback);
    }
    public void query(Network network, String domain, int nsType, int flags, Executor executor, CancellationSignal signal, Callback<? super List<InetAddress>> callback) {
        ask(() -> addresses(domain, flags, nsType), executor, signal, callback);
    }

    private static final class Answer {
        final Object it;
        final int rcode;
        Answer(Object it, int rcode) { this.it = it; this.rcode = rcode; }
    }
    private interface Question { Answer answer() throws Exception; }

    @SuppressWarnings("unchecked")
    private static void ask(Question q, Executor executor, CancellationSignal signal, Callback<?> callback) {
        if (executor == null || callback == null) throw new NullPointerException();
        if (signal != null && signal.isCanceled()) return;
        final Thread t = new Thread(() -> {
            Answer a = null;
            Exception e = null;
            try { a = q.answer(); } catch (Exception x) { e = x; }
            // (One given up is answered no more.)
            if (signal != null && signal.isCanceled()) return;
            final Answer said = a;
            final Exception failed = e;
            executor.execute(() -> {
                if (failed == null) ((Callback<Object>) callback).onAnswer(said.it, said.rcode);
                else callback.onError(new DnsException(failed instanceof ErrnoException ? ERROR_SYSTEM : ERROR_PARSE, failed));
            });
        }, "DnsResolver");
        t.setDaemon(true);
        t.start();
    }

    private static Answer read(int fd, String call) throws ErrnoException {
        if (fd < 0) throw new ErrnoException(call, -fd);
        final int[] rcode = new int[1];
        final byte[] b = megler.Native.dnsResult(fd, rcode);
        if (b == null) throw new ErrnoException("resNetworkResult", -rcode[0]);
        return new Answer(b, rcode[0]);
    }

    private static Answer addresses(String domain, int flags, int... types) throws Exception {
        final ArrayList<InetAddress> all = new ArrayList<>();
        final int[] fds = new int[types.length];
        for (int i = 0; i < types.length; i++) fds[i] = megler.Native.dnsQuery(domain, CLASS_IN, types[i], flags);
        Exception failed = null;
        int rcode = -1;
        for (int fd : fds) {
            try {
                final Answer a = read(fd, "resNetworkQuery");
                if (rcode != 0) rcode = a.rcode;
                addresses((byte[]) a.it, all);
            } catch (Exception e) { failed = e; }
        }
        // (One kind that failed is no failure where the other was answered.)
        if (rcode < 0) throw failed;
        return new Answer(all, rcode);
    }
    /* The addresses among an answer's records (RFC 1035: a head of twelve bytes, the questions, the answers). */
    private static void addresses(byte[] b, List<InetAddress> to) throws java.net.UnknownHostException {
        if (b.length < 12) throw new IllegalArgumentException("an answer of " + b.length + " bytes");
        int at = 12;
        for (int n = u16(b, 4); n > 0; n--) at = name(b, at) + 4;
        for (int n = u16(b, 6); n > 0; n--) {
            at = name(b, at);
            final int type = u16(b, at), kind = u16(b, at + 2), size = u16(b, at + 8);
            at += 10;
            if (kind == CLASS_IN && (type == TYPE_A && size == 4 || type == TYPE_AAAA && size == 16)) to.add(InetAddress.getByAddress(java.util.Arrays.copyOfRange(b, at, at + size)));
            at += size;
        }
    }
    private static int u16(byte[] b, int at) { return (b[at] & 255) << 8 | b[at + 1] & 255; }
    /* Past a name: its labels, or the place where the rest of it stands. */
    private static int name(byte[] b, int at) {
        for (;;) {
            final int n = b[at++] & 255;
            if (n == 0) return at;
            if ((n & 0xC0) == 0xC0) return at + 1;
            at += n;
        }
    }
}
