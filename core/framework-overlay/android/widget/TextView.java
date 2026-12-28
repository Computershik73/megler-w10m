// Overlay of core/framework/src/android/widget/TextView.java (tools/build-framework.sh).
// Long press, keyboard shortcuts and IME commands share the text context menu actions.
// It differs in the cursor's and the selection handles' drawables (API 29): getTextCursorDrawable gives what the style
// or setTextCursorDrawable set, else a stand-in made once, 2 dp wide in the text's colour; getTextSelectHandle, Left and
// Right give what was set, else a stand-in 22 dp square in the text's colour; their setters keep what they are given
// (setTextSelectHandle and the Drawable forms did nothing, and the int forms of Left and Right put an Integer where the
// getters cast it to a Drawable). Nothing draws them here: the cursor is drawn as it was.
//
// Why. The getters returned null, which on Android they do not for an EditText of a platform theme. Chromium's omnibox
// (Brave 1.97) tints all four with Drawable.mutate().setTint(...) when it styles the URL bar, and the browser's main
// activity ended with a NullPointerException there.
//
// And setInputType makes the text editable only when the key listener it sets is another than before, as Android's
// setKeyListenerOnly does. It did each time: MAX's text field sets its input type in its own setText, before the text is
// editable, and the two called each other until the stack ran out.
//
// And onSelectionChanged is called once a selection has moved, with its new ends, and not for the intermediate change of
// its start (Selection.setSelection), as Android's spanChange calls it; a tap of a text field shows its cursor at once even
// where the cursor stays. It was called for each end set, the first time with the old end: with WhatsApp's MentionableEntry,
// which sets its selection again in its onSelectionChanged, that never ended.
//
// And onMeasure makes the layout again for another width where the text has an ellipsis, as Android's does when the width
// it ellipsizes at changes. A single line scrolls horizontally, so a layout wider than the view was kept as good enough;
// but one with an ellipsis has it where that wider width ended. A LinearLayout not given an exact width measures a weighted
// child at its own width first and at its share after: Transit's search cards' single-line titles kept the layout of the
// first measure, and the line was cut at the view's edge with no ellipsis ("<color|1e212d/f0f0f1>Ch", 0.1.0.684).
//
// And the text metrics parameters (PrecomputedText.Params) are this view's: setTextMetricsParams takes the paint, the
// break strategy and the hyphenation frequency it is given, getTextMetricsParams gives the view's with a paint of its
// own, getTextDirectionHeuristic names a direction (it was null), and setPrecomputedText sets the text it is given with
// its spans. The first did nothing, the second gave the view's own paint with a Builder's defaults, the last set a plain
// string (android/text/PrecomputedText.java here has why they matter).
//
// And setAllCaps sets the text again only when the transformation changes, and a text appearance's textAllCaps="false"
// changes nothing, as on Android (the comment at setAllCaps has why).
//
// And the selection's spans put on the text are told to onSelectionChanged, as Android's spanChange tells them.
//
// And the layout is of the text as it is now whenever it is asked for (getLayout, getLineCount, getLineBounds,
// getOffsetForPosition, getBaseline): an edit, or a text set, has it made again at the width it had, as Android's
// DynamicLayout reflows within the edit, before the field's watchers hear of it. It was made again at the next measure
// only. YouTube's comment field (alox, 21.13.164) works out what its first line shows in its watcher's onTextChanged,
// text.substring(0, getLayout().getLineVisibleEnd(0)), and the layout was still the one of the text before the edit: a
// Backspace at the end of a comment of one line ended YouTube with "length=1; index=2" (an HP Elite x3, 0.1.0.734).
//
// And the text's watchers added by addTextChangedListener are the view's, told by its ChangeWatcher, as Android's
// TextView tells them (sendBeforeTextChanged, sendOnTextChanged, sendAfterTextChanged): before the view's own
// onTextChanged, which a subclass hears after them, and no spans of the text. And a text set from another view's has that
// view's ChangeWatcher taken off, as Android's setText takes it, or that view's watchers would hear of this one's edits.
// They were spans of the text, which getSpans found, told after the view's own onTextChanged.
//
// And a paste, and an Enter of a field of lines, over a selection make the selection a cursor at its end first, as
// Android's paste and its key listeners do: an edit keeps a cursor at the very start of the text it replaces where it is,
// as Android's SpannableStringBuilder does, and the selection's start would stay before what went in.
//
// And the custom selection and insertion action mode callbacks are kept and given back, and getFontVariationSettings is the
// paint's, as Android's: their getters answered null to AppCompat's and Material's text views.
//
// And a long press starts a floating action mode with the selection's commands (cut, copy, paste, share, select all), or the
// cursor's, as Android's Editor does (TextActions): the app's own callback adds to them, takes some away or refuses them all.
// It was a popup menu under the whole view, which knew nothing of the callbacks; that is left for a view in a popup window,
// where no action mode starts.
//
// And the keys, the focus and a finger's lift are the text's as on Android (doKeyDown, onKeyUp, onFocusChanged, onTouchEvent,
// each with what it does): the arrow keys, Home, End and the page keys move the cursor and select with Shift, by words with
// Ctrl (the movement methods of android/text/method); Tab types nothing; Shift+Delete, Shift+Insert and Ctrl+Insert cut,
// paste and copy; Enter's listener is asked by the action of a field of one line, and as the key comes up too; the Enter of
// a field of one line goes on to the next field. What an app selects as the focus comes stays selected (its focus listener
// is told last, and a selection made before is kept), and so does what is selected as the focus comes to a field that
// selects all of it: the lift of the same tap put the cursor into it. After a long press that the app's own listener took,
// and after a drag, the lift puts no cursor and brings no keyboard.
//
// And a field has as many lines as its kind of input says, one or as many as are typed (a plain EditText has these); the
// keyboard's action does what Android's does with it, the key Enter among that (onEditorAction); and the words of an error
// (setError) are shown, in a popup under its icon, until something else is typed.
//
// And a movement method set to null leaves a text that is not typed into neither focusable nor clickable, as Android's
// (setMovementMethod): it took the taps of its list's row. And setting one keeps the cursor of a text that has one.
//
// And a text that is longer or higher than its view is scrolled to the cursor as it moves or as the text is typed, by the
// finger, and to where it begins where it has none (bringPointIntoView, before each frame that asks for it: onPreDraw); a
// view that shows no more than so many lines has all of them laid out, the others below; and the page round the view is asked
// to show the cursor. What was typed past a field's edge, or below its last line, was not seen at all.
//
// And the tint of the drawables beside the text has a mode, is there for drawables set later, and can be taken away
// (megler.Tint). And the text's locales are the paint's (they were one locale kept here, and none in getTextLocales).
// Everything else is the original's, unchanged.
package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.*;
import android.text.method.*;
import android.text.style.ClickableSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.*;
import java.util.ArrayList;
import java.util.Locale;

/** Text on screen, and when editable, text being typed: laid out with a StaticLayout, drawn with its spans, a cursor when focused. */
public class TextView extends View implements ViewTreeObserver.OnPreDrawListener {
    public enum BufferType { NORMAL, SPANNABLE, EDITABLE }
    public interface OnEditorActionListener { boolean onEditorAction(TextView v, int actionId, KeyEvent event); }
    public static final int AUTO_SIZE_TEXT_TYPE_NONE = 0, AUTO_SIZE_TEXT_TYPE_UNIFORM = 1, FOCUSED_SEARCH_RESULT_INDEX_NONE = -1;
    public static class SavedState extends BaseSavedState {
        CharSequence text; int selStart, selEnd;
        SavedState(android.os.Parcelable superState) { super(superState); }
        SavedState(android.os.Parcel in) { super(in); selStart = in.readInt(); selEnd = in.readInt(); text = in.readCharSequence(); }
        @Override public void writeToParcel(android.os.Parcel out, int flags) { super.writeToParcel(out, flags); out.writeInt(selStart); out.writeInt(selEnd); out.writeCharSequence(text); }
        public static final android.os.Parcelable.Creator<SavedState> CREATOR = new android.os.Parcelable.Creator<SavedState>() {
            public SavedState createFromParcel(android.os.Parcel in) { return new SavedState(in); }
            public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
        // ---- generated by tools/compat/fillmembers.py (SavedState): the platform's members this class does not write (signatures only)
        // ---- end of generated members (SavedState)
    }

    private CharSequence mText = "", mTransformed = "", mHint;
    private BufferType mBufferType = BufferType.NORMAL;
    final TextPaint mTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private ColorStateList mTextColor = ColorStateList.valueOf(0xFF000000), mHintTextColor, mLinkTextColor;
    private int mCurTextColor = 0xFF000000, mCurHintTextColor = 0x80000000;
    private int mGravity = Gravity.TOP | Gravity.START;
    private Layout mLayout, mHintLayout;
    private int mMaxLines = Integer.MAX_VALUE, mMinLines = 0, mMaxMode = LINES, mMinMode = LINES, mMaxWidth = Integer.MAX_VALUE, mMinWidth = 0, mMaxWidthMode = 2, mMinWidthMode = 2, mMaximum = Integer.MAX_VALUE, mMinimum;
    private static final int LINES = 1, EMS = LINES, PIXELS = 2;
    private boolean mSingleLine, mIncludePad = true, mHorizontallyScrolling, mCursorVisible = true, mSelectAllOnFocus, mTextIsSelectable, mFreezesText, mLinksClickable = true;
    private TextUtils.TruncateAt mEllipsize;
    private float mSpacingMult = 1, mSpacingAdd;
    private Drawable[] mDrawables = new Drawable[4];   /* left top right bottom */
    private int mDrawablePadding;
    private megler.Tint mDrawableTint;
    private ArrayList<TextWatcher> mListeners;
    private OnEditorActionListener mEditorAction;
    private int mInputType = EditorInfo.TYPE_NULL, mImeOptions = EditorInfo.IME_NULL, mImeActionId;
    private CharSequence mImeActionLabel;
    private String mPrivateImeOptions;
    private android.os.Bundle mInputExtras;
    private KeyListener mKeyListener;
    private MovementMethod mMovement;
    private TransformationMethod mTransformation;
    private InputFilter[] mFilters = new InputFilter[0];
    /* The app has said something of its keyboard: an action listener, options, a label (Android's InputContentType). Where it has not, every action
       of the keyboard's is the key Enter to it. */
    private boolean mInputContent;
    /* The error said beside the text while it has the focus (setError), whether it was said since the last key, its icon and what that stands before. */
    private CharSequence mError;
    private boolean mErrorChanged, mErrorOnceAttached;
    private Drawable mErrorIcon, mBehindError;
    private PopupWindow mErrorPopup;
    private int mAutoLinkMask;
    private boolean mLayoutDirty = true;
    /* The text changed since the layout was made (an edit, a text set): the layout is made again, at the width it was made
       for (mLayoutWidth), when it is asked for before the next measure (currentLayout()). And whether something besides the
       text has the next measure make it again all the same (relayout: the paint, the lines, the gravity...). */
    private boolean mLayoutStale, mLayoutDirtyOther = true;
    private int mLayoutWidth = -1;
    private long mBlinkStart;
    private final Paint mHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mHighlightColor = 0x6633B5E5;
    private ColorStateList mCursorColor;
    private Drawable mCursorDrawable;
    private int mShadowColor;
    private float mShadowRadius, mShadowDx, mShadowDy;
    private int mBreakStrategy, mHyphenation, mJustification;
    private int mAutoSizeType;
    private float mAutoMin = -1, mAutoMax = -1, mAutoStep = -1;
    private int[] mAutoSizes;                       /* the sizes autosizing chooses from, ascending, px */
    private float mLetterSpacing;
    private ChangeWatcher mChangeWatcher;
    /* An app's own way of scrolling (setScroller) and when it was last asked; the place to be shown once there is a layout for it; and whether the
       next frame is to look at where the text is scrolled to, also when the view is in a window again. */
    private Scroller mScroller;
    private long mLastScroll;
    private int mDeferScroll = -1;
    private boolean mPreDrawRegistered, mPreDrawDetached;

