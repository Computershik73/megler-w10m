package megler.test.data;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Handler;
import android.util.Log;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * The mouse pointer's shape over an app's views, as Android has it (View.setPointerIcon, onResolvePointerIcon): the mouse goes from view to view as the shell sends it, and
 * what the shell is told of its pointer comes after each "pointer-at" line (the test program reads those: "shell: pointer 1002").
 */
final class Pointing {
    private static java.lang.reflect.Method sMouse;
    /* megler.AppRunner.mouse, which the core calls for megler_mouse: 0 it moved with no button down, 1 it left, 4 its buttons (in thousandths). */
    private static void mouse(int what, int amount, float x, float y) throws Exception {
        if (sMouse == null) {
            sMouse = Class.forName("megler.AppRunner").getDeclaredMethod("mouse", int.class, float.class, float.class);
            sMouse.setAccessible(true);
        }
        sMouse.invoke(null, what | amount * 1000 << 4, x, y);
    }

    static void start(final Activity a, final Runnable then) {
        final FrameLayout root = new FrameLayout(a);
        final View[] v = new View[12];
        final String[] name = new String[v.length];
        int n = 0;
        name[n] = "button"; v[n++] = new Button(a);
        name[n] = "view"; v[n++] = new View(a);
        name[n] = "field"; v[n++] = new EditText(a);
        name[n] = "button-off"; v[n] = new Button(a); v[n++].setEnabled(false);
        name[n] = "link"; v[n++] = link(a);
        name[n] = "selectable"; TextView t = new TextView(a); t.setText("text text text"); t.setTextIsSelectable(true); v[n++] = t;
        name[n] = "wait"; v[n] = new View(a); v[n++].setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_WAIT));
        // A group with a shape of its own: a child with none has the group's, one with its own has that.
        final FrameLayout group = new FrameLayout(a);
        group.setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_HELP));
        group.addView(new View(a));
        name[n] = "in-group"; v[n++] = group;
        final FrameLayout second = new FrameLayout(a);
        second.setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_HELP));
        final View inner = new View(a);
        inner.setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_CROSSHAIR));
        second.addView(inner);
        name[n] = "own-in-group"; v[n++] = second;
        name[n] = "picture"; v[n] = new View(a); v[n++].setPointerIcon(PointerIcon.create(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), 1, 1));
        name[n] = "none"; v[n] = new View(a); v[n++].setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_NULL));
        // Something hidden lies over a button.
        final FrameLayout covered = new FrameLayout(a);
        covered.addView(new Button(a));
        final View cover = new View(a);
        cover.setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_WAIT));
        cover.setVisibility(View.INVISIBLE);
        covered.addView(cover);
        name[n] = "covered"; v[n++] = covered;
        final int w = 60, h = 40;
        for (int i = 0; i < n; i++) {
            v[i].setMinimumWidth(0); v[i].setMinimumHeight(0); v[i].setPadding(0, 0, 0, 0);
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
            p.leftMargin = i % 4 * w; p.topMargin = i / 4 * h;
            root.addView(v[i], p);
        }
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(4 * w, 3 * h, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL, 0, android.graphics.PixelFormat.TRANSLUCENT);
        lp.token = a.getWindow().getDecorView().getWindowToken();
        a.getWindowManager().addView(root, lp);
        final int count = n;
        final Handler hd = new Handler();
        hd.postDelayed(() -> {
            try {
                final int[] at = new int[2];
                root.getLocationOnScreen(at);
                for (int i = 0; i < count; i++) {
                    Log.i("DataTest", "pointer-at " + name[i]);
                    mouse(0, 0, at[0] + i % 4 * w + 6, at[1] + i / 4 * h + h / 2f);
                }
                // A drag from the button over the field, and let go there.
                Log.i("DataTest", "pointer-at the button, pressed");
                mouse(4, 1, at[0] + 6, at[1] + h / 2f);
                Log.i("DataTest", "pointer-at the field, dragged");
                mouse(4, 1, at[0] + 2 * w + 6, at[1] + h / 2f);
                hd.postDelayed(() -> {
                    try {
                        mouse(4, 0, at[0] + 2 * w + 6, at[1] + h / 2f);
                        // At rest over the view, which is given a shape, and then none.
                        mouse(0, 0, at[0] + w + 6, at[1] + h / 2f);
                        Log.i("DataTest", "pointer-at rest");
                        v[1].setPointerIcon(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_ALL_SCROLL));
                        hd.postDelayed(() -> { Log.i("DataTest", "pointer-at rest, none"); v[1].setPointerIcon(null); }, 200);
                        hd.postDelayed(() -> {
                            try { mouse(1, 0, 0, 0); } catch (Exception e) { Log.i("DataTest", "pointer FAILED " + e); }
                            Log.i("DataTest", "pointer-shapes over " + answers(a));
                            a.getWindowManager().removeView(root);
                            then.run();
                        }, 400);
                    } catch (Exception e) { Log.i("DataTest", "pointer FAILED " + e); }
                }, 200);
            } catch (Exception e) { Log.i("DataTest", "pointer FAILED " + e); }
        }, 500);
    }

    private static TextView link(Activity a) {
        android.text.SpannableString s = new android.text.SpannableString("link link link link link link");
        s.setSpan(new android.text.style.URLSpan("https://example.org/"), 0, s.length(), 0);
        TextView t = new TextView(a);
        t.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        t.setText(s);
        return t;
    }

    /* What PointerIcon itself says: one from the app's XML, two that are equal, what it refuses; and what two views of a layout were given. */
    private static String answers(Activity a) {
        final StringBuilder said = new StringBuilder();
        PointerIcon p = PointerIcon.load(a.getResources(), R.drawable.pointer);
        said.append(p != null && !p.equals(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_ARROW))).append(' ');
        said.append(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_HAND).equals(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_HAND))).append(' ');
        final Bitmap b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        for (Runnable r : new Runnable[] { () -> PointerIcon.create(b, 8, 0), () -> PointerIcon.create(b, 0, -1), () -> PointerIcon.create(null, 0, 0),
                () -> PointerIcon.getSystemIcon(null, 1000), () -> PointerIcon.load(a.getResources(), R.drawable.stars) }) {
            try { r.run(); said.append("taken "); } catch (IllegalArgumentException e) { said.append("refused "); }
        }
        final android.view.ViewGroup in = (android.view.ViewGroup) a.getLayoutInflater().inflate(R.layout.pointers, null);
        final View one = in.getChildAt(0), two = in.getChildAt(1);
        said.append(PointerIcon.getSystemIcon(a, PointerIcon.TYPE_HAND).equals(one.getPointerIcon())).append(' ').append(two.getPointerIcon() != null).append(' ');
        said.append(one.isAccessibilityHeading() && !two.isAccessibilityHeading()).append(' ').append(two.isScreenReaderFocusable() && !one.isScreenReaderFocusable());
        return said.toString();
    }
}
