package megler.test.data;

import android.net.Credentials;
import android.net.DhcpInfo;
import android.net.InetAddresses;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.MailTo;
import android.net.Proxy;
import android.net.ProxyInfo;
import android.net.Uri;
import android.net.http.SslCertificate;
import android.net.http.SslError;
import android.net.http.X509TrustManagerExtensions;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.X509TrustManager;

/** The small classes of android.net, as Android's own answer (its tests, CtsNetTestCases, ask most of this too). */
final class NetClasses {
    static String addresses() {
        StringBuilder bad = new StringBuilder();
        try {
            // What may be written to a log of an address: nothing of whom or of what.
            String[] safe = { "tel:Google", "tel:xxxxxx", "sip:android@android.com:1234", "sip:xxxxxxx@xxxxxxx.xxxxxxxx", "sms:123abc", "sms:xxxxxx", "mailto:android@android.com",
                "mailto:xxxxxxx@xxxxxxx.xxx", "https://www.android.com/secretUrl?param", "https://www.android.com/...", "http://www.android.com", "http://www.android.com/...",
                "content://a/b?c", "content://a/...", "geo:1,2", "geo:" };
            for (int i = 0; i < safe.length; i += 2) Animations.is(bad, "safe " + safe[i], safe[i + 1], (String) Uri.class.getMethod("toSafeString").invoke(Uri.parse(safe[i])));
            Animations.is(bad, "a broken escape", "a/\uFFFD\u0001 \uFFFD", Uri.decode("a%2f%1p%20%"));
            Animations.is(bad, "a plus stays", "a+b", Uri.decode("a+b"));
            MailTo m = MailTo.parse("mailto:to@x.org?subject=Hi%20there&cc=me%40x.org&body=1%0A2");
            Animations.is(bad, "a mail address", "to@x.org|Hi there|me@x.org|1\n2|4", m.getTo() + "|" + m.getSubject() + "|" + m.getCc() + "|" + m.getBody() + "|" + m.getHeaders().size());
            Animations.is(bad, "is a mail address", "true false", MailTo.isMailTo("mailto:x") + " " + MailTo.isMailTo("http:x"));
            Animations.is(bad, "numbers", "true true true false false false", InetAddresses.isNumericAddress("192.0.2.1") + " " + InetAddresses.isNumericAddress("2001:db8::1:2") + " "
                + InetAddresses.isNumericAddress("::ffff:1.2.3.4") + " " + InetAddresses.isNumericAddress("localhost") + " " + InetAddresses.isNumericAddress("1.2") + " " + InetAddresses.isNumericAddress("1.2.3.256"));
            Animations.is(bad, "an address of numbers", "/192.0.2.1", InetAddresses.parseNumericAddress("192.0.2.1").toString());
            try {
                Object taken = InetAddresses.parseNumericAddress("example.org");
                bad.append("a name was taken for an address: ").append(taken).append("; ");
            } catch (IllegalArgumentException e) { /* (as it should) */ }
            DhcpInfo d = new DhcpInfo();
            d.ipAddress = 0x0A01A8C0;
            d.netmask = 0x00FFFFFF;
            d.leaseDuration = 60;
            Animations.is(bad, "a lease", "ipaddr 192.168.1.10 gateway 0.0.0.0 netmask 255.255.255.0 dns1 0.0.0.0 dns2 0.0.0.0 DHCP server 0.0.0.0 lease 60 seconds", d.toString());
            if (System.getProperty("http.proxyHost") == null) Animations.is(bad, "no proxy", "null -1", Proxy.getDefaultHost() + " " + Proxy.getDefaultPort());
            ProxyInfo p = ProxyInfo.buildDirectProxy("proxy.example.org", 3128, Arrays.asList("a.org", "b.org"));
            Animations.is(bad, "a proxy", "proxy.example.org 3128 [a.org, b.org]", p.getHost() + " " + p.getPort() + " " + Arrays.toString(p.getExclusionList()));
        } catch (Exception e) {
            bad.append(e).append("; ");
        }
        return bad.toString();
    }