    private static final int[] sAsked = { android.R.attr.enabled, android.R.attr.focusable, android.R.attr.clickable, android.R.attr.longClickable };
    public TextView(Context c) { this(c, null); }
    public TextView(Context c, AttributeSet a) { this(c, a, android.R.attr.textViewStyle); }
    public TextView(Context c, AttributeSet a, int defStyleAttr) { this(c, a, defStyleAttr, 0); }
    public TextView(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        mTextPaint.density = getResources().getDisplayMetrics().density;
        mTextPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, getResources().getDisplayMetrics()));
        // text appearance from the theme, then the style's own, then the attributes in the XML
        TypedArray ta = c.obtainStyledAttributes(attrs, com.android.internal.R.styleable.TextView, defStyleAttr, defStyleRes);
        int appearance = ta.getResourceId(com.android.internal.R.styleable.TextView_textAppearance, -1);
        if (appearance == -1) { TypedValue v = new TypedValue(); if (c.getTheme().resolveAttribute(android.R.attr.textAppearance, v, true) && v.resourceId != 0) appearance = v.resourceId; }
        if (appearance != -1 && appearance != 0) applyTextAppearance(getContext(), appearance);   // not the overridable setter: a subclass is not constructed yet
        CharSequence text = "", hint = null;
        int inputType = EditorInfo.TYPE_NULL, ellipsize = -1, lines = -1, maxLines = -1, minLines = -1, ems = -1, maxEms = -1, minEms = -1, maxLength = -1, firstToTop = -1, lastToBottom = -1, lineHeight = -1;
        boolean singleLine = false, password = false, editable = false, phone = false, hasNumeric = false, ownFont = false, autotext = false, allCaps = mTransformation instanceof AllCapsTransformationMethod;
        int capitalize = -1, buffer = 0, extras = 0;
        int numeric = 0;
        String digits = null, family = null;
        int typefaceIndex = -1, styleIndex = -1, weight = -1;
        Drawable dl = null, dt = null, dr = null, db = null, ds = null, de = null;
        for (int i = 0, n = ta.getIndexCount(); i < n; i++) {
            int at = ta.getIndex(i);
            switch (at) {
            case com.android.internal.R.styleable.TextView_text: text = ta.getText(at); break;
            case com.android.internal.R.styleable.TextView_hint: hint = ta.getText(at); break;
            case com.android.internal.R.styleable.TextView_textSize: setRawTextSize(ta.getDimensionPixelSize(at, (int) mTextPaint.getTextSize())); break;
            case com.android.internal.R.styleable.TextView_textColor: mTextColor = ta.getColorStateList(at); break;
            case com.android.internal.R.styleable.TextView_textColorHint: mHintTextColor = ta.getColorStateList(at); break;
            case com.android.internal.R.styleable.TextView_textColorLink: mLinkTextColor = ta.getColorStateList(at); break;
            case com.android.internal.R.styleable.TextView_textStyle: styleIndex = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_typeface: typefaceIndex = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_fontFamily: { Typeface tf = null; try { tf = ta.getFont(at); } catch (Exception e) {} if (tf != null) mTextPaint.setTypeface(tf); else family = ta.getString(at); ownFont = true; break; }
            case com.android.internal.R.styleable.TextView_textFontWeight: weight = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_gravity: setGravity(ta.getInt(at, -1)); break;
            case com.android.internal.R.styleable.TextView_singleLine: singleLine = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_maxLines: maxLines = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_minLines: minLines = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_lines: lines = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_ellipsize: ellipsize = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_inputType: inputType = ta.getInt(at, EditorInfo.TYPE_NULL); break;
            case com.android.internal.R.styleable.TextView_imeOptions: mImeOptions = ta.getInt(at, mImeOptions); mInputContent = true; break;
            case com.android.internal.R.styleable.TextView_imeActionLabel: mImeActionLabel = ta.getText(at); mInputContent = true; break;
            case com.android.internal.R.styleable.TextView_imeActionId: mImeActionId = ta.getInt(at, 0); mInputContent = true; break;
            case com.android.internal.R.styleable.TextView_privateImeOptions: setPrivateImeOptions(ta.getString(at)); break;
            case com.android.internal.R.styleable.TextView_drawableLeft: dl = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawableTop: dt = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawableRight: dr = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawableBottom: db = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawableStart: ds = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawableEnd: de = ta.getDrawable(at); break;
            case com.android.internal.R.styleable.TextView_drawablePadding: mDrawablePadding = ta.getDimensionPixelSize(at, 0); break;
            case com.android.internal.R.styleable.TextView_drawableTint: drawableTint().colours(ta.getColorStateList(at)); break;
            case com.android.internal.R.styleable.TextView_drawableTintMode: drawableTint().mode(Drawable.parseBlendMode(ta.getInt(at, -1), null)); break;
            case com.android.internal.R.styleable.TextView_lineSpacingExtra: mSpacingAdd = ta.getDimensionPixelSize(at, 0); break;
            case com.android.internal.R.styleable.TextView_lineSpacingMultiplier: mSpacingMult = ta.getFloat(at, 1); break;
            case com.android.internal.R.styleable.TextView_lineHeight: lineHeight = ta.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.TextView_firstBaselineToTopHeight: firstToTop = ta.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.TextView_lastBaselineToBottomHeight: lastToBottom = ta.getDimensionPixelSize(at, -1); break;
            case com.android.internal.R.styleable.TextView_includeFontPadding: mIncludePad = ta.getBoolean(at, true); break;
            case com.android.internal.R.styleable.TextView_textAllCaps: allCaps = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_letterSpacing: setLetterSpacing(ta.getFloat(at, 0)); break;
            case com.android.internal.R.styleable.TextView_shadowColor: mShadowColor = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_shadowDx: mShadowDx = ta.getFloat(at, 0); break;
            case com.android.internal.R.styleable.TextView_shadowDy: mShadowDy = ta.getFloat(at, 0); break;
            case com.android.internal.R.styleable.TextView_shadowRadius: mShadowRadius = ta.getFloat(at, 0); break;
            case com.android.internal.R.styleable.TextView_marqueeRepeatLimit: mMarqueeRepeatLimit = ta.getInt(at, mMarqueeRepeatLimit); break;
            case com.android.internal.R.styleable.TextView_maxWidth: mMaxWidth = ta.getDimensionPixelSize(at, Integer.MAX_VALUE); mMaxWidthMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_minWidth: mMinWidth = ta.getDimensionPixelSize(at, 0); mMinWidthMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_maxHeight: mMaximum = ta.getDimensionPixelSize(at, Integer.MAX_VALUE); mMaxMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_minHeight: mMinimum = ta.getDimensionPixelSize(at, 0); mMinMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_ems: ems = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_maxEms: maxEms = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_minEms: minEms = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_editable: editable = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_password: password = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_digits: digits = ta.getString(at); break;
            case com.android.internal.R.styleable.TextView_numeric: numeric = ta.getInt(at, 0); hasNumeric = true; break;
            case com.android.internal.R.styleable.TextView_phoneNumber: phone = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_autoLink: mAutoLinkMask = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_linksClickable: mLinksClickable = ta.getBoolean(at, true); break;
            case com.android.internal.R.styleable.TextView_textIsSelectable: mTextIsSelectable = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_cursorVisible: mCursorVisible = ta.getBoolean(at, true); break;
            case com.android.internal.R.styleable.TextView_selectAllOnFocus: mSelectAllOnFocus = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_scrollHorizontally: mHorizontallyScrolling = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_maxLength: maxLength = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_breakStrategy: mBreakStrategy = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_hyphenationFrequency: mHyphenation = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_justificationMode: mJustification = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_width: mMaxWidth = mMinWidth = ta.getDimensionPixelSize(at, -1); mMaxWidthMode = mMinWidthMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_height: mMaximum = mMinimum = ta.getDimensionPixelSize(at, -1); mMaxMode = mMinMode = PIXELS; break;
            case com.android.internal.R.styleable.TextView_autoText: autotext = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_capitalize: capitalize = ta.getInt(at, -1); break;
            case com.android.internal.R.styleable.TextView_bufferType: buffer = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_editorExtras: extras = ta.getResourceId(at, 0); break;
            case com.android.internal.R.styleable.TextView_autoSizeTextType: if (supportsAutoSizeText()) mAutoSizeType = ta.getInt(at, 0); break;
            case com.android.internal.R.styleable.TextView_textScaleX: mTextPaint.setTextScaleX(ta.getFloat(at, 1)); break;
            case com.android.internal.R.styleable.TextView_freezesText: mFreezesText = ta.getBoolean(at, false); break;
            case com.android.internal.R.styleable.TextView_textCursorDrawable: try { mCursorDrawable = ta.getDrawable(at); } catch (Exception e) {} break;
            }
        }
        ta.recycle();
        if (mAutoSizeType == AUTO_SIZE_TEXT_TYPE_UNIFORM) {
            TypedArray aa = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.autoSizeStepGranularity, android.R.attr.autoSizePresetSizes, android.R.attr.autoSizeMinTextSize, android.R.attr.autoSizeMaxTextSize }, defStyleAttr, defStyleRes);
            float step = aa.getDimension(0, -1), min = aa.getDimension(2, -1), max = aa.getDimension(3, -1);
            int presets = aa.getResourceId(1, 0);
            aa.recycle();
            int[] ps = null;
            if (presets != 0) {
                TypedArray pa = getResources().obtainTypedArray(presets);
                ps = new int[pa.length()];
                for (int i = 0; i < ps.length; i++) ps[i] = pa.getDimensionPixelSize(i, -1);
                pa.recycle();
            }
            if (ps != null && ps.length > 0) setAutoSizePresetsPx(ps); else setAutoSizeRangePx(min, max, step);
        }
        if (family != null || typefaceIndex >= 0 || styleIndex >= 0 || weight >= 0) setTypefaceFromAttrs(family, typefaceIndex, styleIndex >= 0 ? styleIndex : (mTextPaint.getTypeface() != null ? mTextPaint.getTypeface().getStyle() : 0), weight);
        if (ds != null) dl = ds;
        if (de != null) dr = de;
        if (dl != null || dt != null || dr != null || db != null) setCompoundDrawablesWithIntrinsicBounds(dl, dt, dr, db);
        /*
         * What is typed into it, as Android's: a kind of input named says whether the text has one line, whatever is said of its lines (but not where
         * its characters are named); a field of no kind named (a plain EditText) has as many as are typed, one only where singleLine says so. (It had
         * one here, and took no Enter.)
         */
        if (inputType != EditorInfo.TYPE_NULL) singleLine = digits != null ? singleLine : !isMultilineInputType(inputType);
        else if (digits != null) inputType = EditorInfo.TYPE_CLASS_TEXT;
        else if (phone) inputType = EditorInfo.TYPE_CLASS_PHONE;
        else if (hasNumeric) inputType = EditorInfo.TYPE_CLASS_NUMBER | ((numeric & 2) != 0 ? EditorInfo.TYPE_NUMBER_FLAG_SIGNED : 0) | ((numeric & 4) != 0 ? EditorInfo.TYPE_NUMBER_FLAG_DECIMAL : 0);
        else if (autotext || capitalize != -1) {
            inputType = EditorInfo.TYPE_CLASS_TEXT | (autotext ? EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT : 0) | (capitalize == 1 ? EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
                : capitalize == 2 ? EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS : capitalize == 3 ? EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS : 0);
        } else if (password || editable || getDefaultEditable()) inputType = EditorInfo.TYPE_CLASS_TEXT;
        if (password && (inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT) inputType = inputType & ~EditorInfo.TYPE_MASK_VARIATION | EditorInfo.TYPE_TEXT_VARIATION_PASSWORD;
        BufferType bt = buffer == 1 ? BufferType.SPANNABLE : buffer == 2 ? BufferType.EDITABLE : BufferType.NORMAL;
        if (extras != 0) try { setInputExtras(extras); } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) { android.util.Log.w("TextView", "Failure reading input extras", e); }
        if (inputType != EditorInfo.TYPE_NULL) {
            mInputType = inputType;
            mKeyListener = digits != null ? DigitsKeyListener.getInstance(digits) : listenerFor(inputType);
            bt = BufferType.EDITABLE;
            if (getDefaultMovementMethod() != null) mMovement = getDefaultMovementMethod();
            if (isPasswordInputType(mInputType)) mTransformation = PasswordTransformationMethod.getInstance();
            if (!ownFont && family == null && (isPasswordInputType(mInputType) || isVisiblePasswordInputType(mInputType))) setTypefaceFromAttrs(null, 3, Math.max(0, styleIndex), weight);
            if ((mInputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT)
                mInputType = singleLine ? mInputType & ~EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE : mInputType | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE;
        } else if (mTextIsSelectable) { bt = BufferType.SPANNABLE; mMovement = ArrowKeyMovementMethod.getInstance(); }
        if (mAutoLinkMask != 0) bt = bt == BufferType.EDITABLE ? bt : BufferType.SPANNABLE;
        // textAllCaps from the layout or style: as Android, an all-caps transformation unless one is set already (password)
        if (allCaps && mTransformation == null) mTransformation = new AllCapsTransformationMethod(c);
        if (lines >= 0) setLines(lines);
        else { if (maxLines >= 0) setMaxLines(maxLines); if (minLines >= 0) setMinLines(minLines); }
        if (singleLine) applySingleLine(true, mTransformation == null);
        /* (A line nobody types into ends in an ellipsis unless something else is said.) */
        if (singleLine && mKeyListener == null && ellipsize == -1) ellipsize = 3;
        if (ems >= 0) setEms(ems); else { if (maxEms >= 0) setMaxEms(maxEms); if (minEms >= 0) setMinEms(minEms); }
        if (ellipsize >= 1 && ellipsize <= 4) mEllipsize = new TextUtils.TruncateAt[] { null, TextUtils.TruncateAt.START, TextUtils.TruncateAt.MIDDLE, TextUtils.TruncateAt.END, TextUtils.TruncateAt.MARQUEE }[ellipsize];
        if (ellipsize == 4) setHorizontalFadingEdgeEnabled(true);
        if (maxLength >= 0) mFilters = new InputFilter[] { new InputFilter.LengthFilter(maxLength) };
        if (mShadowRadius > 0) mTextPaint.setShadowLayer(mShadowRadius, mShadowDx, mShadowDy, mShadowColor);
        if (mTextColor == null) mTextColor = ColorStateList.valueOf(0xFF000000);
        setText(text, bt);
        if (hint != null) setHint(hint);
        if (firstToTop >= 0) setFirstBaselineToTopHeight(firstToTop);
        if (lastToBottom >= 0) setLastBaselineToBottomHeight(lastToBottom);
        if (lineHeight >= 0) setLineHeight(lineHeight);
        updateTextColors();
        if (mTextIsSelectable && bt != BufferType.EDITABLE) { setFocusableInTouchMode(true); setFocusable(FOCUSABLE_AUTO); }
        /* As Android's: a text that can be typed into, or that something moves in, can be clicked; but what the layout or the style says of that stands,
           and what it says of the focus whatever it says of the focus in the touch mode -- an EditText with focusable="false" (a field that opens a
           list or a calendar) takes none, and brings no keyboard. It did here. */
        boolean moves = mMovement != null || mKeyListener != null, click = moves || isClickable(), longClick = moves || isLongClickable();
        int focusable = getFocusable();
        TypedArray own = c.obtainStyledAttributes(attrs, sAsked, defStyleAttr, defStyleRes);
        for (int i = 0, n = own.getIndexCount(); i < n; i++) {
            int at = own.getIndex(i);
            if (at == 0) setEnabled(own.getBoolean(at, isEnabled()));      /* (a text's alone: no other view reads it) */
            else if (at == 2) click = own.getBoolean(at, click);
            else if (at == 3) longClick = own.getBoolean(at, longClick);
            else {
                android.util.TypedValue v = own.peekValue(at);
                if (v != null) focusable = v.type != android.util.TypedValue.TYPE_INT_BOOLEAN ? v.data : v.data != 0 ? FOCUSABLE : NOT_FOCUSABLE;
            }
        }
        own.recycle();
        if (focusable != getFocusable()) setFocusable(focusable);
        setClickable(click);
        setLongClickable(longClick);
    }
    private void setTypefaceFromAttrs(String family, int typefaceIndex, int style, int weight) {
        Typeface tf = null;
        if (family != null) tf = Typeface.create(family, style);
        else if (typefaceIndex == 1) tf = Typeface.SANS_SERIF; else if (typefaceIndex == 2) tf = Typeface.SERIF; else if (typefaceIndex == 3) tf = Typeface.MONOSPACE;
        if (weight >= 0) tf = Typeface.create(tf != null ? tf : mTextPaint.getTypeface(), weight, (style & Typeface.ITALIC) != 0);
        setTypeface(tf, style);
    }

    // ---- appearance
    public void setTextAppearance(int resId) { setTextAppearance(getContext(), resId); }
    @Deprecated public void setTextAppearance(Context c, int resId) { applyTextAppearance(c, resId); }
    private void applyTextAppearance(Context c, int resId) {
        TypedArray a = c.obtainStyledAttributes(resId, com.android.internal.R.styleable.TextAppearance);
        ColorStateList col = a.getColorStateList(com.android.internal.R.styleable.TextAppearance_textColor);
        if (col != null) mTextColor = col;
        ColorStateList hint = a.getColorStateList(com.android.internal.R.styleable.TextAppearance_textColorHint);
        if (hint != null) mHintTextColor = hint;
        ColorStateList link = a.getColorStateList(com.android.internal.R.styleable.TextAppearance_textColorLink);
        if (link != null) mLinkTextColor = link;
        int size = a.getDimensionPixelSize(com.android.internal.R.styleable.TextAppearance_textSize, -1);
        if (size != -1) setRawTextSize(size);       /* (0 is a size: a text not seen) */
        String features = a.getString(com.android.internal.R.styleable.TextAppearance_fontFeatureSettings);
        if (features != null) setFontFeatureSettings(features);
        if (a.hasValue(com.android.internal.R.styleable.TextAppearance_elegantTextHeight)) setElegantTextHeight(a.getBoolean(com.android.internal.R.styleable.TextAppearance_elegantTextHeight, false));
        if (a.hasValue(com.android.internal.R.styleable.TextAppearance_fallbackLineSpacing)) setFallbackLineSpacing(a.getBoolean(com.android.internal.R.styleable.TextAppearance_fallbackLineSpacing, false));
        String family = a.getString(com.android.internal.R.styleable.TextAppearance_fontFamily);
        Typeface font = null;
        try { if (a.peekValue(com.android.internal.R.styleable.TextAppearance_fontFamily) != null && a.peekValue(com.android.internal.R.styleable.TextAppearance_fontFamily).resourceId != 0) font = a.getFont(com.android.internal.R.styleable.TextAppearance_fontFamily); } catch (Exception e) {}
        int tfi = a.getInt(com.android.internal.R.styleable.TextAppearance_typeface, -1), st = a.getInt(com.android.internal.R.styleable.TextAppearance_textStyle, -1), w = a.getInt(com.android.internal.R.styleable.TextAppearance_textFontWeight, -1);
        if (font != null) mTextPaint.setTypeface(font);
        else if (family != null || tfi >= 0 || st >= 0 || w >= 0) setTypefaceFromAttrs(font == null ? family : null, tfi, st >= 0 ? st : 0, w);
        // As Android's applyTextAppearance: an appearance turns all caps on, and its textAllCaps="false" changes nothing.
        if (a.getBoolean(com.android.internal.R.styleable.TextAppearance_textAllCaps, false)) setAllCaps(true);
        if (a.hasValue(com.android.internal.R.styleable.TextAppearance_letterSpacing)) setLetterSpacing(a.getFloat(com.android.internal.R.styleable.TextAppearance_letterSpacing, 0));
        if (a.hasValue(com.android.internal.R.styleable.TextAppearance_shadowColor)) { mShadowColor = a.getInt(com.android.internal.R.styleable.TextAppearance_shadowColor, 0); mShadowRadius = a.getFloat(com.android.internal.R.styleable.TextAppearance_shadowRadius, 0); mShadowDx = a.getFloat(com.android.internal.R.styleable.TextAppearance_shadowDx, 0); mShadowDy = a.getFloat(com.android.internal.R.styleable.TextAppearance_shadowDy, 0); if (mShadowRadius > 0) mTextPaint.setShadowLayer(mShadowRadius, mShadowDx, mShadowDy, mShadowColor); }
        int hl = a.getColor(com.android.internal.R.styleable.TextAppearance_textColorHighlight, 0);
        if (hl != 0) mHighlightColor = hl;
        a.recycle();
        updateTextColors();
        relayout();
    }
    public void setTextSize(float size) { setTextSize(TypedValue.COMPLEX_UNIT_SP, size); }
    public void setTextSize(int unit, float size) { setRawTextSize(TypedValue.applyDimension(unit, size, getResources().getDisplayMetrics())); }
    private void setRawTextSize(float size) { if (size != mTextPaint.getTextSize()) { mTextPaint.setTextSize(size); relayout(); } }
    public float getTextSize() { return mTextPaint.getTextSize(); }
    public int getTextSizeUnit() { return TypedValue.COMPLEX_UNIT_PX; }
    public float getTextScaleX() { return mTextPaint.getTextScaleX(); }
    public void setTextScaleX(float s) { mTextPaint.setTextScaleX(s); relayout(); }
    public void setTypeface(Typeface tf) { if (mTextPaint.getTypeface() != tf) { mTextPaint.setTypeface(tf); relayout(); } }
    public void setTypeface(Typeface tf, int style) {
        if (style > 0) {
            tf = tf == null ? Typeface.defaultFromStyle(style) : Typeface.create(tf, style);
            setTypeface(tf);
            int need = style & ~(tf != null ? tf.getStyle() : 0);
            mTextPaint.setFakeBoldText((need & Typeface.BOLD) != 0);
            mTextPaint.setTextSkewX((need & Typeface.ITALIC) != 0 ? -0.25f : 0);
        } else { mTextPaint.setFakeBoldText(false); mTextPaint.setTextSkewX(0); setTypeface(tf); }
    }
    public Typeface getTypeface() { return mTextPaint.getTypeface(); }
    public void setLetterSpacing(float s) { mLetterSpacing = s; mTextPaint.setLetterSpacing(s); relayout(); }
    public float getLetterSpacing() { return mLetterSpacing; }
    public void setFontFeatureSettings(String s) { mTextPaint.setFontFeatureSettings(s); }
    public String getFontFeatureSettings() { return mTextPaint.getFontFeatureSettings(); }
    public boolean setFontVariationSettings(String s) { return mTextPaint.setFontVariationSettings(s); }
    public void setElegantTextHeight(boolean b) { mTextPaint.setElegantTextHeight(b); }
    public boolean isElegantTextHeight() { return mTextPaint.isElegantTextHeight(); }
    /* (Kept: a line is as high as the text's own font here, whatever font a letter comes from.) */
    private boolean mFallbackSpacing = megler.Manifest.targetSdk >= 28;
    public void setFallbackLineSpacing(boolean b) { mFallbackSpacing = b; }
    public boolean isFallbackLineSpacing() { return mFallbackSpacing; }
    public void setTextColor(int c) { mTextColor = ColorStateList.valueOf(c); updateTextColors(); }
    public void setTextColor(ColorStateList c) { if (c == null) throw new NullPointerException(); mTextColor = c; updateTextColors(); }
    public final ColorStateList getTextColors() { return mTextColor; }
    public final int getCurrentTextColor() { return mCurTextColor; }
    public final void setHintTextColor(int c) { mHintTextColor = ColorStateList.valueOf(c); updateTextColors(); }
    public final void setHintTextColor(ColorStateList c) { mHintTextColor = c; updateTextColors(); }
    public final ColorStateList getHintTextColors() { return mHintTextColor; }
    public final int getCurrentHintTextColor() { return mCurHintTextColor; }
    public final void setLinkTextColor(int c) { mLinkTextColor = ColorStateList.valueOf(c); updateTextColors(); }
    public final void setLinkTextColor(ColorStateList c) { mLinkTextColor = c; updateTextColors(); }
    public final ColorStateList getLinkTextColors() { return mLinkTextColor; }
    public void setHighlightColor(int c) { mHighlightColor = c; invalidate(); }
    public int getHighlightColor() { return mHighlightColor; }
    public void setTextCursorDrawable(Drawable d) { mCursorDrawable = d; invalidate(); }
    public void setTextCursorDrawable(int r) { setTextCursorDrawable(r != 0 ? getContext().getDrawable(r) : null); }
    public Drawable getTextCursorDrawable() { if (mCursorDrawable == null) mCursorDrawable = meglerStandIn(2, 0); return mCursorDrawable; }
    /* The selection handles: what was set, else a stand-in made once (Android's come from the theme and are never null). */
    private Drawable mMeglerHandle, mMeglerHandleLeft, mMeglerHandleRight;
    public void setTextSelectHandle(Drawable d) { mMeglerHandle = d; }
    public void setTextSelectHandle(int r) { setTextSelectHandle(r != 0 ? getContext().getDrawable(r) : null); }
    public void setTextSelectHandleLeft(Drawable d) { mMeglerHandleLeft = d; }
    public void setTextSelectHandleRight(Drawable d) { mMeglerHandleRight = d; }
    public Drawable getTextSelectHandle() { if (mMeglerHandle == null) mMeglerHandle = meglerStandIn(22, 22); return mMeglerHandle; }
    public Drawable getTextSelectHandleLeft() { if (mMeglerHandleLeft == null) mMeglerHandleLeft = meglerStandIn(22, 22); return mMeglerHandleLeft; }
    public Drawable getTextSelectHandleRight() { if (mMeglerHandleRight == null) mMeglerHandleRight = meglerStandIn(22, 22); return mMeglerHandleRight; }
    /** A drawable of width x height dp (0: as tall as it is drawn) in the text's colour, for a cursor or a handle the theme did not give. */
    private Drawable meglerStandIn(int widthDp, int heightDp) {
        float dp = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(getCurrentTextColor());
        g.setSize(Math.round(widthDp * dp), heightDp > 0 ? Math.round(heightDp * dp) : -1);
        return g;
    }
    public void setShadowLayer(float radius, float dx, float dy, int color) { mShadowRadius = radius; mShadowDx = dx; mShadowDy = dy; mShadowColor = color; mTextPaint.setShadowLayer(radius, dx, dy, color); invalidate(); }
    public float getShadowRadius() { return mShadowRadius; } public float getShadowDx() { return mShadowDx; } public float getShadowDy() { return mShadowDy; } public int getShadowColor() { return mShadowColor; }
    public TextPaint getPaint() { return mTextPaint; }
    public void setPaintFlags(int f) { if (mTextPaint.getFlags() != f) { mTextPaint.setFlags(f); relayout(); } }
    public int getPaintFlags() { return mTextPaint.getFlags(); }
    /*
     * Through setTransformationMethod, as Android's: the text is set again only when the transformation changes. It was set
     * again every time, with the cursor put back at the start: setTextAppearance called setAllCaps(false) for an appearance
     * with textAllCaps="false" (AppCompat's calls it for its own textAllCaps too), and the Google app's Gemini field
     * (17.6.63) sets its text appearance after every character typed, so the next character went in before the others.
     */
    public void setAllCaps(boolean caps) {
        TransformationMethod m = mTransformation;
        if (caps && !(m instanceof AllCapsTransformationMethod)) m = new AllCapsTransformationMethod(getContext());
        else if (!caps && m instanceof AllCapsTransformationMethod) m = null;
        setTransformationMethod(m);
    }
    public boolean isAllCaps() { return mTransformation instanceof AllCapsTransformationMethod; }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); updateTextColors(); for (Drawable d : mDrawables) if (d != null && d.isStateful()) d.setState(getDrawableState()); }
    private void updateTextColors() {
        boolean inval = false;
        int[] st = getDrawableState();
        int c = mTextColor.getColorForState(st, mTextColor.getDefaultColor());
        if (c != mCurTextColor) { mCurTextColor = c; inval = true; }
        if (mHintTextColor != null) { int h = mHintTextColor.getColorForState(st, mHintTextColor.getDefaultColor()); if (h != mCurHintTextColor) { mCurHintTextColor = h; inval = true; } }
        else { int h = (mCurTextColor & 0xFFFFFF) | (((mCurTextColor >>> 24) * 0x61 / 0xFF) << 24); if (h != mCurHintTextColor) { mCurHintTextColor = h; inval = true; } }
        if (mLinkTextColor != null) { int l = mLinkTextColor.getColorForState(st, 0); if (l != mTextPaint.linkColor) { mTextPaint.linkColor = l; inval = true; } }
        else if (mTextPaint.linkColor == 0) mTextPaint.linkColor = 0xFF1A73E8;
        if (inval) invalidate();
    }

    // ---- text
    public CharSequence getText() { return mText; }
    public int length() { return mText.length(); }
    public Editable getEditableText() { return mText instanceof Editable ? (Editable) mText : null; }
    public CharSequence getTransformed() { return mTransformed; }
    protected boolean getDefaultEditable() { return false; }
    protected MovementMethod getDefaultMovementMethod() { return null; }
    public final void setText(CharSequence text) { setText(text, mBufferType); }
    public final void setText(int resid) { setText(getContext().getResources().getText(resid)); }
    public final void setText(int resid, BufferType type) { setText(getContext().getResources().getText(resid), type); }
    public final void setText(char[] text, int start, int len) { setText(new String(text, start, len)); }
    public final void setTextKeepState(CharSequence text) { setTextKeepState(text, mBufferType); }
    public final void setTextKeepState(CharSequence text, BufferType type) {
        int s = getSelectionStart(), e = getSelectionEnd(), len = text == null ? 0 : text.length();
        setText(text, type);
        if ((s >= 0 || e >= 0) && mText instanceof Spannable) Selection.setSelection((Spannable) mText, Math.max(0, Math.min(s, len)), Math.max(0, Math.min(e, len)));
    }
    public void setText(CharSequence text, BufferType type) {
        if (text == null) text = "";
        /* (A text can say itself that it is to run through its view.) */
        if (text instanceof Spanned && ((Spanned) text).getSpanStart(TextUtils.TruncateAt.MARQUEE) >= 0) {
            setHorizontalFadingEdgeEnabled(true);
            setEllipsize(TextUtils.TruncateAt.MARQUEE);
        }
        /* (Whatever the text is of: an Editable is filtered as it is edited too, but maxLength is a plain text's as well.) */
        for (InputFilter f : mFilters) {
            CharSequence r = f.filter(text, 0, text.length(), NOTHING, 0, 0);
            if (r != null) text = r;
        }
        if (!(text instanceof Spanned) && mAutoLinkMask != 0 && type == BufferType.NORMAL) type = BufferType.SPANNABLE;
        int oldLen = mText.length();
        sendBeforeTextChanged(mText, 0, oldLen, text.length());
        /* (One that is listened to can be edited: whoever hears afterTextChanged is given the text itself, and may change it.) */
        if (type == BufferType.EDITABLE || mKeyListener != null || mListeners != null && !mListeners.isEmpty()) {
            Editable t = mEditableFactory.newEditable(text);
            filter(t);
            text = t;
            if (type == BufferType.EDITABLE || mKeyListener != null) type = BufferType.EDITABLE;
        } else if (type == BufferType.SPANNABLE || mMovement != null) {
            text = mSpannableFactory.newSpannable(text);
            type = BufferType.SPANNABLE;
        } else if (!(text instanceof android.text.PrecomputedText)) {
            /* (A copy, as Android's: what the app does to its own afterwards is not seen here, and nothing of this view's is put on it.) */
            text = TextUtils.stringOrSpannedString(text);
        }
        if (mAutoLinkMask != 0 && text instanceof Spannable && android.text.util.Linkify.addLinks((Spannable) text, mAutoLinkMask)) { if (mLinksClickable && mMovement == null) mMovement = LinkMovementMethod.getInstance(); }
        mBufferType = type;
        mText = text;
        if (text instanceof Spannable) {
            Spannable sp = (Spannable) text;
            // As Android's: the ChangeWatchers a text copied from another view's brought along are taken off, or that view
            // and its watchers would hear of this one's edits.
            for (ChangeWatcher w : sp.getSpans(0, sp.length(), ChangeWatcher.class)) sp.removeSpan(w);
            if (mChangeWatcher == null) mChangeWatcher = new ChangeWatcher();
            sp.setSpan(mChangeWatcher, 0, text.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE | (100 << Spanned.SPAN_PRIORITY_SHIFT));
            if (mMovement != null) { mMovement.initialize(this, sp); if (type == BufferType.EDITABLE && Selection.getSelectionStart(sp) < 0) Selection.setSelection(sp, text.length()); }
            mSelectionMoved = false;   // (the movement method's own beginning is no selection the app made)
        }
        mTransformed = transformed(text);
        relayoutText();
        sendOnTextChanged(text, 0, oldLen, text.length());
        onTextChanged(text, 0, oldLen, text.length());
        sendAfterTextChanged(text instanceof Editable ? (Editable) text : null);
        if (megler.InputMethods.focused() == this) megler.InputMethods.restart(this);
    }
    /**
     * Edits to an Editable buffer, as they happen: relayout and the watchers' callbacks. As Android's: the view's watchers
     * (addTextChangedListener) told of each, then the view's own onTextChanged; of an edit of a copy of the text too (the
     * copy has this watcher, as on Android), whose layout is not the view's.
     */
    private final class ChangeWatcher implements TextWatcher, SpanWatcher {
        public void beforeTextChanged(CharSequence s, int st, int c, int a) { sendBeforeTextChanged(s, st, c, a); }
        public void onTextChanged(CharSequence s, int st, int b, int c) {
            if (s == mText) {
                mTransformed = transformed(mText);
                relayoutText();
                mBlinkStart = android.os.SystemClock.uptimeMillis();
                int cursor = getSelectionStart();
                if (cursor >= 0 || (mGravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM) registerForPreDraw();
                if (cursor >= 0) bringPointIntoView(cursor);
            }
            resetErrorChangedFlag();        /* (An error goes with the next change of the text, unless that change brings it: not with a key that changes nothing.) */
            sendOnTextChanged(s, st, b, c);
            TextView.this.onTextChanged(s, st, b, c);
        }
        public void afterTextChanged(Editable s) { sendAfterTextChanged(s); }
        // A selection's end put on a text is told too, as Android's spanChange tells it (from -1): a text set or set again
        // has its cursor put at the start by the movement method, and a view that keeps its cursor as onSelectionChanged
        // says (the Google app's Gemini field) heard nothing of it.
        public void onSpanAdded(Spannable t, Object w, int s, int e) {
            if (w == Selection.SELECTION_END || w == Selection.SELECTION_START) {
                if (!isFocused()) mSelectionMoved = true;
                mBlinkStart = android.os.SystemClock.uptimeMillis(); invalidate();
                if (t == mText && w == Selection.SELECTION_END) registerForPreDraw();
                if (t == mText && (t.getSpanFlags(w) & Spanned.SPAN_INTERMEDIATE) == 0) {
                    onSelectionChanged(w == Selection.SELECTION_START ? s : Selection.getSelectionStart(t), w == Selection.SELECTION_END ? s : Selection.getSelectionEnd(t));
                    selectionMoved();
                }
            }
            else if (w instanceof android.text.style.UpdateAppearance) relayout();
        }
        public void onSpanRemoved(Spannable t, Object w, int s, int e) { if (w instanceof android.text.style.UpdateAppearance) relayout(); }
        public void onSpanChanged(Spannable t, Object w, int os, int oe, int ns, int ne) {
            if (w == Selection.SELECTION_END || w == Selection.SELECTION_START) {
                if (!isFocused()) mSelectionMoved = true;
                mBlinkStart = android.os.SystemClock.uptimeMillis(); invalidate();
                if (t == mText && w == Selection.SELECTION_END) registerForPreDraw();
                // As Android's spanChange: told once the change is whole, not of an intermediate one (Selection.setSelection's
                // start), with the end that moved where it now is.
                if ((t.getSpanFlags(w) & Spanned.SPAN_INTERMEDIATE) == 0) {
                    onSelectionChanged(w == Selection.SELECTION_START ? ns : Selection.getSelectionStart(t), w == Selection.SELECTION_END ? ns : Selection.getSelectionEnd(t));
                    if (t == mText) selectionMoved();
                }
            }
            else if (w instanceof android.text.style.UpdateAppearance) relayout();
        }
    }
    protected void onTextChanged(CharSequence text, int start, int before, int after) {}
    protected void onSelectionChanged(int start, int end) {}
    public void addTextChangedListener(TextWatcher w) {
        if (mListeners == null) mListeners = new ArrayList<>();
        mListeners.add(w);
    }
    public void removeTextChangedListener(TextWatcher w) { if (mListeners != null) mListeners.remove(w); }
    private void sendBeforeTextChanged(CharSequence t, int s, int b, int a) { if (mListeners != null) for (TextWatcher w : new ArrayList<>(mListeners)) w.beforeTextChanged(t, s, b, a); }
    private void sendOnTextChanged(CharSequence t, int s, int b, int a) { if (mListeners != null) for (TextWatcher w : new ArrayList<>(mListeners)) w.onTextChanged(t, s, b, a); }
    private void sendAfterTextChanged(Editable e) { if (mListeners != null) for (TextWatcher w : new ArrayList<>(mListeners)) w.afterTextChanged(e != null ? e : new SpannableStringBuilder(mText)); }
    public void append(CharSequence text) { append(text, 0, text.length()); }
    public void append(CharSequence text, int start, int end) {
        if (!(mText instanceof Editable)) setText(mText, BufferType.EDITABLE);
        ((Editable) mText).append(text, start, end);
        if (mAutoLinkMask != 0 && android.text.util.Linkify.addLinks((Spannable) mText, mAutoLinkMask) && mLinksClickable && !mTextIsSelectable && !isTextEditable()) setMovementMethod(LinkMovementMethod.getInstance());
    }
    public CharSequence getHint() { return mHint; }
    public final void setHint(CharSequence hint) { mHint = hint; mHintLayout = null; if (mText.length() == 0) relayout(); invalidate(); }
    public final void setHint(int resid) { setHint(getContext().getResources().getText(resid)); }
    /*
     * An error, as Android's Editor shows it: its icon at the end of the text, and its words in a popup below that while the field has the focus. It
     * goes as something else is typed, unless the app says it again then. (The words were not shown at all.)
     */
    public void setError(CharSequence e) {
        Drawable icon = e != null ? getContext().getDrawable(megler.IR.drawable.indicator_input_error) : null;
        if (icon != null) icon.setBounds(0, 0, icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        setError(e, icon);
    }
    public void setError(CharSequence e, Drawable icon) {
        mError = TextUtils.stringOrSpannedString(e);
        mErrorChanged = true;
        setErrorIcon(mError != null ? icon : null);
        if (mError == null) { hideError(); mErrorPopup = null; }
        else if (isFocused()) showError();
    }
    public CharSequence getError() { return mError; }
    private void setErrorIcon(Drawable icon) {
        if (mErrorIcon == icon) return;
        if (mErrorIcon != null) {
            mErrorIcon.setCallback(null);
            mDrawables[2] = mBehindError;
            mBehindError = null;
        }
        mErrorIcon = icon;
        if (icon != null) {
            mBehindError = mDrawables[2];
            mDrawables[2] = icon;
            if (icon.isStateful()) icon.setState(getDrawableState());
            icon.setCallback(this);
        }
        relayout();
    }
    /* The theme's bubbles, which point up at the icon, or down at it (attributes private to Android 9's resources, which Megler ships). */
    private static final int ERROR_MESSAGE_BACKGROUND = 0x01110030;
    private void showError() {
        if (getWindowToken() == null) { mErrorOnceAttached = true; return; }
        float dp = getResources().getDisplayMetrics().density;
        if (mErrorPopup == null) {
            TextView words = (TextView) LayoutInflater.from(getContext()).inflate(megler.IR.layout.textview_hint, null);
            TypedValue v = new TypedValue();
            if (getContext().getTheme().resolveAttribute(ERROR_MESSAGE_BACKGROUND, v, true) && v.resourceId != 0) words.setBackgroundResource(v.resourceId);
            mErrorPopup = new PopupWindow(words, (int) (200 * dp + 0.5f), (int) (50 * dp + 0.5f));
            mErrorPopup.setFocusable(false);
            mErrorPopup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        }
        sizeError();
        ((TextView) mErrorPopup.getContentView()).setText(mError);
        if (mErrorPopup.isShowing()) mErrorPopup.update(this, errorX(), errorY(), mErrorPopup.getWidth(), mErrorPopup.getHeight());
        else mErrorPopup.showAsDropDown(this, errorX(), errorY(), Gravity.TOP | Gravity.LEFT);
    }
    private void sizeError() {
        TextView words = (TextView) mErrorPopup.getContentView();
        Layout l = StaticLayout.Builder.obtain(mError, 0, mError.length(), words.getPaint(), getResources().getDimensionPixelSize(megler.IR.dimen.textview_error_popup_default_width)).build();
        float w = 0;
        for (int i = 0; i < l.getLineCount(); i++) w = Math.max(w, l.getLineWidth(i));
        mErrorPopup.setWidth((int) Math.ceil(w) + words.getPaddingLeft() + words.getPaddingRight());
        mErrorPopup.setHeight(l.getHeight() + words.getPaddingTop() + words.getPaddingBottom());
    }
    /* Its point, 25 dp from its right edge, under the icon's middle; and its top 2 dp above the icon's bottom. */
    private int errorX() {
        return getWidth() - mErrorPopup.getWidth() - getPaddingRight() - (mErrorIcon != null ? dw(2) : 0) / 2 + (int) (25 * getResources().getDisplayMetrics().density + 0.5f);
    }
    private int errorY() {
        int top = getCompoundPaddingTop(), h = mErrorIcon != null ? dh(2) : 0;
        return top + (getHeight() - top - getCompoundPaddingBottom() - h) / 2 + h - getHeight() - (int) (2 * getResources().getDisplayMetrics().density + 0.5f);
    }
    private void hideError() {
        if (mErrorPopup != null && mErrorPopup.isShowing()) mErrorPopup.dismiss();
        mErrorOnceAttached = false;
    }
    /** Before something is typed, and after it: an error that nobody has said since is over. */
    public void resetErrorChangedFlag() { mErrorChanged = false; }
    public void hideErrorIfUnchanged() { if (mError != null && !mErrorChanged) setError(null, null); }
    @Override protected boolean setFrame(int l, int t, int r, int b) {
        boolean changed = super.setFrame(l, t, r, b);
        if (mErrorPopup != null && mErrorPopup.isShowing() && mError != null) showError();
        return changed;
    }
    public final void setTransformationMethod(TransformationMethod m) { if (m == mTransformation) return; mTransformation = m; setText(mText, mBufferType); }
    public final TransformationMethod getTransformationMethod() { return mTransformation; }
    /* One that may make the text longer (capitals: a sharp s) is told whether it can, as Android's: not where the text is edited or selected in. */
    private CharSequence transformed(CharSequence text) {
        if (mTransformation == null) return text;
        if (mTransformation instanceof TransformationMethod2) ((TransformationMethod2) mTransformation).setLengthChangesAllowed(!mTextIsSelectable && !(text instanceof Editable));
        final CharSequence t = mTransformation.getTransformation(text, this);
        return t == null ? text : t;
    }
    public final void setMovementMethod(MovementMethod m) {
        if (mMovement != m) {
            mMovement = m;
            // As Android's: a text that has spans already keeps its cursor or selection, and a text that nothing moves in and nobody types
            // into is no button (fixFocusableAndClickableSettings): the taps it would take are its row's.
            if (m != null && !(mText instanceof Spannable)) setText(mText, BufferType.SPANNABLE);
            fixFocusableAndClickableSettings();
        }
    }
    private void fixFocusableAndClickableSettings() {
        boolean takes = mMovement != null || mKeyListener != null;
        setFocusable(takes ? FOCUSABLE : FOCUSABLE_AUTO);
        setClickable(takes);
        setLongClickable(takes);
    }
    public final MovementMethod getMovementMethod() { return mMovement; }
    public final void setLinksClickable(boolean w) { mLinksClickable = w; }
    public final boolean getLinksClickable() { return mLinksClickable; }
    public final void setAutoLinkMask(int m) { mAutoLinkMask = m; }
    public final int getAutoLinkMask() { return mAutoLinkMask; }
    public android.text.style.URLSpan[] getUrls() { return mText instanceof Spanned ? ((Spanned) mText).getSpans(0, mText.length(), android.text.style.URLSpan.class) : new android.text.style.URLSpan[0]; }
    public void setKeyListener(KeyListener k) {
        mKeyListener = k;
        if (k != null && !(mText instanceof Editable)) setText(mText, BufferType.EDITABLE);
        if (mText instanceof Editable) filter((Editable) mText);
        fixFocusableAndClickableSettings();
        mInputType = k != null ? k.getInputType() : EditorInfo.TYPE_NULL;
        if ((mInputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT)
            mInputType = mSingleLine ? mInputType & ~EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE : mInputType | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE;
        megler.InputMethods.restart(this);
    }
    public final KeyListener getKeyListener() { return mKeyListener; }
    public void setFilters(InputFilter[] f) { if (f == null) throw new IllegalArgumentException(); mFilters = f; if (mText instanceof Editable) filter((Editable) mText); }
    private static final Spanned NOTHING = new SpannedString("");
    /* What edits of the text go through: the view's filters, and who types into it -- a field of digits takes nothing else, pasted neither. */
    private void filter(Editable t) {
        InputFilter[] f = mFilters;
        if (mKeyListener instanceof InputFilter) {
            f = java.util.Arrays.copyOf(f, f.length + 1);
            f[f.length - 1] = (InputFilter) mKeyListener;
        }
        t.setFilters(f);
    }
    public InputFilter[] getFilters() { return mFilters; }
    /* Nothing changes when the view already is, or is not, selectable, as on Android (its Editor's flag is compared first):
       Viber's boxes of an activation code, EditTexts, are each told setTextIsSelectable(false), which left them neither
       focusable nor clickable -- a tap of one took no focus and brought no keyboard. */
    public void setTextIsSelectable(boolean s) {
        if (s == mTextIsSelectable) return;
        mTextIsSelectable = s;
        setFocusableInTouchMode(s);
        setFocusable(FOCUSABLE_AUTO);
        setClickable(s);
        setLongClickable(s);
        setMovementMethod(s ? ArrowKeyMovementMethod.getInstance() : null);
        setText(mText, s ? BufferType.SPANNABLE : BufferType.NORMAL);
    }
    public boolean isTextSelectable() { return mTextIsSelectable; }
    public boolean isTextEditable() { return mText instanceof Editable && onCheckIsTextEditor() && isEnabled(); }
    /* As Android's: a hand over a link in the text, a beam over text that is edited or can be selected. */
    @Override public android.view.PointerIcon onResolvePointerIcon(MotionEvent e, int index) {
        if (mText instanceof Spannable && mLinksClickable) {
            final int at = getOffsetForPosition(e.getX(index), e.getY(index));
            if (at >= 0 && ((Spannable) mText).getSpans(at, at, android.text.style.ClickableSpan.class).length > 0)
                return android.view.PointerIcon.getSystemIcon(getContext(), android.view.PointerIcon.TYPE_HAND);
        }
        if (isTextSelectable() || isTextEditable()) return android.view.PointerIcon.getSystemIcon(getContext(), android.view.PointerIcon.TYPE_TEXT);
        return super.onResolvePointerIcon(e, index);
    }
    public void setFreezesText(boolean f) { mFreezesText = f; }
    public boolean getFreezesText() { return mFreezesText; }
    /* Who makes the text its own, an app's own kinds of it too; and the text made anew by them. */
    private Spannable.Factory mSpannableFactory = Spannable.Factory.getInstance();
    private Editable.Factory mEditableFactory = Editable.Factory.getInstance();
    public final void setSpannableFactory(Spannable.Factory f) { mSpannableFactory = f; setText(mText); }
    public final void setEditableFactory(Editable.Factory f) { mEditableFactory = f; setText(mText); }

    // ---- selection
    public int getSelectionStart() { return Selection.getSelectionStart(mText); }
    public int getSelectionEnd() { return Selection.getSelectionEnd(mText); }
    public boolean hasSelection() { int s = getSelectionStart(), e = getSelectionEnd(); return s >= 0 && s != e; }
    public void setSelection(int start, int stop) { if (mText instanceof Spannable) Selection.setSelection((Spannable) mText, start, stop); else throw new IllegalStateException("not spannable"); }
    public void setSelection(int index) { setSelection(index, index); }
    public void selectAll() { if (mText instanceof Spannable) Selection.selectAll((Spannable) mText); }
    public void extendSelection(int index) { if (mText instanceof Spannable) Selection.extendSelection((Spannable) mText, index); }
    public void setSelectAllOnFocus(boolean s) { mSelectAllOnFocus = s; }
    public void setCursorVisible(boolean v) { mCursorVisible = v; invalidate(); }
    public boolean isCursorVisible() { return mCursorVisible; }
    public int getOffsetForPosition(float x, float y) {
        Layout l = currentLayout();
        if (l == null) return -1;
        // (As Android's: within what the view shows of the text; past its edge a finger means the text at the edge.)
        x = Math.min(getWidth() - getTotalPaddingRight() - 1, Math.max(0, x - getTotalPaddingLeft())) + getScrollX();
        y = Math.min(getHeight() - getTotalPaddingBottom() - 1, Math.max(0, y - getTotalPaddingTop())) + getScrollY();
        return l.getOffsetForHorizontal(l.getLineForVertical((int) y), x);
    }

    // ---- lines and sizes
    public void setSingleLine() { setSingleLine(true); }
    public void setSingleLine(boolean s) { if (s) mInputType &= ~EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE; else if ((mInputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT) mInputType |= EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE; applySingleLine(s, true); }
    private void applySingleLine(boolean single, boolean applyTransformation) {
        mSingleLine = single;
        if (single) { setLines(1); setHorizontallyScrolling(true); if (applyTransformation) setTransformationMethod(SingleLineTransformationMethod.getInstance()); }
        else { setMaxLines(Integer.MAX_VALUE); setMinLines(0); setHorizontallyScrolling(false); if (applyTransformation && mTransformation instanceof SingleLineTransformationMethod) setTransformationMethod(null); }
    }
    public boolean isSingleLine() { return mSingleLine; }
    public void setHorizontallyScrolling(boolean w) { mHorizontallyScrolling = w; relayout(); }
    public boolean isHorizontallyScrollable() { return mHorizontallyScrolling; }
    public void setLines(int n) { mMaxLines = mMinLines = n; mMaxMode = mMinMode = LINES; relayout(); }
    public void setMaxLines(int n) { mMaxLines = n; mMaxMode = LINES; relayout(); }
    public int getMaxLines() { return mMaxMode == LINES ? mMaxLines : -1; }
    public void setMinLines(int n) { mMinLines = n; mMinMode = LINES; relayout(); }
    public int getMinLines() { return mMinMode == LINES ? mMinLines : -1; }
    public void setMaxHeight(int px) { mMaximum = px; mMaxMode = PIXELS; relayout(); }
    public int getMaxHeight() { return mMaxMode == PIXELS ? mMaximum : -1; }
    public void setMinHeight(int px) { mMinimum = px; mMinMode = PIXELS; relayout(); }
    public int getMinHeight() { return mMinMode == PIXELS ? mMinimum : -1; }
    public void setHeight(int px) { mMaximum = mMinimum = px; mMaxMode = mMinMode = PIXELS; relayout(); }
    public void setMaxWidth(int px) { mMaxWidth = px; mMaxWidthMode = PIXELS; relayout(); }
    public int getMaxWidth() { return mMaxWidthMode == PIXELS ? mMaxWidth : -1; }
    public void setMinWidth(int px) { mMinWidth = px; mMinWidthMode = PIXELS; relayout(); }
    public int getMinWidth() { return mMinWidthMode == PIXELS ? mMinWidth : -1; }
    public void setWidth(int px) { mMaxWidth = mMinWidth = px; mMaxWidthMode = mMinWidthMode = PIXELS; relayout(); }
    public void setEms(int ems) { mMaxWidth = mMinWidth = ems; mMaxWidthMode = mMinWidthMode = EMS; relayout(); }
    public void setMaxEms(int ems) { mMaxWidth = ems; mMaxWidthMode = EMS; relayout(); }
    public void setMinEms(int ems) { mMinWidth = ems; mMinWidthMode = EMS; relayout(); }
    public int getMaxEms() { return mMaxWidthMode == EMS ? mMaxWidth : -1; }
    public int getMinEms() { return mMinWidthMode == EMS ? mMinWidth : -1; }
    public void setLineSpacing(float add, float mult) { mSpacingAdd = add; mSpacingMult = mult; relayout(); }
    public float getLineSpacingExtra() { return mSpacingAdd; }
    public float getLineSpacingMultiplier() { return mSpacingMult; }
    /** Lines so high: what that is more than the font's is spacing after each, as Android has it (and stays so with another size of the text). */
    public void setLineHeight(int px) {
        if (px < 0) throw new IllegalArgumentException();
        final int font = mTextPaint.getFontMetricsInt(null);
        if (px != font) setLineSpacing(px - font, 1);
    }
    public void setLineHeight(int unit, float h) { setLineHeight((int) TypedValue.applyDimension(unit, h, getResources().getDisplayMetrics())); }
    public int getLineHeight() { return Math.round(mTextPaint.getFontMetricsInt(null) * mSpacingMult + mSpacingAdd); }
    /* So far from the first line's baseline to the view's top, and from the last one's to its bottom: by the paddings, where there is more to it than the letters themselves need. */
    public void setFirstBaselineToTopHeight(int h) {
        if (h < 0) throw new IllegalArgumentException();
        final Paint.FontMetricsInt fm = mTextPaint.getFontMetricsInt();
        final int up = mIncludePad ? fm.top : fm.ascent;
        if (h > Math.abs(up)) setPadding(getPaddingLeft(), h + up, getPaddingRight(), getPaddingBottom());
    }
    public void setLastBaselineToBottomHeight(int h) {
        if (h < 0) throw new IllegalArgumentException();
        final Paint.FontMetricsInt fm = mTextPaint.getFontMetricsInt();
        final int down = mIncludePad ? fm.bottom : fm.descent;
        if (h > Math.abs(down)) setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), h - down);
    }
    public int getFirstBaselineToTopHeight() { return getPaddingTop() - mTextPaint.getFontMetricsInt().top; }
    public int getLastBaselineToBottomHeight() { return getPaddingBottom() + mTextPaint.getFontMetricsInt().bottom; }
    public void setIncludeFontPadding(boolean p) { mIncludePad = p; relayout(); }
    public boolean getIncludeFontPadding() { return mIncludePad; }
    public void setEllipsize(TextUtils.TruncateAt w) { mEllipsize = w; relayout(); }
    public TextUtils.TruncateAt getEllipsize() { return mEllipsize; }
    // ---- a line too long for its view running through it (ellipsize="marquee")
    /**
     * The text runs to the left for as long as the view has the focus or is selected, at 30 dp a second, a second copy of it coming in a third
     * of the view's width after its end; where that has come to the beginning it stands for a while, and then once more, as often as the
     * view says -- all as Android's TextView.Marquee. (The text had an ellipsis at its end instead, whatever the view was: the name of a
     * long song could not be read in a player.)
     */
    private final class Marquee implements android.view.Choreographer.FrameCallback {
        private static final int PAUSE = 1200;
        private int mLeft;                              /* times to run yet, negative for no end */
        private boolean mStarting, mRunning, mPausing;
        private long mLast;
        /* (By Android's name: apps set their own speed there.) */
        private float mPixelsPerMs = 30 * getResources().getDisplayMetrics().density / 1000;
        private float mAt, mEnd, mGhostFrom, mGhostAt, mFadeUntil, mFadeEnd;
        private void ask(long delay) {
            final android.view.Choreographer c = android.view.Choreographer.getInstance();
            c.removeFrameCallback(this);
            c.postFrameCallbackDelayed(this, delay);
        }
        void start(int times) {
            if (times == 0) { stop(); return; }
            mLeft = times;
            final int width = marqueeRoom();
            final float line = mLayout.getLineWidth(0), gap = width / 3f;
            mAt = 0;
            mGhostFrom = line - width + gap;
            mEnd = mGhostFrom + width;
            mGhostAt = line + gap;
            mFadeUntil = line + width / 6f;
            mFadeEnd = mGhostFrom + 2 * line;
            mStarting = true;
            mRunning = mPausing = false;
            invalidate();
            ask(0);
        }
        void stop() {
            mStarting = mRunning = mPausing = false;
            android.view.Choreographer.getInstance().removeFrameCallback(this);
            if (mAt != 0) { mAt = 0; invalidate(); }
        }
        @Override public void doFrame(long nanos) {
            final long now = nanos / 1000000;
            if (mPausing) { mPausing = false; start(mLeft > 0 ? mLeft - 1 : mLeft); return; }
            if (mStarting) { mStarting = false; mRunning = true; mLast = now; }
            /* (Not on: whoever makes the view seen again, or gives it the focus, starts it anew.) */
            if (!mRunning || !isAggregatedVisible() || !isFocused() && !isSelected()) return;
            mAt += (now - mLast) * mPixelsPerMs;
            mLast = now;
            if (mAt > mEnd) { mAt = mEnd; mPausing = true; ask(PAUSE); } else ask(0);
            invalidate();
        }
    }
    private Marquee mMarquee;
    private int mMarqueeRepeatLimit = 3;
    private boolean mRestartMarquee;                    /* its layout is new: it starts again as the view is drawn next */
    public void setMarqueeRepeatLimit(int n) { mMarqueeRepeatLimit = n; }
    public int getMarqueeRepeatLimit() { return mMarqueeRepeatLimit; }
    private int marqueeRoom() { return getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight(); }
    private boolean marqueeGoes() { return mMarquee != null && (mMarquee.mStarting || mMarquee.mRunning); }
    /* (Private, as Android's: apps' own text views have methods of these names.) */
    private void startMarquee() {
        if (mKeyListener != null || mLayout == null || marqueeGoes() || !isAggregatedVisible() || !isFocused() && !isSelected()) return;
        final int room = marqueeRoom();
        if (mLayout.getLineCount() != 1 || room <= 0 || mLayout.getLineWidth(0) <= room) return;
        if (mMarquee == null) mMarquee = new Marquee();
        mMarquee.start(mMarqueeRepeatLimit);
    }
    private void stopMarquee() { if (marqueeGoes()) mMarquee.stop(); }
    private void startStopMarquee(boolean start) {
        if (mEllipsize != TextUtils.TruncateAt.MARQUEE) return;
        if (start) startMarquee(); else stopMarquee();
    }
    @Override public void onWindowFocusChanged(boolean focused) { super.onWindowFocusChanged(focused); startStopMarquee(focused); }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); startStopMarquee(visible); }
    @Override public void setSelected(boolean selected) {
        final boolean was = isSelected();
        super.setSelected(selected);
        if (selected != was) startStopMarquee(selected);
    }
    /* How strongly the line fades out at the view's sides, where it does (an XML's marquee): as far as it goes on there. */
    private float fading(float beyond) { final int length = getHorizontalFadingEdgeLength(); return length == 0 ? 0 : Math.min(1, Math.abs(beyond) / length); }
    @Override protected float getLeftFadingEdgeStrength() {
        if (mEllipsize == TextUtils.TruncateAt.MARQUEE && marqueeGoes()) return mMarquee.mAt <= mMarquee.mFadeUntil ? fading(mMarquee.mAt) : 0;
        if (getLineCount() != 1) return super.getLeftFadingEdgeStrength();
        final float beyond = getScrollX() - getLayout().getLineLeft(0);
        return beyond < 0 ? 0 : fading(beyond);
    }
    @Override protected float getRightFadingEdgeStrength() {
        if (mEllipsize == TextUtils.TruncateAt.MARQUEE && marqueeGoes()) return fading(mMarquee.mFadeEnd - mMarquee.mAt);
        if (getLineCount() != 1) return super.getRightFadingEdgeStrength();
        final float beyond = getLayout().getLineRight(0) - getScrollX() - marqueeRoom();
        return beyond < 0 ? 0 : fading(beyond);
    }
    /* What fades is the text, not the drawables beside it nor what is over and under it; and its shadow, which goes beyond the paddings. */
    @Override protected int getFadeTop(boolean beyond) { return mLayout == null ? 0 : getExtendedPaddingTop() + verticalOffset() + (beyond ? getTopPaddingOffset() : 0); }
    @Override protected int getFadeHeight(boolean beyond) { return mLayout == null ? 0 : mLayout.getHeight(); }
    @Override protected boolean isPaddingOffsetRequired() { return mShadowRadius != 0 || mDrawables[0] != null || mDrawables[1] != null || mDrawables[2] != null || mDrawables[3] != null; }
    @Override protected int getLeftPaddingOffset() { return getCompoundPaddingLeft() - getPaddingLeft() + (int) Math.min(0, mShadowDx - mShadowRadius); }
    @Override protected int getTopPaddingOffset() { return (int) Math.min(0, mShadowDy - mShadowRadius); }
    @Override protected int getBottomPaddingOffset() { return (int) Math.max(0, mShadowDy + mShadowRadius); }
    @Override protected int getRightPaddingOffset() { return getPaddingRight() - getCompoundPaddingRight() + (int) Math.max(0, mShadowDx + mShadowRadius); }
    public void setBreakStrategy(int s) { mBreakStrategy = s; }
    public int getBreakStrategy() { return mBreakStrategy; }
    public void setHyphenationFrequency(int f) { mHyphenation = f; }
    public int getHyphenationFrequency() { return mHyphenation; }
    public void setJustificationMode(int m) { mJustification = m; }
    public int getJustificationMode() { return mJustification; }
    public void setLineBreakStyle(int s) {}
    public void setLineBreakWordStyle(int s) {}
    /* The locales the text is in are the paint's, as Android's, whose defaults they are till an app says others. */
    public void setTextLocale(Locale l) { mTextPaint.setTextLocale(l); }
    public Locale getTextLocale() { return mTextPaint.getTextLocale(); }
    public void setTextLocales(android.os.LocaleList l) { mTextPaint.setTextLocales(l); }
    public android.os.LocaleList getTextLocales() { return mTextPaint.getTextLocales(); }
    public void setAutoSizeTextTypeWithDefaults(int t) {
        if (!supportsAutoSizeText()) return;
        if (t != AUTO_SIZE_TEXT_TYPE_NONE && t != AUTO_SIZE_TEXT_TYPE_UNIFORM) throw new IllegalArgumentException("Unknown auto-size text type: " + t);
        mAutoSizeType = t;
        if (t == AUTO_SIZE_TEXT_TYPE_UNIFORM) setAutoSizeRangePx(-1, -1, -1); else { mAutoSizes = null; mAutoMin = mAutoMax = mAutoStep = -1; }
        relayout();
    }
    public void setAutoSizeTextTypeUniformWithConfiguration(int min, int max, int step, int unit) {
        if (!supportsAutoSizeText()) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float mn = TypedValue.applyDimension(unit, min, dm), mx = TypedValue.applyDimension(unit, max, dm), st = TypedValue.applyDimension(unit, step, dm);
        if (mn <= 0 || mx <= mn || st <= 0) throw new IllegalArgumentException("invalid autosize configuration: " + min + ".." + max + " step " + step);
        mAutoSizeType = AUTO_SIZE_TEXT_TYPE_UNIFORM; setAutoSizeRangePx(mn, mx, st); relayout();
    }
    public void setAutoSizeTextTypeUniformWithPresetSizes(int[] sizes, int unit) {
        if (!supportsAutoSizeText()) return;
        if (sizes.length == 0) {        /* (none: from the range it has) */
            mAutoSizeType = AUTO_SIZE_TEXT_TYPE_UNIFORM;
            setAutoSizeRangePx(mAutoMin, mAutoMax, mAutoStep);
            relayout();
            return;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int[] px = new int[sizes.length];
        for (int i = 0; i < sizes.length; i++) px[i] = Math.round(TypedValue.applyDimension(unit, sizes[i], dm));
        mAutoSizeType = AUTO_SIZE_TEXT_TYPE_UNIFORM; setAutoSizePresetsPx(px); relayout();
    }
    /* Android's defaults: 12sp to 112sp in 1px steps */
    private void setAutoSizeRangePx(float min, float max, float step) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        if (min <= 0) min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, dm);
        if (max <= 0) max = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 112, dm);
        if (step <= 0) step = 1;
        if (max < min) max = min;
        mAutoMin = min; mAutoMax = max; mAutoStep = step;
        int n = (int) Math.floor((max - min) / step) + 1;
        mAutoSizes = new int[n];
        for (int i = 0; i < n; i++) mAutoSizes[i] = Math.round(min + i * step);
    }
    private void setAutoSizePresetsPx(int[] px) {
        java.util.TreeSet<Integer> set = new java.util.TreeSet<>();
        for (int v : px) if (v > 0) set.add(v);
        mAutoSizes = new int[set.size()]; int i = 0; for (int v : set) mAutoSizes[i++] = v;
        if (mAutoSizes.length > 0) { mAutoMin = mAutoSizes[0]; mAutoMax = mAutoSizes[mAutoSizes.length - 1]; mAutoStep = -1; }
    }
    /* the largest size whose layout fits the box (and the line limit), as TextView.findLargestTextSizeWhichFits */
    private void autoSizeText(int availW, int availH) {
        if (mAutoSizeType != AUTO_SIZE_TEXT_TYPE_UNIFORM || mAutoSizes == null || mAutoSizes.length == 0 || availW <= 0 || availH <= 0 || mTransformed == null) return;
        float orig = mTextPaint.getTextSize();
        final int room = mHorizontallyScrolling ? 1024 * 1024 : availW;     /* (one that scrolls sideways has room for any line) */
        int lo = 0, hi = mAutoSizes.length - 1, best = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            mTextPaint.setTextSize(mAutoSizes[mid]);
            if (fits(room, availH)) { best = mid; lo = mid + 1; } else hi = mid - 1;
        }
        float size = mAutoSizes[best];
        mTextPaint.setTextSize(size);
        if (size != orig || mLayout == null || mLayout.getWidth() != availW) { makeTextLayout(availW); if (size != orig) mHintLayout = null; }
    }
    private boolean fits(int availW, int availH) {
        CharSequence t = mTransformed;
        Layout l = StaticLayout.Builder.obtain(t, 0, t.length(), mTextPaint, availW).setAlignment(alignment()).setLineSpacing(mSpacingAdd, mSpacingMult).setIncludePad(mIncludePad).build();
        int max = mMaxMode == LINES ? mMaxLines : -1;
        if (max != -1 && max != Integer.MAX_VALUE && (l.getLineCount() > max || l.getLineEnd(l.getLineCount() - 1) != t.length())) return false;
        if (max == 1 && Layout.getDesiredWidth(t, mTextPaint) > availW) return false;
        return l.getHeight() <= availH;
    }
    public int getAutoSizeTextType() { return mAutoSizeType; }
    public void setGravity(int g) {
        if ((g & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == 0) g |= Gravity.START;
        if ((g & Gravity.VERTICAL_GRAVITY_MASK) == 0) g |= Gravity.TOP;
        if (g != mGravity) { mGravity = g; relayout(); }
    }
    public int getGravity() { return mGravity; }
    public final Layout getLayout() { return currentLayout(); }
    public final Layout getHintLayout() { return mHintLayout; }
    public int getLineCount() { Layout l = currentLayout(); return l != null ? l.getLineCount() : 0; }
    public int getLineBounds(int line, Rect bounds) { Layout l = currentLayout(); if (l == null) { if (bounds != null) bounds.set(0, 0, 0, 0); return 0; } int b = l.getLineBounds(line, bounds); int dx = getTotalPaddingLeft(), dy = getTotalPaddingTop() + verticalOffset(); if (bounds != null) bounds.offset(dx, dy); return b + dy; }
    @Override public int getBaseline() { Layout l = currentLayout(); if (l == null) return super.getBaseline(); return getExtendedPaddingTop() + verticalOffset() + l.getLineBaseline(0); }

    // ---- compound drawables
    public void setCompoundDrawables(Drawable l, Drawable t, Drawable r, Drawable b) {
        Drawable[] d = { l, t, r, b };
        for (Drawable o : mDrawables) if (o != null) o.setCallback(null);
        for (Drawable x : d) if (x != null) { x.setCallback(this); if (x.isStateful()) x.setState(getDrawableState()); }
        mDrawables = d;
        if (mErrorIcon != null) { mBehindError = r; d[2] = mErrorIcon; mErrorIcon.setCallback(this); }
        applyDrawableTint();
        relayout();
    }
    public void setCompoundDrawablesWithIntrinsicBounds(Drawable l, Drawable t, Drawable r, Drawable b) {
        for (Drawable d : new Drawable[] { l, t, r, b }) if (d != null) d.setBounds(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        setCompoundDrawables(l, t, r, b);
    }
    public void setCompoundDrawablesWithIntrinsicBounds(int l, int t, int r, int b) {
        Context c = getContext();
        setCompoundDrawablesWithIntrinsicBounds(l != 0 ? c.getDrawable(l) : null, t != 0 ? c.getDrawable(t) : null, r != 0 ? c.getDrawable(r) : null, b != 0 ? c.getDrawable(b) : null);
    }
    public void setCompoundDrawablesRelative(Drawable s, Drawable t, Drawable e, Drawable b) { setCompoundDrawables(s, t, e, b); }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(Drawable s, Drawable t, Drawable e, Drawable b) { setCompoundDrawablesWithIntrinsicBounds(s, t, e, b); }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(int s, int t, int e, int b) { setCompoundDrawablesWithIntrinsicBounds(s, t, e, b); }
    public Drawable[] getCompoundDrawables() { return mDrawables.clone(); }
    public Drawable[] getCompoundDrawablesRelative() { return mDrawables.clone(); }
    public void setCompoundDrawablePadding(int p) { mDrawablePadding = p; relayout(); }
    public int getCompoundDrawablePadding() { return mDrawablePadding; }
    private megler.Tint drawableTint() { if (mDrawableTint == null) mDrawableTint = new megler.Tint(); return mDrawableTint; }
    public void setCompoundDrawableTintList(ColorStateList t) { drawableTint().colours(t); applyDrawableTint(); }
    public ColorStateList getCompoundDrawableTintList() { return megler.Tint.colours(mDrawableTint); }
    public void setCompoundDrawableTintMode(PorterDuff.Mode m) { setCompoundDrawableTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getCompoundDrawableTintMode() { return megler.Tint.porterDuff(mDrawableTint); }
    public void setCompoundDrawableTintBlendMode(BlendMode m) { drawableTint().mode(m); applyDrawableTint(); }
    public BlendMode getCompoundDrawableTintBlendMode() { return megler.Tint.mode(mDrawableTint); }
    private void applyDrawableTint() {
        if (mDrawableTint == null) return;
        for (int i = 0; i < mDrawables.length; i++) mDrawables[i] = megler.Tint.apply(mDrawableTint, mDrawables[i], getDrawableState());
        invalidate();
    }
    /* called from View's constructor too (a tinted background invalidates itself) before this class's fields are set */
    @Override protected boolean verifyDrawable(Drawable who) { if (mDrawables != null) for (Drawable d : mDrawables) if (d == who) return true; return super.verifyDrawable(who); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mDrawables != null) for (Drawable d : mDrawables) if (d != null) d.jumpToCurrentState(); }
    private int dw(int i) { Drawable d = mDrawables[i]; return d == null ? 0 : d.getBounds().width(); }
    private int dh(int i) { Drawable d = mDrawables[i]; return d == null ? 0 : d.getBounds().height(); }
    public int getCompoundPaddingLeft() { return getPaddingLeft() + (mDrawables[0] != null ? dw(0) + mDrawablePadding : 0); }
    public int getCompoundPaddingRight() { return getPaddingRight() + (mDrawables[2] != null ? dw(2) + mDrawablePadding : 0); }
    public int getCompoundPaddingTop() { return getPaddingTop() + (mDrawables[1] != null ? dh(1) + mDrawablePadding : 0); }
    public int getCompoundPaddingBottom() { return getPaddingBottom() + (mDrawables[3] != null ? dh(3) + mDrawablePadding : 0); }
    public int getCompoundPaddingStart() { return getCompoundPaddingLeft(); }
    public int getCompoundPaddingEnd() { return getCompoundPaddingRight(); }
    /* (With what a view that shows no more than so many lines of its text keeps clear of the others, which are laid out below: Android's.) */
    public int getExtendedPaddingTop() { return getCompoundPaddingTop() + beyondLines(true); }
    public int getExtendedPaddingBottom() { return getCompoundPaddingBottom() + beyondLines(false); }
    private int beyondLines(boolean top) {
        if (mMaxMode != LINES || mLayout == null || mLayout.getLineCount() <= mMaxLines) return 0;
        int room = getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom() - mLayout.getLineTop(mMaxLines), g = mGravity & Gravity.VERTICAL_GRAVITY_MASK;
        if (room <= 0 || g == (top ? Gravity.TOP : Gravity.BOTTOM)) return 0;
        return g == (top ? Gravity.BOTTOM : Gravity.TOP) ? room : room / 2;
    }
    public int getTotalPaddingLeft() { return getCompoundPaddingLeft(); }
    public int getTotalPaddingRight() { return getCompoundPaddingRight(); }
    public int getTotalPaddingStart() { return getCompoundPaddingLeft(); }
    public int getTotalPaddingEnd() { return getCompoundPaddingRight(); }
    public int getTotalPaddingTop() { return getExtendedPaddingTop() + verticalOffset(); }
    public int getTotalPaddingBottom() { return getExtendedPaddingBottom() + bottomVerticalOffset(); }

    // ---- layout
    private void relayout() { mLayoutDirty = true; mLayoutDirtyOther = true; mHintLayout = null; requestLayout(); invalidate(); }
    /** The text changed (an edit, a text set): its layout is made again when it is asked for (currentLayout()), else at the next measure. */
    private void relayoutText() { mLayoutDirty = true; mLayoutStale = true; requestLayout(); invalidate(); }
    /**
     * The layout of the text as it is now, as Android's is between two measures: made again at the width it was made for
     * where the text changed since (an EditText's DynamicLayout reflows within the edit, before the watchers hear of it;
     * setText makes a new one at once where the view's width is fixed). The next measure leaves it be unless something
     * besides the text asks for another, or the width is another.
     */
    private Layout currentLayout() {
        if (mLayoutStale && mLayout != null && mLayoutWidth >= 0) {
            mLayout = makeLayout(mTransformed, mLayoutWidth, false);
            mLayoutStale = false;
            if (!mLayoutDirtyOther) mLayoutDirty = false;
        }
        return mLayout;
    }
    /** The text's layout made for this width: what the next measure would make, and what currentLayout() makes again. */
    private void makeTextLayout(int width) {
        stopMarquee();
        mRestartMarquee = true;
        mLayout = makeLayout(mTransformed, width, false);
        mLayoutWidth = width;
        mLayoutDirty = mLayoutStale = mLayoutDirtyOther = false;
    }
    /** How the layout is ellipsized: as Android's makeNewLayout (shouldEllipsize), never while the text is editable (it has a
        key listener) -- Chrome's address bar asks END of an EditText -- and not where it is to run through the view: whole then. */
    private TextUtils.TruncateAt ellipsized() {
        if (mEllipsize == null || mKeyListener != null) return null;
        return mEllipsize == TextUtils.TruncateAt.MARQUEE ? null : mEllipsize;
    }
    private int desiredWidth(CharSequence t) { return t == null ? 0 : (int) Math.ceil(Layout.getDesiredWidth(t, mTextPaint)); }
    private Layout makeLayout(CharSequence text, int width, boolean hint) {
        if (width < 0) width = 0;
        int max = mMaxMode == LINES ? mMaxLines : Integer.MAX_VALUE;
        TextUtils.TruncateAt ell = ellipsized();
        Layout.Alignment align = alignment();
        boolean single = mSingleLine || max == 1;
        // A view that scrolls horizontally is laid out as wide as its text whether it has one line or more, as Android's
        // makeNewLayout does (VERY_WIDE): Chrome 158's address bar is a field of up to 5 lines (setSingleLine(false),
        // setMaxLines) that scrolls horizontally while it shows the page's address, and a long address took two lines here.
        int w = mHorizontallyScrolling && ell == null ? Math.max(width, desiredWidth(text)) : width;
        StaticLayout.Builder b = StaticLayout.Builder.obtain(text, 0, text.length(), mTextPaint, Math.max(0, w)).setAlignment(align).setLineSpacing(mSpacingAdd, mSpacingMult).setIncludePad(mIncludePad);
        if (ell != null && (single || max < Integer.MAX_VALUE)) b.setEllipsize(ell).setEllipsizedWidth(width).setMaxLines(max);
        else if (max < Integer.MAX_VALUE) b.setMaxLines(max);
        return b.build();
    }
    private Layout.Alignment alignment() {
        int ta = getTextAlignment();
        if (ta == TEXT_ALIGNMENT_CENTER) return Layout.Alignment.ALIGN_CENTER;
        if (ta == TEXT_ALIGNMENT_TEXT_END || ta == TEXT_ALIGNMENT_VIEW_END) return Layout.Alignment.ALIGN_OPPOSITE;
        if (ta == TEXT_ALIGNMENT_TEXT_START || ta == TEXT_ALIGNMENT_VIEW_START) return Layout.Alignment.ALIGN_NORMAL;
        int h = Gravity.getAbsoluteGravity(mGravity, 0) & Gravity.HORIZONTAL_GRAVITY_MASK;
        return h == Gravity.CENTER_HORIZONTAL ? Layout.Alignment.ALIGN_CENTER : h == Gravity.RIGHT ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
    }
    @Override protected void onMeasure(int ws, int hs) {
        int wm = MeasureSpec.getMode(ws), hm = MeasureSpec.getMode(hs), wsz = MeasureSpec.getSize(ws), hsz = MeasureSpec.getSize(hs);
        int padH = getCompoundPaddingLeft() + getCompoundPaddingRight(), padV = getCompoundPaddingTop() + getCompoundPaddingBottom();
        int width;
        if (wm == MeasureSpec.EXACTLY) width = wsz;
        else {
            /* (The hint counts whether it is seen or not, here and in the height: a field is no smaller for being typed into.) */
            int des = Math.max(desiredWidth(mTransformed), mHint != null ? desiredWidth(mHint) : 0);
            width = des + padH;
            if (mMaxWidthMode == EMS) width = Math.min(width, mMaxWidth * getLineHeight() + padH); else width = Math.min(width, mMaxWidth);
            if (mMinWidthMode == EMS) width = Math.max(width, mMinWidth * getLineHeight() + padH); else width = Math.max(width, mMinWidth);
            width = Math.max(width, getSuggestedMinimumWidth());
            if (mDrawables[1] != null) width = Math.max(width, dw(1) + getPaddingLeft() + getPaddingRight());
            if (mDrawables[3] != null) width = Math.max(width, dw(3) + getPaddingLeft() + getPaddingRight());
            if (wm == MeasureSpec.AT_MOST) width = Math.min(wsz, width);
        }
        int avail = width - padH;
        /* (Where the text scrolls sideways its layout is as wide as it is, if that is more than was asked for: good for any narrower view. One
           that was not is made anew, or a text in its middle would be in the middle of what the view was before.) */
        final int made = mLayout == null ? -1 : mLayout.getWidth();
        if (mLayoutDirty || made != avail && !(mHorizontallyScrolling && ellipsized() == null && made > mLayoutWidth && made >= avail)) makeTextLayout(avail);
        if (mHint != null && (mHintLayout == null || mHintLayoutWidth != avail)) { mHintLayout = makeLayout(mHint, avail, true); mHintLayoutWidth = avail; }
        int height;
        if (hm == MeasureSpec.EXACTLY) height = hsz;
        else {
            height = Math.max(desiredHeight(mLayout, true), desiredHeight(mHintLayout, mEllipsize != null));
            if (hm == MeasureSpec.AT_MOST) height = Math.min(hsz, height);
        }
        setMeasuredDimension(width, height);
        autoSizeText(width - padH, height - padV);
        /* (Where the text can be out of the view, the next frame looks at it.) */
        int room = height - padV;
        if (mMaxMode == LINES && mLayout.getLineCount() > mMaxLines) room = Math.min(room, mLayout.getLineTop(mMaxLines));
        if (mMovement != null || mLayout.getWidth() > avail || mLayout.getHeight() > room) registerForPreDraw();
        else scrollTo(0, 0);
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (mDeferScroll < 0) return;
        int at = mDeferScroll;
        mDeferScroll = -1;
        bringPointIntoView(Math.min(at, mText.length()));
    }

    // ---- scrolling to the cursor
    private void registerForPreDraw() {
        if (mPreDrawRegistered) return;
        getViewTreeObserver().addOnPreDrawListener(this);
        mPreDrawRegistered = true;
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mPreDrawDetached) { getViewTreeObserver().addOnPreDrawListener(this); mPreDrawDetached = false; }
        if (mErrorOnceAttached) { mErrorOnceAttached = false; if (mError != null) showError(); }
    }
    /** Before a frame, once after what may have moved the text or its cursor: that is brought into the view, or the text's beginning. */
    public boolean onPreDraw() {
        if (mLayout == null) makeTextLayout(Math.max(0, textWidth()));
        if (currentLayout() != null) {
            if (mMovement == null) bringTextIntoView();
            else {
                int cursor = getSelectionEnd();
                if (cursor < 0 && (mGravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM) cursor = mText.length();
                if (cursor >= 0) bringPointIntoView(cursor);
            }
        }
        getViewTreeObserver().removeOnPreDrawListener(this);
        mPreDrawRegistered = mPreDrawDetached = false;
        return true;
    }
    private Layout shownLayout() { return mText.length() == 0 && mHint != null ? mHintLayout : currentLayout(); }
    private int textWidth() { return getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight(); }
    private int textHeight() { return getHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom(); }
    /* 1: the line keeps its left edge, -1: its right one, 0: its middle. */
    private static int side(Layout l, int line) {
        switch (l.getParagraphAlignment(line)) {
        case ALIGN_NORMAL: return l.getParagraphDirection(line);
        case ALIGN_OPPOSITE: return -l.getParagraphDirection(line);
        case ALIGN_LEFT: return 1;
        case ALIGN_RIGHT: return -1;
        default: return 0;
        }
    }
    /** A text without a cursor: to where its first line begins, or to its last line where it lies at the bottom. */
    private boolean bringTextIntoView() {
        Layout l = shownLayout();
        if (l == null) return false;
        boolean bottom = (mGravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM;
        int line = bottom ? l.getLineCount() - 1 : 0, hspace = textWidth(), vspace = textHeight(), ht = l.getHeight(), side = side(l, line);
        int left = (int) Math.floor(l.getLineLeft(line)), right = (int) Math.ceil(l.getLineRight(line)), x;
        if (side < 0) x = right - hspace;
        else if (side == 0 && right - left < hspace) x = (right + left) / 2 - hspace / 2;
        else x = left;
        int y = bottom && ht >= vspace ? ht - vspace : 0;
        if (x == getScrollX() && y == getScrollY()) return false;
        scrollTo(x, y);
        return true;
    }
    /** The view, and what it is in, scrolled as little as shows this place of the text, with half a line's room round it where there is any. */
    public boolean bringPointIntoView(int offset) { return bringPointIntoView(offset, false); }
    /** `anyway`: the views round it are asked though the focus is not here. */
    public boolean bringPointIntoView(int offset, boolean anyway) {
        if (isLayoutRequested()) { mDeferScroll = offset; return false; }
        Layout l = shownLayout();
        if (l == null) return false;
        final int line = l.getLineForOffset(offset), side = side(l, line);
        final int x = (int) l.getPrimaryHorizontal(offset, side > 0), top = l.getLineTop(line), bottom = l.getLineTop(line + 1), ht = l.getHeight();
        final int hspace = textWidth(), vspace = textHeight();
        final int left = (int) Math.floor(l.getLineLeft(line));
        int right = (int) Math.ceil(l.getLineRight(line));
        /* (Spaces that hang over a line's end are nothing to scroll to.) */
        if (!mHorizontallyScrolling && right - left > hspace && right > x) right = Math.max(x, left + hspace);
        final int vroom = Math.min((bottom - top) / 2, vspace / 4), hroom = Math.min((bottom - top) / 2, hspace / 4);
        int hs = getScrollX(), vs = getScrollY();
        if (top - vs < vroom) vs = top - vroom;
        if (bottom - vs > vspace - vroom) vs = bottom - (vspace - vroom);
        if (ht - vs < vspace) vs = ht - vspace;
        if (vs < 0) vs = 0;
        if (side != 0) {
            if (x - hs < hroom) hs = x - hroom;
            if (x - hs > hspace - hroom) hs = x - (hspace - hroom);
            /* (No empty space at the end while there is text to show, and none at the edge the line keeps at all.) */
            if (side < 0) { if (left > hs) hs = left; if (right - hs < hspace) hs = right - hspace; }
            else { if (right - hs < hspace) hs = right - hspace; if (left > hs) hs = left; }
        } else if (right - left <= hspace) hs = left - (hspace - (right - left)) / 2;
        else if (x > right - hroom) hs = right - hspace;
        else if (x < left + hroom) hs = left;
        else if (left > hs) hs = left;
        else if (right < hs + hspace) hs = right - hspace;
        else {
            if (x - hs < hroom) hs = x - hroom;
            if (x - hs > hspace - hroom) hs = x - (hspace - hroom);
        }
        boolean changed = hs != getScrollX() || vs != getScrollY();
        if (changed) {
            int dx = hs - getScrollX(), dy = vs - getScrollY();
            if (mScroller == null) scrollTo(hs, vs);
            else {
                if (android.view.animation.AnimationUtils.currentAnimationTimeMillis() - mLastScroll > 250) {
                    mScroller.startScroll(getScrollX(), getScrollY(), dx, dy);
                    invalidate();
                } else {
                    if (!mScroller.isFinished()) mScroller.abortAnimation();
                    scrollBy(dx, dy);
                }
                mLastScroll = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
            }
        }
        if (anyway || isFocused()) {
            Rect r = new Rect(x - 2, top, x + 2, bottom);
            /* (With the paddings above the first line and below the last.) */
            r.offset(getCompoundPaddingLeft(), getExtendedPaddingTop() + ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP ? verticalOffset() : 0));
            if (line == 0) r.top -= getExtendedPaddingTop();
            if (line == l.getLineCount() - 1) r.bottom += getExtendedPaddingBottom();
            changed |= requestRectangleOnScreen(r);
        }
        return changed;
    }
    /** The cursor put to the nearest place that is seen, where a finger has scrolled it away. */
    public boolean moveCursorToVisibleOffset() {
        Layout l = currentLayout();
        int at = getSelectionStart();
        if (!(mText instanceof Spannable) || l == null || at != getSelectionEnd()) return false;
        int line = l.getLineForOffset(Math.max(0, at)), top = l.getLineTop(line), bottom = l.getLineTop(line + 1), vspace = textHeight(), room = Math.min((bottom - top) / 2, vspace / 4);
        int vs = getScrollY(), hs = getScrollX();
        if (top < vs + room) line = l.getLineForVertical(vs + room + (bottom - top));
        else if (bottom > vspace + vs - room) line = l.getLineForVertical(vspace + vs - room - (bottom - top));
        int a = l.getOffsetForHorizontal(line, hs), b = l.getOffsetForHorizontal(line, textWidth() + hs);
        int to = Math.max(Math.min(a, b), Math.min(Math.max(a, b), at));
        if (to == at) return false;
        Selection.setSelection((Spannable) mText, to);
        return true;
    }
    public void setScroller(Scroller s) { mScroller = s; }
    @Override public void computeScroll() {
        if (mScroller == null || !mScroller.computeScrollOffset()) return;
        scrollTo(mScroller.getCurrX(), mScroller.getCurrY());
        postInvalidate();
    }
    @Override protected int computeHorizontalScrollRange() {
        Layout l = currentLayout();
        if (l == null) return super.computeHorizontalScrollRange();
        return mSingleLine && (Gravity.getAbsoluteGravity(mGravity, 0) & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.LEFT ? (int) l.getLineWidth(0) : l.getWidth();
    }
    @Override protected int computeVerticalScrollRange() { Layout l = currentLayout(); return l != null ? l.getHeight() : super.computeVerticalScrollRange(); }
    @Override protected int computeVerticalScrollExtent() { return getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom(); }
    public final boolean getHorizontallyScrolling() { return mHorizontallyScrolling; }
    /** Where the cursor or the selection is, for what is looked for from here, and for the window that goes up above the keyboard. */
    @Override public void getFocusedRect(Rect r) {
        Layout l = currentLayout();
        int s = getSelectionStart(), e = getSelectionEnd();
        if (l == null || e < 0) { super.getFocusedRect(r); return; }
        if (s < 0 || s >= e) {
            int line = l.getLineForOffset(e), x = (int) l.getPrimaryHorizontal(e);
            r.set(x - 2, l.getLineTop(line), x + 2, l.getLineBottom(line));
        } else {
            int first = l.getLineForOffset(s), last = l.getLineForOffset(e);
            if (first == last) r.set((int) l.getPrimaryHorizontal(s), l.getLineTop(first), (int) l.getPrimaryHorizontal(e), l.getLineBottom(first));
            else r.set(-1, l.getLineTop(first), l.getWidth() + 1, l.getLineBottom(last));
        }
        r.offset(getCompoundPaddingLeft(), getExtendedPaddingTop() + ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP ? verticalOffset() : 0));
        r.bottom += getExtendedPaddingBottom();
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (mMovement != null && mText instanceof Spannable && currentLayout() != null) {
            try { if (mMovement.onGenericMotionEvent(this, (Spannable) mText, e)) return true; }
            catch (AbstractMethodError old) { /* (a movement method older than Android 3.1's) */ }
        }
        return super.onGenericMotionEvent(e);
    }
    private int mHintLayoutWidth;           /* what mHintLayout was made for */
    /** How high the view is for a layout: its lines, no more (`cap`) and no fewer than are asked for, and at least the drawables beside them. */
    private int desiredHeight(Layout l, boolean cap) {
        if (l == null) return 0;
        int h = Math.max(l.getHeight(cap), Math.max(mDrawables[0] != null ? dh(0) : 0, mDrawables[2] != null ? dh(2) : 0)) + getCompoundPaddingTop() + getCompoundPaddingBottom();
        if (mMaxMode == PIXELS) h = Math.min(h, mMaximum);
        if (mMinMode == PIXELS) h = Math.max(h, mMinimum);
        else if (l.getLineCount() < mMinLines) h += (mMinLines - l.getLineCount()) * getLineHeight();
        return Math.max(h, getSuggestedMinimumHeight());
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); }
    private int verticalOffset() {
        Layout l = mText.length() == 0 && mHintLayout != null ? mHintLayout : mLayout;
        if (l == null) return 0;
        int g = mGravity & Gravity.VERTICAL_GRAVITY_MASK;
        if (g == Gravity.TOP) return 0;
        int box = getMeasuredHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom(), th = l.getHeight();
        if (th >= box) return 0;
        return g == Gravity.BOTTOM ? box - th : (box - th) >> 1;
    }
    private int bottomVerticalOffset() {
        Layout l = mText.length() == 0 && mHintLayout != null ? mHintLayout : mLayout;
        if (l == null) return 0;
        int g = mGravity & Gravity.VERTICAL_GRAVITY_MASK;
        if (g == Gravity.BOTTOM) return 0;
        int box = getMeasuredHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom(), th = l.getHeight();
        if (th >= box) return 0;
        return g == Gravity.TOP ? box - th : (box - th) >> 1;
    }

    // ---- drawing
    @Override protected void onDraw(Canvas c) {
        if (mRestartMarquee) { mRestartMarquee = false; startStopMarquee(true); }
        int w = getWidth(), h = getHeight();
        int cl = getCompoundPaddingLeft(), cr = getCompoundPaddingRight(), ct = getCompoundPaddingTop(), cb = getCompoundPaddingBottom();
        int vspace = h - cb - ct, hspace = w - cr - cl;
        // compound drawables, centered on their side
        int sx = getScrollX(), sy = getScrollY();
        if (mDrawables[0] != null) { c.save(); c.translate(sx + getPaddingLeft(), sy + ct + (vspace - dh(0)) / 2); mDrawables[0].draw(c); c.restore(); }
        if (mDrawables[2] != null) { c.save(); c.translate(sx + w - getPaddingRight() - dw(2), sy + ct + (vspace - dh(2)) / 2); mDrawables[2].draw(c); c.restore(); }
        if (mDrawables[1] != null) { c.save(); c.translate(sx + cl + (hspace - dw(1)) / 2, sy + getPaddingTop()); mDrawables[1].draw(c); c.restore(); }
        if (mDrawables[3] != null) { c.save(); c.translate(sx + cl + (hspace - dw(3)) / 2, sy + h - getPaddingBottom() - dh(3)); mDrawables[3].draw(c); c.restore(); }
        if (mLayout == null || mLayoutDirty) { if (hspace > 0) makeTextLayout(hspace); else return; }
        Layout layout = mLayout;
        boolean hint = mText.length() == 0 && mHint != null;
        if (hint) { if (mHintLayout == null) { mHintLayout = makeLayout(mHint, hspace, true); mHintLayoutWidth = hspace; } layout = mHintLayout; }
        mTextPaint.setColor(hint ? mCurHintTextColor : mCurTextColor);
        mTextPaint.drawableState = getDrawableState();
        c.save();
        int voffset = verticalOffset();
        /*
         * The clip as Android's onDraw makes it: from the view's top while it is not scrolled, to its bottom while it is
         * scrolled to the end, not the box inside the paddings. A field whose paddings are more than its height has its text
         * drawn in them on Android: VK's sign-in field, 48 px high with 28 above and below (its row's own paddings leave it
         * no more), showed no text and no hint.
         */
        int maxScrollY = mLayout.getHeight() - vspace, et = getExtendedPaddingTop(), eb = getExtendedPaddingBottom();
        /* (And as far round it as the text's shadow goes.) */
        float around = mShadowRadius != 0 ? 1 : 0;
        c.clipRect(cl + sx + around * Math.min(0, mShadowDx - mShadowRadius), (sy == 0 ? 0 : et + sy) + around * Math.min(0, mShadowDy - mShadowRadius),
                   w - cr + sx + around * Math.max(0, mShadowDx + mShadowRadius), h + sy - (sy == maxScrollY ? 0 : eb) + around * Math.max(0, mShadowDy + mShadowRadius));
        c.translate(cl, et + voffset);
        final boolean runs = !hint && marqueeGoes() && mMarquee.mRunning;
        if (runs) c.translate(-mMarquee.mAt, 0);
        // the selection, then the text, then the cursor
        int ss = getSelectionStart(), se = getSelectionEnd();
        boolean focusedEditor = isFocused() && (mText instanceof Editable || mTextIsSelectable);
        if (focusedEditor && ss >= 0 && ss != se) {
            Path sel = new Path();
            layout.getSelectionPath(ss, se, sel);
            mHighlightPaint.setColor(mHighlightColor);
            c.drawPath(sel, mHighlightPaint);
        }
        layout.draw(c);
        if (runs && mMarquee.mAt > mMarquee.mGhostFrom) { c.translate(mMarquee.mGhostAt, 0); layout.draw(c); }
        if (focusedEditor && mCursorVisible && ss >= 0 && ss == se && isTextEditable()) {
            long t = android.os.SystemClock.uptimeMillis() - mBlinkStart;
            if ((t % 1000) < 500) {
                int line = mLayout.getLineForOffset(ss);
                float x = mLayout.getPrimaryHorizontal(ss);
                int top = mLayout.getLineTop(line), bottom = mLayout.getLineBottom(line);
                mHighlightPaint.setColor(mCursorColor != null ? mCursorColor.getDefaultColor() : accentColor());
                float cw = Math.max(2, getResources().getDisplayMetrics().density * 2);
                /* (Within the view, whole, at either end of what it shows: as Android's Editor.clampHorizontalPosition.) */
                float at = Math.max(0, x - cw / 2);
                if (at - sx >= hspace - cw) at = Math.max(sx, hspace + sx - cw); else if (Math.abs(at - sx) <= 1) at = sx;
                c.drawRect(at, top, at + cw, bottom, mHighlightPaint);
            }
            postInvalidateDelayed(500 - (t % 500));
        }
        c.restore();
    }
    private int accentColor() {
        TypedValue v = new TypedValue();
        if (getContext().getTheme().resolveAttribute(android.R.attr.colorAccent, v, true) && v.type >= TypedValue.TYPE_FIRST_INT) return v.data;
        return 0xFF1A73E8;
    }

    // ---- editing
    @Override public boolean onCheckIsTextEditor() { return mInputType != EditorInfo.TYPE_NULL && mText instanceof Editable; }
    @Override public InputConnection onCreateInputConnection(EditorInfo out) {
        if (!onCheckIsTextEditor() || !isEnabled()) return null;
        out.inputType = getInputType();
        out.imeOptions = mImeOptions;
        out.privateImeOptions = mPrivateImeOptions;
        out.actionLabel = mImeActionLabel;
        out.actionId = mImeActionId;
        out.extras = mInputExtras;
        out.hintLocales = mHintLocales;
        /* (Whether there is a field below and above this one; and an action the app has not named: on to that, or done, but a new line where Enter
           makes one.) */
        if (editor(FOCUS_DOWN)) out.imeOptions |= EditorInfo.IME_FLAG_NAVIGATE_NEXT;
        if (editor(FOCUS_UP)) out.imeOptions |= EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS;
        if ((out.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_UNSPECIFIED) {
            out.imeOptions |= (out.imeOptions & EditorInfo.IME_FLAG_NAVIGATE_NEXT) != 0 ? EditorInfo.IME_ACTION_NEXT : EditorInfo.IME_ACTION_DONE;
            if (!enterGoesOn()) out.imeOptions |= EditorInfo.IME_FLAG_NO_ENTER_ACTION;
        }
        if (isMultiline()) out.imeOptions |= EditorInfo.IME_FLAG_NO_ENTER_ACTION;
        out.hintText = mHint;
        out.initialSelStart = getSelectionStart(); out.initialSelEnd = getSelectionEnd();
        out.initialCapsMode = getInputType() & (EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS | EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS | EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES);
        return new EditableInputConnection(this);
    }
    private boolean editor(int direction) { View next = focusSearch(direction); return next != null && next != this && next.onCheckIsTextEditor(); }
    private boolean isMultiline() { return isMultilineInputType(mInputType); }
    static final class EditableInputConnection extends BaseInputConnection {
        private final TextView mView;
        EditableInputConnection(TextView v) { super(v, true); mView = v; }
        @Override public Editable getEditable() { return mView.getEditableText(); }
        @Override public boolean performContextMenuAction(int id) { return mView.onTextContextMenuItem(id); }
        @Override public boolean clearMetaKeyStates(int s) {
            Editable t = getEditable();
            if (t != null && mView.getKeyListener() != null) mView.getKeyListener().clearMetaKeyState(mView, t, s);
            return t != null;
        }
        @Override public boolean performEditorAction(int action) { mView.onEditorAction(action); return true; }
        @Override public boolean commitText(CharSequence t, int pos) {
            if (mView.getEditableText() == null) return false;
            mView.resetErrorChangedFlag();
            boolean took = super.commitText(t, pos);
            mView.hideErrorIfUnchanged();
            return took;
        }
    }
    /**
     * What the keyboard's action does, as Android's: the listener is asked first; Next and Previous take the focus on, Done closes the keyboard. Every
     * other action, and every one of a field whose app has said nothing of its keyboard, is the key Enter, pressed and let go in the field's window
     * once the app's turn is over: an app hears it as it does a keyboard's (its onKey listener was not asked, and the keyboard closed at Go, Send and
     * Search before the app had answered).
     */
    public void onEditorAction(int action) {
        if (mInputContent) {
            if (mEditorAction != null && mEditorAction.onEditorAction(this, action, null)) return;
            if (action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_PREVIOUS) {
                int way = action == EditorInfo.IME_ACTION_NEXT ? FOCUS_FORWARD : FOCUS_BACKWARD;
                View v = focusSearch(way);
                if (v != null) v.requestFocus(way);
                return;
            }
            if (action == EditorInfo.IME_ACTION_DONE) { if (isInputMethodTarget()) megler.InputMethods.hide(); return; }
        }
        megler.ViewRoot window = megler.ViewRoot.of(getRootView());
        if (window == null) return;
        long t = android.os.SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE | KeyEvent.FLAG_EDITOR_ACTION;
        window.keyFromIme(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
        window.keyFromIme(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
    }
    public void setOnEditorActionListener(OnEditorActionListener l) { mEditorAction = l; mInputContent = true; }
    /** As Android's: the kind of input says who types it, and whether the text has one line; a password is dots in letters of one width. */
    public void setInputType(int type) {
        final boolean was = isPasswordInputType(mInputType), wasSeen = isVisiblePasswordInputType(mInputType), is = isPasswordInputType(type), seen = isVisiblePasswordInputType(type);
        final KeyListener before = mKeyListener;
        mInputType = type;
        mKeyListener = listenerFor(type);
        // As Android's setKeyListenerOnly: the text made editable when the listener is another. An app's own setText that
        // sets the input type again (MAX's) gets the same listener and stops there; called each time, it never ended.
        if (mKeyListener != before && !(mText instanceof Editable)) setText(mText, BufferType.EDITABLE);
        if (mKeyListener != before) filter((Editable) mText);
        boolean dots = false;
        if (is) {
            setTransformationMethod(PasswordTransformationMethod.getInstance());
            setTypefaceFromAttrs(null, 3, Typeface.NORMAL, -1);
        } else {
            if (seen) setTypefaceFromAttrs(null, 3, Typeface.NORMAL, -1);
            else if (was || wasSeen) setTypefaceFromAttrs(null, -1, Typeface.NORMAL, -1);
            dots = (seen || was || wasSeen) && mTransformation instanceof PasswordTransformationMethod;
        }
        final boolean one = !isMultilineInputType(type);
        if (one != mSingleLine || dots) {
            applySingleLine(one, !is);
            if (dots && mTransformation instanceof PasswordTransformationMethod) setTransformationMethod(null);
        }
        megler.InputMethods.restart(this);
    }
    /* Who types a kind of input. */
    private static KeyListener listenerFor(int type) {
        switch (type & EditorInfo.TYPE_MASK_CLASS) {
        case EditorInfo.TYPE_CLASS_NUMBER: return DigitsKeyListener.getInstance((type & EditorInfo.TYPE_NUMBER_FLAG_SIGNED) != 0, (type & EditorInfo.TYPE_NUMBER_FLAG_DECIMAL) != 0);
        case EditorInfo.TYPE_CLASS_PHONE: return DialerKeyListener.getInstance();
        case EditorInfo.TYPE_CLASS_DATETIME:
            switch (type & EditorInfo.TYPE_MASK_VARIATION) {
            case EditorInfo.TYPE_DATETIME_VARIATION_DATE: return android.text.method.DateKeyListener.getInstance();
            case EditorInfo.TYPE_DATETIME_VARIATION_TIME: return android.text.method.TimeKeyListener.getInstance();
            default: return android.text.method.DateTimeKeyListener.getInstance();
            }
        default: return TextKeyListener.getInstance((type & EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT) != 0, (type & EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0 ? TextKeyListener.Capitalize.CHARACTERS
            : (type & EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS) != 0 ? TextKeyListener.Capitalize.WORDS : (type & EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0 ? TextKeyListener.Capitalize.SENTENCES : TextKeyListener.Capitalize.NONE);
        }
    }
    public void setRawInputType(int type) { mInputType = type; }
    public int getInputType() { return mInputType; }
    private static boolean isMultilineInputType(int t) {
        return (t & (EditorInfo.TYPE_MASK_CLASS | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE)) == (EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE);
    }
    private static boolean isVisiblePasswordInputType(int t) {
        return (t & (EditorInfo.TYPE_MASK_CLASS | EditorInfo.TYPE_MASK_VARIATION)) == (EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    }
    private static boolean isPasswordInputType(int t) {
        int v = t & (EditorInfo.TYPE_MASK_CLASS | EditorInfo.TYPE_MASK_VARIATION);
        return v == (EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_VARIATION_PASSWORD) || v == (EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD) || v == (EditorInfo.TYPE_CLASS_NUMBER | EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD);
    }
    public void setImeOptions(int o) { mImeOptions = o; mInputContent = true; }
    public int getImeOptions() { return mImeOptions; }
    public void setImeActionLabel(CharSequence l, int id) { mImeActionLabel = l; mImeActionId = id; mInputContent = true; }
    public CharSequence getImeActionLabel() { return mImeActionLabel; }
    public int getImeActionId() { return mImeActionId; }
    public void setPrivateImeOptions(String t) { mPrivateImeOptions = t; mInputContent = true; }
    public String getPrivateImeOptions() { return mPrivateImeOptions; }
    /** What the input method is told besides, from a resource of <extra> tags. */
    public void setInputExtras(int xml) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        final android.content.res.XmlResourceParser p = getResources().getXml(xml);
        mInputExtras = new Bundle();
        mInputContent = true;
        getResources().parseBundleExtras(p, mInputExtras);
    }
    public Bundle getInputExtras(boolean create) { if (mInputExtras == null && create) { mInputExtras = new Bundle(); mInputContent = true; } return mInputExtras; }
    /* The languages the keyboard is asked to be in; and whether it comes for the field at all: not over a calculator's own keys. */
    private android.os.LocaleList mHintLocales;
    private boolean mShowSoftInputOnFocus = true;
    public void setImeHintLocales(android.os.LocaleList l) { mHintLocales = l; mInputContent = true; }
    public android.os.LocaleList getImeHintLocales() { return mHintLocales; }
    public final void setShowSoftInputOnFocus(boolean s) { mShowSoftInputOnFocus = s; }
    public final boolean getShowSoftInputOnFocus() { return mShowSoftInputOnFocus; }
    /* The callbacks are kept and given back, as Android's: AppCompat's text views wrap the one given and unwrap the one they get
       back (TextViewCompat), and their getters answered null in 98 of 205 apps (stubaudit, 2026-11-23). TextActions asks them. */
    private ActionMode.Callback mCustomSelectionCallback, mCustomInsertionCallback;
    public void setCustomSelectionActionModeCallback(ActionMode.Callback cb) { mCustomSelectionCallback = cb; }
    public void setCustomInsertionActionModeCallback(ActionMode.Callback cb) { mCustomInsertionCallback = cb; }
    public ActionMode.Callback getCustomSelectionActionModeCallback() { return mCustomSelectionCallback; }
    public ActionMode.Callback getCustomInsertionActionModeCallback() { return mCustomInsertionCallback; }
    /* The paint's, which setFontVariationSettings sets: Material's Chip and AppCompat's text helper read it back. */
    public String getFontVariationSettings() { return mTextPaint.getFontVariationSettings(); }
    public boolean isInputMethodTarget() { return megler.InputMethods.focused() == this; }
    public void beginBatchEdit() {}
    public void endBatchEdit() {}
    public void onBeginBatchEdit() {}
    public void onEndBatchEdit() {}
    public boolean onPrivateIMECommand(String a, Bundle d) { return false; }
    private android.content.ClipboardManager clipboard() {
        return (android.content.ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
    }
    /* As it comes out of a parcel: with those of its styles that can be sent, and nothing of this view's. */
    private static CharSequence sent(CharSequence t) {
        if (!(t instanceof Spanned)) return t.toString();
        final android.os.Parcel p = android.os.Parcel.obtain();
        try {
            TextUtils.writeToParcel(t, p, 0);
            p.setDataPosition(0);
            return TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(p);
        } finally { p.recycle(); }
    }
    public boolean canCopy() {
        return isEnabled() && hasSelection() && getSelectionEnd() >= 0
                && !(mTransformation instanceof PasswordTransformationMethod) && !isPasswordInputType(mInputType);
    }
    public boolean canCut() { return isTextEditable() && canCopy(); }
    public boolean canPaste() { return isTextEditable() && clipboard().hasText(); }
    public boolean canPasteAsPlainText() { return canPaste(); }
    public boolean canSelectAllText() {
        return isEnabled() && mText instanceof Spannable && mText.length() > 0
                && Math.abs(getSelectionEnd() - getSelectionStart()) != mText.length();
    }
    public boolean onTextContextMenuItem(int id) {
        int s = Math.max(0, Math.min(getSelectionStart(), getSelectionEnd()));
        int e = Math.max(0, Math.max(getSelectionStart(), getSelectionEnd()));
        if (id == android.R.id.selectAll && canSelectText()) {
            selectAll();
        } else if (id == android.R.id.copy && canCopy() || id == android.R.id.cut && canCut()) {
            clipboard().setPrimaryClip(android.content.ClipData.newPlainText(null, sent(mTransformed.subSequence(s, e))));
            if (id == android.R.id.cut) ((Editable) mText).delete(s, e); else stopTextActionMode();
        } else if (id == android.R.id.shareText && canShare()) {
            getContext().startActivity(android.content.Intent.createChooser(new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, mText.subSequence(s, e).toString()), null));
            Selection.setSelection((Spannable) mText, e);
        } else if ((id == android.R.id.paste || id == android.R.id.pasteAsPlainText) && isTextEditable()) {
            final android.content.ClipData clip = clipboard().getPrimaryClip();
            final CharSequence had = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToStyledText(getContext()), t = id == android.R.id.paste || had == null ? had : had.toString();
            if (t == null || t.length() == 0) return false;
            // Collapse at the end first so the cursor follows the replacement.
            Selection.setSelection((Editable) mText, e);
            ((Editable) mText).replace(s, e, t);
        } else return false;
        invalidate();
        return true;
    }
    @Override public boolean onKeyShortcut(int code, KeyEvent e) {
        /* (What the text cannot do now is the window's to look at, whose menu may have the same shortcut.) */
        if (e.hasModifiers(KeyEvent.META_CTRL_ON)) switch (code) {
            case KeyEvent.KEYCODE_A: if (canSelectText()) return onTextContextMenuItem(android.R.id.selectAll); break;
            case KeyEvent.KEYCODE_Z: if (canUndo()) return onTextContextMenuItem(android.R.id.undo); break;
            case KeyEvent.KEYCODE_X: if (canCut()) return onTextContextMenuItem(android.R.id.cut); break;
            case KeyEvent.KEYCODE_C: if (canCopy()) return onTextContextMenuItem(android.R.id.copy); break;
            case KeyEvent.KEYCODE_V: if (canPaste()) return onTextContextMenuItem(android.R.id.paste); break;
            case KeyEvent.KEYCODE_Y: if (canRedo()) return onTextContextMenuItem(android.R.id.redo); break;
            default: break;
        } else if (e.hasModifiers(KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON)) switch (code) {
            case KeyEvent.KEYCODE_Z: if (canRedo()) return onTextContextMenuItem(android.R.id.redo); break;
            case KeyEvent.KEYCODE_V: if (canPaste()) return onTextContextMenuItem(android.R.id.pasteAsPlainText); break;
            default: break;
        }
        return super.onKeyShortcut(code, e);
    }
    private boolean canSelectText() {
        return mText.length() != 0 && mText instanceof Spannable && isEnabled() && mMovement != null && mMovement.canSelectArbitrarily() && (mTextIsSelectable || isTextEditable());
    }
    /*
     * The keys, as Android's TextView takes them (doKeyDown, onKeyUp). First those that ask something of the text as a whole: an editor's action,
     * cut, copy and paste. Then its key listener, which types and deletes; then its movement method, which moves the cursor or scrolls. What is left is
     * the view's (a click) and the window's (the focus): Tab, with Shift too, always. A key held down that has moved something stays the text's when
     * there is nowhere left to go (mKeyMoved), and so do a keyboard's arrow keys, which would take the focus out of a field at its end; a game
     * controller's go on to the next view.
     */
    private boolean mKeyMoved, mEnterDown;
    /** Whether the key was the text's; `many`: the event of keys that came at once (onKeyMultiple), of which `e` is one. */
    private boolean doKeyDown(int code, KeyEvent e, KeyEvent many) {
        if (!isEnabled()) return false;
        boolean first = e.getRepeatCount() == 0 && !KeyEvent.isModifierKey(code), plain = e.hasNoModifiers(), shift = e.hasModifiers(KeyEvent.META_SHIFT_ON);
        if (first) mKeyMoved = false;
        switch (code) {
        case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
            if (!plain) break;
            if (mEditorAction != null && mEditorAction.onEditorAction(this, enterAction(), e)) return mEnterDown = true;
            // The Enter an editor action stands for (onEditorAction) goes into no text, nor does one of a field of one line; the
            // focus goes on as it comes up (onKeyUp). It is no click unless the view has a click listener: a field of several
            // lines whose Enter is Search searches and takes no line end.
            if ((e.getFlags() & KeyEvent.FLAG_EDITOR_ACTION) != 0 || enterGoesOn()) return !hasOnClickListeners();
            break;
        case KeyEvent.KEYCODE_DPAD_CENTER: if (plain && enterGoesOn()) return false; break;
        case KeyEvent.KEYCODE_TAB: if (plain || shift) return false; break;
        case KeyEvent.KEYCODE_CUT: if (plain && canCut() && onTextContextMenuItem(android.R.id.cut)) return true; break;
        case KeyEvent.KEYCODE_COPY: if (plain && canCopy() && onTextContextMenuItem(android.R.id.copy)) return true; break;
        case KeyEvent.KEYCODE_PASTE: if (plain && canPaste() && onTextContextMenuItem(android.R.id.paste)) return true; break;
        case KeyEvent.KEYCODE_FORWARD_DEL: if (shift && canCut() && onTextContextMenuItem(android.R.id.cut)) return true; break;
        case KeyEvent.KEYCODE_INSERT:
            if (shift && canPaste() && onTextContextMenuItem(android.R.id.paste)) return true;
            if (e.hasModifiers(KeyEvent.META_CTRL_ON) && canCopy() && onTextContextMenuItem(android.R.id.copy)) return true;
            break;
        }
        if (mKeyListener != null && mText instanceof Editable) {
            Editable t = (Editable) mText;
            beginBatchEdit();
            boolean typed;
            try { typed = many != null ? mKeyListener.onKeyOther(this, t, many) : mKeyListener.onKeyDown(this, t, code, e); }
            finally { endBatchEdit(); }
            hideErrorIfUnchanged();
            if (typed) return true;
        }
        if (mMovement != null && mText instanceof Spannable && currentLayout() != null) {
            Spannable t = (Spannable) mText;
            if (many != null ? mMovement.onKeyOther(this, t, many) : mMovement.onKeyDown(this, t, code, e)) {
                if (first && many == null) mKeyMoved = true;
                return true;
            }
            if (e.getSource() == InputDevice.SOURCE_KEYBOARD && code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT) return true;
        }
        return mKeyMoved && !KeyEvent.isModifierKey(code);
    }
    /** Whether the text has one line: what can be typed into says so by its input type (which setInputType may have changed since the view was made). */
    private boolean oneLine() { return !isMultiline() && (mSingleLine || mKeyListener != null); }
    /** What a pressed Enter asks the editor action listener for: a field of one line its action, another nothing by name. */
    private int enterAction() { return oneLine() ? mImeOptions & EditorInfo.IME_MASK_ACTION : EditorInfo.IME_NULL; }
    /** Whether Enter goes on to the next field instead of into the text: where that has one line, or is an address or a subject. */
    private boolean enterGoesOn() {
        if (mKeyListener == null) return false;
        if (oneLine()) return true;
        int v = mInputType & EditorInfo.TYPE_MASK_VARIATION;
        return v == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_SUBJECT;
    }
    @Override public boolean onKeyDown(int code, KeyEvent e) { return doKeyDown(code, e, null) || super.onKeyDown(code, e); }
    /** Keys that come at once, as a text of characters does (KeyEvent.getCharacters). */
    @Override public boolean onKeyMultiple(int code, int times, KeyEvent e) {
        return doKeyDown(code, KeyEvent.changeAction(e, KeyEvent.ACTION_DOWN), e) || super.onKeyMultiple(code, times, e);
    }
    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (!isEnabled()) return super.onKeyUp(code, e);
        if (!KeyEvent.isModifierKey(code)) mKeyMoved = false;
        if ((code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) && e.hasNoModifiers()) {
            if (mEnterDown) {
                mEnterDown = false;
                if (mEditorAction != null && mEditorAction.onEditorAction(this, enterAction(), e)) return true;
            }
            boolean action = (e.getFlags() & KeyEvent.FLAG_EDITOR_ACTION) != 0;
            if ((action || enterGoesOn()) && !hasOnClickListeners()) {
                View next = focusSearch(FOCUS_DOWN);
                if (next != null && next.requestFocus(FOCUS_DOWN)) { super.onKeyUp(code, e); return true; }
                if (next == null && action) megler.InputMethods.hide();
            }
            return super.onKeyUp(code, e);
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER && e.hasNoModifiers()) {
            if (!hasOnClickListeners() && mMovement != null && mLayout != null && onCheckIsTextEditor() && getShowSoftInputOnFocus()) megler.InputMethods.show(this);
            return super.onKeyUp(code, e);
        }
        if (mKeyListener != null && mText instanceof Editable && mKeyListener.onKeyUp(this, (Editable) mText, code, e)) return true;
        if (mMovement != null && mText instanceof Spannable && mLayout != null && mMovement.onKeyUp(this, (Spannable) mText, code, e)) return true;
        return super.onKeyUp(code, e);
    }

    /** Whether Android has an Editor for the text, which keeps its cursor: it can be typed into, or selected. */
    private boolean hasEditor() { return mKeyListener != null || mTextIsSelectable || mSelectAllOnFocus || onCheckIsTextEditor(); }
    /* The selection was changed while the text had no focus: taking the focus keeps it. The focus came with this touch. The finger's lift is not
       the text's: after a long press that something took (mDiscardUp), or as the finger has scrolled the text (mIgnoreUp, cancelLongPress). And
       where the finger last went down, for the cursor of a text that takes the focus by it; -1 once the focus went. */
    private boolean mSelectionMoved, mTouchFocusSelected, mDiscardUp, mIgnoreUp;
    private int mTapped = -1;
    /**
     * As Android's (Editor.onFocusChanged): the cursor goes where the finger went down, the movement method has its say, and what the app selected
     * before stands; then the whole text is selected where that is asked for. The app's focus listener is told last (super): the selection it makes is
     * the one that stays.
     */
    @Override protected void onFocusChanged(boolean focused, int dir, Rect prev) {
        boolean spans = mText instanceof Spannable;
        if (focused) {
            mBlinkStart = android.os.SystemClock.uptimeMillis();
            if (spans && hasEditor()) {
                Spannable t = (Spannable) mText;
                int start = getSelectionStart(), end = getSelectionEnd();
                if (mTapped >= 0) Selection.setSelection(t, Math.min(mTapped, t.length()));
                if (mMovement != null) mMovement.onTakeFocus(this, t, dir);
                if (mSelectionMoved && start >= 0 && end >= 0) Selection.setSelection(t, start, end);
                if (mSelectAllOnFocus) selectAll();
                else if (onCheckIsTextEditor() && getSelectionStart() < 0) Selection.setSelection(t, t.length());
                mTouchFocusSelected = true;
            }
            if (mError != null) showError();
            mSelectionMoved = false;
            if (spans) MetaKeyKeyListener.resetMetaState((Spannable) mText);
        } else {
            mTapped = -1;
            if (mError != null) hideError();
            stopTextActionMode();
        }
        if (mTransformation != null) mTransformation.onFocusChanged(this, mText, focused, dir, prev);
        invalidate();
        super.onFocusChanged(focused, dir, prev);
    }
    public boolean didTouchFocusSelect() { return mTouchFocusSelected; }
    /** Also what a finger that scrolls the text calls (Touch): its lift puts no cursor and brings no keyboard. */
    @Override public void cancelLongPress() { super.cancelLongPress(); mIgnoreUp = true; }

    private float mDownX, mDownY;
    /** As Android's: the movement method has the touch, and the finger's lift in a text with the focus puts the cursor there and brings the keyboard. */
    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            mTouchFocusSelected = mIgnoreUp = false;
            // (Another button of a mouse than its first is no tap of the text: its cursor and its selection stay.)
            mDiscardUp = e.isFromSource(InputDevice.SOURCE_MOUSE) && e.getButtonState() != 0 && !e.isButtonPressed(MotionEvent.BUTTON_PRIMARY);
            final int taps = tapsWith(e);
            mDownX = e.getX();
            mDownY = e.getY();
            if (mText instanceof Spannable && hasEditor()) mTapped = getOffsetForPosition(mDownX, mDownY);
            if (taps > 1 && canSelectText() && (e.isFromSource(InputDevice.SOURCE_MOUSE) || onText(mDownX, mDownY)) && requestFocus()) {
                stopTextActionMode();
                mTookByTaps = take(taps == 2 ? WORDS : PARAGRAPHS, mTapped);
                if (mTookByTaps) return true;
            }
        } else if (mTaking != NOTHING_TAKEN || a == MotionEvent.ACTION_MOVE && drawnByMouse(e)) {
            if (a == MotionEvent.ACTION_MOVE) { takeOn(getOffsetForPosition(e.getX(), e.getY())); return true; }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                mUpAt = e.getEventTime();
                mTaking = NOTHING_TAKEN;
                /* (What a press has taken has its commands already; what taps or a mouse have gets them as they let go.) */
                if (mTookByTaps) {
                    mTookByTaps = false;
                    if (a == MotionEvent.ACTION_UP && hasSelection()) startTextActionMode();
                    return true;
                }
            }
        } else if (a == MotionEvent.ACTION_UP) mUpAt = e.getEventTime();
        else if (a == MotionEvent.ACTION_MOVE && !near(e)) mStrayed = true;
        boolean superResult = super.onTouchEvent(e);
        // The lift after a long press would take the selection from what that made or was made for.
        if (mDiscardUp && a == MotionEvent.ACTION_UP) { mDiscardUp = false; return superResult; }
        if (mMovement == null && !onCheckIsTextEditor() || !isEnabled() || !(mText instanceof Spannable) || mLayout == null) return superResult;
        boolean handled = mMovement != null && mMovement.onTouchEvent(this, (Spannable) mText, e);
        if (a == MotionEvent.ACTION_UP && !mIgnoreUp && isFocused() && (isTextEditable() || mTextIsSelectable)) {
            int at = getOffsetForPosition(e.getX(), e.getY());
            // (The links of a text that can be selected have no movement method of their own.)
            if (mLinksClickable && mAutoLinkMask != 0 && mTextIsSelectable) {
                ClickableSpan[] links = ((Spannable) mText).getSpans(at, at, ClickableSpan.class);
                if (links.length > 0) links[0].onClick(this);
            }
            if (isTextEditable() && getShowSoftInputOnFocus()) megler.InputMethods.show(this);
            stopTextActionMode();
            // (All of it was selected as the focus came: this touch leaves it so.)
            if (at >= 0 && mText.length() > 0 && !(mSelectAllOnFocus && didTouchFocusSelect())) Selection.setSelection((Spannable) mText, Math.min(at, mText.length()));
            mBlinkStart = android.os.SystemClock.uptimeMillis();   // the cursor shown at once, where it stays too
            invalidate();
            handled = true;
        }
        return handled || superResult;
    }
    @Override public boolean performClick() {
        boolean r = super.performClick();
        // (Not for the click that ends a drag of the text.)
        if (onCheckIsTextEditor() && !mIgnoreUp) { if (!isFocused()) requestFocus(); if (mShowSoftInputOnFocus) megler.InputMethods.show(this); }
        return r;
    }
    @Override public boolean performLongClick() {
        // (Where anything took it, the app's own listener too, the finger's lift is not the text's.)
        mLongClicked = true;
        try { return mDiscardUp = super.performLongClick() || longPressed(); } finally { mLongClicked = false; }
    }
    /* A mouse's right button brings what can be done with the text as a menu where it was pressed, the cursor put there or the selection kept under it (a
       long press has it over the text instead), as Android's Editor.onCreateContextMenu. */
    private boolean mLongClicked;
    private float mMenuX = Float.NaN, mMenuY = Float.NaN;
    @Override public boolean showContextMenu(float x, float y) {
        mMenuX = x;
        mMenuY = y;
        try { return super.showContextMenu(x, y); } finally { mMenuX = mMenuY = Float.NaN; }
    }
    @Override protected void onCreateContextMenu(android.view.ContextMenu menu) {
        super.onCreateContextMenu(menu);
        if (mLongClicked || Float.isNaN(mMenuX) || Float.isNaN(mMenuY) || !hasEditor() || !isEnabled()) return;
        final int at = getOffsetForPosition(mMenuX, mMenuY);
        if (at < 0) return;
        requestFocus();
        stopTextActionModeKeepingSelection();
        final int start = Math.min(getSelectionStart(), getSelectionEnd()), end = Math.max(getSelectionStart(), getSelectionEnd());
        if (mText instanceof Spannable && canSelectText() && (start == end || at < start || at > end)) Selection.setSelection((Spannable) mText, at);
        final MenuItem.OnMenuItemClickListener picked = item -> onTextContextMenuItem(item.getItemId());
        if (mText instanceof Editable) menu.add(Menu.NONE, android.R.id.cut, 4, android.R.string.cut).setAlphabeticShortcut('x').setEnabled(canCut()).setOnMenuItemClickListener(picked);
        menu.add(Menu.NONE, android.R.id.copy, 5, android.R.string.copy).setAlphabeticShortcut('c').setEnabled(canCopy()).setOnMenuItemClickListener(picked);
        if (mText instanceof Editable) menu.add(Menu.NONE, android.R.id.paste, 6, android.R.string.paste).setAlphabeticShortcut('v').setEnabled(canPaste()).setOnMenuItemClickListener(picked);
        menu.add(Menu.NONE, android.R.id.shareText, 7, megler.IR.string.share).setEnabled(canShare()).setOnMenuItemClickListener(picked);
        menu.add(Menu.NONE, android.R.id.selectAll, 8, android.R.string.selectAll).setAlphabeticShortcut('a').setEnabled(canSelectAllText()).setOnMenuItemClickListener(picked);
    }
    private boolean longPressed() {
        if (!isEnabled() || !(mText instanceof Spannable) || !(isTextEditable() || mTextIsSelectable)) return false;
        requestFocus();
        int offset = getOffsetForPosition(mDownX, mDownY);
        /* (Beside the text the press puts the cursor there. Within what is selected already its commands come back; beside it another word is taken.) */
        final boolean on = onText(mDownX, mDownY);
        boolean within = on && hasSelection() && offset >= Math.min(getSelectionStart(), getSelectionEnd()) && offset <= Math.max(getSelectionStart(), getSelectionEnd());
        if (!within) {
            stopTextActionMode();
            if (!on || !take(WORDS, offset)) Selection.setSelection((Spannable) mText, Math.max(0, offset));
        }
        invalidate();
        boolean commands = startTextActionMode();
        if (commands) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        return commands;
    }

    // ---- what a press, taps and a mouse take of the text, as Android's Editor (SelectionModifierCursorController, EditorTouchState)
    private static final int NOTHING_TAKEN = 0, LETTERS = 1, WORDS = 2, PARAGRAPHS = 3;
    /* By what the finger takes on as it moves, and what it took first, which stays taken; and whether taps or a mouse began it. */
    private int mTaking, mTookFrom, mTookTo;
    private boolean mTookByTaps;
    /* The taps one after another: how many, when the last one came and went, and whether its finger went away from there. */
    private int mTaps;
    private long mDownAt, mUpAt;
    private boolean mStrayed;
    private boolean near(MotionEvent e) {
        final float dx = e.getX() - mDownX, dy = e.getY() - mDownY;
        final int slop = ViewConfiguration.get(getContext()).getScaledDoubleTapSlop();
        return dx * dx + dy * dy < (float) slop * slop;
    }
    /* How many taps at one place this finger makes it: a second within the time for that, and a mouse's third. */
    private int tapsWith(MotionEvent e) {
        final long at = e.getEventTime(), time = ViewConfiguration.getDoubleTapTimeout();
        final boolean again = at - mUpAt <= time && mUpAt - mDownAt <= time && (mTaps == 1 || mTaps == 2 && e.isFromSource(InputDevice.SOURCE_MOUSE));
        final boolean there = again && !mStrayed && near(e);
        mTaps = again ? mTaps + 1 : 1;
        mDownAt = at;
        mStrayed = mTookByTaps = false;
        mTaking = NOTHING_TAKEN;
        return there ? mTaps : 1;
    }
    /* A mouse that has gone off with its button held takes the letters on its way. */
    private boolean drawnByMouse(MotionEvent e) {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE) || !e.isButtonPressed(MotionEvent.BUTTON_PRIMARY) || mDiscardUp || mTapped < 0 || !isFocused() && !isFocusableInTouchMode() || !canSelectText()
            || getOffsetForPosition(e.getX(), e.getY()) == mTapped) return false;
        stopTextActionMode();
        requestFocus();
        return mTookByTaps = take(LETTERS, mTapped);
    }
    /* Whether that is on a line's letters, not beside them. */
    private boolean onText(float x, float y) {
        final Layout l = currentLayout();
        if (l == null) return false;
        final int line = l.getLineForVertical((int) Math.min(getHeight() - getTotalPaddingBottom() - 1, Math.max(0, y - getTotalPaddingTop())) + getScrollY());
        final float at = Math.min(getWidth() - getTotalPaddingRight() - 1, Math.max(0, x - getTotalPaddingLeft())) + getScrollX();
        return at >= l.getLineLeft(line) && at <= l.getLineRight(line);
    }
    /* A password, a number, an address: taken whole, whatever of it is pressed. */
    private boolean takenWhole() {
        final int kind = mInputType & EditorInfo.TYPE_MASK_CLASS, variation = mInputType & EditorInfo.TYPE_MASK_VARIATION;
        return mTransformation instanceof PasswordTransformationMethod || kind == EditorInfo.TYPE_CLASS_NUMBER || kind == EditorInfo.TYPE_CLASS_PHONE || kind == EditorInfo.TYPE_CLASS_DATETIME
            || variation == EditorInfo.TYPE_TEXT_VARIATION_URI || variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            || variation == EditorInfo.TYPE_TEXT_VARIATION_FILTER;
    }
    /* What there is at a place: a link, a word -- the one that ends there too --, else the character; or the paragraph. */
    private int[] at(int by, int offset) {
        final int length = mText.length();
        if (by == LETTERS) return new int[] { offset, offset };
        if (by == PARAGRAPHS) {
            final int end = TextUtils.indexOf(mText, '\n', offset);
            return new int[] { offset == 0 ? 0 : TextUtils.lastIndexOf(mText, '\n', offset - 1) + 1, end < 0 ? length : end + 1 };
        }
        final android.text.style.URLSpan[] links = ((Spanned) mText).getSpans(offset, offset, android.text.style.URLSpan.class);
        if (links.length > 0) return new int[] { ((Spanned) mText).getSpanStart(links[0]), ((Spanned) mText).getSpanEnd(links[0]) };
        final android.text.method.WordIterator words = getWordIterator();
        words.setCharSequence(mText, offset, offset);
        final int start = words.getBeginning(offset), end = words.getEnd(offset);
        if (start != java.text.BreakIterator.DONE && end != java.text.BreakIterator.DONE && start != end) return new int[] { start, end };
        final megler.Graphemes letters = new megler.Graphemes(mText.toString(), null);
        final int after = letters.cursor(offset, Paint.CURSOR_AFTER);
        return new int[] { letters.cursor(after, Paint.CURSOR_BEFORE), after };
    }
    private boolean take(int by, int offset) {
        if (mText.length() == 0 || offset < 0 || offset > mText.length()) return false;
        if (by != LETTERS && takenWhole()) { selectAll(); mTaking = by; mTookFrom = 0; mTookTo = mText.length(); return true; }
        final int[] what = at(by, offset);
        if (by != LETTERS && what[0] >= what[1]) return false;
        mTaking = by;
        mTookFrom = what[0];
        mTookTo = what[1];
        /* (The page is not to be scrolled by the finger that takes on.) */
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        Selection.setSelection((Spannable) mText, what[0], what[1]);
        return true;
    }
    private void takeOn(int offset) {
        if (offset < 0 || offset > mText.length() || !(mText instanceof Spannable)) return;
        final int[] what = at(mTaking, offset);
        if (mTaking == LETTERS) Selection.setSelection((Spannable) mText, Math.min(mTookFrom, mText.length()), offset);
        else Selection.setSelection((Spannable) mText, Math.min(mTookFrom, what[0]), Math.min(mText.length(), Math.max(mTookTo, what[1])));
    }

    // ---- the commands of the selection or of the cursor: a floating action mode of the window's, as Android's Editor starts it
    private ActionMode mTextActionMode;
    private TextActions mTextActions;
    private boolean mKeepSelection;
    /** Started by a long press; false where there is nothing to show (then the press is not taken). */
    private boolean startTextActionMode() {
        stopTextActionModeKeepingSelection();
        TextActions actions = new TextActions(hasSelection());
        ActionMode mode = startActionMode(actions, ActionMode.TYPE_FLOATING);
        if (mode == null) return actions.refused || showTextMenu();
        mTextActions = actions;
        mTextActionMode = mode;
        return true;
    }
    protected void stopTextActionMode() { if (mTextActionMode != null) mTextActionMode.finish(); }
    private void stopTextActionModeKeepingSelection() {
        boolean was = mKeepSelection;
        mKeepSelection = true;
        try { stopTextActionMode(); } finally { mKeepSelection = was; }
    }
    /* The selection moved, or became a cursor, or a cursor a selection (Editor.refreshTextActionMode): the commands go with it,
       end with it, or are the other's. Within the change itself the text is not to be touched: done with the next message. */
    private boolean mSelectionPosted;
    private void selectionMoved() {
        if (mTextActionMode == null || mSelectionPosted) return;
        mSelectionPosted = true;
        post(() -> {
            mSelectionPosted = false;
            if (mTextActionMode == null) return;
            if (!hasSelection()) stopTextActionMode();
            else if (!mTextActions.selection) startTextActionMode();
            else mTextActionMode.invalidate();
        });
    }
    @Override protected void onScrollChanged(int l, int t, int ol, int ot) { super.onScrollChanged(l, t, ol, ot); if (mTextActionMode != null) mTextActionMode.invalidateContentRect(); }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mPreDrawRegistered) { getViewTreeObserver().removeOnPreDrawListener(this); mPreDrawDetached = true; }
        if (mError != null) hideError();
        stopTextActionModeKeepingSelection();
    }
    /** The back key ends them before the keyboard or the activity hears of it. */
    @Override public boolean onKeyPreIme(int code, KeyEvent e) { return code == KeyEvent.KEYCODE_BACK && handleBackInTextActionModeIfNeeded(e) || super.onKeyPreIme(code, e); }
    public boolean handleBackInTextActionModeIfNeeded(KeyEvent e) {
        if (mTextActionMode == null) return false;
        if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) stopTextActionMode();
        return true;
    }
    public boolean canShare() { return canCopy(); }

    private final class TextActions extends ActionMode.Callback2 {
        final boolean selection;
        boolean refused;
        TextActions(boolean selection) { this.selection = selection; }
        private ActionMode.Callback app() { return selection ? mCustomSelectionCallback : mCustomInsertionCallback; }
        private void add(Menu m, int id, int order, int title, char key, int show) { m.add(Menu.NONE, id, order, title).setAlphabeticShortcut(key).setShowAsAction(show); }
        private void selectAll(Menu m) {
            boolean can = canSelectAllText(), has = m.findItem(android.R.id.selectAll) != null;
            if (can && !has) add(m, android.R.id.selectAll, 8, android.R.string.selectAll, 'a', MenuItem.SHOW_AS_ACTION_IF_ROOM);
            else if (!can && has) m.removeItem(android.R.id.selectAll);
        }
        @Override public boolean onCreateActionMode(ActionMode mode, Menu m) {
            mode.setTitleOptionalHint(true);
            if (canCut()) add(m, android.R.id.cut, 4, android.R.string.cut, 'x', MenuItem.SHOW_AS_ACTION_ALWAYS);
            if (canCopy()) add(m, android.R.id.copy, 5, android.R.string.copy, 'c', MenuItem.SHOW_AS_ACTION_ALWAYS);
            if (canPaste()) add(m, android.R.id.paste, 6, android.R.string.paste, 'v', MenuItem.SHOW_AS_ACTION_ALWAYS);
            if (canShare()) add(m, android.R.id.shareText, 7, megler.IR.string.share, '\0', MenuItem.SHOW_AS_ACTION_IF_ROOM);
            selectAll(m);
            ActionMode.Callback app = app();
            if (app != null && !app.onCreateActionMode(mode, m)) {
                refused = true;
                Selection.setSelection((Spannable) mText, getSelectionEnd());
                return false;
            }
            return true;
        }
        @Override public boolean onPrepareActionMode(ActionMode mode, Menu m) {
            selectAll(m);
            ActionMode.Callback app = app();
            return app == null || app.onPrepareActionMode(mode, m);
        }
        @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            ActionMode.Callback app = app();
            return app != null && app.onActionItemClicked(mode, item) || onTextContextMenuItem(item.getItemId());
        }
        @Override public void onDestroyActionMode(ActionMode mode) {
            mTextActionMode = null;
            ActionMode.Callback app = app();
            if (app != null) app.onDestroyActionMode(mode);
            if (!mKeepSelection && mText instanceof Spannable && getSelectionEnd() >= 0) Selection.setSelection((Spannable) mText, getSelectionEnd());
        }
        @Override public void onGetContentRect(ActionMode mode, View view, Rect out) {
            Layout l = getLayout();
            int s = Math.min(getSelectionStart(), getSelectionEnd()), e = Math.max(getSelectionStart(), getSelectionEnd());
            if (view != TextView.this || l == null || s < 0) { super.onGetContentRect(mode, view, out); return; }
            RectF at = new RectF();
            if (s != e) {
                Path p = new Path();
                l.getSelectionPath(s, e, p);
                p.computeBounds(at, true);
            } else {
                int line = l.getLineForOffset(s);
                float x = l.getPrimaryHorizontal(s);
                at.set(x, l.getLineTop(line), x, l.getLineBottom(line));
            }
            at.offset(getCompoundPaddingLeft() - getScrollX(), getTotalPaddingTop() - getScrollY());
            out.set((int) Math.floor(at.left), (int) Math.floor(at.top), (int) Math.ceil(at.right), (int) Math.ceil(at.bottom));
        }
    }
    private boolean showTextMenu() {
        PopupMenu popup = new PopupMenu(getContext(), this);
        Menu menu = popup.getMenu();
        if (canCut()) menu.add(0, android.R.id.cut, 0, android.R.string.cut);
        if (canCopy()) menu.add(0, android.R.id.copy, 0, android.R.string.copy);
        if (canPaste()) menu.add(0, android.R.id.paste, 0, android.R.string.paste);
        if (canSelectAllText()) menu.add(0, android.R.id.selectAll, 0, android.R.string.selectAll);
        if (menu.size() == 0) return false;
        popup.setOnMenuItemClickListener(item -> {
            boolean handled = onTextContextMenuItem(item.getItemId());
            if (handled && item.getItemId() == android.R.id.selectAll) post(this::showTextMenu);
            return handled;
        });
        popup.show();
        return true;
    }

    // ---- state
    @Override public android.os.Parcelable onSaveInstanceState() {
        android.os.Parcelable s = super.onSaveInstanceState();
        if (!mFreezesText && !(mText instanceof Editable)) return s;
        SavedState ss = new SavedState(s);
        ss.text = mText.toString(); ss.selStart = getSelectionStart(); ss.selEnd = getSelectionEnd();
        return ss;
    }
    @Override public void onRestoreInstanceState(android.os.Parcelable s) {
        if (!(s instanceof SavedState)) { super.onRestoreInstanceState(s); return; }
        SavedState ss = (SavedState) s;
        super.onRestoreInstanceState(ss.getSuperState());
        if (ss.text != null) setText(ss.text);
        if (ss.selStart >= 0 && mText instanceof Spannable) Selection.setSelection((Spannable) mText, Math.min(ss.selStart, mText.length()), Math.min(ss.selEnd, mText.length()));
    }
    @Override public CharSequence getAccessibilityClassName() { return TextView.class.getName(); }
    @Override public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo i) {
        super.onInitializeAccessibilityNodeInfoInternal(i);
        i.setPassword(getTransformationMethod() instanceof android.text.method.PasswordTransformationMethod);
        i.setText(android.text.TextUtils.isEmpty(getText()) ? getHint() : getTransformed());
    }
    @Override public void onPopulateAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent e) {
        super.onPopulateAccessibilityEventInternal(e);
        final CharSequence t = android.text.TextUtils.isEmpty(getText()) ? getHint() : getTransformed();
        if (!android.text.TextUtils.isEmpty(t) && e.getText() != null) e.getText().add(t);
    }
    public static int getTextColor(Context c, TypedArray a, int def) { return def; }
    public void setRawTextSizeMegler(float s) { setRawTextSize(s); }
    public void clearComposingText() { if (mText instanceof Spannable) android.view.inputmethod.BaseInputConnection.removeComposingSpans((Spannable) mText); }
    public boolean isSuggestionsEnabled() {
        if ((mInputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT || (mInputType & EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return false;
        final int v = mInputType & EditorInfo.TYPE_MASK_VARIATION;
        return v == EditorInfo.TYPE_TEXT_VARIATION_NORMAL || v == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_SUBJECT || v == EditorInfo.TYPE_TEXT_VARIATION_LONG_MESSAGE
            || v == EditorInfo.TYPE_TEXT_VARIATION_SHORT_MESSAGE || v == EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT;
    }
    private android.view.textclassifier.TextClassifier mTextClassifier;
    public void setTextClassifier(android.view.textclassifier.TextClassifier c) { mTextClassifier = c; }
    public android.view.textclassifier.TextClassifier getTextClassifier() { return mTextClassifier != null ? mTextClassifier : android.view.textclassifier.TextClassifier.NO_OP; }
    /** The paint, the direction and the line breaking a text was measured with (PrecomputedText), taken as this view's. */
    public void setTextMetricsParams(android.text.PrecomputedText.Params p) {
        mTextPaint.set(p.getTextPaint());
        mLetterSpacing = mTextPaint.getLetterSpacing();
        mBreakStrategy = p.getBreakStrategy();
        mHyphenation = p.getHyphenationFrequency();
        relayout();
    }
    /** This view's, with a paint of its own: what a text measured for this view is made with. */
    public android.text.PrecomputedText.Params getTextMetricsParams() {
        return new android.text.PrecomputedText.Params.Builder(new TextPaint(mTextPaint)).setTextDirection(getTextDirectionHeuristic())
            .setBreakStrategy(mBreakStrategy).setHyphenationFrequency(mHyphenation).build();
    }
    public void setPrecomputedText(Object p) { setText(p instanceof CharSequence ? (CharSequence) p : String.valueOf(p)); }
    public float getLineSpacingExtraMegler() { return mSpacingAdd; }
    public void setEnabled(boolean e) { super.setEnabled(e); if (!e && megler.InputMethods.focused() == this) megler.InputMethods.hide(); }
    public boolean extractText(ExtractedTextRequest r, ExtractedText out) { out.text = mText; out.selectionStart = getSelectionStart(); out.selectionEnd = getSelectionEnd(); return true; }
    public void setExtractedText(ExtractedText t) { setText(t.text); }
    public void setTextAppearanceMegler(int r) { setTextAppearance(r); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final long BORINGLAYOUT_FALLBACK_LINESPACING = 210923482L;
    public static final int PROCESS_TEXT_REQUEST_CODE = 100;
    public static final long STATICLAYOUT_FALLBACK_LINESPACING = 37756858L;
    public static android.text.BoringLayout.Metrics UNKNOWN_BORING;
    public static final long USE_BOUNDS_FOR_WIDTH = 63938206L;
    public static android.content.res.ColorStateList getTextColors(android.content.Context p0, android.content.res.TypedArray p1) { return null; }
    public static void preloadFontCache() {}
    public void addExtraDataToAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0, java.lang.String p1, android.os.Bundle p2) {}
    public boolean canRedo() { return false; }
    public boolean canRequestAutofill() { return false; }
    public boolean canUndo() { return false; }
    public void debug(int p0) {}
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public int getAccessibilitySelectionEnd() { return 0; }
    public int getAccessibilitySelectionStart() { return 0; }
    public int getAutoSizeMaxTextSize() { return Math.round(mAutoMax); }
    public int getAutoSizeMinTextSize() { return Math.round(mAutoMin); }
    public int getAutoSizeStepGranularity() { return Math.round(mAutoStep); }
    public int[] getAutoSizeTextAvailableSizes() { return mAutoSizes != null ? mAutoSizes.clone() : new int[0]; }
    public java.lang.String[] getAutofillHints() { return null; }
    public android.view.autofill.AutofillValue getAutofillValue() { return null; }
    public android.view.inputmethod.CursorAnchorInfo getCursorAnchorInfo(int p0, android.view.inputmethod.CursorAnchorInfo.Builder p1, android.graphics.Matrix p2) { return null; }
    public int getFocusedSearchResultHighlightColor() { return (megler.Fill.get(meglerFill, "FocusedSearchResultHighlightColor") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "FocusedSearchResultHighlightColor") : 0); }
    public int getFocusedSearchResultIndex() { return (megler.Fill.get(meglerFill, "FocusedSearchResultIndex") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "FocusedSearchResultIndex") : 0); }
    public android.text.Highlights getHighlights() { return (android.text.Highlights) megler.Fill.get(meglerFill, "Highlights"); }
    public int getHorizontalOffsetForDrawables() { return 0; }
    public java.lang.CharSequence getIterableTextForAccessibility() { return null; }
    public int getLineAtCoordinate(float p0) { return 0; }
    public int getLineBreakStyle() { return 0; }
    public int getLineBreakWordStyle() { return 0; }
    public android.graphics.Paint.FontMetrics getMinimumFontMetrics() { return (android.graphics.Paint.FontMetrics) megler.Fill.get(meglerFill, "MinimumFontMetrics"); }
    public float getScaledTextSize() { return 0f; }
    public int getSearchResultHighlightColor() { return (megler.Fill.get(meglerFill, "SearchResultHighlightColor") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "SearchResultHighlightColor") : 0); }
    public int[] getSearchResultHighlights() { return (int[]) megler.Fill.get(meglerFill, "SearchResultHighlights"); }
    public java.lang.String getSelectedText() {
        if (!hasSelection()) return null;
        final int a = getSelectionStart(), b = getSelectionEnd();
        return String.valueOf(mText.subSequence(Math.min(a, b), Math.max(a, b)));
    }
    public void getSelection(int p0, int p1, android.text.Layout.SelectionRectangleConsumer p2) {}
    public boolean getShiftDrawingOffsetForStartOverhang() { return (megler.Fill.get(meglerFill, "ShiftDrawingOffsetForStartOverhang") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "ShiftDrawingOffsetForStartOverhang") : false); }
    public java.util.Locale getSpellCheckerLocale() { return null; }
    public android.view.inputmethod.TextBoundsInfo getTextBoundsInfo(android.graphics.RectF p0) { return null; }
    public android.text.TextDirectionHeuristic getTextDirectionHeuristic() { return android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR; }
    public java.util.Locale getTextServicesLocale() { return java.util.Locale.getDefault(); }
    public int getTypefaceStyle() { Typeface t = mTextPaint.getTypeface(); return t != null ? t.getStyle() : Typeface.NORMAL; }
    public boolean getUseBoundsForWidth() { return (megler.Fill.get(meglerFill, "UseBoundsForWidth") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "UseBoundsForWidth") : false); }
    /** The text's words, for the keys that go by them; each time a new one, of the text's language as it is. */
    public android.text.method.WordIterator getWordIterator() { return new WordIterator(getTextLocale()); }
    public boolean handleClick(android.view.textclassifier.TextLinks.TextLinkSpan p0) { return false; }
    public void hideFloatingToolbar(int p0) {}
    public void hideHint() {}
    public boolean isAccessibilitySelectionExtendable() { return false; }
    public boolean isAnyPasswordInputType() { return isPasswordInputType(mInputType) || isVisiblePasswordInputType(mInputType); }
    public boolean isAutoHandwritingEnabled() { return false; }
    public boolean isCursorVisibleFromAttr() { return false; }
    public boolean isLocalePreferredLineHeightForMinimumUsed() { return (megler.Fill.get(meglerFill, "LocalePreferredLineHeightForMinimumUsed") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "LocalePreferredLineHeightForMinimumUsed") : false); }
    public boolean isOffsetMappingAvailable() { return false; }
    public boolean isPositionVisible(float p0, float p1) { return false; }
    public boolean isStylusHandwritingAvailable() { return false; }
    public void makeNewLayout(int p0, int p1, android.text.BoringLayout.Metrics p2, android.text.BoringLayout.Metrics p3, int p4, boolean p5) {}
    protected android.text.Layout makeSingleLayout(int p0, android.text.BoringLayout.Metrics p1, int p2, android.text.Layout.Alignment p3, boolean p4, android.text.TextUtils.TruncateAt p5, boolean p6) { return null; }
    public void notifyContentCaptureTextChanged() {}
    public void nullLayouts() {}
    public void onActivityResult(int p0, int p1, android.content.Intent p2) {}
    public void onCommitCompletion(android.view.inputmethod.CompletionInfo p0) {}
    public void onCommitCorrection(android.view.inputmethod.CorrectionInfo p0) {}
    public void onCreateViewTranslationRequest(int[] p0, java.util.function.Consumer p1) {}
    public void onInputConnectionClosedInternal() {}
    public void onInputConnectionOpenedInternal(android.view.inputmethod.InputConnection p0, android.view.inputmethod.EditorInfo p1, android.os.Handler p2) {}
    public void onPerformSpellCheck() {}
    protected void onProvideStructure(android.view.ViewStructure p0, int p1, int p2) {}
    public void onRequestCursorUpdatesInternal(int p0, int p1) {}
    public void onResolveDrawables(int p0) {}
    public void onScreenStateChanged(int p0) {}
    public int originalToTransformed(int p0, int p1) { return 0; }
    public int performHandwritingDeleteGesture(android.view.inputmethod.DeleteGesture p0) { return 0; }
    public int performHandwritingDeleteRangeGesture(android.view.inputmethod.DeleteRangeGesture p0) { return 0; }
    public int performHandwritingInsertGesture(android.view.inputmethod.InsertGesture p0) { return 0; }
    public int performHandwritingInsertModeGesture(android.view.inputmethod.InsertModeGesture p0) { return 0; }
    public int performHandwritingJoinOrSplitGesture(android.view.inputmethod.JoinOrSplitGesture p0) { return 0; }
    public int performHandwritingRemoveSpaceGesture(android.view.inputmethod.RemoveSpaceGesture p0) { return 0; }
    public int performHandwritingSelectGesture(android.view.inputmethod.SelectGesture p0) { return 0; }
    public int performHandwritingSelectRangeGesture(android.view.inputmethod.SelectRangeGesture p0) { return 0; }
    public void populateCharacterBounds(android.view.inputmethod.CursorAnchorInfo.Builder p0, int p1, int p2, float p3, float p4) {}
    public void prepareForExtendedAccessibilitySelection() {}
    public boolean previewHandwritingGesture(android.view.inputmethod.PreviewableHandwritingGesture p0, android.os.CancellationSignal p1) { return false; }
    public boolean requestActionMode(android.view.textclassifier.TextLinks.TextLinkSpan p0) { return false; }
    protected void resetResolvedDrawables() {}
    public void setAccessibilitySelection(int p0, int p1) {}
    public void setEnforceImePolicyUser(android.os.UserHandle p0) {}
    public void setExtracting(android.view.inputmethod.ExtractedTextRequest p0) {}
    public void setFocusedSearchResultHighlightColor(int p0) { meglerFill = megler.Fill.put(meglerFill, "FocusedSearchResultHighlightColor", Integer.valueOf(p0)); }
    public void setFocusedSearchResultIndex(int p0) { meglerFill = megler.Fill.put(meglerFill, "FocusedSearchResultIndex", Integer.valueOf(p0)); }
    public void setHighlights(android.text.Highlights p0) { meglerFill = megler.Fill.put(meglerFill, "Highlights", p0); }
    public void setImeConsumesInput(boolean p0) {}
    public void setLocalePreferredLineHeightForMinimumUsed(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "LocalePreferredLineHeightForMinimumUsed", Boolean.valueOf(p0)); }
    public void setMinimumFontMetrics(android.graphics.Paint.FontMetrics p0) { meglerFill = megler.Fill.put(meglerFill, "MinimumFontMetrics", p0); }
    public void setSearchResultHighlightColor(int p0) { meglerFill = megler.Fill.put(meglerFill, "SearchResultHighlightColor", Integer.valueOf(p0)); }
    public void setSearchResultHighlights(int[] p0) { meglerFill = megler.Fill.put(meglerFill, "SearchResultHighlights", p0); }
    public void setShiftDrawingOffsetForStartOverhang(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "ShiftDrawingOffsetForStartOverhang", Boolean.valueOf(p0)); }
    public java.lang.Runnable setTextAsync(java.lang.CharSequence p0) { return null; }
    public void setTextOperationUser(android.os.UserHandle p0) {}
    public void setTextSelectHandleLeft(int p0) { setTextSelectHandleLeft(p0 != 0 ? getContext().getDrawable(p0) : null); }
    public void setTextSelectHandleRight(int p0) { setTextSelectHandleRight(p0 != 0 ? getContext().getDrawable(p0) : null); }
    public void setUseBoundsForWidth(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "UseBoundsForWidth", Boolean.valueOf(p0)); }
    public boolean shouldTrackHandwritingArea() { return false; }
    public boolean showUIForTouchScreen() { return false; }
    protected boolean supportsAutoSizeText() { return true; }
    public int transformedToOriginal(int p0, int p1) { return 0; }
    public boolean useDynamicLayout() { return false; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.TextView p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}
