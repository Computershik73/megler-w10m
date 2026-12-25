package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.view.KeyEvent;
import android.view.View;

/** Back in a window with an OnBackInvokedCallback, with and without the manifest's leave for them. */
final class Backs {
    private Backs() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    /** A callback of Back's is taken only where the manifest asks for them (this app's does not): else the window's own onBackPressed hears of it. */
    static String back(Activity a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final Class<?> type = Class.forName("android.window.OnBackInvokedCallback");
        final java.lang.reflect.Field asks = Class.forName("megler.Manifest").getField("backCallbacks");
        final Object viewsOwn = View.class.getMethod("findOnBackInvokedDispatcher").invoke(a.findViewById(android.R.id.content));
        is(bad, "a view finds its window's", true, viewsOwn != null && viewsOwn == Activity.class.getMethod("getOnBackInvokedDispatcher").invoke(a));
        for (boolean on : new boolean[] { false, true }) {
            final int[] heard = new int[2];
            final Object callback = java.lang.reflect.Proxy.newProxyInstance(Backs.class.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                if ("onBackInvoked".equals(m.getName())) heard[0]++;
                return "equals".equals(m.getName()) ? (Object) (p == args[0]) : "hashCode".equals(m.getName()) ? (Object) 1 : null;
            });
            asks.setBoolean(null, on);
            try {
                final Dialog d = new Dialog(a) {
                    @Override public void onBackPressed() { heard[1]++; super.onBackPressed(); }
                };
                d.setContentView(new View(a));
                d.show();
                final Object to = Dialog.class.getMethod("getOnBackInvokedDispatcher").invoke(d);
                Class.forName("android.window.OnBackInvokedDispatcher").getMethod("registerOnBackInvokedCallback", int.class, type).invoke(to, 0, callback);
                d.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
                d.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
                is(bad, on ? "asked for, the callback has it" : "not asked for, onBackPressed has it", on ? "1 0 true" : "0 1 false", heard[0] + " " + heard[1] + " " + d.isShowing());
                d.dismiss();
            } finally { asks.setBoolean(null, false); }
        }
        return bad.toString();
    }
}