    static String certificates() {
        StringBuilder bad = new StringBuilder();
        try {
            SslError e = new SslError(SslError.SSL_EXPIRED, (SslCertificate) null, "https://x.org/");
            Animations.is(bad, "one error", "1 true false https://x.org/", e.getPrimaryError() + " " + e.hasError(SslError.SSL_EXPIRED) + " " + e.hasError(SslError.SSL_UNTRUSTED) + " " + e.getUrl());
            e.addError(SslError.SSL_UNTRUSTED);
            Animations.is(bad, "the graver of two", "3 true true", e.getPrimaryError() + " " + e.hasError(SslError.SSL_EXPIRED) + " " + e.hasError(SslError.SSL_UNTRUSTED));
            // A chain nobody trusts is refused in every form of the question.
            X509TrustManagerExtensions x = new X509TrustManagerExtensions(new Refusing());
            for (int form = 0; form < 2; form++) {
                String said;
                try {
                    List<?> l = form == 0 ? x.checkServerTrusted(new X509Certificate[0], "RSA", "x.org")
                        : (List<?>) X509TrustManagerExtensions.class.getMethod("checkServerTrusted", X509Certificate[].class, byte[].class, byte[].class, String.class, String.class)
                            .invoke(x, new X509Certificate[0], null, null, "RSA", "x.org");
                    said = "trusted, " + l.size();
                } catch (java.lang.reflect.InvocationTargetException t) {
                    said = t.getCause().getMessage();
                } catch (CertificateException t) {
                    said = t.getMessage();
                }
                Animations.is(bad, "an untrusted chain, form " + form, "refused x.org", said);
            }
        } catch (Exception e) {
            bad.append(e).append("; ");
        }
        return bad.toString();
    }

