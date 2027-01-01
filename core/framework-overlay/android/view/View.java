// Overlay of core/framework/src/android/view/View.java (tools/build-framework.sh).
// It differs in what an invalidation tells the window, and in a child the window's partial drawing does not reach.
//  - invalidate(), invalidate(Rect), invalidate(l, t, r, b), invalidateDrawable and invalidateParent pass a rectangle up to
//    the window (meglerDirty): this view's box, the rectangle asked for (in content coordinates, as Android's), the box with
//    the drawable's bounds, or this view's box as its parent draws it. On the way up the rectangle goes through each view's
//    transform, its position and its parent's scrolling, and is clipped where a parent clips its children; a rectangle that
//    is clipped away, or a view that is not visible (Android's skipInvalidate), asks for nothing. A view with an Animation on
//    the way asks for the whole window, since its transformation is known only while it is drawn. But of a view that draws
//    through a list of its own what changed is left to the frame walk (meglerDefer, megler.Gfx.damage), as Android's
//    renderer finds it node by node: invalidated whole -- invalidate(), a rectangle round all of it, invalidateDrawable -- it
//    asks for no rectangle, and for a smaller one it asks as well (meglerInvalidate); a view hidden, transparent, out of its
//    parent or clipped off the window marks its list and has its frame a quarter of a second later (ViewRoot.scheduleFrameLater),
//    and meglerUpdateLists records nothing under a hidden or transparent view until it can be drawn again.
//  - drawFromParent skips a child whose box lies outside the canvas's clip while the window draws only part of itself.
//  - drawFromParent has the screen's canvas (megler.ViewRoot.ScreenCanvas) say the child's size while the child draws: on
//    Android a view draws into a display list of its own size (its RenderNode's RecordingCanvas, hardware acceleration
//    being on for every app written for Android 4 or later), so an onDraw or a dispatchDraw that reads canvas.getWidth()
//    and getHeight() is given the view's. Here every view draws into the one canvas of the screen, and was given the
//    screen's size: VK mp3 mod's QR scanner frame, which rounds its corners with a rounded rectangle of the canvas's size
//    and draws a marker at each corner in a layer of that size turned about its middle, rounded the screen's corners and
//    drew its markers off the screen, and made a layer of the whole screen in every frame of the camera.
//  - setScrollContainer is kept and isScrollContainer says it (the original said false whatever was set). ViewRoot asks it
//    when a window's softInputMode leaves to the system whether the keyboard resizes or pans it, as Android's window
//    manager does: a window with a scroll container is resized.
//  - meglerWillNotDraw, which the original does not have: setWillNotDraw's flag, set without calling it, for ViewGroup's
//    constructor (overlaid; see there).
//  - setRenderEffect is the view's node's (android.graphics.RenderNode, overlaid), which is drawn through it. A view with no
//    list of its own is drawn into a layer that is put onto what is under
//    it blurred (Canvas.meglerSaveLayerBlur, the shell's save_layer_blur), at the view's alpha. The original did nothing with
//    it, and Instagram's sign-up screen, pastel patches blurred into one another, was hard-edged bands.
//  - makeOptionalFitsSystemWindows is kept (ViewGroup's passes it to the children), and a view so marked that fits system
//    windows applies no insets while its window is laid out under the bars: SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
//    _LAYOUT_HIDE_NAVIGATION, or the decor not fitting (Window.meglerDecorFits), as Android's default content insets applier
//    decides (ViewRootImpl's sDefaultContentInsetsApplier). AppCompat marks its own content root so (FitWindowsLinearLayout,
//    fitsSystemWindows in its layout). The original did nothing with it, and that root kept Instagram's content off both
//    bars while Instagram, laid out under them, kept off them too: an empty band at the top and at the bottom of its feed.
//  - setRevealClip is kept, and drawFromParent clips the view to its circle, as Android's RenderNode does for a circular
//    reveal (ViewAnimationUtils, overlaid). The original did nothing with it.
//  - A view clipped to its outline and drawn through a list of its own is clipped by its own node, as Android's RenderNode
//    clips it, the outline worked out as the view's list is recorded (meglerNodeOutline); drawFromParent clipped the parent's
//    list to it, worked out before the view was drawn: a background set after the layout had no bounds yet, and WhatsApp's
//    card with its "Accept and continue" button in it was never drawn.
//  - android:transitionName is read from the layout and the style, as Android's View reads it (the table of the attributes
//    a view reads, megler.S.View, has not got it: sViewAttrs). The original knew only what setTransitionName was given, and
//    a fragment transaction given a shared element named in its layout threw "Unique transitionNames are required for all
//    sharedElements": Citymapper ended so as a place's page opened (0.1.0.690).
//
// Why. The original's invalidate asked the window to be drawn again whole, and the window cleared the screen and drew every
// view, so a blinking cursor cost a whole screen. ViewRoot (overlaid) now keeps each window's dirty rectangle and draws only
// that, as Android's software rendering does (ViewRootImpl's mDirty, invalidateChildInParent). On the phone Apktool M drew
// the whole screen in every frame because an AnimationDrawable in its closed drawer, off the screen, invalidated: on Android
// that rectangle is clipped away on its way up and nothing is drawn.
//
// And setPadding and setPaddingRelative each set the padding themselves (meglerSetPadding, as Android's internalSetPadding),
// where setPaddingRelative called setPadding: a view of an app's own that overrides setPadding to call setPaddingRelative
// called itself until the stack ran out (Avito's text field, com.avito.android.lib.design.input.Input, as its layout was
// inflated).
//
// And dispatchDetachedFromWindow leaves the view's View.animate() animation running, as Android's does; the original
// cancelled it, which told its listener the animation's end inside whatever took the view out of the window. RecyclerView's
// layout removes a stale child it has taken from its scrap (removeDetachedView) and then unscraps it (androidx's
// Recycler.tryGetViewHolderForPositionByDeadline); the item animator's listener, told the end in between, had recycled the
// child already (RecyclerView's removeAnimatingView: no longer a child, so unscrapped), and the unscrap met null. Spotify's
// Now Playing carousel, whose covers its item animator fades out through View.animate(), ended so at a track change
// (0.1.0.678).
//
// And setBackgroundDrawable, setForeground and the constructor (a layout's background) make the view the drawable's callback
// last, after its state, visibility and tint are set, as Android's do ("Set callback last, since the view may still be
// initializing"): what those do to the drawable -- a state list choosing its child, a gradient changing its colour, each of
// which invalidates itself -- reaches no view. The original made the view the callback first, and the view's
// invalidateDrawable was called from inside setBackground.
// Facebook builds its tab bar's tabs on a worker thread (a view of its own whose invalidateDrawable asserts the main thread,
// a state list for its background), and the assertion ended the app as its main tabs came up: "This operation must be run
// on UI thread." (0.1.0.681).
//
// And a view hears whether it is shown (onVisibilityAggregated) as Android's does: true as it is attached to the window
// shown, false as it is detached from it, and the subtree of a view whose visibility changes in a window told through
// dispatchVisibilityAggregated (ViewGroup: its visible children); the view's background and foreground drawables made
// visible or not by it, and ImageView's drawable (ImageView's own). It was never called: a drawable never heard that its
// view left the window. Messenger's network drawables (Facebook's AsyncDrawable) wait for setVisible(false) to let their
// pictures go and said, once collected, "wasn't hidden before it was GC'd. Please call setVisible(false, ___ ) in
// View.onDetachedFromWindow()"; Litho's LithoView takes its visibility hint from it.
// isShown is Android's too: a view without a parent is shown only as its window's root. RecyclerView takes its rows out of
// itself for each layout (detachViewFromParent), puts back those it keeps (attachViewToParent, which tells them they are shown
// again: see the overlay's ViewGroup) and removes the others (removeDetachedView). Taken out so, a row was still "shown" here,
// so it heard that it was not as it left the window, where Android tells it nothing; Litho's LithoView, told so, stops
// mounting and keeps what it has mounted (unbound) at its detach, where on Android it unmounts it. Messenger's chat list
// (0.1.0.687) lost its pictures once views heard onVisibilityAggregated.
//
// And drawFromParent asks the view's animation as Android's applyLegacyAnimation does, with the scale (getTransformation's
// three arguments, which an animation of an app's own may be written for), and takes what its listener did meanwhile: a set
// tells its listener inside that call (AnimationSet). A listener that ended the view's transition there -- androidx's
// fragments and react-native-screens end a leaving view's so, ViewGroup.endViewTransition -- has taken the view from its
// parent and from the window: it is not drawn into that parent's list any more, and no list of its own is recorded for it.
// The view keeps its animation, at its last transformation, for one frame more than it runs (Animation.getTransformation's
// mOneMoreTime) and lets go of it once that frame is drawn (ViewGroup.meglerFinishAnimating, Android's finishAnimatingView): what a
// listener does at the end comes before that. clearAnimation lets go of it by Animation.detach, a detach from the window
// without a word to it, and an animation draws its view whatever the view's visibility, as there: 4PDA hides a tab from the
// second call of its set's listener (AnimationSet), which came from none of this, and its settings stayed over what was
// opened next (megler-w10m's issue 138).
//
// And dispatchAttachedToWindow does nothing for a view attached to that window already, and detaches one attached to another
// first: each onAttachedToWindow is followed by an onDetachedFromWindow before the next, as views that set something up there
// and tear it down at their detach expect (react-native-screens' TabsContainer throws at a second setup; see the overlay's
// ViewGroup, issue #22).
//
// And startActionMode asks the view's parents, as Android's, up to the window's decor, which makes the mode (megler.ActionModes,
// which has why): it was null for every view.
//
// And a tap that begins while the one before it still looks pressed is a tap: the view is held pressed for 64 ms after a
// finger has left it, and the end of that came into the second tap, which then clicked nothing and, held, was no long press.
// Two quick taps on a key of a calculator or a PIN pad were one.
//
// And the tints of the background and the foreground have modes, are there for drawables set later, and can be taken away
// (megler.Tint).
//
// And a view that stands higher than its parent throws a shadow on it (meglerDrawShadow, by its outline; drawn before the view by
// ViewGroup.dispatchDraw, or before its own animation's picture by drawFromParent): elevation and translationZ only ordered the
// touches, and cards, buttons and bars lay flat on their pages.
//
// And the focus goes as on Android 14 (the section "focus"; megler.ViewRoot has the touch mode, a window's first focus and the
// keys that move it; FocusFinder who is next). A view that can be clicked can have the focus, out of touch mode, unless it says
// otherwise (FOCUSABLE_AUTO); one that is hidden, disabled, no longer focusable or left without a size loses it, and where the
// app is one for Android 8.1 or earlier, or a key moved the focus last, the window's first view that can have it takes it then;
// one that can have it anew tells its parents. The global listeners hear of each change once, with both views. The views an app
// names (nextFocusForward and its like), the default ones (focusedByDefault) and the groups for the keyboard are known; and
// what has the focus out of touch mode and does not show it itself is drawn with the theme's selectableItemBackground over it.
// The original gave the focus to what asked for it, never left the touch mode, and no key moved it: a keyboard, a remote or a
// controller could do nothing in an app that has no keys of its own.
//
// Everything else is the original's, unchanged.
package android.view;

import android.animation.StateListAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.Animation;
import android.view.animation.Transformation;
import java.util.ArrayList;

/**
 * A view, as Android has it: measured, laid out and drawn by its window's root (megler.ViewRoot), which draws the whole tree into one
 * bitmap with a Canvas each frame something changed. Transforms, alpha and clipping are applied by the parent as it draws its children.
 */
public class View implements Drawable.Callback, KeyEvent.Callback, android.view.accessibility.AccessibilityEventSource {
    public static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8, NO_ID = -1, FOCUSABLE = 1, NOT_FOCUSABLE = 0, FOCUSABLE_AUTO = 16;
    public static final int SYSTEM_UI_FLAG_VISIBLE = 0, SYSTEM_UI_FLAG_LOW_PROFILE = 1, SYSTEM_UI_FLAG_HIDE_NAVIGATION = 2, SYSTEM_UI_FLAG_FULLSCREEN = 4,
        SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR = 16, SYSTEM_UI_FLAG_LAYOUT_STABLE = 256, SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION = 512,
        SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN = 1024, SYSTEM_UI_FLAG_IMMERSIVE = 2048, SYSTEM_UI_FLAG_IMMERSIVE_STICKY = 4096,
        SYSTEM_UI_FLAG_LIGHT_STATUS_BAR = 8192, STATUS_BAR_HIDDEN = 1, STATUS_BAR_VISIBLE = 0, SYSTEM_UI_LAYOUT_FLAGS = 1536;
    public static final int LAYER_TYPE_NONE = 0, LAYER_TYPE_SOFTWARE = 1, LAYER_TYPE_HARDWARE = 2, HAPTIC_FEEDBACK_ENABLED = 0x10000000;
    public static final int MEASURED_SIZE_MASK = 0x00ffffff, MEASURED_STATE_MASK = 0xff000000, MEASURED_HEIGHT_STATE_SHIFT = 16, MEASURED_STATE_TOO_SMALL = 0x01000000;
    public static final int LAYOUT_DIRECTION_LTR = 0, LAYOUT_DIRECTION_RTL = 1, LAYOUT_DIRECTION_INHERIT = 2, LAYOUT_DIRECTION_LOCALE = 3;
    public static final int TEXT_ALIGNMENT_INHERIT = 0, TEXT_ALIGNMENT_GRAVITY = 1, TEXT_ALIGNMENT_TEXT_START = 2, TEXT_ALIGNMENT_TEXT_END = 3,
        TEXT_ALIGNMENT_CENTER = 4, TEXT_ALIGNMENT_VIEW_START = 5, TEXT_ALIGNMENT_VIEW_END = 6;
    public static final int TEXT_DIRECTION_INHERIT = 0, TEXT_DIRECTION_FIRST_STRONG = 1, TEXT_DIRECTION_ANY_RTL = 2, TEXT_DIRECTION_LTR = 3, TEXT_DIRECTION_RTL = 4, TEXT_DIRECTION_LOCALE = 5;
    public static final int OVER_SCROLL_ALWAYS = 0, OVER_SCROLL_IF_CONTENT_SCROLLS = 1, OVER_SCROLL_NEVER = 2;
    public static final int SCROLLBARS_INSIDE_OVERLAY = 0, SCROLLBARS_INSIDE_INSET = 0x01000000, SCROLLBARS_OUTSIDE_OVERLAY = 0x02000000, SCROLLBARS_OUTSIDE_INSET = 0x03000000,
        SCROLLBAR_POSITION_DEFAULT = 0, SCROLLBAR_POSITION_LEFT = 1, SCROLLBAR_POSITION_RIGHT = 2, SCROLL_AXIS_NONE = 0, SCROLL_AXIS_HORIZONTAL = 1, SCROLL_AXIS_VERTICAL = 2,
        SCROLL_INDICATOR_TOP = 1, SCROLL_INDICATOR_BOTTOM = 2, SCROLL_INDICATOR_LEFT = 4, SCROLL_INDICATOR_RIGHT = 8, SCROLL_INDICATOR_START = 16, SCROLL_INDICATOR_END = 32;
    public static final int FOCUS_BACKWARD = 1, FOCUS_FORWARD = 2, FOCUS_LEFT = 17, FOCUS_UP = 33, FOCUS_RIGHT = 66, FOCUS_DOWN = 130,
        FOCUSABLES_ALL = 0, FOCUSABLES_TOUCH_MODE = 1;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_AUTO = 0, IMPORTANT_FOR_ACCESSIBILITY_YES = 1, IMPORTANT_FOR_ACCESSIBILITY_NO = 2,
        IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS = 4, ACCESSIBILITY_LIVE_REGION_NONE = 0, ACCESSIBILITY_LIVE_REGION_POLITE = 1, ACCESSIBILITY_LIVE_REGION_ASSERTIVE = 2;
    public static final int IMPORTANT_FOR_AUTOFILL_AUTO = 0, IMPORTANT_FOR_AUTOFILL_YES = 1, IMPORTANT_FOR_AUTOFILL_NO = 2, IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS = 8,
        AUTOFILL_TYPE_NONE = 0, AUTOFILL_TYPE_TEXT = 1;
    public static final int DRAG_FLAG_GLOBAL = 256, SCREEN_STATE_OFF = 0, SCREEN_STATE_ON = 1, NO_ID_ = -1;
    public static final int DRAWING_CACHE_QUALITY_AUTO = 0, DRAWING_CACHE_QUALITY_LOW = 0x00080000, DRAWING_CACHE_QUALITY_HIGH = 0x00100000;
    /* What a view may be, as its drawables are given it: every combination, by android.util.StateSet's masks. */
    protected static final int[] EMPTY_STATE_SET = android.util.StateSet.get(0), WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(1),
        SELECTED_STATE_SET = android.util.StateSet.get(2), SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(3),
        FOCUSED_STATE_SET = android.util.StateSet.get(4), FOCUSED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(5),
        FOCUSED_SELECTED_STATE_SET = android.util.StateSet.get(6), FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(7),
        ENABLED_STATE_SET = android.util.StateSet.get(8), ENABLED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(9),
        ENABLED_SELECTED_STATE_SET = android.util.StateSet.get(10), ENABLED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(11),
        ENABLED_FOCUSED_STATE_SET = android.util.StateSet.get(12), ENABLED_FOCUSED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(13),
        ENABLED_FOCUSED_SELECTED_STATE_SET = android.util.StateSet.get(14), ENABLED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(15),
        PRESSED_STATE_SET = android.util.StateSet.get(16), PRESSED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(17),
        PRESSED_SELECTED_STATE_SET = android.util.StateSet.get(18), PRESSED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(19),
        PRESSED_FOCUSED_STATE_SET = android.util.StateSet.get(20), PRESSED_FOCUSED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(21),
        PRESSED_FOCUSED_SELECTED_STATE_SET = android.util.StateSet.get(22), PRESSED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(23),
        PRESSED_ENABLED_STATE_SET = android.util.StateSet.get(24), PRESSED_ENABLED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(25),
        PRESSED_ENABLED_SELECTED_STATE_SET = android.util.StateSet.get(26), PRESSED_ENABLED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(27),
        PRESSED_ENABLED_FOCUSED_STATE_SET = android.util.StateSet.get(28), PRESSED_ENABLED_FOCUSED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(29),
        PRESSED_ENABLED_FOCUSED_SELECTED_STATE_SET = android.util.StateSet.get(30), PRESSED_ENABLED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = android.util.StateSet.get(31);
    public static final android.util.Property<View, Float> ALPHA = new FloatProp("alpha") { public void setValue(View v, float f) { v.setAlpha(f); } public Float get(View v) { return v.getAlpha(); } };
    public static final android.util.Property<View, Float> TRANSLATION_X = new FloatProp("translationX") { public void setValue(View v, float f) { v.setTranslationX(f); } public Float get(View v) { return v.getTranslationX(); } };
    public static final android.util.Property<View, Float> TRANSLATION_Y = new FloatProp("translationY") { public void setValue(View v, float f) { v.setTranslationY(f); } public Float get(View v) { return v.getTranslationY(); } };
    public static final android.util.Property<View, Float> TRANSLATION_Z = new FloatProp("translationZ") { public void setValue(View v, float f) { v.setTranslationZ(f); } public Float get(View v) { return v.getTranslationZ(); } };
    public static final android.util.Property<View, Float> X = new FloatProp("x") { public void setValue(View v, float f) { v.setX(f); } public Float get(View v) { return v.getX(); } };
    public static final android.util.Property<View, Float> Y = new FloatProp("y") { public void setValue(View v, float f) { v.setY(f); } public Float get(View v) { return v.getY(); } };
    public static final android.util.Property<View, Float> Z = new FloatProp("z") { public void setValue(View v, float f) { v.setZ(f); } public Float get(View v) { return v.getZ(); } };
    public static final android.util.Property<View, Float> ROTATION = new FloatProp("rotation") { public void setValue(View v, float f) { v.setRotation(f); } public Float get(View v) { return v.getRotation(); } };
    public static final android.util.Property<View, Float> ROTATION_X = new FloatProp("rotationX") { public void setValue(View v, float f) { v.setRotationX(f); } public Float get(View v) { return v.getRotationX(); } };
    public static final android.util.Property<View, Float> ROTATION_Y = new FloatProp("rotationY") { public void setValue(View v, float f) { v.setRotationY(f); } public Float get(View v) { return v.getRotationY(); } };
    public static final android.util.Property<View, Float> SCALE_X = new FloatProp("scaleX") { public void setValue(View v, float f) { v.setScaleX(f); } public Float get(View v) { return v.getScaleX(); } };
    public static final android.util.Property<View, Float> SCALE_Y = new FloatProp("scaleY") { public void setValue(View v, float f) { v.setScaleY(f); } public Float get(View v) { return v.getScaleY(); } };
    private static abstract class FloatProp extends android.util.FloatProperty<View> { FloatProp(String n) { super(n); } }

