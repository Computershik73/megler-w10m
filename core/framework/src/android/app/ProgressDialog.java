package android.app;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.text.NumberFormat;

/** A dialog that shows a wait, or how far something has come: with the part done in per cent and the number under its bar, by the platform's own layouts, as Android's. */
@Deprecated
public class ProgressDialog extends AlertDialog {
    public static final int STYLE_SPINNER = 0, STYLE_HORIZONTAL = 1;
    private ProgressBar mProgress;
    private TextView mMessageView, mNumber, mPercent;
    private int mStyle = STYLE_SPINNER, mMax, mValue, mSecondary, mBy, mSecondaryBy;
    private String mNumberFormat = "%1d/%2d";
    private NumberFormat mPercentFormat = NumberFormat.getPercentInstance();
    private Drawable mProgressDrawable, mIndeterminateDrawable;
    private CharSequence mMessage;
    private boolean mIndeterminate, mStarted;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mShow = this::showNumbers;

    public ProgressDialog(Context c) { super(c); mPercentFormat.setMaximumFractionDigits(0); }
    public ProgressDialog(Context c, int theme) { super(c, theme); mPercentFormat.setMaximumFractionDigits(0); }
    public static ProgressDialog show(Context c, CharSequence title, CharSequence message) { return show(c, title, message, false); }
    public static ProgressDialog show(Context c, CharSequence title, CharSequence message, boolean indeterminate) { return show(c, title, message, indeterminate, false, null); }
    public static ProgressDialog show(Context c, CharSequence title, CharSequence message, boolean indeterminate, boolean cancelable) { return show(c, title, message, indeterminate, cancelable, null); }
    public static ProgressDialog show(Context c, CharSequence title, CharSequence message, boolean indeterminate, boolean cancelable, OnCancelListener l) {
        final ProgressDialog d = new ProgressDialog(c);
        d.setTitle(title);
        d.setMessage(message);
        d.setIndeterminate(indeterminate);
        d.setCancelable(cancelable);
        d.setOnCancelListener(l);
        d.show();
        return d;
    }
    @Override protected void onCreate(Bundle s) {
        final boolean far = mStyle == STYLE_HORIZONTAL;
        /* (AlertDialog's horizontalProgressLayout and progressLayout, which are the framework's own.) */
        final TypedArray a = getContext().obtainStyledAttributes(null, new int[] { 0x0111004a, 0x011100ab }, android.R.attr.alertDialogStyle, 0);
        final int layout = far ? a.getResourceId(0, megler.IR.layout.alert_dialog_progress) : a.getResourceId(1, megler.IR.layout.progress_dialog);
        a.recycle();
        final View v = LayoutInflater.from(getContext()).inflate(layout, null);
        mProgress = v.findViewById(android.R.id.progress);
        if (far) { mNumber = v.findViewById(megler.IR.id.progress_number); mPercent = v.findViewById(megler.IR.id.progress_percent); }
        else mMessageView = v.findViewById(android.R.id.message);
        setView(v);
        if (mMax > 0) setMax(mMax);
        if (mValue > 0) mProgress.setProgress(mValue);
        if (mSecondary > 0) setSecondaryProgress(mSecondary);
        if (mBy > 0) incrementProgressBy(mBy);
        if (mSecondaryBy > 0) incrementSecondaryProgressBy(mSecondaryBy);
        if (mProgressDrawable != null) setProgressDrawable(mProgressDrawable);
        if (mIndeterminateDrawable != null) setIndeterminateDrawable(mIndeterminateDrawable);
        if (mMessage != null) setMessage(mMessage);
        setIndeterminate(mIndeterminate);
        if (far) showNumbers();
        super.onCreate(s);
    }
    @Override public void onStart() { super.onStart(); mStarted = true; }
    @Override protected void onStop() { super.onStop(); mStarted = false; }
    /* (The progress may be set by another thread.) */
    private void changed() { if (mStyle == STYLE_HORIZONTAL && mNumber != null) { mHandler.removeCallbacks(mShow); mHandler.post(mShow); } }
    private void showNumbers() {
        final int at = mProgress.getProgress(), most = mProgress.getMax();
        mNumber.setText(mNumberFormat != null ? String.format(mNumberFormat, at, most) : "");
        if (mPercentFormat == null) { mPercent.setText(""); return; }
        final SpannableString part = new SpannableString(mPercentFormat.format((double) at / most));
        part.setSpan(new StyleSpan(Typeface.BOLD), 0, part.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        mPercent.setText(part);
    }
    public void setProgress(int v) { if (mStarted) { mProgress.setProgress(v); changed(); } else mValue = v; }
    public void setSecondaryProgress(int v) { if (mProgress != null) { mProgress.setSecondaryProgress(v); changed(); } else mSecondary = v; }
    public int getProgress() { return mProgress != null ? mProgress.getProgress() : mValue; }
    public int getSecondaryProgress() { return mProgress != null ? mProgress.getSecondaryProgress() : mSecondary; }
    public int getMax() { return mProgress != null ? mProgress.getMax() : mMax; }
    public void setMax(int m) { if (mProgress != null) { mProgress.setMax(m); changed(); } else mMax = m; }
    public void incrementProgressBy(int d) { if (mProgress != null) { mProgress.incrementProgressBy(d); changed(); } else mBy += d; }
    public void incrementSecondaryProgressBy(int d) { if (mProgress != null) { mProgress.incrementSecondaryProgressBy(d); changed(); } else mSecondaryBy += d; }
    public void setProgressDrawable(Drawable d) { if (mProgress != null) mProgress.setProgressDrawable(d); else mProgressDrawable = d; }
    public void setIndeterminateDrawable(Drawable d) { if (mProgress != null) mProgress.setIndeterminateDrawable(d); else mIndeterminateDrawable = d; }
    public void setIndeterminate(boolean i) { if (mProgress != null) mProgress.setIndeterminate(i); else mIndeterminate = i; }
    public boolean isIndeterminate() { return mProgress != null ? mProgress.isIndeterminate() : mIndeterminate; }
    @Override public void setMessage(CharSequence m) {
        if (mProgress == null) mMessage = m;
        else if (mStyle == STYLE_HORIZONTAL) super.setMessage(m);
        else mMessageView.setText(m);
    }
    public void setProgressStyle(int s) { mStyle = s; }
    public void setProgressNumberFormat(String f) { mNumberFormat = f; changed(); }
    public void setProgressPercentFormat(NumberFormat f) { mPercentFormat = f; changed(); }
}
