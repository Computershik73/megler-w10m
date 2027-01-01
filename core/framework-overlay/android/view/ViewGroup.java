// Overlay of core/framework/src/android/view/ViewGroup.java (tools/build-framework.sh).
// It differs in one statement of the constructors' init(): the WILL_NOT_DRAW flag is set directly (View.meglerWillNotDraw,
// added by the overlay's View), as Android's ViewGroup sets it (setFlags(WILL_NOT_DRAW, DRAW_MASK)), where the original
// called setWillNotDraw(true).
//
// Why. setWillNotDraw is public and not final, and a subclass may override it; called from the constructor it runs the
// subclass's override before the subclass's own constructor has set anything up. Chromium's CompositorView (Brave 1.97)
// overrides it to pass the call on to its surfaces, which it makes in its constructor afterwards, and the browser's main
// activity ended at its layout's inflation with a NullPointerException there.
//
// And in makeOptionalFitsSystemWindows, which marks this group and its children, as Android's does (see the overlay's
// View); the original's did nothing.
//
// And in dispatchApplyWindowInsets, for an app made for Android 11 or later (Manifest.targetSdk 30 and up): each child is
// given the insets this group was left with, as Android 11's ViewGroup gives them, not what the child before it returned. An
// app made for an earlier Android has them as before, each child what the one before it returned, until one consumes them.
// Consumed insets end the dispatch now (WindowInsets, overlaid), and a child that consumed them no longer kept them from the
// children after it.
//
// And, with the flag trace-touch (a file of that name in the data folder's flags), a pointer going down says in the log, for
// each group it reaches, the point in the group, each child it is under and whether that child took it, or that none did:
// where a tap that does nothing stops.
//
// And dispatchVisibilityAggregated, Android's: a group whose visibility changes in a window tells its visible children
// whether they are shown (see the overlay's View). attachViewToParent tells them too, as Android's does since 7: RecyclerView
// takes its rows out of itself for a layout and puts those it keeps back so, and a row that was out when its list was shown
// again (told it was hidden before it went out, and nothing since) hears it is shown; Litho's LithoView, told it is not shown,
// stops mounting until it hears otherwise.
//
// And addViewInner gives a child its layout parameters through the child's own setLayoutParams, as Android's does (but for
// addViewInLayout(.., true), which sets the field, as Android's): the original set the field, so a view's override of
// setLayoutParams never ran as the view was added or inflated. Citymapper's BottomSheetContainerView (11.60) gives its
// CoordinatorLayout parameters their behavior there, and every screen that looks for the sheet above it ended the app with
// "Not inside a bottom sheet".
//
// And cleanupLayoutState takes a view's layout request back (its PFLAG_FORCE_LAYOUT), as Android's does: it did nothing.
// A group whose requestLayout does not go on to View's (Compose's AndroidViewsHandler, the parent of every view a Compose
// screen holds) calls it on itself there, so that the next request of a child reaches it again; with nothing done the
// group stayed "layout requested" from its making until its next layout, and a held view that asked for its layout
// meanwhile (a child's requestLayout stops at a parent that has one asked) was not measured again.
//
// And a child is attached to the window once, as on Android: one this group adds while its own onAttachedToWindow runs is
// attached after it, by dispatchAttachedToWindow's loop over the children, and not by addViewInner too (Android's
// FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW); and the loops of attaching and detaching go over the children as they are when
// they start, each child still this group's (see the overlay's View: a view attached already is not attached again). The
// original attached such a child twice, its onAttachedToWindow heard twice with no detach between: react-native-screens'
// ScreenStack commits its fragments in its onAttachedToWindow, which adds its screens to it then, and BBPlayer's tabs
// (TabsContainer) ended the mount of its React Native screen with "ColorSchemeCoordinator's setup method must not be called
// again without calling teardown() first" (issue #22).
//
// And a row taken out of its parent and put back in one layout (RecyclerView's scrap, bound anew meanwhile) is drawn as it is
// then: what changed in it while it was out was noted up to the row alone (View.meglerListInvalid), and the frame's walk, which
// goes by those notes from the window down, never came there again. A text two groups deep in such a row stayed what it was,
// for as long as the row did, whatever it was set to later.
//
// And the order a pointer finds the children in (touches, hovering, a mouse's other events): by Z where a child is raised
// (elevation, translationZ), children of one Z in their drawing order, getChildDrawingOrder's where the group has one -- as
// Android's buildTouchDispatchChildList and buildOrderedChildList, and as dispatchDraw already drew them. The original went
// by the children's index alone (and hovering and the mouse's events by it even where a drawing order was given): a child
// raised over a later sibling was drawn over it but its touches went to the sibling underneath.
//
// And a child taken out while its animation runs (View.startAnimation) leaves the group's children at once but not the
// screen: it is drawn, attached to the window still, until the animation is at its end, whose listener is told then, and only
// then detached (Android's mDisappearingChildren). The original detached it there and then: what an app fades or slides out
// so -- startAnimation, then removeView -- was gone in one frame, and an onAnimationEnd that has something to do was never
// heard. One in a view transition is out at its animation's end too, not drawn whole until endViewTransition comes.
//
// And getChildVisibleRect puts a child's rectangle into the window's coordinates and cuts it to what each view on the way
// shows, as Android's: it said "all of it" of any rectangle and left it as it was, for whoever asks a parent itself
// (View.getGlobalVisibleRect has a way of its own). And an action mode a view in the group asks for goes up to the window's
// decor (startActionModeForChild), by the method without a type first where a group of the app's own has that alone.
//
// And children are drawn by their height above the group (getZ), each one's shadow before it but, where several stand close
// together, before the first of them, so that no shadow lies on a neighbour as high: Android's order (dispatchDraw).
//
// And the focus goes through a group as on Android 14 (see the overlay's View): the next view is looked for by where it lies
// (FocusFinder), from the window's root; what can take the focus is gathered in reading order; a group asked for it backwards,
// up or left begins with its last child; a child taken out with the focus leaves it to the window's first view that can have
// it; the default child (focusedByDefault), the groups for the keyboard and those a touch screen shuts to it
// (touchscreenBlocksFocus) are known. And a key goes to the view with the focus alone, not to the groups round it after: a
// group has it when it has the focus itself. The original asked each group on the way up too. And a rectangle is taken from a
// view to a group round it by the views' own scrolling (offsetDescendantRectToMyCoords), not by the group's.
//
// Everything else is the original's, unchanged.
package android.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.*;
import android.os.Bundle;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.animation.LayoutAnimationController;
import java.util.ArrayList;

public abstract class ViewGroup extends View implements ViewParent, ViewManager {
    public static final int FOCUS_BEFORE_DESCENDANTS = 0x20000, FOCUS_AFTER_DESCENDANTS = 0x40000, FOCUS_BLOCK_DESCENDANTS = 0x60000;
    public static final int PERSISTENT_NO_CACHE = 0, PERSISTENT_ANIMATION_CACHE = 1, PERSISTENT_SCROLLING_CACHE = 2, PERSISTENT_ALL_CACHES = 3,
        LAYOUT_MODE_CLIP_BOUNDS = 0, LAYOUT_MODE_OPTICAL_BOUNDS = 1;
    protected static final int CLIP_TO_PADDING_MASK = 0x22, FLAG_SUPPORT_STATIC_TRANSFORMATIONS = 0x800, FLAG_USE_CHILD_DRAWING_ORDER = 0x400;

    public interface OnHierarchyChangeListener { void onChildViewAdded(View parent, View child); void onChildViewRemoved(View parent, View child); }

    public static class LayoutParams {
        public static final int MATCH_PARENT = -1, FILL_PARENT = -1, WRAP_CONTENT = -2;
        public int width, height;
        public LayoutAnimationController.AnimationParameters layoutAnimationParameters;
        public LayoutParams(Context c, AttributeSet attrs) {
            TypedArray a = c.obtainStyledAttributes(attrs, megler.S.ViewGroup_Layout);
            setBaseAttributes(a, megler.S.ViewGroup_Layout_layout_width, megler.S.ViewGroup_Layout_layout_height);
            a.recycle();
        }
        public LayoutParams(int w, int h) { width = w; height = h; }
        public LayoutParams(LayoutParams o) { width = o.width; height = o.height; }
        LayoutParams() {}
        protected void encodeProperties(android.view.ViewHierarchyEncoder encoder) {}
        protected void setBaseAttributes(TypedArray a, int wi, int hi) { width = a.getLayoutDimension(wi, "layout_width"); height = a.getLayoutDimension(hi, "layout_height"); }
        public void resolveLayoutDirection(int d) {}
        protected static String sizeToString(int s) { return s == WRAP_CONTENT ? "wrap-content" : s == MATCH_PARENT ? "match-parent" : String.valueOf(s); }
        public String debug(String p) { return p + "ViewGroup.LayoutParams={ width=" + sizeToString(width) + ", height=" + sizeToString(height) + " }"; }
        // ---- generated by tools/compat/fillmembers.py (LayoutParams): the platform's members this class does not write (signatures only)
        public void onDebugDraw(android.view.View p0, android.graphics.Canvas p1, android.graphics.Paint p2) {}
        // ---- end of generated members (LayoutParams)
    }
    /* (Android 14's; less what draws and tells it to tools.) */
    public static class MarginLayoutParams extends ViewGroup.LayoutParams {
        /**
         * The left margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        public int leftMargin;

        /**
         * The top margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        public int topMargin;

        /**
         * The right margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        public int rightMargin;

        /**
         * The bottom margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        public int bottomMargin;

        /**
         * The start margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        private int startMargin = DEFAULT_MARGIN_RELATIVE;

        /**
         * The end margin in pixels of the child. Margin values should be positive.
         * Call {@link ViewGroup#setLayoutParams(LayoutParams)} after reassigning a new value
         * to this field.
         */
        private int endMargin = DEFAULT_MARGIN_RELATIVE;

        /**
         * The default start and end margin.
         * @hide
         */
        public static final int DEFAULT_MARGIN_RELATIVE = Integer.MIN_VALUE;

        /**
         * Bit  0: layout direction
         * Bit  1: layout direction
         * Bit  2: left margin undefined
         * Bit  3: right margin undefined
         * Bit  4: is RTL compatibility mode
         * Bit  5: need resolution
         *
         * Bit 6 to 7 not used
         *
         * @hide
         */
        byte mMarginFlags;

        private static final int LAYOUT_DIRECTION_MASK = 0x00000003;
        private static final int LEFT_MARGIN_UNDEFINED_MASK = 0x00000004;
        private static final int RIGHT_MARGIN_UNDEFINED_MASK = 0x00000008;
        private static final int RTL_COMPATIBILITY_MODE_MASK = 0x00000010;
        private static final int NEED_RESOLUTION_MASK = 0x00000020;

        private static final int DEFAULT_MARGIN_RESOLVED = 0;
        private static final int UNDEFINED_MARGIN = DEFAULT_MARGIN_RELATIVE;

        /**
         * Creates a new set of layout parameters. The values are extracted from
         * the supplied attributes set and context.
         *
         * @param c the application environment
         * @param attrs the set of attributes from which to extract the layout
         *              parameters' values
         */
        public MarginLayoutParams(Context c, AttributeSet attrs) {
            super();

            TypedArray a = c.obtainStyledAttributes(attrs, com.android.internal.R.styleable.ViewGroup_MarginLayout);
            setBaseAttributes(a,
                    com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_width,
                    com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_height);

            int margin = a.getDimensionPixelSize(
                    com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_margin, -1);
            if (margin >= 0) {
                leftMargin = margin;
                topMargin = margin;
                rightMargin= margin;
                bottomMargin = margin;
            } else {
                int horizontalMargin = a.getDimensionPixelSize(
                        com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginHorizontal, -1);
                int verticalMargin = a.getDimensionPixelSize(
                        com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginVertical, -1);

                if (horizontalMargin >= 0) {
                    leftMargin = horizontalMargin;
                    rightMargin = horizontalMargin;
                } else {
                    leftMargin = a.getDimensionPixelSize(
                            com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginLeft,
                            UNDEFINED_MARGIN);
                    if (leftMargin == UNDEFINED_MARGIN) {
                        mMarginFlags |= LEFT_MARGIN_UNDEFINED_MASK;
                        leftMargin = DEFAULT_MARGIN_RESOLVED;
                    }
                    rightMargin = a.getDimensionPixelSize(
                            com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginRight,
                            UNDEFINED_MARGIN);
                    if (rightMargin == UNDEFINED_MARGIN) {
                        mMarginFlags |= RIGHT_MARGIN_UNDEFINED_MASK;
                        rightMargin = DEFAULT_MARGIN_RESOLVED;
                    }
                }

                startMargin = a.getDimensionPixelSize(
                        com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginStart,
                        DEFAULT_MARGIN_RELATIVE);
                endMargin = a.getDimensionPixelSize(
                        com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginEnd,
                        DEFAULT_MARGIN_RELATIVE);

                if (verticalMargin >= 0) {
                    topMargin = verticalMargin;
                    bottomMargin = verticalMargin;
                } else {
                    topMargin = a.getDimensionPixelSize(
                            com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginTop,
                            DEFAULT_MARGIN_RESOLVED);
                    bottomMargin = a.getDimensionPixelSize(
                            com.android.internal.R.styleable.ViewGroup_MarginLayout_layout_marginBottom,
                            DEFAULT_MARGIN_RESOLVED);
                }

                if (isMarginRelative()) {
                   mMarginFlags |= NEED_RESOLUTION_MASK;
                }
            }

            if (View.isRtlCompatibilityMode()) {
                mMarginFlags |= RTL_COMPATIBILITY_MODE_MASK;
            }

            // Layout direction is LTR by default
            mMarginFlags |= LAYOUT_DIRECTION_LTR;

            a.recycle();
        }

        public MarginLayoutParams(int width, int height) {
            super(width, height);

            mMarginFlags |= LEFT_MARGIN_UNDEFINED_MASK;
            mMarginFlags |= RIGHT_MARGIN_UNDEFINED_MASK;

            mMarginFlags &= ~NEED_RESOLUTION_MASK;
            mMarginFlags &= ~RTL_COMPATIBILITY_MODE_MASK;
        }

        /**
         * Copy constructor. Clones the width, height and margin values of the source.
         *
         * @param source The layout params to copy from.
         */
        public MarginLayoutParams(MarginLayoutParams source) {
            this.width = source.width;
            this.height = source.height;

            this.leftMargin = source.leftMargin;
            this.topMargin = source.topMargin;
            this.rightMargin = source.rightMargin;
            this.bottomMargin = source.bottomMargin;
            this.startMargin = source.startMargin;
            this.endMargin = source.endMargin;

            this.mMarginFlags = source.mMarginFlags;
        }

        public MarginLayoutParams(LayoutParams source) {
            super(source);

            mMarginFlags |= LEFT_MARGIN_UNDEFINED_MASK;
            mMarginFlags |= RIGHT_MARGIN_UNDEFINED_MASK;

            mMarginFlags &= ~NEED_RESOLUTION_MASK;
            mMarginFlags &= ~RTL_COMPATIBILITY_MODE_MASK;
        }

        /**
         * @hide Used internally.
         */
        public final void copyMarginsFrom(MarginLayoutParams source) {
            this.leftMargin = source.leftMargin;
            this.topMargin = source.topMargin;
            this.rightMargin = source.rightMargin;
            this.bottomMargin = source.bottomMargin;
            this.startMargin = source.startMargin;
            this.endMargin = source.endMargin;

            this.mMarginFlags = source.mMarginFlags;
        }