    public interface OnTouchListener { boolean onTouch(View v, MotionEvent e); }
    public interface OnKeyListener { boolean onKey(View v, int code, KeyEvent e); }
    public interface OnClickListener { void onClick(View v); }
    public interface OnLongClickListener { boolean onLongClick(View v);
        // ---- generated by tools/compat/fillmembers.py (OnLongClickListener): the platform's members this class does not write (signatures only)
        default boolean onLongClickUseDefaultHapticFeedback(android.view.View p0) { return false; }
        // ---- end of generated members (OnLongClickListener)
    }
    public interface OnContextClickListener { boolean onContextClick(View v); }
    public interface OnGenericMotionListener { boolean onGenericMotion(View v, MotionEvent e); }
    public interface OnHoverListener { boolean onHover(View v, MotionEvent e); }
    public interface OnFocusChangeListener { void onFocusChange(View v, boolean focus); }
    public interface OnSystemUiVisibilityChangeListener { void onSystemUiVisibilityChange(int v); }
    public interface OnLayoutChangeListener { void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob); }
    public interface OnApplyWindowInsetsListener { WindowInsets onApplyWindowInsets(View v, WindowInsets i); }
    public interface OnAttachStateChangeListener { void onViewAttachedToWindow(View v); void onViewDetachedFromWindow(View v); }
    public interface OnCreateContextMenuListener { void onCreateContextMenu(ContextMenu m, View v, ContextMenu.ContextMenuInfo info); }
    public interface OnDragListener { boolean onDrag(View v, DragEvent e); }
    public interface OnScrollChangeListener { void onScrollChange(View v, int x, int y, int ox, int oy); }
    public interface OnCapturedPointerListener { boolean onCapturedPointer(View v, MotionEvent e); }
    public interface OnUnhandledKeyEventListener { boolean onUnhandledKeyEvent(View v, KeyEvent e); }
    public static class BaseSavedState extends android.view.AbsSavedState {
        public BaseSavedState(Parcelable superState) { super(superState); }
        public BaseSavedState(android.os.Parcel source) { super(source); }
        public BaseSavedState(android.os.Parcel source, ClassLoader loader) { super(source, loader); }
        public static final android.os.Parcelable.Creator<BaseSavedState> CREATOR = new android.os.Parcelable.ClassLoaderCreator<BaseSavedState>() {
            public BaseSavedState createFromParcel(android.os.Parcel in) { return new BaseSavedState(in); }
            public BaseSavedState createFromParcel(android.os.Parcel in, ClassLoader loader) { return new BaseSavedState(in, loader); }
            public BaseSavedState[] newArray(int n) { return new BaseSavedState[n]; }
        };
        // ---- generated by tools/compat/fillmembers.py (BaseSavedState): the platform's members this class does not write (signatures only)
        // ---- end of generated members (BaseSavedState)
    }
    public static class AccessibilityDelegate {
        /* (What a delegate does not write itself is the view's own: its methods …Internal, which ask no delegate.) */
        public void sendAccessibilityEvent(View h, int t) { h.sendAccessibilityEventInternal(t); }
        public boolean performAccessibilityAction(View h, int a, Bundle args) { return h.performAccessibilityActionInternal(a, args); }
        public void onInitializeAccessibilityNodeInfo(View h, AccessibilityNodeInfo i) { h.onInitializeAccessibilityNodeInfoInternal(i); }
        public void onInitializeAccessibilityEvent(View h, android.view.accessibility.AccessibilityEvent e) { h.onInitializeAccessibilityEventInternal(e); }
        public void onPopulateAccessibilityEvent(View h, android.view.accessibility.AccessibilityEvent e) { h.onPopulateAccessibilityEventInternal(e); }
        public boolean dispatchPopulateAccessibilityEvent(View h, android.view.accessibility.AccessibilityEvent e) { return h.dispatchPopulateAccessibilityEventInternal(e); }
        public boolean onRequestSendAccessibilityEvent(ViewGroup h, View c, android.view.accessibility.AccessibilityEvent e) { return h.onRequestSendAccessibilityEventInternal(c, e); }
        public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider(View h) { return null; }
        public void sendAccessibilityEventUnchecked(View h, android.view.accessibility.AccessibilityEvent e) { h.sendAccessibilityEventUncheckedInternal(e); }
        public void addExtraDataToAccessibilityNodeInfo(View h, AccessibilityNodeInfo i, String k, Bundle b) {}
        // ---- generated by tools/compat/fillmembers.py (AccessibilityDelegate): the platform's members this class does not write (signatures only)
        public android.view.accessibility.AccessibilityNodeInfo createAccessibilityNodeInfo(android.view.View p0) { return p0.createAccessibilityNodeInfoInternal(); }
        // ---- end of generated members (AccessibilityDelegate)
    }
    public static class MeasureSpec {
        public static final int UNSPECIFIED = 0, EXACTLY = 0x40000000, AT_MOST = 0x80000000;
        private static final int MODE_MASK = 0xC0000000;
        /* (An app for Android 4.2 or earlier has the two added, as they were: a size below zero runs over into the mode.) */
        public static int makeMeasureSpec(int size, int mode) { return sAddedMeasureSpecs ? size + mode : (size & ~MODE_MASK) | (mode & MODE_MASK); }
        /* (One for Android 5.1 or earlier hears of no size where there is no limit.) */
        public static int makeSafeMeasureSpec(int size, int mode) { return sUseZeroUnspecifiedMeasureSpec && mode == UNSPECIFIED ? 0 : makeMeasureSpec(size, mode); }
        public static int getMode(int spec) { return spec & MODE_MASK; }
        public static int getSize(int spec) { return spec & ~MODE_MASK; }
        public static String toString(int spec) { int m = getMode(spec); return "MeasureSpec: " + (m == EXACTLY ? "EXACTLY " : m == AT_MOST ? "AT_MOST " : "UNSPECIFIED ") + getSize(spec); }
    }

    // ---- private flags
    static final int PFLAG_FORCE_LAYOUT = 1, PFLAG_LAYOUT_REQUIRED = 2, PFLAG_DIRTY = 4, PFLAG_PRESSED = 8, PFLAG_SELECTED = 16, PFLAG_ACTIVATED = 32,
        PFLAG_FOCUSED = 64, PFLAG_HOVERED = 128, PFLAG_DRAWABLE_STATE_DIRTY = 256, PFLAG_WILL_NOT_DRAW = 512, PFLAG_HAS_PIVOT = 1024, PFLAG_PREPRESSED = 2048,
        PFLAG_CLIP_TO_OUTLINE = 4096, PFLAG_DUPLICATE_PARENT_STATE = 8192, PFLAG_SAVE_DISABLED = 16384,
        /* A frame was set; laid out since it was attached; the focus was given before the layout that was asked for. */
        PFLAG_HAS_BOUNDS = 0x8000, PFLAG_IS_LAID_OUT = 0x10000, PFLAG_WANTS_FOCUS = 0x20000,
        /* Its size is one it had measured before (measure): what is in it is measured for that size as it is laid out. */
        PFLAG_MEASURE_BEFORE_LAYOUT = 0x40000,
        /* What an app says of it to a screen reader. */
        PFLAG_ACCESSIBILITY_HEADING = 0x80000, PFLAG_SCREEN_READER_FOCUSABLE = 0x100000,
        /* The insets are on their way through it (dispatchApplyWindowInsets), and that because the app called its fitSystemWindows. */
        PFLAG_APPLYING_INSETS = 0x200000, PFLAG_FITTING_SYSTEM_WINDOWS = 0x400000,
        /* It draws itself at the strength it was given (onSetAlpha). */
        PFLAG_ALPHA_SET = 0x800000;
    /* An app for Android 8.1 or earlier: something in a window has the focus whenever something can, and what has no size can have it. */
    static boolean focusBeforeP() { return megler.Manifest.targetSdk < 28; }
    /* What the measure is for older apps, by the Android they were written for (see measure and MeasureSpec); read as the first view is made. */
    private static boolean sCompatibilityDone, sAddedMeasureSpecs, sIgnoreMeasureCache, sAlwaysRemeasureExactly;
    static boolean sUseZeroUnspecifiedMeasureSpec;
    private static void compatibility() {
        final int target = megler.Manifest.targetSdk;
        sAddedMeasureSpecs = target <= 17;
        sIgnoreMeasureCache = target < 19;
        sUseZeroUnspecifiedMeasureSpec = target < 23;
        sAlwaysRemeasureExactly = target <= 23;
        sPreserveMarginParamsInLayoutParamConversion = target >= 24;
        sBrokenWindowBackground = target < 29;
        sCompatibilityDone = true;
    }

    protected Context mContext;
    ViewGroup mParent;
    megler.ViewRoot mRoot;
    int mPrivateFlags = PFLAG_DRAWABLE_STATE_DIRTY;
    private int mID = NO_ID;
    private Object mTag;
    private SparseArray<Object> mKeyedTags;
    protected int mLeft, mTop, mRight, mBottom;
    protected int mScrollX, mScrollY;
    protected int mPaddingLeft, mPaddingTop, mPaddingRight, mPaddingBottom;
    /* The paddings asked for, as Android's: those to the left and the right as they were given (or as the background keeps clear, where none were), those at the
       start and the end (UNDEFINED_PADDING: none), and what comes of them for the view's direction, before the room of its scroll bars is added. */
    private static final int UNDEFINED_PADDING = Integer.MIN_VALUE;
    int mUserPaddingStart = UNDEFINED_PADDING, mUserPaddingEnd = UNDEFINED_PADDING;
    int mUserPaddingLeftInitial, mUserPaddingRightInitial;
    protected int mUserPaddingLeft, mUserPaddingRight, mUserPaddingBottom;
    private boolean mLeftPaddingDefined, mRightPaddingDefined;
    /* What is known of the view's directions for good (resolveRtlPropertiesIfNeeded), and what they are. */
    private static final int DIRECTION_RESOLVED = 1, TEXT_DIRECTION_RESOLVED = 2, TEXT_ALIGNMENT_RESOLVED = 4, PADDING_RESOLVED = 8, DRAWABLES_RESOLVED = 16, ALL_RESOLVED = 31;
    private int mResolved;
    private boolean mResolvedRtl;
    private int mResolvedTextDirection = TEXT_DIRECTION_FIRST_STRONG, mResolvedTextAlignment = TEXT_ALIGNMENT_GRAVITY;
    private int mBackgroundResource;
    private int mMinWidth, mMinHeight;
    private int mMeasuredWidth, mMeasuredHeight, mOldWidthSpec = Integer.MIN_VALUE, mOldHeightSpec = Integer.MIN_VALUE;
    protected ViewGroup.LayoutParams mLayoutParams;
    private int mVisibility = VISIBLE;
    private boolean mEnabled = true, mClickable, mLongClickable, mContextClickable, mFocusable, mFocusableInTouchMode, mHapticEnabled = true, mSoundEnabled = true,
        mKeepScreenOn, mFitsSystemWindows, mHasPerformedLongPress, mInLayout, mIgnoreNextUp;
    private boolean mFocusableAuto = true, mFocusedByDefault, mKeyboardCluster, mRootNamespace, mHighlightEnabled = true, mHighlightMoved;
    private int mNextClusterForward = NO_ID;
    /* What is drawn over the view while it has the focus and does not show it itself (switchDefaultFocusHighlight); and kept for the next time. */
    private Drawable mFocusHighlight, mFocusHighlightKept;
    private Drawable mBackground, mForeground;
    private megler.Tint mBackgroundTint, mForegroundTint;
    private int mForegroundGravity = Gravity.FILL;
    private float mAlpha = 1, mTranslationX, mTranslationY, mTranslationZ, mElevation, mScaleX = 1, mScaleY = 1, mRotation, mRotationX, mRotationY, mPivotX, mPivotY;
    private Matrix mMatrix, mInverse;
    private boolean mMatrixDirty = true;
    private ViewOutlineProvider mOutlineProvider = ViewOutlineProvider.BACKGROUND;
    private CharSequence mContentDescription;
    private MeglerTooltip mTooltip;
    private int mSystemUiVisibility, mLayoutDirection = LAYOUT_DIRECTION_INHERIT, mTextAlignment = TEXT_ALIGNMENT_GRAVITY, mTextDirection = TEXT_DIRECTION_INHERIT, mOverScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS,
        mImportantForAccessibility, mScrollIndicators, mLabelFor = NO_ID, mNextFocusDown = NO_ID, mNextFocusUp = NO_ID, mNextFocusLeft = NO_ID, mNextFocusRight = NO_ID, mNextFocusForward = NO_ID;
    private boolean mVerticalScrollBar, mHorizontalScrollBar, mVerticalFades, mHorizontalFades;
    private int mScrollBarStyle, mScrollBarPosition;
    /** Its scroll bars and fading edges, where it has asked for any: nearly no view has. */
    private MeglerEdges mEdges;
    int mWindowAttachCount;
    private Animation mAnimation;
    boolean mAnimationStarted;                      /* (Android's PFLAG_ANIMATION_STARTED: from onAnimationStart to onAnimationEnd) */
    /** Megler: the group this view was taken out of, which draws it still (ViewGroup.mDisappearingChildren); null for any other. */
    ViewGroup mMeglerLeaves;
    private final Transformation mAnimTx = new Transformation();
    private ViewPropertyAnimator mAnimator;
    private StateListAnimator mStateListAnimator;
    private int[] mDrawableState;
    private TouchDelegate mTouchDelegate;
    private AccessibilityDelegate mAccessibilityDelegate;
    private ViewTreeObserver mFloatingObserver;
    private WindowInsets mLastInsets;
    private Rect mClipBounds;
    private float[] mRevealClip;                   /* setRevealClip's circle: its centre and radius, or null */
    private int mLayerType;
    private Paint mLayerPaint;
    private android.graphics.RenderEffect mRenderEffect;
    private String mTransitionName;
    private Object mAutofillHints;

    // ---- listeners
    private OnTouchListener mOnTouch;
    private OnKeyListener mOnKey;
    OnClickListener mOnClick;
    private OnLongClickListener mOnLongClick;
    private OnContextClickListener mOnContextClick;
    private OnGenericMotionListener mOnGeneric;
    private OnHoverListener mOnHover;
    private OnFocusChangeListener mOnFocusChange;
    private OnApplyWindowInsetsListener mOnApplyInsets;
    private OnScrollChangeListener mOnScrollChange;
    private OnSystemUiVisibilityChangeListener mOnSystemUi;
    private OnCreateContextMenuListener mOnContextMenu;
    private OnDragListener mOnDrag;
    private ArrayList<OnLayoutChangeListener> mOnLayoutChange;
    private ArrayList<OnAttachStateChangeListener> mOnAttach;
    private ArrayList<OnUnhandledKeyEventListener> mOnUnhandledKey;

    // ---- construction
    public View(Context c) {
        mContext = c;
        if (c == null) throw new NullPointerException("Context must not be null");
        if (!sCompatibilityDone) compatibility();
    }
    public View(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public View(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public View(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(c);
        if (attrs == null && defStyleAttr == 0 && defStyleRes == 0) return;
        TypedArray a = c.obtainStyledAttributes(attrs, sViewAttrs, defStyleAttr, defStyleRes);
        try { readViewAttributes(a); } finally { a.recycle(); }
    }
    /* The attributes a view reads: the platform's own table of them, with those that are not public. (android:enabled is none of them: a text's alone, TextView.) */
    private static final int[] sViewAttrs = com.android.internal.R.styleable.View;
    /*
     * What Android's constructor gives the view by a setter it is given so here, in the same order: a class of an app's may have one of its own, and hears of
     * what its layout says as of anything else. Signal's bubble of a message (ConversationItemBodyBubble) makes the drawable it draws with in its own
     * setBackground, which its layout's background brings about; the background went into the field here, and every chat ended the app (megler-reports' 384
     * and 385): the bubble's exception cut the layout of the list short, and the list's next change met a layout that had never ended.
     */
    private void readViewAttributes(TypedArray a) {
        int pad = -1, pl = -1, pt = -1, pr = -1, pb = -1, ph = -1, pv = -1, ps = Integer.MIN_VALUE, pe = Integer.MIN_VALUE;
        float tx = 0, ty = 0, tz = 0, up = 0, rot = 0, rx = 0, ry = 0, sx = 1, sy = 1;
        int x = 0, y = 0, over = mOverScrollMode;
        boolean edges = false, placed = false, container = false;
        Drawable background = null;
        /* (An app older than Android 6 has a foreground on a FrameLayout alone.) */
        final boolean fore = megler.Manifest.targetSdk >= android.os.Build.VERSION_CODES.M || this instanceof android.widget.FrameLayout;
        for (int i = 0, n = a.getIndexCount(); i < n; i++) {
            int at = a.getIndex(i);
            switch (at) {
            case com.android.internal.R.styleable.View_id: mID = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_tag: mTag = a.getText(at); break;
            case com.android.internal.R.styleable.View_background: background = a.getDrawable(at); break;
            case com.android.internal.R.styleable.View_padding: pad = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingLeft: pl = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingTop: pt = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingRight: pr = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingBottom: pb = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingStart: ps = a.getDimensionPixelSize(at, Integer.MIN_VALUE); break;
            case com.android.internal.R.styleable.View_paddingEnd: pe = a.getDimensionPixelSize(at, Integer.MIN_VALUE); break;
            case com.android.internal.R.styleable.View_paddingHorizontal: ph = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_paddingVertical: pv = a.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.View_visibility: { int v = a.getInt(at, 0); mVisibility = v == 1 ? INVISIBLE : v == 2 ? GONE : VISIBLE; break; }
            case com.android.internal.R.styleable.View_alpha: setAlpha(a.getFloat(at, 1)); break;
            case com.android.internal.R.styleable.View_nestedScrollingEnabled: setNestedScrollingEnabled(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_clickable: mClickable = a.getBoolean(at, false); break;
            case com.android.internal.R.styleable.View_longClickable: mLongClickable = a.getBoolean(at, false); break;
            case com.android.internal.R.styleable.View_contextClickable: mContextClickable = a.getBoolean(at, false); break;
            case com.android.internal.R.styleable.View_focusable: {
                android.util.TypedValue v = a.peekValue(at);
                int f = v == null ? FOCUSABLE_AUTO : v.type == android.util.TypedValue.TYPE_INT_BOOLEAN ? v.data != 0 ? FOCUSABLE : NOT_FOCUSABLE : v.data;
                mFocusableAuto = (f & FOCUSABLE_AUTO) != 0;
                mFocusable = (f & FOCUSABLE) != 0;
                break;
            }
            case com.android.internal.R.styleable.View_focusableInTouchMode: if (a.getBoolean(at, false)) { mFocusableAuto = false; mFocusable = mFocusableInTouchMode = true; } break;
            case com.android.internal.R.styleable.View_focusedByDefault: setFocusedByDefault(a.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.View_defaultFocusHighlightEnabled: setDefaultFocusHighlightEnabled(a.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.View_keyboardNavigationCluster: setKeyboardNavigationCluster(a.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.View_nextClusterForward: mNextClusterForward = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_nextFocusForward: mNextFocusForward = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_minWidth: mMinWidth = a.getDimensionPixelSize(at, 0); break;
            case com.android.internal.R.styleable.View_minHeight: mMinHeight = a.getDimensionPixelSize(at, 0); break;
            case com.android.internal.R.styleable.View_translationX: tx = a.getDimension(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_translationY: ty = a.getDimension(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_translationZ: tz = a.getDimension(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_elevation: up = a.getDimension(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_outlineAmbientShadowColor: setOutlineAmbientShadowColor(a.getColor(at, 0xFF000000)); break;
            case com.android.internal.R.styleable.View_outlineSpotShadowColor: setOutlineSpotShadowColor(a.getColor(at, 0xFF000000)); break;
            case com.android.internal.R.styleable.View_rotation: rot = a.getFloat(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_rotationX: rx = a.getFloat(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_rotationY: ry = a.getFloat(at, 0); placed = true; break;
            case com.android.internal.R.styleable.View_scaleX: sx = a.getFloat(at, 1); placed = true; break;
            case com.android.internal.R.styleable.View_scaleY: sy = a.getFloat(at, 1); placed = true; break;
            case com.android.internal.R.styleable.View_transformPivotX: setPivotX(a.getDimension(at, 0)); break;
            case com.android.internal.R.styleable.View_transformPivotY: setPivotY(a.getDimension(at, 0)); break;
            case com.android.internal.R.styleable.View_contentDescription: setContentDescription(a.getString(at)); break;
            case com.android.internal.R.styleable.View_tooltipText: setTooltipText(a.getText(at)); break;
            case com.android.internal.R.styleable.View_pointerIcon: {
                final int icon = a.getResourceId(at, 0), type = a.getInt(at, 1 /* PointerIcon.TYPE_NOT_SPECIFIED */);
                if (icon != 0) setPointerIcon(PointerIcon.load(mContext.getResources(), icon));
                else if (type != 1) setPointerIcon(PointerIcon.getSystemIcon(mContext, type));
                break;
            }
            case com.android.internal.R.styleable.View_accessibilityHeading: setAccessibilityHeading(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_accessibilityPaneTitle: setAccessibilityPaneTitle(a.getString(at)); break;
            case com.android.internal.R.styleable.View_accessibilityLiveRegion: setAccessibilityLiveRegion(a.getInt(at, ACCESSIBILITY_LIVE_REGION_NONE)); break;
            case com.android.internal.R.styleable.View_accessibilityTraversalBefore: setAccessibilityTraversalBefore(a.getResourceId(at, NO_ID)); break;
            case com.android.internal.R.styleable.View_accessibilityTraversalAfter: setAccessibilityTraversalAfter(a.getResourceId(at, NO_ID)); break;
            case com.android.internal.R.styleable.View_accessibilityDataSensitive: setAccessibilityDataSensitive(a.getInt(at, 0)); break;
            case com.android.internal.R.styleable.View_allowClickWhenDisabled: setAllowClickWhenDisabled(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_forceHasOverlappingRendering: forceHasOverlappingRendering(a.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.View_importantForAutofill: setImportantForAutofill(a.getInt(at, IMPORTANT_FOR_AUTOFILL_AUTO)); break;
            case com.android.internal.R.styleable.View_importantForContentCapture: setImportantForContentCapture(a.getInt(at, 0)); break;
            case com.android.internal.R.styleable.View_isCredential: setIsCredential(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_preferKeepClear: setPreferKeepClear(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_autoHandwritingEnabled: setAutoHandwritingEnabled(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_autofillHints: setAutofillHints(autofillHints(a, at)); break;
            case com.android.internal.R.styleable.View_screenReaderFocusable: setScreenReaderFocusable(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_foreground: if (fore) setForeground(a.getDrawable(at)); break;
            case com.android.internal.R.styleable.View_stateListAnimator: { int r = a.getResourceId(at, 0); if (r != 0) setStateListAnimator(android.animation.AnimatorInflater.loadStateListAnimator(mContext, r)); break; }
            case com.android.internal.R.styleable.View_foregroundGravity: if (fore) setForegroundGravity(a.getInt(at, Gravity.NO_GRAVITY)); break;
            case com.android.internal.R.styleable.View_foregroundTint: if (fore) setForegroundTintList(a.getColorStateList(at)); break;
            case com.android.internal.R.styleable.View_foregroundTintMode: if (fore) setForegroundTintBlendMode(Drawable.parseBlendMode(a.getInt(at, -1), null)); break;
            case com.android.internal.R.styleable.View_backgroundTint: backgroundTint().colours(a.getColorStateList(at)); break;
            case com.android.internal.R.styleable.View_backgroundTintMode: backgroundTint().mode(Drawable.parseBlendMode(a.getInt(at, -1), null)); break;
            case com.android.internal.R.styleable.View_fitsSystemWindows: mFitsSystemWindows = a.getBoolean(at, false); break;
            case com.android.internal.R.styleable.View_clipToOutline: setClipToOutline(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_keepScreenOn: mKeepScreenOn = a.getBoolean(at, false); break;
            case com.android.internal.R.styleable.View_soundEffectsEnabled: mSoundEnabled = a.getBoolean(at, true); break;
            case com.android.internal.R.styleable.View_hapticFeedbackEnabled: mHapticEnabled = a.getBoolean(at, true); break;
            case com.android.internal.R.styleable.View_saveEnabled: if (!a.getBoolean(at, true)) mPrivateFlags |= PFLAG_SAVE_DISABLED; break;
            case com.android.internal.R.styleable.View_duplicateParentState: if (a.getBoolean(at, false)) mPrivateFlags |= PFLAG_DUPLICATE_PARENT_STATE; break;
            case com.android.internal.R.styleable.View_textAlignment: mTextAlignment = a.getInt(at, TEXT_ALIGNMENT_GRAVITY); break;      // (a parent's only where it says "inherit")
            case com.android.internal.R.styleable.View_transitionName: mTransitionName = a.getString(at); break;
            case com.android.internal.R.styleable.View_layerType: setLayerType(a.getInt(at, LAYER_TYPE_NONE), null); break;
            case com.android.internal.R.styleable.View_isScrollContainer: container = true; if (a.getBoolean(at, false)) setScrollContainer(true); break;
            case com.android.internal.R.styleable.View_labelFor: setLabelFor(a.getResourceId(at, NO_ID)); break;
            case com.android.internal.R.styleable.View_filterTouchesWhenObscured: setFilterTouchesWhenObscured(a.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.View_layoutDirection: mLayoutDirection = a.getInt(at, LAYOUT_DIRECTION_INHERIT); break;
            case com.android.internal.R.styleable.View_textDirection: mTextDirection = a.getInt(at, 0); break;
            case com.android.internal.R.styleable.View_overScrollMode: over = a.getInt(at, OVER_SCROLL_IF_CONTENT_SCROLLS); break;
            case com.android.internal.R.styleable.View_importantForAccessibility: setImportantForAccessibility(a.getInt(at, IMPORTANT_FOR_ACCESSIBILITY_AUTO)); break;
            case com.android.internal.R.styleable.View_scrollX: x = a.getDimensionPixelOffset(at, 0); break;
            case com.android.internal.R.styleable.View_scrollY: y = a.getDimensionPixelOffset(at, 0); break;
            case com.android.internal.R.styleable.View_scrollbars: { int s = a.getInt(at, 0); mHorizontalScrollBar = (s & 0x100) != 0; mVerticalScrollBar = (s & 0x200) != 0; edges |= s != 0; break; }
            case com.android.internal.R.styleable.View_scrollbarStyle: mScrollBarStyle = a.getInt(at, SCROLLBARS_INSIDE_OVERLAY); break;
            case com.android.internal.R.styleable.View_verticalScrollbarPosition: mScrollBarPosition = a.getInt(at, SCROLLBAR_POSITION_DEFAULT); break;
            case com.android.internal.R.styleable.View_scrollIndicators: mScrollIndicators = a.getInt(at, 0); break;
            case com.android.internal.R.styleable.View_fadingEdge: if (megler.Manifest.targetSdk >= android.os.Build.VERSION_CODES.ICE_CREAM_SANDWICH) break;    /* (and for an older app as the next) */
            case com.android.internal.R.styleable.View_requiresFadingEdge: { int f = a.getInt(at, 0); mHorizontalFades = (f & 0x1000) != 0; mVerticalFades = (f & 0x2000) != 0; edges |= f != 0; break; }
            case com.android.internal.R.styleable.View_nextFocusDown: mNextFocusDown = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_nextFocusUp: mNextFocusUp = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_nextFocusLeft: mNextFocusLeft = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_nextFocusRight: mNextFocusRight = a.getResourceId(at, NO_ID); break;
            case com.android.internal.R.styleable.View_onClick: {
                final String handler = a.getString(at);
                if (handler != null) setOnClickListener(new DeclaredOnClickListener(this, handler));
                break;
            }
            case com.android.internal.R.styleable.View_outlineProvider: { int o = a.getInt(at, 0); setOutlineProvider(o == 1 ? null : o == 2 ? ViewOutlineProvider.BOUNDS : o == 3 ? ViewOutlineProvider.PADDED_BOUNDS : ViewOutlineProvider.BACKGROUND); break; }
            }
        }
        if (edges) mEdges = new MeglerEdges(this, a);
        if (mFocusableAuto) mFocusable = mClickable;
        /* (One for all, and else one for both sides, goes before a side's own, and those before what the background keeps clear.) */
        if (pad >= 0) ph = pv = pad;
        if (ph >= 0) pl = pr = ph;
        if (pv >= 0) pt = pb = pv;
        setOverScrollMode(over);
        mUserPaddingStart = ps;
        mUserPaddingEnd = pe;
        if (background != null) setBackground(background);
        mLeftPaddingDefined = pl >= 0;
        mRightPaddingDefined = pr >= 0;
        if (isRtlCompatibilityMode()) {
            /* (No directions: the start is the left and the end the right where those are not given.) */
            if (pl < 0 && ps != UNDEFINED_PADDING) pl = ps;
            if (pr < 0 && pe != UNDEFINED_PADDING) pr = pe;
        }
        if (pl >= 0) mUserPaddingLeftInitial = pl;
        if (pr >= 0) mUserPaddingRightInitial = pr;
        internalSetPadding(mUserPaddingLeftInitial, pt >= 0 ? pt : mPaddingTop, mUserPaddingRightInitial, pb >= 0 ? pb : mPaddingBottom);
        if (x != 0 || y != 0) scrollTo(x, y);
        mMatrixDirty = true;
        if (placed) {
            setTranslationX(tx);
            setTranslationY(ty);
            setTranslationZ(tz);
            setElevation(up);
            setRotation(rot);
            setRotationX(rx);
            setRotationY(ry);
            setScaleX(sx);
            setScaleY(sy);
        }
        if (!container && mVerticalScrollBar) setScrollContainer(true);
    }
    /* android:autofillHints: an array of texts, or one text with commas. */
    private String[] autofillHints(TypedArray a, int at) {
        CharSequence[] raw = null;
        String one = null;
        if (a.getType(at) == android.util.TypedValue.TYPE_REFERENCE) {
            try { raw = a.getTextArray(at); } catch (Resources.NotFoundException e) { one = getResources().getString(a.getResourceId(at, 0)); }
        } else one = a.getString(at);
        if (raw == null) {
            if (one == null) throw new IllegalArgumentException("Could not resolve autofillHints");
            raw = one.split(",");
        }
        final String[] hints = new String[raw.length];
        for (int i = 0; i < hints.length; i++) hints[i] = raw[i].toString().trim();
        return hints;
    }
    private static final class DeclaredOnClickListener implements OnClickListener {
        private final View mHost; private final String mName; private java.lang.reflect.Method mMethod; private Context mCtx;
        DeclaredOnClickListener(View host, String name) { mHost = host; mName = name; }
        public void onClick(View v) {
            if (mMethod == null) {
                for (Context c = mHost.getContext(); c != null; c = c instanceof android.content.ContextWrapper ? ((android.content.ContextWrapper) c).getBaseContext() : null) {
                    try { mMethod = c.getClass().getMethod(mName, View.class); mCtx = c; break; } catch (NoSuchMethodException e) {}
                    if (!(c instanceof android.content.ContextWrapper) || ((android.content.ContextWrapper) c).getBaseContext() == c) break;
                }
                if (mMethod == null) throw new IllegalStateException("Could not find method " + mName + "(View) in a parent or ancestor Context for android:onClick attribute");
            }
            try { mMethod.invoke(mCtx, v); } catch (Exception e) { throw new IllegalStateException("Could not execute method for android:onClick", e); }
        }
    }

    // ---- identity and tags
    public Context getContext() { return mContext; }
    public Resources getResources() { return mContext.getResources(); }
    public int getId() { return mID; }
    public void setId(int id) { mID = id; }
    public static int generateViewId() { return megler.ViewRoot.nextViewId(); }
    public Object getTag() { return mTag; }
    public void setTag(Object t) { mTag = t; }
    public Object getTag(int key) { return mKeyedTags == null ? null : mKeyedTags.get(key); }
    /** trace-views (megler.DecorView): the classes of the view's tags, " tags=" and each, or nothing; a fragment's view carries its fragment. */
    public String meglerTagsText() {
        StringBuilder b = new StringBuilder();
        if (mTag != null) b.append(' ').append(mTag.getClass().getName());
        for (int i = 0; mKeyedTags != null && i < mKeyedTags.size(); i++) {
            Object t = mKeyedTags.valueAt(i);
            b.append(' ').append(Integer.toHexString(mKeyedTags.keyAt(i))).append('=').append(t != null ? t.getClass().getName() : "null");
        }
        return b.length() == 0 ? "" : " tags=" + b.toString().trim();
    }
    public void setTag(int key, Object t) { if (mKeyedTags == null) mKeyedTags = new SparseArray<>(); mKeyedTags.put(key, t); }
    public final <T extends View> T findViewById(int id) { return id == NO_ID ? null : findViewTraversal(id); }
    public final <T extends View> T requireViewById(int id) { T v = findViewById(id); if (v == null) throw new IllegalArgumentException("ID does not reference a View inside this View"); return v; }
    @SuppressWarnings("unchecked") protected <T extends View> T findViewTraversal(int id) { return id == mID ? (T) this : null; }
    public final <T extends View> T findViewWithTag(Object tag) { return tag == null ? null : findViewWithTagTraversal(tag); }
    @SuppressWarnings("unchecked") protected <T extends View> T findViewWithTagTraversal(Object tag) { return tag.equals(mTag) ? (T) this : null; }
    public void findViewsWithText(ArrayList<View> out, CharSequence text, int flags) {
        if ((flags & 2) != 0 && mContentDescription != null && text != null && mContentDescription.toString().toLowerCase().contains(text.toString().toLowerCase())) out.add(this);
    }
    public String getTransitionName() { return mTransitionName; }
    public void setTransitionName(String n) { mTransitionName = n; }
    @Override public String toString() {
        StringBuilder b = new StringBuilder(getClass().getName()).append('{').append(Integer.toHexString(System.identityHashCode(this)));
        b.append(mVisibility == VISIBLE ? " V" : mVisibility == INVISIBLE ? " I" : " G").append(' ').append(mLeft).append(',').append(mTop).append('-').append(mRight).append(',').append(mBottom);
        if (mID != NO_ID) b.append(" #").append(Integer.toHexString(mID));
        return b.append('}').toString();
    }

    // ---- hierarchy
    /* the window is the parent only of its own root view (a removed view that still remembers the window has none) */
    public final ViewParent getParent() { return mParent != null ? mParent : mRoot != null && mRoot.getView() == this ? mRoot : null; }
    public View getRootView() { View v = this; while (v.mParent != null) v = v.mParent; return v; }
    public boolean isAttachedToWindow() { return mRoot != null; }
    /* (Android's: laid out once since it was attached; a layout asked for since does not change that. Its layout is good until then.) */
    public boolean isLaidOut() { return (mPrivateFlags & PFLAG_IS_LAID_OUT) != 0; }
    boolean isLayoutValid() { return (mPrivateFlags & (PFLAG_IS_LAID_OUT | PFLAG_FORCE_LAYOUT)) == PFLAG_IS_LAID_OUT; }
    public android.os.IBinder getWindowToken() { return mRoot == null ? null : mRoot.token(); }
    public android.os.IBinder getApplicationWindowToken() { return getWindowToken(); }
    public Display getDisplay() { return mRoot == null ? null : ((WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay(); }
    /* Megler: the window's, while the view is attached to one (megler.ViewRoot.windowId); null otherwise, as on Android. */
    public WindowId getWindowId() { return mRoot == null ? null : mRoot.windowId(); }
    public ViewTreeObserver getViewTreeObserver() {
        if (mRoot != null) return mRoot.observer();
        if (mFloatingObserver == null) mFloatingObserver = new ViewTreeObserver();
        return mFloatingObserver;
    }
    public Handler getHandler() { return mRoot != null ? mRoot.handler() : null; }
    private Handler anyHandler() { Handler h = getHandler(); return h != null ? h : megler.ViewRoot.mainHandler(); }
    /*
     * What is posted to a view that is in no window waits until it is, as Android's HandlerActionQueue has it: a task and its delay, which begins then. An
     * activity's onCreate posts so what needs its views' sizes; the task is run once they have been attached and laid out (megler.ViewRoot.layoutComes).
     * It was run at once, whether the view ever came into a window or not.
     */
    private ArrayList<Object[]> mRunQueue;
    private void runLater(Runnable r, long ms) { synchronized (this) { if (mRunQueue == null) mRunQueue = new ArrayList<>(4); mRunQueue.add(new Object[] { r, ms }); } }
    public boolean post(Runnable r) {
        if (megler.ViewRoot.sWatchPosts) megler.ViewRoot.posted(r);
        final Handler h = getHandler();
        if (h != null) return h.post(r);
        runLater(r, 0);
        return true;
    }
    public boolean postDelayed(Runnable r, long ms) {
        final Handler h = getHandler();
        if (h != null) return h.postDelayed(r, ms);
        runLater(r, ms);
        return true;
    }
    public void postOnAnimation(Runnable r) {
        if (mRoot != null) Choreographer.getMainThreadInstance().postCallback(Choreographer.CALLBACK_ANIMATION, r, null); else runLater(r, 0);
    }
    public void postOnAnimationDelayed(Runnable r, long ms) {
        if (mRoot != null) Choreographer.getMainThreadInstance().postCallbackDelayed(Choreographer.CALLBACK_ANIMATION, r, null, ms); else runLater(r, ms);
    }
    public boolean removeCallbacks(Runnable r) {
        if (r == null) return true;
        anyHandler().removeCallbacks(r);
        Choreographer.getMainThreadInstance().removeCallbacks(Choreographer.CALLBACK_ANIMATION, r, null);
        synchronized (this) { if (mRunQueue != null) for (int i = mRunQueue.size() - 1; i >= 0; i--) if (mRunQueue.get(i)[0] == r) mRunQueue.remove(i); }
        return true;
    }

    /** For megler.ViewRoot: the tree is in a window now / no longer. */
    public final void meglerAttach(megler.ViewRoot root) { dispatchAttachedToWindow(root, VISIBLE); }
    public final void meglerDetach() { dispatchDetachedFromWindow(); }
    void dispatchAttachedToWindow(megler.ViewRoot root, int visibility) {
        /* Attached already: not again (its onAttachedToWindow and listeners would hear a second attach without a detach between);
           attached to another window: detached from that one first. (ViewGroup goes on to its children, each of which says so
           for itself.) */
        if (mRoot == root) return;
        if (mRoot != null) dispatchDetachedFromWindow();
        mRoot = root;
        if (mLayoutParams != null) mLayoutParams.resolveLayoutDirection(getLayoutDirection());
        mWindowAttachCount++;
        mPrivateFlags |= PFLAG_DRAWABLE_STATE_DIRTY;
        if (mFloatingObserver != null) { root.observer().merge(mFloatingObserver); mFloatingObserver = null; }
        if (mRunQueue != null) {
            final ArrayList<Object[]> waited;
            synchronized (this) { waited = mRunQueue; mRunQueue = null; }
            for (Object[] w : waited) root.handler().postDelayed((Runnable) w[0], (Long) w[1]);
        }
        onAttachedToWindow();
        if (mOnAttach != null) for (OnAttachStateChangeListener l : new ArrayList<>(mOnAttach)) l.onViewAttachedToWindow(this);
        // (Each view of the subtree hears it at its own attach, as on Android; one that comes into a hidden window when that is shown.)
        if (!root.hidden()) {
            onWindowVisibilityChanged(VISIBLE);
            if (isShown()) onVisibilityAggregated(true);
        }
        // (Itself, and not dispatchVisibilityChanged: each view under it hears its own. `visibility`: the least shown of it and those over it.)
        onVisibilityChanged(this, visibility);
        if (mPrivateFlags != 0 && (mPrivateFlags & PFLAG_DRAWABLE_STATE_DIRTY) != 0) refreshDrawableState();
        if (mKeepScreenOn) root.keepScreenOn(true);
        if (mSystemUiVisibility != 0) root.systemUiChanged();
        if (mOverlay != null) mOverlay.meglerAttached(root);
    }
    /** Megler: while a window that is still to be seen going is taken away: its views, whose lists are let go once it has gone (megler.ViewRoot). */
    public static ArrayList<View> sMeglerKept;
    public final void meglerLetGo() { if (mRoot == null && mMeglerNode != null) mMeglerNode.discardDisplayList(); }
    void dispatchDetachedFromWindow() {
        if (mRoot == null) return;                  /* never attached (or already detached): listeners must not hear a second detach */
        // Megler: its display list let go; recorded again if it is drawn again
        if (mMeglerNode != null) { if (sMeglerKept != null) sMeglerKept.add(this); else mMeglerNode.discardDisplayList(); }
        mMeglerListValid = false;
        stopNestedScroll();
        if (mSystemUiVisibility != 0) mRoot.systemUiLater();        /* (once it is out of its parent) */
        if (mOverlay != null) mOverlay.meglerDetached();
        if (mTooltip != null) mTooltip.hide();
        // (Its View.animate() animation runs on, as on Android: see the top of this file.)
        if (!mRoot.hidden()) {              /* (in a hidden window it has heard so already) */
            onWindowVisibilityChanged(GONE);
            if (isShown()) onVisibilityAggregated(false);
        }
        onDetachedFromWindow();
        onDetachedFromWindowInternal();
        if (mOnAttach != null) for (OnAttachStateChangeListener l : new ArrayList<>(mOnAttach)) l.onViewDetachedFromWindow(this);
        if (mRoot != null) mRoot.meglerFocusGone(this);
        mRoot = null;
        mPrivateFlags &= ~PFLAG_IS_LAID_OUT;
        mTemporarilyDetached = false;       /* (for good now) */
    }
    /** As Android's, its drawables are at once what the view's state says: nothing is still coming in, or turning, as a view appears. */
    protected void onAttachedToWindow() {
        mMeglerAttaching = true;
        try { jumpDrawablesToCurrentState(); } finally { mMeglerAttaching = false; }
    }
    boolean mMeglerAttaching;               /* (a group's children do it for themselves as each is attached) */
    protected void onDetachedFromWindow() {}
    /** What a class of the platform's does as its view goes, whatever an app's class over it does in onDetachedFromWindow. */
    protected void onDetachedFromWindowInternal() {
        mAnimation = null;                  /* (its listener hears nothing) */
        mPrivateFlags &= ~PFLAG_PREPRESSED;
        removeCallbacks(mPendingTap);
        removeCallbacks(mPendingLongPress);
        removeCallbacks(mPendingClick);
        removeCallbacks(mUnsetPressed);
        if (isPressed()) setPressed(false);
        if (isHovered()) setHovered(false);
        mHasPerformedLongPress = false;
        mFingerDown = false;
    }
    /* (The scroll bars show for a moment as the view comes, longer than after a scroll.) */
    protected void onWindowVisibilityChanged(int v) { if (v == VISIBLE && mEdges != null) awakenScrollBars(mEdges.delay * 4, true); }
    public int getWindowVisibility() { return mRoot != null && !mRoot.hidden() ? VISIBLE : GONE; }
    private boolean mRevealOnFocusHint = true;
    public final void setRevealOnFocusHint(boolean h) { mRevealOnFocusHint = h; }
    public final boolean getRevealOnFocusHint() { return mRevealOnFocusHint; }
    public void onWindowFocusChanged(boolean f) {
        /* (What a finger or a key holds in a window that is not the first any more is let go of, and is no long press.) */
        if (!f) {
            if (isPressed()) setPressed(false);
            mFingerDown = false;
            removeCallbacks(mPendingLongPress);
            noTap();
            if (mTooltip != null) mTooltip.hide();
            onFocusLost();
        }
        refreshDrawableState();
    }
    public void dispatchWindowFocusChanged(boolean f) { onWindowFocusChanged(f); }
    public boolean hasWindowFocus() { return mRoot != null && mRoot.hasWindowFocus(); }
    /* Whether the view is shown, said as it changes: its background's and foreground's drawables made visible or not, as Android's. */
    public void onVisibilityAggregated(boolean v) {
        if (mBackground != null && v != mBackground.isVisible()) mBackground.setVisible(v, false);
        if (mFocusHighlight != null && v != mFocusHighlight.isVisible()) mFocusHighlight.setVisible(v, false);
        if (mForeground != null && v != mForeground.isVisible()) mForeground.setVisible(v, false);
    }
    /* Android's: a view told whether it is shown now, when it is visible itself or told it is not; ViewGroup tells its visible children. */
    boolean dispatchVisibilityAggregated(boolean isVisible) {
        final boolean thisVisible = getVisibility() == VISIBLE;
        if (thisVisible || !isVisible) onVisibilityAggregated(isVisible);
        return thisVisible && isVisible;
    }
    /** For megler.ViewRoot: the window is seen no more, or again, its views attached all the while; hidden, it keeps nothing it was drawn with. */
    public final void meglerWindowShown(boolean shown) {
        dispatchWindowVisibilityChanged(shown ? VISIBLE : GONE);
        dispatchVisibilityAggregated(shown);
        if (!shown) destroyHardwareResources();
    }
    /* Android's: what the view was drawn with is let go, its display list among it; recorded again once it is drawn again. */
    protected void destroyHardwareResources() {
        if (mMeglerNode != null) mMeglerNode.discardDisplayList();
        mMeglerListValid = false;
    }
    protected void onVisibilityChanged(View changed, int v) {}
    public void dispatchVisibilityChanged(View changed, int v) { onVisibilityChanged(changed, v); }
    public void dispatchWindowVisibilityChanged(int v) { onWindowVisibilityChanged(v); }
    public void addOnAttachStateChangeListener(OnAttachStateChangeListener l) { if (mOnAttach == null) mOnAttach = new ArrayList<>(); mOnAttach.add(l); }
    public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l) { if (mOnAttach != null) mOnAttach.remove(l); }
    protected int getWindowAttachCount() { return mWindowAttachCount; }
    protected void onFinishInflate() {}
    protected void onFinishInflateMegler() { onFinishInflate(); }

    // ---- visibility and state
    public int getVisibility() { return mVisibility; }
    public void setVisibility(int v) {
        if (mVisibility == v) return;
        int old = mVisibility;
        mVisibility = v;
        if (v == VISIBLE) meglerSubtreeShown();
        // (Something has come into sight, which may have what can take the focus in it, if nothing has it.)
        if (v == VISIBLE && hasSize()) meglerFocusAvailable();
        if (v == GONE || old == GONE) requestLayout();
        // (Not the window's root for being invisible alone, as on Android.)
        if ((v == GONE || v == INVISIBLE && getRootView() != this) && hasFocus()) meglerGiveUpFocus();
        invalidateParent();
        if (mParent != null) mParent.onChildVisibilityChanged(this, old, v);
        // (In a window alone, as Android's setFlags has it; one that is not hears it as it comes into one, dispatchAttachedToWindow. Excel's command palette hides itself in its onFinishInflate, before it
        // knows its own parts, which its onVisibilityChanged asks after: heard there, it ended the app as the keyboard opened.)
        if (mRoot != null) dispatchVisibilityChanged(this, v);
        if (mRoot != null && mRoot.systemUi() != 0 | mSystemUiVisibility != 0) mRoot.systemUiChanged();
        // In a window, where the parent is shown (or as the window's root): the subtree hears whether it is shown now (as
        // Android's setFlags). Not a view out of its parent for a while (RecyclerView's scrap): it hears it once it is back.
        if (mRoot != null && (mParent != null ? mParent.isShown() : mRoot.getView() == this)) dispatchVisibilityAggregated(v == VISIBLE);
    }
    /** Shown or not and nothing else of it: a view that is on its way out is drawn to the end of its transition, though it is gone already. */
    public void setTransitionVisibility(int v) { if (v != mVisibility) { mVisibility = v; if (v == VISIBLE) meglerSubtreeShown(); invalidateParent(); } }
    /* Android's: visible up to the window's root. A view without a parent is shown only as the root of its window: one taken
       out of its parent for a while (detachViewFromParent) is not, though it is still attached. */
    public boolean isShown() {
        View v = this;
        while (v != null) { if (v.mVisibility != VISIBLE) return false; if (v.mParent == null) return v.mRoot != null && v.mRoot.getView() == v; v = v.mParent; }
        return false;
    }
    public boolean isEnabled() { return mEnabled; }
    public void setEnabled(boolean e) {
        if (mEnabled == e) return;
        mEnabled = e;
        if (!e) { if (isFocused()) clearFocus(); }
        else if (canTakeFocus()) meglerFocusAvailable();
        refreshDrawableState();
        invalidate(true);
        if (!e) cancelPendingInputEvents();
    }
    public boolean isClickable() { return mClickable; }
    public void setClickable(boolean c) {
        if (mClickable == c) return;
        mClickable = c;
        if (mFocusableAuto) meglerSetFocusable(c);
    }
    public boolean isLongClickable() { return mLongClickable; }
    public void setLongClickable(boolean c) { mLongClickable = c; }
    public boolean isContextClickable() { return mContextClickable; }
    public void setContextClickable(boolean c) { mContextClickable = c; }
    public boolean isPressed() { return (mPrivateFlags & PFLAG_PRESSED) != 0; }
    public void setPressed(boolean p) {
        boolean changed = p != isPressed();
        if (p) mPrivateFlags |= PFLAG_PRESSED; else mPrivateFlags &= ~PFLAG_PRESSED;
        if (changed) { refreshDrawableState(); dispatchSetPressed(p); }
    }
    protected void dispatchSetPressed(boolean p) {}
    public boolean isSelected() { return (mPrivateFlags & PFLAG_SELECTED) != 0; }
    public void setSelected(boolean s) {
        if (s == isSelected()) return;
        if (s) mPrivateFlags |= PFLAG_SELECTED; else mPrivateFlags &= ~PFLAG_SELECTED;
        invalidate(true); refreshDrawableState(); dispatchSetSelected(s);
    }
    protected void dispatchSetSelected(boolean s) {}
    public boolean isActivated() { return (mPrivateFlags & PFLAG_ACTIVATED) != 0; }
    public void setActivated(boolean a) {
        if (a == isActivated()) return;
        if (a) mPrivateFlags |= PFLAG_ACTIVATED; else mPrivateFlags &= ~PFLAG_ACTIVATED;
        invalidate(true); refreshDrawableState(); dispatchSetActivated(a);
    }
    protected void dispatchSetActivated(boolean a) {}
    public boolean isHovered() { return (mPrivateFlags & PFLAG_HOVERED) != 0; }
    public void setHovered(boolean h) { if (h != isHovered()) { if (h) mPrivateFlags |= PFLAG_HOVERED; else mPrivateFlags &= ~PFLAG_HOVERED; refreshDrawableState(); onHoverChanged(h); } }
    public void onHoverChanged(boolean h) {}
    public boolean isDuplicateParentStateEnabled() { return (mPrivateFlags & PFLAG_DUPLICATE_PARENT_STATE) != 0; }
    public void setDuplicateParentStateEnabled(boolean e) { if (e) mPrivateFlags |= PFLAG_DUPLICATE_PARENT_STATE; else mPrivateFlags &= ~PFLAG_DUPLICATE_PARENT_STATE; }
    public boolean isInEditMode() { return false; }
    /*
     * Hardware accelerated as Android's views are, attached to a window: each draws through a display list of its own, which
     * the core plays on the graphics processor (the shell's Direct2D), with the properties of the RenderNodes in it as they
     * are then. Compose then keeps each graphics layer as a RenderNode of its own, whose alpha, translation and scale change
     * without its content being drawn again; it drew every layer's content into its view's list each time otherwise, its
     * layers' properties with it. A view without a list (a WebView, a SurfaceView, a TextureView), and every view with the
     * flag no-view-lists, is not.
     */
    public boolean isHardwareAccelerated() { return mRoot != null && (meglerListable() || meglerWebOnGpu()) && meglerListsOn(); }
    /* (Whether a finger or a mouse was used last, and not a key: megler.ViewRoot. A view in no window: as a phone starts.) */
    public boolean isInTouchMode() { return mRoot == null || megler.ViewRoot.inTouchMode(); }
    public boolean isSaveEnabled() { return (mPrivateFlags & PFLAG_SAVE_DISABLED) == 0; }
    public void setSaveEnabled(boolean e) { if (e) mPrivateFlags &= ~PFLAG_SAVE_DISABLED; else mPrivateFlags |= PFLAG_SAVE_DISABLED; }
    public void setSaveFromParentEnabled(boolean e) {}
    public boolean isSaveFromParentEnabled() { return true; }
    public boolean isOpaque() { return mBackground != null && mBackground.getOpacity() == PixelFormat.OPAQUE && meglerStrength() >= 1; }
    public boolean isDirty() { return (mPrivateFlags & PFLAG_DIRTY) != 0; }
    public boolean isLayoutRequested() { return (mPrivateFlags & PFLAG_FORCE_LAYOUT) != 0; }
    public boolean isInLayout() { return mRoot != null && mRoot.isInLayout(); }
    public final boolean isTemporarilyDetached() { return mTemporarilyDetached; }
    public boolean isAttachedToWindowMegler() { return mRoot != null; }
    public boolean isPaddingRelative() { return mUserPaddingStart != UNDEFINED_PADDING || mUserPaddingEnd != UNDEFINED_PADDING; }
    public boolean isVerticalScrollBarEnabled() { return mVerticalScrollBar; }
    public int getVerticalScrollbarWidth() { return mEdges == null ? 0 : mEdges.thickness(true); }
    public void setVerticalScrollBarEnabled(boolean e) {
        if (mVerticalScrollBar == e) return;
        mVerticalScrollBar = e;
        recomputePadding();
        invalidate();
        requestLayout();
    }
    public boolean isHorizontalScrollBarEnabled() { return mHorizontalScrollBar; }
    public void setHorizontalScrollBarEnabled(boolean e) {
        if (mHorizontalScrollBar == e) return;
        mHorizontalScrollBar = e;
        recomputePadding();
        invalidate();
        requestLayout();
    }
    private MeglerEdges edges() { if (mEdges == null) mEdges = new MeglerEdges(this, null); return mEdges; }
    /* (Where the bars lie: within the paddings or at the very edge. The two styles that push the content aside for them do not here.) */
    public void setScrollBarStyle(int s) { if (mScrollBarStyle != s) { mScrollBarStyle = s; recomputePadding(); invalidate(); } }
    public int getScrollBarStyle() { return mScrollBarStyle; }
    public void setScrollbarFadingEnabled(boolean e) { edges().setFades(e); }
    public boolean isScrollbarFadingEnabled() { return mEdges != null && mEdges.fades; }
    public void setScrollBarSize(int s) { edges().size = s; }
    public int getScrollBarSize() { return mEdges != null ? mEdges.size : ViewConfiguration.get(mContext).getScaledScrollBarSize(); }
    public void setScrollBarFadeDuration(int ms) { edges().fadeTime = ms; }
    public int getScrollBarFadeDuration() { return mEdges != null ? mEdges.fadeTime : ViewConfiguration.getScrollBarFadeDuration(); }
    public void setScrollBarDefaultDelayBeforeFade(int ms) { edges().delay = ms; }
    public int getScrollBarDefaultDelayBeforeFade() { return mEdges != null ? mEdges.delay : ViewConfiguration.getScrollDefaultDelay(); }
    public void setVerticalScrollbarPosition(int p) { if (mScrollBarPosition != p) { mScrollBarPosition = p; invalidate(); } }
    public int getVerticalScrollbarPosition() { return mScrollBarPosition; }
    public void setVerticalScrollbarThumbDrawable(Drawable d) { edges().setThumb(true, d); }
    public void setHorizontalScrollbarThumbDrawable(Drawable d) { edges().setThumb(false, d); }
    public void setVerticalScrollbarTrackDrawable(Drawable d) { edges().setTrack(true, d); }
    public void setHorizontalScrollbarTrackDrawable(Drawable d) { edges().setTrack(false, d); }
    public Drawable getVerticalScrollbarThumbDrawable() { return mEdges != null ? mEdges.thumb(true) : null; }
    public Drawable getHorizontalScrollbarThumbDrawable() { return mEdges != null ? mEdges.thumb(false) : null; }
    public Drawable getVerticalScrollbarTrackDrawable() { return mEdges != null ? mEdges.track(true) : null; }
    public Drawable getHorizontalScrollbarTrackDrawable() { return mEdges != null ? mEdges.track(false) : null; }
    protected int getHorizontalScrollbarHeight() { return mEdges == null ? 0 : mEdges.thickness(false); }
    /* (For a view made in code, which has no bars else, Android's setVerticalScrollBarEnabled alone giving it none. The theme's are taken
       whatever array comes: an app that calls this by reflection has seldom the framework's own.) */
    protected void initializeScrollbars(TypedArray ignored) { initializeScrollbarsInternal(ignored); }
    protected void initializeScrollbarsInternal(TypedArray ignored) {
        TypedArray a = mContext.obtainStyledAttributes(sViewAttrs);
        try { mEdges = new MeglerEdges(this, a); } finally { a.recycle(); }
    }
    protected void initializeFadingEdge(TypedArray ignored) { edges(); }
    protected void initializeFadingEdgeInternal(TypedArray ignored) { edges(); }
    /* The thin lines at the edges beyond which there is more, dialogs' lists have. */
    public void setScrollIndicators(int i) { setScrollIndicators(i, -1); }
    public void setScrollIndicators(int i, int mask) {
        int to = (mScrollIndicators & ~mask) | (i & mask);
        if (to != mScrollIndicators) { mScrollIndicators = to; invalidate(); }
    }
    public int getScrollIndicators() { return mScrollIndicators; }
    public void setVerticalFadingEdgeEnabled(boolean e) { if (e) edges(); mVerticalFades = e; }
    public void setHorizontalFadingEdgeEnabled(boolean e) { if (e) edges(); mHorizontalFades = e; }
    public void setFadingEdgeLength(int l) { edges().fadeLength = l; }
    public boolean isVerticalFadingEdgeEnabled() { return mVerticalFades; }
    public boolean isHorizontalFadingEdgeEnabled() { return mHorizontalFades; }
    public int getVerticalFadingEdgeLength() { return mVerticalFades && mEdges != null ? mEdges.fadeLength : 0; }
    /** The colour a view says it is drawn solid in, for its fading edges: none (0), as Android's View answers unless overridden. */
    public int getSolidColor() { return 0; }
    public int getHorizontalFadingEdgeLength() { return mHorizontalFades && mEdges != null ? mEdges.fadeLength : 0; }
    protected float getTopFadingEdgeStrength() { return computeVerticalScrollOffset() > 0 ? 1 : 0; }
    protected float getBottomFadingEdgeStrength() { return computeVerticalScrollOffset() + computeVerticalScrollExtent() < computeVerticalScrollRange() ? 1 : 0; }
    protected float getLeftFadingEdgeStrength() { return computeHorizontalScrollOffset() > 0 ? 1 : 0; }
    protected float getRightFadingEdgeStrength() { return computeHorizontalScrollOffset() + computeHorizontalScrollExtent() < computeHorizontalScrollRange() ? 1 : 0; }
    /* Where the content that fades begins and how high it is: within the paddings, or as far beyond them as the view says it draws. */
    protected int getFadeTop(boolean beyond) { return mPaddingTop + (beyond ? getTopPaddingOffset() : 0); }
    protected int getFadeHeight(boolean beyond) { return getHeight() - mPaddingBottom - getFadeTop(beyond); }
    public int getOverScrollMode() { return mOverScrollMode; }
    public void setOverScrollMode(int m) { mOverScrollMode = m; }
    /*
     * Nested scrolling, as Android's: a view that scrolls tells the parent that takes part what it is about to scroll, and what was left over. A list in
     * a sheet from the bottom, or under a bar that goes as it scrolls (android:nestedScrollingEnabled), did not take part: the sheet took each drag of the
     * list for its own, as it goes by isNestedScrollingEnabled, and the bar stayed.
     */
    private boolean mNestedScrolling;
    private ViewParent mNestedParent;
    public void setNestedScrollingEnabled(boolean e) { if (!e) stopNestedScroll(); mNestedScrolling = e; }
    public boolean isNestedScrollingEnabled() { return mNestedScrolling; }
    public boolean startNestedScroll(int axes) {
        if (hasNestedScrollingParent()) return true;
        if (!isNestedScrollingEnabled()) return false;
        View child = this;
        for (ViewParent p = getParent(); p != null; p = p.getParent()) {
            try {
                if (p.onStartNestedScroll(child, this, axes)) {
                    mNestedParent = p;
                    p.onNestedScrollAccepted(child, this, axes);
                    return true;
                }
            } catch (AbstractMethodError e) { android.util.Log.e("View", "ViewParent " + p + " does not implement interface method onStartNestedScroll", e); }
            if (p instanceof View) child = (View) p;
        }
        return false;
    }
    public void stopNestedScroll() {
        if (mNestedParent == null) return;
        mNestedParent.onStopNestedScroll(this);
        mNestedParent = null;
    }
    public boolean hasNestedScrollingParent() { return mNestedParent != null; }
    /* Whether there is anything to tell the parent; `off`, where this view is in the window, is taken before it is told and made how far it went after. */
    private boolean nestedBegins(boolean moves, int[] off) {
        if (!isNestedScrollingEnabled() || mNestedParent == null) return false;
        if (off != null) { if (moves) getLocationInWindow(off); else off[0] = off[1] = 0; }
        return moves;
    }
    private void nestedMoved(int[] off, int x, int y) { if (off != null) { getLocationInWindow(off); off[0] -= x; off[1] -= y; } }
    public boolean dispatchNestedScroll(int dxc, int dyc, int dxu, int dyu, int[] off) {
        if (!nestedBegins(dxc != 0 || dyc != 0 || dxu != 0 || dyu != 0, off)) return false;
        final int x = off != null ? off[0] : 0, y = off != null ? off[1] : 0;
        mNestedParent.onNestedScroll(this, dxc, dyc, dxu, dyu);
        nestedMoved(off, x, y);
        return true;
    }
    public boolean dispatchNestedPreScroll(int dx, int dy, int[] consumed, int[] off) {
        if (!nestedBegins(dx != 0 || dy != 0, off)) return false;
        final int x = off != null ? off[0] : 0, y = off != null ? off[1] : 0;
        if (consumed == null) consumed = new int[2];
        consumed[0] = consumed[1] = 0;
        mNestedParent.onNestedPreScroll(this, dx, dy, consumed);
        nestedMoved(off, x, y);
        return consumed[0] != 0 || consumed[1] != 0;
    }
    public boolean dispatchNestedFling(float vx, float vy, boolean consumed) { return isNestedScrollingEnabled() && mNestedParent != null && mNestedParent.onNestedFling(this, vx, vy, consumed); }
    public boolean dispatchNestedPreFling(float vx, float vy) { return isNestedScrollingEnabled() && mNestedParent != null && mNestedParent.onNestedPreFling(this, vx, vy); }
    public int getLayerType() { return mLayerType; }
    // (The layer, its paint, the clip bounds and the outline's clip are put on by drawFromParent: in the parent's list.)
    public void setLayerType(int t, Paint p) {
        if (t < LAYER_TYPE_NONE || t > LAYER_TYPE_HARDWARE) throw new IllegalArgumentException("Layer type can only be one of: LAYER_TYPE_NONE, LAYER_TYPE_SOFTWARE or LAYER_TYPE_HARDWARE");
        mLayerType = t;
        mLayerPaint = t == LAYER_TYPE_NONE ? null : p;
        invalidate(true);
        invalidateParent();
    }
    /* (Of a layer there is: a view without one keeps no paint for it, as on Android.) */
    public void setLayerPaint(Paint p) { if (getLayerType() != LAYER_TYPE_NONE) { mLayerPaint = p; invalidate(true); invalidateParent(); } }
    public void buildLayer() {}
    /*
     * The drawing cache: a picture of the view for who asks for one, as apps made their screenshots. There while the cache is on, or once it was built,
     * until it is destroyed. (Nothing is drawn from it here, and it is made anew each time it is asked for while the cache is on: what has changed
     * since is in it.)
     */
    private Bitmap mCache;
    private boolean mCacheOn, mCacheNever;
    private int mCacheQuality, mCacheColour;
    public void setDrawingCacheEnabled(boolean e) { if (e == mCacheOn) return; mCacheOn = e; destroyDrawingCache(); }
    public boolean isDrawingCacheEnabled() { return mCacheOn; }
    public void buildDrawingCache() { buildDrawingCache(false); }
    public void buildDrawingCache(boolean a) { mCache = meglerSnapshot(); }
    public void destroyDrawingCache() { mCache = null; }
    public void setDrawingCacheQuality(int q) { mCacheQuality = q & DRAWING_CACHE_QUALITY_HIGH_OR_LOW; }
    public int getDrawingCacheQuality() { return mCacheQuality; }
    private static final int DRAWING_CACHE_QUALITY_HIGH_OR_LOW = 0x180000;
    public void setDrawingCacheBackgroundColor(int c) { mCacheColour = c; }
    public int getDrawingCacheBackgroundColor() { return mCacheColour; }
    public Bitmap getDrawingCache() { return getDrawingCache(false); }
    public Bitmap getDrawingCache(boolean a) {
        if (mCacheNever) return null;
        if (mCacheOn) buildDrawingCache(a);
        return mCache;
    }
    /** Megler: a picture of the view as it is now, null where it has no size. */
    public final Bitmap meglerSnapshot() {
        if (getWidth() <= 0 || getHeight() <= 0) return null;
        Bitmap b = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        if (mCacheColour != 0) b.eraseColor(mCacheColour);
        Canvas c = new Canvas(b); draw(c); c.meglerRelease();
        return b;
    }
    public void setWillNotDraw(boolean w) { if (w) mPrivateFlags |= PFLAG_WILL_NOT_DRAW; else mPrivateFlags &= ~PFLAG_WILL_NOT_DRAW; }
    /** Megler: the flag set as a ViewGroup's constructor sets it, directly: not through setWillNotDraw, which a subclass may override. */
    final void meglerWillNotDraw(boolean w) { if (w) mPrivateFlags |= PFLAG_WILL_NOT_DRAW; else mPrivateFlags &= ~PFLAG_WILL_NOT_DRAW; }
    public boolean willNotDraw() { return (mPrivateFlags & PFLAG_WILL_NOT_DRAW) != 0; }
    public void setWillNotCacheDrawing(boolean w) { mCacheNever = w; }
    public boolean willNotCacheDrawing() { return mCacheNever; }
    public void setKeepScreenOn(boolean b) { mKeepScreenOn = b; if (mRoot != null) mRoot.keepScreenOn(b); }
    public boolean getKeepScreenOn() { return mKeepScreenOn; }
    public void setFitsSystemWindows(boolean f) { mFitsSystemWindows = f; }
    public boolean getFitsSystemWindows() { return mFitsSystemWindows; }
    public boolean fitsSystemWindows() { return mFitsSystemWindows; }
    public void setSoundEffectsEnabled(boolean e) { mSoundEnabled = e; }
    public boolean isSoundEffectsEnabled() { return mSoundEnabled; }
    public void playSoundEffect(int s) {}
    public void setHapticFeedbackEnabled(boolean e) { mHapticEnabled = e; }
    public boolean isHapticFeedbackEnabled() { return mHapticEnabled; }
    public boolean performHapticFeedback(int c) { return performHapticFeedback(c, 0); }
    /** Felt where the phone vibrates, unless the view or Android's setting ("Touch vibration") says no -- the two may be passed over (FLAG_IGNORE_VIEW_SETTING 1, FLAG_IGNORE_GLOBAL_SETTING 2). */
    public boolean performHapticFeedback(int c, int flags) {
        if (!mHapticEnabled && (flags & 1) == 0 || c == HapticFeedbackConstants.NO_HAPTICS) return false;
        if ((flags & 2) == 0 && android.provider.Settings.System.getInt(getContext().getContentResolver(), android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return false;
        if (!megler.Vibration.there()) return false;
        megler.Vibration.once(c == HapticFeedbackConstants.LONG_PRESS || c == HapticFeedbackConstants.REJECT ? 30 : 10);
        return true;
    }
    public void setContentDescription(CharSequence c) { mContentDescription = c; }
    public CharSequence getContentDescription() { return mContentDescription; }
    public void setTooltipText(CharSequence t) {
        if (t == null || t.length() == 0) { if (mTooltip != null) mTooltip.hide(); mTooltip = null; return; }
        if (mTooltip == null) mTooltip = new MeglerTooltip(this);
        mTooltip.text = t;
    }
    public CharSequence getTooltipText() { return mTooltip == null ? null : mTooltip.text; }
    private CharSequence mStateDescription;
    public void setStateDescription(CharSequence s) { mStateDescription = s; }
    public void setAccessibilityDelegate(AccessibilityDelegate d) { mAccessibilityDelegate = d; }
    public AccessibilityDelegate getAccessibilityDelegate() { return mAccessibilityDelegate; }
    public void setImportantForAccessibility(int m) { mImportantForAccessibility = m; }
    public int getImportantForAccessibility() { return mImportantForAccessibility; }
    public boolean isImportantForAccessibility() { return mImportantForAccessibility != IMPORTANT_FOR_ACCESSIBILITY_NO; }
    public void setAccessibilityLiveRegion(int m) { meglerFill = megler.Fill.put(meglerFill, "AccessibilityLiveRegion", Integer.valueOf(m)); }
    public int getAccessibilityLiveRegion() { return meglerNumber("AccessibilityLiveRegion", ACCESSIBILITY_LIVE_REGION_NONE); }
    private void flag(int f, boolean on) { if (on) mPrivateFlags |= f; else mPrivateFlags &= ~f; }
    public void setAccessibilityHeading(boolean h) { flag(PFLAG_ACCESSIBILITY_HEADING, h); }
    public void setScreenReaderFocusable(boolean f) { flag(PFLAG_SCREEN_READER_FOCUSABLE, f); }
    public void setAccessibilityPaneTitle(CharSequence t) { meglerFill = megler.Fill.put(meglerFill, "AccessibilityPaneTitle", t); }
    public void setAccessibilityTraversalBefore(int id) { meglerFill = megler.Fill.put(meglerFill, "AccessibilityTraversalBefore", Integer.valueOf(id)); }
    public void setAccessibilityTraversalAfter(int id) { meglerFill = megler.Fill.put(meglerFill, "AccessibilityTraversalAfter", Integer.valueOf(id)); }
    public void setLabelFor(int id) { mLabelFor = id; }
    public int getLabelFor() { return mLabelFor; }
    /*
     * Its delegate is asked first, and else what the view itself does, which the platform's own views write as …Internal. Nothing is
     * sent from here: no accessibility service runs.
     */
    public void sendAccessibilityEvent(int t) { if (mAccessibilityDelegate != null) mAccessibilityDelegate.sendAccessibilityEvent(this, t); else sendAccessibilityEventInternal(t); }
    public void sendAccessibilityEventInternal(int t) {}
    public void sendAccessibilityEventUnchecked(android.view.accessibility.AccessibilityEvent e) { if (mAccessibilityDelegate != null) mAccessibilityDelegate.sendAccessibilityEventUnchecked(this, e); else sendAccessibilityEventUncheckedInternal(e); }
    public void sendAccessibilityEventUncheckedInternal(android.view.accessibility.AccessibilityEvent e) {}
    public void announceForAccessibility(CharSequence t) {}
    public AccessibilityNodeInfo createAccessibilityNodeInfo() { return mAccessibilityDelegate != null ? mAccessibilityDelegate.createAccessibilityNodeInfo(this) : createAccessibilityNodeInfoInternal(); }
    public AccessibilityNodeInfo createAccessibilityNodeInfoInternal() {
        final android.view.accessibility.AccessibilityNodeProvider p = getAccessibilityNodeProvider();
        if (p != null) return p.createAccessibilityNodeInfo(NO_ID);
        final AccessibilityNodeInfo i = AccessibilityNodeInfo.obtain(this);
        onInitializeAccessibilityNodeInfo(i);
        return i;
    }
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) { if (mAccessibilityDelegate != null) mAccessibilityDelegate.onInitializeAccessibilityNodeInfo(this, i); else onInitializeAccessibilityNodeInfoInternal(i); }
    public void onInitializeAccessibilityNodeInfoInternal(AccessibilityNodeInfo i) {
        i.setPackageName(mContext.getPackageName());
        i.setClassName(getAccessibilityClassName());
        i.setContentDescription(getContentDescription());
        i.setEnabled(isEnabled());
        i.setClickable(isClickable());
        i.setLongClickable(isLongClickable());
        i.setFocusable(isFocusable());
        i.setFocused(isFocused());
        i.setSelected(isSelected());
        i.setHeading(isAccessibilityHeading());
        i.setScreenReaderFocusable(isScreenReaderFocusable());
    }
    public void onInitializeAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { if (mAccessibilityDelegate != null) mAccessibilityDelegate.onInitializeAccessibilityEvent(this, e); else onInitializeAccessibilityEventInternal(e); }
    public void onInitializeAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent e) {
        e.setClassName(getAccessibilityClassName());
        e.setPackageName(mContext.getPackageName());
        e.setEnabled(isEnabled());
        e.setContentDescription(getContentDescription());
        e.setScrollX(getScrollX());
        e.setScrollY(getScrollY());
    }
    public void onPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { if (mAccessibilityDelegate != null) mAccessibilityDelegate.onPopulateAccessibilityEvent(this, e); else onPopulateAccessibilityEventInternal(e); }
    public void onPopulateAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent e) {}
    public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { return mAccessibilityDelegate != null ? mAccessibilityDelegate.dispatchPopulateAccessibilityEvent(this, e) : dispatchPopulateAccessibilityEventInternal(e); }
    public boolean dispatchPopulateAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent e) { onPopulateAccessibilityEvent(e); return false; }
    public boolean performAccessibilityAction(int a, Bundle args) { return mAccessibilityDelegate != null ? mAccessibilityDelegate.performAccessibilityAction(this, a, args) : performAccessibilityActionInternal(a, args); }
    public boolean performAccessibilityActionInternal(int a, Bundle args) {
        switch (a) {
        case AccessibilityNodeInfo.ACTION_CLICK:
            if (!isClickable()) return false;
            performClick();
            return true;
        case AccessibilityNodeInfo.ACTION_LONG_CLICK:
            if (!isLongClickable()) return false;
            performLongClick();
            return true;
        case AccessibilityNodeInfo.ACTION_FOCUS: return !hasFocus() && requestFocus();
        case AccessibilityNodeInfo.ACTION_CLEAR_FOCUS:
            if (!hasFocus()) return false;
            clearFocus();
            return !isFocused();
        case AccessibilityNodeInfo.ACTION_SELECT:
            if (isSelected()) return false;
            setSelected(true);
            return isSelected();
        case AccessibilityNodeInfo.ACTION_CLEAR_SELECTION:
            if (!isSelected()) return false;
            setSelected(false);
            return !isSelected();
        case android.R.id.accessibilityActionShowOnScreen: {
            final Rect r = new Rect();
            getDrawingRect(r);
            return isAttachedToWindow() && requestRectangleOnScreen(r, true);
        }
        case android.R.id.accessibilityActionContextClick: return isContextClickable() && performContextClick();
        default: return false;
        }
    }
    public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() { return mAccessibilityDelegate != null ? mAccessibilityDelegate.getAccessibilityNodeProvider(this) : null; }
    public CharSequence getAccessibilityClassName() { return getClass().getName(); }
    public boolean isAccessibilityFocused() { return false; }
    private int mImportantForAutofill, mImportantForContentCapture;
    public void setImportantForAutofill(int m) { mImportantForAutofill = m; }
    public int getImportantForAutofill() { return mImportantForAutofill; }
    public void setAutofillHints(String... h) { mAutofillHints = h; }
    public int getAutofillType() { return AUTOFILL_TYPE_NONE; }
    public void setImportantForContentCapture(int m) { mImportantForContentCapture = m; }
    public void setLayoutDirection(int d) {
        if (mLayoutDirection == d) return;
        mLayoutDirection = d;
        resetRtlProperties();
        resolveRtlPropertiesIfNeeded();
        requestLayout();
        invalidate(true);
    }
    public int getLayoutDirection() { return mResolvedRtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR; }
    public boolean isLayoutRtl() { return mResolvedRtl; }
    public int getRawLayoutDirection() { return mLayoutDirection; }
    public void onRtlPropertiesChanged(int d) {}
    /*
     * The view's direction resolved and the view told, onRtlPropertiesChanged, as Android's resolveRtlPropertiesIfNeeded does
     * before a view's first measure, and again after its direction changed or it was detached: true when it was told now. No
     * view was ever told: Jetpack Compose sets its focus owner's layout direction there (AndroidComposeView), and an app's first
     * key that moved focus -- Back, which Megler hands the window as a key -- ended it with "lateinit property layoutDirection
     * has not been initialized" in FocusOwnerImpl (report #199).
     *
     * The view's own direction, its text's and where that stands are its parent's where it says nothing itself (…_INHERIT); an app that does not say it
     * can be read from the right (android:supportsRtl) has none of the three.
     */
    public boolean resolveRtlPropertiesIfNeeded() {
        if ((mResolved & ALL_RESOLVED) == ALL_RESOLVED) return false;
        if (!isLayoutDirectionResolved()) {
            resolveLayoutDirection();
            resolveLayoutParams();
        }
        if (!isTextDirectionResolved()) resolveTextDirection();
        if (!isTextAlignmentResolved()) resolveTextAlignment();
        /* (The drawables before the padding: a background's is asked for its direction.) */
        if (!areDrawablesResolved()) resolveDrawables();
        if (!isPaddingResolved()) resolvePadding();
        onRtlPropertiesChanged(getLayoutDirection());
        return true;
    }
    public void resetRtlProperties() {
        resetResolvedLayoutDirection();
        resetResolvedTextDirection();
        resetResolvedTextAlignment();
        resetResolvedPadding();
        resetResolvedDrawables();
    }
    static boolean hasRtlSupport() { return megler.Manifest.supportsRtl; }
    static boolean isRtlCompatibilityMode() { return megler.Manifest.targetSdk < 17 || !hasRtlSupport(); }
    public boolean isLayoutDirectionResolved() { return (mResolved & DIRECTION_RESOLVED) != 0; }
    public boolean isLayoutDirectionInherited() { return mLayoutDirection == LAYOUT_DIRECTION_INHERIT; }
    public boolean canResolveLayoutDirection() { return mLayoutDirection != LAYOUT_DIRECTION_INHERIT || getParent() != null && getParent().canResolveLayoutDirection(); }
    public boolean resolveLayoutDirection() {
        mResolved &= ~DIRECTION_RESOLVED;
        mResolvedRtl = false;
        if (megler.Manifest.targetSdk >= 17 && hasRtlSupport()) {
            if (mLayoutDirection == LAYOUT_DIRECTION_INHERIT) {
                if (!canResolveLayoutDirection() || !getParent().isLayoutDirectionResolved()) return false;
                mResolvedRtl = getParent().getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            } else {
                mResolvedRtl = mLayoutDirection == LAYOUT_DIRECTION_RTL
                    || mLayoutDirection == LAYOUT_DIRECTION_LOCALE && android.text.TextUtils.getLayoutDirectionFromLocale(java.util.Locale.getDefault()) == LAYOUT_DIRECTION_RTL;
            }
        }
        mResolved |= DIRECTION_RESOLVED;
        return true;
    }
    public void resetResolvedLayoutDirection() { mResolved &= ~DIRECTION_RESOLVED; mResolvedRtl = false; }
    public int getRawTextDirection() { return mTextDirection; }
    public int getTextDirection() { return mResolvedTextDirection; }
    public boolean isTextDirectionInherited() { return mTextDirection == TEXT_DIRECTION_INHERIT; }
    public boolean isTextDirectionResolved() { return (mResolved & TEXT_DIRECTION_RESOLVED) != 0; }
    public boolean canResolveTextDirection() { return mTextDirection != TEXT_DIRECTION_INHERIT || getParent() != null && getParent().canResolveTextDirection(); }
    public void setTextDirection(int d) {
        if (mTextDirection == d) return;
        resetResolvedTextDirection();
        mTextDirection = d;
        resolveTextDirection();
        onRtlPropertiesChanged(getLayoutDirection());
        requestLayout();
        invalidate(true);
    }
    public boolean resolveTextDirection() {
        resetResolvedTextDirection();
        if (hasRtlSupport()) {
            int d = mTextDirection;
            if (d == TEXT_DIRECTION_INHERIT) {
                if (!canResolveTextDirection() || !getParent().isTextDirectionResolved()) return false;
                d = getParent().getTextDirection();
            }
            if (d >= TEXT_DIRECTION_FIRST_STRONG && d <= TEXT_DIRECTION_FIRST_STRONG_RTL) mResolvedTextDirection = d;
        }
        mResolved |= TEXT_DIRECTION_RESOLVED;
        return true;
    }
    public void resetResolvedTextDirection() { mResolved &= ~TEXT_DIRECTION_RESOLVED; mResolvedTextDirection = TEXT_DIRECTION_FIRST_STRONG; }
    public int getRawTextAlignment() { return mTextAlignment; }
    public int getTextAlignment() { return mResolvedTextAlignment; }
    public boolean isTextAlignmentInherited() { return mTextAlignment == TEXT_ALIGNMENT_INHERIT; }
    public boolean isTextAlignmentResolved() { return (mResolved & TEXT_ALIGNMENT_RESOLVED) != 0; }
    public boolean canResolveTextAlignment() { return mTextAlignment != TEXT_ALIGNMENT_INHERIT || getParent() != null && getParent().canResolveTextAlignment(); }
    public void setTextAlignment(int a) {
        if (mTextAlignment == a) return;
        resetResolvedTextAlignment();
        mTextAlignment = a;
        resolveTextAlignment();
        onRtlPropertiesChanged(getLayoutDirection());
        requestLayout();
        invalidate(true);
    }
    public boolean resolveTextAlignment() {
        resetResolvedTextAlignment();
        if (hasRtlSupport()) {
            int a = mTextAlignment;
            if (a == TEXT_ALIGNMENT_INHERIT) {
                if (!canResolveTextAlignment() || !getParent().isTextAlignmentResolved()) return false;
                a = getParent().getTextAlignment();
            }
            if (a >= TEXT_ALIGNMENT_GRAVITY && a <= TEXT_ALIGNMENT_VIEW_END) mResolvedTextAlignment = a;
        }
        mResolved |= TEXT_ALIGNMENT_RESOLVED;
        return true;
    }
    public void resetResolvedTextAlignment() { mResolved &= ~TEXT_ALIGNMENT_RESOLVED; mResolvedTextAlignment = TEXT_ALIGNMENT_GRAVITY; }
    /* Its drawables are told the direction, and what a subclass keeps in it hears so (onResolveDrawables). */
    protected void resolveDrawables() {
        /* (Nothing is known for certain while the view has its direction from a parent it has not got.) */
        if (!isLayoutDirectionResolved() && mLayoutDirection == LAYOUT_DIRECTION_INHERIT) return;
        final int d = isLayoutDirectionResolved() ? getLayoutDirection() : mLayoutDirection;
        if (mBackground != null) mBackground.setLayoutDirection(d);
        if (mForeground != null) mForeground.setLayoutDirection(d);
        mResolved |= DRAWABLES_RESOLVED;
        onResolveDrawables(d);
    }
    boolean areDrawablesResolved() { return (mResolved & DRAWABLES_RESOLVED) != 0; }
    public void onResolveDrawables(int layoutDirection) {}
    protected void resetResolvedDrawables() { resetResolvedDrawablesInternal(); }
    /** This view alone: a group's own drawable or padding set anew says nothing of its children's. */
    final void resetResolvedDrawablesInternal() { mResolved &= ~DRAWABLES_RESOLVED; }

    // ---- drawable state
    public final int[] getDrawableState() {
        if (mDrawableState != null && (mPrivateFlags & PFLAG_DRAWABLE_STATE_DIRTY) == 0) return mDrawableState;
        mDrawableState = onCreateDrawableState(0);
        mPrivateFlags &= ~PFLAG_DRAWABLE_STATE_DIRTY;
        return mDrawableState;
    }
    protected int[] onCreateDrawableState(int extraSpace) {
        if ((mPrivateFlags & PFLAG_DUPLICATE_PARENT_STATE) != 0 && mParent != null) return mParent.onCreateDrawableState(extraSpace);
        int m = 0;
        if (isPressed()) m |= android.util.StateSet.VIEW_STATE_PRESSED;
        if (mEnabled) m |= android.util.StateSet.VIEW_STATE_ENABLED;
        if (isFocused()) m |= android.util.StateSet.VIEW_STATE_FOCUSED;
        if (isSelected()) m |= android.util.StateSet.VIEW_STATE_SELECTED;
        if (hasWindowFocus()) m |= android.util.StateSet.VIEW_STATE_WINDOW_FOCUSED;
        if (isActivated()) m |= android.util.StateSet.VIEW_STATE_ACTIVATED;
        if (mRoot != null && isHardwareAccelerated()) m |= android.util.StateSet.VIEW_STATE_ACCELERATED;
        if (isHovered()) m |= android.util.StateSet.VIEW_STATE_HOVERED;
        if (mMeglerDrag != 0) m |= ((mMeglerDrag & 1) != 0 ? android.util.StateSet.VIEW_STATE_DRAG_CAN_ACCEPT : 0) | ((mMeglerDrag & 2) != 0 ? android.util.StateSet.VIEW_STATE_DRAG_HOVERED : 0);
        /* (One array for all views in the same state, where there is nothing to add to it.) */
        final int[] s = android.util.StateSet.get(m);
        return extraSpace == 0 ? s : java.util.Arrays.copyOf(s, s.length + extraSpace);
    }
    protected static int[] mergeDrawableStates(int[] base, int[] add) {
        int i = base.length - 1;
        while (i >= 0 && base[i] == 0) i--;
        System.arraycopy(add, 0, base, i + 1, add.length);
        return base;
    }
    public void refreshDrawableState() {
        mPrivateFlags |= PFLAG_DRAWABLE_STATE_DIRTY;
        drawableStateChanged();
        if (mParent != null) mParent.childDrawableStateChanged(this);
    }
    protected void drawableStateChanged() {
        int[] s = getDrawableState();
        boolean changed = false;
        if (mBackground != null && mBackground.isStateful()) changed |= mBackground.setState(s);
        if (mFocusHighlight != null && mFocusHighlight.isStateful()) changed |= mFocusHighlight.setState(s);
        if (mForeground != null && mForeground.isStateful()) changed |= mForeground.setState(s);
        if (mStateListAnimator != null) mStateListAnimator.setState(s);
        if (!isAggregatedVisible()) jumpDrawablesToCurrentState();          /* nobody sees it change */
        if (changed) invalidate();
    }
    public void drawableHotspotChanged(float x, float y) {
        if (mBackground != null) mBackground.setHotspot(x, y);
        if (mFocusHighlight != null) mFocusHighlight.setHotspot(x, y);
        if (mForeground != null) mForeground.setHotspot(x, y);
        dispatchDrawableHotspotChanged(x, y);
    }
    public void dispatchDrawableHotspotChanged(float x, float y) {}
    public void jumpDrawablesToCurrentState() {
        if (mBackground != null) mBackground.jumpToCurrentState();
        if (mStateListAnimator != null) mStateListAnimator.jumpToCurrentState();
        if (mForeground != null) mForeground.jumpToCurrentState();
    }
    protected boolean verifyDrawable(Drawable who) { return who == mBackground || who == mForeground || who == mFocusHighlight && who != null || (mOverlay != null && mOverlay.meglerHas(who)); }
    public void invalidateDrawable(Drawable d) {
        if (!verifyDrawable(d)) return;
        mPrivateFlags |= PFLAG_DIRTY;
        // Megler: what changed left to the frame walk (meglerDefer), or the view's box with the drawable's own bounds where they reach out of it
        if (meglerDefer()) return;
        Rect b = d.getDirtyBounds();
        if (b == null) meglerDirty(0, 0, getWidth(), getHeight(), true);
        else meglerDirty(Math.min(0, b.left), Math.min(0, b.top), Math.max(getWidth(), b.right), Math.max(getHeight(), b.bottom), true);
    }
    public void scheduleDrawable(Drawable who, Runnable what, long when) { if (verifyDrawable(who) && what != null) anyHandler().postAtTime(what, who, when); }
    public void unscheduleDrawable(Drawable who, Runnable what) { if (verifyDrawable(who) && what != null) anyHandler().removeCallbacks(what, who); }
    /** All that a drawable asked for is taken back: one let go in the middle of its frames had one more of them, and then said for ever that it ran. */
    public void unscheduleDrawable(Drawable who) { if (who != null) anyHandler().removeCallbacksAndMessages(who); }
    public StateListAnimator getStateListAnimator() { return mStateListAnimator; }
    public void setStateListAnimator(StateListAnimator a) {
        if (a == mStateListAnimator) return;
        if (mStateListAnimator != null) mStateListAnimator.setTarget(null);
        mStateListAnimator = a;
        if (a == null) return;
        a.setTarget(this);
        if (isAttachedToWindow()) a.setState(getDrawableState());
    }

    /* A drawable that is not the view's any more: one that moves stops. */
    private void meglerLetGo(Drawable d) {
        if (mRoot != null) d.setVisible(false, false);
        d.setCallback(null);
        unscheduleDrawable(d);
    }
    // ---- background and foreground
    public Drawable getBackground() { return mBackground; }
    public void setBackground(Drawable d) { setBackgroundDrawable(d); }
    @Deprecated public void setBackgroundDrawable(Drawable d) {
        if (d == mBackground) return;
        mBackgroundResource = 0;
        /* (A layout is asked for where the view may be of another size with it, not each time.) */
        final boolean other = d == null || mBackground == null || mBackground.getMinimumHeight() != d.getMinimumHeight() || mBackground.getMinimumWidth() != d.getMinimumWidth();
        if (mBackground != null) meglerLetGo(mBackground);
        mBackground = d;
        if (d != null) {
            resetResolvedDrawablesInternal();
            d.setLayoutDirection(getLayoutDirection());
            backgroundPadding(d);
            // Megler: the view becomes the drawable's callback last, as on Android (see the note at the top)
            if (d.isStateful()) d.setState(getDrawableState());
            d.setVisible(mVisibility == VISIBLE, false);
            applyBackgroundTint();
            mBackground.setCallback(this);
        }
        if (other) requestLayout();
        invalidate(true);
    }
    /* What a background keeps clear round what is in the view is the view's padding, where it was given none of its own at the start and the end. */
    private void backgroundPadding(Drawable d) {
        final Rect p = new Rect();
        if (!d.getPadding(p)) return;
        resetResolvedPaddingInternal();
        final boolean rtl = d.getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        mUserPaddingLeftInitial = rtl ? p.right : p.left;
        mUserPaddingRightInitial = rtl ? p.left : p.right;
        internalSetPadding(mUserPaddingLeftInitial, p.top, mUserPaddingRightInitial, p.bottom);
        mLeftPaddingDefined = mRightPaddingDefined = false;
    }
    public void setBackgroundColor(int c) {
        mBackgroundResource = 0;
        if (mBackground instanceof android.graphics.drawable.ColorDrawable) { ((android.graphics.drawable.ColorDrawable) mBackground.mutate()).setColor(c); invalidate(true); }
        else setBackground(new android.graphics.drawable.ColorDrawable(c));
    }
    public void setBackgroundResource(int id) {
        /* (The same one again is no change: a list's rows are given theirs at each turn.) */
        if (id != 0 && id == mBackgroundResource) return;
        setBackground(id == 0 ? null : mContext.getDrawable(id));
        mBackgroundResource = id;
    }
    private megler.Tint backgroundTint() { if (mBackgroundTint == null) mBackgroundTint = new megler.Tint(); return mBackgroundTint; }
    public void setBackgroundTintList(ColorStateList t) { backgroundTint().colours(t); applyBackgroundTint(); }
    public ColorStateList getBackgroundTintList() { return megler.Tint.colours(mBackgroundTint); }
    public void setBackgroundTintMode(PorterDuff.Mode m) { setBackgroundTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getBackgroundTintMode() { return megler.Tint.porterDuff(mBackgroundTint); }
    public void setBackgroundTintBlendMode(BlendMode m) { backgroundTint().mode(m); applyBackgroundTint(); }
    public BlendMode getBackgroundTintBlendMode() { return megler.Tint.mode(mBackgroundTint); }
    private void applyBackgroundTint() {
        if (mBackground == null || mBackgroundTint == null) return;
        mBackground = megler.Tint.apply(mBackgroundTint, mBackground, getDrawableState());
        invalidate(true);
    }
    public Drawable getForeground() { return mForeground; }
    public void setForeground(Drawable d) {
        if (d == mForeground) return;
        if (mForeground != null) meglerLetGo(mForeground);
        mForeground = d;
        if (d != null) {
            if (d.isStateful()) d.setState(getDrawableState());
            applyForegroundTint();
            if (mRoot != null) mForeground.setVisible(isShown(), false);
            mForeground.setCallback(this);
        }
        invalidate();
    }
    public int getForegroundGravity() { return mForegroundGravity; }
    public void setForegroundGravity(int g) {
        if (g == mForegroundGravity) return;
        if ((g & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == 0) g |= Gravity.START;
        if ((g & Gravity.VERTICAL_GRAVITY_MASK) == 0) g |= Gravity.TOP;
        mForegroundGravity = g;
        requestLayout();
        invalidate(true);
    }
    private megler.Tint foregroundTint() { if (mForegroundTint == null) mForegroundTint = new megler.Tint(); return mForegroundTint; }
    public void setForegroundTintList(ColorStateList t) { foregroundTint().colours(t); applyForegroundTint(); }
    public ColorStateList getForegroundTintList() { return megler.Tint.colours(mForegroundTint); }
    public void setForegroundTintMode(PorterDuff.Mode m) { setForegroundTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getForegroundTintMode() { return megler.Tint.porterDuff(mForegroundTint); }
    public void setForegroundTintBlendMode(BlendMode m) { foregroundTint().mode(m); applyForegroundTint(); }
    public BlendMode getForegroundTintBlendMode() { return megler.Tint.mode(mForegroundTint); }
    private void applyForegroundTint() {
        if (mForeground == null || mForegroundTint == null) return;
        mForeground = megler.Tint.apply(mForegroundTint, mForeground, getDrawableState());
        invalidate();
    }

    // ---- padding
    public void setPadding(int l, int t, int r, int b) {
        resetResolvedPaddingInternal();
        mUserPaddingStart = mUserPaddingEnd = UNDEFINED_PADDING;
        mUserPaddingLeftInitial = l;
        mUserPaddingRightInitial = r;
        mLeftPaddingDefined = mRightPaddingDefined = true;
        internalSetPadding(l, t, r, b);
    }
    public void setPaddingRelative(int s, int t, int e, int b) {
        resetResolvedPaddingInternal();
        mUserPaddingStart = s;
        mUserPaddingEnd = e;
        mLeftPaddingDefined = mRightPaddingDefined = true;
        final boolean rtl = isLayoutRtl();
        mUserPaddingLeftInitial = rtl ? e : s;
        mUserPaddingRightInitial = rtl ? s : e;
        internalSetPadding(mUserPaddingLeftInitial, t, mUserPaddingRightInitial, b);
    }
    /** The padding as it is to be, neither of the setters called, which an app may override: the platform's own views add to it here. */
    protected void internalSetPadding(int l, int t, int r, int b) {
        mUserPaddingLeft = l;
        mUserPaddingRight = r;
        mUserPaddingBottom = b;
        /* (Bars that lie beside what is in the view have their room there.) */
        if ((mScrollBarStyle & SCROLLBARS_INSIDE_INSET) != 0) {
            if (mVerticalScrollBar) {
                if (mScrollBarPosition == SCROLLBAR_POSITION_LEFT || mScrollBarPosition == SCROLLBAR_POSITION_DEFAULT && isLayoutRtl()) l += getVerticalScrollbarWidth(); else r += getVerticalScrollbarWidth();
            }
            if (mHorizontalScrollBar) b += getHorizontalScrollbarHeight();
        }
        if (mPaddingLeft == l && mPaddingTop == t && mPaddingRight == r && mPaddingBottom == b) return;
        mPaddingLeft = l; mPaddingTop = t; mPaddingRight = r; mPaddingBottom = b;
        meglerPaddingSet();
        requestLayout(); invalidate(true);
    }
    void meglerPaddingSet() {}
    protected void recomputePadding() { internalSetPadding(mUserPaddingLeft, mPaddingTop, mUserPaddingRight, mUserPaddingBottom); }
    boolean isPaddingResolved() { return (mResolved & PADDING_RESOLVED) != 0; }
    public void resetResolvedPadding() { resetResolvedPaddingInternal(); }
    final void resetResolvedPaddingInternal() { mResolved &= ~PADDING_RESOLVED; }
    /** The paddings at the start and the end put on the sides those are, now that the direction is known. */
    public void resolvePadding() {
        if (!isRtlCompatibilityMode()) {
            if (mBackground != null && (!mLeftPaddingDefined || !mRightPaddingDefined)) {
                final Rect p = new Rect();
                mBackground.getPadding(p);
                if (!mLeftPaddingDefined) mUserPaddingLeftInitial = p.left;
                if (!mRightPaddingDefined) mUserPaddingRightInitial = p.right;
            }
            final boolean rtl = isLayoutRtl();
            final int left = rtl ? mUserPaddingEnd : mUserPaddingStart, right = rtl ? mUserPaddingStart : mUserPaddingEnd;
            mUserPaddingLeft = left != UNDEFINED_PADDING ? left : mUserPaddingLeftInitial;
            mUserPaddingRight = right != UNDEFINED_PADDING ? right : mUserPaddingRightInitial;
            if (mUserPaddingBottom < 0) mUserPaddingBottom = mPaddingBottom;
        }
        internalSetPadding(mUserPaddingLeft, mPaddingTop, mUserPaddingRight, mUserPaddingBottom);
        onRtlPropertiesChanged(getLayoutDirection());
        mResolved |= PADDING_RESOLVED;
    }
    public void resetPaddingToInitialValues() {
        final boolean rtl = isLayoutRtl(), none = isRtlCompatibilityMode();
        final int left = none ? -1 : rtl ? mUserPaddingEnd : mUserPaddingStart, right = none ? -1 : rtl ? mUserPaddingStart : mUserPaddingEnd;
        mPaddingLeft = left >= 0 ? left : mUserPaddingLeftInitial;
        mPaddingRight = right >= 0 ? right : mUserPaddingRightInitial;
    }
    public int getPaddingLeft() { if (!isPaddingResolved()) resolvePadding(); return mPaddingLeft; }
    public int getPaddingTop() { return mPaddingTop; }
    public int getPaddingRight() { if (!isPaddingResolved()) resolvePadding(); return mPaddingRight; }
    public int getPaddingBottom() { return mPaddingBottom; }
    public int getPaddingStart() { if (!isPaddingResolved()) resolvePadding(); return isLayoutRtl() ? mPaddingRight : mPaddingLeft; }
    public int getPaddingEnd() { if (!isPaddingResolved()) resolvePadding(); return isLayoutRtl() ? mPaddingLeft : mPaddingRight; }
    public boolean hasOverlappingRendering() { return true; }
    private int mOverlapping = -1;      /* said by the app: 0 or 1 */
    public void forceHasOverlappingRendering(boolean b) { mOverlapping = b ? 1 : 0; }
    public final boolean getHasOverlappingRendering() { return mOverlapping >= 0 ? mOverlapping == 1 : hasOverlappingRendering(); }

    // ---- geometry
    public final int getWidth() { return mRight - mLeft; }
    public final int getHeight() { return mBottom - mTop; }
    public final int getLeft() { return mLeft; }
    public final int getTop() { return mTop; }
    public final int getRight() { return mRight; }
    public final int getBottom() { return mBottom; }
    public final void setLeft(int l) { if (l != mLeft) { int ow = getWidth(); invalidateParent(); mLeft = l; sizeChange(getWidth(), getHeight(), ow, getHeight()); } }
    public final void setTop(int t) { if (t != mTop) { int oh = getHeight(); invalidateParent(); mTop = t; sizeChange(getWidth(), getHeight(), getWidth(), oh); } }
    public final void setRight(int r) { if (r != mRight) { int ow = getWidth(); invalidateParent(); mRight = r; sizeChange(getWidth(), getHeight(), ow, getHeight()); } }
    public final void setBottom(int b) { if (b != mBottom) { int oh = getHeight(); invalidateParent(); mBottom = b; sizeChange(getWidth(), getHeight(), getWidth(), oh); } }
    public void setLeftTopRightBottom(int l, int t, int r, int b) { setFrame(l, t, r, b); }
    private void sizeChange(int w, int h, int ow, int oh) {
        mMatrixDirty = true;
        mHighlightMoved = true;
        onSizeChanged(w, h, ow, oh);
        // (Before its first layout, or with one asked for, the layout's end looks at the focus: layout.)
        if (!focusBeforeP() && isLayoutValid() && !(mParent != null && mParent.isLayoutSuppressed())) {
            if (w <= 0 || h <= 0) { if (hasFocus()) meglerGiveUpFocus(); }
            else if ((ow <= 0 || oh <= 0) && canTakeFocus()) meglerFocusAvailable();
        }
        if (mBackground != null) mBackground.setBounds(0, 0, w, h);
        invalidate(true);
    }
    public float getX() { return mLeft + mTranslationX; }
    public float getY() { return mTop + mTranslationY; }
    public float getZ() { return mElevation + mTranslationZ; }
    public void setX(float x) { setTranslationX(x - mLeft); }
    public void setY(float y) { setTranslationY(y - mTop); }
    public void setZ(float z) { setTranslationZ(z - mElevation); }
    public void offsetLeftAndRight(int o) { if (o != 0) { meglerMoves(); mLeft += o; mRight += o; invalidateParent(); } }
    public void offsetTopAndBottom(int o) { if (o != 0) { meglerMoves(); mTop += o; mBottom += o; invalidateParent(); } }
    public void getHitRect(Rect out) {
        if (hasIdentityMatrix()) out.set(mLeft, mTop, mRight, mBottom);
        else { RectF r = new RectF(0, 0, getWidth(), getHeight()); getMatrix().mapRect(r); r.offset(mLeft, mTop); out.set((int) Math.floor(r.left), (int) Math.floor(r.top), (int) Math.ceil(r.right), (int) Math.ceil(r.bottom)); }
    }
    public void getDrawingRect(Rect out) { out.set(mScrollX, mScrollY, mScrollX + getWidth(), mScrollY + getHeight()); }
    public final boolean getLocalVisibleRect(Rect r) { Point o = new Point(); if (getGlobalVisibleRect(r, o)) { r.offset(-o.x, -o.y); return true; } return false; }
    public final boolean getGlobalVisibleRect(Rect r) { return getGlobalVisibleRect(r, null); }
    /*
     * Megler: where no view on the way up is transformed, one walk: each ancestor's place in the window is this view's less
     * the offsets below it. The original walked up again from every ancestor, a walk for each, and through a transformed
     * view it still does (meglerGlobalVisibleRectWalks). Spotify asks for every view it shows, to log what is seen, all the
     * time: once its main thread spent 34 s on input and messages and drew one frame, a fifth of it the collector's
     * (package 663); getLocationInWindow likewise makes nothing now where nothing is transformed.
     */
    public boolean getGlobalVisibleRect(Rect r, Point globalOffset) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return false;
        int x = 0, y = 0;
        for (View v = this; v != null; v = v.mParent) {
            if (!v.hasIdentityMatrix()) return meglerGlobalVisibleRectWalks(r, globalOffset);
            x += v.mLeft;
            y += v.mTop;
            if (v.mParent != null) {
                x -= v.mParent.mScrollX;
                y -= v.mParent.mScrollY;
            }
        }
        r.set(x, y, x + w, y + h);
        if (globalOffset != null) globalOffset.set(x - mScrollX, y - mScrollY);
        for (View v = this; v.mParent != null; v = v.mParent) {
            ViewGroup p = v.mParent;
            x -= v.mLeft - p.mScrollX;
            y -= v.mTop - p.mScrollY;
            // (cut as ViewGroup.getChildVisibleRect cuts it)
            final int pw = p.getWidth(), ph = p.getHeight();
            if ((p.mParent == null || p.mParent.getClipChildren()) && !r.intersect(x, y, x + pw, y + ph)) return false;
            if ((p.mGroupFlags & ViewGroup.CLIP_TO_PADDING_MASK) == ViewGroup.CLIP_TO_PADDING_MASK
                    && !r.intersect(x + p.mPaddingLeft, y + p.mPaddingTop, x + pw - p.mPaddingRight, y + ph - p.mPaddingBottom)) return false;
            final Rect clip = ((View) p).mClipBounds;
            if (clip != null && !r.intersect(x + clip.left, y + clip.top, x + clip.right, y + clip.bottom)) return false;
        }
        return mRoot == null || r.intersect(0, 0, mRoot.width(), mRoot.height());
    }
    /*
     * Through a transformed view, one walk too, as Android's ViewGroup.getChildVisibleRect makes it: the rectangle in each
     * parent's coordinates -- through the view's transformation, its place in the parent -- cut to the parent. Before, every
     * ancestor's place in the window was walked for again (getLocationInWindow), two arrays made at each, and the
     * rectangle kept the view's own size through a scale. ReVanced Extended asks for every view of YouTube's watch page,
     * whose panel is moved, before every frame (its dislike counts): up to a third of the main thread's samples were these
     * walks on a user's Lumia (0.1.0.734).
     */
    private boolean meglerGlobalVisibleRectWalks(Rect r, Point globalOffset) {
        RectF f = new RectF(0, 0, getWidth(), getHeight());
        float ox = -mScrollX, oy = -mScrollY;
        float[] at = null;
        View v = this;
        for (; v.mParent != null; v = v.mParent) {
            ViewGroup p = v.mParent;
            if (!v.hasIdentityMatrix()) {
                Matrix m = v.getMatrix();
                m.mapRect(f);
                if (globalOffset != null) {
                    if (at == null) at = new float[2];
                    at[0] = ox;
                    at[1] = oy;
                    m.mapPoints(at);
                    ox = at[0];
                    oy = at[1];
                }
            }
            float dx = v.mLeft - p.mScrollX, dy = v.mTop - p.mScrollY;
            f.offset(dx, dy);
            ox += dx;
            oy += dy;
            final int pw = p.getWidth(), ph = p.getHeight();
            if ((p.mParent == null || p.mParent.getClipChildren()) && !f.intersect(0, 0, pw, ph)) return false;
            if ((p.mGroupFlags & ViewGroup.CLIP_TO_PADDING_MASK) == ViewGroup.CLIP_TO_PADDING_MASK
                    && !f.intersect(p.mPaddingLeft, p.mPaddingTop, pw - p.mPaddingRight, ph - p.mPaddingBottom)) return false;
            final Rect clip = ((View) p).mClipBounds;
            if (clip != null && !f.intersect(clip.left, clip.top, clip.right, clip.bottom)) return false;
        }
        // (the window's own view at its place, as the walk without transformations takes it)
        f.offset(v.mLeft, v.mTop);
        r.set((int) Math.floor(f.left), (int) Math.floor(f.top), (int) Math.ceil(f.right), (int) Math.ceil(f.bottom));
        if (globalOffset != null) globalOffset.set(Math.round(ox + v.mLeft), Math.round(oy + v.mTop));
        return mRoot == null || r.intersect(0, 0, mRoot.width(), mRoot.height());
    }
    public void getLocationOnScreen(int[] out) { getLocationInWindow(out); if (mRoot != null) { out[0] += mRoot.windowX(); out[1] += mRoot.windowY(); } }
    public void getLocationInWindow(int[] out) {
        if (out == null || out.length < 2) throw new IllegalArgumentException("outLocation must be an array of two integers");
        toWindow(out, 0, 0);
    }
    /** A place in the view, where it is in the window: through what each view over it is scrolled and turned by. */
    public void transformFromViewToWindowSpace(int[] at) {
        if (at == null || at.length < 2) throw new IllegalArgumentException("inOutLocation must be an array of two integers");
        toWindow(at, at[0], at[1]);
    }
    private void toWindow(int[] out, float x, float y) {
        float[] p = null;
        for (View v = this; v != null; v = v.mParent) {
            if (!v.hasIdentityMatrix()) {
                if (p == null) p = new float[2];
                p[0] = x;
                p[1] = y;
                v.getMatrix().mapPoints(p);
                x = p[0];
                y = p[1];
            }
            x += v.mLeft;
            y += v.mTop;
            if (v.mParent != null) {
                x -= v.mParent.mScrollX;
                y -= v.mParent.mScrollY;
            }
        }
        out[0] = Math.round(x);
        out[1] = Math.round(y);
    }
    public void getLocationInSurface(int[] out) { getLocationInWindow(out); }
    public void getWindowVisibleDisplayFrame(Rect r) { if (mRoot != null) mRoot.visibleDisplayFrame(r); else r.set(0, 0, megler.Native.screenWidth(), megler.Native.screenHeight()); }
    public void getWindowDisplayFrame(Rect r) { getWindowVisibleDisplayFrame(r); }
    public void setClipBounds(Rect r) { mClipBounds = r == null ? null : new Rect(r); invalidate(true); invalidateParent(); }
    public Rect getClipBounds() { return mClipBounds == null ? null : new Rect(mClipBounds); }
    public boolean getClipBounds(Rect out) { if (mClipBounds == null) return false; out.set(mClipBounds); return true; }
    public void setClipToOutline(boolean c) { if (c) mPrivateFlags |= PFLAG_CLIP_TO_OUTLINE; else mPrivateFlags &= ~PFLAG_CLIP_TO_OUTLINE; invalidate(true); invalidateParent(); }
    public final boolean getClipToOutline() { return (mPrivateFlags & PFLAG_CLIP_TO_OUTLINE) != 0; }
    public void setOutlineProvider(ViewOutlineProvider p) { mOutlineProvider = p; invalidateOutline(); }
    public ViewOutlineProvider getOutlineProvider() { return mOutlineProvider; }
    public void invalidateOutline() { invalidate(true); invalidateParent(); }
    /* (The shadow's two colours are the view's node's: a view that never sets one, nor casts one, needs none for it.) */
    public void setOutlineAmbientShadowColor(int c) { if (c != getOutlineAmbientShadowColor()) { meglerNode().setAmbientShadowColor(c); invalidateParent(); } }
    public int getOutlineAmbientShadowColor() { return mMeglerNode != null ? mMeglerNode.getAmbientShadowColor() : 0xFF000000; }
    public void setOutlineSpotShadowColor(int c) { if (c != getOutlineSpotShadowColor()) { meglerNode().setSpotShadowColor(c); invalidateParent(); } }
    public int getOutlineSpotShadowColor() { return mMeglerNode != null ? mMeglerNode.getSpotShadowColor() : 0xFF000000; }
    public float getElevation() { return mElevation; }
    public void setElevation(float e) { if (e != mElevation) { mElevation = number(e, "elevation"); meglerRaised(); } }
    /** Megler: the view stands at another height: its node is told, for its shadow, and its parent, which draws the higher ones later and each shadow where it belongs. */
    private void meglerRaised() {
        if (mMeglerNode != null) { mMeglerNode.setElevation(mElevation); mMeglerNode.setTranslationZ(mTranslationZ); }
        invalidateParent();
    }
    private java.util.List<Rect> mGestureExclusions;           /* (kept: no gesture of the system's begins in an app's window here) */
    public void setSystemGestureExclusionRects(java.util.List<Rect> r) {
        if (r.isEmpty() && mGestureExclusions == null) return;
        mGestureExclusions = new ArrayList<>(r);
    }
    public void setTouchDelegate(TouchDelegate d) { mTouchDelegate = d; }
    public TouchDelegate getTouchDelegate() { return mTouchDelegate; }

    // ---- transforms
    /* What is no number is refused, to an app written for Android 9 or later; an older one gets the nearest, 0 for NaN. */
    private static float number(float v, String name) {
        if (v >= -Float.MAX_VALUE && v <= Float.MAX_VALUE) return v;
        if (megler.Manifest.targetSdk >= 28)
            throw new IllegalArgumentException(v != v ? "Cannot set '" + name + "' to Float.NaN" : "Cannot set '" + name + "' to " + v + ", the value must be " + (v < 0 ? ">= " + -Float.MAX_VALUE : "<= " + Float.MAX_VALUE));
        return v != v ? 0 : v < 0 ? -Float.MAX_VALUE : Float.MAX_VALUE;
    }
    public float getAlpha() { return mAlpha; }
    public void setAlpha(float a) {
        if (a == mAlpha) return;
        mAlpha = a;
        /* (One that says it draws itself at that strength is drawn as it draws itself.) */
        if (onSetAlpha((int) (a * 255))) { mPrivateFlags |= PFLAG_ALPHA_SET; invalidate(true); }
        else mPrivateFlags &= ~PFLAG_ALPHA_SET;
        if (meglerStrength() > MEGLER_FAINT) meglerSubtreeShown();
        invalidateParent();
    }
    /* What the view is drawn at by whoever draws it, and what is too little to be drawn at all. */
    private float meglerStrength() { return (mPrivateFlags & PFLAG_ALPHA_SET) != 0 ? mTransitionAlpha : mAlpha * mTransitionAlpha; }
    private static final float MEGLER_FAINT = 0.002f;
    /** What a transition makes of its alpha, beside its own: androidx's Fade sets it, and leaves the view's own as it is. */
    public void setTransitionAlpha(float a) { if (a != mTransitionAlpha) { mTransitionAlpha = a; if (meglerStrength() > MEGLER_FAINT) meglerSubtreeShown(); invalidateParent(); } }
    public float getTransitionAlpha() { return mTransitionAlpha; }
    private float mTransitionAlpha = 1;
    public float getTranslationX() { return mTranslationX; }
    public void setTranslationX(float t) { if (t != mTranslationX) { invalidateParent(); mTranslationX = t; mMatrixDirty = true; invalidateParent(); } }
    public float getTranslationY() { return mTranslationY; }
    public void setTranslationY(float t) { if (t != mTranslationY) { invalidateParent(); mTranslationY = t; mMatrixDirty = true; invalidateParent(); } }
    public float getTranslationZ() { return mTranslationZ; }
    public void setTranslationZ(float t) { if (t != mTranslationZ) { mTranslationZ = number(t, "translationZ"); meglerRaised(); } }
    /**
     * Megler: what is about to move the view: the place it leaves drawn again, where the frame walk (megler.Gfx.damage) does
     * not find it -- of a view that draws through no list of its own but by calls in its parent's (meglerListable: a
     * TextureView, a SurfaceView, a WebView), and of every view where the walk is turned off. The walk leaves what changed in
     * a View's list to the View, and these said only where they are now: a video in a TextureView turned by 20 degrees and
     * set back left its corners on the screen, as one shrunk by setScaleX for a sheet of comments leaves its sides.
     */
    private void meglerMoves() { if (!meglerListable() || !megler.ViewRoot.meglerNodeDamage()) invalidateParent(); }
    public float getScaleX() { return mScaleX; }
    public void setScaleX(float s) { if (s != mScaleX) { meglerMoves(); mScaleX = number(s, "scaleX"); mMatrixDirty = true; invalidateParent(); } }
    public float getScaleY() { return mScaleY; }
    public void setScaleY(float s) { if (s != mScaleY) { meglerMoves(); mScaleY = number(s, "scaleY"); mMatrixDirty = true; invalidateParent(); } }
    public float getRotation() { return mRotation; }
    public void setRotation(float r) { if (r != mRotation) { meglerMoves(); mRotation = r; mMatrixDirty = true; invalidateParent(); } }
    public float getRotationX() { return mRotationX; }
    public void setRotationX(float r) { if (r != mRotationX) { meglerMoves(); mRotationX = r; mMatrixDirty = true; invalidateParent(); } }
    public float getRotationY() { return mRotationY; }
    public void setRotationY(float r) { if (r != mRotationY) { meglerMoves(); mRotationY = r; mMatrixDirty = true; invalidateParent(); } }
    public float getPivotX() { return (mPrivateFlags & PFLAG_HAS_PIVOT) != 0 ? mPivotX : getWidth() / 2f; }
    public float getPivotY() { return (mPrivateFlags & PFLAG_HAS_PIVOT) != 0 ? mPivotY : getHeight() / 2f; }
    public void setPivotX(float p) { meglerMoves(); if ((mPrivateFlags & PFLAG_HAS_PIVOT) == 0) mPivotY = getHeight() / 2f; mPrivateFlags |= PFLAG_HAS_PIVOT; mPivotX = p; mMatrixDirty = true; invalidateParent(); }
    public void setPivotY(float p) { meglerMoves(); if ((mPrivateFlags & PFLAG_HAS_PIVOT) == 0) mPivotX = getWidth() / 2f; mPrivateFlags |= PFLAG_HAS_PIVOT; mPivotY = p; mMatrixDirty = true; invalidateParent(); }
    public boolean isPivotSet() { return (mPrivateFlags & PFLAG_HAS_PIVOT) != 0; }
    public void resetPivot() { meglerMoves(); mPrivateFlags &= ~PFLAG_HAS_PIVOT; mMatrixDirty = true; invalidateParent(); }
    public void setCameraDistance(float d) {}
    public float getCameraDistance() { return 1280; }
    /* A transition's own matrix (AndroidX's ChangeTransform, a shared element between two fragments): over the view as it is drawn, before its own
       transform, and touches know nothing of it. It was not drawn: the element stood at its end from the start. */
    private Matrix mMeglerAnimationMatrix;
    public void setAnimationMatrix(Matrix m) {
        if (m == null && mMeglerAnimationMatrix == null) return;
        invalidateParent();
        mMeglerAnimationMatrix = m == null ? null : new Matrix(m);
        invalidateParent();
    }
    public Matrix getAnimationMatrix() { return mMeglerAnimationMatrix == null ? null : new Matrix(mMeglerAnimationMatrix); }
    public boolean hasIdentityMatrix() {
        return mTranslationX == 0 && mTranslationY == 0 && mScaleX == 1 && mScaleY == 1 && mRotation == 0 && mRotationX == 0 && mRotationY == 0;
    }
    public Matrix getMatrix() {
        if (mMatrix == null) { mMatrix = new Matrix(); mMatrixDirty = true; }
        if (mMatrixDirty) {
            Matrix m = mMatrix;
            m.reset();
            float px = getPivotX(), py = getPivotY();
            // rotations about X and Y show as a scale (no perspective here)
            float sx = mScaleX * (float) Math.cos(Math.toRadians(mRotationY)), sy = mScaleY * (float) Math.cos(Math.toRadians(mRotationX));
            m.setTranslate(mTranslationX, mTranslationY);
            m.preRotate(mRotation, px, py);
            m.preScale(sx, sy, px, py);
            mMatrixDirty = false;
            if (mInverse == null) mInverse = new Matrix();
            m.invert(mInverse);
        }
        return mMatrix;
    }
    /* The inverse of the view's matrix, from getMatrix() as the view gives it: a view that gives its own (Telegram's) left
       the one kept here unmade, and a touch on a transformed child ended the app in a NullPointerException (package 545). */
    final Matrix inverseMatrix() {
        Matrix m = getMatrix();
        if (m == mMatrix && mInverse != null) return mInverse;
        Matrix inverse = new Matrix();
        m.invert(inverse);
        return inverse;
    }
    public ViewPropertyAnimator animate() { if (mAnimator == null) mAnimator = new ViewPropertyAnimator(this); return mAnimator; }
    public void startAnimation(Animation a) { a.setStartTime(Animation.START_ON_FIRST_FRAME); setAnimation(a); invalidateParent(); }
    public void setAnimation(Animation a) { mAnimation = a; if (a != null) { a.reset(); meglerSubtreeShown(); } }
    public Animation getAnimation() { return mAnimation; }
    public void clearAnimation() { if (mAnimation != null) { mAnimation.detach(); mAnimation = null; invalidateParent(); } }
    /** Megler: one it had, back as it is after a detach (ViewGroup.meglerLetGo). */
    final void meglerKeepAnimation(Animation a) { mAnimation = a; if (a != null) meglerSubtreeShown(); }
    protected void onAnimationStart() { mAnimationStarted = true; }
    protected void onAnimationEnd() { mAnimationStarted = false; }
    /**
     * What it shows is not all in its data: an animation of its own is under way (ViewPropertyAnimator), or an app says so. A list leaves such a view alone
     * and does not give it to another row. Counted; its parents hear of the first and of the last.
     */
    public boolean hasTransientState() { return mTransientStateCount > 0; }
    public void setHasTransientState(boolean t) {
        final boolean had = hasTransientState();
        mTransientStateCount += t ? 1 : -1;
        if (mTransientStateCount < 0) {
            mTransientStateCount = 0;
            android.util.Log.e("View", "hasTransientState decremented below 0: unmatched pair of setHasTransientState calls");
        }
        if (mParent != null && hasTransientState() != had) mParent.childHasTransientStateChanged(this, !had);
    }
    private int mTransientStateCount;

    // ---- measure and layout
    public final int getMeasuredWidth() { return mMeasuredWidth & MEASURED_SIZE_MASK; }
    public final int getMeasuredWidthAndState() { return mMeasuredWidth; }
    public final int getMeasuredHeight() { return mMeasuredHeight & MEASURED_SIZE_MASK; }
    public final int getMeasuredHeightAndState() { return mMeasuredHeight; }
    public final int getMeasuredState() { return (mMeasuredWidth & MEASURED_STATE_MASK) | ((mMeasuredHeight >> MEASURED_HEIGHT_STATE_SHIFT) & (MEASURED_STATE_MASK >> MEASURED_HEIGHT_STATE_SHIFT)); }
    protected final void setMeasuredDimension(int w, int h) { mMeasuredWidth = w; mMeasuredHeight = h; }
    public int getMinimumWidth() { return mMinWidth; }
    public int getMinimumHeight() { return mMinHeight; }
    public void setMinimumWidth(int w) { mMinWidth = w; requestLayout(); }
    public void setMinimumHeight(int h) { mMinHeight = h; requestLayout(); }
    protected int getSuggestedMinimumWidth() { return mBackground == null ? mMinWidth : Math.max(mMinWidth, mBackground.getMinimumWidth()); }
    protected int getSuggestedMinimumHeight() { return mBackground == null ? mMinHeight : Math.max(mMinHeight, mBackground.getMinimumHeight()); }
    public static int getDefaultSize(int size, int spec) {
        int mode = MeasureSpec.getMode(spec), s = MeasureSpec.getSize(spec);
        return mode == MeasureSpec.UNSPECIFIED ? size : s;
    }
    public static int resolveSize(int size, int spec) { return resolveSizeAndState(size, spec, 0) & MEASURED_SIZE_MASK; }
    public static int resolveSizeAndState(int size, int spec, int childState) {
        int mode = MeasureSpec.getMode(spec), s = MeasureSpec.getSize(spec), r;
        if (mode == MeasureSpec.AT_MOST) r = s < size ? s | MEASURED_STATE_TOO_SMALL : size;
        else if (mode == MeasureSpec.EXACTLY) r = s;
        else r = size;
        return r | (childState & MEASURED_STATE_MASK);
    }
    public static int combineMeasuredStates(int a, int b) { return a | b; }
    protected void onMeasure(int ws, int hs) { setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), ws), getDefaultSize(getSuggestedMinimumHeight(), hs)); }
    /*
     * As Android's: what it measured since it last asked for a layout is known by the sizes it was asked for (the last sixteen), and it is not measured
     * for one of them again. A parent may ask a child twice in each of its own layouts, of other sizes each time -- a RelativeLayout, a LinearLayout with
     * weights --, and the child and all that is in it was measured both times, though nothing had changed there: twice for each such parent above it,
     * and as often for each view that had asked for a layout somewhere else. Nor is it measured for exactly the size it has (an app for Android 6 or
     * earlier excepted, whose weights count on it).
     */
    private static final int MEASURES = 16;
    private long[] mMeasuredFor;            /* the sizes asked for and what it measured, by turns */
    private int mMeasuredForCount, mMeasuredForNext;
    public final void measure(int ws, int hs) {
        final boolean force = (mPrivateFlags & PFLAG_FORCE_LAYOUT) != 0, changed = ws != mOldWidthSpec || hs != mOldHeightSpec;
        if (!force && !changed) return;
        final long asked = (long) ws << 32 | hs & 0xffffffffL;
        int at = 0;
        if (force || sAlwaysRemeasureExactly || MeasureSpec.getMode(ws) != MeasureSpec.EXACTLY || MeasureSpec.getMode(hs) != MeasureSpec.EXACTLY
            || getMeasuredWidth() != MeasureSpec.getSize(ws) || getMeasuredHeight() != MeasureSpec.getSize(hs)) {
            // (With it the layout parameters' start and end, as Android does before measuring: ConstraintLayout's need it. And before what was measured is looked for: a view told of its direction
            // may ask for a layout, and all is forgotten then. Looked for before it, Opera Mini's start page ended the app: "length=4; index=5".)
            resolveRtlPropertiesIfNeeded();
            while (at < mMeasuredForCount && mMeasuredFor[2 * at] != asked) at++;
            if (force || at == mMeasuredForCount || sIgnoreMeasureCache) {
                onMeasure(ws, hs);
                mPrivateFlags &= ~PFLAG_MEASURE_BEFORE_LAYOUT;
            } else {
                final long size = mMeasuredFor[2 * at + 1];
                mMeasuredWidth = (int) (size >> 32);
                mMeasuredHeight = (int) size;
                mPrivateFlags |= PFLAG_MEASURE_BEFORE_LAYOUT;
            }
            mPrivateFlags |= PFLAG_LAYOUT_REQUIRED;
        }
        mOldWidthSpec = ws; mOldHeightSpec = hs;
        /* (Looked for again: what it measured may have asked for a layout, and all is forgotten then.) */
        at = 0;
        while (at < mMeasuredForCount && mMeasuredFor[2 * at] != asked) at++;
        if (at == mMeasuredForCount) {
            if (mMeasuredForCount < MEASURES) {
                at = mMeasuredForCount++;
                if (mMeasuredFor == null) mMeasuredFor = new long[4];
                else if (2 * at == mMeasuredFor.length) mMeasuredFor = java.util.Arrays.copyOf(mMeasuredFor, 4 * at);
            } else {
                at = mMeasuredForNext;
                mMeasuredForNext = (at + 1) % MEASURES;
            }
            mMeasuredFor[2 * at] = asked;
        }
        mMeasuredFor[2 * at + 1] = (long) mMeasuredWidth << 32 | mMeasuredHeight & 0xffffffffL;
    }
    public void layout(int l, int t, int r, int b) {
        if ((mPrivateFlags & PFLAG_MEASURE_BEFORE_LAYOUT) != 0) {
            onMeasure(mOldWidthSpec, mOldHeightSpec);
            mPrivateFlags &= ~PFLAG_MEASURE_BEFORE_LAYOUT;
        }
        int ol = mLeft, ot = mTop, or = mRight, ob = mBottom;
        boolean changed = setFrame(l, t, r, b);
        if (changed || (mPrivateFlags & PFLAG_LAYOUT_REQUIRED) != 0) {
            onLayout(changed, l, t, r, b);
            mPrivateFlags &= ~PFLAG_LAYOUT_REQUIRED;
            if (mOnLayoutChange != null) for (OnLayoutChangeListener li : new ArrayList<>(mOnLayoutChange)) li.onLayoutChange(this, l, t, r, b, ol, ot, or, ob);
        }
        final boolean valid = isLayoutValid();
        mPrivateFlags &= ~PFLAG_FORCE_LAYOUT;
        mPrivateFlags |= PFLAG_IS_LAID_OUT;
        if (!valid && isFocused() || (mPrivateFlags & PFLAG_WANTS_FOCUS) != 0) layoutFocus(valid);
    }
    /*
     * As Android's: a view that was given the focus before it was laid out -- as it is made, usually -- may turn out to have no
     * size, and cannot have it then: a parent that was asked for it gives it to another it holds, or it is given up. (Outside
     * of the window's layout no parent's may follow: given up at once.)
     */
    private void layoutFocus(boolean valid) {
        mPrivateFlags &= ~PFLAG_WANTS_FOCUS;
        if (!valid && isFocused()) {
            if (canTakeFocus()) clearParentsWantFocus();
            else if (mRoot == null || !mRoot.isInLayout()) { clearFocusInternal(null, true, false); clearParentsWantFocus(); }
            else if (!hasParentWantsFocus()) clearFocusInternal(null, true, false);
            return;
        }
        final View focused = findFocus();
        if (focused != null && !restoreDefaultFocus() && !hasParentWantsFocus()) focused.clearFocusInternal(null, true, false);
    }
    protected boolean setFrame(int l, int t, int r, int b) {
        if (mLeft == l && mRight == r && mTop == t && mBottom == b) return false;
        int ow = mRight - mLeft, oh = mBottom - mTop, nw = r - l, nh = b - t;
        invalidateParent();
        mLeft = l; mTop = t; mRight = r; mBottom = b;
        mPrivateFlags |= PFLAG_HAS_BOUNDS;
        if (ow != nw || oh != nh) sizeChange(nw, nh, ow, oh);
        else mMatrixDirty = true;
        invalidateParent();
        return true;
    }
    protected void onLayout(boolean changed, int l, int t, int r, int b) {}
    protected void onSizeChanged(int w, int h, int ow, int oh) {}
    /*
     * The view whose requestLayout is going up its parents now (Android's AttachInfo.mViewRequestingLayout): only that view is
     * told to its window when it asks while the window is being laid out (megler.ViewRoot.requestLayoutDuringLayout). Its
     * parents, being laid out, have their own request set, so the request stopped at them and was gone when their layout
     * ended -- the view left asking for good, every later request of it and of its children stopping at it: YouTube's
     * watch page kept its panel's views at 0x0 under the player (0.1.0.708).
     */
    private static View sRequestingLayout;
    /** The view whose requestLayout is going up now, for megler.ViewRoot to name what keeps a window laid out. */
    public static View meglerRequestingLayout() { return sRequestingLayout; }
    public void requestLayout() {
        mMeasuredForCount = mMeasuredForNext = 0;
        boolean first = sRequestingLayout == null;
        if (first) {
            megler.ViewRoot r = mRoot;
            if (r != null && r.isInLayout() && !r.requestLayoutDuringLayout(this)) return;
            sRequestingLayout = this;
        }
        try {
            mPrivateFlags |= PFLAG_FORCE_LAYOUT;
            mOldWidthSpec = Integer.MIN_VALUE;
            if (mParent != null && !mParent.isLayoutRequested()) mParent.requestLayout();
            else if (mParent == null && mRoot != null && mMeglerLeaves == null) mRoot.requestLayout();
        } finally {
            if (first) sRequestingLayout = null;
        }
    }
    /** For megler.ViewRoot's second layout pass: whether this view still asks for layout. */
    public final boolean meglerLayoutForced() { return (mPrivateFlags & PFLAG_FORCE_LAYOUT) != 0; }
    /** ... its request and its parents' taken back (those that still ask), so that asking again goes up to the window. */
    public final void meglerUnforceLayoutUp() {
        for (View v = this; v != null && (v.mPrivateFlags & PFLAG_FORCE_LAYOUT) != 0; v = v.mParent instanceof View ? (View) v.mParent : null)
            v.mPrivateFlags &= ~PFLAG_FORCE_LAYOUT;
    }
    public void forceLayout() { mMeasuredForCount = mMeasuredForNext = 0; mPrivateFlags |= PFLAG_FORCE_LAYOUT; mOldWidthSpec = Integer.MIN_VALUE; }
    public void addOnLayoutChangeListener(OnLayoutChangeListener l) { if (mOnLayoutChange == null) mOnLayoutChange = new ArrayList<>(); mOnLayoutChange.add(l); }
    public void removeOnLayoutChangeListener(OnLayoutChangeListener l) { if (mOnLayoutChange != null) mOnLayoutChange.remove(l); }
    public ViewGroup.LayoutParams getLayoutParams() { return mLayoutParams; }
    public void setLayoutParams(ViewGroup.LayoutParams p) {
        if (p == null) throw new NullPointerException("Layout parameters cannot be null");
        mLayoutParams = p;
        resolveLayoutParams();
        if (mParent != null) mParent.onSetLayoutParams(this, p);
        requestLayout();
    }
    public int getBaseline() { return -1; }
    protected void onConfigurationChanged(android.content.res.Configuration c) {}
    public void dispatchConfigurationChanged(android.content.res.Configuration c) { onConfigurationChanged(c); }

    // ---- insets
    /*
     * As Android's: a view that has a fitSystemWindows of its own, the insets' way before Android 5, is asked by that, and
     * what the app calls by that name goes the newer way, through the listener and onApplyWindowInsets. It was called by
     * nothing here, and a page that made room for the bars or the keyboard in it made none.
     */
    public WindowInsets onApplyWindowInsets(WindowInsets i) {
        final Rect r = i.getSystemWindowInsetsAsRect();
        return ((mPrivateFlags & PFLAG_FITTING_SYSTEM_WINDOWS) == 0 ? fitSystemWindows(r) : fitSystemWindowsInt(r)) ? i.consumeSystemWindowInsets() : i;
    }
    public WindowInsets dispatchApplyWindowInsets(WindowInsets i) {
        mLastInsets = i;
        mPrivateFlags |= PFLAG_APPLYING_INSETS;
        try {
            return mOnApplyInsets != null ? mOnApplyInsets.onApplyWindowInsets(this, i) : onApplyWindowInsets(i);
        } finally {
            mPrivateFlags &= ~PFLAG_APPLYING_INSETS;
        }
    }
    public void setOnApplyWindowInsetsListener(OnApplyWindowInsetsListener l) { mOnApplyInsets = l; }
    public WindowInsets getRootWindowInsets() { return mRoot != null ? mRoot.insets() : null; }
    /** Android's hidden word for the root of its window; null where it is in none. */
    public ViewRootImpl getViewRootImpl() { return mRoot != null ? mRoot.impl() : null; }
    /** Android's: what the views of a window share, of it what others read (ViewRootImpl). */
    static final class AttachInfo {
        View mRootView;
        ViewRootImpl mViewRootImpl;
        android.os.Handler mHandler;
        final android.graphics.Rect mVisibleInsets = new android.graphics.Rect();
    }
    public WindowInsets computeSystemWindowInsets(WindowInsets in, Rect outLocal) { outLocal.set(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()); return in.consumeSystemWindowInsets(); }
    public void requestApplyInsets() { if (mRoot != null) mRoot.requestApplyInsets(); }
    @Deprecated public void requestFitSystemWindows() { requestApplyInsets(); }
    @Deprecated protected boolean fitSystemWindows(Rect insets) {
        if ((mPrivateFlags & PFLAG_APPLYING_INSETS) != 0) return fitSystemWindowsInt(insets);
        if (insets == null) return false;
        mPrivateFlags |= PFLAG_FITTING_SYSTEM_WINDOWS;
        try { return dispatchApplyWindowInsets(new WindowInsets(insets)).isConsumed(); } finally { mPrivateFlags &= ~PFLAG_FITTING_SYSTEM_WINDOWS; }
    }
    private boolean fitSystemWindowsInt(Rect r) {
        if (!mFitsSystemWindows || meglerOptionalFitsNot()) return false;
        mUserPaddingStart = mUserPaddingEnd = UNDEFINED_PADDING;
        mUserPaddingLeftInitial = r.left;
        mUserPaddingRightInitial = r.right;
        internalSetPadding(r.left, r.top, r.right, r.bottom);
        return true;
    }
    /*
     * The view's callback of inset animations (the keyboard's coming and going, megler.ViewRoot), and its part of their
     * dispatch, as Android's: the callback's own answer, which a ViewGroup then hands its children unless the callback's
     * dispatch mode stops it there. The original kept no callback, and answered every dispatch with null.
     */
    private WindowInsetsAnimation.Callback mInsetsAnimationCallback;
    public void setWindowInsetsAnimationCallback(WindowInsetsAnimation.Callback cb) { mInsetsAnimationCallback = cb; }
    /** Megler: the callback set, for ViewGroup's dispatch. */
    public final WindowInsetsAnimation.Callback meglerInsetsAnimationCallback() { return mInsetsAnimationCallback; }
    public boolean hasWindowInsetsAnimationCallback() { return mInsetsAnimationCallback != null; }
    public void dispatchWindowInsetsAnimationPrepare(WindowInsetsAnimation animation) {
        if (mInsetsAnimationCallback != null) mInsetsAnimationCallback.onPrepare(animation);
    }
    public WindowInsetsAnimation.Bounds dispatchWindowInsetsAnimationStart(WindowInsetsAnimation animation, WindowInsetsAnimation.Bounds bounds) {
        if (mInsetsAnimationCallback == null) return bounds;
        WindowInsetsAnimation.Bounds b = mInsetsAnimationCallback.onStart(animation, bounds);
        return b != null ? b : bounds;
    }
    public WindowInsets dispatchWindowInsetsAnimationProgress(WindowInsets insets, java.util.List<WindowInsetsAnimation> running) {
        if (mInsetsAnimationCallback == null) return insets;
        WindowInsets i = mInsetsAnimationCallback.onProgress(insets, running);
        return i != null ? i : insets;
    }
    public void dispatchWindowInsetsAnimationEnd(WindowInsetsAnimation animation) {
        if (mInsetsAnimationCallback != null) mInsetsAnimationCallback.onEnd(animation);
    }
    public WindowInsetsController getWindowInsetsController() {
        if (mRoot != null) return mRoot.insetsController();
        // not attached yet (an activity's onCreate): its parents', up to the window's decor, which has one from the start
        ViewParent p = getParent();
        return p instanceof View ? ((View) p).getWindowInsetsController() : null;
    }
    /*
     * The window's are those of every view of it that is seen, put together (meglerSystemUi), as Android's collectViewAttributes
     * has them, asked again as a view with some of its own comes into the window, leaves it, or is shown or hidden. They were
     * the last ones given while the view was in a window: an activity that gives its decor's in onCreate, before its window is
     * there, kept its bars and was laid out beside them.
     */
    public void setSystemUiVisibility(int v) { if (v == mSystemUiVisibility) return; mSystemUiVisibility = v; if (mRoot != null) mRoot.systemUiChanged(); }
    int meglerSystemUi() { return mVisibility == VISIBLE ? mSystemUiVisibility : 0; }
    public final int meglerSystemUiOfAll() { return meglerSystemUi(); }
    public int getSystemUiVisibility() { return mSystemUiVisibility; }
    public int getWindowSystemUiVisibility() { return mRoot != null ? mRoot.systemUi() : mSystemUiVisibility; }
    public void setOnSystemUiVisibilityChangeListener(OnSystemUiVisibilityChangeListener l) { mOnSystemUi = l; }
    public void dispatchSystemUiVisibilityChanged(int v) { if (mOnSystemUi != null) mOnSystemUi.onSystemUiVisibilityChange(v); }
    public void onWindowSystemUiVisibilityChanged(int v) {}

    // ---- drawing
    /* As Android's invalidateInternal: the rectangle forms do not call the overridable invalidate(), which subclasses often
       override to invalidate their drawables (whose invalidateSelf comes back through invalidateDrawable) */
    private void invalidateMegler() {
        mPrivateFlags |= PFLAG_DIRTY;
        if (!meglerDefer()) meglerDirty(0, 0, getWidth(), getHeight(), true);
    }
    public void invalidate() { invalidateMegler(); }
    /*
     * Android's hidden invalidate(boolean), which is what the framework itself calls where a view's state changes under it --
     * a group as a child is added or removed, a view enabled, selected, padded, clipped, given a background or a size -- and
     * so what this framework calls there too: not the public invalidate(), which an app's view may have a method of its own
     * for. Telegram's UndoView has one that invalidates two of its fields, which its constructor sets after its first
     * addView: here addView called it, and the Profile screen ended there (NullPointerException in UndoView.invalidate).
     */
    public void invalidate(boolean invalidateCache) { invalidateMegler(); }
    public void invalidate(Rect dirty) {
        if (dirty == null) invalidateMegler();
        else meglerInvalidate(dirty.left, dirty.top, dirty.right, dirty.bottom);
    }
    public void invalidate(int l, int t, int r, int b) { meglerInvalidate(l, t, r, b); }
    /**
     * Megler: a rectangle of the view's content invalidated; one round all of the view's box as invalidate(). Android's
     * hardware-accelerated drawing takes no notice of the rectangle (since Android 5: all of what the view draws is recorded
     * again, and all of the view drawn), so one that is less than what changed shows it all there; here the walk finds what is
     * outside it (meglerDefer). With the rectangle alone a WebView's page could stay an old one: its scroll bar, fading, asked
     * for the strip it is in; Chromium was asked for the page's picture for that frame, a newer one than the last if tiles had
     * come meanwhile, and took it for shown, while all but the strip was the picture before. A WebView the walk cannot answer
     * for -- one with no list of its own -- is drawn whole.
     */
    private void meglerInvalidate(int l, int t, int r, int b) {
        mPrivateFlags |= PFLAG_DIRTY;
        final boolean walked = meglerDefer();
        l -= mScrollX;
        t -= mScrollY;
        r -= mScrollX;
        b -= mScrollY;
        if (walked && l <= 0 && t <= 0 && r >= getWidth() && b >= getHeight()) return;
        if (!walked && this instanceof android.webkit.WebView) meglerDirty(0, 0, getWidth(), getHeight(), true);
        else meglerDirty(l, t, r, b, true);
    }
    /*
     * Megler: the view's whole box invalidated, where it draws through a list of its own that was recorded before: what of it
     * changed is left to the frame walk (megler.Gfx.damage), which, once the list is recorded again, compares it with the one
     * the last frame drew call by call, and the nodes it draws with theirs, and has only what changed drawn again -- not the
     * whole box. Compose's view (AndroidComposeView) invalidates itself whole for a change of any of its layers, and Spotify
     * drew a third of the screen again in every frame for its progress bar (package 662); a view that invalidates itself
     * whole to move a caret or a highlight did as much. False, and the box asked for as before, for a view with no list yet,
     * one that is not visible (which asks for nothing), and everywhere with the flag no-node-damage.
     */
    private boolean meglerDefer() {
        android.graphics.RenderNode n = mMeglerNode;
        // (A window's own view, which has no list: what it draws itself is compared as a part of the frame.)
        final boolean root = mParent == null && mRoot != null && mRoot.getView() == this;
        if (root && mVisibility == VISIBLE && mAnimation == null && megler.ViewRoot.meglerNodeDamage()) {
            meglerListInvalid();
            if (n != null && n.hasDisplayList()) n.meglerDefer();
            if (!sQuiet) meglerTellParents(this, this);
            mRoot.meglerOwnAsked();
            return true;
        }
        int w = getWidth(), h = getHeight();
        if (n == null || mRoot == null || w <= 0 || h <= 0 || !n.hasDisplayList() || !meglerDrawnSelf() || !megler.ViewRoot.meglerNodeDamage())
            return false;
        meglerListInvalid();
        n.meglerDefer();
        if (meglerSeen()) megler.ViewRoot.scheduleFrame();
        else if (!mRoot.hidden()) megler.ViewRoot.scheduleFrameLater();
        return true;
    }
    /** Whether this view itself is drawn by its parent (or as its window's root), apart from where it lies. */
    private boolean meglerDrawnSelf() {
        if (mAnimation != null) return true;
        if (mMeglerLeaves == null && mVisibility != VISIBLE) return false;
        return meglerDrawnBy() == null || meglerStrength() > MEGLER_FAINT;
    }
    private static final RectF sMeglerSeenBox = new RectF();
    /**
     * Whether anything this view draws can reach its window: visible and not transparent up to the window's root, and not
     * clipped away on the way up. A view's own node does not clip to its bounds unless a layer or its parent does.
     */
    private boolean meglerSeen() {
        megler.ViewRoot root = mRoot;
        if (root == null || root.hidden() || root.width() <= 0 || root.height() <= 0) return false;
        RectF box = Looper.myLooper() == Looper.getMainLooper() ? sMeglerSeenBox : null;
        boolean hasBox = false;
        View v = this;
        for (;;) {
            if (!v.meglerDrawnSelf()) return false;
            ViewGroup p = v.meglerDrawnBy();
            final boolean over = v.meglerOverlay();
            // (Where an animation, a group's own transformation or an effect puts what is drawn is not worked out: taken as seen.)
            if (v.mAnimation != null || v.mRenderEffect != null || (p != null && (p.mGroupFlags & ViewGroup.FLAG_SUPPORT_STATIC_TRANSFORMATIONS) != 0)) {
                hasBox = false;
            } else {
                int vw = v.getWidth(), vh = v.getHeight();
                if (p != null && !over && (p.getClipChildren() || v.mLayerType != LAYER_TYPE_NONE || v.meglerStrength() < 0.998f)) {
                    if (vw <= 0 || vh <= 0) return false;
                    if (!hasBox) {
                        if (box == null) box = new RectF();
                        box.set(0, 0, vw, vh);
                        hasBox = true;
                    } else if (!box.intersect(0, 0, vw, vh)) return false;
                }
                if (v.mClipBounds != null) {
                    Rect cb = v.mClipBounds;
                    if (cb.isEmpty()) return false;
                    if (!hasBox) {
                        if (box == null) box = new RectF();
                        box.set(cb);
                        hasBox = true;
                    } else if (!box.intersect(cb.left, cb.top, cb.right, cb.bottom)) return false;
                }
                if (hasBox) {
                    if (!v.hasIdentityMatrix()) v.getMatrix().mapRect(box);
                    if (v.mMeglerAnimationMatrix != null) v.mMeglerAnimationMatrix.mapRect(box);
                    box.offset(v.mLeft, v.mTop);
                }
            }
            if (p == null) {
                if (v != root.getView()) return false;
                if (!hasBox) return true;
                int out = Math.max(0, (int) Math.ceil(v.getZ() * 2));
                Rect ins = root.layoutParams().surfaceInsets;
                out = Math.max(out, Math.max(Math.max(ins.left, ins.top), Math.max(ins.right, ins.bottom)));
                return box.intersects(-out, -out, root.width() + out, root.height() + out);
            }
            if (hasBox) {
                box.offset(-p.mScrollX, -p.mScrollY);
                if (!over && (p.mGroupFlags & ViewGroup.CLIP_TO_PADDING_MASK) == ViewGroup.CLIP_TO_PADDING_MASK) {
                    int pl = p.mPaddingLeft, pt = p.mPaddingTop, pr = p.getWidth() - p.mPaddingRight, pb = p.getHeight() - p.mPaddingBottom;
                    if (pl >= pr || pt >= pb || !box.intersect(pl, pt, pr, pb)) return false;
                }
            }
            v = p;
        }
    }
    /** This view's box as its parent draws it: what changes when it moves, is transformed, shows or hides. */
    void invalidateParent() { meglerDirty(0, 0, getWidth(), getHeight(), false); }
    /*
     * Megler: and the parent that looks at it is told, as Android's hardware-accelerated invalidation goes up through
     * ViewParent.onDescendantInvalidated: the nearest ViewGroup above whose class has one of its own -- Compose's
     * AndroidViewHolder, which records again the Compose layer that draws its views (layoutNode.invalidateLayer); Compose's
     * AndroidViewsHandler, which stops there. One that calls super goes on up from itself (ViewGroup.onDescendantInvalidated),
     * as Android's does; what that invalidates of the view's own is quiet (meglerInvalidateQuietly: its lists and its place
     * on the screen, its parents not told again). Without it a view in an AndroidView was drawn once, as Compose recorded its
     * layer, and never again: RUTUBE's player, a SurfaceView in one, got its film's frames and stayed black.
     *
     * Whether a group's class has one is looked up as the group is made, once a class (ViewGroup.mMeglerToldOfDescendants),
     * not as a view is invalidated: an app with no such group anywhere -- most -- pays one static read an invalidation
     * (ViewGroup.sMeglerAnyToldOfDescendants), and one with them a field read for each parent above.
     */
    private static boolean sQuiet;
    /** invalidate() without telling the parents (ViewGroup.onDescendantInvalidated tells them itself). */
    final void meglerInvalidateQuietly() {
        boolean was = sQuiet;
        sQuiet = true;
        try { invalidateMegler(); } finally { sQuiet = was; }
    }
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> sOwnsDescendantInvalidated = new java.util.concurrent.ConcurrentHashMap<>();
    static boolean ownsDescendantInvalidated(Class<?> c) {
        Boolean own = sOwnsDescendantInvalidated.get(c);
        if (own == null) {
            own = false;
            for (Class<?> k = c; k != null && k != ViewGroup.class && k != View.class; k = k.getSuperclass()) {
                try {
                    k.getDeclaredMethod("onDescendantInvalidated", View.class, View.class);
                    own = true;
                    break;
                } catch (NoSuchMethodException | RuntimeException | LinkageError e) {
                    // (not this class's: its superclass is looked at)
                }
            }
            sOwnsDescendantInvalidated.put(c, own);
        }
        return own;
    }
    /** The nearest parent above `from` with an onDescendantInvalidated of its own told that `target` changed. */
    static void meglerTellParents(View from, View target) {
        if (!ViewGroup.sMeglerAnyToldOfDescendants) return;
        View child = from;
        for (ViewGroup p = from.meglerDrawnBy(); p != null; child = p, p = p.meglerDrawnBy()) {
            if (!p.mMeglerToldOfDescendants) continue;
            if (Looper.myLooper() == Looper.getMainLooper()) p.onDescendantInvalidated(child, target);
            return;
        }
    }
    /**
     * Megler: a rectangle of this view's box (its own coordinates, its scrolling not applied) is to be drawn again, as far as
     * it can be seen: through each transform, position and parent's scrolling up to the window, clipped where a parent clips
     * its children. `self`: as this view's own invalidation, which a view that is not visible does not make.
     */
    final void meglerDirty(float l, float t, float r, float b, boolean self) {
        // Megler: the list that draws what changed is to be recorded again -- this view's own, or its parent's for its place
        ViewGroup by;
        if (self) meglerListInvalid();
        else if ((by = meglerDrawnBy()) != null) by.meglerListInvalid();
        if (!sQuiet && (!self || mVisibility == VISIBLE || mAnimation != null)) meglerTellParents(this, this);
        meglerDamage(l, t, r, b, self);
    }
    private static final float MEGLER_FAR = 1 << 20;
    /**
     * Megler: that rectangle of the view's box drawn again on the screen, every list as it is (meglerDirty without the lists). Where
     * nothing of it is seen there, a view that asked for itself has a frame all the same, later (ViewRoot.scheduleFrameLater): one
     * that draws through no list of its own -- a video's TextureView, a page -- as one that does (meglerDefer).
     */
    final void meglerDamage(float l, float t, float r, float b, boolean self) {
        megler.ViewRoot root = mRoot;
        if (root == null || self && !meglerDrawnSelf()) return;
        if (!meglerDamaged(root, l, t, r, b) && self && !root.hidden()) megler.ViewRoot.scheduleFrameLater();
    }
    /* ... whether anything of it may be seen. */
    private boolean meglerDamaged(megler.ViewRoot root, float l, float t, float r, float b) {
        RectF box = new RectF(l, t, r, b);
        View v = this;
        for (;;) {
            if (v.mAnimation != null) { root.invalidate(this); return true; }
            // (What changes in a view drawn through an effect changes all of what the effect makes, as far as nothing cuts it.)
            if (v.mRenderEffect != null) box.set(-MEGLER_FAR, -MEGLER_FAR, MEGLER_FAR, MEGLER_FAR);
            ViewGroup p = v.meglerDrawnBy();
            final boolean over = v.meglerOverlay();
            if (p != null && !over && p.getClipChildren() && !box.intersect(0, 0, v.getWidth(), v.getHeight())) return false;
            if (v.mClipBounds != null && !box.intersect(v.mClipBounds.left, v.mClipBounds.top, v.mClipBounds.right, v.mClipBounds.bottom)) return false;
            if (!v.hasIdentityMatrix()) v.getMatrix().mapRect(box);
            if (v.mMeglerAnimationMatrix != null) v.mMeglerAnimationMatrix.mapRect(box);
            box.offset(v.mLeft, v.mTop);
            if (p == null) break;
            v = p;
            if (!v.meglerDrawnSelf()) return false;
            box.offset(-v.mScrollX, -v.mScrollY);
            if (!over && (p.mGroupFlags & ViewGroup.CLIP_TO_PADDING_MASK) == ViewGroup.CLIP_TO_PADDING_MASK
                && !box.intersect(p.mPaddingLeft, p.mPaddingTop, p.getWidth() - p.mPaddingRight, p.getHeight() - p.mPaddingBottom)) return false;
        }
        return v == root.getView() && root.meglerDirty(box, this);
    }
    /*
     * Megler: the view's own invalidation, or a rectangle's of it, from any thread: done on the main thread, as Android's
     * posts it there. It was the whole window's (ViewRoot.invalidateFromAnyThread), so a view that animated itself with
     * postInvalidateOnAnimation -- a progress indicator, a counter, a custom view's animator -- had the whole screen drawn
     * again in every frame: Yandex Maps redrew 100% of the screen ten times a second (package 527).
     */
    public void postInvalidate() {
        if (mRoot == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) invalidate();
        else megler.ViewRoot.mainHandler().post(this::invalidate);
    }
    public void postInvalidate(int l, int t, int r, int b) {
        if (mRoot == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) invalidate(l, t, r, b);
        else megler.ViewRoot.mainHandler().post(() -> invalidate(l, t, r, b));
    }
    public void postInvalidateDelayed(long ms) { postDelayed(this::invalidate, ms); }
    public void postInvalidateOnAnimation() { postInvalidate(); }
    public void postInvalidateOnAnimation(int l, int t, int r, int b) { postInvalidate(l, t, r, b); }
    public void invalidateDrawableMegler() { invalidate(); }
    protected void onDraw(Canvas c) {}
    protected void dispatchDraw(Canvas c) {}
    protected void onDrawScrollBars(Canvas c) { if (mEdges != null) mEdges.draw(c); }
    protected void onDrawVerticalScrollBar(Canvas c, Drawable bar, int l, int t, int r, int b) { bar.setBounds(l, t, r, b); bar.draw(c); }
    protected void onDrawHorizontalScrollBar(Canvas c, Drawable bar, int l, int t, int r, int b) { bar.setBounds(l, t, r, b); bar.draw(c); }
    public void onDrawForeground(Canvas c) {
        if (mScrollIndicators != 0) edges().drawIndicators(c, mScrollIndicators);
        onDrawScrollBars(c);
        if (mForeground != null) {
            Rect b = new Rect(0, 0, getWidth(), getHeight()), out = new Rect();
            if (mForegroundGravity == Gravity.FILL) out.set(b);
            else Gravity.apply(mForegroundGravity, mForeground.getIntrinsicWidth(), mForeground.getIntrinsicHeight(), b, out, getLayoutDirection());
            mForeground.setBounds(out);
            c.save(); c.translate(mScrollX, mScrollY);
            mForeground.draw(c);
            c.restore();
        }
    }
    /**
     * The view drawn into a canvas that is at its corner: scrolled first as far as its computeScroll says, the canvas moved by that, then
     * drawn -- or its children alone, where it said that it will not draw and has nothing behind or before them -- all as Android's
     * updateDisplayListIfDirty. (A group's computeScroll came after the canvas had been moved: while a page was flung its background, and
     * its clip where it has a padding, were a step ahead of what was drawn between them. No other view's was called at all. And a group
     * with a background whose onDraw is an app's own had it called only if it had said setWillNotDraw(false).)
     */
    public final void meglerDrawScrolled(Canvas c) {
        computeScroll();
        c.translate(-mScrollX, -mScrollY);
        if ((mPrivateFlags & PFLAG_WILL_NOT_DRAW) == 0 || mBackground != null || mForeground != null || mFocusHighlight != null || !(this instanceof ViewGroup)) {
            draw(c);
            return;
        }
        mPrivateFlags &= ~PFLAG_DIRTY;
        dispatchDraw(c);
        if (mOverlay != null && !mOverlay.isEmpty()) mOverlay.meglerDraw(c);
    }
    /** Background, content, children, foreground; the canvas is already in this view's coordinates. */
    public void draw(Canvas c) {
        mPrivateFlags &= ~PFLAG_DIRTY;
        drawBackground(c);
        final int fading = mHorizontalFades || mVerticalFades ? edges().begin(c, mHorizontalFades, mVerticalFades) : -1;
        // Megler: a page's element in full screen, a view of Chromium's own, where pages are drawn in software (megler.FullPage)
        if (megler.FullPage.is(this) && !c.isHardwareAccelerated()) { megler.ViewRoot.meglerDrewAlso(this); megler.FullPage.draw(this, c, this::onDraw); }
        else onDraw(c);
        dispatchDraw(c);
        if (fading >= 0) mEdges.end(c, fading);
        if (mOverlay != null && !mOverlay.isEmpty()) mOverlay.meglerDraw(c);
        onDrawForeground(c);
        drawDefaultFocusHighlight(c);
    }
    private void drawBackground(Canvas c) {
        Drawable bg = mBackground;
        if (bg == null) return;
        bg.setBounds(0, 0, getWidth(), getHeight());
        if (mScrollX == 0 && mScrollY == 0) bg.draw(c);
        else { c.translate(mScrollX, mScrollY); bg.draw(c); c.translate(-mScrollX, -mScrollY); }
    }
    /*
     * trace-views (megler.ViewRoot's window pictures): each view as its parent draws it, indented by its depth -- where, its
     * transform, alpha, the canvas's clip then, its layer, and why it was not drawn. TikTok Lite's feed and its consent dialog
     * drew nothing below some view of their own on a Lumia 650, the views all there (package 623).
     */
    public static volatile boolean sMeglerTraceDraw;
    private void meglerTraceDraw(Canvas c, ViewGroup parent, float alpha, String why) {
        Rect clip = new Rect();
        boolean any = c.getClipBounds(clip);
        StringBuilder b = new StringBuilder();
        for (ViewParent p = getParent(); p instanceof View; p = ((View) p).getParent()) b.append(' ');
        b.append(getClass().getName()).append(' ').append(mLeft).append(',').append(mTop).append(' ').append(getWidth()).append('x').append(getHeight());
        if (!hasIdentityMatrix()) b.append(" matrix ").append(getMatrix().toShortString());
        b.append(" alpha ").append(alpha).append(" clip ").append(any ? clip.toShortString() : "EMPTY");
        if (mLayerType != LAYER_TYPE_NONE) b.append(" layer ").append(mLayerType);
        if (getClipToOutline()) b.append(" clipped to its outline");
        if (mClipBounds != null) b.append(" clipBounds ").append(mClipBounds.toShortString());
        // Its background and foreground, with the colour where a drawable has one (a colour that came out wrong is seen so).
        if (mBackground != null) b.append(" bg ").append(meglerDescribe(mBackground));
        if (mForeground != null) b.append(" fg ").append(meglerDescribe(mForeground));
        if (meglerListable() && meglerListsOn()) b.append(" (its list)");
        if (why != null) b.append(": ").append(why);
        android.util.Log.d("ViewDraw", b.toString());
    }
    /* A drawable for trace-views: its class, its colour where it is a colour or a shape of one, its alpha. */
    public static String meglerDescribeDrawable(android.graphics.drawable.Drawable d) { return meglerDescribe(d); }
    static String meglerDescribe(android.graphics.drawable.Drawable d) {
        StringBuilder b = new StringBuilder(d.getClass().getName());
        try {
            if (d instanceof android.graphics.drawable.ColorDrawable) b.append(" #").append(Integer.toHexString(((android.graphics.drawable.ColorDrawable) d).getColor()));
            else if (d instanceof android.graphics.drawable.GradientDrawable) {
                android.content.res.ColorStateList c = ((android.graphics.drawable.GradientDrawable) d).getColor();
                if (c != null) b.append(" #").append(Integer.toHexString(c.getDefaultColor()));
            }
            if (d.getAlpha() != 255) b.append(" alpha ").append(d.getAlpha());
        } catch (RuntimeException e) {
            b.append(" (").append(e.getClass().getSimpleName()).append(')');
        }
        return b.toString();
    }
    /** As a parent draws a child: its position, transform, alpha and clip, then draw(). */
    void drawFromParent(Canvas c, ViewGroup parent) {
        final Animation a = mAnimation;
        boolean more = false;
        if (a != null) {
            if (!a.isInitialized()) {
                a.initialize(getWidth(), getHeight(), parent.getWidth(), parent.getHeight());
                // its listener told through the view's handler, as Android's applyLegacyAnimation has it (Animation.fireStart)
                android.os.Handler h = getHandler();
                if (h != null) a.setListenerHandler(h);
                onAnimationStart();
            }
            mAnimTx.clear();
            ViewGroup mine = mParent;
            more = a.getTransformation(android.view.animation.AnimationUtils.currentAnimationTimeMillis(), mAnimTx, 1f);
            if (more) invalidateParent();
            // Megler: a set's listener, told inside that, took the view from its parent (see the top of this file)
            if (mParent != mine) return;
        }
        // Megler: a raised view waits for the end of the section it is drawn in (Canvas.enableZ: its group's, ViewGroup.dispatchDraw, or one
        // the app has begun around it), where it is drawn with its shadow by its height. In none it is drawn as it comes, with no shadow, as Android's.
        if (c.meglerInZ() && getZ() > 0.001f) c.meglerRaise(new Raised(this, parent, a, !more));
        // (Whether it is to be seen the parent has asked, dispatchDraw; one that draws a child it has hidden sees it drawn: SlidingDrawer's content.)
        else meglerDrawFrom(c, parent, a, !more);
    }
    /* (Drawn as its parent draws it, with this frame's step of its animation `a`, whose last it is with `ended`.) */
    private void meglerDrawFrom(Canvas c, ViewGroup parent, Animation a, boolean ended) {
        meglerDrawIn(c, parent, a != null ? mAnimTx : parent.meglerStaticTransformation(this));
        if (a != null && ended) parent.meglerFinishAnimating(this, a);
    }
    /* A raised view that waits in a section, with the step of its animation in this frame. */
    private static final class Raised implements Canvas.MeglerRaised {
        final View v;
        final ViewGroup parent;
        final Animation a;
        final boolean ended;
        Raised(View v, ViewGroup parent, Animation a, boolean ended) { this.v = v; this.parent = parent; this.a = a; this.ended = ended; }
        @Override public float meglerHeight() { return v.getZ(); }
        @Override public void meglerCast(Canvas c) { v.meglerDrawShadow(c, a != null ? v.mAnimTx : null, 1); }
        @Override public void meglerPut(Canvas c) { v.meglerDrawFrom(c, parent, a, ended); }
    }
    /** The view that draws this one elsewhere, over all of its window, while a transition moves it (android.transition.ChangeTransform), or null. */
    GhostView mGhostView;
    /** For it: the view drawn as its parent would draw it, which does not while the ghost does. */
    final void meglerDrawGhost(Canvas c) {
        if (mParent == null) return;
        final int was = mVisibility;
        mVisibility = VISIBLE;
        /* (The way down from the window stops at it, which is hidden there: what changed in it is recorded here.) */
        try { meglerUpdateLists(); meglerDrawIn(c, mParent, null); } finally { mVisibility = was; }
    }
    /* (drawFromParent's drawing, with what the view's animation makes of it in this frame, if it has one.) */
    private void meglerDrawIn(Canvas c, ViewGroup parent, Transformation animated) {
        int save = c.save();
        c.translate(mLeft, mTop);
        if (mMeglerAnimationMatrix != null) c.concat(mMeglerAnimationMatrix);
        if (!hasIdentityMatrix()) c.concat(getMatrix());
        float alpha = meglerStrength();
        if (animated != null) { if (!animated.getMatrix().isIdentity()) c.concat(animated.getMatrix()); alpha *= animated.getAlpha(); }
        if (alpha <= MEGLER_FAINT) {
            if (sMeglerTraceDraw) meglerTraceDraw(c, parent, alpha, "not drawn: its alpha is " + alpha);
            c.restoreToCount(save);
            return;
        }
        int w = getWidth(), h = getHeight();
        if (parent.getClipChildren()) c.clipRect(0, 0, w, h);
        // Megler: while the window draws only part of itself, a child wholly outside that part is not drawn
        if (megler.ViewRoot.meglerDrawingPart() && parent.getClipChildren() && c.quickReject(0, 0, w, h)) { c.restoreToCount(save); return; }
        if (mClipBounds != null) c.clipRect(mClipBounds);
        if (mRevealClip != null) { Path p = new Path(); p.addCircle(mRevealClip[0], mRevealClip[1], mRevealClip[2], Path.Direction.CW); c.clipPath(p); }
        // Megler: a view drawn through a list of its own is clipped to its outline by its node (meglerNodeOutline). One with no
        // list is clipped here, its background's bounds made its size first, as its draw makes them.
        boolean listed = w > 0 && h > 0 && meglerListable() && meglerListsOn();
        if (getClipToOutline() && mOutlineProvider != null && !listed) {
            if (mBackground != null) mBackground.setBounds(0, 0, w, h);
            Outline o = new Outline();
            o.setAlpha(1f);
            mOutlineProvider.getOutline(this, o);
            if (o.mMode == Outline.MODE_ROUND_RECT) {
                if (o.mRadius > 0) { Path p = new Path(); p.addRoundRect(new RectF(o.mRect), o.mRadius, o.mRadius, Path.Direction.CW); c.clipPath(p); }
                else c.clipRect(o.mRect);
            } else if (o.mMode == Outline.MODE_PATH) {
                c.clipPath(o.mPath);
            } else {
                // (Clipped to an outline of nothing, nothing of it is left, as Android's node draws nothing then.)
                c.restoreToCount(save);
                return;
            }
        }
        if (sMeglerTraceDraw) meglerTraceDraw(c, parent, alpha, null);
        /* a view with a layer (software or hardware) draws into one of its own, as Android's: its blending (a DST_IN mask, a CLEAR)
           then stays inside it instead of reaching what is under it in the window */
        /* a view with a blur RenderEffect and no list draws into a layer that is put onto what is under it blurred (the shell's
           save_layer_blur); one with a list is drawn through its effect by its node */
        if (!listed && mRenderEffect != null && mRenderEffect.meglerBlurs()) {
            int a = Math.round(alpha * 255);
            if (mLayerPaint != null) a = a * mLayerPaint.getAlpha() / 255;
            c.meglerSaveLayerBlur(0, 0, w, h, a, mRenderEffect.meglerBlurX(), mRenderEffect.meglerBlurY(), mRenderEffect.meglerClamp());
        } else if (alpha < 0.998f || mLayerType != LAYER_TYPE_NONE) {
            c.meglerSaveLayer(0, 0, w, h, Math.round(alpha * 255), mLayerPaint);
        }
        if (listed) {
            meglerDrawList(c, w, h);
            c.restoreToCount(save);
            return;
        }
        megler.ViewRoot.ScreenCanvas screen = c instanceof megler.ViewRoot.ScreenCanvas ? (megler.ViewRoot.ScreenCanvas) c : null;
        long was = screen != null ? screen.meglerViewSize(w, h) : 0;
        // A view without a list of its own drawing into its parent's, or into the window's frame as a child of the window's
        // root (megler.ViewRoot.ScreenCanvas): that canvas is not hardware accelerated for it, but for a WebView whose page is
        // drawn on the graphics processor (its draw functor: megler.WebFunctors).
        boolean noList = !meglerListable() && !meglerWebOnGpu();
        android.graphics.RecordingCanvas soft = noList && c instanceof android.graphics.RecordingCanvas ? (android.graphics.RecordingCanvas) c : null;
        boolean wasSoft = soft != null && soft.meglerSoftware(true);
        boolean wasScreenSoft = noList && screen != null && screen.meglerSoftware(true);
        // (What it draws between enableZ and disableZ is no part of the section its parent may have open on this canvas.)
        final Object[] section = c.meglerInZ() ? c.meglerBeginZ(false) : null;
        try {
            meglerDrawScrolled(c);
        } finally {
            if (section != null) c.meglerEndZ(section);
            if (screen != null) screen.meglerViewSizeBack(was);
            if (soft != null) soft.meglerSoftware(wasSoft);
            if (noList && screen != null) screen.meglerSoftware(wasScreenSoft);
        }
        c.restoreToCount(save);
    }

    /*
     * Megler: display lists, as Android's views have (each its RenderNode, hardware acceleration being on for every app
     * written for Android 4 or later). A view's draw() -- its background, onDraw, its children, its foreground -- is recorded
     * into a list of its own, of its own size, and the list is drawn where the view is drawn (drawFromParent) until something
     * makes it invalid; a parent's list draws each child's list by reference, so a child drawn again leaves its parent's list
     * as it is. Before a frame is drawn every invalid list under a valid one is recorded again where it stands
     * (meglerUpdateLists, as Android's updateDisplayListIfDirty). The original drew every view again whenever any part of
     * the screen over it was drawn: Yandex Maps' sheet of cards and its controls had their Java drawing run again in nearly
     * every frame as the map under them moved (package 537). Where the list goes invalid:
     *  - the view's own invalidation (invalidate, invalidateDrawable, a scroll): its list;
     *  - a change of where its parent draws it -- moved, transformed, shown or hidden, made translucent (invalidateParent),
     *    a child added or removed (ViewGroup, overlaid): the parent's list;
     *  - a view without a list of its own (a SurfaceView, a TextureView, a WebView, whose pictures come from elsewhere) makes
     *    the list it was recorded into invalid instead;
     *  - a new size: recorded again at it. Detached from the window: the list let go.
     * A list is recorded once in a frame (meglerRecordNow), as Android's, whose ThreadedRenderer goes through the window's views
     * once: what its own drawing makes invalid -- a view's animation asks for its next step so -- is for the next frame. Where
     * a list above it was recorded in the same frame it was recorded with that one and again on the walk after it: the
     * animation took two steps in the frame, and one that ended there was over before its listener had been told.
     * The flag no-view-lists draws every view again as before.
     */
    private android.graphics.RenderNode mMeglerNode;
    private boolean mMeglerListValid;
    /** The frame the list was recorded in last (megler.ViewRoot.meglerFrameNumber), 0 outside of one. */
    private int mMeglerRecordedIn;
    /** A list below this view is invalid: the way down to it, for meglerUpdateLists. */
    boolean mMeglerSubtreeInvalid;
    private static int sMeglerLists = -1;

    static boolean meglerListsOn() {
        if (sMeglerLists < 0) sMeglerLists = megler.Native.flag("no-view-lists") ? 0 : 1;
        return sMeglerLists > 0;
    }
    /** Megler: whether views draw through lists of their own, for megler.ViewRoot. */
    public static boolean meglerViewLists() { return meglerListsOn(); }

    /** Whether this view draws through a list of its own: not a surface's, a texture's or a WebView's, nor a page's in full screen that is drawn in software. */
    boolean meglerListable() {
        return !(this instanceof SurfaceView) && !(this instanceof TextureView) && !(this instanceof android.webkit.WebView) && !megler.FullPage.is(this);
    }

    /** Whether this is a WebView whose page is drawn on the graphics processor, through its draw functor (megler.WebFunctors). */
    final boolean meglerWebOnGpu() { return this instanceof android.webkit.WebView && megler.WebFunctors.on(); }

    /** The group whose list draws this view's: its parent, the one it is on its way out of, or the one whose overlay it is (ViewOverlay). */
    final ViewGroup meglerDrawnBy() { return mParent != null ? mParent : meglerDrawnElsewhere(); }
    ViewGroup meglerDrawnElsewhere() { return mMeglerLeaves; }
    /** Whether this is the group of a view's overlay: drawn over all of that view, its padding too, and cut to nothing of it (ViewOverlay). */
    boolean meglerOverlay() { return false; }

    /*
     * Megler: views without a list of their own that draw no more of themselves than the window shows (a WebView: a page in a list is many screens tall). What one drew lies in the list of the view it is
     * in, and that list stays as it is while a view further out moves the whole -- a RecyclerView its row, by offsetTopAndBottom. The page was not asked to draw then, and what of it came into the
     * window was blank until something of its own changed: GitHub's README (issue #184). Android draws a page's functor in every frame, wherever its view is by then. So each is looked at as a frame
     * begins (megler.ViewRoot.drawFrame), and the list it lies in made invalid where the window shows a part of it that it did not draw.
     */
    private static final java.util.ArrayList<java.lang.ref.WeakReference<View>> sMeglerByPart = new java.util.ArrayList<>();
    private boolean mMeglerByPart;
    /** This view draws so, from here on (its onDraw, on the main thread). */
    protected final void meglerDrawsByPart() {
        if (mMeglerByPart) return;
        mMeglerByPart = true;
        sMeglerByPart.add(new java.lang.ref.WeakReference<>(this));
    }
    /** Whether the window shows a part of this view that it did not draw last. */
    protected boolean meglerPartMoved() { return false; }
    /** A frame begins: those of which another part is seen now are drawn in it. */
    public static void meglerPartsMoved() {
        for (int i = sMeglerByPart.size() - 1; i >= 0; i--) {
            final View v = sMeglerByPart.get(i).get();
            if (v == null) sMeglerByPart.remove(i);
            else if (v.isAttachedToWindow() && v.meglerPartMoved()) v.meglerListInvalid();
        }
    }

    /** The list of the nearest view at or above this one that keeps one made invalid, and the way down to it noted. */
    final void meglerListInvalid() {
        View v = this;
        while (v != null && !v.meglerListable()) v = v.meglerDrawnBy();
        if (v == null) return;
        v.mMeglerListValid = false;
        View by = v.meglerDrawnBy();
        if (by != null) by.meglerSubtreeInvalid();
    }
    /** A list below this view is invalid: noted here and up to the window, as far as it is not. */
    private void meglerSubtreeInvalid() {
        for (View p = this; p != null && !p.mMeglerSubtreeInvalid; p = p.meglerDrawnBy()) p.mMeglerSubtreeInvalid = true;
    }
    /** Shown or opaque again: any invalid list in or under this view is put back on the walk's way. */
    final void meglerSubtreeShown() {
        if (!mMeglerSubtreeInvalid && (mMeglerNode == null || mMeglerListValid || !mMeglerNode.hasDisplayList())) return;
        View by = meglerDrawnBy();
        if (by != null) by.meglerSubtreeInvalid();
    }
    /**
     * `child` is this view's from now on, whose list draws it. The way down to what was made invalid in it while it was no
     * one's ends at the child, and every later one would stop there too, as noted already: it goes on from here.
     */
    final void meglerJoined(View child) {
        meglerListInvalid();
        child.meglerSubtreeShown();
    }

    /** The view's node: its list, its outline, and what its shadow is made of. */
    private android.graphics.RenderNode meglerNode() {
        android.graphics.RenderNode n = mMeglerNode;
        if (n == null) {
            n = new android.graphics.RenderNode(getClass().getName());
            n.setClipToBounds(false);
            n.meglerSetView();
            n.setElevation(mElevation);
            n.setTranslationZ(mTranslationZ);
            if (mRenderEffect != null) n.setRenderEffect(mRenderEffect);
            mMeglerNode = n;
        }
        return n;
    }

    /**
     * Megler: this view's shadow drawn into what its parent draws, where the view is to be drawn after it: the core draws it from
     * the node (megler.Gfx.cvDrawShadow), whose outline and height it reads as the list is drawn, so that a view recorded again
     * after its parent has its own. As Android's: of what setClipBounds or a circular reveal leaves of the outline, and as opaque
     * as the view. `animated`: what the view's animation makes of it in this frame; `alpha`: its window's.
     */
    final void meglerDrawShadow(Canvas c, Transformation animated, float alpha) {
        int w = getWidth(), h = getHeight();
        alpha *= meglerStrength();
        if (animated != null) alpha *= animated.getAlpha();
        if (w <= 0 || h <= 0 || mOutlineProvider == null || alpha <= 0.002f) return;
        android.graphics.RenderNode n = meglerNode();
        if (mParent == null || !meglerListable() || !meglerListsOn()) {
            // (No list is recorded into the node, which would say the size and the outline; a window's background has its bounds
            // from the drawing, which comes after this.)
            n.setPosition(0, 0, w, h);
            Drawable b = getBackground();
            if (b != null) b.setBounds(0, 0, w, h);
            meglerNodeOutline(n);
        } else if (mMeglerListValid && !mMeglerOutlined) {
            // (Raised since its list was recorded, which needed no outline then.)
            meglerNodeOutline(n);
        }
        int save = c.save();
        c.translate(mLeft, mTop);
        if (mMeglerAnimationMatrix != null) c.concat(mMeglerAnimationMatrix);
        if (!hasIdentityMatrix()) c.concat(getMatrix());
        if (animated != null && !animated.getMatrix().isIdentity()) c.concat(animated.getMatrix());
        if (mRevealClip != null) {
            float x = mRevealClip[0], y = mRevealClip[1], r = mRevealClip[2];
            n.meglerDrawShadow(c, alpha, x - r, y - r, x + r, y + r, r);
        } else if (mClipBounds != null) {
            n.meglerDrawShadow(c, alpha, mClipBounds.left, mClipBounds.top, mClipBounds.right, mClipBounds.bottom, 0);
        } else {
            n.meglerDrawShadow(c, alpha, 0, 0, 0, 0, -1);
        }
        c.restoreToCount(save);
    }
    /** Megler: the shadow of a window's own view (megler.ViewRoot), a dialog's or a popup's, as opaque as the window. */
    public final void meglerWindowShadow(Canvas c, float alpha) { if (getZ() > 0.001f && c.meglerShadows()) meglerDrawShadow(c, null, alpha); }

    private void meglerDrawList(Canvas c, int w, int h) {
        android.graphics.RenderNode n = meglerNode();
        if (meglerRecordNow() || !n.hasDisplayList() || n.getWidth() != w || n.getHeight() != h) meglerRecord(n, w, h);
        c.drawRenderNode(n);
    }
    /** Whether the list is to be recorded where it is wanted now: it is invalid, and was not recorded in this frame already. */
    private boolean meglerRecordNow() {
        if (mMeglerListValid) return false;
        int frame = megler.ViewRoot.meglerFrameNumber();
        return frame == 0 || mMeglerRecordedIn != frame;
    }

    private void meglerRecord(android.graphics.RenderNode n, int w, int h) {
        n.setPosition(0, 0, w, h);
        // (Valid before it is recorded: an invalidation while it is, an animation's, makes it invalid again.)
        mMeglerListValid = true;
        mMeglerRecordedIn = megler.ViewRoot.meglerFrameNumber();
        Canvas rc = n.meglerBeginViewRecording(w, h);
        int save = rc.save();
        try {
            meglerDrawScrolled(rc);
        } catch (RuntimeException e) {
            // A view whose drawing throws keeps in its list what it drew before, and the lists of the views around it go on
            // with the views after it, as Android's would not (it ends the app). Out of this view, the exception cut every
            // list above it short, and they stayed so: Telegram's chat list cell throws in its onDraw, and the chat went
            // black where the lists after it should have drawn (package 545).
            sMeglerThrew++;
            if (sMeglerThrew <= 5 || sMeglerThrew % 100 == 0)
                android.util.Log.e("MeglerViews", "drawing " + getClass().getName() + " into its display list threw (" + sMeglerThrew + " times)", e);
        } finally {
            rc.restoreToCount(save);
            n.endRecording();
        }
        meglerNodeOutline(n);
    }
    private static int sMeglerThrew;

    /*
     * Megler: a view clipped to its outline (setClipToOutline: androidx's CardView clips itself to its rounded background so)
     * is clipped by its own node, as Android's RenderNode clips it (setOutline, setClipToOutline): the outline worked out here,
     * as the view's list has been recorded -- its background's bounds are its size now (drawBackground), as Android rebuilds
     * the outline after setBackgroundBounds -- and again each time the list is recorded again, which whatever makes Android
     * rebuild it brings about: a new size, a new background, the background invalidating itself, invalidateOutline,
     * setOutlineProvider, setClipToOutline. The parent's list draws the node by reference and holds no outline of its own.
     *
     * It was a clip that drawFromParent put in the parent's list, worked out before the view's own list was recorded, and
     * kept for as long as the parent's list was kept. WhatsApp's first screen (com.whatsapp.registration.app.EULA) gives the
     * card that holds its "Accept and continue" button a plain colour once the screen is laid out, before its first frame,
     * from its ScrollView's global layout listener (CardView.setCardElevation(8), View.setBackgroundColor): a ColorDrawable
     * whose bounds were empty when the parent recorded the card. Its outline was a rectangle of nothing, and neither the card
     * nor its button was ever drawn, scrolled to or not (0.1.0.685, a Lumia 650).
     *
     * What a view's RenderEffect makes of it is clipped so, not what it is made of (mg_java_gfx.c, node_through_effect), as on
     * Android. The Outline is one for all (the main thread's), as Android's AttachInfo has one.
     */
    private static final Outline sMeglerOutline = new Outline();
    /** The node has the view's outline as it was when its list was recorded last: a view neither clipped to it nor raised does without. */
    private boolean mMeglerOutlined;
    private void meglerNodeOutline(android.graphics.RenderNode n) {
        boolean clip = getClipToOutline();
        mMeglerOutlined = mOutlineProvider != null && (clip || getZ() > 0);
        if (!mMeglerOutlined) {
            n.meglerViewOutline(null, false);
            return;
        }
        Outline o = sMeglerOutline;
        o.setEmpty();
        o.setAlpha(1f);
        mOutlineProvider.getOutline(this, o);
        n.meglerViewOutline(o, clip);
    }

    /**
     * Megler: before a frame, every invalid list of this view's subtree under a valid one recorded again where it stands. One
     * recorded in this frame already is left as it is, for the next: whether this view's is, or one under it, which keeps the
     * way down to it noted.
     */
    public boolean meglerUpdateLists() {
        if (!meglerDrawnSelf()) return false;
        android.graphics.RenderNode n = mMeglerNode;
        if (n != null && n.hasDisplayList() && meglerRecordNow()) {
            int w = getWidth(), h = getHeight();
            if (w > 0 && h > 0) meglerRecord(n, w, h);
        }
        if (mMeglerSubtreeInvalid) {
            mMeglerSubtreeInvalid = false;
            boolean left = false;
            if (this instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) this;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch != null) left |= ch.meglerUpdateLists();
                }
                java.util.ArrayList<?> leaving = g.mDisappearingChildren;
                if (leaving != null) for (int i = 0; i < leaving.size(); i++) left |= ((View) leaving.get(i)).meglerUpdateLists();
                if (mOverlay != null) left |= mOverlay.mGroup.meglerUpdateLists();
            }
            if (left) mMeglerSubtreeInvalid = true;
        }
        // (Left for the next frame; one that is of no size now, or hidden, is recorded when its parent draws it again.)
        return mMeglerSubtreeInvalid || (n != null && !mMeglerListValid && !meglerRecordNow() && n.hasDisplayList());
    }

    // ---- scrolling
    public final int getScrollX() { return mScrollX; }
    public final int getScrollY() { return mScrollY; }
    public void setScrollX(int x) { scrollTo(x, mScrollY); }
    public void setScrollY(int y) { scrollTo(mScrollX, y); }
    public void scrollTo(int x, int y) {
        if (mScrollX != x || mScrollY != y) {
            int ox = mScrollX, oy = mScrollY;
            mScrollX = x; mScrollY = y;
            onScrollChanged(x, y, ox, oy);
            if (!awakenScrollBars()) invalidate();
        }
    }
    public void scrollBy(int x, int y) { scrollTo(mScrollX + x, mScrollY + y); }
    protected void onScrollChanged(int l, int t, int ol, int ot) {
        if (mOnScrollChange != null) mOnScrollChange.onScrollChange(this, l, t, ol, ot);
        if (mRoot != null) mRoot.observer().dispatchOnScrollChanged();
    }
    public void setOnScrollChangeListener(OnScrollChangeListener l) { mOnScrollChange = l; }
    public void computeScroll() {}
    public boolean canScrollHorizontally(int dir) { int off = computeHorizontalScrollOffset(), range = computeHorizontalScrollRange() - computeHorizontalScrollExtent(); if (range == 0) return false; return dir < 0 ? off > 0 : off < range - 1; }
    public boolean canScrollVertically(int dir) { int off = computeVerticalScrollOffset(), range = computeVerticalScrollRange() - computeVerticalScrollExtent(); if (range == 0) return false; return dir < 0 ? off > 0 : off < range - 1; }
    protected int computeHorizontalScrollRange() { return getWidth(); }
    protected int computeHorizontalScrollOffset() { return mScrollX; }
    protected int computeHorizontalScrollExtent() { return getWidth(); }
    protected int computeVerticalScrollRange() { return getHeight(); }
    protected int computeVerticalScrollOffset() { return mScrollY; }
    protected int computeVerticalScrollExtent() { return getHeight(); }
    /* The scroll bars shown, for so long before they fade; whether they are, which is a drawing asked for. */
    protected boolean awakenScrollBars() { return mEdges != null && awakenScrollBars(mEdges.delay, true); }
    protected boolean awakenScrollBars(int d) { return awakenScrollBars(d, true); }
    protected boolean awakenScrollBars(int d, boolean invalidate) { return mEdges != null && mEdges.awaken(d, invalidate); }
    protected boolean overScrollBy(int dx, int dy, int sx, int sy, int rx, int ry, int mx, int my, boolean touch) {
        /* (Past its end only as far as the view is to go there at all.) */
        if (mOverScrollMode == OVER_SCROLL_NEVER || mOverScrollMode == OVER_SCROLL_IF_CONTENT_SCROLLS && computeHorizontalScrollRange() <= computeHorizontalScrollExtent()) mx = 0;
        if (mOverScrollMode == OVER_SCROLL_NEVER || mOverScrollMode == OVER_SCROLL_IF_CONTENT_SCROLLS && computeVerticalScrollRange() <= computeVerticalScrollExtent()) my = 0;
        int nx = sx + dx, ny = sy + dy;
        boolean cx = false, cy = false;
        if (nx > rx + mx) { nx = rx + mx; cx = true; } else if (nx < -mx) { nx = -mx; cx = true; }
        if (ny > ry + my) { ny = ry + my; cy = true; } else if (ny < -my) { ny = -my; cy = true; }
        onOverScrolled(nx, ny, cx, cy);
        return cx || cy;
    }
    protected void onOverScrolled(int x, int y, boolean cx, boolean cy) {}
    private boolean mMeglerScrollContainer;
    public boolean isScrollContainer() { return mMeglerScrollContainer; }
    public void setScrollContainer(boolean c) { mMeglerScrollContainer = c; }
    public boolean requestRectangleOnScreen(Rect r) { return requestRectangleOnScreen(r, false); }
    public boolean requestRectangleOnScreen(Rect r, boolean immediate) {
        View child = this; ViewGroup parent = mParent; Rect pos = new Rect(r);
        boolean scrolled = false;
        while (parent != null) {
            scrolled |= parent.requestChildRectangleOnScreen(child, pos, immediate);
            pos.offset(child.mLeft - child.mScrollX, child.mTop - child.mScrollY);
            child = parent; parent = parent.mParent;
        }
        return scrolled;
    }

    // ---- focus
    public boolean isFocusable() { return mFocusable; }
    public int getFocusable() { return mFocusableAuto ? FOCUSABLE_AUTO : mFocusable ? FOCUSABLE : NOT_FOCUSABLE; }
    public void setFocusable(boolean f) { setFocusable(f ? FOCUSABLE : NOT_FOCUSABLE); }
    public void setFocusable(int f) {
        if ((f & (FOCUSABLE_AUTO | FOCUSABLE)) == 0) mFocusableInTouchMode = false;
        mFocusableAuto = (f & FOCUSABLE_AUTO) != 0;
        meglerSetFocusable(mFocusableAuto ? mClickable : (f & FOCUSABLE) != 0);
    }
    public boolean isFocusableInTouchMode() { return mFocusableInTouchMode; }
    public void setFocusableInTouchMode(boolean f) {
        mFocusableInTouchMode = f;              /* (first: what is told it can have the focus now is to find that it can) */
        if (f) { mFocusableAuto = false; meglerSetFocusable(true); }
    }
    private void meglerSetFocusable(boolean f) {
        if (mFocusable == f) return;
        mFocusable = f;
        if ((mPrivateFlags & PFLAG_HAS_BOUNDS) == 0) return;
        if (!f) { if (isFocused()) meglerGiveUpFocus(); }
        else if (!isFocused() && canTakeFocus()) meglerFocusAvailable();
    }
    /* The focus in this view given up, for what became of the view: nothing in its group for the keyboard is to have it back. */
    private void meglerGiveUpFocus() {
        clearFocus();
        if (mParent != null) mParent.clearFocusedInCluster();
    }
    /* The parents told that this view could have the focus now, which it gets where nothing has it and something should (megler.ViewRoot). */
    private void meglerFocusAvailable() {
        ViewParent p = getParent();
        if (p != null && Looper.myLooper() == Looper.getMainLooper()) p.focusableViewAvailable(this);
    }
    private boolean hasSize() { return mBottom > mTop && mRight > mLeft; }
    private boolean canTakeFocus() { return mVisibility == VISIBLE && mFocusable && mEnabled && (focusBeforeP() || !isLayoutValid() || hasSize()); }
    public final boolean isFocusedByDefault() { return mFocusedByDefault; }
    public void setFocusedByDefault(boolean f) {
        if (mFocusedByDefault == f) return;
        mFocusedByDefault = f;
        if (mParent != null) { if (f) mParent.setDefaultFocus(this); else mParent.clearDefaultFocus(this); }
    }
    boolean hasDefaultFocus() { return mFocusedByDefault; }
    public boolean isFocused() { return (mPrivateFlags & PFLAG_FOCUSED) != 0; }
    public boolean hasFocus() { return isFocused(); }
    public boolean gatherTransparentRegion(android.graphics.Region r) { return true; }
    public final void saveAttributeDataForStyleable(android.content.Context c, int[] styleable, android.util.AttributeSet attrs, android.content.res.TypedArray t, int defStyleAttr, int defStyleRes) {}
    public int[] getAttributeResolutionStack(int attribute) { return new int[0]; }
    public java.util.Map<Integer, Integer> getAttributeSourceResourceMap() { return new java.util.HashMap<>(); }
    public int getExplicitStyle() { return 0; }
    /* (Explicit: what was made focusable, not what is so for being clickable. An app for Android 7.1 or earlier hears of no other.) */
    public boolean hasExplicitFocusable() { return hasFocusable(false, true); }
    public boolean hasFocusable() { return hasFocusable(megler.Manifest.targetSdk >= 26, false); }
    boolean hasFocusable(boolean auto, boolean explicit) {
        if (!mFocusableInTouchMode) for (ViewGroup p = mParent; p != null; p = p.mParent) if (p.shouldBlockFocusForTouchscreen()) return false;
        return mVisibility == VISIBLE && mEnabled && mFocusable && (auto || !mFocusableAuto);
    }
    public View findFocus() { return isFocused() ? this : null; }
    public final boolean requestFocus() { return requestFocus(FOCUS_DOWN); }
    public final boolean requestFocus(int dir) { return requestFocus(dir, null); }
    public boolean requestFocus(int dir, Rect prev) { return requestFocusNoSearch(dir, prev); }
    boolean requestFocusNoSearch(int dir, Rect prev) {
        if (!canTakeFocus()) return false;
        if (!mFocusableInTouchMode && isInTouchMode()) return false;
        for (ViewGroup p = mParent; p != null; p = p.mParent)
            if (p.getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS || !mFocusableInTouchMode && p.shouldBlockFocusForTouchscreen()) return false;
        if (!isLayoutValid()) mPrivateFlags |= PFLAG_WANTS_FOCUS;
        else clearParentsWantFocus();
        handleFocusGainInternal(dir, prev);
        return true;
    }
    /** As a key does it: out of the touch mode first, in which this view may not be able to have the focus. */
    public final boolean requestFocusFromTouch() {
        if (isInTouchMode() && mRoot != null) mRoot.ensureTouchMode(false);
        return requestFocus(FOCUS_DOWN);
    }
    void handleFocusGainInternal(int dir, Rect prev) {
        if (isFocused()) return;
        final megler.ViewRoot root = mRoot;
        if (root != null) root.meglerFocusMoves(true);
        try {
            mPrivateFlags |= PFLAG_FOCUSED;
            final View old = root != null ? getRootView().findFocus() : null;
            final ViewParent p = getParent();
            /* (Each group on the way up has the child that had the focus before let go of it.) */
            if (p != null) { p.requestChildFocus(this, this); updateFocusedInCluster(old, dir); }
            if (mRoot != null) mRoot.observer().dispatchOnGlobalFocusChange(old, this);
            onFocusChanged(true, dir, prev);
            refreshDrawableState();
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
    }
    void unFocus(View newFocus) { clearFocusInternal(newFocus, false, false); }
    /** Where the app is one for Android 8.1 or earlier, or a key was used last, the window's first view that can have the focus gets it. */
    public void clearFocus() { clearFocusInternal(null, true, focusBeforeP() || !isInTouchMode()); }
    /** The focus gone from here; `propagate`: from the window, not to another view of it; `refocus`: for the window's first that can have it. */
    public void clearFocusInternal(View focused, boolean propagate, boolean refocus) {
        if (!isFocused()) return;
        final megler.ViewRoot root = mRoot;
        if (root != null) root.meglerFocusMoves(true);
        try {
            mPrivateFlags &= ~PFLAG_FOCUSED;
            clearParentsWantFocus();
            final ViewParent p = getParent();
            if (propagate && p != null) p.clearChildFocus(this);
            onFocusChanged(false, 0, null);
            refreshDrawableState();
            if (propagate && !(refocus && rootViewRequestFocus())) notifyGlobalFocusCleared(this);
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
    }
    boolean rootViewRequestFocus() { return getRootView().requestFocus(); }
    void notifyGlobalFocusCleared(View old) { if (old != null && mRoot != null) mRoot.observer().dispatchOnGlobalFocusChange(old, null); }
    private boolean hasParentWantsFocus() {
        for (ViewGroup p = mParent; p != null; p = p.mParent) if ((p.mPrivateFlags & PFLAG_WANTS_FOCUS) != 0) return true;
        return false;
    }
    private void clearParentsWantFocus() { for (ViewGroup p = mParent; p != null; p = p.mParent) p.mPrivateFlags &= ~PFLAG_WANTS_FOCUS; }
    protected void onFocusChanged(boolean gain, int dir, Rect prev) {
        switchDefaultFocusHighlight();
        if (!gain) {
            if (isPressed()) setPressed(false);
            onFocusLost();
        }
        invalidate(true);
        if (mOnFocusChange != null) mOnFocusChange.onFocusChange(this, gain);
        /* (A key pressed while the focus was here is not this view's to wait for any more.) */
        if (mRoot != null) mRoot.keyDispatcherState().reset(this);
    }
    protected void onFocusLost() {}
    public void setOnFocusChangeListener(OnFocusChangeListener l) { mOnFocusChange = l; }
    public OnFocusChangeListener getOnFocusChangeListener() { return mOnFocusChange; }
    public View focusSearch(int dir) { ViewParent p = getParent(); return p != null ? p.focusSearch(this, dir) : null; }
    public void addFocusables(ArrayList<View> views, int dir) { addFocusables(views, dir, isInTouchMode() ? FOCUSABLES_TOUCH_MODE : FOCUSABLES_ALL); }
    public void addFocusables(ArrayList<View> views, int dir, int mode) {
        if (views != null && canTakeFocus() && ((mode & FOCUSABLES_TOUCH_MODE) == 0 || mFocusableInTouchMode)) views.add(this);
    }
    public ArrayList<View> getFocusables(int dir) { ArrayList<View> r = new ArrayList<>(); addFocusables(r, dir); return r; }
    public void addTouchables(ArrayList<View> views) { if ((mClickable || mLongClickable) && mVisibility == VISIBLE && mEnabled) views.add(this); }
    public ArrayList<View> getTouchables() { ArrayList<View> r = new ArrayList<>(); addTouchables(r); return r; }
    public void setNextFocusDownId(int id) { mNextFocusDown = id; } public int getNextFocusDownId() { return mNextFocusDown; }
    public void setNextFocusUpId(int id) { mNextFocusUp = id; } public int getNextFocusUpId() { return mNextFocusUp; }
    public void setNextFocusLeftId(int id) { mNextFocusLeft = id; } public int getNextFocusLeftId() { return mNextFocusLeft; }
    public void setNextFocusRightId(int id) { mNextFocusRight = id; } public int getNextFocusRightId() { return mNextFocusRight; }
    public void setNextFocusForwardId(int id) { mNextFocusForward = id; } public int getNextFocusForwardId() { return mNextFocusForward; }
    /** The view the app named for this direction, as it is found from here out to `root` (an id need not be the only one in the window); null for none. */
    View findUserSetNextFocus(final View root, int dir) {
        switch (dir) {
        case FOCUS_LEFT: return meglerNamed(root, this, mNextFocusLeft);
        case FOCUS_RIGHT: return meglerNamed(root, this, mNextFocusRight);
        case FOCUS_UP: return meglerNamed(root, this, mNextFocusUp);
        case FOCUS_DOWN: return meglerNamed(root, this, mNextFocusDown);
        case FOCUS_FORWARD: return meglerNamed(root, this, mNextFocusForward);
        case FOCUS_BACKWARD:
            /* (The one whose next this is.) */
            if (mID == NO_ID) return null;
            return root.findViewByPredicateInsideOut(this, t -> t.mNextFocusForward != NO_ID && meglerNamed(root, t, t.mNextFocusForward) == this);
        default: return null;
        }
    }
    View findUserSetNextKeyboardNavigationCluster(final View root, int dir) {
        if (dir == FOCUS_FORWARD) return meglerNamed(root, this, mNextClusterForward);
        if (dir != FOCUS_BACKWARD || mID == NO_ID) return null;
        final int id = mID;
        return root.findViewByPredicateInsideOut(this, t -> t.mNextClusterForward == id);
    }
    private static View meglerNamed(View root, View from, final int id) {
        if (id == NO_ID) return null;
        View found = root.findViewByPredicateInsideOut(from, t -> t.mID == id);
        if (found == null) android.util.Log.w("View", "couldn't find view with id " + id);
        return found;
    }
    public final <T extends View> T findViewByPredicate(java.util.function.Predicate<View> p) { return findViewByPredicateTraversal(p, null); }
    /** The view of this one's that `p` holds for and that is nearest to `start`: looked for in it, then in each group round it. */
    public final <T extends View> T findViewByPredicateInsideOut(View start, java.util.function.Predicate<View> p) {
        for (View skip = null; ; ) {
            T found = start.findViewByPredicateTraversal(p, skip);
            if (found != null || start == this || start.mParent == null) return found;
            skip = start;
            start = start.mParent;
        }
    }
    @SuppressWarnings("unchecked") protected <T extends View> T findViewByPredicateTraversal(java.util.function.Predicate<View> p, View skip) { return p.test(this) ? (T) this : null; }
    /** Where the focus is in this view, in its own coordinates, for what lies beside it to be found and scrolled to: all of what it shows. */
    public void getFocusedRect(Rect r) { getDrawingRect(r); }
    /** The focus for the one that is to have it first (focusedByDefault, in a group), else for the first that can. */
    public boolean restoreDefaultFocus() { return requestFocus(FOCUS_DOWN); }

    /*
     * A group for the keyboard (keyboardNavigationCluster): Ctrl+Tab goes from one to the next, and back to what had the focus in
     * it (mFocusedInCluster, in ViewGroup, kept from each group's root down). A toolbar is one, usually, and shut to the Tab key
     * alone (touchscreenBlocksFocus).
     */
    public final boolean isKeyboardNavigationCluster() { return mKeyboardCluster; }
    public void setKeyboardNavigationCluster(boolean c) { mKeyboardCluster = c; }
    public int getNextClusterForwardId() { return mNextClusterForward; }
    public void setNextClusterForwardId(int id) { mNextClusterForward = id; }
    /** The outermost group for the keyboard this view is in, itself among them; null for none (the window's root is none). */
    View findKeyboardNavigationCluster() {
        if (mParent == null) return null;
        View c = mParent.findKeyboardNavigationCluster();
        return c != null ? c : mKeyboardCluster ? this : null;
    }
    public void addKeyboardNavigationClusters(java.util.Collection views, int dir) { if (mKeyboardCluster && hasFocusable()) views.add(this); }
    public View keyboardNavigationClusterSearch(View cluster, int dir) {
        if (mKeyboardCluster) cluster = this;
        if (mRootNamespace) return FocusFinder.getInstance().findNextKeyboardNavigationCluster(this, cluster, dir);
        ViewParent p = getParent();
        return p != null ? p.keyboardNavigationClusterSearch(cluster, dir) : null;
    }
    public boolean restoreFocusInCluster(int dir) { return restoreDefaultFocus() || requestFocus(dir); }
    public boolean restoreFocusNotInCluster() { return requestFocus(FOCUS_DOWN); }
    public final void setFocusedInCluster() { setFocusedInCluster(findKeyboardNavigationCluster()); }
    private void setFocusedInCluster(View cluster) {
        if (this instanceof ViewGroup) ((ViewGroup) this).mFocusedInCluster = null;
        for (View v = this; v != cluster && v.mParent != null; v = v.mParent) v.mParent.mFocusedInCluster = v;
    }
    /* The focus went from `old` into another group: the one it left keeps where it was, but for a Tab's going on through the views. */
    private void updateFocusedInCluster(View old, int dir) {
        if (old == null) return;
        final View left = old.findKeyboardNavigationCluster();
        if (left == findKeyboardNavigationCluster()) return;
        old.setFocusedInCluster(left);
        if (old.mParent == null) return;
        boolean went = dir == FOCUS_FORWARD || dir == FOCUS_BACKWARD;
        if (!went && old instanceof ViewGroup && ((ViewGroup) old).getDescendantFocusability() == ViewGroup.FOCUS_AFTER_DESCENDANTS)
            for (View v = this; v != null && !went; v = v.mParent) went = v == old;
        if (went) old.mParent.clearFocusedInCluster(old);
    }
    /** The root of a window's views, where the search for the next one ends (a window's decor, a popup's). */
    public boolean isRootNamespace() { return mRootNamespace; }
    public void setIsRootNamespace(boolean r) { mRootNamespace = r; }

    /*
     * What shows where the focus is when a key moved it: the theme's selectableItemBackground over a view whose own background and
     * foreground have nothing for state_focused, while it has the focus and the window is out of the touch mode.
     */
    public void setDefaultFocusHighlightEnabled(boolean b) { mHighlightEnabled = b; }
    public final boolean getDefaultFocusHighlightEnabled() { return mHighlightEnabled; }
    public static boolean isDefaultFocusHighlightEnabled() { return true; }
    public boolean isDefaultFocusHighlightNeeded(Drawable background, Drawable foreground) {
        boolean shown = background != null && background.isStateful() && background.hasFocusStateSpecified()
                        || foreground != null && foreground.isStateful() && foreground.hasFocusStateSpecified();
        return !isInTouchMode() && mHighlightEnabled && !shown && isAttachedToWindow();
    }
    private void switchDefaultFocusHighlight() {
        if (!isFocused()) return;
        boolean needed = isDefaultFocusHighlightNeeded(mBackground, mForeground);
        if (needed && mFocusHighlight == null) {
            if (mFocusHighlightKept == null && mContext != null) {
                TypedArray t = mContext.obtainStyledAttributes(new int[] { android.R.attr.selectableItemBackground });
                mFocusHighlightKept = t.getDrawable(0);
                t.recycle();
            }
            setDefaultFocusHighlight(mFocusHighlightKept);
        } else if (!needed && mFocusHighlight != null) setDefaultFocusHighlight(null);
    }
    private void setDefaultFocusHighlight(Drawable d) {
        mFocusHighlight = d;
        mHighlightMoved = true;
        if (d != null) {
            if (d.isStateful()) d.setState(getDrawableState());
            if (isAttachedToWindow()) d.setVisible(isShown(), false);
            d.setCallback(this);
        }
        invalidate();
    }
    private void drawDefaultFocusHighlight(Canvas c) {
        if (mFocusHighlight == null || !isFocused()) return;
        if (mHighlightMoved) { mHighlightMoved = false; mFocusHighlight.setBounds(mScrollX, mScrollY, mScrollX + getWidth(), mScrollY + getHeight()); }
        mFocusHighlight.draw(c);
    }
    public boolean onCheckIsTextEditor() { return false; }
    public android.view.inputmethod.InputConnection onCreateInputConnection(android.view.inputmethod.EditorInfo o) { return null; }
    public boolean checkInputConnectionProxy(View v) { return false; }
    public final void cancelPendingInputEvents() { dispatchCancelPendingInputEvents(); }
    protected void dispatchCancelPendingInputEvents() { onCancelPendingInputEvents(); }
    public void onCancelPendingInputEvents() { if (mPendingClick != null) removeCallbacks(mPendingClick); cancelLongPress(); }
    /* The mouse pointer's shape over it, null: the one it has anyway (megler.ViewRoot asks as the mouse moves, and as this changes). */
    private PointerIcon mPointerIcon;
    public void setPointerIcon(PointerIcon p) { mPointerIcon = p; if (mRoot != null) megler.ViewRoot.pointerAgain(); }
    public PointerIcon getPointerIcon() { return mPointerIcon; }
    public PointerIcon onResolvePointerIcon(MotionEvent e, int i) { return mPointerIcon; }
    public void releasePointerCapture() {}
    public void requestPointerCapture() {}
    public boolean hasPointerCapture() { return false; }
    public void setAllowClickWhenDisabled(boolean b) { meglerFill = megler.Fill.put(meglerFill, "AllowClickWhenDisabled", Boolean.valueOf(b)); }

    // ---- input
    public void setOnTouchListener(OnTouchListener l) { mOnTouch = l; }
    public void setOnKeyListener(OnKeyListener l) { mOnKey = l; }
    /* (By the methods an app's view may have of its own, as Android's; what can be clicked can have the focus from a key.) */
    public void setOnClickListener(OnClickListener l) { if (!isClickable()) setClickable(true); mOnClick = l; }
    public boolean hasOnClickListeners() { return mOnClick != null; }
    public void setOnLongClickListener(OnLongClickListener l) { if (!isLongClickable()) setLongClickable(true); mOnLongClick = l; }
    public boolean hasOnLongClickListeners() { return mOnLongClick != null; }
    public void setOnContextClickListener(OnContextClickListener l) { if (!isContextClickable()) setContextClickable(true); mOnContextClick = l; }
    public void setOnGenericMotionListener(OnGenericMotionListener l) { mOnGeneric = l; }
    public void setOnHoverListener(OnHoverListener l) { mOnHover = l; }
    public void setOnCapturedPointerListener(OnCapturedPointerListener l) {}
    public void setOnCreateContextMenuListener(OnCreateContextMenuListener l) { if (!isLongClickable()) setLongClickable(true); mOnContextMenu = l; }
    /* What a list says of its row, for the menu that is made. */
    protected ContextMenu.ContextMenuInfo getContextMenuInfo() { return null; }
    /** The menu filled: by the view itself, by who listens for that, and by what it is in. */
    public void createContextMenu(ContextMenu menu) {
        final ContextMenu.ContextMenuInfo info = getContextMenuInfo();
        final megler.MenuImpl m = menu instanceof megler.MenuImpl ? (megler.MenuImpl) menu : null;
        if (m != null) m.meglerInfo(info);
        onCreateContextMenu(menu);
        if (mOnContextMenu != null) mOnContextMenu.onCreateContextMenu(menu, this, info);
        if (m != null) m.meglerInfo(null);
        if (getParent() != null) getParent().createContextMenu(menu);
    }
    protected void onCreateContextMenu(ContextMenu menu) {}
    /**
     * The view's context menu shown, by the window it is in (megler.DecorView), where it was pressed or in a dialog; false where neither it nor
     * anything it is in puts something there. (There was none: the press that brings what can be done with a file, a message, a list's row did nothing.)
     */
    public boolean showContextMenu() { return getParent() != null && getParent().showContextMenuForChild(this); }
    public boolean showContextMenu(float x, float y) { return getParent() != null && getParent().showContextMenuForChild(this, x, y); }
    // ---- what is dragged from one view to another (megler.Drag), as Android's
    private byte mMeglerDrag;           // 1: it said it takes what is dragged now; 2: that is over it
    public void setOnDragListener(OnDragListener l) { mOnDrag = l; }
    @Deprecated public final boolean startDrag(android.content.ClipData d, DragShadowBuilder s, Object local, int flags) { return startDragAndDrop(d, s, local, flags); }
    public final boolean startDragAndDrop(android.content.ClipData d, DragShadowBuilder s, Object local, int flags) {
        if (mRoot == null) { android.util.Log.w("View", "startDragAndDrop called on a detached view."); return false; }
        return megler.Drag.start(mRoot, d, s, local, flags);
    }
    public final void cancelDragAndDrop() {
        if (mRoot == null) android.util.Log.w("View", "cancelDragAndDrop called on a detached view.");
        else megler.Drag.cancel(mRoot);
    }
    public final void updateDragShadow(DragShadowBuilder s) {
        if (mRoot == null) android.util.Log.w("View", "updateDragShadow called on a detached view.");
        else megler.Drag.update(mRoot, s);
    }
    public boolean onDragEvent(DragEvent e) {
        if (mOnReceiveContent == null) return false;
        if (e.getAction() == DragEvent.ACTION_DRAG_STARTED) return true;
        if (e.getAction() != DragEvent.ACTION_DROP) return false;
        final ContentInfo c = new ContentInfo.Builder(e.getClipData(), ContentInfo.SOURCE_DRAG_AND_DROP).build();
        return performReceiveContent(c) != c;
    }
    public boolean dispatchDragEvent(DragEvent e) {
        e.mEventHandlerWasCalled = true;
        if (e.mAction == DragEvent.ACTION_DRAG_LOCATION || e.mAction == DragEvent.ACTION_DROP) megler.Drag.has(this, e);
        return meglerHearsDrag(e);
    }
    private boolean meglerHearsDrag(DragEvent e) {
        final boolean yes = mOnDrag != null && mEnabled && mOnDrag.onDrag(this, e) || onDragEvent(e);
        if (e.mAction == DragEvent.ACTION_DRAG_ENTERED) meglerDragState(mMeglerDrag | 2);
        else if (e.mAction == DragEvent.ACTION_DRAG_EXITED) meglerDragState(mMeglerDrag & ~2);
        else if (e.mAction == DragEvent.ACTION_DRAG_ENDED) meglerDragState(0);
        return yes;
    }
    private void meglerDragState(int s) { if (s != mMeglerDrag) { mMeglerDrag = (byte) s; refreshDrawableState(); } }
    /** Megler: what is dragged comes to the view, or leaves it (megler.Drag.has): without a place, and nothing said of what it holds. */
    public final void meglerDragged(DragEvent e, int action) {
        e.mAction = action;
        e.mX = e.mY = 0;
        e.mClipData = null;
        meglerHearsDrag(e);
    }
    /** Megler: whether the view said it takes what is dragged now, for its parent, which asked it. */
    final boolean meglerTakesDrag() { return (mMeglerDrag & 1) != 0; }
    final void meglerTakesDrag(boolean takes) { meglerDragState(takes ? 1 : 0); }
    public static class DragShadowBuilder {
        private final java.lang.ref.WeakReference<View> mView;
        public DragShadowBuilder(View v) { mView = new java.lang.ref.WeakReference<>(v); }
        public DragShadowBuilder() { mView = new java.lang.ref.WeakReference<>(null); }
        public final View getView() { return mView.get(); }
        /** The view's own size, held by its middle. */
        public void onProvideShadowMetrics(Point size, Point touch) {
            final View v = mView.get();
            if (v == null) { android.util.Log.e("View", "Asked for drag thumb metrics but no view"); return; }
            size.set(v.getWidth(), v.getHeight());
            touch.set(size.x / 2, size.y / 2);
        }
        public void onDrawShadow(Canvas c) {
            final View v = mView.get();
            if (v != null) v.draw(c); else android.util.Log.e("View", "Asked to draw drag shadow but no view");
        }
    }
    public void addOnUnhandledKeyEventListener(OnUnhandledKeyEventListener l) { if (mOnUnhandledKey == null) mOnUnhandledKey = new ArrayList<>(); mOnUnhandledKey.add(l); }
    public void removeOnUnhandledKeyEventListener(OnUnhandledKeyEventListener l) { if (mOnUnhandledKey != null) mOnUnhandledKey.remove(l); }
    /** For megler.ViewRoot: a key no view took, for the listeners of the views, the last added first; the view one of which took it, or null. */
    public View meglerUnhandledKey(KeyEvent e) { return meglerUnhandledKeyHere(e) ? this : null; }
    public final boolean meglerUnhandledKeyHere(KeyEvent e) {
        for (int i = mOnUnhandledKey != null ? mOnUnhandledKey.size() - 1 : -1; i >= 0; i--) if (mOnUnhandledKey.get(i).onUnhandledKeyEvent(this, e)) return true;
        return false;
    }

    public boolean performClick() {
        if (mOnClick != null) { playSoundEffect(SoundEffectConstants.CLICK); mOnClick.onClick(this); return true; }
        return false;
    }
    public boolean callOnClick() { if (mOnClick != null) { mOnClick.onClick(this); return true; } return false; }
    /** Android's: the parents pass it up to the window's decor (megler.ActionModes); null for a view in no window. */
    public ActionMode startActionMode(ActionMode.Callback cb) { return startActionMode(cb, ActionMode.TYPE_PRIMARY); }
    public ActionMode startActionMode(ActionMode.Callback cb, int type) {
        ViewParent parent = getParent();
        if (parent == null) return null;
        try { return parent.startActionModeForChild(this, cb, type); }
        catch (AbstractMethodError old) { return parent.startActionModeForChild(this, cb); }
    }
    public boolean performLongClick() {
        boolean handled = false;
        if (mOnLongClick != null) handled = mOnLongClick.onLongClick(this);
        /* (Whoever it is in may have a menu, or a list listen for its rows, whether the view itself has one or not.) */
        if (!handled) handled = Float.isNaN(mLongX) || Float.isNaN(mLongY) ? showContextMenu() : showContextMenu(mLongX, mLongY);
        if (!handled && mTooltip != null) handled = mTooltip.pressed(Float.isNaN(mLongX) ? getWidth() / 2 : (int) mLongX, Float.isNaN(mLongY) ? getHeight() / 2 : (int) mLongY, mFingerDown);
        if (handled) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        return handled;
    }
    /* (Where the long press is, for the one call of the method an app overrides.) */
    private float mLongX = Float.NaN, mLongY = Float.NaN;
    public boolean performLongClick(float x, float y) {
        mLongX = x;
        mLongY = y;
        final boolean handled = performLongClick();
        mLongX = mLongY = Float.NaN;
        return handled;
    }
    public boolean performContextClick() { return mOnContextClick != null && mOnContextClick.onContextClick(this); }
    public boolean performContextClick(float x, float y) { return performContextClick(); }

    public boolean dispatchTouchEvent(MotionEvent e) {
        /* (A nested scroll begun in a gesture ends with it, whatever the view does; one left from before does not go on into this one.) */
        final int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) stopNestedScroll();
        final boolean done = onFilterTouchEventForSecurity(e) && (mOnTouch != null && mEnabled && mOnTouch.onTouch(this, e) || onTouchEvent(e));
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_DOWN && !done) stopNestedScroll();
        return done;
    }
    /* A view that asks for it takes no touch while another window lies over it. (None does here, but an app may make such a touch itself.) */
    public boolean onFilterTouchEventForSecurity(MotionEvent e) { return !mFilterTouches || (e.getFlags() & MotionEvent.FLAG_WINDOW_IS_OBSCURED) == 0; }
    private boolean mFilterTouches;
    public boolean getFilterTouchesWhenObscured() { return mFilterTouches; }
    public void setFilterTouchesWhenObscured(boolean f) { mFilterTouches = f; }
    /*
     * A mouse's hovering (ACTION_HOVER_ENTER, _MOVE, _EXIT of a pointer's source) goes to dispatchHoverEvent first, as on
     * Android, and on to onGenericMotionEvent where that does not take it; a view that can be clicked takes it, hovered
     * (state_hovered) between its enter and its exit, as Android's onHoverEvent does. A mouse was never seen here: every
     * pointer was a finger (issue #84).
     */
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (meglerIsHover(e) && dispatchHoverEvent(e)) return true;
        return meglerGenericInternal(e);
    }
    /* An event none of this view's children has a use for, given to the view itself (WebView's, for what a page leaves of the wheel). */
    public boolean meglerGenericSelf(MotionEvent e) { return meglerGenericInternal(e); }
    private boolean meglerGenericInternal(MotionEvent e) {
        if (mOnGeneric != null && mEnabled && mOnGeneric.onGenericMotion(this, e)) return true;
        if (onGenericMotionEvent(e)) return true;
        // A mouse's right button (a stylus's first) pressed over a view that can be context-clicked: its context click, as
        // Android's dispatchGenericMotionEventInternal does at ACTION_BUTTON_PRESS, and the up that follows is not a click.
        int button = e.getActionButton();
        boolean context = button == MotionEvent.BUTTON_SECONDARY || button == MotionEvent.BUTTON_STYLUS_PRIMARY;
        if (e.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS && context && mContextClickable && !mMeglerInContextButtonPress && !mHasPerformedLongPress
                && performContextClick(e.getX(), e.getY())) {
            mMeglerInContextButtonPress = true;
            setPressed(true);
            removeCallbacks(mPendingLongPress);
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_BUTTON_RELEASE && context && mMeglerInContextButtonPress) {
            mMeglerInContextButtonPress = false;
            mMeglerIgnoreNextUp = true;
        }
        return false;
    }
    private boolean mMeglerInContextButtonPress, mMeglerIgnoreNextUp;
    /*
     * As Android's: a press of a mouse's right button opens the view's context menu where it has one, and is no press of the
     * view's -- its up is not a click (Android's PFLAG_CANCEL_NEXT_UP_EVENT).
     */
    protected boolean performButtonActionOnTouchDown(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE) && (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
            showContextMenu(e.getX(), e.getY());
            mMeglerIgnoreNextUp = true;
            return true;
        }
        return false;
    }
    static boolean meglerIsHover(MotionEvent e) {
        int a = e.getActionMasked();
        return e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)
               && (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE || a == MotionEvent.ACTION_HOVER_EXIT);
    }
    protected boolean dispatchHoverEvent(MotionEvent e) { if (mTooltip != null) mTooltip.hovered(e); if (mOnHover != null && mEnabled && mOnHover.onHover(this, e)) return true; return onHoverEvent(e); }
    public boolean onHoverEvent(MotionEvent e) {
        boolean hoverable = mEnabled && (mClickable || mLongClickable || mContextClickable || mTooltip != null);
        if (!hoverable && !isHovered()) return false;
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_ENTER) setHovered(true);
        else if (a == MotionEvent.ACTION_HOVER_EXIT) setHovered(false);
        // (onGenericMotionEvent has it too, as Android's gives it for the apps that took hovering there before onHoverEvent was.)
        meglerGenericInternal(e);
        return true;
    }
    public boolean onGenericMotionEvent(MotionEvent e) { return false; }
    public boolean dispatchCapturedPointerEvent(MotionEvent e) { return false; }
    public boolean dispatchTrackballEvent(MotionEvent e) { return onTrackballEvent(e); }
    public boolean onTrackballEvent(MotionEvent e) { return false; }

    private final Runnable mPendingLongPress = new Runnable() {
        public void run() {
            if ((isPressed() || !mClickable && !mLongClickable && !mContextClickable) && mParent != null) {
                if (performLongClick(mPressX, mPressY)) mHasPerformedLongPress = true;
            }
        }
    };
    private final Runnable mUnsetPressed = () -> setPressed(false);
    /*
     * A finger that comes down in what may scroll presses the view only after a moment (PFLAG_PREPRESSED until then), when it has not begun a drag
     * of that meanwhile; its long press counts from when it came down all the same. Every row lit up under the finger that scrolled its list.
     */
    private Runnable mPendingTap, mPendingClick;
    private float mTapX, mTapY, mPressX, mPressY;       /* (the second two: of the long press) */
    private void tapPending(float x, float y) {
        if (mPendingTap == null) mPendingTap = () -> {
            mPrivateFlags &= ~PFLAG_PREPRESSED;
            pressedAt(mTapX, mTapY);
            longPressPending(ViewConfiguration.getLongPressTimeout() - ViewConfiguration.getTapTimeout());
        };
        mPrivateFlags |= PFLAG_PREPRESSED;
        mTapX = x;
        mTapY = y;
        postDelayed(mPendingTap, ViewConfiguration.getTapTimeout());
    }
    private void noTap() {
        if (mPendingTap == null) return;
        mPrivateFlags &= ~PFLAG_PREPRESSED;
        removeCallbacks(mPendingTap);
    }
    private void pressedAt(float x, float y) { drawableHotspotChanged(x, y); setPressed(true); }
    private boolean mFingerDown;
    /** A window is touched, or a key is pressed or let go (megler.ViewRoot): whatever tooltip there is goes, a key's own after a moment. */
    public static void meglerTooltipGoes(KeyEvent key) { MeglerTooltip.goes(key); }
    private void longPressPending(long in) {
        if (!mLongClickable && mTooltip == null) return;
        mHasPerformedLongPress = false;
        removeCallbacks(mPendingLongPress);
        postDelayed(mPendingLongPress, in);
    }
    public boolean isInScrollingContainer() {
        for (ViewParent p = mParent; p instanceof ViewGroup; p = p.getParent()) if (((ViewGroup) p).shouldDelayChildPressedState()) return true;
        return false;
    }
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();
        boolean clickable = mClickable || mLongClickable || mContextClickable;
        if (!mEnabled && !meglerYes("AllowClickWhenDisabled")) {
            if (action == MotionEvent.ACTION_UP && isPressed()) setPressed(false);
            return clickable;
        }
        if (mTouchDelegate != null && mTouchDelegate.onTouchEvent(e)) return true;
        if (!clickable && mTooltip == null) return false;
        int slop = ViewConfiguration.get(mContext).getScaledTouchSlop();
        if (mMeglerIgnoreNextUp && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            mMeglerIgnoreNextUp = false;
            if (isPressed()) setPressed(false);
            return true;
        }
        switch (action) {
        case MotionEvent.ACTION_DOWN:
            mHasPerformedLongPress = false;
            mMeglerIgnoreNextUp = false;
            /* (The last tap's end, still to come, is not this one's: see the top of this file.) */
            removeCallbacks(mUnsetPressed);
            mPressX = x;
            mPressY = y;
            mFingerDown = e.getSource() == InputDevice.SOURCE_TOUCHSCREEN;
            /* (One that has a tooltip and nothing else to be pressed for is not pressed.) */
            if (!clickable) { longPressPending(ViewConfiguration.getLongPressTimeout()); break; }
            if (performButtonActionOnTouchDown(e)) break;
            if (isInScrollingContainer()) { tapPending(x, y); break; }
            pressedAt(x, y);
            longPressPending(ViewConfiguration.getLongPressTimeout());
            break;
        case MotionEvent.ACTION_MOVE:
            drawableHotspotChanged(x, y);
            if (x < -slop || y < -slop || x >= getWidth() + slop || y >= getHeight() + slop) {
                noTap();
                removeCallbacks(mPendingLongPress);
                if (isPressed()) setPressed(false);
            }
            break;
        case MotionEvent.ACTION_UP: {
            mFingerDown = false;
            if (mTooltip != null) mTooltip.released();
            if (!clickable) { removeCallbacks(mPendingLongPress); break; }
            final boolean early = (mPrivateFlags & PFLAG_PREPRESSED) != 0;
            if (isPressed() || early) {
                /* (A touch that brings the focus is no click, as on Android.) */
                final boolean focused = isFocusable() && isFocusableInTouchMode() && !isFocused() && requestFocus();
                if (early) pressedAt(x, y);
                if (!mHasPerformedLongPress) {
                    removeCallbacks(mPendingLongPress);
                    if (!focused) {
                        if (mPendingClick == null) mPendingClick = this::performClickInternal;
                        post(mPendingClick);
                    }
                }
                /* (Let go before it was seen pressed, it is for a moment.) */
                if (early) postDelayed(mUnsetPressed, ViewConfiguration.getPressedStateDuration()); else post(mUnsetPressed);
                noTap();
            }
            break;
        }
        case MotionEvent.ACTION_CANCEL:
            setPressed(false);
            noTap();
            removeCallbacks(mPendingLongPress);
            mHasPerformedLongPress = mFingerDown = false;
            break;
        }
        return true;
    }
    private void performClickInternal() { performClick(); }

    public boolean dispatchKeyEvent(KeyEvent e) {
        if (mOnKey != null && mEnabled && mOnKey.onKey(this, e.getKeyCode(), e)) return true;
        return e.dispatch(this, getKeyDispatcherState(), this);
    }
    public boolean dispatchKeyEventPreIme(KeyEvent e) { return onKeyPreIme(e.getKeyCode(), e); }
    public boolean dispatchKeyShortcutEvent(KeyEvent e) { return onKeyShortcut(e.getKeyCode(), e); }
    public boolean dispatchUnhandledMove(View focused, int dir) { return false; }
    /* The centre key, Enter and Space press the view, as a finger does: held they are a long press, let go a click. A disabled one takes them. */
    public boolean onKeyDown(int code, KeyEvent e) {
        if (!KeyEvent.isConfirmKey(code) || !e.hasNoModifiers()) return false;
        if (!mEnabled) return true;
        if (e.getRepeatCount() != 0) return false;
        boolean clickable = mClickable || mLongClickable;
        if (!clickable && mTooltip == null) return false;
        mPressX = getWidth() / 2f;
        mPressY = getHeight() / 2f;
        if (clickable) { drawableHotspotChanged(mPressX, mPressY); setPressed(true); }
        longPressPending(ViewConfiguration.getLongPressTimeout());
        return true;
    }
    public boolean onKeyUp(int code, KeyEvent e) {
        if (!KeyEvent.isConfirmKey(code) || !e.hasNoModifiers()) return false;
        if (!mEnabled) return true;
        if (!mClickable || !isPressed()) return false;
        setPressed(false);
        if (mHasPerformedLongPress) return false;
        removeCallbacks(mPendingLongPress);
        return !e.isCanceled() && performClick();
    }
    public boolean onKeyLongPress(int code, KeyEvent e) { return false; }
    public boolean onKeyMultiple(int code, int n, KeyEvent e) { return false; }
    public boolean onKeyPreIme(int code, KeyEvent e) { return false; }
    public boolean onKeyShortcut(int code, KeyEvent e) { return false; }
    public KeyEvent.DispatcherState getKeyDispatcherState() { return mRoot != null ? mRoot.keyDispatcherState() : null; }

    // ---- saved state
    public void saveHierarchyState(SparseArray<Parcelable> c) { dispatchSaveInstanceState(c); }
    protected void dispatchSaveInstanceState(SparseArray<Parcelable> c) {
        if (mID != NO_ID && isSaveEnabled()) { Parcelable s = onSaveInstanceState(); if (s != null) c.put(mID, s); }
    }
    public void restoreHierarchyState(SparseArray<Parcelable> c) { dispatchRestoreInstanceState(c); }
    protected void dispatchRestoreInstanceState(SparseArray<Parcelable> c) {
        if (mID != NO_ID) { Parcelable s = c.get(mID); if (s != null) onRestoreInstanceState(s); }
    }
    protected Parcelable onSaveInstanceState() { return AbsSavedState.EMPTY_STATE; }
    protected void onRestoreInstanceState(Parcelable s) {}
    protected void dispatchFreezeSelfOnly(SparseArray<Parcelable> c) { dispatchSaveInstanceState(c); }
    protected void dispatchThawSelfOnly(SparseArray<Parcelable> c) { dispatchRestoreInstanceState(c); }

    // ---- odds
    public void bringToFront() { if (mParent != null) mParent.bringChildToFront(this); }
    public void setTranslationXMegler(float x) { setTranslationX(x); }
    public void onStartTemporaryDetach() {}
    public void onFinishTemporaryDetach() {}
    public void dispatchStartTemporaryDetach() { mTemporarilyDetached = true; onStartTemporaryDetach(); }
    public void dispatchFinishTemporaryDetach() { mTemporarilyDetached = false; onFinishTemporaryDetach(); }
    private boolean mTemporarilyDetached;
    public boolean isShowingLayoutBounds() { return false; }
    private android.view.autofill.AutofillId mAutofillId;
    public void setAutofillId(android.view.autofill.AutofillId id) { mAutofillId = id; }
    private static int sNextAutofillId = 1073741823;
    public android.view.autofill.AutofillId getAutofillId() {
        if (mAutofillId == null) synchronized (View.class) { mAutofillId = new android.view.autofill.AutofillId(sNextAutofillId++); }
        return mAutofillId;
    }
    public void autofill(android.view.autofill.AutofillValue v) {}
    public void autofill(android.util.SparseArray<android.view.autofill.AutofillValue> values) {}
    public void setTooltip(CharSequence t) { setTooltipText(t); }
    public void setScrollCaptureHint(int h) { meglerFill = megler.Fill.put(meglerFill, "ScrollCaptureHint", Integer.valueOf(h)); }
    public void setPreferKeepClear(boolean b) { meglerFill = megler.Fill.put(meglerFill, "PreferKeepClear", Boolean.valueOf(b)); }
    public void setHandwritingDelegatorCallback(Runnable r) {}
    public void setAutoHandwritingEnabled(boolean b) { meglerFill = megler.Fill.put(meglerFill, "AutoHandwritingEnabled", Boolean.valueOf(b)); }
    public void setKeyboardNavigationClusterMegler(boolean b) {}
    public boolean dispatchNestedPrePerformAccessibilityAction(int a, Bundle b) { return false; }
    public boolean onTouchEventMegler(MotionEvent e) { return onTouchEvent(e); }
    public void transformMatrixToGlobal(Matrix m) {
        if (mParent != null) { mParent.transformMatrixToGlobal(m); m.preTranslate(-mParent.mScrollX, -mParent.mScrollY); }
        m.preTranslate(mLeft, mTop);
        if (!hasIdentityMatrix()) m.preConcat(getMatrix());
    }
    public void transformMatrixToLocal(Matrix m) {
        if (mParent != null) { mParent.transformMatrixToLocal(m); m.postTranslate(mParent.mScrollX, mParent.mScrollY); }
        m.postTranslate(-mLeft, -mTop);
        if (!hasIdentityMatrix()) m.postConcat(inverseMatrix());
    }
    public boolean isAggregatedVisible() { return isShown(); }
    // ---- what comes to the view from elsewhere: pasted, dropped on it, given by the keyboard
    private OnReceiveContentListener mOnReceiveContent;
    private String[] mReceiveContentMimeTypes;
    /** Who takes it first, and of which kinds; what the listener gives back is the view's own to take (onReceiveContent: a text's). */
    public void setOnReceiveContentListener(String[] mime, OnReceiveContentListener l) {
        if (l != null && (mime == null || mime.length == 0)) throw new IllegalArgumentException("When the listener is set, MIME types must also be set");
        if (mime != null) for (String t : mime) if (t.startsWith("*")) throw new IllegalArgumentException("A MIME type set here must not start with *: " + java.util.Arrays.toString(mime));
        mReceiveContentMimeTypes = mime == null || mime.length == 0 ? null : mime;
        mOnReceiveContent = l;
    }
    public ContentInfo performReceiveContent(ContentInfo c) {
        if (mOnReceiveContent != null && (c = mOnReceiveContent.onReceiveContent(this, c)) == null) return null;
        return onReceiveContent(c);
    }
    public ContentInfo onReceiveContent(ContentInfo c) { return c; }
    public void requestUnbufferedDispatch(MotionEvent e) {}
    public void requestUnbufferedDispatch(int sources) {}
    public void setSystemUiVisibilityMegler(int v) { setSystemUiVisibility(v); }
    public void setForceDarkAllowed(boolean b) {}
    public void setVisibilityMegler(int v) { setVisibility(v); }
    public static View inflate(Context c, int resource, ViewGroup root) { return LayoutInflater.from(c).inflate(resource, root); }
    // ---- the overlay: drawables (and a ViewGroup's, views) drawn over the view
    ViewOverlay mOverlay;
    public ViewOverlay getOverlay() {
        if (mOverlay == null) { mOverlay = new ViewOverlay(getContext(), this); if (mRoot != null) mOverlay.meglerAttached(mRoot); }
        return mOverlay;
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    private int meglerNumber(String key, int none) { final Object v = megler.Fill.get(meglerFill, key); return v instanceof Integer ? (Integer) v : none; }
    private boolean meglerYes(String key) { return megler.Fill.get(meglerFill, key) == Boolean.TRUE; }
    public static final int ACCESSIBILITY_CURSOR_POSITION_UNDEFINED = -1;
    public static final int ACCESSIBILITY_DATA_SENSITIVE_AUTO = 0;
    public static final int ACCESSIBILITY_DATA_SENSITIVE_NO = 2;
    public static final int ACCESSIBILITY_DATA_SENSITIVE_YES = 1;
    public static final int AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS = 1;
    public static final java.lang.String AUTOFILL_HINT_CREDENTIAL_MANAGER = "credential";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE = "creditCardExpirationDate";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DAY = "creditCardExpirationDay";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_MONTH = "creditCardExpirationMonth";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_YEAR = "creditCardExpirationYear";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_NUMBER = "creditCardNumber";
    public static final java.lang.String AUTOFILL_HINT_CREDIT_CARD_SECURITY_CODE = "creditCardSecurityCode";
    public static final java.lang.String AUTOFILL_HINT_EMAIL_ADDRESS = "emailAddress";
    public static final java.lang.String AUTOFILL_HINT_NAME = "name";
    public static final java.lang.String AUTOFILL_HINT_PASSWORD = "password";
    public static final java.lang.String AUTOFILL_HINT_PASSWORD_AUTO = "passwordAuto";
    public static final java.lang.String AUTOFILL_HINT_PHONE = "phone";
    public static final java.lang.String AUTOFILL_HINT_POSTAL_ADDRESS = "postalAddress";
    public static final java.lang.String AUTOFILL_HINT_POSTAL_CODE = "postalCode";
    public static final java.lang.String AUTOFILL_HINT_USERNAME = "username";
    public static final int AUTOFILL_TYPE_DATE = 4;
    public static final int AUTOFILL_TYPE_LIST = 3;
    public static final int AUTOFILL_TYPE_TOGGLE = 2;
    public static final int CONTENT_SENSITIVITY_AUTO = 0;
    public static final int CONTENT_SENSITIVITY_NOT_SENSITIVE = 2;
    public static final int CONTENT_SENSITIVITY_SENSITIVE = 1;
    public static boolean DEBUG_DRAW;
    public static final int DRAG_FLAG_ACCESSIBILITY_ACTION = 1024;
    public static final int DRAG_FLAG_GLOBAL_PERSISTABLE_URI_PERMISSION = 64;
    public static final int DRAG_FLAG_GLOBAL_PREFIX_URI_PERMISSION = 128;
    public static final int DRAG_FLAG_GLOBAL_SAME_APPLICATION = 4096;
    public static final int DRAG_FLAG_GLOBAL_URI_READ = 1;
    public static final int DRAG_FLAG_GLOBAL_URI_WRITE = 2;
    public static final int DRAG_FLAG_HIDE_CALLING_TASK_ON_DRAG_START = 16384;
    public static final int DRAG_FLAG_OPAQUE = 512;
    public static final int DRAG_FLAG_REQUEST_SURFACE_FOR_RETURN_ANIMATION = 2048;
    public static final int DRAG_FLAG_START_INTENT_SENDER_ON_UNHANDLED_DRAG = 8192;
    public static final int FIND_VIEWS_WITH_ACCESSIBILITY_NODE_PROVIDERS = 4;
    public static final int FIND_VIEWS_WITH_CONTENT_DESCRIPTION = 2;
    public static final int FIND_VIEWS_WITH_TEXT = 1;
    public static final int FRAME_RATE_CATEGORY_REASON_BOOST = 134217728;
    public static final int FRAME_RATE_CATEGORY_REASON_CONFLICTED = 167772160;
    public static final int FRAME_RATE_CATEGORY_REASON_INTERMITTENT = 33554432;
    public static final int FRAME_RATE_CATEGORY_REASON_INVALID = 83886080;
    public static final int FRAME_RATE_CATEGORY_REASON_LARGE = 50331648;
    public static final int FRAME_RATE_CATEGORY_REASON_REQUESTED = 67108864;
    public static final int FRAME_RATE_CATEGORY_REASON_SMALL = 16777216;
    public static final int FRAME_RATE_CATEGORY_REASON_TOUCH = 150994944;
    public static final int FRAME_RATE_CATEGORY_REASON_UNKNOWN = 0;
    public static final int FRAME_RATE_CATEGORY_REASON_VELOCITY = 100663296;
    public static final int IMPORTANT_FOR_AUTOFILL_YES_EXCLUDE_DESCENDANTS = 4;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_AUTO = 0;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_NO = 2;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS = 8;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_YES = 1;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_YES_EXCLUDE_DESCENDANTS = 4;
    public static final int KEEP_SCREEN_ON = 67108864;
    public static final int LAST_APP_AUTOFILL_ID = 1073741823;
    public static final int LAYOUT_DIRECTION_UNDEFINED = -1;
    public static final int POINTER_CAPTURE_MODE_ABSOLUTE = 1;
    public static final int POINTER_CAPTURE_MODE_RELATIVE = 2;
    public static final int POINTER_CAPTURE_MODE_UNCAPTURED = 0;
    public static final int PUBLIC_STATUS_BAR_VISIBILITY_MASK = 16375;
    public static final int RECTANGLE_ON_SCREEN_REQUEST_SOURCE_INPUT_FOCUS = 3;
    public static final int RECTANGLE_ON_SCREEN_REQUEST_SOURCE_SCROLL_ONLY = 1;
    public static final int RECTANGLE_ON_SCREEN_REQUEST_SOURCE_TEXT_CURSOR = 2;
    public static final int RECTANGLE_ON_SCREEN_REQUEST_SOURCE_UNDEFINED = 0;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_DEFAULT = Float.NaN;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_HIGH = -4.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_LOW = -2.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_NORMAL = -3.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE = -1.0f;
    public static final int SCROLL_CAPTURE_HINT_AUTO = 0;
    public static final int SCROLL_CAPTURE_HINT_EXCLUDE = 1;
    public static final int SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS = 4;
    public static final int SCROLL_CAPTURE_HINT_INCLUDE = 2;
    public static final int SOUND_EFFECTS_ENABLED = 134217728;
    public static final int STATUS_BAR_DISABLE_BACK = 4194304;
    public static final int STATUS_BAR_DISABLE_CLOCK = 8388608;
    public static final int STATUS_BAR_DISABLE_EXPAND = 65536;
    public static final int STATUS_BAR_DISABLE_HOME = 2097152;
    public static final int STATUS_BAR_DISABLE_NOTIFICATION_ALERTS = 262144;
    public static final int STATUS_BAR_DISABLE_NOTIFICATION_ICONS = 131072;
    public static final int STATUS_BAR_DISABLE_NOTIFICATION_TICKER = 524288;
    public static final int STATUS_BAR_DISABLE_ONGOING_CALL_CHIP = 67108864;
    public static final int STATUS_BAR_DISABLE_RECENT = 16777216;
    public static final int STATUS_BAR_DISABLE_SEARCH = 33554432;
    public static final int STATUS_BAR_DISABLE_SYSTEM_INFO = 1048576;
    public static final int SYSTEM_UI_CLEARABLE_FLAGS = 7;
    public static final int TEXT_DIRECTION_FIRST_STRONG_LTR = 6;
    public static final int TEXT_DIRECTION_FIRST_STRONG_RTL = 7;
    protected static final java.lang.String VIEW_LOG_TAG = "View";
    protected static final int VIEW_STRUCTURE_FOR_ASSIST = 0;
    protected static final int VIEW_STRUCTURE_FOR_AUTOFILL = 1;
    protected static final int VIEW_STRUCTURE_FOR_CONTENT_CAPTURE = 2;
    protected static boolean sBrokenWindowBackground;
    public static boolean sDebugViewAttributes;
    public static java.lang.String sDebugViewAttributesApplicationPackage;
    protected static boolean sPreserveMarginParamsInLayoutParamConversion;
    protected static boolean sToolkitSetFrameRateReadOnlyFlagValue;
    public java.lang.String[] mAttributes;
    public boolean mCachingFailed;
    protected android.view.animation.Animation mCurrentAnimation;
    protected static java.lang.String debugIndent(int p0) { return null; }
    public static boolean isLayoutModeOptical(java.lang.Object p0) { return false; }
    public static void setTraceLayoutSteps(boolean p0) {}
    public static void setTracedRequestLayoutClassClass(java.lang.String p0) {}
    public void addChildrenForAccessibility(java.util.ArrayList p0) {}
    public void addExtraDataToAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0, java.lang.String p1, android.os.Bundle p2) {}
    public void addFrameMetricsListener(android.view.Window p0, android.view.Window.OnFrameMetricsAvailableListener p1, android.os.Handler p2) {}
    public void applyDrawableToTransparentRegion(android.graphics.drawable.Drawable p0, android.graphics.Region p1) {}
    public boolean canHaveDisplayList() { return false; }
    public boolean canNotifyAutofillEnterExitEvent() { return false; }
    protected boolean canReceivePointerEvents() { return mVisibility == VISIBLE || getAnimation() != null; }
    @SuppressWarnings("unchecked") public void captureTransitioningViews(java.util.List to) { if (getVisibility() == VISIBLE) to.add(this); }
    public void clearAccessibilityFocus() {}
    public void clearPendingCredentialRequest() {}
    public void clearTranslationState() {}
    public void clearViewTranslationCallback() {}
    public void clearViewTranslationResponse() {}
    protected boolean computeFitSystemWindows(Rect inoutInsets, Rect outLocalInsets) {
        WindowInsets innerInsets = computeSystemWindowInsets(new WindowInsets(inoutInsets), outLocalInsets);
        inoutInsets.set(innerInsets.getSystemWindowInsetsAsRect());
        return innerInsets.isSystemWindowInsetsConsumed();
    }
    protected void computeOpaqueFlags() {}
    public android.view.ScrollCaptureCallback createScrollCaptureCallbackInternal(android.graphics.Rect p0, android.graphics.Point p1) { return null; }
    public android.graphics.Bitmap createSnapshot(android.view.ViewDebug.CanvasProvider p0, boolean p1) { return null; }
    protected void damageInParent() { invalidateParent(); }
    public void debug() {}
    protected void debug(int p0) {}
    /** The result of an activity this view started (startActivityForResult), if it is the view of that name. */
    public boolean dispatchActivityResult(java.lang.String who, int request, int result, android.content.Intent data) {
        if (mStartActivityRequestWho == null || !mStartActivityRequestWho.equals(who)) return false;
        onActivityResult(request, result, data);
        mStartActivityRequestWho = null;
        return true;
    }
    private String mStartActivityRequestWho;
    public void dispatchCreateViewTranslationRequest(java.util.Map p0, int[] p1, android.view.translation.TranslationCapability p2, java.util.List p3) {}
    public void dispatchDisplayHint(int hint) { onDisplayHint(hint); }
    protected boolean dispatchGenericFocusedEvent(android.view.MotionEvent p0) { return false; }
    protected boolean dispatchGenericPointerEvent(android.view.MotionEvent p0) { return false; }
    protected void dispatchGetDisplayList() {}
    public void dispatchInitialProvideContentCaptureStructure() {}
    public void dispatchPointerCaptureChanged(boolean p0) {}
    public boolean dispatchPointerEvent(MotionEvent e) { return e.isTouchEvent() ? dispatchTouchEvent(e) : dispatchGenericMotionEvent(e); }
    public void dispatchProvideAutofillStructure(android.view.ViewStructure p0, int p1) {}
    public void dispatchProvideStructure(android.view.ViewStructure p0) {}
    public void dispatchScrollCaptureSearch(android.graphics.Rect p0, android.graphics.Point p1, java.util.function.Consumer p2) {}
    public void dispatchWindowSystemUiVisiblityChanged(int v) { onWindowSystemUiVisibilityChanged(v); }
    protected boolean drawsWithRenderNode(android.graphics.Canvas p0) { return false; }
    public void encode(android.view.ViewHierarchyEncoder p0) {}
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public void fakeFocusAfterAttachingToWindow() {}
    public void findAutofillableViewsByTraversal(java.util.List p0) {}
    public void findNamedViews(java.util.Map p0) {}
    /* (The window's its tree is in: megler.DecorView's.) */
    public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcher() {
        final ViewParent parent = getParent();
        return parent == null ? null : parent.findOnBackInvokedDispatcherForChild(this, this);
    }
    public android.view.View findViewByAccessibilityIdTraversal(int p0) { return this; }
    public android.view.View findViewByAutofillIdTraversal(int p0) { return this; }
    public void finishMovingTask() {}
    public void generateDisplayHash(java.lang.String p0, android.graphics.Rect p1, java.util.concurrent.Executor p2, android.view.displayhash.DisplayHashResultCallback p3) {}
    public java.lang.CharSequence getAccessibilityPaneTitle() { return (java.lang.CharSequence) megler.Fill.get(meglerFill, "AccessibilityPaneTitle"); }
    public int getAccessibilitySelectionEnd() { return getAccessibilitySelectionStart(); }
    public int getAccessibilitySelectionStart() { return -1; }
    public int getAccessibilityTraversalAfter() { return meglerNumber("AccessibilityTraversalAfter", NO_ID); }
    public int getAccessibilityTraversalBefore() { return meglerNumber("AccessibilityTraversalBefore", NO_ID); }
    public int getAccessibilityViewId() { return 0; }
    public int getAccessibilityWindowId() { return 0; }
    public java.lang.String getAllowedHandwritingDelegatePackageName() { return null; }
    public java.lang.String getAllowedHandwritingDelegatorPackageName() { return null; }
    public String[] getAutofillHints() { return (String[]) mAutofillHints; }
    public android.view.autofill.AutofillValue getAutofillValue() { return null; }
    public int getAutofillViewId() { return 0; }
    protected int getBottomPaddingOffset() { return 0; }
    public void getBoundsInWindow(android.graphics.Rect p0, boolean p1) {}
    public void getBoundsOnScreen(android.graphics.Rect out) { getBoundsOnScreen(out, false); }
    public void getBoundsOnScreen(android.graphics.Rect out, boolean clipToParent) {
        android.graphics.RectF r = new android.graphics.RectF();
        getBoundsOnScreen(r, clipToParent);
        r.round(out);
    }
    /** The view's box on the screen; or what of it lies in all the views round it. */
    public void getBoundsOnScreen(android.graphics.RectF out, boolean clipToParent) {
        int[] at = new int[2];
        getLocationOnScreen(at);
        out.set(at[0], at[1], at[0] + getWidth(), at[1] + getHeight());
        if (clipToParent) for (ViewParent p = mParent; p instanceof View; p = p.getParent()) {
            ((View) p).getLocationOnScreen(at);
            if (!out.intersect(at[0], at[1], at[0] + ((View) p).getWidth(), at[1] + ((View) p).getHeight())) { out.setEmpty(); return; }
        }
    }
    public android.view.contentcapture.ContentCaptureSession getContentCaptureSession() { return (android.view.contentcapture.ContentCaptureSession) megler.Fill.get(meglerFill, "ContentCaptureSession"); }
    public int getContentSensitivity() { return (megler.Fill.get(meglerFill, "ContentSensitivity") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "ContentSensitivity") : 0); }
    public int getFadingEdge() { return 0; }
    public int getFadingEdgeLength() { return 0; }
    public float getFrameContentVelocity() { return (megler.Fill.get(meglerFill, "FrameContentVelocity") instanceof Float ? (Float) megler.Fill.get(meglerFill, "FrameContentVelocity") : 0f); }
    public android.graphics.Rect getHandwritingArea() { return (android.graphics.Rect) megler.Fill.get(meglerFill, "HandwritingArea"); }
    public float getHandwritingBoundsOffsetBottom() { return 0f; }
    public float getHandwritingBoundsOffsetLeft() { return 0f; }
    public float getHandwritingBoundsOffsetRight() { return 0f; }
    public float getHandwritingBoundsOffsetTop() { return 0f; }
    public int getHandwritingDelegateFlags() { return (megler.Fill.get(meglerFill, "HandwritingDelegateFlags") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "HandwritingDelegateFlags") : 0); }
    public java.lang.Runnable getHandwritingDelegatorCallback() { return null; }
    protected float getHorizontalScrollFactor() { return ViewConfiguration.get(getContext()).getScaledHorizontalScrollFactor(); }
    public void getHotspotBounds(android.graphics.Rect out) { if (mBackground != null) mBackground.getHotspotBounds(out); else getBoundsOnScreen(out); }
    public int getImportantForContentCapture() { return mImportantForContentCapture; }
    public final android.graphics.Matrix getInverseMatrix() { return hasIdentityMatrix() ? new Matrix() : inverseMatrix(); }
    public CharSequence getIterableTextForAccessibility() { return getContentDescription(); }
    protected int getLeftPaddingOffset() { return 0; }
    public int[] getLocationOnScreen() { final int[] at = new int[2]; getLocationOnScreen(at); return at; }
    protected int getLongPressTimeoutMillis() { return 0; }
    protected boolean getNotifiedContentCaptureAppeared() { return false; }
    public android.view.View.OnLongClickListener getOnLongClickListener() { return null; }
    public android.graphics.Insets getOpticalInsets() { return (android.graphics.Insets) megler.Fill.get(meglerFill, "OpticalInsets"); }
    public android.os.OutcomeReceiver getPendingCredentialCallback() { return null; }
    public android.credentials.GetCredentialRequest getPendingCredentialRequest() { return (android.credentials.GetCredentialRequest) megler.Fill.get(meglerFill, "PendingCredentialRequest"); }
    public java.util.List getPreferKeepClearRects() { return (megler.Fill.get(meglerFill, "PreferKeepClearRects") != null ? (java.util.List) megler.Fill.get(meglerFill, "PreferKeepClearRects") : new java.util.ArrayList()); }
    public java.lang.String[] getReceiveContentMimeTypes() { return mReceiveContentMimeTypes; }
    public float getRequestedFrameRate() { return (megler.Fill.get(meglerFill, "RequestedFrameRate") instanceof Float ? (Float) megler.Fill.get(meglerFill, "RequestedFrameRate") : 0f); }
    protected int getRightPaddingOffset() { return 0; }
    public android.view.AttachedSurfaceControl getRootSurfaceControl() { return null; }
    public int getScrollCaptureHint() { return meglerNumber("ScrollCaptureHint", 0); }
    public int getSourceLayoutResId() { return 0; }
    public CharSequence getStateDescription() { return mStateDescription; }
    public java.lang.CharSequence getSupplementalDescription() { return (java.lang.CharSequence) megler.Fill.get(meglerFill, "SupplementalDescription"); }
    public java.util.List<Rect> getSystemGestureExclusionRects() { return mGestureExclusions == null ? java.util.Collections.<Rect>emptyList() : mGestureExclusions; }
    public java.lang.CharSequence getTooltip() { return null; }
    public android.view.View getTooltipView() { return this; }
    protected int getTopPaddingOffset() { return 0; }
    public long getUniqueDrawingId() { return meglerNode().getUniqueId(); }
    public java.util.List getUnrestrictedPreferKeepClearRects() { return (megler.Fill.get(meglerFill, "UnrestrictedPreferKeepClearRects") != null ? (java.util.List) megler.Fill.get(meglerFill, "UnrestrictedPreferKeepClearRects") : new java.util.ArrayList()); }
    protected float getVerticalScrollFactor() { return ViewConfiguration.get(getContext()).getScaledVerticalScrollFactor(); }
    public android.view.translation.ViewTranslationCallback getViewTranslationCallback() { return (android.view.translation.ViewTranslationCallback) megler.Fill.get(meglerFill, "ViewTranslationCallback"); }
    public android.view.translation.ViewTranslationResponse getViewTranslationResponse() { return null; }
    protected android.view.IWindow getWindow() { return null; }
    protected boolean handleScrollBarDragging(android.view.MotionEvent p0) { return false; }
    protected boolean hasContentOnApplyWindowInsetsListener() { return false; }
    protected boolean hasHoveredChild() { return false; }
    public boolean hasImeFocus() { return false; }
    protected boolean hasOpaqueScrollbars() { return false; }
    public boolean hasShadow() { return mMeglerNode != null && mMeglerNode.hasShadow(); }
    public boolean hasTranslationTransientState() { return false; }
    public boolean hideAutofillHighlight() { return false; }
    public boolean includeForAccessibility() { return false; }
    public boolean includeForAccessibility(boolean p0) { return false; }
    protected void invalidateParentCaches() { invalidateParent(); }
    /* (What a view moved in itself without scrollTo -- a list past its end -- is drawn anew.) */
    protected void invalidateParentIfNeeded() { invalidate(true); }
    protected void invalidateParentIfNeededAndWasQuickRejected() { invalidateParent(); }
    public boolean isAccessibilityDataSensitive() { return (megler.Fill.get(meglerFill, "AccessibilityDataSensitive") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "AccessibilityDataSensitive") : false); }
    public boolean isAccessibilityHeading() { return (mPrivateFlags & PFLAG_ACCESSIBILITY_HEADING) != 0; }
    public boolean isAccessibilitySelectionExtendable() { return false; }
    public boolean isActionableForAccessibility() { return isClickable() || isLongClickable() || isFocusable(); }
    public boolean isAssistBlocked() { return (megler.Fill.get(meglerFill, "AssistBlocked") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "AssistBlocked") : false); }
    public boolean isAutoHandwritingEnabled() { return meglerYes("AutoHandwritingEnabled"); }
    public boolean isAutofilled() { return (megler.Fill.get(meglerFill, "Autofilled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "Autofilled") : false); }
    public boolean isContentSensitive() { return false; }
    public boolean isCredential() { return meglerYes("IsCredential"); }
    public boolean isForceDarkAllowed() { return false; }
    /* (Android's, but for a layout of the platform's own that says otherwise: a FrameLayout is padded by the larger of its own padding and the foreground's, not by both.) */
    public boolean isForegroundInsidePadding() { return true; }
    public boolean isFrameworkOptionalFitsSystemWindows() { return false; }
    public boolean isHandwritingDelegate() { return false; }
    public boolean isImportantForAutofill() { return false; }
    public boolean isImportantForContentCapture() { return false; }
    protected boolean isPaddingOffsetRequired() { return false; }
    public boolean isPreferKeepClear() { return meglerYes("PreferKeepClear"); }
    public boolean isScreenReaderFocusable() { return (mPrivateFlags & PFLAG_SCREEN_READER_FOCUSABLE) != 0; }
    public boolean isStylusHandwritingAvailable() { return false; }
    protected boolean isVerticalScrollBarHidden() { return false; }
    public boolean isVisibleToUser() { return isVisibleToUser(null); }
    /** Whether any of the view, or of a part of it, can be seen: it and all round it shown and not transparent, and not cut away. */
    protected boolean isVisibleToUser(Rect part) {
        if (mRoot == null || getWindowVisibility() != VISIBLE) return false;
        for (View v = this; v != null; v = v.mParent) if (v.getAlpha() <= 0 || v.getTransitionAlpha() <= 0 || v.mVisibility != VISIBLE) return false;
        final Rect seen = new Rect();
        final Point at = new Point();
        if (!getGlobalVisibleRect(seen, at)) return false;
        if (part == null) return true;
        seen.offset(-at.x, -at.y);
        return part.intersect(seen);
    }
    public boolean isVisibleToUserForAutofill(int p0) { return false; }
    public void makeFrameworkOptionalFitsSystemWindows() {}
    /* makeOptionalFitsSystemWindows (see the top of the file): fits system windows only while the window is not laid out under the bars. */
    private boolean mOptionalFits;
    public void makeOptionalFitsSystemWindows() { mOptionalFits = true; }
    boolean meglerOptionalFitsNot() {
        if (!mOptionalFits) return false;
        View r = getRootView();
        int sys = getWindowSystemUiVisibility() | r.getSystemUiVisibility();
        if ((sys & (SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)) != 0) return true;
        return r instanceof megler.DecorView && !((megler.DecorView) r).getWindowMegler().meglerDecorFits();
    }
    public void mapRectFromViewToScreenCoords(android.graphics.RectF r, boolean clipToParent) {
        mapRectFromViewToWindowCoords(r, clipToParent);
        if (mRoot != null) r.offset(mRoot.windowX(), mRoot.windowY());
    }
    /** A part of the view, where it is in the window; no more of it than each group over it shows, if asked. */
    public void mapRectFromViewToWindowCoords(android.graphics.RectF r, boolean clipToParent) {
        for (View v = this; v != null; v = v.mParent) {
            if (!v.hasIdentityMatrix()) v.getMatrix().mapRect(r);
            r.offset(v.mLeft, v.mTop);
            final View group = v.mParent;
            if (group == null) return;
            r.offset(-group.mScrollX, -group.mScrollY);
            if (clipToParent) r.set(Math.max(r.left, 0), Math.max(r.top, 0), Math.min(r.right, group.getWidth()), Math.min(r.bottom, group.getHeight()));
        }
    }
    public void notifyEnterOrExitForAutoFillIfNeeded(boolean p0) {}
    public void notifySubtreeAccessibilityStateChangedIfNeeded() {}
    public void notifyViewAccessibilityStateChangedIfNeeded(int p0) {}
    public void onActivityResult(int p0, int p1, android.content.Intent p2) {}
    public boolean onCapturedPointerEvent(android.view.MotionEvent p0) { return false; }
    public void onCloseSystemDialogs(java.lang.String p0) {}
    public void onCreateViewTranslationRequest(int[] p0, java.util.function.Consumer p1) {}
    public void onCreateVirtualViewTranslationRequests(long[] p0, int[] p1, java.util.function.Consumer p2) {}
    protected void onDisplayHint(int p0) {}
    public void onGetCredentialException(java.lang.String p0, java.lang.String p1) {}
    public void onGetCredentialResponse(android.credentials.GetCredentialResponse p0) {}
    public void onInputConnectionClosedInternal() {}
    public void onInputConnectionOpenedInternal(android.view.inputmethod.InputConnection p0, android.view.inputmethod.EditorInfo p1, android.os.Handler p2) {}
    public void onMovedToDisplay(int p0, android.content.res.Configuration p1) {}
    public void onPointerCaptureChange(boolean p0) {}
    public void onProvideAutofillStructure(android.view.ViewStructure p0, int p1) {}
    public void onProvideAutofillVirtualStructure(android.view.ViewStructure p0, int p1) {}
    public void onProvideContentCaptureStructure(android.view.ViewStructure p0, int p1) {}
    public void onProvideStructure(android.view.ViewStructure p0) {}
    protected void onProvideStructure(android.view.ViewStructure p0, int p1, int p2) {}
    public void onProvideVirtualStructure(android.view.ViewStructure p0) {}
    public void onScreenStateChanged(int p0) {}
    public void onScrollCaptureSearch(android.graphics.Rect p0, android.graphics.Point p1, java.util.function.Consumer p2) {}
    protected boolean onSetAlpha(int p0) { return false; }
    public void onSystemBarAppearanceChanged(int p0) {}
    public void onViewTranslationResponse(android.view.translation.ViewTranslationResponse p0) {}
    public void onVirtualViewTranslationResponses(android.util.LongSparseArray p0) {}
    public void outputDirtyFlags(java.lang.String p0, boolean p1, int p2) {}
    public void performHapticFeedbackForInputDevice(int p0, int p1, int p2, int p3) {}
    protected boolean pointInHoveredChild(android.view.MotionEvent p0) { return false; }
    /** Whether a point is in the view, or no further than `slop` outside it. */
    public boolean pointInView(float x, float y, float slop) { return x >= -slop && y >= -slop && x < getWidth() + slop && y < getHeight() + slop; }
    public void postInvalidateDelayed(long ms, int l, int t, int r, int b) { postDelayed(() -> invalidate(l, t, r, b), ms); }
    public void prepareForExtendedAccessibilitySelection() {}
    public boolean probablyHasInput() { return false; }
    public void removeFrameMetricsListener(android.view.Window.OnFrameMetricsAvailableListener p0) {}
    public boolean requestAccessibilityFocus() { return false; }
    public void requestKeyboardShortcuts(java.util.List p0, int p1) {}
    public void requestPointerCapture(int p0) {}
    public boolean requestRectangleOnScreen(Rect r, boolean immediate, int source) { return requestRectangleOnScreen(r, immediate); }
    public void resetSubtreeAutofillIds() {}
    public void resolveLayoutParams() { if (mLayoutParams != null) mLayoutParams.resolveLayoutDirection(getLayoutDirection()); }
    public void setAccessibilityDataSensitive(int p0) { meglerFill = megler.Fill.put(meglerFill, "AccessibilityDataSensitive", Integer.valueOf(p0)); }
    public void setAccessibilitySelection(int p0, int p1) {}
    public void setAllowedHandwritingDelegatePackage(java.lang.String p0) {}
    public void setAllowedHandwritingDelegatorPackage(java.lang.String p0) {}
    public void setAssistBlocked(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "AssistBlocked", Boolean.valueOf(p0)); }
    public void setAutofilled(boolean p0, boolean p1) {}
    public void setBackdropRenderEffect(android.graphics.RenderEffect p0) {}
    public void setContentCaptureSession(android.view.contentcapture.ContentCaptureSession p0) { meglerFill = megler.Fill.put(meglerFill, "ContentCaptureSession", p0); }
    public void setContentSensitivity(int p0) { meglerFill = megler.Fill.put(meglerFill, "ContentSensitivity", Integer.valueOf(p0)); }
    protected void setDetached(boolean p0) {}
    public void setDisabledSystemUiVisibility(int p0) {}
    public void setFrameContentVelocity(float p0) { meglerFill = megler.Fill.put(meglerFill, "FrameContentVelocity", Float.valueOf(p0)); }
    public void setHandwritingArea(android.graphics.Rect p0) { meglerFill = megler.Fill.put(meglerFill, "HandwritingArea", p0); }
    public void setHandwritingBoundsOffsets(float p0, float p1, float p2, float p3) {}
    public void setHandwritingDelegateFlags(int p0) { meglerFill = megler.Fill.put(meglerFill, "HandwritingDelegateFlags", Integer.valueOf(p0)); }
    public void setHasTranslationTransientState(boolean p0) {}
    public void setIsCredential(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "IsCredential", Boolean.valueOf(p0)); }
    public void setIsHandwritingDelegate(boolean p0) {}
    public void setNotifyAutofillManagerOnClick(boolean p0) {}
    public void setOpticalInsets(android.graphics.Insets p0) { meglerFill = megler.Fill.put(meglerFill, "OpticalInsets", p0); }
    public void setPendingCredentialRequest(android.credentials.GetCredentialRequest p0, android.os.OutcomeReceiver p1) {}
    public void setPreferKeepClearRects(java.util.List p0) { meglerFill = megler.Fill.put(meglerFill, "PreferKeepClearRects", p0); }
    /** The view drawn through its effect, by its node (meglerNode); of one with no list, a TextureView or a WebView, a blur alone (drawFromParent). */
    public void setRenderEffect(android.graphics.RenderEffect effect) {
        if (effect == mRenderEffect) return;
        mRenderEffect = effect;
        if (mMeglerNode != null) mMeglerNode.setRenderEffect(effect);
        invalidateParent();
        invalidate(true);
    }
    public void setRequestedFrameRate(float p0) { meglerFill = megler.Fill.put(meglerFill, "RequestedFrameRate", Float.valueOf(p0)); }
    /** A circle the view is drawn clipped to (drawFromParent), as Android's RevealAnimator sets one (ViewAnimationUtils, overlaid). */
    public void setRevealClip(boolean clip, float x, float y, float radius) {
        if (!clip && mRevealClip == null) return;
        mRevealClip = clip ? new float[] { x, y, Math.max(0, radius) } : null;
        invalidate(true);
        invalidateParent();
    }
    public void setScrollCaptureCallback(android.view.ScrollCaptureCallback p0) {}
    public void setShowingLayoutBounds(boolean p0) {}
    public void setSupplementalDescription(java.lang.CharSequence p0) { meglerFill = megler.Fill.put(meglerFill, "SupplementalDescription", p0); }
    /** A tag of the platform's own, under an id of the platform's (a scene's of the view it is in, a view a transition has laid over its own). */
    public void setTagInternal(int key, Object t) {
        if (key >>> 24 != 1) throw new IllegalArgumentException("The key must be a framework-specific resource id.");
        setTag(key, t);
    }
    public void setUnrestrictedPreferKeepClearRects(java.util.List p0) { meglerFill = megler.Fill.put(meglerFill, "UnrestrictedPreferKeepClearRects", p0); }
    public void setUsageHint(int p0) {}
    public void setViewTranslationCallback(android.view.translation.ViewTranslationCallback p0) { meglerFill = megler.Fill.put(meglerFill, "ViewTranslationCallback", p0); }
    public boolean shouldTrackHandwritingArea() { return false; }
    public void startActivityForResult(android.content.Intent i, int request) {
        mStartActivityRequestWho = "@android:view:" + System.identityHashCode(this);
        getContext().startActivityForResult(mStartActivityRequestWho, i, request, null);
    }
    public boolean startMovingTask(float p0, float p1) { return false; }
    public boolean toGlobalMotionEvent(MotionEvent e) { if (mRoot == null) return false; final Matrix m = new Matrix(); transformMatrixToGlobal(m); e.transform(m); return true; }
    public boolean toLocalMotionEvent(MotionEvent e) { if (mRoot == null) return false; final Matrix m = new Matrix(); transformMatrixToLocal(m); e.transform(m); return true; }
    public void transformMatrixRootToLocal(android.graphics.Matrix p0) {}
    public android.graphics.RenderNode updateDisplayListIfDirty() {
        android.graphics.RenderNode n = meglerNode();
        if (mRoot != null && meglerListable()) {
            meglerUpdateLists();
            if (meglerListsOn() && meglerDrawnSelf()) {
                int w = getWidth(), h = getHeight();
                if (w > 0 && h > 0 && (!n.hasDisplayList() || meglerRecordNow())) meglerRecord(n, w, h);
            }
        }
        return n;
    }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.view.View p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    public static final class NoPreloadHolder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public NoPreloadHolder() {}
        public static int[][] parseFrameRateMapping(java.lang.String p0) { return null; }
    }
    // ---- end of generated nested classes
}
