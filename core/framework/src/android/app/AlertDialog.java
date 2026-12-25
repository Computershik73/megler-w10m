package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** A Material alert: title, message or list (plain, single- or multi-choice) or the app's view, and up to three text buttons. */
public class AlertDialog extends Dialog implements DialogInterface {
    public static final int THEME_TRADITIONAL = 1, THEME_HOLO_DARK = 2, THEME_HOLO_LIGHT = 3, THEME_DEVICE_DEFAULT_DARK = 4, THEME_DEVICE_DEFAULT_LIGHT = 5;
    private CharSequence mTitle, mMessage;
    private Drawable mIcon;
    private View mView, mCustomTitle;
    private int mViewLayout;
    private final CharSequence[] mButtonText = new CharSequence[3];
    private final DialogInterface.OnClickListener[] mButtonListener = new DialogInterface.OnClickListener[3];
    private final android.os.Message[] mButtonMessage = new android.os.Message[3];
    private final Button[] mButtons = new Button[3];
    private ListAdapter mAdapter;
    private ListView mListView;
    private int mCheckedItem = -1, mChoiceMode;
    private boolean[] mCheckedItems;
    private DialogInterface.OnClickListener mItemListener;
    private DialogInterface.OnMultiChoiceClickListener mMultiListener;
    private AdapterView.OnItemSelectedListener mSelectedListener;
    private android.text.method.MovementMethod mMoves;
    private int[] mViewSpacing;
    private TextView mMessageView, mTitleView;
    private boolean mBuilt;
    protected AlertDialog(Context c) { this(c, 0); }
    protected AlertDialog(Context c, boolean cancelable, OnCancelListener l) { this(c, 0); setCancelable(cancelable); setOnCancelListener(l); }
    protected AlertDialog(Context c, int themeResId) { super(c, resolveTheme(c, themeResId)); getWindow().requestFeature(Window.FEATURE_NO_TITLE); }
    static int resolveTheme(Context c, int themeResId) {
        if (themeResId >= 0x01000000) return themeResId;
        TypedValue v = new TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.alertDialogTheme, v, true);
        return v.resourceId;
    }
    private float dp(float v) { return v * getContext().getResources().getDisplayMetrics().density; }
    private int themeColor(int attr, int def) {
        TypedValue v = new TypedValue();
        if (!getContext().getTheme().resolveAttribute(attr, v, true)) return def;
        if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) return v.data;
        if (v.resourceId != 0) { try { android.content.res.ColorStateList l = getContext().getResources().loadColorStateList(v, v.resourceId, getContext().getTheme()); return l.getDefaultColor(); } catch (Exception e) {} }
        return def;
    }
    /**
     * A picture of the theme's alertDialogStyle: the panel an older theme's alert draws behind itself, whose window is
     * transparent (Theme.Dialog.Alert) -- fullDark, popup_full_dark in Theme's and dialog_full_holo_dark in Holo's, and
     * centerBright behind a list. Null in Material's, whose window has the background. Geometry Dash Lite's question about
     * its terms, in a theme of the first kind, stood over the game's picture with nothing behind it.
     */
    private static Drawable panel(Context c, int attr) {
        android.content.res.TypedArray a = c.obtainStyledAttributes(null, new int[] { attr }, android.R.attr.alertDialogStyle, 0);
        try { return a.getDrawable(0); } finally { a.recycle(); }
    }
    @Override protected void onCreate(Bundle s) { super.onCreate(s); build(); }
    private void build() {
        if (mBuilt) return;
        mBuilt = true;
        Context c = getContext();
        final Drawable panel = panel(c, android.R.attr.fullDark);
        int textPrimary = themeColor(android.R.attr.textColorPrimary, 0xDE000000), textSecondary = themeColor(android.R.attr.textColorSecondary, 0x8A000000), accent = themeColor(android.R.attr.colorAccent, panel != null ? textPrimary : 0xFF6750A4);
        Body root = new Body(c);
        root.setOrientation(LinearLayout.VERTICAL);
        final android.graphics.Rect in = new android.graphics.Rect();
        if (panel != null) { root.setBackground(panel); panel.getPadding(in); }
        root.setPadding(in.left, in.top + (int) dp(24), in.right, in.bottom + (int) dp(8));
        // title
        int alertTitleId = 0;
        try { alertTitleId = android.content.res.Resources.getSystem().getIdentifier("alertTitle", "id", "android"); } catch (RuntimeException e) { }
        if (mCustomTitle != null) root.addView(mCustomTitle);
        else if (mTitle == null || mTitle.length() == 0) {
            /* the platform's title view is there with no title too (android:id/alertTitle), hidden: SDKs look it up and style it */
            mTitleView = new TextView(c);
            if (alertTitleId != 0) mTitleView.setId(alertTitleId);
            mTitleView.setTextColor(textPrimary);
            mTitleView.setVisibility(View.GONE);
            root.addView(mTitleView);
        }
        else {
            LinearLayout tl = new LinearLayout(c); tl.setOrientation(LinearLayout.HORIZONTAL); tl.setGravity(Gravity.CENTER_VERTICAL);
            tl.setPadding((int) dp(24), 0, (int) dp(24), (int) dp(16));
            if (mIcon != null) { ImageView iv = new ImageView(c); iv.setImageDrawable(mIcon); iv.setScaleType(ImageView.ScaleType.FIT_CENTER); LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams((int) dp(32), (int) dp(32)); ip.rightMargin = (int) dp(8); tl.addView(iv, ip); }
            mTitleView = new TextView(c);
            if (alertTitleId != 0) mTitleView.setId(alertTitleId);
            mTitleView.setText(mTitle); mTitleView.setTextColor(textPrimary); mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            mTitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tl.addView(mTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            root.addView(tl);
        }
        // body: message, list or the app's view
        {   /* the message's TextView is always there (android:id/message), hidden with no message, as the platform's layout has it */
            ScrollView sv = new ScrollView(c);
            mMessageView = new TextView(c);
            mMessageView.setId(android.R.id.message);
            if (mMessage == null) sv.setVisibility(View.GONE);
            mMessageView.setText(mMessage); mMessageView.setTextColor(textSecondary); mMessageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            mMessageView.setLineSpacing(0, 1.15f);
            mMessageView.setPadding((int) dp(24), 0, (int) dp(24), (int) dp(16));
            if (mMoves != null) mMessageView.setMovementMethod(mMoves);
            sv.addView(mMessageView);
            root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.flexible.add(sv);
        }
        if (mAdapter != null) {
            mListView = new ListView(c);
            mListView.setDivider(null);
            if (mAdapter instanceof RowsAdapter) ((RowsAdapter) mAdapter).list = mListView;
            mListView.setAdapter(mAdapter);
            if (mSelectedListener != null) mListView.setOnItemSelectedListener(mSelectedListener);
            if (mChoiceMode != AbsListView.CHOICE_MODE_NONE) mListView.setChoiceMode(mChoiceMode);
            if (mChoiceMode == AbsListView.CHOICE_MODE_SINGLE && mCheckedItem >= 0) { mListView.setItemChecked(mCheckedItem, true); mListView.setSelection(mCheckedItem); }
            if (mChoiceMode == AbsListView.CHOICE_MODE_MULTIPLE && mCheckedItems != null) for (int i = 0; i < mCheckedItems.length; i++) mListView.setItemChecked(i, mCheckedItems[i]);
            mListView.setOnItemClickListener((p, v, pos, id) -> {
                if (mChoiceMode == AbsListView.CHOICE_MODE_MULTIPLE) { boolean on = mListView.isItemChecked(pos); if (mCheckedItems != null && pos < mCheckedItems.length) mCheckedItems[pos] = on; if (mMultiListener != null) mMultiListener.onClick(this, pos, on); return; }
                if (mItemListener != null) mItemListener.onClick(this, pos);
                if (mChoiceMode != AbsListView.CHOICE_MODE_SINGLE) dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f);
            // (An older theme's list is on its bright panel, from edge to edge: the platform's rows for it are dark in Theme's, textColorAlertDialogListItem.)
            Drawable bright = panel == null ? null : panel(c, android.R.attr.centerBright);
            if (bright != null) { mListView.setBackground(bright); lp.leftMargin = -in.left; lp.rightMargin = -in.right; }
            root.addView(mListView, lp);
            root.flexible.add(mListView);
        }
        if (mView == null && mViewLayout != 0) mView = LayoutInflater.from(c).inflate(mViewLayout, root, false);
        if (mView != null) {
            FrameLayout custom = new FrameLayout(c);
            custom.setId(android.R.id.custom);
            if (mViewSpacing != null) custom.setPadding(mViewSpacing[0], mViewSpacing[1], mViewSpacing[2], mViewSpacing[3]);
            if (mView.getParent() instanceof ViewGroup) ((ViewGroup) mView.getParent()).removeView(mView);
            custom.addView(mView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(custom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.flexible.add(custom);
        }
        /* (One that takes no text leaves the keyboard to the window below it.) */
        if (mView == null || !takesText(mView)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        // buttons, end-aligned: neutral at the start, then negative, positive
        boolean any = false;
        for (CharSequence t : mButtonText) if (t != null) any = true;
        if (any) {
            LinearLayout bar = new Buttons(c);
            bar.setPadding((int) dp(16), (int) dp(8), (int) dp(16), 0);
            int[] order = { 2, -1, 1, 0 };
            for (int k : order) {
                if (k == -1) { bar.addView(new Space(c), new LinearLayout.LayoutParams(0, 1, 1f)); continue; }
                if (mButtonText[k] == null) continue;
                Button b = new Button(c, null, 0);
                b.setText(mButtonText[k]);
                b.setAllCaps(false);
                b.setTextColor(accent);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                b.setBackground(null);
                b.setMinHeight((int) dp(40)); b.setMinimumHeight((int) dp(40));
                b.setPadding((int) dp(12), 0, (int) dp(12), 0);
                b.setGravity(Gravity.CENTER);
                TypedValue tv = new TypedValue();
                try { if (c.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true) && tv.resourceId != 0) b.setBackground(c.getDrawable(tv.resourceId)); } catch (RuntimeException e) {}
                final int which = k == 0 ? BUTTON_POSITIVE : k == 1 ? BUTTON_NEGATIVE : BUTTON_NEUTRAL;
                final int idx = k;
                b.setOnClickListener(v -> {
                    if (mButtonListener[idx] != null) mButtonListener[idx].onClick(this, which);
                    else if (mButtonMessage[idx] != null) android.os.Message.obtain(mButtonMessage[idx]).sendToTarget();
                    dismiss();
                });
                b.setId(k == 0 ? android.R.id.button1 : k == 1 ? android.R.id.button2 : android.R.id.button3);
                mButtons[k] = b;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = (int) dp(8);
                bar.addView(b, lp);
            }
            root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else root.setPadding(in.left, in.top + (int) dp(24), in.right, in.bottom + (int) dp(mAdapter != null ? 8 : 24));
        // as the platform's: all three buttons exist, the ones with no text hidden, so getButton never answers null once shown
        for (int k = 0; k < 3; k++) if (mButtons[k] == null) {
            Button b = new Button(c, null, 0);
            b.setId(k == 0 ? android.R.id.button1 : k == 1 ? android.R.id.button2 : android.R.id.button3);
            b.setVisibility(View.GONE);
            mButtons[k] = b;
        }
        setContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int sw = megler.Native.screenWidth();
        getWindow().setLayout(Math.min((int) (sw * 0.9f), (int) dp(560)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    private static boolean takesText(View v) {
        if (v.onCheckIsTextEditor()) return true;
        if (v instanceof ViewGroup) for (int i = ((ViewGroup) v).getChildCount() - 1; i >= 0; i--) if (takesText(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }
    public Button getButton(int which) { build(); int k = which == BUTTON_POSITIVE ? 0 : which == BUTTON_NEGATIVE ? 1 : which == BUTTON_NEUTRAL ? 2 : -1; return k < 0 ? null : mButtons[k]; }
    public ListView getListView() { build(); return mListView; }
    @Override public void setTitle(CharSequence t) { mTitle = t; if (mTitleView != null) mTitleView.setText(t); }
    public void setCustomTitle(View v) { mCustomTitle = v; }
    public void setMessage(CharSequence m) { mMessage = m; if (mMessageView != null) mMessageView.setText(m); }
    public void setView(View v) { mView = v; mViewLayout = 0; mViewSpacing = null; }
    public void setView(View v, int l, int t, int r, int b) { setView(v); mViewSpacing = new int[] { l, t, r, b }; }
    public void setMessageMovementMethod(android.text.method.MovementMethod m) { mMoves = m; if (mMessageView != null) mMessageView.setMovementMethod(m); }
    /** The message is sent when the button is touched. */
    public void setButton(int which, CharSequence text, android.os.Message msg) { setButton(which, text, (DialogInterface.OnClickListener) null); mButtonMessage[place(which)] = msg; }
    public void setButton(int which, CharSequence text, DialogInterface.OnClickListener l) { final int k = place(which); mButtonText[k] = text; mButtonListener[k] = l; mButtonMessage[k] = null; }
    private static int place(int which) {
        if (which == BUTTON_POSITIVE) return 0;
        if (which == BUTTON_NEGATIVE) return 1;
        if (which == BUTTON_NEUTRAL) return 2;
        throw new IllegalArgumentException("Button does not exist");
    }
    @Deprecated public void setButton(CharSequence t, android.os.Message m) { setButton(BUTTON_POSITIVE, t, m); }
    @Deprecated public void setButton2(CharSequence t, android.os.Message m) { setButton(BUTTON_NEGATIVE, t, m); }
    @Deprecated public void setButton3(CharSequence t, android.os.Message m) { setButton(BUTTON_NEUTRAL, t, m); }
    @Deprecated public void setButton(CharSequence t, DialogInterface.OnClickListener l) { setButton(BUTTON_POSITIVE, t, l); }
    @Deprecated public void setButton2(CharSequence t, DialogInterface.OnClickListener l) { setButton(BUTTON_NEGATIVE, t, l); }
    @Deprecated public void setButton3(CharSequence t, DialogInterface.OnClickListener l) { setButton(BUTTON_NEUTRAL, t, l); }
    public void setIcon(int r) { mIcon = r == 0 ? null : getContext().getDrawable(r); }
    public void setIcon(Drawable d) { mIcon = d; }
    public void setIconAttribute(int a) { TypedValue v = new TypedValue(); getContext().getTheme().resolveAttribute(a, v, true); setIcon(v.resourceId); }
    public void setInverseBackgroundForced(boolean f) {}
    @Override public boolean onKeyDown(int k, KeyEvent e) { return super.onKeyDown(k, e); }

    public static class Builder {
        private final Context mContext;
        private final int mTheme;
        CharSequence title, message; View customTitle, view; int viewLayout; Drawable icon;
        final CharSequence[] buttonText = new CharSequence[3];
        final DialogInterface.OnClickListener[] buttonListener = new DialogInterface.OnClickListener[3];
        boolean cancelable = true;
        OnCancelListener onCancel; OnDismissListener onDismiss; OnKeyListener onKey;
        CharSequence[] items; ListAdapter adapter; DialogInterface.OnClickListener itemListener; DialogInterface.OnMultiChoiceClickListener multiListener;
        boolean[] checkedItems; int checkedItem = -1, choiceMode;
        AdapterView.OnItemSelectedListener selectedListener;
        Cursor rows; String rowsLabel, rowsChecked; int[] spacing;
        public Builder(Context c) { this(c, resolveTheme(c, 0)); }
        public Builder(Context c, int themeResId) { mTheme = resolveTheme(c, themeResId); mContext = new ContextThemeWrapper(c, mTheme); }
        public Context getContext() { return mContext; }
        public Builder setTitle(int r) { title = mContext.getText(r); return this; }
        public Builder setTitle(CharSequence t) { title = t; return this; }
        public Builder setCustomTitle(View v) { customTitle = v; return this; }
        public Builder setMessage(int r) { message = mContext.getText(r); return this; }
        public Builder setMessage(CharSequence m) { message = m; return this; }
        public Builder setIcon(int r) { icon = r == 0 ? null : mContext.getDrawable(r); return this; }
        public Builder setIcon(Drawable d) { icon = d; return this; }
        public Builder setIconAttribute(int a) { TypedValue v = new TypedValue(); mContext.getTheme().resolveAttribute(a, v, true); return setIcon(v.resourceId); }
        public Builder setPositiveButton(int r, DialogInterface.OnClickListener l) { return setPositiveButton(mContext.getText(r), l); }
        public Builder setPositiveButton(CharSequence t, DialogInterface.OnClickListener l) { buttonText[0] = t; buttonListener[0] = l; return this; }
        public Builder setPositiveButtonIcon(Drawable d) { return this; }
        public Builder setNegativeButton(int r, DialogInterface.OnClickListener l) { return setNegativeButton(mContext.getText(r), l); }
        public Builder setNegativeButton(CharSequence t, DialogInterface.OnClickListener l) { buttonText[1] = t; buttonListener[1] = l; return this; }
        public Builder setNegativeButtonIcon(Drawable d) { return this; }
        public Builder setNeutralButton(int r, DialogInterface.OnClickListener l) { return setNeutralButton(mContext.getText(r), l); }
        public Builder setNeutralButton(CharSequence t, DialogInterface.OnClickListener l) { buttonText[2] = t; buttonListener[2] = l; return this; }
        public Builder setNeutralButtonIcon(Drawable d) { return this; }
        public Builder setCancelable(boolean c) { cancelable = c; return this; }
        public Builder setOnCancelListener(OnCancelListener l) { onCancel = l; return this; }
        public Builder setOnDismissListener(OnDismissListener l) { onDismiss = l; return this; }
        public Builder setOnKeyListener(OnKeyListener l) { onKey = l; return this; }
        public Builder setItems(int r, DialogInterface.OnClickListener l) { return setItems(mContext.getResources().getTextArray(r), l); }
        public Builder setItems(CharSequence[] i, DialogInterface.OnClickListener l) { items = i; itemListener = l; return this; }
        public Builder setAdapter(ListAdapter a, DialogInterface.OnClickListener l) { adapter = a; itemListener = l; return this; }
        public Builder setCursor(Cursor c, DialogInterface.OnClickListener l, String labelColumn) { rows = c; rowsLabel = labelColumn; itemListener = l; return this; }
        public Builder setMultiChoiceItems(int r, boolean[] checked, DialogInterface.OnMultiChoiceClickListener l) { return setMultiChoiceItems(mContext.getResources().getTextArray(r), checked, l); }
        public Builder setMultiChoiceItems(CharSequence[] i, boolean[] checked, DialogInterface.OnMultiChoiceClickListener l) { items = i; checkedItems = checked; multiListener = l; choiceMode = AbsListView.CHOICE_MODE_MULTIPLE; return this; }
        public Builder setMultiChoiceItems(Cursor c, String isChecked, String label, DialogInterface.OnMultiChoiceClickListener l) { rows = c; multiListener = l; rowsChecked = isChecked; rowsLabel = label; choiceMode = AbsListView.CHOICE_MODE_MULTIPLE; return this; }
        public Builder setSingleChoiceItems(int r, int checked, DialogInterface.OnClickListener l) { return setSingleChoiceItems(mContext.getResources().getTextArray(r), checked, l); }
        public Builder setSingleChoiceItems(Cursor c, int checked, String label, DialogInterface.OnClickListener l) { rows = c; itemListener = l; checkedItem = checked; rowsLabel = label; choiceMode = AbsListView.CHOICE_MODE_SINGLE; return this; }
        public Builder setSingleChoiceItems(CharSequence[] i, int checked, DialogInterface.OnClickListener l) { items = i; checkedItem = checked; itemListener = l; choiceMode = AbsListView.CHOICE_MODE_SINGLE; return this; }
        public Builder setSingleChoiceItems(ListAdapter a, int checked, DialogInterface.OnClickListener l) { adapter = a; checkedItem = checked; itemListener = l; choiceMode = AbsListView.CHOICE_MODE_SINGLE; return this; }
        public Builder setOnItemSelectedListener(AdapterView.OnItemSelectedListener l) { selectedListener = l; return this; }
        public Builder setView(int layoutResId) { viewLayout = layoutResId; view = null; spacing = null; return this; }
        public Builder setView(View v) { view = v; viewLayout = 0; spacing = null; return this; }
        /* (The room is round the view, whose own paddings stay.) */
        @Deprecated public Builder setView(View v, int l, int t, int r, int b) { setView(v); spacing = new int[] { l, t, r, b }; return this; }
        @Deprecated public Builder setInverseBackgroundForced(boolean f) { return this; }
        public AlertDialog create() {
            final AlertDialog d = new AlertDialog(mContext, mTheme);
            d.mTitle = title; d.mCustomTitle = customTitle; d.mMessage = message; d.mIcon = icon; d.mView = view; d.mViewLayout = viewLayout; d.mViewSpacing = spacing;
            for (int i = 0; i < 3; i++) { d.mButtonText[i] = buttonText[i]; d.mButtonListener[i] = buttonListener[i]; }
            if (items != null || adapter != null || rows != null) {
                d.mSelectedListener = selectedListener;
                d.mChoiceMode = choiceMode; d.mCheckedItem = checkedItem; d.mCheckedItems = checkedItems; d.mItemListener = itemListener; d.mMultiListener = multiListener;
                d.mAdapter = rows != null ? new RowsAdapter(mContext, rows, rowsLabel, rowsChecked, choiceMode) : adapter != null ? adapter : new ItemsAdapter(mContext, items, choiceMode);
            }
            d.setCancelable(cancelable);
            if (cancelable) d.setCanceledOnTouchOutside(true);
            d.setOnCancelListener(onCancel);
            d.setOnDismissListener(onDismiss);
            if (onKey != null) d.setOnKeyListener(onKey);
            return d;
        }
        public AlertDialog show() { AlertDialog d = create(); d.show(); return d; }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public android.app.AlertDialog.Builder setRecycleOnMeasureEnabled(boolean p0) { return this; }
        // ---- end of generated members (Builder)
    }
    /** The rows of a database: each by its label; which of them are chosen the rows say themselves, where there is a column for it. */
    private static final class RowsAdapter extends CursorAdapter {
        private final ItemsAdapter like;
        private final int label, checked;
        ListView list;
        RowsAdapter(Context c, Cursor rows, String label, String checked, int mode) {
            super(c, rows, false);
            like = new ItemsAdapter(c, new CharSequence[1], mode);
            this.label = rows.getColumnIndexOrThrow(label);
            this.checked = checked == null ? -1 : rows.getColumnIndexOrThrow(checked);
        }
        @Override public View newView(Context c, Cursor rows, ViewGroup parent) { return like.getView(0, null, parent); }
        @Override public void bindView(View v, Context c, Cursor rows) {
            like.items[0] = rows.getString(label);
            like.getView(0, v, null);
            if (checked >= 0 && list != null) list.setItemChecked(rows.getPosition(), rows.getInt(checked) == 1);
        }
    }
    /**
     * The buttons: beside each other, the neutral one at the start; one under the other, the positive one first, where there is no room for that, as
     * Android's ButtonBarLayout. (The last of three long ones, which is the positive one, was cut off or not seen.)
     */
    private static final class Buttons extends LinearLayout {
        private int mLast = -1;
        Buttons(Context c) { super(c); stack(false); }
        private void stack(boolean stacked) {
            setOrientation(stacked ? VERTICAL : HORIZONTAL);
            setGravity(stacked ? Gravity.END : Gravity.END | Gravity.CENTER_VERTICAL);
            for (int i = 0; i < getChildCount(); i++) if (getChildAt(i) instanceof Space) getChildAt(i).setVisibility(stacked ? GONE : INVISIBLE);
            for (int i = getChildCount() - 2; i >= 0; i--) bringChildToFront(getChildAt(i));
        }
        @Override protected void onMeasure(int w, int h) {
            final int room = MeasureSpec.getSize(w);
            if (room > mLast && getOrientation() == VERTICAL) stack(false);
            mLast = room;
            if (getOrientation() == HORIZONTAL && MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED) {
                int all = getPaddingLeft() + getPaddingRight();
                for (int i = 0; i < getChildCount(); i++) {
                    final View v = getChildAt(i);
                    if (v instanceof Space || v.getVisibility() == GONE) continue;
                    v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                    final LayoutParams p = (LayoutParams) v.getLayoutParams();
                    all += v.getMeasuredWidth() + p.leftMargin + p.rightMargin;
                }
                if (all > room) stack(true);
            }
            super.onMeasure(w, h);
        }
    }

    /** Rows for items: plain text, or a check box / radio button at the end. */
    private static final class ItemsAdapter extends BaseAdapter {
        private final Context c; private final CharSequence[] items; private final int mode; private final boolean bright;
        ItemsAdapter(Context c, CharSequence[] items, int mode) { this.c = c; this.items = items; this.mode = mode; bright = panel(c, android.R.attr.centerBright) != null; }
        /** The rows' colour: the theme's own for an alert's list where the list has a panel of its own. */
        private void paint(TextView t) {
            TypedValue v = new TypedValue();
            if (c.getTheme().resolveAttribute(bright ? android.R.attr.textColorAlertDialogListItem : android.R.attr.textColorPrimary, v, true) && v.resourceId != 0) { try { t.setTextColor(c.getResources().loadColorStateList(v, v.resourceId, c.getTheme())); } catch (Exception e) {} } else if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) t.setTextColor(v.data);
        }
        public int getCount() { return items.length; }
        public Object getItem(int i) { return items[i]; }
        public long getItemId(int i) { return i; }
        public View getView(int i, View cv, ViewGroup parent) {
            float d = c.getResources().getDisplayMetrics().density;
            if (mode == 0) {
                TextView t = cv instanceof TextView ? (TextView) cv : new TextView(c);
                t.setText(items[i]);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                t.setMinHeight((int) (48 * d));
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setPadding((int) (24 * d), 0, (int) (24 * d), 0);
                paint(t);
                return t;
            }
            CheckedRow row = cv instanceof CheckedRow ? (CheckedRow) cv : new CheckedRow(c, mode);
            if (bright) paint(row.text);
            row.text.setText(items[i]);
            return row;
        }
    }
    /**
     * The dialog's column, as Android's AlertDialogLayout: the title and the buttons have the height they want, and the
     * middle -- the message's scroll view, the list, the app's view -- what is left of the window's, scrolling within it.
     * A plain column gave the middle all of it: Telegram X's question whether to sync the contacts, a message taller than
     * the screen, had its buttons below the screen, and the dialog could not be closed.
     */
    private static final class Body extends LinearLayout {
        final java.util.ArrayList<View> flexible = new java.util.ArrayList<>();
        Body(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            for (View f : flexible) f.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) {
                int left = MeasureSpec.getSize(h) - getPaddingTop() - getPaddingBottom();
                int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                for (int i = 0; i < getChildCount(); i++) {
                    View v = getChildAt(i);
                    if (v.getVisibility() == GONE || flexible.contains(v)) continue;
                    measureChildWithMargins(v, w, 0, free, 0);
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
                    left -= v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
                }
                // The middle, in order, each at most what is left, and then held at the height it took: the column's own
                // pass would give it all that is left before the buttons, and the buttons nothing.
                for (View f : flexible) {
                    if (f.getVisibility() == GONE) continue;
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) f.getLayoutParams();
                    int room = Math.max(0, left - lp.topMargin - lp.bottomMargin);
                    // Room is already net of the body padding and this child's margins.
                    int width = getChildMeasureSpec(w, getPaddingLeft() + getPaddingRight()
                            + lp.leftMargin + lp.rightMargin, lp.width);
                    f.measure(width, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST));
                    lp.height = Math.min(f.getMeasuredHeight(), room);
                    left -= Math.min(f.getMeasuredHeight(), room) + lp.topMargin + lp.bottomMargin;
                }
            }
            super.onMeasure(w, h);
        }
    }

    private static final class CheckedRow extends LinearLayout implements Checkable {
        final TextView text; final CompoundButton box;
        CheckedRow(Context c, int mode) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight((int) (48 * d));
            setPadding((int) (16 * d), 0, (int) (24 * d), 0);
            box = mode == AbsListView.CHOICE_MODE_MULTIPLE ? new CheckBox(c) : new RadioButton(c);
            box.setClickable(false); box.setFocusable(false);
            addView(box);
            text = new TextView(c);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            text.setPadding((int) (16 * d), 0, 0, 0);
            addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        public void setChecked(boolean c) { box.setChecked(c); }
        public boolean isChecked() { return box.isChecked(); }
        public void toggle() { box.toggle(); }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final int LAYOUT_HINT_NONE = 0;
    public static final int LAYOUT_HINT_SIDE = 1;
    public void setMessageHyphenationFrequency(int p0) {}
    // ---- end of generated members
}
