package com.android.internal.view;

import android.content.Context;
import android.content.res.TypedArray;
import com.android.internal.R;

/** The measures of an action bar and its tabs, as Android 14 has them (what this framework's own classes ask of it). */
public class ActionBarPolicy {
    private final Context mContext;
    public static ActionBarPolicy get(Context context) { return new ActionBarPolicy(context); }
    private ActionBarPolicy(Context context) { mContext = context; }
    /** The row of tabs is as high as the bar, but no higher than 48 dp. */
    public int getTabContainerHeight() {
        final TypedArray a = mContext.obtainStyledAttributes(null, new int[] { android.R.attr.height }, android.R.attr.actionBarStyle, 0);
        final int height = a.getLayoutDimension(0, 0), most = mContext.getResources().getDimensionPixelSize(R.dimen.action_bar_stacked_max_height);
        a.recycle();
        return height > 0 ? Math.min(height, most) : most;
    }
    public int getStackedTabMaxWidth() { return mContext.getResources().getDimensionPixelSize(R.dimen.action_bar_stacked_tab_max_width); }
}
