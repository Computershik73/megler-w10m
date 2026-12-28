package com.android.internal.view;

import android.view.View;
import android.view.ViewTreeObserver;

/**
 * Something to be run once, before the view's next picture is drawn -- or, if the view goes from its window before that, never. (As the platform's internal class of this name has
 * it, which the fragments' transitions are written with: android.app.FragmentTransition.)
 */
public class OneShotPreDrawListener implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private final View mView;
    private ViewTreeObserver mObserver;
    private final Runnable mRunnable;
    private final boolean mReturnValue;

    private OneShotPreDrawListener(View view, boolean returnValue, Runnable runnable) {
        mView = view;
        mObserver = view.getViewTreeObserver();
        mRunnable = runnable;
        mReturnValue = returnValue;
    }

    public static OneShotPreDrawListener add(View view, Runnable runnable) { return add(view, true, runnable); }
    /** The picture is not drawn where `returnValue` is false. */
    public static OneShotPreDrawListener add(View view, boolean returnValue, Runnable runnable) {
        final OneShotPreDrawListener l = new OneShotPreDrawListener(view, returnValue, runnable);
        view.getViewTreeObserver().addOnPreDrawListener(l);
        view.addOnAttachStateChangeListener(l);
        return l;
    }

    @Override public boolean onPreDraw() {
        removeListener();
        mRunnable.run();
        return mReturnValue;
    }
    public void removeListener() {
        if (mObserver.isAlive()) mObserver.removeOnPreDrawListener(this);
        else mView.getViewTreeObserver().removeOnPreDrawListener(this);
        mView.removeOnAttachStateChangeListener(this);
    }
    @Override public void onViewAttachedToWindow(View v) { mObserver = v.getViewTreeObserver(); }
    @Override public void onViewDetachedFromWindow(View v) { removeListener(); }
}
