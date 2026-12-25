package megler.test.webview;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.AssetFileDescriptor;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;

/**
 * The WebView package's JavaScript sandbox as androidx.javascriptengine speaks to it (its AIDL interfaces, written out here): the
 * isolated service JsSandboxService0, bound with BIND_EXTERNAL_SERVICE, gives an isolate, which runs a script and answers its
 * value -- the script and the answer as strings, then through file descriptors, as the library sends them where the sandbox can take
 * them so. YouTube ReVanced Extended solves YouTube's challenges in it at every start, before the app's own first WebView: that
 * one's Chromium then never got past its start, and the app stood while its video played on (report #329). On Android the
 * sandbox is a process of its own, whose Chromium is not the app's. So this comes first in the test's run "sandbox", and all the
 * other steps after it.
 */
final class Sandbox {
    private Sandbox() {}
    private static final String T = "WebViewTest", P = "org.chromium.android_webview.js_sandbox.";

    static void run(final Context c, final Runnable then) {
        final ServiceConnection[] conn = new ServiceConnection[1];
        conn[0] = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, final IBinder sandbox) {
                Log.i(T, "sandbox connected " + name.getClassName());
                new Thread("sandbox-client") {
                    @Override public void run() {
                        try {
                            IBinder isolate = ask(sandbox, "common.IJsSandboxService", 1, null).readStrongBinder();
                            String said = evaluate(isolate, "var a = [1, 2, 3]; 'said ' + a.map(function(x) { return x * 14; })[2]"), wrong = evaluate(isolate, "throw new Error('mine')"),
                                read = evaluateFrom(isolate, "'read ' + (a.length + 39)"), much = evaluateFrom(isolate, big());
                            ask(isolate, "common.IJsSandboxIsolate", 2, null);
                            boolean ok = "said 42".equals(said) && wrong.startsWith("error ") && wrong.contains("mine") && "read 42".equals(read)
                                && much.length() == 300003 && much.startsWith("bigxxx") && much.endsWith("xxx");
                            Log.i(T, "sandbox " + (ok ? "ok" : "FAILED") + " said=" + said + " wrong=" + wrong.replace('\n', ' ') + " read=" + read + " much=" + much.length());
                        } catch (Throwable t) {
                            Log.e(T, "sandbox FAILED " + t, t);
                        }
                        Log.i(T, "sandbox-done");
                        // (Its last binding gone, the sandbox's process ends; the app goes on some time later, as RVX does.)
                        c.unbindService(conn[0]);
                        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(then, 1500);
                    }
                }.start();
            }
            @Override public void onServiceDisconnected(ComponentName name) { Log.i(T, "sandbox disconnected"); }
        };
        boolean bound = c.bindService(new Intent().setComponent(new ComponentName("com.android.webview", P + "service.JsSandboxService0")), conn[0], Context.BIND_AUTO_CREATE | 0x80000000);
        Log.i(T, "sandbox bound " + bound);
        if (!bound) then.run();
    }

    /** A script longer than a pipe holds, whose answer is too (YouTube's player, which RVX gives the sandbox so, is some megabytes). */
    private static String big() {
        StringBuilder b = new StringBuilder("var big = 'big';\n");
        while (b.length() < 700000) b.append("/* a line of a long script, of which there are many more */\n");
        return b.append("big + 'x'.repeat(300000)").toString();
    }

    private interface Args { void write(Parcel p) throws Exception; }

    private static Parcel ask(IBinder b, String descriptor, int code, Args args) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        data.writeInterfaceToken(P + descriptor);
        if (args != null) args.write(data);
        b.transact(code, data, reply, 0);
        reply.readException();
        return reply;
    }

    private static String evaluate(IBinder isolate, final String code) throws Exception {
        final SynchronousQueue<String> answer = new SynchronousQueue<>();
        final Binder callback = new Binder() {
            @Override protected boolean onTransact(int what, Parcel data, Parcel reply, int flags) {
                data.enforceInterface(P + "common.IJsSandboxIsolateCallback");
                String s = what == 1 ? data.readString() : "error " + data.readInt() + " " + data.readString();
                try { answer.offer(s, 20, TimeUnit.SECONDS); } catch (InterruptedException e) { }
                return true;
            }
        };
        ask(isolate, "common.IJsSandboxIsolate", 1, new Args() {
            @Override public void write(Parcel p) { p.writeString(code); p.writeStrongBinder(callback); }
        });
        return String.valueOf(answer.poll(60, TimeUnit.SECONDS));
    }

    private static String evaluateFrom(IBinder isolate, String code) throws Exception {
        final byte[] bytes = code.getBytes(StandardCharsets.UTF_8);
        final ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        final SynchronousQueue<String> answer = new SynchronousQueue<>();
        final Binder callback = new Binder() {
            @Override protected boolean onTransact(int what, Parcel data, Parcel reply, int flags) {
                data.enforceInterface(P + "common.IJsSandboxIsolateSyncCallback");
                final String kind = what == 3 ? "" : "error " + data.readInt() + " ";
                final AssetFileDescriptor f = data.readInt() != 0 ? (AssetFileDescriptor) AssetFileDescriptor.CREATOR.createFromParcel(data) : null;
                // (Read on a thread of its own, as the library reads it: the sandbox writes the answer once this call has returned.)
                new Thread("sandbox-reader") {
                    @Override public void run() {
                        String s = kind;
                        try (InputStream in = f.createInputStream()) {
                            byte[] b = new byte[4096];
                            for (int n; (n = in.read(b)) > 0; ) s += new String(b, 0, n, StandardCharsets.UTF_8);
                        } catch (Exception e) { s += e; }
                        try { answer.offer(s, 20, TimeUnit.SECONDS); } catch (InterruptedException e) { }
                    }
                }.start();
                if (reply != null) reply.writeNoException();
                return true;
            }
        };
        new Thread("sandbox-writer") {
            @Override public void run() {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { out.write(bytes); } catch (java.io.IOException e) { Log.w(T, "sandbox writer " + e); }
            }
        }.start();
        final AssetFileDescriptor from = new AssetFileDescriptor(pipe[0], 0, bytes.length);
        try {
            ask(isolate, "common.IJsSandboxIsolate", 4, new Args() {
                @Override public void write(Parcel p) { p.writeTypedObject(from, 0); p.writeStrongBinder(callback); }
            });
        } finally {
            from.close();
        }
        return String.valueOf(answer.poll(60, TimeUnit.SECONDS));
    }
}
