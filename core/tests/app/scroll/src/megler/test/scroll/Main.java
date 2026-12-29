package megler.test.scroll;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * A screen made as WhatsApp's first one is (com.whatsapp.registration.app.EULA, 2.26): a ScrollView over a column taller than
 * it, whose bottom row -- just below the ScrollView's own bottom edge, where the screen has to be scrolled to see it -- holds
 * two cards, each a frame clipped to its outline, raised, with a button in it, as androidx's CardView is (CardViewApi21Impl:
 * a rounded background, setClipToOutline, setElevation). Card A keeps the background it was made with, and has an outline
 * of its own 2 px inside it. Card B is given a plain colour once the screen is laid out, before its first frame, as WhatsApp
 * does from the ScrollView's global layout listener when its content is taller than it: CardView.setCardElevation(8),
 * View.setBackgroundColor -- which puts a new ColorDrawable there, its bounds empty until the card is drawn.
 *
 * Above them, two ImageViews with padding whose picture draws all over the view: one as LottieAnimationView is (an
 * AppCompatImageView, cropToPadding not set), whose padding the picture is drawn in, and one with cropToPadding.
 *
 * F12 scrolls the screen to the bottom, and the app says where the cards are then. F11 has it say where the ScrollView is
 * scrolled to and whether Shift was held: a keyboard's key with its meta state, and a mouse's wheel turned over the list
 * between two of them. And the top part says what a mouse hovering over it did (the first of each action). Pixels in
 * pixels: the test runs at 160 dpi.
 *
 * And the input devices as Android has them (issues #84, #91, #94): the devices that come and go (an InputManager listener),
 * every other key with its device, source, repeat count, meta state and whether it is a fallback (dispatchKeyEvent), a game
 * controller's axes (onGenericMotionEvent), and a mouse's presses over the top part, their buttons and the button pressed
 * (a touch listener and a generic one there).
 */
public class Main extends Activity {
    static final int PAGE = 0xFF0A1014, TOP = 0xFF2060C0, CARD_A = 0xFF604080, CARD_B_FIRST = 0xFF808080, CARD_B = 0xFF406080, BUTTON = 0xFF21C063,
        CORNER = 0xFFC02020, PICTURE = 0xFFE0A000;
    static final int VIEWPORT = 400, CARD = 56, BOTTOM_PADDING = 24, IMAGE = 120, IMAGE_PADDING = 30;
    private ScrollView scroll;
    private LinearLayout column;
    private FrameLayout cardA, cardB;
    private ImageView plain, cropped;
    private boolean shown;

    private static void say(String what) {
        Log.i("ScrollTest", what);
    }

    private static String place(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[0] + "," + at[1] + "," + v.getWidth() + "x" + v.getHeight();
    }

    /**
     * A card as CardView makes one on Android 5 and later: a rounded background, clipped to its outline, raised; a button in it.
     * Under the button, a square of CORNER in its top left corner, which the outline cuts where it does not reach the corner.
     */
    private FrameLayout card(int colour) {
        FrameLayout card = new FrameLayout(this);
        GradientDrawable round = new GradientDrawable();
        round.setColor(colour);
        round.setCornerRadius(6);
        card.setBackground(round);
        card.setClipToOutline(true);
        card.setElevation(4);
        View corner = new View(this);
        corner.setBackgroundColor(CORNER);
        card.addView(corner, new FrameLayout.LayoutParams(20, 20));
        View button = new View(this);
        button.setBackgroundColor(BUTTON);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMargins(12, 8, 12, 8);
        card.addView(button, lp);
        return card;
    }

    /** A picture of IMAGE - 2 * IMAGE_PADDING square that draws IMAGE_PADDING beyond its bounds on every side, as an animation may. */
    static final class Spilling extends Drawable {
        private final Paint paint = new Paint();

        @Override public void draw(Canvas c) {
            paint.setColor(PICTURE);
            android.graphics.Rect b = getBounds();
            c.drawRect(b.left - IMAGE_PADDING, b.top - IMAGE_PADDING, b.right + IMAGE_PADDING, b.bottom + IMAGE_PADDING, paint);
        }
        @Override public int getIntrinsicWidth() { return IMAGE - 2 * IMAGE_PADDING; }
        @Override public int getIntrinsicHeight() { return IMAGE - 2 * IMAGE_PADDING; }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** A square over a group, in its overlay: how often it has been drawn. */
    private static final class Over extends View {
        int draws;
        Over(android.content.Context c, int colour, int left) {
            super(c);
            setBackgroundColor(colour);
            layout(left, 0, left + 40, 40);
        }
        @Override protected void onDraw(Canvas c) { draws++; }
    }
    /*
     * F8: two views in the overlay of a group that is not at the window's corner; once both have been drawn there one is moved, and the
     * other given another colour. What is over a group is drawn by the group's list and is no child of it: neither change was ever seen.
     */
    private void overlay() {
        final FrameLayout host = new FrameLayout(this);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(120, 40);
        at.setMargins(170, VIEWPORT + 70, 0, 0);
        addContentView(host, at);
        final Over moved = new Over(this, 0xFFC06020, 0), anew = new Over(this, 0xFF2060C0, 80);
        scroll.postDelayed(() -> {
            host.getOverlay().add(moved);
            host.getOverlay().add(anew);
            once(500, () -> moved.draws > 0 && anew.draws > 0, () -> {
                moved.setTranslationX(40);
                anew.setBackgroundColor(0xFF20C0A0);
                once(500, () -> anew.draws > 1, () -> say("overlay anew=" + (anew.draws > 1) + " host=" + place(host)));
            });
        }, 50);
    }
    /** `then`, as soon as `now` says so, asked at most that often, 20 ms apart. */
    private void once(int times, java.util.function.BooleanSupplier now, Runnable then) {
        scroll.postDelayed(() -> { if (times <= 0 || now.getAsBoolean()) then.run(); else once(times - 1, now, then); }, 20);
    }

    /** A view that counts its drawings and, while `spin` is set, asks for another frame from each, as a spinner does. */
    static final class Beacon extends View {
        private final Paint paint = new Paint();
        int colour, draws;
        boolean spin;

        Beacon(android.content.Context c, int colour) {
            super(c);
            this.colour = colour;
        }
        @Override protected void onDraw(Canvas c) {
            draws++;
            paint.setColor(colour);
            c.drawRect(0, 0, getWidth(), getHeight(), paint);
            if (spin) postInvalidateOnAnimation();
        }
    }

    private static int frameRequests() {
        try {
            return (Integer) Class.forName("megler.ViewRoot").getMethod("frameRequests").invoke(null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /*
     * F9: two views that already have display lists of their own -- one spinning inside a container that goes GONE and then
     * transparent (alpha 0), one moved outside its clipped parent -- ask for no frames and record no lists while unseen, and
     * draw what changed in them once they can be seen again.
     */
    private void unseen() {
        final FrameLayout holder = new FrameLayout(this);
        final Beacon hidden = new Beacon(this, 0xFF00C060);
        hidden.spin = true;
        holder.addView(hidden, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(60, 40);
        at.setMargins(300, VIEWPORT + 70, 0, 0);
        addContentView(holder, at);

        final FrameLayout clipBox = new FrameLayout(this);
        clipBox.setClipChildren(true);
        final Beacon clipped = new Beacon(this, 0xFF00C060);
        clipBox.addView(clipped, new FrameLayout.LayoutParams(60, 40));
        at = new FrameLayout.LayoutParams(60, 40);
        at.setMargins(300, VIEWPORT + 120, 0, 0);
        addContentView(clipBox, at);

        scroll.postDelayed(() -> {
            final boolean spun = hidden.draws >= 2 && clipped.draws >= 1;
            holder.setVisibility(View.GONE);
            clipped.offsetTopAndBottom(50);
            atRest(30, () -> {
                final int req0 = frameRequests(), hd0 = hidden.draws, cd0 = clipped.draws;
                hidden.colour = 0xFFE04080;
                hidden.invalidate();
                clipped.colour = 0xFF40C0E0;
                clipped.invalidate();
                scroll.postDelayed(() -> {
                    final boolean goneQuiet = spun && frameRequests() == req0 && hidden.draws == hd0 && clipped.draws == cd0;
                    plain.invalidate();
                    scroll.postDelayed(() -> {
                        final boolean skippedHidden = hidden.draws == hd0;
                        holder.setAlpha(0f);
                        holder.setVisibility(View.VISIBLE);
                        atRest(30, () -> {
                            final int req1 = frameRequests(), hd1 = hidden.draws;
                            hidden.colour = 0xFF30D0A0;
                            hidden.invalidate();
                            scroll.postDelayed(() -> {
                                final boolean alphaQuiet = hd1 == hd0 && frameRequests() == req1 && hidden.draws == hd1;
                                hidden.spin = false;
                                holder.setAlpha(1f);
                                clipped.offsetTopAndBottom(-50);
                                scroll.postDelayed(() -> say("unseen quiet=" + (goneQuiet && skippedHidden && alphaQuiet)
                                    + " holder=" + place(holder) + " clip=" + place(clipBox)), 150);
                            }, 100);
                        });
                    }, 100);
                }, 100);
            });
        }, 150);
    }
    /** `then`, once no frame has been asked for in 300 ms -- a scroll bar that fades asks for some --, looked at that often at the most. */
    private void atRest(int times, Runnable then) {
        final int asked = frameRequests();
        scroll.postDelayed(() -> { if (times <= 0 || frameRequests() == asked) then.run(); else atRest(times - 1, then); }, 300);
    }

    /*
     * F7: what is drawn though nobody sees it there. A list out of its parent's sight that scrolls itself somewhere, which it does in
     * computeScroll, called as it is drawn, gets there all the same; and a view shown elsewhere through its ghost, as an element two
     * screens share is while it goes from one to the other, shows what changes in it.
     */
    private void elsewhere() {
        final FrameLayout box = new FrameLayout(this), shared = new FrameLayout(this);
        final ScrollView away = new ScrollView(this);
        final View tall = new View(this);
        tall.setMinimumHeight(400);
        away.addView(tall);
        box.addView(away, new FrameLayout.LayoutParams(60, 40));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(60, 40);
        at.setMargins(230, VIEWPORT + 120, 0, 0);
        addContentView(box, at);
        final Beacon in = new Beacon(this, 0xFF8040C0);
        shared.addView(in, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        at = new FrameLayout.LayoutParams(60, 40);
        at.setMargins(380, VIEWPORT + 70, 0, 0);
        addContentView(shared, at);
        once(500, () -> in.draws > 0 && tall.getHeight() == 400, () -> {
            away.offsetTopAndBottom(50);
            atRest(30, () -> {
                away.smoothScrollTo(0, 90);
                once(150, () -> away.getScrollY() == 90, () -> {
                    final int y = away.getScrollY();
                    try {
                        Class.forName("android.view.GhostView").getMethod("addGhost", View.class, ViewGroup.class, android.graphics.Matrix.class)
                            .invoke(null, shared, (ViewGroup) shared.getParent(), null);
                    } catch (Exception e) {
                        say("no ghost: " + e);
                    }
                    scroll.postDelayed(() -> {
                        final int drawn = in.draws;
                        in.colour = 0xFFC0A030;
                        in.invalidate();
                        once(150, () -> in.draws > drawn, () -> {
                            say("elsewhere scrolled=" + y + " anew=" + (in.draws > drawn) + " shared=" + place(shared));
                            // (A ghost asks for frame after frame while it is there, and the test looks once the app is at rest.)
                            scroll.postDelayed(() -> {
                                try {
                                    Class.forName("android.view.GhostView").getMethod("removeGhost", View.class).invoke(null, shared);
                                } catch (Exception e) {
                                    say("the ghost stays: " + e);
                                }
                            }, 200);
                        });
                    }, 200);
                });
            });
        });
    }

    /**
     * F10, press by press: a TextureView of one colour over the page, then turned, set back, shrunk, moved along with its parent's
     * layout as it is, and taken away. Its picture is drawn by its parent's list, not one of its own: each time the place it leaves is
     * to be the page's again.
     */
    private android.view.TextureView texture;
    private int textureStep;
    private void texture() {
        switch (textureStep++) {
        case 0: {
            texture = new android.view.TextureView(this);
            texture.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture t, int w, int h) {
                    Canvas c = texture.lockCanvas();
                    c.drawColor(PICTURE);
                    texture.unlockCanvasAndPost(c);
                    texture.postDelayed(() -> say("texture shown at=" + place(texture)), 200);
                }
                @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture t, int w, int h) {}
                @Override public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture t) { return true; }
                @Override public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture t) {}
            });
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(100, 60);
            at.setMargins(300, VIEWPORT + 150, 0, 0);
            addContentView(texture, at);
            return;
        }
        case 1: texture.setRotation(20); break;
        case 2: texture.setRotation(0); break;
        case 3: texture.setScaleX(0.5f); break;
        case 4: texture.offsetLeftAndRight(-150); break;
        default:
            ((ViewGroup) texture.getParent()).removeView(texture);
            break;
        }
        final int step = textureStep;
        scroll.postDelayed(() -> say("texture step " + step), 200);
    }

    private ImageView image(boolean crop) {
        ImageView v = new ImageView(this);
        v.setPadding(IMAGE_PADDING, IMAGE_PADDING, IMAGE_PADDING, IMAGE_PADDING);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setCropToPadding(crop);
        v.setImageDrawable(new Spilling());
        return v;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(PAGE);
        scroll = new ScrollView(this);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, 0, 0, BOTTOM_PADDING);
        FrameLayout top = new FrameLayout(this);
        top.setBackgroundColor(TOP);
        plain = image(false);
        cropped = image(true);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(IMAGE, IMAGE);
        at.setMargins(20, 200, 0, 0);
        top.addView(plain, at);
        at = new FrameLayout.LayoutParams(IMAGE, IMAGE);
        at.setMargins(20 + IMAGE + 20, 200, 0, 0);
        top.addView(cropped, at);
        column.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, VIEWPORT));
        final boolean[] hovered = new boolean[16];
        top.setOnHoverListener((v, e) -> {
            int a = e.getActionMasked();
            if (a < hovered.length && !hovered[a]) {
                hovered[a] = true;
                say("hover action=" + a + " mouse=" + (e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE));
            }
            return true;
        });
        final java.util.HashSet<String> touched = new java.util.HashSet<>();
        top.setOnTouchListener((v, e) -> {
            String line = "touch action=" + e.getActionMasked() + " mouse=" + e.isFromSource(InputDevice.SOURCE_MOUSE) + " tool=" + e.getToolType(0)
                + " buttons=" + e.getButtonState();
            if (touched.add(line)) say(line);
            return true;
        });
        top.setOnGenericMotionListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_BUTTON_PRESS || a == MotionEvent.ACTION_BUTTON_RELEASE)
                say("button " + (a == MotionEvent.ACTION_BUTTON_PRESS ? "press" : "release") + " " + e.getActionButton() + " state=" + e.getButtonState()
                    + " mouse=" + e.isFromSource(InputDevice.SOURCE_MOUSE));
            return false;
        });
        LinearLayout row = new LinearLayout(this);
        cardA = card(CARD_A);
        cardB = card(CARD_B_FIRST);
        // Card A's outline 2 px inside its bounds, which the test sees cut its corner square: the outline is clipped to.
        cardA.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRect(2, 2, v.getWidth() - 2, v.getHeight() - 2);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, CARD, 1);
        lp.setMargins(8, 0, 8, 0);
        row.addView(cardA, lp);
        lp = new LinearLayout.LayoutParams(0, CARD, 1);
        lp.setMargins(8, 0, 8, 0);
        row.addView(cardB, lp);
        column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(column);
        root.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, VIEWPORT));
        setContentView(root);
        InputManager im = (InputManager) getSystemService(INPUT_SERVICE);
        im.registerInputDeviceListener(new InputManager.InputDeviceListener() {
            @Override public void onInputDeviceAdded(int id) {
                InputDevice d = InputDevice.getDevice(id);
                say("device added id=" + id + " gamepad=" + d.supportsSource(InputDevice.SOURCE_GAMEPAD) + " joystick="
                    + d.supportsSource(InputDevice.SOURCE_JOYSTICK) + " name=" + d.getName() + " vendor=" + Integer.toHexString(d.getVendorId())
                    + " controller=" + d.getControllerNumber() + " x=" + (d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_JOYSTICK) != null)
                    + " hasA=" + d.hasKeys(KeyEvent.KEYCODE_BUTTON_A)[0]);
            }
            @Override public void onInputDeviceRemoved(int id) { say("device removed id=" + id + " listed=" + (InputDevice.getDevice(id) != null)); }
            @Override public void onInputDeviceChanged(int id) { say("device changed id=" + id); }
        }, null);
        // WhatsApp's way: once laid out, the content found taller than its ScrollView, the card at the bottom raised and given a
        // plain colour -- after the layout, before the first frame.
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                int over = column.getHeight() - scroll.getMeasuredHeight();
                if (over > 0) {
                    cardB.setElevation(8);
                    cardB.setBackgroundColor(CARD_B);
                }
                say("laid out over=" + over + " cardB=" + cardB.getBackground().getClass().getSimpleName() + " bounds=" + cardB.getBackground().getBounds().toShortString());
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || shown) return;
        shown = true;
        say("shown scroll=" + place(scroll) + " plain=" + place(plain) + " cropped=" + place(cropped) + " a=" + place(cardA) + " b=" + place(cardB));
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_F12) {
            // To the bottom, as WhatsApp's screen went by itself on the phone (and by a finger's drag): the cards come into view.
            final int range = column.getHeight() - scroll.getHeight();
            scroll.scrollTo(0, range);
            scroll.post(() -> say("scrolled y=" + scroll.getScrollY() + " range=" + range + " a=" + place(cardA) + " b=" + place(cardB)));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_F7) {
            elsewhere();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_F8) {
            overlay();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_F9) {
            unseen();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_F10) {
            texture();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_F11) {
            say("key F11 shift=" + event.isShiftPressed() + " y=" + scroll.getScrollY());
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int c = e.getKeyCode();
        if (c < KeyEvent.KEYCODE_F7 || c > KeyEvent.KEYCODE_F12)
            say("key " + KeyEvent.keyCodeToString(c).substring(8) + " down=" + (e.getAction() == KeyEvent.ACTION_DOWN) + " repeat=" + e.getRepeatCount()
                + " longpress=" + e.isLongPress() + " device=" + e.getDeviceId() + " source=0x" + Integer.toHexString(e.getSource()) + " fallback="
                + ((e.getFlags() & KeyEvent.FLAG_FALLBACK) != 0) + " ctrl=" + e.hasModifiers(KeyEvent.META_CTRL_ON));
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            say("joystick device=" + e.getDeviceId() + " x=" + e.getAxisValue(MotionEvent.AXIS_X) + " y=" + e.getAxisValue(MotionEvent.AXIS_Y)
                + " z=" + e.getAxisValue(MotionEvent.AXIS_Z) + " rz=" + e.getAxisValue(MotionEvent.AXIS_RZ) + " lt=" + e.getAxisValue(MotionEvent.AXIS_LTRIGGER)
                + " brake=" + e.getAxisValue(MotionEvent.AXIS_BRAKE) + " rt=" + e.getAxisValue(MotionEvent.AXIS_RTRIGGER) + " hatx="
                + e.getAxisValue(MotionEvent.AXIS_HAT_X) + " haty=" + e.getAxisValue(MotionEvent.AXIS_HAT_Y));
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        say("destroyed");
    }
}