        /**
         * Sets the margins, in pixels. A call to {@link android.view.View#requestLayout()} needs
         * to be done so that the new margins are taken into account. Left and right margins may be
         * overridden by {@link android.view.View#requestLayout()} depending on layout direction.
         * Margin values should be positive.
         *
         * @param left the left margin size
         * @param top the top margin size
         * @param right the right margin size
         * @param bottom the bottom margin size
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginLeft
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginTop
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginRight
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginBottom
         */
        public void setMargins(int left, int top, int right, int bottom) {
            leftMargin = left;
            topMargin = top;
            rightMargin = right;
            bottomMargin = bottom;
            mMarginFlags &= ~LEFT_MARGIN_UNDEFINED_MASK;
            mMarginFlags &= ~RIGHT_MARGIN_UNDEFINED_MASK;
            if (isMarginRelative()) {
                mMarginFlags |= NEED_RESOLUTION_MASK;
            } else {
                mMarginFlags &= ~NEED_RESOLUTION_MASK;
            }
        }

        /**
         * Sets the relative margins, in pixels. A call to {@link android.view.View#requestLayout()}
         * needs to be done so that the new relative margins are taken into account. Left and right
         * margins may be overridden by {@link android.view.View#requestLayout()} depending on
         * layout direction. Margin values should be positive.
         *
         * @param start the start margin size
         * @param top the top margin size
         * @param end the right margin size
         * @param bottom the bottom margin size
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginStart
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginTop
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginEnd
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginBottom
         *
         * @hide
         */
        public void setMarginsRelative(int start, int top, int end, int bottom) {
            startMargin = start;
            topMargin = top;
            endMargin = end;
            bottomMargin = bottom;
            mMarginFlags |= NEED_RESOLUTION_MASK;
        }

        /**
         * Sets the relative start margin. Margin values should be positive.
         *
         * @param start the start margin size
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginStart
         */
        public void setMarginStart(int start) {
            startMargin = start;
            mMarginFlags |= NEED_RESOLUTION_MASK;
        }

        /**
         * Returns the start margin in pixels.
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginStart
         *
         * @return the start margin in pixels.
         */
        public int getMarginStart() {
            if (startMargin != DEFAULT_MARGIN_RELATIVE) return startMargin;
            if ((mMarginFlags & NEED_RESOLUTION_MASK) == NEED_RESOLUTION_MASK) {
                doResolveMargins();
            }
            switch(mMarginFlags & LAYOUT_DIRECTION_MASK) {
                case View.LAYOUT_DIRECTION_RTL:
                    return rightMargin;
                case View.LAYOUT_DIRECTION_LTR:
                default:
                    return leftMargin;
            }
        }

        /**
         * Sets the relative end margin. Margin values should be positive.
         *
         * @param end the end margin size
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginEnd
         */
        public void setMarginEnd(int end) {
            endMargin = end;
            mMarginFlags |= NEED_RESOLUTION_MASK;
        }

        /**
         * Returns the end margin in pixels.
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginEnd
         *
         * @return the end margin in pixels.
         */
        public int getMarginEnd() {
            if (endMargin != DEFAULT_MARGIN_RELATIVE) return endMargin;
            if ((mMarginFlags & NEED_RESOLUTION_MASK) == NEED_RESOLUTION_MASK) {
                doResolveMargins();
            }
            switch(mMarginFlags & LAYOUT_DIRECTION_MASK) {
                case View.LAYOUT_DIRECTION_RTL:
                    return leftMargin;
                case View.LAYOUT_DIRECTION_LTR:
                default:
                    return rightMargin;
            }
        }

        /**
         * Check if margins are relative.
         *
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginStart
         * @attr ref android.R.styleable#ViewGroup_MarginLayout_layout_marginEnd
         *
         * @return true if either marginStart or marginEnd has been set.
         */
        public boolean isMarginRelative() {
            return (startMargin != DEFAULT_MARGIN_RELATIVE || endMargin != DEFAULT_MARGIN_RELATIVE);
        }

        /**
         * Set the layout direction
         * @param layoutDirection the layout direction.
         *        Should be either {@link View#LAYOUT_DIRECTION_LTR}
         *                     or {@link View#LAYOUT_DIRECTION_RTL}.
         */
        public void setLayoutDirection(int layoutDirection) {
            if (layoutDirection != View.LAYOUT_DIRECTION_LTR &&
                    layoutDirection != View.LAYOUT_DIRECTION_RTL) return;
            if (layoutDirection != (mMarginFlags & LAYOUT_DIRECTION_MASK)) {
                mMarginFlags &= ~LAYOUT_DIRECTION_MASK;
                mMarginFlags |= (layoutDirection & LAYOUT_DIRECTION_MASK);
                if (isMarginRelative()) {
                    mMarginFlags |= NEED_RESOLUTION_MASK;
                } else {
                    mMarginFlags &= ~NEED_RESOLUTION_MASK;
                }
            }
        }

        /**
         * Retuns the layout direction. Can be either {@link View#LAYOUT_DIRECTION_LTR} or
         * {@link View#LAYOUT_DIRECTION_RTL}.
         *
         * @return the layout direction.
         */
        public int getLayoutDirection() {
            return (mMarginFlags & LAYOUT_DIRECTION_MASK);
        }

        /**
         * This will be called by {@link android.view.View#requestLayout()}. Left and Right margins
         * may be overridden depending on layout direction.
         */
        @Override
        public void resolveLayoutDirection(int layoutDirection) {
            setLayoutDirection(layoutDirection);

            // No relative margin or pre JB-MR1 case or no need to resolve, just dont do anything
            // Will use the left and right margins if no relative margin is defined.
            if (!isMarginRelative() ||
                    (mMarginFlags & NEED_RESOLUTION_MASK) != NEED_RESOLUTION_MASK) return;

            // Proceed with resolution
            doResolveMargins();
        }

        private void doResolveMargins() {
            if ((mMarginFlags & RTL_COMPATIBILITY_MODE_MASK) == RTL_COMPATIBILITY_MODE_MASK) {
                // if left or right margins are not defined and if we have some start or end margin
                // defined then use those start and end margins.
                if ((mMarginFlags & LEFT_MARGIN_UNDEFINED_MASK) == LEFT_MARGIN_UNDEFINED_MASK
                        && startMargin > DEFAULT_MARGIN_RELATIVE) {
                    leftMargin = startMargin;
                }
                if ((mMarginFlags & RIGHT_MARGIN_UNDEFINED_MASK) == RIGHT_MARGIN_UNDEFINED_MASK
                        && endMargin > DEFAULT_MARGIN_RELATIVE) {
                    rightMargin = endMargin;
                }
            } else {
                // We have some relative margins (either the start one or the end one or both). So use
                // them and override what has been defined for left and right margins. If either start
                // or end margin is not defined, just set it to default "0".
                switch(mMarginFlags & LAYOUT_DIRECTION_MASK) {
                    case View.LAYOUT_DIRECTION_RTL:
                        leftMargin = (endMargin > DEFAULT_MARGIN_RELATIVE) ?
                                endMargin : DEFAULT_MARGIN_RESOLVED;
                        rightMargin = (startMargin > DEFAULT_MARGIN_RELATIVE) ?
                                startMargin : DEFAULT_MARGIN_RESOLVED;
                        break;
                    case View.LAYOUT_DIRECTION_LTR:
                    default:
                        leftMargin = (startMargin > DEFAULT_MARGIN_RELATIVE) ?
                                startMargin : DEFAULT_MARGIN_RESOLVED;
                        rightMargin = (endMargin > DEFAULT_MARGIN_RELATIVE) ?
                                endMargin : DEFAULT_MARGIN_RESOLVED;
                        break;
                }
            }
            mMarginFlags &= ~NEED_RESOLUTION_MASK;
        }

        /**
         * @hide
         */
        public boolean isLayoutRtl() {
            return ((mMarginFlags & LAYOUT_DIRECTION_MASK) == View.LAYOUT_DIRECTION_RTL);
        }

    }

    private View[] mChildren = new View[12];
    private int mChildrenCount;
    private static final int FLAG_CLIP_CHILDREN = 1, FLAG_CLIP_TO_PADDING = 2, FLAG_PADDING_NOT_NULL = 0x20, FLAG_ANIMATION_CACHE = 0x40, FLAG_ALWAYS_DRAWN_WITH_CACHE = 0x4000;
    /* What a group is set to, where Android's keep it: the platform's own groups and old apps' read and write it. */
    protected int mGroupFlags = FLAG_CLIP_CHILDREN | FLAG_CLIP_TO_PADDING | FLAG_ANIMATION_CACHE | FLAG_ALWAYS_DRAWN_WITH_CACHE;
    private boolean groupFlag(int flag) { return (mGroupFlags & flag) != 0; }
    private void groupFlag(int flag, boolean on) { if (on) mGroupFlags |= flag; else mGroupFlags &= ~flag; }
    @Override void meglerPaddingSet() { groupFlag(FLAG_PADDING_NOT_NULL, (mPaddingLeft | mPaddingTop | mPaddingRight | mPaddingBottom) != 0); }
    private boolean mAddStatesFromChildren, mMotionSplit = true;
    private int mDescendantFocusability = FOCUS_BEFORE_DESCENDANTS;
    private View mFocused;
    /* The child the focus goes to first (or that has it in it): setFocusedByDefault. And the one that had it last in this group for
       the keyboard, or on the way to it: Ctrl+Tab comes back there. */
    private View mDefaultFocus;
    View mFocusedInCluster;
    private boolean mTouchscreenBlocksFocus;
    private OnHierarchyChangeListener mOnHierarchy;
    private LayoutAnimationController mLayoutAnimation;
    private android.animation.LayoutTransition mTransition;
    /** Touch targets: the child each pointer went to. */
    private final View[] mTouchTarget = new View[16];
    private int mTouchTargetBits;   /* bit i: pointer id i has a target, or is this group's own */
    private long mTouchOrder;
    private final long[] mTouchAt = new long[16];
    /** Android's: a child that has the touch, and which pointers of it. */
    private static final class TouchTarget {
        public static final int ALL_POINTER_IDS = -1;
        public View child;
        public int pointerIdBits;
        public TouchTarget next;
    }
    /** Android's list of them, the last to come first, made of the targets above as they change: what takes a gesture over from a list or a pager asks by this hidden field whether a child has it. */
    private TouchTarget mFirstTouchTarget;
    private void linkTargets() {
        TouchTarget head = null;
        next:
        for (int i = 0; i < 16; i++) {
            final View c = mTouchTarget[i];
            if (c == null) continue;
            for (int k = 0; k < i; k++) if (mTouchTarget[k] == c) continue next;
            final TouchTarget t = new TouchTarget();
            t.child = c;
            t.pointerIdBits = bitsOf(c);
            t.next = head;
            head = t;
        }
        mFirstTouchTarget = head;
    }
    private boolean mInterceptedAll;