    /** A trust manager that knows the host and trusts nobody. */
    public static final class Refusing implements X509TrustManager {
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException("refused"); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException("refused"); }
        public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, String type, String host) throws CertificateException { throw new CertificateException("refused " + host); }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }

    /** Sockets of the app's own: what goes over them, the descriptors that go with it, and what is said of one that cannot. */
    static String sockets(File folder) {
        StringBuilder bad = new StringBuilder();
        String name = "megler-net-classes";
        try (LocalServerSocket server = new LocalServerSocket(name); LocalSocket out = new LocalSocket()) {
            Animations.is(bad, "the server's name", name, server.getLocalSocketAddress().getName());
            out.connect(new LocalSocketAddress(name));
            try (LocalSocket in = server.accept()) {
                Animations.is(bad, "both ends", "true true true", out.isConnected() + " " + in.isConnected() + " " + in.isBound());
                OutputStream o = out.getOutputStream();
                InputStream i = in.getInputStream();
                Animations.is(bad, "nothing yet", "0", i.available() + "");
                o.write(new byte[50]);
                Animations.is(bad, "fifty bytes", "50 50 0", i.available() + " " + i.read(new byte[80]) + " " + i.available());
                Credentials c = in.getPeerCredentials();
                Animations.is(bad, "whose it is", android.os.Process.myUid() + "", c.getUid() + "");

                // A file handed over with one byte: the other end's own descriptor of it, which stays open when this one is closed.
                File f = new File(folder, "handed-over");
                try (FileOutputStream w = new FileOutputStream(f)) {
                    w.write("over a socket".getBytes("UTF-8"));
                }
                try (FileInputStream r = new FileInputStream(f)) {
                    out.setFileDescriptorsForSend(new FileDescriptor[] { r.getFD(), r.getFD() });
                    o.write(7);
                    out.setFileDescriptorsForSend(null);
                    o.write(8);
                }
                Animations.is(bad, "the byte it came with", "7", i.read() + "");
                FileDescriptor[] got = in.getAncillaryFileDescriptors();
                Animations.is(bad, "two descriptors", "2", got == null ? "none" : got.length + "");
                if (got != null && got.length == 2) {
                    byte[] b = new byte[64];
                    try (FileInputStream r = new FileInputStream(got[0]); FileInputStream r2 = new FileInputStream(got[1])) {
                        int n = r.read(b);
                        Animations.is(bad, "the file handed over", "over a socket", n < 0 ? "its end" : new String(b, 0, n, "UTF-8"));
                    }
                }
                Animations.is(bad, "given once, and none with the next byte", "null 8 null", in.getAncillaryFileDescriptors() + " " + i.read() + " " + in.getAncillaryFileDescriptors());
                f.delete();

                // A read that waited long enough, and a write no one reads.
                in.setSoTimeout(200);
                Animations.is(bad, "the time set", "200", in.getSoTimeout() + "");
                long began = System.nanoTime();
                try {
                    int read = i.read();
                    bad.append("read ").append(read).append(" of nothing; ");
                } catch (IOException e) {
                    long ms = (System.nanoTime() - began) / 1000000;
                    Animations.is(bad, "a read of nothing", "Try again", e.getMessage());
                    if (ms < 150 || ms > 5000) bad.append("a read of 200 ms waited ").append(ms).append("; ");
                }
                out.setSendBufferSize(3998);
                Animations.is(bad, "a sender's buffer is twice what was asked", "7996", out.getSendBufferSize() + "");
                out.setSoTimeout(200);
                try {
                    o.write(new byte[3 * out.getSendBufferSize()]);
                    bad.append("three buffers went at once; ");
                } catch (IOException e) {
                    Animations.is(bad, "a write no one reads", "Try again", e.getMessage());
                }
                byte[] all = new byte[30000];
                Animations.is(bad, "what of it went", "7996", i.read(all) + "");

                out.shutdownOutput();
                Animations.is(bad, "the end", "-1", i.read() + "");
                try {
                    o.write(1);
                    bad.append("written after its end; ");
                } catch (IOException e) {
                    Animations.is(bad, "after its end", "Broken pipe", e.getMessage());
                }
            }
        } catch (Exception e) {
            android.util.Log.w("DataTest", "sockets", e);
            bad.append(e).append("; ");
        }
        // Nobody there, and a socket that was closed.
        try (LocalSocket s = new LocalSocket()) {
            s.connect(new LocalSocketAddress(name));
            bad.append("connected to nobody; ");
        } catch (IOException e) {
            Animations.is(bad, "nobody there", "Connection refused", e.getMessage());
        }
        try {
            LocalServerSocket s = new LocalServerSocket(name);
            s.close();
            Animations.is(bad, "a closed one's descriptor", "null", s.getFileDescriptor() + "");
            LocalSocket.class.getConstructor(FileDescriptor.class).newInstance(new FileDescriptor());
            bad.append("a socket of no descriptor; ");
        } catch (java.lang.reflect.InvocationTargetException e) {
            Animations.is(bad, "of no descriptor", "Not a connected socket", e.getCause().getMessage());
        } catch (IOException | ReflectiveOperationException e) {
            bad.append(e).append("; ");
        }
        return bad.toString();
    }

    /** Names asked of the network as an app of Android 10 asks: by DnsResolver, whose answer comes on the app's executor. "localhost" is known without a network. */
    static String names() throws InterruptedException {
        final StringBuffer bad = new StringBuffer(), said = new StringBuffer();
        final java.util.concurrent.CountDownLatch all = new java.util.concurrent.CountDownLatch(3);
        final java.util.concurrent.Executor here = r -> { said.append("x"); r.run(); };
        android.net.DnsResolver d = android.net.DnsResolver.getInstance();
        d.query(null, "localhost", android.net.DnsResolver.TYPE_A, 0, here, null, new android.net.DnsResolver.Callback<List<java.net.InetAddress>>() {
            @Override public void onAnswer(List<java.net.InetAddress> answer, int rcode) { if (rcode != 0 || !answer.toString().contains("/127.0.0.1")) bad.append("localhost: ").append(answer).append(" ").append(rcode).append("; "); all.countDown(); }
            @Override public void onError(android.net.DnsResolver.DnsException e) { bad.append("localhost: ").append(e).append("; "); all.countDown(); }
        });
        d.rawQuery(null, "localhost", android.net.DnsResolver.CLASS_IN, android.net.DnsResolver.TYPE_A, 0, here, null, new android.net.DnsResolver.Callback<byte[]>() {
            @Override public void onAnswer(byte[] answer, int rcode) { if (rcode != 0 || answer.length < 12 + 15 + 16 || (answer[2] & 0x80) == 0) bad.append("its bytes: ").append(answer.length).append("; "); all.countDown(); }
            @Override public void onError(android.net.DnsResolver.DnsException e) { bad.append("its bytes: ").append(e).append("; "); all.countDown(); }
        });
        d.rawQuery(null, new byte[4000], 0, here, null, new android.net.DnsResolver.Callback<byte[]>() {
            @Override public void onAnswer(byte[] answer, int rcode) { bad.append("a question too long was answered; "); all.countDown(); }
            @Override public void onError(android.net.DnsResolver.DnsException e) { if (e.code != android.net.DnsResolver.ERROR_SYSTEM) bad.append("too long: ").append(e.code).append("; "); all.countDown(); }
        });
        if (!all.await(20, java.util.concurrent.TimeUnit.SECONDS)) bad.append("not all were answered; ");
        if (said.length() != 3) bad.append("the executor ran ").append(said.length()).append("; ");
        return bad.toString();
    }

    private NetClasses() {}
}
