package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * What is behind a dialog is dimmed as on Android: by as much as the theme says (Material's 0.6: white is 0x66), once for all dialogs, under
 * the highest; by the app's own amount or not at all where it says so before the content is set; and behind a sheet from the bottom, a dialog
 * that fills the screen, where the theme asks for it. (It was dimmed by 0.36, twice behind two dialogs, whatever the app had said before, and
 * not at all behind a sheet.) Looked at on the screen, over the white page of Shadows.
 */
final class Dims {
    private static final int BLUE = 0xFF2040C0, GREEN = 0xFF20A040;

    private Dims() {}

    /** The colours in the dialog at (100, 200), in the one at (100, 400), and of the page far from both. */
    private static Screen.Seen seen(String first, String second, String page) {
        return s -> (Screen.hex(s, 200, 250) + " " + Screen.hex(s, 200, 450) + " " + Screen.hex(s, 20, 700)).equals(first + " " + second + " " + page);
    }
    private interface Early { void set(Window w); }
    private static Dialog dialog(Activity a, int theme, int color, int y, Early early) {
        Dialog d = new Dialog(a, theme);
        Window w = d.getWindow();
        if (early != null) early.set(w);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(new View(a));
        w.setBackgroundDrawable(new ColorDrawable(color));
        w.setElevation(0);
        Shadows.place(w, 100, y);
        return d;
    }
    /** A dialog that fills the screen, with a blue patch where the others lie. */
    private static Dialog full(Activity a, int theme) {
        FrameLayout content = new FrameLayout(a);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(200, 100, Gravity.TOP | Gravity.LEFT);
        at.setMargins(100, 200, 0, 0);
        View patch = new View(a);
        patch.setBackgroundColor(BLUE);
        content.addView(patch, at);
        Dialog d = new Dialog(a, theme);
        d.setContentView(content, new ViewGroup.LayoutParams(-1, -1));
        return d;
    }

    static void start(Activity a, View page) {
        final int light = android.R.style.Theme_Material_Light_Dialog;
        final Dialog first = dialog(a, light, BLUE, 200, null), second = dialog(a, light, GREEN, 400, null);
        final Dialog clear = dialog(a, light, BLUE, 200, w -> w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND));
        final Dialog little = dialog(a, light, BLUE, 200, w -> w.setDimAmount(0.2f));
        final Dialog full = full(a, R.style.FullTheme), sheet = full(a, R.style.SheetTheme);
        final Screen screen = new Screen("window-dim", new int[] { 200, 250 }, new int[] { 200, 450 }, new int[] { 20, 700 });
        final Screen.Seen bare = seen("ffffffff", "ffffffff", "ffffffff");
        screen.until("a white page", bare, () -> {
            first.show();
            screen.until("a dialog over a dimmed page", seen("ff2040c0", "ff666666", "ff666666"), () -> {
                second.show();
                screen.until("a dialog over a dialog", seen("ff0d1a4d", "ff20a040", "ff666666"), () -> {
                    second.dismiss();
                    screen.until("the first once the second is gone", seen("ff2040c0", "ff666666", "ff666666"), () -> {
                        first.dismiss();
                        screen.until("the page once both are gone", bare, () -> {
                            clear.show();
                            screen.until("a dialog that dims nothing", seen("ff2040c0", "ffffffff", "ffffffff"), () -> {
                                clear.dismiss();
                                little.show();
                                screen.until("one that dims by a fifth", seen("ff2040c0", "ffcccccc", "ffcccccc"), () -> {
                                    little.dismiss();
                                    full.show();
                                    screen.until("one that fills the screen", seen("ff2040c0", "ffffffff", "ffffffff"), () -> {
                                        full.dismiss();
                                        sheet.show();
                                        screen.until("a sheet", seen("ff2040c0", "ff666666", "ff666666"), () -> {
                                            sheet.dismiss();
                                            screen.until("the page once all are gone", bare, () -> {
                                                ((ViewGroup) page.getParent()).removeView(page);
                                                screen.done();
                                                Focus.start(a);
                                            });
                                        });
                                    });
                                });
                            });
                        });
                    });
                });
            });
        });
    }
}