    public ViewGroup(Context c) { super(c); init(); }
    public ViewGroup(Context c, AttributeSet a) { this(c, a, 0); }
    public ViewGroup(Context c, AttributeSet a, int defStyleAttr) { this(c, a, defStyleAttr, 0); }
    public ViewGroup(Context c, AttributeSet a, int defStyleAttr, int defStyleRes) {
        super(c, a, defStyleAttr, defStyleRes);
        init();
        meglerPaddingSet();
        if (a == null && defStyleAttr == 0 && defStyleRes == 0) return;
        /* (By the setters, as Android's: a class of an app's may have its own, View.readViewAttributes. RecyclerView has a setClipToPadding, Compose's view a setTransitionGroup.) */
        final TypedArray t = c.obtainStyledAttributes(a, com.android.internal.R.styleable.ViewGroup, defStyleAttr, defStyleRes);
        for (int i = 0, n = t.getIndexCount(); i < n; i++) {
            final int at = t.getIndex(i);
            switch (at) {
            case com.android.internal.R.styleable.ViewGroup_clipChildren: setClipChildren(t.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.ViewGroup_clipToPadding: setClipToPadding(t.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.ViewGroup_animationCache: setAnimationCacheEnabled(t.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.ViewGroup_persistentDrawingCache: setPersistentDrawingCache(t.getInt(at, PERSISTENT_SCROLLING_CACHE)); break;
            case com.android.internal.R.styleable.ViewGroup_addStatesFromChildren: setAddStatesFromChildren(t.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.ViewGroup_alwaysDrawnWithCache: setAlwaysDrawnWithCacheEnabled(t.getBoolean(at, true)); break;
            case com.android.internal.R.styleable.ViewGroup_layoutAnimation: { final int animates = t.getResourceId(at, -1); if (animates > 0) setLayoutAnimation(android.view.animation.AnimationUtils.loadLayoutAnimation(getContext(), animates)); break; }
            case com.android.internal.R.styleable.ViewGroup_descendantFocusability: { final int d = t.getInt(at, 0); setDescendantFocusability(d == 1 ? FOCUS_AFTER_DESCENDANTS : d == 2 ? FOCUS_BLOCK_DESCENDANTS : FOCUS_BEFORE_DESCENDANTS); break; }
            case com.android.internal.R.styleable.ViewGroup_splitMotionEvents: setMotionEventSplittingEnabled(t.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.ViewGroup_animateLayoutChanges: if (t.getBoolean(at, false)) setLayoutTransition(new android.animation.LayoutTransition()); break;
            case com.android.internal.R.styleable.ViewGroup_layoutMode: setLayoutMode(t.getInt(at, -1)); break;
            case com.android.internal.R.styleable.ViewGroup_transitionGroup: setTransitionGroup(t.getBoolean(at, false)); break;
            case com.android.internal.R.styleable.ViewGroup_touchscreenBlocksFocus: setTouchscreenBlocksFocus(t.getBoolean(at, false)); break;
            }
        }
        t.recycle();
    }
    /** Megler: this group's class has an onDescendantInvalidated of its own, which its descendants' invalidations call
     *  (View.meglerTellParents); and whether any group made so far has one. */
    boolean mMeglerToldOfDescendants;
    static boolean sMeglerAnyToldOfDescendants;
    /* (Android's ViewGroup sets the flag itself: setWillNotDraw is a subclass's to override, and its fields are not there yet.) */
    private void init() {
        meglerWillNotDraw(true);
        if (View.ownsDescendantInvalidated(getClass())) mMeglerToldOfDescendants = sMeglerAnyToldOfDescendants = true;
    }

    // ---- children
    public int getChildCount() { return mChildrenCount; }
    public View getChildAt(int i) { return i < 0 || i >= mChildrenCount ? null : mChildren[i]; }
    public int indexOfChild(View v) { for (int i = 0; i < mChildrenCount; i++) if (mChildren[i] == v) return i; return -1; }
    public void addView(View v) { addView(v, -1); }
    public void addView(View v, int index) {
        if (v == null) throw new IllegalArgumentException("Cannot add a null child view to a ViewGroup");
        LayoutParams p = v.getLayoutParams();
        if (p == null) { p = generateDefaultLayoutParams(); if (p == null) throw new IllegalArgumentException("generateDefaultLayoutParams() cannot return null"); }
        addView(v, index, p);
    }
    public void addView(View v, int w, int h) { LayoutParams p = generateDefaultLayoutParams(); p.width = w; p.height = h; addView(v, -1, p); }
    public void addView(View v, LayoutParams p) { addView(v, -1, p); }
    public void addView(View v, int index, LayoutParams p) {
        requestLayout();
        invalidate(true); // (not the overridable invalidate(): see View.invalidate(boolean))
        addViewInner(v, index, p, false);
    }
    protected boolean addViewInLayout(View v, int index, LayoutParams p) { return addViewInLayout(v, index, p, false); }
    protected boolean addViewInLayout(View v, int index, LayoutParams p, boolean preventRequestLayout) { addViewInner(v, index, p, preventRequestLayout); return true; }
    private void addViewInner(View child, int index, LayoutParams p, boolean preventRequestLayout) {
        /* (One still on its way out of here is out now: it may be this very child.) */
        if (mTransition != null) mTransition.cancel(android.animation.LayoutTransition.DISAPPEARING);
        if (child.mParent != null) throw new IllegalStateException("The specified child already has a parent. You must call removeView() on the child's parent first.");
        if (child.mMeglerLeaves != null) child.mMeglerLeaves.meglerLetGo(child);
        if (mTransition != null) mTransition.addChild(this, child);
        if (!checkLayoutParams(p)) p = generateLayoutParams(p);
        /* Android's: the child's own setLayoutParams, which a view may override (and which asks for its layout) */
        if (preventRequestLayout) child.mLayoutParams = p;
        else child.setLayoutParams(p);
        if (index < 0 || index > mChildrenCount) index = mChildrenCount;
        if (mChildrenCount == mChildren.length) mChildren = java.util.Arrays.copyOf(mChildren, mChildrenCount * 2 + 4);
        System.arraycopy(mChildren, index, mChildren, index + 1, mChildrenCount - index);
        mChildren[index] = child;
        mChildrenCount++;
        child.mParent = this;
        meglerJoined(child);
        final megler.ViewRoot root = mRoot;
        if (root != null) root.meglerFocusMoves(true);      /* (a child that brings the focus: the input method hears of it once it is attached) */
        try {
            if (child.hasFocus()) requestChildFocus(child, child.findFocus());
            /* (Not while this group's own onAttachedToWindow runs: dispatchAttachedToWindow attaches the child after it.) */
            if (mRoot != null && !mMeglerAttaching) {
                child.dispatchAttachedToWindow(mRoot, getVisibility());
                WindowInsets in = mRoot.insets();
                if (in != null) child.dispatchApplyWindowInsets(in);
            }
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
        if (child.isLayoutDirectionInherited()) child.resetRtlProperties();     /* (it had them of another parent, or for want of one: resolved anew as it is measured) */
        onViewAdded(child);
        if (mOnHierarchy != null) mOnHierarchy.onChildViewAdded(this, child);
        if (mMeglerDragged != null && child.getVisibility() == VISIBLE) meglerTellDrag(child);
        if (child.hasDefaultFocus()) setDefaultFocus(child);
        if (child.hasTransientState()) childHasTransientStateChanged(child, true);
    }
    public void onViewAdded(View child) {}
    public void onViewRemoved(View child) {}

    // ---- what is dragged over the group (megler.Drag), as Android's: who of its children takes it is asked at the beginning, and those alone hear of it
    private static final class Dragged {
        DragEvent begun;
        final java.util.LinkedHashSet<View> take = new java.util.LinkedHashSet<>();
        boolean own;
    }
    private Dragged mMeglerDragged;
    @Override public boolean dispatchDragEvent(DragEvent e) {
        final float x = e.mX, y = e.mY;
        boolean yes = false;
        switch (e.mAction) {
        case DragEvent.ACTION_DRAG_STARTED: {
            final Dragged d = mMeglerDragged = new Dragged();
            d.begun = DragEvent.obtain(e);
            for (View c : java.util.Arrays.copyOf(mChildren, mChildrenCount)) if (c.getVisibility() == VISIBLE) yes |= meglerTellDrag(c); else c.meglerTakesDrag(false);
            d.own = super.dispatchDragEvent(e);
            if (yes | d.own) return true;
            mMeglerDragged = null;
            d.begun.recycle();
            return false;
        }
        case DragEvent.ACTION_DRAG_ENDED: {
            final Dragged d = mMeglerDragged;
            if (d == null) return false;
            mMeglerDragged = null;
            for (View c : d.take) yes |= c.dispatchDragEvent(e);
            d.begun.recycle();
            return d.own && super.dispatchDragEvent(e) || yes;
        }
        case DragEvent.ACTION_DRAG_LOCATION: case DragEvent.ACTION_DROP: {
            final Dragged d = mMeglerDragged;
            if (d == null) return false;
            final PointF at = new PointF();
            for (int i = mChildrenCount - 1; i >= 0; i--) {
                final View c = mChildren[i];
                if (!c.meglerTakesDrag() || !isTransformedTouchPointInView(x, y, c, at)) continue;
                e.mX = at.x;
                e.mY = at.y;
                yes = c.dispatchDragEvent(e);
                e.mX = x;
                e.mY = y;
                /* (A group in which nothing takes it at that place leaves it to this one.) */
                return e.mEventHandlerWasCalled || !d.own ? yes : super.dispatchDragEvent(e);
            }
            return d.own && super.dispatchDragEvent(e);
        }
        default: return false;
        }
    }
    private boolean meglerTellDrag(View c) {
        final Dragged d = mMeglerDragged;
        final DragEvent e = d.begun;
        final float x = e.mX, y = e.mY;
        final float[] at = { x, y };
        transformPointToViewLocal(at, c);
        e.mX = at[0];
        e.mY = at[1];
        final boolean takes = c.dispatchDragEvent(e);
        e.mX = x;
        e.mY = y;
        e.mEventHandlerWasCalled = false;
        if (takes) d.take.add(c);
        c.meglerTakesDrag(takes);
        return takes;
    }
    protected void attachViewToParent(View child, int index, LayoutParams p) {
        if (child.mMeglerLeaves != null) child.mMeglerLeaves.meglerLetGo(child);
        child.mLayoutParams = p;
        if (index < 0) index = mChildrenCount;
        if (mChildrenCount == mChildren.length) mChildren = java.util.Arrays.copyOf(mChildren, mChildrenCount * 2 + 4);
        System.arraycopy(mChildren, index, mChildren, index + 1, mChildrenCount - index);
        mChildren[index] = child; mChildrenCount++;
        child.mParent = this;
        meglerJoined(child);
        /* a child detached from its parent stays attached to the window; one that never was joins it now, so the tree stays consistent */
        if (mRoot != null && !mMeglerAttaching && !child.isAttachedToWindow()) child.dispatchAttachedToWindow(mRoot, getVisibility());
        if (child.hasFocus()) requestChildFocus(child, child.findFocus());
        /* Android's (7 and later): this group and its visible children told whether they are shown -- a row RecyclerView puts
           back after a layout hears it is shown, whatever it missed while it was out (see the top of the file) */
        dispatchVisibilityAggregated(isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown());
    }
    @Override public void dispatchStartTemporaryDetach() { super.dispatchStartTemporaryDetach(); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchStartTemporaryDetach(); }
    @Override public void dispatchFinishTemporaryDetach() { super.dispatchFinishTemporaryDetach(); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchFinishTemporaryDetach(); }
    protected void detachViewFromParent(View child) { int i = indexOfChild(child); if (i >= 0) detachViewFromParent(i); }
    protected void detachViewFromParent(int index) { View c = mChildren[index]; removeFromArray(index); if (c != null) c.mParent = null; }
    protected void detachViewsFromParent(int start, int count) { for (int i = start + count - 1; i >= start; i--) detachViewFromParent(i); }
    protected void detachAllViewsFromParent() { for (int i = mChildrenCount - 1; i >= 0; i--) detachViewFromParent(i); }
    protected void removeDetachedView(View child, boolean animate) {
        if (mTransition != null) mTransition.removeChild(this, child);
        if (child == mFocused) child.clearFocus();
        if (child == mDefaultFocus) clearDefaultFocus(child);
        if (child == mFocusedInCluster) clearFocusedInCluster(child);
        cancelTouchTarget(child);
        meglerHoverChildRemoved(child);
        if (child.hasTransientState()) childHasTransientStateChanged(child, false);
        meglerLeave(child, animate && child.getAnimation() != null);
        onViewRemoved(child);
        if (mOnHierarchy != null) mOnHierarchy.onChildViewRemoved(this, child);
    }
    private void removeFromArray(int index) {
        System.arraycopy(mChildren, index + 1, mChildren, index, mChildrenCount - index - 1);
        mChildren[--mChildrenCount] = null;
        meglerListInvalid();
    }
    public void removeView(View v) { int i = indexOfChild(v); if (i >= 0) { removeViewInternal(i, true); requestLayout(); invalidate(true); } }
    public void removeViewInLayout(View v) { int i = indexOfChild(v); if (i >= 0) removeViewInternal(i, true); }
    public void removeViewsInLayout(int start, int count) { removeViewsInternal(start, count); }
    public void removeViewAt(int index) { removeViewInternal(index, true); requestLayout(); invalidate(true); }
    public void removeViews(int start, int count) { removeViewsInternal(start, count); requestLayout(); invalidate(true); }
    public void removeAllViews() { removeAllViewsInLayout(); requestLayout(); invalidate(true); }
    /*
     * All of them: as on Android the group has none from the first moment, whatever its children do as they go. An app lets go of its views as its activity is
     * destroyed, and one of them fails as it leaves the window (Total Commander: AndroidX's SwipeRefreshLayout, whose circle the app has just taken the background
     * of); the app catches that and goes on. The view was still a child here, left the window once more with the activity's, and the failure there was nobody's:
     * the app ended as it was closed.
     */
    public void removeAllViewsInLayout() {
        final View[] children = mChildren;
        final int count = mChildrenCount;
        if (count <= 0) return;
        final megler.ViewRoot root = mRoot;
        final View focused = mFocused;
        boolean had = false;
        mChildren = new View[children.length];
        mChildrenCount = 0;
        meglerListInvalid();
        if (root != null) root.meglerFocusMoves(true);
        try {
            for (int i = count - 1; i >= 0; i--) had |= removeViewInternal(children[i], -1, false);
            if (had) meglerFocusRemoved(focused);
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
    }
    /* (Several at once: the focus goes on from here when all of them are out, not to one that is about to go.) */
    private void removeViewsInternal(int start, int count) {
        if (start < 0 || count < 0 || start + count > mChildrenCount) throw new IndexOutOfBoundsException();
        final megler.ViewRoot root = mRoot;
        final View focused = mFocused;
        boolean had = false;
        if (root != null) root.meglerFocusMoves(true);
        try {
            for (int i = start + count - 1; i >= start; i--) had |= removeViewInternal(i, false);
            if (had) meglerFocusRemoved(focused);
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
    }
    /* A child out; whether the focus was in it (`alone`: and sent on from here). */
    private boolean removeViewInternal(int index, boolean alone) { return removeViewInternal(mChildren[index], index, alone); }
    /* (index -1: it is no more among the children.) */
    private boolean removeViewInternal(View v, int index, boolean alone) {
        if (mMeglerDragged != null) mMeglerDragged.take.remove(v);
        if (v == null) return false;
        if (mTransition != null) mTransition.removeChild(this, v);
        if (mVisibilityChanging != null) mVisibilityChanging.remove(v);     /* (hidden a moment ago, and out now) */
        final megler.ViewRoot root = mRoot;
        final boolean had = v == mFocused;
        if (root != null) root.meglerFocusMoves(true);
        try {
            if (had) v.unFocus(null);
            if (v == mFocusedInCluster) clearFocusedInCluster(v);
            cancelTouchTarget(v);
            meglerHoverChildRemoved(v);
            meglerLeave(v, v.getAnimation() != null);
            if (index >= 0) removeFromArray(index);
            if (v.hasTransientState()) childHasTransientStateChanged(v, false);
            if (!meglerTransitioning(v)) v.mParent = null;
            if (v == mDefaultFocus) clearDefaultFocus(v);
            if (had && alone) meglerFocusRemoved(v);
        } finally {
            if (root != null) root.meglerFocusMoves(false);
        }
        onViewRemoved(v);
        if (mOnHierarchy != null) mOnHierarchy.onChildViewRemoved(this, v);
        return had;
    }
    /* The focus went with a child taken out: to the window's first view that can have it, in any mode, as on Android. */
    private void meglerFocusRemoved(View child) {
        clearChildFocus(child);
        if (!rootViewRequestFocus()) notifyGlobalFocusCleared(child);
    }
    private java.util.ArrayList<View> mTransitioningViews;
    private boolean meglerTransitioning(View v) { return mTransitioningViews != null && mTransitioningViews.contains(v); }
    /*
     * A child on its way out of the group: detached from the window, unless it is drawn on, attached -- in a view transition
     * (a fragment animating out; it keeps its parent too) until endViewTransition, `animating` until its animation is at its
     * end, whichever is first (meglerFinishAnimating).
     */
    private void meglerLeave(View v, boolean animating) {
        if (!meglerTransitioning(v) && !(animating && v.isAttachedToWindow())) {
            if (v.isAttachedToWindow()) v.dispatchDetachedFromWindow();
            return;
        }
        if (mDisappearingChildren == null) mDisappearingChildren = new java.util.ArrayList();
        if (!mDisappearingChildren.contains(v)) mDisappearingChildren.add(v);
        v.mMeglerLeaves = this;
        v.meglerSubtreeShown();
    }
    /** ... and out now, if it was still drawn. */
    private boolean meglerGone(View v) {
        if (mDisappearingChildren == null || !mDisappearingChildren.remove(v)) return false;
        v.mMeglerLeaves = null;
        if (mVisibilityChanging != null && mVisibilityChanging.remove(v)) return true;      /* (hidden, and a child all the same) */
        if (v.isAttachedToWindow()) v.dispatchDetachedFromWindow();
        return true;
    }
    /*
     * As Android's finishAnimatingView, after the frame that found a child's animation at its end: one on its way out is gone;
     * the view lets go of the animation, unless it is to stay as that left it, and is told.
     */
    final void meglerFinishAnimating(View v, android.view.animation.Animation a) {
        if (meglerGone(v)) { v.clearAnimation(); invalidate(true); }
        if (!a.getFillAfter()) v.clearAnimation();
        if (v.mAnimationStarted) { v.onAnimationEnd(); v.mAnimationStarted = false; }
    }
    /*
     * A view on its way out of this group added to one (or to this one again): it hears that it left and that it is there, as
     * one with no animation does, and its animation goes on where it is now. (Android's group draws it on here as well, and
     * detaches it at the end from the window where it is another's child by then.)
     */
    private void meglerLetGo(View v) {
        android.view.animation.Animation a = v.getAnimation();
        if (!meglerGone(v)) return;
        v.meglerKeepAnimation(a);
        invalidate(true);
    }
    public void startViewTransition(View v) { if (v.mParent == this) { if (mTransitioningViews == null) mTransitioningViews = new java.util.ArrayList<>(); mTransitioningViews.add(v); } }
    public void endViewTransition(View v) {
        if (mTransitioningViews == null) return;
        mTransitioningViews.remove(v);
        if (meglerGone(v)) invalidate();
        /* (No child of this group's: gone now, or at its animation's end before.) */
        if (v.mParent == this && indexOfChild(v) < 0) v.mParent = null;
    }
    public void clearDisappearingChildren() {
        if (mDisappearingChildren == null) return;
        java.util.ArrayList<?> l = new java.util.ArrayList<>(mDisappearingChildren); mDisappearingChildren.clear();
        for (Object o : l) { View v = (View) o; v.mMeglerLeaves = null; if (mVisibilityChanging != null && mVisibilityChanging.remove(v)) continue; if (v.isAttachedToWindow()) v.dispatchDetachedFromWindow(); if (v.mParent == this) v.mParent = null; }
        invalidate();
    }
    public void setOnHierarchyChangeListener(OnHierarchyChangeListener l) { mOnHierarchy = l; }
    public void updateViewLayout(View v, LayoutParams p) { if (!checkLayoutParams(p)) throw new IllegalArgumentException("Invalid LayoutParams supplied to " + this); v.setLayoutParams(p); }
    protected void onSetLayoutParams(View child, LayoutParams p) { requestLayout(); }
    protected boolean checkLayoutParams(LayoutParams p) { return p != null; }
    public LayoutParams generateLayoutParams(AttributeSet attrs) { return new LayoutParams(getContext(), attrs); }
    protected LayoutParams generateLayoutParams(LayoutParams p) { return p; }
    protected LayoutParams generateDefaultLayoutParams() { return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT); }
    public void bringChildToFront(View child) { int i = indexOfChild(child); if (i >= 0) { removeFromArray(i); addInArray(child, mChildrenCount); requestLayout(); invalidate(); } }
    private void addInArray(View child, int index) { if (mChildrenCount == mChildren.length) mChildren = java.util.Arrays.copyOf(mChildren, mChildrenCount * 2 + 4); System.arraycopy(mChildren, index, mChildren, index + 1, mChildrenCount - index); mChildren[index] = child; mChildrenCount++; meglerListInvalid(); }
    public void setLayoutTransition(android.animation.LayoutTransition t) {
        if (mTransition != null) {
            android.animation.LayoutTransition before = mTransition;
            before.cancel();
            before.removeTransitionListener(mTransitionListener);
        }
        mTransition = t;
        if (t == null) return;
        if (mTransitionListener == null) mTransitionListener = new TransitionEnds();
        t.addTransitionListener(mTransitionListener);
    }
    /* Children hidden while the group animates that: drawn on until it is over, and children all the same. */
    private java.util.ArrayList<View> mVisibilityChanging;
    private TransitionEnds mTransitionListener;
    /** As Android's: a child on its way out is drawn until its animation is over, and a layout asked for while others moved is made then. */
    private final class TransitionEnds implements android.animation.LayoutTransition.TransitionListener {
        @Override public void startTransition(android.animation.LayoutTransition transition, ViewGroup container, View view, int type) {
            if (type == android.animation.LayoutTransition.DISAPPEARING) startViewTransition(view);
        }
        @Override public void endTransition(android.animation.LayoutTransition transition, ViewGroup container, View view, int type) {
            if (mLayoutCalledWhileSuppressed && !transition.isChangingLayout()) { requestLayout(); mLayoutCalledWhileSuppressed = false; }
            if (type == android.animation.LayoutTransition.DISAPPEARING && mTransitioningViews != null) endViewTransition(view);
        }
    }
    public android.animation.LayoutTransition getLayoutTransition() { return mTransition; }
    /* The children's animation, each its own copy in its turn (LayoutAnimationController): given to them as the group is drawn next, whoever is there then. */
    private boolean mLayoutAnimates, mLayoutAnimationRuns;
    private android.view.animation.Animation.AnimationListener mLayoutAnimationListener;
    public void setLayoutAnimation(LayoutAnimationController c) { mLayoutAnimation = c; if (c != null) mLayoutAnimates = true; }
    public LayoutAnimationController getLayoutAnimation() { return mLayoutAnimation; }
    public void scheduleLayoutAnimation() { mLayoutAnimates = true; }
    public void startLayoutAnimation() { if (mLayoutAnimation != null) { mLayoutAnimates = true; requestLayout(); } }
    private void meglerLayoutAnimates() {
        if (!mLayoutAnimates || !canAnimate()) return;
        for (int i = 0; i < mChildrenCount; i++) {
            final View v = mChildren[i];
            if (v.getVisibility() != VISIBLE) continue;
            attachLayoutAnimationParameters(v, v.getLayoutParams(), i, mChildrenCount);
            v.setAnimation(mLayoutAnimation.getAnimationForView(v));
        }
        mLayoutAnimation.start();
        mLayoutAnimates = false;
        mLayoutAnimationRuns = true;
        if (mLayoutAnimationListener != null) mLayoutAnimationListener.onAnimationStart(mLayoutAnimation.getAnimation());
    }
    /* (Once no child has one any more, whoever listens hears it after the frame.) */
    private void meglerLayoutAnimated() {
        if (!mLayoutAnimationRuns || mLayoutAnimation == null) return;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].getAnimation() != null && !mChildren[i].getAnimation().hasEnded()) return;
        mLayoutAnimationRuns = false;
        final android.view.animation.Animation a = mLayoutAnimation.getAnimation();
        if (mLayoutAnimationListener != null) post(() -> { if (mLayoutAnimationListener != null) mLayoutAnimationListener.onAnimationEnd(a); });
    }
    protected void attachLayoutAnimationParameters(View child, ViewGroup.LayoutParams params, int index, int count) {
        LayoutAnimationController.AnimationParameters p = params.layoutAnimationParameters;
        if (p == null) params.layoutAnimationParameters = p = new LayoutAnimationController.AnimationParameters();
        p.count = count;
        p.index = index;
    }
    protected boolean canAnimate() { return mLayoutAnimation != null; }
    public void setLayoutAnimationListener(android.view.animation.Animation.AnimationListener l) { mLayoutAnimationListener = l; }
    public android.view.animation.Animation.AnimationListener getLayoutAnimationListener() { return mLayoutAnimationListener; }
    /* Not laid out while a transition moves its children by hand, or while the app says so; once for all that was asked for meanwhile, then. */
    private boolean mSuppressLayout, mLayoutCalledWhileSuppressed;
    public boolean isLayoutSuppressed() { return mSuppressLayout; }
    public void suppressLayout(boolean s) {
        mSuppressLayout = s;
        if (!s && mLayoutCalledWhileSuppressed) { requestLayout(); mLayoutCalledWhileSuppressed = false; }
    }
    @Override public final void layout(int l, int t, int r, int b) {
        if (mSuppressLayout || mTransition != null && mTransition.isChangingLayout()) { mLayoutCalledWhileSuppressed = true; return; }
        if (mTransition != null) mTransition.layoutChange(this);
        super.layout(l, t, r, b);
    }
    /* (Kept and told, its parent's where it was given none; no layout here takes the optical bounds into account.) */
    private int mLayoutMode = -1;
    public void setLayoutMode(int m) { if (m == mLayoutMode) return; mLayoutMode = m; requestLayout(); }
    public int getLayoutMode() { return mLayoutMode != -1 ? mLayoutMode : getParent() instanceof ViewGroup ? ((ViewGroup) getParent()).getLayoutMode() : LAYOUT_MODE_CLIP_BOUNDS; }
    public void setPersistentDrawingCache(int c) { mPersistentDrawingCache = c & PERSISTENT_ALL_CACHES; }
    /* (Kept where Android's keeps them, and asked: no child is drawn from a picture of it here but the ones that say so themselves.) */
    public void setAlwaysDrawnWithCacheEnabled(boolean e) { groupFlag(FLAG_ALWAYS_DRAWN_WITH_CACHE, e); }
    public void setAnimationCacheEnabled(boolean e) { groupFlag(FLAG_ANIMATION_CACHE, e); }
    public void setChildrenDrawingCacheEnabled(boolean e) {
        if (e || (mPersistentDrawingCache & PERSISTENT_ALL_CACHES) != PERSISTENT_ALL_CACHES) for (int i = 0; i < mChildrenCount; i++) mChildren[i].setDrawingCacheEnabled(e);
    }
    protected void setChildrenDrawingOrderEnabled(boolean e) { groupFlag(FLAG_USE_CHILD_DRAWING_ORDER, e); }
    protected boolean isChildrenDrawingOrderEnabled() { return groupFlag(FLAG_USE_CHILD_DRAWING_ORDER); }
    protected int getChildDrawingOrder(int count, int i) { return i; }
    public final int getChildDrawingOrder(int i) { return getChildDrawingOrder(mChildrenCount, i); }
    public void setMotionEventSplittingEnabled(boolean s) { mMotionSplit = s; }
    public boolean isMotionEventSplittingEnabled() { return mMotionSplit; }
    /*
     * Shut to the focus where the device has a touch screen, but for what can have it in the touch mode: an app's toolbar, which is a
     * group for the keyboard as well, and open while it has the focus (Ctrl+Tab).
     */
    public boolean getTouchscreenBlocksFocus() { return mTouchscreenBlocksFocus; }
    public void setTouchscreenBlocksFocus(boolean b) {
        mTouchscreenBlocksFocus = b;
        if (!b || !hasFocus() || isKeyboardNavigationCluster()) return;
        View v = findFocus();
        if (v == null || v.isFocusableInTouchMode()) return;
        View next = focusSearch(FOCUS_FORWARD);
        if (next != null) next.requestFocus();
    }
    /** For FocusFinder: whether it is shut so here, on this device. */
    final boolean meglerBlocksFocusHere() {
        return getTouchscreenBlocksFocus() && getContext().getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN);
    }
    boolean shouldBlockFocusForTouchscreen() {
        return meglerBlocksFocusHere() && !(isKeyboardNavigationCluster() && (hasFocus() || findKeyboardNavigationCluster() != this));
    }
    public boolean shouldDelayChildPressedState() { return true; }

    // ---- the directions, on their way down to the children that have theirs from here
    @Override public boolean resolveRtlPropertiesIfNeeded() {
        if (!super.resolveRtlPropertiesIfNeeded()) return false;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited()) mChildren[i].resolveRtlPropertiesIfNeeded();
        return true;
    }
    @Override public boolean resolveLayoutDirection() {
        if (!super.resolveLayoutDirection()) return false;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited()) mChildren[i].resolveLayoutDirection();
        return true;
    }
    @Override public boolean resolveTextDirection() {
        if (!super.resolveTextDirection()) return false;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isTextDirectionInherited()) mChildren[i].resolveTextDirection();
        return true;
    }
    @Override public boolean resolveTextAlignment() {
        if (!super.resolveTextAlignment()) return false;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isTextAlignmentInherited()) mChildren[i].resolveTextAlignment();
        return true;
    }
    @Override public void resolvePadding() {
        super.resolvePadding();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited() && !mChildren[i].isPaddingResolved()) mChildren[i].resolvePadding();
    }
    @Override protected void resolveDrawables() {
        super.resolveDrawables();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited() && !mChildren[i].areDrawablesResolved()) mChildren[i].resolveDrawables();
    }
    @Override public void resolveLayoutParams() {
        super.resolveLayoutParams();
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].resolveLayoutParams();
    }
    @Override public void resetResolvedLayoutDirection() {
        super.resetResolvedLayoutDirection();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited()) mChildren[i].resetResolvedLayoutDirection();
    }
    @Override public void resetResolvedTextDirection() {
        super.resetResolvedTextDirection();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isTextDirectionInherited()) mChildren[i].resetResolvedTextDirection();
    }
    @Override public void resetResolvedTextAlignment() {
        super.resetResolvedTextAlignment();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isTextAlignmentInherited()) mChildren[i].resetResolvedTextAlignment();
    }
    @Override public void resetResolvedPadding() {
        super.resetResolvedPadding();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited()) mChildren[i].resetResolvedPadding();
    }
    @Override protected void resetResolvedDrawables() {
        super.resetResolvedDrawables();
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].isLayoutDirectionInherited()) mChildren[i].resetResolvedDrawables();
    }

    /*
     * Whether a transition takes the group for one thing, as Android has it: where it says so, and else where it has a background, a transition name or an
     * outline of its own. androidx's fragments ask (ViewGroupCompat.isTransitionGroup) which views to fade: a page whose root had a background was taken
     * apart, its children faded one by one, and the background came at once.
     */
    private static final int FLAG_IS_TRANSITION_GROUP = 0x1000000, FLAG_IS_TRANSITION_GROUP_SET = 0x2000000;
    public void setTransitionGroup(boolean g) { groupFlag(FLAG_IS_TRANSITION_GROUP_SET, true); groupFlag(FLAG_IS_TRANSITION_GROUP, g); }
    public boolean isTransitionGroup() {
        if (groupFlag(FLAG_IS_TRANSITION_GROUP_SET)) return groupFlag(FLAG_IS_TRANSITION_GROUP);
        final ViewOutlineProvider o = getOutlineProvider();
        return getBackground() != null || getTransitionName() != null || o != null && o != ViewOutlineProvider.BACKGROUND;
    }
    /* What a group makes of a child as it draws it, its place and strength changed (Gallery, and the coverflows made of it). */
    private android.view.animation.Transformation mStaticTransformation;
    protected void setStaticTransformationsEnabled(boolean e) { groupFlag(FLAG_SUPPORT_STATIC_TRANSFORMATIONS, e); }
    protected boolean getChildStaticTransformation(View child, android.view.animation.Transformation t) { return false; }
    android.view.animation.Transformation meglerStaticTransformation(View child) {
        if (!groupFlag(FLAG_SUPPORT_STATIC_TRANSFORMATIONS)) return null;
        if (mStaticTransformation == null) mStaticTransformation = new android.view.animation.Transformation();
        mStaticTransformation.clear();
        return getChildStaticTransformation(child, mStaticTransformation) ? mStaticTransformation : null;
    }

    /*
     * Android's FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW: set while this group's own onAttachedToWindow (and its listeners)
     * run. A child added then is attached by the loop that follows, once, and not by addViewInner as well (see the top of
     * the file).
     */
    private boolean mMeglerAttaching;
    @Override void dispatchAttachedToWindow(megler.ViewRoot root, int visibility) {
        mMeglerAttaching = true;
        try {
            super.dispatchAttachedToWindow(root, visibility);
        } finally {
            mMeglerAttaching = false;
        }
        // (The children as they are now, those its onAttachedToWindow added among them; one a child's attaching took out of
        // this group meanwhile is not this group's to attach.)
        View[] children = java.util.Arrays.copyOf(mChildren, mChildrenCount);
        for (View c : children) if (c.mParent == this) c.dispatchAttachedToWindow(root, Math.max(visibility, c.getVisibility()));
    }
    @Override protected void destroyHardwareResources() {
        super.destroyHardwareResources();
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].destroyHardwareResources();
    }
    /* Android's: the visible children told too (those not visible know already they are not shown). */
    @Override boolean dispatchVisibilityAggregated(boolean isVisible) {
        isVisible = super.dispatchVisibilityAggregated(isVisible);
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].getVisibility() == VISIBLE) mChildren[i].dispatchVisibilityAggregated(isVisible);
        return isVisible;
    }
    @Override void dispatchDetachedFromWindow() {
        if (!isAttachedToWindow()) return;
        meglerCancelTouchTargets();
        meglerExitHoverTargets();
        // (Each child once, as the group has them now: one whose onDetachedFromWindow takes a sibling out of the group left the
        // child after that sibling attached, its index taken, when they were counted as they went.)
        View[] children = java.util.Arrays.copyOf(mChildren, mChildrenCount);
        for (View c : children) if (c.mParent == this) c.dispatchDetachedFromWindow();
        clearDisappearingChildren();
        super.dispatchDetachedFromWindow();
    }
    @Override public void dispatchWindowFocusChanged(boolean f) { super.dispatchWindowFocusChanged(f); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowFocusChanged(f); }
    @Override public void dispatchWindowVisibilityChanged(int v) { super.dispatchWindowVisibilityChanged(v); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowVisibilityChanged(v); }
    @Override public void dispatchVisibilityChanged(View changed, int v) { super.dispatchVisibilityChanged(changed, v); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchVisibilityChanged(changed, v); }
    @Override public void dispatchConfigurationChanged(android.content.res.Configuration c) { super.dispatchConfigurationChanged(c); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchConfigurationChanged(c); }
    @Override public void dispatchSystemUiVisibilityChanged(int v) { super.dispatchSystemUiVisibilityChanged(v); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchSystemUiVisibilityChanged(v); }
    @Override public WindowInsets dispatchApplyWindowInsets(WindowInsets in) {
        WindowInsets r = super.dispatchApplyWindowInsets(in);
        if (r.isConsumed()) return r;
        if (megler.Manifest.targetSdk >= 30) {
            for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchApplyWindowInsets(r);
            return r;
        }
        for (int i = 0; i < mChildrenCount; i++) { r = mChildren[i].dispatchApplyWindowInsets(r); if (r.isConsumed()) break; }
        return r;
    }
    /*
     * Inset animations (the keyboard's, megler.ViewRoot) go down the tree as on Android: this view's callback first, then the
     * children, unless that callback's dispatch mode is DISPATCH_MODE_STOP. (The original's were stubs that stopped at once.)
     */
    private boolean insetsAnimationStops() {
        WindowInsetsAnimation.Callback cb = meglerInsetsAnimationCallback();
        return cb != null && cb.getDispatchMode() == WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP;
    }
    @Override public boolean hasWindowInsetsAnimationCallback() {
        if (super.hasWindowInsetsAnimationCallback()) return true;
        if (insetsAnimationStops()) return false;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].hasWindowInsetsAnimationCallback()) return true;
        return false;
    }
    @Override public void dispatchWindowInsetsAnimationPrepare(WindowInsetsAnimation animation) {
        super.dispatchWindowInsetsAnimationPrepare(animation);
        if (insetsAnimationStops()) return;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationPrepare(animation);
    }
    @Override public WindowInsetsAnimation.Bounds dispatchWindowInsetsAnimationStart(WindowInsetsAnimation animation, WindowInsetsAnimation.Bounds bounds) {
        bounds = super.dispatchWindowInsetsAnimationStart(animation, bounds);
        if (insetsAnimationStops()) return bounds;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationStart(animation, bounds);
        return bounds;
    }
    @Override public WindowInsets dispatchWindowInsetsAnimationProgress(WindowInsets insets, java.util.List<WindowInsetsAnimation> running) {
        insets = super.dispatchWindowInsetsAnimationProgress(insets, running);
        if (insetsAnimationStops()) return insets;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationProgress(insets, running);
        return insets;
    }
    @Override public void dispatchWindowInsetsAnimationEnd(WindowInsetsAnimation animation) {
        super.dispatchWindowInsetsAnimationEnd(animation);
        if (insetsAnimationStops()) return;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationEnd(animation);
    }
    protected void onChildVisibilityChanged(View child, int old, int now) {
        if (now == VISIBLE && mMeglerDragged != null && !mMeglerDragged.take.contains(child)) meglerTellDrag(child);
        if (mTransition == null) return;
        if (now == VISIBLE) { mTransition.showChild(this, child, old); return; }
        mTransition.hideChild(this, child, now);
        if (!meglerTransitioning(child)) return;
        if (mVisibilityChanging == null) mVisibilityChanging = new java.util.ArrayList<>();
        if (!mVisibilityChanging.contains(child)) mVisibilityChanging.add(child);
        meglerLeave(child, false);
    }
    /** Its children so much further down, as a list scrolls. */
    public void offsetChildrenTopAndBottom(int offset) { for (int i = 0, n = getChildCount(); i < n; i++) getChildAt(i).offsetTopAndBottom(offset); }
    /* (To what is in it and cannot be pressed itself, or has the group's state for its own: a row's ripple begins at the finger.) */
    @Override public void dispatchDrawableHotspotChanged(float x, float y) {
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if ((c.isClickable() || c.isLongClickable()) && !c.isDuplicateParentStateEnabled()) continue;
            float[] at = { x, y };
            transformPointToViewLocal(at, c);
            c.drawableHotspotChanged(at[0], at[1]);
        }
    }
    @Override protected void dispatchCancelPendingInputEvents() {
        super.dispatchCancelPendingInputEvents();
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchCancelPendingInputEvents();
    }
    @Override protected void dispatchSetPressed(boolean p) { for (int i = 0; i < mChildrenCount; i++) { View c = mChildren[i]; if (!p || (!c.isClickable() && !c.isLongClickable())) c.setPressed(p); } }
    @Override public void dispatchSetSelected(boolean s) { for (int i = 0; i < mChildrenCount; i++) mChildren[i].setSelected(s); }
    @Override public void dispatchSetActivated(boolean a) { for (int i = 0; i < mChildrenCount; i++) mChildren[i].setActivated(a); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (!mMeglerAttaching) for (int i = 0; i < mChildrenCount; i++) mChildren[i].jumpDrawablesToCurrentState(); }
    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        for (int i = 0; i < mChildrenCount; i++) { View c = mChildren[i]; if (c.isDuplicateParentStateEnabled()) c.refreshDrawableState(); }
    }
    @Override protected int[] onCreateDrawableState(int extra) {
        if (!mAddStatesFromChildren) return super.onCreateDrawableState(extra);
        int need = 0;
        for (int i = 0; i < mChildrenCount; i++) need += mChildren[i].getDrawableState().length;
        int[] s = super.onCreateDrawableState(extra + need);
        for (int i = 0; i < mChildrenCount; i++) mergeDrawableStates(s, mChildren[i].getDrawableState());
        return s;
    }
    public void childDrawableStateChanged(View child) { if (mAddStatesFromChildren) refreshDrawableState(); }
    public void setAddStatesFromChildren(boolean a) { mAddStatesFromChildren = a; refreshDrawableState(); }
    public boolean addStatesFromChildren() { return mAddStatesFromChildren; }

    @Override protected <T extends View> T findViewTraversal(int id) {
        T me = super.findViewTraversal(id);
        if (me != null) return me;
        for (int i = 0; i < mChildrenCount; i++) { T v = mChildren[i].findViewTraversal(id); if (v != null) return v; }
        return null;
    }
    @Override protected <T extends View> T findViewWithTagTraversal(Object tag) {
        T me = super.findViewWithTagTraversal(tag);
        if (me != null) return me;
        for (int i = 0; i < mChildrenCount; i++) { T v = mChildren[i].findViewWithTagTraversal(tag); if (v != null) return v; }
        return null;
    }
    @Override public void findViewsWithText(ArrayList<View> out, CharSequence t, int flags) { super.findViewsWithText(out, t, flags); for (int i = 0; i < mChildrenCount; i++) mChildren[i].findViewsWithText(out, t, flags); }
    @Override public void addTouchables(ArrayList<View> views) { super.addTouchables(views); for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].getVisibility() == VISIBLE) mChildren[i].addTouchables(views); }

    // ---- measuring helpers
    protected void measureChildren(int ws, int hs) { for (int i = 0; i < mChildrenCount; i++) { View c = mChildren[i]; if (c.getVisibility() != GONE) measureChild(c, ws, hs); } }
    protected void measureChild(View c, int ws, int hs) {
        LayoutParams p = c.getLayoutParams();
        c.measure(getChildMeasureSpec(ws, mPaddingLeft + mPaddingRight, p.width), getChildMeasureSpec(hs, mPaddingTop + mPaddingBottom, p.height));
    }
    protected void measureChildWithMargins(View c, int ws, int wUsed, int hs, int hUsed) {
        MarginLayoutParams p = (MarginLayoutParams) c.getLayoutParams();
        c.measure(getChildMeasureSpec(ws, mPaddingLeft + mPaddingRight + p.leftMargin + p.rightMargin + wUsed, p.width),
                  getChildMeasureSpec(hs, mPaddingTop + mPaddingBottom + p.topMargin + p.bottomMargin + hUsed, p.height));
    }
    public static int getChildMeasureSpec(int spec, int padding, int childDimension) {
        int mode = MeasureSpec.getMode(spec), size = Math.max(0, MeasureSpec.getSize(spec) - padding), rs = 0, rm = 0;
        switch (mode) {
        case MeasureSpec.EXACTLY:
            if (childDimension >= 0) { rs = childDimension; rm = MeasureSpec.EXACTLY; }
            else if (childDimension == LayoutParams.MATCH_PARENT) { rs = size; rm = MeasureSpec.EXACTLY; }
            else if (childDimension == LayoutParams.WRAP_CONTENT) { rs = size; rm = MeasureSpec.AT_MOST; }
            break;
        case MeasureSpec.AT_MOST:
            if (childDimension >= 0) { rs = childDimension; rm = MeasureSpec.EXACTLY; }
            else if (childDimension == LayoutParams.MATCH_PARENT) { rs = size; rm = MeasureSpec.AT_MOST; }
            else if (childDimension == LayoutParams.WRAP_CONTENT) { rs = size; rm = MeasureSpec.AT_MOST; }
            break;
        default:
            if (childDimension >= 0) { rs = childDimension; rm = MeasureSpec.EXACTLY; }
            else { rs = View.sUseZeroUnspecifiedMeasureSpec ? 0 : size; rm = MeasureSpec.UNSPECIFIED; }
        }
        return MeasureSpec.makeMeasureSpec(rs, rm);
    }
    @Override protected abstract void onLayout(boolean changed, int l, int t, int r, int b);
    @Override public void requestLayout() { super.requestLayout(); }
    public void requestTransparentRegion(View child) { if (child != null && mParent != null) mParent.requestTransparentRegion(this); }
    public void invalidateChild(View child, Rect r) { invalidate(true); }
    public ViewParent invalidateChildInParent(int[] loc, Rect r) { invalidate(true); return null; }
    public void recomputeViewAttributes(View child) {}
    /** Android's: a rectangle of a child's, in the child's coordinates, put into the window's and cut to what each view on the way shows. */
    public boolean getChildVisibleRect(View child, Rect r, Point offset) { return getChildVisibleRect(child, r, offset, false); }
    public boolean getChildVisibleRect(View child, Rect r, Point offset, boolean forceParentCheck) {
        RectF f = new RectF(r);
        int dx = child.mLeft - mScrollX, dy = child.mTop - mScrollY;
        if (!child.hasIdentityMatrix()) {
            child.getMatrix().mapRect(f);
            if (offset != null) {
                float[] at = { offset.x, offset.y };
                child.getMatrix().mapPoints(at);
                offset.set(Math.round(at[0]), Math.round(at[1]));
            }
        }
        f.offset(dx, dy);
        if (offset != null) offset.offset(dx, dy);
        boolean seen = true;
        if (mParent == null || mParent.getClipChildren()) seen = f.intersect(0, 0, getWidth(), getHeight());
        if ((forceParentCheck || seen) && (mGroupFlags & CLIP_TO_PADDING_MASK) == CLIP_TO_PADDING_MASK) seen = f.intersect(mPaddingLeft, mPaddingTop, getWidth() - mPaddingRight, getHeight() - mPaddingBottom);
        Rect clip = getClipBounds();
        if ((forceParentCheck || seen) && clip != null) seen = f.intersect(clip.left, clip.top, clip.right, clip.bottom);
        r.set((int) Math.floor(f.left), (int) Math.floor(f.top), (int) Math.ceil(f.right), (int) Math.ceil(f.bottom));
        if ((forceParentCheck || seen) && mParent != null) return mParent.getChildVisibleRect(this, r, offset, forceParentCheck);
        if ((forceParentCheck || seen) && mRoot != null) seen = r.intersect(0, 0, mRoot.width(), mRoot.height());
        return seen;
    }
    public void focusableViewAvailable(View v) {
        ViewParent p = getParent();
        if (p == null || getDescendantFocusability() == FOCUS_BLOCK_DESCENDANTS || getVisibility() != VISIBLE) return;
        if (!isFocusableInTouchMode() && shouldBlockFocusForTouchscreen()) return;
        // (One that has the focus itself, before what is in it, keeps it.)
        if (isFocused() && getDescendantFocusability() != FOCUS_AFTER_DESCENDANTS) return;
        p.focusableViewAvailable(v);
    }
    /* A context menu asked for by something in the group: on to what the group is in, up to the window. Older apps' groups override the one without
       a place, so that is asked first, and says no if nobody did (Android's FLAG_SHOW_CONTEXT_MENU_WITH_COORDS). */
    private boolean mMenuHasPlace;
    public boolean isShowingContextMenuWithCoords() { return mMenuHasPlace; }
    public boolean showContextMenuForChild(View original) { return !mMenuHasPlace && getParent() != null && getParent().showContextMenuForChild(original); }
    public boolean showContextMenuForChild(View original, float x, float y) {
        mMenuHasPlace = true;
        try { if (showContextMenuForChild(original)) return true; } finally { mMenuHasPlace = false; }
        return getParent() != null && getParent().showContextMenuForChild(original, x, y);
    }
    /*
     * As Android's: a view group passes an action mode of a view in it up to the window's decor. The one without a type is what
     * older apps' groups override (to take a selection's mode over), so a primary mode asked for with its type goes through it
     * too: sPass tells that nobody overrode it.
     */
    private static final ActionMode sPass = new ActionMode() {
        @Override public void setTitle(CharSequence t) {} @Override public void setTitle(int r) {} @Override public void setSubtitle(CharSequence s) {} @Override public void setSubtitle(int r) {}
        @Override public void setCustomView(View v) {} @Override public void invalidate() {} @Override public void finish() {} @Override public Menu getMenu() { return null; }
        @Override public CharSequence getTitle() { return null; } @Override public CharSequence getSubtitle() { return null; } @Override public View getCustomView() { return null; }
        @Override public MenuInflater getMenuInflater() { return null; }
    };
    private boolean mModeTyped, mModeUntyped;
    public ActionMode startActionModeForChild(View original, ActionMode.Callback cb) {
        if (mModeTyped) return sPass;
        boolean was = mModeUntyped;
        mModeUntyped = true;
        try { return startActionModeForChild(original, cb, ActionMode.TYPE_PRIMARY); } finally { mModeUntyped = was; }
    }
    public ActionMode startActionModeForChild(View original, ActionMode.Callback cb, int type) {
        if (!mModeUntyped && type == ActionMode.TYPE_PRIMARY) {
            ActionMode mode;
            mModeTyped = true;
            try { mode = startActionModeForChild(original, cb); } finally { mModeTyped = false; }
            if (mode != sPass) return mode;
        }
        ViewParent parent = getParent();
        if (parent == null) return null;
        try { return parent.startActionModeForChild(original, cb, type); }
        catch (AbstractMethodError old) { return parent.startActionModeForChild(original, cb); }
    }
    public void requestDisallowInterceptTouchEvent(boolean d) { groupFlag(FLAG_DISALLOW_INTERCEPT, d); if (mParent != null) mParent.requestDisallowInterceptTouchEvent(d); }
    public boolean requestChildRectangleOnScreen(View child, Rect r, boolean immediate) { return false; }
    public boolean requestSendAccessibilityEvent(View child, android.view.accessibility.AccessibilityEvent e) { return false; }
    public void childHasTransientStateChanged(View child, boolean has) {
        final boolean had = hasTransientState();
        mTransientChildren += has ? 1 : -1;
        if (mParent != null && hasTransientState() != had) mParent.childHasTransientStateChanged(this, !had);
    }
    private int mTransientChildren;
    @Override public boolean hasTransientState() { return mTransientChildren > 0 || super.hasTransientState(); }
    public ViewParent getParentForAccessibility() { return getParent(); }
    public void notifySubtreeAccessibilityStateChanged(View child, View source, int type) {}
    public boolean onStartNestedScroll(View child, View target, int axes) { return false; }
    /* What a child tells of its scrolling goes on up the tree, to the parent that takes part in this group's own. */
    private int mNestedAxes;
    public void onNestedScrollAccepted(View child, View target, int axes) { mNestedAxes = axes; }
    public void onStopNestedScroll(View target) { stopNestedScroll(); mNestedAxes = 0; }
    public void onNestedScroll(View target, int dxc, int dyc, int dxu, int dyu) { dispatchNestedScroll(dxc, dyc, dxu, dyu, null); }
    public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) { dispatchNestedPreScroll(dx, dy, consumed, null); }
    public boolean onNestedFling(View target, float vx, float vy, boolean consumed) { return dispatchNestedFling(vx, vy, consumed); }
    public boolean onNestedPreFling(View target, float vx, float vy) { return dispatchNestedPreFling(vx, vy); }
    public boolean onNestedPrePerformAccessibilityAction(View target, int action, Bundle args) { return false; }
    public int getNestedScrollAxes() { return mNestedAxes; }
    public void requestFitSystemWindows() { requestApplyInsets(); }
    public boolean onRequestSendAccessibilityEvent(View child, android.view.accessibility.AccessibilityEvent e) { final AccessibilityDelegate d = getAccessibilityDelegate(); return d != null ? d.onRequestSendAccessibilityEvent(this, child, e) : onRequestSendAccessibilityEventInternal(child, e); }
    public boolean onRequestSendAccessibilityEventInternal(View child, android.view.accessibility.AccessibilityEvent e) { return true; }
    @Override public boolean dispatchPopulateAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent e) {
        if (super.dispatchPopulateAccessibilityEventInternal(e)) return true;
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i).getVisibility() == VISIBLE && getChildAt(i).dispatchPopulateAccessibilityEvent(e)) return true;
        return false;
    }
    public CharSequence getAccessibilityClassName() { return ViewGroup.class.getName(); }
    public void setClipChildren(boolean c) { groupFlag(FLAG_CLIP_CHILDREN, c); invalidate(true); }
    /*
     * A descendant's drawing changed though it invalidated nothing: Compose's graphics layers change their properties -- an
     * alpha, a translation, a scale -- and tell the view's parent so (RenderNodeLayer.triggerRepaint). A layer drawn as a
     * RenderNode of its own (the view hardware accelerated) is drawn with its properties as they are; one Compose drew on a
     * canvas that is not (a bitmap's, or with the flag no-view-lists) has them in the view's list. The view's list is
     * recorded again either way: little for Compose, whose layers it draws by reference. The original's ViewParent did
     * nothing, and what Compose faded in, moved or scrolled stayed on the screen as it had been: Spotify's screens stayed
     * empty or drawn in part (packages 544 and 545, where only the place on the screen was drawn again).
     */
    @Override public void onDescendantInvalidated(View child, View target) {
        View v = target != null ? target : child;
        if (v == null) return;
        v.meglerInvalidateQuietly();
        // (And on up, as Android's: a parent above with one of its own -- Compose's AndroidViewHolder -- is told; View.meglerDirty.)
        View.meglerTellParents(this, v);
    }
    public boolean getClipChildren() { return groupFlag(FLAG_CLIP_CHILDREN); }
    public void setClipToPadding(boolean c) { groupFlag(FLAG_CLIP_TO_PADDING, c); invalidate(true); }
    public boolean getClipToPadding() { return groupFlag(FLAG_CLIP_TO_PADDING); }
    public int getDescendantFocusability() { return mDescendantFocusability; }
    public void setDescendantFocusability(int f) {
        if (f != FOCUS_BEFORE_DESCENDANTS && f != FOCUS_AFTER_DESCENDANTS && f != FOCUS_BLOCK_DESCENDANTS)
            throw new IllegalArgumentException("must be one of FOCUS_BEFORE_DESCENDANTS, FOCUS_AFTER_DESCENDANTS, FOCUS_BLOCK_DESCENDANTS");
        mDescendantFocusability = f;
    }

    // ---- focus
    /* A child of this group has the focus now, or one below it: this group lets go of it, and the child that had it. */
    public void requestChildFocus(View child, View focused) {
        if (getDescendantFocusability() == FOCUS_BLOCK_DESCENDANTS) return;
        super.unFocus(focused);
        if (mFocused != child) {
            if (mFocused != null) mFocused.unFocus(focused);
            mFocused = child;
        }
        ViewParent p = getParent();
        if (p != null) p.requestChildFocus(this, focused);
    }
    public void clearChildFocus(View child) {
        mFocused = null;
        ViewParent p = getParent();
        if (p != null) p.clearChildFocus(this);
    }
    public View getFocusedChild() { return mFocused; }
    @Override public boolean hasFocus() { return isFocused() || mFocused != null; }
    @Override public View findFocus() { if (isFocused()) return this; return mFocused != null ? mFocused.findFocus() : null; }
    @Override boolean hasFocusable(boolean auto, boolean explicit) {
        if (getVisibility() != VISIBLE) return false;
        if ((auto || getFocusable() != FOCUSABLE_AUTO) && isFocusable()) return true;
        return getDescendantFocusability() != FOCUS_BLOCK_DESCENDANTS && hasFocusableChild(explicit);
    }
    private boolean hasFocusableChild(boolean explicit) {
        for (int i = 0; i < mChildrenCount; i++) if (explicit ? mChildren[i].hasExplicitFocusable() : mChildren[i].hasFocusable()) return true;
        return false;
    }
    @Override void handleFocusGainInternal(int dir, Rect prev) {
        if (mFocused != null) { mFocused.unFocus(this); mFocused = null; mFocusedInCluster = null; }
        super.handleFocusGainInternal(dir, prev);
    }
    @Override void unFocus(View newFocus) {
        if (mFocused == null) { super.unFocus(newFocus); return; }
        mFocused.unFocus(newFocus);
        mFocused = null;
    }
    @Override public void clearFocus() {
        if (mFocused == null) { super.clearFocus(); return; }
        View f = mFocused;
        mFocused = null;
        f.clearFocus();
    }
    @Override public boolean requestFocus(int dir, Rect prev) {
        boolean took;
        switch (getDescendantFocusability()) {
        case FOCUS_BLOCK_DESCENDANTS: took = super.requestFocus(dir, prev); break;
        case FOCUS_BEFORE_DESCENDANTS: took = super.requestFocus(dir, prev) || onRequestFocusInDescendants(dir, prev); break;
        default: took = onRequestFocusInDescendants(dir, prev) || super.requestFocus(dir, prev); break;
        }
        if (took && !isLayoutValid()) mPrivateFlags |= PFLAG_WANTS_FOCUS;
        return took;
    }
    /** From the first child on for a way forward, right or down, from the last on for one backward, left or up. */
    protected boolean onRequestFocusInDescendants(int dir, Rect prev) {
        final int n = mChildrenCount;
        final boolean on = (dir & FOCUS_FORWARD) != 0;
        final View[] children = mChildren;
        for (int i = 0; i < n; i++) {
            View c = children[on ? i : n - 1 - i];
            if (c != null && c.getVisibility() == VISIBLE && c.requestFocus(dir, prev)) return true;
        }
        return false;
    }
    /** What in the group can have the focus, itself among it, in reading order (FocusFinder.sort). */
    @Override public void addFocusables(ArrayList<View> views, int dir, int mode) {
        final int before = views.size(), who = getDescendantFocusability();
        final boolean shut = shouldBlockFocusForTouchscreen(), self = isFocusableInTouchMode() || !shut;
        if (who == FOCUS_BLOCK_DESCENDANTS) { if (self) super.addFocusables(views, dir, mode); return; }
        if (shut) mode |= FOCUSABLES_TOUCH_MODE;
        if (who == FOCUS_BEFORE_DESCENDANTS && self) super.addFocusables(views, dir, mode);
        for (View c : meglerReadingOrder()) c.addFocusables(views, dir, mode);
        if (who == FOCUS_AFTER_DESCENDANTS && self && views.size() == before) super.addFocusables(views, dir, mode);
    }
    /* The visible children as they are read. */
    private View[] meglerReadingOrder() {
        View[] seen = new View[mChildrenCount];
        int n = 0;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].getVisibility() == VISIBLE) seen[n++] = mChildren[i];
        FocusFinder.sort(seen, 0, n, this, isLayoutRtl());
        return n == seen.length ? seen : java.util.Arrays.copyOf(seen, n);
    }
    /** The view the focus goes to from `focused`: looked for from the window's root down. */
    public View focusSearch(View focused, int dir) {
        if (isRootNamespace()) return FocusFinder.getInstance().findNextFocus(this, focused, dir);
        ViewParent p = getParent();
        return p != null ? p.focusSearch(focused, dir) : null;
    }

    // ---- the child the focus goes to first
    @Override boolean hasDefaultFocus() { return mDefaultFocus != null || super.hasDefaultFocus(); }
    void setDefaultFocus(View child) {
        if (mDefaultFocus != null && mDefaultFocus.isFocusedByDefault()) return;
        mDefaultFocus = child;
        if (mParent != null) mParent.setDefaultFocus(this);
    }
    void clearDefaultFocus(View child) {
        if (mDefaultFocus != child && mDefaultFocus != null && mDefaultFocus.isFocusedByDefault()) return;
        mDefaultFocus = null;
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if (c.isFocusedByDefault()) { mDefaultFocus = c; return; }
            if (mDefaultFocus == null && c.hasDefaultFocus()) mDefaultFocus = c;
        }
        if (mParent != null) mParent.clearDefaultFocus(this);
    }
    @Override public boolean restoreDefaultFocus() {
        if (mDefaultFocus != null && getDescendantFocusability() != FOCUS_BLOCK_DESCENDANTS && mDefaultFocus.getVisibility() == VISIBLE && mDefaultFocus.restoreDefaultFocus()) return true;
        return super.restoreDefaultFocus();
    }

    // ---- the groups for the keyboard (View.isKeyboardNavigationCluster)
    void clearFocusedInCluster(View child) { if (mFocusedInCluster == child) clearFocusedInCluster(); }
    void clearFocusedInCluster() {
        final View top = findKeyboardNavigationCluster();
        for (ViewGroup g = this; g != null; g = g.mParent) { g.mFocusedInCluster = null; if (g == top) break; }
    }
    @Override public void addKeyboardNavigationClusters(java.util.Collection views, int dir) {
        final int before = views.size();
        if (isKeyboardNavigationCluster()) {
            /* (Asked as if it were open: it opens when the focus goes there.) */
            final boolean shut = mTouchscreenBlocksFocus;
            mTouchscreenBlocksFocus = false;
            try { super.addKeyboardNavigationClusters(views, dir); } finally { mTouchscreenBlocksFocus = shut; }
        } else super.addKeyboardNavigationClusters(views, dir);
        if (views.size() != before || getDescendantFocusability() == FOCUS_BLOCK_DESCENDANTS) return;
        for (View c : meglerReadingOrder()) c.addKeyboardNavigationClusters(views, dir);
    }
    /** Back to what had the focus in the group last, else to its default child or first one that can have it. */
    @Override public boolean restoreFocusInCluster(int dir) {
        if (!isKeyboardNavigationCluster()) return meglerRestoreInCluster(dir);
        final boolean shut = mTouchscreenBlocksFocus;
        mTouchscreenBlocksFocus = false;
        try { return meglerRestoreInCluster(dir); } finally { mTouchscreenBlocksFocus = shut; }
    }
    private boolean meglerRestoreInCluster(int dir) {
        View c = mFocusedInCluster;
        if (c != null && getDescendantFocusability() != FOCUS_BLOCK_DESCENDANTS && c.getVisibility() == VISIBLE && c.restoreFocusInCluster(dir)) return true;
        return super.restoreFocusInCluster(dir);
    }
    /** To what is in no group: this one's child that had it last, else the first that can have it. */
    @Override public boolean restoreFocusNotInCluster() {
        if (mFocusedInCluster != null) return restoreFocusInCluster(FOCUS_DOWN);
        if (isKeyboardNavigationCluster() || getVisibility() != VISIBLE) return false;
        final int who = getDescendantFocusability();
        if (who == FOCUS_BLOCK_DESCENDANTS) return super.requestFocus(FOCUS_DOWN, null);
        if (who == FOCUS_BEFORE_DESCENDANTS && super.requestFocus(FOCUS_DOWN, null)) return true;
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if (!c.isKeyboardNavigationCluster() && c.restoreFocusNotInCluster()) return true;
        }
        return who == FOCUS_AFTER_DESCENDANTS && !hasFocusableChild(false) && super.requestFocus(FOCUS_DOWN, null);
    }
    @SuppressWarnings("unchecked")
    @Override protected <T extends View> T findViewByPredicateTraversal(java.util.function.Predicate<View> p, View skip) {
        if (p.test(this)) return (T) this;
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if (c == skip || c.isRootNamespace()) continue;
            View found = c.findViewByPredicate(p);
            if (found != null) return (T) found;
        }
        return null;
    }

    // ---- drawing
    @Override protected void dispatchDraw(Canvas c) {
        meglerLayoutAnimates();
        int save = c.save();
        // (Where there is a padding, as Android's: a group without one lets what its children draw outside it be seen, their shadows
        // among it, as far as its own parent does.)
        if ((mGroupFlags & CLIP_TO_PADDING_MASK) == CLIP_TO_PADDING_MASK)
            c.clipRect(mScrollX + mPaddingLeft, mScrollY + mPaddingTop, mScrollX + getWidth() - mPaddingRight, mScrollY + getHeight() - mPaddingBottom);
        int n = mChildrenCount;
        View[] kids = mChildren.clone();
        boolean order = groupFlag(FLAG_USE_CHILD_DRAWING_ORDER);
        // Children with a higher Z are drawn later, those of one height in their order; and those above 0 have shadows, as Android's
        // renderer draws them (HWUI, between enableZ and disableZ): the shadow of a child just before it, and with it those of
        // the children after it that stand less than 0.1 higher than the one before, so that no card's shadow lies on its neighbour.
        // There each child is drawn in the group's own order and the raised ones wait for the section's end (Canvas.meglerRaise),
        // which is the end of them all -- or sooner, where the app ends it: React Native's groups do after each raised child, and
        // what comes after it lies on it (a bar whose background has an elevation covered its own texts, issue #172). Those
        // below 0 come first. On a canvas without a section, a bitmap's, they are drawn by their height at once.
        final boolean sections = c.meglerShadows();
        int[] idx = new int[n];
        float[] z = null;
        boolean raised = false;
        for (int i = 0; i < n; i++) {
            int at = order ? getChildDrawingOrder(n, i) : i;
            float up = kids[at] != null ? kids[at].getZ() : 0;
            if (sections && up > 0) { raised |= up > 0.001f; up = 0; }
            if (up != 0 && z == null) z = new float[n];
            int k = i;
            if (z != null) {
                for (; k > 0 && z[k - 1] > up; k--) { z[k] = z[k - 1]; idx[k] = idx[k - 1]; }
                z[k] = up;
            }
            idx[k] = at;
        }
        final Object[] section = raised || c.meglerInZ() ? c.meglerBeginZ(raised) : null;
        for (int i = 0; i < n; i++) {
            View child = kids[idx[i]];
            if (child == null) continue;
            if (child.getVisibility() == VISIBLE || child.getAnimation() != null) drawChild(c, child, getDrawingTime());
        }
        meglerLayoutAnimated();
        if (mDisappearingChildren != null && !mDisappearingChildren.isEmpty()) {
            /* (From the last to the first, as Android's: they go as their animations end.) */
            Object[] leaving = mDisappearingChildren.toArray();
            for (int i = leaving.length - 1; i >= 0; i--) {
                View v = (View) leaving[i];
                if (v.mMeglerLeaves != this) continue;                     // (gone meanwhile, by a listener)
                if (v.getAnimation() == null && !meglerTransitioning(v)) { // (its animation cleared: nothing would end it)
                    meglerGone(v);
                    continue;
                }
                drawChild(c, v, getDrawingTime());
            }
        }
        if (section != null) c.meglerEndZ(section);
        c.restoreToCount(save);
        // Developer options' Show layout bounds (megler.PhoneSettings), as Android's ViewGroup.onDebugDraw draws them
        if (megler.PhoneSettings.debugLayout()) meglerDebugDraw(c, kids, n);
    }
    private static android.graphics.Paint sDebugBounds, sDebugCorners;
    /* Each child shown: its bounds in red, and its corners marked in blue, 8 dp long (Android's DEBUG_CORNERS_COLOR). */
    private void meglerDebugDraw(Canvas c, View[] kids, int n) {
        float dp = getResources().getDisplayMetrics().density;
        if (sDebugBounds == null) {
            android.graphics.Paint b = new android.graphics.Paint(), k = new android.graphics.Paint();
            b.setStyle(android.graphics.Paint.Style.STROKE);
            b.setColor(0xFFFF0000);
            k.setStyle(android.graphics.Paint.Style.FILL);
            k.setColor(0xFF3F7FFF);
            sDebugBounds = b;
            sDebugCorners = k;
        }
        sDebugBounds.setStrokeWidth(Math.max(1f, dp));
        float len = 8 * dp, w = Math.max(1f, 2 * dp);
        for (int i = 0; i < n; i++) {
            View v = kids[i];
            if (v == null || v.getVisibility() != VISIBLE) continue;
            float l = v.getLeft(), t = v.getTop(), r = v.getRight() - 1, b = v.getBottom() - 1;
            c.drawRect(l, t, r, b, sDebugBounds);
            float cl = Math.min(len, (r - l) / 2), ct = Math.min(len, (b - t) / 2);
            c.drawRect(l, t, l + cl, t + w, sDebugCorners); c.drawRect(l, t, l + w, t + ct, sDebugCorners);
            c.drawRect(r - cl, t, r, t + w, sDebugCorners); c.drawRect(r - w, t, r, t + ct, sDebugCorners);
            c.drawRect(l, b - w, l + cl, b, sDebugCorners); c.drawRect(l, b - ct, l + w, b, sDebugCorners);
            c.drawRect(r - cl, b - w, r, b, sDebugCorners); c.drawRect(r - w, b - ct, r, b, sDebugCorners);
        }
    }
    protected boolean drawChild(Canvas c, View child, long time) { child.drawFromParent(c, this); return false; }
    public long getDrawingTime() { return android.os.SystemClock.uptimeMillis(); }
    void computeScrollTree() { computeScroll(); for (int i = 0; i < mChildrenCount; i++) if (mChildren[i] instanceof ViewGroup) ((ViewGroup) mChildren[i]).computeScrollTree(); else mChildren[i].computeScroll(); }

    // ---- touch
    public boolean onInterceptTouchEvent(MotionEvent e) { return false; }
    public boolean onInterceptHoverEvent(MotionEvent e) { return false; }
    /*
     * A mouse hovering, as Android's ViewGroup.dispatchHoverEvent has it: the children under the pointer, the top one first,
     * until one takes it -- each told ACTION_HOVER_ENTER as the pointer comes over it (made from the move), its moves, and
     * ACTION_HOVER_EXIT as it leaves it -- and the group itself, entered and left the same way, while none of them takes it.
     */
    private java.util.ArrayList<View> mMeglerHoverTargets;
    private boolean mMeglerHoveredSelf;
    private boolean meglerHoverChild(View c, MotionEvent e, int action) {
        MotionEvent t = toChild(e, c);
        t.setAction(action);
        return c.dispatchGenericMotionEvent(t);
    }
    private boolean meglerHoverSelf(MotionEvent e, int action) {
        MotionEvent t = MotionEvent.obtain(e);
        t.setAction(action);
        return super.dispatchHoverEvent(t);
    }
    private void meglerHoverChildRemoved(View v) {
        if (mMeglerHoverTargets == null || !mMeglerHoverTargets.remove(v)) return;
        if (mMeglerHoverTargets.isEmpty()) mMeglerHoverTargets = null;
        final long now = android.os.SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_EXIT, 0, 0, 0);
        e.setSource(android.view.InputDevice.SOURCE_MOUSE);
        meglerHoverChild(v, e, MotionEvent.ACTION_HOVER_EXIT);
        e.recycle();
    }
    private void meglerExitHoverTargets() {
        final java.util.ArrayList<View> was = mMeglerHoverTargets;
        final boolean self = mMeglerHoveredSelf;
        mMeglerHoverTargets = null;
        mMeglerHoveredSelf = false;
        if (was == null && !self) return;
        final long now = android.os.SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_EXIT, 0, 0, 0);
        e.setSource(android.view.InputDevice.SOURCE_MOUSE);
        if (was != null) for (View c : was) if (c != null) meglerHoverChild(c, e, MotionEvent.ACTION_HOVER_EXIT);
        if (self) meglerHoverSelf(e, MotionEvent.ACTION_HOVER_EXIT);
        e.recycle();
    }
    private void meglerCancelTouchTargets() {
        if (mFirstTouchTarget == null && mTouchTargetBits == 0) return;
        final long now = android.os.SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        cancelAllTargets(e);
        e.recycle();
    }
    @Override protected boolean dispatchHoverEvent(MotionEvent e) {
        final int action = e.getActionMasked();
        final float x = e.getX(), y = e.getY();
        java.util.ArrayList<View> was = mMeglerHoverTargets, now = new java.util.ArrayList<>();
        boolean handled = false;
        if (action != MotionEvent.ACTION_HOVER_EXIT && !onInterceptHoverEvent(e)) {
            View[] order = meglerTouchOrder();
            for (int i = order.length - 1; i >= 0 && !handled; i--) {
                View c = order[i];
                if (c == null || (c.getVisibility() != VISIBLE && c.getAnimation() == null) || !isTransformedTouchPointInView(x, y, c, null)) continue;
                now.add(c);
                if ((was != null && was.contains(c)) || action == MotionEvent.ACTION_HOVER_ENTER) {
                    handled = meglerHoverChild(c, e, action);
                } else {
                    handled = meglerHoverChild(c, e, MotionEvent.ACTION_HOVER_ENTER);
                    handled |= meglerHoverChild(c, e, action);
                }
            }
        }
        if (was != null)
            for (View c : was)
                if (!now.contains(c)) {
                    /* (The move that takes it away is told it too, as Android's, before the exit.) */
                    if (action == MotionEvent.ACTION_HOVER_MOVE) {
                        final boolean pending = e.isHoverExitPending();
                        e.setHoverExitPending(true);
                        meglerHoverChild(c, e, action);
                        e.setHoverExitPending(pending);
                    }
                    meglerHoverChild(c, e, MotionEvent.ACTION_HOVER_EXIT);
                }
        mMeglerHoverTargets = now.isEmpty() ? null : now;
        boolean self = !handled && action != MotionEvent.ACTION_HOVER_EXIT;
        if (self == mMeglerHoveredSelf) {
            if (self) handled = super.dispatchHoverEvent(e);
        } else if (mMeglerHoveredSelf) {
            if (action == MotionEvent.ACTION_HOVER_MOVE) super.dispatchHoverEvent(e);
            handled |= meglerHoverSelf(e, MotionEvent.ACTION_HOVER_EXIT);
            mMeglerHoveredSelf = false;
        } else {
            handled = action == MotionEvent.ACTION_HOVER_ENTER ? super.dispatchHoverEvent(e) : meglerHoverSelf(e, MotionEvent.ACTION_HOVER_ENTER);
            if (action == MotionEvent.ACTION_HOVER_MOVE) handled |= super.dispatchHoverEvent(e);
            mMeglerHoveredSelf = true;
        }
        return handled;
    }
    /* What the child under the pointer says of its shape, the top one first; where none says anything, what is said of this group. */
    @Override public PointerIcon onResolvePointerIcon(MotionEvent e, int index) {
        final float x = e.getX(index), y = e.getY(index);
        View[] order = meglerTouchOrder();
        for (int i = order.length - 1; i >= 0; i--) {
            View c = order[i];
            if (c == null || (c.getVisibility() != VISIBLE && c.getAnimation() == null) || !isTransformedTouchPointInView(x, y, c, null)) continue;
            MotionEvent to = toChild(e, c);
            PointerIcon p = c.onResolvePointerIcon(to, index);
            to.recycle();
            if (p != null) return p;
        }
        return super.onResolvePointerIcon(e, index);
    }
    private static final float[] sPt = new float[2];
    /** Whether (x, y) in this group's coordinates falls in the child, and the point in the child's coordinates. */
    protected boolean isTransformedTouchPointInView(float x, float y, View child, PointF outLocal) {
        float[] p = { x + mScrollX - child.mLeft, y + mScrollY - child.mTop };
        if (!child.hasIdentityMatrix()) child.inverseMatrix().mapPoints(p);
        boolean in = p[0] >= 0 && p[1] >= 0 && p[0] < child.getWidth() && p[1] < child.getHeight();
        if (outLocal != null) outLocal.set(p[0], p[1]);
        return in;
    }
    private MotionEvent toChild(MotionEvent e, View child) {
        MotionEvent c = MotionEvent.obtain(e);
        c.offsetLocation(mScrollX - child.mLeft, mScrollY - child.mTop);
        if (!child.hasIdentityMatrix()) c.transform(child.inverseMatrix());
        return c;
    }
    /* The flag trace-touch, read once. */
    private static Boolean sTraceTouch;
    private static boolean traceTouch() {
        if (sTraceTouch == null) sTraceTouch = megler.Native.flag("trace-touch");
        return sTraceTouch;
    }
    private static String touchName(View v) {
        String n = v.getClass().getName();
        int id = v.getId();
        return n.substring(n.lastIndexOf('.') + 1) + (id != NO_ID ? "#" + Integer.toHexString(id) : "") + (v.isClickable() ? " clickable" : "")
            + (v.isEnabled() ? "" : " disabled");
    }
    /*
     * The children in the order a pointer looks at them, the last first: Android's buildTouchDispatchChildList
     * (buildOrderedChildList). With a child raised -- a Z of its own, its elevation and translationZ -- they are ordered by
     * Z, children of one Z in their drawing order (getChildDrawingOrder where the group has one); with none, the drawing
     * order alone. As dispatchDraw draws them: the child drawn over the others is the one a touch reaches first.
     */
    private View[] meglerTouchOrder() {
        final int n = mChildrenCount;
        final boolean custom = isChildrenDrawingOrderEnabled();
        View[] out = new View[n];
        boolean anyZ = false;
        for (int i = 0; i < n; i++) {
            out[i] = mChildren[custom ? getChildDrawingOrder(n, i) : i];
            if (out[i] != null && out[i].getZ() != 0) anyZ = true;
        }
        // (stable, as Android's insertion: the same Z keeps the drawing order)
        if (anyZ && n > 1) java.util.Arrays.sort(out, (a, b) -> Float.compare(a == null ? 0 : a.getZ(), b == null ? 0 : b.getZ()));
        return out;
    }
    private boolean dispatchToChild(MotionEvent e, View child, boolean cancel, int idBits) {
        /*
         * As Android's: the event itself, moved to the child's place and back, where all of its pointers are the child's and the child is not turned. It was a
         * copy at each level of the tree, of every place in the batch: a hundred objects for each move of a finger over a page of some depth.
         */
        if (child != null && child.hasIdentityMatrix() && (idBits == -1 || !mMotionSplit || (e.getPointerIdBits() & ~idBits) == 0)) {
            final int action = e.getAction();
            final float dx = mScrollX - child.mLeft, dy = mScrollY - child.mTop;
            if (cancel) e.setAction(MotionEvent.ACTION_CANCEL);
            e.offsetLocation(dx, dy);
            final boolean took = child.dispatchTouchEvent(e);
            e.offsetLocation(-dx, -dy);
            if (cancel) e.setAction(action);
            return took;
        }
        MotionEvent t = idBits != -1 && mMotionSplit ? e.split(idBits) : MotionEvent.obtain(e);
        if (cancel) t.setAction(MotionEvent.ACTION_CANCEL);
        if (child == null) { boolean h = super.dispatchTouchEvent(t); return h; }
        t.offsetLocation(mScrollX - child.mLeft, mScrollY - child.mTop);
        if (!child.hasIdentityMatrix()) t.transform(child.inverseMatrix());
        return child.dispatchTouchEvent(t);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int am = e.getActionMasked();
        if (am == MotionEvent.ACTION_DOWN) { cancelAllTargets(e); groupFlag(FLAG_DISALLOW_INTERCEPT, false); mInterceptedAll = false; }
        if (mInterceptedAll) {
            boolean h = super.dispatchTouchEvent(e);
            if (am == MotionEvent.ACTION_UP || am == MotionEvent.ACTION_CANCEL) mInterceptedAll = false;
            return h;
        }
        boolean intercept = false;
        if (am == MotionEvent.ACTION_DOWN || mTouchTargetBits != 0) intercept = !groupFlag(FLAG_DISALLOW_INTERCEPT) && onInterceptTouchEvent(e);
        else intercept = true;   /* nothing below took the stream: this group handles it */
        if (intercept) {
            cancelAllTargets(e);
            mInterceptedAll = true;
            boolean h = super.dispatchTouchEvent(e);
            if (am == MotionEvent.ACTION_UP || am == MotionEvent.ACTION_CANCEL) mInterceptedAll = false;
            return h;
        }
        boolean handled = false;
        View newTarget = null;
        boolean alreadyDispatched = false;
        if (am == MotionEvent.ACTION_DOWN || (mMotionSplit && am == MotionEvent.ACTION_POINTER_DOWN)) {
            int ai = e.getActionIndex(), id = e.getPointerId(ai);
            int idBits = mMotionSplit ? 1 << id : -1;
            if (id >= 0 && id < 16 && mTouchTarget[id] != null) clearPointer(id);
            float x = e.getX(ai), y = e.getY(ai);
            // a pointer down where a child already has pointers joins that child (split touches); otherwise the topmost child under it
            View[] order = meglerTouchOrder();
            for (int i = order.length - 1; i >= 0; i--) {
                View c = order[i];
                if (c == null || (c.getVisibility() != VISIBLE && c.getAnimation() == null)) continue;
                if (!isTransformedTouchPointInView(x, y, c, null)) continue;
                if (isTargetOf(c)) {
                    if (id >= 0 && id < 16) addPointer(id, c);
                    newTarget = c;
                    break;
                }
                boolean took = dispatchToChild(e, c, false, idBits);
                if (traceTouch()) android.util.Log.d("Touch", touchName(this) + " at " + (int) x + "," + (int) y + ": " + touchName(c) + " "
                    + c.getLeft() + "," + c.getTop() + " " + c.getWidth() + "x" + c.getHeight() + (took ? " took it" : " did not"));
                if (took) {
                    if (id >= 0 && id < 16) addPointer(id, c);
                    newTarget = c;
                    alreadyDispatched = true;
                    break;
                }
            }
            if (newTarget == null && traceTouch()) android.util.Log.d("Touch", touchName(this) + " at " + (int) x + "," + (int) y + ": no child took it");
            if (newTarget == null) {
                if (am == MotionEvent.ACTION_DOWN) {
                    // nobody below: this group itself
                    handled = super.dispatchTouchEvent(e);
                    if (handled) mInterceptedAll = true;
                    return handled;
                }
                // pointer down with no child for it: give it to the child that was there first
                View tail = leastRecentlyAddedTarget();
                if (tail != null) {
                    if (id >= 0 && id < 16) addPointer(id, tail);
                    newTarget = tail;
                }
            }
        } else if (am == MotionEvent.ACTION_POINTER_DOWN) {
            // (split touches off: every pointer of the stream is the one child's that took the first down)
            View tail = leastRecentlyAddedTarget();
            if (tail != null) { int id = e.getPointerId(e.getActionIndex()); if (id >= 0 && id < 16) addPointer(id, tail); }
        }
        // moves, ups and cancels: to each child with pointers in the event; a pointer down's new target got it above already
        next:
        for (int i = 0; i < 16; i++) {
            View c = mTouchTarget[i];
            if (c == null) continue;
            for (int k = 0; k < i; k++) if (mTouchTarget[k] == c) continue next;
            if (alreadyDispatched && c == newTarget) { handled = true; continue; }
            if (am == MotionEvent.ACTION_CANCEL) {
                handled |= dispatchToChild(e, c, true, -1);
                continue;
            }
            int bits = bitsOf(c);
            if (mMotionSplit) {
                // only if one of its pointers is in this event
                boolean has = false;
                for (int p = 0; p < e.getPointerCount(); p++) if ((bits & (1 << e.getPointerId(p))) != 0) has = true;
                if (!has) continue;
            }
            handled |= dispatchToChild(e, c, false, mMotionSplit ? bits : -1);
        }
        if (am == MotionEvent.ACTION_UP || am == MotionEvent.ACTION_CANCEL) clearTargets();
        else if (am == MotionEvent.ACTION_POINTER_UP) { int id = e.getPointerId(e.getActionIndex()); if (id >= 0 && id < 16) clearPointer(id); }
        return handled;
    }
    private boolean isTargetOf(View c) { for (int i = 0; i < 16; i++) if (mTouchTarget[i] == c) return true; return false; }
    private void addPointer(int id, View c) {
        long at = 0;
        for (int i = 0; i < 16; i++) if (mTouchTarget[i] == c && mTouchAt[i] != 0) { at = mTouchAt[i]; break; }
        mTouchTarget[id] = c;
        mTouchTargetBits |= 1 << id;
        mTouchAt[id] = at != 0 ? at : ++mTouchOrder;
        linkTargets();
    }
    private void clearPointer(int id) { mTouchTarget[id] = null; mTouchTargetBits &= ~(1 << id); mTouchAt[id] = 0; linkTargets(); }
    private View leastRecentlyAddedTarget() {
        View best = null;
        long at = Long.MAX_VALUE;
        for (int i = 0; i < 16; i++) {
            View c = mTouchTarget[i];
            if (c == null) continue;
            if (best == null || mTouchAt[i] < at) { best = c; at = mTouchAt[i]; }
        }
        return best;
    }
    private int bitsOf(View c) { int b = 0; for (int i = 0; i < 16; i++) if (mTouchTarget[i] == c) b |= 1 << i; return b; }
    private void clearTargets() { java.util.Arrays.fill(mTouchTarget, null); java.util.Arrays.fill(mTouchAt, 0); mTouchOrder = 0; mTouchTargetBits = 0; mFirstTouchTarget = null; }
    private void cancelTouchTarget(View view) {
        boolean had = false;
        for (int i = 0; i < 16; i++) if (mTouchTarget[i] == view) { mTouchTarget[i] = null; mTouchAt[i] = 0; mTouchTargetBits &= ~(1 << i); had = true; }
        if (!had) return;
        linkTargets();
        final long now = android.os.SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0.0f, 0.0f, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        view.dispatchTouchEvent(event);
        event.recycle();
    }
    private void cancelAllTargets(MotionEvent e) {
        ArrayList<View> done = new ArrayList<>();
        for (int i = 0; i < 16; i++) { View c = mTouchTarget[i]; if (c != null && !done.contains(c)) { done.add(c); dispatchToChild(e, c, true, -1); } }
        clearTargets();
    }
    /* A key is the focused view's, this group's when it has the focus itself, and nobody's else; nor one's that was not laid out yet. */
    private View meglerKeyChild() { return mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS) != 0 ? mFocused : null; }
    private boolean meglerKeySelf() { return (mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS); }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (meglerKeySelf()) return super.dispatchKeyEvent(e);
        View c = meglerKeyChild();
        return c != null && c.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchKeyEventPreIme(KeyEvent e) {
        if (meglerKeySelf()) return super.dispatchKeyEventPreIme(e);
        View c = meglerKeyChild();
        return c != null && c.dispatchKeyEventPreIme(e);
    }
    @Override public boolean dispatchKeyShortcutEvent(KeyEvent e) {
        if (meglerKeySelf()) return super.dispatchKeyShortcutEvent(e);
        View c = meglerKeyChild();
        return c != null && c.dispatchKeyShortcutEvent(e);
    }
    @Override public View meglerUnhandledKey(KeyEvent e) {
        View[] order = meglerTouchOrder();
        for (int i = order.length - 1; i >= 0; i--) {
            View took = order[i] != null ? order[i].meglerUnhandledKey(e) : null;
            if (took != null) return took;
        }
        return super.meglerUnhandledKey(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        // (Hovering: through dispatchHoverEvent, below, as View's dispatchGenericMotionEvent sends it.)
        if (meglerIsHover(e)) return super.dispatchGenericMotionEvent(e);
        // An event of no pointer -- a joystick's, a game controller's sticks -- goes to the focused view, as Android's
        // dispatchGenericFocusedEvent sends it: it went to whatever lay under (0, 0).
        if (!e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            if (isFocused() || mFocused == null) return super.dispatchGenericMotionEvent(e);
            return mFocused.dispatchGenericMotionEvent(e) || super.dispatchGenericMotionEvent(e);
        }
        float x = e.getX(), y = e.getY();
        View[] order = meglerTouchOrder();
        for (int i = order.length - 1; i >= 0; i--) {
            View c = order[i];
            if (c == null || c.getVisibility() != VISIBLE || !isTransformedTouchPointInView(x, y, c, null)) continue;
            if (c.dispatchGenericMotionEvent(toChild(e, c))) return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ---- state
    @Override protected void dispatchSaveInstanceState(SparseArray<Parcelable> c) { super.dispatchSaveInstanceState(c); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchSaveInstanceState(c); }
    @Override protected void dispatchRestoreInstanceState(SparseArray<Parcelable> c) { super.dispatchRestoreInstanceState(c); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchRestoreInstanceState(c); }
    @Override protected void dispatchFreezeSelfOnly(SparseArray<Parcelable> c) { super.dispatchSaveInstanceState(c); }
    @Override protected void dispatchThawSelfOnly(SparseArray<Parcelable> c) { super.dispatchRestoreInstanceState(c); }
    /*
     * A rectangle of a descendant's, as this group has it, and the other way. Each view's coordinates are those of its content, scrolled or not, as
     * Android's: a view's own scrolling counts on the way out of it, and this group's does not. (It did here, and the descendant's did not: a
     * ScrollView that had been scrolled went to the wrong place for a field that got the focus.)
     */
    public void offsetDescendantRectToMyCoords(View d, Rect r) { offsetRect(d, r, true); }
    public void offsetRectIntoDescendantCoords(View d, Rect r) { offsetRect(d, r, false); }
    private void offsetRect(View d, Rect r, boolean toMe) {
        for (View v = d; v != this; v = v.mParent) {
            if (v == null) throw new IllegalArgumentException("parameter must be a descendant of this view");
            int dx = v.mLeft - v.mScrollX, dy = v.mTop - v.mScrollY;
            if (toMe) r.offset(dx, dy); else r.offset(-dx, -dy);
        }
    }
    public void transformMatrixToGlobalMegler(Matrix m) { transformMatrixToGlobal(m); }
    @Override public boolean dispatchUnhandledMove(View f, int dir) { return mFocused != null && mFocused.dispatchUnhandledMove(f, dir); }
    public void setTouchscreenBlocksFocusMegler(boolean b) {}
    public static int getChildMeasureSpecMegler(int s, int p, int d) { return getChildMeasureSpec(s, p, d); }
    public void dispatchStartTemporaryDetachMegler() {}
    public boolean shouldDelayChildPressedStateMegler() { return shouldDelayChildPressedState(); }
    @Override public ViewGroupOverlay getOverlay() {
        if (mOverlay == null) { mOverlay = new ViewGroupOverlay(getContext(), this); if (mRoot != null) mOverlay.meglerAttached(mRoot); }
        return (ViewGroupOverlay) mOverlay;
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    protected static final int FLAG_DISALLOW_INTERCEPT = 524288;
    public static int LAYOUT_MODE_DEFAULT;
    protected java.util.ArrayList mDisappearingChildren;
    protected android.view.ViewGroup.OnHierarchyChangeListener mOnHierarchyChangeListener;
    protected int mPersistentDrawingCache = PERSISTENT_SCROLLING_CACHE;
    public void addChildrenForAccessibility(java.util.ArrayList p0) {}
    public void addExtraDataToAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0, java.lang.String p1, android.os.Bundle p2) {}
    public void addTransientView(android.view.View p0, int p1) {}
    public java.util.ArrayList buildTouchDispatchChildList() { return new java.util.ArrayList(); }
    @SuppressWarnings("unchecked") public void captureTransitioningViews(java.util.List to) {
        if (getVisibility() != VISIBLE) return;
        if (isTransitionGroup()) to.add(this);
        else for (int i = 0; i < mChildrenCount; i++) mChildren[i].captureTransitioningViews(to);
    }
    protected void cleanupLayoutState(android.view.View child) {
        child.mPrivateFlags &= ~View.PFLAG_FORCE_LAYOUT;
    }
    public android.graphics.Bitmap createSnapshot(android.view.ViewDebug.CanvasProvider p0, boolean p1) { return null; }
    protected void debug(int p0) {}
    public boolean dispatchActivityResult(java.lang.String who, int request, int result, android.content.Intent data) {
        if (super.dispatchActivityResult(who, request, result, data)) return true;
        for (int i = 0; i < mChildrenCount; i++) if (mChildren[i].dispatchActivityResult(who, request, result, data)) return true;
        return false;
    }
    public void dispatchCreateViewTranslationRequest(java.util.Map p0, int[] p1, android.view.translation.TranslationCapability p2, java.util.List p3) {}
    public void dispatchDisplayHint(int hint) { super.dispatchDisplayHint(hint); for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchDisplayHint(hint); }
    protected boolean dispatchGenericFocusedEvent(android.view.MotionEvent p0) { return false; }
    protected boolean dispatchGenericPointerEvent(android.view.MotionEvent p0) { return false; }
    protected void dispatchGetDisplayList() {}
    public void dispatchPointerCaptureChanged(boolean p0) {}
    public void dispatchProvideAutofillStructure(android.view.ViewStructure p0, int p1) {}
    public void dispatchProvideContentCaptureStructure() {}
    public void dispatchProvideStructure(android.view.ViewStructure p0) {}
    public void dispatchScrollCaptureSearch(android.graphics.Rect p0, android.graphics.Point p1, java.util.function.Consumer p2) {}
    @Override public void dispatchWindowSystemUiVisiblityChanged(int v) {
        super.dispatchWindowSystemUiVisiblityChanged(v);
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowSystemUiVisiblityChanged(v);
    }
    @Override int meglerSystemUi() {
        if (getVisibility() != VISIBLE) return 0;
        int v = super.meglerSystemUi();
        for (int i = 0; i < mChildrenCount; i++) v |= mChildren[i].meglerSystemUi();
        return v;
    }
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public void findAutofillableViewsByTraversal(java.util.List p0) {}
    public void findNamedViews(java.util.Map p0) {}
    public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcherForChild(View child, View requester) {
        final ViewParent parent = getParent();
        return parent == null ? null : parent.findOnBackInvokedDispatcherForChild(this, requester);
    }
    public android.view.View findViewByAccessibilityIdTraversal(int p0) { return null; }
    public android.view.View findViewByAutofillIdTraversal(int p0) { return null; }
    public boolean getChildLocalHitRegion(android.view.View p0, android.graphics.Region p1, android.graphics.Matrix p2, boolean p3) { return false; }
    public int getPersistentDrawingCache() { return mPersistentDrawingCache; }
    public android.view.View getTransientView(int p0) { return null; }
    public int getTransientViewCount() { return 0; }
    public int getTransientViewIndex(int p0) { return 0; }
    protected boolean hasHoveredChild() { return false; }
    public boolean isAlwaysDrawnWithCacheEnabled() { return groupFlag(FLAG_ALWAYS_DRAWN_WITH_CACHE); }
    public boolean isAnimationCacheEnabled() { return groupFlag(FLAG_ANIMATION_CACHE); }
    protected boolean isChildrenDrawnWithCacheEnabled() { return (megler.Fill.get(meglerFill, "ChildrenDrawnWithCacheEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "ChildrenDrawnWithCacheEnabled") : false); }
    public void makeFrameworkOptionalFitsSystemWindows() {}
    @Override public void makeOptionalFitsSystemWindows() { super.makeOptionalFitsSystemWindows(); for (int i = 0; i < mChildrenCount; i++) mChildren[i].makeOptionalFitsSystemWindows(); }
    public void notifySubtreeAccessibilityStateChangedIfNeeded() {}
    protected void onDebugDraw(android.graphics.Canvas p0) {}
    protected void onDebugDrawMargins(android.graphics.Canvas p0, android.graphics.Paint p1) {}
    public void onDescendantUnbufferedRequested() {}
    protected boolean pointInHoveredChild(android.view.MotionEvent p0) { return false; }
    public void propagateRequestedFrameRate(float p0, boolean p1) {}
    public void removeTransientView(android.view.View p0) {}
    public void requestTransitionStart(android.animation.LayoutTransition t) { if (mRoot != null) mRoot.requestTransitionStart(t); }
    public void resetSubtreeAutofillIds() {}
    protected void setChildrenDrawnWithCacheEnabled(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "ChildrenDrawnWithCacheEnabled", Boolean.valueOf(p0)); }
    public void setRequestedFrameRate(float p0) {}
    public void subtractObscuredTouchableRegion(android.graphics.Region p0, android.view.View p1) {}
    public void transformPointToViewLocal(float[] point, android.view.View child) {
        point[0] += getScrollX() - child.getLeft();
        point[1] += getScrollY() - child.getTop();
        if (!child.hasIdentityMatrix()) child.inverseMatrix().mapPoints(point);
    }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.view.ViewGroup p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}
